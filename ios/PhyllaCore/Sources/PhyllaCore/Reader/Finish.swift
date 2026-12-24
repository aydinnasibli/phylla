import Foundation

// When a book counts as read. Most books don't end on their last page: notes,
// acknowledgements, "about the author" or a preview of another book follow
// the story, and readers stop before them. So a book is finished on turning
// pages onto its last page, or from the story into the back matter that ends
// it (not by jumping there, e.g. to read a note).

// Titles of back matter, in the languages the app is used with. Matched
// against a whole contents entry, folded (capitals, accents and the Turkish
// dotted and dotless i make no difference), trailing punctuation ignored.
private let BACK_MATTER_TITLES = [
    // English
    "notes?", "end ?notes", "foot ?notes", "acknowledge?ments?", "about the authors?", "about the translators?", "also by .*",
    "other (?:books|titles|works) by .*", "books by .*", "bibliography", "references", "sources", "further reading", "index", "glossary",
    "copyright", "credits", "colophon", "praise for .*", "reading group guide", "discussion questions",
    "(?:a )?(?:preview|sneak peek|excerpt)(?: .*)?",
    // Russian
    "примечани[ея]", "комментари[ий]", "сноски", "об авторе", "благодарност[иь]", "библиография", "список литературы", "литература",
    "указатель", "словарь", "содержание", "оглавление",
    // Azerbaijani, Turkish
    "qeydlər", "izahlar", "müəllif haqqında", "təşəkkür(?:lər)?", "mündəricat", "notlar", "dipnotlar", "yazar hakkında",
    "teşekkür(?:ler)?", "kaynakça", "dizin", "içindekiler",
]

private let BACK_MATTER = try! NSRegularExpression(pattern: "^(?:" + BACK_MATTER_TITLES.map(fold).joined(separator: "|") + ")$")

/// /[\s.:;!*]+$/u removed.
private func trimTrailingPunctuation(_ s: String) -> String {
    var u = Array(s.utf16)
    while let last = u.last, isJSSpace(last) || last == 0x2E || last == 0x3A || last == 0x3B || last == 0x21 || last == 0x2A { u.removeLast() }
    return String(decoding: u, as: UTF16.self)
}

public func isBackMatter(_ title: String) -> Bool {
    let t = fold(trimTrailingPunctuation(title.nfc.jsTrimmed))
    return BACK_MATTER.firstMatch(in: t, range: NSRange(location: 0, length: t.utf16.count)) != nil
}

/// First block of the back matter at the end of the book, or nil if it
/// doesn't end with any. Entries nested under a back matter entry ("Notes" ›
/// "Chapter 1") belong to it. Only trusted in the second half of the book's
/// text (`charAt` gives a block's position in characters, roughly), so a stray
/// "Notes" near the start never ends it early.
public func storyEnd(_ toc: [TocEntry], _ charAt: (Int) -> Int, _ totalChars: Int) -> Int? {
    // The run of back matter entries that lasts to the end of the contents.
    var start: TocEntry?
    for t in toc {
        if let s = start, t.l > s.l { continue }  // nested under it
        if isBackMatter(t.t) {
            if start == nil { start = t }
        } else {
            start = nil
        }
    }
    guard let start else { return nil }
    return Double(charAt(start.b)) >= Double(totalChars) / 2 ? start.b : nil
}

public struct Step: Sendable, Equatable {
    /// Where reading started since the last jump (block), or nil right after one.
    public var runStart: Int?
    /// Block of the page shown before, and now.
    public var prev: Int
    public var now: Int
    /// A page turn arrived at the book's last page (not a layout change showing it).
    public var turnedToLast: Bool
    /// First block of the back matter, if the book has any (see storyEnd).
    public var storyEnd: Int?

    public init(runStart: Int?, prev: Int, now: Int, turnedToLast: Bool, storyEnd: Int?) {
        self.runStart = runStart
        self.prev = prev
        self.now = now
        self.turnedToLast = turnedToLast
        self.storyEnd = storyEnd
    }
}

/// Whether this move finishes the book: turning pages, in a stretch of
/// reading that started in the story, onto the last page or across into the
/// back matter.
public func finishesBook(_ s: Step) -> Bool {
    guard let runStart = s.runStart else { return false }  // a jump
    if let end = s.storyEnd, runStart >= end { return false }  // reading notes, not the story
    if s.turnedToLast { return true }
    guard let end = s.storyEnd else { return false }
    return s.prev < end && s.now >= end
}
