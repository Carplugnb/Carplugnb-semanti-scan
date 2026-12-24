#!/usr/bin/env bash
# 에뮬레이터에서 데모 차량으로 기능을 하나씩 실제로 눌러 봐요.
# 사용법: walk.sh [tablet|y700|phone] [walk|keys]   (안 적으면 tablet 과 phone 을 둘 다, 검사는 전부)
#   tablet 1280×900dp(눕힌 큰 태블릿) · y700 692×1105dp(세운 8.8인치 태블릿) · phone 392×872dp
#   ONLY=KeysTest#k03_aiApproval,WalkTest#f04_vehicles 처럼 주면 그것만 해요
set -x
PKG=dev.semanti.scan
part=${2:-all}; mkdir -p walk
case "$part" in walk) pick="-e class $PKG.WalkTest";; keys) pick="-e class $PKG.FirstRunTest,$PKG.KeysTest";; *) pick="-e notClass $PKG.MotionTest,$PKG.BtTest,$PKG.AiTest";; esac   # 움직임 녹화 · 블루투스 · 기기 안 AI 는 scripts/motion.sh · bt.sh · ai.sh 가 따로 해요
if [ -n "$ONLY" ]; then
  want=$(echo "$ONLY" | tr -d ' ' | tr ',' '\n' | { case "$part" in walk) grep '^WalkTest';; keys) grep -E '^(KeysTest|FirstRunTest)';; *) cat;; esac; } | sed "s/^/$PKG./" | paste -sd, -)
  if [ -z "$want" ]; then echo "ALL OK" > walk/summary.txt; exit 0; fi
  pick="-e class $want"
fi
V=${VARIANT:-release}   # 배포하는 것과 똑같이 줄인 앱으로 해 봐요(-PtestRelease=true 로 만든 것)
adb install -r app/build/outputs/apk/$V/app-$V.apk
adb install -r app/build/outputs/apk/androidTest/$V/app-$V-androidTest.apk
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
adb shell settings put system accelerometer_rotation 0
# 느린 에뮬레이터에서 런처가 '응답 없음' 창을 띄워 앱을 가리는 일이 있어요
adb shell settings put global hide_error_dialogs 1
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 0; done
sleep 40
walk() { # 이름
  adb shell pm clear $PKG
  adb shell rm -rf /sdcard/Android/data/$PKG/files/walk
  adb logcat -c
  adb shell am instrument -w -r $pick $PKG.test/androidx.test.runner.AndroidJUnitRunner > "walk/$1.txt" 2>&1
  adb logcat -d -v time '*:E' > "walk/$1-logcat.txt" 2>/dev/null
  mkdir -p "walk/$1"; adb pull /sdcard/Android/data/$PKG/files/walk "walk/$1" >/dev/null 2>&1
}
size() { adb shell wm size "$1"; adb shell wm density "$2"; sleep 3; }
done_list=()
one=${1:-}
if [ -z "$one" ] || [ "$one" = tablet ]; then walk tablet; done_list+=(walk/tablet.txt); fi
if [ "$one" = y700 ]; then size 1384x2210 320; walk y700; done_list+=(walk/y700.txt); fi
if [ -z "$one" ] || [ "$one" = phone ]; then size 1080x2400 440; walk phone; done_list+=(walk/phone.txt); fi
adb shell wm size reset; adb shell wm density reset
python3 scripts/walk_report.py "${done_list[@]}" | tee walk/summary.txt
