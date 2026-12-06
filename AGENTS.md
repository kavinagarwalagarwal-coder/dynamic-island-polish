<!-- LOVABLE:BEGIN -->
> [!IMPORTANT]
> This project is connected to [Lovable](https://lovable.dev). Avoid rewriting
> published git history — force pushing, or rebasing/amending/squashing commits
> that are already pushed — as it rewrites history on Lovable's side and the
> user will likely lose their project history.
>
> Commits you push to the connected branch sync back to Lovable and show up in
> the editor, so keep the branch in a working state.
<!-- LOVABLE:END -->

- The real product is the native Android app in `android/`; island motion is spring-driven in IslandView.kt (no Animator APIs) so every gesture can interrupt any animation.
- The island window is hosted by IslandAccessibilityService (TYPE_ACCESSIBILITY_OVERLAY) when enabled, falling back to TYPE_APPLICATION_OVERLAY; app overlays sit below the status bar, so top-edge taps would otherwise open the notification shade.
- The wake intro is armed on SCREEN_OFF and played only after the keyguard is gone (polled), because overlays animating behind the lock screen are never seen.
- Keep the overlay window full-width with state-sized height so its horizontal drawing origin never jumps during WindowManager relayout.
- ClockTimeline owns platform-independent duration parsing, rounding and tick rules; LiveActivity converts notification wall-clock bases to monotonic deadlines so phone clock changes do not shift live countdowns.
- Clock data refreshes must not restart presentation timeouts, and user interactions must interrupt delayed timer frames immediately.
- Store device-only island calibration in SharedPreferences through IslandPreferences; IslandFit owns safe bounds, and IslandView scales both drawing and touch coordinates together so controls follow the resized island.
- NothingStyle owns native UI theme values and DotHeading renders original local dot lettering; never bundle proprietary phone-brand fonts or logos.
- Wallpaper theming flows WallpaperTheme (extraction) → IslandPreferences (persistence) → IslandView.applyTheme; the island stays monochrome and only accents (timer ring, waves, progress, supporting buttons) take the wallpaper colours.
- The settled idle overlay window must be FLAG_NOT_TOUCHABLE with minimal height so it never deadens the screen strip it covers; render() restores touchability the moment an activity shows.
- Native settings use wrap-content text controls with minimum touch sizes and labelled platform widgets so system font scaling and accessibility services remain usable.
- The island never draws the status bar: no clock/network/battery readout of its own, and compact/expanded widths are capped by IslandMotion.maxIslandWidth so no state reaches the corner glyph zones (the native clock and battery stay visible on the Home Screen and in apps). IslandView hides itself via concealS when window insets report the status bar hidden (fullscreen media), and the service makes that window touch-through, because overlays cannot otherwise know another app is fullscreen.
- Presentations follow Apple's table: compact is two slot-anchored views (52.33 pt leading/trailing, 62.33 pt on the wide class) around the sensor; up to three ongoing activities are live at once — the newest wraps the pill, the next two detach as 36.67 pt circles left then right (pill contracts 160 → 150 pt so the row fits), and older ones queue. IslandMotion.islandLayout returns the pill/circle footprint and falls back to limited width (28 pt circle, single glyph) when the row cannot fit the glyph gap. Tapping a detached circle swaps it into the pill (the outgoing activity morphs into that circle), long-press opens its app. Expanded cards share one 44 pt radius with 24 pt concentric content corners inside 84-160 pt heights, width min(371 pt, gap) so landscape reaches Apple's proportion. IslandOverlayService reattaches the window in onConfigurationChanged so rotation reflows every presentation. Content enters 0.92 → 1 with a RenderNode blur that clears; animator scale 0 (Remove animations) snaps shapes and crossfades only. `src/debug` holds a debug-only broadcast receiver used to drive these states from adb; it is never in a release build.
