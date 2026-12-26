package com.dynamicdroid.app

/**
 * Quiet, consistent colour identities for the island's live activities. Pure Kotlin so the JVM
 * unit tests can check the fallback order and the contrast rule without a device.
 */
internal object IslandIdentity {
    val TIMER = 0xFFFFB021.toInt()
    val STOPWATCH = 0xFF6FB6FF.toInt()
    val DOWNLOAD = 0xFF6FA8FF.toInt()
    val CHARGING = 0xFF30D158.toInt()
    val HOTSPOT = 0xFF45C8DD.toInt()
    val RECORDING = 0xFFFF453A.toInt()

    /** Mode tint for the quiet system activities; null means keep the Material You accent. */
    fun modeTint(mode: IslandMode, countdown: Boolean = true): Int? = when (mode) {
        IslandMode.TIMER -> if (countdown) TIMER else STOPWATCH
        IslandMode.DOWNLOAD -> DOWNLOAD
        IslandMode.CHARGING -> CHARGING
        IslandMode.HOTSPOT -> HOTSPOT
        IslandMode.RECORDING -> RECORDING
        else -> null
    }

    /** Music colour order: album art, then the app icon, then the Material You accent. */
    fun musicTint(artColor: Int?, iconColor: Int?, materialAccent: Int): Int =
        artColor ?: iconColor ?: materialAccent

    /** Modes that draw a small tinted system glyph in the pill and cards. */
    fun usesGlyph(mode: IslandMode): Boolean = mode == IslandMode.TIMER ||
        mode == IslandMode.DOWNLOAD || mode == IslandMode.CHARGING ||
        mode == IslandMode.HOTSPOT || mode == IslandMode.RECORDING

    private fun linearChannel(c: Int): Float {
        val v = c / 255f
        return if (v <= 0.03928f) v / 12.92f else Math.pow(((v + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
    }

    private fun srgbChannel(c: Float): Int {
        val v = c.coerceIn(0f, 1f)
        val s = if (v <= 0.0031308f) 12.92f * v else 1.055f * Math.pow(v.toDouble(), 1.0 / 2.4).toFloat() - 0.055f
        return (s * 255f + 0.5f).toInt().coerceIn(0, 255)
    }

    /** Perceived brightness of an opaque sRGB colour, 0 (black) to 1 (white). */
    fun luminance(color: Int): Float =
        0.2126f * linearChannel((color shr 16) and 0xFF) +
            0.7152f * linearChannel((color shr 8) and 0xFF) +
            0.0722f * linearChannel(color and 0xFF)

    /** Lift or lower an accent so it stays readable on the black shell and on light wallpaper. */
    fun readable(color: Int, minLuma: Float = 0.34f, maxLuma: Float = 0.66f): Int {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        val l = luminance(color)
        if (l in minLuma..maxLuma) return (0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
        val linR = linearChannel(r)
        val linG = linearChannel(g)
        val linB = linearChannel(b)
        val brighten = l < minLuma
        val target = if (brighten) minLuma else maxLuma
        val t = if (brighten) ((target - l) / (1f - l)).coerceIn(0f, 1f)
        else ((l - target) / l).coerceIn(0f, 1f)
        fun mix(c: Float) = if (brighten) c + (1f - c) * t else c * (1f - t)
        val or = srgbChannel(mix(linR))
        val og = srgbChannel(mix(linG))
        val ob = srgbChannel(mix(linB))
        return (0xFF000000.toInt()) or (or shl 16) or (og shl 8) or ob
    }
}
