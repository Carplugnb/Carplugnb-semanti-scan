package dev.semanti.scan.core.vehicle

/**
 * 세계 차종 목록(제조사 97곳, 2천여 차종). [Catalog] 의 정밀 목록에는 국내에서 많이 보는 차의 엔진까지 있고, 여기에는 그 밖의 차종 이름과 세대가 있어요.
 * 엔진은 나라마다 달라서 적지 않았어요. 고를 때 연료만 정하면 돼요 — 통신은 제조사와 차대번호, 제어기 찾기로 해요.
 *
 * 자료: 세대와 연식의 일부는 OBDb(github.com/OBDb, CC BY-SA 4.0)의 차종별 generations.yaml 을 줄여 옮긴 것이고, 나머지는 이 프로젝트에서 정리했어요.
 * 그래서 resources/vehicles_world.tsv 는 코드와 달리 CC BY-SA 4.0 이에요.
 */
object WorldCatalog {
    /**
     * @param english 영어 이름(여러 개일 수 있어요: 엘란트라·아반떼). 찾기와 차대번호 자료의 이름을 맞추는 데 써요
     * @param repos 확장 센서 정의(OBDb 저장소). 열쇠가 비면 그 차의 기본, HEV·PHEV·EV 는 그 갈래 전용
     * @param gens 정밀 목록에 없는 세대만
     */
    class Car(val brand: Brand, val name: String, val english: List<String>, val repos: Map<String, String>, val electric: Boolean, val gens: List<Generation>)

    private val EV = listOf(Engine("전기", "전기", null, null))
    private fun row(line: String): Car? {
        val c = line.split('\t'); if (c.size < 6) return null
        val b = runCatching { Brand.valueOf(c[0]) }.getOrNull() ?: return null; val ev = c[4] == "E"
        return Car(b, c[1], c[2].split(", ").filter { it.isNotBlank() }, c[3].split(',').filter { it.isNotBlank() }.associate { if ('=' in it) it.substringBefore('=') to it.substringAfter('=') else "" to it }, ev,
            c[5].split('|').filter { it.isNotBlank() }.map { g -> val y = g.substringAfterLast(':'); Generation(b, c[1], g.substringBeforeLast(':'), y.substringBefore('-').toInt(), y.substringAfter('-').toIntOrNull(), if (ev) EV else emptyList()) })
    }
    val ALL: List<Car> by lazy {
        WorldCatalog::class.java.getResourceAsStream("/vehicles_world.tsv")?.bufferedReader(Charsets.UTF_8)?.useLines { ls -> ls.filter { it.isNotBlank() && !it.startsWith("#") }.mapNotNull { row(it) }.toList() } ?: emptyList()
    }
    private val byBrand: Map<Brand, Map<String, Car>> by lazy { ALL.groupBy { it.brand }.mapValues { (_, l) -> l.associateBy { it.name } } }

    fun cars(b: Brand): Collection<Car> = byBrand[b]?.values.orEmpty()
    fun find(b: Brand, name: String): Car? = byBrand[b]?.get(name)
    /** 목록에서 한글 이름 옆에 작게 적을 영어 이름. 한글 이름만으로 알아볼 수 있으면 빈칸 */
    fun english(b: Brand, name: String): String = find(b, name)?.english?.firstOrNull()?.takeIf { it != name }.orEmpty()

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    /** 영어 이름(미국 차대번호 자료 등)을 목록의 이름으로. "F-150", "F150", "f 150" 을 같은 것으로 봐요 */
    fun byEnglish(b: Brand, en: String): String? { val n = norm(en); return if (n.isEmpty()) null else cars(b).firstOrNull { c -> norm(c.name) == n || c.english.any { norm(it) == n } }?.name }
    private class Key(val brand: Brand, val name: String, val keys: List<String>)
    private val index: List<Key> by lazy { Brand.entries.flatMap { b -> Catalog.models(b).map { m -> Key(b, m, (listOf(m) + find(b, m)?.english.orEmpty()).map { norm(it) }.distinct()) } } }
    /**
     * 제조사를 몰라도 차종 이름으로 찾기: 이름이 그 말로 시작하는 것부터. "기아 쏘렌토"처럼 제조사를 붙여 쳐도 되고, 제조사만 치면 그 제조사의 차를 모두 보여 줘요.
     * @param first 이미 고른 제조사(그 차들을 앞에)
     */
    fun search(q: String, limit: Int = 40, first: Brand? = null): List<Pair<Brand, String>> {
        val n = norm(q); if (n.length < 2 && n.none { it in '가'..'힣' }) return emptyList()
        fun hits(n: String, among: List<Brand>?) = index.filter { among == null || it.brand in among }.mapNotNull { k -> if (k.keys.any { it.startsWith(n) }) 0 to k else if (k.keys.any { n in it }) 1 to k else null }
            .sortedWith(compareBy({ it.first }, { it.second.brand != first })).map { it.second }
        val words = q.trim().split(Regex("\\s+"))
        val named = (words.size - 1 downTo 1).firstNotNullOfOrNull { i -> val b = Brand.named(words.take(i).joinToString("")); val rest = norm(words.drop(i).joinToString("")); if (b.isEmpty() || rest.isEmpty()) null else hits(rest, b).ifEmpty { null } }.orEmpty()
        val whole = Brand.named(n).singleOrNull()?.let { b -> index.filter { it.brand == b } }.orEmpty()
        return ((hits(n, null) + named).take(limit) + whole).distinct().map { it.brand to it.name }
    }

    /** 차종 찾기: 한글·영어 모두, 띄어쓰기와 줄표는 무시 */
    fun matches(b: Brand, name: String, q: String): Boolean = norm(q).let { n -> n.isEmpty() || n in norm(name) || find(b, name)?.english?.any { n in norm(it) } == true }
}
