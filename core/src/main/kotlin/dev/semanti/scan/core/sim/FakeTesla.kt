package dev.semanti.scan.core.sim

import dev.semanti.scan.core.elm.ElmTransport
import dev.semanti.scan.core.tesla.TeslaCan
import java.io.ByteArrayOutputStream
import kotlin.math.sin
import kotlin.random.Random

/**
 * 가상 테슬라 + 가상 진단기(어댑터 케이블로 꽂은 모양). 실차 없이 듣기·풀이·판정을 시험하고 데모로 보여 줘요.
 * 차는 묻지 않아도 정해진 간격으로 말하고, 표준 OBD 물음에는 답하지 않아요(실차와 같아요).
 * @param stn 여러 번호를 한꺼번에 듣는 STN 칩 진단기인지
 */
class FakeTesla(val kind: Kind = Kind.Y2021, private val stn: Boolean = false, latencyMs: Long = 0, /** 빈 버퍼에 담을 수 있는 줄 수. 넘치면 BUFFER FULL */ private val bufferLines: Int = 160, /** 검사에서 차를 몇 배로 빨리 말하게 할지 */ private val pace: Int = 1, /** 섀시 통신선까지 이어진 드문 케이블. 보통은 차량 통신선만 들려요 */ private val chassis: Boolean = false) : ElmTransport, DemoCar {
    enum class Kind(val label: String, val body: TeslaCan.Body, val cells: Int, val vin: String) {
        Y2021("모델 Y 롱레인지 2021", TeslaCan.Body.M3, 96, "LRWYGCEK5MC123456"),
        M3LFP("모델 3 스탠다드 2022(인산철)", TeslaCan.Body.M3, 106, "LRW3F7EK6NC123456"),
        M3OLD("모델 3 2019(옛 소프트웨어)", TeslaCan.Body.M3, 96, "5YJ3E1EA5KF123456"),
        S2016("모델 S 85D 2016", TeslaCan.Body.SX, 96, "5YJSA7E28GF123456"),
    }
    /** 고장 상황. 데모는 약한 셀과 공기압, 나머지는 검사에서 켜요 */
    @Volatile var faults: Set<String> = setOf("cell", "tire", "lv")
    @Volatile override var latencyMs = latencyMs
    @Volatile override var demoPedal = 0.0
    override fun demoCrank() {}
    @Volatile override var demoEngine = DemoCar.Engine.RUN
    @Volatile override var demoDrive = false
    /** 끄면 차가 잠들어 통신선이 조용해져요 */
    @Volatile override var ignition = true
    override val name = "데모 테슬라 (가상 진단기)"
    /** 차에 실제로 보낸 물음의 수. 듣기만 해야 하니 늘 0 이어야 해요 */
    var sent = 0; private set

    private val out = ByteArrayOutputStream(); private val inBuf = StringBuilder(); private val rnd = Random(7)
    private var echo = true; private var spaces = true; private var headers = false; private var proto = '0'; private var cra: Int? = null; private val pass = LinkedHashSet<Int>()
    private val born = System.currentTimeMillis(); private val t get() = (System.currentTimeMillis() - born) / 1000.0
    private val lfp get() = kind == Kind.M3LFP

    // ── 차가 하는 말 ─────────────────────────────────────────────
    private class Bits(val n: Int) { val d = ByteArray(n); fun put(start: Int, len: Int, v: Long): Bits { for (i in 0 until len) if ((v ushr i) and 1L == 1L) { val b = start + i; if (b < n * 8) d[b / 8] = (d[b / 8].toInt() or (1 shl (b % 8))).toByte() }; return this }
        fun put(start: Int, len: Int, v: Double) = put(start, len, Math.round(v)) }
    private class Say(val id: Int, val every: Int, val data: () -> ByteArray?) { var next = 0L }
    private val soc = 62.0; private val amps get() = if (demoDrive) 60 + 55 * sin(t / 3) else if ("charge" in faults) -48.0 else 1.6 + 0.4 * sin(t)
    private val volt get() = cell(0).let { (0 until kind.cells).sumOf { i -> cell(i) } }
    private fun cell(i: Int): Double = (if (lfp) 3.298 else 3.842) + 0.002 * sin(i * 1.7) - (if ("cell" in faults && i == 40) 0.058 else 0.0) - amps * 0.0002
    private val pages = HashMap<Int, Int>()
    private fun turn(id: Int, n: Int) = pages.merge(id, 1) { a, _ -> (a + 1) % n }!! % n
    private val newFull = if (lfp) 60.5 else 82.1; private val nowFull = if (lfp) 57.8 else 72.4
    private fun alert(id: Int, n: Int, vararg on: Int): Say = Say(id, 200) { val p = turn(id, n); Bits(8).put(0, 4, p.toLong()).also { b -> on.filter { (it - 1) / 60 == p }.forEach { b.put(4 + (it - 1) % 60, 1, 1L) } }.d }
    private fun flat(id: Int, vararg bits: Int) = Say(id, 500) { Bits(8).also { b -> bits.forEach { b.put(it - 1, 1, 1L) } }.d }

    private val m3: List<Say> = listOf(
        Say(0x132, 10) { Bits(8).put(0, 16, volt / 0.01).put(16, 16, -amps / 0.1).put(32, 16, 0L).put(48, 12, if (amps < -1) 95L else 4095L).d },
        Say(0x292, 100) { Bits(8).put(0, 10, soc * 10 - 4).put(10, 10, soc * 10).put(20, 10, soc * 10 + 5).put(30, 10, soc * 10 + 1).put(40, 10, if (kind == Kind.M3OLD) newFull * 10 else 1023.0).put(50, 8, 120L).d },
        Say(0x392, 1000) { if (kind == Kind.M3OLD) null else { val p = turn(0x392, 2); if (p == 0) Bits(8).put(0, 8, 0L).put(8, 5, 3L).d else Bits(8).put(0, 8, 1L).put(8, 3, 1L).put(16, 8, 178L).put(24, 10, 250L).put(40, 10, newFull * 10).d } },
        Say(0x352, 1000) { if (kind == Kind.M3OLD) Bits(8).put(0, 11, nowFull * 10).put(11, 11, nowFull * soc / 10).put(22, 11, nowFull * soc / 10 - 6).put(33, 11, nowFull * soc / 10 + 1).put(44, 11, 260L).put(55, 8, 35L).d
            else if (turn(0x352, 2) == 0) Bits(8).put(0, 2, 0L).put(16, 16, nowFull / .02).put(32, 16, nowFull * soc / 100 / .02).put(48, 16, nowFull * soc / 100 / .02 + 6).d else Bits(8).put(0, 2, 1L).put(16, 16, 3.3 / .01).put(32, 16, nowFull * soc / 100 / .02 - 30).put(48, 16, 1300L).d },
        Say(0x332, 100) { if (turn(0x332, 2) == 0) Bits(6).put(0, 2, 0L).put(16, 8, (24.5 + 40) * 2).put(24, 8, (22.0 + 40) * 2).d else { val x = (0 until kind.cells).map { cell(it) }; val hi = x.indices.maxBy { x[it] }; val lo = x.indices.minBy { x[it] }; Bits(6).put(0, 2, 1L).put(2, 12, x[hi] / .002).put(16, 12, x[lo] / .002).put(32, 7, hi.toLong()).put(40, 7, lo.toLong()).d } },
        Say(0x401, 25) { val n = (kind.cells + 2) / 3; val p = turn(0x401, n); val left = kind.cells - p * 3; val k = minOf(3, left); Bits(8).put(0, 8, p.toLong()).put(8, 8, listOf(0, 2, 0x0A, 0x2A)[k].toLong()).also { b -> for (i in 0 until k) b.put(16 + 16 * i, 16, cell(p * 3 + i) / .0001) }.d },
        Say(0x212, 100) { Bits(8).put(8, 3, if ("weld" in faults) 5L else 4L).put(11, 3, 0L).put(16, 3, 3L).put(19, 10, if ("iso" in faults) 16L else 246L).put(32, 4, if ("weld" in faults) 6L else 1L).d },
        Say(0x20A, 100) { Bits(6).put(0, 3, 4L).put(3, 3, 4L).put(8, 4, if ("weld" in faults) 7L else 5L).put(40, 4, if ("hvil" in faults) 4L else 1L).d },
        Say(0x252, 100) { Bits(8).put(0, 16, 78.0 / .01).put(16, 16, 260 / .013).d },
        Say(0x2D2, 100) { Bits(8).put(0, 16, 240 / .01).put(16, 16, 403.2 / .01).put(32, 14, 320 / .1).put(48, 14, 900 / .128).d },
        Say(0x3D2, 1000) { Bits(8).put(0, 32, 18_420.0 / .001).put(32, 32, 19_260.0 / .001).d },
        Say(0x3F2, 1000) { when (turn(0x3F2, 4)) { 0 -> Bits(8).put(0, 4, 0L).put(8, 32, 9_120.0 / .001); 1 -> Bits(8).put(0, 4, 1L).put(8, 32, 5_030.0 / .001); 2 -> Bits(8).put(0, 4, 2L).put(8, 32, 5_110.0 / .001); else -> Bits(8).put(0, 4, 3L).put(8, 32, 16_900.0 / .001) }.d },
        Say(0x2B4, 100) { if (kind == Kind.M3OLD) Bits(5).put(0, 10, 13.7 / .0390625).put(10, 12, volt / .146484).put(24, 12, 18.0 / .1).d else Bits(6).put(0, 13, 13.7 / .01).put(16, 14, volt / .1).put(32, 13, 18.0 / .1).d },
        Say(0x224, 100) { Bits(8).put(6, 4, if ("dcdc" in faults) 6L else 4L).put(15, 1, if ("dcdc" in faults) 1L else 0L).put(16, 12, 18.0 / .1).d },
        Say(0x261, 200) { when (turn(0x261, 3)) { 0 -> Bits(8).put(0, 2, 0L).put(16, 16, 0L); 1 -> Bits(8).put(0, 2, 1L).put(16, 16, -4.2 / .005).put(32, 12, (if ("lv" in faults) 12.4 else 13.6) / .00544368); else -> Bits(8).put(0, 2, 2L).put(16, 16, 21.5 / .01).put(32, 10, (13.8 - 9) / .01) }.d },
        Say(0x321, 200) { Bits(8).put(0, 10, (24.0 + 40) / .125).put(10, 11, (31.5 + 40) / .125).put(21, 1, if ("coolant" in faults) 0L else 1L).put(22, 2, 2L).put(24, 8, (18.5 + 40) * 2).put(32, 2, 2L).d },
        Say(0x241, 100) { Bits(7).put(0, 9, (if ("pump" in faults) 1.1 else 7.8) / .1).put(9, 9, 8.0 / .1).put(22, 9, 6.1 / .1).put(31, 9, 6.0 / .1).d },
        Say(0x2A4, 200) { if (kind == Kind.M3OLD) null else Bits(7).also { b -> listOf(38.0, 37.0, 36.5, 41.0, 35.0).forEachIndexed { i, c -> b.put(i * 11, 11, (c - 40) / .1) } }.d },
        Say(0x2A8, 200) { Bits(8).put(0, 11, 210L).put(21, 11, 64L).put(56, 4, 1L).put(63, 1, 1L).d },
        Say(0x315, 100) { if (kind == Kind.M3OLD) Bits(8).put(0, 8, 73L).put(8, 8, 74L).put(16, 8, 92L).put(24, 8, 70L).put(32, 8, 69L).put(40, 8, 60L).put(48, 8, 70L).d
            else if (turn(0x315, 2) == 0) Bits(8).put(0, 8, 74L).put(8, 8, 74L).put(16, 8, 92L).put(24, 8, 70L).put(32, 8, 69L).put(40, 8, 60L).put(48, 8, 70L).d else Bits(8).put(0, 8, 1L).put(8, 32, 0x7F3A11C5L).d },
        Say(0x376, 100) { Bits(8).put(0, 8, 70L).put(8, 8, 71L).put(16, 8, 80L).put(24, 8, 70L).put(32, 8, 66L).put(40, 8, 50L).put(48, 8, 55L).d },
        Say(0x264, 200) { if ("charge" in faults) Bits(8).put(0, 14, (if ("lowac" in faults) 188.0 else 222.0) / .0333).put(14, 9, 31.6 / .1).put(24, 8, 6.9 / .1).d else ByteArray(8) },
        Say(0x204, 100) { Bits(8).put(0, 4, 0L).put(4, 2, if ("charge" in faults) 2L else 0L).put(6, 2, if ("charge" in faults) 1L else 0L).d },
        Say(0x25D, 200) { Bits(8).put(3, 1, if ("charge" in faults) 1L else 0L).put(5, 2, if ("charge" in faults) 2L else 1L).put(10, 1, if ("charge" in faults) 1L else 0L).d },
        Say(0x3FE, 200) { Bits(5).put(0, 10, 58L).put(10, 10, 59L).put(20, 10, 55L).put(30, 10, 55L).d },
        Say(0x219, 1000) { if (kind == Kind.M3OLD) null else { val p = turn(0x219, 4); Bits(5).put(0, 2, p.toLong()).put(8, 8, tire(p) / .025).put(16, 8, 60L).put(24, 8, 150L).put(32, 3, p.toLong()).d } },
        Say(0x31F, 1000) { if (kind != Kind.M3OLD) null else Bits(8).also { b -> for (i in 0..3) b.put(16 * i, 8, tire(i) / .025).put(16 * i + 8, 8, 60L) }.d },
        Say(0x118, 20) { Bits(8).put(16, 3, 1L).put(21, 3, if (demoDrive) 4L else 1L).put(32, 8, (if (demoDrive) 18.0 else demoPedal) / .4).d },
        Say(0x257, 20) { Bits(8).put(12, 12, ((if (demoDrive) 46 + 8 * sin(t / 4) else 0.0) + 40) / .08).d },
        Say(0x3B6, 1000) { Bits(4).put(0, 32, 68_412.3 / .001).d },
        Say(0x405, 500) { val p = turn(0x405, 3); val s = listOf(kind.vin.take(3), kind.vin.substring(3, 10), kind.vin.substring(10))[p]; Bits(8).put(0, 8, 0x10L + p).also { b -> s.forEachIndexed { i, ch -> b.put(8 + 8 * (i + 7 - s.length), 8, ch.code.toLong()) } }.d },
        // 경고: 화면에 나오는 번호 그대로
        Say(0x320, 200) { val on = buildList { if ("cell" in faults) { add(137); add(64) }; if ("iso" in faults) { add(35); add(151) }; if ("weld" in faults) add(165); if ("hvil" in faults) add(36) }; val p = turn(0x320, 4); Bits(8).put(0, 4, p.toLong()).also { b -> on.filter { (it - 1) / 60 == p }.forEach { b.put(4 + (it - 1) % 60, 1, 1L) } }.d },
        Say(0x340, 200) { val on = buildList { add(174); if ("lv" in faults) add(183); if ("coolant" in faults) add(135); if ("pump" in faults) add(146); if ("dcdc" in faults) add(190) }; val p = turn(0x340, 5); Bits(8).put(0, 4, p.toLong()).also { b -> on.filter { (it - 1) / 60 == p }.forEach { b.put(4 + (it - 1) % 60, 1, 1L) } }.d },
        Say(0x3F9, 200) { val on = if ("tire" in faults) listOf(221) else emptyList(); val p = turn(0x3F9, 4); Bits(8).put(0, 4, p.toLong()).also { b -> on.filter { (it - 1) / 60 == p }.forEach { b.put(4 + (it - 1) % 60, 1, 1L) } }.d },
        alert(0x3A4, 2), alert(0x31E, 2), alert(0x3D5, 5), alert(0x35D, 3), alert(0x391, 3), alert(0x3C8, 5), alert(0x3E8, 5), alert(0x360, 6), alert(0x3C0, 6), alert(0x371, 2), alert(0x3E, 2),
        flat(0x356), flat(0x357, 173 - 64), flat(0x35A, 166 - 128), flat(0x35B), flat(0x3A5), flat(0x3B5), flat(0x3C5), flat(0x3E5), flat(0x123, 1), flat(0x304),
        // 뜻을 모르는 다른 말들(실차는 이런 것이 훨씬 많아요)
        Say(0x155, 10) { Bits(8).put(0, 32, rnd.nextLong() and 0xFFFFFFFFL).d }, Say(0x1D5, 10) { Bits(5).put(0, 32, rnd.nextLong() and 0xFFFFFFFFL).d }, Say(0x229, 100) { Bits(3).put(0, 8, 0x55L).d }, Say(0x528, 1000) { Bits(4).put(0, 32, System.currentTimeMillis() / 1000).d },
    )
    private fun tire(i: Int) = listOf(2.85, 2.88, 2.86, if ("tire" in faults) 2.2 else 2.87)[i]
    private val sx: List<Say> = listOf(
        Say(0x102, 10) { Bits(8).put(0, 16, volt / .01).put(16, 15, (((1000 - amps) * 20).toLong() shr 1) and 0x7FFF).d },
        Say(0x302, 1000) { val p = turn(0x302, 3); Bits(8).put(0, 10, soc * 10 - 3).put(10, 10, soc * 10).put(20, 4, p.toLong()).put(32, 32, (if (p == 0) 3_100.0 else 14_900.0) / .001).d },
        Say(0x382, 1000) { Bits(8).put(0, 10, 72.6 * 10).put(10, 10, 72.6 * soc / 10).put(20, 10, 72.6 * soc / 10 - 9).put(30, 10, 72.6 * soc / 10 + 5).put(40, 10, 200L).put(50, 8, 40L).d },
        Say(0x3D2, 1000) { Bits(8).put(0, 32, 41_200.0 / .001).put(32, 32, 39_600.0 / .001).d },
        Say(0x6F2, 40) { val p = turn(0x6F2, 32); Bits(8).put(0, 8, p.toLong()).also { b -> for (i in 0..3) if (p < 24) b.put(8 + 14 * i, 14, cell(p * 4 + i) / .000305) else b.put(8 + 14 * i, 14, (21.0 + (p - 24) * 0.2) / .0122) }.d },
        Say(0x232, 100) { Bits(4).put(0, 16, 60 / .01).put(16, 16, 380 / .01).d },
        Say(0x210, 100) { Bits(7).put(32, 8, 22L).put(40, 8, 137L).d },
        Say(0x31A, 500) { Bits(8).put(0, 10, 22.0 * 8 + 320).put(32, 10, 28.0 * 8 + 320).d },
        Say(0x318, 500) { Bits(8).put(0, 8, (17.0 + 40) * 2).put(8, 8, (17.0 + 40) * 2).put(16, 8, (22.5 + 40) * 2).d },
        Say(0x306, 500) { Bits(8).put(0, 8, 75L).put(8, 8, 74L).put(16, 8, 88L).put(24, 8, 70L).put(32, 8, 69L).put(40, 8, 66L).put(48, 8, 60L).put(56, 8, 66L).d },
        Say(0x562, 1000) { Bits(4).put(0, 32, 142_300 / 1.609344 / .001).d },
        Say(0x508, 500) { val p = turn(0x508, 3); val s = listOf(kind.vin.take(7), kind.vin.substring(7, 14), kind.vin.substring(14))[p]; Bits(8).put(0, 8, p.toLong()).also { b -> s.forEachIndexed { i, ch -> b.put(8 + 8 * i, 8, ch.code.toLong()) } }.d },
        Say(0x155, 10) { Bits(8).put(0, 32, rnd.nextLong() and 0xFFFFFFFFL).d },
    )
    private val says by lazy { if (kind.body == TeslaCan.Body.M3) m3.filter { chassis || it.id !in CHASSIS } else sx }
    private val CHASSIS get() = setOf(0x219, 0x31F, 0x3D5, 0x35D, 0x391)

    // ── 진단기 ───────────────────────────────────────────────────
    @Volatile private var monitoring = false; private var lines = 0; private var stm = false
    @Synchronized override fun write(data: ByteArray) {
        if (monitoring) { monitoring = false; out.write("\rSTOPPED\r\r>".toByteArray(Charsets.US_ASCII)); return }
        inBuf.append(String(data, Charsets.US_ASCII))
        while (true) { val i = inBuf.indexOf("\r"); if (i < 0) break; val cmd = inBuf.substring(0, i).trim(); inBuf.delete(0, i + 1); if (latencyMs > 0) Thread.sleep(latencyMs); respond(cmd) }
    }
    @Synchronized override fun read(buffer: ByteArray, timeoutMs: Long): Int {
        if (monitoring) {
            val now = System.currentTimeMillis() * pace
            if (ignition && proto == '6') for (s in says) { if (now < s.next) continue; if (s.next == 0L) { s.next = now + rnd.nextInt(s.every); continue }; s.next = maxOf(s.next + s.every, now)
                val d = s.data() ?: continue; if (if (stm) s.id !in pass else cra != null && cra != s.id) continue
                out.write(((if (headers) "%03X".format(s.id) + (if (spaces) " " else "") else "") + d.joinToString(if (spaces) " " else "") { "%02X".format(it) } + "\r").toByteArray(Charsets.US_ASCII))
                // 고르지 않고 다 들으면 느린 진단기는 금방 넘쳐요
                if (cra == null && !stm && ++lines >= bufferLines) { monitoring = false; out.write("BUFFER FULL\r\r>".toByteArray(Charsets.US_ASCII)); break } }
            if (out.size() == 0) Thread.sleep(minOf(timeoutMs, 4))
        }
        val bytes = out.toByteArray(); if (bytes.isEmpty()) return 0
        val n = minOf(buffer.size, bytes.size); System.arraycopy(bytes, 0, buffer, 0, n); out.reset(); out.write(bytes, n, bytes.size - n); return n
    }
    override fun close() {}
    private fun emit(l: List<String>, cmd: String) { out.write(((if (echo) cmd + "\r" else "") + l.joinToString("") { it + "\r" } + "\r>").toByteArray(Charsets.US_ASCII)) }
    private fun respond(cmd: String) {
        val c = cmd.uppercase().replace(" ", "")
        if (c == "ATMA" || stn && (c == "STM" || c == "STMA")) { if (proto != '6') { emit(listOf("NO DATA"), cmd); return }; if (echo) out.write((cmd + "\r").toByteArray(Charsets.US_ASCII)); lines = 0; stm = c == "STM"; monitoring = true; return }
        if (c.startsWith("ST")) { emit(listOf(if (!stn) "?" else when { c == "STI" -> "STN2120 v5.6.19"; c == "STFCP" -> { pass.clear(); "OK" }; c.startsWith("STFAP") -> { pass += c.removePrefix("STFAP").substringBefore(',').toInt(16); "OK" }; else -> "OK" }), cmd); return }
        if (c.startsWith("AT")) { emit(listOf(at(c.substring(2))), cmd); return }
        if (c.isEmpty() || !c.all { it.isDigit() || it in 'A'..'F' }) { emit(listOf("?"), cmd); return }
        sent++; emit(listOf(if (proto == '0') "UNABLE TO CONNECT" else "NO DATA"), cmd)
    }
    private fun at(a: String): String { when {
        a == "Z" || a == "WS" -> { echo = true; spaces = true; headers = false; proto = '0'; cra = null; pass.clear(); return if (stn) "ELM327 v1.4b" else "ELM327 v1.5" }
        a == "I" -> return if (stn) "ELM327 v1.4b" else "ELM327 v1.5"
        a == "E0" -> echo = false; a == "E1" -> echo = true; a == "S0" -> spaces = false; a == "S1" -> spaces = true; a == "H1" -> headers = true; a == "H0" -> headers = false
        a.startsWith("SP") || a.startsWith("TP") -> { proto = a.last(); cra = null }
        a == "CRA" -> { if (!stn) return "?"; cra = null }; a.startsWith("CRA") -> cra = a.drop(3).toIntOrNull(16); a == "AR" -> cra = null
        a.startsWith("CF") || a.startsWith("CM") -> cra = null
        a == "RV" -> return "%.1fV".format(if ("lv" in faults) 12.4 else 13.6)
        a == "DPN" -> return if (proto == '0') "A0" else "$proto"; a == "DP" -> return "ISO 15765-4 (CAN 11/500)"
    }; return "OK" }
}
