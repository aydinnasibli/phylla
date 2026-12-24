// "Open with": a book file tapped in WhatsApp, Telegram, Files, Gmail...
// arrives as a content:// (or file://) URI. The app adds the book (or finds it
// already on the shelf) and opens it in the reader. Here: what of that isn't
// the app's own navigation.
package com.aydinnasibli.phylla.core.library

import kotlinx.serialization.Serializable
import java.io.File

/** A file handed over by another app, rather than a link into this one. */
fun isSharedFileUrl(url: String): Boolean = url.startsWith("content://", ignoreCase = true) || url.startsWith("file://", ignoreCase = true)

@Serializable
private data class Launch(val url: String, val bookId: String)

/**
 * The book a file that started the app became, if this same file started it
 * before. Android keeps the intent that launched the app and gives it again
 * when the app, killed in the background, is brought back from recent apps,
 * by which time the app it came from may no longer let it be read. So the
 * book is opened as it is on the shelf, without reading the file again. (The
 * same goes for opening that very file again later: it is the same book.)
 */
class LaunchMemory(private val file: File) {
    /** The book `url` became when it last started the app, if that book is still on the shelf (`exists`). */
    fun launchedBefore(url: String, exists: (String) -> Boolean): String? {
        val last = readJson(file, Launch.serializer()) ?: return null
        return if (last.url == url && exists(last.bookId)) last.bookId else null
    }

    /** `url` started the app and became `bookId`. */
    fun remember(url: String, bookId: String) {
        saveJson(file, Launch.serializer(), Launch(url, bookId))
    }
}

/** What to tell the person when a shared file couldn't be opened as a book (title, message). */
fun sharedFileProblem(r: SharedFileResult): Notice? = when (r) {
    is SharedFileResult.Book -> null
    SharedFileResult.Unsupported -> Notice("This file isn’t a book the app can open", "Books can be EPUB, FB2, MOBI, AZW3 or TXT files.")
    is SharedFileResult.Failed -> when (r.reason) {
        FailReason.SPACE -> Notice("Not enough free space", "There isn’t enough free space on this phone for this book. Free some up, then open it again.")
        FailReason.OTHER -> Notice(
            "Couldn’t add this book",
            "Something went wrong while adding it. Try opening it again; if it keeps happening, Library → View → Crash log says what went wrong.",
        )
        FailReason.UNREADABLE -> Notice(
            "Couldn’t open this file",
            "The app it came from didn’t let this app read it. Save it to the phone (Files or Downloads) and open it from there.",
        )
    }
}
