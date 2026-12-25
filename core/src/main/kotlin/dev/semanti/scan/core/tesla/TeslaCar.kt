package dev.semanti.scan.core.tesla

import dev.semanti.scan.core.tesla.TeslaException.Kind
import java.io.ByteArrayOutputStream
import java.security.SecureRandom

/** 차와 메시지를 주고받는 관(블루투스 또는 가상 차). 메시지 앞의 길이 두 바이트는 관이 붙이고 떼요 */
interface TeslaPipe {
    fun send(msg: ByteArray)
    /** 시간 안에 온 메시지가 없으면 null */
    fun receive(timeoutMs: Long): ByteArray?
    fun close()
}

/** 잘게 나뉘어 온 블루투스 조각을 메시지로 이어요. 조각 사이가 1초 넘게 벌어지면 앞에 받은 것은 버려요 */
class TeslaFrames(private val clock: () -> Long = System::currentTimeMillis) {
    private var buf = ByteArray(0); private var at = 0L
    fun add(chunk: ByteArray): List<ByteArray> {
        val now = clock(); if (now - at > 1000) buf = ByteArray(0); at = now; buf += chunk
        val out = mutableListOf<ByteArray>()
        while (buf.size >= 2) {
            val n = (buf[0].toInt() and 0xFF shl 8) or (buf[1].toInt() and 0xFF)
            if (n > MAX) { buf = ByteArray(0); break }
            if (buf.size < n + 2) break
            out += buf.copyOfRange(2, n + 2); buf = buf.copyOfRange(n + 2, buf.size)
        }
        return out
    }
    companion object {
        /** 한 메시지의 최대 길이 */ const val MAX = 1024
        fun wrap(msg: ByteArray): ByteArray = byteArrayOf((msg.size shr 8).toByte(), msg.size.toByte()) + msg
    }
}

class TeslaException(val kind: Kind, message: String) : Exception(message) {
    enum class Kind { /** 열쇠가 차에 없음 */ NOT_PAIRED, /** 답이 없음(잠들었거나 멀리 있음) */ NO_ANSWER, /** 차가 바쁨 */ BUSY, /** 권한 없음 */ DENIED, /** 연결이 끊김 */ LOST, /** 그 밖 */ BAD }
}

/**
 * 테슬라와 블루투스로 직접 말하기. 테슬라가 공개한 규격(teslamotors/vehicle-command 의 protocol.md, Apache-2.0)을 그대로 따라요.
 * 이 앱이 보내는 것은 '열쇠 등록 요청'과 '값 읽기'뿐이에요. 문·충전·공조를 움직이는 명령은 만들지 않았고, 열쇠도 읽기 전용이라 차가 받아 주지 않아요.
 */
class TeslaCar(private val pipe: TeslaPipe, val vin: String, private val key: TeslaKey, private val rnd: SecureRandom = SecureRandom(), private val clock: () -> Long = System::currentTimeMillis) {
    /** 차 안의 두 상대. 잠금 쪽(VCSEC)은 차가 자도 답하고, 화면 쪽(인포테인먼트)은 깨어 있을 때만 답해요 */
    enum class Domain(val n: Int) { SECURITY(2), SCREEN(3) }
    private class Session(val shared: ByteArray, val carKey: ByteArray, var epoch: ByteArray, var counter: Long, var zero: Long, var setTime: Long)
    private class Req(val domain: Domain, val address: ByteArray, val uuid: ByteArray, val bytes: ByteArray, /** 답을 풀 때 쓰는 요청의 확인표 */ val hash: ByteArray? = null)
    private class Reply(val fault: Int, val payload: ByteArray?)
    private val sessions = HashMap<Domain, Session>()
    private fun random(n: Int) = ByteArray(n).also { rnd.nextBytes(it) }

    /** 이 차에 우리 열쇠가 등록돼 있는지 물으면서 암호 통신을 맺어요 */
    fun hello(d: Domain, timeoutMs: Long = 4000): Boolean {
        val r = Req(d, random(16), random(16), ByteArray(0)).let { q -> Req(d, q.address, q.uuid, Pb.build { msg(TO) { num(1, d.n) }; msg(FROM) { bytes(2, q.address) }; msg(ASK_INFO) { bytes(1, key.public) }; bytes(UUID, q.uuid) }) }
        val a = exchange(r, timeoutMs)
        if (a.fault == UNKNOWN_KEY || a.fault == INACTIVE_KEY || unlisted) return false
        if (a.fault != 0) throw failure(a.fault)
        return sessions[d] != null
    }
    private var unlisted = false
    /** 열쇠 등록에 대한 차의 대답(다른 것을 묻는 사이에 온 것까지) */
    private var answered: Int? = null

    /**
     * 열쇠 등록 요청. 차 안에서 카드 키를 콘솔에 대고 화면에서 확인해야 등록돼요.
     * @param onWait 카드를 기다리는 동안 남은 시간(초)
     */
    fun pair(seconds: Int = 60, stop: () -> Boolean = { false }, onWait: (Int) -> Unit = {}) {
        val ask = Pb.build { msg(16) { msg(5) { msg(1) { bytes(1, key.public) }; num(4, ROLE_MONITOR) }; msg(6) { num(1, FORM_CLOUD) } } }
        answered = null; pipe.send(Pb.build { msg(1) { bytes(2, ask); num(3, PRESENT_KEY) } })
        val end = clock() + seconds * 1000L; var checkAt = clock() + 3000
        while (clock() < end) {
            if (stop()) throw TeslaException(Kind.BAD, "열쇠 등록을 멈췄어요")
            onWait(((end - clock()) / 1000).toInt())
            pipe.receive(500)?.let { m -> verdict(m)?.let { answered = it } }
            answered?.let { code -> answered = null; if (code == 0) checkAt = 0 else if (code == ALREADY) { hello(Domain.SECURITY); return } else throw TeslaException(Kind.DENIED, PAIR_WHY[code] ?: "차가 열쇠 등록을 받아 주지 않았어요(번호 $code)") }
            if (clock() >= checkAt) { checkAt = clock() + 3000; if (runCatching { hello(Domain.SECURITY, 2000) }.getOrDefault(false)) return }
        }
        throw TeslaException(Kind.NO_ANSWER, "시간 안에 등록되지 않았어요. 카드 키를 컵 홀더 뒤 콘솔에 대고, 차 화면에 뜨는 확인을 눌러 주세요")
    }
    /** 열쇠 등록에 대한 차의 대답. 아직 정해지지 않았으면 null */
    private fun verdict(m: ByteArray): Int? {
        val p = runCatching { Pb.parse(m) }.getOrNull() ?: return null
        val from = if (p.has(FROM) || p.has(TO)) p.bytes(PAYLOAD)?.let { runCatching { Pb.parse(it) }.getOrNull() } else p
        val st = from?.msg(4)?.msg(3) ?: return null
        return st.int(1) ?: 0
    }

    /** 문·잠금·잠듦 상태. 차가 자고 있어도 답해요. 돌려주는 것은 VehicleStatus */
    fun body(timeoutMs: Long = 4000): Pb {
        for (i in 0 until 3) { Pb.parse(send(Domain.SECURITY, Pb.build { msg(1) }, sealed = false, timeoutMs)).msg(1)?.let { return it }; Thread.sleep(300) }   // 다른 일을 하느라 바쁘면 '기다려'만 와요
        throw TeslaException(Kind.BUSY, "차가 바빠요. 잠시 뒤 다시 해 주세요")
    }

    /** 값 읽기. 한 번에 한 묶음씩 물어요(답이 길면 차가 못 보내요). 돌려주는 것은 VehicleData */
    fun read(what: TeslaState, timeoutMs: Long = 6000): Pb {
        val r = Pb.parse(send(Domain.SCREEN, Pb.build { msg(2) { msg(1) { msg(what.ask) } } }, sealed = true, timeoutMs))
        r.msg(1)?.let { st -> if (st.int(1) == 1) throw TeslaException(Kind.BAD, "차가 값을 주지 않았어요" + (st.msg(2)?.str(1)?.let { ": $it" } ?: "")) }
        return r.msg(2) ?: Pb.EMPTY
    }

    /** 보내고 답 받기. 바쁘거나 시계가 어긋났으면 고쳐서 다시 보내요 */
    private fun send(d: Domain, payload: ByteArray, sealed: Boolean, timeoutMs: Long): ByteArray {
        val end = clock() + timeoutMs; var last: TeslaException? = null
        for (i in 0 until 5) {
            if (sealed && sessions[d] == null && !hello(d, (end - clock()).coerceIn(500, 4000))) throw TeslaException(Kind.NOT_PAIRED, UNPAIRED)
            val left = end - clock(); if (left <= 0) break
            val a = exchange(if (sealed) seal(d, payload) else plain(d, payload), left)
            if (a.fault == 0) return a.payload ?: ByteArray(0)
            last = failure(a.fault)
            when (a.fault) {
                in RESYNC -> if (i > 0) sessions.remove(d)              // 답에 새 시계가 같이 와요. 그래도 안 되면 처음부터 다시 맺어요
                in LATER -> Thread.sleep(minOf(400L * (i + 1), maxOf(0L, end - clock())))
                else -> throw last
            }
        }
        throw last ?: TeslaException(Kind.NO_ANSWER, SILENT)
    }

    private fun plain(d: Domain, payload: ByteArray): Req { val at = random(16); val id = random(16)
        return Req(d, at, id, Pb.build { msg(TO) { num(1, d.n) }; msg(FROM) { bytes(2, at) }; bytes(PAYLOAD, payload); bytes(UUID, id); num(FLAGS, ENCRYPT_REPLY) }) }

    /** 규격의 AES-GCM 방식: 요청마다 하나씩 커지는 번호와 5초짜리 유효 시간을 같이 잠가요 */
    private fun seal(d: Domain, payload: ByteArray): Req {
        val s = sessions.getValue(d); val at = random(16); val id = random(16); val nonce = random(12)
        val counter = ++s.counter; val until = (clock() - s.zero) / 1000 + 5
        val meta = tlv(0, byteArrayOf(GCM)) + tlv(1, byteArrayOf(d.n.toByte())) + tlv(2, vin.toByteArray(Charsets.US_ASCII)) + tlv(3, s.epoch) + tlv(4, be32(until)) + tlv(5, be32(counter)) + tlv(7, be32(ENCRYPT_REPLY)) + END
        val box = TeslaKey.seal(s.shared, nonce, TeslaKey.sha256(meta), payload); val body = box.copyOf(box.size - 16); val tag = box.copyOfRange(box.size - 16, box.size)
        return Req(d, at, id, Pb.build {
            msg(TO) { num(1, d.n) }; msg(FROM) { bytes(2, at) }; bytes(PAYLOAD, body)
            msg(SIGN) { msg(1) { bytes(1, key.public) }; msg(5) { bytes(1, s.epoch); bytes(2, nonce); num(3, counter); fixed32(4, until.toInt()); bytes(5, tag) } }
            bytes(UUID, id); num(FLAGS, ENCRYPT_REPLY)
        }, byteArrayOf(GCM) + tag)
    }

    /** 보낸 요청에 맞는 답을 기다려요. 다른 것(문 열림 알림 등)은 흘려보내요 */
    private fun exchange(r: Req, timeoutMs: Long): Reply {
        unlisted = false; pipe.send(r.bytes)
        val end = clock() + timeoutMs; val seen = HashSet<Long>()
        while (true) {
            val left = end - clock(); if (left <= 0) throw TeslaException(Kind.NO_ANSWER, SILENT)
            val raw = pipe.receive(left) ?: continue; val m = runCatching { Pb.parse(raw) }.getOrNull() ?: continue
            if (m.msg(FROM)?.int(1) != r.domain.n || m.msg(TO)?.bytes(2)?.contentEquals(r.address) != true) { verdict(raw)?.let { answered = it }; continue }
            val id = m.bytes(REQ_UUID); if (id != null && id.isNotEmpty() && !id.contentEquals(r.uuid)) continue   // 잠금 쪽은 메모리가 모자라 이 번호를 비워 보내요
            val fault = m.msg(STATUS)?.int(2) ?: 0
            val fresh = m.bytes(INFO)?.let { info(r, m, it) }
            // 확인표가 안 맞는 인사는 없던 일로 치고 진짜 답을 더 기다려요
            if (fresh != null && fault == 0 && !m.has(PAYLOAD)) { if (fresh) return Reply(0, null) else continue }
            val body = m.bytes(PAYLOAD); val lock = m.msg(SIGN)?.msg(9)
            if (lock != null && body != null) {
                val s = sessions[r.domain] ?: continue; val n = lock.long(2) ?: 0
                val meta = tlv(0, byteArrayOf(GCM_REPLY)) + tlv(1, byteArrayOf(r.domain.n.toByte())) + tlv(2, vin.toByteArray(Charsets.US_ASCII)) + tlv(5, be32(n)) + tlv(7, be32(m.long(FLAGS) ?: 0)) + tlv(8, r.hash ?: ByteArray(0)) + tlv(9, be32(fault.toLong())) + END
                val open = runCatching { TeslaKey.open(s.shared, lock.bytes(1) ?: ByteArray(12), TeslaKey.sha256(meta), body + (lock.bytes(3) ?: ByteArray(16))) }.getOrNull() ?: continue   // 확인표가 안 맞으면 버려요
                if (!seen.add(n)) continue
                return Reply(fault, open)
            }
            // 잠근 요청에 잠그지 않은 답이 오면(2024.38 보다 옛 소프트웨어) 그대로 써요
            val op = m.msg(STATUS)?.int(1)
            if (fault == 0 && op == WAIT) return Reply(BUSY, null)
            return Reply(fault, body)
        }
    }

    /** 차가 알려 준 시계와 번호. 공통 열쇠로 확인표를 맞춰 보고, 맞을 때만 받아들여요 */
    private fun info(r: Req, m: Pb, raw: ByteArray): Boolean {
        val p = runCatching { Pb.parse(raw) }.getOrNull() ?: return false
        if (p.int(5) == 1) { unlisted = true; return true }
        val carKey = p.bytes(2) ?: return false; val old = sessions[r.domain]
        val shared = if (old != null && old.carKey.contentEquals(carKey)) old.shared else runCatching { key.shared(carKey) }.getOrNull() ?: return false
        val meta = tlv(0, byteArrayOf(HMAC)) + tlv(2, vin.toByteArray(Charsets.US_ASCII)) + tlv(6, r.uuid) + END
        val want = TeslaKey.hmac(TeslaKey.hmac(shared, "session info".toByteArray()), meta + raw)
        if (!java.security.MessageDigest.isEqual(want, m.msg(SIGN)?.msg(6)?.bytes(1) ?: return false)) return false
        val epoch = p.bytes(3) ?: ByteArray(16); val counter = p.long(1) ?: 0; val time = p.long(4) ?: 0; val zero = clock() - time * 1000
        if (old == null || old.shared !== shared) { sessions[r.domain] = Session(shared, carKey, epoch, counter, zero, time); return true }
        if (!old.epoch.contentEquals(epoch) || old.setTime <= time) { if (!old.epoch.contentEquals(epoch)) old.counter = counter else old.counter = maxOf(old.counter, counter); old.epoch = epoch; old.zero = zero; old.setTime = time }
        return true
    }

    fun close() = runCatching { pipe.close() }

    companion object {
        // RoutableMessage 의 칸 번호
        internal const val TO = 6; internal const val FROM = 7; internal const val PAYLOAD = 10; internal const val STATUS = 12; internal const val SIGN = 13; internal const val ASK_INFO = 14; internal const val INFO = 15
        internal const val REQ_UUID = 50; internal const val UUID = 51; internal const val FLAGS = 52
        internal const val GCM: Byte = 5; internal const val HMAC: Byte = 6; internal const val GCM_REPLY: Byte = 9
        internal val END = byteArrayOf(0xFF.toByte())
        /** 답을 잠가서 보내 달라는 표시 */ internal const val ENCRYPT_REPLY = 2L
        /** 읽기 전용(Vehicle Monitor). 차의 상태를 바꾸는 명령은 이 열쇠로 할 수 없어요 */ const val ROLE_MONITOR = 5
        private const val FORM_CLOUD = 9; private const val PRESENT_KEY = 2; private const val WAIT = 1; private const val ALREADY = 13
        private const val BUSY = 1; private const val UNKNOWN_KEY = 3; private const val INACTIVE_KEY = 4
        private val RESYNC = setOf(5, 6, 15, 17); private val LATER = setOf(1, 2, 11)
        internal fun tlv(tag: Int, v: ByteArray) = byteArrayOf(tag.toByte(), v.size.toByte()) + v
        internal fun be32(v: Long) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())

        const val UNPAIRED = "이 차에 앱의 열쇠가 아직 없어요. 열쇠 등록부터 해 주세요"
        const val SILENT = "차가 답하지 않아요. 차 가까이에서, 문을 열거나 화면을 켠 뒤 다시 해 주세요"
        private fun failure(code: Int) = when (code) {
            1, 2, 11 -> TeslaException(Kind.BUSY, "차가 바빠요. 잠시 뒤 다시 해 주세요")
            UNKNOWN_KEY, INACTIVE_KEY -> TeslaException(Kind.NOT_PAIRED, UNPAIRED)
            7 -> TeslaException(Kind.DENIED, "이 열쇠로는 볼 수 없는 값이에요")
            12 -> TeslaException(Kind.BAD, "차대번호가 이 차와 달라요. 차 화면의 차대번호를 다시 확인해 주세요")
            14 -> TeslaException(Kind.DENIED, PAIR_WHY.getValue(4))
            18 -> TeslaException(Kind.BAD, "차에 차대번호가 들어 있지 않아요. 서비스센터에서 확인해야 해요")
            21 -> TeslaException(Kind.DENIED, "차에서 모바일 접근을 꺼 뒀어요. 차 화면의 안전 메뉴에서 켜 주세요")
            9, 13 -> TeslaException(Kind.BAD, "이 차의 소프트웨어가 지원하지 않는 값이에요")
            else -> TeslaException(Kind.BAD, "차가 오류로 답했어요(번호 $code)")
        }
        /** 열쇠 등록이 안 된 까닭 */
        private val PAIR_WHY = mapOf(
            3 to "차에 등록할 수 있는 열쇠가 꽉 찼어요. 차 화면의 잠금 메뉴에서 안 쓰는 열쇠를 지워 주세요", 4 to "차에 등록할 수 있는 열쇠가 꽉 찼어요. 차 화면의 잠금 메뉴에서 안 쓰는 열쇠를 지워 주세요",
            5 to "이 카드 키로는 열쇠를 더할 수 없어요. 차 주인의 카드 키가 필요해요", 14 to "차 안에서 카드 키를 콘솔에 대고 해야 해요", 24 to "차 화면에서 거절을 눌렀어요. 다시 하려면 열쇠 등록을 한 번 더 눌러 주세요",
            25 to "카드 키를 대지 않아서 시간이 지났어요. 다시 누르고 카드 키를 콘솔에 대 주세요", 26 to "차 화면에서 확인을 누르지 않아서 시간이 지났어요. 다시 해 주세요", 27 to "발레 모드에서는 열쇠를 더할 수 없어요", 28 to "열쇠 등록이 취소됐어요",
        )
    }
}
