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
