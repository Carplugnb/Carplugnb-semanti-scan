// 로컬 검사: `npx wrangler dev --port 8799` 를 띄운 뒤 `node test/smoke.mjs`
// 가짜 폰이 붙어 도구 목록을 보내고, MCP 클라이언트처럼 initialize → tools/list → tools/call 을 해 봐요.
import WebSocket from "ws";
const BASE = process.env.BASE ?? "http://127.0.0.1:8799";
const PHONE = process.env.PHONE_TOKEN ?? "dev-phone-token";
const SECRET = process.env.MCP_SECRET ?? "dev-mcp-secret";
const assert = (c, m) => { if (!c) { console.error("FAIL", m); process.exit(1); } console.log("ok  ", m); };
const rpc = async (method, params, id = 1) => {
  const r = await fetch(`${BASE}/mcp/${SECRET}`, { method: "POST", headers: { "content-type": "application/json", accept: "application/json, text/event-stream" }, body: JSON.stringify(id === null ? { jsonrpc: "2.0", method, params } : { jsonrpc: "2.0", id, method, params }) });
  return r.status === 202 ? null : r.json();
};

assert((await fetch(`${BASE}/mcp/wrong`, { method: "POST", body: "{}" })).status === 404, "틀린 비밀 주소는 404");
assert((await fetch(`${BASE}/phone?token=nope`)).status === 401, "틀린 폰 토큰은 401");

const off = await rpc("tools/call", { name: "full_scan", arguments: {} });
assert(off.error?.code === -32602 || off.result?.isError, "폰 없을 때 도구 호출은 오류");

const ws = new WebSocket(`${BASE.replace("http", "ws")}/phone`, { headers: { authorization: `Bearer ${PHONE}` } });
await new Promise((r, j) => { ws.on("open", r); ws.on("error", j); });
ws.on("message", (d) => {
  const m = JSON.parse(d.toString());
  if (m.type === "call") ws.send(JSON.stringify({ type: "result", id: m.id, text: JSON.stringify({ echo: m.name, args: m.arguments, dtcs: ["P0300"] }), isError: false }));
});
const before = await rpc("initialize", { protocolVersion: "2025-06-18", capabilities: {}, clientInfo: { name: "t", version: "1" } });
assert(before.result.instructions.includes("diagnose"), "앱이 붙기 전 기본 안내");
ws.send(JSON.stringify({ type: "hello", device: "테스트 태블릿", guide: "GUIDE-FROM-APP", tools: [
  { name: "full_scan", title: "전체 스캔", description: "scan", inputSchema: { type: "object", properties: { quick: { type: "boolean" } } } },
] }));
await new Promise((r) => setTimeout(r, 400));

const init = await rpc("initialize", { protocolVersion: "2025-06-18", capabilities: {}, clientInfo: { name: "t", version: "1" } });
assert(init.result.protocolVersion === "2025-06-18" && init.result.capabilities.tools, "initialize");
assert(init.result.instructions === "GUIDE-FROM-APP", "일하는 순서는 앱이 보낸 글로");
assert((await rpc("notifications/initialized", undefined, null)) === null, "알림은 202");
const list = await rpc("tools/list", {});
const OPEN = process.env.COMMUNITY_ENABLED === "true";
assert(list.result.tools.map((t) => t.name).join() === (OPEN ? "bridge_status,search_fixes,full_scan" : "bridge_status,full_scan"), "도구 목록 = 다리 + (커뮤니티) + 폰 도구");
const st = await rpc("tools/call", { name: "bridge_status", arguments: {} });
assert(JSON.parse(st.result.content[0].text).connected === true, "bridge_status 연결됨");
const call = await rpc("tools/call", { name: "full_scan", arguments: { quick: true } });
const body = JSON.parse(call.result.content[0].text);
assert(body.echo === "full_scan" && body.args.quick === true && body.dtcs[0] === "P0300", "도구 호출이 폰까지 갔다 옴");
if (!OPEN) {
  assert((await fetch(`${BASE}/api/cases?code=P0300`)).status === 503, "커뮤니티 닫힘 → 503");
} else {
// 커뮤니티: 동의 없이 올리기 거부 → 동의하고 올리기 → 찾기 → MCP 로 찾기
const bad = await fetch(`${BASE}/api/cases`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ vin11: "KNAGT41AXM5", codes: ["P0300"], rootCause: "코일" }) });
assert(bad.status === 400, "동의 없는 업로드 거부");
const vinFull = await fetch(`${BASE}/api/cases`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ license: "CC-BY-SA-4.0", consent: true, vin11: "KNAGT41AXM5123456", codes: ["P0300"], rootCause: "코일" }) });
const vinRes = await vinFull.json();
const up = await fetch(`${BASE}/api/cases`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ license: "CC-BY-SA-4.0", consent: true, vin11: "KNAGT41AXM5", brand: "기아", model: "K5", year: 2021, codes: ["P0300", "P0303"], symptoms: "공회전 떨림", checks: "3번 코일 저항 무한대", parts: "3번 점화코일", rootCause: "3번 점화코일 단선", verified: true }) });
assert(up.status === 201, "동의한 사례 업로드");
const found = await (await fetch(`${BASE}/api/cases?code=P0303&vin=KNAG`)).json();
assert(found.count >= 1 && found.cases[0].rootCause === "3번 점화코일 단선" && found.cases[0].vin11.length === 11, "코드·VIN 앞자리로 찾기 (VIN 은 11자리로 잘림: " + (vinRes.id ? "긴 VIN 도 11자리로 저장" : "") + ")");
const mcpFix = await rpc("tools/call", { name: "search_fixes", arguments: { code: "P0300" } });
assert(JSON.parse(mcpFix.result.content[0].text).rootCauses.length >= 1, "MCP search_fixes (폰 없이도 다리에서)");
const exp = await (await fetch(`${BASE}/api/cases/export`)).json();
assert(exp.license === "CC-BY-SA-4.0" && exp.count >= 1, "전체 내보내기(CC BY-SA)");
}
ws.close();
console.log("다리 검사 통과");
process.exit(0);
