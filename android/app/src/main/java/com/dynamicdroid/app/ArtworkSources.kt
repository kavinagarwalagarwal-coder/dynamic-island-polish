package com.dynamicdroid.app

/**
 * Where an album cover can come from, in the order the listener must try them.
 *
 * Real players differ: some put a bitmap in the media session metadata, some only a content URI,
 * some only the notification's large icon. The order is pure data so a JVM test can lock it in.
 */
internal enum class ArtworkSource { METADATA_ART, METADATA_URI, LARGE_ICON, DISPLAY_ICON }

internal object ArtworkSources {
    /**
     * Cover first, then the session URI, then the notification large icon. The display icon is
     * last because some apps put their own logo there, not the album cover.
     */
    fun order(
        hasMetadataArt: Boolean,
        hasMetadataUri: Boolean,
        hasLargeIcon: Boolean,
        hasDisplayIcon: Boolean,
    ): List<ArtworkSource> = buildList {
        if (hasMetadataArt) add(ArtworkSource.METADATA_ART)
        if (hasMetadataUri) add(ArtworkSource.METADATA_URI)
        if (hasLargeIcon) add(ArtworkSource.LARGE_ICON)
        if (hasDisplayIcon) add(ArtworkSource.DISPLAY_ICON)
    }
}
