import Darwin
import Foundation
import Testing

@testable import PhyllaCore

// What a 600 MB book showed: reading the file must not keep what it read
// alive (an iPhone stops an app that grows that much), and turning UTF-16
// back into text must give exactly what the standard library gives.

private func footprint() -> Int {
    var info = task_vm_info_data_t()
    var count = mach_msg_type_number_t(MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<natural_t>.size)
    let kr = withUnsafeMutablePointer(to: &info) {
        $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) { task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count) }
    }
    return kr == KERN_SUCCESS ? Int(info.phys_footprint) : 0
}

@Suite struct LargeFiles {
    private func file(_ bytes: [UInt8]) throws -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("phylla-src-\(UUID().uuidString)")
        try Data(bytes).write(to: url)
        return url
    }

    @Test func fileSourceReadsLikeMemory() throws {
        let bytes = (0..<200_000).map { UInt8(truncatingIfNeeded: $0 &* 31 &+ 7) }
        let url = try file(bytes)
        defer { try? FileManager.default.removeItem(at: url) }
        let f = try FileByteSource(url: url)
        let m = MemoryByteSource(bytes)
        #expect(f.size == bytes.count)
        for (o, n) in [(0, 10), (0, READ_SLICE), (199_990, 100), (200_000, 5), (250_000, 5), (5, 0), (123_456, READ_SLICE)] {
            #expect(f.read(o, n) == m.read(o, n), "read(\(o), \(n))")
        }
    }

    @Test func readingABigFileKeepsMemoryFlat() async throws {
        let url = try file([UInt8](repeating: 0x61, count: 4 * 1024 * 1024))
        defer { try? FileManager.default.removeItem(at: url) }
        let src = try FileByteSource(url: url)
        let before = footprint()
        // 384 MB read in the converter's slices, on one long job as a conversion is.
        var sum = 0
        for i in 0..<6144 { sum &+= src.read((i * READ_SLICE) % src.size, READ_SLICE).count }
        #expect(sum == 6144 * READ_SLICE)
        #expect(footprint() - before < 160 * 1024 * 1024)
    }

    @Test func aRemovedBookLeavesTheShelfAtOnceAndItsFilesGoLater() async throws {
        let fm = FileManager.default
        let dir = fm.temporaryDirectory.appendingPathComponent("phylla-book-\(UUID().uuidString)", isDirectory: true)
        let marker = "marker-\(UUID().uuidString).json"
        try fm.createDirectory(at: dir.appendingPathComponent("c"), withIntermediateDirectories: true)
        for i in 0..<500 { try Data("[]".utf8).write(to: dir.appendingPathComponent("c/\(i).json")) }
        try Data().write(to: dir.appendingPathComponent(marker))
        removeFolderSoon(dir)
        #expect(!fm.fileExists(atPath: dir.path))
        func leftover() -> Bool {
            let names = (try? fm.contentsOfDirectory(atPath: fm.temporaryDirectory.path)) ?? []
            return names.contains { $0.hasPrefix("removed-") && fm.fileExists(atPath: fm.temporaryDirectory.appendingPathComponent("\($0)/\(marker)").path) }
        }
        var waited = 0
        while leftover() && waited < 100 {
            try await Task.sleep(for: .milliseconds(50))
            waited += 1
        }
        #expect(!leftover())
    }
}

@Suite struct Utf16Text {
    @Test func sameAsTheStandardLibrary() {
        var cases: [[UInt16]] = [
            [], Array("plain".utf16), Array("İstanbul’un ışıkları, Ğ ve ş".utf16), Array("😀 a 𝄞".utf16),
            [0xD800], [0xDC00], [0x61, 0xD83D], [0xD83D, 0x61, 0xDE00], [0xDE00, 0xD83D], [0xD83D, 0xD83D, 0xDE00], [0xFFFF, 0x7FF, 0x800, 0x7F, 0x80],
        ]
        var seed: UInt32 = 1
        for _ in 0..<500 {
            var u = [UInt16]()
            for _ in 0..<Int(seed % 40) {
                seed = seed &* 1_664_525 &+ 1_013_904_223
                let pick = seed >> 16
                u.append(pick % 4 == 0 ? UInt16(0xD800 + pick % 0x800) : UInt16(truncatingIfNeeded: pick))
            }
            cases.append(u)
        }
        for u in cases {
            #expect(utf16String(u) == String(decoding: u, as: UTF16.self), "\(u)")
            #expect(utf16String(u.dropFirst()) == String(decoding: u.dropFirst(), as: UTF16.self))
        }
    }
}
