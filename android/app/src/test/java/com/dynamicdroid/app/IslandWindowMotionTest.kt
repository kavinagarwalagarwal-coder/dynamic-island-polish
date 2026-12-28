package com.dynamicdroid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The island window must never be moved by a platform animation. Android 14 and later have the
 * public switch; older versions need the hidden AOSP flag, so the branch is pinned here.
 */
class IslandWindowMotionTest {

    @Test fun publicSwitchStartsAtAndroid14() {
        assertFalse(IslandWindowMotion.hasPublicSwitch(26))
        assertFalse(IslandWindowMotion.hasPublicSwitch(33))
        assertTrue(IslandWindowMotion.hasPublicSwitch(34))
        assertTrue(IslandWindowMotion.hasPublicSwitch(36))
    }

    @Test fun privateFlagMatchesAosp() {
        // frameworks/base WindowManager.LayoutParams.PRIVATE_FLAG_NO_MOVE_ANIMATION
        assertEquals(0x40, IslandWindowMotion.PRIVATE_FLAG_NO_MOVE_ANIMATION)
    }
}
