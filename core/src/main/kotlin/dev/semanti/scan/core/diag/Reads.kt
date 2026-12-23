package dev.semanti.scan.core.diag

import dev.semanti.scan.core.heavy.Volts

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.DtcText
import dev.semanti.scan.core.obd.Emission
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.PidDef
import dev.semanti.scan.core.obd.RefRanges
import dev.semanti.scan.core.obd.ScanReport
import dev.semanti.scan.core.obd.SensorDiagnosis
import dev.semanti.scan.core.obd.SensorDiagnosis.Level

/** 읽은 값 한 줄: 이름 · 값 · 판정 · 설명 */
data class Row(val name: String, val value: String, val level: Level? = null, val note: String = "")

private const val NOTHING = "이 차는 그 값을 보내지 않아요"

/** 질문에 답하려고 방금 읽은 것. verdict 는 AI 없이도 보여 줄 수 있는 한 줄 답이에요 */
data class ReadOut(val title: String, val verdict: String, val rows: List<Row>) {
    /** 차가 물어본 값을 하나도 안 보냈는지 */
    val nothing get() = verdict == NOTHING || verdict == ScanReport.SILENT
    fun text(max: Int = 12): String = buildString {
        appendLine("$title: $verdict")
        rows.take(max).forEach { r -> appendLine("- ${r.name} ${r.value}" + (r.level?.let { if (it == Level.INFO) "" else " (${it.label})" } ?: "") + (if (r.note.isBlank()) "" else ", ${r.note.take(90)}")) }
    }.trimEnd()
}

/** 질문 종류마다 차에서 필요한 것만 읽어요. 읽기 전용 */
object Reads {
    fun run(elm: ElmConnection?, r: Route, report: ScanReport? = null, displacementL: Double? = null, vehicle: String = "", kb: Kb = Kb.default, seconds: Double = 5.0): ReadOut? {
        if (r.need == Need.CODE) return codes(r.codes, elm, report, kb)
        if (elm == null) return null
        // 키를 끈 채 붙어 있으면 '값이 없다'고 답하지 말고 차가 답하지 않는다고 말해요
        val asleep = !runCatching { elm.awake() }.getOrDefault(false)
        if (asleep && r.need != Need.BATTERY && r.need != Need.VEHICLE && !(r.need == Need.CODES && report != null)) return ReadOut(r.need.label, ScanReport.SILENT, emptyList())
        val o = ObdService(elm)
        return when (r.need) {
            Need.CODES -> present(o, report, kb, asleep)
            Need.PIDS -> pids(o, r.pids)
            Need.SENSORS -> sensors(o, displacementL, seconds)
            Need.BATTERY -> battery(elm, o, asleep)
            Need.EMISSION -> Emission.check(o.readiness(), o.readDtcs(Dtc.Kind.STORED) + runCatching { o.readDtcs(Dtc.Kind.PERMANENT) }.getOrElse { emptyList() }).let { v ->
                ReadOut("정기검사 준비", v.title, v.reasons.map { Row(it.substringBefore(" — ").take(60), it.substringAfter(" — ", ""), if (v.level == "pass") Level.OK else if (v.level == "warn") Level.WARN else Level.BAD) }) }
            Need.MISFIRE -> Collector.misfireOf(o.mode06((0xA2..0xA9).toList())).let { m -> val sum = m.values.sum(); val top = m.maxByOrNull { it.value }
                if (m.isEmpty()) ReadOut("실린더별 실화 수", "이 차는 실린더별 실화 수를 보내지 않아요", emptyList())
                else ReadOut("실린더별 실화 수", when { sum < 5 -> "실화가 거의 없어요"; top!!.value >= sum * 0.6 -> "${top.key}번 실린더에 몰려 있어요"; else -> "여러 실린더에 퍼져 있어요" }, m.entries.sortedBy { it.key }.map { Row("${it.key}번 실린더", "${it.value}회", if (it.value < 5) Level.OK else Level.WARN) }) }
            Need.FREEZE -> o.freezeFrame().firstOrNull { it.dtc != null }?.let { f -> ReadOut("고장 순간 기록", "${f.dtc} ${DtcText.describe(f.dtc!!).take(40)} 코드가 뜬 순간이에요", f.values.map { Row(it.def.name, fmt(it.def, it.value)) }) } ?: ReadOut("고장 순간 기록", "저장된 기록이 없어요", emptyList())
            Need.VEHICLE -> ReadOut("차량 정보", vehicle.ifBlank { "차종을 아직 몰라요" }, if (asleep) listOf(Row("통신", "차가 답하지 않아요")) else listOfNotNull(runCatching { o.readVin() }.getOrNull()?.let { Row("차대번호", it.take(11) + "…") }, Row("통신", elm.protocol.label), Row("엔진", o.engineGuess().kind.label)))
            else -> null
        }
    }

    private fun fmt(d: PidDef, v: Double) = (if (d.unit in setOf("rpm", "km", "km/h", "s", "회", "°C", "kPa", "min")) "%.0f".format(v) else if (d.unit == "V") "%.2f".format(v) else "%.1f".format(v)) + d.unit

    private fun pids(o: ObdService, defs: List<PidDef>): ReadOut {
        o.engineKind(); val ref = RefRanges.current
        val rpmDef = dev.semanti.scan.core.obd.Pids.find("rpm")!!
        val all = (defs + rpmDef).distinctBy { it.key }
        val got = (0 until 4).flatMap { ObdService.engineOnly(o.readPids(all)) }.groupBy { it.def.key }.mapValues { e -> e.value.first().def to e.value.map { it.value }.average() }
        val running = (got["rpm"]?.second ?: 0.0) > 400
        val rows = defs.map { d -> val v = got[d.key]?.second
            if (v == null) Row(d.name, "안 나와요", Level.INFO, "이 차가 보내지 않는 항목이에요")
            else { val r = ref[d.key]?.takeIf { running || d.key in setOf("baro", "iat", "fuel_level") }; val st = RefRanges.status(v, r)
                Row(d.name, fmt(d, v), r?.let { if (st == 0) Level.OK else Level.WARN }, r?.let { "정상 ${n(it.min)}~${n(it.max)}${d.unit} (${it.note})" } ?: "") } }
        val bad = rows.filter { it.level == Level.WARN }; val none = rows.all { it.value == "안 나와요" }
        // 값이 하나도 안 왔으면, 이 차에 없는 항목인지 차가 아예 답이 없는지 갈라요
        val mute = none && !o.broadcast && runCatching { o.readiness() }.getOrElse { emptyList() }.isEmpty()
        return ReadOut("지금 값", when { mute -> ScanReport.SILENT; none -> NOTHING; !running -> "시동이 꺼진 상태에서 읽은 값이에요"; bad.isEmpty() && rows.any { it.level == Level.OK } -> "정상 범위예요"; bad.isNotEmpty() -> bad.joinToString(", ") { it.name } + " 값이 정상 범위를 벗어났어요"; else -> rows.first().let { "${it.name} ${it.value}" } }, rows)
    }
    private fun n(v: Double) = if (v == Math.rint(v)) "%.0f".format(v) else "%.1f".format(v)

    private fun sensors(o: ObdService, disp: Double?, seconds: Double): ReadOut {
        val g = o.engineGuess(); val (s, sec) = Collector.sample(o, Collector.sensorDefs(o, g.kind), seconds)
        val f = SensorDiagnosis.analyze(s, sec, disp, g).filter { it.item != "진단 기준" }
        val bad = f.filter { it.level == Level.BAD || it.level == Level.WARN }
        return ReadOut("센서 점검", if (s.isEmpty()) "차가 값을 보내지 않아요" else if (bad.isEmpty()) "벗어난 값이 없어요" else "살펴볼 값 ${bad.size}개: " + bad.joinToString(", ") { it.item }, f.sortedBy { listOf(Level.BAD, Level.WARN, Level.OK, Level.INFO).indexOf(it.level) }.map { Row(it.item, it.evidence, it.level, it.detail) })
    }

    /** 전압은 키를 꺼도 진단 단자에서 잴 수 있어요(asleep) */
    private fun battery(elm: ElmConnection, o: ObdService, asleep: Boolean = false): ReadOut {
        val v = if (asleep) emptyList() else o.readPids(listOfNotNull(dev.semanti.scan.core.obd.Pids.find("rpm"), dev.semanti.scan.core.obd.Pids.find("ecu_voltage")))
        val rpm = v.firstOrNull { it.def.key == "rpm" }?.value ?: 0.0; val ev = (if (asleep) EngineKind.current else o.engineKind()) == EngineKind.EV
        val ecu = v.firstOrNull { it.def.key == "ecu_voltage" }?.value; val port = elm.batteryVoltage(); val real = ecu ?: port
        val run = rpm > 400
        // 24V 상용차는 반으로 나눠 12V 기준과 견줘요
        val made = Volts.converted(real); val x = real?.div(Volts.k(real)); fun ref(v: Double) = Volts.t(v, real)
        val (txt, lv) = when { x == null -> "전압을 읽지 못했어요" to Level.INFO; made -> Volts.CONVERTED to Level.INFO
            run || ev -> when { x > 15 -> "과충전이에요. 발전기 레귤레이터를 봐야 해요" to Level.BAD; x >= 13.2 -> "충전은 정상이에요" to Level.OK; else -> "충전 전압이 낮아요. 전기를 많이 켜고 다시 재 보세요" to Level.WARN }
            else -> when { x >= 12.4 -> "시동 끈 전압은 충분해요" to Level.OK; x >= 12.1 -> "조금 모자라요. 충전한 뒤 다시 재 보세요" to Level.WARN; else -> "배터리가 약해요" to Level.BAD } }
        return ReadOut("배터리·충전", txt, listOfNotNull(Row("상태", if (run) "시동 중(${rpm.toInt()}rpm)" else "시동 꺼짐"), real?.let { Row(if (made) "단자 전압" else if (run) "충전 전압" else "배터리 전압", "%.1fV".format(it), lv, if (made) "" else if (run) "정상 ${ref(13.5)}~${ref(14.8)}V" else "정상 ${ref(12.4)}V 이상") },
            Row("더 보려면", if (run) "시동을 끄고 1시간 뒤 다시 재면 배터리 힘을 봐요" else "시동을 걸 때 전압이 ${ref(9.6)}V 아래로 떨어지는지 봐요", null)))
    }

    private fun present(o: ObdService, report: ScanReport?, kb: Kb, asleep: Boolean = false): ReadOut {
        val cs = report?.let { Collector.codesOf(it) } ?: (o.readDtcs(Dtc.Kind.STORED) + o.readDtcs(Dtc.Kind.PENDING) + runCatching { o.readDtcs(Dtc.Kind.PERMANENT) }.getOrElse { emptyList() }).distinctBy { it.code }.map { CodeFact(it.code, it.full, it.state(), "7E0", "엔진", it.description) }
        val ready = if (asleep) emptyList() else runCatching { o.readiness() }.getOrElse { emptyList() }; val mil = if (ready.isEmpty()) null else ready.any { it.mil }
        // 코드도 경고등 상태도 안 왔으면 '없다'가 아니라 못 읽은 거예요
        if (cs.isEmpty() && (report?.silent ?: (ready.isEmpty() && !o.broadcast))) return ReadOut("고장코드", ScanReport.SILENT, emptyList())
        val kind = EngineKind.current
        return ReadOut("고장코드", (if (cs.isEmpty()) "저장된 고장코드가 없어요" else "고장코드 ${cs.size}개") + (mil?.let { if (it) " · 엔진 경고등 켜짐" else " · 엔진 경고등 꺼짐" } ?: "") + if (report == null) " (엔진 쪽만 읽었어요)" else "",
            cs.map { c -> Row(c.code, c.desc.take(60), if (c.live) Level.BAD else Level.INFO, "${c.system} · ${c.state}" + (kb.familiesOf(c.code, kind).firstOrNull()?.let { " · ${it.desc}" } ?: "")) })
    }

    private fun codes(list: List<String>, elm: ElmConnection?, report: ScanReport?, kb: Kb): ReadOut {
        val c = list.first(); val kind = EngineKind.current
        val here = report?.takeIf { !it.silent }?.let { Collector.codesOf(it) } ?: elm?.let { e -> runCatching { val o = ObdService(e); (o.readDtcs(Dtc.Kind.STORED) + o.readDtcs(Dtc.Kind.PENDING)).map { CodeFact(it.code, it.full, it.state(), "7E0", "엔진", it.description) }.takeIf { it.isNotEmpty() || o.broadcast || o.readiness().isNotEmpty() } }.getOrNull() }
        val fam = kb.familiesOf(c, kind).firstOrNull()
        val rows = mutableListOf(Row("뜻", DtcText.describe(c).take(80), null, if (DtcText.unsure(c)) "확실하지 않은 자료예요. 정비지침서로 확인하세요" else ""))
        here?.let { h -> rows += h.firstOrNull { it.code == c }?.let { Row("이 차", "지금 떠 있어요", Level.BAD, "${it.system} · ${it.state}") } ?: Row("이 차", "떠 있지 않아요", Level.OK) }
        fam?.let { f -> rows += Row("설명", f.desc); kb.drive(listOf(f.id))?.let { rows += Row("운행", it.label, if (it.level == "ok") Level.OK else if (it.level == "stop") Level.BAD else Level.WARN, it.text) }
            f.causes.entries.sortedByDescending { it.value }.take(3).forEachIndexed { i, (id, _) -> val x = kb.causes.getValue(id); rows += Row("흔한 원인 ${i + 1}", x.name.replace("{t}", f.target), null, x.why) } }
        return ReadOut(c, DtcText.describe(c).take(60), rows)
    }
}
