package dev.semanti.scan.ai

import android.content.Context
import dev.semanti.scan.AppGraph
import dev.semanti.scan.Http
import dev.semanti.scan.core.agent.AnthropicBackend
import dev.semanti.scan.core.agent.OpenAiCompatBackend
import dev.semanti.scan.core.agent.Turn

/** 도구 없이 한 번 묻고 한 번 답 받는 짧은 질문(고장코드 뜻 추정 같은 것). 설정한 앱 안 AI 를 그대로 써요. */
object AiQuick {
    private const val SYSTEM = "너는 숙련된 자동차 정비사야. 묻는 것에만 한국어로 아주 짧게 답해. 모르면 지어내지 말고 '모름'이라고만 답해."

    fun ask(ctx: Context, question: String): String {
        val s = AppGraph.settings
        return when (s.aiBackend) {
            "local" -> LocalAgent.ask(ctx, question)
            "openai" -> OpenAiCompatBackend(Http.post, s.aiBaseUrl, s.aiModel, s.apiKey).complete(SYSTEM, listOf(Turn.User(question)), emptyList()).text
            else -> AnthropicBackend(Http.post, s.apiKey, s.aiModel.ifEmpty { "claude-sonnet-5-5" }).complete(SYSTEM, listOf(Turn.User(question)), emptyList()).text
        }.trim()
    }

    /** 고장코드 뜻 한 줄 추정. 모르면 null */
    fun dtcMeaning(ctx: Context, code: String, brand: String, vehicle: String): String? {
        val q = "$brand ${vehicle.ifBlank { "차량" }}에서 고장코드 $code 가 떴어. 이 제조사에서 이 코드의 뜻을 한국어 한 줄(60자 이내)로만 답해. " +
            "설명·머리말·따옴표 없이 뜻만. 이 제조사에서의 뜻을 확실히 모르면 '모름' 한 단어만 답해."
        val line = ask(ctx, q).lines().map { it.trim().trim('"', '*', '-', ' ', '`') }.firstOrNull { it.isNotBlank() } ?: return null
        if (line.startsWith("모름") || line.length < 4) return null
        return line.removePrefix("$code:").removePrefix("$code ").trim().take(80)
    }
}
