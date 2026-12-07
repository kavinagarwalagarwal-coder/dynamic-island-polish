package com.dynamicdroid.app

import kotlin.math.abs

/** Run with kotlinc IslandFit.kt IslandMotion.kt ClockTimeline.kt Spring.kt Haptics.kt IslandTheme.kt ClockMotionTest.kt -include-runtime -d tests.jar. */
fun main() {
    val fit = IslandFit(scale = 2f, pillWidth = 2f, offsetX = -900f, offsetY = 900f).safe()
    check(fit.scale == 1.3f && fit.pillWidth == 1.5f)
    check(fit.offsetX == -180f && fit.offsetY == 160f)
    check(IslandFit().safe() == IslandFit())
    // Wallpaper theme colours must be opaque so accents read on the black island.
    check(IslandTheme(true, 0x00123456, 0x00ABCDEF).safe().accent == 0xFF123456.toInt())
    check(IslandTheme(true, 0x00123456, 0x00ABCDEF).safe().secondary == 0xFFABCDEF.toInt())
    check(IslandTheme(true, 0x00123456, 0x00ABCDEF, 0x00111111).safe().base == 0xFF111111.toInt())
    check(IslandTheme().safe() == IslandTheme())
    // Compact and expanded islands cannot disappear past either edge on narrow phones.
    check(IslandFit.center(360f, 214f, 0f, 4f) == 111f)
    check(IslandFit.center(360f, 214f, 500f, 4f) == 249f)
    check(IslandFit.center(360f, 344f, 40f, 4f) == 176f)
    check(IslandFit.center(360f, 400f, 500f, 4f) == 180f)
    // The idle pill hugs the sensor and every state stays out of the corner glyph zones.
    check(abs(IslandMotion.idleWidth(360f, 1f) - 126f) < 0.01f)
    check(abs(IslandMotion.maxIslandWidth(360f, 1f) - 196f) < 0.01f)
    check(abs(IslandMotion.expandedWidth(360f, 1f) - 196f) < 0.01f)
    check(IslandMotion.compactWidth(360f, 1f, 1f) <= IslandMotion.maxIslandWidth(360f, 1f))
    check(IslandMotion.idleWidth(360f, 1f, cutoutWidth = 400f) == 196f)
    // Compact is two slots around the sensor: 52.33 pt, 62.33 pt on the wider class.
    check(abs(IslandMotion.compactSlotWidth(393f, 1f) - 52.33f) < 0.01f)
    check(abs(IslandMotion.compactSlotWidth(430f, 1f) - 62.33f) < 0.01f)
    // Expanded cards share one 44 pt radius with 20 pt concentric content margins.
    check(abs(IslandMotion.INNER_RADIUS_DP - 24f) < 0.01f)
    check(abs(IslandMotion.EXPANDED_RADIUS_DP - IslandMotion.EXPANDED_MARGIN_DP - 24f) < 0.01f)
    check(IslandMotion.EXPANDED_MIN_HEIGHT_DP == 84f && IslandMotion.EXPANDED_MAX_HEIGHT_DP == 160f)
    // Response times map onto spring stiffness: 0.45 s expand, 0.35 s collapse.
    check(abs(IslandMotion.stiffnessFor(0.45f) - 194.8f) < 1f)
    check(abs(IslandMotion.stiffnessFor(0.35f) - 322.2f) < 1f)
    check(IslandMotion.minimalPillWidth(360f, 1f) <= IslandMotion.maxIslandWidth(360f, 1f))
    check(IslandMotion.minimalPillWidth(360f, 1f) == 160f)
    // Three activities on a 411 pt phone: the pill steps down to 150 pt so pill + two circles fit.
    check(abs(IslandMotion.islandLayout(411f, 1f, 0).pillWidth - 230f) < 0.01f)
    check(abs(IslandMotion.islandLayout(411f, 1f, 1).pillWidth - 160f) < 0.01f)
    check(abs(IslandMotion.islandLayout(411f, 1f, 2).pillWidth - 140f) < 0.01f)
    check(!IslandMotion.islandLayout(411f, 1f, 2).limited)
    check(abs(IslandMotion.islandLayout(411f, 1f, 2).circleSize - 36.67f) < 0.01f)
    // A narrow band cannot hold the row: limited width is a 28 pt circle.
    check(IslandMotion.islandLayout(304f, 1f, 2).limited)
    check(abs(IslandMotion.islandLayout(304f, 1f, 2).pillWidth - 28f) < 0.01f)
    check(abs(IslandMotion.islandLayout(304f, 1f, 2).circleSize - 28f) < 0.01f)
    // 18 Pro class gates multi-activity limited width; normal phones keep 36.67 pt circles.
    check(IslandMotion.islandLayout(1200f, 1f, 2).limited)
    check(!IslandMotion.islandLayout(411f, 1f, 2).limited)
    check(IslandMotion.islandLayout(411f, 1f, 1).circleSize > 30f)
    // Landscape with little height: limited width even with one activity.
    check(IslandMotion.islandLayout(914f, 1f, 0, 1f, heightConstrained = true).limited)
    check(abs(IslandMotion.islandLayout(914f, 1f, 0, 1f, heightConstrained = true).pillWidth - 28f) < 0.01f)
    // System pings are one-glyph transients; bars are too; calls stay live.
    check(IslandScenarios.isPing(IslandMode.FACE_ID) && IslandScenarios.isTransient(IslandMode.FACE_ID))
    check(IslandScenarios.isAlert(IslandMode.RECORDING))
    check(IslandScenarios.isBar(IslandMode.VOLUME) && IslandScenarios.isTransient(IslandMode.VOLUME))
    check(!IslandScenarios.isTransient(IslandMode.CALL) && !IslandScenarios.isPing(IslandMode.CALL))
    // Landscape: 371 pt expanded, clamped to the (wider) gap on portrait.
    check(abs(IslandMotion.expandedWidth(914f, 1f) - 371f) < 0.01f)
    check(abs(IslandMotion.expandedWidth(411f, 1f) - 247f) < 0.01f)
    check(abs(IslandMotion.dampingRatio(400f, 32f) - 0.8f) < 0.001f)
    check(ClockTimeline.parseRemaining("Time left 9:00") == 540_000L)
    check(ClockTimeline.parseRemaining("1:02:03 remaining") == 3_723_000L)
    check(ClockTimeline.parseRemaining("Timer paused") == null)
    check(ClockTimeline.parseRemaining("1:99:00") == null)
    check(ClockTimeline.display(60_000L, true) == "1:00")
    check(ClockTimeline.display(59_999L, true) == "1:00")
    check(ClockTimeline.display(59_000L, true) == "0:59")
    check(ClockTimeline.display(1L, true) == "0:01")
    check(ClockTimeline.display(0L, true) == "0:00")
    check(ClockTimeline.remaining(100_000L, 40_000L, true) == 60_000L)
    check(ClockTimeline.remaining(100_000L, 101_000L, true) == 0L)
    check(ClockTimeline.display(1_999L, false) == "0:01")
    check(ClockTimeline.nextTick(59_250L, true) == 258L)
    check(ClockTimeline.nextTick(59_000L, true) == 1008L)
    val spring = Spring(34f, 190f, 0.8f, 0.5f)
    spring.target = 138f
    repeat(12) { spring.step(1f / 60f) }
    val before = spring.value
    spring.target = 34f
    check(spring.value == before) // Interrupting must not snap position.
    spring.step(4f) // A stalled frame stays bounded.
    check(spring.value.isFinite() && spring.value in 0f..180f)
    repeat(240) { spring.step(1f / 120f) }
    check(spring.isAtRest && abs(spring.value - 34f) < 0.5f)
    // Capture activities are live rows (their clock ticks) rather than one-glyph pings.
    // Catalogue additions: every new ping is a 3 s transient, and a failed Face ID interrupts.
    for (m in listOf(
        IslandMode.FACE_FAIL, IslandMode.WATCH, IslandMode.CAR,
        IslandMode.STANDBY, IslandMode.CAST,
    )) {
        check(IslandScenarios.isPing(m) && IslandScenarios.isTransient(m)) { "$m should ping" }
    }
    check(IslandScenarios.isAlert(IslandMode.FACE_FAIL))
    check(IslandScenarios.isAlert(IslandMode.FACE_ID))

    check(IslandScenarios.isCapture(IslandMode.RECORDING))
    check(IslandScenarios.isCapture(IslandMode.VOICE_MEMO))
    check(!IslandScenarios.isPing(IslandMode.RECORDING))
    check(!IslandScenarios.isTransient(IslandMode.RECORDING))
    check(!IslandScenarios.isCapture(IslandMode.MUSIC))
    // Haptic patterns are decided by policy, so they can be asserted with no actuator.
    check(HapticPolicy.plan(IslandGesture.DISMISS) == HapticPlan.FIRM)
    check(HapticPolicy.plan(IslandGesture.EXPAND) == HapticPlan.TICK)
    check(HapticPolicy.plan(IslandGesture.COLLAPSE) == HapticPlan.TICK)
    check(HapticPolicy.plan(IslandGesture.CYCLE) == HapticPlan.TICK)
    check(HapticPolicy.plan(IslandGesture.SWAP) == HapticPlan.TICK)
    val record = object : Haptics {
        var ticks = 0
        var firms = 0
        override fun tick() { ticks++ }
        override fun firm() { firms++ }
    }
    HapticPolicy.emit(IslandGesture.EXPAND, record)
    HapticPolicy.emit(IslandGesture.DISMISS, record)
    check(record.ticks == 1 && record.firms == 1)
    HapticPolicy.emit(IslandGesture.DISMISS, NoOpHaptics) // no actuator, must stay silent
    // Drag-to-expand commits past the same spring response; below it, the shape springs back.
    check(IslandMotion.EXPAND_RESPONSE_S > IslandMotion.COLLAPSE_RESPONSE_S)
    println("Phone fit, countdown, interrupted spring and haptic regressions passed")
}