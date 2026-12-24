import PhyllaCore
import Foundation
import UniformTypeIdentifiers

// What the library's books, chips and buttons do: open a book, remove one,
// collections, what adding books ran into, and backing up and restoring.

enum LibraryActions {
    private static var model: AppModel { AppModel.shared }

    /// A highlight with a note worth keeping.
    static func hasNote(_ h: Highlight) -> Bool { h.note.map { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty } ?? false }

    /// What else goes when a book is removed, e.g. "its 3 highlights and 1 bookmark".
    static func annotationsSummary(_ bookId: String) -> String? {
        let a = model.annotations(bookId)
        let notes = a.highlights.filter(hasNote).count
        var parts: [String] = []
        if !a.highlights.isEmpty {
            parts.append(plural(a.highlights.count, "highlight", "highlights") + (notes > 0 ? " (\(plural(notes, "with a note", "with notes")))" : ""))
        }
        if !a.bookmarks.isEmpty { parts.append(plural(a.bookmarks.count, "bookmark", "bookmarks")) }
        return parts.isEmpty ? nil : "its \(parts.joined(separator: " and "))"
    }

    static func confirmRemove(_ book: BookEntry) {
        let also = annotationsSummary(book.id)
        Alerts.alert(
            "Remove book?", "“\(book.title)” will be deleted from this phone\(also.map { ", with \($0)" } ?? ""). This can’t be undone.",
            [
                AlertButton("Cancel", .cancel),
                AlertButton("Remove", .destructive) {
                    Router.shared.dropBook(book.id)
                    model.library.deleteBook(book.id)
                },
            ])
    }

    /// Open a book in the reader; one that failed to prepare says why, with what can be done.
    static func open(_ b: BookEntry) {
        if b.status == .error {
            Alerts.alert(
                "Couldn’t open this book", b.error ?? "Unknown error",
                [
                    AlertButton("OK", .cancel),
                    AlertButton("Remove", .destructive) { confirmRemove(b) },
                    AlertButton("Try again") { model.library.reprocessBook(b.id) },
                ])
            return
        }
        Router.shared.openReader(b.id)
    }

    static func newCollection(then: ((String) -> Void)? = nil) {
        Alerts.prompt("New shelf", placeholder: "Name", confirm: "Create") { name in
            let id = model.collections.createCollection(name).id
            then?(id)
        }
    }

    static func renameCollection(_ c: Collection) {
        Alerts.prompt("Rename shelf", initial: c.name, confirm: "Save") { model.collections.renameCollection(c.id, $0) }
    }

    static func confirmDeleteCollection(_ c: Collection, onDelete: @escaping () -> Void) {
        Alerts.alert(
            "Delete shelf?", "“\(c.name)” will be deleted. The books in it stay in your library.",
            [
                AlertButton("Cancel", .cancel),
                AlertButton("Delete", .destructive) {
                    onDelete()
                    model.collections.deleteCollection(c.id)
                },
            ])
    }

    static func setFinished(_ b: BookEntry, _ on: Bool) { model.library.setFinished(b.id, on) }

    // MARK: adding books

    static func importBooks(_ urls: [URL]) async {
        let res = await model.library.importBooks(urls.map { PickedFile(url: $0) })
        showImportProblems(res)
    }

    /// What couldn't be added, and why.
    static func showImportProblems(_ res: ImportResult) {
        if !res.failed.isEmpty {
            Alerts.alert("Couldn’t add some books", "There isn’t enough free space on this phone:\n\n\(res.failed.joined(separator: "\n"))")
        }
        // Anything else that went wrong is in the crash log.
        if !res.other.isEmpty {
            Alerts.alert(
                "Couldn’t add some books", "Something went wrong; the crash log has the details (in the You tab):\n\n\(res.other.joined(separator: "\n"))")
        }
        // Picked from a cloud service that wouldn't let this app read them.
        if !res.unreadable.isEmpty {
            Alerts.alert(
                "Couldn’t read some files",
                "The app or service they’re in didn’t let this app read them. Save them to the phone (Files) and add them from there:\n\n\(res.unreadable.joined(separator: "\n"))"
            )
        }
        if !res.skipped.isEmpty {
            Alerts.alert("Some files were skipped", "Supported formats: EPUB, FB2, MOBI, AZW3 and TXT:\n\n\(res.skipped.joined(separator: "\n"))")
        }
        if !res.duplicates.isEmpty {
            let list = res.duplicates.map { $0.fileName == $0.title || $0.title.isEmpty ? $0.fileName : "\($0.fileName) — “\($0.title)”" }
            Alerts.alert("Already in your library", "Not added again:\n\n\(list.joined(separator: "\n"))")
        }
    }

    // MARK: backup and restore

    private static let LIST_MAX = 12

    private static func listOf(_ titles: [String]) -> String {
        titles.prefix(LIST_MAX).joined(separator: "\n") + (titles.count > LIST_MAX ? "\n…and \(titles.count - LIST_MAX) more" : "")
    }

    /// Make a backup and hand it to the share sheet (as a file: sent as text it couldn't be picked to be restored).
    static func backUp() async {
        let made = await model.library.createBackup(settings: model.settings, shelves: model.shelves, build: model.build)
        do {
            let data = try made.backup.json()
            try Alerts.shareFile("phylla-backup-\(dayKey()).json", String(decoding: data, as: UTF8.self))
        } catch {
            Alerts.alert("Couldn’t make the backup", "Try again in a moment. If the phone is nearly full, free some space first.")
            return
        }
        let skipped = made.skipped
        if skipped.isEmpty { return }
        let one = skipped.count == 1
        Alerts.alert(
            plural(skipped.count, "book isn’t", "books aren’t") + " in the backup",
            "\(one ? "Its file is" : "Their files are") missing from this phone, so another phone couldn’t tell which book \(one ? "it is" : "they are"). "
                + "Add \(one ? "its file" : "their files") again, then back up again to include \(one ? "its" : "their") highlights and notes:\n\n\(listOf(skipped))"
        )
    }

    /// A file picked to restore from.
    static func restore(from url: URL) async {
        let read = await Task.detached(priority: .userInitiated) { () -> Result<Backup?, Error> in
            Result { try readBackupFile(url) }
        }.value
        let backup: Backup?
        switch read {
        case .success(let b): backup = b
        case .failure(let e) where e is BackupTooBig:
            Alerts.alert("Not a backup", "That file is far too big to be a backup made by this app.")
            return
        case .failure:
            Alerts.alert("Couldn’t read that file", "Try saving it to the phone first, then pick it again.")
            return
        }
        guard let backup else {
            Alerts.alert("Not a backup", "That file isn’t a backup made by this app.")
            return
        }
        let made = backup.createdAt > 0 ? " made \(formatLongDate(backup.createdAt))" : ""
        Alerts.alert(
            "Restore this backup?",
            "A backup\(made), with \(plural(backup.books.count, "book", "books")). Highlights, notes and bookmarks are added to what’s here; reading places, shelves and settings come back as they were.",
            [
                AlertButton("Cancel", .cancel),
                AlertButton("Restore") {
                    showResult(model.library.restoreBackup(backup, settings: model.settingsStore, collections: model.collections))
                },
            ])
    }

    private static func showResult(_ r: RestoreResult) {
        if !r.failed.isEmpty {
            Alerts.alert(
                "Not everything was restored",
                "There isn’t enough free space on this phone to keep the highlights and places of:\n\n\(listOf(r.failed))\n\nFree some up, then restore the backup again: nothing is added twice."
            )
            return
        }
        let done =
            r.applied > 0
            ? "\(plural(r.applied, "book", "books")) on this phone got \(r.applied == 1 ? "its" : "their") highlights, notes and places back." : ""
        if r.waiting.isEmpty {
            Alerts.alert("Backup restored", done.isEmpty ? "Settings and shelves are back." : done)
            return
        }
        let one = r.waiting.count == 1
        Alerts.alert(
            "Backup restored",
            "\(done.isEmpty ? "" : "\(done)\n\n")\(plural(r.waiting.count, "book isn’t", "books aren’t")) on this phone yet. "
                + "Add \(one ? "its file" : "their files") and \(one ? "its" : "their") highlights and places come back:\n\n\(listOf(r.waiting))")
    }
}
