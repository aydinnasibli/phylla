import PhyllaCore
import SwiftUI

// A book's page: its cover standing on its shelf, on with reading it, how
// that's going, and what the file is with its language (detected, or set by
// hand).

private let FORMAT_NAMES: [String: String] = ["epub": "EPUB", "fb2": "FB2", "txt": "Plain text", "mobi": "MOBI", "azw3": "AZW3 (Kindle)"]

/// Languages a book can be set to by hand, the ones read most first. A book's language decides how
/// its words are hyphenated, the dictionary Look Up uses and the language translations start from.
private let BOOK_LANGUAGES: [(String, String)] = [
    ("tr", "Turkish"), ("en", "English"), ("az", "Azerbaijani"), ("ru", "Russian"), ("de", "German"), ("fr", "French"), ("es", "Spanish"),
    ("it", "Italian"), ("pt", "Portuguese"), ("uk", "Ukrainian"),
]

/// Other languages a book may name or be found to be in.
private let OTHER_NAMES: [String: String] = [
    "pl": "Polish", "nl": "Dutch", "sv": "Swedish", "cs": "Czech", "sk": "Slovak", "el": "Greek", "be": "Belarusian", "bg": "Bulgarian",
    "kk": "Kazakh", "uz": "Uzbek", "ar": "Arabic", "fa": "Persian", "he": "Hebrew", "zh": "Chinese", "ja": "Japanese", "ko": "Korean",
]

private func bookLanguageName(_ code: String) -> String {
    BOOK_LANGUAGES.first { $0.0 == code }?.1 ?? OTHER_NAMES[code] ?? code.uppercased()
}

private func date(_ ms: Double) -> String { ms > 0 ? formatLongDate(ms) : "—" }

/// A book cover out on its shelf, between the ones it stands with.
struct BookScene: View {
    let book: BookEntry
    var width: CGFloat = 150
    let c: AppColors

    var body: some View {
        let model = AppModel.shared
        let all = sortBooks(model.books, model.shelves.sort)
        let at = all.firstIndex { $0.id == book.id } ?? 0
        let before = all[..<at].suffix(4), after = all.dropFirst(at + 1).prefix(4)
        VStack(spacing: 0) {
            HStack(alignment: .bottom, spacing: 14) {
                side(Array(before), .bottomTrailing)
                CoverView(book: book, width: width)
                side(Array(after), .bottomLeading)
            }
            .frame(height: width * 1.5)
            Board(c: c)
        }
        .accessibilityHidden(true)
    }

    private func side(_ books: [BookEntry], _ edge: Alignment) -> some View {
        Color.clear.overlay(alignment: edge) {
            HStack(alignment: .bottom, spacing: 4) {
                ForEach(books) { b in
                    Spine(title: b.title, width: ShelfFacts.shared.width(b), height: spineHeight(b.id) * 1.15, color: ShelfFacts.shared.color(b))
                }
            }
            .fixedSize()
        }
        .clipped()
    }
}

struct BookDetailsView: View {
    let id: String
    @Environment(\.colorScheme) private var scheme
    private let model = AppModel.shared
    @State private var manifest: Manifest?
    @State private var about = false
    @Environment(\.accessibilityReduceMotion) private var still

    var body: some View {
        let c = AppColors.of(scheme)
        Group {
            if let book = model.book(id) {
                content(book, c)
            } else {
                Text("This book is no longer in the library.").font(.app(17)).foregroundStyle(c.secondary)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .background(c.bg)
        .navigationTitle("")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let book = model.book(id) {
                Menu {
                    Button {
                        Alerts.prompt("Title", initial: book.title, confirm: "Save") { model.library.renameBook(id, title: $0) }
                    } label: {
                        Label("Edit title", systemImage: "pencil")
                    }
                    Button {
                        Alerts.prompt("Author", initial: book.author, placeholder: "Author", confirm: "Save", allowEmpty: true) {
                            model.library.renameBook(id, author: $0)
                        }
                    } label: {
                        Label(book.author.isEmpty ? "Add author" : "Edit author", systemImage: "person")
                    }
                    if book.titleEdited == true {
                        Button { model.library.restoreBookTitle(id) } label: { Label("Use the book’s own title", systemImage: "arrow.uturn.backward") }
                    }
                    Divider()
                    BookMenu(book: book, details: false)
                } label: {
                    Image(systemName: "ellipsis")
                }
                .accessibilityLabel("More")
            }
        }
        .task(id: model.book(id)?.status == .ready) {
            let ready = model.book(id)?.status == .ready
            manifest = ready ? model.library.store.loadManifest(id) : nil
        }
    }

    private func content(_ book: BookEntry, _ c: AppColors) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                BookScene(book: book, c: c).padding(.top, 8).background(c.bg)
                sheet(book, c)
                    .readableColumn()
                    .padding(.horizontal, WALL).padding(.top, 22).padding(.bottom, 40)
                    .background(c.card)
            }
        }
        // Pulled past its end the page goes on white.
        .background { VStack(spacing: 0) { c.bg; c.card }.ignoresSafeArea() }
    }

    /// A row that opens something, and the line under it.
    @ViewBuilder
    private func opens(_ icon: String, _ label: String, _ value: String, _ route: Route, _ c: AppColors) -> some View {
        Button { Router.shared.pushOnce(route) } label: { RuleRow(icon: icon, label: label, value: value, more: true, c: c) }.buttonStyle(CardPress())
        Rule(c: c)
    }

    /// How far it's been read and what's left, or how long it is.
    @ViewBuilder
    private func progress(_ book: BookEntry, _ leftMin: Double?, _ c: AppColors) -> some View {
        let timeMs = model.bookTimeMs(id)
        let read = timeMs >= 30_000 ? formatMinutes(timeMs / 60_000) : nil
        let percent = book.percent ?? 0
        let finished = isFinished(book)
        Group {
            if percent > 0, !finished {
                // A book just begun is not at 0%.
                let shown = max(percent, 0.01)
                VStack(spacing: 8) {
                    ProgressLine(value: shown, color: c.text, track: c.border, height: 8).accessibilityHidden(true)
                    HStack(alignment: .firstTextBaseline, spacing: 12) {
                        Text("\(Int(jsRound(shown * 100)))% read" + (read.map { ", \($0) so far" } ?? "")).frame(maxWidth: .infinity, alignment: .leading)
                        if let leftMin { Text("\(formatMinutes(leftMin)) left") }
                    }
                }
                .padding(.top, 18)
            } else if let length = finished ? read.map({ "Read in \($0)" }) : leftMin.map({ "About \(formatMinutes($0)) to read" }) {
                Text(length).padding(.top, 10)
            }
        }
        .font(.app(15)).foregroundStyle(c.secondary)
    }

    @ViewBuilder
    private func sheet(_ book: BookEntry, _ c: AppColors) -> some View {
        let ann = model.annotations(id)
        let percent = book.percent ?? 0
        let finished = isFinished(book)
        let leftMin = manifest.flatMap { m in finished ? nil : Double(m.totalChars) * (1 - percent) / model.library.stats.readingSpeed(id).cpm }
        let notes = ann.highlights.filter(hasNote).count
        let friends = Friends.shared
        let together = friends.on ? friends.readingsOf(id).first : nil

        VStack(alignment: .leading, spacing: 0) {
            Text(book.title).font(.app(30, .bold)).foregroundStyle(c.text).accessibilityAddTraits(.isHeader)
            if !book.author.isEmpty { Text(book.author).font(.app(17)).foregroundStyle(c.secondary).padding(.top, 2) }
            progress(book, leftMin, c)
            WideButton(label: finished ? "Read again" : percent > 0 ? "Continue" : "Read", c: c) { Router.shared.openReader(id) }
                .padding(.top, 18).padding(.bottom, 10)
            // Only rows that open something.
            if let together {
                let ahead = friends.notesOf(together.id).filter(\.locked).count
                let news = friends.newIn(together.id).count
                opens(
                    "person.2", "Reading with \(withWhom(together))",
                    news > 0 ? plural(news, "new comment", "new comments") : ahead > 0 ? "\(plural(ahead, "note", "notes")) ahead" : "", .together(together.id), c)
            } else if friends.on {
                Button { readWithFriends(book) } label: { RuleRow(icon: "person.2", label: "Read with a friend", more: true, c: c) }.buttonStyle(CardPress())
                Rule(c: c)
            }
            if finished { opens("checkmark.circle", "Look back", book.finishedAt.map(date) ?? "Finished", .finished(id), c) }
            if !ann.highlights.isEmpty {
                opens("pencil", "Highlights", notes > 0 ? "\(ann.highlights.count), \(notes) with notes" : "\(ann.highlights.count)", .notes(id, .all), c)
            }
            if !ann.bookmarks.isEmpty { opens("bookmark", "Bookmarks", "\(ann.bookmarks.count)", .notes(id, .bookmarks), c) }
            Button { withAnimation(still ? nil : .easeOut(duration: 0.18)) { about.toggle() } } label: {
                HStack(spacing: 10) {
                    RuleRow(icon: "list.bullet", label: "About this file", value: FORMAT_NAMES[book.format?.rawValue ?? ""] ?? "", c: c)
                    Image(systemName: "chevron.down").font(.system(size: 15, weight: .semibold)).foregroundStyle(c.text).rotationEffect(.degrees(about ? 180 : 0))
                }
            }
            .buttonStyle(CardPress())
            .accessibilityHint(about ? "Hides the details" : "Shows the details")
            if about || book.status != .ready { file(book, c).padding(.leading, 40).padding(.bottom, 8) }
        }
    }

    @ViewBuilder
    private func file(_ book: BookEntry, _ c: AppColors) -> some View {
        let shelves = model.shelves.collections.filter { book.collections?.contains($0.id) == true }.map(\.name)
        // The language the app found (the book's own, or guessed from its text) and the one set by hand.
        let detected = manifest?.lang
        let language = book.lang.map(bookLanguageName) ?? detected.map { "\(bookLanguageName($0)) (automatic)" } ?? "Automatic"
        VStack(spacing: 0) {
            if book.status == .processing { InfoRow(label: "Status", value: "Still being prepared", c: c) }
            if book.status == .error { InfoRow(label: "Status", value: "Could not be opened", c: c) }
            InfoRow(label: "Size", value: formatBytes(Int(book.size)), c: c)
            InfoRow(label: "File name", value: book.fileName, c: c)
            InfoRow(label: "Added", value: date(book.addedAt), c: c)
            InfoRow(label: "Last opened", value: date(book.openedAt), c: c)
            if !shelves.isEmpty { InfoRow(label: "Shelves", value: shelves.joined(separator: ", "), c: c) }
            Menu {
                Picker(
                    "Book language",
                    selection: Binding(get: { book.lang ?? "" }, set: { model.library.setBookLanguage(id, $0.isEmpty ? nil : $0) })
                ) {
                    Text(detected.map { "Automatic (\(bookLanguageName($0)))" } ?? "Automatic").tag("")
                    ForEach(BOOK_LANGUAGES, id: \.0) { code, name in Text(name).tag(code) }
                }
            } label: {
                HStack(spacing: 8) {
                    Text("Language").font(.app(17)).foregroundStyle(c.secondary)
                    Spacer(minLength: 0)
                    Text(language).font(.app(17)).foregroundStyle(c.text).lineLimit(1)
                    Image(systemName: "chevron.up.chevron.down").font(.system(size: 13)).foregroundStyle(c.text)
                }
                .frame(minHeight: 44)
            }
            .accessibilityLabel("Book language, \(language)")
        }
    }
}

private struct InfoRow: View {
    let label: String
    let value: String
    let c: AppColors

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 16) {
            Text(label).font(.app(17)).foregroundStyle(c.secondary)
            Spacer(minLength: 0)
            Text(value).font(.app(17)).foregroundStyle(c.text).lineLimit(3).multilineTextAlignment(.trailing)
        }
        .frame(minHeight: 40)
        .accessibilityElement(children: .combine)
    }
}
