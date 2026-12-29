package com.dynamicdroid.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Noisy system pills stay off the island; the real work still gets through. */
class IslandQuietTest {

    @Test fun ringerSilentWifiAndConnectedDevicesNeverReachTheIsland() {
        val noisy = listOf(
            IslandMode.RINGER, IslandMode.SILENT, IslandMode.EVENT, IslandMode.DEVICE,
            IslandMode.CONNECT, IslandMode.AIRPODS, IslandMode.WATCH, IslandMode.CAR,
            IslandMode.CAST, IslandMode.STANDBY, IslandMode.UNLOCK,
        )
        for (mode in noisy) {
            assertTrue("$mode must be filtered", IslandQuiet.isNoisy(mode))
            assertFalse("$mode must not pass", IslandQuiet.keeps(mode))
        }
        // A Wi-Fi notice is an EVENT, so the same rule drops it and its "disconnected" twin.
        assertFalse(IslandQuiet.keeps(IslandMode.EVENT))
    }

    @Test fun musicTimersCallsDownloadsChargingRecordingNavAlarmsAndLiveCardsStay() {
        for (mode in listOf(
            IslandMode.MUSIC, IslandMode.TIMER, IslandMode.CALL, IslandMode.DOWNLOAD,
            IslandMode.CHARGING, IslandMode.RECORDING, IslandMode.VOICE_MEMO,
            IslandMode.NAVIGATION, IslandMode.ALARM, IslandMode.LIVE,
        )) {
            assertTrue("$mode must pass", IslandQuiet.keeps(mode))
        }
        for (mode in IslandQuiet.ongoing) assertTrue("$mode is listed as ongoing", IslandQuiet.keeps(mode))
    }

    @Test fun theBrightnessBarAndTheHomeCardAreNotChatter() {
        for (mode in listOf(IslandMode.BRIGHTNESS, IslandMode.HOME, IslandMode.TORCH,
            IslandMode.SLEEP, IslandMode.HOTSPOT, IslandMode.MESSAGE)) {
            assertTrue("$mode must still show", IslandQuiet.keeps(mode))
        }
    }
}
