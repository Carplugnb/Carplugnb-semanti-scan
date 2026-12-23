package dev.semanti.scan.core.vehicle

/** 앱 테마색을 고를 때 쓰는 브랜드. 색은 앱 쪽에서 정해요. */
enum class Brand(val label: String) {
    KIA("기아"), HYUNDAI("현대"), GENESIS("제네시스"), CHEVROLET("쉐보레"), RENAULT_KOREA("르노코리아"), KGM("KGM"),
    BMW("BMW"), MERCEDES("벤츠"), AUDI("아우디"), VOLKSWAGEN("폭스바겐"), TOYOTA("토요타"), LEXUS("렉서스"),
    HONDA("혼다"), TESLA("테슬라"), FORD("포드"), VOLVO("볼보"), PORSCHE("포르쉐"),
    MINI("미니"), LAND_ROVER("랜드로버"), JEEP("지프"), LINCOLN("링컨"), CADILLAC("캐딜락"), PEUGEOT("푸조"), NISSAN("닛산"),
    POLESTAR("폴스타"), BYD("BYD"), OTHER("기타");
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
    /** 대표적인 WMI(제조사 코드) 앞부분 → 브랜드. 앞에서부터 긴 것부터 맞춰요. */
    private val WMI: List<Pair<String, Brand>> = listOf(
        "KMT" to Brand.GENESIS, "KMU" to Brand.GENESIS,
        "KNA" to Brand.KIA, "KNC" to Brand.KIA, "KNG" to Brand.KIA, "KND" to Brand.KIA, "KNE" to Brand.KIA, "U5Y" to Brand.KIA, "5XY" to Brand.KIA, "5XX" to Brand.KIA, "3KP" to Brand.KIA,
        "KMH" to Brand.HYUNDAI, "KMF" to Brand.HYUNDAI, "KMJ" to Brand.HYUNDAI, "KMC" to Brand.HYUNDAI, "TMA" to Brand.HYUNDAI, "5NP" to Brand.HYUNDAI, "5NM" to Brand.HYUNDAI, "MAL" to Brand.HYUNDAI,
        "KL" to Brand.CHEVROLET, "1G1" to Brand.CHEVROLET, "1GC" to Brand.CHEVROLET,
        "KNM" to Brand.RENAULT_KOREA, "KPT" to Brand.KGM, "KPA" to Brand.KGM,
        "WBA" to Brand.BMW, "WBS" to Brand.BMW, "WBY" to Brand.BMW, "5UX" to Brand.BMW,
        "WDD" to Brand.MERCEDES, "WDB" to Brand.MERCEDES, "W1K" to Brand.MERCEDES, "W1N" to Brand.MERCEDES, "WDC" to Brand.MERCEDES,
        "WAU" to Brand.AUDI, "WUA" to Brand.AUDI, "WVW" to Brand.VOLKSWAGEN, "WVG" to Brand.VOLKSWAGEN, "WP0" to Brand.PORSCHE, "WP1" to Brand.PORSCHE,
        "JTH" to Brand.LEXUS, "JT" to Brand.TOYOTA, "JHM" to Brand.HONDA, "SHH" to Brand.HONDA,
        "5YJ" to Brand.TESLA, "7SA" to Brand.TESLA, "LRW" to Brand.TESLA, "XP7" to Brand.TESLA,
        "1F" to Brand.FORD, "YV1" to Brand.VOLVO, "LVY" to Brand.VOLVO,
        "WMW" to Brand.MINI, "WMZ" to Brand.MINI, "SAL" to Brand.LAND_ROVER, "1C4" to Brand.JEEP, "ZAC" to Brand.JEEP, "5LM" to Brand.LINCOLN, "2LM" to Brand.LINCOLN,
        "1GY" to Brand.CADILLAC, "VF3" to Brand.PEUGEOT, "VR3" to Brand.PEUGEOT, "JN1" to Brand.NISSAN, "1N4" to Brand.NISSAN, "5N1" to Brand.NISSAN,
        "LPS" to Brand.POLESTAR, "YSM" to Brand.POLESTAR, "LGX" to Brand.BYD, "LC0" to Brand.BYD,
    )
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
     * 미리 골라 둔 브랜드가 이 VIN 으로는 나올 수 없는지(예: 기아로 골라 뒀는데 VIN 은 현대 상용 KMF).
     * true 면 다른 차를 꽂은 것이니 고른 브랜드를 버리고 VIN 을 따라야 해요. 애매하면 false(고른 걸 존중).
     */
    fun contradicts(vin: String, picked: Brand): Boolean {
        if (picked == Brand.OTHER) return false
        val v = vin.trim().uppercase()
        val allowed = SURE.firstOrNull { v.startsWith(it.first) }?.second ?: return false
        return picked !in allowed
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
        'V' -> "프랑스·스페인"; 'Y' -> "스웨덴·핀란드"; 'Z' -> "이탈리아"; 'T' -> "체코·스위스"; 'U' -> "슬로바키아·루마니아"; 'M' -> "인도·태국"; 'X' -> "러시아·네덜란드"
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

    fun decode(vin: String): VinInfo {
        val v = vin.trim().uppercase()
        val brand = WMI.firstOrNull { v.startsWith(it.first) }?.second ?: Brand.OTHER
        // 10번째 글자 = 연식(30년 주기). 2010년 이후로 가정해요.
        val yc = v.getOrNull(9)
        val idx = yc?.let { YEAR_CODES.indexOf(it) } ?: -1
        val year = if (idx >= 0) { val y = 1980 + idx; if (y + 30 <= 2027) y + 30 else y } else null
        val problem = when {
            v.length != 17 -> "17자리가 아니에요(${v.length}자리)"
            v.any { it in "IOQ" } -> "VIN 에는 I·O·Q 가 안 들어가요"
            v.any { !it.isLetterOrDigit() } -> "글자·숫자가 아닌 게 섞여 있어요"
            else -> null
        }
        val maker = MAKER.firstOrNull { v.startsWith(it.first) }?.second ?: ""
        return VinInfo(v, v.take(3), brand, year, maker, country(v.firstOrNull()), plant(v.take(3), v.getOrNull(10)), problem == null, problem)
    }
}
