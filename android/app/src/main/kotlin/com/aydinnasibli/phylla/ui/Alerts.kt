// Alerts: confirmations, problems, the crash note, as Material dialogs over
// whatever is on screen (sheets included). Callable from any thread and
// before the screen is up; they show one at a time, in order, once AlertHost
// (mounted at the app root) is drawn.
package com.aydinnasibli.phylla.ui

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlinx.coroutines.cancel

enum class ButtonStyle { DEFAULT, CANCEL, DESTRUCTIVE }

data class AlertButton(val text: String, val style: ButtonStyle = ButtonStyle.DEFAULT, val onPress: (() -> Unit)? = null)

private class AlertRequest(val title: String, val message: String?, val buttons: List<AlertButton>)

object Alerts {
    private val main = Handler(Looper.getMainLooper())
    private val queue = mutableStateListOf<AlertRequest>()

    /**
     * Buttons in the order given, left to right at the dialog's end (one:
     * the only button; two: the second is the main one; three: the first
     * stands apart), as Android's alerts place them. No buttons: an OK.
     */
    fun alert(title: String, message: String? = null, buttons: List<AlertButton> = listOf(AlertButton("OK"))) {
        val req = AlertRequest(title, message, buttons.ifEmpty { listOf(AlertButton("OK")) }.take(3))
        if (Looper.myLooper() == Looper.getMainLooper()) queue.add(req) else main.post { queue.add(req) }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    fun Host() {
        val req = queue.firstOrNull() ?: return
        val c = appColors()
        val cancel = req.buttons.firstOrNull { it.style == ButtonStyle.CANCEL }
        fun close(then: (() -> Unit)?) {
            queue.remove(req)
            then?.invoke()
        }
        AlertDialog(
            onDismissRequest = { close(cancel?.onPress) },
            containerColor = c.elevated,
            titleContentColor = c.text,
            textContentColor = c.secondary,
            title = { Text(req.title, style = MaterialTheme.typography.headlineSmall) },
            text = req.message?.takeIf { it.isNotEmpty() }?.let { m ->
                {
                    Text(m, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()))
                }
            },
            confirmButton = {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, androidx.compose.ui.Alignment.End)) {
                    req.buttons.forEachIndexed { i, b ->
                        val main = i == req.buttons.lastIndex && b.style != ButtonStyle.CANCEL
                        TextButton(onClick = { close(b.onPress) }) {
                            Text(
                                b.text,
                                color = if (b.style == ButtonStyle.DESTRUCTIVE) c.danger else c.text,
                                fontWeight = if (main || b.style == ButtonStyle.DESTRUCTIVE) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        }
                    }
                }
            },
        )
    }
}
