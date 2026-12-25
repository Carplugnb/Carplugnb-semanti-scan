package dev.semanti.scan.core.vehicle

/**
 * 차에 따라 무엇이 있고 무엇을 쓸 수 있는지. 수동 변속기엔 TCM 이 없고, 전기차엔 엔진·배출가스 검사가 없는 식으로
 * 차종 정보(연료·변속기)와 지난 전체 스캔에서 실제로 응답한 제어기를 보고 판단해요.
 * 확실한 것(지난 스캔에서 응답·구조상 없음)만 YES/NO 로, 나머지는 MAYBE 로 둬서 숨기지 않아요.
 */
object Fit {
    enum class Level { YES, MAYBE, NO }
    data class Verdict(val level: Level, val reason: String = "")

    enum class Power { ICE, HEV, PHEV, EV, FCEV, UNKNOWN }
    val TRANSMISSIONS = listOf("자동", "수동", "DCT", "CVT", "감속기")
    /** 대형 상용차는 수동 뼈대에 자동 클러치를 단 AMT 가 많아요 */
    private val TRUCK_TRANSMISSIONS = listOf("수동", "AMT(자동화 수동)", "자동", "감속기")
    fun transmissions(r: VehicleRecord?) = when { power(r) == Power.EV || power(r) == Power.FCEV -> listOf("감속기"); Catalog.isTruck(r) -> TRUCK_TRANSMISSIONS; else -> TRANSMISSIONS }

    fun power(r: VehicleRecord?): Power {
        if (r == null) return Power.UNKNOWN
        val e = r.engineLabel
        return when {
            r.fuel == "전기" -> Power.EV
            r.fuel == "수소" -> Power.FCEV
            r.fuel == "하이브리드" && (e.contains("플러그인") || e.contains("PHEV")) -> Power.PHEV
            r.fuel == "하이브리드" -> Power.HEV
            r.fuel in setOf("가솔린", "디젤", "LPG") -> Power.ICE
            else -> Power.UNKNOWN
        }
    }
    fun transmission(r: VehicleRecord?): String = r?.transmission?.ifBlank { null } ?: when (power(r)) { Power.EV, Power.FCEV -> "감속기"; else -> "" }

    private val ENGINE = Regex("엔진|ECM|ECU 엔진|Engine|DME|PCM", RegexOption.IGNORE_CASE)
    private val TRANS = Regex("변속기|TCM|TCU|Transmission|EGS|DCT", RegexOption.IGNORE_CASE)
    private val HYBRID = Regex("하이브리드|HEV|HCU|VCU|모터|MCU|BMS|배터리 ?관리|구동 배터리|OBC|충전|EV|인버터|LDC|DC-DC|연료전지|FCU", RegexOption.IGNORE_CASE)
    private val CHARGE = Regex("OBC|충전|Charger", RegexOption.IGNORE_CASE)
    private val GLOW = Regex("예열|Glow|DPF|SCR|요소수", RegexOption.IGNORE_CASE)

    private val NOT_ON_TRUCK = Regex("MDPS|IGPM|스마트키")

    /** 시스템(제어기) 하나가 이 차에 있을지 */
    fun system(tx: Int, name: String, r: VehicleRecord?): Verdict {
        val hex = "%03X".format(tx)
        if (r != null && hex in r.ecus) return Verdict(Level.YES, "지난 스캔에서 응답")
        val p = power(r); val t = transmission(r)
        if (Catalog.isTruck(r) && NOT_ON_TRUCK.containsMatchIn(name)) return Verdict(Level.NO, "대형 상용차엔 없어요")
        if (ENGINE.containsMatchIn(name) && !HYBRID.containsMatchIn(name) && (p == Power.EV || p == Power.FCEV)) return Verdict(Level.NO, "전기·수소차엔 엔진 제어기가 없어요")
        if (TRANS.containsMatchIn(name)) when {
            t == "수동" -> return Verdict(Level.NO, "수동 변속기엔 변속기 제어기(TCU)가 없어요")
            t == "감속기" -> return Verdict(Level.NO, "감속기라 변속기 제어기가 따로 없어요")
        }
        if (HYBRID.containsMatchIn(name) && p == Power.ICE) return Verdict(Level.NO, "내연기관 차엔 없어요")
        if (CHARGE.containsMatchIn(name) && p == Power.HEV) return Verdict(Level.NO, "일반 하이브리드는 충전기가 없어요")
        if (GLOW.containsMatchIn(name) && p != Power.UNKNOWN && r?.fuel != "디젤") return Verdict(Level.NO, "디젤 차에만 있어요")
        if (r != null && r.ecusCheckedAt > 0 && r.ecus.isNotEmpty()) return Verdict(Level.MAYBE, "지난 고장코드 검색에서 응답 없음")
        return Verdict(Level.MAYBE)
    }

    /** 도구 화면 기능을 이 차에 쓸 수 있는지 */
    fun tool(id: String, r: VehicleRecord?): Verdict {
        val p = power(r)
        val ev = p == Power.EV || p == Power.FCEV
        val truck = Catalog.isTruck(r); val tesla = dev.semanti.scan.core.tesla.TeslaCars.isTesla(r)
        // 테슬라는 묻고 답하는 표준 진단이 없어요. 듣기만 하는 전용 화면을 써요
        if (tesla && id in TESLA_NO) return Verdict(Level.NO, "테슬라는 '테슬라' 화면에서 봐요")
        return when (id) {
            "tesla" -> if (tesla) Verdict(Level.YES) else if (r != null && r.brand != Brand.OTHER) Verdict(Level.NO, "테슬라 전용이에요") else Verdict(Level.MAYBE)
            // 승용차 제어기 주소로 만든 정의라 상용차에는 보내지 않아요
            "actuator", "special" -> if (truck) Verdict(Level.NO, "상용차용 정의가 아직 없어요") else Verdict(Level.YES)
            "obd" -> if (ev) Verdict(Level.MAYBE, "전기·수소차는 배출가스·온보드 시험 항목이 없어요") else Verdict(Level.YES)
            "nvh" -> if (ev) Verdict(Level.MAYBE, "엔진 차수 분석 없이 모터·베어링 소리만") else Verdict(Level.YES)
            "signals" -> if (truck) Verdict(Level.NO, "상용차 값은 센서데이터 진단에 함께 나와요") else if (r != null && r.model.isNotBlank() && ObdbMap.candidates(r).isEmpty()) Verdict(Level.MAYBE, "공개된 정의가 없어요 · '항목 찾기'로 직접 찾아보세요") else Verdict(Level.YES)
            "truck" -> if (truck) Verdict(Level.YES) else if (r != null && r.brand != Brand.OTHER && r.model.isNotBlank()) Verdict(Level.NO, "승용차엔 해당 없어요(24V 상용차 전용)") else Verdict(Level.MAYBE)
            else -> Verdict(Level.YES)
        }
    }

    /** 제어기에 물어야 하는 기능 */
    private val TESLA_NO = setOf("obd", "trip", "actuator", "special", "signals", "ecuinfo", "truck")

    /** 전체 스캔에서 아예 묻지 않을 제어기(구조상 없는 것) */
    fun skipOnScan(cands: List<Pair<Int, String>>, r: VehicleRecord?): Set<Int> =
        cands.filter { (tx, n) -> system(tx, n, r).let { it.level == Level.NO && !it.reason.contains("응답") } }.map { it.first }.toSet()
}
