package dev.semanti.scan.core.tesla

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ObdProtocol

/** 한 차에서 지금까지 들은 것 모두. 판정·AI·기록이 이걸 봐요 */
data class TeslaSnap(
    val body: TeslaCan.Body? = null, val values: Map<String, TVal> = emptyMap(), val cells: List<Double> = emptyList(), val flags: Set<String> = emptySet(),
    val alerts: List<TAlert> = emptyList(), /** 경고 신호를 들은 제어기. 여기 없는 곳은 '경고 없음'이 아니라 '모름'이에요 */ val heard: Set<String> = emptySet(), val alertsAt: Long = 0,
) {
    fun v(k: String) = values[k]?.v
    fun s(k: String) = values[k]?.s
    val wired get() = body != null
    val empty get() = values.isEmpty() && heard.isEmpty()
    fun plus(more: Map<String, TVal>) = copy(values = values + more)
}

/**
 * 어댑터 케이블에 꽂은 진단기로 테슬라 통신을 듣기. 듣기 명령(ATMA·STM)만 쓰고, 차에 한 글자도 보내지 않아요.
 * 느린 진단기는 통신선 전체를 못 받아 적어서, 신호 번호를 하나씩 골라 들어요. STN 칩(정품 계열)은 여러 번호를 한꺼번에 들어서 훨씬 빨라요.
 */
class TeslaBus(private val elm: ElmConnection, val can: TeslaCan = TeslaCan(), private val clock: () -> Long = System::currentTimeMillis) {
    /** 이 차에서 안 들린 신호. 두 번 안 들리면 다음부터 건너뛰어요 */
    private val missing = HashMap<Int, Int>()
    private var stn = elm.profile.chip.uppercase().startsWith("STN")
    val fast get() = stn
    private val alerts = HashMap<String, MutableMap<Int, List<Int>>>()
    var alertsAt = 0L; private set

    sealed class Found { data class Tesla(val body: TeslaCan.Body) : Found(); /** 통신은 있는데 아는 신호가 아님 */ data class Other(val ids: Int) : Found(); object Silent : Found(); /** 진단기가 듣기를 못 함 */ object CannotListen : Found() }

    /**
     * 통신선을 열고 어느 방식의 테슬라인지 알아내요.
     * @param quick 테슬라인지만 1.5초쯤 들어 봐요(차종을 안 고른 차)
     */
    fun open(quick: Boolean = false, stop: () -> Boolean = { false }): Found {
        if (!elm.enterRaw(ObdProtocol.CAN_11_500)) return Found.CannotListen
        for (round in 0 until if (quick) 1 else 2) for ((b, ids) in listOf(TeslaCan.Body.M3 to listOf(0x132, 0x292, 0x212), TeslaCan.Body.SX to listOf(0x102, 0x302, 0x6F2))) for (id in if (round == 0) ids.take(1) else ids) {
            if (stop()) return Found.Silent
            val src = TeslaCan.of(b).first { it.id == id }; val seen = one(src.id, if (round == 0) 700 else 1200, if (round == 0) 700 else 1500) { f -> if (can.feed(f, src) != null) true else null }
            if (seen) { can.body = b; return Found.Tesla(b) }
        }
        if (quick) return Found.Silent
        val m = elm.monitor(1.2); val n = (m["ids"] as? List<*>)?.size ?: 0
        return if (n > 0) Found.Other(n) else if ("?" in elm.lastHeard) Found.CannotListen else Found.Silent
    }

    /** 듣기를 끝내고 진단기를 평소 상태로 */
    fun close() { runCatching { if (stn) elm.command("STFCP"); elm.leaveRaw(); elm.setRxFilter(null) } }

    /**
     * 신호 묶음을 한 바퀴 들어요.
     * @param quick 자주 바뀌는 것만(느린 신호는 1분에 한 번)
     * @param onValue 신호 하나를 다 들을 때마다
     */
    fun sweep(groups: Set<String>? = null, quick: Boolean = false, stop: () -> Boolean = { false }, onStep: (Int, Int) -> Unit = { _, _ -> }) {
        val b = can.body ?: return; val now = clock()
        val list = TeslaCan.of(b).filter { s -> (groups == null || s.groups.any { it in groups }) && (missing[s.id] ?: 0) < 2 && !(quick && s.wait >= 2500 && now - (lastAt[s.id] ?: 0) < 60_000) }
        if (stn && list.size > 1) { list.chunked(12).forEachIndexed { i, part -> if (stop() || !many(part)) return@forEachIndexed; onStep(minOf(list.size, (i + 1) * 12), list.size) }; if (stn) return }
        list.forEachIndexed { i, s -> if (stop()) return; onStep(i, list.size); hear(s) }
        onStep(list.size, list.size)
    }
    private val lastAt = HashMap<Int, Long>()

    private fun hear(s: TSrc) {
        val got = HashSet<Int>()
        val any = one(s.id, minOf(s.wait, 2500), s.wait) { f -> val p = can.feed(f, s); if (p != null) { got += p; if (p == TeslaCan.DONE || got.containsAll(s.need)) true else false } else null }
        note(s.id, any || got.isNotEmpty())
    }
    private fun note(id: Int, heard: Boolean) { if (heard) { missing.remove(id); lastAt[id] = clock() } else missing.merge(id, 1, Int::plus) }

    /** 떠 있는 경고를 제어기마다 들어요. 한 바퀴에 느린 진단기는 30초 안팎, STN 칩은 몇 초 */
    fun alerts(stop: () -> Boolean = { false }, onStep: (String, Int, Int) -> Unit = { _, _, _ -> }): List<TAlert> {
        if (can.body != TeslaCan.Body.M3) return emptyList()   // 2020년까지의 S·X 는 경고를 내보내는 자리가 공개돼 있지 않아요
        val ids = TeslaAlerts.IDS.filter { (missing[it] ?: 0) < 2 }; val pages = HashMap<Int, MutableMap<Int, List<Int>>>(); val first = HashMap<Int, Int>(); val done = HashSet<Int>()
        fun take(f: TFrame): Boolean? { if (!can.whole(f)) return null; val (page, on) = TeslaAlerts.read(f) ?: return null
            val m = pages.getOrPut(f.id) { HashMap() }; val again = page == first[f.id]; if (f.id !in first) first[f.id] = page; m[page] = on
            // 쪽이 나뉜 제어기는 처음 쪽이 다시 나오면 한 바퀴를 다 들은 거예요
            if (!TeslaAlerts.paged(f.id) || again) done += f.id; return f.id in done }
        if (stn) { for ((i, part) in ids.chunked(12).withIndex()) { if (stop()) break; onStep(TeslaAlerts.UNITS[TeslaAlerts.moduleOf(part.first())].orEmpty(), i * 12, ids.size)
            if (!group(part, 4000, { ms -> part.all { it in done || it !in pages && ms > 1300 } }) { f -> take(f) }) break } }
        if (!stn) ids.forEachIndexed { i, id -> if (stop()) return@forEachIndexed; onStep(TeslaAlerts.UNITS[TeslaAlerts.moduleOf(id)].orEmpty(), i, ids.size); one(id, 1300, if (TeslaAlerts.paged(id)) 4000 else 1300) { f -> take(f) } }
        if (!stop()) ids.forEach { note(it, it in pages) }
        // 같은 번호를 배터리 설정으로 쓰는 차에서는 조향 경고로 읽지 않아요. 조향 경고는 쪽이 셋이라 셋째 쪽까지 들려야 믿어요
        if (can.packConfig || pages[0x392]?.containsKey(2) == false) pages.remove(0x392)
        // 이번에 들은 제어기만 새로 적어요. 못 들은 곳은 지난번 것을 지우지 않고 '못 들음'으로 두지도 않아요
        pages.entries.groupBy { TeslaAlerts.moduleOf(it.key)!! }.forEach { (m, es) -> val at = alerts.getOrPut(m) { HashMap() }; es.forEach { (id, ps) -> at.keys.filter { it / 100 == id }.forEach { at.remove(it) }; ps.forEach { (p, on) -> at[id * 100 + p] = on } } }
        if (pages.isNotEmpty()) alertsAt = clock()   // 하나도 못 들었으면(잠듦) 지난 결과를 새것처럼 보이지 않게
        return snap().alerts
    }

    fun snap() = TeslaSnap(can.body, LinkedHashMap(can.values), if (can.cellsComplete) can.cells.values.toList() else emptyList(), can.flags.keys.toSet(),
        alerts.entries.flatMap { (m, p) -> p.values.flatten().distinct().sorted().map { TAlert(m, it) } }.sortedWith(compareBy({ -it.level }, { TeslaAlerts.UNITS.keys.indexOf(it.module) }, { it.number })), alerts.keys.toSet(), alertsAt)

    // ── 듣기 ─────────────────────────────────────────────────────
    /**
     * 번호 하나만 골라 들어요.
     * @param quietMs 이만큼 아무 줄도 안 오면 그만둬요(이 차에 없는 신호)
     * @param take 한 줄을 받아 true 면 다 들음, false 면 더 듣기, null 이면 못 알아본 줄
     * @return 알아들은 줄이 하나라도 있었는지
     */
    private fun one(id: Int, quietMs: Int, maxMs: Int, take: (TFrame) -> Boolean?): Boolean {
        elm.setRxFilter("%03X".format(id)); var ok = false
        listen("ATMA", quietMs, maxMs) { f -> if (f.id != id) false else { val r = take(f); if (r != null) ok = true; r == true } }
        return ok
    }

    private fun many(part: List<TSrc>): Boolean {
        val by = part.associateBy { it.id }; val got = HashMap<Int, HashSet<Int>>(); val done = HashSet<Int>()
        val ok = group(part.map { it.id }, part.maxOf { it.wait }, { ms -> part.all { it.id in done || ms > (if (it.id in got) it.wait else minOf(it.wait, 2500)) } }) { f -> val s = by[f.id]; if (s != null) can.feed(f, s)?.let { p -> val g = got.getOrPut(s.id) { HashSet() }; g += p; if (p == TeslaCan.DONE || g.containsAll(s.need)) done += s.id } }
        if (ok) part.forEach { note(it.id, it.id in got) }
        return ok
    }

    /** STN 칩: 받을 번호를 여러 개 걸어 두고 한꺼번에 들어요. 이 칩이 못 알아들으면 false 이고, 다음부터는 하나씩 들어요 */
    private fun group(ids: List<Int>, maxMs: Int, /** 듣기 시작한 뒤 지난 시간으로 그만둘지 정해요 */ enough: (Long) -> Boolean, take: (TFrame) -> Unit): Boolean {
        fun yes(c: String) = elm.setting(c).lines.any { it.trim().equals("OK", true) }
        if (!yes("STFCP") || !ids.all { yes("STFAP %03X,7FF".format(it)) }) { stn = false; runCatching { elm.setting("STFCP") }; return false }
        val t0 = clock(); listen("STM", maxMs, maxMs, { enough(clock() - t0) }) { f -> take(f); false }; return true
    }

    /** 새로 끝난 줄만 골라 넘겨요. 넘치면(BUFFER FULL) 듣기가 저절로 이어져요 */
    private fun listen(cmd: String, quietMs: Int, maxMs: Int, enough: () -> Boolean = { false }, take: (TFrame) -> Boolean) {
        val t0 = clock(); var pos = 0; var heard = false; var over = false
        elm.listenRaw(cmd, maxMs / 1000.0) { text ->
            while (!over) { val e = text.indexOf('\r', pos); if (e < 0) break; val f = TFrame.parse(text.substring(pos, e).substringBefore('<')); pos = e + 1; if (f != null) { heard = true; if (take(f)) over = true } }
            over || enough() || !heard && clock() - t0 > quietMs
        }
    }

    companion object {
        const val SLEEPING = "통신이 하나도 안 들려요. 차 문을 열거나 화면을 켜서 깨우고, 어댑터 케이블이 끝까지 꽂혔는지 봐 주세요. 운전석 발밑 단자에 꽂으면 안 돼요"
        const val OTHER = "통신은 들리는데 테슬라 신호가 아니에요. 어댑터 케이블이 이 차 연식에 맞는 것인지 확인해 주세요"
        const val CANNOT = "이 진단기는 통신 듣기를 못 해요. 정품이거나 v1.5(보드가 두 장인 것), OBDLink 같은 STN 칩 진단기가 필요해요"
        fun say(f: Found): String? = when (f) { is Found.Tesla -> null; is Found.Other -> OTHER; Found.Silent -> SLEEPING; Found.CannotListen -> CANNOT }
    }
}
