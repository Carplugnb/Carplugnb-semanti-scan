package dev.semanti.scan.core.nvh

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * 소리와 차량 데이터(회전수)의 시간 맞추기 + 차수 추적.
 *
 * 블루투스 ELM327 은 값이 태블릿에 도착하기까지 수십~수백 ms 늦어요. 녹음은 태블릿 마이크라 거의 바로예요.
 * 그래서 ① 회전수를 녹음 내내 읽으며 "요청 보낸 때와 받은 때의 가운데"를 측정 시각으로 쓰고,
 * ② 회전수가 변하는 구간이 있으면 소리에서 뽑은 점화 주파수 흐름과 맞대어 남은 지연을 찾아 보정해요.
 * ③ 그다음 순간마다의 회전수로 주파수를 "차수"로 바꿔 쌓아서, 회전수가 변해도 엔진 차수가 흐려지지 않게 해요.
 */
object OrderTracking {
    /** 시각(ms, 녹음 시작 = 0)과 값 */
    data class Sample(val tMs: Double, val v: Double)

    fun interp(s: List<Sample>, t: Double): Double? {
        if (s.isEmpty()) return null
        if (t <= s.first().tMs) return s.first().v
        if (t >= s.last().tMs) return s.last().v
        val i = s.indexOfFirst { it.tMs >= t }
        val a = s[i - 1]; val b = s[i]
        val f = (t - a.tMs) / (b.tMs - a.tMs).coerceAtLeast(1e-9)
        return a.v + (b.v - a.v) * f
    }

    private fun windowSpectrum(x: FloatArray, start: Int, n: Int, nfft: Int): DoubleArray {
        val seg = FloatArray(n) { x.getOrElse(start + it) { 0f } }
        return Dsp.spectrum(seg, nfft)
    }

    /**
     * 소리에서 순간 회전수 뽑기: 창마다 "점화 주파수 근처(회전수 추정 ±25%)"의 가장 센 봉우리를 찾아 회전수로 되돌려요.
     */
    fun audioRpmTrace(mono: FloatArray, sr: Int, cylinders: Int, guess: (Double) -> Double?, winS: Double = 0.25, hopS: Double = 0.05): List<Sample> {
        val n = (winS * sr).toInt(); val hop = (hopS * sr).toInt(); val nfft = Integer.highestOneBit(n * 4)
        val firingOrder = cylinders / 2.0
        val out = mutableListOf<Sample>()
        var s = 0
        while (s + n <= mono.size) {
            val tMs = (s + n / 2.0) / sr * 1000
            val g = guess(tMs)
            if (g != null && g > 300) {
                val spec = windowSpectrum(mono, s, n, nfft)
                val f0 = g / 60 * firingOrder
                val lo = ((f0 * 0.75) * nfft / sr).toInt().coerceAtLeast(1); val hi = ((f0 * 1.25) * nfft / sr).toInt().coerceAtMost(spec.size - 2)
                if (hi > lo) {
                    var k = lo; for (j in lo..hi) if (spec[j] > spec[k]) k = j
                    // 포물선 보간으로 봉우리 위치 다듬기
                    val a = spec[k - 1]; val b = spec[k]; val c = spec[k + 1]
                    val d = (a - c) / (2 * (a - 2 * b + c)).let { if (abs(it) < 1e-12) 1e12 else it }
                    val hz = (k + d.coerceIn(-0.5, 0.5)) * sr / nfft
                    out += Sample(tMs, hz / firingOrder * 60)
                }
            }
            s += hop
        }
        return out
    }

    /**
     * 남은 지연 찾기: 데이터 회전수를 lag 만큼 당겼을 때 소리 회전수와 가장 잘 맞는 값.
     * 회전수 변화가 150rpm 이상 있어야 믿을 만해요(일정하면 어느 지연이든 비슷하게 맞아서).
     * 돌려주는 lag 는 "데이터가 소리보다 늦게 찍힌 시간(ms)" — 양수면 데이터 시각에서 빼요.
     */
    data class Lag(val lagMs: Double, val rmsRpm: Double, val confident: Boolean)

    fun estimateLag(audio: List<Sample>, obd: List<Sample>, maxLagMs: Double = 800.0, stepMs: Double = 10.0): Lag? {
        if (audio.size < 10 || obd.size < 3) return null
        val range = obd.maxOf { it.v } - obd.minOf { it.v }
        var best: Lag? = null
        var lag = -maxLagMs
        while (lag <= maxLagMs) {
            var sum = 0.0; var cnt = 0
            for (a in audio) { val o = interp(obd, a.tMs + lag) ?: continue; if (a.tMs + lag < obd.first().tMs || a.tMs + lag > obd.last().tMs) continue; sum += (a.v - o) * (a.v - o); cnt++ }
            if (cnt >= audio.size / 2) { val rms = sqrt(sum / cnt); if (best == null || rms < best.rmsRpm) best = Lag(lag, rms, false) }
            lag += stepMs
        }
        return best?.copy(confident = range >= 150 && best.rmsRpm < range * 0.25)
    }

    /** 차수 스펙트럼의 한 칸 */
    const val ORDER_STEP = 1.0 / 32
    /**
     * 차수 스펙트럼: 소리를 시간이 아니라 크랭크가 돈 각도에 맞춰 다시 뽑은 뒤(한 바퀴에 256칸) 16바퀴씩 겹쳐 봐요. 회전수가 변해도 차수가 흐려지지 않아요.
     * 돌려주는 배열의 i 번째 = 차수 i * [ORDER_STEP] 의 평균 세기(dB).
     */
    fun orderSpectrum(mono: FloatArray, sr: Int, rpmAt: (Double) -> Double?, maxOrder: Double = 12.0): DoubleArray {
        val per = 256; val turns = 16; val n = per * turns; val nfft = n * 2
        // 각도마다의 소리 자리(표본 번호). 엔진이 멈춘 동안은 건너뛰어요
        val pos = ArrayList<Double>(); var at = 0.0
        while (at < mono.size - 1) { val rpm = rpmAt(at / sr * 1000) ?: 0.0; if (rpm < 300) { at += sr * 0.05; pos.clear(); continue }; pos += at; at += sr * 60.0 / rpm / per }
        val bins = (maxOrder / ORDER_STEP).toInt() + 1; val acc = DoubleArray(bins); var cnt = 0; var s = 0; val w = Dsp.hann(n)
        while (s + n <= pos.size) {
            val re = DoubleArray(nfft); val im = DoubleArray(nfft)
            for (i in 0 until n) { val p = pos[s + i]; val k = p.toInt(); re[i] = (mono[k] + (mono[k + 1] - mono[k]) * (p - k)) * w[i] }
            Dsp.fft(re, im); for (k in 0 until bins) acc[k] += re[k] * re[k] + im[k] * im[k]; cnt++; s += n / 2
        }
        return if (cnt == 0) DoubleArray(0) else DoubleArray(bins) { 10 * log10(acc[it] / cnt + 1e-20) }
    }

    data class OrderPeak(val order: Double, val db: Double, val prominence: Double)

    fun orderPeaks(spec: DoubleArray, res: Double = ORDER_STEP, count: Int = 6): List<OrderPeak> {
        val out = mutableListOf<OrderPeak>(); val half = (1.0 / res).toInt()
        for (i in 8 until spec.size - 2) {   // 0.25차 아래는 창 모양 때문에 늘 솟아요
            if (spec[i] < spec[i - 1] || spec[i] < spec[i + 1] || spec[i] < spec[i - 2] || spec[i] < spec[i + 2]) continue
            val around = (maxOf(4, i - half) until minOf(spec.size, i + half)).map { spec[it] }.sorted()
            val floor = around[around.size / 2]
            if (spec[i] - floor > 6) out += OrderPeak(Math.round(i * res * 100) / 100.0, Math.round(spec[i] * 10) / 10.0, Math.round((spec[i] - floor) * 10) / 10.0)
        }
        return out.sortedByDescending { it.prominence }.take(count)
    }
}
