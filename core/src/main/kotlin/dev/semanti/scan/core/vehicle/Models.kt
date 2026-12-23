package dev.semanti.scan.core.vehicle

import dev.semanti.scan.core.json.str

/**
 * 차종 선택용 목록. 스캐너처럼 제조사 → 차종 → 연식 → 엔진 순서로 고르게 해요.
 * 목록에 없으면 직접 적으면 돼요 — 차종 이름은 표시·기록용이고 통신은 VIN·주소 찾기로 해요.
 */
object Models {
    /** 정밀 목록과 세계 목록을 합친 것. 목록에 없는 차는 '목록에 없음'으로 직접 적어요 */
    val BY_BRAND: Map<Brand, List<String>> by lazy { Catalog.brands().associateWith { b -> Catalog.models(b) } }
    val FUELS = listOf("가솔린", "디젤", "LPG", "하이브리드", "전기", "수소")
    fun years(now: Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)) = (now + 1 downTo 1996).toList()
    /** 전기차·수소차는 배기량·기통이 없어요 */
    fun needsEngine(fuel: String) = fuel != "전기" && fuel != "수소"
}

/** 이 차에서 만난 제어기. 자료가 없는 제조사도 한 번 찾아 두면 다음 검색부터는 여기만 물으면 돼요 */
data class UnitSeen(val tx: String, val rx: String, val name: String)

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
    /** 승용차: 지난 검색에서 답한 제어기의 요청·응답 주소와 이름 */
    val units: List<UnitSeen> = emptyList(),
) {
    /** 세대 이름. 세대가 하나뿐이라 차종과 같은 이름이면 두 번 적지 않게 비워요 */
    val gen get() = generation.takeIf { it != model }.orEmpty()
    val title get() = listOf(brand.short.takeIf { brand != Brand.OTHER }, model.ifBlank { null }, gen.ifBlank { null }, year?.toString()).filterNotNull().joinToString(" ").ifBlank { "차종 미지정" }
    val engine get() = engineLabel.ifBlank { null } ?: listOfNotNull(fuel.ifBlank { null }, displacementL?.let { "%.1fL".format(it) }, cylinders?.let { "${it}기통" }).joinToString(" · ")
    fun toMap(): Map<String, Any?> = mapOf("id" to id, "plate" to plate, "vin" to vin, "brand" to brand.name, "model" to model, "year" to year, "fuel" to fuel,
        "displacementL" to displacementL, "cylinders" to cylinders, "mileageKm" to mileageKm, "memo" to memo, "updatedAt" to updatedAt, "lastSummary" to lastSummary,
        "generation" to generation, "engineLabel" to engineLabel, "vinSource" to vinSource, "transmission" to transmission,
        "ecus" to ecus, "ecusCheckedAt" to ecusCheckedAt, "link" to link, "units" to units.map { listOf(it.tx, it.rx, it.name) })
    companion object {
        fun fromMap(m: Map<String, Any?>) = VehicleRecord(m.str("id") ?: "v${System.nanoTime()}", m.str("plate") ?: "", m.str("vin") ?: "",
            runCatching { Brand.valueOf(m.str("brand") ?: "OTHER") }.getOrDefault(Brand.OTHER), m.str("model") ?: "", (m["year"] as? Number)?.toInt(),
            m.str("fuel") ?: "", (m["displacementL"] as? Number)?.toDouble(), (m["cylinders"] as? Number)?.toInt(), (m["mileageKm"] as? Number)?.toInt(),
            m.str("memo") ?: "", (m["updatedAt"] as? Number)?.toLong() ?: 0, m.str("lastSummary") ?: "",
            m.str("generation") ?: "", m.str("engineLabel") ?: "", m.str("vinSource") ?: "", m.str("transmission") ?: "",
            (m["ecus"] as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList(), (m["ecusCheckedAt"] as? Number)?.toLong() ?: 0, m.str("link") ?: "",
            (m["units"] as? List<*>)?.mapNotNull { u -> (u as? List<*>)?.map { it.toString() }?.takeIf { it.size == 3 }?.let { UnitSeen(it[0], it[1], it[2]) } } ?: emptyList())
        /** VIN 이 같으면 같은 차, 아니면 차량번호로 */
        fun upsert(list: List<VehicleRecord>, r: VehicleRecord): List<VehicleRecord> {
            val i = list.indexOfFirst { (r.vin.isNotBlank() && it.vin == r.vin) || (r.plate.isNotBlank() && it.plate == r.plate) || it.id == r.id }
            val merged = if (i < 0) r else list[i].let { o -> r.copy(id = o.id, plate = r.plate.ifBlank { o.plate }, vin = r.vin.ifBlank { o.vin },
                brand = if (r.brand == Brand.OTHER) o.brand else r.brand, model = r.model.ifBlank { o.model }, year = r.year ?: o.year, fuel = r.fuel.ifBlank { o.fuel },
                displacementL = r.displacementL ?: o.displacementL, cylinders = r.cylinders ?: o.cylinders, mileageKm = r.mileageKm ?: o.mileageKm,
                memo = r.memo.ifBlank { o.memo }, lastSummary = r.lastSummary.ifBlank { o.lastSummary },
                generation = r.generation.ifBlank { o.generation }, engineLabel = r.engineLabel.ifBlank { o.engineLabel }, vinSource = r.vinSource.ifBlank { o.vinSource },
                transmission = r.transmission.ifBlank { o.transmission }, ecus = r.ecus.ifEmpty { o.ecus }, ecusCheckedAt = maxOf(r.ecusCheckedAt, o.ecusCheckedAt), link = r.link.ifBlank { o.link },
                units = r.units.ifEmpty { o.units }) }
            return (listOf(merged) + list.filterIndexed { j, _ -> j != i }).sortedByDescending { it.updatedAt }.take(300)
        }
    }
}
