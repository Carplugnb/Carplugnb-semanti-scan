package dev.semanti.scan.core.obd

/** 센서데이터 단위 바꾸기(지스캔 '단위변경')와 유틸리티 단위 변환. 같은 묶음 안에서는 어느 쪽으로든 바꿔요. */
object Units {
    /** 묶음마다 기준 단위 1 = 각 단위 얼마(온도만 따로 계산) */
    private val FAMILIES: List<Map<String, Double>> = listOf(
        linkedMapOf("°C" to 1.0, "°F" to 1.0),
        linkedMapOf("km/h" to 1.0, "mph" to 1 / 1.609344),
        linkedMapOf("kPa" to 1.0, "psi" to 0.1450377, "bar" to 0.01, "kgf/cm²" to 0.01019716, "mmHg" to 7.500617, "inHg" to 0.2952998),
        linkedMapOf("g/s" to 1.0, "kg/h" to 3.6, "lb/min" to 0.1322774),
        linkedMapOf("L/h" to 1.0, "gal/h" to 1 / 3.785412),
        linkedMapOf("km" to 1.0, "mile" to 1 / 1.609344),
        linkedMapOf("V" to 1.0, "mV" to 1000.0),
        linkedMapOf("Nm" to 1.0, "kgf·m" to 1 / 9.80665, "lb·ft" to 0.7375621),
        linkedMapOf("Pa" to 1.0, "inH2O" to 1 / 249.0889),
    )
    private fun family(u: String) = FAMILIES.firstOrNull { u in it }

    /** 센서 원래 단위 → 바꿀 수 있는 단위들 (첫 단위가 기준인 묶음만) */
    val ALTERNATIVES: Map<String, List<String>> = FAMILIES.associate { f -> f.keys.first() to f.keys.drop(1) }
    /** 유틸리티에서 고를 수 있는 모든 단위 */
    val ALL: List<String> = FAMILIES.flatMap { it.keys }
    fun options(unit: String) = family(unit)?.keys?.toList() ?: listOf(unit)
    fun convert(v: Double, from: String, to: String): Double {
        if (from == to) return v
        if (from == "°C" && to == "°F") return v * 9 / 5 + 32
        if (from == "°F" && to == "°C") return (v - 32) * 5 / 9
        val f = family(from) ?: return v
        val a = f[from] ?: return v; val b = f[to] ?: return v
        return v / a * b
    }
}

/**
 * 위글 테스트(지스캔 Wiggle Test): 항목마다 최소·최대 기준을 정하고, 벗어난 구간을 찾아요.
 * 배선을 흔들면서 값이 튀는지 볼 때 써요. holeRange = 벗어난 구간만 모아 보기.
 */
object Wiggle {
    data class Limit(val min: Double?, val max: Double?) {
        fun outside(v: Double) = (min != null && v < min) || (max != null && v > max)
    }
    data class Event(val start: Long, val end: Long, val peak: Double, val below: Boolean)

    fun events(points: List<Pair<Long, Double>>, limit: Limit): List<Event> {
        val out = mutableListOf<Event>()
        var start: Long? = null; var peak = 0.0; var below = false; var last = 0L
        for ((t, v) in points) {
            if (limit.outside(v)) {
                if (start == null) { start = t; peak = v; below = limit.min != null && v < limit.min }
                else if (if (below) v < peak else v > peak) peak = v
                last = t
            } else if (start != null) { out += Event(start, last, peak, below); start = null }
        }
        if (start != null) out += Event(start, last, peak, below)
        return out
    }
}
