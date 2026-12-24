import Testing

@testable import PhyllaCore

// EPUBs often link files with the wrong case ("Images/Cover.JPG" for
// "images/cover.jpg"): entries are found anyway, the same one every time.

@Suite struct ZipFindTests {
    @Test func findsEntriesByExactPathFirstThenIgnoringCase() throws {
        let zip = try ZipArchive.open(
            MemoryByteSource(zipSync(texts: [("OEBPS/images/cover.jpg", "a"), ("OEBPS/Text/ch1.xhtml", "b"), ("OEBPS/text/CH1.xhtml", "c")])))
        #expect(zip.find("OEBPS/images/cover.jpg")?.name == "OEBPS/images/cover.jpg")
        #expect(zip.find("oebps/Images/Cover.JPG")?.name == "OEBPS/images/cover.jpg")
        // Exact matches win; among case-only twins, the first in the archive.
        #expect(zip.find("OEBPS/text/CH1.xhtml")?.name == "OEBPS/text/CH1.xhtml")
        #expect(zip.find("oebps/text/ch1.xhtml")?.name == "OEBPS/Text/ch1.xhtml")
        #expect(zip.find("OEBPS/missing.png") == nil)
    }
}
