package dev.semanti.scan.core

import dev.semanti.scan.core.elm.AdapterCalibrator
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmTransport
import dev.semanti.scan.core.obd.FullScan
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.obd.SystemResult
import dev.semanti.scan.core.sim.FakeElm327
import kotlin.random.Random

/**
 * 글자나 줄이 빠지는 싸구려 진단기 흉내. 차에서 온 답(16진수 줄)만 망가뜨리고, 무엇을 망가뜨렸는지 세요.
 * 진짜 고장코드를 못 읽는 건 어쩔 수 없어도, 없는 코드를 만들거나 못 읽은 것을 '정상'이라고 하면 안 돼요.
 */
class NoisyLink(private val car: ElmTransport, private val kind: Kind, private val rate: Double, seed: Int, private val reboot: () -> Unit = { (car as? FakeElm327)?.reboot() }) : ElmTransport {
    enum class Kind(val label: String) { CHAR("글자가 빠짐"), LINE("줄이 통째로 빠짐"), FLIP("글자가 바뀜"), MARK("오류 표시가 붙음"), ERROR("오류 말만 옴"), JUNK("엉뚱한 글자가 섞임"), PROMPT("끝 표시가 빠짐"), REBOOT("진단기가 저절로 다시 켜짐"), LATE("답이 늦게 옴") }
    private val rnd = Random(seed); private val pending = StringBuilder(); private var out = ByteArray(0); var hurt = 0; @Volatile var on = false
    private var holdUntil = 0L
    override val name = "잡음 진단기"
    override fun close() {}
    /** 설정 명령의 답(OK)도 망가뜨릴지 */
    var all = false
    override fun write(data: ByteArray) {
        if (on && kind == Kind.REBOOT && rnd.nextDouble() < rate) { hurt++; if (rnd.nextBoolean()) { car.write(data); reboot() } else { reboot(); car.write(data) } } else car.write(data)
    }
    private fun spoil(l: String): String? {
        val hex = l.trim().replace(" ", ""); if (!on || kind == Kind.PROMPT || kind == Kind.REBOOT || hex.isEmpty() || !all && (hex.length < 5 || !hex.all { it.isDigit() || it in 'A'..'F' }) || rnd.nextDouble() >= rate) return l
        hurt++
        return when (kind) {
            Kind.CHAR -> rnd.nextInt(l.length).let { l.removeRange(it, minOf(l.length, it + 1 + rnd.nextInt(3))) }
            Kind.LINE -> null
            Kind.FLIP -> rnd.nextInt(l.length).let { l.replaceRange(it, it + 1, "0123456789ABCDEF".random(rnd).toString()) }
            Kind.MARK -> "$l <DATA ERROR"
            Kind.ERROR -> listOf("CAN ERROR", "BUFFER FULL", "<RX ERROR", "STOPPED").random(rnd)
            Kind.JUNK -> rnd.nextInt(l.length).let { l.replaceRange(it, it + 1, "\u0011?~K\u00FF.z".random(rnd).toString()) }
            Kind.PROMPT, Kind.REBOOT -> l
            Kind.LATE -> { holdUntil = System.currentTimeMillis() + 2_600; l }
        }
    }
    override fun read(buffer: ByteArray, timeoutMs: Long): Int {
        if (out.isEmpty()) {
            val b = ByteArray(4096); val n = car.read(b, timeoutMs); if (n < 0) return n
            pending.append(String(b, 0, n, Charsets.US_ASCII))
            val done = StringBuilder()
            while (true) { val i = pending.indexOf("\r"); if (i < 0) break; val l = pending.substring(0, i); pending.delete(0, i + 1); spoil(l)?.let { done.append(it).append('\r') } }
            if (pending.contains(">")) { if (on && kind == Kind.PROMPT && rnd.nextDouble() < rate / 4) hurt++ else done.append(pending); pending.clear() }
            out = done.toString().toByteArray(Charsets.US_ASCII)
        }
        val left = holdUntil - System.currentTimeMillis(); if (left > 0) { Thread.sleep(minOf(left, timeoutMs)); if (System.currentTimeMillis() < holdUntil) return 0 }
        if (out.isEmpty()) return 0
        val n = minOf(buffer.size, out.size); System.arraycopy(out, 0, buffer, 0, n); out = out.copyOfRange(n, out.size); return n
    }
}

/** 잡음 속에서 전체 검색을 여러 번: 없는 코드를 몇 번 만들었나, 못 읽은 고장을 몇 번 '정상'이라고 했나. 개발용 */
object NoiseBench {
    private val OBD = setOf("P0300", "P0171", "P0420"); private val UNIT = mapOf("7E0" to setOf("P0300", "P0171"), "7D1" to setOf("C1611"), "7C6" to setOf("U1100"))
    private val MANY = (0 until 108).map { i -> dev.semanti.scan.core.obd.Dtc.decode(0x24 + i / 50, 0x10 + i % 50 * 3) }.toSet()
    data class Sum(var runs: Int = 0, var hurt: Int = 0, var ghost: Int = 0, var falseOk: Int = 0, var missed: Int = 0, var gone: Int = 0, var boom: Int = 0, var ms: Long = 0, val seen: MutableMap<String, Int> = sortedMapOf())
    fun run(kind: NoisyLink.Kind, rate: Double, n: Int, quirks: FakeElm327.Quirks = FakeElm327.Quirks(), base: Int = 0, all: Boolean = false): Sum {
        val s = Sum()
        repeat(n) { i ->
            val car = FakeElm327(quirks = quirks); val link = NoisyLink(car, kind, rate, base + i * 7 + kind.ordinal); val e = ElmConnection(link); link.all = all; link.on = all
            if (runCatching { AdapterCalibrator(e).run("잡음") {} }.isFailure) { s.seen.merge("맞춤 실패", 1, Int::plus); return@repeat }; link.on = true; val t = System.currentTimeMillis()
            val r = runCatching { FullScan(e).run(car.vin) }.getOrElse { s.boom++; s.seen.merge("꺼짐 ${it.javaClass.simpleName}", 1, Int::plus); null }
            link.on = false; s.runs++; s.hurt += link.hurt; s.ms += System.currentTimeMillis() - t
            if (r != null) {
                val bad = r.obdDtcs.map { it.code }.filter { it !in OBD } + r.systems.flatMap { u -> u.dtcs.map { it.code }.filter { it !in UNIT[u.tx].orEmpty() && !(u.tx == "7E0" && quirks.manyDtcsOn != null && (it == "P0301" || it in MANY)) }.map { "${u.tx}:$it" } }
                if (bad.isNotEmpty()) { s.ghost++; bad.forEach { s.seen.merge(it, 1, Int::plus) } }
                val wrong = listOf("7E0", "7D1").filter { tx -> r.systems.firstOrNull { it.tx == tx }?.state == SystemResult.State.OK }
                if (wrong.isNotEmpty()) { s.falseOk++; wrong.forEach { s.seen.merge("$it 정상이라 함", 1, Int::plus) } }
                if (r.obdDtcs.map { it.code }.toSet() != OBD) s.missed++
                if (r.systems.any { it.state == SystemResult.State.NO_RESPONSE && it.tx in setOf("7E0", "7E1", "7D1", "7D2", "7D4", "7C6", "7B3") }) s.gone++
            }
        }
        return s
    }
    /** 센서값을 여러 바퀴 읽어 말이 안 되는 값(튄 값)이 몇 번 나왔는지, 빈 바퀴는 몇 번인지 */
    fun values(kind: NoisyLink.Kind, rate: Double, rounds: Int, seed: Int = 1): Triple<Int, Int, Int> {
        val car = FakeElm327(); val link = NoisyLink(car, kind, rate, seed); val e = ElmConnection(link); AdapterCalibrator(e).run("잡음") {}; link.on = true; val o = ObdService(e)
        val want = mapOf("rpm" to 770.0..860.0, "coolant" to 88.0..88.0, "map" to 29.0..35.0, "ltft1" to 9.0..10.0, "speed" to 0.0..0.0, "ecu_voltage" to 14.0..14.2, "maf" to 3.4..3.6, "iat" to 30.0..30.0)
        var odd = 0; var empty = 0; val defs = want.keys.mapNotNull { Pids.find(it) }
        repeat(rounds) { val v = o.readPids(defs).filter { it.ecu == "7E8" }; if (v.isEmpty()) empty++; odd += v.count { it.value !in want.getValue(it.def.key) } }
        return Triple(odd, empty, link.hurt)
    }
    @JvmStatic fun main(a: Array<String>) {
        if (a.getOrNull(0) == "test") { noiseTests { n, ok, d -> println((if (ok) "  ok   " else "  실패 ") + n + if (ok) "" else "  → $d") }; return }
        if (a.getOrNull(0) == "truck") {
            for (kind in dev.semanti.scan.core.sim.FakeTruck.Kind.entries) {
                fun scan(noise: NoisyLink.Kind?, seed: Int): Pair<Set<String>?, Int> { val t = dev.semanti.scan.core.sim.FakeTruck(kind); val l = NoisyLink(t, noise ?: NoisyLink.Kind.LINE, a.getOrNull(1)?.toDouble() ?: 0.02, seed); val e = ElmConnection(l)
                    AdapterCalibrator(e).run("트럭", findCar = false); dev.semanti.scan.core.heavy.HeavySearch(e).run(null); l.on = noise != null
                    val r = runCatching { FullScan(e).run(null, brandHint = dev.semanti.scan.core.vehicle.Brand.HYUNDAI) }.getOrNull()
                    return r?.let { x -> (x.obdDtcs.map { "OBD:" + it.full } + x.systems.flatMap { u -> u.dtcs.map { "${u.tx}:${it.full}" } } + x.systems.filter { it.state == SystemResult.State.OK }.map { "${it.tx}:정상" }).toSet() } to l.hurt }
                val clean = scan(null, 0).first!!; println("${kind.name} 멀쩡할 때 ${clean.size}가지")
                for (k in listOf(NoisyLink.Kind.CHAR, NoisyLink.Kind.LINE)) { var ghost = 0; var lack = 0; var hurt = 0; val what = sortedMapOf<String, Int>()
                    repeat(8) { i -> val (got, h) = scan(k, 100 + i); hurt += h; if (got == null) { what.merge("멈춤", 1, Int::plus) } else { val g = got - clean; val m = clean - got; if (g.isNotEmpty()) ghost++; if (m.isNotEmpty()) lack++; g.forEach { what.merge("+$it", 1, Int::plus) }; m.forEach { what.merge("-$it", 1, Int::plus) } } }
                    println("   ${k.label}: 망가진 줄 $hurt · 없던 것이 생김 $ghost/8 · 빠짐 $lack/8  ${what.entries.sortedByDescending { it.value }.take(6)}") } }
            return }
        if (a.getOrNull(0) == "values") { NoisyLink.Kind.entries.filter { it != NoisyLink.Kind.LATE && it != NoisyLink.Kind.PROMPT }.forEach { k -> val (odd, empty, hurt) = values(k, 0.03, 3000); println("${k.label.padEnd(12)} 3000바퀴 · 망가진 줄 $hurt · 튄 값 $odd · 빈 바퀴 $empty") }; return }
        val n = a.getOrNull(0)?.toInt() ?: 40; val rate = a.getOrNull(1)?.toDouble() ?: 0.03; val long = "long" in a; val all = "all" in a
        println("줄마다 ${rate * 100}% 로 망가뜨리고 전체 검색 ${n}번씩" + if (long) " (코드 109개인 엔진)" else "" + if (all) " (맞춤부터, 설정 명령의 답까지)" else "")
        NoisyLink.Kind.entries.filter { a.getOrNull(2)?.takeIf { it != "-" }?.let { k -> it.name == k } ?: (it != NoisyLink.Kind.LATE) }.forEach { k -> val s = run(k, rate, n, if (long) FakeElm327.Quirks(manyDtcsOn = "7E0") else FakeElm327.Quirks(), all = all)
            println("${k.label.padEnd(12)} 망가진 줄 ${s.hurt} · 없는 코드 ${s.ghost}번 · 고장을 정상이라 함 ${s.falseOk}번 · 표준 코드 빠짐 ${s.missed}번 · 제어기 놓침 ${s.gone}번 · 멈춤 ${s.boom} · 평균 ${s.ms / maxOf(1, s.runs)}ms  ${s.seen.entries.sortedByDescending { it.value }.take(8)}") }
    }
}
