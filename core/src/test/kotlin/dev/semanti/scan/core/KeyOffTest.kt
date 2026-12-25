package dev.semanti.scan.core

import dev.semanti.scan.core.community.RepairCase
import dev.semanti.scan.core.diag.Collector
import dev.semanti.scan.core.diag.DiagSession
import dev.semanti.scan.core.diag.Need
import dev.semanti.scan.core.diag.Reads
import dev.semanti.scan.core.diag.Route
import dev.semanti.scan.core.elm.AdapterCalibrator
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ObdProtocol
import dev.semanti.scan.core.history.ScanHistory
import dev.semanti.scan.core.obd.FullScan
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.obd.ScanReport
import dev.semanti.scan.core.obd.SystemResult.State
import dev.semanti.scan.core.report.ReportHtml
import dev.semanti.scan.core.sim.FakeElm327

/** 키를 끈 채 꽂았을 때: '고장코드 없음'이라고 하지 않고, 키를 켜면 다시 연결하지 않아도 이어서 되는지 */
fun keyOffTests(check: (String, Boolean, Any?) -> Unit) {
    fun ok(n: String, c: Boolean, d: Any? = null) = check(n, c, d)

    val car = FakeElm327(); car.ignition = false
    val e = ElmConnection(car); val cal = AdapterCalibrator(e).run("키 끈 차")
    ok("키 끈 차: 어댑터는 맞춰지고 차는 못 찾음", cal.profile.extendedDiagnostics && !e.heard && e.busUnknown, e.protocol)
    val off = FullScan(e).run(null)
    ok("키 끈 차: 검색 결과가 '모름'", off.silent && off.toMap()["note"] == ScanReport.SILENT, off.systems.size)
    ok("키 끈 차: 표준 OBD 재검색도 '응답 없음'", FullScan(e).scanOne("OBD", "표준 OBD").state == State.NO_RESPONSE)
    val f = Collector.collect(e, off, seconds = 1.0)
    ok("키 끈 차: 진단이 '읽은 것 없음'을 앎", f.quiet && DiagSession(f).problems.isEmpty(), f)
    ok("키 끈 차: '고장코드 있어?'에 없다고 하지 않음", Reads.run(e, Route(Need.CODES), null)?.verdict == ScanReport.SILENT, Reads.run(e, Route(Need.CODES), null))
    ok("키 끈 차: 전압은 알려 줌", Reads.run(e, Route(Need.BATTERY), null)!!.rows.any { it.name == "배터리 전압" && it.value.endsWith("V") }, Reads.run(e, Route(Need.BATTERY), null))

    car.ignition = true; Thread.sleep(2_100)
    val rpm = ObdService(e).readPids(listOf(Pids.find("rpm")!!))
    ok("키를 켜면 다시 연결하지 않아도 값이 나옴", rpm.any { it.value > 500 } && e.protocol == ObdProtocol.CAN_11_500 && e.heard, rpm to e.protocol)
    val on = FullScan(e).run(null)
    ok("키를 켜면 제어기까지 다 찾음", on.systems.count { it.state.answered } >= 7 && on.faultCount >= 2, on.systems.map { it.tx to it.state })

    // 키를 켜자마자 검색부터 누른 경우
    val car2 = FakeElm327(); car2.ignition = false; val e2 = ElmConnection(car2); AdapterCalibrator(e2).run("키 끈 차"); val t0 = System.currentTimeMillis()
    ok("답 없는 차에는 거듭 묻지 않음", !e2.awake() && e2.request("0100").first.elapsedMs == 0L && FullScan(e2).run(null).silent && System.currentTimeMillis() - t0 < 1_500, System.currentTimeMillis() - t0)
    car2.ignition = true; Thread.sleep(2_100)
    ok("키 켜고 바로 검색해도 제어기까지 다 찾음", FullScan(e2).run(null).systems.count { it.state.answered } >= 7)

    // 검색하다 키를 끔
    car.ignition = false
    val gone = FullScan(e).run(null)
    ok("붙은 뒤 키를 끄면 전부 응답 없음", gone.silent && gone.systems.all { it.state == State.NO_RESPONSE }, gone.systems.map { it.state })
    val cmp = ScanHistory.compare(on.toMap(), gone.toMap())
    ok("전후 비교: 답이 없던 검색으로 '고쳐짐'이라고 하지 않음", (cmp["cleared"] as List<*>).isEmpty() && (cmp["unchecked"] as List<*>).size >= 3, cmp)
    ok("기록: 답이 없던 검색 표시", ScanHistory.silent(gone.toMap()) && !ScanHistory.silent(on.toMap()))
    val case = RepairCase("k1", 0, "KNAGT41AXM5", "기아", "K5", 2021, 80000, listOf("P0300"), "", "", "", "")
    ok("수리 확인: 답이 없던 재스캔은 통과 아님", RepairCase.verify(case, on.toMap(), gone.toMap(), 9).let { !it.first && "답하지 않았어요" in it.second })
    // 엔진만 빼고 읽은 재스캔
    val part = on.copy(obdDtcs = emptyList(), readiness = emptyList(), systems = on.systems.filter { it.tx != "7E0" }.map { it.copy(dtcs = emptyList(), state = State.OK) })
    ok("수리 확인: 그 제어기를 안 읽은 재스캔은 통과 아님", RepairCase.verify(case, on.toMap(), part.toMap(), 9).let { !it.first && "P0300" in it.second && "읽지 못해" in it.second }, RepairCase.verify(case, on.toMap(), part.toMap(), 9))
    val fixed = on.copy(obdDtcs = emptyList(), systems = on.systems.map { it.copy(dtcs = emptyList(), state = if (it.state.answered) State.OK else it.state) })
    ok("수리 확인: 다 읽고 코드가 없으면 통과", RepairCase.verify(case, on.toMap(), fixed.toMap(), 9).first && (ScanHistory.compare(on.toMap(), fixed.toMap())["unchecked"] as List<*>).isEmpty())
    val html = ReportHtml.render(gone.toMap(), "K5")
    ok("리포트: 답이 없던 차를 정상이라고 적지 않음", "고장코드 없음" !in html && "판정할 수 없어요" in html)
    val half = on.copy(obdDtcs = emptyList(), systems = on.systems.mapIndexed { i, s -> s.copy(dtcs = emptyList(), state = if (i < 2) State.OK else State.SKIPPED) })
    ok("리포트: 안 본 시스템을 드러냄", ReportHtml.render(half.toMap(), "K5").let { "응답 시스템 2 · 검색 안 함" in it && "class='ok'>검색 안 함" !in it })

    // 통신 방식을 아주 오래 찾는 어댑터: 기다리다 멈추고, 뒤늦은 답이 다음 명령에 섞이지 않게
    val slow = FakeElm327(quirks = FakeElm327.Quirks(slowSearch = 60_000)); slow.ignition = false; val e5 = ElmConnection(slow); e5.searchMs = 400
    val c5 = AdapterCalibrator(e5).run("오래 찾는 어댑터")
    ok("찾기가 긴 어댑터: 멈추고 이어 감", !e5.heard && c5.protocol != ObdProtocol.CAN_11_500 && (e5.batteryVoltage() ?: 0.0) in 11.0..15.0 && e5.command("ATI").lines == listOf("ELM327 v1.5"), e5.log.tail(12))
    slow.ignition = true
    ok("찾기가 긴 어댑터: 키를 켜면 찾음", e5.findCar() && e5.protocol == ObdProtocol.CAN_11_500 && FullScan(e5).run(null).systems.count { it.state.answered } >= 7, e5.log.tail(12))

    // 연결 확인은 통신 기록을 채우지 않음
    val last = e.log.tail(1); e.batteryVoltage(quiet = true); ok("연결 확인은 통신 기록에 남기지 않음", e.log.tail(1) == last)
    // 진단기를 뽑음
    val pulled = FakeElm327(); val e6 = ElmConnection(pulled); AdapterCalibrator(e6).run("뽑힐 진단기"); val was = e6.dead; pulled.unplugged = true
    ok("진단기를 뽑으면 끊긴 연결로 표시", !was && runCatching { e6.batteryVoltage() }.isFailure && e6.dead)

    // 표준 OBD 에 답하지 않는 차(일부 전기차): 제어기에 직접 물어서 찾아요
    val ev = FakeElm327(quirks = FakeElm327.Quirks(noObd = true)); val e3 = ElmConnection(ev); AdapterCalibrator(e3).run("OBD 안 하는 차")
    ok("표준 OBD 를 안 하는 차: 자동 찾기는 실패", !e3.heard && e3.busUnknown)
    ok("표준 OBD 를 안 하는 차: 제어기에 직접 물어 찾음", e3.findCar(auto = false) && e3.protocol == ObdProtocol.CAN_11_500)
    ok("표준 OBD 를 안 하는 차: 전체 검색이 됨", FullScan(e3).run(null).let { r -> !r.silent && r.systems.count { it.state.answered } >= 7 })
    ev.ignition = false; val e4 = ElmConnection(ev); AdapterCalibrator(e4).run("OBD 안 하는 차"); ok("못 찾으면 자동 찾기로 돌려놓음", !e4.findCar() && e4.busUnknown && !e4.heard)
    ev.ignition = true; ok("그 뒤 키를 켜면 찾음", e4.findCar() && !e4.busUnknown)

    // 붙은 뒤에 키를 껐다 켜기: 통신 방식을 잃지 않고 꺼진 것과 켜진 것을 알아채요
    val key = FakeElm327(); val e7 = ElmConnection(key); AdapterCalibrator(e7).run("껐다 켜는 차"); val p7 = e7.protocol; val a7 = e7.answers(); key.ignition = false; val b7 = e7.answers(); val t7 = System.currentTimeMillis(); e7.answers(); val took = System.currentTimeMillis() - t7; key.ignition = true
    ok("답하던 차가 꺼졌다 켜진 것을 앎", a7 && !b7 && e7.answers() && e7.protocol == p7 && FullScan(e7).run(null).systems.count { it.state.answered } >= 7, "$a7 $b7 ${took}ms ${e7.protocol}")
    ev.ignition = true; val c4 = e4.answers(); ev.ignition = false; val d4 = e4.answers(); ev.ignition = true; ok("표준 OBD 를 안 하는 차도 켜져 있는지 앎", c4 && !d4 && e4.answers() && FullScan(e4).run(null).systems.count { it.state.answered } >= 7, "$c4 $d4")
}
