package com.dynamicdroid.app

import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.content.res.Configuration
import android.graphics.Color
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlin.math.max

/**
 * Hosts the island window and decides what it shows.
 *
 * - Only one activity holds the pill at a time. Any others wait in a small +N bubble beside it,
 *   and a tap on the pill cycles through them in priority order (call, music, timer, download,
 *   then the rest). A long press still opens the current card.
 * - Transient ones (messages, charging) briefly expand on top, then hand back.
 * - The ongoing activity hides while its app is open and flies into the island when you leave it.
 * - The window only ever grows before an animation and shrinks after it settles, so it never
 *   clips mid-animation and never blocks touches on the apps underneath.
 */
class IslandOverlayService : Service(), IslandBus.Listener, IslandView.Callbacks {
    private var windowManager: WindowManager? = null
    private var island: IslandView? = null
    private var params: WindowManager.LayoutParams? = null
    /** The window's original fit types, restored when the style returns to pill or ring. */
    private val defaultFitTypes: Int =
        if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams().fitInsetsTypes else 0
    private val handler = Handler(Looper.getMainLooper())

    /** Ongoing activities in arrival order; the ranked first one holds the pill. */
    private val ongoing = LinkedHashMap<String, LiveActivity>()
    /** When each app's last card ended, for the 60-second cooldown. */
    private val lastEnded = HashMap<String, Long>()
    /** The key whose card just ended: the next render falls back instead of opening a new card. */
    private var endedKey: String? = null
    private var transient: LiveActivity? = null
    /** Debug builds only: the demo card that should open as a full card. */
    private var demoExpandKey: String? = null
    /** A second card the user tapped: it keeps the pill until that activity ends. */
    private var primaryOverride: String? = null
    /** The stack list is open: the expanded card lists the stacked activities to pick from. */
    private var stackListOpen = false
    private var presentation = Presentation.COMPACT
    private var foregroundPkg: String? = null
    /** Feature switches, cached: render() must not parse preferences on every frame. */
    private var features = IslandFeatureSet()
    private var watcher: ForegroundWatcher? = null
    // main's detectors, unchanged: Bluetooth devices, system events, the cricket feed.
    private var devices: DeviceMonitor? = null
    private var events: SystemEvents? = null
    private var cricket: CricketScoreFeed? = null
    /** A newly started timer opens briefly, then morphs up into the pill. */
    private var timerPeek = false
    /** Foreground app hid the status bar (video, photos, games): tuck the island away. */
    private var fullscreen = false
    /** Alerts queue instead of stacking: the second waits for the first's dwell. */
    private val transientQueue = ArrayDeque<LiveActivity>()
    private val clearTransient = Runnable { popTransient() }
    /** Cards whose notification was just removed: the app may re-post it in a moment. */
    private val endGrace = IslandEndGrace()

    /** Order for the pill: a call, then music, a timer, a download, then everything else. */
    private fun activityRank(mode: IslandMode): Int = IslandStack.rank(mode)

    private fun dwellFor(a: LiveActivity): Long = when {
        // Hardware bars clear quickly like iOS; everything else uses the settings' dwell,
        // whose default is the 3 s the island has always used.
        a.isBar -> BAR_DWELL_MS
        a.mode == IslandMode.HOME -> HOME_DWELL_MS
        else -> IslandPreferences.readSettings(this).dwellMs.toLong()
    }

    /** The ringer switch and Do Not Disturb both broadcast; no polling. */
    private val ringerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!features.ringer) return
            // Ringer/silent/DND are noisy system chatter: IslandQuiet blocks them at the service,
            // so this receiver can never put a pill on the island. The switch stays for backwards
            // compatibility but the rule is absolute.
            if (!IslandQuiet.keeps(IslandMode.RINGER)) return
            val am = getSystemService(AudioManager::class.java) ?: return
            val state = when (am.ringerMode) {
                AudioManager.RINGER_MODE_VIBRATE -> RingerState.VIBRATE
                AudioManager.RINGER_MODE_SILENT -> RingerState.SILENT
                else -> RingerState.RING
            }
            val dnd = getSystemService(NotificationManager::class.java)
                ?.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
            val shown = if (dnd) RingerState.DND_ON else state
            showTransient(LiveActivity(
                key = "ringer", packageName = packageName, mode = IslandMode.RINGER,
                title = when (shown) {
                    RingerState.VIBRATE -> "Vibrate"
                    RingerState.SILENT -> "Silent"
                    RingerState.DND_ON -> "Do Not Disturb"
                    RingerState.DND_OFF -> "Do Not Disturb off"
                    else -> "Ring"
                },
                subtitle = "Ringer", appLabel = "Sound", appIcon = null, artwork = null,
                accent = Color.WHITE, ringer = shown,
            ))
        }
    }

    /** The resting pill shows the time, date and battery; no background poll. */
    private fun homeActivity(): LiveActivity {
        val pct = getSystemService(BatteryManager::class.java)
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val status = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return LiveActivity(
            key = "own:home", packageName = packageName, mode = IslandMode.HOME,
            title = "Home", subtitle = if (charging) "Charging" else "", appLabel = "Home",
            appIcon = null, artwork = null, accent = Color.WHITE,
            batteryPercent = pct?.takeIf { it >= 0 }, progress = null,
        )
    }

    override fun onHomeRequest() {
        showTransient(homeActivity())
    }

    private fun showTransient(next: LiveActivity) {
        if (!IslandQuiet.keeps(next)) return
        stackListOpen = false
        transient = next
        handler.removeCallbacks(clearTransient)
        handler.postDelayed(clearTransient, dwellFor(next))
        render()
    }

    private fun popTransient() {
        transient = null
        val next = transientQueue.removeFirstOrNull()
        if (next != null) { showTransient(next); return }
        render()
    }
    private val autoCollapse = Runnable {
        timerPeek = false
        if (transient == null && presentation == Presentation.EXPANDED) {
            presentation = Presentation.COMPACT
            render()
        }
    }

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_POWER_CONNECTED) return
            val level = getSystemService(BatteryManager::class.java)
                ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: return
            onActivity(LiveActivity(
                key = "charging", packageName = packageName, mode = IslandMode.CHARGING,
                title = "$level%", subtitle = "Charging", appLabel = "Battery",
                appIcon = null, artwork = null, accent = AppStyle.GREEN,
            ))
        }
    }

    // ---------------------------------------------------------------- wake / unlock intro
    //
    // The intro used to fire on SCREEN_ON, i.e. behind the lock screen, so it was never seen.
    // Now the island hides as a dot when the screen turns off and grows out once the phone is
    // actually unlocked and the unlock animation has cleared.

    private var introArmed = false
    private var screenOn = true
    private val playIntro = Runnable { island?.playIntro() }
    private val waitForUnlock = object : Runnable {
        override fun run() {
            if (!introArmed) return
            val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
            val screenOn = getSystemService(PowerManager::class.java)?.isInteractive != false
            when {
                !screenOn -> Unit
                !locked -> {
                    introArmed = false
                    handler.postDelayed(playIntro, UNLOCK_SETTLE_MS)
                }
                else -> handler.postDelayed(this, 200L)
            }
        }
    }

    private val wakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    handler.removeCallbacks(waitForUnlock)
                    handler.removeCallbacks(playIntro)
                    introArmed = true
                    fullscreen = false
                    screenOn = false
                    watcher?.setScreenOn(false)
                    syncKeyguardPolling()
                    island?.hideForIntro()
                    // Nothing may stay on screen while it is off or locked.
                    render()
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    screenOn = true
                    watcher?.setScreenOn(true)
                    syncKeyguardPolling()
                    // Reveal only when the phone is unlocked; a lock screen keeps it hidden.
                    render()
                    handler.removeCallbacks(waitForUnlock)
                    handler.post(waitForUnlock)
                    if (intent.action == Intent.ACTION_USER_PRESENT) {
                        // Face ID equivalent: the keyguard just accepted an unlock.
                        handler.postDelayed(unlockPing, 1_200L)
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        createChannel()
        startForeground(NOTIFICATION_ID, NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Dynamic Island is on")
            .setContentText("Music, calls and messages appear at the top of your screen")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .build())
        ContextCompat.registerReceiver(
            this, powerReceiver, IntentFilter(Intent.ACTION_POWER_CONNECTED), ContextCompat.RECEIVER_EXPORTED
        )
        ContextCompat.registerReceiver(
            this, wakeReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
            ContextCompat.RECEIVER_EXPORTED
        )
        features = IslandFeatures.read(this)
        ContextCompat.registerReceiver(
            this, ringerReceiver,
            IntentFilter().apply {
                addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
                addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        watcher = ForegroundWatcher(this, ::onForegroundChanged)
        devices = DeviceMonitor(this, ::onActivity).also { it.start() }
        events = SystemEvents(this, ::onActivity, ::onRemoved).also { it.start() }
        if (features.autoCricket && features.cricketPill) {
            cricket = CricketScoreFeed(this, ::onActivity, ::onRemoved).also { it.start() }
        }
        IslandAccessibilityService.onChanged = { handler.post { reattach() } }
        IslandAccessibilityService.onKeyboardChanged = { up ->
            // The bar window sits above the keyboard: pass every touch through while it shows.
            handler.post {
                if (keyboardUp == up) return@post
                keyboardUp = up
                render()
            }
        }
        attachWindow()
        IslandBus.listener = this
        signals = SystemSignals(this, ::onActivity) { key -> onRemoved(key) }.also { it.start() }
        // Settings are read on the hot paths (every render, dwell, activity); parse them once off
        // the main thread so nothing on the unlock path ever touches disk.
        Thread { IslandPreferences.warm(this) }.start()
    }

    private var signals: SystemSignals? = null
    private var lastLocked = false
    private var keyguardPolling = false

    /** The keyguard has no "changed" broadcast: poll it so conceal/reveal follows the lock. */
    private val keyguardTick = object : Runnable {
        override fun run() {
            if (!keyguardPolling) return
            val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
            if (locked != lastLocked) {
                lastLocked = locked
                render()
            }
            handler.postDelayed(this, KEYGUARD_POLL_MS)
        }
    }

    /**
     * The poll only exists to notice the keyguard while something is on screen to conceal; an idle
     * island (or a sleeping screen) has nothing to hide, so it must not wake the process at all.
     * Every render() re-reads the lock state itself, so concealment is never stale.
     */
    private fun syncKeyguardPolling() {
        val wanted = screenOn && (ongoing.isNotEmpty() || transient != null)
        if (wanted == keyguardPolling) return
        keyguardPolling = wanted
        handler.removeCallbacks(keyguardTick)
        if (!wanted) return
        lastLocked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        handler.postDelayed(keyguardTick, KEYGUARD_POLL_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The settings switch is the single source of truth: an overlay the user turned off
        // stays off even if a stale pending start arrives.
        if (!IslandPreferences.readSettings(this).overlayOn) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (island == null && attachWindow()) render()
        if (intent?.action == ACTION_FIT) {
            island?.let { view ->
                // Reserve vertical room before moving or scaling the island.
                growWindow(resources.displayMetrics.widthPixels to resources.displayMetrics.heightPixels, false)
                view.applyFit(IslandPreferences.read(this))
                render()
            }
        }
        if (intent?.action == ACTION_TEST) {
            // Placement check from the settings screen (and the device test): a plain compact
            // card, held long enough for the reviewer to see where the island sits.
            presentation = Presentation.COMPACT
            showTransient(
                LiveActivity(
                    "placement-test", packageName, IslandMode.MUSIC,
                    getString(R.string.placement_test_title), getString(R.string.placement_test_text),
                    getString(R.string.app_name), null, null, 0xFFFFFFFF.toInt(), isPlaying = true,
                )
            )
            handler.removeCallbacks(clearTransient)
            handler.postDelayed(clearTransient, 12_000L)
        }
        if (intent?.action == ACTION_THEME) {
            island?.applyTheme(IslandPreferences.readTheme(this))
        }
        if (intent?.action == ACTION_CUSTOMIZATION) {
            val previousStyle = features.islandStyle
            features = IslandFeatures.read(this)
            // Gravity, inset fitting, flags and size all follow the style, and a relayout keeps the
            // frame the window was added with. So a style change takes the window down and adds it
            // again; render() then puts the live activity back in the new style.
            if (IslandStyleSwitch.needsNewWindow(previousStyle, features.islandStyle)) {
                reattach(playIntro = false)
            } else {
                island?.applyFeatures(features)
            }
            devices?.stop(); devices?.start()
            events?.refresh()
            // The cricket switch is absolute: off stops the download and clears the pill now.
            cricket?.stop()
            cricket = null
            if (!features.cricketPill) IslandBus.remove(CricketScores.KEY)
            else if (features.autoCricket) {
                cricket = CricketScoreFeed(this, ::onActivity, ::onRemoved).also { it.start() }
            }
            render()
        }
        if (intent?.action == ACTION_WALLPAPER) {
            island?.applyWallpaper(WallpaperSkinStore.read(this), WallpaperSkinStore.image(this))
        }
        intent?.getStringExtra("remove_key")?.let {
            if (it == demoExpandKey) demoExpandKey = null
            IslandBus.remove(it)
        }
        if (intent?.hasExtra("demo") == true &&
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        ) {
            // Debug builds only: a demo card from adb, so no activity window covers the island.
            runCatching {
                val debug = Class.forName("com.dynamicdroid.app.DebugDemo")
                val key = intent.getStringExtra("id") ?: "demo-${intent.getStringExtra("demo")}"
                val activity = debug.getMethod("build", android.content.Context::class.java, Intent::class.java, String::class.java)
                    .invoke(null, this, intent, key) as LiveActivity
                if (intent.getBooleanExtra("expand", true)) demoExpandKey = key
                handler.postDelayed({ IslandBus.post(activity) }, 600L)
                // A second card for the same shot: --es second <mode>.
                intent.getStringExtra("second")?.let { mode ->
                    val secondIntent = Intent(intent).putExtra("mode", mode).putExtra("demo", mode)
                    val second = debug.getMethod("build", android.content.Context::class.java, Intent::class.java, String::class.java)
                        .invoke(null, this, secondIntent, "demo-second-$mode") as LiveActivity
                    // Posted as a real activity: render() decides whether it takes the
                    // second card or the pill.
                    handler.postDelayed({ IslandBus.post(second) }, 900L)
                }
            }
        }
        if (ongoing.isNotEmpty()) watcher?.start()
        return START_STICKY
    }

    /**
     * Prefers an accessibility overlay (above the status bar, so taps at the top reach the island)
     * and falls back to a normal overlay (below the status bar) when that isn't switched on.
     */
    private fun attachWindow(intro: Boolean = true): Boolean {
        val a11y = IslandAccessibilityService.instance
        if (a11y == null && !Settings.canDrawOverlays(this)) return false
        val host: Context = a11y ?: this
        val wm = host.getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm
        val view = IslandView(host).also {
            it.callbacks = this
            it.applyFit(IslandPreferences.read(this))
            it.applyTheme(IslandPreferences.readTheme(this))
            it.applyFeatures(features)
            it.applyWallpaper(WallpaperSkinStore.read(this), WallpaperSkinStore.image(this))
            it.setLiveScreenCaptureEnabled(LiveScreenFrames.isActive)
        }
        island = view
        // The window is only a canvas for the island shapes. It gets no background of its own and
        // no dim behind it, so the status-bar band is never painted: the system's own bar, clock
        // and battery stay exactly as they are. Nothing is drawn outside the pill, card or circles.
        view.setBackgroundColor(Color.TRANSPARENT)
        // Reads the *current* island: reattach replaces the view, and a captured one would be stale.
        IslandBus.probe = { island?.logAccessibilityNode() }
        val (w, h) = view.windowSizeFor(null, Presentation.IDLE)
        val type = if (a11y != null) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        val lp = WindowManager.LayoutParams(
            w, h, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 0
            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        // The island draws its own motion: the platform must never slide the window itself.
        IslandWindowMotion.apply(lp)
        applyGestureWindowMode(lp, view.gestureBarActive())
        params = lp
        if (runCatching { wm.addView(view, lp) }.isFailure) {
            island = null; params = null
            return false
        }
        if (intro) {
            view.hideForIntro()
            view.post { view.playIntro() }
        }
        return true
    }

    private fun detachWindow() {
        island?.let { v -> runCatching { windowManager?.removeView(v) } }
        island = null
        params = null
    }

    private fun reattach(playIntro: Boolean = true) {
        detachWindow()
        if (attachWindow(playIntro)) render()
    }

    /** Rotation changes the window width; the island rebuilds its layout for the new band. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        handler.post { if (island != null) reattach(playIntro = false) }
    }

    // ---------------------------------------------------------------- state

    private fun render(absorb: Boolean = false) {
        val view = island ?: return
        // Defensive sweep: drop any noisy system pill that was already held in state (for
        // example carried over from an older build). No style can draw it after this: pill,
        // gesture bar, camera ring, open card or the stack list all read from this state.
        ongoing.entries.removeAll { !IslandQuiet.keeps(it.value) }
        transient?.takeIf { !IslandQuiet.keeps(it) }?.let { transient = null }
        transientQueue.removeAll { !IslandQuiet.keeps(it) }
        // A finished countdown is a calm state: the island goes away instead of sitting at 0:00.
        ongoing.entries.firstOrNull {
            it.value.mode == IslandMode.TIMER && it.value.pausedTimerMs == null && it.value.clockMs() == 0L
        }?.let {
            ongoing.remove(it.key)
            noteEnded(it.key, it.value)
            if (ongoing.isEmpty()) watcher?.stop()
        }
        // Clean end: the card that just ended falls back to the pill (or to idle). It never opens
        // the next activity's card, so nothing flashes that the user did not ask for.
        endedKey?.let { key ->
            if (view.activity?.key == key) {
                presentation = Presentation.COMPACT
                handler.removeCallbacks(autoCollapse)
                if (transient == null) timerPeek = false
            }
            endedKey = null
        }
        val t = transient
        val live = ongoing.values.filter { it.packageName != foregroundPkg }
        // Priority decides the pill and the second card. Equal ranks keep the newest first,
        // as the arrival order did before. A tapped second card holds the pill until it ends.
        val ranked = live.withIndex()
            .sortedWith(compareBy({ activityRank(it.value.mode) }, { -it.index }))
            .map { it.value }.toMutableList()
        primaryOverride?.let { key ->
            val chosen = ranked.firstOrNull { it.key == key }
            if (chosen == null) primaryOverride = null
            else { ranked.remove(chosen); ranked.add(0, chosen) }
        }
        val o = ranked.firstOrNull()
        val a = t ?: o
        // A stack list with fewer than two activities has nothing to pick from; close it.
        if (stackListOpen && (t != null || o == null || ranked.size < 2)) stackListOpen = false
        val p = when {
            t != null -> when {
                // A running capture shows its clock in the pill; only one-glyph pings are circles.
                IslandScenarios.isCapture(t.mode) -> Presentation.COMPACT
                t.isPing -> Presentation.CIRCLE
                t.isBar -> Presentation.BAR
                else -> Presentation.EXPANDED
            }
            o == null -> Presentation.IDLE
            stackListOpen -> Presentation.EXPANDED
            o.key == demoExpandKey -> Presentation.EXPANDED
            else -> presentation
        }
        // One card at a time: every activity after the first is a count on the pill, never a
        // second card. A transient card covers the screen, so it shows no count for its dwell.
        view.setStack(if (t == null && o != null) ranked.size - 1 else 0)
        view.setStackList(if (stackListOpen && t == null && o != null) ranked else null)
        // Calls stay visible even over fullscreen video; everything else steps aside. The
        // island also hides behind the keyguard instead of leaving a black pill on the lock screen.
        val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        val awake = getSystemService(PowerManager::class.java)?.isInteractive != false
        // Screen off or the keyguard showing: the island is off at once, with no fade, and it
        // comes back when the phone is unlocked. The keyguard gets no overlay at all.
        val lockHidden = IslandScreenState.hidesForLock(locked, awake)
        view.setScreenHidden(lockHidden)
        val mediaApp = features.hideForMedia && foregroundPkg in MEDIA_PACKAGES
        // The bottom bar sits under no system bar, so a fullscreen app cannot hide it.
        val hidesForFullscreen = fullscreen && !view.gestureBarActive()
        val concealed = lockHidden || (hidesForFullscreen && a?.mode != IslandMode.CALL) ||
            (a == null && !features.idlePill) || (mediaApp && a?.mode != IslandMode.CALL)
        view.setConcealed(concealed)
        // A settled idle or hidden window is touch-through; restore touches the moment something shows.
        params?.let { lp ->
            // The idle pill takes a tap to open the home card; it is a thin strip at the
            // camera, not the whole band.
            // Camera ring idle shows nothing, so only a live activity takes touches.
            // Gesture bar idle draws nothing, so it takes no touches until an activity is live.
            val touchable = takesTouches(view, concealed)
            val isOff = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0
            if (touchable == isOff) {
                lp.flags = if (touchable) lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                else lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                runCatching { windowManager?.updateViewLayout(view, lp) }
            }
        }
        val changedPresentation = view.activity?.key != a?.key || view.presentation != p
        // Per-second notification updates must not keep restarting the timer's peek.
        if (changedPresentation) {
            handler.removeCallbacks(autoCollapse)
            if (t == null && p == Presentation.EXPANDED && a?.mode != IslandMode.CALL) {
                val delay = if (timerPeek && a?.mode == IslandMode.TIMER) TIMER_PEEK_MS else EXPANDED_TIMEOUT_MS
                handler.postDelayed(autoCollapse, delay)
            }
        }
        if (absorb) android.util.Log.println(android.util.Log.INFO, "IslandHandoff", "Native return started")
        // The camera fly-in belongs to the top island, not the bottom gesture bar.
        val flyIn = absorb && !view.gestureBarActive()
        growWindow(view.windowSizeFor(a, p), flyIn)
        view.show(a, p, flyIn)
        syncKeyguardPolling()
    }

    override fun onActivity(activity: LiveActivity) {
        // Quiet system chatter never reaches the island, whatever the source posts.
        if (!IslandQuiet.keeps(activity)) return
        // Behaviour switches: the four live-activitiy kinds can be muted per category.
        // System pings are not switchable, and every default keeps them all on.
        if (!IslandPreferences.readSettings(this).allows(activity.mode)) return
        // A late score post from a stopped feed must never bring the cricket pill back.
        if (!features.cricketPill && activity.key == CricketScores.KEY) return
        if (activity.mode == IslandMode.BRIGHTNESS && !features.brightness) return
        // The user's own filter: block list, quiet hours and the 60-second cooldown.
        if (filtered(activity)) return
        if (activity.isTransient) {
            when {
                transient?.key == activity.key -> {
                    transient = activity
                    handler.removeCallbacks(clearTransient)
                    handler.postDelayed(clearTransient, dwellFor(activity))
                }
                transient == null -> showTransient(activity)
                else -> {
                    // Queue, do not stack: replace an older copy of the same alert.
                    transientQueue.removeAll { it.key == activity.key }
                    transientQueue.addLast(activity)
                }
            }
        } else {
            // A re-post of a held card is the same activity, not a new one: drop its grace, so the
            // cooldown never blocks it and the card never blinks between the two posts.
            for (heldKey in endGrace.revive(activity.key, activity.packageName, activity.mode)) {
                if (heldKey != activity.key) ongoing.remove(heldKey)
            }
            handler.removeCallbacks(graceEnd)
            scheduleGraceEnd()
            val isNew = ongoing[activity.key] == null
            ongoing.remove(activity.key)
            ongoing[activity.key] = activity
            if (isNew) {
                timerPeek = activity.mode == IslandMode.TIMER
                if (IslandScenarios.isCapture(activity.mode)) presentation = Presentation.COMPACT
                // A call or timer peeks expanded only when it arrives alone. With another
                // activity already live the newest takes the pill and the older one detaches,
                // which an expanded card would hide entirely.
                presentation = when {
                    ongoing.size > 1 -> Presentation.COMPACT
                    activity.mode == IslandMode.CALL || activity.mode == IslandMode.TIMER ->
                        Presentation.EXPANDED
                    else -> Presentation.COMPACT
                }
            }
            watcher?.start()
        }
        render()
    }

    /** Tap on a detached circle: it trades places with the pill activity. */
    override fun onSwap(activity: LiveActivity) {
        val moved = ongoing.remove(activity.key) ?: return
        ongoing[activity.key] = moved
        primaryOverride = null
        presentation = Presentation.COMPACT
        render()
    }

    override fun onRemoved(key: String) {
        if (transient?.key == key) {
            transient = null
            stackListOpen = false
            handler.removeCallbacks(clearTransient)
            endedKey = key
            render()
            return
        }
        val removed = ongoing[key]
        if (removed != null) {
            // Apps refresh a live notification by cancelling and posting it again. Hold the card
            // for a moment instead of ending it, so the bar never blinks out and back and the
            // cooldown never treats the refreshed card as a new activity.
            endGrace.hold(key, removed.packageName, removed.mode, SystemClock.elapsedRealtime())
            scheduleGraceEnd()
            return
        }
        render()
    }

    /** Ends a held card once its grace window has passed, then waits for the next one. */
    private val graceEnd = object : Runnable {
        override fun run() {
            var ended = false
            for (key in endGrace.expired(SystemClock.elapsedRealtime())) {
                ongoing.remove(key)?.let { removed ->
                    noteEnded(key, removed)
                    ended = true
                }
            }
            if (!ended) { scheduleGraceEnd(); return }
            presentation = Presentation.COMPACT
            if (ongoing.isEmpty()) watcher?.stop()
            render()
            scheduleGraceEnd()
        }
    }

    private fun scheduleGraceEnd() {
        handler.removeCallbacks(graceEnd)
        if (endGrace.waiting() == 0) return
        handler.postDelayed(graceEnd, IslandEndGrace.REPOST_GRACE_MS)
    }

    /** Remember when a card ended: the cooldown and the clean-end fallback both read this. */
    private fun noteEnded(key: String, activity: LiveActivity) {
        endedKey = key
        if (activity.packageName != packageName) lastEnded[activity.packageName] = SystemClock.elapsedRealtime()
    }

    /** True when the user's filters keep this activity off the island right now. */
    private fun filtered(activity: LiveActivity): Boolean {
        val reason = IslandFilterRules.reason(
            mode = activity.mode,
            packageName = activity.packageName,
            blocked = IslandCustomization.blockedApps(this),
            quiet = IslandCustomization.quietNow(this),
            cooldownMs = if (IslandCustomization.cooldownEnabled(this)) IslandFilterRules.COOLDOWN_MS else 0L,
            endedAt = lastEnded[activity.packageName],
            now = SystemClock.elapsedRealtime(),
            // Updates of the activity already on screen are never held back by the cooldown.
            isNewKey = ongoing[activity.key] == null && transient?.key != activity.key,
        )
        if (reason == IslandFilterRules.Drop.NONE) return false
        if (IslandView.traceMotion) android.util.Log.d("DDFilter", "$reason ${activity.key}")
        return true
    }

    private fun onForegroundChanged(pkg: String) {
        val previous = foregroundPkg
        foregroundPkg = pkg
        // Reels and full-screen players never hide the status bar, so the package is the signal.
        if (features.hideForMedia && (pkg in MEDIA_PACKAGES || previous in MEDIA_PACKAGES)) {
            render()
        }
        val o = ongoing.values.lastOrNull()
        android.util.Log.println(android.util.Log.DEBUG, "IslandHandoff", "foreground $previous -> $pkg source=${o?.packageName} " +
            "home=unknown unlocked=${getSystemService(PowerManager::class.java)?.isInteractive == true && getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false}")
        if (o == null) return
        if (previous == o.packageName && pkg != o.packageName && transient == null) {
            // Swiped away from the app: fly it into the island.
            presentation = Presentation.COMPACT
            render(absorb = (island?.activity?.key != o.key) &&
                getSystemService(PowerManager::class.java)?.isInteractive == true &&
                getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false)
        } else if (pkg == o.packageName || previous == o.packageName) {
            render()
        }
    }

    // ---------------------------------------------------------------- island callbacks

    override fun onOpen(activity: LiveActivity) {
        stackListOpen = false
        launch(activity.contentIntent, activity.packageName)
        if (activity === transient || activity.key == transient?.key) {
            transient = null
            handler.removeCallbacks(clearTransient)
        } else {
            presentation = Presentation.COMPACT
        }
        render()
    }

    override fun onAction(activity: LiveActivity, action: IslandAction) {
        send(action.intent)
        if (activity.key == transient?.key) {
            transient = null
            handler.removeCallbacks(clearTransient)
            render()
        }
    }

    override fun onMedia(activity: LiveActivity, command: String, positionMs: Long?) {
        if (IslandBus.mediaControl?.invoke(command, positionMs) == true) return
        // No media session: fall back to the notification's own buttons.
        val words = when (command) {
            IslandBus.MEDIA_PREVIOUS -> listOf("previous", "prev", "rewind", "back")
            IslandBus.MEDIA_NEXT -> listOf("next", "skip", "forward")
            IslandBus.MEDIA_TOGGLE -> listOf("pause", "play")
            else -> emptyList()
        }
        activity.actions.firstOrNull { a -> words.any { a.label.contains(it, ignoreCase = true) } }
            ?.let { send(it.intent) }
    }

    override fun onExpandRequest() {
        if (IslandView.traceMotion) android.util.Log.d("DDEvent", "expand-request")
        if (transient != null || ongoing.isEmpty()) return
        stackListOpen = false
        timerPeek = false
        presentation = Presentation.EXPANDED
        render()
    }

    /** Long press or +N tap: list the stacked activities in the card so the user can pick one. */
    override fun onStackRequest() {
        if (transient != null || ongoing.isEmpty()) return
        val live = ongoing.values.filter { it.packageName != foregroundPkg }
        if (live.size < 2) { onExpandRequest(); return }
        stackListOpen = true
        presentation = Presentation.EXPANDED
        handler.removeCallbacks(autoCollapse)
        render()
    }

    override fun onPickStack(activity: LiveActivity) {
        stackListOpen = false
        primaryOverride = activity.key
        presentation = Presentation.COMPACT
        render()
    }

    override fun onCollapseRequest() {
        stackListOpen = false
        if (transient != null) {
            transient = null
            handler.removeCallbacks(clearTransient)
        } else {
            presentation = Presentation.COMPACT
        }
        render()
    }

    override fun onDismiss(activity: LiveActivity) {
        stackListOpen = false
        if (activity.isTransient) {
            transient = null
            handler.removeCallbacks(clearTransient)
            render()
            return
        }
        // Swiped away: drop the island state and mute the notification until it is removed.
        if (activity.mode != IslandMode.CALL) {
            ongoing.remove(activity.key)
            IslandBus.forget(activity.key)
            if (ongoing.isEmpty()) watcher?.stop()
            handler.removeCallbacks(autoCollapse)
        }
        presentation = Presentation.COMPACT
        render()
    }

    /** Tap on the pill: the next activity in priority order takes it. */
    override fun onCycle() {
        val live = ongoing.values.filter { it.packageName != foregroundPkg }
        if (live.size < 2) return
        val ranked = live.withIndex()
            .sortedWith(compareBy({ activityRank(it.value.mode) }, { -it.index }))
            .map { it.value }
        val current = primaryOverride ?: ranked.first().key
        val at = ranked.indexOfFirst { it.key == current }
        primaryOverride = ranked[(if (at < 0) 0 else at + 1) % ranked.size].key
        stackListOpen = false
        timerPeek = false
        // A side swipe on the open card keeps the card open; on the pill it stays a pill.
        presentation = if (presentation == Presentation.EXPANDED) Presentation.EXPANDED else Presentation.COMPACT
        render()
    }

    private val unlockPing = Runnable {
        onActivity(LiveActivity(
            key = "unlock", packageName = "android", mode = IslandMode.UNLOCK,
            title = "Unlocked", subtitle = "Face ID", appLabel = "System",
            appIcon = null, artwork = null, accent = NothingStyle.foreground,
        ))
    }

    override fun onFullscreenChanged(fullscreen: Boolean) {
        if (this.fullscreen == fullscreen) return
        this.fullscreen = fullscreen
        render()
    }

    override fun onInteraction() {
        // Keep things open while the user is touching them.
        transient?.let {
            handler.removeCallbacks(clearTransient)
            handler.postDelayed(clearTransient, MESSAGE_TIMEOUT_MS)
        }
        if (presentation == Presentation.EXPANDED && transient == null) {
            handler.removeCallbacks(autoCollapse)
            if (ongoing.values.lastOrNull()?.mode != IslandMode.CALL) handler.postDelayed(autoCollapse, EXPANDED_TIMEOUT_MS)
        }
    }

    override fun onSettled() {
        val view = island ?: return
        val lp = params ?: return
        val a = view.activity
        val (w, h) = view.windowSizeFor(a, view.presentation)
        var changed = false
        val touchable = takesTouches(view, view.isConcealed)
        val flags = if (touchable) lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (lp.flags != flags) { lp.flags = flags; changed = true }
        val hFinal = if (dragSpace) maxOf(h, view.windowSizeFor(a, Presentation.EXPANDED).second) else h
        if (lp.width != w || lp.height != hFinal) {
            lp.width = w
            lp.height = hFinal
            changed = true
        }
        if (applyGestureWindowMode(lp, view.gestureBarActive())) changed = true
        if (changed) runCatching { windowManager?.updateViewLayout(view, lp) }
        // The window may have grown or shrunk: the bar's touchable parts moved with it.
        view.publishTouchableRegion()
    }

    /** True while the keyboard is over the bottom bar's window. */
    private var keyboardUp = false

    /** One touch rule for render() and onSettled(), so the two can never disagree. */
    private fun takesTouches(view: IslandView, concealed: Boolean): Boolean {
        val idle = features.idlePill && features.homeCard &&
            !view.ringModeActive() && !view.gestureBarActive()
        return IslandTouchPolicy.takesTouches(
            showing = view.activity != null,
            idlePill = idle,
            homeCard = true,
            concealed = concealed,
            flying = false,
            passing = false,
            keyboard = keyboardUp && view.gestureBarActive(),
        )
    }

    private var dragSpace = false

    override fun onDragSpace(need: Boolean) {
        if (dragSpace == need) return
        dragSpace = need
        val view = island ?: return
        val lp = params ?: return
        val (w, h) = view.windowSizeFor(view.activity, view.presentation)
        // Reserve both axes for the drag preview; release only after the springs settle.
        val expanded = view.windowSizeFor(view.activity, Presentation.EXPANDED)
        val targetW = if (need) maxOf(lp.width, w, expanded.first) else maxOf(lp.width, w)
        val targetH = if (need) maxOf(lp.height, h, expanded.second) else maxOf(lp.height, h)
        val modeChanged = applyGestureWindowMode(lp, view.gestureBarActive())
        if (lp.width == targetW && lp.height == targetH && !modeChanged) return
        lp.width = targetW
        lp.height = targetH
        runCatching { windowManager?.updateViewLayout(view, lp) }
    }

    /**
     * Gesture bar windows are bottom-anchored and fitted above the navigation bar: the system
     * draws its own navigation bar above app overlays, so a glow drawn behind it is invisible.
     * The pill and camera ring keep the top-anchored, no-limits layout behind the status bar.
     */
    private fun applyGestureWindowMode(lp: WindowManager.LayoutParams, gesture: Boolean): Boolean {
        // Every relayout passes here, so the no-move switch is restored even on a new window.
        IslandWindowMotion.apply(lp)
        var changed = false
        val noLimits = WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        val flags = if (gesture) lp.flags and noLimits.inv() else lp.flags or noLimits
        if (flags != lp.flags) {
            lp.flags = flags
            changed = true
        }
        val gravity = if (gesture) Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        else Gravity.TOP or Gravity.CENTER_HORIZONTAL
        if (lp.gravity != gravity) {
            lp.gravity = gravity
            changed = true
        }
        if (Build.VERSION.SDK_INT >= 30) {
            val fitTypes = if (gesture) WindowInsets.Type.navigationBars() else defaultFitTypes
            if (lp.fitInsetsTypes != fitTypes) {
                lp.fitInsetsTypes = fitTypes
                changed = true
            }
        }
        if (lp.y != 0) {
            lp.y = 0
            changed = true
        }
        return changed
    }

    // ---------------------------------------------------------------- window

    private fun growWindow(target: Pair<Int, Int>, absorb: Boolean) {
        val view = island ?: return
        val lp = params ?: return
        val dm = resources.displayMetrics
        val (w, h) = if (absorb || view.isAbsorbing) {
            dm.widthPixels to dm.heightPixels
        } else {
            max(lp.width, target.first) to max(lp.height, target.second)
        }
        // During the fly-in the window covers the screen, so let every touch pass through.
        if (absorb) lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        // Gesture bar style sits at the bottom edge; the pill and ring sit at the top.
        // Never flip a bottom island to top gravity during activity updates.
        val gesture = view.gestureBarActive()
        val modeChanged = applyGestureWindowMode(lp, gesture)
        if (lp.width == w && lp.height == h && !modeChanged) return
        lp.width = w
        lp.height = h
        runCatching { windowManager?.updateViewLayout(view, lp) }
    }

    // ---------------------------------------------------------------- launching

    private fun launch(pendingIntent: PendingIntent?, pkg: String) {
        if (send(pendingIntent)) return
        packageManager.getLaunchIntentForPackage(pkg)?.let {
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(it) }
        }
    }

    /**
     * Android 14+ blocks activity launches from a PendingIntent sent by a background app unless
     * the sender opts in. This was why tapping "open" often did nothing.
     */
    private fun send(pendingIntent: PendingIntent?): Boolean {
        pendingIntent ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= 34) {
                val options = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                pendingIntent.send(this, 0, null, null, null, null, options.toBundle())
            } else {
                pendingIntent.send()
            }
            true
        } catch (_: PendingIntent.CanceledException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    override fun onDestroy() {
        devices?.stop()
        events?.stop()
        cricket?.stop()
        runCatching { unregisterReceiver(ringerReceiver) }
        if (instance === this) instance = null
        signals?.stop()
        handler.removeCallbacks(keyguardTick)
        handler.removeCallbacks(unlockPing)
        if (IslandBus.listener === this) IslandBus.listener = null
        IslandBus.probe = null
        IslandAccessibilityService.onChanged = null
        IslandAccessibilityService.onKeyboardChanged = null
        keyboardUp = false
        watcher?.stop()
        handler.removeCallbacksAndMessages(null)
        detachWindow()
        runCatching { unregisterReceiver(powerReceiver) }
        runCatching { unregisterReceiver(wakeReceiver) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Dynamic Island service", NotificationManager.IMPORTANCE_MIN)
            )
        }
    }

    companion object {
        @Volatile private var instance: IslandOverlayService? = null

        /** True while the overlay service is alive and listening for live activities. */
        fun isRunning(): Boolean = instance != null

        /** A screen capture started or stopped: the island's glass switches source. */
        fun onLiveCaptureStateChanged() {
            instance?.let { service ->
                service.handler.post {
                    service.island?.setLiveScreenCaptureEnabled(LiveScreenFrames.isActive)
                }
            }
        }

        /** Apps that play full-screen video without hiding the status bar. */
        private val MEDIA_PACKAGES = setOf(
            "com.google.android.youtube", "com.google.android.apps.youtube.music",
            "com.netflix.mediaclient", "com.amazon.avod.thirdpartyclient",
            "com.disney.disneyplus", "com.hulu.plus", "com.hbo.hbonow",
            "com.instagram.android", "com.zhiliaoapp.musically", "tv.twitch.android.app",
            "org.videolan.vlc", "com.mxtech.videoplayer.ad", "com.google.android.apps.photos",
        )

        const val ACTION_CUSTOMIZATION = "com.dynamicdroid.app.CUSTOMIZATION"
        const val ACTION_TEST = "com.dynamicdroid.app.TEST_PLACEMENT"
        const val ACTION_WALLPAPER = "com.dynamicdroid.app.UPDATE_WALLPAPER"
        const val ACTION_QUICK = "com.dynamicdroid.app.QUICK"
        const val EXTRA_WHAT = "what"
        const val PAUSE_MS = 15 * 60 * 1000L
        private const val HOME_DWELL_MS = 6_000L
        const val ACTION_FIT = "com.dynamicdroid.app.UPDATE_FIT"
        const val ACTION_THEME = "com.dynamicdroid.app.UPDATE_THEME"
        private const val CHANNEL_ID = "dynamic_island"
        private const val NOTIFICATION_ID = 7104
        private const val EXPANDED_TIMEOUT_MS = 6_000L
        private const val KEYGUARD_POLL_MS = 700L
        /** The brightness bar clears in about 1.5 s. */
        private const val BAR_DWELL_MS = 1_500L
        /** Apple dwells ~3 s on an alert before collapsing back to compact. */
        private const val MESSAGE_TIMEOUT_MS = 3_000L
        private const val TIMER_PEEK_MS = 3_000L
        /** Lets the system's unlock animation finish so the intro is actually visible. */
        private const val UNLOCK_SETTLE_MS = 320L
    }
}
