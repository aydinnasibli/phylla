import AuthenticationServices
import PhyllaCore
import Foundation
import Observation
import Security

// The friends features' state: who is signed in, friends, books read
// together, and what waits to be sent. Kept in friends.json, so the screens
// work offline. One request at a time, in order, so an older answer never
// replaces a newer one.

/// The sign-in, in the Keychain: only on this phone, and not in its backups.
private final class KeychainSession: SessionStore {
    private let item: [CFString: Any] = [
        kSecClass: kSecClassGenericPassword, kSecAttrService: "com.aydinnasibli.phylla.friends", kSecAttrAccount: "session",
    ]

    func read() -> String? {
        var out: CFTypeRef?
        let query = item.merging([kSecReturnData: true, kSecMatchLimit: kSecMatchLimitOne]) { $1 }
        guard SecItemCopyMatching(query as CFDictionary, &out) == errSecSuccess, let d = out as? Data else { return nil }
        return String(decoding: d, as: UTF8.self)
    }

    func write(_ value: String?) {
        guard let value else {
            SecItemDelete(item as CFDictionary)
            return
        }
        let data: [CFString: Any] = [kSecValueData: Data(value.utf8)]
        if SecItemUpdate(item as CFDictionary, data as CFDictionary) == errSecItemNotFound {
            let new = item.merging(data) { $1 }.merging([kSecAttrAccessible: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly]) { $1 }
            SecItemAdd(new as CFDictionary, nil)
        }
    }
}

@Observable final class Friends {
    static let shared = Friends()

    /// This build has a server (shared/assets/server.json): without one, nothing of friends shows.
    let on: Bool
    /// Ways to sign in besides a password that are set up on the server.
    let google: Bool
    let apple: Bool
    private(set) var signedIn = false
    /// The address a code was sent to, for a new account or (`resetting`) a forgotten password.
    private(set) var waitingFor: String?
    private(set) var resetting = false
    /// Signed in, with a password still to choose.
    private(set) var needsPassword = false
    private(set) var saved = FriendsSaved()
    /// Something the person asked for is on its way.
    private(set) var busy = false
    /// Why the last look at the server failed, until one works.
    private(set) var trouble: String?
    /// An invitation opened, to answer once signed in.
    private(set) var invite: String?

    var home: FriendsHome? { saved.home }
    var meId: String? { home?.me?.id }

    @ObservationIgnored private let api: FriendsApi
    @ObservationIgnored private let invitePage: String
    @ObservationIgnored private let googleClient: String
    @ObservationIgnored private var appleSecret = ""
    @ObservationIgnored private var tail: Task<Void, Never>?
    /// Goes up when someone signs out: an answer still on its way is for nobody then.
    @ObservationIgnored private var person = 0
    @ObservationIgnored private var sending = false
    @ObservationIgnored private var highlightLine: Task<Void, Never>?
    @ObservationIgnored private var highlightsSoon: Task<Void, Never>?
    @ObservationIgnored private var commentLine: Task<Void, Never>?
    @ObservationIgnored private var model: AppModel { AppModel.shared }
    @ObservationIgnored private var file: URL { model.storage.file("friends.json") }

    private init() {
        let config = ServerConfig.read(AppModel.shared.assetsDir)
        on = config.on
        invitePage = config.invitePage
        googleClient = config.googleIos
        google = !config.googleIos.isEmpty
        apple = config.apple
        api = FriendsApi(config, KeychainSession())
        guard on else { return }
        let file = AppModel.shared.storage.file("friends.json")
        let kept = readJson(file, as: FriendsSaved.self)
        // The Keychain outlives the app: installed again, it starts signed out.
        if api.signedIn && kept == nil { api.startOver() }
        look()
        if signedIn, let kept { saved = withShares(kept, now()) }
    }

    private func now() -> Double { (Date().timeIntervalSince1970 * 1000).rounded() }

    private func look() {
        signedIn = api.signedIn
        waitingFor = api.waitingFor
        resetting = api.resetting
        needsPassword = api.needsPassword
    }

    private func change(_ patch: (inout FriendsSaved) -> Void) {
        var next = saved
        patch(&next)
        if next == saved { return }
        saved = next
        _ = saveJson(file, encoding: next)
    }

    private func forget() {
        person += 1
        saved = FriendsSaved()
        trouble = nil
        removeJson(file)
        look()
    }

    /// One request, after the ones before it.
    private func ask<T: Sendable>(_ work: @escaping (FriendsApi) async throws -> T) async throws -> T {
        let who = person
        let gone = FriendsError("Sign in first.", .signedOut)
        let before = tail
        let request = Task { () -> Result<T, any Error> in
            await before?.value
            guard who == person else { return .failure(gone) }
            do { return .success(try await work(api)) } catch { return .failure(error) }
        }
        tail = Task { _ = await request.value }
        let answer = await request.value
        guard who == person else { throw gone }
        if case .failure(let e as FriendsError) = answer, e.kind == .signedOut { forget() }
        return try answer.get()
    }

    /// Something the person asked for: they're told if it fails.
    private func act(_ work: @escaping () async throws -> Void) {
        if busy { return }
        busy = true
        Task {
            defer { busy = false }
            do { try await work() } catch let e as FriendsError {
                look()
                Alerts.alert(e.kind == .offline ? "No connection" : "Friends", e.message)
            } catch {}
        }
    }

    private func take(_ h: FriendsHome) {
        change { s in
            let here = Set(h.readings.map(\.id))
            s.home = h
            s.details = s.details.filter { here.contains($0.key) }
            s.copies = s.copies.filter { here.contains($0.key) }
            s.reached = s.reached.filter { here.contains($0.key) }
            s.waiting = s.waiting.filter { here.contains($0.reading) }
            s.commentsWaiting = s.commentsWaiting?.filter { here.contains($0.reading) }
            s.commentsSeen = s.commentsSeen?.filter { here.contains($0.key) }
            if h.me?.sharing != true { s.sent = nil }
            s = withShares(s, now())
        }
    }

    // MARK: - signing in

    /// `login`: a username or an email.
    func signIn(_ login: String, _ password: String) {
        act { [self] in
            try await ask { try await $0.signIn(login, password) }
            look()
            if signedIn { try await entered() }
        }
    }

    func createAccount(_ username: String, _ email: String, _ password: String) {
        act { [self] in
            try await ask { try await $0.createAccount(username, email, password) }
            look()
        }
    }

    func forgotPassword(_ email: String) {
        act { [self] in
            try await ask { try await $0.forgotPassword(email) }
            look()
        }
    }

    func sendCodeAgain() {
        act { [self] in
            try await ask { try await $0.sendCodeAgain() }
            Alerts.alert("Code sent", "We sent a new code. The one before no longer works.")
        }
    }

    func enterCode(_ code: String) {
        act { [self] in
            try await ask { try await $0.enterCode(code) }
            try await entered()
        }
    }

    func choosePassword(_ password: String) {
        act { [self] in
            try await ask { try await $0.choosePassword(password) }
            look()
        }
    }

    /// `show` opens Google's page and answers the address it came back to.
    func enterWithGoogle(_ show: @escaping (URL, String) async throws -> URL) {
        act { [self] in
            let google = GoogleSignIn(client: googleClient)
            let back: URL
            do { back = try await show(google.page, google.scheme) } catch let e as ASWebAuthenticationSessionError where e.code == .canceledLogin { return } catch {
                throw FriendsError("Google’s page didn’t open. Try again in a moment.", .trouble)
            }
            guard let who = try await google.finish(back) else { return }
            try await ask { try await $0.enter(who) }
            try await entered()
        }
    }

    func askApple(_ r: ASAuthorizationAppleIDRequest) {
        appleSecret = signInSecret()
        r.requestedScopes = [.email]
        r.nonce = nonceHash(appleSecret)
    }

    func enterWithApple(_ result: Result<ASAuthorization, any Error>) {
        if case .failure(let e as ASAuthorizationError) = result, e.code == .canceled { return }
        act { [self] in
            guard case .success(let a) = result, let id = a.credential as? ASAuthorizationAppleIDCredential, let token = id.identityToken else {
                throw FriendsError("Apple sign-in didn’t work. Try again in a moment.", .trouble)
            }
            let who = Identity(.apple, idToken: String(decoding: token, as: UTF8.self), secret: appleSecret)
            try await ask { try await $0.enter(who) }
            try await entered()
        }
    }

    /// phylla://invite/CODE.
    func open(_ url: URL) {
        if on, url.host() == "invite" { openInvite(url.absoluteString) }
    }

    private func entered() async throws {
        look()
        let h = try await ask { try await $0.home() }
        // The account is new: the username asked for is theirs now, unless someone was faster.
        if h.me == nil, let name = api.username, let named = try? await ask({ try await $0.setProfile(name, sharing: false) }) { take(named) } else { take(h) }
        await settle()
    }

    func startOver() {
        api.startOver()
        look()
    }

    func signOut() {
        api.signOut()
        forget()
    }

    func deleteAccount() {
        act { [self] in
            try await ask { try await $0.deleteAccount() }
            forget()
        }
    }

    func setProfile(_ name: String, sharing: Bool) {
        act { [self] in
            take(try await ask { try await $0.setProfile(name, sharing: sharing) })
            await syncShelf()
        }
    }

    // MARK: - kept in step

    /// Look at the server again: at opening the app or a friends screen.
    func refresh() {
        guard on, signedIn else { return }
        Task {
            do {
                take(try await ask { try await $0.home() })
                trouble = nil
                await settle()
            } catch { trouble = (error as? FriendsError)?.message }
        }
    }

    /// Send what's waiting.
    private func settle() async {
        guard home?.me != nil else { return }
        await sendNotes()
        await syncShelf()
        await syncHighlights()
        await sendComments()
    }

    /// The shelf changed: a book was read or finished, hidden or shown.
    func shelfChanged() { Task { await syncShelf() } }

    private func syncShelf() async {
        guard home?.me?.sharing == true else { return }
        let now = sharedShelf(model.library.books)
        let changes = shelfChanges(saved.sent, now)
        if changes.none { return }
        // Not sent now: it is another time.
        guard (try? await ask({ try await $0.putShelf(changes) })) != nil else { return }
        change { $0.sent = Dictionary(now.map { ($0.id, $0) }) { $1 } }
    }

    /// Hide a book from friends, or show it again.
    func setHidden(_ id: String, _ hidden: Bool) {
        model.library.update(id) { $0.unshared = hidden ? true : nil }
        shelfChanged()
    }

    // MARK: - friends

    func sendInvite() {
        act { [self] in
            let code = try await ask { try await $0.makeInvite() }
            let typed = "open Friends and enter this code: \(showCode(code))"
            let how = invitePage.isEmpty ? "In Phylla, \(typed)" : "\(invitePage)#\(code)\n\nOr in Phylla, \(typed)"
            Alerts.share(["Let’s read together on Phylla.\n\n\(how)\n\nIt works once, for 14 days."])
        }
    }

    /// An invitation's link, or a code typed.
    func openInvite(_ text: String) {
        guard let code = inviteCode(text) else {
            Alerts.alert("That isn’t an invitation", "An invitation code has 10 letters and numbers, like ABCDE-23456.")
            return
        }
        invite = code
        Router.shared.showFriends()
    }

    /// Asked by the Friends screen, once there's a name to be friends under.
    func answerInvite() {
        guard let code = invite, !busy else { return }
        invite = nil
        act { [self] in
            let name = try await ask { try await $0.inviteFrom(code) }
            Alerts.alert(
                "Be friends with \(name)?", "You’ll be able to read books together. If you share your shelf, \(name) will see it.",
                [
                    AlertButton("Not now", .cancel),
                    AlertButton("Be friends") { self.act { self.take(try await self.ask { try await $0.acceptInvite(code) }) } },
                ])
        }
    }

    func shelfOf(_ friend: String) async throws -> FriendShelf { try await ask { try await $0.friendShelf(friend) } }

    func remove(_ friend: String, block: Bool) {
        act { [self] in take(try await ask { try await $0.removeFriend(friend, block: block) }) }
    }

    func unblock(_ user: String) {
        act { [self] in take(try await ask { try await $0.unblock(user) }) }
    }

    func report(_ user: String, note: String?, reason: String) {
        act { [self] in
            try await ask { try await $0.report(user, note: note, reason: reason) }
            Alerts.alert("Report sent", "Thank you. We’ll look at it.")
        }
    }

    // MARK: - reading together

    func startReading(_ title: String, _ author: String, _ fp: String?, _ friends: [String], then: @escaping (String) -> Void) {
        act { [self] in
            let (id, h) = try await ask { try await $0.startReading(title, author, fp, friends) }
            take(h)
            then(id)
        }
    }

    func inviteToReading(_ reading: String, _ friends: [String], then: @escaping () -> Void) {
        act { [self] in
            take(try await ask { try await $0.inviteToReading(reading, friends) })
            then()
        }
    }

    func answerReading(_ reading: String, join: Bool, then: @escaping () -> Void = {}) {
        act { [self] in
            take(try await ask { try await $0.answerReading(reading, join: join) })
            then()
        }
    }

    func reading(_ id: String) -> Reading? { home?.readings.first { $0.id == id } }

    func copyOf(_ r: Reading) -> BookEntry? { copyFor(model.books, r, saved.copies) }

    func pickCopy(_ reading: String, _ book: String) { change { $0.copies[reading] = book } }

    /// The readings joined that this book is read in.
    func readingsOf(_ book: String) -> [Reading] {
        (home?.readings ?? []).filter { $0.joined && copyOf($0)?.id == book }
    }

    /// A reading's notes: the server's, and ones not sent yet.
    func notesOf(_ reading: String) -> [ReadingNote] {
        let sent = saved.details[reading]?.notes ?? []
        let ids = Set(sent.map(\.id))
        return (sent + saved.waiting.filter { $0.reading == reading && !ids.contains($0.note.id) }.map(\.note)).sorted { $0.at < $1.at }
    }

    /// Its notes, and the others' highlights.
    func passagesOf(_ reading: String) -> [ReadingNote] {
        (notesOf(reading) + (saved.details[reading]?.highlights ?? [])).sorted { $0.at < $1.at }
    }

    func reachedIn(_ reading: String) -> Double { saved.reached[reading] ?? 0 }

    func isWaiting(_ note: String) -> Bool { saved.waiting.contains { $0.note.id == note } }

    func nameOf(_ user: String) -> String {
        if user == meId { return "You" }
        if let f = home?.friends.first(where: { $0.id == user }) { return f.name }
        return home?.readings.lazy.flatMap(\.members).first { $0.id == user }?.name ?? "Someone"
    }

    /// This phone's reader is here in the book.
    func readOn(_ book: String, percent: Double, reached: Double) {
        for r in readingsOf(book) {
            let far = max(reachedIn(r.id), percent, reached)
            change { $0.reached[r.id] = far }
            Task {
                guard let d = try? await ask({ try await $0.readOn(r.id, percent: percent, reached: far) }) else { return }
                heard(d)
                // The server answers again: what was made while it didn't goes now.
                await sendNotes()
                await syncHighlights()
                await sendComments()
            }
        }
    }

    /// A book was closed, its place saved.
    func closed(_ book: String) {
        guard signedIn, let e = model.library.book(book) else { return }
        let percent = isFinished(e) ? 1 : e.percent ?? 0
        readOn(book, percent: percent, reached: percent)
        shelfChanged()
        Task { await syncHighlights() }
    }

    /// Look at a reading again without moving on in it.
    func lookAt(_ reading: String) {
        Task { if let d = try? await ask({ try await $0.readOn(reading, percent: nil, reached: nil) }) { heard(d) } }
    }

    private func heard(_ d: ReadingDetail) {
        // Left meanwhile.
        guard let i = saved.home?.readings.firstIndex(where: { $0.id == d.id }) else { return }
        change {
            $0 = withDetail($0, d)
            $0.home?.readings[i].members = d.members
        }
    }

    /// Notes an earlier version left waiting.
    private func sendNotes() async {
        // One at a time; a note added meanwhile is taken along.
        if sending { return }
        sending = true
        defer { sending = false }
        var tried = Set<String>()
        while let w = saved.waiting.first(where: { !tried.contains($0.note.id) }) {
            tried.insert(w.note.id)
            func done() { change { $0.waiting.removeAll { $0.note.id == w.note.id } } }
            do {
                heard(try await ask { try await $0.addNote(w) })
                done()
            } catch let e as FriendsError {
                switch e.kind {
                case .refused:
                    done()
                    Alerts.alert(w.note.kind == .reaction ? "Your reaction wasn’t sent" : "Your note wasn’t sent", e.message)
                case .trouble: break
                default: return
                }
            } catch { return }
        }
    }

    // MARK: - highlights shared

    func sharesHighlights(_ reading: String) -> Bool { saved.shares?[reading]?.on == true }

    /// Turned on: ones made from now on. Turned off: the others no longer see any.
    func shareHighlights(_ reading: String, _ on: Bool) {
        change {
            $0.shares = ($0.shares ?? [:]).merging([reading: HighlightShare(on: on, since: now(), clear: true)]) { $1 }
            $0.highlightsTold = true
            $0 = withoutOwnComments($0, reading, me: meId)
        }
        Task { await syncHighlights() }
    }

    /// A highlight was made, changed or taken away, somewhere.
    func highlightsChanged() {
        guard signedIn, saved.shares?.isEmpty == false else { return }
        highlightsSoon?.cancel()
        let told = saved.highlightsTold == true
        highlightsSoon = Task {
            // Several come one after another.
            try? await Task.sleep(for: .milliseconds(told ? 2000 : 300))
            if Task.isCancelled { return }
            if !told { askToShare() }
            // Its own task: the next change stops only the waiting.
            Task { await syncHighlights() }
        }
    }

    /// The first highlight others would see: nothing is sent before the person knows.
    private func askToShare() {
        let r = home?.readings.first { r in
            guard let copy = copyOf(r), let share = saved.shares?[r.id] else { return false }
            return !highlightChanges(share, model.library.annotations.annotations(copy.id).highlights).changed.isEmpty
        }
        guard let r else { return }
        Alerts.alert(
            "Share your highlights?",
            "You’re reading this book with \(withWhom(r)). Highlights you make in it show up for them once they get that far, and you can all comment on them. Notes only for you stay private. You can turn this off on the book’s page in Friends.",
            [
                AlertButton("Don’t share", .cancel) { self.shareHighlights(r.id, false) },
                AlertButton("Share") {
                    self.change { $0.highlightsTold = true }
                    Task { await self.syncHighlights() }
                },
            ])
    }

    /// The server's copy of this person's highlights, brought in step. One at a time.
    private func syncHighlights() async {
        let before = highlightLine
        let work = Task {
            await before?.value
            await sendHighlights()
        }
        highlightLine = work
        await work.value
    }

    private func sendHighlights() async {
        for id in (saved.shares ?? [:]).keys {
            guard let r = reading(id), let share = saved.shares?[id] else { continue }
            if share.on && saved.highlightsTold != true { continue }
            let copy = copyOf(r)
            // No copy here now: what was shared stays.
            if copy == nil && !share.clear { continue }
            let changes = highlightChanges(share, copy.map { model.library.annotations.annotations($0.id).highlights } ?? [], commented: commentedOn(saved, id))
            if changes.none { continue }
            var going: [SharedHighlight] = []
            if let copy, !changes.changed.isEmpty {
                guard let m = model.library.store.loadManifest(copy.id) else { continue }
                let dir = model.storage.bookDir(copy.id)
                let read = await Task.detached(priority: .utility) { try? await sharedHighlights(conversionAt(dir, m), changes.changed) }.value
                guard let read else { continue }
                going = read
            }
            if going.isEmpty && changes.gone.isEmpty && !changes.whole { continue }
            let sent = going
            do {
                try await ask { try await $0.putHighlights(id, sent, gone: changes.gone, whole: changes.whole) }
            } catch let e as FriendsError where e.kind == .refused {
                // Refused for this one book (left meanwhile): the others still go.
                continue
            } catch { return }
            let ids = Set(sent.map(\.id))
            let keys = Dictionary(changes.changed.filter { ids.contains($0.id) }.map { ($0.id, highlightKey($0)) }) { $1 }
            change { s in
                // Turned off or on meanwhile: that comes next.
                guard var latest = s.shares?[id], latest.since == share.since, latest.on == share.on else { return }
                latest.sent = changes.whole ? keys : latest.sent.filter { !changes.gone.contains($0.key) }.merging(keys) { $1 }
                latest.clear = false
                s.shares?[id] = latest
            }
        }
    }

    func deleteNote(_ reading: String, _ id: String) {
        if isWaiting(id) {
            change { $0.waiting.removeAll { $0.note.id == id } }
            // It may be on its way already.
            Task { try? await ask { try await $0.deleteNote(id) } }
            return
        }
        act { [self] in
            try await ask { try await $0.deleteNote(id) }
            change { $0.details[reading]?.notes.removeAll { $0.id == id } }
        }
    }

    // MARK: - comments on highlights

    func commentsIn(_ reading: String) -> [Comment] { PhyllaCore.commentsIn(saved, reading) }

    func commentsOn(_ reading: String, _ owner: String, _ ref: String) -> [Comment] { commentsIn(reading).on(owner, ref) }

    /// The readings whose people see this highlight of one's own.
    func sharedIn(_ book: String, _ h: Highlight) -> [Reading] { readingsOf(book).filter { isShared(saved, $0.id, h) } }

    /// What friends and this person said on one's own highlights, by highlight, wherever they're shared.
    func commentsOnMine() -> [String: [Comment]] {
        guard let me = meId, let shares = saved.shares else { return [:] }
        return Dictionary(grouping: shares.keys.sorted().flatMap(commentsIn).filter { $0.owner == me }, by: \.ref)
    }

    func commentsOnMine(_ ref: String) -> [Comment] { commentsOnMine()[ref] ?? [] }

    func isUnsent(_ comment: String) -> Bool { saved.commentsWaiting?.contains { $0.comment.id == comment } == true }

    func newIn(_ reading: String) -> [Comment] { newComments(saved, reading, me: meId) }

    func seen(_ reading: String, _ comments: [Comment]) { change { $0 = withSeen($0, reading, comments.map(\.id)) } }

    func addComment(_ reading: String, _ owner: String, _ ref: String, _ body: String, kind: ReadingNote.Kind = .note) {
        guard let me = meId else { return }
        let c = Comment(id: UUID().uuidString.lowercased(), by: me, owner: owner, ref: ref, kind: kind, body: body.trimmed, made: now())
        change { $0 = withWaiting($0, WaitingComment(reading: reading, comment: c)) }
        Task {
            // The highlight goes first: a comment is on one the server has.
            if owner == me { await syncHighlights() }
            await sendComments()
        }
    }

    /// One reaction each: another takes its place, the same again takes it back.
    func react(_ reading: String, _ owner: String, _ ref: String, _ emoji: String) {
        if let had = commentsOn(reading, owner, ref).first(where: { $0.by == meId && $0.kind == .reaction }), had.body == emoji {
            deleteComment(reading, had.id)
        } else {
            addComment(reading, owner, ref, emoji, kind: .reaction)
        }
    }

    func deleteComment(_ reading: String, _ id: String) {
        let gone = { [self] in change { $0 = withoutComment($0, reading, id) } }
        guard isUnsent(id) else {
            act { [self] in
                try await ask { try await $0.deleteComment(id) }
                gone()
            }
            return
        }
        gone()
        // It may be on its way already.
        Task {
            guard (try? await ask({ try await $0.deleteComment(id) })) != nil else { return }
            gone()
        }
    }

    private func sendComments() async {
        let before = commentLine
        let work = Task {
            await before?.value
            await sendWaitingComments()
        }
        commentLine = work
        await work.value
    }

    private func sendWaitingComments() async {
        var tried = Set<String>()
        while let w = saved.commentsWaiting?.first(where: { !tried.contains($0.comment.id) }) {
            let c = w.comment
            tried.insert(c.id)
            func drop() { change { $0.commentsWaiting?.removeAll { $0.comment.id == c.id } } }
            if c.owner == meId, saved.shares?[w.reading]?.sent[c.ref] == nil {
                // Deleted meanwhile; else it's still to be sent.
                if let copy = reading(w.reading).flatMap(copyOf), !model.library.annotations.annotations(copy.id).highlights.contains(where: { $0.id == c.ref }) { drop() }
                continue
            }
            do {
                heard(try await ask { try await $0.addComment(w) })
                drop()
            } catch let e as FriendsError {
                switch e.kind {
                case .refused:
                    drop()
                    Alerts.alert(c.kind == .reaction ? "Your reaction wasn’t sent" : "Your comment wasn’t sent", e.message)
                case .trouble: break
                default: return
                }
            } catch { return }
        }
    }
}
