package com.dynamicdroid.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The island's own bus drops quiet system chatter: a ringer change or a Wi-Fi notice never
 * reaches the island, while music still does.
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

    private fun act(key: String, mode: IslandMode, glyph: Glyph? = null) = LiveActivity(
        key = key, packageName = "com.example.quiet", mode = mode, title = "Title", subtitle = "Sub",
        appLabel = "App", appIcon = null, artwork = null, accent = 0, glyph = glyph,
    )

    @Test fun quietPillsAreDroppedAtTheBusAndMusicPasses() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val rec = Recorder()
        instrumentation.runOnMainSync {
            IslandBus.listener = rec
            IslandBus.post(act("q:ringer", IslandMode.RINGER))
            IslandBus.post(act("q:wifi", IslandMode.EVENT, Glyph.WIFI))
            IslandBus.post(act("q:silent", IslandMode.SILENT))
            IslandBus.post(act("q:music", IslandMode.MUSIC))
            IslandBus.post(act("q:timer", IslandMode.TIMER))
        }
        instrumentation.waitForIdleSync()
        try {
            assertEquals(listOf("MUSIC:-", "TIMER:-"), rec.seen)
        } finally {
            instrumentation.runOnMainSync { IslandBus.listener = null }
        }
    }
}
