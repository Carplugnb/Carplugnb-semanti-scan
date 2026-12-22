package dev.semanti.scan.core.data

import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.vehicle.Brand
import java.util.zip.GZIPInputStream

/**
 * 현대·기아·제네시스 전용 코드 뜻과, 그 코드를 다룬 제조사 기술회보 목록.
 * 미국 도로교통안전국(NHTSA)이 공개하는 제조사 회보에서 코드·고장명을 확인하고 설명은 직접 한 줄로 썼어요.
 * 회보 본문은 앱에 넣지 않고 NHTSA 원문 주소만 이어 줘요. 북미 차 기준이라 국내 사양·연식과 다를 수 있어요.
 */
object HkDtc {
    const val SOURCE = "현대·기아 기술회보(NHTSA 공개 자료)에서 확인 · 북미 기준이라 연식·사양에 따라 다를 수 있어요"

    data class Car(val model: String, val from: Int, val to: Int) {
        val label get() = if (from == to) "$model $from" else "$model $from~$to"
    }
    /** [ym] 발행 연월(예: 202403) */
    data class Bulletin(val number: String, val ym: String, val url: String, val cars: List<Car>) {
        val date get() = if (ym.length == 6) "${ym.take(4)}.${ym.drop(4)}" else ym
        fun toMap() = mapOf("number" to number, "date" to date, "url" to url, "vehicles" to cars.map { it.label })
        /** 이 차 모델·연식에 해당하는지(하이브리드·EV 표기는 떼고 모델 이름으로 비교) */
        fun fits(model: String?, year: Int?): Boolean = !model.isNullOrBlank() && cars.any { c ->
            c.model.removeSuffix(" EV").removeSuffix(" PHEV").removeSuffix(" 하이브리드").removeSuffix(" N") == model.trim() && (year == null || year in c.from..c.to)
        }
    }

    fun isHk(b: Brand?) = b == Brand.HYUNDAI || b == Brand.KIA || b == Brand.GENESIS

    private val names: Map<String, String> by lazy {
        HkDtc::class.java.getResourceAsStream("/dtc_hk.tsv")?.bufferedReader(Charsets.UTF_8)?.useLines { ls ->
            ls.filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t', limit = 2) }.filter { it.size == 2 }.associate { it[0] to it[1] }
        } ?: emptyMap()
    }
    private val index: Map<String, Any?> by lazy {
        runCatching {
            val input = HkDtc::class.java.getResourceAsStream("/dtc_bulletins.json.gz") ?: return@runCatching emptyMap<String, Any?>()
            Json.parse(GZIPInputStream(input).bufferedReader(Charsets.UTF_8).readText()).obj()
        }.getOrElse { emptyMap() }
    }
    val size get() = names.size

    private fun key(code: String) = code.trim().uppercase().substringBefore('-').take(5)
    fun codes(brand: Brand?): Map<String, String> = if (isHk(brand)) names else emptyMap()
    fun title(code: String, brand: Brand?): String? = if (isHk(brand)) names[key(code)] else null

    /** 이 코드를 다룬 회보. 지금 차에 맞는 것이 먼저, 그다음 최신순 */
    fun bulletins(code: String, brand: Brand?, model: String? = null, year: Int? = null): List<Bulletin> {
        if (!isHk(brand)) return emptyList()
        val all = index[key(code)].arr().map { row ->
            val r = row.arr()
            Bulletin(r[0].toString(), r[1].toString(), "https://static.nhtsa.gov/odi/tsbs/${r[2]}.pdf",
                r[3].arr().map { c -> c.arr().let { Car(it[0].toString(), (it[1] as Number).toInt(), (it[2] as Number).toInt()) } })
        }
        return all.sortedWith(compareByDescending<Bulletin> { it.fits(model, year) }.thenByDescending { it.ym })
    }
}
