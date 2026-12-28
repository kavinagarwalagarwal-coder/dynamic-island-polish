package com.dynamicdroid.app

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

/** One button a call card can offer. */
enum class CallControl { SPEAKER, MUTE, END, ANSWER, DECLINE, HOLD, RESUME, KEYPAD, OTHER }

/**
 * Pure rules for the call card: which button a notification label means, what the status line
 * says, and which buttons a state gets. Kept free of Android so the JVM tests can check it.
 */
object CallControls {
    private val answerWords = listOf("answer", "accept")
    private val declineWords = listOf("decline", "reject")
    private val endWords = listOf("hang up", "hangup", "end call", "disconnect")

    /** The control a notification action label stands for. */
    fun controlOf(label: String): CallControl {
        val l = label.lowercase()
        return when {
            l.contains("speaker") || l.contains("audio output") || l.contains("route") -> CallControl.SPEAKER
            l.contains("unmute") || l.contains("mute") -> CallControl.MUTE
            declineWords.any { l.contains(it) } -> CallControl.DECLINE
            answerWords.any { l.contains(it) } -> CallControl.ANSWER
            endWords.any { l.contains(it) } || l == "end" -> CallControl.END
            l.contains("hold") -> CallControl.HOLD
            l.contains("resume") -> CallControl.RESUME
            l.contains("keypad") || l.contains("dial") -> CallControl.KEYPAD
            else -> CallControl.OTHER
        }
    }

    /**
     * True when the label says the feature is already on, so the button shows a lit state.
     * "Unmute" is what a dialer offers while the call is muted.
     */
    fun isActive(control: CallControl, label: String): Boolean = when (control) {
        CallControl.MUTE -> label.contains("unmute", ignoreCase = true)
        CallControl.SPEAKER -> label.contains("speaker off", ignoreCase = true) ||
            label.contains("earpiece", ignoreCase = true)
        else -> false
    }

    /** The line under the name: "Incoming call", "Calling…", "Connected · 1:04". */
    fun status(state: CallState?, duration: String?): String = when (state) {
        CallState.INCOMING -> "Incoming call"
        CallState.CALLING -> duration ?: "Calling…"
        CallState.ACTIVE -> if (duration != null) "Connected · $duration" else "Connected"
        null -> duration.orEmpty()
    }

    /** True when the card should offer a speaker or mute button of its own. */
    fun offersAudio(state: CallState?, canRoute: Boolean): Boolean = state != CallState.INCOMING && canRoute

    /**
     * The buttons for a state, in reading order. Incoming calls answer and decline; a live call
     * gets speaker, mute and end. Missing controls are left out, never drawn dead.
     */
    fun row(state: CallState?, has: (CallControl) -> Boolean): List<CallControl> = when (state) {
        CallState.INCOMING -> listOf(CallControl.DECLINE, CallControl.ANSWER).filter(has)
        else -> listOf(CallControl.SPEAKER, CallControl.MUTE, CallControl.END).filter(has)
    }
}

/**
 * Real audio work behind the speaker and mute buttons, through AudioManager. Call apps own the
 * telecom session, so the island changes the phone's communication route and microphone mute
 * itself (normal permission MODIFY_AUDIO_SETTINGS). No call is ever ended from here: the end
 * button fires the phone app's own Hang up action instead.
 */
object CallAudio {
    data class State(val speakerOn: Boolean, val muted: Boolean, val canRoute: Boolean)

    // The in-app preview has no call, so its buttons act out the change on these values.
    @Volatile private var demoSpeaker = false
    @Volatile private var demoMuted = false

    private fun manager(context: Context) = context.getSystemService(AudioManager::class.java)

    fun read(context: Context, demo: Boolean = false): State {
        if (demo) return State(demoSpeaker, demoMuted, true)
        val am = manager(context) ?: return State(false, false, false)
        val inCall = am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION
        val speaker = if (Build.VERSION.SDK_INT >= 31) {
            am.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        } else {
            legacySpeakerOn(am)
        }
        val muted = runCatching { am.isMicrophoneMute }.getOrDefault(false)
        return State(speaker, muted, inCall)
    }

    /** Flips the phone's speaker route. Returns true when the route really changed. */
    fun toggleSpeaker(context: Context, demo: Boolean = false): Boolean {
        if (demo) {
            demoSpeaker = !demoSpeaker
            return true
        }
        val am = manager(context) ?: return false
        val on = !read(context).speakerOn
        return runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                val type = if (on) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                val device = am.availableCommunicationDevices.firstOrNull { it.type == type } ?: return false
                am.setCommunicationDevice(device)
            }
            legacySpeaker(am, on)
            true
        }.getOrDefault(false)
    }

    /** Flips the phone's microphone mute. Returns true when the change went through. */
    fun toggleMute(context: Context, demo: Boolean = false): Boolean {
        if (demo) {
            demoMuted = !demoMuted
            return true
        }
        val am = manager(context) ?: return false
        val muted = runCatching { am.isMicrophoneMute }.getOrDefault(false)
        return runCatching {
            legacyMute(am, !muted)
            true
        }.getOrDefault(false)
    }

    // These three setters left the public API after Android 12 but still work during calls;
    // the recommended replacement only exists for apps that own the communication session.
    @Suppress("DEPRECATION")
    private fun legacySpeakerOn(am: AudioManager) = am.isSpeakerphoneOn

    @Suppress("DEPRECATION")
    private fun legacySpeaker(am: AudioManager, on: Boolean) {
        am.isSpeakerphoneOn = on
    }

    @Suppress("DEPRECATION")
    private fun legacyMute(am: AudioManager, on: Boolean) {
        am.isMicrophoneMute = on
    }
}
