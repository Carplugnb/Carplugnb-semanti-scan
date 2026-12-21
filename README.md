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

- **Full scan**: generic OBD-II codes (stored / pending / permanent) and readiness, then probes the diagnostic addresses for the decoded make (Hyundai/Kia, Renault, GM, VW group, Toyota, Mercedes), discovers ECUs on 29-bit CAN, tries BMW extended addressing (experimental), and reads each module's codes over UDS `0x19` (KWP `0x18` fallback). A deep scan sweeps every 11-bit address and learns non-standard response IDs.
- **Beginner-friendly AI setup**: four plain-language choices (Claude app, on this tablet, API key, home computer); each shows only what it needs, and the chat offers example questions.
- **On-device models by RAM**: Qwen2.5 1.5B / Gemma 4 E2B / E4B, plus Qwen3.5 4B selectable on 12 GB+ devices (text-format tool calls are parsed by the app). **Large models such as Qwen4 35B-A3B** (smallest quant ≈ 21 GB) run on a home computer with llama.cpp and connect as an OpenAI-compatible server.
- **AI diagnosis reviews**: after diagnosing, the AI records the codes, summary, ranked causes and *which model* made the call (`record_diagnosis`); after the repair the user grades it (right / partly / wrong, which candidate was correct). A per-model scoreboard builds up and is shared with the community database when it opens (`/api/cases/models`).
- **Shop-floor jargon notes**: optional parenthetical Korean shop terms next to standard wording in DTC text and AI answers, plus a glossary; never in customer reports.
- **Public data**: common causes/symptoms for ~9,500 generic codes from OBDex (CC0, bundled offline), US NHTSA recalls and owner complaints, and a shortcut to Korea's official recall center.
- **Service-manual browser**: log in yourself (e.g. Hyundai/Kia GSW); only a page you explicitly share is handed to the AI — no crawling, nothing stored. Respect each site's terms.
- **VIN auto-read with fallbacks**: Mode 09, then UDS `22 F190` on ECM/TCM/cluster/BCM, then KWP `1A 90`; manual entry otherwise.
- **AI-driven manual browsing**: in the logged-in manual browser the AI can search, read and click at human pace while the user watches; account/save controls and other sites are blocked, and the user can pause it.
- **Calibration-free NVH comparisons**: baseline-vs-now and spot A-vs-B with normalised band shapes, Bluetooth earbuds (e.g. AirPods) as a wireless probe mic, and accelerometer vibration analysis (no gyroscope needed).
- **Added from scan-tool manuals**: emissions inspection pre-check, O2 sensor test (Mode 05, non-CAN), live-data reference ranges (out of range shown in red), trip computer (instant/average economy, CO2), acceleration and braking timer (0–100, 400 m, 100–0, power estimate), and user-defined PIDs with a byte formula (read requests only).
- **AI whole-vehicle analysis**: one read-only bundle of everything the car exposes — codes, readiness, freeze frame, Mode 06 limits and per-cylinder misfires, Mode 09, every supported sensor recorded under a chosen condition, manufacturer signals — handed to Claude to cross-check signals and rank causes. Works even when the manufacturer locks service functions.
- **Live data, scan-tool style**: pick any supported PIDs, view as numbers, per-signal graphs or one overlaid chart; pause and scrub with a cursor, drop markers, record to CSV. **Freeze frame**; **Mode 06** results (per-cylinder misfire counts).
- **Scanner extras**: ECU identification (UDS `22 F1xx`) and Mode 09 calibration IDs/CVN, DTC snapshot (`19 04`) and occurrence counters (`19 06`), full Mode 06 table with pass/fail and near-limit warnings, current-drive-cycle monitors (PID 41), battery/cranking/charging test from adapter voltage, offline DTC lookup, printable HTML/PDF scan report, and CSV log playback.
- **Heavy-duty vehicles (SAE J1939)** — 24 V warning: use a 24 V-rated adapter or a 24→12 V converter; 12 V-only clones can be destroyed. Trucks, buses and construction machines — active/previous faults as SPN + FMI with occurrence counts and lamp status (DM1/DM2, multi-packet BAM reassembly), VIN and component IDs, live broadcast values (rpm, temperatures, oil/boost pressure, battery, fuel, DEF, engine hours) and a press-and-hold DM11 clear. Light commercial vans and trucks use the normal OBD/UDS path.
- **Special functions**: a menu of service procedures (oil reset, steering-angle zero, throttle relearn, EPB service mode, DPF regeneration, injector coding, battery registration, TPMS, ABS bleed, transmission adaptations, …) driven by user-loaded definitions. Steps are limited to session/read/write/routine/IO-control services; security access, flashing and identity (VIN) writes are rejected in code; human-action steps need on-screen confirmation.
- **Sensor diagnosis**: a 10-second sample checked against general rules (fuel trims, O2 switching, catalyst, idle stability, MAF per litre, charging voltage, warm-up…).
- **Scan history** with before/after repair comparison, and a local **repair log** (symptoms, checks, parts, root cause, verified by rescan + warm-up count).
- **Actuator tests**: OBD Mode 08 plus user-supplied UDS `0x2F` definitions, run only by press-and-hold, time-limited, always released back to the ECU; airbag (SRS) blocked. No vehicle-specific definitions ship with the app.
- **Tools**: driving dashboard / HUD mirror with alerts, read-only CAN monitor, on-device search over your own manual PDFs, and a BLE explorer for diagnostic accessories.
- **Adapter handshake** on first connect: clone detection, supported-command check, latency tuning, protocol and VIN — saved per adapter.
- **Manufacturer signals** from the community [OBDb](https://github.com/OBDb) database (tyre pressures, doors, EV battery SoC and cell voltages, …), decoded at runtime.
- **NVH (noise) analysis** with the device microphones: spectrum peaks matched to engine/wheel orders using live RPM and speed, plus left/right direction when the device has two or more mics.
- **AI tools, one definition, two modes**
  - *Bridge mode*: the Claude app calls the tablet's tools over MCP through a small Cloudflare Worker.
  - *In-app mode*: the app calls the Claude API or any OpenAI-compatible server (e.g. Ollama at home) with the same tools.
  - *On-device mode*: an offline model chosen by the device's RAM (Qwen2.5 1.5B, Gemma 4 E2B or E4B, all Apache-2.0) runs through Google's LiteRT-LM with tool calling, downloaded on demand from Hugging Face.
- **Brand-seeded Material 3 theme**: the VIN (or a manual pick) sets the seed colour of the whole UI.
- **Demo vehicle**: a simulated ELM327 + car, so every feature works without hardware.

## Community repair data (not open yet)

The code for a shared repair-case database (CC BY-SA 4.0, opt-in, VIN first 11 characters only) is in `worker/src/community.ts`, but it is **switched off**: the bridge answers `503` until `COMMUNITY_ENABLED = "true"` is set in `worker/wrangler.toml`, and the app hides it while `AppGraph.COMMUNITY_OPEN` is `false`.

## Safety model

Diagnostics can change a car's state, so the app is deliberately conservative:

- The AI may only send **read-only** UDS/KWP services (`10 01/03`, `17`, `18`, `19`, `1A`, `21`, `22`, `3E`). Writes, routines, security access, I/O control, resets and flashing are rejected in code (`core/uds/UdsSafety.kt`).
- Actuator tests (UDS `0x2F`) are separate from the AI's read-only list: short-term adjustment `03` only, matching release `00` always sent afterwards, max 30 s, SRS blocked, press-and-hold to start.
- Clearing codes is a separate tool that needs **a 1.2-second press-and-hold on the tablet** within 60 s, and refuses when vehicle speed is above zero.

## Repository layout

| Path | Contents |
|---|---|
| `core/` | Pure-Kotlin engine: ELM327 I/O, response parsing + ISO-TP, OBD services, UDS/KWP reads, safety whitelist, calibration, full scan, OBDb decoder, NVH DSP, tool registry, agent loop, simulator. No Android or third-party dependencies. |
| `app/` | Android app (Jetpack Compose, Material 3, adaptive navigation rail / bar). Bluetooth SPP, BLE UART, USB serial and Wi-Fi transports, bridge foreground service, approval notifications. |
| `worker/` | Cloudflare Worker + Durable Object implementing the MCP server and the tablet relay. |

## Build and test

```bash
gradle :core:selfTest          # 46 checks against the simulated ELM327 + car
gradle :app:assembleDebug      # APK (CI does this on every push — see Actions)

cd worker && npm install
printf 'PHONE_TOKEN=dev-phone-token\nMCP_SECRET=dev-mcp-secret\n' > .dev.vars
npx wrangler dev --port 8799 & node test/smoke.mjs
```

## Install and connect (no PC needed)

1. **App** — open the [latest test APK](../../releases/tag/latest) on the Android tablet/phone and install it (allow "unknown sources"). Every push to `main` replaces this build; updates install over the old one.
2. **Try it without a car** — Settings › Adapter › *Demo vehicle* › Connect.
3. **Your own bridge** (only for the Claude MCP mode) — easiest: in the app open *Settings › AI bridge*, generate the two secrets, tap *Deploy* and paste them on the page that opens.
   [![Deploy to Cloudflare](https://deploy.workers.cloudflare.com/button)](https://deploy.workers.cloudflare.com/?url=https://github.com/Carplugnb/Carplugnb-semanti-scan/tree/main/worker)
   Or with GitHub Actions — fork this repo, then in *Settings › Secrets and variables › Actions* add `CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_ACCOUNT_ID`, `PHONE_TOKEN` and `MCP_SECRET` (two long random strings), and the variable `DEPLOY_BRIDGE=true`. Push or run the *Bridge* workflow; it deploys to `https://semanti-scan-bridge.<account>.workers.dev`.
4. In the app: Settings › AI bridge → enter the bridge URL, `PHONE_TOKEN`, `MCP_SECRET`; then switch the bridge on in the AI tab.
5. In Claude: *Customize › Connectors › Add custom connector* → `https://semanti-scan-bridge.<account>.workers.dev/mcp/<MCP_SECRET>` (no auth; the URL is the secret).
6. Split screen: Semanti Scan on one side, Claude on the other — "Scan the whole car and summarise the problems."

A real-vehicle test checklist is in [docs/TESTING.md](docs/TESTING.md).

## Supported adapters

ELM327-compatible adapters over Bluetooth Classic, BLE (FFF0 / FFE0 / 18F0 / Nordic UART services), Wi-Fi (TCP, bound to the Wi-Fi network even without internet) and USB (FTDI, CH340, CP210x, PL2303 with baud auto-detect). Cheap "v1.5" clones work for generic OBD; manufacturer diagnostics need header and receive-filter support, which the handshake checks.

## Disclaimer

This is a hobby/portfolio project, provided **as is** without warranty (see LICENSE). Do not operate the app while driving. Clearing codes resets readiness monitors and may hide a real fault. Manufacturer ECU addresses in `EcuHints` are community-sourced candidates, not official data. Vehicle brand names are used only for compatibility and theming; see [NOTICE](NOTICE).

## Contributing

Bug reports, vehicle compatibility reports and PRs are welcome — see [CONTRIBUTING.md](CONTRIBUTING.md).
