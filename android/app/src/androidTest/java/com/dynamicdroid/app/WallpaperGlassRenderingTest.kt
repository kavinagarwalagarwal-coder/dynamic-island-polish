package com.dynamicdroid.app

import android.graphics.*
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WallpaperGlassRenderingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    /** Compose attaches the preview on its next frame; wait for it rather than for the queue. */
    private fun awaitPreview(scenario: ActivityScenario<MainActivity>) {
        val deadline = android.os.SystemClock.uptimeMillis() + 6_000L
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            var found = false
            scenario.onActivity { activity -> found = find(activity.window.decorView)?.isAttachedToWindow == true }
            if (found) { instrumentation.waitForIdleSync(); android.os.SystemClock.sleep(150); return }
            android.os.SystemClock.sleep(50)
        }
        error("The Playground preview never attached")
    }

    private fun find(view: View): IslandView? {
        if (view is IslandView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i))?.let { return it }
        return null
    }
    private fun glass(view: IslandView): WallpaperLiquidGlass =
        IslandView::class.java.getDeclaredField("liquidGlass").apply { isAccessible = true }.get(view) as WallpaperLiquidGlass
    private fun capture(name: String) {
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: error("No screenshot")
        val resolver = instrumentation.targetContext.contentResolver
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/IslandSmoke")
            put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
        resolver.openOutputStream(uri)!!.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        values.clear(); values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null); bitmap.recycle()
    }
    @Test fun gpuLensSurvivesSplitExpandAndInterruptedMorph() {
        val image = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val c = Canvas(image)
        c.drawColor(Color.rgb(30, 125, 185))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 16) {
            p.color = if (i % 2 == 0) Color.rgb(240, 140, 35) else Color.rgb(90, 35, 145)
            c.drawRect(i * 32f, 0f, i * 32f + 14f, 512f, p)
        }
        p.color = Color.BLACK; c.drawCircle(256f, 256f, 150f, p)
        p.color = Color.rgb(230, 100, 60); c.drawCircle(256f, 256f, 55f, p)
        p.color = Color.WHITE; c.drawRect(235f, 115f, 270f, 225f, p)
        val music = LiveActivity("wallpaper-test", "test.music", IslandMode.MUSIC, "Wallpaper glass", "Still backdrop", "Music", null, null, Color.WHITE, isPlaying = true)
        val timer = LiveActivity("timer", "test.clock", IslandMode.TIMER, "Tea", "", "Clock", null, null, Color.YELLOW,
            chronometerCountDown = true, clockBaseElapsed = android.os.SystemClock.elapsedRealtime() + 300000)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.openPage("Playground")
            }
            awaitPreview(scenario)
            scenario.onActivity { activity ->
                val view = find(activity.window.decorView)!!
                view.applyWallpaper(WallpaperStyle(enabled = true, strength = .65f), image)
                // Glass is expanded-only: the resting pill stays pure black.
                view.setStack(1); view.show(music, Presentation.EXPANDED)
            }
            android.os.SystemClock.sleep(1000)
            var settledEffects = 0
            scenario.onActivity { activity ->
                val view = find(activity.window.decorView)!!
                val glass = IslandView::class.java.getDeclaredField("liquidGlass").apply { isAccessible = true }.get(view) as WallpaperLiquidGlass
                assertTrue("AGSL shader did not compile", glass.hasRuntimeShader)
                assertTrue("Lens never executed on GPU", glass.wasHardwareRendered)
                settledEffects = glass.effectBuilds
            }
            // Fold back to the black pill: no glass work while it rests, then open again
            // to measure one bounded morph.
            scenario.onActivity { find(it.window.decorView)!!.show(music, Presentation.COMPACT) }
            android.os.SystemClock.sleep(1000)
            var motionEffects = 0
            var motionRecordings = 0
            scenario.onActivity { activity ->
                val view = find(activity.window.decorView)!!
                val glass = IslandView::class.java.getDeclaredField("liquidGlass").apply { isAccessible = true }.get(view) as WallpaperLiquidGlass
                assertEquals("Resting pill kept rebuilding glass", settledEffects, glass.effectBuilds)
                motionEffects = glass.effectBuilds
                motionRecordings = glass.recordings
                view.show(music, Presentation.EXPANDED)
            }
            android.os.SystemClock.sleep(1000)
            val area = Rect()
            scenario.onActivity { activity ->
                val view = find(activity.window.decorView)!!
                // The lens follows the morph at a bounded 32 ms refresh, so one second of
                // motion may rebuild it ~30 times; a per-frame rebuild at 60 fps would be 60.
                assertTrue("Glass effect rebuilt faster than the bounded lens refresh",
                    glass(view).effectBuilds - motionEffects <= 34)
                assertTrue("Wallpaper re-recorded on animation frames", glass(view).recordings - motionRecordings <= 2)
                val location = IntArray(2); view.getLocationOnScreen(location)
                val rect = IslandView::class.java.getDeclaredField("rect").apply { isAccessible = true }.get(view) as RectF
                area.set((location[0] + rect.left).toInt(), (location[1] + rect.top).toInt(),
                    (location[0] + rect.right).toInt(), (location[1] + rect.bottom).toInt())
            }
            val screen = instrumentation.uiAutomation.takeScreenshot()!!
            var coloured = 0
            for (y in area.top.coerceAtLeast(0) until area.bottom.coerceAtMost(screen.height) step 5)
                for (x in area.left.coerceAtLeast(0) until area.right.coerceAtMost(screen.width) step 5) {
                    val pixel = screen.getPixel(x, y)
                    if (kotlin.math.abs(Color.red(pixel) - Color.blue(pixel)) > 25 &&
                        kotlin.math.abs(Color.green(pixel) - Color.blue(pixel)) > 15) coloured++
                }
            screen.recycle()
            assertTrue("GPU lens drew no coloured wallpaper", coloured > 20)
            capture("wallpaper-glass-expanded")
            scenario.onActivity { find(it.window.decorView)!!.show(music, Presentation.COMPACT) }
            android.os.SystemClock.sleep(90)
            scenario.onActivity { find(it.window.decorView)!!.show(music, Presentation.EXPANDED) }
            android.os.SystemClock.sleep(100)
            scenario.onActivity { find(it.window.decorView)!!.show(music, Presentation.COMPACT) }
            android.os.SystemClock.sleep(1500); capture("wallpaper-glass-split")
            var effects = 0
            var recordings = 0
            scenario.onActivity { activity ->
                val glass = glass(find(activity.window.decorView)!!)
                effects = glass.effectBuilds; recordings = glass.recordings
            }
            // Playing music continues drawing, but the still backdrop must reuse native resources.
            android.os.SystemClock.sleep(12_000)
            scenario.onActivity { activity ->
                val glass = glass(find(activity.window.decorView)!!)
                assertEquals("Rebuilt a settled native effect", effects, glass.effectBuilds)
                assertEquals("Re-recorded a still wallpaper", recordings, glass.recordings)
            }
            repeat(25) { step ->
                scenario.onActivity { find(it.window.decorView)!!.show(music, if (step % 2 == 0) Presentation.EXPANDED else Presentation.COMPACT) }
                android.os.SystemClock.sleep(1000)
            }
            scenario.onActivity { activity ->
                val view = find(activity.window.decorView)!!
                view.setStack(0)
                view.show(music.copy(isPlaying = false), Presentation.COMPACT)
            }
            android.os.SystemClock.sleep(1500)
            scenario.onActivity { activity ->
                val view = find(activity.window.decorView)!!
                val running = IslandView::class.java.getDeclaredField("running").apply { isAccessible = true }.getBoolean(view)
                assertFalse("A still wallpaper must not keep a frame loop running", running)
                assertTrue(glass(view).wasHardwareRendered)
            }
        }
        image.recycle()
    }
}
