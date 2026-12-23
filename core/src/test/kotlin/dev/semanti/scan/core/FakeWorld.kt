package dev.semanti.scan.core

import dev.semanti.scan.core.elm.ElmTransport
import java.io.ByteArrayOutputStream

/**
 * 제조사마다 다른 통신을 흉내 내는 가상 차. CAN 프레임 하나하나를 만들어 주고받아서, 주소·필터·흐름 제어를 하나라도 틀리면 답이 안 와요.
 *  - 11비트와 29비트를 같이 쓰는 차, 확장 주소(BMW 6F1, 토요타 750), 폭스바겐 TP 2.0, GM 의 낱개 프레임(A9), K라인으로 표준 OBD 만 하는 차
 */
class FakeWorld(private val units: List<Unit>, private val home: Char = '6', private val adapter: Adapter = Adapter(), private val vin: String? = null) : ElmTransport {
    /** @param mask ATCF/ATCM 이 되는지  @param fc 흐름 제어 주소(ATFC…)를 받는지 */
    data class Adapter(val mask: Boolean = true, val fc: Boolean = true, val v1: Boolean = true)

    /** 제어기 하나. tx·rx 는 CAN ID(16진). ext 는 확장 주소로 받을 때의 번호, echo 는 답의 첫 바이트 */
    class Unit(val tx: String, val rx: String, val ext: Int? = null, val echo: Int? = null, val group: List<String> = emptyList(), val a9: String? = null, val answer: (List<Int>) -> List<List<Int>>) {
        val x29 get() = tx.length == 8
        var pending: List<List<Int>> = emptyList()       // 흐름 제어를 기다리는 나머지 프레임
        var ff: MutableList<Int>? = null; var need = 0   // 긴 요청 받는 중
    }

    override val name = "가상 차"
    private val out = ByteArrayOutputStream(); private val inBuf = StringBuilder()
    private var echo = true; private var spaces = true; private var headers = false; private var caf = true; private var v1 = false
    private var proto = '0'; private var found = false
    private var sh = "7DF"; private var cp = "18"
    private var cra: String? = null; private var cf: Long? = null; private var cm: Long? = null
    private var fcUser = false; private var fcHeader = ""; private var st = 50; private var adaptive = true
    /** 진짜 어댑터였으면 걸렸을 시간(어림): 명령 하나 오가는 데 30ms, 답 없는 요청은 기다린 만큼 더 */
    var clockMs = 0L; private set
    var asked = 0; private set
    private val tp = HashMap<Int, Tp>()       // 열린 TP 2.0 통로

    private fun x29() = proto == '7' || proto == '9'
    private fun can() = proto in "6789"
    private fun id(): String = if (sh.length == 8) sh else if (sh.length == 6 && x29()) cp + sh else sh

    @Synchronized override fun write(data: ByteArray) {
        inBuf.append(String(data, Charsets.US_ASCII))
        while (true) { val i = inBuf.indexOf("\r"); if (i < 0) break; val c = inBuf.substring(0, i).trim(); inBuf.delete(0, i + 1); respond(c) }
    }
    @Synchronized override fun read(buffer: ByteArray, timeoutMs: Long): Int {
        val b = out.toByteArray(); if (b.isEmpty()) return 0
        val n = minOf(buffer.size, b.size); System.arraycopy(b, 0, buffer, 0, n); out.reset(); out.write(b, n, b.size - n); return n
    }
    override fun close() {}

    private fun emit(lines: List<String>, raw: String) { out.write(((if (echo) listOf(raw) else emptyList()) + lines).joinToString("\r", postfix = "\r\r>").toByteArray(Charsets.US_ASCII)) }

    private fun respond(raw: String) {
        val c = raw.uppercase().replace(" ", ""); clockMs += 30
        if (c.startsWith("AT")) { emit(listOf(at(c.substring(2))), raw); return }
        if (c.isEmpty() || c.startsWith("ST") || !c.all { it.isDigit() || it in 'A'..'F' }) { emit(listOf("?"), raw); return }
        val d = c.chunked(2).map { it.toIntOrNull(16) ?: 0 }; asked++
        if (proto == '0') { if (home == '-') { emit(listOf("SEARCHING...", "UNABLE TO CONNECT"), raw); clockMs += 6000; return }; proto = home; found = true }
        if (!can()) { val r = kline(d); if (r == null) clockMs += st * 4L; emit(r ?: listOf("NO DATA"), raw); return }
        val frames = if (caf) { if (d.size > 7) { emit(listOf("?"), raw); return }; bus(id(), listOf(d.size) + d + List(7 - d.size) { 0 }, auto = true) } else bus(id(), if (v1) d else d + List(8 - d.size) { 0 }, auto = false)
        val seen = frames.filter { (src, _) -> passes(src) }
        // 답이 하나도 안 보이면 정해 둔 시간을 꼬박 기다려요. 적응형이면 답이 온 뒤 금방 끝내요
        clockMs += if (seen.isEmpty()) st * 4L else if (adaptive) 40 else st * 4L
        emit(seen.map { (src, b) -> val h = b.joinToString(if (spaces) " " else "") { "%02X".format(it) }; if (headers) src + (if (spaces) " " else "") + h else h }.ifEmpty { listOf("NO DATA") }, raw)
    }

    private fun passes(src: String): Boolean {
        val v = src.toLong(16)
        cra?.let { return v == it.toLong(16) }
        val f = cf; val m = cm; if (f != null && m != null) return v and m == f and m
        return if (src.length == 3) v in 0x7E8L..0x7EFL else v and 0x1FFFFF00L == 0x18DAF100L
    }

    /** 프레임 하나를 버스에 올리고, 돌아온 프레임들 */
    private fun bus(to: String, f: List<Int>, auto: Boolean): List<Pair<String, List<Int>>> {
        val replies = mutableListOf<Pair<String, List<Int>>>()
        if (to.length == 3 && !x29()) replies += tp20(to, f)
        for (u in units.filter { it.x29 == x29() && (it.tx.equals(to, true) || to in it.group) }) {
            val body = if (u.ext != null) { if (f.firstOrNull() != u.ext && f.firstOrNull() != 0xDF) continue; f.drop(1) } else f
            val pre = listOfNotNull(u.echo)
            fun put(b: List<Int>) { replies += u.rx to (pre + b).let { it + List(8 - it.size) { 0 } } }
            when (body[0] shr 4) {
                0 -> if (body.getOrNull(1) == 0xA9 && u.a9 != null) {      // GM: 코드 하나에 프레임 하나씩, 받는 주소도 달라요. 끝은 00 00
                    val own = u.tx.toInt(16).let { "%03X".format(if (it >= 0x700) it - 0x200 + 8 else it + 0x300) }
                    (u.a9.chunked(8).filter { it.isNotEmpty() } + "00000000").forEach { c -> replies += own to (listOf(0x81) + c.chunked(2).map { it.toInt(16) } + listOf(0, 0, 0)) }
                } else { u.pending = emptyList(); u.answer(body.drop(1).take(body[0] and 0x0F)).forEach { a -> send(u, a, ::put, auto) } }
                1 -> { u.ff = body.drop(2).toMutableList(); u.need = ((body[0] and 0x0F) shl 8) or body[1]; put(listOf(0x30, 0, 0)) }
                2 -> u.ff?.let { b -> b += body.drop(1); if (b.size >= u.need) { u.ff = null; u.answer(b.take(u.need)).forEach { a -> send(u, a, ::put, auto) } } }
                3 -> { val bs = body.getOrElse(1) { 0 }; val go = if (bs == 0) u.pending else u.pending.take(bs); u.pending = u.pending.drop(go.size); go.forEach { put(it) } }
            }
        }
        return replies
    }

    private fun send(u: Unit, a: List<Int>, put: (List<Int>) -> kotlin.Unit, auto: Boolean) {
        val room = if (u.echo != null) 6 else 7
        if (a.size <= room) { put(listOf(a.size) + a); return }
        put(listOf(0x10 or (a.size shr 8), a.size and 0xFF) + a.take(room - 1))
        val rest = a.drop(room - 1).chunked(room).mapIndexed { i, c -> listOf(0x20 or ((i + 1) and 0x0F)) + c }
        // 어댑터가 보내는 '계속 보내'가 이 제어기의 요청 주소로 가야 나머지가 와요
        val fcTo = if (fcUser) fcHeader else if (u.rx.length == 3) "%03X".format(u.rx.toInt(16) - 8) else u.rx.substring(0, 4) + u.rx.substring(6, 8) + u.rx.substring(4, 6)
        if (auto && fcTo.equals(u.tx, true)) rest.forEach { put(it) } else u.pending = rest
    }

    // ── TP 2.0
    private class Tp(val node: Int, val unit: Unit) { var rx = 0; var tx = 0; val buf = mutableListOf<Int>(); var queue = emptyList<List<Int>>(); var need = -1 }
    private var open: Tp? = null
    private fun tp20(to: String, f: List<Int>): List<Pair<String, List<Int>>> {
        if (to == "200") {
            val u = units.firstOrNull { it.tx == "200" + "%02X".format(f[0]) } ?: return emptyList()
            if (f.size != 7 || f.drop(1) != listOf(0xC0, 0x00, 0x10, 0x00, 0x03, 0x01)) return emptyList()
            open = Tp(f[0], u); return listOf("%03X".format(0x200 + f[0]) to listOf(0x00, 0xD0, 0x00, 0x03, 0x40, 0x07, 0x01))
        }
        val t = open ?: return emptyList(); if (to != "740") return emptyList()
        fun flush(): List<Pair<String, List<Int>>> {       // 15프레임마다 ACK 를 받아야 이어서 보내요
            val n = t.queue.take(15); t.queue = t.queue.drop(15)
            return n.mapIndexed { i, b -> val last = t.queue.isEmpty() && i == n.lastIndex; val wait = last || i == n.lastIndex
                val op = if (last) 1 else if (wait) 0 else 2; ("300" to (listOf((op shl 4) or t.tx) + b)).also { t.tx = (t.tx + 1) and 0x0F } }.also { if (it.isNotEmpty()) t.need = t.tx }
        }
        return when {
            f == listOf(0xA0, 0x0F, 0x8A, 0xFF, 0x4A, 0xFF) -> listOf("300" to listOf(0xA1, 0x0F, 0x8A, 0xFF, 0x4A, 0xFF))
            f == listOf(0xA3) -> listOf("300" to listOf(0xA1, 0x0F, 0x8A, 0xFF, 0x4A, 0xFF))
            f == listOf(0xA8) -> { open = null; listOf("300" to listOf(0xA8)) }
            f[0] shr 4 == 0x0B && f.size == 1 -> if (f[0] and 0x0F == t.need) { t.need = -1; flush() } else emptyList()
            f[0] shr 4 <= 3 -> {
                if (f[0] and 0x0F != t.rx) return emptyList()
                t.rx = (t.rx + 1) and 0x0F; t.buf += f.drop(1)
                val op = f[0] shr 4; val out = mutableListOf<Pair<String, List<Int>>>()
                if (op == 1 || op == 0) out += "300" to listOf(0xB0 or t.rx)
                if (op == 1 || op == 3) { val len = (t.buf[0] shl 8) or t.buf[1]; val req = t.buf.drop(2).take(len); t.buf.clear()
                    t.queue = t.unit.answer(req).flatMap { a -> (listOf(a.size shr 8, a.size and 0xFF) + a).chunked(7) }; out += flush() }
                out
            }
            else -> emptyList()
        }
    }

    /** K라인으로 표준 OBD 만 하는 차 */
    private fun kline(d: List<Int>): List<String>? {
        if (proto != home) return null
        // K라인은 고장코드 개수를 안 적고 세 개씩 채워 보내요
        val a = if (d[0] == 0x03) hx("4304200000000000".take(14)) else if (d[0] == 0x07) hx("47000000000000") else obd(d, vin) ?: return null
        return if (proto == '3') a.chunked(7).map { p -> val b = listOf(0x48, 0x6B, 0x10) + p; (b + (b.sum() and 0xFF)).joinToString("") { "%02X".format(it) } }
            else { val b = listOf(0x80 or a.size, 0xF1, 0x10) + a; listOf((b + (b.sum() and 0xFF)).joinToString("") { "%02X".format(it) }) }
    }

    private fun at(a: String): String {
        when {
            a == "Z" -> { echo = true; spaces = true; headers = false; caf = true; v1 = false; proto = '0'; sh = "7DF"; cp = "18"; cra = null; cf = null; cm = null; fcUser = false; st = 50; adaptive = true; found = false; return "ELM327 v1.5" }
            a == "I" -> return "ELM327 v1.5"
            a == "E0" -> echo = false; a == "S0" -> spaces = false; a == "H1" -> headers = true; a == "H0" -> headers = false
            a == "DPN" -> return if (found) "A$proto" else "$proto"
            a == "RV" -> return "12.6V"
            a.startsWith("SP") -> { val p = a.substring(2).trimStart('A').ifEmpty { "0" }[0]; proto = p; found = false; sh = if (p == '7' || p == '9') "DB33F1" else "7DF"; cp = "18" }
            a == "PC" -> {}
            a.startsWith("CP") -> cp = a.substring(2)
            a.startsWith("SH") -> { val h = a.substring(2); if (h.length == 8) return "?"; sh = h }       // v1.5 는 8자리를 못 받아요
            a == "CRA" -> { cra = null; cf = null; cm = null }; a == "AR" -> { cra = null; cf = null; cm = null }
            a.startsWith("CRA") -> { cra = a.substring(3); cf = null; cm = null }
            a.startsWith("CFC") -> {}
            a.startsWith("CF") -> { if (!adapter.mask) return "?"; cf = a.substring(2).toLongOrNull(16); cra = null }
            a.startsWith("CM") -> { if (!adapter.mask) return "?"; cm = a.substring(2).toLongOrNull(16); cra = null }
            a == "CAF0" -> caf = false; a == "CAF1" -> caf = true
            a == "V1" -> { if (!adapter.v1) return "?"; v1 = true }; a == "V0" -> v1 = false
            a.startsWith("ST") -> st = a.substring(2).toIntOrNull(16) ?: st
            a == "AT0" -> adaptive = false; a.startsWith("AT") -> adaptive = true
            a.startsWith("FC") -> { if (!adapter.fc) return "?"; if (a.startsWith("FCSH")) fcHeader = a.substring(4) else if (a.startsWith("FCSM")) fcUser = a.endsWith("1") }
        }
        return "OK"
    }

    companion object {
        fun txt(s: String) = s.map { it.code }
        private fun hx(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16) }

        /** 표준 OBD-II 를 하는 엔진 */
        fun obd(r: List<Int>, vin: String?): List<Int>? = when (r[0]) {
            0x01 -> if (r.size > 2) r.drop(1).mapNotNull { p -> obd(listOf(1, p), vin)?.drop(1) }.flatten().takeIf { it.isNotEmpty() }?.let { listOf(0x41) + it } else when (r.getOrNull(1)) { 0x00 -> hx("4100BE1FA813"); 0x01 -> hx("410100076500"); 0x05 -> hx("41057B"); 0x0C -> hx("410C0BB8"); 0x0D -> hx("410D00"); 0x20 -> hx("412000000000"); else -> null }
            0x03 -> hx("43010420"); 0x07 -> hx("4700"); 0x0A -> hx("4A00"); 0x09 -> if (r.getOrNull(1) == 0x02 && vin != null) hx("490201") + txt(vin) else null
            else -> null
        }

        /**
         * 제어기의 대답 만들기.
         * @param codes 19 02 에 줄 코드(3바이트+상태, 16진)   @param kwp 18 에 줄 코드(2바이트+상태)   @param kwp17 17 에 줄 코드   @param old 13 에 줄 코드(2바이트씩)
         * @param session 이 세션(10 xx)을 열기 전에는 읽기를 거절   @param sys F197 이름   @param part 1A 9B 부품 이름
         */
        fun ecu(codes: String? = null, kwp: String? = null, kwp17: String? = null, old: String? = null, gm: String? = null, session: Int? = null, sys: String? = null, part: String? = null,
                oneByte: Boolean = false, vin: String? = null, data: Map<String, String> = emptyMap(), first: ((List<Int>) -> List<List<Int>>?)? = null): (List<Int>) -> List<List<Int>> {
            var now = 0x01; var cleared = false
            fun no(s: Int, n: Int) = listOf(listOf(0x7F, s, n))
            return fn@{ r ->
                first?.invoke(r)?.let { return@fn it }
                val hex = r.joinToString("") { "%02X".format(it) }; val need = session != null && now != session
                when (r[0]) {
                    0x3E -> if (oneByte && r.size == 2) emptyList() else listOf(if (r.size == 2) listOf(0x7E, 0x00) else listOf(0x7E))
                    0x10 -> if (r[1] == 0x01 || r[1] == 0x03 || r[1] == session) { now = r[1]; listOf(listOf(0x50, r[1])) } else no(0x10, 0x12)
                    0x19 -> if (codes == null) no(0x19, 0x11) else if (need) no(0x19, 0x7F) else if (r.getOrNull(1) != 2) no(0x19, 0x12)
                        else listOf(hx("5902FF") + (if (cleared) emptyList() else hx(codes).chunked(4).filter { it[3] and r[2] != 0 }.flatten()))
                    0x18 -> if (kwp == null) no(0x18, 0x11) else if (need) no(0x18, 0x80) else listOf(listOf(0x58, if (cleared) 0 else hx(kwp).size / 3) + (if (cleared) emptyList() else hx(kwp)))
                    0x17 -> if (kwp17 == null) no(0x17, 0x11) else if (need) no(0x17, 0x80) else listOf(listOf(0x57, if (cleared) 0 else hx(kwp17).size / 3) + (if (cleared) emptyList() else hx(kwp17)))
                    0x13 -> if (old == null) no(0x13, 0x11) else listOf(listOf(0x53, if (cleared) 0 else hx(old).size / 2) + (if (cleared) emptyList() else hx(old)))
                    0x22 -> data[hex]?.let { listOf(hx("62" + hex.drop(2) + it)) } ?: if (hex == "22F197" && sys != null) listOf(hx("62F197") + txt(sys)) else if (hex == "22F190" && vin != null) listOf(hx("62F190") + txt(vin)) else if (need) no(0x22, 0x7F) else no(0x22, 0x31)
                    0x21 -> data[hex]?.takeIf { !need }?.let { listOf(hx("61" + hex.drop(2) + it)) } ?: no(0x21, if (need) 0x80 else 0x12)
                    0x1A -> if (hex == "1A9B" && part != null) listOf(hx("5A9B") + txt("1K0907379AJ ") + txt("0102") + hx("0000000F2B2B") + txt(part)) else no(0x1A, 0x12)
                    0x14 -> if (codes != null && r.size == 4 || (kwp != null || kwp17 != null) && r.size == 3) { cleared = true; listOf(listOf(0x54) + r.drop(1).take(if (r.size == 3) 2 else 0)) } else no(0x14, 0x13)
                    0x04 -> if (gm != null || old != null) { cleared = true; listOf(listOf(0x44)) } else no(0x04, 0x11)
                    else -> no(r[0], 0x11)
                }
            }
        }
    }
}
