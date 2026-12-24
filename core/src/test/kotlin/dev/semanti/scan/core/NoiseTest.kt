package dev.semanti.scan.core

import dev.semanti.scan.core.NoisyLink.Kind
import dev.semanti.scan.core.elm.AdapterCalibrator
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmTransport
import dev.semanti.scan.core.elm.LineStyle
import dev.semanti.scan.core.elm.ObdProtocol
import dev.semanti.scan.core.elm.ResponseParser
import dev.semanti.scan.core.history.ScanHistory
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.FullScan
import dev.semanti.scan.core.obd.SystemResult.State
import dev.semanti.scan.core.report.ReportHtml
import dev.semanti.scan.core.sim.FakeElm327
import dev.semanti.scan.core.diag.TripWatch
import dev.semanti.scan.core.uds.UdsService

/** 글자나 줄을 흘리는 진단기로 읽어도 없는 고장을 만들지 않고, 못 읽은 것을 '없음'이라고 하지 않는지 */
fun noiseTests(check: (String, Boolean, Any?) -> Unit) {
    // 여러 줄짜리 답: 22 F1 90 에 대한 차대번호(20바이트)
    fun read(l: List<String>) = ResponseParser.read(l, ObdProtocol.CAN_11_500)
    val whole = read(listOf("7E8101462F1904B4E41", "7E82147543431415850", "7E8224D353132333435"))
    check("긴 답: 다 오면 온전함", !whole.torn && whole.messages.single().let { it.whole && it.data.size == 20 }, whole.messages)
    val gap = read(listOf("7E8101462F1904B4E41", "7E8224D353132333435"))
    check("긴 답: 가운데 줄이 빠지면 앞부분만 믿음", gap.torn && gap.messages.single().let { !it.whole && it.data.size == 6 }, gap.messages)
    check("긴 답: 같은 줄이 두 번 와도 괜찮음", read(listOf("7E8101462F1904B4E41", "7E82147543431415850", "7E82147543431415850", "7E8224D353132333435")).let { !it.torn && it.messages.single().data.size == 20 }, null)
    check("긴 답: 첫 줄이 빠지면 답으로 안 침", read(listOf("7E82147543431415850", "7E8224D353132333435")).let { it.torn && it.messages.isEmpty() }, null)
    check("짧은 답: 적힌 길이보다 짧으면 깨진 것", read(listOf("7E8064302030001")).torn && read(listOf("7E806430203000171")).let { !it.torn && it.messages.single().data.size == 6 }, null)
    val st = LineStyle(); repeat(3) { ResponseParser.read(listOf("7E80443010300000000"), ObdProtocol.CAN_11_500, st) }
    check("8바이트로 채워 보내는 차: 두 글자 빠진 줄을 알아봄", ResponseParser.read(listOf("7E80643020300017100"), ObdProtocol.CAN_11_500, st).let { !it.torn } && ResponseParser.read(listOf("7E806430300017100"), ObdProtocol.CAN_11_500, st).torn, null)
    val k = LineStyle()
    fun sum(h: String) = h + "%02X".format(h.chunked(2).sumOf { it.toInt(16) } and 0xFF)
    repeat(2) { ResponseParser.read(listOf(sum("84F11058010000")), ObdProtocol.KWP_FAST, k) }
    check("K라인: 검사합이 안 맞는 줄은 버림", ResponseParser.read(listOf(sum("85F1105801030060")), ObdProtocol.KWP_FAST, k).let { it.messages.size == 1 } && ResponseParser.read(listOf(sum("85F1105801030060").replaceRange(12, 13, "9")), ObdProtocol.KWP_FAST, k).torn, null)

    for (kind in listOf(Kind.CHAR, Kind.LINE, Kind.JUNK, Kind.MARK, Kind.ERROR)) NoiseBench.run(kind, 0.04, 25, all = true).let { s ->
        check("${kind.label}: 전체 검색 25번에 없는 코드·가짜 정상·빠짐 없음", s.ghost == 0 && s.falseOk == 0 && s.boom == 0 && s.missed + s.gone <= 1 && s.hurt > 50, s) }
    for (kind in listOf(Kind.CHAR, Kind.LINE)) NoiseBench.run(kind, 0.02, 30, FakeElm327.Quirks(manyDtcsOn = "7E0")).let { s -> check("코드 109개인 엔진에서 ${kind.label}: 없는 코드·가짜 정상 없음", s.ghost == 0 && s.falseOk == 0 && s.boom == 0, s) }
    NoiseBench.run(Kind.REBOOT, 0.02, 20).let { s -> check("진단기가 저절로 다시 켜져도 이어서 끝까지", s.ghost == 0 && s.falseOk == 0 && s.boom == 0 && s.missed + s.gone <= 1 && s.hurt > 10, s) }
    NoiseBench.run(Kind.PROMPT, 0.08, 3).let { s -> check("끝 표시가 빠져도 몇 초씩 멈추지 않음", s.boom == 0 && s.missed + s.gone == 0 && s.ms / maxOf(1, s.runs) < 3_500 && s.hurt > 0, s) }
    for (kind in listOf(Kind.CHAR, Kind.LINE, Kind.JUNK, Kind.REBOOT)) NoiseBench.values(kind, 0.03, 400).let { (odd, empty, hurt) -> check("${kind.label}: 센서값이 튀거나 끊기지 않음", odd == 0 && empty == 0 && hurt > 10, Triple(odd, empty, hurt)) }

    // 소거처럼 상태를 바꾸는 요청: 방금 어댑터가 다시 켜졌어도 고른 제어기로만 나가야 해요
    val car = FakeElm327(); val sent = ArrayList<String>()
    val e = ElmConnection(object : ElmTransport by car { override fun write(data: ByteArray) { sent += String(data).trim(); car.write(data) } })
    AdapterCalibrator(e).run("소거") {}; val u = UdsService(e); u.readDtcs("7D1"); car.reboot(); sent.clear()
    val r = u.clearDtcs("7D1"); val at = sent.indexOf("14FFFFFF")
    check("다시 켜진 뒤 소거: 주소를 다시 맞추고 한 번만 보냄", r.positive && at > 0 && sent.take(at).lastOrNull { it.startsWith("ATSH") } == "ATSH 7D1" && sent.count { it.startsWith("14") } == 1, sent)

    // 표준 고장코드(03)의 답만 번번이 깨지는 연결
    val c2 = FakeElm327(); val e2 = ElmConnection(object : ElmTransport by c2 {
        private var left = ByteArray(0)
        override fun read(buffer: ByteArray, timeoutMs: Long): Int {
            if (left.isEmpty()) { val b = ByteArray(4096); val n = c2.read(b, timeoutMs); if (n <= 0) return n; left = String(b, 0, n, Charsets.US_ASCII).replace(Regex("7E80643[0-9A-F]*\r"), "").toByteArray(Charsets.US_ASCII) }
            val n = minOf(buffer.size, left.size); System.arraycopy(left, 0, buffer, 0, n); left = left.copyOfRange(n, left.size); return n
        } })
    AdapterCalibrator(e2).run("03 만 깨짐") {}; val rep = FullScan(e2).run(c2.vin)
    check("표준 코드를 못 읽으면 '없음'이 아니라 '못 읽음'", rep.obdUnread == listOf("확정") && rep.obdDtcs.map { it.code } == listOf("P0420") && rep.toMap()["obdUnread"] != null && "끝까지 못 읽음" in ReportHtml.render(rep.toMap()), rep.obdUnread to rep.obdDtcs.map { it.code })
    check("표준 OBD 재검색도 읽은 것만", FullScan(e2).scanOne("OBD", "표준 OBD").let { it.dtcs.map { d -> d.code } == listOf("P0420") }, null)
    check("못 읽은 곳이 있는 결과의 이름", rep.copy(obdDtcs = emptyList()).let { it.missed == listOf("표준 OBD") && it.obdSystem().state == State.ERROR } && !ScanHistory.silent(rep.toMap()), rep.missed)

    // 시운전: 진단기가 글자를 흘린 직후의 튐은 차 탓으로 보지 않아요
    fun drop(shaky: Boolean): Int { val w = TripWatch(EngineKind.GASOLINE); var n = 0
        for (i in 0..80) { val t = i * 0.3; if (shaky && i == 39) w.shaky(t); n += w.feed(t, mapOf("rpm" to if (i == 40) 0.0 else 2000.0, "speed" to 60.0, "load" to 30.0, "coolant" to 90.0)).size }; return n }
    check("시운전: 진짜 끊김은 잡고, 진단기가 흘린 것은 넘김", drop(false) >= 1 && drop(true) == 0, drop(false) to drop(true))
}
