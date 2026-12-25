package dev.semanti.scan

import dev.semanti.scan.core.obd.BatteryTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 배터리 · 시동 · 충전 시험 한 건. 화면과 따로 돌아서 운전석에 가 있거나 다른 화면을 봐도 이어지고, AI 가 시켜도 같은 화면에 결과가 남아요 */
object BatteryRunner {
    data class State(val running: Boolean = false, val samples: List<Pair<Long, Double>> = emptyList(), val result: BatteryTest.Result? = null, val error: String? = null)
    val state = MutableStateFlow(State())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var stop = false
    /** 다른 차로 바뀌면 늘어나요. 앞 차를 재던 결과가 늦게 와서 다음 차의 것으로 보이지 않게 */
    @Volatile private var turn = 0

    fun start() { if (state.value.running) return; scope.launch { run() } }
    fun stop() { stop = true }
    fun reset() { turn++; stop = true; if (!state.value.running) state.value = State() }

    @Synchronized fun run(): State {
        val me = turn; stop = false; state.value = State(running = true)
        var ses: Guiding.Session? = null
        val r = runCatching {
            ses = Guiding.open("배터리 · 시동 시험", "battery", stop = { stop = true }); val e = AppGraph.link()
            BatteryTest.guided(e, { stop }, relink = { relink { stop } }, onSample = { t, v -> state.update { it.copy(samples = it.samples + (t to v)) } }, onGuide = { ses?.show(it) })
        }
        val x = r.getOrNull(); ses?.close(if (stop || x != null && x.why == null) null else "끝까지 못 쟀어요. 화면을 봐 주세요")
        val out = if (me != turn) State() else if (x == null) State(samples = state.value.samples, error = r.exceptionOrNull()?.message ?: "재지 못했어요")
            else if (x.samples.size < 3) State(samples = state.value.samples, error = x.why ?: "전압을 읽지 못했어요. 이 진단기는 전압 재기를 지원하지 않을 수 있어요")
            // 끝까지 못 갔어도 쉬는 전압을 쟀으면 그것까지는 보여 줘요
            else State(samples = x.samples, result = x.result().takeIf { x.why == null || x.samples.last().first > 2_000 }, error = x.why)
        FieldLog.event("배터리 시험", out.error ?: out.result?.let { "쉬는 ${it.rest} · 최저 ${it.crankMin} · 충전 ${it.running}" } ?: "")
        state.value = out; return out
    }

    /** 시동을 거는 순간 전압이 떨어져 진단기가 꺼졌을 때: 켜질 때까지 몇 번 다시 붙여요 */
    fun relink(stop: () -> Boolean): dev.semanti.scan.core.elm.ElmConnection? {
        for (i in 0 until 6) { if (stop()) return null; runCatching { AppGraph.link() }.getOrNull()?.takeIf { !it.dead }?.let { return it }; Thread.sleep(1_500) }
        return null
    }

    /** AI 가 시킬 때: 화면과 말로 안내하고 결과를 돌려줘요 */
    fun forAi(): Map<String, Any?>? = LongTask.run("battery") { val s = run(); s.result?.let { r -> r.toMap() + (s.error?.let { mapOf("note" to it) } ?: emptyMap()) } ?: mapOf("measured" to false, "reason" to (s.error ?: "재지 못했어요")) }
}
