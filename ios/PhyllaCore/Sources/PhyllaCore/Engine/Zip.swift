import Compression
import Foundation

// Random-access ZIP reader. EPUB and .fb2.zip files are ZIPs; we read only
// the central directory up front and then individual entries on demand, so a
// 500 MB EPUB full of images costs the same to open as a 1 MB one.

public struct ZipEntry: Sendable, Equatable {
    public var name: String
    public var method: Int
    public var compressedSize: Int
    public var size: Int
    /// Offset of the local file header.
    public var offset: Int
    /// Encrypted with a password (general purpose flag bit 0).
    public var encrypted: Bool
}

/// An internal failure (not worded for people): describeError turns it into a plain sentence.
public struct EngineFailure: Error, CustomStringConvertible, Sendable {
    public let message: String
    public init(_ message: String) { self.message = message }
    public var description: String { message }
}

/// Largest entry read whole into memory (package files, tables of contents,
/// images). The size comes from the file itself, so a damaged or hostile one
/// claiming 4 GB must be refused before anything is allocated.
public let MAX_READ_BYTES = 64 * 1024 * 1024
/// Largest entry streamed (a chapter); the biggest real ones are tens of MB.
public let MAX_ENTRY_BYTES = 512 * 1024 * 1024
/// How far a streamed entry may inflate past the size it declares before it counts as a zip bomb.
private let SIZE_SLACK = 1024 * 1024

private let TOO_BIG = "This book is damaged: part of it is far bigger than a book can be."
private let LOCKED = "This file is locked with a password, so the app can’t open it."
/// Bytes of compressed data inflated per slice: about 64 KB of text out, so a slice of markup stays short.
private let DEFLATED_SLICE = READ_SLICE / 4

/// Why an entry can't be read, worded for people; nil if it can.
private func unreadable(_ e: ZipEntry) -> String? {
    if e.encrypted || e.method == 99 { return LOCKED }
    if e.method == 0 || e.method == 8 { return nil }
    let how = e.method == 9 ? "Deflate64" : e.method == 12 ? "BZIP2" : e.method == 14 ? "LZMA" : "method \(e.method)"
    return "This file is packed in a way the app can’t unpack (\(how)). Saving it again with another program, such as Calibre, fixes that."
}

/// Entry names are matched composed (NFC): macOS tools write them decomposed, package files don't.
private func composedName(_ name: String) -> String {
    for c in name.utf16 where c >= 0x300 { return name.nfc }
    return name
}

/// An entry's name as a path: some Windows tools separate folders with backslashes.
private func pathOf(_ name: String) -> String {
    composedName(name.contains("\\") ? name.replacingOccurrences(of: "\\", with: "/") : name)
}

private func latin1(_ b: [UInt8]) -> String {
    var s = String.UnicodeScalarView()
    for c in b { s.append(Unicode.Scalar(c)) }
    return String(s)
}

private func nameOf(_ bytes: [UInt8], _ flags: Int) -> String {
    // Bit 11 says UTF-8, but many tools write UTF-8 names without it; legacy
    // code-page names almost never form valid UTF-8.
    pathOf(flags & 0x800 != 0 || looksLikeUtf8(bytes) ? decodeUtf8(bytes) : latin1(bytes))
}

private let EOCD_SIG = 0x0605_4B50
private let ZIP64_LOCATOR_SIG = 0x0706_4B50
private let CD_SIG = 0x0201_4B50
private let LOCAL_SIG = 0x0403_4B50

/// Raw DEFLATE, inflated as the input arrives.
final class Inflater {
    private let stream: UnsafeMutablePointer<compression_stream>
    private var ended = false
    private var ready = false
    private let out: UnsafeMutablePointer<UInt8>
    private let outSize = 64 * 1024

    init() throws {
        stream = .allocate(capacity: 1)
        out = .allocate(capacity: outSize)
        guard compression_stream_init(stream, COMPRESSION_STREAM_DECODE, COMPRESSION_ZLIB) == COMPRESSION_STATUS_OK else {
            stream.deallocate()
            out.deallocate()
            throw EngineFailure("inflate init failed")
        }
        ready = true
    }

    deinit {
        if ready { compression_stream_destroy(stream) }
        stream.deallocate()
        out.deallocate()
    }

    /// The deflate stream has ended: anything after it is ignored.
    var finished: Bool { ended }

    /// Inflate `input`; `final`: no more input comes. `onData` gets the output in pieces.
    func push(_ input: [UInt8], final: Bool, _ onData: ([UInt8]) throws -> Void) throws {
        if ended { return }
        try input.withUnsafeBufferPointer { buf in
            stream.pointee.src_ptr = buf.baseAddress ?? UnsafePointer(out)
            stream.pointee.src_size = buf.count
            while true {
                stream.pointee.dst_ptr = out
                stream.pointee.dst_size = outSize
                let before = stream.pointee.src_size
                let status = compression_stream_process(stream, final ? Int32(COMPRESSION_STREAM_FINALIZE.rawValue) : 0)
                let produced = outSize - stream.pointee.dst_size
                if status == COMPRESSION_STATUS_ERROR { throw EngineFailure("invalid deflate data") }
                // No input taken and nothing out: going round again would never end.
                if status == COMPRESSION_STATUS_OK && produced == 0 && before > 0 && stream.pointee.src_size == before {
                    throw EngineFailure("invalid deflate data")
                }
                if produced > 0 { try onData(Array(UnsafeBufferPointer(start: out, count: produced))) }
                if status == COMPRESSION_STATUS_END {
                    ended = true
                    return
                }
                if stream.pointee.src_size == 0 && produced < outSize {
                    if final && produced == 0 { throw EngineFailure("unexpected EOF") }
                    if !final { return }
                }
            }
        }
    }
}

/// Inflate `data` whole, keeping at most `limit` bytes of output (the size the entry declares).
func inflateAll(_ data: [UInt8], limit: Int) throws -> [UInt8] {
    var out = [UInt8]()
    out.reserveCapacity(min(limit, MAX_READ_BYTES))
    let inf = try Inflater()
    struct Full: Error {}
    do {
        try inf.push(data, final: true) { piece in
            let room = limit - out.count
            if piece.count >= room {
                out.append(contentsOf: piece.prefix(room))
                throw Full()
            }
            out.append(contentsOf: piece)
        }
    } catch is Full {}
    return out
}

public final class ZipArchive {
    /// Entries by path, and in the order the archive lists them.
    public private(set) var entries = [String: ZipEntry]()
    public private(set) var names = [String]()
    private let src: ByteSource
    /// Entries by lowercased path (the first of any that differ only in case), built on the first miss.
    private var byLower: [String: ZipEntry]?

    private init(_ src: ByteSource) { self.src = src }

    public static func open(_ src: ByteSource) throws -> ZipArchive {
        let zip = ZipArchive(src)
        try zip.readDirectory()
        return zip
    }

    /// The entries in archive order.
    public var orderedEntries: [ZipEntry] { names.compactMap { entries[$0] } }

    private func readDirectory() throws {
        let size = src.size
        let tailLen = min(size, 65557)
        let tail = src.read(size - tailLen, tailLen)
        // The end record is the last thing in the file, followed only by its
        // comment, which may itself contain the record's signature. Prefer a
        // record whose comment runs exactly to the end, then one that points at a
        // central directory, then the last one found.
        var eocd = -1
        var fallback = -1
        var i = tail.count - 22
        while i >= 0 {
            if le32(tail, i) == EOCD_SIG {
                if fallback < 0 { fallback = i }
                if i + 22 + le16(tail, i + 20) == tail.count {
                    eocd = i
                    break
                }
            }
            i -= 1
        }
        if eocd < 0 {
            var i = fallback
            while i >= 0 {
                if le32(tail, i) == EOCD_SIG {
                    let at = le32(tail, i + 16)
                    let sig = at + 4 <= size ? src.read(at, 4) : nil
                    if (sig != nil && sig!.count == 4 && le32(sig!, 0) == CD_SIG) || le16(tail, i + 10) == 0 {
                        eocd = i
                        break
                    }
                }
                i -= 1
            }
            if eocd < 0 { eocd = fallback }
        }
        if eocd < 0 {
            // The directory is the end of the file: a ZIP without it was cut short.
            let start = src.read(0, 4)
            if start.count == 4 && le32(start, 0) == LOCAL_SIG { throw BookError(CUT_SHORT) }
            throw EngineFailure("Not a ZIP file (no end of central directory)")
        }
        var count = le16(tail, eocd + 10)
        var cdSize = le32(tail, eocd + 12)
        var cdOffset = le32(tail, eocd + 16)
        if cdOffset == 0xFFFF_FFFF || count == 0xFFFF {
            // ZIP64: the locator sits right before the EOCD record.
            let loc = eocd - 20
            if loc >= 0 && le32(tail, loc) == ZIP64_LOCATOR_SIG {
                let rec = src.read(le64(tail, loc + 8), 56)
                count = le64(rec, 32)
                cdSize = le64(rec, 40)
                cdOffset = le64(rec, 48)
            }
        }
        let cd = src.read(cdOffset, min(cdSize, max(0, size - cdOffset)))
        var p = 0
        var n = 0
        while n < count && p + 46 <= cd.count {
            n += 1
            if le32(cd, p) != CD_SIG { break }
            let flags = le16(cd, p + 8)
            let method = le16(cd, p + 10)
            var compressedSize = le32(cd, p + 20)
            var size = le32(cd, p + 24)
            let nameLen = le16(cd, p + 28)
            let extraLen = le16(cd, p + 30)
            let commentLen = le16(cd, p + 32)
            var offset = le32(cd, p + 42)
            let nameBytes = Array(cd[min(cd.count, p + 46)..<min(cd.count, p + 46 + nameLen)])
            let name = nameOf(nameBytes, flags)
            // ZIP64 extra field carries the real sizes/offset when the 32-bit ones are maxed out.
            var e = p + 46 + nameLen
            let eEnd = e + extraLen
            while e + 4 <= eEnd {
                let id = le16(cd, e)
                let len = le16(cd, e + 2)
                if id == 1 {
                    var q = e + 4
                    if size == 0xFFFF_FFFF {
                        size = le64(cd, q)
                        q += 8
                    }
                    if compressedSize == 0xFFFF_FFFF {
                        compressedSize = le64(cd, q)
                        q += 8
                    }
                    if offset == 0xFFFF_FFFF { offset = le64(cd, q) }
                }
                e += 4 + len
            }
            if !name.hasSuffix("/") {
                if entries[name] == nil { names.append(name) }
                entries[name] = ZipEntry(name: name, method: method, compressedSize: compressedSize, size: size, offset: offset, encrypted: flags & 1 != 0)
            }
            p += 46 + nameLen + extraLen + commentLen
        }
    }

    /// Look up an entry by path, tolerating case differences (common in sloppy EPUBs).
    public func find(_ path: String) -> ZipEntry? {
        let path = composedName(path)
        if let direct = entries[path] { return direct }
        if byLower == nil {
            var m = [String: ZipEntry]()
            for k in names {
                let lower = k.lowercased()
                if m[lower] == nil { m[lower] = entries[k] }
            }
            byLower = m
        }
        return byLower![path.lowercased()]
    }

    /// How much of an entry's data is really in the file: one that claims to
    /// run past its end (a damaged file, a download cut short) ends where the
    /// file does, as if it had been cut there, instead of being read on as
    /// gigabytes of nothing.
    private func dataInFile(_ e: ZipEntry, _ start: Int) -> Int {
        max(0, min(e.compressedSize, src.size - start))
    }

    public func dataOffset(_ e: ZipEntry) throws -> Int {
        let h = src.read(e.offset, 30)
        if le32(h, 0) != LOCAL_SIG { throw EngineFailure("Bad local header for \(e.name)") }
        return e.offset + 30 + le16(h, 26) + le16(h, 28)
    }

    /// Read and decompress a whole entry. Use for small files (OPF, NCX, images).
    public func read(_ e: ZipEntry) throws -> [UInt8] {
        if let why = unreadable(e) { throw BookError(why) }
        if e.size > MAX_READ_BYTES || e.compressedSize > MAX_READ_BYTES { throw BookError(TOO_BIG) }
        let data = src.read(try dataOffset(e), e.compressedSize)
        if e.method == 0 { return data }
        return try inflateAll(data, limit: e.size)
    }

    /// About the first `n` bytes of an entry, decompressed, reading no more of the file than that takes.
    public func head(_ e: ZipEntry, _ n: Int) throws -> [UInt8] {
        if unreadable(e) != nil { return [] }
        let start = try dataOffset(e)
        let total = dataInFile(e, start)
        if e.method == 0 { return src.read(start, min(n, total)) }
        var got = [UInt8]()
        let inflater = try Inflater()
        // (Read in pieces about the size wanted: a picture's first 4 KB shouldn't cost 16.)
        let piece = min(DEFLATED_SLICE, max(1024, n))
        var pos = 0
        while pos < total && got.count < n && !inflater.finished {
            let len = min(piece, total - pos)
            try inflater.push(src.read(start + pos, len), final: pos + len >= total) { got.append(contentsOf: $0) }
            pos += len
        }
        return Array(got.prefix(n))
    }

    /// Stream an entry's decompressed bytes in slices. `onData` gets each slice;
    /// `between` is called after every compressed slice read, with the fraction done.
    public func stream(_ e: ZipEntry, _ onData: ([UInt8]) throws -> Void, between: ((Double) throws -> Void)? = nil) throws {
        if let why = unreadable(e) { throw BookError(why) }
        let start = try dataOffset(e)
        let total = dataInFile(e, start)
        // Real entries inflate to the size they declare; one that keeps going is a
        // zip bomb that would fill the phone with converted text.
        let limit = min(MAX_ENTRY_BYTES, e.size + SIZE_SLACK)
        if e.size > MAX_ENTRY_BYTES { throw BookError(TOO_BIG) }
        var out = 0
        let inflater = e.method == 8 ? try Inflater() : nil
        // Compressed text comes out about four times bigger: read less of it per slice.
        let slice = inflater != nil ? DEFLATED_SLICE : READ_SLICE
        var pos = 0
        while pos < total {
            let n = min(slice, total - pos)
            let bytes = src.read(start + pos, n)
            pos += n
            if let inflater {
                try inflater.push(bytes, final: pos >= total) { chunk in
                    out += chunk.count
                    if out > limit { throw BookError(TOO_BIG) }
                    try onData(chunk)
                }
            } else {
                try onData(bytes)
            }
            try between?(Double(pos) / Double(total))
        }
        if total == 0, let inflater { try inflater.push([], final: true) { try onData($0) } }
    }
}

/// An entry found from its own header, at the start of a ZIP.
public struct LeadingEntry: Sendable {
    public var name: String
    public var method: Int
    public var compressedSize: Int
    /// Where its data starts.
    public var dataOffset: Int
}

/// The first entries of a ZIP, read from their own headers one after the
/// other: what a file cut short (whose directory, at the end, is gone) holds.
/// Stops at the first entry whose size is only given after its data.
public func leadingEntries(_ src: ByteSource, max: Int = 16) -> [LeadingEntry] {
    var out = [LeadingEntry]()
    var p = 0
    while out.count < max && p + 30 <= src.size {
        let h = src.read(p, 30)
        if h.count < 30 || le32(h, 0) != LOCAL_SIG { break }
        let flags = le16(h, 6)
        let compressedSize = le32(h, 18)
        let nameLen = le16(h, 26)
        let nameBytes = src.read(p + 30, nameLen)
        if nameBytes.count < nameLen { break }
        let dataOffset = p + 30 + nameLen + le16(h, 28)
        out.append(LeadingEntry(name: nameOf(nameBytes, flags), method: le16(h, 8), compressedSize: compressedSize, dataOffset: dataOffset))
        if (flags & 8 != 0 && compressedSize == 0) || compressedSize == 0xFFFF_FFFF { break }
        p = dataOffset + compressedSize
    }
    return out
}

/// Raw read of a stored/deflated entry located by manifest data (ImageRef.zip).
public func readZipData(_ src: ByteSource, _ offset: Int, _ compressedSize: Int, _ size: Int, _ method: Int) throws -> [UInt8] {
    if size > MAX_READ_BYTES || compressedSize > MAX_READ_BYTES { throw BookError(TOO_BIG) }
    let h = src.read(offset, 30)
    let start = offset + 30 + le16(h, 26) + le16(h, 28)
    let data = src.read(start, compressedSize)
    if method == 0 { return data }
    return try inflateAll(data, limit: size)
}
