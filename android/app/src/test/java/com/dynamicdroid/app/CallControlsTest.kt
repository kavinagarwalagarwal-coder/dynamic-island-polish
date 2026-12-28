package com.dynamicdroid.app

import org.junit.Assert.*
import org.junit.Test

class CallControlsTest {
    @Test fun notificationLabelsBecomeTheRightButton() {
        assertEquals(CallControl.SPEAKER, CallControls.controlOf("Speaker"))
        assertEquals(CallControl.SPEAKER, CallControls.controlOf("Audio output"))
        assertEquals(CallControl.MUTE, CallControls.controlOf("Mute"))
        assertEquals(CallControl.MUTE, CallControls.controlOf("Unmute"))
        assertEquals(CallControl.ANSWER, CallControls.controlOf("Answer"))
        assertEquals(CallControl.ANSWER, CallControls.controlOf("Accept"))
        assertEquals(CallControl.DECLINE, CallControls.controlOf("Decline"))
        assertEquals(CallControl.DECLINE, CallControls.controlOf("Reject"))
        assertEquals(CallControl.END, CallControls.controlOf("Hang up"))
        assertEquals(CallControl.END, CallControls.controlOf("End call"))
        assertEquals(CallControl.END, CallControls.controlOf("Hangup"))
        assertEquals(CallControl.END, CallControls.controlOf("Disconnect"))
        assertEquals(CallControl.HOLD, CallControls.controlOf("Hold"))
        assertEquals(CallControl.KEYPAD, CallControls.controlOf("Keypad"))
        assertEquals(CallControl.OTHER, CallControls.controlOf("Message"))
    }

    @Test fun unmuteMeansTheCallIsAlreadyMuted() {
        // A dialer offers "Unmute" only while the microphone is off.
        assertTrue(CallControls.isActive(CallControl.MUTE, "Unmute"))
        assertFalse(CallControls.isActive(CallControl.MUTE, "Mute"))
        assertTrue(CallControls.isActive(CallControl.SPEAKER, "Speaker off"))
        assertFalse(CallControls.isActive(CallControl.SPEAKER, "Speaker"))
    }

    @Test fun statusLineTellsTheCallApart() {
        assertEquals("Incoming call", CallControls.status(CallState.INCOMING, "0:12"))
        assertEquals("Calling…", CallControls.status(CallState.CALLING, null))
        assertEquals("0:09", CallControls.status(CallState.CALLING, "0:09"))
        assertEquals("Connected · 1:04", CallControls.status(CallState.ACTIVE, "1:04"))
        assertEquals("Connected", CallControls.status(CallState.ACTIVE, null))
        assertEquals("", CallControls.status(null, null))
    }

    @Test fun ringingOffersDeclineAndAnswerOnlyWhenThePhoneHasThem() {
        val all = setOf(CallControl.DECLINE, CallControl.ANSWER)
        assertEquals(listOf(CallControl.DECLINE, CallControl.ANSWER),
            CallControls.row(CallState.INCOMING) { it in all })
        assertEquals(listOf(CallControl.ANSWER),
            CallControls.row(CallState.INCOMING) { it == CallControl.ANSWER })
        // A dialer that only publishes Hang up still gets one real button, never a dead one.
        assertEquals(emptyList<CallControl>(),
            CallControls.row(CallState.INCOMING) { false })
    }

    @Test fun liveCallGetsSpeakerMuteAndEnd() {
        val all = CallControl.entries.toSet()
        assertEquals(
            listOf(CallControl.SPEAKER, CallControl.MUTE, CallControl.END),
            CallControls.row(CallState.ACTIVE) { it in all },
        )
        // No end action: the call card must not draw a red button that does nothing.
        assertEquals(
            listOf(CallControl.SPEAKER, CallControl.MUTE),
            CallControls.row(CallState.ACTIVE) { it != CallControl.END },
        )
    }

    @Test fun audioButtonsAreNotOfferedToARingingCall() {
        assertFalse(CallControls.offersAudio(CallState.INCOMING, canRoute = true))
        assertTrue(CallControls.offersAudio(CallState.ACTIVE, canRoute = true))
        assertTrue(CallControls.offersAudio(CallState.CALLING, canRoute = true))
        // Outside a call AudioManager has no route to change, so the buttons stay away.
        assertFalse(CallControls.offersAudio(CallState.ACTIVE, canRoute = false))
    }
}
