package dev.semanti.scan.core.uds

import dev.semanti.scan.core.vehicle.Brand

/**
 * 11bit CAN 진단 주소 후보(제조사별). 커뮤니티에 공개된 자료에서 자주 보이는 것들이에요.
 * 차종·연식마다 다르니 "후보"일 뿐이고, ECU 찾기로 실제 응답을 확인해요.
 * rx 를 비우면 요청 주소 + 8.
 */
object EcuHints {
    data class Hint(val tx: Int, val name: String, val rx: Int? = null) { val rxId get() = rx ?: (tx + 8) }

    val HKMC: List<Hint> = listOf(
        Hint(0x7E0, "엔진 ECM"), Hint(0x7E1, "변속기 TCM"), Hint(0x7E2, "하이브리드·VCU"), Hint(0x7E3, "모터 MCU"),
        Hint(0x7E4, "배터리 BMS"), Hint(0x7E5, "OBC·충전"), Hint(0x7D1, "ABS · ESC"), Hint(0x7D2, "에어백 SRS"),
        Hint(0x7D4, "전동 조향 MDPS"), Hint(0x7C6, "계기판"), Hint(0x7B3, "공조"), Hint(0x7A0, "바디 BCM"),
        Hint(0x770, "IGPM·정션박스"), Hint(0x7A5, "스마트키"), Hint(0x7C4, "주행 보조 카메라"), Hint(0x7D0, "레이더·SCC"),
        Hint(0x744, "EV 통합 제어"),
    )
    /** 르노(르노코리아 포함): 응답은 대개 +0x20 */
    val RENAULT = listOf(
        Hint(0x7E0, "엔진"), Hint(0x7E1, "변속기"), Hint(0x740, "ABS · ESP", 0x760), Hint(0x752, "에어백", 0x772),
        Hint(0x745, "UCH(바디)", 0x765), Hint(0x743, "계기판", 0x763), Hint(0x742, "전동 조향", 0x762), Hint(0x744, "공조", 0x764),
        Hint(0x74D, "주차 보조", 0x76D), Hint(0x7BC, "EV 배터리(LBC)", 0x79C), Hint(0x7E4, "EV 제어(EVC)", 0x7EC),
    )
    /** GM(쉐보레·GM대우) GMLAN 물리 주소: 응답은 +0x400. 일부 바디 모듈은 싱글와이어 CAN이라 ELM327로는 안 보여요. */
    val GM = listOf(
        Hint(0x7E0, "엔진 ECM"), Hint(0x7E2, "변속기 TCM", 0x7EA), Hint(0x241, "바디 BCM", 0x641), Hint(0x243, "ABS EBCM", 0x643),
        Hint(0x247, "에어백 SDM", 0x647), Hint(0x24C, "계기판 IPC", 0x64C), Hint(0x242, "전동 조향", 0x642), Hint(0x251, "공조 HVAC", 0x651),
        Hint(0x244, "오디오", 0x644), Hint(0x24A, "주차 보조", 0x64A), Hint(0x7E4, "EV·하이브리드", 0x7EC),
    )
    /** 폭스바겐·아우디·스코다·세아트(UDS): 응답은 +0x6A */
    val VAG = listOf(
        Hint(0x7E0, "엔진(01)"), Hint(0x7E1, "변속기(02)"), Hint(0x713, "ABS(03)", 0x77D), Hint(0x715, "에어백(15)", 0x77F),
        Hint(0x712, "조향(44)", 0x77C), Hint(0x714, "계기판(17)", 0x77E), Hint(0x710, "게이트웨이(19)", 0x77A),
        Hint(0x70E, "중앙 전장(09)", 0x778), Hint(0x746, "공조(08)", 0x7B0), Hint(0x70A, "주차 보조(76)", 0x774), Hint(0x7E5, "EV 배터리(8C)", 0x7ED),
    )
    val TOYOTA = listOf(
        Hint(0x7E0, "엔진"), Hint(0x7E1, "변속기"), Hint(0x7E2, "하이브리드"), Hint(0x7B0, "ABS · VSC"), Hint(0x780, "에어백"),
        Hint(0x7C0, "계기판"), Hint(0x7A1, "전동 조향"), Hint(0x7C4, "공조"), Hint(0x750, "바디(게이트웨이)"),
    )
    val MERCEDES = listOf(
        Hint(0x7E0, "엔진"), Hint(0x7E1, "변속기"), Hint(0x4E0, "ESP", 0x5E0), Hint(0x4E4, "에어백", 0x5E4), Hint(0x4E1, "계기판", 0x5E1),
        Hint(0x4E2, "조향", 0x5E2), Hint(0x4E6, "공조", 0x5E6),
    )
    val GENERIC = listOf(Hint(0x7E0, "엔진"), Hint(0x7E1, "변속기"), Hint(0x7E2, "하이브리드·보조"))

    fun forBrand(b: Brand?): List<Hint> = when (b) {
        Brand.KIA, Brand.HYUNDAI, Brand.GENESIS -> HKMC
        Brand.RENAULT_KOREA -> RENAULT
        Brand.CHEVROLET -> GM
        Brand.AUDI, Brand.VOLKSWAGEN, Brand.PORSCHE -> VAG
        Brand.TOYOTA, Brand.LEXUS -> TOYOTA
        Brand.MERCEDES -> MERCEDES
        // 모르면 기본 + 현대·기아 후보(정밀 스캔 권장). 같은 주소가 겹치면 한 번만 물어요(엔진·변속기를 두 번 읽지 않게)
        else -> (GENERIC + HKMC).reversed().distinctBy { it.tx }.reversed()
    }
    /** 이 브랜드는 후보 목록만으로 부족해서 정밀 스캔(전체 훑기)을 권해요 */
    fun needsSweep(b: Brand?) = b !in setOf(Brand.KIA, Brand.HYUNDAI, Brand.GENESIS)

    private val ALL = (HKMC + RENAULT + GM + VAG + TOYOTA + MERCEDES)
    fun nameFor(tx: Int, brand: Brand? = null): String? = forBrand(brand).firstOrNull { it.tx == tx }?.name ?: ALL.firstOrNull { it.tx == tx }?.name

    /** 전체 훑기: 0x700~0x7F7 (7DF 기능 주소와 응답 대역 제외) */
    fun fullRange(): List<Int> = (0x700..0x7F7).filter { it != 0x7DF && it !in 0x7E8..0x7EF }

    /** 29bit CAN(ISO 15765-4) 흔한 대상 주소 */
    val ADDR29 = mapOf(0x10 to "엔진", 0x11 to "엔진 2", 0x17 to "계기판", 0x18 to "변속기", 0x28 to "ABS", 0x30 to "조향",
        0x40 to "바디", 0x58 to "에어백", 0x5D to "게이트웨이", 0x98 to "공조")

    /** BMW 확장 주소(6F1 + 대상 바이트). 응답은 0x600 + 대상. */
    val BMW = listOf(0x12 to "엔진 DME", 0x18 to "변속기 EGS", 0x29 to "DSC", 0x01 to "에어백 ACSM", 0x40 to "바디 FEM/CAS",
        0x60 to "계기판 KOMBI", 0x30 to "조향 EPS", 0x78 to "공조 IHKA", 0x72 to "라이트 FRM", 0x10 to "게이트웨이 ZGW")
}
