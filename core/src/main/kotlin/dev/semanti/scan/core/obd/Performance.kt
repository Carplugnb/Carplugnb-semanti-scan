package dev.semanti.scan.core.obd

/**
 * 성능 측정(차속 PID 기준): 구간 가속(0→100 등), 400m, 제동(100→0), 출력 추정.
 * OBD 차속은 초당 몇 번만 들어오고 1km/h 단위라, 두 점 사이를 이어서(보간) 통과 시각을 계산해요.
 * 출력은 질량×가속도×속도에서 구한 바퀴 기준 대략값이에요(공기·구름 저항 간단 보정).
 */
object Performance {
    data class S(val tMs: Long, val kmh: Double)

    private fun cross(a: S, b: S, target: Double): Double = a.tMs + (b.tMs - a.tMs) * ((target - a.kmh) / (b.kmh - a.kmh).let { if (it == 0.0) 1e-9 else it })

    /** from→to 가속 시간(초). from=0 이면 출발 순간부터. 못 찾으면 null */
    fun accel(s: List<S>, from: Double, to: Double): Double? {
        var startT: Double? = null
        for (k in 1 until s.size) {
            val a = s[k - 1]; val b = s[k]
            if (startT == null) {
                if (from == 0.0) { if (a.kmh < 0.5 && b.kmh >= 0.5) startT = a.tMs.toDouble() + 0.0 }
                else if (a.kmh < from && b.kmh >= from) startT = cross(a, b, from)
            } else {
                if (b.kmh < a.kmh - 3) startT = null   // 감속하면 무효
                else if (a.kmh < to && b.kmh >= to) return (cross(a, b, to) - startT) / 1000
            }
        }
        return null
    }

    /** 출발부터 distM 미터 통과 시간(초)과 그때 속도 */
    fun distance(s: List<S>, distM: Double): Pair<Double, Double>? {
        val i0 = (1 until s.size).firstOrNull { s[it - 1].kmh < 0.5 && s[it].kmh >= 0.5 } ?: return null
        var d = 0.0
        for (k in i0 until s.size) {
            val a = s[k - 1]; val b = s[k]
            val dt = (b.tMs - a.tMs) / 1000.0
            val step = (a.kmh + b.kmh) / 2 / 3.6 * dt
            if (d + step >= distM) { val f = (distM - d) / step; return ((a.tMs + (b.tMs - a.tMs) * f) - s[i0 - 1].tMs) / 1000 to (a.kmh + (b.kmh - a.kmh) * f) }
            d += step
        }
        return null
    }

    /** from km/h 에서 정지까지 시간(초)·거리(m) */
    fun braking(s: List<S>, from: Double): Pair<Double, Double>? {
        for (k in 1 until s.size) {
            if (!(s[k - 1].kmh >= from && s[k].kmh < from)) continue
            val t0 = cross(s[k - 1], s[k], from)
            var d = 0.0; var prevT = t0; var prevV = from
            for (j in k until s.size) {
                val dt = (s[j].tMs - prevT) / 1000.0
                d += (prevV + s[j].kmh) / 2 / 3.6 * dt; prevT = s[j].tMs.toDouble(); prevV = s[j].kmh
                if (s[j].kmh < 0.5) return (s[j].tMs - t0) / 1000 to d
                if (s[j].kmh > prevV + 3) break
            }
        }
        return null
    }

    /** 가속 구간에서 최대 출력 추정(kW, 바퀴 기준) — 질량 kg */
    fun peakPowerKw(s: List<S>, massKg: Double): Double? {
        var best: Double? = null
        for (k in 2 until s.size) {
            val a = s[k - 2]; val b = s[k]
            val dt = (b.tMs - a.tMs) / 1000.0; if (dt <= 0.2) continue
            val v = s[k - 1].kmh / 3.6; val acc = (b.kmh - a.kmh) / 3.6 / dt
            if (acc <= 0 || v < 5) continue
            val p = (massKg * acc + 0.5 * 1.2 * 0.7 * v * v + 0.012 * massKg * 9.81) * v / 1000
            if (best == null || p > best) best = p
        }
        return best
    }
}
