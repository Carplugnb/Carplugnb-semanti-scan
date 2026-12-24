#!/usr/bin/env bash
# 기기 안 AI 를 에뮬레이터에서 진짜로 받아 열고 물어봐요(AiTest). 사용법: ai.sh 모델아이디
set -x
PKG=dev.semanti.scan; M=${1:-gemma4-e2b}
mkdir -p walk
V=${VARIANT:-release}   # 배포하는 것과 똑같이 줄인 앱으로 해 봐요(-PtestRelease=true 로 만든 것)
adb install -r app/build/outputs/apk/$V/app-$V.apk
adb install -r app/build/outputs/apk/androidTest/$V/app-$V-androidTest.apk
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
adb shell settings put global hide_error_dialogs 1
adb shell wm size 1384x2210; adb shell wm density 320
adb shell "grep -E 'MemTotal|MemAvailable' /proc/meminfo; grep -m1 flags /proc/cpuinfo; df -h /data"
sleep 30
adb shell pm clear $PKG
adb logcat -c
adb shell am instrument -w -r -e class $PKG.AiTest -e model $M $PKG.test/androidx.test.runner.AndroidJUnitRunner > walk/ai-$M.txt 2>&1
adb logcat -d -v time '*:W' | grep -vE "ziparchive|ClassLoaderContext" > walk/ai-$M-logcat.txt 2>/dev/null
mkdir -p walk/ai; adb pull /sdcard/Android/data/$PKG/files/walk walk/ai >/dev/null 2>&1
python3 scripts/walk_report.py walk/ai-$M.txt | tee walk/summary.txt
cat walk/ai/walk/ai.txt
