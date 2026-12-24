#!/usr/bin/env bash
# CI 에뮬레이터에서 데모 차량으로 주요 화면을 찍어요(태블릿 세로 → 다크 → 태블릿 가로 → 폰 세로).
set -x
PKG=dev.semanti.scan
adb install -r app/build/outputs/apk/debug/app-debug.apk
for p in BLUETOOTH_CONNECT BLUETOOTH_SCAN POST_NOTIFICATIONS RECORD_AUDIO ACCESS_FINE_LOCATION; do adb shell pm grant $PKG android.permission.$p || true; done
adb shell settings put global hide_error_dialogs 1   # 런처의 응답 없음 창이 화면을 가리지 않게
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
adb shell settings put system accelerometer_rotation 0
mkdir -p shots
# 에뮬레이터 자체의 "응답 없음" 창 같은 시스템 창을 닫고 찍어요
clean() { adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1; }
shot() { clean; adb shell am start -n $PKG/.ui.MainActivity --es shot "$2" >/dev/null; sleep "${3:-4}"; clean; sleep 1; adb exec-out screencap -p > "shots/$1.png"; }
# 한 줄에 하나: 파일이름 화면 [기다릴 초]
run() { while read -r n s w; do [ -n "$n" ] && shot "$n" "$s" "${w:-3}" </dev/null; done; }
sleep 45; clean

# 태블릿(세로: 픽셀 C 는 원래 방향이 가로라 90도 돌리면 세로)
adb shell wm user-rotation lock 1 || adb shell settings put system user_rotation 1
shot t00-first home 30
shot t00b-notice home#first 3
shot t00c-drive tool:trip#drive 3
run <<'L'
t01-home home
t02-scan scan
t03-scan-codes scan#codes
t04-scan-detail scan#detail
t05-live live 9
t06-live-graph live#graph 9
t07-live-bar live#bar 8
t08-live-pin live#pin 8
t09-select home#select
t10-systems home#systems
t11-pick home#pick
t12-system home#system
t13-tools tools
t14-obd tool:obd:0 6
t15-obd-monitor tool:obd:1
t16-obd-freeze tool:obd:2 5
t17-obd-tests tool:obd:3 5
t18-obd-info tool:obd:4 5
t19-battery tool:battery
t20-nvh tool:nvh:0
t21-nvh-sound tool:nvh:1
t22-nvh-vib tool:nvh:2
t23-actuator tool:actuator
t24-special tool:special
t25-signals tool:signals:0 9
t26-signals-find tool:signals:1
t27-signals-mine tool:signals:2
t28-ecuinfo tool:ecuinfo
t29-truck tool:truck
t30-lookup tool:lookup
t31-manualweb tool:manualweb:0 12
t32-manual-pdf tool:manualweb:1
t32b-notes tool:manualweb:2#note 5
t33-recall tool:recall
t34-utility tool:utility:0
t35-calc tool:utility:1
t36-terms tool:utility:3
t37-ai-start ai#start
t38-ai ai 25
t39-ai-answered ai#answered 6
t40-ai-symptom ai#symptom 14
t41-history tool:history:0
t42-history-ai tool:history:1
t43-report tool:history:2
t44-repair tool:repair
t45-vehicles tool:vehicles
t46-set-link settings#link
t47-set-car settings#car
t48-set-ai settings#ai
t49-set-view settings#view
t50-set-update settings#update
t51-set-log settings#log
t52-set-about settings#about
d01-home dark:home 5
d02-scan dark:scan
d03-live dark:live 8
d04-ai dark:ai 20
L

# 태블릿 가로
adb shell wm user-rotation lock 0 || adb shell settings put system user_rotation 0
sleep 3
run <<'L'
l01-home home 5
l02-scan scan
l03-scan-detail scan#detail
l04-live live 8
l05-live-graph live#graph 9
l06-ai ai 20
l07-ai-start ai#start
l08-obd-tests tool:obd:3
l09-select home#select
l10-systems home#systems
l11-system home#system
l12-actuator tool:actuator
l13-special tool:special
l14-set-ai settings#ai
l15-signals tool:signals:0 8
L

# 폰(세로)
adb shell wm user-rotation lock 0 || adb shell settings put system user_rotation 0
adb shell wm size 1080x2400; adb shell wm density 440
sleep 3
run <<'L'
p01-home home 5
p02-scan scan
p03-scan-codes scan#codes
p04-scan-detail scan#detail
p05-live live 8
p06-live-graph live#graph 8
p07-tools tools
p08-select home#select
p09-systems home#systems
p10-system home#system
p11-pick home#pick
p12-ai-start ai#start
p13-ai ai 20
p14-ai-answered ai#answered 6
p14b-ai-howto ai#howto 6
p15-obd tool:obd:0 5
p16-obd-tests tool:obd:3 5
p17-battery tool:battery
p18-nvh tool:nvh:0
p19-signals tool:signals:0 8
p20-signals-find tool:signals:1
p21-actuator tool:actuator
p22-special tool:special
p23-truck tool:truck
p24-lookup tool:lookup
p25-manual-pdf tool:manualweb:1
p25b-notes tool:manualweb:2 5
p25c-note tool:manualweb:2#note 5
p26-recall tool:recall
p27-utility tool:utility:1
p28-history tool:history:0
p29-report tool:history:2
p30-repair tool:repair
p31-vehicles tool:vehicles
p32-settings settings
p33-set-link settings#link
p34-set-ai settings#ai
p35-set-update settings#update
p36-ecuinfo tool:ecuinfo
L
adb shell wm size reset; adb shell wm density reset
ls -la shots
