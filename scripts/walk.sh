#!/usr/bin/env bash
# CI 에뮬레이터에서 데모 차량으로 기능을 하나씩 실제로 눌러 봐요(태블릿 가로 → 폰 세로).
set -x
PKG=dev.semanti.scan
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
adb shell settings put system accelerometer_rotation 0
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 0; done
mkdir -p walk
sleep 40
walk() { # 이름
  adb shell rm -rf /sdcard/Android/data/$PKG/files/walk
  adb logcat -c
  adb shell am instrument -w -r $PKG.test/androidx.test.runner.AndroidJUnitRunner > "walk/$1.txt" 2>&1
  adb logcat -d -v time '*:E' > "walk/$1-logcat.txt" 2>/dev/null
  mkdir -p "walk/$1"; adb pull /sdcard/Android/data/$PKG/files/walk "walk/$1" >/dev/null 2>&1
}
walk tablet
adb shell pm clear $PKG
adb shell wm size 1080x2400; adb shell wm density 440; sleep 3
walk phone
adb shell wm size reset; adb shell wm density reset
python3 scripts/walk_report.py walk/tablet.txt walk/phone.txt | tee walk/summary.txt
