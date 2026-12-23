package dev.semanti.scan.core.obd

import dev.semanti.scan.core.uds.MakerCode

/** 고장코드 하나 */
data class Dtc(
    val code: String,            // P0300
    val ftb: String? = null,     // UDS 고장 종류 바이트(Failure Type Byte), 예: "00"
    val status: Int? = null,     // UDS 상태 바이트
    val kind: Kind = Kind.STORED,
    val ecu: String = "",
) {
    enum class Kind(val label: String) { STORED("확정"), PENDING("임시"), PERMANENT("영구"), UDS("ECU") }

    /** 대형 상용차 코드("SPN 3251 FMI 0")인지. 승용차 코드(P0300)와 생김새가 달라요 */
    val isSpn: Boolean get() = code.startsWith("SPN")

    val full: String get() = if (ftb != null && ftb != "00") "$code-$ftb" else code
    /** 표의 좁은 칸에 적을 코드. 상용차 코드는 길어서 두 줄로 나누고, 제조사 고유 번호(BMW 480A12)는 번호만 적어요 */
    val cell: String get() = if (isSpn) full.replace(" FMI ", "\nFMI ") else if (MakerCode.of(code) != null) full.substringAfter(' ') else full

    /** UDS 상태 바이트 풀이 (ISO 14229 DTCStatusMask) */
    fun statusFlags(): List<String> {
        val s = status ?: return emptyList()
        val names = listOf("지금 실패", "이번 주행에서 실패", "임시", "확정", "지운 뒤 아직 검사 안 함",
            "지운 뒤 실패한 적 있음", "이번 주행에서 아직 검사 안 함", "경고등 요청")
        return names.filterIndexed { i, _ -> (s shr i) and 1 == 1 }
    }

    /** 스캐너식 상태: 현재(지금 실패) · 과거(확정됐지만 지금은 정상) · 대기(임시) · 영구 */
    fun state(): String = when (kind) {
        Kind.PENDING -> "대기"
        Kind.PERMANENT -> "영구"
        Kind.STORED -> "확정"
        Kind.UDS -> status?.let { s -> when { s and 0x01 != 0 -> "현재"; s and 0x08 != 0 -> "과거"; s and 0x04 != 0 -> "대기"; else -> "기록" } } ?: "확정"      // 옛 방식(토요타 13 등)은 상태를 안 알려 줘요
    }
    /** 경고등 요청(bit7) · 이번 주행 진단 미완료(bit6) — UDS 만 알 수 있어요 */
    val milRequested: Boolean? get() = status?.let { it and 0x80 != 0 }
    val testIncompleteThisCycle: Boolean? get() = status?.let { it and 0x40 != 0 }

    /** 폭스바겐 그룹 옛 코드는 뒤 두 자리가 고장 종류(04 = 신호·통신 없음)라 뜻에 붙여요 */
    val description: String get() = DtcText.describe(code) + (MakerCode.vagKind(ftb)?.takeIf { MakerCode.of(code)?.first == "VAG" }?.let { " · $it" } ?: "")

    fun toMap(): Map<String, Any?> = buildMap {
        put("code", full)
        put("description", description)
        put("kind", kind.label)
        if (ecu.isNotEmpty()) put("ecu", ecu)
        if (status != null) { put("status", "%02X".format(status)); put("flags", statusFlags()) }
    }

    companion object {
        /** P0300 → 2바이트 (decode 의 반대) */
        fun encode(code: String): Pair<Int, Int> {
            val c = code.trim().uppercase().substringBefore('-')
            require(Regex("[PCBU][0-3][0-9A-F]{3}").matches(c)) { "고장코드 형식이 아니에요: $code" }
            val hi = ("PCBU".indexOf(c[0]) shl 6) or ((c[1] - '0') shl 4) or c[2].digitToInt(16)
            return hi to c.substring(3, 5).toInt(16)
        }

        /** 2바이트 → P0300 형식 */
        fun decode(hi: Int, lo: Int): String {
            val letter = "PCBU"[(hi shr 6) and 0x03]
            val d1 = (hi shr 4) and 0x03
            return "%c%d%X%02X".format(letter, d1, hi and 0x0F, lo)
        }
    }
}

/** 화면에 늘어놓을 때: 이미 확정된 코드가 대기로 한 번 더 온 것은 빼요(영구는 뜻이 달라서 남겨요) */
fun List<Dtc>.tidy(): List<Dtc> = filter { d -> d.kind != Dtc.Kind.PENDING || none { it.kind == Dtc.Kind.STORED && it.full == d.full && it.ecu == d.ecu } }.distinctBy { listOf(it.full, it.kind, it.ecu) }
