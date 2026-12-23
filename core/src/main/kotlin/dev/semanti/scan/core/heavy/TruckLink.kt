package dev.semanti.scan.core.heavy

import dev.semanti.scan.core.elm.Dialect
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ObdProtocol
import dev.semanti.scan.core.elm.ResponseParser
import dev.semanti.scan.core.heavy.TruckLink.Companion.short
import dev.semanti.scan.core.j1939.J1939

/** 상용차와 말이 통한 방법. 차량 기록에 적어 두면 다음 연결은 바로 돼요 */
data class TruckLink(
    /** 묻고 답하는 통신 방식. 방송만 하는 차면 null */ val ask: ObdProtocol?,
    val dialect: Dialect,
    /** J1939 방송을 듣는 방식. 안 들리면 null */ val j1939: ObdProtocol? = null,
    /** 표준 진단에는 답이 없고 제어기마다 따로 물어야 하는 차 */ val unitsOnly: Boolean = false,
    /** 29비트 주소를 승용차식(엔진 10 · 변속기 18)으로 매긴 차. 아니면 J1939 식(엔진 00 · 변속기 03, 10 은 리타더) */ val iso: Boolean = false,
) {
    val kline get() = ask != null && !ask.isCan
    /** 승용차와 구별되지 않는 통신(11비트 CAN 표준 OBD). 12V 차에 꽂았는지는 이것만으로 알 수 없어요 */
    val likeCar get() = ask?.isCan == true && !ask.is29bit && dialect == Dialect.OBD && j1939 == null && !unitsOnly
    val label: String get() = listOfNotNull(
        ask?.let { "${it.short} · " + if (unitsOnly) "제어기별 진단" else dialect.label },
        j1939?.let { if (ask == null) "J1939 방송 ${it.speed}" else "J1939 방송" },
    ).joinToString(" + ")
    val code: String get() = listOf(ask?.code ?: '-', dialect.name, j1939?.code ?: '-', if (unitsOnly) 1 else 0, if (iso) 1 else 0).joinToString("/")

    companion object {
        fun parse(code: String): TruckLink? = runCatching {
            val p = code.split('/'); fun proto(c: String) = if (c == "-") null else ObdProtocol.entries.first { it.code == c[0] }
            TruckLink(proto(p[0]), Dialect.valueOf(p[1]), proto(p[2]), p[3] == "1", p.getOrNull(4) == "1").takeIf { it.ask != null || it.j1939 != null }
        }.getOrNull()
        internal val ObdProtocol.short get() = when (this) {
            ObdProtocol.CAN_11_500 -> "CAN 11비트 500k"; ObdProtocol.CAN_29_500 -> "CAN 29비트 500k"; ObdProtocol.CAN_11_250 -> "CAN 11비트 250k"; ObdProtocol.CAN_29_250 -> "CAN 29비트 250k"
            ObdProtocol.KWP_FAST -> "K라인 KWP2000"; ObdProtocol.KWP_5BAUD -> "K라인 KWP2000 (5보)"; ObdProtocol.ISO9141 -> "K라인 ISO 9141"
            ObdProtocol.J1939 -> "J1939 250k"; ObdProtocol.USER_B -> "J1939 500k"; else -> label
        }
        private val ObdProtocol.speed get() = if (this == ObdProtocol.CAN_29_500 || this == ObdProtocol.USER_B) "500k" else "250k"
    }
}

/**
 * 24V 상용차의 통신 방식 찾기. 승용차처럼 "0100 을 던져 보고 답하는 것"만으로는 못 찾는 차가 많아서 차례로 확인해요.
 *  1) 듣기만: 29비트 CAN 250k·500k 에 J1939 방송이 도는지. 아무것도 보내지 않으니 속도가 틀려도 차에 영향이 없어요
 *  2) 묻기: 들린 속도부터(안 들리면 500k 부터) 표준 OBD → WWH-OBD(유로6) → 제어기별 진단
 *  3) 방송만 되는 차는 J1939 로
 *  4) K라인(유로3~5 중형 트럭·버스)
 * 전부 읽기 요청이에요.
 */
class HeavySearch(private val elm: ElmConnection, private val stop: () -> Boolean = { false }, private val onStep: (Int, Int, String) -> Unit = { _, _, _ -> }) {
    /** 무엇을 해 봤고 어땠는지(못 찾았을 때 보여 주고 현장 기록에 남겨요) */
    val tried = mutableListOf<Pair<String, String>>()
    private val steps = 10
    private fun step(n: Int, what: String) { if (stop()) throw Stopped(); onStep(n, steps, what) }
    private class Stopped : RuntimeException()

    /** 찾는 동안에는 다른 화면이 진단기를 쓰지 못하게 잡고 있어요(중간에 통신 방식이 바뀌면 엉뚱하게 판단해요) */
    fun run(hint: TruckLink? = null): TruckLink? = elm.exclusive { elm.listening = null; elm.truck = null; (try { find(hint) } catch (_: Stopped) { null }).also { apply(it) } }

    private fun apply(l: TruckLink?) {
        elm.truck = l; elm.dialect = l?.dialect ?: Dialect.OBD
        if (l?.ask != null && elm.protocol != l.ask) elm.select(l.ask)
        if (l?.kline == true) runCatching { elm.command("ATAL") }
    }

    private fun find(hint: TruckLink?): TruckLink? {
        if (hint != null) {
            step(1, "지난번 방식 확인")
            val again = when { hint.kline -> kline(hint.ask!!)?.let { joined(if (hint.j1939 != null) it.copy(unitsOnly = true) else it, hint.j1939) }; hint.ask != null -> ask(hint.ask)?.let { joined(it, hint.j1939) }; else -> if (hears(hint.j1939!!)) hint else null }
            if (again != null) return again
        }
        step(2, "듣는 중 · 250k"); val at250 = hears(ObdProtocol.CAN_29_250)
        val heard = if (at250) ObdProtocol.CAN_29_250 else { step(3, "듣는 중 · 500k"); if (hears(ObdProtocol.CAN_29_500)) ObdProtocol.CAN_29_500 else null }
        val order = when (heard) {
            ObdProtocol.CAN_29_250 -> listOf(ObdProtocol.CAN_29_250, ObdProtocol.CAN_11_250)
            ObdProtocol.CAN_29_500 -> listOf(ObdProtocol.CAN_29_500, ObdProtocol.CAN_11_500)
            else -> listOf(ObdProtocol.CAN_29_500, ObdProtocol.CAN_11_500, ObdProtocol.CAN_29_250, ObdProtocol.CAN_11_250)
        }
        order.forEachIndexed { i, p -> step(4 + i, "묻는 중 · ${if (p.is29bit) "29" else "11"}비트 ${if (p == ObdProtocol.CAN_29_250 || p == ObdProtocol.CAN_11_250) "250k" else "500k"}"); ask(p)?.let { return joined(it, heard) } }
        if (heard != null) {
            // 방송은 도는데 CAN 으로는 아무도 답하지 않는 차: 제어기 진단만 K라인에 따로 있기도 해요
            step(9, "묻는 중 · K라인"); kline(ObdProtocol.KWP_FAST)?.let { return joined(it.copy(unitsOnly = true), heard) }
            return TruckLink(null, Dialect.J1939, heard)
        }
        // 프레임을 그대로 못 받는 어댑터는 어댑터의 J1939 기능으로
        step(8, "듣는 중 · J1939")
        for (p in listOf(ObdProtocol.J1939, ObdProtocol.USER_B)) if (hearsNative(p)) return TruckLink(null, Dialect.J1939, p)
        for ((i, p) in listOf(ObdProtocol.KWP_FAST, ObdProtocol.KWP_5BAUD, ObdProtocol.ISO9141).withIndex()) { step(9 + minOf(i, 1), "묻는 중 · K라인"); kline(p)?.let { return it } }
        return null
    }

    /** 방송이 같이 도는 차. 표준 진단에 답이 없으면 센서값·고장코드는 방송(J1939)에서 가져와요 */
    private fun joined(l: TruckLink, heard: ObdProtocol?) = if (heard == null) l else l.copy(j1939 = heard, dialect = if (l.unitsOnly) Dialect.J1939 else l.dialect)

    private fun note(what: String, how: String) { tried += what to how; elm.log.add("== [상용차 통신] $what: $how") }

    /** 이 속도에서 방송이 도는지(보내지 않고 듣기만) */
    private fun hears(p: ObdProtocol): Boolean {
        val ok = runCatching {
            if (!elm.enterRaw(p)) { note("${p.short} 듣기", "어댑터가 지원하지 않음"); return false }
            if (elm.profile.supportsMask) elm.rawFilter("00000000", "00000000")
            val fs = elm.listenRaw("ATMA", 0.8) { t -> t.count { it == '\r' } > 24 }.first.mapNotNull { J1939.parse(it) }.filter { it.pgn >= 0xF000 && it.data.size == 8 }
            note("${p.short} 듣기", if (fs.isEmpty()) "조용함" else "프레임 ${fs.size}개 · 장치 " + fs.map { it.sa }.distinct().sorted().joinToString(" ") { "%02X".format(it) })
            fs.size >= 3
        }.getOrElse { note("${p.short} 듣기", it.message ?: "오류"); false }
        runCatching { elm.leaveRaw() }
        return ok
    }

    private fun hearsNative(p: ObdProtocol): Boolean = runCatching {
        J1939.enter(elm, p)
        val n = J1939.listen(elm, 1.2).count { it.pgn >= 0xF000 }
        note("${p.short} 어댑터 기능", if (n == 0) "조용함" else "프레임 ${n}개"); n >= 3
    }.getOrElse { note("${p.short} 어댑터 기능", it.message ?: "오류"); false }

    /** 이 방식으로 물어서 누가 답하는지 */
    private fun ask(p: ObdProtocol): TruckLink? = runCatching {
        if (!elm.select(p)) { note(p.short, "어댑터가 지원하지 않음"); return null }
        elm.useFunctionalAddressing(); elm.setTimeout(260)
        var iso = false
        fun first(hex: String, vararg head: Int) = elm.request(hex, 3000).second.filter { m -> head.indices.all { i -> m.data.getOrNull(i)?.toInt()?.and(0xFF) == head[i] } }.let { r ->
            iso = p.is29bit && r.any { it.source.endsWith("10") } && r.none { it.source.endsWith("00") }; r.isNotEmpty() }
        when {
            first("0100", 0x41, 0x00) -> { note(p.short, "표준 OBD 로 답함"); TruckLink(p, Dialect.OBD, iso = iso) }
            first("22F400", 0x62, 0xF4) -> { note(p.short, "WWH-OBD 로 답함"); TruckLink(p, Dialect.WWH, iso = iso) }
            units(p) { iso = it } -> { note(p.short, "제어기별 진단으로 답함"); TruckLink(p, if (p.is29bit && first("194233081E", 0x59, 0x42)) Dialect.WWH else Dialect.OBD, unitsOnly = true, iso = iso) }
            else -> { note(p.short, "답 없음"); null }
        }
    }.getOrElse { note(p.short, it.message ?: "오류"); null }

    /** 표준 진단에는 답이 없어도 제어기 하나하나는 답하는지(연결 유지 3E 00) */
    private fun units(p: ObdProtocol, iso: (Boolean) -> Unit): Boolean {
        fun alive() = elm.request("3E00", 2000).second.any { m -> m.data.firstOrNull()?.toInt()?.and(0xFF).let { it == 0x7E || it == 0x7F && m.data.getOrNull(1)?.toInt() == 0x3E } }
        val any = alive(); if (any && !p.is29bit) return true
        // 29비트는 엔진이 00 번인지 10 번인지까지 봐 둬요(주소 이름이 달라져요)
        val physical = if (p.is29bit) listOf("18DA00F1" to "18DAF100", "18DA10F1" to "18DAF110") else listOf("7E0" to "7E8")
        val hit = physical.firstOrNull { (tx, rx) -> runCatching { elm.setHeader(tx); elm.setRxFilter(rx); alive() }.getOrDefault(false) }
        iso(hit?.first == "18DA10F1"); runCatching { elm.useFunctionalAddressing() }
        return any || hit != null
    }

    private fun kline(p: ObdProtocol): TruckLink? = runCatching {
        if (!elm.select(p)) { note(p.short, "어댑터가 지원하지 않음"); return null }
        elm.command("ATAL")
        val r = elm.command("0100", 9_000)
        if (ResponseParser.parse(r.lines, p).any { it.data.size > 2 && it.data[0].toInt() == 0x41 }) { note(p.short, "표준 OBD 로 답함"); return TruckLink(p, Dialect.OBD) }
        if (p == ObdProtocol.KWP_FAST && KLine(elm).find(listOf(0x10, 0x11)).isNotEmpty()) { note(p.short, "제어기별 진단으로 답함"); return TruckLink(p, Dialect.OBD, unitsOnly = true) }
        note(p.short, r.error ?: "답 없음"); null
    }.getOrElse { note(p.short, it.message ?: "오류"); null }

    companion object {
        const val FAILED = "진단기는 연결됐는데 차가 답하지 않아요. 키 ON 인지 확인하고 통신을 다시 찾아 주세요"
        /** 못 찾았을 때 무엇을 볼지. 흔한 까닭부터 */
        const val HELP = "차가 답하지 않아요.\n· 키 ON(시동)인지, 배터리 차단 스위치가 켜져 있는지\n· 진단기가 단자에 끝까지 꽂혔는지, 변환 젠더에 불이 들어오는지\n· 2004~2007년 마이티·카운티(D4DD 엔진)는 단자 배선이 달라서 전용 젠더가 있어야 해요"
    }
}
