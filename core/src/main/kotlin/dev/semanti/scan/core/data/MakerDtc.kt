package dev.semanti.scan.core.data

import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.vehicle.Brand
import java.util.zip.GZIPInputStream

/**
 * 제조사 전용 고장코드(P1xxx·B1xxx·C1xxx·U1xxx 등) 영문 설명. 같은 번호라도 제조사마다 뜻이 달라서 제조사별로 찾아요.
 * 출처: Wal33D/dtc-database (MIT, github.com/Wal33D/dtc-database). 33개 제조사 9천여 개 + 제조사 표시가 없는 2,600여 개.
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
        Brand.HONDA -> listOf("HONDA") to listOf("ACURA")
        Brand.FORD -> listOf("FORD") to listOf("LINCOLN")
        Brand.LINCOLN -> listOf("LINCOLN") to listOf("FORD")
        Brand.JEEP -> listOf("JEEP") to listOf("CHRYSLER", "DODGE")
        Brand.NISSAN, Brand.RENAULT_KOREA -> (if (b == Brand.NISSAN) listOf("NISSAN") else emptyList()) to (if (b == Brand.NISSAN) listOf("INFINITI") else listOf("NISSAN", "INFINITI"))
        Brand.LAND_ROVER -> emptyList<String>() to listOf("JAGUAR")
        else -> emptyList<String>() to emptyList()
    }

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
