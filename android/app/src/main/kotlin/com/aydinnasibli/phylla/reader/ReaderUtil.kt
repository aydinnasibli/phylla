// Small pieces the reader's parts share.
package com.aydinnasibli.phylla.reader

import android.os.Handler
import android.os.Looper
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import com.aydinnasibli.phylla.core.reader.Cancellable
import com.aydinnasibli.phylla.core.reader.Scheduler

/** Runs the core's timers on the main thread. */
object MainScheduler : Scheduler {
    private val main = Handler(Looper.getMainLooper())

    override fun after(ms: Long, task: () -> Unit): Cancellable {
        val r = Runnable(task)
        main.postDelayed(r, ms)
        return Cancellable { main.removeCallbacks(r) }
    }
}

/** Touches here go no further (to the page under it). */
fun Modifier.blockTouches(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent().changes.forEach { it.consume() }
    }
}
