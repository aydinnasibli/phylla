import CryptoKit
import Foundation

// Google's sign-in for iPhone apps without its SDK: a page of Google's opens,
// comes back with a code, and the code is exchanged for who the person is.
// https://developers.google.com/identity/protocols/oauth2/native-app

public struct GoogleSignIn: Sendable {
    private let client: String
    private let verifier = signInSecret()
    private let state = signInSecret()
    private let secret = signInSecret()

    public init(client: String) { self.client = client }

    /// The address Google's page comes back to: the client id backwards, which is only this app's.
    public var scheme: String { client.split(separator: ".").reversed().joined(separator: ".") }
    private var redirect: String { "\(scheme):/oauth2redirect" }

    public var page: URL {
        var u = URLComponents(string: "https://accounts.google.com/o/oauth2/v2/auth")!
        u.queryItems = [
            "client_id": client, "redirect_uri": redirect, "response_type": "code", "scope": "openid email profile", "state": state,
            "nonce": nonceHash(secret), "code_challenge": urlSafe(Data(SHA256.hash(data: Data(verifier.utf8)))), "code_challenge_method": "S256",
        ].sorted { $0.key < $1.key }.map { URLQueryItem(name: $0.key, value: $0.value) }
        return u.url!
    }

    /// Nil: the person said no on Google's page.
    public func finish(_ back: URL, sender: FriendsSender = { r in
        let (d, answer) = try await URLSession.shared.data(for: r)
        return ((answer as? HTTPURLResponse)?.statusCode ?? 0, d)
    }) async throws -> Identity? {
        let failed = FriendsError("Google sign-in didn’t work. Try again in a moment.", .trouble)
        let items = URLComponents(url: back, resolvingAgainstBaseURL: false)?.queryItems ?? []
        func item(_ n: String) -> String? { items.first { $0.name == n }?.value }
        guard item("state") == state else { throw failed }
        if item("error") == "access_denied" { return nil }
        guard let code = item("code") else { throw failed }

        var form = URLComponents()
        form.queryItems = ["client_id": client, "code": code, "code_verifier": verifier, "grant_type": "authorization_code", "redirect_uri": redirect]
            .map { URLQueryItem(name: $0.key, value: $0.value) }
        var r = URLRequest(url: URL(string: "https://oauth2.googleapis.com/token")!, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 20)
        r.httpMethod = "POST"
        r.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        // A plus sign means a space in a form.
        r.httpBody = Data((form.percentEncodedQuery ?? "").replacingOccurrences(of: "+", with: "%2B").utf8)
        let status: Int
        let data: Data
        do { (status, data) = try await sender(r) } catch { throw FriendsError(OFFLINE, .offline) }
        let o = JSONValue.parse(data)
        guard (200...299).contains(status), let id = o?["id_token"]?.stringValue else { throw failed }
        return Identity(.google, idToken: id, secret: secret, accessToken: o?["access_token"]?.stringValue)
    }
}
