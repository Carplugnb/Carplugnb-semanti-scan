package dev.semanti.scan.core.community

import dev.semanti.scan.core.history.ScanHistory
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.bool
import dev.semanti.scan.core.json.int
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str

/**
 * 수리 사례(정비 기록). 커뮤니티에 올리면 CC BY-SA 4.0 으로 공개돼요.
 * 개인정보: VIN 은 앞 11자리(제조사·차종·연식)만, 위치·이름은 받지 않아요.
 */
data class RepairCase(
    val id: String,
    val createdAt: Long,
    val vin11: String,              // VIN 앞 11자리
    val brand: String,
    val model: String,
    val year: Int?,
    val mileageKm: Int?,
    val codes: List<String>,         // 수리 전 고장코드
    val symptoms: String,            // 증상
    val checks: String,              // 점검한 것·측정값
    val parts: String,               // 교체·수리한 부품
    val rootCause: String,           // 결국 진짜 원인
    val beforeScanId: String? = null,
    val afterScanId: String? = null,
    val afterWarmups: Int? = null,   // 수리 뒤 워밍업 횟수(PID 30)
    val verified: Boolean = false,
    val uploaded: Boolean = false,
    val diagnoses: List<AiDiagnosis> = emptyList(),   // 이 고장에 대한 AI 진단과 채점(리뷰)
    val cause: String = "",                           // 진단에서 확인한 원인의 이름표(앱이 다음 진단에 써요)
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "id" to id, "createdAt" to createdAt, "vin11" to vin11, "brand" to brand, "model" to model, "year" to year,
        "mileageKm" to mileageKm, "codes" to codes, "symptoms" to symptoms, "checks" to checks, "parts" to parts,
        "rootCause" to rootCause, "beforeScanId" to beforeScanId, "afterScanId" to afterScanId, "afterWarmups" to afterWarmups,
        "verified" to verified, "uploaded" to uploaded, "diagnoses" to diagnoses.map { it.toMap() }, "cause" to cause,
    )

    /** 서버에 올리는 공개용(내 기기의 스캔 파일 id 같은 건 빼요) */
    fun toPublic(): Map<String, Any?> = linkedMapOf(
        "vin11" to vin11.take(11), "brand" to brand, "model" to model, "year" to year, "mileageKm" to mileageKm,
        "codes" to codes, "symptoms" to symptoms, "checks" to checks, "parts" to parts, "rootCause" to rootCause,
        "verified" to verified, "aiDiagnoses" to diagnoses.map { it.toPublic() }, "license" to LICENSE,
    )

    companion object {
        const val LICENSE = "CC-BY-SA-4.0"
        const val CONSENT = "이 수리 사례를 CC BY-SA 4.0 라이선스로 공개하는 데 동의해요. VIN 앞 11자리·차종·고장코드·수리 내용·AI 진단 리뷰만 올라가고 위치·이름은 올라가지 않아요."

        fun fromMap(m: Map<String, Any?>) = RepairCase(
            m.str("id") ?: "case_${System.currentTimeMillis()}", (m["createdAt"] as? Number)?.toLong() ?: 0L,
            m.str("vin11") ?: "", m.str("brand") ?: "", m.str("model") ?: "", m.int("year"), m.int("mileageKm"),
            m["codes"].arr().map { it.toString() }, m.str("symptoms") ?: "", m.str("checks") ?: "", m.str("parts") ?: "",
            m.str("rootCause") ?: "", m.str("beforeScanId"), m.str("afterScanId"), m.int("afterWarmups"),
            m.bool("verified") ?: false, m.bool("uploaded") ?: false,
            m["diagnoses"].arr().map { AiDiagnosis.fromMap(it.obj()) }, m.str("cause") ?: "",
        )

        /**
         * "검증된 수리": 수리 뒤 재스캔에서 대상 코드가 모두 사라졌고, 그 뒤로 워밍업 3회 이상(코드가 다시 뜰 기회가 있었음).
         */
        fun verify(case: RepairCase, before: Map<String, Any?>?, after: Map<String, Any?>?, warmupsAfter: Int?): Pair<Boolean, String> {
            if (after == null) return false to "수리 뒤 재스캔이 없어요"
            val units = ScanHistory.readUnits(after)
            if (units.isEmpty()) return false to "재스캔에서 차가 답하지 않았어요 · 키 ON 으로 다시 검색해 주세요"
            val afterCodes = ScanHistory.codes(after).map { it.code.substringBefore('-') }.toSet()
            val targets = case.codes.map { it.substringBefore('-') }.ifEmpty { before?.let { ScanHistory.codes(it).map { c -> c.code.substringBefore('-') } } ?: emptyList() }
            if (targets.isEmpty()) return false to "대상 고장코드가 없어요"
            val back = targets.filter { it in afterCodes }
            if (back.isNotEmpty()) return false to "재스캔에 아직 있음: ${back.joinToString()}"
            // 코드가 있던 제어기를 재스캔에서 못 읽었으면 사라졌는지 알 수 없어요
            val was = before?.let { ScanHistory.codes(it) }.orEmpty().groupBy { it.code.substringBefore('-') }
            val blind = targets.filter { t -> was[t].orEmpty().let { l -> l.isNotEmpty() && l.none { ScanHistory.seen(it, units) } } }
            if (blind.isNotEmpty()) return false to "재스캔에서 그 시스템을 읽지 못해 확인할 수 없어요: ${blind.joinToString()}"
            if ((warmupsAfter ?: 0) < 3) return false to "코드는 사라졌어요 · 워밍업 3회 뒤 다시 스캔하면 '검증됨'이 돼요 (지금 ${warmupsAfter ?: 0}회)"
            return true to "검증됨: 워밍업 ${warmupsAfter}회 뒤에도 코드가 다시 안 떴어요"
        }
    }
}
