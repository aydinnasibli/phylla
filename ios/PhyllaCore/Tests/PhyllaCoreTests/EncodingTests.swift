import Foundation
import Testing

@testable import PhyllaCore

// test/encoding.test.ts: Turkish one-byte files (windows-1254 / ISO-8859-9),
// files whose label is unknown or wrong, UTF-8 with a stray byte, and a guess
// made from more than the start of the file.

private let TR = "Ağaçların gölgesinde oturan yaşlı adam, İstanbul’un eski sokaklarını düşünüyordu. Işık azalınca kapıyı kapattı."
private let trBook = Array(repeating: TR, count: 60).joined(separator: "\n\n")

@Suite struct Windows1254 {
    @Test func decodesEveryByteAsFoundationDoes() {
        let d = createDecoder(.windows1254, false)
        for b in 128..<256 {
            let ours = d.decode([UInt8(b)])
            let theirs = String(data: Data([UInt8(b)]), encoding: .windowsCP1254)
            // Bytes windows-1254 leaves undefined are U+FFFD for us.
            if let theirs, let u = theirs.unicodeScalars.first, !(u.value >= 0x80 && u.value <= 0x9F) {
                #expect(ours == theirs, "byte \(b)")
            } else {
                #expect(ours == "\u{FFFD}", "byte \(b)")
            }
        }
        #expect(createDecoder(.windows1254, false).decode([0xD0, 0xDD, 0xDE, 0xF0, 0xFD, 0xFE]) == "ĞİŞğış")
    }

    @Test func knowsItsLabels() {
        for l in ["windows-1254", "cp1254", "ISO-8859-9", "iso_8859-9", "ISO8859-9", "latin5", "l5", "x-cp1254", "csISOLatin5"] {
            #expect(normalizeEncoding(l) == .windows1254)
        }
        #expect(normalizeEncoding("ISO-8859-1") == .windows1252)
        #expect(normalizeEncoding("UTF8") == .utf8)
        #expect(normalizeEncoding("klingon-1") == nil)
    }

    @Test func aCp1254TxtReadsAsTurkish() throws {
        let r = try ingestBytes(legacy(trBook, "windows-1254"), "k.txt")
        #expect(texts(r.blocks)[0] == TR)
        #expect(r.manifest.lang == "tr")
    }

    @Test func sniffsTurkishWesternAndRussianApart() {
        let fr = "L'été dernier, nous sommes allés à la mer; c'était très agréable, même s'il pleuvait. ".repeated(20)
        let ru = "Функция parseInt() в JavaScript: вызов parseInt(\"42\", 10) возвращает number 42; см. MDN Web Docs и ECMAScript. ".repeated(20)
        #expect(sniffEncoding(legacy(trBook, "windows-1254")) == .windows1254)
        #expect(sniffEncoding(legacy(fr, "windows-1252")) == .windows1252)
        // Russian with plenty of Latin in it is still Russian.
        #expect(sniffEncoding(legacy(ru, "windows-1251")) == .windows1251)
        #expect(sniffEncoding(legacy(ru, "koi8-r")) == .koi8r)
    }

    @Test func anFb2SayingWindows1254OrAnUnknownLabelReadsAsTurkish() throws {
        func fb2(_ label: String) -> String {
            "<?xml version=\"1.0\" encoding=\"\(label)\"?><FictionBook><description><title-info><book-title>Yaşlı adam</book-title><lang>tr</lang></title-info></description>"
                + "<body><section><p>\(TR)</p></section></body></FictionBook>"
        }
        for label in ["windows-1254", "ISO-8859-9", "x-mac-turkish", "constructor"] {
            let r = try ingestBytes(legacy(fb2(label), "windows-1254"), "k.fb2")
            #expect(texts(r.blocks)[0] == TR)
            #expect(r.manifest.title == "Yaşlı adam")
        }
    }

    @Test func anEpubChapterDeclaringWindows1254ReadsAsTurkish() throws {
        let pages = [
            "<?xml version=\"1.0\" encoding=\"windows-1254\"?><html><head><title>x</title></head><body><p>\(TR)</p></body></html>",
            "<html><head><meta http-equiv=\"Content-Type\" content=\"text/html; charset=windows-1254\"/></head><body><p>\(TR)</p></body></html>",
            "<html><head><meta charset=\"iso-8859-9\"></head><body><p>\(TR)</p></body></html>",
        ]
        for page in pages {
            let r = try ingestBytes(makeEpub(EpubParts(chapterBytes: [("a.html", legacy(page, "windows-1254"))])), "x.epub")
            #expect(texts(r.blocks) == [TR])
        }
    }

    @Test func aChapterLabelledLatin1ThatIsPlainlyTurkishOrUtf8() throws {
        let latin = "<?xml version=\"1.0\" encoding=\"iso-8859-1\"?><html><body><p>\(TR)</p></body></html>"
        #expect(texts(try ingestBytes(makeEpub(EpubParts(chapterBytes: [("a.xhtml", legacy(latin, "windows-1254"))])), "x.epub").blocks) == [TR])
        #expect(texts(try ingestBytes(makeEpub(EpubParts(chapterBytes: [("a.xhtml", enc(latin))])), "x.epub").blocks) == [TR])
    }

    @Test func aChapterSayingUtf8ThatIsReallyCp1254IsGuessed() throws {
        let page = "<?xml version=\"1.0\" encoding=\"utf-8\"?><html><body><p>\(TR)</p><p>\(TR)</p></body></html>"
        #expect(texts(try ingestBytes(makeEpub(EpubParts(chapterBytes: [("a.xhtml", legacy(page, "windows-1254"))])), "x.epub").blocks) == [TR, TR])
    }
}

@Suite struct Utf8OrNot {
    @Test func oneStrayByteDoesntTurnUtf8TurkishIntoAnotherEncoding() throws {
        let one = enc("Önsöz\n\n") + [0xFD] + enc("\n\n" + trBook)
        let r = try ingestBytes(one, "k.txt")
        #expect(texts(r.blocks).contains(TR))
        #expect(texts(r.blocks)[0] == "Önsöz")
    }

    @Test func looksPastAnAsciiPreface() throws {
        let preface = "This electronic edition was prepared by volunteers. ".repeated(1400) + "\n\n"
        let r = try ingestBytes(enc(preface) + legacy(trBook, "windows-1254"), "k.txt")
        #expect(texts(r.blocks).contains(TR))
    }

    @Test func decodesLikeTextDecoderDamageIncluded() {
        var seed = 7
        func rnd() -> Double {
            seed = (seed * 48271) % 2_147_483_647
            return Double(seed) / 2_147_483_647
        }
        var samples: [[UInt8]] = [
            // cp1254 "İSTAN" read as UTF-8
            [0xDD, 0x53, 0x54, 0x41, 0x4E],
            [0xE2, 0x82, 0x41, 0xF0, 0x9F, 0x98, 0x80, 0xED, 0xA0, 0x80, 0xC0, 0xAF, 0xF4, 0x90, 0x80, 0x80],
            enc("Hello — Привет — 你好 — 😀 end"),
        ]
        for _ in 0..<200 {
            samples.append((0..<64).map { _ in rnd() < 0.5 ? UInt8(0x41 + Int(rnd() * 26)) : UInt8(Int(rnd() * 256)) })
        }
        #expect(decodeUtf8(samples[0]) == "\u{FFFD}STAN")
        #expect(decodeUtf8(samples[1]) == "\u{FFFD}A😀\u{FFFD}\u{FFFD}\u{FFFD}\u{FFFD}\u{FFFD}\u{FFFD}\u{FFFD}\u{FFFD}\u{FFFD}")
        for s in samples {
            let want = decodeUtf8(s)
            // Split anywhere, streamed: the same.
            for cut in [1, 7, 33] {
                let d = Utf8Decoder()
                let c = min(cut, s.count)
                #expect(d.decode(Array(s[0..<c])) + d.decode(Array(s[c...])) + d.end() == want)
            }
        }
    }
}

@Suite struct TurkishFb2Zip {
    @Test func readsWindows1254InsideAnFb2Zip() throws {
        let xml = "<?xml version=\"1.0\" encoding=\"windows-1254\"?><FictionBook><body><section><p>\(TR)</p></section></body></FictionBook>"
        let r = try ingestBytes(zip([ZipFile("kitap.fb2", legacy(xml, "windows-1254")), ZipFile("readme.txt", "x")]), "kitap.fb2.zip")
        #expect(texts(r.blocks) == [TR])
    }
}

@Suite struct Utf8StaysUtf8 {
    let later = "Later: café, naïve, “quoted”, İstanbul’da şöyle."

    @Test func xhtmlWithAMetaSayingLatin1ButUtf8Bytes() throws {
        let filler = (0..<6000).map { "<p>Paragraph \($0) of plain English text that has no accented letters at all in it.</p>" }.joined(separator: "\n")
        let page =
            "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><meta http-equiv=\"Content-Type\" content=\"text/html; charset=iso-8859-1\"/><title>x</title></head><body>\(filler)<p>\(later)</p></body></html>"
        let r = try ingestBytes(makeEpub(EpubParts(chapterBytes: [("c.xhtml", enc(page))])), "b.epub")
        #expect(r.blocks.last?.text == later)
    }

    @Test func aUtf8Fb2WithOneStrayLatin1Byte() throws {
        let paras = (0..<4000).map { "<p>Paragraph \($0): \"It was a cold day,\" he said, and they walked on along the river.</p>" }.joined(separator: "\n")
        let head =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><FictionBook><description><title-info><book-title>Test</book-title><lang>en</lang></title-info></description><body><section><p>Copyright "
        let tail = " 2004 by the author.</p>\(paras)<p>The end — café, naïve, Zürich.</p></section></body></FictionBook>"
        let r = try ingestBytes(enc(head) + [0xA9] + enc(tail), "b.fb2")
        #expect(r.blocks[0].text == "Copyright \u{FFFD} 2004 by the author.")
        #expect(r.blocks.last?.text == "The end — café, naïve, Zürich.")
    }
}
