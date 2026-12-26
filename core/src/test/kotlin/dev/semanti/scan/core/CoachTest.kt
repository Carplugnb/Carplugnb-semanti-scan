package dev.semanti.scan.core

import dev.semanti.scan.core.diag.CaptureCoach
import dev.semanti.scan.core.diag.Coach
import dev.semanti.scan.core.diag.Collector
import dev.semanti.scan.core.diag.CrankCoach
import dev.semanti.scan.core.diag.Facts
import dev.semanti.scan.core.diag.Guide
import dev.semanti.scan.core.diag.Kb
import dev.semanti.scan.core.diag.Measure
import dev.semanti.scan.core.elm.AdapterCalibrator
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.nvh.GuidePresets
import dev.semanti.scan.core.nvh.OrderTracking
import dev.semanti.scan.core.nvh.StartAnalysis
import dev.semanti.scan.core.obd.BatteryTest
import dev.semanti.scan.core.obd.EngineGuess
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.FullScan
import dev.semanti.scan.core.obd.SensorDiagnosis
import dev.semanti.scan.core.sim.DemoCar
import dev.semanti.scan.core.sim.DemoHand
import dev.semanti.scan.core.sim.FakeElm327
import dev.semanti.scan.core.sim.FakeTruck
import kotlin.random.Random

/** "지금 이걸 하세요" 안내가 늦게 하든 먼저 하든 안 하든 제때, 한 번씩, 차례대로 나오는지 */
object CoachTest {
    /** 안내를 듣고 움직이는 사람과 그 차. 시간은 실제로 흐르지 않고 숫자로만 가요 */
    private class Sim(var on: Boolean, val offAfter: Long = 2_000, val startAfter: Long = 2_000, val rest: Double = 12.5, val low: Double = 10.6, val run: Double = 14.1, val crankMs: Long = 900, val starts: Boolean = true, val rpmOk: Boolean = true,
                      /** 키까지 꺼서 회전수가 아예 안 오는 차 */ val keyOff: Boolean = false, val early: Long = -1) {
        var offAt = -1L; var startAt = -1L; private val r = Random(3); val keys = mutableListOf<String>(); val shown = mutableListOf<Guide>()
        fun crank(t: Long) = startAt >= 0 && t in startAt until startAt + crankMs
        fun running(t: Long) = if (startAt >= 0 && t >= startAt + crankMs) starts else on && (offAt < 0 || t < offAt)
        fun volts(t: Long): Double = (if (crank(t)) low + (if (t - startAt < 200) 0.0 else 0.5) else if (running(t)) run else rest) + r.nextDouble(-0.05, 0.05)
        fun rpm(t: Long): Double? = if (!rpmOk || keyOff && !running(t) && !crank(t)) null else if (crank(t)) 230.0 else if (running(t)) 780.0 else 0.0
        fun hear(t: Long, g: Guide) { shown += g; if (g.key.isEmpty() || g.key == keys.lastOrNull()) return; keys += g.key
            when (g.key) { "off", "off2" -> { offAt = t + offAfter; on = true; startAt = -1 }; "start", "again" -> if (startAt < 0 || t > startAt + crankMs) startAt = t + startAfter }
            if (early >= 0 && g.key == "rest" && startAt < 0) startAt = t + early }
    }
    private class Played(val c: CrankCoach, val sim: Sim, val r: BatteryTest.Result, val at: Long)
    /** @param step 전압 한 번 재는 데 걸리는 시간 */
    private fun play(sim: Sim, step: Long = 90, c: CrankCoach = CrankCoach()): Played {
        var t = 0L; val v = mutableListOf<Pair<Long, Double>>(); var asked = -10_000L
        while (!c.over && t < 400_000) { t += step; val x = sim.volts(t); v += t to x
            val gap = when (c.at) { CrankCoach.At.OFF -> 300L; CrankCoach.At.START -> 2_500L; CrankCoach.At.CHARGE -> 700L; else -> Long.MAX_VALUE }
            val rpm = if (t - asked >= gap) { asked = t; sim.rpm(t) } else null
            c.feed(t, x, rpm); sim.hear(t, c.guide(t, x)) }
        return Played(c, sim, BatteryTest.analyze(v.filter { it.first >= c.from }.map { (it.first - c.from) to it.second }, c.started), t)
    }

    fun run(ok: (String, Boolean, Any?) -> Unit) {
        println("== 시동 시험 안내")
        fun Played.say(n: String, good: Boolean) = ok(n, good, "${sim.keys} · ${c.at} 시동 ${c.started} · 쉬는 ${r.rest} 최저 ${r.crankMin} 충전 ${r.running} · ${r.findings.map { it.item + ":" + it.level }}")
        fun BatteryTest.Result.lv(k: String) = findings.firstOrNull { it.item == k }?.level
        val OK = SensorDiagnosis.Level.OK
        play(Sim(on = false)).let { p -> p.say("끈 채 시작: 쉬는 전압 → 지금 거세요 → 그대로", p.sim.keys == listOf("rest", "start", "charge", "done") && p.c.started == true && p.r.rest!! in 12.4..12.6 && p.r.crankMin!! in 10.5..10.8 && p.r.lv("충전 전압") == OK) }
        play(Sim(on = true, offAfter = 20_000, startAfter = 70_000)).let { p -> p.say("걸린 채 시작해 20초 뒤 끄고 70초 뒤 걸어도 기다림", p.sim.keys == listOf("off", "rest", "start", "charge", "done") && p.c.started == true && p.r.crankMin!! < 11 && p.r.lv("크랭킹 최저 전압") == OK) }
        play(Sim(on = false, early = 1_200)).let { p -> p.say("말하기 전에 먼저 걸어도 놓치지 않음", p.c.at == CrankCoach.At.DONE && p.r.crankMin != null && p.r.crankMin!! < 11 && p.c.started == true) }
        play(Sim(on = false, starts = false, crankMs = 4_000)).let { p -> p.say("안 걸리는 차: 한 번만 더 걸어 보라 하고, 충전 탓으로 돌리지 않음", p.sim.keys == listOf("rest", "start", "charge", "again", "charge", "done") && p.c.started == false && p.r.running == null && p.r.lv("충전 전압") == null && p.r.lv("시동") != null) }
        play(Sim(on = false, startAfter = 1_000_000)).let { p -> p.say("끝내 안 걸면 까닭을 말하고 끝냄", p.c.at == CrankCoach.At.LATE && p.c.why != null && p.at in 85_000..110_000) }
        play(Sim(on = false, crankMs = 500), step = 1_400).let { p -> p.say("느린 진단기가 떨어지는 순간을 놓쳐도 충전은 판정", p.c.at == CrankCoach.At.DONE && p.c.started == true && p.r.lv("충전 전압") == OK) }
        play(Sim(on = true, rest = 25.2, low = 20.6, run = 27.9)).let { p -> p.say("24V 차", p.sim.keys == listOf("off", "rest", "start", "charge", "done") && p.r.rest!! > 25 && p.r.crankMin!! < 21.5 && p.r.lv("충전 전압") == OK) }
        play(Sim(on = false, rest = 13.35, low = 12.0, run = 14.2, rpmOk = false)).let { p -> p.say("꺼 둬도 전압이 높은 리튬 배터리에서 끝없이 '꺼 주세요' 하지 않음", p.c.at == CrankCoach.At.DONE && p.at < 60_000) }
        play(Sim(on = false, run = 12.6)).let { p -> p.say("충전을 아끼는 차: 회전수로 걸린 것을 앎", p.c.started == true && p.r.lv("충전 전압") != null) }
        play(Sim(on = true, rpmOk = false)).let { p -> p.say("회전수를 못 읽는 차는 전압만으로", p.sim.keys == listOf("off", "rest", "start", "charge", "done") && p.c.started == true) }
        play(Sim(on = true, keyOff = true)).let { p -> p.say("키까지 꺼져 차가 답을 멈춰도 다음으로", p.sim.keys == listOf("off", "rest", "start", "charge", "done") && p.r.lv("충전 전압") == OK) }
        play(Sim(on = false, rpmOk = false, run = 12.45)).let { p -> p.say("걸렸는지 모르면 충전을 고장이라 하지 않음", p.c.started == null && p.r.lv("충전 전압") != SensorDiagnosis.Level.BAD) }
        // 쉬는 전압이 천천히 내려가도(막 끈 배터리) 시동으로 잘못 보지 않아요
        run { val c = CrankCoach(); var t = 0L; var v = 13.6; while (t < 60_000) { t += 100; v = 12.6 + 1.0 * Math.exp(-t / 15_000.0); c.feed(t, v, 0.0) }; ok("막 끈 배터리의 전압이 내려가는 것을 시동으로 보지 않음", c.at == CrankCoach.At.START, c.at) }

        println("== 가상 차에서 안내대로 따라 하기")
        val kb = Kb.default; fun t(id: String) = kb.tests.first { it.id == id }
        fun link(q: FakeElm327.Quirks = FakeElm327.Quirks()) = FakeElm327(quirks = q).let { it to ElmConnection(it).also { e -> AdapterCalibrator(e).run("안내") {} } }
        val gas = Facts(engine = EngineGuess(EngineKind.GASOLINE, "x")); val die = Facts(engine = EngineGuess(EngineKind.DIESEL, "x"))
        Measure.speedUp = 3.0
        // 사람을 기다리는 시간이 대부분이라 여섯씩 함께 돌려요
        val crew = java.util.concurrent.Executors.newFixedThreadPool(6); val jobs = mutableListOf<java.util.concurrent.Future<Triple<String, Boolean, String>>>()
        fun follow(name: String, id: String, f: Facts = gas, q: FakeElm327.Quirks = FakeElm327.Quirks(), engine: DemoCar.Engine = DemoCar.Engine.RUN, noStart: Boolean = false, good: (Measure.Result, List<String>) -> Boolean) {
          jobs += crew.submit(java.util.concurrent.Callable {
            val (car, e) = link(q); car.latencyMs = 15; car.demoEngine = engine; val hand = DemoHand(car, 400, noStart); val plans = HashSet<Int>()
            val r = Measure.run(e, t(id), f, onGuide = { g -> hand.hear(g); if (g.at !in g.plan.indices && g.key != "done") plans += g.at })
            Triple(name, plans.isEmpty() && good(r, hand.heard), "$r ${hand.heard} 틀린 차례 $plans").also { hand.close(); e.close() } })
        }
        follow("회전수 맞추기: 올리기 → 유지 → 떼기", "trim_2500", gas.copy(idle = mapOf("stft1" to dev.semanti.scan.core.diag.Stat(9, 5.0, 5.0, 5.0, 0.0), "ltft1" to dev.semanti.scan.core.diag.Stat(9, 9.0, 9.0, 9.0, 0.0)))) { r, k -> r.outcome != null && k.first() == "rev" && k.last() == "release" && "hold" in k }
        follow("회전수 시험을 시동 끈 채 누르면 걸어 달라고 함", "trim_2500", gas.copy(idle = mapOf("stft1" to dev.semanti.scan.core.diag.Stat(9, 5.0, 5.0, 5.0, 0.0))), engine = DemoCar.Engine.OFF) { r, k -> r.outcome != null && k.take(2) == listOf("start", "rev") }
        follow("충전 시험: 전기를 켜라고 한 다음 재기", "charge_load") { r, k -> r.outcome == "ok" && k == listOf("load", "hold") }
        follow("시동 걸린 채 누른 흡기압 영점: 끄기 → 재기", "koeo_map") { r, k -> r.outcome == "ok" && k.first() == "off" && k.last() == "hold" }
        follow("레일 압력 영점(디젤)", "koeo_rail", die, FakeElm327.Quirks(diesel = true)) { r, k -> r.outcome == "ok" && k.first() == "off" }
        follow("없는 센서로 하는 시험은 시키지 않고 바로 알림", "o2_snap") { r, k -> r.outcome == null && k.isEmpty() && "보내지 않아요" in r.detail }
        follow("급가속: 세 번 다 세고 끝냄", "o2_snap", q = FakeElm327.Quirks(o2Front = true)) { r, k -> k == listOf("idle", "snap0", "snap1", "snap2", "release") && r.outcome != null }
        follow("페달 쓸기: 시동부터 끄게 함", "throttle_sweep") { r, k -> k == listOf("off", "idle", "down", "up") && (r.outcome != null || "스로틀" in r.detail) }
        follow("시동 걸 때 전압", "crank_volt") { r, k -> r.outcome == "ok" && k == listOf("off", "rest", "start", "charge", "done") }
        follow("안 걸리는 차의 시동 전압", "crank_volt", engine = DemoCar.Engine.OFF, noStart = true) { r, _ -> r.outcome != null }
        follow("크랭킹 회전수", "crank_rpm") { r, k -> r.outcome == "ok" && k.first() == "off" && "start5" in k && k.last() == "release" }
        follow("안 걸리는 차의 크랭킹 회전수", "crank_rpm", engine = DemoCar.Engine.OFF, noStart = true) { r, k -> r.outcome == "ok" && "start5" in k }
        follow("시동이 걸려 있으면 하룻밤 시험은 바로 안 된다고 함", "cold_match") { r, k -> r.outcome == null && "시동이 걸려" in r.detail && k.isEmpty() }
        jobs.forEach { j -> val (n, good, info) = j.get(); ok(n, good, info) }; crew.shutdown()
        // 아무것도 하지 않는 사람: 결과를 지어내지 않고 까닭을 말해요
        for (id in listOf("koeo_map", "throttle_sweep", "crank_rpm", "trim_2500")) { val (_, e) = link(); Measure.speedUp = 20.0; val r = Measure.run(e, t(id), gas, timeoutS = 4); ok("따라 하지 않으면 결과 없이 까닭만: $id", r.outcome == null && r.detail.length > 10, r); e.close() }
        Measure.speedUp = 1.0
        run { val truck = FakeTruck(); val e = ElmConnection(truck); AdapterCalibrator(e).run("24V") {}; val hand = DemoHand(truck, 400); val b = BatteryTest.guided(e, onGuide = hand::hear); ok("24V 가상 상용차 배터리 시험", b.why == null && b.result().crankMin?.let { it < 21.5 } == true, "$b ${hand.heard}"); hand.close() }
        // 시동 거는 순간 진단기가 꺼져 연결이 끊긴 차
        run { val (car, e) = link(); car.demoEngine = DemoCar.Engine.OFF; val hand = DemoHand(car, 400); var again = 0; val seen = mutableListOf<String>()
            val b = BatteryTest.guided(e, relink = { again++; Thread.sleep(600); val c2 = FakeElm327(); ElmConnection(c2).also { x -> AdapterCalibrator(x).run("다시") {}; c2.demoCrank(); Thread.sleep(1_000) } }, onGuide = { g -> seen += g.say; hand.hear(g); if (g.key == "start") kotlin.concurrent.thread { Thread.sleep(700); car.unplugged = true } })
            ok("시동 거는 순간 진단기가 꺼지면 다시 붙여 이어 가고, 전압이 크게 떨어졌다고 알림", again == 1 && b.dropped && b.why == null && b.result().findings.any { it.level == SensorDiagnosis.Level.WARN && "꺼졌" in it.detail } && seen.any { "다시 연결" in it }, "$b $again"); hand.close() }

        println("== 녹음 안내")
        fun cap(sit: String, hasRpm: Boolean = true, act: (Long, String, MutableMap<String, Long>) -> Unit = { _, _, _ -> }, rpm: (Long, Map<String, Long>) -> Double?, level: (Long, Map<String, Long>) -> Double = { _, _ -> 0.001 }): Triple<CaptureCoach, List<String>, List<Pair<Long, Double>>> {
            val c = CaptureCoach(GuidePresets.build(sit), hasRpm); var t = 0L; val keys = mutableListOf<String>(); val at = HashMap<String, Long>(); val track = mutableListOf<Pair<Long, Double>>(); val loud = mutableListOf<String>()
            while (!c.done && t < 100_000) { t += 43; val r = if (hasRpm && t % 301 < 43) rpm(t, at)?.also { track += t to it } else null; val g = c.feed(t, r, level(t, at)); if (g.key.isNotEmpty() && g.key != keys.lastOrNull()) { keys += g.key; if (g.act && g.hush) loud += g.key; at.putIfAbsent(g.key, t); act(t, g.key, at) } }
            return Triple(c, keys, track)
        }
        fun started(t: Long, at: Map<String, Long>, wait: Long) = at["start"]?.let { t - it - wait }
        cap("start", rpm = { t, at -> started(t, at, 25_000).let { d -> if (d == null || d < 0) 0.0 else if (d < 800) 220.0 else 1100.0 - (d / 20.0).coerceAtMost(300.0) } }).let { (c, k, tr) ->
            val seg = tr.filter { it.first in c.from..c.to }.map { OrderTracking.Sample((it.first - c.from).toDouble(), it.second) }; val a = StartAnalysis.analyze(seg)
            ok("시동 녹음: 25초 뒤에 걸어도 그 순간부터 녹음", k == listOf("rest", "start", "still") && c.missed == null && c.to - c.from in 6_000..9_500 && a["ok"] == true && (a["crankTimeS"] as Double) in 0.3..1.5, "$k ${c.from}~${c.to} $a") }
        cap("start", rpm = { t, at -> if (at["start"] == null) (if (t < 9_000) 800.0 else null) else started(t, at, 3_000)!!.let { d -> if (d < 0) null else if (d < 900) 210.0 else 900.0 } }).let { (c, k, _) -> ok("시동 녹음: 걸려 있으면 먼저 끄라고 함", k == listOf("rest", "off", "start", "still") || k == listOf("off", "start", "still"), "$k ${c.missed}") }
        cap("start", hasRpm = false, rpm = { _, _ -> null }, level = { t, at -> if ((started(t, at, 6_000) ?: -1) > 0) 0.05 else 0.002 }).let { (c, k, _) -> ok("진단기 없이도 소리로 걸린 것을 앎", k == listOf("rest", "start", "still") && c.loudAt != null && c.loudAt!! - c.from in 1_000.0..1_300.0, "$k ${c.from} ${c.loudAt}") }
        cap("start", rpm = { _, _ -> 0.0 }).let { (c, k, _) -> ok("안 걸면 까닭을 말하고 끝냄", c.missed != null && k == listOf("rest", "start"), "$k ${c.missed}") }
        cap("rev", rpm = { t, at -> val r = at["rev"]; val h = at["release"]; if (h != null) (2500 - (t - h)).toDouble().coerceAtLeast(800.0) else if (r == null || t < r + 4_000) 800.0 else (800 + (t - r - 4_000) * 0.45).coerceAtMost(2500.0) }).let { (c, k, _) ->
            ok("회전수 올리기 녹음: 늦게 밟아도 올라가는 동안만 녹음", k == listOf("idle", "rev", "hold", "release") && c.missed == null && c.to - c.from in 4_000..8_000, "$k ${c.from}~${c.to}") }
        cap("rev", rpm = { t, at -> val s = at["start"]; if (s == null || t < s + 3_000) 0.0 else at["rev"]?.let { (800 + (t - it) * 0.6).coerceAtMost(2500.0) }?.takeIf { at["release"] == null } ?: 800.0 }).let { (c, k, _) -> ok("시동이 꺼져 있으면 먼저 걸어 달라고 함", k.take(3).contains("start") && c.missed == null, "$k") }
        cap("rev", rpm = { _, _ -> null }).let { (c, k, _) -> ok("회전수가 안 오는 차는 말로 하나씩", "brief" in k && c.done && c.to - c.from in 8_900..9_200, "$k ${c.from}~${c.to}") }
        cap("idle", rpm = { t, at -> if (at["start"] != null && t > at.getValue("start") + 5_000) 780.0 else 0.0 }).let { (c, k, _) -> ok("공회전 녹음: 꺼져 있으면 걸고 나서 녹음", k.first() == "start" && k.takeLast(2) == listOf("still", "hold") && c.to - c.from in 9_900..10_200 && c.missed == null, "$k ${c.from}~${c.to}") }
        cap("steering", rpm = { _, _ -> 780.0 }).let { (c, k, _) -> ok("핸들 녹음: 할 일을 먼저 말하고 녹음", k == listOf("brief", "cue-1", "cue0", "cue1") && c.from in 3_400..3_700 && c.to - c.from in 8_900..9_200, "$k ${c.from}~${c.to}") }

        println("== 센서를 읽기 전에 시동 걸리기를 기다림")
        run { val (car, e) = link(); car.demoEngine = DemoCar.Engine.OFF; val hand = DemoHand(car, 1_500); val said = mutableListOf<String>(); val rep = FullScan(e).run(null)
            val f = Collector.collect(e, rep, seconds = 2.0, waitS = 30, onGuide = { g -> g?.let { said += it.key; hand.hear(it) } }); ok("꺼져 있으면 걸어 달라 하고, 걸리면 읽음", said.first() == "start" && "idle" in said && f.running, "${said.distinct()} ${f.idle["rpm"]}"); hand.close()
            car.demoEngine = DemoCar.Engine.OFF; val t0 = System.currentTimeMillis(); val g2 = mutableListOf<Guide>(); var skip = false
            val f2 = Collector.collect(e, rep, seconds = 1.0, waitS = 30, skip = { skip }, onGuide = { g -> if (g != null) { g2 += g; if (g2.size > 3) skip = true } }); ok("건너뛰면 끈 채로 읽음", !f2.running && g2.isNotEmpty() && g2.all { it.skip != null } && System.currentTimeMillis() - t0 < 20_000, "${g2.size}")
            val g3 = mutableListOf<Guide>(); Collector.collect(e, rep, seconds = 1.0, waitS = 30, symptom = "s_nostart", onGuide = { g -> if (g != null) g3 += g }); ok("시동이 안 걸리는 차에는 걸어 달라고 하지 않음", g3.isEmpty(), g3.size)
            ok("전기차와 하이브리드는 기다리지 않음", Coach.running(e, EngineKind.EV, 30, "", "", { false }, { false }) { g3 += it } && Coach.running(e, EngineKind.HYBRID, 30, "", "", { false }, { false }) { g3 += it } && g3.isEmpty(), g3.size) }
    }
}
/** 안내 시험만 따로 돌리는 개발용 실행기 */
object CoachMain { @JvmStatic fun main(a: Array<String>) { var bad = 0; CoachTest.run { n, ok, i -> println((if (ok) "  ok   " else "  FAIL ") + n + (if (ok) "" else "  $i")); if (!ok) bad++ }; println("실패 $bad"); System.exit(if (bad > 0) 1 else 0) } }
