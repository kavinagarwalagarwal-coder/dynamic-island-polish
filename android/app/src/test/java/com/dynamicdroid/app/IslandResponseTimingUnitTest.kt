package com.dynamicdroid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Timing values behind the gesture bar response (shape, content gate, bar fade, press). */
class IslandResponseTimingUnitTest {
    private fun framesTo(spring: Spring, from: Float, to: Float, seconds: Float, limit: Int = 120): Int {
        spring.snap(from)
        spring.target = to
        var frames = 0
        while (frames < limit) {
            spring.step(1f / 60f)
            frames++
            if (kotlin.math.abs(spring.value - to) <= 0.01f) return frames
        }
        return -1
    }

    @Test fun shapeSpringSettlesQuickly() {
        assertTrue("shape response must be snappy", IslandMotion.SHAPE_RESPONSE_S <= 0.32f)
        assertTrue(IslandMotion.SHAPE_DAMPING_RATIO in 0.7f..0.85f)
        val s = Spring(0f, IslandMotion.stiffnessFor(IslandMotion.SHAPE_RESPONSE_S),
            IslandMotion.SHAPE_DAMPING_RATIO, 0.002f)
        val frames = framesTo(s, 0f, 1f, 1f)
        assertTrue("shape should reach 99% within 15 frames, took $frames", frames in 1..15)
    }

    @Test fun contentGateIsShort() {
        assertTrue("content gate total must be at most 150 ms",
            IslandMotion.CONTENT_IN_DELAY_MS + IslandMotion.CONTENT_IN_MS <= 150f)
        assertTrue("content fade spring should be energetic", IslandMotion.CONTENT_IN_K >= 400f)
    }

    @Test fun barFadeInSettlesWithinFifteenFrames() {
        val s = Spring(0f, 520f, 0.82f, 0.002f)
        val inFrames = framesTo(s, 0f, 1f, 1f)
        val outFrames = framesTo(s, 1f, 0f, 1f)
        assertTrue("bar fade in took $inFrames frames", inFrames in 1..15)
        assertTrue("bar fade out took $outFrames frames", outFrames in 1..15)
    }

    @Test fun pressSnapChangesValueImmediately() {
        val press = Spring(1f, 760f, 0.62f, 0.0008f)
        press.snap(0.94f)
        assertEquals(0.94f, press.value, 0.0001f)
        assertTrue("snapped press should count as at rest", press.isAtRest)
    }
}
