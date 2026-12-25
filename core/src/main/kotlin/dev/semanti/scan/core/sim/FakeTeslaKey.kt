package dev.semanti.scan.core.sim

import dev.semanti.scan.core.tesla.Pb
import dev.semanti.scan.core.tesla.PbOut
import dev.semanti.scan.core.tesla.TeslaCar
import dev.semanti.scan.core.tesla.TeslaKey
import dev.semanti.scan.core.tesla.TeslaPipe
import java.security.SecureRandom
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * 블루투스로 말하는 가상 테슬라(차 쪽). 데모와 검사에서 써요.
 * 공식 규격대로 열쇠 등록, 암호 통신, 값 읽기에 답하고, 읽기 말고 다른 것을 시키면 거절하고 [refused] 에 세어 둬요.
 */
class FakeTeslaKey(val vin: String = "LRWYGCEK5MC123456", /** 카드 키를 대기까지 걸리는 시간 */ private val tapMs: Long = 4000) : TeslaPipe {
    private class Side(val key: TeslaKey, var epoch: ByteArray, var zero: Long, var counter: Long = 0)
    private val rnd = SecureRandom(); private fun rand(n: Int) = ByteArray(n).also { rnd.nextBytes(it) }
    private val sides = mapOf(2 to Side(TeslaKey.create(), rand(16), System.currentTimeMillis() - 90_000), 3 to Side(TeslaKey.create(), rand(16), System.currentTimeMillis() - 90_000))
    private val allowed = HashSet<String>(); private val inbox = LinkedBlockingQueue<ByteArray>(); private var replies = 0L
    /** 차가 잠들었는지. 잠들면 화면 쪽은 답하지 않아요 */ @Volatile var asleep = false
    /** 읽기가 아닌 것을 시킨 횟수. 늘 0 이어야 해요 */ var refused = 0; private set
    /** 위치를 물은 횟수. 늘 0 이어야 해요 */ var askedPlace = 0; private set
    /** 한 번씩 부릴 말썽: busy(바쁨) · epoch(다시 켜짐) · forge(가짜 답) · deny(등록 거절) · spoil(도중에 바뀐 답) */
    val trouble = java.util.concurrent.ConcurrentLinkedQueue<String>()
    private fun hit(t: String) = trouble.remove(t)
    @Volatile var charging = false
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    fun forget() = allowed.clear()

    override fun receive(timeoutMs: Long): ByteArray? = inbox.poll(maxOf(1L, timeoutMs), TimeUnit.MILLISECONDS)
    override fun close() {}
    override fun send(msg: ByteArray) {
        val m = Pb.parse(msg); val to = m.msg(TeslaCar.TO)?.int(1)
        if (to == null) { pair(m); return }
        val side = sides[to] ?: return; val from = m.msg(TeslaCar.FROM)?.bytes(2) ?: return; val uuid = m.bytes(TeslaCar.UUID) ?: ByteArray(16)
        if (to == 3 && asleep) return
        fun reply(fault: Int = 0, block: PbOut.() -> Unit) = inbox.put(Pb.build { msg(TeslaCar.TO) { bytes(2, from) }; msg(TeslaCar.FROM) { num(1, to) }; if (fault != 0) msg(TeslaCar.STATUS) { num(1, 2); num(2, fault) }; block(); if (to != 2) bytes(TeslaCar.REQ_UUID, uuid); bytes(TeslaCar.UUID, rand(16)) })
        fun info(pub: ByteArray, listed: Boolean, spoil: Boolean = false): Pair<ByteArray, ByteArray> {
            val b = Pb.build { num(1, side.counter + if (spoil) 999 else 0); bytes(2, side.key.public); bytes(3, side.epoch); fixed32(4, ((System.currentTimeMillis() - side.zero) / 1000).toInt()); if (!listed) num(5, 1) }
            val meta = TeslaCar.tlv(0, byteArrayOf(TeslaCar.HMAC)) + TeslaCar.tlv(2, vin.toByteArray()) + TeslaCar.tlv(6, uuid) + TeslaCar.END
            return b to TeslaKey.hmac(TeslaKey.hmac(side.key.shared(pub), "session info".toByteArray()), meta + b).also { if (spoil) it[3] = (it[3] + 1).toByte() }
        }
        fun PbOut.session(p: Pair<ByteArray, ByteArray>) { bytes(TeslaCar.INFO, p.first); msg(TeslaCar.SIGN) { msg(6) { bytes(1, p.second) } } }
        m.msg(TeslaCar.ASK_INFO)?.bytes(1)?.let { pub -> val ok = hex(pub) in allowed
            if (!ok && to == 3) { reply(3) {}; return }
            if (hit("forge")) reply { session(info(pub, ok, spoil = true)) }
            reply { session(info(pub, ok)) }; return }
        val body = m.bytes(TeslaCar.PAYLOAD) ?: return; val lock = m.msg(TeslaCar.SIGN)
        if (to == 2) { if (lock != null || Pb.parse(body).msg(1) == null) { refused++; reply(7) {}; return }
            reply { bytes(TeslaCar.PAYLOAD, Pb.build { msg(1) { msg(1) { if (!asleep) num(1, 0) }; num(2, 1); num(3, if (asleep) 2 else 1); num(4, 2) } }) }; return }
        val pub = lock?.msg(1)?.bytes(1); val g = lock?.msg(5); if (pub == null || g == null || hex(pub) !in allowed) { reply(3) {}; return }
        if (hit("busy")) { reply(1) {}; return }
        if (hit("epoch")) { side.epoch = rand(16); side.zero = System.currentTimeMillis(); side.counter = 0 }
        val now = (System.currentTimeMillis() - side.zero) / 1000; val until = g.long(4) ?: 0; val n = g.long(3) ?: 0
        val bad = when { g.bytes(1)?.contentEquals(side.epoch) != true -> 15; until < now -> 17; n <= side.counter -> 6; else -> 0 }
        if (bad != 0) { reply(bad) { session(info(pub, true)) }; return }
        val meta = TeslaCar.tlv(0, byteArrayOf(TeslaCar.GCM)) + TeslaCar.tlv(1, byteArrayOf(3)) + TeslaCar.tlv(2, vin.toByteArray()) + TeslaCar.tlv(3, side.epoch) + TeslaCar.tlv(4, TeslaCar.be32(until)) + TeslaCar.tlv(5, TeslaCar.be32(n)) + TeslaCar.tlv(7, TeslaCar.be32(m.long(TeslaCar.FLAGS) ?: 0)) + TeslaCar.END
        val tag = g.bytes(5) ?: return; val k = side.key.shared(pub)
        val plain = runCatching { TeslaKey.open(k, g.bytes(2)!!, TeslaKey.sha256(meta), body + tag) }.getOrNull() ?: run { reply(5) { session(info(pub, true)) }; return }
        side.counter = n; val ask = Pb.parse(plain).msg(2)?.msg(1) ?: run { refused++; reply(7) {}; return }; if (ask.has(7)) askedPlace++
        val res = Pb.build { msg(1) { num(1, 0) }; msg(2) { data(ask) } }; val c = ++replies; val nonce = rand(12)
        val rm = TeslaCar.tlv(0, byteArrayOf(TeslaCar.GCM_REPLY)) + TeslaCar.tlv(1, byteArrayOf(3)) + TeslaCar.tlv(2, vin.toByteArray()) + TeslaCar.tlv(5, TeslaCar.be32(c)) + TeslaCar.tlv(7, TeslaCar.be32(2)) + TeslaCar.tlv(8, byteArrayOf(TeslaCar.GCM) + tag) + TeslaCar.tlv(9, TeslaCar.be32(0)) + TeslaCar.END
        val box = TeslaKey.seal(k, nonce, TeslaKey.sha256(rm), res)
        fun out(x: ByteArray) = reply { bytes(TeslaCar.PAYLOAD, x.copyOf(x.size - 16)); msg(TeslaCar.SIGN) { msg(9) { bytes(1, nonce); num(2, c); bytes(3, x.copyOfRange(x.size - 16, x.size)) } }; num(TeslaCar.FLAGS, 2) }
        if (hit("spoil")) out(box.copyOf().also { it[2] = (it[2] + 1).toByte() })
        out(box)
    }
    private fun pair(m: Pb) {
        val s = m.msg(1) ?: return; val add = s.bytes(2)?.let { Pb.parse(it) }?.msg(16)?.msg(5); val key = add?.msg(1)?.bytes(1)
        // 읽기 전용(5)이 아닌 열쇠를 넣으려 하면 데모 차는 받아 주지 않아요
        if (s.int(3) != 2 || key == null || add.int(4) != TeslaCar.ROLE_MONITOR) { refused++; return }
        inbox.put(Pb.build { msg(4) { num(1, 1) } })
        val deny = hit("deny")
        Thread { Thread.sleep(tapMs); if (deny) inbox.put(Pb.build { msg(4) { num(1, 2); msg(3) { num(1, 24); num(3, 2) } } }) else { allowed += hex(key); inbox.put(Pb.build { msg(4) { num(1, 0); msg(3) { num(3, 0) } } }) } }.apply { isDaemon = true }.start()
    }
    private fun PbOut.data(ask: Pb) {
        if (ask.has(2)) msg(3) { msg(1) { msg(if (charging) 5 else 2) }; num(104, 80); float(111, 201.0); float(112, 176.5); num(114, 62); num(115, 61); msg(35) { msg(if (charging) 3 else 2) }; num(127, if (charging) 1 else 0)
            if (charging) { float(116, 8.4); num(119, 222); num(120, 32); num(121, 31); num(122, 7); num(142, 95); msg(28) { msg(2) } } }
        if (ask.has(3)) msg(4) { float(101, 22.5); float(102, 18.5); num(110, 0); num(122, 0) }
        if (ask.has(4)) msg(5) { msg(1) { msg(2) }; float(106, 0.0); num(103, 0); num(105, 4_250_830L) }
        if (ask.has(8)) msg(9) { for (i in 101..110) num(i, 0); num(113, 0); msg(19) { msg(1) } }
        if (ask.has(14)) msg(19) { float(2, 2.85); float(3, 2.88); float(4, 2.85); float(5, 2.2); for (i in 10..17) num(i, if (i == 17) 1 else 0); float(18, 2.9); float(19, 2.9) }
        if (ask.has(17)) msg(23) { msg(1) { msg(1) } }
    }
}
