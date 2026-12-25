package dev.semanti.scan.core.obd

import dev.semanti.scan.core.elm.EcuMessage
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmException
import dev.semanti.scan.core.elm.toHex
import dev.semanti.scan.core.j1939.J1939

/** PID 값 하나 */
data class PidValue(val ecu: String, val def: PidDef, val value: Double) {
    fun toMap() = mapOf("ecu" to ecu, "key" to def.key, "name" to def.name, "value" to round(value), "unit" to def.unit)
    companion object { fun round(v: Double) = Math.round(v * 100) / 100.0 }
}

data class Readiness(val ecu: String, val mil: Boolean, val dtcCount: Int, val diesel: Boolean, val monitors: List<Monitor>) {
    data class Monitor(val name: String, val available: Boolean, val complete: Boolean)
    fun toMap() = mapOf("ecu" to ecu, "mil" to mil, "dtcCount" to dtcCount, "engine" to if (diesel) "디젤" else "가솔린",
        "monitors" to monitors.filter { it.available }.map { mapOf("name" to it.name, "complete" to it.complete) })
}

data class Mode06Result(val ecu: String, val mid: Int, val tid: Int, val unitId: Int, val value: Int, val min: Int, val max: Int) {
    /** 코드를 지운 뒤 아직 돌지 않은 시험은 값과 기준이 모두 0 으로 와요. 합격이 아니라 '아직'이에요 */
    val done: Boolean get() = value != 0 || min != 0 || max != 0
    val pass: Boolean get() = !done || value in min..max
    // 나타낼 수 있는 가장 끝 값은 '그쪽으로는 기준이 없다'는 뜻이에요
    private val low get() = min > if (Uas.signed(unitId)) -32768 else 0
    private val high get() = max < if (Uas.signed(unitId)) 32767 else 65535
    /** 합격이지만 실제로 정해진 기준에 아주 가까운지. 기준이 없는 쪽 끝에 붙어 있는 건 아무 문제가 아니에요 */
    val near: Boolean get() = done && pass && mid !in 0xA1..0xAD && when {
        low && high -> minOf(value - min, max - value) < (max - min) * 0.08
        high -> max > 0 && value > max * 0.92
        low -> min > 0 && value < min * 1.08
        else -> false }
    val text: String get() = if (done) Uas.text(unitId, value) else "–"
    val range: String get() = when { !done -> "아직 안 돌았어요"; low && high -> Uas.range(unitId, min, max); high -> Uas.text(unitId, max) + " 이하"; low -> Uas.text(unitId, min) + " 이상"; else -> "기준 없음" }
    fun toMap() = mapOf("reading" to text, "limit" to range, "completed" to done, "nearLimit" to near, "ecu" to ecu, "monitor" to Mode06Names.mid(mid), "test" to Mode06Names.tid(mid, tid),
        "mid" to "%02X".format(mid), "tid" to "%02X".format(tid), "uasid" to "%02X".format(unitId),
        "value" to value, "min" to min, "max" to max, "pass" to pass)
}

/**
 * 표준 OBD-II (SAE J1979) 서비스. 모든 차에서 통하는 기본 진단이에요.
 * 요청은 기능 주소(7DF)로 보내서 응답하는 모든 ECU의 답을 받아요.
 */
class ObdService(private val elm: ElmConnection) {
    // 유로6 대형차는 같은 값을 UDS 로 물어요: PID 0C → 22 F40C(ISO 27145). J1939 만 하는 차는 묻지 않고 방송을 들어요
    private val wwh get() = elm.dialect == dev.semanti.scan.core.elm.Dialect.WWH
    /** 묻지 않고 방송만 듣는 상용차인지 */
    val broadcast get() = elm.dialect == dev.semanti.scan.core.elm.Dialect.J1939
    private fun hexOf(pid: Int) = if (wwh) "22F4%02X".format(pid) else "01%02X".format(pid)
    companion object {
        /** 끝값이 엔진마다 다를 수 있는 항목([scales]) */
        private val SCALED = setOf(0x0B, 0x10, 0x44) + (0x24..0x2B) + (0x34..0x3B)
        /** 차속을 읽을 때마다 알려 줘요(km/h). 달리는 동안 화면을 가리는 데 써요 */
        @Volatile var onSpeed: ((Double) -> Unit)? = null
        /**
         * 여러 제어기가 같은 항목에 답했으면 엔진 것만 남겨요. 29비트 차의 엔진은 10 또는 00 번이고,
         * 상용차 방송 값은 보내는 곳이 항목마다 달라서(공기압·계기판) 항목별로 하나씩 골라요.
         */
        fun engineOnly(list: List<PidValue>): List<PidValue> = if (list.any { it.ecu == "7E8" }) list.filter { it.ecu == "7E8" }
            else list.groupBy { it.def.key }.values.map { v -> v.minByOrNull { engineRank(it.ecu) }!! }
        /** 29비트 차에서 엔진일 만한 순서: 00·10 이 대부분, 혼다 신형은 0E, GM 신형은 11 */
        internal fun engineRank(ecu: String): Int = if (ecu == "7E8") 0 else if (ecu == "00") 1 else ENGINES.indexOfFirst { ecu.endsWith(it) }.let { if (it < 0) 9 else it + 2 }
        private val ENGINES = listOf("10", "0E", "11")
        /** 표준 OBD 로만 만난 제어기의 이름 */
        fun nameOf(ecu: String): String = when { ecu == "7E8" || ecu.length != 3 && engineRank(ecu) < 9 -> "엔진(OBD)"; ecu == "7E9" || ecu.endsWith("18") || ecu.endsWith("1E") || ecu.endsWith("1D") -> "변속기(OBD)"; else -> "OBD $ecu" }
    }
    /** 현재 값 응답에서 데이터만(41 PID … 또는 62 F4 PID …) */
    private fun now(m: EcuMessage, pid: Int): IntArray? = if (!wwh) body(m, 1, pid) else m.data.map { it.toInt() and 0xFF }.let { d -> if (d.size >= 3 && d[0] == 0x62 && d[1] == 0xF4 && d[2] == pid) d.drop(3).toIntArray() else null }

    /** 답이 깨져서 끝까지 못 읽었어요. 받은 데까지로 '코드 없음'이라고 하면 안 될 때 써요 */
    class Torn : ElmException("답이 중간에 깨졌어요")

    private fun req(hex: String, timeout: Long = elm.profile.commandTimeoutMs, all: Boolean = false): List<EcuMessage> = elm.exclusive {
        useFunctionalAddressing()
        var (r, msgs) = request(hex, timeout)
        // 응답이 없으면 수신 필터가 안 풀린 건지 확인하고(클론 어댑터), 고쳤으면 한 번 더 물어요
        val silent = msgs.isEmpty() && (r.ok || r.error?.uppercase()?.contains("NO DATA") == true)
        val fixed = when { msgs.isNotEmpty() -> { noteFunctionalReply(true); false }; silent -> noteFunctionalReply(false); else -> false }
        if (fixed) {
            useFunctionalAddressing()
            val again = request(hex, timeout); r = again.first; msgs = again.second
            if (msgs.isNotEmpty()) noteFunctionalReply(true)
        }
        val err = r.error
        if (err != null && !err.uppercase().contains("NO DATA")) throw ElmException("$hex: $err")
        if (all && torn) throw Torn()
        msgs
    }

    /** 응답 앞의 서비스 바이트(+0x40)와 PID를 확인하고 나머지만 돌려줘요 */
    private fun body(m: EcuMessage, service: Int, pid: Int?): IntArray? {
        val d = m.data.map { it.toInt() and 0xFF }
        if (d.isEmpty() || d[0] != service + 0x40) return null
        if (pid == null) return d.drop(1).toIntArray()
        if (d.size < 2 || d[1] != pid) return null
        return d.drop(2).toIntArray()
    }

    fun supportedPids(service: Int = 1): Map<String, Set<Int>> {
        if (broadcast) return if (service == 1) mapOf("00" to liveDefs().map { it.pid }.filter { it < J1939.PID_BASE }.toSet()) else emptyMap()
        if (wwh && service != 1) return emptyMap()
        val result = LinkedHashMap<String, MutableSet<Int>>()
        var base = 0
        while (base <= 0xE0) {
            val reqHex = if (service == 1) hexOf(base) else if (service == 2) "%02X%02X00".format(service, base) else "%02X%02X".format(service, base)
            val msgs = runCatching { req(reqHex) }.getOrElse { emptyList() }
            var more = false
            for (m in msgs) {
                val b = (if (service == 1) now(m, base) else body(m, service, base)) ?: continue
                val bits = if (service == 2) b.drop(1) else b.toList()   // mode 02 는 프레임 번호가 하나 더
                if (bits.size < 4) continue
                val set = result.getOrPut(m.source) { mutableSetOf() }
                for (i in 0 until 32) if ((bits[i / 8] shr (7 - i % 8)) and 1 == 1) set += base + i + 1
                if (base + 0x20 in set) more = true
            }
            if (!more) break
            base += 0x20
        }
        return result
    }

    /** CAN 차에서 여러 PID 를 한 번에(최대 6개) 물어봐서 빠르게. 안 되는 ECU면 하나씩으로 돌아가요. */
    fun readPids(defs: List<PidDef>): List<PidValue> {
        // 상용차 방송 값(공기압·매연 쌓임 등)은 듣기로, 나머지는 묻기로
        if (!broadcast && elm.truck?.j1939 != null && elm.liveDefs == null) liveDefs()      // 어느 항목이 방송으로만 나오는지 먼저 알아야 해요
        val (truck, ask) = defs.distinct().partition { broadcast || it.pid >= J1939.PID_BASE || it.key in elm.busKeys }
        val heard = if (truck.isEmpty() || !broadcast && elm.truck?.j1939 == null) emptyList() else J1939.readKeys(elm, truck.map { it.key }.toSet()).mapNotNull { (k, v) -> truck.firstOrNull { it.key == k }?.let { PidValue("%02X".format(v.second), it, v.first) } }
        return (if (ask.isEmpty()) heard else askPids(ask) + heard).also { r -> onSpeed?.let { f -> r.firstOrNull { it.def.key == "speed" }?.let { f(it.value) } } }
    }

    /**
     * 흡기압 255kPa, 공기량 655g/s 처럼 표준 배율의 끝을 넘는 엔진은 끝값을 PID 4F(람다·전압·전류·흡기압)와 50(공기량)으로 알려 줘요.
     * 그 값으로 다시 맞추지 않으면 멀쩡한 흡기압이 절반으로 보여요. 0 이거나 표준보다 크지 않으면 그대로 둬요.
     */
    private fun scales(): Map<String, Double> {
        fun ask(pid: Int) = runCatching { req(hexOf(pid)) }.getOrElse { emptyList() }.firstNotNullOfOrNull { m -> now(m, pid)?.takeIf { it.size >= 4 } }
        val a = ask(0x4F); val m = HashMap<String, Double>()
        fun put(max: Int, normal: Double, keys: List<String>) { if (max > normal) keys.forEach { m[it] = max / normal } }
        if (a != null) { put(a[0], 2.0, Pids.ALL.map { it.key }.filter { it.startsWith("lambda_") }); put(a[1], 8.0, listOf("afs_v_b1s1")); put(a[2], 128.0, listOf("afs_ma_b1s1")); put(a[3] * 10, 255.0, listOf("map")) }
        ask(0x50)?.let { put(it[0] * 10, 656.0, listOf("maf")) }
        return m
    }

    private fun askPids(defs: List<PidDef>): List<PidValue> {
        val (batch, single) = defs.partition { it.batch }
        val byPid = batch.groupBy { it.pid }
        val out = mutableListOf<PidValue>()
        var done = false
        if (elm.protocol.isCan && byPid.size > 1 && elm.multiPidOk != false) {
            for (group in byPid.keys.chunked(if (wwh) 3 else 6)) {   // 한 프레임에 들어가는 만큼(7바이트)
                val msgs = runCatching { req(if (wwh) "22" + group.joinToString("") { "F4%02X".format(it) } else "01" + group.joinToString("") { "%02X".format(it) }) }.getOrElse { emptyList() }
                for (m in msgs) {
                    val d = m.data.map { it.toInt() and 0xFF }
                    if (d.isEmpty() || d[0] != (if (wwh) 0x62 else 0x41)) continue
                    var i = 1
                    while (i < d.size) {
                        if (wwh && d[i++] != 0xF4 || i >= d.size) break
                        val ds = byPid[d[i]]?.takeIf { d[i] in group } ?: break; val n = ds[0].bytes
                        if (i + 1 + n > d.size) break
                        val b = d.subList(i + 1, i + 1 + n).toIntArray(); ds.forEach { add(out, m.source, it, b) }
                        i += 1 + n; done = true
                    }
                }
            }
            if (done) elm.multiPidOk = true
        }
        // 하나씩 물으면 되는데 한꺼번에는 안 됐을 때만 '안 되는 차'로 기억해요. 키가 꺼져 답이 없었던 건 빼고요
        if (!done) { val one = readPidsOne(batch); out += one; if (one.isNotEmpty() && elm.protocol.isCan && byPid.size > 1 && elm.multiPidOk == null) elm.multiPidOk = false }
        if (single.isNotEmpty()) out += readPidsOne(single)
        return rescale(out)
    }
    /** 값이 나온 다음에 배율을 물어요(키가 꺼져 답이 없던 것을 '배율 없음'으로 기억하지 않게) */
    private fun rescale(l: List<PidValue>): List<PidValue> {
        val k = elm.pidScale ?: if (l.any { it.def.pid in SCALED }) scales().also { elm.pidScale = it } else return l
        return if (k.isEmpty()) l else l.map { v -> k[v.def.key]?.let { v.copy(value = v.value * it) } ?: v }
    }

    private fun add(out: MutableList<PidValue>, ecu: String, def: PidDef, b: IntArray) { val v = def.decode(b); if (!v.isNaN()) out += PidValue(ecu, def, v) }

    private fun readPidsOne(defs: List<PidDef>): List<PidValue> {
        val out = mutableListOf<PidValue>()
        for ((pid, ds) in defs.groupBy { it.pid }) {
            val msgs = runCatching { req(hexOf(pid)) }.getOrElse { emptyList() }
            for (m in msgs) {
                val b = now(m, pid) ?: continue
                // 하나씩 묻는 긴 항목은 차마다 길이가 달라서, 모자란 값만 빼고 읽어요
                if (ds[0].batch && b.size < ds[0].bytes) continue
                ds.forEach { add(out, m.source, it, b) }
            }
        }
        return out
    }

    /**
     * 이 차가 실제로 값을 주는 항목. '지원' 표에 있어도 안에 든 센서가 없는 경우가 많아서(배기 온도 4개 중 2개만 등) 한 번 읽어 보고 걸러요.
     * 연결마다 한 번만 확인해요.
     */
    fun liveDefs(): List<PidDef> {
        elm.liveDefs?.let { return it }
        if (broadcast) return runCatching { J1939.liveKeys(elm) }.getOrElse { emptyList() }.mapNotNull { Pids.find(it) }.also { if (it.isNotEmpty()) elm.liveDefs = it }
        val sup = runCatching { supportedPids(1).values.flatten().toSet() }.getOrElse { emptySet() }
        if (sup.isEmpty()) return emptyList()
        val all = Pids.ALL.filter { it.pid in sup }; val (plain, ask) = all.partition { it.batch }
        val got = if (ask.isEmpty()) emptySet() else readPidsOne(ask).map { it.def.key }.toSet()
        val mine = (plain + ask.filter { it.key in got }).sortedBy { Pids.ALL.indexOf(it) }
        // 묻고 답하는 차라도 J1939 방송이 같이 돌면 거기서만 나오는 값(공기압·기어·매연 쌓임)을 뒤에 붙여요
        val more = if (elm.truck?.j1939 == null) emptyList() else runCatching { J1939.liveKeys(elm) }.getOrElse { emptyList() }.filter { k -> mine.none { it.key == k } }.mapNotNull { Pids.find(it) }
        elm.busKeys = more.map { it.key }.toSet()
        return (mine + more).also { elm.liveDefs = it }
    }

    fun readDtcs(kind: Dtc.Kind): List<Dtc> {
        if (broadcast) return if (kind != Dtc.Kind.STORED) emptyList() else J1939.survey(elm, 1.2, more = false).nodes.flatMap { n -> n.active.map { Dtc(it.code, null, null, kind, "%02X".format(n.sa)) } }
        if (wwh) {
            // 묶음 33 = 배출가스. 상태 08 확정 · 04 임시, 심각도 1E = 모든 등급. 영구 코드는 19 55
            val hex = when (kind) { Dtc.Kind.PENDING -> "194233041E"; Dtc.Kind.PERMANENT -> "195533"; else -> "194233081E" }
            return req(hex, all = true).flatMap { m ->
                val d = m.data.map { it.toInt() and 0xFF }
                when {
                    d.size > 6 && d[0] == 0x59 && d[1] == 0x42 -> dev.semanti.scan.core.uds.UdsService.parseWwh(m.data, m.source)
                    d.size > 5 && d[0] == 0x59 && d[1] == 0x55 -> d.drop(5).chunked(4).filter { it.size == 4 }.mapNotNull { dev.semanti.scan.core.uds.UdsService.dtcOf(it[0], it[1], it[2], it[3], d[4], m.source) }
                    else -> emptyList()
                }.map { Dtc(it.code, it.ftb, null, kind, m.source) }
            }.distinctBy { it.ecu + it.full }
        }
        val service = when (kind) { Dtc.Kind.STORED -> 0x03; Dtc.Kind.PENDING -> 0x07; Dtc.Kind.PERMANENT -> 0x0A; else -> 0x03 }
        val msgs = req("%02X".format(service), all = true)
        val can = elm.protocol.isCan
        val out = mutableListOf<Dtc>()
        for (m in msgs) {
            val b = body(m, service, null) ?: if (m.data.isNotEmpty() && m.data[0] != 0x7F.toByte()) throw Torn() else continue       // 묻지 않은 답: 글자가 바뀌었어요
            // CAN: 첫 바이트가 개수. CAN 아님: 프레임마다 3개씩, 개수 바이트 없음
            val bytes = if (can && b.isNotEmpty()) b.drop(1) else b.toList()
            var i = 0
            while (i + 1 < bytes.size) {
                val hi = bytes[i]; val lo = bytes[i + 1]; i += 2
                if (hi == 0 && lo == 0) continue
                out += Dtc(Dtc.decode(hi, lo), kind = kind, ecu = m.source)
            }
        }
        return out.distinctBy { it.ecu + it.code + it.kind }
    }

    /** 표준 고장코드를 종류마다 모아 읽은 것. [unread] 에 적힌 종류는 코드가 '없는' 게 아니라 '모르는' 거예요 */
    class Codes(val list: List<Dtc>, val unread: List<String>) { /** 확정 코드를 끝까지 읽었는지 */ val sure get() = Dtc.Kind.STORED.label !in unread }

    /**
     * 표준 고장코드 읽기. 코드가 나왔거나 글자를 흘리는 연결이면 한 번 더 읽어 같은 답이 두 번 나올 때만 믿어요.
     * @param ready 레디니스. 엔진 제어기가 말한 확정 코드 수보다 적게 읽혔으면 답을 놓친 거라, 다시 읽고 그래도 모자라면 '못 읽음'으로 적어요
     */
    fun allDtcs(kinds: List<Dtc.Kind> = listOf(Dtc.Kind.STORED, Dtc.Kind.PENDING, Dtc.Kind.PERMANENT), ready: List<Readiness> = emptyList()): Codes {
        val unread = mutableListOf<String>(); val out = kinds.associateWith { k -> val (l, sure) = std(k); if (!sure) unread += k.label; l }.toMutableMap()
        val say = ready.sumOf { it.dtcCount }
        if (Dtc.Kind.STORED in out && say > out.getValue(Dtc.Kind.STORED).size) {
            std(Dtc.Kind.STORED).first.let { if (it.size > out.getValue(Dtc.Kind.STORED).size) out[Dtc.Kind.STORED] = it }
            if (say > out.getValue(Dtc.Kind.STORED).size && Dtc.Kind.STORED.label !in unread) unread += Dtc.Kind.STORED.label
        }
        return Codes(kinds.flatMap { out.getValue(it) }, unread)
    }
    /** 한 종류 읽기. 두 번째 값은 끝까지 제대로 읽었는지예요 */
    private fun std(kind: Dtc.Kind): Pair<List<Dtc>, Boolean> {
        fun codes(l: List<Dtc>) = l.map { it.ecu + it.full }.toSet()
        val seen = mutableListOf<List<Dtc>>(); var broken = false
        for (i in 0 until 4) {
            val l = try { readDtcs(kind) } catch (_: Torn) { broken = true; continue } catch (_: Exception) { if (i > 0) broken = true; if (i == 0) continue else break }
            if (l.isEmpty() && elm.hurts == 0 || seen.any { codes(it) == codes(l) }) return l to true
            seen += l
        }
        return seen.flatten().groupBy { it.ecu + it.full }.values.filter { it.size > 1 }.map { it[0] } to !(broken || seen.isNotEmpty())
    }

    /** thisCycle=true 면 PID 41(이번 주행 사이클 모니터 상태), 아니면 PID 01(지운 뒤 누적) */
    fun readiness(thisCycle: Boolean = false): List<Readiness> = if (broadcast) emptyList() else req(hexOf(if (thisCycle) 0x41 else 0x01)).mapNotNull { m ->
        val b = now(m, if (thisCycle) 0x41 else 0x01) ?: return@mapNotNull null
        if (b.size < 4) return@mapNotNull null
        val (a, bb, c, d) = listOf(b[0], b[1], b[2], b[3])
        val diesel = (bb shr 3) and 1 == 1
        val mons = mutableListOf(
            Readiness.Monitor("실화", bb and 0x01 != 0, bb and 0x10 == 0),
            Readiness.Monitor("연료 시스템", bb and 0x02 != 0, bb and 0x20 == 0),
            Readiness.Monitor("종합 부품", bb and 0x04 != 0, bb and 0x40 == 0),
        )
        val names = if (diesel) listOf("NMHC 촉매", "NOx/SCR", "", "과급 압력", "", "배기 센서", "PM 필터", "EGR/VVT")
                    else listOf("촉매", "가열 촉매", "증발가스", "2차 공기", "에어컨 냉매", "O2 센서", "O2 히터", "EGR/VVT")
        names.forEachIndexed { i, n -> if (n.isNotEmpty()) mons += Readiness.Monitor(n, (c shr i) and 1 == 1, (d shr i) and 1 == 0) }
        Readiness(m.source, a and 0x80 != 0, a and 0x7F, diesel, mons)
    }

    /**
     * 이 차의 엔진 종류(가솔린·디젤·LPG·하이브리드·전기)와 그렇게 본 근거.
     * 차량 기록의 연료에, 엔진 ECU 에 물어본 것(PID 01 의 압축착화 표시, PID 51 연료 종류)을 더해요. ECU 조회는 연결당 한 번이에요.
     */
    fun engineGuess(): EngineGuess {
        if (!elm.engineProbed) {
            val ready = runCatching { readiness() }.getOrElse { emptyList() }
            val engine = ready.minByOrNull { engineRank(it.ecu) }
            if (engine != null) {
                elm.compressionIgnition = engine.diesel
                elm.obdFuelType = runCatching { req(hexOf(0x51)) }.getOrElse { emptyList() }.firstNotNullOfOrNull { m -> now(m, 0x51)?.firstOrNull() }
                elm.engineProbed = true   // 엔진 ECU 가 답했을 때만 — 시동 전이라 답이 없었으면 다음에 다시 물어요
            }
        }
        val g = EngineGuess.of(EngineKind.recordFuel(), elm.obdFuelType, elm.compressionIgnition)
        // 연료를 알려 주지 않는 대형차는 디젤로 봐요(대형 LPG·CNG 버스는 차종 선택에서 고르면 그걸 따라요)
        return (if (g.kind == EngineKind.UNKNOWN && elm.truck != null) EngineGuess(EngineKind.DIESEL, "24V 상용차라 디젤 기준으로 봤어요") else g).also { EngineKind.current = it.kind }
    }
    fun engineKind(): EngineKind = engineGuess().kind

    fun readVin(): String? {
        if (broadcast) return J1939.readVin(elm)
        if (wwh) return req("22F802", 8000).firstNotNullOfOrNull { m -> m.data.map { it.toInt() and 0xFF }.takeIf { it.size > 3 && it[0] == 0x62 }?.let { dev.semanti.scan.core.vehicle.VinReader.fromBytes(it.drop(3)) } }
        val msgs = req("0902", 8000)
        val can = elm.protocol.isCan
        for (m in msgs) {
            val d = m.data.map { it.toInt() and 0xFF }
            if (d.size < 3 || d[0] != 0x49 || d[1] != 0x02) continue
            val chars = if (can) d.drop(3) else d.drop(2)  // CAN: 49 02 01 + 17바이트
            val s = chars.filter { it in 0x30..0x5A }.map { it.toChar() }.joinToString("")
            if (s.length >= 17) return s.takeLast(17)
        }
        // CAN 아닌 차: 줄마다 49 02 순번 + 4글자
        if (!can) {
            val parts = msgs.mapNotNull { m -> m.data.map { it.toInt() and 0xFF }.takeIf { it.size >= 3 && it[0] == 0x49 && it[1] == 0x02 } }
                .sortedBy { it[2] }.flatMap { it.drop(3) }.filter { it in 0x30..0x5A }.map { it.toChar() }.joinToString("")
            if (parts.length >= 17) return parts.takeLast(17)
        }
        return null
    }

    data class FreezeFrame(val ecu: String, val dtc: String?, val values: List<PidValue>)

    fun freezeFrame(): List<FreezeFrame> {
        if (wwh || broadcast) return emptyList()
        val sup = supportedPids(2)
        return sup.map { (ecu, pids) ->
            val dtcMsg = runCatching { req("020200") }.getOrElse { emptyList() }.firstOrNull { it.source == ecu }
            val dtc = dtcMsg?.data?.map { it.toInt() and 0xFF }?.let { d -> if (d.size >= 5 && (d[3] != 0 || d[4] != 0)) Dtc.decode(d[3], d[4]) else null }
            val values = mutableListOf<PidValue>()
            for (pid in pids.sorted()) {
                val defs = Pids.of(pid); if (defs.isEmpty()) continue
                val m = runCatching { req("02%02X00".format(pid)) }.getOrElse { emptyList() }.firstOrNull { it.source == ecu } ?: continue
                val d = m.data.map { it.toInt() and 0xFF }
                if (d.size < 4 || (defs[0].batch && d.size < 3 + defs[0].bytes) || d[0] != 0x42 || d[1] != pid) continue
                val b = d.drop(3).toIntArray(); defs.forEach { add(values, ecu, it, b) }
            }
            FreezeFrame(ecu, dtc, rescale(values))
        }
    }

    /** Mode 06: 온보드 모니터 테스트 결과(CAN 차만). mids 를 비우면 지원하는 것 전부. */
    fun mode06(mids: List<Int> = emptyList()): List<Mode06Result> {
        if (wwh || broadcast) throw ElmException("이 상용차는 온보드 시험 결과를 표준 방식(Mode 06)으로 주지 않아요")
        if (!elm.protocol.isCan) throw ElmException("Mode 06 결과 풀이는 CAN 차만 지원해요")
        val targets = mids.ifEmpty { supportedPids(6).values.flatten().distinct().filter { it % 0x20 != 0 }.sorted() }
        val out = mutableListOf<Mode06Result>()
        for (mid in targets) {
            val msgs = runCatching { req("06%02X".format(mid)) }.getOrElse { emptyList() }
            for (m in msgs) {
                val d = m.data.map { it.toInt() and 0xFF }
                if (d.isEmpty() || d[0] != 0x46) continue
                var i = 1
                while (i + 9 <= d.size) {
                    val r = d.subList(i, i + 9)
                    fun v(at: Int) = Uas.raw(r[2], r[at], r[at + 1])
                    out += Mode06Result(m.source, r[0], r[1], r[2], v(3), v(5), v(7))
                    i += 9
                }
            }
        }
        return out
    }

    /**
     * Mode 09 차량 정보: 보정 ID(CALID), 보정 검증 번호(CVN), ECU 이름.
     * 스캐너의 "ECU 정보" 화면에 나오는 표준 항목이에요. 읽기만 해요.
     */
    fun vehicleInfo(): List<Map<String, Any?>> {
        if (broadcast) return J1939.survey(elm, 1.2).nodes.filter { it.info.isNotEmpty() }.map { mapOf("ecu" to "%02X".format(it.sa), "ecuName" to it.name, "calibrationIds" to it.info) }
        val out = linkedMapOf<String, MutableMap<String, Any?>>()
        // WWH-OBD 는 같은 정보를 22 F8xx 로 물어요
        fun grab(pid: Int): List<Pair<String, List<Int>>> = runCatching { req(if (wwh) "22F8%02X".format(pid) else "09%02X".format(pid), 6000) }.getOrElse { emptyList() }
            .mapNotNull { m -> if (wwh) m.data.map { it.toInt() and 0xFF }.takeIf { it.size > 3 && it[0] == 0x62 && it[2] == pid }?.let { m.source to it.drop(3) } else body(m, 9, pid)?.toList()?.let { m.source to (if (elm.protocol.isCan) it.drop(1) else it) } }
        fun ascii(b: List<Int>) = b.filter { it in 0x20..0x7E }.map { it.toChar() }.joinToString("").trim()
        grab(0x04).forEach { (ecu, b) -> out.getOrPut(ecu) { linkedMapOf("ecu" to ecu) }["calibrationIds"] = b.chunked(16).map(::ascii).filter { it.isNotEmpty() } }
        grab(0x06).forEach { (ecu, b) -> out.getOrPut(ecu) { linkedMapOf("ecu" to ecu) }["cvn"] = b.chunked(4).filter { it.size == 4 }.map { c -> c.joinToString("") { "%02X".format(it) } } }
        grab(0x0A).forEach { (ecu, b) -> out.getOrPut(ecu) { linkedMapOf("ecu" to ecu) }["ecuName"] = ascii(b).replace(Regex("\\s+"), " ") }
        return out.values.toList()
    }

    /**
     * Mode 05: O2 센서 감시 시험 결과(CAN 이 아닌 옛 차만 — CAN 차는 Mode 06 에 들어 있어요).
     * 센서 위치는 PID 13 으로 알아내고, 시험 01~0A 를 물어봐요.
     */
    fun o2Tests(): List<Map<String, Any?>> {
        if (elm.protocol.isCan) throw ElmException("CAN 차는 O2 센서 시험이 Mode 06(온보드 시험 결과)에 들어 있어요")
        val present = runCatching { req("0113") }.getOrElse { emptyList() }.firstNotNullOfOrNull { m -> body(m, 1, 0x13)?.firstOrNull() } ?: 0x03
        val names = listOf("B1S1", "B1S2", "B1S3", "B1S4", "B2S1", "B2S2", "B2S3", "B2S4")
        val tests = mapOf(0x01 to ("농후→희박 기준 전압" to 0.005), 0x02 to ("희박→농후 기준 전압" to 0.005), 0x03 to ("희박 판정 전압" to 0.005),
            0x04 to ("농후 판정 전압" to 0.005), 0x05 to ("농후→희박 전환 시간(s)" to 0.004), 0x06 to ("희박→농후 전환 시간(s)" to 0.004),
            0x07 to ("시험 중 최저 전압" to 0.005), 0x08 to ("시험 중 최고 전압" to 0.005), 0x09 to ("전환 사이 시간(s)" to 0.04))
        val out = mutableListOf<Map<String, Any?>>()
        for (bit in 0 until 8) {
            if ((present shr bit) and 1 == 0) continue
            val sensor = bit + 1
            for ((tid, nm) in tests) {
                val m = runCatching { req("05%02X%02X".format(tid, sensor)) }.getOrElse { emptyList() }.firstOrNull() ?: continue
                val d = m.data.map { it.toInt() and 0xFF }
                if (d.size < 4 || d[0] != 0x45) continue
                val v = d[3] * nm.second
                out += mapOf("sensor" to names[bit], "test" to nm.first, "value" to Math.round(v * 1000) / 1000.0,
                    "min" to d.getOrNull(4)?.let { Math.round(it * nm.second * 1000) / 1000.0 }, "max" to d.getOrNull(5)?.let { Math.round(it * nm.second * 1000) / 1000.0 })
            }
        }
        return out
    }

    /** Mode 04: 고장코드·프리즈 프레임·레디니스 전부 지움. 승인 게이트를 거친 뒤에만 불러요. */
    fun clearDtcs(): Map<String, Boolean> = if (broadcast) { J1939.clear(elm); mapOf("J1939" to true) }
        else if (wwh) req("14FFFF33", 8000).associate { it.source to (it.data.firstOrNull()?.toInt() == 0x54) } else req("04", 8000).associate { it.source to (it.data.firstOrNull()?.toInt() == 0x44) }

    fun rawToString(msgs: List<EcuMessage>) = msgs.joinToString("; ") { "${it.source}: ${it.data.toHex(" ")}" }
}
