import Foundation

// Highlights and notes as a Markdown document, for sharing or keeping.

public struct ExportBook: Sendable {
    public struct Item: Sendable {
        public var text: String
        public var note: String?
        public var chapter: String?
        public var color: String

        public init(text: String, note: String? = nil, chapter: String? = nil, color: String) {
            self.text = text
            self.note = note
            self.chapter = chapter
            self.color = color
        }
    }

    public var title: String
    public var author: String
    public var highlights: [Item]

    public init(title: String, author: String, highlights: [Item]) {
        self.title = title
        self.author = author
        self.highlights = highlights
    }
}

private func quote(_ s: String) -> String {
    s.jsTrimmed.replacingOccurrences(of: "\r\n", with: "\n").split(separator: "\n", omittingEmptySubsequences: false).map { "> \($0)" }.joined(separator: "\n")
}

/// `dateText`: the date as the phone shows it (toLocaleDateString).
public func notesMarkdown(_ books: [ExportBook], dateText: String) -> String {
    var out = ["# Highlights & notes", "", "_Exported from Phylla on \(dateText)_"]
    for b in books where !b.highlights.isEmpty {
        out += ["", "## \(b.title)\(b.author.isEmpty ? "" : " — \(b.author)")"]
        var chapter: String?
        for h in b.highlights {
            if let c = h.chapter, !c.isEmpty, c != chapter {
                chapter = c
                out += ["", "### \(c)"]
            }
            out += ["", quote(h.text)]
            if let n = h.note?.jsTrimmed, !n.isEmpty { out += ["", "**Note:** \(n)"] }
        }
    }
    return out.joined(separator: "\n") + "\n"
}

public func notesMarkdown(_ books: [ExportBook], date: Date = Date()) -> String {
    notesMarkdown(books, dateText: DateFormatter.localizedString(from: date, dateStyle: .short, timeStyle: .none))
}

/// A file name safe on every system.
public func exportFileName(_ title: String) -> String {
    var u = [UInt16]()
    var inBad = false
    for c in title.utf16 {
        // /[\\/:*?"<>|\u0000-\u001f]+/g -> ' '
        let bad = c < 0x20 || c == 0x5C || c == 0x2F || c == 0x3A || c == 0x2A || c == 0x3F || c == 0x22 || c == 0x3C || c == 0x3E || c == 0x7C
        if bad {
            if !inBad { u.append(0x20) }
            inBad = true
        } else {
            u.append(c)
            inBad = false
        }
    }
    let clean = String(decoding: u, as: UTF16.self).jsCollapsedSpaces.jsTrimmed.jsSlice(0, 60)
    return "\(clean.isEmpty ? "Highlights" : clean).md"
}
