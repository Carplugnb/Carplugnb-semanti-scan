package dev.semanti.scan.core.uds

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmException

/**
 * 확장 주소로 주고받는 ISO-TP. CAN 프레임 첫 바이트에 제어기 번호를 적어요.
 *  - BMW·미니(E9x 이후): 6F1 [제어기, PCI, 데이터…] → 6xx [F1, PCI, 데이터…]
 *  - 토요타·렉서스의 게이트웨이 뒤 제어기: 750 [번호, …] → 758 [번호, …]
 * 어댑터의 자동 포맷(ATCAF)은 이 모양을 몰라서 끄고, 길이·이어 받기를 여기서 직접 맞춰요. 클론 어댑터에서도 되는 명령만 써요.
 */
internal class ExtLink(private val elm: ElmConnection, tx: String, private val rx: String) {
    private val id = tx.substring(0, 3)
    private val node = Route.node(tx)
    /** 답의 첫 바이트: BMW 는 진단기 번호(F1), 토요타는 제어기 번호 그대로 */
    private val echo = if (id == "6F1") 0xF1 else node
    /** 끝까지 못 받은 긴 답 */
    var partial: List<Int>? = null; private set

    private fun hex(b: List<Int>) = b.joinToString("") { "%02X".format(it) }

    fun open(waitMs: Int = 160) {
        elm.tune(false)
        if (!elm.enterRaw(elm.protocol)) throw ElmException("이 어댑터는 ATCAF0 을 지원하지 않아 이 제조사의 제어기에 못 물어요")
        elm.setHeader(id); elm.setRxFilter(rx); elm.setAdaptiveTiming(false); elm.setTimeout(waitMs)
    }

    /** 프레임 하나를 보내고, 이 제어기가 보낸 프레임들을 번호 바이트를 떼고 돌려줘요 */
    private fun exchange(frame: List<Int>): List<List<Int>> = framesOf(elm.command(hex(frame)).lines, rx).filter { it.first() == echo }.map { it.drop(1) }.filter { it.isNotEmpty() }

    /** 요청 하나 → 받은 메시지들(서비스 바이트부터) */
    fun ask(payload: List<Int>): List<List<Int>> {
        partial = null
        val first = if (payload.size <= 6) exchange(listOf(node, payload.size) + payload) else {
            // 긴 요청: 첫 프레임 → 상대의 '계속 보내' → 이어지는 프레임
            val go = exchange(listOf(node, 0x10 or (payload.size shr 8), payload.size and 0xFF) + payload.take(5))
            if (go.none { it[0] shr 4 == 3 }) go else { val rest = payload.drop(5).chunked(6); rest.flatMapIndexed { i, c -> exchange(listOf(node, 0x20 or ((i + 1) and 0x0F)) + c) } }
        }
        val out = mutableListOf<List<Int>>()
        for (f in first) when (f[0] shr 4) {
            0 -> out += f.drop(1).take(f[0] and 0x0F)
            1 -> {
                val len = ((f[0] and 0x0F) shl 8) or (f.getOrNull(1) ?: 0)
                val buf = f.drop(2).toMutableList(); var sn = 1
                while (buf.size < len) {
                    // 어댑터 버퍼가 넘치지 않게 15줄씩, 줄 사이 10ms
                    val need = (len - buf.size + 5) / 6
                    val more = exchange(listOf(node, 0x30, if (need > BLOCK) BLOCK else 0, 0x0A)).filter { it[0] shr 4 == 2 }
                    val before = buf.size
                    for (c in more) if (c[0] and 0x0F == sn and 0x0F) { buf += c.drop(1); sn++ }
                    if (buf.size == before) break
                }
                if (buf.size >= len) out += buf.take(len) else partial = buf
            }
        }
        return out
    }

    companion object {
        private const val BLOCK = 15
        /** "612F1027E00…" → 데이터 바이트. 주소가 다른 줄은 버려요 */
        fun framesOf(lines: List<String>, rx: String): List<List<Int>> = lines.mapNotNull { l ->
            val t = l.replace(" ", "").uppercase()
            if (!t.startsWith(rx.uppercase()) || t.length < rx.length + 2) null else t.substring(rx.length).chunked(2).mapNotNull { it.toIntOrNull(16) }.takeIf { it.isNotEmpty() }
        }
    }
}
