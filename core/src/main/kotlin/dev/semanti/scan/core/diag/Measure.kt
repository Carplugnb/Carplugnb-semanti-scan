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

    fun run(elm: ElmConnection, t: DiagTest, f: Facts, stop: () -> Boolean = { false }, onLive: (Live) -> Unit = {}, timeoutS: Int = 90): Result = try {
        when (t.special) {
            "crank" -> crank(elm, stop, onLive)
            "sweep" -> sweep(elm, stop, onLive)
            "koeo:air", "koeo:rail", "koeo:dpf" -> koeo(elm, t.special.substringAfter(':'), f, stop, onLive)
            "cold" -> cold(elm, stop, onLive)
            "snap" -> snap(elm, stop, onLive)
            "crankrpm" -> crankRpm(elm, stop, onLive)
            "hold" -> hold(elm, f, stop, onLive)
            else -> band(elm, t, f, stop, onLive, timeoutS)
        }
    } catch (q: Quit) { Result(null, q.message!!) }
    /** 재다가 그만둘 때(멈춤·조건이 안 맞음) */
    private class Quit(m: String) : RuntimeException(m)
    private fun ms() = System.currentTimeMillis()
    private fun scaled(s: Int) = (s * 1000 / speedUp).toLong()

    // ── 시동을 끄고 재는 시험 ──

    /** 시동을 끄고 키만 켠 상태가 될 때까지 기다려요. 키를 껐다 켜는 동안 답이 끊기는 건 정상이에요 */
    private fun stopped(o: ObdService, defs: List<dev.semanti.scan.core.obd.PidDef>, stop: () -> Boolean, onLive: (Live) -> Unit, again: String = "시동을 끄고 키만 다시 켜 주세요"): Map<String, Double> {
        val all = listOf(Pids.find("rpm")!!) + defs; val t0 = ms(); var n = 0
        while (true) {
            if (stop()) throw Quit("멈췄어요")
            if (ms() - t0 > scaled(150)) throw Quit("시동을 끄고 키만 켠 상태가 되지 않았어요. 준비되면 다시 해 주세요")
            val v = runCatching { ObdService.engineOnly(o.readPids(all)) }.getOrElse { emptyList() }.associate { it.def.key to it.value }
            val rpm = v["rpm"]
            if (rpm != null && rpm < 50) { if (++n >= 2) return v } else n = 0
            onLive(Live(Phase.WAIT, rpm?.toInt(), null, 0.0, if (rpm == null) "키를 ON 으로 켜 주세요. 시동은 걸지 않아요" else if (rpm >= 50) again else "확인하는 중이에요"))
            if (v.isEmpty()) Thread.sleep(250)
        }
    }

    /** 멈춘 엔진에서는 답을 아는 값: 흡기압 = 대기압, 레일 압력과 DPF 차압 = 0. 다르면 센서가 틀린 거예요 */
    private fun koeo(elm: ElmConnection, what: String, f: Facts, stop: () -> Boolean, onLive: (Live) -> Unit): Result {
        val o = ObdService(elm); val live = runCatching { o.liveDefs() }.getOrElse { emptyList() }.map { it.key }.toSet()
        val keys = when (what) { "air" -> listOf("map", "boost_act", "baro"); "rail" -> listOf("frp", "rail_act"); else -> listOf("dpf_dp") }
        val defs = keys.filter { live.isEmpty() || it in live }.mapNotNull { Pids.find(it) }
        if (defs.none { it.key != "baro" }) return Result(null, "이 차는 이 값을 보내지 않아요")
        stopped(o, defs, stop, onLive)
        val total = scaled(if (what == "rail") 50 else 6); val t0 = ms(); val s = HashMap<String, MutableList<Double>>()
        while (ms() - t0 < total) {
            if (stop()) throw Quit("멈췄어요")
            val v = ObdService.engineOnly(o.readPids(defs)); v.forEach { s.getOrPut(it.def.key) { mutableListOf() } += it.value }
            val main = v.firstOrNull { it.def.key != "baro" }
            onLive(Live(Phase.HOLD, 0, null, ((ms() - t0).toDouble() / total).coerceIn(0.0, 1.0), if (what == "rail") "압력이 빠지는지 보고 있어요" else "그대로 두세요", main?.let { "${it.def.name} ${f1(it.value)}${it.def.unit}" } ?: ""))
            if (v.isEmpty()) Thread.sleep(200)
            if (what == "rail" && (main?.value ?: 1e9) < 2_000 && ms() - t0 > total / 10) break
        }
        fun last(k: String) = s[k]?.takeLast(5)?.average()
        return when (what) {
            "air" -> airOutcome(last("boost_act") ?: last("map"), last("baro"), f.kind)
            "rail" -> (last("rail_act") ?: last("frp"))?.let { Result(if (it > 5_000) "off" else "ok", "시동을 끈 뒤 ${f1(it / 1000)}MPa") } ?: Result(null, "레일 압력을 읽지 못했어요")
            else -> last("dpf_dp")?.let { Result(if (abs(it) > 0.6) "off" else "ok", "시동을 끈 뒤 %.2fkPa".format(it)) } ?: Result(null, "DPF 차압을 읽지 못했어요")
        }
    }
    fun airOutcome(p: Double?, baro: Double?, kind: EngineKind = EngineKind.UNKNOWN): Result {
        if (p == null) return Result(null, "압력을 읽지 못했어요")
        val name = if (kind == EngineKind.DIESEL) "과급압" else "흡기압"
        // 대기압을 안 보내는 차는 우리나라 고도에서 나올 수 있는 범위(해발 1,000m 쯤까지)와 견줘요
        return if (baro != null && baro in 60.0..110.0) Result(if (abs(p - baro) > 6) "off" else "ok", "$name ${f1(p)} · 대기압 ${f1(baro)}kPa")
        else Result(if (p < 86 || p > 107) "off" else "ok", "$name ${f1(p)}kPa(대기압은 보통 90~103)")
    }

    /** 하룻밤 식은 엔진에서는 냉각수·흡기·바깥 온도가 같아야 해요 */
    private fun cold(elm: ElmConnection, stop: () -> Boolean, onLive: (Live) -> Unit): Result {
        val o = ObdService(elm); val v = stopped(o, listOf("coolant", "iat", "ambient").mapNotNull { Pids.find(it) }, stop, onLive, "시동을 끄고, 여섯 시간 넘게 식힌 뒤 키만 켜 주세요")
        return coldOutcome(v["coolant"], v["iat"], v["ambient"])
    }
    fun coldOutcome(ect: Double?, iat: Double?, amb: Double?): Result {
        if (ect == null || iat == null) return Result(null, "냉각수온이나 흡기 온도를 읽지 못했어요")
        val d = "냉각수 ${f0(ect)}℃ · 흡기 ${f0(iat)}℃" + (amb?.let { " · 바깥 ${f0(it)}℃" } ?: "")
        val hot = Result(null, "$d — 아직 덜 식은 것 같아요. 여섯 시간 넘게 세운 뒤 다시 해 주세요")
        if (amb != null && amb in -35.0..60.0) { val de = ect - amb; val di = iat - amb
            return when { abs(de) <= 9 && abs(di) <= 9 -> Result("ok", d); abs(di) <= 9 -> if (de > 0 && ect in 45.0..110.0) hot else Result("ect", d); abs(de) <= 9 -> Result("iat", d); else -> hot } }
        val x = ect - iat
        return when { abs(x) <= 9 -> Result("ok", d); x > 0 && ect in 45.0..110.0 && iat < 60 -> hot; abs(x) > 14 -> Result(if (iat < -30 || iat > 70) "iat" else "ect", d); else -> Result(null, "$d — 차이가 애매해요. 더 식힌 뒤 다시 해 주세요") }
    }
    private fun f0(v: Double) = "%.0f".format(v)

    /** 직접 분사 가솔린: 시동을 끈 뒤 연료 압력이 버티는지(인젝터가 새면 금방 빠져요) */
    private fun hold(elm: ElmConnection, f: Facts, stop: () -> Boolean, onLive: (Live) -> Unit): Result {
        val o = ObdService(elm); val def = Pids.find("frp")!!
        val run = f.idle["frp"]?.avg ?: ObdService.engineOnly(o.readPids(listOf(def))).firstOrNull()?.value ?: return Result(null, "이 차는 연료 압력을 보내지 않아요")
        val first = stopped(o, listOf(def), stop, onLive, "시동을 끄고 바로 키만 다시 켜 주세요")["frp"] ?: return Result(null, "연료 압력을 읽지 못했어요")
        val total = scaled(60); val t0 = ms(); var last = first
        while (ms() - t0 < total) {
            if (stop()) throw Quit("멈췄어요")
            ObdService.engineOnly(o.readPids(listOf(def))).firstOrNull()?.let { last = it.value } ?: Thread.sleep(200)
            onLive(Live(Phase.HOLD, 0, null, (ms() - t0).toDouble() / total, "그대로 두세요", "연료 압력 ${f1(last / 1000)}MPa")); Thread.sleep((200 / speedUp).toLong())
        }
        return holdOutcome(run, first, last)
    }
    fun holdOutcome(run: Double, first: Double, last: Double): Result {
        val d = "공회전 ${f1(run / 1000)} → 끈 직후 ${f1(first / 1000)} → 1분 뒤 ${f1(last / 1000)}MPa"
        return if (run < 1_500) Result(null, "$d — 직접 분사 엔진이 아니라서 이 시험은 뜻이 없어요") else Result(if (last < maxOf(run * 0.35, 1_000.0) || last < first * 0.5) "drop" else "ok", d)
    }

    /** 급가속으로 앞 산소센서를 농후·희박 끝까지 몰아 보기 */
    private fun snap(elm: ElmConnection, stop: () -> Boolean, onLive: (Live) -> Unit): Result {
        val o = ObdService(elm); val defs = listOf("rpm", "o2_b1s1").mapNotNull { Pids.find(it) }; val total = 14_000.0; val t0 = ms(); val o2 = mutableListOf<Double>(); val r = mutableListOf<Double>()
        while (ms() - t0 < total) {
            if (stop()) throw Quit("멈췄어요")
            val v = ObdService.engineOnly(o.readPids(defs)).associate { it.def.key to it.value }; val t = (ms() - t0) / total
            v["o2_b1s1"]?.let { o2 += it }; v["rpm"]?.let { r += it }; if (v.isEmpty()) Thread.sleep(150)
            onLive(Live(Phase.RUN, v["rpm"]?.toInt(), null, t, if (t < 0.15) "준비하세요" else if (t < 0.85) "짧게 콱 밟았다 떼기를 세 번" else "발을 떼세요", v["o2_b1s1"]?.let { "앞 산소센서 %.2fV".format(it) } ?: ""))
        }
        return snapOutcome(o2, r)
    }
    fun snapOutcome(o2: List<Double>, rpm: List<Double>): Result {
        if (o2.size < 6 || rpm.size < 6) return Result(null, "값이 너무 적게 왔어요(${o2.size}개)")
        if (rpm.max() - rpm.min() < 500) return Result(null, "회전수가 거의 안 올라갔어요(${rpm.min().toInt()}→${rpm.max().toInt()}rpm). 더 세게 밟아 주세요")
        val hi = o2.max(); val lo = o2.min(); val d = "%.2f~%.2fV".format(lo, hi)
        return Result(if (hi - lo < 0.15) "stuck" else if (hi >= 0.65 && lo <= 0.25) "ok" else "slow", d)
    }
    /** 촉매 앞뒤 산소센서가 흔들리는 크기 비교 */
    fun catOutcome(front: Stat?, rear: Stat?): Result {
        if (rear == null || rear.n < 8) return Result(null, "뒤 산소센서 값을 읽지 못했어요")
        val d = (front?.let { "앞 %.2fV · ".format(it.span) } ?: "") + "뒤 %.2fV 폭으로 흔들려요".format(rear.span)
        return Result(when { rear.span < 0.03 && (rear.avg < 0.08 || rear.avg in 0.42..0.48) -> "flat"; rear.span > 0.35 && (front == null || front.span < 0.1 || rear.std > front.std * 0.6) -> "swing"; else -> "ok" }, d)
    }

    /** 크랭킹하는 동안 회전수가 나오는지. 안 나오면 엔진은 분사도 점화도 못 해요 */
    private fun crankRpm(elm: ElmConnection, stop: () -> Boolean, onLive: (Live) -> Unit): Result {
        val o = ObdService(elm); val def = listOf(Pids.find("rpm")!!); val total = 15_000.0; val t0 = ms(); val r = mutableListOf<Double>(); val volts = mutableListOf<Double>()
        while (ms() - t0 < total) {
            if (stop()) throw Quit("멈췄어요")
            val t = ms() - t0; val a = runCatching { ObdService.engineOnly(o.readPids(def)) }.getOrElse { emptyList() }.firstOrNull()?.value; val x = elm.batteryVoltage()
            a?.let { r += it }; x?.let { volts += it }; if (a == null && x == null) Thread.sleep(80)
            onLive(Live(Phase.RUN, a?.toInt(), null, t / total, when { t < 3000 -> "시동은 아직 걸지 마세요 · ${((3000 - t) / 1000) + 1}초"; t < 10_000 -> "지금 5초쯤 시동을 걸어 주세요"; else -> "그대로 두세요" }, x?.let { "%.1fV".format(it) } ?: ""))
        }
        return crankRpmOutcome(r, volts)
    }
    fun crankRpmOutcome(rpm: List<Double>, volts: List<Double>): Result {
        val top = rpm.maxOrNull(); val dip = if (volts.size >= 4) volts.take(3).average() - volts.min() else 0.0
        val d = "가장 높은 회전수 ${top?.toInt() ?: "-"}rpm · 전압 ${f1(dip)}V 떨어짐"
        return when { (top ?: 0.0) < 40 && dip < 0.6 -> Result(null, "$d — 스타터가 도는 걸 못 봤어요. 다시 해 주세요"); (top ?: 0.0) < 40 -> Result("none", d); top!! < 150 -> Result("slow", d); else -> Result("ok", d) }
    }

    private fun band(elm: ElmConnection, t: DiagTest, f: Facts, stop: () -> Boolean, onLive: (Live) -> Unit, timeoutS: Int): Result {
        val o = ObdService(elm); val rpmDef = Pids.find("rpm")!!
        val want = when (t.id) {
            "trim_2500" -> listOf("stft1", "ltft1", "stft2", "ltft2", "o2_b1s1", "maf", "map"); "charge_load" -> listOf("ecu_voltage"); "rail_2000" -> listOf("frp", "rail_cmd", "rail_act", "load"); "dpf_2500" -> listOf("dpf_dp", "dpf_regen"); "cat_2500" -> listOf("o2_b1s1", "o2_b1s2"); "air_2000" -> listOf("maf", "map"); else -> listOf("coolant")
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
            "cat_2500" -> catOutcome(st["o2_b1s1"], st["o2_b1s2"])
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
        // 24V 차는 반으로 나눠 12V 기준과 견줘요. 변환 젠더가 만든 전압으로는 판정하지 않아요
        if (r.rest != null && dev.semanti.scan.core.heavy.Volts.converted(r.rest)) return Result(null, dev.semanti.scan.core.heavy.Volts.CONVERTED)
        val min = r.crankMin?.div(dev.semanti.scan.core.heavy.Volts.k(r.rest))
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
            return Result(when { (ct ?: 0.0) > 2.0 -> "long"; (sw ?: 0.0) > 35 -> "swing"; (g ?: 0.0) > 0.03 -> "body"; g == null -> null; else -> "ok" }, d + if (g == null) " · 떨림은 못 쟀어요" else "")
        }
        val half = peaks.firstOrNull { p -> p["match"]?.toString()?.let { it.contains("0.5") || it.contains("실화") } == true && (num(p["prominenceDb"]) ?: 0.0) > 8 }
        val fire = peaks.firstOrNull { p -> p["match"]?.toString()?.let { it.contains("폭발") || it.contains("점화") } == true && (num(p["prominenceDb"]) ?: 0.0) > 8 }
        // 떨림을 못 쟀으면 '떨림이 없다'고 하지 않아요
        if (g == null) return Result(null, "떨림을 재지 못해서 판정할 수 없어요" + if (r["sound"].obj().let { it.isNotEmpty() && it["error"] == null && it["muted"] != true }) ". 소리는 '소리·진동'에서 볼 수 있어요" else "")
        val d = listOfNotNull(g?.let { "떨림 %.3fg".format(it) }, peaks.firstOrNull()?.let { "가장 큰 떨림 ${it["hz"]}Hz" + (it["match"]?.let { m -> "($m)" } ?: "") }).joinToString(" · ").ifBlank { "소리만 쟀어요" }
        return Result(when { half != null && (g ?: 0.0) > 0.01 -> "half"; fire != null && (g ?: 0.0) > 0.02 -> "firing"; else -> "ok" }, d)
    }

    /** 재려면 이 가운데 하나는 차가 보내 줘야 해요 */
    private val NEED = mapOf("trim_2500" to listOf("stft1", "ltft1"), "rail_2000" to listOf("frp", "rail_act"), "air_2000" to listOf("maf"), "dpf_2500" to listOf("dpf_dp"),
        "koeo_map" to listOf("map", "boost_act"), "koeo_rail" to listOf("frp", "rail_act"), "koeo_dpf" to listOf("dpf_dp"), "o2_snap" to listOf("o2_b1s1"), "cat_2500" to listOf("o2_b1s2"), "rail_hold" to listOf("frp"), "cold_match" to listOf("iat"))
    /** 이 차에서 뜻이 있는 시험인지: 센서를 읽었는데 필요한 값이 하나도 없으면 권하지 않아요 */
    /** 전기차에는 시동 거는 순간도, 엔진 회전수도, 벨트도 없어요 */
    private fun engineOnly(t: DiagTest) = t.rpm != null || t.special != null && t.special != "resample" || t.id in setOf("belt_look", "alt_out")
    fun possible(t: DiagTest, f: Facts): Boolean = !(f.kind == EngineKind.EV && engineOnly(t)) && (NEED[t.id]?.let { n -> f.idle.isEmpty() || n.any { it in f.idle } } ?: true) && (t.id != "rail_hold" || (f.idle["frp"]?.avg ?: 0.0) in 1_500.0..40_000.0)

    /** 지금 상태에서 할 수 있는 측정인지. 안 되면 이유 */
    fun blocked(t: DiagTest, connected: Boolean, kind: EngineKind): String? = when {
        !t.auto -> null
        t.special?.startsWith("capture") == true -> null
        !connected -> "진단기를 연결해야 잴 수 있어요"
        kind == EngineKind.EV && t.rpm != null -> "전기차에는 해당 없어요"
        else -> null
    }
}
