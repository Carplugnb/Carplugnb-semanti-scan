package dev.semanti.scan.core.obd

/** 고장코드 하나 */
data class Dtc(
    val code: String,            // P0300
    val ftb: String? = null,     // UDS 고장 종류 바이트(Failure Type Byte), 예: "00"
    val status: Int? = null,     // UDS 상태 바이트
    val kind: Kind = Kind.STORED,
    val ecu: String = "",
) {
    enum class Kind(val label: String) { STORED("확정"), PENDING("임시"), PERMANENT("영구"), UDS("ECU") }

    val full: String get() = if (ftb != null && ftb != "00") "$code-$ftb" else code

    /** UDS 상태 바이트 풀이 (ISO 14229 DTCStatusMask) */
    fun statusFlags(): List<String> {
        val s = status ?: return emptyList()
        val names = listOf("지금 실패", "이번 주행에서 실패", "임시", "확정", "지운 뒤 아직 검사 안 함",
            "지운 뒤 실패한 적 있음", "이번 주행에서 아직 검사 안 함", "경고등 요청")
        return names.filterIndexed { i, _ -> (s shr i) and 1 == 1 }
    }

    val description: String get() = DtcText.describe(code)

    fun toMap(): Map<String, Any?> = buildMap {
        put("code", full)
        put("description", description)
        put("kind", kind.label)
        if (ecu.isNotEmpty()) put("ecu", ecu)
        if (status != null) { put("status", "%02X".format(status)); put("flags", statusFlags()) }
    }

    companion object {
        /** 2바이트 → P0300 형식 */
        fun decode(hi: Int, lo: Int): String {
            val letter = "PCBU"[(hi shr 6) and 0x03]
            val d1 = (hi shr 4) and 0x03
            return "%c%d%X%02X".format(letter, d1, hi and 0x0F, lo)
        }
    }
}
