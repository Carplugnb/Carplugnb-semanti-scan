package dev.semanti.scan.core.vehicle

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.uds.EcuHints
import dev.semanti.scan.core.uds.UdsService

/**
 * VIN 자동 읽기. 차마다 대답하는 방식이 달라서 차례로 시도해요.
 *  1) 표준 OBD Mode 09 (2008년쯤 이후 대부분)
 *  2) UDS 22 F190 — 엔진·변속기·계기판·BCM (Mode 09 를 안 주는 차, 일부 하이브리드·EV)
 *  3) KWP 1A 90 — 2000년대 현대·기아 등 옛 진단
 * 다 안 되면 사용자가 직접 넣어요(차대번호는 앞유리 아래·운전석 문 기둥·자동차등록증에 있어요).
 */
object VinReader {
    data class Result(val vin: String, val source: String)
    private val CHARS = Regex("^[A-HJ-NPR-Z0-9]{17}$")
    fun valid(v: String?) = v != null && CHARS.matches(v.trim().uppercase())

    /** 받은 바이트에서 VIN 17자 뽑기 */
    fun fromBytes(b: List<Int>): String? {
        val s = b.filter { it in 0x30..0x5A }.map { it.toChar() }.joinToString("")
        return Regex("[A-HJ-NPR-Z0-9]{17}").find(s)?.value
    }

    fun read(elm: ElmConnection): Result? {
        val std = when (elm.dialect) { dev.semanti.scan.core.elm.Dialect.OBD -> "OBD Mode 09"; dev.semanti.scan.core.elm.Dialect.WWH -> "WWH-OBD 22 F802"; else -> "J1939" }
        runCatching { ObdService(elm).readVin() }.getOrNull()?.takeIf { valid(it) }?.let { return Result(it, std) }
        // 방송도 하는 대형차는 J1939 로 한 번 더(차대번호 PGN FEEC)
        if (elm.truck?.j1939 != null && elm.dialect != dev.semanti.scan.core.elm.Dialect.J1939) runCatching { dev.semanti.scan.core.j1939.J1939.readVin(elm) }.getOrNull()?.takeIf { valid(it) }?.let { return Result(it, "J1939") }
        if (elm.dialect == dev.semanti.scan.core.elm.Dialect.J1939) return null
        if (!elm.protocol.isCan) {
            if (elm.truck == null) return null
            val k = dev.semanti.scan.core.heavy.KLine(elm)
            for (a in listOf(0x10, 0x11)) runCatching { k.request(dev.semanti.scan.core.heavy.KLine.tx(a), "1A90") }.getOrNull()?.data?.map { it.toInt() and 0xFF }?.takeIf { it.size > 2 }?.let { d -> fromBytes(d.drop(2))?.let { return Result(it, "KWP 1A 90") } }
            return null
        }
        val uds = UdsService(elm)
        val x29 = elm.protocol.is29bit
        // 제조사를 골라 뒀으면 그 회사의 엔진·계기판·바디 주소부터(BMW 6F112, 푸조 6A8 처럼 주소가 다른 차)
        val own = elm.maker?.takeIf { elm.truck == null }?.let { m -> EcuHints.shownFor(m).filter { h -> listOf("엔진", "계기판", "바디", "게이트웨이").any { h.name.startsWith(it) } && !h.name.startsWith("엔진룸") }.take(4).map { it.hex } }.orEmpty()
        for (tx in (own + if (x29) listOf("18DA00F1", "18DA10F1", "18DA17F1", "18DA21F1") else listOf("7E0", "7E1", "7C6", "7A0")).distinct()) {
            val r = runCatching { uds.request(tx, "22F190") }.getOrNull() ?: continue
            val d = r.data?.map { it.toInt() and 0xFF } ?: continue
            if (d.size > 3 && d[0] == 0x62) fromBytes(d.drop(3))?.let { return Result(it, "UDS 22 F190 ($tx)") }
        }
        if (!x29) runCatching { uds.request("7E0", "1A90") }.getOrNull()?.data?.map { it.toInt() and 0xFF }?.let { d ->
            if (d.size > 2 && d[0] == 0x5A) fromBytes(d.drop(2))?.let { return Result(it, "KWP 1A 90 (7E0)") }
        }
        runCatching { elm.useFunctionalAddressing() }
        return null
    }
}
