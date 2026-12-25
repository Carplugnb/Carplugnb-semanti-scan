package dev.semanti.scan.core.history

import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.put
import dev.semanti.scan.core.json.str
import java.io.File

/**
 * 스캔 기록 저장·비교. 보고서는 ScanReport.toMap() JSON 그대로 파일로 남겨요.
 * 비교는 (ECU, 코드) 기준으로 새로 생김 / 사라짐 / 그대로를 나눠요 — 수리 전후 검증에 써요.
 */
class ScanHistory(private val dir: File) {
    init { dir.mkdirs() }

    /** silent = 차가 아무 답도 안 한 기록, obd = 표준 OBD 코드 수, missed = 답은 했는데 끝까지 못 읽은 곳의 수 */
    data class Entry(val id: String, val at: Long, val vin: String?, val faults: Int, val file: File, val silent: Boolean = false, val obd: Int = 0, val missed: Int = 0) {
        val text get() = if (silent) "차가 답하지 않음" else if (faults > 0) "고장 시스템 $faults" else if (obd > 0) "표준 OBD 코드 $obd" else if (missed > 0) "읽은 곳에는 고장 없음 · 못 읽은 곳 $missed" else "고장 시스템 없음"
    }

    fun save(report: Map<String, Any?>): String {
        val at = (report["startedAt"] as? Number)?.toLong() ?: System.currentTimeMillis()
        val id = "scan_$at"
        File(dir, "$id.json").put(Json.stringify(report))
        return id
    }

    fun list(): List<Entry> = (dir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).mapNotNull { f ->
        runCatching {
            val m = Json.parse(f.readText()).obj()
            Entry(f.nameWithoutExtension, (m["startedAt"] as Number).toLong(), m.str("vin"), (m["summary"].obj()["fault"] as? Number)?.toInt() ?: 0, f, silent(m), m["obdDtcs"].arr().map { it.obj().str("code") }.distinct().size,
                m["systems"].arr().map { it.obj() }.count { it.str("state") == dev.semanti.scan.core.obd.SystemResult.State.ERROR.label && it["dtcs"].arr().isEmpty() } + if (m["obdUnread"].arr().isEmpty()) 0 else 1)
        }.getOrNull()
    }.sortedByDescending { it.at }

    fun load(id: String): Map<String, Any?>? = File(dir, "$id.json").takeIf { it.exists() }?.let { Json.parse(it.readText()).obj() }
    fun delete(id: String) = File(dir, "$id.json").delete()

    companion object {
        /** obd = 표준 OBD 로 읽은 코드(제어기별 진단으로 읽은 게 아니라) */
        data class Code(val ecu: String, val code: String, val kind: String, val obd: Boolean = false)

        /** 그 기록에서 고장코드를 실제로 읽은 제어기. "OBD" 는 표준 OBD */
        fun readUnits(report: Map<String, Any?>): Set<String> {
            val ok = setOf(dev.semanti.scan.core.obd.SystemResult.State.FAULT.label, dev.semanti.scan.core.obd.SystemResult.State.OK.label)
            return report["systems"].arr().map { it.obj() }.filter { it.str("state") in ok }.mapNotNull { it.str("ecu") }.toSet() +
                (if (report["obdUnread"].arr().isEmpty() && (report["obdDtcs"].arr().isNotEmpty() || report["readiness"].arr().isNotEmpty())) setOf("OBD") else emptySet())
        }
        /** 코드가 있던 곳을 그 기록에서도 읽었는지. 답이 없었거나 안 본 곳이면 코드가 안 보여도 '사라졌다'고 하면 안 돼요 */
        fun seen(c: Code, units: Set<String>) = if (c.obd) "OBD" in units else c.ecu in units
        /** 차가 아무 답도 안 한 기록인지 */
        fun silent(report: Map<String, Any?>) = readUnits(report).isEmpty() && report["systems"].arr().none { it.obj().str("state") == dev.semanti.scan.core.obd.SystemResult.State.ERROR.label }

        fun codes(report: Map<String, Any?>): Set<Code> {
            val out = mutableSetOf<Code>()
            report["obdDtcs"].arr().forEach { d -> val m = d.obj(); out += Code(m.str("ecu") ?: "OBD", m.str("code") ?: "", m.str("kind") ?: "", obd = true) }
            report["systems"].arr().forEach { s0 -> val s = s0.obj()
                s["dtcs"].arr().forEach { d -> val m = d.obj(); out += Code(s.str("ecu") ?: "?", m.str("code") ?: "", m.str("kind") ?: "") }
            }
            return out
        }

        /** before → after 비교. unchecked = 뒤 검색에서 그 제어기를 읽지 못해 사라졌는지 알 수 없는 코드 */
        fun compare(before: Map<String, Any?>, after: Map<String, Any?>): Map<String, Any?> {
            val was = codes(before).groupBy { it.ecu + "|" + it.code }; val units = readUnits(after)
            val a = was.keys
            val b = codes(after).map { it.ecu + "|" + it.code }.toSet()
            val (gone, blind) = (a - b).partition { k -> was.getValue(k).any { seen(it, units) } }
            fun fmt(s: Set<String>) = s.sorted().map { val (e, c) = it.split("|"); mapOf("ecu" to e, "code" to c) }
            return mapOf(
                "beforeAt" to before["startedAt"], "afterAt" to after["startedAt"],
                "cleared" to fmt(gone.toSet()), "unchecked" to fmt(blind.toSet()), "new" to fmt(b - a), "remaining" to fmt(a intersect b),
            )
        }
    }
}
