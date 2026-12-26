#!/usr/bin/env bash
# Runs the on-device tests while KEEPING the installed app and its settings
# Extra arguments go to "am instrument", e.g. -e class nz.atboard.LiveTrackingTest#drawsAwkwardBoards
# (connectedAndroidTest would uninstall it). Pictures of the widget go to app/build/shots.
set -euo pipefail
cd "$(dirname "$0")/.."
APP=nz.nextup.widget.debug
./gradlew -q :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

# The tests put the app's settings back themselves; this copy is for when they die halfway.
PREFS=shared_prefs/atboard.xml
SAVED=$(mktemp)
adb exec-out run-as $APP cat $PREFS > "$SAVED" 2>/dev/null || true

HAD=$(adb shell dumpsys package $APP | grep -c 'POST_NOTIFICATIONS: granted=true' || true)
adb shell pm grant $APP android.permission.POST_NOTIFICATIONS
( while sleep 4; do adb shell input keyevent KEYCODE_WAKEUP </dev/null; done ) & AWAKE=$! # polling pauses with the screen off
cleanup() {
    kill $AWAKE 2>/dev/null || true
    adb uninstall $APP.test >/dev/null || true
    adb shell run-as $APP rm -rf files/shots || true
    if grep -q '<map' "$SAVED" && ! diff -q <(sort "$SAVED") <(adb exec-out run-as $APP cat $PREFS | sort) >/dev/null; then
        adb shell am force-stop $APP
        adb shell "run-as $APP sh -c 'cat > $PREFS'" < "$SAVED"
        echo "Settings restored from the script's copy. Open the app once to wake the widget."
    fi
    rm -f "$SAVED"
    [ "$HAD" != 0 ] || adb shell pm revoke $APP android.permission.POST_NOTIFICATIONS || true
}
trap cleanup EXIT

adb shell input keyevent KEYCODE_WAKEUP
OUT=$(adb shell am instrument -w "$@" $APP.test/androidx.test.runner.AndroidJUnitRunner </dev/null); echo "$OUT"
mkdir -p app/build/shots
for f in $(adb shell run-as $APP ls files/shots | tr -d '\r'); do adb exec-out run-as $APP cat "files/shots/$f" > "app/build/shots/$f"; done
grep -q '^OK' <<<"$OUT"
