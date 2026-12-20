package dev.semanti.scan.core.vehicle

/**
 * 수입차 정밀 차종 목록: 국내에서 많이 팔린 차종의 세대(형식명)와 국내 판매 트림의 엔진.
 * 트림 이름(320i, E300 등)을 엔진 이름 앞에 붙여 정비소에서 부르는 대로 고를 수 있게 했어요.
 */
internal object ImportCatalog {
    private fun g(b: Brand, model: String, code: String, from: Int, to: Int?, vararg e: Engine) = Generation(b, model, code, from, to, e.toList())
    private fun gas(trim: String, l: Double, cyl: Int, code: String = "") = Engine("$trim · 가솔린 %.1f".format(l), "가솔린", l, cyl, code)
    private fun diesel(trim: String, l: Double, cyl: Int, code: String = "") = Engine("$trim · 디젤 %.1f".format(l), "디젤", l, cyl, code)
    private fun hev(trim: String, l: Double, cyl: Int, code: String = "") = Engine("$trim · 하이브리드 %.1f".format(l), "하이브리드", l, cyl, code)
    private fun phev(trim: String, l: Double, cyl: Int, code: String = "") = Engine("$trim · 플러그인 하이브리드 %.1f".format(l), "하이브리드", l, cyl, code)
    private fun ev(trim: String) = Engine("$trim · 전기", "전기", null, null)

    private val B = Brand.BMW; private val M = Brand.MERCEDES; private val A = Brand.AUDI; private val V = Brand.VOLKSWAGEN
    private val T = Brand.TOYOTA; private val L = Brand.LEXUS; private val HO = Brand.HONDA; private val TS = Brand.TESLA
    private val VO = Brand.VOLVO; private val P = Brand.PORSCHE; private val F = Brand.FORD; private val MI = Brand.MINI
    private val LR = Brand.LAND_ROVER; private val J = Brand.JEEP; private val LI = Brand.LINCOLN; private val CA = Brand.CADILLAC
    private val PE = Brand.PEUGEOT; private val N = Brand.NISSAN; private val PS = Brand.POLESTAR; private val BY = Brand.BYD

    val LIST: List<Generation> = listOf(
        // ── BMW
        g(B, "1시리즈", "F40", 2019, null, gas("118i", 1.5, 3, "B38"), gas("120i", 2.0, 4, "B48"), diesel("118d", 2.0, 4, "B47"), gas("M135i", 2.0, 4, "B48")),
        g(B, "1시리즈", "F20", 2011, 2019, gas("118i", 1.5, 3, "B38"), diesel("118d", 2.0, 4, "N47/B47"), diesel("120d", 2.0, 4, "N47/B47"), gas("M140i", 3.0, 6, "B58")),
        g(B, "2시리즈 그란쿠페", "F74", 2024, null, gas("220", 1.5, 3, "B38"), gas("M235", 2.0, 4, "B48")),
        g(B, "2시리즈 그란쿠페", "F44", 2020, null, gas("220i", 2.0, 4, "B48"), gas("M235i", 2.0, 4, "B48")),
        g(B, "2시리즈 액티브 투어러", "F45", 2014, 2021, gas("218i", 1.5, 3, "B38"), diesel("218d", 2.0, 4, "B47")),
        g(B, "2시리즈 액티브 투어러", "U06", 2022, null, gas("220i", 1.5, 3, "B38"), diesel("218d", 2.0, 4, "B47")),
        g(B, "3시리즈", "G20", 2019, null, gas("320i", 2.0, 4, "B48"), gas("330i", 2.0, 4, "B48"), diesel("320d", 2.0, 4, "B47"), phev("330e", 2.0, 4, "B48"), gas("M340i", 3.0, 6, "B58")),
        g(B, "3시리즈", "F30", 2012, 2019, gas("320i", 2.0, 4, "N20/B48"), gas("328i · 330i", 2.0, 4, "N20/B48"), diesel("320d", 2.0, 4, "N47/B47"), diesel("330d", 3.0, 6, "N57/B57"), gas("340i", 3.0, 6, "B58")),
        g(B, "3시리즈", "E90", 2005, 2012, gas("320i", 2.0, 4, "N46"), diesel("320d", 2.0, 4, "N47"), gas("328i", 3.0, 6, "N52")),
        g(B, "4시리즈", "G22 · G26", 2020, null, gas("420i", 2.0, 4, "B48"), gas("M440i", 3.0, 6, "B58"), ev("i4 eDrive40 · M50")),
        g(B, "4시리즈", "F32 · F36", 2013, 2020, gas("420i", 2.0, 4, "B48"), diesel("420d", 2.0, 4, "B47"), gas("440i", 3.0, 6, "B58")),
        g(B, "5시리즈", "G60", 2023, null, gas("520i", 2.0, 4, "B48"), phev("530e", 2.0, 4, "B48"), diesel("523d", 2.0, 4, "B47"), ev("i5 eDrive40 · M60")),
        g(B, "5시리즈", "G30", 2017, 2023, gas("520i", 2.0, 4, "B48"), gas("530i", 2.0, 4, "B48"), diesel("520d", 2.0, 4, "B47"), diesel("530d", 3.0, 6, "B57"), phev("530e", 2.0, 4, "B48"), gas("540i", 3.0, 6, "B58")),
        g(B, "5시리즈", "F10", 2010, 2017, gas("520i", 2.0, 4, "N20"), gas("528i", 2.0, 4, "N20"), diesel("520d", 2.0, 4, "N47/B47"), diesel("530d", 3.0, 6, "N57"), gas("535i", 3.0, 6, "N55")),
        g(B, "6시리즈 GT", "G32", 2017, 2023, gas("630i", 2.0, 4, "B48"), diesel("620d · 630d", 2.0, 4, "B47"), gas("640i", 3.0, 6, "B58")),
        g(B, "7시리즈", "G70", 2022, null, gas("740i", 3.0, 6, "B58"), diesel("740d", 3.0, 6, "B57"), phev("750e", 3.0, 6, "B58"), ev("i7")),
        g(B, "7시리즈", "G11 · G12", 2015, 2022, gas("730Li · 740Li", 3.0, 6, "B58"), diesel("730Ld", 3.0, 6, "B57"), gas("750Li", 4.4, 8, "N63"), phev("745Le", 3.0, 6, "B58")),
        g(B, "X1", "U11", 2022, null, gas("sDrive20i", 2.0, 4, "B48"), diesel("sDrive18d", 2.0, 4, "B47"), ev("iX1")),
        g(B, "X1", "F48", 2015, 2022, gas("sDrive20i", 2.0, 4, "B48"), diesel("sDrive18d · xDrive20d", 2.0, 4, "B47")),
        g(B, "X2", "U10", 2024, null, gas("sDrive20i", 2.0, 4, "B48"), gas("M35i", 2.0, 4, "B48"), ev("iX2")),
        g(B, "X2", "F39", 2018, 2023, gas("sDrive20i", 2.0, 4, "B48"), diesel("xDrive20d", 2.0, 4, "B47")),
        g(B, "X3", "G45", 2024, null, gas("20 xDrive", 2.0, 4, "B48"), gas("M50 xDrive", 3.0, 6, "B58")),
        g(B, "X3", "G01", 2017, 2024, gas("xDrive20i · 30i", 2.0, 4, "B48"), diesel("xDrive20d", 2.0, 4, "B47"), diesel("xDrive30d", 3.0, 6, "B57"), phev("xDrive30e", 2.0, 4, "B48"), gas("M40i", 3.0, 6, "B58"), ev("iX3")),
        g(B, "X3", "F25", 2010, 2017, diesel("xDrive20d", 2.0, 4, "N47/B47"), diesel("xDrive30d", 3.0, 6, "N57")),
        g(B, "X4", "F26", 2014, 2018, diesel("xDrive20d", 2.0, 4, "N47/B47"), diesel("xDrive30d", 3.0, 6, "N57")),
        g(B, "X4", "G02", 2018, null, gas("xDrive20i", 2.0, 4, "B48"), diesel("xDrive20d", 2.0, 4, "B47"), gas("M40i", 3.0, 6, "B58")),
        g(B, "X5", "G05", 2018, null, gas("xDrive40i", 3.0, 6, "B58"), diesel("xDrive30d", 3.0, 6, "B57"), phev("xDrive50e · 45e", 3.0, 6, "B58"), gas("M60i", 4.4, 8, "N63/S68")),
        g(B, "X5", "F15", 2013, 2018, diesel("xDrive30d", 3.0, 6, "N57"), gas("xDrive35i", 3.0, 6, "N55"), diesel("M50d", 3.0, 6, "N57S")),
        g(B, "X6", "F16", 2014, 2019, diesel("xDrive30d", 3.0, 6, "N57"), diesel("M50d", 3.0, 6, "N57S"), gas("xDrive35i", 3.0, 6, "N55")),
        g(B, "X6", "G06", 2019, null, gas("xDrive40i", 3.0, 6, "B58"), diesel("xDrive30d", 3.0, 6, "B57"), gas("M60i", 4.4, 8, "S68")),
        g(B, "X7", "G07", 2019, null, gas("xDrive40i", 3.0, 6, "B58"), diesel("xDrive40d", 3.0, 6, "B57"), gas("M60i", 4.4, 8, "S68")),
        g(B, "iX", "I20", 2021, null, ev("iX xDrive40 · 50 · M60")),
        g(B, "Z4", "E89", 2009, 2016, gas("sDrive20i · 28i", 2.0, 4, "N20"), gas("sDrive35i", 3.0, 6, "N54")),
        g(B, "Z4", "G29", 2019, null, gas("sDrive20i", 2.0, 4, "B48"), gas("M40i", 3.0, 6, "B58")),
        g(B, "M3 · M4", "G80 · G82", 2021, null, gas("M3 · M4", 3.0, 6, "S58")),

        // ── 메르세데스-벤츠
        g(M, "A클래스", "W176", 2012, 2018, gas("A200 · A250", 2.0, 4, "M270"), diesel("A200d", 2.1, 4, "OM651")),
        g(M, "A클래스", "W177 · V177", 2018, null, gas("A220", 2.0, 4, "M260"), gas("A35 AMG", 2.0, 4, "M260")),
        g(M, "CLA", "C117", 2013, 2019, gas("CLA250", 2.0, 4, "M270"), diesel("CLA200d · 220d", 2.1, 4, "OM651"), gas("CLA45 AMG", 2.0, 4, "M133")),
        g(M, "CLA", "C118", 2019, null, gas("CLA250", 2.0, 4, "M260"), gas("CLA45 S AMG", 2.0, 4, "M139")),
        g(M, "C클래스", "W206", 2021, null, gas("C200", 1.5, 4, "M254"), gas("C300", 2.0, 4, "M254"), diesel("C220d", 2.0, 4, "OM654M"), gas("C43 AMG", 2.0, 4, "M139l")),
        g(M, "C클래스", "W205", 2014, 2021, gas("C200", 2.0, 4, "M274/M264"), gas("C300", 2.0, 4, "M274/M264"), diesel("C220d", 2.1, 4, "OM651/OM654"), gas("C43 AMG", 3.0, 6, "M276")),
        g(M, "C클래스", "W204", 2007, 2014, gas("C200", 1.8, 4, "M271"), diesel("C220 CDI", 2.1, 4, "OM651"), gas("C250", 1.8, 4, "M271")),
        g(M, "E클래스", "W214", 2023, null, gas("E200", 2.0, 4, "M254"), gas("E300", 2.0, 4, "M254"), diesel("E220d", 2.0, 4, "OM654M"), gas("E450", 3.0, 6, "M256M"), phev("E300e", 2.0, 4, "M254")),
        g(M, "E클래스", "W213", 2016, 2023, gas("E250 · E300", 2.0, 4, "M274/M264"), diesel("E220d", 2.0, 4, "OM654"), diesel("E350d", 3.0, 6, "OM642/OM656"), gas("E350 · E450", 3.0, 6, "M276/M256"), phev("E300e", 2.0, 4, "M274")),
        g(M, "E클래스", "W212", 2009, 2016, gas("E300", 3.5, 6, "M272/M276"), diesel("E220 CDI · E250 CDI", 2.1, 4, "OM651"), diesel("E350 블루텍", 3.0, 6, "OM642")),
        g(M, "CLS", "C218", 2011, 2018, diesel("CLS250d · 350d", 2.1, 4, "OM651/OM642"), gas("CLS400", 3.0, 6, "M276")),
        g(M, "CLS", "C257", 2018, 2023, diesel("CLS400d", 2.9, 6, "OM656"), gas("CLS450", 3.0, 6, "M256"), gas("CLS53 AMG", 3.0, 6, "M256")),
        g(M, "S클래스", "W223", 2020, null, gas("S500", 3.0, 6, "M256M"), gas("S580", 4.0, 8, "M176"), diesel("S350d · S400d", 2.9, 6, "OM656")),
        g(M, "S클래스", "W222", 2013, 2020, gas("S350 · S450", 3.0, 6, "M276/M256"), gas("S500 · S560", 4.7, 8, "M278/M176"), diesel("S350d", 3.0, 6, "OM642/OM656")),
        g(M, "GLA", "X156", 2014, 2020, gas("GLA250", 2.0, 4, "M270"), diesel("GLA200d · 220d", 2.1, 4, "OM651")),
        g(M, "GLA", "H247", 2020, null, gas("GLA250", 2.0, 4, "M260")),
        g(M, "GLB", "X247", 2019, null, gas("GLB250", 2.0, 4, "M260"), diesel("GLB220d", 2.0, 4, "OM654q")),
        g(M, "GLC", "X254", 2022, null, gas("GLC300", 2.0, 4, "M254"), diesel("GLC220d", 2.0, 4, "OM654M"), phev("GLC350e", 2.0, 4, "M254")),
        g(M, "GLC", "X253 · C253", 2015, 2022, gas("GLC300", 2.0, 4, "M274/M264"), diesel("GLC220d · 250d", 2.1, 4, "OM651/OM654"), gas("GLC43 AMG", 3.0, 6, "M276")),
        g(M, "GLE", "V167", 2019, null, gas("GLE450", 3.0, 6, "M256"), diesel("GLE300d", 2.0, 4, "OM654"), diesel("GLE400d · 450d", 2.9, 6, "OM656"), phev("GLE350de · 400e", 2.0, 4, "OM654/M254")),
        g(M, "GLE", "W166", 2015, 2019, diesel("GLE350d", 3.0, 6, "OM642"), gas("GLE400", 3.0, 6, "M276")),
        g(M, "GLS", "X166", 2016, 2019, diesel("GLS350d", 3.0, 6, "OM642"), gas("GLS400 · 500", 3.0, 6, "M276")),
        g(M, "GLS", "X167", 2019, null, gas("GLS450 · 580", 3.0, 6, "M256"), diesel("GLS400d", 2.9, 6, "OM656")),
        g(M, "G클래스", "W463", 1990, 2018, diesel("G350d", 3.0, 6, "OM642"), gas("G63 AMG", 5.5, 8, "M157")),
        g(M, "G클래스", "W463A", 2018, null, diesel("G400d", 2.9, 6, "OM656"), gas("G63 AMG", 4.0, 8, "M177"), ev("G580 EQ")),
        g(M, "EQA · EQB", "H243 · X243", 2021, null, ev("EQA250 · EQB300")),
        g(M, "EQE", "V295 · X294", 2022, null, ev("EQE350 · EQE SUV")),
        g(M, "EQS", "V297 · X296", 2021, null, ev("EQS450 · 580 · EQS SUV")),
        g(M, "스프린터", "VS30", 2018, null, diesel("스프린터", 2.1, 4, "OM651/OM654")),

        // ── 아우디
        g(A, "A3", "8Y", 2020, null, gas("40 TFSI", 2.0, 4, "EA888"), gas("S3", 2.0, 4, "EA888")),
        g(A, "A3", "8V", 2013, 2020, gas("40 TFSI", 2.0, 4, "EA888"), diesel("30 · 35 TDI", 2.0, 4, "EA288")),
        g(A, "A4", "B9", 2015, null, gas("40 TFSI · 45 TFSI", 2.0, 4, "EA888"), diesel("35 · 40 TDI", 2.0, 4, "EA288"), gas("S4", 3.0, 6, "EA839")),
        g(A, "A4", "B8", 2008, 2015, gas("2.0 TFSI", 2.0, 4, "EA888"), diesel("2.0 TDI", 2.0, 4, "EA189")),
        g(A, "A5", "8T", 2007, 2016, gas("2.0 TFSI", 2.0, 4, "EA888"), diesel("2.0 TDI", 2.0, 4, "EA189")),
        g(A, "A5", "F5", 2016, 2024, gas("40 · 45 TFSI", 2.0, 4, "EA888"), diesel("40 TDI", 2.0, 4, "EA288")),
        g(A, "A6", "C8", 2018, null, gas("45 TFSI", 2.0, 4, "EA888"), diesel("40 TDI", 2.0, 4, "EA288"), diesel("50 TDI", 3.0, 6, "EA897"), gas("55 TFSI", 3.0, 6, "EA839")),
        g(A, "A6", "C7", 2011, 2018, gas("35 · 45 TFSI", 2.0, 4, "EA888"), diesel("35 TDI · 2.0 TDI", 2.0, 4, "EA189/EA288"), diesel("3.0 TDI", 3.0, 6, "EA897")),
        g(A, "A7", "4G", 2010, 2018, diesel("3.0 TDI · 50 TDI", 3.0, 6, "EA897"), gas("3.0 TFSI", 3.0, 6, "EA837")),
        g(A, "A7", "4K", 2018, null, gas("45 · 55 TFSI", 3.0, 6, "EA839"), diesel("50 TDI", 3.0, 6, "EA897")),
        g(A, "A8", "D4", 2010, 2017, diesel("3.0 TDI", 3.0, 6, "EA897"), gas("3.0 TFSI", 3.0, 6, "EA837"), gas("4.0 TFSI", 4.0, 8, "EA824")),
        g(A, "A8", "D5", 2017, null, gas("55 · 60 TFSI", 3.0, 6, "EA839"), diesel("50 TDI", 3.0, 6, "EA897")),
        g(A, "Q2", "GA", 2016, null, diesel("35 TDI", 2.0, 4, "EA288")),
        g(A, "Q3", "8U", 2011, 2018, diesel("2.0 TDI", 2.0, 4, "EA189/EA288")),
        g(A, "Q3", "F3", 2018, null, gas("35 · 40 TFSI", 2.0, 4, "EA888"), diesel("35 TDI", 2.0, 4, "EA288")),
        g(A, "Q5", "FY", 2017, 2024, gas("45 TFSI", 2.0, 4, "EA888"), diesel("40 TDI", 2.0, 4, "EA288"), phev("55 TFSI e", 2.0, 4, "EA888")),
        g(A, "Q5", "8R", 2008, 2017, diesel("2.0 TDI", 2.0, 4, "EA189"), diesel("3.0 TDI", 3.0, 6, "EA897")),
        g(A, "Q7", "4L", 2006, 2015, diesel("3.0 TDI", 3.0, 6, "EA896"), gas("3.6 FSI", 3.6, 6, "VR6")),
        g(A, "Q7", "4M", 2015, null, gas("45 · 55 TFSI", 3.0, 6, "EA839"), diesel("45 · 50 TDI", 3.0, 6, "EA897")),
        g(A, "Q8", "4M8", 2018, null, gas("55 TFSI", 3.0, 6, "EA839"), diesel("50 TDI", 3.0, 6, "EA897")),
        g(A, "Q4 e-tron", "F4", 2021, null, ev("Q4 40 · 45 e-tron")),
        g(A, "e-tron · Q8 e-tron", "GE", 2019, null, ev("e-tron 50 · 55")),
        g(A, "e-tron GT", "1세대", 2021, null, ev("e-tron GT · RS e-tron GT")),

        // ── 폭스바겐
        g(V, "골프", "Mk8", 2019, null, diesel("2.0 TDI", 2.0, 4, "EA288 evo"), gas("GTI", 2.0, 4, "EA888")),
        g(V, "골프", "Mk7", 2012, 2019, diesel("1.6 · 2.0 TDI", 2.0, 4, "EA288"), gas("GTI", 2.0, 4, "EA888")),
        g(V, "제타", "A6 (Mk6)", 2011, 2018, diesel("1.6 · 2.0 TDI", 2.0, 4, "EA189/EA288"), gas("1.4 TSI", 1.4, 4, "EA211")),
        g(V, "제타", "A7", 2018, null, gas("1.4 TSI · 1.5 TSI", 1.5, 4, "EA211")),
        g(V, "파사트", "B7", 2011, 2015, diesel("2.0 TDI", 2.0, 4, "EA189"), gas("2.5", 2.5, 5, "EA855")),
        g(V, "파사트", "B8", 2015, 2023, diesel("2.0 TDI", 2.0, 4, "EA288"), gas("2.0 TSI", 2.0, 4, "EA888")),
        g(V, "아테온", "3H", 2017, 2024, diesel("2.0 TDI", 2.0, 4, "EA288")),
        g(V, "티구안", "3세대", 2024, null, diesel("2.0 TDI", 2.0, 4, "EA288 evo"), gas("2.0 TSI", 2.0, 4, "EA888")),
        g(V, "티구안", "AD1 · BW2", 2016, 2024, diesel("2.0 TDI", 2.0, 4, "EA288"), gas("2.0 TSI", 2.0, 4, "EA888")),
        g(V, "티구안", "5N", 2007, 2016, diesel("2.0 TDI", 2.0, 4, "EA189")),
        g(V, "투아렉", "7P", 2010, 2018, diesel("3.0 TDI", 3.0, 6, "EA897"), diesel("4.2 TDI", 4.2, 8, "EA898")),
        g(V, "투아렉", "CR", 2018, null, diesel("3.0 TDI", 3.0, 6, "EA897")),
        g(V, "ID.4", "E21", 2021, null, ev("ID.4")),

        // ── 토요타
        g(T, "캠리", "XV80", 2024, null, hev("2.5 하이브리드", 2.5, 4, "A25A-FXS")),
        g(T, "캠리", "XV70", 2017, 2024, hev("2.5 하이브리드", 2.5, 4, "A25A-FXS"), gas("2.5", 2.5, 4, "A25A-FKS")),
        g(T, "캠리", "XV50", 2011, 2017, gas("2.5", 2.5, 4, "2AR-FE"), hev("2.5 하이브리드", 2.5, 4, "2AR-FXE")),
        g(T, "라브4", "XA50", 2018, null, hev("2.5 하이브리드", 2.5, 4, "A25A-FXS"), phev("2.5 PHEV", 2.5, 4, "A25A-FXS")),
        g(T, "라브4", "XA40", 2012, 2018, gas("2.5", 2.5, 4, "2AR-FE"), hev("2.5 하이브리드", 2.5, 4, "2AR-FXE")),
        g(T, "프리우스", "XW60", 2023, null, hev("2.0 하이브리드", 2.0, 4, "M20A-FXS"), phev("2.0 PHEV", 2.0, 4, "M20A-FXS")),
        g(T, "프리우스", "XW50", 2015, 2022, hev("1.8 하이브리드", 1.8, 4, "2ZR-FXE"), phev("1.8 PHEV (프라임)", 1.8, 4, "2ZR-FXE")),
        g(T, "크라운", "16세대", 2023, null, hev("2.5 하이브리드", 2.5, 4, "A25A-FXS"), hev("2.4 듀얼부스트", 2.4, 4, "T24A-FTS")),
        g(T, "시에나", "XL30", 2010, 2020, gas("3.5 V6", 3.5, 6, "2GR-FE / 2GR-FKS")),
        g(T, "시에나", "XL40", 2021, null, hev("2.5 하이브리드", 2.5, 4, "A25A-FXS")),
        g(T, "하이랜더", "XU70", 2020, null, hev("2.5 하이브리드", 2.5, 4, "A25A-FXS")),
        g(T, "알파드", "AH30", 2015, 2023, hev("2.5 하이브리드", 2.5, 4, "2AR-FXE")),
        g(T, "알파드", "AH40", 2023, null, hev("2.5 하이브리드", 2.5, 4, "A25A-FXS")),
        g(T, "GR86", "ZN8", 2022, null, gas("2.4", 2.4, 4, "FA24")),
        g(T, "bZ4X", "1세대", 2022, null, ev("bZ4X")),

        // ── 렉서스
        g(L, "ES", "XZ10", 2018, null, hev("ES300h", 2.5, 4, "A25A-FXS")),
        g(L, "ES", "XV60", 2012, 2018, hev("ES300h", 2.5, 4, "2AR-FXE"), gas("ES350", 3.5, 6, "2GR-FE")),
        g(L, "NX", "AZ20", 2021, null, hev("NX350h", 2.5, 4, "A25A-FXS"), phev("NX450h+", 2.5, 4, "A25A-FXS")),
        g(L, "NX", "AZ10", 2014, 2021, hev("NX300h", 2.5, 4, "2AR-FXE")),
        g(L, "RX", "AL30", 2022, null, hev("RX350h", 2.5, 4, "A25A-FXS"), phev("RX450h+", 2.5, 4, "A25A-FXS"), hev("RX500h", 2.4, 4, "T24A-FTS")),
        g(L, "RX", "AL20", 2015, 2022, hev("RX450h", 3.5, 6, "2GR-FXS")),
        g(L, "UX", "ZA10", 2018, null, hev("UX250h · 300h", 2.0, 4, "M20A-FXS")),
        g(L, "LS", "XF40", 2006, 2017, gas("LS460", 4.6, 8, "1UR-FSE"), hev("LS600hL", 5.0, 8, "2UR-FSE")),
        g(L, "LS", "XF50", 2017, null, hev("LS500h", 3.5, 6, "8GR-FXS"), gas("LS500", 3.4, 6, "V35A-FTS")),
        g(L, "IS", "XE20", 2005, 2013, gas("IS250", 2.5, 6, "4GR-FSE")),
        g(L, "IS", "XE30", 2013, null, gas("IS250 · IS300", 2.0, 4, "8AR-FTS"), hev("IS300h", 2.5, 4, "2AR-FSE")),
        g(L, "RZ", "1세대", 2023, null, ev("RZ450e")),

        // ── 혼다
        g(HO, "어코드", "11세대", 2023, null, hev("2.0 하이브리드", 2.0, 4, "LFB")),
        g(HO, "어코드", "CV (10세대)", 2018, 2023, gas("1.5 터보", 1.5, 4, "L15B"), hev("2.0 하이브리드", 2.0, 4, "LFB")),
        g(HO, "어코드", "CR (9세대)", 2013, 2017, gas("2.4", 2.4, 4, "K24W"), gas("3.5", 3.5, 6, "J35Y"), hev("2.0 하이브리드", 2.0, 4, "LFA")),
        g(HO, "CR-V", "6세대", 2023, null, gas("1.5 터보", 1.5, 4, "L15B"), hev("2.0 하이브리드", 2.0, 4, "LFB")),
        g(HO, "CR-V", "RW (5세대)", 2017, 2022, gas("1.5 터보", 1.5, 4, "L15B"), hev("2.0 하이브리드", 2.0, 4, "LFB")),
        g(HO, "오딧세이", "RL5", 2011, 2017, gas("3.5 V6", 3.5, 6, "J35Z")),
        g(HO, "오딧세이", "RL6", 2018, null, gas("3.5 V6", 3.5, 6, "J35Y")),
        g(HO, "파일럿", "3세대", 2015, 2022, gas("3.5 V6", 3.5, 6, "J35Y")),
        g(HO, "파일럿", "4세대", 2023, null, gas("3.5 V6", 3.5, 6, "J35Y")),

        // ── 테슬라
        g(TS, "모델 3", "Highland", 2023, null, ev("모델 3 RWD · 롱레인지 · 퍼포먼스")),
        g(TS, "모델 3", "초기형", 2019, 2023, ev("모델 3 스탠다드 · 롱레인지 · 퍼포먼스")),
        g(TS, "모델 Y", "Juniper", 2025, null, ev("모델 Y RWD · 롱레인지")),
        g(TS, "모델 Y", "초기형", 2021, 2025, ev("모델 Y RWD · 롱레인지 · 퍼포먼스")),
        g(TS, "모델 S", "초기형", 2017, 2021, ev("모델 S 75D · 100D · P100D · 롱레인지")),
        g(TS, "모델 S", "Palladium", 2021, null, ev("모델 S")),
        g(TS, "모델 X", "초기형", 2017, 2021, ev("모델 X 75D · 100D · P100D · 롱레인지")),
        g(TS, "모델 X", "Palladium", 2021, null, ev("모델 X")),

        // ── 볼보
        g(VO, "XC40", "536", 2018, null, gas("B4", 2.0, 4, "B4204 (마일드 하이브리드)"), ev("EX40 · 리차지")),
        g(VO, "XC60", "246 (2세대)", 2017, null, gas("B5 · B6", 2.0, 4, "B420 (마일드 하이브리드)"), diesel("D4", 2.0, 4, "D4204"), phev("T8", 2.0, 4, "B4204")),
        g(VO, "XC60", "156 (1세대)", 2008, 2017, diesel("D4 · D5", 2.0, 4, "D4204/D5244"), gas("T5 · T6", 2.0, 4, "B4204")),
        g(VO, "XC90", "275 (1세대)", 2002, 2014, diesel("D5", 2.4, 5, "D5244"), gas("3.2", 3.2, 6, "B6324")),
        g(VO, "XC90", "256 (2세대)", 2015, null, gas("B5 · B6", 2.0, 4, "B420 (마일드 하이브리드)"), diesel("D5", 2.0, 4, "D4204"), phev("T8", 2.0, 4, "B4204")),
        g(VO, "S60", "134 (2세대)", 2010, 2018, diesel("D4 · D5", 2.0, 4, "D4204/D5244"), gas("T5 · T6", 2.0, 4, "B4204")),
        g(VO, "S60", "224 (3세대)", 2018, null, gas("B5", 2.0, 4, "B420 (마일드 하이브리드)"), phev("T8", 2.0, 4, "B4204")),
        g(VO, "S90", "234", 2016, null, gas("B5 · B6", 2.0, 4, "B420 (마일드 하이브리드)"), diesel("D4 · D5", 2.0, 4, "D4204"), phev("T8", 2.0, 4, "B4204")),
        g(VO, "V60 크로스컨트리", "225", 2018, null, gas("B5", 2.0, 4, "B420 (마일드 하이브리드)")),
        g(VO, "V90 크로스컨트리", "235", 2016, null, gas("B5 · B6", 2.0, 4, "B420 (마일드 하이브리드)"), diesel("D5", 2.0, 4, "D4204")),
        g(VO, "EX30", "1세대", 2024, null, ev("EX30")),

        // ── 포르쉐
        g(P, "카이엔", "E3 (9Y0)", 2017, null, gas("카이엔", 3.0, 6, "EA839"), gas("카이엔 S", 2.9, 6, "EA839 2.9T"), gas("카이엔 GTS · 터보", 4.0, 8, "EA825"), phev("카이엔 E-하이브리드", 3.0, 6, "EA839")),
        g(P, "카이엔", "E2 (92A)", 2010, 2017, gas("카이엔", 3.6, 6, "VR6"), diesel("카이엔 디젤", 3.0, 6, "EA897"), gas("카이엔 S", 3.6, 6, "3.6T")),
        g(P, "마칸", "95B", 2014, null, gas("마칸", 2.0, 4, "EA888"), gas("마칸 S · GTS", 2.9, 6, "EA839 2.9T"), diesel("마칸 S 디젤", 3.0, 6, "EA897")),
        g(P, "마칸 일렉트릭", "1세대", 2024, null, ev("마칸 4 · 터보")),
        g(P, "911", "992", 2019, null, gas("카레라 · S", 3.0, 6, "9A2 Evo 3.0T")),
        g(P, "911", "991", 2011, 2019, gas("카레라 · S", 3.0, 6, "9A2 3.0T (2016~)")),
        g(P, "파나메라", "971", 2016, 2023, gas("파나메라 · 4", 2.9, 6, "EA839 2.9T"), gas("GTS · 터보", 4.0, 8, "EA825"), phev("4 E-하이브리드", 2.9, 6, "EA839")),
        g(P, "파나메라", "3세대", 2023, null, gas("파나메라 · 4", 2.9, 6, "EA839 2.9T"), phev("4 E-하이브리드", 2.9, 6, "EA839")),
        g(P, "타이칸", "J1", 2020, null, ev("타이칸 · 4S · 터보")),

        // ── 포드
        g(F, "익스플로러", "U625 (6세대)", 2019, null, gas("2.3 에코부스트", 2.3, 4, "2.3 EcoBoost"), gas("3.0 에코부스트 (ST)", 3.0, 6, "3.0 EcoBoost"), hev("3.3 하이브리드", 3.3, 6, "3.3 Duratec")),
        g(F, "익스플로러", "U502 (5세대)", 2011, 2019, gas("2.3 에코부스트", 2.3, 4, "2.3 EcoBoost"), gas("3.5 V6", 3.5, 6, "3.5 Ti-VCT")),
        g(F, "머스탱", "S650", 2023, null, gas("2.3 에코부스트", 2.3, 4, "2.3 EcoBoost"), gas("GT 5.0", 5.0, 8, "Coyote")),
        g(F, "머스탱", "S550", 2015, 2023, gas("2.3 에코부스트", 2.3, 4, "2.3 EcoBoost"), gas("GT 5.0", 5.0, 8, "Coyote")),
        g(F, "브롱코", "U725", 2021, null, gas("2.7 에코부스트", 2.7, 6, "2.7 EcoBoost")),
        g(F, "레인저", "P703", 2022, null, diesel("2.0 바이터보", 2.0, 4, "2.0 EcoBlue")),

        // ── 미니
        g(MI, "쿠퍼 (3도어 · 5도어)", "F66 · F67", 2024, null, gas("쿠퍼 C", 1.5, 3, "B38"), gas("쿠퍼 S", 2.0, 4, "B48"), ev("쿠퍼 E · SE")),
        g(MI, "쿠퍼 (3도어 · 5도어)", "F56 · F55", 2014, 2024, gas("쿠퍼", 1.5, 3, "B38"), gas("쿠퍼 S", 2.0, 4, "B48"), diesel("쿠퍼 D · SD", 1.5, 3, "B37"), ev("쿠퍼 SE")),
        g(MI, "컨트리맨", "U25", 2024, null, gas("컨트리맨 C · S", 2.0, 4, "B48"), ev("컨트리맨 E · SE")),
        g(MI, "컨트리맨", "F60", 2017, 2024, gas("쿠퍼 · 쿠퍼 S", 2.0, 4, "B48"), diesel("쿠퍼 D · SD", 2.0, 4, "B47"), phev("쿠퍼 SE ALL4", 1.5, 3, "B38")),
        g(MI, "클럽맨", "F54", 2015, 2024, gas("쿠퍼 · 쿠퍼 S", 2.0, 4, "B48"), diesel("쿠퍼 D · SD", 2.0, 4, "B47")),

        // ── 랜드로버
        g(LR, "디펜더", "L663", 2020, null, diesel("D250 · D300", 3.0, 6, "인제니움 D6"), gas("P300", 2.0, 4, "인제니움 P4"), gas("P400", 3.0, 6, "인제니움 P6")),
        g(LR, "레인지로버", "L460", 2022, null, diesel("D350", 3.0, 6, "인제니움 D6"), gas("P400 · P530", 3.0, 6, "인제니움 P6 / N63"), phev("P550e", 3.0, 6, "인제니움 P6")),
        g(LR, "레인지로버", "L405", 2012, 2022, diesel("SDV6 · SDV8 · D350", 3.0, 6, "TDV6/인제니움"), gas("V8 수퍼차저", 5.0, 8, "AJ133")),
        g(LR, "레인지로버 스포츠", "L461", 2022, null, diesel("D300 · D350", 3.0, 6, "인제니움 D6"), gas("P360 · P400", 3.0, 6, "인제니움 P6"), phev("P550e", 3.0, 6, "인제니움 P6")),
        g(LR, "레인지로버 스포츠", "L494", 2013, 2022, diesel("SDV6 · D300", 3.0, 6, "TDV6/인제니움")),
        g(LR, "레인지로버 이보크", "L538", 2011, 2018, diesel("TD4 · SD4", 2.0, 4, "인제니움 D4 / 2.2 TD4"), gas("Si4", 2.0, 4, "Si4")),
        g(LR, "레인지로버 이보크", "L551", 2019, null, diesel("D180 · D200", 2.0, 4, "인제니움 D4"), gas("P250", 2.0, 4, "인제니움 P4")),
        g(LR, "레인지로버 벨라", "L560", 2017, null, diesel("D200 · D300", 2.0, 4, "인제니움 D4"), gas("P250 · P400", 2.0, 4, "인제니움 P4")),
        g(LR, "디스커버리", "L319 (디스커버리 4)", 2009, 2016, diesel("TDV6 · SDV6", 3.0, 6, "TDV6")),
        g(LR, "디스커버리", "L462", 2017, null, diesel("D250 · D300", 3.0, 6, "인제니움 D6")),
        g(LR, "디스커버리 스포츠", "L550", 2015, null, diesel("D165 · D200", 2.0, 4, "인제니움 D4"), gas("P250", 2.0, 4, "인제니움 P4")),

        // ── 지프
        g(J, "랭글러", "JL", 2018, null, gas("2.0 터보", 2.0, 4, "GME"), gas("3.6 V6", 3.6, 6, "펜타스타"), phev("4xe", 2.0, 4, "GME")),
        g(J, "랭글러", "JK", 2007, 2018, gas("3.6 V6", 3.6, 6, "펜타스타"), diesel("2.8 CRD", 2.8, 4, "VM")),
        g(J, "그랜드 체로키", "WL", 2021, null, gas("3.6 V6", 3.6, 6, "펜타스타"), phev("4xe", 2.0, 4, "GME")),
        g(J, "그랜드 체로키", "WK2", 2010, 2021, gas("3.6 V6", 3.6, 6, "펜타스타"), diesel("3.0 CRD", 3.0, 6, "VM")),
        g(J, "컴패스", "MK", 2007, 2016, gas("2.4", 2.4, 4, "GEMA 2.4"), diesel("2.0 CRD", 2.0, 4, "VW 2.0 TDI")),
        g(J, "컴패스", "MP", 2017, null, gas("2.4", 2.4, 4, "타이거샤크")),
        g(J, "레니게이드", "BU", 2015, null, gas("1.3 터보", 1.3, 4, "GSE"), gas("2.4", 2.4, 4, "타이거샤크"), diesel("2.0 멀티젯", 2.0, 4, "멀티젯")),
        g(J, "글래디에이터", "JT", 2020, null, gas("3.6 V6", 3.6, 6, "펜타스타")),

        // ── 링컨
        g(LI, "에비에이터", "U611", 2020, null, gas("3.0 트윈터보", 3.0, 6, "3.0 EcoBoost")),
        g(LI, "노틸러스", "U540", 2019, null, gas("2.0 터보", 2.0, 4, "2.0 EcoBoost"), hev("2.0 하이브리드", 2.0, 4, "2.0 EcoBoost (2024~)")),
        g(LI, "코세어", "CX483", 2020, null, gas("2.0 터보", 2.0, 4, "2.0 EcoBoost"), phev("그랜드 투어링", 2.5, 4, "2.5 Duratec")),
        g(LI, "MKZ", "CD533", 2013, 2020, gas("2.0 터보", 2.0, 4, "2.0 EcoBoost"), hev("2.0 하이브리드", 2.0, 4, "2.0 Duratec")),
        g(LI, "네비게이터", "U326", 2007, 2017, gas("5.4 V8 / 3.5 트윈터보", 3.5, 6, "3.5 EcoBoost (2015~)")),
        g(LI, "네비게이터", "U554", 2018, null, gas("3.5 트윈터보", 3.5, 6, "3.5 EcoBoost")),

        // ── 캐딜락
        g(CA, "에스컬레이드", "4세대", 2015, 2020, gas("6.2 V8", 6.2, 8, "L86")),
        g(CA, "에스컬레이드", "5세대", 2021, null, gas("6.2 V8", 6.2, 8, "L87")),
        g(CA, "XT4", "E2XX", 2019, null, gas("2.0 터보", 2.0, 4, "LSY")),
        g(CA, "XT5", "C1XX", 2017, null, gas("3.6 V6", 3.6, 6, "LGX"), gas("2.0 터보", 2.0, 4, "LSY")),
        g(CA, "XT6", "C1XX", 2019, null, gas("3.6 V6", 3.6, 6, "LGX")),
        g(CA, "CT4 · CT5", "1세대", 2020, null, gas("2.0 터보", 2.0, 4, "LSY")),
        g(CA, "CT6", "1세대", 2016, 2020, gas("3.6 V6", 3.6, 6, "LGX")),
        g(CA, "리릭", "BEV3", 2024, null, ev("리릭")),

        // ── 푸조
        g(PE, "3008", "T84 (1세대)", 2009, 2016, diesel("1.6 e-HDi", 1.6, 4, "DV6")),
        g(PE, "3008", "P84", 2016, 2024, diesel("1.5 · 2.0 BlueHDi", 1.5, 4, "DV5"), gas("1.2 퓨어텍", 1.2, 3, "EB2")),
        g(PE, "5008", "P87", 2017, 2024, diesel("1.5 · 2.0 BlueHDi", 1.5, 4, "DV5")),
        g(PE, "2008", "A94 (1세대)", 2013, 2019, diesel("1.6 BlueHDi", 1.6, 4, "DV6")),
        g(PE, "2008", "P24", 2020, null, diesel("1.5 BlueHDi", 1.5, 4, "DV5"), ev("e-2008")),
        g(PE, "308", "T9", 2013, 2021, diesel("1.6 · 2.0 BlueHDi", 1.6, 4, "DV6/DW10")),
        g(PE, "308", "P5", 2022, null, diesel("1.5 BlueHDi", 1.5, 4, "DV5")),
        g(PE, "508", "W2 (1세대)", 2011, 2018, diesel("2.0 HDi · BlueHDi", 2.0, 4, "DW10")),
        g(PE, "508", "R8", 2018, 2024, diesel("1.5 · 2.0 BlueHDi", 2.0, 4, "DW10")),

        // ── 닛산(2020년 국내 철수 · 정비는 계속)
        g(N, "알티마", "L34", 2019, 2020, gas("2.5", 2.5, 4, "PR25DD")),
        g(N, "알티마", "L33", 2013, 2019, gas("2.5", 2.5, 4, "QR25DE"), gas("3.5", 3.5, 6, "VQ35DE")),
        g(N, "로그", "T32", 2014, 2020, gas("2.5", 2.5, 4, "QR25DE"), hev("2.0 하이브리드", 2.0, 4, "MR20DD")),
        g(N, "패스파인더", "R52", 2013, 2020, gas("3.5 V6", 3.5, 6, "VQ35DD")),
        g(N, "리프", "ZE1", 2019, 2020, ev("리프")),

        // ── 폴스타
        g(PS, "폴스타 2", "1세대", 2022, null, ev("폴스타 2")),
        g(PS, "폴스타 4", "1세대", 2024, null, ev("폴스타 4")),

        // ── BYD
        g(BY, "아토 3", "1세대", 2025, null, ev("아토 3")),
        g(BY, "씰", "1세대", 2025, null, ev("씰")),
        g(BY, "씨라이언 7", "1세대", 2025, null, ev("씨라이언 7")),
    )
}
