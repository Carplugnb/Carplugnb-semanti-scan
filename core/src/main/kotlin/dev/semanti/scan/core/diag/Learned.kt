package dev.semanti.scan.core.diag

import dev.semanti.scan.core.community.RepairCase
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.Jargon

/** 전에 고친 차 한 대: 그때의 고장 묶음과 진짜 원인. 같은 차종이면 더 믿어요 */
data class Past(val cause: String, val families: Set<String>, val sameModel: Boolean, val verified: Boolean) {
    val weight get() = (if (sameModel) 1.0 else 0.4) * (if (verified) 1.25 else 1.0)
}

/**
 * 내 정비 기록에서 배우기. '정비 기록'에 적은 진짜 원인을 앱이 아는 원인과 맞춰 두었다가, 같은 코드가 뜬 차를 볼 때 근거로 써요.
 * 기기 안의 기록만 쓰고 밖으로 보내지 않아요.
 */
object Learned {
    private val SKIP = setOf("불량", "교체", "교환", "수리", "청소", "세척", "고장", "이상", "문제", "부품", "신품", "재생", "작업", "정상", "확인", "조치", "완료", "점검", "마모", "막힘", "오염", "고착", "누설", "손상", "열화", "부족", "약함", "과다", "노화")
    /** "3번 점화코일 교체" → 점화코일. 이름의 낱말이 가장 많이 겹치는 원인 하나. 애매하면 null */
    fun identify(text: String, kb: Kb = Kb.default, among: Set<String>? = null): String? {
        val t = Jargon.hear(text).lowercase(); if (t.isBlank()) return null
        val flat = t.replace(" ", "")
        fun words(s: String) = s.lowercase().split(' ', '·', '(', ')', ',', '/').map { it.trim() }.filter { it.length >= 2 && it !in SKIP }
        val scored = kb.causes.values.filter { !it.scoped && it.id != "follow" && (among == null || it.id in among) }.map { c ->
            val name = c.name.substringBefore('('); val main = words(name); val more = words(c.name.substringAfter('(', ""))
            // 이름이나 괄호 속 다른 이름(MAF·OCV·EGR) 가운데 하나만 맞아도 돼요
            val a = main.filter { it in flat }.sumOf { it.length * it.length } - main.count { it !in flat } * 2; val b = more.filter { it in flat }.sumOf { it.length * it.length }
            c.id to maxOf(a, b) + minOf(a, b).coerceAtLeast(0) / 2
        }.filter { it.second >= 4 }.sortedByDescending { it.second }.ifEmpty {
            // "코일"·"플러그" 처럼 줄여 부른 이름: 원인 이름의 끝이 그 말로 끝나는 것
            val short = words(t).map { it.trimEnd('을', '를', '은', '는', '도', '만') }.filter { it.length >= 2 && it !in SKIP && it != "센서" && it != "밸브" }
            kb.causes.values.filter { !it.scoped && (among == null || it.id in among) }.map { c -> val main = words(c.name.substringBefore('(')); c.id to (short.sumOf { w -> if (main.any { it.endsWith(w) || it.startsWith(w) }) w.length * w.length else 0 }).let { if (it == 0) 0 else it * 2 - main.size } }.filter { it.second > 0 }.sortedByDescending { it.second }
        }
        val a = scored.firstOrNull() ?: return null
        return a.first.takeIf { scored.size == 1 || a.second > scored[1].second }
    }

    fun from(cases: List<RepairCase>, kb: Kb = Kb.default, brand: String = "", model: String = "", vin11: String = "", kind: EngineKind = EngineKind.UNKNOWN): List<Past> = cases.mapNotNull { c ->
        val fams = c.codes.flatMap { kb.familiesOf(it.substringBefore(' '), kind) }.ifEmpty { listOfNotNull(Router.symptomOf(c.symptoms)) }.toSet()
        if (fams.isEmpty()) return@mapNotNull null
        val among = fams.flatMap { it.causes.keys }.filter { !it.startsWith("_") }.toSet()
        // 적은 원인이 먼저, 비어 있으면 간 부품. 그 고장에서 있을 수 있는 원인 가운데서만 찾아요
        val cause = c.cause.takeIf { it.isNotBlank() && it in among } ?: identify(c.rootCause, kb, among) ?: identify(c.parts, kb, among) ?: return@mapNotNull null
        val same = c.model.isNotBlank() && model.isNotBlank() && (model.contains(c.model, true) || c.model.contains(model, true)) || vin11.length >= 8 && c.vin11.take(8) == vin11.take(8)
        Past(cause, fams.map { it.id }.toSet(), same, c.verified)
    }

    /** 이 문제에 쓸 근거. 처음 의심이 작은 원인일수록 한 번의 경험이 크게 작용해요(여섯 대쯤 본 것과 같은 무게로 섞음) */
    fun evidence(past: List<Past>, p: Problem, prior: Map<String, Double>): List<Ev> {
        val ids = p.families.map { it.id }.toSet(); val rel = past.filter { it.families.any { f -> f in ids } && it.cause in prior }; if (rel.isEmpty()) return emptyList()
        val sum = prior.values.sum().coerceAtLeast(1e-6)
        return rel.groupBy { it.cause }.entries.sortedByDescending { it.value.sumOf { x -> x.weight } }.take(3).map { (c, l) ->
            val q = prior.getValue(c) / sum; val k = l.sumOf { it.weight }; val same = l.count { it.sameModel }
            Ev("내 정비 기록: 같은 고장을 고친 ${rel.size}대 가운데 ${l.size}대가 이 원인이었어요" + (if (same > 0) "(같은 차종 ${same}대)" else ""), mapOf(c to kotlin.math.ln(1 + k / (6 * q)).coerceAtMost(2.0)))
        }
    }
}
