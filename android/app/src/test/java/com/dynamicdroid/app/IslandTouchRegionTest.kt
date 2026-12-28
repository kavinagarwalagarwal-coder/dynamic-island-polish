package com.dynamicdroid.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The platform can restrict a window's touchable area from Android 10; older phones cannot. */
class IslandTouchRegionTest {

    @Test fun partialTouchableRegionStartsAtAndroid10() {
        assertFalse(IslandTouchRegion.available(26))
        assertFalse(IslandTouchRegion.available(28))
        assertTrue(IslandTouchRegion.available(29))
        assertTrue(IslandTouchRegion.available(30))
        assertTrue(IslandTouchRegion.available(33))
        assertTrue(IslandTouchRegion.available(36))
    }
}
