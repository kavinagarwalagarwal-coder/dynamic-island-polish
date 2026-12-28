package com.dynamicdroid.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only a real style change rebuilds the overlay window; other settings keep it in place. */
class IslandStyleSwitchTest {

    @Test fun movingBetweenStylesNeedsANewWindow() {
        assertTrue(IslandStyleSwitch.needsNewWindow(IslandStyle.PILL, IslandStyle.GESTURE_BAR))
        assertTrue(IslandStyleSwitch.needsNewWindow(IslandStyle.GESTURE_BAR, IslandStyle.PILL))
        assertTrue(IslandStyleSwitch.needsNewWindow(IslandStyle.PILL, IslandStyle.CAMERA_RING))
        assertTrue(IslandStyleSwitch.needsNewWindow(IslandStyle.CAMERA_RING, IslandStyle.GESTURE_BAR))
    }

    @Test fun keepingTheSameStyleNeverRebuildsTheWindow() {
        assertFalse(IslandStyleSwitch.needsNewWindow(IslandStyle.PILL, IslandStyle.PILL))
        assertFalse(IslandStyleSwitch.needsNewWindow(IslandStyle.GESTURE_BAR, IslandStyle.GESTURE_BAR))
        assertFalse(IslandStyleSwitch.needsNewWindow(IslandStyle.CAMERA_RING, IslandStyle.CAMERA_RING))
    }
}
