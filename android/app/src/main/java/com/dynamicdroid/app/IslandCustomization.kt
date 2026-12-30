package com.dynamicdroid.app

import android.content.Context
import java.time.LocalTime

/** User choices for notification visibility, priority, actions, app accents and quiet rules. */
object IslandCustomization {
    val accents = listOf(
        "Default" to null,
        "Red" to 0xFFFF453A.toInt(),
        "Orange" to 0xFFFF9F0A.toInt(),
        "Yellow" to 0xFFFFD60A.toInt(),
        "Green" to 0xFF30D158.toInt(),
        "Blue" to 0xFF0A84FF.toInt(),
        "Purple" to 0xFFBF5AF2.toInt(),
        "Pink" to 0xFFFF375F.toInt(),
    )

    private fun p(context: Context) = context.getSharedPreferences("island_customization", Context.MODE_PRIVATE)
    private fun set(context: Context, key: String) = p(context).getStringSet(key, emptySet())?.toSet().orEmpty()
    private fun storeSet(context: Context, key: String, value: Set<String>) = p(context).edit().putStringSet(key, value).apply()
    private fun packageKey(pkg: String) = pkg.replace("%", "%25").replace("/", "%2F")

    fun allowed(context: Context, pkg: String): Boolean {
        val prefs = p(context)
        if (!prefs.getBoolean("allowed_filter_on", false)) return true
        return pkg in set(context, "allowed_apps")
    }
    fun allowedApps(context: Context) = set(context, "allowed_apps")
    fun setAllowedApps(context: Context, apps: Set<String>, filterEnabled: Boolean = true) {
        p(context).edit().putStringSet("allowed_apps", apps.toSet())
            .putBoolean("allowed_filter_on", filterEnabled).apply()
    }
    fun allowedFilterEnabled(context: Context) = p(context).getBoolean("allowed_filter_on", false)
    fun setAppAllowed(context: Context, pkg: String, allowed: Boolean) {
        val values = set(context, "allowed_apps").toMutableSet()
        if (allowed) values += pkg else values -= pkg
        storeSet(context, "allowed_apps", values)
    }

    fun hiddenWhenOpen(context: Context) = set(context, "hide_open_apps")
    fun setHiddenWhenOpen(context: Context, apps: Set<String>) = storeSet(context, "hide_open_apps", apps)
    fun isHiddenForForeground(context: Context, pkg: String?) = pkg != null && pkg in hiddenWhenOpen(context)

    fun timerAsBubble(context: Context) = p(context).getBoolean("timer_bubble", true)
    fun setTimerAsBubble(context: Context, enabled: Boolean) = p(context).edit().putBoolean("timer_bubble", enabled).apply()
    fun priority(context: Context, mode: IslandMode): Int = p(context).getInt("priority_${mode.name}", defaultPriority(mode))
    fun setPriority(context: Context, mode: IslandMode, priority: Int) = p(context).edit().putInt("priority_${mode.name}", priority.coerceIn(0, 100)).apply()
    private fun defaultPriority(mode: IslandMode) = when (mode) {
        IslandMode.CALL -> 100; IslandMode.TIMER -> 80; IslandMode.MUSIC -> 70
        IslandMode.NAVIGATION -> 60; IslandMode.MESSAGE -> 30; IslandMode.CHARGING -> 20
        IslandMode.ALARM -> 95; IslandMode.DOWNLOAD -> 40; IslandMode.DEVICE -> 25; IslandMode.RINGER -> 15
        IslandMode.EVENT -> 22; IslandMode.TORCH -> 50; IslandMode.SLEEP -> 12; IslandMode.HOME -> 5
        // A recording is something to know about at all times, like a call; a live trip or order
        // ranks with navigation.
        IslandMode.RECORDING -> 90; IslandMode.LIVE -> 58; IslandMode.ORDER -> 75
        // Merged ping and privacy modes share the alert priority.
        else -> 20
    }

    fun customAccent(context: Context, pkg: String): Int? =
        if (accentChoice(context, pkg) == 0) null else p(context).getInt("accent_${packageKey(pkg)}", accents[accentChoice(context, pkg)].second ?: 0xFFFFFFFF.toInt())
    fun motionSpeed(context: Context, pkg: String): Float =
        p(context).getFloat("speed_${packageKey(pkg)}", 1f).coerceIn(.65f, 1.5f)
    fun setMotionSpeed(context: Context, pkg: String, speed: Float) =
        p(context).edit().putFloat("speed_${packageKey(pkg)}", speed.coerceIn(.65f, 1.5f)).apply()
    fun preferredExpanded(context: Context, pkg: String): Boolean? =
        p(context).getString("layout_${packageKey(pkg)}", null)?.toBooleanStrictOrNull()
    fun setPreferredExpanded(context: Context, pkg: String, expanded: Boolean?) {
        val edit = p(context).edit(); val key = "layout_${packageKey(pkg)}"
        if (expanded == null) edit.remove(key) else edit.putString(key, expanded.toString())
        edit.apply()
    }
    fun accentChoice(context: Context, pkg: String): Int =
        p(context).getInt("accent_choice_${packageKey(pkg)}", 0)
    fun setAccentChoice(context: Context, pkg: String, choice: Int) {
        val index = choice.coerceIn(0, accents.lastIndex)
        val editor = p(context).edit().putInt("accent_choice_${packageKey(pkg)}", index)
        accents[index].second?.let { editor.putInt("accent_${packageKey(pkg)}", it) }
            ?: editor.remove("accent_${packageKey(pkg)}")
        editor.apply()
    }

    fun shownActions(context: Context, activity: LiveActivity): List<IslandAction> {
        val selected = p(context).getStringSet("actions_${packageKey(activity.packageName)}", null)
            ?: return activity.actions
        return activity.actions.filter { it.label in selected }
    }
    fun mediaSelection(context: Context, pkg: String): Set<String>? =
        p(context).getStringSet("media_actions_${packageKey(pkg)}", null)?.toSet()
    fun setMediaSelection(context: Context, pkg: String, labels: Set<String>?) {
        val editor = p(context).edit(); val key = "media_actions_${packageKey(pkg)}"
        if (labels == null) editor.remove(key) else editor.putStringSet(key, labels)
        editor.apply()
    }
    fun showMediaAction(context: Context, pkg: String, action: String): Boolean =
        mediaSelection(context, pkg)?.contains(action) ?: true

    fun actionSelection(context: Context, pkg: String): Set<String>? =
        p(context).getStringSet("actions_${packageKey(pkg)}", null)?.toSet()
    fun setActionSelection(context: Context, pkg: String, labels: Set<String>?) {
        val editor = p(context).edit(); val key = "actions_${packageKey(pkg)}"
        if (labels == null) editor.remove(key) else editor.putStringSet(key, labels)
        editor.apply()
    }

    fun setQuietHours(context: Context, enabled: Boolean, startMinute: Int, endMinute: Int) {
        p(context).edit().putBoolean("quiet_on", enabled)
            .putInt("quiet_start", startMinute.coerceIn(0, 1439))
            .putInt("quiet_end", endMinute.coerceIn(0, 1439)).apply()
    }
    fun quietEnabled(context: Context) = p(context).getBoolean("quiet_on", false)
    fun quietStart(context: Context) = p(context).getInt("quiet_start", 22 * 60)
    fun quietEnd(context: Context) = p(context).getInt("quiet_end", 7 * 60)
    fun quietNow(context: Context, now: LocalTime = LocalTime.now()): Boolean {
        if (!quietEnabled(context)) return false
        val minute = now.hour * 60 + now.minute
        val start = quietStart(context); val end = quietEnd(context)
        return if (start == end) false else if (start < end) minute in start until end else minute >= start || minute < end
    }

    fun savedApps(context: Context) = p(context).getStringSet("styled_apps", emptySet())?.toSet().orEmpty()
    fun saveStyledApps(context: Context, apps: Set<String>) = storeSet(context, "styled_apps", apps)

    /** Apps the user blocks: they never reach the island, whatever they post. */
    fun blockedApps(context: Context): Set<String> = set(context, "blocked_apps")
    fun setBlockedApps(context: Context, apps: Set<String>) = storeSet(context, "blocked_apps", apps)
    fun isBlocked(context: Context, pkg: String) = pkg in set(context, "blocked_apps")

    /** After a card ends, its app waits this long before it can take the island again. */
    fun cooldownEnabled(context: Context) = p(context).getBoolean("cooldown_on", true)
    fun setCooldownEnabled(context: Context, enabled: Boolean) =
        p(context).edit().putBoolean("cooldown_on", enabled).apply()
}

/**
 * The island's own filters, kept free of Android so a unit test can prove every rule:
 *  - a blocked app never reaches the island;
 *  - during quiet hours only calls show;
 *  - an app that just ended its card waits out the cooldown before it can post again.
 * Cooldown only applies to a new activity, never to updates of one already on screen.
 */
object IslandFilterRules {
    const val COOLDOWN_MS = 60_000L

    enum class Drop { NONE, BLOCKED, QUIET_HOURS, COOLDOWN }

    fun reason(
        mode: IslandMode,
        packageName: String,
        blocked: Set<String>,
        quiet: Boolean,
        cooldownMs: Long,
        endedAt: Long?,
        now: Long,
        isNewKey: Boolean,
    ): Drop = when {
        packageName in blocked -> Drop.BLOCKED
        quiet && mode != IslandMode.CALL -> Drop.QUIET_HOURS
        isNewKey && cooldownMs > 0L && endedAt != null && now - endedAt < cooldownMs -> Drop.COOLDOWN
        else -> Drop.NONE
    }
}

/**
 * Which activity holds the pill when several are live: a call, then music, a timer, a download,
 * then everything else. Equal kinds keep the newest first. Pure, so the order is unit tested.
 */
object IslandStack {
    fun rank(mode: IslandMode): Int = when (mode) {
        IslandMode.CALL -> 0
        // A live order or ride leads the pill; music stays one tap away in the stack.
        IslandMode.ORDER -> 1
        IslandMode.MUSIC -> 2
        IslandMode.TIMER -> 3
        IslandMode.DOWNLOAD -> 4
        else -> 5
    }

    /** Newest first inside one rank: [newestFirst] is in arrival order, oldest first. */
    fun order(modes: List<IslandMode>): List<Int> = modes.indices
        .sortedWith(compareBy({ rank(modes[it]) }, { -it }))

    /** Index of the activity after [current] in the stack, wrapping at the end. */
    fun next(order: List<Int>, current: Int): Int {
        if (order.isEmpty()) return 0
        val at = order.indexOf(current)
        return if (at < 0) order.first() else order[(at + 1) % order.size]
    }
}

/** Device-specific saved placement without changing the current live calibration until selected. */
object IslandProfileStore {
    private fun prefs(context: Context) = context.getSharedPreferences("island_profiles", Context.MODE_PRIVATE)
    fun names(context: Context): Set<String> = prefs(context).getStringSet("names", emptySet())?.toSet().orEmpty()
    fun save(context: Context, name: String, fit: IslandFit) {
        val safe = fit.safe(); val key = "profile_${name.hashCode()}"
        prefs(context).edit().putStringSet("names", names(context) + name)
            .putString(key, listOf(safe.scale, safe.pillWidth, safe.offsetX, safe.offsetY,
                if (safe.alignCamera) 1f else 0f, safe.placement.ordinal.toFloat()).joinToString(",")).apply()
    }
    fun load(context: Context, name: String): IslandFit? = runCatching {
        val values = prefs(context).getString("profile_${name.hashCode()}", null)?.split(",") ?: return null
        IslandFit(values[0].toFloat(), values[1].toFloat(), values[2].toFloat(), values[3].toFloat(),
            values[4].toFloat() > .5f, IslandPlacement.values()[values[5].toFloat().toInt()]).safe()
    }.getOrNull()
    fun remove(context: Context, name: String) {
        prefs(context).edit().putStringSet("names", names(context) - name).remove("profile_${name.hashCode()}").apply()
    }
}

fun appTint(context: Context, activity: LiveActivity): LiveActivity =
    activity.copy(actions = IslandCustomization.shownActions(context, activity).take(3))
