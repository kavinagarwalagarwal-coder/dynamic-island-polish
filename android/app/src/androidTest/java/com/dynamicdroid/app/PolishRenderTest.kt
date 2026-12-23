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
 * pill (status-row layout), the +N bubble, a three-activity stack, the expanded music, timer,
 * call, download and charging cards, and the stack list. Each scene is saved on a dark and a
 * light background (the island itself is pure black in both). It also keeps shots of the short
 * settings screen and the blocked-apps picker.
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

    private data class Scene(
        val name: String,
        val live: LiveActivity,
        val presentation: Presentation,
        val stack: Int = 0,
        val stackItems: List<LiveActivity>? = null,
    )

    @Test fun islandCards() {
        val context = instrumentation.targetContext
        val intent = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        fun action(label: String) = IslandAction(label, intent)
        // Real installed app icons, like the now playing chip: YouTube Music, Clock, Chrome, Phone.
        val music = LiveActivity("polish-music", "com.google.android.apps.youtube.music", IslandMode.MUSIC, "Midnight City", "M83",
            "YouTube Music", AppStyle.icon(context, "com.google.android.apps.youtube.music"), null, Color.WHITE,
            isPlaying = true, durationMs = 240_000, positionMs = 62_000)
        val timer = LiveActivity("polish-timer", "com.google.android.deskclock", IslandMode.TIMER, "Tea", "Steeping",
            "Clock", AppStyle.icon(context, "com.google.android.deskclock"), null, Color.YELLOW, chronometerCountDown = true,
            clockBaseElapsed = SystemClock.elapsedRealtime() + 180_000,
            actions = listOf(action("+1 min"), action("Pause"), action("Stop")))
        val download = LiveActivity("polish-download", "com.android.chrome", IslandMode.DOWNLOAD, "holiday.zip", "48 MB of 106 MB",
            "Chrome", AppStyle.icon(context, "com.android.chrome"), null, Color.WHITE, progress = .45f, actions = listOf(action("Cancel")))
        val call = LiveActivity("polish-call", "com.google.android.dialer", IslandMode.CALL, "Mom", "Incoming call",
            "Phone", AppStyle.icon(context, "com.google.android.dialer"), null, Color.WHITE, callState = CallState.INCOMING,
            actions = listOf(action("Accept"), action("Decline")))
        val charging = LiveActivity("polish-charging", "test.battery", IslandMode.CHARGING, "78%", "Charging",
            "Battery", null, null, AppStyle.GREEN, batteryPercent = 78, chargeMinutes = 72)

        val scenes = listOf(
            Scene("compact", music, Presentation.COMPACT),
            Scene("one-card-plus-one", music, Presentation.COMPACT, stack = 1),
            Scene("three-activity-stack", music, Presentation.COMPACT, stack = 2),
            Scene("expanded-music", music, Presentation.EXPANDED),
            Scene("expanded-timer", timer, Presentation.EXPANDED),
            Scene("expanded-call", call, Presentation.EXPANDED),
            Scene("expanded-download", download, Presentation.EXPANDED),
            Scene("expanded-charging", charging, Presentation.EXPANDED),
            Scene("stack-list", music, Presentation.EXPANDED, stack = 2, stackItems = listOf(music, timer, download)),
        )
        val backgrounds = listOf("" to Color.rgb(24, 24, 26), "-light" to Color.rgb(244, 244, 246))
        for ((name, live, presentation, stack, stackItems) in scenes) {
            var view: IslandView? = null
            instrumentation.runOnMainSync {
                val v = IslandView(context).apply {
                    anchorToCutout = false
                    applyFit(IslandFit(scale = 1f, alignCamera = false))
                    applyFeatures(IslandFeatureSet())
                }
                val dm = context.resources.displayMetrics
                val w = dm.widthPixels
                val h = dm.heightPixels.coerceAtMost((600 * dm.density).toInt())
                v.measure(
                    View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
                )
                v.layout(0, 0, w, h)
                v.setStack(stack)
                if (stackItems != null) {
                    v.setStackList(stackItems)
                    v.show(live, Presentation.EXPANDED)
                } else v.show(live, presentation)
                var frames = 0
                while (!v.settledForTest && frames++ < 300) v.advanceForTest(1f / 60f)
                view = v
            }
            SystemClock.sleep(500)
            for ((suffix, bg) in backgrounds) {
                instrumentation.runOnMainSync {
                    val v = view!!
                    val bounds = RectF().also(v::islandBounds)
                    val full = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(full)
                    canvas.drawColor(bg)
                    v.draw(canvas)
                    val pad = 16
                    val side = (44 * v.resources.displayMetrics.density).toInt()
                    val l = (bounds.left.toInt() - pad).coerceAtLeast(0)
                    val t = (bounds.top.toInt() - pad).coerceAtLeast(0)
                    val r = (bounds.right.toInt() + pad + if (stack > 0) side else 0).coerceAtMost(full.width)
                    val b = (bounds.bottom.toInt() + pad).coerceAtMost(full.height)
                    check(r > l && b > t) { "No island bounds in ${full.width}x${full.height}: $bounds" }
                    save(name + suffix, Bitmap.createBitmap(full, l, t, r - l, b - t))
                }
            }
        }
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

    @Test fun blockedAppsPicker() {
        // Keep the system notification prompt and first-run tour out of the picker shot.
        val context = instrumentation.targetContext
        runCatching {
            instrumentation.uiAutomation.grantRuntimePermission(
                context.packageName, android.Manifest.permission.POST_NOTIFICATIONS
            )
        }
        context.getSharedPreferences("onboarding", 0).edit().putBoolean("seen", true).commit()
        instrumentation.waitForIdleSync()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.openPage("Islands") }
            SystemClock.sleep(1_500)
            scenario.onActivity { activity -> runCatching { activity.chooseBlockedApps() } }
            SystemClock.sleep(1_200)
            val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: error("No emulator screenshot")
            save("blocked-picker", bitmap)
        }
    }
}
