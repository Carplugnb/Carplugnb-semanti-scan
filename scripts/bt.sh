#!/usr/bin/env bash
# 에뮬레이터에 가상 블루투스 진단기를 붙여, 앱이 진짜 블루투스로 연결하고 진단하는지 봐요(BtTest).
# 진단기(bt_dongle.py)는 컴퓨터에서 돌고, 가상 차는 앱 검사 안에 있어서 adb forward 로 이어요.
set -x
PKG=dev.semanti.scan
mkdir -p walk
V=${VARIANT:-release}   # 배포하는 것과 똑같이 줄인 앱으로 해 봐요(-PtestRelease=true 로 만든 것)
adb install -r app/build/outputs/apk/$V/app-$V.apk
adb install -r app/build/outputs/apk/androidTest/$V/app-$V-androidTest.apk
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
adb shell settings put global hide_error_dialogs 1
adb shell wm size 1384x2210; adb shell wm density 320
adb shell svc bluetooth enable
adb forward tcp:35000 tcp:35000
adb forward tcp:35001 tcp:35001
sleep 30
find /tmp "${XDG_RUNTIME_DIR:-/tmp}" "${TMPDIR:-/tmp}" -maxdepth 1 -name 'netsim*' 2>/dev/null | sort -u | while read -r f; do echo "$f"; case "$f" in *.ini) cat "$f";; esac; done
python3 scripts/bt_dongle.py > walk/dongle.txt 2>&1 &
dongle=$!
for i in $(seq 40); do grep -q READY walk/dongle.txt && break; sleep 1; done
cat walk/dongle.txt
adb shell pm clear $PKG
adb shell rm -rf /sdcard/Android/data/$PKG/files/walk
adb logcat -c
adb shell am instrument -w -r -e class $PKG.BtTest $PKG.test/androidx.test.runner.AndroidJUnitRunner > walk/bt.txt 2>&1
adb logcat -d -v time '*:W' > walk/bt-logcat.txt 2>/dev/null
mkdir -p walk/bt; adb pull /sdcard/Android/data/$PKG/files/walk walk/bt >/dev/null 2>&1
kill $dongle
python3 scripts/walk_report.py walk/bt.txt | tee walk/summary.txt
cat walk/dongle.txt
