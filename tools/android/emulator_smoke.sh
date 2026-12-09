#!/usr/bin/env bash
# Smoke-test a PSXRecomp debug APK on a running emulator or device (adb).
#
#   tools/android/emulator_smoke.sh APK DISC_DIR PACKAGE OUT_DIR
#
# DISC_DIR holds psxrecomp-smoke.cue/.bin (tools/android/make_smoke_disc.py).
# Records, in OUT_DIR: device.txt, install.txt, picker.png, game-1.png,
# game-2.png, game-input.png, game-touch.png, docs-1.png, picker-game.png, logcat.txt and steps.txt (one "stage=result" line per step).
# Every step runs even when an earlier one fails, so the report shows where
# the chain stops. The disc is copied with run-as, which needs a debug APK.
set -u
APK="$1" DISC_DIR="$2" PKG="$3" OUT="$4"
mkdir -p "$OUT"
STEPS="$OUT/steps.txt"
: > "$STEPS"
step() { echo "$1=$2" | tee -a "$STEPS"; }
PICKER="$PKG/io.github.psxrecomp.android.DiscPickerActivity"

adb wait-for-device
{
    echo "model=$(adb shell getprop ro.product.model | tr -d '\r')"
    echo "release=$(adb shell getprop ro.build.version.release | tr -d '\r')"
    echo "sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
    echo "abilist=$(adb shell getprop ro.product.cpu.abilist | tr -d '\r')"
} > "$OUT/device.txt"
cat "$OUT/device.txt"
adb logcat -c || true
# The first immersive screen shows a one-time "Viewing full screen" notice
# that takes input; mark it as already seen, as after tapping "Got it".
adb shell settings put secure immersive_mode_confirmations confirmed || true

if adb install -r "$APK" > "$OUT/install.txt" 2>&1; then step install ok; else step install failed; fi
cat "$OUT/install.txt"

adb shell am start -W -n "$PICKER" > "$OUT/start-picker.txt" 2>&1
sleep 10
adb exec-out screencap -p > "$OUT/picker.png" || true
if adb shell pidof "$PKG" > /dev/null 2>&1; then step launch ok; else step launch failed; fi

# File picker with the CHD: drive DocumentsUI through uiautomator.
TOOLS="$(cd "$(dirname "$0")" && pwd)"
adb push "$DISC_DIR/psxrecomp-smoke.chd" /sdcard/Download/psxrecomp-smoke.chd > /dev/null 2>&1
tap() {
    local xy
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    adb pull /sdcard/ui.xml "$OUT/ui.xml" > /dev/null 2>&1 || return 1
    xy="$(python3 "$TOOLS/ui_find.py" "$OUT/ui.xml" "$1")" || return 1
    adb shell input tap $xy
}
picked=failed
if tap '^choose disc$'; then
    sleep 5
    adb exec-out screencap -p > "$OUT/docs-1.png" || true
    if ! tap '^psxrecomp-smoke\.chd$'; then
        tap '^show roots$' && sleep 2 && tap '^downloads?$' && sleep 3 && tap '^psxrecomp-smoke\.chd$'
    fi && picked=ok
    sleep 2
    # Multiple selection may hold the item until Select is pressed.
    tap '^select$' || true
fi
step picker_select "$picked"
sleep 40
adb exec-out screencap -p > "$OUT/picker-game.png" || true

adb shell am force-stop "$PKG"
copied=ok
for file in psxrecomp-smoke.cue psxrecomp-smoke.bin; do
    adb exec-in run-as "$PKG" sh -c "mkdir -p files/discs && cat > files/discs/$file" \
        < "$DISC_DIR/$file" || copied=failed
done
step disc_copy "$copied"

DATA="$(adb shell run-as "$PKG" pwd | tr -d '\r')"
adb shell am start -W -n "$PICKER" \
    --es io.github.psxrecomp.android.DISC "$DATA/files/discs/psxrecomp-smoke.cue" \
    > "$OUT/start-game.txt" 2>&1
sleep 40
adb exec-out screencap -p > "$OUT/game-1.png" || true
sleep 5
adb exec-out screencap -p > "$OUT/game-2.png" || true
# Hold the keyboard key bound to Cross (default keybinds: X) for 4 s and
# capture mid-press: the program lights the Cross box and keys its tone on.
adb shell input keyevent --duration 4000 KEYCODE_X &
sleep 2
adb exec-out screencap -p > "$OUT/game-input.png" || true
wait
# Hold the on-screen Cross button for 4 s (TouchControlsView geometry:
# unit = min(w, h) / 9, Cross centre at (w - 1.9 unit, h - 0.95 unit)).
read -r W H <<< "$(adb exec-out screencap -p | python3 -c 'import sys,struct; d=sys.stdin.buffer.read(24); print(*struct.unpack(">II", d[16:24]))')"
if [ -n "${W:-}" ] && [ -n "${H:-}" ]; then
    read -r CX CY <<< "$(python3 -c "w,h=$W,$H; u=min(w,h)/9; print(int(w-1.9*u), int(h-0.95*u))")"
    adb shell input swipe "$CX" "$CY" "$CX" "$CY" 4000 &
    sleep 2
    adb exec-out screencap -p > "$OUT/game-touch.png" || true
    wait
    step touch_cross "$CX,$CY"
fi
if adb shell pidof "$PKG" > /dev/null 2>&1; then step game_process ok; else step game_process failed; fi
adb shell dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity" \
    > "$OUT/activity.txt" 2>&1 || true

adb logcat -d -v time > "$OUT/logcat.txt" 2>&1 || true
exit 0
