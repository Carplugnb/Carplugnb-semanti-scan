package dev.semanti.scan.core

import dev.semanti.scan.core.diag.DiagSession
import dev.semanti.scan.core.diag.Facts
import dev.semanti.scan.core.diag.Kb
import dev.semanti.scan.core.diag.Measure
import dev.semanti.scan.core.nvh.NvhAnalyzer
import dev.semanti.scan.core.nvh.OrderTracking
import dev.semanti.scan.core.nvh.SoundScan
import dev.semanti.scan.core.nvh.SoundVerdict
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** 정답을 아는 소리를 만들어 넣어요. 실제 차 소리로 잰 결과는 docs/TESTING.md 에 있어요([SoundBench]) */
private class Noise(val sec: Double = 10.0, seed: Long = 1, val rpm: (Double) -> Double = { 780.0 }) {
    val sr = 48_000; val n = (sr * sec).toInt(); val x = DoubleArray(n); val r = java.util.Random(seed)
    /** 크랭크가 돈 바퀴 수 */
    val turn = DoubleArray(n).also { a -> for (i in 1 until n) a[i] = a[i - 1] + rpm(i.toDouble() / sr) / 60 / sr }
    private fun put(i: Int, len: Int, f: (Double) -> Double) { for (k in 0 until len) if (i + k in 0 until n) x[i + k] += f(k.toDouble() / sr) }
    /** 한 바퀴에 per 번 일어나는 일 */
    private fun each(per: Double, phase: Double = 0.0, f: (Int, Int) -> Unit) { var last = floor(turn[0] * per + phase).toInt(); for (i in 1 until n) { val c = floor(turn[i] * per + phase).toInt(); if (c != last) { last = c; f(i, c) } } }
    /** 기통마다 조금씩 다르게 터지는 엔진. weak = 한 기통이 약한 정도 */
    fun engine(cyl: Int, level: Double = 0.05, weak: Double = 0.0) = apply {
        val k = List(cyl) { 0.94 + 0.12 * r.nextDouble() }; var b1 = 0.0; var b2 = 0.0
        val amp = DoubleArray(n) { 0.25 }; each(cyl / 2.0) { i, c -> val a = k[c % cyl] * (if (c % cyl == 0) 1 - weak else 1.0); for (j in 0 until sr / 25) if (i + j < n) amp[i + j] += a * exp(-j / (sr * 0.012)) }
        for (i in 0 until n) { b1 += 0.12 * (r.nextGaussian() - b1); b2 += 0.12 * (b1 - b2); x[i] += level * (amp[i] * b2 * 6 + 0.05 * r.nextGaussian() + 0.6 * amp[i] * sin(2 * PI * turn[i] * cyl / 2)) }
    }
    /** 쇠가 부딪는 딱 소리 */
    fun tick(perTurn: Double, level: Double = 0.08, hz: Double = 5_200.0, phase: Double = 0.3) = apply { each(perTurn, phase) { i, _ -> val a = level * (0.85 + 0.3 * r.nextDouble()); put(i + r.nextInt(24), sr / 100) { t -> a * exp(-t / 0.0016) * sin(2 * PI * hz * t) } } }
    fun tone(level: Double, hz: (Int) -> Double, on: (Double) -> Double = { 1.0 }) = apply { var p = 0.0; for (i in 0 until n) { p += hz(i) / sr; x[i] += level * on(i.toDouble() / sr) * sin(2 * PI * p) } }
    /** 둘레의 잔소리 */
    fun air(level: Double) = apply { for (i in 0 until n) x[i] += level * r.nextGaussian() }
    /** 높은 쪽만 있는 바람 소리 */
    fun hiss(level: Double) = apply { var a = 0.0; var b = 0.0; for (i in 0 until n) { val w = r.nextGaussian(); a += 0.35 * (w - a); b += 0.35 * (a - b); x[i] += level * (w - 2 * a + b) } }
    fun hit(at: Double, level: Double) = apply { put((at * sr).toInt(), sr / 20) { t -> level * exp(-t / 0.006) * (sin(2 * PI * 1_700 * t) + 0.6 * sin(2 * PI * 3_900 * t) + 0.3 * r.nextGaussian()) } }
    fun out(rms: Double? = null): FloatArray { val s = rms?.let { it / sqrt(x.sumOf { v -> v * v } / n) } ?: 1.0; return FloatArray(n) { (x[it] * s).coerceIn(-1.0, 1.0).toFloat() } }
}

object SoundTest {
    /** 진단기로 읽은 회전수처럼: 1초에 여섯 번, 조금 틀리게 */
    private fun read(n: Noise, off: Double = 1.0) = List((n.sec * 6).toInt() + 1) { OrderTracking.Sample(it * 1000 / 6.0, floor(n.rpm(it / 6.0) * off * 4) / 4) }.let { t -> { ms: Double -> OrderTracking.interp(t, ms) } }

    fun run(check: (String, Boolean, Any?) -> Unit) {
        fun ids(r: SoundVerdict.Report) = r.findings.joinToString("+") { it.id + if (it.strong) "" else "?" }
        // ── 고른 엔진: 고장 소리라고 하지 않아요 ──
        for ((cyl, rpm) in listOf(3 to 900.0, 4 to 780.0, 4 to 650.0, 6 to 700.0, 8 to 620.0)) for (seed in 1L..2L) {
            val n = Noise(seed = seed, rpm = { rpm + 6 * sin(it) }).engine(cyl); val x = n.out(0.05)
            val a = SoundVerdict.judge(x, n.sr, "idle", cyl, read(n, 1.015)); val b = SoundVerdict.judge(x, n.sr, "idle", cyl)
            check("소리: 고른 ${cyl}기통은 고장 소리가 아님", a.findings.all { it.fine } && b.findings.all { it.fine }, "$rpm ${ids(a)} / ${ids(b)}")
        }
        // ── 두 바퀴에 한 번: 밸브나 한 기통. 회전수를 몰라도 찾아요 ──
        for ((cyl, rpm) in listOf(3 to 960.0, 4 to 780.0, 4 to 700.0, 6 to 680.0)) {
            val n = Noise(seed = 5, rpm = { rpm + 8 * sin(it * 0.7) }).engine(cyl).tick(0.5); val x = n.out(0.05)
            val a = SoundVerdict.judge(x, n.sr, "idle", cyl, read(n, 0.985)); val b = SoundVerdict.judge(x, n.sr, "idle", cyl)
            check("소리: ${cyl}기통 두 바퀴에 한 번 딱", a.findings.first().let { it.id == "tick" && it.strong } && b.findings.first().id == "tick", "${ids(a)} / ${ids(b)} " + listOf(a, b).map { r -> r.rhythm!!.let { "${it.score.toInt()} ${it.spike.high} ${it.spike.across} ${it.spike.next} ${it.one}" } })
            check("소리: 박자로 회전수 찾기(${cyl}기통)", abs(a.rhythm!!.rpm - rpm) < 15 && abs(b.rhythm!!.rpm - rpm) < 15 && b.rhythm!!.byEar && b.notes.any { "진단기" in it }, "${a.rhythm!!.rpm} / ${b.rhythm!!.rpm}")
        }
        Noise(seed = 6, rpm = { 780.0 }).engine(4).tick(0.5).let { n -> val r = SoundVerdict.judge(n.out(0.05), n.sr, "idle", 4, read(n)).rhythm!!; check("소리: 한 사이클 그림에 솟는 곳 하나", r.hits == 1 && r.wave.size == 64, r.hits) }
        // ── 한 바퀴에 한 번: 크랭크 쪽. 회전수를 알 때만 말해요 ──
        Noise(seed = 7, rpm = { 750.0 }).engine(4).tick(1.0, hz = 3_600.0).let { n -> val x = n.out(0.05); val a = SoundVerdict.judge(x, n.sr, "idle", 4, read(n)); val b = SoundVerdict.judge(x, n.sr, "idle", 4)
            check("소리: 한 바퀴에 한 번은 크랭크 쪽", a.findings.first().id == "knock", ids(a)); check("소리: 회전수를 모르면 크랭크라고 못 박지 않기", b.findings.none { it.id == "knock" }, ids(b)) }
        // ── 고르게 치는 부품(산이 셋인 고압 펌프)과 기통 수를 잘못 넣은 차 ──
        Noise(seed = 8, rpm = { 760.0 }).engine(4).tick(1.5).let { n -> val a = SoundVerdict.judge(n.out(0.05), n.sr, "idle", 4, read(n)); check("소리: 고압 펌프의 고른 딱딱은 고장이 아님", a.findings.none { it.id in setOf("tick", "knock") }, ids(a)) }
        Noise(seed = 9, rpm = { 880.0 }).engine(3).let { n -> val a = SoundVerdict.judge(n.out(0.05), n.sr, "idle", 4, read(n)); check("소리: 3기통을 4기통으로 넣어도 헛짚지 않기", a.findings.all { it.fine || !it.strong }, ids(a)) }
        // ── 직분사 엔진: 인젝터가 기통마다, 고압 펌프가 한 사이클에 서너 번 딱딱거리는 것은 멀쩡한 소리예요 ──
        for ((k, c) in listOf(listOf(4, 0, 60), listOf(4, 3, 160), listOf(4, 4, 90), listOf(3, 0, 100), listOf(3, 3, 60), listOf(6, 4, 120)).withIndex()) { val (cyl, lobes, lv) = c; val level = lv / 1000.0
            val n = Noise(8.0, 50L + k, { 700.0 + 25 * k }).engine(cyl); for (i in 0 until cyl) n.tick(0.5, level * (0.85 + 0.3 * n.r.nextDouble()), 6_000.0 + 400 * n.r.nextDouble(), 0.05 + i / cyl.toDouble()); if (lobes > 0) n.tick(lobes / 2.0, level * 0.8, 3_800.0, 0.4)
            val x = n.out(0.05); val a = SoundVerdict.judge(x, n.sr, "idle", cyl, read(n)); val b = SoundVerdict.judge(x, n.sr, "idle", cyl)
            check("소리: 직분사 ${cyl}기통의 고른 딱딱은 고장이 아님(펌프 산 $lobes)", a.findings.all { it.fine } && b.findings.all { it.fine }, "${ids(a)} / ${ids(b)}") }
        // ── 끼익 · 쉭 ──
        Noise(seed = 10).engine(4, 0.02).tone(0.05, { 2_650.0 + 40 * sin(it / 9_000.0) }, { 0.6 + 0.4 * sin(2 * PI * 6.5 * it) }).tone(0.03, { 5_300.0 }).let { n -> val x = n.out(0.05); val a = SoundVerdict.judge(x, n.sr, "idle", 4, read(n)); check("소리: 벨트 끼익", a.findings.first().let { it.id == "squeal" && it.strong && "belt" in it.causes }, ids(a))
            check("소리: 제동할 때의 끼익은 패드", SoundVerdict.judge(x, n.sr, "brake").findings.first().let { it.id == "squeal" && it.causes.first() == "pad" }, null) }
        Noise(seed = 11).engine(4, 0.01).hiss(0.08).let { n -> val a = SoundVerdict.judge(n.out(0.05), n.sr, "idle", 4, read(n)); check("소리: 바람 새는 쉭은 끼익과 다름", a.findings.first().id == "hiss" && "vleak" in a.findings.first().causes, ids(a) + " " + a.toMap()["tone"]) }
        // ── 시동: 배터리가 약할 때의 따다다닥 ──
        Noise(5.0, 12, { 0.0 }).hiss(0.0004).also { n -> for (k in 0..18) n.hit(1.0 + k * 0.1, 0.3) }.let { n -> val a = SoundVerdict.judge(n.out(), n.sr, "start", 4, { 0.0 }); check("소리: 시동 때 따다다닥은 배터리", a.findings.firstOrNull()?.let { it.id == "chatter" && it.causes.first() == "batt" } == true, ids(a)) }
        Noise(9.0, 13, { if (it < 1.5) 0.0 else if (it < 2.6) 220.0 else 800.0 }).engine(4).let { n -> val a = SoundVerdict.judge(n.out(0.05), n.sr, "start", 4, read(n)); check("소리: 잘 걸린 시동에 따다닥이라고 하지 않기", a.findings.none { it.id == "chatter" }, ids(a)) }
        Noise(9.0, 14, { if (it < 1.5) 0.0 else if (it < 2.6) 220.0 else 800.0 }).engine(4).tick(0.5).let { n -> val a = SoundVerdict.judge(n.out(0.05), n.sr, "start", 4, read(n)); check("소리: 걸린 뒤의 딱딱 소리도 잡기", a.findings.any { it.id == "tick" }, ids(a)) }
        // ── 회전수를 올릴 때 ──
        val up = { t: Double -> 800 + 1_700 * (t / 6).coerceIn(0.0, 1.0) }
        Noise(7.0, 15, up).engine(4, 0.03).let { n -> n.tone(0.02, { n.rpm(it.toDouble() / n.sr) / 60 * 23 }); val a = SoundVerdict.judge(n.out(0.05), n.sr, "rev", 4, read(n)); check("소리: 회전수를 따라 높아지는 음", a.findings.any { it.id == "whine" && "23" in it.why }, ids(a) + a.findings.map { it.why }) }
        Noise(7.0, 16, up).engine(4, 0.03).tone(0.02, { 1_250.0 }).let { n -> val a = SoundVerdict.judge(n.out(0.05), n.sr, "rev", 4, read(n)); check("소리: 회전수와 상관없는 음", a.findings.any { it.id == "steady" } && a.findings.none { it.id == "whine" }, ids(a)) }
        Noise(7.0, 17, up).engine(4).let { n -> val a = SoundVerdict.judge(n.out(0.05), n.sr, "rev", 4, read(n)); check("소리: 튀는 음이 없으면 아무 말도 안 하기", a.findings.none { it.id in setOf("whine", "steady", "tick", "knock") }, ids(a)) }
        // ── 바퀴 · 하체 ──
        Noise(10.0, 18, { 60 / 3.6 / 2.08 * 60 }).tick(1.0, hz = 900.0).hiss(0.002).let { n -> n.engine(4, 0.0); for (i in n.x.indices) n.x[i] += 0.004 * n.r.nextGaussian(); val a = SoundVerdict.judge(n.out(0.05), n.sr, "drive", 4, null, { 60.0 }); check("소리: 바퀴 한 바퀴에 한 번", a.findings.any { it.id == "wheel" }, ids(a)) }
        Noise(9.0, 19).engine(4, 0.01).air(0.001).hit(2.1, 0.3).hit(3.8, 0.4).hit(4.3, 0.3).hit(6.9, 0.35).let { n -> val a = SoundVerdict.judge(n.out(), n.sr, "steering", 4, read(n)); check("소리: 핸들 돌릴 때 툭툭", a.findings.any { it.id == "clunk" && "strut" in it.causes && "4번" in it.title }, a.findings.map { it.title } + SoundScan.knocks(SoundScan.envelope(n.out(), n.sr)).map { "${it.at} ${it.over.toInt()}" }) }
        // ── 판정이 진단으로 이어질 때: 판정이 말한 원인이 1순위가 되고, 같은 소리를 또 녹음하라고 하지 않아요 ──
        fun toDiag(id: String, sit: String, r: SoundVerdict.Report) { val f = r.findings.firstOrNull { it.id == id }; val s = f?.let { DiagSession(Facts(symptom = SoundVerdict.symptomOf(it.id, sit), note = "${Kb.SOUND}: ${it.title}. ${it.why}")) }; val v = s?.view(s.problems.first().id)
            check("소리: '$id'($sit) 판정이 진단 1순위로 이어짐", v != null && v.shown.first().id in f.causes && v.evidence.any { it.text.startsWith(Kb.SOUND) } && v.evidence.none { "손님 말" in it.text } && v.tests.none { it.test.id in setOf("listen_engine", "listen_drive", "listen_brake", "listen_turn", "noise_kind", "click") },
                "${ids(r)} → ${v?.shown?.take(3)?.map { it.name + it.pct }} ${v?.evidence?.map { it.text }} ${v?.tests?.take(3)?.map { it.test.id }}") }
        Noise(seed = 31, rpm = { 780.0 }).engine(4).tick(0.5).let { n -> toDiag("tick", "idle", SoundVerdict.judge(n.out(0.05), n.sr, "idle", 4, read(n))) }
        Noise(seed = 32, rpm = { 750.0 }).engine(4).tick(1.0, hz = 3_600.0).let { n -> toDiag("knock", "idle", SoundVerdict.judge(n.out(0.05), n.sr, "idle", 4, read(n))) }
        for (sit in listOf("idle", "brake", "drive", "steering")) Noise(seed = 33).engine(4, 0.02).tone(0.05, { 2_650.0 }).tone(0.03, { 5_300.0 }).let { n -> toDiag("squeal", sit, SoundVerdict.judge(n.out(0.05), n.sr, sit, 4)) }
        Noise(seed = 34).engine(4, 0.01).hiss(0.08).let { n -> toDiag("hiss", "idle", SoundVerdict.judge(n.out(0.05), n.sr, "idle", 4, read(n))) }
        Noise(5.0, 35, { 0.0 }).hiss(0.0004).also { n -> for (k in 0..18) n.hit(1.0 + k * 0.1, 0.3) }.let { n -> toDiag("chatter", "start", SoundVerdict.judge(n.out(), n.sr, "start", 4, { 0.0 })) }
        Noise(7.0, 36, up).engine(4, 0.03).let { n -> n.tone(0.02, { n.rpm(it.toDouble() / n.sr) / 60 * 23 }); toDiag("whine", "rev", SoundVerdict.judge(n.out(0.05), n.sr, "rev", 4, read(n))) }
        Noise(7.0, 37, up).engine(4, 0.03).tone(0.02, { 1_250.0 }).let { n -> toDiag("steady", "rev", SoundVerdict.judge(n.out(0.05), n.sr, "rev", 4, read(n))) }
        for (sit in listOf("steering", "brake")) Noise(9.0, 38).engine(4, 0.01).air(0.001).hit(2.1, 0.3).hit(3.8, 0.4).hit(4.3, 0.3).hit(6.9, 0.35).let { n -> toDiag("clunk", sit, SoundVerdict.judge(n.out(), n.sr, sit, 4, read(n))) }
        Noise(10.0, 18, { 60 / 3.6 / 2.08 * 60 }).tick(1.0, hz = 900.0).hiss(0.002).let { n -> n.engine(4, 0.0); for (i in n.x.indices) n.x[i] += 0.004 * n.r.nextGaussian(); toDiag("wheel", "drive", SoundVerdict.judge(n.out(0.05), n.sr, "drive", 4, null, { 60.0 })) }
        // ── 전기차 · 나쁜 녹음 ──
        Noise(seed = 20).engine(4).tick(0.5).let { n -> check("소리: 전기차에는 엔진 박자를 말하지 않기", SoundVerdict.judge(n.out(0.05), n.sr, "idle", 4, engine = false).let { it.rhythm == null && it.findings.none { f -> f.id in setOf("tick", "knock", "rough", "even") } }, null) }
        Noise(seed = 21).engine(4).let { n -> check("소리: 너무 작거나 찢어진 녹음은 알려 주기", SoundVerdict.judge(n.out(0.0004), n.sr).notes.any { "작게" in it } && SoundVerdict.judge(n.out(0.9), n.sr).notes.any { "찢어" in it }, null) }
        Noise(seed = 23).air(0.0002).let { n -> val a = SoundVerdict.judge(n.out(), n.sr, "idle", 4); check("소리: 조용한 방의 마이크 잡음을 새는 소리라고 하지 않기", a.findings.single().let { it.id == "none" && "작아서" in it.title }, ids(a)) }
        Noise(seed = 24).engine(4, 0.05).tick(0.5, 0.03).let { n -> val x = n.out(0.05); check("소리: 디젤은 더 뚜렷할 때만", SoundVerdict.judge(x, n.sr, "idle", 4, read(n), diesel = true).findings.none { it.id == "tick" && it.strong }, null) }
        val kb = Kb.default; val engine = Measure.guide(kb.test("listen_engine")!!); val idle = Measure.guide(kb.test("listen_idle")!!)
        check("소리: 소리만 찾는 확인에는 떨림 안내가 없음", !engine.vibration && "떨림" !in engine.title && engine.steps.none { "떨림" in it } && engine.steps.any { it.startsWith("보닛을 열고") } && idle.vibration && idle.steps.any { "떨림" in it }, engine.title + engine.steps)
        // ── 차수 표: 세기는 말이 되는 크기로, 이름은 고장 부품을 짚지 않기 ──
        Noise(6.0, 40).engine(4).tick(0.5).let { n -> val b = SoundVerdict.brief(NvhAnalyzer.analyze(listOf(n.out(0.05)), n.sr, rpm = 780.0, nfft = 16384, rpmTrack = List(40) { OrderTracking.Sample(it * 150.0, 780.0) })); check("소리: 현장 기록에는 판정과 숫자만", b.startsWith("tick(뚜렷함)") && "rpm=" in b && "momentDb=" in b && "wave" !in b && b.length < 400, b) }
        for (lv in listOf(0.3, 0.03, 0.003)) Noise(6.0, 22).engine(4).let { n ->
            val t = List(60) { OrderTracking.Sample(it * 100.0, 780.0) }; val r = NvhAnalyzer.analyze(listOf(n.out(lv)), n.sr, rpm = 780.0, cylinders = 4, nfft = 16384, rpmTrack = t); @Suppress("UNCHECKED_CAST") val o = r["orderPeaks"] as List<Map<String, Any?>>
            check("차수 표: 점화 2차가 가장 크고 세기가 제대로($lv)", o.isNotEmpty() && o.all { (it["prominenceDb"] as Double) in 6.0..70.0 } && abs((o[0]["order"] as Double) - 2) < 0.08, o.take(3)) }
        check("차수 이름: 멀쩡한 배음에 발전기·벨트라고 하지 않기", (1..400).none { NvhAnalyzer.label(it * 0.5, 780.0, null, 4, 2.0, 1.0)?.let { n -> "발전기" in n || "벨트" in n } == true } && NvhAnalyzer.label(26.0, 780.0, null, 4, 2.0)!!.contains("점화") && NvhAnalyzer.label(143.0, 780.0, null, 4, 2.0) == null, null)
        check("소리: 모든 판정의 원인이 진단 지식에 있음", listOf("lifter", "inj", "exleak", "bearing", "pulley", "oil", "coil", "plug", "vleak", "boostleak", "tire", "alt", "wpump", "chain", "fan", "lpump", "exhang", "rotor", "cvj", "hub", "caliper", "link", "pad", "strut", "mdpsm", "belt", "batt", "ground", "starter").all { it in dev.semanti.scan.core.diag.Kb.default.causes }, null)
    }
}

object SoundMain { @JvmStatic fun main(a: Array<String>) { var bad = 0; SoundTest.run { n, ok, i -> println((if (ok) "O " else "X ") + n + if (ok) "" else "  → $i"); if (!ok) bad++ }; println(if (bad == 0) "모두 통과" else "실패 $bad") } }

/** 실제 녹음(wav)에 판정을 돌려 봐요: SoundBench <상황> <기통> <파일이나 폴더>… 파일 이름의 끝 번호를 뗀 것끼리 모아서 세요 */
object SoundBench {
    fun wav(f: File): Pair<FloatArray, Int> { val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN); var p = 12; var sr = 0; var ch = 1; var bits = 16; var out = FloatArray(0)
        while (p + 8 <= b.capacity()) { val id = String(ByteArray(4) { b.get(p + it) }); val n = b.getInt(p + 4); val q = p + 8
            if (id == "fmt ") { ch = b.getShort(q + 2).toInt(); sr = b.getInt(q + 4); bits = b.getShort(q + 14).toInt() }
            if (id == "data") { val w = bits / 8; out = FloatArray(minOf(n, b.capacity() - q) / w / ch) { i -> val o = q + i * ch * w; if (w == 2) b.getShort(o) / 32768f else b.getInt(o) / 2147483648f } }
            p = q + n + (n and 1) }
        return out to sr }
    @JvmStatic fun main(a: Array<String>) {
        val sum = sortedMapOf<String, MutableMap<String, Int>>()
        for (f in a.drop(2).flatMap { d -> File(d).let { if (it.isDirectory) it.listFiles()!!.filter { w -> w.name.endsWith(".wav") }.sorted() else listOf(it) } }) { val (x, sr) = wav(f); val r = SoundVerdict.judge(x.copyOf(minOf(x.size, 10 * sr)), sr, a[0], a[1].toInt()); val k = r.findings.joinToString("+") { it.id + if (it.strong || it.fine) "" else "?" }
            println("${f.name}\t$k\t${r.rhythm?.rpm?.toInt() ?: "-"}"); sum.getOrPut(f.nameWithoutExtension.replace(Regex("_\\d+$"), "")) { mutableMapOf() }.merge(k, 1, Int::plus) }
        sum.forEach { (g, m) -> println("$g ${m.values.sum()}개: " + m.entries.sortedByDescending { it.value }.joinToString { "${it.key} ${it.value}" }) }
    }
}
