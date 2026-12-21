package dev.semanti.scan.core.obd

/**
 * 트립 컴퓨터: 차속·연료 사용량으로 순간/평균 연비, 거리, 시간, CO2.
 * 연료 사용량은 PID 5E(엔진 연료 소모율)가 있으면 그대로, 없으면 공기량(MAF)으로 계산해요(추정).
 */
class Trip(val fuel: Fuel = Fuel.GASOLINE) {
    enum class Fuel(val label: String, val afr: Double, val densityGl: Double, val co2KgL: Double) {
        GASOLINE("휘발유", 14.7, 745.0, 2.31), DIESEL("경유", 14.5, 832.0, 2.68), LPG("LPG", 15.5, 540.0, 1.61);
        /** 공기량(MAF)으로 연료량을 추정해도 되는지. 디젤은 공기를 남겨 태워서(희박 연소) 공기량으로는 연료량을 알 수 없어요 */
        val airEstimate: Boolean get() = this != DIESEL
        companion object {
            fun forKind(k: EngineKind): Fuel = when (k) { EngineKind.DIESEL -> DIESEL; EngineKind.LPG -> LPG; else -> GASOLINE }
        }
    }
    var distanceKm = 0.0; private set
    var fuelL = 0.0; private set
    var seconds = 0.0; private set
    var idleSeconds = 0.0; private set
    var instant: Double? = null; private set        // L/100km (움직일 때) — 서 있으면 null
    var instantLh: Double? = null; private set      // L/h
    private var lastT: Long? = null

    /** 연료 사용량(L/h) 추정 */
    fun litersPerHour(fuelRateLh: Double?, mafGs: Double?): Double? =
        fuelRateLh ?: mafGs?.takeIf { fuel.airEstimate }?.let { it * 3600 / (fuel.afr * fuel.densityGl) }

    fun add(tMs: Long, speedKmh: Double, fuelRateLh: Double?, mafGs: Double?) {
        val lh = litersPerHour(fuelRateLh, mafGs)
        instantLh = lh
        instant = if (lh != null && speedKmh > 3) lh / speedKmh * 100 else null
        val prev = lastT; lastT = tMs
        if (prev == null) return
        val dt = (tMs - prev) / 1000.0
        if (dt <= 0 || dt > 10) return
        seconds += dt
        distanceKm += speedKmh * dt / 3600
        if (lh != null) fuelL += lh * dt / 3600
        if (speedKmh < 1) idleSeconds += dt
    }

    val averageL100: Double? get() = if (distanceKm > 0.2 && fuelL > 0) fuelL / distanceKm * 100 else null
    val averageKmL: Double? get() = if (fuelL > 0.01) distanceKm / fuelL else null
    val co2Kg get() = fuelL * fuel.co2KgL
    fun reset() { distanceKm = 0.0; fuelL = 0.0; seconds = 0.0; idleSeconds = 0.0; lastT = null; instant = null }
}
