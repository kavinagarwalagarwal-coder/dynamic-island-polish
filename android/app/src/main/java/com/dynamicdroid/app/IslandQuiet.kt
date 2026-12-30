package com.dynamicdroid.app

/**
 * Pills made of system chatter, and the one place that keeps them off the island.
 *
 * Ringer and silent changes, Wi-Fi on/off, headphones and watches connecting or dropping: these
 * say nothing the user asked to see, and they pushed the real cards out of the way. Every activity
 * passes [keeps] before it can reach the overlay, so a source cannot bring one back by mistake.
 * The work that matters still passes: music, calls, timers, downloads, charging, screen and voice
 * recording, navigation, alarms and app live cards.
 */
internal object IslandQuiet {

    /** Only chatter: never shown on the island. */
    private val noisy = setOf(
        IslandMode.RINGER,
        IslandMode.SILENT,
        IslandMode.EVENT,
        IslandMode.DEVICE,
        IslandMode.CONNECT,
        IslandMode.AIRPODS,
        IslandMode.WATCH,
        IslandMode.CAR,
        IslandMode.CAST,
        IslandMode.STANDBY,
        IslandMode.UNLOCK,
    )

    /** The live work the island must always be able to show. */
    val ongoing = setOf(
        IslandMode.MUSIC,
        IslandMode.CALL,
        IslandMode.TIMER,
        IslandMode.DOWNLOAD,
        IslandMode.CHARGING,
        IslandMode.RECORDING,
        IslandMode.VOICE_MEMO,
        IslandMode.NAVIGATION,
        IslandMode.ALARM,
        IslandMode.LIVE,
        IslandMode.ORDER,
        IslandMode.MESSAGE,
    )

    fun isNoisy(mode: IslandMode): Boolean = mode in noisy

    /** True when this activity may reach the island. */
    fun keeps(mode: IslandMode): Boolean = !isNoisy(mode)

    fun keeps(activity: LiveActivity): Boolean = keeps(activity.mode)
}
