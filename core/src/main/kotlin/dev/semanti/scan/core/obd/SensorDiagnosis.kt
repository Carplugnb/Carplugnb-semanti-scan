package dev.semanti.scan.core.obd

import dev.semanti.scan.core.heavy.Volts

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 센서 데이터 진단: 몇 초 동안 모은 값을 일반적인 정상 범위와 비교해 판정해요.
 * 엔진 종류(가솔린·LPG / 디젤 / 하이브리드 / 전기·수소)에 따라 보는 항목과 기준이 달라요.
 * 모두 자체 정리한 일반 규칙이라, 차종별 정비지침서 기준이 있으면 그쪽이 우선이에요.
 */
object SensorDiagnosis {
    enum class Level(val label: String) { OK("정상"), WARN("주의"), BAD("이상"), INFO("참고") }
    data class Finding(val item: String, val level: Level, val detail: String, val evidence: String) {
        fun toMap() = mapOf("item" to item, "level" to level.label, "detail" to detail, "evidence" to evidence)
    }

    /** 진단에 쓰는 PID 묶음 (Pids.ALL 의 key) — 엔진 종류를 모를 때 */
    val KEYS = listOf("rpm", "speed", "coolant", "stft1", "ltft1", "stft2", "ltft2", "o2_b1s1", "o2_b1s2", "map", "maf", "load", "timing", "iat", "ambient", "ecu_voltage", "runtime", "throttle")
    private val DIESEL_KEYS = listOf("rpm", "speed", "coolant", "map", "baro", "maf", "frp", "load", "iat", "ambient", "ecu_voltage", "runtime", "throttle")
    private val EV_KEYS = listOf("ecu_voltage", "speed", "ambient", "rpm")

    /** 엔진 종류에 맞는 진단 항목. 모르면 가솔린 묶음에 디젤 판별·판정용(대기압·레일 압력)을 더해요 */
    fun keysFor(kind: EngineKind): List<String> = when (kind) {
        EngineKind.DIESEL -> DIESEL_KEYS
        EngineKind.EV -> EV_KEYS
        EngineKind.UNKNOWN -> KEYS + listOf("baro", "frp")
        else -> KEYS
    }

    fun analyze(series: Map<String, List<Double>>, seconds: Double, displacementL: Double? = null, guess: EngineGuess = EngineGuess.UNKNOWN): List<Finding> {
        val out = mutableListOf<Finding>()
        fun s(k: String) = series[k].orEmpty()
        fun avg(k: String) = s(k).takeIf { it.isNotEmpty() }?.average()
        fun f1(v: Double) = "%.1f".format(v)
        val rpmS = s("rpm")
        val rpm = avg("rpm") ?: 0.0
        val running = rpm > 400
        val speed = avg("speed") ?: 0.0

        // 엔진 종류를 모르는데 값 모양이 디젤이면(연료 보정·점화 시기가 없고 공회전 흡기 압력이 대기압) 디젤 규칙으로 봐요
        var g = guess
        if (g.kind == EngineKind.UNKNOWN && running && speed < 3 && s("stft1").isEmpty() && s("ltft1").isEmpty() && s("timing").isEmpty() && (avg("map") ?: 0.0) >= 85)
            g = EngineGuess(EngineKind.DIESEL, "연료 보정·점화 시기 항목이 없고 공회전 흡기 압력이 대기압 근처라 디젤 기준으로 봤어요")
        val kind = g.kind
        EngineKind.current = kind
        out += Finding("진단 기준", Level.INFO, when (kind) {
            EngineKind.DIESEL -> "디젤 기준으로 봤어요(연료 보정·산소센서·점화 시기 대신 레일 압력·흡기 압력·공기량)"
            EngineKind.HYBRID -> "하이브리드 기준으로 봤어요(엔진이 꺼진 구간은 고장으로 보지 않아요)"
            EngineKind.EV -> "전기·수소차 기준으로 봤어요"
            EngineKind.LPG -> "LPG 기준으로 봤어요(가솔린과 같은 불꽃 점화 규칙)"
            else -> "가솔린 기준으로 봤어요"
        }, g.basis)

        val ev = kind == EngineKind.EV
        val hybrid = kind == EngineKind.HYBRID
        val diesel = kind == EngineKind.DIESEL
        // 하이브리드는 READY 여도 엔진이 꺼져 있어요: 엔진이 돈 비율로 판단
        val engineOn = if (rpmS.isEmpty()) 0.0 else rpmS.count { it > 400 }.toDouble() / rpmS.size

        // 전압
        avg("ecu_voltage")?.let { real ->
            // 24V 상용차는 반으로 나눠 12V 기준과 견주고, 보여 줄 때는 잰 값과 두 배 한 기준을 적어요
            val v = real / Volts.k(real); fun ref(x: Double) = Volts.t(x, real)
            when {
                ev || (hybrid && !running) -> when {
                    v > 15.0 -> out += Finding("보조배터리 전압", Level.BAD, "과충전이에요. 저전압 컨버터(LDC) 점검", "${f1(real)} V")
                    v >= 13.0 -> out += Finding("보조배터리 전압", Level.OK, "READY 상태에서 보조배터리 충전(LDC) 정상", "${f1(real)} V")
                    v < 12.2 -> out += Finding("보조배터리 전압", Level.WARN, "전압이 낮아요. READY 가 아니면 보조배터리 방전·노화, READY 인데 이러면 LDC 점검", "${f1(real)} V (READY 기준 ${ref(13.0)} 이상)")
                    else -> out += Finding("보조배터리 전압", Level.INFO, "READY 가 아닌 상태의 전압이에요(READY 에서는 13V 위로 올라야 해요)", "${f1(real)} V")
                }
                running -> when {
                    v > 15.0 -> out += Finding("충전 전압", Level.BAD, "과충전이에요. 발전기 레귤레이터 점검", "${f1(real)} V")
                    v >= 13.2 -> out += Finding("충전 전압", Level.OK, "충전 정상", "${f1(real)} V")
                    // 배터리 센서로 발전을 조절하는 차는 충전을 쉬는 동안 12V 대가 정상이라 바로 '이상'으로 보지 않아요
                    v >= 12.3 -> out += Finding("충전 전압", Level.WARN, "시동 중인데 전압이 낮게 나와요. 발전 제어(배터리 센서) 차는 충전을 쉬는 동안 이럴 수 있어요 — 전조등·열선을 켜고 다시 재서 ${ref(13.2)}V 위로 오르는지 보세요", "${f1(real)} V (기준 ${ref(13.5)}~${ref(14.8)})")
                    else -> out += Finding("충전 전압", Level.BAD, "시동 중인데 전압이 낮아요. 발전기·배선·벨트 점검", "${f1(real)} V (기준 ${ref(13.5)}~${ref(14.8)})")
                }
                else -> when {
                    rpmS.isEmpty() && v >= 13.0 -> out += Finding("전압", Level.OK, "충전되는 전압이에요(회전수를 못 읽어서 시동 중인지는 몰라요)", "${f1(real)} V")
                    v < 12.0 -> out += Finding("배터리 전압", Level.WARN, "시동 꺼진 상태 전압이 낮아요(방전·노화 의심)", "${f1(real)} V (기준 ${ref(12.4)} 이상)")
                    v < 12.4 -> out += Finding("배터리 전압", Level.INFO, "키만 켜 둬도 전기를 써서 조금 낮게 나와요. 시동 시험으로 배터리 힘을 봐 주세요", "${f1(real)} V (기준 ${ref(12.4)} 이상)")
                    else -> out += Finding("배터리 전압", Level.OK, "시동 전 전압 정상", "${f1(real)} V")
                }
            }
        }
        if (ev) {
            out += Finding("표준 항목", Level.INFO, "전기·수소차는 표준 OBD 센서 항목이 거의 없어요. 배터리·모터 값은 확장 센서(제조사 항목)와 고장코드 검색에서 보세요", "받은 항목 ${series.count { it.value.isNotEmpty() }}개")
            return out
        }
        if (hybrid && engineOn < 0.5) {
            out += Finding("엔진 상태", Level.INFO, "엔진이 꺼져 있는 시간이 많아(EV 주행·정차) 연료 보정·산소센서 판정은 건너뛰었어요. 엔진이 돌고 있을 때 다시 재 보세요", "엔진이 돈 시간 ${(engineOn * 100).toInt()}%")
            avg("coolant")?.let { c -> if (c > 110) out += Finding("냉각수 온도", Level.BAD, "과열이에요. 냉각팬·냉각수량·서모스탯 점검", "${f1(c)} °C") }
            return out
        }
        if (!running) {
            out += Finding("엔진 상태", Level.INFO, (if (rpmS.isEmpty()) "회전수를 못 읽어서 " else "시동이 꺼져 있어 ") + (if (diesel) "레일 압력·공기량" else "연료 보정·산소센서") + "·공회전 판정은 건너뛰었어요", if (rpmS.isEmpty()) "회전수 안 나옴" else "회전수 ${rpm.toInt()}")
            return out
        }
        // 하이브리드 엔진은 정차 중에도 충전하느라 부하가 걸려 돌아서 '공회전' 기준을 쓰지 않아요
        val idle = !hybrid && speed < 3 && (if (diesel) rpm < 1200 else (avg("throttle") ?: 0.0) < 20)
        val coolant = avg("coolant")
        val warm = (coolant ?: 0.0) >= (if (diesel) 65 else 75)

        // 냉각수
        coolant?.let { c ->
            val rt = avg("runtime") ?: 0.0
            when {
                c > 110 -> out += Finding("냉각수 온도", Level.BAD, "과열이에요. 냉각팬·냉각수량·서모스탯 점검", "${f1(c)} °C")
                c < 70 && rt > 900 && diesel -> out += Finding("냉각수 온도", Level.INFO, "디젤은 공회전만으로는 온도가 잘 안 올라요. 주행 뒤에도 70℃ 아래면 서모스탯 열림 고착을 보세요", "${f1(c)} °C · 시동 후 ${(rt / 60).toInt()}분")
                c < 70 && rt > 900 -> out += Finding("냉각수 온도", Level.WARN, "15분 넘게 돌았는데 온도가 안 올라요(서모스탯 열림 고착 의심)", "${f1(c)} °C · 시동 후 ${(rt / 60).toInt()}분")
                c < 70 -> out += Finding("냉각수 온도", Level.INFO, "아직 예열 중이라 일부 판정이 부정확할 수 있어요", "${f1(c)} °C")
                else -> out += Finding("냉각수 온도", Level.OK, "정상 작동 온도", "${f1(c)} °C")
            }
        }

        if (!diesel) {
            // 연료 보정(뱅크별)
            for (b in 1..2) {
                val st = avg("stft$b"); val lt = avg("ltft$b")
                if (st == null && lt == null) continue
                val total = (st ?: 0.0) + (lt ?: 0.0)
                val evd = "단기 ${st?.let { f1(it) } ?: "-"}% · 장기 ${lt?.let { f1(it) } ?: "-"}% · 합 ${f1(total)}%"
                when {
                    !warm -> out += Finding("연료 보정 B$b", Level.INFO, "예열 전이라 판정 보류", evd)
                    total > 20 -> out += Finding("연료 보정 B$b", Level.BAD, "많이 희박해요. 흡기 누설·연료압 부족·MAF 오염 순서로 점검", evd)
                    total > 10 -> out += Finding("연료 보정 B$b", Level.WARN, "희박 쪽으로 보정 중이에요. 공회전에서만 크면 진공 누설, 가속 때 크면 연료 공급 쪽", evd)
                    total < -20 -> out += Finding("연료 보정 B$b", Level.BAD, "많이 농후해요. 인젝터 누설·연료압 과다·퍼지 밸브 고착 점검", evd)
                    total < -10 -> out += Finding("연료 보정 B$b", Level.WARN, "농후 쪽으로 보정 중이에요", evd)
                    else -> out += Finding("연료 보정 B$b", Level.OK, "보정 폭 정상(±10% 이내)", evd)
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
        }

        if (idle) {
            // 공회전 안정성
            s("rpm").takeIf { it.size >= 5 }?.let { r ->
                val m = r.average(); val sd = sqrt(r.sumOf { (it - m) * (it - m) } / r.size)
                val cause = if (diesel) "인젝터·연료 공급·EGR 점검" else "실화·흡기 누설·스로틀 오염 점검"
                when {
                    sd > 80 -> out += Finding("공회전 안정", Level.BAD, "회전수가 크게 흔들려요. $cause", "평균 ${m.toInt()} rpm · 흔들림 ±${sd.toInt()}")
                    sd > 40 -> out += Finding("공회전 안정", Level.WARN, "회전수가 조금 흔들려요", "평균 ${m.toInt()} rpm · 흔들림 ±${sd.toInt()}")
                    else -> out += Finding("공회전 안정", Level.OK, "안정적이에요", "평균 ${m.toInt()} rpm · 흔들림 ±${sd.toInt()}")
                }
            }
            if (diesel) dieselIdle(out, ::avg, ::f1, displacementL, warm)
            else {
                avg("map")?.let { m ->
                    when {
                        m > 50 -> out += Finding("공회전 흡기 압력", Level.WARN, "진공이 약해요(흡기 누설·밸브 타이밍·압축 점검)", "${m.toInt()} kPa (기준 25~45)")
                        m < 15 -> out += Finding("공회전 흡기 압력", Level.WARN, "공회전치고 너무 낮게 나와요(흡기압 센서·배선 확인)", "${m.toInt()} kPa (기준 25~45)")
                        else -> out += Finding("공회전 흡기 압력", Level.OK, "정상 범위", "${m.toInt()} kPa")
                    }
                }
                avg("maf")?.let { gs ->
                    if (displacementL != null && displacementL > 0) {
                        val per = gs / displacementL
                        when {
                            per < 1.2 -> out += Finding("공기 유량(MAF)", Level.WARN, "배기량에 비해 공기량이 적어요(MAF 오염·흡기 막힘 의심)", "${f1(gs)} g/s · 배기량 ${displacementL}L")
                            per > 4.5 -> out += Finding("공기 유량(MAF)", Level.WARN, "공회전치고 공기량이 많아요(부하 걸림·센서 이상)", "${f1(gs)} g/s")
                            else -> out += Finding("공기 유량(MAF)", Level.OK, "배기량에 맞는 공기량", "${f1(gs)} g/s")
                        }
                    } else out += Finding("공기 유량(MAF)", Level.INFO, "설정에서 배기량을 넣으면 판정해요", "${f1(gs)} g/s")
                }
                avg("timing")?.let { t ->
                    if (t < 0 || t > 25) out += Finding("점화 시기", Level.WARN, "공회전 점화 시기가 일반 범위를 벗어나요", "${f1(t)}° (보통 5~20°)")
                    else out += Finding("점화 시기", Level.OK, "일반 범위", "${f1(t)}°")
                }
            }
            avg("load")?.let { l ->
                if (l > (if (diesel) 55 else 40)) out += Finding("엔진 부하", Level.WARN, "공회전 부하가 높아요(에어컨·전기 부하 확인)", "${l.toInt()}%")
            }
        }
        val iat = avg("iat"); val amb = avg("ambient")
        if (iat != null && amb != null && iat - amb > 35) out += Finding("흡기 온도", Level.INFO, "흡기 온도가 외기보다 많이 높아요(정차 열 영향일 수 있음)", "흡기 ${iat.toInt()}°C · 외기 ${amb.toInt()}°C")
        return out
    }

    /**
     * 디젤 공회전 판정. 디젤은 스로틀로 공기를 조이지 않아 공회전에도 진공이 없고(흡기 압력 ≈ 대기압),
     * 공기량은 EGR 이 열린 만큼 줄어요. 레일 압력은 커먼레일 공회전 일반 범위(대략 250~400 bar) 기준이에요.
     */
    private fun dieselIdle(out: MutableList<Finding>, avg: (String) -> Double?, f1: (Double) -> String, displacementL: Double?, warm: Boolean) {
        avg("frp")?.let { kpa ->
            val mpa = kpa / 1000; val evd = "${f1(mpa)} MPa (${(kpa / 100).toInt()} bar) · 공회전 보통 25~40 MPa"
            when {
                mpa < 18 -> out += Finding("연료 레일 압력", Level.BAD, "공회전 레일 압력이 낮아요. 연료 필터 막힘·저압 공급·레일 압력 조절 밸브·인젝터 리턴량 순서로 점검", evd)
                mpa < 22 -> out += Finding("연료 레일 압력", Level.WARN, "공회전 레일 압력이 낮은 편이에요", evd)
                mpa > 60 -> out += Finding("연료 레일 압력", Level.BAD, "공회전인데 레일 압력이 너무 높아요. 압력 조절 밸브·레일 압력 센서 점검", evd)
                mpa > 45 -> out += Finding("연료 레일 압력", Level.WARN, "공회전치고 레일 압력이 높은 편이에요(예열 전이면 정상일 수 있어요)", evd)
                else -> out += Finding("연료 레일 압력", Level.OK, "공회전 일반 범위", evd)
            }
        }
        avg("map")?.let { m ->
            val baro = avg("baro")
            val d = m - (baro ?: 100.0)
            val evd = "${m.toInt()} kPa · 대기압 ${baro?.toInt()?.let { "$it kPa" } ?: "모름(100 으로 봄)"}"
            when {
                d < -15 -> out += Finding("공회전 흡기 압력", Level.WARN, "공회전인데 흡기 압력이 대기압보다 많이 낮아요(흡기 스로틀 닫힘 고착·에어필터 막힘·압력 센서 확인)", evd)
                d > 30 -> out += Finding("공회전 흡기 압력", Level.WARN, "공회전인데 과급압이 높게 나와요(터보 가변 베인 고착·과급압 센서 확인)", evd)
                else -> out += Finding("공회전 흡기 압력", Level.OK, "대기압 근처예요(디젤은 공회전에 진공이 없어요)", evd)
            }
        }
        avg("maf")?.let { gs ->
            if (displacementL != null && displacementL > 0) {
                val per = gs / displacementL
                val evd = "${f1(gs)} g/s · 배기량 ${displacementL}L"
                when {
                    per < 2.5 -> out += Finding("공기 유량(MAF)", Level.WARN, "배기량에 비해 공기량이 적어요(EGR 열림 고착·MAF 오염·흡기 막힘 의심)", evd)
                    per > 8.0 -> out += Finding("공기 유량(MAF)", Level.WARN, "공회전치고 공기량이 많게 나와요(MAF 센서 값 확인)", evd)
                    else -> out += Finding("공기 유량(MAF)", Level.OK, "배기량에 맞는 공기량(EGR 이 열려 있으면 낮게 나와요)", evd)
                }
            } else out += Finding("공기 유량(MAF)", Level.INFO, "설정에서 배기량을 넣으면 판정해요", "${f1(gs)} g/s")
        }
        if (!warm) out += Finding("예열", Level.INFO, "아직 예열 전이라 레일 압력·공기량이 평소보다 높게 나올 수 있어요", "냉각수 65℃ 아래")
    }
}

/** 표준 편차 등 그래프 통계 */
object Stats {
    data class Summary(val min: Double, val max: Double, val avg: Double, val last: Double)
    fun of(xs: List<Double>): Summary? = if (xs.isEmpty()) null else Summary(xs.min(), xs.max(), xs.average(), xs.last())
    fun stdev(xs: List<Double>): Double { if (xs.size < 2) return 0.0; val m = xs.average(); return sqrt(xs.sumOf { (it - m) * (it - m) } / xs.size) }
    @Suppress("unused") fun pctDiff(a: Double, b: Double) = if (b == 0.0) 0.0 else abs(a - b) / abs(b) * 100
}
