#!/usr/bin/env bash
# Opens FireSky on whatever Android adb is connected to, and fails if it stops. Meant for an emulator: it
# uninstalls FireSky when it's done. Build first: ./gradlew assembleDebug assembleDebugAndroidTest assembleRelease
set -euo pipefail
cd "$(dirname "$0")/.."
PKG=com.firesky.launcher
OUT=build/android
mkdir -p "$OUT"
case $(adb shell getprop ro.product.manufacturer) in Amazon*) echo "That's a Fire TV, not an emulator."; exit 1 ;; esac

crashed() { adb logcat -d -b crash | tr -d '\r' > "$OUT/crashes-$1.txt"; grep -q "Process: $PKG\b\|>>> $PKG <<<" "$OUT/crashes-$1.txt"; }
allow() {
  adb shell appops set $PKG GET_USAGE_STATS allow
  for p in READ_LOGS WRITE_SECURE_SETTINGS READ_EXTERNAL_STORAGE; do adb shell pm grant $PKG android.permission.$p || true; done
  adb shell cmd notification allow_listener $PKG/$PKG.MediaListener
  adb shell settings put secure enabled_accessibility_services $PKG/.HomeKey
  adb shell settings put secure accessibility_enabled 1
}
adb logcat -c || true; adb logcat -b crash -c || true

echo "== The tests that need Android"
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w $PKG.test/androidx.test.runner.AndroidJUnitRunner | tee "$OUT/tests.txt"
adb pull "/sdcard/Android/data/$PKG/files" "$OUT/pictures" >/dev/null 2>&1 || true
ok=1
grep -q "^OK (" "$OUT/tests.txt" || ok=0
crashed tests && ok=0
adb uninstall $PKG.test >/dev/null; adb uninstall $PKG >/dev/null

echo "== The release build, which is trimmed, with everything setup gives it"
adb logcat -b crash -c || true
adb install -r app/build/outputs/apk/release/app-release.apk
allow
adb shell am start -W -n $PKG/.MainActivity
sleep 20
for k in DPAD_DOWN DPAD_RIGHT DPAD_RIGHT DPAD_UP DPAD_DOWN; do adb shell input keyevent KEYCODE_$k; sleep 1; done
adb exec-out screencap -p > "$OUT/release.png"
adb shell input keyevent KEYCODE_SLEEP; sleep 4; adb shell input keyevent KEYCODE_WAKEUP; sleep 12
adb exec-out screencap -p > "$OUT/release-after-sleep.png"
adb shell dumpsys accessibility > "$OUT/accessibility.txt"
adb shell "cat /sdcard/Android/data/$PKG/files/home.log" > "$OUT/home.log" 2>/dev/null || true
adb shell pidof $PKG >/dev/null || { echo "FireSky isn't running"; ok=0; }
crashed release && ok=0
adb uninstall $PKG >/dev/null

[ $ok = 1 ] && echo "FireSky opened and stayed open." || { echo "Something stopped. See $OUT."; exit 1; }
