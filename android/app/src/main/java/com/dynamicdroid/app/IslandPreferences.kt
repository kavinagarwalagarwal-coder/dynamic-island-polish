package com.dynamicdroid.app

import android.content.Context

/**
 * What the settings screen lets you change. Every default matches the behaviour the island had
 * before these switches existed, so a fresh install and an untouched screen behave identically.
 */
data class IslandSettings(
    val overlayOn: Boolean = true,
    val haptics: Boolean = true,
    val reduceMotion: Boolean = false,
    val music: Boolean = true,
    val calls: Boolean = true,
    val messages: Boolean = true,
    val timers: Boolean = true,
    /** How long a transient (message, ping, charging card) stays before it clears. */
    val dwellMs: Int = 3000,
) {
    /** System pings are not switchable: only the four live-activity kinds are. */
    fun allows(mode: IslandMode): Boolean = when (mode) {
        IslandMode.MUSIC -> music
        IslandMode.CALL -> calls
        IslandMode.MESSAGE -> messages
        IslandMode.TIMER -> timers
        else -> true
    }

    companion object {
        val DWELL_CHOICES = listOf(2000, 3000, 5000, 8000)

        fun dwellLabel(ms: Int): String = "${ms / 1000} s"
    }
}

/**
 * Device-local calibration, shared by the settings screen and both overlay hosts.
 *
 * Reads are cached in memory: the overlay asks for them on every render, every dwell and every
 * incoming activity, and the unlock path must never parse the preference file on the main thread.
 * Both writers live in this process, so the cache is the single source of truth once loaded.
 */
object IslandPreferences {
    private fun prefs(context: Context) = context.getSharedPreferences("island_fit", Context.MODE_PRIVATE)

    @Volatile private var cachedFit: IslandFit? = null
    @Volatile private var cachedSettings: IslandSettings? = null
    @Volatile private var cachedTheme: IslandTheme? = null

    /** Loads all three once, off the main thread (see [IslandOverlayService.onCreate]). */
    fun warm(context: Context) {
        read(context); readSettings(context); readTheme(context)
    }

    fun read(context: Context): IslandFit = cachedFit ?: synchronized(this) {
        cachedFit ?: buildFit(context).also { cachedFit = it }
    }

    private fun buildFit(context: Context): IslandFit {
        val p = prefs(context)
        return IslandFit(p.getFloat("scale", 1f), p.getFloat("width", 1f),
            p.getFloat("x", 0f), p.getFloat("y", 0f), p.getBoolean("camera", true)).safe()
    }

    fun save(context: Context, fit: IslandFit) {
        val f = fit.safe()
        cachedFit = f
        prefs(context).edit().putFloat("scale", f.scale).putFloat("width", f.pillWidth)
            .putFloat("x", f.offsetX).putFloat("y", f.offsetY).putBoolean("camera", f.alignCamera).apply()
    }

    fun readSettings(context: Context): IslandSettings = cachedSettings ?: synchronized(this) {
        cachedSettings ?: buildSettings(context).also { cachedSettings = it }
    }

    private fun buildSettings(context: Context): IslandSettings {
        val p = prefs(context)
        return IslandSettings(
            overlayOn = p.getBoolean("settings_overlay", true),
            haptics = p.getBoolean("settings_haptics", true),
            reduceMotion = p.getBoolean("settings_reduce_motion", false),
            music = p.getBoolean("settings_music", true),
            calls = p.getBoolean("settings_calls", true),
            messages = p.getBoolean("settings_messages", true),
            timers = p.getBoolean("settings_timers", true),
            dwellMs = p.getInt("settings_dwell", 3000),
        )
    }

    fun saveSettings(context: Context, settings: IslandSettings) {
        cachedSettings = settings
        prefs(context).edit()
            .putBoolean("settings_overlay", settings.overlayOn)
            .putBoolean("settings_haptics", settings.haptics)
            .putBoolean("settings_reduce_motion", settings.reduceMotion)
            .putBoolean("settings_music", settings.music)
            .putBoolean("settings_calls", settings.calls)
            .putBoolean("settings_messages", settings.messages)
            .putBoolean("settings_timers", settings.timers)
            .putInt("settings_dwell", settings.dwellMs)
            .apply()
    }

    fun readTheme(context: Context): IslandTheme = cachedTheme ?: synchronized(this) {
        cachedTheme ?: buildTheme(context).also { cachedTheme = it }
    }

    private fun buildTheme(context: Context): IslandTheme {
        val p = prefs(context)
        return IslandTheme(
            p.getBoolean("theme_on", false),
            p.getInt("theme_accent", 0xFFEB3030.toInt()),
            p.getInt("theme_secondary", 0xFF9D9D9D.toInt()),
            p.getInt("theme_base", 0xFF0D0D0D.toInt()),
        ).safe()
    }

    fun saveTheme(context: Context, theme: IslandTheme) {
        val t = theme.safe()
        cachedTheme = t
        prefs(context).edit().putBoolean("theme_on", t.enabled)
            .putInt("theme_accent", t.accent).putInt("theme_secondary", t.secondary)
            .putInt("theme_base", t.base).apply()
    }
}