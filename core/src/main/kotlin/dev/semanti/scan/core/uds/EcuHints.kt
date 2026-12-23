package dev.semanti.scan.core.uds

import dev.semanti.scan.core.vehicle.Brand

/**
 * 제조사별 진단 주소 후보. 공개 자료에서 확인한 것들이에요.
 *  - opendbc (commaai, MIT): 제조사마다 응답 주소가 얼마나 떨어져 있는지, 주행 보조·조향·브레이크·에어백 제어기 주소
 *  - OBDb (CC BY-SA 4.0): 실제 차가 답한 제어기 주소와 종류
 *  - OVMS (MIT): 전기차 제어기 주소
 * 차종·연식마다 다르니 '후보'일 뿐이고, 검색할 때 실제로 답하는지 확인해요.
 */
object EcuHints {
    /**
     * @param rx 비우면 [Route.rxOf] 가 정하는 응답 주소
     * @param sure 이 제조사에서 확인한 이름인지. 아니면 다른 제조사들이 흔히 그 자리에 두는 것이라, 검색에서 만나면 제어기에 스스로 이름을 물어봐요
     */
    data class Hint(val tx: Int, val name: String, val rx: Int? = null, val sure: Boolean = true) {
        val hex: String get() = "%03X".format(tx)
        val rxId: Int get() = rx ?: Route.rxOf(hex).toInt(16)
    }

    /**
     * 같은 방식으로 묻는 제어기 묶음.
     * @param tryFirst 앞에서 이만큼 물어 아무도 답하지 않으면 이 차가 안 쓰는 방식으로 보고 나머지는 묻지 않아요. 0 이면 다 물어요
     */
    class Family(val hints: List<Hint>, val tryFirst: Int = 0)

    private fun off(d: Int, vararg h: Pair<Int, String>) = h.map { (tx, n) -> Hint(tx, n, tx + d) }
    private fun guess(d: Int, vararg h: Pair<Int, String>) = off(d, *h).map { it.copy(sure = false) }
    private fun x29(vararg h: Pair<Int, String>, prefix: Int = 0x18DA) = h.map { (a, n) -> Hint((prefix shl 16) or (a shl 8) or 0xF1, n) }
    private fun ext(id: Int, vararg h: Pair<Int, String>) = h.map { (a, n) -> Hint((id shl 8) or a, n) }

    // ───────── 한국
    val HKMC: List<Hint> = off(8,
        0x7E0 to "엔진 ECM", 0x7E1 to "변속기 TCM", 0x7E2 to "하이브리드·VCU", 0x7E3 to "모터 MCU", 0x7E4 to "배터리 BMS", 0x7E5 to "OBC·충전", 0x7D1 to "ABS · ESC", 0x7D2 to "에어백 SRS",
        0x7D4 to "전동 조향 MDPS", 0x7C6 to "계기판", 0x7B3 to "공조", 0x7A0 to "바디 BCM", 0x770 to "IGPM·정션박스", 0x7A5 to "스마트키", 0x7C4 to "주행 보조 카메라", 0x7D0 to "레이더·SCC",
        0x744 to "EV 통합 제어", 0x7D6 to "타이어 공기압 TPMS", 0x730 to "주행 보조 제어기", 0x7B7 to "코너 레이더", 0x7B1 to "주차 보조 제어기")

    // ───────── 르노 · 닛산 · 미쓰비시 (응답은 대개 +0x20)
    val RENAULT = off(8, 0x7E0 to "엔진", 0x7E1 to "변속기", 0x7E4 to "EV 제어(EVC)") + off(0x20,
        0x740 to "ABS · ESP", 0x752 to "에어백", 0x745 to "바디(UCH)", 0x743 to "계기판", 0x742 to "전동 조향", 0x744 to "공조", 0x74D to "엔진룸 전장", 0x74E to "주차 보조", 0x747 to "내비·오디오",
        0x748 to "사륜구동", 0x79B to "구동 배터리(LBC)") + listOf(Hint(0x792, "충전기", 0x793), Hint(0x75A, "구동 모터", 0x77E))
    private val NISSAN = off(8, 0x7E0 to "엔진", 0x7E1 to "변속기") + off(0x20,
        0x740 to "ABS · VDC", 0x752 to "에어백", 0x745 to "바디 BCM", 0x743 to "계기판", 0x742 to "전동 조향", 0x744 to "공조", 0x748 to "사륜구동", 0x758 to "타이어 공기압", 0x707 to "주행 보조 카메라",
        0x74D to "엔진룸 전장(IPDM)", 0x747 to "내비·오디오", 0x79B to "구동 배터리", 0x79D to "변속 레버") +
        listOf(Hint(0x797, "EV 제어(VCM)", 0x79A), Hint(0x792, "충전기", 0x793), Hint(0x784, "인버터", 0x78C), Hint(0x723, "크루즈·주행 보조", 0x735))
    /** 2019년 무렵부터 르노·닛산·미쓰비시가 같이 쓰는 29비트 주소 */
    private val ALLIANCE29 = x29(0x15 to "엔진", 0xDA to "EV 제어", 0xDB to "구동 배터리", 0xD0 to "게이트웨이", 0x18 to "변속기", 0x2D to "ABS", 0xDF to "구동 모터")
    private val MITSUBISHI = off(8, 0x7E0 to "엔진", 0x7E1 to "변속기", 0x7E2 to "사륜구동") + off(1,
        0x784 to "ABS · ASC", 0x7A0 to "바디(ETACS)", 0x782 to "계기판", 0x773 to "타이어 공기압", 0x688 to "공조", 0x7B6 to "구동력 제어(사륜)", 0x718 to "크루즈·레이더", 0x761 to "구동 배터리",
        0x751 to "EV 제어", 0x753 to "앞 구동 모터", 0x755 to "뒤 구동 모터", 0x765 to "충전기", 0x724 to "공조 압축기")
    private val MITSUBISHI_OLD = listOf(Hint(0x620, "바디(ETACS)", 0x504), Hint(0x6A0, "계기판", 0x514), Hint(0x688, "공조", 0x511), Hint(0x600, "스마트키(KOS)", 0x500))

    // ───────── 토요타 · 스바루 · 혼다 · 스즈키
    val TOYOTA = off(8,
        0x7E0 to "엔진", 0x700 to "엔진(신형)", 0x7E1 to "변속기", 0x701 to "변속기(신형)", 0x7E2 to "하이브리드", 0x7D2 to "하이브리드(신형)", 0x7B0 to "ABS · VSC", 0x730 to "전동 브레이크", 0x780 to "에어백",
        0x784 to "승객 감지", 0x7A1 to "전동 조향", 0x7A0 to "전동 조향 2", 0x7B3 to "조향각 센서", 0x7C0 to "계기판", 0x7C4 to "공조", 0x750 to "바디(게이트웨이)", 0x7E3 to "구동 배터리", 0x747 to "구동 배터리(신형)",
        0x745 to "플러그인 충전", 0x791 to "주행 보조 제어기", 0x753 to "타이어 공기압(신형)", 0x7B1 to "사륜구동", 0x7D0 to "내비·오디오")
    /** 750 뒤에 있는 제어기(확장 주소) */
    private val TOYOTA_SUB = ext(0x750, 0x40 to "바디 BCM", 0x5F to "중앙 게이트웨이", 0x2A to "타이어 공기압 TPMS", 0x2C to "전동 주차 브레이크", 0x0F to "전방 레이더", 0x6D to "전방 카메라", 0xC7 to "텔레매틱스")
    private val SUBARU = off(8, 0x7E0 to "엔진", 0x7A2 to "엔진(신형)", 0x7E1 to "변속기", 0x7A3 to "변속기(신형)", 0x7B0 to "ABS · VDC", 0x746 to "전동 조향", 0x780 to "에어백", 0x787 to "아이사이트 카메라",
        0x7C0 to "계기판", 0x7C4 to "공조", 0x753 to "타이어 공기압", 0x7E6 to "구동 모터", 0x7E7 to "하이브리드", 0x7E3 to "구동 배터리")
    private val HONDA = x29(0x10 to "엔진(PGM-FI)", 0x0E to "엔진(신형)", 0x11 to "하이브리드·엔진 2", 0x1E to "변속기", 0x1D to "변속기 2", 0x28 to "ABS · VSA", 0x2B to "전동 브레이크 부스터", 0x2A to "전동 주차 브레이크", 0x30 to "전동 조향 EPS",
        0x53 to "에어백 SRS", 0x60 to "계기판", 0x40 to "바디", 0x26 to "타이어 공기압 TPMS", 0xB0 to "전방 레이더", 0xB5 to "전방 카메라", 0x0B to "변속 레버", 0x61 to "헤드업 디스플레이", 0xEF to "게이트웨이",
        0x01 to "구동 배터리", 0x15 to "충전기", 0x16 to "구동 배터리 2", 0x17 to "구동 모터")
    private val SUZUKI = off(8, 0x7E0 to "엔진", 0x7E1 to "변속기", 0x7E2 to "하이브리드", 0x7B0 to "ABS · ESP", 0x780 to "에어백", 0x7A1 to "전동 조향", 0x7C0 to "계기판", 0x7C4 to "공조", 0x750 to "바디", 0x7E3 to "구동 배터리")

    // ───────── 포드 계열(마쓰다 · 재규어랜드로버 · 2007~2018년 볼보도 같은 번호 체계)
    private val FORD = off(8,
        0x7E0 to "엔진 PCM", 0x7E1 to "변속기", 0x760 to "ABS", 0x737 to "에어백 RCM", 0x726 to "바디 BCM", 0x720 to "계기판", 0x730 to "전동 조향", 0x716 to "게이트웨이", 0x733 to "공조", 0x706 to "전방 카메라", 0x764 to "전방 레이더",
        0x732 to "변속 레버", 0x724 to "조향 칼럼 전장", 0x736 to "주차 보조", 0x751 to "타이어·키 수신기", 0x703 to "사륜구동(AWD)", 0x761 to "사륜구동(4X4)", 0x7D0 to "싱크·오디오 화면", 0x727 to "오디오", 0x754 to "텔레매틱스",
        0x740 to "운전석 도어", 0x741 to "동승석 도어", 0x744 to "운전석 시트", 0x775 to "전동 트렁크", 0x734 to "전조등", 0x765 to "승객 감지", 0x7C4 to "후측방 레이더(좌)", 0x7C6 to "후측방 레이더(우)",
        0x791 to "트레일러", 0x792 to "험로 제어", 0x7E4 to "구동 배터리", 0x7E2 to "충전기", 0x7E6 to "하이브리드 구동 제어", 0x746 to "DC-DC 변환기")
    private val MAZDA = off(8,
        0x7E0 to "엔진 PCM", 0x7E1 to "변속기", 0x760 to "ABS · DSC", 0x737 to "에어백", 0x726 to "바디", 0x720 to "계기판", 0x730 to "전동 조향", 0x731 to "스마트키·시동", 0x733 to "공조", 0x706 to "전방 카메라", 0x764 to "전방 레이더",
        0x761 to "사륜구동", 0x736 to "주차 보조", 0x751 to "타이어·키 수신기", 0x7C4 to "후측방 레이더(좌)", 0x7C6 to "후측방 레이더(우)", 0x727 to "오디오", 0x775 to "전동 트렁크", 0x7E4 to "구동 배터리", 0x7E3 to "구동 모터")
    private val MAZDA_NEW = off(0x80, 0x620 to "엔진·배터리 제어", 0x621 to "변속기·구동 제어", 0x600 to "타이어·차륜 제어")
    private val JLR = off(8,
        0x7E0 to "엔진 PCM", 0x7E1 to "변속기", 0x760 to "ABS", 0x737 to "에어백", 0x726 to "바디", 0x720 to "계기판", 0x730 to "전동 조향", 0x716 to "게이트웨이", 0x710 to "게이트웨이 2", 0x733 to "공조", 0x732 to "변속 레버", 0x795 to "사륜구동(트랜스퍼)",
        0x792 to "험로 제어", 0x7D3 to "에어 서스펜션", 0x751 to "타이어 공기압", 0x764 to "크루즈·레이더", 0x736 to "주차 보조", 0x740 to "운전석 도어", 0x741 to "동승석 도어", 0x754 to "텔레매틱스", 0x7E4 to "구동 배터리", 0x7E5 to "충전기", 0x7E6 to "구동 모터")
    private val VOLVO_P3 = off(8,
        0x7E0 to "엔진 ECM", 0x7E1 to "변속기", 0x760 to "ABS · 브레이크", 0x737 to "에어백", 0x726 to "바디(CEM)", 0x720 to "계기판", 0x730 to "전동 조향", 0x733 to "공조", 0x764 to "전방 감지", 0x736 to "주차 보조", 0x740 to "운전석 도어",
        0x741 to "동승석 도어", 0x775 to "전동 트렁크", 0x791 to "트레일러", 0x795 to "사륜구동", 0x7E3 to "구동 모터", 0x7E4 to "구동 배터리")
    /** 볼보·폴스타 (2015~): 29비트 1DD0 [영역][제어기] */
    private val VOLVO_SPA = listOf(0x1630 to "엔진·구동 제어", 0x1A01 to "바디(CEM)", 0x1631 to "브레이크", 0x1632 to "변속기", 0x1601 to "섀시 제어", 0x1602 to "섀시 제어 2", 0x1635 to "구동 배터리", 0x1634 to "충전기", 0x1637 to "구동 모터", 0x1638 to "구동 모터 2",
        0x1692 to "시동 발전기", 0x1A11 to "공조", 0x1801 to "계기판·인포테인먼트").map { (a, n) -> Hint(0x1DD00000 or a, n) }

    // ───────── 폭스바겐 그룹 (응답은 +0x6A)
    val VAG = off(8, 0x7E0 to "엔진(01)", 0x7E1 to "변속기(02)", 0x7E5 to "구동 배터리(8C)", 0x7E6 to "구동 모터(51)") + off(0x6A,
        0x713 to "ABS(03)", 0x715 to "에어백(15)", 0x712 to "조향(44)", 0x714 to "계기판(17)", 0x710 to "게이트웨이(19)", 0x70E to "중앙 전장(09)", 0x746 to "공조(08)", 0x70A to "주차 보조(76)", 0x70C to "조향 칼럼(16)",
        0x732 to "스마트키·시동(05)", 0x70F to "사륜구동(22)", 0x74F to "전방 카메라(A5)", 0x757 to "전방 레이더(13)", 0x74A to "운전석 도어(42)", 0x74B to "동승석 도어(52)", 0x773 to "오디오 화면(5F)", 0x767 to "텔레매틱스(75)",
        0x70B to "타이어 공기압(65)", 0x744 to "충전기(C6)", 0x765 to "충전 관리")
    /** 폭스바겐 그룹 전기차(MEB): 29비트 17FC00xx → 17FE00xx */
    private val VAG29 = listOf(0x76 to "구동 제어", 0x7B to "구동 배터리(8C)", 0x7C to "구동 모터(51)", 0x77 to "구동 제어 2", 0xB9 to "충전기(C6)").map { (a, n) -> Hint(0x17FC0000 or a, n) }
    /** 폭스바겐 그룹 TP 2.0 (대략 2003~2012년). 나머지 번호는 [Tp20] 이 훑고, 이름은 제어기가 알려 주는 부품 이름으로 정해요 */
    private val VAG_TP20 = listOf(0x01 to "엔진(01)", 0x1F to "게이트웨이(19)", 0x02 to "변속기(02)", 0x03 to "ABS(03)", 0x05 to "에어백(15)", 0x07 to "계기판(17)", 0x09 to "전동 조향(44)").map { (a, n) -> Hint(0x20000 or a, n) }

    // ───────── GM
    /** GMLAN(대략 2004~2019년): 응답은 +0x400. 일부 바디 제어기는 선 하나짜리 CAN 에 있어서 이 어댑터로는 안 보여요 */
    val GM = off(8, 0x7E0 to "엔진 ECM", 0x7E2 to "변속기 TCM", 0x7E1 to "하이브리드", 0x7E4 to "EV·하이브리드", 0x7E7 to "구동 배터리", 0x7E6 to "전동 브레이크", 0x760 to "ABS(신형)") + off(0x400,
        0x241 to "바디 BCM", 0x243 to "ABS EBCM", 0x247 to "에어백 SDM", 0x24C to "계기판 IPC", 0x242 to "전동 조향", 0x251 to "공조 HVAC", 0x244 to "오디오", 0x24A to "주차 보조", 0x24B to "전방 카메라")
    private val GM29 = x29(0x11 to "엔진 ECM", 0x18 to "변속기 TCM", 0x28 to "ABS", 0x40 to "바디 BCM", 0x1A to "계기판", 0x17 to "구동 모터", 0x1D to "구동 모터 2", 0xCB to "구동 배터리", 0x30 to "전동 조향", 0x58 to "에어백", prefix = 0x14DA)

    // ───────── 스텔란티스
    /** 푸조·시트로엥 계열(2017년 이후 오펠 포함): 응답은 -0x20 또는 -0x100 */
    private val PSA = off(-0x20, 0x6A8 to "엔진", 0x6AD to "ABS · ESP", 0x6A9 to "변속기", 0x6B5 to "전동 조향", 0x6B6 to "전방 레이더·카메라", 0x6B4 to "구동 배터리", 0x6A2 to "EV 차량 제어", 0x6A6 to "구동 모터", 0x6AF to "타이어 공기압", 0x6B8 to "서스펜션", 0x6B7 to "전조등") +
        off(-0x100, 0x752 to "바디(BSI)", 0x744 to "에어백", 0x75F to "계기판", 0x76D to "공조", 0x742 to "조향 칼럼 스위치", 0x75D to "주차 보조", 0x765 to "화면", 0x764 to "내비·텔레매틱스", 0x74B to "문 제어", 0x75C to "경보 장치")
    /** 크라이슬러·지프·피아트 계열: 응답은 -0x280 */
    private val FCA = off(8, 0x7E0 to "엔진 PCM", 0x7E1 to "변속기", 0x7E2 to "하이브리드") + off(-0x280, 0x747 to "ABS", 0x744 to "에어백", 0x740 to "바디 BCM", 0x742 to "계기판", 0x75A to "전동 조향", 0x761 to "전동 조향 2", 0x753 to "전방 레이더", 0x7AB to "오디오 화면")
    private val FCA29 = x29(0x10 to "엔진", 0x18 to "변속기", 0x28 to "ABS", 0x40 to "바디 BCM", 0x60 to "계기판", 0x30 to "전동 조향", 0xC0 to "에어백", 0xC7 to "타이어·키 수신기", 0x42 to "하이브리드 제어", 0x44 to "구동 배터리")

    // ───────── BMW · 벤츠
    /** BMW·미니·롤스로이스: 6F1 확장 주소. 응답은 0x600 + 제어기 번호 */
    val BMW = ext(0x6F1, 0x12 to "엔진 DME", 0x18 to "변속기 EGS", 0x29 to "ABS · DSC", 0x01 to "에어백 ACSM", 0x40 to "바디 FEM·CAS", 0x60 to "계기판", 0x30 to "전동 조향 EPS", 0x78 to "공조 IHKA", 0x72 to "라이트·바디 FRM·REM", 0x10 to "게이트웨이 ZGW",
        0x00 to "정션박스 JBE", 0x56 to "지붕 전장 FZD", 0x63 to "오디오 화면", 0x1C to "섀시 통합 제어 ICM", 0x2A to "주차 브레이크 EMF", 0x19 to "사륜구동 VTG", 0x5D to "전방 카메라 KAFAS", 0x5E to "변속 레버 GWS", 0x21 to "크루즈 레이더 ACC",
        0x64 to "주차 보조 PDC", 0x6D to "운전석 시트", 0x6E to "동승석 시트", 0x61 to "텔레매틱스 ATM", 0x67 to "아이드라이브 조작기", 0x37 to "앰프", 0x17 to "연료 펌프 EKPS", 0x07 to "구동 배터리 SME", 0x1A to "구동 모터 EME", 0x14 to "충전기 KLE", 0x15 to "EV 차량 제어")
    private val MERCEDES = off(8, 0x7E0 to "엔진", 0x7E1 to "변속기", 0x7E2 to "하이브리드·모터", 0x7E5 to "구동 배터리") + listOf(Hint(0x624, "구동 배터리·충전", 0x5A4), Hint(0x662, "차량 제어", 0x5E2), Hint(0x60A, "계기판", 0x481), Hint(0x61A, "충전기", 0x483))
    /** 벤츠: 60A→481, 61A→483, 622→484 로 확인된 규칙(602+8n → 480+n)의 나머지 자리. 이름은 제어기에 물어 정해요 */
    private val MERCEDES_ROW = (0 until 32).map { n -> Hint(0x602 + 8 * n, "제어기 %03X".format(0x602 + 8 * n), 0x480 + n) }.filter { h -> MERCEDES.none { it.tx == h.tx } }

    // ───────── 중국 등
    private val BYD = off(8, 0x7E0 to "엔진", 0x7E2 to "하이브리드 제어", 0x7E3 to "구동 모터", 0x7E7 to "구동 배터리", 0x781 to "배터리 관리", 0x782 to "차량 제어", 0x783 to "섀시 제어", 0x743 to "바디", 0x762 to "배터리 감지", 0x797 to "충전기")
    private val SAIC = off(8, 0x7E0 to "엔진", 0x7E1 to "변속기", 0x7E3 to "구동 모터", 0x7E5 to "구동 배터리", 0x7E4 to "충전기", 0x7E2 to "하이브리드 제어", 0x710 to "게이트웨이", 0x721 to "전동 조향", 0x724 to "타이어 공기압", 0x740 to "바디 BCM", 0x745 to "운전석 도어",
        0x750 to "공조", 0x760 to "계기판", 0x733 to "전방 카메라", 0x734 to "전방 레이더", 0x781 to "배터리 관리", 0x785 to "DC-DC 변환기")
    private val MAXUS = off(8, 0x7E0 to "엔진", 0x7E1 to "변속기", 0x7E3 to "차량 제어") + off(0x80, 0x700 to "차량 제어(신형)", 0x748 to "구동 배터리")
    private val GWM = off(8, 0x7E0 to "엔진", 0x7E1 to "변속기", 0x7E2 to "하이브리드 제어") + off(0x40, 0x78B to "구동 배터리", 0x787 to "구동 모터", 0x763 to "공조", 0x76C to "타이어 공기압", 0x782 to "차량 제어")
    private val GAC = off(8, 0x7E0 to "엔진", 0x7E1 to "변속기", 0x7E2 to "구동 배터리", 0x7E3 to "차량 제어", 0x7E4 to "구동 모터") + off(0x80, 0x720 to "바디")
    private val CHANGAN = off(8, 0x7E0 to "엔진", 0x7E1 to "변속기", 0x780 to "ABS", 0x7A1 to "구동 배터리")
    private val RIVIAN = off(0x40, 0x733 to "전동 조향")

    /** 어느 제조사인지 모를 때: 표준 주소 + 여러 제조사가 같이 쓰는 주소(응답 +8) */
    val GENERIC = off(8, 0x7E0 to "엔진", 0x7E1 to "변속기") + guess(8, 0x7E2 to "하이브리드·보조", 0x7E3 to "구동 모터", 0x7E4 to "구동 배터리", 0x7E5 to "충전기")
    private val COMMON = guess(8, 0x760 to "ABS", 0x737 to "에어백", 0x726 to "바디", 0x720 to "계기판", 0x730 to "전동 조향", 0x733 to "공조", 0x716 to "게이트웨이", 0x7B0 to "ABS", 0x780 to "에어백", 0x7C0 to "계기판", 0x7A1 to "전동 조향",
        0x7D1 to "ABS · ESC", 0x7D2 to "에어백", 0x7D4 to "전동 조향", 0x7C6 to "계기판", 0x7A0 to "바디", 0x770 to "정션박스", 0x7B3 to "공조")

    /** 제조사 → 물어볼 묶음(순서대로) */
    fun families(b: Brand?): List<Family> = when (b) {
        Brand.KIA, Brand.HYUNDAI, Brand.GENESIS -> listOf(Family(HKMC))
        Brand.RENAULT_KOREA, Brand.RENAULT, Brand.DACIA, Brand.ALPINE -> listOf(Family(RENAULT), Family(ALLIANCE29, 3))
        Brand.NISSAN, Brand.INFINITI -> listOf(Family(NISSAN), Family(ALLIANCE29, 4))
        Brand.MITSUBISHI -> listOf(Family(MITSUBISHI), Family(MITSUBISHI_OLD, 2), Family(NISSAN.drop(2), 4), Family(ALLIANCE29, 3))
        Brand.TOYOTA, Brand.LEXUS, Brand.DAIHATSU, Brand.PERODUA -> listOf(Family(TOYOTA), Family(TOYOTA_SUB, 3))
        Brand.SUBARU -> listOf(Family(SUBARU), Family(TOYOTA_SUB, 2))
        Brand.SUZUKI -> listOf(Family(SUZUKI))
        Brand.HONDA, Brand.ACURA -> listOf(Family(HONDA), Family(GM29, 2))
        Brand.FORD, Brand.LINCOLN -> listOf(Family(FORD))
        Brand.MAZDA -> listOf(Family(MAZDA), Family(MAZDA_NEW, 2), Family(TOYOTA.drop(2), 6))
        Brand.LAND_ROVER, Brand.JAGUAR -> listOf(Family(JLR))
        Brand.VOLVO, Brand.POLESTAR -> listOf(Family(VOLVO_P3, 6), Family(VOLVO_SPA, 3))
        Brand.AUDI, Brand.VOLKSWAGEN, Brand.PORSCHE, Brand.SKODA, Brand.SEAT, Brand.CUPRA, Brand.BENTLEY, Brand.LAMBORGHINI -> listOf(Family(VAG), Family(VAG_TP20, 3), Family(VAG29, 2))
        Brand.CHEVROLET, Brand.CADILLAC, Brand.GMC, Brand.BUICK, Brand.HOLDEN, Brand.PONTIAC, Brand.SATURN, Brand.HUMMER -> listOf(Family(GM), Family(GM29, 3))
        Brand.OPEL, Brand.SAAB -> listOf(Family(GM), Family(PSA, 4), Family(GM29, 2))
        Brand.PEUGEOT, Brand.CITROEN, Brand.DS -> listOf(Family(PSA), Family(MITSUBISHI, 4), Family(GENERIC))
        Brand.JEEP, Brand.CHRYSLER, Brand.DODGE, Brand.RAM -> listOf(Family(FCA), Family(FCA29, 3))
        Brand.FIAT, Brand.ALFA_ROMEO, Brand.LANCIA, Brand.ABARTH, Brand.MASERATI -> listOf(Family(FCA29, 4), Family(FCA), Family(PSA, 4))
        Brand.BMW, Brand.MINI, Brand.ROLLS_ROYCE -> listOf(Family(BMW), Family(GENERIC, 1))
        Brand.MERCEDES, Brand.SMART -> listOf(Family(MERCEDES), Family(MERCEDES_ROW)) + if (b == Brand.SMART) listOf(Family(RENAULT, 4)) else emptyList()
        Brand.BYD -> listOf(Family(BYD))
        Brand.MG, Brand.ROEWE -> listOf(Family(SAIC))
        Brand.MAXUS -> listOf(Family(MAXUS))
        Brand.GREAT_WALL -> listOf(Family(GWM))
        Brand.GAC -> listOf(Family(GAC))
        Brand.CHANGAN -> listOf(Family(CHANGAN))
        Brand.RIVIAN -> listOf(Family(RIVIAN), Family(COMMON))
        // 자료가 없는 제조사: 표준 주소와 흔한 주소를 묻고, 처음 한 번은 전체를 훑어요
        else -> listOf(Family(GENERIC), Family(COMMON))
    }

    /** 이 제조사에서 물어볼 주소 전부. 같은 주소가 겹치면 먼저 나온 이름을 써요 */
    fun forBrand(b: Brand?): List<Hint> = byBrand.getOrPut(b?.name ?: "") { families(b).flatMap { it.hints }.distinctBy { it.tx } }
    private val byBrand = java.util.concurrent.ConcurrentHashMap<String, List<Hint>>()
    /** 검색하기 전에 화면에 늘어놓을 제어기: 이 제조사에서 가장 흔한 방식 한 묶음. 나머지는 검색해서 만난 것만 보여요 */
    fun shownFor(b: Brand?): List<Hint> = families(b).first().hints

    /** 주소 자료가 충분한 제조사. 나머지는 처음 검색할 때 주소 전체를 훑어서 그 차의 제어기를 찾아 기억해요 */
    private val KNOWN = setOf(Brand.KIA, Brand.HYUNDAI, Brand.GENESIS, Brand.RENAULT_KOREA, Brand.RENAULT, Brand.DACIA, Brand.NISSAN, Brand.INFINITI, Brand.MITSUBISHI, Brand.TOYOTA, Brand.LEXUS, Brand.HONDA, Brand.ACURA, Brand.FORD, Brand.LINCOLN, Brand.MAZDA,
        Brand.LAND_ROVER, Brand.JAGUAR, Brand.VOLVO, Brand.POLESTAR, Brand.AUDI, Brand.VOLKSWAGEN, Brand.PORSCHE, Brand.SKODA, Brand.SEAT, Brand.CUPRA, Brand.BENTLEY, Brand.LAMBORGHINI, Brand.CHEVROLET, Brand.CADILLAC, Brand.GMC, Brand.BUICK, Brand.HOLDEN,
        Brand.OPEL, Brand.PEUGEOT, Brand.CITROEN, Brand.DS, Brand.JEEP, Brand.CHRYSLER, Brand.DODGE, Brand.RAM, Brand.FIAT, Brand.ALFA_ROMEO, Brand.LANCIA, Brand.ABARTH, Brand.MASERATI, Brand.BMW, Brand.MINI, Brand.ROLLS_ROYCE, Brand.MERCEDES, Brand.SMART, Brand.MG)
    fun needsSweep(b: Brand?) = b !in KNOWN
    /** 표준 OBD 는 K라인인데 제어기는 CAN 에 있는 차를 만든 제조사(2000년대 폭스바겐 그룹 등). 이런 차는 CAN 으로도 물어봐요 */
    fun canBesideKline(b: Brand?) = b != null && families(b).any { f -> f.hints.any { Route.of(it.hex) == Route.TP20 } } || b == Brand.BMW || b == Brand.MINI || b == Brand.MERCEDES || b == Brand.OPEL || b == Brand.PEUGEOT || b == Brand.CITROEN || b == Brand.RENAULT

    private val ALL by lazy { Brand.entries.flatMap { forBrand(it) }.distinctBy { it.tx } }
    fun hintFor(tx: Int, brand: Brand?): Hint? = forBrand(brand).firstOrNull { it.tx == tx }
    /** 이 주소의 제어기 이름. 제조사를 알면 그 제조사 목록에서만 찾아요 — 같은 번호를 회사마다 다른 데 써서 남의 이름을 붙이면 틀려요 */
    fun nameFor(tx: Int, brand: Brand? = null): String? = hintFor(tx, brand)?.name ?: if (brand == null || brand == Brand.OTHER) ALL.firstOrNull { it.tx == tx }?.name else null

    /** 이름으로 본 엔진 제어기인지. 제조사마다 주소가 달라요(혼다 18DA10F1, BMW 6F112, 푸조 6A8). '엔진룸 전장'은 아니에요 */
    fun isEngine(tx: Int, brand: Brand? = null): Boolean = nameFor(tx, brand)?.let { it.startsWith("엔진") && !it.startsWith("엔진룸") } == true
    private val AIR = Regex("에어백|승객 감지")
    private val AIR_ANY: Set<Int> by lazy { Brand.entries.flatMap { forBrand(it) }.filter { AIR.containsMatchIn(it.name) }.map { it.tx }.toSet() }
    /** 에어백 쪽 제어기인지(강제구동·부가기능을 막을 때 써요). 제조사를 모르면 어느 한 곳에서라도 에어백인 주소는 에어백으로 봐요 */
    fun isAirbag(tx: String, brand: Brand?): Boolean { val t = tx.toIntOrNull(16) ?: return false
        return if (brand == null || brand == Brand.OTHER) t in AIR_ANY else hintFor(t, brand)?.let { AIR.containsMatchIn(it.name) } == true }

    /** 표준 OBD 로도 고장코드를 알려 주는 구동 쪽 제어기(엔진·변속기)의 이름인지 */
    fun isDrive(name: String): Boolean = name.startsWith("엔진") && !name.startsWith("엔진룸") || name.startsWith("변속기")

    /** 전체 훑기: 0x700~0x7F7 (7DF 단체 주소와 응답 대역 제외). 진단용으로 비워 두는 자리라 물어도 차가 헷갈리지 않아요 */
    fun fullRange(): List<Int> = (0x700..0x7F7).filter { it != 0x7DF && it !in 0x7E8..0x7EF }

    /** 29bit CAN(ISO 15765-4) 흔한 대상 주소 */
    val ADDR29 = mapOf(0x10 to "엔진", 0x11 to "엔진 2", 0x17 to "계기판", 0x18 to "변속기", 0x28 to "ABS", 0x30 to "조향",
        0x40 to "바디", 0x58 to "에어백", 0x5D to "게이트웨이", 0x98 to "공조")
}
