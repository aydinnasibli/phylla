import Compression
import Foundation

@testable import PhyllaCore

// Test fixtures, built the way test/helpers.ts builds them: books in memory,
// ZIPs written by hand (stored or deflated), and a sink that keeps what a
// conversion writes.

final class MemorySink: BookSink {
    var chunks: [Int: Data] = [:]
    /// What each chunk was reported as while converting.
    var infos: [Int: ChunkInfo] = [:]
    var images: [String: Data] = [:]
    var imagesBase64: [String: String] = [:]
    var bytesWritten = 0
    private let keep: Bool

    init(keep: Bool = true) { self.keep = keep }

    func writeChunk(_ index: Int, json: Data, info: ChunkInfo) throws {
        bytesWritten += json.count
        infos[index] = info
        if keep { chunks[index] = json }
    }

    func writeImage(_ name: String, data: Data) throws {
        images[name] = data
    }

    func writeImageBase64(_ name: String, base64: String) throws {
        imagesBase64[name] = base64
        images[name] = Data(base64Encoded: base64, options: .ignoreUnknownCharacters) ?? Data()
    }

    func blocks() -> [Block] {
        chunks.keys.sorted().flatMap { (try? ChunkJSON.decode(chunks[$0]!)) ?? [] }
    }

    /// The chunk files as written, in order.
    func chunkTexts() -> [String] {
        chunks.keys.sorted().map { String(decoding: chunks[$0]!, as: UTF8.self) }
    }
}

struct Ingested {
    let manifest: Manifest
    let sink: MemorySink
    let blocks: [Block]
}

func ingestBytes(_ bytes: [UInt8], _ name: String) throws -> Ingested {
    let sink = MemorySink()
    let ctx = IngestContext(src: MemoryByteSource(bytes), sink: sink, fallbackTitle: name)
    let manifest = try ingestBook(ctx, name)
    return Ingested(manifest: manifest, sink: sink, blocks: sink.blocks())
}

func enc(_ s: String) -> [UInt8] { Array(s.utf8) }

/// The text of each block, its runs joined.
func texts(_ blocks: [Block]) -> [String] { blocks.map(\.text) }

/// `s` in a one-byte encoding ('windows-1254', 'iso-8859-9'...), from this package's own decoder.
func legacy(_ s: String, _ label: String) -> [UInt8] {
    let e = normalizeEncoding(label)!
    var rev = [String: UInt8]()
    for b in (0...255).reversed() {
        rev[createDecoder(e).decode([UInt8(b)])] = UInt8(b)
    }
    return s.map { ch in
        guard let b = rev[String(ch)] else { fatalError("no \(label) byte for \(ch)") }
        return b
    }
}

// MARK: - ZIP writing

private let crcTable: [UInt32] = (0..<256).map { n -> UInt32 in
    var c = UInt32(n)
    for _ in 0..<8 { c = c & 1 != 0 ? 0xEDB8_8320 ^ (c >> 1) : c >> 1 }
    return c
}

func crc32(_ data: [UInt8]) -> UInt32 {
    var c: UInt32 = 0xFFFF_FFFF
    for b in data { c = crcTable[Int((c ^ UInt32(b)) & 0xFF)] ^ (c >> 8) }
    return c ^ 0xFFFF_FFFF
}

/// Raw DEFLATE, as fflate's deflateSync makes it.
func deflate(_ input: [UInt8]) -> [UInt8] {
    if input.isEmpty { return [0x03, 0x00] }
    let cap = input.count + input.count / 2 + 1024
    var out = [UInt8](repeating: 0, count: cap)
    let n = input.withUnsafeBufferPointer { src in
        out.withUnsafeMutableBufferPointer { dst in
            compression_encode_buffer(dst.baseAddress!, cap, src.baseAddress!, input.count, nil, COMPRESSION_ZLIB)
        }
    }
    precondition(n > 0, "deflate failed")
    return Array(out[0..<n])
}

private func le16Bytes(_ n: Int) -> [UInt8] { [UInt8(n & 255), UInt8((n >> 8) & 255)] }
private func le32Bytes(_ n: Int) -> [UInt8] { [UInt8(n & 255), UInt8((n >> 8) & 255), UInt8((n >> 16) & 255), UInt8((n >> 24) & 255)] }

struct ZipFile {
    var name: String
    var data: [UInt8]
    /// 0: stored, 8: deflated, anything else: written as is with that method number.
    var method = 8
    var flags = 0
    /// The size of its packed data the central directory gives (a damaged file's lie), if not the real one.
    var claims: Int?
    /// The unpacked size the central directory gives, if not the real one.
    var claimsSize: Int?

    init(_ name: String, _ data: [UInt8], method: Int = 8, flags: Int = 0, claims: Int? = nil, claimsSize: Int? = nil) {
        self.name = name
        self.data = data
        self.method = method
        self.flags = flags
        self.claims = claims
        self.claimsSize = claimsSize
    }

    init(_ name: String, _ text: String, method: Int = 8, flags: Int = 0) {
        self.init(name, Array(text.utf8), method: method, flags: flags)
    }
}

/// A ZIP of `files` in this order (fflate's zipSync, or the hand-built one of zipEdge.test.ts).
func zip(_ files: [ZipFile], comment: [UInt8] = []) -> [UInt8] {
    var out = [UInt8]()
    var central = [UInt8]()
    for f in files {
        let packed = f.method == 8 ? deflate(f.data) : f.data
        let name = Array(f.name.utf8)
        let crc = Int(crc32(f.data))
        let offset = out.count
        out += le32Bytes(0x0403_4B50) + le16Bytes(20) + le16Bytes(f.flags) + le16Bytes(f.method) + le16Bytes(0) + le16Bytes(0)
        out += le32Bytes(crc) + le32Bytes(packed.count) + le32Bytes(f.data.count) + le16Bytes(name.count) + le16Bytes(0)
        out += name
        out += packed
        central += le32Bytes(0x0201_4B50) + le16Bytes(20) + le16Bytes(20) + le16Bytes(f.flags) + le16Bytes(f.method) + le16Bytes(0) + le16Bytes(0)
        central += le32Bytes(crc) + le32Bytes(f.claims ?? packed.count) + le32Bytes(f.claimsSize ?? f.data.count) + le16Bytes(name.count)
        central += le16Bytes(0) + le16Bytes(0) + le16Bytes(0) + le16Bytes(0) + le32Bytes(0) + le32Bytes(offset)
        central += name
    }
    let cdOffset = out.count
    out += central
    out += le32Bytes(0x0605_4B50) + le16Bytes(0) + le16Bytes(0) + le16Bytes(files.count) + le16Bytes(files.count)
    out += le32Bytes(central.count) + le32Bytes(cdOffset) + le16Bytes(comment.count) + comment
    return out
}

/// `zipSync({ name: text })`, deflated, in this order.
func zipTexts(_ files: [(String, String)]) -> [UInt8] {
    zip(files.map { ZipFile($0.0, $0.1) })
}

struct EpubParts {
    /// Chapter path under OEBPS/ -> its XHTML (or bytes). In the spine in this order unless `spine` says otherwise.
    var chapters: [(String, [UInt8])]
    /// OPF <metadata> content.
    var metadata: String?
    /// More <item>s for the OPF manifest.
    var items: String?
    /// Spine item ids (chapters are c0, c1...).
    var spine: [String]?
    /// The nav document's body; none if nil.
    var nav: String?
    /// More files, by full path.
    var files: [(String, [UInt8])] = []
    /// OPF <guide> content.
    var guide: String?

    init(
        chapters: [(String, String)], metadata: String? = nil, items: String? = nil, spine: [String]? = nil, nav: String? = nil,
        files: [(String, String)] = [], guide: String? = nil
    ) {
        self.chapters = chapters.map { ($0.0, Array($0.1.utf8)) }
        self.metadata = metadata
        self.items = items
        self.spine = spine
        self.nav = nav
        self.files = files.map { ($0.0, Array($0.1.utf8)) }
        self.guide = guide
    }

    init(
        chapterBytes: [(String, [UInt8])], metadata: String? = nil, items: String? = nil, spine: [String]? = nil, nav: String? = nil,
        fileBytes: [(String, [UInt8])] = [], guide: String? = nil
    ) {
        self.chapters = chapterBytes
        self.metadata = metadata
        self.items = items
        self.spine = spine
        self.nav = nav
        self.files = fileBytes
        self.guide = guide
    }
}

/// A small EPUB 3 from its parts.
func makeEpub(_ o: EpubParts) -> [UInt8] {
    let names = o.chapters.map(\.0)
    var items = names.enumerated().map { "<item id=\"c\($0.offset)\" href=\"\($0.element)\" media-type=\"application/xhtml+xml\"/>" }.joined()
    if o.nav != nil { items += "<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>" }
    items += o.items ?? ""
    let spine = (o.spine ?? names.indices.map { "c\($0)" }).map { "<itemref idref=\"\($0)\"/>" }.joined()
    var f: [ZipFile] = [
        ZipFile("mimetype", "application/epub+zip"),
        ZipFile("META-INF/container.xml", "<container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>"),
        ZipFile(
            "OEBPS/content.opf",
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\"><metadata>\(o.metadata ?? "<dc:title>T</dc:title>")</metadata>"
                + "<manifest>\(items)</manifest><spine>\(spine)</spine>\(o.guide.map { "<guide>\($0)</guide>" } ?? "")</package>"),
    ]
    if let nav = o.nav {
        f.append(ZipFile("OEBPS/nav.xhtml", "<html xmlns:epub=\"http://www.idpf.org/2007/ops\"><body>\(nav)</body></html>"))
    }
    for (n, d) in o.chapters { f.append(ZipFile("OEBPS/\(n.removingPercentEncoding ?? n)", d)) }
    for (n, d) in o.files { f.append(ZipFile(n, d)) }
    // (A name given twice keeps its first place and its last data, as an object's keys do.)
    var seen = [String: Int]()
    var unique = [ZipFile]()
    for file in f {
        if let i = seen[file.name] {
            unique[i] = file
        } else {
            seen[file.name] = unique.count
            unique.append(file)
        }
    }
    return zip(unique)
}

/// An XHTML page with this body (and head).
func xhtml(_ body: String, head: String = "<title>x</title>") -> String {
    "<?xml version=\"1.0\" encoding=\"UTF-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><head>\(head)</head><body>\(body)</body></html>"
}

// MARK: - MOBI building (test/mobiFixture.ts)

private func u16(_ n: Int) -> [UInt8] { [UInt8((n >> 8) & 255), UInt8(n & 255)] }
private func u32(_ n: Int) -> [UInt8] { [UInt8((n >> 24) & 255), UInt8((n >> 16) & 255), UInt8((n >> 8) & 255), UInt8(n & 255)] }

/// PalmDOC compression: literals, escaped byte runs, space+char pairs and back-references.
func palmdocCompress(_ input: [UInt8]) -> [UInt8] {
    var out = [UInt8]()
    var i = 0
    let n = input.count
    while i < n {
        // Longest earlier match (3..10 bytes, up to 2047 back).
        var bestLen = 0
        var bestDist = 0
        if i + 3 <= n {
            var d = 1
            while d <= min(2047, i) {
                var l = 0
                while l < 10 && i + l < n && input[i + l] == input[i - d + l] { l += 1 }
                if l > bestLen {
                    bestLen = l
                    bestDist = d
                    if l == 10 { break }
                }
                d += 1
            }
        }
        if bestLen >= 3 {
            let pair = 0x8000 | (bestDist << 3) | (bestLen - 3)
            out.append(UInt8(pair >> 8))
            out.append(UInt8(pair & 255))
            i += bestLen
            continue
        }
        let c = input[i]
        let next: UInt8? = i + 1 < n ? input[i + 1] : nil
        if c == 0x20, let next, next >= 0x40 && next <= 0x7F {
            out.append(next ^ 0x80)
            i += 2
        } else if c == 0 || (c >= 9 && c <= 0x7F) {
            out.append(c)
            i += 1
        } else {
            // Escape up to 8 bytes that can't be literals.
            var k = 1
            while k < 8 && i + k < n && !(input[i + k] == 0 || (input[i + k] >= 9 && input[i + k] <= 0x7F)) { k += 1 }
            out.append(UInt8(k))
            out.append(contentsOf: input[i..<(i + k)])
            i += k
        }
    }
    return out
}

struct MobiOptions {
    var html: String
    var title: String
    var author: String?
    var lang: String?
    var images: [[UInt8]] = []
    /// EXTH cover offset (index into images).
    var cover: Int?
    var kf8 = false
    /// For KF8: text after the HTML that belongs to another flow (CSS).
    var extraFlow: String?
    var compression = 2
    /// Add multibyte + TBS trailing entries to each text record.
    var trailing = false
    var encryption = 0
}

/// Split UTF-8 bytes into ~4096-byte records without cutting a character.
private func splitRecords(_ bytes: [UInt8]) -> [[UInt8]] {
    var out = [[UInt8]]()
    var p = 0
    while p < bytes.count {
        var end = min(bytes.count, p + 4096)
        while end < bytes.count && bytes[end] & 0xC0 == 0x80 { end -= 1 }
        out.append(Array(bytes[p..<end]))
        p = end
    }
    return out
}

func buildMobi(_ o: MobiOptions) -> [UInt8] {
    let htmlBytes = Array(o.html.utf8)
    let textBytes = o.extraFlow.map { htmlBytes + Array($0.utf8) } ?? htmlBytes
    // Identical records (big generated books repeat text) are compressed once.
    var packed = [[UInt8]: [UInt8]]()
    let textRecs: [[UInt8]] = splitRecords(textBytes).map { r in
        var body = r
        if o.compression == 2 {
            if let c = packed[r] {
                body = c
            } else {
                body = palmdocCompress(r)
                packed[r] = body
            }
        }
        // Trailing data: a multibyte-overlap byte (flag 1) then a 1-byte TBS entry (flag 2).
        return o.trailing ? body + [0x00, 0x81] : body
    }
    let firstImage = o.images.isEmpty ? 0xFFFF_FFFF : textRecs.count + 1
    let fdstIndex = textRecs.count + 1 + o.images.count

    let title = Array(o.title.utf8)
    var exth = [[UInt8]]()
    func addExth(_ type: Int, _ data: [UInt8]) { exth.append(u32(type) + u32(data.count + 8) + data) }
    if let a = o.author { addExth(100, Array(a.utf8)) }
    if let l = o.lang { addExth(524, Array(l.utf8)) }
    if let c = o.cover { addExth(201, u32(c)) }
    addExth(503, title)
    let exthBody = exth.flatMap { $0 }
    let exthLen = 12 + exthBody.count
    let exthPad = (4 - (exthLen % 4)) % 4
    let exthBlock = Array("EXTH".utf8) + u32(exthLen + exthPad) + u32(exth.count) + exthBody + [UInt8](repeating: 0, count: exthPad)

    let headerLength = 232
    let nameOffset = 16 + headerLength + exthBlock.count
    var mobi = [UInt8](repeating: 0, count: headerLength)
    func put(_ off: Int, _ bytes: [UInt8]) { for (k, b) in bytes.enumerated() { mobi[off - 16 + k] = b } }
    put(16, Array("MOBI".utf8))
    put(20, u32(headerLength))
    put(24, u32(2))
    put(28, u32(65001))
    put(32, u32(0x1234_5678))
    put(36, u32(o.kf8 ? 8 : 6))
    var off = 40
    while off < 80 {
        put(off, u32(0xFFFF_FFFF))
        off += 4
    }
    put(80, u32(textRecs.count + 1))
    put(84, u32(nameOffset))
    put(88, u32(title.count))
    put(92, u32(9))
    put(104, u32(o.kf8 ? 8 : 6))
    put(108, u32(firstImage))
    put(128, u32(0x50))
    put(164, u32(0xFFFF_FFFF))
    put(192, o.kf8 ? u32(fdstIndex) : u16(1) + u16(textRecs.count))
    put(196, u32(1))
    put(240, u32(o.trailing ? 3 : 0))
    put(244, u32(0xFFFF_FFFF))

    let palmdoc = u16(o.compression) + [0, 0] + u32(textBytes.count) + u16(textRecs.count) + u16(4096) + u16(o.encryption) + [0, 0]
    let rec0 = palmdoc + mobi + exthBlock + title + [0, 0, 0, 0]

    var records: [[UInt8]] = [rec0] + textRecs + o.images
    if o.kf8 {
        let htmlLen = htmlBytes.count
        let total = textBytes.count
        let sections = o.extraFlow != nil ? [0, htmlLen, htmlLen, total] : [0, total]
        records.append(Array("FDST".utf8) + u32(12) + u32(sections.count / 2) + sections.flatMap { u32($0) })
    }
    // EOF record
    records.append([0xE9, 0x8E, 0x0D, 0x0A])

    // Palm database header + record list.
    var pdbHeader = [UInt8](repeating: 0, count: 78)
    var safe = ""
    for ch in o.title.unicodeScalars {
        let ok = (ch >= "A" && ch <= "Z") || (ch >= "a" && ch <= "z") || (ch >= "0" && ch <= "9")
        safe.unicodeScalars.append(ok ? ch : "_")
    }
    for (k, b) in Array(String(safe.prefix(31)).utf8).enumerated() { pdbHeader[k] = b }
    for (k, b) in Array("BOOKMOBI".utf8).enumerated() { pdbHeader[60 + k] = b }
    for (k, b) in u16(records.count).enumerated() { pdbHeader[76 + k] = b }
    let listLen = records.count * 8 + 2
    var offset = 78 + listLen
    var list = [UInt8]()
    for (k, r) in records.enumerated() {
        list += u32(offset) + [0, UInt8(((2 * k) >> 16) & 255), UInt8(((2 * k) >> 8) & 255), UInt8((2 * k) & 255)]
        offset += r.count
    }
    list += [0, 0]
    var out = pdbHeader + list
    out.reserveCapacity(offset)
    for r in records { out += r }
    return out
}

/// A tiny but real JPEG header so image sniffing recognises it.
func fakeJpeg(_ seed: Int) -> [UInt8] {
    [0xFF, 0xD8, 0xFF, 0xE0, 0, 16, 0x4A, 0x46, 0x49, 0x46, 0, 1, UInt8(seed & 255), 0, 0, 0xFF, 0xD9]
}

/// The repo's shared/assets folder (fonts, hyphenation patterns).
let assetsDir: URL = URL(fileURLWithPath: #filePath)
    .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
    .deletingLastPathComponent().deletingLastPathComponent()
    .appendingPathComponent("shared/assets")

extension String {
    func repeated(_ n: Int) -> String { String(repeating: self, count: n) }
}
