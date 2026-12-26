package dev.semanti.scan.core.diag

import dev.semanti.scan.core.heavy.Volts

import dev.semanti.scan.core.obd.DtcText
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.SensorDiagnosis
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min

/** 같이 봐야 하는 고장 하나. 원인을 나눠 쓰는 고장코드끼리 묶은 것 */
data class Problem(val id: String, val title: String, val families: List<Family>, val codes: List<CodeFact>, val order: Int, val desc: String, val symptom: String? = null) {
    /** 코드 없이 센서 값만 보고 세운 문제인지 */
    val fromSensors get() = codes.isEmpty() && symptom == null
}

/** 근거 한 줄. weight 가 + 면 의심이 커지고 - 면 줄어요 */
data class Reason(val text: String, val weight: Double)

data class Candidate(
    val key: String, val id: String, val name: String, val how: String, val why: String, val part: String, val kind: String,
    val p: Double, val reasons: List<Reason>, val confirmed: Boolean, val ruledOut: Boolean, val lead: Boolean = false,
    /** 고치는 법 · 고친 뒤 확인 */ val fix: String = "", val after: String = "",
) {
    val level get() = when { confirmed && p >= 0.5 -> "확인됨"; ruledOut -> "배제"; p >= 0.40 -> "유력"; p >= 0.18 -> "의심"; p >= 0.07 -> "가능"; else -> "낮음" }.let { if (it == "유력" && !lead) "의심" else it }
    val pct get() = Math.round(p * 100).toInt()
}

/** 다음에 할 확인. gain 은 이 시험으로 후보가 얼마나 갈리는지(0~1) */
data class NextTest(val test: DiagTest, val title: String, val target: String?, val gain: Double, val splits: String)

data class Answer(val problemId: String, val testId: String, val outcome: String, val detail: String = "")

data class ProblemView(val problem: Problem, val candidates: List<Candidate>, val evidence: List<Ev>, val tests: List<NextTest>, val done: List<Pair<DiagTest, Outcome>>, val doneDetail: List<String>, val note: String?) {
    val top get() = candidates.first()
    /** 더 확인하지 않아도 될 만큼 갈렸는지 */
    val settled get() = top.confirmed && top.p >= 0.6 || top.p >= 0.93
    /** 지금 볼 만한 후보(너무 낮은 건 접어 둬요) */
    val shown get() = candidates.filterIndexed { i, c -> i < 3 || c.p >= 0.05 }.take(7)
}

/**
 * 진단 한 번. 사실(차에서 읽은 값)과 답(확인 시험 결과)만 갖고 있고, 후보 순위는 늘 처음부터 다시 계산해요.
 * 그래서 되돌리기·센서 다시 재기가 안전하고, AI 가 없어도 끝까지 돌아가요.
 */
data class DiagSession(val facts: Facts, val answers: List<Answer> = emptyList(), val aiVotes: Map<String, List<String>> = emptyMap(), val kb: Kb = Kb.default, val aiWeight: Double = 1.0) {
    val problems: List<Problem> by lazy { Cluster.build(kb, facts) }
    private val views = HashMap<String, ProblemView>()
    fun view(id: String): ProblemView = views.getOrPut(id) { Ranker.view(this, problems.first { it.id == id }) }
    fun all(): List<ProblemView> = problems.map { view(it.id) }

    /** AI 도구·기록용 */
    fun toMap(): Map<String, Any?> = linkedMapOf("vehicle" to facts.vehicle, "engine" to facts.kind.label, "symptom" to facts.symptom?.let { kb.byId[it]?.title }, "note" to facts.note.ifBlank { null }, "quiet" to facts.quiet,
        "unreadUnits" to facts.missed, "oddReadings" to facts.odd.map { "${it.item}: ${it.evidence} — ${it.detail}" }, "changedFromUsual" to facts.usual.map { it.toMap() },
        "problems" to all().map { v -> linkedMapOf("id" to v.problem.id, "title" to v.problem.title, "codes" to v.problem.codes.map { "${it.code} ${it.desc} (${it.system}, ${it.state})" },
            "drive" to kb.drive(v.problem.families.map { it.id })?.let { "${it.label}: ${it.text}" }, "note" to v.note, "evidence" to v.evidence.map { it.text },
            "causes" to v.shown.mapIndexed { i, c -> linkedMapOf("key" to c.key, "name" to c.name, "percent" to c.pct, "level" to c.level, "why" to c.why, "check" to c.how, "reasons" to c.reasons.take(5).map { (if (it.weight > 0) "+ " else "- ") + it.text }) +
                // 고치는 법은 앞쪽 셋만(글이 길어지지 않게)
                (if (i < 3) mapOf("repair" to c.fix, "afterRepair" to c.after) else emptyMap()) + (Limits.workshop(c.id, facts.kind)?.let { mapOf("workshopOnly" to it) } ?: emptyMap()) },
            "nextTests" to v.tests.take(4).map { t -> linkedMapOf("test" to t.test.id, "title" to t.title, "byApp" to t.test.auto, "how" to t.test.how, "separates" to t.splits, "outcomes" to t.test.outcomes.associate { it.key to it.label }) },
            "roadTest" to Trip.advice(v, facts), "done" to v.done.mapIndexed { i, (t, o) -> "${t.title}: ${o.label} ${v.doneDetail[i]}".trim() }) })

    fun answer(a: Answer) = copy(answers = answers.filterNot { it.problemId == a.problemId && it.testId == a.testId } + a)
    fun undo() = copy(answers = answers.dropLast(1))
    fun vote(problemId: String, keys: List<String>, weight: Double) = copy(aiVotes = aiVotes + (problemId to keys), aiWeight = weight)
}

/** 코드·증상 → 고장 묶음 → 원인을 나눠 쓰는 것끼리 합치기 */
object Cluster {
    /** 결과로 따라 뜨는 코드(다른 고장을 먼저 고쳐야 하는 묶음) */
    private val FOLLOW = mapOf("cat" to setOf("misfire", "lean", "rich", "o2front"), "dpf" to setOf("egrhigh", "boostlow", "misfired", "egt"), "evleak" to emptySet(), "caninv" to setOf("can", "canbus"))

    fun build(kb: Kb, f: Facts): List<Problem> {
        val byFam = LinkedHashMap<Family, MutableList<CodeFact>>()
        run {
            val at = LinkedHashMap<String, Pair<Family, MutableList<CodeFact>>>(); val loose = mutableListOf<CodeFact>()
            f.codes.forEach { c -> kb.familiesOf(c.code, f.kind).also { if (it.isEmpty()) loose += c }.forEach { at.getOrPut(it.id) { (kb.byId[it.id] ?: it) to mutableListOf() }.second.add(c) } }
            // 묶음이 없는 코드는 같은 부품끼리 모아서 공개 사전의 원인으로 묶음을 만들어요("회로 낮음"과 "회로 높음"이 따로 놀지 않게)
            loose.map { generic(it) to it }.groupBy { it.first.target }.values.forEach { g -> val x = g.map { it.first }.reduce { a, b -> a.copy(codes = a.codes + b.codes, causes = (a.causes.keys + b.causes.keys).associateWith { k -> (a.causes[k] ?: 0.0) + (b.causes[k] ?: 0.0) }) }
                at[x.id] = x to g.map { it.second }.toMutableList() }
            at.values.forEach { (fam, cs) -> byFam[fam.with(cs.map { it.code })] = cs }
        }
        // 변속기 알림 코드(P0700)는 진짜 변속기 코드가 있으면 뺄 필요가 있어요
        if (byFam.keys.any { it.id in setOf("tslip", "tsol", "tcc", "tspd", "ttemp", "inhib", "eclutch", "eop") }) byFam.keys.removeAll { it.id == "tcmreq" }
        // 센서 회로 코드가 셋 이상이면 5V 전원선이 공통 원인일 수 있어요
        val sensorCkt = byFam.keys.filter { it.id in setOf("maf", "map", "iat", "ect", "o2front", "etc", "pedal", "cam", "crank", "railsens", "dpfs", "egt", "evpress", "flevel") }
        if (sensorCkt.size >= 3 && byFam.keys.none { it.id == "vref" }) kb.byId["vref"]?.let { v -> byFam[v] = sensorCkt.flatMap { byFam.getValue(it) }.toMutableList() }
        // 코드가 없어도 값이 뚜렷하게 벗어났으면 그 문제로 세워요
        signs(f).filter { id -> byFam.keys.none { it.id == id } }.mapNotNull { kb.byId[it] }.filter { it.fuel.ok(f.kind) }.forEach { byFam[it] = mutableListOf() }
        // 시운전에서 잡은 이상도 그 고장으로 세워요(고른 증상이 따로 없을 때 달리다 꺼진 것 포함)
        f.trip.mapNotNull { it.family }.distinct().filter { id -> byFam.keys.none { it.id == id } }.mapNotNull { kb.byId[it] }.filter { it.fuel.ok(f.kind) && !(it.symptom && f.symptom != null) }.take(3).forEach { byFam[it] = mutableListOf() }
        f.look.filter { id -> byFam.keys.none { it.id == id } }.mapNotNull { kb.byId[it] }.filter { it.fuel.ok(f.kind) }.forEach { byFam[it] = mutableListOf() }
        val sym = f.symptom?.let { kb.byId[it] }
        sym?.let { byFam[it] = mutableListOf() }

        val fams = byFam.keys.toList(); val parent = IntArray(fams.size) { it }
        fun root(i: Int): Int { var x = i; while (parent[x] != x) x = parent[x]; return x }
        val alone = sym?.takeIf { it.id in ENGINE_OFF && oneCylinder(f) }
        for (i in fams.indices) for (j in 0 until i) if (fams[i] != alone && fams[j] != alone) if (overlap(fams[i], fams[j]) >= (if (fams[i].symptom || fams[j].symptom) 0.20 else 0.15) || vrefPair(fams[i], fams[j], sensorCkt)) parent[root(i)] = root(j)
        return fams.indices.groupBy { root(it) }.values.map { idx ->
            val fs = idx.map { fams[it] }.sortedWith(compareBy({ it.symptom }, { it.order }))
            val codes = fs.flatMap { byFam.getValue(it) }.distinct()
            val head = fs.first()
            Problem(fs.joinToString("+") { it.id }, title(fs), fs, codes, if (alone in fs) 0 else orderOf(fs, codes, f), head.desc, sym?.takeIf { it in fs }?.id)
        }.sortedWith(compareBy({ it.order }, { -it.codes.count { c -> c.live } }))
    }
    /** 한 실린더만 실화해서는 시동이 안 걸리거나 꺼지지 않아요. 그럴 때는 손님이 말한 증상을 코드와 묶지 않고 맨 앞에 따로 세워요 */
    internal val ENGINE_OFF = setOf("s_nocrank", "s_nostart", "s_stall")
    internal fun oneCylinder(f: Facts) = f.misfireCyl != null || f.codes.map { it.code }.toSet().let { c -> "P0300" !in c && c.count { it.matches(Regex("P03(0[1-9]|1[0-2])")) } == 1 }
    /** 벗어난 값 하나를 어느 고장으로 볼지. 값만으로는 문제를 세우지 않지만, 사람이 누르면 여기서부터 원인을 좁혀요 */
    fun familyOf(x: SensorDiagnosis.Finding, k: EngineKind): String? = when {
        x.item.startsWith("연료 보정") -> if ("희박" in x.detail) "lean" else "rich"
        x.item == "냉각수 온도" -> if ("과열" in x.detail) "overheat" else "thermo"
        x.item.endsWith("전압") -> if ("과충전" in x.detail) "overv" else "volt"
        x.item == "앞 산소센서" -> "o2front"
        x.item == "촉매 상태" -> "cat"
        x.item == "공회전 안정" -> "s_idleshake"
        x.item == "공회전 흡기 압력" -> "map"
        x.item == "공기 유량(MAF)" -> "maf"
        x.item == "연료 레일 압력" -> if ("낮" in x.detail) (if (k == EngineKind.DIESEL) "raillowd" else "raillow") else "railhigh"
        else -> null
    }?.takeIf { id -> Kb.default.byId[id]?.fuel?.ok(k) == true }
    private fun signs(f: Facts): List<String> = buildList {
        val rt = f.idle["runtime"]?.avg ?: 0.0; val t = f.worstTrim(); val c = f.coolant; val v = f.voltage
        if (f.running && f.kind.spark && f.warm && t != null) { if (t > 15) add("lean") else if (t < -15) add("rich") }
        if (f.misfireCyl != null && f.misfire.values.max() >= 30) add(if (f.kind.spark) "misfire" else "misfired")
        if (c != null) { if (c > 110 && c < 135) add("overheat") else if (f.running && rt > 1200 && c in 20.0..65.0 && f.kind.spark) add("thermo") }
        if (v != null && f.running && !Volts.converted(v)) { val n = v / Volts.k(v); if (n > 15.2) add("overv") else if (n < 12.6) add("volt") }   // 24V 차는 반으로 나눠 봐요
        f.idle["frp"]?.avg?.let { if (f.running && f.kind == EngineKind.DIESEL && it in 1000.0..18_000.0 && (f.rpm ?: 0.0) < 1100) add("raillowd") }
    }

    private fun vrefPair(a: Family, b: Family, ckt: List<Family>) = (a.id == "vref" && b in ckt) || (b.id == "vref" && a in ckt)

    private fun orderOf(fs: List<Family>, codes: List<CodeFact>, f: Facts): Int {
        val o = fs.minOf { it.order }
        // 끊겼다던 상대 제어기가 지금 다 대답하면 급한 고장이 아니에요
        val lost = codes.mapNotNull { Rules.LOST[it.code] }
        return when { fs.all { it.id == "can" } && lost.isNotEmpty() && lost.all { it in f.answered } -> o + 5; fs.any { it.symptom } -> min(o, 3); codes.isNotEmpty() && codes.none { it.live } -> o + 5; else -> o }
    }

    /** 두 묶음이 원인을 얼마나 나눠 쓰는지(0~1) */
    private fun overlap(a: Family, b: Family): Double {
        val sa = a.causes.values.sum(); val sb = b.causes.values.sum()
        return a.causes.filterKeys { !it.startsWith("_") }.entries.sumOf { (k, w) -> b.causes[k]?.let { min(w / sa, it / sb) } ?: 0.0 }
    }

    private fun title(fs: List<Family>): String {
        val t = fs.filter { it.id != "vref" }.map { it.title }.distinct()
        return if (t.size <= 2) t.joinToString(" + ") else t.take(2).joinToString(" + ") + " 외 ${t.size - 2}"
    }

    fun followNote(p: Problem, all: List<Problem>): String? {
        val src = p.families.flatMap { FOLLOW[it.id].orEmpty() }.toSet()
        val before = all.filter { it.id != p.id && it.families.any { f -> f.id in src } }
        return if (before.isEmpty()) null else "'${before.first().title}' 문제를 먼저 고치고 다시 판단하세요. 그 고장 때문에 따라 뜬 코드일 수 있어요"
    }

    /** 지식에 없는 코드: 공개 코드 사전의 제목으로 부품 이름을 만들고, 그 코드에 적힌 흔한 원인으로 봐요. 사전에도 없으면 배선·부품·제어기 순서예요 */
    fun generic(c: CodeFact): Family {
        val known = !DtcText.unsure(c.code)
        val desc = c.desc.ifBlank { DtcText.describe(c.code) }
        // 테슬라 경고 번호: 뜻이 문장이라 그대로 제목으로 쓰고, 어느 제어기인지만 대상으로 봐요
        dev.semanti.scan.core.tesla.TeslaCheck.alertOf(c.code)?.let { a -> return Family("g_" + c.code, a.text.substringBefore(". ").take(40), listOf(c.code to c.code), FuelCond.ALL, if (a.level >= 3) 2 else 6, a.unit.substringBefore("("), "테슬라 경고 번호예요. 차 화면의 서비스 모드와 테슬라 공개 정비지침서에서 같은 번호의 점검 순서를 볼 수 있어요",
            if ("통신" in a.text) mapOf("modpow" to 2.0, "can" to 1.6, "lowv" to 1.6, "modecu" to 0.6) else mapOf("_wire" to 2.0, "_act" to 1.8, "_power" to 1.0, "_soft" to 0.9, "lowv" to 0.6, "_ecu" to 0.5)) }
        val t = desc.substringBefore(" — ").take(40)
        val net = dev.semanti.scan.core.obd.SystemGroup.ofCode(c.code, c.system) == dev.semanti.scan.core.obd.SystemGroup.NETWORK
        val often = Common.causes(c.code.substringBefore('-')).filterKeys { it in Kb.default.causes }
        if (known && often.size >= 2) return Family("g_" + c.code, t, listOf(c.code to c.code), FuelCond.ALL, if (often.keys.any { it in Ranker.HV_ONLY }) 3 else 6, partName(t),
            "이 코드에 흔한 원인을 공개 고장코드 사전에서 가져왔어요. 정비지침서에 이 코드의 점검 절차가 있으면 그쪽이 먼저예요", often)
        return Family("g_" + c.code, if (known) t else "${c.code} (뜻을 모르는 코드)", listOf(c.code to c.code), FuelCond.ALL, 6, if (known) partName(t) else "${c.code} 관련 부품",
            if (known) "이 코드는 앱의 정비 규칙에 없어서 일반 순서로 봐요. 정비지침서의 코드별 점검 절차가 먼저예요" else "제조사 전용 코드일 수 있어요. 정비지침서에서 코드를 찾아보는 게 먼저예요",
            if (net) mapOf("modpow" to 2.0, "can" to 1.6, "lowv" to 1.6, "modecu" to 0.8) else mapOf("_wire" to 2.2, "_sensor" to 2.2, "_power" to 0.8, "lowv" to 0.5, "_ecu" to 0.4))
    }

    /** 코드 하나를 찾아볼 때: 고장 묶음이 있으면 그것, 없으면 공개 사전에 적힌 흔한 원인. 둘 다 없으면 null */
    fun about(kb: Kb, code: String, kind: dev.semanti.scan.core.obd.EngineKind): Family? = kb.familiesOf(code, kind).firstOrNull()
        ?: code.substringBefore('-').takeIf { it.length == 5 && Common.causes(it).size >= 2 && !DtcText.unsure(it) }?.let { generic(CodeFact(it, code, "확정", "", "", DtcText.describe(it))) }

    /** "냉각수 온도 센서 6 회로 신호 높음" → "냉각수 온도 센서 6" */
    fun partName(desc: String): String {
        val cut = desc.replace(Regex("\\(.*?\\)"), "").split(Regex(" (회로|신호|범위|성능|작동|통신|전압|이상|고장|불량|단선|단락|제어 (회로|범위)|간헐|높음|낮음|없음|학습|결함|오류)")).first().trim(' ', '-', '·', ',')
        return cut.takeIf { it.length in 2..28 } ?: "관련 부품"
    }

    /** 코드가 가리키는 실린더(P0303 → 3) */
    fun cylinderOf(code: String): Int? {
        if (code.length < 5 || code[0] != 'P') return null
        // 번호에 A~F 가 든 묶음: 공연비 차이(P219C~), 인젝터 회로(P02EE~), 예열 플러그(P06B9~, P06C5~), 인젝터 보정 학습(P02CC~, 실린더마다 둘)
        code.substring(1, 5).toIntOrNull(16)?.let { h -> when (h) { in 0x219C..0x21A7 -> return h - 0x219C + 1; in 0x02EE..0x02F9 -> return h - 0x02EE + 1; in 0x06B9..0x06C4 -> return h - 0x06B9 + 1; in 0x06C5..0x06D0 -> return h - 0x06C5 + 1; in 0x02CC..0x02DB -> return (h - 0x02CC) / 2 + 1 } }
        val n = code.substring(1, 5).toIntOrNull() ?: return null
        return when (n) { in 301..312 -> n - 300; in 201..212 -> n - 200; in 351..362 -> n - 350; in 261..296 -> (n - 261) / 3 + 1; in 2300..2335 -> (n - 2300) / 3 + 1; in 671..682 -> n - 670; else -> null }
    }
    fun cylinders(p: Problem, f: Facts): List<Int> {
        val fromCode = p.codes.filter { it.live }.mapNotNull { cylinderOf(it.code) }.distinct().sorted()
        return fromCode.ifEmpty { listOfNotNull(f.misfireCyl.takeIf { p.families.any { x -> x.id == "misfire" || x.id == "misfired" || x.id == "s_idleshake" || x.id == "s_startshake" || x.id == "s_lowpower" } }) }
    }
}

object Ranker {
    private const val NORMAL = 0.75
    /** 한 결과가 원인 하나를 확인해 주려면 다른 원인보다 이만큼은 더 뚜렷해야 해요 */
    private const val SURE_GAP = 1.4
    private val AI_VOTE = listOf(0.47, 0.26, 0.14)

    fun view(s: DiagSession, p: Problem): ProblemView {
        val kb = s.kb; val cyls = Cluster.cylinders(p, s.facts)
        val hasSym = p.families.any { it.symptom }
        // 처음 의심(현장에서 흔한 정도) — 여러 코드를 한꺼번에 설명하는 원인일수록 커져요
        val prior = LinkedHashMap<String, Double>(); val explains = HashMap<String, MutableSet<String>>()
        p.families.forEach { f ->
            val sum = f.causes.values.sum()
            val codes = p.codes.filter { f.hits(it.code) }
            val imp = when { f.symptom -> 0.9; codes.isNotEmpty() && codes.none { it.live } -> 0.5; else -> 1.0 }
            f.causes.forEach { (id, w) ->
                val key = if (id.startsWith("_")) "$id@${f.id}" else id
                prior[key] = (prior[key] ?: 0.0) + imp * w / sum
                explains.getOrPut(key) { mutableSetOf() } += f.id
            }
        }
        // 디젤은 흡기에 진공이 없어요. 공기가 새는 곳은 과급 호스와 인터쿨러예요
        if (s.facts.kind == EngineKind.DIESEL && p.codes.isNotEmpty()) prior.remove("vleak")?.let { v -> prior.merge("boostleak", v * 0.7, Double::plus); explains.getOrPut("boostleak") { mutableSetOf() } += explains.remove("vleak").orEmpty() }
        // 손님이 "고친 뒤부터"라거나 새로 단 장치가 있다고 하면, 묶음에 없어도 후보에 넣어요
        val heard = kb.heard(s.facts.note)
        prior.values.sum().let { all -> ANYWHERE.forEach { (k, share) -> if (k !in prior && heard.any { (it.effects[k] ?: 0.0) >= 0.5 }) prior[k] = all * share } }
        // 이 차에 없는 부품은 빼요(경유차의 점화플러그, 휘발유차의 고전압 배터리)
        // 고전압 코드가 떴으면 엔진 종류를 잘못 짚었어도 고전압 부품이 있는 차예요
        val drop = absent(s.facts.kind) - (if (p.families.any { f -> f.causes.keys.count { it in HV_ONLY } >= 1 && f.id !in LOOSE_HV }) HV_ONLY else emptySet())
        if (prior.keys.count { it !in drop } >= 2) prior.keys.removeAll { it in drop }
        // 하이브리드는 발전기·스타터 대신 모터(HSG)와 전력 변환기(LDC)를 써요
        if (s.facts.kind == EngineKind.HYBRID) listOf("alt", "starter").forEach { k -> prior[k]?.let { prior[k] = it * 0.12 } }
        val follow = Cluster.followNote(p, s.problems)
        if (follow != null) prior["follow"] = prior.values.sum() * 0.8
        // 이 문제의 후보와 상관있는 근거만 남겨요
        val ev = (heard.map { Ev(if (it.text.startsWith(Kb.SOUND)) it.text else "손님 말: ${it.text}", it.effects) } + listOfNotNull(Replaced.evidence(s.facts.note, prior.keys, kb)) + Rules.of(s.facts, p) + Trip.evidence(s.facts, p) + Usual.evidence(s.facts, p) + extra(p, s, cyls) + Learned.evidence(s.facts.past, p, prior)).filter { e -> prior.keys.any { abs(weightOf(e.w, it)) >= 0.15 } }
        val answered = s.answers.filter { it.problemId == p.id }.mapNotNull { a -> kb.test(a.testId)?.let { t -> t.outcomes.firstOrNull { it.key == a.outcome }?.let { o -> Triple(t, o, a) } } }

        val score = LinkedHashMap<String, Double>(); val why = HashMap<String, MutableList<Reason>>(); val confirm = HashSet<String>(); val out = HashSet<String>()
        // 직접 확인한 결과(바꿔 끼우기·눈으로 보기)만 '확인됨'이에요. 앱이 잰 값은 원인을 좁힐 뿐이라 훨씬 뚜렷할 때만 쳐 줘요.
        // 같은 결과를 낼 수 있는 원인이 또 있으면 아직 확인된 게 아니에요(다음 시험으로 갈라요)
        answered.forEach { (t, o, _) -> val w = prior.keys.associateWith { weightOf(o.effects, it) }
            w.filterValues { it >= (if (t.auto) 3.0 else 2.4) }.forEach { (k, x) -> if (w.all { (j, y) -> j == k || x - y >= SURE_GAP }) confirm += k } }
        prior.forEach { (k, v) ->
            val n = explains[k]?.size ?: 1
            var x = ln(v * (1 + 0.6 * (n - 1)))
            val rs = why.getOrPut(k) { mutableListOf() }
            if (n > 1) rs += Reason("코드·증상 ${n}가지를 한꺼번에 설명해요", 0.3 * n)
            ev.forEach { e -> val w = weightOf(e.w, k); if (w != 0.0) { x += w; if (abs(w) >= 0.25) rs += Reason(e.text, w) } }
            answered.forEach { (t, o, a) -> val w = weightOf(o.effects, k); if (w != 0.0) { x += w; rs += Reason((if (t.id.startsWith(Replaced.ID)) Replaced.say(t, o) else "${t.title}: ${o.label}") + (a.detail.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""), w); if (w <= -2.0) out += k } }
            s.aiVotes[p.id]?.indexOf(k)?.takeIf { it in 0..2 }?.let { x += AI_VOTE[it] * s.aiWeight }
            score[k] = x
        }
        val prob = softmax(score)
        val cands = prob.entries.sortedByDescending { it.value }.mapIndexed { rank, (k, v) ->
            val id = k.substringBefore('@'); val c = kb.causes.getValue(id)
            val target = if ('@' in k) p.families.first { it.id == k.substringAfter('@') }.target else ""
            var name = c.name.replace("{t}", target)
            if (c.perCyl && cyls.isNotEmpty() && !hasSymOnly(p)) name = cyls.take(3).joinToString("·") + "번 " + name
            val g = safe(k)   // 고전압과 에어백은 흔들거나 재 보라는 말 대신 안전한 순서부터
            Candidate(k, id, name, g?.how ?: c.how, c.why, c.part.replace("{t}", target).ifBlank { p.families.first().title }, c.kind, v, why.getValue(k).sortedByDescending { abs(it.weight) }, k in confirm && v >= 0.3, k in out && v < 0.07, rank == 0, g?.fix ?: c.fix, g?.after ?: c.after)
        }
        return ProblemView(p, cands, ev, nextTests(s, p, score, answered.map { it.first.id }.toSet() + listened(s.facts.note), cyls, hasSym), answered.map { it.first to it.second }, answered.map { it.third.detail }, follow)
    }
    /** 소리 화면에서 녹음하고 온 진단이면, 같은 소리를 다시 녹음하라거나 어떤 소리냐고 또 묻지 않아요 */
    private fun listened(note: String): Set<String> = if (!note.startsWith(Kb.SOUND)) emptySet() else
        setOf("listen_engine", "listen_idle", "listen_start", "listen_drive", "listen_brake", "listen_turn", "noise_kind", "click") + (if ("회전수를 따라" in note || "회전수와 상관없" in note) setOf("listen_rev", "rev_noise") else emptySet())
    private fun hasSymOnly(p: Problem) = p.codes.isEmpty() && p.families.all { it.symptom && it.id !in setOf("s_idleshake", "s_startshake", "s_lowpower") }

    val SPARK_ONLY = setOf("ckplearn", "plug", "coil", "coilw", "plugoil", "purge", "evhose", "ccv", "ftps", "cap", "cat", "o2f", "o2r", "knocks", "knockreal")
    val DIESEL_ONLY = setOf("glow", "glowr", "fair", "retflow", "dpfclog", "dpfash", "dpfs", "shorttrip", "def", "defpump", "nox", "scr", "vgt")
    /** 흡기에 진공이 걸리는 엔진(휘발유·LPG)에서만 뜻이 있는 원인 */
    val VACUUM = setOf("vleak", "thr", "ivcarbon")
    /** 하이브리드·전기차에만 있는 것 */
    val HV_ONLY = setOf("hvsupply", "hvcell", "hviso", "hvcool", "hvil", "hvcont", "inverter", "drvmotor", "obc", "evse", "evcold")
    /** 고전압 부품의 묶음. 배선을 흔들거나 커넥터를 재 보라고 하면 안 돼요. 자격이 있는 사람이 하는 시험(hv_conn 등)이 따로 있어요 */
    private val HV_LINES = setOf("hvbat", "hviso", "hvrelay", "hvtemp", "motorinv", "resolver", "charge", "ecomp")
    /** 배선을 흔들거나 재는 것만으로 사람이 다칠 수 있는 묶음: 고전압과 에어백 */
    internal val HANDS_OFF = HV_LINES + "srs"
    private class Safe(val how: String, val fix: String, val after: String)
    private val SRS_SAFE = Safe("배터리 (-) 를 떼고 3분 넘게 기다린 뒤에만 만져요. 시트 밑과 핸들 아래 노란 커넥터를 끝까지 다시 꽂아 봐요. 에어백 쪽 단자에 저항계를 직접 대면 터질 수 있어요",
        "에어백 작업 자격이 있는 사람이 고쳐요. 배선은 잇지 말고 통째로 바꿔요", "차 안에 사람이 없을 때 배터리를 다시 연결하고, 지운 뒤 경고등이 꺼지는지 봐요")
    private val HV_SAFE = Safe("고전압 작업 자격이 있는 사람만 해요. 전원을 완전히 끊고 기다린 뒤 신호 커넥터의 물기 · 녹 · 핀을 봐요. 주황색 배선은 만지지 마세요",
        "고전압을 다루는 정비소에서 고쳐요. 주황색 배선은 잇지 말고 통째로 바꿔요", "다시 켰을 때 절연과 인터록 고장이 안 뜨는지 봐요")
    private fun safe(key: String): Safe? = key.substringAfter('@', "").let { if (it == "srs") SRS_SAFE else if (it in HV_LINES) HV_SAFE else null }.takeIf { !key.startsWith("_ecu") && !key.startsWith("_soft") }
    private val TOUCH = setOf("wiggle", "supply", "ecu_pin", "wire_ohm", "sensor_swap")
    /** 일반 차에서도 뜨는 묶음(고전압 원인이 같이 적혀 있을 뿐) */
    private val LOOSE_HV = setOf("s_battery", "volt", "ldc")
    /** 전기차에 없는 것 */
    val ENGINE_ONLY = setOf("alt", "starter", "belt", "vleak", "pcv", "thr", "egro", "egrv", "egrc", "inj", "injw", "injleak", "lpump", "ffilter", "hpump", "railreg", "railsens", "fprelay", "fquality", "comp", "hgasket", "chain", "phaser", "ocv", "turbo", "wgate", "boostleak", "boosts", "catclog", "exleak",
        "maf", "maps", "afilter", "oil", "oilpump", "oilburn", "bearing", "lifter", "camsens", "cranksens", "tonering", "ivcarbon", "acv", "exhang")
    /** 이 종류의 차에는 없는 원인 */
    fun absent(k: EngineKind): Set<String> = when (k) {
        EngineKind.DIESEL -> SPARK_ONLY + HV_ONLY + VACUUM; EngineKind.GASOLINE, EngineKind.LPG -> DIESEL_ONLY + HV_ONLY; EngineKind.HYBRID, EngineKind.UNKNOWN -> DIESEL_ONLY; EngineKind.EV -> SPARK_ONLY + DIESEL_ONLY + ENGINE_ONLY }

    /** 어느 고장에서나 까닭이 될 수 있는 것 → 손님 말에 나왔을 때 처음 주는 몫 */
    private val ANYWHERE = mapOf("wrongpart" to 0.04, "aftm" to 0.04)

    /** 묶음 바깥 사정에서 오는 근거 */
    private fun extra(p: Problem, s: DiagSession, cyls: List<Int>): List<Ev> = buildList {
        val other = s.problems.filter { it.id != p.id }.flatMap { it.families }.map { it.id }.toSet()
        val fam = p.families.map { it.id }.toSet()
        if ("volt" in other && fam.any { it == "can" || it == "canbus" || it == "ecu" || it == "mdps" || it == "abs" }) add(Ev("전원 전압 코드가 같이 있어요 — 전압이 낮으면 이런 코드가 따라 떠요", mapOf("lowv" to 1.2, "batt" to 0.5)))
        if (cyls.size == 2 && cyls[1] - cyls[0] == 1 && "misfire" in fam) add(Ev("붙어 있는 ${cyls[0]}·${cyls[1]}번 실린더가 같이 실화해요", mapOf("hgasket" to 1.0, "comp" to 0.5, "coil" to -0.3)))
        if ("cat" in fam && other.any { it == "misfire" || it == "lean" || it == "rich" }) add(Ev("실화·연료 보정 코드가 같이 있어요 — 촉매 코드는 그 결과일 수 있어요", mapOf("follow" to 0.4)))
        if ("misfire" in fam && "lean" in fam && cyls.size == 1) add(Ev("한 실린더만 실화해도 남은 산소 때문에 희박 코드가 같이 떠요", mapOf("coil" to 0.5, "plug" to 0.3, "coilw" to 0.3, "inj" to 0.3)))
        if ("vref" in fam && p.families.size > 2) add(Ev("센서 ${p.families.size - 1}개가 한꺼번에 이상해요 — 같이 쓰는 5V 전원선이 공통이에요", mapOf("_wire@vref" to 1.0, "_sensor@vref" to 0.8)))
    }

    fun weightOf(w: Map<String, Double>, key: String): Double {
        val id = key.substringBefore('@')
        return (w[key] ?: 0.0) + (if ('@' in key) w[id] ?: 0.0 else 0.0)
    }
    fun softmax(m: Map<String, Double>): Map<String, Double> { if (m.isEmpty()) return emptyMap(); val mx = m.values.max(); val e = m.mapValues { exp(it.value - mx) }; val s = e.values.sum(); return e.mapValues { it.value / s } }
    private fun entropy(m: Collection<Double>) = -m.sumOf { if (it <= 1e-9) 0.0 else it * ln(it) }

    private fun nextTests(s: DiagSession, p: Problem, score: Map<String, Double>, done: Set<String>, cyls: List<Int>, hasSym: Boolean): List<NextTest> {
        val prob = softmax(score); val h = entropy(prob.values).coerceAtLeast(1e-6); val f = s.facts
        val ids = p.families.map { it.id }.toSet()
        // 공개 사전으로 만든 묶음은 시험 목록에 이름이 없어요. 그 원인을 확인해 주는 시험을 찾아 써요
        val loose = p.families.filter { it.id.startsWith("g_") }.flatMap { x -> val sum = x.causes.values.sum(); x.causes.filter { (k, w) -> !k.startsWith("_") && w >= 0.12 * sum }.keys }.filter { it in score }.toSet() + ANYWHERE.keys.filter { k -> k in score && p.families.none { k in it.causes } }
        fun fits(t: DiagTest) = t.families.any { it in ids } || (loose.isNotEmpty() && !t.anyScoped && t.outcomes.any { o -> o.effects.any { (k, w) -> w >= 2.4 && k in loose } })
        // 배선·센서처럼 묶음마다 따로 있는 부품은 시험도 묶음마다 따로 해요(의심이 큰 묶음 둘까지)
        val scopedFams = prob.filterKeys { '@' in it }.entries.groupBy { it.key.substringAfter('@') }.mapValues { e -> e.value.sumOf { it.value } }.filterValues { it >= 0.10 }.entries.sortedByDescending { it.value }.take(2).map { it.key }
        return s.kb.tests.filter { t -> t.special != "resample" /* 다시 재기는 화면의 버튼으로 늘 할 수 있어요 */ && f.tesla?.let { dev.semanti.scan.core.tesla.TeslaCheck.known(t.id, it) } != true && t.outcomes.size >= 2 && t.id !in done && Measure.possible(t, f) && (t.fuel.ok(f.kind) || f.kind == EngineKind.UNKNOWN) }.flatMap { t ->
            if (t.anyScoped && scopedFams.isNotEmpty()) scopedFams.filter { it !in HANDS_OFF || t.id !in TOUCH }.map { t.scoped(it) to it } else if (fits(t)) listOf(t to null) else emptyList()
        }.filter { (t, _) -> t.id !in done }.mapNotNull { (t, fam) ->
            val post = expected(t, score, prob)
            val gain = (h - post) / ln(prob.size.toDouble().coerceAtLeast(2.0))
            val target = fam?.let { x -> p.families.firstOrNull { it.id == x }?.target }
            val perCyl = t.id in setOf("coil_swap", "plug_look", "inj_sound")
            val title = when { target != null -> "$target · ${t.title}"; perCyl && cyls.isNotEmpty() -> "${cyls.take(2).joinToString("·")}번 실린더 · ${t.title}"; else -> t.title }
            // 이 시험으로 의심이 가장 크게 바뀌는 후보 둘
            val names = prob.entries.sortedByDescending { (k, v) -> v * (t.outcomes.maxOf { weightOf(it.effects, k) } - t.outcomes.minOf { weightOf(it.effects, k) }) }.take(2)
                .filter { (k, _) -> t.outcomes.any { abs(weightOf(it.effects, k)) >= 0.8 } }.map { (k, _) -> s.kb.causes.getValue(k.substringBefore('@')).name.replace("{t}", target ?: "").substringBefore("(").trim() }
            NextTest(t, title, target, gain, if (names.isEmpty()) "" else names.joinToString(" / "))
        }.filter { it.gain > 0.01 }.sortedByDescending { it.gain / (0.6 + 0.4 * it.test.cost) * (if (it.test.auto) 1.15 else 1.0) }
    }

    /** 이 시험을 하고 난 뒤 남을 불확실함의 기댓값 */
    private fun expected(t: DiagTest, score: Map<String, Double>, prob: Map<String, Double>): Double {
        val n = t.outcomes.size
        val base = DoubleArray(n) { i -> if (t.even) 1.0 / n else if (t.outcomes[i].normal) NORMAL else (1 - NORMAL) / (n - 1).coerceAtLeast(1) }
        val keys = prob.keys.toList()
        val like = keys.map { k -> val v = DoubleArray(n) { i -> base[i] * exp(weightOf(t.outcomes[i].effects, k).coerceIn(-4.0, 4.0)) }; val z = v.sum(); DoubleArray(n) { v[it] / z } }
        var e = 0.0
        for (i in 0 until n) {
            val po = keys.indices.sumOf { prob.getValue(keys[it]) * like[it][i] }
            if (po < 1e-6) continue
            e += po * entropy(keys.indices.map { prob.getValue(keys[it]) * like[it][i] / po })
        }
        return e
    }
}
