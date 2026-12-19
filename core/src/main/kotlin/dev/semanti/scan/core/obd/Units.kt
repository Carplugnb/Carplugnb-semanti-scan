package dev.semanti.scan.core.obd

/** 센서데이터 단위 바꾸기(지스캔 '단위변경'). 원래 단위 → 바꿀 수 있는 단위들 */
object Units {
    val ALTERNATIVES: Map<String, List<String>> = mapOf(
        "°C" to listOf("°F"), "km/h" to listOf("mph"), "kPa" to listOf("psi", "bar", "mmHg", "inHg"), "g/s" to listOf("kg/h", "lb/min"),
        "L/h" to listOf("gal/h"), "km" to listOf("mile"), "V" to listOf("mV"), "Nm" to listOf("lb·ft"), "Pa" to listOf("inH2O"),
    )
    fun options(unit: String) = listOf(unit) + ALTERNATIVES[unit].orEmpty()
    fun convert(v: Double, from: String, to: String): Double = if (from == to) v else when (from to to) {
        "°C" to "°F" -> v * 9 / 5 + 32
        "km/h" to "mph" -> v / 1.609344
        "kPa" to "psi" -> v * 0.1450377
        "kPa" to "bar" -> v / 100
        "kPa" to "mmHg" -> v * 7.500617
        "kPa" to "inHg" -> v * 0.2952998
        "g/s" to "kg/h" -> v * 3.6
        "g/s" to "lb/min" -> v * 0.1322774
        "L/h" to "gal/h" -> v / 3.785412
        "km" to "mile" -> v / 1.609344
        "V" to "mV" -> v * 1000
        "Nm" to "lb·ft" -> v * 0.7375621
        "Pa" to "inH2O" -> v / 249.0889
        else -> v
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
