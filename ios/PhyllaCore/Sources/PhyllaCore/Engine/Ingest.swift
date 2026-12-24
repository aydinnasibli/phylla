import Foundation

// Entry point: figure out what kind of file this is and convert it.

/// File name endings of the books this app reads (".fb2.zip" before ".zip").
private let BOOK_EXTENSIONS = ["fb2.zip", "epub", "fb2", "txt", "mobi", "azw3", "azw", "prc", "zip"]
private let KINDLE_EXTENSIONS = ["mobi", "azw3", "azw", "prc"]

/// The book extension a file name ends with ("epub", "fb2.zip"...), in lower case; nil if none.
public func bookExtension(_ name: String) -> String? {
    let lower = name.lowercased()
    for ext in BOOK_EXTENSIONS where lower.hasSuffix("." + ext) { return ext }
    return nil
}

public func isSupportedName(_ name: String) -> Bool {
    bookExtension(name) != nil
}

/// `name` without the book extension it ends with.
private func withoutBookExtension(_ name: String) -> String {
    guard let ext = bookExtension(name) else { return name }
    return String(name.dropLast(ext.count + 1))
}

public enum SniffedFormat: String, Sendable {
    case epub, fb2
    case fb2Zip = "fb2.zip"
    case mobi, azw3, txt
}

/// What kind of book the bytes are, for files that arrive without a usable
/// name (WhatsApp and Telegram often hand over "document" or a number).
/// Nil when it isn't a book this app reads. Only the start of the file and,
/// for ZIPs, the central directory are read.
public func sniffFormat(_ src: ByteSource) -> SniffedFormat? {
    if src.size == 0 { return nil }
    if isMobi(src) { return mobiVersion(src) >= 8 ? .azw3 : .mobi }
    let head = src.read(0, min(src.size, 4096))
    if isZip(head) {
        do {
            switch try zipBook(ZipArchive.open(src)) {
            case .epub: return .epub
            case .fb2Zip: return .fb2Zip
            case nil: return nil
            }
        } catch {
            // Cut short, its directory gone: the book its first entries say it is
            // (so it's told it's damaged, not that it isn't a book).
            return cutZipBook(src)
        }
    }
    if looksLikeFb2(head) { return .fb2 }
    return looksLikePlainText(head) ? .txt : nil
}

/// The name to keep a shared file under: its own when it already says what
/// the file is, otherwise with the recognised format's extension
/// ("document" -> "document.epub", "book.zip" -> "book.fb2.zip").
public func bookFileName(_ name: String, _ format: SniffedFormat) -> String {
    let trimmed = name.jsTrimmed
    let n = trimmed.isEmpty ? UNTITLED : trimmed
    let ext = bookExtension(n)
    let kindle = format == .mobi || format == .azw3
    if ext == format.rawValue || (kindle && ext != nil && KINDLE_EXTENSIONS.contains(ext!)) { return n }
    return withoutBookExtension(n) + "." + format.rawValue
}

private func isZip(_ head: [UInt8]) -> Bool {
    byteAt(head, 0) == 0x50 && byteAt(head, 1) == 0x4B && byteAt(head, 2) == 3 && byteAt(head, 3) == 4
}

private enum ZipBook {
    case epub
    case fb2Zip(ZipEntry)
}

private func latin1String(_ b: [UInt8]) -> String {
    var s = String.UnicodeScalarView()
    for c in b { s.append(Unicode.Scalar(c)) }
    return String(s)
}

/// The book inside a ZIP: what ingestBook reads it as, and so what sniffFormat calls it.
private func zipBook(_ zip: ZipArchive) -> ZipBook? {
    var epubMime = false
    if let mime = zip.find("mimetype"), mime.size < 100 {
        // A damaged mimetype entry: the other checks decide.
        if let bytes = try? zip.read(mime) { epubMime = latin1String(bytes).jsTrimmed == "application/epub+zip" }
    }
    if epubMime || zip.find("META-INF/container.xml") != nil || zip.names.contains(where: { $0.lowercased().hasSuffix(".opf") }) { return .epub }
    if let entry = zip.orderedEntries.first(where: { $0.name.lowercased().hasSuffix(".fb2") }) { return .fb2Zip(entry) }
    return nil
}

/// What a ZIP cut short holds, from the entries it starts with (an EPUB starts with its mimetype).
private func cutZipBook(_ src: ByteSource) -> SniffedFormat? {
    for e in leadingEntries(src) {
        let name = e.name.lowercased()
        if name == "mimetype" {
            if e.method != 0 || e.compressedSize > 100 { continue }
            if latin1String(src.read(e.dataOffset, e.compressedSize)).jsTrimmed == "application/epub+zip" { return .epub }
        } else if name == "meta-inf/container.xml" || name.hasSuffix(".opf") {
            return .epub
        } else if name.hasSuffix(".fb2") {
            return .fb2Zip
        }
    }
    return nil
}

/// Mobipocket header version of the first record; 8 and up is KF8 (AZW3).
private func mobiVersion(_ src: ByteSource) -> Int {
    let first = src.read(78, 4)
    if first.count < 4 { return 0 }
    let h = src.read(be32(first, 0) + 16, 24)
    if h.count < 24 || latin1String(Array(h[0..<4])) != "MOBI" { return 0 }
    return be32(h, 20)
}

/// Text that would show as raw code: a tag, declaration or comment ("<html",
/// "<svg", "<?xml", "<!DOCTYPE"), a JSON object or array, an RTF document:
/// `/^(<[a-z!?]|\{\s*["}]|\[\s*[[{"\]]|\{\\rtf)/i`.
private func looksLikeMarkup(_ text: String) -> Bool {
    let u = Array(text.utf16.prefix(256))
    guard let c = u.first else { return false }
    func after(_ i: Int) -> UInt16? {
        var j = i
        while j < u.count && isJSSpace(u[j]) { j += 1 }
        return j < u.count ? u[j] : nil
    }
    if c == 0x3C, u.count > 1 {
        let n = u[1] | 32
        return (n >= 0x61 && n <= 0x7A) || u[1] == 0x21 || u[1] == 0x3F
    }
    if c == 0x7B {
        if let n = after(1), n == 0x22 || n == 0x7D { return true }
        return u.count >= 5 && u[1] == 0x5C && (u[2] | 32) == 0x72 && (u[3] | 32) == 0x74 && (u[4] | 32) == 0x66
    }
    if c == 0x5B, let n = after(1) { return n == 0x5B || n == 0x7B || n == 0x22 || n == 0x5D }
    return false
}

/// True if the sample reads as plain text in some encoding: hardly any
/// control characters or undecodable bytes (binary files such as images,
/// PDFs and archives are full of both whatever encoding they're decoded
/// with), and not markup or data: HTML, SVG and other XML, JSON, RTF.
private func looksLikePlainText(_ sample: [UInt8]) -> Bool {
    if sample.isEmpty { return false }
    // %PDF
    if byteAt(sample, 0) == 0x25 && byteAt(sample, 1) == 0x50 && byteAt(sample, 2) == 0x44 && byteAt(sample, 3) == 0x46 { return false }
    let enc = sniffEncoding(sample)
    let bom = detectBom(sample)
    // A character cut off at the end of the sample is not a sign of binary.
    let text = createDecoder(enc, false).decode(Array(sample[(bom?.skip ?? 0)...]))
    var bad = 0
    var length = 0
    for c in text.utf16 {
        length += 1
        // Tab, line feed, vertical tab, form feed, carriage return and the DOS end-of-file mark are fine.
        if (c < 32 && !(c >= 9 && c <= 13) && c != 26) || c == 0xFFFD { bad += 1 }
    }
    return Double(bad) <= Double(length) * 0.01 && !looksLikeMarkup(text.jsTrimmedStart)
}

/// What a file that isn't any book this app reads is told.
public let NOT_A_BOOK = "This file isn’t a book the app can open (EPUB, FB2, MOBI, AZW3 or TXT)."
let EMPTY_BOOK = "This book is empty: there’s no text or picture in it the app can show."

/// Convert a book: reads `ctx.src`, writes chunks and pictures to `ctx.sink`, returns its manifest.
/// Runs synchronously: call it off the main thread. `ctx.checkpoint` can throw CancelledError to stop it.
public func ingestBook(_ ctx: IngestContext, _ fileName: String) throws -> Manifest {
    let manifest = try convert(ctx, fileName)
    // A book of nothing (an empty spine, chapters that can't be found) is an error, not a blank book.
    if manifest.totalBlocks == 0 { throw BookError(EMPTY_BOOK) }
    return manifest
}

private func convert(_ ctx: IngestContext, _ fileName: String) throws -> Manifest {
    if isMobi(ctx.src) { return try ingestMobi(ctx) }
    let head = ctx.src.read(0, min(ctx.src.size, 4096))
    if isZip(head) {
        let zip = try ZipArchive.open(ctx.src)
        switch zipBook(zip) {
        case .epub: return try ingestEpub(ctx, zip)
        case .fb2Zip(let entry): return try ingestFb2(ctx, zip, entry)
        case nil: throw BookError("This archive has no EPUB or FB2 book inside.")
        }
    }
    if bookExtension(fileName) == "fb2" || looksLikeFb2(Array(head.prefix(1024))) { return try ingestFb2(ctx) }
    // Plain text only when it says it is, or reads as text: other files would become pages of garbage.
    if bookExtension(fileName) == "txt" || looksLikePlainText(head) { return try ingestTxt(ctx) }
    throw BookError(otherFile(head) ?? NOT_A_BOOK)
}

/// A clearer word for files people often mistake for books the app reads.
private func otherFile(_ head: [UInt8]) -> String? {
    let tag = latin1String(Array(head.prefix(8)))
    if tag.hasPrefix("%PDF") { return "This is a PDF, which the app can’t open. It reads EPUB, FB2, MOBI, AZW3 and TXT books." }
    if tag.hasPrefix("CONT") || (tag.count >= 7 && tag.dropFirst().prefix(6) == "DRMION") {
        return "This is a Kindle KFX book, which only Amazon’s apps can open."
    }
    return nil
}

private func looksLikeFb2(_ head: [UInt8]) -> Bool {
    // The bytes as Latin-1, zero bytes (of UTF-16) left out, searched for <FictionBook in any case.
    let needle = Array("<fictionbook".utf8)
    var chars = [UInt8]()
    chars.reserveCapacity(head.count)
    for b in head where b != 0 { chars.append(b >= 65 && b <= 90 ? b + 32 : b) }
    if chars.count < needle.count { return false }
    for i in 0...(chars.count - needle.count) where chars[i] == 0x3C {
        var k = 1
        while k < needle.count && chars[i + k] == needle[k] { k += 1 }
        if k == needle.count { return true }
    }
    return false
}

public func titleFromFileName(_ name: String) -> String {
    let t = withoutBookExtension(name).replacingOccurrences(of: "_", with: " ").jsTrimmed
    return t.isEmpty ? UNTITLED : t
}

private let GENERIC_FAILURE = "This book couldn’t be prepared. The file may be damaged or in a form this app can’t read."
private let NO_SPACE = "There isn’t enough free space on this phone to prepare this book."

private func isNoSpaceMessage(_ m: String) -> Bool {
    let l = m.lowercased()
    return m.contains("ENOSPC") || l.contains("no space left") || l.contains("not enough space") || l.contains("not enough free space")
        || l.contains("disk full") || l.contains("storage full")
}

/// The message an error carries, as JavaScript's `e.message` would give it.
func errorMessage(_ e: Error) -> String {
    if let b = e as? BookError { return b.message }
    if let f = e as? EngineFailure { return f.message }
    let ns = e as NSError
    if ns.domain == NSCocoaErrorDomain && ns.code == NSFileWriteOutOfSpaceError { return "ENOSPC: no space left on device" }
    if ns.domain == NSPOSIXErrorDomain && ns.code == Int(ENOSPC) { return "ENOSPC: no space left on device" }
    return ns.localizedDescription
}

/// The sentence to show when preparing a book failed. Problems with the book
/// itself (BookError) are already worded for people; anything else is an
/// internal message that would only confuse, so it becomes a plain explanation.
public func describeError(_ e: Error) -> String {
    if let b = e as? BookError { return b.message }
    return isNoSpaceMessage(errorMessage(e)) ? NO_SPACE : GENERIC_FAILURE
}

/// `describeError` for a message alone (an error saved as text).
public func describeErrorMessage(_ m: String) -> String {
    isNoSpaceMessage(m) ? NO_SPACE : GENERIC_FAILURE
}

/// Internal messages saved as the book's error by versions before describeError:
/// `/\b[A-Z]\w*Error\b|\bundefined\b|\bnull\b|\bNaN\b|is not a function|is not an object|Cannot read|Cannot convert|Maximum call stack|out of memory|Not a ZIP file|Bad local header|Unsupported compression method/`
private func isInternalMessage(_ m: String) -> Bool {
    for phrase in [
        "is not a function", "is not an object", "Cannot read", "Cannot convert", "Maximum call stack", "out of memory", "Not a ZIP file",
        "Bad local header", "Unsupported compression method",
    ] where m.contains(phrase) { return true }
    for w in asciiWords(m) {
        if w == "undefined" || w == "null" || w == "NaN" { return true }
        if w.count > 5, w.hasSuffix("Error"), let f = w.unicodeScalars.first, f >= "A" && f <= "Z" { return true }
    }
    return false
}

/// A saved error message, made readable if it's an internal one.
public func friendlyStoredError(_ message: String?) -> String? {
    guard let message, !message.isEmpty, isInternalMessage(message) else { return message }
    return describeErrorMessage(message)
}
