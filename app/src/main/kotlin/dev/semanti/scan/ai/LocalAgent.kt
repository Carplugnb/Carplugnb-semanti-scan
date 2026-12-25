package dev.semanti.scan.ai

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.RepetitionPenaltyConfig
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import dev.semanti.scan.AppGraph
import dev.semanti.scan.FieldLog
import dev.semanti.scan.core.agent.TextToolCalls
import dev.semanti.scan.core.diag.AiAsk
import dev.semanti.scan.core.json.Json

/**
 * 기기 안 모델(LiteRT-LM). 한 번 묻고 한 번 답해요: 도구를 쥐여 주지 않고, 앱이 차에서 읽은 값과 정비 지식을 글로 넣어 줘요.
 * 작은 모델에 도구 18개를 주면 설명만으로 문맥이 거의 다 차고, 도구를 부르지 않고 되묻기만 했어요(E2B·Qwen 1.5B 로 확인).
 */
object LocalAgent {
    @Volatile private var engine: Engine? = null
    @Volatile private var loadedId: String? = null
    /** 사진 보는 부분까지 열었는지. 메모리를 더 먹어서 사진을 물을 때만 같이 열어요 */
    @Volatile private var withEyes = false
    private val eyes = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    /** 이 모델이 사진을 볼 수 있는지 모델 파일에 물어봐요 */
    fun sees(ctx: Context, m: LocalModels.Model): Boolean = eyes.getOrPut(m.id) { runCatching { com.google.ai.edge.litertlm.ModelInfo.from(LocalModels.path(ctx, m).absolutePath).use { it.inputModalities().vision } }.onFailure { FieldLog.event("AI", "모델 정보 읽기 실패: ${it.message?.take(120)}") }.getOrDefault(false) }
    @Volatile private var conversation: Conversation? = null
    @Volatile var backendLabel: String = ""; private set
    /** 진행 상황 알림(화면의 진행 표시용): 단계 이름 */
    @Volatile var onStatus: ((String) -> Unit)? = null
    val isLoaded get() = engine != null

    /** 지금 고른 모델(파일까지 받아 둔 것만) */
    fun model(ctx: Context): LocalModels.Model? = LocalModels.byId(AppGraph.settings.localModel)?.takeIf { LocalModels.isReady(ctx, it) }

    /**
     * GPU 로 답을 만들려면 OpenCL 이 있어야 해요. 없는 기기에서는 모델이 열리기까지 하고 첫 답에서 실패하는데, 그 뒤 GPU 쪽을 닫는 데 몇 분씩 걸려서 처음부터 CPU 로 가요.
     * 불러와 보고, 안 되면 파일이라도 있는지 봐요(있으면 엔진에 맡겨요).
     */
    val hasOpenCl: Boolean by lazy { listOf("OpenCL", "OpenCL-pixel", "OpenCL-car").any { runCatching { System.loadLibrary(it) }.isSuccess } ||
        listOf("/vendor/lib64", "/system/vendor/lib64", "/system/lib64", "/vendor/lib64/egl", "/vendor/lib", "/system/lib").any { d -> listOf("libOpenCL.so", "libOpenCL-pixel.so", "libOpenCL-car.so").any { java.io.File(d, it).exists() } } }

    @Synchronized
    fun load(ctx: Context, m: LocalModels.Model, eyes: Boolean = false) {
        if (loadedId == m.id && engine != null && (withEyes || !eyes)) return
        unload()
        val path = LocalModels.path(ctx, m).absolutePath
        // 한 번에 묻고 답하니 문맥은 4096 이면 넉넉해요(메모리도 덜 먹어요)
        val tokens = minOf(m.maxTokens, 4096)
        fun config(b: Backend) = EngineConfig(modelPath = path, backend = b, visionBackend = if (eyes) b else null, maxNumTokens = tokens, maxNumImages = if (eyes) 1 else null, cacheDir = ctx.cacheDir.path)
        fun cpu() = Engine(config(Backend.CPU())).also { it.initialize(); backendLabel = "CPU" }
        var gpuErr: Throwable? = null
        // GPU 먼저, 안 되면 CPU 로
        val e = try {
            if (m.cpuOnly || AppGraph.settings.aiCpu == cpuKey(m) || !hasOpenCl) cpu() else runCatching { Engine(config(Backend.GPU())).also { it.initialize(); backendLabel = "GPU" } }
                .getOrElse { gpuErr = it; FieldLog.event("AI", "GPU 로 못 열어서 CPU 로: ${it.message?.lineSequence()?.firstOrNull()}"); cpu() }
        } catch (t: Throwable) {
            FieldLog.event("오류", "기기 안 모델 열기 실패 ${m.id}: GPU=${gpuErr?.message?.take(300)} / CPU=${t.message?.take(300)}")
            throw IllegalStateException("${m.name} 을(를) 이 기기에서 열지 못했어요(GPU·CPU 둘 다). 앱을 최신으로 업데이트하고, 그래도 안 되면 환경설정 › AI 에서 모델을 지우고 다시 받아 주세요. " +
                "자세한 내용은 현장 기록에 남겼어요.", t)
        }
        engine = e; loadedId = m.id; withEyes = eyes
    }

    @Synchronized
    fun unload() {
        runCatching { conversation?.close() }; conversation = null
        // 닫기가 오래 걸리는 기기가 있어서 뒤에서 닫고, 메모리를 돌려받을 틈만 기다려요
        engine?.let { e -> Thread { runCatching { e.close() } }.apply { isDaemon = true; start(); join(20_000) } }; engine = null; loadedId = null; withEyes = false
    }

    /** 고른 모델을 바꾸거나 지웠을 때 앞 모델을 닫아요. 답을 만드는 중이면 멈추고 닫아야 해서 뒤에서 해요(화면이 굳지 않게) */
    fun drop() { cancel(); Thread { synchronized(this) { if (loadedId != null && loadedId != AppGraph.settings.localModel) unload() } }.apply { isDaemon = true; start() } }

    private fun cpuKey(m: LocalModels.Model) = "${m.id}:${dev.semanti.scan.BuildConfig.VERSION_CODE}"

    /** 사람이 멈췄는지. 멈춘 것은 실패가 아니라서 다시 하거나 오류로 알리지 않아요 */
    @Volatile private var stopped = false
    /** 답을 만드는 중이면 멈추기 */
    fun cancel() { stopped = true; runCatching { conversation?.cancelProcess() } }

    /** 한 번 묻고 답 받기. schema 가 있으면 그 모양의 JSON 으로만 나오게 해요(안 되는 모델이면 글로 받아 해석해요) */
    @Synchronized
    fun complete(ctx: Context, ask: AiAsk, onPartial: (String) -> Unit = {}): String {
        val m = model(ctx) ?: error("기기 안 모델을 아직 받지 않았어요. 환경설정 › AI 에서 받아 주세요.")
        if (!(loadedId == m.id && engine != null)) onStatus?.invoke("모델 여는 중 · ${m.name} (처음 한 번 20초~1분)")
        stopped = false; load(ctx, m, ask.image != null)
        fun once(): String {
            if (stopped) throw java.util.concurrent.CancellationException("멈췄어요")   // 모델을 여는 사이에 멈추기를 눌렀어요
            onStatus?.invoke("AI 가 생각하는 중 ($backendLabel)")
            return try { send(ask, ask.schema != null, onPartial) } catch (t: Throwable) {
                if (ask.schema == null || stopped) throw t
                FieldLog.event("AI", "정해진 모양으로 답 받기 실패, 글로 다시: ${t.message?.take(160)}")
                send(ask.copy(user = ask.user + "\n\n아래 JSON 모양으로만 답해: " + Json.stringify(ask.schema).take(600)), false, onPartial)
            }
        }
        return try { once() } catch (t: Throwable) {
            if (stopped) throw java.util.concurrent.CancellationException("멈췄어요")
            if (backendLabel != "GPU") throw t
            // GPU 로 열리기는 하는데 첫 답에서 실패하는 기기가 있어요(OpenCL 이 없는 기기). CPU 로 바꿔 다시 하고, 다음부터는 처음부터 CPU 로 열어요
            FieldLog.event("AI", "GPU 로 답을 못 만들어서 CPU 로 바꿔요: ${t.message?.take(200)}")
            AppGraph.settings.aiCpu = cpuKey(m); onStatus?.invoke("CPU 로 다시 여는 중 · ${m.name}"); unload(); load(ctx, m, ask.image != null); once()
        }
    }

    private fun send(ask: AiAsk, json: Boolean, onPartial: (String) -> Unit): String {
        runCatching { conversation?.close() }
        val conv = engine!!.createConversation(ConversationConfig(systemInstruction = Contents.of(ask.system), samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.2),
            maxOutputToken = ask.maxTokens, enableResponseFormat = json))
        conversation = conv
        val sb = StringBuilder(); val done = java.util.concurrent.CountDownLatch(1); var err: Throwable? = null
        try {
            conv.sendMessageAsync(ask.image?.let { Contents.of(com.google.ai.edge.litertlm.Content.ImageBytes(it), com.google.ai.edge.litertlm.Content.Text(ask.user)) } ?: Contents.of(ask.user), object : com.google.ai.edge.litertlm.MessageCallback {
                override fun onMessage(message: com.google.ai.edge.litertlm.Message) {
                    sb.append(message.toString()); onPartial(TextToolCalls.strip(sb.toString()))
                    if (looping(sb)) runCatching { conv.cancelProcess() }   // 같은 말을 되풀이하면 끊어요
                }
                override fun onDone() { done.countDown() }
                override fun onError(throwable: Throwable) { err = throwable; done.countDown() }
            }, repetitionPenaltyConfig = if (json) null else RepetitionPenaltyConfig(1.05f), responseFormat = if (json) ResponseFormat.json(Json.stringify(ask.schema)) else null)
            done.await()
        } finally { runCatching { conv.close() }; if (conversation === conv) conversation = null }
        err?.let { if (sb.isEmpty()) throw it }
        return TextToolCalls.strip(sb.toString())
    }

    /** 끝 40자가 앞쪽 300자 안에 두 번 넘게 나오면 되풀이로 봐요 */
    private fun looping(sb: StringBuilder): Boolean {
        if (sb.length < 240) return false
        val tail = sb.substring(sb.length - 40); val win = sb.substring(maxOf(0, sb.length - 360), sb.length)
        return win.split(tail).size > 3
    }
}
