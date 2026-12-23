package dev.semanti.scan.core.uds

import dev.semanti.scan.core.obd.Dtc

/**
 * P·C·B·U 로 적지 않는 제조사 고유 고장 번호.
 *  - BMW·미니: 제어기 기록 그대로의 16진수. "BMW 480A12"(F 시리즈 이후) · "BMW 2A87"(E 시리즈)
 *  - 폭스바겐 그룹 2003~2012년 차: 다섯 자리 십진수 "VAG 01314". 엔진·변속기의 옛 번호(16384~)는 P코드로 바꿔 적어요(16684 = P0300)
 * 번호 앞의 두 글자는 정비 자료에서 찾을 때 어느 회사 번호인지 헷갈리지 않으려고 붙여요.
 */
object MakerCode {
    private val SHAPE = Regex("(BMW|VAG) ([0-9A-F]{4,6})")
    fun of(code: String): Pair<String, String>? = SHAPE.matchEntire(code.trim().uppercase().substringBefore('-'))?.let { it.groupValues[1] to it.groupValues[2] }

    fun bmw(vararg b: Int) = "BMW " + b.joinToString("") { "%02X".format(it) }

    /** @param engine 엔진·변속기 제어기인지(이쪽만 P코드 체계를 써요) */
    fun vag(hi: Int, lo: Int, engine: Boolean): String {
        val n = (hi shl 8) or lo
        return when {
            engine && n in 0x4000..0x4FFF -> "P%d%03d".format((n - 0x4000) / 1024, (n - 0x4000) % 1024)
            engine && n < 0x4000 -> Dtc.decode(hi, lo)
            else -> "VAG %05d".format(n)
        }
    }

    /** 폭스바겐 그룹 고장 종류(코드 뒤 두 자리, 십진수). 많이 보이는 것만 */
    private val VAG_KIND = mapOf(1 to "상한 넘음", 2 to "하한 아래", 3 to "기계적 고장", 4 to "신호·통신 없음", 5 to "기본 설정 안 됨", 6 to "신호 너무 큼", 7 to "신호 너무 작음", 8 to "신호가 맞지 않음", 9 to "단선 또는 접지 단락", 10 to "단선 또는 전원 단락",
        11 to "단선", 12 to "회로 전기 고장", 13 to "다른 제어기 고장코드 확인", 14 to "불량", 16 to "신호가 정상 범위 밖", 27 to "신호가 맞지 않음", 28 to "전원 단락", 29 to "접지 단락", 30 to "단선 또는 전원 단락", 31 to "단선 또는 접지 단락",
        32 to "저항 너무 큼", 33 to "저항 너무 작음", 36 to "단선", 37 to "불량", 49 to "통신 없음", 64 to "지금은 검사할 수 없음")
    fun vagKind(ftb: String?): String? = ftb?.toIntOrNull()?.let { VAG_KIND[it] }

    /** 폭스바겐 그룹에서 자주 보는 번호 */
    private val VAG_TEXT = mapOf(
        "00283" to "앞 왼쪽 휠속도센서(G47)", "00285" to "앞 오른쪽 휠속도센서(G45)", "00287" to "뒤 오른쪽 휠속도센서(G44)", "00290" to "뒤 왼쪽 휠속도센서(G46)", "00526" to "브레이크등 스위치(F)", "00532" to "배터리 전원 전압(B+)",
        "00668" to "차량 전원(단자 30)", "00778" to "조향각 센서(G85)", "00779" to "외기 온도 센서(G17)", "00819" to "에어컨 고압 센서(G65)", "00588" to "운전석 에어백 점화 회로(N95)", "00589" to "동승석 에어백 1 점화 회로(N131)",
        "00591" to "운전석 안전벨트 스위치(E24)", "00595" to "충돌 기록 저장됨", "01217" to "운전석 측면 에어백 점화 회로(N199)", "01218" to "동승석 측면 에어백 점화 회로(N200)", "01276" to "ABS 유압 펌프(V64)", "01130" to "ABS 작동 신호 이상",
        "01044" to "제어기 코딩이 틀림", "01314" to "엔진 제어기와 통신", "01315" to "변속기 제어기와 통신", "01316" to "ABS 제어기와 통신", "01317" to "계기판 제어기(J285)와 통신", "01321" to "에어백 제어기(J234)와 통신", "01299" to "게이트웨이(J533)",
        "01309" to "전동 조향 제어기(J500)와 통신", "01330" to "편의 장치 제어기(J393)와 통신", "01331" to "운전석 도어 제어기(J386)와 통신", "01332" to "동승석 도어 제어기(J387)와 통신", "01333" to "뒤 왼쪽 도어 제어기(J388)와 통신",
        "01334" to "뒤 오른쪽 도어 제어기(J389)와 통신", "01336" to "편의 장치 데이터 버스", "01312" to "구동 계통 데이터 버스", "01305" to "인포테인먼트 데이터 버스", "00466" to "조향 칼럼 제어기(J527)와 통신", "00457" to "중앙 전장 제어기(J519)와 통신",
        "00470" to "계기판 데이터 버스(한 선 작동)", "65535" to "제어기 내부 고장",
    )

    fun describe(code: String): String? = of(code)?.let { (maker, n) ->
        if (maker == "VAG") VAG_TEXT[n] ?: "폭스바겐 그룹 고유 번호(정비 자료에서 확인)" else "BMW 고유 번호(정비 자료에서 확인)"
    }
    /** 뜻이 앱 안에 있는 번호인지 */
    fun sure(code: String) = of(code)?.let { (m, n) -> m == "VAG" && n in VAG_TEXT } == true
}
