package com.dynamicdroid.app

/**
 * Haptic feedback behind an interface so gesture outcomes can be unit-tested with no actuator.
 *
 * The app's only implementation is [ViewHaptics]; the JVM harness uses [NoOpHaptics] and a
 * recording fake to assert *which* gesture ends in *which* pattern.
 */
interface Haptics {
    /** Light tick: expand, collapse, cycle, swap, seek. */
    fun tick()

    /** Firmer confirmation: dismissing a live activity. */
    fun firm()
}

/** No actuator, no-op: emulators, tests, and devices where touch feedback is off. */
object NoOpHaptics : Haptics {
    override fun tick() = Unit
    override fun firm() = Unit
}

/** What a finished gesture is worth feeling. Pure, so it is testable off-device. */
enum class HapticPlan { TICK, FIRM }

enum class IslandGesture { EXPAND, COLLAPSE, DISMISS, CYCLE, SWAP, SEEK }

object HapticPolicy {
    /**
     * Expand, collapse, cycle, swap and seek are cues that something changed; a dismiss is
     * destructive (the activity leaves the island), so it gets the firmer pattern.
     */
    fun plan(gesture: IslandGesture): HapticPlan = when (gesture) {
        IslandGesture.DISMISS -> HapticPlan.FIRM
        IslandGesture.EXPAND,
        IslandGesture.COLLAPSE,
        IslandGesture.CYCLE,
        IslandGesture.SWAP,
        IslandGesture.SEEK,
        -> HapticPlan.TICK
    }

    /** Run the planned feedback through whichever [haptics] implementation is installed. */
    fun emit(gesture: IslandGesture, haptics: Haptics) {
        when (plan(gesture)) {
            HapticPlan.TICK -> haptics.tick()
            HapticPlan.FIRM -> haptics.firm()
        }
    }
}
