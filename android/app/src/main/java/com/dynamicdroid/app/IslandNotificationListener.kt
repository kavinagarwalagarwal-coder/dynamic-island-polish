package com.dynamicdroid.app

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.util.Log
import android.util.Size
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap

/**
 * Turns a small allowlist of real, ongoing notifications into island activities: calls, alarms,
 * navigation, downloads, timers and live updates, plus an active media session. Everything else
 * stays a normal notification and never reaches the island.
 */
class IslandNotificationListener : NotificationListenerService() {

    companion object {
        /** MERGE-TODO: main's pop-up control reads this; set while access is connected. */
        @Volatile var instance: IslandNotificationListener? = null
            private set

        /** Wait before asking the system for the listener again. */
        private const val REBIND_DELAY_MS = 2_000L
    }
    private val main = Handler(Looper.getMainLooper())
    private var mediaNotification: StatusBarNotification? = null
    private var controller: MediaController? = null

    private var artBitmap: Bitmap? = null
    private var artAccent: Int? = null
    private var artKey: String? = null
    // One 96 px thumb per track; a later position/playback update reuses it without decoding.
    private val artCache = object : LinkedHashMap<String, Bitmap>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 8
    }
    private var sessions: MediaSessionManager? = null

    private val publishMedia = Runnable { publishCurrentMedia() }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = schedulePublish()
        override fun onPlaybackStateChanged(state: PlaybackState?) = schedulePublish()
        override fun onSessionDestroyed() {
            mediaNotification?.key?.let(IslandBus::remove)
            setController(null)
            mediaNotification = null
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        IslandBus.mediaControl = ::handleMedia
        // A notification can arrive before its media session is active, or without a session
        // token. Watch the active sessions too, so the controller is attached when it appears.
        runCatching {
            val manager = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            manager.addOnActiveSessionsChangedListener(
                activeSessionsChanged, ComponentName(this, IslandNotificationListener::class.java)
            )
            sessions = manager
        }
        runCatching { activeNotifications }.getOrNull()
            ?.sortedBy { it.postTime }
            ?.filter { it.isOngoing }
            ?.forEach(::onNotificationPosted)
    }

    override fun onListenerDisconnected() {
        IslandBus.mediaControl = null
        stopSessionWatch()
        super.onListenerDisconnected()
        // The system unbinds a notification listener in the background and nothing brings it back
        // on its own. Without this rebind no music or timer notification reached the island until
        // the next reboot or the app was opened again, which looked like a card that never appears.
        if (!isAccessEnabled()) return
        main.postDelayed({
            runCatching {
                requestRebind(ComponentName(this, IslandNotificationListener::class.java))
            }
        }, REBIND_DELAY_MS)
    }

    /** True while the user still has this listener switched on in notification access. */
    private fun isAccessEnabled(): Boolean = runCatching {
        Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.split(':')
            ?.mapNotNull { ComponentName.unflattenFromString(it) }
            ?.any { it.packageName == packageName && it.className == IslandNotificationListener::class.java.name }
            ?: false
    }.getOrDefault(false)

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = n.extras
        val token = sessionToken(n)
        val isMedia = token != null || n.category == Notification.CATEGORY_TRANSPORT

        if (isMedia) {
            mediaNotification = sbn
            setController(findMediaController(sbn, token))
            schedulePublish()
            return
        }

        val chronometer = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
        // Progress notifications are downloads; a promoted ongoing update is a live card.
        val progress = if (extras.containsKey(Notification.EXTRA_PROGRESS)) {
            extras.getInt(Notification.EXTRA_PROGRESS, 0).toFloat() /
                extras.getInt(Notification.EXTRA_PROGRESS_MAX, 100).coerceAtLeast(1)
        } else null
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val title = (extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
            ?: extras.getCharSequence(Notification.EXTRA_TITLE))?.toString()?.takeIf { it.isNotBlank() }
            ?: AppStyle.label(this, sbn.packageName)
        val text = (extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString().orEmpty()
        // Android 16 Live Updates: a ProgressStyle track with points, or a promoted ongoing post.
        val template = extras.getString(Notification.EXTRA_TEMPLATE)
        val shortCritical = extras.getCharSequence(LiveSignals.EXTRA_SHORT_CRITICAL_TEXT)
        val requestPromoted = extras.getBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING, false)
        val liveUpdate = LiveSignals.isLiveUpdate(
            template, n.flags, requestPromoted, sbn.packageName, sbn.isOngoing, shortCritical != null,
        )
        val order = OrderTracking.info(OrderSignal(
            packageName = sbn.packageName,
            category = n.category,
            ongoing = sbn.isOngoing,
            liveUpdate = liveUpdate,
            title = title,
            text = text,
            subText = subText,
            progress = progress,
            shortText = shortCritical?.toString(),
            progressStyle = progressStyleData(extras),
        ))
        // The allowlist is the only way in. Screen recording and hotspot notifications are real
        // ongoing activities too; a chat, email, promo or generic post stays in the shade.
        val mode = if (order != null) IslandMode.ORDER else IslandNotificationRules.modeFor(
            category = n.category,
            ongoing = sbn.isOngoing,
            progress = progress,
            chronometer = chronometer,
            subText = subText,
        ) ?: IslandNotificationRules.fallbackMode(
            packageName = sbn.packageName,
            channel = n.channelId,
            title = title,
            text = text,
            ongoing = sbn.isOngoing,
            chronometer = chronometer,
        ) ?: return

        val actions = n.actions.orEmpty()
            .filter { it.actionIntent != null && (mode == IslandMode.CALL || it.remoteInputs.isNullOrEmpty()) }
            .map { IslandAction(it.title?.toString().orEmpty(), it.actionIntent) }
            .filter { it.label.isNotBlank() }

        val nativeCountDown = Build.VERSION.SDK_INT >= 24 && extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN)
        val parsedRemaining = if (mode == IslandMode.TIMER && !chronometer) {
            ClockTimeline.parseRemaining(text) ?: ClockTimeline.parseRemaining(title)
        } else null
        val paused = mode == IslandMode.TIMER && !chronometer &&
            (actions.any { it.label.equals("Resume", ignoreCase = true) || it.label.equals("Start", ignoreCase = true) } ||
                text.contains("paused", ignoreCase = true))
        val now = System.currentTimeMillis()
        ensureOverlayRunning()
        // Clock's timer notifications carry the deadline in `when`, not a chronometer.
        val deadline = n.`when`.takeIf { mode == IslandMode.TIMER && !paused && it > now }
        val base = when {
            chronometer || mode == IslandMode.CALL -> n.`when`.takeIf { it > 0L }
            parsedRemaining != null && !paused -> now + parsedRemaining
            deadline != null -> deadline
            else -> null
        }

        // CallStyle (API 31+) reports 1 incoming, 2 ongoing, 3 screening. Older dialers fall
        // back to the action labels and the chronometer, so the card can say "Incoming call",
        // "Calling…" or "Connected · 1:04" and draw the right buttons.
        val callType = if (Build.VERSION.SDK_INT >= 31) extras.getInt(Notification.EXTRA_CALL_TYPE, 0) else 0
        val callState = if (mode == IslandMode.CALL) {
            IslandSignals.callState(callType, actions.map { it.label }, chronometer)
        } else null

        IslandBus.post(LiveActivity(
            key = sbn.key,
            packageName = sbn.packageName,
            mode = mode,
            title = title,
            subtitle = text,
            appLabel = AppStyle.label(this, sbn.packageName),
            appIcon = AppStyle.icon(this, sbn.packageName),
            artwork = largeIcon(n),
            accent = AppStyle.accent(this, sbn.packageName),
            contentIntent = n.contentIntent,
            progress = when (mode) {
                IslandMode.DOWNLOAD -> progress
                IslandMode.ORDER -> order?.progress
                else -> null
            },
            detail = if (mode == IslandMode.ORDER) text.ifBlank { subText } else subText,
            shortText = when (mode) {
                IslandMode.LIVE -> subText.takeIf { it.length <= 12 }
                IslandMode.ORDER -> order?.eta?.takeIf { it.isNotBlank() }
                    ?: order?.let { it.steps.getOrNull(it.currentStep) }
                else -> null
            },
            order = order,
            actions = actions,
            chronometerBase = base,
            chronometerCountDown = nativeCountDown || parsedRemaining != null || deadline != null,
            pausedTimerMs = if (paused) parsedRemaining else null,
            callState = callState,
        ))
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        IslandBus.remove(sbn.key)
        if (sbn.key == mediaNotification?.key) {
            mediaNotification = null
            setController(null)
        }
    }

    override fun onDestroy() {
        instance = null
        stopSessionWatch()
        setController(null)
        IslandBus.mediaControl = null
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---------------------------------------------------------------- media

    private fun schedulePublish() {
        // Players fire bursts of callbacks; coalesce them so the island updates once.
        main.removeCallbacks(publishMedia)
        main.postDelayed(publishMedia, 12L)
    }

    private fun handleMedia(command: String, position: Long?): Boolean {
        val c = controller ?: return false
        val controls = c.transportControls
        when (command) {
            IslandBus.MEDIA_TOGGLE ->
                if (c.playbackState?.state == PlaybackState.STATE_PLAYING) controls.pause() else controls.play()
            IslandBus.MEDIA_PREVIOUS -> controls.skipToPrevious()
            IslandBus.MEDIA_NEXT -> controls.skipToNext()
            IslandBus.MEDIA_SEEK -> controls.seekTo((position ?: 0L).coerceAtLeast(0L))
            else -> return false
        }
        return true
    }

    private fun findMediaController(sbn: StatusBarNotification, token: MediaSession.Token?): MediaController? {
        token?.let { t -> runCatching { MediaController(this, t) }.getOrNull()?.let { return it } }
        return runCatching {
            val manager = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val sessions = manager.getActiveSessions(ComponentName(this, IslandNotificationListener::class.java))
                .filter { it.packageName == sbn.packageName }
            sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: sessions.firstOrNull()
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun sessionToken(n: Notification): MediaSession.Token? =
        if (Build.VERSION.SDK_INT >= 33) n.extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        else n.extras.getParcelable(Notification.EXTRA_MEDIA_SESSION)

    private fun setController(next: MediaController?) {
        if (controller?.sessionToken == next?.sessionToken && next != null) return
        controller?.unregisterCallback(controllerCallback)
        controller = next
        next?.registerCallback(controllerCallback, main)
    }

    private val activeSessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        val pkg = mediaNotification?.packageName ?: return@OnActiveSessionsChangedListener
        val next = controllers.orEmpty()
            .filter { it.packageName == pkg }
            .sortedByDescending { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            .firstOrNull() ?: return@OnActiveSessionsChangedListener
        if (next.sessionToken != controller?.sessionToken) {
            setController(next)
            schedulePublish()
        }
    }

    private fun stopSessionWatch() {
        runCatching { sessions?.removeOnActiveSessionsChangedListener(activeSessionsChanged) }
        sessions = null
    }

    private fun publishCurrentMedia() {
        val sbn = mediaNotification ?: return
        val n = sbn.notification
        val extras = n.extras
        val metadata = controller?.metadata
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.takeIf { it.isNotBlank() }
            ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() }
            ?: return
        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.takeIf { it.isNotBlank() }
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val state = controller?.playbackState
        val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0L } ?: 0L

        // Artwork only changes with the track. Decode it once and keep the 96 px thumb per
        // track. A miss is never cached as "checked": real players often publish the
        // notification before the session metadata, so the next update must try again.
        val key = "$title|$artist"
        if (key != artKey || artBitmap == null) {
            artKey = key
            val cached = artCache[key]?.takeIf { !it.isRecycled }
            artBitmap = cached ?: mediaArtwork(metadata, n)?.also { thumb ->
                if (!thumb.isRecycled) artCache[key] = thumb
            }
            artAccent = artBitmap?.let { ArtworkStyle.of(it)?.primary }
            if (cached == null) Log.i(
                "DDIsland",
                "art track=$key source=${if (artBitmap != null) "found" else "none"} " +
                    "uri=${metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)?.take(60) ?: "none"} " +
                    "large=${n.getLargeIcon() != null}",
            )
        }

        ensureOverlayRunning()
        IslandBus.post(LiveActivity(
            key = sbn.key,
            packageName = sbn.packageName,
            mode = IslandMode.MUSIC,
            title = title,
            subtitle = artist,
            appLabel = AppStyle.label(this, sbn.packageName),
            appIcon = AppStyle.icon(this, sbn.packageName),
            artwork = artBitmap,
            accent = artAccent ?: AppStyle.accent(this, sbn.packageName),
            contentIntent = n.contentIntent ?: controller?.sessionActivity,
            actions = n.actions.orEmpty().filter { it.actionIntent != null }
                .map { IslandAction(it.title?.toString().orEmpty(), it.actionIntent) },
            isPlaying = state?.state == PlaybackState.STATE_PLAYING || state?.state == PlaybackState.STATE_BUFFERING,
            positionMs = state?.position?.coerceAtLeast(0L) ?: 0L,
            positionUpdatedAt = state?.lastPositionUpdateTime?.takeIf { it > 0L } ?: SystemClock.elapsedRealtime(),
            playbackSpeed = state?.playbackSpeed?.takeIf { it > 0f } ?: 1f,
            durationMs = duration,
            hasMediaSession = controller != null,
        ))
    }

    /**
     * Music, timers, downloads, hotspot and screen recording notifications arrive while another
     * app is in front. If the overlay service is not running (not opened since boot, or killed),
     * bring it up so the live activity actually reaches the screen.
     */
    private fun ensureOverlayRunning() {
        if (IslandOverlayService.isRunning()) return
        if (!IslandPreferences.readSettings(this).overlayOn) return
        if (!Settings.canDrawOverlays(this) && !IslandAccessibilityService.isEnabled(this)) return
        runCatching {
            ContextCompat.startForegroundService(this, Intent(this, IslandOverlayService::class.java))
        }.onFailure { android.util.Log.i("DDIsland", "Could not start the overlay from the notification listener: ${it.message}") }
    }

    private fun largeIcon(n: Notification): Bitmap? = runCatching {
        n.getLargeIcon()?.loadDrawable(this)?.toBitmap(160, 160)
    }.getOrNull()

    /**
     * Android 16's ProgressStyle keeps its track and points in the notification extras.
     * Returns null for every other notification and on older Android, where the keys are absent.
     */
    private fun progressStyleData(extras: android.os.Bundle): ProgressStyleData? {
        val template = extras.getString(Notification.EXTRA_TEMPLATE)
        val hasPoints = extras.containsKey("android.progressPoints")
        if (template != LiveSignals.PROGRESS_STYLE && !hasPoints) return null
        val max = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0).takeIf { it > 0 } ?: 100
        val points = bundleList(extras, "android.progressPoints").mapNotNull { b ->
            val position = b.getInt("position", -1)
            if (position >= 0) position else null
        }
        val segments = bundleList(extras, "android.progressSegments").mapNotNull { b ->
            val length = b.getInt("length", 0)
            if (length > 0) length else null
        }
        return ProgressStyleData(
            progress = extras.getInt(Notification.EXTRA_PROGRESS, 0),
            max = max,
            indeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false),
            styledByProgress = extras.getBoolean("android.styledByProgress", false),
            pointPositions = points,
            segmentLengths = segments,
        )
    }

    @Suppress("DEPRECATION")
    private fun bundleList(extras: android.os.Bundle, key: String): List<android.os.Bundle> = runCatching {
        if (Build.VERSION.SDK_INT >= 33) extras.getParcelableArrayList(key, android.os.Bundle::class.java).orEmpty()
        else extras.getParcelableArrayList<android.os.Bundle>(key).orEmpty()
    }.getOrDefault(emptyList())

    private fun mediaArtwork(metadata: MediaMetadata?, n: Notification): Bitmap? {
        val bitmapArt = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val uri = metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ART_URI)
        val display = metadata?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val order = ArtworkSources.order(
            hasMetadataArt = bitmapArt != null,
            hasMetadataUri = !uri.isNullOrBlank(),
            hasLargeIcon = n.getLargeIcon() != null,
            hasDisplayIcon = display != null,
        )
        for (source in order) {
            val raw = when (source) {
                ArtworkSource.METADATA_ART -> bitmapArt
                ArtworkSource.METADATA_URI -> artworkFromUri(uri)
                ArtworkSource.LARGE_ICON -> largeIcon(n)
                ArtworkSource.DISPLAY_ICON -> display
            } ?: continue
            val result = runCatching { thumb(raw) }.getOrNull()
            if (result != null) return result
        }
        return null
    }

    /** Square centre crop, then one downscale to the 96 px thumb the island draws. */
    private fun thumb(raw: Bitmap, px: Int = 96): Bitmap {
        val soft = if (raw.config == Bitmap.Config.HARDWARE) raw.copy(Bitmap.Config.ARGB_8888, false) else raw
        if (soft.width <= px && soft.height <= px) return soft
        val side = minOf(soft.width, soft.height)
        val crop = if (soft.width == side && soft.height == side) soft
        else Bitmap.createBitmap(soft, (soft.width - side) / 2, (soft.height - side) / 2, side, side)
        val out = Bitmap.createScaledBitmap(crop, px, px, true)
        if (crop !== soft && crop !== raw && !crop.isRecycled) crop.recycle()
        return out
    }

    private fun artworkFromUri(uriText: String?): Bitmap? {
        if (uriText.isNullOrBlank()) return null
        val uri = runCatching { Uri.parse(uriText) }.getOrNull() ?: return null
        // Player providers often block plain openInputStream but still answer loadThumbnail.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val loaded = runCatching {
                contentResolver.loadThumbnail(uri, Size(256, 256), null)
            }.getOrNull()
            if (loaded != null) return loaded
        }
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 192) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }.getOrNull()
    }
}

/**
 * The notification allowlist: the only notification-backed activities the island may show.
 * A generic post (chat, email, promotion, a background service's "running" note) returns null and
 * is never mirrored. Pure, so a unit test can prove the rule without a phone.
 */
internal object IslandNotificationRules {
    private const val CALL = "call"
    private const val ALARM = "alarm"
    private const val NAVIGATION = "navigation"

    fun modeFor(
        category: String?,
        ongoing: Boolean,
        progress: Float?,
        chronometer: Boolean,
        subText: String,
    ): IslandMode? = when {
        category == CALL -> IslandMode.CALL
        category == ALARM -> IslandMode.ALARM
        // Turn-by-turn navigation is a real ongoing activity; a one-off navigation notice is not.
        ongoing && category == NAVIGATION -> IslandMode.NAVIGATION
        // A running download: determinate and not finished.
        ongoing && progress != null && progress < 1f -> IslandMode.DOWNLOAD
        // A running timer or stopwatch.
        ongoing && chronometer -> IslandMode.TIMER
        // Android's promoted Live Update: a true ongoing activity with its own status line.
        ongoing && subText.isNotBlank() -> IslandMode.LIVE
        else -> null
    }

    /**
     * Real ongoing activities the category allowlist does not name: the phone sharing its
     * connection (tethering/hotspot) and a screen or voice recording in progress.
     */
    fun fallbackMode(
        packageName: String,
        channel: String?,
        title: String,
        text: String,
        ongoing: Boolean,
        chronometer: Boolean,
    ): IslandMode? = when {
        !ongoing -> null
        LiveSignals.isHotspot(packageName, channel, true) -> IslandMode.HOTSPOT
        LiveSignals.isRecording(packageName, channel, title, text, true, chronometer) -> IslandMode.RECORDING
        else -> null
    }

    fun allows(mode: IslandMode?): Boolean = mode != null && mode != IslandMode.MESSAGE
}
