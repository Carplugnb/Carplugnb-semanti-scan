package dev.semanti.scan.core.obd

/** 표준 Mode 01 PID 정의(SAE J1979). 이름은 짧은 한국어. */
data class PidDef(val pid: Int, val key: String, val name: String, val unit: String, val bytes: Int, val decode: (IntArray) -> Double)

object Pids {
    private fun ab(d: IntArray) = d[0] * 256 + d[1]
    val ALL: List<PidDef> = listOf(
        PidDef(0x04, "load", "엔진 부하", "%", 1) { it[0] * 100.0 / 255 },
        PidDef(0x05, "coolant", "냉각수 온도", "°C", 1) { it[0] - 40.0 },
        PidDef(0x06, "stft1", "단기 연료 보정 B1", "%", 1) { (it[0] - 128) * 100.0 / 128 },
        PidDef(0x07, "ltft1", "장기 연료 보정 B1", "%", 1) { (it[0] - 128) * 100.0 / 128 },
        PidDef(0x08, "stft2", "단기 연료 보정 B2", "%", 1) { (it[0] - 128) * 100.0 / 128 },
        PidDef(0x09, "ltft2", "장기 연료 보정 B2", "%", 1) { (it[0] - 128) * 100.0 / 128 },
        PidDef(0x0A, "fuel_pressure", "연료 압력", "kPa", 1) { it[0] * 3.0 },
        PidDef(0x0B, "map", "흡기 압력", "kPa", 1) { it[0].toDouble() },
        PidDef(0x0C, "rpm", "엔진 회전수", "rpm", 2) { ab(it) / 4.0 },
        PidDef(0x0D, "speed", "차속", "km/h", 1) { it[0].toDouble() },
        PidDef(0x0E, "timing", "점화 시기", "°", 1) { it[0] / 2.0 - 64 },
        PidDef(0x0F, "iat", "흡기 온도", "°C", 1) { it[0] - 40.0 },
        PidDef(0x10, "maf", "공기 유량", "g/s", 2) { ab(it) / 100.0 },
        PidDef(0x11, "throttle", "스로틀", "%", 1) { it[0] * 100.0 / 255 },
        PidDef(0x14, "o2_b1s1", "O2 B1S1", "V", 2) { it[0] / 200.0 },
        PidDef(0x15, "o2_b1s2", "O2 B1S2", "V", 2) { it[0] / 200.0 },
        PidDef(0x1F, "runtime", "시동 후 시간", "s", 2) { ab(it).toDouble() },
        PidDef(0x21, "mil_distance", "경고등 켜진 뒤 거리", "km", 2) { ab(it).toDouble() },
        PidDef(0x22, "frp_rel", "연료 레일 압력(상대)", "kPa", 2) { ab(it) * 0.079 },
        PidDef(0x23, "frp", "연료 레일 압력", "kPa", 2) { ab(it) * 10.0 },
        PidDef(0x2C, "egr_cmd", "EGR 명령", "%", 1) { it[0] * 100.0 / 255 },
        PidDef(0x2E, "purge_cmd", "증발가스 퍼지 명령", "%", 1) { it[0] * 100.0 / 255 },
        PidDef(0x2F, "fuel_level", "연료량", "%", 1) { it[0] * 100.0 / 255 },
        PidDef(0x30, "warmups", "지운 뒤 워밍업 횟수", "회", 1) { it[0].toDouble() },
        PidDef(0x31, "clr_distance", "지운 뒤 주행거리", "km", 2) { ab(it).toDouble() },
        PidDef(0x33, "baro", "대기압", "kPa", 1) { it[0].toDouble() },
        PidDef(0x3C, "cat_temp_b1s1", "촉매 온도 B1S1", "°C", 2) { ab(it) / 10.0 - 40 },
        PidDef(0x42, "ecu_voltage", "제어 모듈 전압", "V", 2) { ab(it) / 1000.0 },
        PidDef(0x43, "abs_load", "절대 부하", "%", 2) { ab(it) * 100.0 / 255 },
        PidDef(0x44, "lambda_cmd", "목표 람다", "λ", 2) { ab(it) * 2.0 / 65536 },
        PidDef(0x45, "rel_throttle", "상대 스로틀", "%", 1) { it[0] * 100.0 / 255 },
        PidDef(0x46, "ambient", "외기 온도", "°C", 1) { it[0] - 40.0 },
        PidDef(0x49, "pedal_d", "가속 페달 D", "%", 1) { it[0] * 100.0 / 255 },
        PidDef(0x4C, "throttle_cmd", "스로틀 명령", "%", 1) { it[0] * 100.0 / 255 },
        PidDef(0x4D, "mil_time", "경고등 켜진 시간", "min", 2) { ab(it).toDouble() },
        PidDef(0x4E, "clr_time", "지운 뒤 시간", "min", 2) { ab(it).toDouble() },
        PidDef(0x5C, "oil_temp", "엔진 오일 온도", "°C", 1) { it[0] - 40.0 },
        PidDef(0x5E, "fuel_rate", "연료 소비율", "L/h", 2) { ab(it) / 20.0 },
        PidDef(0xA6, "odometer", "누적 주행거리", "km", 4) { ((it[0].toLong() shl 24) or (it[1].toLong() shl 16) or (it[2].toLong() shl 8) or it[3].toLong()) / 10.0 },
    )
    private val byPid = ALL.associateBy { it.pid }
    private val byKey = ALL.associateBy { it.key }
    fun get(pid: Int) = byPid[pid]
    /** "0C", "rpm", "0x0C" 모두 받아요 */
    fun find(token: String): PidDef? {
        val t = token.trim().lowercase()
        byKey[t]?.let { return it }
        return t.removePrefix("0x").toIntOrNull(16)?.let { byPid[it] }
    }

    /** 디젤일 때 바꿔 보여 줄 묶음(연료 보정·점화 시기·협대역 O2 가 없어서) */
    private val DIESEL_PRESETS: Map<String, List<String>> = mapOf(
        "공회전 점검" to listOf("rpm", "coolant", "frp", "maf", "map", "ecu_voltage"),
        "연료 보정" to listOf("frp", "maf", "map", "baro", "egr_cmd", "load"),
        "주행 점검" to listOf("speed", "rpm", "load", "map", "frp", "fuel_rate"),
    )
    private val EV_PRESETS: Map<String, List<String>> = mapOf(
        "공회전 점검" to listOf("ecu_voltage", "speed", "ambient"), "연료 보정" to listOf("ecu_voltage"), "주행 점검" to listOf("speed", "ecu_voltage", "ambient"),
        "온도 · 냉각" to listOf("ambient", "coolant"), "충전 · 배터리" to listOf("ecu_voltage"),
    )
    private val FILL = listOf("rpm", "speed", "coolant", "load", "map", "maf", "iat", "ecu_voltage", "throttle", "baro")

    /**
     * 묶음을 이 차에 맞게: 엔진 종류에 맞는 항목으로 바꾸고, 차가 지원하지 않는 항목은 빼요(빈 줄 "–" 대신 볼 수 있는 값으로 채움).
     * @param supported 차가 지원하는 PID. 아직 모르면 null(걸러내지 않음)
     */
    fun preset(name: String, kind: EngineKind = EngineKind.UNKNOWN, supported: Set<Int>? = null): List<String> {
        val base = when (kind) { EngineKind.DIESEL -> DIESEL_PRESETS[name]; EngineKind.EV -> EV_PRESETS[name]; else -> null } ?: PRESETS[name] ?: return emptyList()
        if (supported.isNullOrEmpty()) return base
        fun ok(k: String) = byKey[k]?.pid?.let { it in supported } == true
        val kept = base.filter { ok(it) }
        if (kept.size >= 4 || kind == EngineKind.EV) return kept.ifEmpty { base }
        return (kept + FILL.filter { it !in kept && ok(it) }).take(maxOf(4, kept.size)).ifEmpty { base }
    }

    /** 미리 묶어 둔 세트(라이브 데이터 화면 프리셋과 같아요) */
    val PRESETS: Map<String, List<String>> = linkedMapOf(
        "공회전 점검" to listOf("rpm", "coolant", "stft1", "ltft1", "map", "ecu_voltage"),
        "연료 보정" to listOf("stft1", "ltft1", "stft2", "ltft2", "o2_b1s1", "maf"),
        "온도 · 냉각" to listOf("coolant", "iat", "ambient", "oil_temp", "cat_temp_b1s1"),
        "주행 점검" to listOf("speed", "rpm", "load", "throttle", "timing", "fuel_rate"),
        "충전 · 배터리" to listOf("ecu_voltage", "rpm", "load"),
    )
}

/** Mode 06 MID 이름(자주 보는 것만) */
object Mode06Names {
    fun mid(m: Int): String = when (m) {
        0x01 -> "O2 센서 B1S1"; 0x02 -> "O2 센서 B1S2"; 0x03 -> "O2 센서 B1S3"
        0x05 -> "O2 센서 B2S1"; 0x06 -> "O2 센서 B2S2"
        0x21 -> "촉매 B1"; 0x22 -> "촉매 B2"
        0x31 -> "EGR"; 0x39 -> "증발가스(캡 열림)"; 0x3A -> "증발가스 0.090\""; 0x3B -> "증발가스 0.040\""
        0x3C -> "증발가스 0.020\""; 0x3D -> "퍼지 유량"
        0x41 -> "O2 히터 B1S1"; 0x42 -> "O2 히터 B1S2"; 0x45 -> "O2 히터 B2S1"; 0x46 -> "O2 히터 B2S2"
        0x81 -> "연료 시스템 B1"; 0x82 -> "연료 시스템 B2"
        0xA1 -> "실화(전체)"
        in 0xA2..0xAD -> "실화 ${m - 0xA1}번 실린더"
        0xB0 -> "DPF"
        else -> "MID %02X".format(m)
    }
    fun tid(mid: Int, t: Int): String = if (mid in 0xA1..0xAD) when (t) {
        0x0B -> "최근 10주행 평균 실화 수"; 0x0C -> "이번(지난) 주행 실화 수"; else -> "TID %02X".format(t)
    } else "TID %02X".format(t)
}
