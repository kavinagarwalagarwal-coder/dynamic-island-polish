# The iOS Dynamic Island: everything

Deep reference for the dynamicdroid replica. Compiled 2026-12-06 from Apple's HIG and ActivityKit documentation, WWDC23 10194 "Design dynamic Live Activities" and WWDC23 10184 "Meet ActivityKit", WWDC26 223 "Live Activities essentials", Apple Support's iPhone User Guide, the WWDC26-era HIG Live Activities page (updated 13 Oct 2026), plus reviewer and developer analysis. Numbers from Apple are marked [Apple]; third-party measurements and estimates say so.

---

## 1. What it is, and where it came from

The Dynamic Island is the interactive black pill at the top of recent iPhones. It surrounds the TrueDepth camera and Face ID sensors, and it is where iOS shows two very different things:

- **System alerts** - moments the OS itself wants you to see (Face ID, a call, charging, AirPods connecting, mute toggled, AirDrop, Apple Pay, Focus changes, low battery).
- **Live Activities** - app-supplied, continuously updating content for something with a beginning and an end (timer, music, delivery, sports, navigation, recording).

It replaced the notch, which was a static cutout. The island's whole trick is that it is not static: it grows, splits, morphs and animates, so a hardware defect became the most recognisable piece of iPhone interface design since the home button.

Timeline:

| When | What happened |
|---|---|
| Sep 2022 | iPhone 14 Pro / 14 Pro Max launch it with iOS 16.0 (system alerts only) [Apple] |
| Oct 2022 | iOS 16.1 ships Live Activities; third-party support begins [Apple] |
| Sep 2023 | iPhone 15 and 15 Plus get it - the island reaches the whole lineup [Apple] |
| 2023-2024 | iPhone 16 line, plus interactive Live Activities (buttons/toggles inside) |
| 2025 | iPhone 17, 17 Pro, iPhone Air; iPhone 16e/17e stay on the notch [Apple] |
| Oct 2026 | iPhone 18 Pro / 18 Pro Max: narrower cutout (Face ID IR moved under the display), up to three Live Activities; iOS 27 shows activities in landscape too [Apple] |
| Oct 2026 | MacBook Pro with PROLED XDR touch display brings an island to macOS (Spotlight, Live Activities, Siri AI); macOS 27.3 gives other Macs Live Activities in the menu bar [Apple] |
| Oct 2026 | iPhone Duo foldable: the island lives on the outer right edge, vertical [Apple] |

Naming/PR note: Apple framed it as "new interactions for notifications and activities", not as a notch replacement. Reviewers were split from day one - The Verge called it something "you are supposed to notice", not something you forget.

---

## 2. Hardware and the optical illusion

- Inside the black pill there are **two separate physical cutouts**: a pill-shaped one and a round hole-punch, both housing the TrueDepth system (IR camera, dot projector, front camera). iOS draws black pixels **between and around** them so the two holes read as one continuous shape. [Apple/MacRumors]
- This only works on **OLED**, where black pixels are switched off, so the rendered black and the physical hole have identical luminance and the seam disappears. On an LCD the trick would be visible. This is the most important rendering rule for a replica: the fill must be pure #000000, fully opaque, with no tint, gradient, border or glow on the outer edge (a tinted "key line" appears only in some dark contexts, see section 8).
- The camera hardware is visible if you look hard - it sits under the right side of the pill. Content placement keeps attention off it.
- Because the island is drawn on the panel, it **moves with the UI**, not with the bezel: Home Screen, inside apps, in landscape (limited-width mode), and on the Duo it rotates to a vertical pill on the screen edge.
- On iPhone 18 Pro the cutout got narrower because the Face ID infrared camera moved **under the display**, with a pixel arrangement that lets IR light through. That recovered width is what allows three simultaneous activities [Apple/Mint].

---

## 3. The presentations (the state machine)

Apple defines four presentations; the island shows three of them.

**Compact** - one Live Activity. Two separate views, one **leading** and one **trailing** the TrueDepth camera, forming one cohesive thought. Usually the app mark or status glyph on one side and the live value on the other (timer ring + minutes, album art + waveform, team logo + score, turn arrow + distance). Purely informational. Apple: keep it "as narrow as possible", "snug against the TrueDepth camera", "no padding between content and the TrueDepth camera", and "try not to obscure key information in the status bar". [Apple HIG]

**Minimal** - when several activities are live. One stays **attached** to the island; the others appear **detached** on either side, circular or oval depending on content width. Up to three on current iOS, but the third on iPhone 18 Pro is always a **system** activity (Now Playing, navigation) - never a third-party app. [Apple; MacRumors] Detached views scale in from the island's edge, not from nowhere.

**Expanded** - on **touch and hold** of a compact or minimal presentation, and briefly on an "alerting update". 371-408 pt wide by device class, 84-160 pt tall, so height is content-driven and animates as content changes. It is divided into regions the developer fills: **leading, trailing, center, bottom**. The layout should be an enlarged version of the compact one so the transition reads as growth, not as a new screen. [Apple]

**Limited width** - the fourth reality. In landscape, on the Duo, and on iPhone 18 Pro with two or more activities, the system renders compact and minimal presentations into a **28 x 28 pt circle** and sets `isDynamicIslandLimitedInWidth`. Apple's guidance: show an abbreviation or glyph instead of text; if only one side makes sense, return an empty trailing view and the system hides it. (There is a live iOS 27 bug where an "empty" trailing view is not empty and forces a huge minimum height - see section 11.) [Apple; Christian Selig]

Lock Screen and StandBy reuse the expanded layout; they are not island states.

---

## 4. Exact geometry

[Apple] iOS presentation sizes, portrait:

| Screen | Compact leading / trailing | Minimal | Expanded | Limited width |
|---|---|---|---|---|
| 393 x 852 pt (iPhone 15/16/17, 17 Pro) | 52.33 x 36.67 | 36.67-45 x 36.67 | 371 x 84-160 | 28 x 28 |
| 430 x 932 pt (Pro Max, iPhone Air) | 62.33 x 36.67 | 36.67-45 x 36.67 | 408 x 84-160 | 28 x 28 |

Apple also publishes the overall compact island width per class: **230 pt** on 393-wide devices, **250 pt** on 430-wide devices (3x scale, so 690 px).

- **Corner radius: 44 pt**, chosen to match the TrueDepth camera's shape. A rounded element near the island's corner should use `ContainerRelativeShape`, which works out as outer radius minus margin (44 - 20 = 24 pt at a 20 pt margin) so curves stay concentric. Hard-coding a radius is how replicas end up subtly wrong. [Apple]
- **Content margins**: Apple's samples override the default to 8 pt on top/bottom/trailing for expanded, 20 pt all round in another place. The rule is even, matching, concentric margins; never let content touch the perimeter; separate blocks with an inset container or a thick line rather than drawing to the edge. [Apple]
- **Status bar**: 54 pt tall on every Dynamic Island iPhone; top safe area is a separate number (59 / 62 / 68 pt by model). Clock in the left corner, signal / Wi-Fi / battery in the right corner, island in the **centre gap between them**. It never covers them, and expanding does not push them out - the card grows downward over app content. An island wide enough to touch clock or battery is read as a bug (there is a real third-party bug report of exactly that). [Apple/measured]
- **Scale**: the transparent-to-black edge is pixel perfect on 3x panels; Apple's display engine and 120 Hz ProMotion are the cited reason the morphs look liquid.

---

## 5. Motion, physics, timing

Apple publishes no spring constants. Below is documented behaviour plus the numbers engineers who rebuilt it converged on; treat numbers as faithful starting points.

Documented behaviour [Apple]:
- Transitions are **spring-based and interruptible**; the shape has apparent mass. Expand overshoots slightly, collapse does not (a wobble on the way out reads as a bug).
- Custom content animations inside a Live Activity are capped at **two seconds**, and the system performs **no animation on Always-On displays at reduced luminance**.
- New-layout transitions should animate existing elements to their new positions instead of removing and re-adding them; avoid overlapping elements mid-transition.
- Adding a second activity: the detached minimal view scales in from the island edge.
- When a Live Activity ends, the system **removes it from the island immediately**; the Lock Screen copy lingers up to four more hours (12 h total lifetime).

Converged numbers from public replicas [estimate, e.g. notchX, dynamic-island-macos, openbot]:

| Transition | response (period) | damping ratio | Overshoot |
|---|---|---|---|
| Expand / arrival | 0.42-0.52 s | 0.68-0.80 | ~5 %, one soft bounce |
| Collapse / departure | 0.30-0.44 s | 0.90-1.00 | ~0 % |
| Morph between states | 0.36 s | 0.80 | ~1.5 % |
| Alert snap-in | 0.34 s | 0.62 | ~8 % |
| Content crossfade | - | easeOut 0.20 s | - |

Rules those rebuilds converged on, and which match how it feels:
- **Content trails the shell**: the container's spring is slightly slower and damper than the content's, so the frame settles and text lands into it. Content exit ~80 ms (gone before the shell clips it); content enter ~150 ms after a 60 ms delay, scale 0.9 to 1, small upward offset, 4-5 px blur clearing to 0.
- **Never scale the shell** to fake size - animate width/height, or text and icons squash. A constant large border radius does the pill-to-card shape change for free (browsers and Compose both clamp radius to half the height).
- **Shadows and glows lag the geometry** on a softer, slower spring, because light lags mass.
- **Retargeting preserves velocity**, so any transition can be interrupted mid-flight.
- **Reduce Motion**: keep the fade, drop the movement. At zero motion every spring lands immediately; nothing becomes unreachable.
- Alert dwell before auto-collapse: about **3 s** (2-4 s observed).
- Each interaction gives light **haptic** feedback - a small tap on expand, softer on collapse.

---

## 6. Interaction model

| Gesture | Result |
|---|---|
| Tap island (compact/minimal) | Open the associated app, straight to the related detail [Apple] |
| Touch and hold | Expand to the detailed card [Apple] |
| Swipe up on the expanded card | Collapse it [Apple] |
| Tap the other activity while two show | Switch which one wraps the cutout [Apple] |
| Swipe across the island (iPhone 18 Pro, three activities) | Cycle between them [Apple] |
| Swipe left/right across the island | Dismiss/hide the current activity presentation without ending the activity; swipe again to bring it back [MacRumors, user reports] |

Known interaction quirks worth knowing (Apple behaviour, not bugs):
- The **affordance is invisible**. Nothing teaches press-and-hold; people find it by accident. Reviewers call this the biggest usability cost.
- **Short time-out**: pausing media from the island removes the resume control after a few seconds.
- **Horizontal swipes fire too easily**, so activities vanish unintentionally.
- The island does **not** follow **Reachability** - it stays at the top of the screen.
- Swiping down for **Notification Centre** from directly over the island is unreliable; the island swells slightly instead, and you learn to swipe beside it.
- Tap-to-**scroll-to-top** now has to dodge the island (it works on the island itself in many apps, but the target is the pill, not the whole bar).
- In portrait video and ultrawide (21:9, TikTok) the pill eats into content.
- Face ID prompts that used to be a small centre animation now bloom the whole island.

None of these should be copied blindly. They are decisions to make deliberately.

---

## 7. The complete catalogue of what appears in it

### System alerts (OS-owned)

| Moment | What it shows |
|---|---|
| Incoming call | Compact: caller icon + name/number; expanded: accept/decline, then duration + volume gauge, mute/speaker/hang up |
| Face ID | Scanning animation inside the pill; success tick; the swirl for Apple Pay |
| Apple Pay | Green swirl during auth, green smiley/tick on success |
| AirPods connect | Icon + battery of each bud and the case |
| Charging | Battery glyph + %, green usually, red under 20 %; only at the start of charging |
| Low battery | Alert at 20 % and 10 % |
| Silent / ringer | Icon confirming the mute switch state |
| Focus change | Focus glyph |
| AirDrop | Progress ring, then a check mark |
| AirPlay / screen mirroring | Connected device glyph |
| Apple Watch unlock | Unlock animation |
| CarKey lock/unlock | Lock state |
| NFC scan | Scanning glyph |
| Find My alert | Item glyph |
| Flashlight on | Indicator |
| Shortcut run | Shortcut glyph or name |
| Airplane mode / no data / SIM alerts | Icon + short line |
| Accessory connected | Glyph |

### Live Activities (system and third-party)

| Activity | Compact | Expanded |
|---|---|---|
| Music / now playing | Album art leading, waveform or VU trailing | Art, title, transport, AirPlay, volume |
| Timer / stopwatch | Ring + minutes | Title, remaining time, pause, stop |
| Voice Memos | Waveform + elapsed | Level, pause, stop |
| Screen recording | Recording dot + timer; mic/camera privacy dots when in use | Stop control |
| Personal hotspot | Connected-device count | Detail |
| Maps / navigation | Turn arrow + distance | Next manoeuvre, ETA, lanes |
| Call in progress | Caller + duration | Mute, keypad, speaker, end |
| SharePlay | Participants | Controls |
| Sports | Team logo + score | Match time, play-by-play |
| Third-party | Whatever the app supplies within the rules (Uber, Lyft, Flighty, Pixel Pals) | Full card |

Colour language to preserve: **green** camera active / payment success, **orange** microphone active, **red** recording / low battery / destructive, **white** neutral glyphs and text, **app accent** for identity. The background is always black - no custom background is allowed in compact, minimal or expanded. [Apple HIG]

---

## 8. How the software works (and what it forbids)

- Apps never draw the island. They declare **ActivityKit** Live Activities with a **WidgetKit** SwiftUI view body; the system decides which activity is shown, at what size and when. [Apple]
- Four view closures per activity: `expanded` (with `DynamicIslandExpandedRegion(.leading/.trailing/.center/.bottom)`), `compactLeading`, `compactTrailing`, `minimal`. Margins via `.contentMargins(_:_:for:)`.
- Lifecycle: an activity can run **8 hours**; the system then ends it and removes it from the island immediately, while the Lock Screen copy survives up to **4 h more (12 h total)**. Start only in the foreground (or via App Intents); update and end from the background. Activities survive force-quitting the app - lifecycle is not tied to the process.
- Push updates are throttled; guidance is "update only when content changes".
- Alerts light the screen, play a sound, and force the expanded presentation briefly.
- Image assets must not exceed the presentation size, or the system may refuse to start the activity.
- Interactivity: prefer **one** control; buttons live in the expanded presentation.
- No custom background in the island; a tinted **key line** appears around it in certain dark contexts, coloured to match the content.
- Beyond the iPhone: Lock Screen, StandBy (minimal, 2x scale on tap), paired Mac menu bar, Apple Watch Smart Stack, CarPlay Dashboard (leading + trailing merged, interactions disabled), and the new MacBook Pro island (Spotlight, Live Activities, Siri AI).

---

## 9. Accessibility

- The island **is** accessible: VoiceOver reaches it by flicking through the status bar or by touch exploration, and reads the activity's content. It does **not** announce itself like a notification.
- When focused, VoiceOver offers **Activate** (open app) and **Expand** (the long-press equivalent); expanded, it offers **Collapse** and the app's own controls.
- It is not announced when it appears - a real gap for blind users, since content can change silently.
- Apple's HIG says don't rely on the island alone for anything critical: the same activity must also appear on the Lock Screen.
- Treat the island as a target of at least 44 x 44 pt even though it sits far above the thumb zone. The design intent is glance-and-tap, not sustained input.

---

## 10. Platform spread

| Surface | Behaviour |
|---|---|
| iPhone | compact / minimal / expanded; landscape uses the limited-width 28 pt circle |
| iPhone 18 Pro | narrower cutout; three activities (third is system only); swipe to cycle |
| iPhone Duo | vertical island on the outer right edge; status bar becomes a circular system tucked into a corner |
| iPad | no island; Lock Screen presentation only |
| Mac (new MacBook Pro) | island at the top of the touch OLED display: Spotlight, Live Activities, Siri AI |
| Mac (others, macOS 27.3+) | Live Activities in the menu bar, no island |
| Apple Watch | Smart Stack card combining leading + trailing; interactive |
| CarPlay | Dashboard card; interactions deactivated |
| StandBy | minimal presentation, taps to a 2x Lock Screen card; Night Mode red tint |

---

## 11. Known flaws, quirks and open problems

1. **Status bar crowding** - an island wider than the centre gap visually collides with clock and battery; third-party apps have shipped this bug (Cursor iOS, 2026). Apple's own design never touches them.
2. **Notification Centre and scroll-to-top** - the island eats the top-of-screen gestures.
3. **Reachability does not apply** to the island.
4. **Short interaction timeout** on media controls.
5. **Two activities are hard to manage** - users cannot reliably swap or restore a dismissed presentation; the model is opaque.
6. **Third-party support is thin** relative to the hype; the island sits inert most of the time.
7. **Invisible affordance**: nothing teaches press-and-hold.
8. **iOS 27 `EmptyView` bug**: with `isDynamicIslandLimitedInWidth` true, an "empty" trailing compact view is not empty and forces a huge minimum height (worst on the Duo and landscape).
9. **Overlap in video**: the pill cuts into portrait video and ultrawide content.
10. **Always-On displays** suppress animation, so the island can look frozen there.

---

## 12. Replication checklist for dynamicdroid (Android)

Hard rule: **no status bar coverage, ever.** The island is a centre element. The system clock and icons stay where Android puts them (clock left, icons right on modern Android - the mirror of iOS, but the same principle: never paint over them).

Geometry to target (dp; 1 dp is roughly 1 pt):
- Compact island 230 dp wide (250 on large screens) x 36.67 dp tall; radius 44 dp.
- Compact leading / trailing slots 52.33 dp (62.33 on large) x 36.67 dp.
- Minimal 36.67-45 dp wide x 36.67 dp, circular or oval when detached.
- Expanded 371 dp (408 large) x 84-160 dp, height driven by content.
- Limited width 28 x 28 dp circle in landscape.
- Inner margins concentric: outer radius minus margin (24 dp at a 20 dp margin); content never touching the edge and no padding against the sensor region.
- Fill pure black, opaque, no rim; key line only when a light context needs separation, tinted to content.

States and behaviours:
- [ ] Idle (bare pill), compact (one activity), minimal (2-3, detached blobs), expanded (long press), limited width (landscape).
- [ ] Tap opens the owning app or screen; long press expands with a haptic; swipe up collapses; tap the other activity swaps; swipe across cycles; swipe left or right dismisses the presentation but keeps the activity.
- [ ] Spring physics: expand response ~0.45 s, damping ~0.72, one soft overshoot; collapse ~0.35 s, damping ~0.95, none; content trails the shell (out 80 ms, in 150 ms + 60 ms delay, slight scale and blur).
- [ ] Interruptible: retargeting mid-flight preserves velocity.
- [ ] Alert dwell ~3 s then auto-collapse.
- [ ] Reduce Motion honoured: fade only, no scale or slide.
- [ ] Scenario coverage in priority order: call, timer, charging and low battery, now playing, navigation, screen recording, privacy dots, voice memo, uploads and downloads, ride and food delivery.
- [ ] Never animate the pill into the clock or battery zones; expanding leaves the status bar untouched.
- [ ] Palette: black body, white text and glyphs, green camera and payment, orange mic, red recording and low battery, app accent for identity.
- [ ] Accessibility: TalkBack label plus Activate / Expand / Collapse custom actions; 44 dp targets.

---

## Sources

- Apple HIG, Live Activities (updated 13 Oct 2026): presentation anatomy, dimensions tables, compact/expanded/minimal guidance, colour and key line, animation limits, lifecycle.
- Apple Developer, ActivityKit - Displaying live data with Live Activities: regions, 8 h / 12 h limits, asset size limits, limited-width environment value, multi-activity behaviour per device.
- Apple Developer, Creating custom views for Live Activities, and DynamicIsland `contentMargins`.
- WWDC23 10194 "Design dynamic Live Activities" (three size classes, concentric margins, snug content, no wasted space) and WWDC23 10184 "Meet ActivityKit".
- WWDC26 223 "Live Activities essentials" (portrait and landscape, StandBy).
- Apple Support, "View Live Activities in the Dynamic Island on iPhone" (gesture list, three activities on 18 Pro, Duo edge placement).
- Apple Newsroom, iPhone 14 Pro launch (Sept 2022) and MacBook Pro with PROLED XDR display (Oct 2026).
- MacRumors: "What iPhone's Dynamic Island Does and How to Use It", the double-cutout explanation, triple-activity catch (third must be a system activity), Live Activities in the menu bar on macOS 27.3.
- appetiteui.com Figma guide (presentation sizes, 44 pt radius derivation, two activities).
- webiano knowledge base, "Dynamic Island" (OLED trick, states, comparison with banners, design mistakes).
- sixcolors and AppleVis on VoiceOver behaviour.
- Christian Selig, "iOS 27 has some weird Dynamic Island behavior" (empty trailing view bug).
- Rebuild write-ups for motion numbers: Ishaan3H/dynamic-island-macos ARCHITECTURE.md, notchX MOTION.md, openbot motion constants, sinasamaki Compose dynamic island, cho.sh and beui.dev React versions.
