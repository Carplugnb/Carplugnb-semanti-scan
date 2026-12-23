package dev.semanti.scan.core.agent

/**
 * 같은 공유기 안의 주소인지. 집 컴퓨터의 AI 서버는 암호화 없는 http 라서, 이런 주소로만 http 를 허용해요.
 * 바깥 주소로 http 를 쓰면 API 키와 차 정보가 그대로 보여서 보내기 전에 막아요.
 */
object Lan {
    fun isLocal(host: String): Boolean {
        val h = host.trim().trim('[', ']').lowercase()
        if (h == "localhost" || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa")) return true
        if (':' in h) return h == "::1" || h.startsWith("fe80:") || h.startsWith("fc") || h.startsWith("fd")   // IPv6: 이 기기 · 링크 · 집 안
        val p = h.split('.'); val n = p.map { it.toIntOrNull() ?: return p.size == 1 }   // 점이 없는 이름(mypc)은 공유기 안에서만 통해요
        if (n.size != 4 || n.any { it !in 0..255 }) return false
        return n[0] == 10 || n[0] == 127 || n[0] == 192 && n[1] == 168 || n[0] == 172 && n[1] in 16..31 || n[0] == 169 && n[1] == 254 || n[0] == 100 && n[1] in 64..127   // 100.64~127: 테일스케일 같은 개인 망
    }
    const val WHY = "http 주소는 같은 와이파이 안의 컴퓨터만 쓸 수 있어요. 바깥 서버는 https:// 주소를 넣어 주세요"
}
