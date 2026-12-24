package dev.semanti.scan.core

import dev.semanti.scan.core.diag.CodeFact
import dev.semanti.scan.core.diag.DiagSession
import dev.semanti.scan.core.diag.Facts
import dev.semanti.scan.core.obd.DtcText
import dev.semanti.scan.core.obd.EngineGuess
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.vehicle.Brand

/** 제조사가 원인을 밝힌 기술회보 사례(bulletin_cases.tsv)로 보는 시험: 고장코드만 보고 진짜 원인을 몇 번째로 짚나. 0 은 후보에도 없음 */
object BulletinBench {
    data class Case(val name: String, val brand: Brand, val kind: EngineKind, val codes: List<String>, val truth: Set<String>, val story: String, val doc: String)
    private fun read(file: String): List<Case> = BulletinBench::class.java.getResourceAsStream(file)!!.bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { l -> val c = l.split('\t')
        Case(c[0], Brand.valueOf(c[1]), when (c[2]) { "D" -> EngineKind.DIESEL; "H" -> EngineKind.HYBRID; "E" -> EngineKind.EV; else -> EngineKind.GASOLINE }, c[3].split(','), c[4].split('|').toSet(), c[5], c[6]) }
    val sets: List<List<Case>> by lazy { listOf(read("/bulletin_cases.tsv"), read("/bulletin_cases2.tsv")) }
    fun session(c: Case): DiagSession { DtcText.brand = { c.brand }; return DiagSession(Facts(c.name, EngineGuess(c.kind, "사례"), null, null, c.codes.map { CodeFact(it, it, "확정", if (it[0] == 'C') "7D1" else "7E0", if (it[0] == 'C') "ABS · ESC" else "엔진 ECM", DtcText.describe(it)) }, answered = setOf("7E0", "7E1", "7D1"))) }
    fun rank(c: Case): Int = try { session(c).all().map { v -> v.candidates.indexOfFirst { k -> k.key in c.truth || k.id in c.truth || c.truth.any { t -> t.endsWith("@*") && k.key.startsWith(t.dropLast(1)) } } + 1 }.filter { it > 0 }.minOrNull() ?: 0 } finally { DtcText.brand = null }
    fun report(r: List<Int>) = "기술회보 ${r.size}건 · 1순위 %.0f%% · 3순위 안 %.0f%% · 5순위 안 %.0f%% · 후보에 없음 %.0f%%".format(r.count { it == 1 } * 100.0 / r.size, r.count { it in 1..3 } * 100.0 / r.size, r.count { it in 1..5 } * 100.0 / r.size, r.count { it == 0 } * 100.0 / r.size)
    /** 인자: 묶음 번호(1·2, 없으면 모두) [이름] */
    @JvmStatic fun main(a: Array<String>) = (a.getOrNull(0)?.toIntOrNull()?.let { listOf(sets[it - 1]) } ?: sets).forEach { set ->
        val r = set.filter { a.size < 2 || a[1] in it.name }.map { it to rank(it) }
        r.forEach { (c, n) -> if (n !in 1..3 || a.size > 1) println("${n.toString().padStart(2)} ${c.name.padEnd(14)} ${c.codes.joinToString(",").take(40)} → ${c.truth.joinToString("|")} | ${c.story} || " + session(c).all().also { DtcText.brand = null }.joinToString(" / ") { v -> v.candidates.take(5).joinToString { "${it.key} ${it.pct}" } }.take(260)) }
        println(report(r.map { it.second }))
    }
}
