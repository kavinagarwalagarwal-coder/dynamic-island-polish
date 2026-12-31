package com.dynamicdroid.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Named motion specs are pure arithmetic, checkable on the JVM without a phone. */
class MotionSpecsTest {

    @Test fun expandIsSoftBeatWithSmallBounce() {
        val s = MotionSpecs.expand
        assertEquals(0.36f, s.responseS, 0.001f)
        assertEquals(0.25f, s.bounce, 0.001f)
    }

    @Test fun collapseIsQuickAndFlat() {
        val s = MotionSpecs.collapse
        assertEquals(0.26f, s.responseS, 0.001f)
        assertEquals(0.02f, s.bounce, 0.001f)
    }

    @Test fun contentInTrailsTheShell() {
        val s = MotionSpecs.contentIn
        assertEquals(0.11f, s.responseS, 0.001f)
        assertEquals(0f, s.bounce, 0.001f)
    }

    @Test fun contentOutLeavesFirst() {
        val s = MotionSpecs.contentOut
        assertEquals(0.08f, s.responseS, 0.001f)
        assertEquals(0f, s.bounce, 0.001f)
    }

    @Test fun pressIsStiffAndLandsOnFirstFrame() {
        val s = MotionSpecs.press
        assertEquals(0.09f, s.responseS, 0.001f)
        assertEquals(0.62f, s.bounce, 0.001f)
    }

    @Test fun barFadeIsFastWithSmallBounce() {
        val s = MotionSpecs.barFade
        assertEquals(0.11f, s.responseS, 0.001f)
        assertEquals(0.18f, s.bounce, 0.001f)
    }

    @Test fun timingDerivesStiffnessAndDamping() {
        val s = MotionSpecs.expand
        val k = s.stiffness()
        val r = s.dampingRatio()
        // stiffness = (2 * PI / response)^2
        val expectedK = (2f * kotlin.math.PI.toFloat() / s.responseS) * (2f * kotlin.math.PI.toFloat() / s.responseS)
        assertEquals(expectedK, k, 0.1f)
        // damping = 1 - bounce, clamped
        assertEquals((1f - s.bounce).coerceIn(0.05f, 1f), r, 0.001f)
    }

    @Test fun timingClampsDampingToSafeRange() {
        // bounce 0.96 → damping 1-0.96 = 0.04, clamped up to 0.05
        val bouncy = MotionSpecs.Timing(0.3f, 0.96f)
        assertEquals(0.05f, bouncy.dampingRatio(), 0.001f)
        // bounce -0.5 → damping 1-(-0.5) = 1.5, clamped down to 1
        val flat = MotionSpecs.Timing(0.3f, -0.5f)
        assertEquals(1f, flat.dampingRatio(), 0.001f)
    }
}
