import Foundation

// Messages between the reader screen and the page that draws the book
// (shared/reader-page/src/protocol.ts, inside a web view), as JSON. Change
// them together.
//
// Positions on the page are drawn points: a block (its index in the book) and
// an offset in its drawn text (indent prefix and soft hyphens included; see
// drawn()). The screen converts them to and from book positions.

public struct DrawnPoint: Codable, Sendable, Equatable, Hashable {
    public var b: Int
    public var i: Int

    public init(b: Int, i: Int) {
        self.b = b
        self.i = i
    }
}

/// A caret on screen, in points from the top-left of the web view.
public struct PageCaret: Codable, Sendable, Equatable {
    public var x: Double
    public var y: Double
    public var h: Double
}

/// Where the text goes on the page.
public struct PageFrame: Codable, Sendable, Equatable {
    public struct Inset: Codable, Sendable, Equatable {
        public var left: Double
        public var right: Double

        public init(left: Double, right: Double) {
            self.left = left
            self.right = right
        }
    }

    /// The web view's size.
    public var width: Double
    public var height: Double
    /// Space before the text on the left (margin and any landscape notch) and after it on the right.
    public var left: Double
    public var right: Double
    /// Space above and below the text (scroll mode: clear of the status bar and the badge).
    public var top: Double
    public var bottom: Double
    /// Width of one text column; columns (pages) follow each other `column + gap` apart, two to a screen in a spread.
    public var column: Double
    public var gap: Double
    public var spread: Bool
    /// Page mode: the notch or camera at each side; pages are drawn only between them.
    public var inset: Inset?

    public init(width: Double, height: Double, left: Double, right: Double, top: Double, bottom: Double, column: Double, gap: Double, spread: Bool, inset: Inset? = nil) {
        self.width = width
        self.height = height
        self.left = left
        self.right = right
        self.top = top
        self.bottom = bottom
        self.column = column
        self.gap = gap
        self.spread = spread
        self.inset = inset
    }
}

public struct PageChunk: Codable, Sendable, Equatable {
    public var c: Int
    public var html: String
    /// Characters in the chunk, for page numbers.
    public var chars: Int
    /// Page mode: the chunk goes on from chunk `c - 1` on that chunk's last page instead of starting a page of its own.
    public var joins: Bool?

    public init(c: Int, html: String, chars: Int, joins: Bool? = nil) {
        self.c = c
        self.html = html
        self.chars = chars
        self.joins = joins
    }
}

public enum Edge: String, Codable, Sendable { case first, last }

/// Where to show: a drawn point, the first or last page of a chunk, or a page of a chunk by its index.
public enum Target: Codable, Sendable, Equatable {
    case at(DrawnPoint, top: Bool? = nil)
    case edge(chunk: Int, Edge)
    case page(chunk: Int, page: Int)

    private enum K: String, CodingKey { case at, top, chunk, edge, page }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: K.self)
        switch self {
        case .at(let p, let top):
            try c.encode(p, forKey: .at)
            try c.encodeIfPresent(top, forKey: .top)
        case .edge(let chunk, let edge):
            try c.encode(chunk, forKey: .chunk)
            try c.encode(edge, forKey: .edge)
        case .page(let chunk, let page):
            try c.encode(chunk, forKey: .chunk)
            try c.encode(page, forKey: .page)
        }
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: K.self)
        if let p = try c.decodeIfPresent(DrawnPoint.self, forKey: .at) {
            self = .at(p, top: try c.decodeIfPresent(Bool.self, forKey: .top))
        } else if let e = try c.decodeIfPresent(Edge.self, forKey: .edge) {
            self = .edge(chunk: try c.decode(Int.self, forKey: .chunk), e)
        } else {
            self = .page(chunk: try c.decode(Int.self, forKey: .chunk), page: try c.decode(Int.self, forKey: .page))
        }
    }
}

public struct PageSetup: Codable, Sendable, Equatable {
    public var mode: ReadMode
    public var frame: PageFrame
    /// The book's styles (fonts, sizes, colours), as CSS.
    public var css: String
    public var turn: PageTurn
    public var tapForward: Bool
    /// Text shown when there's nothing more yet (still converting), and at the end in scroll mode.
    public var processing: String
    public var theEnd: String
    /// The book's language ('tr'), for the page's own language rules.
    public var lang: String?

    public init(mode: ReadMode, frame: PageFrame, css: String, turn: PageTurn, tapForward: Bool, processing: String, theEnd: String, lang: String? = nil) {
        self.mode = mode
        self.frame = frame
        self.css = css
        self.turn = turn
        self.tapForward = tapForward
        self.processing = processing
        self.theEnd = theEnd
        self.lang = lang
    }
}

/// A background mark, in drawn offsets of block `b`.
public struct PageMark: Codable, Sendable, Equatable {
    public var b: Int
    public var s: Int
    public var e: Int
    public var color: String
    /// A tap on it is told (openMark) instead of turning the page.
    public var id: String?
    /// A line under it, in this colour: it has something written on it.
    public var line: String?
    /// Drawn in the margin beside its last line.
    public var badge: PageBadge?

    public init(b: Int, s: Int, e: Int, color: String, id: String? = nil, line: String? = nil, badge: PageBadge? = nil) {
        self.b = b
        self.s = s
        self.e = e
        self.color = color
        self.id = id
        self.line = line
        self.badge = badge
    }
}

/// A round badge in the margin: an initial or a number, or (no text) a small note.
public struct PageBadge: Codable, Sendable, Equatable {
    public var text: String
    public var color: String
    public var ink: String

    public init(text: String, color: String, ink: String) {
        self.text = text
        self.color = color
        self.ink = ink
    }
}

public enum ToPage: Encodable, Sendable, Equatable {
    /// Settings changed (or first time): lay everything out again and show `target`.
    case setup(PageSetup, target: Target, key: String)
    /// The chunks to show, replacing whatever was shown, and where.
    case content([PageChunk], target: Target, key: String)
    /// More chunks around the ones shown.
    case add([PageChunk])
    /// Chunks far from the place read, no longer needed.
    case drop([Int])
    /// The book's chunks are [0, count); `complete`: no more will come.
    case bounds(count: Int, complete: Bool)
    case go(Target)
    case turn(Int)
    case marks([PageMark])
    /// The highlight tool's drag as it goes, drawn over the marks.
    case stroke([PageMark])
    /// The highlight tool: touches mark text instead of selecting it or turning pages.
    case tool(marking: Bool)
    case clearSelection
    /// Scroll mode: auto-scroll speed in points a second, 0 = off.
    case auto(speed: Double)
    /// Page mode: how many pages these chunks take in the layout `key`, each laid out on its own, out of sight.
    case measure(key: String, [PageChunk])

    private enum K: String, CodingKey { case t, setup, target, key, chunks, count, complete, dir, marks, marking, speed }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: K.self)
        switch self {
        case .setup(let s, let target, let key):
            try c.encode("setup", forKey: .t)
            try c.encode(s, forKey: .setup)
            try c.encode(target, forKey: .target)
            try c.encode(key, forKey: .key)
        case .content(let chunks, let target, let key):
            try c.encode("content", forKey: .t)
            try c.encode(chunks, forKey: .chunks)
            try c.encode(target, forKey: .target)
            try c.encode(key, forKey: .key)
        case .add(let chunks):
            try c.encode("add", forKey: .t)
            try c.encode(chunks, forKey: .chunks)
        case .drop(let chunks):
            try c.encode("drop", forKey: .t)
            try c.encode(chunks, forKey: .chunks)
        case .bounds(let count, let complete):
            try c.encode("bounds", forKey: .t)
            try c.encode(count, forKey: .count)
            try c.encode(complete, forKey: .complete)
        case .go(let target):
            try c.encode("go", forKey: .t)
            try c.encode(target, forKey: .target)
        case .turn(let dir):
            try c.encode("turn", forKey: .t)
            try c.encode(dir, forKey: .dir)
        case .marks(let marks):
            try c.encode("marks", forKey: .t)
            try c.encode(marks, forKey: .marks)
        case .stroke(let marks):
            try c.encode("stroke", forKey: .t)
            try c.encode(marks, forKey: .marks)
        case .tool(let marking):
            try c.encode("tool", forKey: .t)
            try c.encode(marking, forKey: .marking)
        case .clearSelection:
            try c.encode("clearSelection", forKey: .t)
        case .auto(let speed):
            try c.encode("auto", forKey: .t)
            try c.encode(speed, forKey: .speed)
        case .measure(let key, let chunks):
            try c.encode("measure", forKey: .t)
            try c.encode(key, forKey: .key)
            try c.encode(chunks, forKey: .chunks)
        }
    }

    /// The message as the JSON the page reads.
    public func json() throws -> String {
        let e = JSONCoding.encoder()
        return String(decoding: try e.encode(self), as: UTF8.self)
    }
}

/// Pages per chunk laid out (page mode), for page numbers. See protocol.ts.
public struct PageCounts: Codable, Sendable, Equatable {
    public struct Count: Codable, Sendable, Equatable {
        public var c: Int
        public var pages: Int
        public var chars: Int
    }

    public var counts: [Count]
    public var chunk: Int
    public var page: Int
    public var span: Int?
}

public struct MeasuredCount: Codable, Sendable, Equatable {
    public var c: Int
    public var pages: Int
}

public enum FromPage: Decodable, Sendable, Equatable {
    case ready
    /// The page (page mode) or the top of the screen (scroll mode) shows from `first`, in chunk `chunk`; the next page starts at `next`.
    case shown(first: DrawnPoint, next: DrawnPoint?, chunk: Int, turned: Bool, key: String, lastPage: Bool, pages: PageCounts?)
    /// The page needs these chunks.
    case need([Int])
    /// The answer to 'measure'.
    case measured(key: String, counts: [MeasuredCount])
    case tap
    case link(String)
    /// A forward turn on the last page of the book.
    case end
    /// Scroll mode: the end of the book is in view.
    case reachEnd
    case autoInterrupt
    case autoEnd
    /// Text selected (whole words not required). `end` is exclusive.
    case selection(start: DrawnPoint, end: DrawnPoint, startCaret: PageCaret, endCaret: PageCaret)
    case noSelection
    /// A tap on marks that have an id: theirs, the one on top first.
    case openMark([String])
    /// The highlight tool: a tap on text (nil: off the text).
    case markTap(DrawnPoint?)
    /// The highlight tool: dragged from `from` to `to`; nils = cancelled; `done` when lifted.
    case markDrag(from: DrawnPoint?, to: DrawnPoint?, done: Bool)
    case error(String)
    /// A message this version doesn't know.
    case unknown(String)

    private enum K: String, CodingKey {
        case t, first, next, chunk, turned, key, lastPage, pages, chunks, counts, target, start, end, startCaret, endCaret, at, from, to, done, message, ids
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: K.self)
        let t = try c.decode(String.self, forKey: .t)
        switch t {
        case "ready": self = .ready
        case "shown":
            self = .shown(
                first: try c.decode(DrawnPoint.self, forKey: .first), next: try c.decodeIfPresent(DrawnPoint.self, forKey: .next),
                chunk: try c.decode(Int.self, forKey: .chunk), turned: try c.decodeIfPresent(Bool.self, forKey: .turned) ?? false,
                key: try c.decodeIfPresent(String.self, forKey: .key) ?? "", lastPage: try c.decodeIfPresent(Bool.self, forKey: .lastPage) ?? false,
                pages: try c.decodeIfPresent(PageCounts.self, forKey: .pages))
        case "need": self = .need(try c.decode([Int].self, forKey: .chunks))
        case "measured": self = .measured(key: try c.decode(String.self, forKey: .key), counts: try c.decode([MeasuredCount].self, forKey: .counts))
        case "tap": self = .tap
        case "link": self = .link(try c.decode(String.self, forKey: .target))
        case "end": self = .end
        case "reachEnd": self = .reachEnd
        case "autoInterrupt": self = .autoInterrupt
        case "autoEnd": self = .autoEnd
        case "selection":
            self = .selection(
                start: try c.decode(DrawnPoint.self, forKey: .start), end: try c.decode(DrawnPoint.self, forKey: .end),
                startCaret: try c.decode(PageCaret.self, forKey: .startCaret), endCaret: try c.decode(PageCaret.self, forKey: .endCaret))
        case "noSelection": self = .noSelection
        case "openMark": self = .openMark(try c.decode([String].self, forKey: .ids))
        case "markTap": self = .markTap(try c.decodeIfPresent(DrawnPoint.self, forKey: .at))
        case "markDrag":
            self = .markDrag(
                from: try c.decodeIfPresent(DrawnPoint.self, forKey: .from), to: try c.decodeIfPresent(DrawnPoint.self, forKey: .to),
                done: try c.decodeIfPresent(Bool.self, forKey: .done) ?? false)
        case "error": self = .error(try c.decodeIfPresent(String.self, forKey: .message) ?? "")
        default: self = .unknown(t)
        }
    }

    /// A message from the page, from its JSON; nil if it isn't one.
    public static func parse(_ json: String) -> FromPage? {
        try? JSONCoding.decoder().decode(FromPage.self, from: Data(json.utf8))
    }
}
