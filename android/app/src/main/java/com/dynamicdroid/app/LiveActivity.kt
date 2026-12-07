package com.dynamicdroid.app

import android.app.PendingIntent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

data class IslandAction(val label: String, val intent: PendingIntent)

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
    /** 0..1 fill for the volume/brightness bar and the recording level meter. */
    val level: Float = 0f,
    /** Battery charge for the charging card, straight from BatteryManager. */
    val batteryPercent: Int? = null,
    /** Platform time-to-full in minutes, null when the platform cannot estimate it. */
    val chargeMinutes: Int? = null,
) {
    /** System pings pop in as the 36.67 pt circle and leave after their dwell. */
    val isPing: Boolean get() = IslandScenarios.isPing(mode)

    /** Hardware keys show a thin bar inside the pill, glyph in the leading slot. */
    val isBar: Boolean get() = IslandScenarios.isBar(mode)

    /** Alerts interrupt whatever is live, so it detaches for the dwell. */
    val isAlert: Boolean get() = IslandScenarios.isAlert(mode)

    val isTransient: Boolean get() = IslandScenarios.isTransient(mode)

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
 * In-process hand-off between the notification listener and the overlay service.
 * Both run in the same process, so objects (and bitmaps) are passed directly instead of
 * being serialised through broadcasts on every update.
 */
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
            value?.let { l -> ongoing.values.lastOrNull()?.let(l::onActivity) }
        }

    /** Set by the notification listener; returns true when a media session handled it. */
    var mediaControl: ((command: String, positionMs: Long?) -> Boolean)? = null

    /**
     * Debug probe: logs the overlay's own AccessibilityNodeInfo, the exact data TalkBack reads.
     * uiautomator's dump does not include overlay windows on this image, so this is the check.
     */
    var probe: (() -> Unit)? = null

    fun post(activity: LiveActivity) = main.post {
        if (activity.key !in muted) {
            if (!activity.isTransient) {
                ongoing.remove(activity.key)
                ongoing[activity.key] = activity
            }
            listener?.onActivity(activity)
        }
    }

    fun remove(key: String) = main.post {
        ongoing.remove(key)
        muted.remove(key)
        listener?.onRemoved(key)
    }

    /** Swiped away on the island: ignore further updates until the notification is removed. */
    private val muted = HashSet<String>()

    fun forget(key: String) = main.post {
        ongoing.remove(key)
        muted.add(key)
        listener?.onRemoved(key)
    }

    fun latestOngoing(): LiveActivity? = ongoing.values.lastOrNull()
}
