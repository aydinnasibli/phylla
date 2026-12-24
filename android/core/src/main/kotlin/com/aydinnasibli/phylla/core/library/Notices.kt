// What the data modules have to tell the person (a save that keeps failing, a
// book that needs its file again), said in one place rather than from inside
// the stores. The app shows them its own way (a dialog).
package com.aydinnasibli.phylla.core.library

data class Notice(val title: String, val message: String)

class Notices {
    private val waiting = ArrayList<Notice>()
    private var show: ((Notice) -> Unit)? = null

    fun notice(title: String, message: String) {
        val n = Notice(title, message)
        val handler = synchronized(this) {
            // Said before the app could show anything (while loading the library): kept until it can.
            show ?: run { waiting.add(n); return }
        }
        try {
            handler(n)
        } catch (_: Exception) {
            // telling is a courtesy; the data is what matters
        }
    }

    /** Show notices with `handler` (called on the thread that raised them); ones raised before are shown now. Null stops. */
    fun setHandler(handler: ((Notice) -> Unit)?) {
        val pending = synchronized(this) {
            show = handler
            if (handler == null) return
            waiting.toList().also { waiting.clear() }
        }
        for (n in pending) {
            try {
                handler!!(n)
            } catch (_: Exception) {
                // as above
            }
        }
    }
}
