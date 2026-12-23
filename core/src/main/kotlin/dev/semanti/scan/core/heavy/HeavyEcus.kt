package dev.semanti.scan.core.heavy

import dev.semanti.scan.core.j1939.SpnText
import dev.semanti.scan.core.uds.EcuHints

/**
 * 대형차 제어기 주소와 이름. 29비트 진단 주소(18DA xx F1)의 xx 를 매기는 방식이 두 가지예요.
 *  - J1939 주소를 그대로 쓰는 차: 00 엔진, 03 변속기, 0B 브레이크
 *  - 승용차식(ISO 15765-4)으로 매긴 차: 10 엔진, 18 변속기, 28 브레이크
 * 00 번이 답하면 앞의 방식으로 봐요.
 */
object HeavyEcus {
    /** 하나씩 물어볼 주소(대형차에 흔한 것부터) */
    val PROBE: List<Int> = (listOf(0x00, 0x03, 0x0B, 0x10, 0x17, 0x21, 0x2F, 0x2A, 0x3D, 0x3E, 0x13, 0x19, 0x31, 0x33, 0x47, 0x4D, 0x53, 0xE8, 0xEE, 0x05, 0x0F, 0x30, 0x25, 0x51, 0x52, 0x55) + EcuHints.ADDR29.keys).distinct()

    fun name(addr: Int, j1939Style: Boolean): String = when {
        j1939Style && SpnText.hasSource(addr) -> SpnText.source(addr)
        else -> EcuHints.ADDR29[addr] ?: SpnText.source(addr)
    }

    /** J1939 로만 만난 장치의 요청 주소: 그 장치에 보내는 '달라' 요청(PGN EA00) ID. 다른 주소처럼 16진수라 같은 자리에 써요 */
    fun j1939Tx(sa: Int) = "18EA%02XF9".format(sa)
    fun isJ1939(tx: String) = tx.length == 8 && tx.uppercase().let { it.startsWith("18EA") && it.endsWith("F9") }
    /** 엔진 제어기의 요청 주소인지(승용차 7E0 포함). iso 는 TruckLink.iso */
    fun isEngine(tx: String, iso: Boolean) = tx.equals("7E8", true) || sa(tx, iso) == 0x00
    fun isEngine(tx: Int, iso: Boolean) = isEngine("%03X".format(tx), iso)
    /** 요청 주소가 가리키는 제어기의 J1939 주소(방송에서 같은 장치를 찾고, 소거할 때 방송 쪽 기록도 같이 지우려고) */
    fun sa(tx: String, iso: Boolean): Int? = when (tx.uppercase()) {
        "7E0", "8110F1", "8111F1" -> 0x00; "7E1", "8118F1" -> 0x03; "7D1", "8128F1", "8129F1" -> 0x0B
        else -> if (isJ1939(tx)) addr(tx) else if (!tx.uppercase().let { it.startsWith("18DA") && it.endsWith("F1") }) null
            else if (!iso) addr(tx) else mapOf(0x10 to 0x00, 0x18 to 0x03, 0x28 to 0x0B, 0x17 to 0x17)[addr(tx)]
    }

    /** 시스템 사양: 제어기마다 읽는 길이 달라요(UDS 22 F1xx · KWP 1A · J1939 부품 정보) */
    fun ident(elm: dev.semanti.scan.core.elm.ElmConnection, tx: String): List<Map<String, Any?>> = when {
        isJ1939(tx) -> dev.semanti.scan.core.j1939.J1939.survey(elm, 1.0).nodes.firstOrNull { it.sa == addr(tx) }?.info.orEmpty()
            .zip(listOf("제조사", "모델", "일련번호", "장치 번호")).map { (v, n) -> mapOf("name" to n, "value" to v) }
        KLine.isTx(tx) -> KLine(elm).let { k -> listOf(0x90 to "VIN", 0x87 to "부품 번호", 0x91 to "하드웨어 번호", 0x94 to "소프트웨어 번호", 0x97 to "시스템 이름", 0x8C to "ECU 식별").mapNotNull { (id, n) ->
            runCatching { k.request(tx, "1A%02X".format(id)) }.getOrNull()?.data?.takeIf { it.size > 2 }?.let { d -> dev.semanti.scan.core.uds.UdsExtras.ascii(d.copyOfRange(2, d.size)).takeIf { it.isNotBlank() } }?.let { mapOf("name" to n, "value" to it) } } }
        else -> dev.semanti.scan.core.uds.UdsExtras.ident(dev.semanti.scan.core.uds.UdsService(elm), tx)
    }
    /** 29비트 주소가 가리키는 제어기 번호 */
    fun addr(tx: String): Int? = if (tx.length == 8) tx.substring(4, 6).toIntOrNull(16) else null
    /** 화면에 적을 주소: "18DA0BF1" → "0B" */
    fun shown(tx: String): String = addr(tx)?.let { "%02X".format(it) } ?: if (KLine.isTx(tx)) tx.substring(2, 4) else tx
}
