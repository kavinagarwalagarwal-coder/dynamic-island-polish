package com.dynamicdroid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only real ongoing activities may reach the island; generic notifications never do. */
class NotificationAllowlistTest {
    @Test fun genericNotificationsStayInTheShade() {
        // Chat, email, promo, social, a background service's "running" note.
        for (category in listOf(null, "msg", "email", "promo", "social", "recommendation", "status")) {
            assertNull("$category must not reach the island",
                IslandNotificationRules.modeFor(category, ongoing = false, progress = null, chronometer = false, subText = ""))
        }
        // An ongoing notification with no live signal is still not an activity.
        assertNull(IslandNotificationRules.modeFor(null, ongoing = true, progress = null, chronometer = false, subText = ""))
    }

    @Test fun realOngoingActivitiesAreAllowed() {
        assertEquals(IslandMode.CALL,
            IslandNotificationRules.modeFor("call", ongoing = false, progress = null, chronometer = false, subText = ""))
        assertEquals(IslandMode.ALARM,
            IslandNotificationRules.modeFor("alarm", ongoing = false, progress = null, chronometer = false, subText = ""))
        assertEquals(IslandMode.NAVIGATION,
            IslandNotificationRules.modeFor("navigation", ongoing = true, progress = null, chronometer = false, subText = ""))
        assertEquals(IslandMode.DOWNLOAD,
            IslandNotificationRules.modeFor("progress", ongoing = true, progress = 0.4f, chronometer = false, subText = ""))
        assertEquals(IslandMode.TIMER,
            IslandNotificationRules.modeFor(null, ongoing = true, progress = null, chronometer = true, subText = ""))
        assertEquals(IslandMode.LIVE,
            IslandNotificationRules.modeFor(null, ongoing = true, progress = null, chronometer = false, subText = "12 min"))
    }

    @Test fun aFinishedOrGenericPostIsNotADownload() {
        assertNull(IslandNotificationRules.modeFor("progress", ongoing = true, progress = 1f, chronometer = false, subText = ""))
        assertNull(IslandNotificationRules.modeFor("progress", ongoing = false, progress = 0.4f, chronometer = false, subText = ""))
        assertNull(IslandNotificationRules.modeFor("navigation", ongoing = false, progress = null, chronometer = false, subText = ""))
    }

    @Test fun messageModeCanNeverBeReachedFromANotification() {
        assertFalse(IslandNotificationRules.allows(IslandMode.MESSAGE))
        assertFalse(IslandNotificationRules.allows(null))
        assertTrue(IslandNotificationRules.allows(IslandMode.CALL))
    }

    @Test fun recordingHotspotAndStopwatchAreRealOngoingActivities() {
        // Screen recording and tethering notifications are real ongoing activities.
        assertEquals(IslandMode.RECORDING, IslandNotificationRules.fallbackMode(
            "com.android.systemui", "screen_record", "Recording screen", "", ongoing = true, chronometer = true))
        assertEquals(IslandMode.HOTSPOT, IslandNotificationRules.fallbackMode(
            "com.android.networkstack.tethering", null, "Hotspot", "", ongoing = true, chronometer = false))
        assertNull(IslandNotificationRules.fallbackMode(
            "com.whatsapp", "messages", "Hi", "", ongoing = true, chronometer = false))
        assertNull(IslandNotificationRules.fallbackMode(
            "com.android.systemui", "alerts", "USB debugging", "", ongoing = false, chronometer = false))
        // A stopwatch is an ongoing notification with a counting-up chronometer.
        assertEquals(IslandMode.TIMER, IslandNotificationRules.modeFor(
            null, ongoing = true, progress = null, chronometer = true, subText = ""))
        // Hotspot is an ongoing card now, not a transient ping.
        assertFalse(IslandScenarios.isPing(IslandMode.HOTSPOT))
    }
}
