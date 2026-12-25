package dev.semanti.scan.core.tesla

/** 블루투스로 물어볼 수 있는 묶음. ask = 물을 때의 칸 번호, box = 답이 담겨 오는 칸 번호 */
enum class TeslaState(val label: String, val ask: Int, val box: Int) {
    CHARGE("배터리·충전", 2, 3), CLIMATE("온도·공조", 3, 4), DRIVE("주행", 4, 5), CLOSURES("문·창문", 8, 9), TIRES("타이어", 14, 19), SOFTWARE("소프트웨어", 17, 23)
}

/** 읽은 값 하나. 숫자(v)이거나 글(s)이에요 */
data class TVal(val v: Double? = null, val s: String? = null, val at: Long = System.currentTimeMillis(), /** 블루투스로 읽은 값인지(아니면 케이블) */ val ble: Boolean = false)

/** 값의 이름표 하나 */
class TItem(val key: String, val group: String, val name: String, val unit: String = "", val digits: Int = 1, val note: String = "") {
    fun text(t: TVal): String = t.s ?: t.v?.let { v -> ("%,.${digits}f".format(v) + if (unit.isEmpty()) "" else " $unit").replace("-0 ", "0 ") } ?: ""
}

object TeslaItems {
    const val BATTERY = "구동 배터리"; const val CHARGE = "충전"; const val LOW = "저전압"; const val HEAT = "온도·냉각"; const val MOTOR = "모터"; const val WHEEL = "타이어·브레이크"; const val DRIVE = "주행"; const val BODY = "문·잠금"; const val CAR = "차 정보"
    val GROUPS = listOf(BATTERY, CHARGE, LOW, HEAT, MOTOR, WHEEL, DRIVE, BODY, CAR)
    val ALL: List<TItem> = listOf(
        TItem("soc", BATTERY, "충전량", "%", 1), TItem("soc_use", BATTERY, "쓸 수 있는 충전량", "%", 0, "추우면 충전량보다 낮아요"), TItem("soc_min", BATTERY, "가장 낮은 셀 묶음의 충전량", "%", 1), TItem("soc_max", BATTERY, "가장 높은 셀 묶음의 충전량", "%", 1),
        TItem("range", BATTERY, "주행가능거리", "km", 0), TItem("range_est", BATTERY, "최근 습관으로 본 거리", "km", 0),
        TItem("soh", BATTERY, "배터리 건강", "%", 1, "지금 용량 ÷ 새 차 용량"), TItem("full_kwh", BATTERY, "지금 용량", "kWh", 1), TItem("new_kwh", BATTERY, "새 차 때 용량", "kWh", 1), TItem("left_kwh", BATTERY, "남은 에너지", "kWh", 1), TItem("buffer_kwh", BATTERY, "0% 아래 예비분", "kWh", 1),
        TItem("pack_v", BATTERY, "전체 전압", "V", 1), TItem("pack_a", BATTERY, "전류", "A", 1, "+ 는 쓰는 중, − 는 채우는 중"), TItem("pack_kw", BATTERY, "출력", "kW", 1),
        TItem("cell_diff", BATTERY, "셀 전압 차이", "mV", 0), TItem("cell_max", BATTERY, "가장 높은 셀", "V", 3), TItem("cell_min", BATTERY, "가장 낮은 셀", "V", 3), TItem("cell_max_no", BATTERY, "가장 높은 셀 번호", "번", 0), TItem("cell_min_no", BATTERY, "가장 낮은 셀 번호", "번", 0), TItem("cells", BATTERY, "셀 묶음 수", "개", 0),
        TItem("bat_max", BATTERY, "가장 뜨거운 곳", "℃", 1), TItem("bat_min", BATTERY, "가장 찬 곳", "℃", 1),
        TItem("iso", BATTERY, "절연 저항", "kΩ", 0), TItem("contactor", BATTERY, "고전압 릴레이"), TItem("bms", BATTERY, "배터리 제어기 상태"), TItem("hvil", BATTERY, "고전압 커넥터 고리(인터락)"),
        TItem("regen_max", BATTERY, "회생 한계", "kW", 0), TItem("chg_a_max", BATTERY, "충전 전류 한계", "A", 0), TItem("dis_a_max", BATTERY, "방전 전류 한계", "A", 0),
        TItem("kwh_out", BATTERY, "지금까지 쓴 전기", "kWh", 0), TItem("kwh_in", BATTERY, "지금까지 채운 전기", "kWh", 0), TItem("kwh_ac", BATTERY, "완속으로 채운 전기", "kWh", 0), TItem("kwh_dc", BATTERY, "급속으로 채운 전기", "kWh", 0), TItem("kwh_regen", BATTERY, "회생으로 채운 전기", "kWh", 0), TItem("fast_share", BATTERY, "급속 비율", "%", 0),

        TItem("chg", CHARGE, "충전 상태"), TItem("chg_limit", CHARGE, "충전 목표", "%", 0), TItem("chg_v", CHARGE, "충전기 전압", "V", 0), TItem("chg_a", CHARGE, "충전기 전류", "A", 0), TItem("chg_kw", CHARGE, "충전 출력", "kW", 1), TItem("chg_phase", CHARGE, "상(단상·삼상)", "상", 0),
        TItem("chg_pilot", CHARGE, "충전기가 허락한 전류", "A", 0), TItem("chg_added", CHARGE, "이번에 채운 전기", "kWh", 1), TItem("chg_left", CHARGE, "목표까지", "분", 0), TItem("chg_why", CHARGE, "느린 까닭"), TItem("chg_cable", CHARGE, "케이블"), TItem("chg_latch", CHARGE, "충전구 걸쇠"), TItem("chg_door", CHARGE, "충전구 덮개"),
        TItem("chg_unit", CHARGE, "차 안 충전기 상태"), TItem("chg_grid", CHARGE, "들어온 전기"),
        TItem("line_v", CHARGE, "완속 입력 전압", "V", 1), TItem("line_a", CHARGE, "완속 입력 전류", "A", 1), TItem("line_kw", CHARGE, "완속 입력 출력", "kW", 1), TItem("dc_v", CHARGE, "급속 전압", "V", 0), TItem("dc_a", CHARGE, "급속 전류", "A", 0),

        TItem("lv_v", LOW, "저전압 배터리 전압", "V", 2), TItem("lv_a", LOW, "저전압 배터리 전류", "A", 1), TItem("lv_temp", LOW, "저전압 배터리 온도", "℃", 1), TItem("lv_goal", LOW, "목표 전압", "V", 2),
        TItem("dcdc_v", LOW, "DC-DC 출력 전압", "V", 2), TItem("dcdc_a", LOW, "DC-DC 출력 전류", "A", 1), TItem("dcdc", LOW, "DC-DC 상태"),

        TItem("inside", HEAT, "실내", "℃", 1), TItem("outside", HEAT, "바깥", "℃", 1), TItem("ambient", HEAT, "바깥(센서)", "℃", 1),
        TItem("cool_bat", HEAT, "배터리로 가는 냉각수", "℃", 1), TItem("cool_pt", HEAT, "모터로 가는 냉각수", "℃", 1), TItem("flow_bat", HEAT, "배터리 쪽 흐름", "L/분", 1), TItem("flow_bat_goal", HEAT, "배터리 쪽 흐름 목표", "L/분", 1), TItem("flow_pt", HEAT, "모터 쪽 흐름", "L/분", 1), TItem("flow_pt_goal", HEAT, "모터 쪽 흐름 목표", "L/분", 1),
        TItem("cool_level", HEAT, "냉각수 양"), TItem("radiator", HEAT, "라디에이터"), TItem("bat_heater", HEAT, "배터리 예열"), TItem("climate", HEAT, "공조"), TItem("comp", HEAT, "에어컨 압축기"), TItem("comp_w", HEAT, "압축기가 쓰는 전기", "W", 0), TItem("pcs_temp", HEAT, "차 안 충전기·DC-DC 온도", "℃", 0, "여러 센서 중 가장 높은 값"),

        TItem("r_stator", MOTOR, "뒤 모터 고정자", "℃", 0), TItem("r_inv", MOTOR, "뒤 인버터", "℃", 0), TItem("r_stator_pct", MOTOR, "뒤 모터 온도 여유 사용", "%", 0, "100% 에 가까우면 출력을 줄여요"), TItem("r_inv_pct", MOTOR, "뒤 인버터 온도 여유 사용", "%", 0),
        TItem("f_stator", MOTOR, "앞 모터 고정자", "℃", 0), TItem("f_inv", MOTOR, "앞 인버터", "℃", 0), TItem("f_stator_pct", MOTOR, "앞 모터 온도 여유 사용", "%", 0), TItem("f_inv_pct", MOTOR, "앞 인버터 온도 여유 사용", "%", 0),

        TItem("tp_fl", WHEEL, "앞 왼쪽 공기압", "bar", 2), TItem("tp_fr", WHEEL, "앞 오른쪽 공기압", "bar", 2), TItem("tp_rl", WHEEL, "뒤 왼쪽 공기압", "bar", 2), TItem("tp_rr", WHEEL, "뒤 오른쪽 공기압", "bar", 2), TItem("tp_f_goal", WHEEL, "앞 권장 공기압", "bar", 2), TItem("tp_r_goal", WHEEL, "뒤 권장 공기압", "bar", 2), TItem("tp_warn", WHEEL, "공기압 경고"),
        TItem("brk_fl", WHEEL, "앞 왼쪽 디스크", "℃", 0, "차가 계산한 값"), TItem("brk_fr", WHEEL, "앞 오른쪽 디스크", "℃", 0, "차가 계산한 값"), TItem("brk_rl", WHEEL, "뒤 왼쪽 디스크", "℃", 0, "차가 계산한 값"), TItem("brk_rr", WHEEL, "뒤 오른쪽 디스크", "℃", 0, "차가 계산한 값"), TItem("brk_fluid", WHEEL, "브레이크액"), TItem("washer", WHEEL, "워셔액"),

        TItem("gear", DRIVE, "기어"), TItem("speed", DRIVE, "속도", "km/h", 0), TItem("power", DRIVE, "모터 출력", "kW", 0), TItem("pedal", DRIVE, "가속 페달", "%", 0), TItem("odo", DRIVE, "누적 거리", "km", 0),

        TItem("asleep", BODY, "차 상태"), TItem("locked", BODY, "잠금"), TItem("open", BODY, "열린 곳"), TItem("sentry", BODY, "감시 모드"),
        TItem("vin", CAR, "차대번호"), TItem("update", CAR, "소프트웨어 업데이트"), TItem("sources", CAR, "읽은 길"),
    )
    val BY = ALL.associateBy { it.key }
    /** 고장 갈래가 속한 묶음. 값이 없는 경고와 상태 표시도 그 묶음을 물을 때 같이 나오게 해요 */
    val PLACE = mapOf("hvbat" to BATTERY, "hviso" to BATTERY, "hvrelay" to BATTERY, "ldc" to LOW, "charge" to CHARGE, "hvcoolf" to HEAT, "ecpump" to HEAT, "ecomp" to HEAT, "motorinv" to MOTOR, "tlow" to WHEEL)
}

/** 차가 보낸 답을 이름표가 붙은 값으로. 칸 번호와 단위는 공식 vehicle.proto 를 따라요(거리는 마일이라 km 로 바꿔요) */
object TeslaDecode {
    private const val MILE = 1.609344
    fun state(d: Pb, now: Long = System.currentTimeMillis()): Map<String, TVal> {
        val o = LinkedHashMap<String, TVal>()
        fun n(k: String, v: Number?, f: Double = 1.0) { if (v != null) o[k] = TVal(v.toDouble() * f, at = now, ble = true) }
        fun t(k: String, s: String?) { if (!s.isNullOrBlank()) o[k] = TVal(s = s, at = now, ble = true) }
        d.msg(TeslaState.CHARGE.box)?.let { c ->
            t("chg", CHARGING[c.msg(1)?.which()]); n("chg_limit", c.int(104)); n("range", c.float(111), MILE); n("range_est", c.float(112), MILE); n("soc", c.int(114)); n("soc_use", c.int(115)); n("chg_added", c.float(116))
            val on = c.msg(1)?.which() in setOf(4, 5, 8)
            if (on) { n("chg_v", c.int(119)); n("chg_a", c.int(121)); n("chg_kw", c.int(122)); n("chg_left", c.int(142) ?: c.int(123)); n("chg_phase", c.int(134)?.let { if (it == 2) 3 else it }) }   // 삼상은 2 로 와요
            n("chg_pilot", c.int(120)); t("chg_door", c.bool(127)?.let { if (it) "열림" else "닫힘" }); t("chg_latch", LATCH[c.msg(35)?.which()]); t("chg_cable", CABLE[c.msg(28)?.which()]); t("chg_why", LIMIT[c.int(157)])
            if (c.bool(110) == true) t("chg_grid", FAST[c.msg(2)?.which()] ?: "급속")
        }
        d.msg(TeslaState.CLIMATE.box)?.let { c ->
            n("inside", c.float(101)); n("outside", c.float(102)); t("climate", c.bool(110)?.let { if (it) "켜짐" else "꺼짐" })
            t("bat_heater", c.bool(122)?.let { if (c.bool(123) == true) "힘이 모자라 못 켬" else if (it) "켜짐" else "꺼짐" })
        }
        d.msg(TeslaState.DRIVE.box)?.let { c -> t("gear", GEAR[c.msg(1)?.which()]); n("speed", c.float(106) ?: c.int(102), MILE); n("power", c.int(103)); n("odo", c.int(105), MILE / 100) }
        d.msg(TeslaState.CLOSURES.box)?.let { c ->
            t("locked", c.bool(113)?.let { if (it) "잠김" else "열림" }); val open = OPEN.filter { (k, _) -> c.bool(k) == true }.map { it.second }
            if (OPEN.any { c.has(it.first) }) t("open", open.joinToString(", ").ifEmpty { "없음" })
            t("sentry", when (c.msg(19)?.which()) { null -> null; 1 -> "꺼짐"; else -> "켜짐" })
        }
        d.msg(TeslaState.TIRES.box)?.let { c ->
            n("tp_fl", c.float(2)); n("tp_fr", c.float(3)); n("tp_rl", c.float(4)); n("tp_rr", c.float(5)); n("tp_f_goal", c.float(18)); n("tp_r_goal", c.float(19))
            val hard = WHEELS.filterIndexed { i, _ -> c.bool(10 + i) == true }; val soft = WHEELS.filterIndexed { i, _ -> c.bool(14 + i) == true }
            if ((10..17).any { c.has(it) }) t("tp_warn", if (hard.isNotEmpty()) "많이 낮음: " + hard.joinToString(", ") else if (soft.isNotEmpty()) "낮음: " + soft.joinToString(", ") else "없음")
        }
        d.msg(TeslaState.SOFTWARE.box)?.let { c -> val v = c.str(107)?.takeIf { it.isNotBlank() }; t("update", when (c.msg(1)?.which()) { 2 -> "설치 중"; 3 -> "설치 예약됨"; 4 -> "설치할 수 있음"; 5 -> "와이파이를 기다림"; 6 -> "내려받는 중"; else -> if (v != null) "대기" else "없음" } + (v?.let { " ($it)" } ?: "")) }
        return o
    }

    /** 잠금 쪽(VCSEC)이 알려 주는 것. 차가 자고 있어도 읽혀요 */
    fun body(b: Pb, now: Long = System.currentTimeMillis()): Map<String, TVal> {
        val o = LinkedHashMap<String, TVal>(); fun t(k: String, s: String?) { if (s != null) o[k] = TVal(s = s, at = now, ble = true) }
        t("asleep", when (b.int(3)) { 1 -> "깨어 있음"; 2 -> "잠듦"; else -> null })
        t("locked", when (b.int(2) ?: 0) { 0 -> "열림"; 1, 2 -> "잠김"; else -> "일부 열림" })
        val c = b.msg(1); t("open", DOORS.filter { (k, _) -> (c?.int(k) ?: 0) != 0 }.joinToString(", ") { (k, n) -> if (c?.int(k) == 4) "$n(걸쇠가 안 풀림)" else n }.ifEmpty { "없음" })
        return o
    }

    private val CHARGING = mapOf(2 to "연결 안 됨", 3 to "전기가 안 들어옴", 4 to "시작하는 중", 5 to "충전 중", 6 to "다 됨", 7 to "멈춤", 8 to "충전 중(용량 보정)")
    private val LATCH = mapOf(2 to "풀림", 3 to "잠김", 4 to "막힘"); private val CABLE = mapOf(2 to "IEC(콤보)", 3 to "SAE", 4 to "GB AC", 5 to "GB DC")
    private val LIMIT = mapOf(2 to "충전기가 주는 만큼만", 3 to "배터리가 차가워서", 4 to "거의 다 차서", 5 to "실내 냉난방 때문에")
    private val FAST = mapOf(2 to "슈퍼차저", 3 to "차데모", 4 to "GB", 6 to "콤보 급속", 9 to "테슬라 급속")
    private val GEAR = mapOf(2 to "P", 3 to "R", 4 to "N", 5 to "D"); private val WHEELS = listOf("앞 왼쪽", "앞 오른쪽", "뒤 왼쪽", "뒤 오른쪽")
    private val OPEN = listOf(101 to "운전석 문", 103 to "조수석 문", 102 to "뒤 왼쪽 문", 104 to "뒤 오른쪽 문", 105 to "앞 트렁크", 106 to "뒤 트렁크", 107 to "운전석 창문", 108 to "조수석 창문", 109 to "뒤 왼쪽 창문", 110 to "뒤 오른쪽 창문")
    private val DOORS = listOf(1 to "운전석 문", 2 to "조수석 문", 3 to "뒤 왼쪽 문", 4 to "뒤 오른쪽 문", 5 to "뒤 트렁크", 6 to "앞 트렁크", 7 to "충전구")
}
