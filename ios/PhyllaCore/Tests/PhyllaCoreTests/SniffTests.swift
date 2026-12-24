import Foundation
import Testing

@testable import PhyllaCore

// Recognising a book from its bytes (files opened from WhatsApp, Telegram...
// often have no extension), and the wording of conversion errors.

@Suite struct SniffFormatTests {
    @Test func epubByItsMimetypeOrByItsContainer() {
        #expect(sniff(zipSync(texts: [("mimetype", "application/epub+zip"), ("OEBPS/a.xhtml", "<p/>")])) == .epub)
        #expect(sniff(zipSync(texts: [("META-INF/container.xml", "<container/>")])) == .epub)
    }

    @Test func aZipWithAnFb2InsideIsFb2ZipAnyOtherZipIsNotABook() {
        #expect(sniff(zipSync(texts: [("Book.FB2", "<FictionBook/>")])) == .fb2Zip)
        #expect(sniff(zipSync(texts: [("word/document.xml", "<w/>"), ("[Content_Types].xml", "<x/>")])) == nil)
    }

    @Test func kindleBooks() {
        #expect(sniff(buildMobi(MobiOptions(html: "<p>x</p>", title: "M"))) == .mobi)
        #expect(sniff(buildMobi(MobiOptions(html: "<html><body><p>x</p></body></html>", title: "K", kf8: true))) == .azw3)
    }

    @Test func fb2AlsoInUtf16() {
        let xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<FictionBook xmlns=\"http://www.gribuser.ru/xml/fictionbook/2.0\"><body/></FictionBook>"
        #expect(sniff(enc(xml)) == .fb2)
        var utf16: [UInt8] = [0xFF, 0xFE]
        for u in xml.utf16 { utf16 += [UInt8(u & 255), 0] }
        #expect(sniff(utf16) == .fb2)
    }

    @Test func plainTextInCommonEncodingsIsTxt() {
        #expect(sniff(enc("Chapter 1\n\nIt was a bright cold day in April, and the clocks were striking thirteen.\r\n")) == .txt)
        #expect(sniff(enc("Глава первая. Всё смешалось в доме Облонских.")) == .txt)
        // Windows-1251 Russian: not valid UTF-8, still text.
        #expect(sniff([0xC3, 0xEB, 0xE0, 0xE2, 0xE0, 0x20, 0xEF, 0xE5, 0xF0, 0xE2, 0xE0, 0xFF, 0x0D, 0x0A]) == .txt)
    }

    @Test func markupAndDataFilesAreNotBooks() {
        for s in [
            "<!DOCTYPE html>\n<html><body><p>Hi</p></body></html>",
            "\n  <html lang=\"en\"><head><title>x</title>",
            "<?xml version=\"1.0\"?>\n<svg xmlns=\"http://www.w3.org/2000/svg\"/>",
            "<svg width=\"10\" height=\"10\"></svg>",
            "<?xml version=\"1.0\" encoding=\"utf-8\"?><rss version=\"2.0\"><channel/></rss>",
            "<!-- saved page -->",
            "{\"title\": \"Dune\", \"year\": 1965}",
            "[\n  {\"a\": 1}\n]",
            "{\\rtf1\\ansi\\deff0 {\\fonttbl {\\f0 Times;}} Hello}",
        ] {
            #expect(sniff(enc(s)) == nil, "\(s)")
        }
        #expect(sniff(enc("title,author,year\nDune,Frank Herbert,1965\nEmma,Jane Austen,1815\n")) == .txt)
        #expect(sniff(enc("[Chapter One]\n\n<<Prologue>> It began with a letter.")) == .txt)
    }

    @Test func aZipIsCalledABookExactlyWhenIngestBookReadsItAsOne() {
        let mimeOnly = zipSync(texts: [("mimetype", "application/epub+zip"), ("OEBPS/a.xhtml", "<p/>")])
        #expect(sniff(mimeOnly) == .epub)
        // Read as an EPUB, which says what is wrong with it.
        #expect(ingestFailureText(mimeOnly, "x").contains("This EPUB is damaged"))
        let docx = zipSync(texts: [("word/document.xml", "<w/>")])
        #expect(sniff(docx) == nil)
        #expect(ingestFailureText(docx, "x") == "This archive has no EPUB or FB2 book inside.")
    }

    @Test func binaryFilesAreNotBooks() {
        let png: [UInt8] = [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52, 0, 0, 1, 0, 0, 0, 1, 0, 8, 6, 0, 0, 0]
        #expect(sniff(png) == nil)
        #expect(sniff(enc("%PDF-1.7\n%âãÏÓ\n1 0 obj << /Type /Catalog >> endobj")) == nil)
        let noise = bytes(4096) { UInt8(truncatingIfNeeded: $0 * 7919 + 13) }
        #expect(sniff(noise) == nil)
        #expect(sniff([]) == nil)
        // A damaged ZIP (header only) isn't one either.
        #expect(sniff([0x50, 0x4B, 3, 4, 1, 2, 3]) == nil)
    }
}

@Suite struct NotBooksTests {
    @Test func areRefusedWithAClearMessage() {
        var kfx = [UInt8](repeating: 0, count: 20000)
        kfx.replaceSubrange(0..<4, with: enc("CONT"))
        kfx.replaceSubrange(1000..<20000, with: lcgNoise(19000))
        var drmion = [UInt8](repeating: 0, count: 20000)
        drmion.replaceSubrange(0..<8, with: [0xEA, 0x44, 0x52, 0x4D, 0x49, 0x4F, 0x4E, 0xEE])
        drmion.replaceSubrange(100..<19100, with: lcgNoise(19000))
        #expect(ingestFailureText(kfx, "book.azw").contains("Kindle KFX"))
        #expect(ingestFailureText(drmion, "book.azw3").contains("Kindle KFX"))
        #expect(ingestFailureText(enc("%PDF-1.7\n%âãÏÓ\n1 0 obj << /Type /Catalog >> endobj"), "book.epub").contains("PDF"))
        for (b, name) in [
            (lcgNoise(50000), "book.mobi"),
            (enc("<!DOCTYPE html><html><head><title>403 Forbidden</title></head><body><h1>Access denied</h1></body></html>"), "book.epub"),
        ] {
            let err = ingestFailure(b, name)
            #expect(err is BookError)
            #expect(err.map(errorText) == "This file isn’t a book the app can open (EPUB, FB2, MOBI, AZW3 or TXT).")
        }
    }

    @Test func aFileNamedTxtIsReadAsTextWhateverItHolds() throws {
        let r = try ingestBytes(enc("Plain words.\n"), "notes.txt")
        #expect(r.manifest.format == .txt)
    }
}

@Suite struct BookFileNameTests {
    @Test func keepsANameThatAlreadySaysWhatTheFileIs() {
        #expect(bookFileName("Moby Dick.epub", .epub) == "Moby Dick.epub")
        #expect(bookFileName("document", .epub) == "document.epub")
        #expect(bookFileName("1712345678", .txt) == "1712345678.txt")
        #expect(bookFileName("War and Peace.zip", .fb2Zip) == "War and Peace.fb2.zip")
        #expect(bookFileName("Dune.azw", .mobi) == "Dune.azw")
        #expect(bookFileName("Dune.mobi", .azw3) == "Dune.mobi")
        #expect(bookFileName("notes.txt", .epub) == "notes.epub")
        #expect(bookFileName("  ", .txt) == "Untitled.txt")
    }

    @Test func bookNamesAreRecognisedTheSameWayEverywhere() {
        #expect(["a.epub", "B.FB2.ZIP", "c.fb2", "d.txt", "e.mobi", "f.azw3", "g.azw", "h.prc", "i.zip"].allSatisfy(isSupportedName))
        #expect(!["a.pdf", "b.html", "document", "c.epub.part"].contains(where: isSupportedName))
        #expect(titleFromFileName("War_and_Peace.FB2.zip") == "War and Peace")
        #expect(titleFromFileName("Dune.azw3") == "Dune")
    }
}

@Suite struct ErrorMessageTests {
    @Test func bookProblemsAreShownAsWrittenInternalErrorsBecomeAPlainSentence() {
        #expect(describeError(BookError(DRM_MESSAGE, kindle: true)) == DRM_MESSAGE)
        #expect(describeError(BookError("This archive has no EPUB or FB2 book inside.")) == "This archive has no EPUB or FB2 book inside.")
        let inner = describeError(EngineFailure("Cannot read property 'length' of undefined"))
        #expect(inner.contains("couldn’t be prepared"))
        #expect(!inner.contains("TypeError") && !inner.contains("undefined"))
        #expect(describeErrorMessage("Bad local header for OEBPS/a.xhtml").contains("couldn’t be prepared"))
        #expect(describeError(EngineFailure("write failed: ENOSPC (No space left on device)")).contains("free space"))
    }

    @Test func internalMessagesSavedByOlderVersionsAreReworded() {
        #expect(friendlyStoredError("TypeError: undefined is not an object")?.contains("couldn’t be prepared") == true)
        #expect(friendlyStoredError("Not a ZIP file (no end of central directory)")?.contains("couldn’t be prepared") == true)
        let kept = "Preparing this book stopped the app. The file may be damaged or unusual."
        #expect(friendlyStoredError(kept) == kept)
        #expect(friendlyStoredError(nil) == nil)
    }
}
