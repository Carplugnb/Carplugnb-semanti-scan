package dev.semanti.scan.core.diag

import dev.semanti.scan.core.obd.Jargon

/**
 * 이미 바꾼 부품. 다른 데서 부품을 한두 개 갈고 온 차가 많아요. 새것으로 바꿔도 그대로면 그 부품은 뒤로 미루고 배선과 제어기를 앞으로 당겨요.
 * 새 부품이 불량이거나 맞지 않는 것일 수도 있어서 아예 지우지는 않아요.
 */
object Replaced {
    /** 확인 시험처럼 답으로 남겨요: "swap:coil" · "swap:_sensor@cam" */
    const val ID = "swap:"
    const val SAME = "same"; const val FIXED = "fixed"
    private const val LESS = -2.6

    fun test(id: String, kb: Kb): DiagTest? {
        val key = id.removePrefix(ID); val c = kb.causes[key.substringBefore('@')] ?: return null; if (c.id == "follow") return null
        val target = kb.byId[key.substringAfter('@', "")]?.target ?: "부품"
        return DiagTest(id, topic(c.name.replace("{t}", target)) + " 이미 바꾸거나 고쳐 봤어요", 1, emptySet(), FuelCond.ALL, "", listOf(Outcome(SAME, "그래도 그대로예요", mapOf(key to LESS) + next(c)), Outcome(FIXED, "그래서 고쳐졌어요", mapOf(key to 4.2))))
    }
    private val FAULT = setOf("불량", "고장", "고착", "약함", "부족", "이상", "열화", "파손", "손상", "막힘", "마모", "오염", "열림", "닫힘", "마모·오염", "오염·불량", "노화·불량", "영점·불량", "막힘·분사")
    /** 고장 이름에서 부품 이름만: "점화코일 불량" → "점화코일", "퍼지 밸브(PCSV) 열림 고착" → "퍼지 밸브" */
    fun part(name: String): String { val w = name.replace(Regex("\\([^)]*\\)"), "").trim().split(' ').filter { it.isNotBlank() }.toMutableList(); while (w.size > 1 && w.last() in FAULT) w.removeAt(w.size - 1); return w.joinToString(" ") }
    private fun topic(name: String) = Advisor.josa(part(name), "은", "는")
    /** 근거 줄에 쓰는 말 */
    fun say(t: DiagTest, o: Outcome): String = t.title.substringBefore(" 이미 ") + if (o.key == FIXED) " 바꾸거나 고치니 없어졌어요" else " 바꾸거나 고쳐도 그대로였어요"
    /** 부품이 아니라면 그다음에 볼 곳 */
    private fun next(c: Cause): Map<String, Double> = when (c.id) {
        "coil", "plug" -> mapOf("coilw" to 0.5, "inj" to 0.4, "comp" to 0.3); "inj" -> mapOf("injw" to 0.5, "comp" to 0.4); "wss" -> mapOf("wring" to 0.5, "_wire" to 0.5, "absecu" to 0.4)
        else -> if (c.kind == "센서" || c.kind == "부품") mapOf("_wire" to 0.5, "_ecu" to 0.4, "_power" to 0.3) else emptyMap()
    }

    private val VERB = Regex("갈았|갈아도|갈아\\s?봤|바꿨|바꿔도|바꿔\\s?봤|교환했|교환해도|교환\\s?후|교환하고도|교체했|교체해도|교체\\s?후|교체하고도|새것으로|새\\s?거로|새\\s?걸로|신품으로")
    private val STILL = Regex("그대로|계속|여전|안 없어|안 사라|또 떠|다시 떠|또 뜨|다시 뜨|똑같|마찬가지|소용\\s?없|해결이? 안|안 고쳐|안 나아|재발")
    private val SPLIT = Regex("이랑|랑 |하고 |하구 |[과와] |,|·|/| 및 | 다 |그리고|까지|도 |[을를] ")
    /** 손님 말에서 "퍼지 밸브랑 코일 갈았는데 그대로예요" 처럼 이미 바꾼 부품 찾기. [keys] 는 지금 의심하는 원인들 */
    fun from(note: String, keys: Collection<String>, kb: Kb = Kb.default): List<String> {
        if (note.isBlank()) return emptyList(); val t = Jargon.hear(note); val among = keys.filter { !it.startsWith("_") }.toSet()
        return VERB.findAll(t).filter { m -> STILL.containsMatchIn(t.substring(m.range.last + 1).take(34)) }.flatMap { m ->
            t.substring(0, m.range.first).split('.', '\n', '?', '!').last().takeLast(48).split(SPLIT).map { it.trim() }.filter { it.length >= 2 }.mapNotNull { Learned.identify(it, kb, among) } }.distinct().toList()
    }
    fun evidence(note: String, keys: Collection<String>, kb: Kb): Ev? { val l = from(note, keys, kb); if (l.isEmpty()) return null
        return Ev("손님 말: 이미 바꾼 부품이에요(${l.joinToString { part(kb.causes.getValue(it).name) }}) — 그래도 남았으니 다른 곳을 먼저 봐요", l.fold(emptyMap<String, Double>()) { m, id -> m + next(kb.causes.getValue(id)).filterKeys { it !in l } } + l.associateWith { LESS + 0.2 }) }
}
