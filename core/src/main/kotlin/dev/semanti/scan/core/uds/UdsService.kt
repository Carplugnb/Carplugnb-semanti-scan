package dev.semanti.scan.core.uds

import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmException
import dev.semanti.scan.core.elm.hexToBytes
import dev.semanti.scan.core.elm.toHex
import dev.semanti.scan.core.obd.Dtc

data class UdsResponse(val tx: String, val rx: String, val request: String, val data: ByteArray?, val nrc: Int?, val note: String? = null) {
    val positive: Boolean get() = data != null && nrc == null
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

    private fun requireCan() {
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

    /** 안전 검사 없이 보내는 내부용(고장코드 지우기 전용 도구에서만 씀) */
    internal fun send(tx: String, rx: String, payload: ByteArray): UdsResponse = elm.exclusive {
        setHeader(tx)
        setRxFilter(rx)
        if (profile.supportsFlowControl && flowControlHeader != tx) {
            command("ATFCSH $tx"); command("ATFCSD 300000"); command("ATFCSM1")
            flowControlHeader = tx
        }
        setTimeout(maxOf(profile.obdTimeoutMs, 300))
        val hex = payload.toHex()
        var attempt = 0
        while (true) {
            val (r, msgs) = request(hex, profile.commandTimeoutMs + 2000)
            val mine = msgs.filter { it.source.equals(rx.takeLast(if (protocol.is29bit) 2 else 3), true) || it.source.equals(rx, true) }
            if (!r.ok && mine.isEmpty()) {
                return@exclusive UdsResponse(tx, rx, hex, null, null, r.error ?: "응답 없음")
            }
            val sid = payload[0].toInt() and 0xFF
            val pos = mine.firstOrNull { (it.data.firstOrNull()?.toInt()?.and(0xFF)) == sid + 0x40 }
            if (pos != null) return@exclusive UdsResponse(tx, rx, hex, pos.data, null)
            val neg = mine.firstOrNull { it.data.size >= 3 && (it.data[0].toInt() and 0xFF) == 0x7F }
            if (neg != null) {
                val nrc = neg.data[2].toInt() and 0xFF
                if (nrc == 0x78 && attempt < 1) { attempt++; setTimeout(1000); continue }  // 처리 중 → 한 번 더 기다림
                return@exclusive UdsResponse(tx, rx, hex, null, nrc)
            }
            return@exclusive UdsResponse(tx, rx, hex, null, null, "알아볼 수 없는 응답: " + msgs.joinToString { it.source + ":" + it.hex })
        }
        @Suppress("UNREACHABLE_CODE") throw IllegalStateException()
    }

    /** ECU 고장코드 읽기. UDS 19 02 먼저, 안 되면 KWP 18 02 FF 00 */
    fun readDtcs(tx: String, statusMask: Int = 0xFF): Pair<String, List<Dtc>> {
        val r = request(tx, "1902%02X".format(statusMask))
        if (r.positive) {
            val d = r.data!!.map { it.toInt() and 0xFF }
            val out = mutableListOf<Dtc>()
            var i = 3  // 59 02 availabilityMask
            while (i + 3 < d.size) {
                val hi = d[i]; val mid = d[i + 1]; val ftb = d[i + 2]; val st = d[i + 3]; i += 4
                if (hi == 0 && mid == 0 && ftb == 0) continue
                out += Dtc(Dtc.decode(hi, mid), "%02X".format(ftb), st, Dtc.Kind.UDS, tx)
            }
            return "UDS" to out
        }
        val k = request(tx, "1802FF00")
        if (k.positive) {
            val d = k.data!!.map { it.toInt() and 0xFF }
            val out = mutableListOf<Dtc>()
            var i = 2  // 58 개수
            while (i + 2 < d.size) {
                out += Dtc(Dtc.decode(d[i], d[i + 1]), null, d[i + 2], Dtc.Kind.UDS, tx); i += 3
            }
            return "KWP2000" to out
        }
        throw ElmException("$tx 고장코드를 못 읽었어요: UDS ${r.nrc?.let { UdsResponse.nrcName(it) } ?: r.note} / KWP ${k.nrc?.let { UdsResponse.nrcName(it) } ?: k.note}")
    }

    /** 고장코드 지우기(UDS 14 FFFFFF, 안 되면 KWP 14 FF00). 승인 게이트 뒤에서만 불러요. */
    fun clearDtcs(tx: String): UdsResponse {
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
        if (elm.protocol.is29bit) return scan29(onProgress)
        val hits = mutableListOf<ScanHit>()
        elm.exclusive {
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
        if (elm.protocol.is29bit) return scan29(onProgress)
        if (!elm.profile.supportsMask) return scan(EcuHints.fullRange().filter { "%03X".format(it) !in skip }, onProgress = onProgress)
        val ids = EcuHints.fullRange().filter { "%03X".format(it) !in skip }
        val hits = mutableListOf<ScanHit>()
        elm.exclusive {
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

    /** 29bit CAN: 기능 주소(18DB33F1)로 연결 유지를 보내 대답하는 ECU를 모아요. 마스크가 없으면 흔한 주소만 하나씩. */
    fun scan29(onProgress: (Int, Int) -> Unit = { _, _ -> }): List<ScanHit> {
        val hits = linkedMapOf<String, ScanHit>()
        elm.exclusive {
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
            if (hits.isEmpty()) EcuHints.ADDR29.keys.forEachIndexed { i, ta ->
                onProgress(i + 1, EcuHints.ADDR29.size)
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
