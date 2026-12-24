import Foundation

// A picture's size in pixels from the first bytes of its file (JPEG, PNG,
// GIF, WebP, BMP), without decoding it: how much of a page it takes decides
// its share of the page numbers (see blockWeight in Writer.swift).

/// Width and height, or nil if the bytes don't say (another format, or the size comes later in the file).
public func pictureSize(_ b: [UInt8]) -> (width: Int, height: Int)? {
    if b.count < 26 { return nil }
    // PNG: the IHDR chunk comes first.
    if b[0] == 0x89 && b[1] == 0x50 && b[2] == 0x4E && b[3] == 0x47 { return valid(be32(b, 16), be32(b, 20)) }
    // GIF87a / GIF89a: the logical screen.
    if b[0] == 0x47 && b[1] == 0x49 && b[2] == 0x46 { return valid(le16(b, 6), le16(b, 8)) }
    // BMP: BITMAPINFOHEADER (height negative for top-down).
    if b[0] == 0x42 && b[1] == 0x4D { return valid(abs(Int(Int32(truncatingIfNeeded: le32(b, 18)))), abs(Int(Int32(truncatingIfNeeded: le32(b, 22))))) }
    // WebP: RIFF....WEBP then a VP8 / VP8L / VP8X chunk.
    if b[0] == 0x52 && b[1] == 0x49 && b[8] == 0x57 && b[9] == 0x45 && b.count >= 30 {
        let kind = String(decoding: b[12..<16], as: UTF8.self)
        let x = b.map { Int($0) }
        if kind == "VP8 " { return valid(le16(b, 26) & 0x3FFF, le16(b, 28) & 0x3FFF) }
        if kind == "VP8L" {
            return valid(1 + (((x[22] & 0x3F) << 8) | x[21]), 1 + (((x[24] & 0xF) << 10) | (x[23] << 2) | ((x[22] & 0xC0) >> 6)))
        }
        if kind == "VP8X" { return valid(1 + (x[24] | (x[25] << 8) | (x[26] << 16)), 1 + (x[27] | (x[28] << 8) | (x[29] << 16))) }
        return nil
    }
    // JPEG: walk the segments to the first start-of-frame.
    if b[0] == 0xFF && b[1] == 0xD8 {
        var i = 2
        while i + 9 < b.count {
            if b[i] != 0xFF {
                i += 1
                continue
            }
            let m = b[i + 1]
            if m == 0xFF {
                i += 1
                continue
            }
            if m == 0xD8 || m == 0x01 || (m >= 0xD0 && m <= 0xD7) {
                i += 2
                continue
            }
            if m >= 0xC0 && m <= 0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC { return valid(be16(b, i + 7), be16(b, i + 5)) }
            i += 2 + be16(b, i + 2)
        }
    }
    return nil
}

private func valid(_ w: Int, _ h: Int) -> (width: Int, height: Int)? {
    w > 0 && h > 0 && w < 100_000 && h < 100_000 ? (w, h) : nil
}

/// Bytes of pictures read for their sizes between two checkpoints.
private let PROBE_BUDGET = 64 * 1024
/// How much of a JPEG is read when its size comes after its metadata.
private let JPEG_MORE = 16 * 1024

/// The page space pictures take, from the sizes their first bytes give.
/// Reading (and inflating) them happens in the middle of a slice of text, so
/// only so much is read between two checkpoints; past that a picture counts
/// as an average one. (A chapter of 300 photos would otherwise take long.)
final class PictureProbe {
    private var budget = PROBE_BUDGET

    /// There's some of the budget left: a picture's first bytes may be read.
    var open: Bool { budget > 0 }

    /// A checkpoint came: the budget starts over.
    func reset() { budget = PROBE_BUDGET }

    /// The lines (pictureLines) a picture of `total` bytes takes, from its first
    /// bytes `head`; nil if they don't say. A JPEG's size can come after
    /// its metadata: `more(n)` gives its first n bytes, read if there's room.
    func lines(_ head: [UInt8], _ total: Int, _ more: (Int) -> [UInt8]) -> Double? {
        budget -= head.count
        var size = pictureSize(head)
        if size == nil && head.first == 0xFF && total > head.count && budget >= JPEG_MORE {
            let longer = more(JPEG_MORE)
            budget -= longer.count
            size = pictureSize(longer)
        }
        guard let size else { return nil }
        return pictureLines(Double(size.width), Double(size.height))
    }
}
