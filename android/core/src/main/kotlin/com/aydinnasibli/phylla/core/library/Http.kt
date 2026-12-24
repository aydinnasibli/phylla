// The network as the look-ups and the update check use it: one blocking GET
// at a time, cancellable from another thread. Callers run it off the main
// thread. Tests put a fake one in its place.
package com.aydinnasibli.phylla.core.library

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

class HttpResponse(val status: Int, val body: String)

/** Something a caller can stop (a closed card): requests check it and drop their connection when it fires. */
class Cancel {
    @Volatile
    var isCancelled = false
        private set
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun cancel() {
        if (isCancelled) return
        isCancelled = true
        for (l in listeners) runCatching(l)
    }

    /** Call `listener` when cancelled (at once if it already is); close the result to stop. */
    fun onCancel(listener: () -> Unit): AutoCloseable {
        listeners.add(listener)
        if (isCancelled) runCatching(listener)
        return AutoCloseable { listeners.remove(listener) }
    }
}

fun interface Http {
    /** GET `url`. Throws IOException when there's no answer (no connection, timed out, cancelled). */
    fun get(url: String, headers: Map<String, String>, timeoutMs: Int, cancel: Cancel?): HttpResponse
}

/** Http through HttpURLConnection. */
class UrlConnectionHttp : Http {
    override fun get(url: String, headers: Map<String, String>, timeoutMs: Int, cancel: Cancel?): HttpResponse {
        if (cancel?.isCancelled == true) throw IOException("Cancelled")
        val c = URL(url).openConnection() as HttpURLConnection
        val stop = cancel?.onCancel { c.disconnect() }
        try {
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.instanceFollowRedirects = true
            for ((k, v) in headers) c.setRequestProperty(k, v)
            val status = c.responseCode
            val stream = if (status >= 400) c.errorStream else c.inputStream
            val body = stream?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
            if (cancel?.isCancelled == true) throw IOException("Cancelled")
            return HttpResponse(status, body)
        } finally {
            stop?.close()
            c.disconnect()
        }
    }
}
