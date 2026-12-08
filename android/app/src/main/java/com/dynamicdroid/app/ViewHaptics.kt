package com.dynamicdroid.app

import android.view.HapticFeedbackConstants
import android.view.View

/** Device implementation: maps the two plans onto platform constants. */
class ViewHaptics(private val view: View) : Haptics {
    /** The settings screen's Haptics switch; on by default, so nothing changes until it is off. */
    private fun enabled() = IslandPreferences.readSettings(view.context).haptics

    override fun tick() {
        if (enabled()) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    override fun firm() {
        if (enabled()) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }
}
