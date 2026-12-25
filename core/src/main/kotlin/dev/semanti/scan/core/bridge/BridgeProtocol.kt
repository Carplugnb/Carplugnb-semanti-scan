package dev.semanti.scan.core.bridge

import dev.semanti.scan.core.agent.Outgoing
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.tools.ToolRegistry
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 다리(Cloudflare Worker)와 주고받는 메시지 규칙. 소켓은 앱(OkHttp)이나 테스트(JDK)가 넣어 줘요.
 *  앱 → 다리: {"type":"hello","device":..,"guide":일하는 순서,"tools":[MCP 도구 정의]} / {"type":"result","id":..,"text":..,"isError":..} / {"type":"ping"}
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
        send(Json.stringify(mapOf("type" to "hello", "device" to device, "guide" to GUIDE, "tools" to tools.all().map { it.toMcp() })))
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
                    send(Json.stringify(mapOf("type" to "result", "id" to id, "text" to Outgoing.clean(r.text), "isError" to r.isError)))   // 차대번호 뒤쪽과 차량번호는 기기를 떠나지 않아요
                }
            }
            "welcome" -> onLog("다리가 도구 목록을 받았어요")
        }
    }

    fun status(map: Map<String, Any?>) = send(Json.stringify(mapOf("type" to "status", "status" to Outgoing.clean(map as Any?))))
    fun ping() = send("""{"type":"ping"}""")
    fun shutdown() = executor.shutdownNow()

    companion object {
        /** Claude 앱에 알려 줄 일하는 순서(MCP instructions). 앱이 보내 주니 다리를 다시 배포하지 않아도 앱 업데이트로 바뀌어요 */
        val GUIDE = """
            These tools work on the user's real car through an ELM327 adapter attached to their Android device. Work like a workshop technician, not a chatbot: never ask for a value you can read.
            1. For any "what is wrong" question call diagnose(action=state) to pick up the diagnosis already on the device, or diagnose(action=start, note=the customer's words) if there is none. It returns the problems, ranked causes with evidence, and the next check that best separates them.
            2. Check that ranking against the values. Say where you agree or disagree and why, citing the actual numbers.
            3. Guide ONE check at a time. Send the result with action=answer, or let the app measure it with action=measure.
            Before explaining a check or repair, read shop_notes (the app's shop notebook) and talk like a senior mechanic to a junior at the car: what to check first, how to check it by hand and what each result means, then the usual wrong replacement. No textbook definitions first.
            4. When a cause is settled, explain the repair, then call record_diagnosis once.
            Use full_scan by itself only when the user just wants the codes; the other tools are for detail. Answer in Korean and keep it short. If a value could not be read, say so. Never invent prices or specification values: tell the user to check the service manual.
            A Tesla does not answer OBD or UDS: read it with tesla_read (diagnose works too), and never tell the user to clear its warnings or touch orange high-voltage wiring.
            The VIN tail and the plate are hidden on purpose: do not ask for them.
            ${dev.semanti.scan.core.diag.Limits.AI}
            Clearing codes, actuator tests and special functions need the user's explicit OK and a press-and-hold approval on the device. If tools fail, call bridge_status.
        """.trimIndent()
    }
}
