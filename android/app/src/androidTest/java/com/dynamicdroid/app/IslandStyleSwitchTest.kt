package com.dynamicdroid.app

import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression: a running activity must keep drawing when the island style changes. The card used
 * to vanish on the switch because the new style's fade stayed at zero, so the view painted nothing
 * until a new activity arrived.
 */
@RunWith(AndroidJUnit4::class)
class IslandStyleSwitchTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val density = context.resources.displayMetrics.density

    private class Recorder : IslandView.Callbacks

    private fun music() = LiveActivity(
        "music-switch", "test.music", IslandMode.MUSIC, "Midnight City", "M83", "Music",
        null, null, Color.WHITE, isPlaying = true, durationMs = 240_000L, positionMs = 1_000L,
    )

    private fun create(): IslandView {
        var view: IslandView? = null
        instrumentation.runOnMainSync {
            val v = IslandView(context).apply {
                anchorToCutout = false
                callbacks = Recorder()
                applyFit(IslandFit(scale = 1f, alignCamera = false))
                applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.PILL))
                setGestureBarForTest(24f * density)
            }
            val dm = context.resources.displayMetrics
            val w = dm.widthPixels
            val h = dm.heightPixels.coerceAtMost((600 * dm.density).toInt())
            v.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
            )
            v.layout(0, 0, w, h)
            view = v
        }
        return view!!
    }

    private fun settle(v: IslandView) {
        instrumentation.runOnMainSync {
            var frames = 0
            while (!v.settledForTest && frames++ < 300) v.advanceForTest(1f / 60f)
        }
    }

    /** Pixels the island actually painted: the window itself is fully transparent. */
    private fun paintedPixels(v: IslandView): Int {
        var painted = 0
        instrumentation.runOnMainSync {
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            v.draw(canvas)
            for (y in 0 until bmp.height step 4) {
                for (x in 0 until bmp.width step 4) {
                    if (bmp.getPixel(x, y) ushr 24 > 8) painted++
                }
            }
            bmp.recycle()
        }
        return painted
    }

    private fun barFade(v: IslandView): Float =
        IslandView::class.java.getDeclaredField("barFade").apply { isAccessible = true }
            .get(v).let { (it as Spring).value }

    @Test fun liveActivityKeepsDrawingAcrossEveryStyleSwitch() {
        val v = create()
        val live = music()
        instrumentation.runOnMainSync { v.show(live, Presentation.COMPACT) }
        settle(v)
        assertTrue("The pill draws the live activity", paintedPixels(v) > 0)

        // Pill -> camera ring: the ring must draw around the cutout with the same activity.
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.CAMERA_RING))
        }
        settle(v)
        assertEquals("The same activity stays on the island", live.key, v.activity?.key)
        assertTrue("The camera ring draws the live activity", paintedPixels(v) > 0)

        // Ring -> gesture bar: the bar itself must draw the same activity.
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.GESTURE_BAR))
        }
        settle(v)
        assertEquals("The same activity stays on the bar", live.key, v.activity?.key)
        assertEquals("The bar fades in on a style switch", 1f, barFade(v), 0.02f)
        assertTrue("The gesture bar draws the live activity", paintedPixels(v) > 0)

        // Bar -> pill: back again, still the same activity, still painted.
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.PILL))
        }
        settle(v)
        assertEquals("The same activity stays on the pill", live.key, v.activity?.key)
        assertTrue("The pill draws the activity after the round trip", paintedPixels(v) > 0)
        SystemClock.sleep(1)
    }

    /**
     * Regression for the gesture bar style: the bar carries the whole activity. No separate dot
     * or handle may sit above the bar.
     */
    @Test fun gestureBarDrawsOnlyTheBarAndNothingAboveIt() {
        val v = create()
        val live = music()
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.GESTURE_BAR))
            v.show(live, Presentation.COMPACT)
        }
        settle(v)
        val bar = IslandView::class.java.getDeclaredField("gestureBarRect").apply { isAccessible = true }
            .get(v) as android.graphics.RectF
        var aboveBar = 0
        var onBar = 0
        instrumentation.runOnMainSync {
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(bmp))
            for (y in 0 until bmp.height) {
                for (x in 0 until bmp.width step 2) {
                    if (bmp.getPixel(x, y) ushr 24 <= 8) continue
                    // The soft glow may sit a few dp above the bar itself; nothing may sit higher.
                    if (y < bar.top - 8f * density) aboveBar++
                    else if (y >= bar.top.toInt() && y <= bar.bottom.toInt()) onBar++
                }
            }
            bmp.recycle()
        }
        assertEquals("Nothing may float above the bar", 0, aboveBar)
        assertTrue("The bar itself must paint the live activity", onBar > 0)
    }
}
