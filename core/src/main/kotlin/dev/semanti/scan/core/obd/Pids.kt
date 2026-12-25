package dev.semanti.scan.core.obd

/**
 * 표준 Mode 01 PID 정의(SAE J1979). 이름은 짧은 한국어. 한 PID 에 값이 여러 개면(목표·실제 압력 등) 값마다 하나씩 둬요.
 * decode 가 NaN 을 돌려주면 이 차엔 없는 값이에요(응답 첫 바이트의 '지원' 비트가 꺼짐).
 * @param labels 숫자가 아니라 상태인 항목의 뜻(예: 2 = 폐루프)
 */
data class PidDef(val pid: Int, val key: String, val name: String, val unit: String, val bytes: Int, val labels: Map<Int, String> = emptyMap(), val decode: (IntArray) -> Double) {
    /** 다른 항목과 한 번에 물어도 되는지. 0x64 부터는 연식에 따라 응답 길이가 달라서 하나씩 물어요 */
    val batch get() = pid < 0x64 || pid == 0xA6
    /** 상태 항목이면 뜻, 아니면 null */
    fun label(v: Double): String? = if (labels.isEmpty()) null else labels[v.toInt()] ?: "상태 ${v.toInt()}"
}

object Pids {
    private fun ab(d: IntArray) = d[0] * 256 + d[1]
    private fun u8(d: IntArray, i: Int) = if (i < d.size) d[i].toDouble() else Double.NaN
    private fun u16(d: IntArray, i: Int) = if (i + 1 < d.size) d[i] * 256.0 + d[i + 1] else Double.NaN
    private fun u32(d: IntArray, i: Int) = u16(d, i) * 65536 + u16(d, i + 2)
    private fun s16(d: IntArray, i: Int) = u16(d, i).let { if (it >= 32768) it - 65536 else it }
    /** 첫 바이트의 '지원' 비트가 켜졌을 때만 값을 줘요 */
    private fun on(d: IntArray, bit: Int, v: Double) = if (d.isNotEmpty() && (d[0] shr bit) and 1 == 1) v else Double.NaN
    private const val PC = 100.0 / 255
    private val FUEL_SYS = mapOf(0 to "꺼짐", 1 to "개루프(냉간)", 2 to "폐루프(정상)", 4 to "개루프(가속·감속)", 8 to "개루프(고장)", 16 to "폐루프(센서 이상)")
    val ALL: List<PidDef> = listOf(
        PidDef(0x03, "fuel_sys1", "공연비 제어 상태", "", 2, FUEL_SYS) { it[0].toDouble() },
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
        PidDef(0x14, "o2_b1s1", "산소센서 B1S1", "V", 2) { it[0] / 200.0 },
        PidDef(0x15, "o2_b1s2", "산소센서 B1S2", "V", 2) { it[0] / 200.0 },
        PidDef(0x18, "o2_b2s1", "산소센서 B2S1", "V", 2) { it[0] / 200.0 },
        PidDef(0x19, "o2_b2s2", "산소센서 B2S2", "V", 2) { it[0] / 200.0 },
        PidDef(0x1F, "runtime", "시동 후 시간", "s", 2) { ab(it).toDouble() },
        PidDef(0x21, "mil_distance", "경고등 켜진 뒤 거리", "km", 2) { ab(it).toDouble() },
        PidDef(0x22, "frp_rel", "연료 레일 압력(상대)", "kPa", 2) { ab(it) * 0.079 },
        PidDef(0x23, "frp", "연료 레일 압력", "kPa", 2) { ab(it) * 10.0 },
        PidDef(0x24, "lambda_b1s1", "공연비 센서 B1S1", "λ", 4) { ab(it) / 32768.0 },
        PidDef(0x24, "afs_v_b1s1", "공연비 센서 전압 B1S1", "V", 4) { (it[2] * 256 + it[3]) / 8192.0 },
        PidDef(0x28, "lambda_b2s1", "공연비 센서 B2S1", "λ", 4) { ab(it) / 32768.0 },
        PidDef(0x2C, "egr_cmd", "EGR 명령", "%", 1) { it[0] * 100.0 / 255 },
        PidDef(0x2D, "egr_err", "EGR 오차", "%", 1) { it[0] * 100.0 / 128 - 100 },
        PidDef(0x2E, "purge_cmd", "증발가스 퍼지 명령", "%", 1) { it[0] * 100.0 / 255 },
        PidDef(0x2F, "fuel_level", "연료량", "%", 1) { it[0] * 100.0 / 255 },
        PidDef(0x30, "warmups", "지운 뒤 워밍업 횟수", "회", 1) { it[0].toDouble() },
        PidDef(0x31, "clr_distance", "지운 뒤 주행거리", "km", 2) { ab(it).toDouble() },
        PidDef(0x32, "evap_vp", "증발가스 압력", "Pa", 2) { s16(it, 0) / 4 },
        PidDef(0x33, "baro", "대기압", "kPa", 1) { it[0].toDouble() },
        PidDef(0x34, "lambda_c_b1s1", "공연비 센서 B1S1", "λ", 4) { ab(it) / 32768.0 },
        PidDef(0x34, "afs_ma_b1s1", "공연비 센서 전류 B1S1", "mA", 4) { (it[2] * 256 + it[3]) / 256.0 - 128 },
        PidDef(0x38, "lambda_c_b2s1", "공연비 센서 B2S1", "λ", 4) { ab(it) / 32768.0 },
        PidDef(0x3C, "cat_temp_b1s1", "촉매 온도 B1S1", "°C", 2) { ab(it) / 10.0 - 40 },
        PidDef(0x3D, "cat_temp_b2s1", "촉매 온도 B2S1", "°C", 2) { ab(it) / 10.0 - 40 },
        PidDef(0x3E, "cat_temp_b1s2", "촉매 온도 B1S2", "°C", 2) { ab(it) / 10.0 - 40 },
        PidDef(0x3F, "cat_temp_b2s2", "촉매 온도 B2S2", "°C", 2) { ab(it) / 10.0 - 40 },
        PidDef(0x42, "ecu_voltage", "제어 모듈 전압", "V", 2) { ab(it) / 1000.0 },
        PidDef(0x43, "abs_load", "절대 부하", "%", 2) { ab(it) * 100.0 / 255 },
        PidDef(0x44, "lambda_cmd", "목표 람다", "λ", 2) { ab(it) * 2.0 / 65536 },
        PidDef(0x45, "rel_throttle", "상대 스로틀", "%", 1) { it[0] * 100.0 / 255 },
        PidDef(0x46, "ambient", "외기 온도", "°C", 1) { it[0] - 40.0 },
        PidDef(0x47, "throttle_b", "스로틀 B", "%", 1) { it[0] * PC },
        PidDef(0x49, "pedal_d", "가속 페달 D", "%", 1) { it[0] * 100.0 / 255 },
        PidDef(0x4A, "pedal_e", "가속 페달 E", "%", 1) { it[0] * PC },
        PidDef(0x4B, "pedal_f", "가속 페달 F", "%", 1) { it[0] * PC },
        PidDef(0x4C, "throttle_cmd", "스로틀 명령", "%", 1) { it[0] * 100.0 / 255 },
        PidDef(0x4D, "mil_time", "경고등 켜진 시간", "min", 2) { ab(it).toDouble() },
        PidDef(0x4E, "clr_time", "지운 뒤 시간", "min", 2) { ab(it).toDouble() },
        PidDef(0x55, "stft_rear1", "뒤 산소센서 단기 보정 B1", "%", 1) { (it[0] - 128) * 100.0 / 128 },
        PidDef(0x56, "ltft_rear1", "뒤 산소센서 장기 보정 B1", "%", 1) { (it[0] - 128) * 100.0 / 128 },
        PidDef(0x59, "frp_abs", "연료 레일 압력(절대)", "kPa", 2) { ab(it) * 10.0 },
        PidDef(0x5A, "pedal_rel", "상대 가속 페달", "%", 1) { it[0] * PC },
        PidDef(0x5B, "hv_soc", "고전압 배터리 잔량", "%", 1) { it[0] * PC },
        PidDef(0x5C, "oil_temp", "엔진 오일 온도", "°C", 1) { it[0] - 40.0 },
        PidDef(0x5D, "inj_timing", "연료 분사 시기", "°", 2) { ab(it) / 128.0 - 210 },
        PidDef(0x5E, "fuel_rate", "연료 소비율", "L/h", 2) { ab(it) / 20.0 },
        PidDef(0x61, "torque_demand", "요구 토크", "%", 1) { it[0] - 125.0 },
        PidDef(0x62, "torque_actual", "실제 토크", "%", 1) { it[0] - 125.0 },
        PidDef(0x63, "torque_ref", "기준 토크", "Nm", 2) { ab(it).toDouble() },
        // 여기부터는 첫 바이트가 '어떤 값이 있는지' 표시예요
        PidDef(0x66, "maf_a", "공기 유량 A", "g/s", 5) { on(it, 0, u16(it, 1) / 32) },
        PidDef(0x66, "maf_b", "공기 유량 B", "g/s", 5) { on(it, 1, u16(it, 3) / 32) },
        PidDef(0x67, "coolant_1", "냉각수 온도 1", "°C", 3) { on(it, 0, u8(it, 1) - 40) },
        PidDef(0x67, "coolant_2", "냉각수 온도 2", "°C", 3) { on(it, 1, u8(it, 2) - 40) },
        PidDef(0x68, "iat_1", "흡기 온도 1", "°C", 7) { on(it, 0, u8(it, 1) - 40) },
        PidDef(0x68, "iat_2", "흡기 온도 2", "°C", 7) { on(it, 1, u8(it, 2) - 40) },
        PidDef(0x69, "egr_a_cmd", "EGR 밸브 목표", "%", 7) { on(it, 0, u8(it, 1) * PC) },
        PidDef(0x69, "egr_a_act", "EGR 밸브 실제", "%", 7) { on(it, 1, u8(it, 2) * PC) },
        PidDef(0x6A, "acv_cmd", "흡기 스로틀 목표", "%", 5) { on(it, 0, u8(it, 1) * PC) },
        PidDef(0x6A, "acv_act", "흡기 스로틀 실제", "%", 5) { on(it, 1, u8(it, 2) * PC) },
        PidDef(0x6B, "egr_temp", "EGR 온도", "°C", 5) { d -> if (d.isNotEmpty() && (d[0] shr 4) and 1 == 1) Double.NaN else on(d, 0, u8(d, 1) - 40) },
        PidDef(0x6D, "rail_cmd", "레일 압력 목표", "kPa", 11) { on(it, 0, u16(it, 1) * 10) },
        PidDef(0x6D, "rail_act", "레일 압력 실제", "kPa", 11) { on(it, 1, u16(it, 3) * 10) },
        PidDef(0x6D, "fuel_temp", "연료 온도", "°C", 11) { on(it, 2, u8(it, 5) - 40) },
        PidDef(0x6F, "turbo_in_p", "터보 입구 압력", "kPa", 3) { on(it, 0, u8(it, 1)) },
        PidDef(0x70, "boost_cmd", "과급압 목표", "kPa", 10) { on(it, 0, u16(it, 1) / 32) },
        PidDef(0x70, "boost_act", "과급압 실제", "kPa", 10) { on(it, 1, u16(it, 3) / 32) },
        PidDef(0x71, "vgt_cmd", "VGT 목표", "%", 6) { on(it, 0, u8(it, 1) * PC) },
        PidDef(0x71, "vgt_act", "VGT 실제", "%", 6) { on(it, 1, u8(it, 2) * PC) },
        PidDef(0x72, "wg_cmd", "웨이스트게이트 목표", "%", 5) { on(it, 0, u8(it, 1) * PC) },
        PidDef(0x72, "wg_act", "웨이스트게이트 실제", "%", 5) { on(it, 1, u8(it, 2) * PC) },
        PidDef(0x73, "exh_press", "배기 압력", "kPa", 5) { on(it, 0, u16(it, 1) / 100) },
        PidDef(0x74, "turbo_rpm", "터보 회전수", "rpm", 5) { on(it, 0, u16(it, 1) * 10) },
        PidDef(0x77, "cact_1", "인터쿨러 뒤 온도 1", "°C", 5) { on(it, 0, u8(it, 1) - 40) },
        PidDef(0x77, "cact_2", "인터쿨러 뒤 온도 2", "°C", 5) { on(it, 1, u8(it, 2) - 40) },
        PidDef(0x78, "egt_1", "배기 온도 1", "°C", 9) { on(it, 0, u16(it, 1) / 10 - 40) },
        PidDef(0x78, "egt_2", "배기 온도 2", "°C", 9) { on(it, 1, u16(it, 3) / 10 - 40) },
        PidDef(0x78, "egt_3", "배기 온도 3", "°C", 9) { on(it, 2, u16(it, 5) / 10 - 40) },
        PidDef(0x78, "egt_4", "배기 온도 4", "°C", 9) { on(it, 3, u16(it, 7) / 10 - 40) },
        PidDef(0x7A, "dpf_dp", "DPF 차압", "kPa", 7) { on(it, 0, s16(it, 1) / 100) },
        PidDef(0x7A, "dpf_in_p", "DPF 앞 압력", "kPa", 7) { on(it, 1, u16(it, 3) / 100) },
        PidDef(0x7C, "dpf_in_t", "DPF 앞 온도", "°C", 9) { on(it, 0, u16(it, 1) / 10 - 40) },
        PidDef(0x7C, "dpf_out_t", "DPF 뒤 온도", "°C", 9) { on(it, 1, u16(it, 3) / 10 - 40) },
        PidDef(0x7F, "engine_hours", "엔진 가동 시간(누적)", "h", 13) { on(it, 0, u32(it, 1) / 3600) },
        PidDef(0x7F, "idle_hours", "공회전 시간(누적)", "h", 13) { on(it, 1, u32(it, 5) / 3600) },
        PidDef(0x83, "nox_1", "NOx 1", "ppm", 5) { d -> u16(d, 1).let { if (it == 65535.0) Double.NaN else on(d, 0, it) } },
        PidDef(0x83, "nox_2", "NOx 2", "ppm", 5) { d -> u16(d, 3).let { if (it == 65535.0) Double.NaN else on(d, 1, it) } },
        PidDef(0x84, "manifold_t", "흡기관 표면 온도", "°C", 1) { u8(it, 0) - 40 },
        PidDef(0x85, "def_level", "요소수 잔량", "%", 10) { on(it, 2, u8(it, 5) * PC) },
        PidDef(0x8B, "dpf_regen", "DPF 재생", "", 7, mapOf(0 to "안 함", 1 to "재생 중")) { d -> on(d, 0, if (d.size > 1) (d[1] and 1).toDouble() else Double.NaN) },
        PidDef(0x8B, "dpf_regen_pct", "DPF 재생 필요도", "%", 7) { on(it, 4, u8(it, 2) * PC) },
        PidDef(0x8B, "dpf_regen_km", "DPF 재생 간격(평균)", "km", 7) { on(it, 6, u16(it, 5)) },
        PidDef(0x9A, "hv_v", "고전압 배터리 전압", "V", 6) { on(it, 1, u16(it, 2) / 64) },
        PidDef(0x9A, "hv_a", "고전압 배터리 전류", "A", 6) { on(it, 2, s16(it, 4) / 10) },
        PidDef(0x9B, "def_temp", "요소수 온도", "°C", 4) { on(it, 2, u8(it, 2) - 40) },
        PidDef(0x9B, "def_level_b", "요소수 잔량(센서)", "%", 4) { on(it, 3, u8(it, 3) * PC) },
        PidDef(0xA4, "gear", "변속기 실제 기어", "단", 4) { on(it, 0, (u8(it, 1).takeIf { x -> !x.isNaN() }?.toInt()?.shr(4) ?: 0).toDouble()) },
        PidDef(0xA6, "odometer", "누적 주행거리", "km", 4) { ((it[0].toLong() shl 24) or (it[1].toLong() shl 16) or (it[2].toLong() shl 8) or it[3].toLong()) / 10.0 },
    )
    private val byPid = ALL.groupBy { it.pid }
    private val byKey = ALL.associateBy { it.key }
    fun get(pid: Int) = byPid[pid]?.first()
    /** 그 PID 에 든 값 전부 */
    fun of(pid: Int): List<PidDef> = byPid[pid].orEmpty()
    /** 표준 PID 항목 이름인지(상용차 방송 값에만 있는 항목은 아니에요) */
    fun isStandard(key: String) = key in byKey
    /** "0C", "rpm", "0x0C" 모두 받아요 */
    fun find(token: String): PidDef? {
        val t = token.trim().lowercase()
        byKey[t]?.let { return it }
        dev.semanti.scan.core.j1939.J1939.EXTRA[t]?.let { return it }
        return t.removePrefix("0x").toIntOrNull(16)?.let { get(it) }
    }
    /** 표에 적힌 이름 말고도 흔히 부르는 말로 찾을 수 있게: 이름에 앞의 말이 있으면 뒤의 말로도 찾아져요 */
    private val ALSO = listOf(
        "산소센서" to "o2 람다 lambda 공연비", "공연비" to "산소센서 o2 람다 lambda afs", "람다" to "산소센서 공연비 o2 lambda", "회전수" to "알피엠 rpm", "차속" to "속도 speed", "냉각수" to "수온 물온도 ect",
        "흡기 압력" to "맵센서 map 진공", "공기 유량" to "maf 공기량 에어플로", "흡기 온도" to "iat", "스로틀" to "쓰로틀 tps", "페달" to "악셀 액셀 엑셀", "점화 시기" to "진각", "연료 보정" to "트림 stft ltft",
        "레일 압력" to "커먼레일 연료압력 연료압", "과급압" to "부스트 터보", "VGT" to "터보 가변", "웨이스트게이트" to "터보", "DPF" to "매연 필터", "전압" to "배터리 볼트", "오일 온도" to "유온", "퍼지" to "캐니스터 pcsv", "외기" to "바깥 온도",
    )
    /** 항목 찾기: 띄어쓰기와 대소문자는 따지지 않고, 여러 낱말이면 모두 맞는 것만 */
    fun matches(q: String, name: String, key: String = "", unit: String = ""): Boolean {
        val hay = (listOf(name, key, unit) + ALSO.filter { it.first in name }.map { it.second }).joinToString(" ").lowercase().replace(" ", "")
        return q.lowercase().split(' ').filter { it.isNotBlank() }.all { it in hay }
    }
    /** find 와 같지만 PID 번호로 물으면 그 PID 에 든 값을 전부 줘요 */
    fun findAll(token: String): List<PidDef> = token.trim().lowercase().let { t -> (byKey[t] ?: dev.semanti.scan.core.j1939.J1939.EXTRA[t])?.let { listOf(it) } ?: t.removePrefix("0x").toIntOrNull(16)?.let { of(it) } ?: emptyList() }

    /** 디젤일 때 바꿔 보여 줄 묶음(연료 보정·점화 시기·협대역 O2 가 없어서) */
    private val DIESEL_PRESETS: Map<String, List<String>> = mapOf(
        "공회전 점검" to listOf("rpm", "coolant", "frp", "maf", "map", "ecu_voltage"),
        "연료 보정" to listOf("rail_cmd", "rail_act", "frp", "maf", "map", "baro", "egr_cmd", "load"),
        "주행 점검" to listOf("speed", "rpm", "load", "map", "boost_cmd", "boost_act", "vgt_act", "frp", "fuel_rate"),
        "DPF · 배기" to listOf("dpf_dp", "dpf_regen", "dpf_regen_pct", "dpf_in_t", "dpf_out_t", "egt_1", "egt_2", "exh_press", "rpm"),
    )
    private val EV_PRESETS: Map<String, List<String>> = mapOf(
        "공회전 점검" to listOf("ecu_voltage", "speed", "ambient"), "연료 보정" to listOf("ecu_voltage"), "주행 점검" to listOf("speed", "ecu_voltage", "ambient"),
        "온도 · 냉각" to listOf("ambient", "coolant"), "충전 · 배터리" to listOf("ecu_voltage"),
    )
    /** 24V 상용차에서 더 보는 묶음. J1939 방송에서 나와요 */
    private val TRUCK_PRESETS: Map<String, List<String>> = linkedMapOf(
        "공회전 점검" to listOf("rpm", "coolant", "oil_press", "frp", "boost_gauge", "ecu_voltage"),
        "충전 · 배터리" to listOf("ecu_voltage", "charge_v", "rpm", "load"),
        "공기 브레이크" to listOf("air_supply", "air_brake1", "air_brake2", "air_park", "brake_pedal", "park_brake"),
        "DPF · 요소수" to listOf("dpf_soot", "dpf_dp", "dpf_active", "dpf_since", "def_level", "def_temp", "nox_1", "nox_2", "dpf_in_t", "dpf_out_t"),
        "변속기 · 리타더" to listOf("gear", "gear_sel", "tm_in_rpm", "tm_out_rpm", "clutch_slip", "tm_oil_temp", "tm_oil_press", "retarder"),
    )
    private val FILL = listOf("rpm", "speed", "coolant", "load", "map", "maf", "iat", "ecu_voltage", "throttle", "baro")

    /**
     * 묶음을 이 차에 맞게: 엔진 종류에 맞는 항목으로 바꾸고, 차가 지원하지 않는 항목은 빼요(빈 줄 "–" 대신 볼 수 있는 값으로 채움).
     * @param supported 차가 지원하는 PID. 아직 모르면 null(걸러내지 않음)
     */
    fun preset(name: String, kind: EngineKind = EngineKind.UNKNOWN, supported: Set<Int>? = null): List<String> {
        val base = (if (dev.semanti.scan.core.heavy.Volts.truck) TRUCK_PRESETS[name] else null) ?: when (kind) { EngineKind.DIESEL -> DIESEL_PRESETS[name]; EngineKind.EV -> EV_PRESETS[name]; else -> null } ?: PRESETS[name] ?: return emptyList()
        if (supported.isNullOrEmpty()) return base
        fun ok(k: String) = find(k)?.pid?.let { it in supported } == true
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
        "산소센서 · 촉매" to listOf("fuel_sys1", "o2_b1s1", "o2_b1s2", "lambda_b1s1", "lambda_c_b1s1", "lambda_cmd", "stft1", "cat_temp_b1s1"),
        "토크 · 페달" to listOf("pedal_d", "pedal_e", "throttle_cmd", "throttle", "torque_demand", "torque_actual", "rpm"),
    )
    /** 이 엔진에서 고를 수 있는 묶음 이름(디젤이면 DPF 묶음이 더 있고 산소센서 묶음은 빠져요) */
    fun presetNames(kind: EngineKind): List<String> = names(kind).let { n -> if (dev.semanti.scan.core.heavy.Volts.truck) (n - "DPF · 배기" + TRUCK_PRESETS.keys).distinct() else n }
    private fun names(kind: EngineKind): List<String> = when (kind) { EngineKind.DIESEL -> PRESETS.keys.filter { it != "산소센서 · 촉매" } + "DPF · 배기"; EngineKind.EV -> EV_PRESETS.keys.toList(); else -> PRESETS.keys.toList() }
}

/** Mode 06 MID 이름(자주 보는 것만) */
/** 온보드 시험 값의 배율과 단위(SAE J1979 의 UAS 번호). 0x80 부터는 음수도 있는 수예요 */
object Uas {
    private class U(val k: Double, val unit: String, val off: Double = 0.0)
    private val T: Map<Int, U> = HashMap<Int, U>().apply {
        listOf(0x01 to U(1.0, ""), 0x02 to U(0.1, ""), 0x03 to U(0.01, ""), 0x04 to U(0.001, ""), 0x05 to U(0.0000305, ""), 0x06 to U(0.000305, "")).forEach { (i, x) -> put(i, x); put(i + 0x80, x) }
        listOf(0x0A to U(0.122, "mV"), 0x0B to U(0.001, "V"), 0x0C to U(0.01, "V"), 0x0D to U(0.00390625, "mA"), 0x0E to U(0.001, "A"), 0x10 to U(1.0, "ms"), 0x1C to U(0.01, "°"), 0x1D to U(0.5, "°"), 0x28 to U(1.0, "g/s"), 0x29 to U(0.25, "Pa/s"), 0x2D to U(0.01, "mg"), 0x2F to U(0.01, "%"))
            .forEach { (i, x) -> put(i, x); put(i + 0x80, x) }
        putAll(mapOf(0x07 to U(0.25, "rpm"), 0x08 to U(0.01, "km/h"), 0x09 to U(1.0, "km/h"), 0x0F to U(0.01, "A"), 0x11 to U(0.1, "초"), 0x12 to U(1.0, "초"), 0x13 to U(1.0, "mΩ"), 0x14 to U(1.0, "Ω"), 0x15 to U(1.0, "kΩ"),
            0x16 to U(0.1, "℃", -40.0), 0x17 to U(0.01, "kPa"), 0x18 to U(0.0117, "kPa"), 0x19 to U(0.079, "kPa"), 0x1A to U(1.0, "kPa"), 0x1B to U(10.0, "kPa"), 0x1E to U(0.0000305, "λ"), 0x1F to U(0.05, "A/F"), 0x20 to U(0.00390625, ""),
            0x21 to U(1.0, "mHz"), 0x22 to U(1.0, "Hz"), 0x23 to U(1.0, "kHz"), 0x24 to U(1.0, "회"), 0x25 to U(1.0, "km"), 0x26 to U(0.1, "mV/ms"), 0x27 to U(0.01, "g/s"), 0x2A to U(0.001, "kg/h"), 0x2B to U(1.0, "번"), 0x2C to U(0.01, "g"),
            0x30 to U(0.001526, "%"), 0x31 to U(0.001, "L"), 0x32 to U(0.0000305, "in"), 0x33 to U(0.00024414, "λ"), 0x34 to U(1.0, "분"), 0x35 to U(10.0, "ms"), 0x36 to U(0.01, "g"), 0x37 to U(0.1, "g"), 0x38 to U(1.0, "g"), 0x39 to U(0.01, "%", -327.68),
            0x3A to U(0.001, "g"), 0x3B to U(0.0001, "g"), 0x3C to U(0.1, "µs"), 0x3D to U(0.01, "mA"), 0x3E to U(0.00006103516, "mm²"), 0x3F to U(0.01, "L"), 0x40 to U(1.0, "ppm"), 0x41 to U(0.01, "µA"),
            0x87 to U(1.0, "ppm"), 0x96 to U(0.1, "℃"), 0x99 to U(0.1, "kPa"), 0xAE to U(0.1, "mg"), 0xB0 to U(0.003052, "%"), 0xB1 to U(2.0, "mV/s"), 0xFC to U(0.01, "kPa"), 0xFD to U(0.001, "kPa"), 0xFE to U(0.25, "Pa")))
    }
    fun signed(id: Int) = id >= 0x80
    fun raw(id: Int, hi: Int, lo: Int): Int { val v = hi * 256 + lo; return if (signed(id) && v >= 0x8000) v - 0x10000 else v }
    private fun num(x: Double): String { val a = kotlin.math.abs(x); return (if (a >= 100) "%.0f" else if (a >= 10) "%.1f" else if (a >= 1) "%.2f" else "%.3f").format(java.util.Locale.US, x).let { if ('.' in it) it.trimEnd('0').trimEnd('.') else it }.let { if (it == "-0") "0" else it } }
    private fun scaled(id: Int, raw: Int): String { val u = T[id] ?: return "$raw"; return num(raw * u.k + u.off) }
    fun text(id: Int, raw: Int): String = (scaled(id, raw) + " " + T[id]?.unit.orEmpty()).trim()
    fun range(id: Int, min: Int, max: Int): String = "${scaled(id, min)}~${text(id, max)}"
}

object Mode06Names {
    fun mid(m: Int): String = when (m) {
        in 0x01..0x10 -> "O2 센서 B${(m - 1) / 4 + 1}S${(m - 1) % 4 + 1}"
        in 0x21..0x24 -> "촉매 B${m - 0x20}"
        in 0x32..0x34 -> "EGR B${m - 0x30}"; in 0x35..0x38 -> "가변 밸브 타이밍 B${m - 0x34}"
        in 0x41..0x50 -> "O2 히터 B${(m - 0x41) / 4 + 1}S${(m - 0x41) % 4 + 1}"
        in 0x61..0x64 -> "가열 촉매 B${m - 0x60}"; in 0x71..0x74 -> "2차 공기 ${m - 0x70}"
        in 0x81..0x84 -> "연료 시스템 B${m - 0x80}"; 0x85, 0x86 -> "과급압 제어 B${m - 0x84}"
        0x90, 0x91 -> "NOx 흡장 촉매 B${m - 0x8F}"; 0x98, 0x99 -> "SCR 촉매 B${m - 0x97}"
        0xB0 -> "DPF B1"; 0xB1 -> "DPF B2"
        0x31 -> "EGR"; 0x39 -> "증발가스(캡 열림)"; 0x3A -> "증발가스 0.090\""; 0x3B -> "증발가스 0.040\""
        0x3C -> "증발가스 0.020\""; 0x3D -> "퍼지 유량"
        0xA1 -> "실화(전체)"
        in 0xA2..0xAD -> "실화 ${m - 0xA1}번 실린더"
        else -> "MID %02X".format(m)
    }
    fun tid(mid: Int, t: Int): String = if (mid in 0xA1..0xAD) when (t) {
        0x0B -> "최근 10주행 평균 실화 수"; 0x0C -> "이번(지난) 주행 실화 수"; else -> "TID %02X".format(t)
    } else if (mid in 0x01..0x10) when (t) {
        0x01 -> "농후→희박 기준 전압"; 0x02 -> "희박→농후 기준 전압"; 0x03 -> "낮은 쪽 전압"; 0x04 -> "높은 쪽 전압"; 0x05 -> "농후→희박 바뀌는 시간"; 0x06 -> "희박→농후 바뀌는 시간"
        0x07 -> "가장 낮은 전압"; 0x08 -> "가장 높은 전압"; 0x09 -> "바뀌는 사이 시간"; 0x0A -> "센서 주기"; else -> "TID %02X".format(t)
    } else "TID %02X".format(t)
}
