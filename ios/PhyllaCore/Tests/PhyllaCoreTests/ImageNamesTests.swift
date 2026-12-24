import Testing

@testable import PhyllaCore

// Images extracted from a book are saved under names of safe characters only;
// two different names inside the book never share a file.

private func isSafe(_ f: String) -> Bool {
    !f.isEmpty && f.unicodeScalars.allSatisfy { ("A"..."Z").contains($0) || ("a"..."z").contains($0) || ("0"..."9").contains($0) || "._-".unicodeScalars.contains($0) }
}

@Suite struct ImageNamesTests {
    @Test func plainNamesStayAsTheyAre() {
        #expect(safeImageName("cover.jpg") == "cover.jpg")
        #expect(safeImageName("img_01-a.png") == "img_01-a.png")
    }

    @Test func namesThatHadToChangeNeverCollide() {
        let names = ["OEBPS/images/a_b.png", "OEBPS/images/a/b.png", "OEBPS_images_a_b.png", "OEBPS/images/a b.png", "OEBPS/images/ä_b.png"]
        let files = names.map(safeImageName)
        #expect(Set(files).count == names.count)
        for f in files { #expect(isSafe(f)) }
    }

    @Test func hostileOrEndlessNamesBecomeShortSafeFileNames() {
        for n in ["../../../library.json", "/etc/passwd", "x".repeated(5000) + ".png"] {
            let f = safeImageName(n)
            #expect(isSafe(f))
            #expect(f.utf16.count <= 120)
            #expect(!f.contains("/"))
        }
        #expect(safeImageName("x".repeated(5000) + ".png") != safeImageName("x".repeated(5001) + ".png"))
    }
}
