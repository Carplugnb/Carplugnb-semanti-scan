package dev.semanti.scan.core.tools

import dev.semanti.scan.core.json.Json

/** AI가 부를 수 있는 도구 하나. inputSchema 는 JSON Schema(MCP·Claude API·OpenAI 공통 형식). */
class ToolSpec(
    val name: String,
    val title: String,
    val description: String,
    val inputSchema: Map<String, Any?>,
    val risky: Boolean = false,
    val handler: (Map<String, Any?>) -> Any?,
) {
    fun toMcp(): Map<String, Any?> = mapOf("name" to name, "title" to title, "description" to description, "inputSchema" to inputSchema,
        "annotations" to mapOf("readOnlyHint" to !risky, "destructiveHint" to risky, "title" to title))
}

data class ToolResult(val text: String, val isError: Boolean = false)

/** 도구 실행 기록(AI 탭의 활동 기록) */
data class ToolActivity(val at: Long, val name: String, val title: String, val args: Map<String, Any?>, val ms: Long, val ok: Boolean, val summary: String, val blocked: Boolean = false)

fun interface ToolObserver { fun onActivity(a: ToolActivity) }

/** 위험한 작업은 사람이 화면에서 직접 허용해야 해요. 시간 안에 허용 안 하면 거부. */
fun interface ApprovalGate {
    fun request(title: String, detail: String, checks: List<String>, timeoutMs: Long): Boolean
}

class ToolRegistry(private val observer: ToolObserver? = null) {
    private val tools = LinkedHashMap<String, ToolSpec>()
    fun add(t: ToolSpec) { tools[t.name] = t }
    fun all(): List<ToolSpec> = tools.values.toList()
    fun get(name: String) = tools[name]

    fun call(name: String, args: Map<String, Any?>, maxChars: Int = 24_000): ToolResult {
        val t = tools[name] ?: return ToolResult("없는 도구: $name", true)
        val t0 = System.currentTimeMillis()
        return try {
            val out = t.handler(args)
            // 보기 좋게 쓰되, 길면(센서 기록 등) 줄바꿈 없이 촘촘하게
            val text = (if (out is String) out else Json.stringify(out, pretty = true).let { p -> if (p.length > maxChars) Json.stringify(out) else p }).let {
                if (it.length > maxChars) it.take(maxChars) + "\n…(${it.length - maxChars}자 잘림)" else it
            }
            observer?.onActivity(ToolActivity(t0, name, t.title, args, System.currentTimeMillis() - t0, true, summarize(text)))
            ToolResult(text)
        } catch (e: SecurityException) {
            observer?.onActivity(ToolActivity(t0, name, t.title, args, System.currentTimeMillis() - t0, false, e.message ?: "막음", blocked = true))
            ToolResult("막았어요: ${e.message}", true)
        } catch (e: Exception) {
            observer?.onActivity(ToolActivity(t0, name, t.title, args, System.currentTimeMillis() - t0, false, e.message ?: e.javaClass.simpleName))
            ToolResult("실패: ${e.message ?: e.javaClass.simpleName}", true)
        }
    }

    private fun summarize(s: String) = s.replace(Regex("\\s+"), " ").take(120)
}

/** 스키마 만들기 도우미 */
object Schema {
    fun obj(vararg props: Pair<String, Map<String, Any?>>, required: List<String> = emptyList()): Map<String, Any?> =
        mapOf("type" to "object", "properties" to linkedMapOf(*props), "required" to required, "additionalProperties" to false)
    fun str(desc: String, enum: List<String>? = null): Map<String, Any?> = buildMap { put("type", "string"); put("description", desc); enum?.let { put("enum", it) } }
    fun int(desc: String, min: Int? = null, max: Int? = null): Map<String, Any?> = buildMap { put("type", "integer"); put("description", desc); min?.let { put("minimum", it) }; max?.let { put("maximum", it) } }
    fun bool(desc: String): Map<String, Any?> = mapOf("type" to "boolean", "description" to desc)
    fun strList(desc: String): Map<String, Any?> = mapOf("type" to "array", "items" to mapOf("type" to "string"), "description" to desc)
}
