#!/usr/bin/env bash
# Headless Android emulator for the SignalBench app on cap (KVM, no window).
#
#   tools/emulator.sh start     create the AVD if needed, boot it headless, wait for boot
#   tools/emulator.sh install   build (unless NO_BUILD=1) and install the debug APK, grant permissions, launch
#   tools/emulator.sh shot NAME save a screenshot to tools/screens/NAME.png
#   tools/emulator.sh stop      shut the emulator down
#   tools/emulator.sh status
#
# For interactive use from another machine: the emulator listens on adb port 5555 (localhost);
# forward it over SSH (ssh -L 5555:localhost:5555 cap) and run scrcpy / adb on that machine.
# The console port is 5554 (localhost only).
set -euo pipefail
. "$HOME/Apps/android-env.sh"
here="$(cd "$(dirname "$0")/.." && pwd)"
AVD="${AVD:-sb36}"
IMG="system-images;android-36;google_apis;x86_64"
SERIAL="emulator-5554"
APP="com.example.myapplication3"
log="${TMPDIR:-/tmp}/sb-emulator.log"

adb_() { adb -s "$SERIAL" "$@"; }

case "${1:-}" in
  start)
    if ! avdmanager list avd -c | grep -qx "$AVD"; then
      echo no | avdmanager create avd -n "$AVD" -k "$IMG" -d pixel_6 --force
    fi
    if adb devices | grep -q "^$SERIAL"; then echo "already running"; exit 0; fi
    nohup emulator -avd "$AVD" -port 5554 -no-window -no-audio -no-boot-anim \
      -gpu swiftshader_indirect -accel on -no-snapshot-save > "$log" 2>&1 &
    echo "booting (log: $log)…"
    adb wait-for-device
    until [ "$(adb_ shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do sleep 2; done
    adb_ shell settings put global window_animation_scale 0
    adb_ shell settings put global transition_animation_scale 0
    adb_ shell settings put global animator_duration_scale 0
    adb_ shell input keyevent 82 || true   # dismiss the lock screen
    echo "booted"
    ;;
  install)
    cd "$here"
    [ "${NO_BUILD:-0}" = 1 ] || ./gradlew assembleDebug --console=plain -q
    adb_ install -r -g app/build/outputs/apk/debug/app-debug.apk
    adb_ shell am start -n "$APP/.MainActivity"
    ;;
  shot)
    mkdir -p "$here/tools/screens"
    adb_ exec-out screencap -p > "$here/tools/screens/${2:?name}.png"
    echo "$here/tools/screens/$2.png"
    ;;
  stop)
    adb_ emu kill || true
    ;;
  status)
    adb devices
    ;;
  *)
    sed -n '2,13p' "$0"; exit 1 ;;
esac
