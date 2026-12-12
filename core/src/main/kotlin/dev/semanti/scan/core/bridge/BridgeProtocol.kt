package dev.semanti.scan.core.bridge

import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.tools.ToolRegistry
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 다리(Cloudflare Worker)와 주고받는 메시지 규칙. 소켓은 앱(OkHttp)이나 테스트(JDK)가 넣어 줘요.
 *  앱 → 다리: {"type":"hello","device":..,"tools":[MCP 도구 정의]} / {"type":"result","id":..,"text":..,"isError":..} / {"type":"ping"}
 *  다리 → 앱: {"type":"welcome"} / {"type":"call","id":..,"name":..,"arguments":{..}} / {"type":"pong"}
 * 도구는 한 번에 하나씩 차례로 실행해요(어댑터 통신이 한 줄이라서).
 */
class BridgeProtocol(
    private val tools: ToolRegistry,
    private val device: String,
    private val send: (String) -> Unit,
    private val executor: ExecutorService = Executors.newSingleThreadExecutor(),
    private val onLog: (String) -> Unit = {},
) {
    fun onOpen() {
        send(Json.stringify(mapOf("type" to "hello", "device" to device, "tools" to tools.all().map { it.toMcp() })))
        onLog("다리에 연결됨 · 도구 ${tools.all().size}개 알림")
    }

    fun onMessage(text: String) {
        val m = runCatching { Json.parse(text).obj() }.getOrNull() ?: return
        when (m.str("type")) {
            "call" -> {
                val id = m.str("id") ?: return
                val name = m.str("name") ?: return
                val args = m["arguments"].obj()
                onLog("AI 요청: $name")
                executor.execute {
                    val r = tools.call(name, args)
                    send(Json.stringify(mapOf("type" to "result", "id" to id, "text" to r.text, "isError" to r.isError)))
                }
            }
            "welcome" -> onLog("다리가 도구 목록을 받았어요")
        }
    }

    fun status(map: Map<String, Any?>) = send(Json.stringify(mapOf("type" to "status", "status" to map)))
    fun ping() = send("""{"type":"ping"}""")
    fun shutdown() = executor.shutdownNow()
}
