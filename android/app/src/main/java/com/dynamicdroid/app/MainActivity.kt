package com.dynamicdroid.app

import android.Manifest
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.updatePadding

class MainActivity : AppCompatActivity() {
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    private lateinit var preview: IslandView
    private lateinit var screen: SettingsScreen
    private var demo: LiveActivity? = null
    private var demoPresentation = Presentation.COMPACT

    private var settings = IslandSettings()
    private var fit = IslandFit()
    private var theme = IslandTheme()

    private var overlaySwitch: SettingsScreen.SwitchRow? = null
    private var hapticsSwitch: SettingsScreen.SwitchRow? = null
    private var motionSwitch: SettingsScreen.SwitchRow? = null
    private var themeSwitch: SettingsScreen.SwitchRow? = null
    private var dwellRow: SettingsScreen.ValueRow? = null
    private var cameraSwitch: SettingsScreen.SwitchRow? = null
    private var swatchA: View? = null
    private var swatchB: View? = null

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val bmp = uri?.let {
            runCatching { contentResolver.openInputStream(it)?.use(BitmapFactory::decodeStream) }.getOrNull()
        }
        if (bmp == null) toast("Couldn't read that image") else applyWallpaperTheme(WallpaperTheme.fromBitmap(bmp))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = IslandPreferences.readSettings(this)
        fit = IslandPreferences.read(this)
        theme = IslandPreferences.readTheme(this)
        setContentView(buildScreen())
        if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        showDemo(demoMusic(true), Presentation.COMPACT)
        applyThemeUpdate()
    }

    override fun onResume() {
        super.onResume()
        syncOverlayRow()
        if (settings.overlayOn && islandAllowed()) startIsland()
    }

    // ---------------------------------------------------------------- live preview

    private fun showDemo(a: LiveActivity, p: Presentation) {
        demo = a
        demoPresentation = p
        preview.show(a, p)
    }

    private fun togglePreview() {
        val a = demo ?: return
        showDemo(a, if (demoPresentation == Presentation.EXPANDED) Presentation.COMPACT else Presentation.EXPANDED)
    }

    private val previewCallbacks = object : IslandView.Callbacks {
        override fun onOpen(activity: LiveActivity) = toast("Opens ${activity.appLabel}")
        override fun onAction(activity: LiveActivity, action: IslandAction) = toast(action.label)
        override fun onMedia(activity: LiveActivity, command: String, positionMs: Long?) {
            val a = demo ?: return
            if (command == IslandBus.MEDIA_TOGGLE) showDemo(demoMusic(!a.isPlaying, a.livePositionMs()), demoPresentation)
            if (command == IslandBus.MEDIA_SEEK && positionMs != null) showDemo(demoMusic(a.isPlaying, positionMs), demoPresentation)
            if (command == IslandBus.MEDIA_NEXT || command == IslandBus.MEDIA_PREVIOUS) showDemo(demoMusic(a.isPlaying, 0L), demoPresentation)
        }
        override fun onExpandRequest() { demo?.let { showDemo(it, Presentation.EXPANDED) } }
        override fun onCollapseRequest() { demo?.let { showDemo(it, Presentation.COMPACT) } }
        override fun onDismiss(activity: LiveActivity) = onCollapseRequest()
    }

    private fun demoMusic(playing: Boolean, position: Long = 107_000L): LiveActivity {
        val art = gradientArt(NothingStyle.red, NothingStyle.surface)
        return LiveActivity(
            key = "demo-music", packageName = "com.spotify.music", mode = IslandMode.MUSIC,
            title = "Midnight City", subtitle = "M83", appLabel = "Spotify",
            appIcon = AppStyle.icon(this, "com.spotify.music"), artwork = art,
            accent = NothingStyle.foreground,
            isPlaying = playing, positionMs = position,
            positionUpdatedAt = SystemClock.elapsedRealtime(), durationMs = 243_000L,
        )
    }

    private fun demoMessage() = LiveActivity(
        key = "demo-msg", packageName = "com.whatsapp", mode = IslandMode.MESSAGE,
        title = "Aisha", subtitle = "Are we still on for dinner at 8? 🍝", appLabel = "WhatsApp",
        appIcon = AppStyle.icon(this, "com.whatsapp"),
        artwork = gradientArt(Color.rgb(255, 196, 120), Color.rgb(220, 90, 120)),
        accent = AppStyle.accent(this, "com.whatsapp"),
        actions = listOf(IslandAction("Mark as read", selfIntent())),
    )

    private fun demoCall() = LiveActivity(
        key = "demo-call", packageName = "com.whatsapp", mode = IslandMode.CALL,
        title = "Rahul", subtitle = "WhatsApp voice call", appLabel = "WhatsApp",
        appIcon = AppStyle.icon(this, "com.whatsapp"),
        artwork = gradientArt(Color.rgb(90, 200, 250), Color.rgb(40, 80, 200)),
        accent = AppStyle.accent(this, "com.whatsapp"),
        actions = listOf(IslandAction("Decline", selfIntent()), IslandAction("Answer", selfIntent())),
    )

    private fun demoTimer() = LiveActivity(
        key = "demo-timer", packageName = "com.google.android.deskclock", mode = IslandMode.TIMER,
        title = "Pasta", subtitle = "Timer", appLabel = "Clock",
        appIcon = AppStyle.icon(this, "com.google.android.deskclock"), artwork = null,
        accent = AppStyle.accent(this, "com.google.android.deskclock"),
        actions = listOf(IslandAction("Pause", selfIntent()), IslandAction("Cancel", selfIntent())),
        chronometerBase = System.currentTimeMillis() + 9 * 60_000L, chronometerCountDown = true,
    )

    private fun selfIntent() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    private fun gradientArt(c1: Int, c2: Int): Bitmap {
        val b = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 256f, 256f, c1, c2, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, 256f, 256f, p)
        p.shader = null
        p.color = 0x40FFFFFF
        canvas.drawCircle(184f, 76f, 58f, p)
        return b
    }

    // ---------------------------------------------------------------- screen

    private fun buildScreen(): View {
        val s = SettingsScreen(this, SettingsTokens.of(this))
        screen = s
        val tokens = s.tokens
        window.setBackgroundDrawable(ColorDrawable(tokens.grouped))
        // Draw edge to edge so the grouped background runs under the system bars: the app has
        // no bar of its own, and the window insets keep every row clear of them.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= 26) window.navigationBarColor = tokens.grouped
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        // The status band is always black (see FrostedBar), so its icons stay light in both themes.
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = !tokens.dark

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, s.dp(28))
        }

        column.addView(s.header("Dynamic Island", "Live activities at the top of your screen"))
        column.addView(s.customCard(previewWell()).view)

        // ---- Island
        column.addView(s.sectionHeader("Island", topGap = 20))
        val islandCard = s.card()
        overlaySwitch = s.switchRow(
            "Island overlay",
            overlaySubtitle(),
            islandAllowed(),
        ) { on -> setOverlay(on) }
        islandCard.add(overlaySwitch!!.view)
        hapticsSwitch = s.switchRow(
            "Haptics",
            "A tap when a card expands or is dismissed",
            settings.haptics,
        ) { on ->
            settings = settings.copy(haptics = on)
            IslandPreferences.saveSettings(this, settings)
        }
        islandCard.add(hapticsSwitch!!.view)
        motionSwitch = s.switchRow(
            "Reduce motion",
            "Crossfade instead of springs",
            settings.reduceMotion,
        ) { on ->
            settings = settings.copy(reduceMotion = on)
            IslandPreferences.saveSettings(this, settings)
            preview.refreshMotion()
        }
        islandCard.add(motionSwitch!!.view)
        column.addView(islandCard.view)

        // ---- Behaviour
        column.addView(s.sectionHeader("Behaviour"))
        val behaviourCard = s.card()
        val kinds = listOf(
            Triple("Music", "Now playing from any music app", settings.music),
            Triple("Calls", "Incoming and ongoing calls", settings.calls),
            Triple("Messages", "Banners that open in place", settings.messages),
            Triple("Timers", "Countdowns and alarms", settings.timers),
        )
        kinds.forEachIndexed { index, (title, detail, checked) ->
            val row = s.switchRow(title, detail, checked) { on -> setKind(index, on) }
            behaviourCard.add(row.view)
        }
        dwellRow = s.cycleRow(
            "Dwell time",
            IslandSettings.dwellLabel(settings.dwellMs),
            "How long an alert stays before it clears",
        ) { cycleDwell() }
        behaviourCard.add(dwellRow!!.view)
        column.addView(behaviourCard.view)

        // ---- Triggers
        column.addView(s.sectionHeader("Triggers"))
        val triggerCard = s.card()
        triggers().forEach { trigger ->
            triggerCard.add(
                s.infoRow(
                    trigger.title,
                    if (trigger.available) "Available" else "Unavailable",
                    if (trigger.available) tokens.accent else tokens.secondary,
                    trigger.detail,
                )
            )
        }
        column.addView(triggerCard.view)

        // ---- Island fit
        column.addView(s.sectionHeader("Island fit"))
        val fitCard = s.card()
        cameraSwitch = s.switchRow(
            "Align with camera",
            "Sit over the cutout instead of the top edge",
            fit.alignCamera,
        ) { on -> fit = fit.copy(alignCamera = on); updateFit() }
        fitCard.add(cameraSwitch!!.view)
        fitCard.add(s.sliderRow("Size", 70, 130, (fit.scale * 100).toInt(), "%", "percent") {
            fit = fit.copy(scale = it / 100f); updateFit()
        })
        fitCard.add(s.sliderRow("Pill width", 70, 150, (fit.pillWidth * 100).toInt(), "%", "percent") {
            fit = fit.copy(pillWidth = it / 100f); updateFit()
        })
        fitCard.add(s.sliderRow("Left / right", -180, 180, fit.offsetX.toInt(), " dp", "pixels") {
            fit = fit.copy(offsetX = it.toFloat()); updateFit()
        })
        fitCard.add(s.sliderRow("Up / down", -24, 160, fit.offsetY.toInt(), " dp", "pixels") {
            fit = fit.copy(offsetY = it.toFloat()); updateFit()
        })
        fitCard.add(s.actionRow("Reset island fit") {
            fit = IslandFit()
            listOf(30, 30, 180, 24).forEachIndexed { i, progress -> screen.sliders.getOrNull(i)?.progress = progress }
            cameraSwitch?.setChecked(true)
            updateFit()
        })
        column.addView(fitCard.view)

        // ---- Appearance
        column.addView(s.sectionHeader("Appearance"))
        val themeCard = s.card()
        themeSwitch = s.switchRow(
            "Match wallpaper",
            "Accents take your wallpaper's colours",
            theme.enabled,
        ) { on ->
            theme = theme.copy(enabled = on)
            applyThemeUpdate()
        }
        themeCard.add(themeSwitch!!.view)
        themeCard.add(swatchRow())
        themeCard.add(s.actionRow("Use my current wallpaper") {
            applyWallpaperTheme(WallpaperTheme.fromSystem(this))
        })
        themeCard.add(s.actionRow("Pick an image instead") { pickImage.launch("image/*") })
        column.addView(themeCard.view)

        // ---- About
        column.addView(s.sectionHeader("About"))
        val aboutCard = s.card()
        val version = runCatching {
            val info = packageManager.getPackageInfo(packageName, 0)
            "${info.versionName} (${info.longVersionCode})"
        }.getOrDefault("—")
        aboutCard.add(s.infoRow("Version", version))
        aboutCard.add(s.valueRow("Source on GitHub") { openUrl(REPO_URL) }.view)
        aboutCard.add(s.valueRow("Research notes", subtitle = "How each state was measured") { openUrl(RESEARCH_URL) }.view)
        column.addView(aboutCard.view)

        column.addView(TextView(this).apply {
            text = "Dynamic Island for Android · not affiliated with Apple"
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(tokens.secondary)
            typeface = s.sans
            gravity = Gravity.CENTER
            setPadding(s.dp(24), s.dp(22), s.dp(24), 0)
        })

        val scroll = ScrollView(this).apply {
            setBackgroundColor(tokens.grouped)
            isFillViewport = true
            // Rows scroll up under the bar instead of being clipped at it.
            clipToPadding = false
            addView(column)
        }
        val bar = FrostedBar(this, tokens).apply {
            title = "Dynamic Island"
            content = column
            offset = { scroll.scrollY }
        }
        val root = FrameLayout(this).apply {
            addView(scroll, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
            addView(bar, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, bar.barHeight
            ))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            bar.setStatusInset(bars.top)
            (bar.layoutParams as FrameLayout.LayoutParams).height = bar.barHeight
            bar.requestLayout()
            scroll.updatePadding(top = bar.barHeight, bottom = bars.bottom)
            bar.post { bar.capture() }
            insets
        }
        // The bar appears as the large title leaves and content passes behind it.
        scroll.setOnScrollChangeListener { _, _, y, _, _ ->
            bar.setProgress(y / s.px(44f))
            bar.capture()
        }
        column.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            bar.post { bar.capture() }
        }
        return root
    }

    private fun previewWell(): View {
        preview = IslandView(this).apply {
            anchorToCutout = false
            callbacks = previewCallbacks
            applyFit(fit.copy(offsetY = 0f))
            applyTheme(theme)
        }
        return IslandPreviewCard(this, preview, screen.dp(42)) { togglePreview() }
    }

    private fun swatchRow(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = screen.dp(44)
            setPadding(screen.dp(16), screen.dp(10), screen.dp(16), screen.dp(10))
        }
        row.addView(screen.text("Island accents", 17f, screen.tokens.label, screen.sans).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        swatchA = swatch().also { row.addView(it) }
        swatchB = swatch().also { row.addView(it) }
        return row
    }

    private fun swatch() = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(screen.dp(22), screen.dp(22)).apply {
            marginStart = screen.dp(8)
        }
        contentDescription = "Theme colour"
    }

    // ---------------------------------------------------------------- settings actions

    private fun setKind(index: Int, on: Boolean) {
        settings = when (index) {
            0 -> settings.copy(music = on)
            1 -> settings.copy(calls = on)
            2 -> settings.copy(messages = on)
            else -> settings.copy(timers = on)
        }
        IslandPreferences.saveSettings(this, settings)
    }

    private fun cycleDwell() {
        val choices = IslandSettings.DWELL_CHOICES
        val next = choices[(choices.indexOf(settings.dwellMs).coerceAtLeast(0) + 1) % choices.size]
        settings = settings.copy(dwellMs = next)
        IslandPreferences.saveSettings(this, settings)
        dwellRow?.setValue(IslandSettings.dwellLabel(next))
    }

    private fun setOverlay(on: Boolean) {
        if (on) {
            if (!islandAllowed()) {
                overlaySwitch?.setChecked(false)
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                )
                return
            }
            settings = settings.copy(overlayOn = true)
            IslandPreferences.saveSettings(this, settings)
            startIsland()
        } else {
            settings = settings.copy(overlayOn = false)
            IslandPreferences.saveSettings(this, settings)
            stopService(Intent(this, IslandOverlayService::class.java))
        }
        syncOverlayRow()
    }

    /** The switch shows what the system will actually let the island do right now. */
    private fun syncOverlayRow() {
        val allowed = islandAllowed()
        val running = allowed && settings.overlayOn
        overlaySwitch?.setChecked(running)
        overlaySwitch?.setSubtitle(overlaySubtitle())
    }

    private fun overlaySubtitle(): String = when {
        IslandAccessibilityService.isEnabled(this) ->
            "Above the status bar, so top-edge taps reach it"
        Settings.canDrawOverlays(this) ->
            "Over other apps. Turn on accessibility for top-edge taps"
        else ->
            "Allow display over other apps to turn this on"
    }

    private fun islandAllowed(): Boolean =
        Settings.canDrawOverlays(this) || IslandAccessibilityService.isEnabled(this)

    private fun updateFit() {
        IslandPreferences.save(this, fit)
        preview.applyFit(fit.copy(offsetY = 0f))
        if (settings.overlayOn && islandAllowed()) {
            ContextCompat.startForegroundService(
                this, Intent(this, IslandOverlayService::class.java).setAction(IslandOverlayService.ACTION_FIT)
            )
        }
    }

    // ---------------------------------------------------------------- wallpaper theme

    private fun applyWallpaperTheme(next: IslandTheme?) {
        if (next == null) {
            toast("Couldn't read colours from that")
            return
        }
        theme = next.copy(enabled = true).safe()
        themeSwitch?.setChecked(true)
        applyThemeUpdate()
        toast("Island now matches your wallpaper")
    }

    private fun applyThemeUpdate() {
        theme = theme.safe()
        IslandPreferences.saveTheme(this, theme)
        preview.applyTheme(theme)
        swatchA?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (theme.enabled) theme.accent else NothingStyle.red)
        }
        swatchB?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (theme.enabled) theme.secondary else NothingStyle.muted)
        }
        if (settings.overlayOn && islandAllowed()) {
            ContextCompat.startForegroundService(
                this, Intent(this, IslandOverlayService::class.java).setAction(IslandOverlayService.ACTION_THEME)
            )
        }
    }

    // ---------------------------------------------------------------- triggers

    private class Trigger(
        val title: String,
        val detail: String,
        val available: Boolean,
    )

    /** Real availability, read from the platform rather than assumed. */
    private fun triggers(): List<Trigger> {
        val hasBluetooth = runCatching {
            getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true ||
                BluetoothAdapter.getDefaultAdapter() != null
        }.getOrDefault(false)
        val canReadBluetooth = Build.VERSION.SDK_INT < 31 || ContextCompat.checkSelfPermission(
            this, Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
        val tethering = runCatching {
            Build.VERSION.SDK_INT >= 30 && Class.forName("android.net.TetheringManager") != null
        }.getOrDefault(false)
        return listOf(
            Trigger("Volume & brightness", "Read from the system volume and brightness", true),
            Trigger("Charging & low battery", "Battery broadcasts at 20% and 10%", true),
            Trigger("Silent switch", "Ringer mode changes", true),
            Trigger("Camera & microphone", "Privacy indicators from the system", true),
            Trigger("Car mode", "Enter and exit car mode broadcasts", true),
            Trigger(
                "Hotspot",
                if (tethering) "Tethering state from the system" else "Needs Android 11 or newer",
                tethering,
            ),
            Trigger(
                "Bluetooth & wearables",
                when {
                    !hasBluetooth -> "This device has no Bluetooth adapter"
                    !canReadBluetooth -> "Needs the Bluetooth permission"
                    else -> "Connected audio and wearable pings"
                },
                hasBluetooth && canReadBluetooth,
            ),
            Trigger("Screen recording", "Android has no public recording signal", false),
            Trigger("Cast", "No public cast-start broadcast", false),
        )
    }

    // ---------------------------------------------------------------- helpers

    private fun openUrl(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { toast("No browser to open that link") }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun startIsland() {
        ContextCompat.startForegroundService(this, Intent(this, IslandOverlayService::class.java))
    }

    companion object {
        private const val REPO_URL = "https://github.com/kavinagarwalagarwal-coder/dynamic-island-polish"
        private const val RESEARCH_URL =
            "https://github.com/kavinagarwalagarwal-coder/dynamic-island-polish/blob/replica/docs/ios-dynamic-island-deep-dive.md"
    }
}
