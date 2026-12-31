package com.dynamicdroid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Rule #4: no ringer, silent or vibrate pill may reach the island in any style.
 *
 * The bus drops noise on post, the overlay service drops it again on entry and sweeps any noisy
 * activity already held in state before render, so the pill, gesture bar, camera ring, open
 * card and stack list can never draw one. This test fails if a new source tries to bypass that,
 * or if one of the guards is removed.
 */
class IslandQuietPathsTest {

    private fun moduleDir(): File {
        val candidates = listOf(File("."), File("android/app"), File("../android/app"))
        return candidates.firstOrNull { File(it, "src/main/java/com/dynamicdroid/app").isDirectory }
            ?: error("Cannot find the app module from ${File(".").absolutePath}")
    }

    private fun appSources(rel: String): Map<String, String> {
        val dir = File(moduleDir(), "src/$rel")
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".kt") }
            ?.associate { it.name to it.readText() } ?: emptyMap()
    }

    private fun main(name: String): String = appSources("main/java/com/dynamicdroid/app")[name]
        ?: error("Missing $name")

    @Test fun everyRingerSilentAndVibrateModeIsQuiet() {
        for (mode in listOf(IslandMode.RINGER, IslandMode.SILENT)) {
            assertFalse("$mode must be filtered in every style", IslandQuiet.keeps(mode))
        }
        // Vibrate has no mode of its own: it is RINGER with RingerState.VIBRATE.
        assertFalse(IslandQuiet.keeps(IslandMode.RINGER))
    }

    @Test fun busDropsNoiseOnPostAndOnReplay() {
        val bus = main("LiveActivity.kt")
        assertTrue("IslandBus.post must gate with IslandQuiet",
            bus.contains("if (!IslandQuiet.keeps(activity)) return@post"))
        assertTrue("listener replay must filter quiet chatter",
            bus.contains("ongoing.values.lastOrNull { IslandQuiet.keeps(it) }"))
        assertTrue("a stale noisy activity must be swept from the bus map",
            bus.contains("ongoing.entries.removeAll { !IslandQuiet.keeps(it.value) }"))
    }

    @Test fun serviceDropsNoiseOnEntryAndBeforeAnyStyleDraws() {
        val service = main("IslandOverlayService.kt")
        assertTrue("onActivity must drop noise first",
            service.contains("override fun onActivity(activity: LiveActivity) {\n        // Quiet system chatter never reaches the island, whatever the source posts.\n        if (!IslandQuiet.keeps(activity)) return"))
        assertTrue("ringerReceiver must check IslandQuiet",
            service.contains("if (!IslandQuiet.keeps(IslandMode.RINGER)) return"))
        assertTrue("showTransient must drop noise",
            service.contains("if (!IslandQuiet.keeps(next)) return"))
        assertTrue("render must sweep ongoing state",
            service.contains("ongoing.entries.removeAll { !IslandQuiet.keeps(it.value) }"))
        assertTrue("render must sweep the transient card",
            service.contains("transient?.takeIf { !IslandQuiet.keeps(it) }?.let { transient = null }"))
        assertTrue("render must sweep the transient queue",
            service.contains("transientQueue.removeAll { !IslandQuiet.keeps(it) }"))
    }

    @Test fun onlyGatedSourcesCanBuildARingerOrSilentPill() {
        val producers = appSources("main/java/com/dynamicdroid/app")
            .filterValues { text ->
                Regex("""mode\s*=\s*IslandMode\.(RINGER|SILENT)|IslandMode\.SILENT,\s*"Silent"""").containsMatchIn(text)
            }.keys
        assertEquals(
            "Every ringer/silent pill producer must be a known, gated path",
            setOf("IslandOverlayService.kt", "MainActivity.kt"),
            producers,
        )
        // The debug demo build can build a ringer card for screenshots, but only through the bus.
        val debugProducers = appSources("debug/java/com/dynamicdroid/app")
            .filterValues { it.contains("IslandMode.RINGER") || it.contains("IslandMode.SILENT") }.keys
        assertEquals(setOf("DebugDemo.kt"), debugProducers)
        val receiver = appSources("debug/java/com/dynamicdroid/app").getValue("DebugActivityReceiver.kt")
        assertTrue("debug demo must post through IslandBus so it is filtered",
            receiver.contains("IslandBus.post(activity)"))
    }

    @Test fun settingsDemoStaysInThePreviewAndStylesDrawOnlyServiceState() {
        // The Playground's ringer demo feeds the in-app preview view directly; it never posts.
        val activity = main("MainActivity.kt")
        assertFalse("MainActivity must not post to the overlay bus", activity.contains("IslandBus.post"))
        // The three styles (pill, gesture bar, camera ring), the open card and the stack list all
        // read the same service state; the view never subscribes to the bus by itself.
        val view = main("IslandView.kt")
        assertFalse("IslandView must not subscribe to the bus", view.contains("IslandBus.listener"))
        assertFalse("IslandView must not post to the bus", view.contains("IslandBus.post"))
        assertFalse("IslandView must not read the bus state",
            Regex("""IslandBus\.(allOngoing|latestOngoing)""").containsMatchIn(view))
        // SystemSignals (AudioManager/broadcast callbacks) must not build a silent pill at all.
        val signals = main("SystemSignals.kt")
        assertFalse("SystemSignals must not create a silent pill", signals.contains("IslandMode.SILENT"))
        assertTrue("SystemSignals still clears an old silent pill", signals.contains("remove(\"silent\")"))
    }
}
