package dev.semanti.scan.core.tesla

import java.io.ByteArrayOutputStream

/**
 * 테슬라 메시지(Protocol Buffers)를 읽는 최소한의 도구. 칸 번호로만 꺼내요.
 * 칸 번호와 뜻은 테슬라가 공개한 규격(teslamotors/vehicle-command, Apache-2.0)의 .proto 파일을 따라요.
 */
class Pb private constructor(private val f: Map<Int, List<Any>>) {
    fun has(n: Int) = n in f
    private fun last(n: Int): Any? = f[n]?.lastOrNull()
    fun long(n: Int): Long? = when (val v = last(n)) { is Long -> v; is Int -> v.toLong() and 0xFFFFFFFFL; else -> null }
    fun int(n: Int): Int? = long(n)?.toInt()
    fun bool(n: Int): Boolean? = long(n)?.let { it != 0L }
    fun float(n: Int): Double? = (last(n) as? Int)?.let { Float.fromBits(it).toDouble() }?.takeIf { !it.isNaN() && !it.isInfinite() }
    fun bytes(n: Int): ByteArray? = last(n) as? ByteArray
    fun str(n: Int): String? = bytes(n)?.toString(Charsets.UTF_8)
    fun msg(n: Int): Pb? = bytes(n)?.let { parse(it) }
    /** 빈 메시지 하나로 고르는 값(oneof 안의 Void)에서 고른 칸 번호 */
    fun which(): Int? = f.keys.firstOrNull()

    companion object {
        class Bad(m: String) : Exception(m)
        val EMPTY = Pb(emptyMap())
        fun parse(b: ByteArray): Pb {
            val out = LinkedHashMap<Int, MutableList<Any>>(); var i = 0
            fun varint(): Long { var r = 0L; var s = 0
                while (true) { if (i >= b.size || s > 63) throw Bad("메시지가 중간에 끊겼어요"); val x = b[i++].toInt(); r = r or ((x and 0x7F).toLong() shl s); if (x and 0x80 == 0) return r; s += 7 } }
            while (i < b.size) {
                val tag = varint(); val n = (tag ushr 3).toInt(); if (n <= 0) throw Bad("칸 번호가 이상해요")
                val v: Any = when ((tag and 7).toInt()) {
                    0 -> varint()
                    1 -> { if (i + 8 > b.size) throw Bad("메시지가 중간에 끊겼어요"); var r = 0L; for (k in 7 downTo 0) r = (r shl 8) or (b[i + k].toLong() and 0xFF); i += 8; r }
                    2 -> { val len = varint(); if (len < 0 || len > b.size - i) throw Bad("메시지가 중간에 끊겼어요"); b.copyOfRange(i, i + len.toInt()).also { i += len.toInt() } }
                    5 -> { if (i + 4 > b.size) throw Bad("메시지가 중간에 끊겼어요"); var r = 0; for (k in 3 downTo 0) r = (r shl 8) or (b[i + k].toInt() and 0xFF); i += 4; r }
                    else -> throw Bad("모르는 형식이에요")
                }
                out.getOrPut(n) { mutableListOf() } += v
            }
            return Pb(out)
        }
        fun build(block: PbOut.() -> Unit): ByteArray = PbOut().apply(block).done()
    }
}

/** 메시지 쓰기. 보내는 메시지는 몇 가지뿐이라 필요한 형식만 있어요 */
class PbOut {
    private val o = ByteArrayOutputStream()
    private fun varint(x: Long) { var v = x; while (v and 0x7FL.inv() != 0L) { o.write((v and 0x7F).toInt() or 0x80); v = v ushr 7 }; o.write(v.toInt()) }
    fun num(n: Int, v: Long) { varint(n.toLong() shl 3); varint(v) }
    fun num(n: Int, v: Int) = num(n, v.toLong())
    fun fixed32(n: Int, v: Int) { varint(n.toLong() shl 3 or 5); for (k in 0..3) o.write(v ushr (8 * k) and 0xFF) }
    fun float(n: Int, v: Double) = fixed32(n, v.toFloat().toRawBits())
    fun bytes(n: Int, b: ByteArray) { varint(n.toLong() shl 3 or 2); varint(b.size.toLong()); o.write(b, 0, b.size) }
    fun str(n: Int, s: String) = bytes(n, s.toByteArray(Charsets.UTF_8))
    fun msg(n: Int, block: PbOut.() -> Unit = {}) = bytes(n, PbOut().apply(block).done())
    fun done(): ByteArray = o.toByteArray()
}
