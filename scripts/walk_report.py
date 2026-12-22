"""am instrument -r 출력을 읽어 무엇이 되고 무엇이 안 됐는지 한 줄씩 정리해요."""
import re, sys

bad = 0
for path in sys.argv[1:]:
    text = open(path, encoding="utf-8", errors="replace").read()
    print(f"== {path}")
    tests = {}
    for block in text.split("INSTRUMENTATION_STATUS_CODE:"):
        name = re.search(r"INSTRUMENTATION_STATUS: test=(\S+)", block)
        stack = re.search(r"INSTRUMENTATION_STATUS: stack=(.*?)(?=\nINSTRUMENTATION_STATUS|\Z)", block, re.S)
        if name:
            cur = name.group(1)
            tests.setdefault(cur, None)
            if stack:
                tests[cur] = stack.group(1).strip().splitlines()[0]
    codes = re.findall(r"INSTRUMENTATION_STATUS_CODE: (-?\d+)", text)
    for t, err in tests.items():
        print(("  X  " if err else "  ok ") + t + (f"  <- {err}" if err else ""))
    fails = sum(1 for e in tests.values() if e)
    crash = "Process crashed" in text or "INSTRUMENTATION_FAILED" in text or "shortMsg=" in text
    print(f"  결과: {len(tests) - fails}개 됨, {fails}개 안 됨" + ("  · 앱이 도중에 꺼졌어요" if crash else ""))
    bad += fails + (1 if crash or not tests else 0)
print(f"FAILED {bad}" if bad else "ALL OK")
