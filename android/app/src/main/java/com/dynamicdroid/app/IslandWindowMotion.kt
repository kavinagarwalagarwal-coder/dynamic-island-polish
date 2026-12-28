package com.dynamicdroid.app

import android.os.Build
import android.view.WindowManager

/**
 * Keeps the island window still when its bounds change.
 *
 * Android 12 and later animate a window that moves: `WindowState.handleWindowMovedIfNeeded()`
 * asks `canPlayMoveAnimation()`, then calls `startMoveAnimation(left, top)` (frameworks/base).
 * The island window is re-laid out at the end of every card animation and whenever it re-attaches,
 * so the platform could slide the whole bar in from the last frame it knew. On a real phone that
 * last frame is the top-left corner, which is the "the whole bar moves in from the left top"
 * report, seen about three seconds after a card is collapsed.
 *
 * Android 14 exposes `setCanPlayMoveAnimation(false)`. Older versions keep the same switch in the
 * hidden `PRIVATE_FLAG_NO_MOVE_ANIMATION` private flag; it is set by reflection and its failure is
 * ignored. A window enter animation is disabled too, so a re-attached window never fades or slides
 * in from a corner. The island's own springs draw every visible movement.
 */
internal object IslandWindowMotion {

    /** First Android version with the public switch. */
    const val PUBLIC_API = 34

    /** `WindowManager.LayoutParams.PRIVATE_FLAG_NO_MOVE_ANIMATION` in AOSP. */
    const val PRIVATE_FLAG_NO_MOVE_ANIMATION = 0x00000040

    /** True when the public API can turn the platform's move animation off. */
    fun hasPublicSwitch(sdk: Int): Boolean = sdk >= PUBLIC_API

    /** The island never plays a window enter or move animation. */
    fun apply(lp: WindowManager.LayoutParams, sdk: Int = Build.VERSION.SDK_INT) {
        // No style resource: the window appears exactly where the island draws it.
        lp.windowAnimations = 0
        if (hasPublicSwitch(sdk)) {
            if (Build.VERSION.SDK_INT >= PUBLIC_API) lp.setCanPlayMoveAnimation(false)
        } else {
            setNoMoveFlag(lp)
        }
    }

    private fun setNoMoveFlag(lp: WindowManager.LayoutParams) {
        runCatching {
            val field = WindowManager.LayoutParams::class.java.getField("privateFlags")
            val flags = field.getInt(lp)
            if (flags and PRIVATE_FLAG_NO_MOVE_ANIMATION == 0) {
                field.setInt(lp, flags or PRIVATE_FLAG_NO_MOVE_ANIMATION)
            }
        }
    }
}
