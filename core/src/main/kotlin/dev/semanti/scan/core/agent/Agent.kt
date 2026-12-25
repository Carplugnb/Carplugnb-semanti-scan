package dev.semanti.scan.core.agent

import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.tools.ToolRegistry
import dev.semanti.scan.core.tools.ToolSpec

/**
 * A모드: 앱 안에서 AI가 직접 도구를 부르는 대화.
 * B모드(MCP)와 같은 ToolRegistry를 써서, 도구를 한 번만 만들면 두 방식 모두에서 돌아가요.
 * 백엔드는 Claude API 또는 OpenAI 호환 서버(집에서 돌리는 Ollama·llama.cpp·vLLM 등).
 */

/** HTTP 는 앱(OkHttp)이 채워 줘요. core 는 네트워크 라이브러리에 기대지 않아요. */
fun interface HttpPost { fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Long): Pair<Int, String> }

data class ToolCall(val id: String, val name: String, val args: Map<String, Any?>)
sealed class Turn {
    /** image 는 같이 보여 줄 사진(JPEG 를 base64 로) */
    data class User(val text: String, val image: String? = null) : Turn()
    data class Assistant(val text: String, val calls: List<ToolCall>) : Turn()
    data class ToolResults(val results: List<Triple<ToolCall, String, Boolean>>) : Turn()
}

interface ChatBackend {
    val label: String
    /** 진단 리뷰에 남길 모델 이름과 경로(api | openai) */
    val modelId: String get() = label
    val via: String get() = "api"
    fun complete(system: String, history: List<Turn>, tools: List<ToolSpec>): Turn.Assistant
}

class AnthropicBackend(private val http: HttpPost, private val apiKey: String, private val model: String = "claude-sonnet-5-6",
                       private val baseUrl: String = "https://api.anthropic.com") : ChatBackend {
    override val label = "Claude API ($model)"
    override val modelId = model
    override fun complete(system: String, history: List<Turn>, tools: List<ToolSpec>): Turn.Assistant {
        // 다른 회사 서버로 나가는 글이라 차 한 대와 사람을 가리키는 것은 가려서 보내요
        val msgs = history.map { Outgoing.clean(it) }.map { t ->
            when (t) {
                is Turn.User -> mapOf("role" to "user", "content" to if (t.image == null) t.text else listOf(mapOf("type" to "image", "source" to mapOf("type" to "base64", "media_type" to "image/jpeg", "data" to t.image)), mapOf("type" to "text", "text" to t.text)))
                is Turn.Assistant -> mapOf("role" to "assistant", "content" to buildList {
                    if (t.text.isNotBlank()) add(mapOf("type" to "text", "text" to t.text))
                    t.calls.forEach { add(mapOf("type" to "tool_use", "id" to it.id, "name" to it.name, "input" to it.args)) }
                })
                is Turn.ToolResults -> mapOf("role" to "user", "content" to t.results.map { (c, out, err) ->
                    mapOf("type" to "tool_result", "tool_use_id" to c.id, "content" to out, "is_error" to err) })
            }
        }
        // 도구 설명·지시문과 앞서 나눈 대화는 매번 똑같이 다시 보내야 해서, 저장해 둔 앞부분을 싸게 다시 쓰게(프롬프트 캐시) 표시해요
        val body = mapOf("model" to model, "max_tokens" to 4096, "system" to listOf(mapOf("type" to "text", "text" to Outgoing.clean(system)) + CACHE), "messages" to marked(msgs),
            "tools" to tools.map { mapOf("name" to it.name, "description" to it.description, "input_schema" to it.inputSchema) })
        val (code, text) = try { http.post("$baseUrl/v1/messages",
            mapOf("x-api-key" to apiKey, "anthropic-version" to "2023-06-01", "content-type" to "application/json"), Json.stringify(body), 120_000)
        } catch (e: java.io.IOException) { throw IllegalStateException("Claude API 에 연결하지 못했어요. 인터넷을 확인해 주세요 (${e.message})", e) }
        if (code !in 200..299) throw AiError.of("Claude API", code, text)
        val content = Json.parse(text).obj()["content"].arr()
        val sb = StringBuilder(); val calls = mutableListOf<ToolCall>()
        content.forEach { b0 -> val b = b0.obj()
            when (b.str("type")) { "text" -> sb.append(b.str("text")); "tool_use" -> calls += ToolCall(b.str("id")!!, b.str("name")!!, b["input"].obj()) }
        }
        return Turn.Assistant(sb.toString(), calls)
    }

    /** 마지막 메시지의 끝 조각에 표시를 달아요. 다음 요청은 여기까지를 그대로 다시 써요 */
    private fun marked(msgs: List<Map<String, Any?>>): List<Map<String, Any?>> {
        val last = msgs.lastOrNull() ?: return msgs
        val parts = when (val c = last["content"]) { is String -> listOf(mapOf("type" to "text", "text" to c)); else -> c.arr().map { it.obj() } }
        if (parts.isEmpty() || parts.last().str("text")?.isBlank() == true) return msgs
        return msgs.dropLast(1) + (last + ("content" to (parts.dropLast(1) + (parts.last() + CACHE))))
    }
    private companion object { val CACHE = mapOf("cache_control" to mapOf("type" to "ephemeral")) }
}

class OpenAiCompatBackend(private val http: HttpPost, private val baseUrl: String, private val model: String, private val apiKey: String? = null) : ChatBackend {
    override val label = "OpenAI 호환 ($model @ $baseUrl)"
    override val modelId = model
    override val via = "openai"
    override fun complete(system: String, history: List<Turn>, tools: List<ToolSpec>): Turn.Assistant {
        // 집 안 컴퓨터로 가는 글은 그대로 두고, 바깥 서버로 가는 글만 가려요
        val out = !Lan.isLocal(baseUrl.substringAfter("://").substringBefore('/').let { if (it.startsWith("[")) it.substringBefore(']') + "]" else it.substringBefore(':') })
        val msgs = mutableListOf<Map<String, Any?>>(mapOf("role" to "system", "content" to if (out) Outgoing.clean(system) else system))
        history.map { if (out) Outgoing.clean(it) else it }.forEach { t ->
            when (t) {
                is Turn.User -> msgs += mapOf("role" to "user", "content" to if (t.image == null) t.text else listOf(mapOf("type" to "text", "text" to t.text), mapOf("type" to "image_url", "image_url" to mapOf("url" to "data:image/jpeg;base64," + t.image))))
                is Turn.Assistant -> msgs += buildMap {
                    put("role", "assistant"); put("content", t.text)
                    if (t.calls.isNotEmpty()) put("tool_calls", t.calls.map { mapOf("id" to it.id, "type" to "function",
                        "function" to mapOf("name" to it.name, "arguments" to Json.stringify(it.args))) })
                }
                is Turn.ToolResults -> t.results.forEach { (c, out, _) -> msgs += mapOf("role" to "tool", "tool_call_id" to c.id, "content" to out) }
            }
        }
        // 도구가 없으면 아예 빼요. 빈 목록을 오류로 돌려주는 서버가 있어요
        val body = mapOf("model" to model, "messages" to msgs) + if (tools.isEmpty()) emptyMap() else
            mapOf("tools" to tools.map { mapOf("type" to "function", "function" to mapOf("name" to it.name, "description" to it.description, "parameters" to it.inputSchema)) })
        val headers = buildMap { put("content-type", "application/json"); apiKey?.takeIf { it.isNotBlank() }?.let { put("authorization", "Bearer $it") } }
        val (code, text) = try { http.post(baseUrl.trimEnd('/').removeSuffix("/v1") + "/v1/chat/completions", headers, Json.stringify(body), 300_000) }
            catch (e: java.io.IOException) { throw IllegalStateException(if (e.message == Lan.WHY) Lan.WHY else "집 컴퓨터(${baseUrl.substringAfter("://")})에 연결하지 못했어요. 컴퓨터에서 AI 서버가 켜져 있는지, 같은 와이파이인지, 주소가 맞는지 확인해 주세요 (${e.message})", e) }
        if (code !in 200..299) throw AiError.of("집 컴퓨터 AI", code, text)
        val msg = Json.parse(text).obj()["choices"].arr().firstOrNull().obj()["message"].obj()
        val calls = msg["tool_calls"].arr().mapIndexed { i, tc0 -> val tc = tc0.obj(); val f = tc["function"].obj()
            val args = f["arguments"].let { a -> if (a is String) runCatching { Json.parse(a).obj() }.getOrElse { emptyMap() } else a.obj() }
            ToolCall(tc.str("id") ?: "call_$i", f.str("name") ?: "", args) }
        return Turn.Assistant(msg.str("content") ?: "", calls)
    }
}

/** AI 서버가 돌려준 오류를 '무엇을 하면 되는지'로 바꿔요. 원래 말도 뒤에 짧게 붙여요 */
object AiError {
    /** 보낸 글이 모델이 한 번에 읽을 수 있는 길이를 넘음 */
    class TooLong(message: String) : IllegalStateException(message)

    fun of(who: String, code: Int, text: String): IllegalStateException {
        val why = (runCatching { Json.parse(text).obj()["error"].let { e -> e as? String ?: e.obj().str("message") } }.getOrNull() ?: text).trim().take(160)
        val long = listOf("context", "too long", "exceed", "maximum").count { it in why.lowercase() } >= 2
        val todo = when {
            long -> "대화가 길어서 모델이 한 번에 못 읽어요. '새 진단'으로 다시 시작해 주세요" + if (who.startsWith("집")) ". 자주 그러면 서버를 켤 때 -c 값을 늘려 주세요" else ""
            code == 401 || code == 403 -> "키가 맞지 않아요. 환경설정 › AI 에서 키를 확인해 주세요"
            code == 404 -> "그런 모델이나 주소가 없대요. 환경설정 › AI 에서 모델 이름을 확인해 주세요"
            code == 429 -> "쓸 수 있는 양을 다 썼거나 너무 빨리 물었어요. 조금 뒤에 다시 해 주세요"
            code >= 500 -> "서버가 지금 답하지 못해요. 조금 뒤에 다시 해 주세요"
            else -> "요청을 받아 주지 않았어요"
        }
        return "$who: $todo ($code · $why)".let { if (long) TooLong(it) else IllegalStateException(it) }
    }
}

/** 대화 한 차례: AI가 도구를 다 부를 때까지 돌리고 최종 답을 돌려줘요 */
class AgentLoop(private val backend: ChatBackend, private val tools: ToolRegistry, private val maxSteps: Int = 12, private val extraSystem: String = "") {
    val history = mutableListOf<Turn>()
    /** 사람이 멈추기를 눌렀는지. 다음 답이나 도구로 넘어가기 전에 봐요 */
    @Volatile var halted: () -> Boolean = { false }
    private fun go() { if (halted()) throw java.util.concurrent.CancellationException("멈췄어요") }
    /** 지금 묻는 말이 history 의 몇 번째인지 */
    private var now = 0

    fun ask(userText: String, onEvent: (String) -> Unit = {}): String {
        now = history.size; history += Turn.User(userText)
        // 답을 못 받은 말이 남아 있으면 다음 질문에도 따라가서 계속 실패해요
        return try { loop(onEvent) } catch (e: Exception) { while (history.size > now) history.removeAt(history.lastIndex); throw e }
    }

    /** 모델이 한 번에 못 읽을 만큼 길면 앞의 대화부터 덜고, 그래도 길면 도구가 준 긴 자료를 줄여요. 더 줄일 게 없으면 false */
    private fun shorten(): Boolean {
        if (now > 0) { repeat(now) { history.removeAt(0) }; now = 0; return true }
        val i = history.indexOfFirst { t -> t is Turn.ToolResults && t.results.any { it.second.length > SHORT + 40 } }; if (i < 0) return false
        history[i] = Turn.ToolResults((history[i] as Turn.ToolResults).results.map { (c, out, bad) -> Triple(c, if (out.length > SHORT + 40) out.take(SHORT) + " …(길어서 줄임)" else out, bad) }); return true
    }
    private fun complete(): Turn.Assistant { while (true) try { return backend.complete(if (extraSystem.isBlank()) SYSTEM else SYSTEM + "\n" + extraSystem, history, tools.all()) } catch (e: AiError.TooLong) { if (!shorten()) throw e } }

    private fun loop(onEvent: (String) -> Unit): String {
        repeat(maxSteps) {
            go(); val a = complete()
            history += a
            if (a.text.isNotBlank()) onEvent(a.text)
            if (a.calls.isEmpty()) return a.text
            val results = a.calls.map { c ->
                go(); onEvent("도구: ${tools.get(c.name)?.title ?: c.name}")
                val r = dev.semanti.scan.core.community.AiCaller.with(backend.modelId, backend.via) { tools.call(c.name, c.args) }
                Triple(c, r.text, r.isError)
            }
            history += Turn.ToolResults(results)
        }
        return "도구를 너무 여러 번 불러서 멈췄어요. 질문을 나눠서 다시 물어봐 주세요."
    }

    companion object {
        private const val SHORT = 1200
        val SYSTEM = """
            You are a master automotive diagnostic technician working through a live ELM327 connection to the user's car.
            Answer in Korean, concise and practical. Work like a workshop, not a chatbot: never ask the user for values you can read.
            For any "what is wrong" question call diagnose(action=start) first. It returns the problems, ranked causes with evidence and the
            next check that best separates them. Check its ranking against the values, say where you agree or disagree, then guide ONE check
            at a time and report the result with diagnose(action=answer) or let the app measure it with action=measure.
            Before explaining how to check or repair something, read shop_notes and answer the way a senior mechanic talks to a junior at the car:
            what to check first, how to check it by hand and what each result means, then the usual wrong replacement. No textbook definitions first.
            For a complaint that comes and goes or only happens while driving read test_drive; when it is empty, have the user record a drive with
            시운전 감시 in the app before guessing at parts.
            Use the other tools for details (sensors, freeze frame, on-board tests, battery, bulletins, manual). Cite actual values you read.
            Never claim to have done something you did not. Clearing codes needs the user's explicit OK and on-device approval; explain that
            readiness monitors reset. Writes, coding, security access and actuator tests are blocked by the app.
            The VIN tail and the plate are hidden on purpose: do not ask for them.
            ${dev.semanti.scan.core.diag.Limits.AI}
            When you settle on a cause, call record_diagnosis once with the codes, a short summary and ranked likely causes.
            For noise, shake or vibration complaints call guided_capture with the matching situation (start, idle, rev, drive, brake, steering):
            the tablet shows the user where to put it and what to do, then records sound, vibration and RPM together. Base the answer on sound.verdict.findings and its numbers.
        """.trimIndent()
    }
}
