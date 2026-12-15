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
    private val TOOL_NAMES = listOf("full_scan", "obd_read_dtcs", "obd_readiness", "obd_freeze_frame", "obd_read_pids", "sensor_diagnose", "obd_mode06", "battery_test", "adapter_status")
    private const val RESULT_MAX = 3500

    private const val SYSTEM = "너는 숙련된 자동차 정비사야. 태블릿에 연결된 진단기(ELM327) 도구로 실제 차량 데이터를 읽을 수 있어. " +
        "추측하기 전에 도구로 확인하고, 읽은 값을 근거로 한국어로 짧고 실용적으로 답해. 가능성 높은 원인부터 순서대로, 다음에 확인할 점검을 알려 줘. " +
        "도구 결과에 없는 내용을 지어내지 마. 고장코드 지우기는 사용자의 확인과 태블릿 승인이 필요해."

    @Volatile private var engine: Engine? = null
    @Volatile private var loadedId: String? = null
    @Volatile private var conversation: Conversation? = null
    @Volatile var backendLabel: String = ""; private set

    private class Wrapped(private val name: String) : OpenApiTool {
        private val spec = AppGraph.tools.get(name)!!
        override fun getToolDescriptionJsonString(): String =
            Json.stringify(mapOf("name" to spec.name, "description" to spec.description.take(400), "parameters" to spec.inputSchema))
        override fun execute(paramsJsonString: String): String {
            val args = runCatching { Json.parse(paramsJsonString).obj() }.getOrElse { emptyMap() }
            val r = AppGraph.tools.call(name, args, maxChars = RESULT_MAX)
            return Json.stringify(mapOf("ok" to !r.isError, "result" to r.text))
        }
    }

    @Synchronized
    fun load(ctx: Context, m: LocalModels.Model) {
        if (loadedId == m.id && engine != null) return
        unload()
        val path = LocalModels.path(ctx, m).absolutePath
        // GPU 먼저, 안 되면 CPU 로
        val e = runCatching { Engine(EngineConfig(modelPath = path, backend = Backend.GPU(), maxNumTokens = 8192, cacheDir = ctx.cacheDir.path)).also { it.initialize(); backendLabel = "GPU" } }
            .getOrElse { Engine(EngineConfig(modelPath = path, backend = Backend.CPU(), maxNumTokens = 8192, cacheDir = ctx.cacheDir.path)).also { it.initialize(); backendLabel = "CPU" } }
        engine = e; loadedId = m.id
    }

    @Synchronized
    fun unload() {
        runCatching { conversation?.close() }; conversation = null
        runCatching { engine?.close() }; engine = null; loadedId = null
    }

    /** 새 대화 시작(앞 대화 맥락 지우기) */
    @Synchronized fun reset() { runCatching { conversation?.close() }; conversation = null }

    fun ask(ctx: Context, question: String): String {
        val m = LocalModels.byId(AppGraph.settings.localModel)?.takeIf { LocalModels.isReady(ctx, it) }
            ?: error("기기 안 모델을 아직 받지 않았어요. 설정 › 앱 안 AI 에서 모델을 받아 주세요.")
        load(ctx, m)
        val conv = synchronized(this) {
            conversation ?: engine!!.createConversation(ConversationConfig(
                systemInstruction = Contents.of(SYSTEM),
                tools = TOOL_NAMES.filter { AppGraph.tools.get(it) != null }.map { tool(Wrapped(it)) },
                samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.3),
            )).also { conversation = it }
        }
        return conv.sendMessage(Contents.of(question)).toString().trim()
    }
}
