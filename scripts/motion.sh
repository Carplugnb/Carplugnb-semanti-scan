#!/usr/bin/env bash
# 에뮬레이터에서 애니메이션을 켠 채 화면 전환을 녹화해요. 사용법: motion.sh [tablet|phone]
set -x
PKG=dev.semanti.scan
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
adb shell settings put system accelerometer_rotation 0
adb shell settings put global hide_error_dialogs 1
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 1; done
if [ "$1" = phone ]; then adb shell wm size 1080x2400; adb shell wm density 440; fi
sleep 45
mkdir -p motion
adb shell pm clear $PKG
adb shell am instrument -w -r -e class $PKG.MotionTest $PKG.test/androidx.test.runner.AndroidJUnitRunner > motion/run.txt 2>&1
adb pull /sdcard/Android/data/$PKG/files/motion motion/ >/dev/null 2>&1
for f in $(adb shell ls /sdcard | tr -d '\r' | grep "\.mp4$"); do adb pull "/sdcard/$f" "motion/motion/$f" >/dev/null 2>&1; done
python3 scripts/walk_report.py motion/run.txt | tee motion/summary.txt
ls -la motion/motion
