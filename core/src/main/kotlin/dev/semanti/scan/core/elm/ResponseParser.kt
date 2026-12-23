package dev.semanti.scan.core.elm

/** 한 ECU가 보낸 메시지(ISO-TP로 이어 붙인 뒤의 데이터) */
data class EcuMessage(val source: String, val data: ByteArray) {
    val hex: String get() = data.toHex()
    override fun equals(other: Any?) = other is EcuMessage && other.source == source && other.data.contentEquals(data)
    override fun hashCode() = source.hashCode() * 31 + data.contentHashCode()
}

fun ByteArray.toHex(sep: String = ""): String = joinToString(sep) { "%02X".format(it.toInt() and 0xFF) }
fun String.hexToBytes(): ByteArray {
    val t = replace(" ", "")
    require(t.length % 2 == 0 && t.all { it.isDigit() || it.uppercaseChar() in 'A'..'F' }) { "16진수가 아니에요: $this" }
    return ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

/**
 * ATH1(헤더 켬)·ATS0(띄어쓰기 끔) 상태의 응답 줄을 ECU별 메시지로 바꿔요.
 * - CAN 11bit: "7E8064100BE3FA813" → 출처 7E8, PCI 06, 데이터
 * - CAN 29bit: "18DAF110064100..." → 출처는 마지막 바이트(10)
 * - CAN 아닌 것(K-line, J1850): "486B104100BE3FA813C7" → 헤더 3바이트, 마지막 체크섬. 줄마다 한 메시지.
 */
object ResponseParser {
    fun parse(lines: List<String>, protocol: ObdProtocol): List<EcuMessage> {
        val clean = lines.map { it.replace(" ", "").uppercase() }
            .filter { l -> l.isNotEmpty() && l.all { it.isDigit() || it in 'A'..'F' } }
        if (clean.isEmpty()) return emptyList()
        return when {
            protocol.isCan -> parseCan(clean, if (protocol.is29bit) 8 else 3)
            protocol == ObdProtocol.UNKNOWN || protocol == ObdProtocol.AUTO -> {
                // 모르면 길이로 짐작: 11bit CAN 줄은 홀수 길이
                if (clean.all { it.length % 2 == 1 }) parseCan(clean, 3) else parseLegacy(clean)
            }
            protocol == ObdProtocol.KWP_FAST || protocol == ObdProtocol.KWP_5BAUD -> clean.mapNotNull { parseKwp(it) }
            else -> parseLegacy(clean)
        }
    }

    /**
     * KWP2000(ISO 14230-2) 한 줄: 형식 바이트의 위 2비트가 주소가 있는지, 아래 6비트가 길이예요.
     * 길이가 0 이면 주소 뒤에 길이 바이트가 따로 와요(63바이트보다 긴 답 — 고장코드가 많은 트럭에서 나와요).
     */
    private fun parseKwp(l: String): EcuMessage? {
        val b = runCatching { l.hexToBytes() }.getOrNull() ?: return null
        if (b.size < 3) return null
        val fmt = b[0].toInt() and 0xFF
        val addressed = fmt and 0xC0 != 0
        var i = if (addressed) 3 else 1
        var n = fmt and 0x3F
        if (n == 0) { n = b.getOrNull(i)?.toInt()?.and(0xFF) ?: return null; i++ }
        if (b.size < i + 1) return null
        return EcuMessage(if (addressed) "%02X".format(b[2].toInt() and 0xFF) else "", b.copyOfRange(i, minOf(b.size, i + n)))
    }

    private fun parseCan(lines: List<String>, headerLen: Int): List<EcuMessage> {
        val bySource = LinkedHashMap<String, MutableList<ByteArray>>()
        for (l in lines) {
            if (l.length <= headerLen + 1) continue
            val header = l.substring(0, headerLen)
            val source = if (headerLen == 8) header.substring(6, 8) else header
            val payload = runCatching { l.substring(headerLen).hexToBytes() }.getOrNull() ?: continue
            bySource.getOrPut(source) { mutableListOf() }.add(payload)
        }
        val out = mutableListOf<EcuMessage>()
        for ((src, frames) in bySource) out += isoTp(src, frames)
        return out
    }

    /** ISO-TP 프레임(PCI) 이어 붙이기. 한 출처가 여러 메시지를 보낼 수도 있어요. */
    fun isoTp(source: String, frames: List<ByteArray>): List<EcuMessage> {
        val out = mutableListOf<EcuMessage>()
        var buf: java.io.ByteArrayOutputStream? = null
        var expected = 0
        for (f in frames) {
            if (f.isEmpty()) continue
            val pci = f[0].toInt() and 0xFF
            when (pci shr 4) {
                0x0 -> { // 단일 프레임
                    val len = pci and 0x0F
                    if (len == 0 && f.size > 1) { // CAN-FD 확장 길이
                        val l2 = f[1].toInt() and 0xFF
                        out += EcuMessage(source, f.copyOfRange(2, minOf(f.size, 2 + l2)))
                    } else out += EcuMessage(source, f.copyOfRange(1, minOf(f.size, 1 + len)))
                }
                0x1 -> { // 첫 프레임
                    expected = ((pci and 0x0F) shl 8) or (f.getOrNull(1)?.toInt()?.and(0xFF) ?: 0)
                    buf = java.io.ByteArrayOutputStream().also { it.write(f, 2, f.size - 2) }
                }
                0x2 -> { // 이어지는 프레임
                    buf?.write(f, 1, f.size - 1)
                    val b = buf
                    if (b != null && b.size() >= expected) {
                        out += EcuMessage(source, b.toByteArray().copyOf(expected)); buf = null
                    }
                }
                0x3 -> {} // 흐름 제어 — 무시
                else -> out += EcuMessage(source, f) // PCI가 없는 형태(ATCAF0 등)
            }
        }
        // 덜 받은 멀티프레임도 있는 만큼 넘겨요(어댑터 버퍼가 넘친 경우)
        buf?.let { if (it.size() > 0) out += EcuMessage(source, it.toByteArray()) }
        return out
    }

    private fun parseLegacy(lines: List<String>): List<EcuMessage> = lines.mapNotNull { l ->
        val b = runCatching { l.hexToBytes() }.getOrNull() ?: return@mapNotNull null
        if (b.size < 5) return@mapNotNull null
        EcuMessage("%02X".format(b[2].toInt() and 0xFF), b.copyOfRange(3, b.size - 1))
    }
}
