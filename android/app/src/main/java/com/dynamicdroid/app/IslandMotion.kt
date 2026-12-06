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

    const val EXPANDED_RADIUS_DP = 44f
    const val EXPANDED_MARGIN_DP = 20f
    const val EXPANDED_MIN_HEIGHT_DP = 84f
    const val EXPANDED_MAX_HEIGHT_DP = 160f
    /** Concentric content corners: outer radius minus the content margin. */
    const val INNER_RADIUS_DP = EXPANDED_RADIUS_DP - EXPANDED_MARGIN_DP

    /** Status bar glyph zone on each side; the island never enters it. */
    const val GLYPH_SIDE_MARGIN_DP = 82f

    // Shape spring, per direction. Expand overshoots ~5%; collapse lands flat.
    const val EXPAND_RESPONSE_S = 0.45f
    const val EXPAND_DAMPING_RATIO = 0.72f
    const val COLLAPSE_RESPONSE_S = 0.35f
    const val COLLAPSE_DAMPING_RATIO = 1f

    /** Content trails the shell: out first, then in 150 ms after a 60 ms beat. */
    const val CONTENT_OUT_MS = 80f
    const val CONTENT_IN_DELAY_MS = 60L
    const val CONTENT_IN_MS = 150f

    /** Legacy neutral stiffness, still used between gestures and after the intro. */
    const val SHAPE_K = 224f
    const val WIDTH_DAMPING_RATIO = 0.76f
    const val HEIGHT_DAMPING_RATIO = 0.80f
    const val RADIUS_DAMPING_RATIO = 0.88f
    const val CENTER_DAMPING_RATIO = 0.84f

    // Content fades in on a softer spring and out faster.
    const val CONTENT_IN_K = 320f
    const val CONTENT_OUT_K = 640f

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

    /** Apple's 371 points would sit under the corner glyphs, so expanded stops at the gap. */
    fun expandedWidth(screenWidth: Float, density: Float): Float =
        maxIslandWidth(screenWidth, density)
}
