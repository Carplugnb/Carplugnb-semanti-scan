package dev.semanti.scan.core.vehicle

/**
 * 정밀 차종 목록: 제조사 → 차종 → 세대(코드·생산 연식) → 엔진(연료·배기량·기통·엔진 이름). 여기에 없는 세계 차종은 [WorldCatalog] 에서 이어져요.
 * 공개된 국내 판매 제원을 바탕으로 2010년 전후 이후 주력 차종 위주로 넣었어요. 빠지거나 틀린 건 '직접 입력'으로 고쳐 쓰면
 * 그 차대번호(VIN) 앞자리와 같이 이 기기에 기억돼요(VinBook).
 */
data class Engine(val label: String, val fuel: String, val displacementL: Double?, val cylinders: Int?, val code: String = "") {
    val title get() = label + if (code.isNotBlank()) " · $code" else ""
}
/** @param truck 24V 상용차인지(배터리 두 개 직렬). 진단기 전원·전압 기준·통신 방식 찾기가 달라져요 */
data class Generation(val brand: Brand, val model: String, val code: String, val from: Int, val to: Int?, val engines: List<Engine>, val truck: Boolean = false) {
    val years get() = "$from~" + (to?.toString() ?: "")
    val label get() = "$code ($years)"
    fun covers(year: Int) = year >= from && (to == null || year <= to)
}

object Catalog {
    /** 배기량 한 자리. 이 목록은 앱이 켜질 때 열려서, 느린 String.format 을 수백 번 부르지 않아요 */
    private fun one(l: Double): String { val t = Math.round(l * 10).toInt(); return "${t / 10}.${t % 10}" }
    private fun g(b: Brand, model: String, code: String, from: Int, to: Int?, vararg e: Engine) = Generation(b, model, code, from, to, e.toList())
    private fun v24(b: Brand, model: String, code: String, from: Int, to: Int?, vararg e: Engine) = Generation(b, model, code, from, to, e.toList(), truck = true)
    private fun gas(l: Double, cyl: Int = 4, code: String = "", label: String? = null) = Engine(label ?: "가솔린 ${one(l)}", "가솔린", l, cyl, code)
    private fun turbo(l: Double, cyl: Int = 4, code: String = "") = Engine("가솔린 ${one(l)} 터보", "가솔린", l, cyl, code)
    private fun diesel(l: Double, cyl: Int = 4, code: String = "") = Engine("디젤 ${one(l)}", "디젤", l, cyl, code)
    private fun lpg(l: Double, cyl: Int = 4, code: String = "") = Engine("LPG ${one(l)}", "LPG", l, cyl, code)
    private fun hev(l: Double, cyl: Int = 4, code: String = "", turbo: Boolean = false) = Engine("하이브리드 ${one(l)}" + if (turbo) " 터보" else "", "하이브리드", l, cyl, code)
    private fun phev(l: Double, cyl: Int = 4, code: String = "", turbo: Boolean = false) = Engine("플러그인 하이브리드 ${one(l)}" + if (turbo) " 터보" else "", "하이브리드", l, cyl, code)
    private fun ev(label: String = "전기") = Engine(label, "전기", null, null)
    private fun fcev() = Engine("수소 연료전지", "수소", null, null)
    /** 천연가스 버스. 연료 묶음은 불꽃 점화 가스 엔진이라 LPG 와 같은 규칙을 써요 */
    private val CNG = Engine("CNG 천연가스", "LPG", null, 6)

    private val H = Brand.HYUNDAI; private val K = Brand.KIA; private val G = Brand.GENESIS
    private val S = Brand.KGM; private val R = Brand.RENAULT_KOREA; private val C = Brand.CHEVROLET

    val ALL: List<Generation> = listOf(
        // ── 현대
        g(H, "캐스퍼", "AX1", 2021, null, gas(1.0, 3, "카파 1.0 MPi"), turbo(1.0, 3, "카파 1.0 T-GDi"), ev("캐스퍼 일렉트릭")),
        g(H, "아반떼", "CN7", 2020, null, gas(1.6, 4, "스마트스트림 G1.6 MPi"), lpg(1.6, 4, "스마트스트림 L1.6 LPi"), hev(1.6, 4, "카파 1.6 GDi"), turbo(1.6, 4, "스마트스트림 G1.6 T-GDi (N라인)"), turbo(2.0, 4, "세타 2.0 T-GDi (N)")),
        g(H, "아반떼", "AD", 2015, 2020, gas(1.6, 4, "감마 1.6 GDi"), gas(1.6, 4, "스마트스트림 G1.6 MPi", "가솔린 1.6 (2018~ 더 뉴)"), diesel(1.6, 4, "U2 1.6 VGT"), lpg(1.6, 4, "감마 1.6 LPi"), turbo(1.6, 4, "감마 1.6 T-GDi (스포츠)")),
        g(H, "아반떼", "MD", 2010, 2015, gas(1.6, 4, "감마 1.6 GDi"), gas(1.6, 4, "감마 1.6 MPi"), diesel(1.6, 4, "U2 1.6 VGT"), lpg(1.6, 4, "감마 1.6 LPi"), gas(2.0, 4, "누우 2.0 MPi (쿠페)")),
        g(H, "쏘나타", "DN8", 2019, null, gas(2.0, 4, "스마트스트림 G2.0 MPi"), turbo(1.6, 4, "스마트스트림 G1.6 T-GDi"), lpg(2.0, 4, "스마트스트림 L2.0 LPi"), hev(2.0, 4, "스마트스트림 G2.0 GDi"), turbo(2.5, 4, "스마트스트림 G2.5 T-GDi (N라인)")),
        g(H, "쏘나타", "LF", 2014, 2019, gas(2.0, 4, "누우 2.0 CVVL"), gas(2.4, 4, "세타II 2.4 GDi"), turbo(2.0, 4, "세타II 2.0 T-GDi"), turbo(1.6, 4, "감마 1.6 T-GDi"), diesel(1.7, 4, "U2 1.7 VGT"), lpg(2.0, 4, "누우 2.0 LPi"), hev(2.0, 4, "누우 2.0 GDi"), phev(2.0, 4, "누우 2.0 GDi")),
        g(H, "쏘나타", "YF", 2009, 2014, gas(2.0, 4, "세타II 2.0"), gas(2.4, 4, "세타II 2.4 GDi"), turbo(2.0, 4, "세타II 2.0 T-GDi"), lpg(2.0, 4, "세타II 2.0 LPi"), hev(2.0, 4, "세타II 2.0 MPi")),
        g(H, "그랜저", "GN7", 2022, null, gas(2.5, 4, "스마트스트림 G2.5 GDi"), gas(3.5, 6, "스마트스트림 G3.5 GDi"), lpg(3.5, 6, "스마트스트림 L3.5 LPi"), hev(1.6, 4, "스마트스트림 G1.6 T-GDi", turbo = true)),
        g(H, "그랜저", "IG", 2016, 2022, gas(2.4, 4, "세타II 2.4 GDi"), gas(2.5, 4, "스마트스트림 G2.5 GDi (2019~)"), gas(3.0, 6, "람다II 3.0 GDi"), gas(3.3, 6, "람다II 3.3 GDi"), diesel(2.2, 4, "R 2.2 e-VGT"), lpg(3.0, 6, "람다II 3.0 LPi"), hev(2.4, 4, "세타II 2.4 MPi")),
        g(H, "그랜저", "HG", 2011, 2016, gas(2.4, 4, "세타II 2.4 GDi"), gas(3.0, 6, "람다II 3.0 GDi"), gas(3.3, 6, "람다II 3.3 GDi"), diesel(2.2, 4, "R 2.2 e-VGT"), lpg(3.0, 6, "람다II 3.0 LPi"), hev(2.4, 4, "세타II 2.4 MPi")),
        g(H, "코나", "SX2", 2023, null, gas(2.0, 4, "스마트스트림 G2.0 MPi"), turbo(1.6, 4, "스마트스트림 G1.6 T-GDi"), hev(1.6, 4, "스마트스트림 G1.6 GDi"), ev("코나 일렉트릭")),
        g(H, "코나", "OS", 2017, 2023, turbo(1.6, 4, "감마 1.6 T-GDi"), gas(2.0, 4, "스마트스트림 G2.0 MPi"), diesel(1.6, 4, "U2 1.6 VGT"), hev(1.6, 4, "카파 1.6 GDi"), ev("코나 일렉트릭")),
        g(H, "베뉴", "QX", 2019, null, gas(1.6, 4, "스마트스트림 G1.6 MPi")),
        g(H, "투싼", "NX4", 2020, null, turbo(1.6, 4, "스마트스트림 G1.6 T-GDi"), diesel(2.0, 4, "스마트스트림 D2.0"), hev(1.6, 4, "스마트스트림 G1.6 T-GDi", turbo = true)),
        g(H, "투싼", "TL", 2015, 2020, diesel(1.7, 4, "U2 1.7 VGT"), diesel(2.0, 4, "R 2.0 e-VGT"), turbo(1.6, 4, "감마 1.6 T-GDi"), diesel(1.6, 4, "스마트스트림 D1.6 (2018~)")),
        g(H, "싼타페", "MX5", 2023, null, turbo(2.5, 4, "스마트스트림 G2.5 T-GDi"), hev(1.6, 4, "스마트스트림 G1.6 T-GDi", turbo = true)),
        g(H, "싼타페", "TM", 2018, 2023, diesel(2.0, 4, "R 2.0 e-VGT"), diesel(2.2, 4, "R 2.2 e-VGT"), turbo(2.0, 4, "세타II 2.0 T-GDi"), turbo(2.5, 4, "스마트스트림 G2.5 T-GDi (2020~)"), hev(1.6, 4, "스마트스트림 G1.6 T-GDi", turbo = true)),
        g(H, "싼타페", "DM", 2012, 2018, diesel(2.0, 4, "R 2.0 e-VGT"), diesel(2.2, 4, "R 2.2 e-VGT"), turbo(2.0, 4, "세타II 2.0 T-GDi")),
        g(H, "팰리세이드", "LX3", 2025, null, turbo(2.5, 4, "스마트스트림 G2.5 T-GDi"), hev(2.5, 4, "스마트스트림 G2.5 T-GDi", turbo = true)),
        g(H, "팰리세이드", "LX2", 2018, 2025, gas(3.8, 6, "람다II 3.8 GDi"), diesel(2.2, 4, "R 2.2 e-VGT")),
        g(H, "스타리아", "US4", 2021, null, diesel(2.2, 4, "R 2.2 e-VGT"), lpg(3.5, 6, "스마트스트림 L3.5 LPi"), hev(1.6, 4, "스마트스트림 G1.6 T-GDi", turbo = true)),
        g(H, "그랜드 스타렉스", "TQ", 2007, 2021, diesel(2.5, 4, "A2 2.5 VGT"), lpg(2.4, 4, "세타II 2.4 LPi")),
        g(H, "포터2", "HR (2012~)", 2012, null, diesel(2.5, 4, "A2 2.5 VGT"), Engine("LPG 2.5 터보", "LPG", 2.5, 4, "스마트스트림 LPi 2.5 T (2024~)"), ev("포터2 일렉트릭")),
        g(H, "아이오닉 5", "NE", 2021, null, ev("아이오닉 5 (후륜/사륜)")),
        g(H, "아이오닉 6", "CE", 2022, null, ev("아이오닉 6")),
        g(H, "아이오닉 9", "ME", 2025, null, ev("아이오닉 9")),
        g(H, "넥쏘", "NH2", 2025, null, fcev()),
        g(H, "넥쏘", "FE", 2018, 2025, fcev()),
        g(H, "i30", "PD", 2016, 2020, turbo(1.4, 4, "카파 1.4 T-GDi"), turbo(1.6, 4, "감마 1.6 T-GDi"), diesel(1.6, 4, "U2 1.6 VGT")),
        g(H, "벨로스터", "JS", 2018, 2022, turbo(1.4, 4, "카파 1.4 T-GDi"), turbo(1.6, 4, "감마 1.6 T-GDi"), turbo(2.0, 4, "세타 2.0 T-GDi (N)")),
        // ── 기아
        g(K, "모닝", "JA", 2017, null, gas(1.0, 3, "카파 1.0 MPi"), lpg(1.0, 3, "카파 1.0 LPi")),
        g(K, "모닝", "TA", 2011, 2017, gas(1.0, 3, "카파 1.0 MPi"), turbo(1.0, 3, "카파 1.0 T-GDi"), lpg(1.0, 3, "카파 1.0 LPi")),
        g(K, "레이", "TAM", 2011, null, gas(1.0, 3, "카파 1.0 MPi"), ev("레이 EV")),
        g(K, "K3", "BD", 2018, 2024, gas(1.6, 4, "스마트스트림 G1.6 MPi"), turbo(1.6, 4, "감마 1.6 T-GDi (GT)")),
        g(K, "K3", "YD", 2012, 2018, gas(1.6, 4, "감마 1.6 GDi"), diesel(1.6, 4, "U2 1.6 VGT"), gas(2.0, 4, "누우 2.0 MPi (쿱)")),
        g(K, "K5", "DL3", 2019, null, gas(2.0, 4, "스마트스트림 G2.0 MPi"), turbo(1.6, 4, "스마트스트림 G1.6 T-GDi"), lpg(2.0, 4, "스마트스트림 L2.0 LPi"), hev(2.0, 4, "스마트스트림 G2.0 GDi"), turbo(2.5, 4, "스마트스트림 G2.5 T-GDi (GT)")),
        g(K, "K5", "JF", 2015, 2019, gas(2.0, 4, "누우 2.0 CVVL"), gas(2.4, 4, "세타II 2.4 GDi"), turbo(2.0, 4, "세타II 2.0 T-GDi"), turbo(1.6, 4, "감마 1.6 T-GDi"), diesel(1.7, 4, "U2 1.7 VGT"), lpg(2.0, 4, "누우 2.0 LPi"), hev(2.0, 4, "누우 2.0 GDi"), phev(2.0, 4, "누우 2.0 GDi")),
        g(K, "K5", "TF", 2010, 2015, gas(2.0, 4, "세타II 2.0"), gas(2.4, 4, "세타II 2.4 GDi"), turbo(2.0, 4, "세타II 2.0 T-GDi"), lpg(2.0, 4, "세타II 2.0 LPi"), hev(2.0, 4, "누우 2.0 MPi")),
        g(K, "K7", "YG", 2016, 2021, gas(2.4, 4, "세타II 2.4 GDi"), gas(2.5, 4, "스마트스트림 G2.5 GDi (2019~)"), gas(3.0, 6, "람다II 3.0 GDi"), gas(3.3, 6, "람다II 3.3 GDi"), diesel(2.2, 4, "R 2.2 e-VGT"), lpg(3.0, 6, "람다II 3.0 LPi"), hev(2.4, 4, "세타II 2.4 MPi")),
        g(K, "K8", "GL3", 2021, null, gas(2.5, 4, "스마트스트림 G2.5 GDi"), gas(3.5, 6, "스마트스트림 G3.5 GDi"), lpg(3.5, 6, "스마트스트림 L3.5 LPi"), hev(1.6, 4, "스마트스트림 G1.6 T-GDi", turbo = true)),
        g(K, "K9", "RJ", 2018, null, gas(3.8, 6, "람다II 3.8 GDi"), turbo(3.3, 6, "람다II 3.3 T-GDi"), turbo(2.5, 4, "스마트스트림 G2.5 T-GDi (2021~)")),
        g(K, "셀토스", "SP2", 2019, null, turbo(1.6, 4, "스마트스트림 G1.6 T-GDi"), diesel(1.6, 4, "스마트스트림 D1.6"), gas(2.0, 4, "스마트스트림 G2.0 MPi")),
        g(K, "니로", "SG2", 2022, null, hev(1.6, 4, "스마트스트림 G1.6 GDi"), ev("니로 EV")),
        g(K, "니로", "DE", 2016, 2022, hev(1.6, 4, "카파 1.6 GDi"), phev(1.6, 4, "카파 1.6 GDi"), ev("니로 EV")),
        g(K, "스포티지", "NQ5", 2021, null, turbo(1.6, 4, "스마트스트림 G1.6 T-GDi"), diesel(2.0, 4, "스마트스트림 D2.0"), lpg(2.0, 4, "누우 2.0 LPi"), hev(1.6, 4, "스마트스트림 G1.6 T-GDi", turbo = true)),
        g(K, "스포티지", "QL", 2015, 2021, diesel(2.0, 4, "R 2.0 e-VGT"), diesel(1.7, 4, "U2 1.7 VGT"), turbo(1.6, 4, "감마 1.6 T-GDi"), diesel(1.6, 4, "스마트스트림 D1.6 (2018~)")),
        g(K, "쏘렌토", "MQ4", 2020, null, turbo(2.5, 4, "스마트스트림 G2.5 T-GDi"), diesel(2.2, 4, "스마트스트림 D2.2"), hev(1.6, 4, "스마트스트림 G1.6 T-GDi", turbo = true)),
        g(K, "쏘렌토", "UM", 2014, 2020, diesel(2.0, 4, "R 2.0 e-VGT"), diesel(2.2, 4, "R 2.2 e-VGT"), turbo(2.0, 4, "세타II 2.0 T-GDi"), gas(2.4, 4, "세타II 2.4 GDi")),
        g(K, "카니발", "KA4", 2020, null, gas(3.5, 6, "스마트스트림 G3.5 GDi"), diesel(2.2, 4, "스마트스트림 D2.2"), hev(1.6, 4, "스마트스트림 G1.6 T-GDi", turbo = true)),
        g(K, "카니발", "YP", 2014, 2020, diesel(2.2, 4, "R 2.2 e-VGT"), gas(3.3, 6, "람다II 3.3 GDi")),
        g(K, "모하비", "HM", 2008, 2024, diesel(3.0, 6, "S2 3.0 V6")),
        g(K, "봉고3", "PU", 2004, null, diesel(2.5, 4, "A2 2.5 VGT"), Engine("LPG 2.5 터보", "LPG", 2.5, 4, "스마트스트림 LPi 2.5 T (2024~)"), ev("봉고3 EV")),
        g(K, "스팅어", "CK", 2017, 2023, turbo(2.0, 4, "세타II 2.0 T-GDi"), turbo(2.5, 4, "스마트스트림 G2.5 T-GDi (2020~)"), turbo(3.3, 6, "람다II 3.3 T-GDi"), diesel(2.2, 4, "R 2.2 e-VGT")),
        g(K, "스토닉", "YB CUV", 2017, 2023, gas(1.4, 4, "카파 1.4 MPi"), turbo(1.0, 3, "카파 1.0 T-GDi"), diesel(1.6, 4, "U2 1.6 VGT")),
        g(K, "EV3", "SV1", 2024, null, ev("EV3")),
        g(K, "EV6", "CV", 2021, null, ev("EV6 (후륜/사륜/GT)")),
        g(K, "EV9", "MV", 2023, null, ev("EV9")),
        // ── 제네시스
        g(G, "G70", "IK", 2017, null, turbo(2.0, 4, "세타II 2.0 T-GDi"), turbo(2.5, 4, "스마트스트림 G2.5 T-GDi (2020~)"), turbo(3.3, 6, "람다II 3.3 T-GDi"), diesel(2.2, 4, "R 2.2 e-VGT")),
        g(G, "G80", "RG3", 2020, null, turbo(2.5, 4, "스마트스트림 G2.5 T-GDi"), turbo(3.5, 6, "스마트스트림 G3.5 T-GDi"), diesel(2.2, 4, "R 2.2 e-VGT"), ev("G80 전동화")),
        g(G, "G80", "DH", 2016, 2020, gas(3.3, 6, "람다II 3.3 GDi"), gas(3.8, 6, "람다II 3.8 GDi"), turbo(3.3, 6, "람다II 3.3 T-GDi"), diesel(2.2, 4, "R 2.2 e-VGT")),
        g(G, "G90", "RS4", 2021, null, turbo(3.5, 6, "스마트스트림 G3.5 T-GDi (48V)")),
        g(G, "G90", "HI", 2015, 2022, turbo(3.3, 6, "람다II 3.3 T-GDi"), gas(3.8, 6, "람다II 3.8 GDi"), gas(5.0, 8, "타우 5.0 GDi")),
        g(G, "GV60", "JW", 2021, null, ev("GV60")),
        g(G, "GV70", "JK1", 2020, null, turbo(2.5, 4, "스마트스트림 G2.5 T-GDi"), turbo(3.5, 6, "스마트스트림 G3.5 T-GDi"), diesel(2.2, 4, "R 2.2 e-VGT"), ev("GV70 전동화")),
        g(G, "GV80", "JX1", 2020, null, turbo(2.5, 4, "스마트스트림 G2.5 T-GDi"), turbo(3.5, 6, "스마트스트림 G3.5 T-GDi"), diesel(3.0, 6, "스마트스트림 D3.0")),
        // ── KGM(쌍용)
        g(S, "토레스", "J100", 2022, null, turbo(1.5, 4, "e-XGDi 1.5T"), ev("토레스 EVX"), hev(1.5, 4, "e-XGDi 1.5T", turbo = true)),
        g(S, "티볼리", "X100", 2015, null, turbo(1.5, 4, "e-XGDi 1.5T (2020~)"), gas(1.6, 4, "e-XGi160"), diesel(1.6, 4, "e-XDi160")),
        g(S, "코란도", "C300", 2019, null, turbo(1.5, 4, "e-XGDi 1.5T"), diesel(1.6, 4, "e-XDi160"), ev("코란도 이모션/EV")),
        g(S, "렉스턴", "Y400", 2017, null, diesel(2.2, 4, "e-XDi220")),
        g(S, "렉스턴 스포츠", "Q200", 2018, null, diesel(2.2, 4, "e-XDi220")),
        g(S, "액티언", "J120", 2024, null, turbo(1.5, 4, "e-XGDi 1.5T")),
        // ── 르노코리아
        g(R, "QM6", "HZG", 2016, null, gas(2.0, 4, "MR20 2.0"), lpg(2.0, 4, "LPe 2.0"), diesel(2.0, 4, "M9R 2.0 dCi"), turbo(1.3, 4, "TCe 1.3")),
        g(R, "XM3 · 아르카나", "LJL", 2020, null, gas(1.6, 4, "H4M 1.6"), turbo(1.3, 4, "TCe 260 1.3"), hev(1.6, 4, "E-TECH 1.6")),
        g(R, "SM6", "LFD", 2016, 2024, gas(2.0, 4, "MR20 2.0"), turbo(1.6, 4, "TCe 1.6"), turbo(1.3, 4, "TCe 260 1.3"), turbo(1.8, 4, "TCe 300 1.8"), lpg(2.0, 4, "LPe 2.0"), diesel(1.5, 4, "K9K 1.5 dCi")),
        g(R, "그랑 콜레오스", "OV6", 2024, null, turbo(2.0, 4, "2.0 터보"), hev(1.5, 4, "E-TECH 1.5 터보", turbo = true)),
        // ── 쉐보레(GM 한국)
        g(C, "트랙스 크로스오버", "9BYC", 2023, null, turbo(1.2, 3, "E-Turbo 1.2")),
        g(C, "트레일블레이저", "9BQC", 2020, null, turbo(1.2, 3, "E-Turbo 1.2"), turbo(1.35, 3, "E-Turbo 1.35")),
        g(C, "말리부", "V300", 2016, 2024, turbo(1.35, 3, "E-Turbo 1.35"), turbo(1.5, 4, "1.5 터보"), turbo(2.0, 4, "2.0 터보"), diesel(1.6, 4, "1.6 CDTi")),
        g(C, "스파크", "M300/M400", 2011, 2022, gas(1.0, 3, "1.0 S-TEC")),
        g(C, "트랙스", "U200", 2013, 2022, turbo(1.4, 4, "1.4 터보"), diesel(1.6, 4, "1.6 CDTi")),

        // ── 현대 이전 세대·단종 차종
        g(H, "아반떼", "HD", 2006, 2010, gas(1.6, 4, "감마 1.6"), gas(2.0, 4, "베타 2.0"), diesel(1.6, 4, "U 1.6 VGT"), lpg(1.6, 4, "감마 1.6 LPi (하이브리드)")),
        g(H, "아반떼", "XD", 2000, 2006, gas(1.5, 4, "알파 1.5"), gas(1.6, 4, "알파 1.6"), gas(2.0, 4, "베타 2.0"), diesel(1.5, 4, "U 1.5 VGT")),
        g(H, "쏘나타", "NF", 2004, 2009, gas(2.0, 4, "세타 2.0"), gas(2.4, 4, "세타 2.4"), gas(3.3, 6, "람다 3.3"), diesel(2.0, 4, "D 2.0 VGT"), lpg(2.0, 4, "세타 2.0 LPi")),
        g(H, "쏘나타", "EF", 1998, 2004, gas(2.0, 4, "시리우스 2.0"), gas(2.5, 6, "델타 2.5"), lpg(2.0, 4, "시리우스 2.0 LPG")),
        g(H, "그랜저", "TG", 2005, 2011, gas(2.4, 4, "세타II 2.4"), gas(2.7, 6, "뮤 2.7"), gas(3.3, 6, "람다 3.3"), gas(3.8, 6, "람다 3.8"), lpg(2.7, 6, "뮤 2.7 LPi")),
        g(H, "그랜저", "XG", 1998, 2005, gas(2.5, 6, "델타 2.5"), gas(3.0, 6, "시그마 3.0"), lpg(2.7, 6, "델타 2.7 LPG")),
        g(H, "투싼", "LM (투싼 ix)", 2009, 2015, gas(2.0, 4, "세타II 2.0"), diesel(2.0, 4, "R 2.0 e-VGT"), diesel(1.7, 4, "U2 1.7 VGT (2013~)")),
        g(H, "투싼", "JM", 2004, 2009, gas(2.0, 4, "베타 2.0"), diesel(2.0, 4, "D 2.0 VGT"), gas(2.7, 6, "델타 2.7")),
        g(H, "싼타페", "SM", 2000, 2005, diesel(2.0, 4, "D 2.0 VGT"), gas(2.7, 6, "델타 2.7")),
        g(H, "싼타페", "CM", 2005, 2012, diesel(2.2, 4, "D 2.2 VGT / R 2.2 e-VGT (2009~)"), diesel(2.0, 4, "D 2.0 VGT"), gas(2.7, 6, "뮤 2.7")),
        g(H, "맥스크루즈", "NC", 2013, 2019, diesel(2.2, 4, "R 2.2 e-VGT"), gas(3.3, 6, "람다II 3.3 MPi")),
        g(H, "베라크루즈", "EN", 2006, 2015, diesel(3.0, 6, "S 3.0 VGT"), gas(3.8, 6, "람다 3.8")),
        g(H, "엑센트", "MC", 2005, 2010, gas(1.4, 4, "알파 1.4"), gas(1.6, 4, "알파 1.6"), diesel(1.5, 4, "U 1.5 VGT")),
        g(H, "엑센트", "RB", 2010, 2019, gas(1.4, 4, "카파 1.4 MPi"), gas(1.6, 4, "감마 1.6 GDi"), diesel(1.6, 4, "U2 1.6 VGT")),
        g(H, "i40", "VF", 2011, 2019, gas(2.0, 4, "누우 2.0 GDi"), diesel(1.7, 4, "U2 1.7 VGT")),
        g(H, "아이오닉", "AE", 2016, 2022, hev(1.6, 4, "카파 1.6 GDi"), phev(1.6, 4, "카파 1.6 GDi"), ev("아이오닉 일렉트릭")),
        g(H, "제네시스 (현대)", "DH", 2013, 2016, gas(3.3, 6, "람다II 3.3 GDi"), gas(3.8, 6, "람다II 3.8 GDi")),
        g(H, "제네시스 (현대)", "BH", 2008, 2013, gas(3.3, 6, "람다 3.3"), gas(3.8, 6, "람다 3.8"), gas(4.6, 8, "타우 4.6")),
        g(H, "제네시스 쿠페", "BK", 2008, 2016, turbo(2.0, 4, "세타 2.0 T"), gas(3.8, 6, "람다 3.8")),
        g(H, "에쿠스", "LZ", 1999, 2008, gas(3.5, 6, "시그마 3.5"), gas(3.8, 6, "람다 3.8 (2006~)"), gas(4.5, 8, "오메가 4.5")),
        g(H, "에쿠스", "VI", 2009, 2015, gas(3.8, 6, "람다 3.8"), gas(4.6, 8, "타우 4.6"), gas(5.0, 8, "타우 5.0 GDi")),
        g(H, "아슬란", "AG", 2014, 2017, gas(3.0, 6, "람다II 3.0 GDi"), gas(3.3, 6, "람다II 3.3 GDi")),
        g(H, "쏠라티", "EU", 2015, null, diesel(2.5, 4, "A2 2.5 VGT")),
        // ── 현대 24V 트럭·버스. 엔진 형식이 확실한 것만 적었고, 유로5·6 처럼 형식이 갈리는 건 배기량으로 묶었어요
        v24(H, "마이티", "3세대", 2015, null, diesel(3.9, 4, "F 엔진 (D4GA)")),
        v24(H, "마이티", "2세대 (마이티2 · e-마이티)", 1998, 2015, diesel(3.9, 4, "F 엔진 (D4GA, 2008~)"), diesel(3.9, 4, "D4DD CRDi (2004~2007)"), Engine("디젤 3.9 기계식 (~2004)", "디젤", 3.9, 4, "D4DA · D4DB")),
        v24(H, "메가트럭", "메가트럭", 2004, 2021, diesel(6.3, 6, "G 엔진 (D6GB)"), diesel(5.9, 6, "G 엔진 (D6GA, 2008~)"), diesel(6.6, 6, "KK 엔진 (D6DA, ~2007)")),
        v24(H, "파비스", "QV", 2019, null, diesel(6.8, 6, "G 엔진 (D6GB)")),
        v24(H, "엑시언트", "엑시언트", 2013, null, diesel(12.7, 6, "파워텍"), diesel(10.0, 6, "H 엔진"), Engine("수소 연료전지", "수소", null, null, "엑시언트 수소전기트럭")),
        v24(H, "트라고", "트라고", 2006, 2014, diesel(12.7, 6, "파워텍"), diesel(12.3, 6, "파워텍"), diesel(10.0, 6, "H 엔진")),
        v24(H, "뉴파워트럭", "뉴파워트럭", 2004, null, diesel(12.7, 6, "파워텍"), diesel(12.3, 6, "파워텍"), diesel(10.0, 6, "H 엔진")),
        v24(H, "카운티", "카운티", 1998, null, diesel(3.9, 4, "F 엔진 (D4GA, 2008~)"), diesel(3.9, 4, "D4DD CRDi (2004~2007)"), Engine("디젤 3.9 기계식 (~2004)", "디젤", 3.9, 4, "D4DA · D4DB"), ev("카운티 일렉트릭")),
        v24(H, "유니버스", "유니버스", 2006, null, diesel(12.7, 6, "파워텍"), diesel(12.3, 6, "파워텍"), diesel(10.0, 6, "H 엔진"), CNG, fcev()),
        v24(H, "에어로타운", "에어로타운", 1998, 2024, diesel(6.3, 6, "G 엔진 (D6GB)"), diesel(5.9, 6, "G 엔진 (D6GA, 2008~)"), diesel(6.6, 6, "KK 엔진 (D6DA, ~2007)")),
        v24(H, "그린시티 · 글로벌900", "그린시티", 2010, 2024, diesel(6.3, 6, "G 엔진 (D6GB)"), diesel(5.9, 6, "G 엔진 (D6GA)"), CNG),
        v24(H, "그린시티 · 글로벌900", "글로벌900", 2002, 2010, diesel(5.9, 6, "G 엔진 (D6GA, 2008~)"), CNG),
        v24(H, "슈퍼 에어로시티", "뉴 슈퍼 에어로시티", 2008, null, diesel(10.0, 6, "H 엔진"), CNG),
        v24(H, "슈퍼 에어로시티", "슈퍼 에어로시티", 1998, 2008, CNG, diesel(11.1, 6, "D6AB · D6AC 계열")),
        v24(H, "유니시티", "유니시티", 2011, 2023, diesel(10.0, 6, "H 엔진 (D6HA · D6HC)"), CNG),
        v24(H, "일렉시티", "일렉시티", 2017, null, ev("일렉시티"), fcev()),
        g(H, "포터2", "HR (2004~2011)", 2004, 2011, diesel(2.5, 4, "A 2.5 TCI / VGT")),
        g(H, "스타렉스", "A1", 1997, 2007, diesel(2.5, 4, "D4BH 2.5 TCI"), lpg(2.4, 4, "L4CS 2.4 LPG")),
        g(H, "벨로스터", "FS", 2011, 2017, gas(1.6, 4, "감마 1.6 GDi"), turbo(1.6, 4, "감마 1.6 T-GDi")),
        g(H, "i30", "FD", 2007, 2011, gas(1.6, 4, "감마 1.6"), gas(2.0, 4, "베타 2.0"), diesel(1.6, 4, "U 1.6 VGT")),
        g(H, "i30", "GD", 2011, 2016, gas(1.6, 4, "감마 1.6 GDi"), diesel(1.6, 4, "U2 1.6 VGT")),
        g(H, "ST1", "ST1", 2024, null, ev("ST1")),

        // ── 기아 이전 세대·단종 차종
        // 다른 회사 트럭·버스와 건설기계도 같은 방식(J1939 · WWH-OBD)으로 찾아볼 수 있게
        v24(Brand.OTHER, "24V 트럭 · 버스 · 건설기계", "24V", 1996, null, Engine("디젤", "디젤", null, 6), CNG),
        v24(K, "그랜버드", "그랜버드", 1994, null, diesel(12.7, 6, "파워텍"), diesel(12.3, 6, "파워텍"), diesel(10.0, 6, "H 엔진"), Engine("디젤 기계식 (~2004)", "디젤", null, 6)),
        g(K, "모닝", "SA", 2004, 2011, gas(1.0, 4, "엡실론 1.0"), lpg(1.0, 4, "엡실론 1.0 LPI")),
        g(K, "프라이드", "UB", 2011, 2017, gas(1.4, 4, "카파 1.4"), gas(1.6, 4, "감마 1.6 GDi"), diesel(1.6, 4, "U2 1.6 VGT")),
        g(K, "프라이드", "JB", 2005, 2011, gas(1.4, 4, "알파 1.4"), gas(1.6, 4, "알파 1.6"), diesel(1.5, 4, "U 1.5 VGT")),
        g(K, "포르테", "TD", 2008, 2013, gas(1.6, 4, "감마 1.6"), gas(2.0, 4, "세타II 2.0 (쿱)"), diesel(1.6, 4, "U 1.6 VGT"), lpg(1.6, 4, "감마 1.6 LPi 하이브리드")),
        g(K, "로체", "MG", 2005, 2010, gas(2.0, 4, "세타 2.0"), gas(2.4, 4, "세타 2.4"), lpg(2.0, 4, "세타 2.0 LPi")),
        g(K, "K7", "VG", 2009, 2016, gas(2.4, 4, "세타II 2.4 GDi"), gas(2.7, 6, "뮤 2.7"), gas(3.0, 6, "람다II 3.0 GDi"), gas(3.5, 6, "람다II 3.5"), diesel(2.2, 4, "R 2.2 e-VGT (2014~)"), lpg(3.0, 6, "람다II 3.0 LPi"), hev(2.4, 4, "세타II 2.4 MPi")),
        g(K, "K9", "KH", 2012, 2018, gas(3.3, 6, "람다II 3.3 GDi"), gas(3.8, 6, "람다II 3.8 GDi"), gas(5.0, 8, "타우 5.0 GDi (퀀텀)")),
        g(K, "오피러스", "GH", 2003, 2012, gas(2.7, 6, "뮤 2.7"), gas(3.3, 6, "람다 3.3"), gas(3.8, 6, "람다 3.8"), lpg(2.7, 6, "뮤 2.7 LPi")),
        g(K, "쏘울", "SK3", 2019, 2022, ev("쏘울 부스터 EV")),
        g(K, "쏘울", "PS", 2013, 2019, gas(1.6, 4, "감마 1.6 GDi"), diesel(1.6, 4, "U2 1.6 VGT"), turbo(1.6, 4, "감마 1.6 T-GDi"), ev("쏘울 EV")),
        g(K, "쏘울", "AM", 2008, 2013, gas(1.6, 4, "감마 1.6"), gas(2.0, 4, "베타 2.0"), diesel(1.6, 4, "U 1.6 VGT")),
        g(K, "카렌스", "RP", 2013, 2018, diesel(1.7, 4, "U2 1.7 VGT"), lpg(2.0, 4, "누우 2.0 LPi")),
        g(K, "카렌스", "UN", 2006, 2013, diesel(2.0, 4, "D 2.0 VGT"), lpg(2.0, 4, "세타II 2.0 LPi")),
        g(K, "스포티지", "SL", 2010, 2015, diesel(2.0, 4, "R 2.0 e-VGT"), gas(2.0, 4, "세타II 2.0"), turbo(2.0, 4, "세타II 2.0 T-GDi")),
        g(K, "스포티지", "KM", 2004, 2010, diesel(2.0, 4, "D 2.0 VGT"), gas(2.0, 4, "베타 2.0"), gas(2.7, 6, "델타 2.7")),
        g(K, "쏘렌토", "XM", 2009, 2014, diesel(2.0, 4, "R 2.0 e-VGT"), diesel(2.2, 4, "R 2.2 e-VGT"), gas(2.4, 4, "세타II 2.4"), gas(3.5, 6, "람다II 3.5")),
        g(K, "쏘렌토", "BL", 2002, 2009, diesel(2.5, 4, "A 2.5 VGT"), gas(3.3, 6, "람다 3.3"), gas(3.5, 6, "시그마 3.5")),
        g(K, "카니발", "VQ", 2005, 2014, diesel(2.9, 4, "J3 2.9 VGT"), diesel(2.2, 4, "R 2.2 e-VGT (2010~)"), gas(2.7, 6, "뮤 2.7"), lpg(2.7, 6, "뮤 2.7 LPi")),
        g(K, "봉고3", "PU (2004~2011)", 2004, 2011, diesel(2.9, 4, "J3 2.9 CRDi"), diesel(2.5, 4, "A 2.5 TCI / VGT")),
        g(K, "레이", "TAM EV", 2023, null, ev("더 기아 레이 EV")),
        g(K, "EV4", "1세대", 2025, null, ev("EV4")),
        g(K, "PV5", "1세대", 2025, null, ev("PV5")),
        g(K, "타스만", "1세대", 2025, null, turbo(2.5, 4, "스마트스트림 G2.5 T-GDi")),

        // ── 제네시스 추가
        g(G, "EQ900", "HI", 2015, 2018, turbo(3.3, 6, "람다II 3.3 T-GDi"), gas(3.8, 6, "람다II 3.8 GDi"), gas(5.0, 8, "타우 5.0 GDi")),
        g(G, "G70 슈팅브레이크", "IK", 2022, null, turbo(2.0, 4, "세타II 2.0 T-GDi"), turbo(2.5, 4, "스마트스트림 G2.5 T-GDi")),
        g(G, "GV80 쿠페", "JX1", 2023, null, turbo(2.5, 4, "스마트스트림 G2.5 T-GDi"), turbo(3.5, 6, "스마트스트림 G3.5 T-GDi (48V)")),

        // ── KGM(쌍용) 이전 세대·단종 차종
        g(S, "코란도", "KJ", 1996, 2005, diesel(2.9, 5, "OM602 2.9"), diesel(2.3, 4, "OM601 2.3")),
        g(S, "무쏘", "FJ", 1993, 2005, diesel(2.9, 5, "OM602 2.9"), gas(3.2, 6, "M104 3.2")),
        g(S, "렉스턴", "Y200 · Y290", 2001, 2017, diesel(2.7, 5, "D27DT 2.7 XDi"), diesel(2.0, 4, "D20DTR 2.0 e-XDi (2012~)"), diesel(2.2, 4, "D22DTR (2016~)")),
        g(S, "코란도", "C200 (코란도 C)", 2011, 2019, diesel(2.0, 4, "D20DTR 2.0 e-XDi"), diesel(2.2, 4, "D22DTR 2.2 (2017~)")),
        g(S, "코란도 투리스모", "A150", 2013, 2019, diesel(2.0, 4, "D20DTR 2.0 e-XDi"), diesel(2.2, 4, "D22DTR 2.2 (2015~)")),
        g(S, "코란도 스포츠", "Q150", 2012, 2018, diesel(2.0, 4, "D20DTR 2.0 e-XDi"), diesel(2.2, 4, "D22DTR 2.2 (2016~)")),
        g(S, "로디우스", "A100", 2004, 2013, diesel(2.7, 5, "D27DT 2.7 XDi"), diesel(2.0, 4, "D20DTR 2.0 (2011~)")),
        g(S, "액티언", "C100", 2005, 2010, diesel(2.0, 4, "D20DT 2.0 XDi")),
        g(S, "액티언 스포츠", "Q100", 2006, 2012, diesel(2.0, 4, "D20DT 2.0 XDi")),
        g(S, "카이런", "D100", 2005, 2011, diesel(2.0, 4, "D20DT 2.0 XDi"), diesel(2.7, 5, "D27DT 2.7 XDi")),
        g(S, "체어맨 W", "V200", 2008, 2017, gas(3.2, 6, "M162 3.2"), gas(3.6, 6, "M162 3.6"), gas(5.0, 8, "M113 5.0")),
        g(S, "무쏘 EV", "1세대", 2025, null, ev("무쏘 EV")),

        // ── 르노코리아(르노삼성) 이전 세대·단종 차종
        g(R, "SM5", "L43", 2010, 2019, gas(2.0, 4, "M4R 2.0 CVTC II"), turbo(1.6, 4, "TCe 1.6 (2013~)"), diesel(1.5, 4, "K9K 1.5 dCi (2015~)"), lpg(2.0, 4, "LPLi 2.0")),
        g(R, "SM5", "A32 · A33", 1998, 2005, gas(2.0, 4, "SR20 2.0"), gas(2.5, 6, "VQ25 2.5"), lpg(2.0, 4, "SR20 LPG")),
        g(R, "SM5", "L35", 2005, 2010, gas(2.0, 4, "M4R 2.0"), gas(2.5, 6, "VQ25 2.5"), lpg(2.0, 4, "LPLi 2.0")),
        g(R, "SM3", "N17", 2002, 2009, gas(1.5, 4, "QG15 1.5"), gas(1.6, 4, "QG16 1.6")),
        g(R, "SM3", "L38", 2009, 2020, gas(1.6, 4, "H4M 1.6"), diesel(1.5, 4, "K9K 1.5 dCi"), ev("SM3 Z.E.")),
        g(R, "SM7", "EX1", 2004, 2011, gas(2.3, 6, "VQ23 2.3"), gas(3.5, 6, "VQ35 3.5")),
        g(R, "SM7", "L47", 2011, 2019, gas(2.5, 6, "VQ25 2.5"), gas(3.5, 6, "VQ35 3.5"), lpg(2.0, 4, "LPe 2.0 (2017~)")),
        g(R, "QM3", "J87", 2013, 2019, diesel(1.5, 4, "K9K 1.5 dCi")),
        g(R, "QM5", "H45", 2007, 2016, gas(2.5, 4, "QR25 2.5"), diesel(2.0, 4, "M9R 2.0 dCi")),
        g(R, "마스터", "X62", 2018, null, diesel(2.3, 4, "M9T 2.3 dCi")),
        g(R, "트위지", "TWIZY", 2017, 2023, ev("트위지")),

        // ── 쉐보레·대우(GM 한국) 이전 세대·단종 차종
        g(C, "말리부", "V400", 2011, 2016, gas(2.0, 4, "2.0 에코텍"), gas(2.4, 4, "2.4 에코텍"), turbo(2.0, 4, "2.0 터보 (2014~)"), diesel(2.0, 4, "2.0 VCDi (2015~)"), lpg(2.0, 4, "2.0 LPGi")),
        g(C, "크루즈", "J400", 2017, 2018, turbo(1.4, 4, "1.4 터보"), diesel(1.6, 4, "1.6 CDTi")),
        g(C, "크루즈", "J300 (라세티 프리미어)", 2008, 2016, gas(1.6, 4, "1.6 에코텍"), gas(1.8, 4, "1.8 에코텍"), diesel(2.0, 4, "2.0 VCDi"), turbo(1.4, 4, "1.4 터보")),
        g(C, "아베오", "T300", 2011, 2018, gas(1.6, 4, "1.6 에코텍"), turbo(1.4, 4, "1.4 터보")),
        g(C, "올란도", "J309", 2011, 2018, gas(1.8, 4, "1.8 에코텍"), diesel(2.0, 4, "2.0 VCDi"), lpg(2.0, 4, "2.0 LPGi")),
        g(C, "캡티바", "C140 (윈스톰)", 2006, 2018, diesel(2.0, 4, "2.0 VCDi / Z20D"), diesel(2.2, 4, "2.2 VCDi (2011~)"), gas(2.4, 4, "2.4 에코텍")),
        g(C, "임팔라", "10세대", 2015, 2019, gas(2.5, 4, "2.5 에코텍"), gas(3.6, 6, "3.6 V6")),
        g(C, "이쿼녹스", "3세대", 2018, 2023, diesel(1.6, 4, "1.6 CDTi"), turbo(1.5, 4, "1.5 터보")),
        g(C, "트래버스", "2세대", 2019, null, gas(3.6, 6, "3.6 V6"), turbo(2.5, 4, "2.5 터보 (2024~)")),
        g(C, "콜로라도", "2세대", 2019, null, gas(3.6, 6, "3.6 V6")),
        g(C, "타호", "5세대", 2022, null, gas(6.2, 8, "6.2 V8 L87")),
        g(C, "볼트 EV · EUV", "BEV2", 2017, 2023, ev("볼트 EV · EUV")),
        g(C, "스파크", "M200 (마티즈)", 2005, 2011, gas(0.8, 3, "0.8 S-TEC"), lpg(0.8, 3, "0.8 LPG")),
        g(C, "다마스 · 라보", "다마스", 1991, 2021, lpg(0.8, 3, "0.8 LPG")),
    ) + ImportCatalog.LIST

    private val precise: Map<Brand, Map<String, List<Generation>>> by lazy { ALL.groupBy { it.brand }.mapValues { (_, l) -> l.groupBy { it.model } } }
    fun brands(): List<Brand> = Brand.entries.filter { it in precise || WorldCatalog.cars(it).isNotEmpty() }
    /** 정밀 목록의 차종이 먼저, 이어서 세계 목록의 차종 */
    fun models(b: Brand): List<String> = (precise[b]?.keys.orEmpty() + WorldCatalog.cars(b).map { it.name }).toList()
    /** 새 세대부터. 세계 목록에서 온 세대는 엔진 목록이 비어 있어요(전기차로만 나온 차는 '전기') */
    fun generations(b: Brand, model: String): List<Generation> = (precise[b]?.get(model).orEmpty() + WorldCatalog.find(b, model)?.gens.orEmpty()).sortedByDescending { it.from }.let { l ->
        if (electric(l)) l.map { g -> if (g.engines.isEmpty()) g.copy(engines = listOf(ev())) else g } else l }
    private fun electric(l: List<Generation>) = l.flatMap { it.engines }.let { e -> e.isNotEmpty() && e.all { it.fuel == "전기" } }
    /** 전기차로만 나온 차종인지(연료를 따로 고를 필요가 없어요) */
    fun electricOnly(b: Brand, model: String): Boolean = WorldCatalog.find(b, model)?.electric == true || electric(generations(b, model))
    /** 연식으로 세대 고르기(겹치면 최신 세대) */
    fun generationFor(b: Brand, model: String, year: Int?): Generation? =
        generations(b, model).let { gs -> year?.let { y -> gs.firstOrNull { it.covers(y) } } ?: gs.singleOrNull() }
    /** 24V 상용차인지. 차종 이름으로 봐요(같은 이름의 12V 차는 없어요) */
    fun isTruck(r: VehicleRecord?): Boolean = r != null && r.model.isNotBlank() && isTruck(r.brand, r.model)
    fun isTruck(b: Brand, model: String): Boolean = ALL.any { it.truck && it.brand == b && it.model == model }
    /** 단자 배선이 일반 진단기와 달라 전용 젠더가 있어야 하는 차: 2004~2007년 마이티·카운티(D4DD) */
    fun needsPinAdapter(r: VehicleRecord?): Boolean = isTruck(r) && r!!.model in setOf("마이티", "카운티") && ("D4DD" in r.engineLabel || r.engineLabel.isBlank() && r.year in 2004..2007)
    fun find(b: Brand, model: String, code: String): Generation? = generations(b, model).firstOrNull { it.code == code }
}
