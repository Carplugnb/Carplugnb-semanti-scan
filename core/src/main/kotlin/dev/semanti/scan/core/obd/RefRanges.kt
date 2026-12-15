package dev.semanti.scan.core.obd

/**
 * 실시간 데이터 기준값(일반 가솔린 · 시동 후 충분히 데운 공회전 기준, 자체 정리).
 * 정비지침서 기준값이 있으면 그걸 쓰고, 사용자가 "지금 값으로 기준 저장"한 값이 이걸 덮어써요.
 */
object RefRanges {
    data class Range(val min: Double, val max: Double, val note: String = "온간 공회전")
    val DEFAULT = mapOf(
        "rpm" to Range(600.0, 900.0), "coolant" to Range(80.0, 105.0), "stft1" to Range(-10.0, 10.0), "ltft1" to Range(-10.0, 10.0),
        "stft2" to Range(-10.0, 10.0), "ltft2" to Range(-10.0, 10.0), "map" to Range(20.0, 45.0), "ecu_voltage" to Range(13.2, 14.8, "시동 중"),
        "timing" to Range(0.0, 20.0), "load" to Range(15.0, 45.0), "iat" to Range(-20.0, 60.0, "외기 + 20℃ 이내"), "o2_b1s1" to Range(0.05, 0.95, "0.1↔0.9V 바쁘게 오감"),
        "throttle" to Range(0.0, 20.0), "fuel_pressure" to Range(250.0, 450.0, "포트 분사"), "baro" to Range(90.0, 105.0, "해발에 따라"),
    )
    fun status(v: Double, r: Range?): Int = when { r == null -> 0; v < r.min -> -1; v > r.max -> 1; else -> 0 }

    /** 지금 기록으로 기준 만들기(최소~최대에 여유 10%) */
    fun fromSamples(xs: List<Double>): Range? {
        if (xs.size < 5) return null
        val mn = xs.min(); val mx = xs.max(); val pad = maxOf((mx - mn) * 0.1, kotlin.math.abs(mx) * 0.02, 0.1)
        return Range(mn - pad, mx + pad, "저장한 기준")
    }
}
