package dev.semanti.scan.core.elm

import dev.semanti.scan.core.json.bool
import dev.semanti.scan.core.json.int
import dev.semanti.scan.core.json.str

/** 어댑터 맞춤 결과. 어댑터(블루투스 주소)마다 저장해 두고 다음 연결 때 그대로 써요. */
data class AdapterProfile(
    val version: String = "",
    val chip: String = "ELM327",
    val cloneSuspected: Boolean = false,
    val supportsHeaders: Boolean = true,
    val supportsRxFilter: Boolean = true,     // ATCRA
    val supportsFlowControl: Boolean = true,  // ATFCSH/ATFCSD/ATFCSM
    val supportsMask: Boolean = false,        // ATCF/ATCM
    /** 수신 필터를 푸는 방법(RxReset 이름). 빈 값이면 아직 모름 — 연결 중에 찾아서 채워요 */
    val rxReset: String = "",
    val avgLatencyMs: Int = 60,
    val commandTimeoutMs: Long = 5_000,
    val obdTimeoutMs: Int = 200,               // ATST 로 넣는 값
    val grade: Char = 'B',
    /** 물음 끝에 '몇 줄 올 거예요' 숫자를 붙일 수 있는지. null 이면 아직 몰라서 쓰면서 알아내요 */
    val supportsCount: Boolean? = null,
) {
    val extendedDiagnostics: Boolean get() = supportsHeaders && supportsRxFilter

    fun toMap(): Map<String, Any?> = mapOf(
        "version" to version, "chip" to chip, "cloneSuspected" to cloneSuspected,
        "supportsHeaders" to supportsHeaders, "supportsRxFilter" to supportsRxFilter,
        "supportsFlowControl" to supportsFlowControl, "supportsMask" to supportsMask, "rxReset" to rxReset,
        "avgLatencyMs" to avgLatencyMs, "commandTimeoutMs" to commandTimeoutMs,
        "obdTimeoutMs" to obdTimeoutMs, "grade" to grade.toString(), "supportsCount" to supportsCount,
    )

    companion object {
        val DEFAULT = AdapterProfile()
        fun fromMap(m: Map<String, Any?>): AdapterProfile = AdapterProfile(
            version = m.str("version") ?: "",
            chip = m.str("chip") ?: "ELM327",
            cloneSuspected = m.bool("cloneSuspected") ?: false,
            supportsHeaders = m.bool("supportsHeaders") ?: true,
            supportsRxFilter = m.bool("supportsRxFilter") ?: true,
            supportsFlowControl = m.bool("supportsFlowControl") ?: true,
            supportsMask = m.bool("supportsMask") ?: false,
            rxReset = m.str("rxReset") ?: "",
            avgLatencyMs = m.int("avgLatencyMs") ?: 60,
            commandTimeoutMs = (m.int("commandTimeoutMs") ?: 5000).toLong(),
            obdTimeoutMs = m.int("obdTimeoutMs") ?: 200,
            grade = m.str("grade")?.firstOrNull() ?: 'B',
            supportsCount = m.bool("supportsCount"),
        )
    }
}
