package dev.semanti.scan.core

import dev.semanti.scan.core.community.RepairCase
import dev.semanti.scan.core.data.ObdEx
import dev.semanti.scan.core.diag.Advisor
import dev.semanti.scan.core.diag.Answer
import dev.semanti.scan.core.diag.Cluster
import dev.semanti.scan.core.diag.CodeFact
import dev.semanti.scan.core.diag.Common
import dev.semanti.scan.core.diag.Craft
import dev.semanti.scan.core.diag.DiagSession
import dev.semanti.scan.core.diag.Facts
import dev.semanti.scan.core.diag.Kb
import dev.semanti.scan.core.diag.Learned
import dev.semanti.scan.core.diag.Measure
import dev.semanti.scan.core.diag.Past
import dev.semanti.scan.core.diag.ProblemView
import dev.semanti.scan.core.diag.Replaced
import dev.semanti.scan.core.diag.Router
import dev.semanti.scan.core.diag.Rules
import dev.semanti.scan.core.diag.Stat
import dev.semanti.scan.core.diag.TripEvent
import dev.semanti.scan.core.diag.TripWatch
import dev.semanti.scan.core.diag.Shot
import dev.semanti.scan.core.diag.Trip
import dev.semanti.scan.core.diag.Usual
import dev.semanti.scan.core.elm.AdapterCalibrator
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.obd.DtcText
import dev.semanti.scan.core.obd.EngineGuess
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.SensorDiagnosis
import dev.semanti.scan.core.sim.DemoCar
import dev.semanti.scan.core.sim.FakeElm327
import dev.semanti.scan.core.vehicle.Brand

/** 똑똑한 진단: 갈라 주는 확인 시험, 시동 끄고 재는 시험, 내 기록에서 배우기, 시운전 감시 */
object SmartTest {
    private fun st(v: Double, sp: Double = 0.0) = Stat(24, v - sp, v + sp, v, sp / 1.6)
    private fun code(c: String, state: String = "확정") = CodeFact(c, c, state, "7E0", "엔진 ECM", dev.semanti.scan.core.obd.DtcText.describe(c))
    private fun facts(vararg c: String, kind: EngineKind = EngineKind.GASOLINE) = Facts("시험차", EngineGuess(kind, "시험"), 2.0, 90_000, c.map { code(it) }, answered = setOf("7E0"), adapterV = 14.1)

    private fun usual(ok: (String, Boolean, Any?) -> Unit) {
        val day = 86_400_000L; val now = 400 * day
        fun idle(map: Double = 32.0, trim: Double = 2.0, maf: Double = 2.6, volt: Double = 14.1, rpm: Double = 720.0, thr: Double = 14.0) = mapOf("rpm" to st(rpm), "coolant" to st(90.0), "speed" to st(0.0), "map" to st(map), "maf" to st(maf), "stft1" to st(0.5), "ltft1" to st(trim - 0.5), "ecu_voltage" to st(volt), "throttle" to st(thr), "timing" to st(8.0))
        fun car(i: Map<String, Stat> = idle(), vararg c: String) = facts(*c).copy(idle = i)
        fun shot(f: Facts, id: String, d: Int, g: String = "K5") = Usual.shot(f, id, g, now - d * day)!!
        val mine = listOf(shot(car(idle(31.5)), "A", 40), shot(car(idle(32.0)), "A", 20), shot(car(idle(32.5)), "A", 5))
        fun cmp(f: Facts, l: List<Shot>, id: String = "A") = Usual.compare(f, l, id, "K5", now)
        ok("평소와 같으면 아무 말 안 함(에어컨 정도의 차이도)", cmp(car(idle(36.0, 5.0, 3.1, 13.8, 760.0, 16.0)), mine).isEmpty(), cmp(car(idle(36.0, 5.0, 3.1, 13.8, 760.0, 16.0)), mine))
        val up = cmp(car(idle(map = 42.0, trim = 11.0)), mine)
        ok("범위 안이어도 평소보다 벌어진 값을 찾음", up.map { it.key }.toSet() == setOf("map", "trim") && up.all { it.mine && it.n == 3 }, up.map { it.title + it.detail })
        ok("말이 자연스러움", up.first { it.key == "map" }.let { it.title == "흡기압이 평소보다 높아요" && it.detail == "지금 42kPa · 평소 32kPa (5주 전부터 3번 잰 값)" } && up.first { it.key == "trim" }.detail.startsWith("지금 +11%"), up.map { it.title + " / " + it.detail })
        val peers = listOf(shot(car(idle(31.0)), "B", 100), shot(car(idle(33.0)), "C", 3), shot(car(idle(60.0)), "D", 3, "그랜저"))
        ok("처음 보는 차는 같은 차종의 멀쩡한 차와 견줌", cmp(car(idle(map = 46.0)), peers).single().let { !it.mine && it.n == 2 && it.usual == 32.0 && "다른 2대" in it.detail }, cmp(car(idle(map = 46.0)), peers).map { it.detail })
        ok("다른 차종과는 견주지 않음", cmp(car(idle(map = 46.0)), peers.takeLast(1)).isEmpty(), null)
        ok("방금 잰 값은 평소가 아님", cmp(car(idle(map = 46.0)), listOf(Usual.shot(car(), "A", "K5", now - 60_000)!!)).isEmpty(), null)
        ok("아플 때 값은 평소로 안 씀", cmp(car(idle(map = 32.0)), listOf(shot(car(idle(map = 46.0), "P0171"), "A", 9))).isEmpty() && !shot(car(idle(), "P0171"), "A", 9).clean && shot(car(), "A", 9).clean, null)
        ok("데워지지 않았거나 달리는 중이면 안 견줌", Usual.shot(car(idle() + ("coolant" to st(40.0))), "A", "K5", now) == null && Usual.shot(car(idle() + ("speed" to st(50.0))), "A", "K5", now) == null && Usual.shot(facts(), "A", "K5", now) == null, null)
        ok("회전수가 다르면 흡기압은 안 견줌", cmp(car(idle(map = 42.0, rpm = 900.0)), mine).none { it.key == "map" } && cmp(car(idle(rpm = 900.0)), mine).any { it.key == "rpm" }, cmp(car(idle(map = 42.0, rpm = 900.0)), mine).map { it.key })
        // 근거로: 같은 코드라도 평소와 달라진 값이 순위를 바꿈
        val before = DiagSession(car(idle(trim = 9.0), "P0171")).all().first().candidates.associate { it.id to it.p }
        val f2 = car(idle(trim = 9.0, maf = 1.6), "P0171"); val v2 = DiagSession(f2.copy(usual = cmp(f2, mine))).all().first(); val after = v2.candidates.associate { it.id to it.p }
        ok("평소보다 공기량이 적게 나오면 공기량 센서 의심이 커짐", after.getValue("maf") > before.getValue("maf") * 1.25 && v2.evidence.any { "평소보다" in it.text }, listOf(before["maf"], after["maf"]) + v2.evidence.map { it.text })
        val drift = car(idle(map = 42.0)).let { it.copy(usual = cmp(it, mine)) }
        ok("달라진 값은 새 평소로 삼지 않음(조금씩 나빠지는 걸 놓치지 않게)", !Usual.clean(drift) && cmp(car(idle(map = 42.0)), Usual.add(mine, Usual.shot(drift, "A", "K5", now - day)!!)).any { it.key == "map" }, null)
        ok("'지금 값이 정상'이라고 하면 그때부터 새 기준", Usual.accept(mine + peers, drift, "A", "K5", now - day).let { l -> l.count { it.car == "A" } == 1 && l.any { it.car == "B" } && cmp(car(idle(map = 42.0)), l).isEmpty() && cmp(car(idle(map = 30.0)), l).any { it.key == "map" && !it.up } }, null)
        ok("AI 와 Claude 에게도 넘어감", DiagSession(f2.copy(usual = cmp(f2, mine))).toMap()["changedFromUsual"].arr().isNotEmpty(), null)
        val back = Json.parse(Json.stringify(mine.map { it.toMap() })).arr().mapNotNull { Shot.of(it.obj()) }
        ok("평소 값: 저장했다 읽어도 같음", back == mine, back)
        var all = emptyList<Shot>(); for (d in 60 downTo 1) all = Usual.add(all, shot(car(idle(30.0 + d % 3)), "A", d)); all = Usual.add(all, Usual.shot(car(), "A", "K5", now)!!); all = Usual.add(all, Usual.shot(car(idle(33.0)), "A", "K5", now + 60_000)!!)
        ok("평소 값: 차마다 최근 것과 맨 처음 것만 남기고, 잇달아 잰 것은 하나로", all.size == 9 && all.minOf { it.at } == now - 60 * day && all.count { it.at >= now } == 1, all.map { (now - it.at) / day })
        val die = facts(kind = EngineKind.DIESEL).copy(idle = mapOf("rpm" to st(800.0), "coolant" to st(88.0), "dpf_dp" to st(0.9), "rail_act" to st(30_000.0), "maf" to st(11.0)))
        val dd = Usual.compare(die.copy(idle = die.idle + ("dpf_dp" to st(3.4))), listOf(Usual.shot(die, "T", "포터", now - 30 * day)!!), "T", "포터", now)
        ok("디젤: DPF 차압이 배로 늘면 알려 줌", dd.single().let { it.key == "dpf_dp" && it.family == "dpf" }, dd.map { it.title })
        ok("평소 값에 쓰는 원인과 고장 이름이 지식에 다 있음", Usual.names().let { (c, fam) -> c.all { it in Kb.default.causes } && fam.all { it in Kb.default.byId } }, Usual.names())
    }

    /** 코드 번호를 고장으로 잇는 길: 제조사마다 다른 뜻, 번호에 A~F 가 든 코드, 묶음이 없는 코드 */
    private fun codes(ok: (String, Boolean, Any?) -> Unit) {
        val kb = Kb.default; val g = EngineKind.GASOLINE
        fun fam(c: String, b: Brand?, k: EngineKind = g): List<String> = try { DtcText.brand = { b }; kb.familiesOf(c, k).map { it.id } } finally { DtcText.brand = null }
        ok("다른 제조사의 전용 코드에 현대·기아 뜻을 붙이지 않음", fam("C1201", Brand.TOYOTA).isEmpty() && fam("P1690", Brand.VOLKSWAGEN).isEmpty() && fam("P1326", Brand.NISSAN).isEmpty() && fam("C1201", Brand.HYUNDAI) == listOf("wss") && fam("P1326", Brand.KIA) == listOf("hkknock") && fam("P1326", null) == listOf("hkknock"),
            listOf(fam("C1201", Brand.TOYOTA), fam("P1690", Brand.VOLKSWAGEN), fam("P1326", Brand.NISSAN), fam("C1201", Brand.HYUNDAI)))
        val named = mapOf(("P1744" to Brand.FORD) to "tcc", ("P1299" to Brand.FORD) to "overheat", ("P1233" to Brand.FORD) to "fpump", ("P1415" to Brand.CHEVROLET) to "secair", ("P1494" to Brand.CHRYSLER) to "evpump", ("P1217" to Brand.INFINITI) to "overheat", ("P1354" to Brand.BMW) to "misfire", ("P1455" to Brand.MAZDA) to "flevel", ("P1713" to Brand.MAZDA) to "ttemp", ("P1120" to Brand.TOYOTA) to "pedal", ("P1217" to Brand.NISSAN) to "overheat")
        val got = named.keys.associateWith { (c, b) -> fam(c, b).firstOrNull() }
        ok("다른 제조사 전용 코드는 공개된 이름으로 고장을 찾음", got == named, got.filter { named[it.key] != it.value })
        fun name(c: String, b: Brand?) = try { DtcText.brand = { b }; DtcText.describe(c) } finally { DtcText.brand = null }
        ok("포드 뜻을 다른 제조사 코드의 뜻처럼 보여 주지 않음", listOf(Brand.TOYOTA, Brand.BMW, Brand.KIA, Brand.HONDA, null).all { "제조사 전용" in name("C1198", it) } && "제조사 전용" !in name("C1198", Brand.FORD), listOf(name("C1198", Brand.TOYOTA), name("C1198", Brand.FORD)))
        val craft = dev.semanti.scan.core.diag.Craft.default; val volts = listOf("hvsupply", "hvcell", "hviso", "hvcool", "hvil", "hvcont", "inverter", "drvmotor", "obc", "evse")
        ok("하이브리드 차에도 고전압 정비 수첩이 이어지고, 휘발유 차에는 안 섞임", listOf(EngineKind.HYBRID, EngineKind.EV).all { k -> volts.all { craft.byCause(it, k).isNotEmpty() } } && volts.flatMap { craft.byCause(it, g) }.none { it.fuel == dev.semanti.scan.core.diag.FuelCond.EV } && craft.search("하이브리드 12V 방전", 1, EngineKind.HYBRID).first().note.title == "하이브리드 12V 방전", volts.filter { craft.byCause(it, EngineKind.HYBRID).isEmpty() })
        fun case(note: String, codes: List<String>, k: EngineKind = g) = DiagSession(facts(*codes.toTypedArray(), kind = k).copy(note = note)).all().first()
        val after = case("엔진 윗부분을 수리한 뒤부터 떨려요", listOf("P0171")); val plain = case("", listOf("P0171"))
        ok("고친 뒤부터라고 하면 조립·품번을 의심하고 확인 시험을 권함", after.candidates.take(4).any { it.id == "wrongpart" } && after.tests.any { it.test.id == "part_no" || it.test.id == "recent_part" } && plain.candidates.none { it.id == "wrongpart" }, after.candidates.take(5).map { it.name } to after.tests.take(6).map { it.test.id })
        ok("디젤의 공기 누설은 흡기 진공이 아니라 과급 호스로", case("", listOf("P0101"), EngineKind.DIESEL).candidates.map { it.id }.let { "boostleak" in it && "vleak" !in it }, null)
        ok("디젤이면 디젤 묶음으로", fam("P1354", Brand.BMW, EngineKind.DIESEL) == listOf("misfired"), fam("P1354", Brand.BMW, EngineKind.DIESEL))
        ok("C0040 은 GM 에서만 휠 센서, 다른 제조사는 브레이크 페달 스위치", fam("C0040", Brand.CHEVROLET) == listOf("wss") && fam("C0040", Brand.FORD) == listOf("bsw") && fam("C0040", null) == listOf("wss") && try { DtcText.brand = { Brand.FORD }; "휠" !in DtcText.describe("C0040") } finally { DtcText.brand = null }, fam("C0040", Brand.FORD))
        val hex = mapOf("P030A" to "coilckt", "P262B" to "ecu", "P023F" to "fpump", "P0719" to "bsw", "P0B38" to "hvcoolf", "P0BE5" to "motorinv", "P0195" to "oiltemp", "P076F" to "tslip", "P214E" to null, "P007A" to null, "P0B4A" to "hvbat", "P068C" to "glow", "P020A" to null, "P275A" to "ttemp", "C0051" to "sas", "C0044" to "bpress")
        val bad = hex.filter { (c, f) -> kb.familiesOf(c, if (f == "glow") EngineKind.DIESEL else g).map { it.id }.let { l -> if (f == null) l.isNotEmpty() else l != listOf(f) } }.keys
        ok("번호에 A~F 가 든 코드가 엉뚱한 묶음에 안 들어감", bad.isEmpty(), bad.map { it to kb.familiesOf(it, g).map { f -> f.id } })
        val loose = ObdEx.codes().filter { c -> EngineKind.entries.none { kb.familiesOf(c, it).isNotEmpty() } }; val rich = loose.count { Common.causes(it).size >= 2 }
        ok("묶음이 없는 표준 코드 ${loose.size}개 가운데 95% 이상은 그 코드의 원인이 둘 넘게 나옴", loose.size in 3000..6000 && rich >= loose.size * 0.95, rich)
        val p = DiagSession(facts("P05EB", "P05EC")).all()
        ok("모르는 코드도 같은 부품이면 한 문제로", DiagSession(facts("P0E16", "P0E17", kind = EngineKind.EV)).all().size == 1 && p.isNotEmpty(), DiagSession(facts("P0E16", "P0E17", kind = EngineKind.EV)).problems.map { it.title })
        val v = DiagSession(facts("P2A8E")).all().first()
        ok("공개 사전으로 만든 문제에도 확인 시험이 나옴", v.problem.families.single().id == "g_P2A8E" && v.candidates.size >= 3 && v.tests.size >= 3 && v.candidates.none { "{t}" in it.name || it.name.any { c -> c in 'a'..'z' } }, v.candidates.map { it.name })
        ok("번호에서 실린더를 읽음", listOf("P219D", "P02EF", "P06BA", "P02CE", "P0302", "P0202").all { Cluster.cylinderOf(it) == 2 } && Cluster.cylinderOf("P2101") == null && Cluster.cylinderOf("C0302") == null, listOf("P219D", "P02EF", "P06BA", "P02CE").map { Cluster.cylinderOf(it) })
        val both = DiagSession(facts("P0016", "P0018")).all().first(); val single = DiagSession(facts("P0016")).all().first()
        fun pct(v: ProblemView, id: String) = v.candidates.firstOrNull { it.id == id }?.p ?: 0.0
        ok("두 뱅크가 함께 어긋나면 공통인 크랭크 톤 휠을 더 의심", pct(both, "tonering") > pct(single, "tonering") * 2 && pct(both, "phaser") < pct(single, "phaser"), both.candidates.take(4).map { "${it.id} ${it.pct}" })
        val r = BulletinBench.sets.flatten().map { BulletinBench.rank(it) }
        ok("제조사 회보 사례 ${r.size}건: 3순위 안 75% 이상, 후보에 없음 10% 이하", r.count { it in 1..3 } >= r.size * 0.75 && r.count { it == 0 } <= r.size * 0.10, BulletinBench.report(r))
    }

    fun run(ok: (String, Boolean, Any?) -> Unit) {
        val kb = Kb.default
        println("== 코드를 고장으로 잇기")
        codes(ok)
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

        println("== 평소 값과 견주기")
        usual(ok)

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

        println("== 이미 바꾼 부품")
        fun rep(note: String, vararg codes: String) = facts(*codes).copy(note = note).let { f -> val s = DiagSession(f); Replaced.from(note, s.all().first().candidates.map { it.key }) to s.all().first() }
        ok("손님 말에서 이미 바꾼 부품을 알아들음", rep("퍼지 밸브랑 플러그 갈았는데 그대로예요", "P0300").first.toSet() == setOf("purge", "plug") && rep("코일 새걸로 바꿨는데 계속 떨려요", "P0303").first == listOf("coil") && rep("MAF 센서 교체 후에도 또 떠요", "P0171").first == listOf("maf"), listOf(rep("퍼지 밸브랑 플러그 갈았는데 그대로예요", "P0300").first, rep("코일 새걸로 바꿨는데 계속 떨려요", "P0303").first, rep("MAF 센서 교체 후에도 또 떠요", "P0171").first))
        ok("묻는 말·오래된 교환·바꾼 뒤 생긴 일은 '바꿔도 그대로'가 아님", listOf("점화코일부터 갈아도 돼?", "플러그 교환한 지 오래됐어요", "플러그 갈고 나서 떨려요", "코일을 갈아야 하나요?").all { rep(it, "P0300").first.isEmpty() }, listOf("점화코일부터 갈아도 돼?", "플러그 교환한 지 오래됐어요", "플러그 갈고 나서 떨려요").map { rep(it, "P0300").first })
        val told = rep("퍼지 밸브 갈았는데 그대로예요", "P0443").second; val plainV = DiagSession(facts("P0443")).all().first(); ok("바꾼 부품은 뒤로, 배선과 제어기는 앞으로", told.top.key == "_wire@evpurge" && told.candidates.first { it.key == "_ecu@evpurge" }.p > plainV.candidates.first { it.key == "_ecu@evpurge" }.p * 2 && told.candidates.any { it.id == "purge" }, told.candidates.map { "${it.key} ${it.pct}" })
        val sw = DiagSession(facts("P0340")).let { s -> val p = s.problems.first().id; listOf("same", "fixed").map { o -> s.answer(Answer(p, "swap:camsens", o)).view(p) } }
        ok("'고쳐졌어요' 면 확인되고 '그대로'면 확인되지 않음", sw[1].top.id == "camsens" && sw[1].top.confirmed && sw[0].top.id != "camsens" && !sw[0].top.confirmed && sw[0].done.single().first.title == "캠축 위치센서는 이미 바꾸거나 고쳐 봤어요" && sw[0].candidates.first { it.id == "_wire" }.reasons.any { it.text == "캠축 위치센서는 바꾸거나 고쳐도 그대로였어요" }, sw.map { it.top.name to it.done.map { d -> d.first.title } } to sw[0].candidates.take(3).map { it.reasons.map { r -> r.text } })
        ok("고장 이름에서 부품 이름만 뗌", listOf("점화코일 불량", "퍼지 밸브(PCSV) 열림 고착", "인젝터 막힘·분사 불량", "흡기 누설(진공 호스·매니폴드 개스킷)", "저압 연료펌프 약함", "스로틀 바디 카본").map { Replaced.part(it) } == listOf("점화코일", "퍼지 밸브", "인젝터", "흡기 누설", "저압 연료펌프", "스로틀 바디 카본"), kb.causes.values.map { Replaced.part(it.name) })
        ok("배선처럼 부품마다 따로인 것도 적을 수 있음", kb.test("swap:_wire@cam")!!.let { it.title.startsWith("캠축 위치센서 배선") && it.outcomes[1].effects == mapOf("_wire@cam" to 4.2) } && kb.test("swap:없는것") == null, kb.test("swap:_wire@cam"))
        println("== 실제로 고친 사례")
        val real = RealBench.cases.map { RealBench.score(it) }; EngineKind.current = EngineKind.GASOLINE
        ok("공개된 실제 사례 ${real.size}건: 끝까지 찾음 90% 이상, 3순위 안 70% 이상, 엉뚱한 확정 없음", real.size >= 60 && real.count { it.solved } >= real.size * 0.9 && real.count { it.first <= 3 } >= real.size * 0.70 && real.none { it.wrong != null }, RealBench.report(real))
        val quiet = Facts("시험차", EngineGuess(EngineKind.GASOLINE, "x"), 2.0, symptom = "s_nostart", answered = setOf("7D1", "7A0"), silent = setOf("7E0")); ok("엔진 제어기만 답이 없으면 전원·접지부터", DiagSession(quiet).all().first().let { v -> v.top.id == "ecupow" && v.evidence.any { "엔진 제어기만 답이 없어요" in it.text } } && DiagSession(quiet.copy(answered = setOf("7E0", "7D1"), silent = emptySet())).all().first().top.id != "ecupow", DiagSession(quiet).all().first().candidates.take(3).map { it.name })
        val lone = facts("P0303", "P0171").copy(symptom = "s_nostart", misfire = mapOf(1 to 2, 2 to 1, 3 to 60, 4 to 3)); ok("한 실린더 실화와 '시동 안 걸림'은 묶지 않고, 손님이 말한 증상을 앞에", DiagSession(lone).let { s -> val v = s.all().first(); s.problems.size == 2 && v.problem.symptom == "s_nostart" && v.problem.codes.isEmpty() && v.candidates.take(3).none { it.id in setOf("coil", "plug") } && v.tests.any { it.test.id == "crank_rpm" } } && DiagSession(facts("P0300", "P0171").copy(symptom = "s_nostart")).problems.size == 1 && DiagSession(facts("P0303").copy(symptom = "s_lowpower")).problems.size == 1, DiagSession(lone).all().map { v -> v.problem.title to v.candidates.take(5).map { "${it.key} ${it.pct}" } })
        fun weak(car: String) = DiagSession(Facts(car, EngineGuess(EngineKind.GASOLINE, "x"), 2.0, symptom = "s_lowpower")).all().first().candidates.first { it.id == "boostleak" }.p
        ok("터보가 없는 차에서는 과급 호스를 의심하지 않음", weak("현대 쏘나타 DN8 가솔린 2.0 (스마트스트림 G2.0 MPi)") < 0.01 && weak("현대 쏘나타 DN8 가솔린 1.6 터보") > 0.09 && weak("현대") in 0.02..0.09, listOf(weak("현대 쏘나타 DN8 가솔린 2.0 (스마트스트림 G2.0 MPi)"), weak("현대 쏘나타 DN8 가솔린 1.6 터보"), weak("현대")))

        trip(ok)
        speed(ok)

        println("== 묻고 답하기")
        val craft = Craft.default
        ok("앞 질문을 이어 묻는 말", Advisor.notesFor("그걸 안 갈면 어떻게 되는데?", null, null, 2, before = "브레이크액은 언제 갈아야 해요?").any { "브레이크액" in it.title }, null)
        val fluid = Advisor.notesFor("브레이크액은 언제 갈아야 해요?", null, null, 1); ok("제일 작은 모델이 한 줄로 끝내면 수첩의 현장 요령을 덧붙임", fluid.isNotEmpty() && Advisor.fill("2년이나 4만 km 마다 갈아요.", fluid, 1).let { it.startsWith("2년이나 4만 km 마다 갈아요.\n\n") && fluid.first().trap in it } && Advisor.fill("2년이나 4만 km 마다 갈아요.", fluid, 2) == "2년이나 4만 km 마다 갈아요." && Advisor.fill("", fluid, 1) == "", Advisor.fill("2년이나 4만 km 마다 갈아요.", fluid, 1))
        ok("부품을 바꿀지 묻는 말은 제일 작은 모델에게 맡기지 않음", listOf("점화코일부터 갈아도 돼?", "디스크 갈면 끝나?", "센서 교체하면 고쳐질까?").all { Advisor.verbatim(it, 1) && !Advisor.verbatim(it, 2) } && listOf("브레이크액은 언제 갈아야 해요?", "엔진오일 점도는 뭘 보고 골라?", "왜 떨려?").none { Advisor.verbatim(it, 1) }, listOf("점화코일부터 갈아도 돼?", "디스크 갈면 끝나?", "센서 교체하면 고쳐질까?", "브레이크액은 언제 갈아야 해요?").map { Advisor.verbatim(it, 1) })
        ok("'갈아도 돼?' 를 이미 갈았다는 말로 듣지 않음", "이미 새것으로" !in Advisor.question(null, null, "점화코일부터 갈아도 돼?", null, "", 2).user && "이미 새것으로" in Advisor.question(null, null, "코일 갈아도 그대로야", null, "", 2).user, null)
        val upkeep = listOf("배터리 몇 년 써?" to "배터리 수명", "플러그 몇 키로에 갈아?" to "점화플러그 교환 시기", "미션오일 언제 갈아?" to "변속기", "에어컨에서 냄새나" to "에어컨 냄새", "경고등 켜졌는데 계속 타도 돼?" to "타도 되나", "코딩도 돼?" to "되는 것", "한 달 세워 뒀더니 시동이 안 걸려" to "세워 뒀을", "오토스탑이 안 돼" to "오토스톱", "중고차 살 때 뭐 봐?" to "중고차", "dpf 경고등 켜졌어 어떻게 해?" to "DPF 경고등")
        val miss = upkeep.filter { (q, want) -> Advisor.notesFor(q, null, null, 1).none { want in it.title } }; ok("관리 상식 질문이 맞는 장으로 감", miss.isEmpty(), miss.map { it.first to Advisor.notesFor(it.first, null, null, 1).map { n -> n.title } })
        ok("관리 상식은 차를 읽지 않고 답함", listOf("배터리 몇 년 써?", "플러그 몇 키로에 갈아?", "미션오일 언제 갈아?").all { Router.care(it) } && !Router.care("배터리 괜찮아?") && !Router.care("지금 몇 도야?") && Advisor.knows("엔진오일 점도는 뭘 보고 골라?"), null)
        ok("수첩 ${craft.notes.size}장", craft.notes.size >= 270, craft.notes.size)
        photo(ok)
    }

    /** 사진으로 묻기: 하던 확인의 결과 가운데서 고르게 하고, 사진이 AI 에게 제 모양으로 가는지 */
    private fun photo(ok: (String, Boolean, Any?) -> Unit) {
        println("== 사진으로 묻기")
        val img = byteArrayOf(1, 2, 3); val s = DiagSession(facts("P0303")); val v = s.all().first(); val t = v.tests.first { x -> !x.test.auto && x.test.outcomes.count { it.effects.isNotEmpty() } >= 2 }; val outs = t.test.outcomes.filter { it.effects.isNotEmpty() }
        val a = Advisor.photo(s, v, "", t, 4, img); ok("하던 확인의 결과에서 고르게 함", a.image === img && a.schema != null && outs.all { it.label in a.user } && "Z." in a.user && "P0303" in a.user, a.user)
        val r = Advisor.parsePhoto("{\"seen\":\"전극이 검게 그을렸어요.\",\"pick\":\"B\"}", t); ok("고른 결과를 알아들음", r.outcome == outs[1] && r.text == "전극이 검게 그을렸어요.", r)
        ok("모르겠다·엉뚱한 답·끊긴 답이면 고르지 않음", Advisor.parsePhoto("{\"seen\":\"흐려요.\",\"pick\":\"Z\"}", t).outcome == null && Advisor.parsePhoto("그냥 글이에요.", t).let { it.outcome == null && it.text == "그냥 글이에요." } && Advisor.parsePhoto("{\"seen\":\"흐려서 안 보", t).let { it.outcome == null && it.text.startsWith("흐려서") }, null)
        val free = Advisor.photo(null, null, "이 부품 뭐야?", null, 2, img); ok("진단 없이도 물을 수 있음", free.schema == null && "이 부품 뭐야?" in free.user && Advisor.parsePhoto("점화코일이에요.", null).text == "점화코일이에요.", free.user)
        var sent = ""; var reply = "{\"content\":[{\"type\":\"text\",\"text\":\"네\"}]}"; val http = dev.semanti.scan.core.agent.HttpPost { _, _, body, _ -> sent = body; 200 to reply }; val turn = listOf(dev.semanti.scan.core.agent.Turn.User("봐 줘", "QUJD"))
        fun parts() = (Json.parse(sent).obj()["messages"] as List<*>).last().obj()["content"].let { (it as List<*>).map { p -> p.obj() } }
        dev.semanti.scan.core.agent.AnthropicBackend(http, "k").complete("s", turn, emptyList()); val c = parts(); ok("Claude 로 가는 사진", c.size == 2 && c[0]["type"] == "image" && c[0]["source"].obj()["data"] == "QUJD" && c[0]["source"].obj()["media_type"] == "image/jpeg" && c[1]["text"] == "봐 줘", sent.take(400))
        reply = "{\"choices\":[{\"message\":{\"content\":\"네\"}}]}"; dev.semanti.scan.core.agent.OpenAiCompatBackend(http, "http://x", "m").complete("s", turn, emptyList()); val g = parts(); ok("집 컴퓨터 AI 로 가는 사진", g.size == 2 && g[1]["image_url"].obj()["url"] == "data:image/jpeg;base64,QUJD" && g[0]["text"] == "봐 줘", sent.take(400))
    }

    /** 어댑터에게 몇 줄 올지 알려 주기: 값은 그대로, 읽기에만, 못 알아듣는 어댑터에서는 안 써요 */
    private fun speed(ok: (String, Boolean, Any?) -> Unit) {
        println("== 코드 없이 값만 벗어난 차")
        val oddF = facts().copy(idle = mapOf("rpm" to Stat(50, 700.0, 740.0, 720.0, 8.0), "stft1" to Stat(50, 2.0, 8.0, 5.0, 2.0), "ltft1" to Stat(50, 9.0, 9.0, 9.0, 0.0)), findings = listOf(SensorDiagnosis.Finding("연료 보정 B1", SensorDiagnosis.Level.WARN, "희박 쪽으로 보정 중이에요. 공회전에서만 크면 진공 누설", "+14%"), SensorDiagnosis.Finding("냉각수 온도", SensorDiagnosis.Level.OK, "정상이에요", "90 °C")))
        ok("저절로 문제를 세우지는 않지만 벗어난 값은 알려 주고, 누르면 원인을 좁힘", DiagSession(oddF).problems.isEmpty() && oddF.odd.size == 1 && dev.semanti.scan.core.diag.Cluster.familyOf(oddF.odd.single(), EngineKind.GASOLINE) == "lean" && DiagSession(oddF.copy(look = setOf("lean"))).all().single().let { it.problem.fromSensors && it.top.id in setOf("vleak", "maf", "pcv", "lpump") && it.tests.isNotEmpty() },
            DiagSession(oddF.copy(look = setOf("lean"))).all().map { v -> v.problem.title to v.candidates.take(4).map { it.key } })
        println("== 달리면서 잡기 권하기")
        val lean = TripWatch(EngineKind.GASOLINE).also { w -> repeat(600) { i -> w.feed(i / 5.0, mapOf("rpm" to 720.0, "speed" to 0.0, "load" to 22.0, "stft1" to 9.0, "ltft1" to 9.0, "map" to 32.0, "ecu_voltage" to 14.1, "coolant" to 90.0, "fuel_sys1" to 2.0)) } }
        val kept = Json.parse(Json.stringify(mapOf("at" to 1_800_000_000_000L, "car" to "시험차", "seconds" to 120.0, "km" to 0.0, "events" to lean.events.map { it.toMap() }))).obj()
        val drives = dev.semanti.scan.core.tools.DiagnosticTools.build(object : dev.semanti.scan.core.tools.VehicleHost { override val elm: dev.semanti.scan.core.elm.ElmConnection? get() = null; override val signalSet: dev.semanti.scan.core.vehicle.SignalSet? get() = null; override fun connect() = emptyMap<String, Any?>(); override fun status() = emptyMap<String, Any?>(); override fun testDrives() = listOf(kept) }, dev.semanti.scan.core.tools.ApprovalGate { _, _, _, _ -> false })
        val listed = drives.call("test_drive", emptyMap()); val around = drives.call("test_drive", mapOf("event" to "lean_idle")); val none = drives.call("test_drive", mapOf("event" to "없는것"))
        ok("AI 가 시운전 기록과 그 순간의 값을 읽음", !listed.isError && "서 있을 때 희박해요" in listed.text && "clip" !in listed.text && "weights" !in listed.text && !around.isError && Json.parse(around.text).obj()["clip"].arr().size in 10..80 && none.isError && "lean_idle" in none.text, listed.text.take(300) + around.text.take(300) + none.text)
        fun road(f: Facts) = DiagSession(f).all().first().let { Trip.advice(it, f) }
        ok("달리다 꺼지는 차·힘이 없는 차·가끔 나는 고장에만 권함", road(facts().copy(symptom = "s_stall"))?.startsWith("꺼지는 순간") == true && road(facts().copy(symptom = "s_lowpower"))?.startsWith("힘을 쓸 때") == true && road(facts("P0171").copy(note = "언덕에서만 떨려요"))?.startsWith("가끔") == true && road(facts("P0171")) == null && road(facts("P0443").copy(note = "가끔 떠요")) == null,
            listOf(road(facts().copy(symptom = "s_stall")), road(facts().copy(symptom = "s_lowpower")), road(facts("P0171").copy(note = "언덕에서만 떨려요")), road(facts("P0171")), road(facts("P0443").copy(note = "가끔 떠요"))))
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
        val sway = drive { t, v -> if (t > 300 && v["speed"]!! < 3) v["stft1"] = 15.0 + 6 * kotlin.math.sin(t * 4) }; ok("보정이 출렁여도 평균으로 잡음", only(sway, "lean_idle") && drive { t, v -> v["stft1"] = 3.0 + 12 * kotlin.math.sin(t * 3) }.events.isEmpty(), sway.events.map { it.title to it.value })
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
        // 데모 차의 45초 주행을 30배로: 서 있을 때만 희박한 차
        val car = FakeElm327().apply { roadPace = 30.0 }; val o = dev.semanti.scan.core.obd.ObdService(ElmConnection(car).also { AdapterCalibrator(it).run("시험") {} }); val defs = (dev.semanti.scan.core.diag.Trip.fast(EngineKind.GASOLINE) + dev.semanti.scan.core.diag.Trip.slow(EngineKind.GASOLINE)).mapNotNull { dev.semanti.scan.core.obd.Pids.find(it) }
        val demo = TripWatch(EngineKind.GASOLINE); val pace = dev.semanti.scan.core.obd.PidPace(); car.demoDrive = true; val t0 = System.nanoTime(); fun at() = (System.nanoTime() - t0) / 1e9 * 30
        while (at() < 100) demo.feed(at(), dev.semanti.scan.core.obd.ObdService.engineOnly(o.readPids(pace.next(defs))).associate { it.def.key to it.value })
        ok("데모 차 시운전: 서 있을 때 희박한 것만 잡고 네 가지 상황을 다 봄", only(demo, "lean_idle") && demo.maxSpeed in 80.0..90.0 && demo.covered().count { it.second } >= 2, demo.events.map { it.title + it.value } + demo.covered())
        // 24V 데모 트럭: 달리면 1회로 공기압이 떨어져요
        val lorry = dev.semanti.scan.core.sim.FakeTruck().apply { roadPace = 6.0 }; val le = ElmConnection(lorry).also { AdapterCalibrator(it).run("시험") {} }; dev.semanti.scan.core.heavy.HeavySearch(le).run(); val lo = dev.semanti.scan.core.obd.ObdService(le); val live = lo.liveDefs().map { it.key }
        val td = (dev.semanti.scan.core.diag.Trip.fast(EngineKind.DIESEL) + dev.semanti.scan.core.diag.Trip.slow(EngineKind.DIESEL)).filter { it in live }.mapNotNull { dev.semanti.scan.core.obd.Pids.find(it) }; val tw = TripWatch(EngineKind.DIESEL); lorry.demoDrive = true; val t1 = System.nanoTime(); fun tAt() = (System.nanoTime() - t1) / 1e9 * 6
        while (tAt() < 50) tw.feed(tAt(), dev.semanti.scan.core.obd.ObdService.engineOnly(lo.readPids(td)).associate { it.def.key to it.value })
        ok("데모 트럭 시운전: 달릴 때 떨어지는 공기압을 잡음", only(tw, "air_low") && tw.events[0].severe && tw.maxSpeed > 70, "${tw.events.map { it.title + it.value }} ${tw.maxSpeed} $live"); dev.semanti.scan.core.heavy.Volts.truck = false
        val back = TripEvent.fromMap(Json.parse(Json.stringify(fuel.events[0].toMap())).obj()); ok("시운전 기록 저장", back.kind == "lean_load" && back.weights == fuel.events[0].weights && back.clip.size == fuel.events[0].clip.size, back.kind)
    }
}
