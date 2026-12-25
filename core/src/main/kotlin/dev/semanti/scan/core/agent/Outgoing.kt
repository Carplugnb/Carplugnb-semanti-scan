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
    private val PLATE = Regex("(?<![0-9]|[0-9][.,])(?:(?:서울|부산|대구|인천|광주|대전|울산|세종|경기|강원|충북|충남|전북|전남|경북|경남|제주)\\s?)?[0-9]{2,3}([$USES])(\\s?)[0-9]{4}(?![0-9]|[.,][0-9])")
    private val UNIT = Regex("^\\s*(rpm|km|kpa|mpa|bar|psi|kgf|ms|hz|cc|mm|mv|ma|[vag](?![a-z])|℃|°|%|퍼센트|도(?![가-힣])|원|년|개|번|회|초|분|시간|킬로|키로)", RegexOption.IGNORE_CASE)
    private val PHONE = Regex("(?<![0-9])01[016-9][-. ]?[0-9]{3,4}[-. ]?[0-9]{4}(?![0-9])")
    private val MAIL = Regex("[0-9A-Za-z._%+-]+@[0-9A-Za-z-]+(\\.[0-9A-Za-z-]+)+")

    fun clean(text: String): String {
        if (text.length < 6) return text
        val k = known(); var s = k.plates.fold(text) { t, re -> re.replace(t, "(차량번호 가림)") }
        k.vins.forEach { v -> s = hideHex(s.replace(v, v.take(11) + HIDDEN, ignoreCase = true), tail(v)) }
        // 차대번호는 글자와 숫자가 섞인 17자리예요. 숫자뿐인 것은 시각이나 번호라서 두어요
        s = VIN.replace(s) { m -> if (looksVin(m.value)) m.value.take(11) + HIDDEN else m.value }
        s = MAIL.replace(s, "(이메일 가림)"); s = PHONE.replace(s, "(전화번호 가림)")
        // '90도 2000rpm' 처럼 재는 값은 차량번호가 아니에요
        return PLATE.replace(s) { m -> if (UNIT.containsMatchIn(s.substring(m.range.last + 1)) || m.groupValues[1] == "도" && m.groupValues[2].isNotEmpty()) m.value else "(차량번호 가림)" }
    }

    /** 현장 기록. 사건을 적은 줄은 글로 보고, 길게 답한 통신 줄에서는 이 기록이나 기기가 아는 차대번호의 뒤 6글자 자리만 가려요 */
    fun cleanLog(lines: List<String>): List<String> {
        val tails = (known().vins + lines.filter { "== [" in it }.flatMap { l -> VIN.findAll(l).map { it.value }.filter(::looksVin) }).map(::tail).distinct()
        return lines.map { l ->
            if ("== [" in l) clean(l) else if (TESLA.containsMatchIn(l)) TESLA.replace(l) { m -> m.groupValues[1] + m.groupValues[2].map { if (it.isHex()) '*' else it }.joinToString("") } else if (l.length < 50 || "<< " !in l) l
            else KLINE.replace(tails.fold(l, ::hideHex)) { m -> var n = if (m.groupValues[2] == "4") 4 else 0; m.groupValues[1] + m.groupValues[3].map { c -> if (c.isHex() && n-- <= 0) '*' else c }.joinToString("") }
        }
    }

    /** 도구 결과처럼 겹겹이 든 자료의 글도 모두 */
    fun clean(v: Any?): Any? = when (v) { is String -> clean(v); is Map<*, *> -> v.entries.associate { (k, x) -> k.toString() to clean(x) }; is List<*> -> v.map { clean(it) }; else -> v }

    fun clean(t: Turn): Turn = when (t) {
        is Turn.User -> Turn.User(clean(t.text), t.image)
        is Turn.Assistant -> Turn.Assistant(clean(t.text), t.calls.map { c -> c.copy(args = c.args.mapValues { clean(it.value) }) })
        is Turn.ToolResults -> Turn.ToolResults(t.results.map { (c, out, bad) -> Triple(c, clean(out), bad) })
    }

    private class Known(val of: List<String>, val vins: List<String>, val plates: List<Regex>)
    @Volatile private var made = Known(emptyList(), emptyList(), emptyList())
    private fun known(): Known {
        val now = book().map { it.replace(" ", "") }.filter { it.length >= 7 }.distinct(); made.let { if (it.of == now) return it }
        val (plates, vins) = now.partition { x -> x.length != 17 || x.any { it in '가'..'힣' } }
        val re = plates.map { x -> Regex("(?<![0-9])" + x.map { Regex.escape(it.toString()) }.joinToString("\\s?") + "(?![0-9])", RegexOption.IGNORE_CASE) }
        return Known(now, vins.map { it.uppercase() }, re).also { made = it }
    }
    private fun looksVin(v: String) = v.take(11).let { h -> h.count { it.isLetter() } >= 2 && h.any { it.isDigit() } }

    // ── 통신에 16진수로 실린 차대번호 ──

    /** K라인은 차대번호를 네 글자씩 다섯 번에 나눠 줘요. 네 번째의 뒤 두 글자와 다섯 번째는 누구 차든 가려요 */
    private val KLINE = Regex("(49 ?02 ?0([45]) ?)((?:[0-9A-F]{2} ?){4})", RegexOption.IGNORE_CASE)
    /** 테슬라는 차대번호를 세 줄로 나눠 통신선에 늘 내보내요. 누구 차든 뒤쪽 줄은 통째로 가려요 */
    private val TESLA = Regex("(?<![0-9A-F])(405 ?12|508 ?0[12])((?: ?(?:00|3[0-9]|4[1-9A-F]|5[0-9A])){7})(?![0-9A-F])", RegexOption.IGNORE_CASE)
    /** 통신 틀에서 자료가 시작하는 자리(16진수 글자 수): 줄 번호만, 순번만, 11비트 주소, K라인, 29비트 주소, 주소까지 붙은 K라인 */
    private val HEADS = intArrayOf(1, 2, 5, 6, 10, 12)
    private fun Char.isHex() = this in '0'..'9' || this in 'A'..'F' || this in 'a'..'f'
    private fun tail(vin: String) = vin.takeLast(6).uppercase().map { "%02X".format(it.code) }.joinToString("")

    /** 뒤 6글자가 이어져 있거나, 통신 틀(|)이 바뀌며 한 번 끊겨 있으면 별표로. 길어도 한 번만 훑어요 */
    private fun hideHex(s: String, tail: String): String {
        if (s.length < 12) return s
        val at = mutableListOf<List<Int>>(); var cell = mutableListOf<Int>()
        s.forEachIndexed { i, c -> if (c.isHex()) cell += i else if (c == '|' || c == '\n') { at += cell; cell = mutableListOf() } }; at += cell
        val say = at.map { f -> String(CharArray(f.size) { s[f[it]].uppercaseChar() }) }; var out: CharArray? = null
        fun star(f: Int, from: Int, n: Int) { val o = out ?: s.toCharArray().also { out = it }; for (i in from until from + n) o[at[f][i]] = '*' }
        say.forEachIndexed { f, d ->
            var i = d.indexOf(tail); while (i >= 0) { star(f, i, 12); i = d.indexOf(tail, i + 12) }
            // 앞 토막은 틀의 끝(검사 값이 하나 붙기도 해요), 뒤 토막은 다음 틀에서 자료가 시작하는 자리. 듣기 기록은 앞의 세 틀만 남아서 뒤 토막이 없기도 해요
            for (k in 2..10 step 2) for (end in intArrayOf(d.length, d.length - 2)) if (end >= k && d.startsWith(tail.take(k), end - k)) {
                val next = (f + 1 until minOf(say.size, f + 8)).firstNotNullOfOrNull { g -> HEADS.firstOrNull { say[g].startsWith(tail.drop(k), it) }?.let { g to it } }
                if (next != null || k >= 6) star(f, end - k, k); next?.let { (g, h) -> star(g, h, 12 - k) }
            }
        }
        return out?.let { String(it) } ?: s
    }
}
