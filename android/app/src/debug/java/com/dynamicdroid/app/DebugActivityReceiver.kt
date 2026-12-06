package com.dynamicdroid.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Debug-build only. Posts demo activities to the real overlay so every presentation can be
 * exercised from adb, e.g.
 *
 *   adb shell am broadcast -a com.dynamicdroid.app.DEBUG_ACTIVITY \
 *       --es id music --es mode music
 *   adb shell am broadcast -a com.dynamicdroid.app.DEBUG_ACTIVITY \
 *       --es id timer --es mode timer
 *   adb shell am broadcast -a com.dynamicdroid.app.DEBUG_ACTIVITY \
 *       --es id music --ez remove true
 *
 * Never part of a release build.
 */
class DebugActivityReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra("id") ?: "debug"
        if (intent.getBooleanExtra("remove", false)) {
            IslandBus.remove(key)
            return
        }
        // The broadcast may have woken a fresh process; make sure the overlay is hosting first.
        runCatching { context.startForegroundService(Intent(context, IslandOverlayService::class.java)) }
        val mode = when (intent.getStringExtra("mode")) {
            "timer" -> IslandMode.TIMER
            "call" -> IslandMode.CALL
            "message" -> IslandMode.MESSAGE
            "charging" -> IslandMode.CHARGING
            else -> IslandMode.MUSIC
        }
        val now = SystemClock.elapsedRealtime()
        val activity = LiveActivity(
            key = key,
            packageName = "com.dynamicdroid.debug",
            mode = mode,
            title = when (mode) {
                IslandMode.MUSIC -> "Midnight City"
                IslandMode.TIMER -> "Pasta"
                IslandMode.CALL -> "Rahul"
                IslandMode.MESSAGE -> "Aisha"
                else -> "100%"
            },
            subtitle = when (mode) {
                IslandMode.MUSIC -> "M83"
                IslandMode.TIMER -> "Timer"
                IslandMode.CALL -> "WhatsApp voice call"
                IslandMode.MESSAGE -> "Are we still on for dinner at 8?"
                else -> "Charging"
            },
            appLabel = when (mode) {
                IslandMode.MUSIC -> "Spotify"
                IslandMode.TIMER -> "Clock"
                IslandMode.CALL -> "WhatsApp"
                IslandMode.MESSAGE -> "WhatsApp"
                else -> "Battery"
            },
            appIcon = null,
            artwork = if (mode == IslandMode.MUSIC) gradientArt() else null,
            accent = NothingStyle.foreground,
            actions = emptyList(),
            isPlaying = mode == IslandMode.MUSIC,
            positionMs = 107_000L,
            positionUpdatedAt = now,
            durationMs = 243_000L,
            chronometerBase = if (mode == IslandMode.TIMER) System.currentTimeMillis() + 8 * 60_000L else null,
            chronometerCountDown = mode == IslandMode.TIMER,
        )
        Handler(Looper.getMainLooper()).postDelayed({
            android.util.Log.d("DDDebug", "post $key listener=${IslandBus.listener}")
            IslandBus.post(activity)
        }, 900L)
    }

    private fun gradientArt(): Bitmap {
        val b = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 128f, 128f, Color.rgb(255, 90, 95), Color.rgb(30, 30, 60), Shader.TileMode.CLAMP)
        Canvas(b).drawRect(0f, 0f, 128f, 128f, p)
        return b
    }
}
