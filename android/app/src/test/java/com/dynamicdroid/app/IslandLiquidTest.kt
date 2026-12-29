package com.dynamicdroid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Liquid motion: the Apple-like spring times for opening and closing, the squash that gives the
 * shell its liquid edge, and the neck that pulls the gesture bar's card out of the bar.
 */
class IslandLiquidTest {

    /** Peak value and frames to rest of a 0 → 1 move on [timing]. */
    private fun move(timing: IslandLiquid.Timing): Pair<Float, Int> {
        val s = Spring.apple(0f, timing.responseS, timing.bounce, 0.0005f)
        s.target = 1f
        var peak = 0f
        var restAt = -1
        repeat(240) { i ->
            s.step(1f / 60f)
            peak = maxOf(peak, s.value)
            if (restAt < 0 && s.isAtRest) restAt = i + 1
        }
        return peak to restAt
    }

    @Test fun openingCarriesASmallBounceAndClosingIsQuickerAndFlatter() {
        val (openPeak, openFrames) = move(IslandLiquid.shape(true))
        val (closePeak, closeFrames) = move(IslandLiquid.shape(false))
        assertTrue("opening must overshoot a little, peak $openPeak", openPeak > 1.005f)
        assertTrue("opening must not wobble, peak $openPeak", openPeak < 1.04f)
        assertTrue("closing must land flat, peak $closePeak", closePeak <= 1.005f)
        assertTrue("closing must be quicker: $closeFrames vs $openFrames", closeFrames < openFrames)
        assertTrue("opening must settle inside 40 frames, took $openFrames", openFrames in 1..40)
        assertTrue("closing must settle inside 30 frames, took $closeFrames", closeFrames in 1..30)
    }

    @Test fun squashIsZeroAtRestBoundedAndScaleFree() {
        assertEquals(0f, IslandLiquid.squash(0f, 0f, 240f, 36f), 0f)
        val wider = IslandLiquid.squash(4000f, 200f, 240f, 36f)
        assertTrue("a fast widening shell squashes, got $wider", wider > 0f)
        assertTrue("the squash must stay subtle, got $wider", wider <= IslandLiquid.MAX_SQUASH)
        val taller = IslandLiquid.squash(-4000f, -200f, 240f, 36f)
        assertTrue("a shrinking shell thins the other way, got $taller", taller < 0f)
        // Ten times the size at the same speed: the same squash, so a tablet looks like a phone.
        assertEquals(wider, IslandLiquid.squash(40000f, 2000f, 2400f, 360f), 1e-5f)
        assertEquals(IslandLiquid.MAX_SQUASH, IslandLiquid.squash(1e9f, 0f, 240f, 36f), 0f)
        assertEquals(0f, IslandLiquid.squash(Float.NaN, 0f, 240f, 36f), 0f)
        assertEquals(0f, IslandLiquid.squash(10f, Float.POSITIVE_INFINITY, 240f, 36f), 0f)
    }

    @Test fun cornersTrailAFastChangeAndNeverPokeOutOfTheShape() {
        val radius = 10f
        assertEquals(radius, IslandLiquid.cornerRadius(radius, 36f, 0f), 0f)
        assertTrue("growing corners stay a touch squarer", IslandLiquid.cornerRadius(radius, 36f, 900f) < radius)
        assertTrue("shrinking corners round out first", IslandLiquid.cornerRadius(radius, 36f, -900f) > radius)
        // A capsule is already round: its corners can never grow past half the height.
        assertEquals(18f, IslandLiquid.cornerRadius(18f, 36f, -900f), 0f)
        for (speed in listOf(-1e6f, -5f, 0f, 5f, 1e6f, Float.NaN)) {
            val r = IslandLiquid.cornerRadius(40f, 20f, speed)
            assertTrue("radius $r must stay inside half the height at speed $speed", r in 0f..10.0001f)
        }
        assertEquals(0f, IslandLiquid.cornerRadius(10f, 0f, 5f), 0f)
    }

    @Test fun theNeckPeaksMidPullAndIsGoneWhenClosedOrOpen() {
        assertEquals(0f, IslandLiquid.bridge(0f), 0f)
        assertEquals(0f, IslandLiquid.bridge(1f), 0f)
        assertEquals(0f, IslandLiquid.bridge(-0.4f), 0f)
        assertEquals(0f, IslandLiquid.bridge(1.4f), 0f)
        val half = IslandLiquid.bridge(0.5f)
        assertEquals(1f, half, 1e-5f)
        assertTrue(IslandLiquid.bridge(0.3f) < half)
        assertTrue(IslandLiquid.bridge(0.8f) < half)
    }

    @Test fun contentEasingStartsSmoothlyAndEndsExactlyAtOne() {
        assertEquals(0f, IslandLiquid.ease(0f), 0f)
        assertEquals(1f, IslandLiquid.ease(1f), 0f)
        assertEquals(1f, IslandLiquid.ease(2f), 0f)
        assertEquals(0f, IslandLiquid.ease(-1f), 0f)
        // The start and the end are flat, so content never pops in or cuts off.
        assertTrue(IslandLiquid.ease(0.1f) < 0.1f)
        assertTrue(IslandLiquid.ease(0.9f) > 0.9f)
        var last = 0f
        for (i in 0..20) {
            val v = IslandLiquid.ease(i / 20f)
            assertTrue("easing must rise, got $v after $last", v >= last)
            last = v
        }
    }
}
