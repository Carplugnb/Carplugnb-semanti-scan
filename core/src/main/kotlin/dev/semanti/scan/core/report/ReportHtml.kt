package dev.semanti.scan.core.report

import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.obd.DtcText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 전체 스캔 결과(ScanReport.toMap 또는 저장된 기록)를 인쇄용 HTML 리포트로.
 * 브라우저에서 열어 "PDF로 저장"하면 고객용 진단서가 돼요. 외부 글꼴·스크립트 없이 한 파일이에요.
 */
object ReportHtml {
    private fun esc(s: Any?) = (s?.toString() ?: "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    fun render(report: Map<String, Any?>, vehicle: String = "", extra: List<Pair<String, String>> = emptyList()): String {
        val at = (report["startedAt"] as? Number)?.toLong() ?: System.currentTimeMillis()
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA).format(Date(at))
        val systems = report["systems"].arr().map { it.obj() }
        val obd = report["obdDtcs"].arr().map { it.obj() }
        val sb = StringBuilder()
        sb.append("""<!DOCTYPE html><html lang="ko"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>진단 리포트 $date</title><style>
body{font-family:Pretendard,system-ui,-apple-system,"Noto Sans KR",sans-serif;color:#1b1b1f;max-width:820px;margin:32px auto;padding:0 20px;line-height:1.55;word-break:keep-all;font-variant-numeric:tabular-nums}
h1{font-size:26px;letter-spacing:-.02em;margin:0 0 4px}h2{font-size:17px;letter-spacing:-.01em;margin:32px 0 10px}
table{width:100%;border-collapse:separate;border-spacing:0;font-size:14px;background:#f3f3f5;border-radius:14px;overflow:hidden}td,th{text-align:left;padding:10px 14px;vertical-align:top}
tr+tr>td,tr+tr>th{border-top:2px solid #fff}th{font-weight:600;color:#55555c;white-space:nowrap}.bad{color:#b3261e;font-weight:600}.ok{color:#12733a;font-weight:600}.muted{color:#6b6b72;font-size:12.5px}
@media print{body{margin:0}table{-webkit-print-color-adjust:exact;print-color-adjust:exact}}</style></head><body>""")
        sb.append("<h1>차량 진단 리포트</h1><div class=muted>$date · Semanti Scan</div><table style='margin-top:12px'>")
        if (vehicle.isNotBlank()) sb.append("<tr><th>차량</th><td>${esc(vehicle)}</td></tr>")
        report.str("vin")?.let { sb.append("<tr><th>VIN</th><td>${esc(it)}</td></tr>") }
        sb.append("<tr><th>통신</th><td>${esc(report["protocol"])}</td></tr>")
        extra.forEach { (k, v) -> sb.append("<tr><th>${esc(k)}</th><td>${esc(v)}</td></tr>") }
        val tesla = report["protocol"] == dev.semanti.scan.core.tesla.TeslaCheck.PROTOCOL
        val fault = systems.count { it.str("state") == "고장" }; fun n(s: String) = systems.count { it.str("state") == s }
        // 답이 없었던 차를 '고장코드 없음'이라고 적지 않아요. 못 읽었거나 안 본 시스템도 숨기지 않아요
        val sum = if (dev.semanti.scan.core.history.ScanHistory.silent(report)) "<span class=bad>차가 답하지 않아 판정할 수 없어요</span>"
            else if (tesla) (if (fault == 0) "<span class=ok>떠 있는 고장 경고 없음</span>" else "<span class=bad>고장 경고가 뜬 제어기 $fault</span>") + " · 신호를 들은 제어기 ${n("고장") + n("정상")}" + (if (n("읽기 실패") > 0) " · 못 들은 제어기 ${n("읽기 실패")}" else "") + systems.filter { it.str("state") == "응답 없음" }.joinToString(", ") { it.str("name").orEmpty() }.let { if (it.isEmpty()) "" else " · 다른 통신선이라 못 본 제어기: " + esc(it) }
            else (if (fault + obd.size == 0) (if (n("읽기 실패") > 0 || report["obdUnread"].arr().isNotEmpty()) "읽은 곳에는 고장코드 없음" else "<span class=ok>고장코드 없음</span>") else "<span class=bad>고장 시스템 $fault · 표준 OBD 코드 ${obd.size}</span>") + " · 응답 시스템 ${n("고장") + n("정상") + n("읽기 실패")}" + listOf("읽기 실패", "검색 안 함").filter { n(it) > 0 }.joinToString("") { " · $it ${n(it)}" } + if (report["obdUnread"].arr().isEmpty()) "" else " · 표준 OBD 코드는 끝까지 못 읽음"
        sb.append("<tr><th>요약</th><td>$sum</td></tr></table>")

        sb.append("<h2>시스템별 결과</h2><table><tr><th>시스템</th><th>주소</th><th>상태</th><th>고장코드</th></tr>")
        systems.filter { it.str("state") != "응답 없음" }.forEach { s ->
            val codes = s["dtcs"].arr().map { it.obj() }
            sb.append("<tr><td>${esc(s["name"])}</td><td>${esc(s["ecu"])}</td><td class='${when (s.str("state")) { "고장" -> "bad"; "정상" -> "ok"; else -> "muted" }}'>${esc(if (tesla && s.str("state") == "읽기 실패") "못 들음" else s["state"])}</td><td>")
            sb.append(if (codes.isEmpty()) "-" else codes.joinToString("<br>") { d -> "<b>${esc(d["code"])}</b> ${esc(d.str("description") ?: DtcText.describe(d.str("code") ?: ""))}" + ((if (tesla) dev.semanti.scan.core.tesla.TeslaCheck.alertOf(d.str("code") ?: "")?.let { listOf("판정 " + dev.semanti.scan.core.tesla.TeslaAlerts.LEVELS[it.level]) }.orEmpty() else d["flags"].arr()).takeIf { it.isNotEmpty() }?.let { f -> "<br><span class=muted>${esc(f.joinToString(", "))}</span>" } ?: "") })
            sb.append("</td></tr>")
        }
        sb.append("</table>")
        report["tesla"].arr().map { it.obj() }.takeIf { it.isNotEmpty() }?.let { l ->
            sb.append("<h2>배터리와 센서 점검</h2><table><tr><th>항목</th><th>판정</th><th>내용</th></tr>")
            l.forEach { x -> sb.append("<tr><td>${esc(x["title"])}</td><td class='${if (x["level"] == "정상") "ok" else "bad"}'>${esc(x["level"])}</td><td>${esc(x["detail"])}</td></tr>") }
            sb.append("</table>")
        }
        if (obd.isNotEmpty()) {
            sb.append("<h2>표준 OBD 고장코드</h2><table><tr><th>코드</th><th>종류</th><th>내용</th></tr>")
            obd.forEach { d -> sb.append("<tr><td><b>${esc(d["code"])}</b></td><td>${esc(d["kind"])}</td><td>${esc(d.str("description") ?: DtcText.describe(d.str("code") ?: ""))}</td></tr>") }
            sb.append("</table>")
        }
        report["readiness"].arr().map { it.obj() }.forEach { r ->
            sb.append("<h2>레디니스 · ${esc(r["ecu"])}</h2><p>경고등 ${if (r["mil"] == true) "<span class=bad>켜짐</span>" else "꺼짐"} · 코드 수 ${esc(r["dtcCount"])}</p><table>")
            r["monitors"].arr().map { it.obj() }.forEach { m -> sb.append("<tr><td>${esc(m["name"])}</td><td class='${if (m["complete"] == true) "ok" else "bad"}'>${if (m["complete"] == true) "완료" else "미완료"}</td></tr>") }
            sb.append("</table>")
        }
        sb.append("<p class=muted style='margin-top:32px'>고장코드 설명은 일반적인 의미예요. 정확한 판정은 제조사 정비지침서와 실제 점검으로 확인하세요.<br>진단기 앱이 읽은 값을 정리한 참고 자료예요. 자동차관리법에 따른 점검·정비견적서와 점검·정비명세서, 중고자동차 성능·상태점검기록부, 자동차검사 결과를 대신하지 않아요.</p></body></html>")
        return sb.toString()
    }
}
