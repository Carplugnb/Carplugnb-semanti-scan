package dev.semanti.scan.core.manual

import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.int
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.put
import dev.semanti.scan.core.json.str
import java.io.File
import kotlin.math.ln

/**
 * 정비지침서 검색: 사용자가 직접 기기에 넣은 PDF·텍스트를 쪽 단위로 쪼개 BM25 로 찾아요.
 * 한국어는 띄어쓰기가 들쭉날쭉해서 글자 2개씩(bigram)도 함께 색인해요.
 * 자료는 기기 밖으로 나가지 않아요(저장소에도 올리지 않아요).
 */
class ManualIndex(private val file: File) {
    data class Chunk(val doc: String, val page: Int, val text: String)
    data class Hit(val doc: String, val page: Int, val score: Double, val snippet: String) {
        fun toMap() = mapOf("doc" to doc, "page" to page, "score" to Math.round(score * 100) / 100.0, "snippet" to snippet)
    }

    private val chunks = mutableListOf<Chunk>()
    private var postings = HashMap<String, MutableMap<Int, Int>>()
    private var lengths = IntArray(0)

    init { if (file.exists()) runCatching { load() } }

    val docs: List<String> get() = chunks.map { it.doc }.distinct()
    val size: Int get() = chunks.size

    fun addDocument(name: String, pages: List<String>) {
        removeDocument(name)
        pages.forEachIndexed { i, t ->
            // 긴 쪽은 1200자 단위로 나눠요
            t.chunked(1200).forEach { part -> if (part.isNotBlank()) chunks += Chunk(name, i + 1, part) }
        }
        rebuild(); save()
    }

    fun removeDocument(name: String) { if (chunks.removeAll { it.doc == name }) { rebuild(); save() } }

    /** (토막 번호, 점수) 높은 순 */
    private fun ranked(query: String): List<Pair<Int, Double>> {
        val q = tokens(query).distinct()
        val n = chunks.size; val avg = lengths.average().coerceAtLeast(1.0)
        val score = HashMap<Int, Double>()
        for (t in q) {
            val p = postings[t] ?: continue
            val idf = ln(1 + (n - p.size + 0.5) / (p.size + 0.5))
            for ((doc, tf) in p) {
                val l = lengths[doc]
                score[doc] = (score[doc] ?: 0.0) + idf * (tf * 2.2) / (tf + 1.2 * (0.25 + 0.75 * l / avg))
            }
        }
        return score.entries.sortedByDescending { it.value }.map { it.key to it.value }
    }

    fun search(query: String, k: Int = 8): List<Hit> {
        if (chunks.isEmpty()) return emptyList()
        val words = query.lowercase().split(Regex("\\s+")).filter { it.length >= 2 }
        return ranked(query).take(k).map { (i, s) ->
            val c = chunks[i]
            val pos = words.map { c.text.lowercase().indexOf(it) }.filter { it >= 0 }.minOrNull() ?: 0
            Hit(c.doc, c.page, s, c.text.substring((pos - 80).coerceAtLeast(0), (pos + 220).coerceAtMost(c.text.length)).replace(Regex("\\s+"), " "))
        }
    }

    /**
     * 질문에 근거로 붙일 만한 토막만: 질문의 뜻있는 낱말(코드·부품 이름) 가운데 둘 이상, 고장코드 그대로, 또는 드문 부품 이름 하나가 나온 것.
     * 검색 결과를 무턱대고 붙이면 작은 모델이 상관없는 글을 답으로 써요
     */
    fun passages(query: String, k: Int = 3): List<Chunk> {
        if (chunks.isEmpty()) return emptyList()
        val words = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).map { w -> JOSA.replace(w, "") }.filter { it.length >= 2 && it !in STOP }.distinct()
        if (words.isEmpty()) return emptyList()
        val code = Regex("[pcbu][0-3][0-9a-f]{3}")
        val rare = words.filter { w -> w.length >= 3 && chunks.count { w in it.text.lowercase() } in 1..maxOf(3, chunks.size / 10) }.toSet()
        return ranked(query).take(20).map { chunks[it.first] }
            .map { c -> val t = c.text.lowercase(); c to words.filter { it in t } }.filter { (_, m) -> m.size >= 2 || m.any { code.matches(it) || it in rare } }
            .sortedByDescending { it.second.size }.map { it.first }.take(k)
    }

    private fun rebuild() {
        postings = HashMap(); lengths = IntArray(chunks.size)
        chunks.forEachIndexed { i, c ->
            val ts = tokens(c.text); lengths[i] = ts.size
            for (t in ts) postings.getOrPut(t) { HashMap() }.merge(i, 1, Int::plus)
        }
    }

    private fun save() { file.parentFile?.mkdirs(); file.put(Json.stringify(chunks.map { mapOf("d" to it.doc, "p" to it.page, "t" to it.text) })) }
    private fun load() { chunks.clear(); Json.parse(file.readText()).arr().forEach { val m = it.obj(); chunks += Chunk(m.str("d") ?: "", m.int("p") ?: 0, m.str("t") ?: "") }; rebuild() }

    companion object {
        private val JOSA = Regex("(은|는|이|가|을|를|의|에|에서|으로|로|와|과|도|만|까지|부터|이야|야|이에요|예요|인가요|인지)$")
        private val STOP = setOf("얼마", "뭐야", "알려", "알려줘", "어떻게", "정비지침서", "지침서", "규정", "값이", "찾아", "찾아줘", "무엇", "어디", "하는", "확인", "보여", "보여줘", "정상", "차에서")
        fun tokens(s: String): List<String> {
            val out = mutableListOf<String>()
            for (w in s.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))) {
                if (w.isEmpty()) continue
                if (w.any { it in '가'..'힣' }) {
                    if (w.length == 1) out += w else for (i in 0 until w.length - 1) out += w.substring(i, i + 2)
                } else if (w.length >= 2 || w.all { it.isDigit() }) out += w
            }
            return out
        }
    }
}
