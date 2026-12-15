package dev.semanti.scan.core.uds

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.obd.Dtc

/**
 * BMW(E·F 시리즈 일부) 확장 주소 방식 — 실험적.
 * 요청은 6F1 에 [대상 주소, PCI, 데이터…], 응답은 6xx(대상) 에 [F1, PCI, 데이터…].
 * ELM327 의 자동 포맷(CAF)을 끄고 ISO-TP 를 직접 맞춰요. 연결 유지(3E 00)와 고장코드 읽기(19 02 FF)만 보내요(읽기 전용).
 * 신형(G 시리즈 등)은 ENET 케이블이 필요해서 ELM327 로는 안 돼요.
 */
object BmwExt {
    data class Hit(val target: Int, val name: String, val dtcs: List<Dtc>?, val note: String?)

    private fun hex(b: List<Int>) = b.joinToString("") { "%02X".format(it) }

    /** 한 번 보내고 [F1, PCI, …] 로 시작하는 응답 데이터들을 모아요 */
    private fun ElmConnection.raw(frame: List<Int>, rxId: String): List<List<Int>> {
        val r = command(hex(frame), 1500)
        return r.lines.mapNotNull { l ->
            val t = l.replace(" ", "").uppercase()
            if (!t.startsWith(rxId) || t.length < 7) null else t.substring(3).chunked(2).mapNotNull { it.toIntOrNull(16) }.takeIf { it.firstOrNull() == 0xF1 }
        }
    }

    /** ISO-TP(확장 주소) 요청 하나 → 응답 데이터(서비스 바이트부터) */
    private fun ElmConnection.isotp(ta: Int, payload: List<Int>): List<Int>? {
        val rxId = "6%02X".format(ta)
        val first = raw(listOf(ta, payload.size) + payload, rxId).firstOrNull() ?: return null
        val pci = first.getOrNull(1) ?: return null
        return when (pci shr 4) {
            0 -> first.drop(2).take(pci and 0x0F)
            1 -> {
                val len = ((pci and 0x0F) shl 8) or (first.getOrNull(2) ?: 0)
                val out = first.drop(3).toMutableList()
                val cfs = raw(listOf(ta, 0x30, 0x00, 0x00), rxId)   // 흐름 제어: 전부 보내 줘
                cfs.sortedBy { (it.getOrNull(1) ?: 0x20) and 0x0F }.forEach { out += it.drop(2) }
                out.take(len)
            }
            else -> null
        }
    }

    fun scan(elm: ElmConnection, onProgress: (Int, Int) -> Unit = { _, _ -> }): List<Hit> = elm.exclusive {
        val out = mutableListOf<Hit>()
        try {
            if (command("ATCAF0").lines.none { it.uppercase() == "OK" }) return@exclusive emptyList()
            setHeader("6F1"); setTimeout(120)
            EcuHints.BMW.forEachIndexed { i, (ta, name) ->
                onProgress(i + 1, EcuHints.BMW.size)
                runCatching {
                    setRxFilter("6%02X".format(ta))
                    val tp = isotp(ta, listOf(0x3E, 0x00)) ?: return@runCatching
                    if (tp.firstOrNull() != 0x7E && tp.firstOrNull() != 0x7F) return@runCatching
                    val d = isotp(ta, listOf(0x19, 0x02, 0xFF))
                    val dtcs = if (d != null && d.firstOrNull() == 0x59) d.drop(3).chunked(4).filter { it.size == 4 && (it[0] != 0 || it[1] != 0) }
                        .map { Dtc(Dtc.decode(it[0], it[1]), "%02X".format(it[2]), it[3], Dtc.Kind.UDS, "BMW%02X".format(ta)) } else null
                    out += Hit(ta, name, dtcs, if (dtcs == null) "고장코드 읽기 거부·형식 다름(제조사 고유 코드일 수 있어요)" else null)
                }
            }
        } finally {
            runCatching { command("ATCAF1") }
            forgetState(); runCatching { useFunctionalAddressing() }
        }
        out
    }
}
