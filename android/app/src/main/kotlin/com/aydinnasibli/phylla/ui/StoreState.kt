// The core's stores as Compose state: read again on the main thread whenever
// the store says it changed (stores may change from background threads).
package com.aydinnasibli.phylla.ui

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.aydinnasibli.phylla.core.library.Store

private val main = Handler(Looper.getMainLooper())

/** `read()` now, and again after each change of `store` (and of `keys`). */
@Composable
fun <T> rememberStore(store: Store, vararg keys: Any?, read: () -> T): T {
    val reader = rememberUpdatedState(read)
    val state: MutableState<T> = remember(store, *keys) { mutableStateOf(read()) }
    DisposableEffect(store, *keys) {
        state.value = reader.value()
        var posted = false
        val refresh = Runnable {
            posted = false
            state.value = reader.value()
        }
        val sub = store.subscribe {
            // Many changes in a row (a conversion's progress) are read once.
            main.post {
                if (!posted) {
                    posted = true
                    main.post(refresh)
                }
            }
        }
        onDispose {
            sub.close()
            main.removeCallbacks(refresh)
        }
    }
    return state.value
}
