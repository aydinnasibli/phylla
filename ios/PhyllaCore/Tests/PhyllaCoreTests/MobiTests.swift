import Testing

@testable import PhyllaCore

private let longText = (0..<400).map { "<p>Paragraph \($0): the quick brown fox — Съешь же ещё этих мягких булок \($0 % 7).</p>" }.joined()

@Suite struct MobiInternalsTests {
    @Test func roundTripsPalmDocCompression() {
        let bytes = enc("Hello hello hello world! Привет, мир. " + "abcabcabcabc".repeated(30))
        let packed = palmdocCompress(bytes)
        #expect(packed.count < bytes.count)
        #expect(palmdocDecompress(packed) == bytes)
    }

    @Test func measuresTrailingEntries() {
        #expect(trailingSize([1, 2, 3, 0x00, 0x81], 3) == 2)
        #expect(trailingSize([1, 2, 3, 0x02], 1) == 3)
        #expect(trailingSize([1, 2, 3], 0) == 0)
    }
}

@Suite struct MobiBookTests {
    @Test func readsACompressedKF7BookWithMetadataPageBreaksImagesAndCover() throws {
        let html =
            "<html><head><guide></guide></head><body><h1>Chapter One</h1><p>Hello <b>bold</b> world.</p>"
            + "<p><img recindex=\"00002\" /></p><mbp:pagebreak/><h2>Chapter Two</h2>" + longText + "</body></html>"
        let file = buildMobi(
            MobiOptions(html: html, title: "Test Book", author: "Jane Doe", lang: "en", images: [fakeJpeg(1), fakeJpeg(2)], cover: 0, trailing: true))
        let r = try ingestBytes(file, "test.mobi")
        let manifest = r.manifest
        #expect(manifest.format == .mobi)
        #expect(manifest.title == "Test Book")
        #expect(manifest.author == "Jane Doe")
        #expect(manifest.lang == "en")
        let texts = r.blocks.map { $0.k == .img ? "img:\($0.s ?? "")" : $0.text }
        #expect(Array(texts.prefix(4)).count == 4)
        #expect(texts[0] == "Chapter One")
        #expect(texts[1] == "Hello bold world.")
        #expect(texts[2].hasPrefix("img:rec:"))
        #expect(texts[3] == "Chapter Two")
        #expect(texts.contains("Paragraph 399: the quick brown fox — Съешь же ещё этих мягких булок 0."))
        #expect(texts.filter { $0.hasPrefix("Paragraph ") }.count == 400)
        #expect(manifest.toc.map(\.t) == ["Chapter One", "Chapter Two"])
        let img = manifest.images[r.blocks[2].s ?? ""]
        if case .pdb(_, _, let ext)? = img { #expect(ext == "jpg") } else { Issue.record("not a pdb image: \(String(describing: img))") }
        #expect(manifest.cover == "__cover")
        #expect(r.sink.images["cover.jpg"] != nil)
        // The page break started a new chunk for chapter two.
        #expect(manifest.chunks.contains { $0.first == 3 })
    }

    @Test func readsAnUncompressedBookWithoutTrailingData() throws {
        let file = buildMobi(MobiOptions(html: "<p>Plain text.</p>", title: "Plain", compression: 1))
        #expect(texts(try ingestBytes(file, "plain.prc").blocks) == ["Plain text."])
    }

    @Test func readsAKF8BookAndStopsBeforeTheStylesheetFlow() throws {
        let skeleton = "<?xml version=\"1.0\"?><html><head><title>T</title><link href=\"kindle:flow:0001?mime=text/css\"/></head><body aid=\"0\"></body></html>"
        let fragments =
            "<div aid=\"1\"><h1>Start</h1><p>KF8 text <img src=\"kindle:embed:0001?mime=image/jpeg\"/></p></div><div aid=\"2\"><p>More.</p></div>"
        let file = buildMobi(
            MobiOptions(
                html: skeleton + fragments, title: "KF8 Book", images: [fakeJpeg(3)], kf8: true, extraFlow: "p { margin: 0 } .x { color: red }"))
        let r = try ingestBytes(file, "book.azw3")
        #expect(r.manifest.format == .azw3)
        #expect(r.blocks.map { $0.k == .img ? "img" : $0.text } == ["Start", "KF8 text", "img", "More."])
    }

    @Test func refusesDrmProtectedBooksWithAClearMessage() {
        let file = buildMobi(MobiOptions(html: "<p>x</p>", title: "Locked", encryption: 2))
        // The same words as for a copy-protected EPUB.
        #expect(ingestFailureText(file, "locked.azw").contains(DRM_MESSAGE))
    }
}
