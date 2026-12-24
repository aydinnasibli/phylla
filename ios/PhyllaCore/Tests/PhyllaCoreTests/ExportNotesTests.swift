import Foundation
import Testing
@testable import PhyllaCore

@Suite struct ExportHighlights {
    @Test func booksChaptersQuotesAndNotes() {
        let md = notesMarkdown(
            [
                ExportBook(
                    title: "Moby-Dick", author: "Herman Melville",
                    highlights: [
                        .init(text: "Call me Ishmael.", chapter: "Loomings", color: "yellow"),
                        .init(text: "Whenever I find myself\ngrowing grim", note: "Same.", chapter: "Loomings", color: "green"),
                        .init(text: "The Carpet-Bag", chapter: "The Carpet-Bag", color: "blue"),
                    ]),
                ExportBook(title: "Empty", author: "", highlights: []),
            ],
            date: DateComponents(calendar: Calendar(identifier: .gregorian), year: 2026, month: 10, day: 23).date!)
        #expect(md.contains("## Moby-Dick — Herman Melville"))
        #expect(md.components(separatedBy: "### Loomings").count == 2)
        #expect(md.contains("> Call me Ishmael."))
        #expect(md.contains("> Whenever I find myself\n> growing grim"))
        #expect(md.contains("**Note:** Same."))
        #expect(!md.contains("Empty"))
    }

    @Test func fileNames() {
        #expect(exportFileName("War and Peace: Vol 1/2") == "War and Peace Vol 1 2.md")
        #expect(exportFileName("   ") == "Highlights.md")
    }
}
