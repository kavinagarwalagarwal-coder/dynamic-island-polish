#!/usr/bin/env bash
# Capture real DynamicDroid screenshots from an Android emulator.
#
# The screenshots in docs/screenshots/ come from this script. It installs the debug build on a
# booted emulator (Pixel API 35 by default), enables the island overlay and accessibility host,
# posts real demo activities through the app's debug bridge, and saves screen captures.
#
# Usage:
#   scripts/capture-screenshots.sh              # use the connected emulator, or start Pixel35
#   scripts/capture-screenshots.sh --build      # also build the debug APK first
#   AVD=Pixel35 scripts/capture-screenshots.sh
#
# Requires: adb and the Android emulator on PATH or under ~/Library/Android/sdk.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
ADB="${ADB:-$SDK/platform-tools/adb}"
EMULATOR="${EMULATOR:-$SDK/emulator/emulator}"
AVD="${AVD:-Pixel35}"
APK="$ROOT/android/app/build/outputs/apk/standard/debug/app-standard-debug.apk"
OUT="$ROOT/docs/screenshots"
PKG="io.github.kavinagarwalagarwal.dynamicdroid"
SERVICE="$PKG/com.dynamicdroid.app.IslandOverlayService"
RECEIVER="$PKG/com.dynamicdroid.app.DebugActivityReceiver"

STARTED_EMULATOR=0
if [ "${1:-}" = "--build" ] || [ ! -f "$APK" ]; then
  echo "Building the debug APK..."
  (cd "$ROOT" && ./gradlew -p android :app:assembleStandardDebug --console=plain)
fi

if ! "$ADB" devices | grep -q "device$"; then
  echo "Starting emulator $AVD..."
  "$EMULATOR" -avd "$AVD" -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect \
    > "${TMPDIR:-/tmp}/dd-capture-emulator.log" 2>&1 &
  STARTED_EMULATOR=1
fi

"$ADB" wait-for-device
for _ in $(seq 1 60); do
  [ "$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break
  sleep 5
done

# Screen size and density, so taps scale with the emulator's display.
SIZE="$("$ADB" shell wm size | tr -d '\r' | sed 's/.*: //')"
W="${SIZE%x*}"; H="${SIZE#*x}"
tap() { "$ADB" shell input tap "$(( W * $1 / 1000 ))" "$(( H * $2 / 1000 ))"; }

bc()  { "$ADB" shell am broadcast -a com.dynamicdroid.app.DEBUG_ACTIVITY -n "$RECEIVER" "$@" > /dev/null; }
svc() { "$ADB" shell am start-foreground-service -n "$SERVICE" "$@" > /dev/null; }
demo()     { bc --es mode "$1" --es id "$2"; }
expanded() { svc --es demo "$1" --ez expand true --es id "$2"; }
remove()   { bc --es id "$1" --ez remove true; }
style()    { bc --es style "$1"; sleep 1; }
shot()     { mkdir -p "$OUT"; "$ADB" exec-out screencap -p > "$OUT/$1.png"; echo "  saved $1.png"; }

# Fresh install: clean preferences, onboarding state and permissions.
"$ADB" uninstall "$PKG" > /dev/null 2>&1 || true
"$ADB" install "$APK" > /dev/null
"$ADB" shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS
"$ADB" shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow
# Gesture navigation, so the gesture bar style shows its bottom bar.
"$ADB" shell settings put secure navigation_mode 2
# Turn the 60-second cooldown off, so back-to-back demo scenes each show at once.
"$ADB" shell "run-as $PKG sh -c 'mkdir -p shared_prefs; printf \"%s\n\" \"<?xml version=\\\"1.0\\\" encoding=\\\"utf-8\\\" standalone=\\\"yes\\\" ?>\" \"<map>\" \"    <boolean name=\\\"cooldown_on\\\" value=\\\"false\\\" />\" \"</map>\" > shared_prefs/island_customization.xml'"
# Accessibility host: puts the island above the status bar so taps reach it.
"$ADB" shell settings put secure enabled_accessibility_services "$PKG/com.dynamicdroid.app.IslandAccessibilityService"
"$ADB" shell settings put secure accessibility_enabled 1

"$ADB" shell input keyevent KEYCODE_HOME
svc
sleep 3
"$ADB" shell dumpsys window windows | grep -q "ty=ACCESSIBILITY_OVERLAY" || {
  # Enabling the service can need a re-toggle before Android binds it.
  "$ADB" shell settings put secure enabled_accessibility_services ""
  sleep 1
  "$ADB" shell settings put secure enabled_accessibility_services "$PKG/com.dynamicdroid.app.IslandAccessibilityService"
  sleep 3
}

echo "Capturing..."
KEYS="bar-music pill-music music-card order-card stack-music stack-timer ring-music lock-music"

# 1. Compact gesture bar with music art.
style GESTURE_BAR
demo music bar-music
sleep 3
shot compact-gesture-bar-music

# 2. Compact pill with music art.
remove bar-music; sleep 1
style PILL
demo music pill-music
sleep 3
shot compact-pill-music

# 3. Open music card with controls.
remove pill-music; sleep 1
expanded music music-card
sleep 3
shot open-music-card

# 4. Order tracking card with steps and buttons.
remove music-card; sleep 1
expanded order order-card
sleep 3
shot order-tracking-card

# 5. Activity stack list: two live activities, then tap the +1 bubble on the pill's edge.
remove order-card; sleep 1
demo music stack-music; sleep 1
demo timer stack-timer; sleep 3
tap 816 32
sleep 2
shot activity-stack

# 6. Camera ring style.
remove stack-music; remove stack-timer; sleep 1
style CAMERA_RING
demo music ring-music
sleep 3
shot camera-ring-style

# 7. Lock screen: a live activity is running, but the island hides behind the keyguard.
"$ADB" shell locksettings clear --old 1234 > /dev/null 2>&1 || true
"$ADB" shell locksettings set-pin 1234 > /dev/null 2>&1 || true
"$ADB" shell input keyevent KEYCODE_SLEEP; sleep 1
"$ADB" shell input keyevent KEYCODE_WAKEUP; sleep 2
shot lock-screen-hidden
"$ADB" shell input swipe "$(( W / 2 ))" "$(( H * 83 / 100 ))" "$(( W / 2 ))" "$(( H * 25 / 100 ))" 250
sleep 1
"$ADB" shell input text 1234; "$ADB" shell input keyevent 66; sleep 2
"$ADB" shell locksettings clear --old 1234 > /dev/null 2>&1 || true

# 8. Settings screen (Islands page), with the live island still on top.
"$ADB" shell input keyevent KEYCODE_HOME
remove ring-music; sleep 1
style PILL
demo music settings-music
sleep 2
"$ADB" shell am start -n "$PKG/com.dynamicdroid.app.MainActivity" > /dev/null
sleep 8           # First Compose frame can take a few seconds on a cold emulator.
tap 840 97        # Skip the first-run tour if it shows.
sleep 2
tap 380 916       # Islands tab in the bottom bar.
sleep 2
shot settings-screen

# Tidy up the demo cards and stop the overlay.
for k in $KEYS settings-music; do remove "$k"; done
sleep 1
"$ADB" shell am stopservice -n "$SERVICE" > /dev/null 2>&1 || true

if [ "$STARTED_EMULATOR" = "1" ]; then
  "$ADB" emu kill > /dev/null 2>&1 || true
fi
echo "Done. Screenshots are in docs/screenshots/."
