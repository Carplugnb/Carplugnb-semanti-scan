package dev.semanti.scan.core.obd

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.heavy.HeavyEcus
import dev.semanti.scan.core.heavy.KLine
import dev.semanti.scan.core.heavy.TruckLink
import dev.semanti.scan.core.j1939.J1939
import dev.semanti.scan.core.uds.EcuHints
import dev.semanti.scan.core.uds.Route
import dev.semanti.scan.core.uds.UdsExtras
import dev.semanti.scan.core.uds.UdsService
import dev.semanti.scan.core.vehicle.Brand

/** 전체 스캔 결과: 시스템(ECU)마다 상태와 고장코드 */
data class SystemResult(val tx: String, val name: String, val state: State, val protocol: String?, val dtcs: List<Dtc>, val note: String? = null) {
    enum class State(val label: String) { FAULT("고장"), OK("정상"), NO_RESPONSE("응답 없음"), ERROR("읽기 실패"), SKIPPED("검색 안 함");
        /** 제어기가 답은 했는지 */ val answered get() = this == FAULT || this == OK || this == ERROR
        /** 고장코드를 실제로 읽었는지. 아니면 코드가 안 보여도 '없다'고 하면 안 돼요 */ val read get() = this == FAULT || this == OK
    }
    fun toMap() = mapOf("ecu" to tx, "name" to name, "state" to state.label, "protocol" to protocol,
        "dtcs" to dtcs.map { it.toMap() }, "note" to note)
}

data class ScanReport(
    val startedAt: Long, val seconds: Double, val vin: String?, val protocol: String,
    val obdDtcs: List<Dtc>, val readiness: List<Readiness>, val systems: List<SystemResult>,
    /** 사용자가 중간에 멈춘 검색인지 */ val stopped: Boolean = false,
    /** 답이 깨지거나 끊겨서 끝까지 못 읽은 표준 고장코드의 종류. 비어 있지 않으면 코드가 안 보여도 '없음'이 아니라 '모름'이에요 */ val obdUnread: List<String> = emptyList(),
) {
    val faultCount get() = systems.count { it.state == SystemResult.State.FAULT }
    val okCount get() = systems.count { it.state == SystemResult.State.OK }
    val silentCount get() = systems.count { it.state == SystemResult.State.NO_RESPONSE }
    /** 답은 했는데 끝까지 못 읽은 곳의 이름. 여기에 고장이 있어도 모르는 거라, 비어 있지 않으면 '고장코드 없음'만 말하면 안 돼요 */
    val missed: List<String> get() = (if (obdUnread.isNotEmpty()) listOf("표준 OBD") else emptyList()) + systems.filter { it.state == SystemResult.State.ERROR && it.dtcs.isEmpty() }.map { it.name }
    /** 결과 한 줄. 표준 OBD 에만 뜬 코드도, 끝까지 못 읽은 곳도 빠뜨리지 않아요 */
    val brief: String get() = (if (faultCount > 0) "고장이 있는 시스템 ${faultCount}개" else if (obdDtcs.isNotEmpty()) "표준 OBD 고장코드 ${obdDtcs.map { it.code }.distinct().size}개" else if (missed.isEmpty()) "고장코드가 없어요" else "읽은 곳에는 고장코드가 없어요") + if (missed.isEmpty()) "" else " · 못 읽은 곳 ${missed.size}"
    /** 표준 OBD 를 시스템 한 칸처럼 본 것 */
    fun obdSystem(codes: List<Dtc> = obdDtcs) = SystemResult("OBD", "표준 OBD (배출가스)", if (obdDtcs.isNotEmpty()) SystemResult.State.FAULT else if (obdUnread.isNotEmpty()) SystemResult.State.ERROR else SystemResult.State.OK, "OBD-II", codes, if (obdUnread.isNotEmpty()) FullScan.unread(readiness, obdDtcs) else null)
    /** 차가 아무 답도 안 한 검색. '고장코드 없음'이 아니라 '모름'이에요 */
    val silent get() = systems.none { it.state.answered } && obdDtcs.isEmpty() && readiness.isEmpty()
    fun toMap() = mapOf(
        "startedAt" to startedAt, "seconds" to seconds, "vin" to vin, "protocol" to protocol,
        "summary" to mapOf("fault" to faultCount, "ok" to okCount, "noResponse" to silentCount),
        "obdDtcs" to obdDtcs.map { it.toMap() }, "readiness" to readiness.map { it.toMap() },
        "systems" to systems.map { it.toMap() },
    ) + (if (obdUnread.isEmpty()) emptyMap() else mapOf("obdUnread" to obdUnread)) + if (silent) mapOf("note" to SILENT) else emptyMap()
    companion object {
        /** 차가 답하지 않을 때 화면·AI 답에 쓰는 말 */
        const val SILENT = "차가 답하지 않아요. 키 ON(시동)인지, 진단기가 끝까지 꽂혔는지 확인하고 다시 해 주세요"
    }
}

/**
 * 진단 홈의 "전체 스캔". 표준 OBD 고장코드 + 레디니스를 읽고,
 * CAN 차면 확장 주소 후보를 훑어서 대답한 ECU마다 UDS/KWP 고장코드를 읽어요.
 */
class FullScan(private val elm: ElmConnection) {
    /**
     * @param only 고른 제어기(요청 주소)만 검색('시스템 선택'). null 이면 전체.
     *             엔진(7E0)을 고르지 않았으면 표준 OBD 고장코드·레디니스도 건너뛰어 빨라요.
     * @param known 지난 검색에서 이 차가 답한 제어기(요청 주소 → 응답 주소). 자료가 없는 제조사도 두 번째부터는 여기만 물어 빨라요
     */
    fun run(vin: String?, quick: Boolean = false, deep: Boolean = false, only: Set<Int>? = null, brandHint: Brand? = null,
            exclude: Set<Int> = emptySet(), known: Map<String, Pair<String, String>> = emptyMap(), stop: () -> Boolean = { false }, onSystem: (SystemResult) -> Unit = {},
            onProgress: (String, Float) -> Unit = { _, _ -> }): ScanReport {
        val t0 = System.currentTimeMillis()
        var stopped = false
        fun check() { if (stop()) throw Stopped() }
        // 키를 끈 채 붙었다가 이제 켰을 수 있어요. 통신 방식을 모르면 제어기를 하나도 못 찾으니 먼저 알아 둬요
        if (elm.busUnknown) onProgress("차와 통신 찾기", 0.02f)
        if (!runCatching { elm.awake() }.getOrDefault(false)) return ScanReport(t0, (System.currentTimeMillis() - t0) / 1000.0, vin, elm.protocol.label, emptyList(), emptyList(), emptyList())
        val obd = ObdService(elm)
        val truck = elm.truck; val iso = truck?.iso == true
        onProgress("표준 고장코드", 0.05f)
        // 상용차: 표준 진단에 답하는 차만 표준 코드를 읽어요. 방송만 하는 차는 아래에서 장치별로 봐요
        val withObd = (only == null || only.any { HeavyEcus.isEngine(it, iso) || truck == null && EcuHints.isEngine(it, brandHint) }) && (truck == null || truck.dialect != dev.semanti.scan.core.elm.Dialect.J1939 && !truck.unitsOnly)
        // 레디니스를 먼저 읽어요. 제어기가 말하는 코드 수와 읽은 코드 수를 견줘서, 놓친 코드를 '없음'이라고 하지 않으려고요
        fun state() = runCatching { obd.readiness() }.getOrElse { emptyList() }
        val ready = if (!withObd) emptyList() else state().ifEmpty { state() }
        onProgress("표준 고장코드", 0.08f)
        val codes = if (!withObd) ObdService.Codes(emptyList(), emptyList()) else obd.allDtcs(listOfNotNull(Dtc.Kind.STORED, Dtc.Kind.PENDING, Dtc.Kind.PERMANENT.takeIf { !quick }), ready)
        val dtcs = codes.list; val unread = codes.unread

        val systems = mutableListOf<SystemResult>()
        fun put(r: SystemResult) { systems += r; onSystem(r) }
        val brand = vin?.let { runCatching { dev.semanti.scan.core.vehicle.Vin.decode(it).brand }.getOrNull() }?.takeIf { it != Brand.OTHER } ?: brandHint ?: elm.maker
        if (truck?.kline == true && !quick) {
            // K라인 중형 트럭·버스: 제어기를 하나씩 깨워서 KWP2000 으로
            try {
                val k = KLine(elm); val want = KLine.ADDRS.keys.filter { a -> only == null || KLine.tx(a).toInt(16) in only }
                k.find(want, { stop() }) { i, n -> check(); onProgress("제어기 찾기 $i/$n", 0.15f + 0.35f * i / n) }.let { hits -> hits.forEachIndexed { i, a ->
                    check(); val name = KLine.ADDRS[a] ?: "장치 %02X".format(a)
                    onProgress("$name 고장코드", 0.5f + 0.3f * (i + 1) / hits.size); put(scanOne(KLine.tx(a), name))
                } }
            } catch (_: Stopped) { stopped = true }
        } else if (truck != null && (truck.ask == null || quick)) {
            // 방송만 하는 차, 또는 엔진만 빨리 보기: 아래 J1939 에서
        } else if (!quick && truck != null && elm.protocol.isCan && elm.profile.extendedDiagnostics) {
            val uds = UdsService(elm)
            val hints = EcuHints.shownFor(brand).filter { it.tx !in exclude }.let { h -> if (only == null) h else (h.filter { it.tx in only } + only.filter { t -> h.none { it.tx == t } }.map { EcuHints.Hint(it, EcuHints.nameFor(it, brand) ?: "ECU %03X".format(it)) }) }
            try {
            check()
            val hits = if (elm.protocol.is29bit) uds.scan29(HeavyEcus.PROBE.filter { a -> only == null || "18DA%02XF1".format(a).toInt(16) in only }) { i, n -> check(); onProgress("ECU 찾기(29bit) $i/$n", 0.15f + 0.3f * i / n) }
                else uds.scan(hints.map { it.tx }, { tx -> hints.firstOrNull { it.tx == tx }?.rxId ?: (tx + 8) }) { i, n -> check(); onProgress("ECU 찾기 $i/$n", 0.15f + 0.3f * i / n) }
            val extra = if (deep && only == null && !elm.protocol.is29bit) uds.sweep(hits.map { it.tx }.toSet()) { i, n -> check(); onProgress("정밀 스캔 $i/$n", 0.45f + 0.15f * i / n) } else emptyList()
            val all = (hits + extra).filter { only == null || (it.tx.toIntOrNull(16) ?: -1) in only }
            all.forEachIndexed { i, h ->
                check()
                val name = if (elm.protocol.is29bit) HeavyEcus.name(HeavyEcus.addr(h.tx) ?: -1, !iso) else EcuHints.nameFor(h.tx.toInt(16), brand) ?: "ECU ${h.tx}"
                onProgress("$name 고장코드", 0.6f + 0.33f * (i + 1) / all.size)
                put(readUnit(uds, h.tx, name))
            }
            if (!elm.protocol.is29bit) {
                val found = all.map { it.tx }.toSet()
                hints.filter { it.hex !in found }.forEach { put(SystemResult(it.hex, it.name, SystemResult.State.NO_RESPONSE, null, emptyList())) }
            }
            } catch (_: Stopped) {
                // 멈추면 아직 못 본 시스템은 '정상'이 아니라 '검색 안 함'으로 남겨요
                stopped = true
                hints.filter { h -> systems.none { it.tx.equals(h.hex, true) } }.forEach { put(SystemResult(it.hex, it.name, SystemResult.State.SKIPPED, null, emptyList())) }
            }
        } else if (!quick && truck == null && elm.profile.extendedDiagnostics && (elm.protocol.isCan || EcuHints.canBesideKline(brand))) {
            // 승용차: 제조사마다 다른 주소와 통신 방식을 오가며 제어기를 찾고, 하나씩 고장코드를 읽어요
            val uds = UdsService(elm); val sweep = deep || only == null && known.isEmpty() && EcuHints.needsSweep(brand)
            var asked = EcuHints.shownFor(brand).filter { it.tx !in exclude && (only == null || it.tx in only) }
            try {
                check()
                val f = uds.find(brand, only, exclude, known.mapValues { it.value.first }, sweep) { what, p -> check(); onProgress(what, if (what.startsWith("제어기 찾기")) 0.15f + 0.3f * p else 0.45f + 0.15f * p) }
                asked = emptyList()
                f.hits.forEachIndexed { i, h ->
                    check()
                    val hint = EcuHints.hintFor(h.tx.toInt(16), brand)?.takeIf { !it.name.startsWith("제어기 ") }
                    val listed = hint?.name?.takeIf { hint.sure } ?: known[h.tx]?.second?.ifBlank { null }
                    onProgress("${listed ?: "제어기 ${Route.shown(h.tx)}"} 고장코드", 0.6f + 0.33f * (i + 1) / f.hits.size)
                    // 목록에 없는 제어기는 스스로 적어 둔 시스템 이름을 물어서 이름을 붙여요
                    val name = (listed ?: UdsExtras.nameOf(uds, h.tx) ?: hint?.let { "${it.name}(추정)" } ?: "제어기 ${Route.shown(h.tx)}")
                        .let { k -> if (systems.any { it.name == k }) "$k ${Route.shown(h.tx)}" else k }      // 한 제어기가 두 주소로 답하기도 해요
                    // 앞서 만난 제어기라 묻지 않고 읽었는데 말이 없으면, 지금은 없는 거예요(커넥터를 뺐거나 전원이 나감)
                    put(readUnit(uds, h.tx, name).let { r -> if (h.response == uds.SEEN && r.state == SystemResult.State.ERROR && elm.runCatching { request("3E00").second }.getOrDefault(emptyList()).isEmpty()) r.copy(state = SystemResult.State.NO_RESPONSE, note = null) else r })
                }
                if (elm.home?.isCan != false || f.hits.isNotEmpty()) f.silent.forEach { h -> if (systems.none { it.tx == h.hex }) put(SystemResult(h.hex, h.name, SystemResult.State.NO_RESPONSE, null, emptyList())) }
            } catch (_: Stopped) {
                // 멈추면 아직 못 본 시스템은 '정상'이 아니라 '검색 안 함'으로 남겨요
                stopped = true
                (asked + EcuHints.shownFor(brand).filter { it.tx !in exclude && (only == null || it.tx in only) }).distinctBy { it.tx }.filter { h -> systems.none { it.tx.equals(h.hex, true) } }.forEach { put(SystemResult(it.hex, it.name, SystemResult.State.SKIPPED, null, emptyList())) }
            } finally { runCatching { elm.exclusive { useFunctionalAddressing() } } }
        }
        if (if (truck == null) quick || systems.isEmpty() && !stopped else !quick && !truck.kline && truck.ask != null && !(elm.protocol.isCan && elm.profile.extendedDiagnostics)) {
            // 확장 진단이 안 되면 표준 OBD 응답 ECU만 보여줘요
            val ecus = (dtcs.map { it.ecu } + ready.map { it.ecu }).distinct()
            ecus.forEach { e ->
                val mine = dtcs.filter { it.ecu == e }
                systems += SystemResult(e, ObdService.nameOf(e), if (mine.isNotEmpty()) SystemResult.State.FAULT else if (codes.sure) SystemResult.State.OK else SystemResult.State.ERROR, "OBD-II", mine, if (mine.isEmpty() && !codes.sure) unread(ready, dtcs) else null)
            }
        }
        var heard = emptySet<Int>()
        if (truck?.j1939 != null && !stopped) {
            val s = J1939.survey(elm, 2.0, more = !quick, stop = stop) { what, f -> onProgress(what, 0.8f + 0.19f * f) }
            stopped = stop(); heard = s.nodes.map { it.sa }.toSet()
            // 고장코드를 방송하는 장치만 결과에 넣어요(값만 보내는 장치를 '정상'이라고 하면 거짓말이 돼요)
            s.nodes.filter { it.lamps != null || it.previous.isNotEmpty() || it.sa == 0 }.forEach { n ->
                val same = systems.firstOrNull { !HeavyEcus.isJ1939(it.tx) && HeavyEcus.sa(it.tx, iso) == n.sa }
                val r = nodeResult(n)
                val mine = same?.let { o -> o.copy(dtcs = o.dtcs + r.dtcs.filter { d -> o.dtcs.none { it.full == d.full } }, protocol = (o.protocol ?: "진단 응답 없음") + " + J1939",
                    state = if (o.state == SystemResult.State.FAULT || r.state == SystemResult.State.FAULT) SystemResult.State.FAULT else if (o.state == SystemResult.State.NO_RESPONSE || o.state == SystemResult.State.ERROR) r.state else o.state).let { m -> if (m.state == SystemResult.State.ERROR) m.copy(note = r.note ?: o.note) else m } } ?: r
                if (only != null && (mine.tx.toIntOrNull(16) ?: -1) !in only) return@forEach
                if (same != null) systems.remove(same); put(mine)
            }
        }
        if (truck != null && only == null && !quick && !stopped && systems.any { it.state != SystemResult.State.NO_RESPONSE } && (truck.kline || truck.ask == null || truck.ask.is29bit)) {
            // 있을 만한데 못 만난 제어기는 '응답 없음'으로. 같은 제어기를 다른 주소에서 만났으면 빼고, 값만 방송하는 장치는 그렇다고 적어요
            candidates(brand, truck).filter { (tx, n) -> val hex = "%03X".format(tx)
                systems.none { it.tx.equals(hex, true) || it.name == n || HeavyEcus.sa(hex, iso).let { a -> a != null && a == HeavyEcus.sa(it.tx, iso) } } }
                .forEach { (tx, n) -> val hex = "%03X".format(tx); put(SystemResult(hex, n, SystemResult.State.NO_RESPONSE, null, emptyList(), if (HeavyEcus.sa(hex, iso) in heard) "차에 있고 센서값도 보내는데 고장코드는 알려 주지 않는 장치예요" else null)) }
        }
        onProgress(if (stopped) "멈춤" else "완료", 1f)
        // 영구 코드(0A)에 답하지 않는 옛 차가 많아서, 셋 다 못 읽었거나 답이 깨진 것만 '못 읽음'으로 적어요
        return ScanReport(t0, (System.currentTimeMillis() - t0) / 1000.0, vin, elm.protocol.label, dtcs, ready, systems, stopped, unread)
    }

    private class Stopped : RuntimeException()

    /**
     * 제어기 하나의 고장코드를 읽어요. 고장이 나왔으면 한 번 더 물어 같은 코드가 나올 때만 믿어요. 없는 고장을 보여 주면 멀쩡한 부품을 갈게 돼요.
     * 두 번째는 고장인 코드만 물어서 금방 끝나요. 답이 느린 제어기(몇 초씩 걸리는 상용차 등)는 연결이 멀쩡하면 되묻지 않아요.
     */
    private fun readSure(tx: String, read: (Int) -> Pair<String, List<Dtc>>): Pair<String, List<Dtc>> {
        var first: Pair<String, List<Dtc>>? = null; var why: Throwable? = null; val seen = mutableListOf<Set<String>>()
        for (i in 0 until TRIES) {
            val t = System.currentTimeMillis()
            val r = try { read(if (first == null) 0xFF else UdsService.ACTIVE_MASK) } catch (x: Exception) { why = x; if (elm.dead || elm.hurts == 0 || i > 1) break else continue }
            val on = r.second.filter { isActive(it) }.map { it.full }.toSet(); val clean = elm.hurts == 0
            if (clean && (on.isEmpty() || System.currentTimeMillis() - t > 1_500) || r.first == UdsService.PROTO_CUT || on in seen) return first?.takeIf { f -> f.second.filter { isActive(it) }.map { it.full }.toSet() == on } ?: r
            seen += on; if (first == null) first = r
        }
        if (seen.isEmpty()) throw why ?: dev.semanti.scan.core.elm.ElmException("$tx 고장코드를 못 읽었어요")
        throw dev.semanti.scan.core.elm.ElmException("읽을 때마다 결과가 달라요. 진단기를 뽑았다 다시 꽂고 재검색하세요")
    }

    private fun readUnit(uds: UdsService, tx: String, name: String): SystemResult = runCatching { val (proto, list) = readSure(tx) { m -> uds.readDtcs(tx, m) }; udsResult(tx, name, proto, list) }
        .getOrElse { SystemResult(tx, name, SystemResult.State.ERROR, null, emptyList(), it.message) }

    private fun nodeResult(n: J1939.Node): SystemResult {
        val list = n.codes()
        // 값은 보내는데 고장코드 방송(DM1)은 못 들은 장치를 '정상'이라고 하지 않아요
        val unheard = n.lamps == null && n.previous.isEmpty()
        return SystemResult(HeavyEcus.j1939Tx(n.sa), n.name, if (list.any { isActive(it) }) SystemResult.State.FAULT else if (unheard) SystemResult.State.ERROR else SystemResult.State.OK, "J1939", list,
            n.lamps?.takeIf { it.any }?.let { "켜진 표시등: ${it.text}" } ?: if (n.lamps == null) "고장코드 방송을 듣지 못했어요. 고장이 있을 때만 방송하는 차도 있으니 계기판 경고등을 같이 봐 주세요" else null)
    }

    companion object {
        /** 결과가 두 번 같게 나올 때까지 읽어 보는 횟수 */
        private const val TRIES = 4
        const val UNREAD = "답이 빠지거나 깨져서 끝까지 못 읽었어요. 진단기가 끝까지 꽂혔는지 보고 재검색하세요"
        /** 표준 코드를 끝까지 못 읽었을 때의 설명. 엔진 제어기가 말하는 수보다 적게 읽혔으면 그 수를 같이 말해요 */
        fun unread(ready: List<Readiness>, dtcs: List<Dtc>): String { val say = ready.sumOf { it.dtcCount }; val got = dtcs.count { it.kind == Dtc.Kind.STORED }
            return if (say <= got) UNREAD else "엔진 제어기는 확정 고장코드가 ${say}개라고 하는데 ${if (got == 0) "하나도 못 읽었어요" else "${got}개만 읽혔어요"}. 진단기가 끝까지 꽂혔는지 보고 재검색하세요" }
        /** 시스템 선택 화면에 보여줄 후보: 브랜드별로 알려진 제어기 주소와 이름 */
        fun candidates(brand: Brand?, truck: TruckLink? = null): List<Pair<Int, String>> = if (truck != null && (truck.kline || truck.ask == null || truck.ask.is29bit)) when {
            truck.kline -> KLine.ADDRS.map { (a, n) -> KLine.tx(a).toInt(16) to n }.distinctBy { it.second }
            truck.iso && truck.ask != null -> EcuHints.ADDR29.filterKeys { it != 0x11 }.map { (a, n) -> "18DA%02XF1".format(a).toInt(16) to n }
            else -> listOf(0x00, 0x03, 0x0B, 0x17, 0x21, 0x3D, 0x3E, 0x2A, 0x2F, 0x13, 0x10, 0x19, 0x33, 0xE8, 0xEE).map { a -> (if (truck.ask == null) HeavyEcus.j1939Tx(a) else "18DA%02XF1".format(a)).toInt(16) to HeavyEcus.name(a, true) }
        } else
            EcuHints.shownFor(brand).map { it.tx to it.name }
    }

    /**
     * 시스템 하나 소거. 승인(길게 누르기) 뒤에서만 불러요. 상용차는 같은 제어기가 진단 기록과 방송(DM1) 기록을 따로 갖고 있어서 둘 다 지워요
     */
    fun clearOne(tx: String): Boolean {
        val bus = elm.truck?.j1939 != null; val sa = HeavyEcus.sa(tx, elm.truck?.iso == true)
        if (HeavyEcus.isJ1939(tx)) { J1939.clear(elm, sa!!); return true }
        val ok = UdsService(elm).clearDtcs(tx).positive
        if (bus && sa != null) runCatching { J1939.clear(elm, sa) }
        return ok
    }

    /** 여러 시스템 다시 읽기(소거 뒤 확인). 상용차 방송은 한 번만 듣고 나눠 써요 */
    fun scanMany(list: List<Pair<String, String>>): Map<String, SystemResult> {
        val bus = if (elm.truck?.j1939 != null && list.count { HeavyEcus.sa(it.first, elm.truck?.iso == true) != null } > 1) runCatching { J1939.survey(elm, 1.5, ident = false) }.getOrNull() else null
        return list.associate { (tx, name) -> tx to scanOne(tx, name, bus) }
    }

    /** 시스템 하나만 다시 검색('재검색'). "OBD" 는 표준 OBD 코드 */
    fun scanOne(tx: String, name: String, bus: J1939.Survey? = null): SystemResult {
        if (tx == "OBD" || tx == "7E8") {
            val obd = ObdService(elm)
            val ready = runCatching { obd.readiness() }.getOrElse { emptyList() }; val got = obd.allDtcs(ready = ready); val list = got.list
            // 코드가 안 왔으면, 정말 없는 건지 차가 답을 안 한 건지 확인해요
            val state = if (list.isNotEmpty()) SystemResult.State.FAULT else if (ready.isEmpty()) SystemResult.State.NO_RESPONSE else if (got.unread.isNotEmpty()) SystemResult.State.ERROR else SystemResult.State.OK
            return SystemResult(tx, name, state, "OBD-II", list, if (got.unread.isNotEmpty() && state != SystemResult.State.NO_RESPONSE) unread(ready, list) else null)
        }
        if (HeavyEcus.isJ1939(tx)) return runCatching {
            val sa = HeavyEcus.addr(tx)!!
            (bus ?: J1939.survey(elm, 1.2, ident = false)).nodes.firstOrNull { it.sa == sa }?.let { nodeResult(it).copy(name = name) } ?: SystemResult(tx, name, SystemResult.State.NO_RESPONSE, "J1939", emptyList())
        }.getOrElse { SystemResult(tx, name, SystemResult.State.ERROR, "J1939", emptyList(), it.message) }
        return runCatching {
            val (proto, list) = if (KLine.isTx(tx)) readSure(tx) { KLine(elm).readDtcs(tx) } else UdsService(elm).let { u -> readSure(tx) { m -> u.readDtcs(tx, m) } }
            // 방송도 하는 상용차 제어기면 방송 쪽 코드까지 한 줄로
            val more = HeavyEcus.sa(tx, elm.truck?.iso == true)?.takeIf { elm.truck?.j1939 != null }?.let { sa -> runCatching { (bus ?: J1939.survey(elm, 1.0, ident = false)).nodes.firstOrNull { it.sa == sa }?.codes() }.getOrNull() }.orEmpty().filter { d -> list.none { it.full == d.full } }
            udsResult(tx, name, proto + if (more.isEmpty()) "" else " + J1939", list + more)
        }.getOrElse { SystemResult(tx, name, if (it.message?.contains("응답") == true) SystemResult.State.NO_RESPONSE else SystemResult.State.ERROR, null, emptyList(), it.message) }
    }

    /** 읽은 코드로 시스템 상태 정하기. 응답이 잘려 앞부분만 본 경우 고장이 안 보여도 '정상'이라고 하지 않아요 */
    private fun udsResult(tx: String, name: String, proto: String, list: List<Dtc>): SystemResult {
        val cut = proto == UdsService.PROTO_CUT
        val state = when { list.any { isActive(it) } -> SystemResult.State.FAULT; cut -> SystemResult.State.ERROR; else -> SystemResult.State.OK }
        return SystemResult(tx, name, state, proto, list, if (cut) "뒤쪽 코드는 확인하지 못했어요" else null)
    }

    /** UDS 상태 바이트에서 확정(bit3)·지금 실패(bit0)·임시(bit2)면 고장으로 봐요. 기록만 남은 건 정상 쪽. */
    private fun isActive(d: Dtc): Boolean {
        val s = d.status ?: return true
        return s and 0x0D != 0
    }
}
