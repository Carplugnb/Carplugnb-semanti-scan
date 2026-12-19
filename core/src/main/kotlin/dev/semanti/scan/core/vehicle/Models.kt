package dev.semanti.scan.core.vehicle

import dev.semanti.scan.core.json.str

/**
 * 차종 선택용 목록(국내 판매 차 위주). 지스캔처럼 제조사 → 차종 → 연식 → 엔진 순서로 고르게 해요.
 * 목록에 없으면 직접 적으면 돼요 — 차종 이름은 표시·기록용이고 통신은 VIN·주소 찾기로 해요.
 */
object Models {
    private val LEGACY: Map<Brand, List<String>> = linkedMapOf(
        Brand.HYUNDAI to listOf("캐스퍼", "아반떼", "쏘나타", "그랜저", "코나", "베뉴", "투싼", "싼타페", "팰리세이드", "스타리아", "아이오닉 5", "아이오닉 6", "아이오닉 9",
            "넥쏘", "포터2", "i30", "벨로스터", "엑센트", "맥스크루즈", "그랜드 스타렉스", "에쿠스"),
        Brand.KIA to listOf("모닝", "레이", "K3", "K5", "K8", "K9", "셀토스", "니로", "스포티지", "쏘렌토", "모하비", "카니발", "EV3", "EV6", "EV9", "봉고3",
            "스팅어", "스토닉", "쏘울", "프라이드", "카렌스", "K7"),
        Brand.GENESIS to listOf("G70", "G80", "G90", "GV60", "GV70", "GV80"),
        Brand.KGM to listOf("티볼리", "코란도", "토레스", "렉스턴", "렉스턴 스포츠", "액티언", "체어맨", "무쏘"),
        Brand.RENAULT_KOREA to listOf("SM3", "SM5", "SM6", "SM7", "QM3", "QM6", "XM3 · 아르카나", "그랑 콜레오스"),
        Brand.CHEVROLET to listOf("스파크", "아베오", "크루즈", "말리부", "트랙스", "트레일블레이저", "이쿼녹스", "올란도", "캡티바", "다마스", "라보"),
    )
    /** 정밀 목록(Catalog)에 있는 차종 먼저, 옛 차종은 뒤에 */
    val BY_BRAND: Map<Brand, List<String>> = (Catalog.brands() + LEGACY.keys).distinct().associateWith { b -> (Catalog.models(b) + LEGACY[b].orEmpty()).distinct() }
    val FUELS = listOf("가솔린", "디젤", "LPG", "하이브리드", "전기", "수소")
    fun years(now: Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)) = (now + 1 downTo 1996).toList()
    /** 전기차·수소차는 배기량·기통이 없어요 */
    fun needsEngine(fuel: String) = fuel != "전기" && fuel != "수소"
}

/** 차량 기록(지스캔·Hi-DS 의 고객·차량 등록): 한 번 본 차를 다시 고르면 차종·엔진이 바로 채워져요 */
data class VehicleRecord(
    val id: String, val plate: String = "", val vin: String = "", val brand: Brand = Brand.OTHER, val model: String = "",
    val year: Int? = null, val fuel: String = "", val displacementL: Double? = null, val cylinders: Int? = null,
    val mileageKm: Int? = null, val memo: String = "", val updatedAt: Long = 0, val lastSummary: String = "",
    val generation: String = "", val engineLabel: String = "", val vinSource: String = "",
) {
    val title get() = listOf(brand.label.takeIf { brand != Brand.OTHER }, model.ifBlank { null }, generation.ifBlank { null }, year?.toString()).filterNotNull().joinToString(" ").ifBlank { "차종 미지정" }
    val engine get() = engineLabel.ifBlank { null } ?: listOfNotNull(fuel.ifBlank { null }, displacementL?.let { "%.1fL".format(it) }, cylinders?.let { "${it}기통" }).joinToString(" · ")
    fun toMap(): Map<String, Any?> = mapOf("id" to id, "plate" to plate, "vin" to vin, "brand" to brand.name, "model" to model, "year" to year, "fuel" to fuel,
        "displacementL" to displacementL, "cylinders" to cylinders, "mileageKm" to mileageKm, "memo" to memo, "updatedAt" to updatedAt, "lastSummary" to lastSummary,
        "generation" to generation, "engineLabel" to engineLabel, "vinSource" to vinSource)
    companion object {
        fun fromMap(m: Map<String, Any?>) = VehicleRecord(m.str("id") ?: "v${System.nanoTime()}", m.str("plate") ?: "", m.str("vin") ?: "",
            runCatching { Brand.valueOf(m.str("brand") ?: "OTHER") }.getOrDefault(Brand.OTHER), m.str("model") ?: "", (m["year"] as? Number)?.toInt(),
            m.str("fuel") ?: "", (m["displacementL"] as? Number)?.toDouble(), (m["cylinders"] as? Number)?.toInt(), (m["mileageKm"] as? Number)?.toInt(),
            m.str("memo") ?: "", (m["updatedAt"] as? Number)?.toLong() ?: 0, m.str("lastSummary") ?: "",
            m.str("generation") ?: "", m.str("engineLabel") ?: "", m.str("vinSource") ?: "")
        /** VIN 이 같으면 같은 차, 아니면 차량번호로 */
        fun upsert(list: List<VehicleRecord>, r: VehicleRecord): List<VehicleRecord> {
            val i = list.indexOfFirst { (r.vin.isNotBlank() && it.vin == r.vin) || (r.plate.isNotBlank() && it.plate == r.plate) || it.id == r.id }
            val merged = if (i < 0) r else list[i].let { o -> r.copy(id = o.id, plate = r.plate.ifBlank { o.plate }, vin = r.vin.ifBlank { o.vin },
                brand = if (r.brand == Brand.OTHER) o.brand else r.brand, model = r.model.ifBlank { o.model }, year = r.year ?: o.year, fuel = r.fuel.ifBlank { o.fuel },
                displacementL = r.displacementL ?: o.displacementL, cylinders = r.cylinders ?: o.cylinders, mileageKm = r.mileageKm ?: o.mileageKm,
                memo = r.memo.ifBlank { o.memo }, lastSummary = r.lastSummary.ifBlank { o.lastSummary },
                generation = r.generation.ifBlank { o.generation }, engineLabel = r.engineLabel.ifBlank { o.engineLabel }, vinSource = r.vinSource.ifBlank { o.vinSource }) }
            return (listOf(merged) + list.filterIndexed { j, _ -> j != i }).sortedByDescending { it.updatedAt }.take(300)
        }
    }
}
