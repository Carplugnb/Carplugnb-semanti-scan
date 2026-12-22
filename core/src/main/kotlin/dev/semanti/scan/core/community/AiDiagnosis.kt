package dev.semanti.scan.core.community

import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.bool
import dev.semanti.scan.core.json.int
import dev.semanti.scan.core.json.str

/**
 * AI 진단 리뷰: 어떤 언어모델이 이 차·이 고장코드들을 뭐라고 진단했고, 실제로 맞았는지.
 * AI 가 진단을 마치면 record_diagnosis 도구로 스스로 남기고, 사람은 수리 뒤 정비 기록에서 채점해요.
 * 앱 안 AI(A모드)는 앱이 모델 이름을 채우고, Claude 앱(B모드)은 모델이 스스로 밝힌 이름이라 selfReported=true 예요.
 */
data class AiDiagnosis(
    val id: String,
    val at: Long,
    val model: String,               // 예: claude-sonnet-5-6, gemma4-e2b, qwen2.5:7b
    val via: String,                 // claude_app | api | openai | local | manual
    val selfReported: Boolean,       // 모델 이름을 모델이 스스로 말했는지
    val vin11: String,
    val codes: List<String>,
    val summary: String,             // 진단 요약
    val causes: List<String>,        // 가능성 높은 순서의 원인 후보
    val verdict: String? = null,     // hit(맞음) | partial(일부) | miss(틀림) — 사람이 채점
    val rightRank: Int? = null,      // 몇 번째 후보가 진짜 원인이었나(1부터)
    val note: String = "",           // 리뷰 한마디
) {
    val verdictLabel get() = when (verdict) { "hit" -> "맞음"; "partial" -> "일부 맞음"; "miss" -> "틀림"; else -> "채점 전" }
    val viaLabel get() = when (via) { "claude_app" -> "Claude 앱"; "api" -> "Claude API"; "openai" -> "OpenAI 호환 서버"; "local" -> "기기 안 모델"; "rule" -> "앱 규칙"; else -> "직접 입력" }
    /** 화면에 보일 이름: 모델 · 어디서 돌았는지(둘이 같으면 한 번만) */
    val who get() = if (model == viaLabel) model else "$model · $viaLabel"

    fun toMap(): Map<String, Any?> = linkedMapOf("id" to id, "at" to at, "model" to model, "via" to via, "selfReported" to selfReported, "vin11" to vin11,
        "codes" to codes, "summary" to summary, "causes" to causes, "verdict" to verdict, "rightRank" to rightRank, "note" to note)

    /** 공개용(시각·기기 id 없음, 글자 수 제한) */
    fun toPublic(): Map<String, Any?> = linkedMapOf("model" to model.take(60), "via" to via, "selfReported" to selfReported, "summary" to summary.take(600),
        "causes" to causes.take(5).map { it.take(120) }, "verdict" to verdict, "rightRank" to rightRank, "note" to note.take(300))

    /** 같은 차(VIN 앞자리)이고 고장코드가 하나라도 겹치면 이 정비 기록 이야기예요 */
    fun matches(vin: String, caseCodes: List<String>): Boolean {
        val a = codes.map { it.substringBefore('-') }.toSet(); val b = caseCodes.map { it.substringBefore('-') }.toSet()
        val sameCar = vin11.isBlank() || vin.isBlank() || vin11.take(11) == vin.take(11)
        return sameCar && (a.isEmpty() || b.isEmpty() || a.intersect(b).isNotEmpty())
    }

    companion object {
        val VERDICTS = listOf("hit", "partial", "miss")
        fun fromMap(m: Map<String, Any?>) = AiDiagnosis(m.str("id") ?: "dx_${System.nanoTime()}", (m["at"] as? Number)?.toLong() ?: 0L,
            m.str("model") ?: "알 수 없음", m.str("via") ?: "manual", m.bool("selfReported") ?: false, m.str("vin11") ?: "",
            m["codes"].arr().map { it.toString() }, m.str("summary") ?: "", m["causes"].arr().map { it.toString() },
            m.str("verdict")?.takeIf { it in VERDICTS }, m.int("rightRank"), m.str("note") ?: "")

        /** 모델별 성적표: 채점된 것만 세요 */
        fun scoreboard(all: List<AiDiagnosis>): List<Map<String, Any?>> = all.filter { it.verdict != null }.groupBy { it.model }.map { (model, xs) ->
            val hit = xs.count { it.verdict == "hit" }; val part = xs.count { it.verdict == "partial" }
            mapOf("model" to model, "graded" to xs.size, "hit" to hit, "partial" to part, "miss" to xs.size - hit - part,
                "score" to Math.round((hit + part * 0.5) / xs.size * 100).toInt(),
                "firstGuessRight" to xs.count { it.rightRank == 1 })
        }.sortedWith(compareByDescending<Map<String, Any?>> { it["score"] as Int }.thenByDescending { it["graded"] as Int })
    }
}

/** 지금 도구를 부르는 AI 가 누구인지(앱 안 AI 가 부를 때 앱이 채워요). 비어 있으면 Claude 앱(MCP)이에요. */
object AiCaller {
    private val cur = ThreadLocal<Pair<String, String>?>()
    val current: Pair<String, String>? get() = cur.get()
    fun <T> with(model: String, via: String, block: () -> T): T { val prev = cur.get(); cur.set(model to via); try { return block() } finally { cur.set(prev) } }
}
