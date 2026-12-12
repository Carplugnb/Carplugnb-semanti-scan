package dev.semanti.scan.core.uds

/**
 * 11bit CAN 진단 주소 후보. 현대·기아 커뮤니티 자료(OBDb 등)에서 자주 보이는 것들이에요.
 * 차종·연식마다 다르니 "후보"일 뿐이고, ECU 찾기로 실제 응답을 확인해요.
 */
object EcuHints {
    data class Hint(val tx: Int, val name: String)
    val HKMC: List<Hint> = listOf(
        Hint(0x7E0, "엔진 ECM"), Hint(0x7E1, "변속기 TCM"), Hint(0x7E2, "하이브리드·VCU"), Hint(0x7E3, "모터 MCU"),
        Hint(0x7E4, "배터리 BMS"), Hint(0x7E5, "OBC·충전"), Hint(0x7D1, "ABS · ESC"), Hint(0x7D2, "에어백 SRS"),
        Hint(0x7D4, "전동 조향 MDPS"), Hint(0x7C6, "계기판"), Hint(0x7B3, "공조"), Hint(0x7A0, "바디 BCM"),
        Hint(0x770, "IGPM·정션박스"), Hint(0x7A5, "스마트키"), Hint(0x7C4, "주행 보조 카메라"), Hint(0x7D0, "레이더·SCC"),
        Hint(0x744, "EV 통합 제어"),
    )
    fun nameFor(tx: Int): String? = HKMC.firstOrNull { it.tx == tx }?.name
    /** 전체 훑기: 0x700~0x7F7 (7DF 기능 주소와 응답 대역 제외) */
    fun fullRange(): List<Int> = (0x700..0x7F7).filter { it != 0x7DF && it !in 0x7E8..0x7EF }
}
