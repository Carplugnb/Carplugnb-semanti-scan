package dev.semanti.scan.core.diag

import dev.semanti.scan.core.heavy.Volts
import dev.semanti.scan.core.obd.EngineKind
import kotlin.math.abs

/** 달리는 동안 잡은 이상 하나. [cond] 는 그 순간의 운전 상태, [times] 는 같은 일이 되풀이된 횟수 */
data class TripEvent(val kind: String, val title: String, val at: Double, val cond: String, val value: String, val family: String?, val weights: Map<String, Double>,
                     val times: Int = 1, val severe: Boolean = false,
                     /** 그 앞뒤 몇 초의 값(초, 항목 → 값). 그래프로 보여 줘요 */
                     val clip: List<Pair<Double, Map<String, Double>>> = emptyList(), val keys: List<String> = emptyList()) {
    fun toMap(): Map<String, Any?> = linkedMapOf("kind" to kind, "title" to title, "at" to at, "cond" to cond, "value" to value, "family" to family, "weights" to weights, "times" to times, "severe" to severe, "keys" to keys,
        "clip" to clip.map { (t, v) -> linkedMapOf<String, Any?>("t" to Math.round(t * 100) / 100.0) + v })
    companion object {
        @Suppress("UNCHECKED_CAST")
        fun fromMap(m: Map<String, Any?>) = TripEvent(m["kind"].toString(), m["title"].toString(), num(m["at"]), m["cond"].toString(), m["value"].toString(), m["family"] as? String, (m["weights"] as? Map<String, Any?>).orEmpty().mapValues { num(it.value) },
            num(m["times"]).toInt().coerceAtLeast(1), m["severe"] == true, (m["clip"] as? List<Map<String, Any?>>).orEmpty().map { r -> num(r["t"]) to (r - "t").mapValues { num(it.value) } }, (m["keys"] as? List<*>).orEmpty().map { it.toString() })
        private fun num(x: Any?) = (x as? Number)?.toDouble() ?: 0.0
    }
}

object Trip {
    /** 달리는 동안 이 감시가 잡을 수 있는 고장 */
    private val CATCH = setOf("s_stall", "s_lowpower", "crank", "vss", "ect", "iat", "maf", "map", "etc", "volt", "overv", "lean", "rich", "overheat", "thermo", "raillowd", "boostlow", "boosthigh", "oilp", "dpf", "misfire", "misfired")
    private val SOMETIMES = Regex("가끔|간헐|어쩌다|이따금|됐다 안|달리다|달릴\\s?때|주행\\s?중|고속|가속|언덕|오르막|밟으면|밟을\\s?때")
    /** 서 있을 때는 잘 안 잡히는 고장이면, 달리면서 그 순간을 잡으라고 알려 주는 말. 이미 시운전을 했거나 원인이 갈렸으면 null */
    fun advice(v: ProblemView, f: Facts): String? {
        if (v.settled || f.trip.isNotEmpty() || f.kind == EngineKind.EV || v.problem.families.none { it.id in CATCH }) return null
        val few = v.problem.families.any { it.id == "misfire" || it.id == "misfired" } && f.running && f.misfire.isNotEmpty() && f.misfire.values.sum() < 10
        return when {
            v.problem.symptom == "s_stall" -> "꺼지는 순간의 값이 있으면 연료·점화·전기 가운데 어느 쪽인지 바로 갈려요. 시운전 감시를 켜고 차가 드문 길을 달려 보세요. 꺼지면 핸들과 브레이크가 무거워져요."
            v.problem.symptom == "s_lowpower" -> "힘을 쓸 때의 연료·과급 값은 서서는 못 봐요. 시운전 감시를 켜고 언덕이나 가속 구간을 달리면 앱이 그 순간을 잡아 둬요."
            SOMETIMES.containsMatchIn(f.note) || few || v.problem.codes.isNotEmpty() && v.problem.codes.none { it.live } -> "가끔 나는 고장은 서 있을 때 잘 안 잡혀요. 시운전 감시를 켜고 달리면 앱이 그 순간의 값을 잡아 둬요."
            else -> null
        }
    }

    /** 아직 안 해 본 상황 가운데 다음에 할 것. 달리는 동안에는 화면을 못 보니 말로도 알려 줘요. 다 해 봤으면 null */
    fun next(covered: List<Pair<String, Boolean>>): String? = when (covered.firstOrNull { !it.second }?.first) {
        "공회전" -> "시동을 건 채 20초쯤 그대로 서 있어 주세요"; "시내" -> "이제 평소처럼 1분쯤 달려 주세요"
        "고속" -> "빠른 길이 있으면 시속 80 넘게 30초쯤 달려 주세요. 제한 속도는 지켜 주세요"; "힘껏 가속" -> "앞이 트인 안전한 곳에서 한 번 힘 있게 가속해 주세요"; else -> null }

    /** 시운전 동안 볼 값. 앞의 것은 매번, 뒤의 것은 가끔 읽어요 */
    fun fast(k: EngineKind) = if (k == EngineKind.DIESEL) listOf("rpm", "speed", "load", "ecu_voltage", "map", "rail_cmd", "rail_act", "frp", "boost_cmd", "boost_act", "oil_press", "air_brake1", "air_brake2")
        else if (k == EngineKind.EV) listOf("speed", "ecu_voltage") else listOf("rpm", "speed", "load", "stft1", "map", "ecu_voltage")
    fun slow(k: EngineKind) = if (k == EngineKind.DIESEL) listOf("coolant", "iat", "maf", "dpf_dp", "egt_1", "throttle", "fuel_level") else if (k == EngineKind.EV) listOf("ambient") else listOf("throttle", "ltft1", "stft2", "ltft2", "maf", "coolant", "iat", "fuel_sys1", "frp", "fuel_level")

    fun evidence(f: Facts, p: Problem): List<Ev> = f.trip.filter { it.weights.isNotEmpty() }.sortedByDescending { it.weights.values.maxOf { x -> abs(x) } * it.times }.take(6).map { e ->
        val k = (1 + 0.15 * (e.times - 1)).coerceAtMost(1.45)
        Ev("시운전: ${e.title}(${listOf(e.value, e.cond).filter { it.isNotBlank() }.joinToString(" · ")}${if (e.times > 1) " · ${e.times}번" else ""})", e.weights.mapValues { it.value * k })
    }
}

/**
 * 시운전 감시. 값이 들어올 때마다 [feed] 하면 이상한 순간을 저절로 잡아요. 사람이 그래프를 보고 있지 않아도 돼요.
 * 기준은 '정상 차에서는 거의 안 나오는 것'으로 잡고, 잠깐 튄 값은 이어질 때만 쳐요(튀는 것 자체가 고장인 센서 신호는 따로 봐요).
 */
class TripWatch(private val kind: EngineKind) {
    private val spark get() = kind.spark
    private class Hold(val need: Double) { private var since: Double? = null; private var fired = false
        fun step(t: Double, on: Boolean): Boolean { if (!on) { since = null; fired = false; return false }; val s = since ?: t.also { since = t }; return if (!fired && t - s >= need) { fired = true; true } else false } }
    private val holds = HashMap<String, Hold>()
    private fun held(id: String, need: Double, t: Double, on: Boolean) = holds.getOrPut(id) { Hold(need) }.step(t, on)

    /** 상황([on])이 이어지는 동안의 평균이 기준을 넘는지. 연료 보정은 정상일 때도 계속 출렁여서 한 값씩 보면 이상한 차도 놓쳐요 */
    private class Mean(val need: Double) { private val q = ArrayDeque<Pair<Double, Double>>(); private var since: Double? = null; private var fired = false
        fun step(t: Double, on: Boolean, x: Double, over: (Double) -> Boolean): Double? { if (!on) { q.clear(); since = null; fired = false; return null }
            val s = since ?: t.also { since = t }; q.addLast(t to x); while (t - q.first().first > need) q.removeFirst(); val m = q.sumOf { it.second } / q.size
            if (!over(m)) { if (!over(m * 1.4)) fired = false; return null }; return if (!fired && t - s >= need && q.size >= 4) { fired = true; m } else null } }
    private val means = HashMap<String, Mean>()
    private fun mean(id: String, need: Double, t: Double, on: Boolean, x: Double, over: (Double) -> Boolean) = means.getOrPut(id) { Mean(need) }.step(t, on, x, over)

    private val ring = ArrayDeque<Pair<Double, Map<String, Double>>>()
    private val last = HashMap<String, Double>()                       // 가끔 읽는 값은 마지막 값을 써요
    private val three = HashMap<String, ArrayDeque<Pair<Double, Double>>>() // 튐을 보려고 항목마다 마지막 셋
    private val open = ArrayList<Pair<Int, Double>>()                  // 아직 뒤쪽 몇 초를 더 붙일 사건
    private val list = ArrayList<TripEvent>()
    private var t0 = -1.0; private var now = 0.0; private var hot = false; private var ranFor = 0.0; private var running = 0.0; private var km = 0.0
    private val jumps = ArrayDeque<Double>(); private var dead = -1.0; private var movingAtDeath = false

    val events: List<TripEvent> get() = list.toList()
    val seconds get() = if (t0 < 0) 0.0 else now - t0
    val distanceKm get() = km
    var maxSpeed = 0.0; private set
    /** 어떤 상황까지 달려 봤는지. 안 해 본 상황은 이상이 없다고 말할 수 없어요 */
    private val seen = LinkedHashMap<String, Double>()
    fun covered(): List<Pair<String, Boolean>> = (if (kind == EngineKind.EV) listOf("시내" to 60.0, "고속" to 30.0) else listOf("공회전" to 20.0, "시내" to 60.0, "고속" to 30.0, "힘껏 가속" to 5.0)).map { (k, need) -> k to ((seen[k] ?: 0.0) >= need) }

    private fun f0(v: Double) = "%.0f".format(v)
    private fun cond(): String = listOfNotNull(last["speed"]?.let { "${f0(it)}km/h" }, last["rpm"]?.takeIf { kind != EngineKind.EV }?.let { "${f0(it)}rpm" }, last["load"]?.let { "부하 ${f0(it)}%" }, last["coolant"]?.let { "냉각수 ${f0(it)}℃" }).joinToString(" · ")

    private fun hit(kind: String, title: String, value: String, family: String?, w: Map<String, Double>, keys: List<String>, severe: Boolean = false): TripEvent {
        val i = list.indexOfFirst { it.kind == kind }
        if (i >= 0) { list[i] = list[i].copy(times = list[i].times + 1, severe = list[i].severe || severe); return list[i] }
        val e = TripEvent(kind, title, now - t0, cond(), value, family, w, 1, severe, ring.filter { now - it.first <= 8 }.map { (t, v) -> (t - t0) to v.filterKeys { it in keys } }, keys)
        list += e; open += (list.size - 1) to now + 5; return e
    }
    private fun w(vararg p: Pair<String, Double>) = mapOf(*p)

    private var shakyAt = -99.0
    /** 진단기가 방금 글자를 흘렸어요. 잠깐은 값이 튀어도 차 탓으로 보지 않아요 */
    fun shaky(t: Double) { shakyAt = t }
    /** 정상과 다른 값으로 한 번 튀었다가 바로 돌아왔는지(가운데 값만 이상) */
    private fun glitch(k: String, t: Double, v: Double, limit: Double, within: Double = 3.0): Double? {
        val q = three.getOrPut(k) { ArrayDeque() }; q.addLast(t to v); if (q.size > 3) q.removeFirst(); if (q.size < 3 || t - shakyAt < 6) return null
        val (a, b, c) = q.toList(); val d1 = b.second - a.second; val d2 = c.second - b.second
        return if (c.first - a.first <= within && abs(d1) > limit && abs(d2) > limit && d1 * d2 < 0 && abs(c.second - a.second) < limit * 0.6) b.second else null
    }

    /** 새로 읽은 값. t 는 초. 돌려주는 것은 지금 막 잡은 이상(되풀이된 것은 횟수가 늘어난 채로) */
    fun feed(t: Double, v: Map<String, Double>): List<TripEvent> {
        if (t0 < 0) { t0 = t; now = t }
        val dt = (t - now).coerceIn(0.0, 3.0); now = t; last.putAll(v)
        ring.addLast(t to v); while (ring.isNotEmpty() && t - ring.first().first > 12) ring.removeFirst()
        open.removeAll { (i, until) -> val e = list[i]; if (t <= until) list[i] = e.copy(clip = e.clip + ((t - t0) to v.filterKeys { it in e.keys })); t > until }
        val rpm = last["rpm"] ?: 0.0; val sp = last["speed"] ?: 0.0; val load = last["load"] ?: 0.0; val ect = last["coolant"]
        km += sp * dt / 3600; if (sp > maxSpeed) maxSpeed = sp
        fun lap(k: String) { seen[k] = (seen[k] ?: 0.0) + dt }
        if (sp < 3 && rpm > 400) lap("공회전"); if (sp in 5.0..60.0) lap("시내"); if (sp > 80) lap("고속"); if (load > 70 && rpm > 1500) lap("힘껏 가속")
        val out = ArrayList<TripEvent>()
        if (rpm > 500) { running += dt; ranFor += dt; dead = -1.0 } else if ("rpm" in v && rpm < 100 && dead < 0) { dead = t; movingAtDeath = ring.any { t - it.first < 1.2 && (it.second["speed"] ?: 0.0) > 8 } }

        // 시동 꺼짐: 회전수 0 이 이어질 때만, 달리는 중에만 봐요(서 있을 때는 오토스톱이나 일부러 끈 것과 구별이 안 돼요)
        val was = running; if (dead >= 0 && t - dead >= 0.8) running = 0.0
        if (kind != EngineKind.HYBRID && kind != EngineKind.EV && dead >= 0 && t - dead >= 0.8 && was > 5 && movingAtDeath) {
            val before = ring.filter { dead - it.first in 0.1..6.0 }.map { it.second }
            val trim = before.mapNotNull { m -> m["stft1"] }.takeLast(12).maxOrNull() ?: 0.0; val volt = before.mapNotNull { it["ecu_voltage"] }.filter { it > 5 }.minOrNull()
            val fall = ring.filter { (it.second["rpm"] ?: 0.0) > 500 }.maxOfOrNull { it.first }?.let { dead - it } ?: 9.0   // 마지막으로 돌던 때부터 0 이 될 때까지
            out += if (trim > 18) hit("stall", "달리다 시동이 꺼졌어요. 꺼지기 전에 연료가 모자랐어요", "보정 ${f0(trim)}%까지", "s_stall", w("lpump" to 1.3, "fprelay" to 0.6, "ffilter" to 0.4, "cranksens" to -0.5, "thr" to -0.4), listOf("rpm", "speed", "stft1", "ecu_voltage"), true)
            else if (volt != null && volt / Volts.k(volt) < 11.2) hit("stall", "달리다 시동이 꺼졌어요. 꺼지기 전에 전압이 떨어졌어요", "%.1fV".format(volt), "s_stall", w("alt" to 1.3, "ground" to 1.0, "fprelay" to 0.3, "cranksens" to -0.4), listOf("rpm", "speed", "ecu_voltage"), true)
            else if (fall < 1.5) hit("stall", "달리다 시동이 뚝 꺼졌어요", "", "s_stall", w("cranksens" to 1.0, "fprelay" to 0.7, "immo" to 0.2, "ground" to 0.3, "thr" to -0.6, "egro" to -0.4), listOf("rpm", "speed", "ecu_voltage"), true)
            else hit("stall", "달리다 회전수가 스르르 떨어지며 꺼졌어요", "", "s_stall", w("lpump" to 0.8, "thr" to 0.5, "etc" to 0.5, "purge" to 0.3, "cranksens" to -0.4), listOf("rpm", "speed", "stft1"), true)
        }

        // 신호가 순간 끊기거나 튐 — 배선·센서 접촉 고장은 멈춰 있을 때 안 보여요
        v["rpm"]?.let { x -> glitch("rpm", t, x, maxOf(500.0, x * 0.45), 1.8)?.let { b -> if (kind != EngineKind.HYBRID && kind != EngineKind.EV && b < 350 && x > 700) out += hit("crank_drop", "회전수 신호가 순간 끊겼어요", "${f0(b)}rpm 으로 튐", "crank", w("cranksens" to 1.2, "_wire@crank" to 1.2, "tonering" to 0.7), listOf("rpm", "speed")) } }
        v["speed"]?.let { x -> glitch("speed", t, x, 22.0, 2.2)?.let { b -> out += hit("vss_drop", "차속 신호가 순간 튀었어요", "${f0(b)}km/h 로 튐", "vss", w("wss" to 0.8, "_wire@vss" to 1.1, "_sensor@vss" to 0.6), listOf("speed", "rpm")) } }
        v["coolant"]?.let { x -> glitch("coolant", t, x, 14.0, 30.0)?.let { b -> out += hit("ect_drop", "냉각수온 값이 순간 튀었어요", "${f0(b)}℃ 로 튐", "ect", w("_wire@ect" to 1.6, "ect" to 0.9), listOf("coolant")) } }
        v["iat"]?.let { x -> glitch("iat", t, x, 18.0, 30.0)?.let { b -> out += hit("iat_drop", "흡기 온도 값이 순간 튀었어요", "${f0(b)}℃ 로 튐", "iat", w("_wire@iat" to 1.6, "_sensor@iat" to 0.8), listOf("iat")) } }
        v["maf"]?.let { x -> glitch("maf", t, x, 1.5, 12.0)?.let { b -> if (b < 0.4 && rpm > 700) out += hit("maf_drop", "공기량 신호가 순간 끊겼어요", "%.1fg/s 로 튐".format(b), "maf", w("_wire@maf" to 1.6, "maf" to 0.9), listOf("maf", "rpm")) } }
        v["map"]?.let { x -> glitch("map", t, x, 40.0, 1.8)?.let { b -> if (b <= 6 || b >= 250) out += hit("map_drop", "흡기압 신호가 순간 끊겼어요", "${f0(b)}kPa 로 튐", "map", w("_wire@map" to 1.6, "maps" to 0.9), listOf("map", "rpm")) } }
        v["throttle"]?.let { x -> glitch("throttle", t, x, 35.0, 1.5)?.let { b -> out += hit("tps_drop", "스로틀 신호가 순간 튀었어요", "${f0(b)}% 로 튐", "etc", w("etc" to 1.2, "_wire@etc" to 1.0), listOf("throttle", "rpm")) } }

        // 전압
        v["ecu_voltage"]?.takeIf { !Volts.converted(it) }?.let { real -> val x = real / Volts.k(real); val on = rpm > 700 || kind == EngineKind.EV
            if (held("v_low", 10.0, t, on && x < 12.2)) out += hit("volt_low", "달리는데 충전 전압이 모자라요", "%.1fV".format(real), "volt", w("alt" to 1.4, "belt" to 0.8, "hvsupply" to 1.2, "ground" to 0.4, "batt" to -0.2), listOf("ecu_voltage", "rpm"), true)
            if (held("v_high", 3.0, t, on && x > 15.4)) out += hit("volt_high", "충전 전압이 너무 높아요", "%.1fV".format(real), "overv", w("alt" to 2.0, "ibs" to 0.4), listOf("ecu_voltage", "rpm"), true)
            val q = three.getOrPut("volt") { ArrayDeque() }; q.addLast(t to x); if (q.size > 2) q.removeFirst()
            if (on && t - shakyAt > 6 && q.size == 2 && q[1].first - q[0].first < 0.8 && abs(q[1].second - q[0].second) > 1.5) { jumps.addLast(t); while (jumps.isNotEmpty() && t - jumps.first() > 20) jumps.removeFirst()
                if (jumps.size >= 3) { jumps.clear(); out += hit("volt_jump", "전압이 순간순간 튀어요", "1.5V 넘게", "volt", w("ground" to 1.4, "alt" to 0.9, "_wire" to 0.3), listOf("ecu_voltage", "rpm")) } } }

        // 연료 보정(공연비 제어 중일 때만)
        if (spark && ("stft1" in v || "ltft1" in v)) { val loop = (ect ?: 80.0) >= 70 && (last["fuel_sys1"] ?: 2.0) == 2.0 && rpm > 500
            val tr = listOf("1", "2").mapNotNull { b -> if (last["stft$b"] == null && last["ltft$b"] == null) null else (last["stft$b"] ?: 0.0) + (last["ltft$b"] ?: 0.0) }.maxByOrNull { abs(it) } ?: 0.0
            mean("lean_load", 3.0, t, loop && load > 55 && sp > 20, tr) { it > 14 }?.let { tr -> out += hit("lean_load", "힘을 쓸 때 연료가 모자라요", "보정 +${f0(tr)}%", "lean", w("lpump" to 1.3, "ffilter" to 1.0, "maf" to 0.6, "hpump" to 0.4, "vleak" to -0.8, "pcv" to -0.5, "coil" to -0.2), listOf("stft1", "load", "rpm")) }
            mean("lean_idle", 8.0, t, loop && sp < 3 && rpm < 1100, tr) { it > 13 }?.let { tr -> out += hit("lean_idle", "서 있을 때 희박해요", "보정 +${f0(tr)}%", "lean", w("vleak" to 1.0, "pcv" to 0.6, "lpump" to -0.3, "ffilter" to -0.3), listOf("stft1", "rpm", "map")) }
            mean("rich", 8.0, t, loop, tr) { it < -15 }?.let { tr -> out += hit("rich", if (sp < 3) "서 있을 때 농후해요" else "달릴 때 농후해요", "보정 ${f0(tr)}%", "rich", if (sp < 3) w("purge" to 0.9, "injleak" to 0.9) else w("maf" to 0.8, "railreg" to 0.6, "injleak" to 0.4, "purge" to 0.3), listOf("stft1", "rpm", "load")) }
        }

        // 온도
        if (ect != null && ect in 30.0..150.0) {
            if (ect >= 82) hot = true
            if (held("hot", 3.0, t, ect > 110)) out += hit("overheat", "냉각수온이 너무 올라가요", "${f0(ect)}℃", "overheat", if (sp < 20) w("fan" to 1.4, "coolow" to 0.3, "thermc" to 0.2) else w("coolow" to 0.7, "radclog" to 0.6, "wpump" to 0.6, "thermc" to 0.7, "fan" to -0.8), listOf("coolant", "speed"), true)
            if (held("cool_drop", 10.0, t, hot && ect < 73 && sp > 40)) out += hit("cool_drop", "달리면 냉각수온이 떨어져요", "${f0(ect)}℃", "thermo", w("thermo" to 2.0, "ect" to -0.3, "coolow" to -0.3), listOf("coolant", "speed"))
            if (held("cold", 5.0, t, !hot && ranFor > 1080 && ect < 70 && kind != EngineKind.HYBRID)) out += hit("cold", "오래 달려도 안 데워져요", "${f0(ect)}℃", "thermo", w("thermo" to 1.6, "ect" to 0.3), listOf("coolant", "speed"))
        }

        // 디젤: 목표를 못 따라가는 순간
        val rc = v["rail_cmd"]; val ra = v["rail_act"] ?: v["frp"]
        if (rc != null && ra != null && rpm > 600) {
            if (held("rail_low", 1.5, t, rc > 40_000 && ra < rc * 0.85)) out += hit("rail_low", "힘을 쓸 때 레일 압력이 목표에 못 미쳐요", "목표 ${f0(rc / 1000)} · 실제 ${f0(ra / 1000)}MPa", "raillowd", w("ffilter" to 0.9, "lpump" to 0.5, "hpump" to 0.6, "railreg" to 0.5, "retflow" to 0.7, "fair" to 0.3), listOf("rail_cmd", "rail_act", "rpm"))
        }
        val bc = v["boost_cmd"]; val ba = v["boost_act"]
        if (bc != null && ba != null && rpm > 1500) {
            if (held("boost_low", 2.0, t, bc > 130 && ba < bc - 20)) out += hit("boost_low", "과급압이 목표에 못 미쳐요", "목표 ${f0(bc)} · 실제 ${f0(ba)}kPa", "boostlow", w("boostleak" to 0.9, "vgt" to 0.6, "wgate" to 0.4, "turbo" to 0.3, "boosts" to 0.2), listOf("boost_cmd", "boost_act", "rpm"))
            if (held("boost_high", 1.5, t, ba > bc + 28)) out += hit("boost_high", "과급압이 목표를 넘어요", "목표 ${f0(bc)} · 실제 ${f0(ba)}kPa", "boosthigh", w("vgt" to 1.0, "wgate" to 0.6, "boosts" to 0.4, "boostleak" to -0.8), listOf("boost_cmd", "boost_act", "rpm"))
        }
        // 24V 상용차: 오일 압력과 브레이크 공기압은 놓치면 바로 큰일이에요
        v["oil_press"]?.let { p -> if (held("oil_low", 3.0, t, rpm > 1000 && p < 100)) out += hit("oil_low", "엔진 오일 압력이 너무 낮아요", "${f0(p)}kPa", "oilp", w("oil" to 1.0, "oilpump" to 1.0, "_sensor@oilp" to 0.4, "bearing" to 0.4), listOf("oil_press", "rpm"), true) }
        listOfNotNull(v["air_brake1"], v["air_brake2"]).minOrNull()?.let { p -> if (held("air_low", 2.0, t, sp > 5 && p < 500)) out += hit("air_low", "달리는데 브레이크 공기압이 낮아요", "${f0(p)}kPa", null, emptyMap(), listOf("air_brake1", "air_brake2", "speed"), true) }
        last["dpf_dp"]?.let { d -> if (kind == EngineKind.DIESEL && held("dpf", 3.0, t, d > 14 && rpm < 3000)) out += hit("dpf_high", "DPF 앞뒤 압력 차가 커요", "%.0fkPa".format(d), "dpf", w("dpfclog" to 1.0, "dpfash" to 0.7, "dpfs" to -0.3), listOf("dpf_dp", "rpm")) }
        return out
    }

    /** 실린더별 실화 수(이번 주행 누적)를 다시 읽었을 때. 앞서 읽은 것보다 는 만큼만 봐요 */
    private var missed: Map<Int, Int>? = null
    fun misfire(t: Double, counts: Map<Int, Int>): TripEvent? {
        val old = missed; missed = counts; if (old == null) return null
        now = maxOf(now, t); val d = counts.mapValues { (k, n) -> (n - (old[k] ?: 0)).coerceAtLeast(0) }; val sum = d.values.sum(); if (sum < 10) return null
        val top = d.maxByOrNull { it.value }!!; val one = top.value >= sum * 0.6; val heavy = (last["load"] ?: 0.0) > 55; val fam = if (spark) "misfire" else "misfired"
        return if (one) hit("misfire", "${top.key}번 실린더가 실화해요", "+${top.value}회", fam, w("coil" to if (heavy) 1.2 else 0.9, "plug" to if (heavy) 1.0 else 0.7, "inj" to 0.6, "comp" to if (heavy) 0.1 else 0.5, "vleak" to -0.8, "lpump" to -1.0), listOf("rpm", "load", "speed"), true)
        else hit("misfire", "여러 실린더가 실화해요", d.filter { it.value > 0 }.entries.joinToString(" · ") { "${it.key}번 +${it.value}" }, fam, w("lpump" to if (heavy) 1.0 else 0.4, "vleak" to if (heavy) 0.1 else 0.7, "ffilter" to 0.4, "fquality" to 0.4, "coil" to -0.5), listOf("rpm", "load", "speed"), true)
    }
    /** 달리는 동안 새로 뜬 고장코드 */
    fun codes(t: Double, new: List<String>): TripEvent? { if (new.isEmpty()) return null; now = maxOf(now, t); return hit("codes " + new.joinToString(), "새 고장코드가 떴어요", new.joinToString(), null, emptyMap(), listOf("rpm", "speed", "load"), true) }
}
