package dev.semanti.scan.core.agent

import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.obj

/**
 * 도구 호출을 구조화하지 않고 글로 돌려주는 작은 모델용 해석기.
 * 두 가지 모양을 읽어요:
 *  1) <tool_call>{"name": "...", "arguments": {...}}</tool_call>            (Qwen2.5 · Hermes)
 *  2) <tool_call><function=이름><parameter=키>값</parameter></function></tool_call> (Qwen3.5 · Qwen3-Coder)
 */
object TextToolCalls {
    private val BLOCK = Regex("<tool_call>(.*?)</tool_call>", RegexOption.DOT_MATCHES_ALL)
    private val FUNC = Regex("<function=([\\w.-]+)>(.*?)</function>", RegexOption.DOT_MATCHES_ALL)
    private val PARAM = Regex("<parameter=([\\w.-]+)>(.*?)</parameter>", RegexOption.DOT_MATCHES_ALL)

    fun parse(text: String): List<Pair<String, Map<String, Any?>>> = BLOCK.findAll(text).mapNotNull { b ->
        val body = b.groupValues[1].trim()
        FUNC.find(body)?.let { f ->
            f.groupValues[1] to PARAM.findAll(f.groupValues[2]).associate { p -> p.groupValues[1] to value(p.groupValues[2].trim()) }
        } ?: runCatching {
            val m = Json.parse(body).obj()
            val name = m["name"] as? String ?: return@runCatching null
            val args = when (val a = m["arguments"] ?: m["parameters"]) { is String -> runCatching { Json.parse(a).obj() }.getOrElse { emptyMap() }; null -> emptyMap(); else -> a.obj() }
            name to args
        }.getOrNull()
    }.toList()

    /** 매개변수 값: JSON(숫자·배열·참거짓)이면 그대로, 아니면 글자 */
    private fun value(v: String): Any? = if (v.isEmpty()) "" else runCatching { Json.parse(v) }.getOrElse { v }

    /** 사용자에게 보일 답에서 도구 호출·생각 표시를 지워요 */
    fun strip(text: String) = text.replace(BLOCK, "").replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "").trim()
}
