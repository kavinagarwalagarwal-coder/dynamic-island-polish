package com.dynamicdroid.app

import android.graphics.Color
import android.graphics.RenderNode
import android.os.SystemClock
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Frame timings for the polished island on the test phone: the settled compact and expanded cards,
 * the expand and collapse morphs, and the cross-fade when the activity inside the pill changes.
 *
 * The springs are stepped at a fixed 1/60 s and each frame waits out the rest of its 16 ms slot, so
 * the time-based content gate behaves as it does on a phone. Every frame is recorded into a
 * RenderNode: that measures the main-thread work the UI thread does before the GPU, the same
 * measurement IslandPerfTest uses. One line per case goes to logcat as "TIMING" and the same text
 * is saved to Pictures/IslandPolish/frames.txt for the report.
 */
@RunWith(AndroidJUnit4::class)
class IslandFrameTimingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val lines = ArrayList<String>()

    @Test fun expandCollapseAndSwapCostPerFrame() {
        val context = instrumentation.targetContext
        val noop = android.app.PendingIntent.getActivity(
            context, 0, android.content.Intent(context, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE)
        val music = LiveActivity("timing-music", "test.music", IslandMode.MUSIC, "Midnight City", "M83",
            "Music", null, null, Color.WHITE, isPlaying = true, durationMs = 240_000, positionMs = 62_000)
        val timer = LiveActivity("timing-timer", "test.clock", IslandMode.TIMER, "Tea", "Steeping",
            "Clock", null, null, Color.YELLOW, chronometerCountDown = true,
            clockBaseElapsed = SystemClock.elapsedRealtime() + 180_000,
            actions = listOf(IslandAction("Pause", noop), IslandAction("Stop", noop)))
        val dm = context.resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels.coerceAtMost((520 * dm.density).toInt())
        var created: IslandView? = null
        instrumentation.runOnMainSync {
            created = IslandView(context).apply {
                anchorToCutout = false
                applyFit(IslandFit(scale = 1f, alignCamera = false))
                applyFeatures(IslandFeatureSet())
                measure(
                    View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
                )
                layout(0, 0, w, h)
            }
        }
        val view = created!!
        val node = RenderNode("island-timing").apply { setPosition(0, 0, view.width, view.height) }

        fun drawFrame(): Double {
            val start = System.nanoTime()
            view.advanceForTest(1f / 60f)
            val canvas = node.beginRecording()
            view.draw(canvas)
            node.endRecording()
            return (System.nanoTime() - start) / 1e6
        }

        fun record(name: String, times: List<Double>) {
            val sorted = times.sorted()
            val p95 = sorted[(sorted.size * 95 / 100).coerceAtMost(sorted.lastIndex)]
            lines += "%-14s frames=%2d total=%4.0fms avg=%.2fms p95=%.2fms max=%.2fms".format(
                name, times.size, times.sum(), times.average(), p95, sorted.last())
        }

        fun settle() {
            var frames = 0
            while (frames < 240) {
                drawFrame()
                frames++
                if (view.settledForTest) break
            }
        }

        /** A frame-timed transition: one 60 Hz slot per frame, until the springs rest. */
        fun morph(name: String, start: () -> Unit) {
            instrumentation.runOnMainSync {
                start()
                val times = ArrayList<Double>(120)
                var frames = 0
                while (frames < 240) {
                    times += drawFrame()
                    frames++
                    Thread.sleep(5)
                    if (view.settledForTest) break
                }
                record(name, times)
            }
        }

        /** A settled card drawn with its content at full opacity: the cost that matters at rest. */
        fun settledDraw(name: String, frames: Int = 30) {
            SystemClock.sleep(420)
            instrumentation.runOnMainSync { record(name, (0 until frames).map { drawFrame() }) }
        }

        instrumentation.runOnMainSync { view.show(music, Presentation.COMPACT); settle() }
        settledDraw("compact-draw")
        morph("expand-morph") { view.show(music, Presentation.EXPANDED) }
        settledDraw("expanded-draw")
        morph("collapse-morph") { view.show(music, Presentation.COMPACT) }
        instrumentation.runOnMainSync { view.setStack(1); settle() }
        // A swap keeps the shape and cross-fades the content, so it has no spring to settle:
        // measure the whole content window (210 ms) instead of a single frame.
        instrumentation.runOnMainSync {
            view.show(timer, Presentation.COMPACT)
            val times = ArrayList<Double>(40)
            repeat(24) {
                times += drawFrame()
                Thread.sleep(5)
            }
            record("swap-fade", times)
        }

        val report = lines.joinToString("\n")
        android.util.Log.d("TIMING", "\n$report")
        runCatching {
            val resolver = context.contentResolver
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "frames.txt")
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/IslandPolish")
            }
            val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            uri?.let { resolver.openOutputStream(it)?.use { out -> out.write(report.toByteArray()) } }
        }
        assertTrue("The island draw is too slow:\n$report", lines.all {
            it.substringAfter("avg=").substringBefore("ms").toDouble() < 12.0
        })
    }
}
