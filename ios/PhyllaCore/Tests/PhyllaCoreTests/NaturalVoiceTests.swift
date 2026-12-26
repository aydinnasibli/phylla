import CryptoKit
import Foundation
import Synchronization
import Testing
@testable import PhyllaCore

@Suite struct NaturalVoiceTests {
    @Test func knowsTheLanguagesItSpeaks() {
        #expect(voiceLang("en-GB") == "en")
        #expect(voiceLang("PT_br") == "pt")
        #expect(voiceLang("zh") == nil)
        #expect(voiceLang("") == nil)
    }

    @Test func textAsTheModelTakesIt() {
        #expect(voiceText("“It’s  here”—he said , ‘now’", "en") == "<en>\"It's here\"-he said, 'now'</en>")
        #expect(voiceText("Wait…", "en") == "<en>Wait...</en>")
        #expect(voiceText("The end", "en") == "<en>The end.</en>")
        #expect(Array(voiceText("été [a]*b*", "fr").utf16) == Array("<fr>e\u{301}te\u{301} a b.</fr>".utf16))
    }

    @Test func charactersTheModelDoesntKnowAreLeftOut() {
        var index = [Int32](repeating: -1, count: 128)
        index[0x61] = 5
        index[0x62] = 6
        #expect(voiceIds("a☃?b", index) == [5, 6])
    }

    @Test func longPiecesAreCutWhereAReaderWouldBreathe() {
        #expect(voiceSegments("Short") == [0..<5])
        let clause = Array(repeating: "word", count: 45).joined(separator: " ") + ", "
        let text = String(repeating: clause, count: 3).trimmingCharacters(in: .whitespaces)
        let cut = voiceSegments(text)
        #expect(cut.count == 3 && cut.allSatisfy { $0.count <= 300 })
        #expect(cut.first?.lowerBound == 0 && cut.last?.upperBound == text.utf16.count)
        #expect(zip(cut, cut.dropFirst()).allSatisfy { $0.upperBound == $1.lowerBound })
        #expect(text.jsSlice(cut[0].lowerBound, cut[0].upperBound).hasSuffix(","))
        // No marks and no spaces at all.
        #expect(voiceSegments(String(repeating: "x", count: 700)).map(\.count) == [300, 300, 100])
    }

    @Test func silenceAroundTheSoundGoesButForABreath() {
        let quiet = [Float](repeating: 0, count: 1000)
        let out = trimSilence(quiet + [Float](repeating: 0.5, count: 500) + quiet, rate: 1000)
        #expect(out.count == 40 + 500 + 100)
        #expect(out[40] == 0.5)
        #expect(trimSilence(quiet).isEmpty)
    }

    @Test func theWordBeingSaidByLength() {
        #expect(wordAt("one two three", 0) == 0)
        #expect(wordAt("one two three", 0.4) == 4)
        #expect(wordAt("one two three", 1) == 8)
        #expect(wordAt("", 0.5) == 0)
    }

    @Test func aPhoneThatCantKeepUp() {
        #expect(voicePace(made: 5, took: 10, speed: 1) == .fine)
        #expect(voicePace(made: 30, took: 10, speed: 2) == .fine)
        #expect(voicePace(made: 30, took: 16, speed: 2) == .tooSlowAtThisSpeed)
        #expect(voicePace(made: 20, took: 19, speed: 1) == .tooSlow)
    }

    // MARK: - its files

    private static let whole: [(String, Data)] = [("m/a.onnx", Data(0..<25)), ("b.json", Data("{}".utf8))]
    private let config = VoiceConfig(
        id: "man1", url: "https://x/",
        files: whole.map { VoiceFile(name: $0.0, size: $0.1.count, sha256: SHA256.hash(data: $0.1).map { String(format: "%02x", $0) }.joined()) })
    @Sendable private static func serve(_ url: String, _ bytes: Range<Int>) -> Data {
        Data([UInt8](whole.first { "https://x/" + $0.0 == url }!.1)[bytes])
    }
    private func newRoot() -> URL { FileManager.default.temporaryDirectory.appendingPathComponent("voice-\(UUID().uuidString)", isDirectory: true) }

    @Test func noAddressNoVoice() {
        #expect(!VoiceConfig(id: "man1", url: "", files: config.files).on)
        #expect(!VoiceConfig(id: "man1", url: "http://x/", files: config.files).on)
        #expect(config.on)
        #expect(voiceSize(200_300_000) == "200 MB")
    }

    @Test func comesInPartsAndGoesOnFromWhereItStopped() async throws {
        let root = newRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let old = root.appendingPathComponent("voices/old")
        try ensureDir(old)
        let pack = VoicePack(root: root, config: config, part: 10)
        #expect(!pack.ready)
        let asked = Mutex<[Int]>([])
        // The connection goes after the first part, for good.
        await #expect(throws: VoiceProblem.offline) {
            try await pack.fetch(
                { u, r in
                    asked.withLock { $0.append(r.lowerBound) }
                    if r.lowerBound >= 10 { throw URLError(.networkConnectionLost) }
                    return Self.serve(u, r)
                }, wait: { _ in })
        }
        #expect(asked.withLock { $0 } == [0, 10, 10, 10])
        #expect(pack.have == 10)
        #expect(!FileManager.default.fileExists(atPath: old.path))

        asked.withLock { $0 = [] }
        let shown = Mutex<[Double]>([])
        try await pack.fetch(
            { u, r in
                asked.withLock { $0.append(r.lowerBound) }
                return Self.serve(u, r)
            }, progress: { p in shown.withLock { $0.append(p) } })
        #expect(asked.withLock { $0 } == [10, 20, 0])
        #expect(shown.withLock { $0.last } == 1)
        #expect(pack.ready)
        #expect(try Data(contentsOf: pack.dir.appendingPathComponent("a.onnx")) == Self.whole[0].1)
        pack.delete()
        #expect(!pack.ready)
    }

    @Test func aDamagedFileIsNotUsedAndStartsOver() async {
        let root = newRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let pack = VoicePack(root: root, config: config)
        await #expect(throws: VoiceProblem.damaged) { try await pack.fetch({ _, r in Data(count: r.count) }) }
        #expect(pack.have == 0)
        await #expect(throws: VoiceProblem.offline) { try await pack.fetch({ _, _ in Data(count: 3) }, wait: { _ in }) }
        let t = Task {
            withUnsafeCurrentTask { $0?.cancel() }
            try await pack.fetch({ u, r in Self.serve(u, r) })
        }
        await #expect(throws: VoiceProblem.cancelled) { try await t.value }
        #expect(!pack.ready)
    }
}
