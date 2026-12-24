package dev.semanti.scan.core.heavy

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.hexToBytes
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.uds.UdsResponse
import dev.semanti.scan.core.uds.UdsSafety
import dev.semanti.scan.core.uds.UdsService

/**
 * K라인(KWP2000) 제어기에 하나씩 묻기 — CAN 이 아닌 유로3~5 중형 트럭·버스용이에요.
 * 제어기마다 따로 깨워야 해서(빠른 초기화) 상대를 바꿀 때 통신을 닫고(ATPC) 다시 열어요.
 * 요청 주소는 "81 상대 F1" 여섯 자리로 적어요(길이 비트는 어댑터가 채워요).
 */
class KLine(private val elm: ElmConnection) {
    companion object {
        /** 흔한 KWP2000 상대 주소. 차마다 다르니 답하는 곳만 남겨요 */
        val ADDRS = linkedMapOf(0x10 to "엔진", 0x11 to "엔진", 0x18 to "변속기", 0x28 to "브레이크 ABS", 0x29 to "브레이크 ABS", 0x31 to "조향", 0x40 to "바디 ETACS", 0x58 to "에어백 SRS", 0x60 to "계기판")
        fun tx(addr: Int) = "81%02XF1".format(addr)
        fun isTx(tx: String) = tx.length == 6 && tx.startsWith("81") && tx.uppercase().endsWith("F1")
        fun addr(tx: String) = tx.substring(2, 4).toInt(16)
    }

    private fun open(tx: String) {
        if (elm.lost) elm.revive()
        // J1939 를 듣다 왔으면 K라인으로 돌아와요
        elm.truck?.ask?.let { if (!it.isCan && elm.protocol != it) { elm.select(it); elm.command("ATAL") } }
        if (elm.header == tx) return
        elm.command("ATPC"); elm.setHeader(tx); runCatching { elm.command("ATWM ${tx}3E") }
    }

    /** 요청 하나. 읽기 전용 검사를 통과해야 나가요 */
    fun request(tx: String, hex: String, checkSafety: Boolean = true): UdsResponse = elm.exclusive {
        val payload = hex.hexToBytes(); val sid = payload[0].toInt() and 0xFF
        if (checkSafety) UdsSafety.check(payload).let { if (!it.allowed) throw SecurityException(it.reason) }
        val from = "%02X".format(addr(tx))
        repeat(4) { turn ->
            open(tx)
            val (r, all) = request(hex, 7_000)
            val mine = all.filter { it.source == from }
            if (mine.isEmpty() && torn && turn < 2 && sid in UdsService.RESEND_OK) return@repeat
            mine.firstOrNull { it.data[0].toInt() and 0xFF == sid + 0x40 }?.let { return@exclusive UdsResponse(tx, from, hex, it.data, null) }
            val no = mine.lastOrNull { it.data.size >= 3 && it.data[0].toInt() and 0xFF == 0x7F } ?: return@exclusive UdsResponse(tx, from, hex, null, null, r.error ?: "응답 없음")
            val nrc = no.data[2].toInt() and 0xFF
            if (nrc != 0x78 || turn == 3 || sid !in UdsService.RESEND_OK) return@exclusive UdsResponse(tx, from, hex, null, nrc)
        }
        UdsResponse(tx, from, hex, null, 0x78)
    }

    /** 답하는 제어기 찾기. 깨우기에 성공하면 있는 거예요 */
    fun find(addrs: Collection<Int> = ADDRS.keys, stop: () -> Boolean = { false }, onProgress: (Int, Int) -> Unit = { _, _ -> }): List<Int> = elm.exclusive {
        val hits = mutableListOf<Int>()
        addrs.forEachIndexed { i, a ->
            if (stop()) return@exclusive hits
            onProgress(i + 1, addrs.size)
            // 0x10 과 0x11 은 둘 다 엔진 자리라 하나가 답하면 다른 하나는 묻지 않아요(28·29 도)
            if (hits.any { ADDRS[it] == ADDRS[a] }) return@forEachIndexed
            runCatching {
                open(tx(a))
                if (request("3E01", 5_000).second.any { it.source == "%02X".format(a) }) hits += a
            }
        }
        hits
    }

    /** 고장코드: KWP 18 02 FF 00, 안 되면 18 00 FF 00 */
    fun readDtcs(tx: String): Pair<String, List<Dtc>> {
        var k = request(tx, "1802FF00")
        if (k.data == null && k.nrc != null) request(tx, "1800FF00").let { if (it.positive) k = it }
        if (!k.positive) throw dev.semanti.scan.core.elm.ElmException("고장코드를 못 읽었어요: " + (k.nrc?.let { UdsResponse.nrcName(it) } ?: k.note))
        return "KWP2000 · K라인" to UdsService.parseKwp(k.data!!, tx)
    }

    /** 고장코드 지우기(KWP 14 FF 00). 승인 게이트 뒤에서만 불러요 */
    fun clear(tx: String): UdsResponse = request(tx, "14FF00", checkSafety = false)
}
