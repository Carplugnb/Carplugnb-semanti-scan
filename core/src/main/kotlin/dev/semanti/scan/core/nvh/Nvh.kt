package dev.semanti.scan.core.nvh

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** 신호 처리 기본기: FFT, 스펙트럼, 피크, 방향(GCC-PHAT) */
object Dsp {
    /** 제자리 복소 FFT (길이 2의 거듭제곱) */
    fun fft(re: DoubleArray, im: DoubleArray, inverse: Boolean = false) {
        val n = re.size
        require(n and (n - 1) == 0) { "FFT 길이는 2의 거듭제곱이어야 해요" }
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = 2 * PI / len * if (inverse) 1 else -1
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ur + vr; im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }

    fun hann(n: Int) = DoubleArray(n) { 0.5 - 0.5 * cos(2 * PI * it / (n - 1)) }

    /** Welch 평균 파워 스펙트럼(dB). 반환 길이 nfft/2+1 */
    fun spectrum(x: FloatArray, nfft: Int = 8192): DoubleArray {
        val w = hann(nfft); val hop = nfft / 2
        val acc = DoubleArray(nfft / 2 + 1)
        var count = 0; var start = 0
        while (start + nfft <= x.size || (count == 0 && start == 0)) {
            val re = DoubleArray(nfft) { i -> (x.getOrElse(start + i) { 0f }).toDouble() * w[i] }
            val im = DoubleArray(nfft)
            fft(re, im)
            for (k in acc.indices) acc[k] += re[k] * re[k] + im[k] * im[k]
            count++; start += hop
            if (start + nfft > x.size) break
        }
        return DoubleArray(acc.size) { 10 * log10(acc[it] / count + 1e-20) }
    }

    data class Peak(val hz: Double, val db: Double, val prominence: Double)

    /** 두드러진 봉우리 찾기(주변 평균보다 높은 순) */
    fun peaks(spec: DoubleArray, sampleRate: Int, nfft: Int, count: Int = 8, minHz: Double = 15.0, maxHz: Double = 6000.0): List<Peak> {
        val bin = sampleRate.toDouble() / nfft
        val lo = max(2, (minHz / bin).toInt()); val hi = minOf(spec.size - 3, (maxHz / bin).toInt())
        val cands = mutableListOf<Peak>()
        for (k in lo..hi) {
            if (spec[k] > spec[k - 1] && spec[k] >= spec[k + 1] && spec[k] > spec[k - 2] && spec[k] >= spec[k + 2]) {
                val w = maxOf(8, (12.0 / bin).toInt())
                val a = maxOf(0, k - w); val b = minOf(spec.size - 1, k + w)
                val floor = (a..b).filter { abs(it - k) > 2 }.map { spec[it] }.sorted().let { it[it.size / 2] }
                // 포물선 보간으로 주파수 다듬기
                val y0 = spec[k - 1]; val y1 = spec[k]; val y2 = spec[k + 1]
                val d = (y0 - y2) / (2 * (y0 - 2 * y1 + y2)).let { if (it == 0.0) 1e-9 else it }
                cands += Peak((k + d) * bin, y1, y1 - floor)
            }
        }
        val picked = mutableListOf<Peak>()
        for (p in cands.filter { it.prominence > 6 }.sortedByDescending { it.prominence }) {
            if (picked.none { abs(it.hz - p.hz) < 3 * bin }) picked += p
            if (picked.size >= count) break
        }
        return picked.sortedBy { it.hz }
    }

    /** 두 채널의 도착 시간차(초). 양수면 b가 늦게 받음(소리가 a 쪽에 가까움). GCC-PHAT */
    fun tdoa(a: FloatArray, b: FloatArray, sampleRate: Int, maxLagS: Double = 0.001): Double {
        var n = 1; while (n < a.size + b.size) n = n shl 1
        val ar = DoubleArray(n) { a.getOrElse(it) { 0f }.toDouble() }; val ai = DoubleArray(n)
        val br = DoubleArray(n) { b.getOrElse(it) { 0f }.toDouble() }; val bi = DoubleArray(n)
        fft(ar, ai); fft(br, bi)
        val rr = DoubleArray(n); val ri = DoubleArray(n)
        for (k in 0 until n) { // B * conj(A) / |..|
            val r = br[k] * ar[k] + bi[k] * ai[k]; val i = bi[k] * ar[k] - br[k] * ai[k]
            val m = Math.pow(r * r + i * i, 0.5 * 0.8) + 1e-9   // PHAT-β(0.8): 순음에도 덜 흔들려요
            rr[k] = r / m; ri[k] = i / m
        }
        fft(rr, ri, inverse = true)
        val maxLag = (maxLagS * sampleRate).toInt().coerceAtLeast(1)
        var best = 0; var bestV = Double.NEGATIVE_INFINITY
        for (lag in -maxLag..maxLag) { val v = rr[(lag + n) % n]; if (v > bestV) { bestV = v; best = lag } }
        return best.toDouble() / sampleRate
    }

    fun rmsDbfs(x: FloatArray): Double = 20 * log10(sqrt(x.fold(0.0) { s, v -> s + v * v } / x.size.coerceAtLeast(1)) + 1e-12)
}

/** 마이크 하나 (앱이 기기에서 찾아 넘겨 줌) */
data class MicInfo(val id: Int, val name: String, val location: String, val x: Double?, val y: Double?, val z: Double?)

data class OrderMatch(val label: String, val order: Double, val expectedHz: Double)

/**
 * NVH 분석: 차수(order) 매칭 + 방향 추정.
 * 엔진 1차 = rpm/60 Hz, 점화 차수 = 실린더/2 (4행정), 바퀴 1차 = 차속 / 타이어 둘레.
 */
object NvhAnalyzer {
    fun orders(rpm: Double?, speedKmh: Double?, cylinders: Int, tireCircM: Double): List<OrderMatch> = buildList {
        if (rpm != null && rpm > 300) {
            val f1 = rpm / 60.0
            add(OrderMatch("엔진 0.5차 (캠·실화 주기)", 0.5, f1 * 0.5))
            add(OrderMatch("엔진 1차 (크랭크·불균형)", 1.0, f1))
            add(OrderMatch("엔진 점화 ${cylinders / 2.0}차", cylinders / 2.0, f1 * cylinders / 2.0))
            add(OrderMatch("엔진 ${cylinders}차", cylinders.toDouble(), f1 * cylinders))
            add(OrderMatch("발전기·벨트 (약 2.5~3배)", 2.75, f1 * 2.75))
        }
        if (speedKmh != null && speedKmh > 5) {
            val w1 = speedKmh / 3.6 / tireCircM
            add(OrderMatch("바퀴 1차 (타이어·휠 편심)", 1.0, w1))
            add(OrderMatch("바퀴 2차", 2.0, w1 * 2))
        }
    }

    fun analyze(
        channels: List<FloatArray>, sampleRate: Int, mics: List<MicInfo> = emptyList(),
        rpm: Double? = null, speedKmh: Double? = null, cylinders: Int = 4, tireCircM: Double = 2.0,
        nfft: Int = 8192,
        rpmTrack: List<OrderTracking.Sample> = emptyList(),   // 녹음 중에 읽은 회전수(녹음 시작 = 0ms)
        rttMs: List<Double> = emptyList(),                    // 그때 어댑터 왕복 시간
        manualOffsetMs: Double = 0.0,                         // 설정에서 직접 더하는 보정
    ): Map<String, Any?> {
        require(channels.isNotEmpty())
        val mono = FloatArray(channels[0].size) { i -> channels.map { it.getOrElse(i) { 0f } }.average().toFloat() }
        // ── 시간 맞추기 ──
        var timing: Map<String, Any?>? = null
        var aligned = rpmTrack
        if (rpmTrack.size >= 2) {
            val shifted0 = rpmTrack.map { OrderTracking.Sample(it.tMs - manualOffsetMs, it.v) }
            val trace = OrderTracking.audioRpmTrace(mono, sampleRate, cylinders, { t -> OrderTracking.interp(shifted0, t) })
            val lag = OrderTracking.estimateLag(trace, shifted0)
            val applied = if (lag?.confident == true) lag.lagMs else 0.0
            aligned = shifted0.map { OrderTracking.Sample(it.tMs - applied, it.v) }
            val vals = rpmTrack.map { it.v }
            timing = mapOf(
                "rpmSamples" to rpmTrack.size, "rpmMin" to round1(vals.min()), "rpmMax" to round1(vals.max()),
                "adapterRttMs" to rttMs.takeIf { it.isNotEmpty() }?.let { round1(it.average()) },
                "adapterRttJitterMs" to rttMs.takeIf { it.size > 1 }?.let { r -> round1(r.max() - r.min()) },
                "estimatedLagMs" to lag?.let { round1(it.lagMs) }, "lagConfident" to (lag?.confident == true), "appliedLagMs" to round1(applied + manualOffsetMs),
                "note" to when {
                    lag?.confident == true -> "회전수 변화로 소리와 데이터의 시간차를 찾아 맞췄어요"
                    vals.max() - vals.min() < 150 -> "회전수가 거의 일정해서 시간차를 재지 않았어요(일정하면 결과에 영향이 적어요). 정확히 재려면 녹음 중에 한 번 살짝 밟았다 떼세요"
                    else -> "시간차를 확실히 못 찾았어요. 어댑터 왕복 시간의 절반만 보정했어요"
                })
        }
        val rpmMean = aligned.takeIf { it.isNotEmpty() }?.map { it.v }?.average() ?: rpm
        val orderSpec = aligned.takeIf { it.size >= 2 }?.let { a -> OrderTracking.orderSpectrum(mono, sampleRate, { t -> OrderTracking.interp(a, t) }) }
        val orderPeaks = orderSpec?.let { OrderTracking.orderPeaks(it) }?.map { p ->
            val near = listOf(1.0 to "엔진 1차(크랭크 회전)", cylinders / 2.0 to "점화 차수", cylinders.toDouble() to "점화 2배", 0.5 to "캠축(0.5차)", 1.5 to "1.5차")
                .firstOrNull { abs(p.order - it.first) < 0.08 }?.second
            mapOf("order" to p.order, "db" to p.db, "prominenceDb" to p.prominence, "match" to near)
        }
        val spec = Dsp.spectrum(mono, nfft)
        val peaks = Dsp.peaks(spec, sampleRate, nfft)
        val ords = orders(rpmMean, speedKmh, cylinders, tireCircM)
        val peakList = peaks.map { p ->
            val m = ords.filter { abs(p.hz - it.expectedHz) / it.expectedHz < 0.04 }.minByOrNull { abs(p.hz - it.expectedHz) }
                ?: ords.flatMap { o -> (2..4).map { h -> o to h } }.firstOrNull { (o, h) -> abs(p.hz - o.expectedHz * h) / (o.expectedHz * h) < 0.03 }?.let { (o, h) -> OrderMatch("${o.label} ×$h 배음", o.order * h, o.expectedHz * h) }
            mapOf("hz" to round1(p.hz), "db" to round1(p.db), "prominenceDb" to round1(p.prominence), "match" to m?.label,
                "band" to band(p.hz))
        }
        val direction = if (channels.size >= 2) {
            val tau = Dsp.tdoa(channels[0], channels[1], sampleRate)
            val spacing = mics.takeIf { it.size >= 2 && it[0].x != null && it[1].x != null }?.let {
                val dx = it[0].x!! - it[1].x!!; val dy = (it[0].y ?: 0.0) - (it[1].y ?: 0.0); val dz = (it[0].z ?: 0.0) - (it[1].z ?: 0.0)
                sqrt(dx * dx + dy * dy + dz * dz)
            } ?: 0.15
            val s = (343.0 * tau / spacing).coerceIn(-1.0, 1.0)
            mapOf("delayMs" to round3(tau * 1000), "angleDeg" to round1(Math.toDegrees(asin(s))),
                "closerTo" to when { abs(tau) < 0.5 / sampleRate -> "가운데(구분 안 됨)"; tau > 0 -> (mics.getOrNull(0)?.location ?: "마이크 1"); else -> (mics.getOrNull(1)?.location ?: "마이크 2") },
                "micSpacingM" to round3(spacing), "note" to "마이크 간격이 짧아 대략적인 방향이에요")
        } else null
        return mapOf(
            "seconds" to round1(mono.size.toDouble() / sampleRate), "sampleRate" to sampleRate, "channels" to channels.size,
            "levelDbfs" to round1(Dsp.rmsDbfs(mono)), "levelNote" to "보정 안 된 상대값(dBFS)",
            "rpm" to rpmMean?.let { round1(it) }, "speedKmh" to speedKmh, "timing" to timing, "orderPeaks" to orderPeaks, "expectedOrders" to ords.map { mapOf("label" to it.label, "hz" to round1(it.expectedHz)) },
            "peaks" to peakList, "direction" to direction,
        ) + if (mono.any { abs(it) > 1e-6f }) emptyMap() else mapOf("muted" to true, "note" to MUTED)
    }
    /** 마이크 접근이 꺼져 있거나 다른 앱이 쓰는 중이면 안드로이드가 0 만 줘요. 조용한 것과 달라요 */
    const val MUTED = "마이크에서 소리가 하나도 안 들어왔어요. 휴대폰 설정에서 마이크 접근이 꺼져 있거나 다른 앱이 마이크를 쓰고 있는지 봐 주세요"

    private fun band(hz: Double) = when {
        hz < 20 -> "초저역(진동에 가까움)"; hz < 200 -> "저역 웅웅·부밍"; hz < 1000 -> "중역 그르렁·덜덜"; hz < 4000 -> "고역 끽·휘잉(벨트·베어링)"; else -> "초고역 찍찍·쉭"
    }
    private fun round1(v: Double) = Math.round(v * 10) / 10.0
    private fun round3(v: Double) = Math.round(v * 1000) / 1000.0
}
