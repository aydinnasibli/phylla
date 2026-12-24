import Foundation
import Testing
@testable import PhyllaCore

private func book(_ title: String, _ author: String = "", _ i: Double = 0) -> BookEntry {
    BookEntry(id: title, title: title, author: author, fileName: "", sourceName: "", size: 0, addedAt: i, openedAt: i, status: .ready, progress: 1)
}

// Sorting the library: by title or author as the device's language sorts
// them, ignoring case; books without an author last.
@Suite struct Collections {
    @Test func sortsByTitleAndByAuthorIgnoringCaseWithAuthorlessBooksLast() {
        let books = [book("zebra", "Adams"), book("Apple", ""), book("banana", "adams"), book("Cherry", "Brown")]
        let en = Locale(identifier: "en")
        #expect(sortBooks(books, .title, locale: en).map(\.title) == ["Apple", "banana", "Cherry", "zebra"])
        #expect(sortBooks(books, .author, locale: en).map(\.title) == ["banana", "zebra", "Cherry", "Apple"])
    }

    @Test func otherSortsAreNewestFirstAndKeepTheirOrderOnTies() {
        let books = [book("a", "", 1), book("b", "", 3), book("c", "", 3)]
        #expect(sortBooks(books, .recent).map(\.title) == ["b", "c", "a"])
        var p = books
        p[0].percent = 0.5
        #expect(sortBooks(p, .progress).map(\.title) == ["a", "b", "c"])
    }

    @MainActor @Test func collectionsAndViewPreferencesAreSavedAndChecked() throws {
        let storage = tempStorage()
        let library = Library(storage: storage)
        library.load(runQueue: false)
        let c = CollectionsStore(storage: storage, library: library.store)
        let shelf = c.createCollection("To read")
        c.setSort(.author)
        c.setView(.list)
        #expect(c.collectionNamed("To read") == shelf)
        let again = CollectionsStore(storage: storage, library: library.store)
        #expect(again.shelves.collections == [shelf] && again.shelves.sort == .author && again.shelves.view == .list)
        // A sort this version doesn't have (a damaged or hand-edited file) falls back.
        try Data(#"{"collections":[{"id":"x","name":"X"},{"id":1}],"sort":"weird","view":"tiles"}"#.utf8).write(to: storage.file("shelves.json"))
        let damaged = CollectionsStore(storage: storage, library: library.store)
        #expect(damaged.shelves.collections == [Collection(id: "x", name: "X")] && damaged.shelves.sort == .recent && damaged.shelves.view == .grid)
    }

    @Test func filters() {
        var reading = book("r")
        reading.percent = 0.3
        var done = book("d")
        done.percent = 0.999
        var marked = book("m")
        marked.finished = true
        marked.collections = ["c1"]
        #expect(matches(reading, .reading) && !matches(reading, .finished))
        #expect(matches(done, .finished) && !matches(done, .reading))
        #expect(matches(marked, .finished) && matches(marked, .collection("c1")) && !matches(marked, .collection("c2")))
        #expect(!matches(book("new"), .reading) && matches(book("new"), .all))
    }
}
