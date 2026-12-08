#!/bin/bash
# JVM harness for the pure island logic (no device, no Android framework).
# Compiles IslandFit/IslandMode/IslandMotion/ClockTimeline/Spring/Haptics/IslandTheme plus the
# test file with the Kotlin compiler already in the Gradle cache, then runs it.
set -e
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
C="$HOME/.gradle/caches/modules-2/files-2.1"
pick() { ls "$C/$1/$2"/*/*.jar 2>/dev/null | tail -1; }

STD=$(pick org.jetbrains.kotlin/kotlin-stdlib 2.1.0)
COMP=$(pick org.jetbrains.kotlin/kotlin-compiler-embeddable 2.1.0)
SCRIPT=$(pick org.jetbrains.kotlin/kotlin-script-runtime 2.1.0)
TROVE=$(ls "$C/org.jetbrains.intellij.deps/trove4j"/*/*/*.jar 2>/dev/null | tail -1)
ANN=$(ls "$C/org.jetbrains/annotations"/*/*/*.jar 2>/dev/null | tail -1)
CORO=$(ls "$C/org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm"/*/*/*.jar 2>/dev/null | tail -1)

if [ -z "$STD" ] || [ -z "$COMP" ]; then
  echo "Kotlin 2.1.0 compiler not found in the Gradle cache; run a Gradle build once first." >&2
  exit 1
fi

SRC="$ROOT/android/app/src/main/java/com/dynamicdroid/app"
OUT="${TMPDIR:-/tmp}/dynamicdroid-tests.jar"

# Hard rule: nothing in the app paints the status-bar band. No status-bar colour, no dim/scrim
# behind the island window, no window background. Checked here so it cannot creep back in.
if grep -rnE "statusBarColor|FLAG_DIM_BEHIND|setDimAmount|dimAmount" "$ROOT/android/app/src/main"; then
  echo "FAIL: the island paints the status bar (matches above)." >&2
  exit 1
fi
java -cp "$COMP:$STD:$SCRIPT:$TROVE:$ANN:$CORO" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -classpath "$STD" \
  "$SRC/IslandFit.kt" "$SRC/IslandMode.kt" "$SRC/IslandMotion.kt" "$SRC/ClockTimeline.kt" \
  "$SRC/Spring.kt" "$SRC/Haptics.kt" "$SRC/IslandTheme.kt" \
  "$ROOT/android/tests/ClockMotionTest.kt" \
  -d "$OUT"
java -cp "$OUT:$STD" com.dynamicdroid.app.ClockMotionTestKt
