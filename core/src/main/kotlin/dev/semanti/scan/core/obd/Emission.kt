package dev.semanti.scan.core.obd

/**
 * 배출가스(정기) 검사 준비 확인. 경고등·고장코드·레디니스로 "지금 받으면 통과 가능성"을 알려 줘요.
 * 실제 기준은 나라·지역·연식·연료마다 달라요 — 여기 결과는 사전 점검용이에요.
 */
object Emission {
    data class Verdict(val level: String, val title: String, val reasons: List<String>, val incomplete: List<String>) {
        fun toMap() = mapOf("level" to level, "title" to title, "reasons" to reasons, "incompleteMonitors" to incomplete)
    }

    /** @param unread 끝까지 못 읽은 고장코드 종류([ObdService.Codes.unread]). 확정 코드를 못 읽었으면 '통과'라고 하지 않아요 */
    fun check(readiness: List<Readiness>, dtcs: List<Dtc>, unread: List<String> = emptyList()): Verdict {
        val reasons = mutableListOf<String>()
        val mil = readiness.any { it.mil }
        val confirmed = dtcs.filter { it.kind == Dtc.Kind.STORED || it.kind == Dtc.Kind.PERMANENT }
        val incomplete = readiness.flatMap { r -> r.monitors.filter { it.available && !it.complete }.map { it.name } }.distinct()
        if (readiness.isEmpty()) return Verdict("unknown", "레디니스를 못 읽었어요", listOf("시동 키 ON 상태에서 다시 확인해 주세요"), emptyList())
        if (mil) reasons += "엔진 경고등이 켜져 있어요 — 대부분의 검사에서 바로 불합격 사유예요"
        if (confirmed.isNotEmpty()) reasons += "확정·영구 고장코드 ${confirmed.size}개: ${confirmed.joinToString { it.code }}"
        if (incomplete.isNotEmpty()) reasons += "아직 끝나지 않은 자기진단 ${incomplete.size}개: ${incomplete.joinToString()} — 며칠 정상 주행하면 대개 완료돼요(코드를 막 지웠다면 특히)"
        val lost = Dtc.Kind.STORED.label in unread
        if (lost) reasons += FullScan.unread(readiness, dtcs)
        val level = when { mil || confirmed.isNotEmpty() -> "fail"; incomplete.size >= 2 -> "fail"; lost -> "unknown"; incomplete.size == 1 -> "warn"; else -> "pass" }
        val title = when (level) { "unknown" -> "고장코드를 다 읽지 못해서 판정할 수 없어요"; "pass" -> "준비됨 — 경고등 꺼짐, 고장코드 없음, 자기진단 모두 완료"; "warn" -> "거의 준비됨 — 자기진단 1개 미완료"; else -> "지금은 준비 안 됨" }
        return Verdict(level, title, reasons.ifEmpty { listOf("문제 없어요") }, incomplete)
    }
}
