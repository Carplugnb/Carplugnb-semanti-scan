package dev.semanti.scan.core.vehicle

/** 앱 테마색을 고를 때 쓰는 브랜드. 색은 앱 쪽에서 정해요. */
enum class Brand(val label: String) {
    KIA("기아"), HYUNDAI("현대"), GENESIS("제네시스"), CHEVROLET("쉐보레"), RENAULT_KOREA("르노코리아"), KGM("KGM"),
    BMW("BMW"), MERCEDES("벤츠"), AUDI("아우디"), VOLKSWAGEN("폭스바겐"), TOYOTA("토요타"), LEXUS("렉서스"),
    HONDA("혼다"), TESLA("테슬라"), FORD("포드"), VOLVO("볼보"), PORSCHE("포르쉐"), OTHER("기타");
}

data class VinInfo(val vin: String, val wmi: String, val brand: Brand, val modelYear: Int?) {
    fun toMap() = mapOf("vin" to vin, "wmi" to wmi, "brand" to brand.label, "modelYear" to modelYear)
}

object Vin {
    /** 대표적인 WMI(제조사 코드) 앞부분 → 브랜드. 앞에서부터 긴 것부터 맞춰요. */
    private val WMI: List<Pair<String, Brand>> = listOf(
        "KMT" to Brand.GENESIS, "KMU" to Brand.GENESIS,
        "KNA" to Brand.KIA, "KNC" to Brand.KIA, "KND" to Brand.KIA, "KNE" to Brand.KIA, "U5Y" to Brand.KIA, "5XY" to Brand.KIA, "3KP" to Brand.KIA,
        "KMH" to Brand.HYUNDAI, "KMF" to Brand.HYUNDAI, "KMJ" to Brand.HYUNDAI, "TMA" to Brand.HYUNDAI, "5NP" to Brand.HYUNDAI, "5NM" to Brand.HYUNDAI, "MAL" to Brand.HYUNDAI,
        "KL" to Brand.CHEVROLET, "1G1" to Brand.CHEVROLET, "1GC" to Brand.CHEVROLET,
        "KNM" to Brand.RENAULT_KOREA, "KPT" to Brand.KGM, "KPA" to Brand.KGM,
        "WBA" to Brand.BMW, "WBS" to Brand.BMW, "WBY" to Brand.BMW, "5UX" to Brand.BMW,
        "WDD" to Brand.MERCEDES, "WDB" to Brand.MERCEDES, "W1K" to Brand.MERCEDES, "W1N" to Brand.MERCEDES, "WDC" to Brand.MERCEDES,
        "WAU" to Brand.AUDI, "WUA" to Brand.AUDI, "WVW" to Brand.VOLKSWAGEN, "WVG" to Brand.VOLKSWAGEN, "WP0" to Brand.PORSCHE, "WP1" to Brand.PORSCHE,
        "JTH" to Brand.LEXUS, "JT" to Brand.TOYOTA, "JHM" to Brand.HONDA, "SHH" to Brand.HONDA,
        "5YJ" to Brand.TESLA, "7SA" to Brand.TESLA, "LRW" to Brand.TESLA, "XP7" to Brand.TESLA,
        "1F" to Brand.FORD, "YV1" to Brand.VOLVO, "LVY" to Brand.VOLVO,
    )
    private const val YEAR_CODES = "ABCDEFGHJKLMNPRSTVWXY123456789"

    fun decode(vin: String): VinInfo {
        val v = vin.trim().uppercase()
        val brand = WMI.firstOrNull { v.startsWith(it.first) }?.second ?: Brand.OTHER
        // 10번째 글자 = 연식(30년 주기). 2010년 이후로 가정해요.
        val yc = v.getOrNull(9)
        val idx = yc?.let { YEAR_CODES.indexOf(it) } ?: -1
        val year = if (idx >= 0) { val y = 1980 + idx; if (y + 30 <= 2027) y + 30 else y } else null
        return VinInfo(v, v.take(3), brand, year)
    }
}
