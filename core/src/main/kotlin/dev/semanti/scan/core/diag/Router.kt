package dev.semanti.scan.core.diag

import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.Jargon
import dev.semanti.scan.core.obd.PidDef
import dev.semanti.scan.core.obd.Pids

/** 질문에 답하려면 차에서 무엇을 읽어야 하는지 */
enum class Need(val label: String) {
    DIAGNOSE("전체 진단"), CODES("고장코드"), CODE("코드 뜻"), SENSORS("센서 값"), PIDS("센서 값"), BATTERY("전압"), EMISSION("정기검사 항목"), MISFIRE("실화 수"), FREEZE("고장 순간 기록"),
    VEHICLE("차량 정보"), RECALL("리콜"), CLEAR("소거"), ACTUATOR("강제구동"), SPECIAL("부가기능"), SOUND("소리·떨림"), NONE("없음")
}
data class Route(val need: Need, val codes: List<String> = emptyList(), val pids: List<PidDef> = emptyList(), val symptom: Family? = null)

/**
 * 말 → 할 일. 작은 모델에게 도구 18개를 주고 고르게 하면 아무것도 안 부르거나 엉뚱한 걸 불러서,
 * 자동차 질문은 낱말로 먼저 갈라 앱이 직접 읽어요. 못 가른 것만 AI 가 [choices] 가운데서 골라요.
 */
object Router {
    private val CODE = Regex("(?<![A-Za-z0-9])([PCBUpcbu][0-3][0-9A-Fa-f]{3})(?![0-9A-Za-z])")
    /** 센서 이름을 부르는 여러 말 */
    private val WORDS: List<Pair<String, List<String>>> = listOf(
        "coolant" to listOf("냉각수 온도", "냉각수온", "수온", "물 온도", "엔진 온도", "coolant"), "rpm" to listOf("회전수", "알피엠", "rpm"), "speed" to listOf("차속", "속도계"), "stft1" to listOf("단기 연료 보정", "stft", "숏텀", "연료 보정", "연료보정", "트림"),
        "ltft1" to listOf("장기 연료 보정", "ltft", "롱텀", "연료 보정", "연료보정", "트림"), "map" to listOf("흡기압", "흡기 압력", "맵센서", "맵 센서", "진공"), "maf" to listOf("공기량", "공기유량", "흡입 공기", "에어플로", "maf", "마프"), "iat" to listOf("흡기 온도", "흡기온"),
        "throttle" to listOf("스로틀", "쓰로틀"), "pedal_d" to listOf("페달", "악셀", "액셀"), "timing" to listOf("점화 시기", "점화시기", "진각"), "o2_b1s1" to listOf("산소센서", "산소 센서", "o2", "람다"), "o2_b1s2" to listOf("뒤 산소", "후방 산소"),
        "frp" to listOf("레일 압력", "레일압", "연료 압력", "연료압"), "ecu_voltage" to listOf("전압"), "fuel_level" to listOf("연료량", "기름 얼마", "연료 잔량", "연료 얼마"), "odometer" to listOf("주행거리", "키로수", "킬로수", "몇 키로"), "oil_temp" to listOf("오일 온도", "유온"),
        "load" to listOf("부하"), "ambient" to listOf("외기", "바깥 온도"), "baro" to listOf("대기압"), "egr_cmd" to listOf("egr"), "runtime" to listOf("시동 후"),
    )
    private fun has(t: String, vararg w: String) = w.any { it in t }

    fun symptomOf(text: String, kb: Kb = Kb.default): Family? {
        val t = Jargon.hear(text).lowercase()
        return kb.symptoms.map { f -> f to f.words.maxOf { w -> val parts = w.lowercase().split('+'); if (parts.all { it in t }) parts.sumOf { it.length } + (parts.size - 1) * 3 else 0 } }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
    }

    fun route(text: String, kb: Kb = Kb.default): Route? {
        val t = Jargon.hear(text).lowercase().trim(); val codes = CODE.findAll(text).map { it.groupValues[1].uppercase() }.distinct().toList()
        val pids = WORDS.filter { (_, w) -> w.any { it in t } }.mapNotNull { Pids.find(it.first) }
        val ask = has(t, "얼마", "몇", "정상", "어때", "괜찮", "보여", "알려", "재 줘", "재줘", "읽어", "확인", "봐", "?", "나와")
        return when {
            has(t, "지워", "소거", "삭제", "없애", "리셋", "초기화") && (codes.isNotEmpty() || has(t, "코드", "경고등", "고장", "체크등")) -> Route(Need.CLEAR, codes)
            has(t, "강제구동", "강제 구동", "강제작동", "액추에이터", "작동시켜", "돌려 봐", "돌려봐", "켜 봐", "켜봐") -> Route(Need.ACTUATOR)
            has(t, "dpf 재생", "강제 재생", "학습", "영점", "엠비티", "코딩", "블리딩", "에어빼기", "에어 빼기", "오일 리셋", "서비스 리셋") -> Route(Need.SPECIAL)
            has(t, "리콜", "무상수리", "무상 수리") -> Route(Need.RECALL)
            has(t, "정기검사", "종합검사", "자동차검사", "매연검사", "검사 통과", "검사 받", "검사받", "레디니스", "배출가스 검사") -> Route(Need.EMISSION)
            codes.isNotEmpty() -> Route(Need.CODE, codes)
            has(t, "녹음", "소리 들어", "소리 분석", "떨림 재", "진동 재", "진동 측정") -> Route(Need.SOUND, symptom = symptomOf(t, kb))
            has(t, "센서", "수치", "데이터") && has(t, "이상", "비정상", "벗어난", "점검", "괜찮", "정상") && pids.isEmpty() -> Route(Need.SENSORS)
            has(t, "진단해", "진단 해", "점검해", "뭐가 문제", "무슨 문제", "어디가 문제", "상태 봐", "차 상태", "전체 스캔", "전체스캔", "왜 이래", "이상한 거 있", "이상 있") -> Route(Need.DIAGNOSE, symptom = symptomOf(t, kb))
            has(t, "실화", "미스파이어") -> Route(Need.MISFIRE)
            has(t, "프리즈", "고장 순간", "언제 떴", "뜬 순간") -> Route(Need.FREEZE)
            has(t, "배터리", "발전기", "알터", "충전") && (ask || has(t, "상태", "전압")) && !has(t, "방전돼", "자꾸 방전") -> Route(Need.BATTERY)
            symptomOf(t, kb) != null && !(ask && pids.isNotEmpty() && text.length < 25) -> Route(Need.DIAGNOSE, symptom = symptomOf(t, kb))
            has(t, "고장코드", "고장 코드", "경고등", "체크등", "엔진등", "코드 읽", "코드 있", "dtc") -> Route(Need.CODES)
            has(t, "차대번호", "vin", "무슨 차", "차종", "엔진 형식") -> Route(Need.VEHICLE)
            pids.isNotEmpty() -> Route(Need.PIDS, pids = pids.take(6))
            has(t, "센서", "수치", "값") -> Route(Need.SENSORS)
            else -> null
        }
    }

    /** AI 에게 맡기지 않는 질문: 값을 지어내기 쉬운 가격, 무엇을 할 수 있는지 */
    fun fixed(text: String): String? {
        val t = text.lowercase()
        return when {
            has(t, "수리비", "비용", "얼마 들", "얼마 나와", "얼마나 나와", "공임", "부품값", "견적") -> "수리비는 차종·부품·지역마다 달라서 제가 말하면 지어내는 게 돼요. 원인을 먼저 좁힌 뒤, 부품 이름을 정비소나 부품점에 불러 주고 물어보세요."
            has(t, "뭐 할 수", "뭘 할 수", "무엇을 할 수", "뭐 돼", "도움말", "사용법", "어떻게 써") -> "고장코드로 진단하기, 증상으로 진단하기, 센서 값·배터리·정기검사 확인, 코드 뜻 찾기를 할 수 있어요. '배터리 괜찮아?', 'P0171 뭐야?', '시동 걸 때 떨려' 처럼 말하면 차에서 필요한 값을 바로 읽어요."
            else -> null
        }
    }

    /** 낱말로 못 갈랐을 때 AI 에게 고르게 하는 선택지 */
    val CHOICES = linkedMapOf("codes" to Need.CODES, "sensors" to Need.SENSORS, "battery" to Need.BATTERY, "emission" to Need.EMISSION, "diagnose" to Need.DIAGNOSE, "none" to Need.NONE)
    fun classify(q: String): AiAsk = AiAsk("질문에 답하려면 차에서 무엇을 읽어야 하는지 하나만 골라.", "질문: ${q.take(200)}\n\ncodes = 고장코드, sensors = 지금 센서 값, battery = 배터리·충전 전압, emission = 정기검사 항목, diagnose = 증상·고장 원인 찾기, none = 차에서 읽을 게 없음(일반 지식·인사)",
        mapOf("type" to "object", "properties" to mapOf("need" to mapOf("type" to "string", "enum" to CHOICES.keys.toList())), "required" to listOf("need"), "additionalProperties" to false), 20)

    @Suppress("unused") private val k = EngineKind.UNKNOWN
}
