package dev.semanti.scan.core

import dev.semanti.scan.core.diag.Kb
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.obd.DtcText
import dev.semanti.scan.core.obd.EngineKind
import java.io.File

/** 자주 나오는 고장코드 가운데 진단 지식이 못 다루는 것 찾기. 인자: 코드 빈도 파일([["P0300",496],…]). 개발용 */
object CoverBench {
    @JvmStatic fun main(a: Array<String>) {
        val fr = Json.parse(File(a[0]).readText()).arr().map { it.arr() }.map { it[0].toString() to (it[1] as Number).toInt() }.filter { (c, _) -> a.getOrNull(1)?.let { c.startsWith(it) } ?: true }
        val kb = Kb.default; fun has(c: String) = EngineKind.entries.any { kb.familiesOf(c, it).isNotEmpty() }
        val all = fr.sumOf { it.second }; val (ok, no) = fr.partition { has(it.first) }
        println("코드 종류 ${fr.size} 가운데 ${ok.size} · 나온 횟수로는 %.1f%%".format(ok.sumOf { it.second } * 100.0 / all))
        println(no.take(a.getOrNull(2)?.toInt() ?: 120).joinToString("\n") { (c, n) -> "$c $n ${if (DtcText.unsure(c)) "(제조사)" else DtcText.describe(c).take(70)}" })
    }
}
