// A button that answers the finger: it dims and shrinks a little while held
// (wide rows get Material's ripple instead), and can give a light haptic
// tick. Use it for every control; plain clickable is for areas like the page itself.
package com.aydinnasibli.phylla.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.aydinnasibli.phylla.platform.Haptics

enum class Feedback(val opacity: Float, val scale: Float) {
    /** Buttons, chips, swatches. */
    SCALE(0.7f, 0.94f),
    /** Big cards, covers. */
    CARD(0.85f, 0.97f),
    /** Wide rows: a ripple, no dimming. */
    DIM(1f, 1f),
}

enum class Haptic { SELECT, LIGHT }

/** The press feedback and haptics of Tap, as a modifier (for rows laid out by their caller). */
@Composable
fun Modifier.tap(
    onClick: () -> Unit,
    feedback: Feedback = Feedback.SCALE,
    haptic: Haptic? = null,
    enabled: Boolean = true,
    label: String? = null,
    role: Role = Role.Button,
    onLongClick: (() -> Unit)? = null,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val p by animateFloatAsState(if (pressed) 1f else 0f, tween(if (pressed) 70 else 160), label = "tap")
    val view = LocalView.current
    val click = {
        when (haptic) {
            Haptic.SELECT -> Haptics.select(view)
            Haptic.LIGHT -> Haptics.light(view)
            null -> Unit
        }
        onClick()
    }
    val indication = if (feedback == Feedback.DIM) ripple() else null
    val base = this
        .graphicsLayer {
            alpha = 1f - (1f - feedback.opacity) * p
            val s = 1f - (1f - feedback.scale) * p
            scaleX = s
            scaleY = s
            // Dimmed as one picture, a book would lose the ribbon that hangs out of it.
            if (feedback == Feedback.CARD) compositingStrategy = CompositingStrategy.ModulateAlpha
        }
        .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
    return if (onLongClick != null) {
        base.combinedClickable(interactionSource = source, indication = indication, enabled = enabled, role = role, onLongClick = onLongClick, onClick = click)
    } else {
        base.clickable(interactionSource = source, indication = indication, enabled = enabled, role = role, onClick = click)
    }
}

@Composable
fun Tap(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    feedback: Feedback = Feedback.SCALE,
    haptic: Haptic? = null,
    enabled: Boolean = true,
    label: String? = null,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable () -> Unit,
) {
    Box(modifier.tap(onClick, feedback, haptic, enabled, label), contentAlignment = contentAlignment) { content() }
}
