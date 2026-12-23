package dev.semanti.scan.core

import dev.semanti.scan.core.FakeWorld.Companion.ecu
import dev.semanti.scan.core.FakeWorld.Companion.obd
import dev.semanti.scan.core.FakeWorld.Unit as U
import dev.semanti.scan.core.elm.AdapterCalibrator
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.FullScan
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.ScanReport
import dev.semanti.scan.core.obd.SystemGroup
import dev.semanti.scan.core.obd.SystemResult.State
import dev.semanti.scan.core.uds.EcuHints
import dev.semanti.scan.core.uds.MakerCode
import dev.semanti.scan.core.uds.Route
import dev.semanti.scan.core.uds.UdsService
import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.Catalog
import dev.semanti.scan.core.vehicle.ObdbMap
import dev.semanti.scan.core.vehicle.SignalSet
import dev.semanti.scan.core.vehicle.UnitSeen
import dev.semanti.scan.core.vehicle.VehicleRecord
import dev.semanti.scan.core.vehicle.Vin
import dev.semanti.scan.core.vehicle.VinReader
import dev.semanti.scan.core.vehicle.WorldCatalog

/** 세계 여러 제조사의 통신 방식으로 만든 가상 차들: 제어기 찾기 → 고장코드 → 소거 → 확장 센서 */
fun worldTests(check: (String, Boolean, Any?) -> Unit) {
    fun ok(n: String, c: Boolean, d: Any? = null) = check(n, c, d)
    fun engine(vin: String? = null, u: (List<Int>) -> List<List<Int>>): (List<Int>) -> List<List<Int>> = { r -> obd(r, vin)?.let { listOf(it) } ?: if (r[0] < 0x0B && r[0] != 0x04) emptyList() else u(r) }
    fun connect(w: FakeWorld, b: Brand?): ElmConnection { val e = ElmConnection(w); AdapterCalibrator(e).run("가상 차"); e.maker = b; return e }
    class Ran(val w: FakeWorld, val e: ElmConnection, val r: ScanReport, val sec: Double) {
        fun sys(tx: String) = r.systems.firstOrNull { it.tx == tx }
        val met get() = r.systems.filter { it.state.answered }
        override fun toString() = "%.0f초 · ".format(sec) + met.joinToString { "${it.tx} ${it.name} ${it.state.label} ${it.protocol} ${it.dtcs.joinToString("+") { d -> d.full + "/" + d.state() }}${it.note?.let { n -> " ($n)" } ?: ""}" }
    }
    fun scan(b: Brand?, units: List<U>, home: Char = '6', a: FakeWorld.Adapter = FakeWorld.Adapter(), vin: String? = null, known: Map<String, Pair<String, String>> = emptyMap(), show: Boolean = true): Ran {
        val w = FakeWorld(units, home, a, vin); val e = connect(w, b); val t = w.clockMs
        val r = FullScan(e).run(null, brandHint = b, known = known); val s = (w.clockMs - t) / 1000.0
        return Ran(w, e, r, s).also { if (show) println("     ${b?.label ?: "모름"}${if (a.mask) "" else "(싼 어댑터)"}: $it") }
    }

    // ── BMW: 6F1 확장 주소
    fun bmw() = listOf(U("7E0", "7E8", group = listOf("7DF"), answer = engine { emptyList() }),
        U("6F1", "612", 0x12, 0xF1, answer = ecu(codes = "480A122F 2A871109 1F0A0C08 4B320640 60020508 2C3F0009".replace(" ", ""), data = mapOf("22420C" to "0C80", "224517" to "00112233445566778899"))),
        U("6F1", "618", 0x18, 0xF1, answer = ecu(codes = "")), U("6F1", "629", 0x29, 0xF1, answer = ecu(codes = "5DF01F24")), U("6F1", "660", 0x60, 0xF1, answer = ecu(codes = "930AFF20")),
        U("6F1", "640", 0x40, 0xF1, answer = ecu(kwp = "9CBAE0")), U("6F1", "63A", 0x3A, 0xF1, answer = ecu(codes = "", sys = "RAM CLUSTER")))
    scan(Brand.BMW, bmw()).let { x ->
        val dme = x.sys("6F112")
        ok("BMW: 6F1 로 제어기마다 찾아 고유 번호로 읽음", dme?.name == "엔진 DME" && dme.state == State.FAULT && dme.dtcs.map { it.code }.containsAll(listOf("BMW 480A12", "BMW 2A8711", "BMW 2C3F00")) && x.sys("6F118")?.state == State.OK, dme)
        ok("BMW: 고장만 물어 짧게(기록만 남은 코드는 안 옴)", dme!!.dtcs.none { it.code == "BMW 4B3206" }, dme)
        ok("BMW: 옛 KWP 제어기(4자리 번호)", x.sys("6F140")?.dtcs?.singleOrNull()?.code == "BMW 9CBA", x.sys("6F140"))
        ok("BMW: 목록에 없던 제어기도 단체로 불러 찾고 이름은 스스로", x.sys("6F13A")?.name == "계기판 3A", x.sys("6F13A"))
        ok("BMW: 표준 OBD 로 돌아와 센서값", ObdService(x.e).readPids(listOf("coolant", "rpm").mapNotNull { dev.semanti.scan.core.obd.Pids.find(it) }).size == 2)
        ok("BMW: 소거하고 다시 읽으면 없음", FullScan(x.e).clearOne("6F112") && FullScan(x.e).scanOne("6F112", "엔진 DME").let { it.state == State.OK && it.dtcs.isEmpty() })
        val ss = SignalSet.parse("t", """{"commands":[{"hdr":"6F1","rax":"612","eax":"12","cmd":{"22":"420C"},"freq":1,"signals":[{"id":"RPM","name":"rpm","fmt":{"len":16,"div":4,"unit":"rpm"}}]},{"hdr":"6F1","rax":"612","eax":"12","cmd":{"22":"4517"},"freq":1,"signals":[{"id":"LAST","name":"last","fmt":{"bix":72,"len":8,"max":255,"unit":"scalar"}}]}]}""")
        ok("BMW: 확장 센서(긴 답 포함)", ss.read(UdsService(x.e), ss.find("")).map { it.value } == listOf(800.0, 153.0), ss.read(UdsService(x.e), ss.find("")))
    }
    scan(Brand.MINI, bmw(), a = FakeWorld.Adapter(mask = false, fc = false, v1 = false)).let { x -> ok("BMW·미니: 마스크·흐름 제어가 안 되는 싼 어댑터에서도", x.sys("6F112")?.dtcs?.size == 5 && x.sys("6F129")?.state == State.FAULT && x.met.size >= 5, x) }

    // ── 폭스바겐 그룹: MQB(+6A), TP 2.0(표준 OBD 는 CAN 또는 K라인), 전기차 29비트
    fun mqb() = listOf(U("7E0", "7E8", group = listOf("7DF", "700"), answer = engine(u = ecu(codes = "04200008", session = 3, data = mapOf("22295A" to "0102")))), U("713", "77D", group = listOf("700"), answer = ecu(codes = "D10A0009")),
        U("715", "77F", group = listOf("700"), answer = ecu(codes = "")), U("710", "77A", group = listOf("700"), answer = ecu(codes = "")), U("746", "7B0", group = listOf("700"), answer = ecu(codes = "9A0C1409")), U("70E", "778", group = listOf("700"), answer = ecu(codes = "")))
    scan(Brand.SKODA, mqb()).let { x -> ok("폭스바겐 그룹(MQB): 응답 +6A 제어기", x.sys("713")?.let { it.name.startsWith("ABS") && it.dtcs.single().code == "U110A" } == true && x.sys("746")?.state == State.FAULT && x.sys("715")?.state == State.OK, x)
        ok("세션을 열어야 주는 고장코드", x.sys("7E0")?.dtcs?.singleOrNull()?.code == "P0420", x.sys("7E0")) }
    fun pq(): List<U> { val eng = ecu(kwp = "432C23", part = "1.4l R4/4V TFSI"); return listOf(U("7E0", "7E8", group = listOf("7DF"), answer = engine { emptyList() }), U("20001", "300", answer = eng), U("20003", "300", answer = ecu(kwp = "052204011B821D1B06", part = "ESP FRONT MK60")),
        U("2001F", "300", answer = ecu(kwp = "", part = "J533  Gateway")), U("20007", "300", answer = ecu(kwp = "052204", part = "KOMBIINSTRUMENT VDD")), U("20052", "300", answer = ecu(kwp = "03A681", part = "KSG PQ35")), U("20019", "300", answer = ecu(kwp = (0 until 40).joinToString("") { "%04X24".format(0x0400 + it) }, part = "RADIO RCD"))) }
    scan(Brand.VOLKSWAGEN, pq()).let { x ->
        ok("폭스바겐 TP 2.0: 통로를 열어 KWP 로 읽음", x.sys("20001")?.dtcs?.singleOrNull()?.code == "P0812" && x.sys("20003")?.let { it.name.startsWith("ABS") && it.dtcs.first().full == "VAG 01314-04" && "TP 2.0" in it.protocol.orEmpty() } == true, x)
        ok("폭스바겐: 다섯 자리 번호의 뜻과 고장 종류", x.sys("20003")!!.dtcs.first().description == "엔진 제어기와 통신 · 신호·통신 없음" && x.sys("20003")!!.dtcs.first().state() == "현재" && x.sys("20003")!!.dtcs[1].state() == "과거", x.sys("20003")?.dtcs?.map { it.description })
        ok("폭스바겐: 목록에 없던 번호는 훑어 찾고 부품 이름으로 이름 붙임", x.sys("20052")?.name == "편의 장치" && x.sys("20019")?.name == "오디오", x)
        ok("폭스바겐: 여러 묶음으로 나눠 오는 긴 답(코드 40개)", x.sys("20019")?.dtcs?.size == 40, x.sys("20019")?.dtcs?.size)
        ok("폭스바겐: TP 2.0 제어기 소거", FullScan(x.e).clearOne("20003") && FullScan(x.e).scanOne("20003", "ABS").dtcs.isEmpty())
        ok("폭스바겐: 갈래는 번호 글자가 아니라 제어기로", SystemGroup.ofCode("VAG 01314", "ABS(03)") == SystemGroup.CHASSIS && SystemGroup.ofCode("BMW 480A12", "엔진 DME") == SystemGroup.POWERTRAIN)
    }
    scan(Brand.AUDI, pq().drop(1), home = '5').let { x -> ok("표준 OBD 는 K라인, 제어기는 CAN 인 차(2000년대 폭스바겐 그룹)", x.r.obdDtcs.any { it.code == "P0420" } && x.sys("20003")?.state == State.FAULT && ObdService(x.e).readPids(listOf(dev.semanti.scan.core.obd.Pids.find("rpm")!!)).size == 1, x) }
    scan(Brand.VOLKSWAGEN, listOf(U("7E0", "7E8", group = listOf("7DF"), answer = engine(u = ecu(codes = ""))), U("17FC0076", "17FE0076", answer = ecu(codes = "")), U("17FC007B", "17FE007B", answer = ecu(codes = "0AA60009", data = mapOf("22028C" to "C8"))))).let { x ->
        ok("폭스바겐 전기차: 29비트 제어기", x.sys("17FC007B")?.let { it.name.startsWith("구동 배터리") && it.dtcs.single().code == "P0AA6" } == true && x.sys("17FC0076") != null, x)
        val ss = SignalSet.parse("t", """{"commands":[{"hdr":"FC00","rax":"FE007B","pri":"17","tst":"7B","cmd":{"22":"028C"},"freq":1,"signals":[{"id":"SOC","name":"soc","fmt":{"len":8,"div":2,"max":100,"unit":"percent"}}]}]}""")
        ok("폭스바겐 전기차: 확장 센서", ss.commands.single().hdr == "17FC007B" && ss.read(UdsService(x.e), ss.find("")).single().value == 100.0) }

    // ── 토요타: 게이트웨이 뒤 제어기(750 확장 주소), 옛 13 방식
    scan(Brand.TOYOTA, listOf(U("7E0", "7E8", group = listOf("7DF"), answer = engine(u = ecu(codes = "04200008"))), U("7B0", "7B8", answer = ecu(old = "4210", oneByte = true)), U("780", "788", answer = ecu(old = "", oneByte = true)), U("7C0", "7C8", answer = ecu(codes = "")),
        U("750", "758", 0x2A, 0x2A, answer = ecu(old = "4126", data = mapOf("2130" to "0A141E28323C"))), U("750", "758", 0x40, 0x40, answer = ecu(codes = "")))).let { x ->
        ok("토요타: 옛 13 방식(상태를 안 주는 코드는 '확정')", x.sys("7B0")?.let { it.name == "ABS · VSC" && it.dtcs.single().let { d -> d.code == "C0210" && d.state() == "확정" } } == true && x.sys("780")?.state == State.OK, x)
        ok("토요타: 750 뒤의 제어기", x.sys("7502A")?.let { it.name.startsWith("타이어 공기압") && it.dtcs.single().code == "C0126" } == true && x.sys("75040")?.state == State.OK, x)
        val ss = SignalSet.parse("t", """{"commands":[{"hdr":"750","rax":"758","eax":"2A","tst":"2A","cmd":{"21":"30"},"freq":1,"signals":[{"id":"P1","name":"p1","fmt":{"len":8,"max":255,"unit":"psi"}},{"id":"P4","name":"p4","fmt":{"bix":24,"len":8,"max":255,"unit":"psi"}}]}]}""")
        ok("토요타: 타이어 공기압 읽기", ss.read(UdsService(x.e), ss.find("")).map { it.value } == listOf(10.0, 40.0)) }

    // ── GM: 낱개 프레임(A9)과 29비트
    scan(Brand.CADILLAC, listOf(U("7E0", "7E8", group = listOf("7DF"), a9 = "04200012", answer = engine(u = ecu(gm = ""))), U("241", "641", a9 = "B1010082C1400010", answer = ecu(gm = "")), U("243", "643", a9 = "", answer = ecu(gm = "")), U("247", "647", a9 = "80120010", answer = ecu(gm = "")))).let { x ->
        ok("GM: A9 81 12 로 하나씩 오는 코드", x.sys("241")?.let { it.name == "바디 BCM" && it.protocol == "GMLAN" && it.dtcs.map { d -> d.code to d.state() } == listOf("B3101" to "현재", "U0140" to "과거") } == true && x.sys("243")?.state == State.OK && x.sys("247")?.state == State.FAULT, x)
        ok("GM: 엔진 제어기(응답 5E8)", x.sys("7E0")?.dtcs?.singleOrNull()?.code == "P0420", x.sys("7E0")) }
    scan(Brand.CHEVROLET, listOf(U("7E0", "7E8", group = listOf("7DF"), answer = engine(u = ecu(codes = ""))), U("14DA11F1", "14DAF111", answer = ecu(codes = "")), U("14DA28F1", "14DAF128", answer = ecu(codes = "40350009")), U("14DA40F1", "14DAF140", answer = ecu(codes = "")))).let { x ->
        ok("GM 신형: 29비트 제어기(14DA)", x.sys("14DA28F1")?.let { it.name == "ABS" && it.dtcs.single().code == "C0035" } == true && x.sys("14DA40F1")?.name == "바디 BCM", x) }

    // ── 혼다: 처음부터 29비트. 단체 호출은 18DBEFF1
    scan(Brand.HONDA, listOf(U("18DA10F1", "18DAF110", group = listOf("18DB33F1", "18DBEFF1"), answer = engine(u = ecu(codes = "03000009"))), U("18DA28F1", "18DAF128", group = listOf("18DBEFF1"), answer = ecu(codes = "400D0008")), U("18DA53F1", "18DAF153", answer = ecu(codes = "")),
        U("18DA7AF1", "18DAF17A", group = listOf("18DBEFF1"), answer = ecu(codes = "", sys = "TPMS"))), home = '7').let { x ->
        ok("혼다: 29비트 제어기와 이름", x.sys("18DA10F1")?.let { it.name.startsWith("엔진") && it.dtcs.single().code == "P0300" } == true && x.sys("18DA28F1")?.name == "ABS · VSA" && x.sys("18DA53F1")?.state == State.OK, x)
        ok("혼다: 목록에 없던 제어기는 단체 호출로", x.sys("18DA7AF1")?.name == "타이어 공기압", x.sys("18DA7AF1")) }

    // ── 볼보 · 푸조 · 크라이슬러 · 르노닛산 · 미쓰비시 · 벤츠
    scan(Brand.VOLVO, listOf(U("7E0", "7E8", group = listOf("7DF"), answer = engine { emptyList() }), U("1DD01630", "1EC60E80", answer = ecu(codes = "02990009")), U("1DD01A01", "1F402E80", answer = ecu(codes = "")), U("1DD01631", "1EC62E80", answer = ecu(codes = "")))).let { x ->
        ok("볼보(2015~): 1DD0 주소", x.sys("1DD01630")?.dtcs?.singleOrNull()?.code == "P0299" && x.sys("1DD01A01")?.name == "바디(CEM)", x) }
    scan(Brand.PEUGEOT, listOf(U("6A8", "688", group = emptyList(), answer = ecu(codes = "24630009", session = 3)), U("7E0", "7E8", group = listOf("7DF"), answer = engine { emptyList() }), U("6AD", "68D", answer = ecu(kwp = "501CE0", session = 0xC0)), U("752", "652", answer = ecu(codes = "")))).let { x ->
        ok("푸조: 응답이 앞 번호로 오는 제어기, 옛 C0 세션", x.sys("6A8")?.dtcs?.singleOrNull()?.code == "P2463" && x.sys("6AD")?.dtcs?.singleOrNull()?.code == "C101C" && x.sys("752")?.name == "바디(BSI)", x) }
    scan(Brand.JEEP, listOf(U("7E0", "7E8", group = listOf("7DF"), answer = engine(u = ecu(codes = ""))), U("747", "4C7", answer = ecu(codes = "")), U("744", "4C4", answer = ecu(codes = "900D1108")), U("740", "4C0", answer = ecu(codes = "")))).let { x ->
        ok("지프: 응답 -280", x.sys("744")?.let { it.name == "에어백" && it.dtcs.single().code == "B100D" } == true && x.sys("747")?.state == State.OK, x) }
    scan(Brand.FIAT, listOf(U("18DA10F1", "18DAF110", group = listOf("18DB33F1"), answer = engine(u = ecu(codes = ""))), U("18DA28F1", "18DAF128", answer = ecu(codes = "")), U("18DA40F1", "18DAF140", answer = ecu(codes = "92000009"))), home = '7').let { x -> ok("피아트: 29비트", x.sys("18DA40F1")?.dtcs?.singleOrNull()?.code == "B1200", x) }
    scan(Brand.NISSAN, listOf(U("7E0", "7E8", group = listOf("7DF"), answer = engine(u = ecu(kwp17 = "030024", session = 0xC0, data = mapOf("221103" to "64")))), U("740", "760", answer = ecu(kwp17 = "511060", session = 0xC0)), U("745", "765", answer = ecu(kwp17 = "", session = 0xC0)))).let { x ->
        ok("닛산: 10 C0 세션 뒤 17 로 읽음", x.sys("740")?.let { it.name == "ABS · VDC" && it.dtcs.single().let { d -> d.code == "C1110" && d.state() == "현재" } } == true && x.sys("7E0")?.dtcs?.singleOrNull()?.state() == "과거", x)
        val ss = SignalSet.parse("t", """{"commands":[{"hdr":"7E0","rax":"7E8","din":"C0","dout":"81","cmd":{"22":"1103"},"freq":1,"signals":[{"id":"V","name":"v","fmt":{"len":8,"max":255,"unit":"volts"}}]}]}""")
        UdsService(x.e).request("7E0", "1001")      // 기본 상태로 돌려놓고
        ok("닛산: 세션을 열어야 주는 확장 센서", ss.commands.single().session == "C0" && ss.read(UdsService(x.e), ss.find("")).single().value == 100.0, ss.read(UdsService(x.e), ss.find(""))) }
    scan(Brand.MITSUBISHI, listOf(U("7E0", "7E8", group = listOf("7DF"), answer = engine(u = ecu(codes = ""))), U("784", "785", answer = ecu(kwp = "5200E0", session = 0x92)), U("7A0", "7A1", answer = ecu(codes = "")))).let { x -> ok("미쓰비시: 응답 +1, 92 세션", x.sys("784")?.dtcs?.singleOrNull()?.code == "C1200" && x.sys("7A0")?.state == State.OK, x) }
    scan(Brand.MERCEDES, listOf(U("7E0", "7E8", group = listOf("7DF"), answer = engine(u = ecu(codes = ""))), U("60A", "481", answer = ecu(codes = "D1220009")), U("632", "486", answer = ecu(codes = "", sys = "ESP212")), U("642", "488", answer = ecu(codes = "")))).let { x ->
        ok("벤츠: 602+8n → 480+n 자리의 제어기", x.sys("60A")?.let { it.name == "계기판" && it.dtcs.single().code == "U1122" } == true && x.sys("632") != null && x.sys("642")?.name == "제어기 642", x) }

    // ── 자료가 없는 제조사: 주소 전체를 훑어 찾고, 다음부터는 만난 곳만
    fun geely() = listOf(U("7E0", "7E8", group = listOf("7DF"), answer = engine(u = ecu(codes = ""))), U("7A3", "7AB", answer = ecu(codes = "9A0C1409", sys = "BCM_KX11")), U("713", "793", answer = ecu(codes = "", sys = "ESC MODULE")), U("760", "768", answer = ecu(codes = "")), U("725", "7A5", answer = ecu(codes = "")))
    val g = scan(Brand.GEELY, geely()).also { x ->
        ok("처음 보는 제조사: 전체를 훑어 응답 주소까지 알아냄", x.sys("7A3")?.name == "바디" && x.sys("713")?.name == "ABS" && x.sys("725") != null && x.e.rxMap["713"] == "793", x)
        ok("처음 보는 제조사: 확인 안 된 이름에는 '추정'", x.sys("760")?.name == "ABS(추정)", x.sys("760"))
    }
    val known = g.met.associate { it.tx to ((g.e.rxMap[it.tx] ?: Route.rxOf(it.tx)) to it.name) }
    scan(Brand.GEELY, geely(), known = known).let { x -> ok("두 번째부터는 만난 제어기만 물어 빠름", x.met.map { it.tx }.toSet() == g.met.map { it.tx }.toSet() && x.sec < g.sec * 0.6 && x.sys("7A3")?.name == "바디", "${g.sec} → ${x.sec}") }
    scan(Brand.CHERY, geely(), a = FakeWorld.Adapter(mask = false)).let { x -> ok("마스크가 안 되는 어댑터: 응답 +8 인 것까지", x.sys("7A3") != null && x.sys("760") != null, x) }

    // ── 연결마다 찾는 시간(진짜 어댑터로 어림한 것)
    ok("제조사마다 제어기 검색 시간이 2분 안", listOf(Brand.BMW to bmw(), Brand.VOLKSWAGEN to mqb(), Brand.GEELY to geely()).all { (b, u) -> scan(b, u, show = false).sec < 120 })

    // ── 고유 번호의 모양과 저장 열쇠
    ok("고유 번호: 칸에는 번호만, 메모 열쇠는 전체", Dtc("BMW 480A12").cell == "480A12" && Dtc("VAG 01314", "04").cell == "01314-04" && dev.semanti.scan.core.obd.DtcText.key("VAG 01314-04") == "VAG 01314" && dev.semanti.scan.core.obd.DtcText.key("P0300-1F") == "P0300")
    ok("고유 번호: 아는 것만 확실하다고", !dev.semanti.scan.core.obd.DtcText.unsure("VAG 01314") && dev.semanti.scan.core.obd.DtcText.unsure("BMW 480A12") && MakerCode.of("P0300") == null && MakerCode.of("B1234") == null)
    ok("고유 번호: 스냅샷은 묻지 않음", dev.semanti.scan.core.uds.UdsExtras.snapshot(UdsService(connect(FakeWorld(mqb()), Brand.SKODA)), "713", "VAG 01314", null)["ok"] == false)

    // ── 주소표
    val routes = Brand.entries.flatMap { b -> EcuHints.forBrand(b).map { b to it } }
    ok("주소표: 숫자로 담았다 꺼내도 같은 주소", routes.all { (_, h) -> h.hex.toInt(16) == h.tx && h.hex.length in setOf(3, 5, 8) })
    ok("주소표: 응답 주소가 요청과 겹치지 않음", routes.all { (_, h) -> h.rxId != h.tx })
    ok("주소표: 한 제조사 안에 같은 이름 없음", Brand.entries.all { b -> EcuHints.shownFor(b).map { it.name }.let { it.size == it.toSet().size } }, Brand.entries.filter { b -> EcuHints.shownFor(b).map { it.name }.let { it.size != it.toSet().size } })
    ok("같은 번호라도 제조사마다 다른 제어기", EcuHints.nameFor(0x7C6, Brand.KIA) == "계기판" && EcuHints.nameFor(0x7C6, Brand.FORD)!!.startsWith("후측방") && EcuHints.nameFor(0x7C6, Brand.GEELY) == "계기판" && EcuHints.nameFor(0x7A5, Brand.GEELY) == null)
    ok("엔진 제어기 알아보기", EcuHints.isEngine(0x6F112, Brand.BMW) && EcuHints.isEngine(0x18DA10F1, Brand.HONDA) && EcuHints.isEngine(0x6A8, Brand.CITROEN) && !EcuHints.isEngine(0x74D, Brand.NISSAN) && !EcuHints.isEngine(0x7D1, Brand.KIA))

    // ── 세계 차종 목록
    ok("세계 목록: 기타를 뺀 모든 제조사에 차종", Brand.entries.filter { it != Brand.OTHER }.all { Catalog.models(it).isNotEmpty() }, Brand.entries.filter { Catalog.models(it).isEmpty() })
    ok("세계 목록: 줄마다 풀리고 이름이 겹치지 않음", WorldCatalog.ALL.size > 2000 && Brand.entries.all { b -> Catalog.models(b).let { it.size == it.toSet().size } }, WorldCatalog.ALL.size)
    ok("세계 목록: 세대 이름이 겹치지 않고 연식이 맞음", Brand.entries.all { b -> Catalog.models(b).all { m -> Catalog.generations(b, m).let { gs -> gs.map { it.code }.toSet().size == gs.size && gs.all { it.from in 1990..2027 && (it.to == null || it.to!! >= it.from) } } } },
        Brand.entries.flatMap { b -> Catalog.models(b).filter { m -> Catalog.generations(b, m).let { gs -> gs.map { it.code }.toSet().size != gs.size } } })
    ok("세계 목록: 영어로도 찾음", WorldCatalog.matches(Brand.FORD, "F-150", "f150") && WorldCatalog.matches(Brand.HYUNDAI, "아반떼", "elantra") && WorldCatalog.matches(Brand.TOYOTA, "코롤라", "코롤") && !WorldCatalog.matches(Brand.TOYOTA, "코롤라", "camry") && WorldCatalog.byEnglish(Brand.MAZDA, "CX-5") == "CX-5" && WorldCatalog.byEnglish(Brand.TOYOTA, "Tacoma") == "타코마")
    ok("세계 목록: 정밀 목록의 차에 옛 세대가 이어짐", Catalog.generationFor(Brand.BMW, "5시리즈", 2005)?.code == "E60 · E61" && Catalog.generationFor(Brand.BMW, "5시리즈", 2020)?.code == "G30" && Catalog.generationFor(Brand.VOLKSWAGEN, "골프", 2010)?.code == "Mk6", Catalog.generations(Brand.BMW, "5시리즈").map { it.label })
    ok("제조사 찾기: 한글·영어·옛 이름", Brand.find("benz").contains(Brand.MERCEDES) && Brand.find("쌍용") == listOf(Brand.KGM) && Brand.find("vw").contains(Brand.VOLKSWAGEN) && Brand.find("르노").containsAll(listOf(Brand.RENAULT, Brand.RENAULT_KOREA)) && Brand.find("하발") == listOf(Brand.GREAT_WALL))

    ok("차종 이름만으로 제조사까지 찾음", WorldCatalog.search("코롤라").firstOrNull() == (Brand.TOYOTA to "코롤라") && WorldCatalog.search("f150").first() == (Brand.FORD to "F-150") && WorldCatalog.search("아반").first() == (Brand.HYUNDAI to "아반떼") && WorldCatalog.search("golf").first().first == Brand.VOLKSWAGEN && WorldCatalog.search("x").isEmpty(), WorldCatalog.search("golf").take(5))
    ok("제조사를 붙여 치거나 제조사만 쳐도 찾음", WorldCatalog.search("기아 쏘렌토").first() == (Brand.KIA to "쏘렌토") && WorldCatalog.search("toyota corolla").first() == (Brand.TOYOTA to "코롤라") && WorldCatalog.search("르노 QM6").first().second == "QM6" && WorldCatalog.search("model 3").first() == (Brand.TESLA to "모델 3")
        && WorldCatalog.search("s class").first().first == Brand.MERCEDES && WorldCatalog.search("토요타").let { l -> l.size > 20 && l.all { it.first == Brand.TOYOTA } && l.size == l.distinct().size }
        && WorldCatalog.search("코롤", first = Brand.TOYOTA).first().first == Brand.TOYOTA, listOf("기아 쏘렌토", "toyota corolla", "르노 QM6", "s class").map { WorldCatalog.search(it).take(2) })
    ok("제조사 묶음: 빠진 곳 없음", Brand.byRegion.values.flatten().toSet() == Brand.entries.toSet() - Brand.OTHER && Brand.byRegion.keys.first() == dev.semanti.scan.core.vehicle.Region.KOREA)
    run { val S = dev.semanti.scan.core.vehicle.Support; fun at(b: Brand, m: String, y: Int?) = S.note(VehicleRecord("t", brand = b, model = m, year = y))
        ok("고른 차에서 안 되는 것 미리 알림", at(Brand.TESLA, "모델 3", 2024)!!.contains("테슬라") && at(Brand.BMW, "3시리즈", 2004)!!.contains("K라인") && at(Brand.BMW, "3시리즈", 2020) == null && at(Brand.VOLKSWAGEN, "골프", 2001) != null && at(Brand.GEELY, "쿨레이", 2023)!!.contains("1분") && at(Brand.HYUNDAI, "쏘나타", 2020) == null && at(Brand.HYUNDAI, "마이티", 2003) == null && S.note(null) == null && S.limit(VehicleRecord("t", brand = Brand.GEELY, model = "쿨레이", year = 2023)) == null && at(Brand.AUDI, "A4", 2002)!!.startsWith("2003년쯤 이전 아우디는") && at(Brand.VOLVO, "S40", 2008)!!.contains("볼보") && at(Brand.VOLVO, "XC60", 2010) == null,
            listOf(at(Brand.TESLA, "모델 3", 2024), at(Brand.BMW, "3시리즈", 2004), at(Brand.GEELY, "쿨레이", 2023))) }

    run { fun us(b: Brand, m: String, y: Int? = null) = dev.semanti.scan.core.vehicle.VinResolve.usName(VehicleRecord("t", brand = b, model = m, year = y))
        ok("리콜 조회용 미국 이름", us(Brand.HYUNDAI, "아반떼") == "Elantra" && us(Brand.KIA, "K5", 2018) == "Optima" && us(Brand.KIA, "K5", 2022) == "K5" && us(Brand.HYUNDAI, "쏘나타") == "Sonata" && us(Brand.TOYOTA, "캠리") == "Camry" && us(Brand.TOYOTA, "하이랜더") == "Highlander" && us(Brand.BMW, "") == "", listOf(us(Brand.TOYOTA, "캠리"), us(Brand.HYUNDAI, "쏘나타"))) }

    ok("겹치는 세대도 빠지지 않음", Catalog.generations(Brand.BMW, "3시리즈").map { it.code }.containsAll(listOf("G20", "F30", "E90", "E46", "E36")) && Catalog.generationFor(Brand.BMW, "3시리즈", 2003)?.code == "E46" && Catalog.generationFor(Brand.AUDI, "A3", 2010)?.code == "8P" && Catalog.generationFor(Brand.CHEVROLET, "콜로라도", 2020)?.code == "2세대", Catalog.generations(Brand.BMW, "3시리즈").map { it.label })
    ok("전기차로만 나온 차는 연료를 묻지 않음", Catalog.electricOnly(Brand.TESLA, "모델 3") && Catalog.electricOnly(Brand.NISSAN, "리프") && Catalog.generations(Brand.NISSAN, "리프").all { g -> g.engines.any { it.fuel == "전기" } } && !Catalog.electricOnly(Brand.HYUNDAI, "코나") && !Catalog.electricOnly(Brand.TOYOTA, "코롤라") && Catalog.electricOnly(Brand.NIO, WorldCatalog.cars(Brand.NIO).first().name))

    run { fun air(tx: String, b: Brand?) = EcuHints.isAirbag(tx, b)
        val e = connect(FakeWorld(listOf(U("7E0", "7E8", answer = engine { emptyList() }))), Brand.FORD)
        val shot = runCatching { dev.semanti.scan.core.actuator.ActuatorRunner(e).run(dev.semanti.scan.core.actuator.ActuatorTest("x", "시험", "바디", "737", control = "2F01010301", release = "2F010100", maxSeconds = 1), 1) }.exceptionOrNull()
        ok("에어백 제어기는 어느 제조사든 강제구동을 막음", air("737", Brand.FORD) && air("780", Brand.TOYOTA) && air("715", Brand.VOLKSWAGEN) && air("6F101", Brand.BMW) && air("18DA53F1", Brand.HONDA) && air("752", Brand.RENAULT) && !air("752", Brand.PEUGEOT) && air("752", null) && air("7D2", Brand.KIA) && !air("7E0", null) && shot is SecurityException, shot) }

    // ── 확장 센서 정의 고르기
    fun rec(b: Brand, m: String, fuel: String = "가솔린", eng: String = "") = VehicleRecord("t", brand = b, model = m, fuel = fuel, engineLabel = eng)
    ok("확장 센서: 세계 차종의 정의", ObdbMap.repoFor(rec(Brand.TOYOTA, "코롤라")) == "Toyota-Corolla" && ObdbMap.repoFor(rec(Brand.TOYOTA, "코롤라", "하이브리드", "하이브리드 1.8")) == "Toyota-Corolla-Hybrid" && ObdbMap.repoFor(rec(Brand.HYUNDAI, "쏘나타")) == "Hyundai-Sonata", ObdbMap.candidates(rec(Brand.TOYOTA, "코롤라")))
    ok("확장 센서: 전용 정의가 없으면 제조사 공통을 참고로", ObdbMap.candidates(rec(Brand.VOLKSWAGEN, "페이톤")).singleOrNull()?.let { it.repo == "Volkswagen" && !it.exact } == true && ObdbMap.candidates(rec(Brand.HYUNDAI, "마이티", "디젤")).isEmpty(), ObdbMap.candidates(rec(Brand.VOLKSWAGEN, "페이톤")))
    val forms = SignalSet.parse("t", """{"commands":[{"hdr":"DA10","cmd":{"22":"0001"},"signals":[]},{"hdr":"DA11","pri":"14","rax":"2AF111","cmd":{"22":"0002"},"signals":[]},{"hdr":"D016","pri":"1D","tst":"35","rax":"1EC6AE80","cmd":{"22":"0003"},"signals":[]},
        {"hdr":"DB33","cmd":{"22":"0004"},"signals":[]},{"hdr":"812A","proto":"14230","cmd":{"21":"15"},"signals":[]},{"hdr":"7E0","rax":"7E8","cmd":{"22":"0005"},"filter":{"from":2020},"signals":[]},{"hdr":"6C8","eax":"48","rax":"628","cmd":{"21":"10"},"signals":[]},{"hdr":"FC00","rax":"FE0076","pri":"17","cmd":{"22":"0006"},"signals":[]}]}""")
    ok("확장 센서: 제조사마다 다른 주소 표기", forms.commands.map { it.hdr } == listOf("18DA10F1", "14DA11F1", "1DD01635", "7E0", "6C848", "17FC0076") && Route.rxOf("1DD01635") == "1EC6AE80" && Route.rxOf("14DA11F1") == "14DAF111" && Route.rxOf("17FC0076") == "17FE0076" && forms.commands[4].rax == "628", forms.commands.map { it.key })
    ok("확장 센서: 연식 조건", forms.forYear(2015).commands.size == 5 && forms.forYear(2021).commands.size == 6 && forms.forYear(null).commands.size == 6)

    // ── 차대번호
    fun b(v: String) = Vin.decode(v)
    ok("차대번호: 세계 제조사", b("WBA3D31060F123456").brand == Brand.BMW && b("JTMBFREV10D012345").brand == Brand.TOYOTA && b("VF1BZ1A0H48123456").brand == Brand.RENAULT && b("TMBJG7NE5F0123456").brand == Brand.SKODA && b("LGXCE4CB0P0123456").brand == Brand.BYD && b("1FTFW1ET5DFC10312").brand == Brand.FORD && b("SALLMAMC4BA123456").brand == Brand.LAND_ROVER)
    ok("차대번호: 유럽 벤츠의 핸들 방향 글자를 연식으로 읽지 않음", b("WDD2050421F123456").let { it.brand == Brand.MERCEDES && it.modelYear == null } && b("WVWZZZ1KZ8W123456").modelYear == 2008 && b("WF0AXXGCDA7K12345").modelYear == 2007, b("WDD2050421F123456"))
    ok("차대번호: 전혀 다른 제조사로 골라 뒀으면 차대번호를 따름", Vin.contradicts("WBA3D31060F123456", Brand.TOYOTA).not() && Vin.contradicts("WBA3D31060F123456", Brand.HYUNDAI) && Vin.contradicts("WDD2050421F123456", Brand.HONDA) && Vin.contradicts("JTMBFREV10D012345", Brand.MERCEDES))
    ok("차대번호: 나눠 쓰는 공장·합작 차는 고른 것을 존중", !Vin.contradicts("JTMBFREV10D012345", Brand.LEXUS) && !Vin.contradicts("SJNFAAJ11U1234567", Brand.RENAULT) && !Vin.contradicts("LSVNV2182E2123456", Brand.SKODA) && !Vin.contradicts("LFV2A21K6G3123456", Brand.AUDI) && !Vin.contradicts("WBA", Brand.HYUNDAI))
    ok("차대번호 앞자리: 두 제조사에 겹치는 코드 없음", Vin.wmiClashes().isEmpty(), Vin.wmiClashes())
    val made = FakeWorld(listOf(U("7E0", "7E8", group = listOf("7DF"), answer = engine { emptyList() }), U("6F1", "612", 0x12, 0xF1, answer = ecu(codes = "", vin = "WBA3D31060F123456"))))
    ok("차대번호: 표준으로 안 주는 BMW 는 그 회사 주소로", VinReader.read(connect(made, Brand.BMW))?.vin == "WBA3D31060F123456")

    // ── 기록
    val v = VehicleRecord("a", brand = Brand.GEELY, model = "쿨레이", units = listOf(UnitSeen("713", "793", "ABS"), UnitSeen("6F112", "612", "엔진 DME")))
    ok("차량 기록: 만난 제어기 저장", VehicleRecord.fromMap(v.toMap()) == v && VehicleRecord.fromMap(v.toMap() - "units").units.isEmpty())
}
