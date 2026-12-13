package com.dynamicdroid.app

import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Renders the compact pill and the expanded card for music, a timer and a call straight from
 * [IslandView] and keeps each crop in Pictures/IslandSize, so the docs can show the real sizes.
 * No activity is launched: the preview screen is slow on a software-rendered emulator, and the
 * card geometry is what this test is about.
 */
@RunWith(AndroidJUnit4::class)
class CardSizeRenderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun save(name: String, bitmap: Bitmap) {
        val resolver = instrumentation.targetContext.contentResolver
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/IslandSize")
        }
        val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
        resolver.openOutputStream(uri)!!.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun compactAndExpandedCards() {
        val context = instrumentation.targetContext
        val intent = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        fun action(label: String) = IslandAction(label, intent)
        val music = LiveActivity("size-music", "test.music", IslandMode.MUSIC, "Midnight City", "M83",
            "Music", null, null, Color.WHITE, isPlaying = true, durationMs = 240_000, positionMs = 62_000)
        val timer = LiveActivity("size-timer", "test.clock", IslandMode.TIMER, "Tea", "Steeping",
            "Clock", null, null, Color.YELLOW, chronometerCountDown = true,
            clockBaseElapsed = SystemClock.elapsedRealtime() + 180_000,
            actions = listOf(action("+1 min"), action("Pause"), action("Stop")))
        val call = LiveActivity("size-call", "test.call", IslandMode.CALL, "Mom", "Incoming call",
            "Phone", null, null, Color.WHITE, callState = CallState.INCOMING,
            actions = listOf(action("Accept"), action("Decline")))

        for ((name, live) in listOf("music" to music, "timer" to timer, "call" to call)) {
            for (p in listOf(Presentation.COMPACT, Presentation.EXPANDED)) {
                var view: IslandView? = null
                instrumentation.runOnMainSync {
                    val v = IslandView(context).apply {
                        anchorToCutout = false
                        applyFit(IslandFit(scale = 1f, alignCamera = false))
                        applyFeatures(IslandFeatureSet())
                    }
                    val dm = context.resources.displayMetrics
                    val w = dm.widthPixels
                    val h = dm.heightPixels.coerceAtMost((520 * dm.density).toInt())
                    v.measure(
                        View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
                    )
                    v.layout(0, 0, w, h)
                    v.show(live, p)
                    view = v
                }
                // The content gate fades in after the shell lands; wait for it before drawing.
                SystemClock.sleep(400)
                instrumentation.runOnMainSync {
                    val v = view!!
                    val bounds = RectF().also(v::islandBounds)
                    val full = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(full)
                    canvas.drawColor(Color.rgb(24, 24, 26))
                    v.draw(canvas)
                    val pad = 16
                    val l = (bounds.left.toInt() - pad).coerceAtLeast(0)
                    val t = (bounds.top.toInt() - pad).coerceAtLeast(0)
                    val r = (bounds.right.toInt() + pad).coerceAtMost(full.width)
                    val b = (bounds.bottom.toInt() + pad).coerceAtMost(full.height)
                    check(r > l && b > t) { "No island bounds in ${full.width}x${full.height}: $bounds" }
                    save("$name-${p.name.lowercase()}", Bitmap.createBitmap(full, l, t, r - l, b - t))
                }
            }
        }
    }
}
