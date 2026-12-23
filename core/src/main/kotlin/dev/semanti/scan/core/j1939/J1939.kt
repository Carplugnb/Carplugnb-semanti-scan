package dev.semanti.scan.core.j1939

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmException
import dev.semanti.scan.core.elm.ObdProtocol
import dev.semanti.scan.core.obd.Dtc as ObdDtc
import dev.semanti.scan.core.obd.PidDef
import dev.semanti.scan.core.obd.Pids

/**
 * 대형 상용차(트럭·버스·건설기계)의 SAE J1939 진단.
 * 승용차 OBD 와 달리 ECU가 값을 계속 방송(broadcast)하고, 고장코드는 SPN(무엇)+FMI(어떻게)로 나와요.
 *
 * 듣는 방법은 두 가지예요.
 *  1) 그대로 듣기: 29비트 CAN(250k 는 ATSP9, 500k 는 ATSP7)에서 ATCAF0 으로 프레임을 통째로 받아요. 클론도 대개 돼요.
 *  2) 어댑터의 J1939 기능: ATSP A(250k), ATPB 42 01 + ATSP B(500k). 1)이 안 되는 어댑터에만 써요.
 * 읽기만 해요. 고장코드 지우기(DM11)만 따로 사람 승인을 거쳐요.
 */
object J1939 {
    data class Frame(val priority: Int, val pgn: Int, val sa: Int, val da: Int?, val data: List<Int>)

    data class Dtc(val spn: Int, val fmi: Int, val oc: Int, val sa: Int) {
        val spnName get() = SpnText.name(spn)
        val fmiText get() = SpnText.fmi(fmi)
        val code get() = SpnText.code(spn, fmi)
        fun toMap() = mapOf("spn" to spn, "fmi" to fmi, "name" to spnName, "failure" to fmiText, "count" to oc,
            "source" to "%02X".format(sa), "sourceName" to SpnText.source(sa))
    }

    data class Lamps(val mil: Boolean, val red: Boolean, val amber: Boolean, val protect: Boolean) {
        val any get() = mil || red || amber || protect
        fun toMap() = mapOf("mil" to mil, "redStop" to red, "amberWarning" to amber, "protect" to protect)
        val text get() = listOfNotNull("배출 경고등".takeIf { mil }, "빨간 정지등".takeIf { red }, "노란 경고등".takeIf { amber }, "보호등".takeIf { protect }).joinToString(" · ")
    }

    // ── 프레임 풀이 ───────────────────────────────────────────────
    /**
     * 한 줄 → 프레임. 머리글 모양이 두 가지예요: ID 그대로 "18FECA00…"(ATJHF0·그대로 듣기)와
     * 어댑터가 꾸민 "6 0FECA 00…"(ATJHF1: 우선순위 1자리 + PGN 5자리 + 보낸 곳 2자리). 둘 다 8자리라 첫 자리로 갈라요 — ID 는 0 아니면 1로 시작해요.
     */
    fun parse(line: String): Frame? {
        val l = line.trim().replace(" ", "").substringBefore('<')
        if (l.length < 10 || l.length % 2 != 0) return null
        val id = l.substring(0, 8).toLongOrNull(16) ?: return null
        val data = l.substring(8).chunked(2).map { it.toIntOrNull(16) ?: return null }
        if (data.size > 8) return null
        val pri: Int; val dp: Int; val pf: Int; val ps: Int
        if (l[0] in '2'..'7') { pri = l[0] - '0'; dp = (id shr 24).toInt() and 3; pf = (id shr 16).toInt() and 0xFF; ps = (id shr 8).toInt() and 0xFF }
        else { pri = ((id shr 26) and 7).toInt(); dp = ((id shr 24) and 3).toInt(); pf = ((id shr 16) and 0xFF).toInt(); ps = ((id shr 8) and 0xFF).toInt() }
        val sa = (id and 0xFF).toInt()
        return Frame(pri, if (pf < 240) (dp shl 16) or (pf shl 8) else (dp shl 16) or (pf shl 8) or ps, sa, if (pf < 240) ps else null, data)
    }

    /**
     * 여러 패킷(TP: EC00 알림 + EB00 데이터)을 하나로 모아요. 한 패킷짜리는 그대로.
     * 어댑터의 J1939 기능은 EC00 을 보여 주지 않고 전체 길이만 "012" 처럼 한 줄 찍어요 — 그때는 물어본 PGN(expect)으로 봐요.
     */
    fun read(lines: List<String>, expect: Int = 0xFECA): List<Frame> {
        val out = mutableListOf<Frame>()
        class Pending(val pgn: Int, val size: Int, val pri: Int) { val parts = sortedMapOf<Int, List<Int>>() }
        val pending = HashMap<Int, Pending>(); var announced = 0
        for (line in lines) {
            if (line.length == 3) { announced = line.toIntOrNull(16) ?: 0; continue }
            val f = parse(line) ?: continue
            when (f.pgn) {
                0xEC00 -> if (f.data.size >= 8 && (f.data[0] == 0x20 || f.data[0] == 0x10))
                    pending[f.sa] = Pending(f.data[5] or (f.data[6] shl 8) or (f.data[7] shl 16), f.data[1] or (f.data[2] shl 8), f.priority)
                0xEB00 -> {
                    val p = pending[f.sa] ?: if (announced > 0) Pending(expect, announced, f.priority).also { pending[f.sa] = it } else continue
                    if (f.data.isNotEmpty()) p.parts[f.data[0]] = f.data.drop(1)
                    if (p.parts.values.sumOf { it.size } >= p.size && p.parts.keys.last() == p.parts.size) { out += Frame(p.pri, p.pgn, f.sa, null, p.parts.values.flatten().take(p.size)); pending.remove(f.sa) }
                }
                else -> out += f
            }
        }
        return out
    }

    // ── 값 풀이 ───────────────────────────────────────────────
    /** 방송되는 값 하나. key 가 표준 PID 와 같으면 같은 항목으로 보여 줘요(rpm, coolant …) */
    data class Param(val key: String, val name: String, val unit: String, val pgn: Int, val spn: Int, val labels: Map<Int, String> = emptyMap(), val decode: (List<Int>) -> Double?)

    // 표준 자리값: 0xFB 이상은 '없음·고장'이라 값으로 보지 않아요
    private fun u8(d: List<Int>, i: Int) = d.getOrNull(i)?.takeIf { it < 0xFB }?.toDouble()
    private fun u16(d: List<Int>, i: Int): Double? { val lo = d.getOrNull(i) ?: return null; val hi = d.getOrNull(i + 1) ?: return null; val v = lo or (hi shl 8); return if (v >= 0xFB00) null else v.toDouble() }
    private fun u32(d: List<Int>, i: Int): Double? { if (d.size < i + 4) return null; val v = d[i].toLong() or (d[i + 1].toLong() shl 8) or (d[i + 2].toLong() shl 16) or (d[i + 3].toLong() shl 24); return if (v >= 0xFB000000L) null else v.toDouble() }
    /** 두 비트짜리 상태: 3 은 '모름' */
    private fun b2(d: List<Int>, i: Int, shift: Int): Double? = d.getOrNull(i)?.let { (it shr shift) and 3 }?.takeIf { it != 3 }?.toDouble()
    private fun temp(v: Double?) = v?.times(0.03125)?.minus(273)
    private val ON = mapOf(0 to "꺼짐", 1 to "켜짐", 2 to "고장")

    val PARAMS: List<Param> = listOf(
        // 엔진
        Param("rpm", "엔진 회전수", "rpm", 0xF004, 190) { d -> u16(d, 3)?.times(0.125) },
        Param("torque_actual", "실제 토크", "%", 0xF004, 513) { d -> u8(d, 2)?.minus(125) },
        Param("torque_demand", "요구 토크", "%", 0xF004, 512) { d -> u8(d, 1)?.minus(125) },
        Param("pedal_d", "가속 페달", "%", 0xF003, 91) { d -> u8(d, 1)?.times(0.4) },
        Param("load", "엔진 부하", "%", 0xF003, 92) { d -> u8(d, 2) },
        Param("speed", "차속", "km/h", 0xFEF1, 84) { d -> u16(d, 1)?.div(256.0) },
        Param("coolant", "냉각수 온도", "°C", 0xFEEE, 110) { d -> u8(d, 0)?.minus(40) },
        Param("fuel_temp", "연료 온도", "°C", 0xFEEE, 174) { d -> u8(d, 1)?.minus(40) },
        Param("oil_temp", "엔진 오일 온도", "°C", 0xFEEE, 175) { d -> temp(u16(d, 2)) },
        Param("oil_press", "엔진 오일 압력", "kPa", 0xFEEF, 100) { d -> u8(d, 3)?.times(4) },
        Param("oil_level", "엔진 오일 양", "%", 0xFEEF, 98) { d -> u8(d, 2)?.times(0.4) },
        Param("coolant_level", "냉각수 양", "%", 0xFEEF, 111) { d -> u8(d, 7)?.times(0.4) },
        Param("fuel_supply", "연료 공급 압력", "kPa", 0xFEEF, 94) { d -> u8(d, 0)?.times(4) },
        Param("frp", "연료 레일 압력", "kPa", 0xFEDB, 157) { d -> u16(d, 2)?.times(1000 / 256.0) },
        Param("boost_gauge", "부스트 압력(대기압 위)", "kPa", 0xFEF6, 102) { d -> u8(d, 1)?.times(2) },
        Param("iat", "흡기 온도", "°C", 0xFEF6, 105) { d -> u8(d, 2)?.minus(40) },
        Param("airfilter_dp", "에어클리너 막힘(차압)", "kPa", 0xFEF6, 107) { d -> u8(d, 4)?.times(0.05) },
        Param("egt_1", "배기 온도 1", "°C", 0xFEF6, 173) { d -> temp(u16(d, 5)) },
        Param("maf", "공기 유량", "g/s", 0xF00A, 132) { d -> u16(d, 2)?.times(0.05)?.div(3.6) },
        Param("egr_flow", "EGR 유량", "kg/h", 0xF00A, 2659) { d -> u16(d, 0)?.times(0.05) },
        Param("baro", "대기압", "kPa", 0xFEF5, 108) { d -> u8(d, 0)?.times(0.5) },
        Param("ambient", "외기 온도", "°C", 0xFEF5, 171) { d -> temp(u16(d, 3)) },
        Param("ecu_voltage", "제어 모듈 전압", "V", 0xFEF7, 168) { d -> u16(d, 4)?.times(0.05) },
        Param("charge_v", "발전기 전압", "V", 0xFEF7, 167) { d -> u16(d, 2)?.times(0.05) },
        Param("fuel_rate", "연료 소비율", "L/h", 0xFEF2, 183) { d -> u16(d, 0)?.times(0.05) },
        Param("fuel_eco", "순간 연비", "km/L", 0xFEF2, 184) { d -> u16(d, 2)?.div(512.0) },
        Param("fuel_level", "연료량", "%", 0xFEFC, 96) { d -> u8(d, 1)?.times(0.4) },
        Param("fan_pct", "냉각팬 속도", "%", 0xFEBD, 975) { d -> u8(d, 0)?.times(0.4) },
        // 배기 후처리
        Param("def_level", "요소수 잔량", "%", 0xFE56, 1761) { d -> u8(d, 0)?.times(0.4) },
        Param("def_temp", "요소수 온도", "°C", 0xFE56, 3031) { d -> u8(d, 1)?.minus(40) },
        Param("nox_1", "NOx 1", "ppm", 0xF00E, 3216) { d -> u16(d, 0)?.times(0.05)?.minus(200) },
        Param("nox_2", "NOx 2", "ppm", 0xF00F, 3226) { d -> u16(d, 0)?.times(0.05)?.minus(200) },
        Param("dpf_dp", "DPF 차압", "kPa", 0xFDB2, 3251) { d -> u16(d, 4)?.times(0.1) },
        Param("dpf_in_t", "DPF 앞 온도", "°C", 0xFDB4, 3242) { d -> temp(u16(d, 2)) },
        Param("dpf_out_t", "DPF 뒤 온도", "°C", 0xFDB3, 3246) { d -> temp(u16(d, 2)) },
        Param("dpf_soot", "DPF 매연 쌓임", "%", 0xFD7B, 3719) { d -> u8(d, 0) },
        Param("dpf_ash", "DPF 재 쌓임", "%", 0xFD7B, 3720) { d -> u8(d, 1) },
        Param("dpf_since", "마지막 재생 뒤 시간", "h", 0xFD7B, 3721) { d -> u32(d, 2)?.div(3600) },
        Param("dpf_active", "DPF 강제 재생", "", 0xFD7C, 3700, mapOf(0 to "안 함", 1 to "재생 중", 2 to "재생 필요")) { d -> b2(d, 1, 2) },
        // 공기 브레이크 · 차체
        Param("air_supply", "공기 압력(공급)", "kPa", 0xFEAE, 46) { d -> u8(d, 0)?.times(8) },
        Param("air_brake1", "브레이크 공기압 1회로", "kPa", 0xFEAE, 1087) { d -> u8(d, 2)?.times(8) },
        Param("air_brake2", "브레이크 공기압 2회로", "kPa", 0xFEAE, 1088) { d -> u8(d, 3)?.times(8) },
        Param("air_park", "주차·트레일러 공기압", "kPa", 0xFEAE, 1086) { d -> u8(d, 1)?.times(8) },
        Param("brake_pedal", "브레이크 페달", "%", 0xF001, 521) { d -> u8(d, 1)?.times(0.4) },
        Param("brake_sw", "브레이크 스위치", "", 0xFEF1, 597, ON) { d -> b2(d, 3, 4) },
        Param("park_brake", "주차 브레이크", "", 0xFEF1, 70, mapOf(0 to "풀림", 1 to "채움", 2 to "고장")) { d -> b2(d, 0, 2) },
        Param("clutch_sw", "클러치 스위치", "", 0xFEF1, 598, ON) { d -> b2(d, 3, 6) },
        // 변속기 · 리타더
        Param("gear", "변속기 실제 기어", "단", 0xF005, 523) { d -> u8(d, 3)?.minus(125) },
        Param("gear_sel", "선택 기어", "단", 0xF005, 524) { d -> u8(d, 0)?.minus(125) },
        Param("tm_in_rpm", "변속기 입력축", "rpm", 0xF002, 161) { d -> u16(d, 5)?.times(0.125) },
        Param("tm_out_rpm", "변속기 출력축", "rpm", 0xF002, 191) { d -> u16(d, 1)?.times(0.125) },
        Param("clutch_slip", "클러치 미끄럼", "%", 0xF002, 522) { d -> u8(d, 3)?.times(0.4) },
        Param("tm_oil_temp", "변속기 오일 온도", "°C", 0xFEF8, 177) { d -> temp(u16(d, 4)) },
        Param("tm_oil_press", "변속기 오일 압력", "kPa", 0xFEF8, 127) { d -> u8(d, 3)?.times(16) },
        Param("retarder", "리타더 토크", "%", 0xF000, 520) { d -> u8(d, 1)?.minus(125) },
        // 누적값(물어봐야 주는 차가 많아요)
        Param("engine_hours", "엔진 가동 시간(누적)", "h", 0xFEE5, 247) { d -> u32(d, 0)?.times(0.05) },
        Param("odometer", "누적 주행거리", "km", 0xFEC1, 917) { d -> u32(d, 0)?.times(0.005) },
        Param("odometer", "누적 주행거리", "km", 0xFEE0, 245) { d -> u32(d, 4)?.times(0.125) },
    )
    /** 방송하지 않고 물어야 주는 묶음 */
    val ON_REQUEST = listOf(0xFEE5, 0xFEC1, 0xFEE0)

    /** 앱의 센서 목록에 끼워 넣을 항목: 표준 PID 에 같은 이름이 있으면 그걸, 없으면 상용차 전용 항목을 새로 만들어요 */
    const val PID_BASE = 0x10000
    val EXTRA: Map<String, PidDef> by lazy {
        PARAMS.distinctBy { it.key }.filter { !Pids.isStandard(it.key) }.mapIndexed { i, p -> PidDef(PID_BASE + i, p.key, p.name, p.unit, 8, p.labels) { Double.NaN } }.associateBy { it.key }
    }
    fun defOf(key: String): PidDef? = Pids.find(key)

    fun decodeParams(frames: List<Frame>): List<Map<String, Any?>> = values(frames).map { (p, v, sa) ->
        mapOf("key" to p.key, "name" to p.name, "value" to Math.round(v * 100) / 100.0, "unit" to p.unit, "source" to SpnText.source(sa)) + (p.labels[v.toInt()]?.let { mapOf("text" to it) } ?: emptyMap())
    }

    /** 받은 프레임에서 값 뽑기(항목마다 마지막 값). 같은 항목을 여러 장치가 보내면 엔진(00) 것을 먼저 봐요 */
    fun values(frames: List<Frame>): List<Triple<Param, Double, Int>> {
        val byPgn = frames.groupBy { it.pgn }
        return PARAMS.mapNotNull { p ->
            byPgn[p.pgn].orEmpty().asReversed().sortedBy { it.sa != 0 }.firstNotNullOfOrNull { f -> p.decode(f.data)?.let { Triple(p, it, f.sa) } }
        }.distinctBy { it.first.key }
    }

    /** DM1(현재)·DM2(과거) 고장코드 풀이 — SPN 은 요즘 차 표준(변환 방식 4) 순서예요 */
    fun decodeDm(f: Frame): Pair<Lamps, List<Dtc>> {
        val d = f.data
        val l0 = d.getOrElse(0) { 0 }
        fun on(shift: Int) = (l0 shr shift) and 3 == 1
        val lamps = Lamps(on(6), on(4), on(2), on(0))
        val dtcs = d.drop(2).chunked(4).filter { it.size == 4 }.mapNotNull { c ->
            var spn = c[0] or (c[1] shl 8) or ((c[2] and 0xE0) shl 11)
            if (spn == 0 && c[2] and 0x1F == 0 || c.take(3) == listOf(0xFF, 0xFF, 0xFF)) return@mapNotNull null
            // 맨 위 비트가 켜져 있으면 옛 방식(큰 자리부터)일 수 있어요. 새 방식으로 모르는 번호인데 옛 방식으로 아는 번호면 그쪽으로 봐요
            if (c[3] and 0x80 != 0 && !SpnText.known(spn)) ((c[0] shl 11) or (c[1] shl 3) or (c[2] shr 5)).let { old -> if (SpnText.known(old)) spn = old }
            Dtc(spn, c[2] and 0x1F, c[3] and 0x7F, f.sa)
        }
        return lamps to dtcs
    }

    fun ascii(d: List<Int>) = d.filter { it in 0x20..0x7E }.map { it.toChar() }.joinToString("")

    // ── 어댑터 조작 ───────────────────────────────────────────────
    private const val TP_FILTER = "00E80000"; private const val TP_MASK = "00F80000"      // E8~EF: 여러 패킷·확인 응답
    private fun open(p: ObdProtocol) = p == ObdProtocol.CAN_29_250 || p == ObdProtocol.CAN_29_500
    private fun native(p: ObdProtocol) = p == ObdProtocol.J1939 || p == ObdProtocol.USER_B

    /** 어떤 방식으로 들을지: 찾아 둔 통신 방법이 있으면 그대로, 지금 29비트 CAN 이면 그 속도로, 아니면 250k */
    private fun busOf(elm: ElmConnection): ObdProtocol = elm.truck?.j1939 ?: elm.protocol.takeIf { open(it) || native(it) } ?: ObdProtocol.CAN_29_250

    /** J1939 를 듣는 상태로. 전에 쓰던 통신 방식을 돌려줘요(leave 에 넘겨 되돌아가요) */
    fun enter(elm: ElmConnection, bus: ObdProtocol = busOf(elm)): ObdProtocol = elm.exclusive {
        val before = protocol
        if (native(bus)) {
            if (protocol != bus) {
                leaveRaw()
                if (bus == ObdProtocol.USER_B) command("ATPB 42 01")
                if (command("ATSP ${bus.code}").lines.none { it.uppercase() == "OK" }) throw ElmException("이 어댑터는 J1939(ATSP ${bus.code})를 지원하지 않아요")
                forgetState(); refreshProtocol()
                runCatching { command("ATJHF0") }   // 헤더를 29비트 ID 그대로. 못 하는 어댑터의 모양도 parse 가 알아봐요
            }
        } else if (!enterRaw(bus)) throw ElmException("이 어댑터는 CAN 프레임 그대로 받기(ATCAF0)를 지원하지 않아요")
        listening = bus; before
    }
    /** 듣기 직전마다: 그 사이 다른 화면(센서데이터 등)이 진단 모드로 바꿔 놨으면 다시 듣는 상태로 */
    private fun ready(elm: ElmConnection) { enter(elm, elm.listening ?: busOf(elm)) }

    /** 듣기를 끝내고 진단 모드로. 방송만 하는 차(J1939 뿐인 차)에서는 다음에도 바로 듣게 그대로 둬요 */
    fun leave(elm: ElmConnection, before: ObdProtocol) = elm.exclusive {
        listening = null
        if (dialect == dev.semanti.scan.core.elm.Dialect.J1939) return@exclusive
        runCatching {
            leaveRaw()
            if (protocol != before) { if (before == ObdProtocol.UNKNOWN || before == ObdProtocol.AUTO) { command("ATSP0"); forgetState(); refreshProtocol() } else select(before) }
        }
    }
    private inline fun <T> on(elm: ElmConnection, block: () -> T): T { val b = enter(elm); try { return block() } finally { leave(elm, b) } }

    /** 방송 듣기. pgn 을 주면 그것만, 없으면 전부. enter 안에서 불러요 */
    fun listen(elm: ElmConnection, seconds: Double, pgn: Int? = null): List<Frame> = elm.exclusive {
        ready(this)
        if (native(protocol)) return@exclusive read(listenRaw(if (pgn != null) "ATMP %04X".format(pgn and 0xFFFF) else "ATMA", seconds).first, pgn ?: 0xFECA)
        if (profile.supportsMask) { if (pgn == null) rawFilter("00000000", "00000000") else rawFilter("18%04X00".format(pgn and 0xFFFF), "00FFFF00") }
        read(listenRaw("ATMA", seconds).first, pgn ?: 0xFECA).filter { pgn == null || it.pgn == pgn }
    }

    /** 여러 패킷으로 나뉜 메시지만 듣기(바쁜 버스에서 조각을 놓치지 않게) */
    private fun listenLong(elm: ElmConnection, seconds: Double, pgn: Int): List<Frame> = elm.exclusive {
        ready(this)
        if (native(protocol)) return@exclusive read(listenRaw(if (pgn == 0xFECA) "ATDM1" else "ATMP %04X".format(pgn), seconds).first, pgn).filter { it.pgn == pgn }
        if (profile.supportsMask) rawFilter(TP_FILTER, TP_MASK)
        read(listenRaw("ATMA", seconds).first, pgn).filter { it.pgn == pgn }
    }

    /** PGN 요청. 한 패킷짜리 답과 여러 패킷짜리 답을 따로 받아 합쳐요. to 는 받을 장치(FF 면 모두) */
    fun request(elm: ElmConnection, pgn: Int, long: Boolean = true, short: Boolean = true, to: Int = 0xFF): List<Frame> = elm.exclusive {
        ready(this)
        if (native(protocol)) {
            setHeader("EA%02XF9".format(to))
            return@exclusive read(ask("%06X".format(pgn), 2.6), pgn).filter { it.pgn == pgn }
        }
        val body = "%02X%02X%02X".format(pgn and 0xFF, (pgn shr 8) and 0xFF, pgn shr 16)
        runCatching { command("ATV1") }                 // 요청은 3바이트예요(못 하는 어댑터는 8바이트로 채워 보내요)
        setHeader("18EA%02XF9".format(to)); setAdaptiveTiming(false)
        val out = mutableListOf<Frame>()
        if (!profile.supportsMask) { setTimeout(1020); out += read(ask(body, 2.4), pgn) }
        else {
            if (short) { rawFilter("18%04X00".format(pgn and 0xFFFF), "00FFFF00"); setTimeout(300); out += read(ask(body, 1.2), pgn) }
            if (long) { rawFilter(TP_FILTER, TP_MASK); setTimeout(1020); out += read(ask(body, 2.6), pgn) }
        }
        runCatching { command("ATV0") }
        out.filter { it.pgn == pgn }.distinctBy { it.sa to it.data }
    }

    /** 16V 넘으면 24V 차로 봐요 */
    fun voltageWarning(v: Double?): String? = if (v != null && v > 16.0) "24V 계통(%.1fV)이에요. 12V 전용 어댑터는 고장 날 수 있으니 24V 지원 어댑터나 24V→12V OBD 변환 어댑터를 쓰세요.".format(v) else null

    /** 장치(보낸 곳) 하나의 고장코드 */
    data class Node(val sa: Int, val lamps: Lamps?, val active: List<Dtc>, val previous: List<Dtc>, val info: List<String>) {
        val name get() = SpnText.source(sa)
        /** 앱의 고장코드 모양으로. 현재(DM1)는 지금 실패+확정, 과거(DM2)는 확정만 */
        fun codes(): List<ObdDtc> = (active.map { it to (0x09 or if (lamps?.mil == true) 0x80 else 0) } + previous.filter { p -> active.none { it.spn == p.spn && it.fmi == p.fmi } }.map { it to 0x08 })
            .map { (d, st) -> ObdDtc(d.code, null, st, ObdDtc.Kind.UDS, "%02X".format(d.sa)) }
    }
    data class Survey(val nodes: List<Node>, val vin: String?, val values: List<Triple<Param, Double, Int>>, val heard: Int)

    /**
     * 한 바퀴: 버스 듣기(누가 있는지·값·현재 고장) → 과거 고장 묻기 → 차대번호·부품 정보 묻기.
     * @param more 과거 고장과 차대번호까지. false 면 현재 고장만 빨리
     * @param ident 차대번호·부품 정보까지
     */
    fun survey(elm: ElmConnection, seconds: Double = 2.2, more: Boolean = true, ident: Boolean = more, stop: () -> Boolean = { false }, onStep: (String, Float) -> Unit = { _, _ -> }): Survey = on(elm) {
        onStep("제어기 방송 듣는 중", 0.05f)
        val all = listen(elm, seconds).toMutableList(); val heard = all.size
        // 아무 소리도 안 나는 버스에는 묻지 않아요. 속도가 틀린 채로 보내면 차 통신을 방해할 수 있어요
        if (heard == 0 && elm.truck?.j1939 == null) return@on Survey(emptyList(), null, emptyList(), 0)
        if (!stop()) { onStep("현재 고장(DM1)", 0.35f); all += listen(elm, 1.2, 0xFECA); if (!stop()) all += listenLong(elm, 2.4, 0xFECA) }
        val dm1 = all.filter { it.pgn == 0xFECA }.groupBy { it.sa }.mapValues { (_, fs) -> decodeDm(fs.maxBy { it.data.size }) }
        var dm2 = emptyMap<Int, List<Dtc>>(); var info = emptyMap<Int, List<String>>(); var vin: String? = null
        if (more && !stop()) { onStep("과거 고장(DM2)", 0.6f); dm2 = runCatching { request(elm, 0xFECB) }.getOrElse { emptyList() }.groupBy { it.sa }.mapValues { (_, fs) -> decodeDm(fs.maxBy { it.data.size }).second } }
        if (ident && !stop()) {
            onStep("차대번호 · 부품 정보", 0.8f)
            vin = vin(elm)
            info = runCatching { request(elm, 0xFEEB, short = false) }.getOrElse { emptyList() }.associate { f -> f.sa to ascii(f.data).split('*').map { it.trim() }.filter { it.isNotBlank() } }
        }
        val sas = (all.map { it.sa } + dm2.keys + info.keys).distinct().filter { it != 0xF9 && it < 0xFE }.sorted()
        Survey(sas.map { sa -> Node(sa, dm1[sa]?.first, dm1[sa]?.second.orEmpty(), dm2[sa].orEmpty(), info[sa].orEmpty()) }, vin, values(all), heard)
    }

    /** 차대번호(PGN FEEC). 여러 장치가 답하면 17자리인 첫 번째 */
    fun vin(elm: ElmConnection): String? = runCatching { request(elm, 0xFEEC, short = false) }.getOrElse { emptyList() }.firstNotNullOfOrNull { f -> Regex("[A-HJ-NPR-Z0-9]{17}").find(ascii(f.data))?.value }
    fun readVin(elm: ElmConnection): String? = on(elm) { vin(elm) }

    /** '대형 상용차' 화면과 AI 도구가 쓰는 한 번에 보기 */
    fun scan(elm: ElmConnection, seconds: Double = 2.2): Map<String, Any?> {
        val volt = runCatching { elm.batteryVoltage() }.getOrNull()
        val s = survey(elm, seconds)
        return mapOf("protocol" to "SAE J1939", "voltage" to volt, "voltageWarning" to voltageWarning(volt), "vin" to s.vin,
            "components" to s.nodes.filter { it.info.isNotEmpty() }.map { mapOf("source" to it.name, "id" to it.info) },
            "modules" to s.nodes.map { mapOf("address" to "%02X".format(it.sa), "name" to it.name) },
            "activeFaults" to s.nodes.filter { it.lamps != null }.map { u -> mapOf("source" to u.name, "lamps" to u.lamps!!.toMap(), "dtcs" to u.active.map { it.toMap() }) },
            "previousFaults" to s.nodes.filter { it.previous.isNotEmpty() }.map { u -> mapOf("source" to u.name, "dtcs" to u.previous.map { it.toMap() }) },
            "values" to s.values.map { (p, v, sa) -> mapOf("key" to p.key, "name" to p.name, "value" to Math.round(v * 100) / 100.0, "unit" to p.unit, "source" to SpnText.source(sa)) },
            "note" to if (s.heard == 0) "아무 프레임도 못 받았어요. 키 ON(시동)인지, 진단 단자에 J1939 가 나오는 차인지, 어댑터가 맞는지 확인해 주세요." else null)
    }

    /** 실시간 값만 */
    fun live(elm: ElmConnection, seconds: Double = 1.5): List<Map<String, Any?>> = on(elm) { decodeParams(listen(elm, seconds)) }

    /** 센서데이터 화면용: 이 차가 방송하는 항목 */
    fun liveKeys(elm: ElmConnection): List<String> = on(elm) {
        val f = listen(elm, 2.2).toMutableList()
        ON_REQUEST.filter { g -> f.none { it.pgn == g } }.forEach { g -> f += runCatching { request(elm, g, long = false) }.getOrElse { emptyList() } }
        values(f).map { it.first.key }
    }
    /** 고른 항목의 지금 값. 방송 주기가 항목마다 달라서(0.02~1초) 한 번에 다 오지 않을 수 있어요 */
    fun readKeys(elm: ElmConnection, keys: Set<String>, seconds: Double = 0.35): Map<String, Pair<Double, Int>> = on(elm) {
        val pgns = PARAMS.filter { it.key in keys }.map { it.pgn }.toSet()
        val f = listen(elm, seconds, pgns.singleOrNull()?.takeIf { it !in ON_REQUEST }).toMutableList()
        if (pgns.isNotEmpty() && pgns.all { it in ON_REQUEST }) pgns.forEach { g -> f += runCatching { request(elm, g, long = false) }.getOrElse { emptyList() } }
        values(f).filter { it.first.key in keys }.associate { it.first.key to (it.second to it.third) }
    }

    /** 고장코드 지우기: DM11(현재)과 DM3(과거)을 요청해요. to 는 지울 장치(FF 면 모두). 승인 게이트 뒤에서만 불러요. */
    fun clear(elm: ElmConnection, to: Int = 0xFF): String = on(elm) {
        val a = request(elm, 0xFED3, long = false, to = to); request(elm, 0xFECC, long = false, to = to)
        "지우기 요청을 보냈어요" + (if (a.isEmpty()) " (확인 응답은 없었어요 — 많은 제어기가 보내지 않아요)" else "") + ". 다시 스캔해서 확인하세요."
    }
}
