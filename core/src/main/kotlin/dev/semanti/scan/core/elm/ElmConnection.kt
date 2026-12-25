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
    J1939('A', "SAE J1939 CAN 250k", true, true),
    USER_B('B', "SAE J1939 CAN 500k", true, true),      // ATPB 42 01 로 맞춰 쓰는 사용자 프로토콜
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

/**
 * 수신 필터(ATCRA xxx)를 푸는 방법. 어댑터마다 되는 게 달라요.
 * 실차에서 본 v1.5 클론은 인자 없는 ATCRA 에 "?" 를 돌려줘서, 전체 스캔 뒤 필터가 마지막 ECU 주소에 걸린 채
 * 남아 센서데이터가 전부 NO DATA 였어요(현장 기록 2026-12-21). 그래서 되는 방법을 차례로 찾아 써요.
 */
enum class RxReset(val label: String) {
    CRA("ATCRA"),          // 정품 v1.4b 이상
    AR("ATAR"),            // 자동 수신으로 되돌리기(v1.2 이상)
    MASK("ATCF/ATCM"),     // OBD 응답 주소 범위(7E8~7EF)만 받는 마스크로 덮어쓰기
    PIN("ATCRA 7E8");      // 마지막 수단: 엔진 응답 주소만 받기

    companion object {
        fun of(name: String?): RxReset? = entries.firstOrNull { it.name == name }
    }
}

/** 표준 진단(고장코드·센서값·소거)을 주고받는 말 */
enum class Dialect(val label: String) {
    OBD("표준 OBD-II"),             // SAE J1979: 01·03·04·07·09
    WWH("WWH-OBD"),                 // ISO 27145: 유로6 대형차. 22 F4xx · 19 42 · 14
    J1939("J1939")                  // SAE J1939: 묻지 않아도 방송하는 값과 DM1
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
    /** 표준 진단을 어떤 말로 주고받는지. 승용차는 OBD, 유로6 대형차는 WWH-OBD, 방송만 하는 대형차는 J1939 */
    @Volatile var dialect: Dialect = Dialect.OBD
    /** J1939 를 듣는 중이면 그 방식. 듣기와 묻기를 다른 화면이 번갈아 쓸 때 제 방식으로 돌아오는 데 써요 */
    @Volatile var listening: ObdProtocol? = null
    /** 대형 상용차로 붙었으면 그때 알아낸 통신 방법. 승용차면 null */
    @Volatile var truck: dev.semanti.scan.core.heavy.TruckLink? = null
    /** 듣기만 하는 연결(테슬라). 켜 두면 차로 나가는 물음은 어느 화면이나 AI 가 보내도 여기서 막혀요. 진단기 설정 명령만 지나가요 */
    @Volatile var listenOnly = false
    /** 이 차의 제조사(알면). 제어기에 고장코드를 묻는 방법이 제조사마다 달라요 */
    @Volatile var maker: dev.semanti.scan.core.vehicle.Brand? = null
    /** 표준 OBD 가 통한 통신 방식. 제어기는 주소 길이가 다른 CAN 을 쓰기도 해서, 제어기에 물은 뒤 여기로 돌아와요 */
    @Volatile var home: ObdProtocol? = null; private set
    /** 제어기마다 지난번에 통한 고장코드 읽기 방법([dev.semanti.scan.core.uds.UdsService.readDtcs]) */
    val dtcWays: MutableMap<String, String> = java.util.concurrent.ConcurrentHashMap()
    /** 열어 둔 진단 세션("7E0:03")과 마지막으로 쓴 시각. 5초쯤 안 물으면 제어기가 스스로 닫아요 */
    val sessions: MutableMap<String, Long> = java.util.concurrent.ConcurrentHashMap()
    val header: String? get() = currentHeader
    /** 이 연결에서 차가 한 번이라도 답했는지. 키를 끈 채 붙으면 어댑터만 답하고 이건 false 예요 */
    @Volatile var heard = false; private set
    /** 승용차의 통신 방식을 아직 모르는지. 키를 끈 채 붙은 연결이 그래요 */
    val busUnknown get() = truck == null && !raw && (protocol == ObdProtocol.AUTO || protocol == ObdProtocol.UNKNOWN)
    /** 통신 방식을 찾다가 답을 못 받은 때. 답 없는 차에 물을 때마다 어댑터가 5~12초씩 다시 찾아서, 잠깐은 또 묻지 않아요 */
    @Volatile private var missedAt = 0L
    private val justMissed get() = System.currentTimeMillis() - missedAt < 2_000
    /** 차가 답하는지. 통신 방식을 모르면 지금 찾아요(방금 못 찾았으면 또 기다리지 않아요) */
    fun awake(): Boolean = !busUnknown || !justMissed && findCar()
    /** 지금 설정돼 있는 송신 헤더(ATSH)와 수신 필터(ATCRA) — 같은 걸 또 보내지 않으려고 기억해요 */
    private var currentHeader: String? = null
    private var currentPriority: String? = null    // 29비트 ID 의 맨 앞 바이트(ATCP)
    /** CAN 프레임을 다듬지 않고 그대로 주고받는 상태(ATCAF0). J1939 를 들을 때만 켜요 */
    var raw = false; private set
    /** 흐름 제어(ATFCSH…)를 맞춰 둔 요청 주소 — 같은 제어기에 연달아 물을 때 다시 보내지 않아요 */
    var flowControlHeader: String? = null
    /** 어댑터가 지금 우리가 정한 주소로 흐름 제어를 보내는지(ATFCSM1). 주소를 잊어도(프로토콜 바꾸기 등) 이 설정은 어댑터에 남아 있어요 */
    private var fcUser = false
    /** 흐름 제어 내용(ATFCSD 300000)을 이미 넣어 뒀는지. 제어기를 바꿀 때마다 다시 넣지 않아요 */
    private var fcData = false
    /** 이 제어기로 흐름 제어를 보내게 맞춰요. 처음에는 세 줄, 다음 제어기부터는 주소 한 줄 */
    fun flowTo(tx: String) {
        if (flowControlHeader == tx) return
        val data = fcData; val on = fcUser
        setting("ATFCSH $tx"); if (!data) setting("ATFCSD 300000"); if (!on) setting("ATFCSM1")
        flowControlHeader = tx
    }
    private var currentRxFilter: String? = null
    private var currentTimeoutHex: String? = null
    private var currentAdaptive: Boolean? = null
    /** 리셋(ATZ) 뒤로 수신 필터를 한 번도 안 건드렸으면 true — 풀 것도 없어요 */
    private var rxPristine = false
    /** 마지막 필터 설정 뒤에 '풀기'를 이미 보냈는지(같은 걸 또 보내지 않으려고) */
    private var rxCleared = false
    /** OBD 응답을 막는 필터를 방금 풀었고 아직 응답을 못 봤는지 — 응답이 오면 그 방법이 통한다는 증거, 안 오면 의심 */
    private var rxProofPending = false
    private var rxReset: RxReset? = null
    private val rxResetRefused = mutableSetOf<RxReset>()   // "?" 를 돌려준 방법
    private var noDataRun = 0
    private var repairHoldUntil = 0L
    /** 지금 쓰는 '필터 풀기' 방법이 실제 응답으로 확인됐는지 */
    @Volatile var rxResetVerified = false
        private set
    /** 맞춤값이 연결 중에 바뀌면(필터 푸는 방법을 알아냈을 때) 앱이 저장하게 알려요 */
    @Volatile var onProfileChanged: ((AdapterProfile) -> Unit)? = null

    val log: TrafficLog get() = trafficLog

    fun <T> exclusive(block: ElmConnection.() -> T): T = lock.withLock { block() }

    /** 진단기를 뽑았거나 무선이 끊겨서 더는 쓸 수 없는 연결인지 */
    @Volatile var dead = false; private set
    private fun send(b: ByteArray) = try { transport.write(b) } catch (x: Exception) { dead = true; throw ElmException("어댑터 연결이 끊겼어요") }

    /** 답을 기다리다 포기한 명령이 있는지. 뒤늦게 온 답을 다음 명령의 답으로 읽으면 그 뒤가 전부 어긋나요 */
    private var overdue = false
    /** 끝 표시('>')를 못 받고 넘어간 명령이 있는지. 뒤늦게 오면 다음 답과 섞이니까 먼저 비워요 */
    private var missedPrompt = false
    /** 이 연결에서 답이 깨져 다시 물은 횟수. 한 번이라도 있으면 글자를 흘리는 연결이에요 */
    @Volatile var hurts = 0; private set
    /** 바로 앞 물음의 답이 다시 물어도 끝내 온전하지 않았는지. 그럴 땐 '없음'이 아니라 '모름'이에요 */
    @Volatile var torn = false; private set
    /** 다시 물어도 계속 깨진 물음이 몇 번 잇달았는지. 차가 꺼졌거나 선이 빠진 거라 더 되묻지 않아요 */
    private var badRun = 0
    private var style = LineStyle()
    /** 되돌려 적기(에코)를 꺼 뒀는지. 껐는데 다시 보이면 어댑터가 저절로 다시 켜진 거예요(시동 걸 때 전압이 떨어지면 그래요) */
    private var echoAsked = false; private var echoOff = false; private var revives = 0
    @Volatile var lost = false; private set
    /** 아직 찾는 중이면 멈추게 하고(ELM 은 아무 글자나 받으면 멈춰요) 뒤늦은 답은 버려요 */
    private fun settle() {
        overdue = false
        send(" ".toByteArray(Charsets.US_ASCII))
        val buf = ByteArray(512); val sb = StringBuilder(); val end = System.currentTimeMillis() + 1_500
        while (System.currentTimeMillis() < end && '>' !in sb) {
            val n = transport.read(buf, 100); if (n < 0) { dead = true; throw ElmException("어댑터 연결이 끊겼어요") }
            for (k in 0 until n) sb.append((buf[k].toInt() and 0xFF).toChar())
        }
        while (transport.read(buf, 30) > 0) { /* 남은 글자 */ }
        trafficLog.add("== 늦은 답 정리: " + sb.toString().filter { it >= ' ' }.take(60))
    }

    /** 통신 방식을 찾는 데 주는 시간 */
    var searchMs = 15_000L
    /** 어댑터가 통신 방식부터 찾아야 하는 요청. 안 맞는 방식까지 다 해 보느라 너무 길어지면 멈추고 '답 없음'으로 봐요 */
    fun search(hex: String): ElmReply = try { command(hex, searchMs) } catch (_: ElmTimeout) { ElmReply(hex, listOf("UNABLE TO CONNECT"), "", searchMs) }

    /** 명령 하나 보내고 '>' 까지 받기. quiet 면 잘된 것은 통신 기록에 남기지 않아요(5초마다 하는 연결 확인이 기록을 채우지 않게) */
    fun command(cmd: String, timeoutMs: Long = profile.commandTimeoutMs, quiet: Boolean = false): ElmReply = lock.withLock {
        if (listenOnly && !Regex("^\\s*(AT|ST).*", RegexOption.IGNORE_CASE).matches(cmd)) throw ElmException(LISTEN_ONLY)
        if (overdue) settle()
        if (missedPrompt) { missedPrompt = false; val b = ByteArray(256); while (transport.read(b, 30) > 0) { /* 뒤늦게 온 '>' */ } }
        val start = System.nanoTime()
        // 리셋·기본값·프로토콜 바꾸기·흐름 제어 명령 뒤에는 흐름 제어 설정을 다시 보내야 해요
        cmd.uppercase().replace(" ", "").let { u ->
            if (u == "ATZ" || u == "ATD" || u == "ATWS" || u == "ATPC" || u.startsWith("ATSP") || u.startsWith("ATTP") || u.startsWith("ATFC")) flowControlHeader = null
        }
        if (!quiet) trafficLog.add(">> $cmd")
        send((cmd + "\r").toByteArray(Charsets.US_ASCII))
        val sb = StringBuilder()
        val buf = ByteArray(512)
        val deadline = System.currentTimeMillis() + timeoutMs; var heardAt = 0L; val restart = cmd.trim().uppercase().let { it == "ATZ" || it == "ATWS" }
        while (true) {
            val left = deadline - System.currentTimeMillis()
            // 어댑터는 답을 다 적으면 빈 줄과 '>' 로 끝내요. 빈 줄까지 왔는데 '>' 만 빠졌으면 몇 초씩 기다리지 않고 넘어가요
            if (heardAt != 0L && !restart && System.currentTimeMillis() - heardAt > 400 && sb.endsWith("\r\r") && sb.any { it > ' ' }) { missedPrompt = true; hurts++; trafficLog.add("== 끝 표시가 빠졌지만 답은 다 왔어요"); break }
            if (left <= 0) {
                trafficLog.add((if (quiet) ">> $cmd " else "") + "<< (시간 초과) ${sb.toString().trim()}")
                overdue = true
                throw ElmTimeout("어댑터 응답 시간 초과: $cmd")
            }
            val n = transport.read(buf, minOf(left, 200))
            if (n < 0) { dead = true; throw ElmException("어댑터 연결이 끊겼어요") }
            if (n == 0) continue
            heardAt = System.currentTimeMillis()
            for (k in 0 until n) {
                val b = buf[k].toInt() and 0xFF
                if (b == 0) continue
                sb.append(b.toChar())
            }
            if (sb.indexOf(">") >= 0) break
        }
        val raw = if (missedPrompt) sb.toString() else sb.substring(0, sb.lastIndexOf(">"))
        val lines = clean(raw, cmd)
        val back = raw.split('\r', '\n').any { it.replace(" ", "").uppercase() == cmd.replace(" ", "").uppercase() }
        // 에코 끄기를 못 알아듣는 어댑터도 있으니, 정말 꺼진 걸 본 뒤부터만 믿어요
        if (echoAsked && !echoOff && !back && cmd.length >= 4 && lines.isNotEmpty() && !cmd.uppercase().startsWith("ATE")) echoOff = true
        if (rebooted(raw, cmd, back)) { lost = true; trafficLog.add("== 진단기가 저절로 다시 켜진 것 같아요") }
        val elapsed = (System.nanoTime() - start) / 1_000_000
        if (!quiet) trafficLog.add("<< " + lines.joinToString(" | ") + "  (${elapsed}ms)")
        val c = cmd.replace(" ", "").uppercase()
        track(c)
        ElmReply(cmd, lines, raw, elapsed).also { if (!heard && it.ok && lines.isNotEmpty() && c.length >= 2 && c.all { ch -> ch in '0'..'9' || ch in 'A'..'F' }) heard = true }
    }

    /** 어댑터 상태를 바꾸는 명령을 누가 보내든(맞춤·도구 포함) 기억해 둔 상태가 어긋나지 않게 따라가요 */
    private fun track(c: String) {
        when {
            c == "ATZ" || c == "ATD" || c == "ATWS" -> {
                echoAsked = false; echoOff = false; lost = false; style = LineStyle(); currentHeader = null; currentPriority = null; currentRxFilter = null; currentTimeoutHex = null; currentAdaptive = null
                rxPristine = true; rxCleared = false; rxProofPending = false; noDataRun = 0; raw = false; fcUser = false; fcData = false
            }
            c.startsWith("ATCRA") && c.length > 5 || c.startsWith("ATCF") || c.startsWith("ATCM") -> { rxPristine = false; rxCleared = false; rxProofPending = false }
            c.startsWith("ATFCSM") -> fcUser = !c.endsWith("0")
            c.startsWith("ATFCSD") -> fcData = c == "ATFCSD300000"
            c == "ATE0" -> echoAsked = true; c == "ATE1" -> { echoAsked = false; echoOff = false }
            c == "ATAT1" -> currentAdaptive = true
            c.startsWith("ATAT") -> currentAdaptive = if (c == "ATAT0") false else null
        }
    }

    private fun accepted(r: ElmReply) = r.lines.any { it.trim().uppercase() == "OK" }

    /** 설정 명령 하나. 어댑터는 OK 나 "?" 로 답해요. 그 답이 깨졌으면 다시 보내요(같은 설정을 두 번 해도 달라지는 게 없어요) */
    fun setting(cmd: String, timeoutMs: Long = profile.commandTimeoutMs): ElmReply {
        var r = command(cmd, timeoutMs); var n = 0
        while (n < 2 && r.lines.none { it.trim().uppercase() == "OK" || it.trim() == "?" } && r.lines.all { l -> l.trim().length <= 2 || ElmReply.ERRORS.any { it in l.uppercase() } }) { n++; hurts++; r = command(cmd, timeoutMs) }
        return r
    }

    /** 어댑터가 시키지도 않았는데 다시 켜진 흔적: 꺼 둔 에코가 돌아왔거나, 켜질 때 하는 인사가 답에 섞였어요 */
    private fun rebooted(raw: String, cmd: String, back: Boolean): Boolean {
        val c = cmd.replace(" ", "").uppercase(); if (!echoOff || revives > 8 || c == "ATZ" || c == "ATWS" || c == "ATD" || c == "ATI") return false
        val u = raw.uppercase()
        return "LV RESET" in u || Regex("ELM327 ?V").containsMatchIn(u) || c.length >= 4 && back
    }

    /** 저절로 다시 켜진 어댑터에 조금 전 설정을 그대로 다시 넣어요. 안 그러면 주소도 헤더도 없이 물어서 남은 제어기가 전부 '응답 없음'이 돼요 */
    fun revive(): Unit = lock.withLock {
        if (!lost) return@withLock
        val h = currentHeader; val f = currentRxFilter; val t = currentTimeoutHex; val slow = currentAdaptive == false; val p = protocol; val fc = flowControlHeader.takeIf { fcUser }; val r = raw; val x = exact; val hm = home
        trafficLog.add("== [되살리기] 설정을 다시 넣어요"); hurts++; revives++
        track("ATZ")
        for (i in 0 until 2) { listOf("ATE0", "ATL0", "ATS0", "ATH1", "ATAT1").forEach { runCatching { setting(it) } }; if (!lost) break; lost = false }
        lost = false; currentAdaptive = true; rxPristine = true; exact = false
        if (p != ObdProtocol.UNKNOWN && p != ObdProtocol.AUTO) {
            if (p == ObdProtocol.USER_B) command("ATPB 42 01")
            setting("ATSP${p.code}"); protocol = p; home = hm
            if (!p.isCan) { command("ATAL"); return@withLock }        // K라인은 제어기를 깨우는 것부터라, 다음에 묻는 쪽이 다시 열어요
            if (r) { raw = false; enterRaw(p); if (x) exactLength(true) }
            if (h != null) setHeader(h)
            if (f != null) { if (f.startsWith("mask:")) f.drop(5).split('/').let { setRxMask(it[0], it[1]) } else if (f.startsWith("raw:")) f.drop(4).split('/').let { rawFilter(it[0], it[1]) } else setRxFilter(f) }
            if (fc != null) flowTo(fc)
        }
        if (t != null) { setting("ATST $t"); currentTimeoutHex = t }
        if (slow) setAdaptiveTiming(false)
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

    /**
     * 첫인사: 어댑터를 리셋하고 버전을 받아요. 갓 붙은 클론은 첫 글자를 흘리기도 하고, 앞 연결이 남긴 것(덜 적힌 명령, 하던 일)에 걸려 엉뚱한 답을 하기도 해요.
     * 그럴 땐 남은 것을 털고 두 번 더 해요
     */
    fun hello(): String = lock.withLock {
        var said = ""
        for (i in 0 until 3) {
            if (i > 0) flushLine()
            val z = try { command("ATZ", if (i < 2) 2_500 else 4_000) } catch (_: ElmTimeout) { continue }
            z.lines.firstOrNull { it.uppercase().contains("ELM") }?.let { return@withLock it.trim() }
            z.lines.joinToString(" ").trim().ifBlank { null }?.let { said = it }
        }
        // 이름에 ELM 이 없는 호환 어댑터도 있어요. 설정 명령을 알아들으면 그대로 써요
        if (said.isNotEmpty() && said != "?" && accepted(command("ATE0"))) return@withLock said
        throw ElmException(if (said.isEmpty()) "붙었지만 진단기가 답하지 않아요. 뽑았다가 다시 꽂고, 다른 앱이 쓰고 있지 않은지 봐 주세요" else "ELM327 진단기가 아닌 것 같아요 ($said)")
    }
    /** 덜 적힌 줄을 끝내고 밀린 답을 다 버려요. 줄바꿈만 보내면 앞 명령을 되풀이하는 어댑터가 있어서, 아무 일도 안 하는 "AT" 를 보내요 */
    private fun flushLine() {
        overdue = false; send("AT\r".toByteArray(Charsets.US_ASCII))
        val buf = ByteArray(512); val end = System.currentTimeMillis() + 1_500; var still = 0
        while (System.currentTimeMillis() < end && still < 4) { val n = transport.read(buf, 100); if (n < 0) { dead = true; throw ElmException("어댑터 연결이 끊겼어요") }; if (n == 0) still++ else still = 0 }
    }

    /** 리셋과 기본 설정만. 차에는 아직 아무것도 보내지 않아요 */
    fun reset(): Unit = lock.withLock {
        version = hello()
        listOf("ATE0", "ATL0", "ATS0", "ATH1", "ATAT1").forEach { setting(it) }
        currentAdaptive = true
    }

    /** 통신 방식을 직접 고르기(ATSP). 기억해 둔 헤더·필터는 잊어요 */
    fun select(p: ObdProtocol): Boolean = lock.withLock {
        leaveRaw()
        if (!accepted(setting("ATSP${p.code}"))) return@withLock false
        forgetState(); protocol = p; true
    }

    /**
     * 제어기 주소 길이에 맞는 CAN 방식으로 바꿔요(승용차). 속도는 이 차에서 통한 것 그대로예요.
     * 표준 OBD 는 11비트인데 제어기는 29비트인 차(볼보·GM·폭스바겐 전기차 등)가 있고, 표준 OBD 만 K라인인 차도 있어요.
     */
    fun tune(x29: Boolean) {
        if (lost) revive()
        val slow = (home ?: protocol).let { it == ObdProtocol.CAN_11_250 || it == ObdProtocol.CAN_29_250 }
        val want = if (x29) (if (slow) ObdProtocol.CAN_29_250 else ObdProtocol.CAN_29_500) else if (slow) ObdProtocol.CAN_11_250 else ObdProtocol.CAN_11_500
        if (protocol != want && !select(want)) throw ElmException("어댑터가 ${want.label} 을 지원하지 않아요")
    }
    /** 표준 OBD 가 통한 방식으로 돌아가요 */
    private fun goHome() { home?.let { if (truck == null && protocol != it) select(it) } }

    /**
     * J1939 처럼 진단용이 아닌 CAN 프레임을 그대로 주고받게 바꿔요. 29비트 CAN(250k·500k)과, 확장 주소·TP 2.0 을 쓰는 11비트 차에서 써요.
     * 어댑터가 ISO-TP 로 풀려고 들면 방송 프레임이 "<DATA ERROR" 로 깨져 나와서 ATCAF0 이 필요해요.
     */
    fun enterRaw(p: ObdProtocol): Boolean = lock.withLock {
        if (lost) revive()
        if (protocol != p && !select(p)) return@withLock false
        if (!raw) {
            if (!accepted(setting("ATCAF0"))) return@withLock false
            runCatching { command("ATCFC0") }; raw = true
        }
        true
    }

    /** 다시 진단(ISO-TP) 모드로 */
    fun leaveRaw(): Unit = lock.withLock {
        if (!raw) return@withLock
        setting("ATCAF1"); runCatching { command("ATCFC1"); command("ATV0") }
        raw = false; exact = false; forgetState()
    }

    /** 데이터 길이를 준 만큼만(ATV1) 보낼지, 늘 8바이트로 채울지(ATV0). 날것 모드에서만 써요 */
    private var exact = false
    fun exactLength(on: Boolean) { if (raw && exact != on) { command(if (on) "ATV1" else "ATV0"); exact = on } }

    /** 29비트 ID 로 듣는 범위(ATCF/ATCM). 어댑터가 못 하면 false */
    fun rawFilter(filter: String, mask: String): Boolean {
        val key = "raw:$filter/$mask"
        if (currentRxFilter == key) return true
        val ok = accepted(setting("ATCF $filter")) && accepted(setting("ATCM $mask"))
        currentRxFilter = if (ok) key else null
        return ok
    }

    /** 리셋부터 기본 설정, 프로토콜 찾기까지. */
    fun initialize(): ElmReply = lock.withLock { reset(); probe() }

    /** 통신 방식을 어댑터가 알아서 찾게 하기(승용차) */
    fun probe(): ElmReply = lock.withLock {
        command("ATSP0")
        currentHeader = null; currentRxFilter = null; currentTimeoutHex = null; currentAdaptive = true; flowControlHeader = null
        rxPristine = true   // ATSP 는 필터를 건드리지 않아요
        // 차와 통신해 봐야 프로토콜이 정해져요. 시동 꺼져 있으면 UNABLE TO CONNECT 가 날 수 있어요.
        val probe = search("0100")
        refreshProtocol()
        probe
    }

    /**
     * 차와 통신 다시 찾기(승용차). 키를 끈 채 붙었다가 나중에 켠 경우에 불러요.
     * 어댑터의 자동 찾기(0100)에 답이 없으면, 표준 OBD 를 안 하는 차(일부 전기차)일 수 있어서 CAN 500k 로 두고 제어기에 직접 물어봐요.
     * @param units 그때 물어볼 제어기(11bit 요청 주소)
     * @param auto false 면 자동 찾기는 방금 해 봤으니 건너뛰어요
     */
    fun findCar(units: List<Int> = UNITS, auto: Boolean = true): Boolean = lock.withLock {
        if (auto) {
            // 제어기 하나에 맞춰 둔 주소·필터가 남아 있으면 엉뚱한 곳에 묻게 돼요
            if (currentHeader != null) runCatching { command("ATSH 7DF") }
            runCatching { setRxFilter(null) }
            val r = runCatching { probe() }.getOrNull(); if (r?.ok == true && r.lines.isNotEmpty()) { guessBus(r.lines); return@withLock true }
        }
        missedAt = System.currentTimeMillis()
        if (units.isEmpty() || !profile.extendedDiagnostics || !runCatching { select(ObdProtocol.CAN_11_500) }.getOrDefault(false)) return@withLock false
        home = ObdProtocol.CAN_11_500
        val hit = units.any { tx -> runCatching {
            val rx = "%03X".format(tx + 8)
            setHeader("%03X".format(tx)); setRxFilter(rx); setTimeout(profile.obdTimeoutMs)
            request("3E00").second.any { it.source.equals(rx, true) }
        }.getOrDefault(false) }
        // 못 찾았으면 자동 찾기로 돌려놔요. 키를 켠 뒤 다시 물으면 어댑터가 찾아요
        if (!hit) { home = null; runCatching { command("ATSH 7DF"); setRxFilter(null); command("ATSP0"); forgetState(); protocol = ObdProtocol.AUTO } }
        hit
    }

    /** 아까 답하던 차가 지금도 답하는지(그사이 키를 껐는지). 찾아 둔 통신 방식은 그대로 두고 물어만 봐요. 표준 OBD 를 안 하는 차는 제어기에 직접 물어요 */
    fun answers(units: List<Int> = UNITS): Boolean = lock.withLock {
        if (busUnknown) return@withLock findCar()
        for (i in 0 until 2) if (runCatching { useFunctionalAddressing(); request("0100").second.isNotEmpty() }.getOrDefault(false)) return@withLock true
        if (!protocol.isCan || protocol.is29bit || !profile.extendedDiagnostics) return@withLock false
        units.any { tx -> runCatching { val rx = "%03X".format(tx + 8); setHeader("%03X".format(tx)); setRxFilter(rx); request("3E00").second.any { it.source.equals(rx, true) } }.getOrDefault(false) }
            .also { runCatching { useFunctionalAddressing() } }
    }

    /** 통신 방식 번호(ATDPN)를 제대로 안 알려 주는 어댑터: 응답 머리글 모양으로 알아봐요 */
    private fun guessBus(lines: List<String>) {
        if (!busUnknown) return
        val l = lines.map { it.replace(" ", "").uppercase() }
        if (l.any { Regex("7E[89A-F]0[0-9A-F][4-7].*").matches(it) }) protocol = ObdProtocol.CAN_11_500 else if (l.any { it.startsWith("18DAF1") }) protocol = ObdProtocol.CAN_29_500
        if (!busUnknown) home = protocol
    }

    fun refreshProtocol(): ObdProtocol {
        // "A6" 에서 한 글자만 빠져도 "A"(J1939)로 읽혀요. 두 번 같게 나올 때까지 물어요
        var said = command("ATDPN").lines.firstOrNull().orEmpty().trim()
        for (i in 0 until 4) { val again = command("ATDPN").lines.firstOrNull().orEmpty().trim(); if (again == said && said.isNotEmpty()) break; said = again }
        protocol = ObdProtocol.fromDpn(said)
        home = protocol.takeIf { truck == null && it != ObdProtocol.AUTO && it != ObdProtocol.UNKNOWN }
        return protocol
    }

    /** 어댑터가 잰 전압. "12.7V" 에서 글자가 빠지면 "127V"·"2.7V" 가 되니, 모양이 이상하거나 있을 법하지 않은 값이면 다시 재요 */
    fun batteryVoltage(quiet: Boolean = false): Double? {
        var last: Double? = null
        for (i in 0 until 3) {
            val v = command("ATRV", quiet = quiet).lines.firstOrNull()?.trim()?.uppercase()?.let { VOLT.matchEntire(it) }?.groupValues?.get(1)?.toDoubleOrNull() ?: continue
            if (v in 6.0..32.0 || last != null && kotlin.math.abs(v - last) < 0.6) return v
            last = v
        }
        return last
    }

    /** CAN 송신 헤더 설정(같으면 생략) */
    fun setHeader(header: String) {
        if (currentHeader == header) return
        // 29비트 ID 8자리를 ATSH 한 번에 받는 건 v2 부터예요. 클론(v1.5)은 "?" 를 돌려주니 맨 앞 바이트(ATCP)와 나머지(ATSH)로 나눠 보내요
        if (header.length == 8) {
            val cp = header.substring(0, 2)
            val ok = (currentPriority == cp || accepted(setting("ATCP $cp"))) && accepted(setting("ATSH ${header.substring(2)}"))
            if (ok) { currentPriority = cp; currentHeader = header; return }
        }
        val r = setting("ATSH $header")
        if (!r.lines.any { it.uppercase() == "OK" }) throw ElmException("헤더 설정 실패: $header (${r.lines})")
        currentHeader = header
    }

    /** ECU 찾기에서 알아낸 요청→응답 주소(현대·기아 +8 이 아닌 제조사용) */
    val rxMap: MutableMap<String, String> = java.util.concurrent.ConcurrentHashMap()
    /** 여러 PID 한 번에 묻기가 되는 차인지(처음엔 모름) */
    @Volatile var multiPidOk: Boolean? = null
    /** 물어서는 안 나오고 J1939 방송에서만 나오는 항목(상용차) */
    @Volatile var busKeys: Set<String> = emptySet()
    /** 이 차가 실제로 값을 주는 표준 항목(연결당 한 번 확인) */
    @Volatile var liveDefs: List<dev.semanti.scan.core.obd.PidDef>? = null
    /** 과급이 센 엔진처럼 표준 배율로는 값이 넘치는 차가 스스로 알려 준 배율(PID 4F·50). 항목 이름 → 곱할 수. null 이면 아직 안 물어봄 */
    @Volatile var pidScale: Map<String, Double>? = null
    /** 엔진 ECU 에 물어본 엔진 형식(연결당 한 번): PID 51 연료 종류, PID 01 의 압축착화(디젤) 표시 */
    @Volatile var engineProbed = false
    @Volatile var obdFuelType: Int? = null
    @Volatile var compressionIgnition: Boolean? = null

    /** CAN 수신 필터·마스크(ATCF/ATCM): 여러 응답 주소를 한꺼번에 받을 때 */
    fun setRxMask(filter: String, mask: String) {
        val key = "mask:$filter/$mask"
        if (currentRxFilter == key) return
        setting("ATCF $filter"); setting("ATCM $mask")
        currentRxFilter = key
    }

    /** CAN 수신 필터. null 이면 기본(OBD 응답을 다 받는 상태)으로 되돌림 */
    fun setRxFilter(id: String?) {
        if (id == null) {
            if (currentRxFilter == null && (rxPristine || rxCleared)) return   // 이미 풀려 있어요
            clearRxFilter()
            return
        }
        if (currentRxFilter == id) return
        setting("ATCRA $id")
        currentRxFilter = id
    }

    private fun functionalHeader() = if (protocol.is29bit) "18DB33F1" else "7DF"

    /** 이 필터가 걸려 있으면 표준 OBD 응답(11bit 7E8~7EF, 29bit 18DAF1xx)이 안 들어오는지 */
    private fun blocksObd(filter: String?): Boolean {
        if (filter == null || filter.startsWith("mask:")) return false
        val v = filter.toLongOrNull(16) ?: return false
        return if (filter.length > 3) (v and 0x1FFFFF00L) != 0x18DAF100L else v !in 0x7E8L..0x7EFL
    }

    private fun resetOrder(): List<RxReset> =
        (listOfNotNull(rxReset ?: RxReset.of(profile.rxReset)) + RxReset.entries).distinct().filter { it !in rxResetRefused }

    /** 한 가지 방법으로 필터 풀기. 어댑터가 "?" 로 거절하면 false */
    private fun applyRxReset(m: RxReset, all: Boolean = false): Boolean {
        val x29 = protocol.is29bit
        val ok = when (m) {
            RxReset.CRA -> accepted(setting("ATCRA"))
            RxReset.AR -> accepted(setting("ATAR"))
            // 표준 OBD 응답 주소만(11bit 7E8~7EF, 29bit 18DAF1xx). 버스 엿보기(all)는 전부 받기
            RxReset.MASK -> when {
                all -> accepted(setting(if (x29) "ATCF 00000000" else "ATCF 000")) && accepted(setting(if (x29) "ATCM 00000000" else "ATCM 000"))
                x29 -> accepted(setting("ATCF 18DAF100")) && accepted(setting("ATCM 1FFFFF00"))
                else -> accepted(setting("ATCF 7E8")) && accepted(setting("ATCM 7F8"))
            }
            RxReset.PIN -> if (all) return false else accepted(setting(if (x29) "ATCRA 18DAF110" else "ATCRA 7E8"))
        }
        if (!ok) rxResetRefused += m
        return ok
    }

    /** 걸려 있는 수신 필터를 풀어요. 어댑터가 받아 주는 첫 방법을 쓰고, 실제로 풀렸는지는 다음 응답으로 확인해요 */
    private fun clearRxFilter(all: Boolean = false) {
        val blocked = blocksObd(currentRxFilter)
        for (m in resetOrder()) {
            if (!applyRxReset(m, all)) continue
            if (rxReset != m) { rxReset = m; rxResetVerified = m.name == profile.rxReset }
            break
        }
        currentRxFilter = null
        rxCleared = !all            // 전부 받기(버스 엿보기)는 OBD 기본 상태가 아니라 다음에 다시 풀어요
        rxProofPending = !all && blocked
        if (rxProofPending) repairHoldUntil = 0
    }

    /**
     * 기능 주소(7DF) 요청의 결과를 알려 주면, 응답이 없을 때 "필터가 안 풀려서"인지 확인하고 고쳐요.
     * true 를 돌려주면 고쳤으니 같은 요청을 한 번 더 보내 보세요.
     * - 아직 확인 안 된 방법으로 푼 직후 응답이 없으면: 0100(모든 OBD 차가 답함)으로 방법을 하나씩 시험
     * - 그 밖에 5번 연속 응답이 없으면: 어댑터가 혼자 리셋됐을 수 있어 기본 설정부터 다시 걸고 시험
     * - 어떤 방법으로도 0100 이 안 오면 차가 꺼진 것(IG OFF)으로 보고 잠깐 쉬어요
     */
    fun noteFunctionalReply(gotData: Boolean): Boolean = lock.withLock {
        if (gotData) {
            noDataRun = 0
            if (rxProofPending) {
                rxProofPending = false
                if (!rxResetVerified) { rxResetVerified = true; rememberRxReset() }
            }
            return@withLock false
        }
        noDataRun++
        if (!protocol.isCan || System.currentTimeMillis() < repairHoldUntil) return@withLock false
        val suspect = rxProofPending && !rxResetVerified
        if (!suspect && noDataRun < 5) return@withLock false
        repairFunctional(reinit = !suspect)
    }

    private fun probe0100(): Boolean {
        val wwh = dialect == Dialect.WWH
        // 답이 깨져서 못 알아본 것을 '이 방법은 안 통함'으로 적어 두면 다음 연결까지 틀려요. 깨졌으면 한 번 더 물어요
        for (i in 0 until 2) {
            val g = runCatching { take(command(if (wwh) "22F400" else "0100")) }.getOrNull() ?: return false
            if (g.whole.any { it.data.size >= 2 && (it.data[0].toInt() and 0xFF) == (if (wwh) 0x62 else 0x41) }) return true
            if (!g.shaky) return false
        }
        return false
    }

    private fun repairFunctional(reinit: Boolean): Boolean {
        trafficLog.add("== [필터] 차가 답이 없어요 → 수신 필터를 다시 맞춰 봐요" + if (reinit) " (어댑터 기본 설정부터)" else "")
        if (reinit) listOf("ATE0", "ATL0", "ATS0", "ATH1", "ATAT1").forEach { runCatching { command(it) } }
        currentHeader = null; currentTimeoutHex = null
        runCatching { setHeader(functionalHeader()) }
        setTimeout(profile.obdTimeoutMs)
        val proofable = rxProofPending
        var first = true
        for (m in resetOrder()) {
            if (!applyRxReset(m)) continue
            if (!probe0100()) { first = false; continue }
            rxReset = m; currentRxFilter = null; rxCleared = true; rxProofPending = false; noDataRun = 0
            // 막힌 필터를 이 방법으로 풀자 응답이 왔거나, 앞 방법으로는 안 오다가 이 방법에서 왔으면 '통하는 방법'으로 기억해요
            if (proofable || !first) { rxResetVerified = true; rememberRxReset() }
            // 처음 방법 그대로 0100 이 온다면 필터 탓이 아니에요(그 항목을 차가 지원 안 함) — 한동안 다시 안 봐요
            if (first) repairHoldUntil = System.currentTimeMillis() + 60_000
            trafficLog.add("== [필터] ${m.label} 로 풀고 0100 응답 확인")
            return !first || reinit
        }
        // 어느 방법으로도 차가 답하지 않음: 시동·IG 가 꺼졌을 가능성이 커요. 받아 주는 첫 방법으로 돌려놓고 잠깐 쉬어요
        resetOrder().firstOrNull { applyRxReset(it) }?.let { rxReset = it }
        noDataRun = 0; currentRxFilter = null; rxCleared = true; rxProofPending = proofable
        repairHoldUntil = System.currentTimeMillis() + 15_000
        trafficLog.add("== [필터] 어느 방법으로도 0100 응답이 없어요 (시동·IG 확인)")
        return false
    }

    private fun rememberRxReset() {
        val m = rxReset ?: return
        if (profile.rxReset == m.name) return
        profile = profile.copy(rxReset = m.name)
        onProfileChanged?.let { cb -> runCatching { cb(profile) } }
    }

    /**
     * 어댑터 맞춤용: 필터를 일부러 엉뚱한 주소에 걸었다가 방법마다 풀어 보고, 0100 이 실제로 오는 첫 방법을 골라요.
     * 차와 CAN 으로 통신이 된 뒤에만 불러요. 못 찾으면 null(연결 중에 다시 찾아요).
     */
    fun detectRxReset(): RxReset? = lock.withLock {
        if (!protocol.isCan) return@withLock null
        runCatching { setHeader(functionalHeader()) }
        setTimeout(profile.obdTimeoutMs)
        val decoy = if (protocol.is29bit) "18DAF1FE" else "7C0"
        var found: RxReset? = null
        for (m in RxReset.entries) {
            if (m in rxResetRefused) continue
            if (!accepted(setting("ATCRA $decoy"))) break
            if (applyRxReset(m) && probe0100()) { found = m; break }
        }
        if (found == null) resetOrder().firstOrNull { applyRxReset(it) }?.let { rxReset = it }
        else { rxReset = found; rxResetVerified = true; profile = profile.copy(rxReset = found.name) }
        currentRxFilter = null; rxCleared = true; rxProofPending = false
        found
    }

    /** 응답 대기 시간(ATST, 4ms 단위) */
    fun setTimeout(ms: Int) {
        val v = (ms / 4).coerceIn(1, 255)
        val hex = "%02X".format(v)
        if (currentTimeoutHex == hex) return
        setting("ATST $hex")
        currentTimeoutHex = hex
    }

    /** 적응형 대기(ATAT1) 켜고 끄기. 끄면 ATST 만큼 꼬박 기다려서 '처리 중(78)' 뒤의 진짜 응답을 놓치지 않아요 */
    fun setAdaptiveTiming(on: Boolean) {
        if (currentAdaptive == on) return
        setting(if (on) "ATAT1" else "ATAT0")
        currentAdaptive = on
    }

    /** 일반 OBD 요청(기능 주소 7DF / 18DB33F1)로 되돌리기 */
    fun useFunctionalAddressing() {
        leaveRaw(); goHome()
        // 제어기 하나에 맞춰 둔 흐름 제어(ATFCSM1)가 남아 있으면, 엔진이 길게 답할 때 엉뚱한 제어기로 '계속 보내'가 나가서 뒷부분이 안 와요
        if (fcUser) setting("ATFCSM0")
        if (protocol.isCan) {
            setHeader(if (protocol.is29bit) "18DB33F1" else "7DF")
            setRxFilter(null)
        }
        // 통신 방식을 아직 모르면 기본 주소로 두고 어댑터가 찾게 해요
        else if (busUnknown) { if (currentHeader != null) { command("ATSH 7DF"); currentHeader = null } }
        // K라인: 제어기 하나에 맞춰 둔 주소로 남아 있으면 엔진에 물어도 답이 없어요. 통신을 닫고 단체 주소(33)로 다시 열어요
        else if (currentHeader != null) {
            val h = if (protocol == ObdProtocol.ISO9141) "686AF1" else "C033F1"
            if (currentHeader != h) { command("ATPC"); setHeader(h); if (protocol != ObdProtocol.ISO9141) runCatching { command("ATWM C133F13E") } }
        }
        setAdaptiveTiming(true)
        setTimeout(profile.obdTimeoutMs)
    }

    /** 물음 한 번의 결과. [torn] 은 답이 깨져서 온전한 메시지를 못 건졌다는 뜻 */
    private inner class Got(val reply: ElmReply, val messages: List<EcuMessage>, val torn: Boolean) {
        val whole = messages.filter { it.whole }
        /** 잠깐 어긋난 것뿐이라 다시 물으면 될 만한지. '답 없음'(NO DATA)과 '버퍼 넘침'은 다시 물어도 같아요 */
        val shaky get() = torn || lost || (reply.error?.uppercase()?.let { e -> GLITCH.any { it in e } || "BUFFER FULL" in e && messages.isEmpty() } ?: false)
    }
    /** 어댑터의 답을 풀어요. 한 줄도 안 왔으면 줄이 통째로 빠진 거예요(어댑터는 답이 없으면 없다고 말해요) */
    private fun take(r: ElmReply): Got = (if (!r.ok) Got(r, if (r.error?.uppercase()?.contains("BUFFER FULL") == true) ResponseParser.read(r.lines, protocol, style).messages else emptyList(), false)
        else ResponseParser.read(r.lines, protocol, style).let { Got(r, it.messages, it.torn || r.lines.isEmpty()) }).also { latest = it }
    private var latest: Got? = null

    /**
     * 바이트 요청을 보내고 ECU별 메시지로 묶어서 돌려줘요. 온전하게 받은 답만 돌려줘요.
     * 글자나 줄이 빠졌으면 다시 물어요(두 번까지). 읽기 요청만 그렇게 하고, 차의 상태를 바꾸는 요청은 절대 다시 보내지 않아요.
     */
    fun request(hex: String, timeoutMs: Long = profile.commandTimeoutMs): Pair<ElmReply, List<EcuMessage>> {
        if (lost) revive()
        // 통신 방식을 모르면 이 요청으로 어댑터가 찾기 시작해요. 찾는 동안 기다렸다가, 답이 온 순간 방식을 알아 둬야 응답을 풀 수 있어요
        val late = busUnknown
        if (late && justMissed) return ElmReply(hex, listOf("NO DATA"), "", 0) to emptyList()
        val read = !raw && hex.take(2).toIntOrNull(16) in READS
        // 상태를 바꾸는 요청은 되돌릴 수 없으니, 어댑터가 그사이 다시 켜져서 엉뚱한 주소로 나가지 않게 먼저 확인해요
        if (!read && !raw && !late && protocol.isCan && currentHeader != null) { command("ATE0"); if (lost) revive() }
        var g = once(hex, timeoutMs, late); var n = 0
        while (read && n < 2 && badRun < 3 && g.shaky) {
            n++; hurts++; trafficLog.add("== [다시] 답이 깨져서 한 번 더 물어요")
            if (lost) { revive(); if (!protocol.isCan) { torn = true; return g.reply to emptyList() } }
            g = once(hex, timeoutMs, busUnknown)
        }
        badRun = if (read && g.shaky) badRun + 1 else 0
        torn = g.torn; if (g.whole.isNotEmpty()) revives = 0
        return g.reply to if (raw) g.messages else if (g.reply.ok) g.whole else emptyList()
    }

    private fun once(hex: String, timeoutMs: Long, late: Boolean): Got {
        if (!late && protocol.isCan && !raw) return counted(hex, timeoutMs)
        val r = if (late) search(hex) else command(hex, if (protocol.isCan) timeoutMs else maxOf(timeoutMs, 8_000))   // K라인은 쉬었다 물으면 통신을 다시 여느라 몇 초 걸려요
        if (!r.ok) { if (late) missedAt = System.currentTimeMillis(); return take(r) }
        if (late) { refreshProtocol(); guessBus(r.lines) }
        return take(r)
    }

    /** 같은 물음에 지난번 온 모양: 줄 수와 제어기별 길이. seen 은 잇달아 같았던 횟수 */
    private class Shape(val lines: Int, val sizes: Map<String, Int>, val seen: Int)
    private val shapes = HashMap<String, Shape>()
    private fun sizesOf(l: List<EcuMessage>) = l.associate { it.source to it.data.size }
    /** 답의 줄 수가 늘 같은 읽기만. 고장코드처럼 그때그때 달라지는 것과, 차의 상태를 바꾸는 요청에는 쓰지 않아요 */
    private fun steady(hex: String): Boolean = hex.length >= 4 && hex.length % 2 == 0 && (hex.startsWith("01") || hex.startsWith("22") || hex.startsWith("21") || hex == "3E00")

    /**
     * 어댑터는 답이 더 올까 봐 마지막 줄 뒤에도 수십 ms 를 더 기다려요. 물음 끝에 줄 수를 한 자리로 붙이면(010C1) 그만큼 받자마자 끝나요.
     * 같은 물음에 두 번 잇달아 같은 모양으로 답했을 때만 붙이고, 모양이 달라지면 바로 떼고 다시 물어요. 못 알아듣는 어댑터는 기억해 두고 안 써요.
     */
    private fun counted(hex: String, timeoutMs: Long): Got {
        val key = (currentHeader ?: "") + ":" + hex; val ok = profile.supportsCount != false && steady(hex); val old = if (ok) shapes[key] else null
        // 제어기 하나에 묻는 연결 유지(3E 00)는 답이 늘 한 줄이에요. 되는 어댑터인 걸 확인한 뒤로는 처음부터 붙여요
        val one = hex == "3E00" && profile.supportsCount == true && currentRxFilter?.startsWith("mask") == false
        val n = if (one) 1 else old?.takeIf { it.seen >= 2 && it.lines in 1..15 }?.lines
        var tried = false
        if (n != null) {
            val g = take(command(hex + "%X".format(n), timeoutMs)); val r = g.reply; val m = g.whole
            if (r.lines.any { it.trim() == "?" }) countWorks(false)
            else if (one && (m.isNotEmpty() || r.error != null)) return g
            else if (old != null && m.isNotEmpty() && !g.torn && sizesOf(m) == old.sizes) { countWorks(true); return g }
            else if (g.shaky && profile.supportsCount == true) return g          // 되는 어댑터인데 이번 답만 깨졌어요
            // 모양이 달라졌거나(차 상태가 바뀜) 처음부터 안 통해요. 떼고 다시 물어서 그때는 답하면 안 되는 어댑터예요
            tried = !g.shaky || ++countDoubt > 2; shapes.remove(key)
        }
        val g = take(command(hex, timeoutMs)); val r = g.reply; val m = g.whole
        if (!r.ok) { shapes.remove(key); return g }
        if (tried && profile.supportsCount == null && m.isNotEmpty()) countWorks(false)
        if (ok && m.isNotEmpty() && !g.torn) { val s = sizesOf(m); val p = shapes[key]; if (shapes.size > 400) shapes.clear(); shapes[key] = Shape(r.lines.size, s, if (p != null && p.lines == r.lines.size && p.sizes == s) p.seen + 1 else 1) }
        return g
    }
    private var countDoubt = 0
    private fun countWorks(yes: Boolean) { if (profile.supportsCount == yes) return; profile = profile.copy(supportsCount = yes); trafficLog.add("== [속도] 줄 수 붙이기 " + if (yes) "됨" else "안 됨"); onProfileChanged?.let { cb -> runCatching { cb(profile) } } }

    /** 오류로 끝나거나(BUFFER FULL 등) 중간에 줄이 빠진 응답에서도 순서가 맞는 데까지는 풀어 봐요 */
    fun parsePartial(r: ElmReply): List<EcuMessage> = latest?.takeIf { it.reply === r }?.messages ?: ResponseParser.read(r.lines, protocol, style).messages

    /** 처음에 '처리 중(7F xx 78)'으로 답한 적 있는 ECU·서비스("7E0:19") — 다음부터는 처음부터 길게 기다려요 */
    val slowReplies: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * CAN 버스 엿보기(ATMA, 읽기 전용). seconds 동안 들어온 프레임을 ID별로 모아요.
     * 싼 클론은 버퍼가 금방 차서(BUFFER FULL) 일부만 보일 수 있어요.
     */
    fun monitor(seconds: Double, filterId: String? = null): Map<String, Any?> = lock.withLock {
        if (filterId != null) { command("ATCRA $filterId"); currentRxFilter = filterId } else clearRxFilter(all = true)
        val (lines, full) = listenRaw("ATMA", seconds)
        val byId = linkedMapOf<String, MutableList<String>>()
        val hl = if (protocol.is29bit) 8 else 3
        for (l in lines) if (l.length > hl) byId.getOrPut(l.substring(0, hl)) { mutableListOf() }.add(l.substring(hl))
        mapOf("seconds" to seconds, "frames" to lines.size, "bufferFull" to full,
            "ids" to byId.entries.sortedBy { it.key }.map { (id, d) -> mapOf("id" to id, "count" to d.size, "hz" to Math.round(d.size / seconds * 10) / 10.0, "last" to d.last(), "changing" to (d.distinct().size > 1)) })
    }

    /** 지난 듣기에서 어댑터가 처음 한 말. 듣기를 못 하는 어댑터는 "?" 라고 해요 */
    @Volatile var lastHeard = ""; private set

    /**
     * 듣기 명령(ATMA, ATMP xxxx 등)을 seconds 동안 돌리고, 아무 글자를 보내 멈춘 뒤
     * 16진수 줄만 (띄어쓰기 없이) 돌려줘요. 두 번째 값은 버퍼가 넘쳤는지.
     * 바쁜 버스에서는 어댑터가 "BUFFER FULL" 을 내고 혼자 멈춰요 — 시간이 남았으면 다시 듣기 시작해요.
     */
    fun listenRaw(startCmd: String, seconds: Double, enough: (String) -> Boolean = { false }): Pair<List<String>, Boolean> = lock.withLock {
        if (overdue) settle()
        trafficLog.add(">> $startCmd (${seconds}s)")
        val sb = StringBuilder(); val buf = ByteArray(1024)
        val end = System.currentTimeMillis() + (seconds * 1000).toLong()
        var full = false; var running = false; var from = 0; var starts = 0
        fun begin() { from = sb.length; send((startCmd + "\r").toByteArray(Charsets.US_ASCII)); running = true; starts++ }
        begin()
        while (System.currentTimeMillis() < end) {
            val n = transport.read(buf, minOf(100, maxOf(1, end - System.currentTimeMillis())))
            if (n < 0) { dead = true; throw ElmException("어댑터 연결이 끊겼어요") }
            for (k in 0 until n) sb.append((buf[k].toInt() and 0xFF).toChar())
            if (n > 0 && sb.indexOf(">", from) >= 0) {   // 어댑터가 혼자 멈췄어요
                running = false
                val overflow = sb.indexOf("BUFFER FULL", from) >= 0
                full = full || overflow
                if (!overflow || starts > 60 || end - System.currentTimeMillis() < 60) break
                begin()
            } else if (enough(sb.toString())) break
        }
        if (running) {
            send("\r".toByteArray(Charsets.US_ASCII))   // 아무 글자나 보내면 멈춰요
            val at = sb.length; val stopEnd = System.currentTimeMillis() + 3000
            while (System.currentTimeMillis() < stopEnd) {
                val n = transport.read(buf, 100)
                if (n > 0) for (k in 0 until n) sb.append((buf[k].toInt() and 0xFF).toChar())
                if (sb.indexOf(">", at) >= 0) break
            }
        }
        lastHeard = sb.toString().take(200).filter { it >= ' ' }.trim()
        // 형식이 안 맞는다고 붙이는 "<DATA ERROR" 는 떼고 받은 바이트를 살려요
        val lines = sb.split('\r', '\n').map { it.substringBefore('<').replace(">", "").trim().replace(" ", "") }
            .filter { l -> l.length >= 3 && l.all { it.isDigit() || it.uppercaseChar() in 'A'..'F' } }
        trafficLog.add("<< ${lines.size}줄" + (if (full) " (버퍼 넘침 · 다시 듣기 ${starts - 1}번)" else "") + (lines.take(3).joinToString(" | ").let { if (it.isEmpty()) " " + sb.toString().filter { c -> c >= ' ' }.take(40) else " $it" }))
        lines to full
    }

    /** 어댑터가 스스로 끝낼 때까지 기다리되, 시간이 다 되면 멈춰요. 버스가 바빠 응답이 끝없이 이어질 수 있는 명령에 써요 */
    fun ask(cmd: String, seconds: Double): List<String> = listenRaw(cmd, seconds).first

    /** 프로토콜을 직접 바꾼 뒤(예: J1939) 기억해 둔 헤더·필터·대기 시간을 잊어요 */
    fun forgetState() { currentHeader = null; currentRxFilter = null; currentTimeoutHex = null; currentAdaptive = null; rxPristine = false; rxCleared = false; rxProofPending = false; flowControlHeader = null; currentPriority = null }

    fun close() { runCatching { transport.close() } }

    companion object {
        /** 다시 물어도 차에 아무 일도 없는 읽기 서비스: 표준 01~03·05~07·09·0A, 제조사 12·13·17·18·19·1A·21·22, 연결 유지 3E */
        private val READS = setOf(0x01, 0x02, 0x03, 0x05, 0x06, 0x07, 0x09, 0x0A, 0x12, 0x13, 0x17, 0x18, 0x19, 0x1A, 0x21, 0x22, 0x3E)
        const val LISTEN_ONLY = "테슬라는 표준 진단에 답하지 않아서 통신을 듣기만 해요. '테슬라' 화면에서 값과 경고를 봐 주세요"
        private val VOLT = Regex("(\\d{1,2}\\.\\d{1,2}) ?V?")
        /** 잠깐 어긋났을 때 어댑터가 하는 말 */
        private val GLITCH = listOf("CAN ERROR", "DATA ERROR", "RX ERROR", "FB ERROR", "BUS ERROR", "BUS BUSY", "STOPPED", "LV RESET")
        /** 표준 OBD 에 답이 없을 때 직접 물어볼 제어기: 엔진 · 전기차 제어기 · 배터리 · 게이트웨이 · 바디 · 계기판 · ABS */
        val UNITS = listOf(0x7E0, 0x7E2, 0x7E4, 0x770, 0x7A0, 0x7C6, 0x7D1)
    }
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
