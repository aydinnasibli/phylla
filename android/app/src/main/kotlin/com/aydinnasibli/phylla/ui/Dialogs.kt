// Action sheets and text prompts. Mount DialogHost() once (the app root);
// call Dialogs.showActions()/showPrompt() from anywhere on the main thread.
package com.aydinnasibli.phylla.ui

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min

data class Action(
    val label: String,
    val icon: String? = null,
    val destructive: Boolean = false,
    /** Shown with a check mark (toggles like what shelves a book is on); null: not a toggle. */
    val checked: Boolean? = null,
    val onPress: () -> Unit,
)

data class PromptOptions(
    val initial: String = "",
    val placeholder: String? = null,
    /** The button's label; "Save" if not given. */
    val confirm: String? = null,
    val multiline: Boolean = false,
    /** Saving an empty field is allowed (it clears the value); otherwise it does nothing. */
    val allowEmpty: Boolean = false,
    val onSubmit: (String) -> Unit,
)

sealed interface Dialog {
    val title: String?

    data class Actions(override val title: String?, val actions: List<Action>) : Dialog
    data class Prompt(override val title: String, val opts: PromptOptions) : Dialog
}

object Dialogs {
    var current by mutableStateOf<Dialog?>(null)
        private set

    /**
     * What the sheet shows: the open dialog, and once it's closed the one just
     * closed, so the sheet doesn't go blank while it animates away.
     */
    var shown by mutableStateOf<Dialog?>(null)
        private set

    private fun open(d: Dialog?) {
        current = d
        if (d != null) shown = d
    }

    fun showActions(title: String?, actions: List<Action>) = open(Dialog.Actions(title, actions))

    fun showPrompt(title: String, opts: PromptOptions) = open(Dialog.Prompt(title, opts))

    fun close() = open(null)
}

private val main = Handler(Looper.getMainLooper())

@Composable
fun DialogHost() {
    val c = appColors()
    val dialog = Dialogs.current
    val shown = Dialogs.shown
    val focus = LocalFocusManager.current
    var text by remember { mutableStateOf(TextFieldValue("")) }
    LaunchedEffect(dialog) {
        if (dialog is Dialog.Prompt) text = TextFieldValue(dialog.opts.initial, TextRange(dialog.opts.initial.length))
    }
    val close = {
        if (dialog is Dialog.Prompt) focus.clearFocus()
        Dialogs.close()
    }
    // Only the open dialog acts: a second tap while it closes does nothing.
    val submit = submit@{
        val d = Dialogs.current as? Dialog.Prompt ?: return@submit
        val value = text.text.trim()
        close()
        if (value.isNotEmpty() || d.opts.allowEmpty) d.opts.onSubmit(value)
    }
    val colors = SheetColors(c.elevated, c.text, c.border)
    val prompt = shown as? Dialog.Prompt
    // A phone on its side has little room above the keyboard: a one-line box gets its buttons beside it.
    val beside = LocalConfiguration.current.screenHeightDp < 500 && prompt != null && !prompt.opts.multiline
    Sheet(
        visible = dialog != null,
        onClose = close,
        colors = colors,
        title = shown?.title,
        position = if (shown is Dialog.Prompt) SheetPosition.TOP else SheetPosition.BOTTOM,
        scroll = true,
    ) {
        when (shown) {
            is Dialog.Actions -> for (a in shown.actions) ActionRow(a, c) {
                if (Dialogs.current == null) return@ActionRow
                close()
                // Let the sheet close before the action opens anything else.
                main.postDelayed({ a.onPress() }, SHEET_EXIT_MS + 10L)
            }
            is Dialog.Prompt -> {
                val req = remember(shown) { FocusRequester() }
                LaunchedEffect(shown) { if (dialog != null) req.requestFocus() }
                val field = @Composable { m: Modifier ->
                    Box(
                        m
                            .background(c.bg, RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        BasicTextField(
                            value = text,
                            onValueChange = { text = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(req)
                                .then(if (shown.opts.multiline) Modifier.height(86.dp) else Modifier),
                            textStyle = fieldStyle(c.text, 17.sp),
                            cursorBrush = SolidColor(c.text),
                            singleLine = !shown.opts.multiline,
                            keyboardOptions = KeyboardOptions(imeAction = if (shown.opts.multiline) ImeAction.Default else ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { submit() }),
                            decorationBox = { inner ->
                                if (text.text.isEmpty() && shown.opts.placeholder != null) {
                                    Text(shown.opts.placeholder, color = c.secondary, fontSize = 17.sp)
                                }
                                inner()
                            },
                        )
                    }
                }
                val buttons = @Composable { m: Modifier ->
                    Row(m, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DialogButton("Cancel", c.chip, c.text, FontWeight.SemiBold, if (beside) Modifier else Modifier.weight(1f), close)
                        DialogButton(shown.opts.confirm ?: "Save", c.accent, c.accentText, FontWeight.SemiBold, if (beside) Modifier else Modifier.weight(1f), submit)
                    }
                }
                if (beside) {
                    Row(Modifier.padding(horizontal = 20.dp).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        field(Modifier.weight(1f))
                        buttons(Modifier)
                    }
                } else {
                    Column(Modifier.padding(horizontal = 20.dp).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        field(Modifier.fillMaxWidth())
                        buttons(Modifier.fillMaxWidth())
                    }
                }
            }
            null -> Unit
        }
    }
}

@Composable
private fun DialogButton(label: String, bg: androidx.compose.ui.graphics.Color, fg: androidx.compose.ui.graphics.Color, weight: FontWeight, modifier: Modifier, onClick: () -> Unit) {
    Tap(onClick, modifier.background(bg, CircleShape).heightIn(min = 48.dp).padding(horizontal = 18.dp)) {
        Text(label, color = fg, fontSize = 17.sp, fontWeight = weight)
    }
}

@Composable
private fun ActionRow(a: Action, c: AppColors, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val color = if (a.destructive) c.danger else c.text
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .background(if (pressed) c.chip else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(source, null, role = if (a.checked != null) Role.Checkbox else Role.Button, onClick = onClick)
            .then(if (a.checked != null) Modifier.semantics { stateDescription = if (a.checked) "Checked" else "Not checked" } else Modifier)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (a.icon != null) Box(Modifier.width(32.dp)) { Icon(a.icon, 21.dp, color) }
        Text(a.label, color = color, fontSize = 17.sp, modifier = Modifier.weight(1f))
        if (a.checked == true) Icon("checkmark", 20.dp, c.text)
    }
}
