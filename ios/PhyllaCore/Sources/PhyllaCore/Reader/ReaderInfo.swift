import Foundation

// What the reader screen says about the place read: time left in the chapter
// and the book, the page the progress slider stands for, pages left in the
// chapter, and the back chip's label. Worked out from the book and the page
// numbers the reader reported.

/// The page numbers the reader reported last.
public struct PageInfo: Sendable {
    /// The number of the page shown, and of the last one showing (the right-hand page of a two-page spread).
    public var page: Int
    public var last: Int
    public var total: Int
    /// The total is an estimate: the book is still being converted.
    public var approx: Bool
    /// The layout's numbering: the page any place is on, and where any page is.
    public var numbers: PageNumbers
    /// The layout the numbers are for.
    public var key: String

    public init(page: Int, last: Int, total: Int, approx: Bool, numbers: PageNumbers, key: String) {
        self.page = page
        self.last = last
        self.total = total
        self.approx = approx
        self.numbers = numbers
        self.key = key
    }
}

/// "Back to where I was": the place before the last jump.
public struct Back: Sendable, Equatable {
    public var pos: Position
    public var turns: Int
    public var shown: (page: Int, key: String)?
    public var f: Double?

    public init(pos: Position, turns: Int, shown: (page: Int, key: String)? = nil, f: Double? = nil) {
        self.pos = pos
        self.turns = turns
        self.shown = shown
        self.f = f
    }

    public static func == (a: Back, b: Back) -> Bool {
        a.pos == b.pos && a.turns == b.turns && a.shown?.page == b.shown?.page && a.shown?.key == b.shown?.key && a.f == b.f
    }
}

public struct ReaderInfo {
    public var prevChapter: Int?
    public var nextChapter: Int?
    public var footerRight: String
    public var fraction: Double
    /// The page the slider at `f` stands for (nil without page numbers).
    public var sliderPage: ((Double) -> Int)?
    public var pageLabel: ((Double) -> String)?
    /// The page a place `f` of the way through the book is on; `end`: where the text after what's shown starts.
    public var pageOf: ((_ at: Position, _ f: Double, _ end: Position?) -> Int)?
    public var chromeInfo: String
    /// While the slider is dragged: the chapter and pages left where it would go.
    public var dragChapter: (Double) -> String?
    public var dragInfo: (Double) -> String
    public var backLabel: String
}

/// `speed`: this reader's characters a minute.
public func readerInfo(_ book: BookData, _ pos: Position, _ pageInfo: PageInfo?, _ back: Back?, _ speed: Double) -> ReaderInfo {
    // Time left, from this reader's measured speed.
    let here = Double(book.charOffset(pos))
    let prevChapter = chapterTarget(book.toc, pos, -1)
    let nextChapter = chapterTarget(book.toc, pos, 1)
    let chapterLeft = nextChapter.map { (Double(book.charOffset(Position(b: $0, o: 0))) - here) / speed }
    let bookLeft = (book.estimatedChars - here) / speed
    let footerRight = chapterLeft != nil && chapterLeft! > 0 ? "\(formatMinutes(chapterLeft!)) left in chapter" : "\(formatMinutes(bookLeft)) left"
    let fraction = book.fraction(pos)
    let numbers = pageInfo?.numbers
    /// The page a place is on, in the layout's numbering (exact at a chunk's start, estimated inside it).
    func pageOfPlace(_ p: Position) -> Int { numbers!.at(book.chunkOf(p.b), book.fractionInChunk(p)) }
    /// Pages from page `n` to the start of the chapter after block `b`.
    func pagesLeftFrom(_ n: Int, _ b: Int) -> Int? {
        guard numbers != nil, let next = chapterTarget(book.toc, Position(b: b, o: 0), 1) else { return nil }
        return max(0, pageOfPlace(Position(b: next, o: 0)) - n)
    }
    let sliderPage: ((Double) -> Int)? = pageInfo.map { info in { f in min(info.numbers.ready, pageAtFraction(f, fraction, info.page, info.total)) } }
    let pageLabel: ((Double) -> String)? = pageInfo.map { info in { f in "Page \(sliderPage!(f)) of \(info.approx ? "~" : "")\(info.total)" } }
    let pageOf: ((Position, Double, Position?) -> Int)? = pageInfo.map { info in
        { at, f, end in
            let c = book.chunkOf(at.b)
            let chars = Double(book.chunkChars(c))
            let start = Double(c >= 0 && c < book.chunks.count ? book.charsAt(c) : 0)
            return pageBeside(info.numbers.at(c, chars > 0 ? (f * book.estimatedChars - start) / chars : 0), at: at, pos, end, info.page, info.last)
        }
    }
    func infoAt(_ pagesLeft: Int?) -> String {
        if !book.complete { return "Preparing book \(Int(jsRound(book.progress * 100)))%" }
        if let p = pagesLeft, p != 0 { return "\(p) \(p == 1 ? "page" : "pages") left in chapter · \(formatMinutes(bookLeft)) left" }
        return "\(formatMinutes(bookLeft)) left in book"
    }
    let chromeInfo = infoAt(pageInfo.flatMap { pagesLeftFrom($0.page, pos.b) })
    let dragChapter: (Double) -> String? = { f in book.chapterAt(book.blockAtFraction(f))?.t }
    let dragInfo: (Double) -> String = { f in infoAt(sliderPage.flatMap { pagesLeftFrom($0(f), book.blockAtFraction(f)) }) }
    var backLabel = ""
    if let back {
        if let info = pageInfo {
            let page = back.shown != nil && back.shown!.key == info.key ? back.shown!.page : info.numbers.at(book.chunkOf(back.pos.b), back.f ?? book.fractionInChunk(back.pos))
            backLabel = "Back to page \(page)"
        } else {
            backLabel = "Back to \(Int(jsRound(book.fraction(back.pos) * 100)))%"
        }
    }
    return ReaderInfo(
        prevChapter: prevChapter, nextChapter: nextChapter, footerRight: footerRight, fraction: fraction, sliderPage: sliderPage, pageLabel: pageLabel, pageOf: pageOf,
        chromeInfo: chromeInfo, dragChapter: dragChapter, dragInfo: dragInfo, backLabel: backLabel)
}
