package com.dynamicdroid.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.palette.graphics.Palette
import java.util.WeakHashMap

/**
 * Colours and soft wash pulled once from an album cover. The cache is keyed by the bitmap, and
 * the listener keeps one thumb per track, so a track change is the only time this work runs.
 * Nothing here is called from onDraw.
 */
data class ArtworkStyle(
    val primary: Int,
    val secondary: Int,
    val tertiary: Int,
    val wash: Bitmap,
) {
    companion object {
        private val cache = WeakHashMap<Bitmap, ArtworkStyle>()
        private val iconCache = WeakHashMap<Bitmap, Int>()

        fun of(art: Bitmap?): ArtworkStyle? {
            if (art == null || art.isRecycled) return null
            synchronized(cache) { cache[art]?.let { return it } }
            val style = build(art)
            synchronized(cache) { cache[art] = style }
            return style
        }

        /** Strongest readable colour of an app icon, cached once per icon. */
        fun colorOf(icon: Bitmap?): Int? {
            if (icon == null || icon.isRecycled) return null
            synchronized(iconCache) { iconCache[icon]?.let { return it } }
            val colors = extract(icon)
            val color = colors.firstOrNull() ?: return null
            synchronized(iconCache) { iconCache[icon] = color }
            return color
        }

        private fun build(art: Bitmap): ArtworkStyle {
            val colors = extract(art)
            return ArtworkStyle(colors[0], colors[1], colors[2], wash(art))
        }

        private fun extract(art: Bitmap): IntArray {
            val safe = try {
                if (art.config == Bitmap.Config.HARDWARE) art.copy(Bitmap.Config.ARGB_8888, false) else art
            } catch (_: Throwable) { art }
            val p = runCatching {
                Palette.from(safe).maximumColorCount(12).generate()
            }.getOrNull()
            val primary = p?.vibrantSwatch ?: p?.lightVibrantSwatch ?: p?.mutedSwatch ?: p?.dominantSwatch
            val secondary = p?.lightMutedSwatch ?: p?.mutedSwatch ?: primary
            val tertiary = p?.darkVibrantSwatch ?: p?.darkMutedSwatch ?: secondary
            val average = average(safe)
            val p1 = primary?.rgb ?: average
            val p2 = secondary?.rgb ?: p1
            val p3 = tertiary?.rgb ?: p2
            return intArrayOf(
                IslandIdentity.readable(p1),
                IslandIdentity.readable(p2),
                IslandIdentity.readable(p3),
            )
        }

        private fun average(bitmap: Bitmap): Int {
            val w = bitmap.width.coerceAtLeast(1)
            val h = bitmap.height.coerceAtLeast(1)
            val stepX = (w / 8).coerceAtLeast(1)
            val stepY = (h / 8).coerceAtLeast(1)
            var r = 0L; var g = 0L; var b = 0L; var n = 0L
            var y = 0
            while (y < h) {
                var x = 0
                while (x < w) {
                    val c = runCatching { bitmap.getPixel(x, y) }.getOrDefault(Color.GRAY)
                    r += Color.red(c); g += Color.green(c); b += Color.blue(c); n++
                    x += stepX
                }
                y += stepY
            }
            if (n == 0L) return Color.GRAY
            return Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
        }

        /**
         * A 12 x 12 softened copy used as a low-opacity wash behind the card header. It is made
         * once per track; onDraw only stretches this tiny bitmap through a cached shader.
         */
        private fun wash(art: Bitmap): Bitmap {
            val size = 12
            val scaled = try {
                Bitmap.createScaledBitmap(art, size, size, true)
            } catch (_: Throwable) { art }
            val px = IntArray(size * size)
            runCatching { scaled.getPixels(px, 0, size, 0, 0, size, size) }
            val out = IntArray(size * size)
            for (y in 0 until size) {
                for (x in 0 until size) {
                    var r = 0; var g = 0; var b = 0; var n = 0
                    for (dy in -1..1) {
                        val yy = (y + dy).coerceIn(0, size - 1)
                        for (dx in -1..1) {
                            val xx = (x + dx).coerceIn(0, size - 1)
                            val c = px[yy * size + xx]
                            r += Color.red(c); g += Color.green(c); b += Color.blue(c); n++
                        }
                    }
                    out[y * size + x] = Color.argb(255, r / n, g / n, b / n)
                }
            }
            val result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            result.setPixels(out, 0, size, 0, 0, size, size)
            if (scaled !== art && !scaled.isRecycled) scaled.recycle()
            return result
        }
    }
}
