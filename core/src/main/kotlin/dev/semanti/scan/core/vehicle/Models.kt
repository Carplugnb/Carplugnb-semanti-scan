package dev.semanti.scan.core.vehicle

import dev.semanti.scan.core.json.str

/**
 * 차종 선택용 목록(국내 판매 차 위주). 스캐너처럼 제조사 → 차종 → 연식 → 엔진 순서로 고르게 해요.
 * 목록에 없으면 직접 적으면 돼요 — 차종 이름은 표시·기록용이고 통신은 VIN·주소 찾기로 해요.
 */
object Models {
    /** 차종은 모두 정밀 목록(세대·엔진 있음)에서 와요. 목록에 없는 차는 '목록에 없음'으로 직접 적어요 */
    val BY_BRAND: Map<Brand, List<String>> = Catalog.brands().associateWith { b -> Catalog.models(b) }
    val FUELS = listOf("가솔린", "디젤", "LPG", "하이브리드", "전기", "수소")
    fun years(now: Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)) = (now + 1 downTo 1996).toList()
    /** 전기차·수소차는 배기량·기통이 없어요 */
    fun needsEngine(fuel: String) = fuel != "전기" && fuel != "수소"
}

/** 차량 기록(고객·차량 등록): 한 번 본 차를 다시 고르면 차종·엔진이 바로 채워져요 */
data class VehicleRecord(
    val id: String, val plate: String = "", val vin: String = "", val brand: Brand = Brand.OTHER, val model: String = "",
    val year: Int? = null, val fuel: String = "", val displacementL: Double? = null, val cylinders: Int? = null,
    val mileageKm: Int? = null, val memo: String = "", val updatedAt: Long = 0, val lastSummary: String = "",
    val generation: String = "", val engineLabel: String = "", val vinSource: String = "",
    /** 변속기: 자동 · 수동 · DCT · CVT · 감속기 (모르면 빈칸) */
    val transmission: String = "",
    /** 마지막 전체 스캔에서 응답한 제어기 요청 주소(16진)와 그 시각 — 이 차에 실제로 있는 시스템 */
    val ecus: List<String> = emptyList(), val ecusCheckedAt: Long = 0,
    /** 24V 상용차: 지난번에 말이 통한 통신 방법(TruckLink.code) */
    val link: String = "",
) {
    /** 세대 이름. 세대가 하나뿐이라 차종과 같은 이름이면 두 번 적지 않게 비워요 */
    val gen get() = generation.takeIf { it != model }.orEmpty()
    val title get() = listOf(brand.label.takeIf { brand != Brand.OTHER }, model.ifBlank { null }, gen.ifBlank { null }, year?.toString()).filterNotNull().joinToString(" ").ifBlank { "차종 미지정" }
    val engine get() = engineLabel.ifBlank { null } ?: listOfNotNull(fuel.ifBlank { null }, displacementL?.let { "%.1fL".format(it) }, cylinders?.let { "${it}기통" }).joinToString(" · ")
    fun toMap(): Map<String, Any?> = mapOf("id" to id, "plate" to plate, "vin" to vin, "brand" to brand.name, "model" to model, "year" to year, "fuel" to fuel,
        "displacementL" to displacementL, "cylinders" to cylinders, "mileageKm" to mileageKm, "memo" to memo, "updatedAt" to updatedAt, "lastSummary" to lastSummary,
        "generation" to generation, "engineLabel" to engineLabel, "vinSource" to vinSource, "transmission" to transmission,
        "ecus" to ecus, "ecusCheckedAt" to ecusCheckedAt, "link" to link)
    companion object {
        fun fromMap(m: Map<String, Any?>) = VehicleRecord(m.str("id") ?: "v${System.nanoTime()}", m.str("plate") ?: "", m.str("vin") ?: "",
            runCatching { Brand.valueOf(m.str("brand") ?: "OTHER") }.getOrDefault(Brand.OTHER), m.str("model") ?: "", (m["year"] as? Number)?.toInt(),
            m.str("fuel") ?: "", (m["displacementL"] as? Number)?.toDouble(), (m["cylinders"] as? Number)?.toInt(), (m["mileageKm"] as? Number)?.toInt(),
            m.str("memo") ?: "", (m["updatedAt"] as? Number)?.toLong() ?: 0, m.str("lastSummary") ?: "",
            m.str("generation") ?: "", m.str("engineLabel") ?: "", m.str("vinSource") ?: "", m.str("transmission") ?: "",
            (m["ecus"] as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList(), (m["ecusCheckedAt"] as? Number)?.toLong() ?: 0, m.str("link") ?: "")
        /** VIN 이 같으면 같은 차, 아니면 차량번호로 */
        fun upsert(list: List<VehicleRecord>, r: VehicleRecord): List<VehicleRecord> {
            val i = list.indexOfFirst { (r.vin.isNotBlank() && it.vin == r.vin) || (r.plate.isNotBlank() && it.plate == r.plate) || it.id == r.id }
            val merged = if (i < 0) r else list[i].let { o -> r.copy(id = o.id, plate = r.plate.ifBlank { o.plate }, vin = r.vin.ifBlank { o.vin },
                brand = if (r.brand == Brand.OTHER) o.brand else r.brand, model = r.model.ifBlank { o.model }, year = r.year ?: o.year, fuel = r.fuel.ifBlank { o.fuel },
                displacementL = r.displacementL ?: o.displacementL, cylinders = r.cylinders ?: o.cylinders, mileageKm = r.mileageKm ?: o.mileageKm,
                memo = r.memo.ifBlank { o.memo }, lastSummary = r.lastSummary.ifBlank { o.lastSummary },
                generation = r.generation.ifBlank { o.generation }, engineLabel = r.engineLabel.ifBlank { o.engineLabel }, vinSource = r.vinSource.ifBlank { o.vinSource },
                transmission = r.transmission.ifBlank { o.transmission }, ecus = r.ecus.ifEmpty { o.ecus }, ecusCheckedAt = maxOf(r.ecusCheckedAt, o.ecusCheckedAt), link = r.link.ifBlank { o.link }) }
            return (listOf(merged) + list.filterIndexed { j, _ -> j != i }).sortedByDescending { it.updatedAt }.take(300)
        }
    }
}
