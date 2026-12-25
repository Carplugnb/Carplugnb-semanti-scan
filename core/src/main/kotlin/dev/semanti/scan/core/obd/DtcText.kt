package dev.semanti.scan.core.obd

import dev.semanti.scan.core.j1939.SpnText
import dev.semanti.scan.core.uds.MakerCode

/**
 * 표준 OBD-II 고장코드의 짧은 한국어 설명.
 * 표준 문서나 다른 사이트 문장을 옮기지 않고, 이 프로젝트에서 정비사 말투로 새로 쓴 것이에요(Apache-2.0).
 * 목록에 없는 코드는 코드 구조(계통·번호대)로 대략적인 설명을 만들어요.
 */
object DtcText {
    /** 우리말로 직접 정리한 코드 */
    fun exact(): Map<String, String> = EXACT
    /** GM 이 휠 속도센서에 쓰는 번호. 다른 제조사에서는 표준(SAE J2012) 뜻이라 브레이크 페달 스위치 같은 다른 부품이에요 */
    private val GM_WHEEL = setOf("C0035", "C0040", "C0045", "C0050")
    private val GM = setOf("CHEVROLET", "GMC", "CADILLAC", "BUICK", "PONTIAC", "SATURN", "HUMMER", "HOLDEN")
    fun gmWheel(code: String, b: dev.semanti.scan.core.vehicle.Brand?) = code in GM_WHEEL && (b == null || b.name in GM)
    private fun exact(c: String): String? = EXACT[c]?.takeIf { c !in GM_WHEEL || gmWheel(c, now) }
    private val EXACT: Map<String, String> = mapOf(
        "P0010" to "흡기 캠 위상 제어(OCV) 회로 이상 · 뱅크1",
        "P0011" to "흡기 캠 타이밍이 목표보다 앞섬 · 뱅크1",
        "P0012" to "흡기 캠 타이밍이 목표보다 늦음 · 뱅크1",
        "P0013" to "배기 캠 위상 제어(OCV) 회로 이상 · 뱅크1",
        "P0014" to "배기 캠 타이밍이 목표보다 앞섬 · 뱅크1",
        "P0016" to "크랭크축과 흡기 캠축 위치가 서로 안 맞음 · 뱅크1",
        "P0017" to "크랭크축과 배기 캠축 위치가 서로 안 맞음 · 뱅크1",
        "P0030" to "앞 산소센서 히터 제어 회로 이상 · B1S1",
        "P0036" to "뒤 산소센서 히터 제어 회로 이상 · B1S2",
        "P0068" to "흡기 압력·공기량과 스로틀 개도가 서로 안 맞음",
        "P0087" to "연료 레일 압력이 너무 낮음",
        "P0088" to "연료 레일 압력이 너무 높음",
        "P0089" to "연료 압력 조절 성능 이상",
        "P0100" to "공기유량센서(MAF) 회로 이상",
        "P0101" to "공기유량센서(MAF) 값이 정상 범위를 벗어남",
        "P0102" to "공기유량센서(MAF) 신호가 너무 낮음",
        "P0103" to "공기유량센서(MAF) 신호가 너무 높음",
        "P0106" to "흡기 압력센서(MAP) 값이 정상 범위를 벗어남",
        "P0107" to "흡기 압력센서(MAP) 신호가 너무 낮음",
        "P0108" to "흡기 압력센서(MAP) 신호가 너무 높음",
        "P0110" to "흡기 온도센서 회로 이상",
        "P0112" to "흡기 온도센서 신호가 너무 낮음",
        "P0113" to "흡기 온도센서 신호가 너무 높음(단선 의심)",
        "P0115" to "냉각수 온도센서 회로 이상",
        "P0116" to "냉각수 온도센서 값이 정상 범위를 벗어남",
        "P0117" to "냉각수 온도센서 신호가 너무 낮음",
        "P0118" to "냉각수 온도센서 신호가 너무 높음(단선 의심)",
        "P0120" to "스로틀 위치센서 A 회로 이상",
        "P0121" to "스로틀 위치센서 A 값이 정상 범위를 벗어남",
        "P0122" to "스로틀 위치센서 A 신호가 너무 낮음",
        "P0123" to "스로틀 위치센서 A 신호가 너무 높음",
        "P0125" to "연료 피드백 제어를 시작할 만큼 냉각수 온도가 안 오름",
        "P0128" to "냉각수 온도가 규정까지 안 오름(서모스탯 열림 고착 의심)",
        "P0130" to "앞 산소센서 회로 이상 · B1S1",
        "P0131" to "앞 산소센서 전압이 너무 낮음 · B1S1",
        "P0132" to "앞 산소센서 전압이 너무 높음 · B1S1",
        "P0133" to "앞 산소센서 반응이 느림 · B1S1",
        "P0134" to "앞 산소센서 신호 없음 · B1S1",
        "P0135" to "앞 산소센서 히터 회로 이상 · B1S1",
        "P0136" to "뒤 산소센서 회로 이상 · B1S2",
        "P0137" to "뒤 산소센서 전압이 너무 낮음 · B1S2",
        "P0138" to "뒤 산소센서 전압이 너무 높음 · B1S2",
        "P0141" to "뒤 산소센서 히터 회로 이상 · B1S2",
        "P0171" to "혼합기가 너무 희박함(공기 과다·연료 부족) · 뱅크1",
        "P0172" to "혼합기가 너무 농후함(연료 과다) · 뱅크1",
        "P0174" to "혼합기가 너무 희박함 · 뱅크2",
        "P0175" to "혼합기가 너무 농후함 · 뱅크2",
        "P0191" to "연료 레일 압력센서 값이 정상 범위를 벗어남",
        "P0192" to "연료 레일 압력센서 신호가 너무 낮음",
        "P0193" to "연료 레일 압력센서 신호가 너무 높음",
        "P0217" to "엔진 과열 감지",
        "P0219" to "엔진 과회전 감지",
        "P0221" to "스로틀 위치센서 B 값이 정상 범위를 벗어남",
        "P0234" to "터보 과급 압력이 너무 높음",
        "P0299" to "터보 과급 압력이 부족함",
        "P0300" to "여러 실린더에서 실화 감지",
        "P0325" to "노크센서 1 회로 이상 · 뱅크1",
        "P0326" to "노크센서 1 값이 정상 범위를 벗어남",
        "P0327" to "노크센서 1 신호가 너무 낮음",
        "P0328" to "노크센서 1 신호가 너무 높음",
        "P0335" to "크랭크축 위치센서 회로 이상",
        "P0336" to "크랭크축 위치센서 신호가 불안정함",
        "P0340" to "캠축 위치센서 회로 이상 · 뱅크1",
        "P0341" to "캠축 위치센서 신호가 불안정함 · 뱅크1",
        "P0345" to "캠축 위치센서 회로 이상 · 뱅크2",
        "P0400" to "EGR 흐름 이상",
        "P0401" to "EGR 흐름이 부족함(통로 막힘 의심)",
        "P0402" to "EGR 흐름이 너무 많음",
        "P0403" to "EGR 제어 회로 이상",
        "P0410" to "2차 공기 분사 장치 이상",
        "P0420" to "촉매 정화 효율이 기준보다 낮음 · 뱅크1",
        "P0430" to "촉매 정화 효율이 기준보다 낮음 · 뱅크2",
        "P0440" to "증발가스 장치 이상",
        "P0441" to "증발가스 퍼지 흐름 이상",
        "P0442" to "증발가스 계통 작은 누설",
        "P0443" to "퍼지 컨트롤 밸브 회로 이상",
        "P0446" to "증발가스 벤트 제어 이상",
        "P0449" to "증발가스 벤트 밸브 회로 이상",
        "P0451" to "연료탱크 압력센서 값이 정상 범위를 벗어남",
        "P0455" to "증발가스 계통 큰 누설",
        "P0456" to "증발가스 계통 아주 작은 누설",
        "P0457" to "증발가스 누설(주유구 캡 풀림·없음 의심)",
        "P0461" to "연료량 센서 값이 정상 범위를 벗어남",
        "P0480" to "냉각팬 1 제어 회로 이상",
        "P0491" to "2차 공기 분사 계통 이상 · 뱅크1",
        "P0500" to "차속센서 이상",
        "P0505" to "공회전 제어 장치 이상",
        "P0506" to "공회전 회전수가 목표보다 낮음",
        "P0507" to "공회전 회전수가 목표보다 높음(흡기 누설 의심)",
        "P0520" to "엔진오일 압력센서 회로 이상",
        "P0560" to "시스템 전압 이상",
        "P0562" to "시스템 전압이 너무 낮음(배터리·발전기 점검)",
        "P0563" to "시스템 전압이 너무 높음(발전기 조정 이상 의심)",
        "P0571" to "브레이크 스위치 회로 이상",
        "P0600" to "제어기 사이 직렬 통신 이상",
        "P0601" to "ECU 내부 메모리 검사 오류",
        "P0602" to "ECU 프로그램(코딩) 오류",
        "P0606" to "ECU 내부 프로세서 이상",
        "P0638" to "전자 스로틀 구동 성능 이상 · 뱅크1",
        "P0641" to "센서 기준전압 A 회로 이상",
        "P0651" to "센서 기준전압 B 회로 이상",
        "P0700" to "변속기 제어기가 고장을 알림(TCM 코드 확인 필요)",
        "P0705" to "변속 레버 위치(인히비터) 센서 회로 이상",
        "P0715" to "입력축(터빈) 속도센서 이상",
        "P0720" to "출력축 속도센서 이상",
        "P0730" to "기어비가 맞지 않음(미끄러짐 의심)",
        "P0740" to "토크컨버터 댐퍼 클러치 회로 이상",
        "P0741" to "토크컨버터 댐퍼 클러치 성능 이상",
        "P0750" to "변속 솔레노이드 A 이상",
        "P0755" to "변속 솔레노이드 B 이상",
        "P0760" to "변속 솔레노이드 C 이상",
        "P0765" to "변속 솔레노이드 D 이상",
        "P0841" to "변속기 유압 센서·스위치 A 값 이상",
        "P0868" to "변속기 유압이 낮음",
        "P2002" to "DPF 포집 효율이 기준보다 낮음 · 뱅크1",
        "P2096" to "촉매 뒤 연료 보정이 너무 희박 쪽 · 뱅크1",
        "P2097" to "촉매 뒤 연료 보정이 너무 농후 쪽 · 뱅크1",
        "P2101" to "전자 스로틀 모터 회로 성능 이상",
        "P2135" to "스로틀 위치센서 A·B 전압이 서로 안 맞음",
        "P2138" to "가속페달 위치센서 D·E 전압이 서로 안 맞음",
        "P2187" to "공회전 때 혼합기가 너무 희박함 · 뱅크1",
        "P2188" to "공회전 때 혼합기가 너무 농후함 · 뱅크1",
        "P2195" to "앞 산소센서가 희박 쪽에 멈춰 있음 · B1S1",
        "P2196" to "앞 산소센서가 농후 쪽에 멈춰 있음 · B1S1",
        "P2270" to "뒤 산소센서가 희박 쪽에 멈춰 있음 · B1S2",
        "P2271" to "뒤 산소센서가 농후 쪽에 멈춰 있음 · B1S2",
        "P2279" to "흡기 계통 공기 누설",
        "P242F" to "DPF에 재가 너무 많이 쌓임",
        "P2463" to "DPF에 매연이 너무 많이 쌓임",
        "P20EE" to "SCR(요소수) 촉매 정화 효율 부족 · 뱅크1",
        "U0001" to "고속 CAN 통신 버스 이상",
        "U0073" to "통신 버스 A 꺼짐",
        "U0100" to "엔진 제어기(ECM)와 통신 끊김",
        "U0101" to "변속기 제어기(TCM)와 통신 끊김",
        "U0121" to "ABS 제어기와 통신 끊김",
        "U0140" to "바디 제어기(BCM)와 통신 끊김",
        "U0151" to "에어백 제어기와 통신 끊김",
        "U0155" to "계기판과 통신 끊김",
        "C0035" to "왼쪽 앞 휠속도센서 회로 이상",
        "C0040" to "오른쪽 앞 휠속도센서 회로 이상",
        "C0045" to "왼쪽 뒤 휠속도센서 회로 이상",
        "C0050" to "오른쪽 뒤 휠속도센서 회로 이상",
    )

    private val SYSTEM = mapOf('P' to "파워트레인", 'C' to "섀시", 'B' to "바디", 'U' to "통신")

    /** 코드 하나의 설명. code 는 "P0300" 또는 "P0300-1F" 형태 */
    /** 앱이 채워 줘요: 이 기기에 쌓인 제조사 코드 설명(정비지침서에서 AI 가 찾은 것·직접 적은 것) */
    @Volatile var notes: ((String) -> String?)? = null
    /** 앱이 채워 줘요: 지금 차의 제조사(제조사 전용 코드는 제조사마다 뜻이 달라요) */
    @Volatile var brand: (() -> dev.semanti.scan.core.vehicle.Brand?)? = null
    private val asked = ThreadLocal<Array<dev.semanti.scan.core.vehicle.Brand?>?>()
    /** 코드 뜻을 풀 때 쓰는 제조사: 보통은 지금 차, 고장코드 찾기에서는 고른 제조사 */
    val now: dev.semanti.scan.core.vehicle.Brand? get() = asked.get().let { if (it != null) it[0] else brand?.invoke() }
    /** 지금 차와 상관없이 [b] 의 코드로 찾아봐요 */
    fun <T> forBrand(b: dev.semanti.scan.core.vehicle.Brand?, run: () -> T): T { val was = asked.get(); asked.set(arrayOf(b)); try { return run() } finally { asked.set(was) } }

    /** 설명이 어디서 왔는지(화면 표시용) */
    fun source(code: String): String {
        val c = code.trim().uppercase().substringBefore('-')
        if (SpnText.of(c) != null) return if (notes?.invoke(c) != null) "이 기기에 저장한 설명" else if (SpnText.sure(c)) "상용차 표준(SAE J1939) 이름, 직접 쓴 설명" else "상용차 코드 · 제조사가 정한 번호"
        if (MakerCode.of(c) != null) return if (notes?.invoke(c) != null) "이 기기에 저장한 설명" else if (MakerCode.sure(c)) "직접 쓴 설명" else "제조사 고유 번호 · 정비 자료에서 확인"
        dev.semanti.scan.core.tesla.TeslaCheck.alertOf(code)?.let { return if (notes?.invoke(c) != null) "이 기기에 저장한 설명" else if (it.known) "공개된 번호와 신호 이름으로 직접 쓴 설명" else "테슬라가 정한 번호 · 뜻이 공개되지 않음" }
        return when {
            exact(c) != null -> "직접 쓴 설명"
            notes?.invoke(c) != null -> "이 기기에 저장한 설명"
            dev.semanti.scan.core.data.ObdEx.get(c) != null -> "OBDex 영문 제목 자동 번역"
            dev.semanti.scan.core.data.HkDtc.title(c, now) != null -> dev.semanti.scan.core.data.HkDtc.SOURCE
            dev.semanti.scan.core.data.MakerDtc.get(c, now) != null -> dev.semanti.scan.core.data.MakerDtc.get(c, now)!!.let { h ->
                when { h.exact && h.from == "GENERIC" -> "공개 DB 자동 번역"; h.exact -> "제조사 공개 DB 자동 번역"; h.from == "OTHER" -> "공개 DB(제조사 표시 없음) · 이 차와 다를 수 있어요"
                    else -> "같은 계열 제조사(${h.from}) 자료 · 이 차와 다를 수 있어요" } }
            else -> "코드 구조로 추정"
        }
    }

    /** 뜻을 확실히 모르는 코드인지(자료에 없거나, 다른 제조사 자료를 참고로만 보여 주는 경우) */
    fun unsure(code: String): Boolean {
        val c = code.trim().uppercase().substringBefore('-')
        if (exact(c) != null || notes?.invoke(c) != null) return false
        dev.semanti.scan.core.tesla.TeslaCheck.alertOf(c)?.let { return !it.known }
        if (SpnText.of(c) != null) return !SpnText.sure(c)
        if (MakerCode.of(c) != null) return !MakerCode.sure(c)
        if (c.length == 5 && c[0] == 'P') c.substring(1).toIntOrNull()?.let { n -> if (n in 301..312 || n in 201..212 || n in 351..362 || n in 261..296) return false }
        if (dev.semanti.scan.core.data.ObdEx.get(c)?.title?.isNotBlank() == true) return false
        if (dev.semanti.scan.core.data.HkDtc.title(c, now) != null) return false
        return dev.semanti.scan.core.data.MakerDtc.get(c, now)?.exact != true
    }

    /** 고장코드 자료를 뒤에서 미리 열어 둬요. 첫 검색이 끝나는 순간 화면이 자료를 푸느라 멈추지 않게 */
    fun warm() {
        describe("P2539"); dev.semanti.scan.core.data.MakerDtc.size; dev.semanti.scan.core.data.HkDtc.size
        dev.semanti.scan.core.data.HkDtc.bulletins("P0300", dev.semanti.scan.core.vehicle.Brand.KIA); dev.semanti.scan.core.diag.Common.warm()
    }

    /** 메모를 적어 두는 열쇠: 승용차는 다섯 자리("P0300-1F" → P0300), 상용차와 제조사 고유 번호는 코드 전체 */
    fun key(code: String): String = code.trim().uppercase().let { if (SpnText.of(it) != null) it else if (MakerCode.of(it) != null) it.substringBefore('-') else it.take(5) }

    fun describe(code: String): String {
        val c = code.trim().uppercase().substringBefore('-')
        exact(c)?.let { return it }
        notes?.invoke(c)?.let { return it }
        dev.semanti.scan.core.tesla.TeslaCheck.alertOf(c)?.let { return it.text }
        SpnText.describe(c)?.let { return it }
        MakerCode.describe(c)?.let { return it }
        if (c.length != 5) return "알 수 없는 형식의 코드"
        val n = c.substring(1).toIntOrNull(16) ?: return "알 수 없는 형식의 코드"
        // 번호에 실린더·코일 번호가 들어가는 묶음
        if (c[0] == 'P') {
            val num = c.substring(1).toIntOrNull()
            if (num != null) {
                if (num in 301..312) return "${num - 300}번 실린더 실화 감지"
                if (num in 201..212) return "${num - 200}번 실린더 인젝터 회로 이상"
                if (num in 351..362) return "${num - 350}번 점화코일 회로 이상"
                if (num in 261..296) {
                    val cyl = (num - 258) / 3; val kind = listOf("신호 낮음", "신호 높음", "기여도·균형 이상")[(num - 261) % 3]
                    return "${cyl}번 실린더 인젝터 $kind"
                }
            }
        }
        dev.semanti.scan.core.data.ObdEx.get(c)?.title?.takeIf { it.isNotBlank() }?.let { return DtcKo.translate(it) }
        dev.semanti.scan.core.data.HkDtc.title(c, now)?.let { return it }
        dev.semanti.scan.core.data.MakerDtc.get(c, now)?.let { h -> return (if (h.exact) "" else "참고: ") + DtcKo.translate(h.title) }
        val sys = SYSTEM[c[0]] ?: "?"
        val second = c[1]
        // 두 번째 자리: 0 = 표준, 1 = 제조사, 2 = 표준(P)/제조사, 3 = 혼합
        val maker = second == '1' || (c[0] != 'P' && second == '2') || (c[0] == 'P' && second == '3' && n and 0x0FFF < 0x400)
        if (maker) return "$sys 제조사 전용 코드(제조사 자료로 확인)"
        val group = if (c[0] == 'P') when (c[2]) {
            '0', '1' -> "연료·공기 계량"; '2' -> "연료·공기(인젝터)"; '3' -> "점화·실화"; '4' -> "배출가스 보조 장치"
            '5' -> "차속·공회전·보조 입력"; '6' -> "제어기·출력 회로"; '7', '8', '9' -> "변속기"; 'A', 'B', 'C' -> "하이브리드·전동 구동"
            else -> "기타"
        } else sys
        return "$group 관련 표준 코드(설명 미등록)"
    }
}
