package dev.semanti.scan.core.tools

/**
 * AI 가 정비지침서 브라우저를 직접 다루는 다리(앱의 WebView 가 구현해요).
 * 사용자가 로그인해 둔 화면에서, 사용자가 보는 앞에서, 사람 속도로만 움직여요.
 */
interface ManualBrowser {
    /** 지금 화면: title, url, text, elements[{id, text, kind(link|button|input|password|select)}] */
    fun read(): Map<String, Any?>
    fun open(url: String): Map<String, Any?>
    fun click(id: Int): Map<String, Any?>
    fun type(id: Int, text: String, submit: Boolean): Map<String, Any?>
    fun back(): Map<String, Any?>
    /** 정비지침서로 등록된 사이트 주소들(여기 밖으로는 AI 가 못 가요) */
    fun allowedHosts(): Set<String>
}

/**
 * 안전장치: 속도 제한, 위험한 버튼 막기, 비밀번호 칸 입력 금지, 등록된 사이트 밖으로 못 나감.
 * 페이지를 통째로 긁어 모으는 걸 막으려고 한 번에 읽는 글 양과 시간당 동작 수를 묶어 둬요.
 */
class ManualGuard(private val now: () -> Long = System::currentTimeMillis) {
    companion object {
        const val MIN_GAP_MS = 1200L
        const val MAX_ACTIONS_10MIN = 60
        val BLOCKED = Regex("탈퇴|삭제|결제|구매|주문|신청|등록|저장|수정|비밀번호|로그아웃|logout|delete|remove|purchase|pay|submit order|sign ?out|password", RegexOption.IGNORE_CASE)
    }
    private val times = ArrayDeque<Long>()
    private var elements: Map<Int, Pair<String, String>> = emptyMap()

    /** 동작 하나 해도 되는지(속도). 안 되면 이유 */
    fun tick(): String? {
        val t = now()
        while (times.isNotEmpty() && t - times.first() > 600_000) times.removeFirst()
        if (times.size >= MAX_ACTIONS_10MIN) return "10분에 ${MAX_ACTIONS_10MIN}번까지만 움직일 수 있어요(자동 수집 방지). 지금까지 본 걸로 답해 주세요."
        val last = times.lastOrNull()
        if (last != null && t - last < MIN_GAP_MS) Thread.sleep(MIN_GAP_MS - (t - last))
        times.addLast(now()); return null
    }

    fun remember(read: Map<String, Any?>) {
        @Suppress("UNCHECKED_CAST")
        elements = (read["elements"] as? List<Map<String, Any?>>).orEmpty().mapNotNull { e ->
            val id = (e["id"] as? Number)?.toInt() ?: return@mapNotNull null
            id to ((e["text"] as? String).orEmpty() to (e["kind"] as? String).orEmpty())
        }.toMap()
    }

    fun checkClick(id: Int): String? {
        val (text, kind) = elements[id] ?: return "그 번호는 지금 화면에 없어요. read 로 다시 읽어 주세요."
        if (BLOCKED.containsMatchIn(text)) return "'$text' 는 누를 수 없어요(계정·주문·저장 같은 동작은 사용자가 직접 해요)."
        if (kind == "password") return "비밀번호 칸은 건드릴 수 없어요."
        return null
    }

    fun checkType(id: Int, text: String): String? {
        val (label, kind) = elements[id] ?: return "그 번호는 지금 화면에 없어요. read 로 다시 읽어 주세요."
        if (kind != "input") return "검색어 칸(input)에만 쓸 수 있어요."
        if (Regex("비밀번호|password|아이디|id|otp|인증", RegexOption.IGNORE_CASE).containsMatchIn(label)) return "로그인·인증 칸에는 쓸 수 없어요. 로그인은 사용자가 직접 해요."
        if (text.length > 60) return "검색어는 60자까지예요."
        return null
    }

    fun checkOpen(url: String, allowed: Set<String>): String? {
        val m = Regex("^https://([^/:?#]+)").find(url) ?: return "https 주소만 열 수 있어요."
        val host = m.groupValues[1].lowercase()
        return if (allowed.any { host == it || host.endsWith(".$it") }) null else "정비지침서로 등록된 사이트(${allowed.joinToString()})만 열 수 있어요."
    }
}
