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
 * 앱이 직접 재는 확인 시험. 사람이 할 일(시동 끄기 · 페달 밟기)은 하나씩 안내하고([Guide]), 했는지는 차의 값으로 알아채요.
 * 차에 아무것도 쓰지 않아요(읽기만).
 */
object Measure {
    /** 자체 검사에서 시간을 줄일 때만 바꿔요(실제 차에서는 늘 1) */
    @Volatile var speedUp = 1.0
    /** outcome 이 null 이면 결과를 못 낸 것(이유는 detail) */
    data class Result(val outcome: String?, val detail: String, val facts: Facts? = null)

    private fun f1(v: Double) = "%.1f".format(v)
    private fun pct(v: Double) = "%+.0f%%".format(v)

    /** 녹음이 필요한 시험은 앱이 따로 돌리고 [capture] 로 해석해요 */
    fun needsCapture(t: DiagTest) = t.special?.startsWith("capture") == true

    /** @param relink 시동 거는 순간 진단기가 꺼졌을 때 다시 붙이는 일(앱이 해 줘요) */
    fun run(elm: ElmConnection, t: DiagTest, f: Facts, stop: () -> Boolean = { false }, onGuide: (Guide) -> Unit = {}, timeoutS: Int = 90, relink: () -> ElmConnection? = { null }): Result = try {
        // 사람이 시동을 끄고 페달을 밟고 나서야 "이 차는 안 돼요" 하지 않게 먼저 봐요
        NEED[t.id]?.let { n -> val live = runCatching { ObdService(elm).liveDefs() }.getOrElse { emptyList() }.map { it.key }; if (live.isNotEmpty() && n.none { it in live }) throw Quit("이 차는 이 시험에 필요한 값을 보내지 않아요(${n.mapNotNull { Pids.find(it)?.name }.joinToString(" 또는 ")})") }
        when (t.special) {
            "crank" -> crank(elm, f, stop, onGuide, relink)
            "sweep" -> sweep(elm, stop, onGuide)
            "koeo:air", "koeo:rail", "koeo:dpf" -> koeo(elm, t.special.substringAfter(':'), f, stop, onGuide)
            "cold" -> cold(elm, stop, onGuide)
            "snap" -> snap(elm, stop, onGuide)
            "crankrpm" -> crankRpm(elm, stop, onGuide)
            "hold" -> hold(elm, f, stop, onGuide)
            else -> band(elm, t, f, stop, onGuide, timeoutS)
        }
    } catch (q: Quit) { Result(null, q.message!!) }
    /** 안내를 내보내는 곳. 할 일 차례는 시험마다 하나예요 */
    private class Show(val plan: List<String>, val out: (Guide) -> Unit) {
        operator fun invoke(at: Int, say: String, more: String = "", act: Boolean = false, key: String = say, progress: Double? = null, left: Int? = null, rpm: Double? = null, band: IntRange? = null, value: String = "") =
            out(Guide(plan, at, say, more, act, key, progress?.coerceIn(0.0, 1.0), left, rpm?.toInt(), band, value))
    }
    /** 재다가 그만둘 때(멈춤·조건이 안 맞음) */
    private class Quit(m: String) : RuntimeException(m)
    private fun ms() = System.currentTimeMillis()
    private fun scaled(s: Int) = (s * 1000 / speedUp).toLong()

    /** 읽다가 한 번 빠지는 건 흔해요(키를 껐다 켤 때, 시동 걸 때). 진단기가 끊긴 것만 그만둬요 */
    private fun read(elm: ElmConnection, o: ObdService, defs: List<dev.semanti.scan.core.obd.PidDef>) = ObdService.engineOnly(o.readPids(defs)).also { if (it.isEmpty() && elm.dead) throw Quit("진단기와 연결이 끊겼어요. 다시 연결하고 해 주세요") }
    private const val SILENT = "차가 값을 보내지 않아요. 시동과 진단기 연결을 확인해 주세요"
    /** 산소센서와 촉매는 데워져야 제대로 움직여요. 차가우면 멀쩡한 것도 고장으로 나와요 */
    private fun warm(elm: ElmConnection, o: ObdService) { val c = read(elm, o, listOf(Pids.find("coolant")!!)).firstOrNull()?.value ?: return
        if (c < 60) throw Quit("엔진이 아직 차가워요(냉각수 ${c.toInt()}℃). 산소센서는 데워져야 움직이니, 5분쯤 달리거나 공회전으로 데운 뒤 다시 해 주세요") }

    // ── 시동을 끄고 재는 시험 ──

    /** 시동을 끄고 키만 켠 상태가 될 때까지 안내하며 기다려요. 키를 껐다 켜는 동안 답이 끊기는 건 정상이에요. [key] 는 '키만 켜기'가 몇 번째 할 일인지 */
    private fun stopped(elm: ElmConnection, o: ObdService, defs: List<dev.semanti.scan.core.obd.PidDef>, stop: () -> Boolean, show: Show, off: String = "꺼지면 키만 다시 켜 달라고 할게요", key: Int = 1): Map<String, Double> {
        val all = listOf(Pids.find("rpm")!!) + defs; val t0 = ms(); var n = 0; var mute = 0
        while (true) {
            if (stop()) throw Quit("멈췄어요")
            if (ms() - t0 > scaled(150)) throw Quit("시동을 끄고 키만 켠 상태가 되지 않았어요. 준비되면 다시 해 주세요")
            val v = read(elm, o, all).associate { it.def.key to it.value }
            val rpm = v["rpm"]
            if (rpm != null && rpm < 50) { mute = 0; if (++n >= 2) return v } else { n = 0
                if (rpm != null) { mute = 0; show(0, "시동을 꺼 주세요", off, act = true, key = "off", rpm = rpm) }
                else if (++mute >= 2) show(key, "키만 켜 주세요. 시동은 걸지 않아요", Coach.KEY, act = true, key = "key") }
            if (v.isEmpty()) Thread.sleep(250)
        }
    }
    /** 재는 사이에 키가 꺼지면 다시 켜 달라고 해요 */
    private fun lost(show: Show, silent: Long) { if (silent > 3_000) show(1, "키가 꺼졌어요. 키만 다시 켜 주세요", Coach.KEY, act = true, key = "key2") }
    private val KOEO = listOf("시동 끄기", "키만 켜기", "그대로 두고 재기")

    /** 멈춘 엔진에서는 답을 아는 값: 흡기압 = 대기압, 레일 압력과 DPF 차압 = 0. 다르면 센서가 틀린 거예요 */
    private fun koeo(elm: ElmConnection, what: String, f: Facts, stop: () -> Boolean, onGuide: (Guide) -> Unit): Result {
        val o = ObdService(elm); val live = runCatching { o.liveDefs() }.getOrElse { emptyList() }.map { it.key }.toSet(); val show = Show(KOEO, onGuide)
        val keys = when (what) { "air" -> listOf("map", "boost_act", "baro"); "rail" -> listOf("frp", "rail_act"); else -> listOf("dpf_dp") }
        val defs = keys.filter { live.isEmpty() || it in live }.mapNotNull { Pids.find(it) }
        if (defs.none { it.key != "baro" }) return Result(null, "이 차는 이 값을 보내지 않아요")
        stopped(elm, o, defs, stop, show)
        val total = scaled(if (what == "rail") 50 else 6); val t0 = ms(); val s = HashMap<String, MutableList<Double>>(); var heard = t0
        while (ms() - t0 < total) {
            if (stop()) throw Quit("멈췄어요")
            val v = read(elm, o, defs); v.forEach { s.getOrPut(it.def.key) { mutableListOf() } += it.value }; if (v.isNotEmpty()) heard = ms()
            val main = v.firstOrNull { it.def.key != "baro" }; val dt = ms() - t0
            if (ms() - heard > 3_000) lost(show, ms() - heard)
            else show(2, "그대로 두세요", if (what == "rail") "압력이 저절로 빠지는지 보고 있어요" else "시동을 걸지 말고 기다려 주세요", key = "hold", progress = dt.toDouble() / total, left = ((total - dt) / 1000 + 1).toInt(), value = main?.let { "${it.def.name} ${f1(it.value)}${it.def.unit}" } ?: "")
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
    private fun cold(elm: ElmConnection, stop: () -> Boolean, onGuide: (Guide) -> Unit): Result {
        val o = ObdService(elm)
        // 시동이 걸려 있으면 오늘은 할 수 없는 시험이에요. 끄라고 하고 기다리게 하지 않아요
        if ((Coach.rpm(o) ?: 0.0) >= 50) return Result(null, "시동이 걸려 있어서 지금은 할 수 없어요. 여섯 시간 넘게 세워 둔 뒤, 시동을 걸기 전에 다시 해 주세요")
        val v = stopped(elm, o, listOf("coolant", "iat", "ambient").mapNotNull { Pids.find(it) }, stop, Show(listOf("세워 두기", "키만 켜기", "그대로 두고 재기"), onGuide))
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
    private fun hold(elm: ElmConnection, f: Facts, stop: () -> Boolean, onGuide: (Guide) -> Unit): Result {
        val o = ObdService(elm); val def = Pids.find("frp")!!; val show = Show(listOf("시동 끄기", "바로 키만 켜기", "1분 그대로 두기"), onGuide)
        val run = f.idle["frp"]?.avg ?: read(elm, o, listOf(def)).firstOrNull()?.value ?: return Result(null, "이 차는 연료 압력을 보내지 않아요")
        val first = stopped(elm, o, listOf(def), stop, show, "꺼지면 바로 키만 다시 켜야 해요")["frp"] ?: return Result(null, "연료 압력을 읽지 못했어요")
        val total = scaled(60); val t0 = ms(); var last = first; var heard = t0
        while (ms() - t0 < total) {
            if (stop()) throw Quit("멈췄어요")
            read(elm, o, listOf(def)).firstOrNull()?.let { last = it.value; heard = ms() } ?: Thread.sleep(200); val dt = ms() - t0
            if (ms() - heard > 3_000) lost(show, ms() - heard)
            else show(2, "그대로 두세요", "연료 압력이 버티는지 보고 있어요", key = "hold", progress = dt.toDouble() / total, left = ((total - dt) / 1000 + 1).toInt(), value = "연료 압력 ${f1(last / 1000)}MPa"); Thread.sleep((200 / speedUp).toLong())
        }
        return holdOutcome(run, first, last)
    }
    fun holdOutcome(run: Double, first: Double, last: Double): Result {
        val d = "공회전 ${f1(run / 1000)} → 끈 직후 ${f1(first / 1000)} → 1분 뒤 ${f1(last / 1000)}MPa"
        return if (run < 1_500) Result(null, "$d — 직접 분사 엔진이 아니라서 이 시험은 뜻이 없어요") else Result(if (last < maxOf(run * 0.35, 1_000.0) || last < first * 0.5) "drop" else "ok", d)
    }

    /** 급가속으로 앞 산소센서를 농후·희박 끝까지 몰아 보기. 밟는 것을 회전수로 세어서 세 번 다 하면 끝나요 */
    private fun snap(elm: ElmConnection, stop: () -> Boolean, onGuide: (Guide) -> Unit): Result {
        val o = ObdService(elm); val defs = listOf("rpm", "o2_b1s1").mapNotNull { Pids.find(it) }; val o2 = mutableListOf<Double>(); val r = mutableListOf<Double>(); val show = Show(listOf("공회전으로 두기", "콱 밟았다 떼기 세 번", "발 떼고 기다리기"), onGuide); warm(elm, o)
        var stage = 0; var since = ms(); var calm = ms(); var base = 800.0; var up = false; var done = 0; var heard = ms(); var last = 0.0
        while (true) {
            if (stop()) throw Quit("멈췄어요")
            val v = read(elm, o, defs).associate { it.def.key to it.value }; val now = ms(); val rpm = v["rpm"]; val o2v = v["o2_b1s1"]?.let { "앞 산소센서 %.2fV".format(it) } ?: ""
            if (v.isEmpty()) { if (now - heard > scaled(60)) throw Quit(SILENT); if (stage == 0 && now - heard > 2_500) { calm = now; show(0, "시동을 걸어 주세요", "차가 답하지 않아요. 키가 꺼져 있으면 켜고 걸어 주세요", act = true, key = "start"); Thread.sleep(150); continue }; Thread.sleep(100) } else heard = now
            if (rpm != null) last = rpm
            if (stage > 0) { v["o2_b1s1"]?.let { o2 += it }; rpm?.let { r += it } }
            when (stage) {
                0 -> { if (rpm == null || rpm < 400 || rpm > 1_500) calm = now else base = rpm
                    if (now - calm > scaled(2)) { stage = 1; since = now } else if (now - since > scaled(90)) throw Quit("공회전 상태가 되지 않았어요. 시동을 걸고 다시 해 주세요")
                    if (stage == 0) if (rpm != null && rpm < 400) show(0, "시동을 걸어 주세요", Coach.START, act = true, key = "start", rpm = rpm) else show(0, "공회전으로 두세요", Coach.PARK, key = "idle", rpm = rpm) }
                1 -> { // 짧게 밟은 것도 놓치지 않게, 올라갔다 내려온 것을 한 번으로 세요
                    if (rpm != null) { if (rpm > base + 600) up = true else if (up && rpm < base + 400) { up = false; done++ } }
                    if (done >= 3 || done >= 1 && now - since > scaled(35)) { stage = 2; since = now }
                    else if (now - since > scaled(45)) { stage = 3; break }
                    else show(1, if (done == 0) "가속 페달을 콱 밟았다 바로 떼세요. 세 번이에요" else if (done == 1) "한 번 더. 콱 밟았다 떼세요" else "마지막이에요. 콱 밟았다 떼세요", "짧고 세게 밟아요(${done}/3)", act = true, key = "snap$done", progress = done / 3.0, rpm = rpm ?: last, value = o2v) }
                2 -> { show(2, "됐어요. 발을 떼고 기다리세요", key = "release", rpm = rpm ?: last, value = o2v); if (now - since > scaled(3)) break }
            }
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
    private fun crankRpm(elm: ElmConnection, stop: () -> Boolean, onGuide: (Guide) -> Unit): Result {
        val o = ObdService(elm); val show = Show(listOf("시동 끄고 키만 켜기", "5초쯤 시동 걸기", "그대로 두기"), onGuide); val r = mutableListOf<Double>(); val volts = mutableListOf<Double>()
        stopped(elm, o, emptyList(), stop, show, key = 0)
        var base = 0.0; for (i in 0 until 12) { runCatching { elm.batteryVoltage() }.getOrNull()?.let { volts += it }; if (volts.size >= 4) break; show(0, "그대로 두세요. 아직 걸지 않아요", key = "rest") }
        if (volts.isNotEmpty()) base = volts.sorted()[volts.size / 2]
        val k = dev.semanti.scan.core.heavy.Volts.k(base); val t0 = ms(); var began = 0L; var low = 0L; var ran = 0L
        while (true) {
            if (stop()) throw Quit("멈췄어요")
            val x = runCatching { elm.batteryVoltage() }.getOrNull(); val a = read(elm, o, listOf(Pids.find("rpm")!!)).firstOrNull()?.value; val now = ms()
            a?.let { r += it }; x?.let { volts += it }; if (a == null && x == null) Thread.sleep(80)
            val dip = x != null && base > 0 && x < base - 0.6 * k; val turn = (a ?: 0.0) >= 40
            if (dip || turn) { if (began == 0L) began = now; low = now }
            if ((a ?: 0.0) > 500) { if (ran == 0L) ran = now } else ran = 0L
            if (began == 0L) { if (now - t0 > scaled(75)) break; show(1, "지금 5초쯤 시동을 거세요", "안 걸려도 괜찮아요. 스타터가 도는 동안 회전수가 나오는지 봐요", act = true, key = "start5", rpm = a, value = x?.let { "%.1f V".format(it) } ?: "") }
            else { val dt = now - began; show(1, if (ran != 0L) "걸렸어요. 그대로 두세요" else "계속 돌려 주세요", key = if (ran != 0L) "ran" else "keep", progress = dt / 5_000.0, left = ((5_000 - dt) / 1000 + 1).toInt().coerceAtLeast(1), rpm = a, value = x?.let { "%.1f V".format(it) } ?: "")
                if (dt > 6_000 || ran != 0L && now - ran > 800 || now - low > 1_200) break }
        }
        show(2, "됐어요. 이제 멈춰도 돼요", key = "release")
        return crankRpmOutcome(r, volts)
    }
    fun crankRpmOutcome(rpm: List<Double>, volts: List<Double>): Result {
        val top = rpm.maxOrNull(); val dip = if (volts.size >= 4) volts.take(3).average() - volts.min() else 0.0
        val d = "가장 높은 회전수 ${top?.toInt() ?: "-"}rpm · 전압 ${f1(dip)}V 떨어짐"
        return when { (top ?: 0.0) < 40 && dip < 0.6 -> Result(null, "$d — 스타터가 도는 걸 못 봤어요. 다시 해 주세요"); (top ?: 0.0) < 40 -> Result("none", d); top!! < 150 -> Result("slow", d); else -> Result("ok", d) }
    }

    /** 회전수 조건을 맞추게 안내하고, 맞는 동안 잰 값만 써요 */
    private fun band(elm: ElmConnection, t: DiagTest, f: Facts, stop: () -> Boolean, onGuide: (Guide) -> Unit, timeoutS: Int): Result {
        val o = ObdService(elm); val rpmDef = Pids.find("rpm")!!
        val want = when (t.id) {
            "trim_2500" -> listOf("stft1", "ltft1", "stft2", "ltft2", "o2_b1s1", "maf", "map"); "charge_load" -> listOf("ecu_voltage"); "rail_2000" -> listOf("frp", "rail_cmd", "rail_act", "load"); "dpf_2500" -> listOf("dpf_dp", "dpf_regen"); "cat_2500" -> listOf("o2_b1s1", "o2_b1s2"); "air_2000" -> listOf("maf", "map"); else -> listOf("coolant")
        }
        val live = runCatching { o.liveDefs() }.getOrElse { emptyList() }.map { it.key }.toSet()
        val defs = listOf(rpmDef) + want.filter { live.isEmpty() || it in live }.mapNotNull { Pids.find(it) }
        val before = if (t.id == "misfire_now") misfires(o) else emptyMap()
        if (t.id == "cat_2500") try { warm(elm, o) } catch (q: Quit) { return Result(null, q.message!!) }
        val s = HashMap<String, MutableList<Double>>(); val band = t.rpm ?: 0..9999; val need = t.holdS * 1000.0 / speedUp
        val load = t.id == "charge_load"; val pedal = band.first >= 1_300; val aim = (band.first + band.last) / 2 / 100 * 100
        val show = Show(listOf("시동 걸기") + (if (load) listOf("전기 모두 켜기", "그대로 두기") else if (pedal) listOf("%,d~%,drpm 맞추기".format(band.first, band.last), "${t.holdS}초 유지하기", "발 떼기") else listOf("발 떼고 공회전", "${t.holdS}초 그대로 두기")), onGuide)
        // 범위 끝에 걸치면 조금만 흔들려도 들락날락해요. 처음에는 안쪽까지 들어오게 하고, 들어온 뒤에는 범위 전체를 봐줘요
        val edge = if (pedal) (band.last - band.first) * 15 / 100 else 0; var out = 0L
        var held = 0.0; val t0 = ms(); var last = t0; var heard = t0; var lit = if (load) 0L else -1L; var cold = 0L
        while (held < need) {
            if (stop()) return Result(null, "멈췄어요")
            // 시동을 걸고 전기를 켜는 동안은 회전수를 맞추는 시간에 넣지 않아요
            if (ms() - t0 - cold > timeoutS * 1000L + need) return Result(null, if (heard == t0) SILENT else "회전수 조건(${band.first}~${band.last}rpm)을 ${t.holdS}초 동안 맞추지 못했어요. 준비되면 다시 해 주세요")
            val v = read(elm, o, defs)
            val now = ms(); val dt = (now - last).coerceAtMost(1500); last = now
            val rpm = v.firstOrNull { it.def.key == "rpm" }?.value
            // 시동을 거는 동안에는 차가 잠깐 답을 멈춰요. 그 정도로 그만두지 않아요
            if (v.isEmpty()) { if (now - heard > scaled(60)) return Result(null, SILENT)
                if (now - t0 < scaled(100)) cold += dt
                if (now - heard > 2_500) show(0, "시동을 걸어 주세요", "차가 답하지 않아요. 키가 꺼져 있으면 켜고 걸어 주세요", act = true, key = "start"); Thread.sleep(150); continue }
            heard = now
            if (rpm != null && rpm < 300) { if (now - t0 < scaled(100)) cold += dt; held = 0.0; s.clear()
                // 하이브리드는 계기판에 READY 가 떠 있어도 엔진이 쉬고 있을 때가 많아요
                if (f.kind == EngineKind.HYBRID) show(0, "엔진이 쉬고 있어요. 엔진이 돌게 해 주세요", "시동을 건 채 기어 P 에서 가속 페달을 살짝 밟거나 히터를 세게 틀면 엔진이 돌아요", act = true, key = "start", rpm = rpm)
                else show(0, "시동을 걸어 주세요", Coach.START, act = true, key = "start", rpm = rpm); continue }
            if (lit >= 0) { val left = scaled(8) - lit; if (left > 0) { lit += dt; cold += dt; show(1, "전조등 · 열선 · 송풍기를 모두 켜 주세요", "켜진 채로 충전 전압을 재요", act = true, key = "load", left = (left / 1000 + 1).toInt(), rpm = rpm); continue } }
            val ok = rpm != null && rpm.toInt() in (if (held > 0) band else band.first + edge..band.last - edge)
            if (ok) { out = 0; held += dt.toDouble().coerceAtLeast(1.0); v.forEach { s.getOrPut(it.def.key) { mutableListOf() } += it.value } }
            // 잠깐 벗어난 것은 세지만 않아요. 1초 넘게 벗어나면 처음부터 다시 세요
            else if (held > 0) { out += dt; if (out > scaled(1) && held < need * 0.7) { held = 0.0; s.clear() } }
            val value = v.firstOrNull { it.def.key != "rpm" }?.let { "${it.def.name} ${f1(it.value)}${it.def.unit}" } ?: ""
            val lim = t.rpm?.takeIf { pedal }
            if (rpm == null) show(1, "회전수를 읽는 중이에요", key = "")
            else if (ok) show(2, if (pedal) "좋아요. 그대로 유지하세요" else "그대로 두세요", if (pedal) "이만큼만 밟고 있으면 돼요" else "", key = "hold", progress = held / need, left = ((need - held) / 1000 + 1).toInt(), rpm = rpm, band = lim, value = value)
            else if (rpm > band.last - edge) show(1, if (pedal) "조금 놓으세요" else "페달에서 발을 떼세요", act = true, key = "less", rpm = rpm, band = lim, value = value)
            else if (rpm < band.first - 500) show(1, "가속 페달을 밟아 %,drpm 에 맞추세요".format(aim), Coach.PARK, act = true, key = "rev", rpm = rpm, band = lim, value = value)
            else show(1, "조금만 더 밟으세요", act = true, key = "more", rpm = rpm, band = lim, value = value)
        }
        if (pedal) { show(3, "됐어요. 발을 떼세요", act = true, key = "release", progress = 1.0); Thread.sleep((900 / speedUp).toLong()) }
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

    private fun crank(elm: ElmConnection, f: Facts, stop: () -> Boolean, onGuide: (Guide) -> Unit, relink: () -> ElmConnection?): Result {
        val run = BatteryTest.guided(elm, stop, relink = relink, onGuide = onGuide); if (run.why != null) return Result(null, run.why)
        val r = run.result(); val V = dev.semanti.scan.core.heavy.Volts
        // 24V 차는 반으로 나눠 12V 기준과 견줘요. 변환 젠더가 만든 전압으로는 판정하지 않아요
        if (r.rest != null && V.converted(r.rest)) return Result(null, V.CONVERTED)
        if (run.dropped) return Result(null, BatteryTest.DROPPED)
        val d = listOfNotNull(r.rest?.let { "정지 ${f1(it)}V" }, r.crankMin?.let { "크랭킹 최저 ${f1(it)}V" }, r.running?.let { "시동 후 ${f1(it)}V" }, "시동은 안 걸림".takeIf { run.started == false }).joinToString(" · ")
        val min = r.crankMin?.div(V.k(r.rest)) ?: return Result(null, if (f.kind == EngineKind.HYBRID) "$d — 하이브리드는 구동 배터리로 엔진을 돌려서 시동 걸 때 12V 전압이 거의 안 떨어져요. 이 시험으로는 배터리 힘을 볼 수 없어요" else "$d — 시동은 걸렸는데 전압이 떨어지는 순간을 놓쳤어요. 다시 해 주세요")
        return Result(when { min < 9.6 -> "bad"; min < 10.2 -> "weak"; else -> "ok" }, d)
    }

    /** 페달을 끝까지 밟았다 떼기. 밟는 것을 페달 값으로 보고 따라가서, 늦게 밟아도 기다려요 */
    private fun sweep(elm: ElmConnection, stop: () -> Boolean, onGuide: (Guide) -> Unit): Result {
        val o = ObdService(elm); val sup = runCatching { o.supportedPids(1).values.flatten().toSet() }.getOrElse { emptySet() }; val show = Show(listOf("시동 끄기", "키만 켜기", "끝까지 천천히 밟기", "천천히 떼기"), onGuide)
        val pedalDef = listOf("pedal_d", "rel_throttle").mapNotNull { Pids.find(it) }.firstOrNull { sup.isEmpty() || it.pid in sup } ?: return Result(null, "이 차는 페달 값을 보내지 않아요")
        val defs = listOf(pedalDef) + listOf("throttle", "throttle_cmd").mapNotNull { Pids.find(it) }.filter { sup.isEmpty() || it.pid in sup }
        stopped(elm, o, listOf(pedalDef), stop, show)   // 시동이 걸린 채 끝까지 밟으면 엔진이 최고 회전수까지 올라가요
        val p = mutableListOf<Double>(); val th = mutableListOf<Double>(); var stage = 0; var since = ms(); var base = 1e9; var top = 0.0; var grew = ms(); var heard = ms()
        while (true) {
            if (stop()) throw Quit("멈췄어요")
            val v = read(elm, o, defs); val now = ms()
            val a = v.firstOrNull { it.def.key == pedalDef.key }?.value
            if (a == null) { if (now - heard > scaled(40)) throw Quit("차가 페달 값을 보내지 않아요. 키가 켜져 있는지 봐 주세요"); lost(show, now - heard); Thread.sleep(100); continue }
            heard = now; p += a; th += v.firstOrNull { it.def.key == "throttle" }?.value ?: Double.NaN
            val value = "페달 ${a.toInt()}%" + (th.last().takeIf { !it.isNaN() }?.let { " · 스로틀 ${it.toInt()}%" } ?: "")
            when (stage) {
                0 -> { if (a < base - 0.5) { base = a; since = now }; show(1, "페달에서 발을 떼고 계세요", key = "idle", value = value); if (now - since > scaled(1)) { stage = 1; since = now; top = a; grew = now } }
                1 -> { if (a > top + 1) { top = a; grew = now }; val moved = top - base
                    if (moved < 10 && now - since > scaled(30)) return Result(null, "페달 값이 움직이지 않았어요(${base.toInt()}%). 끝까지 밟았는데도 그대로면 페달 센서나 배선을 보세요")
                    if (moved >= 10 && (a < top - 8 || top >= 97 || now - grew > scaled(3))) { stage = 2; since = now }
                    else show(2, "가속 페달을 끝까지 천천히 밟으세요", "바닥에 닿을 때까지 3초쯤 걸려요", act = true, key = "down", progress = moved / maxOf(60.0, 95 - base), value = value) }
                2 -> { show(3, "이제 천천히 떼세요", act = true, key = "up", progress = 1 - (a - base) / (top - base).coerceAtLeast(1.0), value = value); if (a < base + 4 || now - since > scaled(10)) break }
            }
        }
        if (top - base < 40) return Result(null, "페달 ${base.toInt()}→${top.toInt()}% — 끝까지 밟지 않은 것 같아요. 다시 해 주세요. 끝까지 밟았는데도 이만큼이면 페달 센서를 보세요")
        return sweepOutcome(p, th)
    }
    fun sweepOutcome(p: List<Double>, th: List<Double>): Result {
        if (p.size < 8) return Result(null, "값이 너무 적게 왔어요(${p.size}개)")
        val span = p.max() - p.min(); val t = th.filter { !it.isNaN() }; val ts = if (t.size > 5) t.max() - t.min() else null
        fun spikes(x: List<Double>) = (1 until x.size - 1).count { i -> val a = x[i] - x[i - 1]; val b = x[i + 1] - x[i]; abs(a) > 25 && abs(b) > 25 && a * b < 0 }
        val sp = spikes(p) + (if (t.size == th.size) spikes(t) else 0)
        val d = "페달 ${p.min().toInt()}→${p.max().toInt()}%" + (ts?.let { " · 스로틀 ${t.min().toInt()}→${t.max().toInt()}%" } ?: "")
        return when { span < 40 -> Result("none", d); sp > 0 -> Result("gap", "$d · 끊김 ${sp}번"); ts != null && ts < 8 -> Result(null, "$d — 페달 값은 매끄러워요. 그런데 이 차는 시동을 끈 상태에서 스로틀을 움직이지 않는 것 같아요. 시동을 건 채 센서데이터 화면에서 살짝 밟아 스로틀이 따라오는지 봐 주세요"); ts != null && ts < span * 0.35 -> Result("stuck", d); else -> Result("ok", d) }
    }

    /** 녹음에서 들린 고장 소리. 이 시험의 결과에 있는 것만, 뚜렷한 것부터 */
    private fun heard(t: DiagTest, r: Map<String, Any?>): List<Map<String, Any?>> =
        r["sound"].obj()["verdict"].obj()["findings"].arr().map { it.obj() }.filter { f -> f["fine"] != true && t.outcomes.any { it.key == f["id"] } }.sortedByDescending { it["strength"] == "뚜렷함" }

    /** 소리만으로 답하는 시험인지. 떨림은 재지 않아요 */
    private fun earOnly(t: DiagTest) = t.outcomes.none { it.key == "half" || it.key == "swing" }
    /** 이 시험을 할 때의 녹음 안내 */
    fun guide(t: DiagTest) = dev.semanti.scan.core.nvh.GuidePresets.build(t.special!!.substringAfter(':'), vibration = if (earOnly(t)) false else null)

    /** 안내 녹음 결과(guided capture) → 시험 결과. 소리를 찾는 시험은 소리로, 떨림을 찾는 시험은 떨림을 먼저 봐요 */
    fun capture(t: DiagTest, r: Map<String, Any?>): Result {
        if (r["cancelled"] == true) return Result(null, r["reason"]?.toString() ?: "취소했어요")
        val ear = heard(t, r); fun said(f: Map<String, Any?>, more: String = "") = Result(f["id"].toString(), f["title"].toString() + (if (f["strength"] == "뚜렷함") "" else " · 뚜렷하지는 않아요") + more)
        ear.firstOrNull { it["id"] == "chatter" }?.let { return said(it) }
        // 소리로만 판정하기: 못 들었거나 엔진 박자를 못 찾은 녹음은 '소리가 없다'고 하지 않아요
        fun byEar(): Result { val s = r["sound"].obj(); val v = s["verdict"].obj()
            ear.firstOrNull()?.let { return said(it) }
            if (s["error"] != null || s["muted"] == true || v.isEmpty()) return Result(null, s["error"]?.toString() ?: s["note"]?.toString() ?: "소리를 듣지 못했어요")
            return v["notes"].arr().map { it.toString() }.firstOrNull { "다시 녹음" in it || "녹음해 주세요" in it }?.let { Result(null, it) } ?: Result("ok", "튀는 소리가 없어요") }
        if (earOnly(t)) return byEar()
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
        ear.firstOrNull { it["strength"] == "뚜렷함" }?.takeIf { half == null && fire == null }?.let { f -> return said(f, g?.let { " · 떨림 %.3fg".format(it) } ?: "") }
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
