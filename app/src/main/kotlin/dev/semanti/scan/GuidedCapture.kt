package dev.semanti.scan

import dev.semanti.scan.core.nvh.GuideRequest
import dev.semanti.scan.core.nvh.StartAnalysis
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 안내 녹음 진행: AI 도구(guided_capture)가 부르면 화면에 안내 창을 띄우고(GuideOverlay),
 * 사용자가 '녹음 시작'을 누를 때까지 기다렸다가 소리·진동·회전수를 같이 기록해요. 취소하면 cancelled=true 로 돌려줘요.
 */
object GuidedCapture {
    sealed interface Phase {
        data class Waiting(val req: GuideRequest) : Phase
        data class Recording(val req: GuideRequest, val startedMs: Long) : Phase
        data class Analyzing(val req: GuideRequest) : Phase
    }
    val phase = MutableStateFlow<Phase?>(null)
    @Volatile private var latch: CountDownLatch? = null
    @Volatile private var started = false

    fun start() { started = true; latch?.countDown() }
    fun cancel() { started = false; latch?.countDown() }

    @Synchronized
    fun run(req: GuideRequest): Map<String, Any?> {
        started = false
        val l = CountDownLatch(1); latch = l
        phase.value = Phase.Waiting(req)
        FieldLog.event("안내 녹음", "안내: ${req.situation} ${req.title}")
        try {
            // 사용자가 준비할 시간(보닛 열기·태블릿 놓기)을 넉넉히 줘요
            if (!l.await(150, TimeUnit.SECONDS)) return mapOf("cancelled" to true, "reason" to "2분 30초 동안 시작을 안 눌러서 멈췄어요. 준비되면 다시 해 달라고 말해 주세요")
            if (!started) return mapOf("cancelled" to true, "reason" to "사용자가 취소했어요")
            val t0 = System.currentTimeMillis()
            phase.value = Phase.Recording(req, t0)
            var vib: Map<String, Any?>? = null; var vibErr: String? = null
            val vt = if (req.vibration && AppGraph.vibration.info()["available"] == true)
                kotlin.concurrent.thread(name = "guided-vib") { runCatching { vib = AppGraph.vibration.capture(req.seconds) }.onFailure { vibErr = it.message } } else null
            val sound = if (req.sound) runCatching { AppGraph.audio.captureAndAnalyze(req.seconds, withRpm = AppGraph.elm != null) }
                .getOrElse { mapOf("error" to (it.message ?: "녹음 실패")) } else null
            vt?.join(((req.seconds + 5) * 1000).toLong())
            phase.value = Phase.Analyzing(req)
            // 이번 녹음이 실패했으면 앞 녹음의 회전수를 쓰지 않아요
            val track = if (sound != null && sound["error"] == null) AppGraph.audio.lastRpmTrack else emptyList()
            val out = linkedMapOf<String, Any?>(
                "situation" to req.situation, "seconds" to req.seconds, "shownSteps" to req.steps,
                "cues" to req.cues.map { "${it.atS}s: ${it.text}" },
                "carConnected" to (AppGraph.elm != null),
            )
            if (req.situation == "start") out["startUp"] = StartAnalysis.analyze(track, req.cues.firstOrNull()?.atS?.times(1000))
            else if (track.isNotEmpty()) out["rpm"] = mapOf("min" to track.minOf { it.v }.toInt(), "max" to track.maxOf { it.v }.toInt(), "avg" to track.map { it.v }.average().toInt())
            sound?.let { out["sound"] = it }
            vib?.let { out["vibration"] = it } ?: vibErr?.let { out["vibrationError"] = it }
            if (AppGraph.elm == null) out["note"] = "진단기가 연결 안 돼서 회전수 없이 소리·진동만 분석했어요. 연결하고 다시 하면 엔진 차수까지 맞춰 볼 수 있어요"
            FieldLog.event("안내 녹음", "끝: ${req.situation} 회전수 ${track.size}개")
            return out
        } finally {
            phase.value = null; latch = null
        }
    }
}
