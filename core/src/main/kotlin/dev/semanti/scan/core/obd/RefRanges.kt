package dev.semanti.scan.core.obd

/**
 * 실시간 데이터 기준값(시동 후 충분히 데운 공회전 기준, 자체 정리). DEFAULT 는 가솔린·LPG, 디젤·하이브리드·전기는 forKind 로 골라요.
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
    /** 디젤: 공회전에 진공이 없고(흡기 압력 ≈ 대기압) 연료 보정·점화 시기가 없어요. 레일 압력은 커먼레일 공회전 기준 */
    private val DIESEL = mapOf(
        "rpm" to Range(650.0, 950.0), "coolant" to Range(70.0, 105.0), "map" to Range(85.0, 125.0, "공회전(진공 없음)"), "ecu_voltage" to Range(13.2, 14.8, "시동 중"),
        "load" to Range(10.0, 50.0), "iat" to Range(-20.0, 60.0, "외기 + 20℃ 이내"), "frp" to Range(22_000.0, 45_000.0, "공회전 220~450 bar"), "baro" to Range(90.0, 105.0, "해발에 따라"),
    )
    /** 하이브리드: 엔진이 꺼졌다 켜졌다 해서 회전수·부하·흡기 압력은 기준을 두지 않아요 */
    private val HYBRID = DEFAULT - setOf("rpm", "load", "map", "timing", "throttle") + ("ecu_voltage" to Range(13.0, 14.8, "READY"))
    private val EV = mapOf("ecu_voltage" to Range(13.0, 14.8, "READY"), "baro" to Range(90.0, 105.0, "해발에 따라"))

    fun forKind(kind: EngineKind): Map<String, Range> = when (kind) {
        EngineKind.DIESEL -> DIESEL; EngineKind.HYBRID -> HYBRID; EngineKind.EV -> EV; else -> DEFAULT
    }
    /** 24V 상용차에서 달라지는 것: 전압은 두 배, 대형 디젤은 공회전이 낮고 공기 브레이크·오일 압력을 봐요. 공기압은 차마다 달라 넓게 잡았어요 */
    private val TRUCK = mapOf(
        "rpm" to Range(480.0, 850.0), "ecu_voltage" to Range(26.4, 29.6, "시동 중 · 24V 차"), "charge_v" to Range(26.4, 29.6, "시동 중 · 24V 차"),
        "air_supply" to Range(600.0, 1050.0, "공기를 다 채운 뒤"), "air_brake1" to Range(600.0, 1050.0, "공기를 다 채운 뒤"), "air_brake2" to Range(600.0, 1050.0, "공기를 다 채운 뒤"),
        "oil_press" to Range(100.0, 600.0, "온간 공회전"), "def_level" to Range(10.0, 100.0, "10% 아래면 보충"), "dpf_soot" to Range(0.0, 100.0, "100% 를 넘으면 재생 필요"),
    )
    /** 지금 연결된 차의 엔진 종류(와 24V 차인지)에 맞는 기준값 */
    val current: Map<String, Range> get() = forKind(EngineKind.current).let { if (dev.semanti.scan.core.heavy.Volts.truck) it - "frp" + TRUCK else it }

    fun status(v: Double, r: Range?): Int = when { r == null -> 0; v < r.min -> -1; v > r.max -> 1; else -> 0 }

    /** 지금 기록으로 기준 만들기(최소~최대에 여유 10%) */
    fun fromSamples(xs: List<Double>): Range? {
        if (xs.size < 5) return null
        val mn = xs.min(); val mx = xs.max(); val pad = maxOf((mx - mn) * 0.1, kotlin.math.abs(mx) * 0.02, 0.1)
        return Range(mn - pad, mx + pad, "저장한 기준")
    }
}
