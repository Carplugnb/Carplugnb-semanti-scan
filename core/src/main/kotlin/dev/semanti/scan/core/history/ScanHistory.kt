package dev.semanti.scan.core.history

import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import java.io.File

/**
 * 스캔 기록 저장·비교. 보고서는 ScanReport.toMap() JSON 그대로 파일로 남겨요.
 * 비교는 (ECU, 코드) 기준으로 새로 생김 / 사라짐 / 그대로를 나눠요 — 수리 전후 검증에 써요.
 */
class ScanHistory(private val dir: File) {
    init { dir.mkdirs() }

    data class Entry(val id: String, val at: Long, val vin: String?, val faults: Int, val file: File)

    fun save(report: Map<String, Any?>): String {
        val at = (report["startedAt"] as? Number)?.toLong() ?: System.currentTimeMillis()
        val id = "scan_$at"
        File(dir, "$id.json").writeText(Json.stringify(report))
        return id
    }

    fun list(): List<Entry> = (dir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).mapNotNull { f ->
        runCatching {
            val m = Json.parse(f.readText()).obj()
            Entry(f.nameWithoutExtension, (m["startedAt"] as Number).toLong(), m.str("vin"), (m["summary"].obj()["fault"] as? Number)?.toInt() ?: 0, f)
        }.getOrNull()
    }.sortedByDescending { it.at }

    fun load(id: String): Map<String, Any?>? = File(dir, "$id.json").takeIf { it.exists() }?.let { Json.parse(it.readText()).obj() }
    fun delete(id: String) = File(dir, "$id.json").delete()

    companion object {
        data class Code(val ecu: String, val code: String, val kind: String)

        fun codes(report: Map<String, Any?>): Set<Code> {
            val out = mutableSetOf<Code>()
            report["obdDtcs"].arr().forEach { d -> val m = d.obj(); out += Code(m.str("ecu") ?: "OBD", m.str("code") ?: "", m.str("kind") ?: "") }
            report["systems"].arr().forEach { s0 -> val s = s0.obj()
                s["dtcs"].arr().forEach { d -> val m = d.obj(); out += Code(s.str("ecu") ?: "?", m.str("code") ?: "", m.str("kind") ?: "") }
            }
            return out
        }

        /** before → after 비교 */
        fun compare(before: Map<String, Any?>, after: Map<String, Any?>): Map<String, Any?> {
            val a = codes(before).map { it.ecu + "|" + it.code }.toSet()
            val b = codes(after).map { it.ecu + "|" + it.code }.toSet()
            fun fmt(s: Set<String>) = s.sorted().map { val (e, c) = it.split("|"); mapOf("ecu" to e, "code" to c) }
            return mapOf(
                "beforeAt" to before["startedAt"], "afterAt" to after["startedAt"],
                "cleared" to fmt(a - b), "new" to fmt(b - a), "remaining" to fmt(a intersect b),
            )
        }
    }
}
