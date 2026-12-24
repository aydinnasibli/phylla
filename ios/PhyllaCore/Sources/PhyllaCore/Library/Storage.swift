import Foundation
import Synchronization

// Where books live, under a root folder the app gives (its documents folder):
//
//   <root>/library.json            the shelf
//   <root>/settings.json           reader settings
//   <root>/books/<id>/source.<ext> the original file
//   <root>/books/<id>/manifest.json
//   <root>/books/<id>/c/<n>.json   chunks
//   <root>/books/<id>/img/...      extracted images
//   <root>/books/<id>/next/...     a conversion by a newer converter, until it takes over (LibrarySwap)

public struct Storage: Sendable, Hashable {
    public let root: URL

    /// `root`: the app's own folder (Application Support, say); made if it isn't there.
    public init(root: URL) {
        self.root = root
        try? FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
    }

    public var booksDir: URL { root.appendingPathComponent("books", isDirectory: true) }

    public func bookDir(_ id: String) -> URL { booksDir.appendingPathComponent(id, isDirectory: true) }

    /// Where a book is converted again (manifest.json, c/, img/) while it is read as it was.
    public func nextDir(_ id: String) -> URL { bookDir(id).appendingPathComponent("next", isDirectory: true) }

    public func chunkFile(_ id: String, _ index: Int) -> URL {
        bookDir(id).appendingPathComponent("c", isDirectory: true).appendingPathComponent("\(index).json")
    }

    public func imageFile(_ id: String, _ name: String) -> URL {
        bookDir(id).appendingPathComponent("img", isDirectory: true).appendingPathComponent(name)
    }

    public func manifestFile(_ id: String) -> URL { bookDir(id).appendingPathComponent("manifest.json") }

    public func file(_ name: String) -> URL { root.appendingPathComponent(name) }
}

private let MAX_NAME = 100

private func isSafeNameByte(_ c: UInt8) -> Bool {
    (c >= 0x41 && c <= 0x5A) || (c >= 0x61 && c <= 0x7A) || (c >= 0x30 && c <= 0x39) || c == 0x2E || c == 0x5F || c == 0x2D
}

/// `s` with every character but `[A-Za-z0-9._-]` made "_" (per UTF-16 unit, as the JS replace does).
func safeChars(_ s: String) -> String {
    var out = [UInt16]()
    out.reserveCapacity(s.utf16.count)
    for u in s.utf16 { out.append(u < 0x80 && isSafeNameByte(UInt8(u)) ? u : 0x5F) }
    return String(decoding: out, as: UTF16.self)
}

/// A file name for an image from its name inside the book: safe characters
/// only, never a path. A name that had to change gets a hash of the original,
/// so "a/b.png" and "a_b.png" in one EPUB don't share a file.
public func safeImageName(_ key: String) -> String {
    let safe = safeChars(key)
    return safe == key && safe.utf16.count <= MAX_NAME ? safe : "\(safe.jsSlice(0, MAX_NAME))-\(hashBytes(Array(key.utf8)))"
}

public func ensureDir(_ url: URL) throws {
    try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
}

func fileExists(_ url: URL) -> Bool {
    FileManager.default.fileExists(atPath: url.path)
}

/// Writes a conversion into `root` (the book's folder, or nextDir() when converting it again).
public final class FileSink: BookSink, @unchecked Sendable {
    private let chunks: URL
    private let images: URL
    private let onChunk: ((Int, ChunkInfo) -> Void)?

    public init(root: URL, onChunk: ((Int, ChunkInfo) -> Void)? = nil) throws {
        chunks = root.appendingPathComponent("c", isDirectory: true)
        images = root.appendingPathComponent("img", isDirectory: true)
        self.onChunk = onChunk
        try ensureDir(chunks)
        try ensureDir(images)
    }

    public func writeChunk(_ index: Int, json: Data, info: ChunkInfo) throws {
        try json.write(to: chunks.appendingPathComponent("\(index).json"))
        onChunk?(index, info)
    }

    public func writeImage(_ name: String, data: Data) throws {
        try data.write(to: images.appendingPathComponent(name))
    }

    public func writeImageBase64(_ name: String, base64: String) throws {
        try (Data(base64Encoded: base64, options: .ignoreUnknownCharacters) ?? Data()).write(to: images.appendingPathComponent(name))
    }
}

private func sibling(_ file: URL, _ suffix: String) -> URL {
    file.deletingLastPathComponent().appendingPathComponent(file.lastPathComponent + suffix)
}

/// The copies writeJson() keeps beside a file: the previous version (.bak),
/// a new one not yet in place (.tmp), and a damaged one kept aside (.unreadable).
public func savedCopies(_ file: URL) -> [URL] {
    [".bak", ".tmp", ".unreadable"].map { sibling(file, $0) }
}

private func tryRead(_ file: URL, _ valid: ((JSONValue) -> Bool)?) -> JSONValue? {
    guard let data = try? Data(contentsOf: file), let v = JSONValue.parse(data) else { return nil }
    if case .null = v { return nil }
    return valid == nil || valid!(v) ? v : nil
}

/// Files found unreadable by readJson(), kept aside rather than made the backup when next saved.
private let unreadable = Mutex<Set<String>>([])

/// Read a JSON file written by writeJson(). If the app died mid-save or the
/// file got damaged, fall back to the newest good copy: the new version
/// waiting in .tmp, then the previous version in .bak. `valid`: what the
/// file must hold; JSON of another shape counts as damaged.
public func readJson(_ file: URL, valid: ((JSONValue) -> Bool)? = nil) -> JSONValue? {
    if let main = tryRead(file, valid) { return main }
    if fileExists(file) { _ = unreadable.withLock { $0.insert(file.path) } }
    return tryRead(sibling(file, ".tmp"), valid) ?? tryRead(sibling(file, ".bak"), valid)
}

/// readJson, decoded into `T`; nil when no copy decodes.
public func readJson<T: Decodable>(_ file: URL, as type: T.Type) -> T? {
    let decoder = JSONCoding.decoder()
    for f in [file, sibling(file, ".tmp"), sibling(file, ".bak")] {
        guard let data = try? Data(contentsOf: f) else { continue }
        if let v = try? decoder.decode(T.self, from: data) { return v }
        if f == file { _ = unreadable.withLock { $0.insert(file.path) } }
    }
    return nil
}

/// Save JSON without ever leaving a half-written file: write a temporary file,
/// keep the previous version as .bak, then move the new one into place. A
/// file that couldn't be read is kept as .unreadable instead (it may hold
/// more than the copy read in its place), and the good .bak stays.
public func writeJson(_ file: URL, _ data: Data) throws {
    let fm = FileManager.default
    // The folder isn't made: a book deleted meanwhile must not come back as a folder of leftovers.
    let tmp = sibling(file, ".tmp")
    try data.write(to: tmp)
    if fileExists(file) {
        let damaged = unreadable.withLock { $0.remove(file.path) != nil }
        let copy = sibling(file, damaged ? ".unreadable" : ".bak")
        try? fm.removeItem(at: copy)
        try? fm.copyItem(at: file, to: copy)
        _ = try fm.replaceItemAt(file, withItemAt: tmp)
    } else {
        try fm.moveItem(at: tmp, to: file)
    }
}

public func writeJson(_ file: URL, _ value: JSONValue) throws {
    try writeJson(file, Data(value.serialized().utf8))
}

public func writeJson<T: Encodable>(_ file: URL, encoding value: T) throws {
    let e = JSONCoding.encoder()
    e.outputFormatting.insert(.sortedKeys)
    try writeJson(file, try e.encode(value))
}

/// Delete a JSON file written by writeJson() with its saved copies: deleting
/// only the file would let readJson() bring back its previous version. The
/// copies go first, so a delete cut short leaves the file as it was.
public func removeJson(_ file: URL) {
    _ = unreadable.withLock { $0.remove(file.path) }
    for f in savedCopies(file) + [file] { try? FileManager.default.removeItem(at: f) }
}

/// writeJson for app state saved from timers and taps: a failed save (storage
/// full, file locked) must not crash the app. Returns whether it was saved.
@discardableResult
public func saveJson<T: Encodable>(_ file: URL, encoding value: T) -> Bool {
    (try? writeJson(file, encoding: value)) != nil
}

@discardableResult
public func saveJson(_ file: URL, _ value: JSONValue) -> Bool {
    (try? writeJson(file, value)) != nil
}

/// The size of a file in bytes, or 0.
func fileSize(_ url: URL) -> Int {
    ((try? FileManager.default.attributesOfItem(atPath: url.path))?[.size] as? NSNumber)?.intValue ?? 0
}

/// Total bytes of the files under a folder.
func folderSize(_ url: URL) -> Int {
    guard let e = FileManager.default.enumerator(at: url, includingPropertiesForKeys: [.fileSizeKey, .isRegularFileKey]) else { return 0 }
    var n = 0
    for case let f as URL in e {
        let v = try? f.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey])
        if v?.isRegularFile == true { n += v?.fileSize ?? 0 }
    }
    return n
}

// MARK: - guards, ids, fingerprint, space

/// An object (not an array or null).
public func isRecord(_ v: JSONValue) -> Bool { v.objectValue != nil }

/// Ids for things the app makes (books, highlights, collections, waiting
/// marks): the time, so they sort by when they were made, and a few random
/// characters, so two made in the same millisecond differ.
public func newId(now: Date = Date()) -> String {
    let ms = UInt64(max(0, now.timeIntervalSince1970 * 1000))
    let digits = Array("0123456789abcdefghijklmnopqrstuvwxyz")
    return base36(ms) + String((0..<6).map { _ in digits[Int.random(in: 0..<36)] })
}

private let SAMPLE = 64 * 1024

/// 53-bit string hash (cyrb53) of the bytes, as the JS does it.
public func hashBytes(_ bytes: [UInt8], seed: UInt32 = 0) -> String {
    var h1: UInt32 = 0xDEAD_BEEF ^ seed
    var h2: UInt32 = 0x41C6_CE57 ^ seed
    for c in bytes {
        h1 = (h1 ^ UInt32(c)) &* 2_654_435_761
        h2 = (h2 ^ UInt32(c)) &* 1_597_334_677
    }
    h1 = ((h1 ^ (h1 >> 16)) &* 2_246_822_507) ^ ((h2 ^ (h2 >> 13)) &* 3_266_489_909)
    h2 = ((h2 ^ (h2 >> 16)) &* 2_246_822_507) ^ ((h1 ^ (h1 >> 13)) &* 3_266_489_909)
    return base36(4_294_967_296 * UInt64(2_097_151 & h2) + UInt64(h1))
}

/// A cheap identity for a book file, to notice the same book being added
/// twice: its size plus a hash of its first and last 64 KB.
public func fingerprintOf(_ src: ByteSource) -> String {
    let head = src.read(0, SAMPLE)
    let tail = src.size > SAMPLE ? src.read(max(SAMPLE, src.size - SAMPLE), SAMPLE) : []
    return "\(src.size):\(hashBytes(head)):\(hashBytes(tail, seed: 1))"
}

/// Free space where `url` is, in bytes (Int.max when it can't be told).
public func freeSpace(at url: URL) -> Int {
    if let v = try? url.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey]), let n = v.volumeAvailableCapacityForImportantUsage, n > 0 {
        return Int(n)
    }
    if let a = try? FileManager.default.attributesOfFileSystem(forPath: url.path), let n = (a[.systemFreeSize] as? NSNumber)?.intValue {
        return n
    }
    return Int.max
}

/// The error (from a write, a copy or a download) says the device is full.
public func isNoSpace(_ e: Error) -> Bool {
    let ns = e as NSError
    if ns.domain == NSCocoaErrorDomain && ns.code == NSFileWriteOutOfSpaceError { return true }
    if ns.domain == NSPOSIXErrorDomain && ns.code == Int(ENOSPC) { return true }
    if let u = ns.userInfo[NSUnderlyingErrorKey] as? Error, isNoSpace(u) { return true }
    return isNoSpaceText(String(describing: e))
}

/// The regex /ENOSPC|no space|not enough (free )?space|disk full|storage full/i.
public func isNoSpaceText(_ s: String) -> Bool {
    let l = s.lowercased()
    return l.contains("enospc") || l.contains("no space") || l.contains("not enough space") || l.contains("not enough free space")
        || l.contains("disk full") || l.contains("storage full")
}
