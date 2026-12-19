package dev.semanti.scan.core.vehicle

/**
 * 정밀 차종 목록(지스캔 차종 선택처럼): 제조사 → 차종 → 세대(코드·생산 연식) → 엔진(연료·배기량·기통·엔진 이름).
 * 공개된 국내 판매 제원을 바탕으로 2010년 전후 이후 주력 차종 위주로 넣었어요. 빠지거나 틀린 건 '직접 입력'으로 고쳐 쓰면
 * 그 차대번호(VIN) 앞자리와 같이 이 기기에 기억돼요(VinBook).
 */
data class Engine(val label: String, val fuel: String, val displacementL: Double?, val cylinders: Int?, val code: String = "") {
    val title get() = label + if (code.isNotBlank()) " · $code" else ""
}
data class Generation(val brand: Brand, val model: String, val code: String, val from: Int, val to: Int?, val engines: List<Engine>) {
    val years get() = "$from~" + (to?.toString() ?: "")
    val label get() = "$code ($years)"
    fun covers(year: Int) = year >= from && (to == null || year <= to)
}

object Catalog {
    private fun g(b: Brand, model: String, code: String, from: Int, to: Int?, vararg e: Engine) = Generation(b, model, code, from, to, e.toList())
    private fun gas(l: Double, cyl: Int = 4, code: String = "", label: String? = null) = Engine(label ?: "가솔린 %.1f".format(l), "가솔린", l, cyl, code)
    private fun turbo(l: Double, cyl: Int = 4, code: String = "") = Engine("가솔린 %.1f 터보".format(l), "가솔린", l, cyl, code)
    private fun diesel(l: Double, cyl: Int = 4, code: String = "") = Engine("디젤 %.1f".format(l), "디젤", l, cyl, code)
    private fun lpg(l: Double, cyl: Int = 4, code: String = "") = Engine("LPG %.1f".format(l), "LPG", l, cyl, code)
    private fun hev(l: Double, cyl: Int = 4, code: String = "", turbo: Boolean = false) = Engine("하이브리드 %.1f".format(l) + if (turbo) " 터보" else "", "하이브리드", l, cyl, code)
    private fun phev(l: Double, cyl: Int = 4, code: String = "", turbo: Boolean = false) = Engine("플러그인 하이브리드 %.1f".format(l) + if (turbo) " 터보" else "", "하이브리드", l, cyl, code)
    private fun ev(label: String = "전기") = Engine(label, "전기", null, null)
    private fun fcev() = Engine("수소 연료전지", "수소", null, null)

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
        g(H, "포터2", "HR", 2004, null, diesel(2.5, 4, "A2 2.5 VGT"), Engine("LPG 2.5 터보", "LPG", 2.5, 4, "스마트스트림 LPi 2.5 T (2024~)"), ev("포터2 일렉트릭")),
        g(H, "아이오닉 5", "NE", 2021, null, ev("아이오닉 5 (후륜/사륜)")),
        g(H, "아이오닉 6", "CE", 2022, null, ev("아이오닉 6")),
        g(H, "아이오닉 9", "ME", 2025, null, ev("아이오닉 9")),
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
    )

    fun brands(): List<Brand> = ALL.map { it.brand }.distinct()
    fun models(b: Brand): List<String> = ALL.filter { it.brand == b }.map { it.model }.distinct()
    fun generations(b: Brand, model: String): List<Generation> = ALL.filter { it.brand == b && it.model == model }.sortedByDescending { it.from }
    /** 연식으로 세대 고르기(겹치면 최신 세대) */
    fun generationFor(b: Brand, model: String, year: Int?): Generation? =
        generations(b, model).let { gs -> year?.let { y -> gs.firstOrNull { it.covers(y) } } ?: gs.singleOrNull() }
    fun find(b: Brand, model: String, code: String): Generation? = ALL.firstOrNull { it.brand == b && it.model == model && it.code == code }
}
