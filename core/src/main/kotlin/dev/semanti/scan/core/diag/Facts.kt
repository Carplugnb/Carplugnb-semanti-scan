package dev.semanti.scan.core.diag

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.EngineGuess
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.FullScan
import dev.semanti.scan.core.obd.Mode06Result
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.PidDef
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.obd.ScanReport
import dev.semanti.scan.core.obd.SensorDiagnosis
import dev.semanti.scan.core.obd.SystemResult
import dev.semanti.scan.core.uds.EcuHints
import kotlin.math.sqrt

/** 몇 초 동안 모은 값의 요약 */
data class Stat(val n: Int, val min: Double, val max: Double, val avg: Double, val std: Double) {
    val span get() = max - min
    companion object {
        fun of(xs: List<Double>): Stat? { if (xs.isEmpty()) return null; val m = xs.average(); return Stat(xs.size, xs.min(), xs.max(), m, sqrt(xs.sumOf { (it - m) * (it - m) } / xs.size)) }
    }
}

/** 고장코드 하나를 진단에 쓰기 좋게 정리한 것 */
data class CodeFact(val code: String, val full: String, val state: String, val tx: String, val system: String, val desc: String) {
    /** 지금 있는 고장인지(과거·기록은 아님) */
    val live get() = state in setOf("현재", "확정", "영구", "대기")
}

/** 차에서 읽은 사실. 진단은 전부 여기 적힌 값만 근거로 써요 */
data class Facts(
    val vehicle: String = "", val engine: EngineGuess = EngineGuess.UNKNOWN, val displacementL: Double? = null, val mileageKm: Int? = null,
    val codes: List<CodeFact> = emptyList(), val freezeDtc: String? = null, val freeze: Map<String, Double> = emptyMap(),
    /** 공회전(또는 지금 상태)에서 잰 값, 그리고 회전수를 올려 잰 값 */
    val idle: Map<String, Stat> = emptyMap(), val rev: Map<String, Stat> = emptyMap(),
    val misfire: Map<Int, Int> = emptyMap(), val mode06: List<Mode06Result> = emptyList(),
    val adapterV: Double? = null, val answered: Set<String> = emptySet(), val silent: Set<String> = emptySet(),
    val findings: List<SensorDiagnosis.Finding> = emptyList(), val symptom: String? = null, val note: String = "", val seconds: Double = 0.0,
    /** 내 정비 기록에서 배운 것, 시운전에서 잡은 이상 */
    val past: List<Past> = emptyList(), val trip: List<TripEvent> = emptyList(),
    /** 코드가 뜰 만큼은 아니지만 사람이 "이 값으로 원인 찾기"를 누른 고장들 */
    val look: Set<String> = emptySet(),
    /** 답은 했는데 고장코드를 끝까지 못 읽은 곳. 여기에 고장이 있어도 몰라요 */
    val missed: List<String> = emptyList(),
    /** 이 차의 평소 값이나 같은 차종과 달라진 값([Usual]) */
    val usual: List<Shift> = emptyList(),
    /** 테슬라에서 들은 것(표준 진단을 안 하는 차라 따로 담아요) */
    val tesla: dev.semanti.scan.core.tesla.TeslaSnap? = null,
) {
    /** 정상 범위를 벗어난 값. 문제로 세울 만큼이 아니어도 '이상 없음'이라고 하면 안 돼요 */
    val odd get() = findings.filter { it.level == SensorDiagnosis.Level.BAD || it.level == SensorDiagnosis.Level.WARN }
    val kind get() = engine.kind
    /** 차에서 읽은 게 하나도 없는지(키 OFF·연결 안 됨). 코드가 안 보여도 '이상 없음'이 아니에요 */
    val quiet get() = codes.isEmpty() && idle.isEmpty() && answered.isEmpty() && tesla?.empty != false
    val rpm get() = idle["rpm"]?.avg
    val running get() = (rpm ?: 0.0) > 400
    val coolant get() = idle["coolant"]?.avg
    val warm get() = coolant?.let { it >= 70 } ?: true
    /** 터보 차인지. 고른 엔진 이름이나 대기압을 넘는 흡기압으로 알아요. 모르면 null */
    val turbo: Boolean? get() = when { kind == EngineKind.DIESEL -> true; listOfNotNull(idle["map"]?.max, rev["map"]?.max, freeze["map"]).any { it > 118 } || TURBO.containsMatchIn(vehicle) -> true; ENGINE_NAME.containsMatchIn(vehicle) -> false; else -> null }
    /** 연료 보정 합(단기+장기). 뱅크별 */
    fun trim(bank: Int, from: Map<String, Stat> = idle): Double? { val s = from["stft$bank"]?.avg; val l = from["ltft$bank"]?.avg; return if (s == null && l == null) null else (s ?: 0.0) + (l ?: 0.0) }
    fun worstTrim(from: Map<String, Stat> = idle): Double? = listOfNotNull(trim(1, from), trim(2, from)).maxByOrNull { kotlin.math.abs(it) }
    val voltage get() = idle["ecu_voltage"]?.avg ?: adapterV
    /** 실화가 몰린 실린더(10회 이상이면서 전체의 60% 이상) */
    val misfireCyl: Int? get() { val top = misfire.maxByOrNull { it.value } ?: return null; val sum = misfire.values.sum(); return top.key.takeIf { top.value >= 10 && top.value >= sum * 0.6 } }
}

private val TURBO = Regex("터보|turbo|T-?GDi|TFSI|TSI|에코부스트|ecoboost|GDT", RegexOption.IGNORE_CASE)
/** 엔진 이름까지 적혀 있는지("가솔린 2.0", "스마트스트림 G2.5 GDi") */
private val ENGINE_NAME = Regex("(가솔린|휘발유|LPG|하이브리드)[^,]*\\d\\.\\d")

/** 사실 모으기: 고장코드 → 고장 순간 → 센서 → 온보드 시험. 읽기만 해요 */
object Collector {
    enum class State { RUN, DONE, SKIP, FAIL }
    data class Step(val id: String, val title: String, val state: State, val result: String = "")
    /** 화면에 미리 보여 줄 순서 */
    val PLAN = listOf("codes" to "고장코드", "freeze" to "고장 순간 기록", "sensors" to "센서 값", "mode06" to "온보드 시험·실화 수", "volt" to "전압")

    private const val SKIPPED = "건너뛰었어요"
    /** 디젤에서만 더 읽어요. 지원하는 차만 값이 나와요 */
    private val DIESEL = listOf("rail_cmd", "rail_act", "boost_cmd", "boost_act", "vgt_cmd", "vgt_act", "egr_a_cmd", "egr_a_act", "dpf_dp", "dpf_regen", "dpf_regen_pct", "dpf_regen_km", "egt_1", "egt_2", "def_level")
    private val EXTRA = listOf("fuel_sys1", "lambda_b1s1", "lambda_c_b1s1", "frp", "egr_cmd", "purge_cmd", "fuel_level", "clr_distance", "warmups", "odometer", "runtime", "oil_temp", "baro", "maf", "map", "load", "speed")
    /** 스캔 결과의 코드들을 겹치지 않게 모아요(표준 OBD 와 엔진 제어기에 같은 코드가 있으면 제어기 쪽을 써요) */
    fun codesOf(r: ScanReport): List<CodeFact> {
        val out = LinkedHashMap<String, CodeFact>()
        r.systems.forEach { s -> s.dtcs.forEach { d -> out.putIfAbsent(s.tx + d.full, CodeFact(d.code, d.full, d.state(), s.tx, s.name, d.description)) } }
        val rank = listOf("영구", "확정", "대기")
        r.obdDtcs.sortedBy { rank.indexOf(it.state()) }.forEach { d ->
            val dup = out.values.any { it.code == d.code && (d.isSpn || it.tx in setOf("7E0", "7E1", "7E8", "7E9") || EcuHints.isDrive(it.system)) }
            if (!dup) out.putIfAbsent("OBD" + d.code, CodeFact(d.code, d.full, d.state(), "7E0", "엔진(표준 OBD)", d.description))
        }
        return out.values.toList()
    }

    /** 앱이 모르는 항목은 빼고, 이 차가 지원하는 것만 */
    fun sensorDefs(o: ObdService, kind: EngineKind): List<PidDef> {
        val live = runCatching { o.liveDefs() }.getOrElse { emptyList() }.map { it.key }.toSet()
        return (SensorDiagnosis.keysFor(kind) + EXTRA + (if (kind == EngineKind.DIESEL) DIESEL else emptyList())).distinct().filter { live.isEmpty() || it in live }.mapNotNull { Pids.find(it) }
    }

    fun sample(o: ObdService, defs: List<PidDef>, seconds: Double, stop: () -> Boolean = { false }, onTick: (Double) -> Unit = {}): Pair<Map<String, List<Double>>, Double> {
        val s = HashMap<String, MutableList<Double>>(); val t0 = System.currentTimeMillis(); var empty = 0; val pace = dev.semanti.scan.core.obd.PidPace()
        while (System.currentTimeMillis() - t0 < seconds * 1000 && !stop()) {
            val v = o.readPids(pace.next(defs)); val main = ObdService.engineOnly(v)
            main.forEach { s.getOrPut(it.def.key) { mutableListOf() } += it.value }
            if (main.isEmpty()) { if (++empty >= 4) break; Thread.sleep(150) }
            onTick((System.currentTimeMillis() - t0) / 1000.0 / seconds)
        }
        return s to (System.currentTimeMillis() - t0) / 1000.0
    }

    /**
     * @param report 방금 한 고장코드 검색 결과. 없으면 여기서 전체 검색부터 해요
     * @param scan 전체 검색을 앱이 대신 할 때(진행 표시·기록 저장 포함). null 이면 직접 해요
     */
    fun collect(elm: ElmConnection, report: ScanReport?, vehicle: String = "", displacementL: Double? = null, mileageKm: Int? = null, symptom: String? = null, note: String = "",
                seconds: Double = 8.0, stop: () -> Boolean = { false }, scan: (() -> ScanReport)? = null, waitS: Int = 0, skip: () -> Boolean = { false }, onGuide: (Guide?) -> Unit = {}, onStep: (Step) -> Unit = {}): Facts {
        val o = ObdService(elm)
        fun <T> step(id: String, block: () -> Pair<T, String>): T? {
            val title = PLAN.first { it.first == id }.second
            onStep(Step(id, title, State.RUN))
            return runCatching(block).fold({ (v, txt) -> onStep(Step(id, title, State.DONE, txt)); v }, { onStep(Step(id, title, State.FAIL, it.message?.take(80) ?: "읽지 못했어요")); null })
        }
        // 키를 끈 채면 하나하나 물어 봐야 다 기다리기만 해요. 전압만 재고 바로 알려 줘요
        if (!runCatching { elm.awake() }.getOrDefault(false)) {
            listOf("codes", "sensors").forEach { id -> onStep(Step(id, PLAN.first { it.first == id }.second, State.FAIL, "차가 답하지 않아요")) }
            val x = step("volt") { val x = elm.batteryVoltage(); x to (x?.let { "%.1fV".format(it) } ?: "못 읽었어요") }
            return Facts(vehicle, EngineGuess.of(EngineKind.recordFuel()), displacementL, mileageKm, report?.let { codesOf(it) }.orEmpty(), adapterV = x, symptom = symptom, note = note)
        }
        val rep = step("codes") { val r = report ?: scan?.invoke() ?: FullScan(elm).run(runCatching { o.readVin() }.getOrNull()); val n = codesOf(r).size; r to (if (n == 0) "고장코드 없음" else "${n}개") + if (r.missed.isEmpty()) "" else " · 못 읽은 곳 ${r.missed.size}" }
        if (rep?.silent == true) onStep(Step("codes", "고장코드", State.FAIL, "답한 시스템이 없어요"))
        val codes = rep?.let { codesOf(it) }.orEmpty()
        val guess = runCatching { o.engineGuess() }.getOrDefault(EngineGuess.UNKNOWN)
        val ff = if (stop() || codes.none { it.code.startsWith("P") }) { onStep(Step("freeze", "고장 순간 기록", State.SKIP, if (stop()) SKIPPED else "해당 없음")); null } else step("freeze") {
            val f = o.freezeFrame().firstOrNull { it.values.isNotEmpty() && it.dtc != null }
            f to (f?.let { "${it.dtc} · 값 ${it.values.size}개" } ?: "저장된 기록 없음")
        }
        var idle: Map<String, Stat> = emptyMap(); var findings: List<SensorDiagnosis.Finding> = emptyList(); var secs = 0.0
        if (stop()) onStep(Step("sensors", "센서 값", State.SKIP, SKIPPED)) else step("sensors") {
            // 엔진이 멈춰 있으면 센서 값 대부분은 판정할 수 없어요. 시동이 안 걸리는 증상이 아니면 걸어 달라고 하고 기다려요
            if (waitS > 0 && symptom !in Coach.NO_START) try {
                Coach.running(elm, guess.kind, waitS, "센서 값은 시동이 걸려 있어야 판정할 수 있어요.", "그대로 두고 센서 읽기", stop, skip) { g -> onGuide(g); onStep(Step("sensors", "센서 값", State.RUN, if (g.act) "시동을 기다리는 중" else "가라앉기를 기다리는 중")) }
            } finally { onGuide(null) }
            val defs = sensorDefs(o, guess.kind)
            val (s, sec) = sample(o, defs, seconds, stop) { p -> onStep(Step("sensors", "센서 값", State.RUN, "${(p * 100).toInt().coerceAtMost(100)}%")) }
            secs = sec; idle = s.mapNotNull { (k, v) -> Stat.of(v)?.let { k to it } }.toMap()
            findings = if (s.isEmpty()) emptyList() else SensorDiagnosis.analyze(s, sec, displacementL, guess)
            val bad = findings.count { it.level == SensorDiagnosis.Level.BAD || it.level == SensorDiagnosis.Level.WARN }
            // 시동이 꺼져 있거나 예열 전이면 판정하지 않은 값이 많아요. 본 것만큼만 말해요
            val fine = findings.count { it.level == SensorDiagnosis.Level.OK }
            Unit to if (s.isEmpty()) "차가 값을 보내지 않아요" else "${idle.size}개 항목 ${sec.toInt()}초" + if (bad > 0) " · 벗어난 값 $bad" else if (fine > 0) " · 판정한 ${fine}개 정상" else " · 아직 판정 못 함"
        }
        val m06 = if (stop() || !elm.protocol.isCan) { onStep(Step("mode06", "온보드 시험·실화 수", State.SKIP, if (stop()) SKIPPED else "CAN 차만 돼요")); null } else step("mode06") {
            val sup = o.supportedPids(6).values.flatten().distinct().filter { it % 0x20 != 0 }.sorted()
            val r = if (sup.isEmpty()) emptyList() else o.mode06(sup.take(40))
            val mis = misfireOf(r).values.sum()
            r to if (r.isEmpty()) "이 차는 지원하지 않아요" else "시험 ${r.count { it.done }}개" + (if (mis > 0) " · 실화 ${mis}회" else "") + r.count { !it.pass }.let { if (it > 0) " · 불합격 $it" else "" }
        }
        val v = step("volt") { val x = elm.batteryVoltage(); x to (x?.let { "%.1fV".format(it) } ?: "못 읽었어요") }
        val odo = idle["odometer"]?.avg?.toInt()?.takeIf { it in 1..2_000_000 } ?: mileageKm
        return Facts(vehicle, guess, displacementL, odo, codes, ff?.dtc, ff?.values?.associate { it.def.key to it.value }.orEmpty(), idle, emptyMap(), misfireOf(m06.orEmpty()), m06.orEmpty(), v,
            (rep?.systems?.filter { it.state.answered }?.map { seat(it) }.orEmpty() + (if (rep?.readiness.isNullOrEmpty()) emptyList() else listOf("OBD"))).toSet(), rep?.systems?.filter { it.state == SystemResult.State.NO_RESPONSE }?.map { seat(it) }?.toSet().orEmpty(),
            findings, symptom, note, secs, missed = rep?.missed.orEmpty())
    }

    /**
     * 진단 규칙은 상대 제어기를 현대·기아 주소로 적어요([Rules.LOST]). 다른 제조사는 같은 일을 하는 제어기의 주소가 달라서 이름으로 찾아 그 자리에 놓고,
     * 주소만 우연히 같은 다른 제어기(포드의 7C6 은 후측방 레이더)는 섞이지 않게 표시해요.
     */
    internal fun seat(s: SystemResult): String = SEATS.firstOrNull { s.name.startsWith(it.first) && !s.name.startsWith("엔진룸") }?.second ?: if (s.tx in Rules.LOST.values) "x" + s.tx else s.tx
    private val SEATS = listOf("엔진" to "7E0", "변속기" to "7E1", "ABS" to "7D1", "바디" to "7A0", "에어백" to "7D2", "계기판" to "7C6", "전동 조향" to "7D4", "조향(" to "7D4", "하이브리드" to "7E2", "모터" to "7E3", "구동 모터" to "7E3", "배터리" to "7E4", "구동 배터리" to "7E4")

    /** 실린더별 실화 수(최근 10주행 평균 0B 와 이번 주행 0C 중 큰 값) */
    fun misfireOf(r: List<Mode06Result>, tid: Int? = null): Map<Int, Int> = r.filter { it.mid in 0xA2..0xAD && (if (tid == null) it.tid == 0x0B || it.tid == 0x0C else it.tid == tid) }
        .groupBy { it.mid - 0xA1 }.mapValues { (_, v) -> v.maxOf { it.value } }

    /** 테슬라: 들은 값과 경고 번호로. 표준 진단처럼 묻지 않으니 이미 들은 것만 정리해요 */
    fun tesla(s: dev.semanti.scan.core.tesla.TeslaSnap, vehicle: String, mileageKm: Int? = null, symptom: String? = null, note: String = "", seconds: Double = 0.0): Facts {
        val c = dev.semanti.scan.core.tesla.TeslaCheck
        return Facts(vehicle.ifBlank { "테슬라" }, EngineGuess(EngineKind.EV, "테슬라는 모두 전기차예요"), mileageKm = s.v("odo")?.toInt() ?: mileageKm, codes = c.codes(s), answered = s.heard, symptom = symptom, note = note, seconds = seconds, look = c.families(s), tesla = s, missed = c.unheard(s).map { dev.semanti.scan.core.tesla.TeslaAlerts.UNITS.getValue(it) })
    }

    /** 증상만으로 시작할 때(차와 연결 안 됨) */
    fun offline(symptom: String?, note: String, vehicle: String, kind: EngineKind, codes: List<String> = emptyList()): Facts =
        Facts(vehicle, EngineGuess(kind, "고른 차"), codes = codes.map { c -> CodeFact(c, c, "확정", "", "직접 넣음", dev.semanti.scan.core.obd.DtcText.describe(c)) }, symptom = symptom, note = note)

    @Suppress("unused") private val keep = Dtc.Kind.STORED
}
