# Dynamic Droid

An Android Dynamic Island: a single spring-driven overlay that lives in the camera gap,
never over the clock or the battery, and grows into the live cards an iPhone would show.

## What it is

One overlay window hosts every state. The pill, the detached circles and the expanded
cards are the *same* shape springing between footprints — a swap morphs the outgoing
activity into the circle it becomes, so only one shape exists mid-flight. No
`Animator` APIs: every gesture can interrupt any animation, at any point.

It is wired to real OS sources rather than a demo loop:

| signal | source |
| --- | --- |
| now playing | notification listener + `MediaSession`, with transport and a seek bar |
| call | call-style notifications; accept/decline only when the notification carries them |
| timer | `AlarmClock`/chronometer notifications, digits + depleting ring |
| charging | `BATTERY_CHANGED` plus `computeChargeTimeRemaining()` |
| capture | `AudioRecordingCallback` (voice memo) and the screen-capture notification |
| volume / brightness | settings-provider observer (the hardware keys write there) |
| mic / camera in use | `AudioRecordingCallback`, `CameraManager` availability |
| Bluetooth, wearable, car mode | ACL broadcasts with the device class, `ACTION_ENTER_CAR_MODE` |
| hotspot, ringer, low battery | tethering callback (reflective), ringer broadcasts, battery thresholds |

## How to run

1. Open `android/` in Android Studio (SDK 35) and install on a device or emulator.
2. Grant **Display over other apps**, **Notification access**, and — for taps on the
   status-bar strip — enable the app's accessibility service ("Allow tapping over the
   status bar").
3. Tap **Start Dynamic Island**. Long-press the pill to expand, swipe up to collapse or
   dismiss, swipe sideways to cycle activities.

Debug builds also accept adb broadcasts for every state:

```sh
adb shell am broadcast -n com.dynamicdroid.app/.DebugActivityReceiver \
    -a com.dynamicdroid.app.DEBUG_ACTIVITY --es id music --es mode music
# modes: music, call, timer, message, charging, recording, voicememo,
#        faceid, facefail, airpods, watch, airdrop, car, standby, cast, ...
# extras: --ei elapsed 65  --ei percent 76 --ei minutes 85  --es actions "Accept|Decline"
# remove: --ez remove true --es id music
```

Build and test:

```sh
cd android
./gradlew :app:assembleDebug            # or the IDE
bash tests/run.sh                       # JVM harness for the pure motion/clock logic
```

`Sources/IslandUI` keeps the SwiftUI original of the same springs (built with
[Skip](https://skip.tools)); `android/` is the hand port that ships today. This Mac's
Swift 5.7 cannot run the current Skip CLI, so `skip export` is not part of the build.

## The settings screen

The app is an iOS-Settings grouped list: a large title, a live island preview you can tap
to expand, and inset cards for the island switches, behaviour, trigger availability, phone
fit, wallpaper theming and about. It follows the system theme and the system font scale, and
every colour comes from one token set resolved for light or dark.

<table>
<tr>
<td><img src="docs/images/settings/light.png" width="300" alt="Settings in light mode"></td>
<td><img src="docs/images/settings/dark.png" width="300" alt="Settings in dark mode"></td>
</tr>
<tr>
<td align="center">Light</td>
<td align="center">Dark</td>
</tr>
</table>

Scrolling works like iOS Settings: the large title slides away, and rows pass *behind* a
frosted bar under the status bar — a blurred copy of the rows beneath, tinted, with a hairline
at its bottom edge and the small centred title. The blur is drawn by the app's own window, so
the island's overlay still paints nothing in the status-bar band.

<table>
<tr>
<td><img src="docs/images/settings/light-scrolled.png" width="300" alt="Trigger availability in light mode"></td>
<td><img src="docs/images/settings/dark-scrolled.png" width="300" alt="Trigger availability in dark mode"></td>
</tr>
<tr>
<td align="center">Light</td>
<td align="center">Dark</td>
</tr>
</table>

The header preview is the island itself, not a picture, and its card keeps no height of its
own: it is the pill plus even padding, so tapping expands the card with the island's own spring
and collapses it just as tightly. Nothing around it is ever an empty box.

<table>
<tr>
<td><img src="docs/images/settings/preview-expanding.png" width="300" alt="Island preview expanding in the settings header"></td>
<td><img src="docs/images/settings/preview-expanded.png" width="300" alt="Island preview expanded in the settings header"></td>
<td><img src="docs/images/settings/font-1.3x.png" width="300" alt="Settings at font scale 1.3"></td>
</tr>
<tr>
<td align="center">Preview, mid-expand</td>
<td align="center">Preview, expanded</td>
<td align="center">Font scale 1.3&times;</td>
</tr>
</table>

## Card catalogue

Widths are always capped by the camera gap, so no card can reach the status zones.

| state | pill content | expanded content | expanded height |
| --- | --- | --- | --- |
| Now playing | artwork + waveform | artwork, title, artist, controls, elapsed/remaining, progress hairline, route row | 160 dp |
| Call | phone glyph + duration | avatar, `app · duration`, name, accept/decline when supplied | 88 / 108 / 140 dp |
| Timer | digits + depleting ring | digits, ring, `title · state` caption; `+1 min`/`Pause`/`Stop` row when supplied | 84 / 156 dp |
| Message | letter tile + text | avatar, app, name, full text | 84 / 128 dp |
| Charging | bolt | percent, time until full, green battery fill | 84 dp |
| Screen recording | red dot + duration | "Recording", duration, `Screen · app`, stop button | 96 / 132 dp |
| Voice memo | duration + level meter | name, app, duration, meter, stop button | 96 / 132 dp |
| Navigation | turn arrow + distance | arrow, instruction, ETA | 84 dp |
| Volume / brightness | glyph + thin level bar | — (bar presentation) | — |
| Pings | one glyph, 36.67 pt circle | — | 3 s dwell |
| Detached row | up to two 36.67 pt circles beside the pill | tap to swap, long-press to open the app | — |

Pings: Face ID success and failure, AirPods, a connected wearable, AirDrop, hotspot,
connect, silent, unlock, camera/mic privacy dots, low battery, car mode, StandBy-style
charging idle, and cast/screen-share started.

## What is deliberately not iOS

* **No status bar.** The island never draws a clock, network or battery of its own; the
  native ones stay visible and every width is capped to the gap.
* **AirPlay/Cast routes.** `MediaRouter`'s remote-route API is `@SystemApi`, so the route
  row is fed by public `AudioManager` outputs (Bluetooth/HDMI/USB/hearing aid) and is
  drawn only when one exists. A real Cast session cannot be represented.
* **Face ID failure and cast start** have no public Android broadcast; they are debug
  paths. A failed biometric prompt is an app-local event.
* **Voice memo level meter** is shaped from the capture clock, because another app's
  input amplitude is not exposed. The *state* (an app is recording) is real.
* **Timer action labels** fall back to glyphs on very narrow cards (640 dpi) instead of
  ellipsised words; iOS has more horizontal room for full text there.
* **Text scaling.** The island paints its own text, so the system font scale does not
  apply to card type. Nothing clips, but a user's larger font is not honoured inside the
  island.
* **Haptics** map to Android's patterns rather than the Taptic Engine, and the emulator
  has no actuator, so the feel is unit-tested, not felt.

## Reading

* [`docs/motion-measurements.md`](docs/motion-measurements.md) — the measured record:
  spring tuning, per-frame swap proof, card heights, accessibility, RTL and density
  sweeps, and what could not be measured.
* [`docs/ios-dynamic-island-deep-dive.md`](docs/ios-dynamic-island-deep-dive.md) — the
  research the replica is based on.
