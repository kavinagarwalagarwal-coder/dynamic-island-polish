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
                    else (fadeIn(spring(dampingRatio = MotionSpecs.expand.dampingRatio(), stiffness = MotionSpecs.expand.stiffness())) +
                        slideInHorizontally(spring(dampingRatio = MotionSpecs.expand.dampingRatio(), stiffness = MotionSpecs.expand.stiffness())) { w -> (if (forward) w else -w) / 6 }) togetherWith
                        (fadeOut(spring(dampingRatio = MotionSpecs.collapse.dampingRatio(), stiffness = MotionSpecs.collapse.stiffness())) +
                            slideOutHorizontally(spring(dampingRatio = MotionSpecs.collapse.dampingRatio(), stiffness = MotionSpecs.collapse.stiffness())) { w -> (if (forward) -w else w) / 6 })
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
                LiquidChip(stringResource(R.string.timer_preset_minutes, mins)) { startTimerPreset(mins) }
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
 * The short settings page: four clear groups — Styles, Live activities, Quiet pills, Behaviour —
 * each with plain labels and one-line notes, plus a live preview of the island at the top that
 * updates as you change options.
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

    // Styles: the live preview sits here, followed by the style picker.
    SettingsCard(stringResource(R.string.settings_style), null, flow.next(), startOpen = true) {
        Label(stringResource(R.string.island_style))
        Segmented(listOf(
            IslandStyle.GESTURE_BAR to stringResource(R.string.island_style_gesture_bar),
            IslandStyle.CAMERA_RING to stringResource(R.string.island_style_camera_ring),
            IslandStyle.PILL to stringResource(R.string.island_style_pill),
        ), f.islandStyle) {
            IslandFeatures.setIslandStyle(this@IslandsPage, it); applyFeaturesUpdate()
        }
        Note(stringResource(R.string.island_style_note), size = 13)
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

    // Live activities: which kinds of ongoing notification show as an island.
    SettingsCard(stringResource(R.string.settings_live_activities), stringResource(R.string.settings_live_activities_note), flow.next()) {
        rows.filter { row ->
            val key = when (row.title) {
                R.string.feature_show_music -> "show_music"
                R.string.feature_show_calls -> "show_calls"
                R.string.feature_show_timers -> "show_timers"
                R.string.feature_downloads -> "downloads"
                R.string.feature_alarms -> "alarms"
                R.string.feature_show_navigation -> "show_navigation"
                R.string.feature_live -> "show_live"
                R.string.feature_recording -> "show_recording"
                else -> ""
            }
            key.isNotEmpty()
        }.forEach { row ->
            SettingSwitch(getString(row.title), row.checked, row.note?.let(::getString)) { on -> row.apply(on) }
        }
    }

    // Quiet pills: the island filters out ringer, silent, Wi-Fi, connected-device and other noisy
    // system chatter so it never pill-pop on them.
    SettingsCard(stringResource(R.string.settings_quiet_pills), stringResource(R.string.settings_quiet_pills_note), flow.next()) {
        SettingSwitch(getString(R.string.settings_quiet), quiet, null) { on -> saveQuiet(on) }
        if (quiet) {
            ChipRow {
                Chip(stringResource(R.string.rules_quiet_from, minuteLabel(IslandCustomization.quietStart(this@IslandsPage)))) { chooseTime(true) }
                Chip(stringResource(R.string.rules_quiet_until, minuteLabel(IslandCustomization.quietEnd(this@IslandsPage)))) { chooseTime(false) }
            }
            Note(stringResource(R.string.settings_quiet_note,
                minuteLabel(IslandCustomization.quietStart(this@IslandsPage)),
                minuteLabel(IslandCustomization.quietEnd(this@IslandsPage))), size = 13)
        }
        SettingSwitch(getString(R.string.feature_ringer), f.ringer, stringResource(R.string.feature_ringer_note)) { on ->
            IslandFeatures.setBoolean(this@IslandsPage, "ringer", on); applyFeaturesUpdate()
        }
    }

    // Behaviour: cooldown, block list, lock screen, haptics, etc.
    SettingsCard(stringResource(R.string.settings_behaviour), stringResource(R.string.settings_behaviour_note), flow.next()) {
        SettingSwitch(getString(R.string.settings_island_on), settings.overlayOn, stringResource(R.string.settings_island_on_note)) { on -> setIslandOn(on) }
        SettingSwitch(getString(R.string.settings_cooldown), cooldown, stringResource(R.string.settings_cooldown_note)) { on ->
            IslandCustomization.setCooldownEnabled(this@IslandsPage, on); refreshCustomization()
        }
        SettingSwitch(getString(R.string.feature_hide_media), f.hideForMedia, stringResource(R.string.feature_hide_media_note)) { on -> setFeature("hide_for_media", on) }
        SettingSwitch(getString(R.string.feature_landscape), f.landscapeSeeThrough, stringResource(R.string.feature_landscape_note)) { on -> setFeature("landscape_see_through", on) }
        SettingSwitch(getString(R.string.feature_lock), f.lockScreen, stringResource(R.string.feature_lock_note)) { on -> setFeature("lock_screen", on) }
        SettingSwitch(getString(R.string.feature_burn_in), f.burnInCare, stringResource(R.string.feature_burn_in_note)) { on -> setFeature("burn_in", on) }
        SettingSwitch(getString(R.string.haptic_tap), f.hapticTap, null) { on -> setFeature("haptic_tap", on) }
        SettingSwitch(getString(R.string.haptic_hold), f.hapticHold, null) { on -> setFeature("haptic_hold", on) }
        SettingSwitch(getString(R.string.haptic_swipe), f.hapticSwipe, null) { on -> setFeature("haptic_swipe", on) }
        SettingSwitch(getString(R.string.haptic_dnd), f.quietHapticsInDnd, null) { on -> setFeature("haptic_dnd_quiet", on) }
        ActionButton(blockLabel) { chooseBlockedApps() }
    }

    SettingsCard(stringResource(R.string.settings_advanced), stringResource(R.string.settings_advanced_note), flow.next()) {
        rows.drop(quickCount).filter { row ->
            val key = when (row.title) {
                R.string.feature_show_music -> "show_music"
                R.string.feature_show_calls -> "show_calls"
                R.string.feature_show_timers -> "show_timers"
                R.string.feature_downloads -> "downloads"
                R.string.feature_alarms -> "alarms"
                R.string.feature_show_navigation -> "show_navigation"
                R.string.feature_live -> "show_live"
                R.string.feature_recording -> "show_recording"
                R.string.feature_ringer -> "ringer"
                R.string.feature_home_card -> "home_card"
                else -> ""
            }
            key.isEmpty()
        }.forEach { row ->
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

// -------------------------------------------------------------------- Look

@Composable
private fun MainActivity.LookPage(flow: Flow) {
    tick
    val f = features
    @Composable fun toggle(title: Int, key: String, checked: Boolean, note: Int? = null) =
        SettingSwitch(stringResource(title), checked, note?.let { stringResource(it) }) { setFeature(key, it) }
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
        toggle(R.string.feature_idle_pill, "idle_pill", f.idlePill, R.string.feature_idle_pill_note)
        ActionButton(stringResource(R.string.fit_test)) { testFit() }
        ChipRow {
            Chip(stringResource(R.string.fit_save_profile)) { saveProfile() }
            Chip(stringResource(R.string.fit_load_profile)) { loadProfile() }
        }
        ActionButton(stringResource(R.string.fit_reset)) { fit = IslandFit(); updateFit() }
        Note(stringResource(R.string.fit_samsung_note), size = 13)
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
        // Glass quality: OFF disables the lens entirely, SIMPLE is the cheap default,
        // FULL adds chromatic aberration at extra GPU cost.
        ChipRow {
            GlassQuality.values().forEach { q ->
                val selected = wallpaperStyle.glassQuality == q
                Chip(stringResource(when (q) {
                    GlassQuality.OFF -> R.string.glass_quality_off
                    GlassQuality.SIMPLE -> R.string.glass_quality_simple
                    GlassQuality.FULL -> R.string.glass_quality_full
                }), selected = selected) {
                    wallpaperStyle = wallpaperStyle.copy(glassQuality = q)
                    applyWallpaperUpdate(); tick++
                }
            }
        }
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
    // Live liquid glass: refracts actual screen content instead of a still wallpaper image.
    // Opt-in only, battery-aware, and requires Android 14+ (Upside Down Cake).
    SettingsCard(stringResource(R.string.live_glass_heading), stringResource(R.string.live_glass_note), flow.next()) {
        val liveActive = LiveScreenFrames.isActive
        SettingSwitch(stringResource(R.string.live_glass_start), liveActive,
            note = stringResource(R.string.live_glass_active),
            enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) { on ->
            if (on) {
                requestLiveScreenGlass()
            } else {
                LiveScreenCaptureService.stop(this@LookPage)
            }
        }
        if (!liveActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ActionButton(stringResource(R.string.live_glass_start)) { requestLiveScreenGlass() }
        }
        Note(stringResource(R.string.live_glass_requires_android_14), size = 13)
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
        Modifier.fillMaxWidth().padding(top = 8.dp).liquidPress(source, 0.985f)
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
