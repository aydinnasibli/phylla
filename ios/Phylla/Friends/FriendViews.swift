import PhyllaCore
import SwiftUI

// A friend's shelf, a book read together, and picking who to read with.

private struct Page<Content: View>: View {
    let title: String
    let c: AppColors
    @ViewBuilder let content: () -> Content

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) { content() }
                .padding(.horizontal, WALL).padding(.top, 12).padding(.bottom, 48)
                .readableColumn()
        }
        .background(c.bg)
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
    }
}

private struct Quiet: View {
    let text: String
    let c: AppColors

    var body: some View {
        Text(text).font(.app(17)).foregroundStyle(c.secondary).multilineTextAlignment(.center).padding(20).frame(maxWidth: .infinity, minHeight: 260)
    }
}

// MARK: - a friend

struct FriendView: View {
    let id: String
    @Environment(\.colorScheme) private var scheme
    @State private var shelf: FriendShelf?
    @State private var failed: String?

    var body: some View {
        let c = AppColors.of(scheme)
        let friend = Friends.shared.home?.friends.first { $0.id == id }
        let name = friend?.name ?? "Friend"
        Page(title: name, c: c) {
            if friend == nil {
                Quiet(text: "You’re no longer friends on Phylla.", c: c)
            } else if let failed {
                Quiet(text: failed, c: c)
            } else if let shelf {
                if !shelf.sharing {
                    Quiet(text: "\(name) doesn’t share a shelf. You can still read a book together: pick one in your library.", c: c)
                } else if shelf.books.isEmpty {
                    Quiet(text: "Nothing on \(name)’s shelf yet.", c: c)
                } else {
                    list("Reading", shelf.books.filter { !$0.finished }, name, c)
                    list("Finished", shelf.books.filter(\.finished), name, c)
                }
            } else {
                ProgressView().frame(maxWidth: .infinity, minHeight: 260)
            }
        }
        .toolbar {
            if friend != nil {
                ToolbarItem(placement: .topBarTrailing) {
                    Menu { PersonMenu(id: id, name: name) } label: { Image(systemName: "ellipsis") }.accessibilityLabel("More")
                }
            }
        }
        .task {
            do { shelf = try await Friends.shared.shelfOf(id) } catch { failed = (error as? FriendsError)?.message }
        }
    }

    @ViewBuilder private func list(_ heading: String, _ books: [SharedBook], _ name: String, _ c: AppColors) -> some View {
        if !books.isEmpty {
            SmallHeading(text: heading, c: c)
            ForEach(books) { b in row(b, name, c).padding(.bottom, 8) }
        }
    }

    private func row(_ b: SharedBook, _ name: String, _ c: AppColors) -> some View {
        let mine = findCopy(AppModel.shared.books, b.title, b.author, b.fp)
        let under = [b.finished ? nil : percentText(b.percent), mine == nil ? nil : "In your library", b.author.isEmpty ? nil : b.author].compactMap { $0 }
        return Menu {
            if let mine { Button { Router.shared.openReader(mine.id) } label: { Label("Open my copy", systemImage: "book") } }
            Button {
                Friends.shared.startReading(b.title, b.author, b.fp, [id]) { Router.shared.path.append(.together($0)) }
            } label: {
                Label("Read together with \(name)", systemImage: "person.2")
            }
        } label: {
            Card(c: c) {
                CardRow {
                    if let mine {
                        CoverView(book: mine, width: 40, radius: 3)
                    } else {
                        CoverBox(key: b.id, title: b.title, author: b.author, width: 40, radius: 3) { EmptyView() }
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text(b.title).font(.app(18, .semibold)).foregroundStyle(c.text).lineLimit(2)
                        Text(under.joined(separator: ", ")).font(.app(16)).foregroundStyle(c.secondary).lineLimit(1)
                    }
                    .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
    }
}

// MARK: - a book read together

struct TogetherView: View {
    let id: String
    @Environment(\.colorScheme) private var scheme
    private let friends = Friends.shared
    @State private var thread: HighlightThread?
    @State private var manifest: Manifest?

    var body: some View {
        let c = AppColors.of(scheme)
        let r = friends.reading(id)
        let copy = r.flatMap(friends.copyOf)?.id
        Page(title: "", c: c) {
            if let r { content(r, c) } else { Quiet(text: "This is no longer being read together.", c: c) }
        }
        .safeAreaInset(edge: .bottom) {
            if let r, r.joined, let mine = friends.copyOf(r) {
                WideButton(label: (mine.percent ?? 0) > 0 && !isFinished(mine) ? "Continue" : "Open book", c: c) { Router.shared.openReader(mine.id) }
                    .readableColumn().padding(.horizontal, WALL).padding(.vertical, 10)
                    .background(c.bg, ignoresSafeAreaEdges: .bottom)
            }
        }
        .toolbar {
            if let r, r.joined { ToolbarItem(placement: .topBarTrailing) { menu(r) } }
        }
        .onChange(of: r?.joined, initial: true) { _, joined in if joined == true { friends.lookAt(id) } }
        .task(id: copy) { manifest = copy.flatMap { AppModel.shared.library.store.loadManifest($0) } }
        .sheet(item: $thread) { t in
            ThreadSheet(thread: t, book: copy, c: c, onClose: { thread = nil }, onGo: copy.map { book in { open(t, book) } })
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
                .presentationBackground(c.card)
        }
    }

    private func open(_ t: HighlightThread, _ book: String) {
        thread = nil
        // A friend's place is only known to the reader, which finds it in this copy.
        let h = t.owner == friends.meId ? AppModel.shared.annotations(book).highlights.first { $0.id == t.ref } : nil
        Router.shared.openReader(book, b: h?.b, o: h?.s)
    }

    /// "Mia sees", "The others see".
    private func others(_ r: Reading) -> String { r.members.count == 2 ? "\(withWhom(r)) sees" : "The others see" }

    private func share(_ on: Bool) {
        if on || !friends.commentsIn(id).contains(where: { $0.owner == friends.meId }) { return friends.shareHighlights(id, on) }
        Alerts.alert(
            "Stop sharing your highlights?", "The comments on them are deleted. Your highlights and your own notes stay.",
            [AlertButton("Cancel", .cancel), AlertButton("Stop sharing", .destructive) { friends.shareHighlights(id, false) }])
    }

    private func leave() {
        if Router.shared.path.last == .together(id) { Router.shared.path.removeLast() }
    }

    @ViewBuilder private func content(_ r: Reading, _ c: AppColors) -> some View {
        let mine = friends.copyOf(r)
        HStack(spacing: 18) {
            ReadingCover(r: r, width: 76)
            VStack(alignment: .leading, spacing: 5) {
                Text(r.title).font(.app(26, .bold)).foregroundStyle(c.text).accessibilityAddTraits(.isHeader)
                Text(r.joined ? "You\(r.members.count > 1 ? (r.members.count > 2 ? ", " : " and ") : "")\(r.members.count > 1 ? withWhom(r) : "")" : r.author)
                    .font(.app(17)).foregroundStyle(c.secondary)
            }
        }
        .padding(.bottom, 24)
        if !r.joined {
            Text("\(friends.nameOf(r.by)) wants to read this with you. If you join, everyone here sees how far you are in this book, and your highlights in it, and you can all comment on them.")
                .font(.app(18)).lineSpacing(3).foregroundStyle(c.text)
            WideButton(label: "Join", c: c) { friends.answerReading(id, join: true) }.padding(.top, 20)
            TextButton(label: "No thanks", c: c) { friends.answerReading(id, join: false) { leave() } }.padding(.top, 4)
            SmallHeading(text: "Readers", c: c)
        } else if mine == nil {
            VStack(alignment: .leading, spacing: 4) {
                Text("You don’t have this book yet. Add it to your library, or ask \(withWhom(r)) to send you the file. Another edition works too.")
                    .font(.app(17)).lineSpacing(3).foregroundStyle(c.text)
                if !AppModel.shared.books.isEmpty {
                    Menu { copies(r) } label: {
                        Text("It’s in my library under another name").font(.app(17, .semibold)).underline().foregroundStyle(c.text).frame(minHeight: 44)
                    }
                }
            }
            .padding(18).background(c.card, in: RoundedRectangle(cornerRadius: 20)).padding(.bottom, 24)
        }
        if r.joined {
            let shares = friends.sharesHighlights(id)
            Card(c: c) {
                SwitchRow(
                    title: "Share my highlights",
                    text: shares
                        ? "\(others(r)) each one after reaching that page. You can \(r.members.count > 2 ? "all" : "both") comment."
                        : "Turn this on and \(r.members.count == 2 ? withWhom(r) : "the others") can see and comment on the highlights you make from then on.",
                    on: Binding(get: { friends.sharesHighlights(id) }, set: { share($0) }), c: c)
            }
            .padding(.bottom, 28)
        }
        let stops = stopsOf(r, own(r))
        ForEach(Array(stops.enumerated()), id: \.element.id) { i, s in
            StopRow(reading: r.id, s: s, c: c, first: i == 0, last: i == stops.count - 1) { thread = $0 }
        }
        if r.joined, stops.allSatisfy(\.isPerson) {
            Text("Highlights show up here, ready to be commented on.").font(.app(17)).lineSpacing(3).foregroundStyle(c.secondary).padding(.top, 2)
        }
    }

    /// One's own highlights the others see, with how far into the book they are.
    private func own(_ r: Reading) -> [(Highlight, Double)] {
        guard r.joined, let m = manifest, let copy = friends.copyOf(r) else { return [] }
        return AppModel.shared.annotations(copy.id).highlights.filter { isShared(friends.saved, r.id, $0) }.map { ($0, roughFraction(m, $0.b)) }
    }

    private func copies(_ r: Reading) -> some View {
        ForEach(AppModel.shared.books.sorted { $0.openedAt > $1.openedAt }) { b in Button(b.title) { friends.pickCopy(r.id, b.id) } }
    }

    private func menu(_ r: Reading) -> some View {
        let started = r.by == friends.meId
        return Menu {
            if started {
                Button {
                    Router.shared.pushOnce(.pickFriends(PickFor(title: r.title, author: r.author, fp: r.fp, reading: r.id)))
                } label: {
                    Label("Invite another friend", systemImage: "person.badge.plus")
                }
            }
            if !AppModel.shared.books.isEmpty {
                Menu { copies(r) } label: { Label("Use another copy of this book", systemImage: "book") }
            }
            Button(role: .destructive) {
                Alerts.alert(
                    started ? "Stop reading together?" : "Leave?",
                    started
                        ? "It ends for everyone, and all the notes and comments are deleted. Everyone’s book stays."
                        : "Your comments here, and the ones on your highlights, are deleted. Your book stays.",
                    [
                        AlertButton("Cancel", .cancel),
                        AlertButton(started ? "Stop" : "Leave", .destructive) { friends.answerReading(id, join: false) { leave() } },
                    ])
            } label: {
                Label(started ? "Stop reading together" : "Leave", systemImage: "rectangle.portrait.and.arrow.right")
            }
        } label: {
            Image(systemName: "ellipsis")
        }
        .accessibilityLabel("More")
    }
}

/// What's on the line down a book read together.
private enum Stop: Identifiable {
    case person(Member)
    case left(ReadingNote)
    /// One's own highlight, that the others see.
    case own(Highlight, Double)
    /// Notes and highlights still ahead, next to each other.
    case locked([ReadingNote])

    var id: String {
        switch self {
        case .person(let m): "p:\(m.id)"
        case .left(let n): "n:\(n.id)"
        case .own(let h, _): "h:\(h.id)"
        case .locked(let l): "l:\(l[0].id)"
        }
    }

    var isPerson: Bool { if case .person = self { true } else { false } }
}

private func stopsOf(_ r: Reading, _ own: [(Highlight, Double)]) -> [Stop] {
    let people = r.members.filter { $0.joined || !r.joined }.map { (m: Member) in (m.percent, 0, Stop.person(m)) }
    let notes = (r.joined ? Friends.shared.passagesOf(r.id) : []).map { n in (n.at, 1, n.locked ? Stop.locked([n]) : .left(n)) }
    let mine = own.map { h, at in (at, 1, Stop.own(h, at)) }
    var out: [Stop] = []
    let all = (people + notes + mine).enumerated().sorted { ($0.element.0, $0.element.1, $0.offset) < ($1.element.0, $1.element.1, $1.offset) }
    for (_, (_, _, s)) in all {
        if case .locked(let more) = s, case .locked(let l)? = out.last { out[out.count - 1] = .locked(l + more) } else { out.append(s) }
    }
    return out + r.members.filter { !$0.joined && r.joined }.map(Stop.person)
}

/// A stop on the line down the page: everyone where they are, and what was highlighted where it is.
private struct StopRow: View {
    let reading: String
    let s: Stop
    let c: AppColors
    let first: Bool
    let last: Bool
    let onThread: (HighlightThread) -> Void
    private let friends = Friends.shared

    var body: some View {
        Group {
            switch s {
            case .person(let m): person(m)
            case .left(let n):
                if n.kind == .highlight, let ref = n.ref {
                    card(HighlightThread(reading: reading, owner: n.by, ref: ref), n.quote ?? "", n.color, n.at)
                } else {
                    sticky(n).padding(.leading, 56)
                }
            case .own(let h, let at): card(HighlightThread(reading: reading, owner: friends.meId ?? "", ref: h.id), h.text, h.color, at)
            case .locked(let l): locked(l).padding(.leading, 56)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.bottom, 18)
        .background(alignment: .topLeading) {
            c.board.frame(width: 12).frame(maxHeight: last ? 20 : .infinity).padding(.top, first ? 20 : 0).padding(.leading, 14)
        }
    }

    private func card(_ t: HighlightThread, _ quote: String, _ color: HighlightColor, _ at: Double) -> some View {
        SharedHighlightCard(thread: t, by: t.owner, quote: quote, color: color, at: percentText(at), c: c) { onThread(t) }.frame(maxWidth: 420).padding(.leading, 56)
    }

    @ViewBuilder private func person(_ m: Member) -> some View {
        let me = m.id == friends.meId
        let row = HStack(spacing: 18) {
            Initial(id: m.id, name: m.name).overlay(Circle().inset(by: -2).stroke(c.bg, lineWidth: 4))
            Text(me ? "You" : m.name).font(.app(20, .bold)).foregroundStyle(c.text).lineLimit(1)
            Spacer(minLength: 8)
            Text(!m.joined ? "Invited" : m.percent >= 1 ? "Finished" : percentText(m.percent)).font(.app(17)).foregroundStyle(c.secondary)
        }
        .frame(minHeight: 44)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        if me { row } else { Menu { PersonMenu(id: m.id, name: m.name) } label: { row }.buttonStyle(.plain) }
    }

    private func sticky(_ n: ReadingNote) -> some View {
        HStack(alignment: .top, spacing: 0) {
            VStack(alignment: .leading, spacing: 6) {
                if n.kind == .reaction {
                    Text(n.body ?? "").font(.system(size: 26))
                } else {
                    Text(n.body ?? "").font(.app(19, .semibold))
                }
                if let quote = n.quote, !quote.isEmpty { Text("“\(quote)”").font(.quote(15)).lineLimit(3) }
                Text("\(friends.nameOf(n.by)), \(friends.isWaiting(n.id) ? "not sent yet" : percentText(n.at))").font(.app(15))
            }
            .foregroundStyle(STICKY_INK)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.leading, 16).padding(.vertical, 14)
            .accessibilityElement(children: .combine)
            NoteMenu(reading: reading, n: n) {
                Image(systemName: "ellipsis").font(.system(size: 16, weight: .semibold)).foregroundStyle(STICKY_INK).frame(width: 44, height: 44).contentShape(Rectangle())
            }
        }
        .background(STICKY)
        .rotationEffect(.degrees(stableHash(n.id) % 2 == 0 ? -1.2 : 1))
        .frame(maxWidth: 420)
    }

    private func locked(_ l: [ReadingNote]) -> some View {
        let what = l.count > 1 ? "\(l.count) \(passageWord(l)), the next opens" : l[0].kind == .highlight ? "A highlight opens" : "A note opens"
        return Label("\(what) at \(percentText(l[0].at))", systemImage: "lock")
            .font(.app(17)).foregroundStyle(c.secondary)
            .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading).padding(.horizontal, 16)
            .overlay(Rectangle().strokeBorder(c.secondary, style: StrokeStyle(lineWidth: 2, dash: [6, 5])))
            .frame(maxWidth: 420)
    }
}

// MARK: - who to read with

/// A book to read with friends; `reading`: invite them to one already started.
struct PickFor: Hashable {
    var title: String
    var author: String
    var fp: String?
    var reading: String?
}

struct PickFriendsView: View {
    let pick: PickFor
    @Environment(\.colorScheme) private var scheme
    @State private var picked: [String] = []
    private let friends = Friends.shared

    var body: some View {
        let c = AppColors.of(scheme)
        let already = Set(pick.reading.flatMap(friends.reading)?.members.map(\.id) ?? [])
        let list = (friends.home?.friends ?? []).filter { !already.contains($0.id) }
        Page(title: "Read with", c: c) {
            Text(pick.title).font(.app(26, .bold)).foregroundStyle(c.text).padding(.bottom, 14)
            if list.isEmpty {
                Text(already.isEmpty ? "Invite a friend first." : "All your friends are already here.").font(.app(15)).foregroundStyle(c.secondary)
                    .padding(.bottom, 14)
            }
            Card(c: c) {
                ForEach(list) { f in
                    let on = picked.contains(f.id)
                    Button { if on { picked.removeAll { $0 == f.id } } else { picked.append(f.id) } } label: {
                        CardRow {
                            Initial(id: f.id, name: f.name)
                            Text(f.name).font(.app(18, .semibold)).foregroundStyle(c.text).frame(maxWidth: .infinity, alignment: .leading)
                            if on { Image(systemName: "checkmark").fontWeight(.bold).foregroundStyle(c.text) }
                        }
                    }
                    .buttonStyle(RowPress(c: c))
                    .accessibilityAddTraits(on ? .isSelected : [])
                }
                ActionLine(icon: "person.badge.plus", text: "Invite a friend to Phylla", c: c) { friends.sendInvite() }
            }
            if !picked.isEmpty {
                WideButton(label: pick.reading == nil ? "Start reading together" : "Invite", c: c, action: go).padding(.top, 16)
                Text("Everyone sees how far the others are in this book, and their highlights in it. Those and notes open when you reach them.").font(.app(15)).foregroundStyle(c.secondary)
                    .multilineTextAlignment(.center).frame(maxWidth: .infinity).padding(.top, 10)
            }
        }
        .onAppear { friends.refresh() }
    }

    private func go() {
        let router = Router.shared
        let here = router.path.last == .pickFriends(pick)
        if let reading = pick.reading {
            friends.inviteToReading(reading, picked) { if here, router.path.last == .pickFriends(pick) { router.path.removeLast() } }
        } else {
            friends.startReading(pick.title, pick.author, pick.fp, picked) { id in
                if here, router.path.last == .pickFriends(pick) { router.path[router.path.count - 1] = .together(id) }
            }
        }
    }
}

/// From a book: pick who to read it with, or sign in first.
func readWithFriends(_ b: BookEntry) {
    let friends = Friends.shared
    if friends.home?.me == nil {
        Router.shared.showFriends()
    } else if let r = friends.readingsOf(b.id).first {
        Router.shared.pushOnce(.together(r.id))
    } else {
        Router.shared.pushOnce(.pickFriends(PickFor(title: b.title, author: b.author, fp: b.fp)))
    }
}
