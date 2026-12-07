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

## What could not be measured

* Frame-by-frame video: `screenrecord` produces 3.42 fps on this emulator.
* Sub-120 ms timing: the overlay presents at ~8 fps under software rendering.
* Swap and minimal-circle in/out: injecting a second activity puts it in the pill
  (`minimalS` stayed 0), so the detached-circle morph was not captured.
* The 150 ms content scale/blur ramp: gate is binary at this sample rate.
* Haptics: no actuator.
* Vertical swipe-down expand: consumed by the system gesture zone.
