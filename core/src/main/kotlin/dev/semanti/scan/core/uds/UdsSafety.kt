package dev.semanti.scan.core.uds

/**
 * AI(또는 사람)가 보낼 수 있는 UDS/KWP 요청을 읽기 전용으로 묶어 둬요.
 * 쓰기·코딩·보안 접근·액추에이터·리셋·플래싱은 코드에서 아예 막아요.
 * 고장코드 지우기(0x14, KWP 0x14)는 여기서 막고, 승인 게이트가 있는 전용 도구로만 해요.
 */
object UdsSafety {
    data class Verdict(val allowed: Boolean, val reason: String)

    private val readOnly = mapOf(
        0x10 to "진단 세션(기본·확장만)",
        0x18 to "KWP 고장코드 읽기",
        0x17 to "KWP 고장코드 상태 읽기",
        0x19 to "고장코드 정보 읽기",
        0x1A to "KWP ECU 정보 읽기",
        0x21 to "KWP 로컬 ID 읽기",
        0x22 to "DID 읽기",
        0x3E to "연결 유지(Tester Present)",
    )
    private val blocked = mapOf(
        0x11 to "ECU 리셋", 0x14 to "고장코드 지우기(전용 도구로만)", 0x27 to "보안 접근", 0x28 to "통신 제어",
        0x2E to "DID 쓰기", 0x2F to "입출력 제어(액추에이터)", 0x31 to "루틴 실행", 0x34 to "다운로드(플래싱)",
        0x35 to "업로드", 0x36 to "데이터 전송", 0x37 to "전송 종료", 0x3B to "KWP 로컬 ID 쓰기",
        0x3D to "메모리 쓰기", 0x85 to "고장코드 설정 제어", 0x87 to "링크 제어", 0x23 to "메모리 읽기",
        0x2C to "동적 DID 정의", 0x30 to "KWP 입출력 제어", 0x83 to "타이밍 파라미터", 0x84 to "보안 데이터 전송",
    )

    fun check(payload: ByteArray): Verdict {
        if (payload.isEmpty()) return Verdict(false, "빈 요청")
        val sid = payload[0].toInt() and 0xFF
        blocked[sid]?.let { return Verdict(false, "막아 둔 서비스 0x%02X (%s) — 차에 쓰거나 상태를 바꾸는 명령이라 AI가 보낼 수 없어요".format(sid, it)) }
        val name = readOnly[sid] ?: return Verdict(false, "목록에 없는 서비스 0x%02X — 읽기 전용으로 확인된 것만 보낼 수 있어요".format(sid))
        if (sid == 0x10) {
            val sub = payload.getOrNull(1)?.toInt()?.and(0x7F)
            if (sub != 0x01 && sub != 0x03) return Verdict(false, "세션 0x%02X 는 막혀 있어요(기본 01·확장 03만)".format(sub ?: 0))
        }
        if (sid == 0x19) {
            val sub = payload.getOrNull(1)?.toInt()?.and(0x7F) ?: 0
            if (sub !in setOf(0x01, 0x02, 0x03, 0x04, 0x06, 0x0A, 0x0F, 0x13, 0x14, 0x15, 0x42)) return Verdict(false, "0x19 하위 기능 %02X 는 확인 안 된 형태라 막았어요".format(sub))
        }
        return Verdict(true, name)
    }
}
