# Dynamic Island — research for a smoother, more functional island

Report for Kavin. Written 2026-12-13. Sources at the end.

## 1. What iOS actually does

### Three presentations, not one
Apple's Live Activities appear in the Dynamic Island in three presentations:

- **Compact** — one live activity is running. Two separate pieces of content, one on each side of the camera cutout, that read as one object. Leading side is usually a glyph or small image, trailing side is text or a number.
- **Minimal** — two (or up to three on newer phones) activities are running. One stays attached to the island, the others detach and show as a small circle or oval beside it. This is the real reason the island feels "aware": something is always running next to it.
- **Expanded** — a long press (or an alerting update) blooms the island into a large card. This is the only state with a lot of room: title, detail, progress or controls, and a footer row.

The system owns the shape and the motion. Apps only supply content for each slot. That is the single most important design lesson: **one shape that stretches, three sets of content**.

### What the shape does
- Compact grows **horizontally** out of the cutout. The island is a pill that gets wider. It never slides in from a side and never changes height much.
- Expanded **blooms** downwards from the same pill. The top edge stays where the cutout is, the bottom edge drops. Corners stay concentric with the cutout, so the shape looks grown, not placed.
- Content sits inside an inset margin from the island's perimeter. Apple says explicitly to keep content away from the corners and side walls, or to round the containers of the content itself.

### What the content does
- Numbers use the numeric content transition (a rolling count), not a hard change of digit.
- Text and graphics swap with a content-replace transition, not a cut.
- The design guidance is to combine scale, opacity and position for custom transitions.

### Life cycle
A live activity has a discrete start and end. It appears when the activity starts and leaves when the update says it is over. Apple does not keep a stale card on screen. Nothing mirrors ordinary notifications: a live activity is a thing the app declares, with a start, updates and an end.

## 2. What the good Android clones do

The Android island apps (ajitpal's Dynamic Island, dynamicSpot, Islandify, SmartIsland) all work the same way under the hood: an accessibility service draws a floating overlay window over the status bar area, and the window grows and shrinks. What separates them is not the drawing, it is the filtering and the motion.

**What makes them feel smooth**
- The window is created once, kept, and only resized and redrawn. Apps that create and destroy the window per event stutter on every change.
- The animation is a single continuous spring on the shape. Resize and content fade run on the same clock, so nothing lags behind the shape.
- The pill is anchored to the cutout geometry from `Display.getCutout()`, so it lands in the same place on every device and does not jump after a rotation.
- Idle costs nothing: the overlay stops requesting frames when there is no animation. Apps that poll every second drain battery and show up as a lazy, bumpy feel.

**What makes them feel bad**
- Mirroring every notification. The island becomes a second notification shade, everything fights for the pill, and the user turns it off within a day.
- Two full cards at once. Real estate is too small; it always looks crowded.
- Hard content swaps: text changes instantly while the shape animates, so the card looks like a slideshow.
- Fixed time-based animations with a different curve in and out, so expand and collapse do not look like the same object.

**Techniques worth using on Android**
- Animate only cheap properties. Translation, alpha, scale and the shape path. Never animate layout padding or request a re-measure per frame (Android's own guidance).
- Use hardware layers for the morphing view when the shape is complex, and drop the layer when the animation ends, so memory is not held.
- Drive frames from the display: `Choreographer` / `postOnAnimation` with the real elapsed time per frame, so the spring follows the display's refresh rate instead of assuming 60 Hz.
- Keep the glass or shader work out of the animation. If a blur or lens is rebuilt every frame, the first frames jank and the effect flickers. Build it once at the start of the morph, then only translate and scale it.
- Declare side effects narrowly: listening to a few notification and media signals beats a listener that wakes for every post.

## 3. Where our island is weakest

1. **Two cards at once.** A second card and a main card side by side is the main reason it looks cluttered. iOS never shows two full cards.
2. **Content popping.** Text and details still swap hard in places during a morph.
3. **No stack.** When three activities exist there is no count and no way to move between them.
4. **Trust.** Before the allowlist, the island could show something that was only a notification. Fixed, but the filter needs a per-app block list and a cooldown so one noisy app cannot take the pill over.
5. **Settings depth.** Too many switches on one page; the island should be controlled with a few obvious ones and a preview.

## 4. Priority list

1. One shape, one spring, one clock: compact width, expanded bloom, collapse, all from the cutout, all with the same spring.
2. Content cross-fades inside the card; numbers roll.
3. One card at a time. Second activity becomes a small attached bubble or a +N count.
4. Tap cycles the stack; long press expands.
5. Hard filtering: allowlist, per-app block list, 60 s cooldown, quiet hours that keep only calls.
6. Clean end: when an activity ends, collapse to idle with no flash of the wrong content.
7. Idle is free: no frames, no polling.
8. Settings: short page, live preview, test button, advanced behind a section.

## 5. What to avoid
- A notification mirror. Ever.
- Two expanded cards.
- Rebuilding glass, blur or shaders during a morph.
- Animating layout, or measuring text every frame.
- Time-based easing that differs between expand and collapse.
- Polling the system for state instead of listening.

## Sources
- Apple, Live Activities — Human Interface Guidelines: https://developer.apple.com/design/human-interface-guidelines/live-activities
- Apple, Displaying live data with Live Activities: https://developer.apple.com/documentation/ActivityKit/displaying-live-data-with-live-activities
- Apple, "Design dynamic Live Activities", WWDC23: https://developer.apple.com/videos/play/wwdc2023/10194
- Apple, "Meet ActivityKit", WWDC23: https://developer.apple.com/videos/play/wwdc2023/10184
- Apple, "Live Activities essentials", WWDC26: https://developer.apple.com/videos/play/wwdc2026/223
- Android, Slow rendering: https://developer.android.com/topic/performance/vitals/render
- Android, Hardware acceleration and layers: https://developer.android.com/develop/ui/views/graphics/hardware-accel
- Android, Choreographer: https://developer.android.com/reference/android/view/Choreographer
- Android, Adaptive refresh rate / requested frame rate: https://developer.android.com/develop/ui/views/animations/adaptive-refresh-rate
- Android, SurfaceView and GLSurfaceView: https://source.android.com/docs/core/graphics/arch-sv-glsv

## 6. What this build does (2026-12-14)

All five items are in. One card shows at a time. A second activity becomes a small `+N` bubble on the pill's right edge. A tap cycles the stack in priority order: call, music, timer, download, rest. A long press still expands. The count goes down when an activity ends.

The compact pill, the expanded card and the collapse all use one shape spring (`SHAPE_RESPONSE_S = 0.42`, `SHAPE_DAMPING_RATIO = 0.74`). Content cross-fades when the shown activity changes. The idle state draws no frames.

Filters run at one place, `IslandOverlayService.onActivity`, through the pure `IslandFilterRules`. The per-app block list, the 60 s cooldown and the quiet hours all persist. Quiet hours keep calls only.

When an activity ends, the island collapses to idle and does not flash old content.

The settings page is short: island on/off, cricket pill, block list, cooldown, quiet hours, a live preview and a test button. A search field filters the switches. The deep options sit under Advanced.

### Frame timings on the Pixel AVD (API 35, x86_64, swiftshader)

Measured with `IslandFrameTimingTest`, logcat tag `TIMING`. Times are in ms.

| Phase | Frames | avg | p95 | max |
| --- | --- | --- | --- | --- |
| Compact draw | 30 | 0.35 | 0.66 | 3.11 |
| Expand morph | 36 | 1.35 | 3.75 | 22.91 |
| Expanded draw | 30 | 0.43 | 1.43 | 1.70 |
| Collapse morph | 36 | 0.34 | 0.64 | 0.67 |
| Swap cross-fade | 24 | 0.90 | 2.03 | 2.83 |

The expand morph has one 22.91 ms frame. That is the first frame, when the glass layer is built. It is a one-time cost, not a per-frame cost.

### Screenshots

In `docs/images/polish/`: `compact.png`, `one-card-plus-one.png`, `three-activity-stack.png`, `expanded-music.png`, `expanded-timer.png`, `settings.png`.

### Needs a real phone

- A real device has a real cutout. The AVD has a fake one, so the pill's fit to the camera needs a check on a phone.
- The 22.91 ms first frame of the expand morph comes from the software renderer. A real GPU should be faster, but only a phone can show the true number.
- The 60 s cooldown and the quiet hours need a day of real notifications to judge.
- The block list needs real apps. The AVD has few.
- The accessibility overlay path, the status band and the wallpaper slice need a real launcher and a real wallpaper.
- Haptics and the long-press feel need a finger.
- The live multi-activity overlay did not show on the AVD in this run. The render tests and the preview show the same views, but a phone should confirm the service path.

## 7. Built into the phone (2026-12-21)

### Island

- The shell is pure `#000000` in both themes. No shadow, outline, lighter rim or gradient at rest.
- The top edge is flush with the screen top. The height comes from the phone: `status_bar_height`, the status bar inset and the top cutout bottom, whichever is largest. The compact pill and the idle pill fill that band.
- The corner radius is half the compact height for every shape: compact, idle, bar and expanded.
- Width follows the screen. The compact pill keeps clear of the rounded corners and the side glyph clusters. The expanded card keeps a clear side margin. The pill centres on the camera cutout x, not the screen x.
- Text uses the system sans-serif: 16 sp medium titles, 14 sp body, 12 sp labels and 28 sp digits with tabular figures. Accents are white and grey. A selected theme changes accents only.
- Wallpaper glass is an expanded-only highlight. At rest the pill is pure black, with no translucency. The rim is fainter and skipped when not highlighted.

### Companion app

- Material 3 dynamic colour: Material You colours from the wallpaper on Android 12+, and the baseline scheme on older phones. The system font is used throughout.
- Standard parts: `ListItem` rows with Material `Switch`, filled tonal buttons, filter chips, sliders, radio buttons, segmented buttons and a full-width `NavigationBar` with icons. Dialogs use `MaterialAlertDialogBuilder`.
- Edge-to-edge: a solid black status bar strip of the exact inset height, with white icons in light and dark. The navigation bar is transparent and its icons follow the theme. The page scrolls under the app bar.
- The Islands page stays short: island on/off, cricket pill, block list, cooldown, quiet hours, live preview, test button, search field and Advanced. The preview and the test button use the same `IslandView` as the overlay. They sit on a dynamic-colour gradient so the black pill reads.

### Measured on the Pixel 35 AVD (API 35, 1080x2400, 420 dpi)

- Status band 136 px (`status_bar_height`), status bar inset 136 px, cutout bounding rect (480, 0)-(625, 136).
- Compact pill: x 259-845, y 0-135. Centre x 552.5 = cutout centre. Flush top. Capsule corners.
- Expanded music card: x 58-1021, y 0-462. 58 px (22 dp) side margin. Flush top. Capsule corners.
- Narrow profile (`wm size 720x1600`, same density): pill x 225-511 (centre 368 = cutout centre 368), y 0-135.
- Wide profile (`wm size 1440x3200`, same density): cutout (640, 0)-(833, 181). Pill x 414-1058 (centre 736 = cutout centre 736), y 0-180 (height = cutout bottom 181 px).
- The app status bar strip is `#000000` in both themes (pixel check at y = 5..130). The page surface follows the theme.

### Tests

- `:app:testStandardDebugUnitTest`: 91 tests pass.
- Instrumentation on the Pixel 35 AVD: `PolishRenderTest`, `WallpaperGlassRenderingTest`, `IslandFrameTimingTest`, `CardSizeRenderTest`, `FeatureIslandRenderTest` and `DeviceCompatibilityTest` pass. `DeviceCompatibilityTest` now samples until the overlay window has regrown, because it used to read the window height one layout pass early.
- Both flavours build: `:app:assembleStandardDebug`, `:app:assembleAndroid17Debug`, `:app:assembleStandardPerformance` and `:app:assembleAndroid17Performance`.
- The full instrumentation suite runs in CI on an API 36 emulator with hardware acceleration. The local software-rendered AVD is slow on the glass, dot-music and perf tests.

### Screenshots

In `docs/images/polish/`: `compact.png`, `one-card-plus-one.png`, `three-activity-stack.png`, `expanded-music.png`, `expanded-timer.png` (rendered from `IslandView`), `settings.png`, `settings-light.png`, `settings-dark.png`, `preview-light.png`, `preview-dark.png` (live app), `island-home-compact.png`, `island-home-expanded.png` (live overlay over the home screen wallpaper), `narrow-profile-compact.png` and `wide-profile-compact.png`.

### Needs a real phone

- Real cutout: shape, size and position differ by phone. The AVD cutout is a centred circle. A left or right hole, a wider pill or a teardrop needs a check that the pill still centres on the camera and stays inside the band.
- Real Material You palette: the AVD follows its own wallpaper. A phone with a different wallpaper shows the real colours.
- System status bar over the overlay: the system clock and icons draw above the overlay window. The compact pill sits around the camera and leaves them clear. The expanded card spans the band, so the system clock and icons show over its top corners (see `island-home-expanded.png`). A phone check should confirm that this reads well, or the card top can be inset below the band.
- Glass and frame times on a real GPU: the AVD uses a software renderer. Real timings need a phone.
- Haptics, long-press feel, real notifications, real foreground app detection and the accessibility overlay path need a phone.
- The narrow and wide profiles were checked for the compact pill only. The expanded card on a real foldable or tablet needs a look.

## 8. Island polish pass (2026-12-22)

### Card below the status band

- The expanded card stays flush with the top edge. Its content starts below the status band (`bandHeight()`), so the clock and system icons never overlap card text.
- Card height is the band plus the content height. Every card mode uses the same top grid: header row, body row and control row, with a 16 dp side margin.
- Expanded corners are half the compact height, the same capsule radius as the pill.

### Compact pill and +N bubble

- The compact pill follows the status row: an 18 dp leading glyph, a 13 sp regular label and a 13 sp medium tabular value on one baseline. The label clips before the camera cutout.
- The +N bubble has the same radius as the capsule and sits on the pill's right edge. It overlaps the pill so the two read as one shape, and it clamps to the screen edge.
- A tap on the +N bubble, or a long press on the pill when a stack waits, opens the stack list inside the card. Each row has the app icon, title, app label and an accent dot on the current activity. A row tap picks that activity.

### Gestures

- Tap the compact pill: expand the card. The tap acts at once, with no double-tap wait.
- Tap the header row or outside the card: collapse. Swipe up: dismiss the current activity.
- Horizontal swipe on the compact pill or on the card with a stack: cycle the activities.
- Controls, header and stack rows act on touch down with press feedback. Music transport, timer actions, call accept/decline and download Cancel use 48 dp hit areas.
- Ending an activity mid-expand or mid-swap settles to idle without a flash of old content.

### New real activities

- Charging, ongoing hotspot, screen recording and stopwatch show their own cards. Hotspot is ongoing, not a ping or alert.
- The notification fallback mode uses the same rules for recording and hotspot.
- Quiet hours keep only calls, and the filter list names charging, hotspot, recording and brightness.

### Block-list picker

- The picker lists launchable apps and apps that ask for notification permission. Each row has the app icon, label and a check box.
- A search field filters the list by app name or package name. The dialog uses Material 3 and keeps Save, Cancel and Clear block list.

### Frame timings on the Pixel 35 AVD (API 35, x86_64, swiftshader)

Measured with `IslandFrameTimingTest`, animations on. Times are in ms.

| Phase | Frames | avg | p95 | max |
| --- | --- | --- | --- | --- |
| Compact draw | 30 | 3.80 | 32.47 | 43.63 |
| Expand morph | 36 | 3.23 | 5.38 | 63.70 |
| Expanded draw | 30 | 0.37 | 0.79 | 3.87 |
| Collapse morph | 36 | 0.44 | 1.05 | 1.72 |
| Swap cross-fade | 24 | 1.04 | 1.71 | 7.46 |

The large single frames are first frames on the software renderer. They are one-time costs, not per-frame costs.

### Tests

- `:app:testStandardDebugUnitTest`: 92 tests pass.
- Instrumentation on the Pixel 35 AVD: `IslandInteractionTest` (tap, header collapse, swipe-up dismiss, +N stack list and pick, 48 dp timer and music controls, clean end), `PolishRenderTest` and `IslandFrameTimingTest` pass.
- Both flavours build: `:app:assembleStandardDebug`, `:app:assembleAndroid17Debug`, `:app:assembleStandardPerformance` and `:app:assembleAndroid17Performance`.
- The software-canvas blur guard lets tests and software hosts draw without a RenderNode. Real windows still blur on hardware.

### Screenshots

In `docs/images/polish/`: `compact.png`, `compact-light.png`, `one-card-plus-one.png`, `one-card-plus-one-light.png`, `three-activity-stack.png`, `three-activity-stack-light.png`, `expanded-music.png`, `expanded-music-light.png`, `expanded-timer.png`, `expanded-timer-light.png`, `expanded-call.png`, `expanded-call-light.png`, `expanded-download.png`, `expanded-download-light.png`, `expanded-charging.png`, `expanded-charging-light.png`, `stack-list.png`, `stack-list-light.png` and `blocked-picker.png` (all rendered from `IslandView`, except the picker).

### Needs a real phone

- The cutout shape and size differ by phone. A left or right hole, a wider pill or a teardrop needs a check that the compact content stays clear of the camera and the band.
- The status clock and system icons over the expanded card need a look on a real host with the accessibility overlay.
- Hotspot, screen recording, stopwatch and charging cards need real state changes on a phone.
- The +N stack list and horizontal swipe need a finger and real multi-activity traffic.
- The app block-list picker needs real installed apps with real notification permission prompts.
- Glass, blur and frame times need a real GPU.
- Haptics and long-press feel need a finger.

## 9. Native Android pass (2026-12-23)

### Compact pill icon

- The compact leading glyph is now the activity's real app icon, like Android's now playing chip: YouTube Music, Clock, Chrome, Phone. It is 18 dp with a 4.5 dp corner, the same size as the status bar icons.
- The label and the trailing value keep the same one-baseline status row layout.
- Without an app icon, the pill draws its system glyph: a clock for the timer, a phone for a call, a download arrow for a download. Music falls back to its artwork, then a letter tile.
- A live timer shows the app or clock icon, the digits and the ring in the compact pill.

### Wallpaper accent in the black pill

- Progress fills and waveforms use the Material You primary colour. It comes from `dynamicDarkColorScheme(context).primary`, the same system dynamic colour source the app's Material 3 theme uses.
- A neutral grey (`#B3B3B3`) is the fallback when the phone has no dynamic colour.
- The accent paints only the music progress line and fill, the timer ring, the download and system progress bars, the brightness bar and the level meter. The shell stays pure `#000000`.

### Shape check

- The pill height is the status row height (`bandHeight()`) and its radius is half that height: the full capsule radius, the same as the Android nav pill.
- Every expanded card uses that same capsule radius. `IslandInteractionTest.pillAndEveryExpandedCardUseTheCapsuleRadius` checks the pill height and the radius for all card modes.

### Tests

- `:app:testStandardDebugUnitTest`: 92 tests pass.
- Instrumentation on the Pixel 35 AVD: `IslandInteractionTest` (6 tests, including the shape check) and `PolishRenderTest` (3 tests) pass.

### Screenshots

Refreshed in `docs/images/polish/`: `compact.png`, `compact-light.png`, `one-card-plus-one.png`, `one-card-plus-one-light.png`, `three-activity-stack.png`, `three-activity-stack-light.png`, `expanded-music.png`, `expanded-music-light.png`, `expanded-timer.png`, `expanded-timer-light.png`, `expanded-call.png`, `expanded-call-light.png`, `expanded-download.png`, `expanded-download-light.png`, `expanded-charging.png`, `expanded-charging-light.png`, `stack-list.png` and `stack-list-light.png`. They show the real app icon in the compact pill and the Material You accent on the music progress, timer ring and download bar.

### Needs a real phone

- The Material You colour from the user's own wallpaper: the AVD uses its own wallpaper. On a phone the accent changes with the wallpaper and light/dark theme.
- Real app icons: the AVD has YouTube Music, Clock, Chrome and Phone. On a phone, check other apps (Spotify, WhatsApp, maps) and whether the 18 dp icon reads well next to the system icons.
- The status clock and icons over the expanded card and the cutout shape: check on a real host with the accessibility overlay.
- Glass, blur and frame times need a real GPU.

## 10. Camera ring pass (2026-12-23)

### The ring

- The camera ring replaces the pill as the compact look when the "Camera ring" switch is on (default) and the phone reports a top camera cutout.
- Idle with no live activity draws nothing: no pill and no black shape. Only the system status bar shows. The idle window is touch-through.
- A live activity draws a thin 3 dp ring around the cutout bounds, in the Material You accent (the same colour as the progress bars), with a small gap from the hole. There is no black disc over the cutout.
- Geometry uses `WindowInsets.displayCutout` bounds and the cutout centre. The ring radius is the hole radius plus a 4 dp gap and half the stroke, clamped so the ring stays on screen. If insets are missing or the device has no cutout on the top edge (for example landscape), the island falls back to the pill.
- Progress activities sweep an arc clockwise from the top: timer countdown, download percent and music progress. Other activities get a full ring. The ring draws in with the sweep on a spring and fades out when the activity ends.
- With more than one live activity, a small accent count notch sits at the ring's lower right. A tap on the notch, or a long press on the ring, opens the existing stack list. The ring hit area is at least 48 dp.

### Ring to card and back

- A tap on the ring expands to the existing black card. The shell starts at the ring's bounds around the cutout and grows down on the same shape spring; the black shell fades in as the ring fades out, so no black disc sits over the cutout at the start.
- Collapse returns to the ring. Swipe up on the card or the ring dismisses the activity. Tap outside, header tap, long press and the stack list work as before.

### Setting

- One switch on the Islands settings page: "Camera ring", on by default. Off returns to the current pill everywhere. The switch also sits in the search results and the Advanced list stays folded.

### Tests

- `:app:testStandardDebugUnitTest`: 92 tests pass.
- Instrumentation on the Pixel 35 AVD: `IslandInteractionTest` (7 tests, including ring tap, notch, swipe-up dismiss and the no-cutout pill fallback) and `PolishRenderTest` (3 tests) pass.
- Both flavours build: `:app:assembleStandardDebug`, `:app:assembleAndroid17Debug`, `:app:assembleStandardPerformance` and `:app:assembleAndroid17Performance`.

### Screenshots

New in `docs/images/polish/` (light and dark): `ring-live.png`, `ring-progress.png`, `ring-stack.png`, `ring-expanded.png` and `no-cutout-pill.png`. The ring shots use a 28 dp simulated camera hole centred in the status band so the gap and the ring fit are visible. `compact.png` also shows the no-cutout pill fallback.

### Needs a real phone

- Ring fit on a real cutout shape: the AVD cutout bounding box is wider than its camera hole, so the ring is clamped to stay on screen. A real punch hole, pill or left/right cutout needs a check that the ring sits evenly around the camera.
- The real Material You accent colour from the user's wallpaper.
- Whether the ring reads well over a light wallpaper: the accent is a light Material You tone, so on a light background the ring is subtle (see `ring-live-light.png`).
- The ring-to-card grow and the ring fade on a real host, with the accessibility overlay and the system status bar on top.
- Frame times on a real GPU for the sweeping ring and the notch.

## 11. Gesture bar pass (2026-12-23)

### The style choice

- One short choice on the Islands settings page replaces the old "Camera ring" switch: "Island style", with "Gesture bar" (new default), "Camera ring" and "Pill". The page keeps four switches, the style control and the block list, so it stays short. The choice also shows in the search results.
- `IslandFeatureSet.islandStyle` stores the choice as `island_style`. Old builds stored only the camera ring switch: an explicit "off" becomes Pill, everything else reads the new default.
- Ring and pill code paths are unchanged. With the Pill style the island is the same top pill and card. With Camera ring and a top cutout the ring draws as before. The gesture bar style falls back to the pill when gesture navigation is off or the bar height cannot be read.

### The gesture bar

- Idle draws nothing: no pill, no shell. The phone's own gesture bar stays visible. The window stays touch-through.
- Live: the view reads the bottom navigation bar inset and draws a capsule where the system gesture bar sits. It is about 128 dp wide (108 to 144 dp range, clamped to the screen), 7 dp tall, capped at the ends, in the Material You accent with a soft layered glow.
- Timer, download and music fill the bar left to right as progress. Other activities draw a steady accent bar with a slow 2.4 s pulse.
- The handle is a 40 x 10 dp accent capsule centred 40 dp above the bar, with a 48 dp hit area that clears the bottom home/recents gesture zone. It fades in with the live activity and out with the last one. A small count badge sits at its right end when more than one activity is live.
- The bar is display only. The gesture bar window is bottom-anchored and only as large as the bar, handle and open card, so touches elsewhere fall through. Touches in the bar area are ignored by the view.

### Compact card

- Tap the handle: a black card grows up from the handle. It is 320 dp wide (or screen width minus 32 dp), sits just above the handle, has 28 dp corners and the same black shell.
- The card holds the same content as the expanded card in a smaller layout: leading app icon or artwork, title, status line, accent progress line, and a 48 dp control row. Music has previous, play/pause and next. Timer, download and other activities show their notification actions (pause, resume, cancel, stop and so on).
- While the card is open the gesture bar keeps its glow and progress. Tap outside, tap the card header or swipe down on the card closes it back to the bar and handle. Swipe up on the handle or badge expands the card; an up swipe on the open card does nothing. A side swipe cycles the stacked activities, and a tap in the stack list picks one. Swipes never dismiss an activity; dismissal comes from the notification's own action or swiping the notification away.
- Long press on the handle or the badge, or a tap on the badge, opens the stack list in the card. An activity that ends mid-open or mid-close, with or without a stack, settles to idle.
- The window is anchored to the bottom edge in this style. When its height changes, the shape springs shift by the same amount so the card and bar stay in place.

### Tests

- `:app:testStandardDebugUnitTest`: 92 tests pass.
- Instrumentation on the Pixel 35 AVD: `IslandInteractionTest` (9 tests, two new for the gesture bar: bar, handle, card controls for music and timer, swipe down close, swipe up dismiss, badge and long press stack, fallback to pill, end mid-open) and `PolishRenderTest` (3 tests, with the new gesture scenes) pass — 12 tests.
- All four builds pass: `:app:assembleStandardDebug`, `:app:assembleAndroid17Debug`, `:app:assembleStandardPerformance` and `:app:assembleAndroid17Performance`.

### Screenshots

New in `docs/images/polish/` (light and dark): `gesture-bar-live.png`, `gesture-bar-progress.png`, `gesture-bar-handle.png`, `gesture-bar-card.png`, `gesture-bar-timer-card.png` and `gesture-bar-stack.png`. Existing ring, pill and settings shots are regenerated for the three-style setting.

### Needs a real phone

- Bar placement on a real navigation bar: the AVD reports a 24 dp bottom inset, so the capsule is placed by that inset. A real phone may draw its own bar at a different height or offset. Check the glow sits exactly on the system bar.
- Whether the system draws its own gesture bar over our glow: some builds paint the bar above overlays.
- The real Material You accent colour from the user's wallpaper.
- Whether the handle sits clear of the home gesture on a real phone, and that swipe up for home and side swipes for back still work.
- The bottom-anchored window over apps: confirm touches beside the small window fall through and it does not block app content.
- The grow-from-handle card animation and the stack list on a real host with the accessibility overlay.

## 12. Gesture bar real-phone fix (2026-12-24)

Kavin tested the gesture bar style (`4bf9b18`) on a real phone. Nothing showed during a live activity: no glow on the bar and no handle above it. It had worked on the Pixel 35 AVD only.

### Cause

- The style needed both `navigation_mode == 2` and a measured navigation-bar inset greater than 0. An overlay window is fitted to the navigation bar, so its `WindowInsets` navigation-bar inset is consumed and delivered as 0. On a real phone with "gesture hint" off, the inset is 0 as well. The style therefore fell back to the pill silently.
- The gesture-bar tests only drove `IslandView` directly with a test inset. They never checked the real overlay window.
- With an overlay window (`TYPE_APPLICATION_OVERLAY`) the system draws the navigation bar above the window. A glow placed inside the navigation-bar area can sit behind it on real phones.
- Nothing started the overlay service when a notification arrived while Dynamic Droid was in the background and the service was not running.

### Fix

- Gesture navigation is now detected without requiring a measured inset: a reported gesture mode wins (`Settings.Secure "navigation_mode" == 2` or the framework `config_navBarInteractionMode == 2`). With inset 0 and gesture nav on, the style stays active at the standard gesture-bar height.
- A tall bottom inset (more than 30 dp) or an explicit button-navigation mode falls back to the pill. The fallback is logged once as `DDIsland: Island style gesture bar: button navigation detected; showing the pill instead`, and the pill draws at the top as before.
- The gesture-bar window is bottom-anchored and fitted above the navigation bar: `FLAG_LAYOUT_NO_LIMITS` is cleared and `fitInsetsTypes` is set to `navigationBars()` (the original fit types return for the pill and camera ring). The bar sits at the bottom of its own window, just above the system gesture bar, so it stays visible on phones that draw the navigation bar above overlays.
- The window height holds the bar, handle, card and padding (`IslandGestureBar.windowHeightPx`), and its width holds the card plus padding. Bar sizes stay at least 2 physical pixels at every density and fit scale; the bar width stays 108-128 dp (about a third of the screen, clamped to the window).
- `IslandNotificationListener` starts the foreground overlay service when a live notification (music, timer, download, hotspot, screen recording, stopwatch) arrives, the service is not running, overlay or accessibility access is granted, and the island switch is on. A failed background start is logged, not thrown.

### Tests

- New unit test `IslandGestureBarTest` (9 tests): gesture mode with inset 0, hint off, 3-button fallback, unknown mode with 0 inset, small and tall insets, bar width across densities, narrow windows, no sub-pixel bar, and window height/width math.
- New instrumentation tests in `IslandInteractionTest`: `gestureBarZeroInsetStaysActiveAndFitsItsWindow` (bar, handle and expanded card fit the real window math) and `gestureBarFallsBackToVisiblePillOnButtonNav` (fallback pill sits at the top and draws visible pixels). `DeviceCompatibilityTest` now checks the gesture-bar bounds when that style is active, so the real overlay window is covered in CI on gesture-navigation emulators.
- `:app:testStandardDebugUnitTest`: 101 tests pass.
- Checked on the Pixel 35 AVD with `TYPE_APPLICATION_OVERLAY`: the window is `gr=BOTTOM CENTER`, frame ends at the top of the navigation bar (`2337` on a `2400` px screen), and the glow, handle and card are visible above the system gesture hint.

### What to expect on a phone

- Idle: nothing from Dynamic Droid at the bottom. Only the phone's own gesture bar shows.
- Live activity (music, timer, call, download, charging, hotspot, recording, stopwatch): an accent glow capsule at the bottom just above the system gesture bar, with a handle 40 dp above it. Music, timer and downloads fill the bar as progress; other activities pulse. More than one activity adds a small count badge.
- Tap the handle or swipe up on it to open the 320 dp card above it. Tap outside, tap the card header or swipe down on the card to close. Side swipe cycles activities; swipes never dismiss. Long press the handle or badge to open the stack list.
- On a 3-button navigation phone the style uses the normal top pill instead, and logs why.
- If the phone still shows only the top pill, check the "Island style" setting is Gesture bar and check `adb logcat -s DDIsland` for the fallback line.

## 13. Faster response and app cleanup (2026-12-24)

Kavin approved the gesture bar style from `149d073` and asked for faster response times and a polish pass over the whole app. All work is on top of `149d073`. The gesture bar geometry, the three styles, the centre-only island rule and the solid black status area are unchanged.

### What changed

Response time:
- `IslandMotion`: shape spring response `0.42 s` → `0.30 s`, damping `0.74` → `0.78`; content gate delay `60 ms` → `25 ms`, fade `150 ms` → `110 ms`, content-in stiffness `320` → `420`.
- `IslandView`: bar fade and camera ring fade stiffness `260` → `520`, damping `0.8` → `0.82` (about 11 frames instead of 15). Touch-down now snaps the press spring in the same frame (`pressS.snap(0.94)` or `0.985` on the card) instead of easing toward it. Gesture bar music redraw drops from 16 ms to 50 ms (20 fps is smooth for the pulse and progress; timers still wake at the next second).
- `IslandView.show()`: the bar and camera ring targets now update before the intro early-return, and `widenIntro()` restores them. A live activity that arrived during the wake intro could leave the bar and handle invisible until a later show; it now fades in after the intro.
- `IslandView` draw: `drawTransport`, `drawStopButton` and `drawStackList` reuse the `hitRect` pool instead of allocating a `RectF` per frame.
- `IslandNotificationListener`: media callback coalesce delay `60 ms` → `12 ms`.
- `SystemSignals`: seeds `wasCharging` and the low-battery levels from the sticky battery broadcast at service start, so starting while already charging no longer shows a fake charging card.
- `SystemEvents`: the sleep-before-alarm poll runs only while a sleep island is shown. It no longer posts a 60 s timer while idle.
- `MainActivity`: launch flourish shortened from `1.2 s` hold + `320 ms` fade to `480 ms` hold + `220 ms` fade, with shorter logo/word/tagline timings.

App cleanup:
- `MainScreens`: removed dead controls from the Look page that do not affect rendering in the island (`look`, `motion`, pixel scenes, coloured bubbles, short compact, compact height slider, full width, phone corners, edge glow, glow-open-only, outline, camera fade). Kept idle pill, colours, size/placement, profiles, glass and dot music. Removed the duplicate `cricket_pill` switch from the More page behaviour card (it is on the Islands page). Deleted the unreachable old `AppearancePage`, `RulesPage`, `FitPage` and `FeaturesPage`.
- Deleted unused `StatusMonitor.kt`.

### Before / after (Pixel 35 AVD, same `IslandResponseTimingTest` steps)

| Step | Before | After |
| --- | --- | --- |
| Live start → glow/handle visible (view) | 282–284 ms | 208 ms |
| Bar fade-in frames | 15 | 11 |
| Touch-down press feedback, first frame | 1.0 → 0.9948 (0.5%) | 1.0 → 0.94 (same frame) |
| Tap handle → card fully visible | 433–513 ms | 378 ms |
| Tap outside → card gone | 262–288 ms | 200 ms |
| Swipe down → card gone | 263–264 ms | 201 ms |
| Activity end → gone | 279–282 ms | 200 ms |
| Card grow draw cost | avg 1.26–3.76 ms, p95 2.62–7.05 ms, one 62 ms spike | avg 1.53 ms, p95 14.1 ms, max 14.1 ms, 0 frames over 16 ms |
| Bar pulse / bar fill / stack list draw | avg 0.02–0.09 ms | avg 0.03 / 0.03 / 0.07 ms |
| Overlay service cold start | 38–157 ms | 27–151 ms |
| Cold post + service start → visible | failed (3000 ms timeout) | 1891–2112 ms |
| Service end → gone | 2662 ms (blocked by fake charging card) | 736–745 ms |
| Idle main queue | `SystemEvents$sleepTick` 51 s + Cricket tick | Cricket tick only |
| Tap Islands → page usable | 474–843 ms | 525 ms |
| `am start -W` TotalTime (software emulator) | 6507 ms | 6914–7075 ms (noise) |

Notes: the warm service post-to-glow step reads 882–1496 ms after the change because it now measures our posted activity (the baseline number was the fake charging card already on screen). A ringer-mode transient from the emulator also appears during that step. The launch splash is about 1.0 s shorter inside the app; `am start -W` stops at the first frame, so it does not show that gain.

### Tests

- `:app:testStandardDebugUnitTest`: passes, including new `IslandResponseTimingUnitTest` (shape spring ≤ 15 frames, content gate ≤ 150 ms, bar fade in/out ≤ 15 frames, press snap immediate).
- Instrumentation on the Pixel 35 AVD: `IslandResponseTimingTest` (3 tests), `IslandInteractionTest` (13 tests, two new: `gestureBarActivityArrivingDuringIntroShowsBarAndHandle` and `gestureBarTouchDownSnapsPressInSameFrame`), `PolishRenderTest` (3), `FeatureIslandRenderTest` (1) and `DeviceCompatibilityTest` (1) all pass (19 tests across the two runs).
- Screenshots: island rendering is unchanged (only animation timing and touch feedback), so `docs/images/polish/` keeps its existing island, ring and pill shots. The settings shot is refreshed in the working tree only, as before.

### Needs a real phone

- The new spring and fade timings on real hardware. The emulator is software-rendered, so card grow still shows a slower p95 (14 ms) than a phone will.
- Overlay service cold-start response on a real phone with the notification listener (the AVD path measures `IslandBus` + foreground start).
- The shorter launch flourish and page transitions on a real device.
- That the idle service shows no battery drain: the sleep poll is now gone, but only a real phone can confirm standby drain.
- Everything from section 12 (bar placement, real gesture bar overlay, handle vs home gesture).

## 14. Gesture bar real-phone bug fix (2026-12-26)

Kavin tested the gesture bar style on a real phone with gesture navigation. The bar kept spawning in, and it vanished when he scrolled up. The agreed gesture set is: swipe up on the handle to expand the card, swipe down on the open card to collapse it, side swipe left/right to cycle activities, and dismiss an activity only with a deliberate swipe-away or a button.

### Fixed by 1bb3d1f

- Gesture bar swipes are non-destructive: an up swipe expands, a down swipe collapses, a side swipe cycles, and no gesture calls `onDismiss`. `IslandGestureBar.swipe` owns the pure decision and unit tests cover all four outcomes.
- A swipe up on the handle drags the card up live before release.
- The wake intro guards are in `IslandView`; in gesture bar mode the bar fade follows only activity arrive/end, with no snap to zero and back.
- The bottom gesture bar window keeps bottom gravity during activity updates and absorb, and the card top is derived from the bottom anchor instead of snapping `topS` in `onSizeChanged`.
- `onApplyWindowInsets` no longer resets the detected navigation mode or calls `show()` / `onSettled()` on every inset change, so the keyboard and hidden system bars cannot restart the bar.
- `onSettled()` no longer flips `FLAG_NOT_TOUCHABLE` on its own; visibility sets the final flag once.

### Follow-up in this pass

- `widenIntro()` is also skipped in gesture bar mode (it was the one intro stage still running). All three intro entry points share `IslandGestureBar.introAllowed`. `barFade` follows only activity arrive/end.
- An explicit button navigation mode now wins over a small measured inset in `IslandGestureBar.isGestureNavigation`, so a keyboard or transient nav inset cannot flip a button-navigation phone to the gesture bar.
- The handle's 48 dp touch box is raised clear of the bottom 48 dp home/recents gesture zone. The handle sits 40 dp above the bar and the touch box extends upward from the handle, so the handle stays inside its target and tappable. The badge touch box follows the same clearance.
- Regression tests added: `IslandGestureBarTest.introIsSkippedInGestureBarMode`, `IslandGestureBarTest.navModeStaysStableAcrossInsetChanges`, `IslandGestureBarTest.handleTouchBoxClearsBottomGestureZone`; the instrumented gesture-bar test now checks the box clears the gesture zone, the handle is inside it, `widenIntro()` is a no-op in gesture bar mode, and `gestureNavDetected` survives repeated nav inset changes.
- `IslandResponseTimingTest` keeps the 3b36fed timings (shape response 0.30 s, content gate 25 + 110 ms, bar fade 520/0.82, press snap 760/0.62).

### Needs a real phone

- The raised handle and its touch box against the phone's actual home/recents gesture zone: swipe up for Home from the handle area, and check that the handle still opens the card.
- That the bar no longer blinks in on unlock or on scrolling, and that keyboard open/close does not restart it.
- A long up swipe on the open card, a down swipe to collapse, and a side swipe to cycle with two live activities.
- Dismissing through the notification's own action and swiping the notification away, since in-island swipes no longer dismiss.

---

## 15. Album cover identity for live activities (2026-12-26)

Kavin asked for the music pill to take on the album cover look, with function first. The island stays compact, centre-only, under the status bar, and pure black in the body.

### Album art path

- `IslandNotificationListener` reads the current media session and notification. It tries the session bitmap art, the session artwork URI (`ContentResolver.loadThumbnail` on Android 10+, then a plain stream), the notification large icon, then the display icon. It decodes the cover once for a track, crops it square, downscales it to a 96 px thumb, and keeps the last 8 thumbs in a per-track cache. Playback updates reuse the cached thumb; they do not decode or scale again.
- A failed lookup is not cached as checked. The next metadata or playback update tries again, so a session that starts late can still supply its cover.
- `ArtworkStyle` pulls three colours from the thumb (vibrant, light muted, dark variant), lifts or lowers them into a readable brightness window, and builds a 12 x 12 softened wash thumb once per track. The cache is keyed by the bitmap. Nothing in this path runs from `onDraw`.
- The strongest colour drives the gesture bar fill and glow, the round handle, the camera ring arc, the card progress bar and the pill waveform. On a track change the colour blends from the old track to the new track over a short spring.
- The gesture bar handle is now a 20 dp round disc that holds a 14.5 dp album thumb, or a small contrast dot when no cover exists. It sits 40 dp above the bar and keeps its 48 dp touch box clear of the bottom 48 dp gesture zone, as fixed in section 14.
- The blurred cover wash sits behind the expanded card header and the gesture-bar card header only. It fades to black at the header edge; the card body stays solid black.
- The pill shows the album thumb at the left and a small waveform in the artwork colour at the right. The music card shows the cover on the left, title and artist, the artwork-coloured progress bar and three 48 dp transport controls.
- No artwork: the music tile uses the app icon on a tinted tile, then a small music note on a tinted tile if the app has no icon. The tint falls back from the cover, to the app icon colour, to the Material You accent. There is never an empty placeholder.

### Real-phone cause and fix (2026-12-27)

Kavin saw no cover, thumb or cover colour on his phone while the emulator showed them. The cause was in the listener, not the drawing code. It marked a track as artwork-checked before a decode succeeded. A real player often posts its notification before the session metadata is ready, and a real cover URL can refuse a plain stream read. The miss was then cached under the same track key, so every later update skipped the decode. The view correctly fell back to the app icon and the Material You accent, which is what Kavin saw.

The fix tries all real sources in order: session bitmap art, session artwork URI through `loadThumbnail` then stream, notification large icon, then display icon. A miss retries on the next update. The listener also watches active media sessions, so a controller that appears after the notification is attached. The per-track thumb cache and the bitmap-keyed colour cache stay. `ArtworkSourcesTest` locks the source order and the art, icon, accent fallbacks.

### Quiet activity identity

The same leading icon grid and soft header wash now cover the other frequent activities, each with one stable tint:

| Activity | Tint | Leading icon |
| --- | --- | --- |
| Timer countdown | amber | clock |
| Stopwatch | blue | clock |
| Download progress | blue | download arrow |
| Charging | green | bolt |
| Hotspot | teal | broadcast |
| Screen recording | red | record dot |

The tint is used on the small leading tile, the header wash, progress bars and rings. Title, status text and body copy stay white or grey, so the identity is quiet and uncluttered. Calls, messages and the remaining modes keep their existing layout.

### Camera ring and gesture bar

- The camera ring arc and notch use the activity colour (the album cover colour for music). A thin dark backing stroke sits under the arc so it stays readable on light wallpapers as well as dark ones.
- The gesture bar uses the same colour for its glow, track and fill, and the round handle carries the album thumb. The gesture rules from section 14 are unchanged: up expands, down collapses, side cycles, no swipe dismisses, and dismiss comes only from a notification action or swipe-away.

### Response timings

`IslandMotion` timings are unchanged and `IslandResponseTimingTest` still passes with the 3b36fed values (shape 0.30 s, content gate 25 + 110 ms, bar fade 520 / 0.82, press snap 760 / 0.62). On the Pixel 35 AVD (API 35, x86_64, swiftshader):

| Response step | Result |
| --- | --- |
| Live start to glow/handle visible | 211 ms |
| Bar fade-in | 11 frames, avg 0.11 ms, p95 0.14 ms |
| Touch-down press feedback | first frame 1.0 to 0.94 |
| Tap handle to card fully visible | 382 ms |
| Tap outside to card gone | 207 ms |
| Swipe down to card gone | 208 ms |
| Activity end to gone | 212 ms |
| Bar pulse / bar fill / stack list draw | avg 0.03 / 0.03 / 0.09 ms |

`IslandFrameTimingTest` on the same AVD:

| Phase | Frames | avg | p95 | max |
| --- | --- | --- | --- | --- |
| Compact draw | 30 | 0.06 ms | 0.15 ms | 0.43 ms |
| Expand morph | 28 | 0.98 ms | 1.57 ms | 10.22 ms |
| Expanded draw | 30 | 0.30 ms | 0.91 ms | 1.99 ms |
| Collapse morph | 28 | 0.19 ms | 0.26 ms | 0.35 ms |
| Swap cross-fade | 24 | 0.26 ms | 0.33 ms | 0.35 ms |

### Tests

- `:app:testStandardDebugUnitTest`: 117 tests pass, including 4 new `IslandIdentityTest` tests for fallback order, the six quiet tints, and the readable contrast window.
- `IslandInteractionTest.musicArtworkColoursBarHandleRingAndCrossfadesOnTrackChange`: checks colour extraction caching, the 12 px wash thumb, the artwork colour on the live bar, the handle touch box clearance, the track-change colour blend, the no-art fallback, and the timer tint.
- `IslandInteractionTest`, `IslandFrameTimingTest` and `IslandResponseTimingTest`: 19 tests pass on the Pixel 35 AVD.
- `PolishRenderTest`: 3 tests pass. The render scenes now use a 96 px album cover and include no-cover, stopwatch, hotspot and recording cards.
- `bash android/tests/run.sh`: pass.

### Screenshots

Refreshed in `docs/images/polish/` (dark and light): `compact`, `no-cutout-pill`, `one-card-plus-one`, `three-activity-stack`, `ring-live`, `ring-progress`, `ring-stack`, `ring-expanded`, `gesture-bar-live`, `gesture-bar-progress`, `gesture-bar-handle`, `gesture-bar-card`, `gesture-bar-timer-card`, `gesture-bar-stack`, `expanded-music`, `expanded-timer`, `expanded-call`, `expanded-download`, `expanded-charging` and `stack-list`.

New in `docs/images/polish/` (dark and light): `expanded-music-no-art`, `expanded-stopwatch`, `expanded-hotspot` and `expanded-recording`.

### Needs a real phone

- Real media sessions from Spotify, YouTube Music and other players: check that artwork arrives as a bitmap, URI or notification large icon and that the 96 px thumb is sharp enough at 40 dp and 44 dp. If a cover is still missing, the logcat tag `DDIsland` prints `art track=... source=found|none` with the URI and whether a large icon exists.
- The artwork colours on real light and dark wallpapers, especially very dark covers and white covers, and the camera ring arc contrast around the real cutout.
- Long titles and artist names, and a track change while the bar or card stays open (colour cross-fade plus content cross-fade).
- The round handle and its touch box against the phone's real home/recents gesture zone, with a thumb and with two stacked activities.
- Battery and frame behaviour over a long music session, since colour extraction runs once per track on the main thread.

## 16. Gesture bar real-phone reliability (2026-12-28)

Report from a real phone on `10aa94b`: with the gesture bar style chosen, about half the time a live
activity never showed the bar, and when it did the bar appeared and disappeared as if glitching.

### Root causes

1. **A notification refresh was treated as an activity end.** Music players and timers refresh a
   live notification by cancelling it and posting it again (often with a new notification id).
   `onNotificationRemoved` removed the activity from `ongoing` at once, so `render()` had nothing to
   show: `barFade` fell to 0 and the bar faded out. The re-post a few milliseconds later faded it
   back in. That is the "comes and goes" flicker.
2. **The app cooldown then kept the refreshed card away.** The removal wrote `lastEnded[package]`,
   and the re-post arrived as a new key, so `IslandFilterRules` applied the 60-second `COOLDOWN`
   (on by default). The activity stayed invisible for up to a minute: the "it does not show up" half.
   This also explains why the same player worked one time and not the next.
3. **The bottom window decided "fullscreen" from the status bar.** The gesture bar window is
   bottom-anchored and fits only the navigation bar. `onApplyWindowInsets` still read
   `isVisible(statusBars)` and reported fullscreen, so a video, a game, or a relayout could make
   `render()` conceal the island. A conceal report that stood then cleared and stood again is a
   second flicker path, and a standing `fullscreen = true` hid the bar for the whole activity.
4. **The navigation mode was cached from a guess.** The first `gestureBarActive()` call ran before the
   window had any insets, so the measurement fell back to the `navigation_bar_height` dimension. On
   phones where that dimension is 48 dp in gesture mode the guess said "three-button navigation",
   was cached, and the chosen bar style silently drew the top pill instead for the whole session.
5. **The notification listener was never rebound.** Android unbinds a notification listener in the
   background. Nothing called `requestRebind`, so after the unbind no notification reached the
   island until the app was opened again or the phone rebooted.

### Fix

- `IslandEndGrace` (`IslandSteadiness.kt`): a removed card stays up for `REPOST_GRACE_MS` = 1.5 s.
  A post with the same key, or with the same app and kind of activity, revives it: the card never
  ends, so it never blinks and `lastEnded` is never written, so the cooldown never eats it. The
  service ends the card only when no re-post arrives in the window.
- `IslandOverlayService.render()`: a fullscreen app can no longer conceal the island in gesture bar
  style (`fullscreen && !view.gestureBarActive()`).
- `IslandView.onApplyWindowInsets()`: near the status bar is not where the bottom bar lives, so the
  gesture bar reports `fullscreen = false` instead of reading the status bar, and clears a report
  left over from the pill style.
- `IslandView`: the navigation mode is read once per view, `gestureNavDetected` is kept only when a
  readable system mode or a real measured bottom inset supports it, and the dimension is only a
  first-frame guess.
- `IslandNotificationListener.onListenerDisconnected()`: asks the system for the listener again
  after 2 s, but only while the user still has notification access switched on.

### Tests

- `IslandSteadinessTest` (7 tests, JVM): grace window, re-post with the same key, re-post with a
  new id, a different kind of activity from the same app, a different app, a second hold, `clear`.
- `IslandInteractionTest.gestureBarIgnoresHiddenStatusBarInsets`: with music live and the bar on,
  a hidden status bar plus a relayout must not fade the bar and must not report fullscreen.
- `IslandGestureBarTest` and `IslandResponseTimingTest` are unchanged: no volume UI came back, the
  album artwork path and the swipe set are untouched.

### Needs a real phone

- Play music from a player that refreshes its notification often (Spotify, YouTube Music, Poweramp)
  and leave the screen on the home screen: the bar and handle must stay up for the whole track, with
  no blink at track changes or pause/resume.
- Start a timer and let it run past several of its own notification updates.
- Open a fullscreen video, then come back: the bar must stay.
- Lock and unlock the phone: the bar returns once and stays.
- Logcat tag `DDIsland` prints nothing for this path on purpose; the bar either stays or it does not.

## 17. Activity pills that show real controls (2026-12-28)

Before this pass most cards showed a name and a status line. The call card was the worst: it
said who was calling but had no speaker, mute or end, and the notification listener never told
the card whether a call was ringing, dialing or connected. This section lists what every pill
shows and can do now.

### The call card
- **Header:** caller photo or app tile, the name, the live status line and the app name.
  Status is `Incoming call`, `Calling…`, `Connected · 1:04` (the duration keeps ticking from the
  notification's own chronometer), so the same card serves all three states.
- **Incoming:** decline (red) and answer (green). Both fire the notification's own actions, which
  is what the dialer publishes for CallStyle. If a dialer publishes no answer action, the card
  says "Incoming call · answer in <app>" and never draws a dead button.
- **Connected:** speaker, mute and end, 52 dp circles with 48 dp minimum touch.
  * Speaker is quiet until it is on, then lit white.
  * Mute is quiet until it is on, then red with a slash through the microphone.
  * End is red with the phone-down glyph and fires the dialer's own Hang up action.
- **Compact pill:** the name plus `Incoming`, `Calling…` or the running duration.
- **How the buttons work:** where the notification publishes `Speaker`, `Mute`/`Unmute`,
  `Answer`, `Decline` or `Hang up`, the island taps that action, so the dialer's own UI stays in
  step. Speaker and mute can also be driven straight through `AudioManager`: the island sets the
  real communication device (speaker or earpiece) and the real microphone mute with the normal
  `MODIFY_AUDIO_SETTINGS` permission, and only offers those buttons while the phone is really in
  `MODE_IN_CALL` or `MODE_IN_COMMUNICATION`. Nothing is faked: with no call audio and no dialer
  action the buttons are absent.
- **What Android does not allow without a role:** ending another app's call from code needs the
  app to be the default dialer (or `ANSWER_PHONE_CALLS` plus the default-dialer role); the island
  therefore never calls Telecom itself. Answering from a notification works for CallStyle
  notifications; on phones whose dialer does not publish answer/decline, the island opens the
  call screen instead. Mute and route changes can be refused by a phone that keeps them inside
  its in-call UI; the button then has no visible effect and the permission/role note above is the
  reason. The app never asks to become the default dialer.

### The other pills
- **Music:** artwork, title, artist, app, elapsed/total bar and 48 dp previous, play/pause, next.
  Play/pause flips at once for feedback; seek works on the bar; the artwork effect is unchanged.
- **Timer / stopwatch:** ring plus rolling digits, and the notification's pause/resume, +1 min
  and cancel actions as buttons. Cancel is tinted red now.
- **Download:** file name, percent and the app, the progress bar and cancel (red).
- **Charging:** bolt tile, percent, battery drawing and the platform's time-to-full.
- **Recording / voice memo:** red dot, title, running clock, live level meter and a red stop
  button, drawn only when the notification really supplies Stop/End/Finish.
- **Navigation:** turn arrow, the next manoeuvre, distance and ETA line, plus any actions the
  maps app publishes.
- **Alarm:** big time, Snooze and Dismiss; destructive labels are red.
- **Live (ride, order, score, flight, hotspot):** short value, detail line, the scoreboard when
  two teams are present, and the app's own actions.
- **System notices (event, torch, device, ringer, sleep, home):** icon, one fact and a bar where
  progress exists; the home card keeps its four quick buttons.

### Tests and limits
- `CallControlsTest` (6 JVM tests) pins the label-to-button map, the "Unmute means muted" rule,
  the status strings, which buttons each state may show, and that audio buttons never appear for
  a ringing call or outside call audio.
- Everything above was compiled and unit-tested locally. The call buttons were not tried on a
  real SIM call in this pass; Kavin should check speaker, mute and end on his phone (see below).

## 18. The bar must never move in from the corner (2026-12-28)

Report from a real phone on `e1a3f3d`: after a card is compacted back to the pill, about three
seconds later the whole overlay seemed to slide in from the left-top corner of the screen.

### Root cause

The island drawing never jumps. The **window** did. Android 12 and later animate a window whose
frame moves: `WindowState.handleWindowMovedIfNeeded()` calls `canPlayMoveAnimation()` and then
`startMoveAnimation(left, top)` in `frameworks/base`. An overlay window is re-laid out after every
card animation settles (`onSettled()` shrinks the window back to the pill size), and it is removed
and added again when the accessibility host or the configuration changes. The platform then slides
the new frame from the last frame it had. On a real phone that last frame is the window origin at
the top-left, so the whole bar travels in from the corner. The gap matches the delayed work after
a collapse (the settle, then the next notification update), which is why it looked like a 3-second
timer.

### Fix

`IslandWindowMotion` turns that platform animation off for the island window:

- `windowAnimations = 0`, so a re-attached window never plays an enter animation.
- API 34+: `WindowManager.LayoutParams.setCanPlayMoveAnimation(false)`.
- API 26-33: the same switch through the hidden AOSP private flag
  `PRIVATE_FLAG_NO_MOVE_ANIMATION (0x40)`, set by reflection and ignored on failure.

It is applied when the window is created and again in `applyGestureWindowMode()`, which every
relayout path calls (`render()` via `growWindow()`, `onSettled()`, `onDragSpace()`). The island's
own springs stay the only visible movement: swipe up still expands, swipe down on the card still
collapses, side swipe still cycles, and the gesture bar keeps its bottom anchor and steady look.

### Tests

- `IslandWindowMotionTest` (JVM): the public switch starts at Android 14, and the private flag is
  the AOSP `0x40` value.
- `IslandWindowMotionTest` (instrumented): real `WindowManager.LayoutParams` end up with
  `windowAnimations == 0` and the no-move switch set, and it stays set after a later resize.

### Needs a real phone

- Collapse a card and watch the pill for ten seconds: it must stay in place, with no slide from a
  corner. Check the pill, the camera ring and the gesture bar.
- Rotate the phone and unlock it, then collapse a card again: the window is rebuilt in those paths.

## 19. The keyboard under the bar keeps its keys (2026-12-28)

**What Kavin saw:** after compacting the pill, the bottom part of the keyboard stopped
answering. Keys at the bottom of the keyboard did nothing.

**Cause:** the gesture bar lives in its own small window at the bottom centre. The window is
about 160 dp wide and 143 dp tall when the bar is compact, but only the handle (and the +N
badge) draw anything. A window takes every touch inside its frame, drawn or not, so a 160 dp
block of empty window sat over the keyboard's bottom rows. The island runs as an accessibility
overlay, which is drawn above the keyboard, so the keyboard's own touches never arrived.

**Fix, two layers:**

1. **A real touchable region.** `IslandView.fillTouchableRegion` unions only the handle and the
   badge while the bar is compact; the open card keeps its whole window. `IslandTouchRegion`
   publishes that region with `AttachedSurfaceControl.setTouchableRegion` (public on Android 13,
   reflective from Android 10, skipped on older phones). Every other part of the bar window now
   passes touches to the app and the keyboard below.
2. **Keyboard pass-through.** `IslandAccessibilityService` reports input-method windows
   (`flagRetrieveInteractiveWindows` was already on). While the keyboard shows, the bar window is
   `FLAG_NOT_TOUCHABLE`. The top pill is never affected: it cannot reach the keyboard.

`IslandTouchPolicy.takesTouches` now takes a `keyboard` flag, and the service uses one helper for
both `render()` and `onSettled()`, so the window flags can no longer disagree.

**Tests:** JVM `IslandTouchPolicyTest` (keyboard over the bar gets every touch) and
`IslandTouchRegionTest` (region available from Android 10). Instrumented
`IslandInteractionTest.compactBarTakesTouchesOnlyOnItsHandleNotOverTheKeyboard`: the handle is
inside the region, the bar's bottom gap (over the keyboard) and the empty space above the handle
are outside it, the swipe-up still expands, and an open card keeps the whole window.

## 20. The style switch keeps the live card and its window (2026-12-28)

**What Kavin saw:** while a live activity showed, switching the island style (pill, gesture bar,
camera ring) made the current activity stop showing.

**Cause:** gravity, inset fitting, flags, window type and size all follow the style, but a style
change only re-read the features and pushed the new values into the window that was added for the
old style. The new style therefore had to draw in a window made for another style, and the live
card did not show the way it does when the style is set before the window exists.

**Fix:** `IslandStyleSwitch.needsNewWindow` decides when a style change must rebuild the window.
`IslandOverlayService` then takes the window down and adds it again for the new style
(`reattach(playIntro = false)`), which also stops the wake intro from playing on the switch, and
`render()` puts the same live activity back with its card, controls, album art and times. Other
settings changes still only re-read the features.

**Tests:** JVM `IslandStyleSwitchTest` (only a real style change rebuilds the window). Instrumented
`IslandStyleSwitchTest` draws the view through pill -> camera ring -> gesture bar -> pill and checks
that the same activity stays and that the island paints pixels in every style.

## 21. The gesture bar carries the activity, with no dot above it (2026-12-29)

**What Kavin asked:** "won't it be better instead of having that small circle/dot above the
gesture bar we keep everything on the gesture bar itself?" and "don't make the touch area too big
and it should still function like a normal gesture bar under".

**What changed:**

- The 20 dp round handle above the bar is gone. The bar itself now carries the activity: the
  album art (or the app icon, or a small contrast dot) sits in its left cap, the progress fills it
  in the activity colour, and the glow sits just behind its own shape. The bar is 16 dp tall so
  the art and the progress both fit inside it. The +N stack count shows at its right end.
- The open card grows straight out of the bar: `gestureCardBottom()` is the bar's top edge minus
  `CARD_GAP_DP`, so nothing sits between the bar and the card.
- The touch area got smaller, not bigger. `IslandGestureBar.barTouchBox` builds one box around the
  bar: the bar's width plus 8 dp at each end, and 26 dp tall. Before, the handle and the +N badge
  each had a 48 dp box. The bar window's touchable region is that one box while compact, so the
  keyboard, the app below and Android's own gesture area keep their touches.
- Android's gesture navigation is untouched. The window still fits the navigation-bar inset and
  keeps its bottom anchor, so the system pill keeps drawing under the island bar. The island never
  draws over the bottom edge and never covers the pill. Swiping up for Home, from the edges for
  Back and up-and-hold for Recents stay system gestures: the island's box is small and the system
  still owns swipes that start in its gesture zone.
- The gesture rules are the same: tap the bar to open the card, tap it again (or swipe down on the
  card) to collapse, swipe up on the bar to expand, swipe sideways to cycle, and a long press opens
  the stack list. No swipe dismisses an activity. `barFade` still drives the steady fade, so the
  bar does not flicker, and `IslandStyleSwitch` still rebuilds the window on a style change.

**Tests:** JVM `IslandGestureBarTest.barTouchBoxStaysSmallAndHoldsTheBar`,
`barTouchBoxStaysInsideAShortWindow`, `barArtFitsInsideTheBar` and `windowHoldsBarAndCard`.
Instrumented `IslandInteractionTest.compactBarTakesTouchesOnlyOnTheBarNotOverTheKeyboard` checks
that the region holds the bar, is at most 27 dp tall, and lets the space above and beside the bar
through, and that a swipe up on the bar still expands. The stack list is opened with a long press
on the bar now, because the separate badge is gone.

**What Kavin should check on his phone:** one bar and nothing above it; the album art and colour
on the bar; taps and swipes on the bar; Home, Back and Recents still work; the keyboard keeps its
keys; and the bar stays steady during a track.

## 22. A tap-friendly, clearer bar that stays off the lock screen (2026-12-29)

**What Kavin found on his phone:** "few things its a little hard to click os see what u can do and
also make sure it doesnt show on the lock screen or when phone is turned off cus it does rn".

**Why it was hard to tap:** the bar's tap box was only 26 dp tall, centred on a 16 dp bar, so a
normal thumb missed it. The box is now 44 dp tall and 12 dp wider at each end. It grows upward
into the empty space above the compact bar, so it never covers more of the app below and never
grows into a large block. The window still publishes only this box as touchable, and the whole
window still lets touches through when the keyboard is up. The bar's own gestures are unchanged:
tap opens the card, swipe up expands, swipe down collapses, sideways cycles, a long press opens
the stack list.

**Why it was hard to see:** the bar was thin and its fill was faint. The bar is now 20 dp tall, the
art fills it, and a 1 dp white ring around the art separates it from the colour behind it. The
track is a stronger tint, the whole bar carries a solid tint, the progress part is a brighter
tint of the same colour, and a hairline rim (white on dark tints, black on light tints) defines
the capsule on any wallpaper. The +N count is larger. Everything still sits on the bar: nothing
draws above it, and `CARD_GAP_DP` still puts the open card straight on the bar's top edge.

**Why it showed on the lock screen:** the bar only hid through the conceal spring, and that spring
was driven by `KeyguardManager.isKeyguardLocked` alone. Screen-off skipped it completely for the
bottom style (`hideForIntro` returns early for the gesture bar), so the bar stayed drawn under the
lock screen. Now:

- `IslandScreenState.hidesForLock(keyguardLocked, screenInteractive)` is the one rule: the island
  hides when the keyguard shows, even with the screen on, and when the screen is off.
- Every `render()` reads it and calls `IslandView.setScreenHidden`. That call snaps the conceal
  spring and the bar/ring fades to 0 at once, with no fade, so no frame can be seen over the
  lock screen. The view also refuses to draw and publishes an empty touchable region while hidden.
- `ACTION_SCREEN_OFF` now renders, so the hiding is immediate. `ACTION_SCREEN_ON` and
  `ACTION_USER_PRESENT` render too, so the bar comes back only when the phone is unlocked; the
  existing keyguard poll and the existing wake intro still run on the unlock path.

**Tests:** JVM `IslandScreenStateTest` (lock, screen off, both, clear) and
`IslandGestureBarTest.barTouchBoxStaysSmallAndHoldsTheBar` (44 dp box, a tap 6 dp above the bar
lands, a tap 30 dp above passes through). Instrumented
`IslandInteractionTest.gestureBarHidesOnTheLockScreenAndReturnsOnUnlock` checks that hiding drops
every painted pixel, empties the touch region, and that the bar and its activity return on unlock;
`compactBarForgivesASlightlyMissedTap` checks the deeper tap box in the published region.

**What Kavin should check on his phone:** tap the bar with a thumb, slightly high; read the art and
the progress; lock the phone with music playing; turn the screen off and on; unlock and see the bar
come back; and check that Home, Back and Recents still work under the bar.

## 23. Liquid motion (iOS-like open, close and swap)

Kavin asked for iOS-like motion: expanding should feel like a liquid. The shape should stretch and
settle, the content should flow in after it, and nothing should snap.

**The spring.** One shape clock still drives quiet, expanded, open and close
(`shapeSprings`), so the card and the pill it falls back to stay the same object. Only the
direction changes, and the numbers live in `IslandLiquid`:

- Open: `spring(response: 0.36 s, bounce: 0.22)` (damping ratio 0.78, about 2% overshoot).
- Close: `spring(response: 0.26 s, bounce: 0.02)` (damping ratio 0.98, flat, quicker).
- Rest: the old calm spring (`SHAPE_RESPONSE_S` 0.30 s, ratio 0.78) is restored at settle.
- All of them are the exact Apple spring model in `Spring` (WWDC23 `Animate with springs`), so
  the same move looks the same at 60, 90 and 120 Hz.

`show()` picks the direction by comparing the new target area with the old one, so a tap that
reverses mid-flight keeps its momentum and never stops dead.

**The shell stretches.** `IslandView.drawShell` draws the black shell with a small squash taken
from the shape's own speed: `IslandLiquid.squash` returns a fraction of the size (at most 4%)
that is positive when the shell widens faster than it grows and negative the other way. The
corners trail the change (`IslandLiquid.cornerRadius`): a growing shell keeps squarer corners for
one beat, a shrinking one rounds out first. Both die to zero at rest, so a resting card is drawn
with a plain round rect, the cheapest path. The shell is drawn with one reused `Path` and one
reused `FloatArray` for the radii: no per-frame allocation, no blur, no extra layers.

**The gesture bar pulls its card open.** While the card opens from the gesture bar, a neck joins
the card's bottom edge to the bar (`IslandLiquid.bridge`, zero when closed and when fully open,
widest at the middle of the pull). The two shapes read as one drop that pinches off, and the
settled card keeps its usual small gap. The card's radius springs out of the bar's own radius,
and the card's bottom stays on the bar, so the card is pulled up out of the bar, not slid in.

**Content trails the shape.** The content gate (`contentGateAlpha`) is now eased at both ends
(`IslandLiquid.ease`, smoothstep) instead of linear, and it still runs after
`CONTENT_IN_DELAY_MS`. Expanded content still rises and scales in with the expanded alpha, and
the secondary row still trails the header (`stagger`). A card never pops in, and content fades
out first on collapse because the gate uses the faster out spring (`CONTENT_OUT_K`).

**Album art crossfade.** A new cover on the same activity (next track) now cross-fades: the old
bitmap is drawn under the new one with `artFade` (`Spring(1f, 300, 0.9)`), in the expanded card,
the compact pill, the gesture bar and the camera ring (all through `drawArtwork` and
`drawGestureBarArt`). `drawImage` already skips a recycled bitmap, so holding the old cover for
the 0.2 s of the fade is safe. The colour cross-fade (`tintMix`) is unchanged.

**Side swipe and new activity.** The carry between activities (`cycleS`) and the swapped
activity's flight into its new circle (`outgoingS`) already run on the same exact spring clock,
and the pill's own arrival uses the intro springs. They are unchanged, so the no-flicker fix
(`526e078`) and the no-dot gesture bar (`2364b00`) stay as they are.

**Touch and controls.** No spring change touches hit testing. Button hit rects are captured
during the draw, the gesture bar's touch region still publishes only its 44 dp box while compact
and the whole window while open, and `fillTouchableRegion` still returns an empty region while
hidden (lock screen and screen off, `20bdc9f`). The style switch still builds a new window
(`e75ab1d`).

**Tests.**
- JVM `IslandLiquidTest`: open overshoots 0.5-4% and settles inside 40 frames; close lands flat
  and settles sooner than open; squash is zero at rest, bounded to `MAX_SQUASH`, scale free and
  safe with NaN or infinity; corners stay inside half the height; the bridge is zero at both ends
  and 1 at the middle; the ease rises monotonically and is flat at both ends.
- Instrumented `IslandInteractionTest.liquidExpandReachesTheFullCardAndTakesTapsStraightAway`:
  the shell is between pill and card height a few frames into the open, the card lands on its
  full height and stays centred, a control tapped straight after an expand fires, and the card
  still lands on its full height after that tap.
- Instrumented `musicArtworkColoursBarHandleRingAndCrossfadesOnTrackChange` now also checks that
  the old cover is held and the new one is fading in on a track change.
- Timing checks (`IslandFrameTimingTest`, `IslandPerfTest`, `IslandResponseTimingTest`) still
  run: the shell adds one path and a few multiplies only while moving.

**What Kavin should check on his phone:** open a music or timer card from every style (PILL,
GESTURE_BAR, CAMERA_RING); watch the card come out of the bar and settle; tap a button straight
after opening; close it with a tap outside or a swipe; change tracks and watch the cover fade;
swipe sideways between two activities; lock and unlock; turn the screen off; and check that
Home/Back/Recents still work over the bar.

## 24. Quiet pills, a bigger bar, a wider card, and Android 16 surface cues

Sources: the user's `ui-research.md` notes (Aceternity UI fluid notch, liquid glass, gooey
input, floating dock) plus Android 16's own Surface / Material 3 Expressive motion notes
(spatial springs for size, effects springs for fade, progress-centric notifications).

**Noisy pills are filtered at the source.** `IslandQuiet` (pure, JVM tested) names the chatter:
ringer and silent changes, every `EVENT` notice (Wi-Fi on and off, unplugged, airplane, USB,
brightness, unlock, alarm set, paid), connected devices (`DEVICE`, `CONNECT`, `AIRPODS`, `WATCH`,
`CAR`, `CAST`, `STANDBY`, `UNLOCK`). `IslandBus.post` and `IslandOverlayService.onActivity` both
ask it first, so a source cannot bring one back. Music, calls, timers, downloads, charging,
screen and voice recording, navigation, alarms, messages and app live cards all pass.

**Bigger bar.** The drawn bar is 24 dp tall (was 20) and 116-140 dp wide, with its hairline rim
kept. The tap box is still one 44 dp thumb target that grows upward, so Android's own Home,
Back and Recents swipes from the bottom edge are untouched.

**Wider card.** The gesture bar card grows from 320 dp to 372 dp (clamped to 32 dp inside the
screen). The pill style's expanded card is 380 dp with an 8 dp side margin instead of 371 with
10. Both keep a margin on every phone, so the card reads as a card and never as a band.

**Native surface cues taken from the research notes.**
- *Rim highlight, tinted glass:* `drawShellRim` adds a fixed one pixel white rim at 18% and a
  6% wash of the activity colour inside the shell. Fixed values only, so the edge cannot flicker.
- *Dock-style squish:* a pressed control shrinks 1.5 dp into its own capsule while the hit rect
  stays the full button, so the squish never slows a tap.
- *Progress track with steps and an end state:* `drawCardBar` (downloads, charging, timers,
  journeys) draws quarter ticks on the unfilled part and lands a round "done" cap with a bar
  through it at 100%, the shape Android 16 uses for progress-centric notifications.
- *Gooey stretch and neck:* already in place from section 23 (speed-driven squash, bridge neck).

**Tests.**
- JVM `IslandQuietTest`: ringer, silent, Wi-Fi and connected devices are dropped; music, timer,
  call, download, charging, recording, navigation, alarm and live cards pass.
- Instrumented `IslandQuietFilterTest`: posting a ringer, a Wi-Fi event and a silent ping through
  `IslandBus` shows nothing; music and timer still arrive.
- JVM `IslandGestureBarTest.theBarIsBigEnoughToSeeAndTheCardIsWide`: bar at least 20 dp tall and
  112 dp wide, card at least 360 dp, tap box still 44 dp.
- Instrumented `gestureBarShowsBarHandleCardAndControls` now checks the card is 340-373 dp wide
  and keeps a margin at both sides.

**What Kavin should check on his phone:** the bar is clearly visible over a busy wallpaper and
easy to hit without moving the thumb far; the card feels wide; Home/Back/Recents still swipe
from the bottom edge; ringer/silent, Wi-Fi and earbud pills stay off the island while music,
timer, download and charging still show; and a download or a charge finishes with the round end
cap on its bar.

## 25. Live Activities: order, ride and parcel tracking

The island now reads Android's own order and delivery notifications, the way iPhone apps run
Live Activities. No third-party service, account, network call or app SDK is added.

**One rule, no brand list needed.** `OrderTracking` is a pure mapper. Any ongoing or promoted
notification that carries Android 16 progress points, or reads like an order (order, delivery,
out for delivery, on the way, arriving, rider, driver, parcel, shipment, trip, ride, ETA,
preparing, placed...), becomes an order card. `deliveryHints` is only an optional list of known
delivery and ride apps; an unknown app with the same words works the same way. Browser and store
downloads that say "download" or "order" stay downloads. Chats, syncs and generic ongoing posts
stay in the shade.

**Android 16 data first.** `IslandNotificationListener` copies `Notification.ProgressStyle` from
the notification extras (`android.progressPoints`, `android.progressSegments`, progress and max,
styled-by-progress) into `ProgressStyleData`. With two or more points the points map straight to
the steps (up to four: Placed, Preparing, On the way, Arriving), and the current step is the last
point the progress has passed. On older Android the card falls back to the notification's
progress numbers, title, text and subtext: step words pick the step, minutes ("12 min") or a
clock time ("7:45 PM") become the ETA, and the app's short critical text (when it has one) wins.

**Order activity on the island.** New `IslandMode.ORDER`, kept by `IslandQuiet` and controlled by
the existing "live updates" switch. `IslandStack.rank` puts a call first, then an order, then
music, timer, download and the rest, so with music live the order takes the pill and music stays
one tap away in the stack (`+N` list and cycle). The compact pill shows the app icon, the order
title, the ETA or current step, and fills the gesture bar with the order track; the camera ring
shows the same track as an arc. The expanded card (pill and gesture bar styles) shows the app
icon, title, ETA in the accent colour, status line, the progress track with step marks and the
100% end cap, the step names with the current one highlighted, and up to three buttons from the
notification's own actions (pressed with the existing squish). Tapping the card body opens the
source app with the notification's content intent. Nothing is allocated per frame: the step list
is built once per notification update.

**Tests.**
- JVM `OrderTrackingTest`: Android 16 progress points map to steps; plain-text ETA and step
  derivation (placed, preparing, out for delivery, arriving, delivered, ride); generic apps
  without the hint list; downloads, chats and syncs stay out; `IslandQuiet` keeps orders and drops
  ringer/Wi-Fi/silent; `IslandStack` puts an order above music and keeps music in the stack.
- Instrumented `IslandOrderActivityTest`: an order reaches `IslandBus` while ringer, Wi-Fi and
  silent stay dropped; the pill shows and expands; the card draws with steps; the notification
  action fires its action intent; the card body fires the content intent; the gesture bar shows
  the order track and opens the same card.

**What Kavin should check on his phone:** with Swiggy/Zomato/Blinkit/Zepto (food and groceries),
Uber/Rapido/Ola (rides) or Amazon/Flipkart/Blue Dart (parcels) installed, place or start an order
and check that the pill shows the ETA or current step and the track; tap it to see the steps,
the highlighted current step and the buttons; tap a button and the card body to open the app;
start music too and check the order leads the pill while music is still in the `+N` list; lock
and unlock and confirm it hides and returns; try both PILL and GESTURE_BAR styles.

## 26. Dual activity switching: double tap instead of long press (2026-12-30)

Kavin: a long press on the island bar for dual activity switching opened the phone's Assistant
(Gemini) instead of our stack list. Dual activity switching no longer uses a long press.

### What changed
- **Bar taps.** One tap on the gesture bar opens the card. Two quick taps open the activity
  stack list (the same list long press opened before: one row per live activity, tap a row to
  bring it forward). Timing is in `IslandBarTap` (pure, unit tested): a second tap within the
  platform's normal double-tap window (300 ms) and within 48 dp of the first tap is a double
  tap. **Choice: the single tap waits out the double-tap window.** The first tap does not open
  the card when a second tap arrives, so a double tap never opens the card and a single tap
  never opens the stack. This costs the 300 ms wait on a single tap, the same wait the open
  card body already has for its own double tap, and it has no flicker.
- **Holds do nothing.** All long-press actions in `IslandView` are gone: the gesture bar, the
  pill, the camera ring, the detached circles and the open card. The view takes the whole touch
  stream (down, moves, up) and swallows a hold: no stack, no card, no callback. In a debug
  build it logs `DDIsland: Bar hold consumed: no stack, no assistant` and counts the hold in
  `holdsConsumed`.
- **Second way in.** The `+N` count at the right end of the bar (already drawn when a stack
  waits) is now its own 44 dp tap target, grown upward with the bar's box. One tap on `+N`
  opens the stack list at once. This matches the pill's `+N` bubble and the camera ring's count
  notch, so all three styles behave the same.
- Swipe up to expand, swipe down to collapse and side swipe to cycle are unchanged. Dismiss is
  still only through a notification action or a swipe-away.

### Note on the phone's own hold-for-Gemini gesture
The app's view can only swallow touches that reach it. On phones where the system's Assistant
hold is read from a global input monitor near the bottom centre (Pixel Launcher's
`NavHandleLongPressInputConsumer`), the system can still start Gemini on a long hold of the
screen. If Gemini still opens on a hold of the bar, turn off the hold-for-Gemini gesture in the
phone's Assistant/Gemini settings. Nothing in this app calls Assistant or sends touches to it.

### Tests
- JVM `IslandBarTapTest` (6 tests): single tap opens the card after the window, double tap opens
  the stack at once and never the card, taps too far apart in time or space are two single
  taps, a third tap starts a fresh pair, a reset leaves nothing behind.
- Instrumented `IslandInteractionTest.barHoldShowsNothingAndDoubleTapOpensOnlyTheStackList`:
  a hold on the bar is consumed whole (down, moves, up), shows nothing, keeps the activity live
  and compact, and increments `holdsConsumed`; one tap opens only the card after the window;
  two quick taps open only the stack list; one tap on the `+N` box opens the stack at once.
- `IslandInteractionTest.gestureBarShowsBarHandleCardAndControls`, `IslandOrderActivityTest`
  and `IslandResponseTimingTest` updated for the delayed single tap. All pass on the API 35 AVD.
- Debug build logcat shows `DDIsland: Bar hold consumed: no stack, no assistant` on each hold.

**What Kavin should check on his phone:** tap the bar once and check the card opens after a
short wait; tap twice quickly and check the stack list opens and the card does not flash; press
and hold the bar and check nothing happens and Gemini/Assistant does not come up; tap the `+N`
count on the right end of the bar and check the stack list opens at once; side swipe to cycle
and swipe up/down as before; play music with an order live and check the order still leads.

## 27. Refinement pass: design system, named motion specs, ringer pill removed (2026-12-30)

**What changed.**

- **`docs/DESIGN_SYSTEM.md` (new).** One visual system for every surface: spacing scale
  (`gap.xs` 4 dp through `gap.page` 24 dp), corner radii (capsule, card 28 dp, row 16 dp, glyph
  12 dp), type scale (28 sp digits with tabular-nums down to 12 sp labels), colour roles
  (surface `#000000`, rim white at 18%, wash at 15%, text primary `#FFFFFF`, secondary
  `rgba(255,255,255,0.65)`, progress/done in the activity tint), elevation/glass rules (no
  backdrop blur on the overlay; Liquid Glass only under ~400 px; glass boxes animate with
  `transform` scale, never width), per-activity identity colours, hit targets (44 dp bar box,
  48 dp controls, 48 dp ring notch) and window geometry (compact pill 230×band, expanded card
  380 dp with 8 dp side margin, 82 dp glyph side margin).

- **`IslandMotion.MotionSpecs` (new object).** One motion language, everywhere: named
  `Timing` specs for expand (0.36 s / bounce 0.22), collapse (0.26 s / 0.02), content-in
  (0.11 s / flat), content-out (0.08 s / flat), chip swap (0.24 s / 0.05), stack open
  (0.34 s / flat), press (0.09 s / 0.62), bar fade (0.11 s / 0.18), tint blend (0.32 s / 0.1),
  art fade (0.30 s / 0.1), sheen (0.45 s / flat), shape rest (0.30 s / 0.22) and intro
  (0.16 s / 0.3). Each `Timing` derives stiffness and damping ratio from Apple's perceptual
  model (`stiffness = (2*PI/response)^2`, `damping = 1-bounce clamped to [0.05, 1]`).

- **Springs retuned to MotionSpecs.** `IslandView.restoreShapeSprings()` now uses
  `MotionSpecs.shapeRest` instead of `IslandMotion.stiffnessFor(SHAPE_RESPONSE_S)`. The wake
  intro (`playIntro()`) uses `MotionSpecs.intro`. `widenIntro()` tunes width/height/radius/center
  top with `MotionSpecs.expand`. The shell spring family stays one clock (`shapeSprings`) so
  open, close and rest all look like the same object.

- **Rule #4: the last ringer source is closed.** `IslandOverlayService.ringerReceiver` now
  checks `IslandQuiet.keeps(IslandMode.RINGER)` before posting. Since RINGER is in the noisy set,
  the receiver can never put a ringer/silent/vibrate/DND pill on the island. The
  `features.ringer` switch stays for backwards compatibility but the rule is absolute:
  `IslandBus.post`, `IslandOverlayService.onActivity` and the ringer receiver all ask `IslandQuiet`
  first.

**Tests.**

- JVM `MotionSpecsTest` (new, 7 tests): every named spec's response and bounce values; stiffness
  derives from response; damping derives from bounce and clamps to [0.05, 1] even for out-of-range
  bounce values.
- All existing JVM tests are unchanged: `IslandQuietTest`, `IslandGestureBarTest`,
  `IslandBarTapTest`, `IslandTouchPolicyTest`, `IslandSteadinessTest` and `IslandStyleSwitchTest`
  still pass. No volume UI came back, no long-press path was restored, and the ringer pill
  remains impossible through every path.

**What Kavin should check on his phone:** no ringer/silent/vibrate/DND pill ever appears while
music, timer, download or charging still show; opening a card from any style (PILL, GESTURE_BAR,
CAMERA_RING) feels like one liquid object; a single tap on the bar opens the card after the
300 ms double-tap window, two quick taps open the stack list, and holding the bar does nothing.

**Left out intentionally.** Full-width top band (rejected as a TopNotch copy), side-edge pill,
shade card, any copied concept from another island app, network calls beyond CricketScoreFeed,
new services or accounts, analytics, Firebase, third-party SDKs beyond the existing dependency
set, and anything that breaks rule 2 (system status bar stays native), rule 3 (no island volume
control) or rule 4 (no noisy pills).


## 28. Night pass: ringer paths, companion UI fixes, real screenshots, v4.0.0

**Ringer and silent paths (rule #4).** Every path that can carry a ringer, silent or vibrate
activity to the island is gated, and the gate is checked twice:

- `IslandBus.post` drops anything `IslandQuiet` marks noisy. Listener replay now filters too, and
  the bus map is swept, so a stale noisy activity cannot come back after an update.
- `IslandOverlayService.onActivity`, `showTransient` and `render` drop noisy activities. `render`
  sweeps `ongoing`, the transient card and the transient queue before any style draws: pill,
  gesture bar, camera ring, open card, stack list.
- The service ringer receiver keeps `IslandQuiet.keeps(IslandMode.RINGER)`. `SystemSignals` no
  longer builds a silent pill at all; its AudioManager callback only clears an old one.
- Debug and demo sources (`DebugDemo`, `DebugActivityReceiver`, the service `demo` intent) post
  through `IslandBus.post`, so they are filtered. The Playground ringer chip only feeds the
  in-app preview view; `MainActivity` never posts to the bus.
- Tests: JVM `IslandQuietPathsTest` (5 tests: gate present, source allowlist, stale sweep) and
  instrumented `IslandQuietFilterTest` (every ringer state and silent, and each style with a
  real `IslandView`: none shows, music still shows).

**Companion UI fixes (`FluidUi.kt`).**

- `Chip`, `PillChip`, `ActionButton` and `LiquidChip` had both the Material `onClick` and an
  extra `.clickable(...)`, so one tap fired twice. The duplicate is removed; the press squash
  reads the shared `MutableInteractionSource` passed to the Surface/Button, so squash and ripple
  stay. `FluidUiClickTest` (4 tests) checks one tap fires one click for each control.
- `Chip` minimum touch height is back to `DesignTokens.touchControl` (48 dp). `PillChip` stays
  at 44 dp.
- `LiquidChip` is now used for the timer preset row; `LiquidChipRow` was unused and is removed.
- `MotionSpecs.artFade` drives `IslandView.artFade` (album-art crossfade) and
  `MotionSpecs.tintBlend` drives `IslandView.tintMix` (activity tint wash). `sheen` was a fixed
  800 ms gradient sweep, not a spring, so its unused spec is deleted.
- `DesignTokens.barWidthMin` is 116 dp to match `IslandGestureBar.BAR_WIDTH_MIN_DP`;
  `DESIGN_SYSTEM.md` updated. The `barFade` comment now says bounce 0.18 (not "no bounce").

**Real screenshots and README.** `scripts/capture-screenshots.sh` installs the debug build on a
Pixel API 35 emulator, enables the accessibility overlay host, posts real demo activities
(including a new `order` demo with steps and buttons, and music with generated album art) and
saves real screen captures to `docs/screenshots/`: compact gesture bar with music art, compact
pill, open music card with controls, order tracking card, activity stack, camera ring style,
lock-screen hidden state, and the Islands settings page. README rewritten around them.

**Release v4.0.0.** `versionName` 4.0.0 (`4.0.0.<run>` on CI) and `versionCode` 4000 + run number,
above the old 100 + run scheme. GitHub release "DynamicDroid v4", tag `v4.0.0`, with
`DynamicDroid-v4.0.0-debug.apk` from the same main commit.

