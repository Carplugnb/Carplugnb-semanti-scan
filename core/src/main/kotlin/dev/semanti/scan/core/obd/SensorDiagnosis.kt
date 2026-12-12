package dev.semanti.scan.core.obd

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 센서 데이터 진단: 몇 초 동안 모은 값을 일반적인 정상 범위와 비교해 판정해요.
 * 가솔린 승용 기준의 일반 규칙이라, 차종별 정비지침서 기준이 있으면 그쪽이 우선이에요.
 */
object SensorDiagnosis {
    enum class Level(val label: String) { OK("정상"), WARN("주의"), BAD("이상"), INFO("참고") }
    data class Finding(val item: String, val level: Level, val detail: String, val evidence: String) {
        fun toMap() = mapOf("item" to item, "level" to level.label, "detail" to detail, "evidence" to evidence)
    }

    /** 진단에 쓰는 PID 묶음 (Pids.ALL 의 key) */
    val KEYS = listOf("rpm", "speed", "coolant", "stft1", "ltft1", "stft2", "ltft2", "o2_b1s1", "o2_b1s2", "map", "maf", "load", "timing", "iat", "ambient", "ecu_voltage", "runtime", "throttle")

    fun analyze(series: Map<String, List<Double>>, seconds: Double, displacementL: Double? = null): List<Finding> {
        val out = mutableListOf<Finding>()
        fun s(k: String) = series[k].orEmpty()
        fun avg(k: String) = s(k).takeIf { it.isNotEmpty() }?.average()
        fun f1(v: Double) = "%.1f".format(v)
        val rpm = avg("rpm") ?: 0.0
        val running = rpm > 400
        val speed = avg("speed") ?: 0.0
        val idle = running && speed < 3 && (avg("throttle") ?: 0.0) < 20
        val coolant = avg("coolant")
        val warm = (coolant ?: 0.0) >= 75

        // 전압
        avg("ecu_voltage")?.let { v ->
            if (running) when {
                v < 13.2 -> out += Finding("충전 전압", Level.BAD, "시동 중인데 전압이 낮아요. 발전기·배선·벨트 점검", "${f1(v)} V (기준 13.5~14.8)")
                v > 15.0 -> out += Finding("충전 전압", Level.BAD, "과충전이에요. 발전기 레귤레이터 점검", "${f1(v)} V")
                else -> out += Finding("충전 전압", Level.OK, "충전 정상", "${f1(v)} V")
            } else when {
                v < 12.2 -> out += Finding("배터리 전압", Level.WARN, "시동 꺼진 상태 전압이 낮아요(방전·노화 의심)", "${f1(v)} V (기준 12.4 이상)")
                else -> out += Finding("배터리 전압", Level.OK, "시동 전 전압 정상", "${f1(v)} V")
            }
        }
        if (!running) {
            out += Finding("엔진 상태", Level.INFO, "시동이 꺼져 있어 연료 보정·산소센서·공회전 판정은 건너뛰었어요", "회전수 ${rpm.toInt()}")
            return out
        }

        // 냉각수
        coolant?.let { c ->
            val rt = avg("runtime") ?: 0.0
            when {
                c > 110 -> out += Finding("냉각수 온도", Level.BAD, "과열이에요. 냉각팬·냉각수량·서모스탯 점검", "${f1(c)} °C")
                c < 70 && rt > 900 -> out += Finding("냉각수 온도", Level.WARN, "15분 넘게 돌았는데 온도가 안 올라요(서모스탯 열림 고착 의심)", "${f1(c)} °C · 시동 후 ${(rt / 60).toInt()}분")
                c < 70 -> out += Finding("냉각수 온도", Level.INFO, "아직 예열 중이라 일부 판정이 부정확할 수 있어요", "${f1(c)} °C")
                else -> out += Finding("냉각수 온도", Level.OK, "정상 작동 온도", "${f1(c)} °C")
            }
        }

        // 연료 보정(뱅크별)
        for (b in 1..2) {
            val st = avg("stft$b"); val lt = avg("ltft$b")
            if (st == null && lt == null) continue
            val total = (st ?: 0.0) + (lt ?: 0.0)
            val ev = "단기 ${st?.let { f1(it) } ?: "-"}% · 장기 ${lt?.let { f1(it) } ?: "-"}% · 합 ${f1(total)}%"
            when {
                !warm -> out += Finding("연료 보정 B$b", Level.INFO, "예열 전이라 판정 보류", ev)
                total > 20 -> out += Finding("연료 보정 B$b", Level.BAD, "많이 희박해요. 흡기 누설·연료압 부족·MAF 오염 순서로 점검", ev)
                total > 10 -> out += Finding("연료 보정 B$b", Level.WARN, "희박 쪽으로 보정 중이에요. 공회전에서만 크면 진공 누설, 가속 때 크면 연료 공급 쪽", ev)
                total < -20 -> out += Finding("연료 보정 B$b", Level.BAD, "많이 농후해요. 인젝터 누설·연료압 과다·퍼지 밸브 고착 점검", ev)
                total < -10 -> out += Finding("연료 보정 B$b", Level.WARN, "농후 쪽으로 보정 중이에요", ev)
                else -> out += Finding("연료 보정 B$b", Level.OK, "보정 폭 정상(±10% 이내)", ev)
            }
        }

        // 앞 산소센서(협대역) 전환
        val o2f = s("o2_b1s1")
        if (o2f.size >= 8 && warm) {
            var cross = 0
            for (i in 1 until o2f.size) if ((o2f[i - 1] - 0.45) * (o2f[i] - 0.45) < 0) cross++
            val perTen = cross * 10.0 / seconds
            val mn = o2f.min(); val mx = o2f.max()
            when {
                mx - mn < 0.3 -> out += Finding("앞 산소센서", Level.WARN, "전압 변화가 거의 없어요(광대역 센서 차면 정상일 수 있음)", "${"%.2f".format(mn)}~${"%.2f".format(mx)} V")
                perTen < 3 -> out += Finding("앞 산소센서", Level.WARN, "전환이 느려요(센서 노화 의심). 샘플 속도가 느린 어댑터면 실제보다 적게 셀 수 있어요", "10초당 ${f1(perTen)}회 · ${"%.2f".format(mn)}~${"%.2f".format(mx)} V")
                else -> out += Finding("앞 산소센서", Level.OK, "정상적으로 농후·희박을 오가요", "10초당 ${f1(perTen)}회")
            }
            // 뒤 센서와 비교 → 촉매
            val o2r = s("o2_b1s2")
            if (o2r.size >= 8) {
                val ampF = mx - mn; val ampR = o2r.max() - o2r.min()
                if (ampF > 0.3) when {
                    ampR > ampF * 0.75 -> out += Finding("촉매 상태", Level.WARN, "뒤 산소센서가 앞 센서처럼 흔들려요(촉매 산소 저장 능력 저하 의심)", "앞 폭 ${"%.2f".format(ampF)} V · 뒤 폭 ${"%.2f".format(ampR)} V")
                    else -> out += Finding("촉매 상태", Level.OK, "뒤 산소센서가 안정적이에요", "앞 폭 ${"%.2f".format(ampF)} V · 뒤 폭 ${"%.2f".format(ampR)} V")
                }
            }
        }

        if (idle) {
            // 공회전 안정성
            s("rpm").takeIf { it.size >= 5 }?.let { r ->
                val m = r.average(); val sd = sqrt(r.sumOf { (it - m) * (it - m) } / r.size)
                when {
                    sd > 80 -> out += Finding("공회전 안정", Level.BAD, "회전수가 크게 흔들려요. 실화·흡기 누설·스로틀 오염 점검", "평균 ${m.toInt()} rpm · 흔들림 ±${sd.toInt()}")
                    sd > 40 -> out += Finding("공회전 안정", Level.WARN, "회전수가 조금 흔들려요", "평균 ${m.toInt()} rpm · 흔들림 ±${sd.toInt()}")
                    else -> out += Finding("공회전 안정", Level.OK, "안정적이에요", "평균 ${m.toInt()} rpm · 흔들림 ±${sd.toInt()}")
                }
            }
            avg("map")?.let { m ->
                when {
                    m > 50 -> out += Finding("공회전 흡기 압력", Level.WARN, "진공이 약해요(흡기 누설·밸브 타이밍·압축 점검)", "${m.toInt()} kPa (기준 25~45)")
                    else -> out += Finding("공회전 흡기 압력", Level.OK, "정상 범위", "${m.toInt()} kPa")
                }
            }
            avg("maf")?.let { g ->
                if (displacementL != null && displacementL > 0) {
                    val per = g / displacementL
                    when {
                        per < 1.2 -> out += Finding("공기 유량(MAF)", Level.WARN, "배기량에 비해 공기량이 적어요(MAF 오염·흡기 막힘 의심)", "${f1(g)} g/s · 배기량 ${displacementL}L")
                        per > 4.5 -> out += Finding("공기 유량(MAF)", Level.WARN, "공회전치고 공기량이 많아요(부하 걸림·센서 이상)", "${f1(g)} g/s")
                        else -> out += Finding("공기 유량(MAF)", Level.OK, "배기량에 맞는 공기량", "${f1(g)} g/s")
                    }
                } else out += Finding("공기 유량(MAF)", Level.INFO, "설정에서 배기량을 넣으면 판정해요", "${f1(g)} g/s")
            }
            avg("timing")?.let { t ->
                if (t < 0 || t > 25) out += Finding("점화 시기", Level.WARN, "공회전 점화 시기가 일반 범위를 벗어나요", "${f1(t)}° (보통 5~20°)")
                else out += Finding("점화 시기", Level.OK, "일반 범위", "${f1(t)}°")
            }
            avg("load")?.let { l ->
                if (l > 40) out += Finding("엔진 부하", Level.WARN, "공회전 부하가 높아요(에어컨·전기 부하 확인)", "${l.toInt()}%")
            }
        }
        val iat = avg("iat"); val amb = avg("ambient")
        if (iat != null && amb != null && iat - amb > 35) out += Finding("흡기 온도", Level.INFO, "흡기 온도가 외기보다 많이 높아요(정차 열 영향일 수 있음)", "흡기 ${iat.toInt()}°C · 외기 ${amb.toInt()}°C")
        return out
    }
}

/** 표준 편차 등 그래프 통계 */
object Stats {
    data class Summary(val min: Double, val max: Double, val avg: Double, val last: Double)
    fun of(xs: List<Double>): Summary? = if (xs.isEmpty()) null else Summary(xs.min(), xs.max(), xs.average(), xs.last())
    fun stdev(xs: List<Double>): Double { if (xs.size < 2) return 0.0; val m = xs.average(); return sqrt(xs.sumOf { (it - m) * (it - m) } / xs.size) }
    @Suppress("unused") fun pctDiff(a: Double, b: Double) = if (b == 0.0) 0.0 else abs(a - b) / abs(b) * 100
}
