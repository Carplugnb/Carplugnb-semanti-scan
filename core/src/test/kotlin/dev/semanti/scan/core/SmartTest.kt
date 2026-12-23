package dev.semanti.scan.core

import dev.semanti.scan.core.community.RepairCase
import dev.semanti.scan.core.diag.Advisor
import dev.semanti.scan.core.diag.Answer
import dev.semanti.scan.core.diag.CodeFact
import dev.semanti.scan.core.diag.Craft
import dev.semanti.scan.core.diag.DiagSession
import dev.semanti.scan.core.diag.Facts
import dev.semanti.scan.core.diag.Kb
import dev.semanti.scan.core.diag.Learned
import dev.semanti.scan.core.diag.Measure
import dev.semanti.scan.core.diag.Past
import dev.semanti.scan.core.diag.Router
import dev.semanti.scan.core.diag.Rules
import dev.semanti.scan.core.diag.Stat
import dev.semanti.scan.core.diag.TripEvent
import dev.semanti.scan.core.diag.TripWatch
import dev.semanti.scan.core.elm.AdapterCalibrator
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.obd.EngineGuess
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.sim.DemoCar
import dev.semanti.scan.core.sim.FakeElm327

/** 똑똑한 진단: 갈라 주는 확인 시험, 시동 끄고 재는 시험, 내 기록에서 배우기, 시운전 감시 */
object SmartTest {
    private fun st(v: Double, sp: Double = 0.0) = Stat(24, v - sp, v + sp, v, sp / 1.6)
    private fun code(c: String, state: String = "확정") = CodeFact(c, c, state, "7E0", "엔진 ECM", dev.semanti.scan.core.obd.DtcText.describe(c))
    private fun facts(vararg c: String, kind: EngineKind = EngineKind.GASOLINE) = Facts("시험차", EngineGuess(kind, "시험"), 2.0, 90_000, c.map { code(it) }, answered = setOf("7E0"), adapterV = 14.1)

    fun run(ok: (String, Boolean, Any?) -> Unit) {
        val kb = Kb.default
        println("== 갈라 주는 확인")
        ok("지식 파일에 없는 이름·겹친 시험 없음", kb.problems().isEmpty(), kb.problems().take(5))
        ok("모든 원인에 끝까지 확인할 방법과 답이 있음", DiagBench.gaps().filter { "clear_back" !in it && "dpfclog" !in it }.isEmpty(), DiagBench.gaps().filter { "clear_back" !in it }.take(8))
        val r = DiagBench.all(); val w = r.sumOf { it.weight }; val found = r.filter { it.solved }.sumOf { it.weight } / w; val wrong = r.filter { it.wrong != null }.sumOf { it.weight } / w
        ok("원인을 심은 모의 고장 ${r.size}개에서 끝까지 찾음 97% 이상, 엉뚱한 확정 1% 이하", r.size > 900 && found >= 0.97 && wrong <= 0.01, DiagBench.report(r))
        // 캠·크랭크 코드가 같이 있으면 배선 시험도 부품마다 따로
        val two = DiagSession(facts("P0335", "P0340")).let { s -> s to s.all().first { v -> v.problem.families.any { it.id == "cam" } } }
        val ids = two.second.tests.map { it.test.id }; val cam = two.second.problem.families.any { it.id == "crank" }
        ok("센서가 둘이면 시험 이름에 부품이 붙음", ids.any { it.endsWith("@cam") } && (!cam || ids.any { it.endsWith("@crank") }) && two.second.tests.first { it.test.id.endsWith("@cam") }.title.contains("캠"), ids.take(6))
        val one = two.first.answer(Answer(two.second.problem.id, "wire_ohm@cam", "o0")).view(two.second.problem.id)
        ok("그 부품의 배선만 확인됨", one.top.key == "_wire@cam" && one.top.confirmed && one.candidates.none { it.key == "_wire@crank" && it.confirmed }, one.candidates.take(3).map { "${it.key} ${it.pct}" })
        // 같은 결과를 내는 원인이 둘이면 아직 확정이 아니에요
        val sup = DiagSession(facts("P0335")).let { s -> s.answer(Answer(s.problems.first().id, "wave", "o0")).all().first() }
        ok("신호가 없다는 것만으로 센서를 확정하지 않음", sup.candidates.none { it.confirmed } && sup.tests.isNotEmpty(), sup.candidates.take(3).map { "${it.name} ${it.pct} ${it.confirmed}" })
        val gas = DiagSession(facts("P0299")).all().first(); val die = DiagSession(facts("P0299", kind = EngineKind.DIESEL)).all().first()
        ok("그 차에 없는 부품은 의심하지 않음", gas.candidates.none { it.id == "vgt" } && die.candidates.any { it.id == "vgt" } && DiagSession(Facts(engine = EngineGuess(EngineKind.GASOLINE, "x"), symptom = "s_battery")).all().first().candidates.none { it.id == "hvsupply" }, gas.candidates.map { it.id })

        println("== 시동 끄고 재는 시험")
        fun t(id: String) = kb.tests.first { it.id == id }
        fun link(q: FakeElm327.Quirks) = FakeElm327(quirks = q).let { it to ElmConnection(it).also { e -> AdapterCalibrator(e).run("시험") {} } }
        Measure.speedUp = 20.0
        val (c1, e1) = link(FakeElm327.Quirks()); val f1 = facts("P0106")
        val busy = Measure.run(e1, t("koeo_map"), f1, stop = { false }); ok("시동이 걸려 있으면 끄라고 하고 결과를 지어내지 않음", busy.outcome == null && "키만" in busy.detail, busy)
        c1.demoEngine = DemoCar.Engine.OFF
        val m1 = Measure.run(e1, t("koeo_map"), f1); ok("멈춘 엔진의 흡기압 = 대기압이면 센서 정상", m1.outcome == "ok", m1)
        val (c2, e2) = link(FakeElm327.Quirks(mapOff = 18)); c2.demoEngine = DemoCar.Engine.OFF
        val m2 = Measure.run(e2, t("koeo_map"), f1); ok("18kPa 틀어진 센서를 잡음", m2.outcome == "off", m2)
        val (c3, e3) = link(FakeElm327.Quirks(diesel = true)); c3.demoEngine = DemoCar.Engine.OFF; val df = facts("P0087", kind = EngineKind.DIESEL)
        Measure.speedUp = 5.0; val r3 = Measure.run(e3, t("koeo_rail"), df); Measure.speedUp = 20.0; ok("디젤은 끄면 레일 압력이 빠짐", r3.outcome == "ok", r3)
        val (c4, e4) = link(FakeElm327.Quirks(diesel = true, railStuck = true, dpfOff = 1.8)); c4.demoEngine = DemoCar.Engine.OFF
        val r4 = Measure.run(e4, t("koeo_rail"), df); val d4 = Measure.run(e4, t("koeo_dpf"), df); ok("안 떨어지는 레일 센서와 0 이 아닌 차압 센서를 잡음", r4.outcome == "off" && d4.outcome == "off", "$r4 $d4")
        val (c5, e5) = link(FakeElm327.Quirks()); c5.demoRest(); c5.demoEngine = DemoCar.Engine.CRANK; c5.demoCrank()
        ok("크랭킹 회전수 풀이", Measure.crankRpmOutcome(listOf(0.0, 0.0, 210.0, 240.0, 0.0), listOf(12.5, 12.5, 12.5, 10.4)).outcome == "ok" && Measure.crankRpmOutcome(List(10) { 0.0 }, listOf(12.5, 12.5, 12.5, 10.3)).outcome == "none" && Measure.crankRpmOutcome(List(10) { 0.0 }, List(8) { 12.5 }).outcome == null, null)
        Measure.speedUp = 1.0
        ok("하룻밤 식은 온도 견주기", Measure.coldOutcome(12.0, 11.0, null).outcome == "ok" && Measure.coldOutcome(-20.0, 12.0, 13.0).outcome == "ect" && Measure.coldOutcome(12.0, 60.0, 11.0).outcome == "iat" && Measure.coldOutcome(74.0, 24.0, 18.0).outcome == null, null)
        ok("급가속 산소센서", Measure.snapOutcome(listOf(0.1, 0.8, 0.5, 0.05, 0.82, 0.2), listOf(750.0, 2600.0, 2200.0, 1100.0, 2500.0, 900.0)).outcome == "ok" && Measure.snapOutcome(List(8) { 0.45 }, listOf(750.0, 2600.0, 900.0, 800.0, 2300.0, 800.0, 760.0, 750.0)).outcome == "stuck" && Measure.snapOutcome(List(8) { 0.45 }, List(8) { 750.0 }).outcome == null, null)
        ok("촉매 앞뒤 견주기", Measure.catOutcome(Stat(30, 0.1, 0.85, 0.45, 0.3), Stat(30, 0.15, 0.8, 0.5, 0.25)).outcome == "swing" && Measure.catOutcome(Stat(30, 0.1, 0.85, 0.45, 0.3), Stat(30, 0.62, 0.72, 0.68, 0.03)).outcome == "ok" && Measure.catOutcome(null, Stat(30, 0.45, 0.45, 0.45, 0.0)).outcome == "flat", null)
        ok("연료 압력 버티기", Measure.holdOutcome(5000.0, 4900.0, 4700.0).outcome == "ok" && Measure.holdOutcome(5000.0, 4600.0, 1200.0).outcome == "drop" && Measure.holdOutcome(400.0, 380.0, 300.0).outcome == null, null)

        println("== 값끼리 견주기")
        fun ev(f: Facts) = f.let { DiagSession(it).all() }.flatMap { it.evidence }.map { it.text }
        val lean = facts("P0300").copy(idle = mapOf("rpm" to st(720.0, 12.0), "coolant" to st(90.0), "stft1" to st(1.0), "ltft1" to st(2.0), "speed" to st(0.0)), freezeDtc = "P0300", freeze = mapOf("rpm" to 3400.0, "load" to 82.0, "speed" to 90.0, "coolant" to 90.0, "stft1" to 14.0, "ltft1" to 6.0))
        ok("고장 순간에만 희박했으면 연료 공급을 의심", ev(lean).any { "힘을 쓸 때만" in it }, ev(lean))
        val mafLow = facts("P0171").copy(idle = mapOf("rpm" to st(720.0, 12.0), "coolant" to st(90.0), "iat" to st(30.0), "map" to st(33.0), "maf" to st(1.5), "speed" to st(0.0), "stft1" to st(6.0), "ltft1" to st(18.0)))
        ok("공기량과 흡기압이 서로 안 맞는 걸 앎", ev(mafLow).any { "계산한 값의" in it } && ev(mafLow.copy(idle = mafLow.idle + ("maf" to st(3.2)))).none { "계산한 값의" in it }, ev(mafLow))
        ok("공기량 계산이 맞음(2.0L 720rpm 33kPa 30도 ≈ 4.5g/s)", Rules.airModel(720.0, 33.0, 30.0, 2.0) in 4.3..4.8, Rules.airModel(720.0, 33.0, 30.0, 2.0))

        println("== 내 기록에서 배우기")
        ok("적은 말에서 원인 알아보기", Learned.identify("3번 점화코일 교체") == "coil" && Learned.identify("흡기 매니폴드 개스킷 누설") == "vleak" && Learned.identify("서모스탯 열림 고착") == "thermo" && Learned.identify("잘 모르겠음") == null, listOf("3번 점화코일 교체", "흡기 매니폴드 개스킷 누설", "서모스탯 열림 고착").map { Learned.identify(it) })
        fun rc(cause: String, model: String, ok: Boolean = true) = RepairCase("r$cause$model", 0, "KMHXX81CBMU", "현대", model, 2021, 80000, listOf("P0171"), "", "", "", cause, verified = ok)
        val past = Learned.from(listOf(rc("퍼지 밸브 열림 고착", "아반떼"), rc("퍼지 밸브", "아반떼"), rc("MAF 센서 오염", "쏘나타")), kb, "현대", "아반떼 CN7", "", EngineKind.GASOLINE)
        val base = DiagSession(facts("P0171")).all().first(); val taught = DiagSession(facts("P0171").copy(past = past)).all().first()
        ok("같은 차 같은 코드의 경험이 순위에 들어감", past.size == 3 && past.count { it.sameModel } == 2 && taught.candidates.first { it.id == "purge" }.p > base.candidates.first { it.id == "purge" }.p * 2 && taught.evidence.any { "내 정비 기록" in it.text && "같은 차종 2대" in it.text }, taught.evidence.map { it.text })
        ok("한 번 겪은 일로 확정하지는 않음", DiagSession(facts("P0171").copy(past = listOf(Past("purge", setOf("lean"), true, true)))).all().first().let { !it.settled && it.top.id != "purge" }, null)
        val again = RepairCase.fromMap(Json.parse(Json.stringify(rc("", "아반떼").copy(cause = "purge").toMap())).obj()); ok("확인한 원인이 기록에 남음", again.cause == "purge" && Learned.from(listOf(again), kb).single().cause == "purge", again)

        trip(ok)
        speed(ok)

        println("== 묻고 답하기")
        val craft = Craft.default
        ok("앞 질문을 이어 묻는 말", Advisor.notesFor("그걸 안 갈면 어떻게 되는데?", null, null, 2, before = "브레이크액은 언제 갈아야 해요?").any { "브레이크액" in it.title }, null)
        ok("'갈아도 돼?' 를 이미 갈았다는 말로 듣지 않음", "이미 새것으로" !in Advisor.question(null, null, "점화코일부터 갈아도 돼?", null, "", 2).user && "이미 새것으로" in Advisor.question(null, null, "코일 갈아도 그대로야", null, "", 2).user, null)
        val upkeep = listOf("배터리 몇 년 써?" to "배터리 수명", "플러그 몇 키로에 갈아?" to "점화플러그 교환 시기", "미션오일 언제 갈아?" to "변속기", "에어컨에서 냄새나" to "에어컨 냄새", "경고등 켜졌는데 계속 타도 돼?" to "타도 되나", "코딩도 돼?" to "되는 것", "한 달 세워 뒀더니 시동이 안 걸려" to "세워 뒀을", "오토스탑이 안 돼" to "오토스톱", "중고차 살 때 뭐 봐?" to "중고차", "dpf 경고등 켜졌어 어떻게 해?" to "DPF 경고등")
        val miss = upkeep.filter { (q, want) -> Advisor.notesFor(q, null, null, 1).none { want in it.title } }; ok("관리 상식 질문이 맞는 장으로 감", miss.isEmpty(), miss.map { it.first to Advisor.notesFor(it.first, null, null, 1).map { n -> n.title } })
        ok("관리 상식은 차를 읽지 않고 답함", listOf("배터리 몇 년 써?", "플러그 몇 키로에 갈아?", "미션오일 언제 갈아?").all { Router.care(it) } && !Router.care("배터리 괜찮아?") && !Router.care("지금 몇 도야?") && Advisor.knows("엔진오일 점도는 뭘 보고 골라?"), null)
        ok("수첩 ${craft.notes.size}장", craft.notes.size >= 270, craft.notes.size)
    }

    /** 어댑터에게 몇 줄 올지 알려 주기: 값은 그대로, 읽기에만, 못 알아듣는 어댑터에서는 안 써요 */
    private fun speed(ok: (String, Boolean, Any?) -> Unit) {
        println("== 통신 속도")
        val defs = listOf("rpm", "speed", "load", "coolant", "map", "maf", "stft1", "ltft1").mapNotNull { dev.semanti.scan.core.obd.Pids.find(it) }
        fun link(q: FakeElm327.Quirks): Triple<FakeElm327, LinkBench.Count, ElmConnection> { val car = FakeElm327(quirks = q); val c = LinkBench.Count(car); val e = ElmConnection(c); AdapterCalibrator(e).run("시험") {}; c.sent.clear(); return Triple(car, c, e) }
        val (car, c, e) = link(FakeElm327.Quirks()); val o = dev.semanti.scan.core.obd.ObdService(e)
        val first = o.readPids(defs).map { it.def.key }; o.readPids(defs); c.sent.clear(); val third = o.readPids(defs).map { it.def.key }
        ok("세 번째부터 줄 수를 붙여 묻고 값은 그대로", c.sent.size == 2 && c.sent.all { it.length % 2 == 1 } && third == first && e.profile.supportsCount == true, c.sent)
        var saved: dev.semanti.scan.core.elm.AdapterProfile? = null; val (_, c2, e2) = link(FakeElm327.Quirks(noCount = true)); e2.onProfileChanged = { saved = it }; val o2 = dev.semanti.scan.core.obd.ObdService(e2)
        repeat(4) { o2.readPids(defs) }; val odd = c2.sent.count { !it.startsWith("AT") && it.length % 2 == 1 }; val last = o2.readPids(defs).map { it.def.key }
        ok("못 알아듣는 어댑터: 한 번 해 보고 안 써요", odd == 1 && last == first && saved?.supportsCount == false && dev.semanti.scan.core.elm.AdapterProfile.fromMap(saved!!.toMap()).supportsCount == false, "$odd ${saved?.supportsCount}")
        val many = listOf("rpm", "speed", "load", "coolant", "map", "maf", "stft1", "ltft1", "timing", "throttle", "ecu_voltage", "iat", "baro", "fuel_level", "runtime", "ambient", "oil_temp", "odometer").mapNotNull { dev.semanti.scan.core.obd.Pids.find(it) }; val pace = dev.semanti.scan.core.obd.PidPace()
        val rounds = List(12) { pace.next(many).map { it.key } }; val times = many.associate { d -> d.key to rounds.count { d.key in it } }
        ok("항목이 많으면 빠른 값은 매번, 느린 값은 돌아가며", rounds.all { it.map { k -> dev.semanti.scan.core.obd.Pids.find(k)!!.pid }.distinct().size <= 12 } && times.getValue("rpm") == 12 && times.getValue("maf") == 12 && times.values.all { it >= 3 } && pace.next(defs.take(4)) == defs.take(4), times)
        car.ignition = false; val off = o.readPids(defs); car.ignition = true; ok("키를 껐다 켜도 이어서 읽음", off.isEmpty() && o.readPids(defs).map { it.def.key } == first, off.size)
        c.sent.clear(); val scan = dev.semanti.scan.core.obd.FullScan(e).run(car.vin); val n1 = c.sent.size; c.sent.clear(); val again = dev.semanti.scan.core.obd.FullScan(e).run(car.vin); val n2 = c.sent.size
        fun sum(r: dev.semanti.scan.core.obd.ScanReport) = r.systems.map { Triple(it.tx, it.state, it.dtcs.map { d -> d.full }) }.sortedBy { it.first }
        ok("다시 검색은 명령이 줄고 결과는 같음(${n1} → ${n2}줄)", sum(scan) == sum(again) && n2 < n1 - 15, "$n1 $n2")
        ok("고장코드 읽기에는 줄 수를 안 붙임", c.sent.none { s -> !s.startsWith("AT") && s.length % 2 == 1 && listOf("03", "07", "0A", "19", "18", "14", "04", "2F", "31").any { s.startsWith(it) } }, c.sent.filter { it.length % 2 == 1 && !it.startsWith("AT") })
        car.unpluggedUnits = setOf("7D1"); val lost = dev.semanti.scan.core.obd.FullScan(e).run(car.vin).systems.first { it.tx == "7D1" }; car.unpluggedUnits = emptySet(); val back = dev.semanti.scan.core.obd.FullScan(e).run(car.vin).systems.first { it.tx == "7D1" }
        ok("앞서 만난 제어기의 커넥터를 빼면 응답 없음, 꽂으면 다시 나옴", lost.state == dev.semanti.scan.core.obd.SystemResult.State.NO_RESPONSE && back.state == scan.systems.first { it.tx == "7D1" }.state, "$lost / $back")
    }

    /** 정상으로 달리는 차 위에 이상을 하나씩 얹어 그것만 잡는지 봐요 */
    private fun trip(ok: (String, Boolean, Any?) -> Unit) {
        println("== 시운전 감시")
        fun drive(kind: EngineKind = EngineKind.GASOLINE, seconds: Int = 600, edit: (Double, MutableMap<String, Double>) -> Unit = { _, _ -> }): TripWatch {
            val w = TripWatch(kind); val rnd = kotlin.random.Random(3); var i = 0
            while (i < seconds * 5) { val t = i / 5.0; val phase = (t % 60)
                // 1분마다: 서 있기 10초 → 가속 12초 → 정속 25초 → 감속 13초
                val sp = when { phase < 10 -> 0.0; phase < 22 -> (phase - 10) * 6; phase < 47 -> 72.0; else -> (60 - phase) * 5.5 }; val acc = phase in 10.0..22.0
                val rpm = if (sp < 3) 720.0 else (if (acc) 1500 + (phase - 10) % 4 * 500 else 1300 + sp * 8); val v = mutableMapOf("rpm" to rpm + rnd.nextInt(-20, 21), "speed" to sp, "load" to (if (acc) 78.0 else if (sp < 3) 22.0 else 34.0) + rnd.nextInt(-3, 4), "stft1" to rnd.nextInt(-5, 6).toDouble(), "map" to (if (acc) 88.0 else 38.0) + rnd.nextInt(-3, 4), "ecu_voltage" to 14.1 + rnd.nextInt(-2, 3) / 10.0)
                if (i % 4 == 0) { v["throttle"] = if (acc) 55.0 else 16.0; v["ltft1"] = 2.0; v["maf"] = if (acc) 42.0 else if (sp < 3) 3.0 else 12.0; v["coolant"] = minOf(90.0, 40 + t * 0.2); v["iat"] = 31.0; v["fuel_sys1"] = 2.0 }
                if (kind == EngineKind.DIESEL) { v.remove("stft1"); v.remove("ltft1"); val c = if (acc) 120_000.0 else 45_000.0; v["rail_cmd"] = c; v["rail_act"] = c * 0.98; v["boost_cmd"] = if (acc) 210.0 else 118.0; v["boost_act"] = v["boost_cmd"]!! - 4 }
                edit(t, v); w.feed(t, v); i++ }
            return w }
        val good = drive(seconds = 1500); ok("멀쩡한 차 25분: 아무것도 안 잡음", good.events.isEmpty() && good.covered().first { it.first == "공회전" }.second && good.distanceKm in 8.0..25.0, good.events.map { it.title } + good.distanceKm)
        ok("멀쩡한 디젤도", drive(EngineKind.DIESEL).events.isEmpty(), drive(EngineKind.DIESEL).events.map { it.title })
        fun only(w: TripWatch, kind: String) = w.events.map { it.kind } == listOf(kind)
        val fuel = drive { t, v -> if (t > 300 && v["load"]!! > 60) v["stft1"] = 19.0 }; ok("힘쓸 때만 희박 → 연료 공급", only(fuel, "lean_load") && fuel.events[0].times > 1 && fuel.events[0].weights["lpump"]!! > 1, fuel.events.map { it.title to it.times })
        val vac = drive { t, v -> if (t > 300 && v["speed"]!! < 3) v["stft1"] = 16.0 }; ok("서 있을 때만 희박 → 흡기 누설", only(vac, "lean_idle") && vac.events[0].weights["vleak"]!! > 0.8, vac.events.map { it.title })
        val drop = drive { t, v -> if (t in 200.0..200.1 || t in 320.0..320.1) v["rpm"] = 0.0 }; ok("달리다 회전수가 한 번 끊김 → 크랭크 신호", only(drop, "crank_drop") && drop.events[0].times == 2 && drop.events[0].clip.size > 20, drop.events.map { it.title to it.times })
        val wire = drive { t, v -> if (t in 400.0..400.7 && "coolant" in v) v["coolant"] = -40.0 }; ok("수온이 한 번 -40 → 센서 배선", only(wire, "ect_drop"), wire.events.map { it.title })
        val fan = drive { t, v -> if (t > 420 && "coolant" in v) v["coolant"] = if (v["speed"]!! < 20) 114.0 else 99.0 }; ok("서 있을 때만 과열 → 냉각팬", fan.events.any { it.kind == "overheat" && it.weights["fan"]!! > 1 && it.severe }, fan.events.map { it.title })
        val stat = drive { t, v -> if (t > 420 && "coolant" in v) v["coolant"] = if (v["speed"]!! > 40) 66.0 else 84.0 }; ok("달리면 식음 → 서모스탯", stat.events.any { it.kind == "cool_drop" }, stat.events.map { it.title })
        val alt = drive { t, v -> if (t > 200) v["ecu_voltage"] = 11.9 }; ok("달리는데 12V 아래 → 충전", only(alt, "volt_low"), alt.events.map { it.title })
        val rail = drive(EngineKind.DIESEL) { t, v -> if (t > 200 && v["rail_cmd"]!! > 100_000) v["rail_act"] = 84_000.0 }; ok("디젤 가속 때 레일 압력 모자람", only(rail, "rail_low"), rail.events.map { it.title })
        val boost = drive(EngineKind.DIESEL) { t, v -> if (t > 200 && v["boost_cmd"]!! > 180) v["boost_act"] = 150.0 }; ok("디젤 과급 모자람", only(boost, "boost_low"), boost.events.map { it.title })
        // 달리다 뚝 꺼짐 / 연료가 모자라 꺼짐
        val dead = drive(seconds = 158) { t, v -> if (t > 155) v["rpm"] = 0.0 }; ok("달리다 뚝 꺼짐 → 크랭크 센서·전원", dead.events.lastOrNull()?.let { it.kind == "stall" && it.weights["cranksens"]!! > 0.8 && it.family == "s_stall" } == true, dead.events.map { it.title })
        val dry = drive(seconds = 158) { t, v -> if (t > 147) v["stft1"] = 24.0; if (t > 155) v["rpm"] = 0.0 }; ok("희박해지다 꺼짐 → 연료펌프", dry.events.lastOrNull()?.let { it.kind == "stall" && it.weights["lpump"]!! > 1 } == true, dry.events.map { it.title })
        val stop = drive(seconds = 125) { t, v -> if (t > 121) v["rpm"] = 0.0 }; ok("서 있다가 끈 것은 고장이 아님", stop.events.isEmpty(), stop.events.map { it.title })
        val m = TripWatch(EngineKind.GASOLINE).apply { feed(0.0, mapOf("rpm" to 2400.0, "load" to 72.0, "speed" to 60.0)); misfire(1.0, mapOf(1 to 0, 2 to 1, 3 to 5, 4 to 0)) }; val e = m.misfire(20.0, mapOf(1 to 0, 2 to 1, 3 to 41, 4 to 1))
        ok("달리는 동안 는 실화만 셈", e != null && "3번" in e.title && "+36" in e.value && m.misfire(40.0, mapOf(1 to 0, 2 to 1, 3 to 41, 4 to 1)) == null, e)
        val f = facts().copy(idle = mapOf("rpm" to st(720.0), "coolant" to st(90.0)), trip = fuel.events); val s = DiagSession(f)
        ok("코드가 없어도 시운전에서 잡은 것으로 진단", s.problems.any { p -> p.families.any { it.id == "lean" } } && s.all().first().let { v -> v.evidence.any { it.text.startsWith("시운전: 힘을 쓸 때") } && v.top.id in setOf("lpump", "ffilter") }, s.all().map { it.top.name to it.evidence.map { e -> e.text } })
        val back = TripEvent.fromMap(Json.parse(Json.stringify(fuel.events[0].toMap())).obj()); ok("시운전 기록 저장", back.kind == "lean_load" && back.weights == fuel.events[0].weights && back.clip.size == fuel.events[0].clip.size, back.kind)
    }
}
