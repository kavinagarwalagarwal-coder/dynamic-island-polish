package com.dynamicdroid.app

import kotlin.math.min
import kotlin.math.sqrt

/**
 * Apple Dynamic Island sizes and springs, shared with Sources/IslandUI.
 *
 * Sizes are Apple's published points on the 393 x 852 class: a 126 x 37 pill
 * around the sensor at rest, 230 x 36.67 compact (250 on the wider class) with
 * 52.33 (62.33) leading and trailing slots, a 36.67 minimal circle, and
 * 371 x 84-160 expanded at a 44 point corner radius.
 *
 * No state may grow into the status bar's corner zones. Apple's compact pill
 * leaves 81.5 points to each side on the 393 point class, which is where the
 * clock and the battery/signal cluster sit; that margin is the island's ceiling
 * here too, so the native glyphs are never covered.
 *
 * SwiftUI uses `interpolatingSpring(stiffness:damping:)`; the Canvas stepper
 * uses dampingRatio = damping / (2 * sqrt(stiffness)). Stiffness here is
 * (2 * PI / response)^2, so a response maps straight onto Apple's timing.
 */
object IslandMotion {
    // Sizes, in Apple's points (dp on Android).
    const val IDLE_WIDTH_DP = 126f
    const val IDLE_HEIGHT_DP = 37f
    const val COMPACT_WIDTH_DP = 230f
    const val COMPACT_WIDE_WIDTH_DP = 250f
    const val COMPACT_HEIGHT_DP = 36.67f
    const val COMPACT_SLOT_WIDTH_DP = 52.33f
    const val COMPACT_SLOT_WIDE_WIDTH_DP = 62.33f

    const val MINIMAL_SIZE_DP = 36.67f
    const val MINIMAL_GAP_DP = 6f
    /** Compact pill while a second activity sits beside it in minimal. */
    const val MINIMAL_PILL_WIDTH_DP = 160f
    /** Limited width: Apple renders compact and minimal into a 28 pt circle. */
    const val LIMITED_SIZE_DP = 28f
    /** One pill plus at most two detached activities. */
    const val MAX_DETACHED = 2
    const val MAX_ACTIVITIES = 3
    /**
     * The open card's width: Apple's 371 pt plus a little, so a card reads wide on today's
     * phones instead of thin, and still leaves a margin at both sides.
     */
    const val EXPANDED_WIDTH_DP = 380f

    /**
     * iPhone 18 Pro class: three activities render at limited width (28 pt) automatically.
     * Gated on the display class so normal phones keep their 36.67 pt circles.
     */
    const val LARGE_CLASS_DP = 430f
    /** Below this landscape height Apple drops compact/minimal to the 28 pt circle. */
    const val HEIGHT_CONSTRAINED_DP = 380f
    /** Extra top offset in landscape: iOS sits below the status row, not on it. */
    const val LANDSCAPE_HEADROOM_DP = 12f

    const val EXPANDED_RADIUS_DP = 44f
    /** Inner margin of every expanded card: one grid with 16 dp side padding. */
    const val EXPANDED_MARGIN_DP = 16f
    const val EXPANDED_MIN_HEIGHT_DP = 104f

    /** Timer card with a button row (+1 min / Pause / Stop): Apple grows the island for actions. */
    const val EXPANDED_TALL_HEIGHT_DP = 190f

    /** Call card with accept/decline beneath the name. */
    const val EXPANDED_CALL_HEIGHT_DP = 168f
    const val EXPANDED_MAX_HEIGHT_DP = 192f

    /**
     * Each side of an expanded card keeps only this margin. Compact and idle cards stay inside
     * the clock/battery glyph zone (82 pt each side); an open card is tall and covers that row, so
     * it may use nearly the whole screen like iOS does.
     */
    const val EXPANDED_SIDE_MARGIN_DP = 8f
    /** Concentric content corners: outer radius minus the content margin. */
    const val INNER_RADIUS_DP = EXPANDED_RADIUS_DP - EXPANDED_MARGIN_DP

    /** Status bar glyph zone on each side; the island never enters it. */
    const val GLYPH_SIDE_MARGIN_DP = 82f

    /**
     * The calm shape spring: the rest spring once a shape lands, and between gestures. Every shape
     * change runs on one clock ([shapeSprings]), so a card that opens and the pill it falls back to
     * look like the same object. A change uses [IslandLiquid]'s direction timings on that clock.
     */
    const val SHAPE_RESPONSE_S = 0.30f
    const val SHAPE_DAMPING_RATIO = 0.78f

    // Per-direction tuning, kept for the spring regression tests. The island's own open and close
    // timings live in IslandLiquid (open 0.36 s / 0.22 bounce, close 0.26 s / 0.02 bounce).
    const val EXPAND_RESPONSE_S = 0.45f
    // 0.68 gives the ~5% single bounce the device traces show at 0.72 as 3.2%.
    const val EXPAND_DAMPING_RATIO = 0.68f
    const val COLLAPSE_RESPONSE_S = 0.35f
    const val COLLAPSE_DAMPING_RATIO = 1f

    /** Content trails the shell: out first, then in 150 ms after a 60 ms beat. */
    const val CONTENT_OUT_MS = 80f
    const val CONTENT_IN_DELAY_MS = 25L
    const val CONTENT_IN_MS = 110f

    /** Legacy neutral stiffness, still used between gestures and after the intro. */
    const val DROP_K = 170f
    const val DROP_DAMPING_RATIO = 0.64f
    const val SHAPE_K = 224f
    // Measured 3.3% overshoot at 0.76/0.80; iOS lands near 5%, so the shell is slightly
    // more energetic on the way out (frames: docs/motion-measurements.md).
    const val WIDTH_DAMPING_RATIO = 0.70f
    const val HEIGHT_DAMPING_RATIO = 0.70f
    const val RADIUS_DAMPING_RATIO = 0.88f
    const val CENTER_DAMPING_RATIO = 0.84f

    // Content fades in on a softer spring and out faster.
    const val CONTENT_IN_K = 420f
    const val CONTENT_OUT_K = 640f

    const val WATER_WOBBLE_K = 220f
    const val WATER_WOBBLE_DAMPING = 0.38f

    /** Speed-driven surface tension, not a second animation kicked after the island lands. */
    fun waterWobble(widthSpeed: Float, heightSpeed: Float, width: Float, height: Float, strength: Float): Float =
        ((heightSpeed / height.coerceAtLeast(1f) - widthSpeed / width.coerceAtLeast(1f)) * 0.008f * strength)
            .coerceIn(-0.045f, 0.045f)

    fun dampingRatio(stiffness: Float, damping: Float): Float =
        damping / (2f * sqrt(stiffness))

    /** Spring stiffness for a response (period) in seconds. */
    fun stiffnessFor(responseSeconds: Float): Float {
        val w = 2f * Math.PI.toFloat() / responseSeconds.coerceAtLeast(0.05f)
        return w * w
    }

    /** Widest the island may ever be: the gap between the clock and the battery. */
    fun maxIslandWidth(screenWidth: Float, density: Float): Float =
        (screenWidth - 2f * GLYPH_SIDE_MARGIN_DP * density).coerceAtLeast(0f)

    /** The pill hugs the sensor: Apple's 126 points, never wider than the glyph gap. */
    fun idleWidth(screenWidth: Float, density: Float, cutoutWidth: Float = 0f): Float =
        min(maxOf(IDLE_WIDTH_DP * density, cutoutWidth), maxIslandWidth(screenWidth, density))

    /** Apple's 230 points, or 250 on the wider class, scaled by the phone fit. */
    fun compactWidth(screenWidth: Float, density: Float, pillWidth: Float): Float {
        val points = if (screenWidth / density >= 414f) COMPACT_WIDE_WIDTH_DP else COMPACT_WIDTH_DP
        return min(points * density * pillWidth, maxIslandWidth(screenWidth, density))
    }

    /** Leading/trailing slot: 52.33 points, 62.33 on the wider class. */
    fun compactSlotWidth(screenWidth: Float, density: Float): Float =
        (if (screenWidth / density >= 414f) COMPACT_SLOT_WIDE_WIDTH_DP else COMPACT_SLOT_WIDTH_DP) * density

    /** Pill width while a second activity shows detached beside it. */
    fun minimalPillWidth(screenWidth: Float, density: Float): Float =
        min(MINIMAL_PILL_WIDTH_DP * density, maxIslandWidth(screenWidth, density))

    /**
     * Apple's 371 points on phones, but never wider than the centre gap (which is wider in
     * landscape, so the card can reach its spec proportion without touching the glyphs).
     */
    fun expandedWidth(screenWidth: Float, density: Float): Float {
        val room = (screenWidth - 2f * EXPANDED_SIDE_MARGIN_DP * density).coerceAtLeast(0f)
        return min(EXPANDED_WIDTH_DP * density, room)
    }

    /** Pill + detached-circle footprint for one, two and three concurrent activities. */
    data class IslandLayout(
        val pillWidth: Float,
        val limited: Boolean,
        val circleSize: Float,
        val gap: Float,
    )

    /**
     * Compact with detached activities: shrink the pill in steps until the whole footprint
     * (pill + circles + 6 pt gaps + 4 pt breathing room each side) fits the glyph gap. If even
     * the smallest pill cannot fit, fall back to limited width: a 28 pt circle.
     */
    fun islandLayout(
        screenWidth: Float,
        density: Float,
        detached: Int,
        pillScale: Float = 1f,
        heightConstrained: Boolean = false,
    ): IslandLayout {
        val gapWidth = maxIslandWidth(screenWidth, density)
        val circle = MINIMAL_SIZE_DP * density
        val gap = MINIMAL_GAP_DP * density
        val pad = 6f * density
        // Landscape with little vertical room: Apple's height-constrained limited width.
        if (heightConstrained) {
            val small = LIMITED_SIZE_DP * density
            return IslandLayout(small, true, small, gap)
        }
        if (detached <= 0) {
            return IslandLayout(compactWidth(screenWidth, density, pillScale), false, circle, gap)
        }
        // 18 Pro class: two or more detached activities collapse to 28 pt circles.
        if (detached >= 2 && screenWidth / density >= LARGE_CLASS_DP) {
            val small = LIMITED_SIZE_DP * density
            return IslandLayout(small, true, small, gap)
        }
        for (points in floatArrayOf(MINIMAL_PILL_WIDTH_DP, 150f, 140f, 128f)) {
            val w = points * density
            if (w + detached * (circle + gap) + 2f * pad <= gapWidth) {
                return IslandLayout(w, false, circle, gap)
            }
        }
        val limited = LIMITED_SIZE_DP * density
        return IslandLayout(limited, true, limited, gap)
    }
}

/**
 * One motion language, everywhere. Every named spec is a perceptual duration (seconds) and a
 * bounce (0 = no overshoot, 0.3 = lively), the way Apple describes springs. Stiffness and damping
 * ratio are derived from them, so retuning one spec retunes every surface that uses it.
 *
 * Split: spatial springs (shape, position, radius) carry a small bounce and a soft beat; effects
 * springs (fades, colour, press) are fast and flat, never bouncing. Content always trails the
 * shell: out first, then in after a short beat.
 */
object MotionSpecs {
    /** Open: soft beat with a small bounce, like Apple's spring(response: 0.36, bounce: 0.22). */
    val expand = Timing(responseS = 0.36f, bounce = 0.22f)
    /** Close: quicker and almost flat, so a card folds away without a wave. */
    val collapse = Timing(responseS = 0.26f, bounce = 0.02f)
    /** Content trails the shell: fades in 110 ms after a 25 ms beat, eased at both ends. */
    val contentIn = Timing(responseS = 0.11f, bounce = 0f)
    /** Content leaves first, faster than the shell shrinks, so it never squashes. */
    val contentOut = Timing(responseS = 0.08f, bounce = 0f)
    /** Chip swap: an activity trades places with the pill, a quick cross-fade under a move. */
    val chipSwap = Timing(responseS = 0.24f, bounce = 0.05f)
    /** Stack list: rows rise and fade in one after another, 35 ms apart. */
    val stackOpen = Timing(responseS = 0.34f, bounce = 0f)
    /** Press: squish on touch-down, spring back on release. Stiff, lands on the first frame. */
    val press = Timing(responseS = 0.09f, bounce = 0.62f)
    /** Bar/ring fade-in: fast, no bounce, so a live activity is visible at once. */
    val barFade = Timing(responseS = 0.11f, bounce = 0.18f)
    /** Colour tint cross-fade on track change. */
    val tintBlend = Timing(responseS = 0.32f, bounce = 0.1f)
    /** Artwork cross-fade under a track change. */
    val artFade = Timing(responseS = 0.30f, bounce = 0.1f)
    /** Sheen sweep across the expanded pill. */
    val sheen = Timing(responseS = 0.45f, bounce = 0f)
    /** Shape rest spring: used between gestures and after the intro lands. */
    val shapeRest = Timing(responseS = 0.30f, bounce = 0.22f)
    /** Wake intro: dot appears, pops to a circle, stretches sideways into the pill. */
    val intro = Timing(responseS = 0.16f, bounce = 0.3f)

    /** Apple's spring model: perceptual duration and bounce instead of stiffness and damping. */
    data class Timing(val responseS: Float, val bounce: Float) {
        /** Stiffness: (2 * PI / response)^2. */
        fun stiffness(): Float = (2f * kotlin.math.PI.toFloat() / responseS.coerceAtLeast(0.05f)) * (2f * kotlin.math.PI.toFloat() / responseS.coerceAtLeast(0.05f))
        /** Damping ratio: 1 - bounce, clamped to [0.05, 1]. */
        fun dampingRatio(): Float = (1f - bounce).coerceIn(0.05f, 1f)
    }
}
