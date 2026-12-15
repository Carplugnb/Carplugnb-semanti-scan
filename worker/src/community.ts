/**
 * 커뮤니티 수리 사례 저장소 (CC BY-SA 4.0, 공개)
 *  GET  /api/cases?code=P0300&vin=KNAG&limit=20   찾기
 *  GET  /api/cases/stats?code=P0300               원인·부품 순위
 *  GET  /api/cases/export                         전체 내보내기(누구나, CC BY-SA)
 *  POST /api/cases                                올리기(동의 필수, 하루 30건 제한)
 *  GET  /api/cases/models?code=P0300              AI 모델별 진단 적중률(사람이 수리 뒤 채점한 것)
 *  POST /api/cases/:id/report                     허위·부적절 신고(3번이면 숨김)
 */
const LICENSE = "CC-BY-SA-4.0";
const CODE_RE = /^[PCBU][0-9A-F]{4}(-[0-9A-F]{2})?$/;
const VIN_RE = /^[A-HJ-NPR-Z0-9]{3,11}$/;

type Json = any;
const json = (data: Json, status = 200) => new Response(JSON.stringify(data), {
  status, headers: { "content-type": "application/json; charset=utf-8", "access-control-allow-origin": "*", "cache-control": "no-store" },
});
const clip = (v: unknown, n: number) => (typeof v === "string" ? v.trim().slice(0, n) : "");

export class Community {
  private sql: SqlStorage;
  constructor(private ctx: DurableObjectState, private env: unknown) {
    this.sql = ctx.storage.sql;
    this.sql.exec(`CREATE TABLE IF NOT EXISTS cases(
      id INTEGER PRIMARY KEY AUTOINCREMENT, created INTEGER, vin11 TEXT, brand TEXT, model TEXT, year INTEGER, mileage INTEGER,
      codes TEXT, symptoms TEXT, checks TEXT, parts TEXT, root TEXT, verified INTEGER, iphash TEXT, flags INTEGER DEFAULT 0)`);
    this.sql.exec(`CREATE TABLE IF NOT EXISTS case_codes(case_id INTEGER, code TEXT)`);
    this.sql.exec(`CREATE INDEX IF NOT EXISTS idx_code ON case_codes(code)`);
    // AI 진단 리뷰(나중에 더한 열) — 이미 있으면 무시
    try { this.sql.exec(`ALTER TABLE cases ADD COLUMN ai TEXT DEFAULT '[]'`); } catch { /* 이미 있음 */ }
  }

  private row(r: Record<string, SqlStorageValue>) {
    return {
      id: r.id, created: r.created, vin11: r.vin11, brand: r.brand, model: r.model, year: r.year, mileageKm: r.mileage,
      codes: JSON.parse(String(r.codes ?? "[]")), symptoms: r.symptoms, checks: r.checks, parts: r.parts, rootCause: r.root,
      verified: r.verified === 1, aiDiagnoses: JSON.parse(String(r.ai ?? "[]")), license: LICENSE,
    };
  }

  async fetch(req: Request): Promise<Response> {
    const url = new URL(req.url);
    const p = url.pathname;
    if (req.method === "OPTIONS") return new Response(null, { headers: { "access-control-allow-origin": "*", "access-control-allow-methods": "GET,POST", "access-control-allow-headers": "content-type" } });

    if (req.method === "GET" && p === "/api/cases") {
      const code = (url.searchParams.get("code") ?? "").toUpperCase().split("-")[0];
      const vin = (url.searchParams.get("vin") ?? "").toUpperCase().replace(/[^A-Z0-9]/g, "").slice(0, 11);
      const limit = Math.min(50, Math.max(1, Number(url.searchParams.get("limit") ?? 20)));
      if (!/^[PCBU][0-9A-F]{4}$/.test(code)) return json({ error: "code 가 필요해요 (예: P0300)" }, 400);
      const rows = [...this.sql.exec(
        `SELECT c.* FROM cases c JOIN case_codes k ON k.case_id = c.id WHERE k.code = ? AND c.flags < 3 ${vin ? "AND c.vin11 LIKE ?" : ""}
         GROUP BY c.id ORDER BY c.verified DESC, c.created DESC LIMIT ?`, ...(vin ? [code, vin + "%", limit] : [code, limit]))];
      return json({ license: LICENSE, code, count: rows.length, cases: rows.map((r) => this.row(r)) });
    }

    if (req.method === "GET" && p === "/api/cases/stats") {
      const code = (url.searchParams.get("code") ?? "").toUpperCase().split("-")[0];
      if (!/^[PCBU][0-9A-F]{4}$/.test(code)) return json({ error: "code 가 필요해요" }, 400);
      const roots = [...this.sql.exec(
        `SELECT c.root AS root, COUNT(*) AS n, SUM(c.verified) AS verified FROM cases c JOIN case_codes k ON k.case_id = c.id
         WHERE k.code = ? AND c.flags < 3 GROUP BY c.root ORDER BY verified DESC, n DESC LIMIT 15`, code)];
      return json({ license: LICENSE, code, rootCauses: roots });
    }

    if (req.method === "GET" && p === "/api/cases/models") {
      const code = (url.searchParams.get("code") ?? "").toUpperCase().split("-")[0];
      const rows = code
        ? [...this.sql.exec(`SELECT c.ai AS ai FROM cases c JOIN case_codes k ON k.case_id = c.id WHERE k.code = ? AND c.flags < 3 GROUP BY c.id`, code)]
        : [...this.sql.exec(`SELECT ai FROM cases WHERE flags < 3 AND ai != '[]'`)];
      const by = new Map<string, { graded: number; hit: number; partial: number; first: number }>();
      for (const r of rows) for (const d of JSON.parse(String(r.ai ?? "[]")) as Json[]) {
        if (!["hit", "partial", "miss"].includes(d.verdict)) continue;
        const k = String(d.model).toLowerCase(); const m = by.get(k) ?? { graded: 0, hit: 0, partial: 0, first: 0 };
        m.graded++; if (d.verdict === "hit") m.hit++; if (d.verdict === "partial") m.partial++; if (d.rightRank === 1) m.first++; by.set(k, m);
      }
      const models = [...by.entries()].map(([model, m]) => ({ model, ...m, score: Math.round(((m.hit + m.partial * 0.5) / m.graded) * 100) }))
        .sort((a, b) => b.score - a.score || b.graded - a.graded);
      return json({ license: LICENSE, code: code || null, note: "사용자가 수리 뒤 채점한 결과예요. 표본이 적으면 참고만 하세요.", models });
    }

    if (req.method === "GET" && p === "/api/cases/export") {
      const rows = [...this.sql.exec(`SELECT * FROM cases WHERE flags < 3 ORDER BY id`)];
      return json({ license: LICENSE, attribution: "Semanti Scan community", count: rows.length, cases: rows.map((r) => this.row(r)) });
    }

    if (req.method === "POST" && p === "/api/cases") {
      let b: Json;
      try { b = await req.json(); } catch { return json({ error: "JSON 이 아니에요" }, 400); }
      if (b?.license !== LICENSE || b?.consent !== true) return json({ error: `CC BY-SA 4.0 공개 동의가 필요해요 (license="${LICENSE}", consent=true)` }, 400);
      const vin11 = String(b.vin11 ?? "").toUpperCase().slice(0, 11);
      if (!VIN_RE.test(vin11)) return json({ error: "vin11 은 VIN 앞 3~11자리만 받아요" }, 400);
      const codes: string[] = (Array.isArray(b.codes) ? b.codes : []).map((c: unknown) => String(c).toUpperCase()).filter((c: string) => CODE_RE.test(c)).slice(0, 20);
      if (codes.length === 0) return json({ error: "고장코드가 하나 이상 필요해요" }, 400);
      const root = clip(b.rootCause, 500);
      if (root.length < 2) return json({ error: "진짜 원인(rootCause)을 적어 주세요" }, 400);
      // 같은 사람(IP 해시, 날마다 바뀌는 소금)은 하루 30건까지
      const day = new Date().toISOString().slice(0, 10);
      const ip = req.headers.get("cf-connecting-ip") ?? "unknown";
      const hash = [...new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(ip + day)))].slice(0, 8).map((x) => x.toString(16).padStart(2, "0")).join("");
      const today = Number([...this.sql.exec(`SELECT COUNT(*) AS n FROM cases WHERE iphash = ?`, hash)][0]?.n ?? 0);
      if (today >= 30) return json({ error: "오늘은 더 올릴 수 없어요" }, 429);
      const year = Number(b.year); const km = Number(b.mileageKm);
      const VIA = ["claude_app", "api", "openai", "local", "manual"];
      const ai = (Array.isArray(b.aiDiagnoses) ? b.aiDiagnoses : []).slice(0, 5).map((d: Json) => ({
        model: clip(d?.model, 60) || "unknown", via: VIA.includes(d?.via) ? d.via : "manual", selfReported: d?.selfReported === true,
        summary: clip(d?.summary, 600), causes: (Array.isArray(d?.causes) ? d.causes : []).slice(0, 5).map((c: unknown) => clip(c, 120)).filter(Boolean),
        verdict: ["hit", "partial", "miss"].includes(d?.verdict) ? d.verdict : null,
        rightRank: Number.isInteger(d?.rightRank) && d.rightRank >= 1 && d.rightRank <= 5 ? d.rightRank : null, note: clip(d?.note, 300),
      }));
      const cur = this.sql.exec(
        `INSERT INTO cases(created, vin11, brand, model, year, mileage, codes, symptoms, checks, parts, root, verified, iphash, ai) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?) RETURNING id`,
        Date.now(), vin11, clip(b.brand, 40), clip(b.model, 60), year >= 1980 && year <= 2035 ? year : null, km > 0 && km < 2_000_000 ? Math.round(km) : null,
        JSON.stringify(codes), clip(b.symptoms, 2000), clip(b.checks, 2000), clip(b.parts, 1000), root, b.verified === true ? 1 : 0, hash, JSON.stringify(ai));
      const id = Number([...cur][0]?.id);
      for (const c of new Set(codes.map((c) => c.split("-")[0]))) this.sql.exec(`INSERT INTO case_codes(case_id, code) VALUES(?, ?)`, id, c);
      return json({ ok: true, id, license: LICENSE }, 201);
    }

    const rep = p.match(/^\/api\/cases\/(\d+)\/report$/);
    if (req.method === "POST" && rep) {
      this.sql.exec(`UPDATE cases SET flags = flags + 1 WHERE id = ?`, Number(rep[1]));
      return json({ ok: true });
    }
    return json({ error: "not found" }, 404);
  }
}

/** MCP 다리에서 바로 부르는 검색(폰이 꺼져 있어도 돼요) */
export async function searchFixes(ns: DurableObjectNamespace, code: string, vin?: string): Promise<Json> {
  const stub = ns.get(ns.idFromName("community"));
  const q = new URLSearchParams({ code, limit: "15" }); if (vin) q.set("vin", vin);
  const [list, stats] = await Promise.all([
    stub.fetch(`https://do/api/cases?${q}`).then((r) => r.json()),
    stub.fetch(`https://do/api/cases/stats?code=${encodeURIComponent(code)}`).then((r) => r.json()),
  ]);
  return { ...(list as object), rootCauses: (stats as Json).rootCauses ?? [] };
}
