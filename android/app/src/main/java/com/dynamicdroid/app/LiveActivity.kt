package com.dynamicdroid.app

import android.app.PendingIntent
import android.app.RemoteInput
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

enum class IslandMode {
    MUSIC, CALL, TIMER, NAVIGATION, CHARGING, MESSAGE, DEVICE, DOWNLOAD, ALARM, RINGER,
    /** A short system notice: Wi-Fi, low battery, unplugged, airplane mode, USB, alarm set, paid. */
    EVENT,
    /** The flashlight is on. */
    TORCH,
    /** The next alarm is within 12 hours: when you wake up and how much sleep is left. */
    SLEEP,
    /** Tapping the resting pill: the time, date and battery, with quick buttons. */
    HOME,
    /** An app's live trip, order, score or flight, and the hotspot. */
    LIVE,
    /** A delivery, grocery, parcel or ride order with steps and an ETA. */
    ORDER,
    /** Screen or voice recording in progress. */
    RECORDING,
    // From the polished island branch: one-glyph pings, hardware keys and privacy dots.
    FACE_ID, AIRPODS, AIRDROP, HOTSPOT, CONNECT, SILENT, UNLOCK, BRIGHTNESS,
    CAMERA, MICROPHONE, LOW_BATTERY, FACE_FAIL, WATCH, CAR, STANDBY, CAST,
    /** An app actively recording audio (Voice Memos analogue): a live activity, not a ping. */
    VOICE_MEMO,
}

/** Presentation classification for the merged island, kept pure so the JVM harness can check it. */
object IslandScenarios {
    fun isPing(mode: IslandMode): Boolean = mode == IslandMode.FACE_ID ||
        mode == IslandMode.AIRPODS || mode == IslandMode.AIRDROP ||
        mode == IslandMode.CONNECT || mode == IslandMode.SILENT ||
        mode == IslandMode.UNLOCK || mode == IslandMode.CAMERA ||
        mode == IslandMode.MICROPHONE || mode == IslandMode.LOW_BATTERY ||
        mode == IslandMode.FACE_FAIL || mode == IslandMode.WATCH || mode == IslandMode.CAR ||
        mode == IslandMode.STANDBY || mode == IslandMode.CAST

    fun isBar(mode: IslandMode): Boolean = mode == IslandMode.BRIGHTNESS

    fun isAlert(mode: IslandMode): Boolean = mode == IslandMode.RECORDING ||
        mode == IslandMode.AIRDROP || mode == IslandMode.FACE_ID ||
        mode == IslandMode.FACE_FAIL || mode == IslandMode.LOW_BATTERY

    fun isTransient(mode: IslandMode): Boolean = mode == IslandMode.MESSAGE ||
        mode == IslandMode.CHARGING || isPing(mode) || isBar(mode)

    fun isCapture(mode: IslandMode): Boolean =
        mode == IslandMode.RECORDING || mode == IslandMode.VOICE_MEMO
}

/** The little picture an event island shows. */
enum class Glyph { WIFI, WIFI_OFF, BATTERY_LOW, UNPLUGGED, PLANE, USB, UNLOCK, BRIGHTNESS, ALARM, PAY, TORCH, MOON, STOPWATCH, CAMERA,
    HOTSPOT, SCREEN, MIC, CRICKET }

/** What the ringer switch or Do Not Disturb just changed to. */
enum class RingerState { RING, VIBRATE, SILENT, DND_ON, DND_OFF }

/** Incoming rings, Calling while an outgoing call connects, Active once the call timer runs. */
enum class CallState { INCOMING, CALLING, ACTIVE }

data class IslandAction(val label: String, val intent: PendingIntent)

/** A notification's own reply action; the island sends typed text back through it. */
data class ReplyAction(val label: String, val intent: PendingIntent, val remoteInput: RemoteInput)

/** One thing the island can show. Built by the notification listener, drawn by IslandView. */
data class LiveActivity(
    val key: String,
    val packageName: String,
    val mode: IslandMode,
    val title: String,
    val subtitle: String,
    val appLabel: String,
    val appIcon: Bitmap?,
    /** Album art for music, sender/caller photo for messages and calls. */
    val artwork: Bitmap?,
    val accent: Int,
    val contentIntent: PendingIntent? = null,
    val actions: List<IslandAction> = emptyList(),
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val positionUpdatedAt: Long = SystemClock.elapsedRealtime(),
    val playbackSpeed: Float = 1f,
    val durationMs: Long = 0L,
    val hasMediaSession: Boolean = false,
    /** Wall-clock base (System.currentTimeMillis) for calls, timers and stopwatches. */
    val chronometerBase: Long? = null,
    val chronometerCountDown: Boolean = false,
    val pausedTimerMs: Long? = null,
    /** Monotonic deadline: changing the phone's wall clock cannot jump the digits. */
    val clockBaseElapsed: Long? = chronometerBase?.let {
        SystemClock.elapsedRealtime() + (it - System.currentTimeMillis())
    },
    /** 0..1 for downloads and device battery; null when unknown or indeterminate. */
    val progress: Float? = null,
    val callState: CallState? = null,
    val reply: ReplyAction? = null,
    /** Device islands: true for a disconnect ("Bluetooth lost"). */
    val lost: Boolean = false,
    /** Ringer islands: which state the phone just switched to. */
    val ringer: RingerState? = null,
    /** Event islands: which picture to show. */
    val glyph: Glyph? = null,
    /** Sleep island: when the alarm rings (wall clock, ms). */
    val alarmAt: Long? = null,
    /** A third line: a navigation step's ETA and distance, a live update's sub text. */
    val detail: String = "",
    /** The few characters the small island shows for a live update ("5 min", "2-1"). */
    val shortText: String? = null,
    /** A two-team match: drawn as a sports scoreboard, one team each side of the camera. */
    val scoreboard: Scoreboard? = null,
    /** 0..1 fill for the brightness bar and the recording level meter. */
    val level: Float = 0f,
    /** Battery charge for the charging card, straight from BatteryManager. */
    val batteryPercent: Int? = null,
    /** Platform time-to-full in minutes, null when the platform cannot estimate it. */
    val chargeMinutes: Int? = null,
    /** Order tracking: steps, the current step, ETA and track fill. Null for other activities. */
    val order: OrderInfo? = null,
) {
    val isPing: Boolean get() = IslandScenarios.isPing(mode)
    val isBar: Boolean get() = IslandScenarios.isBar(mode)
    val isAlert: Boolean get() = IslandScenarios.isAlert(mode)

    val isTransient: Boolean get() = mode == IslandMode.MESSAGE || mode == IslandMode.CHARGING ||
        mode == IslandMode.DEVICE || mode == IslandMode.RINGER ||
        mode == IslandMode.EVENT || mode == IslandMode.HOME || isPing || isBar

    fun livePositionMs(now: Long = SystemClock.elapsedRealtime()): Long {
        val p = if (isPlaying) positionMs + ((now - positionUpdatedAt) * playbackSpeed).toLong() else positionMs
        return if (durationMs > 0L) p.coerceIn(0L, durationMs) else p.coerceAtLeast(0L)
    }

    fun clockMs(now: Long = SystemClock.elapsedRealtime()): Long? =
        pausedTimerMs ?: clockBaseElapsed?.let { ClockTimeline.remaining(it, now, chronometerCountDown) }

    fun chronometerText(): String? = clockMs()?.let { ClockTimeline.display(it, chronometerCountDown) }
}

fun formatDuration(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
    else "$m:${s.toString().padStart(2, '0')}"
}

/**
 * The selected remote audio or cast route, as Android's MediaRouter reports it. Null means
 * playback is local, which is every state the emulator can reach; the music card only draws
 * a route row when a remote route genuinely exists.
 */
object MediaRoutes {
    @Volatile var remoteAudio: String? = null
    @Volatile var remoteDisplay: String? = null

    val any: String? get() = remoteAudio ?: remoteDisplay
}

/**
 * In-process hand-off between the notification listener and the overlay service.
 * Both run in the same process, so objects (and bitmaps) are passed directly instead of
 * being serialised through broadcasts on every update.
 */
object IslandBus {
    const val MEDIA_TOGGLE = "toggle"
    const val MEDIA_PREVIOUS = "previous"
    const val MEDIA_NEXT = "next"
    const val MEDIA_SEEK = "seek"

    interface Listener {
        fun onActivity(activity: LiveActivity)
        fun onRemoved(key: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private val ongoing = LinkedHashMap<String, LiveActivity>()

    var listener: Listener? = null
        set(value) {
            field = value
            // Replay only through the quiet filter, so a stale noisy activity can never come back.
            value?.let { l -> ongoing.values.lastOrNull { IslandQuiet.keeps(it) }?.let(l::onActivity) }
            ongoing.entries.removeAll { !IslandQuiet.keeps(it.value) }
        }

    /** Set by the overlay service; told when notification access connects or drops. */
    var listenerChanged: (() -> Unit)? = null

    fun notifyListenerChanged() = main.post { listenerChanged?.invoke() }

    /** Set by the notification listener; returns true when a media session handled it. */
    var mediaControl: ((command: String, positionMs: Long?) -> Boolean)? = null

    /**
     * Debug probe: logs the overlay's own AccessibilityNodeInfo, the exact data TalkBack reads.
     * uiautomator's dump does not include overlay windows on this image, so this is the check.
     */
    var probe: (() -> Unit)? = null

    fun post(activity: LiveActivity) = main.post {
        // Quiet system chatter (ringer, Wi-Fi, connected devices) stops here, so no source can
        // put it back on the island.
        if (!IslandQuiet.keeps(activity)) return@post
        if (activity.key !in muted) {
            if (!activity.isTransient) {
                ongoing.remove(activity.key)
                ongoing[activity.key] = activity
            }
            listener?.onActivity(activity)
            if (activity.mode == IslandMode.MUSIC) MusicCenter.fromIsland(activity)
        }
    }

    fun remove(key: String) = main.post {
        ongoing.remove(key)
        muted.remove(key)
        listener?.onRemoved(key)
        MusicCenter.removedFromIsland(key)
    }

    /** Swiped away on the island: ignore further updates until the notification is removed. */
    private val muted = HashSet<String>()

    fun forget(key: String) = main.post {
        ongoing.remove(key)
        muted.add(key)
        listener?.onRemoved(key)
    }

    fun latestOngoing(): LiveActivity? = ongoing.values.lastOrNull()
    fun allOngoing(): List<LiveActivity> = ongoing.values.toList()
}
