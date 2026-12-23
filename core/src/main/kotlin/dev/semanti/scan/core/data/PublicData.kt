package dev.semanti.scan.core.data

import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import java.net.URLEncoder
import java.util.zip.GZIPInputStream

/**
 * OBDex — 범용 OBD-II 고장코드의 흔한 원인·증상·난이도(영문). 데이터 CC0-1.0, https://github.com/foerbsnavi/OBDex
 * 앱에 내장(약 0.9MB, 9천여 개 코드)해서 오프라인으로 돼요. 제조사 전용 코드(P1xxx 등)는 대부분 없어요.
 */
object ObdEx {
    const val SOURCE = "OBDex (CC0-1.0) · github.com/foerbsnavi/OBDex · 2026-11-07 판"
    data class Info(val code: String, val title: String, val causes: List<Pair<String, String>>, val symptoms: List<String>, val difficulty: String, val related: List<String>) {
        fun toMap() = mapOf("code" to code, "title" to title, "commonCauses" to causes.map { mapOf("likelihood" to it.first, "cause" to it.second) },
            "symptoms" to symptoms, "repairDifficulty" to difficulty, "relatedCodes" to related, "source" to SOURCE, "language" to "en")
    }

    private const val QUOTE: Byte = 34; private const val ESCAPE: Byte = 92; private const val OPEN: Byte = 123; private const val CLOSE: Byte = 125; private const val LIST: Byte = 91; private const val LIST_END: Byte = 93

    /** 풀어 둔 자료(글자 그대로)와 코드마다 그 안의 자리(시작 32비트, 끝 32비트) */
    private class Index(val raw: ByteArray, val at: Map<String, Long>)

    /**
     * 9천여 개(4.4MB)를 한꺼번에 풀면 폰에서 화면이 몇 초 멈춰요. 그래서 코드마다 어디에 있는지만 훑어 두고, 찾는 코드만 그때 풀어요.
     * 자료 모양은 {"B0001":{…},"B0002":{…}} — 바깥 이름만 읽고 안쪽은 괄호 짝만 맞춰 건너뛰어요
     */
    private val db: Index by lazy {
        runCatching {
            val b = GZIPInputStream(ObdEx::class.java.getResourceAsStream("/obdex.json.gz")!!, 65536).use { it.readBytes() }
            val at = HashMap<String, Long>(20_000); var i = 1
            while (i < b.size) {
                if (b[i] != QUOTE) { i++; continue }
                val k = ++i; while (b[i] != QUOTE) i++
                val name = String(b, k, i - k, Charsets.US_ASCII); i++
                while (b[i] != OPEN) i++
                val from = i; var depth = 0; var text = false
                do {
                    val c = b[i]
                    if (text) { if (c == ESCAPE) i++ else if (c == QUOTE) text = false }
                    else if (c == QUOTE) text = true else if (c == OPEN || c == LIST) depth++ else if (c == CLOSE || c == LIST_END) depth--
                    i++
                } while (depth > 0)
                at[name] = from.toLong().shl(32) or i.toLong()
            }
            Index(b, at)
        }.getOrElse { Index(ByteArray(0), emptyMap()) }
    }
    val size get() = db.at.size
    fun codes(): Set<String> = db.at.keys

    fun get(code: String): Info? {
        val c = code.uppercase().substringBefore('-').trim()
        val p = db.at[c] ?: return null; val from = (p ushr 32).toInt()
        val m = Json.parse(String(db.raw, from, (p and 0xFFFFFFFFL).toInt() - from, Charsets.UTF_8)).obj()
        val lk = mapOf("h" to "높음", "m" to "중간", "l" to "낮음")
        return Info(c, m.str("t") ?: "", m["c"].arr().map { p -> p.arr().let { (lk[it.getOrNull(0)?.toString()] ?: "") to (it.getOrNull(1)?.toString() ?: "") } },
            m["s"].arr().map { it.toString() }, m.str("d") ?: "", m["r"].arr().map { it.toString() })
    }
}

/**
 * 미국 NHTSA 공개 API(리콜·소비자 결함 신고·VIN 해석). 미국 정부 공개 데이터라 키 없이 쓸 수 있어요.
 * 국내 판매 차는 미국 판매명으로 찾아야 맞아요(예: K5 → Optima/K5, 쏘나타 → Sonata).
 */
object Nhtsa {
    fun interface Get { fun get(url: String): String }
    private fun enc(s: String) = URLEncoder.encode(s.trim(), "UTF-8")

    /**
     * VIN → 제조사·모델·연식 (미국 판매 VIN 이 아니면 비어 있을 수 있어요).
     * 차종을 아는 데는 앞 11자리면 충분해서, 차 한 대를 가리키는 뒤 6자리(일련번호)는 밖으로 보내지 않아요.
     */
    fun decodeVin(http: Get, vin: String): Map<String, String> {
        val r = Json.parse(http.get("https://vpic.nhtsa.dot.gov/api/vehicles/DecodeVinValues/${enc(vin.trim().take(11))}?format=json")).obj()["Results"].arr().firstOrNull()?.obj() ?: return emptyMap()
        return listOf("Make", "Model", "ModelYear", "Trim", "EngineModel", "DisplacementL", "EngineCylinders", "FuelTypePrimary", "ElectrificationLevel",
            "BodyClass", "DriveType", "TransmissionStyle", "PlantCity", "PlantCountry", "ErrorCode")
            .mapNotNull { k -> r.str(k)?.takeIf { it.isNotBlank() }?.let { k to it } }.toMap()
    }

    fun recalls(http: Get, make: String, model: String, year: Int): List<Map<String, Any?>> =
        Json.parse(http.get("https://api.nhtsa.gov/recalls/recallsByVehicle?make=${enc(make)}&model=${enc(model)}&modelYear=$year")).obj()["results"].arr().map { it.obj() }.map { r ->
            mapOf("campaign" to r.str("NHTSACampaignNumber"), "date" to r.str("ReportReceivedDate"), "component" to r.str("Component"),
                "summary" to r.str("Summary")?.take(600), "consequence" to r.str("Consequence")?.take(300), "remedy" to r.str("Remedy")?.take(300))
        }

    /**
     * 소비자 결함 신고. 고장코드·부품 낱말로 걸러서 관련 있는 것만 돌려줘요(전체는 수백 건일 수 있어요).
     */
    fun complaints(http: Get, make: String, model: String, year: Int, keywords: List<String>, limit: Int = 15): Map<String, Any?> {
        val all = Json.parse(http.get("https://api.nhtsa.gov/complaints/complaintsByVehicle?make=${enc(make)}&model=${enc(model)}&modelYear=$year")).obj()["results"].arr().map { it.obj() }
        val keys = keywords.map { it.uppercase() }.filter { it.length >= 3 }
        val hit = all.filter { c -> keys.isEmpty() || keys.any { k -> (c.str("summary") ?: "").uppercase().contains(k) || (c.str("components") ?: "").uppercase().contains(k) } }
        val byComponent = all.flatMap { (it.str("components") ?: "").split(',').map { s -> s.trim() }.filter { s -> s.isNotEmpty() } }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.take(8).map { mapOf("component" to it.key, "count" to it.value) }
        return mapOf("total" to all.size, "matched" to hit.size, "topComponents" to byComponent,
            "complaints" to hit.take(limit).map { c -> mapOf("date" to c.str("dateComplaintFiled"), "mileage" to c["mileage"], "components" to c.str("components"), "summary" to c.str("summary")?.take(500)) },
            "note" to "미국 소비자가 NHTSA 에 낸 신고 원문(영어)이에요. 확인되지 않은 개인 경험담이라 경향을 보는 용도예요.")
    }
}

/** 국내 리콜: 자동차리콜센터(국토교통부). API 는 사전 협의가 필요해서 앱은 조회 화면으로 안내만 해요. */
object KoreaRecall {
    const val URL = "https://www.car.go.kr"
    const val NOTE = "국내 리콜·무상수리는 자동차리콜센터(car.go.kr)에서 차대번호로 조회해요. 출처: 자동차리콜센터"
}
