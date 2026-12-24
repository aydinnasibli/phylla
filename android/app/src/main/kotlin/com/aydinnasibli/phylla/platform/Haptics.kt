package com.aydinnasibli.phylla.platform

import android.view.HapticFeedbackConstants
import android.view.View

/** Light haptic ticks, through the view so the phone's own haptics setting applies. */
object Haptics {
    /** A tick, for picking an option. */
    fun select(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    /** A tap, for actions that change something. */
    fun light(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    /** A firmer bump: a long press that started something (selecting text). */
    fun heavy(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }
}
