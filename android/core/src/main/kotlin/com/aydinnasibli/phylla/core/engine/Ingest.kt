// Entry point: figure out what kind of file this is and convert it.
package com.aydinnasibli.phylla.core.engine

/** File name endings of the books this app reads (".fb2.zip" before ".zip"). */
private val BOOK_EXTENSION = Regex("\\.(fb2\\.zip|epub|fb2|txt|mobi|azw3|azw|prc|zip)\\z", RegexOption.IGNORE_CASE)
private val KINDLE_EXTENSIONS = listOf("mobi", "azw3", "azw", "prc")

/** The book extension a file name ends with ("epub", "fb2.zip"...), in lower case; null if none. */
fun bookExtension(name: String): String? = BOOK_EXTENSION.find(name)?.groupValues?.get(1)?.lowercase()

fun isSupportedName(name: String): Boolean = bookExtension(name) != null

enum class SniffedFormat(val code: String) { EPUB("epub"), FB2("fb2"), FB2_ZIP("fb2.zip"), MOBI("mobi"), AZW3("azw3"), TXT("txt") }

/**
 * What kind of book the bytes are, for files that arrive without a usable
 * name (WhatsApp and Telegram often hand over "document" or a number).
 * Null when it isn't a book this app reads. Only the start of the file and,
 * for ZIPs, the central directory are read.
 */
fun sniffFormat(src: ByteSource): SniffedFormat? {
    if (src.size == 0L) return null
    if (isMobi(src)) return if (mobiVersion(src) >= 8) SniffedFormat.AZW3 else SniffedFormat.MOBI
    val head = src.read(0, minOf(src.size, 4096L).toInt())
    if (isZip(head)) {
        return try {
            zipBook(ZipArchive.open(src))?.format
        } catch (_: Exception) {
            // Cut short, its directory gone: the book its first entries say it is
            // (so it's told it's damaged, not that it isn't a book).
            cutZipBook(src)
        }
    }
    if (looksLikeFb2(head)) return SniffedFormat.FB2
    return if (looksLikePlainText(head)) SniffedFormat.TXT else null
}

/**
 * The name to keep a shared file under: its own when it already says what
 * the file is, otherwise with the recognised format's extension
 * ("document" -> "document.epub", "book.zip" -> "book.fb2.zip").
 */
fun bookFileName(name: String, format: SniffedFormat): String {
    val n = jsTrim(name).ifEmpty { UNTITLED }
    val ext = bookExtension(n)
    val kindle = format == SniffedFormat.MOBI || format == SniffedFormat.AZW3
    if (ext == format.code || (kindle && ext != null && ext in KINDLE_EXTENSIONS)) return n
    return BOOK_EXTENSION.replaceFirst(n, "") + "." + format.code
}

private fun isZip(head: ByteArray) =
    head.size >= 4 && head[0] == 0x50.toByte() && head[1] == 0x4b.toByte() && head[2] == 3.toByte() && head[3] == 4.toByte()

private class ZipBook(val format: SniffedFormat, val entry: ZipEntry? = null)

/** The book inside a ZIP: what ingestBook reads it as, and so what sniffFormat calls it. */
private fun zipBook(zip: ZipArchive): ZipBook? {
    val mime = zip.find("mimetype")
    var epubMime = false
    if (mime != null && mime.size < 100) {
        try {
            epubMime = jsTrim(latin1(zip.read(mime))) == "application/epub+zip"
        } catch (_: Exception) {
            // a damaged mimetype entry: the other checks decide
        }
    }
    if (epubMime || zip.find("META-INF/container.xml") != null || zip.entries.keys.any { it.lowercase().endsWith(".opf") }) {
        return ZipBook(SniffedFormat.EPUB)
    }
    val entry = zip.entries.values.firstOrNull { it.name.lowercase().endsWith(".fb2") }
    return if (entry != null) ZipBook(SniffedFormat.FB2_ZIP, entry) else null
}

/** What a ZIP cut short holds, from the entries it starts with (an EPUB starts with its mimetype). */
private fun cutZipBook(src: ByteSource): SniffedFormat? {
    for (e in leadingEntries(src)) {
        val name = e.name.lowercase()
        if (name == "mimetype") {
            if (e.method != 0 || e.compressedSize > 100) continue
            if (jsTrim(latin1(src.read(e.dataOffset, e.compressedSize.toInt()))) == "application/epub+zip") return SniffedFormat.EPUB
        } else if (name == "meta-inf/container.xml" || name.endsWith(".opf")) {
            return SniffedFormat.EPUB
        } else if (name.endsWith(".fb2")) {
            return SniffedFormat.FB2_ZIP
        }
    }
    return null
}

/** Mobipocket header version of the first record; 8 and up is KF8 (AZW3). */
private fun mobiVersion(src: ByteSource): Long {
    val first = src.read(78, 4)
    if (first.size < 4) return 0
    val h = src.read(be32(first, 0) + 16, 24)
    if (h.size < 24 || latin1(h, 0, 4) != "MOBI") return 0
    return be32(h, 20)
}

// Text that would show as raw code: a tag, declaration or comment ("<html",
// "<svg", "<?xml", "<!DOCTYPE"), a JSON object or array, an RTF document.
private val MARKUP = Regex("^(<[a-z!?]|\\{$JS_SPACE_CLASS*[\"}]|\\[$JS_SPACE_CLASS*[\\[{\"\\]]|\\{\\\\rtf)", RegexOption.IGNORE_CASE)

/**
 * True if the sample reads as plain text in some encoding: hardly any
 * control characters or undecodable bytes (binary files such as images,
 * PDFs and archives are full of both whatever encoding they're decoded
 * with), and not markup or data: HTML, SVG and other XML, JSON, RTF.
 */
private fun looksLikePlainText(sample: ByteArray): Boolean {
    if (sample.isEmpty()) return false
    if (sample.size >= 4 && latin1(sample, 0, 4) == "%PDF") return false
    val enc = sniffEncoding(sample)
    val bom = detectBom(sample)
    // A character cut off at the end of the sample is not a sign of binary.
    val text = createDecoder(enc).decode(sample.copyOfRange(bom?.skip ?: 0, sample.size))
    var bad = 0
    for (c in text) {
        val code = c.code
        // Tab, line feed, vertical tab, form feed, carriage return and the DOS end-of-file mark are fine.
        if ((code < 32 && code !in 9..13 && code != 26) || code == 0xfffd) bad++
    }
    return bad <= text.length * 0.01 && !MARKUP.containsMatchIn(jsTrimStart(text))
}

/** What a file that isn't any book this app reads is told. */
const val NOT_A_BOOK = "This file isn’t a book the app can open (EPUB, FB2, MOBI, AZW3 or TXT)."
private const val EMPTY_BOOK = "This book is empty: there’s no text or picture in it the app can show."

/** Convert a book. Runs on the caller's thread; throws BookError (worded for people), CancelledError, or other exceptions. */
fun ingestBook(ctx: IngestContext, fileName: String): Manifest {
    val manifest = convert(ctx, fileName)
    // A book of nothing (an empty spine, chapters that can't be found) is an error, not a blank book.
    if (manifest.totalBlocks == 0) throw BookError(EMPTY_BOOK)
    return manifest
}

private fun convert(ctx: IngestContext, fileName: String): Manifest {
    if (isMobi(ctx.src)) return ingestMobi(ctx)
    val head = ctx.src.read(0, minOf(ctx.src.size, 4096L).toInt())
    if (isZip(head)) {
        val zip = ZipArchive.open(ctx.src)
        val book = zipBook(zip)
        if (book?.format == SniffedFormat.EPUB) return ingestEpub(ctx, zip)
        if (book != null) return ingestFb2(ctx, zip, book.entry)
        throw BookError("This archive has no EPUB or FB2 book inside.")
    }
    if (bookExtension(fileName) == "fb2" || looksLikeFb2(head.copyOf(minOf(head.size, 1024)))) return ingestFb2(ctx)
    // Plain text only when it says it is, or reads as text: other files would become pages of garbage.
    if (bookExtension(fileName) == "txt" || looksLikePlainText(head)) return ingestTxt(ctx)
    throw BookError(otherFile(head) ?: NOT_A_BOOK)
}

/** A clearer word for files people often mistake for books the app reads. */
private fun otherFile(head: ByteArray): String? {
    val tag = latin1(head, 0, 8)
    if (tag.startsWith("%PDF")) return "This is a PDF, which the app can’t open. It reads EPUB, FB2, MOBI, AZW3 and TXT books."
    if (tag.startsWith("CONT") || (tag.length >= 7 && tag.substring(1, 7) == "DRMION")) return "This is a Kindle KFX book, which only Amazon’s apps can open."
    return null
}

private val FICTION_BOOK = Regex("<FictionBook", RegexOption.IGNORE_CASE)

private fun looksLikeFb2(head: ByteArray): Boolean {
    val sb = StringBuilder(head.size)
    for (b in head) if (b.toInt() != 0) sb.append((b.toInt() and 0xff).toChar())
    return FICTION_BOOK.containsMatchIn(sb)
}

private val UNDERSCORES = Regex("_+")

fun titleFromFileName(name: String): String =
    jsTrim(UNDERSCORES.replace(BOOK_EXTENSION.replaceFirst(name, ""), " ")).ifEmpty { UNTITLED }

private const val GENERIC_FAILURE = "This book couldn’t be prepared. The file may be damaged or in a form this app can’t read."
private const val NO_SPACE = "There isn’t enough free space on this phone to prepare this book."
private val NO_SPACE_RE = Regex("ENOSPC|no space left|not enough (free )?space|disk full|storage full", RegexOption.IGNORE_CASE)

/**
 * The sentence to show when preparing a book failed. Problems with the book
 * itself (BookError) are already worded for people; anything else is an
 * internal message ("NullPointerException", "Bad local header…") that would
 * only confuse, so it becomes a plain explanation.
 */
fun describeError(e: Throwable): String {
    if (e is BookError) return e.message ?: GENERIC_FAILURE
    val m = e.message ?: e.toString()
    return if (NO_SPACE_RE.containsMatchIn(m)) NO_SPACE else GENERIC_FAILURE
}

// Internal messages saved as the book's error by versions before describeError.
private val INTERNAL = Regex(
    "${JS_B}[A-Z][A-Za-z0-9_]*Error$JS_B|${JS_B}undefined$JS_B|${JS_B}null$JS_B|${JS_B}NaN$JS_B|is not a function|is not an object|Cannot read|" +
        "Cannot convert|Maximum call stack|out of memory|Not a ZIP file|Bad local header|Unsupported compression method",
)

/** A saved error message, made readable if it's an internal one. */
fun friendlyStoredError(message: String?): String? {
    if (message.isNullOrEmpty() || !INTERNAL.containsMatchIn(message)) return message
    return describeError(Exception(message))
}
