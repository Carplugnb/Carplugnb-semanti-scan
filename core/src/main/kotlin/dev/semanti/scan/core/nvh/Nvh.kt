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
 * NVH 분석: 차수(order) 매칭 + 방향 추정 + 무슨 소리인지([SoundVerdict]).
 * 엔진 1차 = rpm/60 Hz, 점화 차수 = 실린더/2 (4행정), 바퀴 1차 = 차속 / 타이어 둘레.
 */
object NvhAnalyzer {
    /**
     * 이 주파수가 엔진이나 바퀴의 몇 차인지. 엔진 소리에는 0.5차마다 배음이 줄줄이 있어서, 이름은 몇 차인지만 말하고 고장 부품을 짚지 않아요.
     * 8차 위는 촘촘해서 우연히도 맞으니 이름을 붙이지 않아요. @param slackHz 주파수를 잰 정밀도
     */
    fun label(hz: Double, rpm: Double?, speedKmh: Double?, cylinders: Int, tireCircM: Double, slackHz: Double = 0.0): String? {
        if (speedKmh != null && speedKmh > 5) { val w = speedKmh / 3.6 / tireCircM; val n = Math.round(hz / w).toInt(); if (n in 1..2 && abs(hz - n * w) <= maxOf(slackHz, hz * 0.04)) return if (n == 1) "바퀴 1차 (타이어·휠 편심)" else "바퀴 2차" }
        if (rpm == null || rpm <= 300) return null
        val f1 = rpm / 60; val o = Math.round(hz / f1 * 2) / 2.0; if (o !in 0.5..8.0 || abs(hz - o * f1) > maxOf(slackHz, hz * 0.02).coerceAtMost(f1 * 0.15)) return null
        return when (o) { 0.5 -> "엔진 0.5차 (캠·실화 주기)"; 1.0 -> "엔진 1차 (크랭크·불균형)"; cylinders / 2.0 -> "엔진 점화 ${o}차"; cylinders.toDouble() -> "엔진 ${o}차 (점화의 2배)"; else -> "엔진 ${o}차" }
    }
    fun orders(rpm: Double?, speedKmh: Double?, cylinders: Int, tireCircM: Double): List<OrderMatch> = buildList {
        if (rpm != null && rpm > 300) {
            val f1 = rpm / 60.0
            add(OrderMatch("엔진 0.5차 (캠·실화 주기)", 0.5, f1 * 0.5))
            add(OrderMatch("엔진 1차 (크랭크·불균형)", 1.0, f1))
            add(OrderMatch("엔진 점화 ${cylinders / 2.0}차", cylinders / 2.0, f1 * cylinders / 2.0))
            add(OrderMatch("엔진 ${cylinders}차", cylinders.toDouble(), f1 * cylinders))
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
        situation: String = "idle", speedTrack: List<OrderTracking.Sample> = emptyList(), engine: Boolean = true, diesel: Boolean = false,
    ): Map<String, Any?> {
        require(channels.isNotEmpty())
        // 두 마이크를 섞으면 서로 지워지는 음이 생겨서, 하나로만 분석하고 방향을 볼 때만 둘을 견줘요
        val mono = channels[0]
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
            val near = listOf(cylinders / 2.0 to "점화 차수", 1.0 to "엔진 1차(크랭크 회전)", cylinders.toDouble() to "점화 2배", 0.5 to "캠축(0.5차)")
                .firstOrNull { abs(p.order - it.first) < 0.08 }?.second
            mapOf("order" to p.order, "db" to p.db, "prominenceDb" to p.prominence, "match" to near)
        }
        val spec = Dsp.spectrum(mono, nfft)
        val peaks = Dsp.peaks(spec, sampleRate, nfft)
        val ords = orders(rpmMean, speedKmh, cylinders, tireCircM)
        val peakList = peaks.map { p ->
            mapOf("hz" to round1(p.hz), "db" to round1(p.db), "prominenceDb" to round1(p.prominence), "match" to label(p.hz, rpmMean, speedKmh, cylinders, tireCircM, sampleRate.toDouble() / nfft / 3),
                "band" to band(p.hz))
        }
        val heard = mono.any { abs(it) > 1e-6f }
        val verdict = if (!heard || mono.size < sampleRate) null else SoundVerdict.judge(mono, sampleRate, situation, cylinders, aligned.takeIf { it.size >= 2 }?.let { a -> { t: Double -> OrderTracking.interp(a, t) } },
            speedTrack.takeIf { it.size >= 2 }?.let { s -> { t: Double -> OrderTracking.interp(s, t) } }, tireCircM, engine, diesel)
        val direction = if (channels.size >= 2 && mics.size >= 2) {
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
            "peaks" to peakList, "direction" to direction, "verdict" to verdict?.toMap(),
        ) + if (heard) emptyMap() else mapOf("muted" to true, "note" to MUTED)
    }
    /** 마이크 접근이 꺼져 있거나 다른 앱이 쓰는 중이면 안드로이드가 0 만 줘요. 조용한 것과 달라요 */
    const val MUTED = "마이크에서 소리가 하나도 안 들어왔어요. 휴대폰 설정에서 마이크 접근이 꺼져 있거나 다른 앱이 마이크를 쓰고 있는지 봐 주세요"

    private fun band(hz: Double) = when {
        hz < 20 -> "아주 낮은 떨림"; hz < 200 -> "낮은 웅웅"; hz < 1000 -> "중간 그르렁"; hz < 4000 -> "높은 끽·휘잉"; else -> "아주 높은 찍·쉭"
    }
    private fun round1(v: Double) = Math.round(v * 10) / 10.0
    private fun round3(v: Double) = Math.round(v * 1000) / 1000.0
}
