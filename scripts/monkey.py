#!/usr/bin/env python3
"""데모 차량으로 아무 데나 마구 눌러서 꺼지거나 멈추는 곳을 찾아요. 쓰는 법: monkey.py 이름 [한 번에 누를 횟수] [씨앗 …]
인터넷은 끊고 해요. 몇 GB 짜리 AI 모델 받기가 눌리지 않게 하고, 오프라인에서도 안 꺼지는지 같이 봐요."""
import os, re, sys, time
import smoke
from smoke import PKG, adb, sh

def main():
    name = sys.argv[1]; n = int(sys.argv[2]) if len(sys.argv) > 2 else 8000; seeds = [int(x) for x in sys.argv[3:]] or [3, 11]
    os.makedirs("walk", exist_ok=True); bad = []
    sh("settings put global hide_error_dialogs 1"); sh(f"pm clear {PKG}")
    for p in ("BLUETOOTH_CONNECT", "BLUETOOTH_SCAN", "POST_NOTIFICATIONS", "RECORD_AUDIO", "ACCESS_FINE_LOCATION"): sh(f"pm grant {PKG} android.permission.{p}")
    adb("logcat", "-b", "crash", "-c"); smoke.open_app(); smoke.tap("통신 연결"); time.sleep(8)
    sh("svc wifi disable"); sh("svc data disable")
    for i, s in enumerate(seeds):
        # 둘째부터는 일반인용 화면에서
        if i: smoke.easy(); print("  일반인용으로", flush=True)
        sh(f"am start -n {PKG}/.ui.MainActivity"); time.sleep(2)
        o = adb("shell", "monkey", "-p", PKG, "-s", str(s), "--throttle", "60", "--pct-syskeys", "0", "--pct-anyevent", "0", "--pct-majornav", "4", "--pct-rotation", "2", "-v", str(n), t=2400)
        with open(f"walk/monkey-{name}-{s}.txt", "w") as f: f.write(o[-300000:])
        hit = re.findall(r"// (?:CRASH|NOT RESPONDING)[^\n]*", o); done = re.search(r"Events injected: (\d+)", o)
        print(f"씨앗 {s}: 누른 수 {done[1] if done else '?'}" + (" · " + " / ".join(hit) if hit else " · 꺼짐 없음"), flush=True)
        # 꺼진 것 없이 일찍 끝났으면 왜 그만뒀는지 남겨요(시스템 쪽 까닭일 때가 많아요)
        if done and int(done[1]) < n and not hit: print("  일찍 끝남: " + " / ".join(x.strip() for x in o.strip().splitlines()[-12:] if x.strip() and not x.startswith("    // ") )[:1200], flush=True)
        if hit or not done: bad.append(s); smoke.shot(f"monkey-{s}")
    c = adb("logcat", "-d", "-b", "crash")
    with open(f"walk/monkey-{name}-crash.txt", "w") as f: f.write(c[-200000:])
    sh("svc wifi enable"); sh("svc data enable")
    print("마구 누르기 ALL OK" if not bad and PKG not in c else f"마구 누르기 FAILED {bad}")

if __name__ == "__main__": main()
