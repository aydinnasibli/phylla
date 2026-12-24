import Foundation

// Kindle formats: MOBI (Mobipocket / KF7) and AZW3 (KF8), both stored in a
// Palm database. Text records are decompressed one at a time (PalmDOC LZ77)
// and streamed through the same HTML converter as EPUB chapters; images stay
// in the file and are read when shown.
//
// Combined .mobi files (KF7 + KF8 sections) are read from their KF7 part,
// which holds the full text in plain HTML. Standalone AZW3 files store KF8
// "skeleton + fragments" text whose raw order is reading order, so it can be
// streamed the same way. DRM-protected and HUFF/CDIC-compressed books are
// reported as unsupported.

private let NO_INDEX = 0xFFFF_FFFF

/// A BookError from the Kindle reader.
func MobiError(_ message: String) -> BookError { BookError(message, kindle: true) }

private struct Pdb {
    /// Start offset of each record, plus the file size as a final entry.
    var offsets: [Int]
    var type: String
    var creator: String
}

private func ascii(_ b: [UInt8], _ from: Int, _ to: Int) -> String {
    var s = String.UnicodeScalarView()
    var i = from
    while i < to && i < b.count {
        s.append(Unicode.Scalar(b[i]))
        i += 1
    }
    return String(s)
}

private func readPdb(_ src: ByteSource) throws -> Pdb {
    let head = src.read(0, 78)
    if head.count < 78 { throw MobiError(CUT_SHORT) }
    let type = ascii(head, 60, 64)
    let creator = ascii(head, 64, 68)
    let count = be16(head, 76)
    let list = src.read(78, count * 8)
    if list.count < count * 8 { throw MobiError(CUT_SHORT) }
    var offsets = [Int]()
    offsets.reserveCapacity(count + 1)
    for i in 0..<count { offsets.append(be32(list, i * 8)) }
    offsets.append(src.size)
    return Pdb(offsets: offsets, type: type, creator: creator)
}

public func isMobi(_ src: ByteSource) -> Bool {
    // (Even cut short before its list of records: then it's told it's damaged.)
    if src.size < 68 { return false }
    let tc = ascii(src.read(60, 8), 0, 8)
    return tc == "BOOKMOBI" || tc == "TEXtREAd"
}

private struct Header {
    /// Record index of this header (0, or the KF8 boundary).
    var base: Int
    var compression: Int
    var textLength: Int
    var textRecords: Int
    var encryption: Int
    var encoding = 1252
    /// Mobipocket header version; 0 for plain PalmDOC text (no MOBI header).
    var version = 0
    var firstImage = NO_INDEX
    var extraFlags = 0
    /// KF8: bytes of the main (HTML) flow; CSS and other flows follow it.
    var fdst = NO_INDEX
    var title = ""
    var exth = [Int: [[UInt8]]]()
}

private func readHeader(_ src: ByteSource, _ pdb: Pdb, _ index: Int) -> Header {
    let start = pdb.offsets[index]
    let rec = index + 1 < pdb.offsets.count ? src.read(start, pdb.offsets[index + 1] - start) : []
    var h = Header(base: index, compression: be16(rec, 0), textLength: be32(rec, 4), textRecords: be16(rec, 8), encryption: be16(rec, 12))
    // Plain PalmDOC.
    if rec.count < 20 || ascii(rec, 16, 20) != "MOBI" { return h }
    let headerLength = be32(rec, 20)
    h.encoding = be32(rec, 28)
    h.version = be32(rec, 36)
    h.firstImage = be32(rec, 108)
    if headerLength >= 0xE4 { h.extraFlags = be16(rec, 242) }
    if h.version >= 8 && headerLength >= 0xB8 { h.fdst = be32(rec, 192) }
    let nameOffset = be32(rec, 84)
    let nameLength = be32(rec, 88)
    let dec = createDecoder(h.encoding == 65001 ? .utf8 : .windows1252, false)
    if nameOffset != 0 && nameOffset + nameLength <= rec.count {
        h.title = dec.decode(Array(rec[nameOffset..<(nameOffset + nameLength)])).jsTrimmed
    }
    // EXTH block: metadata like author, language, cover.
    if be32(rec, 128) & 0x40 != 0 {
        var p = 16 + headerLength
        if ascii(rec, p, p + 4) == "EXTH" {
            let count = be32(rec, p + 8)
            p += 12
            var i = 0
            while i < count && p + 8 <= rec.count {
                let type = be32(rec, p)
                let len = be32(rec, p + 4)
                if len < 8 { break }
                let data = Array(rec[min(rec.count, p + 8)..<min(rec.count, p + len)])
                h.exth[type, default: []].append(data)
                p += len
                i += 1
            }
        }
    }
    return h
}

/// Undo PalmDOC (LZ77-style) compression of one text record.
public func palmdocDecompress(_ data: [UInt8]) -> [UInt8] {
    let cap = data.count * 8 + 16
    var out = [UInt8](repeating: 0, count: cap)
    var o = 0
    var i = 0
    let n = data.count
    // A copy reaching before the start, or past the end of the room, reads 0 and writes nothing (as a typed array does).
    @inline(__always) func put(_ v: UInt8) {
        if o < cap { out[o] = v }
        o += 1
    }
    while i < n {
        let c = data[i]
        i += 1
        if c == 0 || (c >= 9 && c <= 0x7F) {
            put(c)
        } else if c <= 8 {
            var k = 0
            while k < Int(c) && i < n {
                put(data[i])
                i += 1
                k += 1
            }
        } else if c >= 0xC0 {
            put(0x20)
            put(c ^ 0x80)
        } else {
            let next = i < n ? Int(data[i]) : 0
            i += 1
            let pair = ((Int(c) << 8) | next) & 0x3FFF
            let dist = pair >> 3
            let len = (pair & 7) + 3
            for _ in 0..<len {
                let from = o - dist
                put(from >= 0 && from < cap ? out[from] : 0)
            }
        }
    }
    return Array(out[0..<min(o, cap)])
}

/// Bytes at the end of a text record that aren't text (indexing data).
public func trailingSize(_ rec: [UInt8], _ flags: Int) -> Int {
    var size = 0
    var f = flags >> 1
    while f != 0 {
        if f & 1 != 0 {
            // A backwards varint: 7 bits per byte, the highest byte has bit 7 set.
            var value = 0
            var shift = 0
            var end = rec.count - size
            while end > 0 {
                let v = byteAt(rec, end - 1)
                value |= (v & 0x7F) << shift
                shift += 7
                end -= 1
                if v & 0x80 != 0 || shift >= 28 { break }
            }
            size += value
        }
        f >>= 1
    }
    if flags & 1 != 0 { size += (byteAt(rec, rec.count - size - 1) & 3) + 1 }
    return size
}

private func sniffImageExt(_ head: [UInt8]) -> String? {
    if byteAt(head, 0) == 0xFF && byteAt(head, 1) == 0xD8 { return "jpg" }
    if byteAt(head, 0) == 0x89 && byteAt(head, 1) == 0x50 && byteAt(head, 2) == 0x4E && byteAt(head, 3) == 0x47 { return "png" }
    if byteAt(head, 0) == 0x47 && byteAt(head, 1) == 0x49 && byteAt(head, 2) == 0x46 { return "gif" }
    if byteAt(head, 0) == 0x42 && byteAt(head, 1) == 0x4D { return "bmp" }
    return nil
}

/// Kindle base-32 numbers ("kindle:embed:000A") use 0-9A-V.
private func base32(_ s: Substring) -> Int {
    var n = 0
    for c in s.utf8 {
        let d = c <= 0x39 ? Int(c) - 0x30 : Int(c | 32) - 0x61 + 10
        n = min(n * 32 + d, Int(Int32.max))
    }
    return n
}

private func exthString(_ h: Header, _ type: Int) -> String {
    guard let v = h.exth[type] else { return "" }
    let dec = createDecoder(h.encoding == 65001 ? .utf8 : .windows1252, false)
    return v.map { dec.decode($0).jsTrimmed }.filter { !$0.isEmpty }.joined(separator: ", ")
}

private func exthNumber(_ h: Header, _ type: Int) -> Int? {
    guard let v = h.exth[type]?.first, v.count >= 4 else { return nil }
    return be32(v, 0)
}

/// `^recindex:(\d+)$` -> the number; `^kindle:embed:([0-9A-Va-v]+)` -> its base-32 number.
private func kindleImageNumber(_ src: String) -> Int? {
    if src.hasPrefix("recindex:") {
        let digits = src.dropFirst(9)
        guard !digits.isEmpty, digits.utf8.allSatisfy({ $0 >= 0x30 && $0 <= 0x39 }) else { return nil }
        return Int(digits.prefix(15)) ?? Int(Int32.max)
    }
    if src.hasPrefix("kindle:embed:") {
        let rest = src.dropFirst(13)
        let digits = rest.prefix(while: { c in
            guard let a = c.asciiValue else { return false }
            return (a >= 0x30 && a <= 0x39) || (a >= 0x41 && a <= 0x56) || (a >= 0x61 && a <= 0x76)
        })
        return digits.isEmpty ? nil : base32(digits)
    }
    return nil
}

func ingestMobi(_ ctx: IngestContext) throws -> Manifest {
    let src = ctx.src
    let pdb = try readPdb(src)
    // The list of records at the start still names those a file cut short (a
    // download that didn't finish) has lost: its header, or text, runs past the
    // end. (Pictures after the text can go missing alone.)
    func runsPast(_ index: Int) -> Bool { index + 1 < pdb.offsets.count && pdb.offsets[index + 1] > src.size }
    if runsPast(0) { throw MobiError(CUT_SHORT) }
    let h = readHeader(src, pdb, 0)
    if h.encryption != 0 { throw MobiError(DRM_MESSAGE) }
    if h.compression == 17480 { throw MobiError("This Kindle book uses HUFF/CDIC compression, which isn’t supported yet.") }
    if h.compression != 1 && h.compression != 2 { throw MobiError("Unknown Kindle compression (\(h.compression)).") }
    let count = min(h.textRecords, pdb.offsets.count - 2 - h.base)
    if count > 0 && runsPast(h.base + count) { throw MobiError(CUT_SHORT) }

    let kf8 = h.version >= 8
    let title = cleanText(exthString(h, 503).nonEmpty ?? h.title.nonEmpty ?? ctx.fallbackTitle)
    let author = cleanText(exthString(h, 100))
    let lang = exthString(h, 524)

    let w = BookWriter(ctx.sink)
    var images = [String: ImageRef]()
    let firstImage = h.firstImage != NO_INDEX ? h.base + h.firstImage : -1

    // Each picture's page space, from the size the start of its record gives.
    var imageSpace = [String: Double]()
    let probe = PictureProbe()
    func imageRef(_ recIndex: Int) -> String? {
        if firstImage < 0 || recIndex < firstImage || recIndex >= pdb.offsets.count - 1 { return nil }
        let key = "rec:\(recIndex)"
        if images[key] == nil {
            let off = pdb.offsets[recIndex]
            let len = pdb.offsets[recIndex + 1] - off
            let head = src.read(off, min(len, 4 * 1024))
            guard let ext = sniffImageExt(head) else { return nil }
            images[key] = .pdb(offset: off, length: len, ext: ext)
            if let lines = probe.lines(head, len, { n in src.read(off, min(len, n)) }) { imageSpace[key] = lines }
        }
        return key
    }

    // Cover for the library.
    var cover: String?
    var coverFile: String?
    if let coverOffset = exthNumber(h, 201), firstImage >= 0, let key = imageRef(firstImage + coverOffset), case .pdb(let off, let len, let ext)? = images[key] {
        let file = "cover.\(ext)"
        if (try? ctx.sink.writeImage(file, data: Data(src.read(off, len)))) != nil {
            coverFile = file
            images["__cover"] = .file(file)
            cover = "__cover"
        }
    }
    ctx.meta?(BookMeta(title: title, author: author.isEmpty ? nil : author, coverFile: coverFile))

    let html = HtmlToBlocks(
        w,
        HtmlOptions(
            image: { src2 in
                // KF7: <img recindex="00012">, KF8: src="kindle:embed:000C?mime=image/jpeg" (1-based).
                guard let n = kindleImageNumber(src2) else { return nil }
                return imageRef(firstImage + n - 1)
            },
            imageLines: { imageSpace[$0] }
        ))
    let tok = MarkupTokenizer(html)
    let decoder = createDecoder(h.encoding == 65001 || kf8 ? .utf8 : .windows1252)

    // KF8 keeps stylesheets after the HTML in the same text; stop where the HTML flow ends.
    var textEnd = Int.max
    if kf8 && h.fdst != NO_INDEX {
        let fi = h.base + h.fdst
        if fi < pdb.offsets.count - 1 {
            let fdst = src.read(pdb.offsets[fi], min(64, pdb.offsets[fi + 1] - pdb.offsets[fi]))
            if ascii(fdst, 0, 4) == "FDST" && be32(fdst, 8) > 0 { textEnd = be32(fdst, 16) }
        }
    }
    var done = 0
    // Plain PalmDOC (.pdb/.prc without a MOBI header) is text, not HTML: escape
    // it and make each line a paragraph, as for a .txt file.
    let plain = h.version == 0
    func feed(_ t: String) {
        if !plain { return tok.feed(t) }
        tok.feed(
            t.replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;")
                .replacingOccurrences(of: "\r\n", with: "</p><p>").replacingOccurrences(of: "\n", with: "</p><p>"))
    }
    if plain { tok.feed("<p>") }

    if count >= 1 {
        for i in 1...count {
            let idx = h.base + i
            let start = pdb.offsets[idx]
            var rec = src.read(start, pdb.offsets[idx + 1] - start)
            let trail = trailingSize(rec, h.extraFlags)
            if trail > 0 && trail < rec.count { rec.removeLast(trail) }
            var text = h.compression == 2 ? palmdocDecompress(rec) : rec
            if textEnd != Int.max && done + text.count > textEnd { text = Array(text.prefix(max(0, textEnd - done))) }
            done += text.count
            feed(decoder.decode(text))
            if done >= textEnd { break }
            ctx.progress(Double(i) / Double(count))
            try ctx.checkpoint()
            try w.check()
            probe.reset()
        }
    }
    feed(decoder.end())
    if plain { tok.feed("</p>") }
    tok.end()
    html.finish()
    try w.finish()
    try ctx.checkpoint()

    return Manifest(
        v: ENGINE_VERSION, format: kf8 ? .azw3 : .mobi, title: title, author: author, lang: bookLanguage(lang, w.textSample()),
        totalBlocks: w.totalBlocks, totalChars: w.totalChars, chunks: w.chunks, weights: w.weights, opens: w.opens, toc: w.headings,
        images: images, cover: cover)
}

extension String {
    /// Nil when empty (JavaScript's `s || fallback`).
    var nonEmpty: String? { isEmpty ? nil : self }
}
