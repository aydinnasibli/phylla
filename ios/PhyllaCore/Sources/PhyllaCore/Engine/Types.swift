import Foundation

// The normalized book format every source format is converted into.
//
// A book is a flat sequence of blocks (paragraphs, headings, images...),
// stored on disk in chunks of a few tens of KB. The reader only ever loads the
// chunks around the current position, which is what keeps enormous books fast.
//
// The JSON shapes here are shared with the web page, the Android port and
// backups: keys and union shapes must stay exactly as they are.

/// Inline style bits.
public enum Style {
    public static let bold = 1
    public static let italic = 2
    public static let mono = 4
    public static let sup = 8
    public static let sub = 16
    /// Part of an internal link (footnote reference); the target is the run's `link`.
    public static let link = 32
    /// Small capitals (from the book's own styles).
    public static let smallCaps = 64
}

/// A run of text. On disk: a plain string, `[text, style]`, or `[text, style, link]`.
public struct Run: Hashable, Sendable {
    public var text: String
    public var style: Int
    public var link: String?

    public init(_ text: String, _ style: Int = 0, _ link: String? = nil) {
        self.text = text
        self.style = style
        self.link = link
    }

    /// `makeRun`: a link marks the run as one (LINK); an empty link is none.
    public static func make(_ text: String, _ style: Int, _ link: String? = nil) -> Run {
        if let link, !link.isEmpty { return Run(text, style | Style.link, link) }
        return Run(text, style, nil)
    }
}

extension Run: Codable {
    public init(from decoder: Decoder) throws {
        if let c = try? decoder.singleValueContainer(), let s = try? c.decode(String.self) {
            self.init(s)
            return
        }
        var a = try decoder.unkeyedContainer()
        let text = try a.decode(String.self)
        let style = a.isAtEnd ? 0 : Int(try a.decode(Double.self))
        let link = a.isAtEnd ? nil : try a.decodeNil() ? nil : try a.decode(String.self)
        self.init(text, style, link)
    }

    public func encode(to encoder: Encoder) throws {
        if let link {
            var a = encoder.unkeyedContainer()
            try a.encode(text)
            try a.encode(style)
            try a.encode(link)
        } else if style != 0 {
            var a = encoder.unkeyedContainer()
            try a.encode(text)
            try a.encode(style)
        } else {
            var c = encoder.singleValueContainer()
            try c.encode(text)
        }
    }
}

public enum BlockKind: String, Codable, Sendable {
    case p  // paragraph
    case h  // heading, level in `l`
    case q  // quote / epigraph / cite
    case v  // verse line
    case pre  // preformatted
    case sp  // empty line
    case hr  // separator
    case img  // image, key into Manifest.images in `s`
}

public enum BlockAlign: String, Codable, Sendable {
    case center = "c"
    case right = "r"
}

public struct Block: Hashable, Sendable, Codable {
    public var k: BlockKind
    public var r: [Run]?
    /// Heading level 1..6.
    public var l: Int?
    /// Continuation of the previous block (a long paragraph split for speed): no indent, no gap.
    public var c: Int?
    /// Image key.
    public var s: String?
    /// Alignment the book's own styles give it.
    public var a: BlockAlign?

    public init(k: BlockKind, r: [Run]? = nil, l: Int? = nil, c: Int? = nil, s: String? = nil, a: BlockAlign? = nil) {
        self.k = k
        self.r = r
        self.l = l
        self.c = c
        self.s = s
        self.a = a
    }

    /// Continues the paragraph before it.
    public var isContinuation: Bool { (c ?? 0) != 0 }

    /// `blockText`: all its runs' text.
    public var text: String {
        guard let r else { return "" }
        if r.count == 1 { return r[0].text }
        var s = ""
        for run in r { s += run.text }
        return s
    }

    /// `blockLength`: UTF-16 length for progress math; non-text blocks count as one character.
    public var length: Int {
        guard let r else { return 1 }
        var n = 0
        for run in r { n += run.text.utf16.count }
        return max(n, 1)
    }

    enum CodingKeys: String, CodingKey { case k, r, l, c, s, a }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let raw = try c.decode(String.self, forKey: .k)
        k = BlockKind(rawValue: raw) ?? .p
        r = try c.decodeIfPresent([Run].self, forKey: .r)
        l = try c.decodeIfPresent(Double.self, forKey: .l).map { Int($0) }
        self.c = try c.decodeIfPresent(Double.self, forKey: .c).map { Int($0) }
        s = try c.decodeIfPresent(String.self, forKey: .s)
        a = try? c.decodeIfPresent(BlockAlign.self, forKey: .a)
    }
}

public func blockText(_ b: Block) -> String { b.text }
public func blockLength(_ b: Block) -> Int { b.length }

public struct TocEntry: Hashable, Sendable, Codable {
    /// Title
    public var t: String
    /// Depth, 0-based
    public var l: Int
    /// Global block index
    public var b: Int

    public init(t: String, l: Int, b: Int) {
        self.t = t
        self.l = l
        self.b = b
    }
}

/// Where an image lives: inside the source zip, inside the Palm database, or already extracted to a file.
public enum ImageRef: Hashable, Sendable {
    /// [offset of the local header, compressed size, size, method]
    case zip(offset: Int, compressedSize: Int, size: Int, method: Int, ext: String)
    /// [offset, length]
    case pdb(offset: Int, length: Int, ext: String)
    case file(String)

    public var fileName: String? {
        if case .file(let f) = self { return f }
        return nil
    }
}

extension ImageRef: Codable {
    enum CodingKeys: String, CodingKey { case zip, pdb, file, ext }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        if let f = try c.decodeIfPresent(String.self, forKey: .file) {
            self = .file(f)
        } else if let z = try c.decodeIfPresent([Double].self, forKey: .zip), z.count >= 4 {
            self = .zip(offset: Int(z[0]), compressedSize: Int(z[1]), size: Int(z[2]), method: Int(z[3]), ext: try c.decodeIfPresent(String.self, forKey: .ext) ?? "jpg")
        } else if let p = try c.decodeIfPresent([Double].self, forKey: .pdb), p.count >= 2 {
            self = .pdb(offset: Int(p[0]), length: Int(p[1]), ext: try c.decodeIfPresent(String.self, forKey: .ext) ?? "jpg")
        } else {
            throw DecodingError.dataCorrupted(.init(codingPath: c.codingPath, debugDescription: "image ref"))
        }
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        switch self {
        case .zip(let o, let cs, let s, let m, let ext):
            try c.encode([o, cs, s, m], forKey: .zip)
            try c.encode(ext, forKey: .ext)
        case .pdb(let o, let l, let ext):
            try c.encode([o, l], forKey: .pdb)
            try c.encode(ext, forKey: .ext)
        case .file(let f):
            try c.encode(f, forKey: .file)
        }
    }
}

public enum BookFormat: String, Codable, Sendable {
    case epub, fb2, txt, mobi, azw3
}

/// Version of the converters' output, saved in each book's manifest. Bump it
/// whenever the same file would come out as different blocks (split, merged,
/// dropped or reordered): highlights, bookmarks and reading positions are
/// block numbers, so a book converted again by a newer version needs its
/// annotations moved along (by their saved text) or they land elsewhere.
public let ENGINE_VERSION = 3

public struct Manifest: Hashable, Sendable, Codable {
    /// ENGINE_VERSION of the converter that made it.
    public var v: Int
    public var format: BookFormat
    public var title: String
    public var author: String
    /// Two-letter language code ('en', 'tr').
    public var lang: String?
    public var totalBlocks: Int
    public var totalChars: Int
    /// One entry per chunk: [first global block index, chars before the chunk].
    public var chunks: [[Int]]
    /// One per chunk: how much page space it takes, in estimated lines.
    public var weights: [Int]?
    /// The chunks that start a chapter (cut where the book starts one, not for size).
    public var opens: [Int]?
    /// Link targets that aren't notes -> the block they're in.
    public var anchors: [String: Int]?
    /// Where in its block an anchor is, when it isn't at the block's start (UTF-16 offset).
    public var anchorOffsets: [String: Int]?
    public var toc: [TocEntry]
    public var images: [String: ImageRef]
    public var cover: String?
    /// Link target -> [first block, end block) of the note/section it points at.
    public var notes: [String: [Int]]?

    public init(
        v: Int = ENGINE_VERSION, format: BookFormat, title: String, author: String, lang: String? = nil, totalBlocks: Int, totalChars: Int,
        chunks: [[Int]], weights: [Int]? = nil, opens: [Int]? = nil, anchors: [String: Int]? = nil, anchorOffsets: [String: Int]? = nil,
        toc: [TocEntry], images: [String: ImageRef], cover: String? = nil, notes: [String: [Int]]? = nil
    ) {
        self.v = v
        self.format = format
        self.title = title
        self.author = author
        self.lang = lang
        self.totalBlocks = totalBlocks
        self.totalChars = totalChars
        self.chunks = chunks
        self.weights = weights
        self.opens = opens
        self.anchors = anchors
        self.anchorOffsets = anchorOffsets
        self.toc = toc
        self.images = images
        self.cover = cover
        self.notes = notes
    }

    enum CodingKeys: String, CodingKey {
        case v, format, title, author, lang, totalBlocks, totalChars, chunks, weights, opens, anchors, anchorOffsets, toc, images, cover, notes
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        v = Int(try c.decodeIfPresent(Double.self, forKey: .v) ?? 0)
        format = (try? c.decode(BookFormat.self, forKey: .format)) ?? .epub
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        author = try c.decodeIfPresent(String.self, forKey: .author) ?? ""
        lang = try c.decodeIfPresent(String.self, forKey: .lang)
        totalBlocks = Int(try c.decodeIfPresent(Double.self, forKey: .totalBlocks) ?? 0)
        totalChars = Int(try c.decodeIfPresent(Double.self, forKey: .totalChars) ?? 0)
        chunks = try c.decode([[Double]].self, forKey: .chunks).map { $0.map { Int($0) } }
        weights = try c.decodeIfPresent([Double].self, forKey: .weights)?.map { Int($0.rounded()) }
        opens = try c.decodeIfPresent([Double].self, forKey: .opens)?.map { Int($0) }
        anchors = try c.decodeIfPresent([String: Double].self, forKey: .anchors)?.mapValues { Int($0) }
        anchorOffsets = try c.decodeIfPresent([String: Double].self, forKey: .anchorOffsets)?.mapValues { Int($0) }
        toc = try c.decodeIfPresent([TocEntry].self, forKey: .toc) ?? []
        images = try c.decodeIfPresent([String: ImageRef].self, forKey: .images) ?? [:]
        cover = try c.decodeIfPresent(String.self, forKey: .cover)
        notes = try c.decodeIfPresent([String: [Double]].self, forKey: .notes)?.mapValues { $0.map { Int($0) } }
    }

    /// First block and characters before chunk `i`.
    public func chunkStart(_ i: Int) -> (block: Int, chars: Int) {
        let c = chunks[i]
        return (c.count > 0 ? c[0] : 0, c.count > 1 ? c[1] : 0)
    }
}

public struct ChunkFile: Codable, Sendable {
    public var b: [Block]
}

/// A reading position: block index plus character (UTF-16) offset within that block.
public struct Position: Hashable, Sendable, Codable {
    public var b: Int
    public var o: Int

    public init(b: Int, o: Int) {
        self.b = b
        self.o = o
    }

    enum CodingKeys: String, CodingKey { case b, o }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        b = Int(try c.decode(Double.self, forKey: .b))
        o = Int(try c.decodeIfPresent(Double.self, forKey: .o) ?? 0)
    }
}

/// Cut runs to the [start, end) character (UTF-16) range.
public func sliceRuns(_ runs: [Run], _ start: Int, _ end: Int) -> [Run] {
    var out = [Run]()
    var pos = 0
    for r in runs {
        let len = r.text.utf16.count
        let rs = pos
        let re = pos + len
        pos = re
        if re <= start { continue }
        if rs >= end { break }
        let piece = r.text.jsSlice(max(0, start - rs), min(len, end - rs))
        if piece.isEmpty { continue }
        out.append(Run.make(piece, r.style & ~Style.link, r.link))
    }
    return out
}

/// Chunks of a book as the reader page and the search read them.
public enum ChunkJSON {
    public static func decode(_ data: Data) throws -> [Block] {
        try JSONDecoder().decode(ChunkFile.self, from: data).b
    }

    /// `JSON.stringify({ b: blocks })`, with the TypeScript key order.
    public static func encode(_ blocks: [Block]) -> Data {
        var out = [UInt8]()
        out.reserveCapacity(blocks.count * 120)
        out.append(contentsOf: Array("{\"b\":[".utf8))
        for (i, b) in blocks.enumerated() {
            if i > 0 { out.append(0x2C) }
            write(b, to: &out)
        }
        out.append(contentsOf: [0x5D, 0x7D])
        return Data(out)
    }

    static func write(_ b: Block, to out: inout [UInt8]) {
        out.append(contentsOf: Array("{\"k\":\"".utf8))
        out.append(contentsOf: Array(b.k.rawValue.utf8))
        out.append(0x22)
        if let r = b.r {
            out.append(contentsOf: Array(",\"r\":[".utf8))
            for (i, run) in r.enumerated() {
                if i > 0 { out.append(0x2C) }
                if let link = run.link {
                    out.append(0x5B)
                    writeJSONString(run.text, to: &out)
                    out.append(0x2C)
                    out.append(contentsOf: Array(String(run.style).utf8))
                    out.append(0x2C)
                    writeJSONString(link, to: &out)
                    out.append(0x5D)
                } else if run.style != 0 {
                    out.append(0x5B)
                    writeJSONString(run.text, to: &out)
                    out.append(0x2C)
                    out.append(contentsOf: Array(String(run.style).utf8))
                    out.append(0x5D)
                } else {
                    writeJSONString(run.text, to: &out)
                }
            }
            out.append(0x5D)
        }
        if let l = b.l {
            out.append(contentsOf: Array(",\"l\":".utf8))
            out.append(contentsOf: Array(String(l).utf8))
        }
        if let c = b.c {
            out.append(contentsOf: Array(",\"c\":".utf8))
            out.append(contentsOf: Array(String(c).utf8))
        }
        if let s = b.s {
            out.append(contentsOf: Array(",\"s\":".utf8))
            writeJSONString(s, to: &out)
        }
        if let a = b.a {
            out.append(contentsOf: Array(",\"a\":\"".utf8))
            out.append(contentsOf: Array(a.rawValue.utf8))
            out.append(0x22)
        }
        out.append(0x7D)
    }
}
