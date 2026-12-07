package com.dynamicdroid.app

import android.view.HapticFeedbackConstants
import android.view.View

/** Device implementation: maps the two plans onto platform constants. */
class ViewHaptics(private val view: View) : Haptics {
    override fun tick() {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    override fun firm() {
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }
}
