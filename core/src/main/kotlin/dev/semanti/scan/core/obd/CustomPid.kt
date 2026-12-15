package dev.semanti.scan.core.obd

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.hexToBytes
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.uds.UdsService

/**
 * 사용자 PID: 표준에 없는 값(제조사 DID 등)을 직접 정의해 읽어요. 읽기 요청만 돼요(01·09·21·22).
 * header 를 비우면 표준 기능 주소(7DF)로, 넣으면 그 ECU 로 보내요.
 */
data class CustomPid(val id: String, val name: String, val unit: String, val header: String, val request: String, val formula: String,
                     val min: Double? = null, val max: Double? = null) {
    val key get() = "c:$id"
    fun toMap() = mapOf("id" to id, "name" to name, "unit" to unit, "header" to header, "request" to request, "formula" to formula, "min" to min, "max" to max)

    fun check(): String? {
        val b = runCatching { request.hexToBytes() }.getOrNull() ?: return "요청이 16진수가 아니에요"
        if (b.isEmpty()) return "요청이 비었어요"
        val sid = b[0].toInt() and 0xFF
        if (sid !in setOf(0x01, 0x09, 0x21, 0x22)) return "읽기 요청(01·09·21·22)만 쓸 수 있어요"
        if (header.isNotBlank() && !Regex("[0-9A-Fa-f]{3}|[0-9A-Fa-f]{8}").matches(header)) return "헤더는 7E0 같은 3자리나 18DA10F1 같은 8자리예요"
        return runCatching { Formula(formula).eval(List(8) { 0 }); null }.getOrElse { it.message }
    }

    /** 읽어서 값 하나(실패하면 예외) */
    fun read(elm: ElmConnection): Double {
        check()?.let { error(it) }
        val req = request.hexToBytes()
        val data: List<Int> = if (header.isBlank()) {
            val (_, msgs) = elm.exclusive { useFunctionalAddressing(); request(request.replace(" ", ""), profile.commandTimeoutMs) }
            val m = msgs.firstOrNull { (it.data.firstOrNull()?.toInt()?.and(0xFF)) == (req[0].toInt() and 0xFF) + 0x40 } ?: error("응답 없음")
            m.data.map { it.toInt() and 0xFF }
        } else {
            val r = UdsService(elm).request(header, request)
            (r.data ?: error(r.nrc?.let { "거부 %02X".format(it) } ?: (r.note ?: "응답 없음"))).map { it.toInt() and 0xFF }
        }
        return Formula(formula).eval(data.drop(req.size))
    }

    companion object {
        fun fromMap(m: Map<String, Any?>) = CustomPid(m.str("id") ?: error("id 없음"), m.str("name") ?: "사용자 PID", m.str("unit") ?: "",
            m.str("header") ?: "", m.str("request") ?: error("request 없음"), m.str("formula") ?: "A", (m["min"] as? Number)?.toDouble(), (m["max"] as? Number)?.toDouble())
        fun listFrom(json: Any?) = (json.obj()["pids"] ?: json).arr().map { fromMap(it.obj()) }
    }
}
