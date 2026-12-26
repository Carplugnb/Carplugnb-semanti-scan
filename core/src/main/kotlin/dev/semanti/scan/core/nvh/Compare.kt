package dev.semanti.scan.core.nvh

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 보정(캘리브레이션) 없이 쓰는 소리 비교.
 * 마이크마다 감도·주파수 특성이 달라 절대값은 못 믿지만, "같은 마이크로 잰 두 소리"의 차이는 믿을 수 있어요.
 *  - 기준 녹음 비교: 정상일 때(또는 수리 뒤) 녹음과 지금 녹음 — 새로 생긴 소리 대역을 찾아요
 *  - 지점 비교: 같은 마이크를 A 지점·B 지점에 대 보고 어느 쪽이 더 큰지(가까운지)
 * 띠(1/3 옥타브)별 크기를 전체 크기로 나눠(정규화) 녹음 음량·거리 차이를 지우고 모양만 비교해요.
 */
data class SoundProfile(
    val label: String, val at: Long, val input: String, val sampleRate: Int,
    val levelDb: Double, val bandsHz: List<Double>, val bandsDb: List<Double>,
    val rpm: Double? = null, val speedKmh: Double? = null,
    /** 한 사이클에 한 번 튀는 딱딱 소리의 크기(dBFS). 그런 소리가 없으면 null · 끼익 같은 높은 소리의 크기 */
    val tickDb: Double? = null, val highDb: Double? = null,
    /** 녹음한 차(차량 기록의 아이디). 차를 안 고르고 녹음했으면 비어 있어요 */
    val car: String = "",
) {
    fun toMap(): Map<String, Any?> = mapOf("label" to label, "at" to at, "input" to input, "sampleRate" to sampleRate, "levelDb" to levelDb,
        "bandsHz" to bandsHz, "bandsDb" to bandsDb, "rpm" to rpm, "speedKmh" to speedKmh, "tickDb" to tickDb, "highDb" to highDb, "car" to car)

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun fromMap(m: Map<String, Any?>) = SoundProfile(m["label"] as? String ?: "", (m["at"] as? Number)?.toLong() ?: 0, m["input"] as? String ?: "",
            (m["sampleRate"] as? Number)?.toInt() ?: 48000, (m["levelDb"] as? Number)?.toDouble() ?: 0.0,
            (m["bandsHz"] as? List<Number>).orEmpty().map { it.toDouble() }, (m["bandsDb"] as? List<Number>).orEmpty().map { it.toDouble() },
            (m["rpm"] as? Number)?.toDouble(), (m["speedKmh"] as? Number)?.toDouble(), (m["tickDb"] as? Number)?.toDouble(), (m["highDb"] as? Number)?.toDouble(), m["car"] as? String ?: "")
    }
}

object SoundCompare {
    /** 1/3 옥타브 띠 중심(20 Hz ~ 16 kHz) */
    val CENTERS = (-17..12).map { 1000.0 * 2.0.pow(it / 3.0) }

    fun profile(x: FloatArray, sampleRate: Int, label: String, input: String, rpm: Double? = null, speedKmh: Double? = null, nfft: Int = 8192, cylinders: Int = 4, car: String = "", rpmAt: ((Double) -> Double?)? = null): SoundProfile {
        val spec = Dsp.spectrum(x, nfft)
        val bin = sampleRate.toDouble() / nfft
        val nyq = sampleRate / 2.0 * 0.9
        val centers = CENTERS.filter { it * 2.0.pow(1 / 6.0) < nyq }
        val bands = centers.map { c ->
            val lo = (c / 2.0.pow(1 / 6.0) / bin).toInt().coerceAtLeast(1); val hi = (c * 2.0.pow(1 / 6.0) / bin).toInt().coerceAtMost(spec.size - 1)
            val p = (lo..maxOf(lo, hi)).sumOf { 10.0.pow(spec[it] / 10) }
            10 * log10(p + 1e-20)
        }
        val total = 10 * log10(bands.sumOf { 10.0.pow(it / 10) } + 1e-20)
        return SoundProfile(label, System.currentTimeMillis(), input, sampleRate, round1(Dsp.rmsDbfs(x)), centers.map { round1(it) }, bands.map { round1(it - total) }, rpm, speedKmh,
            tickDb = tick(x, sampleRate, cylinders, rpmAt), highDb = round1(Dsp.rmsDbfs(x) + 10 * log10(bands.indices.filter { centers[it] in 1_200.0..11_000.0 }.sumOf { 10.0.pow((bands[it] - total) / 10) } + 1e-12)), car = car)
    }

    /** 딱딱 소리만의 크기: 그 대역의 평균 크기에 한 사이클로 겹쳤을 때 솟는 높이를 곱해요 */
    private fun tick(x: FloatArray, sr: Int, cylinders: Int, rpmAt: ((Double) -> Double?)?): Double? {
        val env = SoundScan.envelope(x, sr); val r = SoundScan.rhythm(env, cylinders, rpmAt = rpmAt)?.takeIf { it.score >= 6 && it.spike.high >= 1.5 && it.spike.next < it.spike.high * 0.6 } ?: return null
        return round1(20 * log10(r.spike.high * (env.bands[3]?.average() ?: return null) + 1e-12))
    }

    /**
     * 기준 대비 지금: 모양(정규화 띠) 차이. +6 dB 넘게 커진 띠 = 새로 생겼거나 커진 소리.
     * 다른 마이크·다른 회전수면 결과 믿음이 낮다고 알려 줘요.
     */
    fun compare(base: SoundProfile, now: SoundProfile): Map<String, Any?> {
        val common = base.bandsHz.indices.filter { i -> i < now.bandsHz.size && abs(base.bandsHz[i] - now.bandsHz[i]) < 1 }
        // 둘 다 아주 작은 띠(전체보다 45 dB 넘게 작은 것)는 잡음이라 빼요
        val diffs = common.filter { i -> maxOf(now.bandsDb[i], base.bandsDb[i]) > -45 }.map { i -> base.bandsHz[i] to round1(now.bandsDb[i] - base.bandsDb[i]) }
        val up = diffs.filter { it.second >= 6 }.sortedByDescending { it.second }
        val down = diffs.filter { it.second <= -6 }.sortedBy { it.second }
        val warnings = buildList {
            if (base.car.isNotEmpty() && now.car.isNotEmpty() && base.car != now.car) add("다른 차의 기준이에요. 이 차가 멀쩡할 때 녹음한 것과 견줘야 뜻이 있어요")
            if (base.input != now.input) add("다른 마이크로 녹음했어요 — 같은 마이크일 때만 정확해요")
            if (base.rpm != null && now.rpm != null && abs(base.rpm - now.rpm) > maxOf(150.0, base.rpm * 0.1)) add("회전수가 달라요(기준 ${base.rpm.roundToInt()} / 지금 ${now.rpm.roundToInt()} rpm) — 비슷한 회전수에서 다시 재면 더 정확해요")
            if (base.speedKmh != null && now.speedKmh != null && abs(base.speedKmh - now.speedKmh) > 10) add("차속이 달라요 — 하체 소리는 같은 속도에서 비교하세요")
        }
        return mapOf(
            "base" to base.label, "now" to now.label,
            "louderBands" to up.map { mapOf("hz" to it.first, "deltaDb" to it.second, "band" to bandName(it.first)) },
            "quieterBands" to down.map { mapOf("hz" to it.first, "deltaDb" to it.second, "band" to bandName(it.first)) },
            "overallLevelDeltaDb" to round1(now.levelDb - base.levelDb),
            "verdict" to when { up.isEmpty() -> "기준과 비슷해요 — 새로 생긴 소리 대역이 없어요"; else -> "기준보다 ${up.take(3).joinToString { bandName(it.first) + " +" + it.second + "dB" }} 커졌어요" },
            "warnings" to warnings)
    }

    /** 같은 마이크로 두 지점: 크기(dBFS)를 직접 비교해서 어디가 소리 나는 곳에 가까운지 */
    fun spots(a: SoundProfile, b: SoundProfile): Map<String, Any?> {
        // 엔진 전체 소리보다, 찾는 소리(딱딱 · 끼익)가 어디서 더 큰지를 먼저 봐요
        val tick = a.tickDb != null || b.tickDb != null; fun level(p: SoundProfile) = if (tick) p.tickDb ?: ((if (p === a) b.tickDb else a.tickDb)!! - 6) else p.levelDb
        val d = round1(level(b) - level(a))
        val focus = a.bandsHz.indices.filter { it < b.bandsDb.size }.maxByOrNull { abs((b.bandsDb[it] + b.levelDb) - (a.bandsDb[it] + a.levelDb)) }
        return mapOf("a" to a.label, "b" to b.label, "levelDeltaDb" to d,
            "closer" to when { d > 3 -> b.label; d < -3 -> a.label; else -> "비슷함" },
            "biggestBandHz" to focus?.let { a.bandsHz[it] }, "what" to if (tick) "딱딱 소리" else "소리", "highDeltaDb" to if (a.highDb != null && b.highDb != null) round1(b.highDb - a.highDb) else null,
            "note" to if (a.input != b.input) "다른 마이크라 크기 비교는 믿기 어려워요" else "같은 마이크로 3 dB 넘게 차이 나면 큰 쪽이 소리 나는 곳에 더 가까워요")
    }

    fun bandName(hz: Double) = when {
        hz < 60 -> "저음 울림(${hz.roundToInt()}Hz)"
        hz < 250 -> "웅웅(${hz.roundToInt()}Hz)"
        hz < 1000 -> "덜덜·윙(${hz.roundToInt()}Hz)"
        hz < 4000 -> "끼익·윙(${hz.roundToInt()}Hz)"
        else -> "쉬익·찌익(${hz.roundToInt()}Hz)"
    }
    private fun round1(v: Double) = Math.round(v * 10) / 10.0
}

/**
 * 폰·태블릿 가속도 센서로 진동 분석. 기기를 시트·핸들·차체에 올려 두고 재요.
 * 자이로가 없어도 돼요 — 가속도 센서만 써요. 센서 속도가 기기마다 달라(보통 100~500 Hz) 낮은 주파수(엔진·바퀴 차수) 위주예요.
 */
object Vibration {
    data class Sample(val tNs: Long, val x: Float, val y: Float, val z: Float)

    fun analyze(samples: List<Sample>, rpm: Double?, speedKmh: Double?, cylinders: Int, tireCircM: Double): Map<String, Any?> {
        if (samples.size < 64) throw IllegalArgumentException("센서 값이 너무 적어요(${samples.size}개)")
        val s = samples.sortedBy { it.tNs }
        val durS = (s.last().tNs - s.first().tNs) / 1e9
        val rate = ((s.size - 1) / durS).let { minOf(it, 500.0) }
        val fs = rate.roundToInt().coerceAtLeast(20)
        // 고르게 다시 뽑기(센서 간격은 들쭉날쭉) + 축별 평균(중력) 빼기
        val n = (durS * fs).toInt()
        val mx = s.map { it.x }.average(); val my = s.map { it.y }.average(); val mz = s.map { it.z }.average()
        val mag = FloatArray(n); var j = 0
        for (i in 0 until n) {
            val t = s.first().tNs + (i * 1e9 / fs).toLong()
            while (j < s.size - 2 && s[j + 1].tNs < t) j++
            val a = s[j]; val b = s[j + 1]; val f = ((t - a.tNs).toDouble() / (b.tNs - a.tNs).coerceAtLeast(1)).coerceIn(0.0, 1.0)
            val x = a.x + (b.x - a.x) * f - mx; val y = a.y + (b.y - a.y) * f - my; val z = a.z + (b.z - a.z) * f - mz
            mag[i] = kotlin.math.sqrt((x * x + y * y + z * z).toDouble()).toFloat()
        }
        val mean = mag.average().toFloat(); for (i in mag.indices) mag[i] -= mean
        var nfft = 256; while (nfft * 2 <= n && nfft < 4096) nfft *= 2
        val spec = Dsp.spectrum(mag, nfft)
        val peaks = Dsp.peaks(spec, fs, nfft, count = 6, minHz = 3.0, maxHz = fs / 2.0 * 0.9)
        val rmsG = kotlin.math.sqrt(mag.fold(0.0) { acc, v -> acc + v * v } / mag.size) / 9.80665
        return mapOf(
            "sensorRateHz" to fs, "maxHz" to fs / 2, "seconds" to Math.round(durS * 10) / 10.0, "rmsG" to Math.round(rmsG * 10000) / 10000.0,
            "rpm" to rpm?.roundToInt(), "speedKmh" to speedKmh?.roundToInt(),
            "peaks" to peaks.map { p -> mapOf("hz" to Math.round(p.hz * 10) / 10.0, "prominenceDb" to Math.round(p.prominence * 10) / 10.0,
                "match" to NvhAnalyzer.label(p.hz, rpm, speedKmh, cylinders, tireCircM, 0.8)) },
            "note" to "센서가 초당 ${fs}번 재서 ${fs / 2}Hz 까지만 봐요. 엔진·바퀴 떨림(대략 5~200Hz) 확인용이에요. 기기를 단단히 붙여 두세요(손에 들면 손 떨림이 섞여요).")
    }
}
