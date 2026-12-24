package com.aydinnasibli.phylla.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aydinnasibli.phylla.PhyllaApp
import com.aydinnasibli.phylla.core.library.UpdateState
import com.aydinnasibli.phylla.core.reader.formatBytes
import kotlin.math.roundToInt

/**
 * "New version available" bar at the top of the library, also shown on the
 * error screen. Its buttons are 44 points tall. (Checks run at launch and
 * when the app comes back to the front: see MainActivity.)
 */
@Composable
fun UpdateBanner(modifier: Modifier = Modifier.padding(start = WALL, end = WALL, bottom = 12.dp)) {
    val c = appColors()
    val updater = PhyllaApp.get().updater
    val s = updater.state
    if (s is UpdateState.Idle) return
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier.background(c.card, shape).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (s) {
            // Only a check asked for from the menu shows this.
            UpdateState.Checking -> {
                CircularProgressIndicator(color = c.text, strokeWidth = 2.5.dp, modifier = Modifier.padding(2.dp).defaultMinSize(20.dp, 20.dp))
                Text("Checking for updates…", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            }
            is UpdateState.Error -> {
                Icon("alert-circle-outline", 22.dp, c.danger)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Update failed", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text(s.message, color = c.secondary, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Tap(updater::dismissError, Modifier.defaultMinSize(44.dp, 44.dp)) {
                    Text("OK", color = c.text, fontWeight = FontWeight.SemiBold)
                }
            }
            else -> {
                val update = when (s) {
                    is UpdateState.Available -> s.update
                    is UpdateState.Downloading -> s.update
                    is UpdateState.Installing -> s.update
                    else -> return@Row
                }
                Icon("cloud-download-outline", 24.dp, c.text)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    val title = when (s) {
                        is UpdateState.Downloading -> "Downloading… ${(s.progress * 100).roundToInt()}%"
                        is UpdateState.Installing -> "Opening installer…"
                        else -> "New version available"
                    }
                    Text(title, color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    when {
                        s is UpdateState.Downloading -> ProgressBar(s.progress, c.text, c.border, Modifier.padding(top = 4.dp), height = 4.dp)
                        s is UpdateState.Available && s.tried -> Text(
                            "Not installed yet. If Android asked, tap Settings, allow installing from this app, then go back and tap Update again.",
                            color = c.secondary,
                            fontSize = 15.sp,
                        )
                        else -> {
                            val notes = update.notes.split("\n").first()
                            Text(
                                "Version 1.0.${update.build} (${formatBytes(update.size)})" + if (update.notes.isNotEmpty()) ". $notes" else "",
                                color = c.secondary,
                                fontSize = 15.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (s is UpdateState.Available) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Tap({ updater.install(update) }, Modifier.defaultMinSize(44.dp, 44.dp), label = "Update") {
                            Box(Modifier.background(c.accent, CircleShape).padding(horizontal = 18.dp, vertical = 9.dp)) {
                                Text("Update", color = c.accentText, fontWeight = FontWeight.Bold)
                            }
                        }
                        Tap(updater::snooze, Modifier.defaultMinSize(44.dp, 44.dp), label = "Not now") {
                            Text("Not now", color = c.secondary, fontSize = 15.sp)
                        }
                    }
                }
            }
        }
    }
}
