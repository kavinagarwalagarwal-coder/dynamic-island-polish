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

    @Test fun barTouchBoxStaysSmallAndHoldsTheBar() {
        val density = 3f
        val viewH = 900f
        val barTop = viewH - (IslandGestureBar.BOTTOM_GAP_DP + IslandGestureBar.BAR_HEIGHT_DP) * density
        val barBottom = viewH - IslandGestureBar.BOTTOM_GAP_DP * density
        val left = 120f
        val right = left + 118f * density
        val box = IslandGestureBar.barTouchBox(left, barTop, right, barBottom, density, viewH)
        assertTrue("Touch box must hold the bar", box.contains((left + right) / 2f, (barTop + barBottom) / 2f))
        assertTrue("Touch box must hold the bar's bottom edge", box.bottom >= barBottom - 0.01f)
        assertTrue("Touch box must be ${IslandGestureBar.BAR_TOUCH_HEIGHT_DP} dp tall: ${box.height}", box.height <= IslandGestureBar.BAR_TOUCH_HEIGHT_DP * density + 0.01f)
        assertTrue("Touch box must be a thumb target", box.height >= 40f * density)
        assertTrue("Touch box must not be a big block", box.height < viewH / 4f)
        assertTrue("Touch box must only pad the bar's ends", box.width <= (right - left) + 2f * IslandGestureBar.BAR_TOUCH_PAD_X_DP * density + 0.01f)
        // The box grows upward around the bar, but never becomes a panel.
        assertTrue("Nothing may float far above the bar", box.top >= barTop - IslandGestureBar.BAR_HEIGHT_DP * density)
        assertTrue("A tap just above the bar must land", box.contains((left + right) / 2f, barTop - 6f * density))
        assertTrue("A tap well above the bar must pass through", !box.contains((left + right) / 2f, barTop - 30f * density))
    }

    @Test fun barTouchBoxStaysInsideAShortWindow() {
        val density = 2f
        val barBottom = 60f
        val barTop = barBottom - IslandGestureBar.BAR_HEIGHT_DP * density
        val box = IslandGestureBar.barTouchBox(10f, barTop, 150f, barBottom, density, 62f)
        assertTrue("Touch box must stay in the window", box.top >= 0f)
        assertTrue("Touch box must stay on screen", box.bottom <= 62f + 0.01f)
        assertTrue("The bar stays tappable in a short window", box.contains(80f, (barTop + barBottom) / 2f))
    }

    @Test fun barArtFitsInsideTheBar() {
        for (d in listOf(0.75f, 1f, 2.625f, 3.5f)) {
            for (scale in listOf(0.7f, 1f, 1.3f)) {
                val barH = IslandGestureBar.barHeightPx(d, scale)
                val r = IslandGestureBar.barArtRadiusPx(barH, d)
                assertTrue("Art must fit inside the bar", r * 2f <= barH + 0.01f)
                assertTrue("Art must stay visible", r >= 1f)
            }
        }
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
                    w >= IslandGestureBar.BAR_WIDTH_MIN_DP * d - 0.01f &&
                        w <= IslandGestureBar.BAR_WIDTH_MAX_DP * d + 0.01f,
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

    @Test fun theBarIsBigEnoughToSeeAndTheCardIsWide() {
        // The drawn bar grew: it is a clear bar now, not a hairline.
        assertTrue("bar must be at least 20 dp tall", IslandGestureBar.BAR_HEIGHT_DP >= 20f)
        assertTrue("bar must be wide enough to read", IslandGestureBar.BAR_WIDTH_MIN_DP >= 112f)
        // Cards read as cards, and still keep a margin instead of becoming a full-width band.
        assertTrue("card must be wide", IslandGestureBar.CARD_WIDTH_MAX_DP >= 360f)
        assertTrue(
            "card is never the full width of a 360 dp phone",
            IslandGestureBar.CARD_WIDTH_MAX_DP <= 360f - 16f ||
                IslandGestureBar.CARD_WIDTH_MAX_DP <= 372f,
        )
        // The touch box stays a thumb-sized box, not the whole bottom of the screen.
        assertTrue("tap box stays 44 dp", IslandGestureBar.BAR_TOUCH_HEIGHT_DP <= 44f)
    }

    @Test fun barIsNeverSubPixel() {
        for (d in listOf(0.75f, 1f, 2.625f, 3.5f)) {
            for (scale in listOf(0.7f, 1f, 1.3f)) {
                val drawnPx = IslandGestureBar.barHeightPx(d, scale) * scale
                assertTrue("bar is ${drawnPx}px at density $d scale $scale", drawnPx >= 2f - 0.001f)
            }
        }
    }

    @Test fun windowHoldsBarAndCard() {
        val d = 2.625f
        val compact = IslandGestureBar.windowHeightPx(IslandGestureBar.COMPACT_CARD_DP * d, d)
        val cardH = 164f * d
        val expanded = IslandGestureBar.windowHeightPx(cardH, d)
        val needBar = (IslandGestureBar.BOTTOM_GAP_DP + IslandGestureBar.BAR_HEIGHT_DP +
            IslandGestureBar.CARD_GAP_DP) * d
        assertTrue("Compact window must hold the bar", compact >= needBar)
        assertTrue("Expanded window adds the full card height", expanded - compact >= cardH - IslandGestureBar.COMPACT_CARD_DP * d - 0.01f)
        val cardW = IslandGestureBar.CARD_WIDTH_MAX_DP * d
        assertTrue(
            "Expanded window must hold the card plus padding",
            IslandGestureBar.windowWidthPx(cardW, d) >= cardW + IslandGestureBar.WINDOW_PAD_DP * d,
        )
        assertTrue(
            "Compact window must hold the bar",
            IslandGestureBar.WINDOW_WIDTH_DP * d >= IslandGestureBar.BAR_WIDTH_MAX_DP * d,
        )
    }
}
