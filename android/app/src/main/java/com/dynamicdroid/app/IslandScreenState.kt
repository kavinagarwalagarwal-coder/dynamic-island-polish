package com.dynamicdroid.app

/**
 * When the island must stay off the screen: the phone is locked (keyguard showing) or its screen
 * is off. One rule, read by the overlay service on every render, so no style can be left visible
 * over the lock screen.
 */
object IslandScreenState {
    /**
     * @param keyguardLocked the lock screen is showing, even with the screen on
     * @param screenInteractive the display is on and the user can touch it
     */
    fun hidesForLock(keyguardLocked: Boolean, screenInteractive: Boolean): Boolean =
        keyguardLocked || !screenInteractive
}
