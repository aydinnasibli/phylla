import Foundation
import Testing
@testable import PhyllaCore

// The library end to end on a real folder: books added, converted in the
// background, opened, marked, converted again, backed up and restored.

private let chapters: [(String, String)] = [
    ("one.xhtml", xhtml("<h1>One</h1>" + filler(30).map { "<p>\($0)</p>" }.joined() + "<p>Call me Ishmael, the sailor said at last.</p>")),
    ("two.xhtml", xhtml("<h1>Two</h1>" + filler(30).map { "<p>Second \($0)</p>" }.joined())),
]

@MainActor private func settle(_ lib: Library) async {
    await lib.runQueue()
    await lib.whenQueueIdle()
}

@MainActor private func added(_ storage: Storage, _ name: String = "Moby.epub", _ chs: [(String, String)] = chapters) async throws -> (Library, BookEntry) {
    let lib = Library(storage: storage)
    lib.load(runQueue: false)
    let file = try epubFile(storage, name, chs)
    let r = await lib.importBooks([PickedFile(url: file)])
    #expect(r.added == 1)
    await settle(lib)
    return (lib, try #require(lib.books.first))
}

/// Where a phrase is in a book's conversion.
@MainActor private func find(_ lib: Library, _ id: String, _ phrase: String) throws -> (b: Int, o: Int) {
    let m = try #require(lib.store.loadManifest(id))
    for i in m.chunks.indices {
        let blocks = try ChunkJSON.decode(try Data(contentsOf: lib.storage.chunkFile(id, i)))
        for (k, blk) in blocks.enumerated() {
            let o = blk.text.jsIndexOf(phrase)
            if o >= 0 { return (m.chunks[i][0] + k, o) }
        }
    }
    throw CancelledError()
}

@MainActor @Suite(.serialized) struct LibraryFlow {
    @Test func aBookIsAddedConvertedAndOpened() async throws {
        let storage = tempStorage()
        let (lib, book) = try await added(storage)
        #expect(book.status == .ready && book.engine == ENGINE_VERSION && book.title == "T" && book.fp != nil)
        #expect(book.sourceName == "source.epub" && book.fileName == "Moby.epub")
        let data = BookData(id: book.id, storage: storage, sourceURL: lib.store.sourceFile(book))
        data.setManifest(try #require(lib.store.loadManifest(book.id)))
        #expect(data.complete && data.toc.map(\.t) == ["One", "Two"])
        let first = try data.loadChunk(0)
        #expect(first.first?.text == "One")
        let half = try data.positionAt(0.5)
        #expect(abs(data.fraction(half) - 0.5) < 0.02)
        #expect(data.chapterAt(try find(lib, book.id, "Second Filler").b)?.t == "Two")

        // The same file again is the same book.
        let again = await lib.importBooks([PickedFile(url: try epubFile(storage, "Copy.epub", chapters))])
        #expect(again.added == 0 && again.duplicates == [.init(fileName: "Copy.epub", title: "T")])
        // Not a book at all.
        let junk = storage.root.appendingPathComponent("notes.pdf")
        try Data(Array("%PDF-1.4\n".utf8) + [UInt8](repeating: 0, count: 200) + Array(0...255)).write(to: junk)
        #expect(await lib.importBooks([PickedFile(url: junk)]).skipped == ["notes.pdf"])
        #expect(lib.books.count == 1)

        // Saved: a fresh start reads the same shelf.
        lib.flush()
        let reopened = Library(storage: storage)
        reopened.load(runQueue: false)
        #expect(reopened.books == lib.books)

        reopened.deleteBook(book.id)
        #expect(reopened.books.isEmpty && !FileManager.default.fileExists(atPath: storage.bookDir(book.id).path))
    }

    @Test func aSharedFileIsRecognisedFromItsBytesWhateverItsName() async throws {
        let storage = tempStorage()
        let lib = Library(storage: storage)
        lib.load(runQueue: false)
        let file = storage.root.appendingPathComponent("48213")
        try Data(makeEpub(EpubParts(chapters: chapters))).write(to: file)
        guard case .book(let b, duplicate: false) = await lib.importSharedFile(file) else {
            Issue.record("not added")
            return
        }
        #expect(b.sourceName == "source.epub")
        await settle(lib)
        #expect(lib.book(b.id)?.status == .ready)
        #expect(await lib.importSharedFile(storage.root.appendingPathComponent("missing")) == .failed(.unreadable))
    }

    @Test func tryAgainKeepsTheMarksOnTheSameWords() async throws {
        let storage = tempStorage()
        let (lib, book) = try await added(storage)
        let at = try find(lib, book.id, "Ishmael")
        lib.annotations.addHighlight(book.id, b: at.b, s: at.o, e: at.o + 7, color: .green, text: "Ishmael", note: "the narrator")
        lib.update(book.id) { $0.position = Position(b: at.b, o: 0) }
        lib.reprocessBook(book.id)
        await settle(lib)
        let after = try #require(lib.book(book.id))
        #expect(after.status == .ready && after.marksWaiting == nil)
        let h = try #require(lib.annotations.annotations(book.id).highlights.first)
        #expect(h.text == "Ishmael" && h.note == "the narrator")
        let now = try find(lib, book.id, "Ishmael")
        #expect(h.b == now.b && h.s == now.o)
        #expect(after.position?.b == now.b)
        // A copy of the annotations as they were is kept.
        #expect(FileManager.default.fileExists(atPath: storage.bookDir(book.id).appendingPathComponent("annotations.v\(ENGINE_VERSION).json").path))
    }

    @Test func aBookFromAnOlderConverterIsConvertedAgainAndItsMarksMoveAlong() async throws {
        let storage = tempStorage()
        let (lib, book) = try await added(storage)
        let at = try find(lib, book.id, "Ishmael")
        lib.annotations.addHighlight(book.id, b: at.b, s: at.o, e: at.o + 7, color: .blue, text: "Ishmael")
        // Pretend the conversion is an older converter's, with a block more at the start (so the old numbers are off by one).
        var m = try #require(lib.store.loadManifest(book.id))
        m.v = ENGINE_VERSION - 1
        try writeJson(storage.manifestFile(book.id), encoding: m)
        lib.update(book.id) { $0.engine = ENGINE_VERSION - 1 }
        // Open: the new conversion waits in next/ until the book is closed.
        lib.setBookOpen(book.id, true)
        await settle(lib)
        #expect(lib.book(book.id)?.engine == ENGINE_VERSION - 1)
        #expect(FileManager.default.fileExists(atPath: storage.nextDir(book.id).appendingPathComponent("manifest.json").path))
        lib.setBookOpen(book.id, false)
        await settle(lib)
        let after = try #require(lib.book(book.id))
        #expect(after.engine == ENGINE_VERSION)
        #expect(!FileManager.default.fileExists(atPath: storage.nextDir(book.id).path))
        let h = try #require(lib.annotations.annotations(book.id).highlights.first)
        #expect(h.b == at.b && h.s == at.o && h.text == "Ishmael")
    }

    @Test func aSwapCutShortIsFinishedAtTheNextStart() async throws {
        let storage = tempStorage()
        let (lib, book) = try await added(storage)
        var m = try #require(lib.store.loadManifest(book.id))
        m.v = ENGINE_VERSION - 1
        try writeJson(storage.manifestFile(book.id), encoding: m)
        lib.update(book.id) { $0.engine = ENGINE_VERSION - 1 }
        lib.setBookOpen(book.id, true)
        await settle(lib)
        // The plan was written, then the app was killed before anything moved.
        let fresh = try #require(lib.finishedNext(book.id))
        let plan = SwapPlan(
            from: ENGINE_VERSION - 1, to: fresh.v, annotations: .empty, patch: .init(format: fresh.format), basis: marksKey(.empty), place: nil,
            result: marksKey(.empty))
        try writeJson(storage.nextDir(book.id).appendingPathComponent("commit.json"), encoding: plan)
        lib.flush()
        let restarted = Library(storage: storage)
        restarted.load(runQueue: false)
        #expect(restarted.book(book.id)?.engine == ENGINE_VERSION)
        #expect(!FileManager.default.fileExists(atPath: storage.nextDir(book.id).path))
        #expect(restarted.store.loadManifest(book.id)?.v == ENGINE_VERSION)
    }

    @Test func aBackupRestoresOntoAnotherDeviceWhenTheSameFileIsAdded() async throws {
        let phone = tempStorage()
        let (lib, book) = try await added(phone)
        let at = try find(lib, book.id, "Ishmael")
        lib.annotations.addHighlight(book.id, b: at.b, s: at.o, e: at.o + 7, color: .pink, text: "Ishmael", note: "n")
        lib.annotations.addBookmark(book.id, b: at.b, o: 0, snippet: "Call me")
        lib.update(book.id) {
            $0.position = Position(b: at.b, o: 4)
            $0.percent = 0.4
            $0.openedAt = 5000
            $0.finished = true
        }
        lib.renameBook(book.id, title: "Moby-Dick", author: "Melville")
        let settings = SettingsStore(storage: phone)
        settings.set { $0.fontSize = 24 }
        let shelves = CollectionsStore(storage: phone, library: lib.store)
        let sea = shelves.createCollection("Sea")
        shelves.toggleInCollection(book.id, sea.id)
        lib.stats.recordReading(book.id, 60_000, 60_000, 1000)
        let report = await lib.createBackup(settings: settings.settings, shelves: shelves.shelves, build: 9, now: 1234)
        #expect(report.skipped.isEmpty)
        let text = String(decoding: try report.backup.json(), as: UTF8.self)

        // The file as another app reads it: the same keys as the TypeScript's.
        let raw = try #require(JSONValue.parse(text)?.objectValue)
        #expect(Set(raw.keys) == ["kind", "version", "createdAt", "build", "settings", "sort", "view", "collections", "days", "books"])
        #expect(raw["kind"]?.stringValue == "phylla-backup" && raw["version"]?.numberValue == 1 && raw["settings"]?.objectValue?["fontSize"]?.numberValue == 24)
        let saved = try #require(raw["books"]?.arrayValue?.first?.objectValue)
        #expect(saved["collections"]?.arrayValue == [.string("Sea")] && saved["engine"]?.numberValue == Double(ENGINE_VERSION))
        #expect(saved["anchors"]?.objectValue?["place"] != nil)
        // A highlight's anchor leaves out its text: it is the highlight's own.
        let hid = try #require(lib.annotations.annotations(book.id).highlights.first?.id)
        #expect(saved["anchors"]?.objectValue?["h\(hid)"]?.objectValue?["text"] == nil)

        // Another device: the backup first, the book later.
        let other = tempStorage()
        let lib2 = Library(storage: other)
        lib2.load(runQueue: false)
        let settings2 = SettingsStore(storage: other)
        let shelves2 = CollectionsStore(storage: other, library: lib2.store)
        let backup = try #require(parseBackup(text))
        let result = lib2.restoreBackup(backup, settings: settings2, collections: shelves2)
        #expect(result == RestoreResult(applied: 0, waiting: ["Moby-Dick"], failed: []))
        #expect(settings2.settings.fontSize == 24 && shelves2.shelves.collections.map(\.name) == ["Sea"])
        #expect(lib2.restores.list.count == 1)

        let r = await lib2.importBooks([PickedFile(url: try epubFile(other, "moby-dick.epub", chapters))])
        #expect(r.added == 1)
        await settle(lib2)
        let b2 = try #require(lib2.books.first)
        #expect(b2.title == "Moby-Dick" && b2.author == "Melville" && b2.titleEdited == true && b2.finished == true)
        #expect(b2.position == Position(b: at.b, o: 4) && b2.percent == 0.4 && b2.collections == [shelves2.shelves.collections[0].id])
        let a2 = lib2.annotations.annotations(b2.id)
        #expect(a2.highlights.map(\.text) == ["Ishmael"] && a2.highlights[0].note == "n" && a2.highlights[0].b == at.b)
        #expect(a2.bookmarks.count == 1)
        #expect(lib2.stats.bookTimeMs(b2.id) == 60_000)
        #expect(lib2.restores.list.isEmpty)
    }

    @Test func aBackupFromAnotherConverterHasItsMarksFoundByTheirText() async throws {
        let storage = tempStorage()
        let (lib, book) = try await added(storage)
        let at = try find(lib, book.id, "Ishmael")
        // Made on a conversion whose block numbers were two higher.
        var saved = SavedBook(
            fp: try #require(book.fp), title: "T", author: "",
            annotations: Annotations(highlights: [Highlight(id: "h1", b: at.b + 2, s: at.o, e: at.o + 7, color: .yellow, text: "Ishmael", createdAt: 1)]))
        saved.engine = ENGINE_VERSION - 1
        saved.anchors = ["hh1": SavedAnchor(b: at.b + 2, o: at.o, before: "Call me ", after: ", the sailor")]
        let backup = Backup(createdAt: 1, build: 1, settings: .object([:]), books: [saved])
        let shelves = CollectionsStore(storage: storage, library: lib.store)
        let result = lib.restoreBackup(backup, settings: SettingsStore(storage: storage), collections: shelves)
        #expect(result.applied == 1)
        await settle(lib)
        let h = try #require(lib.annotations.annotations(book.id).highlights.first)
        #expect(h.id == "h1" && h.b == at.b && h.s == at.o)
        #expect(lib.book(book.id)?.marksWaiting == nil)
    }

    @Test func readsABackupTheTypeScriptAppMade() throws {
        let text = #"""
            {"kind":"phylla-backup","version":1,"createdAt":1760000000000,"build":120,
             "settings":{"fontSize":21,"theme":"sepia","bogus":true},"sort":"title","view":"list","collections":["Sea"," "],
             "days":{"2026-10-01":600000,"yesterday":5},
             "books":[{"fp":"123:abc:def","title":"Moby-Dick","author":"Herman Melville","engine":3,"position":{"b":12,"o":4},"percent":1.5,
               "openedAt":1760000000000,"collections":["Sea",7],"lang":"en-GB",
               "annotations":{"highlights":[{"id":"a","b":3,"s":0,"e":4,"color":"yellow","text":"Call","note":"x","createdAt":1},
                                            {"id":"bad","b":3,"s":4,"e":2,"color":"yellow","text":"?"},
                                            {"id":"c","b":3,"s":0,"e":4,"color":"rainbow","text":"Call"}],
                              "bookmarks":[{"id":"m","b":1,"o":0,"snippet":"s","createdAt":2}]},
               "anchors":{"ha":{"b":3,"o":0,"before":"x"},"place":{"at":0.4,"text":"call"},"hzzz":{"at":0.1}},
               "stats":{"ms":5000,"sMs":100,"sChars":50}},
              {"title":"no fingerprint"}]}
            """#
        let b = try #require(parseBackup(text))
        #expect(b.build == 120 && b.sort == .title && b.view == .list && b.collections == ["Sea"] && b.days == ["2026-10-01": 600000])
        let book = try #require(b.books.first)
        #expect(b.books.count == 1)
        #expect(book.percent == 1 && book.position == Position(b: 12, o: 4) && book.collections == ["Sea"] && book.lang == "en")
        #expect(book.annotations.highlights.map(\.id) == ["a"] && book.annotations.bookmarks.map(\.id) == ["m"])
        #expect(Set(book.anchors?.keys ?? [:].keys) == ["ha", "place"])
        #expect(book.stats == BookStats(ms: 5000, sMs: 100, sChars: 50))
        let s = sanitizeSettings(b.settings)
        #expect(s.fontSize == 21 && s.theme == .sepia)
        #expect(parseBackup(#"{"kind":"phylla-backup","version":2}"#) == nil && parseBackup("not json") == nil)
        #expect(parseBackup(#"{"kind":"older-backup","version":1,"createdAt":1,"books":[]}"#) != nil)
    }

    @Test func foldersTheShelfDoesntListAreRecoveredOrTidiedAway() async throws {
        let storage = tempStorage()
        let (lib, book) = try await added(storage)
        lib.flush()
        try FileManager.default.removeItem(at: storage.file("library.json"))
        try? FileManager.default.removeItem(at: storage.file("library.json.bak"))
        let empty = storage.bookDir("leftover")
        try FileManager.default.createDirectory(at: empty, withIntermediateDirectories: true)
        let again = Library(storage: storage)
        again.load(runQueue: false)
        #expect(again.books.map(\.id) == [book.id])
        #expect(again.books.first?.status == .ready && again.books.first?.title == "T")
        #expect(!FileManager.default.fileExists(atPath: empty.path))
    }
}
