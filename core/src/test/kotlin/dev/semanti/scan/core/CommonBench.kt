package dev.semanti.scan.core

import dev.semanti.scan.core.data.MakerDtc
import dev.semanti.scan.core.data.ObdEx
import dev.semanti.scan.core.diag.Common
import dev.semanti.scan.core.diag.Kb
import dev.semanti.scan.core.obd.DtcText
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.vehicle.Brand
import kotlin.random.Random

/**
 * 공개 사전의 원인 문장을 우리 원인으로 바꾸는 표와, 다른 제조사 코드를 이름으로 잇는 표 살펴보기. 개발용
 * 인자: 없음(요약) · show [개수] [씨앗] · miss [개수] [씨앗] · fam · maker [개수] [씨앗] [제조사]
 */
object CommonBench {
    @JvmStatic fun main(a: Array<String>) {
        val kb = Kb.default; val n = a.getOrNull(1)?.toInt() ?: 60; val seed = a.getOrNull(2)?.toInt() ?: 1
        fun has(c: String) = EngineKind.entries.any { kb.familiesOf(c, it).isNotEmpty() }
        if (a.firstOrNull() == "maker") {
            val only = a.getOrNull(3)?.let { Brand.valueOf(it) }
            val xs = (if (only != null) listOf(only) else listOf(Brand.TOYOTA, Brand.HONDA, Brand.NISSAN, Brand.FORD, Brand.CHEVROLET, Brand.VOLKSWAGEN, Brand.AUDI, Brand.BMW, Brand.MERCEDES, Brand.JEEP, Brand.CHRYSLER, Brand.MAZDA, Brand.SUBARU, Brand.MITSUBISHI, Brand.JAGUAR, Brand.LEXUS))
                .flatMap { b -> MakerDtc.codes(b).keys.filter { MakerDtc.own(it) }.map { b to it } }
            var hit = 0; val out = xs.shuffled(Random(seed)).map { (b, c) -> DtcText.brand = { b }; val f = kb.familiesOf(c, EngineKind.UNKNOWN); if (f.isNotEmpty()) hit++; "${b.name} $c ${MakerDtc.get(c, b)?.title?.take(80)} → ${f.joinToString { it.id + " " + it.title }}" }
            println(out.take(n).joinToString("\n")); println("제조사 전용 코드 ${xs.size} 가운데 이름으로 찾은 것 $hit"); DtcText.brand = null; return
        }
        val xs = ObdEx.codes().sorted().filter { !has(it) }.flatMap { c -> val i = ObdEx.get(c)!!; i.causes.map { Triple(c, i.title, it) } }
        val r = xs.map { it to Common.causeOf(it.third.second, it.second) }
        when (a.firstOrNull()) {
            // 고장 묶음마다: 공개 사전이 그 묶음 코드들에 자주 적은 원인 가운데 우리 지식에 없는 것
            "fam" -> kb.families.filter { !it.symptom }.forEach { f -> val cs = ObdEx.codes().filter { f.hits(it) }; if (cs.isNotEmpty()) {
                val m = HashMap<String, Double>(); cs.forEach { c -> val w = Common.causes(c); val z = w.values.sum(); w.forEach { (k, x) -> m[k] = (m[k] ?: 0.0) + x / z / cs.size } }
                val mine = f.causes.values.sum(); val miss = m.filter { (k, x) -> x >= 0.07 && k !in f.causes }.entries.sortedByDescending { it.value }
                if (miss.isNotEmpty()) println("${f.id} ${f.title} (${cs.size}) 빠진 것: " + miss.joinToString { "${it.key} %.0f%%".format(it.value * 100) } + " | 있는 것: " + f.causes.entries.joinToString { "${it.key} %.0f/%.0f".format(it.value / mine * 100, (m[it.key] ?: 0.0) * 100) }) } }
            "show" -> r.shuffled(Random(seed)).take(n).forEach { (x, k) -> println("${(k ?: "?").padEnd(9)} ${x.first} [${x.second.take(44)}] ${x.third.first}: ${x.third.second.take(110)}") }
            "miss" -> r.filter { it.second == null }.shuffled(Random(seed)).take(n).forEach { (x, _) -> println("${x.first} [${x.second.take(50)}] ${x.third.second.take(120)}") }
            else -> { println("표준 코드 ${ObdEx.size} · 고장 묶음 있음 ${ObdEx.codes().count { has(it) }} · 원인 문장 ${xs.size} · 못 바꾼 문장 %.1f%%".format(r.count { it.second == null } * 100.0 / r.size))
                println("원인이 둘 이상 나오는 코드 ${ObdEx.codes().filter { !has(it) }.count { Common.causes(it).size >= 2 }} / ${ObdEx.codes().count { !has(it) }}")
                println(r.groupingBy { it.second ?: "?" }.eachCount().entries.sortedByDescending { it.value }.joinToString(" ") { "${it.key}:${it.value}" }) }
        }
    }
}
