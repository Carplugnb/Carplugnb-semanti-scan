package dev.semanti.scan.core.elm

import java.io.ByteArrayOutputStream

/** 한 ECU가 보낸 메시지(ISO-TP로 이어 붙인 뒤의 데이터). [whole] 이 false 면 중간에 끊겨서 앞부분만 맞는 답이에요 */
data class EcuMessage(val source: String, val data: ByteArray, val whole: Boolean = true) {
    val hex: String get() = data.toHex()
    /** '처리 중'(7F xx 78)이 아닌 진짜 답인지 */
    val final: Boolean get() = !(data.size >= 3 && data[0] == 0x7F.toByte() && data[2] == 0x78.toByte())
    override fun equals(other: Any?) = other is EcuMessage && other.source == source && other.data.contentEquals(data)
    override fun hashCode() = source.hashCode() * 31 + data.contentHashCode()
}

fun ByteArray.toHex(sep: String = ""): String = joinToString(sep) { "%02X".format(it.toInt() and 0xFF) }
fun String.hexToBytes(): ByteArray {
    val t = replace(" ", "")
    require(t.length % 2 == 0 && t.all { it.isDigit() || it.uppercaseChar() in 'A'..'F' }) { "16진수가 아니에요: $this" }
    return ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

/** 답 한 번을 푼 결과. [torn] 은 글자나 줄이 빠진 흔적이 있는데 그 제어기의 온전한 답도 못 받았다는 뜻이에요(다시 물어야 해요) */
class Parsed(val messages: List<EcuMessage>, val torn: Boolean)

/**
 * 이 진단기와 제어기가 답을 적는 버릇. 연결하는 동안 배워서 글자가 빠진 줄을 가려내는 데 써요.
 * 어댑터가 화면에 적는 줄에는 검사값이 없어서, 글자가 빠져도 그대로 읽으면 엉뚱한 고장코드가 돼요.
 */
class LineStyle {
    /** 짧은 답을 8바이트로 채워 적는지(true), 쓴 만큼만 적는지(false). 제어기마다 */
    private val pads = HashMap<String, Boolean>(); private val doubt = HashMap<String, Boolean>(); private var flips = 0
    /** K라인·J1850 줄 끝의 검사합이 맞은 횟수. 두 번 맞은 뒤로는 안 맞는 줄을 버려요(검사합을 안 붙이는 진단기도 있어요) */
    private var sums = 0
    fun sum(ok: Boolean): Boolean { if (ok) sums++; return ok || sums < 2 }
    /** 한 줄짜리 답의 길이가 앞뒤가 맞는지. [size] 는 받은 바이트, [len] 은 첫 바이트에 적힌 길이 */
    fun fits(src: String, size: Int, len: Int): Boolean {
        if (size != 8 && size != len + 1) return false
        if (len == 7 || flips > 5) return true            // 꽉 찬 줄은 버릇과 상관없고, 섞어 쓰는 차면 이걸로는 못 가려요
        val now = size == 8; val old = pads[src] ?: pads.values.distinct().singleOrNull()?.takeIf { pads.size > 1 }
        if (old == null || old == now) { pads[src] = now; doubt.remove(src); return true }
        if (doubt[src] == now) { pads[src] = now; doubt.remove(src); flips++; return true }     // 두 번 잇달아 이러면 빠진 게 아니라 그렇게 적는 거예요
        doubt[src] = now; return false
    }
}

/**
 * ATH1(헤더 켬)·ATS0(띄어쓰기 끔) 상태의 응답 줄을 ECU별 메시지로 바꿔요.
 * - CAN 11bit: "7E8064100BE3FA813" → 출처 7E8, PCI 06, 데이터
 * - CAN 29bit: "18DAF110064100..." → 출처는 마지막 바이트(10)
 * - CAN 아닌 것(K-line, J1850): "486B104100BE3FA813C7" → 헤더 3바이트, 마지막 체크섬. 줄마다 한 메시지.
 *
 * 값싼 진단기는 바쁠 때 글자나 줄을 흘려요. 여러 줄짜리 답에서 한 줄이 빠지면 그 뒤가 전부 밀려 없는 고장코드가 되므로,
 * 순서 번호와 길이가 맞는 것만 온전한 답(whole)으로 돌려주고 아니면 [Parsed.torn] 으로 알려요.
 */
object ResponseParser {
    /** 온전한 답만 */
    fun parse(lines: List<String>, protocol: ObdProtocol): List<EcuMessage> = read(lines, protocol).messages.filter { it.whole }

    private fun hex(c: Char) = c in '0'..'9' || c in 'A'..'F'
    /** 어댑터의 말(NO DATA 등)이 아니라 다른 글자가 섞인 데이터 줄인지 */
    private fun smudged(l: String) = l.length >= 6 && l.count { hex(it) }.let { it >= 5 && it * 4 >= l.length * 3 } && !l.startsWith("ELM")

    fun read(lines: List<String>, protocol: ObdProtocol, style: LineStyle = LineStyle()): Parsed {
        val all = lines.map { it.replace(" ", "").uppercase() }.filter { it.isNotEmpty() }
        val clean = all.filter { l -> l.all { hex(it) } }; val junk = all.any { l -> !l.all { hex(it) } && smudged(l) }
        if (clean.isEmpty()) return Parsed(emptyList(), junk)
        return when {
            protocol.isCan -> readCan(clean, if (protocol.is29bit) 8 else 3, style, junk)
            protocol == ObdProtocol.UNKNOWN || protocol == ObdProtocol.AUTO ->
                // 모르면 길이로 짐작: 11bit CAN 줄은 홀수 길이
                if (clean.all { it.length % 2 == 1 }) readCan(clean, 3, style, junk) else readLines(clean, junk) { legacy(it) { true } }
            protocol == ObdProtocol.KWP_FAST || protocol == ObdProtocol.KWP_5BAUD -> readLines(clean, junk) { kwp(it, style) }
            else -> readLines(clean, junk) { legacy(it) { b -> style.sum(if (protocol == ObdProtocol.ISO9141) sumOk(b) else crcOk(b)) } }
        }
    }

    private fun readLines(lines: List<String>, junk: Boolean, one: (ByteArray) -> EcuMessage?): Parsed {
        var hurt = junk
        val out = lines.mapNotNull { l -> (if (l.length % 2 == 0) one(l.hexToBytes()) else null) ?: run { hurt = true; null } }
        return Parsed(out, hurt)
    }
    private fun sumOk(b: ByteArray) = b.size > 1 && (b.dropLast(1).sumOf { it.toInt() and 0xFF } and 0xFF) == (b.last().toInt() and 0xFF)
    /** SAE J1850 CRC-8 */
    private fun crcOk(b: ByteArray): Boolean {
        var c = 0xFF
        for (k in 0 until b.size - 1) { c = c xor (b[k].toInt() and 0xFF); repeat(8) { c = if (c and 0x80 != 0) (c shl 1) xor 0x1D else c shl 1; c = c and 0xFF } }
        return (c xor 0xFF) == (b.last().toInt() and 0xFF)
    }

    /**
     * KWP2000(ISO 14230-2) 한 줄: 형식 바이트의 위 2비트가 주소가 있는지, 아래 6비트가 길이예요.
     * 길이가 0 이면 주소 뒤에 길이 바이트가 따로 와요(63바이트보다 긴 답 — 고장코드가 많은 트럭에서 나와요).
     */
    private fun kwp(b: ByteArray, style: LineStyle): EcuMessage? {
        if (b.size < 3) return null
        val fmt = b[0].toInt() and 0xFF
        val addressed = fmt and 0xC0 != 0
        var i = if (addressed) 3 else 1
        var n = fmt and 0x3F
        if (n == 0) { n = b.getOrNull(i)?.toInt()?.and(0xFF) ?: return null; i++ }
        if (n == 0 || b.size < i + n) return null                                  // 적힌 길이보다 짧으면 글자가 빠진 줄
        if (b.size == i + n + 1 && !style.sum(sumOk(b))) return null
        return EcuMessage(if (addressed) "%02X".format(b[2].toInt() and 0xFF) else "", b.copyOfRange(i, i + n))
    }

    private fun legacy(b: ByteArray, sum: (ByteArray) -> Boolean): EcuMessage? = if (b.size < 5 || !sum(b)) null else EcuMessage("%02X".format(b[2].toInt() and 0xFF), b.copyOfRange(3, b.size - 1))

    private fun readCan(lines: List<String>, headerLen: Int, style: LineStyle, junk: Boolean): Parsed {
        var torn = junk
        val bySource = LinkedHashMap<String, MutableList<ByteArray?>>()       // null = 망가진 줄
        for (l in lines) {
            if (l.length <= headerLen + 1) { torn = true; continue }
            val header = l.substring(0, headerLen); val body = l.substring(headerLen)
            bySource.getOrPut(if (headerLen == 8) header.substring(6, 8) else header) { mutableListOf() }.add(if (body.length % 2 == 0) body.hexToBytes() else null)
        }
        val out = mutableListOf<EcuMessage>()
        for ((src, frames) in bySource) {
            val (msgs, hurt) = isoTp(src, frames, style); out += msgs
            // 앞 응답의 찌꺼기가 섞여 와도, 이번 물음의 온전한 답이 있으면 괜찮아요
            if (hurt && msgs.none { it.whole && it.final }) torn = true
        }
        return Parsed(out, torn)
    }

    private val FD = setOf(12, 16, 20, 24, 32, 48, 64)

    /** ISO-TP 프레임 이어 붙이기. 한 출처가 여러 메시지를 보낼 수도 있어요. 두 번째 값은 빠지거나 망가진 줄이 있었는지 */
    private fun isoTp(src: String, frames: List<ByteArray?>, style: LineStyle): Pair<List<EcuMessage>, Boolean> {
        val out = mutableListOf<EcuMessage>(); var hurt = false
        var buf: ByteArrayOutputStream? = null; var expected = 0; var next = 0
        // 끝까지 못 받은 긴 답은 순서가 맞는 데까지만 넘겨요(어댑터 버퍼가 넘친 경우에 앞부분이라도 쓰려고)
        fun cut() { buf?.let { hurt = true; if (it.size() > 0) out += EcuMessage(src, it.toByteArray(), false) }; buf = null }
        for (f in frames) {
            if (f == null || f.isEmpty()) { hurt = true; cut(); continue }
            val pci = f[0].toInt() and 0xFF; val fd = f.size in FD
            when (pci shr 4) {
                0x0 -> { // 단일 프레임
                    val len = pci and 0x0F
                    if (len == 0) { // CAN-FD 확장 길이
                        val n = f.getOrNull(1)?.toInt()?.and(0xFF) ?: 0
                        if (fd && n in 8..f.size - 2) { cut(); out += EcuMessage(src, f.copyOfRange(2, 2 + n)) } else hurt = true
                    } else if (len <= 7 && style.fits(src, f.size, len)) { cut(); out += EcuMessage(src, f.copyOfRange(1, 1 + len)) }
                    else hurt = true
                }
                0x1 -> { // 첫 프레임
                    cut()
                    expected = ((pci and 0x0F) shl 8) or (f.getOrNull(1)?.toInt()?.and(0xFF) ?: 0)
                    if (f.size != 8 && !fd || expected < 8) hurt = true
                    else { buf = ByteArrayOutputStream().also { it.write(f, 2, f.size - 2) }; next = 1 }
                }
                0x2 -> { // 이어지는 프레임
                    val b = buf; val sn = pci and 0x0F
                    if (b == null) hurt = true
                    else if (next > 1 && sn == (next - 1) and 0x0F) {}          // 같은 줄이 두 번 왔어요
                    else {
                        val left = expected - b.size(); val n = f.size - 1
                        // 중간 줄은 꽉 차야 하고, 마지막 줄은 남은 만큼이거나 꽉 차야 해요
                        if (sn != next and 0x0F || !fd && n != 7 && n != left || n < minOf(left, 7)) { hurt = true; cut() }
                        else {
                            b.write(f, 1, n); next++
                            if (b.size() >= expected) { out += EcuMessage(src, b.toByteArray().copyOf(expected)); buf = null }
                        }
                    }
                }
                0x3 -> {} // 흐름 제어 — 무시
                else -> hurt = true // 진단 통신에는 없는 모양: 앞 글자가 빠졌거나 다른 프레임이 섞였어요
            }
        }
        cut()
        return out to hurt
    }
}
