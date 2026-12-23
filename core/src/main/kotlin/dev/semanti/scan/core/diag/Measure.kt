package dev.semanti.scan.core.diag

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.obd.BatteryTest
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import kotlin.math.abs

/**
 * 앱이 직접 재는 확인 시험. 회전수 조건이 있으면 맞을 때까지 기다렸다가 그 구간에서 잰 값만 써요.
 * 차에 아무것도 쓰지 않아요(읽기만).
 */
object Measure {
    /** 자체 검사에서 시간을 줄일 때만 바꿔요(실제 차에서는 늘 1) */
    @Volatile var speedUp = 1.0
    enum class Phase { WAIT, HOLD, RUN }
    /** 화면에 보일 지금 상태 */
    data class Live(val phase: Phase, val rpm: Int?, val band: IntRange?, val progress: Double, val message: String, val value: String = "")
    /** outcome 이 null 이면 결과를 못 낸 것(이유는 detail) */
    data class Result(val outcome: String?, val detail: String, val facts: Facts? = null)

    private fun f1(v: Double) = "%.1f".format(v)
    private fun pct(v: Double) = "%+.0f%%".format(v)

    /** 녹음이 필요한 시험은 앱이 따로 돌리고 [capture] 로 해석해요 */
    fun needsCapture(t: DiagTest) = t.special?.startsWith("capture") == true

    fun run(elm: ElmConnection, t: DiagTest, f: Facts, stop: () -> Boolean = { false }, onLive: (Live) -> Unit = {}, timeoutS: Int = 90): Result = when (t.special) {
        "crank" -> crank(elm, stop, onLive)
        "sweep" -> sweep(elm, stop, onLive)
        else -> band(elm, t, f, stop, onLive, timeoutS)
    }

    private fun band(elm: ElmConnection, t: DiagTest, f: Facts, stop: () -> Boolean, onLive: (Live) -> Unit, timeoutS: Int): Result {
        val o = ObdService(elm); val rpmDef = Pids.find("rpm")!!
        val want = when (t.id) {
            "trim_2500" -> listOf("stft1", "ltft1", "stft2", "ltft2", "o2_b1s1", "maf", "map"); "charge_load" -> listOf("ecu_voltage"); "rail_2000" -> listOf("frp", "rail_cmd", "rail_act", "load"); "dpf_2500" -> listOf("dpf_dp", "dpf_regen"); "air_2000" -> listOf("maf", "map"); else -> listOf("coolant")
        }
        val live = runCatching { o.liveDefs() }.getOrElse { emptyList() }.map { it.key }.toSet()
        val defs = listOf(rpmDef) + want.filter { live.isEmpty() || it in live }.mapNotNull { Pids.find(it) }
        val before = if (t.id == "misfire_now") misfires(o) else emptyMap()
        val s = HashMap<String, MutableList<Double>>(); val band = t.rpm ?: 0..9999; val need = t.holdS * 1000.0 / speedUp
        var held = 0.0; val t0 = System.currentTimeMillis(); var last = t0; var silent = 0
        while (held < need) {
            if (stop()) return Result(null, "멈췄어요")
            if (System.currentTimeMillis() - t0 > timeoutS * 1000L + need) return Result(null, "회전수 조건(${band.first}~${band.last}rpm)을 ${t.holdS}초 동안 맞추지 못했어요. 준비되면 다시 해 주세요")
            val v = ObdService.engineOnly(o.readPids(defs))
            val now = System.currentTimeMillis(); val dt = (now - last).coerceAtMost(1500); last = now
            val rpm = v.firstOrNull { it.def.key == "rpm" }?.value
            if (v.isEmpty()) { if (++silent > 8) return Result(null, "차가 값을 보내지 않아요. 시동과 진단기 연결을 확인해 주세요"); Thread.sleep(150); continue }
            silent = 0
            val ok = rpm != null && rpm.toInt() in band
            if (ok) { held += dt.toDouble().coerceAtLeast(1.0); v.forEach { s.getOrPut(it.def.key) { mutableListOf() } += it.value } }
            else if (held > 0 && held < need * 0.7) { held = 0.0; s.clear() }   // 벗어나면 처음부터 다시 세요
            val main = v.firstOrNull { it.def.key != "rpm" }
            onLive(Live(if (ok) Phase.HOLD else Phase.WAIT, rpm?.toInt(), t.rpm, (held / need).coerceIn(0.0, 1.0),
                when { rpm == null -> "회전수를 읽는 중이에요"; ok -> "그대로 유지하세요"; rpm < 300 -> "시동을 걸어 주세요"; rpm < band.first -> "조금 더 밟아 주세요"; else -> "조금 놓아 주세요" }, main?.let { "${it.def.name} ${f1(it.value)}${it.def.unit}" } ?: ""))
        }
        val st = s.mapNotNull { (k, v) -> Stat.of(v)?.let { k to it } }.toMap()
        return when (t.id) {
            "trim_2500" -> {
                val a = f.worstTrim(); val b = f.worstTrim(st); val facts = f.copy(rev = st)
                if (a == null || b == null) Result(null, "연료 보정 값을 읽지 못했어요(이 차가 보내지 않아요)")
                else Result(when { a > 8 && b < a - 5 && b < 9 -> "leak"; b > 9 -> "fuel"; a < -8 && b > -6 -> "richidle"; b < -9 -> "richall"; else -> "ok" }, "공회전 ${pct(a)} → 2500rpm ${pct(b)}", facts)
            }
            "charge_load" -> (st["ecu_voltage"]?.avg ?: elm.batteryVoltage()?.takeUnless { dev.semanti.scan.core.heavy.Volts.converted(it) })?.let { real -> val v = real / dev.semanti.scan.core.heavy.Volts.k(real); Result(when { v > 15.0 -> "high"; v < 13.0 -> "bad"; else -> "ok" }, "부하 걸고 ${f1(real)}V") } ?: Result(null, "전압을 읽지 못했어요")
            "dpf_2500" -> { val a = f.idle["dpf_dp"]?.avg; val b = st["dpf_dp"]?.avg
                if (b == null) Result(null, "DPF 차압을 읽지 못했어요(이 차가 보내지 않아요)")
                else Result(when { b > 9 -> "high"; b < 0.15 -> "zero"; b > 5.5 -> "mid"; else -> "ok" }, (a?.let { "공회전 ${f1(it)} → " } ?: "") + "${st["rpm"]!!.avg.toInt()}rpm 에서 ${f1(b)}kPa") }
            "rail_2000" -> { val a = f.idle["frp"]?.avg; val b = st["frp"]?.avg ?: st["rail_act"]?.avg; val cmd = st["rail_cmd"]?.avg; val act = st["rail_act"]?.avg ?: b
                if (cmd != null && act != null && cmd > 5000) return Result(if (act < cmd * 0.88) "low" else "ok", "${st["rpm"]!!.avg.toInt()}rpm 에서 목표 ${(cmd / 1000).toInt()} · 실제 ${(act / 1000).toInt()}MPa")
                if (b == null) Result(null, "레일 압력을 읽지 못했어요(이 차가 보내지 않아요)")
                else Result(if (b < 33_000 && (a == null || b < a * 1.2)) "low" else "ok", (a?.let { "공회전 ${(it / 1000).toInt()} → " } ?: "") + "${st["rpm"]!!.avg.toInt()}rpm 에서 ${(b / 1000).toInt()}MPa") }
            "air_2000" -> { val g = st["maf"]?.avg; val r = st.getValue("rpm").avg; val d = f.displacementL
                if (g == null) Result(null, "공기량을 읽지 못했어요(이 차가 보내지 않아요)")
                else if (d == null) Result(null, "배기량을 몰라서 비교할 수 없어요. 차량 정보에 배기량을 넣어 주세요")
                else { val full = d * r / 120 * 1.18 * 0.85; Result(if (g < full * 0.45) "low" else "ok", "${r.toInt()}rpm 에서 ${f1(g)}g/s(이론값 ${f1(full)}의 ${(g / full * 100).toInt()}%)") } }
            "misfire_now" -> { val after = misfires(o); val d = after.mapValues { (it.value - (before[it.key] ?: 0)).coerceAtLeast(0) }; val sum = d.values.sum(); val top = d.maxByOrNull { it.value }
                if (after.isEmpty()) Result(null, "이 차는 실린더별 실화 수를 보내지 않아요")
                else Result(when { sum < 3 -> "none"; top != null && top.value >= sum * 0.6 -> "one"; else -> "many" },
                    if (sum == 0) "${t.holdS}초 동안 늘지 않았어요" else "${t.holdS}초 동안 " + d.filter { it.value > 0 }.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key}번 +${it.value}" },
                    f.copy(misfire = f.misfire.toMutableMap().also { m -> after.forEach { (k, v) -> m[k] = maxOf(m[k] ?: 0, v) } })) }
            else -> Result(null, "이 시험은 아직 자동으로 잴 수 없어요")
        }
    }

    private fun misfires(o: ObdService): Map<Int, Int> = Collector.misfireOf(o.mode06((0xA2..0xA9).toList()), 0x0C)

    private fun crank(elm: ElmConnection, stop: () -> Boolean, onLive: (Live) -> Unit): Result {
        val total = 14.0; val s = mutableListOf<Pair<Long, Double>>(); val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < total * 1000) {
            if (stop()) return Result(null, "멈췄어요")
            val v = elm.batteryVoltage(); val t = System.currentTimeMillis() - t0
            if (v != null) s += t to v else Thread.sleep(60)
            onLive(Live(Phase.RUN, null, null, t / 1000.0 / total, when { t < 3000 -> "시동은 아직 걸지 마세요 · ${((3000 - t) / 1000) + 1}초"; t < 9000 -> "지금 시동을 걸어 주세요"; else -> "그대로 두세요" }, v?.let { "%.1fV".format(it) } ?: ""))
        }
        val r = BatteryTest.analyze(s)
        val d = listOfNotNull(r.rest?.let { "정지 ${f1(it)}V" }, r.crankMin?.let { "크랭킹 최저 ${f1(it)}V" }, r.running?.let { "시동 후 ${f1(it)}V" }).joinToString(" · ")
        val min = r.crankMin
        return Result(when { min == null -> "none"; min < 9.6 -> "bad"; min < 10.2 -> "weak"; else -> "ok" }, d)
    }

    private fun sweep(elm: ElmConnection, stop: () -> Boolean, onLive: (Live) -> Unit): Result {
        val o = ObdService(elm); val sup = runCatching { o.supportedPids(1).values.flatten().toSet() }.getOrElse { emptySet() }
        val pedalDef = listOf("pedal_d", "rel_throttle").mapNotNull { Pids.find(it) }.firstOrNull { sup.isEmpty() || it.pid in sup } ?: return Result(null, "이 차는 페달 값을 보내지 않아요")
        val defs = listOf(pedalDef) + listOf("throttle", "throttle_cmd").mapNotNull { Pids.find(it) }.filter { sup.isEmpty() || it.pid in sup }
        val p = mutableListOf<Double>(); val th = mutableListOf<Double>(); val total = 10.0; val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < total * 1000) {
            if (stop()) return Result(null, "멈췄어요")
            val v = ObdService.engineOnly(o.readPids(defs))
            val a = v.firstOrNull { it.def.key == pedalDef.key }?.value
            if (a == null) { Thread.sleep(100); continue }
            p += a; th += v.firstOrNull { it.def.key == "throttle" }?.value ?: Double.NaN
            val t = (System.currentTimeMillis() - t0) / 1000.0
            onLive(Live(Phase.RUN, null, null, t / total, if (t < 1) "준비하세요" else if (t < 6) "천천히 끝까지 밟으세요" else "천천히 떼세요", "페달 ${a.toInt()}% · 스로틀 ${th.last().let { if (it.isNaN()) "-" else "${it.toInt()}%" }}"))
        }
        return sweepOutcome(p, th)
    }
    fun sweepOutcome(p: List<Double>, th: List<Double>): Result {
        if (p.size < 8) return Result(null, "값이 너무 적게 왔어요(${p.size}개)")
        val span = p.max() - p.min(); val t = th.filter { !it.isNaN() }; val ts = if (t.size > 5) t.max() - t.min() else null
        fun spikes(x: List<Double>) = (1 until x.size - 1).count { i -> val a = x[i] - x[i - 1]; val b = x[i + 1] - x[i]; abs(a) > 25 && abs(b) > 25 && a * b < 0 }
        val sp = spikes(p) + (if (t.size == th.size) spikes(t) else 0)
        val d = "페달 ${p.min().toInt()}→${p.max().toInt()}%" + (ts?.let { " · 스로틀 ${t.min().toInt()}→${t.max().toInt()}%" } ?: "")
        return when { span < 40 -> Result("none", d); sp > 0 -> Result("gap", "$d · 끊김 ${sp}번"); ts != null && ts < 8 -> Result(null, "$d · 이 차는 시동을 끈 상태에서 스로틀을 움직이지 않는 것 같아요. 시동을 건 채 P 단에서 다시 해 보세요"); ts != null && ts < span * 0.35 -> Result("stuck", d); else -> Result("ok", d) }
    }

    /** 안내 녹음 결과(guided capture) → 시험 결과 */
    fun capture(t: DiagTest, r: Map<String, Any?>): Result {
        if (r["cancelled"] == true) return Result(null, r["reason"]?.toString() ?: "취소했어요")
        val vib = r["vibration"].obj(); val g = (vib["rmsG"] as? Number)?.toDouble()
        val peaks = vib["peaks"].arr().map { it.obj() }
        fun num(x: Any?) = (x as? Number)?.toDouble()
        if (t.special == "capture:start") {
            val s = r["startUp"].obj()
            if (s["ok"] != true) return Result(null, s["note"]?.toString() ?: "시동 구간을 못 찾았어요")
            val ct = num(s["crankTimeS"]); val sw = num(s["idleSwingRpm"])
            val d = listOfNotNull(ct?.let { "크랭킹 ${f1(it)}초" }, num(s["idleRpm"])?.let { "공회전 ${it.toInt()}rpm" }, sw?.let { "흔들림 ±${it.toInt()}rpm" }, g?.let { "떨림 %.3fg".format(it) }).joinToString(" · ")
            return Result(when { (ct ?: 0.0) > 2.0 -> "long"; (sw ?: 0.0) > 35 -> "swing"; (g ?: 0.0) > 0.03 -> "body"; else -> "ok" }, d)
        }
        val half = peaks.firstOrNull { p -> p["match"]?.toString()?.let { it.contains("0.5") || it.contains("실화") } == true && (num(p["prominenceDb"]) ?: 0.0) > 8 }
        val fire = peaks.firstOrNull { p -> p["match"]?.toString()?.let { it.contains("폭발") || it.contains("점화") } == true && (num(p["prominenceDb"]) ?: 0.0) > 8 }
        if (g == null && r["sound"] == null) return Result(null, "떨림도 소리도 재지 못했어요")
        val d = listOfNotNull(g?.let { "떨림 %.3fg".format(it) }, peaks.firstOrNull()?.let { "가장 큰 떨림 ${it["hz"]}Hz" + (it["match"]?.let { m -> "($m)" } ?: "") }).joinToString(" · ").ifBlank { "소리만 쟀어요" }
        return Result(when { half != null && (g ?: 0.0) > 0.01 -> "half"; fire != null && (g ?: 0.0) > 0.02 -> "firing"; else -> "ok" }, d)
    }

    /** 재려면 이 가운데 하나는 차가 보내 줘야 해요 */
    private val NEED = mapOf("trim_2500" to listOf("stft1", "ltft1"), "rail_2000" to listOf("frp", "rail_act"), "air_2000" to listOf("maf"), "dpf_2500" to listOf("dpf_dp"))
    /** 이 차에서 뜻이 있는 시험인지: 센서를 읽었는데 필요한 값이 하나도 없으면 권하지 않아요 */
    fun possible(t: DiagTest, f: Facts): Boolean = NEED[t.id]?.let { n -> f.idle.isEmpty() || n.any { it in f.idle } } ?: true

    /** 지금 상태에서 할 수 있는 측정인지. 안 되면 이유 */
    fun blocked(t: DiagTest, connected: Boolean, kind: EngineKind): String? = when {
        !t.auto -> null
        t.special?.startsWith("capture") == true -> null
        !connected -> "진단기를 연결해야 잴 수 있어요"
        kind == EngineKind.EV && t.rpm != null -> "전기차에는 해당 없어요"
        else -> null
    }
}
