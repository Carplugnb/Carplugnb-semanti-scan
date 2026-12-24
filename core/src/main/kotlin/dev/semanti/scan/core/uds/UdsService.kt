package dev.semanti.scan.core.uds

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmException
import dev.semanti.scan.core.elm.hexToBytes
import dev.semanti.scan.core.elm.toHex
import dev.semanti.scan.core.heavy.HeavyEcus
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.vehicle.Brand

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
            0x7E -> "지금 세션에서 안 되는 하위 기능"; 0x7F, 0x80 -> "지금 세션에서 안 되는 서비스"; else -> "알 수 없음"
        }
    }
}

/**
 * 제조사 확장 진단(UDS ISO 14229 / KWP2000). 요청 주소의 모양([Route])에 따라 알맞은 길로 보내요.
 * 응답 주소는 검색에서 알아낸 것(rxMap) → 제조사 목록([EcuHints]) → 흔한 규칙([Route.rxOf]) 순서로 정해요.
 */
class UdsService(private val elm: ElmConnection) {

    companion object {
        private val HKMCS = setOf(Brand.HYUNDAI, Brand.KIA, Brand.GENESIS)
        private val VOLVOS = setOf(Brand.VOLVO, Brand.POLESTAR)
        /** 응답 주소가 요청 주소에서 떨어져 있는 간격(제조사들이 쓰는 것) */
        private val GAPS = listOf(8, 0x20, 0x6A, 0x40, 0x80, 1, -0x20, -0x100)
        private val LINKS = java.util.WeakHashMap<ElmConnection, Tp20>()
        private val GMS = setOf(Brand.CHEVROLET, Brand.CADILLAC, Brand.GMC, Brand.BUICK, Brand.HOLDEN, Brand.PONTIAC, Brand.SATURN, Brand.HUMMER, Brand.OPEL, Brand.SAAB)
        private val TOYOTAS = setOf(Brand.TOYOTA, Brand.LEXUS, Brand.DAIHATSU, Brand.PERODUA, Brand.SUZUKI, Brand.SUBARU)
        private val BMWS = setOf(Brand.BMW, Brand.MINI, Brand.ROLLS_ROYCE)
        private val VAGS = setOf(Brand.AUDI, Brand.VOLKSWAGEN, Brand.PORSCHE, Brand.SKODA, Brand.SEAT, Brand.CUPRA, Brand.BENTLEY, Brand.LAMBORGHINI)
        /** 옛 제어기가 10 C0 세션을 쓰는 제조사(르노·닛산·푸조시트로엥) */
        private val SESSION_C0 = setOf(Brand.RENAULT, Brand.RENAULT_KOREA, Brand.DACIA, Brand.NISSAN, Brand.INFINITI, Brand.PEUGEOT, Brand.CITROEN, Brand.DS)
        /** 지금 실패(01)·임시(04)·확정(08) — 전체 스캔이 '고장'으로 보는 상태 비트 */
        const val ACTIVE_MASK = 0x0D
        /** readDtcs 가 돌려주는 읽은 방식 이름: 응답이 길어 좁혀 읽었을 때 / 그래도 길어 앞부분만 풀었을 때 */
        const val PROTO_ACTIVE_ONLY = "UDS · 현재·임시·확정 코드만"
        const val PROTO_CUT = "UDS · 응답이 길어 앞부분만"
        /** '처리 중' 뒤에 다시 물어도 되는 읽기 전용 서비스(19·22·1A·21·18·12·17). 나머지는 다시 보내지 않아요 */
        internal val RESEND_OK = setOf(0x19, 0x22, 0x1A, 0x21, 0x18, 0x12, 0x17)
        const val PROTO_WWH = "WWH-OBD"
        private val READ_SESSIONS = setOf("01", "03", "C0", "92")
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

        /**
         * GM(GMW3110) 상태 바이트 → 앱이 쓰는 UDS 상태 비트: bit1 지금 있음, bit4 기록, bit7 경고등
         */
        internal fun gmStatus(s: Int): Int = (if (s and 0x02 != 0) 0x09 else 0) or (if (s and 0x10 != 0) 0x08 else 0) or (s and 0x80)

        /** 폭스바겐 그룹 KWP: 셋째 바이트의 맨 위 비트는 '간헐', 나머지는 고장 종류 번호예요 */
        internal fun parseVag(data: List<Int>, tx: String): List<Dtc> = data.drop(2).chunked(3).filter { it.size == 3 && (it[0] != 0 || it[1] != 0) }
            .map { (hi, lo, st) -> val code = MakerCode.vag(hi, lo, Route.node(tx) in 1..2)
                // 고장 종류는 십진수예요. P코드에 붙이면 표준(16진) 종류로 잘못 읽혀서 고유 번호에만 붙여요
                Dtc(code, "%02d".format(st and 0x7F).takeIf { st and 0x7F != 0 && MakerCode.of(code) != null }, if (st and 0x80 != 0) 0x08 else 0x09, Dtc.Kind.UDS, tx) }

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

    /** 이 주소에 물을 수 있는 통신 방식으로 맞춰요. 상용차는 알아낸 방식 그대로, 승용차는 주소 길이에 맞춰 11비트·29비트를 오가요 */
    private fun ready(tx: String) {
        elm.leaveRaw()
        if (elm.truck != null) elm.truck?.ask?.let { if (elm.protocol != it) elm.select(it) }
        else if (!elm.busUnknown && (elm.home?.isCan == true || tx in elm.rxMap)) elm.tune(Route.of(tx) == Route.CAN29)
    }

    private fun requireCan(tx: String) {
        if (Route.of(tx) == Route.CAN11 || Route.of(tx) == Route.CAN29) ready(tx)
        if (!elm.protocol.isCan && tx !in elm.rxMap) throw ElmException("확장 진단은 CAN 차만 지원해요 (지금: ${elm.protocol.label})")
        if (!elm.profile.extendedDiagnostics) throw ElmException("이 어댑터는 헤더·수신 필터를 지원하지 않아 확장 진단을 못 해요")
    }

    fun defaultRx(tx: String): String {
        val t = tx.uppercase()
        elm.rxMap[t]?.let { return it }
        // 상용차의 29비트는 18DA[대상][진단기] 뿐이에요
        if (elm.truck == null) t.toIntOrNull(16)?.let { v -> EcuHints.forBrand(elm.maker).firstOrNull { it.tx == v }?.let { return "%03X".format(it.rxId) } }
        return Route.rxOf(if (elm.protocol.is29bit && t.length > 5) t.padStart(8, '0') else t)
    }

    /** 읽기 전용 검사를 통과한 요청만 보내요 */
    fun request(tx: String, payloadHex: String, rx: String? = null, checkSafety: Boolean = true): UdsResponse {
        requireCan(tx.uppercase())
        val payload = payloadHex.hexToBytes()
        if (checkSafety) {
            val v = UdsSafety.check(payload)
            if (!v.allowed) throw SecurityException(v.reason)
        }
        return send(tx.uppercase(), rx?.uppercase() ?: defaultRx(tx.uppercase()), payload)
    }

    /**
     * 값 읽기. 진단 세션을 열어야만 주는 항목([session])은 그냥 물어서 거절당하거나 말이 없을 때만 세션을 열고 한 번 더 물어요.
     * 세션은 정의에 적힌 읽기용(01·03·C0·92)만 열고, 시험·프로그래밍 세션은 열지 않아요.
     */
    fun read(tx: String, payloadHex: String, rx: String? = null, session: String? = null): UdsResponse {
        val key = "$tx:$session"; val now = System.currentTimeMillis()
        val r = request(tx, payloadHex, rx)
        if (session == null || session !in READ_SESSIONS) return r
        if (r.positive) { if (key in elm.sessions) elm.sessions[key] = System.currentTimeMillis(); return r }
        if (r.tooLong || r.nrc == 0x78 || now - (elm.sessions[key] ?: 0L) < 4_000) return r
        val t = tx.uppercase()
        if (!runCatching { sendRaw(t, rx?.uppercase() ?: defaultRx(t), "10$session".hexToBytes()).positive }.getOrDefault(false)) return r
        elm.sessions[key] = System.currentTimeMillis()
        return request(tx, payloadHex, rx)
    }

    /** 강제구동 전용: ActuatorSafety 를 통과한 요청만 core 안에서 보내요 */
    internal fun sendRaw(tx: String, rx: String, payload: ByteArray): UdsResponse { requireCan(tx.uppercase()); return send(tx.uppercase(), rx.uppercase(), payload) }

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
        when (Route.of(tx)) { Route.EXT -> return@exclusive viaExt(tx, rx, payload); Route.TP20 -> return@exclusive viaTp20(tx, payload); else -> ready(tx) }
        setHeader(tx)
        setRxFilter(rx)
        if (profile.supportsFlowControl) flowTo(tx)
        val hex = payload.toHex()
        val sid = payload[0].toInt() and 0xFF
        val slowKey = "$tx:%02X".format(sid)
        var patient = slowKey in slowReplies
        if (patient) { setAdaptiveTiming(false); setTimeout(PENDING_WINDOW_MS) } else setTimeout(maxOf(profile.obdTimeoutMs, 300))
        val srcLen = if (protocol.is29bit) 2 else 3
        var puzzled = false
        var pendingUntil = 0L        // 0 = 아직 78 을 본 적 없음
        var hardStop = 0L
        var toSend = hex
        try {
            while (true) {
                val (r, msgs0) = request(toSend, profile.commandTimeoutMs + 2000)
                val overflow = r.error?.uppercase()?.contains("BUFFER FULL") == true
                val msgs = if (overflow || torn) parsePartial(r) else msgs0
                val mine = msgs.filter { it.source.equals(rx.takeLast(srcLen), true) || it.source.equals(rx, true) }
                val pos = mine.firstOrNull { (it.data.firstOrNull()?.toInt()?.and(0xFF)) == sid + 0x40 }
                if (pos != null) {
                    return@exclusive if (!pos.whole) UdsResponse(tx, rx, hex, null, null, if (overflow) "BUFFER FULL" else "답이 중간에 깨졌어요", partial = pos.data)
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
                    // 앞뒤가 안 맞는 답은 글자가 바뀐 걸 수 있어요. 읽기 요청이면 한 번만 더 물어요
                    if (!puzzled && sid in RESEND_OK && !torn) { puzzled = true; continue }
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

    /** 받은 메시지들 가운데 이 요청의 답을 골라요. 78(처리 중)만 있으면 pending */
    private fun pick(tx: String, rx: String, payload: ByteArray, msgs: List<List<Int>>): Pair<UdsResponse?, Boolean> {
        val sid = payload[0].toInt() and 0xFF; val hex = payload.toHex()
        fun bytes(l: List<Int>) = ByteArray(l.size) { l[it].toByte() }
        msgs.firstOrNull { it.firstOrNull() == sid + 0x40 }?.let { return UdsResponse(tx, rx, hex, bytes(it), null) to false }
        val negs = msgs.filter { it.size >= 3 && it[0] == 0x7F && it[1] == sid }
        negs.lastOrNull { it[2] != 0x78 }?.let { return UdsResponse(tx, rx, hex, null, it[2]) to false }
        return null to negs.isNotEmpty()
    }

    /** 확장 주소(BMW·토요타 게이트웨이 뒤 제어기). 읽기는 답이 올 때까지 다시 묻고, 상태를 바꾸는 요청은 한 번만 보내요 */
    private fun viaExt(tx: String, rx: String, payload: ByteArray): UdsResponse {
        val link = ExtLink(elm, tx, rx); link.open()
        val body = payload.map { it.toInt() and 0xFF }; val read = body[0] in RESEND_OK
        var ask = body; val end = System.currentTimeMillis() + PENDING_TOTAL_MS; var waiting = false
        while (true) {
            val msgs = link.ask(ask)
            val (r, pending) = pick(tx, rx, payload, msgs)
            if (r != null) return r
            link.partial?.takeIf { it.firstOrNull() == body[0] + 0x40 }?.let { p -> return UdsResponse(tx, rx, payload.toHex(), null, null, "BUFFER FULL", partial = ByteArray(p.size) { p[it].toByte() }) }
            waiting = waiting || pending
            if (!waiting) return UdsResponse(tx, rx, payload.toHex(), null, null, "응답 없음")
            if (System.currentTimeMillis() > end) return UdsResponse(tx, rx, payload.toHex(), null, 0x78, "처리 중이라는 답만 오고 결과가 안 왔어요")
            Thread.sleep(120); if (!read) ask = listOf(0x3E, 0x00)
        }
    }

    /** 열어 둔 통로를 기억해야 해서 연결마다 하나만 만들어 같이 써요 */
    private val tp20 get() = synchronized(LINKS) { LINKS.getOrPut(elm) { Tp20(elm) } }
    private fun viaTp20(tx: String, payload: ByteArray): UdsResponse {
        val r = tp20.ask(Route.node(tx), payload.map { it.toInt() and 0xFF }) ?: return UdsResponse(tx, "300", payload.toHex(), null, null, "응답 없음")
        return pick(tx, "300", payload, listOf(r)).first ?: UdsResponse(tx, "300", payload.toHex(), null, null, "알아볼 수 없는 응답: " + r.joinToString("") { "%02X".format(it) })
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
            if (Route.of(tx) == Route.EXT && elm.maker in BMWS) { if (hi != 0 || mid != 0 || ftb != 0) out += Dtc(MakerCode.bmw(hi, mid, ftb), null, st, Dtc.Kind.UDS, tx) }
            else dtcOf(hi, mid, ftb, st, format, tx)?.let { out += it }
        }
        return out
    }

    /** 고장코드를 읽는 방법. 제조사와 연식마다 달라요 */
    private enum class Way { UDS, WWH, KWP18, KWP17, OLD13, GM }

    private fun ways(tx: String): List<Way> {
        val m = elm.maker
        val order = when {
            elm.truck != null -> listOf(Way.UDS, Way.WWH, Way.KWP18, Way.KWP17)
            m in GMS && Route.of(tx) == Route.CAN11 -> if (tx.startsWith("2")) listOf(Way.GM, Way.UDS, Way.KWP18) else listOf(Way.UDS, Way.GM, Way.KWP18)
            m in TOYOTAS -> listOf(Way.UDS, Way.OLD13, Way.KWP18)
            m in SESSION_C0 -> listOf(Way.UDS, Way.KWP17, Way.KWP18)
            else -> listOf(Way.UDS, Way.KWP18, Way.KWP17, Way.OLD13)
        }
        val last = elm.dtcWays[tx]?.let { n -> Way.entries.firstOrNull { it.name == n } } ?: return order
        return listOf(last) + (order - last)
    }

    /** 한 가지 방법으로 읽어 본 결과. list 가 null 이면 실패(nrc 또는 note 에 까닭) */
    private class Try(val list: List<Dtc>?, val proto: String = "", val nrc: Int? = null, val note: String? = null)
    private fun UdsResponse.no() = Try(null, nrc = nrc, note = note ?: if (nrc == null) "응답 없음" else null)

    /** 요청을 보내고, '이 세션에선 안 됨'이면 이 제조사의 진단 세션을 열고 한 번 더 */
    private fun ask(tx: String, hex: String): UdsResponse {
        val rx = defaultRx(tx); val r = sendRaw(tx, rx, hex.hexToBytes())
        if (r.nrc != 0x7F && r.nrc != 0x80 && r.nrc != 0x7E) return r
        openSession(tx, uds = hex.startsWith("19") || hex.startsWith("22") || hex == "14FFFFFF")
        return sendRaw(tx, rx, hex.hexToBytes())
    }

    /** 읽기에 필요한 진단 세션 열기. 몇 초 안 물으면 제어기가 스스로 기본 상태로 돌아가요 */
    internal fun openSession(tx: String, uds: Boolean): Boolean {
        val s = if (uds) "1003" else when (elm.maker) { in SESSION_C0 -> "10C0"; in VAGS -> "1089"; Brand.MITSUBISHI, Brand.MERCEDES, Brand.SMART -> "1092"; else -> "1081" }
        return runCatching { sendRaw(tx, defaultRx(tx), s.hexToBytes()).positive }.getOrDefault(false)
    }

    private fun byUds(tx: String, mask: Int): Try {
        val m = if (Route.of(tx) == Route.EXT) mask and ACTIVE_MASK else mask     // 이 길은 느려서 고장인 코드만 물어요
        val r = ask(tx, "1902%02X".format(m))
        if (r.positive) return Try(parseUdsDtcs(r.data!!, tx), "UDS")
        if (!r.tooLong) return r.no()
        val narrow = m and ACTIVE_MASK
        val r2 = if (narrow != 0 && narrow != m) ask(tx, "1902%02X".format(narrow)) else null
        if (r2?.positive == true) return Try(parseUdsDtcs(r2.data!!, tx), PROTO_ACTIVE_ONLY)
        return (r2?.partial ?: r.partial)?.let { Try(parseUdsDtcs(it, tx), PROTO_CUT) } ?: r.no()
    }

    /** 유로6 대형차 엔진은 배출가스 코드를 19 42(WWH-OBD)로만 주기도 해요. 상태는 임시+확정, 묶음 33 은 배출가스 */
    private fun byWwh(tx: String): Try {
        for (q in listOf("1942330CFF", "194233081E")) { val w = ask(tx, q); if (w.positive) return Try(parseWwh(w.data!!, tx), PROTO_WWH); if (w.nrc == 0x11 || w.nrc == null) return w.no() }
        return Try(null, note = "응답 없음")
    }

    /**
     * KWP2000(ISO 14230-3) ReadDTCByStatus. ECU 마다 받는 요청 형식이 달라서, '하위 기능 없음'(12)이면 다른 형식으로 한 번 더 물어요
     * (실차: 현대 KMF 상용차 ABS 가 18 02 FF 00 에 12 로 답함, 현장 기록 2026-12-21)
     */
    private fun byKwp18(tx: String): Try {
        val bmw = Route.of(tx) == Route.EXT && elm.maker in BMWS
        var k = ask(tx, if (bmw) "1802FFFF" else "1802FF00")
        if (k.nrc == 0x12) ask(tx, "1800FF00").let { if (it.positive) k = it }
        if (!k.positive) return k.no()
        return Try(when { Route.of(tx) == Route.TP20 -> parseVag(k.data!!.map { it.toInt() and 0xFF }, tx)
            bmw -> k.data!!.map { it.toInt() and 0xFF }.drop(2).chunked(3).filter { it.size == 3 && (it[0] != 0 || it[1] != 0) }.map { Dtc(MakerCode.bmw(it[0], it[1]), null, kwpStatus(it[2]), Dtc.Kind.UDS, tx) }
            else -> parseKwp(k.data!!, tx) }, "KWP2000")
    }

    /** KWP2000 ReadStatusOfDTC(17): 르노·닛산·푸조 계열의 2000년대 중반~2010년대 초 제어기 */
    private fun byKwp17(tx: String): Try = ask(tx, "17FF00").let { if (it.positive) Try(parseKwp(it.data!!, tx), "KWP2000") else it.no() }

    /** 토요타 계열의 옛 방식(13): 코드 두 바이트씩만 오고 상태는 없어요 */
    private fun by13(tx: String): Try {
        var last = Try(null, note = "응답 없음")
        for (q in if (elm.maker in TOYOTAS) listOf("13B0", "1380") else listOf("13FF00")) {
            val r = ask(tx, q)
            if (r.positive) return Try(r.data!!.map { it.toInt() and 0xFF }.drop(2).chunked(2).filter { it.size == 2 && (it[0] != 0 || it[1] != 0) }.map { Dtc(Dtc.decode(it[0], it[1]), null, null, Dtc.Kind.UDS, tx) }, "KWP2000")
            last = r.no(); if (r.nrc == null) break
        }
        return last
    }

    /**
     * GM(GMW3110) 방식: A9 81 12 로 물으면 코드가 하나씩 따로 떨어진 프레임(81 코드2 종류 상태)으로 와요. 표준 묶음(ISO-TP)이 아니라서 날것으로 받아요.
     * 받는 주소도 달라요: 7E0 → 5E8, 241 → 541. 코드가 00 00 이면 끝이에요.
     */
    private fun byGm(tx: String): Try = elm.exclusive {
        val id = tx.toIntOrNull(16) ?: return@exclusive Try(null, note = "응답 없음")
        val own = "%03X".format(if (id >= 0x700) id - 0x200 + 8 else id + 0x300); val rx = defaultRx(tx)
        elm.tune(false); if (!elm.enterRaw(elm.protocol)) return@exclusive Try(null, note = "어댑터가 지원하지 않음")
        setHeader(tx)
        val differ = own.toInt(16) xor rx.toInt(16)
        if (profile.supportsMask) setRxMask("%03X".format(own.toInt(16) and differ.inv()), "%03X".format(0x7FF and differ.inv())) else setRxFilter(own)
        setAdaptiveTiming(false); setTimeout(300)
        val r = command("03A98112", 8_000)
        val codes = ExtLink.framesOf(r.lines, own).filter { it.size >= 5 && it[0] == 0x81 }
        val neg = ExtLink.framesOf(r.lines, rx).firstOrNull { it.size >= 4 && it[1] == 0x7F && it[3] != 0x78 }?.get(3)
        if (codes.isEmpty()) return@exclusive Try(null, nrc = neg, note = if (neg == null) "응답 없음" else null)
        Try(codes.filter { it[1] != 0 || it[2] != 0 }.map { Dtc(Dtc.decode(it[1], it[2]), "%02X".format(it[3]), gmStatus(it[4]), Dtc.Kind.UDS, tx) }, "GMLAN")
    }

    /**
     * ECU 고장코드 읽기. 제조사에 맞는 방법부터 차례로 해 보고, 통한 방법은 이 연결 동안 기억해요.
     *
     * 상태 마스크 FF 는 ECU 가 아는 코드를 전부(검사 안 끝난 것까지) 돌려줘서 수백 바이트가 되기도 해요.
     * 클론 어댑터는 그 길이를 못 받아요(실차: 스타리아 엔진 ECU 435바이트 → BUFFER FULL, 현장 기록 2026-12-21).
     * 그럴 땐 지금 실패·임시·확정(0D)만 다시 물어요 — 전체 스캔이 '고장'으로 보는 바로 그 코드들이에요.
     * 그래도 길면 받은 데까지만 풀어서 돌려줘요. 돌려주는 이름 뒤에 어떻게 읽었는지 붙어요.
     */
    fun readDtcs(tx: String, statusMask: Int = 0xFF): Pair<String, List<Dtc>> {
        if (Route.of(tx) == Route.TP20) {
            openSession(tx, uds = false)
            val t = byKwp18(tx); if (t.list != null) return t.proto + " · TP 2.0" to t.list
            throw ElmException("$tx 고장코드를 못 읽었어요: ${t.nrc?.let { UdsResponse.nrcName(it) } ?: t.note}")
        }
        val why = mutableListOf<String>(); var silent = 0
        for (w in ways(tx)) {
            val t = when (w) { Way.UDS -> byUds(tx, statusMask); Way.WWH -> byWwh(tx); Way.KWP18 -> byKwp18(tx); Way.KWP17 -> byKwp17(tx); Way.OLD13 -> by13(tx); Way.GM -> byGm(tx) }
            if (t.list != null) { elm.dtcWays[tx] = w.name; return t.proto to t.list }
            why += "${if (w == Way.UDS) "UDS" else if (w == Way.WWH) "WWH" else if (w == Way.GM) "GMLAN" else "KWP"} ${t.nrc?.let { UdsResponse.nrcName(it) } ?: t.note}"
            if (t.nrc == null && ++silent >= 2) break      // 두 가지 방법에 아예 말이 없으면 더 물어도 같아요
        }
        throw ElmException("$tx 고장코드를 못 읽었어요: " + why.distinct().joinToString(" / "))
    }

    /** 고장코드 지우기. 읽을 때 통한 방법에 맞는 요청부터 보내요. 승인 게이트 뒤에서만 불러요. */
    fun clearDtcs(tx: String): UdsResponse {
        if (dev.semanti.scan.core.heavy.KLine.isTx(tx)) return dev.semanti.scan.core.heavy.KLine(elm).clear(tx)
        if (HeavyEcus.isJ1939(tx)) { dev.semanti.scan.core.j1939.J1939.clear(elm, HeavyEcus.addr(tx)!!); return UdsResponse(tx, "", "DM11", ByteArray(1) { 0x54 }, null) }
        requireCan(tx.uppercase())
        if (Route.of(tx) == Route.TP20) { openSession(tx, uds = false); return ask(tx, "14FF00") }
        val order = when (elm.dtcWays[tx]) {
            Way.GM.name, Way.OLD13.name -> listOf("04", "14FF00")          // GM·토요타 옛 방식은 그 제어기에 04 를 보내요
            Way.KWP18.name, Way.KWP17.name -> listOf("14FF00", "14FFFFFF")
            else -> listOf("14FFFFFF", "14FF00")
        }
        var r = ask(tx, order[0])
        if (!r.positive) r = ask(tx, order[1])
        return r
    }

    data class ScanHit(val tx: String, val rx: String, val response: String)
    /** 방금 답한 게 아니라 이 연결에서 앞서 만난 제어기 */
    val SEEN = "seen"

    /** 검색에서 만난 제어기. [silent] 는 물었는데 답이 없던 흔한 제어기(화면에 '응답 없음'으로 적을 것) */
    class Found(val hits: List<ScanHit>, val silent: List<EcuHints.Hint>)

    private fun isTesterReply(d: List<Int>) = d.firstOrNull() == 0x7E || d.firstOrNull() == 0x7F && d.getOrNull(1) == 0x3E
    private fun isTesterReply(d: ByteArray): Boolean = isTesterReply(d.map { it.toInt() and 0xFF })

    /** 연결 유지(3E)를 보내 답하는지. 차의 상태는 아무것도 바꾸지 않아요 */
    private fun ping(tx: String, rx: String, first: Boolean = true): ScanHit? = runCatching {
        when (Route.of(tx)) {
            Route.TP20 -> if (tp20.open(Route.node(tx))) { tp20.close(); ScanHit(tx, "300", "TP 2.0") } else null
            Route.EXT -> { val l = ExtLink(elm, tx, rx); l.open(140)
                (l.ask(listOf(0x3E, 0x00)).ifEmpty { if (tx.startsWith("6F1")) emptyList() else l.ask(listOf(0x3E)) }).firstOrNull { isTesterReply(it) }?.let { r -> ScanHit(tx, rx, r.joinToString("") { "%02X".format(it) }) } }
            else -> {
                ready(tx); elm.setHeader(tx); elm.setRxFilter(rx)
                if (elm.maker in HKMCS) elm.setTimeout(100) else { elm.setAdaptiveTiming(false); elm.setTimeout(140) }
                val n = if (tx.length == 8) 2 else 3
                // GM·토요타의 옛 제어기는 한 바이트짜리 3E 를 써요. 표준 제어기는 그 모양에도 '형식 틀림'이라고는 답해요
                (if (elm.maker in GMS || elm.maker in TOYOTAS) (if (first) listOf("3E", "3E00") else listOf("3E")) else listOf("3E00")).firstNotNullOfOrNull { q ->
                    fun hear() = elm.request(q, 1500).second.let { l -> l.firstOrNull { (it.source.equals(rx, true) || it.source.equals(rx.takeLast(n), true)) && isTesterReply(it.data) } to l.isNotEmpty() }
                    val (hit, noise) = hear(); hit ?: if (noise) hear().first else null }?.let { ScanHit(tx, rx, it.hex) }      // 말은 했는데 못 알아들었으면 한 번 더
            }
        }
    }.getOrNull()?.also { elm.rxMap[tx] = it.rx }

    /** 단체 주소로 한 번 불러 대답한 응답 주소들. 여러 주소를 한꺼번에 받는 필터(ATCF/ATCM)가 되는 어댑터에서만 */
    private fun rollCall(header: String, filter: String, mask: String): List<String> = if (!elm.profile.supportsMask) emptyList() else runCatching {
        ready(header); elm.setHeader(header); elm.setRxMask(filter, mask); elm.setAdaptiveTiming(false); elm.setTimeout(250)
        val r = elm.command("3E00", 4_000); val n = header.length
        r.lines.map { it.replace(" ", "").uppercase() }.filter { l -> l.length > n + 4 && l.all { it.isDigit() || it in 'A'..'F' } && isTesterReply(l.substring(n + 2).chunked(2).mapNotNull { it.toIntOrNull(16) }) }.map { it.substring(0, n) }.distinct()
    }.getOrDefault(emptyList())

    /**
     * 이 차의 제어기 찾기(승용차).
     *  1) 단체로 한 번 불러서 답한 곳  2) 지난번에 만난 곳([known])  3) 이 제조사의 묶음을 순서대로 — 묶음마다 11비트·29비트·확장 주소·TP 2.0 을 오가요
     *  4) [sweep] 이면 진단용 주소 전체를 훑어요(자료가 없는 제조사의 첫 검색, 또는 '정밀 스캔')
     */
    fun find(brand: Brand?, only: Set<Int>? = null, exclude: Set<Int> = emptySet(), known: Map<String, String> = emptyMap(), sweep: Boolean = false, tick: (String, Float) -> Unit = { _, _ -> }): Found {
        if (!elm.profile.extendedDiagnostics) throw ElmException("이 어댑터는 헤더·수신 필터를 지원하지 않아 확장 진단을 못 해요")
        if (brand != null && brand != Brand.OTHER) elm.maker = brand
        val hits = linkedMapOf<String, ScanHit>(); val silent = linkedMapOf<String, EcuHints.Hint>()
        fun add(h: ScanHit?) { if (h != null && h.tx !in hits) hits[h.tx] = h }
        val fams = EcuHints.families(brand); val hints = fams.flatMap { it.hints }
        val total = maxOf(1, known.size + fams.sumOf { f -> f.hints.count { only == null || it.tx in only } }); var done = 0
        fun step() = tick("제어기 찾기", minOf(1f, (++done).toFloat() / total))
        elm.exclusive {
            if (only == null) {
                val x29 = home?.is29bit == true
                val call = if (x29) rollCall(if (brand == Brand.HONDA || brand == Brand.ACURA) "18DBEFF1" else "18DB33F1", "18DAF100", "1FFFFF00") else if (home?.isCan == true) rollCall(if (brand in VAGS) "700" else "7DF", "700", "700") else emptyList()
                call.forEach { rx -> tick("제어기 찾기", 0f)
                    val h = hints.firstOrNull { "%03X".format(it.rxId) == rx && (it.tx in exclude).not() }
                    if (h != null) { rxMap[h.hex] = rx; add(ScanHit(h.hex, rx, "")) }
                    else if (x29) "18DA${rx.takeLast(2)}F1".let { tx -> rxMap[tx] = rx; add(ScanHit(tx, rx, "")) }
                    // 목록에 없는 응답 주소: 제조사들이 쓰는 간격을 하나씩 맞춰 봐요
                    else GAPS.firstNotNullOfOrNull { d -> (rx.toInt(16) - d).takeIf { it in 0x600..0x7FF && it != 0x7DF }?.let { ping("%03X".format(it), rx) } }.let { add(it) }
                }
            }
            known.forEach { (tx, rx) -> step(); if (tx !in hits && (only == null || tx.toInt(16) in only) && tx.toInt(16) !in exclude) add(if (tx in elm.dtcWays) ScanHit(tx, elm.rxMap[tx] ?: rx, SEEN) else ping(tx, rx)) }
            for ((fi, f) in fams.withIndex()) {
                val list = f.hints.filter { (only == null || it.tx in only) && it.tx !in exclude }
                val bmwAll = only == null && f.hints.firstOrNull()?.hex?.startsWith("6F1") == true
                if (bmwAll) bmwCall(f.hints).forEach { add(it) }
                val quiet = mutableListOf<EcuHints.Hint>(); var tried = 0
                for (h in list) {
                    step(); if (h.hex in hits) continue
                    // 이 연결에서 고장코드를 읽어 본 제어기는 있는지 묻지 않고 바로 읽으러 가요
                    if (h.hex in elm.dtcWays && h.hex in elm.rxMap) { add(ScanHit(h.hex, elm.rxMap.getValue(h.hex), SEEN)); continue }
                    if (only == null && f.tryFirst > 0 && tried >= f.tryFirst && list.none { it.hex in hits }) break     // 이 차가 안 쓰는 방식
                    tried++
                    ping(h.hex, "%03X".format(h.rxId), first = tried <= 4)?.let { add(it) } ?: run { quiet += h }
                }
                if (only != null || fi == 0 && list.any { it.hex in hits }) quiet.forEach { silent[it.hex] = it }
                // 옛 폭스바겐 그룹 차로 확인됐으면 나머지 번호도 훑어요
                if (only == null && list.any { Route.of(it.hex) == Route.TP20 && it.hex in hits }) {
                    val have = hits.keys.filter { Route.of(it) == Route.TP20 }.map { Route.node(it) }.toSet() + list.map { Route.node(it.hex) }
                    runCatching { tp20.sweep(have) { i, n -> tick("제어기 더 찾기 $i/$n", i.toFloat() / n) } }.getOrDefault(emptyList()).forEach { n -> "200%02X".format(n).let { tx -> rxMap[tx] = "300"; add(ScanHit(tx, "300", "TP 2.0")) } }
                }
            }
            // 고른 주소가 목록에 없으면(지난번에 훑어서 찾은 제어기 등) 그것도
            only?.filter { t -> hints.none { it.tx == t } && known.keys.none { it.toInt(16) == t } }?.forEach { t -> val tx = "%03X".format(t); ping(tx, defaultRx(tx))?.let { add(it) } ?: run { silent[tx] = EcuHints.Hint(t, EcuHints.nameFor(t, brand) ?: "제어기 ${Route.shown(tx)}") } }
            if (sweep && only == null) sweepAll(brand, hits.keys.toSet(), tick).forEach { add(it) }
            if (hits.isEmpty()) fams.first().hints.filter { it.tx !in exclude && (only == null || it.tx in only) }.forEach { silent[it.hex] = it }
            useFunctionalAddressing()
        }
        return Found(hits.values.toList(), silent.values.filter { it.hex !in hits })
    }

    /** BMW: 전 제어기를 한꺼번에 부르는 번호(DF)로 한 번. 마스크가 되는 어댑터에서만 답을 다 받을 수 있어요 */
    private fun bmwCall(units: List<EcuHints.Hint>): List<ScanHit> = if (!elm.profile.supportsMask) emptyList() else runCatching {
        ExtLink(elm, "6F1DF", "6DF").open(250); elm.setRxMask("600", "700")
        elm.command("DF023E00", 4_000).lines.map { it.replace(" ", "").uppercase() }.filter { it.length > 9 && it[0] == '6' && it.startsWith("F1", 3) }.map { it.substring(1, 3) }.distinct()
            .map { n -> val tx = "6F1$n"; elm.rxMap[tx] = "6$n"; ScanHit(tx, "6$n", "") }.sortedBy { h -> units.indexOfFirst { it.hex == h.tx }.let { if (it < 0) 999 else it } }
    }.getOrDefault(emptyList())

    /** 진단용으로 비워 둔 주소를 전부. 11비트는 7xx, 29비트는 그 제조사의 자리 */
    private fun sweepAll(brand: Brand?, skip: Set<String>, tick: (String, Float) -> Unit): List<ScanHit> {
        val out = mutableListOf<ScanHit>()
        if (elm.home?.is29bit != true) out += sweep(skip) { i, n -> tick("주소 전체 훑기 $i/$n", i.toFloat() / n) }
        val x = when { brand in VOLVOS -> (0..0xFF).map { "1DD016%02X".format(it) }; brand in GMS && skip.any { it.startsWith("14DA") } -> (0..0xFF).map { "14DA%02XF1".format(it) }
            elm.home?.is29bit == true || skip.any { it.startsWith("18DA") } -> (0..0xFF).map { "18DA%02XF1".format(it) }; else -> emptyList() }.filter { it !in skip }
        x.forEachIndexed { i, tx -> tick("주소 전체 훑기 ${i + 1}/${x.size}", (i + 1f) / x.size); ping(tx, Route.rxOf(tx))?.let { out += it } }
        return out
    }

    /** ECU 찾기: 후보 주소마다 연결 유지(3E 00)를 보내 대답하는 곳을 모아요. 아무것도 바꾸지 않아요. */
    fun scan(ids: List<Int>, rxOf: (Int) -> Int = { it + 8 }, onProgress: (Int, Int) -> Unit = { _, _ -> }): List<ScanHit> {
        requireCan("7E0")
        if (elm.protocol.is29bit) return scan29(onProgress = onProgress)
        val hits = mutableListOf<ScanHit>()
        @Suppress("NAME_SHADOWING") val ids = ids.distinct()
        elm.exclusive {
            ids.forEachIndexed { idx, id -> onProgress(idx + 1, ids.size); ping("%03X".format(id), "%03X".format(rxOf(id)))?.let { hits += it } }
            useFunctionalAddressing()
        }
        return hits
    }

    /**
     * 정밀 스캔: 0x700~0x7F7 를 전부 훑어요. 어댑터가 마스크(ATCF/ATCM)를 지원하면 응답 주소가 +8 이 아닌
     * 제조사(르노 +0x20, VW +0x6A 등)도 응답 주소를 알아내요. 안 되면 +8 만 확인해요.
     */
    fun sweep(skip: Set<String> = emptySet(), onProgress: (Int, Int) -> Unit = { _, _ -> }): List<ScanHit> {
        requireCan("7E0")
        if (elm.protocol.is29bit) return scan29(onProgress = onProgress)
        val ids = EcuHints.fullRange().filter { "%03X".format(it) !in skip }
        if (!elm.profile.supportsMask) return scan(ids, onProgress = onProgress)
        val hits = mutableListOf<ScanHit>()
        elm.exclusive {
            ready("7E0"); setTimeout(80)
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
            ready("18DA10F1")     // 다른 화면이 방송을 듣던 중이면 진단 모드로 돌려놓고 시작해요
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
