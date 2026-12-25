package dev.semanti.scan.core

import dev.semanti.scan.core.NoisyLink.Kind
import dev.semanti.scan.core.elm.AdapterCalibrator
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmTransport
import dev.semanti.scan.core.elm.LineStyle
import dev.semanti.scan.core.elm.ObdProtocol
import dev.semanti.scan.core.elm.ResponseParser
import dev.semanti.scan.core.heavy.HeavySearch
import dev.semanti.scan.core.heavy.Volts
import dev.semanti.scan.core.history.ScanHistory
import dev.semanti.scan.core.diag.Kb
import dev.semanti.scan.core.diag.Reads
import dev.semanti.scan.core.diag.Router
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.Emission
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.FullScan
import dev.semanti.scan.core.obd.Mode06Result
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.obd.ScanReport
import dev.semanti.scan.core.obd.SystemResult.State
import dev.semanti.scan.core.obd.Uas
import dev.semanti.scan.core.report.ReportHtml
import dev.semanti.scan.core.sim.FakeElm327
import dev.semanti.scan.core.sim.FakeTruck
import dev.semanti.scan.core.diag.TripWatch
import dev.semanti.scan.core.uds.UdsService
import dev.semanti.scan.core.vehicle.Brand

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

    // 답이 통째로 빠지면 '코드 없음'과 똑같이 생겼어요. 엔진 제어기가 말하는 코드 수와 견줘서 가려내요
    fun link(lose: Int): Pair<FakeElm327, ElmConnection> { val c = FakeElm327(quirks = FakeElm327.Quirks(lose03 = lose)); val l = ElmConnection(c); AdapterCalibrator(l).run("답 빠짐") {}; return c to l }
    link(1).let { (c, l) -> val r = FullScan(l).run(c.vin); check("확정 코드 답이 한 번 빠지면 다시 읽어서 찾음", r.obdDtcs.map { it.code }.toSet() == setOf("P0300", "P0171", "P0420") && r.obdUnread.isEmpty(), r.obdDtcs.map { it.code } to r.obdUnread) }
    link(99).let { (c, l) ->
        val r = FullScan(l).run(c.vin); check("확정 코드 답이 번번이 빠지면 '없음'이 아니라 '못 읽음'", r.obdUnread == listOf("확정") && r.obdSystem().note.orEmpty().startsWith("엔진 제어기는 확정 고장코드가 2개라고 하는데 하나도 못 읽었어요"), r.obdUnread to r.obdSystem().note)
        check("표준 OBD 재검색도 못 읽었다고 말함", FullScan(l).scanOne("OBD", "표준 OBD").note.orEmpty().startsWith("엔진 제어기는"), null)
        val o = ObdService(l); val rd = o.readiness(); val d = o.allDtcs(ready = rd)
        val calm = rd.map { x -> x.copy(mil = false, monitors = x.monitors.map { it.copy(complete = true) }) }
        // 같은 결과를 말하는 다른 자리들: 기록 비교, 보고서, 질문에 답하기
        val clean = r.copy(obdDtcs = emptyList(), systems = r.systems.map { it.copy(state = if (it.state == State.FAULT) State.OK else it.state, dtcs = emptyList()) })
        val was = clean.copy(obdUnread = emptyList(), obdDtcs = listOf(Dtc("P0300", kind = Dtc.Kind.STORED, ecu = "7E8")))
        fun n(m: Map<String, Any?>, k: String) = (m[k] as List<*>).size
        check("기록 비교: 못 읽은 표준 코드를 '고쳐짐'이라고 하지 않음", ScanHistory.compare(was.toMap(), clean.toMap()).let { n(it, "cleared") == 0 && n(it, "unchecked") == 1 } && ScanHistory.compare(was.toMap(), clean.copy(obdUnread = emptyList()).toMap()).let { n(it, "cleared") == 1 && n(it, "unchecked") == 0 }, ScanHistory.compare(was.toMap(), clean.toMap()))
        check("보고서·한 줄 결과: 못 읽은 곳이 있으면 '읽은 곳에는'", "읽은 곳에는 고장코드 없음" in ReportHtml.render(clean.toMap()) && clean.brief == "읽은 곳에는 고장코드가 없어요 · 못 읽은 곳 1" && clean.copy(obdUnread = emptyList()).brief == "고장코드가 없어요" && was.brief == "표준 OBD 고장코드 1개", clean.brief to was.brief)
        val kb = Kb.default
        fun ask(q: String, rep: ScanReport?) = Reads.run(l, Router.route(q)!!, rep, kb = kb)!!
        check("질문: 코드를 못 읽었으면 없다고 하지 않음", ask("지금 고장코드 있어?", null).verdict.let { "끝까지 못 읽" in it || "고장코드 " in it && "끝까지 못 읽은 곳" in it } && ask("지금 고장코드 있어?", clean).verdict.startsWith("읽은 곳에는 고장코드가 없어요"), ask("지금 고장코드 있어?", null).verdict to ask("지금 고장코드 있어?", clean).verdict)
        fun here(rep: ScanReport?) = ask("C1200 이 뭐야?", rep).rows.first { it.name == "이 차" }.value
        check("질문: 엔진만 읽고 ABS 코드가 없다고 하지 않음", here(null) == "읽은 곳에는 없어요" && here(clean) == "읽은 곳에는 없어요" && here(clean.copy(obdUnread = emptyList())) == "떠 있지 않아요", here(null))
        check("배출가스 검사: 코드를 못 읽었으면 통과라고 하지 않음", Emission.check(calm, emptyList(), d.unread).level == "unknown" && Emission.check(calm.map { it.copy(dtcCount = 0) }, emptyList()).level == "pass", Emission.check(calm, emptyList(), d.unread))
        val reg = dev.semanti.scan.core.tools.DiagnosticTools.build(object : dev.semanti.scan.core.tools.VehicleHost { override val elm = l; override val signalSet: dev.semanti.scan.core.vehicle.SignalSet? = null
            override fun connect() = emptyMap<String, Any?>(); override fun status() = emptyMap<String, Any?>() }, dev.semanti.scan.core.tools.ApprovalGate { _, _, _, _ -> false })
        check("AI 도구: 못 읽은 코드를 '없음'으로 주지 않음", reg.call("obd_read_dtcs", emptyMap()).text.let { "\"unread\"" in it && "확정" in it }, reg.call("obd_read_dtcs", emptyMap()).text.take(300))
    }
    link(0).let { (c, l) -> c.write("04\r".toByteArray()); c.read(ByteArray(256), 500); val o = ObdService(l); val d = o.allDtcs(ready = o.readiness()); check("정말 코드가 없는 차는 그대로 '없음'", d.list.isEmpty() && d.unread.isEmpty(), d.list to d.unread) }

    // 상용차: 센서값은 방송하는데 고장코드 방송(DM1)은 안 들리는 엔진을 '정상'이라고 하지 않아요
    FakeTruck(FakeTruck.Kind.BROADCAST).let { car -> val dm = Regex("1[0-9A-F]F?E?(FECA|ECFF|EBFF|FECB)00[0-9A-F]*")
        val l = ElmConnection(object : ElmTransport by car {
            private var left = ByteArray(0)
            override fun read(buffer: ByteArray, timeoutMs: Long): Int {
                if (left.isEmpty()) { val b = ByteArray(4096); val n = car.read(b, timeoutMs); if (n <= 0) return n; left = String(b, 0, n, Charsets.US_ASCII).split('\r').filterNot { dm.containsMatchIn(it.replace(" ", "")) }.joinToString("\r").toByteArray(Charsets.US_ASCII); if (left.isEmpty()) return 0 }
                val n = minOf(buffer.size, left.size); System.arraycopy(left, 0, buffer, 0, n); left = left.copyOfRange(n, left.size); return n
            } })
        val was = Volts.truck; Volts.truck = true
        try { AdapterCalibrator(l).run("고장 방송 없음", findCar = false) {}; HeavySearch(l).run(null); val eng = FullScan(l).run(null, brandHint = Brand.HYUNDAI).systems.firstOrNull { it.name.startsWith("엔진") }
            check("상용차: 고장 방송을 못 들은 엔진은 '정상'이 아니라 '못 읽음'", eng != null && eng.state == State.ERROR && eng.note.orEmpty().startsWith("고장코드 방송을 듣지 못했어요"), eng) } finally { Volts.truck = was } }

    // 흡기압의 끝값을 따로 알려 주는 고과급 엔진(PID 4F)
    ElmConnection(FakeElm327(quirks = FakeElm327.Quirks(diesel = true, maxMap = 510))).let { l -> AdapterCalibrator(l).run("고과급") {}; val v = ObdService(l).readPids(listOf(Pids.find("map")!!, Pids.find("rpm")!!)).firstOrNull { it.def.key == "map" }?.value
        check("흡기압 배율을 따로 알려 주는 엔진: 절반으로 읽지 않음", v != null && v in 96.0..104.0, v) }

    // 온보드 시험: 음수가 있는 단위, 한쪽만 있는 기준, 아직 안 돈 시험
    fun m6(id: Int, value: Int, min: Int, max: Int) = Mode06Result("7E8", 0x21, 0x80, id, Uas.raw(id, value shr 8, value and 0xFF), Uas.raw(id, min shr 8, min and 0xFF), Uas.raw(id, max shr 8, max and 0xFF))
    check("온보드 시험: 음수 기준(-10~+10℃)을 불합격으로 읽지 않음", m6(0x96, 0xFFE2, 0xFF9C, 0x0064).let { it.pass && !it.near && it.text == "-3 ℃" && it.range == "-10~10 ℃" } && !m6(0x96, 0xFF38, 0xFF9C, 0x0064).pass, m6(0x96, 0xFFE2, 0xFF9C, 0x0064).let { it.text to it.range })
    check("온보드 시험: 기준이 한쪽만 있으면 그쪽만 봄", m6(0x01, 5, 0, 190).let { it.pass && !it.near && it.range == "190 이하" } && m6(0x01, 185, 0, 190).near && m6(0x0A, 0x1400, 0x1300, 0xFFFF).let { it.near && it.range.endsWith("이상") } && m6(0x24, 3, 0, 0xFFFF).let { !it.near && it.range == "기준 없음" }, m6(0x0A, 0x1400, 0x1300, 0xFFFF).range)
    check("온보드 시험: 아직 안 돈 시험은 합격도 불합격도 아님", m6(0x01, 0, 0, 0).let { !it.done && !it.near && it.text == "–" }, null)

    // 시운전: 진단기가 글자를 흘린 직후의 튐은 차 탓으로 보지 않아요
    fun drop(shaky: Boolean): Int { val w = TripWatch(EngineKind.GASOLINE); var n = 0
        for (i in 0..80) { val t = i * 0.3; if (shaky && i == 39) w.shaky(t); n += w.feed(t, mapOf("rpm" to if (i == 40) 0.0 else 2000.0, "speed" to 60.0, "load" to 30.0, "coolant" to 90.0)).size }; return n }
    check("시운전: 진짜 끊김은 잡고, 진단기가 흘린 것은 넘김", drop(false) >= 1 && drop(true) == 0, drop(false) to drop(true))
}
