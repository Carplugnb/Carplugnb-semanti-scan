#!/usr/bin/env bash
# 에뮬레이터에서 데모 차량으로 기능을 하나씩 실제로 눌러 봐요. 사용법: walk.sh [tablet|phone] (안 적으면 둘 다)
set -x
PKG=dev.semanti.scan
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
adb shell settings put system accelerometer_rotation 0
# 느린 에뮬레이터에서 런처가 '응답 없음' 창을 띄워 앱을 가리는 일이 있어요
adb shell settings put global hide_error_dialogs 1
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 0; done
mkdir -p walk
sleep 40
walk() { # 이름
  adb shell pm clear $PKG
  adb shell rm -rf /sdcard/Android/data/$PKG/files/walk
  adb logcat -c
  # 움직임 녹화(MotionTest)는 scripts/motion.sh 가 따로 해요
  adb shell am instrument -w -r -e notClass $PKG.MotionTest $PKG.test/androidx.test.runner.AndroidJUnitRunner > "walk/$1.txt" 2>&1
  adb logcat -d -v time '*:E' > "walk/$1-logcat.txt" 2>/dev/null
  mkdir -p "walk/$1"; adb pull /sdcard/Android/data/$PKG/files/walk "walk/$1" >/dev/null 2>&1
}
done_list=()
if [ "${1:-tablet}" = tablet ]; then walk tablet; done_list+=(walk/tablet.txt); fi
if [ "${1:-phone}" = phone ]; then
  adb shell wm size 1080x2400; adb shell wm density 440; sleep 3
  walk phone; done_list+=(walk/phone.txt)
  adb shell wm size reset; adb shell wm density reset
fi
python3 scripts/walk_report.py "${done_list[@]}" | tee walk/summary.txt
