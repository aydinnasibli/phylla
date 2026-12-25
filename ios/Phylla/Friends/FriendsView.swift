import AuthenticationServices
import PhyllaCore
import SwiftUI

// Friends: signing in, the people read with, books read together and the
// account's settings.

struct FriendsView: View {
    @Environment(\.colorScheme) private var scheme
    private let friends = Friends.shared

    var body: some View {
        let c = AppColors.of(scheme)
        let home = friends.home
        VStack(spacing: 0) {
            ScreenHead(title: "Friends", c: c) {
                if friends.busy { ProgressView() }
                if home?.me != nil {
                    Menu { InviteMenu() } label: { RoundFace(icon: "plus", c: c) }.accessibilityLabel("Add a friend")
                }
            }
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    if let home, home.me != nil, friends.signedIn, !friends.needsPassword {
                        People(home: home, c: c)
                    } else {
                        Group {
                            if !friends.signedIn {
                                if let sentTo = friends.waitingFor { EnterCode(sentTo: sentTo, c: c) } else { SignIn(c: c) }
                            } else if friends.needsPassword {
                                NewPassword(c: c)
                            } else if home != nil {
                                Profile(c: c)
                            } else {
                                loading(c)
                            }
                        }
                        .padding(.horizontal, WALL).readableColumn()
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.bottom, 48)
            }
            .scrollDismissesKeyboard(.interactively)
        }
        .background(c.bg)
        .onChange(of: friends.signedIn, initial: true) { friends.refresh() }
        .onChange(of: [friends.invite ?? "", home?.me?.id ?? "", friends.busy ? "busy" : ""], initial: true) {
            if home?.me != nil { friends.answerInvite() }
        }
    }

    private func loading(_ c: AppColors) -> some View {
        VStack(spacing: 8) {
            if let trouble = friends.trouble {
                Text(trouble).font(.app(15)).foregroundStyle(c.secondary).multilineTextAlignment(.center)
                TextButton(label: "Try again", c: c) { friends.refresh() }
            } else {
                ProgressView()
            }
        }
        .frame(maxWidth: .infinity, minHeight: 300)
    }
}

private struct Intro: View {
    let title: String
    let text: String
    let c: AppColors

    var body: some View {
        Text(title).font(.app(26, .bold)).foregroundStyle(c.text).padding(.top, 4).frame(maxWidth: .infinity, alignment: .leading)
        Text(text).font(.app(17)).lineSpacing(3).foregroundStyle(c.secondary).padding(.top, 8).padding(.bottom, 20).frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct SignIn: View {
    private enum Page { case signIn, create, forgot }
    private enum Line { case login, email, password }

    let c: AppColors
    @State private var page = Page.signIn
    /// The username, or when signing in the email instead.
    @State private var login = ""
    @State private var email = ""
    @State private var password = ""
    @FocusState private var typing: Line?
    @Environment(\.webAuthenticationSession) private var web
    @Environment(\.colorScheme) private var scheme
    private let friends = Friends.shared

    var body: some View {
        switch page {
        case .signIn:
            Intro(
                title: "Read with your friends",
                text: (friends.invite != nil ? "Sign in to accept your invitation. " : "")
                    + "Pick a book, read it at your own pace, and comment on each other’s highlights once you get to them. Your books stay on your phone: friends only see what you choose to share.",
                c: c)
            providers
            Field(hint: "Username or email", text: $login, c: c).textContentType(.username).plainTyping().keyboardType(.emailAddress)
                .focused($typing, equals: .login).submitLabel(.next).onSubmit { typing = .password }
            PasswordField(hint: "Password", text: $password, c: c).textContentType(.password)
                .focused($typing, equals: .password).submitLabel(.go).onSubmit(signIn).padding(.top, 10)
            WideButton(label: "Sign in", c: c, action: signIn).padding(.top, 12)
            TextButton(label: "Forgot password?", c: c) {
                if login.contains("@") { email = login }
                go(.forgot)
            }
            .padding(.top, 4)
            TextButton(label: "New here? Create an account", c: c) {
                if login.contains("@") {
                    email = login
                    login = ""
                }
                go(.create)
            }
        case .create:
            Intro(title: "Create your account", text: "Friends see your username, never your email.", c: c)
            providers
            Field(hint: "Username", text: $login, c: c).textContentType(.username).plainTyping()
                .focused($typing, equals: .login).submitLabel(.next).onSubmit { typing = .email }
            emailField.submitLabel(.next).onSubmit { typing = .password }.padding(.top, 10)
            PasswordField(hint: "Password", text: $password, c: c).textContentType(.newPassword)
                .focused($typing, equals: .password).submitLabel(.go).onSubmit(create).padding(.top, 10)
            Text("At least \(MIN_PASSWORD) characters.").font(.app(13)).foregroundStyle(c.secondary).padding(.horizontal, 4).padding(.top, 8)
            WideButton(label: "Create account", c: c, action: create).padding(.top, 12)
            TextButton(label: "I already have an account", c: c) { go(.signIn) }.padding(.top, 4)
        case .forgot:
            Intro(title: "Forgot your password?", text: "Type your account’s email. We’ll send a code to choose a new password.", c: c)
            emailField.submitLabel(.send).onSubmit(reset)
            WideButton(label: "Send code", c: c, action: reset).padding(.top, 12)
            TextButton(label: "Back to signing in", c: c) { go(.signIn) }.padding(.top, 4)
        }
    }

    @ViewBuilder private var providers: some View {
        if friends.apple {
            SignInWithAppleButton(.continue, onRequest: friends.askApple, onCompletion: friends.enterWithApple)
                .signInWithAppleButtonStyle(scheme == .dark ? .white : .black)
                // The button keeps the style it was made with.
                .id(scheme)
                .frame(height: 52).clipShape(Capsule()).padding(.bottom, 10)
        }
        if friends.google {
            GoogleButton { friends.enterWithGoogle { try await web.authenticate(using: $0, callbackURLScheme: $1) } }
        }
        if friends.apple || friends.google {
            HStack(spacing: 12) {
                c.border.frame(height: 1)
                Text("or").font(.app(14)).foregroundStyle(c.secondary)
                c.border.frame(height: 1)
            }
            .padding(.vertical, 16)
        }
    }

    private var emailField: some View {
        Field(hint: "Email", text: $email, c: c).textContentType(.emailAddress).plainTyping().keyboardType(.emailAddress).focused($typing, equals: .email)
    }

    private func go(_ to: Page) {
        password = ""
        page = to
    }

    private func signIn() { if !login.trimmed.isEmpty, !password.isEmpty { friends.signIn(login, password) } }
    private func create() { if !login.trimmed.isEmpty, !email.trimmed.isEmpty, !password.isEmpty { friends.createAccount(login, email, password) } }
    private func reset() { if !email.trimmed.isEmpty { friends.forgotPassword(email) } }
}

private struct EnterCode: View {
    let sentTo: String
    let c: AppColors
    @State private var code = ""
    private let friends = Friends.shared

    var body: some View {
        Intro(
            title: "Check your email",
            text: friends.resetting
                ? "If \(sentTo) has an account, a code is on its way. Type it here to choose a new password."
                : "We sent a code to \(sentTo). Type it here once to confirm the address is yours.",
            c: c)
        Field(hint: "Code", text: $code, c: c, big: !code.isEmpty).keyboardType(.numberPad).textContentType(.oneTimeCode)
        WideButton(label: "Continue", c: c) { if !code.trimmed.isEmpty { friends.enterCode(code) } }.padding(.top, 12)
        TextButton(label: "Send a new code", c: c) {
            code = ""
            friends.sendCodeAgain()
        }
        .padding(.top, 4)
        TextButton(label: "Start over", c: c) { friends.startOver() }
    }
}

private struct NewPassword: View {
    let c: AppColors
    @State private var password = ""

    var body: some View {
        Intro(title: "Choose a password", text: "At least \(MIN_PASSWORD) characters. You’ll use it with your username or email.", c: c)
        PasswordField(hint: "New password", text: $password, c: c).textContentType(.newPassword).submitLabel(.done).onSubmit(save)
        WideButton(label: "Save password", c: c, action: save).padding(.top, 12)
    }

    private func save() { if !password.isEmpty { Friends.shared.choosePassword(password) } }
}

/// Google asks for its own colours and logo on the button.
private struct GoogleButton: View {
    let action: () -> Void
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let dark = scheme == .dark
        Button(action: action) {
            HStack(spacing: 10) {
                Image("GoogleLogo").resizable().frame(width: 18, height: 18)
                Text("Continue with Google").font(.app(17, .medium)).foregroundStyle(dark ? Color(rgb: 0xE3E3E3) : Color(rgb: 0x1F1F1F))
            }
            .frame(maxWidth: .infinity, minHeight: 52)
            .background(dark ? Color(rgb: 0x131314) : .white, in: Capsule())
            .overlay(Capsule().stroke(dark ? Color(rgb: 0x8E918F) : Color(rgb: 0x747775), lineWidth: 1))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

private struct Profile: View {
    let c: AppColors
    @State private var name = ""
    @State private var sharing = false

    var body: some View {
        Intro(title: "Choose a username", text: "It’s how friends see you. 3 to 20 letters, numbers, dots or underscores.", c: c)
        Field(hint: "Username", text: $name, c: c).textContentType(.username).plainTyping().submitLabel(.done).onSubmit(done)
        Card(c: c) { SharingRow(on: $sharing, c: c) }.padding(.top, 12)
        WideButton(label: "Continue", c: c, action: done).padding(.top, 16)
    }

    private func done() { if !name.trimmed.isEmpty { Friends.shared.setProfile(name, sharing: sharing) } }
}

private struct SharingRow: View {
    @Binding var on: Bool
    let c: AppColors

    var body: some View {
        SwitchRow(
            title: "Share my shelf with friends", text: "The titles you’ve started or finished, and how far you are. You can hide any book.", on: $on, c: c)
    }
}

private struct InviteMenu: View {
    var body: some View {
        Button { Friends.shared.sendInvite() } label: { Label("Invite a friend", systemImage: "person.badge.plus") }
        Button { enterInvitation() } label: { Label("Enter a code", systemImage: "keyboard") }
    }
}

private func enterInvitation() {
    Alerts.prompt("Invitation code", placeholder: "ABCDE-23456", confirm: "Continue") { Friends.shared.openInvite($0) }
}

/// Friends' shelves, as last seen.
@MainActor @Observable final class FriendShelves {
    static let shared = FriendShelves()
    private(set) var shelves: [String: FriendShelf] = [:]
    @ObservationIgnored private var asked: [String: Date] = [:]

    /// Ask for the ones not asked for lately.
    func look(_ ids: [String]) async {
        for id in ids where Date().timeIntervalSince(asked[id] ?? .distantPast) > 60 {
            asked[id] = Date()
            if let s = try? await Friends.shared.shelfOf(id) { shelves[id] = s } else { asked[id] = nil }
        }
    }
}

private struct People: View {
    let home: FriendsHome
    let c: AppColors
    private let friends = Friends.shared

    var body: some View {
        let asked = home.readings.filter { !$0.joined }
        let joined = home.readings.filter(\.joined)
        VStack(alignment: .leading, spacing: 12) {
            if let trouble = friends.trouble { Text(trouble).font(.app(16)).foregroundStyle(c.secondary) }
            ForEach(asked) { r in invitation(r) }
            ForEach(joined) { r in together(r) }
        }
        .padding(.horizontal, WALL).readableColumn()
        if home.friends.isEmpty {
            VStack(alignment: .leading, spacing: 0) {
                Text("Nobody here yet").font(.app(26, .bold)).foregroundStyle(c.text)
                Text("Send a friend an invitation, then pick a book to read together.").font(.app(18)).lineSpacing(3).foregroundStyle(c.secondary).padding(.top, 8)
                WideButton(label: "Invite a friend", c: c) { friends.sendInvite() }.padding(.top, 22)
                TextButton(label: "Enter a code", c: c) { enterInvitation() }.padding(.top, 6)
            }
            .padding(.horizontal, WALL).padding(.top, 20).readableColumn()
        }
        ForEach(home.friends) { f in friend(f) }
        Color.clear.frame(height: 0).task(id: home.friends.map(\.id)) { await FriendShelves.shared.look(home.friends.map(\.id)) }
    }

    private func card(_ r: Reading, _ rows: some View) -> some View {
        Button { Router.shared.pushOnce(.together(r.id)) } label: {
            HStack(spacing: 14) {
                ReadingCover(r: r, width: 52)
                rows.frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(16)
            .background(c.card, in: RoundedRectangle(cornerRadius: 24))
            .contentShape(Rectangle())
        }
        .buttonStyle(CardPress())
    }

    private func invitation(_ r: Reading) -> some View {
        card(r, VStack(alignment: .leading, spacing: 4) {
            Text(r.title).font(.app(19, .bold)).foregroundStyle(c.text).lineLimit(2)
            Text("\(friends.nameOf(r.by)) wants to read this with you").font(.app(16)).foregroundStyle(c.secondary)
        }
        .multilineTextAlignment(.leading))
    }

    private func together(_ r: Reading) -> some View {
        card(r, VStack(alignment: .leading, spacing: 10) {
            Text(r.title).font(.app(19, .bold)).foregroundStyle(c.text).lineLimit(1)
            WhereEveryoneIs(members: r.members.filter(\.joined), c: c)
        })
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(
            "\(r.title), reading together. " + r.members.filter(\.joined).map { "\(friends.nameOf($0.id)) \(percentText($0.percent))" }.joined(separator: ", "))
        .accessibilityAddTraits(.isButton)
    }

    private func friend(_ f: Friend) -> some View {
        let shelf = FriendShelves.shared.shelves[f.id]
        let books = shelf?.sharing == true ? shelf?.books ?? [] : []
        return VStack(spacing: 0) {
            if !books.isEmpty {
                Shelf(c: c, height: 170) { FriendBooks(books: books, c: c) }.padding(.top, 30)
            }
            Button { Router.shared.pushOnce(.friend(f.id)) } label: {
                HStack(spacing: 12) {
                    Initial(id: f.id, name: f.name, size: 36)
                    Text(f.name).font(.app(20, .bold)).foregroundStyle(c.text)
                    Spacer(minLength: 8)
                    Text(status(f, shelf)).font(.app(16)).foregroundStyle(c.secondary).multilineTextAlignment(.trailing)
                }
                .lineLimit(2)
                .padding(.horizontal, WALL).frame(minHeight: 60)
                .contentShape(Rectangle())
            }
            .buttonStyle(CardPress())
            .padding(.top, books.isEmpty ? 10 : 0)
        }
    }

    private func status(_ f: Friend, _ shelf: FriendShelf?) -> String {
        if let b = f.now { return b.percent >= 0.01 ? "\(percentText(b.percent)) through \(b.title)" : "Started \(b.title)" }
        if let shelf { return shelf.sharing ? (shelf.books.isEmpty ? "Nothing on the shelf yet" : "") : "Doesn’t share a shelf" }
        return ""
    }
}

/// The book a friend reads now, cover out, and the rest spine out.
struct FriendBooks: View {
    let books: [SharedBook]
    let c: AppColors

    var body: some View {
        let mine = AppModel.shared.books
        let facing = books.first { !$0.finished }
        if let b = facing {
            Group {
                if let own = findCopy(mine, b.title, b.author, b.fp) {
                    CoverView(book: own, width: 92)
                } else {
                    CoverBox(key: b.id, title: b.title, author: b.author, width: 92, radius: 3) { EmptyView() }
                }
            }
            .padding(.trailing, 7)
        }
        ForEach(books.filter { $0.id != facing?.id }) { b in
            let own = findCopy(mine, b.title, b.author, b.fp)
            Spine(
                title: b.title, width: own.map { ShelfFacts.shared.width($0) } ?? CGFloat(spineWidth(nil, b.title)), height: spineHeight(b.id),
                color: own.map { ShelfFacts.shared.color($0) } ?? Int(coverColor(b.id)))
        }
        .accessibilityElement(children: .ignore)
    }
}

/// A reading's cover: this phone's copy's, or a made one.
struct ReadingCover: View {
    let r: Reading
    let width: CGFloat

    var body: some View {
        if let mine = Friends.shared.copyOf(r) {
            CoverView(book: mine, width: width)
        } else {
            CoverBox(key: r.id, title: r.title, author: r.author, width: width, radius: 3) { EmptyView() }
        }
    }
}

/// The book as a line, and everyone on it.
struct WhereEveryoneIs: View {
    let members: [Member]
    let c: AppColors
    private static let PIN: CGFloat = 26

    var body: some View {
        GeometryReader { g in
            ZStack(alignment: .leading) {
                Capsule().fill(c.board).frame(height: 8)
                // Whoever is furthest is drawn last, over the others.
                ForEach(members.sorted { $0.percent < $1.percent }) { m in
                    Initial(id: m.id, name: m.name, size: Self.PIN)
                        .overlay(Circle().stroke(c.card, lineWidth: 3))
                        .offset(x: (g.size.width - Self.PIN) * min(1, max(0, m.percent)))
                }
            }
            .frame(maxHeight: .infinity)
        }
        .frame(height: 30)
    }
}

struct AccountMenu<Face: View>: View {
    let home: FriendsHome
    let me: Me
    @ViewBuilder let face: () -> Face
    private let friends = Friends.shared

    var body: some View {
        Menu {
            Button {
                Alerts.prompt("Username", initial: me.name, confirm: "Save") { friends.setProfile($0, sharing: me.sharing) }
            } label: {
                Label("Change username", systemImage: "pencil")
            }
            if !home.blocked.isEmpty {
                Menu {
                    ForEach(home.blocked) { p in Button("Unblock \(p.name)") { friends.unblock(p.id) } }
                } label: {
                    Label("Blocked people", systemImage: "hand.raised")
                }
            }
            Button {
                let unsent = !friends.saved.waiting.isEmpty
                Alerts.alert(
                    "Sign out?",
                    unsent ? "Notes you wrote offline haven’t been sent, and will be lost." : "Your friends and notes are there when you sign in again.",
                    [AlertButton("Cancel", .cancel), AlertButton("Sign out", unsent ? .destructive : .normal) { friends.signOut() }])
            } label: {
                Label("Sign out", systemImage: "rectangle.portrait.and.arrow.right")
            }
            Button(role: .destructive) {
                Alerts.alert(
                    "Delete your account?",
                    "Your username, friends, shared shelf and the notes you wrote for friends are deleted, and books you started reading together end for everyone. This can’t be undone. The books on this phone stay.",
                    [AlertButton("Cancel", .cancel), AlertButton("Delete", .destructive) { friends.deleteAccount() }])
            } label: {
                Label("Delete account", systemImage: "trash")
            }
        } label: {
            face()
        }
    }
}
