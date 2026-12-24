import Foundation
import Synchronization
@testable import PhyllaCore

/// A fresh, empty app folder for one test.
func tempStorage() -> Storage {
    let dir = FileManager.default.temporaryDirectory.appendingPathComponent("phylla-tests", isDirectory: true)
        .appendingPathComponent(UUID().uuidString, isDirectory: true)
    try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    return Storage(root: dir)
}

/// A value several tasks update.
final class Shared<T: Sendable>: Sendable {
    private let state: Mutex<T>
    init(_ value: T) { state = Mutex(value) }
    var value: T { state.withLock { $0 } }
    func update<R>(_ f: (inout T) -> R) -> R { state.withLock { f(&$0) } }
}

/// Notices said while `body` runs, whose message contains `about`.
@MainActor func noticesSaid(about: String, _ body: () throws -> Void) rethrows -> [String] {
    let said = Shared<[String]>([])
    let restore = Notices.setHandler { title, message in
        if message.contains(about) { said.update { $0.append(title) } }
    }
    defer { restore() }
    try body()
    return said.value
}

/// A conversion of these paragraphs, `per` blocks to a chunk ("<img>" is a picture).
struct TestConversion {
    let blocks: [Block]
    let conv: Conversion

    init(_ paras: [String], per: Int = 3, reads: Shared<Int>? = nil) {
        let blocks = paras.map { $0 == "<img>" ? Block(k: .img, s: "a.png") : Block(k: .p, r: [Run($0)]) }
        var chunks: [[Int]] = []
        var chars = 0
        for (i, b) in blocks.enumerated() {
            if i % per == 0 { chunks.append([i, chars]) }
            chars += b.length
        }
        let starts = chunks
        self.blocks = blocks
        conv = Conversion(chunks: chunks, totalBlocks: blocks.count, totalChars: chars) { c in
            _ = reads?.update { $0 += 1 }
            let end = c + 1 < starts.count ? starts[c + 1][0] : blocks.count
            return Array(blocks[starts[c][0]..<end])
        }
    }

    func text(_ b: Int, _ s: Int, _ e: Int) -> String { blocks[b].text.jsSlice(s, e) }
}

/// Paragraphs to pad a book with.
func filler(_ n: Int) -> [String] {
    (0..<n).map { "Filler paragraph \($0) where the sea was calm and the night was long." }
}

/// A small EPUB with these chapters, as a file in the test's folder.
func epubFile(_ storage: Storage, _ name: String, _ chapters: [(String, String)]) throws -> URL {
    let url = storage.root.appendingPathComponent("incoming-\(UUID().uuidString)").appendingPathComponent(name)
    try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
    try Data(makeEpub(EpubParts(chapters: chapters))).write(to: url)
    return url
}
