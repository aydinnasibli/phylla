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
                if friends.busy { ProgressView().frame(width: 44, height: 44) }
                if home?.me != nil {
                    Menu { InviteMenu() } label: { MainFace(icon: "person.badge.plus", c: c) }.accessibilityLabel("Invite a friend")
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
        Text(title).font(.app(22, .bold)).foregroundStyle(c.text).padding(.top, 4).frame(maxWidth: .infinity, alignment: .leading)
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
                Text("or").font(.app(13)).foregroundStyle(c.secondary)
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

    /// The one with something new first, then the one read last.
    private var joinedReadings: [Reading] {
        func rank(_ r: Reading) -> (Int, Double, Double) { (friends.newIn(r.id).isEmpty ? 0 : 1, friends.copyOf(r)?.openedAt ?? 0, r.created ?? 0) }
        return home.readings.filter(\.joined).map { ($0, rank($0)) }.sorted { $0.1 > $1.1 }.map(\.0)
    }

    var body: some View {
        let asked = home.readings.filter { !$0.joined }
        let joined = joinedReadings
        if friends.trouble != nil || !asked.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                if let trouble = friends.trouble { Text(trouble).font(.app(15)).foregroundStyle(c.secondary) }
                ForEach(asked) { r in invitation(r) }
            }
            .padding(.horizontal, WALL).padding(.bottom, 20).readableColumn()
        }
        if let first = joined.first { TogetherShelf(r: first, c: c) }
        if joined.count > 1 {
            VStack(spacing: 12) { ForEach(joined.dropFirst()) { r in together(r) } }
                .padding(.horizontal, WALL).padding(.top, 20).readableColumn()
        }
        if home.friends.isEmpty {
            VStack(alignment: .leading, spacing: 0) {
                Text("Nobody here yet").font(.app(22, .bold)).foregroundStyle(c.text).accessibilityAddTraits(.isHeader)
                Text("Send a friend an invitation, then pick a book to read together.").font(.app(17)).lineSpacing(3).foregroundStyle(c.secondary).padding(.top, 8)
                WideButton(label: "Invite a friend", c: c) { friends.sendInvite() }.padding(.top, 22)
                TextButton(label: "Enter a code", c: c) { enterInvitation() }.padding(.top, 6)
            }
            .padding(.horizontal, WALL).padding(.top, joined.isEmpty ? 8 : 26).readableColumn()
        }
        ForEach(home.friends) { f in friend(f).padding(.top, f.id == home.friends.first?.id && joined.isEmpty ? 0 : 20) }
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
        card(r, VStack(alignment: .leading, spacing: 2) {
            Text(r.title).font(.app(17, .bold)).foregroundStyle(c.text).lineLimit(2)
            Text("\(friends.nameOf(r.by)) wants to read this with you").font(.app(15)).foregroundStyle(c.secondary)
        }
        .multilineTextAlignment(.leading))
    }

    private func together(_ r: Reading) -> some View {
        card(r, VStack(alignment: .leading, spacing: 10) {
            Text(r.title).font(.app(17, .bold)).foregroundStyle(c.text).lineLimit(1)
            WhereEveryoneIs(r: r, c: c)
        })
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(readingLabel(r))
        .accessibilityAddTraits(.isButton)
    }

    /// Who a friend is and what they read now, and under it their shelf.
    private func friend(_ f: Friend) -> some View {
        let shelf = FriendShelves.shared.shelves[f.id]
        let books = shelf?.sharing == true ? shelf?.books ?? [] : []
        let now = status(f, shelf)
        return VStack(spacing: 0) {
            Button { Router.shared.pushOnce(.friend(f.id)) } label: {
                HStack(spacing: 12) {
                    Initial(id: f.id, name: f.name, size: 40)
                    VStack(alignment: .leading, spacing: 1) {
                        Text(f.name).font(.app(20, .bold)).foregroundStyle(c.text).lineLimit(1)
                        if !now.isEmpty { Text(now).font(.app(15)).foregroundStyle(c.secondary).lineLimit(2).multilineTextAlignment(.leading) }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: "chevron.right").font(.system(size: 15, weight: .semibold)).foregroundStyle(c.text)
                }
                .padding(.horizontal, WALL).padding(.vertical, 6).frame(minHeight: 60)
                .contentShape(Rectangle())
            }
            .buttonStyle(CardPress())
            .accessibilityElement(children: .combine)
            if !books.isEmpty { Shelf(c: c, height: 170) { FriendBooks(books: books, c: c) } }
        }
    }

    private func status(_ f: Friend, _ shelf: FriendShelf?) -> String {
        if let b = f.now { return b.percent >= 0.01 ? "Reading \(b.title), \(percentText(b.percent))" : "Started \(b.title)" }
        if let shelf { return shelf.sharing ? (shelf.books.isEmpty ? "Nothing on the shelf yet" : "") : "Doesn’t share a shelf" }
        return ""
    }
}

@MainActor private func readingLabel(_ r: Reading) -> String {
    "\(r.title), reading together. " + r.members.filter(\.joined).map { "\(Friends.shared.nameOf($0.id)) \(percentText($0.percent))" }.joined(separator: ", ")
}

/// The book read together: on its shelf, and under it where everyone is and the last thing said.
private struct TogetherShelf: View {
    let r: Reading
    let c: AppColors
    private let friends = Friends.shared

    var body: some View {
        let news = friends.newIn(r.id).count
        let newText = news > 0 ? plural(news, "new comment", "new comments") : nil
        let alone = !r.members.contains { $0.id != friends.meId }
        let latest = friends.commentsIn(r.id).last { $0.kind != .reaction }
        let said = latest.map { "\(friends.nameOf($0.by)): \($0.body)" }
        Button { Router.shared.pushOnce(.together(r.id)) } label: {
            VStack(spacing: 0) {
                HStack(alignment: .bottom, spacing: 18) {
                    ReadingCover(r: r, width: 104)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(r.title).font(.app(22, .bold)).foregroundStyle(c.text).lineLimit(3)
                        Text(alone ? "Nobody has joined yet" : "With \(withWhom(r))").font(.app(15)).foregroundStyle(c.secondary).lineLimit(2)
                        if let newText { Text(newText).font(.app(15, .semibold)).foregroundStyle(c.accent).padding(.top, 6) }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.bottom, 14)
                }
                .padding(.horizontal, WALL).padding(.top, 4)
                Board(c: c)
                VStack(alignment: .leading, spacing: 16) {
                    WhereEveryoneIs(r: r, c: c)
                    if let latest {
                        Rule(c: c)
                        HStack(alignment: .top, spacing: 12) {
                            Initial(id: latest.by, name: r.members.first { $0.id == latest.by }?.name ?? friends.nameOf(latest.by), size: 32)
                            VStack(alignment: .leading, spacing: 3) {
                                Text(latest.body).font(.app(17, .semibold)).foregroundStyle(c.text).lineLimit(3)
                                if let quote = quote(latest) { Text("“\(quote)”").font(.quote(15)).lineSpacing(3).foregroundStyle(c.secondary).lineLimit(2) }
                            }
                        }
                        .frame(maxWidth: COLUMN_WIDTH, alignment: .leading)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, WALL).padding(.vertical, 18)
                .background(c.card, ignoresSafeAreaEdges: .horizontal)
            }
            .multilineTextAlignment(.leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(CardPress())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel([readingLabel(r), newText, said].compactMap { $0 }.joined(separator: ". "))
        .accessibilityAddTraits(.isButton)
    }

    /// The words a comment is about: one's own highlight's are on this phone, a friend's came with it.
    private func quote(_ said: PhyllaCore.Comment) -> String? {
        if said.owner == friends.meId {
            return friends.copyOf(r).flatMap { AppModel.shared.annotations($0.id).highlights.first { $0.id == said.ref }?.text }
        }
        return friends.passagesOf(r.id).first { $0.by == said.owner && $0.ref == said.ref && !$0.locked }?.quote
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

/// The book as a line, everyone on it, and their names under them.
struct WhereEveryoneIs: View {
    let r: Reading
    let c: AppColors
    private static let PIN: CGFloat = 28

    var body: some View {
        // Whoever is furthest is drawn last, over the others.
        let members = r.members.filter(\.joined).sorted { $0.percent < $1.percent }
        VStack(spacing: 5) {
            GeometryReader { g in
                ZStack(alignment: .leading) {
                    Capsule().fill(c.border).frame(height: 8)
                    ForEach(members) { m in
                        Initial(id: m.id, name: m.name, size: Self.PIN)
                            .overlay(Circle().stroke(c.card, lineWidth: 2))
                            .offset(x: (g.size.width - Self.PIN) * min(1, max(0, m.percent)))
                    }
                }
                .frame(maxHeight: .infinity)
            }
            .frame(height: 32)
            PinNames(along: members.map { min(1, max(0, $0.percent)) }, pin: Self.PIN) {
                ForEach(members) { m in
                    Text("\(Friends.shared.nameOf(m.id)) \(percentText(m.percent))").font(.app(13)).foregroundStyle(c.secondary).lineLimit(1)
                }
            }
        }
    }
}

/// Names under their pins; too many for one line go one after another, on as many as it takes.
nonisolated private struct PinNames: Layout {
    let along: [Double]
    let pin: CGFloat
    private static let GAP: CGFloat = 10

    private func spots(_ sizes: [CGSize], _ room: CGFloat) -> [CGPoint] {
        let pins = along.map { Double((room - pin) * $0 + pin / 2) }
        if let at = labelPlaces(pins: pins, widths: sizes.map { Double($0.width) }, room: Double(room), gap: Double(Self.GAP)) {
            return at.map { CGPoint(x: $0, y: 0) }
        }
        let line = sizes.map(\.height).max() ?? 0
        var x: CGFloat = 0, y: CGFloat = 0
        return sizes.map { s in
            if x > 0, x + s.width > room {
                x = 0
                y += line
            }
            defer { x += s.width + Self.GAP }
            return CGPoint(x: x, y: y)
        }
    }

    private func measured(_ names: Subviews, _ room: CGFloat) -> [CGSize] { names.map { $0.sizeThatFits(ProposedViewSize(width: room, height: nil)) } }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let room = proposal.replacingUnspecifiedDimensions(by: CGSize(width: 300, height: 0)).width
        let sizes = measured(subviews, room)
        let last = spots(sizes, room).last?.y ?? 0
        return CGSize(width: room, height: last + (sizes.map(\.height).max() ?? 0))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let sizes = measured(subviews, bounds.width)
        for ((name, spot), size) in zip(zip(subviews, spots(sizes, bounds.width)), sizes) {
            name.place(at: CGPoint(x: bounds.minX + spot.x, y: bounds.minY + spot.y), proposal: ProposedViewSize(size))
        }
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
