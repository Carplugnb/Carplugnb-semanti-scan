package dev.semanti.scan.core.agent

/**
 * 기기 밖의 AI 로 글을 보내기 전에, 차 한 대와 사람을 가리키는 것을 가리는 곳.
 * 고장을 찾는 데는 차종과 연식이면 되니까 차대번호는 앞 11자리만 남기고, 차량번호 · 전화번호 · 이메일은 빼고 보내요.
 *
 * 두 번 걸러요. 먼저 이 기기에 적어 둔 차대번호와 차량번호(book)를 어떤 모양으로 들어 있어도 찾아 가리고
 * (진단기가 준 16진수 그대로여도), 그다음 적어 둔 적 없는 것을 생김새로 알아봐요.
 */
object Outgoing {
    /** 이 기기가 아는 차대번호와 차량번호. 앱이 채워 줘요 */
    @Volatile var book: () -> Collection<String> = { emptyList() }
    const val HIDDEN = "******"

    private val VIN = Regex("(?<![0-9A-Za-z])[A-HJ-NPR-Z0-9]{13}[0-9]{4}(?![0-9A-Za-z])", RegexOption.IGNORE_CASE)
    private const val USES = "가나다라마거너더러머버서어저고노도로모보소오조구누두루무부수우주바사아자배하허호"
    private val PLATE = Regex("(?<![0-9]|[0-9][.,])[0-9]{2,3}([$USES])(\\s?)[0-9]{4}(?![0-9]|[.,][0-9])")
    private val UNIT = Regex("^\\s*(rpm|km|kpa|mpa|bar|psi|kgf|ms|hz|cc|mm|mv|ma|[vag](?![a-z])|℃|°|%|퍼센트|도(?![가-힣])|원|년|개|번|회|초|분|시간|킬로|키로)", RegexOption.IGNORE_CASE)
    private val PHONE = Regex("(?<![0-9])01[016-9][-. ]?[0-9]{3,4}[-. ]?[0-9]{4}(?![0-9])")
    private val MAIL = Regex("[0-9A-Za-z._%+-]+@[0-9A-Za-z-]+(\\.[0-9A-Za-z-]+)+")

    fun clean(text: String): String {
        if (text.length < 6) return text
        var s = text; known().forEach { (re, to) -> s = re.replace(s, Regex.escapeReplacement(to)) }
        // 차대번호는 글자와 숫자가 섞인 17자리예요. 숫자뿐인 것은 시각이나 번호라서 두어요
        s = VIN.replace(s) { m -> val head = m.value.take(11); if (head.count { it.isLetter() } >= 2 && head.any { it.isDigit() }) head + HIDDEN else m.value }
        s = MAIL.replace(s, "(이메일 가림)"); s = PHONE.replace(s, "(전화번호 가림)")
        // '90도 2000rpm' 처럼 재는 값은 차량번호가 아니에요
        return PLATE.replace(s) { m -> if (UNIT.containsMatchIn(s.substring(m.range.last + 1)) || m.groupValues[1] == "도" && m.groupValues[2].isNotEmpty()) m.value else "(차량번호 가림)" }
    }

    /** 도구 결과처럼 겹겹이 든 자료의 글도 모두 */
    fun clean(v: Any?): Any? = when (v) { is String -> clean(v); is Map<*, *> -> v.entries.associate { (k, x) -> k.toString() to clean(x) }; is List<*> -> v.map { clean(it) }; else -> v }

    fun clean(t: Turn): Turn = when (t) {
        is Turn.User -> Turn.User(clean(t.text), t.image)
        is Turn.Assistant -> Turn.Assistant(clean(t.text), t.calls.map { c -> c.copy(args = c.args.mapValues { clean(it.value) }) })
        is Turn.ToolResults -> Turn.ToolResults(t.results.map { (c, out, bad) -> Triple(c, clean(out), bad) })
    }

    @Volatile private var made: Pair<List<String>, List<Pair<Regex, String>>> = emptyList<String>() to emptyList()
    private fun known(): List<Pair<Regex, String>> {
        val now = book().map { it.replace(" ", "") }.filter { it.length >= 7 }.distinct(); made.let { if (it.first == now) return it.second }
        val list = now.flatMap { x ->
            fun spaced(cs: List<String>) = cs.joinToString("\\s?") { Regex.escape(it) }
            if (x.length != 17 || x.any { it in '가'..'힣' }) listOf(Regex("(?<![0-9])" + spaced(x.map { it.toString() }) + "(?![0-9])", RegexOption.IGNORE_CASE) to "(차량번호 가림)")
            else { val hex = x.takeLast(6).map { "%02X".format(it.uppercaseChar().code) }
                listOf(Regex(Regex.escape(x), RegexOption.IGNORE_CASE) to x.take(11) + HIDDEN, Regex(hex.joinToString("[\\s,]*"), RegexOption.IGNORE_CASE) to List(6) { "2A" }.joinToString(" ")) }
        }
        made = now to list; return list
    }
}
