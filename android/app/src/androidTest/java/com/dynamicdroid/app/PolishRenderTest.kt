package com.dynamicdroid.app

import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Renders the polished island straight from [IslandView] into Pictures/IslandPolish: the compact
 * pill, the same pill with a +N bubble, a three-activity stack, and the expanded music and timer
 * cards. It also opens the Islands page and keeps a shot of the short settings screen.
 */
@RunWith(AndroidJUnit4::class)
class PolishRenderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun save(name: String, bitmap: Bitmap) {
        val resolver = instrumentation.targetContext.contentResolver
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/IslandPolish")
        }
        val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
        resolver.openOutputStream(uri)!!.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun islandCards() {
        val context = instrumentation.targetContext
        val intent = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        fun action(label: String) = IslandAction(label, intent)
        val music = LiveActivity("polish-music", "test.music", IslandMode.MUSIC, "Midnight City", "M83",
            "Music", null, null, Color.WHITE, isPlaying = true, durationMs = 240_000, positionMs = 62_000)
        val timer = LiveActivity("polish-timer", "test.clock", IslandMode.TIMER, "Tea", "Steeping",
            "Clock", null, null, Color.YELLOW, chronometerCountDown = true,
            clockBaseElapsed = SystemClock.elapsedRealtime() + 180_000,
            actions = listOf(action("+1 min"), action("Pause"), action("Stop")))
        val download = LiveActivity("polish-download", "test.chrome", IslandMode.DOWNLOAD, "holiday.zip", "48 MB of 106 MB",
            "Chrome", null, null, Color.WHITE, progress = .45f)
        val call = LiveActivity("polish-call", "test.call", IslandMode.CALL, "Mom", "Incoming call",
            "Phone", null, null, Color.WHITE, callState = CallState.INCOMING,
            actions = listOf(action("Accept"), action("Decline")))

        // name, activity, presentation, how many activities wait behind it
        val scenes = listOf(
            Triple("compact", music, 0),
            Triple("one-card-plus-one", music, 1),
            Triple("three-activity-stack", music, 2),
            Triple("expanded-music", music, -1),
            Triple("expanded-timer", timer, -1),
        )
        for ((name, live, stack) in scenes) {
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
                v.setStack(stack.coerceAtLeast(0))
                v.show(live, if (stack < 0) Presentation.EXPANDED else Presentation.COMPACT)
                // No window means no display frames: step the same springs the phone would.
                var frames = 0
                while (!v.settledForTest && frames++ < 240) v.advanceForTest(1f / 60f)
                view = v
            }
            // The content fades in after the shell lands, on the real clock.
            SystemClock.sleep(500)
            instrumentation.runOnMainSync {
                val v = view!!
                val bounds = RectF().also(v::islandBounds)
                val full = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(full)
                canvas.drawColor(Color.rgb(24, 24, 26))
                v.draw(canvas)
                val pad = 16
                val side = (44 * v.resources.displayMetrics.density).toInt()
                val l = (bounds.left.toInt() - pad).coerceAtLeast(0)
                val t = (bounds.top.toInt() - pad).coerceAtLeast(0)
                val r = (bounds.right.toInt() + pad + if (stack > 0) side else 0).coerceAtMost(full.width)
                val b = (bounds.bottom.toInt() + pad).coerceAtMost(full.height)
                check(r > l && b > t) { "No island bounds in ${full.width}x${full.height}: $bounds" }
                save(name, Bitmap.createBitmap(full, l, t, r - l, b - t))
            }
        }
        // Keep the unused call and download activities referenced: they document the stack demo.
        check(call.mode == IslandMode.CALL && download.mode == IslandMode.DOWNLOAD)
    }

    @Test fun islandsSettingsPage() {
        instrumentation.waitForIdleSync()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.openPage("Islands") }
            SystemClock.sleep(1_800)
            scenario.onActivity { activity ->
                val root = activity.window.decorView
                val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(bitmap))
                save("settings", bitmap)
            }
        }
    }
}
