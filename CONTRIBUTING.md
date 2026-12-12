# Contributing / 기여하기

Thanks for helping! 고마워요!

## Good first contributions
- **Vehicle compatibility report** — open an issue with the "Vehicle report" template: make, model, year, adapter, which features worked. If something failed, ask the AI to run the `adapter_log` tool and attach its output. **Mask the last 6 characters of your VIN.**
- **Signal definitions** — manufacturer PIDs belong in [OBDb](https://github.com/OBDb) so every app benefits; open the PR there and link it here.
- **Adapter drivers** — new transports implement `core/elm/ElmTransport.kt` (Android-specific ones live in `app/transport/`).

## Rules
- Keep `core/` free of Android and third-party dependencies, and add a check to `core/src/test/.../SelfTest.kt` (use `FakeElm327`) for anything that parses vehicle data.
- **Never** add services that write to an ECU to the AI-callable path. Anything that changes vehicle state must go through `ApprovalGate` and press-and-hold confirmation.
- Do not commit service-manual content, scraped paywalled material, API keys or tokens.
- UI text: short and plain; Korean first, English welcome.

## Licence
By contributing you agree your contribution is licensed under Apache-2.0.

## Data policy (community repair data) / 데이터 원칙
- Community data (fault codes, what was checked, parts replaced, root cause, post-repair rescan) is **published openly under CC BY-SA 4.0**. Contributors agree to this when they upload. The money side, if any, is services on top (AI reports, shop dashboards/API), never exclusive data.
- 커뮤니티 수리 데이터는 올리는 순간 **CC BY-SA 4.0으로 공개**돼요. 유료화는 데이터 독점이 아니라 그 위의 서비스로만 해요.
- Upload is opt-in. VIN is stored as the first 11 characters only; no location, no names.
- Only accept data that is (1) under a compatible open licence, (2) created by the contributor, or (3) facts rewritten in your own words. No scraped paywalled or dealer-tool data.
