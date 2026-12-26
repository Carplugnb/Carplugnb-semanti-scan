package dev.semanti.scan.core.diag

import dev.semanti.scan.core.data.HkDtc
import dev.semanti.scan.core.data.MakerDtc
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.Jargon
import dev.semanti.scan.core.vehicle.Brand

/** 원인 하나. id 가 _ 로 시작하면 고장 묶음의 대상({t})에 따라 이름이 달라져요 */
data class Cause(val id: String, val part: String, val kind: String, val name: String, val how: String, val perCyl: Boolean, val why: String = "",
                 /** 고치는 법 · 고친 뒤 확인 */ val fix: String = "", val after: String = "") {
    val scoped get() = id.startsWith("_")
}

enum class FuelCond { ALL, SPARK, DIESEL, EV;
    fun ok(k: EngineKind) = when (this) { ALL -> true; SPARK -> k.spark; DIESEL -> k == EngineKind.DIESEL; EV -> k == EngineKind.EV || k == EngineKind.HYBRID /* 고전압은 하이브리드에도 있어요 */ }
}

/** 고장 묶음(코드로 찾음) 또는 증상 묶음(말로 찾음) */
data class Family(val id: String, val title: String, val codes: List<Pair<String, String>>, val fuel: FuelCond, val order: Int, val target: String, val desc: String,
                  val causes: Map<String, Double>, val words: List<String> = emptyList()) {
    val symptom get() = id.startsWith("s_")
    fun hits(code: String): Boolean = codes.any { (a, b) -> code[0] == a[0] && code >= a && code <= b }
    /** 번호가 아니라 이름이나 공개 사전으로 찾은 코드도 이 묶음의 코드로 쳐요 */
    fun with(more: Collection<String>): Family = more.filter { !hits(it) }.distinct().let { m -> if (m.isEmpty()) this else copy(codes = codes + m.map { it to it }) }
}

data class Outcome(val key: String, val label: String, val effects: Map<String, Double>, val normal: Boolean = false)

data class DiagTest(val id: String, val title: String, val cost: Int, val families: Set<String>, val fuel: FuelCond, val how: String, val outcomes: List<Outcome>,
                    val auto: Boolean = false, val rpm: IntRange? = null, val holdS: Int = 0, val special: String? = null,
                    /** 정상 결과가 따로 없이 고르는 질문 */ val even: Boolean = false) {
    val anyScoped get() = "*" in families
    /** 이 묶음의 부품만 보는 시험으로("wiggle" → "wiggle@cam"). 묶음이 둘이면 시험도 따로 해야 하고, 결과도 그 부품에만 붙어요 */
    fun scoped(family: String) = copy(id = "$id@$family", outcomes = outcomes.map { o -> o.copy(effects = buildMap {
        o.effects.forEach { (k, w) -> val at = k.substringAfter('@', "")
            when { at.isNotEmpty() && at != family -> {}; k.startsWith("_") -> put(k.substringBefore('@') + "@" + family, w); else -> put(k.substringBefore('@'), w) } }
    }) })
    /** 대형 디젤에 맞춘 시험: 최고 회전수가 낮고 P 단이 없어요 */
    internal fun heavy() = copy(title = heavyWords(title), how = heavyWords(how), rpm = rpm?.let { if (it.first >= 1800) 1400..2100 else it })
}
/** 승용차 기준으로 적은 글을 대형 상용차에 맞게 */
internal fun heavyWords(s: String) = s.replace("기어를 P 에 두고 가속", "중립에 두고 주차 브레이크를 채운 뒤 가속").replace("기어를 P 에 두고", "중립에 두고 주차 브레이크를 채운 뒤").replace("P 단이나", "중립이나").replace("P 단에서", "중립에서")
    .replace("2000~2500rpm", "1500~2000rpm").replace("2500~3000rpm", "1800rpm 안팎").replace("2500rpm", "1800rpm")

/** 현대·기아 전기차 기준으로 적은 부품 이름과 고전압 차단 방법을 테슬라에 맞게. 테슬라에는 뽑는 안전 플러그가 없어요 */
internal fun teslaWords(s: String): String = TESLA_WORDS.fold(s) { t, (a, b) -> t.replace(a, b) }
private val TESLA_WORDS = listOf("12V 충전 장치(LDC·ICCU)" to "저전압 충전(DC-DC)", "저전압 컨버터(LDC·ICCU)" to "DC-DC 컨버터", "LDC·ICCU" to "DC-DC", "12V 충전 장치" to "저전압 충전 장치", "안전 플러그를 빼고 5분 넘게 기다린 뒤" to "테슬라 정비지침서의 고전압 차단 절차를 마친 뒤",
    "안전 플러그와 주황색" to "주황색", "안전 플러그 레버와 주황색" to "주황색", "안전 플러그 퓨즈와 릴레이" to "고전압 퓨즈와 릴레이", "인터록·안전 플러그 체결" to "인터록·커넥터 체결", "READY 상태에서" to "차를 켠 상태에서", "READY 에서" to "차를 켠 상태에서", "READY 가 정상으로 들어오는지" to "차가 정상으로 켜지는지", "READY 를 여러 번 켜고 끄며" to "차를 여러 번 재우고 깨우며",
    "READY 를 켜고 꺼" to "차를 켜고 꺼", "하이브리드·전기차만 해당돼요. " to "", "(하이브리드는 한참 달리고)" to "", "12V 배터리" to "저전압 배터리", "13V 를 넘어야 해요" to "납산은 13V, 리튬은 15V 를 넘어야 해요", "13V 위로 오르는지" to "13V(리튬은 15V) 위로 오르는지", "센서데이터(제조사 항목)에서" to "'테슬라' 화면의 센서에서")

/** 제조사 전용 코드의 영문 이름 → 고장 묶음 */
class NameRule(val family: String, private val words: Regex, private val not: Regex?) { fun fits(title: String) = words.containsMatchIn(title) && not?.containsMatchIn(title) != true }

/** 손님 말 → 근거 */
data class Say(val words: List<String>, val text: String, val effects: Map<String, Double>)

/** 계속 타도 되는지. level: stop(멈춤) · soon(서둘러) · ok(괜찮음) */
data class Drive(val level: String, val families: List<String>, val text: String) { val label get() = when (level) { "stop" -> "운행 금지"; "soon" -> "빨리 수리"; else -> "운행 가능" } }

/** 진단 지식(diag_kb.txt) 읽기. 형식은 파일 맨 위에 적혀 있어요 */
class Kb private constructor(private val carCauses: Map<String, Cause>, val families: List<Family>, private val carTests: List<DiagTest>, private val drives: List<Drive>, private val says: List<Say>, private val names: List<NameRule>) {
    private val truckTests by lazy { carTests.map { it.heavy() } }
    private val truckCauses by lazy { carCauses.mapValues { (_, c) -> c.copy(how = heavyWords(c.how), fix = heavyWords(c.fix), after = heavyWords(c.after)) } }
    private val teslaTests by lazy { carTests.map { t -> t.copy(title = teslaWords(t.title), how = teslaWords(t.how), outcomes = t.outcomes.map { it.copy(label = teslaWords(it.label)) }) } }
    private val teslaCauses by lazy { carCauses.mapValues { (_, c) -> c.copy(name = teslaWords(c.name), how = teslaWords(c.how), why = teslaWords(c.why), fix = teslaWords(c.fix), after = teslaWords(c.after)) } }
    private val tesla get() = dev.semanti.scan.core.obd.DtcText.now == Brand.TESLA
    val tests: List<DiagTest> get() = if (dev.semanti.scan.core.heavy.Volts.truck) truckTests else if (tesla) teslaTests else carTests
    val causes: Map<String, Cause> get() = if (dev.semanti.scan.core.heavy.Volts.truck) truckCauses else if (tesla) teslaCauses else carCauses
    private val driveOf: Map<String, Drive> = drives.flatMap { d -> d.families.map { it to d } }.toMap()
    /** 계속 타도 되는지: 묶음 가운데 가장 급한 것 */
    fun drive(ids: Collection<String>): Drive? = ids.mapNotNull { driveOf[it] }.minByOrNull { listOf("stop", "soon", "ok").indexOf(it.level) }
    private val carFamilies = families.associateBy { it.id }
    private val teslaFamilies by lazy { carFamilies.mapValues { (_, f) -> f.copy(title = teslaWords(f.title), target = teslaWords(f.target), desc = teslaWords(f.desc)) } }
    val byId: Map<String, Family> get() = if (tesla) teslaFamilies else carFamilies
    /** 이름으로 시험 찾기. "wiggle@cam" 처럼 묶음이 붙어 있으면 그 부품만 보는 시험이에요 */
    fun test(id: String): DiagTest? = if (id.startsWith(Replaced.ID)) Replaced.test(id, this) else tests.firstOrNull { it.id == id.substringBefore('@') }?.let { t -> id.substringAfter('@', "").let { f -> if (f.isEmpty()) t else t.scoped(f) } }
    val symptoms get() = families.filter { it.symptom }
    /** 이 종류의 차에서 물어볼 증상. 전기차에는 시동·연기·변속 같은 엔진 증상을 빼고 전기차 증상을 넣어요 */
    fun symptomsFor(kind: EngineKind): List<Family> = symptoms.filter { f -> if (kind != EngineKind.EV) f.fuel != FuelCond.EV else f.fuel == FuelCond.EV || f.fuel == FuelCond.ALL && f.id !in EV_NO && f.causes.filterKeys { it in Ranker.absent(EngineKind.EV) }.values.sum() < f.causes.values.sum() * 0.35 }
    private val EV_NO = setOf("s_nocrank", "s_shift")

    /** 고장코드 → 묶음(엔진 종류에 맞는 것만) */
    fun familiesOf(code: String, kind: EngineKind): List<Family> {
        dev.semanti.scan.core.tesla.TeslaCheck.alertOf(code)?.let { a -> return listOfNotNull(a.family?.let { byId[it] }?.with(listOf(code))) }   // 테슬라 경고 번호(BMS_a035)
        val c = dev.semanti.scan.core.j1939.SpnMap.alias(code.trim().uppercase()).substringBefore('-')   // 상용차 코드는 같은 뜻의 P 코드로
        if (c.length != 5) return emptyList()
        val b = dev.semanti.scan.core.obd.DtcText.now
        // 제조사 전용 번호는 현대·기아 것만 번호로 적어 뒀어요. 다른 제조사는 같은 번호가 다른 뜻이라 공개된 이름으로 찾아요
        if (b != null && MakerDtc.own(c) && !HkDtc.isHk(b)) return listOfNotNull(byName(c, b, kind))
        if (dev.semanti.scan.core.obd.DtcText.gmWheel(c, b)) return listOf(byId.getValue("wss").with(listOf(c)))
        return families.filter { !it.symptom && it.fuel.ok(kind) && it.hits(c) }
    }

    /** 다른 제조사 전용 코드를 영문 이름으로 찾기("Torque Converter Clutch…" → 댐퍼 클러치). 이름을 확실히 모르면 null */
    private fun byName(c: String, b: Brand, kind: EngineKind): Family? {
        val hit = MakerDtc.get(c, b)?.takeIf { it.from != "OTHER" || b != Brand.MAZDA } ?: return null
        val t = hit.title.lowercase(); val id = names.firstOrNull { it.fits(t) }?.family ?: return null
        return listOf(id, TWIN[id]).firstNotNullOfOrNull { x -> byId[x]?.takeIf { it.fuel.ok(kind) } }?.with(listOf(c))
    }

    /** 손님이 적은 말에서 단서를 찾아요("비 오는 날 심해요" → 점화·배선 습기) */
    fun heard(note: String): List<Say> {
        val t = Jargon.hear(note).lowercase(); val sound = note.startsWith(SOUND)   // 앱이 쓴 소리 판정은 손님 말로 읽지 않아요("부딪는 소리"를 사고로 듣는 것처럼)
        return if (t.isBlank()) emptyList() else says.filter { s -> (!sound || s.text.startsWith(SOUND)) && s.words.any { it in t } }
    }

    /** 질문과 가까운 원인·부품 지식(이름 낱말이 질문에 들어 있는 것) */
    fun search(question: String, n: Int = 3, kind: EngineKind = EngineKind.UNKNOWN): List<Cause> {
        val q = Jargon.hear(question)
        val t = q.lowercase().replace(" ", "")
        // "터보 교환할 때" 의 '터보'로 '터보차저'도 찾아요(앞부분이 같으면)
        val heads = q.lowercase().split(Regex("[^0-9a-z가-힣]+")).map { if (it.length > 2) it.replace(JOSA, "") else it }.filter { it.length >= 2 && it !in STOP }
        return causes.values.filter { !it.scoped && it.id != "follow" && !(kind == EngineKind.DIESEL && it.id in Ranker.SPARK_ONLY) && !(kind != EngineKind.UNKNOWN && kind.spark && it.id in Ranker.DIESEL_ONLY) }.map { c ->
            val words = c.name.lowercase().split(' ', '·', '(', ')', ',').filter { it.length >= 2 && it !in STOP }
            c to words.sumOf { w -> if (w in t) w.length * w.length else heads.filter { w.startsWith(it) }.maxOfOrNull { it.length * it.length } ?: 0 }
        }.filter { it.second >= 4 }.sortedByDescending { it.second }.take(n).map { it.first }
    }

    /** 질문이 말하는 고장 묶음("레일 압력이 낮으면" → 레일 압력 낮음). 제목 낱말이 모두 나와야 해요 */
    fun topic(question: String, kind: EngineKind = EngineKind.UNKNOWN): Family? {
        val t = Jargon.hear(question).lowercase().replace(" ", "")
        return families.filter { !it.symptom && (kind == EngineKind.UNKNOWN || it.fuel.ok(kind)) }.mapNotNull { f ->
            val ws = f.title.lowercase().split(' ', '·', '(', ')', ',').filter { it.length >= 2 }
            f.takeIf { ws.size >= 2 && ws.all { w -> w in t || (w.last() in "음함" && w.dropLast(1) in t) } }?.let { it to ws.sumOf { w -> w.length } }
        }.maxByOrNull { it.second }?.first
    }
    /** 묶음 설명 한 줄: 무엇부터 보는지와 흔한 원인 */
    fun gist(f: Family): String = "${f.title}: ${f.desc}. 흔한 원인은 " + f.causes.entries.sortedByDescending { it.value }.take(4).mapNotNull { causes[it.key]?.name?.replace("{t}", f.target) }.joinToString(", ")

    /** 지식 파일의 잘못(없는 원인·묶음 이름, 빈 결과)을 찾아요. 자체 검사용 */
    fun problems(): List<String> = buildList {
        says.forEach { x -> x.effects.keys.filter { it !in causes }.forEach { add("말 '${x.words.first()}': 없는 원인 $it") } }
        drives.forEach { d -> d.families.filter { it !in byId }.forEach { add("운행: 없는 묶음 $it") } }
        families.forEach { f -> if (f.id !in driveOf) add("운행 안내 없음 ${f.id}") }
        families.forEach { f -> f.causes.keys.filter { it !in causes }.forEach { add("${f.id}: 없는 원인 $it") }; if (f.causes.isEmpty()) add("${f.id}: 원인 없음") }
        val used = HashSet<String>()
        tests.forEach { t ->
            t.families.filter { it != "*" && it !in byId }.forEach { add("${t.id}: 없는 묶음 $it") }
            t.outcomes.forEach { o -> o.effects.keys.forEach { k -> val c = k.substringBefore('@'); val at = k.substringAfter('@', "")
                if (c !in causes) add("${t.id}: 없는 원인 $k"); if (at.isNotEmpty() && at !in byId) add("${t.id}: 없는 묶음 $k"); if (at.isNotEmpty() && !c.startsWith("_") && !t.anyScoped) add("${t.id}: 묶음을 적을 수 없는 시험 $k"); used += c } }
            if (t.outcomes.size < 2 && t.special != "resample") add("${t.id}: 결과가 ${t.outcomes.size}개")
        }
        families.forEach { used += it.causes.keys }
        names.filter { it.family != "-" && it.family !in byId }.forEach { add("이름 표: 없는 묶음 ${it.family}") }
        Common.ids().filter { it !in causes }.forEach { add("원인 문장 표: 없는 원인 $it") }; used += Common.ids()
        causes.values.filter { it.why.isBlank() }.forEach { add("원리 없음 ${it.id}") }
        causes.values.filter { it.fix.isBlank() || it.after.isBlank() }.forEach { add("조치 없음 ${it.id}") }
        causes.keys.filter { it !in used && it != "follow" }.forEach { add("안 쓰는 원인 $it") }
        families.groupBy { it.id }.filter { it.value.size > 1 }.keys.forEach { add("묶음 이름 겹침 $it") }
        tests.groupBy { it.id }.filter { it.value.size > 1 }.keys.forEach { add("시험 이름 겹침 $it") }
    }

    companion object {
        /** 소리 화면에서 넘어온 진단의 설명이 시작하는 말 */
        const val SOUND = "소리 분석"
        /** 같은 고장인데 연료에 따라 따로 있는 묶음 */
        private val TWIN = mapOf("misfire" to "misfired", "raillow" to "raillowd")
        private val JOSA = Regex("(으로|이랑|부터|은|는|이|가|을|를|의|에|도|만|로|랑|과|와)$")
        private val STOP = setOf("불량", "부족", "마모", "막힘", "손상", "고착", "누설", "오염", "열림", "닫힘", "엔진", "문제", "이상", "약함", "센서", "배선", "커넥터", "밸브", "모터", "오일")
        val default: Kb by lazy { parse(Kb::class.java.getResourceAsStream("/diag_kb.txt")!!.bufferedReader(Charsets.UTF_8).readText()) }

        private fun fuel(s: String) = when (s.trim()) { "불꽃" -> FuelCond.SPARK; "디젤" -> FuelCond.DIESEL; "전기" -> FuelCond.EV; else -> FuelCond.ALL }
        private fun weights(s: String, sep: Char): Map<String, Double> = if (sep == ':') s.trim().split(' ').filter { ':' in it }.associate { it.substringBefore(':') to it.substringAfter(':').toDouble() }
            else s.trim().split(Regex("\\s+")).chunked(2).filter { it.size == 2 }.associate { it[0] to it[1].toDouble() }
        private fun codes(s: String): List<Pair<String, String>> = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { r -> r.substringBefore('-') to r.substringAfter('-') }

        fun parse(text: String): Kb {
            val causes = LinkedHashMap<String, Cause>(); val fams = mutableListOf<Family>(); val tests = mutableListOf<DiagTest>()
            var sec = ""; var fam: Family? = null; var test: DiagTest? = null; val drives = mutableListOf<Drive>(); val says = mutableListOf<Say>(); val names = mutableListOf<NameRule>()
            fun flush() { fam?.let { fams += it }; fam = null; test?.let { t -> tests += if (t.even || t.outcomes.any { it.normal } || t.outcomes.isEmpty()) t else t.copy(outcomes = t.outcomes.dropLast(1) + t.outcomes.last().copy(normal = true)) }; test = null }
            text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { l ->
                if (l.startsWith("[") && l.endsWith("]")) { flush(); sec = l.trim('[', ']'); return@forEach }
                if (sec == "이름") { l.split(" | ").map { it.trim() }.let { c -> names += NameRule(c[0], Regex(c[1]), c.getOrNull(2)?.let { Regex(it) }) }; return@forEach }   // 정규식 안에 | 가 있어서 칸을 따로 나눠요
                val c = l.split('|').map { it.trim() }
                when (sec) {
                    "원인" -> c[0].let { raw -> val id = raw.removeSuffix("*"); causes[id] = Cause(id, c[1], c[2], c[3], c[4], raw.endsWith("*")) }
                    "조치" -> causes[c[0]] = (causes[c[0]] ?: error("조치: 없는 원인 ${c[0]}")).copy(fix = c[1], after = c[2])
                    "원리" -> causes[c[0]] = (causes[c[0]] ?: error("원리: 없는 원인 ${c[0]}")).copy(why = c[1])
                    "고장" -> if (l.startsWith("@")) { flush(); fam = Family(c[0].drop(1), c[1], codes(c[2]), fuel(c[3]), c[4].toInt(), c[5], c[6], emptyMap()) } else fam = fam!!.copy(causes = weights(l, ' '))
                    "증상" -> if (l.startsWith("@")) { flush(); fam = Family(c[0].drop(1), c[1], emptyList(), fuel(c[3]), 5, c[1], c[4], emptyMap(), c[2].split(',').map { it.trim() }.filter { it.isNotEmpty() }) } else fam = fam!!.copy(causes = weights(l, ' '))
                    "말" -> says += Say(c[0].split(',').map { it.trim().lowercase() }, c[1], weights(c[2], ':'))
                    "운행" -> drives += Drive(c[0], c[1].split(',').map { it.trim() }, c[2])
                    "시험", "측정" -> if (l.startsWith(">")) {
                        val normal = c[0].startsWith(">*"); val label = c[0].drop(if (normal) 2 else 1).trim(); val auto = sec == "측정"
                        val o = if (auto) Outcome(label.substringBefore('=').trim(), label.substringAfter('=').trim(), weights(c.getOrElse(1) { "" }, ':'), normal) else Outcome("o${test!!.outcomes.size}", label, weights(c.getOrElse(1) { "" }, ':'), normal)
                        test = test!!.copy(outcomes = test!!.outcomes + o)
                    } else {
                        flush()
                        val cond = c[4].split(' ').filter { it.isNotEmpty() }
                        fun opt(k: String) = cond.firstOrNull { it.startsWith("$k=") }?.substringAfter('=')
                        test = DiagTest(c[0], c[1], c[2].toInt(), c[3].split(',').map { it.trim() }.toSet(), fuel(cond.firstOrNull() ?: "-"), c[5], emptyList(), sec == "측정",
                            opt("rpm")?.split('-')?.let { it[0].toInt()..it[1].toInt() }, opt("hold")?.toInt() ?: 0, opt("special"), "even" in cond)
                    }
                }
            }
            flush()
            return Kb(causes, fams, tests, drives, says, names)
        }
    }
}
