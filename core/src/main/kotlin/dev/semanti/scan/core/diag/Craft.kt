package dev.semanti.scan.core.diag

import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.Jargon
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * 정비 수첩 한 장. key = 한 줄 결론, why = 원리, shop = 현장에서 보는 순서, trap = 헛교환·위험, spec = 판정 숫자.
 * causes 는 diag_kb.txt 의 원인 아이디라서 진단 결과와 바로 이어져요
 */
data class CraftNote(val area: String, val title: String, val words: List<String>, val causes: List<String>, /** 이 원인을 볼 때 제일 먼저 펼 장(파일에서 아이디 뒤에 * ) */ val main: Set<String>, val fuel: FuelCond, val key: String, val why: String, val shop: String, val trap: String, val spec: String) {
    /** AI 에게 주는 모양. 작은 모델은 앞에 적힌 것을 결론으로 삼아서 한 줄 결론을 맨 앞에 둬요 */
    fun text(withWhy: Boolean = true): String = "《$title》\n핵심: $key\n보는 순서: $shop\n조심할 것: $trap\n기준: $spec" + if (withWhy) "\n까닭: $why" else ""
}

/**
 * 정비 수첩(craft.txt): 기능장 시험 범위를 현장 순서로 쓴 글 모음과 찾기.
 * 작은 모델은 외운 지식이 자주 틀려서, 질문마다 여기서 맞는 장을 찾아 읽히고 그 내용으로 답하게 해요.
 */
class Craft private constructor(val notes: List<CraftNote>) {
    val areas: List<String> = notes.map { it.area }.distinct()
    private val causeOf: Map<String, List<CraftNote>> = notes.flatMap { n -> n.causes.map { it to n } }.groupBy({ it.first }, { it.second })
    private val byTitle = notes.associateBy { it.title }
    fun find(title: String): CraftNote? = byTitle[title]

    /** 이 원인을 다루는 장. 대표 장(*)이 먼저예요 */
    fun byCause(id: String, kind: EngineKind = EngineKind.UNKNOWN): List<CraftNote> = causeOf[id].orEmpty().filter { kind == EngineKind.UNKNOWN || it.fuel.ok(kind) }.sortedBy { (if (id in it.main) 0 else 100) + it.causes.indexOf(id) }

    /** 고장코드와 이어지는 장: 코드 번호를 적어 둔 장이 먼저, 그다음 흔한 원인 순서 */
    fun forCode(code: String, kb: Kb = Kb.default, kind: EngineKind = EngineKind.UNKNOWN, n: Int = 3): List<CraftNote> {
        val c = dev.semanti.scan.core.j1939.SpnMap.alias(code.trim().uppercase()).substringBefore('-')
        val byWord = notes.filter { x -> x.words.any { it.equals(c, true) } && (kind == EngineKind.UNKNOWN || x.fuel.ok(kind)) }
        val byWhy = Cluster.about(kb, c, kind)?.causes?.entries?.sortedByDescending { it.value }?.take(4)?.flatMap { byCause(it.key, kind).take(1) }.orEmpty()
        return (byWord + byWhy).distinct().take(n)
    }

    // ── 찾기 ── 형태소 분석 없이 두 글자 조각으로 견줘요(조사·띄어쓰기가 달라도 맞게). 찾는 말이 그대로 있으면 크게 더해요

    private class Posting(var doc: IntArray = IntArray(4), var tf: FloatArray = FloatArray(4), var n: Int = 0) {
        fun add(d: Int, v: Float) { if (n > 0 && doc[n - 1] == d) { tf[n - 1] += v; return }; if (n == doc.size) { doc = doc.copyOf(n * 2); tf = tf.copyOf(n * 2) }; doc[n] = d; tf[n] = v; n++ }
    }
    private val index = HashMap<Int, Posting>(20_000)
    private val length = FloatArray(notes.size)
    private val avg: Float
    private val keys: List<List<Pair<String, Double>>>

    init {
        val seen = HashMap<String, Int>()
        notes.forEach { n -> (n.words + n.title).map { norm(it) }.distinct().forEach { seen[it] = (seen[it] ?: 0) + 1 } }
        keys = notes.map { n -> (n.words.map { norm(it) to 1.0 } + (norm(n.title) to 1.2)).filter { it.first.length >= 2 }.distinctBy { it.first }.map { (w, f) -> w to f / (seen[w] ?: 1) } }
        notes.forEachIndexed { d, n -> listOf(n.title to 3f, n.words.joinToString(" ") to 2.5f, n.key to 1.5f, n.why to 1f, n.shop to 1f, n.trap to 1f, n.spec to 0.7f).forEach { (t, w) -> grams(t).forEach { g -> index.getOrPut(g) { Posting() }.add(d, w); length[d] += w } } }
        avg = length.average().toFloat()
    }

    data class Hit(val note: CraftNote, val score: Double, /** 찾는 말이나 제목이 질문에 그대로 있었는지 */ val named: Boolean)

    fun search(question: String, n: Int = 3, kind: EngineKind = EngineKind.UNKNOWN): List<Hit> {
        val q = clean(Jargon.hear(question)); val flat = norm(q)
        if (flat.length < 2) return emptyList()
        val score = DoubleArray(notes.size); val gs = grams(q).toSet()
        gs.forEach { g -> val p = index[g] ?: return@forEach; val idf = ln(1 + (notes.size - p.n + 0.5) / (p.n + 0.5))
            for (i in 0 until p.n) { val tf = p.tf[i]; val d = p.doc[i]; score[d] += idf * (tf * 2.2) / (tf + 1.2 * (0.35 + 0.65 * length[d] / avg)) } }
        val norm = sqrt(gs.size.toDouble()).coerceAtLeast(1.0)
        return notes.indices.map { d ->
            var key = 0.0
            keys[d].forEach { (w, f) -> if (w in flat) key += f * (1.2 + w.length * 0.9) }
            // 부품·증상을 다룬 장이 있으면 일반 요령("또 고장", "뭐부터")보다 먼저예요
            if (notes[d].area == GENERAL) key *= 0.6
            Hit(notes[d], score[d] / norm + key, key > 0)
        }.filter { it.score > 0 && fits(it.note, q, kind) }.sortedByDescending { it.score }.take(n)
    }
    /** 디젤 이야기는 디젤 차이거나 질문에 디젤이 나올 때만. 연료를 모르면 다 보여 줘요 */
    private fun fits(n: CraftNote, q: String, kind: EngineKind): Boolean = n.fuel == FuelCond.ALL || kind == EngineKind.UNKNOWN || n.fuel.ok(kind) || when (n.fuel) {
        FuelCond.DIESEL -> DIESEL.any { q.contains(it, true) }
        FuelCond.EV -> EV.any { q.contains(it, true) }
        else -> false
    }

    /**
     * AI 에게 읽힐 장 고르기. 1등과 견줄 만한 것만 넣어요(작은 모델은 상관없는 글이 섞이면 헷갈려요).
     * prefer = 지금 진단에서 의심하는 원인. "어떻게 확인해?" 처럼 무엇인지 말하지 않은 질문은 이쪽 장을 써요
     */
    fun pick(question: String, n: Int, kind: EngineKind = EngineKind.UNKNOWN, prefer: List<String> = emptyList()): List<CraftNote> {
        val hits = search(question, 6, kind)
        val best = hits.firstOrNull()?.takeIf { it.score >= FLOOR }
        val own = prefer.take(2).flatMap { byCause(it, kind).take(1) }.distinct()
        if (best == null || (own.isNotEmpty() && !best.named)) return own.take(n)
        // 둘째 장부터는 제목이나 찾는 말이 질문에 있어야 넣어요(글 조각만 비슷한 장이 섞이면 엉뚱한 부품 이야기를 해요)
        return hits.filter { it === best || (it.score >= best.score * (if (n <= 2) 0.75 else 0.6) && it.score >= FLOOR && (it.named || !best.named)) }.map { it.note }.take(n)
    }

    /** 수첩 파일의 잘못을 찾아요(자체 검사용) */
    fun problems(kb: Kb): List<String> = buildList {
        notes.forEach { n -> n.causes.filter { it !in kb.causes }.forEach { add("${n.title}: 없는 원인 $it") }
            listOf("핵심" to n.key, "왜" to n.why, "현장" to n.shop, "함정" to n.trap, "기준" to n.spec).filter { it.second.isBlank() }.forEach { add("${n.title}: ${it.first} 없음") }
            if (n.words.isEmpty()) add("${n.title}: 찾는 말 없음") }
        kb.causes.keys.filter { id -> notes.none { id in it.main } }.forEach { add("대표 장 없는 원인 $it") }
        notes.groupBy { it.title }.filter { it.value.size > 1 }.keys.forEach { add("제목 겹침 $it") }
    }

    companion object {
        private val EV = listOf("전기차", "하이브리드", "고전압", "LDC", "HSG", "레디", "절연", "완속", "급속 충전", "급속충전", "급속은", "급속만", "OBC", "ICCU", "인버터", "레졸버", "구동 모터", "회생제동", "충전구", "충전소", "1회 충전", "충전 주행", "PRA")
        private val DIESEL = listOf("디젤", "경유", "DPF", "요소수", "SCR", "커먼레일", "레일 압력", "레일압", "예열", "저감장치", "저감 장치")
        /** 질문이 말하는 엔진 종류. 휘발유 차에 연결한 채 디젤을 물어도 디젤 글을 찾게 해요 */
        fun kindIn(question: String, now: EngineKind): EngineKind { val q = Jargon.hear(question)
            return if (DIESEL.any { q.contains(it, true) }) EngineKind.DIESEL else if (now == EngineKind.DIESEL && listOf("가솔린", "휘발유").any { it in q }) EngineKind.GASOLINE else now }
        /** 이보다 낮으면 "관련 글 없음" 으로 봐요 */
        const val FLOOR = 4.2
        private const val GENERAL = "진단 요령"
        val default: Craft by lazy { parse(Craft::class.java.getResourceAsStream("/craft.txt")!!.bufferedReader(Charsets.UTF_8).readText()) }

        private val ASK = Regex("가장 의심되는 (것|곳|쪽)은|가장 의심|맞는 (판단|해석|설명)은|알맞은 (것|판단|순서|설명)은|옳은 것은|무엇인가|어떻게 (해야 )?(해|하나|하지|돼|되나|알아|봐)|뭐부터 (봐|해)|뭐야|왜 (그래|이래)|(설명|추천|말|알려|이야기)해? ?줘|알려 ?줘|얼마(야|나)|이유(가|는)|그래서|어떻게|다시 한번|무슨 뜻이?야?|다음에|해야 (돼|하나|해)|봐야 (돼|하나|해)|[?？!.,]")
        private fun clean(s: String) = ASK.replace(s, " ")
        private fun norm(s: String): String { val b = StringBuilder(s.length); s.lowercase().forEach { c -> if (c.isLetterOrDigit()) b.append(c) }; return b.toString() }
        /** 낱말마다 두 글자 조각. 영어·숫자 낱말(can, p0171)은 통째로도 하나 */
        private fun grams(s: String): List<Int> = buildList {
            Regex("[a-z0-9]+|[가-힣]+").findAll(s.lowercase()).forEach { m -> val w = m.value
                if (w[0] in '가'..'힣') { if (w.length == 1) return@forEach; for (i in 0 until w.length - 1) add((w[i].code shl 16) or w[i + 1].code) } else if (w.length >= 2 && !w.all { it.isDigit() }) add(w.hashCode()) }
        }

        fun parse(text: String): Craft {
            val out = mutableListOf<CraftNote>(); var area = ""; var head: List<String>? = null; val body = HashMap<String, String>()
            fun flush() { val h = head ?: return
                out += CraftNote(area, h[0], h.getOrElse(1) { "" }.split(',').map { it.trim() }.filter { it.isNotEmpty() }, h.getOrElse(2) { "" }.split(',').map { it.trim().removeSuffix("*") }.filter { it.isNotEmpty() },
                    h.getOrElse(2) { "" }.split(',').map { it.trim() }.filter { it.endsWith("*") }.map { it.removeSuffix("*") }.toSet(),
                    when (h.getOrElse(3) { "" }) { "불꽃" -> FuelCond.SPARK; "디젤" -> FuelCond.DIESEL; "전기" -> FuelCond.EV; else -> FuelCond.ALL }, body["핵심"].orEmpty(), body["왜"].orEmpty(), body["현장"].orEmpty(), body["함정"].orEmpty(), body["기준"].orEmpty())
                head = null; body.clear() }
            text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { l -> when {
                l.startsWith("[") && l.endsWith("]") -> { flush(); area = l.trim('[', ']') }
                l.startsWith("@") -> { flush(); head = l.drop(1).split('|').map { it.trim() } }
                else -> body[l.substringBefore(':').trim()] = l.substringAfter(':').trim()
            } }
            flush()
            return Craft(out)
        }
    }
}
