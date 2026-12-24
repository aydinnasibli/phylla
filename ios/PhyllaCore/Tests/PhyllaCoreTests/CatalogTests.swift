import Foundation
import Testing
@testable import PhyllaCore

private let small = """
    #Start here\t2,1,99
    1\tEmma\tJane Austen\ten
    2\tLes Misérables\tVictor Hugo\tfr
    3\tThe Life of Emma Hamilton\tSomebody Else\ten
    1984\tA Numbered Book\tNo One\ten
    """

@Suite struct CatalogTests {
    @Test func shelvesKeepTheirOrderAndLeaveOutUnknownBooks() {
        let c = Catalog(text: small)
        #expect(c.count == 4)
        #expect(c.shelves.map(\.name) == ["Start here"])
        #expect(c.shelves[0].books.map(\.id) == [2, 1])
        #expect(c.shelves[0].books[0].title == "Les Misérables")
    }

    @Test func searchIgnoresAccentsAndCaseAndTakesWordsInAnyOrder() {
        let c = Catalog(text: small)
        #expect(c.search("MISERABLES").map(\.id) == [2])
        #expect(c.search("hugo les").map(\.id) == [2])
        #expect(c.search("emma").map(\.id) == [1, 3])
        #expect(c.search("life emma").map(\.id) == [3])
        #expect(c.search("emma hugo").isEmpty)
        #expect(c.search("  ").isEmpty)
    }

    @Test func wholeWordsComeBeforePartsOfWords() {
        let poe = Catalog(text: "1\tPoems\tJohn Keats\ten\n2\tA Book of Poetry\tNo One\ten\n3\tThe Raven\tEdgar Allan Poe\ten\n4\tPoe's Life\tNo One\ten")
        #expect(poe.search("poe").map(\.id) == [4, 3, 1, 2])
    }

    /// The number and the language of a book aren't text people search.
    @Test func searchLooksOnlyAtTitleAndAuthor() {
        let c = Catalog(text: small)
        #expect(c.search("1984").isEmpty)
        #expect(c.search("fr").isEmpty)
    }

    @Test func theBundledCatalogReads() throws {
        let file = URL(fileURLWithPath: #filePath).appendingPathComponent("../../../../../shared/assets/catalog/gutenberg.bin").standardizedFileURL
        let c = try #require(Catalog(packed: try Data(contentsOf: file)))
        #expect(c.count > 50_000)
        #expect(c.shelves.count >= 8)
        #expect(c.shelves.allSatisfy { $0.books.count >= 8 })
        #expect(c.search("pride and prejudice").first?.id == 1342)
        #expect(c.search("austen").first?.author == "Jane Austen")
        #expect(c.search("poe").first?.author == "Edgar Allan Poe")
    }
}
