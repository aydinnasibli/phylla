// What the reader asks of the phone's window: its bars out of the way while
// reading, the screen kept on, and the rotation lock.
package com.aydinnasibli.phylla.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.WindowManager
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.aydinnasibli.phylla.core.library.Rotation
import com.aydinnasibli.phylla.core.library.ScreenAwake
import kotlinx.coroutines.delay

private fun Context.activity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/**
 * The status and navigation bars are out of the way while reading and come
 * back with the menu (a swipe from the edge shows them for a moment; the back
 * gesture still works). Light icons on a dark page, dark ones on a light page.
 */
@Composable
fun SystemBars(shown: Boolean, dark: Boolean) {
    val activity = LocalContext.current.activity() ?: return
    val view = LocalView.current
    DisposableEffect(activity) {
        val c = WindowCompat.getInsetsController(activity.window, view)
        val behavior = c.systemBarsBehavior
        onDispose {
            // As the phone's mode is now: it may have changed while reading.
            val night = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            c.isAppearanceLightStatusBars = !night
            c.isAppearanceLightNavigationBars = !night
            c.systemBarsBehavior = behavior
            c.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(activity, shown, dark) {
        val c = WindowCompat.getInsetsController(activity.window, view)
        c.isAppearanceLightStatusBars = !dark
        c.isAppearanceLightNavigationBars = !dark
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (shown) c.show(WindowInsetsCompat.Type.systemBars()) else c.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {}
    }
}

/** Milliseconds the screen stays on after activity; 0 = always, null = never (the phone's own timeout). */
fun awakeMs(setting: ScreenAwake): Long? = when (setting) {
    ScreenAwake.SYSTEM -> null
    ScreenAwake.ALWAYS -> 0
    else -> setting.code.toLongOrNull()?.takeIf { it > 0 }?.let { it * 60_000 } ?: 0
}

/**
 * Keeps the screen on while reading: always, or until some minutes pass
 * without a page turn (or any other activity), or not at all. `activity`
 * changes whenever the reader does something; `hold` keeps the screen on
 * regardless (auto reading).
 */
@Composable
fun ScreenAwake(setting: ScreenAwake, activity: Any, hold: Boolean) {
    val window = LocalContext.current.activity()?.window ?: return
    val ms = awakeMs(setting)
    LaunchedEffect(ms, activity, hold) {
        if (ms == null && !hold) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            return@LaunchedEffect
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (ms == null || ms == 0L || hold) return@LaunchedEffect
        delay(ms)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    // Leaving the book: back to the phone's timeout.
    DisposableEffect(window) {
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}

/** The rotation lock while reading; free rotation again when leaving the book. */
@Composable
fun RotationLock(rotation: Rotation) {
    val activity = LocalContext.current.activity() ?: return
    DisposableEffect(activity, rotation) {
        activity.requestedOrientation = when (rotation) {
            Rotation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            Rotation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            Rotation.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        onDispose { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
}
