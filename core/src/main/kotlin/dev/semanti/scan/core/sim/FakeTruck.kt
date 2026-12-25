package dev.semanti.scan.core.sim

import dev.semanti.scan.core.elm.ElmTransport
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/** 데모 차량: 사람이 페달을 밟고 시동을 거는 것을 흉내 내요 */
interface DemoCar {
    /** 한 번 묻고 답하는 데 걸리는 시간 */
    var latencyMs: Long
    /** 가속 페달 0~100 */
    var demoPedal: Double
    /** 지금 시동을 거는 것처럼 전압을 떨어뜨렸다가 충전 전압으로 올려요 */
    fun demoCrank()
    /** 시동을 꺼 둔 것처럼 배터리 전압만 보여요 */
    fun demoRest() {}
    /** 엔진 상태. OFF 는 시동을 끄고 키만 켠 것, CRANK 는 스타터만 도는 것 */
    enum class Engine { RUN, OFF, CRANK }
    var demoEngine: Engine
    /** 달리는 중 흉내: 서 있기 → 가속 → 정속 → 감속을 45초마다 되풀이해요 */
    var demoDrive: Boolean
    /** 키를 켜 뒀는지. 끄면 전압만 재지고 제어기는 아무 답도 안 해요 */
    var ignition: Boolean
}

/**
 * 가상 24V 상용차 + 가상 ELM327. 실차 없이 트럭·버스 통신을 시험하고 데모로 보여 줘요.
 * 표준(ISO 15765-4 · ISO 27145 · SAE J1939 · ISO 14230)에 적힌 모양대로 답하게 만들었고, 특정 차를 베낀 게 아니에요.
 * 어댑터 쪽 버릇(8자리 ATSH 를 못 받음, 형식에 안 맞는 프레임에 "<DATA ERROR", 바쁜 버스에서 BUFFER FULL)도 흉내 내요.
 */
class FakeTruck(val kind: Kind = Kind.EURO6, private val adapter: Adapter = Adapter(), latencyMs: Long = 0) : ElmTransport, DemoCar {
    enum class Kind(val label: String) {
        EURO6("29비트 CAN 500k: 엔진은 WWH-OBD, 다른 제어기는 UDS, 같은 선에 J1939 방송"),
        CAN11("11비트 CAN 500k: 승용차와 같은 표준 OBD"),
        ISO29("29비트 CAN 500k: 표준 OBD, 주소는 승용차식(엔진 10 · 변속기 18 · 브레이크 28)"),
        KLINE("K라인 KWP2000 만"),
        BROADCAST("J1939 250k 방송만"),
        BROADCAST_KLINE("J1939 250k 방송 + 제어기 진단은 K라인"),
    }
    /** 어댑터 버릇. 기본은 흔한 v1.5 클론 */
    data class Adapter(val version: String = "ELM327 v1.5", val craReset: Boolean = false, val mask: Boolean = true, val header8: Boolean = false, val raw: Boolean = true,
        val j1939: Boolean = false, val pb: Boolean = false, val jhf: Boolean = false, val bufferLines: Int = 90, val volt: Double? = null)

    @Volatile override var latencyMs = latencyMs
    /** 키 ON 인지. 꺼지면 아무도 답하지 않아요 */
    @Volatile override var ignition = true
    /** 버스 속도와 다른 속도로 보낸 횟수(차 통신을 방해할 수 있는 일) */
    var wrongSpeedSends = 0; private set
    var clearRequests = 0; private set
    override val name = "데모 상용차 (가상 ELM327)"
    val vin = "KMFGA17PPLC123456"

    private val out = ByteArrayOutputStream(); private val inBuf = StringBuilder(); private val rnd = Random(11)
    private var echo = true; private var spaces = true; private var headers = false; private var proto = '0'
    private var caf = true; private var cp = 0x18; private var sh = "DB33F1"; private var fcMode = 0; private var fcHeader = ""
    private var cra: Long? = null; private var filter: Long? = null; private var mask: Long? = null
    private var pbSpeed = 0; private var allowLong = false; private var rawId = false; private var varDlc = false; private var klineOpen: Int? = null
    /** 고장이 떠 있는 제어기(J1939 주소). 소거는 물어본 제어기 것만 지워져요 */
    private val faults = mutableSetOf(0x00, 0x03, 0x0B); private var stored = true
    private fun on(sa: Int) = sa in faults
    private val born = System.currentTimeMillis()
    @Volatile override var demoPedal = 0.0
    @Volatile private var crankAt = 0L; @Volatile private var restAt = 0L
    override fun demoCrank() { crankAt = System.currentTimeMillis() }
    override fun demoRest() { restAt = System.currentTimeMillis(); crankAt = 0 }
    @Volatile override var demoEngine = DemoCar.Engine.RUN
    override var demoDrive = false
        set(v) { if (v && !field) droveAt = System.currentTimeMillis(); field = v }
    @Volatile private var droveAt = 0L
    /** 검사에서 데모 주행을 빨리 감을 때 */
    @Volatile var roadPace = 1.0
    /** 45초 주행(서 있기 → 가속 → 정속 → 멈춤)의 속도. 달리면 1회로 공기압이 떨어져요(이 차의 SPN 1087) */
    private val road: Double? get() = if (demoDrive) (System.currentTimeMillis() - droveAt) / 1000.0 * roadPace % 45 else null
    private val kmh get() = road?.let { p -> if (p < 8) 0.0 else if (p < 22) (p - 8) * 5.5 else if (p < 36) 77.0 else (45 - p) * 8.5 } ?: 0.0
    private val pedal get() = road?.let { p -> if (p in 8.0..22.0) 75.0 else if (p in 22.0..36.0) 30.0 else 0.0 } ?: demoPedal
    private fun volts(): Double {
        val now = System.currentTimeMillis(); val t = now - crankAt
        return if (demoEngine == DemoCar.Engine.CRANK) 20.6 + rnd.nextDouble() * 0.4 else if (!ignition || demoEngine == DemoCar.Engine.OFF || restAt != 0L && crankAt == 0L && now - restAt < 30_000) 25.2 + rnd.nextDouble() * 0.1 else if (crankAt != 0L && t < 900) 20.6 + rnd.nextDouble() * 0.4 else 27.5 + rnd.nextDouble() * 0.3
    }
    private val rpm get() = when (demoEngine) { DemoCar.Engine.RUN -> 650 + (pedal * 15).toInt() + rnd.nextInt(-6, 7); DemoCar.Engine.CRANK -> 190 + rnd.nextInt(-15, 16); else -> 0 }
    private val load get() = if (demoEngine != DemoCar.Engine.RUN) 0 else 18 + (pedal * (if (demoDrive) 0.85 else 0.22)).toInt() + rnd.nextInt(3)
    private val boost get() = (pedal * 0.9).toInt()

    private val can get() = kind != Kind.KLINE
    private val busKbps get() = if (kind == Kind.BROADCAST || kind == Kind.BROADCAST_KLINE) 250 else 500
    private val broadcasts get() = kind != Kind.KLINE && kind != Kind.CAN11 && kind != Kind.ISO29
    private val kbps get() = when (proto) { '6', '7' -> 500; '8', '9', 'A' -> 250; 'B' -> pbSpeed; else -> 0 }

    // ── 방송(J1939) ───────────────────────────────────────────────
    private class Cast(val id: Long, val every: Int, val data: () -> List<Int>) { var next = 0L }
    private fun le(v: Int) = listOf(v and 0xFF, (v shr 8) and 0xFF)
    private fun t(c: Double) = le(((c + 273) / 0.03125).toInt())
    private val ff = 0xFF
    private val casts = listOf(
        Cast(0x0CF00400, 20) { val r = rpm * 8; listOf(0xF1, 125 + 14, 125 + 13) + le(r) + listOf(0, 0xFF, 0x8C) },
        Cast(0x0CF00300, 50) { listOf(0xD1, (demoPedal / 0.4).toInt(), load, ff, ff, ff, ff, ff) },
        Cast(0x0CF00203, 10) { listOf(0xCC) + le(0) + listOf(0, 0xFF) + le(rpm * 8) + listOf(ff) },
        Cast(0x18F00503, 100) { listOf(125, ff, ff, 125, ff, ff, ff, ff) },
        Cast(0x18F0010B, 100) { listOf(0xC0, 0, 0xF0, 0xFF, ff, ff, ff, ff) },
        Cast(0x18F00010, 100) { listOf(0xF0, 125, 125, 125, ff, ff, ff, ff) },
        Cast(0x18FEF100, 100) { listOf(0xF7) + le((kmh * 256).toInt()) + listOf(0x00, ff, ff, ff, ff) },
        Cast(0x18FEEE00, 1000) { listOf(82 + 40, 38 + 40) + t(88.0) + listOf(ff, ff, ff, ff) },
        Cast(0x18FEEF00, 500) { listOf(0x82, ff, 200, 62 + rnd.nextInt(2), ff, ff, ff, 240) },
        Cast(0x18FEDB00, 100) { listOf(ff, ff) + le((38 + (demoPedal * 0.9).toInt()) * 256 + rnd.nextInt(-90, 90)) + listOf(ff, ff, ff, ff) },
        Cast(0x18FEF600, 500) { listOf(ff, 4 + boost / 2, 41 + 40, ff, 30) + t(212.0) + listOf(ff) },
        Cast(0x18F00A00, 50) { le(900 + (demoPedal * 30).toInt()) + le(5330 + (demoPedal * 190).toInt() + rnd.nextInt(-60, 60)) + listOf(ff, ff, ff, ff) },
        Cast(0x18FEF500, 1000) { listOf(202) + listOf(ff, ff) + t(6.0) + listOf(ff, ff, ff) },
        Cast(0x18FEF700, 1000) { listOf(ff, ff) + le((28.1 / 0.05).toInt()) + le((27.6 / 0.05).toInt()) + listOf(ff, ff) },
        Cast(0x18FEF200, 100) { le((3.1 / 0.05).toInt()) + listOf(0, 0, ff, ff, ff, ff) },
        Cast(0x18FEFC17, 1000) { listOf(ff, (62 / 0.4).toInt(), ff, ff, ff, ff, ff, ff) },
        Cast(0x18FEAE30, 1000) { listOf(860 / 8, 780 / 8, (if (kmh > 15) 440 else 850) / 8, 845 / 8, ff, ff, ff, ff) },
        Cast(0x18FEF803, 1000) { listOf(ff, ff, ff, 480 / 16) + t(74.0) + listOf(ff, ff) },
        Cast(0x18FE563D, 1000) { listOf((34 / 0.4).toInt(), 11 + 40, ff, ff, ff, ff, ff, ff) },
        Cast(0x18F00E51, 50) { le(((480 + rnd.nextInt(-8, 9)) + 200) * 20) + listOf(ff, ff, ff, ff, ff, ff) },
        Cast(0x18F00F52, 50) { le(((455 + rnd.nextInt(-8, 9)) + 200) * 20) + listOf(ff, ff, ff, ff, ff, ff) },
        Cast(0x18FDB23D, 500) { listOf(ff, ff, ff, ff) + le((4.2 / 0.1).toInt()) + listOf(ff, ff) },
        Cast(0x18FDB43D, 500) { t(236.0) + t(228.0) + listOf(ff, ff, ff, ff) },
        Cast(0x18FDB33D, 500) { t(220.0) + t(219.0) + listOf(ff, ff, ff, ff) },
        Cast(0x18FD7B3D, 1000) { listOf(68, 22) + le(41 * 3600 and 0xFFFF) + le(41 * 3600 shr 16) + listOf(ff, ff) },
        Cast(0x18FD7C3D, 1000) { listOf(0xF8, 0xF3, ff, ff, ff, ff, ff, ff) },
        // 고장코드(DM1)는 고장이 없어도 1초마다 보내요
        Cast(0x18FECA03, 1000) { listOf(0x00, 0xFF, 0, 0, 0, 0, 0xFF, 0xFF) },
        Cast(0x18FECA17, 1000) { listOf(0x00, 0xFF, 0, 0, 0, 0, 0xFF, 0xFF) },
        Cast(0x18FECA0B, 1000) { if (on(0x0B)) listOf(0x04, 0xFF) + dtc(1087, 18, 4) + listOf(0xFF, 0xFF) else listOf(0x00, 0xFF, 0, 0, 0, 0, 0xFF, 0xFF) },
    )
    /** 고장코드 4바이트: SPN 19비트 + FMI 5비트 + 횟수 */
    private fun dtc(spn: Int, fmi: Int, count: Int) = listOf(spn and 0xFF, (spn shr 8) and 0xFF, ((spn shr 11) and 0xE0) or fmi, count)
    private val engineDm1 get() = if (on(0)) listOf(0x44, 0xFF) + dtc(3226, 10, 3) + dtc(3251, 16, 1) + dtc(1761, 17, 6) else listOf(0x00, 0xFF, 0, 0, 0, 0, 0xFF, 0xFF)
    private val engineDm2 get() = if (stored) listOf(0x00, 0xFF) + dtc(110, 0, 2) + dtc(157, 18, 1) else listOf(0x00, 0xFF, 0, 0, 0, 0, 0xFF, 0xFF)
    private val timed = java.util.PriorityQueue<Pair<Long, Pair<Long, List<Int>>>>(compareBy { it.first })
    private var nextEngineDm1 = 0L

    /** 여러 패킷(BAM): 알림 하나 + 7바이트씩, 60ms 간격 */
    private fun bam(pgn: Int, sa: Int, d: List<Int>): List<Pair<Long, List<Int>>> {
        val n = (d.size + 6) / 7
        return listOf((0x1CECFF00L or sa.toLong()) to listOf(0x20) + le(d.size) + listOf(n, 0xFF, pgn and 0xFF, (pgn shr 8) and 0xFF, pgn shr 16)) +
            (0 until n).map { i -> (0x1CEBFF00L or sa.toLong()) to listOf(i + 1) + d.drop(i * 7).take(7).let { it + List(7 - it.size) { 0xFF } } }
    }
    private fun dueFrames(now: Long): List<Pair<Long, List<Int>>> {
        if (!broadcasts || !ignition) return emptyList()
        val r = mutableListOf<Pair<Long, List<Int>>>()
        if (nextEngineDm1 == 0L) { nextEngineDm1 = now + 300; casts.forEach { it.next = now + rnd.nextInt(it.every) } }
        if (now >= nextEngineDm1) { val d = engineDm1; if (d.size > 8) bam(0xFECA, 0, d).forEachIndexed { i, f -> timed += (now + i * 60L) to f } else timed += now to (0x18FECA00L to d); nextEngineDm1 = now + 1000 }
        while (timed.isNotEmpty() && timed.peek().first <= now) r += timed.poll().second
        casts.forEach { c -> if (now >= c.next) { r += c.id to c.data(); c.next = maxOf(c.next + c.every, now) } }
        return r
    }

    // ── 묻고 답하기 ───────────────────────────────────────────────
    private fun word(v: Int) = listOf(v shr 8, v and 0xFF)
    private fun pid(p: Int): List<Int>? = when (p) {
        0x01 -> listOf(if (on(0)) 0x81 else 0x00, 0x0F, 0x6B, 0x00); 0x04 -> listOf(load * 255 / 100 + 2); 0x05 -> listOf(82 + 40); 0x0B -> listOf(103 + boost + rnd.nextInt(-1, 2)); 0x0C -> word(rpm * 4); 0x0D -> listOf(kmh.toInt())
        0x0F -> listOf(41 + 40); 0x10 -> word(7_400 + (pedal * 260).toInt() + rnd.nextInt(-80, 80)); 0x1F -> word(((System.currentTimeMillis() - born) / 1000).toInt() + 300); 0x21 -> word(312); 0x23 -> word(3800 + (pedal * 90).toInt() + rnd.nextInt(-20, 20)); 0x2F -> listOf(158); 0x33 -> listOf(101)
        0x42 -> word(27_600 + rnd.nextInt(-60, 60)); 0x46 -> listOf(6 + 40); 0x49 -> listOf((demoPedal * 2.5).toInt()); 0x51 -> listOf(4); 0x5C -> listOf(88 + 40); 0x5E -> word(62)
        else -> null
    }
    private val pids = setOf(0x01, 0x04, 0x05, 0x0B, 0x0C, 0x0D, 0x0F, 0x10, 0x1F, 0x20, 0x21, 0x23, 0x2F, 0x33, 0x40, 0x42, 0x46, 0x49, 0x51, 0x5C, 0x5E)
    private fun bitmap(base: Int): List<Int> { val b = IntArray(4); for (i in 1..32) if (base + i in pids) b[(i - 1) / 8] = b[(i - 1) / 8] or (1 shl (7 - (i - 1) % 8)); return b.toList() }
    private fun value(p: Int) = if (p % 0x20 == 0) bitmap(p) else pid(p)

    /** 표준 OBD(J1979) — 11비트 차와 K라인 차의 엔진 */
    private fun obd(r: List<Int>, count: Boolean): List<Int>? = when (r[0]) {
        0x01 -> r.drop(1).mapNotNull { q -> value(q)?.let { listOf(q) + it } }.takeIf { it.isNotEmpty() }?.let { listOf(0x41) + it.flatten() }
        0x03 -> listOf(0x43) + (if (count) listOf(if (on(0)) 1 else 0) else emptyList()) + (if (on(0)) listOf(0x24, 0x63) else if (count) emptyList() else listOf(0, 0, 0, 0, 0, 0))
        0x07 -> listOf(0x47) + if (count) listOf(0) else listOf(0, 0, 0, 0, 0, 0)
        0x04 -> { clearRequests++; faults -= 0; stored = false; listOf(0x44) }
        0x09 -> if (r.getOrNull(1) == 0x02 && count) listOf(0x49, 0x02, 0x01) + vin.map { it.code } else null
        else -> null
    }

    /** 제어기 진단(UDS). addr 은 J1939 식 주소 */
    private fun uds(addr: Int, r: List<Int>, functional: Boolean): List<Int>? {
        val sid = r[0]; fun no(n: Int) = if (functional && n in listOf(0x11, 0x12, 0x31)) null else listOf(0x7F, sid, n)
        return when (sid) {
            0x3E -> if (functional && addr != 0) null else listOf(0x7E, 0x00)       // 단체 요청에는 엔진만 답해요
            0x22 -> {
                val parts = r.drop(1).chunked(2).filter { it.size == 2 }.mapNotNull { (h, l) -> when {
                    h == 0xF4 && addr == 0 -> value(l)?.let { listOf(h, l) + it }
                    h == 0xF8 && l == 0x02 && addr == 0 || h == 0xF1 && l == 0x90 && addr in setOf(0, 0x17) -> listOf(h, l) + vin.map { it.code }
                    h == 0xF8 && l == 0x04 && addr == 0 -> listOf(h, l) + "D6CG-EU6D-0421".padEnd(16, '\u0000').map { it.code }
                    h == 0xF1 && l == 0x97 -> listOf(h, l) + when (addr) { 0 -> "EMS"; 3 -> "TCU"; 0x0B -> "EBS"; else -> "IPC" }.map { it.code }
                    else -> null } }
                if (parts.isEmpty()) no(0x31) else listOf(0x62) + parts.flatten()
            }
            0x19 -> when (r.getOrNull(1)) {
                0x01 -> if (addr == 0) no(0x12) else listOf(0x59, 0x01, 0xFF, if (addr == 0x0B) 0x02 else 0x01, 0x00, 0x01)
                // 엔진은 배출가스 코드를 WWH-OBD(42)로만 줘요
                0x02 -> when (addr) { 0 -> no(0x12); 0x03 -> listOf(0x59, 0x02, 0xFF) + if (on(3)) listOf(0x07, 0x15, 0x2F, 0x08) else emptyList()
                    0x0B -> listOf(0x59, 0x02, 0xFF) + if (on(0x0B)) dtc(1087, 18, 0x09) else emptyList(); else -> listOf(0x59, 0x02, 0xFF) }
                0x42 -> if (addr != 0) no(0x12) else {
                    val all = if (on(0)) listOf(listOf(0x02) + dtc(3226, 10, 0x0F), listOf(0x04) + dtc(3251, 16, 0x0F), listOf(0x04) + dtc(1761, 17, 0x04)) else emptyList()
                    listOf(0x59, 0x42, 0x33, 0x0F, 0xFF, 0x02) + all.filter { it[4] and (r.getOrNull(3) ?: 0xFF) != 0 }.flatten()
                }
                0x55 -> if (addr != 0) no(0x12) else listOf(0x59, 0x55, 0x33, 0x0F, 0x02)
                else -> no(0x12)
            }
            0x14 -> { clearRequests++; if (r.size == 4) { faults -= addr; if (addr == 0) stored = false; listOf(0x54) } else no(0x13) }
            0x10 -> listOf(0x50, r.getOrElse(1) { 1 }, 0x00, 0x32, 0x01, 0xF4)
            else -> no(0x11)
        }
    }

    private fun kwp(addr: Int, r: List<Int>): List<Int>? = when (r[0]) {
        0x3E -> listOf(0x7E); 0x10 -> listOf(0x50, r.getOrElse(1) { 0x81 })
        0x18 -> if (addr == 0x28) listOf(0x58, 0x01, 0x50, 0x35, 0x60) else if (r.getOrNull(1) != 0x00) listOf(0x7F, 0x18, 0x12)
            else if (on(0)) listOf(0x58, 24) + (0 until 24).flatMap { i -> listOf(0x01 + i / 10, 0x02 + i, if (i == 0) 0xE0 else 0x20) } else listOf(0x58, 0x00)
        0x1A -> if (r.getOrNull(1) == 0x90 && addr != 0x28) listOf(0x5A, 0x90) + vin.map { it.code } else listOf(0x7F, 0x1A, 0x12)
        0x14 -> { clearRequests++; if (addr == 0x10) faults -= 0; listOf(0x54, 0xFF, 0x00) }
        else -> listOf(0x7F, r[0], 0x11)
    }
    private val klineUnits get() = if (kind == Kind.KLINE || kind == Kind.BROADCAST_KLINE) setOf(0x10, 0x28) else emptySet()

    // ── 어댑터 ───────────────────────────────────────────────────
    @Volatile private var monitoring = false; private var monPgn: Int? = null; private var monLines = 0
    @Synchronized override fun write(data: ByteArray) {
        if (monitoring) { monitoring = false; out.write("\rSTOPPED\r\r>".toByteArray(Charsets.US_ASCII)); return }
        inBuf.append(String(data, Charsets.US_ASCII))
        while (true) {
            val i = inBuf.indexOf("\r"); if (i < 0) break
            val cmd = inBuf.substring(0, i).trim(); inBuf.delete(0, i + 1)
            if (latencyMs > 0) Thread.sleep(latencyMs)
            respond(cmd)
        }
    }
    @Synchronized override fun read(buffer: ByteArray, timeoutMs: Long): Int {
        if (monitoring) {
            if (can && kbps == busKbps) for ((id, d) in dueFrames(System.currentTimeMillis())) {
                if (!passes(id, monitor = true) || proto in "68") continue
                if (monPgn != null && pgnOf(id).let { it != monPgn && !(monPgn == 0xFECA && it == 0xEB00) }) continue
                out.write((show(id, d) + (if (caf && proto in "6789") " <DATA ERROR" else "") + "\r").toByteArray(Charsets.US_ASCII))
                if (++monLines >= adapter.bufferLines) { monitoring = false; out.write("BUFFER FULL\r\r>".toByteArray(Charsets.US_ASCII)); break }
            }
            if (out.size() == 0) Thread.sleep(minOf(timeoutMs, 5))
        }
        val bytes = out.toByteArray(); if (bytes.isEmpty()) return 0
        val n = minOf(buffer.size, bytes.size); System.arraycopy(bytes, 0, buffer, 0, n); out.reset(); out.write(bytes, n, bytes.size - n); return n
    }
    override fun close() {}

    private fun pgnOf(id: Long): Int { val pf = (id shr 16).toInt() and 0xFF; val dp = (id shr 24).toInt() and 3; return (dp shl 16) or (pf shl 8) or if (pf < 240) 0 else (id shr 8).toInt() and 0xFF }
    private fun passes(id: Long, monitor: Boolean = false): Boolean = cra?.let { it == id } ?: filter?.let { f -> mask?.let { m -> (id and m) == (f and m) } } ?: (monitor || (id and 0x1FFFFF00L) == 0x18DAF100L || id in 0x7E8L..0x7EFL)
    private fun hex(d: List<Int>) = d.joinToString(if (spaces) " " else "") { "%02X".format(it) }
    private fun show(id: Long, d: List<Int>): String {
        val sep = if (spaces) " " else ""
        if (!headers) return hex(d)
        if (id < 0x800) return "%03X".format(id) + sep + hex(d)
        if (proto in "AB" && !rawId) return "${(id shr 26) and 7}" + sep + "%05X".format((id shr 8) and 0x3FFFF) + sep + "%02X".format(id and 0xFF) + sep + hex(d)
        return "%08X".format(id).let { if (spaces) it.chunked(2).joinToString(" ") else it } + sep + hex(d)
    }
    private fun emit(lines: List<String>, cmd: String) { out.write(((if (echo) cmd + "\r" else "") + lines.joinToString("") { it + "\r" } + "\r>").toByteArray(Charsets.US_ASCII)) }

    private fun respond(cmd: String) {
        val c = cmd.uppercase().replace(" ", "")
        if (c == "ATMA" || c == "ATDM1" || c.startsWith("ATMP")) {
            if (c != "ATMA" && proto !in "AB") { emit(listOf("?"), cmd); return }
            if (proto !in "6789AB") { emit(listOf("NO DATA"), cmd); return }
            if (echo) out.write((cmd + "\r").toByteArray(Charsets.US_ASCII))
            monPgn = if (c == "ATDM1") 0xFECA else c.removePrefix("ATMP").takeIf { c.startsWith("ATMP") }?.toInt(16); monLines = 0; monitoring = true; return
        }
        if (c.startsWith("AT")) { emit(listOf(at(c.substring(2))), cmd); return }
        if (c.isEmpty() || c.length % 2 != 0 || !c.all { it.isDigit() || it in 'A'..'F' }) { emit(listOf("?"), cmd); return }
        val r = c.chunked(2).map { it.toInt(16) }
        emit(when (proto) { in "6789" -> if (caf) ask(r) else sendRaw(r); 'A', 'B' -> native(c); in "345" -> kline(r); else -> autoSearch(r) }, cmd)
    }

    private fun autoSearch(r: List<Int>): List<String> { for (p in "6789") { proto = p; val a = ask(r); if (a.none { it == "NO DATA" || it == "CAN ERROR" }) return a }; proto = '0'; return listOf("UNABLE TO CONNECT") }

    private fun ask(r: List<Int>): List<String> {
        if (!can || !ignition) return listOf("NO DATA")
        if (kbps != busKbps) { wrongSpeedSends++; return listOf("CAN ERROR") }
        val x29 = proto in "79"
        val replies = mutableListOf<Triple<Long, Long, List<Int>>>()    // (보낸 곳 ID, 흐름 제어를 받을 ID, 데이터)
        if (x29) {
            if (kind == Kind.EURO6) for (a in listOf(0x00, 0x03, 0x0B, 0x17)) {
                val functional = cp == 0x18 && sh == "DB33F1"
                if (functional || cp == 0x18 && sh == "DA%02XF1".format(a)) uds(a, r, functional)?.let { replies += Triple(0x18DAF100L or a.toLong(), 0x18DA00F1L or (a.toLong() shl 8), it) }
            }
            else if (kind == Kind.ISO29) for ((a, sa) in listOf(0x10 to 0x00, 0x18 to 0x03, 0x28 to 0x0B)) {
                val functional = cp == 0x18 && sh == "DB33F1"
                val say = if (!functional && !(cp == 0x18 && sh == "DA%02XF1".format(a))) null else if (r[0] < 0x10) (if (sa == 0) obd(r, true) else null)
                    else if (r[0] == 0x19 && sa == 0) (if (r.getOrNull(1) == 0x02) listOf(0x59, 0x02, 0xFF) + (if (on(0)) listOf(0x24, 0x63, 0x00, 0x09) else emptyList()) else listOf(0x7F, 0x19, 0x12)) else uds(sa, r, functional)
                say?.let { replies += Triple(0x18DAF100L or a.toLong(), 0x18DA00F1L or (a.toLong() shl 8), it) }
            }
        } else if (kind == Kind.CAN11) {
            if (sh == "7DF" || sh == "7E0") (if (r[0] < 0x10) obd(r, true) else uds(0x03, r, sh == "7DF"))?.let { replies += Triple(0x7E8L, 0x7E0L, it) }
        }
        val out = replies.filter { passes(it.first) }.flatMap { (id, fc, d) -> isoTp(d).let { f -> if (f.size > 1 && fcMode == 1 && fcHeader.toLongOrNull(16) != fc) f.take(1) else f }.map { show(id, it) } }
        return out.ifEmpty { listOf("NO DATA") }
    }
    private fun isoTp(d: List<Int>): List<List<Int>> = if (d.size <= 7) listOf(listOf(d.size) + d + List(7 - d.size) { 0xAA })
        else listOf(listOf(0x10 or (d.size shr 8), d.size and 0xFF) + d.take(6)) + d.drop(6).chunked(7).mapIndexed { i, x -> listOf(0x20 or ((i + 1) and 0x0F)) + x + List(7 - x.size) { 0xAA } }

    /** J1939 요청에 대한 답(한 패킷 또는 여러 패킷). 진단 제어기가 방송하는 차만 */
    private fun j1939(pgn: Int, to: Int): List<Pair<Int, List<Int>>> = if (!broadcasts || !ignition) emptyList() else when (pgn) {
        0xFECA -> listOf(0 to engineDm1); 0xFECB -> listOf(0 to engineDm2, 0x0B to listOf(0x00, 0xFF, 0, 0, 0, 0, 0xFF, 0xFF))
        0xFEEC -> listOf(0 to (vin + "*").map { it.code }); 0xFEEB -> listOf(0 to "HYUNDAI*D6CG*G6CGLA12345*ECU*".map { it.code }, 0x03 to "ZF*TRAXON*12TX2620*".map { it.code })
        0xFEE5 -> listOf(0 to le((11_240.5 / 0.05).toInt() and 0xFFFF) + le((11_240.5 / 0.05).toInt() shr 16) + listOf(ff, ff, ff, ff)); 0xFEC1 -> listOf(0x17 to le(118_640_000 and 0xFFFF) + le(118_640_000 shr 16) + listOf(ff, ff, ff, ff))
        0xFED3 -> { clearRequests++; if (to == 0xFF) faults.clear() else faults -= to; emptyList() }; 0xFECC -> { if (to == 0xFF || to == 0) stored = false; emptyList() }
        else -> emptyList()
    }.filter { to == 0xFF || it.first == to }
    private fun sendRaw(r: List<Int>): List<String> {
        if (!can) return listOf("NO DATA")
        if (kbps != busKbps) { wrongSpeedSends++; return listOf("CAN ERROR") }
        if (!Regex("EA[0-9A-F]{2}F9").matches(sh) || r.size < 3) return listOf("NO DATA")
        val pgn = r[0] or (r[1] shl 8) or (r[2] shl 16)
        val fr = j1939(pgn, sh.substring(2, 4).toInt(16)).flatMap { (sa, d) -> if (d.size > 8) bam(pgn, sa, d) else listOf((0x18000000L or (pgn.toLong() shl 8) or sa.toLong()) to d) }
        return fr.filter { passes(it.first, monitor = true) }.map { show(it.first, it.second) }.ifEmpty { listOf("NO DATA") }
    }
    private fun native(c: String): List<String> {
        if (kbps != busKbps || c.length != 6) return listOf("NO DATA")
        val pgn = c.toInt(16)
        return j1939(pgn, sh.takeIf { Regex("EA[0-9A-F]{2}F9").matches(it) }?.substring(2, 4)?.toInt(16) ?: 0xFF).flatMap { (sa, d) -> if (d.size <= 8) listOf(show(0x18000000L or (pgn.toLong() shl 8) or sa.toLong(), d))
            else listOf("%03X".format(d.size)) + d.chunked(7).mapIndexed { i, x -> show(0x1CEBF900L or sa.toLong(), listOf(i + 1) + x + List(7 - x.size) { 0xFF }) } }.ifEmpty { listOf("NO DATA") }
    }
    private fun kline(r: List<Int>): List<String> {
        val functional = sh in setOf("DB33F1", "C033F1", "C233F1", "7DF"); val target = if (functional) 0x33 else sh.substring(2, 4).toInt(16)
        val pre = mutableListOf<String>()
        val answers = if (proto != '5' || !ignition) emptySet() else klineUnits
        if (klineOpen != target) {
            if (if (functional) kind != Kind.KLINE || answers.isEmpty() else target !in answers) return listOf("BUS INIT: ...ERROR")
            klineOpen = target; pre += "BUS INIT: ...OK"
        }
        val d = (if (functional) obd(r, false)?.let { 0x10 to it } else kwp(target, r)?.let { target to it }) ?: return pre + "NO DATA"
        // CAN 이 아닌 길은 한 줄에 PID 하나씩만 답해요
        if (d.second.size > 7 && !allowLong) return pre + "NO DATA"
        val head = if (d.second.size < 64) listOf(0x80 or d.second.size, 0xF1, d.first) else listOf(0x80, 0xF1, d.first, d.second.size)
        val all = head + d.second; return pre + hex(all + (all.sum() and 0xFF))
    }

    private fun at(a: String): String {
        when {
            a == "Z" -> { echo = true; spaces = true; headers = false; proto = '0'; caf = true; cp = 0x18; sh = "DB33F1"; fcMode = 0; cra = null; filter = null; mask = null; allowLong = false; rawId = false; klineOpen = null; return "\r\r" + adapter.version }
            a == "I" -> return adapter.version; a == "E0" -> echo = false; a == "E1" -> echo = true; a == "S0" -> spaces = false; a == "S1" -> spaces = true; a == "H0" -> headers = false; a == "H1" -> headers = true
            a == "RV" -> return "%.1fV".format(adapter.volt ?: volts())
            a == "DPN" -> return proto.toString()
            a == "SP0" || a == "SP00" -> { proto = '0'; klineOpen = null }
            a.startsWith("SP") || a.startsWith("TP") -> { val p = a.last(); if (p == 'A' && !adapter.j1939 || p == 'B' && (!adapter.j1939 || !adapter.pb)) return "?"; proto = p; klineOpen = null; sh = if (p in "68") "7DF" else "DB33F1" }
            a.startsWith("PB") -> { if (!adapter.pb) return "?"; pbSpeed = 500 / a.takeLast(2).toInt(16) }
            a == "PC" -> klineOpen = null
            a.startsWith("CP") -> cp = a.substring(2).toInt(16)
            a.startsWith("SH") -> { val h = a.substring(2); if (h.length == 8) { if (!adapter.header8) return "?"; cp = h.substring(0, 2).toInt(16); sh = h.substring(2) } else sh = h }
            a == "CAF0" -> { if (!adapter.raw) return "?"; caf = false }; a == "CAF1" -> caf = true
            a == "CRA" -> { if (!adapter.craReset) return "?"; cra = null; filter = null; mask = null }
            a == "AR" -> { cra = null; filter = null; mask = null }
            a.startsWith("CRA") -> { cra = a.substring(3).toLong(16); filter = null; mask = null }
            a.startsWith("CF") && !a.startsWith("CFC") -> { if (!adapter.mask) return "?"; filter = a.substring(2).toLong(16); cra = null }
            a.startsWith("CM") -> { if (!adapter.mask) return "?"; mask = a.substring(2).toLong(16); cra = null }
            a.startsWith("FCSH") -> fcHeader = a.substring(4); a.startsWith("FCSM") -> fcMode = a.last() - '0'
            a == "AL" -> allowLong = true; a == "NL" -> allowLong = false; a == "V1" -> varDlc = true; a == "V0" -> varDlc = false
            a == "JHF0" -> { if (!adapter.jhf) return "?"; rawId = true }; a == "JHF1" -> rawId = false
        }
        return "OK"
    }
}
