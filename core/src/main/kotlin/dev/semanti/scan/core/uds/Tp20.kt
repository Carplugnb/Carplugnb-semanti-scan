package dev.semanti.scan.core.uds

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmException

/**
 * 폭스바겐 그룹의 옛 진단 통신 TP 2.0 (대략 2003~2012년: 골프 5·6, 제타, 파사트 B6, 옥타비아 2, A3 8P, A4 B7 등).
 * CAN 으로 되어 있지만 표준(ISO-TP)과 달라서, 제어기마다 통로를 열고 받았다는 답(ACK)을 주고받아야 해요. 그 위로 KWP2000 이 오가요.
 *
 *  통로 열기   200: [번호] C0 00 10 00 03 01      → 200+번호: 00 D0 00 03 40 07 01  (나는 300 으로 받고 740 으로 보냄)
 *  시간 맞추기 740: A0 0F 8A FF 4A FF             → 300: A1 …
 *  데이터      740: 1n [길이 2] [KWP…]            → 300: B(n+1), 1m [길이 2] [KWP…]   → 740: B(m+1)
 *  통로 닫기   740: A8
 *
 * 제어기는 답을 보내고 0.1초 안에 ACK 를 바라는데 어댑터가 '다 받았어요' 하고 돌아오는 데 그만큼 걸려요. 그래서 짧게(64ms) 듣고 바로 ACK 를 보내고,
 * 아직 답이 안 왔으면 통로 확인(A3)을 보내며 기다려요. ACK 가 늦으면 제어기가 같은 프레임을 다시 보내므로 번호가 겹치는 건 버려요.
 * 참고 구현: I-CAN-hack/pq-flasher (MIT).
 */
internal class Tp20(private val elm: ElmConnection) {
    private var node = -1
    private var sendId = ""; private var recvId = "300"
    private var txSeq = 0; private var rxSeq = 0
    private var usedAt = 0L

    private fun lines(hex: String, rx: String) = ExtLink.framesOf(elm.command(hex).lines, rx)
    private fun exchange(hex: String): List<List<Int>> = lines(hex, recvId).also { usedAt = System.currentTimeMillis() }

    private fun raw() {
        elm.tune(false)
        if (!elm.enterRaw(elm.protocol)) throw ElmException("이 어댑터는 ATCAF0 을 지원하지 않아 이 차의 제어기에 못 물어요")
        elm.exactLength(true)      // 이 통신은 프레임 길이도 뜻이 있어서, 8바이트로 채워 보내면 못 알아듣는 제어기가 있어요
        elm.setAdaptiveTiming(false)
    }

    /** 통로를 열어 달라고 하고, 열렸으면 보낼 CAN ID */
    private fun setup(n: Int, filter: () -> Unit): String? {
        elm.setHeader("200"); filter(); elm.setTimeout(100)
        val b = lines("%02XC00010000301".format(n), "%03X".format(0x200 + n)).firstOrNull { it.size >= 6 && it[1] == 0xD0 } ?: return null
        recvId = "%03X".format(((b[3] and 0x07) shl 8) or b[2])
        return "%03X".format(((b[5] and 0x07) shl 8) or b[4])
    }

    private fun params() { elm.setHeader(sendId); elm.setRxFilter(recvId); elm.setTimeout(64); exchange("A00F8AFF4AFF"); txSeq = 0; rxSeq = 0 }

    fun open(n: Int): Boolean {
        raw()
        // 방금 쓰던 통로면 그대로. 오래 쉬었으면 제어기가 닫았을 수 있어 다시 열어요
        if (node == n && sendId.isNotEmpty() && System.currentTimeMillis() - usedAt < 700) { elm.setHeader(sendId); elm.setRxFilter(recvId); elm.setTimeout(64); return true }
        close()
        sendId = setup(n) { elm.setRxFilter("%03X".format(0x200 + n)) } ?: return false
        node = n; params()
        return true
    }

    fun close() {
        if (node < 0) return
        if (System.currentTimeMillis() - usedAt < 3_000) runCatching { raw(); elm.setHeader(sendId); elm.setRxFilter(recvId); elm.setTimeout(20); exchange("A8") }
        node = -1; sendId = ""
    }

    /** KWP2000 요청 하나 → 답(서비스 바이트부터). '처리 중'(78)이면 진짜 답이 올 때까지 기다려요 */
    fun ask(n: Int, payload: List<Int>, waitMs: Long = 6_000): List<Int>? {
        if (!open(n)) return null
        val parts = (listOf(payload.size shr 8, payload.size and 0xFF) + payload).chunked(7)
        var got = emptyList<List<Int>>()
        parts.forEachIndexed { i, p -> got = exchange("%X%X".format(if (i == parts.lastIndex) 1 else 2, txSeq) + p.joinToString("") { "%02X".format(it) }); txSeq = (txSeq + 1) and 0x0F }
        val buf = mutableListOf<Int>()
        val end = System.currentTimeMillis() + waitMs
        while (true) {
            var ack = false; var done = false
            for (f in got) {
                val op = f[0] shr 4; val seq = f[0] and 0x0F
                when {
                    f[0] == 0xA8 -> { node = -1; sendId = ""; return null }      // 제어기가 통로를 닫았어요
                    op <= 3 -> {
                        if (seq == rxSeq) { buf += f.drop(1); rxSeq = (rxSeq + 1) and 0x0F; if (op == 1 || op == 3) done = true }
                        if (op <= 1) ack = true
                    }
                }
            }
            val len = if (buf.size >= 2) (buf[0] shl 8) or buf[1] else Int.MAX_VALUE
            if (ack) got = exchange("B%X".format(rxSeq))
            if (done && buf.size - 2 >= len) {
                val msg = buf.subList(2, 2 + len).toList(); buf.clear()
                if (!(msg.size >= 3 && msg[0] == 0x7F && msg[2] == 0x78)) return msg
            }
            if (System.currentTimeMillis() > end) return null
            if (!ack || got.isEmpty()) got = exchange("A3")
        }
    }

    /** 1~6F 를 훑어 통로를 열어 주는 제어기 번호를 모아요 */
    fun sweep(skip: Set<Int>, onProgress: (Int, Int) -> Unit): List<Int> {
        raw(); close(); raw()
        val all = (0x01..0x6F).filter { it !in skip }; val out = mutableListOf<Int>()
        all.forEachIndexed { i, n ->
            onProgress(i + 1, all.size)
            val id = setup(n) { if (elm.profile.supportsMask) elm.setRxMask("200", "700") else elm.setRxFilter("%03X".format(0x200 + n)) } ?: return@forEachIndexed
            out += n; node = n; sendId = id; params(); close()
        }
        return out
    }

    companion object {
        /** 제어기가 알려 주는 부품 이름("ESP FRONT MK60")으로 무슨 제어기인지 알아봐요 */
        private val PARTS = listOf(
            "변속기" to "DSG|AQ ?250|AG6|GSG|0AM|GETRIEBE", "ABS" to "ESP|ABS|MK ?60|MK ?70", "에어백" to "AIRBAG|VW[0-9]AIR", "계기판" to "KOMBI", "게이트웨이" to "GATEWAY|GW-", "전동 조향" to "EPS|LENK|SERVO",
            "중앙 전장" to "STSG|BORDNETZ|BSG|BCM|ILM", "공조" to "CLIMA|KLIMA|HEIZ", "편의 장치" to "KSG|KOMFORT|ZKE", "운전석 도어" to "TUER.?FS|TSG.?FS|TUER-SG 009", "동승석 도어" to "TUER.?BF|TSG.?BF", "도어" to "TUER|TSG",
            "주차 보조" to "PARK|EPH|PDC", "오디오" to "RADIO|RCD|RNS|SOUND|MMI|DSP", "내비게이션" to "NAVI", "사륜구동" to "HALDEX|ALLRAD", "조향 칼럼" to "LENKS|SMLS|LSM", "휴대전화" to "FSE|TELEFON|UHV", "시트" to "SITZ", "트레일러" to "ANHAENG|AHK",
            "전조등" to "AFS|LWR|LEUCHT", "주차 브레이크" to "EPB|PARKBREMSE", "크루즈 레이더" to "ACC", "타이어 공기압" to "RDK|REIFEN", "이모빌라이저" to "IMMO|WFS", "엔진" to "MOTOR|MED[0-9]|EDC|TFSI|TDI|FSI|SIMOS",
        ).map { it.first to Regex(it.second) }
        fun nameOf(part: String): String? = part.uppercase().let { t -> PARTS.firstOrNull { it.second.containsMatchIn(t) }?.first }
    }
}
