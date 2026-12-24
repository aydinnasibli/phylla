import Foundation
@testable import PhyllaCore

/// The patterns shipped with the app, loaded once for all reader tests.
let testHyphenation = Hyphenation(assets: assetsDir)

/// Hyphenation points as hyphenPoints() in the TypeScript gives them.
func hyphenPoints(_ text: String, _ lang: String) -> [Int] { testHyphenation.points(text, lang) }

/// A text map for selection tests: block -> text, nil for a picture.
func textMap(_ texts: [Int: String?]) -> TextOf {
    { b in texts[b] ?? nil }
}

/// The JavaScript string at UTF-16 offset `i`, one code unit.
func unit(_ s: String, _ i: Int) -> String {
    String(decoding: [Array(s.utf16)[i]], as: UTF16.self)
}

/// A block of a chunk's HTML as the page would see it: its number and text.
struct PageBlock: Equatable {
    var b: Int
    var text: String
}

/// The blocks of a chunk's HTML: each element with data-b, and its text (test/ui/fakePage.ts parseChunk).
func parseChunk(_ html: String) -> [PageBlock] {
    let re = try! NSRegularExpression(pattern: #"<(p|h[1-6]|div) data-b="(\d+)"[^>]*>([\s\S]*?)</\1>"#)
    let tags = try! NSRegularExpression(pattern: "<[^>]*>")
    let ns = html as NSString
    return re.matches(in: html, range: NSRange(location: 0, length: ns.length)).map { m in
        let inner = ns.substring(with: m.range(at: 3))
        let plain = tags.stringByReplacingMatches(in: inner, range: NSRange(location: 0, length: (inner as NSString).length), withTemplate: "")
        let text = plain.replacingOccurrences(of: "&lt;", with: "<").replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "&quot;", with: "\"").replacingOccurrences(of: "&amp;", with: "&")
        return PageBlock(b: Int(ns.substring(with: m.range(at: 2)))!, text: text)
    }
}

/// Whether `text` matches a regular expression (JavaScript's syntax, as far as the tests use it).
func matches(_ text: String, _ pattern: String) -> Bool {
    let re = try! NSRegularExpression(pattern: pattern)
    return re.firstMatch(in: text, range: NSRange(location: 0, length: (text as NSString).length)) != nil
}

/// Every match of a regular expression, as JavaScript's String.match with /g gives them.
func allMatches(_ text: String, _ pattern: String) -> [String] {
    let re = try! NSRegularExpression(pattern: pattern)
    let ns = text as NSString
    return re.matches(in: text, range: NSRange(location: 0, length: ns.length)).map { ns.substring(with: $0.range) }
}
