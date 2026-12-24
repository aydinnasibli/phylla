// A definition or translation of selected text, in a sheet over the page.
package com.aydinnasibli.phylla.reader.sheets

import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.engine.normaliseLanguage
import com.aydinnasibli.phylla.core.library.Cancel
import com.aydinnasibli.phylla.core.library.Definition
import com.aydinnasibli.phylla.core.library.DefinitionSource
import com.aydinnasibli.phylla.core.library.LANGUAGES
import com.aydinnasibli.phylla.core.library.LookupError
import com.aydinnasibli.phylla.core.library.Sense
import com.aydinnasibli.phylla.core.library.Theme
import com.aydinnasibli.phylla.core.library.Translation
import com.aydinnasibli.phylla.core.library.cleanWord
import com.aydinnasibli.phylla.core.library.languageName
import com.aydinnasibli.phylla.core.library.translateTarget
import com.aydinnasibli.phylla.platform.Clipboard
import com.aydinnasibli.phylla.platform.Haptics
import com.aydinnasibli.phylla.reader.LookupKind
import com.aydinnasibli.phylla.reader.LookupRequest
import com.aydinnasibli.phylla.ui.Haptic
import com.aydinnasibli.phylla.ui.Icon
import com.aydinnasibli.phylla.ui.Sheet
import com.aydinnasibli.phylla.ui.Tap
import com.aydinnasibli.phylla.ui.hexColor
import com.aydinnasibli.phylla.ui.rememberStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LookupSheet(lookup: LookupRequest?, lang: String?, theme: Theme, onChange: (LookupRequest?) -> Unit) {
    val t = remember(theme) { ThemeColors(theme) }
    // What the sheet shows while it slides away: the lookup just closed.
    val last = remember { arrayOfNulls<LookupRequest>(1) }
    if (lookup != null) last[0] = lookup
    val shown = lookup ?: last[0]
    Sheet(visible = lookup != null, onClose = { onChange(null) }, colors = sheetColors(t)) {
        val l = shown
        if (l != null) {
            // A card per kind: an answer is never read as the other kind.
            key(l.kind, l.text) {
                LookupCard(l.kind, l.text, lang, theme, t, active = lookup != null, onBack = { onChange(null) }, onSwitch = { k -> onChange(l.copy(kind = k)) })
            }
        }
    }
}

private sealed interface LookupState {
    data object Loading : LookupState
    data class Done(val value: Any?) : LookupState
    data class Failed(val offline: Boolean) : LookupState
}

/** Who a definition is from, as credited under it. */
private fun sourceName(s: DefinitionSource) = when (s) {
    DefinitionSource.TDK -> "TDK Güncel Türkçe Sözlük"
    DefinitionSource.WIKTIONARY -> "Wiktionary"
    DefinitionSource.GOOGLE -> "Google Translate"
}

@Composable
private fun LookupCard(kind: LookupKind, text: String, lang: String?, theme: Theme, t: ThemeColors, active: Boolean, onBack: () -> Unit, onSwitch: (LookupKind) -> Unit) {
    val app = PhyllaApp.get()
    val settings = rememberStore(app.lib.settings) { app.lib.settings.get() }
    // Remembered per book language: English books into Turkish, Turkish books into English.
    val to = translateTarget(lang, settings.translateTargets, settings.translateTo, LocalConfiguration.current.locales[0].language.ifEmpty { "en" })
    var attempt by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<LookupState>(LookupState.Loading) }
    val context = LocalContext.current
    val view = LocalView.current

    DisposableEffect(kind, text, lang, to, attempt, active) {
        if (!active) return@DisposableEffect onDispose {}
        val cancel = Cancel()
        state = LookupState.Loading
        val job = app.scope.launch {
            val next = withContext(Dispatchers.IO) {
                try {
                    LookupState.Done(if (kind == LookupKind.DEFINE) app.lib.lookup.defineWord(text, lang, cancel) else app.lib.lookup.translateText(text, to, cancel))
                } catch (e: LookupError) {
                    LookupState.Failed(e.offline)
                } catch (_: Exception) {
                    LookupState.Failed(true)
                }
            }
            if (!cancel.isCancelled) state = next
        }
        onDispose {
            cancel.cancel()
            job.cancel()
        }
    }

    val accentTint = remember(theme) { hexColor(theme.accent + "22") }
    Column {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Tap(onBack, Modifier.size(32.dp), label = if (kind == LookupKind.DEFINE) "Close dictionary" else "Close translation") {
                Icon("close", 22.dp, t.text)
            }
            Text(if (kind == LookupKind.DEFINE) "Dictionary" else "Translation", color = t.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Tap(
                { onSwitch(if (kind == LookupKind.DEFINE) LookupKind.TRANSLATE else LookupKind.DEFINE) },
                Modifier.size(32.dp),
                label = if (kind == LookupKind.DEFINE) "Show translation" else "Show definition",
            ) { Icon(if (kind == LookupKind.DEFINE) "language-outline" else "book-outline", 22.dp, t.accent) }
        }
        if (kind == LookupKind.TRANSLATE) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (l in LANGUAGES) {
                    val on = l.code == to
                    Tap(
                        {
                            val from = normaliseLanguage(lang) ?: ""
                            setSettings { it.copy(translateTargets = it.translateTargets + (from to l.code)) }
                        },
                        Modifier
                            .border(1.dp, if (on) t.accent else t.border, RoundedCornerShape(14.dp))
                            .background(if (on) accentTint else Color.Transparent, RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                            .semantics { selected = on },
                        haptic = Haptic.SELECT,
                        label = "Translate into ${l.name}",
                    ) { Text(l.name, color = if (on) t.accent else t.text, fontSize = 13.sp) }
                }
            }
            Text(text, color = t.muted, fontSize = 14.sp, fontStyle = FontStyle.Italic, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 6.dp))
        }
        Column(
            Modifier
                .padding(horizontal = 8.dp)
                .heightIn(max = 340.dp)
                .verticalScroll(rememberScrollState())
                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
        ) {
            when (val s = state) {
                LookupState.Loading -> Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = t.muted, strokeWidth = 2.5.dp, modifier = Modifier.size(24.dp))
                }
                is LookupState.Failed -> Message(
                    t,
                    (if (kind == LookupKind.DEFINE) "Couldn’t reach the dictionary." else "Couldn’t translate right now.") + " " +
                        (if (s.offline) "Check the internet connection." else "The service didn’t answer; try again in a moment."),
                    "Try again",
                ) { attempt++ }
                is LookupState.Done -> if (kind == LookupKind.DEFINE) {
                    val def = s.value as? Definition
                    if (def == null) {
                        Message(t, "No dictionary entry for “$text”.", "Translate instead") { onSwitch(LookupKind.TRANSLATE) }
                    } else {
                        Text(
                            buildAnnotatedString {
                                append(def.word)
                                def.language?.let { withStyle(SpanStyle(color = t.muted, fontSize = 14.sp, fontWeight = FontWeight.Normal)) { append("  $it") } }
                            },
                            color = t.text,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                        // An inflected word looked up as its base word: what the form itself means.
                        def.gloss?.let { Text("“${cleanWord(text)}”: $it", color = t.muted, fontSize = 15.sp, fontStyle = FontStyle.Italic, modifier = Modifier.padding(bottom = 2.dp)) }
                        Senses(def.senses, t)
                        Source(t, "From ${sourceName(def.source)}")
                        def.english?.let { en ->
                            Text(
                                buildAnnotatedString {
                                    append("In English")
                                    if (en.word != def.word) withStyle(SpanStyle(color = t.muted, fontSize = 14.sp, fontWeight = FontWeight.Normal)) { append("  ${en.word}") }
                                },
                                color = t.text,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 18.dp),
                            )
                            Senses(en.senses, t)
                            Source(t, "From ${sourceName(en.source)}")
                        }
                    }
                } else {
                    val tr = s.value as? Translation
                    if (tr != null) {
                        SelectionContainer {
                            Text(tr.text, color = t.text, fontSize = 18.sp, lineHeight = 27.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                        if (tr.partial) Source(t, "Only the beginning was translated. Select less text to translate the rest.")
                        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            val from = languageName(tr.from)
                            Text(
                                if (from != null) "From $from · ${tr.source.label}" else tr.source.label,
                                color = t.muted,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Tap(
                                {
                                    Clipboard.copy(context, tr.text)
                                    Haptics.light(view)
                                },
                                Modifier.size(32.dp),
                                label = "Copy translation",
                            ) { Icon("copy-outline", 20.dp, t.muted) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Message(t: ThemeColors, text: String, button: String, onPress: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(text, color = t.muted, fontSize = 15.sp, textAlign = TextAlign.Center)
        Tap(
            onPress,
            Modifier
                .defaultMinSize(minHeight = 36.dp)
                .border(0.5.dp, t.border, RoundedCornerShape(16.dp))
                .padding(horizontal = 16.dp, vertical = 8.dp),
            label = button,
        ) { Text(button, color = t.accent, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun Source(t: ThemeColors, text: String) {
    Text(text, color = t.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp))
}

/** Numbered meanings, grouped by part of speech. */
@Composable
private fun Senses(senses: List<Sense>, t: ThemeColors) {
    for (s in senses) {
        Column(Modifier.padding(top = 10.dp)) {
            if (s.pos.isNotEmpty()) Text(s.pos.lowercase(), color = t.muted, fontSize = 13.sp, fontStyle = FontStyle.Italic, modifier = Modifier.padding(bottom = 4.dp))
            s.defs.forEachIndexed { j, d ->
                Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${j + 1}.", color = t.muted, fontSize = 15.sp, modifier = Modifier.defaultMinSize(minWidth = 18.dp))
                    Column(Modifier.weight(1f)) {
                        Text(d.text, color = t.text, fontSize = 16.sp, lineHeight = 22.sp)
                        d.example?.let { Text(it, color = t.muted, fontSize = 14.sp, fontStyle = FontStyle.Italic, modifier = Modifier.padding(top = 2.dp)) }
                    }
                }
            }
        }
    }
}
