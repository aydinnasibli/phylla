import Foundation
import Testing

@testable import PhyllaCore

// FB2 books made or edited by hand: elements left open, the <style>
// element, pictures whose ids a file name can't hold. Each was wrong before
// its fix.

private func repairFb2(_ body: String, _ more: String = "") -> String {
    "<?xml version=\"1.0\" encoding=\"utf-8\"?><FictionBook xmlns:l=\"http://www.w3.org/1999/xlink\"><description><title-info><book-title>T</book-title><lang>tr</lang></title-info></description>"
        + "<body>\(body)</body>\(more)</FictionBook>"
}

private let NOTES = "<body name=\"notes\"><section id=\"n1\"><p>Not.</p></section></body>"

/// The base64 an image was written from, whichever way the sink got it.
func imageBase64(_ sink: MemorySink, _ name: String) -> String? {
    sink.imagesBase64[name] ?? sink.images[name]?.base64EncodedString()
}

@Suite struct Fb2OpenElementTests {
    @Test func anEmphasisOrANotesLinkLeftOpenEndsWithItsParagraph() throws {
        let r = try ingestBytes(
            enc(
                repairFb2(
                    "<section><p>Bir <emphasis>iki</p><p>üç dört</p><p>beş <a l:href=\"#n1\" type=\"note\">[1]</p><p>altı yedi</p></section>", NOTES)),
            "x.fb2")
        #expect(
            r.blocks.map(\.r) == [
                [Run("Bir "), Run("iki", Style.italic)], [Run("üç dört")], [Run("beş "), Run("[1]", Style.sup | Style.link, "#n1")], [Run("altı yedi")],
                [Run("Not.")],
            ])
    }

    @Test func anEpigraphOrATitleLeftOpenEndsWithItsSection() throws {
        let r = try ingestBytes(
            enc(repairFb2("<section><epigraph><p>Söz.</p></section><section><title><p>İkinci Bölüm</section><section><p>Metin.</p></section>")), "x.fb2")
        #expect(r.blocks.map { "\($0.k.rawValue):\($0.text)" } == ["q:Söz.", "h:İkinci Bölüm", "p:Metin."])
        #expect(r.manifest.toc.map(\.t) == ["İkinci Bölüm"])
    }
}

@Suite struct Fb2StyleElementTests {
    @Test func keepsItsText() throws {
        let r = try ingestBytes(
            enc(repairFb2("<section><p>Bir <style name=\"foreign lang\">çok <emphasis>önemli</emphasis></style> metin.</p></section>")), "x.fb2")
        #expect(r.blocks[0].r == [Run("Bir çok "), Run("önemli ", Style.italic), Run("metin.")])
    }
}

@Suite struct Fb2PictureNameTests {
    @Test func twoIdsThatMakeTheSameFileNameGetFilesOfTheirOwn() throws {
        let xml = repairFb2(
            "<section><image l:href=\"#обложка.jpg\"/><image l:href=\"#рисунок.jpg\"/><image l:href=\"#pic\"/></section>",
            "<binary id=\"обложка.jpg\" content-type=\"image/jpeg\">AAAA</binary><binary id=\"рисунок.jpg\" content-type=\"image/jpeg\">BBBB</binary><binary id=\"pic\" content-type=\"image/png\">CCCC</binary>"
        )
        let r = try ingestBytes(enc(xml), "x.fb2")
        func fileOf(_ id: String) -> String { r.manifest.images[id]?.fileName ?? "" }
        #expect(Set(["обложка.jpg", "рисунок.jpg", "pic"].map(fileOf)).count == 3)
        #expect(imageBase64(r.sink, fileOf("обложка.jpg")) == "AAAA")
        #expect(imageBase64(r.sink, fileOf("рисунок.jpg")) == "BBBB")
        // A name that needn't change stays as it was.
        #expect(fileOf("pic") == "b_pic.png")
    }
}
