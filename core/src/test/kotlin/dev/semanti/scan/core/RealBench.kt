package dev.semanti.scan.core

import dev.semanti.scan.core.diag.Answer
import dev.semanti.scan.core.diag.Candidate
import dev.semanti.scan.core.diag.CodeFact
import dev.semanti.scan.core.diag.DiagSession
import dev.semanti.scan.core.diag.Facts
import dev.semanti.scan.core.diag.Kb
import dev.semanti.scan.core.diag.Stat
import dev.semanti.scan.core.obd.DtcText
import dev.semanti.scan.core.obd.EngineGuess
import dev.semanti.scan.core.obd.EngineKind

/**
 * 남이 실제로 고친 사례(real_cases.tsv)로 진단을 시험해요. DiagBench 는 앱의 지식으로 만든 문제라 빈틈을 찾는 데 쓰고, 실력은 이쪽으로 봐요.
 *   RealBench        사례마다 순위와 요약
 *   RealBench 이름    한 사례를 자세히
 */
object RealBench {
    data class Case(val name: String, val kind: EngineKind, val liters: Double, val km: Int, val codes: List<String>, val symptom: String?, val note: String, val idle: Map<String, Double>, val done: List<Pair<String, String>>, val truth: List<String>, val story: String, val url: String)
    data class Score(val case: Case, val first: Int, val then: Int, val solved: Boolean, val steps: Int, val wrong: String?, val top: List<String>)

    val cases: List<Case> by lazy { RealBench::class.java.getResourceAsStream("/real_cases.tsv")!!.bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { l -> val c = l.split('\t'); fun x(i: Int) = c[i].takeIf { it != "-" }
        Case(c[0], when (c[1]) { "D" -> EngineKind.DIESEL; "H" -> EngineKind.HYBRID; else -> EngineKind.GASOLINE }, c[2].toDouble(), c[3].toInt(), x(4)?.split(',').orEmpty(), x(5), x(6).orEmpty(), x(7)?.split(',')?.associate { it.substringBefore('=') to it.substringAfter('=').toDouble() }.orEmpty(),
            x(8)?.split(';')?.map { it.substringBefore('=') to it.substringAfter('=') }.orEmpty(), c[9].split('|').filter { it != "없음" }, c[10], c[11]) } }

    private fun Case.hit(c: Candidate) = truth.any { t -> c.key == t || c.key.substringBefore('@') == t }
    private fun rank(c: Case, s: DiagSession): Pair<Int, String?> { val all = s.all(); val best = all.map { v -> v.candidates.indexOfFirst { c.hit(it) } to v.problem.id }.filter { it.first >= 0 }.minByOrNull { it.first }; return (best?.first?.plus(1) ?: 99) to best?.second }

    fun start(c: Case): DiagSession {
        val st = { v: Double -> Stat(24, v, v, v, 0.0) }; val base = if ((c.idle - "silent").isEmpty()) emptyMap() else mapOf("rpm" to st(720.0), "coolant" to st(90.0), "speed" to st(0.0), "runtime" to st(900.0))
        EngineKind.current = c.kind
        return DiagSession(Facts(c.name, EngineGuess(c.kind, "사례"), c.liters, c.km, c.codes.map { CodeFact(it, it, "확정", "7E0", "엔진 ECM", DtcText.describe(it)) }, idle = base + (c.idle - "silent").mapValues { st(it.value) }, symptom = c.symptom, note = c.note,
            answered = if ("silent" in c.idle) setOf("7E1", "7D1") else if (c.symptom == "s_nostart" || c.symptom == "s_nocrank") emptySet() else setOf("7E0", "7E1", "7D1"), silent = if ("silent" in c.idle) setOf("7E0") else emptySet()))
    }
    /** 정비사가 이미 해 본 확인을 넣어요. 지금 문제에 없는 확인은 건너뛰어요 */
    private fun replay(c: Case, s0: DiagSession, pid: String): DiagSession { var s = s0; c.done.forEach { (id, label) -> val v = s.view(pid); val t = (if (id.startsWith("swap:")) s.kb.test(id) else v.tests.map { it.test }.firstOrNull { it.id == id || it.id.substringBefore('@') == id }) ?: return@forEach
        val o = t.outcomes.firstOrNull { it.label.startsWith(label) } ?: error("${c.name}: $id 에 '$label' 결과가 없어요 ${t.outcomes.map { it.label }}"); s = s.answer(Answer(pid, t.id, o.key)) }; return s }

    fun score(c: Case): Score {
        val s0 = start(c); val (first, where) = rank(c, s0); val pid = where ?: s0.problems.firstOrNull()?.id ?: return Score(c, 99, 99, false, 0, null, emptyList())
        var s = replay(c, s0, pid); val (then, _) = rank(c, s); var v = s.view(pid); val top = v.candidates.take(4).map { "${it.name}(${it.pct})" }; val key = v.candidates.firstOrNull { c.hit(it) }?.key; var n = 0
        while (key != null && n < 10 && !v.settled) { val t = v.tests.firstOrNull() ?: break; val o = DiagBench.oracle(t.test, key) ?: break; s = s.answer(Answer(pid, t.test.id, o.key)); v = s.view(pid); n++ }
        return Score(c, first, then, key != null && c.hit(v.top) && (v.settled || v.top.p >= 0.5), n, if (key == null || !c.hit(v.top)) v.top.name.takeIf { v.settled } else null, top)
    }
    fun report(r: List<Score>): String { fun pct(p: (Score) -> Boolean) = r.count(p) * 100.0 / r.size
        return "실제 사례 ${r.size}건 · 첫눈에 1순위 %.0f%% · 3순위 안 %.0f%% · 정비사가 한 확인을 넣은 뒤 1순위 %.0f%% · 3순위 안 %.0f%% · 앱이 권한 확인을 따라가 찾음 %.0f%%(평균 %.1f번) · 엉뚱한 확정 %d건 · 아는 원인이 아님 %d건"
            .format(pct { it.first == 1 }, pct { it.first <= 3 }, pct { it.then == 1 }, pct { it.then <= 3 }, pct { it.solved }, r.filter { it.solved }.map { it.steps }.average(), r.count { it.wrong != null }, r.count { it.first == 99 }) }

    @JvmStatic fun main(a: Array<String>) {
        val r = cases.filter { a.isEmpty() || a[0] in it.name }.map { score(it) }
        r.forEach { x -> println("${if (x.then <= 3) "  " else "! "}${x.case.name.padEnd(12)} 처음 ${x.first} → 확인 뒤 ${x.then} → ${if (x.solved) "찾음 ${x.steps}번" else "못 찾음"}${x.wrong?.let { " 엉뚱한 확정 $it" } ?: ""} | 정답 ${x.case.truth.joinToString("/") { Kb.default.causes[it]?.name ?: it }.ifEmpty { "지식에 없는 원인" }} | ${x.top.joinToString(", ")}")
            if (a.isNotEmpty()) { println("   " + x.case.story); start(x.case).all().forEach { v -> println("   [${v.problem.title}] " + v.candidates.take(8).joinToString { "${it.key} ${it.pct}" }); v.evidence.forEach { e -> println("      · ${e.text}") }; println("      확인: " + v.tests.take(6).joinToString { it.test.id }) } } }
        println(report(r))
    }
}
