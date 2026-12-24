// The share sheet and the clipboard.
package com.aydinnasibli.phylla.platform

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

object Share {
    /** The FileProvider authority the manifest declares. */
    fun authority(context: Context) = "${context.packageName}.files"

    /** Share plain text (a quote). */
    fun text(context: Context, text: String, title: String? = null) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            if (title != null) putExtra(Intent.EXTRA_SUBJECT, title)
        }
        context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /**
     * Share text as a file (so it can be saved to Files, mailed, sent...),
     * written to cache/shared/. `textFallback: false`: only as a file, and
     * throws if it can't be shared as one (a backup sent as message text
     * can't be picked to be restored).
     */
    fun textFile(context: Context, fileName: String, text: String, mimeType: String = "text/markdown", textFallback: Boolean = true) {
        try {
            sendFile(context, writeShared(context, fileName, text), fileName, mimeType)
            return
        } catch (e: Exception) {
            if (!textFallback) throw e
        }
        text(context, text, fileName)
    }

    /** Write a file to share into cache/shared/ (blocking: call off the main thread for big ones). */
    fun writeShared(context: Context, fileName: String, text: String): Uri {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val f = File(dir, fileName)
        f.writeText(text, Charsets.UTF_8)
        return FileProvider.getUriForFile(context, authority(context), f)
    }

    /** Write a picture to share into cache/shared/, as a PNG (blocking: call off the main thread). */
    fun writePicture(context: Context, fileName: String, picture: Bitmap): Uri {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val f = File(dir, fileName)
        f.outputStream().use { check(picture.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        return FileProvider.getUriForFile(context, authority(context), f)
    }

    /** The share sheet for a file written by writeShared or writePicture. */
    fun sendFile(context: Context, uri: Uri, fileName: String, mimeType: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, fileName)
            clipData = ClipData.newRawUri(fileName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, fileName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

object Clipboard {
    fun copy(context: Context, text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(ClipData.newPlainText("Phylla", text))
    }
}
