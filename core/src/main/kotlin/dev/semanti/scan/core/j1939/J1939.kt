package dev.semanti.scan.core.j1939

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmException

/**
 * 대형 상용차(트럭·버스·건설기계)의 SAE J1939 진단.
 * 승용차 OBD 와 달리 ECU가 값을 계속 방송(broadcast)하고, 고장코드는 SPN(무엇)+FMI(어떻게)로 나와요.
 * 9핀 Deutsch 단자 차는 9핀→16핀 변환 케이블이 필요하고, 24V 차는 어댑터가 24V를 견뎌야 해요.
 *
 * 쓰는 ELM 명령: ATSP A(J1939), ATJHF0(헤더를 29비트 ID 그대로), ATMP(특정 PGN 듣기), PGN 요청(00FEEC 식).
 * 읽기만 해요. 고장코드 지우기(DM11)만 따로 사람 승인을 거쳐요.
 */
object J1939 {
    data class Frame(val priority: Int, val pgn: Int, val sa: Int, val da: Int?, val data: List<Int>)

    data class Dtc(val spn: Int, val fmi: Int, val oc: Int, val sa: Int) {
        val spnName get() = SpnText.name(spn)
        val fmiText get() = SpnText.fmi(fmi)
        fun toMap() = mapOf("spn" to spn, "fmi" to fmi, "name" to spnName, "failure" to fmiText, "count" to oc,
            "source" to "%02X".format(sa), "sourceName" to SpnText.source(sa))
    }

    data class Lamps(val mil: Boolean, val red: Boolean, val amber: Boolean, val protect: Boolean) {
        fun toMap() = mapOf("mil" to mil, "redStop" to red, "amberWarning" to amber, "protect" to protect)
    }

    // ── 프레임 풀이 ───────────────────────────────────────────────
    fun parse(line: String): Frame? {
        val l = line.trim().replace(" ", "")
        if (l.length < 10 || l.length % 2 != 0) return null
        val id = l.substring(0, 8).toLongOrNull(16) ?: return null
        val pri = ((id shr 26) and 7).toInt()
        val dp = ((id shr 24) and 3).toInt()
        val pf = ((id shr 16) and 0xFF).toInt()
        val ps = ((id shr 8) and 0xFF).toInt()
        val sa = (id and 0xFF).toInt()
        val pgn = if (pf < 240) (dp shl 16) or (pf shl 8) else (dp shl 16) or (pf shl 8) or ps
        val data = l.substring(8).chunked(2).mapNotNull { it.toIntOrNull(16) }
        return Frame(pri, pgn, sa, if (pf < 240) ps else null, data)
    }

    /** 여러 패킷(TP.BAM: EC00 알림 + EB00 데이터)을 하나로 모아요. 한 패킷짜리는 그대로. */
    fun assemble(frames: List<Frame>): List<Frame> {
        val out = mutableListOf<Frame>()
        data class Pending(val pgn: Int, val size: Int, val pri: Int, val parts: MutableMap<Int, List<Int>> = sortedMapOf())
        val pending = HashMap<Int, Pending>()
        for (f in frames) when (f.pgn) {
            0xEC00 -> if (f.data.size >= 8 && (f.data[0] == 0x20 || f.data[0] == 0x10)) {
                pending[f.sa] = Pending(f.data[5] or (f.data[6] shl 8) or (f.data[7] shl 16), f.data[1] or (f.data[2] shl 8), f.priority)
            }
            0xEB00 -> pending[f.sa]?.let { p ->
                if (f.data.isNotEmpty()) p.parts[f.data[0]] = f.data.drop(1)
                val got = p.parts.values.sumOf { it.size }
                if (got >= p.size) { out += Frame(p.pri, p.pgn, f.sa, null, p.parts.values.flatten().take(p.size)); pending.remove(f.sa) }
            }
            else -> out += f
        }
        return out
    }

    // ── 값 풀이 ───────────────────────────────────────────────
    data class Param(val key: String, val name: String, val unit: String, val pgn: Int, val decode: (List<Int>) -> Double?)

    private fun u8(d: List<Int>, i: Int) = d.getOrNull(i)?.takeIf { it < 0xFB }?.toDouble()
    private fun u16(d: List<Int>, i: Int): Double? { val lo = d.getOrNull(i) ?: return null; val hi = d.getOrNull(i + 1) ?: return null; val v = lo or (hi shl 8); return if (v >= 0xFB00) null else v.toDouble() }
    private fun u32(d: List<Int>, i: Int): Double? { if (d.size < i + 4) return null; val v = d[i].toLong() or (d[i + 1].toLong() shl 8) or (d[i + 2].toLong() shl 16) or (d[i + 3].toLong() shl 24); return if (v >= 0xFB000000L) null else v.toDouble() }

    val PARAMS = listOf(
        Param("rpm", "엔진 회전수", "rpm", 0xF004) { d -> u16(d, 3)?.times(0.125) },
        Param("torque", "실제 엔진 토크", "%", 0xF004) { d -> u8(d, 2)?.minus(125) },
        Param("pedal", "가속 페달", "%", 0xF003) { d -> u8(d, 1)?.times(0.4) },
        Param("load", "엔진 부하", "%", 0xF003) { d -> u8(d, 2) },
        Param("speed", "차속", "km/h", 0xFEF1) { d -> u16(d, 1)?.div(256.0) },
        Param("coolant", "냉각수 온도", "°C", 0xFEEE) { d -> u8(d, 0)?.minus(40) },
        Param("fuel_temp", "연료 온도", "°C", 0xFEEE) { d -> u8(d, 1)?.minus(40) },
        Param("oil_temp", "엔진 오일 온도", "°C", 0xFEEE) { d -> u16(d, 2)?.times(0.03125)?.minus(273) },
        Param("oil_press", "엔진 오일 압력", "kPa", 0xFEEF) { d -> u8(d, 3)?.times(4) },
        Param("fuel_press", "연료 공급 압력", "kPa", 0xFEEF) { d -> u8(d, 0)?.times(4) },
        Param("boost", "부스트 압력", "kPa", 0xFEF6) { d -> u8(d, 1)?.times(2) },
        Param("intake_temp", "흡기 온도", "°C", 0xFEF6) { d -> u8(d, 2)?.minus(40) },
        Param("baro", "대기압", "kPa", 0xFEF5) { d -> u8(d, 0)?.times(0.5) },
        Param("ambient", "외기 온도", "°C", 0xFEF5) { d -> u16(d, 3)?.times(0.03125)?.minus(273) },
        Param("battery", "배터리 전압", "V", 0xFEF7) { d -> u16(d, 4)?.times(0.05) },
        Param("fuel_rate", "연료 소모율", "L/h", 0xFEF2) { d -> u16(d, 0)?.times(0.05) },
        Param("fuel_level", "연료 잔량", "%", 0xFEFC) { d -> u8(d, 1)?.times(0.4) },
        Param("def_level", "요소수 잔량", "%", 0xFE56) { d -> u8(d, 0)?.times(0.4) },
        Param("hours", "엔진 가동 시간", "h", 0xFEE5) { d -> u32(d, 0)?.times(0.05) },
        Param("distance", "총 주행거리", "km", 0xFEE0) { d -> u32(d, 4)?.times(0.125) },
    )
    val LIVE_PGNS = PARAMS.map { it.pgn }.distinct()

    fun decodeParams(frames: List<Frame>): List<Map<String, Any?>> = PARAMS.mapNotNull { p ->
        val f = frames.lastOrNull { it.pgn == p.pgn } ?: return@mapNotNull null
        val v = p.decode(f.data) ?: return@mapNotNull null
        mapOf("key" to p.key, "name" to p.name, "value" to Math.round(v * 100) / 100.0, "unit" to p.unit, "source" to SpnText.source(f.sa))
    }

    /** DM1(현재)·DM2(과거) 고장코드 풀이 — SPN 변환 방식 4(요즘 차 표준) */
    fun decodeDm(f: Frame): Pair<Lamps, List<Dtc>> {
        val d = f.data
        val l0 = d.getOrElse(0) { 0 }
        fun on(shift: Int) = (l0 shr shift) and 3 == 1
        val lamps = Lamps(on(6), on(4), on(2), on(0))
        val dtcs = d.drop(2).chunked(4).filter { it.size == 4 }.mapNotNull { c ->
            val spn = c[0] or (c[1] shl 8) or ((c[2] and 0xE0) shl 11)
            if (spn == 0 || spn == 0x7FFFF) null else Dtc(spn, c[2] and 0x1F, c[3] and 0x7F, f.sa)
        }
        return lamps to dtcs
    }

    fun ascii(d: List<Int>) = d.filter { it in 0x20..0x7E }.map { it.toChar() }.joinToString("")

    // ── 어댑터 조작 ───────────────────────────────────────────────
    /** J1939 모드로 바꿔요. 돌아갈 땐 exit(). */
    fun enter(elm: ElmConnection) = elm.exclusive {
        val r = command("ATSP A")
        if (r.lines.none { it.uppercase() == "OK" }) throw ElmException("이 어댑터는 J1939(ATSP A)를 지원하지 않아요")
        runCatching { command("ATJHF0") }   // 헤더를 29비트 ID 그대로 (1.3+)
        command("ATH1"); command("ATS0")
        forgetState(); refreshProtocol()
    }

    fun exit(elm: ElmConnection) = elm.exclusive { runCatching { command("ATSP0"); forgetState(); refreshProtocol() } }

    /** PGN 요청(전역). 대답 프레임과, 여러 패킷이면 모은 결과까지 */
    fun request(elm: ElmConnection, pgn: Int, timeoutMs: Long = 3000): List<Frame> = elm.exclusive {
        val r = command("%06X".format(pgn), timeoutMs)
        assemble(r.lines.mapNotNull { parse(it) }).filter { it.pgn == pgn }
    }

    /** 방송 듣기: pgn 을 주면 그것만(ATMP), 없으면 전부(ATMA) */
    fun listen(elm: ElmConnection, seconds: Double, pgn: Int? = null): List<Frame> {
        val (lines, _) = elm.listenRaw(if (pgn != null) "ATMP %04X".format(pgn and 0xFFFF) else "ATMA", seconds)
        return assemble(lines.mapNotNull { parse(it) })
    }

    /** 한 번에: 고장코드(DM1 방송 + DM2 요청), VIN·부품 정보, 주요 값 */
    /** 16V 넘으면 24V 차로 봐요 */
    fun voltageWarning(v: Double?): String? = if (v != null && v > 16.0) "24V 계통(%.1fV)이에요. 12V 전용 어댑터는 고장 날 수 있으니 24V 지원 어댑터나 24V→12V OBD 변환 어댑터를 쓰세요.".format(v) else null

    fun scan(elm: ElmConnection, seconds: Double = 3.0): Map<String, Any?> {
        val volt = runCatching { elm.batteryVoltage() }.getOrNull()
        enter(elm)
        try {
            val frames = listen(elm, seconds)
            val dm1 = frames.filter { it.pgn == 0xFECA }.groupBy { it.sa }.map { (sa, fs) -> val (l, d) = decodeDm(fs.last()); mapOf("source" to SpnText.source(sa), "lamps" to l.toMap(), "dtcs" to d.map { it.toMap() }) }
            val dm2 = runCatching { request(elm, 0xFECB) }.getOrElse { emptyList() }.map { f -> val (_, d) = decodeDm(f); mapOf("source" to SpnText.source(f.sa), "dtcs" to d.map { it.toMap() }) }
            val vin = runCatching { request(elm, 0xFEEC) }.getOrElse { emptyList() }.firstOrNull()?.let { ascii(it.data).trimEnd('*').trim() }
            val comp = runCatching { request(elm, 0xFEEB) }.getOrElse { emptyList() }.map { f -> mapOf("source" to SpnText.source(f.sa), "id" to ascii(f.data).split('*').filter { it.isNotBlank() }) }
            val sources = frames.map { it.sa }.distinct().sorted().map { mapOf("address" to "%02X".format(it), "name" to SpnText.source(it)) }
            return mapOf("protocol" to "SAE J1939", "voltage" to volt, "voltageWarning" to voltageWarning(volt), "vin" to vin, "components" to comp, "modules" to sources,
                "activeFaults" to dm1, "previousFaults" to dm2, "values" to decodeParams(frames),
                "note" to if (frames.isEmpty()) "아무 프레임도 못 받았어요. 9핀 변환 케이블·시동(키 ON)·어댑터의 J1939 지원을 확인해 주세요." else null)
        } finally { exit(elm) }
    }

    /** 실시간 값만 */
    fun live(elm: ElmConnection, seconds: Double = 1.5): List<Map<String, Any?>> {
        enter(elm)
        try { return decodeParams(listen(elm, seconds)) } finally { exit(elm) }
    }

    /** DM11: 현재 고장코드 지우기(전역 요청). 승인 게이트 뒤에서만 불러요. */
    fun clear(elm: ElmConnection): String {
        enter(elm)
        try {
            val r = elm.command("00FED3", 3000)
            return "지우기 요청을 보냈어요 (${r.lines.joinToString(" ").take(60).ifEmpty { "응답 없음 — 많은 ECU가 확인 응답을 보내지 않아요" }}). 다시 스캔해서 확인하세요."
        } finally { exit(elm) }
    }
}
