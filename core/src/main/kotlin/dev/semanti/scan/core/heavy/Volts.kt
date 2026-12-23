package dev.semanti.scan.core.heavy

/**
 * 차 전원이 12V 인지 24V 인지. 배터리·충전 기준값이 모두 이걸 따라가요.
 * 대형 트럭·버스는 12V 배터리 두 개를 직렬로 이은 24V 라서, 승용차 기준(13.5~14.8V)으로 보면 멀쩡한 차가 '과충전'으로 나와요.
 */
object Volts {
    /** 고른 차가 24V 상용차인지(앱이 차를 바꿀 때 알려 줘요) */
    @Volatile var truck = false

    /** 이 전압이 24V 계통인지. 18V 를 넘는 12V 차는 없어요 */
    fun is24(v: Double) = v > 18.0
    /** 기준값에 곱할 배수 */
    fun k(v: Double? = null): Double = if (v != null && is24(v) || v == null && truck) 2.0 else 1.0

    /**
     * 24V 차인데 12V 대가 나오면 24V→12V 변환 젠더를 거친 전압이에요. 젠더가 만든 전압이라 배터리 상태를 말해 주지 않아요.
     */
    fun converted(v: Double?) = truck && v != null && v < 16.0

    /** 12V 기준으로 적은 값을 이 차 기준으로 */
    fun t(v12: Double, v: Double? = null): String = "%.1f".format(v12 * k(v))
    const val CONVERTED = "24V 차인데 12V 대로 나와요. 변환 젠더가 만든 전압이라 배터리·발전기 상태는 이 값으로 알 수 없어요"
}
