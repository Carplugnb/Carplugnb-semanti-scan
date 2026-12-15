#!/usr/bin/env bash
# CI 에뮬레이터에서 데모 차량으로 주요 화면을 찍어요(태블릿 가로 → 다크 → 폰 세로).
set -x
PKG=dev.semanti.scan
adb install -r app/build/outputs/apk/debug/app-debug.apk
for p in BLUETOOTH_CONNECT BLUETOOTH_SCAN POST_NOTIFICATIONS RECORD_AUDIO ACCESS_FINE_LOCATION; do adb shell pm grant $PKG android.permission.$p || true; done
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
adb shell settings put system accelerometer_rotation 0
mkdir -p shots
shot() { adb shell am start -n $PKG/.ui.MainActivity --es shot "$2" >/dev/null; sleep "${3:-4}"; adb exec-out screencap -p > "shots/$1.png"; }

# 태블릿(가로)
adb shell settings put system user_rotation 1
shot t00-first home 30
for s in "t01-home home" "t02-scan scan" "t03-live live 9" "t04-tools tools" "t05-snapshot tool:snapshot" "t06-mode06 tool:mode06" \
         "t07-battery tool:battery" "t08-truck tool:truck" "t09-special tool:special" "t10-ecuinfo tool:ecuinfo" "t11-nvh tool:nvh" \
         "t12-history tool:history" "t13-dashboard tool:dashboard 7" "t14-ai ai" "t15-settings settings"; do
  set -- $s; shot "$1" "$2" "${3:-4}"
done
shot t20-dark-home dark:home 5
shot t21-dark-scan dark:scan 4
shot t22-dark-live dark:live 8

# 폰(세로)
adb shell settings put system user_rotation 0
adb shell wm size 1080x2400; adb shell wm density 440
sleep 3
for s in "p01-home home 5" "p02-scan scan" "p03-live live 8" "p04-tools tools" "p05-snapshot tool:snapshot" "p06-settings settings"; do
  set -- $s; shot "$1" "$2" "${3:-4}"
done
adb shell wm size reset; adb shell wm density reset
ls -la shots
