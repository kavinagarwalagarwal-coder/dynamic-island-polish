package com.dynamicdroid.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The island must never show over the lock screen or with the screen off. */
class IslandScreenStateTest {
    @Test fun keyguardShowingHidesTheIsland() {
        assertTrue(IslandScreenState.hidesForLock(keyguardLocked = true, screenInteractive = true))
    }

    @Test fun screenOffHidesTheIsland() {
        assertTrue(IslandScreenState.hidesForLock(keyguardLocked = false, screenInteractive = false))
    }

    @Test fun lockedAndOffHidesTheIsland() {
        assertTrue(IslandScreenState.hidesForLock(keyguardLocked = true, screenInteractive = false))
    }

    @Test fun unlockedWithTheScreenOnShowsTheIsland() {
        assertFalse(IslandScreenState.hidesForLock(keyguardLocked = false, screenInteractive = true))
    }
}
