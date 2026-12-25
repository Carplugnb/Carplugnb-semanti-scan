package dev.semanti.scan

import dev.semanti.scan.core.elm.hexToBytes
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.put
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.uds.DidGuess
import dev.semanti.scan.core.uds.DidScan
import dev.semanti.scan.core.uds.UdsService
import dev.semanti.scan.core.vehicle.SignalProbe
import dev.semanti.scan.core.vehicle.SignalSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 확장 센서의 오래 걸리는 일(응답 확인 1~3분, 항목 찾기 2분~100분, 뜻 추정).
 * 화면과 따로 돌아서 다른 화면에 가 있어도 이어지고, 찾는 대로 목록에 나오고, 중간에 멈춰도 찾은 건 남아요. 읽기 요청만 보내요.
 */
object SensorHunt {
    enum class Job(val label: String, val tab: Int) { PROBE("응답 확인", 0), FIND("항목 찾기", 1), GUESS("뜻 추정", 1) }
    data class State(
        val job: Job? = null, val step: String = "", val frac: Float = 0f,
        /** 마지막으로 한 일과 그 결과 글(그 일을 하는 탭에만 보여요) */
        val last: Job? = null, val message: String? = null, val error: String? = null,
        val tx: String = "", /** 어느 차에서 찾은 것인지(차량 기록 id) */ val car: String = "", val hits: List<DidScan.Hit> = emptyList(), val guesses: Map<String, List<DidGuess.Guess>> = emptyMap(),
    )

    val state = MutableStateFlow(State())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var stop = false; @Volatile private var cold = false

    private fun carId() = AppGraph.currentVehicle.value?.id ?: "none"
    fun stop() { stop = true; state.update { it.copy(step = "멈추는 중") } }

    /** 이 차·이 제어기에서 전에 찾아 둔 항목을 보여 줘요. 찾는 중이면 그대로 둬요 */
    fun show(tx: String) {
        if (state.value.job == Job.FIND || state.value.job == Job.GUESS) return
        val id = carId()
        scope.launch {
            val old = runCatching { Json.parse(AppGraph.didFile(tx).readText()).obj()["hits"].arr().map { h -> DidScan.Hit(h.obj().str("request")!!, h.obj().str("data")!!.hexToBytes()) } }.getOrElse { emptyList() }
            state.update { if (it.job == Job.FIND || it.job == Job.GUESS) it else { val same = it.tx == tx && it.car == id   // 앞 차에서 추정한 뜻을 이 차에 붙이지 않아요
                it.copy(tx = tx, car = id, hits = old, guesses = if (same) it.guesses else emptyMap(), message = if (it.last == Job.PROBE || same) it.message else null, error = if (it.last == Job.PROBE || same) it.error else null) } }
        }
    }

    fun note(text: String) = state.update { it.copy(last = Job.FIND, message = text, error = null) }

    /** 공개 정의에 있는 요청을 하나씩 보내 이 차에서 답하는 것만 추려요 */
    fun probe(set: SignalSet) = work(Job.PROBE, "응답 확인을 못 했어요") { e ->
        val r = SignalProbe.run(UdsService(e), set, { d, t, a -> tell("응답 확인 $d/$t · 답한 요청 ${a}개", d.toFloat() / t) }, { stop })
        when {
            r.stopped -> "응답 확인을 멈췄어요(저장하지 않았어요)"
            r.alive.isEmpty() -> error("답한 항목이 하나도 없어요. 키 ON 인지 확인해 주세요")
            AppGraph.signalSet.value?.name != set.name -> error("확인하는 사이에 차나 정의가 바뀌어서 저장하지 않았어요")
            else -> { AppGraph.saveSignalAlive(r.alive); "요청 ${r.checked}개 중 ${r.alive.size}개가 답했어요" + if (r.silentEcus.isNotEmpty()) " · 답 없는 제어기 ${r.silentEcus.joinToString()}" else "" }
        }
    }

    fun find(tx: String, mode: DidScan.Mode) = work(Job.FIND, "찾지 못했어요", { val id = carId(); it.copy(tx = tx, car = id, guesses = emptyMap(), hits = if (it.tx == tx && it.car == id) it.hits else emptyList()) }) { e ->
        var fresh = 0
        val oc = DidScan.run(UdsService(e), tx, DidScan.plan(AppGraph.conn.value.brand, mode), { d, t, h -> tell("찾는 중 $d/$t · 찾은 항목 ${h}개", d.toFloat() / t) }, { stop }, onHit = { h ->
            state.update { s -> s.copy(hits = (s.hits.filterNot { it.request == h.request } + h).sortedBy { it.request }) }
            if (++fresh % 50 == 0) save(tx)
        })
        if (fresh > 0) save(tx)
        FieldLog.event("항목 찾기", "$tx ${mode.label}: ${oc.sent}개 요청, ${oc.hits.size}개 응답" + (oc.note?.let { " · $it" } ?: ""))
        (oc.note?.let { "$it " } ?: "") + "요청 ${oc.sent}개 중 ${oc.hits.size}개가 답했어요"
    }

    /** 같은 순간에 읽은 표준 센서 값과 맞아떨어지는 바이트를 찾아요 */
    fun guess() = work(Job.GUESS, "뜻 추정을 못 했어요") { e ->
        val tx = state.value.tx; val targets = state.value.hits.take(120); val uds = UdsService(e); val obd = ObdService(e)
        val defs = listOf("coolant", "iat", "rpm", "speed", "map", "throttle", "ecu_voltage").mapNotNull { Pids.find(it) }
        val samples = mutableListOf<DidGuess.Sample>(); val plan = listOf("시동 걸기", "밟고 떼기 세 번"); val rpm = Pids.find("rpm")!!; var base = 0.0; val rounds = 6
        val ses = Guiding.open("뜻 추정", "hunt", stop = { stop() }, skip = { cold = true }); cold = false
        try { dev.semanti.scan.core.diag.Coach.running(e, dev.semanti.scan.core.obd.EngineKind.current, 90, "값이 움직여야 어느 자리가 무엇인지 알 수 있어요.", plan[1], { stop }, { cold }) { tell("시동을 기다리는 중", 0f); ses.show(it) }
        // 발을 뗀 값과 밟은 값을 번갈아 읽어요. 정말 밟았는지 회전수로 보고 나서 읽어야 움직인 자리가 드러나요
        for (n in 0 until rounds) {
            if (stop) break
            tell("뜻 추정 ${n + 1}/$rounds", n.toFloat() / rounds); val press = n % 2 == 1; val t0 = System.currentTimeMillis()
            fun show(ready: Boolean, r: Double?) = ses.show(dev.semanti.scan.core.diag.Guide(plan, 1, if (!press) "페달에서 발을 떼고 계세요" else if (ready) "그대로 밟고 계세요" else "가속 페달을 살짝 밟고 계세요", if (press) "회전수가 500쯤 오를 만큼이면 돼요" else "", act = press && !ready, key = (if (!press) "idle" else if (ready) "keep" else "tap") + n, progress = n.toDouble() / rounds, rpm = r?.toInt()))
            while (!stop) { val r = ObdService.engineOnly(obd.readPids(listOf(rpm))).firstOrNull()?.value; if (n == 0 && r != null) base = r
                val ready = r == null || (if (press) r > base + 300 else r < base + 200); show(ready && r != null, r); if (ready && System.currentTimeMillis() - t0 > 1_200 || System.currentTimeMillis() - t0 > 20_000) break; Thread.sleep(80) }
            val refs = obd.readPids(defs).associate { (if (it.def.key == "ecu_voltage") "voltage" else it.def.key) to it.value }.toMutableMap()
            if ("voltage" !in refs) e.batteryVoltage()?.let { refs["voltage"] = it }
            samples += DidGuess.Sample(refs, targets.mapNotNull { h -> runCatching { uds.request(tx, h.request).data }.getOrNull()?.let { d -> h.request to DidScan.Hit(h.request, d).body } }.toMap())
        } } finally { ses.close(if (stop) null else "됐어요. 이제 발을 떼세요") }
        val g = DidGuess.guess(samples); state.update { it.copy(guesses = g.groupBy { x -> x.request }) }
        if (g.isEmpty()) "표준 센서 값과 맞아떨어지는 자리를 못 찾았어요. 시동이 걸려 있는지 확인해 주세요" else "추정 ${g.size}건(강함 ${g.count { it.strong }}건). '약함'은 값이 안 변해 우연일 수 있어요"
    }

    private fun tell(step: String, frac: Float) = state.update { it.copy(step = if (stop) "멈추는 중" else step, frac = frac) }
    private fun save(tx: String) = runCatching { if (carId() != state.value.car) return@runCatching; AppGraph.didFile(tx).put(Json.stringify(mapOf("tx" to tx, "at" to System.currentTimeMillis(), "hits" to state.value.hits.map { it.toMap() }))) }

    private fun work(job: Job, failed: String, ready: (State) -> State = { it }, block: (dev.semanti.scan.core.elm.ElmConnection) -> String) {
        if (state.value.job != null) return
        stop = false; state.update { ready(it).copy(job = job, step = "준비 중", frac = 0f, last = job, message = null, error = null) }
        scope.launch {
            val r = runCatching {
                val e = AppGraph.link()
                // 7E0 같은 승용차 주소로 묻는 기능이라, 주소 체계가 다른 상용차에는 보내지 않아요
                if (e.truck != null && (e.protocol.is29bit || !e.protocol.isCan)) error("이 상용차는 제어기 주소가 승용차와 달라요. 값은 센서데이터 진단에 함께 나와요")
                if (e.truck == null) AppGraph.wakeCar(e, job.label, stopped = { stop })
                block(e)
            }
            state.update { it.copy(job = null, step = "", message = r.getOrNull(), error = r.exceptionOrNull()?.let { x -> "$failed: ${x.message}" }) }
        }
    }
}
