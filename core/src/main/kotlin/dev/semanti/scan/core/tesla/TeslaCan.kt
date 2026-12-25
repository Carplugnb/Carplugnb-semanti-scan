package dev.semanti.scan.core.tesla

import java.util.TreeMap
import kotlin.math.abs

/** 통신선에서 들은 한 줄(CAN 프레임). 비트는 첫 바이트의 낮은 쪽부터 세요 */
class TFrame(val id: Int, private val d: ByteArray) {
    val size get() = d.size
    private val w: Long = (0 until minOf(8, d.size)).fold(0L) { a, i -> a or ((d[i].toLong() and 0xFF) shl (8 * i)) }
    fun b(i: Int) = if (i < d.size) d[i].toInt() and 0xFF else 0
    fun u(start: Int, len: Int): Long = (w ushr start) and ((1L shl len) - 1)
    fun s(start: Int, len: Int): Long { val v = u(start, len); return if ((v ushr (len - 1)) and 1L == 1L) v - (1L shl len) else v }
    fun on(bit: Int) = u(bit, 1) == 1L
    companion object {
        /** 어댑터가 찍은 한 줄("13200A5…") → 프레임. 잘린 줄은 버려요 */
        fun parse(line: String): TFrame? {
            val l = line.trim().replace(" ", ""); if (l.length < 5 || l.length > 19 || l.length % 2 == 0 || !l.all { it in '0'..'9' || it in 'A'..'F' || it in 'a'..'f' }) return null
            return TFrame(l.substring(0, 3).toInt(16), ByteArray((l.length - 3) / 2) { l.substring(3 + it * 2, 5 + it * 2).toInt(16).toByte() })
        }
    }
}

/** 듣는 신호 하나. need = 다 들었다고 보는 쪽 번호들(번갈아 나오는 신호), wait = 이만큼 안 오면 이 차에 없다고 봐요(밀리초) */
class TSrc(val id: Int, val groups: Set<String>, val wait: Int = 1500, val need: Set<Int> = setOf(0), /** 들은 쪽 번호. 뜻이 안 통하는 줄이면 null, 한 번에 다 들었으면 [TeslaCan.DONE] */ val read: TeslaCan.(TFrame) -> Int?)

/**
 * 테슬라 차 안 통신을 듣고 값으로 바꾸기. 차에 아무것도 보내지 않아요(읽기만).
 *
 * 모델 3·Y 신호의 자리와 배율은 공개 자료 model3dbc(Josh Wardell, MIT)를 바탕으로 했고, 그 뒤에 바뀐 자리는 여러 공개 도구가 똑같이 적은 것만 넣었어요.
 * 모델 S·X(2012~2020)는 실제 주행 기록에서 앞뒤가 맞는지 확인했어요. 테슬라가 공식으로 알려 준 표가 아니라서, 값마다 말이 되는 범위를 정해 두고 벗어나면 버려요.
 */
class TeslaCan(private val clock: () -> Long = System::currentTimeMillis) {
    enum class Body(val label: String) { M3("모델 3·Y 방식"), SX("모델 S·X(2012~2020) 방식") }
    var body: Body? = null
    val values = LinkedHashMap<String, TVal>()
    /** 셀 묶음 전압(0부터) */
    val cells = TreeMap<Int, Double>()
    /** 배터리 안 온도 센서(모델 S·X) */
    val cellTemps = TreeMap<Int, Double>()
    /** 떠 있는 표시들(저전압 배터리 분리 등). 이름은 [TeslaCheck] 가 풀어요 */
    val flags = TreeMap<String, Long>()
    /** 신호마다 들은 줄 수와 버린 줄 수 */
    val heard = HashMap<Int, Int>(); val odd = HashMap<Int, Int>()

    internal fun n(k: String, v: Double) { values[k] = TVal(v, at = clock()) }
    internal fun t(k: String, s: String?) { if (s != null) values[k] = TVal(s = s, at = clock()) }
    internal fun flag(k: String, on: Boolean) { if (on) flags[k] = clock() else flags.remove(k) }
    fun v(k: String) = values[k]?.v

    /** 번호마다 줄 길이는 늘 같아요. 어댑터가 글자를 흘려 짧아진 줄은 값이 밀려 있으니 버려요 */
    private val length = HashMap<Int, Int>()
    fun whole(f: TFrame): Boolean { val l = length[f.id] ?: 0; if (f.size > l) length[f.id] = f.size; return f.size >= l }

    /** 한 줄 넣기. 아는 신호이고 말이 되면 쪽 번호를 돌려줘요 */
    fun feed(f: TFrame, src: TSrc): Int? {
        val p = if (whole(f)) src.read(this, f) else null
        if (p == null) odd.merge(f.id, 1, Int::plus) else { heard.merge(f.id, 1, Int::plus); derive() }
        return p
    }

    /** 들은 값에서 셈해 내는 값 */
    private fun derive() {
        val full = v("full_kwh"); val new = v("new_kwh"); if (full != null && new != null && full in new * 0.4..new * 1.08) n("soh", minOf(100.0, full / new * 100))
        val ac = v("kwh_ac"); val dc = v("kwh_dc"); if (ac != null && dc != null && ac + dc > 1) n("fast_share", dc / (ac + dc) * 100)
    }

    private var pageOf = -1; private var wraps = 0
    /** 셀이 빠짐없이 들어왔는지: 번호가 이어지고, 더한 값이 전체 전압과 맞거나 목록이 두 바퀴 돌았을 때 */
    val cellsComplete: Boolean get() {
        if (cells.size < 72 || cells.lastKey() != cells.size - 1) return false
        val sum = cells.values.sum(); val pack = v("pack_v")
        return if (pack != null) abs(sum - pack) < pack * 0.02 else wraps >= 2
    }
    internal fun cellPage(page: Int) { if (page < pageOf) wraps++; pageOf = page
        if (cells.size >= 12) { val hi = cells.maxByOrNull { it.value }!!; val lo = cells.minByOrNull { it.value }!!; if (cellsComplete) { n("cells", cells.size.toDouble()); n("cell_max", hi.value); n("cell_min", lo.value); n("cell_max_no", hi.key + 1.0); n("cell_min_no", lo.key + 1.0); n("cell_diff", (hi.value - lo.value) * 1000) } } }

    // 자리가 바뀐 신호를 가리는 데 쓰는 것들
    internal var energyNew = 0; internal var energyOld = 0; internal var oddRun = 0; internal var evenAt = 0L
    private val vin = HashMap<Int, String>()
    internal fun vinPart(i: Int, s: String) { vin[i] = s; val all = (0..2).joinToString("") { vin[it].orEmpty() }; if (all.length == 17 && all.all { it.isLetterOrDigit() }) t("vin", all) }
    internal fun now() = clock()
    /** 새 차 때 용량. 비워 보낼 때는 0 이나 1023 이에요 */
    internal fun size(raw: Int, ok: Boolean) { if (ok && raw in 400..1022) n("new_kwh", raw * 0.1) }
    /** 0x392 가 이 차에서 배터리 설정인지. 옛 소프트웨어에서는 같은 번호가 조향 경고예요 */
    internal var packConfig = false

    companion object {
        const val DONE = -1
        private const val B = TeslaItems.BATTERY; private const val C = TeslaItems.CHARGE; private const val L = TeslaItems.LOW; private const val H = TeslaItems.HEAT; private const val M = TeslaItems.MOTOR; private const val W = TeslaItems.WHEEL; private const val D = TeslaItems.DRIVE; private const val V = TeslaItems.CAR
        private fun src(id: Int, vararg g: String, wait: Int = 1500, need: Set<Int> = setOf(0), read: TeslaCan.(TFrame) -> Int?) = TSrc(id, g.toSet(), wait, need, read)
        private val CONTACTOR = mapOf(1 to "열림", 2 to "여는 중", 3 to "닫는 중", 4 to "닫힘", 5 to "붙음(용착)", 6 to "막힘")
        private val BMS = mapOf(0 to "대기", 1 to "주행", 2 to "전원 유지", 3 to "충전", 5 to "고장 지우는 중", 6 to "고장", 7 to "릴레이 붙음 검사", 8 to "시험", 10 to "진단")
        private val HVIL = mapOf(1 to "정상", 2 to "감지 회로 이상", 3 to "배터리 안에서 끊김", 4 to "차 쪽에서 끊김", 5 to "배터리 위 덮개가 열림", 6 to "어딘가 끊김", 7 to "차 쪽 회로 이상", 8 to "12V 없음", 9 to "차 쪽이나 덮개에서 끊김")
        private val DCDC = mapOf(0 to "대기", 1 to "12V로 채우는 중", 2 to "시작 준비", 3 to "시작 준비", 4 to "작동 중", 5 to "끄는 중", 6 to "오류")
        private val GEAR = mapOf(1 to "P", 2 to "R", 3 to "N", 4 to "D")
        private val WHEEL = listOf("fl", "fr", "rl", "rr")

        val M3: List<TSrc> = listOf(
            src(0x132, B, wait = 700) { f -> val v = f.u(0, 16) * 0.01; val a = -f.s(16, 16) * 0.1
                if (f.size < 6 || v !in 180.0..480.0 || abs(a) > 2500) null else { n("pack_v", v); n("pack_a", a); n("pack_kw", v * a / 1000); val m = f.u(48, 12); if (f.size == 8 && a < -1 && m in 1..3000) n("chg_left", m.toDouble()); 0 } },
            src(0x292, B) { f -> val x = listOf(f.u(0, 10), f.u(10, 10), f.u(20, 10), f.u(30, 10)).map { it * 0.1 }
                if (f.size < 5 || x.any { it > 100.6 } || x.all { it == 0.0 } || x[0] > x[2] + 0.5) null else { n("soc_min", x[0]); n("soc", x[1]); n("soc_max", x[2]); size(f.u(40, 10).toInt(), f.size >= 7); 0 } },
            src(0x392, B, wait = 2500, need = setOf(1)) { f ->
                if (f.size < 7 || f.b(0) != 1 || f.b(2) + 300 !in 301..700) null else { packConfig = true; size(f.u(40, 10).toInt(), true); 1 } },
            src(0x352, B, wait = 2500, need = setOf(0, 1)) { f -> energy(f) },
            src(0x332, B, wait = 2000, need = setOf(0, 1)) { f -> when (f.u(0, 2).toInt()) {
                0 -> { val hi = f.b(2) * 0.5 - 40; val lo = f.b(3) * 0.5 - 40; if (hi !in -40.0..100.0 || lo !in -40.0..100.0 || lo > hi) null else { n("bat_max", hi); n("bat_min", lo); 0 } }
                1 -> { val hi = f.u(2, 12) * 0.002; val lo = f.u(16, 12) * 0.002; if (hi !in 1.5..4.6 || lo !in 1.0..4.6 || lo > hi) null else { if (!cellsComplete) { n("cell_max", hi); n("cell_min", lo); n("cell_diff", (hi - lo) * 1000); n("cell_max_no", f.u(32, 7) + 1.0); n("cell_min_no", f.u(40, 7) + 1.0) }; 1 } }
                else -> null } },
            src(0x401, B, wait = 6000, need = setOf(-9)) { f -> val p = f.b(0); if (f.size < 8 || p > 40) null else {
                val flag = f.b(1); var ok = 0
                for (i in 0..2) { val x = f.u(16 + 16 * i, 16) * 0.0001; val good = (flag shr (2 * i)) and 3 == 2; if (good && x in 1.0..4.6) { cells[p * 3 + i] = x; ok++ } }
                if (ok == 0) null else { cellPage(p); if (cellsComplete) DONE else p } } },
            src(0x212, B) { f -> val s = f.u(32, 4).toInt(); val k = f.u(8, 3).toInt(); if (f.size < 5 || s > 10 || k > 6) null else { t("contactor", CONTACTOR[k]); t("bms", BMS[s]); val r = f.u(19, 10); if (r in 1..1022) n("iso", r * 10.0); 0 } },
            src(0x20A, B, wait = 2000) { f -> val h = f.u(40, 4).toInt(); if (f.size < 6 || h > 9) null else { t("hvil", HVIL[h]); flag("weld", f.u(8, 4).toInt() in 6..7); 0 } },
            src(0x252, B) { f -> val r = f.u(0, 16) * 0.01; if (f.size < 4 || r > 600) null else { n("regen_max", r); 0 } },
            src(0x2D2, B) { f -> val lo = f.u(0, 16) * 0.01; val hi = f.u(16, 16) * 0.01; if (f.size < 8 || lo !in 150.0..420.0 || hi !in 250.0..500.0) null else { n("chg_a_max", f.u(32, 14) * 0.1); n("dis_a_max", f.u(48, 14) * 0.128); 0 } },
            src(0x3D2, B, wait = 2500) { f -> life(f.u(0, 32) * 0.001, f.u(32, 32) * 0.001) },
            src(0x3F2, B, wait = 3000, need = setOf(0, 1, 2)) { f -> val k = f.u(0, 4).toInt(); val e = f.u(8, 32) * 0.001; if (f.size < 5 || e > 3e6) null else { when (k) { 0 -> n("kwh_ac", e); 1 -> n("kwh_dc", e); 2 -> n("kwh_regen", e) }; k } },
            src(0x2B4, L) { f -> val short = f.size <= 5; val v = if (short) f.u(0, 10) * 0.0390625 else f.u(0, 13) * 0.01; val a = if (short) f.u(24, 12) * 0.1 else f.s(32, 13) * 0.1
                if (f.size < 5 || v !in 5.0..20.0 || abs(a) > 350) null else { n("dcdc_v", v); n("dcdc_a", a); 0 } },
            src(0x224, L) { f -> val s = f.u(6, 4).toInt(); if (f.size < 5 || s > 6) null else { t("dcdc", if (f.on(15)) "고장" else DCDC[s] + if (f.on(28)) "(출력 제한)" else ""); 0 } },
            src(0x261, L, wait = 2500, need = setOf(0, 1, 2)) { f -> if (f.size < 8) null else when (f.u(0, 2).toInt()) {
                0 -> { flag("lv_short", f.u(13, 3) > 0); 0 }
                1 -> { val v = f.u(32, 12) * 0.00544368; if (v !in 4.0..20.0) null else { n("lv_v", v); n("lv_a", f.s(16, 16) * 0.005); flag("lv_sensor", f.on(2)); flag("lv_charger", f.on(44)); flag("lv_need", f.on(45)); flag("lv_reverse", f.on(48)); flag("lv_off", f.on(50)); 1 } }
                2 -> { val c = f.s(16, 16) * 0.01; val g = f.u(32, 10) * 0.01 + 9; if (c in -40.0..100.0) n("lv_temp", c); if (g in 11.0..17.0) n("lv_goal", g); 2 }
                else -> null } },
            src(0x321, H, W, wait = 2000) { f -> if (f.size < 5) null else {
                if (f.u(0, 10) != 1023L) n("cool_bat", f.u(0, 10) * 0.125 - 40); if (f.u(10, 11) in 1..2046) n("cool_pt", f.u(10, 11) * 0.125 - 40); t("cool_level", if (f.on(21)) "정상" else "모자람")
                t("brk_fluid", mapOf(1 to "모자람", 2 to "정상")[f.u(22, 2).toInt()]); t("washer", mapOf(1 to "모자람", 2 to "정상")[f.u(32, 2).toInt()]); if (f.b(3) in 1..254) n("ambient", f.b(3) * 0.5 - 40); 0 } },
            src(0x241, H, wait = 2000) { f -> if (f.size < 6) null else { n("flow_bat", f.u(0, 9) * 0.1); n("flow_bat_goal", f.u(9, 9) * 0.1); n("flow_pt", f.u(22, 9) * 0.1); n("flow_pt_goal", f.u(31, 9) * 0.1); t("radiator", if (f.on(47)) "열을 못 식힘" else "정상"); 0 } },
            src(0x2A4, H, wait = 2000) { f -> val x = (0..4).map { f.s(it * 11, 11) * 0.1 + 40 }.filter { it in -30.0..130.0 }; if (f.size < 7 || x.size < 3) null else { n("pcs_temp", x.max()); 0 } },
            src(0x2A8, H, wait = 2000) { f -> val s = f.u(56, 4).toInt(); if (f.size < 8 || s !in setOf(0, 1, 2, 3, 4, 5)) null else { t("comp", mapOf(0 to "멈춤", 1 to "작동 중", 2 to "기다림", 3 to "고장", 4 to "천천히 시작", 5 to "끄는 중")[s]); n("comp_w", f.u(21, 11) * 10.0); 0 } },
            src(0x315, M) { f -> val t = now(); if (f.u(0, 1) == 0L) { evenAt = t; oddRun = 0 } else oddRun++
                // 새 소프트웨어는 이 번호로 두 가지를 번갈아 보내요. 짝수 줄만 온도예요. 옛 소프트웨어는 첫 온도가 홀수일 수 있어 홀수만 이어질 때는 받아들여요
                if (f.u(0, 1) == 1L && (oddRun < 3 || t - evenAt < 3000)) null else motor(f, "r") },
            src(0x376, M) { f -> motor(f, "f") },
            src(0x264, C, wait = 2000) { f -> val v = f.u(0, 14) * 0.0333; if (f.size < 5 || v > 520) null else { if (v > 60) { n("line_v", v); n("line_a", f.u(14, 9) * 0.1); n("line_kw", f.b(3) * 0.1) } else listOf("line_v", "line_a", "line_kw").forEach { values.remove(it) }; 0 } },
            src(0x214, C, wait = 2000) { f -> val v = f.u(48, 13) * 0.0732422; if (f.size < 8 || v > 600) null else { if (v > 100) { n("dc_v", v); n("dc_a", f.s(32, 14) * 0.0732422) } else listOf("dc_v", "dc_a").forEach { values.remove(it) }; 0 } },
            src(0x204, C, wait = 2000) { f -> if (f.size < 6) null else { t("chg_unit", if (f.u(0, 4) == 8L) "고장" else mapOf(0 to "대기", 1 to "막힘", 2 to "켜짐", 3 to "고장")[f.u(4, 2).toInt()]); t("chg_grid", mapOf(1 to "단상", 2 to "삼상", 3 to "삼상(델타)")[f.u(6, 2).toInt()]); 0 } },
            src(0x25D, C, wait = 2000) { f -> if (f.size < 7) null else { t("chg_cable", if (f.on(3)) "꽂힘" else "안 꽂힘"); t("chg_latch", mapOf(1 to "풀림", 2 to "잠김", 3 to "막힘")[f.u(5, 2).toInt()]); t("chg_door", if (f.on(10)) "열림" else "닫힘"); 0 } },
            src(0x31F, W, wait = 2000) { f -> val p = listOf(0, 2, 4, 6).map { f.b(it) * 0.025 }; if (f.size < 8 || p.none { it in 0.8..5.0 } || p.any { it > 6 && it != 255 * 0.025 }) null else { p.forEachIndexed { i, x -> if (x in 0.3..5.5) n("tp_" + WHEEL[i], x) }; 0 } },
            src(0x219, W, wait = 4000, need = setOf(0, 1, 2, 3)) { f -> val at = f.u(32, 3).toInt(); val p = f.b(1) * 0.025; if (f.size < 5) null else { if (at < 4 && p in 0.3..5.5) n("tp_" + WHEEL[at], p); f.u(0, 2).toInt() } },
            src(0x3FE, W, wait = 2000) { f -> val x = (0..3).map { f.u(it * 10, 10) - 40.0 }; if (f.size < 5 || x.any { it > 900 || it < -39 }) null else { x.forEachIndexed { i, c -> n("brk_" + WHEEL[i], c) }; 0 } },
            src(0x118, D) { f -> val g = f.u(21, 3).toInt(); if (f.size < 5) null else { t("gear", GEAR[g]); flag("drive_fault", f.u(16, 3) == 3L); if (f.b(4) <= 250) n("pedal", f.b(4) * 0.4); 0 } },
            src(0x257, D) { f -> val v = f.u(12, 12); if (f.size < 3 || v == 4095L) null else { val k = v * 0.08 - 40; if (k > 330) null else { n("speed", if (abs(k) < 0.3) 0.0 else abs(k)); 0 } } },
            src(0x3B6, D, V, wait = 2500) { f -> val k = f.u(0, 32) * 0.001; if (f.size < 4 || k !in 0.1..3e6) null else { n("odo", k); 0 } },
            src(0x405, V, wait = 6000, need = setOf(0, 1, 2)) { f -> val p = f.b(0) - 0x10; if (f.size < 8 || p !in 0..2) null else { val s = (1..7).map { f.b(it) }.filter { it != 0 }; if (s.any { it !in 0x30..0x5A }) null else { vinPart(p, s.joinToString("") { it.toChar().toString() }); p } } },
        )

        val SX: List<TSrc> = listOf(
            src(0x102, B, wait = 700) { f -> val v = f.u(0, 16) * 0.01; val a = 1000 - (f.u(16, 15).toInt() shl 1).toShort() / 20.0
                if (f.size < 6 || v !in 180.0..450.0 || abs(a) > 2500) null else { n("pack_v", v); n("pack_a", a); n("pack_kw", v * a / 1000); 0 } },
            src(0x302, B, wait = 2500, need = setOf(0, 1)) { f -> val lo = f.u(0, 10) * 0.1; val ui = f.u(10, 10) * 0.1; if (f.size < 8 || lo > 100.6 || ui > 100.6 || lo == 0.0 && ui == 0.0) null else {
                n("soc_min", lo); n("soc", ui); val e = f.u(32, 32) * 0.001; when (f.b(2) shr 4) { 0 -> { if (e < 2e6) n("kwh_dc", e); 0 }; 1 -> { if (e < 2e6) n("kwh_ac", e); 1 }; else -> 2 } } },
            src(0x382, B, wait = 2500) { f -> val e = listOf(0, 10, 20, 30, 40).map { f.u(it, 10) * 0.1 }; if (f.size < 8 || e[0] !in 25.0..105.0 || e[1] > e[0] * 1.06) null else { n("full_kwh", e[0]); n("left_kwh", e[1]); n("buffer_kwh", f.u(50, 8) * 0.1); 0 } },
            src(0x3D2, B, wait = 2500) { f -> life(f.u(32, 32) * 0.001, f.u(0, 32) * 0.001) },
            src(0x6F2, B, wait = 6000, need = setOf(-9)) { f -> val p = f.b(0); if (f.size < 8 || p > 31) null else if (p < 24) {
                val x = (0..3).map { f.u(8 + 14 * it, 14) * 0.000305 }; if (x.any { it !in 1.0..4.6 }) (if (x.all { it < 0.01 || it > 4.99 }) p else null) else { x.forEachIndexed { i, c -> cells[p * 4 + i] = c }; cellPage(p); if (cellsComplete && cellTemps.size >= 24) DONE else p }
            } else { (0..3).forEach { i -> val c = f.s(8 + 14 * i, 14) * 0.0122; if (c in -40.0..100.0 && c != 0.0) cellTemps[(p - 24) * 4 + i] = c }
                if (cellTemps.size >= 8) { n("bat_max", cellTemps.values.max()); n("bat_min", cellTemps.values.min()) }; if (cellsComplete && cellTemps.size >= 24) DONE else p } },
            src(0x232, B) { f -> val r = f.u(0, 16) * 0.01; if (f.size < 4 || r > 600) null else { n("regen_max", r); 0 } },
            src(0x210, L) { f -> val v = f.b(5) * 0.1; if (f.size < 7 || v !in 5.0..18.0) null else { n("dcdc_v", v); n("dcdc_a", f.b(4).toDouble()); 0 } },
            src(0x31A, H, wait = 2000) { f -> val a = (f.u(0, 10) - 320) / 8.0; val b = (f.u(32, 10) - 320) / 8.0; if (f.size < 6 || a > 90 || b > 90) null else { n("cool_bat", a); n("cool_pt", b); 0 } },
            src(0x318, H, wait = 2000) { f -> if (f.size < 5) null else { if (f.b(0) in 1..254) n("ambient", f.b(0) * 0.5 - 40); if (f.b(2) in 1..254) n("inside", f.b(2) * 0.5 - 40); 0 } },
            src(0x306, M) { f -> val x = (0..4).map { f.b(it) - 40.0 }; if (f.size < 8 || x.any { it > 200 }) null else { if (f.b(1) > 0) n("r_inv", x[1]); if (f.b(2) > 0) n("r_stator", x[2]); n("r_inv_pct", f.b(6) * 0.4); n("r_stator_pct", f.b(7) * 0.4); 0 } },
            src(0x562, D, V, wait = 2500) { f -> val k = f.u(0, 32) * 0.001 * 1.609344; if (f.size < 4 || k !in 0.1..3e6) null else { n("odo", k); 0 } },
            src(0x508, V, wait = 6000, need = setOf(0, 1, 2)) { f -> val p = f.b(0); if (f.size < 8 || p !in 0..2) null else { val s = (1..7).map { f.b(it) }.filter { it != 0 }; if (s.any { it !in 0x30..0x5A }) null else { vinPart(p, s.joinToString("") { it.toChar().toString() }); p } } },
        )

        private fun TeslaCan.motor(f: TFrame, k: String): Int? {
            val x = (0..4).map { f.b(it) - 40.0 }; if (f.size < 7 || f.b(1) == 0 && f.b(2) == 0 || x.any { it > 205 } || f.b(5) > 251 || f.b(6) > 251) return null
            n("${k}_inv", x[1]); n("${k}_stator", x[2]); n("${k}_inv_pct", f.b(5) * 0.4); n("${k}_stator_pct", f.b(6) * 0.4); return 0
        }
        /** 쓴 전기와 채운 전기. 채운 쪽에는 회생이 들어 있어 둘은 늘 비슷해요 */
        private fun TeslaCan.life(out: Double, into: Double): Int? = if (out !in 1.0..3e6 || into !in out * 0.8..out * 2.5 + 200) null else { n("kwh_out", out); n("kwh_in", into); 0 }

        /** 0x352: 2021년쯤 자리가 바뀌었어요. 두 방식 중 말이 되는 쪽을 골라 읽고, 정한 뒤에는 그대로 가요 */
        private fun TeslaCan.energy(f: TFrame): Int? {
            if (f.size < 8) return null
            val m = f.u(0, 2).toInt(); val full = f.u(16, 16) * 0.02; val left = f.u(32, 16) * 0.02; val newOk = m == 0 && full in 25.0..130.0 && left <= full * 1.06 && f.u(48, 16) * 0.02 <= full * 1.06
            val o = listOf(0, 11, 22, 33).map { f.u(it, 11) * 0.1 }; val oldOk = o[0] in 25.0..130.0 && o.drop(1).all { it <= o[0] * 1.06 } && f.u(55, 8) * 0.1 <= 12
            if (newOk && !oldOk) energyNew++ else if (oldOk && !newOk) energyOld++
            if (energyNew > energyOld) return when { newOk -> { n("full_kwh", full); n("left_kwh", left); 0 }; m == 1 && f.u(16, 16) * 0.01 <= 12 -> { n("buffer_kwh", f.u(16, 16) * 0.01); 1 }; else -> null }
            if (energyOld > energyNew && oldOk) { n("full_kwh", o[0]); n("left_kwh", o[1]); n("buffer_kwh", f.u(55, 8) * 0.1); return DONE }
            return null
        }
        fun of(b: Body) = if (b == Body.M3) M3 else SX
    }
}
