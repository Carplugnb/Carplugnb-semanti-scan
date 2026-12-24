package dev.semanti.scan.core.diag

import dev.semanti.scan.core.heavy.Volts
import dev.semanti.scan.core.obd.EngineKind
import kotlin.math.abs
import kotlin.math.sqrt

/** AI 진단을 한 번 할 때 남겨 두는 그 차의 데워진 공회전 값 */
data class Shot(val at: Long, /** 이 차 하나를 가리키는 이름표(차대번호, 없으면 차량 기록 번호) */ val car: String, /** 같은 차종·엔진끼리 같은 이름표 */ val group: String,
                /** 고장도 벗어난 값도 없던 때의 값인지. 이런 값만 '평소'로 써요 */ val clean: Boolean, val km: Int?, val values: Map<String, Double>) {
    fun toMap(): Map<String, Any?> = linkedMapOf("at" to at, "car" to car, "group" to group, "clean" to clean, "km" to km, "values" to values)
    companion object {
        @Suppress("UNCHECKED_CAST")
        fun of(m: Map<String, Any?>): Shot? = runCatching { Shot((m["at"] as Number).toLong(), m["car"].toString(), m["group"].toString(), m["clean"] == true, (m["km"] as? Number)?.toInt(), (m["values"] as Map<String, Any?>).mapValues { (it.value as Number).toDouble() }) }.getOrNull()
    }
}

/** 평소와 달라진 값 하나. [mine] 이면 이 차의 지난 값과, 아니면 같은 차종의 다른 차들과 견준 것 */
data class Shift(val key: String, val label: String, val now: Double, val usual: Double, val unit: String, val mine: Boolean, /** 견준 횟수(이 차) 또는 차 수(다른 차) */ val n: Int, /** 가장 오래된 기준이 며칠 전인지 */ val days: Int,
                 /** 기준 폭의 몇 배나 벌어졌는지 */ val far: Double, val weights: Map<String, Double>, /** 이 값에서 원인을 찾을 때의 고장 묶음 */ val family: String?, private val say: String) {
    val up get() = now > usual
    private fun f(v: Double) = if (unit == "V") "%.1f".format(v) else if (unit == "g/s") "%.1f".format(v) else if (unit == "%") (if (key == "trim") "%+.0f" else "%.0f").format(v) else "%.0f".format(v)
    val title get() = "${Advisor.josa(label, "이", "가")} ${if (mine) "평소보다" else "같은 차종보다"} $say"
    val detail get() = "지금 ${f(now)}$unit · " + (if (mine) "평소 ${f(usual)}$unit (${if (days < 2) "어제까지" else if (days < 14) "${days}일 전부터" else if (days < 60) "${days / 7}주 전부터" else "${days / 30}달 전부터"} ${n}번 잰 값)" else "다른 ${n}대 ${f(usual)}$unit")
    fun toMap() = linkedMapOf("item" to label, "now" to now, "usual" to usual, "unit" to unit, "comparedWith" to if (mine) "this car earlier" else "other cars of the same model", "count" to n, "days" to days)
}

/**
 * 평소 값과 견주기. 정상 범위는 여러 차를 다 담느라 넓어서, 범위 안이어도 늘 32kPa 이던 차가 41kPa 이면 무언가 달라진 거예요.
 * 이 차가 멀쩡할 때 잰 값이 있으면 그것과, 없으면 같은 차종·엔진의 다른 차와 견줘요. 정비사가 옆에 있는 멀쩡한 차와 비교하는 것과 같아요.
 */
object Usual {
    private class Item(val key: String, val label: String, val unit: String, /** 이만큼 넘게 다르면 다르다고 봐요 */ val abs: Double, val rel: Double, val up: Map<String, Double>, val down: Map<String, Double>, val famUp: String? = null, val famDown: String? = null,
                       /** 회전수가 비슷할 때만 견줄 수 있는 값인지 */ val atSameRpm: Boolean = true, /** 늘었을 때와 줄었을 때 하는 말 */ val say: Pair<String, String> = "높아요" to "낮아요")
    private fun w(vararg p: Pair<String, Double>) = mapOf(*p)

    private val SPARK = listOf(
        Item("trim", "연료 보정", "%", 7.0, 0.0, w("vleak" to 0.5, "maf" to 0.35, "lpump" to 0.3, "pcv" to 0.3, "ffilter" to 0.2), w("purge" to 0.45, "injleak" to 0.4, "maf" to 0.3, "railreg" to 0.25), "lean", "rich", false, "늘었어요" to "줄었어요"),
        Item("map", "흡기압", "kPa", 7.0, 0.16, w("vleak" to 0.4, "chain" to 0.45, "phaser" to 0.4, "egro" to 0.4, "comp" to 0.3, "exhang" to 0.2), w("maps" to 0.3), "map", "map"),
        Item("maf", "공기량", "g/s", 0.8, 0.28, w("maf" to 0.35), w("maf" to 0.7, "vleak" to 0.45), "maf", "maf", say = "많아요" to "적어요"),
        Item("timing", "점화 시기", "도", 7.0, 0.0, emptyMap(), w("ivcarbon" to 0.4, "chain" to 0.35, "knockreal" to 0.35, "phaser" to 0.25), say = "빨라요" to "늦어요"),
        Item("throttle", "스로틀 열림", "%", 3.0, 0.22, w("thr" to 0.9), w("vleak" to 0.4), say = "커요" to "작아요"),
        Item("rpm", "공회전 회전수", "rpm", 110.0, 0.0, w("vleak" to 0.5, "thr" to 0.4), w("thr" to 0.5), null, null, false),
        Item("frp", "연료 압력", "kPa", 700.0, 0.22, w("railreg" to 0.5, "railsens" to 0.3), w("hpump" to 0.6, "lpump" to 0.4, "railreg" to 0.3, "ffilter" to 0.25), "railhigh", "raillow"),
    )
    private val DIESEL = listOf(
        Item("maf", "공기량", "g/s", 1.5, 0.28, w("egrc" to 0.4, "maf" to 0.2), w("egro" to 0.55, "afilter" to 0.4, "boostleak" to 0.35, "maf" to 0.45), "maf", "maf", say = "많아요" to "적어요"),
        Item("rail", "레일 압력", "kPa", 4_000.0, 0.18, w("railreg" to 0.5, "railsens" to 0.4), w("retflow" to 0.5, "hpump" to 0.45, "ffilter" to 0.35, "railreg" to 0.35, "lpump" to 0.3), null, "raillowd"),
        Item("dpf_dp", "DPF 앞뒤 압력 차", "kPa", 1.5, 0.6, w("dpfclog" to 0.9, "dpfash" to 0.4), w("dpfs" to 0.3), "dpf", null, say = "커요" to "작아요"),
        Item("rpm", "공회전 회전수", "rpm", 110.0, 0.0, emptyMap(), emptyMap(), null, null, false),
    )
    private val VOLT = Item("volt", "충전 전압", "V", 0.6, 0.0, w("alt" to 0.4, "ibs" to 0.3), w("alt" to 0.6, "belt" to 0.35, "hvsupply" to 0.5, "ground" to 0.3), "overv", "volt", false)
    private fun items(k: EngineKind) = when { k == EngineKind.DIESEL -> DIESEL + VOLT; k.spark && k != EngineKind.HYBRID -> SPARK + VOLT; else -> emptyList() }

    /** 여기서 쓰는 원인과 고장 묶음의 이름(지식에 있는 이름인지 자체 검사가 봐요) */
    fun names(): Pair<Set<String>, Set<String>> = (SPARK + DIESEL + VOLT).let { l -> l.flatMap { it.up.keys + it.down.keys }.toSet() to l.flatMap { listOfNotNull(it.famUp, it.famDown) }.toSet() }
    /** 견줄 수 있는 때의 값인지: 데워진 채 서서 공회전하고 있을 때만 같은 조건이에요. DPF 를 태우는 중이면 값이 다 달라져요 */
    fun steady(f: Facts) = items(f.kind).isNotEmpty() && f.running && (f.coolant ?: 0.0) in 75.0..108.0 && (f.idle["speed"]?.max ?: 0.0) < 3 && (f.rpm ?: 0.0) < 1200 && (f.idle["dpf_regen"]?.max ?: 0.0) != 1.0
    /** 이 값을 '평소 값'으로 남겨도 되는지: 고장도 증상도 벗어난 값도 없을 때. 평소와 달라진 값까지 평소로 삼으면 조금씩 나빠지는 걸 영영 못 봐요 */
    fun clean(f: Facts) = f.usual.isEmpty() && f.codes.none { it.live } && f.odd.isEmpty() && f.missed.isEmpty() && f.symptom == null && f.note.isBlank() && f.misfire.values.sum() < 10 && f.trip.isEmpty()

    fun values(f: Facts): Map<String, Double> = (listOf("rpm", "map", "maf", "timing", "throttle", "frp", "dpf_dp").map { it to f.idle[it]?.avg } +
        listOf("rail" to (f.idle["rail_act"] ?: f.idle["frp"])?.avg, "trim" to f.worstTrim(), "volt" to f.idle["ecu_voltage"]?.avg?.takeIf { !Volts.converted(it) }?.let { it / Volts.k(it) }))
        .mapNotNull { (k, v) -> v?.takeIf { !it.isNaN() }?.let { k to Math.round(it * 100) / 100.0 } }.toMap()

    fun shot(f: Facts, car: String, group: String, now: Long): Shot? = if (!steady(f) || car.isBlank()) null else Shot(now, car, group, clean(f), f.mileageKm, values(f))

    /** 새 값을 넣고 오래된 것을 덜어 내요: 차마다 멀쩡할 때 값은 최근 8번과 맨 처음 것, 아플 때 값은 최근 2번. 몇 번 잇달아 재면 마지막 것만 남겨요 */
    fun add(all: List<Shot>, s: Shot, max: Int = 400): List<Shot> = (all.filterNot { it.car == s.car && it.clean == s.clean && s.at - it.at in 0..DAY / 4 } + s).groupBy { it.car }.values.flatMap { l ->
        val ok = l.filter { it.clean }.sortedByDescending { it.at }; (ok.take(8) + ok.drop(8).takeLast(1) + l.filter { !it.clean }.sortedByDescending { it.at }.take(2)) }.sortedByDescending { it.at }.take(max)

    /** 부품을 갈아서 값이 달라진 것처럼 지금이 정상일 때: 이 차의 옛 기준을 버리고 이번 값을 새 평소 값으로 삼아요 */
    fun accept(all: List<Shot>, f: Facts, car: String, group: String, now: Long): List<Shot> = shot(f, car, group, now)?.let { s -> all.filter { it.car != car } + s.copy(clean = true) } ?: all

    private const val DAY = 86_400_000L
    fun compare(f: Facts, all: List<Shot>, car: String, group: String, now: Long): List<Shift> {
        if (!steady(f)) return emptyList(); val cur = values(f); val rpm = cur["rpm"] ?: return emptyList()
        // 방금(여섯 시간 안) 잰 것은 '평소'가 아니라 지금이에요
        val mine = all.filter { it.car == car && it.clean && now - it.at > DAY / 4 }.sortedByDescending { it.at }.take(6)
        val others = if (group.isBlank()) emptyList() else all.filter { it.car != car && it.group == group && it.clean }.groupBy { it.car }.values.map { l -> l.maxByOrNull { it.at }!! }
        val own = mine.isNotEmpty(); val base = if (own) mine else others; if (base.isEmpty()) return emptyList()
        return items(f.kind).mapNotNull { x ->
            val v = cur[x.key] ?: return@mapNotNull null
            val ref = base.filter { !x.atSameRpm || abs((it.values["rpm"] ?: 0.0) - rpm) <= rpm * 0.15 }.mapNotNull { it.values[x.key] }; if (ref.isEmpty()) return@mapNotNull null
            val usual = ref.sorted().let { if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }; val sd = ref.average().let { m -> sqrt(ref.sumOf { (it - m) * (it - m) } / ref.size) }
            // 한두 번 잰 값이나 다른 차와 견줄 때는 더 많이 벌어져야 다르다고 해요. 에어컨 하나로도 이 정도는 움직여요
            val wide = if (own) (if (ref.size >= 3) 1.0 else 1.3) else if (ref.size >= 3) 1.25 else 1.6
            val limit = maxOf(maxOf(x.abs, abs(usual) * x.rel) * wide, sd * 2.5); val d = v - usual; if (abs(d) <= limit) return@mapNotNull null
            // DPF 차압처럼 배로 늘어야 뜻이 있는 값
            if (x.key == "dpf_dp" && d > 0 && v < usual * 1.8) return@mapNotNull null
            Shift(x.key, x.label, v, usual, x.unit, own, ref.size, ((now - base.minOf { it.at }) / DAY).toInt(), abs(d) / limit, if (d > 0) x.up else x.down, if (d > 0) x.famUp else x.famDown, if (d > 0) x.say.first else x.say.second)
        }.sortedByDescending { it.far }
    }

    fun evidence(f: Facts, p: Problem): List<Ev> {
        val now = f.worstTrim()?.let { abs(it) > 10 } == true
        return f.usual.filter { it.weights.isNotEmpty() && !(it.key == "trim" && now) }.take(4).map { s ->        // 보정이 크게 벗어난 건 규칙이 이미 봤어요
            val k = (0.7 + 0.3 * s.far).coerceAtMost(1.5) * if (s.mine) 1.0 else 0.8
            Ev("${s.title} (${s.detail})", s.weights.mapValues { it.value * k }) }
    }
}
