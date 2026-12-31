<div align="center">

<img src="docs/screenshots/open-music-card.png" alt="Dynamic Droid open music card with album art, progress bar and playback controls" width="300">

# Dynamic Droid

**Your camera hole, now alive.**

A Dynamic Island for Android. Music, timers, calls, messages, orders and more live at the top of your screen, with liquid spring animations. Or they live in your gesture bar at the bottom.

[**⬇ Download DynamicDroid v4.0.0**](https://github.com/kavinagarwalagarwal-coder/dynamic-island-polish/releases/download/v4.0.0/DynamicDroid-v4.0.0-debug.apk) · Android 8.0+ · 13 languages · [All releases](https://github.com/kavinagarwalagarwal-coder/dynamic-island-polish/releases)

</div>

This is the real app on a Pixel API 35 emulator. Every picture here is a real screen capture, not a mockup.

## What it is

Dynamic Droid is a native Android app. It shows live activities in a small floating island:

- It **grows out of the punch-hole camera** when something starts.
- It **moves on springs** that you can interrupt at any time.
- It **replaces clutter** with one calm place for live updates.
- It is **private**. Notification details stay on your phone. The only network use is the optional public cricket score download.

## Install from the release APK

1. Open the [v4.0.0 APK](https://github.com/kavinagarwalagarwal-coder/dynamic-island-polish/releases/download/v4.0.0/DynamicDroid-v4.0.0-debug.apk) on your phone and tap it.
2. Allow installs from your browser or file manager if Android asks.
3. Open **Dynamic Droid** and follow **Setup**. It walks you through each permission in order:
   - **Notification access** for music, timers, messages, calls and orders.
   - **Allow tapping over the status bar** (accessibility) to host the island above the status bar and to use volume keys.
   - **Display over other apps** as the fallback if you skip accessibility.
   - **Optional:** usage access, Bluetooth and Do Not Disturb access.
4. New versions install over the old one and keep your settings.

On Android 16 or 17 you can also try the Android 17 build from the [latest build release](https://github.com/kavinagarwalagarwal-coder/dynamic-island-polish/releases/latest/download/DynamicDroid-Android17.apk).

## Three styles

| Gesture bar | Camera ring | Pill |
| --- | --- | --- |
| <img src="docs/screenshots/compact-gesture-bar-music.png" alt="Compact gesture bar with music album art at the bottom" width="220"> | <img src="docs/screenshots/camera-ring-style.png" alt="Camera ring style around the punch-hole camera" width="220"> | <img src="docs/screenshots/compact-pill-music.png" alt="Compact pill with music at the top" width="220"> |
| A bar at the bottom, where your gesture handle lives. Cards grow up from it. | A ring around the camera hole. | The classic pill at the top of the screen. |

Switch styles in **Islands → Island style**. The gesture bar falls back to the pill when your phone uses button navigation.

## Features

### Music

<img src="docs/screenshots/open-music-card.png" alt="Open music card with album art, progress and controls" width="240">

Album art, track name, progress and play, previous and next controls. A new track cross-fades the art and blends the tint. Tap the compact pill or bar to open the card.

### Order tracking

<img src="docs/screenshots/order-tracking-card.png" alt="Order tracking card with steps and buttons" width="240">

Delivery, grocery, parcel and ride orders show live steps, an ETA and the track fill. Android 16 apps that send a `ProgressStyle` track map their points straight to the steps. Buttons like **Track order** and **Share ETA** are right on the card.

### Activity stack

<img src="docs/screenshots/activity-stack.png" alt="Activity stack list with Music and Timer" width="240">

Several activities at once? The top one holds the pill and the others wait behind a `+N` count. **Double tap the bar**, or tap the `+N` count, to open the stack list and pick one. Side swipes also cycle activities.

A hold on the island does nothing. It never opens the stack and never triggers Google Assistant or Gemini.

### Settings

<img src="docs/screenshots/settings-screen.png" alt="Dynamic Droid Islands settings page with style picker and live preview" width="240">

Four clear groups: **Styles**, **Live activities**, **Quiet pills** and **Behaviour**. The live preview shows the real island and updates as you change options.

### Lock screen

<img src="docs/screenshots/lock-screen-hidden.png" alt="Lock screen with no island visible, even while music is live" width="240">

The island hides behind the lock screen and when the screen is off. Music can still be playing; nothing shows over your lock screen.

### Also in the app

- **Timers, calls, messages, downloads, charging, alarms and navigation** cards.
- **Live cricket scores** and app live cards.
- **Dot music** player, widgets and live wallpaper.
- **Liquid Glass** wallpaper skin for the open card.
- **Quiet pills:** noisy system chatter stays off the island. There are no ringer, vibrate, silent or Wi-Fi pills.
- **Rules:** app block list, quiet hours and a short cooldown.
- **Phone fit** to move and resize the pill onto your camera.
- **13 languages:** English, Hindi, Spanish, Portuguese (Brazil), French, German, Italian, Dutch, Polish, Russian, Turkish, Indonesian and Japanese.

## Gestures

| Do this | To |
| --- | --- |
| Tap the bar, pill or ring | Open the card (after the short double-tap window) |
| Double tap the bar | Open the activity stack list |
| Tap the `+N` count | Open the activity stack list at once |
| Swipe up | Expand |
| Swipe down | Collapse |
| Swipe sideways | Cycle live activities |
| Hold | Nothing (no stack, no Assistant) |

## What is left out

- No own volume control.
- No ringer, vibrate, silent or Wi-Fi pills.
- No status bar hider.

Notifications still land in your normal shade. The island hides the phone's pop-up banners only if you turn that option on.

## Build from source

Requirements: JDK 17, Android SDK 35+ and Gradle (or use the wrapper in the repo root).

```bash
# Debug APK for the standard flavor
./gradlew -p android :app:assembleStandardDebug

# Unit tests
./gradlew -p android :app:testStandardDebugUnitTest

# Instrumented tests on a running emulator
./gradlew -p android :app:connectedStandardDebugAndroidTest
```

The APK lands in `android/app/build/outputs/apk/standard/debug/app-standard-debug.apk`.

Every push runs GitHub Actions: unit tests, APK builds, render checks on an Android emulator, and compatibility tests on Android 8, 11 and 17. See [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) for architecture and history.

### Screenshots

All screenshots in `docs/screenshots/` come from a real emulator. To capture them again:

```bash
scripts/capture-screenshots.sh --build
```

The script installs the debug build on a Pixel API 35 emulator, posts real demo activities through the debug bridge and saves the captures.

## Design and research notes

- [Design system tokens](docs/DESIGN_SYSTEM.md)
- [Island polish research log](docs/RESEARCH-island-polish.md)
- [Developer notes](docs/DEVELOPMENT.md)

## Security scans

Scan results for the older v2 APK (`app-performance.apk` inside the release zip) from two independent malware scanners:

- [VirusTotal report](https://www.virustotal.com/gui/file/c50be41732d9fc2e0f18ace848ac84a409a7076c78df656a861284666c909476)
- [Koodous report](https://koodous.com/apks/c50be41732d9fc2e0f18ace848ac84a409a7076c78df656a861284666c909476/general-information)

SHA-256 of that v2 APK:

```
c50be41732d9fc2e0f18ace848ac84a409a7076c78df656a861284666c909476
```

## FAQ

**Does it drain the battery?**
The island only animates while something changes. At rest it does not redraw.

**My phone's camera is not in the centre.**
Use **Phone fit** to move and resize the pill. Open cards stay centred.

**Can it hide the phone's own notification pop-ups?**
Yes. Turn on *Hide the phone's pop-up notifications*. Notifications still land in the shade.
