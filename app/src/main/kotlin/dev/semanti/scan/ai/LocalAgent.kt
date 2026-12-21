package dev.semanti.scan.ai

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.tool
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.obj

/**
 * 기기 안 모델로 돌리는 진단 대화. 같은 진단 도구(ToolRegistry)를 LiteRT-LM 도구로 감싸서 모델이 직접 불러요.
 * 작은 모델은 맥락이 짧아서 도구를 골라 주고, 도구 결과도 짧게 잘라 넘겨요.
 */
object LocalAgent {
    /** 작은 모델에 주는 도구(설명이 짧고 결과가 작은 것 위주) */
    private val TOOL_NAMES = listOf("full_scan", "obd_read_dtcs", "obd_readiness", "obd_freeze_frame", "obd_read_pids", "sensor_diagnose", "obd_mode06", "battery_test", "adapter_status", "record_diagnosis", "manual_page", "manual_browser", "dtc_info",
        "guided_capture", "nvh_capture", "vibration_capture", "nvh_compare", "save_dtc_note")
    private const val RESULT_MAX = 3500

    private const val SYSTEM = "너는 숙련된 자동차 정비사야. 태블릿에 연결된 진단기(ELM327) 도구로 실제 차량 데이터를 읽을 수 있어. " +
        "추측하기 전에 도구로 확인하고, 읽은 값을 근거로 한국어로 짧고 실용적으로 답해. 가능성 높은 원인부터 순서대로, 다음에 확인할 점검을 알려 줘. " +
        "도구 결과에 없는 내용을 지어내지 마. 고장코드 지우기는 사용자의 확인과 태블릿 승인이 필요해. " +
        "진단을 내렸으면 record_diagnosis 로 고장코드·요약·원인 후보(가능성 순)를 한 번 남겨. " +
        "소리·떨림·진동 증상(예: 시동 걸 때 떨림, 공회전 떨림, 주행 소음)은 guided_capture 를 써. 상황(start·idle·rev·drive·brake·steering)을 골라 부르면 " +
        "태블릿 화면에 어디에 두고 언제 무엇을 할지 안내가 뜨고, 사용자가 시작하면 소리·진동·회전수를 같이 기록해 돌려줘. 이 차에 맞는 주의점이 있으면 extra_steps 로 짧게 덧붙여. " +
        "결과의 숫자(크랭킹 시간·공회전 흔들림·엔진 차수 피크)를 근거로 원인을 말해."

    @Volatile private var engine: Engine? = null
    @Volatile private var loadedId: String? = null
    @Volatile private var conversation: Conversation? = null
    @Volatile var backendLabel: String = ""; private set
    /** 진행 상황 알림(화면의 진행 표시용): 단계 이름 */
    @Volatile var onStatus: ((String) -> Unit)? = null
    val isLoaded get() = engine != null

    private class Wrapped(private val name: String) : OpenApiTool {
        private val spec = AppGraph.tools.get(name)!!
        override fun getToolDescriptionJsonString(): String =
            Json.stringify(mapOf("name" to spec.name, "description" to spec.description.take(400), "parameters" to spec.inputSchema))
        override fun execute(paramsJsonString: String): String {
            val args = runCatching { Json.parse(paramsJsonString).obj() }.getOrElse { emptyMap() }
            onStatus?.invoke("확인 중: ${spec.title}")
            val r = dev.semanti.scan.core.community.AiCaller.with(loadedId ?: "기기 안 모델", "local") { AppGraph.tools.call(name, args, maxChars = RESULT_MAX) }
            return Json.stringify(mapOf("ok" to !r.isError, "result" to r.text))
        }
    }

    @Synchronized
    fun load(ctx: Context, m: LocalModels.Model) {
        if (loadedId == m.id && engine != null) return
        unload()
        val path = LocalModels.path(ctx, m).absolutePath
        // GPU 먼저, 안 되면 CPU 로
        fun cpu() = Engine(EngineConfig(modelPath = path, backend = Backend.CPU(), maxNumTokens = m.maxTokens, cacheDir = ctx.cacheDir.path)).also { it.initialize(); backendLabel = "CPU" }
        var gpuErr: Throwable? = null
        val e = try {
            if (m.cpuOnly) cpu() else runCatching { Engine(EngineConfig(modelPath = path, backend = Backend.GPU(), maxNumTokens = m.maxTokens, cacheDir = ctx.cacheDir.path)).also { it.initialize(); backendLabel = "GPU" } }
                .getOrElse { gpuErr = it; dev.semanti.scan.FieldLog.event("AI", "GPU 로 못 열어서 CPU 로: ${it.message?.lineSequence()?.firstOrNull()}"); cpu() }
        } catch (t: Throwable) {
            dev.semanti.scan.FieldLog.event("오류", "기기 안 모델 열기 실패 ${m.id}: GPU=${gpuErr?.message?.take(300)} / CPU=${t.message?.take(300)}")
            throw IllegalStateException("${m.name} 을(를) 이 기기에서 열지 못했어요(GPU·CPU 둘 다). 앱을 최신으로 업데이트하고, 그래도 안 되면 환경설정 › 앱 안 AI 에서 모델을 지우고 다시 받아 주세요. " +
                "자세한 내용은 현장 기록에 남겼어요.", t)
        }
        engine = e; loadedId = m.id
    }

    @Synchronized
    fun unload() {
        runCatching { conversation?.close() }; conversation = null
        runCatching { engine?.close() }; engine = null; loadedId = null
    }

    /** 새 대화 시작(앞 대화 맥락 지우기) */
    @Synchronized fun reset() { runCatching { conversation?.close() }; conversation = null }

    /** 답을 만드는 중이면 멈추기 */
    fun cancel() { runCatching { conversation?.cancelProcess() } }

    /** 한 번 보내고 답이 다 올 때까지 기다리면서, 오는 대로 onPartial 로 넘겨요 */
    private fun stream(conv: Conversation, msg: String, onPartial: (String) -> Unit): String {
        val sb = StringBuilder(); val done = java.util.concurrent.CountDownLatch(1); var err: Throwable? = null
        conv.sendMessageAsync(Contents.of(msg), object : com.google.ai.edge.litertlm.MessageCallback {
            override fun onMessage(message: com.google.ai.edge.litertlm.Message) { sb.append(message.toString()); onPartial(sb.toString()) }
            override fun onDone() { done.countDown() }
            override fun onError(throwable: Throwable) { err = throwable; done.countDown() }
        })
        done.await()
        err?.let { if (sb.isEmpty()) throw it }
        return sb.toString().trim()
    }

    fun ask(ctx: Context, question: String, onPartial: (String) -> Unit = {}): String {
        val m = LocalModels.byId(AppGraph.settings.localModel)?.takeIf { LocalModels.isReady(ctx, it) }
            ?: error("기기 안 모델을 아직 받지 않았어요. 환경설정 › 앱 안 AI 에서 모델을 받아 주세요.")
        if (!(loadedId == m.id && engine != null)) onStatus?.invoke("모델 여는 중 · ${m.name} (처음 한 번 20초~1분)")
        load(ctx, m)
        onStatus?.invoke("질문 읽고 생각하는 중 (${backendLabel})")
        val conv = synchronized(this) {
            conversation ?: engine!!.createConversation(ConversationConfig(
                systemInstruction = Contents.of((if (AppGraph.settings.termStyle == "shop") SYSTEM + " " + dev.semanti.scan.core.obd.Jargon.AI_STYLE else SYSTEM) + " " + AppGraph.vehicleContext()),
                tools = TOOL_NAMES.filter { AppGraph.tools.get(it) != null }.map { tool(Wrapped(it)) },
                samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.3),
            )).also { conversation = it }
        }
        var shown = false
        val partial: (String) -> Unit = { t -> if (!shown) { shown = true; onStatus?.invoke("답 쓰는 중") }; onPartial(dev.semanti.scan.core.agent.TextToolCalls.strip(t)) }
        var reply = stream(conv, question, partial)
        // 도구 호출을 글로 돌려주는 모델(Qwen 등): <tool_call> 을 앱이 읽어서 직접 실행하고 결과를 돌려줘요
        if (m.textToolCalls) repeat(6) {
            val calls = dev.semanti.scan.core.agent.TextToolCalls.parse(reply)
            if (calls.isEmpty()) return dev.semanti.scan.core.agent.TextToolCalls.strip(reply)
            val results = calls.joinToString("\n") { (name, args) ->
                val r = if (name in TOOL_NAMES && AppGraph.tools.get(name) != null)
                    dev.semanti.scan.core.community.AiCaller.with(m.id, "local") { AppGraph.tools.call(name, args, maxChars = RESULT_MAX) }.let { (if (it.isError) "오류: " else "") + it.text }
                    else "그런 도구는 없어요: $name"
                "<tool_response name=\"$name\">\n$r\n</tool_response>"
            }
            onStatus?.invoke("확인한 값으로 다시 생각하는 중"); shown = false
            reply = stream(conv, results, partial)
        }
        return dev.semanti.scan.core.agent.TextToolCalls.strip(reply)
    }
}
