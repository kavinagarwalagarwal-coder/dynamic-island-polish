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
- Solve Spring's damped motion analytically and derive liquid deformation from normalized axis velocity in IslandMotion; this keeps refresh rates consistent and avoids a second settle-triggered animation.
- The island window is hosted by IslandAccessibilityService (TYPE_ACCESSIBILITY_OVERLAY) when enabled, falling back to TYPE_APPLICATION_OVERLAY; app overlays sit below the status bar, so top-edge taps would otherwise open the notification shade.
- The wake intro is armed on SCREEN_OFF and played only after the keyguard is gone (polled), because overlays animating behind the lock screen are never seen.
- Keep the overlay window full-width with state-sized height so its horizontal drawing origin never jumps during WindowManager relayout.
- ClockTimeline owns platform-independent duration parsing, rounding and tick rules; LiveActivity converts notification wall-clock bases to monotonic deadlines so phone clock changes do not shift live countdowns.
- Clock data refreshes must not restart presentation timeouts, and user interactions must interrupt delayed timer frames immediately.
- Store device-only island calibration in SharedPreferences through IslandPreferences; IslandFit owns safe bounds, and IslandView scales both drawing and touch coordinates together so controls follow the resized island.
- NothingStyle owns native UI theme values and DotHeading renders original local dot lettering; never bundle proprietary phone-brand fonts or logos.
- Wallpaper theming flows WallpaperTheme (extraction) → IslandPreferences (persistence) → IslandView.applyTheme; in the Nothing look the island stays monochrome and only accents (timer ring, waves, progress, supporting buttons) take the wallpaper colours.
- Screen capture for Live Liquid Glass is strictly opt-in per session through Android MediaProjection; frames stay in process memory and must never be persisted or uploaded.
- IslandLook (Apple default, Nothing) sets type, colours, proportions and motion; Apple follows Apple's Live Activities spec (11dp expanded margins, 44pt concentric corners, 3.4:1 resting pill, semibold sans, app colours, dark-mode key line). IslandFeatures.setLook also sets the matching switches, which stay individually editable.
- The app fly-in (going home from the playing app) is time-driven in IslandView.playAppMorph/stepAppMorph with geometry in AppMorphGeometry; it lifts off from the app's home-screen icon (IslandAccessibilityService.launcherIconBounds, found by label) because Android's own close animation ends there, and wears the app's icon; the window is full-screen and touch-through only during the flight, and accessibility window events are sped up (fastWindowEvents) only while the playing app is open.
- The settled idle overlay window must be FLAG_NOT_TOUCHABLE with minimal height so it never deadens the screen strip it covers, except when the resting pill opens the home card; render() and onSettled both decide through IslandTouchPolicy.takesTouches so they never disagree.
- Native settings use wrap-content text controls with minimum touch sizes and labelled platform widgets so system font scaling and accessibility services remain usable.
- Idle without the resting pill (the Nothing look's default) is invisible and contracts to the physical camera cutout; the Apple look keeps a black resting pill at the camera instead; it never renders an extra status bar. Keep its overlay touch-through. Expand out of the cutout only for active content. Fullscreen concealment remains spring-driven. Timers detach beside normal activities by default; a hold can explicitly focus one.
- Network access exists only for CricketScoreFeed's public score download (CricketScores parses it, pure and unit-tested); never send user, notification, wallpaper or screen data over the network.
- The Lovable marketing site in `src/` uses Liquid Glass for every small surface: `<LiquidGlass>` from `@/components/ui/liquid-glass` (Aceternity registry, `@aceternity`) with `frost={0.35} tint={0.08} aberration={3}` plus a smoked obsidian tint (`rgba(4,5,4,0.75)`), a 1px `rgba(255,255,255,0.2)` specular rim and a soft ambient shadow; cards and panels use `radius={28}`, pills and buttons `radius={999}`.
- Reserve real `<LiquidGlass>` refraction for surfaces under ~400px; its displacement map is rebuilt on every size change. Large shells (playground panel, stage) use CSS `backdrop-filter: blur()` glass instead, and a glass box that animates must animate with `transform` (scale) rather than width so the map is built once.
- Every web transition runs on `motion/react` with the shared spring `{ type: "spring", stiffness: 420, damping: 32, mass: 0.8 }`: `layout`/`layoutId` for compact → split → expanded morphs and the segmented control, and `AnimatePresence` with `opacity` + `scale` + `filter: blur(4px)` for content swapping inside the island. Keep CSS keyframes only for ambient loops (waves, orbits, rings, ticker) that the pause control toggles.
- The site keeps its ambient depth layer (`.site-page::before` aurora plus the stage orbs) so glass has something to refract; never flatten the page to a single solid fill.
- Web typography: numbers use `font-variant-numeric: tabular-nums`, primary text is `#ffffff`, secondary labels are `rgba(255,255,255,0.65)`, and lucide icons render at `strokeWidth={1.75}` (also enforced by `svg.lucide` in `src/styles.css`).
