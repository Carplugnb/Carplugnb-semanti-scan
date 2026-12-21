package dev.semanti.scan.core.elm

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** ELM327 프로토콜 번호(ATDPN) */
enum class ObdProtocol(val code: Char, val label: String, val isCan: Boolean, val is29bit: Boolean) {
    AUTO('0', "자동", false, false),
    J1850_PWM('1', "SAE J1850 PWM", false, false),
    J1850_VPW('2', "SAE J1850 VPW", false, false),
    ISO9141('3', "ISO 9141-2", false, false),
    KWP_5BAUD('4', "ISO 14230-4 KWP (5baud)", false, false),
    KWP_FAST('5', "ISO 14230-4 KWP (fast)", false, false),
    CAN_11_500('6', "ISO 15765-4 CAN 11bit 500k", true, false),
    CAN_29_500('7', "ISO 15765-4 CAN 29bit 500k", true, true),
    CAN_11_250('8', "ISO 15765-4 CAN 11bit 250k", true, false),
    CAN_29_250('9', "ISO 15765-4 CAN 29bit 250k", true, true),
    J1939('A', "SAE J1939 CAN", true, true),
    UNKNOWN('?', "알 수 없음", false, false);

    companion object {
        fun fromDpn(text: String): ObdProtocol {
            val t0 = text.trim().uppercase()
            val t = if (t0.length >= 2 && t0[0] == 'A') t0.substring(1) else t0  // "A6" = 자동으로 찾은 6번, "A" 하나면 J1939
            val c = t.firstOrNull() ?: return UNKNOWN
            return entries.firstOrNull { it.code == c && it != UNKNOWN } ?: UNKNOWN
        }
    }
}

/** 한 번의 명령 결과 */
data class ElmReply(val command: String, val lines: List<String>, val raw: String, val elapsedMs: Long) {
    val error: String? get() = lines.firstOrNull { l -> ERRORS.any { l.uppercase().contains(it) } }
    val ok: Boolean get() = error == null
    companion object {
        val ERRORS = listOf("NO DATA", "CAN ERROR", "BUFFER FULL", "UNABLE TO CONNECT", "STOPPED", "BUS ERROR",
            "BUS BUSY", "DATA ERROR", "<RX ERROR", "FB ERROR", "ACT ALERT", "LV RESET", "ERR")
    }
}

/**
 * ELM327 와 대화하는 한 줄짜리 창구. 명령은 한 번에 하나씩만(잠금) 보내요.
 * 응답 끝의 '>' 프롬프트까지 읽고, 에코·SEARCHING... 같은 잡음을 걷어내요.
 */
class ElmConnection(
    val transport: ElmTransport,
    private val trafficLog: TrafficLog = TrafficLog(),
) {
    private val lock = ReentrantLock()
    var protocol: ObdProtocol = ObdProtocol.UNKNOWN
        private set
    var version: String = ""
        private set
    var profile: AdapterProfile = AdapterProfile.DEFAULT
    /** 지금 설정돼 있는 송신 헤더(ATSH)와 수신 필터(ATCRA) — 같은 걸 또 보내지 않으려고 기억해요 */
    private var currentHeader: String? = null
    /** 흐름 제어(ATFCSH…)를 맞춰 둔 요청 주소 — 같은 제어기에 연달아 물을 때 다시 보내지 않아요 */
    var flowControlHeader: String? = null
    private var currentRxFilter: String? = null
    private var currentTimeoutHex: String? = null

    val log: TrafficLog get() = trafficLog

    fun <T> exclusive(block: ElmConnection.() -> T): T = lock.withLock { block() }

    /** 명령 하나 보내고 '>' 까지 받기 */
    fun command(cmd: String, timeoutMs: Long = profile.commandTimeoutMs): ElmReply = lock.withLock {
        val start = System.nanoTime()
        trafficLog.add(">> $cmd")
        transport.write((cmd + "\r").toByteArray(Charsets.US_ASCII))
        val sb = StringBuilder()
        val buf = ByteArray(512)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) {
                trafficLog.add("<< (시간 초과) ${sb.toString().trim()}")
                throw ElmException("어댑터 응답 시간 초과: $cmd")
            }
            val n = transport.read(buf, minOf(left, 200))
            if (n < 0) throw ElmException("어댑터 연결이 끊겼어요")
            if (n == 0) continue
            for (k in 0 until n) {
                val b = buf[k].toInt() and 0xFF
                if (b == 0) continue
                sb.append(b.toChar())
            }
            if (sb.indexOf(">") >= 0) break
        }
        val raw = sb.substring(0, sb.lastIndexOf(">"))
        val lines = clean(raw, cmd)
        val elapsed = (System.nanoTime() - start) / 1_000_000
        trafficLog.add("<< " + lines.joinToString(" | ") + "  (${elapsed}ms)")
        ElmReply(cmd, lines, raw, elapsed)
    }

    private fun clean(raw: String, cmd: String): List<String> {
        val compactCmd = cmd.replace(" ", "").uppercase()
        return raw.split('\r', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filterNot { it.replace(" ", "").uppercase() == compactCmd }      // 에코
            .filterNot { it.uppercase().startsWith("SEARCHING") }
            .filterNot { it.uppercase().startsWith("BUS INIT") && it.uppercase().endsWith("OK") }
            .map { it.removePrefix("BUS INIT: ...").trim() }
            .filter { it.isNotEmpty() }
    }

    /** 리셋부터 기본 설정, 프로토콜 찾기까지. */
    fun initialize(): ElmReply = lock.withLock {
        val z = command("ATZ", 4000)
        version = z.lines.firstOrNull { it.uppercase().contains("ELM") } ?: z.lines.lastOrNull().orEmpty()
        listOf("ATE0", "ATL0", "ATS0", "ATH1", "ATAT1").forEach { command(it) }
        command("ATSP0")
        currentHeader = null; currentRxFilter = null; currentTimeoutHex = null; flowControlHeader = null
        // 차와 통신해 봐야 프로토콜이 정해져요. 시동 꺼져 있으면 UNABLE TO CONNECT 가 날 수 있어요.
        val probe = command("0100", 12_000)
        refreshProtocol()
        probe
    }

    fun refreshProtocol(): ObdProtocol {
        val r = command("ATDPN")
        protocol = ObdProtocol.fromDpn(r.lines.firstOrNull().orEmpty())
        return protocol
    }

    fun batteryVoltage(): Double? = command("ATRV").lines.firstOrNull()?.trim()?.removeSuffix("V")?.toDoubleOrNull()

    /** CAN 송신 헤더 설정(같으면 생략) */
    fun setHeader(header: String) {
        if (currentHeader == header) return
        val r = command("ATSH $header")
        if (!r.lines.any { it.uppercase() == "OK" }) throw ElmException("헤더 설정 실패: $header (${r.lines})")
        currentHeader = header
    }

    /** ECU 찾기에서 알아낸 요청→응답 주소(현대·기아 +8 이 아닌 제조사용) */
    val rxMap: MutableMap<String, String> = java.util.concurrent.ConcurrentHashMap()
    /** 여러 PID 한 번에 묻기가 되는 차인지(처음엔 모름) */
    @Volatile var multiPidOk: Boolean? = null

    /** CAN 수신 필터·마스크(ATCF/ATCM): 여러 응답 주소를 한꺼번에 받을 때 */
    fun setRxMask(filter: String, mask: String) {
        val key = "mask:$filter/$mask"
        if (currentRxFilter == key) return
        command("ATCF $filter"); command("ATCM $mask")
        currentRxFilter = key
    }

    /** CAN 수신 필터. null 이면 기본(ATCRA)으로 되돌림 */
    fun setRxFilter(id: String?) {
        if (currentRxFilter == id) return
        if (id == null) command("ATCRA") else command("ATCRA $id")
        currentRxFilter = id
    }

    /** 응답 대기 시간(ATST, 4ms 단위) */
    fun setTimeout(ms: Int) {
        val v = (ms / 4).coerceIn(1, 255)
        val hex = "%02X".format(v)
        if (currentTimeoutHex == hex) return
        command("ATST $hex")
        currentTimeoutHex = hex
    }

    /** 일반 OBD 요청(기능 주소 7DF / 18DB33F1)로 되돌리기 */
    fun useFunctionalAddressing() {
        if (protocol.isCan) {
            setHeader(if (protocol.is29bit) "18DB33F1" else "7DF")
            setRxFilter(null)
        }
        setTimeout(profile.obdTimeoutMs)
    }

    /** 바이트 요청을 보내고 ECU별 메시지로 묶어서 돌려줘요 */
    fun request(hex: String, timeoutMs: Long = profile.commandTimeoutMs): Pair<ElmReply, List<EcuMessage>> {
        val r = command(hex, timeoutMs)
        if (!r.ok) return r to emptyList()
        return r to ResponseParser.parse(r.lines, protocol)
    }

    /**
     * CAN 버스 엿보기(ATMA, 읽기 전용). seconds 동안 들어온 프레임을 ID별로 모아요.
     * 싼 클론은 버퍼가 금방 차서(BUFFER FULL) 일부만 보일 수 있어요.
     */
    fun monitor(seconds: Double, filterId: String? = null): Map<String, Any?> = lock.withLock {
        if (filterId != null) command("ATCRA $filterId") else command("ATCRA")
        currentRxFilter = filterId
        val (lines, full) = listenRaw("ATMA", seconds)
        val byId = linkedMapOf<String, MutableList<String>>()
        val hl = if (protocol.is29bit) 8 else 3
        for (l in lines) if (l.length > hl) byId.getOrPut(l.substring(0, hl)) { mutableListOf() }.add(l.substring(hl))
        mapOf("seconds" to seconds, "frames" to lines.size, "bufferFull" to full,
            "ids" to byId.entries.sortedBy { it.key }.map { (id, d) -> mapOf("id" to id, "count" to d.size, "hz" to Math.round(d.size / seconds * 10) / 10.0, "last" to d.last(), "changing" to (d.distinct().size > 1)) })
    }

    /**
     * 듣기 명령(ATMA, ATMP xxxx 등)을 seconds 동안 돌리고, 아무 글자를 보내 멈춘 뒤
     * 16진수 줄만 (띄어쓰기 없이) 돌려줘요. 두 번째 값은 버퍼가 넘쳤는지.
     */
    fun listenRaw(startCmd: String, seconds: Double): Pair<List<String>, Boolean> = lock.withLock {
        trafficLog.add(">> $startCmd (${seconds}s)")
        transport.write((startCmd + "\r").toByteArray(Charsets.US_ASCII))
        val sb = StringBuilder(); val buf = ByteArray(1024)
        val end = System.currentTimeMillis() + (seconds * 1000).toLong()
        while (System.currentTimeMillis() < end) {
            val n = transport.read(buf, 100)
            if (n < 0) throw ElmException("어댑터 연결이 끊겼어요")
            for (k in 0 until n) sb.append((buf[k].toInt() and 0xFF).toChar())
        }
        transport.write("\r".toByteArray(Charsets.US_ASCII))   // 아무 글자나 보내면 멈춰요
        val tail = StringBuilder(); val stopEnd = System.currentTimeMillis() + 3000
        while (System.currentTimeMillis() < stopEnd) {
            val n = transport.read(buf, 100)
            if (n > 0) for (k in 0 until n) tail.append((buf[k].toInt() and 0xFF).toChar())
            if (tail.contains(">")) break
        }
        val all = sb.toString() + tail.toString()
        val lines = all.split('\r', '\n').map { it.trim().replace(" ", "") }
            .filter { l -> l.length > 3 && l.all { it.isDigit() || it.uppercaseChar() in 'A'..'F' } }
        trafficLog.add("<< ${lines.size}줄")
        lines to all.contains("BUFFER FULL")
    }

    /** 프로토콜을 직접 바꾼 뒤(예: J1939) 기억해 둔 헤더·필터·대기 시간을 잊어요 */
    fun forgetState() { currentHeader = null; currentRxFilter = null; currentTimeoutHex = null; flowControlHeader = null }

    fun close() { runCatching { transport.close() } }
}

/** 원본 송수신 기록(최근 N줄). AI에게 보여 주거나 디버깅용. */
class TrafficLog(private val max: Int = 400) {
    private val lines = ArrayDeque<String>()
    @Synchronized fun add(line: String) {
        tap?.let { runCatching { it(line) } }
        lines.addLast(line)
        while (lines.size > max) lines.removeFirst()
    }
    @Synchronized fun tail(n: Int): List<String> = lines.toList().takeLast(n)
    companion object {
        /** 앱의 현장 기록이 모든 통신 줄을 받아 파일로 남길 때 써요(PC 없이 문제 보내기) */
        @Volatile var tap: ((String) -> Unit)? = null
    }
}
