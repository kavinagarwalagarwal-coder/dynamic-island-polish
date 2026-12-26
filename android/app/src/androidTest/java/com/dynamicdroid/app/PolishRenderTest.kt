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
        /** Simulate a top camera cutout so the camera ring replaces the pill. */
        val cutout: Boolean = false,
        val style: IslandStyle = IslandStyle.PILL,
        /** Simulate a measured gesture navigation bar at the bottom edge. */
        val gesture: Boolean = false,
    )

    @Test fun islandCards() {
        val context = instrumentation.targetContext
        val intent = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        fun action(label: String) = IslandAction(label, intent)
        // A 96 px album cover, the same size the media listener keeps per track.
        fun albumCover(): Bitmap {
            val b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            c.drawColor(Color.rgb(28, 18, 54))
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            p.color = Color.rgb(240, 76, 126)
            c.drawRect(0f, 0f, 96f, 68f, p)
            p.color = Color.rgb(255, 176, 66)
            c.drawCircle(68f, 32f, 26f, p)
            p.color = Color.rgb(70, 214, 216)
            c.drawRect(0f, 80f, 96f, 96f, p)
            return b
        }
        val cover = albumCover()
        // Real installed app icons, like the now playing chip: YouTube Music, Clock, Chrome, Phone.
        val music = LiveActivity("polish-music", "com.google.android.apps.youtube.music", IslandMode.MUSIC, "Midnight City", "M83",
            "YouTube Music", AppStyle.icon(context, "com.google.android.apps.youtube.music"), cover, Color.WHITE,
            isPlaying = true, durationMs = 240_000, positionMs = 62_000)
        val musicNoArt = music.copy(key = "polish-music-no-art", title = "No Cover", artwork = null)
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
        val stopwatch = timer.copy(key = "polish-stopwatch", title = "Lap 5", chronometerCountDown = false,
            clockBaseElapsed = SystemClock.elapsedRealtime() - 61_000)
        val hotspot = LiveActivity("polish-hotspot", "test.hotspot", IslandMode.HOTSPOT, "Hotspot", "On",
            "Tethering", null, null, Color.WHITE)
        val recording = LiveActivity("polish-recording", "test.recording", IslandMode.RECORDING, "Recording", "",
            "Screen recorder", null, null, Color.WHITE, chronometerCountDown = false,
            clockBaseElapsed = SystemClock.elapsedRealtime() - 42_000,
            actions = listOf(action("Stop")))

        val scenes = listOf(
            // No cutout in view: the compact look falls back to the pill.
            Scene("compact", music, Presentation.COMPACT),
            Scene("no-cutout-pill", music, Presentation.COMPACT),
            Scene("one-card-plus-one", music, Presentation.COMPACT, stack = 1),
            Scene("three-activity-stack", music, Presentation.COMPACT, stack = 2),
            // Camera ring: live full ring, progress arc, stack notch, and the card grown from it.
            Scene("ring-live", call, Presentation.COMPACT, cutout = true, style = IslandStyle.CAMERA_RING),
            Scene("ring-progress", music, Presentation.COMPACT, cutout = true, style = IslandStyle.CAMERA_RING),
            Scene("ring-stack", music, Presentation.COMPACT, stack = 2, cutout = true, style = IslandStyle.CAMERA_RING),
            Scene("ring-expanded", music, Presentation.EXPANDED, cutout = true, style = IslandStyle.CAMERA_RING),
            // Gesture bar: lit bar and handle, progress fill, badge, compact card and stack.
            Scene("gesture-bar-live", call, Presentation.COMPACT, style = IslandStyle.GESTURE_BAR, gesture = true),
            Scene("gesture-bar-progress", music, Presentation.COMPACT, style = IslandStyle.GESTURE_BAR, gesture = true),
            Scene("gesture-bar-handle", music, Presentation.COMPACT, stack = 2, style = IslandStyle.GESTURE_BAR, gesture = true),
            Scene("gesture-bar-card", music, Presentation.EXPANDED, style = IslandStyle.GESTURE_BAR, gesture = true),
            Scene("gesture-bar-timer-card", timer, Presentation.EXPANDED, style = IslandStyle.GESTURE_BAR, gesture = true),
            Scene("gesture-bar-stack", music, Presentation.EXPANDED, stack = 2, style = IslandStyle.GESTURE_BAR, gesture = true,
                stackItems = listOf(music, timer, download)),
            Scene("expanded-music", music, Presentation.EXPANDED),
            Scene("expanded-music-no-art", musicNoArt, Presentation.EXPANDED),
            Scene("expanded-timer", timer, Presentation.EXPANDED),
            Scene("expanded-stopwatch", stopwatch, Presentation.EXPANDED),
            Scene("expanded-call", call, Presentation.EXPANDED),
            Scene("expanded-download", download, Presentation.EXPANDED),
            Scene("expanded-charging", charging, Presentation.EXPANDED),
            Scene("expanded-hotspot", hotspot, Presentation.EXPANDED),
            Scene("expanded-recording", recording, Presentation.EXPANDED),
            Scene("stack-list", music, Presentation.EXPANDED, stack = 2, stackItems = listOf(music, timer, download)),
        )
        val backgrounds = listOf("" to Color.rgb(24, 24, 26), "-light" to Color.rgb(244, 244, 246))
        for (scene in scenes) {
            val (name, live, presentation, stack, stackItems, cutout) = scene
            var view: IslandView? = null
            var cutCx = 0f
            var cutCy = 0f
            var cutR = 0f
            instrumentation.runOnMainSync {
                val v = IslandView(context).apply {
                    anchorToCutout = false
                    applyFit(IslandFit(scale = 1f, alignCamera = false))
                    applyFeatures(IslandFeatureSet(islandStyle = scene.style))
                }
                val dm = context.resources.displayMetrics
                val w = dm.widthPixels
                val h = dm.heightPixels.coerceAtMost((600 * dm.density).toInt())
                v.measure(
                    View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
                )
                v.layout(0, 0, w, h)
                if (scene.gesture) v.setGestureBarForTest(24f * dm.density)
                if (cutout) {
                    // A 28 dp camera hole centred in the status band.
                    cutCx = w / 2f
                    cutR = 14f * dm.density
                    cutCy = 26f * dm.density
                    v.setCutoutForTest(cutCx - cutR, cutCy - cutR, cutCx + cutR, cutCy + cutR)
                }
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
                    if (cutout) {
                        // The camera hole stays visible in the gap inside the ring.
                        val hole = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
                        canvas.drawCircle(cutCx, cutCy, cutR, hole)
                    }
                    v.draw(canvas)
                    val density = v.resources.displayMetrics.density
                    val pad = if (cutout) (40 * density).toInt() else 16
                    val side = (44 * density).toInt()
                    val l = (bounds.left.toInt() - pad).coerceAtLeast(0)
                    val t = (bounds.top.toInt() - pad).coerceAtLeast(0)
                    val r = (bounds.right.toInt() + pad + if (stack > 0 && !cutout && !scene.gesture) side else 0).coerceAtMost(full.width)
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
