package com.dynamicdroid.app

import android.os.Build
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs on the emulator: the island's real LayoutParams must never be allowed to play a window
 * move animation, which is what made the bar slide in from the top-left on a real phone.
 */
@RunWith(AndroidJUnit4::class)
class IslandWindowMotionTest {

    @Test fun layoutParamsNeverAnimateTheirMove() {
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            android.graphics.PixelFormat.TRANSLUCENT,
        )
        IslandWindowMotion.apply(lp)
        assertEquals("The island uses no window enter animation", 0, lp.windowAnimations)

        if (Build.VERSION.SDK_INT >= 34) {
            assertFalse("The window must not animate its move", lp.canPlayMoveAnimation())
        } else {
            val field = WindowManager.LayoutParams::class.java.getField("privateFlags")
            val flags = field.getInt(lp)
            assertTrue(
                "The hidden no-move flag must be set before Android 14",
                flags and IslandWindowMotion.PRIVATE_FLAG_NO_MOVE_ANIMATION != 0,
            )
        }

        // A later relayout (a card collapsing, a rotation) must not clear it.
        lp.width = 1080
        lp.height = 240
        IslandWindowMotion.apply(lp)
        if (Build.VERSION.SDK_INT >= 34) assertFalse(lp.canPlayMoveAnimation())
    }
}
