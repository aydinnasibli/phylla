import Foundation
import Testing

@testable import PhyllaCore

private typealias Comment = PhyllaCore.Comment

@Suite struct CommentsTests {
    private func said(_ id: String, by: String = "mia", owner: String = "me", _ kind: ReadingNote.Kind = .note, _ body: String = "x", made: Double = 0) -> Comment {
        Comment(id: id, by: by, owner: owner, ref: "h", kind: kind, body: body, made: made)
    }

    private func saved(_ c: Comment...) -> FriendsSaved {
        var s = FriendsSaved()
        s.details["r"] = ReadingDetail(id: "r", members: [], notes: [], comments: c)
        s.commentsSeen = ["r": []]
        return s
    }

    @Test func showsCommentsWaitingAfterTheOnesSentOneReactionEach() {
        var s = saved(said("a", made: 2), said("b", by: "me", .reaction, "😂", made: 1))
        s = withWaiting(s, WaitingComment(reading: "r", comment: said("c", by: "me", .reaction, "🔥", made: 3)))
        s = withWaiting(s, WaitingComment(reading: "r", comment: said("d", by: "me", .reaction, "❤️", made: 4)))
        s = withWaiting(s, WaitingComment(reading: "r", comment: said("e", by: "me", made: 5)))
        #expect(commentsIn(s, "r").map(\.id) == ["a", "d", "e"])
        #expect(commentsIn(s, "r").on("me", "h").map(\.id) == ["a", "d", "e"])
        #expect(commentsIn(s, "r").on("mia", "h").isEmpty)
        #expect(commentsIn(withoutComment(s, "r", "a"), "r").map(\.id) == ["d", "e"])
        // Sent meanwhile: not shown twice.
        s = withDetail(s, ReadingDetail(id: "r", members: [], notes: [], comments: [said("e", by: "me", made: 5)]))
        #expect(commentsIn(s, "r").map(\.id) == ["d", "e"])
        #expect(commentsIn(withoutOwnComments(s, "r", me: "me"), "r").isEmpty)
    }

    @Test func tellsWhatsNewButNotWhatWasThereTheFirstTime() {
        func detail(_ c: Comment...) -> ReadingDetail { ReadingDetail(id: "r", members: [], notes: [], comments: c) }
        var s = withDetail(FriendsSaved(), detail(said("a")))
        #expect(newComments(s, "r", me: "me").isEmpty)
        s = withDetail(s, detail(said("a"), said("b"), said("c", by: "me")))
        #expect(newComments(s, "r", me: "me").map(\.id) == ["b"])
        s = withSeen(s, "r", ["b"])
        #expect(newComments(s, "r", me: "me").isEmpty)
        s = withDetail(s, detail())
        #expect(s.commentsSeen?["r"] == [])
    }

    @Test func saysWhatsNewAndHowMuchThereIs() {
        let name = { (id: String) in id == "mia" ? "Mia" : "Leo" }
        #expect(commentNews([said("a")], me: "me", name) == "Mia commented on your highlight")
        #expect(commentNews([said("a", owner: "mia")], me: "me", name) == "Mia commented on a highlight")
        #expect(commentNews([said("a", .reaction, "🔥")], me: "me", name) == "Mia reacted 🔥 to your highlight")
        #expect(commentNews([said("a"), said("b")], me: "me", name) == "2 new comments from Mia")
        #expect(commentNews([said("a"), said("b", .reaction, "❤️")], me: "me", name) == "Mia commented on your highlight")
        #expect(commentNews([said("a", .reaction, "🔥"), said("b", .reaction, "❤️")], me: "me", name) == "2 new reactions from Mia")
        #expect(commentNews([said("a"), said("b", by: "leo")], me: "me", name) == "2 new comments")
        #expect(commentCount([]) == "")
        #expect(commentCount([said("a")]) == "1 comment")
        #expect(commentCount([said("a"), said("b"), said("c", .reaction, "❤️"), said("d", .reaction, "🔥"), said("e", .reaction, "🔥")]) == "2 comments ❤️🔥")
    }

    @Test func knowsWhichOfOnesHighlightsTheOthersSee() {
        var h = Highlight(id: "h", b: 0, s: 0, e: 4, color: .blue, text: "text", createdAt: 10)
        var s = FriendsSaved()
        s.shares = ["r": HighlightShare(since: 10)]
        #expect(!isShared(s, "r", h))
        s.highlightsTold = true
        #expect(isShared(s, "r", h))
        #expect(!isShared(s, "other", h))
        h.createdAt = 9
        #expect(!isShared(s, "r", h))
        s.shares = ["r": HighlightShare(on: false)]
        #expect(!isShared(s, "r", h))
    }

    @Test func keepsHighlightsWithCommentsSharedAfterSigningInAgain() {
        let h = Highlight(id: "h", b: 0, s: 0, e: 4, color: .blue, text: "text", createdAt: 10)
        let plain = Highlight(id: "plain", b: 0, s: 0, e: 4, color: .blue, text: "text", createdAt: 10)
        var s = saved(said("a"), Comment(id: "b", by: "me", owner: "mia", ref: "plain", kind: .note, body: "x", made: 0))
        s.home = FriendsHome(me: Me(id: "me", name: "Leo", sharing: false), friends: [], blocked: [], readings: [])
        s.shares = ["r": HighlightShare(since: 20)]
        #expect(commentedOn(s, "r") == ["h"])
        #expect(isShared(s, "r", h))
        #expect(!isShared(s, "r", plain))
        #expect(highlightChanges(s.shares!["r"]!, [h, plain], commented: commentedOn(s, "r")).changed == [h])
        s.shares = ["r": HighlightShare(on: false, since: 20)]
        #expect(!isShared(s, "r", h))
    }
}

@Suite struct KeptTests {
    private let a = Annotations(
        bookmarks: [
            Bookmark(id: "page", b: 3, o: 2, snippet: "snippet", createdAt: 0, name: "The storm"),
            Bookmark(id: "last", b: 9, o: 0, snippet: "snippet", createdAt: 0, name: ""),
        ],
        highlights: [
            Highlight(id: "plain", b: 1, s: 0, e: 4, color: .yellow, text: "text", createdAt: 0),
            Highlight(id: "noted", b: 3, s: 5, e: 9, color: .blue, text: "text", note: "why?", createdAt: 0),
            Highlight(id: "blank", b: 4, s: 0, e: 4, color: .pink, text: "text", note: " ", createdAt: 0),
        ])

    @Test func listsWhatWasKeptInTheBooksOrder() {
        #expect(keptIn(a).map(\.id) == ["plain", "page", "noted", "blank", "last"])
        #expect(keptIn(a, .notes).map(\.id) == ["noted"])
        #expect(keptIn(a, .bookmarks).map(\.id) == ["page", "last"])
        #expect(a.bookmarks.map(\.title) == ["The storm", nil])
        #expect(keptBefore(keptIn(a), Position(b: 3, o: 5)) == 2)
        let n = KeptCount(a)
        #expect(n == KeptCount(notes: 1, highlights: 2, bookmarks: 2))
        #expect(KeptFilter.allCases.map(n.of) == [5, 1, 2])
        #expect(n.line == "1 note, 2 highlights, 2 bookmarks")
        #expect(KeptCount(notes: 0, highlights: 0, bookmarks: 1).line == "1 bookmark")
    }

    @Test func theSliderStopsAtNotesAndBookmarks() {
        let stops = sliderStops(keptIn(a), ["plain": 0.1, "page": 0.30, "noted": 0.32, "blank": 0.4])
        #expect(stops == [SliderStop(f: 0.30, pos: Position(b: 3, o: 2), color: nil), SliderStop(f: 0.32, pos: Position(b: 3, o: 5), color: .blue)])
        #expect(stopAt(stops, 0.33, within: 0.015)?.f == 0.32)
        #expect(stopAt(stops, 0.29, within: 0.015)?.f == 0.30)
        #expect(stopAt(stops, 0.4, within: 0.015) == nil)
    }

    @Test func marksGoToThePageWithTheirBadge() throws {
        let mark = PageMark(b: 1, s: 0, e: 4, color: "#FFE58A", id: "m:h", line: "#B98A00", badge: PageBadge(text: "2", color: "#B98A00", ink: "#FFFFFF"))
        #expect(try JSONDecoder().decode(PageMark.self, from: JSONEncoder().encode(mark)) == mark)
        #expect(FromPage.parse(#"{"t":"openMark","ids":["m:h","f:r"]}"#) == .openMark(["m:h", "f:r"]))
    }

    @Test func aBookmarksNameIsSavedAndRead() throws {
        #expect(try JSONDecoder().decode(Bookmark.self, from: Data(#"{"id":"a","b":1,"o":2,"snippet":"s","createdAt":3}"#.utf8)).name == nil)
        #expect(try JSONDecoder().decode(Bookmark.self, from: JSONEncoder().encode(a.bookmarks[0])).name == "The storm")
    }

    @Test func saysHowLongAgo() {
        let h = 3_600_000.0
        #expect(agoText(1000, 0) == "just now")
        #expect(agoText(0, h / 5) == "12 min ago")
        #expect(agoText(0, 3 * h) == "3 h ago")
        #expect(agoText(0, 30 * h) == "yesterday")
        #expect(agoText(0, 100 * h) == "4 days ago")
        #expect(agoText(0, 200 * h) == nil)
    }
}
