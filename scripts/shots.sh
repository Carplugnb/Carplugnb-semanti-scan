#!/usr/bin/env bash
# CI 에뮬레이터에서 데모 차량으로 주요 화면을 찍어요(태블릿 세로 → 다크 → 태블릿 가로 → 폰 세로).
set -x
PKG=dev.semanti.scan
adb install -r app/build/outputs/apk/debug/app-debug.apk
for p in BLUETOOTH_CONNECT BLUETOOTH_SCAN POST_NOTIFICATIONS RECORD_AUDIO ACCESS_FINE_LOCATION; do adb shell pm grant $PKG android.permission.$p || true; done
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
adb shell settings put system accelerometer_rotation 0
mkdir -p shots
# 에뮬레이터 자체의 "응답 없음" 창 같은 시스템 창을 닫고 찍어요
clean() { adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1; }
shot() { clean; adb shell am start -n $PKG/.ui.MainActivity --es shot "$2" >/dev/null; sleep "${3:-4}"; clean; sleep 1; adb exec-out screencap -p > "shots/$1.png"; }
sleep 45; clean

# 태블릿(세로: 픽셀 C 는 원래 방향이 가로라 90도 돌리면 세로)
adb shell wm user-rotation lock 1 || adb shell settings put system user_rotation 1
shot t00-first home 30
for s in "t01-home home" "t02-scan scan" "t03-live live 9" "t04-tools tools" "t05-snapshot tool:snapshot" "t06-mode06 tool:mode06" \
         "t07-battery tool:battery" "t08-truck tool:truck" "t09-special tool:special" "t10-ecuinfo tool:ecuinfo" "t11-nvh tool:nvh" \
         "t12-history tool:history" "t13-dashboard tool:dashboard 7" "t14-ai ai" "t15-settings settings" "t16-emission tool:emission" "t17-trip tool:trip" "t18-perf tool:perf" "t19-custompid tool:custompid" "t23-repair tool:repair" "t24-jargon tool:jargon" "t25-recall tool:recall" "t26-manualweb tool:manualweb 12" \
         "t27-select home#select" "t28-vehicles tool:vehicles" "t29-utility tool:utility" "t30-actuator tool:actuator" "t31-scan-codes scan#codes" "t32-live-bar live#bar 8" "t33-live-graph live#graph 9" "t34-live-pin live#pin 8" "t35-pick home#pick" "t36-special tool:special" "t37-signals tool:signals 8" "t38-didscan tool:didscan" "t39-actuator tool:actuator" "t40-system home#system" "t41-systems home#systems" "t42-scan-detail scan#detail"; do
  set -- $s; shot "$1" "$2" "${3:-4}"
done
shot t20-dark-home dark:home 5
shot t21-dark-scan dark:scan 4
shot t22-dark-live dark:live 8

# 태블릿 가로
adb shell wm user-rotation lock 0 || adb shell settings put system user_rotation 0
sleep 3
for s in "l01-home home 5" "l02-scan scan" "l03-live live 8" "l04-tools tools" "l05-ai ai" "l06-select home#select" "l07-systems home#systems" "l08-actuator tool:actuator" "l09-scan-detail scan#detail" "l10-graph live#graph 9" "l11-special tool:special" "l12-system home#system"; do
  set -- $s; shot "$1" "$2" "${3:-4}"
done

# 폰(세로)
adb shell wm user-rotation lock 0 || adb shell settings put system user_rotation 0
adb shell wm size 1080x2400; adb shell wm density 440
sleep 3
for s in "p01-home home 5" "p02-scan scan" "p03-live live 8" "p04-tools tools" "p05-snapshot tool:snapshot" "p06-settings settings" "p07-select home#select" "p08-utility tool:utility" "p09-scan-codes scan#codes" "p10-pick home#pick" "p11-special tool:special" "p12-didscan tool:didscan" "p13-signals tool:signals 8" "p14-system home#system" "p15-systems home#systems" "p16-actuator tool:actuator" "p17-scan-detail scan#detail"; do
  set -- $s; shot "$1" "$2" "${3:-4}"
done
adb shell wm size reset; adb shell wm density reset
ls -la shots
