package dev.semanti.scan.core.manual

import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.int
import dev.semanti.scan.core.json.obj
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

    fun search(query: String, k: Int = 8): List<Hit> {
        if (chunks.isEmpty()) return emptyList()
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
        val words = query.lowercase().split(Regex("\\s+")).filter { it.length >= 2 }
        return score.entries.sortedByDescending { it.value }.take(k).map { (i, s) ->
            val c = chunks[i]
            val pos = words.map { c.text.lowercase().indexOf(it) }.filter { it >= 0 }.minOrNull() ?: 0
            Hit(c.doc, c.page, s, c.text.substring((pos - 80).coerceAtLeast(0), (pos + 220).coerceAtMost(c.text.length)).replace(Regex("\\s+"), " "))
        }
    }

    private fun rebuild() {
        postings = HashMap(); lengths = IntArray(chunks.size)
        chunks.forEachIndexed { i, c ->
            val ts = tokens(c.text); lengths[i] = ts.size
            for (t in ts) postings.getOrPut(t) { HashMap() }.merge(i, 1, Int::plus)
        }
    }

    private fun save() { file.parentFile?.mkdirs(); file.writeText(Json.stringify(chunks.map { mapOf("d" to it.doc, "p" to it.page, "t" to it.text) })) }
    private fun load() { chunks.clear(); Json.parse(file.readText()).arr().forEach { val m = it.obj(); chunks += Chunk(m.str("d") ?: "", m.int("p") ?: 0, m.str("t") ?: "") }; rebuild() }

    companion object {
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
