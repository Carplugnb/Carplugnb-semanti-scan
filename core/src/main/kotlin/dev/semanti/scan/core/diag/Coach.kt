package dev.semanti.scan.core.diag

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmException
import dev.semanti.scan.core.elm.ElmTimeout
import dev.semanti.scan.core.heavy.Volts
import dev.semanti.scan.core.nvh.GuideRequest
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import kotlin.math.max

/**
 * 사람이 해 줄 일 하나. 재는 기능은 모두 이 모양으로만 알리고, 화면 · 말소리 · 진동은 이것만 보고 따라가요.
 * 정해 둔 초가 아니라 차의 값(회전수 · 전압 · 페달)을 보고 다음으로 넘어가요. 늦게 해도 기다리고, 하면 바로 알아채요.
 */
data class Guide(
    /** 할 일 차례. 지금은 [at] 번째예요 */
    val plan: List<String>, val at: Int,
    /** 지금 할 일. 크게 보여 주고 소리 내어 읽어요 */
    val say: String,
    /** 작은 글씨로 덧붙이는 방법 */
    val more: String = "",
    /** 사람이 지금 움직여야 하는 때인지. 아니면 그대로 기다리는 때 */
    val act: Boolean = false,
    /** 이 이름이 바뀔 때만 말하고 울려요. 비어 있으면 화면에만 보여요 */
    val key: String = say,
    val progress: Double? = null, val left: Int? = null, val rpm: Int? = null, val band: IntRange? = null, val value: String = "",
    /** 소리나 떨림을 녹음하는 중이라 말과 진동을 내지 않아요 */
    val hush: Boolean = false,
    /** 건너뛸 수 있는 부탁이면 그 단추 이름 */
    val skip: String? = null,
)

object Coach {
    const val START = "버튼 시동 차는 브레이크를 밟고 버튼을 눌러요. 디젤은 예열등이 꺼진 뒤에 걸어요"
    const val KEY = "버튼 시동 차는 브레이크를 밟지 말고 버튼을 두 번 누르면 키만 켜져요"
    const val PARK = "기어는 P 나 중립에 두고 주차 브레이크를 채워 주세요"
    /** 시동이 안 걸리는 증상. 시동을 걸어 달라고 하지 않아요 */
    val NO_START = setOf("s_nostart", "s_nocrank")

    /** 엔진 회전수. 차가 답하지 않으면 null */
    fun rpm(o: ObdService): Double? = runCatching { ObdService.engineOnly(o.readPids(listOf(Pids.find("rpm")!!))) }.getOrElse { emptyList() }.firstOrNull()?.value

    /**
     * 시동이 걸려 있어야 뜻이 있는 값을 읽기 전에: 꺼져 있으면 걸어 달라고 하고 기다려요.
     * @return 엔진이 도는지. 회전수를 안 보내는 차는 알 수 없어서 true
     */
    fun running(elm: ElmConnection, kind: EngineKind, waitS: Int, why: String, next: String, stop: () -> Boolean, skipped: () -> Boolean, show: (Guide) -> Unit): Boolean {
        // 전기차는 엔진이 없고, 하이브리드는 READY 여도 엔진이 쉬고 있을 수 있어요
        if (kind == EngineKind.EV || kind == EngineKind.HYBRID) return true
        val o = ObdService(elm); val plan = listOf("시동 걸기", next); val t0 = System.currentTimeMillis(); var asked = false; var mute = 0
        while (true) {
            val r = rpm(o)
            if (r != null && r >= 400) { if (asked) settle(o, plan, stop, show); return true }
            if (r == null) { if (!asked && ++mute >= 3) return true; if (!asked) { Thread.sleep(150); continue } } else mute = 0
            if (stop() || skipped()) return false
            if (System.currentTimeMillis() - t0 > waitS * 1000L) return false
            asked = true
            show(Guide(plan, 0, "시동을 걸어 주세요", "$why $START", act = true, key = "start", left = null, rpm = r?.toInt(), skip = "시동 없이 보기"))
            Thread.sleep(150)
        }
    }
    /** 막 걸린 엔진은 회전수가 솟았다 내려와요. 가라앉을 때까지 잠깐 기다려요 */
    private fun settle(o: ObdService, plan: List<String>, stop: () -> Boolean, show: (Guide) -> Unit) {
        val end = System.currentTimeMillis() + 4_000
        while (!stop() && System.currentTimeMillis() < end) { show(Guide(plan, 1, "걸렸어요. 페달에서 발을 떼고 그대로 두세요", "공회전이 가라앉으면 읽기 시작해요", key = "idle", rpm = rpm(o)?.toInt())); Thread.sleep(200) }
    }
}

/**
 * 시동 시험의 안내: 끄기 → 쉬는 전압 → 시동 걸기 → 충전 전압. 전압과 회전수를 보고 넘어가요.
 * 시간으로 넘기면 운전석까지 걸어가는 사이에 시험이 끝나 버려요.
 */
class CrankCoach(private val waitMs: Long = 90_000, private val chargeMs: Long = 8_000) {
    enum class At { OFF, REST, START, CRANK, CHARGE, DONE, LATE }
    @Volatile var at = At.OFF; private set
    /** 시동이 걸렸는지. 회전수를 못 읽고 전압도 그대로면 알 수 없어서 null */
    var started: Boolean? = null; private set
    /** 판정에 쓸 구간의 시작(쉬는 전압을 재기 시작한 때) */
    var from = 0L; private set
    val over get() = at == At.DONE || at == At.LATE
    /** 끝까지 못 갔으면 그 까닭 */
    var why: String? = null; private set
    private var since = 0L; private var born = -1L; private var calm = 0; private var ran = false; private var early = false; private var idle = false; private var low = 0L; private var k = 1.0
    private val rest = ArrayList<Double>(); private var base = 0.0; private var turns = 0L to 0.0; private var heard = 0L; private var tries = 0
    private fun go(x: At, t: Long) {
        // 쉬는 전압은 시동을 걸기 바로 앞의 것을 써요. 막 끈 배터리는 걸 때까지 기다리는 사이에도 전압이 내려가요
        if ((x == At.CRANK || x == At.CHARGE) && at == At.START) from = max(from, t - 2_500)
        at = x; since = t; if (x == At.REST) { from = t; rest.clear() }; if (x == At.CRANK) { low = t; tries++ }; if (x == At.CHARGE) idle = false
    }

    fun feed(t: Long, v: Double?, rpm: Double?) {
        if (born < 0) { born = t; since = t }
        if (v != null) k = Volts.k(v)
        if (rpm != null) turns = t to rpm
        if (at == At.OFF && t - since > 150_000) { why = "시동이 꺼지지 않아서 멈췄어요. 준비되면 다시 해 주세요"; go(At.LATE, t); return }
        if ((at == At.OFF || at == At.REST) && v == null && t - heard > 15_000) { why = "진단기가 전압을 알려 주지 않아요. 연결을 보고 다시 해 주세요"; go(At.LATE, t); return }
        if (v != null) heard = t
        when (at) {
            At.OFF -> {
                // 회전수를 읽던 차는 그것으로(답이 끊기면 키까지 끈 거예요), 못 읽는 차는 발전기가 도는 전압인지로 봐요. 리튬 배터리는 꺼 둬도 높아서 오래 붙잡지 않아요
                val on = if (turns.first > 0) turns.second > 50 && t - turns.first < 3_000 else v != null && v > 13.2 * k && t - since < 25_000
                if (on) { calm = 0; ran = true } else if (v != null && ++calm >= 3) go(At.REST, t)
            }
            At.REST -> {
                val b = rest.sorted().let { if (it.size < 3) null else it[it.size / 2] }
                if (v != null && b != null && v < b - 0.8 * k) { base = b; go(At.CRANK, t) }          // 말하기 전에 걸었지만 쉬는 전압은 이미 쟀어요
                else if (rpm != null && rpm > 300 || v != null && b != null && v > b + 0.8 * k) { early = true; ran = true; calm = 0; go(At.OFF, t) }
                else { if (v != null) rest += v; if (t - since >= REST && rest.size >= 4) { base = rest.sorted()[rest.size / 2]; go(At.START, t) } }
            }
            At.START -> when {
                v != null && v < base - 0.8 * k || rpm != null && rpm in 50.0..400.0 -> go(At.CRANK, t)
                // 전압이 떨어지는 순간을 놓쳤지만 이미 걸려 있어요
                rpm != null && rpm > 400 || v != null && v > base + 0.6 * k && v > 13.0 * k -> { started = true; go(At.CHARGE, t) }
                t - since > waitMs -> { why = "시동을 거는 걸 못 봤어요. 준비되면 다시 해 주세요"; go(At.LATE, t) }
                v != null && kotlin.math.abs(v - base) < 0.5 * k -> base += (v - base) * 0.1
            }
            At.CRANK -> when {
                rpm != null && rpm > 400 -> { started = true; go(At.CHARGE, t) }
                v != null && v < base - 0.5 * k -> low = t
                v != null && t - low > 350 || t - since > 20_000 -> go(At.CHARGE, t)
            }
            At.CHARGE -> {
                if (v != null && v < base - 0.8 * k) { go(At.CRANK, t); return }                       // 한 번 더 걸었어요
                if (v != null && v > base + 0.3 * k && v > 12.9 * k || rpm != null && rpm > 400) { started = true; idle = false }
                else if (rpm != null && rpm < 50 && t - since > 2_000 && started != true) {           // 스타터는 돌았는데 안 걸렸어요. 다시 거는 건 한 번만(배터리가 닳아요)
                    if (tries >= 2) { started = false; go(At.DONE, t); return }; idle = true }
                if (t - since >= (if (idle) 12_000 else chargeMs)) { if (idle && started == null) started = false; go(At.DONE, t) }
            }
            At.DONE, At.LATE -> {}
        }
    }

    fun guide(t: Long, v: Double?): Guide { val volt = v?.let { "%.1f V".format(it) } ?: ""; val dt = t - since
        return when (at) {
            At.OFF -> if (ran) Guide(PLAN, 0, "시동을 꺼 주세요", (if (early) "먼저 걸려서 다시 해요. " else "") + "꺼지면 저절로 다음으로 넘어가요. 키는 켜 둬도, 빼도 괜찮아요", act = true, key = if (early) "off2" else "off", value = volt)
                else Guide(PLAN, 0, "시동이 꺼져 있는지 보고 있어요", key = "", value = volt)
            At.REST -> Guide(PLAN, 1, "그대로 두세요. 아직 걸지 않아요", "쉬고 있는 배터리 전압을 재고 있어요", key = "rest", progress = (dt.toDouble() / REST).coerceIn(0.0, 1.0), value = volt)
            At.START -> Guide(PLAN, 2, "지금 시동을 거세요", "걸 때까지 기다려요. ${Coach.START}", act = true, key = "start", value = volt)
            At.CRANK -> Guide(PLAN, 2, "시동을 거는 중이에요", "가장 낮은 전압을 재고 있어요", key = "", value = volt)
            At.CHARGE -> if (idle) Guide(PLAN, 2, "안 걸렸어요. 한 번 더 걸어 보세요", "안 걸려도 괜찮아요. 시동 거는 동안의 전압은 쟀어요", act = true, key = "again", left = ((12_000 - dt) / 1000).toInt().coerceAtLeast(0), value = volt)
                else Guide(PLAN, 3, if (started == true) "걸렸어요. 그대로 두세요" else "그대로 두세요", "충전 전압을 재고 있어요", key = if (started == true || dt > 1_500) "charge" else "", progress = (dt.toDouble() / chargeMs).coerceIn(0.0, 1.0), left = ((chargeMs - dt) / 1000 + 1).toInt().coerceAtLeast(1), value = volt)
            At.DONE -> Guide(PLAN, 4, "다 쟀어요", key = "done", value = volt)
            At.LATE -> Guide(PLAN, 2, "시동을 거는 걸 못 봤어요", key = "", value = volt)
        } }

    companion object { val PLAN = listOf("시동 끄기", "쉬는 전압 재기", "시동 걸기", "충전 전압 재기"); private const val REST = 2_500L }
}

/**
 * 안내 녹음의 차례. 회전수(없으면 소리 크기)를 보고 언제 무엇을 하라고 할지, 어디부터 어디까지 분석할지 정해요.
 * 말소리와 기기 진동이 녹음에 섞이지 않게, 분석할 구간에서는 조용히 해요.
 */
class CaptureCoach(private val req: GuideRequest, val hasRpm: Boolean) {
    @Volatile var done = false; private set
    /** 분석할 구간(녹음을 시작한 때부터 ms) */
    var from = 0L; private set
    var to = 0L; private set
    /** 하라는 일을 하는 걸 못 봤으면 그 까닭 */
    var missed: String? = null; private set
    /** 소리로 알아챈, 스타터가 돌기 시작한 때 */
    var loudAt: Double? = null; private set
    /** 녹음을 이어 갈 수 있는 가장 긴 시간 */
    val maxS: Int = when (req.situation) { "start" -> 75; "rev", "idle" -> 50; else -> (LEAD / 1000 + req.seconds).toInt() + 1 }
    private var stage = 0; private var since = 0L; private var hot = 0L; private var baseLevel = 0.0; private var baseN = 0; private var baseRpm = 800.0; private var seen = 0L; private var ran = false; private var quiet = 0L; private var zero = -1L; private var cur: Double? = null
    private fun go(n: Int, t: Long) { stage = n; since = t }
    private fun finish(t: Long, why: String? = null) { to = t; missed = why; done = true }
    private val len = (req.seconds * 1000).toLong()

    /** @param rpm 이번에 새로 읽은 회전수(없으면 null) · @param level 방금 들은 소리의 크기 */
    fun feed(t: Long, rpm: Double?, level: Double?): Guide {
        // 소리는 회전수보다 훨씬 자주 와요. 새 값이 올 때까지 방금 값을 쓰고, 오래 안 오면 모르는 것으로 봐요
        if (rpm != null) { seen = t; cur = rpm } else if (t - seen > 2_500) cur = null
        val x = cur; val r = x?.toInt()
        return when (req.situation) {
            "start" -> start(t, x, level, r)
            // 진단기는 붙었는데 회전수가 안 오면 기다리지 않고, 말로 하나씩 안내해요
            "rev" -> if (hasRpm && zero < 0 && (seen > 0 || t < 6_000)) rev(t, x, r) else timed(t)
            "idle" -> idle(t, x, r)
            else -> timed(t)
        }
    }

    /** 시동이 걸릴 때까지 계속 녹음하다가, 걸리고 6초 뒤에 끝내요 */
    private fun start(t: Long, rpm: Double?, level: Double?, r: Int?): Guide {
        val p = listOf("시동 끄고 기다리기", "시동 걸기", "그대로 두기")
        when (stage) {
            0 -> { if (rpm != null && rpm > 50) { ran = true; since = t; baseN = 0; baseLevel = 0.0 } else if (level != null) { baseLevel = (baseLevel * baseN + level) / (baseN + 1); baseN++ }
                if (t - since >= 1_500) go(1, t) }
            1 -> { // 회전수를 못 읽는 차는 소리가 0.7초 넘게 뚜렷이 커지면 걸린 것으로 봐요
                if (level != null && baseN > 0 && level > max(baseLevel * 4, 0.004)) { if (hot == 0L) hot = t } else hot = 0L
                if (rpm != null && rpm >= 50) { from = max(0, (if (hot != 0L) hot else t) - 1_200); if (hot != 0L) loudAt = hot.toDouble(); go(if (rpm >= 500) 3 else 2, t) }
                else if (hot != 0L && t - hot > (if (hasRpm) 1_500 else 700) && (!hasRpm || t - seen > 5_000 || seen == 0L)) { from = max(0, hot - 1_200); loudAt = hot.toDouble(); go(3, t) }
                else if (t - since > (maxS - 9) * 1000L) finish(t, "시동을 거는 걸 못 봤어요. 준비되면 다시 해 주세요") }
            2 -> { if (rpm != null && rpm >= 500) go(3, t) else if (t - since > 12_000) finish(t) }
            3 -> if (t - since > 6_000) finish(t)
        }
        return when (stage) {
            0 -> if (ran) Guide(p, 0, "시동을 꺼 주세요", "꺼지면 저절로 다음으로 넘어가요", act = true, key = "off", rpm = r) else if (hasRpm && seen == 0L && t < 1_200) Guide(p, 0, "시동이 꺼져 있는지 보고 있어요", key = "") else Guide(p, 0, "아직 걸지 마세요", "주변 소리를 먼저 재고 있어요", key = "rest", progress = (t - since) / 1500.0)
            1 -> Guide(p, 1, "지금 시동을 거세요", "걸 때까지 기다려요. 걸리면 액셀은 밟지 마세요", act = true, key = "start", rpm = r)
            2 -> Guide(p, 1, "시동을 거는 중이에요", key = "", rpm = r, hush = true)
            else -> Guide(p, 2, "그대로 두세요", "액셀을 밟지 말고 기기도 움직이지 마세요", key = "still", progress = ((t - since) / 6_000.0).coerceIn(0.0, 1.0), left = ((6_000 - (t - since)) / 1000 + 1).toInt().coerceAtLeast(1), rpm = r, hush = true)
        }
    }

    /** 공회전에서 2,500rpm 까지 천천히 올리는 동안을 분석해요 */
    private fun rev(t: Long, rpm: Double?, r: Int?): Guide {
        val p = listOf("공회전으로 두기", "천천히 2,500rpm 까지", "천천히 놓기"); val band = 2_300..2_800
        when (stage) {
            0 -> { if (rpm == null || rpm < 400 || rpm > 1_500) { since = t; if (rpm != null && rpm < 400) ran = true } else baseRpm = rpm
                if (t - since >= 1_500) go(1, t) else if (t > (maxS - 15) * 1000L) finish(t, "공회전 상태가 되지 않았어요. 시동을 걸고 다시 해 주세요") }
            1 -> { if (rpm != null && rpm > baseRpm + 200) { if (from == 0L) from = max(0, t - 300) } else if (rpm != null && t - since > 3_000) from = 0L
                if (rpm != null && rpm >= band.first) { if (from == 0L) from = max(0, t - 2_000); go(2, t) } else if (t > (maxS - 6) * 1000L) finish(t, if (from == 0L) "회전수가 올라가는 걸 못 봤어요. 다시 해 주세요" else null) }
            2 -> if (t - since > max(1_500, 3_000 - (since - from))) { to = t; go(3, t) }
            3 -> if (rpm != null && rpm < baseRpm + 350 || t - since > 5_000) done = true
        }
        return when (stage) {
            0 -> if (ran && (rpm ?: 0.0) < 400) Guide(p, 0, "시동을 걸어 주세요", Coach.START, act = true, key = "start", rpm = r) else if (seen == 0L) Guide(p, 0, "회전수를 읽고 있어요", key = "") else Guide(p, 0, "공회전으로 두세요", Coach.PARK, key = "idle", rpm = r)
            1 -> Guide(p, 1, "가속 페달을 천천히 밟아 2,500rpm 까지 올리세요", "5초쯤 걸리게 천천히 올려요", act = true, key = "rev", rpm = r, band = band, hush = from != 0L)
            2 -> Guide(p, 1, "그대로 유지하세요", key = "hold", rpm = r, band = band, hush = true)
            else -> Guide(p, 2, "됐어요. 발을 떼세요", act = true, key = "release", rpm = r)
        }
    }

    private fun idle(t: Long, rpm: Double?, r: Int?): Guide {
        val p = listOf("공회전으로 두기", "그대로 두기"); val off = hasRpm && (if (rpm != null) rpm < 400 else seen > 0 || t in 2_500..15_000)
        when (stage) {
            0 -> { val bad = off || rpm != null && rpm > 1_300; if (bad) quiet = t; if (t - quiet >= LEAD) { from = t; go(1, t) } else if (t > (maxS - 10) * 1000L) finish(t, "공회전 상태가 되지 않았어요. 시동을 걸고 다시 해 주세요") }
            1 -> if (t - since >= len) finish(t)
        }
        return if (stage == 0) (if (hasRpm && seen == 0L && !off && t < 2_500) Guide(p, 0, "회전수를 읽고 있어요", key = "") else if (off) Guide(p, 0, "시동을 걸어 주세요", Coach.START, act = true, key = "start", rpm = r) else if (rpm != null && rpm > 1_300) Guide(p, 0, "페달에서 발을 떼세요", "공회전에서 재요", act = true, key = "release", rpm = r) else Guide(p, 0, "곧 재요. 움직이지 마세요", "말하거나 기기를 건드리면 섞여요", key = "still", rpm = r))
        else Guide(p, 1, "그대로 두세요", key = "hold", progress = ((t - since).toDouble() / len).coerceIn(0.0, 1.0), left = ((len - (t - since)) / 1000 + 1).toInt().coerceAtLeast(1), rpm = r, hush = true)
    }

    /** 값으로 알 수 없는 상황(핸들 · 제동 · 주행): 할 일을 먼저 말해 주고 나서 녹음해요 */
    private fun timed(t: Long): Guide {
        val cues = req.cues; val p = listOf("준비") + cues.map { it.text }.ifEmpty { listOf("그대로 두기") }; if (zero < 0) { zero = t; stage = 0 }; val x = t - zero - LEAD
        if (stage == 0 && x >= 0) { from = t; go(1, t) }
        if (stage == 1 && t - since >= len) finish(t)
        if (stage == 0) return Guide(p, 0, req.brief, "잠시 뒤 녹음을 시작해요", act = cues.isNotEmpty(), key = "brief", progress = ((t - zero).toDouble() / LEAD).coerceIn(0.0, 1.0))
        val s = (t - since) / 1000.0; val i = cues.indexOfLast { s >= it.atS }; val next = cues.getOrNull(i + 1)
        return Guide(p, i + 1, cues.getOrNull(i)?.text ?: next?.let { "곧 '${it.text}'" } ?: "그대로 두세요", act = i >= 0, key = "cue$i", progress = ((t - since).toDouble() / len).coerceIn(0.0, 1.0), left = ((len - (t - since)) / 1000 + 1).toInt().coerceAtLeast(1), hush = true)
    }
    companion object { /** 녹음하기 전에 할 일을 말해 주는 시간 */ const val LEAD = 3_500L }
}
