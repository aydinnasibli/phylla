import Foundation

// Friends and reading together: what the server sends, what of the shelf is
// shared, and matching a book read together with the reader's own copy (the
// same file, or another edition found by its title and author; notes on it
// are found by the text they're about). Pure; FriendsApi talks to the server.

public struct Me: Codable, Sendable, Equatable {
    public var id: String
    public var name: String
    public var sharing: Bool
}

public struct Person: Codable, Sendable, Equatable, Identifiable {
    public var id: String
    public var name: String
}

/// A book as friends see it. `id`: its id on its owner's phone.
public struct SharedBook: Codable, Sendable, Equatable, Identifiable {
    public var id: String
    public var title: String
    public var author: String
    public var fp: String?
    public var percent: Double
    public var finished: Bool
    /// Last read, or finished (ms).
    public var at: Int

    public init(id: String, title: String, author: String = "", fp: String? = nil, percent: Double = 0, finished: Bool = false, at: Int = 0) {
        self.id = id
        self.title = title
        self.author = author
        self.fp = fp
        self.percent = percent
        self.finished = finished
        self.at = at
    }
}

/// `now`: the book they're reading, if they share their shelf.
public struct Friend: Codable, Sendable, Equatable, Identifiable {
    public var id: String
    public var name: String
    public var since: Double?
    public var now: SharedBook?
}

public struct Member: Codable, Sendable, Equatable, Identifiable {
    public var id: String
    public var name: String
    public var joined: Bool
    public var percent: Double
    public var at: Double?
}

/// A book read together. `joined`: this person has said yes.
public struct Reading: Codable, Sendable, Equatable, Identifiable {
    public var id: String
    public var title: String
    public var author: String
    public var fp: String?
    public var by: String
    public var joined: Bool
    public var created: Double?
    public var members: [Member]

    public init(id: String, title: String, author: String = "", fp: String? = nil, by: String, joined: Bool = false, created: Double? = nil, members: [Member] = []) {
        self.id = id
        self.title = title
        self.author = author
        self.fp = fp
        self.by = by
        self.joined = joined
        self.created = created
        self.members = members
    }
}

/// Everything the Friends screen shows. `me`: nil until a name is picked.
public struct FriendsHome: Codable, Sendable, Equatable {
    public var me: Me?
    public var friends: [Friend]
    public var blocked: [Person]
    public var readings: [Reading]
}

/// Offered on a passage, in this order.
public let REACTIONS = ["❤️", "😂", "😮", "😢", "🔥"]

/// A note or reaction on a passage, or a friend's highlight (its `body` is the colour). `locked`: further on than read so far; the server sends neither its text nor the passage.
public struct ReadingNote: Codable, Sendable, Equatable, Identifiable {
    public enum Kind: String, Codable, Sendable { case note, reaction, highlight }

    public var id: String
    public var by: String
    public var kind: Kind?
    public var body: String?
    public var quote: String?
    public var before: String?
    public var after: String?
    /// How far into the book the passage ends (0..1).
    public var at: Double
    public var made: Double?
    public var locked: Bool

    public init(id: String, by: String, kind: Kind? = .note, body: String? = nil, quote: String? = nil, before: String? = nil, after: String? = nil, at: Double, made: Double? = nil, locked: Bool = false) {
        self.id = id
        self.by = by
        self.kind = kind
        self.body = body
        self.quote = quote
        self.before = before
        self.after = after
        self.at = at
        self.made = made
        self.locked = locked
    }
}

public struct ReadingDetail: Codable, Sendable, Equatable {
    public var id: String
    public var members: [Member]
    public var notes: [ReadingNote]
    /// The others' highlights; nil in what an earlier version kept.
    public var highlights: [ReadingNote]?
}

public struct FriendShelf: Codable, Sendable, Equatable {
    public var sharing: Bool
    public var books: [SharedBook]
}

/// A note written and not sent yet.
public struct WaitingNote: Codable, Sendable, Equatable {
    public var reading: String
    public var note: ReadingNote

    public init(reading: String, note: ReadingNote) {
        self.reading = reading
        self.note = note
    }
}

/// Whether this person's highlights in a reading are shown to the others: ones made `since` (ms).
public struct HighlightShare: Codable, Sendable, Equatable {
    public var on: Bool
    public var since: Double
    /// What the server has, by highlight (see highlightChanges).
    public var sent: [String: String]
    /// Turned off, or on again: what the server still has goes first.
    public var clear: Bool

    public init(on: Bool = true, since: Double = 0, sent: [String: String] = [:], clear: Bool = false) {
        self.on = on
        self.since = since
        self.sent = sent
        self.clear = clear
    }
}

/// What the phone keeps between starts (friends.json), so the screens work offline.
public struct FriendsSaved: Codable, Sendable, Equatable {
    public var home: FriendsHome?
    public var details: [String: ReadingDetail] = [:]
    /// The shared books the server has; nil: not known, all are sent again.
    public var sent: [String: SharedBook]?
    public var waiting: [WaitingNote] = []
    /// Own copies picked by hand, by reading.
    public var copies: [String: String] = [:]
    /// The furthest read, by reading.
    public var reached: [String: Double] = [:]
    /// Sharing highlights, by reading joined. Optional, as what follows: earlier versions' files don't have them.
    public var shares: [String: HighlightShare]?
    /// This person knows that friends see their highlights.
    public var highlightsTold: Bool?

    public init() {}
}

// MARK: - the shelf shared

/// What of the shelf friends see: books started or finished, without those hidden from friends.
public func sharedShelf(_ books: [BookEntry]) -> [SharedBook] {
    books.filter { $0.unshared != true && $0.status != .error && (($0.percent ?? 0) > 0 || isFinished($0)) }.map { b in
        let done = isFinished(b)
        // In whole percents: sent again only when that changes.
        let percent = done ? 1 : (min(1, max(0, b.percent ?? 0)) * 100).rounded() / 100
        return SharedBook(
            id: b.id, title: b.title, author: b.author, fp: b.fp, percent: percent, finished: done, at: Int(done ? b.finishedAt ?? b.openedAt : b.openedAt))
    }
}

public struct ShelfChanges: Sendable, Equatable {
    public var changed: [SharedBook]
    public var gone: [String]
    public var whole: Bool
    public var none: Bool { !whole && changed.isEmpty && gone.isEmpty }
}

public func shelfChanges(_ sent: [String: SharedBook]?, _ now: [SharedBook]) -> ShelfChanges {
    guard let sent else { return ShelfChanges(changed: now, gone: [], whole: true) }
    let ids = Set(now.map(\.id))
    return ShelfChanges(changed: now.filter { sent[$0.id] != $0 }, gone: sent.keys.filter { !ids.contains($0) }.sorted(), whole: false)
}

// MARK: - the same book

/// A title to compare: letters and digits only, without case, accents or anything in brackets.
public func titleKey(_ title: String) -> String {
    let bare = title.replacing(/[(\[][^)\]]*[)\]]/, with: " ")
    return String(String.UnicodeScalarView(fold(bare).unicodeScalars.filter { CharacterSet.alphanumerics.contains($0) }))
}

private func nameWords(_ author: String) -> Set<String> {
    Set(fold(author).components(separatedBy: CharacterSet.alphanumerics.inverted).filter { $0.count >= 3 })
}

/// The same book in any edition: the same title, and a name in common if both have an author ("Austen, Jane", "Jane Austen").
public func sameWork(_ titleA: String, _ authorA: String, _ titleB: String, _ authorB: String) -> Bool {
    let key = titleKey(titleA)
    if key.isEmpty || key != titleKey(titleB) { return false }
    let a = nameWords(authorA)
    let b = nameWords(authorB)
    return a.isEmpty || b.isEmpty || !a.isDisjoint(with: b)
}

/// This phone's copy of a book: the same file if it's here, else another edition.
public func findCopy(_ books: [BookEntry], _ title: String, _ author: String, _ fp: String?) -> BookEntry? {
    if let fp, let same = books.first(where: { $0.fp == fp }) { return same }
    return books.filter { sameWork($0.title, $0.author, title, author) }.max { $0.openedAt < $1.openedAt }
}

/// The copy a reading is read in: the one picked by hand, or the one found.
public func copyFor(_ books: [BookEntry], _ reading: Reading, _ copies: [String: String]) -> BookEntry? {
    if let id = copies[reading.id], let b = books.first(where: { $0.id == id }) { return b }
    return findCopy(books, reading.title, reading.author, reading.fp)
}

// MARK: - notes on a passage

private let MAX_QUOTE = 600
private let MAX_HIGHLIGHT = 2000
private let AROUND = 48

/// The passage a note is about, to find it again in another copy: its text, and a little of the text around it.
public struct Passage: Sendable, Equatable {
    public var quote: String
    public var before: String
    public var after: String
    public var at: Double
}

private func cutText(_ text: String, _ most: Int) -> String {
    if text.utf16.count <= most { return text }
    var u = Array(text.utf16.prefix(most))
    if UTF16.isLeadSurrogate(u.last!) { u.removeLast() }
    return String(decoding: u, as: UTF16.self)
}

/// `text`: the text selected, from `a` to `z`; `textOf`: a block's text; `at`: how far into the book `z` is.
public func passageOf(_ text: String, _ a: Position, _ z: Position, at: Double, _ textOf: (Int) -> String) -> Passage {
    let first = textOf(a.b)
    let last = textOf(z.b)
    let cut = text.utf16.count > MAX_QUOTE
    let from = min(max(0, a.o), first.utf16.count)
    let to = min(max(0, z.o), last.utf16.count)
    return Passage(
        quote: cutText(text, MAX_QUOTE), before: first.jsSlice(max(0, from - AROUND), from),
        after: cut ? "" : last.jsSlice(to, min(last.utf16.count, to + AROUND)), at: min(1, max(0, at)))
}

/// Where open notes are in this copy. Ones whose passage isn't in it are left out.
public func placeNotes(_ conv: Conversion, _ notes: [ReadingNote]) async throws -> [String: Located] {
    var anchors: [String: Anchor] = [:]
    for n in notes where !n.locked {
        if let q = n.quote, !q.isEmpty { anchors[n.id] = Anchor(at: n.at, text: q, before: n.before, after: n.after) }
    }
    return try await locate(conv, anchors).filter { $0.value.found }
}

/// Whether a note's passage is on the page from `pos` to `end` (where the next page starts).
public func onPage(_ at: Located, _ pos: Position, _ end: Position?) -> Bool {
    let startsBefore = end.map { at.b < $0.b || (at.b == $0.b && at.o < $0.o) } ?? (at.b == pos.b)
    return startsBefore && (at.endB > pos.b || (at.endB == pos.b && at.endO > pos.o))
}

// MARK: - highlights shared

/// As many of a person's highlights as the server keeps for one reading: the latest.
public let MAX_SHARED_HIGHLIGHTS = 1000

/// Every reading joined shares highlights, from when this phone first knows of it: earlier ones were made for oneself.
public func withShares(_ s: FriendsSaved, _ now: Double) -> FriendsSaved {
    var out = s
    let joined = (s.home?.readings ?? []).filter(\.joined).map(\.id)
    out.shares = Dictionary(joined.map { ($0, s.shares?[$0] ?? HighlightShare(since: now)) }) { a, _ in a }
    return out
}

public struct HighlightChanges: Sendable, Equatable {
    public var changed: [Highlight]
    public var gone: [String]
    public var whole: Bool
    public var none: Bool { !whole && changed.isEmpty && gone.isEmpty }
}

/// What `HighlightShare.sent` keeps of a highlight: sent again when it changes.
public func highlightKey(_ h: Highlight) -> String { "\(h.b):\(h.s):\(h.e):\(h.color.rawValue)" }

/// What to tell the server, for a book's highlights as they are now.
public func highlightChanges(_ share: HighlightShare, _ highlights: [Highlight]) -> HighlightChanges {
    let now = share.on ? Array(highlights.filter { $0.createdAt >= share.since }.sorted { $0.createdAt < $1.createdAt }.suffix(MAX_SHARED_HIGHLIGHTS)) : []
    if share.clear { return HighlightChanges(changed: now, gone: [], whole: true) }
    let ids = Set(now.map(\.id))
    return HighlightChanges(
        changed: now.filter { share.sent[$0.id] != highlightKey($0) }, gone: share.sent.keys.filter { !ids.contains($0) }.sorted(), whole: false)
}

/// A highlight as it's sent: without the note its owner may have added to it.
public struct SharedHighlight: Codable, Sendable, Equatable {
    public var id: String
    public var color: String
    public var quote: String
    public var before: String
    public var after: String
    public var at: Double
}

/// `highlights` with the text around them. Ones that can't be read now are left out.
public func sharedHighlights(_ conv: Conversion, _ highlights: [Highlight]) async throws -> [SharedHighlight] {
    let anchors = try await anchorsOn(conv, highlights.map { RemapMark(key: $0.id, b: $0.b, o: $0.s, end: $0.e, text: $0.text) })
    return highlights.compactMap { h in
        guard let a = anchors[h.id], let start = a.at else { return nil }
        let quote = cutText(a.text, MAX_HIGHLIGHT)
        if quote.jsTrimmed.isEmpty { return nil }
        let end = start + Double(h.e - h.s) / Double(max(1, conv.totalChars))
        return SharedHighlight(
            id: h.id, color: h.color.rawValue, quote: quote, before: a.before ?? "", after: quote.utf16.count < a.text.utf16.count ? "" : a.after ?? "",
            at: min(1, max(0, end)))
    }
}

// MARK: - invitations

/// "ABCDE-FGHJK".
public func showCode(_ code: String) -> String { code.count == 10 ? "\(code.prefix(5))-\(code.dropFirst(5))" : code }

/// The code in what was typed, pasted or opened: a code, an invitation's link, or its whole message.
public func inviteCode(_ text: String) -> String? {
    let t = text.uppercased()
    let plain = String(t.filter { $0 != "-" && !$0.isWhitespace })
    if plain.wholeMatch(of: /[A-HJ-NP-Z2-9]{10}/) != nil { return plain }
    if let m = t.firstMatch(of: /(?:#|PHYLLA:\/\/INVITE\/)([A-HJ-NP-Z2-9]{10})(?![A-Z0-9])/) { return String(m.1) }
    if let m = t.firstMatch(of: /(?:^|[^A-Z0-9])([A-HJ-NP-Z2-9]{5})-([A-HJ-NP-Z2-9]{5})(?![A-Z0-9])/) { return String(m.1 + m.2) }
    return nil
}
