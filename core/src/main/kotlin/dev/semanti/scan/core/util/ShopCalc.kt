package dev.semanti.scan.core.util

import kotlin.math.PI

/** 정비 계산기(지스캔 유틸리티): 옴의 법칙, 병렬 저항, 주파수·주기, 퍼센트, 타이어 1회전 거리 */
object ShopCalc {
    /** V·I·R 중 두 개를 주면 나머지 하나와 전력(W) */
    fun ohm(v: Double?, i: Double?, r: Double?): Map<String, Double> {
        val (vv, ii, rr) = when {
            v != null && i != null -> Triple(v, i, if (i == 0.0) Double.POSITIVE_INFINITY else v / i)
            v != null && r != null -> Triple(v, if (r == 0.0) Double.POSITIVE_INFINITY else v / r, r)
            i != null && r != null -> Triple(i * r, i, r)
            else -> throw IllegalArgumentException("전압·전류·저항 중 두 개를 넣어 주세요")
        }
        return mapOf("V" to vv, "A" to ii, "Ω" to rr, "W" to vv * ii)
    }
    fun parallel(rs: List<Double>): Double { require(rs.isNotEmpty() && rs.all { it > 0 }) { "0보다 큰 저항을 넣어 주세요" }; return 1 / rs.sumOf { 1 / it } }
    fun series(rs: List<Double>) = rs.sum()
    fun periodMs(hz: Double) = 1000 / hz
    fun freqHz(periodMs: Double) = 1000 / periodMs
    /** 듀티(%) = 켜진 시간 / 주기 */
    fun duty(onMs: Double, periodMs: Double) = onMs / periodMs * 100
    fun percent(part: Double, whole: Double) = part / whole * 100
    fun change(from: Double, to: Double) = (to - from) / from * 100

    data class Tire(val widthMm: Int, val aspect: Int, val rimIn: Double, val diameterMm: Double, val circumferenceM: Double, val revPerKm: Double)
    /** "225/45R17", "225/45 ZR17", "205/55R16 91V" 같은 표기 */
    fun tire(size: String): Tire {
        val m = Regex("(\\d{3})\\s*/\\s*(\\d{2})\\s*[A-Z]*\\s*R?\\s*(\\d{2}(?:\\.\\d)?)", RegexOption.IGNORE_CASE).find(size.uppercase())
            ?: throw IllegalArgumentException("타이어 규격을 알아보지 못했어요(예: 225/45R17)")
        val w = m.groupValues[1].toInt(); val a = m.groupValues[2].toInt(); val rim = m.groupValues[3].toDouble()
        val d = rim * 25.4 + 2 * w * a / 100.0
        val c = d * PI / 1000
        return Tire(w, a, rim, Math.round(d * 10) / 10.0, Math.round(c * 10000) / 10000.0, Math.round(1000 / c * 10) / 10.0)
    }
}
