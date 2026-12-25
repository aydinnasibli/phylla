import CryptoKit
import Foundation

// The friends server (Supabase, see server/): signing in with a password,
// Google or Apple, and the functions in server/supabase/migrations. Plain HTTPS requests.

/// Where the server is (shared/assets/server.json). Empty: this build has no friends features.
public struct ServerConfig: Codable, Sendable {
    public var url: String
    public var key: String
    public var invitePage: String
    /// Google's id for the iPhone app. Empty: no Google button.
    public var googleIos: String
    public var apple: Bool
    public var on: Bool { !url.isEmpty && !key.isEmpty }

    public init(url: String = "", key: String = "", invitePage: String = "", googleIos: String = "", apple: Bool = false) {
        self.url = url
        self.key = key
        self.invitePage = invitePage
        self.googleIos = googleIos
        self.apple = apple
    }

    public init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        func text(_ k: CodingKeys) throws -> String { try c.decodeIfPresent(String.self, forKey: k) ?? "" }
        self.init(
            url: try text(.url), key: try text(.key), invitePage: try text(.invitePage), googleIos: try text(.googleIos),
            apple: try c.decodeIfPresent(Bool.self, forKey: .apple) ?? false)
    }

    public static func read(_ assets: URL) -> ServerConfig {
        guard let d = try? Data(contentsOf: assets.appendingPathComponent("server.json")) else { return ServerConfig() }
        return (try? JSONDecoder().decode(ServerConfig.self, from: d)) ?? ServerConfig()
    }
}

/// `message` is for the person to read.
public struct FriendsError: Error, Equatable {
    public enum Kind: Sendable { case offline, signedOut, refused, trouble, unconfirmed, same }
    public var message: String
    public var kind: Kind

    public init(_ message: String, _ kind: Kind = .refused) {
        self.message = message
        self.kind = kind
    }
}

/// Where the sign-in is kept: private to the app.
@MainActor public protocol SessionStore: AnyObject {
    func read() -> String?
    func write(_ value: String?)
}

/// One POST: the address, headers and body in, the status and body out. Throws when there's no answer.
public typealias FriendsSender = @Sendable (URLRequest) async throws -> (Int, Data)

let OFFLINE = "Phylla couldn’t reach the internet. Check the connection and try again."
private let WRONG_PASSWORD = "That username, email or password isn’t right."
public let MIN_PASSWORD = 8
private let SHORT_PASSWORD = "Choose a password with at least \(MIN_PASSWORD) characters."
private let ODD = "Something went wrong on Phylla’s server. Try again in a moment."

func urlSafe(_ d: Data) -> String {
    d.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
}

/// A new secret for one sign-in.
public func signInSecret() -> String { urlSafe(Data((0..<32).map { _ in UInt8.random(in: 0...255) })) }

/// What Google and Apple are given of a secret; the server is given the secret itself, and compares.
public func nonceHash(_ secret: String) -> String { SHA256.hash(data: Data(secret.utf8)).map { String(format: "%02x", $0) }.joined() }

/// Who a person is, as Google or Apple signed it.
public struct Identity: Sendable, Equatable {
    public enum Provider: String, Sendable { case google, apple }
    public var provider: Provider
    public var idToken: String
    public var secret: String
    /// Google's, which the server checks against `idToken`.
    public var accessToken: String?

    public init(_ provider: Provider, idToken: String, secret: String, accessToken: String? = nil) {
        self.provider = provider
        self.idToken = idToken
        self.secret = secret
        self.accessToken = accessToken
    }
}

@MainActor public final class FriendsApi {
    private struct Session: Codable, Equatable {
        var access: String?
        var refresh: String?
        var expiresAt: Double = 0
        /// Making an account, or a forgotten password: the address a code was sent to.
        var email: String?
        var resetting: Bool?
        /// Asked for while making the account; it's the person's once the address is confirmed.
        var username: String?
        var needsPassword: Bool?
    }

    private let config: ServerConfig
    private let store: SessionStore
    private let sender: FriendsSender
    private let now: () -> Double
    private var session: Session
    private var renewing: Task<String, Error>?
    /// Typed while making an account, for when its code is entered. Never written down.
    private var password: String?

    public init(
        _ config: ServerConfig, _ store: SessionStore, now: @escaping () -> Double = { Date().timeIntervalSince1970 * 1000 },
        sender: @escaping FriendsSender = { r in
            let (d, answer) = try await URLSession.shared.data(for: r)
            return ((answer as? HTTPURLResponse)?.statusCode ?? 0, d)
        }
    ) {
        self.config = config
        self.store = store
        self.now = now
        self.sender = sender
        session = store.read().flatMap { try? JSONDecoder().decode(Session.self, from: Data($0.utf8)) } ?? Session()
    }

    public var signedIn: Bool { session.refresh != nil }

    /// The address a code was sent to and not entered yet.
    public var waitingFor: String? { session.refresh == nil ? session.email : nil }
    /// The code is for a forgotten password, not a new account.
    public var resetting: Bool { session.resetting == true }
    /// Signed in, with a password still to choose.
    public var needsPassword: Bool { signedIn && session.needsPassword == true }
    /// The username asked for while making the account.
    public var username: String? { session.username }

    private func keep(_ s: Session) {
        session = s
        store.write(s == Session() ? nil : (try? JSONEncoder().encode(s)).map { String(decoding: $0, as: UTF8.self) })
    }

    // MARK: - signing in

    private func address(_ email: String) throws -> String {
        let a = email.trimmingCharacters(in: .whitespacesAndNewlines)
        guard a.wholeMatch(of: /[^\s@]+@[^\s@]+\.[^\s@]+/) != nil else { throw FriendsError("That doesn’t look like an email address.") }
        return a
    }

    private func check(password: String) throws {
        if password.count < MIN_PASSWORD { throw FriendsError(SHORT_PASSWORD) }
    }

    /// `login`: a username or an email.
    public func signIn(_ login: String, _ password: String) async throws {
        var email = login.trimmingCharacters(in: .whitespacesAndNewlines)
        if !email.contains("@") {
            let found = JSONValue.parse(try await call("sign_in_email", ["p_username": .string(email), "p_password": .string(password)], signedIn: false))
            guard let e = found?.stringValue else { throw FriendsError(WRONG_PASSWORD) }
            email = e
        }
        do {
            let answer = try await auth("token?grant_type=password", ["email": .string(email), "password": .string(password)])
            keep(Session())
            try take(answer)
        } catch let e as FriendsError where e.kind == .unconfirmed {
            // The account was made, and its code never entered.
            self.password = password
            keep(Session(email: email))
            try await sendCodeAgain()
        }
    }

    public func createAccount(_ username: String, _ email: String, _ password: String) async throws {
        let email = try address(email)
        try check(password: password)
        _ = try await call("check_username", ["p_username": .string(username)], signedIn: false)
        let answer = try await auth("signup", ["email": .string(email), "password": .string(password)])
        // The server doesn't say an address is taken; it answers with somebody who has no way to sign in.
        if case .array(let ways)? = answer?["identities"], ways.isEmpty {
            throw FriendsError("There’s already an account with this email. Sign in, or tap “Forgot password?” to choose a new password.")
        }
        self.password = password
        keep(Session(email: email, username: username))
    }

    public func forgotPassword(_ email: String) async throws {
        let email = try address(email)
        _ = try await auth("recover", ["email": .string(email)])
        keep(Session(email: email, resetting: true))
    }

    public func sendCodeAgain() async throws {
        guard let email = waitingFor else { return }
        if resetting {
            _ = try await auth("recover", ["email": .string(email)])
        } else {
            _ = try await auth("resend", ["type": .string("signup"), "email": .string(email)])
        }
    }

    public func enterCode(_ code: String) async throws {
        guard let email = waitingFor else { throw FriendsError("Ask for a new code.") }
        // Digits as typed in any script.
        let digits = code.compactMap { $0.wholeNumberValue.map(String.init) }.joined()
        let answer = try await auth("verify", ["type": .string(resetting ? "recovery" : "email"), "email": .string(email), "token": .string(digits)])
        // The password on the server may be from somebody who tried this address before its owner did,
        // so it is always set again. If that fails now, the person is asked for one.
        let typed = resetting ? nil : password
        session.needsPassword = true
        try take(answer)
        if let typed { try? await setPassword(typed) }
    }

    /// After a forgotten password: other phones have to sign in again too.
    public func choosePassword(_ password: String) async throws {
        try check(password: password)
        try await setPassword(password)
        if let access = session.access { _ = try? await send("POST", "auth/v1/logout?scope=others", access, [:]) }
    }

    private func setPassword(_ password: String) async throws {
        do { _ = try await auth("user", ["password": .string(password)], method: "PUT", access: try await token()) } catch let e as FriendsError where e.kind == .same {}
        self.password = nil
        session.needsPassword = nil
        keep(session)
    }

    public func enter(_ who: Identity) async throws {
        var body: [String: JSONValue] = ["provider": .string(who.provider.rawValue), "id_token": .string(who.idToken), "nonce": .string(who.secret)]
        if let a = who.accessToken { body["access_token"] = .string(a) }
        let answer = try await auth("token?grant_type=id_token", body)
        keep(Session())
        try take(answer)
    }

    /// Back to the start of signing in.
    public func startOver() {
        password = nil
        keep(Session())
    }

    public func signOut() {
        let access = session.access
        keep(Session())
        // Only a courtesy to the server: the phone has already forgotten it.
        if let access { Task { _ = try? await post("auth/v1/logout?scope=local", access, [:]) } }
    }

    private func take(_ answer: JSONValue?) throws {
        guard let access = answer?["access_token"]?.stringValue, let refresh = answer?["refresh_token"]?.stringValue else { throw FriendsError(ODD, .trouble) }
        keep(
            Session(
                access: access, refresh: refresh, expiresAt: now() + (answer?["expires_in"]?.numberValue ?? 3600) * 1000, username: session.username,
                needsPassword: session.needsPassword))
    }

    /// A token good for a request, renewed when it's about to run out (once, however many ask: each renewal ends the one before).
    private func token(renew: Bool = false) async throws -> String {
        guard let refresh = session.refresh else { throw FriendsError("Sign in first.", .signedOut) }
        if !renew, let a = session.access, now() < session.expiresAt - 60_000 { return a }
        if let renewing { return try await renewing.value }
        let t = Task { () throws -> String in
            defer { renewing = nil }
            let (status, body) = try await post("auth/v1/token?grant_type=refresh_token", nil, ["refresh_token": .string(refresh)])
            // Signed out meanwhile: it stays so.
            guard session.refresh == refresh else { throw FriendsError("Sign in first.", .signedOut) }
            if (400...403).contains(status) {
                keep(Session())
                throw FriendsError("You’ve been signed out. Sign in again.", .signedOut)
            }
            guard (200...299).contains(status) else { throw FriendsError(ODD, .trouble) }
            try take(JSONValue.parse(body))
            return session.access!
        }
        renewing = t
        return try await t.value
    }

    private func auth(_ path: String, _ body: [String: JSONValue], method: String = "POST", access: String? = nil) async throws -> JSONValue? {
        let (status, data) = try await send(method, "auth/v1/\(path)", access, body)
        let o = JSONValue.parse(data)
        if (200...299).contains(status) { return o }
        throw switch o?["error_code"]?.stringValue {
        case "invalid_credentials": FriendsError(WRONG_PASSWORD)
        case "email_not_confirmed": FriendsError("Confirm your email first.", .unconfirmed)
        case "same_password": FriendsError("That’s already your password.", .same)
        case "weak_password": FriendsError(SHORT_PASSWORD)
        case "otp_expired": FriendsError("That code is wrong or has expired. Check it, or ask for a new one.")
        case "over_email_send_rate_limit": FriendsError("We just sent you an email. Wait a minute before asking for another.")
        case "over_request_rate_limit": FriendsError("Too many tries in a short time. Wait a few minutes and try again.")
        case "email_address_invalid", "validation_failed": FriendsError("That email address didn’t work. Check it and try again.")
        case "email_address_not_authorized": FriendsError("Phylla can’t send email to this address yet.")
        default: FriendsError(ODD, .trouble)
        }
    }

    // MARK: - the server's functions

    private func call(_ name: String, _ args: [String: JSONValue] = [:], signedIn: Bool = true) async throws -> Data {
        var (status, data) = try await post("rest/v1/rpc/\(name)", signedIn ? try await token() : nil, args)
        // The phone's clock can be wrong about when the token runs out.
        if status == 401, signedIn { (status, data) = try await post("rest/v1/rpc/\(name)", try await token(renew: true), args) }
        if (200...299).contains(status) { return data }
        let o = JSONValue.parse(data)
        if o?["code"]?.stringValue == "P0001", let said = o?["message"]?.stringValue { throw FriendsError(said) }
        throw FriendsError(ODD, .trouble)
    }

    private func read<T: Decodable>(_ data: Data) throws -> T {
        do { return try JSONDecoder().decode(T.self, from: data) } catch { throw FriendsError(ODD, .trouble) }
    }

    private func strings(_ l: [String]) -> JSONValue { .array(l.map(JSONValue.string)) }

    public func home() async throws -> FriendsHome { try read(await call("home")) }

    public func setProfile(_ name: String, sharing: Bool) async throws -> FriendsHome {
        try read(await call("set_profile", ["p_name": .string(name), "p_sharing": .bool(sharing)]))
    }

    public func putShelf(_ c: ShelfChanges) async throws {
        let books = try JSONEncoder().encode(c.changed)
        _ = try await call("put_shelf", ["p_books": JSONValue.parse(books) ?? .array([]), "p_gone": strings(c.gone), "p_whole": .bool(c.whole)])
    }

    public func friendShelf(_ friend: String) async throws -> FriendShelf { try read(await call("friend_shelf", ["p_friend": .string(friend)])) }

    public func makeInvite() async throws -> String {
        guard let code = JSONValue.parse(try await call("make_invite"))?.stringValue else { throw FriendsError(ODD, .trouble) }
        return code
    }

    public func inviteFrom(_ code: String) async throws -> String {
        guard let name = JSONValue.parse(try await call("invite_from", ["p_code": .string(code)]))?.stringValue else { throw FriendsError(ODD, .trouble) }
        return name
    }

    public func acceptInvite(_ code: String) async throws -> FriendsHome { try read(await call("accept_invite", ["p_code": .string(code)])) }

    public func removeFriend(_ friend: String, block: Bool) async throws -> FriendsHome {
        try read(await call("remove_friend", ["p_friend": .string(friend), "p_block": .bool(block)]))
    }

    public func unblock(_ user: String) async throws -> FriendsHome { try read(await call("unblock", ["p_user": .string(user)])) }

    /// The new reading's id, and everything with it in.
    public func startReading(_ title: String, _ author: String, _ fp: String?, _ friends: [String]) async throws -> (String, FriendsHome) {
        struct Started: Decodable {
            var id: String
            var home: FriendsHome
        }
        let s: Started = try read(
            await call(
                "start_reading",
                ["p_title": .string(title), "p_author": .string(author), "p_fp": fp.map(JSONValue.string) ?? .null, "p_friends": strings(friends)]))
        return (s.id, s.home)
    }

    public func inviteToReading(_ reading: String, _ friends: [String]) async throws -> FriendsHome {
        try read(await call("invite_to_reading", ["p_reading": .string(reading), "p_friends": strings(friends)]))
    }

    /// Join, or decline, leave, or (the one who started it) end it.
    public func answerReading(_ reading: String, join: Bool) async throws -> FriendsHome {
        try read(await call("answer_reading", ["p_reading": .string(reading), "p_join": .bool(join)]))
    }

    /// `percent` nil: only look. `reached`: the end of the page read, so notes on the page are open.
    public func readOn(_ reading: String, percent: Double?, reached: Double?) async throws -> ReadingDetail {
        try read(
            await call(
                "read_on",
                ["p_reading": .string(reading), "p_percent": percent.map(JSONValue.number) ?? .null, "p_reached": reached.map(JSONValue.number) ?? .null]))
    }

    public func addNote(_ w: WaitingNote) async throws -> ReadingDetail {
        let n = w.note
        return try read(
            await call(
                "add_note",
                [
                    "p_id": .string(n.id), "p_reading": .string(w.reading), "p_kind": .string((n.kind ?? .note).rawValue), "p_body": .string(n.body ?? ""),
                    "p_quote": .string(n.quote ?? ""), "p_before": .string(n.before ?? ""), "p_after": .string(n.after ?? ""), "p_at": .number(n.at),
                ]))
    }

    public func putHighlights(_ reading: String, _ highlights: [SharedHighlight], gone: [String], whole: Bool) async throws {
        let list = try JSONEncoder().encode(highlights)
        _ = try await call(
            "put_highlights",
            ["p_reading": .string(reading), "p_highlights": JSONValue.parse(list) ?? .array([]), "p_gone": strings(gone), "p_whole": .bool(whole)])
    }

    public func deleteNote(_ id: String) async throws { _ = try await call("delete_note", ["p_id": .string(id)]) }

    public func addComment(_ w: WaitingComment) async throws -> ReadingDetail {
        let c = w.comment
        return try read(
            await call(
                "add_comment",
                [
                    "p_id": .string(c.id), "p_reading": .string(w.reading), "p_owner": .string(c.owner), "p_highlight": .string(c.ref),
                    "p_kind": .string(c.kind.rawValue), "p_body": .string(c.body),
                ]))
    }

    public func deleteComment(_ id: String) async throws { _ = try await call("delete_comment", ["p_id": .string(id)]) }

    /// `note`: a note's or comment's id, to report that one.
    public func report(_ user: String, note: String?, reason: String) async throws {
        _ = try await call("report", ["p_user": .string(user), "p_note": note.map(JSONValue.string) ?? .null, "p_reason": .string(reason)])
    }

    public func deleteAccount() async throws {
        _ = try await call("delete_account")
        keep(Session())
    }

    // MARK: - requests

    private func post(_ path: String, _ access: String?, _ body: [String: JSONValue]) async throws -> (Int, Data) {
        try await send("POST", path, access, body)
    }

    private func send(_ method: String, _ path: String, _ access: String?, _ body: [String: JSONValue]) async throws -> (Int, Data) {
        guard let url = URL(string: "\(config.url)/\(path)") else { throw FriendsError(ODD, .trouble) }
        var r = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 20)
        r.httpMethod = method
        r.setValue(config.key, forHTTPHeaderField: "apikey")
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if let access { r.setValue("Bearer \(access)", forHTTPHeaderField: "Authorization") }
        r.httpBody = Data(JSONValue.object(body).serialized().utf8)
        do { return try await sender(r) } catch { throw FriendsError(OFFLINE, .offline) }
    }
}
