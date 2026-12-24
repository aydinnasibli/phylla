// Files other apps hand over (the system picker, "Open with") as the core's
// IncomingFile: a name and size as the provider gives them, read as a stream.
package com.aydinnasibli.phylla.platform

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.aydinnasibli.phylla.core.library.IncomingFile
import java.io.File
import java.io.FileNotFoundException
import java.io.FilterInputStream
import java.io.InputStream

object ContentFiles {
    /**
     * Blocking (asks the provider): call off the main thread. `onBytes`
     * hears how much of the file has been read so far (it's copied into the
     * app, which takes a while for a big book).
     */
    fun incoming(context: Context, uri: Uri, onBytes: ((Long) -> Unit)? = null): IncomingFile {
        var name: String? = null
        var size: Long? = null
        if (uri.scheme == "content") {
            try {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val s = c.getColumnIndex(OpenableColumns.SIZE)
                        if (n >= 0 && !c.isNull(n)) name = c.getString(n)
                        if (s >= 0 && !c.isNull(s)) size = c.getLong(s)
                    }
                }
            } catch (_: Exception) {
                // a provider that won't say: the end of the URI names it
            }
        }
        val plain = if (uri.scheme == "file") uri.path?.let(::File) else null
        val shown = name ?: uri.lastPathSegment ?: "book"
        return IncomingFile(shown, size ?: plain?.length(), plain) {
            val input = context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())
            if (onBytes != null) CountingStream(input, onBytes) else input
        }
    }
}

/** Reports the bytes read, about every megabyte. */
private class CountingStream(input: InputStream, private val onBytes: (Long) -> Unit) : FilterInputStream(input) {
    private var read = 0L
    private var told = 0L

    private fun count(n: Int) {
        if (n <= 0) return
        read += n
        if (read - told >= 1 shl 20) {
            told = read
            onBytes(read)
        }
    }

    override fun read(): Int = super.read().also { if (it >= 0) count(1) }

    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also(::count)
}
