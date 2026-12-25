package dev.semanti.scan.ai

import android.content.Context
import dev.semanti.scan.AppGraph
import dev.semanti.scan.Http
import dev.semanti.scan.core.agent.AnthropicBackend
import dev.semanti.scan.core.agent.ChatBackend
import dev.semanti.scan.core.agent.OpenAiCompatBackend
import dev.semanti.scan.core.agent.Turn
import dev.semanti.scan.core.diag.AiAsk
import dev.semanti.scan.core.json.Json

/**
 * 고른 앱 안 AI 하나로 묶은 것. smart 는 무엇까지 맡길지예요:
 * 1 코드 뜻·짧은 답만 · 2 읽은 값으로 묻고 답하기 · 3 후보 고르기까지 · 4 도구를 직접 쓰는 큰 모델(API)
 */
class AiEngine(val label: String, val modelId: String, val via: String, val smart: Int, val backend: ChatBackend?, private val see: () -> Boolean = { true }, private val run: (AiAsk, (String) -> Unit) -> String) {
    /** 사진을 볼 수 있는 모델인지. 기기 안 모델은 모델 파일에 적힌 대로 알려 줘요 */
    val sees: Boolean by lazy(see)
    fun complete(ask: AiAsk, onPartial: (String) -> Unit = {}): String = run(ask, onPartial)

    companion object {
        /** 지금 바로 쓸 수 있는 AI. 없으면 null(진단은 규칙만으로 돌아가요) */
        fun current(ctx: Context): AiEngine? {
            val s = AppGraph.settings
            if (s.aiMode != "in_app") return null
            fun cloud(b: ChatBackend, label: String) = AiEngine(label, b.modelId, b.via, 4, b) { q, part ->
                val user = if (q.schema == null) q.user else q.user + "\n\n아래 JSON 스키마에 맞는 JSON 하나로만 답해(설명·코드 블록 없이):\n" + Json.stringify(q.schema)
                b.complete(q.system, listOf(Turn.User(user, q.image?.let { java.util.Base64.getEncoder().encodeToString(it) })), emptyList()).text.trim().also(part)
            }
            return when (s.aiBackend) {
                "local" -> LocalAgent.model(ctx)?.let { m -> AiEngine(m.name, m.id, "local", m.smart, null, { LocalAgent.sees(ctx, m) }) { q, part -> LocalAgent.complete(ctx, q, part) } }
                "openai" -> if (s.aiBaseUrl.startsWith("http") && s.aiModel.isNotBlank() && !s.aiModel.startsWith("claude")) cloud(OpenAiCompatBackend(Http.post, s.aiBaseUrl, s.aiModel), s.aiModel) else null   // 저장된 키는 Claude API 의 것이라 다른 서버로 보내지 않아요
                else -> if (s.apiKey.isNotBlank()) (s.aiModel.takeIf { it.startsWith("claude") } ?: "claude-sonnet-5-6").let { cloud(AnthropicBackend(Http.post, s.apiKey, it), it) } else null
            }
        }

        /** 화면에 보일 지금 AI 이름 */
        fun name(ctx: Context): String = when (AppGraph.settings.aiMode) {
            "claude_app" -> "Claude 앱"
            "in_app" -> current(ctx)?.label ?: "AI 준비 안 됨"
            else -> "AI 없이(규칙)"
        }
    }
}

/** 고장코드 뜻 한 줄 추정. 모르면 null. 1.5B 모델은 모르는 코드도 그럴듯하게 지어내서 쓰지 않아요 */
object AiQuick {
    fun available(ctx: Context) = (AiEngine.current(ctx)?.smart ?: 0) >= 2
    fun dtcMeaning(ctx: Context, code: String, brand: String, vehicle: String): String? {
        val ai = AiEngine.current(ctx) ?: error("앱 안 AI 가 준비되지 않았어요")
        val line = ai.complete(AiAsk("너는 숙련된 자동차 정비사야. 묻는 것에만 한국어로 아주 짧게 답해. 모르면 지어내지 말고 '모름'이라고만 답해.",
            "$brand ${vehicle.ifBlank { "차량" }}에서 고장코드 $code 가 떴어. 이 제조사에서 이 코드의 뜻을 한국어 한 줄(60자 이내)로만 답해. 설명·머리말·따옴표 없이 뜻만. 이 제조사에서의 뜻을 확실히 모르면 '모름' 한 단어만 답해.", null, 80))
            .lines().map { it.trim().trim('"', '*', '-', ' ', '`') }.firstOrNull { it.isNotBlank() } ?: return null
        if (line.startsWith("모름") || line.length < 4) return null
        return line.removePrefix("$code:").removePrefix("$code ").trim().take(80)
    }
}
