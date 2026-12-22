package com.dynamicdroid.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** The user's own island filters: block list, quiet hours and the cooldown. */
class IslandFilterTest {
    private fun reason(
        mode: IslandMode = IslandMode.MUSIC,
        packageName: String = "com.spotify.music",
        blocked: Set<String> = emptySet(),
        quiet: Boolean = false,
        cooldownMs: Long = IslandFilterRules.COOLDOWN_MS,
        endedAt: Long? = null,
        now: Long = 10_000_000L,
        isNewKey: Boolean = true,
    ) = IslandFilterRules.reason(mode, packageName, blocked, quiet, cooldownMs, endedAt, now, isNewKey)

    @Test fun aBlockedAppNeverReachesTheIsland() {
        val blocked = setOf("com.spotify.music")
        assertEquals(IslandFilterRules.Drop.BLOCKED, reason(blocked = blocked))
        // Even a call from a blocked app stays off, and updates are blocked too.
        assertEquals(IslandFilterRules.Drop.BLOCKED, reason(mode = IslandMode.CALL, blocked = blocked))
        assertEquals(IslandFilterRules.Drop.BLOCKED, reason(blocked = blocked, isNewKey = false))
        // Another app is unaffected.
        assertEquals(IslandFilterRules.Drop.NONE, reason(packageName = "com.other.player", blocked = blocked))
    }

    @Test fun quietHoursKeepOnlyCalls() {
        for (mode in listOf(IslandMode.MUSIC, IslandMode.TIMER, IslandMode.DOWNLOAD, IslandMode.MESSAGE,
            IslandMode.NAVIGATION, IslandMode.LIVE, IslandMode.EVENT, IslandMode.CHARGING,
            IslandMode.HOTSPOT, IslandMode.RECORDING, IslandMode.VOLUME, IslandMode.BRIGHTNESS)) {
            assertEquals("$mode must wait for quiet hours to end",
                IslandFilterRules.Drop.QUIET_HOURS, reason(mode = mode, quiet = true))
        }
        assertEquals(IslandFilterRules.Drop.NONE, reason(mode = IslandMode.CALL, quiet = true))
        assertEquals(IslandFilterRules.Drop.NONE, reason(mode = IslandMode.MUSIC, quiet = false))
    }

    @Test fun theCooldownHoldsAnAppForAMinuteAfterItsCardEnds() {
        val ended = 10_000_000L
        assertEquals(IslandFilterRules.Drop.COOLDOWN,
            reason(endedAt = ended, now = ended + 59_000L))
        // A minute later it may come back.
        assertEquals(IslandFilterRules.Drop.NONE, reason(endedAt = ended, now = ended + 60_000L))
        // No end time, or the switch is off: no wait.
        assertEquals(IslandFilterRules.Drop.NONE, reason(endedAt = null))
        assertEquals(IslandFilterRules.Drop.NONE, reason(endedAt = ended, cooldownMs = 0L, now = ended + 1_000L))
        // Updates of the card already on screen are never held back.
        assertEquals(IslandFilterRules.Drop.NONE, reason(endedAt = ended, isNewKey = false, now = ended + 1_000L))
        // Long after the wait it is free again.
        assertEquals(IslandFilterRules.Drop.NONE, reason(endedAt = ended, now = ended + 3_600_000L))
    }
}

/** One card at a time: the pill order and the tap-to-cycle step. */
class IslandStackTest {
    @Test fun thePillFollowsCallThenMusicThenTimerThenDownload() {
        val modes = listOf(IslandMode.DOWNLOAD, IslandMode.MUSIC, IslandMode.TIMER, IslandMode.CALL)
        // Arrival order is download, music, timer, call; priority puts the call first.
        assertEquals(listOf(3, 1, 2, 0), IslandStack.order(modes))
    }

    @Test fun newestWinsInsideOneKind() {
        assertEquals(listOf(2, 1, 0), IslandStack.order(listOf(IslandMode.MUSIC, IslandMode.MUSIC, IslandMode.MUSIC)))
        assertEquals(listOf(0, 2, 1), IslandStack.order(listOf(IslandMode.MUSIC, IslandMode.DOWNLOAD, IslandMode.TIMER)))
    }

    @Test fun aTapCyclesAndWraps() {
        val order = listOf(3, 1, 2, 0)
        assertEquals(1, IslandStack.next(order, 3))
        assertEquals(0, IslandStack.next(order, 2))
        assertEquals(3, IslandStack.next(order, 0))
        assertEquals(3, IslandStack.next(order, 99))
    }
}
