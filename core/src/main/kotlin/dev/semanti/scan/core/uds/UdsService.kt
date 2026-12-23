package dev.semanti.scan.core.uds

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmException
import dev.semanti.scan.core.elm.hexToBytes
import dev.semanti.scan.core.elm.toHex
import dev.semanti.scan.core.heavy.HeavyEcus
import dev.semanti.scan.core.obd.Dtc

data class UdsResponse(val tx: String, val rx: String, val request: String, val data: ByteArray?, val nrc: Int?, val note: String? = null,
                       /** 응답이 어댑터 버퍼보다 길어 잘렸을 때(BUFFER FULL) 받은 데까지의 데이터 */
                       val partial: ByteArray? = null) {
    val positive: Boolean get() = data != null && nrc == null
    /** 응답이 너무 길어서 못 받았는지(어댑터 버퍼 넘침, 또는 ECU 가 '응답이 너무 김'이라고 거절) */
    val tooLong: Boolean get() = partial != null || nrc == 0x14 || note?.uppercase()?.contains("BUFFER FULL") == true
    fun toMap(): Map<String, Any?> = buildMap {
        put("ecu", tx); put("rx", rx); put("request", request)
        if (data != null) { put("response", data.toHex(" ")); put("ascii", ascii(data)) }
        if (nrc != null) { put("negative", "%02X".format(nrc)); put("meaning", nrcName(nrc)) }
        if (note != null) put("note", note)
    }
    companion object {
        fun ascii(d: ByteArray) = d.map { val c = it.toInt() and 0xFF; if (c in 0x20..0x7E) c.toChar() else '.' }.joinToString("")
        fun nrcName(n: Int) = when (n) {
            0x10 -> "일반 거부"; 0x11 -> "지원 안 하는 서비스"; 0x12 -> "지원 안 하는 하위 기능"; 0x13 -> "길이·형식 틀림"
            0x14 -> "응답이 너무 김"; 0x22 -> "조건이 안 맞음(시동·속도 등)"; 0x24 -> "순서 틀림"; 0x31 -> "범위 밖(그런 DID 없음)"
            0x33 -> "보안 잠김"; 0x35 -> "키 틀림"; 0x36 -> "시도 횟수 초과"; 0x37 -> "대기 시간 안 지남"; 0x78 -> "처리 중"
            0x7E -> "지금 세션에서 안 되는 하위 기능"; 0x7F -> "지금 세션에서 안 되는 서비스"; else -> "알 수 없음"
        }
    }
}

/**
 * 제조사 확장 진단(UDS ISO 14229 / KWP2000 on CAN). 11bit CAN 기준.
 * 현대·기아 관례: 요청 주소 + 8 = 응답 주소 (예: 7D1 → 7D9)
 */
class UdsService(private val elm: ElmConnection) {

    companion object {
        /** 지금 실패(01)·임시(04)·확정(08) — 전체 스캔이 '고장'으로 보는 상태 비트 */
        const val ACTIVE_MASK = 0x0D
        /** readDtcs 가 돌려주는 읽은 방식 이름: 응답이 길어 좁혀 읽었을 때 / 그래도 길어 앞부분만 풀었을 때 */
        const val PROTO_ACTIVE_ONLY = "UDS · 현재·임시·확정 코드만"
        const val PROTO_CUT = "UDS · 응답이 길어 앞부분만"
        /** '처리 중' 뒤에 다시 물어도 되는 읽기 전용 서비스(19·22·1A·21·18·12·17). 나머지는 다시 보내지 않아요 */
        internal val RESEND_OK = setOf(0x19, 0x22, 0x1A, 0x21, 0x18, 0x12, 0x17)
        const val PROTO_WWH = "WWH-OBD"
        internal const val PENDING_WINDOW_MS = 1020     // ATST FF
        internal const val PENDING_STEP_MS = 5_500L     // ISO 14229 P2* 5초 + 여유
        internal const val PENDING_TOTAL_MS = 12_000L

        /** KWP 58 응답(개수 + 코드 2바이트 + 상태) → 고장코드 */
        internal fun parseKwp(data: ByteArray, tx: String): List<Dtc> {
            val d = data.map { it.toInt() and 0xFF }
            val out = mutableListOf<Dtc>()
            var i = 2  // 58 개수
            while (i + 2 < d.size) {
                if (d[i] != 0 || d[i + 1] != 0) out += Dtc(Dtc.decode(d[i], d[i + 1]), null, kwpStatus(d[i + 2]), Dtc.Kind.UDS, tx)
                i += 3
            }
            return out
        }

        /**
         * KWP2000 상태 바이트(ISO 14230-3: bit7 경고등, bit6~5 저장 상태 — 11 지금 있음 · 01 저장됨(지금은 없음) · 10 간헐 · 00 없음)를
         * 앱이 쓰는 UDS 상태 비트로 옮겨요. 그대로 UDS 로 읽으면 '지금 있음'(60)이 '기록만'으로 보여 정상 처리돼요.
         */
        internal fun kwpStatus(k: Int): Int {
            val s = when ((k shr 5) and 0x03) { 0b11 -> 0x09; 0b01 -> 0x08; 0b10 -> 0x04; else -> 0x00 }
            return s or (k and 0x80)
        }

        /** 고장코드 형식 번호(ISO 14229-1): 02 = J1939(SPN·FMI). 나머지는 P·C·B·U 코드 + 고장 종류 바이트 */
        internal const val FORMAT_J1939 = 0x02
        internal fun dtcOf(a: Int, b: Int, c: Int, status: Int, format: Int, tx: String): Dtc? = when {
            a == 0 && b == 0 && c == 0 -> null
            format == FORMAT_J1939 -> Dtc(dev.semanti.scan.core.j1939.SpnText.code(a or (b shl 8) or ((c and 0xE0) shl 11), c and 0x1F), null, status, Dtc.Kind.UDS, tx)
            else -> Dtc(Dtc.decode(a, b), "%02X".format(c), status, Dtc.Kind.UDS, tx)
        }
        /** 19 42 응답: 59 42 묶음 상태마스크 심각도마스크 형식 (심각도 코드3 상태)… */
        internal fun parseWwh(data: ByteArray, tx: String): List<Dtc> {
            val d = data.map { it.toInt() and 0xFF }
            if (d.size < 6) return emptyList()
            return d.drop(6).chunked(5).filter { it.size == 5 }.mapNotNull { dtcOf(it[1], it[2], it[3], it[4], d[5], tx) }
        }
    }

    /** J1939 를 듣던 중이었으면 묻는 통신 방식으로 돌아와요 */
    private fun ready() { elm.leaveRaw(); elm.truck?.ask?.let { if (elm.protocol != it) elm.select(it) } }

    private fun requireCan() {
        ready()
        if (!elm.protocol.isCan) throw ElmException("확장 진단은 CAN 차만 지원해요 (지금: ${elm.protocol.label})")
        if (!elm.profile.extendedDiagnostics) throw ElmException("이 어댑터는 헤더·수신 필터를 지원하지 않아 확장 진단을 못 해요")
    }

    fun defaultRx(tx: String): String {
        elm.rxMap[tx.uppercase()]?.let { return it }
        val v = tx.toInt(16)
        return if (elm.protocol.is29bit) {
            // 18DA[tgt][src] → 18DA[src][tgt]
            val t = tx.padStart(8, '0'); "18DA" + t.substring(6, 8) + t.substring(4, 6)
        } else "%03X".format(v + 8)
    }

    /** 읽기 전용 검사를 통과한 요청만 보내요 */
    fun request(tx: String, payloadHex: String, rx: String? = null, checkSafety: Boolean = true): UdsResponse {
        requireCan()
        val payload = payloadHex.hexToBytes()
        if (checkSafety) {
            val v = UdsSafety.check(payload)
            if (!v.allowed) throw SecurityException(v.reason)
        }
        return send(tx.uppercase(), rx?.uppercase() ?: defaultRx(tx.uppercase()), payload)
    }

    /** 강제구동 전용: ActuatorSafety 를 통과한 요청만 core 안에서 보내요 */
    internal fun sendRaw(tx: String, rx: String, payload: ByteArray): UdsResponse { requireCan(); return send(tx.uppercase(), rx.uppercase(), payload) }

    /**
     * 안전 검사 없이 보내는 내부용(고장코드 지우기 전용 도구에서만 씀).
     *
     * '처리 중'(7F xx 78) 다루기 — ECU 가 답을 준비하는 동안 먼저 보내는 응답이에요:
     *  - ELM327 은 요청을 보낸 직후에만 듣기 때문에, 78 만 받고 돌아오면 바로 뒤에 온 진짜 응답을 놓쳐요
     *    (실차: 현대 KMF 상용차 엔진 ECU 가 7F 19 78 뒤 조용해져 읽기 실패, 현장 기록 2026-12-21).
     *  - 그래서 78 을 보면 적응형 대기를 끄고(ATAT0) 대기 시간을 가장 길게(ATST FF) 잡아, 78 과 진짜 응답을 한 번에 받아요.
     *  - 읽기 요청은 답이 올 때까지 다시 물어요(ECU 는 처리 중에 온 같은 요청을 보통 무시해요). 그동안의 NO DATA 는 실패가 아니에요.
     *  - 상태를 바꾸는 요청(지우기·구동·루틴)은 절대 다시 보내지 않고, 연결 유지(3E 00)만 보내며 결과를 기다려요.
     *  - 한 번 78 로 답한 ECU·서비스는 기억해 뒀다가 다음부터 처음부터 길게 기다려요.
     */
    internal fun send(tx: String, rx: String, payload: ByteArray): UdsResponse = elm.exclusive {
        if (HeavyEcus.isJ1939(tx)) throw ElmException("이 장치는 J1939 방송만 해서 따로 물을 수 없어요")
        ready()
        setHeader(tx)
        setRxFilter(rx)
        if (profile.supportsFlowControl && flowControlHeader != tx) {
            command("ATFCSH $tx"); command("ATFCSD 300000"); command("ATFCSM1")
            flowControlHeader = tx
        }
        val hex = payload.toHex()
        val sid = payload[0].toInt() and 0xFF
        val slowKey = "$tx:%02X".format(sid)
        var patient = slowKey in slowReplies
        if (patient) { setAdaptiveTiming(false); setTimeout(PENDING_WINDOW_MS) } else setTimeout(maxOf(profile.obdTimeoutMs, 300))
        val srcLen = if (protocol.is29bit) 2 else 3
        var pendingUntil = 0L        // 0 = 아직 78 을 본 적 없음
        var hardStop = 0L
        var toSend = hex
        try {
            while (true) {
                val (r, msgs0) = request(toSend, profile.commandTimeoutMs + 2000)
                val overflow = r.error?.uppercase()?.contains("BUFFER FULL") == true
                val msgs = if (overflow) parsePartial(r) else msgs0
                val mine = msgs.filter { it.source.equals(rx.takeLast(srcLen), true) || it.source.equals(rx, true) }
                val pos = mine.firstOrNull { (it.data.firstOrNull()?.toInt()?.and(0xFF)) == sid + 0x40 }
                if (pos != null) {
                    return@exclusive if (overflow) UdsResponse(tx, rx, hex, null, null, "BUFFER FULL", partial = pos.data)
                        else UdsResponse(tx, rx, hex, pos.data, null)
                }
                val negs = mine.filter { it.data.size >= 3 && (it.data[0].toInt() and 0xFF) == 0x7F }
                val own = negs.filter { (it.data[1].toInt() and 0xFF) == sid }
                own.lastOrNull { (it.data[2].toInt() and 0xFF) != 0x78 }?.let { return@exclusive UdsResponse(tx, rx, hex, null, it.data[2].toInt() and 0xFF) }
                val now = System.currentTimeMillis()
                if (own.isNotEmpty()) {
                    // 처리 중: 78 이 올 때마다 기다릴 시간을 늘려요(P2* 5초), 전체로는 12초까지만
                    if (pendingUntil == 0L) { hardStop = now + PENDING_TOTAL_MS; slowReplies += slowKey }
                    pendingUntil = minOf(now + PENDING_STEP_MS, hardStop)
                    if (!patient) { patient = true; setAdaptiveTiming(false); setTimeout(PENDING_WINDOW_MS) }
                } else if (pendingUntil == 0L) {
                    // 78 없이 끝난 보통의 경우
                    if (!r.ok && mine.isEmpty()) return@exclusive UdsResponse(tx, rx, hex, null, null, r.error ?: "응답 없음")
                    negs.firstOrNull()?.let { return@exclusive UdsResponse(tx, rx, hex, null, it.data[2].toInt() and 0xFF) }
                    return@exclusive UdsResponse(tx, rx, hex, null, null, "알아볼 수 없는 응답: " + msgs.joinToString { it.source + ":" + it.hex })
                }
                if (now >= pendingUntil) return@exclusive UdsResponse(tx, rx, hex, null, 0x78, "처리 중이라는 답만 오고 결과가 안 왔어요")
                toSend = if (sid in RESEND_OK) hex else "3E00"
            }
            @Suppress("UNREACHABLE_CODE") throw IllegalStateException()
        } finally {
            if (patient) runCatching { setAdaptiveTiming(true) }
        }
    }

    /** 대형차 제어기가 코드를 어떤 모양으로 주는지(19 01 의 형식 번호). 승용차는 묻지 않고 P·C·B·U 로 봐요 */
    private val formats = HashMap<String, Int>()
    private fun formatOf(tx: String): Int = if (elm.truck == null) 0 else formats.getOrPut(tx) { runCatching { request(tx, "1901FF") }.getOrNull()?.data?.getOrNull(3)?.toInt()?.and(0xFF) ?: 0 }

    private fun parseUdsDtcs(data: ByteArray, tx: String): List<Dtc> {
        val format = formatOf(tx)
        val d = data.map { it.toInt() and 0xFF }
        val out = mutableListOf<Dtc>()
        var i = 3  // 59 02 availabilityMask
        while (i + 3 < d.size) {
            val hi = d[i]; val mid = d[i + 1]; val ftb = d[i + 2]; val st = d[i + 3]; i += 4
            dtcOf(hi, mid, ftb, st, format, tx)?.let { out += it }
        }
        return out
    }

    /**
     * ECU 고장코드 읽기. UDS 19 02 먼저, 안 되면 KWP 18 02 FF 00.
     *
     * 상태 마스크 FF 는 ECU 가 아는 코드를 전부(검사 안 끝난 것까지) 돌려줘서 수백 바이트가 되기도 해요.
     * 클론 어댑터는 그 길이를 못 받아요(실차: 스타리아 엔진 ECU 435바이트 → BUFFER FULL, 현장 기록 2026-12-21).
     * 그럴 땐 지금 실패·임시·확정(0D)만 다시 물어요 — 전체 스캔이 '고장'으로 보는 바로 그 코드들이에요.
     * 그래도 길면 받은 데까지만 풀어서 돌려줘요. 돌려주는 이름 뒤에 어떻게 읽었는지 붙어요.
     */
    fun readDtcs(tx: String, statusMask: Int = 0xFF): Pair<String, List<Dtc>> {
        val r = request(tx, "1902%02X".format(statusMask))
        if (r.positive) return "UDS" to parseUdsDtcs(r.data!!, tx)
        if (r.tooLong) {
            val narrow = statusMask and ACTIVE_MASK
            val r2 = if (narrow != 0 && narrow != statusMask) request(tx, "1902%02X".format(narrow)) else null
            if (r2?.positive == true) return PROTO_ACTIVE_ONLY to parseUdsDtcs(r2.data!!, tx)
            (r2?.partial ?: r.partial)?.let { return PROTO_CUT to parseUdsDtcs(it, tx) }
        }
        // 유로6 대형차 엔진은 배출가스 코드를 19 42(WWH-OBD)로만 주기도 해요. 상태는 임시+확정, 묶음 33 은 배출가스
        if (elm.truck != null) for (q in listOf("1942330CFF", "194233081E")) {
            val w = request(tx, q)
            if (w.positive) return PROTO_WWH to parseWwh(w.data!!, tx)
            if (w.nrc == 0x11 || w.nrc == null) break
        }
        // KWP2000(ISO 14230-3) ReadDTCByStatus. ECU 마다 받는 요청 형식이 달라서, '하위 기능 없음'(12)이면 다른 형식으로 한 번 더 물어요
        // (실차: 현대 KMF 상용차 ABS 가 18 02 FF 00 에 12 로 답함, 현장 기록 2026-12-21)
        var k = request(tx, "1802FF00")
        if (k.nrc == 0x12) request(tx, "1800FF00").let { if (it.positive) k = it }
        if (k.positive) return "KWP2000" to parseKwp(k.data!!, tx)
        throw ElmException("$tx 고장코드를 못 읽었어요: UDS ${r.nrc?.let { UdsResponse.nrcName(it) } ?: r.note} / KWP ${k.nrc?.let { UdsResponse.nrcName(it) } ?: k.note}")
    }

    /** 고장코드 지우기(UDS 14 FFFFFF, 안 되면 KWP 14 FF00). 승인 게이트 뒤에서만 불러요. */
    fun clearDtcs(tx: String): UdsResponse {
        if (dev.semanti.scan.core.heavy.KLine.isTx(tx)) return dev.semanti.scan.core.heavy.KLine(elm).clear(tx)
        if (HeavyEcus.isJ1939(tx)) { dev.semanti.scan.core.j1939.J1939.clear(elm, HeavyEcus.addr(tx)!!); return UdsResponse(tx, "", "DM11", ByteArray(1) { 0x54 }, null) }
        requireCan()
        val rx = defaultRx(tx)
        val r = send(tx, rx, "14FFFFFF".hexToBytes())
        if (r.positive) return r
        return send(tx, rx, "14FF00".hexToBytes())
    }

    data class ScanHit(val tx: String, val rx: String, val response: String)

    /** ECU 찾기: 후보 주소마다 연결 유지(3E 00)를 보내 대답하는 곳을 모아요. 아무것도 바꾸지 않아요. */
    fun scan(ids: List<Int>, rxOf: (Int) -> Int = { it + 8 }, onProgress: (Int, Int) -> Unit = { _, _ -> }): List<ScanHit> {
        requireCan()
        if (elm.protocol.is29bit) return scan29(onProgress = onProgress)
        val hits = mutableListOf<ScanHit>()
        @Suppress("NAME_SHADOWING") val ids = ids.distinct()
        elm.exclusive {
            ready()
            setTimeout(100)
            ids.forEachIndexed { idx, id ->
                onProgress(idx + 1, ids.size)
                val tx = "%03X".format(id); val rx = "%03X".format(rxOf(id))
                runCatching {
                    setHeader(tx); setRxFilter(rx)
                    val (_, msgs) = request("3E00", 1500)
                    msgs.firstOrNull { it.source == rx && isTesterReply(it.data) }?.let { hits += ScanHit(tx, rx, it.hex); rxMap[tx] = rx }
                }
            }
            useFunctionalAddressing()
        }
        return hits
    }

    private fun isTesterReply(d: ByteArray): Boolean {
        val b = d.map { it.toInt() and 0xFF }
        return (b.getOrNull(0) == 0x7E) || (b.getOrNull(0) == 0x7F && b.getOrNull(1) == 0x3E)
    }

    /**
     * 정밀 스캔: 0x700~0x7F7 를 전부 훑어요. 어댑터가 마스크(ATCF/ATCM)를 지원하면 응답 주소가 +8 이 아닌
     * 제조사(르노 +0x20, VW +0x6A 등)도 응답 주소를 알아내요. 안 되면 +8 만 확인해요.
     */
    fun sweep(skip: Set<String> = emptySet(), onProgress: (Int, Int) -> Unit = { _, _ -> }): List<ScanHit> {
        requireCan()
        if (elm.protocol.is29bit) return scan29(onProgress = onProgress)
        if (!elm.profile.supportsMask) return scan(EcuHints.fullRange().filter { "%03X".format(it) !in skip }, onProgress = onProgress)
        val ids = EcuHints.fullRange().filter { "%03X".format(it) !in skip }
        val hits = mutableListOf<ScanHit>()
        elm.exclusive {
            ready()
            setTimeout(80)
            ids.forEachIndexed { idx, id ->
                onProgress(idx + 1, ids.size)
                val tx = "%03X".format(id)
                runCatching {
                    setHeader(tx); setRxMask("700", "700")
                    val (_, msgs) = request("3E00", 1200)
                    msgs.firstOrNull { it.source.length == 3 && it.source != tx && isTesterReply(it.data) }?.let { hits += ScanHit(tx, it.source, it.hex); rxMap[tx] = it.source }
                }
            }
            setRxFilter(null); useFunctionalAddressing()
        }
        return hits
    }

    /**
     * 29bit CAN: 기능 주소(18DB33F1)로 연결 유지를 보내 대답하는 ECU를 모아요. 마스크가 없으면 흔한 주소만 하나씩.
     * @param each 한꺼번에 물었을 때 빠진 곳도 하나씩 더 물어볼 주소(대형차는 엔진만 단체 요청에 답하는 일이 많아요)
     */
    fun scan29(each: Collection<Int> = emptyList(), onProgress: (Int, Int) -> Unit = { _, _ -> }): List<ScanHit> {
        val hits = linkedMapOf<String, ScanHit>()
        elm.exclusive {
            ready()     // 다른 화면이 방송을 듣던 중이면 진단 모드로 돌려놓고 시작해요
            setTimeout(150)
            if (profile.supportsMask) runCatching {
                onProgress(1, 2)
                setHeader("18DB33F1"); setRxMask("18DAF100", "1FFFFF00")
                val (_, msgs) = request("3E00", 2000)
                msgs.filter { isTesterReply(it.data) }.forEach { m ->
                    val ta = m.source.takeLast(2).uppercase(); val tx = "18DA${ta}F1"; val rx = "18DAF1$ta"
                    hits[tx] = ScanHit(tx, rx, m.hex); rxMap[tx] = rx
                }
            }
            val rest = each.ifEmpty { if (hits.isEmpty()) EcuHints.ADDR29.keys else emptySet() }.filter { "18DA%02XF1".format(it) !in hits }
            if (each.isNotEmpty()) setTimeout(110)
            rest.forEachIndexed { i, ta ->
                onProgress(i + 1, rest.size)
                val t = "%02X".format(ta); val tx = "18DA${t}F1"; val rx = "18DAF1$t"
                runCatching {
                    setHeader(tx); setRxFilter(rx)
                    val (_, msgs) = request("3E00", 1500)
                    msgs.firstOrNull { isTesterReply(it.data) }?.let { hits[tx] = ScanHit(tx, rx, it.hex); rxMap[tx] = rx }
                }
            }
            setRxFilter(null); useFunctionalAddressing()
        }
        return hits.values.toList()
    }
}
