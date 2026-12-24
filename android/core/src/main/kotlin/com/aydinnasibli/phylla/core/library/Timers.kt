// Saves made a little later (many changes, one write) and failed saves tried
// again, on one background thread.
package com.aydinnasibli.phylla.core.library

import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

class Timers : AutoCloseable {
    private val exec: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "phylla-timers").apply { isDaemon = true }
    }

    /** Run `task` in `ms` milliseconds; whatever it throws is dropped (it is a save that is tried again anyway). */
    fun after(ms: Long, task: () -> Unit): Future<*> = exec.schedule({
        try {
            task()
        } catch (_: Exception) {
            // see above
        }
    }, ms, TimeUnit.MILLISECONDS)

    override fun close() {
        exec.shutdownNow()
    }
}
