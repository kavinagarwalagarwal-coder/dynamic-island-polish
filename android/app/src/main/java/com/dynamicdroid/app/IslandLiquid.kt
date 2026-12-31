package com.dynamicdroid.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Liquid shape motion for the island.
 *
 * The island is one drop of ink: it opens on a soft spring that carries a small bounce, folds back
 * a little quicker and flatter, and while it moves its edges squash and its corners trail the
 * change instead of the whole body sliding from one rectangle to another. Content lands only after
 * the shape has started to make room.
 *
 * Everything here is pure arithmetic, so the feel is checked by a unit test without a phone, and
 * every call allocates nothing: these run on real devices at 60 to 120 frames a second.
 */
internal object IslandLiquid {

    /**
     * Open: one soft beat with a small bounce, like Apple's `spring(response: 0.36, bounce: 0.25)`.
     * Bounce 0.25 is a 0.75 damping ratio, about 3% overshoot: it settles with a visible
     * wobble so the island reads as a drop of liquid, not a rigid rectangle.
     */
    const val OPEN_RESPONSE_S = 0.36f
    const val OPEN_BOUNCE = 0.25f

    /** Close: quicker and almost flat (about 0.3% overshoot), so a card folds away without a wave. */
    const val CLOSE_RESPONSE_S = 0.26f
    const val CLOSE_BOUNCE = 0.02f

    /** Largest squash, as a fraction of the shape. Visible but never rubbery. */
    const val MAX_SQUASH = 0.08f

    /** Speed, in shape lengths per second, that reaches the largest squash. */
    const val SQUASH_SPEED = 7f

    /** A spring described the way Apple does: a perceptual duration and a bounce. */
    data class Timing(val responseS: Float, val bounce: Float)

    /** The shape spring for a direction: out with a small bounce, back quicker and flatter. */
    fun shape(expanding: Boolean): Timing =
        if (expanding) Timing(OPEN_RESPONSE_S, OPEN_BOUNCE) else Timing(CLOSE_RESPONSE_S, CLOSE_BOUNCE)

    /**
     * How much the shell squashes this frame, as a fraction of its size: positive is wider and
     * thinner, negative is taller and narrower. It is driven by the shape's own speed, so it dies
     * out exactly as the shape lands and never fires at rest. It is scale free: the same motion at
     * the same proportion gives the same squash on any screen.
     */
    fun squash(widthSpeed: Float, heightSpeed: Float, width: Float, height: Float): Float {
        if (!widthSpeed.isFinite() || !heightSpeed.isFinite()) return 0f
        val w = width.coerceAtLeast(1f)
        val h = height.coerceAtLeast(1f)
        val stretch = widthSpeed / w - heightSpeed / h
        return (stretch / SQUASH_SPEED).coerceIn(-MAX_SQUASH, MAX_SQUASH)
    }

    /**
     * Corner radius while the shell moves. A growing shell keeps its corners a little squarer for
     * one beat, so the body leads and the corners follow. A shrinking shell rounds out first.
     */
    fun cornerRadius(radius: Float, height: Float, heightSpeed: Float): Float {
        if (height <= 0f) return 0f
        val base = radius.coerceIn(0f, height / 2f)
        if (!heightSpeed.isFinite() || heightSpeed == 0f) return base
        val lag = (abs(heightSpeed) / height / SQUASH_SPEED).coerceIn(0f, 1f) * 0.12f
        val scaled = if (heightSpeed > 0f) base * (1f - lag) else base * (1f + lag)
        return scaled.coerceIn(0f, height / 2f)
    }

    /**
     * The neck between the gesture bar and the card it opens, as a fraction of the bar's width.
     * Zero when the card is closed or fully open, widest at the middle of the pull, so the two
     * shapes read as one drop that pinches off, not as a box that appears above a bar.
     */
    fun bridge(open: Float): Float {
        val o = open.coerceIn(0f, 1f)
        if (o <= 0f || o >= 1f) return 0f
        return sin(PI * o).toFloat()
    }

    /** Smooth start and smooth end for a 0..1 progress: content fades in, never cuts in. */
    fun ease(fraction: Float): Float {
        val t = fraction.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
