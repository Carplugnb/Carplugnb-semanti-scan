package dev.semanti.scan.core.tesla

import dev.semanti.scan.core.diag.CodeFact
import dev.semanti.scan.core.diag.Ev
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.ScanReport
import dev.semanti.scan.core.obd.SystemResult
import kotlin.math.abs

/** 값으로 본 판정 한 줄. level 은 경고 번호와 같아요: 0 정상·알림 · 1 점검 · 2 수리 · 3 위험 */
data class TFind(val level: Int, val title: String, val detail: String, /** 이어지는 고장 갈래 */ val family: String? = null, /** 원인마다 의심을 키우거나 줄이는 정도 */ val w: Map<String, Double> = emptyMap(), /** 까닭이 된 값(여럿이면 쉼표). 화면은 이 값 옆에만 표시를 붙여요 */ val key: String = "") {
    val keys get() = key.split(',').filter { it.isNotEmpty() }
    /** 이 판정이 속한 값 묶음 */
    val groups get() = (keys.mapNotNull { TeslaItems.BY[it]?.group } + listOfNotNull(TeslaItems.PLACE[family])).toSet()
}

/**
 * 테슬라에서 읽은 값을 사람이 보는 순서로 판정해요. 숫자 하나로 단정하지 않게, 재는 조건(전류·충전량·온도)이 맞을 때만 말해요.
 * 기준은 일반적인 배터리·전기차 정비 지식이에요. 제조사 규정값이 따로 있으면 그쪽이 먼저예요.
 */
object TeslaCheck {
    private fun f0(v: Double) = "%,.0f".format(v); private fun f1(v: Double) = "%.1f".format(v); private fun f2(v: Double) = "%.2f".format(v)
    private fun w(vararg p: Pair<String, Double>) = mapOf(*p)
    /** 인산철(LFP) 배터리인지. 셀 전압이 낮고 평평해서 보는 기준이 달라요 */
    fun lfp(s: TeslaSnap): Boolean? { val hi = s.v("cell_max") ?: return null; val lo = s.v("cell_min") ?: return null; val soc = s.v("soc") ?: return null
        return if (hi > 3.72) false else if (soc in 25.0..92.0 && hi < 3.42 && lo > 3.05) true else if (soc >= 45 && hi > 3.5) false else null }
    /** 저전압 배터리가 리튬(15~16V)인지 */
    fun lithium12(s: TeslaSnap): Boolean = (s.v("lv_goal") ?: 0.0) > 14.95 || (s.v("dcdc_v") ?: 0.0) > 15.0 || (s.v("lv_v") ?: 0.0) > 15.0

    /** 값마다 그 값을 까닭으로 든 판정(겹치면 더 심한 쪽) */
    fun byValue(l: List<TFind>): Map<String, TFind> = l.flatMap { f -> f.keys.map { it to f } }.groupBy({ it.first }, { it.second }).mapValues { (_, x) -> x.maxBy { it.level } }

    fun look(s: TeslaSnap): List<TFind> {
        val o = mutableListOf<TFind>(); val a = s.v("pack_a"); val soc = s.v("soc"); val moving = (s.v("speed") ?: 0.0) > 2; val lfp = lfp(s) == true
        // 셀 전압 차이: 전류가 흐르면 셀마다 재는 순간이 달라서 커 보여요
        s.v("cell_diff")?.let { d ->
            val no = s.v("cell_min_no")?.let { " · 가장 낮은 셀 ${f0(it)}번" } ?: ""
            if (abs(a ?: 0.0) > 20 || moving) { if (d > 25) o += TFind(0, "셀 전압 차이 ${f0(d)} mV", "전류가 흐르는 중이라 커 보일 수 있어요. 세워 두고 다시 재요", key = "cell_diff") }
            else if (lfp && soc != null && (soc > 95 || soc < 12)) o += TFind(0, "셀 전압 차이 ${f0(d)} mV", "인산철 배터리는 가득 찼거나 거의 비었을 때 차이가 커요. 충전량 30~80%에서 다시 재요", key = "cell_diff")
            else { val k = if (lfp) 0.5 else 1.0; when {
                d > 80 * k -> o += TFind(3, "셀 전압이 많이 벌어짐 ${f0(d)} mV", "보통 ${f0(20 * k)} mV 안쪽이에요$no. 다시 재도 같은 셀이면 그 모듈을 점검해요", "hvbat", w("hvcell" to 2.6, "_wire" to 0.3, "hvcool" to -0.6), "cell_diff")
                d > 40 * k -> o += TFind(2, "셀 전압이 벌어짐 ${f0(d)} mV", "보통 ${f0(20 * k)} mV 안쪽이에요$no. 완전히 충전하고 몇 시간 둔 뒤 다시 재요", "hvbat", w("hvcell" to 1.8, "_wire" to 0.2, "hvcool" to -0.4), "cell_diff")
                d > 20 * k -> o += TFind(1, "셀 전압 차이가 조금 큼 ${f0(d)} mV", "보통 ${f0(20 * k)} mV 안쪽이에요$no. 급속 충전 직후에는 커져요. 몇 시간 뒤 다시 재요", "hvbat", w("hvcell" to 0.6), "cell_diff")
                else -> o += TFind(0, "셀 전압이 고름 ${f0(d)} mV", "가장 높은 셀과 낮은 셀의 차이예요", null, w("hvcell" to -1.6, "_wire@hvbat" to -0.3), "cell_diff") } }
        }
        s.v("soh")?.let { h -> val t = "지금 ${s.v("full_kwh")?.let { f1(it) }} kWh ÷ 새 차 ${s.v("new_kwh")?.let { f1(it) }} kWh"
            o += when { h < 70 -> TFind(2, "배터리 건강 ${f1(h)}%", "$t. 보증 기준(보통 70%) 아래예요. 보증 기간과 주행거리를 먼저 확인해요", "hvbat", w("hvcell" to 1.4), "soh")
                h < 82 -> TFind(1, "배터리 건강 ${f1(h)}%", "$t. 많이 쓴 차예요. 100%까지 충전하면 계산이 조금 달라질 수 있어요", null, w("hvcell" to 0.3), "soh")
                else -> TFind(0, "배터리 건강 ${f1(h)}%", t, null, w("hvcell" to -0.6), "soh") } }
        s.v("iso")?.let { r -> o += when {
            r < 200 -> TFind(3, "절연 저항이 너무 낮음 ${f0(r)} kΩ", "감전 위험이 있어요. 충전하지 말고 고전압 자격이 있는 곳에서 배터리·압축기·히터·모터를 나눠 재요", "hviso", w("hviso" to 1.8, "hvcell" to 0.4), "iso")
            r < 500 -> TFind(2, "절연 저항이 낮음 ${f0(r)} kΩ", "비 온 뒤나 냉각수가 샌 뒤에 떨어져요. 마른 뒤 다시 재고, 그대로면 나눠 재요", "hviso", w("hviso" to 1.2), "iso")
            r < 1000 -> TFind(1, "절연 저항이 조금 낮음 ${f0(r)} kΩ", "다시 켜서 재고 전에 잰 값과 견줘요", "hviso", w("hviso" to 0.5), "iso")
            else -> TFind(0, "절연이 좋음 ${f0(r)} kΩ", "고전압이 차체로 새지 않아요", null, w("hviso" to -1.8), "iso") } }
        when (s.s("contactor")) { "붙음(용착)" -> o += TFind(3, "고전압 릴레이가 붙음", "전원을 꺼도 고전압이 남아요. 주황색 배선을 만지지 마세요", "hvrelay", w("hvcont" to 2.6), "contactor"); "막힘" -> o += TFind(2, "고전압 릴레이 연결이 막힘", "절연·인터락·충돌 신호 경고가 같이 있는지 봐요", "hvrelay", w("hvil" to 0.8, "hvcont" to 0.4, "_power" to 0.4), "contactor") }
        if ("weld" in s.flags && o.none { it.key == "contactor" }) o += TFind(3, "고전압 릴레이 한쪽이 붙음", "전원을 꺼도 고전압이 남을 수 있어요", "hvrelay", w("hvcont" to 2.4), "contactor")
        s.s("hvil")?.let { if (it == "정상") o += TFind(0, "고전압 커넥터 고리 정상", "커넥터가 모두 끝까지 꽂혀 있어요", null, w("hvil" to -2.2), "hvil") else o += TFind(3, "고전압 커넥터 고리: $it", "주황색 커넥터와 서비스 고리를 확인해요. 분리는 교육받은 정비사만 해요", "hvrelay", w("hvil" to 2.6, "hvcont" to -0.6), "hvil") }
        if (s.s("bms") == "고장") o += TFind(2, "배터리 제어기가 고장 상태", "경고 탭에서 BMS 번호를 확인해요", "hvbat", emptyMap(), "bms")
        val hot = s.v("bat_max"); val cold = s.v("bat_min"); val fastCharge = s.v("dc_v") != null
        if (hot != null && cold != null) { val gap = hot - cold
            if (hot > 58) o += TFind(3, "배터리가 뜨거움 ${f1(hot)}℃", "충전과 주행을 멈추고 식혀요. 냉각수 흐름을 확인해요", "hvcoolf", w("hvcool" to 1.6, "coolow" to 0.6, "_act" to 0.6), "bat_max")
            else if (hot > 52 && !fastCharge) o += TFind(1, "배터리 온도가 높음 ${f1(hot)}℃", "급속 충전이나 고속 주행 직후가 아니면 냉각을 확인해요", "hvcoolf", w("hvcool" to 0.8, "_act" to 0.4), "bat_max")
            if (gap > 12 && !fastCharge && abs(a ?: 0.0) < 60) o += TFind(1, "배터리 안 온도 차이 ${f1(gap)}℃", "보통 몇 도 안쪽이에요. 냉각수가 고르게 안 돌면 벌어져요", "hvcoolf", w("hvcool" to 0.7, "_act" to 0.4, "_sensor" to 0.4), "bat_min") }

        // 저전압(12V 또는 16V)
        val li = lithium12(s); val lv = s.v("lv_v") ?: s.v("dcdc_v"); val up = s.s("dcdc")?.startsWith("작동") == true || s.s("contactor") == "닫힘"
        if (s.s("dcdc") in setOf("고장", "오류")) o += TFind(3, "DC-DC ${s.s("dcdc")}", "저전압 배터리로만 버티는 중이라 곧 멈출 수 있어요", "ldc", w("hvsupply" to 2.2), "dcdc")
        if (lv != null) { val low = if (li) 13.0 else if (up) 12.8 else 11.9; val floor = if (li) 12.0 else 11.6; val kind = if (li) "리튬(정상 15~16V)" else "납산(충전 중 13V 이상)"; val from = if (s.v("lv_v") != null) "lv_v" else "dcdc_v"
            o += when { lv < floor -> TFind(3, "저전압이 너무 낮음 ${f2(lv)} V", "$kind. 문이 안 열리거나 멈출 수 있어요. 먼저 충전하고 배터리를 시험해요", "ldc", w("batt" to 1.0, "hvsupply" to 0.8, "ground" to 0.3), from)
                lv < low -> TFind(2, "저전압이 낮음 ${f2(lv)} V", "$kind. DC-DC 가 켜졌는데도 낮으면 출력과 단자를 재요", "ldc", w("hvsupply" to 1.0, "batt" to 0.7, "ground" to 0.4), from)
                else -> TFind(0, "저전압 ${f2(lv)} V", kind, null, if (up) w("hvsupply" to -1.6, "lowv" to -0.8) else w("batt" to -0.4), from) } }
        val dv = s.v("dcdc_v"); val bv = s.v("lv_v"); if (dv != null && bv != null && up && dv - bv > 0.6 && (s.v("dcdc_a") ?: 0.0) > 5) o += TFind(1, "DC-DC 와 배터리 전압이 ${f2(dv - bv)} V 다름", "배터리 단자와 접지, 굵은 선의 접촉을 봐요", "ldc", w("ground" to 1.4, "_wire" to 0.8), "dcdc_v")
        if ("lv_reverse" in s.flags) o += TFind(3, "저전압 배터리 극이 바뀜", "바로 떼고 바르게 연결해요. 제어기 전원 회로도 확인해요", "ldc", w("batt" to 0.5), "lv_reverse")
        if ("lv_off" in s.flags) o += TFind(3, "저전압 배터리가 떨어짐", "단자가 끝까지 조여졌는지 봐요", "ldc", w("ground" to 1.8, "batt" to 0.6), "lv_off")
        if ("lv_short" in s.flags) o += TFind(2, "저전압 배터리 셀 합선 의심", "차가 자가 시험에서 합선 셀을 센 적이 있어요. 배터리를 시험하고 바꿔요", "ldc", w("batt" to 2.2, "hvsupply" to -0.8), "lv_short")
        if ("lv_sensor" in s.flags) o += TFind(1, "저전압 배터리 센서 이상", "음극 단자의 센서 커넥터를 봐요", "ldc", w("_wire" to 0.6), "lv_sensor")

        // 냉각
        if (s.s("cool_level") == "모자람") o += TFind(2, "냉각수가 모자람", "새는 곳을 찾고 규격 냉각수를 채운 뒤 공기를 빼요. 배터리 안쪽 누수면 절연도 떨어져요", "hvcoolf", w("coolow" to 2.4, "hvcool" to 2.6, "_wire" to -0.8, "_act" to -0.6), "cool_level")
        for ((k, n) in listOf("bat" to "배터리", "pt" to "모터")) { val now = s.v("flow_$k"); val goal = s.v("flow_${k}_goal")
            if (now != null && goal != null && goal >= 4) o += if (now < goal * 0.6) TFind(2, "$n 쪽 냉각수 흐름이 모자람", "목표 ${f1(goal)} L/분인데 ${f1(now)} L/분이에요. 냉각수 양, 공기, 펌프 순서로 봐요", "ecpump", w("_act" to 1.2, "coolow" to 0.8, "hvcool" to 0.8, "_wire" to 0.3), "flow_$k") else TFind(0, "$n 쪽 냉각수가 잘 돎", "${f1(now)} / 목표 ${f1(goal)} L/분", null, w("_act@ecpump" to -1.4, "_act@hvcoolf" to -1.2, "hvcool" to -0.8, "coolow" to -0.6), "flow_$k") }
        if (s.s("radiator") == "열을 못 식힘") o += TFind(1, "라디에이터가 열을 못 식힘", "앞쪽 셔터, 팬, 먼지 막힘을 봐요", "hvcoolf", w("_act" to 0.8, "hvcool" to 0.6), "radiator")
        if (s.s("comp") == "고장") o += TFind(2, "에어컨 압축기 고장", "이 차는 압축기로 배터리도 식혀요. 급속 충전도 느려질 수 있어요", "ecomp", w("accomp" to 1.8), "comp")
        for ((k, n) in listOf("r" to "뒤", "f" to "앞")) { val m = maxOf(s.v("${k}_stator_pct") ?: 0.0, s.v("${k}_inv_pct") ?: 0.0); if (m >= 95) o += TFind(1, "$n 모터가 온도 때문에 출력을 줄임", "온도 여유를 ${f0(m)}% 썼어요. 오래 세게 달린 뒤가 아니면 냉각을 봐요", "hvcoolf", w("hvcool" to 0.8, "_act" to 0.6), if (m == s.v("${k}_stator_pct")) "${k}_stator_pct" else "${k}_inv_pct") }
        if ("drive_fault" in s.flags) o += TFind(2, "구동 제어기가 고장 상태", "경고 탭에서 DI 번호를 확인해요", "motorinv")

        // 충전
        if (s.s("chg_unit") == "고장") o += TFind(2, "차 안 충전기 고장", "완속만 안 되고 급속은 되면 차 안 충전기 쪽이에요", "charge", w("obc" to 1.8, "evse" to -0.8), "chg_unit")
        if (s.s("chg_latch") == "막힘") o += TFind(1, "충전구 걸쇠가 막힘", "이물과 얼음을 보고 끝까지 다시 꽂아요", "charge", w("_act" to 1.2, "evse" to 0.4), "chg_latch")
        if (s.s("chg") == "전기가 안 들어옴") o += TFind(1, "꽂혔는데 전기가 안 들어옴", "차단기와 충전기를 먼저 보고 다른 충전기로 시험해요", "charge", w("evse" to 1.6, "obc" to -0.4), "chg")
        s.v("line_v")?.let { v -> if ((s.v("line_a") ?: 0.0) > 5 && v in 100.0..197.0) o += TFind(1, "들어오는 전압이 낮음 ${f0(v)} V", "220V 는 198V 아래로 떨어지면 안 돼요. 콘센트와 배선 접촉을 봐요", "charge", w("evse" to 1.4, "obc" to -0.6), "line_v") }

        // 타이어·브레이크액
        val tires = listOf("fl" to "앞 왼쪽", "fr" to "앞 오른쪽", "rl" to "뒤 왼쪽", "rr" to "뒤 오른쪽").filter { (k, _) -> s.v("tp_$k") != null }
        fun part(k: String) = s.v("tp_$k")!! / (s.v(if (k[0] == 'f') "tp_f_goal" else "tp_r_goal") ?: 2.9)
        fun tire(level: Int, title: String, l: List<Pair<String, String>>, todo: String) { if (l.isNotEmpty()) o += TFind(level, title, l.joinToString(", ") { (k, n) -> "$n ${f2(s.v("tp_$k")!!)} bar" } + ". $todo", key = l.joinToString(",") { (k, _) -> "tp_$k" }) }
        tire(2, "공기압이 많이 낮음", tires.filter { part(it.first) < 0.8 }, "못 박힘과 밸브를 봐요"); tire(1, "공기압이 낮음", tires.filter { part(it.first).let { p -> p >= 0.8 && p < 0.9 } }, "식었을 때 문 안쪽 표의 값으로 맞춰요")
        if (s.s("brk_fluid") == "모자람") o += TFind(2, "브레이크액이 모자람", "패드가 닳았는지, 새는 곳이 있는지 봐요", key = "brk_fluid")
        if (s.s("washer") == "모자람") o += TFind(0, "워셔액이 모자람", "채워 주세요", key = "washer")
        val use = s.v("soc_use"); if (soc != null && use != null && soc - use >= 5) o += TFind(0, "추워서 쓸 수 있는 양이 줄어 있음", "충전량 ${f0(soc)}% 가운데 ${f0(use)}%만 쓸 수 있어요. 배터리가 데워지면 돌아와요", key = "soc_use")
        return o.sortedByDescending { it.level }
    }

    /** 이 문제와 상관있는 판정을 진단의 근거로. 멀쩡하다는 것도 근거예요(의심을 줄여요) */
    fun evidence(s: TeslaSnap): List<Ev> = look(s).filter { it.w.isNotEmpty() }.map { x -> Ev(if (x.level == 0) "${x.title} — ${x.detail}" else "${x.title}: ${x.detail}", scope(x)) }
    /** 배선·센서처럼 묶음마다 따로 있는 원인은 그 판정이 말하는 묶음에만 걸어요(셀 차이가 저전압 배선을 의심하게 만들면 안 돼요) */
    private fun scope(x: TFind): Map<String, Double> = buildMap { x.w.forEach { (k, v) -> if (!k.startsWith("_") || '@' in k) put(k, v) else (if (x.family in COOL) COOL else listOfNotNull(x.family)).forEach { put("$k@$it", v) } } }
    private val COOL = listOf("hvcoolf", "ecpump")

    /** 앱이 이미 재서 사람이 또 할 필요가 없는 시험 */
    fun known(testId: String, s: TeslaSnap): Boolean = when (testId) { "hv_cells" -> s.v("cell_diff") != null; "hv_cool" -> s.v("flow_bat") != null && s.v("bat_max") != null; "hv_bus" -> s.s("contactor") != null; "ldc_out", "charge_load" -> s.v("dcdc_v") != null; /* 이 앱은 테슬라 경고를 지울 수 없어요 */ "clear_back", "charge_clear" -> true; /* 위험한 것이 떠 있으면 충전해 보라고 하지 않아요 */ "hv_balance" -> s.alerts.any { it.level == 3 } || look(s).any { it.level == 3 }; else -> false }

    /** 진단에 넣을 고장코드. 알림(0)은 빼고, 점검(1)는 지금 고장으로 치지 않아요 */
    fun codes(s: TeslaSnap): List<CodeFact> = s.alerts.filter { it.level >= 2 || it.level == 1 && it.family != null }.map { CodeFact(it.code, it.code, if (it.level >= 2) "현재" else "기록", it.module, it.unit, it.text) }
    /** 코드가 없어도 값만으로 살펴볼 고장 갈래 */
    fun families(s: TeslaSnap): Set<String> = look(s).filter { it.level >= 2 }.mapNotNull { it.family }.toSet()

    /** 다른 화면(검색 결과·보고서·기록·AI)이 그대로 쓰게 일반 차의 검색 결과 모양으로 */
    fun report(s: TeslaSnap, startedAt: Long, seconds: Double, stopped: Boolean = false): ScanReport {
        val by = s.alerts.groupBy { it.module }
        val systems = TeslaAlerts.UNITS.filterKeys { it in s.heard }.map { (m, name) ->
            val on = by[m].orEmpty(); val bad = on.filter { it.level >= 1 }
            SystemResult(m, name, if (bad.any { it.level >= 2 }) SystemResult.State.FAULT else SystemResult.State.OK, PROTOCOL, bad.map { dtc(it) }, on.filter { it.level == 0 }.takeIf { it.isNotEmpty() }?.let { "알림 ${it.size}개: " + it.take(3).joinToString(", ") { a -> a.text } })
        }
        // 못 들은 곳을 빼고 보여 주면 멀쩡한 것처럼 보여요
        val quiet = if (stopped) emptyList() else unheard(s).map { SystemResult(it, TeslaAlerts.UNITS.getValue(it), SystemResult.State.ERROR, PROTOCOL, emptyList(), "경고 신호를 못 들었어요. 차를 깨우고 다시 들어 봐요") } +
            otherLine(s).map { SystemResult(it, names(listOf(it)), SystemResult.State.NO_RESPONSE, PROTOCOL, emptyList(), OTHER_LINE) }
        return ScanReport(startedAt, seconds, s.s("vin"), PROTOCOL, emptyList(), emptyList(), systems + quiet, stopped)
    }
    /** 진단 기록과 리포트에 같이 남길 점검 결과(배터리 건강, 셀 차이, 절연 …) */
    fun brief(s: TeslaSnap): List<Map<String, Any?>> = look(s).map { mapOf("level" to if (it.level == 0) "정상" else TeslaAlerts.LEVELS[it.level], "title" to it.title, "detail" to it.detail) }
    /** 상태 바이트: 지금 떠 있으면 01, 점검 수준이면 대기(04) */
    fun dtc(a: TAlert) = Dtc(a.code, status = if (a.level >= 2) 0x01 else 0x04, kind = Dtc.Kind.UDS, ecu = a.module)
    const val PROTOCOL = "테슬라 통신 듣기"
    private val CODE = Regex("^([A-Z0-9]+)_A(\\d{3})$", RegexOption.IGNORE_CASE)
    /** "BMS_a035" → 경고. 다른 고장코드면 null */
    fun alertOf(code: String): TAlert? = CODE.find(code.trim())?.let { m -> val u = m.groupValues[1].uppercase(); if (u in TeslaAlerts.UNITS) TAlert(u, m.groupValues[2].toInt()) else null }

    /** AI 도구용 */
    fun toMap(s: TeslaSnap): Map<String, Any?> = linkedMapOf("connection" to listOfNotNull(if (s.values.values.any { it.ble }) "bluetooth" else null, if (s.wired) "adapter cable (${s.body!!.label})" else null).joinToString(" + "),
        "values" to s.values.mapNotNull { (k, v) -> TeslaItems.BY[k]?.let { "${it.group} · ${it.name}" to it.text(v) } }.toMap(),
        "cells" to s.cells.takeIf { it.isNotEmpty() }?.let { c -> mapOf("count" to c.size, "lowest" to c.withIndex().sortedBy { it.value }.take(5).map { "${it.index + 1}번 %.3fV".format(it.value) }, "highest" to c.withIndex().sortedByDescending { it.value }.take(3).map { "${it.index + 1}번 %.3fV".format(it.value) }) },
        "findings" to look(s).map { "[${if (it.level == 0) "정상" else TeslaAlerts.LEVELS[it.level]}] ${it.title}: ${it.detail}" },
        "alerts" to s.alerts.map { "[${TeslaAlerts.LEVELS[it.level]}] ${it.unit} · ${it.line}" }, "alertsNotHeard" to if (s.alertsAt == 0L) "경고는 아직 안 들었어요" else unheard(s).map { TeslaAlerts.UNITS[it] }, "alertsOnAnotherBus" to otherLine(s).map { TeslaAlerts.UNITS[it] })
    /** 이 통신선에서 들려야 하는데 아직 못 들은 제어기 */
    fun unheard(s: TeslaSnap): List<String> = if (s.alertsAt == 0L || s.body == TeslaCan.Body.SX) emptyList() else listOf("BMS", "CP", "PCS", "VCFRONT", "DI").filter { it !in s.heard }
    /** 다른 통신선에 있어서 이 케이블로는 안 들리는 제어기 */
    fun otherLine(s: TeslaSnap): List<String> = if (s.alertsAt == 0L || s.body == TeslaCan.Body.SX) emptyList() else TeslaAlerts.CHASSIS.filter { it !in s.heard }
    fun names(units: List<String>) = units.joinToString(", ") { TeslaAlerts.UNITS.getValue(it).removeSuffix(" 2") }
    const val OTHER_LINE = "다른 통신선에 있는 제어기예요. 경고는 차 화면의 서비스 모드에서 봐요"
}
