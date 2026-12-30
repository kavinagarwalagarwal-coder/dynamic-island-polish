package com.dynamicdroid.app

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Tap timing for the gesture bar: a single tap opens the card after the double-tap window, two
 * quick taps open the stack list at once, and neither action fires the other.
 */
class IslandBarTapTest {
    private val gap = IslandBarTap.DOUBLE_TAP_WINDOW_MS
    private val slop = IslandBarTap.DOUBLE_TAP_SLOP_DP

    @Test fun singleTapOpensTheCardAfterTheWindow() {
        val tap = IslandBarTap()
        val t = 1_000L
        assertEquals(IslandBarTap.Action.WAIT, tap.onTap(t, 100f, 200f, slop))
        // Inside the window the single tap has not fired yet: a second tap can still arrive.
        assertEquals(IslandBarTap.Action.NONE, tap.onTimeout(t + gap - 1))
        // The window has passed: the single tap opens the card.
        assertEquals(IslandBarTap.Action.CARD, tap.onTimeout(t + gap))
        // Nothing is left to fire.
        assertEquals(IslandBarTap.Action.NONE, tap.onTimeout(t + gap + 500))
    }

    @Test fun doubleTapOpensTheStackAtOnceAndNeverTheCard() {
        val tap = IslandBarTap()
        val t = 2_000L
        assertEquals(IslandBarTap.Action.WAIT, tap.onTap(t, 100f, 200f, slop))
        // Second tap inside the window: the stack opens straight away.
        assertEquals(IslandBarTap.Action.STACK, tap.onTap(t + 120, 108f, 205f, slop))
        // The waiting single tap is gone: waiting out the window must not open the card too.
        assertEquals(IslandBarTap.Action.NONE, tap.onTimeout(t + gap + 100))
        assertEquals(IslandBarTap.Action.NONE, tap.onTimeout(t + gap + 400))
    }

    @Test fun twoTapsTooFarApartInTimeAreTwoSingleTaps() {
        val tap = IslandBarTap()
        val t = 3_000L
        assertEquals(IslandBarTap.Action.WAIT, tap.onTap(t, 100f, 200f, slop))
        assertEquals(IslandBarTap.Action.CARD, tap.onTimeout(t + gap))
        // A tap after the window starts a new single tap, never the stack.
        assertEquals(IslandBarTap.Action.WAIT, tap.onTap(t + gap + 30, 100f, 200f, slop))
        assertEquals(IslandBarTap.Action.CARD, tap.onTimeout(t + 2 * gap + 30))
    }

    @Test fun twoTapsTooFarApartInSpaceAreNotADoubleTap() {
        val tap = IslandBarTap()
        val t = 4_000L
        assertEquals(IslandBarTap.Action.WAIT, tap.onTap(t, 100f, 200f, slop))
        // The second tap lands beyond the slop: it starts a new tap and never opens the stack.
        assertEquals(IslandBarTap.Action.WAIT, tap.onTap(t + 100, 100f + slop + 1f, 200f, slop))
        assertEquals(IslandBarTap.Action.CARD, tap.onTimeout(t + 100 + gap))
    }

    @Test fun aThirdTapStartsAFreshPair() {
        val tap = IslandBarTap()
        val t = 5_000L
        tap.onTap(t, 100f, 200f, slop)
        assertEquals(IslandBarTap.Action.STACK, tap.onTap(t + 100, 100f, 200f, slop))
        // The pair is done; the next tap waits for its own partner.
        assertEquals(IslandBarTap.Action.WAIT, tap.onTap(t + 200, 100f, 200f, slop))
        assertEquals(IslandBarTap.Action.CARD, tap.onTimeout(t + 200 + gap))
    }

    @Test fun aCancelledTapLeavesNothingBehind() {
        val tap = IslandBarTap()
        val t = 6_000L
        assertEquals(IslandBarTap.Action.WAIT, tap.onTap(t, 100f, 200f, slop))
        tap.reset()
        assertEquals(IslandBarTap.Action.NONE, tap.onTimeout(t + gap + 100))
    }
}
