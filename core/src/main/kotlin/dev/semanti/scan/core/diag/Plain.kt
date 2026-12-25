package dev.semanti.scan.core.diag

import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.DtcText
import dev.semanti.scan.core.obd.Emission
import dev.semanti.scan.core.obd.Readiness
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.SensorDiagnosis
import dev.semanti.scan.core.obd.SensorDiagnosis.Level
import dev.semanti.scan.core.obd.SystemGroup

/**
 * 일반인용 말. 진단은 [DiagSession] 이 그대로 하고, 여기서는 그 결과를 차를 잘 모르는 사람의 말로 바꿔요(plain_kb.txt).
 * 급한 정도는 지어내지 않고 [Kb.drive] 를 따라요. 모르는 것은 모른다고 하고, 못 읽은 것을 '이상 없음'이라고 하지 않아요.
 */
class Plain private constructor(private val says: Map<String, Say>, private val rides: Map<String, String>, private val tries: List<Try>, private val parts: Map<String, Part>, private val checks: Map<String, Check>, private val trips: Map<String, String>, private val faqs: List<Faq>, private val words: List<Word>) {
    class Say(val title: String, val text: String)
    /** 차 주인이 해 볼 일. [go] 는 열어 줄 화면 이름 */
    class Try(val on: Set<String>, val text: String, val go: String?)
    /** [size] 수리 크기: 0 고장이 아님 · 1 가벼움 · 2 보통 · 3 큼 */
    data class Part(val name: String, val text: String, val size: Int) { val sizeWord get() = SIZE[size] }
    class Check(val title: String, val how: String, val answers: List<String>)
    /** 낱말 뜻. [keys] 붙여 쓴 이름들 */
    private class Word(val name: String, val keys: List<String>, val text: String)
    /** 차 주인이 자주 묻는 말과 답. [urgent] 사람이 다칠 수 있는 일이라 AI 를 기다리지 않고 답해요 · [before] 점검한 결과가 없을 때만 · [ev] 전기차에만(true) 또는 엔진 차에만(false) 맞는 답 · [go] 단추 글과 갈 곳 */
    class Faq(val urgent: Boolean, val before: Boolean, val ev: Boolean?, private val all: List<List<String>>, private val none: List<String>, val answer: String, val go: Pair<String, String>?) {
        internal fun hits(t: String) = all.all { g -> g.any { w -> if (w.startsWith("=")) t.trimEnd('.', '!', '?', '~', '^', 'ㅎ', 'ㅋ') == w.drop(1) else w in t } } && none.none { it in t } }

    /** 얼마나 급한지. 앞에 있을수록 급해요 */
    enum class Urgency(val title: String, val short: String) {
        STOP("지금 타지 마세요", "타지 마세요"), SOON("빨리 고쳐야 해요", "빨리 수리"), CHECK("정비소에서 확인해야 해요", "확인 필요"), OK("급한 고장은 아니에요", "급하지 않음"), CLEAR("찾은 고장이 없어요", "고장 없음"), UNKNOWN("아직 알 수 없어요", "모름") }

    /** 의심되는 곳 하나. [level] 얼마나 의심되는지 · [workshop] 차 주인이 직접 하면 안 되는 일이면 그 까닭 */
    class Suspect(val key: String, val part: Part, val level: String, val workshop: String?)
    /** 문제 하나. [old] 지금은 없고 기록만 남은 것 · [byValue] 코드 없이 센서 값만 보고 세운 것 · [settled] 확인이 끝났는지 */
    class Card(val id: String, val title: String, val text: String, val urgency: Urgency, val ride: String, val tries: List<Try>, val suspects: List<Suspect>, val codes: List<CodeFact>, val old: Boolean, val byValue: Boolean, val settled: Boolean, val note: String?)
    /** 점검 결과 전체. [missed] 고장 기록을 끝까지 못 읽은 곳 · [look] 코드는 없지만 벗어난 값 */
    class Report(val urgency: Urgency, val title: String, val text: String, val cards: List<Card>, val old: List<Card>, val missed: List<String>, val look: List<Pair<Say, String?>>)

    // ── 하나씩 ──

    /** 묶음의 쉬운 말. 앱이 모르는 코드로 만든 묶음은 어느 쪽 장치인지만 말해요 */
    fun say(f: Family, codes: List<CodeFact> = emptyList()): Say = says[f.id] ?: run {
        val c = codes.firstOrNull { f.hits(it.code) } ?: codes.firstOrNull(); val code = c?.code ?: f.codes.firstOrNull()?.first ?: ""
        val where = when (if (code.isEmpty()) null else SystemGroup.ofCode(code, c?.system ?: "")) { SystemGroup.POWERTRAIN -> "엔진이나 변속기 쪽"; SystemGroup.CHASSIS -> "브레이크, 핸들, 바퀴 쪽"; SystemGroup.BODY -> "문, 등, 에어백, 실내 장치 쪽"; SystemGroup.NETWORK -> "장치끼리 주고받는 신호 쪽"; null -> "차" }
        Say("${where}에 고장 기록이 있어요", if (code.isEmpty()) f.title else "차가 '${f.title}'(이)라고 알렸어요. 이 고장은 앱이 쉬운 말로 풀지 못해서 그대로 보여 드려요")
    }
    fun symptom(id: String): Say? = says[id]?.takeIf { id.startsWith("s_") }
    /** 지금 타면 안 되는 증상이면 점검보다 먼저 할 말 */
    fun danger(id: String, kb: Kb = Kb.default): String? = if (urgencyOf(kb, id) == Urgency.STOP) "${Urgency.STOP.title}. ${rideOf(id)}." else null

    private fun urgencyOf(kb: Kb, id: String): Urgency = when (kb.drive(listOf(id))?.level) { "stop" -> Urgency.STOP; "soon" -> Urgency.SOON; "ok" -> Urgency.OK; else -> Urgency.CHECK }
    private fun rideOf(id: String): String = rides[id] ?: "얼마나 급한지는 앱이 알 수 없어요. 며칠 안에 정비소에서 확인하세요"

    fun part(c: Candidate, p: Problem): Part {
        val t = if ('@' in c.key) p.families.firstOrNull { it.id == c.key.substringAfter('@') }?.target.orEmpty() else ""
        val base = parts[c.id] ?: return Part(c.name, c.why, 2)
        val cyl = Regex("^([0-9·]+번) ").find(c.name)?.groupValues?.get(1)
        val name = base.name.replace("{t}", t.ifBlank { "이 부품" })
        return Part(if (cyl != null) "$cyl 실린더의 $name" else name, base.text, base.size)
    }

    /** 일반인이 해도 되는 확인인지 */
    fun check(t: DiagTest): Check? = checks[t.id.substringBefore('@')]?.takeIf { '@' !in t.id }
    /** 답 하나의 쉬운 말 */
    fun answer(t: DiagTest, o: Outcome): String = check(t)?.answers?.getOrNull(t.outcomes.indexOfFirst { it.key == o.key }) ?: o.label

    /** 다음에 해 볼 확인. 앱이 재는 것과 눈으로 보고 답하는 것만 */
    fun next(v: ProblemView, n: Int = 2): List<Pair<NextTest, Check>> = if (v.settled) emptyList() else v.tests.mapNotNull { t -> check(t.test)?.let { t to it } }.take(n)

    // ── 문제 하나 ──

    fun card(s: DiagSession, v: ProblemView): Card {
        val p = v.problem; val kb = s.kb
        // 같이 묶인 고장 가운데 제일 급한 것의 말로 보여 줘요. 급하기가 같으면 먼저 볼 것
        val lead = p.families.minBy { urgencyOf(kb, it.id).ordinal }; val say = say(lead, p.codes); val old = p.codes.isNotEmpty() && p.codes.none { it.live }
        val rest = p.families.filter { it.id != lead.id && !it.symptom }.map { say(it, p.codes).title }.filter { it != say.title }.distinct().take(2)
        val suspects = v.shown.filter { !it.ruledOut }.let { l -> l.filterIndexed { i, c -> i == 0 || c.p >= 0.07 } }.take(3).map { c ->
            Suspect(c.key, part(c, p), when (c.level) { "확인됨" -> "확인됐어요"; "유력" -> "가장 의심돼요"; "의심" -> "의심돼요"; else -> "그럴 수도 있어요" }, Limits.workshop(c.id, s.facts.kind)) }
        val ids = p.families.map { it.id }.toSet()
        return Card(p.id, say.title, say.text + (if (rest.isEmpty()) "" else ". 같이 나온 것: ${rest.joinToString(", ")}"), urgencyOf(kb, lead.id), rideOf(lead.id), tries.filter { t -> t.on.any { it in ids } && fits(t, s.facts.kind) }.sortedBy { t -> if (lead.id in t.on) 0 else 1 }.take(2),
            suspects, p.codes.distinctBy { it.code + it.system }, old, p.fromSensors, v.settled, if (v.note != null) "다른 고장 때문에 따라 뜬 것일 수 있어요. 위의 문제를 먼저 고친 뒤 다시 점검하세요" else null)
    }
    /** 전기차에 오일 막대나 냉각수 이야기를 하지 않아요 */
    private fun fits(t: Try, k: EngineKind) = k != EngineKind.EV || t.go != "battery" && listOf("오일", "냉각수", "주유", "키 배터리").none { it in t.text }

    // ── 결과 전체 ──

    fun report(s: DiagSession): Report {
        val f = s.facts; val all = s.all().map { card(s, it) }.sortedBy { it.urgency.ordinal }; val (old, now) = all.partition { it.old }
        fun fresh(id: String?) = id == null || all.none { c -> id in c.id.split('+') }
        val odd = f.odd.map { x -> Cluster.familyOf(x, f.kind) to x.evidence }.filter { fresh(it.first) }.map { (id, how) -> (id?.let { says[it] } ?: Say("정상 범위를 벗어난 값이 있어요", how)) to id }
        // 평소와 다를 뿐 정상 범위 안이에요. 고장 이름을 붙이지 않고 무엇이 얼마나 달라졌는지만 말해요
        val shift = f.usual.filter { fresh(it.family) }.map { x -> Say(if (x.mine) "평소와 달라진 값이 있어요" else "같은 차종의 다른 차와 다른 값이 있어요", "${USUAL[x.key] ?: x.label}: ${x.detail}") to x.family }
        val look = (odd + shift).distinctBy { it.first.title + it.first.text }
        val part = f.missed.isNotEmpty(); val still = !f.running && f.kind != EngineKind.EV && f.tesla == null
        if (now.isNotEmpty()) { val top = now.first(); val stop = now.filter { it.urgency == Urgency.STOP }
            return Report(top.urgency, top.urgency.title, if (stop.size > 1) stop.joinToString(". ") { it.ride }.take(220) else top.ride, now, old, f.missed, look) }
        if (f.quiet) return Report(Urgency.UNKNOWN, Urgency.UNKNOWN.title, "차에서 읽은 것이 없어요. 키를 켜고 진단기가 끝까지 꽂혔는지 본 다음 다시 점검해 주세요", now, old, f.missed, look)
        val text = when {
            part -> "읽은 곳에서는 지금 있는 고장이 없어요. 하지만 끝까지 못 읽은 곳이 있어서 다시 점검해 보는 게 좋아요"
            f.idle.isEmpty() -> "고장 기록은 없어요. 하지만 센서 값을 못 읽어서 엔진 상태는 몰라요. 시동을 걸고 다시 점검해 주세요"
            look.isNotEmpty() -> "아직 고장으로 뜰 만큼은 아니에요. 며칠 뒤에 다시 점검해서 더 벌어지는지 보세요"
            still -> "고장 기록은 없어요. 하지만 시동을 끈 채로 봐서 엔진 상태는 몰라요. 시동을 걸고 다시 점검하면 더 볼 수 있어요"
            else -> "고장 기록이 없고 센서 값도 정상 범위예요. 그래도 이상한 느낌이 있으면 증상을 골라 주세요"
        }
        val u = if (part || f.idle.isEmpty() || look.isNotEmpty()) Urgency.CHECK else Urgency.CLEAR
        return Report(u, when { part -> "읽은 곳에는 고장이 없어요"; look.isNotEmpty() -> "고장은 없지만 살펴볼 값이 있어요"; f.idle.isEmpty() -> "고장 기록은 없어요"; else -> if (old.isEmpty()) Urgency.CLEAR.title else "지금 있는 고장은 없어요" }, text, now, old, f.missed, look)
    }

    // ── 정비소에 ──

    /** 정비소에서 할 말 한 단락 */
    fun ask(v: ProblemView, c: Card): String {
        val codes = v.problem.codes.let { l -> l.filter { it.live }.ifEmpty { l } }.map { it.code }.distinct().take(3)
        val first = if (codes.isNotEmpty()) "스캐너로 읽어 보니 ${codes.joinToString(", ")} 코드가 나왔어요." else if (c.byValue) "스캐너로 재 보니 '${v.problem.title}' 쪽 값이 벗어나 있어요." else "'${c.title.removeSuffix(".")}' 증상이 있어요."
        val names = v.shown.filter { !it.ruledOut }.take(2).map { it.name.substringBefore('(').trim() }
        val second = if (v.settled) "${names.first()} 때문인 것으로 확인됐어요." else "${names.joinToString(" 아니면 ")} 쪽이 의심된다고 해요."
        val test = v.tests.firstOrNull { !it.test.auto && it.test.id.substringBefore('@') !in checks }?.title?.takeIf { !v.settled }
        return "$first $second " + if (test != null) "부품을 바꾸기 전에 '$test'부터 확인해 주세요." else "무엇을 보고 그 부품이라고 판단했는지도 알려 주세요."
    }

    /** 정비사에게 보여 줄 글. 정비사가 알아보는 말로 써요 */
    fun shopNote(s: DiagSession, car: String, km: Int?, day: String): String = buildString {
        appendLine("[점검 결과] ${car.ifBlank { "차종 모름" }}" + (km?.let { " · ${"%,d".format(it)}km" } ?: "") + " · $day")
        s.facts.symptom?.let { id -> s.kb.byId[id]?.let { appendLine("증상: ${it.title}" + (if (s.facts.note.isBlank()) "" else " (${s.facts.note.take(120)})")) } } ?: s.facts.note.takeIf { it.isNotBlank() }?.let { appendLine("증상: ${it.take(120)}") }
        val views = s.all(); val (old, now) = views.partition { v -> v.problem.codes.isNotEmpty() && v.problem.codes.none { it.live } }
        now.forEachIndexed { i, v ->
            appendLine(); appendLine("${i + 1}. ${v.problem.title}")
            if (v.problem.codes.isNotEmpty()) appendLine("   코드: " + v.problem.codes.distinctBy { it.code + it.system }.take(6).joinToString(", ") { "${it.code}(${it.state}, ${it.system})" })
            appendLine("   의심: " + v.shown.take(3).joinToString(", ") { "${it.name} ${it.pct}%" })
            v.done.forEachIndexed { k, (t, o) -> appendLine("   확인함: ${t.title} → ${o.label}" + v.doneDetail.getOrElse(k) { "" }.let { if (it.isBlank()) "" else " ($it)" }) }
            v.tests.firstOrNull { !it.test.auto && it.test.id.substringBefore('@') !in checks }?.takeIf { !v.settled }?.let { appendLine("   먼저 볼 것: ${it.title}") }
        }
        if (now.isEmpty()) { appendLine(); appendLine(if (s.facts.quiet) "차에서 읽은 값이 없음" else "지금 있는 고장코드 없음") }
        if (old.isNotEmpty()) { appendLine(); appendLine("지나간 코드: " + old.flatMap { it.problem.codes }.map { it.code }.distinct().take(12).joinToString(", ")) }
        if (s.facts.missed.isNotEmpty()) { appendLine(); appendLine("못 읽은 곳: " + s.facts.missed.joinToString(", ")) }
        // 차와 연결하지 못한 채 본 결과에 '차에서 읽었다'고 적지 않아요
        val live = s.facts.answered.isNotEmpty() || !s.facts.idle.isEmpty() || s.facts.tesla != null
        appendLine(); append("Semanti Scan 이 " + (if (live) "차에서 읽은 값으로" else if (s.facts.codes.isNotEmpty()) "전에 읽은 고장코드로" else "차를 읽지 않고 고른 증상만으로") + " 계산한 결과예요. 부품을 바꾸기 전에 확인해 주세요.")
    }

    // ── 지난 점검 ──

    /** 저장해 둔 지난 점검 한 건. [found] 쉬운 제목과 그 코드들 */
    class Past(val id: Long, val car: String, val urgency: Urgency, val title: String, val found: List<Pair<String, String>>)
    /** 진단 기록 한 줄([DiagSession.toMap])을 쉬운 말로 */
    fun past(row: Map<String, Any?>, kb: Kb = Kb.default): Past {
        fun live(c: String) = CodeFact("", "", c.substringAfterLast(", ").trimEnd(')').trim(), "", "", "").live
        val all = row["problems"].arr().map { it.obj() }.map { p ->
            val codes = p["codes"].arr().map { it.toString() }; val ids = p.str("id").orEmpty().split('+'); val lead = ids.minByOrNull { urgencyOf(kb, it).ordinal }.orEmpty()
            Triple(if (codes.isNotEmpty() && codes.none { live(it) }) null else urgencyOf(kb, lead), says[lead]?.title ?: p.str("title").orEmpty().ifBlank { "고장 기록" }, codes.map { it.substringBefore(' ') }.distinct().take(4).joinToString(", ")) }
        val now = all.filter { it.first != null }.sortedBy { it.first!!.ordinal }
        val u = now.firstOrNull()?.first ?: if (row["quiet"] == true) Urgency.UNKNOWN else if (row["unreadUnits"].arr().isNotEmpty()) Urgency.CHECK else Urgency.CLEAR
        val title = if (now.isNotEmpty()) now.first().second + (if (now.size > 1) " 외 ${now.size - 1}가지" else "") else when (u) { Urgency.UNKNOWN -> "차에서 읽은 것이 없었어요"; Urgency.CHECK -> "읽은 곳에는 고장이 없었어요"; else -> if (all.isEmpty()) "찾은 고장이 없었어요" else "지금 있는 고장은 없었어요" }
        return Past((row["at"] as? Number)?.toLong() ?: 0L, row.str("car").orEmpty(), u, title, now.map { it.second to it.third })
    }

    // ── 지금 상태 ──

    /** 지금 상태 화면의 칸 하나. [urgency] 가 null 이면 판정하지 않는 값이에요 */
    class Now(val key: String, val name: String, val value: String, val text: String, val urgency: Urgency?)
    /**
     * 센서 값 하나를 쉬운 말로. 기준은 센서 진단과 같아요
     * @param on 엔진이 도는지(모르면 null) · @param volts 12V 차는 1, 24V 차는 2
     */
    fun now(key: String, v: Double, on: Boolean?, volts: Double = 1.0): Now? {
        fun n(name: String, value: String, text: String, u: Urgency?) = Now(key, name, value, text, u)
        val whole = "%,.0f".format(v)
        return when (key) {
            "coolant" -> n("엔진 온도", "$whole℃", when { v > 110 -> "너무 뜨거워요. 안전한 곳에 세우고 시동을 끄세요"; v > 105 -> "조금 높아요. 더 올라가는지 지켜보세요"; v >= 70 -> "정상이에요"; on == false -> "엔진이 식어 있어요"; else -> "아직 데워지는 중이에요" }, if (v > 110) Urgency.STOP else if (v > 105) Urgency.CHECK else Urgency.OK)
            "ecu_voltage", "volt" -> { val x = v / volts; val value = "%.1fV".format(v)
                if (on == true) n("배터리 충전", value, when { x > 15.2 -> "너무 세게 충전돼요. 정비소에서 확인하세요"; x >= 13.2 -> "잘 되고 있어요"; x >= 12.6 -> "조금 낮아요. 요즘 차는 아껴 충전해서 정상일 수도 있어요"; else -> "충전이 안 되는 것 같아요. '배터리 점검'을 해 보세요" }, if (x > 15.2 || x < 12.6) Urgency.SOON else if (x < 13.2) Urgency.CHECK else Urgency.OK)
                else if (on == false) n("배터리", value, when { x >= 12.4 -> "충분해요"; x >= 12.0 -> "조금 낮아요. 한참 달려서 충전해 주세요"; else -> "많이 닳았어요. 다음에 시동이 안 걸릴 수 있어요" }, if (x >= 12.4) Urgency.OK else if (x >= 12.0) Urgency.CHECK else Urgency.SOON)
                else n("배터리", value, "", null) }
            "rpm" -> n("엔진 회전수", if (v < 50) "0" else whole, if (v < 50) "엔진이 꺼져 있어요" else "1분에 도는 횟수예요", null)
            "fuel_level" -> n("남은 기름", "$whole%", if (v < 12) "곧 주유하세요" else "", if (v < 12) Urgency.CHECK else null)
            "oil_temp" -> n("엔진오일 온도", "$whole℃", when { v > 130 -> "많이 뜨거워요. 천천히 달려 식히세요"; v < 60 -> "아직 차가워요. 세게 밟지 마세요"; else -> "정상이에요" }, if (v > 130) Urgency.SOON else Urgency.OK)
            "ambient" -> n("바깥 온도", "$whole℃", if (v <= 3) "길이 얼 수 있어요" else "", null)
            "def_level" -> n("요소수", "$whole%", if (v < 10) "곧 채우세요. 떨어지면 시동이 안 걸려요" else "충분해요", if (v < 10) Urgency.SOON else Urgency.OK)
            "dpf_regen_pct" -> n("매연 필터", "$whole%", if (v >= 80) "많이 찼어요. 20~30분 이어서 달려 주세요" else "괜찮아요", if (v >= 80) Urgency.CHECK else Urgency.OK)
            else -> null
        }
    }

    // ── 배터리 점검 ──

    /** 배터리 점검의 결과. [rows] 배터리 양 · 시동 거는 힘 · 충전 */
    class Battery(val title: String, val text: String, val urgency: Urgency, val rows: List<Now>)
    /** 시험의 판정([BatteryTest])을 쉬운 말로. 못 잰 것은 못 쟀다고 해요 */
    fun battery(list: List<SensorDiagnosis.Finding>): Battery {
        fun f(item: String) = list.firstOrNull { it.item == item }
        fun row(key: String, name: String, x: SensorDiagnosis.Finding?, texts: Map<Level, String>): Now? = x?.let { Now(key, name, it.evidence.substringBefore(' ').takeIf { v -> v.firstOrNull()?.isDigit() == true }?.let { v -> if ("보다 낮음" in it.evidence) "$v 아래" else v }.orEmpty(), texts[it.level] ?: "", when (it.level) { Level.OK -> Urgency.OK; Level.WARN -> Urgency.CHECK; Level.BAD -> Urgency.SOON; else -> null }) }
        val rest = f("정지 전압"); val crank = f("크랭킹 최저 전압"); val charge = f("충전 전압"); val fail = f("시동"); val over = charge?.level == Level.BAD && "과충전" in charge.detail
        val rows = listOfNotNull(
            row("rest", "배터리에 남은 전기", rest, mapOf(Level.OK to "충분해요", Level.INFO to "시동을 막 껐거나 걸려 있어서 정확하지 않아요", Level.WARN to "조금 모자라요", Level.BAD to "많이 모자라요")),
            if (crank != null) row("crank", "시동 거는 힘", crank, mapOf(Level.OK to "좋아요", Level.WARN to "약해지고 있어요", Level.BAD to "많이 약해요")) else f("크랭킹")?.let { Now("crank", "시동 거는 힘", "", "시동 거는 순간을 못 봤어요", null) },
            f("크랭킹 시간")?.let { Now("time", "시동 걸리는 시간", it.evidence, "오래 걸렸어요", Urgency.CHECK) },
            row("charge", "달리는 동안 충전", charge, mapOf(Level.OK to "잘 돼요", Level.INFO to "아직 알 수 없어요", Level.WARN to "조금 약해요", Level.BAD to if (over) "너무 세요" else "안 되는 것 같아요")))
        fun out(u: Urgency, title: String, text: String) = Battery(title, text, u, rows)
        return when {
            over -> out(Urgency.SOON, "충전이 너무 세요", "배터리와 전기 장치가 상할 수 있어요. 며칠 안에 정비소에서 발전기를 확인하세요")
            charge?.level == Level.BAD -> out(Urgency.SOON, "충전이 안 돼요", "이대로 달리면 배터리가 비어서 시동이 꺼질 수 있어요. 멀리 가지 말고 가까운 정비소로 가세요. 에어컨과 열선은 끄고 가세요")
            fail != null && crank?.level == Level.OK -> out(Urgency.CHECK, "배터리 힘은 괜찮은데 시동이 안 걸렸어요", "배터리보다 연료나 키 쪽일 수 있어요. '증상으로 찾기'에서 '시동이 안 걸려요'를 골라 이어서 찾아 보세요")
            crank?.level == Level.BAD -> out(Urgency.SOON, "배터리가 많이 약해요", "다음에 시동이 안 걸릴 수 있어요. 바꿀 때가 됐는지 정비소나 배터리 가게에서 재 보세요")
            rest?.level == Level.BAD -> out(Urgency.CHECK, "배터리가 많이 비었어요", "한 시간 넘게 달리거나 충전기로 채운 다음 다시 재 보세요. 그래도 비면 배터리가 오래된 거예요")
            crank?.level == Level.WARN -> out(Urgency.CHECK, "배터리가 조금 약해요", "추운 날 아침에 시동이 힘들 수 있어요. 3년 넘게 썼으면 겨울이 오기 전에 정비소나 배터리 가게에서 재 보세요")
            charge?.level == Level.WARN -> out(Urgency.CHECK, "충전이 조금 약해요", "요즘 차는 아껴 충전해서 정상일 수도 있어요. 전조등과 열선을 켜고 한 번 더 재서 그대로면 정비소에서 확인하세요")
            rest?.level == Level.WARN || f("크랭킹 시간") != null -> out(Urgency.CHECK, if (rest?.level == Level.WARN) "배터리가 조금 비었어요" else "시동이 오래 걸렸어요", if (rest?.level == Level.WARN) "짧게만 다니면 다 채워지지 않아요. 한 번 길게 달린 다음 다시 재 보세요" else "배터리 힘은 괜찮아요. 자꾸 이러면 '증상으로 찾기'에서 골라 원인을 찾아 보세요")
            crank?.level == Level.OK && (charge == null || charge.level == Level.OK || charge.level == Level.INFO) -> out(Urgency.CLEAR, if (charge?.level == Level.OK) "배터리와 충전이 모두 좋아요" else "배터리가 좋아요", if (charge?.level == Level.OK) "지금은 할 일이 없어요" else "충전은 못 쟀어요. 시동을 건 채로 조금 더 두고 다시 재면 알 수 있어요")
            else -> out(Urgency.UNKNOWN, "아직 알 수 없어요", if (list.any { it.item == "배터리" }) "이 진단기로는 배터리 전압을 제대로 잴 수 없었어요" else "안내에 맞춰 시동을 껐다가 걸면서 다시 재 주세요")
        }
    }

    /** 정기검사 미리 보기의 까닭([Emission.check] 의 판정을 쉬운 말로) */
    fun inspection(v: Emission.Verdict, ready: List<Readiness>, dtcs: List<Dtc>): List<String> = buildList {
        if (ready.any { it.mil }) add("엔진 경고등이 켜져 있어요. 켜진 채로는 통과하지 못해요")
        val n = dtcs.filter { it.kind == Dtc.Kind.STORED || it.kind == Dtc.Kind.PERMANENT }.distinctBy { it.code }.size; if (n > 0) add("고장 기록이 ${n}개 남아 있어요")
        if (v.incomplete.isNotEmpty()) add("차가 스스로 하는 점검 가운데 ${v.incomplete.size}가지가 아직 안 끝났어요. 배터리를 뺐거나 고장 기록을 지운 뒤에 그래요. 며칠 평소처럼 타면 저절로 끝나요")
        if (v.level == "unknown") add("고장 기록을 끝까지 못 읽었어요. 시동을 걸고 다시 봐 주세요")
        if (isEmpty()) add("경고등이 꺼져 있고 고장 기록이 없어요. 차가 스스로 하는 점검도 다 끝났어요")
    }

    // ── 점검하는 동안 · 달리는 동안 ──

    /** 차를 읽는 차례의 쉬운 이름 */
    fun step(id: String, title: String): String = STEPS[id] ?: title
    /** 달리다 잡은 이상의 쉬운 이름 */
    fun trip(kind: String, title: String): String = trips[kind.substringBefore(' ')] ?: title

    // ── 묻는 말 ──

    /** 고장코드 하나의 쉬운 말. 모르는 코드는 어느 쪽인지만 */
    fun code(c: String, system: String = "", kb: Kb = Kb.default, kind: EngineKind = EngineKind.current): Say {
        val fam = kb.familiesOf(c, kind).ifEmpty { kb.familiesOf(c, EngineKind.UNKNOWN) }.minByOrNull { urgencyOf(kb, it.id).ordinal }
        val fact = CodeFact(c, c, "", "", system, DtcText.describe(c)); return if (fam != null) say(fam, listOf(fact)) else say(Family("", DtcText.describe(c).ifBlank { c }, listOf(c to c), FuelCond.ALL, 9, "", "", emptyMap()), listOf(fact))
    }
    private fun rideOfCode(c: String, kb: Kb, kind: EngineKind): String = kb.familiesOf(c, kind).minByOrNull { urgencyOf(kb, it.id).ordinal }?.let { "${urgencyOf(kb, it.id).title}. ${rideOf(it.id)}" } ?: rideOf("")

    /** 자주 묻는 말이면 미리 써 둔 답 @param checked 점검한 결과가 있는지 · @param ev 전기차인지 */
    fun faq(q: String, checked: Boolean, ev: Boolean = EngineKind.current == EngineKind.EV): Faq? { val t = q.lowercase().filterNot { it.isWhitespace() }; return faqs.firstOrNull { (!it.before || !checked) && (it.ev == null || it.ev == ev) && it.hits(t) } }

    /** 점검 결과를 두세 문장으로 */
    fun summary(s: DiagSession): String { val r = report(s); return "${r.title}. ${r.text.trimEnd('.')}." + (if (r.cards.size > 1) " 찾은 문제는 ${r.cards.size}가지예요: ${r.cards.joinToString(", ") { it.title }}." else r.cards.singleOrNull()?.let { " 찾은 문제: ${it.title}." } ?: "") }

    /**
     * AI 없이 답하기. 지금 진단([v])이나 정비 지식에 답이 있을 때만. 없으면 null
     * @param general 고장 이름을 물은 말까지 답할지. false 면 고장코드, 부품이 무엇인지, 지금 진단에 관한 말만(작은 AI 에게 맡기지 않을 것)
     */
    fun reply(q: String, s: DiagSession?, v: ProblemView?, kb: Kb = Kb.default, kind: EngineKind = EngineKind.current, general: Boolean = true): String? {
        val t = q.replace(" ", ""); fun has(vararg w: String) = w.any { it in t }
        val asked = CODE.findAll(q).map { it.value.uppercase() }.distinct().toList()
        if (asked.isNotEmpty()) return asked.take(3).joinToString("\n\n") { c -> val x = code(c, kb = kb, kind = kind); "**$c · ${x.title}**\n\n${x.text}. ${rideOfCode(c, kb, kind)}." }
        val part = named(t)
        if (WHAT.containsMatchIn(t) || general && IF.containsMatchIn(t)) { val word = word(t); val sus = if (s != null && v != null && part != null) card(s, v).suspects.firstOrNull { it.key.substringBefore('@') == part.second } else null
            // 의심될 때의 설명에는 "열린 채 굳었어요" 같은 고장 이야기가 섞여 있어서, 무엇인지 물은 말에는 뜻풀이만 답해요
            val say = word?.takeIf { part == null || it.second >= part.first.length }?.let { it.first.name to it.first.text } ?: part?.let { parts.getValue(it.second) }?.let { p -> p.text.split(". ").filter { IS.containsMatchIn(it) }.takeIf { it.isNotEmpty() }?.let { p.name to it.joinToString(". ") } }
            if (say != null) return "**${say.first}** ${say.second}." + (if (sus != null) " 이번 점검에서 의심되는 곳이에요(${sus.level})." else if (part != null && general) " 고장 났다면 ${parts.getValue(part.second).sizeWord}예요." else "") }
        if (s != null && asksAll(q)) return summary(s)
        if (s != null && v != null) {
            val c = card(s, v); val names = c.suspects.take(2).joinToString(", ") { "${it.part.name}(${it.part.sizeWord})" }
            return when {
                has("타도", "운행", "몰아도", "달려도", "위험", "괜찮", "급한", "급해", "심각", "큰일") -> "${c.urgency.title}. ${c.ride}."
                has("얼마", "비용", "가격", "수리비", "비싸", "비싼", "견적") -> "수리비는 차와 정비소마다 달라서 앱이 알 수 없어요." + (if (names.isBlank()) "" else " 지금 의심되는 곳은 $names 예요.") + " 두 곳 넘게 견적을 받아 보고, 무엇을 보고 그 부품이라고 했는지 물어보세요."
                has("뭐라고", "뭐라해", "뭐라말", "어떻게말", "어떻게설명", "어떻게얘기", "할말") -> "이렇게 말해 보세요.\n\n" + ask(v, c)
                has("직접", "내가", "혼자", "해볼", "고칠수", "셀프") -> "이 고장은 정비소에 맡기는 게 안전해요." + if (c.tries.isEmpty()) "" else " 가기 전에 해 볼 수 있는 일은 이거예요.\n\n" + c.tries.joinToString("\n\n") { it.text + "." }
                has("뭐갈", "뭘갈", "뭐바꿔", "뭘바꿔", "어떤부품", "무슨부품", "부품뭐", "부품을갈", "부품갈") && names.isNotBlank() -> if (c.settled) "$names 때문인 것으로 확인됐어요. 정비소에서 그렇게 말하고 견적을 받아 보세요." else "아직 정하면 안 돼요. 의심되는 곳은 $names 예요. 부품부터 바꾸지 말고 정비소에서 확인한 다음에 바꾸세요."
                has("뭐부터", "먼저", "다음", "확인") -> next(v, 1).firstOrNull()?.let { (_, k) -> "'${k.title}'부터 해 보세요. ${k.how}." } ?: "여기서부터는 장비가 있어야 확인할 수 있어요. 정비소에서 이렇게 말해 보세요.\n\n" + ask(v, c)
                asksThis(q) || part == null && THING.find(q)?.groupValues?.get(1).let { it == null || it in ABOUT } && has("왜", "뭐야", "무슨", "뜻", "원인") && kb.search(q, 1, kind).none { x -> v.shown.none { it.id == x.id } } -> "${c.title}. ${c.text}." + (if (names.isBlank()) "" else " 의심되는 곳은 $names 예요.")
                else -> if (general) about(q, kb, kind) else null
            }
        }
        return if (general) about(q, kb, kind) else null
    }
    /** 고장 이름을 물었을 때. 비슷한 부품을 넘겨짚어 늘어놓지 않아요 */
    private fun about(q: String, kb: Kb, kind: EngineKind): String? = kb.topic(q, kind)?.let { f -> says[f.id]?.let { x -> "**${x.title}**\n\n${x.text}. ${urgencyOf(kb, f.id).title}. ${rideOf(f.id)}." } }
    /** 말 속에 이름이 그대로 나온 부품(제일 긴 이름 · 아이디) */
    private fun named(t: String): Pair<String, String>? = t.lowercase().let { x -> names.filter { it.first in x }.maxByOrNull { it.first.length } }
    private fun word(t: String): Pair<Word, Int>? = t.lowercase().let { x -> words.mapNotNull { w -> w.keys.filter { it in x }.maxOfOrNull { it.length }?.let { w to it } }.maxByOrNull { it.second } }
    private val names: List<Pair<String, String>> by lazy { parts.filterValues { '{' !in it.name && it.size > 0 }.flatMap { (id, p) -> listOf(p.name.substringBefore('('), p.name.substringAfter('(', "").substringBefore(')')).flatMap { it.split('·') }.map { it.replace(" ", "").lowercase() }.filter { it.length >= 2 }.map { it to id } } }

    /** 빠지거나 틀린 것을 찾아요. 자체 검사용 */
    fun problems(kb: Kb): List<String> = buildList {
        kb.families.map { it.id }.distinct().forEach { id -> if (id !in says) add("쉬운 말 없음 $id"); if (id !in rides) add("타도 되나 없음 $id") }
        kb.causes.keys.forEach { if (it !in parts) add("쉬운 원인 없음 $it") }
        says.keys.filter { it !in kb.byId }.forEach { add("없는 묶음 $it") }; rides.keys.filter { it !in kb.byId }.forEach { add("타도 되나: 없는 묶음 $it") }; parts.keys.filter { it !in kb.causes }.forEach { add("없는 원인 $it") }
        tries.forEach { t -> t.on.filter { it !in kb.byId }.forEach { add("해 볼 것: 없는 묶음 $it") } }
        checks.forEach { (id, c) -> val t = kb.test(id); if (t == null) add("없는 시험 $id") else if (c.answers.isNotEmpty() && c.answers.size != t.outcomes.size) add("답 수가 달라요 $id: ${c.answers.size} ≠ ${t.outcomes.size}") }
        words.flatMap { it.keys }.groupingBy { it }.eachCount().filter { it.value > 1 }.keys.forEach { add("낱말이 겹쳐요 $it") }; if (words.size < 40) add("낱말이 모자라요: ${words.size}")
        if (faqs.size < 20 || faqs.count { it.urgent } < 8) add("묻는 말이 모자라요: ${faqs.size}")
        TRIPS.filter { it !in trips }.forEach { add("달리는 중 말 없음 $it") }; trips.keys.filter { it !in TRIPS }.forEach { add("없는 이상 $it") }
        // 급한 고장에 '지장이 없어요'라고 하거나, 급하지 않은 고장에 견인하라고 하면 안 돼요
        rides.forEach { (id, r) -> when (kb.drive(listOf(id))?.level) { "stop" -> if (listOf("세우", "견인", "긴급출동").none { it in r }) add("멈춰야 하는데 그런 말이 없어요 $id"); "ok" -> if ("견인" in r || "타지 마" in r) add("급하지 않은데 견인하라고 해요 $id"); "soon" -> if ("지장이 없어요. 시간 날 때" in r) add("서둘러야 하는데 느긋해요 $id") } }
        (says.values.flatMap { listOf(it.title, it.text) } + rides.values + tries.map { it.text } + parts.values.flatMap { listOf(it.name, it.text) } + checks.values.flatMap { listOf(it.title, it.how) + it.answers } + trips.values + faqs.map { it.answer } + words.map { it.text }).forEach { t -> if (t.isBlank() && t != "") add("빈 글"); HARD.filter { it in t }.forEach { w -> add("어려운 말 '$w': $t") } }
    }

    companion object {
        private val SIZE = listOf("고장이 아니에요", "가벼운 수리", "보통 수리", "큰 수리")
        /** 지금 상태 화면에서 읽는 값. 차가 보내지 않는 것은 칸이 안 나와요 */
        val NOW = listOf("coolant", "ecu_voltage", "rpm", "fuel_level", "oil_temp", "def_level", "dpf_regen_pct", "ambient")
        private val STEPS = mapOf("codes" to "고장 기록 찾기", "freeze" to "고장 났을 때의 모습 보기", "sensors" to "엔진 상태 재기", "mode06" to "차가 스스로 검사한 결과 보기", "volt" to "배터리 보기", "alerts" to "경고 찾기", "values" to "배터리와 센서 보기")
        /** 평소 값과 견주는 항목([Usual])의 쉬운 이름 */
        private val USUAL = mapOf("trim" to "연료를 맞추는 정도", "map" to "엔진이 마시는 공기 압력", "maf" to "엔진이 마시는 공기량", "timing" to "불꽃을 튀기는 때", "throttle" to "공기가 들어오는 문", "rpm" to "서 있을 때 회전수", "frp" to "연료를 미는 힘", "rail" to "연료를 미는 힘", "dpf_dp" to "매연 필터가 막힌 정도", "volt" to "배터리 충전 전압")
        /** 시운전 감시가 잡는 이상의 종류([Trip]) */
        val TRIPS = listOf("stall", "crank_drop", "vss_drop", "ect_drop", "iat_drop", "maf_drop", "map_drop", "tps_drop", "volt_low", "volt_high", "volt_jump", "lean_load", "lean_idle", "rich", "overheat", "cool_drop", "cold", "rail_low", "boost_low", "boost_high", "oil_low", "air_low", "dpf_high", "misfire", "codes")
        /** 무엇인지 묻는 말 */
        private val WHAT = Regex("뭐야|뭐예요|뭐에요|뭐죠|뭐임|뭔가요|뭔데|뭔지|무엇|뭐하는|무슨부품|어떤부품|무슨뜻|역할")
        /** "매니폴드가 뭐야?"처럼 이름을 대고 물은 말. 앱이 모르는 이름이면 지금 문제 이야기로 둘러대지 않아요 */
        private val THING = Regex("([가-힣A-Za-z0-9]{2,}?)(이란|이|가|은|는|란)\\s*(뭐|무엇|무슨)")
        private val ABOUT = setOf("원인", "문제", "고장", "증상", "결과", "의미", "이유", "까닭")
        /** 뜻풀이로 끝나는 문장("…부품이에요"). "큰 수리예요"는 아니에요 */
        private val IS = Regex("(?<!수리|재)(이에요|예요)$")
        /** 고장 나면 어떻게 되는지 묻는 말 */
        private val IF = Regex("(고장이?나|막히|새|닳|나가|끊어지|오래되|낡으|약해지)면(왜|어떻게|뭐가|무슨|어디)")
        private val ALL = Regex("(?<![이그저])(고장|문제|이상)(난|이|은|는|한)?(거|게|건|곳|데|코드)?(뭐|무엇|몇|어디|있|없)|어디(가|에)?(고장|문제|이상|안좋|아파)|뭐가(고장|문제|이상|안좋)|상태(가|는|좀)?(어때|어떄|괜찮|알려|봐)|결과(가|는|좀|를)?(뭐|어때|알려|보여|다시)")
        private val THIS = Regex("왜(이래|이런|그래|그런|이러)|이게(뭐|무슨|왜)|이거(뭐|무슨|왜)|이건(뭐|무슨|왜)")
        /** 차 전체에 어떤 고장이 있는지 묻는 말인지("지금 고장 뭐 있어?") */
        fun asksAll(q: String) = ALL.containsMatchIn(q.replace(" ", ""))
        /** 지금 보고 있는 그 고장을 묻는 말인지("왜 이런 거야?") */
        fun asksThis(q: String) = THIS.containsMatchIn(q.replace(" ", "")) || THIS_ONE.containsMatchIn(q)
        /** "이 고장". "점화코일이 고장"의 '이'는 아니에요 */
        private val THIS_ONE = Regex("(^|\\s)(이|그|저)\\s?(고장|문제|증상)")
        /** 점검한 결과가 있어야 답할 수 있는 말인지("급한 거야?", "그거 비싸?") */
        fun asksResult(q: String) = asksThis(q) || q.replace(" ", "").let { t -> listOf("타도", "운행", "몰아도", "달려도", "급한", "급해", "심각", "큰일", "비싸", "비싼", "직접고", "셀프", "내가고", "뭐부터", "뭐갈", "뭘갈", "뭐바꿔", "뭘바꿔", "무슨부품", "어떤부품", "부품뭐").any { it in t } }
        private val CODE = Regex("(?<![A-Za-z0-9])[PCBU][0-3][0-9A-F]{3}(?![0-9A-Za-z])", RegexOption.IGNORE_CASE)
        /** 일반인용에서 AI 에게 알려 주는 말: 누구에게 말하는지 */
        const val AUDIENCE = "The user is an ordinary car owner with a little knowledge of cars, not a mechanic. Answer in plain Korean (해요체), short. Say first whether it is safe to drive now, then what is wrong in everyday words, what the owner can try without tools, and one sentence to say at the workshop. Explain a part by what it does the first time you name it, and avoid abbreviations. Never ask the owner to remove parts, touch or measure wiring, or go under the car. Actuator tests and service functions are switched off in this mode."
        /** 일반인용에서 명령을 보내는 일을 거절하는 말 */
        const val PRO_ONLY = "일반인용에서는 부품을 움직이거나 학습값을 바꾸는 일을 하지 않아요. 앱의 환경설정에서 전문가용으로 바꾼 뒤 다시 해 주세요"
        /** 어느 결과에나 붙는 한 줄 */
        const val WATCH = "계기판에 빨간 경고등이 켜지거나 엔진 경고등이 깜빡이면, 여기 나온 결과와 상관없이 안전한 곳에 세우세요."
        /** 풀어 쓰지 않으면 못 알아듣는 말. 이 파일에는 쓰지 않아요 */
        private val HARD = listOf("크랭킹", "희박", "농후", "고착", "단락", "단선", "림프", "PID", "DTC", "ECU", "ECM", "TCM", "연료 보정", "차압", "부조", "뱅크", "IG ON", "체크")
        val default: Plain by lazy { parse(Plain::class.java.getResourceAsStream("/plain_kb.txt")!!.bufferedReader(Charsets.UTF_8).readText()) }

        fun parse(text: String): Plain {
            val says = LinkedHashMap<String, Say>(); val rides = HashMap<String, String>(); val tries = mutableListOf<Try>(); val parts = LinkedHashMap<String, Part>(); val checks = LinkedHashMap<String, Check>(); val trips = LinkedHashMap<String, String>(); val faqs = mutableListOf<Faq>(); val words = mutableListOf<Word>(); var sec = ""
            text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { l ->
                if (l.startsWith("[") && l.endsWith("]")) { sec = l.trim('[', ']'); return@forEach }
                val c = l.split('|').map { it.trim() }
                when (sec) {
                    "문제" -> { require(c.size == 3 && c[0] !in says) { "문제 줄이 이상해요: $l" }; says[c[0]] = Say(c[1], c[2]) }
                    "타도 되나" -> c[0].split(',').forEach { id -> require(id.trim() !in rides) { "타도 되나가 겹쳐요: $id" }; rides[id.trim()] = c[1] }
                    "해 볼 것" -> tries += Try(c[0].split(',').map { it.trim() }.toSet(), c[1], c.getOrNull(2)?.ifBlank { null })
                    "원인" -> { require(c.size == 4 && c[0] !in parts) { "원인 줄이 이상해요: $l" }; parts[c[0]] = Part(c[1], c[2], c[3].toInt()) }
                    "달리는 중" -> trips[c[0]] = c[1]
                    "낱말" -> { require(c.size == 2) { "낱말 줄이 이상해요: $l" }; val n = c[0].split(',').map { it.trim() }; words += Word(n[0], n.map { it.replace(" ", "").lowercase() }.distinct(), c[1]) }
                    "묻는 말" -> { val at = c[0].substringBefore('('); val who = c[0].substringAfter('(', "").trimEnd(')'); require(c.size in 3..4 && at in setOf("급함", "점검 전", "늘") && who in setOf("", "전기차", "엔진")) { "묻는 말 줄이 이상해요: $l" }; val w = c[1].split(' ').filter { it.isNotBlank() }
                        faqs += Faq(at == "급함", at == "점검 전", if (who.isEmpty()) null else who == "전기차", w.filter { !it.startsWith("!") }.map { it.split('/') }, w.filter { it.startsWith("!") }.flatMap { it.drop(1).split('/') }, c[2], c.getOrNull(3)?.split(" > ")?.let { it[0].trim() to it[1].trim() }) }
                    "확인" -> checks[c[0]] = Check(c[1], c[2], c.getOrNull(3)?.takeIf { it.isNotBlank() }?.split(" / ")?.map { it.trim() } ?: emptyList())
                }
            }
            return Plain(says, rides, tries, parts, checks, trips, faqs, words)
        }
    }
}
