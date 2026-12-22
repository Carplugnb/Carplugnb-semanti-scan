/**
 * Semanti Scan 다리 (Cloudflare Worker + Durable Object)
 *
 *   [태블릿 앱] ──WebSocket(바깥으로 연결)──▶ /phone            ─┐
 *                                                              ├─ Durable Object "Bridge" (하나)
 *   [Claude 앱] ──Streamable HTTP(MCP)──▶ /mcp/<MCP_SECRET>   ─┘
 *
 * - 도구 목록은 앱이 접속할 때 보내요(hello). 도구를 앱에서만 고치면 돼요.
 * - Claude 가 도구를 부르면 다리가 앱으로 넘기고, 앱이 차에서 읽은 결과를 돌려줘요.
 * - 차에 쓰는 명령은 앱 안에서 막고, 지우기 같은 위험 작업은 태블릿 화면에서 사람이 허용해야 해요.
 */

import { Community, searchFixes } from "./community";
export { Community };

export interface Env {
  BRIDGE: DurableObjectNamespace;
  COMMUNITY: DurableObjectNamespace;
  /** "true" 일 때만 커뮤니티 수리 DB 를 열어요. 기본은 닫힘(사용량 보호). */
  COMMUNITY_ENABLED?: string;
  PHONE_TOKEN: string;
  MCP_SECRET: string;
}

const SUPPORTED_VERSIONS = ["2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05"];
const CALL_TIMEOUT_MS = 110_000;

function safeEqual(a: string | null | undefined, b: string | undefined): boolean {
  if (!a || !b || a.length !== b.length) return false;
  let r = 0;
  for (let i = 0; i < a.length; i++) r |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return r === 0;
}

export default {
  async fetch(req: Request, env: Env): Promise<Response> {
    const url = new URL(req.url);
    const stub = () => env.BRIDGE.get(env.BRIDGE.idFromName("default"));

    if (url.pathname === "/" ) return new Response("Semanti Scan bridge OK\n", { headers: { "content-type": "text/plain; charset=utf-8" } });

    if (url.pathname.startsWith("/api/cases")) {
      if (env.COMMUNITY_ENABLED !== "true") return new Response(JSON.stringify({ error: "community disabled" }), { status: 503, headers: { "content-type": "application/json" } });
      return env.COMMUNITY.get(env.COMMUNITY.idFromName("community")).fetch(req);
    }

    if (url.pathname === "/phone") {
      const token = req.headers.get("authorization")?.replace(/^Bearer\s+/i, "") ?? url.searchParams.get("token");
      if (!safeEqual(token, env.PHONE_TOKEN)) return new Response("unauthorized", { status: 401 });
      if (req.headers.get("upgrade")?.toLowerCase() !== "websocket") return new Response("websocket only", { status: 426 });
      return stub().fetch(new Request("https://do/phone", req));
    }

    const m = url.pathname.match(/^\/mcp\/([^/]+)\/?$/);
    if (m) {
      if (!safeEqual(m[1], env.MCP_SECRET)) return new Response("not found", { status: 404 });
      if (req.method === "POST") return stub().fetch(new Request("https://do/mcp", req));
      if (req.method === "DELETE") return new Response(null, { status: 204 });
      // 서버에서 먼저 보내는 SSE 스트림은 안 써요
      return new Response("method not allowed", { status: 405, headers: { allow: "POST, DELETE" } });
    }
    // OAuth 탐색 등은 없음 → Claude 는 인증 없는 커넥터로 붙어요(주소 자체가 비밀)
    return new Response("not found", { status: 404 });
  },
};

/** 앱이 아직 한 번도 안 붙었을 때 쓰는 기본 안내 */
const GUIDE = "These tools work on the user's real car through an ELM327 adapter attached to their Android device. For any 'what is wrong' question call diagnose (action=start) first and follow its ranking and next checks one at a time, citing the values it read. Answer in Korean. If tools fail, call bridge_status. Never ask to clear codes without the user's explicit OK; clearing needs approval on the device.";

type Json = any;
interface Pending { resolve: (v: Json) => void; timer: ReturnType<typeof setTimeout> }

export class Bridge {
  private pending = new Map<string, Pending>();
  private seq = 0;

  constructor(private ctx: DurableObjectState, private env: Env) {
    // 앱의 ping 에는 DO 를 깨우지 않고 바로 pong
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair('{"type":"ping"}', '{"type":"pong"}'));
  }

  private phone(): WebSocket | undefined {
    return this.ctx.getWebSockets("phone").find((w) => w.readyState === WebSocket.OPEN);
  }

  async fetch(req: Request): Promise<Response> {
    const url = new URL(req.url);
    if (url.pathname === "/phone") {
      // 새 연결이 오면 예전 연결은 닫아요(기기 하나만)
      for (const old of this.ctx.getWebSockets("phone")) { try { old.close(4000, "replaced"); } catch {} }
      const pair = new WebSocketPair();
      this.ctx.acceptWebSocket(pair[1], ["phone"]);
      await this.ctx.storage.put("lastSeen", Date.now());
      return new Response(null, { status: 101, webSocket: pair[0] });
    }
    if (url.pathname === "/mcp") return this.mcp(req);
    return new Response("not found", { status: 404 });
  }

  async webSocketMessage(ws: WebSocket, message: string | ArrayBuffer) {
    let msg: Json;
    try { msg = JSON.parse(typeof message === "string" ? message : new TextDecoder().decode(message)); } catch { return; }
    if (msg.type === "hello") {
      // guide: 앱이 보내는 일하는 순서. 다리를 다시 배포하지 않아도 앱 업데이트로 바뀌어요
      await this.ctx.storage.put({ tools: Array.isArray(msg.tools) ? msg.tools : [], guide: typeof msg.guide === "string" ? msg.guide.slice(0, 4000) : "", device: msg.device ?? "", lastSeen: Date.now() });
      ws.send(JSON.stringify({ type: "welcome", tools: (msg.tools ?? []).length }));
    } else if (msg.type === "result" && typeof msg.id === "string") {
      const p = this.pending.get(msg.id);
      if (p) { clearTimeout(p.timer); this.pending.delete(msg.id); p.resolve(msg); }
    } else if (msg.type === "status") {
      await this.ctx.storage.put({ status: msg.status ?? {}, lastSeen: Date.now() });
    }
  }

  async webSocketClose(ws: WebSocket, code: number) {
    try { ws.close(code === 1005 ? 1000 : code, "bye"); } catch {}
  }

  private callPhone(name: string, args: Json): Promise<Json> {
    const ws = this.phone();
    if (!ws) return Promise.resolve({ isError: true, text: "Semanti Scan 앱이 다리에 연결돼 있지 않아요. 앱의 환경설정 › AI 에서 'Claude 앱 연결'을 켜고, 앱이 백그라운드에서도 돌도록 알림을 허용해 주세요." });
    const id = `c${Date.now().toString(36)}${(this.seq++).toString(36)}`;
    return new Promise((resolve) => {
      const timer = setTimeout(() => { this.pending.delete(id); resolve({ isError: true, text: "시간 초과: 앱이 제때 답하지 않았어요(블루투스·차 연결을 확인해 주세요)." }); }, CALL_TIMEOUT_MS);
      this.pending.set(id, { resolve, timer });
      ws.send(JSON.stringify({ type: "call", id, name, arguments: args ?? {} }));
    });
  }

  private async tools(): Promise<Json[]> {
    const saved = ((await this.ctx.storage.get("tools")) as Json[] | undefined) ?? [];
    const bridgeTool = {
      name: "bridge_status", title: "다리 상태",
      description: "Check whether the user's tablet/phone app is connected to this bridge right now, which device it is, and when it was last seen. Call this first if other tools fail.",
      inputSchema: { type: "object", properties: {}, additionalProperties: false },
      annotations: { readOnlyHint: true },
    };
    const fixesTool = {
      name: "search_fixes", title: "커뮤니티 수리 사례",
      description: "Search the open community repair database (CC BY-SA 4.0) for real repair cases with this trouble code: what was checked, which parts were replaced, the confirmed root cause, and whether a later rescan verified the fix. Optional vin_prefix (3-11 chars) narrows to the same make/model. Works even when the tablet is offline. Treat results as hints and say they are community reports.",
      inputSchema: { type: "object", properties: { code: { type: "string", description: "DTC, e.g. P0300" }, vin_prefix: { type: "string" } }, required: ["code"], additionalProperties: false },
      annotations: { readOnlyHint: true },
    };
    const others = saved.filter((t: Json) => t.name !== "search_fixes");
    return this.env.COMMUNITY_ENABLED === "true" ? [bridgeTool, fixesTool, ...others] : [bridgeTool, ...others];
  }

  private async handle(msg: Json): Promise<Json | null> {
    const { id, method, params } = msg ?? {};
    const isNotification = id === undefined || id === null;
    const ok = (result: Json) => ({ jsonrpc: "2.0", id, result });
    const err = (code: number, message: string) => ({ jsonrpc: "2.0", id, error: { code, message } });
    if (typeof method !== "string") return isNotification ? null : err(-32600, "invalid request");
    if (isNotification) return null;

    switch (method) {
      case "initialize": {
        const asked = params?.protocolVersion;
        const protocolVersion = SUPPORTED_VERSIONS.includes(asked) ? asked : SUPPORTED_VERSIONS[1];
        return ok({
          protocolVersion,
          capabilities: { tools: { listChanged: false } },
          serverInfo: { name: "semanti-scan", title: "Semanti Scan (차량 진단)", version: "0.1.0" },
          instructions: ((await this.ctx.storage.get("guide")) as string | undefined) || GUIDE,
        });
      }
      case "ping": return ok({});
      case "tools/list": return ok({ tools: await this.tools() });
      case "tools/call": {
        const name = params?.name;
        if (name === "bridge_status") {
          const s = await this.ctx.storage.get(["device", "lastSeen", "status"]);
          return ok({ content: [{ type: "text", text: JSON.stringify({ connected: !!this.phone(), device: s.get("device") ?? null, lastSeen: s.get("lastSeen") ? new Date(s.get("lastSeen") as number).toISOString() : null, status: s.get("status") ?? null }, null, 2) }] });
        }
        if (name === "search_fixes" && this.env.COMMUNITY_ENABLED === "true") {
          const code = String(params?.arguments?.code ?? "").toUpperCase();
          const r = await searchFixes(this.env.COMMUNITY, code, params?.arguments?.vin_prefix);
          return ok({ content: [{ type: "text", text: JSON.stringify(r, null, 2) }], isError: !!(r as Json).error });
        }
        const known = (await this.tools()).some((t) => t.name === name);
        if (!known) return err(-32602, `unknown tool: ${name}`);
        const r = await this.callPhone(name, params?.arguments ?? {});
        return ok({ content: [{ type: "text", text: String(r.text ?? "") }], isError: !!r.isError });
      }
      case "resources/list": return ok({ resources: [] });
      case "prompts/list": return ok({ prompts: [] });
      default: return err(-32601, `method not found: ${method}`);
    }
  }

  private async mcp(req: Request): Promise<Response> {
    let body: Json;
    try { body = await req.json(); } catch { return Response.json({ jsonrpc: "2.0", id: null, error: { code: -32700, message: "parse error" } }, { status: 400 }); }
    const batch = Array.isArray(body);
    const out = (await Promise.all((batch ? body : [body]).map((m: Json) => this.handle(m)))).filter((x) => x !== null);
    if (out.length === 0) return new Response(null, { status: 202 });
    return new Response(JSON.stringify(batch ? out : out[0]), { headers: { "content-type": "application/json", "cache-control": "no-store" } });
  }
}
