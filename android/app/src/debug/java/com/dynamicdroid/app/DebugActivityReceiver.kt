package com.dynamicdroid.app

import android.app.PendingIntent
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
 *   adb shell am broadcast -n com.dynamicdroid.app/.DebugActivityReceiver \
 *       -a com.dynamicdroid.app.DEBUG_ACTIVITY --es id music --es mode music
 *   ... --es mode recording      (Face ID, AirPods, AirDrop, Hotspot, Connect, Silent,
 *                                 Unlock, Volume, Brightness, Navigation, Call ...)
 *   ... --es id music --ez remove true
 *
 * Never part of a release build.
 */
class DebugActivityReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == DEBUG_NOOP) return
        // The capture card's Stop button and the notification's stop action land here.
        if (intent.action == DEBUG_STOP) {
            IslandBus.remove(intent.getStringExtra("id") ?: "recording")
            return
        }
        if (intent.getBooleanExtra("probe", false)) {
            IslandBus.probe?.invoke()
            return
        }
        if (intent.hasExtra("trace")) {
            IslandView.traceMotion = intent.getBooleanExtra("trace", false)
            return
        }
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
            "navigation", "nav" -> IslandMode.NAVIGATION
            "faceid" -> IslandMode.FACE_ID
            "facefail", "facefailed" -> IslandMode.FACE_FAIL
            "watch" -> IslandMode.WATCH
            "car", "carplay", "autoo" -> IslandMode.CAR
            "standby" -> IslandMode.STANDBY
            "cast", "screenshare" -> IslandMode.CAST
            "airpods" -> IslandMode.AIRPODS
            "airdrop" -> IslandMode.AIRDROP
            "recording" -> IslandMode.RECORDING
            "hotspot" -> IslandMode.HOTSPOT
            "connect" -> IslandMode.CONNECT
            "silent" -> IslandMode.SILENT
            "unlock" -> IslandMode.UNLOCK
            "volume" -> IslandMode.VOLUME
            "brightness" -> IslandMode.BRIGHTNESS
            "camera" -> IslandMode.CAMERA
            "mic", "microphone" -> IslandMode.MICROPHONE
            "voicememo", "voice" -> IslandMode.VOICE_MEMO
            "lowbattery", "low" -> IslandMode.LOW_BATTERY
            else -> IslandMode.MUSIC
        }
        val now = SystemClock.elapsedRealtime()
        val level = intent.getFloatExtra("level", 0.65f)
        val activity = LiveActivity(
            key = key,
            packageName = "com.dynamicdroid.debug",
            mode = mode,
            title = when (mode) {
                IslandMode.MUSIC -> "Midnight City"
                IslandMode.TIMER -> "Pasta"
                IslandMode.CALL -> "Rahul"
                IslandMode.MESSAGE -> "Aisha"
                IslandMode.NAVIGATION -> "Turn right in 300 m"
                IslandMode.FACE_ID, IslandMode.UNLOCK -> "Unlocked"
                IslandMode.FACE_FAIL -> "Face not recognized"
                IslandMode.WATCH -> "Apple Watch"
                IslandMode.CAR -> "Car mode"
                IslandMode.STANDBY -> "Charging"
                IslandMode.CAST -> "Screen sharing"
                IslandMode.AIRPODS -> "AirPods Pro"
                IslandMode.AIRDROP -> "AirDrop"
                IslandMode.RECORDING -> "Recording"
                IslandMode.HOTSPOT -> "Hotspot on"
                IslandMode.CONNECT -> "Connected"
                IslandMode.SILENT -> "Silent"
                IslandMode.VOLUME -> "Volume"
                IslandMode.BRIGHTNESS -> "Brightness"
                IslandMode.VOICE_MEMO -> "Voice Memo"
                else -> "100%"
            },
            subtitle = when (mode) {
                IslandMode.MUSIC -> "M83"
                IslandMode.TIMER -> "Timer"
                IslandMode.CALL -> "WhatsApp voice call"
                IslandMode.MESSAGE -> "Are we still on for dinner at 8?"
                IslandMode.NAVIGATION -> "5 min · 2.1 km"
                IslandMode.AIRPODS -> "L 80% · R 75% · Case 60%"
                IslandMode.AIRDROP -> "Receiving photo"
                IslandMode.RECORDING -> "Screen recording"
                IslandMode.HOTSPOT -> "2 devices connected"
                IslandMode.CONNECT -> "AirPlay"
                IslandMode.SILENT -> "Ringer off"
                IslandMode.UNLOCK -> "Unlocked with iPhone"
                IslandMode.VOLUME -> "65%"
                IslandMode.BRIGHTNESS -> "65%"
                IslandMode.VOICE_MEMO -> "Recording"
                IslandMode.FACE_FAIL -> "Try again"
                IslandMode.WATCH -> "Connected"
                IslandMode.CAR -> "Android Auto"
                IslandMode.STANDBY -> "Docked"
                IslandMode.CAST -> "Cast started"
                else -> "Charging"
            },
            appLabel = when (mode) {
                IslandMode.MUSIC -> "Spotify"
                IslandMode.TIMER -> "Clock"
                IslandMode.CALL, IslandMode.MESSAGE -> "WhatsApp"
                IslandMode.NAVIGATION -> "Maps"
                IslandMode.VOICE_MEMO -> "Recorder"
                else -> "System"
            },
            appIcon = null,
            artwork = if (mode == IslandMode.MUSIC) gradientArt() else null,
            accent = NothingStyle.foreground,
            actions = when {
                // `--es actions "+1 min|Pause|Stop"` exercises the taller button-row variants.
                intent.getStringExtra("actions") != null -> intent.getStringExtra("actions")!!
                    .split('|', ';', ',').filter { it.isNotBlank() }
                    .map { IslandAction(it, noop(context, it)) }
                intent.getBooleanExtra("noActions", false) -> emptyList()
                mode == IslandMode.CALL -> callActions(context)
                // Screen recording supplies a Stop action, exactly as the notification would.
                mode == IslandMode.RECORDING || mode == IslandMode.VOICE_MEMO -> stopActions(context, key)
                else -> emptyList()
            },
            isPlaying = mode == IslandMode.MUSIC,
            positionMs = 107_000L,
            positionUpdatedAt = now,
            durationMs = 243_000L,
            chronometerBase = when (mode) {
                IslandMode.TIMER -> System.currentTimeMillis() + intent.getIntExtra("minutes", 8) * 60_000L
                // Captures and calls count up from whenever they started.
                IslandMode.RECORDING, IslandMode.VOICE_MEMO, IslandMode.CALL ->
                    System.currentTimeMillis() - intent.getIntExtra("elapsed", 0) * 1_000L
                else -> null
            },
            chronometerCountDown = mode == IslandMode.TIMER,
            level = level,
            batteryPercent = if (mode == IslandMode.CHARGING) intent.getIntExtra("percent", 80) else null,
            chargeMinutes = if (mode == IslandMode.CHARGING) {
                intent.getIntExtra("minutes", 45).takeIf { it > 0 }
            } else null,
        )
        Handler(Looper.getMainLooper()).postDelayed({ IslandBus.post(activity) }, 900L)
    }

    private fun stopActions(context: Context, key: String): List<IslandAction> {
        val i = Intent(context, DebugActivityReceiver::class.java)
            .setAction(DEBUG_STOP)
            .putExtra("id", key)
        val pi = PendingIntent.getBroadcast(
            context, key.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return listOf(IslandAction("Stop", pi))
    }

    private fun noop(context: Context, label: String): PendingIntent {
        val i = Intent(context, DebugActivityReceiver::class.java).setAction(DEBUG_NOOP)
        return PendingIntent.getBroadcast(
            context, label.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun callActions(context: Context): List<IslandAction> =
        listOf(IslandAction("Accept", noop(context, "accept")), IslandAction("Decline", noop(context, "decline")))

    private fun gradientArt(): Bitmap {
        val b = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 128f, 128f, Color.rgb(255, 90, 95), Color.rgb(30, 30, 60), Shader.TileMode.CLAMP)
        Canvas(b).drawRect(0f, 0f, 128f, 128f, p)
        return b
    }

    private companion object {
        const val DEBUG_NOOP = "com.dynamicdroid.app.DEBUG_NOOP"
        const val DEBUG_STOP = "com.dynamicdroid.app.DEBUG_STOP"
    }
}
