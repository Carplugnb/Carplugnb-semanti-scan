package dev.semanti.scan.core.obd

/**
 * 고장코드 영문 제목(OBDex 등)을 한국어로 바꾸는 용어집 번역. 정비 용어 사전(dtc_ko_terms.tsv)에서 가장 긴 구절부터 맞춰
 * 낱말 순서는 그대로 두고 바꿔요(영어 고장코드 제목은 "부품 + 상태" 순이라 한국어 어순과 거의 같아요).
 * 모르는 낱말은 영어 그대로 남겨요. 표준 코드 9천여 개 중 99% 이상이 끝까지 한국어로 바뀌어요.
 */
object DtcKo {
    private val terms: Map<List<String>, String> by lazy {
        runCatching {
            (DtcKo::class.java.getResourceAsStream("/dtc_ko_terms.tsv") ?: return@runCatching emptyMap())
                .bufferedReader(Charsets.UTF_8).readLines().mapNotNull { l ->
                    val i = l.indexOf('\t'); if (i <= 0) null else l.substring(0, i).lowercase().split(' ').filter { it.isNotBlank() } to l.substring(i + 1)
                }.toMap()
        }.getOrElse { emptyMap() }
    }
    private val maxN by lazy { terms.keys.maxOfOrNull { it.size } ?: 1 }
    private val TOKEN = Regex("""\(|\)|[,?:]|'[^']*'|[^\s(),?:]+""")

    // 고장코드 표가 그려질 때마다 불려서, 규칙은 한 번만 만들어 둬요
    private val LOST = Regex("^Lost Communication With (.+)$"); private val INVALID = Regex("^Invalid Data Received From (.+)$")
    private val SOFT = Regex("^Software Incompatibility With (.+)$"); private val REPLACE = Regex("^Replace (.+)$")
    private val GAP = Regex(" ([,?:])"); private val SPACES = Regex("\\s+")

    fun translate(title: String): String {
        val t = title.trim()
        LOST.find(t)?.let { return translate(it.groupValues[1]) + " 통신 끊김" }
        INVALID.find(t)?.let { return translate(it.groupValues[1]) + "에서 잘못된 데이터 받음" }
        SOFT.find(t)?.let { return translate(it.groupValues[1]) + " 소프트웨어 호환 안 됨" }
        REPLACE.find(t)?.let { return translate(it.groupValues[1]) + " 교체 필요" }
        val w = TOKEN.findAll(t).map { it.value }.toList()
        val out = ArrayList<String>(); var i = 0
        while (i < w.size) {
            var hit: Pair<Int, String>? = null
            for (n in minOf(maxN, w.size - i) downTo 1) {
                terms[w.subList(i, i + n).map { it.lowercase() }]?.let { hit = n to it }
                if (hit != null) break
            }
            val h = hit
            when {
                h != null -> { if (h.second != "-") out += h.second; i += h.first }
                '/' in w[i] && w[i].length > 3 && w[i].any { it.isLowerCase() } -> { out += w[i].split('/').filter { it.isNotEmpty() }.joinToString("·") { translate(it) }; i++ }
                else -> { out += w[i]; i++ }
            }
        }
        return out.joinToString(" ").replace("( ", "(").replace(" )", ")").replace(GAP, "$1").replace(SPACES, " ").trim()
    }
}
