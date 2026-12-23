package dev.semanti.scan.core.obd

import dev.semanti.scan.core.data.HkDtc
import dev.semanti.scan.core.data.MakerDtc
import dev.semanti.scan.core.data.ObdEx
import dev.semanti.scan.core.vehicle.Brand

/** 고장코드 찾기: 코드 앞자리("P03")나 말("촉매", "캠축")로. 연결 없이 앱 안 자료에서만 찾아요 */
object DtcSearch {
    data class Hit(val code: String, val title: String)
    private val CODE = Regex("[PCBU][0-9A-F]{0,6}")
    /** 코드 → 우리말 제목(처음 한 번 만드는 데 몇 초 걸릴 수 있어 화면 밖 스레드에서 부르세요) */
    private val index: Map<String, String> by lazy {
        val m = java.util.TreeMap<String, String>()
        ObdEx.codes().forEach { c -> ObdEx.get(c)?.title?.takeIf { it.isNotBlank() }?.let { m[c] = DtcKo.translate(it) } }
        m += DtcText.exact(); m
    }
    val size get() = index.size

    fun find(q: String, brand: Brand? = null, limit: Int = 60): List<Hit> {
        val t = q.trim(); if (t.isEmpty()) return emptyList()
        // 상용차 코드: "SPN 3251", "3251", "SPN" 이라고 적으면 그쪽에서
        if (t.startsWith("SPN", true) || t.all { it.isDigit() } && t.length >= 2) return dev.semanti.scan.core.j1939.SpnText.search(t.replace(Regex("^SPN\\s*", RegexOption.IGNORE_CASE), ""), limit).map { Hit(it.first, it.second) }
        val maker = HkDtc.codes(brand).ifEmpty { MakerDtc.codes(brand) }; val up = t.uppercase().replace(" ", "")
        if (CODE.matches(up)) {
            val all = java.util.TreeMap(index); maker.forEach { (k, v) -> all.putIfAbsent(k, v) }
            return all.tailMap(up, true).entries.asSequence().takeWhile { it.key.startsWith(up.take(5)) }.take(limit).map { Hit(it.key, it.value) }.toList()
        }
        val words = t.lowercase().split(' ').filter { it.isNotBlank() }
        return (maker.entries.asSequence() + index.entries.asSequence()).filter { e -> val h = e.value.lowercase(); words.all { it in h } }.distinctBy { it.key }.take(limit * 4).map { Hit(it.key, it.value) }
            .sortedWith(compareBy({ if (it.code in DtcText.exact()) 0 else 1 }, { it.code })).take(limit).toList()
    }
}
