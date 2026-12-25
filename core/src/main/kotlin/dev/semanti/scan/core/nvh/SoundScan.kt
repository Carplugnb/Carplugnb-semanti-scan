package dev.semanti.scan.core.nvh

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * 소리에서 판정에 쓸 숫자를 뽑아요. 무슨 고장 같은지는 [SoundVerdict] 가 정해요.
 *  - 박자([rhythm]): 엔진이 두 바퀴 도는 동안(한 사이클) 소리가 몇 번 커지는지. 밸브와 한 기통은 한 번, 크랭크는 두 번, 폭발은 기통 수만큼이에요
 *  - 음([tone]): 끼익처럼 한 음으로 튀는지, 낮은 소리에 견줘 높은 소리가 얼마나 큰지
 *  - 따라 도는지([follow]): 회전수를 올릴 때 음이 같이 높아지는지
 */
object SoundScan {
    /** 소리를 나눠 듣는 대역(Hz). 낮은 둘은 폭발과 떨림, 높은 둘은 쇠가 부딪는 딱 소리가 잘 들려요 */
    val BANDS = listOf(80.0 to 300.0, 300.0 to 1_000.0, 1_000.0 to 3_000.0, 3_000.0 to 7_000.0, 7_000.0 to 14_000.0)

    // ─────────── 대역별 세기 흐름 ───────────
    private class Biquad(high: Boolean, hz: Double, q: Double, sr: Int) {
        private val b0: Double; private val b1: Double; private val b2: Double; private val a1: Double; private val a2: Double
        private var z1 = 0.0; private var z2 = 0.0
        init {
            val k = tan(PI * hz / sr); val n = 1 / (1 + k / q + k * k)
            if (high) { b0 = n; b1 = -2 * n } else { b0 = k * k * n; b1 = 2 * b0 }
            b2 = b0; a1 = 2 * (k * k - 1) * n; a2 = (1 - k / q + k * k) * n
        }
        fun step(x: Double): Double { val y = b0 * x + z1; z1 = b1 * x - a1 * y + z2; z2 = b2 * x - a2 * y; return y }
    }

    /** @property rate 초당 몇 칸인지 · @property bands 대역마다의 세기(실효값). 이 마이크가 못 듣는 대역은 null */
    class Envelope(val rate: Double, val bands: List<DoubleArray?>)

    fun envelope(x: FloatArray, sr: Int): Envelope {
        val hop = (sr / 1000.0).roundToInt(); val n = x.size / hop
        return Envelope(sr.toDouble() / hop, BANDS.map { (lo, hi) ->
            if (lo > sr * 0.4) null else {
                val top = min(hi, sr * 0.45)
                val f = listOf(Biquad(true, lo, 0.5412, sr), Biquad(true, lo, 1.3066, sr), Biquad(false, top, 0.5412, sr), Biquad(false, top, 1.3066, sr))
                DoubleArray(n) { i -> var s = 0.0; for (j in 0 until hop) { var v = x[i * hop + j].toDouble(); for (b in f) v = b.step(v); s += v * v }; sqrt(s / hop) }
            }
        })
    }
    /** 가까이 가거나 멀어져서 전체가 커지고 작아지는 것을 지우고, 박자만 남겨요 */
    private fun beatOf(e: DoubleArray, rate: Double): DoubleArray {
        val h = (rate / 4).toInt(); val c = DoubleArray(e.size + 1); for (i in e.indices) c[i + 1] = c[i] + e[i]
        return DoubleArray(e.size) { i -> val a = max(0, i - h); val b = min(e.size, i + h + 1); (e[i] / ((c[b] - c[a]) / (b - a) + 1e-12) - 1).coerceIn(-3.0, 6.0) }
    }

    // ─────────── 박자 ───────────
    /**
     * @property rpm 박자에서 찾은 회전수 · @property byEar 차에서 읽은 회전수 없이 소리로만 찾았는지 · @property score 박자가 얼마나 뚜렷한지
     * @property one 한 사이클에 한 번 커지는 세기(대역마다, 평균 소리에 견준 비율) · @property two 두 번(크랭크 한 바퀴에 한 번) · @property fire 기통 수만큼(폭발)
     * @property spike 한 사이클로 겹쳤을 때 가장 높이 솟은 곳 · @property other 기통 수 말고 고르게 치는 횟수. 3기통을 4기통으로 넣었거나 고압 연료펌프 소리일 때 나와요 · @property wave 한 사이클(크랭크 720도) 동안의 세기. 그림으로 보여 줘요 · @property hits 그 안에서 또렷이 솟는 횟수
     */
    class Rhythm(val rpm: Double, val byEar: Boolean, val score: Double, val one: List<Double>, val two: List<Double>, val fire: List<Double>, val spike: Spike, val wave: List<Double>, val hits: Int, val other: Int? = null)

    private const val PER = 64            // 한 사이클을 나눈 칸
    private const val FFT = 4096
    private const val STEP = FFT / PER    // 한 사이클에 한 번(1차)이 주파수 칸으로 몇 번째인지
    private const val LINES = 12

    /** 각도에 맞춰 다시 뽑기: 사이클마다 PER 칸. ang(칸) = 그때까지 돈 사이클 수 */
    private fun byAngle(z: DoubleArray, ang: DoubleArray, from: Double, count: Int): DoubleArray {
        var j = ang.binarySearch(from).let { if (it < 0) -it - 2 else it }.coerceIn(0, ang.size - 2)
        return DoubleArray(count) { i -> val t = from + i.toDouble() / PER
            while (j < ang.size - 2 && ang[j + 1] < t) j++
            val f = ((t - ang[j]) / (ang[j + 1] - ang[j]).coerceAtLeast(1e-9)).coerceIn(0.0, 1.0); z[j] + (z[j + 1] - z[j]) * f }
    }
    private fun lineSpectrum(s: DoubleArray): DoubleArray {
        val re = DoubleArray(FFT); val im = DoubleArray(FFT); var sum = 0.0
        for (i in s.indices) { val w = 0.5 - 0.5 * cos(2 * PI * i / (s.size - 1)); re[i] = s[i] * w; sum += w }
        Dsp.fft(re, im); return DoubleArray(FFT / 2) { 2 * sqrt(re[it] * re[it] + im[it] * im[it]) / sum }
    }
    private fun at(sp: DoubleArray, k: Double): Double { val c = (k * STEP).roundToInt().coerceIn(1, sp.size - 2); return maxOf(sp[c - 1], sp[c], sp[c + 1]) }
    /** 박자와 상관없는 자리의 크기(잡음). 이보다 뚜렷이 커야 박자로 봐요 */
    private fun floorOf(sp: DoubleArray, k: Int, s: Double): Double {
        val v = ArrayList<Double>(); for (o in max(1, k - 1)..k + 1) for (d in listOf(0.3, 0.4, 0.5, 0.6, 0.7)) v += sp[((o - 1 + d) * s * STEP).roundToInt().coerceIn(1, sp.size - 1)]
        v.sort(); return v[v.size / 2].coerceAtLeast(1e-6)
    }
    /**
     * 한 사이클을 s 배로 봤을 때 박자가 얼마나 맞는지. 사이클마다 한 번 나는 소리는 1·2·3…차가 다 있고, 고른 폭발은 기통 수의 배수만 있어요.
     * 3·6·9차만 있는 것처럼 이가 빠진 모양은 사이클을 잘못 잡은 것이라 점수를 깎아요.
     */
    private fun comb(sps: List<DoubleArray>, s: Double, cyl: Int): Double {
        val g = DoubleArray(LINES + 1); for (sp in sps) for (k in 1..LINES) g[k] += ln(max(at(sp, k * s) / (floorOf(sp, k, s) * 2.5), 1.0))
        return max(g.sum() * (1..6).count { g[it] > 0.1 } / 6, (cyl..LINES step cyl).sumOf { g[it] })
    }

    /** @param rpmAt 녹음 시작부터 잰 때(ms)의 회전수. 모르면 null 을 넘기고, 그러면 공회전이라고 보고 소리에서 찾아요 · @param slack 읽은 회전수가 얼마나 틀릴 수 있는지(비율) */
    fun rhythm(env: Envelope, cylinders: Int, slack: Double = 0.05, rpmAt: ((Double) -> Double?)? = null): Rhythm? {
        val cyl = cylinders.coerceIn(2, 12); val n = env.bands.firstNotNullOf { it }.size; if (n < env.rate * 1.8) return null
        val zs = env.bands.map { it?.let { e -> beatOf(e, env.rate) } }; val use = (1..3).mapNotNull { zs[it] }
        val known = rpmAt != null && (0..10).all { (rpmAt(it / 10.0 * n / env.rate * 1000) ?: 0.0) > 350 }
        // 돈 각도: 회전수를 알면 쌓아서, 모르면 먼저 찾아요
        val ang = DoubleArray(n); var per = 0.0
        if (known) for (i in 1 until n) ang[i] = ang[i - 1] + rpmAt!!(i / env.rate * 1000)!! / 120 / env.rate
        else {
            // 7Hz(840rpm)를 1차로 놓고 배율을 바꿔 가며 가장 잘 맞는 자리를 찾아요
            for (i in 0 until n) ang[i] = i / env.rate * 7.0
            val len = min((ang[n - 1] * PER).toInt(), FFT); val sps = use.map { lineSpectrum(byAngle(it, ang, 0.0, len)) }
            var best = 0.0; var s = 0.60; while (s <= 1.38) { val g = comb(sps, s, cyl) * (1 - 0.75 * abs(ln(s * 840 / 780))); if (g > best) { best = g; per = s }; s += 0.002 }
            if (best <= 0) return null
            for (i in 0 until n) ang[i] *= per
        }
        // 회전수는 조금씩 흔들려요. 12사이클씩 겹쳐 가며 그때그때 맞춰 보고 모아요
        val total = ang[n - 1]; val span = min(12.0, floor2(total)); if (span < 8) return null
        val cut = (span * PER).toInt(); val p = List(BANDS.size) { DoubleArray(LINES + 1) }; var score = 0.0; var w = 0; var rate = 0.0
        val waves = List(BANDS.size) { DoubleArray(PER) }; var from = 0.0
        while (from + span <= total + 1e-6) {
            val cuts = zs.map { it?.let { z -> byAngle(z, ang, from, cut) } }; val sps = cuts.map { it?.let(::lineSpectrum) }; val main = (1..3).mapNotNull { sps[it] }
            val r = if (known) slack else 0.015; var best = -1.0; var s0 = 1.0; var s = 1 - r; while (s <= 1 + r) { val g = comb(main, s, cyl); if (g > best) { best = g; s0 = s }; s += 0.001 }
            sps.forEachIndexed { b, sp -> if (sp != null) for (k in 1..LINES) { val f = floorOf(sp, k, s0); p[b][k] += at(sp, k * s0).pow(2) - 2.2 * f * f } }
            fold(cuts, s0, waves); score += best; rate += s0; w++; from += span / 2
        }
        // 진짜로 한 번씩 나면 가장 낮은 차수도 있어야 해요. 3차만 센 것은 한 사이클에 세 번이에요
        fun mean(b: Int, ks: List<Int>) = if (ks.isEmpty()) 0.0 else min(ks.sumOf { p[b][it] } / ks.size, p[b][ks[0]] * 2) / w
        // 폭발 말고도 고르게 치는 것이 있어요(캠 하나에 산이 3~4개인 고압 연료펌프, 기통 수를 잘못 넣은 차). 그 배수만 뚜렷하면 한 번씩 나는 소리로 세지 않아요
        val sum = DoubleArray(LINES + 1) { k -> p[2][k] + p[3][k] + p[4][k] + p[1][k] }
        val other = (3..6).filter { m -> m != cyl && cyl % m != 0 }.firstOrNull { m -> val a = (m..LINES step m).filter { it % cyl != 0 }; val b = (1..LINES).filter { it % m != 0 && it % cyl != 0 }
            a.isNotEmpty() && a.sumOf { sum[it] } / a.size > 3 * max(1e-6, b.sumOf { sum[it] } / b.size) }
        val even = { k: Int -> k % cyl == 0 || other != null && k % other == 0 }
        val upTo = min(LINES, 2 * cyl); val fk = (1..upTo).filter(even); val ek = (1..upTo).filter { it % 2 == 0 && !even(it) }; val ok = (1..upTo).filter { it % 2 == 1 && !even(it) }
        val one = BANDS.indices.map { sqrt(max(0.0, mean(it, ok))) }; val two = BANDS.indices.map { sqrt(max(0.0, mean(it, ek) - max(0.0, mean(it, ok)))) }
        val fire = BANDS.indices.map { sqrt(max(0.0, mean(it, fk) - max(0.0, max(mean(it, ek), mean(it, ok))))) }
        val rpm = (0 until n).let { total / (n / env.rate) * 120 } * rate / w
        waves.forEach { v -> for (i in v.indices) v[i] /= w.toDouble() }
        // 짧고 날카로운 소리는 차수마다의 세기는 작아도, 겹쳐 놓으면 한 자리에서 높이 솟아요
        val spikes = waves.map(::spikeOf); val best = (3..4).maxBy { spikes[it].high }
        val shown = DoubleArray(PER) { i -> waves[3][i] + waves[4][i] }; val top = shown.max()
        val hits = shown.indices.count { i -> shown[i] > top * 0.5 && (-3..3).all { d -> shown[i] >= shown[(i + d + PER) % PER] } }
        return Rhythm(rpm, !known, score / w, one, two, fire, spikes[best], shown.toList(), hits, other)
    }
    /** @property high 가장 높이 솟은 곳(평균 소리의 몇 배) · @property across 그 반대쪽(크랭크로 한 바퀴 뒤)의 높이 · @property next 나머지 자리에서 가장 높은 곳 */
    class Spike(val high: Double, val across: Double, val next: Double)
    private fun spikeOf(v: DoubleArray): Spike {
        val mid = v.sorted()[PER / 2]; val i = v.indices.maxBy { v[it] }; val far = (i + PER / 2) % PER
        fun near(a: Int, b: Int) = minOf((a - b + PER) % PER, (b - a + PER) % PER)
        return Spike(v[i] - mid, (-2..2).maxOf { v[(far + it + PER) % PER] } - mid, v.indices.filter { near(it, i) > PER / 10 && near(it, far) > PER / 16 }.maxOf { v[it] } - mid)
    }
    private fun floor2(v: Double) = kotlin.math.floor(v / 2) * 2
    /** 사이클마다 겹쳐서 한 사이클 모양을 만들어요. 조각마다 시작하는 때가 달라서, 지금까지 모은 모양과 가장 잘 맞게 돌려 더해요 */
    private fun fold(cuts: List<DoubleArray?>, s: Double, into: List<DoubleArray>) {
        val now = cuts.map { c -> val v = DoubleArray(PER); val cnt = IntArray(PER)
            c?.forEachIndexed { i, x -> val k = ((i.toDouble() / PER * s).let { it - kotlin.math.floor(it) } * PER).toInt().coerceIn(0, PER - 1); v[k] += x; cnt[k]++ }
            for (k in v.indices) if (cnt[k] > 0) v[k] /= cnt[k].toDouble(); v }
        val turn = if (into.all { v -> v.all { it == 0.0 } }) 0 else (0 until PER).maxBy { t -> (2..4).sumOf { b -> (0 until PER).sumOf { into[b][it] * now[b][(it + t) % PER] } } }
        for (b in into.indices) for (k in 0 until PER) into[b][k] += now[b][(k + turn) % PER]
    }

    /**
     * 회전수를 모를 때 쓰는, 일정하게 되풀이되는 딱딱 소리. 엔진 박자가 말소리나 바람에 묻혀도 4초만 또렷하면 찾아요.
     * @property hz 1초에 몇 번 · @property same 얼마나 똑같이 되풀이되는지(0~1) · @property spike 한 번 되풀이되는 동안의 모양
     */
    class Pulse(val hz: Double, val same: Double, val spike: Spike)

    fun pulse(env: Envelope): Pulse? {
        val win = (env.rate * 4).toInt(); var best: Pulse? = null
        for (b in 2..4) { val z = beatOf(env.bands[b] ?: continue, env.rate); if (z.size < win) continue
            var at = 0
            while (at + win <= z.size) {
                val m = (at until at + win).sumOf { z[it] } / win; val c = DoubleArray(win) { z[at + it] - m }; val zero = c.sumOf { it * it } + 1e-9
                val lo = (env.rate / 45).toInt(); val hi = (env.rate / 3).toInt(); val ac = DoubleArray(hi + 2) { l -> if (l < lo - 1) 0.0 else { var t = 0.0; for (i in 0 until win - l) t += c[i] * c[i + l]; t / zero * win / (win - l) } }
                val tops = (lo..hi).filter { ac[it] > ac[it - 1] && ac[it] >= ac[it + 1] }; val top = tops.maxOfOrNull { ac[it] } ?: 0.0
                // 두 번, 세 번 되풀이된 자리도 똑같이 높아요. 그중 가장 짧은 것이 진짜 박자예요
                val lag = tops.firstOrNull { ac[it] > top * 0.8 }
                if (lag != null && top > 0.3 && env.rate / lag < 20) {
                    var per = 0.0; var sp: Spike? = null; var t = lag * 0.98
                    while (t <= lag * 1.02) { val v = DoubleArray(PER); val n = IntArray(PER); for (i in 0 until win) { val k = ((i / t % 1.0) * PER).toInt().coerceAtMost(PER - 1); v[k] += c[i]; n[k]++ }; for (k in v.indices) if (n[k] > 0) v[k] /= n[k].toDouble()
                        val q = spikeOf(v); if (sp == null || q.high > sp.high) { sp = q; per = t }; t += lag * 0.001 }
                    if (sp != null && (best == null || sp.high - sp.next > best.spike.high - best.spike.next)) best = Pulse(env.rate / per, top, sp)
                }
                at += win / 4
            }
        }
        return best
    }

    // ─────────── 음 ───────────
    /**
     * @property highOverLow 높은 소리(1.2~11kHz)가 낮은 소리(120Hz~1.2kHz)보다 몇 dB 큰지 · @property tonal 높은 소리 가운데 한 음으로 튀는 몫(0~1)
     * @property peakHz 가장 튀는 음 · @property peakDb 그 음이 둘레보다 몇 dB 큰지 · @property moment 짧은 순간마다 가장 튀는 음의 세기(가운뎃값, dB). 끼익끼익 끊기는 소리도 잡혀요
     * @property momentHz 그 음의 높이 · @property hiss 아주 높은 소리(5~12kHz)가 가운데 소리(300Hz~3kHz)보다 몇 dB 큰지
     */
    class Tone(val highOverLow: Double, val tonal: Double, val peakHz: Double, val peakDb: Double, val moment: Double, val momentHz: Double, val hiss: Double)

    private fun floorLine(d: DoubleArray, half: Int, lo: Int, hi: Int): DoubleArray {
        val out = DoubleArray(d.size); val step = max(1, half / 8); val buf = DoubleArray(2 * half + 1); var i = lo; var prev = 0.0; var first = true
        while (true) { val a = max(0, i - half); val b = min(d.size - 1, i + half); for (j in a..b) buf[j - a] = d[j]; java.util.Arrays.sort(buf, 0, b - a + 1); val m = buf[(b - a + 1) / 2]
            if (first) { out[i] = m; first = false } else for (j in i - step..i) if (j in d.indices) out[j] = prev + (m - prev) * (j - (i - step)) / step
            prev = m; if (i >= hi) break; i += step }
        return out
    }
    fun tone(x: FloatArray, sr: Int): Tone {
        val n = if (sr > 24_000) 8192 else 4096; val d = Dsp.spectrum(x, n); val bin = sr.toDouble() / n; val top = min(11_000.0, sr * 0.42)
        fun sum(a: Double, b: Double) = ((a / bin).toInt()..(min(b, sr * 0.45) / bin).toInt()).sumOf { 10.0.pow(d[it] / 10) } + 1e-30
        val lo = (1200 / bin).toInt(); val hi = (top / bin).toInt(); val fl = floorLine(d, (350 / bin).toInt(), lo, hi)
        var pk = lo; var ton = 0.0; for (i in lo..hi) { val e = d[i] - fl[i]; if (e > d[pk] - fl[pk]) pk = i; if (e > 8) ton += 10.0.pow(d[i] / 10) }
        // 짧은 순간마다
        val m = if (sr > 24_000) 2048 else 1024; val mb = sr.toDouble() / m; val w = Dsp.hann(m); val a = (1200 / mb).toInt(); val b = (top / mb).toInt(); val step = max(m / 2, (x.size - m) / 240)
        val tops = ArrayList<Pair<Double, Int>>(); var at = 0
        while (at + m <= x.size) {
            val re = DoubleArray(m) { x[at + it] * w[it] }; val im = DoubleArray(m); Dsp.fft(re, im); val s = DoubleArray(m / 2) { 10 * log10(re[it] * re[it] + im[it] * im[it] + 1e-20) }
            val f = floorLine(s, 20, a, b); val k = (a..b).maxBy { s[it] - f[it] }; tops += (s[k] - f[k]) to k; at += step
        }
        tops.sortBy { it.first }; val strong = tops.takeLast(max(1, tops.size / 3)).map { it.second }.sorted()
        return Tone(10 * log10(sum(1200.0, top) / sum(120.0, 1200.0)), ton / sum(1200.0, top), pk * bin, d[pk] - fl[pk], tops.getOrNull(tops.size / 2)?.first ?: 0.0, (strong.getOrNull(strong.size / 2) ?: 0) * mb,
            10 * log10(sum(5_000.0, 12_000.0) / sum(300.0, 3_000.0)))
    }

    // ─────────── 회전수를 따라 도는지 ───────────
    /** @property slope 1 이면 회전수와 같이 높아지는 음, 0 이면 그대로인 음 · @property order 크랭크 한 바퀴에 몇 번인지 · @property hz 가운뎃값 */
    class Follow(val slope: Double, val order: Double, val hz: Double, val share: Double)

    /** 회전수(또는 차속)가 넉넉히 변하는 동안 가장 튀는 음이 같이 움직였는지. 뚜렷한 음이 없으면 null */
    fun follow(x: FloatArray, sr: Int, turnsAt: (Double) -> Double?): Follow? {
        val m = 4096; val w = Dsp.hann(m); val bin = sr.toDouble() / m; val a = (300 / bin).toInt(); val b = (min(9_000.0, sr * 0.42) / bin).toInt(); val step = max(m / 4, (x.size - m) / 200)
        val pts = ArrayList<Triple<Double, Double, Double>>(); var at = 0; var frames = 0
        while (at + m <= x.size) {
            val t = turnsAt((at + m / 2.0) / sr * 1000)
            if (t != null && t > 0) {
                val re = DoubleArray(m) { x[at + it] * w[it] }; val im = DoubleArray(m); Dsp.fft(re, im); val s = DoubleArray(m / 2) { 10 * log10(re[it] * re[it] + im[it] * im[it] + 1e-20) }
                val f = floorLine(s, 24, a, b); frames++; for (k in (a..b).sortedByDescending { s[it] - f[it] }.take(3)) if (s[k] - f[k] > 14) pts += Triple(ln(t), ln(k * bin), s[k] - f[k])
            }
            at += step
        }
        if (frames < 12 || pts.isEmpty()) return null
        val lo = pts.minOf { it.first }; val hi = pts.maxOf { it.first }; if (hi - lo < ln(1.35)) return null
        // 같이 높아지는 음은 ln(음) - ln(회전수) 가, 그대로인 음은 ln(음) 이 한자리에 모여요
        fun crowd(v: List<Double>): Pair<Double, Int> { val s = v.sorted(); var best = 0 to 0.0; var j = 0; for (i in s.indices) { while (s[i] - s[j] > 0.05) j++; if (i - j + 1 > best.first) best = (i - j + 1) to s[(i + j) / 2] }; return best.second to best.first }
        val (r, rn) = crowd(pts.map { it.second - it.first }); val (h, hn) = crowd(pts.map { it.second })
        val moving = rn > hn; val share = max(rn, hn).toDouble() / frames; if (share < 0.45 || abs(rn - hn) < frames * 0.15) return null
        val near = pts.filter { abs((if (moving) it.second - it.first - r else it.second - h)) <= 0.05 }
        return Follow(if (moving) 1.0 else 0.0, Math.E.pow(r), Math.E.pow(near.map { it.second }.average()), share)
    }

    // ─────────── 부딪는 소리 ───────────
    /** @property at 난 때(초) · @property over 앞뒤의 조용한 틈보다 몇 배 큰지 */
    class Knock(val at: Double, val over: Double)

    /** 둘레보다 훨씬 크게 '딱' 하고 끊기는 소리. 엔진이 도는 소리에 섞인 작은 딱딱거림은 세지 않아요 */
    fun knocks(env: Envelope): List<Knock> {
        val e = env.bands[2] ?: return emptyList(); val r = env.rate; val near = (0.025 * r).toInt(); val wide = (0.12 * r).toInt(); val out = ArrayList<Knock>()
        val quiet = e.copyOf().also { it.sort() }.let { it[it.size / 4] }.coerceAtLeast(1e-6)
        for (i in near until e.size - near) {
            if (e[i] < quiet * 8 || (i - near..i + near).any { e[it] > e[i] || it < i && e[it] == e[i] }) continue
            // 앞뒤로 조용해졌다가 솟아야 부딪는 소리예요. 크게 이어지는 소리(스타터 도는 소리)는 빼요
            val before = (max(0, i - wide)..i - near / 2).minOf { e[it] }; val after = (i + near / 2..min(e.size - 1, i + wide)).minOf { e[it] }
            val over = e[i] / max(before, after).coerceAtLeast(1e-9); if (over > 6) out += Knock(i / r, over)
        }
        return out
    }
    /**
     * 배터리가 약하면 스타터의 마그네틱 스위치가 붙었다 떨어지며 '따다다닥' 해요. 고르게 이어지는 딱 소리가 1초에 몇 번인지. 없으면 null.
     * 스타터가 힘겹게 도는 소리도 고르게 출렁이지만, 스위치 소리는 사이사이가 아주 조용해요.
     */
    fun chatter(hits: List<Knock>): Double? {
        var best: Pair<Int, Double>? = null; var i = 0
        while (i < hits.size - 1) {
            var j = i; var gap = hits[i + 1].at - hits[i].at
            while (j < hits.size - 1) { val g = hits[j + 1].at - hits[j].at; if (g !in 0.045..0.22 || g / gap !in 0.6..1.65) break; gap = g; j++ }
            if (j - i >= 5 && (best == null || j - i > best.first) && (i..j).map { hits[it].over }.sorted()[(j - i) / 2] > 18) best = (j - i) to (j - i) / (hits[j].at - hits[i].at)
            i = max(j, i + 1)
        }
        return best?.second
    }

    /** 사람이 읽을 수 있게 소수 자리를 줄여요 */
    internal fun r2(v: Double) = (v * 100).roundToInt() / 100.0
    internal fun r1(v: Double) = (v * 10).roundToInt() / 10.0
}
