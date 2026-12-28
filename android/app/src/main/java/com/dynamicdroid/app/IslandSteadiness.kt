package com.dynamicdroid.app

/**
 * Keeps a live card steady when its app refreshes the notification behind it.
 *
 * Music players and timers often refresh a live notification by cancelling it and posting it
 * again. The island used to end the card on the removal, so the bottom bar faded out and back in
 * ("it comes and goes"), and the 60-second cooldown then treated the re-post as a new activity
 * and kept it away. A removed card now ends only when the app does not post it again inside the
 * grace window.
 *
 * Time is passed in, so a unit test drives this without a phone or a clock.
 */
internal class IslandEndGrace(val graceMs: Long = REPOST_GRACE_MS) {

    private data class Held(
        val key: String,
        val packageName: String,
        val mode: IslandMode?,
        val until: Long,
    )

    private val held = ArrayList<Held>()

    /** The notification of [key] was removed: keep its card up for the grace window. */
    fun hold(key: String, packageName: String, mode: IslandMode?, now: Long) {
        if (held.any { it.key == key }) return
        held += Held(key, packageName, mode, now + graceMs)
    }

    /**
     * A post arrived. Returns the held keys that it replaces: the same key, or the same app and
     * kind of activity (a refresh with a new notification id). These cards end now.
     */
    fun revive(key: String, packageName: String, mode: IslandMode?): List<String> {
        val same = held.filter { it.key == key || (it.packageName == packageName && it.mode == mode) }
        held.removeAll(same)
        return same.map { it.key }
    }

    /** Keys whose grace window has passed: those activities really ended. */
    fun expired(now: Long): List<String> {
        val done = held.filter { it.until <= now }
        held.removeAll(done)
        return done.map { it.key }
    }

    /** How many cards still wait for a possible re-post. */
    fun waiting(): Int = held.size

    fun clear() = held.clear()

    companion object {
        /** Long enough for a cancel-and-repost pair, short enough that an end still feels prompt. */
        const val REPOST_GRACE_MS = 1_500L
    }
}
