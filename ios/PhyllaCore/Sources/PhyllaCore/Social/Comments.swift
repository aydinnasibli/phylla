import Foundation

// Comments and reactions on the highlights shared in a book read together,
// as the phone shows them: the server's with the ones still waiting, and
// which are new. Pure.

/// On `owner`'s highlight `ref` (its id on their phone). A reaction's body is its emoji.
public struct Comment: Codable, Sendable, Equatable, Identifiable {
    public var id: String
    public var by: String
    public var owner: String
    public var ref: String
    public var kind: ReadingNote.Kind
    public var body: String
    public var made: Double

    public init(id: String, by: String, owner: String, ref: String, kind: ReadingNote.Kind = .note, body: String, made: Double = 0) {
        self.id = id
        self.by = by
        self.owner = owner
        self.ref = ref
        self.kind = kind
        self.body = body
        self.made = made
    }

    fileprivate func replaces(_ c: Comment) -> Bool { kind == .reaction && c.kind == .reaction && by == c.by && owner == c.owner && ref == c.ref }
}

/// A comment written and not sent yet.
public struct WaitingComment: Codable, Sendable, Equatable {
    public var reading: String
    public var comment: Comment

    public init(reading: String, comment: Comment) {
        self.reading = reading
        self.comment = comment
    }
}

/// A reading's comments, the oldest first: the server's, and ones not sent yet (a reaction waiting takes the place of the one before).
public func commentsIn(_ s: FriendsSaved, _ reading: String) -> [Comment] {
    let sent = s.details[reading]?.comments ?? []
    let ids = Set(sent.map(\.id))
    let waiting = (s.commentsWaiting ?? []).filter { $0.reading == reading && !ids.contains($0.comment.id) }.map(\.comment)
    let all = sent.filter { c in !waiting.contains { $0.replaces(c) } } + waiting
    return all.enumerated().sorted { ($0.element.made, $0.offset) < ($1.element.made, $1.offset) }.map(\.element)
}

extension [Comment] {
    public func on(_ owner: String, _ ref: String) -> [Comment] { filter { $0.owner == owner && $0.ref == ref } }
}

/// A comment added to the ones waiting: one reaction each on a highlight.
public func withWaiting(_ s: FriendsSaved, _ w: WaitingComment) -> FriendsSaved {
    var out = s
    out.commentsWaiting = (s.commentsWaiting ?? []).filter { !($0.reading == w.reading && w.comment.replaces($0.comment)) } + [w]
    return out
}

/// A comment gone, sent or not.
public func withoutComment(_ s: FriendsSaved, _ reading: String, _ id: String) -> FriendsSaved {
    var out = s
    out.commentsWaiting?.removeAll { $0.comment.id == id }
    out.details[reading]?.comments?.removeAll { $0.id == id }
    return out
}

/// A reading as the server has it now. The first time, what's there already isn't new.
public func withDetail(_ s: FriendsSaved, _ d: ReadingDetail) -> FriendsSaved {
    var out = s
    let ids = Set((d.comments ?? []).map(\.id))
    out.details[d.id] = d
    out.commentsSeen = s.commentsSeen ?? [:]
    out.commentsSeen![d.id] = s.commentsSeen?[d.id]?.intersection(ids) ?? ids
    return out
}

/// Comments the others wrote that this person hasn't seen.
public func newComments(_ s: FriendsSaved, _ reading: String, me: String?) -> [Comment] {
    guard let seen = s.commentsSeen?[reading] else { return [] }
    return (s.details[reading]?.comments ?? []).filter { $0.by != me && !seen.contains($0.id) }
}

public func withSeen(_ s: FriendsSaved, _ reading: String, _ ids: [String]) -> FriendsSaved {
    if ids.isEmpty { return s }
    var out = s
    out.commentsSeen = s.commentsSeen ?? [:]
    out.commentsSeen![reading, default: []].formUnion(ids)
    return out
}

/// "Mia commented on your highlight". Reactions beside comments go unsaid.
public func commentNews(_ new: [Comment], me: String?, _ nameOf: (String) -> String) -> String {
    let said = new.filter { $0.kind != .reaction }
    let news = said.isEmpty ? new : said
    guard news.count == 1, let one = news.first else {
        let by = Set(news.map(\.by))
        return "\(news.count) new \(said.isEmpty ? "reactions" : "comments")" + (by.count == 1 ? " from \(nameOf(by.first!))" : "")
    }
    let whose = one.owner == me ? "your highlight" : "a highlight"
    return one.kind == .reaction ? "\(nameOf(one.by)) reacted \(one.body) to \(whose)" : "\(nameOf(one.by)) commented on \(whose)"
}

/// "2 comments ❤️🔥"; empty when there's nothing.
public func commentCount(_ comments: [Comment]) -> String {
    let notes = comments.filter { $0.kind != .reaction }.count
    var reactions: [String] = []
    for c in comments where c.kind == .reaction && !reactions.contains(c.body) { reactions.append(c.body) }
    return [notes == 0 ? "" : "\(notes) \(notes == 1 ? "comment" : "comments")", reactions.joined()].filter { !$0.isEmpty }.joined(separator: " ")
}

/// Whether the others are shown this highlight of one's own, or will be once it's sent.
public func isShared(_ s: FriendsSaved, _ reading: String, _ h: Highlight) -> Bool {
    guard let share = s.shares?[reading] else { return false }
    return share.on && (s.highlightsTold == true && h.createdAt >= share.since || commentedOn(s, reading).contains(h.id))
}

/// One's own highlights with comments on them: the others have these, also when this phone signed in only afterwards.
public func commentedOn(_ s: FriendsSaved, _ reading: String) -> Set<String> {
    guard let me = s.home?.me?.id else { return [] }
    return Set((s.details[reading]?.comments ?? []).filter { $0.owner == me }.map(\.ref))
}

/// Sharing turned off in a reading: comments on this person's highlights there go with them.
public func withoutOwnComments(_ s: FriendsSaved, _ reading: String, me: String?) -> FriendsSaved {
    var out = s
    out.commentsWaiting?.removeAll { $0.reading == reading && $0.comment.owner == me }
    out.details[reading]?.comments?.removeAll { $0.owner == me }
    return out
}

/// "12 min ago"; nil from a week on: a date says it better.
public func agoText(_ made: Double, _ now: Double) -> String? {
    let minute = 60_000.0
    let hour = 60 * minute
    let day = 24 * hour
    let ms = now - made
    if ms < minute { return "just now" }
    if ms < hour { return "\(Int(ms / minute)) min ago" }
    if ms < day { return "\(Int(ms / hour)) h ago" }
    if ms < 2 * day { return "yesterday" }
    return ms < 7 * day ? "\(Int(ms / day)) days ago" : nil
}
