package com.dynamicdroid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandGestureBarTest {
    @Test fun swipeUpExpandsInsteadOfDismissing() {
        assertEquals(IslandGestureBar.Swipe.EXPAND, IslandGestureBar.swipe(3f, -60f, false))
    }

    @Test fun swipeDownCollapses() {
        assertEquals(IslandGestureBar.Swipe.COLLAPSE, IslandGestureBar.swipe(2f, 60f, false))
    }

    @Test fun sidewaysSwipesCycleBothWays() {
        assertEquals(IslandGestureBar.Swipe.CYCLE, IslandGestureBar.swipe(-60f, 5f, true))
        assertEquals(IslandGestureBar.Swipe.CYCLE, IslandGestureBar.swipe(60f, -5f, true))
    }

    @Test fun horizontalSwipeWithoutStackDoesNothing() {
        assertEquals(IslandGestureBar.Swipe.NONE, IslandGestureBar.swipe(60f, -28f, false))
    }

    @Test fun smallOrInvalidMotionDoesNothing() {
        assertEquals(IslandGestureBar.Swipe.NONE, IslandGestureBar.swipe(5f, -20f, true))
        assertEquals(IslandGestureBar.Swipe.NONE, IslandGestureBar.swipe(Float.NaN, -60f, true))
    }

    @Test fun introIsSkippedInGestureBarMode() {
        assertFalse("Gesture bar must not play the wake intro", IslandGestureBar.introAllowed(true))
        assertTrue("Other styles keep the wake intro", IslandGestureBar.introAllowed(false))
    }

    @Test fun navModeStaysStableAcrossInsetChanges() {
        val density = 2.625f
        // Gesture navigation reported: keyboard and bar insets must not flip the style.
        for (insetDp in listOf(0f, 12f, 24f, 48f, 96f)) {
            assertTrue(
                "Gesture mode must stay active at inset $insetDp dp",
                IslandGestureBar.isGestureNavigation(2, 2, insetDp * density, density),
            )
        }
        // Button navigation reported: insets must not flip it to the gesture bar either.
        for (insetDp in listOf(0f, 12f, 24f, 48f, 96f)) {
            assertFalse(
                "Button mode must stay button at inset $insetDp dp",
                IslandGestureBar.isGestureNavigation(0, 0, insetDp * density, density),
            )
        }
    }

    @Test fun handleTouchBoxClearsBottomGestureZone() {
        val density = 3f
        val viewH = 900f
        val barTop = viewH - (IslandGestureBar.BOTTOM_GAP_DP + IslandGestureBar.BAR_HEIGHT_DP) * density
        val hBottom = barTop - IslandGestureBar.HANDLE_GAP_DP * density
        val handleCenter = hBottom - IslandGestureBar.HANDLE_HEIGHT_DP * density / 2f
        val half = IslandGestureBar.HANDLE_TOUCH_DP * density / 2f
        val hitY = minOf(handleCenter, viewH - IslandGestureBar.GESTURE_ZONE_CLEAR_DP * density - half)
        val hitBottom = hitY + half
        assertTrue("Touch box must clear the gesture zone", hitBottom <= viewH - 48f * density + 0.01f)
        assertTrue("Touch box must stay 48 dp tall", hitBottom - (hitY - half) == 48f * density)
        assertTrue(
            "Handle must stay inside the touch box",
            handleCenter >= hitY - half && handleCenter <= hitY + half,
        )
    }

    @Test fun gestureModeWinsEvenWithZeroInset() {
        assertTrue(IslandGestureBar.isGestureNavigation(2, -1, 0f, 2.625f))
        assertTrue(IslandGestureBar.isGestureNavigation(2, 0, 0f, 3f))
        assertTrue(IslandGestureBar.isGestureNavigation(-1, 2, 0f, 2f))
    }

    @Test fun gestureHintOffStillUsesGestureBar() {
        // The gesture hint setting is off: the mode still says gesture, the inset is 0.
        assertTrue(IslandGestureBar.isGestureNavigation(2, 2, 0f, 2.625f))
        // The gesture hint is on: the measured inset is small (24 dp here).
        assertTrue(IslandGestureBar.isGestureNavigation(2, 2, 63f, 2.625f))
    }

    @Test fun threeButtonNavigationFallsBackToPill() {
        // A tall navigation bar (48 dp) is three-button navigation.
        assertFalse(IslandGestureBar.isGestureNavigation(0, 0, 126f, 2.625f))
        assertFalse(IslandGestureBar.isGestureNavigation(0, -1, 0f, 2.625f))
        assertFalse(IslandGestureBar.isGestureNavigation(-1, 0, 0f, 2.625f))
        assertFalse(IslandGestureBar.isGestureNavigation(-1, -1, 126f, 2.625f))
    }

    @Test fun unknownModeWithZeroInsetHonorsTheStyle() {
        // Nothing says which navigation mode is on, and the window consumed the inset.
        assertTrue(IslandGestureBar.isGestureNavigation(-1, -1, 0f, 2.625f))
    }

    @Test fun smallInsetWithUnreadableModeIsGestureNavigation() {
        assertTrue(IslandGestureBar.isGestureNavigation(-1, -1, 40f, 2f)) // 20 dp
        assertFalse(IslandGestureBar.isGestureNavigation(-1, -1, 96f, 2f)) // 48 dp
    }

    @Test fun barWidthStaysInRangeAcrossDensities() {
        for (d in listOf(0.75f, 1f, 2f, 2.625f, 3.5f)) {
            for (screenDp in listOf(320f, 360f, 411f, 480f, 600f)) {
                val w = IslandGestureBar.barWidthPx(screenDp * d, 160f * d, d)
                assertTrue(
                    "width ${w / d} dp at density $d screen $screenDp dp",
                    w >= 108f * d - 0.01f && w <= 128f * d + 0.01f,
                )
            }
        }
    }

    @Test fun narrowWindowClampsBarInside() {
        val d = 2f
        val w = IslandGestureBar.barWidthPx(411f * d, 120f * d, d)
        assertTrue("Bar must fit inside the window", w <= 112f * d + 0.01f)
        assertTrue("Bar must keep a positive width", w > 0f)
    }

    @Test fun barIsNeverSubPixel() {
        for (d in listOf(0.75f, 1f, 2.625f, 3.5f)) {
            for (scale in listOf(0.7f, 1f, 1.3f)) {
                val drawnPx = IslandGestureBar.barHeightPx(d, scale) * scale
                assertTrue("bar is ${drawnPx}px at density $d scale $scale", drawnPx >= 2f - 0.001f)
            }
        }
    }

    @Test fun windowHoldsBarHandleAndCard() {
        val d = 2.625f
        val compact = IslandGestureBar.windowHeightPx(IslandGestureBar.COMPACT_CARD_DP * d, d)
        val cardH = 164f * d
        val expanded = IslandGestureBar.windowHeightPx(cardH, d)
        val needBarAndHandle = (IslandGestureBar.BOTTOM_GAP_DP + IslandGestureBar.BAR_HEIGHT_DP +
            IslandGestureBar.HANDLE_GAP_DP + IslandGestureBar.HANDLE_HEIGHT_DP) * d
        assertTrue("Compact window must hold the bar and handle", compact >= needBarAndHandle)
        assertTrue("Expanded window adds the full card height", expanded - compact >= cardH - IslandGestureBar.COMPACT_CARD_DP * d - 0.01f)
        val cardW = 320f * d
        assertTrue(
            "Expanded window must hold the card plus padding",
            IslandGestureBar.windowWidthPx(cardW, d) >= cardW + IslandGestureBar.WINDOW_PAD_DP * d,
        )
        assertTrue(
            "Compact window must hold the bar",
            IslandGestureBar.WINDOW_WIDTH_DP * d >= 128f * d,
        )
    }
}
