import Foundation
import Testing
@testable import PhyllaCore

private let TEXT = "Call me Ishmael. Some years ago, never mind how long precisely."
private func at(_ word: String) -> (s: Int, e: Int, text: String) {
    let s = TEXT.jsIndexOf(word)
    return (s, s + word.jsLength, word)
}

// Highlighting over a highlight that has a note takes it over, note and all
// (addHighlight): the reader asks first, so it is told which noted highlights
// a new one would take over whole.
@MainActor @Suite struct AnnotationsNoted {
    @Test func listsTheNotedHighlightsANewHighlightWouldTakeOverWholeAndOnlyThose() {
        let a = AnnotationStore(storage: tempStorage())
        let w = at("Ishmael")
        a.addHighlight("moby", b: 1, s: w.s, e: w.e, color: .yellow, text: w.text, note: "the narrator")
        let y = at("years ago")
        a.addHighlight("moby", b: 1, s: y.s, e: y.e, color: .green, text: y.text, note: "when?")
        // No note: nothing to lose.
        let n = at("never")
        a.addHighlight("moby", b: 1, s: n.s, e: n.e, color: .blue, text: n.text)
        a.addHighlight("moby", b: 2, s: 0, e: 4, color: .pink, text: "Call", note: "another paragraph")
        let s = TEXT.jsIndexOf("me")
        let e = TEXT.jsIndexOf("ago") + 3
        #expect(a.notedHighlightsTakenOver("moby", 1, s, e).map(\.note) == ["the narrator", "when?"])
        // Covering only part of "years ago": it keeps the rest, with its note.
        #expect(a.notedHighlightsTakenOver("moby", 1, s, TEXT.jsIndexOf("ago")).map(\.note) == ["the narrator"])
        #expect(a.notedHighlightsTakenOver("moby", 1, TEXT.jsIndexOf("never"), TEXT.jsLength).isEmpty)

        // What it says is what addHighlight then does: those notes go, the others stay.
        a.addHighlight("moby", b: 1, s: s, e: e, color: .yellow, text: TEXT.jsSlice(s, e))
        #expect(a.annotations("moby").highlights.compactMap(\.note) == ["another paragraph"])
    }
}

/// Makes a book's folder unwritable, as a full disk would.
private func full(_ storage: Storage, _ id: String, _ on: Bool) {
    let dir = storage.bookDir(id)
    try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    try? FileManager.default.setAttributes([.posixPermissions: on ? 0o555 : 0o755], ofItemAtPath: dir.path)
}

// A highlight made while the device is out of space must not vanish: it stays
// in memory, the person is told once, and it is written as soon as a save works.
@MainActor @Suite(.serialized) struct AnnotationsSave {
    let about = "highlights and bookmarks couldn’t be saved"

    @Test func aHighlightSavedWhileStorageIsFullIsKeptToldOnceAndWrittenLater() {
        let storage = tempStorage()
        let a = AnnotationStore(storage: storage)
        let file = storage.bookDir("moby").appendingPathComponent("annotations.json")
        let said = noticesSaid(about: about) {
            full(storage, "moby", true)
            a.addHighlight("moby", b: 1, s: 0, e: 4, color: .yellow, text: "Call")
            a.addBookmark("moby", b: 2, o: 0, snippet: "x")
            #expect(a.annotations("moby").highlights.count == 1)
            #expect(!FileManager.default.fileExists(atPath: file.path))
            #expect(!a.flush())
            // Space is free again; going to the background saves it.
            full(storage, "moby", false)
            #expect(a.flush())
        }
        #expect(said.count == 1)
        // "App killed": a fresh store reads it back from disk.
        let saved = AnnotationStore(storage: storage).annotations("moby")
        #expect(saved.highlights.map(\.text) == ["Call"])
        #expect(saved.bookmarks.count == 1)
    }

    @Test func theNextChangeRetriesEarlierFailedSavesOfOtherBooksToo() {
        let storage = tempStorage()
        let a = AnnotationStore(storage: storage)
        _ = noticesSaid(about: about) {
            full(storage, "two", false)
            full(storage, "one", true)
            a.addHighlight("one", b: 1, s: 0, e: 4, color: .yellow, text: "Call")
            full(storage, "one", false)
            a.addHighlight("two", b: 1, s: 0, e: 4, color: .yellow, text: "Call")
        }
        let again = AnnotationStore(storage: storage)
        #expect(again.annotations("one").highlights.count == 1)
        #expect(again.annotations("two").highlights.count == 1)
    }

    @Test func aDeletedBookIsNotRetriedOrWarnedAbout() {
        let storage = tempStorage()
        let a = AnnotationStore(storage: storage)
        let said = noticesSaid(about: about) {
            full(storage, "gone", false)
            a.addHighlight("gone", b: 1, s: 0, e: 4, color: .yellow, text: "Call")
            try? FileManager.default.removeItem(at: storage.bookDir("gone"))
            a.addHighlight("gone", b: 2, s: 0, e: 4, color: .yellow, text: "Call")
            #expect(a.flush())
        }
        #expect(said.isEmpty)
    }

    @Test func afterASaveWorksAgainANewFailureWarnsAgain() {
        let storage = tempStorage()
        let a = AnnotationStore(storage: storage)
        let said = noticesSaid(about: about) {
            full(storage, "moby", true)
            a.addHighlight("moby", b: 1, s: 0, e: 4, color: .yellow, text: "Call")
            full(storage, "moby", false)
            a.addHighlight("moby", b: 3, s: 0, e: 4, color: .yellow, text: "Call")
            full(storage, "moby", true)
            a.addHighlight("moby", b: 4, s: 0, e: 4, color: .yellow, text: "Call")
            full(storage, "moby", false)
        }
        #expect(said.count == 2)
    }
}
