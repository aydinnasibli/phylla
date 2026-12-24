import Foundation

// Collects inline text into blocks and blocks into chunk files.

/// Target characters per chunk file (~10-15 pages).
public let CHUNK_CHARS = 30_000
/// Most blocks per chunk file (many short lines: a contents list, verse).
public let CHUNK_BLOCKS = 600
/// Paragraphs longer than this are split so no single text view is ever huge.
public let MAX_BLOCK = 2_000

/// The white space the converters collapse: `[ \t\n\r\f\v]`.
@inline(__always) func isWs(_ c: UInt16) -> Bool {
    c == 32 || c == 10 || c == 13 || c == 9 || c == 12 || c == 11
}

@inline(__always) func isWsByte(_ c: UInt8) -> Bool {
    c == 32 || c == 10 || c == 13 || c == 9 || c == 12 || c == 11
}

// Combining marks: text written decomposed (as macOS tools often save it) needs composing.
@inline(__always) func isCombining(_ c: UInt16) -> Bool {
    (c >= 0x300 && c <= 0x36F) || (c >= 0x483 && c <= 0x489) || (c >= 0x1100 && c <= 0x11FF) || (c >= 0x1DC0 && c <= 0x1DFF)
        || (c >= 0x20D0 && c <= 0x20FF) || c == 0x3099 || c == 0x309A || (c >= 0xFE20 && c <= 0xFE2F)
}

func hasCombining(_ s: String) -> Bool {
    for c in s.utf16 where c >= 0x300 && isCombining(c) { return true }
    return false
}

/// Text as it's stored: composed (NFC), so the same word is the same
/// characters whoever made the file and search finds it, and without NUL
/// characters, which would cut the text short where it's handed on.
public func cleanText(_ input: String, composed: Bool = false) -> String {
    var s = input
    if s.utf8.contains(0) { s = s.replacingOccurrences(of: "\0", with: "\u{FFFD}") }
    return !composed && hasCombining(s) ? s.nfc : s
}

// Page space, measured in lines of body text on a phone held upright (about
// 36 characters each), so that pages per weight hardly vary from chunk to
// chunk: a paragraph takes whole lines, a heading its bigger lines and the
// space around it, a picture a good part of a page. (Characters alone would
// make a chunk of short lines or pictures look many times shorter than it is.)
private let LINE_CHARS = 36.0
/// A picture of unknown size: about half a page.
private let IMAGE_LINES = 12.0
// The page of a phone held upright, in CSS pixels at the reader's default text size.
private let COLUMN_PX = 340.0
private let PAGE_PX = 680.0
private let LINE_PX = 29.0

/// Lines a picture `w` × `h` pixels takes: shown at most a column wide and a page high, as the reader page does.
public func pictureLines(_ w: Double, _ h: Double) -> Double {
    max(1, min(PAGE_PX, h * min(1, COLUMN_PX / w)) / LINE_PX)
}

/// Characters of text sampled from a chunk for guessing the language.
private let LANG_SAMPLE_CHARS = 1000

/// Lines the runs' text takes at `perLine` characters a line, each forced line break starting a new one.
private func linesOf(_ runs: [Run], _ perLine: Double) -> Double {
    var lines = 0.0
    var line = 0
    for r in runs {
        var count = 0
        for c in r.text.utf16 {
            if c == 10 {
                lines += max(1, ((Double(line + count)) / perLine).rounded(.up))
                line = 0
                count = 0
            } else {
                count += 1
            }
        }
        line += count
    }
    return lines + max(1, (Double(line) / perLine).rounded(.up))
}

/// How much page space a block takes, in lines (see LINE_CHARS).
public func blockWeight(_ b: Block) -> Double {
    switch b.k {
    case .img:
        return IMAGE_LINES
    case .sp, .hr:
        return 1
    case .h:
        // Bigger letters, and space above and below (look.ts): level 1 is 1.45 times the body size.
        let level = b.l ?? 1
        let scale = level == 1 ? 1.45 : level == 2 ? 1.3 : level == 3 ? 1.15 : 1.05
        let lines = linesOf(b.r ?? [], LINE_CHARS / scale) * scale * 0.87
        return b.isContinuation ? lines : lines + (level <= 2 ? 2.1 : 1.6)
    case .pre:
        // Smaller but wider (monospaced) letters on shorter lines.
        return linesOf(b.r ?? [], LINE_CHARS) * 0.74
    case .q, .v:
        return linesOf(b.r ?? [], LINE_CHARS * 0.93)
    case .p:
        return linesOf(b.r ?? [], LINE_CHARS)
    }
}

private struct PendingRun {
    var text: String
    var style: Int
    var link: String?
}

private final class WriterMark {
    let place: MarkedPlace
    var at: Int
    init(place: MarkedPlace, at: Int) {
        self.place = place
        self.at = at
    }
}

/// `replace(/[ \t\n\r\f\v]+/g, ' ')` without the space at either end, on UTF-8 bytes.
private func collapseCore(_ s: String) -> String {
    var str = s
    return str.withUTF8 { buf -> String in
        var needs = false
        var prevSpace = false
        for c in buf {
            if c == 32 {
                if prevSpace {
                    needs = true
                    break
                }
                prevSpace = true
            } else {
                if isWsByte(c) {
                    needs = true
                    break
                }
                prevSpace = false
            }
        }
        var a = 0
        var b = buf.count
        if !needs {
            if b > 0 && buf[0] == 32 { a = 1 }
            if b > a && buf[b - 1] == 32 { b -= 1 }
            if a == 0 && b == buf.count { return s }
            return String(decoding: UnsafeBufferPointer(rebasing: buf[a..<b]), as: UTF8.self)
        }
        var out = [UInt8]()
        out.reserveCapacity(buf.count)
        var inWs = false
        for c in buf {
            if isWsByte(c) {
                if !inWs { out.append(32) }
                inWs = true
            } else {
                out.append(c)
                inWs = false
            }
        }
        if out.first == 32 { a = 1 } else { a = 0 }
        b = out.count
        if b > a && out[b - 1] == 32 { b -= 1 }
        return String(decoding: out[a..<b], as: UTF8.self)
    }
}

public final class BookWriter {
    public private(set) var totalBlocks = 0
    public private(set) var totalChars = 0
    public private(set) var chunks: [[Int]] = []
    /// Page space of each chunk written (Manifest.weights).
    public private(set) var weights: [Int] = []
    /// The chunks after the first that start a chapter, not cut for size (Manifest.opens).
    public private(set) var opens: [Int] = []
    /// Level 1-2 headings, used as a table of contents when the book has none.
    public private(set) var headings: [TocEntry] = []
    /// The first error the sink threw: writing stops there, and it's thrown at the next check or at finish.
    private var failure: Error?

    private var chunk: [Block] = []
    private var chunkChars = 0
    private var chunkWeight = 0.0
    /// Text from the start of every `sampleStride`-th chunk, for telling the book's language.
    private var samples: [String] = []
    private var sampleStride = 1
    private var sample = ""
    private var sampleLen = 0

    private var kind: BlockKind = .p
    private var level = 0
    private var align: BlockAlign?
    private var runs: [PendingRun] = []
    private var curLen = 0
    private var pendingSpace = false
    /// The text so far ends with a line break: whitespace after it is source indentation.
    private var lineStart = false
    private var continuation = false
    private var wantChunkBreak = false
    /// Places marked in the block being built, at `at` characters into its text so far (in text order).
    private var marks: [WriterMark] = []
    /// A chapter starts with the next block: the chunk it starts (or begins) opens a chapter.
    private var opening = false
    /// The chunk being filled opens a chapter.
    private var chunkOpens = false

    private let sink: BookSink
    private let composed: Bool

    /// `composed`: the text can't hold combining marks (it's decoded from a
    /// one-byte encoding), so it needn't be checked for them.
    public init(_ sink: BookSink, composed: Bool = false) {
        self.sink = sink
        self.composed = composed
    }

    /// Index the block currently being built (or the next one) will get.
    public var blockIndex: Int { totalBlocks }

    /// The block being built has text in it already.
    public var inBlock: Bool { curLen > 0 }

    /// Throws what the sink threw, if it did.
    public func check() throws {
        if let failure { throw failure }
    }

    /// This place inside the block being built (an element with an id begins
    /// here): its block, and the offset in that block's text of the character
    /// that follows (the block's end if none does). Filled in when the block is
    /// written, as a long paragraph may be split by then. Nil when no text is
    /// waiting: the place is the start of the next block, blockIndex.
    func mark() -> MarkedPlace? {
        if curLen == 0 { return nil }
        let place = MarkedPlace(b: totalBlocks, o: 0)
        marks.append(WriterMark(place: place, at: curLen))
        return place
    }

    /// Kind used for text that follows. Ends the current block if the kind changes.
    public func setKind(_ kind: BlockKind, _ level: Int = 0) {
        if kind != self.kind || level != self.level {
            endBlock()
            self.kind = kind
            self.level = level
        }
    }

    /// Alignment (from the book's styles) of text that follows. Ends the current block if it changes.
    public func setAlign(_ align: BlockAlign?) {
        if align != self.align {
            endBlock()
            self.align = align
        }
    }

    /// Add inline text. `link` marks it as part of an internal link (e.g. a footnote reference).
    public func text(_ input: String, _ style: Int = 0, _ link: String? = nil) {
        if input.isEmpty { return }
        var s = input
        if s.utf16.contains(0xAD) { s = s.replacingOccurrences(of: "\u{AD}", with: "") }
        s = cleanText(s, composed: composed)
        if s.isEmpty { return }
        // Text cut between a letter and its accent (where a slice of the file ended): compose them.
        if curLen > 0 && !composed && !pendingSpace, let f = s.utf16.first, isCombining(f) {
            var i = 0
            for c in s.utf16 {
                if !isCombining(c) { break }
                i += 1
            }
            composeTail(s.jsSlice(0, i))
            s = s.jsSlice(i)
            if s.isEmpty { return }
        }
        if kind == .pre {
            var t = s
            if t.utf8.contains(13) { t = t.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n") }
            append(t, style, link)
            return
        }
        let u = s.utf16
        let lead = isWs(u.first!)
        let trail = isWs(u.last!)
        let core = collapseCore(s)
        if core.isEmpty {
            if lead && curLen > 0 && !lineStart { pendingSpace = true }
            return
        }
        // The gap belongs to the text before it, so a space never turns italic or bold.
        // (Except superscript/subscript: a raised space after a note number looks odd.)
        // No gap at the start of a line: that's the source file's indentation.
        if (lead || pendingSpace) && curLen > 0 && !lineStart { append(" ", runs[runs.count - 1].style & ~(Style.sup | Style.sub)) }
        append(core, style, link)
        pendingSpace = trail
    }

    /// Join combining marks to the end of the text so far, composed (NFC).
    private func composeTail(_ marksText: String) {
        let last = runs[runs.count - 1]
        let tail = last.text.jsSlice(-4)
        let joined = (tail + marksText).nfc
        let tailLen = tail.utf16.count
        runs[runs.count - 1].text = last.text.jsSlice(0, last.text.utf16.count - tailLen) + joined
        curLen += joined.utf16.count - tailLen
        var i = marks.count - 1
        while i >= 0 && marks[i].at > curLen {
            marks[i].at = curLen
            i -= 1
        }
    }

    /// Hard line break inside the current block.
    public func lineBreak() {
        if curLen > 0 {
            append("\n", 0)
            lineStart = true
        }
        pendingSpace = false
    }

    public func endBlock() {
        pendingSpace = false
        lineStart = false
        if curLen == 0 { return }
        var runs = self.runs.map { Run.make($0.text, $0.style, $0.link) }
        var len = curLen
        var start = 0
        // Only blocks starting or ending in whitespace (line breaks, <pre>) need trimming.
        let firstUnit = self.runs[0].text.utf16.first ?? 0
        let lastUnit = self.runs[self.runs.count - 1].text.utf16.last ?? 0
        if isWs(firstUnit) || isWs(lastUnit) {
            var units = [UInt16]()
            units.reserveCapacity(len)
            for r in runs { units.append(contentsOf: r.text.utf16) }
            var s = 0
            while s < units.count && isJSSpace(units[s]) { s += 1 }
            if s == units.count {
                resetCurrent()
                continuation = false
                return
            }
            var e = units.count
            while e > s && isJSSpace(units[e - 1]) { e -= 1 }
            start = s
            runs = sliceRuns(runs, s, e)
            len = e - s
        }
        if !marks.isEmpty { place(Int.max, start, len) }
        commit(makeBlock(runs), len)
        resetCurrent()
        continuation = false
    }

    /// A picture; `lines`: the page space it takes, when its size is known (pictureLines).
    public func image(_ key: String, lines: Double? = nil) {
        endBlock()
        commit(Block(k: .img, s: key), 1, lines)
    }

    public func separator() {
        endBlock()
        commit(Block(k: .hr))
    }

    public func emptyLine() {
        endBlock()
        commit(Block(k: .sp))
    }

    /// A new chapter starts here: begin a fresh chunk so it starts on a new page.
    public func chapterBreak() {
        endBlock()
        if !chunk.isEmpty { wantChunkBreak = true }
        // (Also when the chunk before was just filled up: the next one still starts a chapter.)
        opening = true
    }

    public func finish() throws {
        endBlock()
        flushChunk()
        try check()
    }

    /// Some of the book's text, from all through it: up to about 50 KB.
    public func textSample() -> String {
        samples.joined(separator: " ")
    }

    private func makeBlock(_ runs: [Run]) -> Block {
        var b = Block(k: kind, r: runs)
        if kind == .h { b.l = level == 0 ? 1 : level }
        if continuation { b.c = 1 }
        if let align { b.a = align }
        return b
    }

    private func append(_ s: String, _ style: Int, _ link: String? = nil) {
        // A place marked where a gap or line break now goes is where the next word starts.
        if !marks.isEmpty, let f = s.utf16.first, isWs(f) {
            var n = 0
            for c in s.utf16 {
                if !isWs(c) { break }
                n += 1
            }
            var i = marks.count - 1
            while i >= 0 && marks[i].at == curLen {
                marks[i].at += n
                i -= 1
            }
        }
        if !runs.isEmpty && runs[runs.count - 1].style == style && runs[runs.count - 1].link == link {
            runs[runs.count - 1].text += s
        } else {
            runs.append(PendingRun(text: s, style: style, link: link))
        }
        curLen += s.utf16.count
        lineStart = false
        if curLen > MAX_BLOCK + MAX_BLOCK / 2 { splitLong() }
    }

    /// Emit full-size pieces of an over-long paragraph, keeping the tail open.
    private func splitLong() {
        let runs = self.runs.map { Run.make($0.text, $0.style, $0.link) }
        var units = [UInt16]()
        for r in runs { units.append(contentsOf: r.text.utf16) }
        let total = units.count
        var pos = 0
        while total - pos > MAX_BLOCK + MAX_BLOCK / 2 {
            var cut = pos + MAX_BLOCK
            var space = min(cut, total - 1)
            while space >= 0 && units[space] != 32 { space -= 1 }
            if space <= pos + MAX_BLOCK / 2 {
                cut = pos + MAX_BLOCK
                // Don't split a surrogate pair (emoji and rare CJK).
                let c = units[cut - 1]
                if c >= 0xD800 && c <= 0xDBFF { cut -= 1 }
            } else {
                cut = space + 1
            }
            let piece = sliceRuns(runs, pos, cut)
            if !marks.isEmpty { place(cut, pos, cut - pos) }
            commit(makeBlock(piece), cut - pos)
            continuation = true
            pos = cut
        }
        for m in marks { m.at -= pos }
        let rest = sliceRuns(runs, pos, total)
        self.runs = rest.map { PendingRun(text: $0.text, style: $0.style & ~Style.link, link: $0.link) }
        curLen = total - pos
    }

    private func resetCurrent() {
        runs = []
        curLen = 0
        // (Marks left in text that was only spaces: at the start of the next block.)
        for m in marks { m.place.b = totalBlocks }
        marks = []
    }

    /// The marks before character `before` of the text being built are in the
    /// block about to be written, which holds that text from `start` on and is
    /// `len` characters long.
    private func place(_ before: Int, _ start: Int, _ len: Int) {
        var left = [WriterMark]()
        for m in marks {
            if m.at >= before {
                left.append(m)
            } else {
                m.place.b = totalBlocks
                m.place.o = max(0, min(len, m.at - start))
            }
        }
        marks = left
    }

    private func commit(_ b: Block, _ length: Int? = nil, _ weight: Double? = nil) {
        if wantChunkBreak {
            wantChunkBreak = false
            flushChunk()
        }
        if b.k == .h && (b.l ?? 1) <= 2 && !b.isContinuation {
            let t = b.text.jsSquashed
            if !t.isEmpty {
                headings.append(TocEntry(t: t.utf16.count > 120 ? t.jsSlice(0, 117) + "…" : t, l: (b.l ?? 1) - 1, b: totalBlocks))
            }
        }
        if chunk.isEmpty {
            chunks.append([totalBlocks, totalChars])
            chunkOpens = opening && chunks.count > 1
        }
        opening = false
        let len = max(length ?? b.length, 1)
        chunk.append(b)
        chunkChars += len
        chunkWeight += weight ?? blockWeight(b)
        if let r = b.r, sampleLen < LANG_SAMPLE_CHARS, (chunks.count - 1) % sampleStride == 0 {
            for run in r {
                sample += run.text
                sampleLen += run.text.utf16.count
            }
            sample += " "
            sampleLen += 1
        }
        totalChars += len
        totalBlocks += 1
        if chunkChars >= CHUNK_CHARS || chunk.count >= CHUNK_BLOCKS { flushChunk() }
    }

    private func flushChunk() {
        if chunk.isEmpty { return }
        let first = chunks[chunks.count - 1]
        let weight = max(1, Int(chunkWeight.rounded(.toNearestOrAwayFromZero)))
        weights.append(weight)
        let index = chunks.count - 1
        if chunkOpens { opens.append(index) }
        if failure == nil {
            do {
                try sink.writeChunk(
                    index, json: ChunkJSON.encode(chunk),
                    info: ChunkInfo(firstBlock: first[0], firstChar: first[1], blocks: chunk.count, chars: chunkChars, weight: weight, opens: chunkOpens))
            } catch {
                failure = error
            }
        }
        chunk = []
        chunkChars = 0
        chunkWeight = 0
        if !sample.isEmpty {
            samples.append(sampleLen > LANG_SAMPLE_CHARS ? sample.jsSlice(0, LANG_SAMPLE_CHARS) : sample)
            sample = ""
            sampleLen = 0
            // Keep it spread over the book: past 48 samples, every other one goes and the stride doubles.
            if samples.count > 48 {
                samples = samples.enumerated().filter { $0.offset % 2 == 0 }.map(\.element)
                sampleStride *= 2
            }
        }
    }
}
