package dev.semanti.scan.core.vehicle

import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str

/**
 * Auto VIN 해석. 세 군데에서 차례로 찾아요.
 *  1) 이 기기에서 배운 차대번호(VinBook): 한 번 차종·엔진을 고른 VIN 은 앞 8글자(제조사+차 특성)를 기억해 두고, 같은 앞자리 차가 오면 바로 채워요
 *  2) 미국 NHTSA vPIC(공개·무료·키 없음): 제조사가 미국 정부에 낸 VIN 규칙으로 차종·연식·배기량·기통·연료를 풀어요.
 *     수출형 VIN 은 잘 풀리고, 국내 내수형 VIN 은 제조사·연식만 나오거나 비어 있을 수 있어요
 *  3) VIN 자체 규칙: 제조사(WMI)·국가·연식(10번째)·공장(11번째)
 */
data class VinGuess(
    val info: VinInfo, val model: String = "", val generation: String = "", val year: Int? = null, val fuel: String = "",
    val displacementL: Double? = null, val cylinders: Int? = null, val engineLabel: String = "", val source: String = "VIN 규칙",
    val extra: Map<String, String> = emptyMap(),
) {
    val brand get() = info.brand
    fun apply(r: VehicleRecord) = r.copy(
        vin = info.vin, brand = if (r.brand == Brand.OTHER) info.brand else r.brand, model = r.model.ifBlank { model }, generation = r.generation.ifBlank { generation },
        year = r.year ?: year ?: info.modelYear, fuel = r.fuel.ifBlank { fuel }, displacementL = r.displacementL ?: displacementL, cylinders = r.cylinders ?: cylinders,
        engineLabel = r.engineLabel.ifBlank { engineLabel }, vinSource = source,
    )
}

/** 이 기기에서 배운 VIN 앞자리 → 차종·엔진 */
data class VinPattern(val prefix: String, val brand: Brand, val model: String, val generation: String, val fuel: String,
                      val displacementL: Double?, val cylinders: Int?, val engineLabel: String, val count: Int = 1) {
    fun toMap(): Map<String, Any?> = mapOf("prefix" to prefix, "brand" to brand.name, "model" to model, "generation" to generation, "fuel" to fuel,
        "displacementL" to displacementL, "cylinders" to cylinders, "engineLabel" to engineLabel, "count" to count)
    companion object {
        fun fromMap(m: Map<String, Any?>) = VinPattern(m.str("prefix") ?: "", runCatching { Brand.valueOf(m.str("brand") ?: "OTHER") }.getOrDefault(Brand.OTHER),
            m.str("model") ?: "", m.str("generation") ?: "", m.str("fuel") ?: "", (m["displacementL"] as? Number)?.toDouble(), (m["cylinders"] as? Number)?.toInt(),
            m.str("engineLabel") ?: "", (m["count"] as? Number)?.toInt() ?: 1)
    }
}

object VinBook {
    fun key(vin: String) = vin.trim().uppercase().take(8)
    fun learn(list: List<VinPattern>, r: VehicleRecord): List<VinPattern> {
        if (r.vin.length < 11 || r.model.isBlank()) return list
        val k = key(r.vin)
        val old = list.firstOrNull { it.prefix == k }
        val p = VinPattern(k, r.brand, r.model, r.generation, r.fuel, r.displacementL, r.cylinders, r.engineLabel, (old?.count ?: 0) + 1)
        return (listOf(p) + list.filter { it.prefix != k }).take(2000)
    }
    fun find(list: List<VinPattern>, vin: String): VinPattern? = list.firstOrNull { it.prefix == key(vin) }
    fun parse(json: String): List<VinPattern> = runCatching { Json.parse(json).arr().map { VinPattern.fromMap(it.obj()) } }.getOrElse { emptyList() }
    fun dump(list: List<VinPattern>): String = Json.stringify(list.map { it.toMap() })
}

object VinResolve {
    /** 미국 판매명 → 국내 차종 이름(정밀 목록과 맞추기) */
    private val US_TO_KR: Map<String, String> = mapOf(
        "SONATA" to "쏘나타", "ELANTRA" to "아반떼", "AVANTE" to "아반떼", "TUCSON" to "투싼", "SANTA FE" to "싼타페", "PALISADE" to "팰리세이드", "KONA" to "코나",
        "VENUE" to "베뉴", "IONIQ 5" to "아이오닉 5", "IONIQ 6" to "아이오닉 6", "IONIQ 9" to "아이오닉 9", "AZERA" to "그랜저", "GRANDEUR" to "그랜저", "NEXO" to "넥쏘",
        "VELOSTER" to "벨로스터", "ELANTRA GT" to "i30", "CASPER" to "캐스퍼", "STARIA" to "스타리아",
        "OPTIMA" to "K5", "K5" to "K5", "FORTE" to "K3", "K3" to "K3", "CADENZA" to "K7", "K900" to "K9", "SPORTAGE" to "스포티지", "SORENTO" to "쏘렌토",
        "SEDONA" to "카니발", "CARNIVAL" to "카니발", "SELTOS" to "셀토스", "NIRO" to "니로", "STINGER" to "스팅어", "SOUL" to "쏘울", "EV6" to "EV6", "EV9" to "EV9", "EV3" to "EV3",
        "G70" to "G70", "G80" to "G80", "G90" to "G90", "GV60" to "GV60", "GV70" to "GV70", "GV80" to "GV80",
        "TRAX" to "트랙스 크로스오버", "TRAILBLAZER" to "트레일블레이저", "MALIBU" to "말리부", "SPARK" to "스파크",
    )

    /** 미국에서 파는 이름(리콜 조회용): 국내 이름과 다른 차는 따로, 나머지는 영어 이름 그대로 */
    fun usName(r: VehicleRecord?): String = when {
        r == null || r.model.isBlank() -> ""
        r.brand == Brand.KIA && r.model == "K5" -> if ((r.year ?: 2021) < 2021) "Optima" else "K5"
        r.brand == Brand.KIA && r.model == "카니발" -> if ((r.year ?: 2022) < 2022) "Sedona" else "Carnival"
        else -> US_ONLY[r.brand to r.model] ?: WorldCatalog.english(r.brand, r.model)
    }
    private val US_ONLY = mapOf((Brand.HYUNDAI to "아반떼") to "Elantra", (Brand.HYUNDAI to "그랜저") to "Azera", (Brand.KIA to "K3") to "Forte", (Brand.KIA to "포르테") to "Forte", (Brand.KIA to "K7") to "Cadenza",
        (Brand.KIA to "K9") to "K900", (Brand.KIA to "로체") to "Optima", (Brand.KIA to "프라이드") to "Rio", (Brand.KIA to "카렌스") to "Rondo", (Brand.KIA to "오피러스") to "Amanti", (Brand.KIA to "모하비") to "Borrego", (Brand.GENESIS to "EQ900") to "G90")

    fun fuelFromNhtsa(primary: String?, electrification: String?): String = when {
        electrification?.contains("PHEV", true) == true || electrification?.contains("Plug", true) == true -> "하이브리드"
        electrification?.contains("HEV", true) == true -> "하이브리드"
        electrification?.contains("BEV", true) == true || primary?.contains("Electric", true) == true -> "전기"
        primary?.contains("Hydrogen", true) == true || primary?.contains("Fuel Cell", true) == true -> "수소"
        primary?.contains("Diesel", true) == true -> "디젤"
        primary?.contains("Liquefied Petroleum", true) == true || primary?.contains("LPG", true) == true -> "LPG"
        primary?.contains("Gasoline", true) == true -> "가솔린"
        else -> ""
    }

    /** NHTSA DecodeVinValues 결과(Results[0] 의 키-값)로 추측 */
    fun fromNhtsa(info: VinInfo, r: Map<String, String>): VinGuess? {
        val model = r["Model"]?.trim().orEmpty()
        val year = r["ModelYear"]?.toIntOrNull()
        if (model.isBlank() && year == null) return null
        // 앞자리만으로 제조사를 모르면 자료에 적힌 제조사로
        val made = r["Make"]?.takeIf { it.isNotBlank() }?.let { m -> Brand.entries.firstOrNull { it.en.equals(m.trim(), true) } }
        @Suppress("NAME_SHADOWING") val info = if (info.brand == Brand.OTHER && made != null) info.copy(brand = made) else info
        val kr = US_TO_KR[model.uppercase()]?.takeIf { it in Catalog.models(info.brand) } ?: WorldCatalog.byEnglish(info.brand, model) ?: model
        val disp = r["DisplacementL"]?.toDoubleOrNull()?.let { Math.round(it * 10) / 10.0 }
        val cyl = r["EngineCylinders"]?.toIntOrNull()
        val fuel = fuelFromNhtsa(r["FuelTypePrimary"], r["ElectrificationLevel"])
        val gen = Catalog.generationFor(info.brand, kr, year ?: info.modelYear)
        val eng = gen?.let { pickEngine(it, fuel, disp) }
        val extra = listOf("Trim", "EngineModel", "BodyClass", "DriveType", "TransmissionStyle", "PlantCity", "PlantCountry", "Make")
            .mapNotNull { k -> r[k]?.takeIf { it.isNotBlank() }?.let { k to it } }.toMap()
        return VinGuess(info, kr, gen?.code ?: "", year ?: info.modelYear, fuel.ifBlank { eng?.fuel.orEmpty() }, disp ?: eng?.displacementL, cyl ?: eng?.cylinders,
            eng?.title ?: listOfNotNull(r["EngineModel"]?.takeIf { it.isNotBlank() }, disp?.let { "%.1fL".format(it) }).joinToString(" "), "NHTSA vPIC", extra)
    }

    /** 정밀 목록에서 연료·배기량이 맞는 엔진 */
    fun pickEngine(g: Generation, fuel: String, disp: Double?): Engine? {
        val c = g.engines.filter { (fuel.isBlank() || it.fuel == fuel) && (disp == null || it.displacementL == null || kotlin.math.abs(it.displacementL - disp) < 0.15) }
        return c.singleOrNull() ?: c.firstOrNull { disp != null }
    }

    fun fromBook(info: VinInfo, p: VinPattern) = VinGuess(info, p.model, p.generation, info.modelYear, p.fuel, p.displacementL, p.cylinders, p.engineLabel,
        "이 기기에서 배운 차대번호 (${p.count}번 확인)")

    /** 순서대로: 배운 것 → NHTSA(인터넷 있으면) → VIN 규칙 */
    fun resolve(vin: String, book: List<VinPattern>, nhtsa: ((String) -> Map<String, String>)?): VinGuess {
        val info = Vin.decode(vin)
        VinBook.find(book, info.vin)?.let { return fromBook(info, it) }
        if (nhtsa != null && info.valid) runCatching { fromNhtsa(info, nhtsa(info.vin)) }.getOrNull()?.let { return it }
        return VinGuess(info, year = info.modelYear, source = "VIN 규칙 (제조사·연식만)")
    }
}
