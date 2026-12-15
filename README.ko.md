# Semanti Scan (한국어)

[English](README.md) · 라이선스: [Apache-2.0](LICENSE) · 오픈소스 포트폴리오 프로젝트

ELM327(블루투스·BLE·와이파이·USB 유선)로 차를 진단하고, **Claude 앱이 MCP로 직접 차를 스캔**할 수 있게 해 주는 개인용 안드로이드 앱(태블릿 우선).

```
[태블릿 앱] ─ ELM327 ─ 차
     │  WebSocket (앱이 바깥으로 연결)
     ▼
[Cloudflare Worker 다리] ◀── MCP (Streamable HTTP) ── [Claude 앱 · 커스텀 커넥터]
```

- **B모드(지금)**: Claude 앱 ↔ 다리 ↔ 태블릿. Claude가 도구(전체 스캔, 고장코드, 실시간 데이터, Mode 06, ECU 찾기, 차종 신호, 소리 분석…)를 부르면 태블릿이 차에서 읽어 돌려줘요.
- **A모드(나중)**: 앱 안에서 Claude API 또는 집 서버(Ollama·llama.cpp 같은 OpenAI 호환)를 직접 불러요. **도구는 두 모드가 같은 것**(`core/tools/DiagnosticTools.kt`)을 써요.

## 넣은 기능
- 기기 안 AI(오프라인): 램에 맞춰 Qwen2.5 1.5B / Gemma 4 E2B / E4B 중 추천, 필요할 때 내려받아 LiteRT-LM 으로 돌리고 진단 도구를 직접 불러요
- AI 종합 분석: 고장코드·레디니스·프리즈 프레임·Mode 06·실린더별 실화·센서 전부(조건별 기록)·제조사 신호를 한 번에 모아 Claude가 신호를 엮어 원인을 좁혀요. 제조사가 특수 기능을 막아 둔 차에서도 돼요
- 브랜드별 전체 스캔(현대·기아, 르노, GM, VW 그룹, 토요타, 벤츠), 29비트 CAN 자동 찾기, BMW 확장 주소(실험), 정밀 스캔(모든 주소 훑기·응답 주소 자동 학습)
- 실시간 데이터(스캐너식): 지원 항목 전부에서 골라 숫자·개별 그래프·겹쳐 보기, 멈추고 커서로 되짚기, 마커, CSV 녹화
- 스캐너 기본기: ECU 정보(부품 번호·SW 버전, Mode 09 보정 ID·CVN), 고장코드 스냅샷·발생 횟수, Mode 06 전체 표(불합격·경계선 표시), 이번 주행 모니터(PID 41), 배터리·크랭킹·충전 시험, 연결 없이 코드 찾기, 고객용 진단 리포트(HTML→PDF), 녹화 CSV 다시 보기
- 대형 상용차(J1939) — 24V 주의: 24V 지원 어댑터나 24V→12V 변환 어댑터를 써야 해요(12V 전용은 고장 나요): 트럭·버스·건설기계의 현재/과거 고장(SPN+FMI, 발생 횟수, 경고등), VIN·부품 정보, 실시간 방송 값, 길게 눌러 지우기(DM11). 포터·봉고 같은 소형 상용차는 일반 진단으로 돼요
- 특수 기능: 오일 리셋·SAS 영점·스로틀 학습·EPB·DPF 재생·인젝터 코딩·배터리 등록·TPMS·ABS 공기빼기·변속기 학습 등 메뉴. 정의(JSON)를 불러와야 실행되고, 보안 접근·플래싱·VIN 쓰기는 코드에서 막혀요
- 센서 진단(10초 측정 → 연료 보정·O2·촉매·공회전·MAF·충전 전압 등 일반 기준 판정)
- 스캔 기록·수리 전후 비교, 내 정비 기록(증상·점검·부품·진짜 원인, 재스캔+워밍업으로 검증)
- 강제구동: Mode 08 + 직접 넣은 UDS 2F 정의만(앱에 차종별 정의는 안 들어 있어요), 길게 눌러 실행, 시간 제한, 끝나면 항상 제어권 반환, 에어백 계통 차단
- 도구: 주행 대시보드·HUD 반전·경고, CAN 모니터(읽기 전용), 내 정비지침서 PDF 기기 안 검색, BLE 보조기기 탐색, 소리 분석(NVH)
- 커뮤니티 수리 DB는 코드만 있고 **꺼져 있어요**(다리 `COMMUNITY_ENABLED = "true"` + 앱 `AppGraph.COMMUNITY_OPEN = true` 로 열어요)

## 폴더

| 폴더 | 내용 |
|---|---|
| `core/` | 순수 Kotlin 진단 엔진 — ELM327 통신·응답 해석·ISO-TP, 표준 OBD(01·02·03·04·06·07·09·0A), UDS/KWP 읽기, 읽기 전용 안전장치, 어댑터 맞춤, 전체 스캔, OBDb 차종 신호 해석, NVH(FFT·차수·방향), AI 도구·에이전트, 가상 ELM327(데모 차) |
| `app/` | 안드로이드 앱(Jetpack Compose · Material 3). 블루투스 SPP·BLE·USB 시리얼·와이파이 연결, 다리 서비스, 승인 알림, 화면 |
| `worker/` | Cloudflare Worker + Durable Object 다리(MCP 서버) |

## 안전장치

- AI가 보낼 수 있는 UDS/KWP 요청은 **읽기 전용 목록만** 허용해요(`UdsSafety`). 쓰기(2E)·루틴(31)·보안 접근(27)·리셋(11)·플래싱 등은 코드에서 막혀 있어요.
- 강제구동(2F)은 AI 읽기 목록과 별개예요. 단기 조정(03)만, 끝나면 같은 DID 로 00(제어권 반환)을 꼭 보내고, 최대 30초, 에어백 차단, 화면에서 길게 눌러야 시작해요.
- 고장코드 지우기는 전용 도구로만 되고, **태블릿 화면에서 "길게 눌러 허용"** 해야 실행돼요(60초 안에 안 하면 자동 거부). 차속이 0이 아니면 거부해요.
- 앱에서 직접 지울 때도 1.2초 길게 눌러야 해요.

## 아이패드만으로 빌드·배포하기

1. GitHub에 이 폴더를 저장소로 올려요(공개 저장소).
2. 저장소 **Settings › Secrets and variables › Actions** 에 넣기
   - `CLOUDFLARE_API_TOKEN` (Workers 편집 권한), `CLOUDFLARE_ACCOUNT_ID`
   - `PHONE_TOKEN`, `MCP_SECRET` — 각각 긴 무작위 문자열(예: 1Password·비밀번호 생성기로 40자)
   - **Variables** 탭에 `DEPLOY_BRIDGE` = `true` (이게 있어야 다리 배포 작업이 돌아요)
3. `main` 에 올리면
   - **Android APK** 작업이 `core` 자체 검사 후 APK를 만들어 **Releases › 최신 테스트 빌드**에 `semanti-scan.apk`로 올려요 → 태블릿 브라우저로 받아 설치(로그인 필요 없음)
   - **Bridge** 작업이 다리를 배포해요 → 주소: `https://semanti-scan-bridge.<계정>.workers.dev`
4. 앱 **설정 › AI 다리**에 다리 주소·`PHONE_TOKEN`·`MCP_SECRET` 입력 → **AI 탭**에서 다리 켜기
5. Claude(웹·앱) **Customize › Connectors › Add custom connector** 에 `https://semanti-scan-bridge.<계정>.workers.dev/mcp/<MCP_SECRET>` 추가(인증 없음 — 주소 자체가 비밀이에요)
6. 태블릿 분할 화면: 왼쪽 Semanti Scan, 오른쪽 Claude → "차 전체 스캔하고 문제 정리해 줘"

## 로컬 검사

```bash
# 진단 엔진 (가상 ELM327 로 46개 항목)
gradle :core:selfTest
# 다리
cd worker && npm install && printf 'PHONE_TOKEN=dev-phone-token\nMCP_SECRET=dev-mcp-secret\n' > .dev.vars
npx wrangler dev --port 8799 &  node test/smoke.mjs
```

## 어댑터

| 종류 | 비고 |
|---|---|
| 블루투스(SPP) | ELM327 미니 대부분. 안드로이드 설정에서 먼저 페어링(PIN 1234/0000) |
| BLE | vLinker·OBDLink CX 등. 설정에서 찾기 |
| 와이파이 | 보통 192.168.0.10:35000. 인터넷 없는 와이파이여도 그쪽으로 붙게 처리 |
| USB 유선 | OTG. FTDI·CH340·CP210x·PL2303, 속도 자동 맞춤 |
| 데모 | 가상 기아 차량(P0300·P0171·P0420·C1611, 3번 실린더 실화) |

처음 연결하면 **어댑터 맞춤**(정품/클론 추정, 명령 지원, 응답 속도, 통신 방식, VIN)을 하고 어댑터별로 기억해요. 클론(v1.5 표기)은 확장 진단이 느리거나 일부 안 될 수 있어요.

## 데이터 출처

- 차종별 제조사 신호: [OBDb](https://github.com/OBDb) — CC BY-SA 4.0. 앱 설정에서 저장소 이름(예: `Kia-K5`)으로 내려받아요. 배포·판매할 때는 OBDb 측에 먼저 연락해 달라는 안내가 데이터에 있어요.
- 현대·기아 ECU 주소 후보(`EcuHints`)는 커뮤니티 자료 기준 "후보"예요. 실제 응답으로 확인해요.

## 다음 할 일

- 정비지침서: 직접 열람·저장한 PDF를 앱 안 검색(RAG)으로 → `search_manual` 도구
- 보조기기 드라이버: BLE 배터리 모니터·멀티미터, UVC 내시경·열화상, 무선 섀시 청진기
- 스캔 기록 저장·전후 비교, 주행 HUD, 경고 임계값 알림, EV 배터리 화면

## 라이선스 · 면책

- 코드는 Apache-2.0이에요. 상표·데이터 안내는 [NOTICE](NOTICE)에 있어요.
- 취미·포트폴리오 프로젝트라 보증이 없어요. 운전 중에는 조작하지 마세요. 고장코드를 지우면 레디니스가 초기화되고 실제 고장을 가릴 수 있어요.
- 정비지침서 원문이나 유료 자료를 긁어 온 내용은 저장소에 올리지 않아요. 지침서 검색은 각자 기기 안에서 본인이 저장한 자료로만 해요.
