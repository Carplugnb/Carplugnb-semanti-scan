package dev.semanti.scan.core.util

/**
 * 현장 기록 요약: 통신 기록 전체(수만 줄)에서 사람·AI 가 읽을 만큼만 골라요.
 *  - 명령별 횟수·평균·최대 응답 시간·오류 수(블루투스 지연, 클론 어댑터 문제 찾기)
 *  - 사건(== [..]) 전부, 연결 직후 통신, 오류·마커·캡처 앞뒤 15줄
 * 줄 형식: "MM-dd HH:mm:ss.SSS  >> 010C" / "...  << 41 0C 1A F8  (32ms)" / "...  == [스캔] 전체"
 */
object LogSummary {
    private val BAD = Regex("시간 초과|NO DATA|CAN ERROR|BUS ERROR|BUFFER FULL|UNABLE TO CONNECT|STOPPED|ERROR|\\?\\s|\\?$|실패|끊겼|^7F |\\| 7F ", RegexOption.IGNORE_CASE)
    private val MS = Regex("\\((\\d+)ms\\)$")

    data class Stat(val command: String, var count: Int = 0, var bad: Int = 0, var sumMs: Long = 0, var maxMs: Long = 0, var timed: Int = 0) {
        val avgMs get() = if (timed > 0) sumMs / timed else 0
    }

    private fun body(line: String) = line.substringAfter("  ", line)
    private fun isBad(line: String): Boolean { val b = body(line); return b.startsWith("<< ") && BAD.containsMatchIn(b.removePrefix("<< ")) }

    /** 같은 종류 명령끼리 묶는 이름: AT 명령은 앞 4글자, OBD/UDS 는 서비스+PID 정도 */
    fun key(cmd: String): String = if (cmd.startsWith("AT", true)) cmd.take(4).uppercase() else cmd.take(6).uppercase()

    fun stats(lines: List<String>): List<Stat> {
        val m = LinkedHashMap<String, Stat>()
        var last: String? = null
        for (l in lines) {
            val b = body(l)
            if (b.startsWith(">> ")) last = key(b.removePrefix(">> ").substringBefore(" ("))
            else if (b.startsWith("<< ") && last != null) {
                val st = m.getOrPut(last) { Stat(last) }; st.count++
                MS.find(b)?.groupValues?.get(1)?.toLongOrNull()?.let { st.sumMs += it; st.timed++; st.maxMs = maxOf(st.maxMs, it) }
                if (isBad(l)) st.bad++
                last = null
            }
        }
        return m.values.sortedByDescending { it.count }
    }

    fun pick(lines: List<String>, around: Int = 15, afterConnect: Int = 250): BooleanArray {
        val keep = BooleanArray(lines.size)
        var left = 0
        lines.forEachIndexed { i, l ->
            val b = body(l)
            if (b.startsWith("== [")) keep[i] = true
            if (b.startsWith("== [연결")) left = afterConnect
            if (left > 0) { keep[i] = true; left-- }
            if (isBad(l) || b.startsWith("== [마커") || b.startsWith("== [캡처") || b.startsWith("== [오류") || b.startsWith("== [꺼짐"))
                for (k in maxOf(0, i - around)..minOf(lines.size - 1, i + around)) keep[k] = true
        }
        return keep
    }

    fun summarize(lines: List<String>, info: String, crashes: List<Pair<String, String>>, now: String, maxLines: Int = 6000): String {
        val sb = StringBuilder()
        sb.append("# Semanti Scan 현장 기록\n만든 때: $now · 전체 ${lines.size}줄\n\n## 기기·차·어댑터\n").append(info.trimEnd()).append("\n")
        crashes.forEach { (name, text) -> sb.append("\n## 앱 꺼짐 기록 ($name)\n").append(text.take(6000).trimEnd()).append("\n") }
        val st = stats(lines)
        sb.append("\n## 명령별 응답 (횟수 · 평균 · 최대 · 오류)\n")
        if (st.isEmpty()) sb.append("통신 기록 없음(어댑터에 연결한 적이 없거나 기록이 꺼져 있었어요)\n")
        st.take(60).forEach { s -> sb.append("${s.command}  ${s.count}회 · 평균 ${s.avgMs}ms · 최대 ${s.maxMs}ms · 오류 ${s.bad}\n") }
        val keep = pick(lines)
        sb.append("\n## 사건과 문제 앞뒤 통신 (건너뛴 곳은 …)\n")
        var skipped = 0; var out = 0
        for (i in lines.indices) {
            if (keep[i]) {
                if (skipped > 0) { sb.append("… ($skipped 줄 건너뜀)\n"); skipped = 0 }
                sb.append(lines[i]).append('\n'); out++
                if (out >= maxLines) { sb.append("… (너무 길어 여기까지 — 나머지는 '원본 전체'로 보내 주세요)\n"); return sb.toString() }
            } else skipped++
        }
        if (skipped > 0) sb.append("… ($skipped 줄 건너뜀)\n")
        return sb.toString()
    }
}
