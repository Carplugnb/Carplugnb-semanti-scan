package dev.semanti.scan.core

import dev.semanti.scan.core.elm.AdapterCalibrator
import dev.semanti.scan.core.elm.Dialect
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ObdProtocol
import dev.semanti.scan.core.heavy.HeavyEcus
import dev.semanti.scan.core.heavy.HeavySearch
import dev.semanti.scan.core.heavy.TruckLink
import dev.semanti.scan.core.j1939.J1939
import dev.semanti.scan.core.j1939.SpnMap
import dev.semanti.scan.core.j1939.SpnText
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.FullScan
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.SystemResult.State
import dev.semanti.scan.core.obd.tidy
import dev.semanti.scan.core.sim.FakeTruck
import dev.semanti.scan.core.sim.FakeTruck.Kind
import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.VinReader

/** 24V 상용차: 통신 방식 찾기 → 고장코드 → 센서값 → 소거를 가상 트럭 다섯 가지로 처음부터 끝까지 */
fun truckTests(check: (String, Boolean, Any?) -> Unit) {
    fun ok(n: String, c: Boolean, d: Any? = null) = check(n, c, d)

    // 풀이
    ok("J1939 ID 풀이", J1939.parse("18FECA0004FFB30C1003FFFF")!!.let { it.pgn == 0xFECA && it.sa == 0 && it.priority == 6 })
    ok("어댑터가 꾸민 머리글(6 0FECA 00)도 풀이", J1939.parse("6 0FECA 0B 04 FF B3 0C 10 03 FF FF")!!.let { it.pgn == 0xFECA && it.sa == 0x0B && it.priority == 6 } && J1939.parse("7 0EBF9 00 01 04 FF 50 00 04 0B 54")!!.let { it.pgn == 0xEB00 && it.da == 0xF9 })
    ok("형식 오류 표시가 붙은 줄도 살림", J1939.parse("18FECA0004FFB30C1003FFFF <DATA ERROR")?.pgn == 0xFECA)
    val dm = J1939.decodeDm(J1939.parse("18FECA0004FFB30C1003FFFF")!!)
    ok("SPN·FMI 풀이", dm.second.single().let { it.spn == 3251 && it.fmi == 16 } && dm.first.amber && !dm.first.mil, dm)
    ok("고장 없음은 빈 목록", J1939.decodeDm(J1939.parse("18FECA0000FF00000000FFFF")!!).second.isEmpty())
    val long = J1939.read(listOf("00E", "1CEBF90001440 09A0CEA03B3".replace(" ", ""), "1CEBF900020C1001E10611 06".replace(" ", "")), 0xFECA)
    ok("길이만 알려 주는 어댑터의 긴 메시지", long.single().let { it.pgn == 0xFECA && it.data.size == 14 }, long)
    ok("조각이 빠진 긴 메시지는 버림", J1939.read(listOf("1CECFF0020120003FFCAFE00", "1CEBFF0001AAAAAAAAAAAAAA", "1CEBFF0003AAAAAAAAAAAAAA")).isEmpty())
    ok("코드 모양 되읽기", SpnText.of("SPN 3251 FMI 0") == (3251 to 0) && SpnText.of("P0300") == null && SpnText.findIn("spn3226 fmi 9 가 떠요") == listOf("SPN 3226 FMI 9"))
    ok("코드 설명", dev.semanti.scan.core.obd.DtcText.describe("SPN 100 FMI 1").let { "오일 압력" in it && "낮음" in it }, dev.semanti.scan.core.obd.DtcText.describe("SPN 100 FMI 1"))
    ok("모르는 번호는 지어내지 않음", dev.semanti.scan.core.obd.DtcText.describe("SPN 521234 FMI 3").startsWith("제조사가 정한 번호") && dev.semanti.scan.core.obd.DtcText.unsure("SPN 521234 FMI 3") && !dev.semanti.scan.core.obd.DtcText.unsure("SPN 110 FMI 0"))
    ok("같은 뜻의 P 코드로 정비 지식 이어 쓰기", SpnMap.alias("SPN 157 FMI 18") == "P0087" && SpnMap.alias("SPN 110 FMI 3") == "P0118" && SpnMap.alias("SPN 636 FMI 2") == "SPN 636 FMI 2" &&
        dev.semanti.scan.core.diag.Kb.default.familiesOf("SPN 157 FMI 18", dev.semanti.scan.core.obd.EngineKind.DIESEL).isNotEmpty())
    ok("코드 찾기에서 SPN 검색", dev.semanti.scan.core.obd.DtcSearch.find("SPN 32").any { it.code == "SPN 3251" } && dev.semanti.scan.core.obd.DtcSearch.find("3226").any { it.code == "SPN 3226" })

    // 통신
    fun connect(kind: Kind, a: FakeTruck.Adapter = FakeTruck.Adapter(), hint: TruckLink? = null): Triple<FakeTruck, ElmConnection, TruckLink?> {
        val t = FakeTruck(kind, a); val e = ElmConnection(t)
        AdapterCalibrator(e).run("가상 트럭", findCar = false)
        val s = HeavySearch(e); val l = s.run(hint)
        println("     ${kind.name}: ${l?.label ?: "못 찾음"} · " + s.tried.joinToString(" / ") { "${it.first}=${it.second}" }.take(260))
        return Triple(t, e, l)
    }
    fun codes(e: ElmConnection) = FullScan(e).run(null, brandHint = Brand.HYUNDAI)

    connect(Kind.EURO6).let { (t, e, l) ->
        ok("유로6: 29비트 500k · WWH-OBD · J1939 방송까지 찾음", l?.ask == ObdProtocol.CAN_29_500 && l.dialect == Dialect.WWH && l.j1939 == ObdProtocol.CAN_29_500, l)
        ok("틀린 속도로는 한 번도 보내지 않음(250k 는 듣기만)", t.wrongSpeedSends == 0, t.wrongSpeedSends)
        ok("유로6: 차대번호", VinReader.read(e)?.let { it.vin == t.vin && "WWH" in it.source } == true, VinReader.read(e))
        val o = ObdService(e)
        val defs = o.liveDefs().map { it.key }
        ok("유로6: 센서 목록(표준 + 공기압·기어·매연 쌓임)", defs.containsAll(listOf("rpm", "coolant", "frp", "ecu_voltage", "air_brake1", "gear", "dpf_soot", "def_level", "odometer")), defs)
        val v = o.readPids(listOf("rpm", "coolant", "ecu_voltage", "speed", "air_brake1").mapNotNull { dev.semanti.scan.core.obd.Pids.find(it) }).associate { it.def.key to it.value }
        ok("유로6: 값 읽기(WWH 22 F4xx + 방송)", (v["rpm"] ?: 0.0) in 600.0..700.0 && v["coolant"] == 82.0 && (v["ecu_voltage"] ?: 0.0) in 27.0..28.5 && v["speed"] == 0.0, v)
        var air: Double? = null; repeat(6) { if (air == null) air = o.readPids(listOfNotNull(dev.semanti.scan.core.obd.Pids.find("air_brake1"))).firstOrNull()?.value }
        ok("유로6: 브레이크 공기압", air == 848.0, air)
        val r = codes(e); fun sys(tx: String) = r.systems.firstOrNull { it.tx == tx }
        ok("유로6: 표준 코드가 SPN·FMI 로", r.obdDtcs.map { it.code }.containsAll(listOf("SPN 3226 FMI 10", "SPN 3251 FMI 16")) && r.obdDtcs.any { it.kind == Dtc.Kind.PENDING && it.code == "SPN 1761 FMI 17" }, r.obdDtcs)
        ok("유로6: 제어기 넷을 다 찾음(단체 요청에 답하지 않는 곳까지)", listOf("18DA00F1", "18DA03F1", "18DA0BF1", "18DA17F1").all { sys(it) != null }, r.systems.map { it.tx to it.name })
        ok("유로6: 이름은 J1939 주소로", sys("18DA00F1")?.name == "엔진" && sys("18DA03F1")?.name == "변속기" && sys("18DA0BF1")?.name?.contains("EBS") == true, r.systems.map { it.name })
        ok("유로6: 엔진 — WWH 코드와 방송 코드가 한 줄로, 과거 고장까지", sys("18DA00F1")?.let { it.state == State.FAULT && it.dtcs.count { d -> d.code == "SPN 3226 FMI 10" } == 1 && it.dtcs.any { d -> d.code == "SPN 110 FMI 0" && d.state() == "과거" } } == true, sys("18DA00F1"))
        ok("유로6: 변속기는 P 코드, 브레이크는 SPN 코드 그대로", sys("18DA03F1")?.dtcs?.single()?.full == "P0715-2F" && sys("18DA0BF1")?.dtcs?.single()?.code == "SPN 1087 FMI 18", r.systems.map { it.dtcs })
        ok("유로6: 고장 없는 계기판은 정상", sys("18DA17F1")?.state == State.OK, sys("18DA17F1"))
        ok("유로6: 값만 보내는 리타더(10 번)도 엔진과 헷갈리지 않음", sys("18DA10F1")?.let { it.state == State.NO_RESPONSE && "리타더" in it.name && "센서값" in it.note.orEmpty() } == true, sys("18DA10F1"))
        ok("유로6: 못 만난 제어기는 '응답 없음', 값만 보내는 장치는 그렇다고 적음", sys("18DA13F1")?.let { it.state == State.NO_RESPONSE && it.note == null } == true && sys("18DA3DF1")?.let { it.state == State.NO_RESPONSE && "센서값" in it.note.orEmpty() } == true, r.systems.map { it.name to it.note })
        ok("유로6: 부품 정보(시스템 사양)", HeavyEcus.ident(e, "18DA00F1").any { it["value"] == "EMS" } && HeavyEcus.ident(e, "18EA03F9").any { it["value"] == "ZF" }, HeavyEcus.ident(e, "18DA00F1"))
        // 센서데이터 화면이 묻는 동안 다른 화면이 방송을 들어도 서로 방해하지 않아야 해요
        val seen = mutableListOf<Double?>(); val cool = listOfNotNull(dev.semanti.scan.core.obd.Pids.find("coolant"))
        val both = J1939.survey(e, 0.6) { _, _ -> seen += o.readPids(cool).firstOrNull()?.value }      // 듣기 단계 사이마다 엔진에 물어요
        ok("묻기와 듣기를 번갈아 해도 둘 다 온전함", seen.size == 4 && seen.all { it == 82.0 } && both.vin == t.vin && both.nodes.first { it.sa == 0 }.let { n -> n.active.size == 3 && n.previous.size == 2 && "HYUNDAI" in n.info }, seen to both.nodes.first { it.sa == 0 })
        J1939.enter(e); val found = dev.semanti.scan.core.uds.UdsService(e).scan29(listOf(0x00, 0x03, 0x0B, 0x17)).map { it.tx }
        ok("방송을 듣다 말았어도 제어기 찾기가 처음부터 제대로 됨", found.toSet() == setOf("18DA00F1", "18DA03F1", "18DA0BF1", "18DA17F1"), found); e.listening = null
        val picked = FullScan(e).run(null, only = setOf(0x18DA0BF1), brandHint = Brand.HYUNDAI)
        ok("유로6: 고른 제어기만", picked.systems.map { it.tx } == listOf("18DA0BF1") && picked.obdDtcs.isEmpty(), picked.systems)
        // 제어기 하나만 소거: 다른 제어기 고장은 그대로 남아야 해요
        val one = FullScan(e).clearOne("18DA0BF1"); val left = FullScan(e).scanMany(listOf("18DA00F1" to "엔진", "18DA03F1" to "변속기", "18DA0BF1" to "브레이크"))
        ok("유로6: 브레이크만 소거하면 브레이크만 지워짐", one && left.getValue("18DA0BF1").dtcs.isEmpty() && left.getValue("18DA00F1").dtcs.any { it.isSpn } && left.getValue("18DA03F1").dtcs.isNotEmpty(), left.mapValues { it.value.dtcs })
        ok("유로6: 승용차 제어기 주소로 만든 구동 정의는 보내지 않음", runCatching { dev.semanti.scan.core.actuator.ActuatorRunner(e).run(dev.semanti.scan.core.actuator.ActuatorTest("t", "시험", "등화", "7E0", control = "2FBC1503", release = "2FBC1500", maxSeconds = 1, engine = "any"), 1) }.exceptionOrNull()?.message?.contains("승용차") == true)
        ok("유로6: 소거(WWH 14 FFFF33)와 다시 읽기", o.clearDtcs().values.any { it } && codes(e).let { x -> x.obdDtcs.isEmpty() && x.faultCount == 0 }, codes(e).systems.map { it.name to it.dtcs })
        ok("유로6: 스캔 뒤에도 센서값이 계속 나옴", o.readPids(listOfNotNull(dev.semanti.scan.core.obd.Pids.find("coolant"))).firstOrNull()?.value == 82.0)
        val again = HeavySearch(e).run(l); ok("다음 연결: 적어 둔 방식으로 바로", again == l && TruckLink.parse(l!!.code) == l, again)
    }
    connect(Kind.CAN11).let { (t, e, l) ->
        ok("11비트: 승용차와 같은 표준 OBD", l == TruckLink(ObdProtocol.CAN_11_500, Dialect.OBD) && l.likeCar && !TruckLink(ObdProtocol.CAN_29_500, Dialect.WWH).likeCar, l)
        val r = codes(e)
        ok("11비트: 고장코드와 값", r.obdDtcs.any { it.code == "P2463" } && ObdService(e).readPids(listOfNotNull(dev.semanti.scan.core.obd.Pids.find("coolant"))).single().value == 82.0 && VinReader.read(e)?.vin == t.vin, r.obdDtcs)
    }
    connect(Kind.ISO29).let { (t, e, l) ->
        ok("29비트 승용차식 주소: 엔진이 10 번인 걸 알아봄", l == TruckLink(ObdProtocol.CAN_29_500, Dialect.OBD, iso = true) && TruckLink.parse(l.code) == l, l)
        val r = codes(e)
        ok("29비트 승용차식 주소: 이름이 맞고 엔진이 리타더로 나오지 않음", r.systems.filter { it.state != State.NO_RESPONSE }.map { it.tx to it.name } == listOf("18DA10F1" to "엔진", "18DA18F1" to "변속기", "18DA28F1" to "ABS") && r.systems.none { "리타더" in it.name }, r.systems.map { it.tx to it.name })
        ok("29비트 승용차식 주소: 고장코드·값·소거", r.obdDtcs.any { it.code == "P2463" } && ObdService(e).readPids(listOfNotNull(dev.semanti.scan.core.obd.Pids.find("coolant"))).single().value == 82.0 && FullScan(e).clearOne("18DA10F1") && FullScan(e).scanOne("18DA10F1", "엔진").dtcs.isEmpty() && FullScan(e).scanOne("18DA18F1", "변속기").dtcs.isNotEmpty(), r.obdDtcs)
        ok("주소 → 같은 장치", HeavyEcus.sa("18DA10F1", true) == 0 && HeavyEcus.sa("18DA10F1", false) == 0x10 && HeavyEcus.isEngine("18DA10F1", true) && !HeavyEcus.isEngine("18DA10F1", false) && HeavyEcus.isEngine("7E0", false))
        ok("승용차식 주소 차의 후보 목록", FullScan.candidates(Brand.HYUNDAI, l).map { it.second }.let { "에어백" in it && "리타더(변속기)" !in it }, FullScan.candidates(Brand.HYUNDAI, l)); t.close()
    }
    connect(Kind.BROADCAST).let { (t, e, l) ->
        ok("방송만 하는 차: J1939 250k", l == TruckLink(null, Dialect.J1939, ObdProtocol.CAN_29_250), l)
        ok("방송만 하는 차: 들린 속도로만 보냄", t.wrongSpeedSends == 0, t.wrongSpeedSends)
        val r = codes(e); val eng = r.systems.firstOrNull { it.name == "엔진" }
        ok("방송만 하는 차: 현재·과거 고장(여러 패킷)", eng?.dtcs?.map { it.code to it.state() }?.containsAll(listOf("SPN 3226 FMI 10" to "현재", "SPN 3251 FMI 16" to "현재", "SPN 1761 FMI 17" to "현재", "SPN 110 FMI 0" to "과거", "SPN 157 FMI 18" to "과거")) == true, eng)
        ok("방송만 하는 차: 경고등 표시", eng?.dtcs?.first()?.milRequested == true && eng.note?.contains("배출 경고등") == true, eng?.note)
        ok("방송만 하는 차: 값만 보내는 장치를 '정상'이라고 하지 않고 그렇다고 적음", r.systems.first { it.tx == "18EA3DF9" }.let { it.state == State.NO_RESPONSE && it.note?.contains("센서값") == true } && r.systems.any { it.tx == "18EA03F9" && it.state == State.OK }, r.systems.map { it.tx })
        FullScan(e).clearOne("18EA0BF9").let { val x = FullScan(e).scanMany(listOf("18EA0BF9" to "브레이크", "18EA00F9" to "엔진")); ok("방송만 하는 차: 장치 하나만 소거", it && x.getValue("18EA0BF9").dtcs.isEmpty() && x.getValue("18EA00F9").dtcs.size == 5, x.mapValues { (_, s) -> s.dtcs }) }
        val o = ObdService(e); val ds = o.liveDefs()
        ok("방송만 하는 차: 센서 목록", ds.size > 35 && ds.any { it.key == "rpm" && it.pid == 0x0C } && ds.any { it.key == "air_supply" }, ds.map { it.key })
        ok("방송만 하는 차: 진단이 쓰는 지원 목록도 채움", 0x0C in o.supportedPids(1).values.flatten() && 0x05 in o.supportedPids(1).values.flatten())
        ok("방송만 하는 차: 차대번호·부품", VinReader.read(e)?.vin == t.vin && o.vehicleInfo().any { "ZF" in it.toString() }, o.vehicleInfo())
        ok("방송만 하는 차: 소거(DM11·DM3)", o.clearDtcs().values.any { it } && codes(e).faultCount == 0 && t.clearRequests == 2, t.clearRequests)
        ok("방송만 하는 차: 없는 기능은 이유를 말함", runCatching { o.mode06() }.exceptionOrNull()?.message?.contains("상용차") == true && o.freezeFrame().isEmpty())
    }
    connect(Kind.KLINE).let { (t, e, l) ->
        ok("K라인: KWP2000 표준 OBD", l == TruckLink(ObdProtocol.KWP_FAST, Dialect.OBD), l)
        val r = codes(e); val eng = r.systems.firstOrNull { it.name == "엔진" }
        ok("K라인: 엔진 코드 24개(긴 응답)와 상태", eng?.dtcs?.size == 24 && eng.dtcs.first().state() == "현재" && eng.dtcs[1].state() == "과거" && eng.state == State.FAULT, eng)
        ok("K라인: 브레이크까지 찾고, 없는 제어기는 '응답 없음'", r.systems.filter { it.state != State.NO_RESPONSE }.map { it.name } == listOf("엔진", "브레이크 ABS") && r.systems.map { it.name }.let { n -> n.size == n.distinct().size && "변속기" in n }, r.systems.map { it.name to it.state })
        ok("K라인: 센서값·차대번호", ObdService(e).readPids(listOf("coolant", "rpm").mapNotNull { dev.semanti.scan.core.obd.Pids.find(it) }).size == 2 && VinReader.read(e)?.let { it.vin == t.vin && "KWP" in it.source } == true, VinReader.read(e))
        ok("K라인: 소거", dev.semanti.scan.core.uds.UdsService(e).clearDtcs("8110F1").positive && FullScan(e).scanOne("8110F1", "엔진").state == State.OK)
    }
    connect(Kind.BROADCAST_KLINE).let { (_, e, l) ->
        ok("방송 + K라인: 둘 다 씀", l == TruckLink(ObdProtocol.KWP_FAST, Dialect.J1939, ObdProtocol.CAN_29_250, unitsOnly = true), l)
        val r = codes(e); val eng = r.systems.filter { it.name == "엔진" }
        ok("방송 + K라인: 엔진 한 줄에 KWP 코드와 SPN 코드", eng.size == 1 && eng[0].dtcs.any { it.code.startsWith("P") } && eng[0].dtcs.any { it.isSpn }, eng)
        ok("방송 + K라인: 센서값은 방송에서", (ObdService(e).readPids(listOfNotNull(dev.semanti.scan.core.obd.Pids.find("rpm"))).firstOrNull()?.value ?: 0.0) in 600.0..700.0)
    }
    // 어댑터 차이
    connect(Kind.EURO6, FakeTruck.Adapter(mask = false, bufferLines = 25)).let { (t, e, l) ->
        ok("필터 못 거는 어댑터 + 버퍼가 자꾸 넘쳐도 찾고 읽음", l?.dialect == Dialect.WWH && codes(e).systems.firstOrNull { it.tx == "18DA00F1" }?.dtcs.orEmpty().any { it.code == "SPN 3226 FMI 10" } && t.wrongSpeedSends == 0, l)
    }
    connect(Kind.BROADCAST, FakeTruck.Adapter(version = "ELM327 v1.4b", raw = false, j1939 = true, craReset = true)).let { (_, e, l) ->
        ok("프레임을 그대로 못 받는 어댑터는 J1939 기능으로", l == TruckLink(null, Dialect.J1939, ObdProtocol.J1939), l)
        val eng = codes(e).systems.firstOrNull { it.name == "엔진" }
        ok("J1939 기능: 꾸민 머리글·길이 줄로도 현재·과거 고장", eng?.dtcs.orEmpty().map { it.code }.containsAll(listOf("SPN 3226 FMI 10", "SPN 110 FMI 0")), eng)
    }
    // 전압 기준: 24V 차는 두 배로, 변환 젠더가 만든 12V 는 배터리 근거로 쓰지 않음
    val volts = dev.semanti.scan.core.heavy.Volts
    try {
        volts.truck = true
        fun bat(vararg v: Double) = dev.semanti.scan.core.obd.BatteryTest.analyze(v.mapIndexed { i, x -> i * 400L to x })
        val lv = dev.semanti.scan.core.obd.SensorDiagnosis.Level.BAD
        ok("24V 배터리: 25.2 → 20.8 → 28.0V 는 정상", bat(25.2, 25.2, 25.1, 25.2, 21.0, 20.8, 22.0, 27.9, 28.0, 28.0, 28.0).findings.none { it.level == lv }, bat(25.2, 25.2, 25.1, 25.2, 21.0, 20.8, 22.0, 27.9, 28.0, 28.0, 28.0).findings)
        ok("24V 배터리: 크랭킹 17V 는 약함", bat(24.9, 24.9, 24.9, 24.9, 17.0, 17.1, 19.0, 27.9, 28.0, 28.0, 28.0).findings.any { it.level == lv && "크랭킹" in it.item })
        ok("변환 젠더 전압은 판정하지 않음", bat(12.5, 12.5, 12.5, 12.5, 12.5, 12.5).findings.single().item == "배터리")
        val t25 = dev.semanti.scan.core.diag.Kb.default.tests
        ok("대형 디젤에 맞춘 시험: 1400~2100rpm, 중립", t25.first { it.id == "dpf_2500" }.let { it.rpm == 1400..2100 && "중립" in it.how && "2500" !in it.how } && t25.none { "P 에" in it.how || "P 단" in it.how }, t25.first { it.id == "dpf_2500" })
        val P = dev.semanti.scan.core.obd.Pids; val DZ = dev.semanti.scan.core.obd.EngineKind.DIESEL
        ok("상용차 센서 묶음", P.presetNames(DZ).containsAll(listOf("공기 브레이크", "DPF · 요소수", "변속기 · 리타더")) && P.presetNames(DZ).all { n -> P.preset(n, DZ).isNotEmpty() && P.preset(n, DZ).all { k -> P.find(k) != null } }, P.presetNames(DZ).map { it to P.preset(it, DZ) })
        val range = dev.semanti.scan.core.obd.RefRanges.current["ecu_voltage"]!!
        ok("24V 기준값", range.min > 26 && dev.semanti.scan.core.obd.RefRanges.current.containsKey("air_brake1"), range)
        for (k in listOf(Kind.EURO6, Kind.BROADCAST, Kind.KLINE)) connect(k).let { (_, e, _) ->
            val steps = mutableListOf<String>()
            val f = dev.semanti.scan.core.diag.Collector.collect(e, null, "현대 엑시언트", 12.7, seconds = 2.5) { if (it.state != dev.semanti.scan.core.diag.Collector.State.RUN) steps += "${it.title}: ${it.result}" }
            val s = dev.semanti.scan.core.diag.DiagSession(f)
            println("     ${k.name} 진단: $steps\n       문제 " + s.problems.map { it.title } + "\n       센서 " + f.findings.map { "${it.item}=${it.level}(${it.evidence})" })
            ok("${k.name} 진단: 24V 를 과충전으로 보지 않음", f.findings.none { it.level == lv && "전압" in it.item } && (f.voltage ?: 0.0) > 26, f.findings)
            ok("${k.name} 진단: '과전압' 문제를 만들지 않음", s.problems.none { "과전압" in it.title }, s.problems.map { it.title })
            ok("${k.name} 진단: 디젤로 보고 문제를 세움", f.kind == dev.semanti.scan.core.obd.EngineKind.DIESEL && s.problems.isNotEmpty(), s.problems.map { it.title })
        }
    } finally { volts.truck = false }

    ok("승용차로 돌아오면 시험도 원래대로", dev.semanti.scan.core.diag.Kb.default.tests.first { it.id == "dpf_2500" }.let { it.rpm == 2200..2900 && "P 에" in it.how })
    ok("코드 찾기: 고장 종류까지 적으면 그 코드로", dev.semanti.scan.core.obd.DtcSearch.find("spn 3226 fmi 10").single().let { it.code == "SPN 3226 FMI 10" && "NOx" in it.title } && dev.semanti.scan.core.obd.DtcSearch.find("SPN").size > 20)
    ok("확정된 코드가 대기로 또 오면 한 줄만", listOf(Dtc("P0300"), Dtc("P0300", kind = Dtc.Kind.PENDING), Dtc("P0171", kind = Dtc.Kind.PENDING), Dtc("P0300", kind = Dtc.Kind.PERMANENT)).tidy().map { it.code to it.kind } == listOf("P0300" to Dtc.Kind.STORED, "P0171" to Dtc.Kind.PENDING, "P0300" to Dtc.Kind.PERMANENT))
    dev.semanti.scan.core.vehicle.VehicleRecord("t", brand = Brand.HYUNDAI, model = "엑시언트", generation = "엑시언트", year = 2022, link = "7/WWH/7/0").let { v ->
        ok("차량 기록에 통신 방식을 적고 되읽음", dev.semanti.scan.core.vehicle.VehicleRecord.fromMap(dev.semanti.scan.core.json.Json.parse(dev.semanti.scan.core.json.Json.stringify(v.toMap())).let { @Suppress("UNCHECKED_CAST") (it as Map<String, Any?>) }) == v && TruckLink.parse(v.link)?.dialect == Dialect.WWH && v.title == "현대 엑시언트 2022", v.title)
    }
    dev.semanti.scan.core.vehicle.VehicleRecord("t", brand = Brand.HYUNDAI, model = "엑시언트").let { v -> val V = dev.semanti.scan.core.vehicle.Vin
        ok("앞 차의 차대번호가 다음에 고른 상용차에 붙지 않음", V.contradicts("KNAGT41AXM5123456", v) && V.contradicts("KMHL14JA5MA000001", v) && !V.contradicts("KMFGA17PPLC123456", v) && !V.contradicts("KMHL14JA5MA000001", v.copy(model = "쏘나타"))) }
    // 데모: 페달을 밟으면 회전수가 오르고, 시동을 걸면 전압이 떨어졌다 올라와요
    FakeTruck(Kind.EURO6).let { t ->
        val e = ElmConnection(t); AdapterCalibrator(e).run("가상 트럭", findCar = false); HeavySearch(e).run()
        fun rpm() = ObdService(e).readPids(listOfNotNull(dev.semanti.scan.core.obd.Pids.find("rpm"))).first().value
        val a = rpm(); t.demoPedal = 60.0; val b = rpm(); t.demoPedal = 0.0; t.demoRest(); val v0 = e.batteryVoltage()!!; t.demoCrank(); val v1 = e.batteryVoltage()!!; Thread.sleep(950); val v2 = e.batteryVoltage()!!
        ok("데모 트럭: 페달과 시동 흉내", a in 600.0..700.0 && b in 1450.0..1650.0 && v0 < 25.5 && v1 < 21.5 && v2 > 27.0, listOf(a, b, v0, v1, v2))
    }
    FakeTruck(Kind.EURO6).let { t ->
        t.ignition = false; val e = ElmConnection(t); AdapterCalibrator(e).run("가상 트럭", findCar = false); val s = HeavySearch(e)
        ok("키 OFF: 못 찾고 무엇을 해 봤는지 남김", s.run() == null && s.tried.size >= 6 && e.truck == null && e.dialect == Dialect.OBD, s.tried)
    }
}
