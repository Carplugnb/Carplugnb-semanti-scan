"""기기 안 AI(LiteRT-LM 모델)에게 정비 문제를 풀려서 정비 수첩을 읽기 전과 뒤의 점수를 견줘요.

준비: pip install litert-lm , 모델 파일(.litertlm)
      ./gradlew -q :core:diagCli --args="craft <문제만 모은 파일> json" 의 @@JSON 줄 = 문제마다 붙일 수첩(ctx.json)
쓰기: python run.py 모델.litertlm                 # 수첩 없이
      python run.py 모델.litertlm ctx.json        # 수첩과 함께
"""
import collections, json, pathlib, random, sys

import litert_lm as L
from litert_lm import interfaces as I

HERE = pathlib.Path(__file__).parent
rows = [l.rstrip("\n").split("\t") for l in open(HERE / "questions.tsv", encoding="utf-8") if l.strip() and not l.startswith("#")]
if sys.argv[1] == "--list":  # 수첩 찾기에 넣을 문제만 뽑기
    print("\n".join(r[1] for r in rows)); sys.exit()
notes = json.load(open(sys.argv[2], encoding="utf-8")) if len(sys.argv) > 2 else {}
engine = L.Engine(sys.argv[1], backend=I.CPU(thread_count=4), max_num_tokens=4096)
SCHEMA = {"type": "object", "properties": {"why": {"type": "string", "maxLength": 160}, "answer": {"type": "string", "enum": list("ABCD")}}, "required": ["why", "answer"], "additionalProperties": False}
score = collections.defaultdict(list)
for i, (area, q, right, *wrong) in enumerate(rows):
    options = [right, *wrong]
    random.Random(1000 + i).shuffle(options)  # 보기 순서는 문제마다 늘 같게
    note = notes.get(str(i), "")
    system = "너는 자동차 정비사야. " + ("아래 정비 수첩을 읽고 문제에" if note else "문제를 읽고") + " 가장 알맞은 보기 하나를 골라. 이유를 한 문장으로 먼저 쓰고 답을 골라."
    user = (f"[정비 수첩]\n{note}\n\n" if note else "") + f"문제: {q}\n" + "\n".join(f"{'ABCD'[k]}. {o}" for k, o in enumerate(options))
    chat = engine.create_conversation(system_message=system, sampler_config=I.SamplerConfig(top_k=40, top_p=0.95, temperature=0.1, seed=1), max_output_tokens=200,
                                      constrained_decoding_config=I.ConstrainedDecodingConfig(enable=True, provider=I.LiteRtLmConstraintProviderType.LL_GUIDANCE))
    text = "".join(p.get("text", "") for p in chat.send_message(user, response_format=I.ResponseFormat.json(SCHEMA)).get("content", []))
    chat.close()
    try: ok = options["ABCD".index(json.loads(text)["answer"])] == right
    except Exception: ok = False
    score[area].append(ok)
    if not ok: print("틀림", i, q, "→", text[:160])
total = [x for v in score.values() for x in v]
print({k: f"{sum(v)}/{len(v)}" for k, v in score.items()})
print(f"{sum(total)}/{len(total)} ({100 * sum(total) / len(total):.1f}점)")
