package com.dynamicdroid.app

import android.content.Intent
import android.os.Build
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

internal val PAGE_ORDER = listOf("Home", "Islands", "Look", "More")

/** Height of the solid header inside the black top band. */
private val StatusBand = 54.dp

/**
 * The whole app in the phone's Material 3 look: a solid black status bar strip, a slim app bar, the
 * current page edge-to-edge under it, and the standard Material bottom bar over the system gesture
 * area. Settings live in grouped sections that fold open, so each page starts short and calm.
 */
@Composable
internal fun MainActivity.MainScreen() {
    DynamicDroidTheme {
        val reduce = Motion.reduced(this)
        val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            // The page owns the window so scrolled content passes under the app bar and the bar.
            AnimatedContent(
                targetState = page,
                transitionSpec = {
                    val forward = PAGE_ORDER.indexOf(targetState) >= PAGE_ORDER.indexOf(initialState)
                    if (reduce) fadeIn(tween(120)) togetherWith fadeOut(tween(80))
                    else (fadeIn(spring(dampingRatio = 0.9f, stiffness = 360f)) +
                        slideInHorizontally(spring(dampingRatio = 0.88f, stiffness = 360f)) { w -> (if (forward) w else -w) / 8 }) togetherWith
                        (fadeOut(spring(dampingRatio = 1f, stiffness = 460f)) +
                            slideOutHorizontally(spring(dampingRatio = 0.9f, stiffness = 400f)) { w -> (if (forward) -w else w) / 8 })
                },
                label = "page",
                modifier = Modifier.fillMaxSize(),
            ) { name ->
                // Room at top for the app bar and at the bottom for the Material bar.
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp,
                        top = statusTop + StatusBand + 6.dp, bottom = 80.dp + navBottom + 12.dp)) {
                    val flow = Flow(visit, entered && !reduce)
                    when (name) {
                        "Home" -> HomePage(flow)
                        "Islands" -> IslandsPage(flow)
                        "Look" -> LookPage(flow)
                        else -> MorePage(flow)
                    }
                }
            }
            // Top block: the status bar area stays solid black in both themes (white icons), then
            // the app bar sits on the page surface. Content scrolls underneath it.
            Column(Modifier.fillMaxWidth().align(Alignment.TopCenter)) {
                Box(Modifier.fillMaxWidth().height(statusTop).background(Color.Black))
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
                    .padding(horizontal = 16.dp)) { Header() }
            }
            NavBar(PAGE_ORDER.map { it to navLabel(it) }, page,
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()) { selectPage(it) }
        }
    }
}

/** Hands out rise-in delays in order, so a page's parts flow in one after another. */
internal class Flow(private val key: Any, private val enabled: Boolean) {
    private var index = 0
    fun next(): Modifier = Modifier.riseIn(index++, key, enabled)
}

@Composable
private fun MainActivity.Header() {
    val ready = remember(tick) { readinessText().second }
    Row(Modifier.fillMaxWidth().height(StatusBand), verticalAlignment = Alignment.CenterVertically) {
        AndroidView(
            factory = { ctx -> LogoMarkView(ctx).also { headerLogo = it } },
            modifier = Modifier.size(28.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(stringResource(R.string.app_name), Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1)
        // A small dot: green when the island is running, red (and tappable) when setup is unfinished.
        val dot by animateColorAsState(if (ready) Fluid.good else Fluid.red, Fluid.liquid(), label = "readyDot")
        val label = stringResource(if (ready) R.string.home_ready else R.string.home_setup)
        Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { selectPage(if (ready) "Home" else "More") }
            .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
            Box(Modifier.size(10.dp).background(dot, CircleShape))
        }
    }
}

/** Hosts one of the activity's real [IslandView]s, moving it here if another page still holds it. */
@Composable
private fun HostedIsland(view: IslandView, modifier: Modifier) {
    AndroidView(
        factory = { ctx -> FrameLayout(ctx) },
        modifier = modifier,
        update = { frame ->
            if (view.parent !== frame) {
                (view.parent as? ViewGroup)?.removeView(view)
                frame.addView(view, FrameLayout.LayoutParams(-1, -1))
            }
        },
    )
}

// -------------------------------------------------------------------- Home

@Composable
private fun MainActivity.HomePage(flow: Flow) {
    tick // re-read when permissions or the service change
    val sdk = Build.VERSION.SDK_INT
    val state = remember(tick) { setupState() }
    val ready = SetupPlan.ready(state, sdk)
    // Not set up yet: one clear next step before anything else.
    AnimatedVisibility(!ready, flow.next(), enter = fadeIn() + expandVertically(Fluid.liquid()), exit = fadeOut() + shrinkVertically(Fluid.liquid())) {
        val next = SetupPlan.next(state, sdk)
        Column(Modifier.fillMaxWidth().padding(top = 6.dp).background(Fluid.surface, Fluid.card).border1()
            .padding(18.dp)) {
            Text(stringResource(R.string.home_setup), style = TextStyle(fontFamily = Fluid.body, fontSize = 18.sp,
                color = Fluid.foreground, fontWeight = FontWeight.Medium))
            Note(stringResource(R.string.guide_progress, SetupPlan.doneCount(state, sdk), SetupPlan.steps(sdk).size), size = 14)
            if (next != null) ActionButton(stringResource(R.string.guide_continue, stepTitle(next))) { openStep(next) }
        }
    }
    Column(flow.next()) {
        Text(stringResource(if (ready) R.string.home_ready else R.string.home_try),
            Modifier.padding(top = 14.dp).semantics { heading() },
            style = TextStyle(fontFamily = Fluid.body, fontSize = 18.sp, color = if (ready) Fluid.good else Fluid.foreground,
                fontWeight = FontWeight.Medium))
        Note(stringResource(R.string.home_ready_note), size = 14)
    }
    Box(
        flow.next().fillMaxWidth().padding(top = 12.dp).height(250.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(
                MaterialTheme.colorScheme.primaryContainer,
                MaterialTheme.colorScheme.surfaceContainerHighest,
            )))
            .padding(start = 4.dp, end = 4.dp, top = 12.dp, bottom = 6.dp),
    ) { HostedIsland(preview, Modifier.fillMaxSize()) }
    // One scrolling row of everything the island can show.
    Column(flow.next()) {
        ScrollChips {
            PillChip(stringResource(R.string.demo_music)) { preview.setStack(0); showDemo(demoMusic(true), Presentation.EXPANDED) }
            PillChip(stringResource(R.string.mode_timer)) { preview.setStack(0); showDemo(demoTimer(), Presentation.EXPANDED) }
            PillChip(stringResource(R.string.demo_call)) { preview.setStack(0); showDemo(demoCall(), Presentation.EXPANDED) }
            PillChip(stringResource(R.string.demo_chat)) {
                preview.setStack(0)
                showDemo(demoMessage(), if (features.messagesMediumFirst) Presentation.COMPACT else Presentation.EXPANDED)
            }
            PillChip(stringResource(R.string.demo_volume)) { preview.setStack(0); showDemo(demoVolume(), Presentation.EXPANDED) }
            PillChip(stringResource(R.string.demo_ringer)) {
                val states = listOf(RingerState.SILENT, RingerState.VIBRATE, RingerState.RING, RingerState.DND_ON)
                preview.setStack(0)
                showDemo(demoRinger(states[demoRingerStep++ % states.size]), Presentation.EXPANDED)
            }
            PillChip(stringResource(R.string.demo_headphones)) { preview.setStack(0); showDemo(demoDevice(false), Presentation.EXPANDED) }
            PillChip(stringResource(R.string.mode_home)) { preview.setStack(0); showDemo(demoHome(), Presentation.EXPANDED) }
            PillChip(stringResource(R.string.demo_two_live)) { preview.setStack(1); showDemo(demoMusic(true), Presentation.COMPACT) }
        }
        ScrollChips {
            PillChip(stringResource(R.string.demo_live)) { preview.setStack(0); showDemo(demoLive(), Presentation.EXPANDED) }
            PillChip(stringResource(R.string.demo_score)) { preview.setStack(0); showDemo(demoScore(), Presentation.COMPACT) }
            PillChip(stringResource(R.string.demo_nav)) { preview.setStack(0); showDemo(demoNavigation(), Presentation.EXPANDED) }
            PillChip(stringResource(R.string.mode_recording)) { preview.setStack(0); showDemo(demoRecording(), Presentation.EXPANDED) }
            PillChip(stringResource(R.string.demo_download)) { preview.setStack(0); showDemo(demoDownload(), Presentation.EXPANDED) }
            PillChip(stringResource(R.string.demo_alarm)) { preview.setStack(0); showDemo(demoAlarm(), Presentation.EXPANDED) }
            PillChip(stringResource(R.string.demo_calling)) { preview.setStack(0); showDemo(demoCalling(), Presentation.EXPANDED) }
            PillChip(stringResource(R.string.demo_bt_lost)) { preview.setStack(0); showDemo(demoDevice(true), Presentation.EXPANDED) }
            PillChip(stringResource(R.string.mode_torch)) { preview.setStack(0); showDemo(demoTorch(), Presentation.EXPANDED) }
            PillChip(stringResource(R.string.mode_sleep)) { preview.setStack(0); showDemo(demoSleep(), Presentation.EXPANDED) }
            PillChip(stringResource(R.string.demo_event)) { preview.setStack(0); showDemo(demoEvent(), Presentation.EXPANDED) }
            PillChip(stringResource(R.string.demo_fly_in)) { preview.setStack(0); preview.show(demoMusic(true), Presentation.COMPACT, absorb = true) }
            PillChip(stringResource(R.string.demo_idle)) { showIdle() }
        }
    }
    Column(flow.next()) {
        OutlinedTextField(
            value = timerLabel, onValueChange = { timerLabel = it },
            placeholder = { Text(stringResource(R.string.timer_name_hint), color = Fluid.muted) },
            singleLine = true, keyboardOptions = KeyboardOptions.Default,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            shape = Fluid.pill,
            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Fluid.foreground, unfocusedTextColor = Fluid.foreground,
                focusedBorderColor = Fluid.foreground, unfocusedBorderColor = Fluid.line, cursorColor = Fluid.aqua,
                focusedContainerColor = Fluid.surface, unfocusedContainerColor = Fluid.surface),
        )
        Note(stringResource(R.string.timer_presets))
        ChipRow {
            listOf(5, 10, 15, 25).forEach { mins ->
                Chip(stringResource(R.string.timer_preset_minutes, mins)) { startTimerPreset(mins) }
            }
        }
        Label(stringResource(R.string.home_real_timer))
        ScrollChips {
            listOf(5, 10, 15, 25).forEach { mins -> PillChip(stringResource(R.string.timer_preset_minutes, mins)) { startTimerPreset(mins) } }
            PillChip(stringResource(R.string.demo_app_to_island)) { appToIsland() }
        }
    }
    ActionButton(stringResource(R.string.play_tour), flow.next().padding(top = 8.dp)) { showOnboarding() }
}

@Composable
private fun Modifier.border1() = this.then(Modifier.border(1.dp, Fluid.line, Fluid.card))


// -------------------------------------------------------------------- Islands

/**
 * The short settings page: a search field, five real switches, a live preview of the island and a
 * test button. Everything else lives under Advanced, so the page stays calm and scannable.
 */
@Composable
private fun MainActivity.IslandsPage(flow: Flow) {
    tick // re-read when permissions or the service change
    val f = features
    val settings = remember(tick) { IslandPreferences.readSettings(this@IslandsPage) }
    val blocked = remember(tick) { IslandCustomization.blockedApps(this@IslandsPage) }
    val cooldown = remember(tick) { IslandCustomization.cooldownEnabled(this@IslandsPage) }
    val quiet = remember(tick) { IslandCustomization.quietEnabled(this@IslandsPage) }
    var query by remember { mutableStateOf("") }
    val q = query.trim()

    // Settings-style search: standard Material search field with a leading magnifier.
    OutlinedTextField(
        value = query, onValueChange = { query = it },
        placeholder = { Text(stringResource(R.string.settings_search)) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        shape = RoundedCornerShape(28.dp),
    )

    // One row model for the quick switches and the deep ones, so search can look at them all.
    data class Toggle(val title: Int, val checked: Boolean, val note: Int? = null, val apply: (Boolean) -> Unit)
    fun toggle(title: Int, key: String, checked: Boolean, note: Int? = null) =
        Toggle(title, checked, note) { setFeature(key, it) }
    val rows = listOf(
        Toggle(R.string.settings_island_on, settings.overlayOn, R.string.settings_island_on_note) { setIslandOn(it) },
        toggle(R.string.feature_cricket_pill, "cricket_pill", f.cricketPill, R.string.feature_cricket_pill_note),
        Toggle(R.string.settings_cooldown, cooldown, R.string.settings_cooldown_note) {
            IslandCustomization.setCooldownEnabled(this@IslandsPage, it); refreshCustomization()
        },
        Toggle(R.string.settings_quiet, quiet) { saveQuiet(it) },
        // Deep options: real, but folded away under Advanced.
        toggle(R.string.feature_show_music, "show_music", f.music),
        toggle(R.string.feature_show_calls, "show_calls", f.calls),
        toggle(R.string.feature_show_timers, "show_timers", f.timers),
        toggle(R.string.feature_downloads, "downloads", f.downloads),
        toggle(R.string.feature_alarms, "alarms", f.alarms),
        toggle(R.string.feature_show_navigation, "show_navigation", f.navigation),
        toggle(R.string.feature_live, "show_live", f.liveUpdates, R.string.feature_live_note),
        toggle(R.string.feature_recording, "show_recording", f.recording, R.string.feature_recording_note),
        toggle(R.string.feature_volume, "volume", f.volume, R.string.feature_volume_note),
        toggle(R.string.feature_ringer, "ringer", f.ringer, R.string.feature_ringer_note),
        toggle(R.string.feature_torch, "show_torch", f.torch, R.string.feature_torch_note),
        toggle(R.string.feature_sleep, "show_sleep", f.sleep, R.string.feature_sleep_note),
        toggle(R.string.feature_home_card, "home_card", f.homeCard, R.string.feature_home_card_note),
        toggle(R.string.feature_hide_media, "hide_for_media", f.hideForMedia, R.string.feature_hide_media_note),
        toggle(R.string.feature_landscape, "landscape_see_through", f.landscapeSeeThrough, R.string.feature_landscape_note),
        toggle(R.string.feature_lock, "lock_screen", f.lockScreen, R.string.feature_lock_note),
        toggle(R.string.feature_burn_in, "burn_in", f.burnInCare, R.string.feature_burn_in_note),
        toggle(R.string.haptic_tap, "haptic_tap", f.hapticTap),
        toggle(R.string.haptic_hold, "haptic_hold", f.hapticHold),
        toggle(R.string.haptic_swipe, "haptic_swipe", f.hapticSwipe),
        toggle(R.string.haptic_dnd, "haptic_dnd_quiet", f.quietHapticsInDnd),
    )
    val quickCount = 4
    val blockLabel = if (blocked.isEmpty()) stringResource(R.string.settings_block_list_none)
    else stringResource(R.string.settings_block_list_count, blocked.size)

    if (q.isNotEmpty()) {
        val found = rows.filter { getString(it.title).contains(q, ignoreCase = true) }
        val actions = listOf(
            getString(R.string.settings_block_list) to blockLabel,
            getString(R.string.fit_test) to getString(R.string.fit_test),
        ).filter { it.first.contains(q, ignoreCase = true) }
        SettingsCard(stringResource(R.string.settings_search), q, flow.next(), startOpen = true) {
            if (found.isEmpty() && actions.isEmpty()) Note(stringResource(R.string.settings_search_empty, q))
            found.forEach { row ->
                SettingSwitch(getString(row.title), row.checked, row.note?.let(::getString)) { on -> row.apply(on) }
            }
            if (actions.any { it.first == getString(R.string.settings_block_list) }) {
                ActionButton(blockLabel) { chooseBlockedApps() }
            }
            if (actions.any { it.first == getString(R.string.fit_test) }) {
                ActionButton(stringResource(R.string.fit_test)) { testFit() }
            }
        }
        return
    }

    SettingsCard(stringResource(R.string.settings_filtering), null, flow.next(), startOpen = true) {
        rows.take(quickCount).forEach { row ->
            SettingSwitch(getString(row.title), row.checked, row.note?.let(::getString)) { on -> row.apply(on) }
        }
        Label(stringResource(R.string.island_style))
        Segmented(listOf(
            IslandStyle.GESTURE_BAR to stringResource(R.string.island_style_gesture_bar),
            IslandStyle.CAMERA_RING to stringResource(R.string.island_style_camera_ring),
            IslandStyle.PILL to stringResource(R.string.island_style_pill),
        ), f.islandStyle) {
            IslandFeatures.setIslandStyle(this@IslandsPage, it); applyFeaturesUpdate()
        }
        Note(stringResource(R.string.island_style_note), size = 13)
        ActionButton(blockLabel) { chooseBlockedApps() }
        if (quiet) {
            ChipRow {
                Chip(stringResource(R.string.rules_quiet_from, minuteLabel(IslandCustomization.quietStart(this@IslandsPage)))) { chooseTime(true) }
                Chip(stringResource(R.string.rules_quiet_until, minuteLabel(IslandCustomization.quietEnd(this@IslandsPage)))) { chooseTime(false) }
            }
            Note(stringResource(R.string.settings_quiet_note,
                minuteLabel(IslandCustomization.quietStart(this@IslandsPage)),
                minuteLabel(IslandCustomization.quietEnd(this@IslandsPage))), size = 13)
        }
    }
    Column(flow.next()) {
        Heading(stringResource(R.string.settings_preview))
        Note(stringResource(R.string.settings_preview_note), size = 13)
        // The live sample is the same IslandView the overlay draws: black capsule, system type,
        // and the phone's Material You colours behind it so the shape reads like it does at home.
        Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(220.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(
                MaterialTheme.colorScheme.primaryContainer,
                MaterialTheme.colorScheme.surfaceContainerHighest,
            )))
            .padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 4.dp)) {
            HostedIsland(preview, Modifier.fillMaxSize())
        }
        ActionButton(stringResource(R.string.fit_test)) { testFit() }
    }
    SettingsCard(stringResource(R.string.settings_advanced), stringResource(R.string.settings_advanced_note), flow.next()) {
        rows.drop(quickCount).forEach { row ->
            SettingSwitch(getString(row.title), row.checked, row.note?.let(::getString)) { on -> row.apply(on) }
        }
    }
    // Errors the island recorded (it carries on after them); one tap copies the report.
    val errors = remember(tick) { CrashLog.read(this@IslandsPage) }
    AnimatedVisibility(errors != null, flow.next(), enter = fadeIn() + expandVertically(Fluid.liquid()), exit = fadeOut() + shrinkVertically(Fluid.liquid())) {
        Column {
            Heading(stringResource(R.string.errors_heading))
            Note(stringResource(R.string.errors_note), size = 14)
            Note(errors.orEmpty().lineSequence().take(4).joinToString("\n"))
            ActionButton(stringResource(R.string.errors_copy)) {
                getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(
                    android.content.ClipData.newPlainText("Dynamic Droid errors", CrashLog.read(this@IslandsPage).orEmpty()))
                toast(getString(R.string.errors_copied))
            }
            ActionButton(stringResource(R.string.errors_clear)) { CrashLog.clear(this@IslandsPage); tick++ }
        }
    }
}

// -------------------------------------------------------------------- Appearance

@Composable
private fun MainActivity.AppearancePage(flow: Flow) {
    Column(flow.next()) {
        Heading(stringResource(R.string.look_heading), top = 0.dp)
        Note(stringResource(R.string.look_hint), size = 14)
    }
    Column(flow.next()) {
        SettingSwitch(stringResource(R.string.look_match), theme.enabled) { theme = theme.copy(enabled = it); applyThemeUpdate() }
        Row(Modifier.padding(top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val a by animateColorAsState(Color(if (theme.enabled) theme.accent else NothingStyle.red), Fluid.liquid(), label = "swatchA")
            val b by animateColorAsState(Color(if (theme.enabled) theme.secondary else NothingStyle.muted), Fluid.liquid(), label = "swatchB")
            Swatch(a, stringResource(R.string.theme_colour))
            Swatch(b, stringResource(R.string.theme_colour))
            Text(stringResource(R.string.look_swatches), style = TextStyle(fontFamily = Fluid.body, fontSize = 13.sp, color = Fluid.muted))
        }
    }
    ActionButton(stringResource(R.string.look_use_wallpaper), flow.next()) { applyWallpaperTheme(WallpaperTheme.fromSystem(this)) }
    ActionButton(stringResource(R.string.look_app_styles), flow.next()) { chooseAppStyle() }
    ActionButton(stringResource(R.string.look_pick), flow.next()) { pickImage.launch("image/*") }

    Column(flow.next()) {
        Heading(stringResource(R.string.glass_heading), top = 28.dp)
        Note(stringResource(R.string.glass_hint), size = 14)
    }
    ActionButton(stringResource(R.string.glass_choose), flow.next(), enabled = !wallpaperBusy) { pickWallpaper.launch("image/*") }
    Column(flow.next()) {
        Heading(stringResource(R.string.live_glass_heading))
        Note(stringResource(R.string.live_glass_note), size = 14)
    }
    val captureActive = LiveScreenFrames.isActive
    ActionButton(
        stringResource(if (captureActive) R.string.live_glass_stop_button else R.string.live_glass_start),
        flow.next(),
        enabled = captureActive || Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
    ) { requestLiveScreenGlass() }
    if (captureActive) Note(stringResource(R.string.live_glass_active), flow.next(), size = 14)
    Column(flow.next()) {
        val hasImage = remember(tick, wallpaperStyle) { WallpaperSkinStore.image(this@AppearancePage) != null }
        SettingSwitch(stringResource(R.string.glass_inside), wallpaperStyle.enabled && hasImage) { on ->
            if (on && !hasImage) pickWallpaper.launch("image/*")
            else { wallpaperStyle = wallpaperStyle.copy(enabled = on); applyWallpaperUpdate() }
        }
        SettingSwitch(stringResource(R.string.glass_refraction), wallpaperStyle.glass, enabled = Build.VERSION.SDK_INT >= 33) { on ->
            wallpaperStyle = wallpaperStyle.copy(glass = on)
            if (on) WallpaperRecovery.clearStatus(this@AppearancePage)
            applyWallpaperUpdate(); tick++
        }
        Note(remember(tick, wallpaperStyle) { WallpaperRecovery.status(this@AppearancePage) }, size = 14)
    }
    wallpaperPreview?.let { view ->
        Box(flow.next().fillMaxWidth().height(180.dp)) { HostedIsland(view, Modifier.fillMaxSize()) }
    }
    Column(flow.next()) {
        val percent = stringResource(R.string.unit_percent)
        SliderSetting({ stringResource(R.string.slider_title, stringResource(R.string.glass_x), it, "%") }, (wallpaperStyle.x * 100).toInt(), 0..100,
            { stringResource(R.string.slider_state, it, percent) },
            onChange = { wallpaperStyle = wallpaperStyle.copy(x = it / 100f); applyWallpaperUpdate() })
        SliderSetting({ stringResource(R.string.slider_title, stringResource(R.string.glass_y), it, "%") }, (wallpaperStyle.y * 100).toInt(), 0..100,
            { stringResource(R.string.slider_state, it, percent) },
            onChange = { wallpaperStyle = wallpaperStyle.copy(y = it / 100f); applyWallpaperUpdate() })
        SliderSetting({ stringResource(R.string.slider_title, stringResource(R.string.glass_strength), it, "%") }, (wallpaperStyle.strength * 100).toInt(), 15..65,
            { stringResource(R.string.slider_state, it, percent) },
            onChange = { wallpaperStyle = wallpaperStyle.copy(strength = it / 100f); applyWallpaperUpdate() })
    }
    ActionButton(stringResource(R.string.glass_remove), flow.next(), enabled = !wallpaperBusy) {
        WallpaperSkinStore.remove(this)
        wallpaperStyle = WallpaperSkinStore.read(this)
        applyWallpaperUpdate(); tick++
    }
}

// -------------------------------------------------------------------- Rules

@Composable
private fun MainActivity.RulesPage(flow: Flow) {
    tick // re-read when permissions or the service change
    Column(flow.next()) {
        Heading(stringResource(R.string.rules_priority), top = 0.dp)
        Note(stringResource(R.string.rules_priority_hint), size = 14)
        SettingSwitch(stringResource(R.string.rules_timer_bubble), IslandCustomization.timerAsBubble(this@RulesPage)) {
            IslandCustomization.setTimerAsBubble(this@RulesPage, it); refreshCustomization()
        }
    }
    IslandMode.values().filter { it != IslandMode.VOLUME && it != IslandMode.DEVICE && it != IslandMode.RINGER }.forEach { mode ->
        Box(flow.next()) {
            val name = modeName(mode)
            SliderSetting({ stringResource(R.string.priority_label, name, it) }, IslandCustomization.priority(this@RulesPage, mode), 0..100,
                { stringResource(R.string.priority_description, name) },
                onDone = { IslandCustomization.setPriority(this@RulesPage, mode, it); refreshCustomization() })
        }
    }
    Column(flow.next()) {
        Heading(stringResource(R.string.rules_filters))
        Note(allowedAppsText(), size = 14)
        ActionButton(stringResource(R.string.rules_choose_allowed)) { chooseApps(allowed = true) }
        Note(hiddenAppsText(), size = 14)
        ActionButton(stringResource(R.string.rules_hide_open)) { chooseApps(allowed = false) }
        ActionButton(stringResource(R.string.rules_quick_actions)) { chooseQuickActions() }
        ActionButton(stringResource(R.string.rules_app_styles)) { chooseAppStyle() }
    }
    Column(flow.next()) {
        Heading(stringResource(R.string.rules_quiet))
        SettingSwitch(stringResource(R.string.rules_quiet_switch), IslandCustomization.quietEnabled(this@RulesPage)) { saveQuiet(it) }
        ChipRow {
            Chip(stringResource(R.string.rules_quiet_from, minuteLabel(IslandCustomization.quietStart(this@RulesPage)))) { chooseTime(true) }
            Chip(stringResource(R.string.rules_quiet_until, minuteLabel(IslandCustomization.quietEnd(this@RulesPage)))) { chooseTime(false) }
        }
        Note(stringResource(R.string.rules_quiet_note))
    }
}

// -------------------------------------------------------------------- Phone fit

@Composable
private fun MainActivity.FitPage(flow: Flow) {
    tick // re-read when permissions or the service change
    Column(flow.next()) {
        Heading(stringResource(R.string.fit_heading), top = 0.dp)
        Note(stringResource(R.string.fit_hint), size = 14)
        Note(placementExplanation())
    }
    Box(flow.next()) {
        Choices(listOf(IslandPlacement.AUTO to stringResource(R.string.fit_auto),
            IslandPlacement.CAMERA to stringResource(R.string.fit_camera),
            IslandPlacement.BELOW_STATUS_BAR to stringResource(R.string.fit_below)), fit.placement) {
            fit = fit.copy(placement = it); updateFit()
        }
    }
    if (fit.placement == IslandPlacement.CAMERA && IslandAccessibilityService.instance == null) {
        ActionButton(stringResource(R.string.setup_a11y_allow), flow.next()) { openAccessibility() }
    }
    ActionButton(stringResource(R.string.fit_test), flow.next()) { testFit() }
    ActionButton(stringResource(R.string.fit_save_profile), flow.next()) { saveProfile() }
    ActionButton(stringResource(R.string.fit_load_profile), flow.next()) { loadProfile() }
    Note(stringResource(R.string.fit_samsung_note), flow.next(), size = 14)
    Column(flow.next()) {
        val percent = stringResource(R.string.unit_percent)
        val dpUnit = stringResource(R.string.unit_dp)
        // Keyed on the whole fit so loading a profile or resetting moves every slider.
        key(fit) {
            SliderSetting({ stringResource(R.string.slider_title, stringResource(R.string.fit_size), it, "%") }, (fit.scale * 100).toInt(), 70..130,
                { stringResource(R.string.slider_state, it, percent) }, onChange = { fit = fit.copy(scale = it / 100f); updateFit() })
            SliderSetting({ stringResource(R.string.slider_title, stringResource(R.string.fit_width), it, "%") }, (fit.pillWidth * 100).toInt(), 70..150,
                { stringResource(R.string.slider_state, it, percent) }, onChange = { fit = fit.copy(pillWidth = it / 100f); updateFit() })
            SliderSetting({ stringResource(R.string.slider_title, stringResource(R.string.fit_left_right), it, "dp") }, fit.offsetX.toInt(), -180..180,
                { stringResource(R.string.slider_state, it, dpUnit) }, onChange = { fit = fit.copy(offsetX = it.toFloat()); updateFit() })
            SliderSetting({ stringResource(R.string.slider_title, stringResource(R.string.fit_up_down), it, "dp") }, fit.offsetY.toInt(), -24..160,
                { stringResource(R.string.slider_state, it, dpUnit) }, onChange = { fit = fit.copy(offsetY = it.toFloat()); updateFit() })
        }
        SettingSwitch(stringResource(R.string.fit_align_camera), fit.alignCamera) { fit = fit.copy(alignCamera = it); updateFit() }
    }
    ActionButton(stringResource(R.string.fit_reset), flow.next()) { fit = IslandFit(); updateFit() }
}

// -------------------------------------------------------------------- Features

@Composable
private fun MainActivity.FeaturesPage(flow: Flow) {
    val f = features
    @Composable fun toggle(title: Int, key: String, checked: Boolean, note: Int? = null, extra: (Boolean) -> Unit = {}) =
        SettingSwitch(stringResource(title), checked, note?.let { stringResource(it) }) { extra(it); setFeature(key, it) }
    @Composable fun count(vararg on: Boolean) = stringResource(R.string.card_count, on.count { it }, on.size)

    Note(stringResource(R.string.islands_intro), flow.next().padding(top = 4.dp), size = 14)
    SettingsCard(stringResource(R.string.mode_music), stringResource(R.string.group_music_note), flow.next(),
        checked = f.music, onChecked = { setFeature("show_music", it) }) {
        toggle(R.string.feature_swipe_tracks, "swipe_tracks", f.swipeTracks, R.string.feature_swipe_tracks_note)
        toggle(R.string.feature_app_morph, "app_morph", f.appMorph, R.string.feature_app_morph_note)
        toggle(R.string.feature_art_backdrop, "artwork_backdrop", f.artworkBackdrop, R.string.feature_art_backdrop_note)
        SettingSwitch(stringResource(R.string.dot_island), f.dotMusic, stringResource(R.string.dot_island_note)) { setFeature("dot_music", it) }
    }
    SettingsCard(stringResource(R.string.group_calls), stringResource(R.string.feature_calls_fullscreen), flow.next(),
        checked = f.calls, onChecked = { setFeature("show_calls", it) }) {
        toggle(R.string.feature_calls_fullscreen, "calls_over_fullscreen", f.callsOverFullscreen, R.string.feature_calls_fullscreen_note)
    }
    SettingsCard(stringResource(R.string.group_messages), stringResource(R.string.feature_show_messages_note), flow.next(),
        checked = f.messages, onChecked = { setFeature("show_messages", it) }) {
        toggle(R.string.feature_reply, "inline_reply", f.inlineReply)
        toggle(R.string.feature_medium, "messages_medium", f.messagesMediumFirst, R.string.feature_medium_note)
        toggle(R.string.feature_hide_popups, "hide_phone_popups", f.hidePhonePopups, R.string.feature_hide_popups_note)
        val status = remember(tick, f) { popupStatus() }
        AnimatedVisibility(status != null, enter = fadeIn() + expandVertically(Fluid.liquid()), exit = fadeOut() + shrinkVertically(Fluid.liquid())) {
            Column {
                status?.let { s ->
                    Note(s.text, color = if (s.working) Fluid.good else Fluid.muted)
                    if (s.showA11y) ActionButton(stringResource(R.string.setup_a11y_allow)) { openAccessibility() }
                    if (s.showGrant) ActionButton(stringResource(R.string.popups_grant_button)) { explainPopupGrant() }
                }
            }
        }
    }
    SettingsCard(stringResource(R.string.group_timers), count(f.timers, f.alarms), flow.next(),
        checked = f.timers, onChecked = { setFeature("show_timers", it) }) {
        toggle(R.string.feature_alarms, "alarms", f.alarms)
        SettingSwitch(stringResource(R.string.rules_timer_bubble), IslandCustomization.timerAsBubble(this@FeaturesPage)) {
            IslandCustomization.setTimerAsBubble(this@FeaturesPage, it); refreshCustomization()
        }
    }
    SettingsCard(stringResource(R.string.group_live), stringResource(R.string.feature_live_note), flow.next(),
        checked = f.liveUpdates, onChecked = { setFeature("show_live", it) }) {
        toggle(R.string.feature_show_navigation, "show_navigation", f.navigation)
        toggle(R.string.feature_recording, "show_recording", f.recording, R.string.feature_recording_note)
        toggle(R.string.camera_activity, "camera_activity", f.cameraActivity, R.string.camera_activity_note)
        toggle(R.string.feature_auto_cricket, "auto_cricket", f.autoCricket, R.string.feature_auto_cricket_note)
        Note(stringResource(R.string.live_last_seen) + " " + remember { LiveDiagnostics.read(this@FeaturesPage) }, size = 13)
    }
    val cricketContext = LocalContext.current
    var cricketRefresh by remember { mutableStateOf(0) }
    var cricketLoading by remember { mutableStateOf(false) }
    var cricketFailed by remember { mutableStateOf(false) }
    var cricketError by remember { mutableStateOf("") }
    var cricketMatches by remember { mutableStateOf(emptyList<CricketScore>()) }
    var preferredTeams by remember { mutableStateOf(CricketTeamPreferences.favorites(cricketContext)) }
    LaunchedEffect(cricketRefresh, f.cricketScores) {
        if (f.cricketScores) {
            cricketLoading = true
            cricketFailed = false
            runCatching { withContext(Dispatchers.IO) { CricketScoreClient.fetch() } }
                .onSuccess { cricketMatches = it }
                .onFailure { cricketFailed = true; cricketError = it.message.orEmpty() }
            cricketLoading = false
        }
    }
    SettingsCard(stringResource(R.string.cricket_scores), stringResource(R.string.cricket_scores_note), flow.next(),
        checked = f.cricketScores, onChecked = { setFeature("cricket_scores", it) }) {
        toggle(R.string.feature_cricket_pill, "cricket_pill", f.cricketPill, R.string.feature_cricket_pill_note)
        if (f.cricketScores) {
            ActionButton(stringResource(R.string.cricket_refresh), enabled = !cricketLoading) { cricketRefresh++ }
            if (cricketLoading) Note(stringResource(R.string.cricket_loading), size = 13)
            if (cricketFailed) Note(cricketError.ifBlank { stringResource(R.string.cricket_load_failed) }, size = 13)
            CricketTeamPreferences.prioritized(cricketMatches, preferredTeams).take(4).forEach { match ->
                Note("${match.title}\n${match.scoreLine}", size = 13)
            }
            val teams = cricketMatches.flatMap { it.teams }.distinct().sorted()
            if (teams.isEmpty() && !cricketLoading && !cricketFailed) Note(stringResource(R.string.cricket_no_matches), size = 13)
            teams.forEach { team ->
                val selected = normalizeCricketTeam(team) in preferredTeams
                SettingSwitch(stringResource(R.string.cricket_follow_team, team), selected) {
                    preferredTeams = CricketTeamPreferences.setFavorite(cricketContext, team, it)
                    refreshCustomization()
                }
            }
        }
    }
    SettingsCard(stringResource(R.string.group_sound), count(f.volume, f.ringer, f.ringerControls), flow.next(),
        checked = f.volume, onChecked = { setFeature("volume", it) }) {
        Note(stringResource(R.string.feature_volume_note), size = 13)
        toggle(R.string.feature_brightness, "brightness", f.brightness)
        toggle(R.string.feature_ringer, "ringer", f.ringer, R.string.feature_ringer_note)
        toggle(R.string.feature_ringer_controls, "ringer_controls", f.ringerControls, R.string.feature_ringer_controls_note)
    }
    SettingsCard(stringResource(R.string.group_devices), count(f.headphones, f.bluetoothLost, f.charging, f.downloads), flow.next()) {
        toggle(R.string.feature_headphones, "headphones", f.headphones, R.string.feature_headphones_note) { if (it) requestBluetoothIfNeeded() }
        toggle(R.string.feature_bluetooth_lost, "bluetooth_lost", f.bluetoothLost) { if (it) requestBluetoothIfNeeded() }
        toggle(R.string.feature_show_charging, "show_charging", f.charging)
        toggle(R.string.feature_downloads, "downloads", f.downloads)
    }
    SettingsCard(stringResource(R.string.group_extras), count(f.torch, f.sleep, f.homeCard), flow.next()) {
        toggle(R.string.feature_torch, "show_torch", f.torch, R.string.feature_torch_note)
        toggle(R.string.feature_sleep, "show_sleep", f.sleep, R.string.feature_sleep_note)
        toggle(R.string.feature_home_card, "home_card", f.homeCard, R.string.feature_home_card_note)
    }
    SettingsCard(stringResource(R.string.features_events), stringResource(R.string.features_events_note), flow.next()) {
        toggle(R.string.event_switch_unplugged, "event_unplugged", f.eventUnplugged)
        toggle(R.string.event_switch_low_battery, "event_low_battery", f.eventLowBattery)
        toggle(R.string.event_switch_wifi, "event_wifi", f.eventWifi)
        toggle(R.string.event_switch_airplane, "event_airplane", f.eventAirplane)
        toggle(R.string.event_switch_usb, "event_usb", f.eventUsb)
        toggle(R.string.event_switch_unlock, "event_unlock", f.eventUnlock)
        toggle(R.string.event_switch_brightness, "event_brightness", f.eventBrightness)
        toggle(R.string.event_switch_alarm_set, "event_alarm_set", f.eventAlarmSet)
        toggle(R.string.event_switch_payments, "event_payments", f.payments, R.string.event_switch_payments_note)
    }
    SettingsCard(stringResource(R.string.group_rules), stringResource(R.string.rules_priority_hint), flow.next()) {
        IslandMode.values().filter { it != IslandMode.VOLUME && it != IslandMode.DEVICE && it != IslandMode.RINGER }.forEach { mode ->
            val name = modeName(mode)
            SliderSetting({ stringResource(R.string.priority_label, name, it) }, IslandCustomization.priority(this@FeaturesPage, mode), 0..100,
                { stringResource(R.string.priority_description, name) },
                onDone = { IslandCustomization.setPriority(this@FeaturesPage, mode, it); refreshCustomization() })
        }
        Note(allowedAppsText(), Modifier.padding(top = 10.dp), size = 14)
        ActionButton(stringResource(R.string.rules_choose_allowed)) { chooseApps(allowed = true) }
        Note(hiddenAppsText(), size = 14)
        ActionButton(stringResource(R.string.rules_hide_open)) { chooseApps(allowed = false) }
        ActionButton(stringResource(R.string.rules_quick_actions)) { chooseQuickActions() }
    }
    SettingsCard(stringResource(R.string.group_quiet), stringResource(R.string.rules_quiet_note), flow.next(),
        checked = IslandCustomization.quietEnabled(this@FeaturesPage), onChecked = { saveQuiet(it); tick++ }) {
        ChipRow {
            Chip(stringResource(R.string.rules_quiet_from, minuteLabel(IslandCustomization.quietStart(this@FeaturesPage)))) { chooseTime(true) }
            Chip(stringResource(R.string.rules_quiet_until, minuteLabel(IslandCustomization.quietEnd(this@FeaturesPage)))) { chooseTime(false) }
        }
    }
}

// -------------------------------------------------------------------- Look

@Composable
private fun MainActivity.LookPage(flow: Flow) {
    tick
    val f = features
    @Composable fun toggle(title: Int, key: String, checked: Boolean, note: Int? = null) =
        SettingSwitch(stringResource(title), checked, note?.let { stringResource(it) }) { setFeature(key, it) }
    fun replay() = showDemo(demoMusic(true), if (preview.presentation == Presentation.EXPANDED) Presentation.COMPACT else Presentation.EXPANDED)

    SettingsCard(stringResource(R.string.look_style), stringResource(R.string.look_note), flow.next(), startOpen = true) {
        Label(stringResource(R.string.look_title))
        Segmented(listOf(IslandLook.APPLE to stringResource(R.string.look_apple), IslandLook.NOTHING to stringResource(R.string.look_nothing)), f.look) {
            IslandFeatures.setLook(this@LookPage, it); applyFeaturesUpdate(); replay()
        }
        Label(stringResource(R.string.feature_motion))
        Segmented(listOf(MotionStyle.APPLE to stringResource(R.string.motion_apple), MotionStyle.LIQUID to stringResource(R.string.motion_liquid),
            MotionStyle.BOUNCY to stringResource(R.string.motion_bouncy), MotionStyle.SMOOTH to stringResource(R.string.motion_smooth)), f.motion) {
            IslandFeatures.setMotion(this@LookPage, it); applyFeaturesUpdate(); replay()
        }
        Spacer(Modifier.height(10.dp))
        toggle(R.string.feature_pixel_scenes, "pixel_scenes", f.pixelScenes, R.string.feature_pixel_scenes_note)
    }
    SettingsCard(stringResource(R.string.look_colours), stringResource(R.string.look_hint), flow.next()) {
        SettingSwitch(stringResource(R.string.look_match), theme.enabled) { theme = theme.copy(enabled = it); applyThemeUpdate() }
        Row(Modifier.padding(top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            val a by animateColorAsState(Color(if (theme.enabled) theme.accent else NothingStyle.red), Fluid.liquid(), label = "swatchA")
            val b by animateColorAsState(Color(if (theme.enabled) theme.secondary else NothingStyle.muted), Fluid.liquid(), label = "swatchB")
            Swatch(a, stringResource(R.string.theme_colour))
            Swatch(b, stringResource(R.string.theme_colour))
            Text(stringResource(R.string.look_swatches), style = TextStyle(fontFamily = Fluid.body, fontSize = 13.sp, color = Fluid.muted))
        }
        ActionButton(stringResource(R.string.look_use_wallpaper)) { applyWallpaperTheme(WallpaperTheme.fromSystem(this@LookPage)) }
        ActionButton(stringResource(R.string.look_pick)) { pickImage.launch("image/*") }
        ActionButton(stringResource(R.string.look_app_styles)) { chooseAppStyle() }
        toggle(R.string.feature_bubbles, "coloured_bubbles", f.colouredBubbles, R.string.feature_bubbles_note)
    }
    SettingsCard(stringResource(R.string.look_size), stringResource(R.string.fit_hint), flow.next()) {
        Note(placementExplanation())
        Segmented(listOf(IslandPlacement.AUTO to stringResource(R.string.fit_auto),
            IslandPlacement.CAMERA to stringResource(R.string.fit_camera),
            IslandPlacement.BELOW_STATUS_BAR to stringResource(R.string.fit_below)), fit.placement) {
            fit = fit.copy(placement = it); updateFit()
        }
        if (fit.placement == IslandPlacement.CAMERA && IslandAccessibilityService.instance == null) {
            ActionButton(stringResource(R.string.setup_a11y_allow)) { openAccessibility() }
        }
        val percent = stringResource(R.string.unit_percent)
        val dpUnit = stringResource(R.string.unit_dp)
        // No key here: rebuilding a slider at every step cancelled the drag.
        SliderSetting({ stringResource(R.string.slider_title, stringResource(R.string.fit_size), it, "%") }, (fit.scale * 100).toInt(), 70..130,
            { stringResource(R.string.slider_state, it, percent) }, onChange = { fit = fit.copy(scale = it / 100f); updateFit() })
        SliderSetting({ stringResource(R.string.slider_title, stringResource(R.string.fit_width), it, "%") }, (fit.pillWidth * 100).toInt(), 70..150,
            { stringResource(R.string.slider_state, it, percent) }, onChange = { fit = fit.copy(pillWidth = it / 100f); updateFit() })
        SliderSetting({ stringResource(R.string.slider_title, stringResource(R.string.feature_height), it, "dp") }, f.compactHeightDp.toInt(),
            IslandFeatureSet.MIN_COMPACT_DP.toInt()..IslandFeatureSet.MAX_COMPACT_DP.toInt(),
            { stringResource(R.string.slider_state, it, dpUnit) },
            onChange = { IslandFeatures.setCompactHeight(this@LookPage, it.toFloat()); applyFeaturesUpdate() })
        SliderSetting({ stringResource(R.string.slider_title, stringResource(R.string.fit_left_right), it, "dp") }, fit.offsetX.toInt(), -180..180,
            { stringResource(R.string.slider_state, it, dpUnit) }, onChange = { fit = fit.copy(offsetX = it.toFloat()); updateFit() })
        SliderSetting({ stringResource(R.string.slider_title, stringResource(R.string.fit_up_down), it, "dp") }, fit.offsetY.toInt(), -24..160,
            { stringResource(R.string.slider_state, it, dpUnit) }, onChange = { fit = fit.copy(offsetY = it.toFloat()); updateFit() })
        SettingSwitch(stringResource(R.string.fit_align_camera), fit.alignCamera) { fit = fit.copy(alignCamera = it); updateFit() }
        toggle(R.string.feature_short, "short_compact", f.shortCompact, R.string.feature_short_note)
        toggle(R.string.feature_full_width, "full_width_open", f.fullWidthOpen, R.string.feature_full_width_note)
        toggle(R.string.feature_corners, "phone_corners", f.phoneCorners)
        ActionButton(stringResource(R.string.fit_test)) { testFit() }
        ChipRow {
            Chip(stringResource(R.string.fit_save_profile)) { saveProfile() }
            Chip(stringResource(R.string.fit_load_profile)) { loadProfile() }
        }
        ActionButton(stringResource(R.string.fit_reset)) { fit = IslandFit(); updateFit() }
        Note(stringResource(R.string.fit_samsung_note), size = 13)
    }
    SettingsCard(stringResource(R.string.look_effects), stringResource(R.string.feature_glow_note), flow.next()) {
        toggle(R.string.feature_glow, "edge_glow", f.edgeGlow)
        toggle(R.string.feature_glow_open, "glow_open_only", f.glowOpenOnly)
        Label(stringResource(R.string.feature_outline))
        Segmented(listOf(OutlineMode.OFF to stringResource(R.string.outline_off), OutlineMode.EVENTS to stringResource(R.string.outline_events),
            OutlineMode.ALWAYS to stringResource(R.string.outline_always)), f.outline) {
            IslandFeatures.setOutline(this@LookPage, it); applyFeaturesUpdate()
        }
        Spacer(Modifier.height(8.dp))
        toggle(R.string.feature_camera_fade, "camera_fade", f.cameraFade, R.string.feature_camera_fade_note)
        toggle(R.string.feature_idle_pill, "idle_pill", f.idlePill, R.string.feature_idle_pill_note)
    }
    SettingsCard(stringResource(R.string.look_glass), stringResource(R.string.glass_hint), flow.next()) {
        ActionButton(stringResource(R.string.glass_choose), enabled = !wallpaperBusy) { pickWallpaper.launch("image/*") }
        val hasImage = remember(tick, wallpaperStyle) { WallpaperSkinStore.image(this@LookPage) != null }
        SettingSwitch(stringResource(R.string.glass_inside), wallpaperStyle.enabled && hasImage) { on ->
            if (on && !hasImage) pickWallpaper.launch("image/*")
            else { wallpaperStyle = wallpaperStyle.copy(enabled = on); applyWallpaperUpdate() }
        }
        SettingSwitch(stringResource(R.string.glass_refraction), wallpaperStyle.glass, enabled = Build.VERSION.SDK_INT >= 33) { on ->
            wallpaperStyle = wallpaperStyle.copy(glass = on)
            if (on) WallpaperRecovery.clearStatus(this@LookPage)
            applyWallpaperUpdate(); tick++
        }
        Note(remember(tick, wallpaperStyle) { WallpaperRecovery.status(this@LookPage) }, size = 13)
        wallpaperPreview?.let { view -> Box(Modifier.fillMaxWidth().height(180.dp)) { HostedIsland(view, Modifier.fillMaxSize()) } }
        val percent = stringResource(R.string.unit_percent)
        SliderSetting({ stringResource(R.string.slider_title, stringResource(R.string.glass_x), it, "%") }, (wallpaperStyle.x * 100).toInt(), 0..100,
            { stringResource(R.string.slider_state, it, percent) },
            onChange = { wallpaperStyle = wallpaperStyle.copy(x = it / 100f); applyWallpaperUpdate() })
        SliderSetting({ stringResource(R.string.slider_title, stringResource(R.string.glass_y), it, "%") }, (wallpaperStyle.y * 100).toInt(), 0..100,
            { stringResource(R.string.slider_state, it, percent) },
            onChange = { wallpaperStyle = wallpaperStyle.copy(y = it / 100f); applyWallpaperUpdate() })
        SliderSetting({ stringResource(R.string.slider_title, stringResource(R.string.glass_strength), it, "%") }, (wallpaperStyle.strength * 100).toInt(), 15..65,
            { stringResource(R.string.slider_state, it, percent) },
            onChange = { wallpaperStyle = wallpaperStyle.copy(strength = it / 100f); applyWallpaperUpdate() })
        ActionButton(stringResource(R.string.glass_remove), enabled = !wallpaperBusy) {
            WallpaperSkinStore.remove(this@LookPage)
            wallpaperStyle = WallpaperSkinStore.read(this@LookPage)
            applyWallpaperUpdate(); tick++
        }
    }
    SettingsCard(stringResource(R.string.dot_section), stringResource(R.string.dot_note), flow.next()) { DotMusicSection() }
}

// -------------------------------------------------------------------- More

@Composable
private fun MainActivity.MorePage(flow: Flow) {
    tick // re-read when permissions or the service change
    val f = features
    @Composable fun toggle(title: Int, key: String, checked: Boolean, note: Int? = null) =
        SettingSwitch(stringResource(title), checked, note?.let { stringResource(it) }) { setFeature(key, it) }
    val state = remember(tick) { setupState() }
    val sdk = Build.VERSION.SDK_INT
    SettingsCard(stringResource(R.string.more_setup),
        stringResource(R.string.guide_progress, SetupPlan.doneCount(state, sdk), SetupPlan.steps(sdk).size), flow.next(),
        startOpen = !SetupPlan.ready(state, sdk)) { SetupGuideCard() }
    SettingsCard(stringResource(R.string.more_behaviour), stringResource(R.string.feature_hide_media_note), flow.next()) {
        toggle(R.string.feature_cricket_pill, "cricket_pill", f.cricketPill, R.string.feature_cricket_pill_note)
        toggle(R.string.feature_hide_media, "hide_for_media", f.hideForMedia)
        toggle(R.string.feature_landscape, "landscape_see_through", f.landscapeSeeThrough, R.string.feature_landscape_note)
        toggle(R.string.feature_lock, "lock_screen", f.lockScreen, R.string.feature_lock_note)
        toggle(R.string.feature_burn_in, "burn_in", f.burnInCare, R.string.feature_burn_in_note)
        Note(stringResource(R.string.feature_tuck_note), size = 13)
    }
    SettingsCard(stringResource(R.string.more_touch), null, flow.next()) {
        toggle(R.string.haptic_tap, "haptic_tap", f.hapticTap)
        toggle(R.string.haptic_hold, "haptic_hold", f.hapticHold)
        toggle(R.string.haptic_swipe, "haptic_swipe", f.hapticSwipe)
        toggle(R.string.haptic_up, "haptic_up", f.hapticUp)
        toggle(R.string.haptic_dnd, "haptic_dnd_quiet", f.quietHapticsInDnd)
    }
    SettingsCard(stringResource(R.string.more_permissions), stringResource(R.string.setup_fallback), flow.next()) {
        ActionButton(setupLabel("overlay")) { requestOverlay() }
        ActionButton(setupLabel("notifications")) { startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) }
        ActionButton(setupLabel("a11y")) { openAccessibility() }
        ActionButton(setupLabel("usage")) { startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        if ((!state.listener || !state.island) && remember(tick) { restrictedSettingsBlocked() } != false) {
            Label(stringResource(R.string.guide_restricted_title))
            Note(stringResource(R.string.guide_restricted_note), size = 13)
            ActionButton(stringResource(R.string.guide_restricted_open)) { openAppInfo() }
        }
        Label(stringResource(R.string.guide_adb_title))
        Note(stringResource(R.string.guide_adb_note), size = 13)
        ActionButton(stringResource(R.string.guide_adb_copy)) {
            getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(
                android.content.ClipData.newPlainText("Dynamic Droid setup", SetupPlan.adbCommand(packageName)))
            toast(getString(R.string.guide_adb_copied))
        }
    }
    SettingsCard(stringResource(R.string.more_help), null, flow.next()) {
        ActionButton(stringResource(R.string.play_tour)) { showOnboarding() }
        val version = remember { runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?" }
        Note(stringResource(R.string.guide_update_note, version), size = 13)
        ActionButton(stringResource(R.string.guide_update_get)) { openLatestRelease() }
        Label(stringResource(R.string.setup_clock_heading))
        Note(remember(tick) { TimerDiagnostics.read(this@MorePage) })
        // Errors the island recorded (it carries on after them); one tap copies the report.
        val errors = remember(tick) { CrashLog.read(this@MorePage) }
        AnimatedVisibility(errors != null, enter = fadeIn() + expandVertically(Fluid.liquid()), exit = fadeOut() + shrinkVertically(Fluid.liquid())) {
            Column {
                Label(stringResource(R.string.errors_heading))
                Note(stringResource(R.string.errors_note), size = 13)
                Note(errors.orEmpty().lineSequence().take(4).joinToString("\n"))
                ActionButton(stringResource(R.string.errors_copy)) {
                    getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(
                        android.content.ClipData.newPlainText("Dynamic Droid errors", CrashLog.read(this@MorePage).orEmpty()))
                    toast(getString(R.string.errors_copied))
                }
                ActionButton(stringResource(R.string.errors_clear)) { CrashLog.clear(this@MorePage); tick++ }
            }
        }
    }
}

// -------------------------------------------------------------------- Setup guide

/**
 * The guided setup: what's done, what's next, one tap to the exact page for each step. Coming
 * back from Settings re-reads everything (onResume bumps tick), so finished steps tick off and
 * Continue moves on by itself.
 */
@Composable
private fun MainActivity.SetupGuideCard() {
    val sdk = android.os.Build.VERSION.SDK_INT
    val state = remember(tick) { setupState() }
    val steps = remember { SetupPlan.steps(sdk) }
    val next = SetupPlan.next(state, sdk)
    // Say what just got done when the user comes back from Settings.
    var seen by remember { mutableStateOf<Set<SetupStep>?>(null) }
    LaunchedEffect(state) {
        val done = steps.filter(state::done).toSet()
        seen?.let { before -> (done - before).firstOrNull()?.let { toast(getString(R.string.guide_step_done, stepTitle(it))) } }
        seen = done
    }
    Column {
        steps.forEach { step -> SetupStepRow(step, state.done(step), step == next) { openStep(step) } }
        if (next != null) ActionButton(stringResource(R.string.guide_continue, stepTitle(next))) { openStep(next) }
        else Note(stringResource(R.string.guide_all_set), size = 15, color = Fluid.good)
    }
}

@Composable
private fun MainActivity.SetupStepRow(step: SetupStep, done: Boolean, isNext: Boolean, onClick: () -> Unit) {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).pressSpring(source, 0.985f)
            .defaultMinSize(minHeight = 56.dp)
            .background(if (isNext) Fluid.surface else Color.Transparent, Fluid.pill)
            .clickable(source, androidx.compose.material3.ripple(color = Fluid.foreground), !done, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val mark by animateColorAsState(if (done) Fluid.good else Fluid.line, Fluid.liquid(), label = "step")
        Box(Modifier.size(26.dp).background(mark, CircleShape), contentAlignment = Alignment.Center) {
            Text(if (done) "✓" else "${step.ordinal + 1}", style = TextStyle(fontFamily = Fluid.body, fontSize = 13.sp,
                color = if (done) Color.Black else Fluid.foreground, fontWeight = FontWeight.Bold))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(stepTitle(step) + if (step.required) "" else "  · " + stringResource(R.string.guide_optional),
                style = TextStyle(fontFamily = Fluid.body, fontSize = 16.sp, color = if (done) Fluid.muted else Fluid.foreground))
            if (!done) Text(stepNote(step), Modifier.padding(top = 2.dp),
                style = TextStyle(fontFamily = Fluid.body, fontSize = 13.sp, color = Fluid.muted, lineHeight = 17.sp))
        }
    }
}

internal fun MainActivity.stepTitle(step: SetupStep) = getString(when (step) {
    SetupStep.LISTENER -> R.string.guide_listener_title
    SetupStep.ISLAND -> R.string.guide_island_title
    SetupStep.POST_NOTIFICATIONS -> R.string.guide_post_title
    SetupStep.BATTERY -> R.string.guide_battery_title
    SetupStep.USAGE -> R.string.guide_usage_title
})

internal fun MainActivity.stepNote(step: SetupStep) = getString(when (step) {
    SetupStep.LISTENER -> R.string.guide_listener_note
    // On, but Android stopped it (after a force stop): only off and on again brings it back.
    SetupStep.ISLAND -> if (IslandAccessibilityService.isEnabled(this)) R.string.setup_a11y_stuck else R.string.guide_island_note
    SetupStep.POST_NOTIFICATIONS -> R.string.guide_post_note
    SetupStep.BATTERY -> R.string.guide_battery_note
    SetupStep.USAGE -> R.string.guide_usage_note
})

/** Dot music: the island dots, the full-screen player, the four widgets and the live wallpaper. */
@Composable
private fun MainActivity.DotMusicSection() {
    tick // re-read when permissions or the service change
    val ctx = this
    Column {
        ActionButton(stringResource(R.string.dot_open)) { startActivity(Intent(ctx, DotPlayerActivity::class.java)) }
    }
    Column {
        Label(stringResource(R.string.dot_widgets))
        ActionButton(stringResource(R.string.dot_add_stage)) { pinDotWidget(StageDotWidget::class.java) }
        ActionButton(stringResource(R.string.dot_add_medium)) { pinDotWidget(MediumDotWidget::class.java) }
        ActionButton(stringResource(R.string.dot_add_small)) { pinDotWidget(SmallDotWidget::class.java) }
        ActionButton(stringResource(R.string.dot_add_wide)) { pinDotWidget(WideDotWidget::class.java) }
    }
    Column {
        Label(stringResource(R.string.dot_wallpaper))
        Note(stringResource(R.string.dot_wallpaper_note))
        ActionButton(stringResource(if (hasDotPhoto) R.string.dot_photo_change else R.string.dot_photo_pick)) { pickDotPhoto.launch("image/*") }
        AnimatedVisibility(hasDotPhoto, enter = fadeIn() + expandVertically(Fluid.liquid()), exit = fadeOut() + shrinkVertically(Fluid.liquid())) {
            ActionButton(stringResource(R.string.dot_photo_remove)) { WallpaperPhoto.clear(ctx); refreshDotPhoto() }
        }
        SettingSwitch(stringResource(R.string.dot_wallpaper_dots), DotPrefs.wallpaperDots(ctx), stringResource(R.string.dot_wallpaper_dots_note)) {
            DotPrefs.setWallpaperDots(ctx, it); tick++
        }
        SettingSwitch(stringResource(R.string.dot_wallpaper_playing), DotPrefs.wallpaperOnlyPlaying(ctx), stringResource(R.string.dot_wallpaper_playing_note)) {
            DotPrefs.setWallpaperOnlyPlaying(ctx, it); tick++
        }
        ActionButton(stringResource(R.string.dot_set_wallpaper)) { setDotWallpaper() }
    }
    Column {
        Label(stringResource(R.string.dot_style))
        SettingSwitch(stringResource(R.string.dot_mono), DotPrefs.mono(ctx), stringResource(R.string.dot_mono_note)) {
            DotPrefs.setMono(ctx, it); MusicWidgets.refresh(ctx); applyFeaturesUpdate()
        }
        SettingSwitch(stringResource(R.string.dot_animations), DotPrefs.animations(ctx), stringResource(R.string.dot_animations_note)) {
            DotPrefs.setAnimations(ctx, it); MusicWidgets.refresh(ctx); tick++
        }
        SettingSwitch(stringResource(R.string.dot_beat), DotPrefs.beat(ctx), stringResource(R.string.dot_beat_note)) { setDotBeat(it) }
    }
}
