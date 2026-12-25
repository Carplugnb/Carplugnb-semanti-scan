package dev.semanti.scan.core

import dev.semanti.scan.core.diag.Answer
import dev.semanti.scan.core.diag.CodeFact
import dev.semanti.scan.core.diag.DiagSession
import dev.semanti.scan.core.diag.DiagTest
import dev.semanti.scan.core.diag.Facts
import dev.semanti.scan.core.diag.Family
import dev.semanti.scan.core.diag.FuelCond
import dev.semanti.scan.core.diag.Kb
import dev.semanti.scan.core.diag.Outcome
import dev.semanti.scan.core.diag.Ranker
import dev.semanti.scan.core.diag.Stat
import dev.semanti.scan.core.obd.DtcText
import dev.semanti.scan.core.obd.EngineGuess
import dev.semanti.scan.core.obd.EngineKind
import kotlin.random.Random

/**
 * 진단 완주 시험. 고장 묶음마다 있을 수 있는 원인을 하나씩 '진짜 원인'으로 심고, 앱이 권하는 확인을 정비사가 차례로 해 준다고 쳐요.
 * 앱이 그 원인까지 좁혀 가는지, 몇 번 만에 가는지, 엉뚱한 원인을 확정하지는 않는지 세요.
 *   DiagBench            요약
 *   DiagBench list       못 간 것·틀린 것 목록
 *   DiagBench 묶음 [원인]  한 경우를 자세히
 */
object DiagBench {
    val kb = Kb.default
    data class Run(val kind: EngineKind, val fam: String, val cause: String, val weight: Double, val solved: Boolean, val wrong: String?, val steps: Int, val first: Int, val path: List<String>, val last: String)

    private fun st(v: Double, sp: Double = 0.0, n: Int = 24) = Stat(n, v - sp, v + sp, v, sp / 1.6)
    /** 데워진 가솔린 2.0 공회전, 이상 없음 */
    private val SPARK = mapOf("rpm" to st(720.0, 12.0), "coolant" to st(90.0), "iat" to st(31.0), "map" to st(32.0, 1.0), "maf" to st(3.1, 0.1), "load" to st(22.0, 1.0), "speed" to st(0.0), "runtime" to st(1100.0, 4.0), "stft1" to st(0.5, 2.0), "ltft1" to st(2.0),
        "o2_b1s1" to st(0.45, 0.35), "o2_b1s2" to st(0.68, 0.04), "ecu_voltage" to st(14.1, 0.1), "fuel_level" to st(55.0))
    /** 데워진 디젤 2.2 공회전, 이상 없음 */
    private val DIESEL = mapOf("rpm" to st(790.0, 8.0), "coolant" to st(86.0), "iat" to st(33.0), "map" to st(101.0), "baro" to st(100.0), "maf" to st(11.5, 0.4), "load" to st(24.0, 1.0), "speed" to st(0.0), "runtime" to st(1100.0, 4.0), "frp" to st(29_000.0, 500.0), "ecu_voltage" to st(14.1, 0.1), "fuel_level" to st(55.0), "dpf_dp" to st(0.6))
    /** 원인이 센서 값에 남기는 자국. 실제로 그렇게 나오는 것만 적어요 */
    private fun mark(cause: String, m: Map<String, Stat>, diesel: Boolean): Map<String, Stat> = m + when (cause) {
        "vleak", "pcv" -> if (diesel) emptyMap() else mapOf("ltft1" to st(17.0), "stft1" to st(5.0, 3.0))
        "lpump", "ffilter" -> if (diesel) mapOf("frp" to st(17_000.0, 2500.0)) else mapOf("ltft1" to st(14.0), "stft1" to st(4.0, 3.0))
        "maf" -> if (diesel) mapOf("maf" to st(5.0)) else mapOf("ltft1" to st(18.0), "maf" to st(2.1, 0.1))
        "purge" -> mapOf("ltft1" to st(-14.0), "stft1" to st(-4.0, 3.0)); "injleak" -> mapOf("ltft1" to st(-16.0), "stft1" to st(-4.0, 3.0))
        "hpump", "retflow", "fair", "railreg" -> if (diesel) mapOf("frp" to st(16_000.0, 3000.0)) else emptyMap()
        "thermo" -> mapOf("coolant" to st(63.0), "runtime" to st(1500.0)); "thermc", "wpump", "fan", "coolow", "hgasket" -> mapOf("coolant" to st(112.0))
        "alt", "belt", "hvsupply" -> mapOf("ecu_voltage" to st(12.3, 0.1)); "egro" -> if (diesel) mapOf("maf" to st(4.4)) else mapOf("map" to st(52.0, 3.0), "rpm" to st(690.0, 90.0))
        "chain" -> if (diesel) emptyMap() else mapOf("map" to st(48.0, 2.0)); "dpfclog", "dpfash" -> mapOf("dpf_dp" to st(3.6)); "dpfs" -> mapOf("dpf_dp" to st(-0.3)); "cat" -> mapOf("o2_b1s2" to st(0.45, 0.33))
        "def" -> mapOf("def_level" to st(4.0)); "coil", "plug", "inj", "comp", "coilw", "injw", "plugoil" -> mapOf("rpm" to st(710.0, 70.0)); "mount" -> mapOf("rpm" to st(722.0, 8.0))
        else -> emptyMap()
    }
    private val ONE_CYL = setOf("coil", "plug", "inj", "comp", "coilw", "injw", "retflow", "plugoil", "injleak")
    private val SPREAD = setOf("vleak", "lpump", "ffilter", "fquality", "egro", "purge", "chain", "maf", "railreg", "fair", "hpump")

    /** 이 원인이 있을 수 있는 엔진. 휘발유·경유 둘 다 되면 둘 다 풀어 봐요 */
    fun kinds(f: Family, cause: String): List<EngineKind> = when (f.fuel) { FuelCond.DIESEL -> listOf(EngineKind.DIESEL); FuelCond.EV -> listOf(EngineKind.EV); FuelCond.SPARK -> listOf(EngineKind.GASOLINE); FuelCond.ALL -> listOf(EngineKind.GASOLINE, EngineKind.DIESEL) }
        .filter { cause !in Ranker.absent(it) }.ifEmpty { if (cause in Ranker.HV_ONLY) listOf(EngineKind.HYBRID) else emptyList() }

    fun facts(f: Family, cause: String, kind: EngineKind): Facts {
        val diesel = kind == EngineKind.DIESEL; val code = f.codes.firstOrNull()?.first?.let { if (f.id == "misfire" || f.id == "misfired") (if (cause in ONE_CYL) "P0303" else "P0300") else it } ?: ALERT[f.id]
        val mis = if (f.id in setOf("misfire", "misfired", "s_idleshake", "s_startshake")) when (cause) { in ONE_CYL -> mapOf(1 to 1, 2 to 0, 3 to 84, 4 to 2); in SPREAD -> mapOf(1 to 21, 2 to 18, 3 to 26, 4 to 19); else -> mapOf(1 to 0, 2 to 1, 3 to 0, 4 to 0) } else emptyMap()
        val noRun = f.id in setOf("s_nocrank", "s_nostart", "start", "immo")
        return Facts("시험차", EngineGuess(kind, "시험"), if (diesel) 2.2 else 2.0, 90_000, listOfNotNull(code?.let { CodeFact(it, it, "확정", "7E0", "엔진 ECM", DtcText.describe(it)) }),
            idle = if (noRun) mapOf("ecu_voltage" to st(if (cause == "batt" || cause == "parasit") 11.8 else 12.6)) else mark(cause, if (diesel) DIESEL else SPARK, diesel), misfire = mis, adapterV = if (noRun) (if (cause == "batt") 11.8 else 12.6) else 14.1,
            answered = setOf("7E0", "7E1", "7D1", "7A0", "7C6", "7D4"), symptom = f.id.takeIf { f.symptom }, seconds = 8.0)
    }

    /** 고장코드로는 안 오고 테슬라 경고 번호로만 오는 묶음 */
    private val ALERT = mapOf("tlow" to "VCSEC_a228")

    /** 진짜 원인을 아는 정비사의 답. 그 원인을 드러내는 결과가 있으면 그것, 없으면 정상 */
    fun oracle(t: DiagTest, key: String, noise: Random? = null): Outcome? {
        val w = t.outcomes.map { Ranker.weightOf(it.effects, key) }
        noise?.let { r -> if (r.nextDouble() < 0.08) return t.outcomes[r.nextInt(t.outcomes.size)] }
        val best = w.indices.maxByOrNull { w[it] } ?: return null
        if (w[best] >= 0.8) return t.outcomes[best]
        return t.outcomes.firstOrNull { it.normal && Ranker.weightOf(it.effects, key) > -1.5 } ?: t.outcomes[best]
    }

    fun solve(f: Family, cause: String, kind: EngineKind, w: Double, noise: Random? = null, max: Int = 10): Run {
        var s = DiagSession(facts(f, cause, kind), kb = kb); val p = s.problems.firstOrNull { x -> x.families.any { it.id == f.id } } ?: return Run(kind, f.id, cause, w, false, "문제를 못 세움", 0, 99, emptyList(), "")
        val key = if (cause.startsWith("_")) "$cause@${f.id}" else cause; var v = s.view(p.id); val first = v.candidates.indexOfFirst { it.key == key } + 1; val path = mutableListOf<String>()
        while (path.size < max && !v.settled) {
            val t = v.tests.firstOrNull() ?: break; val o = oracle(t.test, key, noise) ?: break
            s = s.answer(Answer(p.id, t.test.id, o.key)); v = s.view(p.id); path += "${t.test.id}=${o.label.take(14)}"
        }
        val top = v.top; val ok = top.key == key && (v.settled || top.p >= 0.5)
        return Run(kind, f.id, cause, w, ok, if (top.key != key && v.settled) top.name else null, path.size, first, path, "${top.name} ${top.pct}%" + (if (v.settled) " 확정" else "") + " / 정답 ${v.candidates.firstOrNull { it.key == key }?.pct ?: 0}%")
    }

    fun all(noise: Random? = null): List<Run> = kb.families.flatMap { f ->
        val sum = f.causes.values.sum()
        f.causes.filterKeys { it != "follow" }.flatMap { (c, w) -> val ks = kinds(f, c); ks.map { k -> solve(f, c, k, w / sum / ks.size, noise) } } }

    /** 지식의 빈 곳: 고르는 질문에서 어떻게 답할지 안 적힌 원인, 끝까지 확인할 방법이 없는 원인 */
    fun gaps(): List<String> = buildList {
        kb.families.forEach { f -> f.causes.keys.forEach { c -> val key = if (c.startsWith("_")) "$c@${f.id}" else c
            kinds(f, c).forEach { k ->
                val others = f.causes.keys.filter { it != c && it !in Ranker.absent(k) }.map { if (it.startsWith("_")) "$it@${f.id}" else it }
                val mine = kb.tests.filter { t -> (t.fuel.ok(k)) && t.outcomes.size > 1 && (f.id in t.families || t.anyScoped) }.map { if (it.anyScoped && f.causes.keys.any { x -> x.startsWith("_") }) it.scoped(f.id) else it }.filter { f.id in it.families || '@' in it.id }
                mine.filter { it.even && it.outcomes.all { o -> kotlin.math.abs(Ranker.weightOf(o.effects, key)) < 0.25 } }.forEach { add("질문 ${it.id}: ${f.id} · $c 답 없음") }
                if (mine.none { t -> t.outcomes.any { o -> val x = Ranker.weightOf(o.effects, key); x >= (if (t.auto) 3.0 else 2.4) && others.all { j -> x - Ranker.weightOf(o.effects, j) >= 1.4 } } }) add("확인 방법 없음: ${f.id} · $c ${kb.causes[c]?.name} (${k.label})")
            } } }
    }.distinct()

    fun report(r: List<Run>): String {
        val w = r.sumOf { it.weight }; fun pct(p: (Run) -> Boolean) = r.filter(p).sumOf { it.weight } / w * 100
        return "경우 ${r.size}개(현장에서 흔한 만큼 무게를 둠) · 첫눈에 1순위 %.0f%% · 3순위 안 %.0f%% · 끝까지 찾음 %.0f%% · 엉뚱한 것 확정 %.1f%% · 확인 평균 %.1f번".format(pct { it.first == 1 }, pct { it.first in 1..3 }, pct { it.solved }, pct { it.wrong != null }, r.filter { it.solved }.sumOf { it.steps * it.weight } / r.filter { it.solved }.sumOf { it.weight })
    }

    @JvmStatic fun main(a: Array<String>) {
        kb.problems().take(20).forEach { println("지식 잘못: $it") }
        if (a.firstOrNull() == "gaps") { gaps().forEach { println(it) }; return }
        if (a.isNotEmpty() && a[0] !in setOf("list")) { val f = kb.byId.getValue(a[0]); f.causes.keys.filter { a.size < 2 || it == a[1] }.forEach { c -> kinds(f, c).forEach { k -> val r = solve(f, c, k, 1.0); println("$c ${kb.causes[c]?.name} (${k.label}): 처음 ${r.first}순위 · ${if (r.solved) "찾음" else "못 찾음"} · ${r.steps}번 · ${r.last}"); r.path.forEach { println("      $it") } } }; return }
        val r = all(); println(report(r)); val n = (1..5).flatMap { all(Random(it)) }; println("확인 결과가 8% 틀릴 때: " + report(n))
        if (a.isNotEmpty()) { println("\n== 못 찾은 것(무게 순)"); r.filter { !it.solved }.sortedByDescending { it.weight }.forEach { println("${"%.0f".format(it.weight * 100)}% ${it.kind.label} ${it.fam} · ${it.cause} ${kb.causes[it.cause]?.name} · 처음 ${it.first}순위 · ${it.steps}번 · ${it.last}${it.wrong?.let { x -> "  ← 엉뚱한 확정" } ?: ""}") } }
    }
}
