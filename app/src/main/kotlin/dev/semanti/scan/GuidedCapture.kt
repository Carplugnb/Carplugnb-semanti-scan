package dev.semanti.scan

import dev.semanti.scan.core.diag.CaptureCoach
import dev.semanti.scan.core.nvh.GuideRequest
import dev.semanti.scan.core.nvh.OrderTracking
import dev.semanti.scan.core.nvh.StartAnalysis
import dev.semanti.scan.nvh.AudioCapture
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 안내 녹음 진행: 화면에 준비할 것을 띄우고(GuideOverlay), 사용자가 '녹음 시작'을 누르면 무엇을 언제 할지 하나씩 말해 줘요([CaptureCoach]).
 * 시동을 걸거나 회전수를 올리는 때는 초를 세지 않고 회전수와 소리로 알아채서, 늦게 해도 그 순간이 녹음돼요. 취소하면 cancelled=true 로 돌려줘요.
 */
object GuidedCapture {
    sealed interface Phase {
        data class Waiting(val req: GuideRequest) : Phase
        data class Recording(val req: GuideRequest) : Phase
        data class Analyzing(val req: GuideRequest) : Phase
    }
    val phase = MutableStateFlow<Phase?>(null)
    /** 상황마다 마지막 결과. 다른 화면에 다녀와도 다시 보여 줘요. 차를 바꾸면 비워요 */
    val past = MutableStateFlow<Map<String, Map<String, Any?>>>(emptyMap())
    @Volatile private var latch: CountDownLatch? = null
    @Volatile private var started = false
    @Volatile private var halt = false

    fun start() { started = true; latch?.countDown() }
    fun cancel() { started = false; halt = true; latch?.countDown() }

    @Synchronized
    fun run(req: GuideRequest): Map<String, Any?> {
        started = false; halt = false
        val l = CountDownLatch(1); latch = l
        val ses = Guiding.open(req.title, "guided", stop = ::cancel)
        FieldLog.event("안내 녹음", "안내: ${req.situation} ${req.title}"); var last: String? = null
        try {
            phase.value = Phase.Waiting(req)
            // 사용자가 준비할 시간(보닛 열기·태블릿 놓기)을 넉넉히 줘요
            if (!l.await(5, TimeUnit.MINUTES)) return mapOf("cancelled" to true, "reason" to "5분 동안 시작을 안 눌러서 멈췄어요. 준비되면 다시 해 주세요")
            if (!started) return mapOf("cancelled" to true, "reason" to "취소했어요")
            phase.value = Phase.Recording(req)
            val coach = CaptureCoach(req, AppGraph.elm != null && AppGraph.elm?.listenOnly != true)
            val poll = RpmPoll(AppGraph.elm.takeIf { coach.hasRpm }); val tape = if (req.vibration) AppGraph.vibration.tape() else null
            var take: AudioCapture.Take? = null; var soundErr: String? = null; var t0 = 0L
            try {
                fun step(ns: Long, level: Double?): Boolean { if (t0 == 0L) t0 = ns; ses.show(coach.feed((ns - t0) / 1_000_000, poll.fresh(), level)); return !coach.done && !halt }
                if (req.sound) runCatching { take = AppGraph.audio.follow(coach.maxS + 5, onLevel = ::step) }.onFailure { soundErr = it.message ?: "녹음 실패" }
                // 소리를 못 듣거나 떨림만 잴 때도 안내는 똑같이
                if (!coach.done && !halt && (!req.sound || soundErr != null && (tape != null || coach.hasRpm))) while (step(System.nanoTime(), null)) Thread.sleep(50)
            } finally { poll.stop() }
            val from = t0 + coach.from * 1_000_000; val to = t0 + (if (coach.to > coach.from) coach.to else coach.from + 1) * 1_000_000
            if (halt) { tape?.drop(); return mapOf("cancelled" to true, "reason" to "멈췄어요") }
            last = "녹음하지 못했어요. 화면을 봐 주세요"
            coach.missed?.let { tape?.drop(); return mapOf("cancelled" to true, "reason" to it) }
            // 마이크도 떨림 센서도 못 쓰지만 회전수를 읽었으면 그것만으로도 시동 흐름은 볼 수 있어요
            if (take == null && tape == null && poll.track.size < 4) return mapOf("cancelled" to true, "reason" to (soundErr ?: "녹음하지 못했어요"))
            if (!coach.done) { tape?.drop(); return mapOf("cancelled" to true, "reason" to "녹음이 중간에 끊겼어요. 다른 앱이 마이크를 쓰는지 보고 다시 해 주세요") }
            phase.value = Phase.Analyzing(req); last = "녹음이 끝났어요"
            // 시동을 기다린 시간은 빼고, 하라는 일을 한 구간만 분석해요
            val track = poll.track.filter { it.first in from..to }.map { OrderTracking.Sample((it.first - from) / 1e6, it.second) }
            val out = linkedMapOf<String, Any?>(
                "situation" to req.situation, "seconds" to Math.round((to - from) / 1e8) / 10.0, "shownSteps" to req.steps,
                "cues" to if (req.cues.isEmpty()) listOf(req.brief) else req.cues.map { it.text }, "carConnected" to (AppGraph.elm != null),
            )
            // 스타터가 돌기 시작한 때는 회전수가 먼저, 회전수를 놓쳤으면 소리로 안 때
            if (req.situation == "start") out["startUp"] = StartAnalysis.analyze(track, coach.loudAt?.let { it - coach.from })
            else if (track.isNotEmpty()) out["rpm"] = mapOf("min" to track.minOf { it.v }.toInt(), "max" to track.maxOf { it.v }.toInt(), "avg" to track.map { it.v }.average().toInt())
            if (req.sound) out["sound"] = take?.let { t -> runCatching { AppGraph.audio.analyzeCut(t, maxOf(from, to - 12_000_000_000L), to, poll, req.situation) }.getOrElse { mapOf("error" to (it.message ?: "분석하지 못했어요")) } } ?: mapOf("error" to (soundErr ?: "녹음하지 못했어요"))
            tape?.let { v -> runCatching { v.stop(from, to, track.takeIf { it.isNotEmpty() }?.map { it.v }?.average(), poll.speed) }.fold({ out["vibration"] = it }, { out["vibrationError"] = it.message }) }
            if (AppGraph.elm == null) out["note"] = "진단기가 연결 안 돼서 회전수 없이 소리·진동만 분석했어요. 연결하고 다시 하면 엔진 차수까지 맞춰 볼 수 있어요"
            FieldLog.event("안내 녹음", "끝: ${req.situation} ${"%.1f".format((to - from) / 1e9)}초 회전수 ${track.size}개")
            past.value += req.situation to out
            return out
        } finally {
            phase.value = null; latch = null; ses.close(last)
        }
    }
}

/** 녹음하는 동안 회전수를 계속 읽어요. 측정 시각 = 보낸 때와 받은 때의 가운데(블루투스 지연의 절반 보정) */
internal class RpmPoll(elm: dev.semanti.scan.core.elm.ElmConnection?) {
    /** (System.nanoTime, 회전수) */
    val track: MutableList<Pair<Long, Double>> = java.util.Collections.synchronizedList(mutableListOf())
    val rtts: MutableList<Double> = java.util.Collections.synchronizedList(mutableListOf())
    /** (System.nanoTime, 차속). 달리며 녹음할 때 바퀴 박자와 맞춰 봐요 */
    val speeds: MutableList<Pair<Long, Double>> = java.util.Collections.synchronizedList(mutableListOf())
    @Volatile var speed: Double? = null; private set
    private val last = java.util.concurrent.atomic.AtomicReference<Double?>(null); private val on = java.util.concurrent.atomic.AtomicBoolean(true)
    private val job = elm?.let { e -> kotlin.concurrent.thread(name = "nvh-rpm") {
        val o = dev.semanti.scan.core.obd.ObdService(e); val defs = listOfNotNull(dev.semanti.scan.core.obd.Pids.find("rpm"), dev.semanti.scan.core.obd.Pids.find("speed"))
        while (on.get()) {
            val t0 = System.nanoTime(); val v = runCatching { dev.semanti.scan.core.obd.ObdService.engineOnly(o.readPids(defs)) }.getOrNull(); val t1 = System.nanoTime()
            v?.firstOrNull { it.def.key == "rpm" }?.let { track += ((t0 + t1) / 2) to it.value; rtts += (t1 - t0) / 1e6; last.set(it.value) }
            v?.firstOrNull { it.def.key == "speed" }?.let { speed = it.value; speeds += ((t0 + t1) / 2) to it.value }
            if (v.isNullOrEmpty()) Thread.sleep(100)
        }
    } }
    /** 지난번에 물은 뒤 새로 읽은 회전수. 없으면 null */
    fun fresh(): Double? = last.getAndSet(null)
    fun stop() { on.set(false); job?.join(3000) }
}
