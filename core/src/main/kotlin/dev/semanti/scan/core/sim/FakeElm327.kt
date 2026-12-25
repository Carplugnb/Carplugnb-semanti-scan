package dev.semanti.scan.core.sim

import dev.semanti.scan.core.elm.ElmTransport
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/**
 * 데모 모드·테스트용 가상 ELM327 + 가상 기아 차량(CAN 11bit 500k).
 * 고장: P0300(실화, 3번 실린더 실화 많음), P0171(희박), 임시 P0420, ABS C1611.
 * 실제 차에 연결하지 않고도 앱 전체 흐름(맞춤·스캔·라이브·AI 도구)을 돌려 볼 수 있어요.
 */
class FakeElm327(private val clone: Boolean = true, latencyMs: Long = 0, private val noMode09Vin: Boolean = false,
                 private val quirks: Quirks = Quirks(), val vin: String = "KNAGT41AXM5123456") : ElmTransport, DemoCar {
    /** 한 번 묻고 답하는 데 걸리는 시간. 느린 블루투스 진단기를 흉내 낼 때 늘려요 */
    @Volatile override var latencyMs = latencyMs
    /**
     * 실차에서 본 어댑터·ECU 버릇(자체 검사용). 기본값은 전부 꺼짐이라 데모 차량은 그대로예요.
     * 현장 기록 2026-12-21 의 v1.5 클론 = noCraReset + maskOk(true), 스타리아 엔진 ECU = manyDtcsOn + bufferFrames, 현대 KMF 상용차 엔진 ECU = pendingOn
     */
    data class Quirks(
        val noCraReset: Boolean = false,      // 인자 없는 ATCRA(필터 풀기)에 "?"
        val noAr: Boolean = false,            // ATAR 에 "?"
        val arDoesNothing: Boolean = false,   // ATAR 에 OK 라고 하지만 필터는 그대로
        val maskOk: Boolean? = null,          // ATCF/ATCM 지원. null 이면 clone 일 때 미지원(기존 동작)
        val bufferFrames: Int = 0,            // 한 응답이 이 줄 수를 넘으면 거기서 끊고 BUFFER FULL
        val manyDtcsOn: String? = null,       // 이 ECU(요청 주소)는 19 02 FF 에 '검사 안 끝난' 코드 108개 + 맨 끝에 진짜 고장 1개
        val pendingOn: String? = null,        // 이 ECU 는 19·14 요청에 먼저 '처리 중'(7F xx 78)으로 답해요
        val diesel: Boolean = false,          // 디젤 엔진: 연료 보정·점화 시기·O2 없음, 공회전 흡기 압력 = 대기압, 레일 압력 있음
        val railMpa: Int = 30,                // 디젤 공회전 레일 압력
        val dpfClogged: Boolean = false,      // 디젤: DPF 가 막혀 차압이 높고 재생 간격이 짧음
        val pendingStuck: Boolean = true,     // true: 78 뒤 한 번은 무응답(KMF 상용차) · false: 다시 물으면 바로 답함(스타리아)
        val staleAfterOverflow: Boolean = false, // BUFFER FULL 뒤 다음 응답 맨 앞에 못 받은 프레임 찌꺼기가 섞여 나옴(스타리아에서 봄)
        val kwpOn: String? = null,            // 이 ECU 는 KWP2000: 19 는 11, 18 02 는 12(하위 기능 없음), 18 00 FF 00 에만 답함(KMF 상용차 ABS)
        val deafOn: String? = null,           // 이 ECU 는 3E·19·18 을 전부 11 로 거절(두 차의 7D2)
        val slowSearch: Long = 0,             // 키가 꺼져 있을 때 통신 방식을 이만큼(ms) 찾다가 포기함. 그동안 글자를 받으면 멈춰요
        val noObd: Boolean = false,           // 표준 OBD(7DF)에 아무도 답하지 않음(일부 전기차). 어댑터의 자동 찾기도 실패해요
        val noCount: Boolean = false,         // 물음 끝에 붙인 줄 수(010C1)를 못 알아들음
        val mapOff: Int = 0,                  // 시동을 끄면 드러나는 흡기압·과급압 센서의 틀어짐(kPa)
        val railStuck: Boolean = false,       // 시동을 꺼도 레일 압력 값이 안 떨어짐(센서 고장)
        val dpfOff: Double = 0.0,             // 시동을 꺼도 남는 DPF 차압(kPa)
        val maxMap: Int = 0,                  // 흡기압의 끝값(kPa)을 PID 4F 로 알려 주는 고과급 엔진. 흡기압은 그 배율로 보내요
        val o2Front: Boolean = false,         // 앞 산소센서 전압(PID 14)도 보내는 차
        val lose03: Int = 0,                  // 확정 코드(03) 물음의 답을 이 횟수만큼 통째로 잃어버림(NO DATA)
    ) {
        companion object {
            /** 2026-12-21 현장 기록의 어댑터 + 디젤 차를 한데 모은 것 — 기능 전체를 이 차로 돌려 봐요 */
            val FIELD = Quirks(noCraReset = true, maskOk = true, diesel = true, manyDtcsOn = "7E0", bufferFrames = 51, pendingOn = "7E0",
                pendingStuck = false, staleAfterOverflow = true, kwpOn = "7D1", deafOn = "7D2")
        }
    }
    @Volatile override var ignition = true
    /** 커넥터를 뺀 제어기(요청 주소). 물어도 답이 없어요 */
    @Volatile var unpluggedUnits: Set<String> = emptySet()
    /** 진단기를 뽑은 것처럼: 보내기도 받기도 실패해요 */
    @Volatile var unplugged = false
    /** 어댑터가 이 차의 통신 방식을 이미 찾았는지. 키를 끈 채로는 못 찾아요 */
    private var found = false; private var fixed = false; private var searchEnd = 0L
    /** 통신 방식을 오래 찾는 어댑터: 다 찾았으면 포기한 답을 내놓아요 */
    private fun searched() { if (searchEnd != 0L && System.currentTimeMillis() >= searchEnd) { searchEnd = 0; out.write("UNABLE TO CONNECT\r\r>".toByteArray(Charsets.US_ASCII)) } }
    /** 데모에서 측정 시험을 보여 줄 때: 가속 페달(0~100) 흉내. 40 이면 약 2500rpm */
    @Volatile override var demoPedal = 0.0
    /** 시동을 끄고 키만 켠 상태·크랭킹 흉내. 멈추면 흡기압은 대기압이 되고 레일 압력은 몇 초 만에 빠져요 */
    override var demoEngine = DemoCar.Engine.RUN
        set(v) { if (v != DemoCar.Engine.RUN && field == DemoCar.Engine.RUN) stoppedAt = System.currentTimeMillis(); field = v }
    @Volatile private var stoppedAt = 0L
    override var demoDrive = false
        set(v) { if (v && !field) droveAt = System.currentTimeMillis(); field = v }
    @Volatile private var droveAt = 0L
    /** 검사에서 데모 주행을 빨리 감을 때 */
    @Volatile var roadPace = 1.0
    /** 달리는 동안의 속도와 페달. 이 차는 서 있을 때만 희박해요(흡기 누설) */
    private fun road(pid: Int): List<Int>? { val p = (System.currentTimeMillis() - droveAt) / 1000.0 * roadPace % 45; fun w(v: Int) = listOf(v shr 8 and 0xFF, v and 0xFF)
        val acc = p in 12.0..22.0; val sp = when { p < 12 -> 0.0; p < 22 -> (p - 12) * 8.5; p < 36 -> 85.0; else -> (45 - p) * 9.4 }; val stand = sp < 3; val rpm = if (stand) 812 else if (acc) 1700 + ((p - 12) % 3.4 * 520).toInt() else 1250 + (sp * 9).toInt(); fun j(r: Int) = rnd.nextInt(-r, r + 1)
        return when (pid) { 0x0D -> listOf(sp.toInt()); 0x0C -> w((rpm + j(12)) * 4); 0x04 -> listOf((if (acc) 198 else if (stand) 59 else 92) + j(3)); 0x0B -> listOf((if (acc) 90 else if (stand) 32 else 46) + j(2)); 0x10 -> w((if (acc) 3900 else if (stand) 350 else 1350) + j(20)); 0x11, 0x45 -> listOf(if (acc) 120 else if (stand) 38 else 58)
            0x06 -> listOf((if (stand) 137 else 129) + j(3)); 0x07 -> listOf(if (stand) 140 else 130); else -> null } }
    private fun still(pid: Int): List<Int>? { val sec = (System.currentTimeMillis() - stoppedAt) / 1000.0
        fun w(v: Int) = listOf(v shr 8 and 0xFF, v and 0xFF)
        return when (pid) {
            0x0C -> w(if (demoEngine == DemoCar.Engine.CRANK) (230 + rnd.nextInt(-25, 26)) * 4 else 0)
            0x04, 0x11 -> if (pid == 0x04) listOf(0) else null; 0x0B -> listOf(101 + quirks.mapOff); 0x10 -> listOf(0, 0); 0x06 -> listOf(128); 0x15 -> listOf(90, 0x80); 0x1F -> listOf(0, 0); 0x42 -> w(12_400)
            0x23 -> w(if (quirks.railStuck) 1400 else (quirks.railMpa * 100 * Math.exp(-sec / 4)).toInt()); 0x6D -> { val act = if (quirks.railStuck) 1400 else (quirks.railMpa * 100 * Math.exp(-sec / 4)).toInt(); listOf(0x07, 0, 0) + w(act) + listOf(82, 0, 0, 0, 0, 0) }
            0x70 -> listOf(0x03) + w(101 * 32) + w((101 + quirks.mapOff) * 32) + listOf(0, 0, 0, 0, 0); 0x7A -> listOf(0x01) + w((quirks.dpfOff * 100).toInt()) + listOf(0, 0, 0, 0)
            else -> null
        }
    }
    @Volatile private var crankAt = 0L
    private val born = System.currentTimeMillis()
    /** 데모: 지금 시동을 거는 것처럼 전압을 떨어뜨렸다가 충전 전압으로 올려요 */
    override fun demoCrank() { crankAt = System.currentTimeMillis() }
    private fun rv(): Double {
        val t = System.currentTimeMillis() - crankAt
        return if (crankAt == 0L || t > 60_000) 12.4 + rnd.nextDouble() * 0.3 else if (t < 900) 10.4 + rnd.nextDouble() * 0.3 else 14.0 + rnd.nextDouble() * 0.2
    }
    private var staleLine: String? = null
    private var askedOnce = false
    override val name = "데모 차량 (가상 ELM327)"
    /** 자체 검사용: '처리 중' ECU 가 받은 지우기(14) 요청 수 — 다시 보내지 않는지 확인 */
    var clearRequests = 0; private set
    private var adaptive = true; private var stHex = 0x32
    private var stuck = 0                         // 흐름 제어를 못 받아 멈춘 ECU 가 무시할 요청 수
    private var owed: List<Int>? = null           // 78 뒤에 아직 못 준 진짜 응답
    private fun longWindow() = !adaptive && stHex >= 0xC8
    private val out = ByteArrayOutputStream()
    private val inBuf = StringBuilder()
    private var echo = true; private var spaces = true; private var headers = false
    private var header = "7DF"; private var rxFilter: String? = null
    private var maskF: Int? = null; private var maskM: Int? = null
    private var cleared = false
    private var fcUser = false; private var fcHeader = ""
    private var routinePolls = 0
    @Volatile private var monitoring = false
    private var monTick = 0
    private val rnd = Random(7)
    /** 고장이 난 순간의 기록: 저장된 값이라 물을 때마다 같아요 (공회전 812rpm, 부하 24%, 냉각수 88℃, 연료 보정 합 +14.8%) */
    private val MOMENT = mapOf(0x04 to listOf(61), 0x05 to listOf(128), 0x06 to listOf(137), 0x07 to listOf(138), 0x0B to listOf(32), 0x0C to listOf(0x0C, 0xB0), 0x0D to listOf(0), 0x0F to listOf(71))

    private val ecus = mapOf(
        "7E0" to "7E8", "7E1" to "7E9", "713" to "77D", "7D1" to "7D9", "7D2" to "7DA", "7D4" to "7DC", "7C6" to "7CE", "7B3" to "7BB",
    )
    private val ecmPids = setOf(0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x13, 0x15, 0x1C, 0x1F, 0x20,
        0x21, 0x2E, 0x2F, 0x30, 0x31, 0x33, 0x40, 0x42, 0x43, 0x44, 0x45, 0x46, 0x49, 0x4C, 0x5C, 0x60, 0x80, 0xA0, 0xA6)

    @Synchronized override fun write(data: ByteArray) {
        if (unplugged) throw java.io.IOException("Broken pipe")
        if (monitoring) { monitoring = false; out.write("\rSTOPPED\r\r>".toByteArray(Charsets.US_ASCII)); return }
        searched(); if (searchEnd != 0L) { searchEnd = 0; out.write("\rSTOPPED\r\r>".toByteArray(Charsets.US_ASCII)); return }
        inBuf.append(String(data, Charsets.US_ASCII))
        while (true) {
            val i = inBuf.indexOf("\r"); if (i < 0) break
            val cmd = inBuf.substring(0, i).trim(); inBuf.delete(0, i + 1)
            if (latencyMs > 0) Thread.sleep(latencyMs)
            respond(cmd)
        }
    }

    @Synchronized override fun read(buffer: ByteArray, timeoutMs: Long): Int {
        if (unplugged) return -1
        if (monitoring) {   // 버스에 도는 가상 프레임(엔진 회전수·휠속도 등)
            monTick++
            val rpm = 3248 + rnd.nextInt(-40, 40)
            val lines = listOf("316" + "%02X%02X%02X00000000".format(0x05, rpm shr 8, rpm and 0xFF), "4B0" + "%04X%04X%04X%04X".format(0, 0, 0, 0))
                .let { if (monTick % 5 == 0) it + ("545" + "0000000000000000") else it }
            out.write(lines.joinToString("\r", postfix = "\r") { l -> if (spaces) (l.substring(0, 3) + " " + l.substring(3).chunked(2).joinToString(" ")) else l }.toByteArray(Charsets.US_ASCII))
        }
        searched()
        val bytes = out.toByteArray()
        if (bytes.isEmpty()) { if (searchEnd != 0L) Thread.sleep(minOf(timeoutMs, 20)); return 0 }
        val n = minOf(buffer.size, bytes.size)
        System.arraycopy(bytes, 0, buffer, 0, n)
        out.reset(); out.write(bytes, n, bytes.size - n)
        return n
    }

    override fun close() {}

    /** 전압이 떨어져 어댑터만 저절로 다시 켜진 것처럼: 설정을 다 잊고 인사말을 내보내요(블루투스는 붙은 채) */
    @Synchronized fun reboot() { val s = at("Z", "ATZ"); out.write("$s\r\r>".toByteArray(Charsets.US_ASCII)) }

    private fun emit(lines: List<String>, cmd: String) {
        val sb = StringBuilder()
        if (echo) sb.append(cmd).append('\r')
        lines.forEach { sb.append(it).append('\r') }
        sb.append("\r>")
        out.write(sb.toString().toByteArray(Charsets.US_ASCII))
    }

    private var lost03 = 0
    private fun respond(raw: String) {
        val c = raw.uppercase().replace(" ", "")
        if (c == "ATMA") { if (echo) out.write("ATMA\r".toByteArray(Charsets.US_ASCII)); monitoring = true; return }
        if (c.startsWith("AT")) { emit(listOf(at(c.substring(2), raw)), raw); return }
        if (c.startsWith("ST")) { emit(listOf("?"), raw); return }
        if (c.isEmpty() || !c.all { it.isDigit() || it in 'A'..'F' } || c.length % 2 != 0 && (quirks.noCount || c.length < 3)) { emit(listOf("?"), raw); return }
        val expect = if (c.length % 2 != 0) c.last().digitToInt(16) else 99
        val req = c.chunked(2).filter { it.length == 2 }.map { it.toInt(16) }
        if (!ignition && !found && !fixed && quirks.slowSearch > 0) { out.write("SEARCHING...\r".toByteArray(Charsets.US_ASCII)); searchEnd = System.currentTimeMillis() + quirks.slowSearch; return }
        if (!ignition || quirks.noObd && !fixed) { emit(if (found || fixed) listOf("NO DATA") else listOf("SEARCHING...", "UNABLE TO CONNECT"), raw); return }
        found = true
        if (req[0] == 0x03 && lost03 < quirks.lose03) { lost03++; emit(listOf("NO DATA"), raw); return }
        val replies = mutableListOf<Pair<String, List<Int>>>() // (출처, 데이터)
        if (header == "7DF") {
            if (!quirks.noObd) obd(req, "7E8", true)?.let { replies += "7E8" to it }
            if (!quirks.noObd) obd(req, "7E9", false)?.let { replies += "7E9" to it }
        } else {
            val rx = ecus[header].takeIf { header !in unpluggedUnits }
            if (rx != null) {
                when (header) {
                    quirks.deafOn -> replies += rx to listOf(0x7F, req[0], 0x11)
                    quirks.kwpOn -> replies += rx to kwp(req)
                    quirks.pendingOn -> pending(header, req).forEach { replies += rx to it }
                    else -> uds(header, req)?.let { replies += rx to it }
                }
            }
        }
        // 수신 필터: 마지막에 건 쪽이 이겨요(ATCRA xxx ↔ ATCF/ATCM)
        val all = replies.filter { (src, _) ->
            if (rxFilter != null) src == rxFilter
            else if (maskF != null && maskM != null) (src.toInt(16) and maskM!!) == (maskF!! and maskM!!) else true }.flatMap { (src, d) -> frames(src, d).let { f -> if (f.size > 1 && fcUser && ecus[fcHeader] != src) f.take(1) else f } }
        val stale = staleLine?.also { staleLine = null }
        val over = quirks.bufferFrames > 0 && all.size > quirks.bufferFrames
        if (over && quirks.staleAfterOverflow) staleLine = all.last()
        val lines = listOfNotNull(stale?.takeIf { all.isNotEmpty() }) + (if (over) all.take(quirks.bufferFrames) + "BUFFER FULL" else all)
        emit(lines.take(expect).ifEmpty { listOf("NO DATA") }, raw)
    }

    private fun at(a: String, raw: String): String {
        when {
            a == "Z" -> { echo = true; spaces = true; headers = false; header = "7DF"; rxFilter = null; maskF = null; maskM = null; adaptive = true; stHex = 0x32
                fcUser = false; found = false; fixed = false; return "\r\rELM327 v1.5" }
            a == "I" -> return "ELM327 v1.5"
            a == "E0" -> echo = false; a == "E1" -> echo = true
            a == "S0" -> spaces = false; a == "S1" -> spaces = true
            a == "H0" -> headers = false; a == "H1" -> headers = true
            a == "DPN" -> return if (fixed) "6" else if (found || ignition && !quirks.noObd) "A6" else "A0"
            a.startsWith("SP") -> { found = false; fixed = a.substring(2).trim().trimStart('A') != "0" }
            a == "DP" -> return "AUTO, ISO 15765-4 (CAN 11/500)"
            a == "RV" -> return "%.1fV".format(rv())
            a.startsWith("SH") -> header = a.substring(2).trim()
            a == "CRA" -> { if (quirks.noCraReset) return "?"; rxFilter = null; maskF = null; maskM = null }
            a == "AR" -> { if (quirks.noAr) return "?"; if (!quirks.arDoesNothing) { rxFilter = null; maskF = null; maskM = null } }
            a.startsWith("CRA") -> { rxFilter = a.substring(3); maskF = null; maskM = null }
            a.startsWith("CF") -> { if (!(quirks.maskOk ?: !clone)) return "?"; maskF = a.substring(2).trim().toIntOrNull(16); rxFilter = null }
            a.startsWith("CM") -> { if (!(quirks.maskOk ?: !clone)) return "?"; maskM = a.substring(2).trim().toIntOrNull(16); rxFilter = null }
            a == "AT0" -> adaptive = false
            a == "AT1" || a == "AT2" -> adaptive = true
            a.startsWith("ST") -> stHex = a.substring(2).trim().toIntOrNull(16) ?: stHex
            a.startsWith("FCSH") -> fcHeader = a.substring(4); a.startsWith("FCSM") -> fcUser = a.endsWith("1"); a.startsWith("FCSD") -> {}
            else -> {}
        }
        return "OK"
    }

    private fun bitmap(set: Set<Int>, base: Int): List<Int> {
        val b = IntArray(4)
        for (i in 1..32) if (base + i in set) b[(i - 1) / 8] = b[(i - 1) / 8] or (1 shl (7 - (i - 1) % 8))
        return b.toList()
    }

    private fun pidValue(pid: Int): List<Int>? {
        val j = { r: Int -> rnd.nextInt(-r, r + 1) }
        return when (pid) {
            0x01 -> if (cleared) listOf(0x00, 0x07, 0x65, 0x65) else listOf(0x82, 0x07, 0x65, 0x00)
            0x03 -> listOf(0x02, 0x00)
            0x04 -> listOf(59 + j(3)); 0x05 -> listOf(128); 0x06 -> listOf((if (demoPedal > 15) 130 else 134) + j(if (demoPedal > 15) 2 else 4)); 0x07 -> listOf(if (demoPedal > 15) 131 else 140)
            0x0B -> listOf(32 + j(2)); 0x0C -> (3248 + (demoPedal * 168).toInt() + j(80)).let { listOf(it shr 8, it and 0xFF) }; 0x0D -> listOf(0)
            0x0E -> listOf(148 + j(2)); 0x0F -> listOf(70); 0x10 -> (350 + (demoPedal * 34).toInt() + j(5)).let { listOf(it shr 8, it and 0xFF) }; 0x11 -> listOf(38 + (demoPedal * 2.0).toInt())
            0x13 -> listOf(0x03); 0x14 -> listOf(if (demoPedal > 15) 168 else 24 + j(20), 0x80); 0x15 -> listOf(90 + j(40), 0x80); 0x1C -> listOf(0x06)
            0x1F -> listOf(0x01, 0x2C); 0x21 -> listOf(0, 42); 0x2E -> listOf(20); 0x2F -> listOf(150)
            0x30 -> listOf(12); 0x31 -> listOf(0x01, 0xF4); 0x33 -> listOf(101)
            0x42 -> (14100 + j(60)).let { listOf(it shr 8, it and 0xFF) }; 0x43 -> listOf(0, 60); 0x44 -> listOf(0x80, 0x00)
            0x45 -> listOf(10); 0x46 -> listOf(58); 0x49 -> listOf(38 + (demoPedal * 1.9).toInt()); 0x4C -> listOf(15 + (demoPedal * 2.0).toInt()); 0x5C -> listOf(132)
            0xA6 -> (118_420 * 10).let { listOf((it shr 24) and 0xFF, (it shr 16) and 0xFF, (it shr 8) and 0xFF, it and 0xFF) }
            else -> null
        }
    }

    /** 디젤 차에는 없는 항목(연료 보정·점화 시기·협대역 O2·퍼지·목표 람다)과 디젤 값 */
    private val notOnDiesel = setOf(0x03, 0x06, 0x07, 0x0E, 0x13, 0x15, 0x2E, 0x44)
    private val dieselMore = setOf(0x23, 0x69, 0x6D, 0x70, 0x71, 0x78, 0x7A, 0x7C, 0x8B)
    private fun pids(): Set<Int> = if (quirks.diesel) ecmPids - notOnDiesel + dieselMore else if (quirks.o2Front) ecmPids + 0x14 else ecmPids
    private fun pv(pid: Int): List<Int>? {
        if (quirks.maxMap > 0) { if (pid == 0x4F) return listOf(0, 0, 0, quirks.maxMap / 10); if (pid == 0x0B) return listOf((100 * 255.0 / quirks.maxMap).toInt()) }
        if (demoDrive && !(quirks.diesel && pid in notOnDiesel)) road(pid)?.let { return it }
        if (demoEngine != DemoCar.Engine.RUN && !(quirks.diesel && pid in notOnDiesel)) still(pid)?.let { return it }
        if (!quirks.diesel) return pidValue(pid)
        return when (pid) {
            in notOnDiesel -> null
            0x01 -> listOf(0x00, 0x0F, 0x6B, 0x00)                     // B 의 bit3 = 압축착화
            0x0B -> listOf(100 + rnd.nextInt(-1, 2))                   // 공회전에 진공 없음
            0x10 -> (1100 + (demoPedal * 50).toInt() + rnd.nextInt(-30, 31)).let { listOf(it shr 8, it and 0xFF) }   // 11 g/s
            0x23 -> (quirks.railMpa * 100 + (demoPedal * quirks.railMpa * 1.6).toInt() + rnd.nextInt(-20, 21)).let { listOf(it shr 8, it and 0xFF) }
            // 첫 바이트 = 들어 있는 값 표시. 배기 온도는 네 개 중 두 개, DPF 압력은 차압만 있는 차
            0x69 -> listOf(0x07, 51, 51 + rnd.nextInt(-2, 3), 128, 0, 0, 0)
            0x6D -> { val cmd = 3000 + (demoPedal * 48).toInt(); val act = quirks.railMpa * 100 + (demoPedal * quirks.railMpa * 1.6).toInt() + rnd.nextInt(-15, 16); listOf(0x07, cmd shr 8, cmd and 0xFF, act shr 8, act and 0xFF, 82, 0, 0, 0, 0, 0) }
            0x70 -> { val k = (101 + demoPedal * 0.6) * 32; val a = k.toInt() + rnd.nextInt(-20, 21); listOf(0x03, k.toInt() shr 8, k.toInt() and 0xFF, a shr 8, a and 0xFF, 0, 0, 0, 0, 0) }
            0x71 -> listOf(0x03, 153, 152 + rnd.nextInt(-1, 2), 0, 0, 0)
            0x78 -> { val a = 2500 + rnd.nextInt(-8, 9); listOf(0x03, a shr 8, a and 0xFF, 0x08, 0x98, 0, 0, 0, 0) }
            0x7A -> { val p = ((if (quirks.dpfClogged) 460 else 80) + demoPedal * (if (quirks.dpfClogged) 22 else 6)).toInt() + rnd.nextInt(-4, 5); listOf(0x01, p shr 8, p and 0xFF, 0, 0, 0, 0) }
            0x7C -> listOf(0x01, 0x09, 0x2E, 0, 0, 0, 0, 0, 0)
            0x8B -> listOf(0x51, 0x00, if (quirks.dpfClogged) 245 else 80, 0, 0, if (quirks.dpfClogged) 0 else 1, if (quirks.dpfClogged) 140 else 0xA4)
            else -> pidValue(pid)
        }
    }

    private fun obd(r: List<Int>, src: String, ecm: Boolean): List<Int>? {
        val mode = r[0]
        if (!ecm) { // 변속기는 PID 지원 표만 대답
            return if (mode == 1 && r.getOrNull(1) == 0x00) listOf(0x41, 0x00, 0x80, 0x00, 0x00, 0x00) else null
        }
        return when (mode) {
            0x01 -> { val p = r.getOrNull(1) ?: return null
                if (r.size > 2) { // 여러 PID 한 번에(CAN, 최대 6개)
                    val parts = r.drop(1).take(6).mapNotNull { q -> pv(q)?.let { listOf(q) + it } }
                    return if (parts.isEmpty()) null else listOf(0x41) + parts.flatten()
                }
                if (p % 0x20 == 0) listOf(0x41, p) + bitmap(pids(), p) else pv(p)?.let { listOf(0x41, p) + it } }
            0x02 -> { val p = r.getOrNull(1) ?: return null
                when { p == 0x00 -> listOf(0x42, 0, 0) + bitmap(setOf(0x02, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0F), 0)
                       p == 0x02 -> if (cleared) listOf(0x42, 2, 0, 0, 0) else listOf(0x42, 2, 0, 0x03, 0x00)
                       else -> (MOMENT[p] ?: pidValue(p))?.let { listOf(0x42, p, 0) + it } } }
            0x03 -> if (cleared) listOf(0x43, 0) else listOf(0x43, 0x02, 0x03, 0x00, 0x01, 0x71)
            0x07 -> if (cleared) listOf(0x47, 0) else listOf(0x47, 0x01, 0x04, 0x20)
            0x0A -> listOf(0x4A, 0x00)
            0x04 -> { cleared = true; listOf(0x44) }
            0x06 -> { val m = r.getOrNull(1) ?: return null
                val sup = setOf(0x01, 0x21, 0x20, 0x40, 0x60, 0x80, 0xA0, 0xA1, 0xA2, 0xA3, 0xA4, 0xA5)
                if (m % 0x20 == 0) listOf(0x46, m) + bitmap(sup, m)
                else when (m) {
                    0x01 -> listOf(0x46, 0x01, 0x01, 0x0A, 0x0E, 0x69, 0x0C, 0x00, 0x10, 0x68)      // 농후→희박 기준 전압 450mV(375~512)
                    0x21 -> listOf(0x46, 0x21, 0x80, 0x01, 0x00, 0x7C, 0x00, 0x00, 0x00, 0xBE)
                    in 0xA1..0xA5 -> { val cyl = m - 0xA1   // A1 = 전체, A2.. = 1번 실린더부터
                        val per = mapOf(1 to 2, 2 to 3, 3 to 60, 4 to 1)
                        val cnt = if (cleared) 0 else if (cyl == 0) per.values.sum() else per[cyl] ?: 0
                        val more = if (cyl == 3 && !cleared) ((System.currentTimeMillis() - born) / 2000).toInt().coerceAtMost(180) else 0   // 3번은 지금도 실화가 늘어요
                        listOf(0x46, m, 0x0B, 0x24, 0, cnt, 0, 0, 0xFF, 0xFF, m, 0x0C, 0x24, 0, cnt / 2 + more, 0, 0, 0xFF, 0xFF) }
                    else -> null } }
            0x08 -> if (r.getOrNull(1) == 0x01) listOf(0x48, 0x01) else null
            0x09 -> when (r.getOrNull(1)) {
                0x02 -> if (noMode09Vin) null else listOf(0x49, 0x02, 0x01) + vin.map { it.code }
                0x04 -> if (ecm) listOf(0x49, 0x04, 0x01) + "DL3G20NF1A2B3C4D".map { it.code } else null
                0x06 -> if (ecm) listOf(0x49, 0x06, 0x01, 0x1A, 0x2B, 0x3C, 0x4D) else null
                0x0A -> if (ecm) listOf(0x49, 0x0A, 0x01) + "ECM-EngineControl".padEnd(20, '\u0000').map { it.code } else null
                else -> null }
            else -> null
        }
    }

    /**
     * '처리 중'으로 먼저 답하는 ECU(실차: 현대 KMF 상용차 엔진 ECU). 어댑터가 길게 듣고 있으면(ATAT0 + ATST 길게) 78 과 진짜 응답이 한 번에 가요.
     * 짧게 듣고 돌아가 버리면 진짜 응답의 첫 프레임이 흐름 제어를 못 받아 버려지고, ECU 는 한동안(다음 요청 한 번) 대답하지 않아요.
     */
    private fun pending(tx: String, r: List<Int>): List<List<Int>> {
        val sid = r[0]
        val late = owed
        if (sid != 0x19 && sid != 0x14) {
            val mine = uds(tx, r)
            return if (late != null && longWindow()) { owed = null; listOfNotNull(mine, late) } else listOfNotNull(mine)
        }
        if (sid == 0x14) {   // 지우기: 78 을 먼저 보내고 결과는 다음 듣기 구간에
            clearRequests++
            if (late != null) return emptyList()   // 이미 처리 중 — 같은 요청은 무시
            val done = uds(tx, r) ?: return emptyList()
            return if (longWindow()) listOf(listOf(0x7F, sid, 0x78), done) else { owed = done; listOf(listOf(0x7F, sid, 0x78)) }
        }
        if (stuck > 0) { stuck--; return emptyList() }
        val real = uds(tx, r) ?: return emptyList()
        if (longWindow()) return listOf(listOf(0x7F, sid, 0x78), real)
        if (!quirks.pendingStuck) { askedOnce = !askedOnce; return if (askedOnce) listOf(listOf(0x7F, sid, 0x78)) else listOf(real) }
        stuck = 1; return listOf(listOf(0x7F, sid, 0x78))
    }

    /** KWP2000 on CAN 인 ECU: 고장코드는 18 00 FF 00(확인된 코드 + 상태)으로만 읽혀요. C1611 이 '지금 있음 + 경고등'(E0) */
    private fun kwp(r: List<Int>): List<Int> = when {
        r[0] == 0x18 && r.getOrNull(1) == 0x00 -> listOf(0x58, 0x01, 0x56, 0x11, 0xE0)
        r[0] == 0x18 -> listOf(0x7F, 0x18, 0x12)
        r[0] == 0x1A -> listOf(0x5A, r.getOrElse(1) { 0 }) + "KWP-ABS".map { it.code }
        else -> listOf(0x7F, r[0], 0x11)
    }

    /** 검사가 안 끝난 코드가 잔뜩 든 긴 목록(실차: 스타리아 엔진 ECU). 맨 끝의 P0301 만 진짜 고장(상태 09) */
    private fun manyDtcs(mask: Int): List<Int> {
        val recs = (0 until 108).map { i -> listOf(0x24 + i / 50, 0x10 + i % 50 * 3, 0x00, if (i % 3 == 0) 0x50 else 0x40) } + listOf(listOf(0x03, 0x01, 0x00, 0x09))
        return listOf(0x59, 0x02, 0xFF) + recs.filter { it[3] and mask != 0 }.flatten()
    }

    private fun uds(tx: String, r: List<Int>): List<Int>? {
        val sid = r[0]
        if (sid == 0x19 && r.getOrNull(1) == 0x02 && tx == quirks.manyDtcsOn) return manyDtcs(r.getOrElse(2) { 0xFF })
        return when (sid) {
            0x3E -> listOf(0x7E, 0x00)
            0x10 -> listOf(0x50, r.getOrElse(1) { 1 }, 0x00, 0x32, 0x01, 0xF4)
            0x19 -> if (r.getOrNull(1) == 0x04) (if (tx == "7E0") listOf(0x59, 0x04, 0x03, 0x00, 0x00, 0x2F, 0x01, 0x01, 0x0C, 0x02, 0x0B, 0xB8) else listOf(0x59, 0x04) + r.drop(2).take(3) + listOf(0x00))
                else if (r.getOrNull(1) == 0x06) listOf(0x59, 0x06) + r.drop(2).take(3) + listOf(0x2F, 0x01, 0x05, 0x02, 0x27)
                else when (tx) {
                "7E0" -> if (cleared) listOf(0x59, 0x02, 0xFF) else listOf(0x59, 0x02, 0xFF, 0x03, 0x00, 0x00, 0x2F, 0x01, 0x71, 0x00, 0x24)
                "7D1" -> listOf(0x59, 0x02, 0xFF, 0x56, 0x11, 0x00, 0x09)
                "7C6" -> listOf(0x59, 0x02, 0xFF, 0xD1, 0x00, 0x87, 0x20) // U1100 기록만 남음(정상 취급)
                else -> listOf(0x59, 0x02, 0xFF)
            }
            0x18 -> listOf(0x7F, 0x18, 0x11)
            0x22 -> { val did = (r.getOrElse(1) { 0 } shl 8) or r.getOrElse(2) { 0 }
                when (did) {
                    0xF190 -> listOf(0x62, 0xF1, 0x90) + vin.map { it.code }
                    0xF187 -> listOf(0x62, 0xF1, 0x87) + "39110-2M100".map { it.code }
                    0xF189 -> listOf(0x62, 0xF1, 0x89) + "DL3-21K".map { it.code }
                    0xF18A -> listOf(0x62, 0xF1, 0x8A) + "KEFICO".map { it.code }
                    0xF197 -> listOf(0x62, 0xF1, 0x97) + (if (tx == "7D1") "ESC" else "EMS").map { it.code }
                    0x0100 -> if (tx == "7B3") listOf(0x62, 0x01, 0x00, 0x00, 0x52, 0x46, 0x00) else listOf(0x7F, 0x22, 0x31)
                    else -> listOf(0x7F, 0x22, 0x31)
                } }
            0x14 -> { if (tx == "7E0") cleared = true; listOf(0x54) }
            0x2E -> if (r.size >= 4) listOf(0x6E, r[1], r[2]) else listOf(0x7F, 0x2E, 0x13)
            0x31 -> when (r.getOrNull(1)) {   // 루틴: 시작하면 두 번째 결과 확인부터 "끝남(00)"
                0x01 -> { routinePolls = 0; listOf(0x71, 0x01, r[2], r[3], 0x01) }
                0x03 -> { routinePolls++; listOf(0x71, 0x03, r[2], r[3], if (routinePolls >= 2) 0x00 else 0x01) }
                0x02 -> listOf(0x71, 0x02, r[2], r[3])
                else -> listOf(0x7F, 0x31, 0x12) }
            0x11 -> listOf(0x51, r.getOrElse(1) { 1 })
            0x2F -> if (r.size >= 4) listOf(0x6F) + r.drop(1) else listOf(0x7F, 0x2F, 0x13)
            else -> listOf(0x7F, sid, 0x11)
        }
    }

    /** ISO-TP 프레임으로 쪼개고 ELM 표시 형식(헤더·띄어쓰기)으로 */
    private fun frames(src: String, d: List<Int>): List<String> {
        val fr = mutableListOf<List<Int>>()
        if (d.size <= 7) fr += listOf(d.size) + d
        else {
            fr += listOf(0x10 or (d.size shr 8), d.size and 0xFF) + d.take(6)
            var i = 6; var sn = 1
            while (i < d.size) { fr += listOf(0x20 or (sn and 0x0F)) + d.subList(i, minOf(d.size, i + 7)); i += 7; sn++ }
        }
        return fr.map { f ->
            val body = f.joinToString(if (spaces) " " else "") { "%02X".format(it) }
            if (headers) (if (spaces) "$src $body" else src + body) else body
        }
    }
}
