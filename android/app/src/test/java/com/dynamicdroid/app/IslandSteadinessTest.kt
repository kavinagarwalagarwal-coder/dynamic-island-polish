package com.dynamicdroid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A removed live card waits a moment for the app to re-post its notification. These tests cover
 * the real-phone case where a player refreshes a notification by cancelling and posting it again:
 * the card must stay up, and the cooldown must not treat the refresh as a new activity.
 */
class IslandSteadinessTest {

    private fun grace() = IslandEndGrace(graceMs = 1_500L)

    @Test fun removedCardStaysUpInsideTheGraceWindow() {
        val g = grace()
        g.hold("music", "com.player", IslandMode.MUSIC, now = 1_000L)
        assertTrue("Card is held right after the removal", g.expired(1_000L).isEmpty())
        assertTrue("Card is still held before the window closes", g.expired(2_499L).isEmpty())
        assertEquals(listOf("music"), g.expired(2_500L))
        assertEquals(0, g.waiting())
    }

    @Test fun repostWithTheSameKeyKeepsTheCard() {
        val g = grace()
        g.hold("music", "com.player", IslandMode.MUSIC, now = 1_000L)
        assertEquals(listOf("music"), g.revive("music", "com.player", IslandMode.MUSIC))
        assertEquals("Nothing waits after the re-post", 0, g.waiting())
        assertTrue("The revived card never ends", g.expired(60_000L).isEmpty())
    }

    @Test fun repostWithANewNotificationIdIsTheSameCard() {
        val g = grace()
        g.hold("0|com.player|1|null|USER", "com.player", IslandMode.MUSIC, now = 1_000L)
        assertEquals(
            "A refresh with a new key replaces the held card",
            listOf("0|com.player|1|null|USER"),
            g.revive("0|com.player|2|null|USER", "com.player", IslandMode.MUSIC),
        )
        assertEquals(0, g.waiting())
    }

    @Test fun anotherKindOfActivityFromTheSameAppIsNotARePost() {
        val g = grace()
        g.hold("timer", "com.player", IslandMode.TIMER, now = 1_000L)
        assertTrue("Music is not the held timer", g.revive("music", "com.player", IslandMode.MUSIC).isEmpty())
        assertEquals("The timer still waits for its own re-post", 1, g.waiting())
    }

    @Test fun anotherAppIsNotARePost() {
        val g = grace()
        g.hold("music", "com.player", IslandMode.MUSIC, now = 1_000L)
        assertTrue(g.revive("music-other", "com.other", IslandMode.MUSIC).isEmpty())
        assertEquals(1, g.waiting())
    }

    @Test fun aSecondHoldDoesNotMoveTheDeadline() {
        val g = grace()
        g.hold("music", "com.player", IslandMode.MUSIC, now = 1_000L)
        g.hold("music", "com.player", IslandMode.MUSIC, now = 2_000L)
        assertEquals("The first removal decides when the card ends", listOf("music"), g.expired(2_500L))
    }

    @Test fun clearDropsEveryHeldCard() {
        val g = grace()
        g.hold("music", "com.player", IslandMode.MUSIC, now = 1_000L)
        g.hold("timer", "com.clock", IslandMode.TIMER, now = 1_000L)
        g.clear()
        assertEquals(0, g.waiting())
        assertTrue(g.expired(60_000L).isEmpty())
    }
}
