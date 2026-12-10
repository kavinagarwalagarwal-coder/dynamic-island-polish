package com.dynamicdroid.app

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process

/**
 * Tells the island which app is on screen, so a live activity hides while its app is open
 * and flies into the island when you swipe away from it (like iOS).
 * Needs "Usage access"; without it the island simply always shows the activity.
 *
 * The usage query is a binder round-trip into the system's usage database, so it runs on its own
 * background thread — never on the main thread — and it stops while the screen is off, when no
 * app can be coming to the foreground.
 */
class ForegroundWatcher(private val context: Context, private val onChange: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private var thread: HandlerThread? = null
    private var worker: Handler? = null
    private var last: String? = null
    private var since = 0L
    private var running = false
    private var screenOn = true

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            poll()
            if (running && screenOn) worker?.postDelayed(this, POLL_MS)
        }
    }

    fun start() {
        if (running || !hasPermission(context)) return
        running = true
        since = System.currentTimeMillis() - 60_000L
        val t = HandlerThread("island-foreground", Process.THREAD_PRIORITY_BACKGROUND)
        t.start()
        thread = t
        worker = Handler(t.looper)
        worker?.post(tick)
    }

    fun stop() {
        running = false
        worker?.removeCallbacksAndMessages(null)
        thread?.quitSafely()
        thread = null
        worker = null
    }

    /** Screen off means no app can move to the foreground: pause the poll, resume on wake-up. */
    fun setScreenOn(on: Boolean) {
        if (on == screenOn) return
        screenOn = on
        val w = worker ?: return
        w.removeCallbacks(tick)
        if (!running) return
        if (on) {
            // Only the time since the last poll matters; a long sleep would scan stale history.
            since = System.currentTimeMillis() - 200L
            w.post(tick)
        }
    }

    @Suppress("DEPRECATION")
    private fun poll() {
        val now = System.currentTimeMillis()
        val events = runCatching { usm.queryEvents(since, now) }.getOrNull() ?: return
        since = now - 200L
        val event = UsageEvents.Event()
        var foreground: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) foreground = event.packageName
        }
        val fg = foreground
        if (fg != null && fg != last) {
            last = fg
            main.post { if (running) onChange(fg) }
        }
    }

    companion object {
        private const val POLL_MS = 450L

        @Suppress("DEPRECATION")
        fun hasPermission(context: Context): Boolean {
            val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
            val mode = if (Build.VERSION.SDK_INT >= 29) {
                ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            } else {
                ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            }
            return mode == AppOpsManager.MODE_ALLOWED
        }
    }
}
