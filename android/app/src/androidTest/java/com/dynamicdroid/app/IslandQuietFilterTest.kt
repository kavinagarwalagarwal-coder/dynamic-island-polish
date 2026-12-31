package com.dynamicdroid.app

import android.graphics.Color
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Noisy system pills stay off the island: ringer (ring, vibrate, silent, Do Not Disturb) and
 * silent changes never reach the island in any style (gesture bar, pill, camera ring), while
 * music still does.
 */
@RunWith(AndroidJUnit4::class)
class IslandQuietFilterTest {

    private class Recorder : IslandBus.Listener {
        val seen = ArrayList<String>()
        override fun onActivity(activity: LiveActivity) {
            seen.add("${activity.mode}:${activity.glyph ?: "-"}")
        }

        override fun onRemoved(key: String) {}
    }

    private class NoopCallbacks : IslandView.Callbacks

    private fun act(key: String, mode: IslandMode, glyph: Glyph? = null, ringer: RingerState? = null) = LiveActivity(
        key = key, packageName = "com.example.quiet", mode = mode, title = "Title", subtitle = "Sub",
        appLabel = "App", appIcon = null, artwork = null, accent = Color.WHITE, glyph = glyph,
        ringer = ringer,
    )

    @Test fun quietPillsAreDroppedAtTheBusAndMusicPasses() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val rec = Recorder()
        instrumentation.runOnMainSync {
            IslandBus.listener = rec
            IslandBus.post(act("q:ringer", IslandMode.RINGER, ringer = RingerState.RING))
            IslandBus.post(act("q:vibrate", IslandMode.RINGER, ringer = RingerState.VIBRATE))
            IslandBus.post(act("q:silent-mode", IslandMode.RINGER, ringer = RingerState.SILENT))
            IslandBus.post(act("q:dnd", IslandMode.RINGER, ringer = RingerState.DND_ON))
            IslandBus.post(act("q:dnd-off", IslandMode.RINGER, ringer = RingerState.DND_OFF))
            IslandBus.post(act("q:silent", IslandMode.SILENT))
            IslandBus.post(act("q:wifi", IslandMode.EVENT, Glyph.WIFI))
            IslandBus.post(act("q:music", IslandMode.MUSIC))
            IslandBus.post(act("q:timer", IslandMode.TIMER))
        }
        instrumentation.waitForIdleSync()
        try {
            assertEquals(listOf("MUSIC:-", "TIMER:-"), rec.seen)
        } finally {
            instrumentation.runOnMainSync {
                IslandBus.listener = null
                IslandBus.remove("q:music")
                IslandBus.remove("q:timer")
            }
            instrumentation.waitForIdleSync()
        }
    }

    @Test fun noRingerOrSilentPillReachesAnyStyle() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val density = context.resources.displayMetrics.density
        val styles = listOf(IslandStyle.GESTURE_BAR, IslandStyle.PILL, IslandStyle.CAMERA_RING)
        for (style in styles) {
            var view: IslandView? = null
            instrumentation.runOnMainSync {
                val v = IslandView(context).apply {
                    anchorToCutout = false
                    callbacks = NoopCallbacks()
                    applyFit(IslandFit(scale = 1f, alignCamera = false))
                    applyFeatures(IslandFeatureSet(islandStyle = style))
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
            val shown = ArrayList<String>()
            // Mirrors the overlay service: it shows exactly what the filtered bus delivers.
            val listener = object : IslandBus.Listener {
                override fun onActivity(activity: LiveActivity) {
                    shown.add("${activity.mode}:${activity.ringer ?: "-"}")
                    view?.show(activity, Presentation.EXPANDED) // already on the main thread
                }
                override fun onRemoved(key: String) {}
            }
            instrumentation.runOnMainSync {
                IslandBus.listener = listener
                IslandBus.post(act("s:$style:ring", IslandMode.RINGER, ringer = RingerState.RING))
                IslandBus.post(act("s:$style:vibrate", IslandMode.RINGER, ringer = RingerState.VIBRATE))
                IslandBus.post(act("s:$style:silent", IslandMode.RINGER, ringer = RingerState.SILENT))
                IslandBus.post(act("s:$style:silent-mode", IslandMode.SILENT))
            }
            instrumentation.waitForIdleSync()
            try {
                assertEquals("$style must never show a ringer or silent pill", emptyList<String>(), shown)
                instrumentation.runOnMainSync {
                    val a = view?.activity
                    assertTrue("$style must have no ringer activity", a == null || a.mode != IslandMode.RINGER)
                    assertEquals("$style must have no detached ringer circles", 0, view?.detached?.size ?: 0)
                }
                // Music still passes in the same style.
                instrumentation.runOnMainSync {
                    IslandBus.post(act("s:$style:music", IslandMode.MUSIC))
                }
                instrumentation.waitForIdleSync()
                assertEquals("$style must still show music", listOf("MUSIC:-"), shown)
                instrumentation.runOnMainSync {
                    assertNotNull("$style must draw the music activity", view?.activity)
                    assertEquals(IslandMode.MUSIC, view?.activity?.mode)
                }
            } finally {
                instrumentation.runOnMainSync {
                    IslandBus.listener = null
                    IslandBus.remove("s:$style:music")
                }
                instrumentation.waitForIdleSync()
            }
        }
    }
}
