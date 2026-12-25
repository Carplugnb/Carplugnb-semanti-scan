#!/usr/bin/env python3
"""배포할 APK 를 그대로 깔아 켜 보는 검사. 줄이는 빌드(R8)가 꼭 필요한 것까지 덜어 냈거나 라이브러리가 빠졌으면 여기서 걸려요.

쓰는 법: smoke.py 새.apk [견줄 옛.apk [keep]]   (에뮬레이터가 떠 있어야 해요)
옛.apk 를 주면 켜지는 시간을 같은 에뮬레이터에서 견주고, 옛 판 위에 새 판을 덮어 깔아 기록이 남는지도 봐요(keep 이면 이것만). 배포판은 arm64 만 들어 있어서 x86_64 에뮬레이터는 번역해서 돌려요."""
import re, subprocess, sys, time, xml.etree.ElementTree as ET

PKG = "dev.semanti.scan"
def adb(*a, t=120): return subprocess.run(["adb", *a], capture_output=True, text=True, timeout=t).stdout
def sh(c, t=120): return adb("shell", c, t=t)

def nodes():
    for _ in range(4):
        x = adb("exec-out", "uiautomator", "dump", "/dev/tty", t=60); i, j = x.find("<?xml"), x.rfind("</hierarchy>")
        if i >= 0 and j > i:
            try: root = ET.fromstring(x[i:j + 12])
            except ET.ParseError: continue
            out = []
            for n in root.iter("node"):
                b = list(map(int, re.findall(r"-?\d+", n.get("bounds", ""))))
                if len(b) == 4: out.append((n.get("text") or "", n.get("content-desc") or "", (b[0] + b[2]) // 2, (b[1] + b[3]) // 2, n.get("package")))
            return out
        time.sleep(1)
    return []

def find(word, exact=False): return [n for n in nodes() if (word == n[0] if exact else word in n[0] or word in n[1])]
def see(word, secs=40):
    end = time.time() + secs
    while time.time() < end:
        # 시스템의 '응답 없음'·'중지됨' 창만(에뮬레이터의 런처가 꺼질 때가 있어요). 코드 목록에도 '대기'가 있고, 우리 앱이 꺼진 것은 dead() 가 잡아요
        if [n for n in nodes() if n[4] == "android" and (n[0] in ("Wait", "대기", "Open app again") or "has stopped" in n[0])]: sh("input keyevent 4"); time.sleep(1)
        ok = [n for n in nodes() if n[0] == "확인했어요"]     # 처음 안내. 옛 판에서 올라온 사람에게도 한 번 나와요
        if ok: sh(f"input tap {ok[0][2]} {ok[0][3]}"); print("  처음 안내를 읽었어요"); time.sleep(1.5); continue
        # 쓰는 방식도 처음에 한 번 물어요. 이 검사는 스캐너 화면으로 하니까 전문가용으로 들어가요(일반인용은 easy() 로 바꿔 봐요)
        if [n for n in nodes() if n[0] == "어떻게 쓰실 거예요?"]:
            q = [n for n in nodes() if n[0] == "전문가용"]
            if q: n = min(q, key=lambda n: n[3]); sh(f"input tap {n[2]} {n[3]}"); print("  쓰는 방식: 전문가용"); time.sleep(1.5)
            continue
        f = find(word)
        if f: return f
        dead(); time.sleep(0.6)
    shot("fail"); raise SystemExit(f"'{word}' 가 {secs}초 안에 안 보여요. 화면: " + " | ".join(n[0] for n in nodes() if n[0])[:900])
def tap(word, exact=True, lowest=True):
    see(word); f = find(word, exact) or find(word); f = sorted(f, key=lambda n: n[3]); n = f[-1] if lowest else f[0]
    sh(f"input tap {n[2]} {n[3]}"); time.sleep(1.2); print("  누름:", word)
def dead():
    c = adb("logcat", "-d", "-b", "crash")
    if PKG in c: raise SystemExit("앱이 꺼졌어요\n" + c[-4000:])
def shot(name):
    with open(f"smoke-{name}.png", "wb") as f: f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)

def cold(n=6):
    ms = []
    for i in range(n):
        sh(f"am force-stop {PKG}"); time.sleep(1.5); m = re.search(r"TotalTime: (\d+)", sh(f"am start -W -n {PKG}/.ui.MainActivity")); time.sleep(2.5)
        if m: ms.append(int(m[1]))
    ms = sorted(ms[1:]) or [0]; return ms[len(ms) // 2]     # 첫 번은 깔고 나서 준비하느라 느려서 빼요

def ready():
    """안드로이드가 쉬는 동안(밤에 충전할 때) 해 두는 준비를 바로 시켜요. 며칠 쓴 기기에서 켜지는 시간이 이쪽이에요"""
    sh(f"am start -W -n {PKG}/.ui.MainActivity"); time.sleep(12)     # 켜진 뒤 몇 초 있다가 시작 목록(baseline profile)이 등록돼요
    sh(f"am force-stop {PKG}"); print("  준비:", sh(f"cmd package compile -m speed-profile -f {PKG}", t=300).strip()); return cold()

def install(apk): 
    sh(f"pm uninstall {PKG}"); r = subprocess.run(["adb", "install", "-g", apk], capture_output=True, text=True)
    if "Success" not in r.stdout: raise SystemExit("설치 실패: " + r.stdout + r.stderr)

def start(): sh(f"am force-stop {PKG}"); time.sleep(1.5); sh(f"am start -W -n {PKG}/.ui.MainActivity")
def open_app(): start(); see("고장코드 검색", 60)
def easy():
    """일반인용으로 바꿔 첫 화면까지 가요. 마구 누르다가 벌써 일반인용이 돼 있을 수도 있어요"""
    start(); see("환경설정", 60)
    if not find("증상으로 찾기"): tap("환경설정"); tap("쓰는 방식"); tap("일반인용", lowest=False); see("증상으로 찾기")
def records():
    """진단 기록의 두 탭에 적힌 글(위쪽 차량 줄의 전압처럼 늘 바뀌는 것은 빼요)"""
    open_app(); tap("진단 기록"); out = []
    for t in ("고장코드 검색", "AI 진단"): tap(t, lowest=False); time.sleep(2); out += [n[0] for n in nodes() if n[0] and n[4] == PKG and "데모" not in n[0]]
    return out

def keep(new):
    """업데이트하는 사람이 겪는 그대로: 옛 판에서 기록을 남기고 새 판을 덮어 깐 다음 그 기록이 다 보이는지"""
    open_app(); tap("통신 연결"); time.sleep(6); see("고장코드 검색"); tap("고장코드 검색"); see("엔진 ECM", 60); see("동안 검색했어요", 90)
    sh("input keyevent 4"); time.sleep(1.5); tap("AI 진단"); tap("방금 검색한 결과로", exact=False); see("의심 원인", 90); time.sleep(5)
    was = records(); shot("before"); at = [t for t in was if re.search(r"\d+/\d+ \d+:\d+", t)]     # 기록마다 적힌 날짜와 시각
    if len(at) < 2: raise SystemExit("옛 판에 기록이 안 남았어요: " + " | ".join(was))
    r = subprocess.run(["adb", "install", "-r", "-g", new], capture_output=True, text=True)
    if "Success" not in r.stdout: raise SystemExit("덮어 깔기 실패: " + r.stdout + r.stderr)
    now = records(); shot("after"); dead()
    print("  덮어 깔기 앞:", " | ".join(was)); print("  덮어 깔기 뒤:", " | ".join(now))
    if [t for t in at if t not in now]: raise SystemExit("덮어 깔았더니 기록이 없어졌어요")
    print("덮어 깔기: 기록이 그대로예요")

def main():
    new, old = sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else None
    sh("settings put global hide_error_dialogs 1"); sh("svc power stayon true"); sh("wm size 1384x2210"); sh("wm density 320"); sh("settings put system accelerometer_rotation 0"); time.sleep(3)
    if old:
        install(old); adb("logcat", "-b", "crash", "-c")
        if "keep" in sys.argv: keep(new); return
        cold()     # 막 켜진 에뮬레이터는 한동안 느려서, 먼저 재는 쪽이 늘 느리게 나와요. 한 번 버리고 재요(그래도 같은 앱끼리 20%쯤은 오락가락해요)
        a = cold(); a2 = ready(); keep(new)
    install(new); adb("logcat", "-c"); adb("logcat", "-b", "crash", "-c"); b = cold(); b2 = ready()
    print(f"켜지는 시간(가운데 값): 깐 직후 {b}ms · 기기가 준비를 마친 뒤 {b2}ms" + (f" / 견준 판 {a}ms · {a2}ms" if old else ""))
    see("고장코드 검색", 60); tap("통신 연결"); time.sleep(6); see("고장코드 검색"); shot("home")
    tap("고장코드 검색"); see("엔진 ECM", 60); see("동안 검색했어요", 90); tap("고장코드", lowest=False); see("P0300"); shot("scan")   # 어댑터 맞춤 → 전체 검색 → 코드 설명 자료
    sh("input keyevent 4"); time.sleep(1.5); tap("AI 진단"); tap("방금 검색한 결과로", exact=False); see("원인", 90); time.sleep(4); shot("ai")   # 진단 지식과 정비 수첩
    # 일반인용: 줄인 판에도 쉬운 말 자료와 화면이 다 들어 있는지
    easy(); sh(f"am force-stop {PKG}"); time.sleep(1.5); sh(f"am start -W -n {PKG}/.ui.MainActivity"); tap("데모로 둘러보기"); see("빨리 고쳐야 해요", 120); see("엔진이 고르게 돌지 않아요"); shot("easy")
    for _ in range(2): sh("input swipe 690 1500 690 700 400"); time.sleep(1)
    see("정비소에서 이렇게 말해 보세요"); shot("easy2"); dead(); print("ALL OK")

if __name__ == "__main__": main()
