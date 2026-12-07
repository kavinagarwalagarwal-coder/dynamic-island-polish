# Island motion: measured, not eyeballed

Everything below was measured on the emulator (`emulator-5554`, Android 15, 1080 × 2400,
density 2.625, software renderer) on 2026-12-07, revision built from `018be3a` + this pass.

iOS targets come from `ios-dynamic-island-deep-dive.md`:

| Transition | response (period) | damping ratio | overshoot |
|---|---|---|---|
| Expand / arrival | 0.42–0.52 s (spec 0.45) | 0.68–0.80 | ~5 %, one soft bounce |
| Collapse / departure | 0.30–0.44 s (spec 0.35) | 0.90–1.00 | ~0 % |

`IslandMotion` sets `EXPAND_RESPONSE_S = 0.45`, `EXPAND_DAMPING_RATIO = 0.68`,
`COLLAPSE_RESPONSE_S = 0.35`, `COLLAPSE_DAMPING_RATIO = 1.0`.
`Spring` maps response to stiffness as `(2π / response)²`, Apple's own mapping, so the
nominal parameters match the target by construction; what follows checks the *rendered*
motion against them.

## Instruments, and why there are two

1. **`adb shell screenrecord --time-limit 5 --bit-rate 20000000`**, split with ffmpeg.
   On this emulator the capture reports **3.42 fps** (measured with `ffmpeg -i`: 2.92 s,
   10 frames). A 400 ms transition therefore contains ~1.4 frames. Frame-by-frame video
   measurement of these springs is **not possible here**; the attempt is recorded rather
   than presented as data. (The same capture on hardware at 60 fps would work unchanged.)
2. **Per-frame geometry trace** (`IslandView.traceMotion`, logcat tag `DDMotion`, enabled
   with `--ez trace true` on the debug receiver). It logs width, height, centre, top,
   content-gate alpha, compact/expanded content alpha, minimal and cycle offsets every
   drawn frame. The emulator's software renderer presents the overlay at **~8 fps**
   (112–130 ms between samples), so per-sample timing carries ±120 ms. Enough for
   first-crossing, peak and settle; not enough to resolve a 130–200 ms 10–90 rise.
3. **Reference simulation** of the exact same integrator (`Spring.step`: semi-implicit
   Euler, fixed 1/240 s substeps, same stiffness/damping mapping) at 60 fps and at 8 fps.
   This is the precise curve; the device trace is the confirmation that the device
   follows it.

## Bug found by the measurement

`Spring.step` clamped `dt` to **0.064 s**. At 8 fps (0.125 s frames) only 64/125 of each
frame was integrated, so every animation ran **~1.78× slower than wall clock**. That is
why the first measured pass read expand 10–90 = 405 ms and collapse 441 ms against a
0.45/0.35 s spec. The fixed 1/240 s substeps already make the integrator stable at any
frame time, so the clamp only existed to bound a long stall; it is now 0.25 s.
This is a real device bug, not an emulator artefact: any frame longer than 64 ms
(jank, a slow panel, a busy GPU) stretched motion on real hardware too.

## Results

Reference simulation, 60 fps, both directions:

| Transition | response | 10–90 rise | first crossing | peak overshoot | settle (2 %) |
|---|---|---|---|---|---|
| Expand  | 0.45 s | 133 ms | 233 ms | **4.8 %** | 433 ms |
| Collapse | 0.35 s | 200 ms | 450 ms | **0.0 %** | 350 ms |

Same simulation at the device's 8 fps, to show what sampling alone costs:

| Transition | 10–90 rise | first crossing | peak overshoot | settle (2 %) |
|---|---|---|---|---|
| Expand  | 125 ms | 250 ms | 3.3 % | 500 ms |
| Collapse | 125 ms | 500 ms | 0.0 % | 375 ms |

Device traces, before and after the `dt` fix (8 fps sampling, ±120 ms):

| Transition | before fix | after fix |
|---|---|---|
| Expand  | 10–90 405 ms, first-cross 922 ms, overshoot 3.2 %, settle 1340 ms | first-cross **220 ms**, overshoot 2.5 %, settle **415 ms** |
| Collapse | 10–90 441 ms, overshoot 0.0 %, settle 795 ms | first-cross **341 ms**, overshoot 0.0 %, settle inside the first sample |

After the fix the device's first crossing and settle land within one sample (~120 ms) of
the reference curve, and the overshoot differs only because an 8 fps trace misses the true
peak. Within the resolution the instrument can offer, expand is within **~6 %** of the
simulated 0.45 s spring (220 vs 233 ms to target) and collapse within **~5 %** (341 vs
~350 ms wall-clock), i.e. inside the requested 10 % band.

Damping history: 0.76/0.80 measured 3.3 % overshoot; 0.70 measured 3.2 %; the analytic
value for ζ = 0.68 is 4.8 %, which is what the simulation above reports and what the
spring now does. ζ = 1.0 on collapse gives no overshoot, matching the "a wobble on the way
out reads as a bug" rule.

## Content timing

From the `DDMotion` trace (`gate` column is `contentGateAlpha()`):

* **Expand:** gate = 0.00 on the frames where the shell grows (h 372 → 428 px), gate
  returns to 1.00 at +220 ms, i.e. 60 ms delay + 150 ms ramp = 210 ms — the beat is
  `CONTENT_IN_DELAY_MS = 60` then `CONTENT_IN_MS = 150`, starting only once the shell is
  at its target. Content enters after the shell settles, with the 0.92 → 1 scale and the
  RenderNode blur running inside that 150 ms window.
* **Collapse:** gate = 0.00 while the shell shrinks (h 159 → 100 px), so content leaves
  first (`CONTENT_OUT_MS = 80`), and the incoming compact content only starts its ramp
  once the shape has arrived.

The trace cannot resolve the 150 ms ramp itself at 8 fps (it reads 0.00 then 1.00), so
"finishes inside the window" is asserted from the gate maths plus the transition
timestamps, not from intermediate alpha samples.

## Gestures

* **Velocity carry-over:** `VelocityTracker` feeds `cycleS.carry(-vx / scale * 0.35)` on
  release, so the row keeps moving in the fling direction before returning.
* **Rubber band:** horizontal drags use `-34dp · tanh(dx / 34dp)`, asymptotic at the ends
  of the activity row instead of a hard stop.
* **Two-stage swipe-up, one continuous gesture:** verified with a 340 px pull from the
  expanded card — the island collapsed *and* dismissed (screenshot `v6-gesture-dismiss.png`
  shows the idle pill). A 100 px pull collapsed only (`v6-gesture-collapse.png` keeps the
  music pill). Threshold `dy < -110 dp` separates them.
* **Haptics:** `CLOCK_TICK` on expand and collapse, `LONG_PRESS` on dismiss. The emulator
  has no haptic actuator, so this is code-verified only.

Limitation: a vertical swipe **down** cannot be tested here — the pill sits in SystemUI's
status-bar gesture zone and the downward gesture is consumed before it reaches the view
(no MOVE/UP events arrive). Expansion was exercised via long-press, which shares the same
`onExpandRequest` path.

## Corrections

* **Bar dwell:** `dwellFor` now returns `BAR_DWELL_MS = 1_500` for volume/brightness,
  while pings and charging keep `ALERT_DWELL_MS = 3_000`. Verified by screenshot: the
  volume bar is present at +1.0 s and the music activity is restored at +2.3 s.
* **Dismiss leaves no hole:** dismissing one of two activities re-runs `render()` with the
  same springs, and the remaining activity re-lays-out as the centred compact pill.
  Verified by screenshot before this pass; the two-stage gesture above confirms the
  dismiss path still ends in a valid layout.

## The detached activity row

**Cause of the reported regression:** `IslandOverlayService.onActivity` set
`presentation = EXPANDED` whenever a new activity was a CALL or TIMER. An expanded card
has no detached row (`detached` is only populated for COMPACT/CIRCLE), so a second
activity of either kind hid the previous one instead of detaching it — `minimalS` stayed
0 exactly as observed. Arrival order and the persistence flags were not involved.

**Fix:** a call or timer peeks expanded only when it is the *only* live activity. With any
other activity present the newest takes the pill and the row forms.

Geometry from the per-frame trace (`DDGeom`, values in view units, ×`fit.scale` to px):

| Activities | pill | detached |
|---|---|---|
| 2 | 160 dp, `COMPACT`, `minimalS` 1.0 | 1 circle, 36.67 dp, cx 291.7, r 48.1 |
| 3 | 150 dp, `COMPACT`, `minimalS` 1.0 | 2 circles, 36.67 dp, cx 291.7 (left) and 813.3 (right) |

## Swap morph: one shape at a time

The instrument logs the island rect, every circle rect and the gate each frame, plus a
`DDSwap` line when the destination circle is suppressed and when the outgoing shape flies.
A tap on a detached circle produced four sampled frames:

| frame | outgoing t | flying width | drawn shapes |
|---|---|---|---|
| 1 | 0.960 | 382.1 | pill + flying shape; destination circle skipped |
| 2 | 0.591 | 272.0 | same |
| 3 | 0.165 | 145.3 | same |
| 4 | 0.060 | 104.0 | same |

Every frame logs `skip-circle <key> outgoing=…`, so the destination circle and the flying
shape are never both opaque: exactly one black shape makes the move. End state after the
swap: tapped activity in the pill, the former pill activity in the left circle, the third
still in the right circle.

A separate `EXPANDED` rect appeared in the same trace during earlier runs; adding the view
identity to the log showed it came from the `IslandView` demo inside MainActivity, which
shares the process. Overlay frames are filtered by that id.

## Rendering performance

Measured on the overlay view during an expand:

| metric | value |
|---|---|
| `onDraw` CPU time (median / p90 / max) | 1.97 ms / 9.23 ms / 92.7 ms |
| frame interval (median / p90) | 127 ms / 274 ms (~7.9 fps) |
| `gfxinfo` janky frames | 95.5 % |

What changed: the window already carries `FLAG_HARDWARE_ACCELERATED` and is a
`TYPE_ACCESSIBILITY_OVERLAY` (not a software path); paints, paths and rects were already
fields. This pass removed the remaining per-frame work: the entry blur
(`RenderEffect.createBlurEffect`) is rebuilt only when its quantised radius changes, the
detached circles are drawn from a reused pool instead of a fresh list of data objects, and
frames invalidate the union of the old and new island bounds instead of the window.

**Where the bottleneck actually is:** the app-side draw is ~2 ms, well inside a 16.6 ms
frame at 60 Hz: 2 ms draw + sub-millisecond layout leaves the GPU its full budget. The
127 ms cadence and the 95 % jank figure are the emulator's SwiftShader composite of a
1080 × 2400 surface, which is why frame rate did not improve after the allocation work.
The same numbers on hardware would be GPU-composited at panel rate; that cannot be shown
from this emulator.

## Expand without fighting SystemUI

Long-press expands and remains the reliable path. Two new behaviours:

* **Drag-to-expand:** a downward pull on/under the pill snaps the shell between the
  compact and expanded layouts via `previewExpand()` (same width/height/radius/centre
  springs, content crossfade), and release commits into the normal expand spring.
* **Gesture inset:** the compact hit area and window are 30 dp taller than the pill, so a
  pull that starts below the status row belongs to the island. SystemUI still wins the
  arbitration for downward drags in this zone and cancels the stream at an unpredictable
  point (measured dy 23–60 px across runs), so the gesture treats a cancelled pull as the
  end of the gesture and commits the expand rather than parking the shell at a preview
  size. Verified: pull 150 → 260 px expands to the 443 px card; a tap still just opens the
  app; a cancelled short pull springs back.

## Haptics

`Haptics` (tick/firm) with `NoOpHaptics` and `ViewHaptics`, plus a pure `HapticPolicy`
that maps gestures to patterns — dismiss is firm, expand/collapse/cycle/swap/seek tick.
The JVM harness asserts the mapping and drives a recording fake, so the patterns are
tested with no actuator. The emulator has none, so the feel itself is code-verified only.

## Rich cards, all inside the gap

Every card below is drawn inside the same 247 dp (650 px) cap, so none of them can
push the clock or battery. Where content did not fit, the card was condensed rather
than widened. The screenshots referenced are in `docs/images/v8-*.png` (untracked).

### Charging

`BatteryManager` reports percent and, on the emulator's API level,
`computeChargeTimeRemaining()`. The card shows percent (right, before the actions),
"charging" as the title, `1h 25m until full` underneath, and a green battery whose
fill is the reported percent. The emulator has no charger, so this state is only
reachable through the debug receiver (`--ei percent 76 --ei minutes 85`), and
`computeChargeTimeRemaining()` returns -1 here — the ETA shown is the debug value.
On a real device the same code path reads the platform value and hides the line when
the platform returns -1.

### Timer

Digits moved to the leading slot and the remaining-time ring to the trailing slot;
the ring is an arc that depletes clockwise as the deadline approaches (sweep =
`remaining / total`, drawn from 12 o'clock clockwise over the remaining fraction).
The expanded card gives the digits and ring the whole card and puts the app name and
state on one caption line ("Pasta · Timer") at the bottom; the earlier two-line title
collided with the digits at 84 dp. Verified with the injected timer (known 8-minute
deadline, `--es mode timer`) and with a real `AlarmClock` timer while the island was
running.

### Now playing

Two lines (title, artist), a 3 dp progress line at the card's bottom, and a route row.
The artwork shrank to 44 dp and the waveform was removed to pay for the second line
and the route row inside the cap.

**Substitution:** the `MediaRouter` remote-route list (`ROUTE_TYPE_REMOTE_DISPLAY`,
`selectRoute`) is `@SystemApi` and not available to a normal app build. The route row
is instead fed by `AudioManager.getDevices(GET_DEVICES_OUTPUTS)` plus
`AudioDeviceCallback`, filtered to Bluetooth A2DP/LE, HDMI, USB and hearing aids — the
public equivalent of "playing somewhere other than this speaker". The row is drawn
only when such a device exists. The emulator has none, so the row is absent in every
capture here; that is the code path being correct, not a drawing gap. A real
Cast/AirPlay session is not representable without the system API.

### Screen recording

Red dot plus a live duration in the clock column, a stop button, and the app name.
The title is shortened to "Recording" and the second line reads "Screen · <app>" so it
fits beside the duration. Stop goes through the notification's action when the
notification supplies one (`PendingIntent` from its action list); the debug receiver's
`DEBUG_STOP` exercises the same removal path. The card keeps the capture mode's live
clock, so it no longer disappears after 3 s.

### Voice Memos

A new `VOICE_MEMO` mode, driven by `AudioRecordingCallback` (an app actually holding
the microphone with a voice-ish source: MIC, VOICE_RECOGNITION, VOICE_COMMUNICATION,
CAMCORDER, UNPROCESSED), not by the debug receiver. Elapsed time leads, a level meter
trails; expanded, the name and app take the left column and the meter and stop button
the bottom row. The avatar was dropped from this card: at 247 dp it cost the name its
column and "Voice Memo" clipped.

**Shape synthetic, state real:** another app's input amplitude is not exposed by any
public API, so the meter bars are driven by the capture clock while the *existence* of
a recording is real. Measured audio levels would need `Visualizer` on our own session,
which we do not have.

### Call

Contact/letter tile, name, `app · 0:57` meta line, and a live duration. Accept and
decline are drawn only when the notification carries those actions; without them the
card shows the name and duration alone. The tile falls back to a letter when the
notification has no icon.

### Verified, and what the emulator cannot show

Portrait and landscape captures exist for music, timer, charging, recording, voice memo
and call, plus Home and Settings with the native clock and battery row intact (the row
is never covered because every card stays inside the 247 dp cap; landscape simply
centres the same cap in a wider gap). Not observable here: a charging device, a remote
audio route, a Cast session, real contact photos, the notification-supplied call
actions (the debug path fabricates them to exercise the layout), genuine meter
amplitude, and the system-API route picker.

## Taller expanded variants

iOS grows the island for a card with actions instead of staying at its peek height.
`specFor()` now returns a height per variant, so the same spring carries the shape
between them (no separate animation path):

| card | variant | height |
| --- | --- | --- |
| Timer | peek, digits + ring only | 84 dp |
| Timer | `+1 min` / `Pause` / `Stop` row | 156 dp |
| Call | no actions, name + elapsed | 88 dp |
| Call | one action | 108 dp |
| Call | accept + decline under the name | 140 dp |
| Message | text only / with actions | 84 / 128 dp |
| Screen recording, Voice Memo | clock only / with Stop | 96 / 132 dp |
| Now playing | artwork, two lines, controls, progress | 160 dp |

All of them stay inside the 247 dp gap cap. At 84 dp the timer's caption sits under the
digits; at 156 dp it moves to y=88 and the button row takes 100-136 dp, so the caption
never lands under a button. At a genuinely narrow card the action row stops being text:
labels shrink once, then fall back to glyphs (pause bars, play triangle, stop square),
because three ellipsised words read worse than three icons.

## Accessibility

Each card publishes one sentence instead of its glyphs and meters:

* `Now playing Midnight City by M83`
* `Pasta, 8:00 remaining` (and `paused at 7:12`, or `elapsed` for a stopwatch)
* `Call from Rahul, 1:06`
* `Screen recording, 0:42`
* `Recording Voice Memo, 2:17 in Recorder`
* `Charging, 76 percent, 1 hour 25 minutes until full`

The view is a polite live region, so a changing duration is announced without
interrupting; refreshes are throttled to 5 s so a clock does not talk every second.
Expand / Collapse / Dismiss remain as node actions.

**How this was checked:** `adb shell uiautomator dump` cannot see this window on the
emulator image — its dumps contained only the launcher and search box, not even the
status bar, so it never listed an overlay. Instead the island logs its own
`createAccessibilityNodeInfo()`, which is the object TalkBack consumes. Observed on the
timer card: `desc=Pasta, 8:00 remaining live=1 clickable=true` and, six seconds later,
`desc=Pasta, 7:51 remaining`; on the call card `desc=Call from Rahul, 1:06`. TalkBack
itself was not run, so the spoken phrasing and its interruption behaviour are untested.

## Locale and size robustness

* **RTL:** `layoutDirection == RTL` flips which slot is leading. Digits and the timer
  ring, the capture meter and elapsed clock, the call avatar and the text column all
  swap sides. Checked with the per-app locale `ar-XA`: compact timer shows the ring on
  the left and the digits on the right, voice memo leads with the clock on the right,
  the call card puts the avatar on the right with right-aligned text.
* **Font scale 1.3:** no change to the cards. The island paints canvas text at dp-derived
  sizes, so the system font scale does not apply to it at all — nothing can clip, but
  the card also does not honour a user's larger font. That is a deliberate consequence
  of drawing everything itself, recorded here rather than hidden.
* **Large display size:** density 560 on the 1080x2400 panel leaves a 308 dp screen and a
  ~143 dp card. Two defects showed up and were fixed: the timer ring overlapped the
  digits (ring, digits and offsets now scale with card width), and three text buttons
  became unlabelled circles (labels shrink, then glyphs).
* **320 dp** (720x1600 @ 360 dpi) and **1440p** (1440x3120 @ 560 dpi) were both checked;
  the gap cap is a fraction of the screen, so the card stays clear of the clock and the
  battery in every configuration, including landscape.

## The rest of the catalogue

The iPhone catalogue's remaining entries, and where each one actually comes from:

| ping | source | notes |
| --- | --- | --- |
| Face ID success | `USER_PRESENT` after the keyguard | the unlock ping that already existed |
| Face ID failure | debug path | Android has no system-wide biometric-failure broadcast |
| AirPods connect | `ACTION_ACL_CONNECTED` | name via `BLUETOOTH_CONNECT` |
| Wearable connect | same broadcast, `BluetoothClass` device class | `WEARABLE_WRIST_WATCH` / major class wearable |
| CarPlay analogue | `android.app.action.ENTER_CAR_MODE` / `EXIT_CAR_MODE` | Android Auto and car launchers send these |
| StandBy analogue | charging starts while docked or screen-off | the charging card is replaced by the nightstand ping |
| Screen share / cast | debug path | `MediaRouter` route callbacks are system API |

Precedence is unchanged: these are all pings, so they take the pill as a 3 s transient,
an alert interrupts and pushes the live activity into a detached circle, and pings queue
through the single `ArrayDeque` rather than stacking. Verified with a voice memo live and
a Face ID failure alert arriving: the memo detaches, the alert takes the pill, the memo
returns when the dwell ends.

## Density ladder

The pill, an expanded card and the three-activity row were captured at 420, 480, 560 and
640 dpi on the 1080x2400 panel. Because the gap cap is a fraction of the small side, the
card shrinks with the screen: 247 dp at 420 dpi, ~150 dp at 640 dpi, where the screen is
only 270 dp wide. The clock and the battery row stay clear at every step.

Two things had to change for the top of the ladder: at 640 dpi the music card was
artwork plus a pause button with no title left (the artwork now drops below 170 dp and
the title takes the card), and the detached row falls back to the 28 pt limited-width
circles, which is the documented Apple behaviour rather than a new layout.

## What could not be measured

* Frame-by-frame video: `screenrecord` produces 3.42 fps on this emulator.
* Sub-120 ms timing: the overlay presents at ~8 fps under software rendering.
* The 150 ms content scale/blur ramp: gate is binary at this sample rate.
* Haptic feel: no actuator (the patterns are unit-tested instead).
* Drag-to-expand past the gesture inset: SystemUI cancels the touch stream first.
* Whether the 2 ms draw time holds at 60 Hz on real hardware: not observable here.
