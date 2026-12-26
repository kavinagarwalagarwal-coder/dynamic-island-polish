package com.dynamicdroid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandIdentityTest {
    @Test fun musicColourFallsBackFromArtToAppIconToMaterial() {
        val art = 0xFFE05A7A.toInt()
        val icon = 0xFF35B8C8.toInt()
        val material = 0xFFB4A7FF.toInt()
        assertEquals(art, IslandIdentity.musicTint(art, icon, material))
        assertEquals(icon, IslandIdentity.musicTint(null, icon, material))
        assertEquals(material, IslandIdentity.musicTint(null, null, material))
    }

    @Test fun quietActivitiesHaveDistinctStableTints() {
        val countdown = IslandIdentity.modeTint(IslandMode.TIMER, countdown = true)
        val stopwatch = IslandIdentity.modeTint(IslandMode.TIMER, countdown = false)
        val download = IslandIdentity.modeTint(IslandMode.DOWNLOAD)
        val charging = IslandIdentity.modeTint(IslandMode.CHARGING)
        val hotspot = IslandIdentity.modeTint(IslandMode.HOTSPOT)
        val recording = IslandIdentity.modeTint(IslandMode.RECORDING)
        assertEquals(IslandIdentity.TIMER, countdown)
        assertEquals(IslandIdentity.STOPWATCH, stopwatch)
        val all = listOf(countdown!!, stopwatch!!, download!!, charging!!, hotspot!!, recording!!)
        assertEquals("Each quiet activity must have a clear identity", all.size, all.toSet().size)
        assertEquals(recording, IslandIdentity.modeTint(IslandMode.RECORDING))
        assertTrue(IslandIdentity.usesGlyph(IslandMode.TIMER))
        assertTrue(IslandIdentity.usesGlyph(IslandMode.DOWNLOAD))
        assertTrue(IslandIdentity.usesGlyph(IslandMode.CHARGING))
        assertTrue(IslandIdentity.usesGlyph(IslandMode.HOTSPOT))
        assertTrue(IslandIdentity.usesGlyph(IslandMode.RECORDING))
        assertNotEquals(null, IslandIdentity.modeTint(IslandMode.TIMER, countdown = true))
    }

    @Test fun readableAccentsSitInTheContrastWindow() {
        for (color in listOf(
            0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFE05A7A.toInt(), 0xFF1DB954.toInt(),
            0xFF1050A0.toInt(), 0xFFFF453A.toInt(), 0xFFB05CFF.toInt(),
        )) {
            val safe = IslandIdentity.readable(color)
            val l = IslandIdentity.luminance(safe)
            assertTrue("luma $l for ${Integer.toHexString(color)}", l in 0.33f..0.67f)
            assertEquals(0xFF, (safe ushr 24) and 0xFF)
        }
    }

    @Test fun readableLeavesInRangeColoursAlone() {
        val calm = 0xFF6FA8FF.toInt()
        assertEquals(calm, IslandIdentity.readable(calm))
    }
}
