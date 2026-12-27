package com.dynamicdroid.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ArtworkSourcesTest {
    @Test fun coverIsReadBeforeUriLargeIconAndDisplayIcon() {
        assertEquals(
            listOf(
                ArtworkSource.METADATA_ART,
                ArtworkSource.METADATA_URI,
                ArtworkSource.LARGE_ICON,
                ArtworkSource.DISPLAY_ICON,
            ),
            ArtworkSources.order(true, true, true, true),
        )
    }

    @Test fun absentSourcesAreSkipped() {
        assertEquals(
            listOf(ArtworkSource.METADATA_URI, ArtworkSource.LARGE_ICON),
            ArtworkSources.order(false, true, true, false),
        )
        assertEquals(emptyList<ArtworkSource>(), ArtworkSources.order(false, false, false, false))
    }

    @Test fun missingCoverFallsBackToIconThenMaterialAccent() {
        val icon = 0xFF35B8C8.toInt()
        val material = 0xFFB4A7FF.toInt()
        assertEquals(icon, IslandIdentity.musicTint(null, icon, material))
        assertEquals(material, IslandIdentity.musicTint(null, null, material))
    }
}
