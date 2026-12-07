package com.dynamicdroid.app

/** Everything the island can show, including the system-catalogue pings and hardware keys. */
enum class IslandMode {
    MUSIC, CALL, TIMER, NAVIGATION, CHARGING, MESSAGE,
    // One-glyph pings, bar-and-glyph hardware keys, alerts.
    FACE_ID, AIRPODS, AIRDROP, RECORDING, HOTSPOT, CONNECT, SILENT, UNLOCK,
    VOLUME, BRIGHTNESS,
    // Privacy indicators and the low-battery alert.
    CAMERA, MICROPHONE, LOW_BATTERY,
    // Catalogue pings added for the iPhone catalogue's remaining entries.
    // Face ID failure and a cast starting have no public Android source (debug paths);
    // a wearable and car mode do (Bluetooth device class, ACTION_ENTER_CAR_MODE);
    // StandBy's analogue is "charging while docked/screen-off".
    FACE_FAIL, WATCH, CAR, STANDBY, CAST,
    // An app actively recording audio (Voice Memos analogue): a live activity, not a ping.
    VOICE_MEMO,
}

/** Presentation classification, kept pure so the JVM harness can check it. */
object IslandScenarios {
    // Screen recording carries a running clock, so it is a compact live row, not a 3 s ping.
    fun isPing(mode: IslandMode): Boolean = mode == IslandMode.FACE_ID ||
        mode == IslandMode.AIRPODS || mode == IslandMode.AIRDROP ||
        mode == IslandMode.HOTSPOT || mode == IslandMode.CONNECT || mode == IslandMode.SILENT ||
        mode == IslandMode.UNLOCK || mode == IslandMode.CAMERA ||
        mode == IslandMode.MICROPHONE || mode == IslandMode.LOW_BATTERY ||
        mode == IslandMode.FACE_FAIL || mode == IslandMode.WATCH || mode == IslandMode.CAR ||
        mode == IslandMode.STANDBY || mode == IslandMode.CAST

    fun isBar(mode: IslandMode): Boolean = mode == IslandMode.VOLUME || mode == IslandMode.BRIGHTNESS

    fun isAlert(mode: IslandMode): Boolean = mode == IslandMode.RECORDING ||
        mode == IslandMode.HOTSPOT || mode == IslandMode.AIRDROP || mode == IslandMode.FACE_ID ||
        mode == IslandMode.FACE_FAIL || mode == IslandMode.LOW_BATTERY

    fun isTransient(mode: IslandMode): Boolean = mode == IslandMode.MESSAGE ||
        mode == IslandMode.CHARGING || isPing(mode) || isBar(mode)

    /** Live activities that stay in the island while the underlying capture is running. */
    fun isCapture(mode: IslandMode): Boolean =
        mode == IslandMode.RECORDING || mode == IslandMode.VOICE_MEMO
}
