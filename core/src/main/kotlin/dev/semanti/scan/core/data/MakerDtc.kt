package dev.semanti.scan.core.data

import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.vehicle.Brand
import java.util.zip.GZIPInputStream

/**
 * 제조사 전용 고장코드(P1xxx·B1xxx·C1xxx·U1xxx 등) 영문 설명. 같은 번호라도 제조사마다 뜻이 달라서 제조사별로 찾아요.
 * 출처: Wal33D/dtc-database (MIT, github.com/Wal33D/dtc-database). 30여 개 제조사 6천여 개 + 제조사 표시가 없는 2,600여 개.
 * 현대·기아 전용 코드는 [HkDtc] 를 먼저 보고, 없으면 여기 기아 76개를 봐요. 현대·제네시스는 기아 자료를 '참고'로만 보여 줘요.
 */
object MakerDtc {
    const val SOURCE = "dtc-database (MIT) · github.com/Wal33D/dtc-database"
    data class Hit(val title: String, val exact: Boolean, val from: String)

    private val db: Map<String, Map<String, Any?>> by lazy {
        runCatching {
            val input = MakerDtc::class.java.getResourceAsStream("/dtc_maker.json.gz") ?: return@runCatching emptyMap()
            Json.parse(GZIPInputStream(input).bufferedReader(Charsets.UTF_8).readText()).obj().mapValues { it.value.obj() }
        }.getOrElse { emptyMap() }
    }
    val size get() = db.values.sumOf { it.size }

    /** 제조사 → 찾아볼 자료 묶음(앞의 것이 그 제조사 자료, 뒤는 같은 그룹 자료) */
    private fun keys(b: Brand?): Pair<List<String>, List<String>> = when (b) {
        Brand.KIA -> listOf("KIA") to emptyList()
        Brand.HYUNDAI, Brand.GENESIS -> emptyList<String>() to listOf("KIA")
        Brand.CHEVROLET -> listOf("CHEVY", "GM") to listOf("BUICK", "GMC")
        Brand.CADILLAC -> listOf("CADILLAC", "GM") to emptyList()
        Brand.BMW -> listOf("BMW") to emptyList()
        Brand.MINI -> emptyList<String>() to listOf("BMW")
        Brand.MERCEDES -> listOf("MERCEDES") to emptyList()
        Brand.AUDI -> listOf("AUDI") to listOf("VOLKSWAGEN")
        Brand.VOLKSWAGEN -> listOf("VOLKSWAGEN") to listOf("AUDI")
        Brand.PORSCHE -> emptyList<String>() to listOf("VOLKSWAGEN", "AUDI")
        Brand.TOYOTA -> listOf("TOYOTA") to listOf("LEXUS")
        Brand.LEXUS -> listOf("LEXUS") to listOf("TOYOTA")
        Brand.DAIHATSU -> emptyList<String>() to listOf("TOYOTA")
        Brand.HONDA -> listOf("HONDA") to listOf("ACURA")
        Brand.ACURA -> listOf("ACURA") to listOf("HONDA")
        Brand.FORD -> listOf("FORD") to listOf("LINCOLN")
        Brand.LINCOLN -> listOf("LINCOLN") to listOf("FORD")
        Brand.JEEP -> listOf("JEEP") to listOf("CHRYSLER", "DODGE")
        Brand.CHRYSLER -> listOf("CHRYSLER") to listOf("DODGE", "PLYMOUTH", "JEEP")
        Brand.DODGE -> listOf("DODGE") to listOf("CHRYSLER", "JEEP")
        Brand.RAM -> emptyList<String>() to listOf("DODGE", "CHRYSLER")
        Brand.NISSAN -> listOf("NISSAN") to listOf("INFINITI")
        Brand.INFINITI -> listOf("INFINITI") to listOf("NISSAN")
        Brand.RENAULT_KOREA -> emptyList<String>() to listOf("NISSAN", "INFINITI")
        Brand.JAGUAR -> listOf("JAGUAR") to emptyList()
        Brand.LAND_ROVER -> emptyList<String>() to listOf("JAGUAR")
        Brand.GMC -> listOf("GMC", "GM") to emptyList()
        Brand.BUICK -> listOf("BUICK", "GM") to emptyList()
        Brand.PONTIAC -> listOf("PONTIAC", "GM") to emptyList()
        Brand.SATURN -> listOf("SATURN", "GM") to emptyList()
        Brand.HUMMER -> listOf("GM") to emptyList()
        Brand.HOLDEN -> emptyList<String>() to listOf("GM")
        Brand.SKODA, Brand.SEAT, Brand.CUPRA, Brand.BENTLEY, Brand.LAMBORGHINI -> emptyList<String>() to listOf("VOLKSWAGEN", "AUDI")
        Brand.ROLLS_ROYCE -> emptyList<String>() to listOf("BMW")
        Brand.SMART -> emptyList<String>() to listOf("MERCEDES")
        Brand.MAZDA -> listOf("MAZDA") to emptyList()
        Brand.MITSUBISHI -> listOf("MITSUBISHI") to emptyList()
        Brand.SUBARU -> listOf("SUBARU") to emptyList()
        Brand.SUZUKI -> listOf("SUZUKI") to emptyList()
        else -> emptyList<String>() to emptyList()
    }

    /** 이 제조사 이름으로 정리된 코드 → 우리말 제목(찾기용). 처음 부를 때 번역하느라 잠깐 걸려요 */
    fun codes(brand: Brand?): Map<String, String> = if (brand == null) emptyMap() else titles.getOrPut(brand) {
        keys(brand).first.asReversed().fold(HashMap<String, String>()) { m, k -> db[k].orEmpty().forEach { (c, t) -> m[c] = dev.semanti.scan.core.obd.DtcKo.translate(t.toString()) }; m }
    }
    private val titles = java.util.concurrent.ConcurrentHashMap<Brand, Map<String, String>>()

    fun get(code: String, brand: Brand?): Hit? {
        val c = code.uppercase().substringBefore('-').trim()
        val (own, group) = keys(brand)
        own.forEach { k -> (db[k]?.get(c) as? String)?.let { return Hit(it, true, k) } }
        (db["GENERIC"]?.get(c) as? String)?.let { return Hit(it, true, "GENERIC") }
        group.forEach { k -> (db[k]?.get(c) as? String)?.let { return Hit(it, false, k) } }
        // 제조사 표시가 없는 자료는 포드 계열 뜻이 많이 섞여 있어요 → 현대·기아·제네시스에는 틀린 설명이 붙어서 쓰지 않아요
        // SCP(J1850)는 포드에만 있던 통신망이라, 그 말이 든 뜻은 포드 계열이 아니면 '제조사 전용 코드'로 두는 게 맞아요
        val ford = brand == Brand.FORD || brand == Brand.LINCOLN
        if (!HkDtc.isHk(brand)) (db["OTHER"]?.get(c) as? String)?.takeIf { ford || !it.contains("SCP") }?.let { return Hit(it, false, "OTHER") }
        return null
    }
}
