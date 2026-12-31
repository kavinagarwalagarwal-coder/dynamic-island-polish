package com.dynamicdroid.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock

/** Debug-build only: makes a demo LiveActivity for any island card. */
object DebugDemo {
    private fun demoArt(c1: Int, c2: Int): Bitmap {
        val bmp = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 300f, 300f, c1, c2, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 300f, 300f, paint)
        paint.shader = null
        paint.color = 0x66FFFFFF
        c.drawCircle(105f, 110f, 52f, paint)
        paint.color = 0x33FFFFFF
        c.drawCircle(210f, 220f, 78f, paint)
        return bmp
    }

    @JvmStatic
    fun build(context: Context, intent: Intent, key: String): LiveActivity {
        val mode = when (intent.getStringExtra("mode") ?: intent.getStringExtra("demo")) {
            "order" -> IslandMode.ORDER
            "device" -> IslandMode.DEVICE
            "download" -> IslandMode.DOWNLOAD
            "alarm" -> IslandMode.ALARM
            "ringer" -> IslandMode.RINGER
            "event" -> IslandMode.EVENT
            "torch" -> IslandMode.TORCH
            "sleep" -> IslandMode.SLEEP
            "home" -> IslandMode.HOME
            "live", "cricket" -> IslandMode.LIVE
            "cricket" -> IslandMode.LIVE
            "timer" -> IslandMode.TIMER
            "message" -> IslandMode.MESSAGE
            "call" -> IslandMode.CALL
            "charging" -> IslandMode.CHARGING
            "navigation", "nav" -> IslandMode.NAVIGATION
            "recording" -> IslandMode.RECORDING
            else -> IslandMode.MUSIC
        }
        val progress = intent.getFloatExtra("progress", 0.42f)
        val pct = intent.getIntExtra("percent", 78)
        val demoMode = intent.getStringExtra("mode") ?: intent.getStringExtra("demo")
        val scoreboard = if (demoMode == "cricket") Scoreboard(
            home = Scoreboard.Team("IND", "245/3", "42.1 ov", batting = true, target = 275),
            away = Scoreboard.Team("AUS", "274/8", "50 ov"),
            status = "Live",
            summary = "India need 30 runs from 47 balls",
            league = "Australia tour of India",
        ) else null
        val now = SystemClock.elapsedRealtime()
        return LiveActivity(
            key = key,
            packageName = "com.dynamicdroid.debug",
            mode = mode,
            title = when (mode) {
                IslandMode.DEVICE -> "AirPods Pro"
                IslandMode.DOWNLOAD -> "Podcast episode"
                IslandMode.ALARM -> "07:30"
                IslandMode.RINGER -> "Vibrate"
                IslandMode.EVENT -> "Wi-Fi connected"
                IslandMode.TORCH -> "Flashlight"
                IslandMode.SLEEP -> "07:30"
                IslandMode.HOME -> "Home"
                IslandMode.LIVE -> "Order on the way"
                IslandMode.ORDER -> "Big Basket"
                IslandMode.TIMER -> "Pasta"
                IslandMode.MESSAGE -> "Aisha"
                IslandMode.CALL -> "Rahul"
                IslandMode.CHARGING -> "$pct%"
                IslandMode.NAVIGATION -> "Turn right in 300 m"
                IslandMode.RECORDING -> "Recording"
                else -> "Midnight City"
            },
            subtitle = when (mode) {
                IslandMode.DEVICE -> "Connected"
                IslandMode.DOWNLOAD -> "Downloading"
                IslandMode.ALARM -> "Alarm in 8 hours"
                IslandMode.RINGER -> "Ringer"
                IslandMode.EVENT -> "Home network"
                IslandMode.TORCH -> "On"
                IslandMode.SLEEP -> "Sleep in 6 h 12 m"
                IslandMode.HOME -> ""
                IslandMode.LIVE -> "Arriving in 12 minutes"
                IslandMode.ORDER -> "On the way"
                IslandMode.TIMER -> "Timer"
                IslandMode.MESSAGE -> "Are we still on for dinner at 8?"
                IslandMode.CALL -> "WhatsApp voice call"
                IslandMode.CHARGING -> "Charging"
                IslandMode.NAVIGATION -> "5 min · 2.1 km"
                IslandMode.RECORDING -> "Screen recording"
                else -> "M83"
            },
            appLabel = when (mode) {
                IslandMode.DEVICE -> "Bluetooth"
                IslandMode.DOWNLOAD -> "Podcasts"
                IslandMode.ALARM -> "Clock"
                IslandMode.RINGER -> "Sound"
                IslandMode.EVENT -> "System"
                IslandMode.TORCH -> "System"
                IslandMode.SLEEP -> "Clock"
                IslandMode.HOME -> "Home"
                IslandMode.LIVE -> "Swiggy"
                IslandMode.ORDER -> "Big Basket"
                IslandMode.TIMER -> "Clock"
                else -> "Spotify"
            },
            appIcon = null,
            artwork = if (mode == IslandMode.MUSIC) demoArt(0xFF2B3A67.toInt(), 0xFFE85D75.toInt()) else null,
            accent = AppStyle.BLUE,
            progress = when (mode) {
                IslandMode.DOWNLOAD -> progress
                else -> null
            },
            batteryPercent = if (mode == IslandMode.HOME || mode == IslandMode.CHARGING) pct else null,
            actions = if (mode == IslandMode.ORDER) listOf(
                IslandAction("Track order", PendingIntent.getActivity(context, 1,
                    Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)),
                IslandAction("Share ETA", PendingIntent.getActivity(context, 2,
                    Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)),
            ) else emptyList(),
            order = if (mode == IslandMode.ORDER) OrderInfo(
                steps = listOf("Ordered", "Packed", "On the way", "Delivered"),
                currentStep = 2, eta = "12 min", progress = 0.62f,
            ) else null,
            alarmAt = if (mode == IslandMode.SLEEP || mode == IslandMode.ALARM)
                System.currentTimeMillis() + 8 * 60 * 60 * 1000L else null,
            chronometerBase = when (mode) {
                IslandMode.TIMER -> System.currentTimeMillis() + 8 * 60_000L
                IslandMode.RECORDING -> System.currentTimeMillis() - 83_000L
                else -> null
            },
            chronometerCountDown = mode == IslandMode.TIMER,
            detail = when (mode) {
                IslandMode.LIVE -> "Driver is 2 km away · OTP 4821"
                IslandMode.ORDER -> "Arriving in 12 minutes"
                else -> ""
            },
            shortText = when (mode) {
                IslandMode.LIVE, IslandMode.ORDER -> "12 min"
                else -> null
            },
            scoreboard = scoreboard,
            ringer = if (mode == IslandMode.RINGER) RingerState.VIBRATE else null,
            positionUpdatedAt = now,
        )
    }
}
