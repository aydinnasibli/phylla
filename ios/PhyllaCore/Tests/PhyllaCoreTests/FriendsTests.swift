import Foundation
import Testing
@testable import PhyllaCore

@Suite struct FriendsTests {
    private func book(_ id: String, _ title: String, _ author: String = "", percent: Double? = nil, fp: String? = nil) -> BookEntry {
        var b = BookEntry(id: id, title: title, author: author, fileName: "", sourceName: "s", size: 1, addedAt: 1, openedAt: 5, status: .ready, progress: 1)
        b.percent = percent
        b.fp = fp
        return b
    }

    @Test func sharesBooksStartedAndNotHidden() {
        var hidden = book("c", "Hidden", percent: 0.5)
        hidden.unshared = true
        var done = book("d", "Done", percent: 0.4)
        done.finished = true
        done.finishedAt = 9
        let shelf = sharedShelf([book("a", "Started", percent: 0.123), book("b", "New"), hidden, done])
        #expect(shelf == [SharedBook(id: "a", title: "Started", percent: 0.12, at: 5), SharedBook(id: "d", title: "Done", percent: 1, finished: true, at: 9)])
    }

    @Test func sendsOnlyWhatChanged() {
        let a = SharedBook(id: "a", title: "A", percent: 0.1)
        let a2 = SharedBook(id: "a", title: "A", percent: 0.2)
        #expect(shelfChanges(nil, [a]).whole)
        #expect(shelfChanges(["a": a], [a]).none)
        #expect(shelfChanges(["a": a, "b": SharedBook(id: "b", title: "B")], [a2]) == ShelfChanges(changed: [a2], gone: ["b"], whole: false))
    }

    @Test func findsTheSameBookInAnotherEdition() {
        #expect(sameWork("Pride and Prejudice", "Jane Austen", "PRIDE AND PREJUDICE (Penguin Classics)", "Austen, Jane"))
        #expect(sameWork("Émile", "", "Emile", "Rousseau"))
        #expect(!sameWork("Dune", "Frank Herbert", "Dune: Messiah", "Frank Herbert"))
        #expect(!sameWork("Poems", "Emily Dickinson", "Poems", "Robert Frost"))
        let books = [book("x", "Emma", "Jane Austen"), book("y", "Other", fp: "1:2:3")]
        #expect(findCopy(books, "Emma", "Jane Austen", "1:2:3")?.id == "y")
        #expect(findCopy(books, "Emma", "Jane Austen", "9:9:9")?.id == "x")
        let r = Reading(id: "r", title: "Emma", author: "Jane Austen", by: "me")
        #expect(copyFor(books, r, ["r": "y"])?.id == "y")
        #expect(copyFor(books, r, ["r": "removed"])?.id == "x")
    }

    @Test func readsACodeFromWhatWasTypedOrOpened() {
        #expect(inviteCode(" abcde-23456 ") == "ABCDE23456")
        #expect(inviteCode("https://x.org/i/#ABCDE23456") == "ABCDE23456")
        #expect(inviteCode("phylla://invite/ABCDE23456") == "ABCDE23456")
        #expect(inviteCode("Let’s read together on Phylla. The code is ABCDE-23456.") == "ABCDE23456")
        #expect(inviteCode("Let’s read together") == nil)
        #expect(showCode("ABCDE23456") == "ABCDE-23456")
    }

    private func mark(_ id: String, _ s: Int, _ e: Int, made: Double, _ color: HighlightColor = .yellow) -> Highlight {
        Highlight(id: id, b: 1, s: s, e: e, color: color, text: "own", note: "private", createdAt: made)
    }

    @Test func sharesHighlightsFromWhenAReadingIsJoined() throws {
        var s = FriendsSaved()
        s.home = FriendsHome(me: nil, friends: [], blocked: [], readings: [
            Reading(id: "r", title: "A", by: "x", joined: true), Reading(id: "asked", title: "B", by: "x"),
        ])
        s = withShares(s, 10)
        #expect(s.shares == ["r": HighlightShare(since: 10)])
        #expect(withShares(s, 20).shares?["r"]?.since == 10)
        let old = mark("old", 0, 3, made: 9)
        let new = mark("new", 4, 8, made: 11)
        #expect(highlightChanges(s.shares!["r"]!, [old, new]) == HighlightChanges(changed: [new], gone: [], whole: false))
    }

    @Test func sendsHighlightsChangedAndTakenAway() {
        let a = mark("a", 0, 5, made: 1)
        let b = mark("b", 6, 9, made: 2)
        let share = HighlightShare(sent: ["a": highlightKey(a), "b": highlightKey(b)])
        #expect(highlightChanges(share, [a, b]).none)
        let pink = mark("a", 0, 5, made: 1, .pink)
        #expect(highlightChanges(share, [pink]) == HighlightChanges(changed: [pink], gone: ["b"], whole: false))
        #expect(highlightChanges(HighlightShare(on: false, clear: true), [a]) == HighlightChanges(changed: [], gone: [], whole: true))
        #expect(highlightChanges(HighlightShare(on: false), [a]).none)
    }

    @Test func aSharedHighlightIsFoundInAnotherEditionWithoutItsNote() async throws {
        let filler = (0..<30).map { "Paragraph number \($0) of the filler text." }
        let story = "It was a bright cold day in April, and the clocks were striking."
        let here = TestConversion([story] + filler).conv
        let h = Highlight(id: "h", b: 0, s: 9, e: 24, color: .green, text: "bright cold day", note: "private", createdAt: 1)
        let sent = try await sharedHighlights(here, [h])
        #expect(sent.count == 1 && sent[0].quote == "bright cold day" && sent[0].before == "It was a " && sent[0].color == "green")
        #expect(!String(decoding: try JSONEncoder().encode(sent), as: UTF8.self).contains("private"))
        let there = TestConversion(["Contents", "One"] + [story] + filler).conv
        let n = ReadingNote(id: "n", by: "f", kind: .highlight, body: "green", quote: sent[0].quote, before: sent[0].before, after: sent[0].after, at: sent[0].at)
        let at = try #require(try await placeNotes(there, [n])["n"])
        #expect(at.b == 2 && at.o == 9 && at.endO == 24)
    }

    /// Losing this file signs the person out.
    @Test func readsWhatAnEarlierVersionKept() throws {
        let old = #"{"details":{"r":{"id":"r","members":[],"notes":[]}},"waiting":[],"copies":{},"reached":{}}"#
        let s = try JSONDecoder().decode(FriendsSaved.self, from: Data(old.utf8))
        #expect(s.shares == nil && s.details["r"]?.highlights == nil)
        #expect(newComments(s, "r", me: "me").isEmpty && commentsIn(s, "r").isEmpty)
    }

    @Test func knowsWhichNotesAreOnThePage() {
        let at = Located(b: 3, o: 10, endB: 3, endO: 20, chars: 0, found: true)
        #expect(onPage(at, Position(b: 3, o: 0), Position(b: 4, o: 0)))
        #expect(onPage(at, Position(b: 3, o: 15), Position(b: 4, o: 0)))
        #expect(!onPage(at, Position(b: 3, o: 20), Position(b: 4, o: 0)))
        #expect(!onPage(at, Position(b: 2, o: 0), Position(b: 3, o: 10)))
    }
}

@MainActor @Suite struct FriendsApiTests {
    private final class Memory: SessionStore {
        var value: String?
        func read() -> String? { value }
        func write(_ v: String?) { value = v }
    }

    private actor Server {
        var sent: [(String, String)] = []
        var answers: [(Int, String)] = []
        func all() -> [(String, String)] { sent }
        func will(_ status: Int, _ body: String) { answers.append((status, body)) }
        func answer(_ r: URLRequest) throws -> (Int, Data) {
            sent.append((r.url!.absoluteString.replacingOccurrences(of: "https://s.test/", with: ""), String(decoding: r.httpBody ?? Data(), as: UTF8.self)))
            if answers.isEmpty { throw URLError(.notConnectedToInternet) }
            let a = answers.removeFirst()
            return (a.0, Data(a.1.utf8))
        }
    }

    private let store = Memory()
    private let server = Server()
    private func api(_ now: Double = 0) -> FriendsApi {
        let server = server
        return FriendsApi(ServerConfig(url: "https://s.test", key: "k"), store, now: { now }) { try await server.answer($0) }
    }

    private func session(_ n: Int) -> String { #"{"access_token":"a\#(n)","refresh_token":"r\#(n)","expires_in":3600}"# }

    @Test func makesAnAccountAndRenewsTheSession() async throws {
        let api = api()
        await #expect(throws: FriendsError.self) { try await api.createAccount("ana", "me@x.org", "short") }
        #expect(await server.all().isEmpty)
        await server.will(204, "")
        await server.will(200, #"{"id":"u","identities":[{"provider":"email"}]}"#)
        try await api.createAccount("ana", " me@x.org ", "long enough")
        #expect(api.waitingFor == "me@x.org" && !api.resetting)
        #expect(!store.value!.contains("long enough"))
        await server.will(200, session(1))
        await server.will(422, #"{"error_code":"same_password"}"#)
        try await api.enterCode("123 456")
        let sent = await server.all()
        #expect(sent.map(\.0) == ["rest/v1/rpc/check_username", "auth/v1/signup", "auth/v1/verify", "auth/v1/user"])
        #expect(sent[2].1.contains("123456") && sent[2].1.contains(#""type":"email""#))
        #expect(api.signedIn && api.waitingFor == nil && !api.needsPassword && api.username == "ana")

        // After an hour, and after a restart.
        await server.will(200, session(2))
        await server.will(200, #"{"me":{"id":"u","name":"ana","sharing":true},"friends":[{"id":"f","name":"ben","now":null}],"blocked":[],"readings":[]}"#)
        let later = self.api(3_600_000)
        #expect(try await later.home().friends.first?.name == "ben")
        #expect(await server.all()[4].0 == "auth/v1/token?grant_type=refresh_token")
        #expect(later.username == "ana")
    }

    @Test func asksForAPasswordWhenTheOneTypedIsGone() async throws {
        store.value = #"{"expiresAt":0,"email":"me@x.org","username":"ana"}"#
        let api = api()
        await server.will(200, session(1))
        try await api.enterCode("1")
        #expect(api.signedIn && api.needsPassword)
    }

    @Test func saysWhenAnEmailHasAnAccount() async throws {
        await server.will(204, "")
        await server.will(200, #"{"id":"x","identities":[]}"#)
        let api = api()
        await #expect(throws: FriendsError.self) { try await api.createAccount("ana", "me@x.org", "long enough") }
        #expect(api.waitingFor == nil)
    }

    @Test func signsInWithAUsernameOrAnEmail() async throws {
        let api = api()
        await server.will(200, "null")
        await #expect(throws: FriendsError("That username, email or password isn’t right.")) { try await api.signIn("ana", "wrong") }
        await server.will(200, #""me@x.org""#)
        await server.will(200, session(1))
        try await api.signIn(" Ana ", "right")
        #expect(await server.all().last!.0 == "auth/v1/token?grant_type=password")
        #expect(await server.all().last!.1.contains("me@x.org"))
        #expect(api.signedIn && !api.needsPassword)

        api.startOver()
        await server.will(200, session(1))
        try await api.signIn("me@x.org", "right")
        #expect(await server.all().count == 4 && api.signedIn)
    }

    @Test func sendsTheCodeAgainToAnAccountNeverConfirmed() async throws {
        let api = api()
        await server.will(400, #"{"error_code":"email_not_confirmed"}"#)
        await server.will(200, "{}")
        try await api.signIn("me@x.org", "right pass")
        #expect(await server.all().last!.0 == "auth/v1/resend")
        #expect(api.waitingFor == "me@x.org" && !api.signedIn)
    }

    @Test func choosesANewPassword() async throws {
        let api = api()
        await server.will(200, "{}")
        try await api.forgotPassword("me@x.org")
        #expect(api.resetting)
        await server.will(200, session(1))
        try await api.enterCode("12345678")
        #expect(await server.all().last!.1.contains(#""type":"recovery""#))
        #expect(api.needsPassword && self.api().needsPassword)
        await server.will(200, "{}")
        await server.will(204, "")
        try await api.choosePassword("long enough")
        #expect(await server.all().suffix(2).map(\.0) == ["auth/v1/user", "auth/v1/logout?scope=others"])
        #expect(!api.needsPassword && api.signedIn)
    }

    @Test func signsInWithGoogle() async throws {
        let google = GoogleSignIn(client: "12-ab.apps.googleusercontent.com")
        #expect(google.scheme == "com.googleusercontent.apps.12-ab")
        let asked = Dictionary(uniqueKeysWithValues: URLComponents(url: google.page, resolvingAgainstBaseURL: false)!.queryItems!.map { ($0.name, $0.value!) })
        #expect(asked["redirect_uri"] == "com.googleusercontent.apps.12-ab:/oauth2redirect")
        let back = "\(google.scheme):/oauth2redirect?state=\(asked["state"]!)"
        let server = server
        let send: FriendsSender = { try await server.answer($0) }

        #expect(try await google.finish(URL(string: back + "&error=access_denied")!, sender: send) == nil)
        await #expect(throws: FriendsError.self) { try await google.finish(URL(string: "\(google.scheme):/oauth2redirect?state=other&code=c")!, sender: send) }
        #expect(await server.all().isEmpty)

        await server.will(200, #"{"id_token":"who","access_token":"t"}"#)
        let who = try #require(try await google.finish(URL(string: back + "&code=4/c%2Bd")!, sender: send))
        #expect(await server.all().last!.1.contains("c%2Bd"))
        #expect(who.idToken == "who" && who.accessToken == "t" && nonceHash(who.secret) == asked["nonce"])

        let api = api()
        await server.will(200, session(1))
        try await api.enter(who)
        let last = await server.all().last!
        #expect(last.0 == "auth/v1/token?grant_type=id_token" && last.1.contains(who.secret) && last.1.contains(#""provider":"google""#))
        #expect(api.signedIn)
    }

    @Test func readsAServerFileWithoutTheNewerLines() throws {
        let c = try JSONDecoder().decode(ServerConfig.self, from: Data(#"{"url":"u","key":"k","invitePage":""}"#.utf8))
        #expect(c.on && c.googleIos.isEmpty && !c.apple)
    }

    @Test func saysWhatTheServerSaidAndForgetsASessionThatEnded() async throws {
        store.value = #"{"access":"a","refresh":"r","expiresAt":9999999}"#
        let api = api()
        await server.will(400, #"{"code":"P0001","message":"Pick a friend."}"#)
        await #expect(throws: FriendsError("Pick a friend.")) { try await api.home() }
        await #expect { try await api.home() } throws: { ($0 as? FriendsError)?.kind == .offline }
        #expect(api.signedIn)
        await server.will(401, "{}")
        await server.will(400, "{}")
        await #expect { try await api.home() } throws: { ($0 as? FriendsError)?.kind == .signedOut }
        #expect(!api.signedIn && store.value == nil)
    }

    @Test func readsTheOthersHighlights() async throws {
        store.value = #"{"access":"a","refresh":"r","expiresAt":9999999}"#
        await server.will(204, "")
        try await api().putHighlights("r1", [SharedHighlight(id: "h", color: "pink", quote: "q", before: "", after: "", at: 0.5)], gone: ["g"], whole: false)
        #expect(await server.all().first!.0 == "rest/v1/rpc/put_highlights")
        await server.will(200, #"{"id":"r1","members":[],"notes":[],"highlights":[{"id":"h","by":"f","kind":"highlight","body":"pink","quote":"q","at":0.5,"locked":false},{"id":"i","by":"f","kind":"highlight","at":0.9,"locked":true}]}"#)
        let d = try await api().readOn("r1", percent: nil, reached: nil)
        #expect(d.highlights?.map(\.kind) == [.highlight, .highlight] && d.highlights?.first?.body == "pink" && d.highlights?.last?.locked == true)
    }

    @Test func sendsACommentAndReadsTheComments() async throws {
        store.value = #"{"access":"a","refresh":"r","expiresAt":9999999}"#
        await server.will(200, #"{"id":"r1","members":[],"notes":[],"highlights":[{"id":"x","ref":"h","by":"f","kind":"highlight","at":0.5,"locked":false}],"comments":[{"id":"c","by":"m","owner":"f","ref":"h","kind":"reaction","body":"🔥","made":5}]}"#)
        let c = PhyllaCore.Comment(id: "c", by: "m", owner: "f", ref: "h", kind: .reaction, body: "🔥", made: 5)
        let d = try await api().addComment(WaitingComment(reading: "r1", comment: c))
        #expect(await server.all().first!.0 == "rest/v1/rpc/add_comment")
        #expect(await server.all().first!.1 == #"{"p_body":"🔥","p_highlight":"h","p_id":"c","p_kind":"reaction","p_owner":"f","p_reading":"r1"}"#)
        #expect(d.comments == [c] && d.highlights?.first?.ref == "h")
    }

    @Test func sendsEveryArgumentAlsoTheEmptyOnes() async throws {
        store.value = #"{"access":"a","refresh":"r","expiresAt":9999999}"#
        await server.will(200, #"{"id":"r1","members":[],"notes":[{"id":"n","by":"f","at":0.9,"locked":true}]}"#)
        let d = try await api().readOn("r1", percent: nil, reached: nil)
        #expect(d.notes.first?.locked == true)
        let body = await server.all().first!.1
        #expect(body == #"{"p_percent":null,"p_reached":null,"p_reading":"r1"}"#)
    }
}
