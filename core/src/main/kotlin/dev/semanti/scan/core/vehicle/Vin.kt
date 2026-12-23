package dev.semanti.scan.core.vehicle

/** 제조사를 찾기 쉽게 묶는 지역(본사 기준) */
enum class Region(val label: String) { KOREA("한국"), GERMANY("독일"), JAPAN("일본"), USA("미국"), EUROPE("유럽"), CHINA("중국"), OTHERS("그 밖") }

/**
 * 제조사. 저장된 차량 기록이 이름(HYUNDAI 등)으로 되어 있어 이름은 바꾸지 않아요. 테마색은 앱 쪽에서 정해요.
 * @param en 영어 이름. 찾기와, 공개 자료(OBDb 저장소 이름)와 맞추는 데 써요
 */
enum class Brand(val label: String, val en: String, val region: Region) {
    HYUNDAI("현대", "Hyundai", Region.KOREA), KIA("기아", "Kia", Region.KOREA), GENESIS("제네시스", "Genesis", Region.KOREA), CHEVROLET("쉐보레", "Chevrolet", Region.KOREA),
    RENAULT_KOREA("르노코리아", "Renault Korea", Region.KOREA), KGM("KGM", "SsangYong", Region.KOREA),
    BMW("BMW", "BMW", Region.GERMANY), MERCEDES("벤츠", "Mercedes-Benz", Region.GERMANY), AUDI("아우디", "Audi", Region.GERMANY), VOLKSWAGEN("폭스바겐", "Volkswagen", Region.GERMANY), PORSCHE("포르쉐", "Porsche", Region.GERMANY),
    MINI("미니", "MINI", Region.GERMANY), OPEL("오펠·복스홀", "Opel", Region.GERMANY), SMART("스마트", "Smart", Region.GERMANY),
    TOYOTA("토요타", "Toyota", Region.JAPAN), LEXUS("렉서스", "Lexus", Region.JAPAN), HONDA("혼다", "Honda", Region.JAPAN), ACURA("아큐라", "Acura", Region.JAPAN), NISSAN("닛산", "Nissan", Region.JAPAN), INFINITI("인피니티", "INFINITI", Region.JAPAN),
    MAZDA("마쓰다", "Mazda", Region.JAPAN), SUBARU("스바루", "Subaru", Region.JAPAN), MITSUBISHI("미쓰비시", "Mitsubishi", Region.JAPAN), SUZUKI("스즈키", "Suzuki", Region.JAPAN), DAIHATSU("다이하쓰", "Daihatsu", Region.JAPAN), ISUZU("이스즈", "Isuzu", Region.JAPAN),
    TESLA("테슬라", "Tesla", Region.USA), FORD("포드", "Ford", Region.USA), LINCOLN("링컨", "Lincoln", Region.USA), JEEP("지프", "Jeep", Region.USA), CADILLAC("캐딜락", "Cadillac", Region.USA), GMC("GMC", "GMC", Region.USA), BUICK("뷰익", "Buick", Region.USA),
    DODGE("닷지", "Dodge", Region.USA), RAM("램", "RAM", Region.USA), CHRYSLER("크라이슬러", "Chrysler", Region.USA), HUMMER("허머", "Hummer", Region.USA), PONTIAC("폰티악", "Pontiac", Region.USA), SATURN("새턴", "Saturn", Region.USA), RIVIAN("리비안", "Rivian", Region.USA),
    VOLVO("볼보", "Volvo", Region.EUROPE), POLESTAR("폴스타", "Polestar", Region.EUROPE), LAND_ROVER("랜드로버", "Land Rover", Region.EUROPE), JAGUAR("재규어", "Jaguar", Region.EUROPE), PEUGEOT("푸조", "Peugeot", Region.EUROPE), CITROEN("시트로엥", "Citroen", Region.EUROPE),
    DS("DS", "DS", Region.EUROPE), RENAULT("르노", "Renault", Region.EUROPE), DACIA("다치아", "Dacia", Region.EUROPE), ALPINE("알핀", "Alpine", Region.EUROPE), FIAT("피아트", "FIAT", Region.EUROPE), ABARTH("아바스", "Abarth", Region.EUROPE),
    ALFA_ROMEO("알파로메오", "Alfa Romeo", Region.EUROPE), LANCIA("란치아", "Lancia", Region.EUROPE), MASERATI("마세라티", "Maserati", Region.EUROPE), SKODA("스코다", "Skoda", Region.EUROPE), SEAT("세아트", "SEAT", Region.EUROPE), CUPRA("쿠프라", "CUPRA", Region.EUROPE),
    BENTLEY("벤틀리", "Bentley", Region.EUROPE), LAMBORGHINI("람보르기니", "Lamborghini", Region.EUROPE), ROLLS_ROYCE("롤스로이스", "Rolls-Royce", Region.EUROPE), FERRARI("페라리", "Ferrari", Region.EUROPE), ASTON_MARTIN("애스턴마틴", "Aston Martin", Region.EUROPE),
    MCLAREN("맥라렌", "McLaren", Region.EUROPE), LOTUS("로터스", "Lotus", Region.EUROPE), SAAB("사브", "Saab", Region.EUROPE), LADA("라다", "Lada", Region.EUROPE), TOGG("토그", "Togg", Region.EUROPE),
    BYD("BYD", "BYD", Region.CHINA), MG("MG", "MG", Region.CHINA), GEELY("지리", "Geely", Region.CHINA), ZEEKR("지커", "Zeekr", Region.CHINA), LYNK_CO("링크앤코", "Lynk & Co", Region.CHINA), CHERY("체리", "Chery", Region.CHINA), GREAT_WALL("창청(하발·오라·탱크)", "GWM", Region.CHINA),
    CHANGAN("창안", "Changan", Region.CHINA), GAC("광치(아이온)", "GAC", Region.CHINA), DONGFENG("둥펑", "Dongfeng", Region.CHINA), ROEWE("로위", "Roewe", Region.CHINA), MAXUS("맥서스", "Maxus", Region.CHINA), WULING("우링·바오쥔", "Wuling", Region.CHINA), JAC("JAC", "JAC", Region.CHINA),
    BAIC("베이징차", "BAIC", Region.CHINA), FAW("이치(훙치)", "FAW", Region.CHINA), NIO("니오", "NIO", Region.CHINA), XPENG("샤오펑", "XPENG", Region.CHINA), LI_AUTO("리오토", "Li Auto", Region.CHINA), LEAPMOTOR("립모터", "Leapmotor", Region.CHINA), SERES("세레스", "Seres", Region.CHINA), XIAOMI("샤오미", "Xiaomi", Region.CHINA),
    TATA("타타", "Tata", Region.OTHERS), MAHINDRA("마힌드라", "Mahindra", Region.OTHERS), PROTON("프로톤", "Proton", Region.OTHERS), PERODUA("페로두아", "Perodua", Region.OTHERS), VINFAST("빈패스트", "VinFast", Region.OTHERS), HOLDEN("홀덴", "Holden", Region.OTHERS),
    OTHER("기타", "", Region.OTHERS);

    /** 차 이름 앞에 붙일 짧은 이름: "창청(하발·오라·탱크)" → "창청" */
    val short get() = label.substringBefore('(')
    /** 웹에서 찾을 때 붙일 이름. 외국 차는 영어로 찾아야 자료가 많아요 */
    val query get() = when { this == OTHER -> ""; region == Region.KOREA -> short; else -> en }

    companion object {
        private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        /** 이름으로 찾기: 한글·영어·붙여 쓴 것 모두("벤츠", "benz", "mercedes") */
        fun find(q: String): List<Brand> = norm(q).let { n -> if (n.isEmpty()) entries.toList() else entries.filter { b -> n in norm(b.label) || n in norm(b.en) || ALSO[b]?.any { n in norm(it) } == true } }
        /** 이름이 이 말로 시작하는 제조사. "기아 쏘렌토"처럼 차종 앞에 붙여 적은 제조사를 가려낼 때 써요 */
        fun named(q: String): List<Brand> = norm(q).let { n -> if (n.length < 2 && n.none { it in '가'..'힣' }) emptyList() else entries.filter { b -> b != OTHER && (listOf(b.label, b.en) + ALSO[b].orEmpty()).any { norm(it).startsWith(n) } } }
        /** 다른 이름(옛 이름·나라마다 다른 이름) */
        private val ALSO: Map<Brand, List<String>> = mapOf(KGM to listOf("쌍용", "KG모빌리티", "KG Mobility"), RENAULT_KOREA to listOf("르노삼성", "삼성", "Samsung"), CHEVROLET to listOf("대우", "Daewoo", "GM대우", "시보레"), OPEL to listOf("Vauxhall", "복스홀", "오펠"),
            MERCEDES to listOf("메르세데스", "Maybach", "마이바흐", "AMG"), VOLKSWAGEN to listOf("VW", "폭스바겐"), GREAT_WALL to listOf("Haval", "ORA", "Tank", "WEY", "Great Wall", "장성", "하발", "오라", "탱크"), CHERY to listOf("Omoda", "Jaecoo", "Exeed", "Jetour", "iCar", "오모다", "재쿠", "제투어"),
            GAC to listOf("Aion", "Trumpchi", "아이온"), DONGFENG to listOf("DFSK", "Voyah", "Forthing", "Nammi", "보야"), WULING to listOf("Baojun", "바오쥔"), FAW to listOf("Hongqi", "Besturn", "Bestune", "훙치"), CHANGAN to listOf("Deepal", "Avatr", "디팔", "아바타"), SERES to listOf("AITO", "아이토"),
            NISSAN to listOf("Datsun", "닷선"), TOYOTA to listOf("Scion", "사이언", "도요타"), MAZDA to listOf("마즈다"), MITSUBISHI to listOf("미쯔비시"), SUZUKI to listOf("Maruti", "마루티"), FORD to listOf("Mercury", "머큐리"), LADA to listOf("VAZ", "AvtoVAZ"), CITROEN to listOf("Citroën", "시트로앵"), PORSCHE to listOf("포르셰"))
        /** 고르는 화면의 순서: 지역 묶음대로. 쉐보레는 한국에서도 만들고 팔아서 두 곳에 있어요 */
        val byRegion: Map<Region, List<Brand>> by lazy { entries.filter { it != OTHER }.groupBy { it.region }.mapValues { (r, l) -> if (r == Region.USA) listOf(CHEVROLET) + l else l } }
    }
}

data class VinInfo(val vin: String, val wmi: String, val brand: Brand, val modelYear: Int?,
                   val maker: String = "", val country: String = "", val plant: String = "", val valid: Boolean = true, val problem: String? = null) {
    /** 차 특성 부분(4~8번째 글자): 같은 차종·엔진이면 보통 같아요 */
    val vds get() = vin.take(8).drop(3)
    val serial get() = vin.drop(11)
    fun toMap() = mapOf("vin" to vin, "wmi" to wmi, "brand" to brand.label, "modelYear" to modelYear, "maker" to maker, "country" to country,
        "plant" to plant, "valid" to valid, "problem" to problem)
}

object Vin {
    private const val YEAR_CODES = "ABCDEFGHJKLMNPRSTVWXY123456789"

    /**
     * 제조사가 분명한 앞자리(한국 생산분)와 그 앞자리로 나올 수 있는 브랜드.
     * 5XY(조지아 공장)처럼 현대·기아가 같이 쓰는 앞자리는 넣지 않아요 — 그런 차는 손으로 고른 브랜드가 맞을 수 있어요.
     */
    private val SURE: List<Pair<String, Set<Brand>>> = listOf(
        "KMH" to setOf(Brand.HYUNDAI, Brand.GENESIS), "KMF" to setOf(Brand.HYUNDAI), "KMJ" to setOf(Brand.HYUNDAI), "KMC" to setOf(Brand.HYUNDAI), "KNG" to setOf(Brand.KIA),
        "KMT" to setOf(Brand.GENESIS, Brand.HYUNDAI), "KMU" to setOf(Brand.GENESIS, Brand.HYUNDAI),
        "KNA" to setOf(Brand.KIA), "KNC" to setOf(Brand.KIA), "KND" to setOf(Brand.KIA), "KNE" to setOf(Brand.KIA),
        "KPT" to setOf(Brand.KGM), "KPA" to setOf(Brand.KGM),
    )

    /**
     * 공장이나 차를 나눠 쓰는 제조사 무리. 앞자리는 도요타인데 이름은 스바루(솔테라)인 식으로, 이 안에서는 앞자리와 다른 이름으로 팔리는 차가 있어요.
     * 합작 공장이 많은 중국 앞자리(L)는 여기로 가리지 않고 고른 것을 믿어요.
     */
    private val KIN: List<Set<Brand>> = listOf(
        setOf(Brand.HYUNDAI, Brand.KIA, Brand.GENESIS),
        setOf(Brand.CHEVROLET, Brand.GMC, Brand.CADILLAC, Brand.BUICK, Brand.PONTIAC, Brand.SATURN, Brand.HUMMER, Brand.HOLDEN, Brand.OPEL, Brand.SAAB, Brand.SUZUKI, Brand.ISUZU, Brand.WULING, Brand.HONDA, Brand.ACURA, Brand.TOYOTA, Brand.SUBARU, Brand.RENAULT, Brand.FIAT),
        setOf(Brand.TOYOTA, Brand.LEXUS, Brand.DAIHATSU, Brand.PERODUA, Brand.SUBARU, Brand.SUZUKI, Brand.MAZDA, Brand.BMW, Brand.PEUGEOT, Brand.CITROEN, Brand.OPEL, Brand.FIAT, Brand.ASTON_MARTIN, Brand.LOTUS),
        setOf(Brand.HONDA, Brand.ACURA, Brand.ISUZU, Brand.LAND_ROVER, Brand.MG),
        setOf(Brand.NISSAN, Brand.INFINITI, Brand.RENAULT, Brand.RENAULT_KOREA, Brand.DACIA, Brand.ALPINE, Brand.MITSUBISHI, Brand.MERCEDES, Brand.SMART, Brand.SUZUKI, Brand.MAZDA, Brand.OPEL, Brand.FIAT, Brand.LADA, Brand.FORD, Brand.MAHINDRA, Brand.VOLKSWAGEN),
        setOf(Brand.FORD, Brand.LINCOLN, Brand.MAZDA, Brand.VOLVO, Brand.LAND_ROVER, Brand.JAGUAR, Brand.VOLKSWAGEN, Brand.KIA, Brand.SUZUKI, Brand.ASTON_MARTIN, Brand.FIAT),
        setOf(Brand.VOLKSWAGEN, Brand.AUDI, Brand.PORSCHE, Brand.SKODA, Brand.SEAT, Brand.CUPRA, Brand.BENTLEY, Brand.LAMBORGHINI, Brand.CHRYSLER, Brand.SUZUKI, Brand.MERCEDES),
        setOf(Brand.BMW, Brand.MINI, Brand.ROLLS_ROYCE, Brand.LAND_ROVER),
        setOf(Brand.MERCEDES, Brand.SMART, Brand.CHRYSLER, Brand.DODGE, Brand.JEEP, Brand.KGM, Brand.MAHINDRA),
        setOf(Brand.PEUGEOT, Brand.CITROEN, Brand.DS, Brand.OPEL, Brand.FIAT, Brand.ABARTH, Brand.ALFA_ROMEO, Brand.LANCIA, Brand.MASERATI, Brand.FERRARI, Brand.JEEP, Brand.CHRYSLER, Brand.DODGE, Brand.RAM, Brand.MITSUBISHI, Brand.LEAPMOTOR, Brand.MAZDA, Brand.SUZUKI),
        setOf(Brand.VOLVO, Brand.POLESTAR, Brand.GEELY, Brand.LYNK_CO, Brand.ZEEKR, Brand.LOTUS, Brand.SMART, Brand.PROTON, Brand.RENAULT_KOREA),
        setOf(Brand.MITSUBISHI, Brand.CHRYSLER, Brand.DODGE, Brand.JEEP, Brand.RAM, Brand.HYUNDAI, Brand.PROTON, Brand.VOLVO),
        setOf(Brand.TATA, Brand.LAND_ROVER, Brand.JAGUAR), setOf(Brand.MG, Brand.ROEWE, Brand.MAXUS, Brand.WULING), setOf(Brand.KGM, Brand.MAHINDRA), setOf(Brand.CHEVROLET, Brand.KGM),
        setOf(Brand.TESLA, Brand.LOTUS),
    )

    /**
     * 미리 골라 둔 브랜드가 이 VIN 으로는 나올 수 없는지(예: 기아로 골라 뒀는데 VIN 은 현대 상용 KMF, 도요타로 골라 뒀는데 VIN 은 벤츠).
     * true 면 다른 차를 꽂은 것이니 고른 브랜드를 버리고 VIN 을 따라야 해요. 애매하면 false(고른 걸 존중).
     */
    fun contradicts(vin: String, picked: Brand): Boolean {
        if (picked == Brand.OTHER) return false
        val v = vin.trim().uppercase()
        SURE.firstOrNull { v.startsWith(it.first) }?.second?.let { return picked !in it }
        val b = Wmi.brand(v)
        return v.length == 17 && b != Brand.OTHER && b != picked && v[0] != 'L' && KIN.none { b in it && picked in it }
    }
    /** 승용차에만 쓰는 앞자리 */
    private val CAR_ONLY = setOf("KMH", "KMT", "KMU", "KNA", "KND", "KNE", "KNM", "KPT", "5NP", "5NM", "5XY", "5XX")
    /** 고른 차까지 견줘요: 승용차 앞자리인데 24V 상용차를 골랐으면 다른 차예요 */
    fun contradicts(vin: String, picked: VehicleRecord): Boolean = contradicts(vin, picked.brand) || Catalog.isTruck(picked) && vin.trim().uppercase().take(3) in CAR_ONLY

    /** 앞 3글자(WMI) → 제조사 이름(공개된 WMI 배정). 앞에서부터 긴 것부터 맞춰요 */
    private val MAKER: List<Pair<String, String>> = listOf(
        "KMH" to "현대자동차 (승용·SUV)", "KMF" to "현대자동차 (승합·소형 상용)", "KMJ" to "현대자동차 (승합·버스)", "KMC" to "현대자동차 (상용)",
        "KMT" to "제네시스", "KMU" to "제네시스",
        "KNA" to "기아 (승용)", "KNC" to "기아 (상용)", "KND" to "기아 (SUV·RV)", "KNE" to "기아 (수출형)", "KNG" to "기아 (버스)", "KNM" to "르노코리아 (구 르노삼성)",
        "KPT" to "KGM (구 쌍용, 승용)", "KPA" to "KGM (구 쌍용, 상용)", "KPB" to "KGM (구 쌍용)",
        "KL" to "한국GM (구 대우)",
        "5NP" to "현대 미국 앨라배마", "5NM" to "현대 미국 앨라배마 (SUV)", "5XY" to "기아·현대 미국 조지아", "5XX" to "기아 미국 조지아", "3KP" to "기아 멕시코", "3KM" to "현대 멕시코",
        "TMA" to "현대 체코", "U5Y" to "기아 슬로바키아", "MAL" to "현대 인도", "Z94" to "현대 러시아",
        "WBA" to "BMW", "WBS" to "BMW M", "WBY" to "BMW i", "5UX" to "BMW 미국", "WDD" to "메르세데스-벤츠", "WDB" to "메르세데스-벤츠", "W1K" to "메르세데스-벤츠",
        "W1N" to "메르세데스-벤츠 (SUV)", "WDC" to "메르세데스-벤츠 (SUV)", "WAU" to "아우디", "WUA" to "아우디 (quattro GmbH)", "WVW" to "폭스바겐", "WVG" to "폭스바겐 (SUV)",
        "WP0" to "포르쉐", "WP1" to "포르쉐 (SUV)", "JTH" to "렉서스", "JT" to "토요타", "JHM" to "혼다", "5YJ" to "테슬라 미국", "7SA" to "테슬라 미국", "LRW" to "테슬라 중국",
        "XP7" to "테슬라 독일", "YV1" to "볼보", "LVY" to "볼보 중국", "1F" to "포드",
    )
    private fun country(c: Char?): String = when (c) {
        'K' -> "한국"; 'J' -> "일본"; 'W' -> "독일"; '1', '4', '5', '7' -> "미국"; '2' -> "캐나다"; '3' -> "멕시코"; 'L' -> "중국"; 'S' -> "영국"
        'V' -> "프랑스·스페인"; 'Y' -> "스웨덴·핀란드"; 'Z' -> "이탈리아"; 'T' -> "체코·스위스·헝가리"; 'U' -> "슬로바키아·루마니아"; 'M' -> "인도·태국·인도네시아"; 'X' -> "러시아·네덜란드·독일"
        '6' -> "호주"; '8', '9' -> "남미"; 'N' -> "튀르키예"; 'A' -> "남아프리카공화국"; 'P' -> "필리핀·말레이시아"; 'R' -> "대만·베트남"
        else -> ""
    }
    /** 11번째 글자 = 공장. 확인된 것만 이름으로 보여줘요 */
    private fun plant(wmi: String, c: Char?): String = when {
        c == null -> ""
        wmi.startsWith("KMH") && c == 'U' -> "울산"
        wmi.startsWith("KM") && c == 'C' -> "전주"
        wmi.startsWith("KN") && c == '5' -> "화성"
        else -> c.toString()
    }
    private val VALUES = mapOf('A' to 1, 'B' to 2, 'C' to 3, 'D' to 4, 'E' to 5, 'F' to 6, 'G' to 7, 'H' to 8, 'J' to 1, 'K' to 2, 'L' to 3, 'M' to 4, 'N' to 5,
        'P' to 7, 'R' to 9, 'S' to 2, 'T' to 3, 'U' to 4, 'V' to 5, 'W' to 6, 'X' to 7, 'Y' to 8, 'Z' to 9)
    private val WEIGHTS = intArrayOf(8, 7, 6, 5, 4, 3, 2, 10, 0, 9, 8, 7, 6, 5, 4, 3, 2)
    /** 북미 판매 차의 9번째 글자(검사 숫자). 국내 판매 차는 이 규칙을 안 쓰기도 해서 참고만 해요 */
    fun checkDigitOk(v: String): Boolean {
        if (v.length != 17) return false
        val sum = v.withIndex().sumOf { (i, ch) -> (if (ch.isDigit()) ch - '0' else VALUES[ch] ?: 0) * WEIGHTS[i] }
        val r = sum % 11
        return v[8] == (if (r == 10) 'X' else '0' + r)
    }

    /** 유럽에서 파는 차의 10번째 글자를 연식으로 쓰지 않는 제조사(운전석 방향이나 공장을 적기도 해요) */
    private val NO_YEAR = setOf(Brand.MERCEDES, Brand.SMART, Brand.RENAULT, Brand.DACIA, Brand.ALPINE, Brand.PEUGEOT, Brand.CITROEN, Brand.DS, Brand.FIAT, Brand.ABARTH, Brand.ALFA_ROMEO, Brand.LANCIA)
    /**
     * 연식 글자(30년 주기). 2010년 이후로 볼 수 있으면 그쪽으로 읽어요.
     * 유럽식 차대번호는 이 자리의 뜻이 달라요: 벤츠(WDD205042 1…)의 1·2 는 핸들 방향이라 2001년으로 읽으면 안 되고, 유럽 포드(WF0)는 11번째에 적어요.
     */
    internal fun year(v: String, brand: Brand, now: Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)): Int? {
        val c = if (v.startsWith("WF0") || v.startsWith("NM0")) v.getOrNull(10) else v.getOrNull(9).takeIf { brand !in NO_YEAR || v.length == 17 && !v.substring(3, 9).all { it.isDigit() } && checkDigitOk(v) }
        val idx = c?.let { YEAR_CODES.indexOf(it) } ?: -1
        return if (idx < 0) null else (1980 + idx).let { y -> if (y + 30 <= now + 1) y + 30 else y }
    }

    /** 검사용: 두 제조사에 겹쳐 적힌 앞자리 */
    fun wmiClashes(): List<String> = Wmi.clashes()

    fun decode(vin: String): VinInfo {
        val v = vin.trim().uppercase()
        val brand = Wmi.brand(v)
        val year = year(v, brand)
        val problem = when {
            v.length != 17 -> "17자리가 아니에요(${v.length}자리)"
            v.any { it in "IOQ" } -> "VIN 에는 I·O·Q 가 안 들어가요"
            v.any { !it.isLetterOrDigit() } -> "글자·숫자가 아닌 게 섞여 있어요"
            else -> null
        }
        val maker = MAKER.firstOrNull { v.startsWith(it.first) }?.second ?: brand.takeIf { it != Brand.OTHER }?.label ?: ""
        return VinInfo(v, v.take(3), brand, year, maker, country(v.firstOrNull()), plant(v.take(3), v.getOrNull(10)), problem == null, problem)
    }
}
