package dev.semanti.scan.core.diag

import dev.semanti.scan.core.data.ObdEx
import java.util.concurrent.ConcurrentHashMap

/**
 * 공개 고장코드 사전(OBDex, CC0)이 코드마다 적어 둔 흔한 원인을 진단 지식의 원인으로 바꿔요.
 * 그래서 고장 묶음이 없는 표준 코드(7천여 개)도 '배선 아니면 센서'로 뭉뚱그리지 않고, 그 코드에 맞는 원인과 확인 시험이 나와요.
 */
object Common {
    private class Rule(val id: String, val words: Regex, val title: Regex?)
    private val rules: List<Rule> by lazy {
        Common::class.java.getResourceAsStream("/cause_words.txt")?.bufferedReader(Charsets.UTF_8)?.useLines { ls ->
            ls.map { it.trimEnd() }.filter { it.isNotBlank() && !it.startsWith("#") }.map { l -> l.split(" | ").map { it.trim() } }
                .map { c -> Rule(c[0], Regex(c[1]), c.getOrNull(2)?.let { Regex(it) }) }.toList()
        } ?: emptyList()
    }
    private val WEIGHT = mapOf("높음" to 3.0, "중간" to 1.5, "낮음" to 0.6)
    private val cache = ConcurrentHashMap<String, Map<String, Double>>()

    /** 영문 원인 한 문장 → 진단 지식의 원인. 모르는 말이면 null, 원인이 아니면 "-" */
    fun causeOf(sentence: String, title: String): String? { val s = sentence.lowercase(); val t = title.lowercase(); return rules.firstOrNull { (it.title == null || it.title.containsMatchIn(t)) && it.words.containsMatchIn(s) }?.id }

    /** 코드 → 원인마다 흔한 정도. 사전에 없으면 비어 있어요 */
    fun causes(code: String): Map<String, Double> = cache.getOrPut(code) {
        val info = ObdEx.get(code) ?: return@getOrPut emptyMap()
        val m = LinkedHashMap<String, Double>()
        info.causes.forEach { (often, text) -> causeOf(text, info.title)?.takeIf { it != "-" }?.let { id -> m[id] = ((m[id] ?: 0.0) + (WEIGHT[often] ?: 0.6)).coerceAtMost(4.5) } }
        // 회로 코드인데 배선 이야기가 빠져 있으면 조금 넣어 둬요
        if (m.isNotEmpty() && "_wire" !in m && "circuit" in info.title.lowercase()) m["_wire"] = 0.6
        m
    }

    /** 표와 정규식을 뒤에서 미리 열어 둬요(첫 코드를 누를 때 화면이 멈추지 않게) */
    fun warm() { causes("P2539") }

    /** 표에 적힌 원인 이름(자체 검사용) */
    fun ids(): Set<String> = rules.map { it.id }.toSet() - "-"
}
