# Semanti Scan

**An open-source Android (tablet-first) car diagnostic app for cheap ELM327 adapters — with an MCP bridge so an AI assistant can run the scan for you.**

[한국어 README](README.ko.md) · License: [Apache-2.0](LICENSE) · **Download:** [latest test APK](../../releases/tag/latest)

```
[Tablet app] ── ELM327 (BT / BLE / Wi-Fi / USB) ── car
     │  WebSocket (outbound from the tablet)
     ▼
[Cloudflare Worker bridge] ◀── MCP (Streamable HTTP) ── [Claude app · custom connector]
```

## What it does

Screens, order and wording follow a workshop scan tool: pick the car → pick a system → read codes → watch live data → run a test → clear. The UI is Korean.

### For everyday drivers and for technicians

You choose once at the first start and can switch any time in the settings. Both modes share the same diagnosis and records, so switching does not read the car again.

- **일반인용 (everyday)** — one button, *내 차 점검*, reads the whole car and first answers "can I drive it now?". Then, in everyday Korean: what is wrong, what the suspected part does and how big the repair is, what you can try without tools, and a sentence to say at the workshop. It also has live status, a battery check, drive-and-watch, an inspection preview, recalls and past checks. Functions that send commands to the car are hidden, and refused when an AI asks for them; the AI answers in plain words too. Common questions ("can I keep driving?", "a yellow light came on", "my battery is flat") are answered without an AI, and dangerous ones (smoke, a burning smell, brakes that do not hold) are answered first, before any model runs.
- **전문가용 (technician)** — the scan-tool screens with everything described below.

The plain wording is one file, [`plain_kb.txt`](core/src/main/resources/plain_kb.txt): names and meanings for 128 faults, 27 symptoms and 162 causes, and the answers to common questions. Better words are welcome.

### Diagnosis that reads the car before it talks

*AI 진단* is not a chat box. The app itself reads codes, freeze frame, Mode 06, monitors and live values, groups the codes into problems, and ranks likely causes with the evidence for and against each one. Then it proposes the next check that best splits the remaining causes — a swap test, a visual check, or a test it measures itself (fuel trims at 2,500 rpm, rail pressure, DPF back pressure…) — and re-ranks on the answer. Answers can be undone. Values the app measures only narrow the list; a cause counts as confirmed after a hands-on check, and then the screen shows the repair, what to replace with it and how to verify it. It starts from the codes or from the customer's words ("shakes on cold start", Korean shop slang included), and every step works without any AI.

- **Parts already replaced** — write "swapped the coil, no change" in the customer note, or open a cause and tap *이미 바꾸거나 고쳐 봤어요*: that part drops down the list and its wiring and control unit move up.
- **Tells you what to do, and when** — tests that need a hand (stop the engine, start it now, hold 2,500 rpm, let go) show one big instruction at a time and say it aloud. The app does not count seconds: it watches voltage, RPM and the pedal, or listens when there is no adapter, and moves on when you have done it. If the key is off it asks for it and carries on by itself.
- **Test-drive watch** — while a passenger watches, the app follows fuel trims, temperatures, voltage, rail pressure, misfires and sensor signals that cut out for a moment, records the moment something goes wrong, says it aloud, and starts the diagnosis from that moment; a connected AI can read the recording too. The app suggests it for faults that come and go. It keeps running with the screen off.
- **Its own normal** — every diagnosis keeps the healthy warm-idle values of the car on the device. The next one is compared with what this car usually shows, or, for a new car, with healthy cars of the same model, so a drift is noticed even while the reading is still inside the general range.
- **Photo and voice** — ask with a photo of a spark plug or a connector (needs an AI that reads images), or ask by voice and hear the answer.

**Scored on real repairs.** On 78 published cases that a technician repaired to the end, solved for the first time, the true cause was in the top three 60% of the time, was found by following the app's checks 72% of the time, and no other cause was ever marked as confirmed. On 66 manufacturer bulletins that name the cause, given only the codes and the maker, it was in the top three 76% of the time (48% in the previous version). These are written cases, not cars on the adapter. Scores per batch and the caveats are in [TESTING.md](docs/TESTING.md#실제로-고친-사례로-잰-진단-실력) (Korean).

The AI sits on top of that evidence. How much it is trusted with depends on the model:

| AI | What it does |
|---|---|
| None | Ranking, next checks, measured tests and the customer note all come from the built-in rules |
| On device — Qwen2.5 1.5B | Short questions |
| On device — Gemma 4 E2B | Questions answered from values just read and the shop notebook, understanding the customer's wording, the customer note, summarising a manual page |
| On device — Gemma 4 E4B, Qwen3.5 4B | The above, plus a second opinion on the ranking |
| Claude API or a home server (llama.cpp, Ollama, any OpenAI-compatible) | The above, plus reading more from the car by itself with read-only tools |
| Claude app over MCP | Every tool through the bridge, starting from the diagnosis on the tablet |

**Shop notebook.** The app ships 296 short notes (Korean) covering the scope of Korea's master automotive technician exam — engine, fuel and ignition, diesel, electrical, high voltage, driveline, brakes, chassis, inspection limits, body, and how to diagnose. Each one is written in the order a technician works: the bottom line, what to check first and what each result means, the usual wrong replacement, judgement values, and why. Small models remember this material unreliably, so for every question the app looks up the matching note and has the model answer from it. The same notes open from the ranked causes, from a fault code, and from a searchable tab. The figures are typical values; a service manual wins.

Scores on multiple-choice questions written for this project (not the official exam; questions and runner in [`scripts/ai_exam`](scripts/ai_exam)):

| Gemma 4 E2B | Without notes | With notes |
|---|---|---|
| 121 shop-judgement questions | 79% | 95% |
| 45 basic-theory questions (written after the notebook, scored after filling the gaps they exposed) | 71% | 93% |

Before those gaps were filled the theory score did not move at all (71%): the notebook only helps with what is in it, so corrections and missing topics are the most useful contributions.

On-device models (Apache-2.0) are downloaded on demand from Hugging Face and run offline through Google's LiteRT-LM; the app suggests one that fits the RAM. The limits used by the rules are general rules of thumb, not manufacturer specifications.

### Scan tool

- **Code scan** — generic OBD-II (stored / pending / permanent) plus the other control units of the car (ABS, airbag, gearbox, body…), using each maker's own addresses and transport: 11- and 29-bit CAN, extended addressing (BMW, Toyota), VW TP 2.0, GMLAN, UDS `0x19` with KWP `0x18` fallback. Scan everything, only the systems you tick, or every address. See [Which cars work](#which-cars-work).
- **Cheap adapters** — clones lose characters or whole lines when they are busy. An answer is used only when its frame counter, length and checksum add up; a damaged one is asked again, a fault is read twice before it is shown, and a list that could not be read is reported as unread, never as clean.
- **Vehicle list** — 96 makers and about 2,000 models, searchable in Korean and English. A readable VIN sets the maker and year.
- **Code details** — meaning, common causes and what to check (9,319 of 9,533 standard codes; other makers' own codes are explained by their published title only), freeze frame and counters, links to manufacturer bulletins at NHTSA. A code the app does not know is shown as unknown.
- **Live data** — every PID the car supports (including multi-value ones such as wide-band O2, DPF, VGT and rail pressure targets), as text, bars, single graphs or one overlay; pin, pause and scrub, markers, wiggle test, CSV recording and replay, and a 10-second sensor diagnosis with separate rules for diesel.
- **OBD-II** — emissions inspection pre-check, monitors, freeze frame, Mode 06 with misfire counts per cylinder, calibration IDs.
- **Extended sensors** — manufacturer items from the community [OBDb](https://github.com/OBDb) definitions, a finder that searches for items that answer and guesses their meaning, and your own items with a formula. Read requests only; any of them can go into the live graph.
- **Actuator tests and special functions** — OBD Mode 08, public lamp/defogger definitions for four EV models, and definitions you load yourself; otherwise the built-in guide explains how to do the job without a scan tool, where that is possible.
- **Battery and charging** (rest, cranking and charging voltage), **sound and vibration** (says what a recording sounds like - valve train tick, belt squeal, crank-side knock, air leak, weak-battery relay chatter - with suspects and how to tell them apart ([measured on real recordings](docs/TESTING.md#실제-차-소리로-잰-소리-판정)), peaks matched to engine and wheel orders with live rpm and speed, before/after and spot A/B comparison, Bluetooth earbuds as a probe mic), **system information** (part numbers, software, Mode 09).
- **24 V trucks and buses** — pick a Hyundai or Kia truck or bus (Mighty, Mega Truck, Pavise, Xcient, County, Universe, Granbird and others) and the app finds what the vehicle speaks (OBD-II, WWH-OBD for Euro VI, SAE J1939 broadcasts or K-line), then code scan, clearing, live data and guided diagnosis work as on a car. SPN + FMI codes are explained; air pressure, AdBlue and gearbox values are included. Tested on simulated trucks only, **not yet on a real one**. **24 V vehicles need a 24 V-rated adapter or a 24→12 V converter; a 12 V-only adapter burns out.**

- **Tesla** — Teslas do not answer OBD-II, so there are two read-only ways in. **Bluetooth, no adapter:** the app pairs with the owner's card key as a monitoring-only key ([published protocol](https://github.com/teslamotors/vehicle-command)) and reads charge, range, tyres, temperatures and doors; not for Model S/X built before 2021. **Adapter cable + your ELM327:** the app listens to the car's own bus and shows every cell voltage, battery health, isolation resistance, the 12 V/16 V system, coolant flow and active alert numbers with plain explanations (Model 3/Y, and S/X from 2021; older S/X show battery values only). The cable differs by model year and the app names it. Steering and brake (ABS) alerts and tyre pressures sit on another bus the cable does not carry; Bluetooth gives the pressures. Nothing is sent to the car over the cable. Checked against Tesla's own vehicle-side code, public signal definitions and recorded Model S logs, **not yet on a real car**.

### Which cars work

| | Engine (generic OBD-II) | Other control units (ABS, airbag, gearbox, body…) |
|---|---|---|
| Hyundai/Kia/Genesis · Renault/Nissan/Mitsubishi · Toyota/Lexus · Honda · Ford/Mazda/Jaguar Land Rover · Volvo/Polestar (from about 2007) · VW group (from about 2004) · GM/Opel · Peugeot/Citroën · Jeep/Chrysler/Fiat · BMW/MINI (from about 2007) · Mercedes · MG (52 makers) | Yes | Asked directly from the maker's address table (5–30 s) |
| Other makers (KG Mobility, Subaru, Suzuki, BYD, GWM, Geely, Chery, Tata…) | Yes | Found by sweeping every address on the first scan (about a minute), then remembered for that car. Names come from the unit itself or are marked as guesses |
| European cars older than the years above | Mostly | No — older K-line or proprietary protocols an ELM327 cannot speak |
| Tesla | No OBD-II; see the Tesla section above | Battery, sensors and alert numbers through the adapter cable |
| Cars before 1996 | Mostly not | No |

The address tables come from public sources and were **checked on simulated cars of each maker, not on real ones yet**. A [vehicle report](.github/ISSUE_TEMPLATE/vehicle-report.md) from a real car is the most useful contribution.

Out of reach for an ELM327: comfort units that live only on GM's single-wire CAN or Ford's MS-CAN, units that answer only over Ethernet (DoIP), and clearing or actuating behind a security gateway (Jeep/Chrysler from 2018 and others).

### Reference and records

- Offline code lookup (~9,500 generic codes from OBDex), Korean and US recalls, unit converter, calculators, abbreviations, and an optional glossary of Korean shop slang.
- **Service manuals** — search inside your own PDFs, or log in to a manufacturer site yourself. Only a page you explicitly share goes to the AI, and only after a one-time notice about the site's terms; nothing is crawled or stored.
- Scan history with before/after comparison, diagnosis history with a per-model scoreboard, printable report, repair log verified by a re-scan, and records per vehicle.

### Connection

- Adapter handshake on first connect: clone detection, supported commands, receive-filter check, latency tuning, protocol and VIN, saved per adapter.
- VIN auto-read (Mode 09 → UDS `F190` → KWP `1A 90`) picks the make, and the make sets the colour of the Material 3 theme.
- **Demo vehicle**: a simulated ELM327 and car, so every screen works without hardware.

## Community repair data (not open yet)

The code for a shared repair-case database (CC BY-SA 4.0, opt-in, VIN first 11 characters only) is in `worker/src/community.ts`, but it is **switched off**: the bridge answers `503` until `COMMUNITY_ENABLED = "true"` is set in `worker/wrangler.toml`, and the app hides it while `AppGraph.COMMUNITY_OPEN` is `false`.

## Safety model

Diagnostics can change a car's state, so the app is deliberately conservative:

- The AI may only send **read-only** UDS/KWP services (`10 01/03`, `17`, `18`, `19`, `1A`, `21`, `22`, `3E`). Writes, routines, security access, I/O control, resets and flashing are rejected in code (`core/uds/UdsSafety.kt`).
- **No screen can write values into a control unit (`2E`, `3D`)**. Article 35(2) of Korea's Motor Vehicle Management Act (in force since 2025-08-14) bans arbitrary changes to software that can affect safe driving, so even special-function definitions you load yourself cannot contain a write.
- Actuator tests (UDS `0x2F`) are separate from the AI's read-only list: short-term adjustment `03` only, matching release `00` always sent afterwards, max 30 s, SRS blocked, press-and-hold to start.
- Clearing codes is a separate tool that needs **a 1.2-second press-and-hold on the tablet** within 60 s, and refuses when vehicle speed is above zero.
- Questions about work that Korean law bans (removing or fooling emission devices, changing the odometer, lifting a speed limiter, bypassing an immobilizer) are never answered with a method; the app explains why and offers to find the fault instead (`Limits`).
- The screen is covered while the car is moving. Reading and recording continue, and the screen comes back when the car stops or when someone other than the driver taps to lift the cover (`Driving`).

## Privacy and law

- Plates, VINs and records stay on the device. Nothing reaches the author; there are no ads and no analytics, and nothing goes into Google backup.
- Text sent to the Claude API or the Claude app has the last six VIN characters, plates, phone numbers and e-mail addresses hidden (`Outgoing`). Exported field logs hide the last six VIN characters too, also inside the raw frames. Photos are not altered.
- The app lists what leaves the device, when and to whom, under 환경설정 › 앱 정보 › 개인정보.
- The laws the app was checked against, and what still needs a person, are in [docs/LEGAL.md](docs/LEGAL.md) (Korean). It is not legal advice.

## Repository layout

| Path | Contents |
|---|---|
| `core/` | Pure-Kotlin engine: ELM327 I/O, response parsing + ISO-TP, OBD services, UDS/KWP reads, safety whitelist, calibration, full scan, **diagnosis engine** (`core/diag`, knowledge base in `diag_kb.txt`), shop notebook (`craft.txt`), OBDb decoder, NVH DSP, tool registry, agent loop, simulator. No Android or third-party dependencies. |
| `app/` | Android app (Jetpack Compose, Material 3). Bluetooth SPP, BLE UART, USB serial and Wi-Fi transports, on-device models, bridge foreground service, approval prompts. |
| `worker/` | Cloudflare Worker + Durable Object implementing the MCP server and the tablet relay. |

## Build and test

```bash
gradle :core:selfTest          # about 650 checks (5 minutes) against the simulated ELM327 + car
gradle :app:assembleDebug      # APK (CI does this on every push — see Actions)
bash scripts/walk.sh           # taps through the app on an emulator, tablet and phone size (the Walk workflow)
bash scripts/bt.sh             # pairs and links over real Bluetooth with two virtual adapters (the Bluetooth workflow)

cd worker && npm install
printf 'PHONE_TOKEN=dev-phone-token\nMCP_SECRET=dev-mcp-secret\n' > .dev.vars
npx wrangler dev --port 8799 & node test/smoke.mjs
```

## Install and connect (no PC needed)

1. **App** — open the [latest test APK](../../releases/tag/latest) on the Android tablet/phone and install it (allow "unknown sources"). Every push to `main` replaces this build; updates install over the old one.
2. **Try it without a car** — 환경설정 (Settings) › 통신 연결 › *데모 차량* (demo vehicle) › 통신 연결.
3. **Your own bridge** (only for the Claude app) — easiest: in the app open 환경설정 › AI › *Claude 앱*, generate the two secrets, tap *Deploy* and paste them on the page that opens.
   [![Deploy to Cloudflare](https://deploy.workers.cloudflare.com/button)](https://deploy.workers.cloudflare.com/?url=https://github.com/Carplugnb/Carplugnb-semanti-scan/tree/main/worker)
   Or with GitHub Actions — fork this repo, then in *Settings › Secrets and variables › Actions* add `CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_ACCOUNT_ID`, `PHONE_TOKEN` and `MCP_SECRET` (two long random strings), and the variable `DEPLOY_BRIDGE=true`. Push or run the *Bridge* workflow; it deploys to `https://semanti-scan-bridge.<account>.workers.dev`.
4. In the app: 환경설정 › AI › *Claude 앱* → paste the bridge URL, check it, then switch *Claude 앱 연결* on.
5. In Claude: *Customize › Connectors › Add custom connector* → `https://semanti-scan-bridge.<account>.workers.dev/mcp/<MCP_SECRET>` (no auth; the URL is the secret).
6. Split screen: Semanti Scan on one side, Claude on the other — "Scan the whole car and summarise the problems."

A real-vehicle test checklist is in [docs/TESTING.md](docs/TESTING.md).

## Supported adapters

ELM327-compatible adapters over Bluetooth Classic, BLE (FFF0 / FFE0 / 18F0 / Nordic UART services), Wi-Fi (TCP, bound to the Wi-Fi network even without internet) and USB (FTDI, CH340, CP210x, PL2303 with baud auto-detect). Cheap "v1.5" clones work for generic OBD; manufacturer diagnostics need header and receive-filter support, which the handshake checks.

## Disclaimer

This is a hobby/portfolio project, provided **as is** without warranty (see LICENSE). Do not operate the app while driving. Clearing codes resets readiness monitors and may hide a real fault. Manufacturer ECU addresses in `EcuHints` are community-sourced candidates, not official data. Vehicle brand names are used only for compatibility and theming; see [NOTICE](NOTICE).

## Contributing

Bug reports, vehicle compatibility reports and PRs are welcome — see [CONTRIBUTING.md](CONTRIBUTING.md).
