package com.aydinnasibli.phylla.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.library.UpdateState
import com.aydinnasibli.phylla.update.CheckResult
import kotlin.math.min
import kotlinx.coroutines.launch

data class ErrorAction(val label: String, val primary: Boolean = false, val onPress: () -> Unit)

/**
 * Friendly full-screen error with a few ways out. `offerUpdate`: also offer to
 * look for a newer version, so a build that keeps failing can still be replaced.
 */
@Composable
fun ErrorScreen(title: String, message: String? = null, actions: List<ErrorAction>, offerUpdate: Boolean = false) {
    val c = appColors()
    val updater = PhyllaApp.get().updater
    val canUpdate = offerUpdate && updater.canSelfUpdate
    var latest by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val insets = safeInsets()
    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .verticalScroll(rememberScrollState())
            .padding(insets)
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Icon("alert-circle-outline", 52.dp, c.secondary)
        Text(title, color = c.text, fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        if (!message.isNullOrEmpty()) {
            Text(message, color = c.secondary, fontSize = 16.sp, lineHeight = 22.sp, textAlign = TextAlign.Center, maxLines = 6, overflow = TextOverflow.Ellipsis)
        }
        if (canUpdate) UpdateBanner(Modifier.fillMaxWidth().padding(top = 12.dp))
        Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (a in actions) {
                Tap(a.onPress, Modifier.fillMaxWidth().background(if (a.primary) c.accent else c.chip, CircleShape).heightIn(min = 54.dp)) {
                    Text(a.label, color = if (a.primary) c.accentText else c.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
            val s = updater.state
            if (canUpdate && (s is UpdateState.Idle || s is UpdateState.Error)) {
                Tap(
                    {
                        latest = false
                        scope.launch { latest = updater.check(manual = true) == CheckResult.NONE }
                    },
                    Modifier.fillMaxWidth().background(c.chip, CircleShape).heightIn(min = 54.dp),
                ) {
                    Text("Check for updates", color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (canUpdate && latest && updater.state is UpdateState.Idle) {
            Text("This is the latest version (1.0.${updater.build}).", color = c.secondary, fontSize = 14.sp, textAlign = TextAlign.Center)
        }
    }
}
