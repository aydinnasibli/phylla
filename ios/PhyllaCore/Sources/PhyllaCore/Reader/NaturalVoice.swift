import CryptoKit
import Foundation

// Listen mode's own voice (Supertonic's "Man 1"), the parts that aren't the
// phone's: what a sentence looks like to the model, how its sound is cut, and
// the voice's files, fetched once and kept.

public let VOICE_RATE = 44_100

/// The languages the voice speaks.
public let VOICE_LANGS: Set<String> = [
    "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hi", "hr", "hu",
    "id", "it", "lt", "lv", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi",
]

/// "en-GB" as the voice calls it, nil when it doesn't speak it.
public func voiceLang(_ code: String) -> String? {
    let l = String(code.lowercased().prefix { $0 != "-" && $0 != "_" })
    return VOICE_LANGS.contains(l) ? l : nil
}

// MARK: - what is said

/// The model was made for no more than this at once.
private let MAX_SEGMENT = 300

/// A piece cut where a reader would breathe, when it's too long to be said at once (UTF-16 ranges).
public func voiceSegments(_ text: String) -> [Range<Int>] {
    let u = Array(text.utf16)
    let marks = Set(",;:—–".utf16)
    func wordy(_ c: UInt16) -> Bool { Unicode.Scalar(c).map { CharacterSet.alphanumerics.contains($0) } ?? true }
    var out: [Range<Int>] = []
    var s = 0
    while u.count - s > MAX_SEGMENT {
        let cut = s + MAX_SEGMENT
        let mark = (s + MAX_SEGMENT / 3..<cut).last(where: { marks.contains(u[$0]) && !wordy(u[$0 + 1]) })
        let space = (s + 1..<cut).last(where: { u[$0] == 0x20 })
        let e = (mark ?? space).map { $0 + 1 } ?? (UTF16.isLeadSurrogate(u[cut - 1]) ? cut - 1 : cut)
        out.append(s..<e)
        s = e
    }
    if s < u.count { out.append(s..<u.count) }
    return out
}

/// The text as the model takes it.
public func voiceText(_ text: String, _ lang: String) -> String {
    var t = String.UnicodeScalarView()
    for c in text.decomposedStringWithCompatibilityMapping.unicodeScalars {
        switch c {
        case "–", "—", "\u{2011}", "\u{2010}", "―", "−": t.append("-")
        case "“", "”", "„", "«", "»": t.append("\"")
        case "‘", "’", "‚", "´", "`": t.append("'")
        case "_", "[", "]", "|", "/", "#", "→", "←", "\\", "*", "~", "<", ">": t.append(" ")
        case "@": t.append(contentsOf: " at ".unicodeScalars)
        default: t.append(c)
        }
    }
    var s = String(t).replacingOccurrences(of: "e.g.,", with: "for example,").replacingOccurrences(of: "i.e.,", with: "that is,")
    s = s.replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression)
        .replacingOccurrences(of: " ([,.!?;:])", with: "$1", options: .regularExpression)
        .trimmingCharacters(in: .whitespacesAndNewlines)
    if !(s.unicodeScalars.last.map { ".!?;:,'\")]}…。」』】〉》›»".unicodeScalars.contains($0) } ?? false) { s += "." }
    return "<\(lang)>\(s)</\(lang)>"
}

/// The model's numbers for a text; characters it doesn't know are left out. `index`: its own table, by UTF-16 unit.
public func voiceIds(_ prepared: String, _ index: [Int32]) -> [Int64] {
    prepared.utf16.compactMap { c in
        let k = Int(c)
        return k < index.count && index[k] >= 0 ? Int64(index[k]) : nil
    }
}

// MARK: - its sound

private let QUIET: Float = 0.01

/// The sound without the silence around it (the model leaves half a second on both sides), but for a breath.
public func trimSilence(_ sound: [Float], rate: Int = VOICE_RATE) -> [Float] {
    guard let first = sound.firstIndex(where: { abs($0) > QUIET }), let last = sound.lastIndex(where: { abs($0) > QUIET }) else { return [] }
    return Array(sound[max(0, first - rate / 25)..<min(sound.count, last + 1 + rate / 10)])
}

/// Silence before a piece, in seconds.
public func voicePause(newParagraph: Bool) -> Double { newParagraph ? 0.55 : 0.2 }

/// The start of the word being said, `part` (0 to 1) of the way through `text`: the model doesn't tell, so by length.
public func wordAt(_ text: String, _ part: Double) -> Int {
    let u = Array(text.utf16)
    guard !u.isEmpty else { return 0 }
    var k = min(max(Int(Double(u.count) * part), 0), u.count - 1)
    while k > 0, !(Unicode.Scalar(u[k - 1]).map { CharacterSet.whitespacesAndNewlines.contains($0) } ?? false) { k -= 1 }
    return k
}

public enum VoicePace: Sendable { case fine, tooSlowAtThisSpeed, tooSlow }

/// Whether the phone makes speech as fast as it's played. `made`: seconds of speech so far, in `took` seconds.
public func voicePace(made: Double, took: Double, speed: Double) -> VoicePace {
    // Too early to tell.
    if made < 15 || took <= 0 { return .fine }
    if made / took < 1.15 { return .tooSlow }
    return made / took < speed * 1.1 ? .tooSlowAtThisSpeed : .fine
}

// MARK: - its files

public struct VoiceFile: Codable, Sendable, Equatable {
    public var name: String
    public var size: Int
    public var sha256: String

    public init(name: String, size: Int, sha256: String) {
        self.name = name
        self.size = size
        self.sha256 = sha256
    }

    /// Its name on the phone.
    public var local: String { String(name.split(separator: "/").last ?? "") }
}

/// Where the voice is (shared/assets/voice.json). No address: this build has only the phone's voices.
public struct VoiceConfig: Codable, Sendable, Equatable {
    public var id: String
    public var url: String
    public var files: [VoiceFile]

    public init(id: String = "", url: String = "", files: [VoiceFile] = []) {
        self.id = id
        self.url = url
        self.files = files
    }

    public var on: Bool { !id.isEmpty && url.hasPrefix("https://") && !files.isEmpty }
    public var size: Int { files.reduce(0) { $0 + $1.size } }

    public static func read(_ assets: URL) -> VoiceConfig {
        guard let d = try? Data(contentsOf: assets.appendingPathComponent("voice.json")) else { return VoiceConfig() }
        return (try? JSONDecoder().decode(VoiceConfig.self, from: d)) ?? VoiceConfig()
    }
}

public enum VoiceProblem: String, Error, Sendable {
    case offline = "Couldn’t get the voice. Check the internet connection and try again: it goes on from where it stopped."
    case space = "There isn’t enough free space on the phone for the voice. Free some up and try again."
    case damaged = "The voice came out damaged. Please try again."
    case cancelled = "Stopped."
}

/// Bytes of a file at an address. Throws when they don't come.
public typealias RangeFetch = @Sendable (_ url: String, _ bytes: Range<Int>) async throws -> Data

/// RangeFetch through URLSession.
public func fetchRange(_ url: String, _ bytes: Range<Int>) async throws -> Data {
    guard let u = URL(string: url) else { throw URLError(.badURL) }
    var req = URLRequest(url: u, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 20)
    req.setValue("bytes=\(bytes.lowerBound)-\(bytes.upperBound - 1)", forHTTPHeaderField: "Range")
    // Compressed, the ranges would be of something else.
    req.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
    let (d, res) = try await URLSession.shared.data(for: req)
    let status = (res as? HTTPURLResponse)?.statusCode ?? 0
    // Small files may come whole.
    guard status == 206 || (status == 200 && bytes.lowerBound == 0) else { throw URLError(.badServerResponse) }
    return d
}

private let VOICE_SPARE_BYTES = 50 * 1024 * 1024
private let VOICE_TRIES = 3

/// The voice's files under `root`/voices.
public struct VoicePack: Sendable {
    public let config: VoiceConfig
    public let dir: URL
    private let part: Int

    public init(root: URL, config: VoiceConfig, part: Int = 4 * 1024 * 1024) {
        self.config = config
        self.part = part
        dir = root.appendingPathComponent("voices", isDirectory: true).appendingPathComponent(config.id, isDirectory: true)
    }

    private func file(_ f: VoiceFile) -> URL { dir.appendingPathComponent(f.local) }
    private func partial(_ f: VoiceFile) -> URL { dir.appendingPathComponent(f.local + ".part") }
    private func length(_ u: URL) -> Int { (try? FileManager.default.attributesOfItem(atPath: u.path)[.size] as? Int) ?? 0 }

    /// Files get their name only once they're whole and right.
    public var ready: Bool { config.on && config.files.allSatisfy { length(file($0)) == $0.size } }

    /// Bytes here so far.
    public var have: Int { config.files.reduce(0) { n, f in n + (length(file(f)) == f.size ? f.size : min(length(partial(f)), f.size)) } }

    /// Fetch what's missing, going on from where it stopped. Throws VoiceProblem.
    public func fetch(
        _ http: RangeFetch = fetchRange, wait: @Sendable (Double) async throws -> Void = { try await Task.sleep(for: .seconds($0)) },
        progress: @Sendable (Double) -> Void = { _ in }
    ) async throws {
        do {
            try ensureDir(dir)
            var voices = dir.deletingLastPathComponent()
            // It can be fetched again: no room in the phone's backups for it.
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try? voices.setResourceValues(values)
            // An older voice isn't used any more.
            for old in (try? FileManager.default.contentsOfDirectory(atPath: voices.path)) ?? [] where old != config.id {
                try? FileManager.default.removeItem(at: voices.appendingPathComponent(old))
            }
            let free = (try? dir.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey]))?.volumeAvailableCapacityForImportantUsage ?? .max
            if free > 0, free < Int64(config.size - have + VOICE_SPARE_BYTES) { throw VoiceProblem.space }
            progress(Double(have) / Double(config.size))
            for f in config.files where length(file(f)) != f.size { try await fetch(f, http, wait, progress) }
        } catch let e as VoiceProblem {
            throw e
        } catch {
            if Task.isCancelled || error is CancellationError { throw VoiceProblem.cancelled }
            throw (error as? CocoaError)?.code == .fileWriteOutOfSpace || (error as? POSIXError)?.code == .ENOSPC ? VoiceProblem.space : .offline
        }
    }

    private func fetch(_ f: VoiceFile, _ http: RangeFetch, _ wait: @Sendable (Double) async throws -> Void, _ progress: @Sendable (Double) -> Void) async throws {
        let p = partial(f)
        let fm = FileManager.default
        if length(p) > f.size { try fm.removeItem(at: p) }
        if !fm.fileExists(atPath: p.path) { _ = fm.createFile(atPath: p.path, contents: nil) }
        while length(p) < f.size {
            let from = length(p)
            let bytes = from..<min(from + part, f.size)
            let d = try await attempt(wait) {
                let d = try await http(config.url + f.name, bytes)
                guard d.count == bytes.count else { throw URLError(.cannotParseResponse) }
                return d
            }
            let h = try FileHandle(forWritingTo: p)
            defer { try? h.close() }
            try h.seekToEnd()
            try h.write(contentsOf: d)
            progress(Double(have) / Double(config.size))
        }
        guard sha256(p) == f.sha256 else {
            try? fm.removeItem(at: p)
            throw VoiceProblem.damaged
        }
        try? fm.removeItem(at: file(f))
        try fm.moveItem(at: p, to: file(f))
    }

    private func attempt(_ wait: @Sendable (Double) async throws -> Void, _ get: () async throws -> Data) async throws -> Data {
        var tried = 0
        while true {
            if Task.isCancelled { throw VoiceProblem.cancelled }
            do { return try await get() } catch {
                tried += 1
                if tried >= VOICE_TRIES || Task.isCancelled { throw error }
                try await wait(Double(tried))
            }
        }
    }

    public func delete() { try? FileManager.default.removeItem(at: dir.deletingLastPathComponent()) }
}

private func sha256(_ u: URL) -> String? {
    guard let h = try? FileHandle(forReadingFrom: u) else { return nil }
    defer { try? h.close() }
    var hash = SHA256()
    while let d = try? h.read(upToCount: 1024 * 1024), !d.isEmpty { hash.update(data: d) }
    return hash.finalize().map { String(format: "%02x", $0) }.joined()
}

/// "194 MB".
public func voiceSize(_ bytes: Int) -> String { "\(Int((Double(bytes) / 1_000_000).rounded())) MB" }
