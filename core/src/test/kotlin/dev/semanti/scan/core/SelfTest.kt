package dev.semanti.scan.core

import dev.semanti.scan.core.agent.AgentLoop
import dev.semanti.scan.core.agent.ChatBackend
import dev.semanti.scan.core.agent.ToolCall
import dev.semanti.scan.core.agent.Turn
import dev.semanti.scan.core.elm.AdapterCalibrator
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ObdProtocol
import dev.semanti.scan.core.elm.hexToBytes
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.nvh.Dsp
import dev.semanti.scan.core.nvh.NvhAnalyzer
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.EngineGuess
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.FullScan
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.obd.SensorDiagnosis
import dev.semanti.scan.core.sim.FakeElm327
import dev.semanti.scan.core.tools.ApprovalGate
import dev.semanti.scan.core.tools.DiagnosticTools
import dev.semanti.scan.core.tools.ToolSpec
import dev.semanti.scan.core.tools.VehicleHost
import dev.semanti.scan.core.uds.UdsSafety
import dev.semanti.scan.core.uds.UdsService
import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.SignalSet
import dev.semanti.scan.core.vehicle.Vin
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** 외부 테스트 라이브러리 없이 도는 자체 검사. `gradle :core:selfTest` 또는 kotlinc 로 실행. */
object SelfTest {
    private var pass = 0; private var fail = 0
    private fun check(name: String, ok: Boolean, info: Any? = null) {
        if (ok) { pass++; println("  ok   $name") } else { fail++; println("  FAIL $name  ${info ?: ""}") }
    }

    @JvmStatic fun main(args: Array<String>) {
        println("== JSON")
        val j = Json.parse("""{"a":[1,2.5,"x\n",true,null],"b":{"c":"한글"}}""")
        check("json roundtrip", Json.parse(Json.stringify(j)) == j)

        println("== 어댑터 맞춤 (가상 클론 ELM327)")
        val sim = FakeElm327()
        val elm = ElmConnection(sim)
        val steps = mutableListOf<String>()
        val rep = AdapterCalibrator(elm).run("데모") { steps += "${it.index}:${it.state}" }
        check("버전 읽음", rep.profile.version.contains("1.5"), rep.profile.version)
        check("클론 추정", rep.profile.cloneSuspected)
        check("등급 B", rep.profile.grade == 'B', rep.profile.grade)
        check("CAN 11/500", rep.protocol == ObdProtocol.CAN_11_500, rep.protocol)
        check("VIN", rep.vin == sim.vin, rep.vin)
        check("마스크 미지원 감지", !rep.profile.supportsMask)
        check("필터 풀기 방법 확인(ATCRA)", rep.profile.rxReset == "CRA", rep.profile.rxReset)

        println("== 표준 OBD")
        val obd = ObdService(elm)
        val stored = obd.readDtcs(Dtc.Kind.STORED).map { it.code }
        check("확정 코드 P0300,P0171", stored == listOf("P0300", "P0171"), stored)
        check("임시 코드 P0420", obd.readDtcs(Dtc.Kind.PENDING).map { it.code } == listOf("P0420"))
        val rd = obd.readiness().first()
        check("경고등·코드 수", rd.mil && rd.dtcCount == 2, rd)
        val pids = obd.readPids(listOf(Pids.find("rpm")!!, Pids.find("coolant")!!, Pids.find("ltft1")!!, Pids.find("ecu_voltage")!!))
        val rpm = pids.first { it.def.key == "rpm" }.value
        check("RPM 약 812", rpm in 780.0..840.0, rpm)
        check("냉각수 88", pids.first { it.def.key == "coolant" }.value == 88.0)
        check("장기 보정 +9.4", abs(pids.first { it.def.key == "ltft1" }.value - 9.375) < 0.01)
        val sup = obd.supportedPids(1)
        check("지원 PID 체인(0xA6까지)", sup["7E8"]?.contains(0xA6) == true, sup["7E8"]?.size)
        check("변속기도 응답", sup.containsKey("7E9"))
        val ff = obd.freezeFrame().first { it.ecu == "7E8" }
        check("프리즈 프레임 DTC", ff.dtc == "P0300", ff.dtc)
        check("프리즈 프레임 값", ff.values.size >= 5, ff.values.size)
        val m6 = obd.mode06(listOf(0xA2, 0xA4))
        check("Mode06 3번 실린더 60", m6.first { it.mid == 0xA4 && it.tid == 0x0B }.value == 60, m6.map { it.toMap() })

        println("== 확장 진단 (UDS)")
        val uds = UdsService(elm)
        val (proto, abs) = uds.readDtcs("7D1")
        check("ABS C1611 (UDS)", proto == "UDS" && abs.map { it.code } == listOf("C1611"), abs)
        val hits = uds.scan(dev.semanti.scan.core.uds.EcuHints.HKMC.map { it.tx })
        check("ECU 7개 찾음", hits.size == 7, hits.map { it.tx })
        val did = uds.request("7E0", "22F190")
        check("DID F190 VIN", did.toMap()["ascii"].toString().endsWith(sim.vin), did.toMap())
        val nrc = uds.request("7E0", "22ABCD")
        check("NRC 31 해석", nrc.nrc == 0x31)
        check("안전: 2E 막음", !UdsSafety.check("2EF19000".hexToBytes()).allowed)
        check("안전: 27 막음", !UdsSafety.check("2701".hexToBytes()).allowed)
        check("안전: 31 막음", !UdsSafety.check("3101FF00".hexToBytes()).allowed)
        check("안전: 1002(프로그래밍 세션) 막음", !UdsSafety.check("1002".hexToBytes()).allowed)
        check("안전: 22 허용", UdsSafety.check("22F190".hexToBytes()).allowed)
        var threw = false
        try { uds.request("7E0", "2EF1901234") } catch (e: SecurityException) { threw = true }
        check("쓰기 요청 예외", threw)

        println("== 전체 스캔")
        val report = FullScan(elm).run(sim.vin)
        check("고장 시스템 2 (엔진·ABS)", report.faultCount == 2, report.systems.map { it.name + ":" + it.state })
        check("계기판 기록만 → 정상", report.systems.first { it.tx == "7C6" }.state.name == "OK")
        check("응답 없음 14", report.silentCount == 14, report.silentCount)

        println("== 도구 (MCP·A모드 공통)")
        var approve = false
        val host = object : VehicleHost {
            override val elm = elm
            override val signalSet: SignalSet? = null
            override fun connect() = mapOf("ok" to true)
            override fun status() = mapOf("adapter" to elm.version)
        }
        val reg = DiagnosticTools.build(host, ApprovalGate { _, _, _, _ -> approve })
        check("도구 수", reg.all().size >= 18, reg.all().size)
        check("MCP 형식", reg.all().all { it.toMcp()["inputSchema"].obj()["type"] == "object" })
        val blocked = reg.call("uds_request", mapOf("ecu" to "7E0", "payload" to "2EF19001"))
        check("AI 쓰기 요청 막힘", blocked.isError && blocked.text.contains("막"), blocked.text)
        val denied = reg.call("obd_clear_dtcs", mapOf("reason" to "테스트"))
        check("승인 없으면 삭제 안 됨", denied.isError, denied.text)
        check("삭제 거부 뒤 코드 그대로", obd.readDtcs(Dtc.Kind.STORED).size == 2)
        approve = true
        val ok = reg.call("obd_clear_dtcs", mapOf("reason" to "테스트"))
        check("승인하면 삭제", !ok.isError && obd.readDtcs(Dtc.Kind.STORED).isEmpty(), ok.text)
        val live = reg.call("obd_read_pids", mapOf("preset" to "공회전 점검", "samples" to 3, "interval_ms" to 0))
        check("라이브 통계", !live.isError && live.text.contains("\"avg\""), live.text.take(200))

        println("== 고장코드 설명")
        check("P0300 설명", dev.semanti.scan.core.obd.DtcText.describe("P0300").contains("실화"))
        check("P0304 → 4번 실린더", dev.semanti.scan.core.obd.DtcText.describe("P0304").startsWith("4번 실린더"))
        check("P0263 → 1번 인젝터 기여도", dev.semanti.scan.core.obd.DtcText.describe("P0263").startsWith("1번 실린더 인젝터 기여도"))
        check("C1611 → 제조사 전용", dev.semanti.scan.core.obd.DtcText.describe("C1611").contains("제조사"))
        run {
            val T = dev.semanti.scan.core.obd.DtcText; val old = T.brand
            val H = dev.semanti.scan.core.data.HkDtc; val B = dev.semanti.scan.core.vehicle.Brand.KIA
            T.brand = { B }
            check("현대·기아 전용 코드", H.size > 200 && T.describe("C1611").contains("EMS") && !T.unsure("C1611") && T.describe("P1326-00").contains("베어링") && T.source("C1611").contains("NHTSA"), T.describe("C1611"))
            check("현대·기아에 제조사 모르는 자료를 안 붙임", T.describe("U1100-87").let { !it.contains("SCP") } && T.unsure("U1100"), T.describe("U1100-87"))
            val bl = H.bulletins("P1326", B, "투싼", 2015)
            check("기술회보 연결", bl.isNotEmpty() && bl.first().fits("투싼", 2015) && bl.all { it.url.startsWith("https://static.nhtsa.gov/odi/tsbs/20") && it.url.endsWith(".pdf") }, bl.firstOrNull())
            check("다른 제조사엔 회보·전용 뜻 없음", H.bulletins("P1326", dev.semanti.scan.core.vehicle.Brand.BMW).isEmpty() && H.title("P1326", dev.semanti.scan.core.vehicle.Brand.BMW) == null)
            T.brand = old
            val P = dev.semanti.scan.core.actuator.PublicActuators
            fun ev(b: dev.semanti.scan.core.vehicle.Brand, m: String, g: String, y: Int, f: String = "전기") = dev.semanti.scan.core.vehicle.VehicleRecord(id = "t", brand = b, model = m, generation = g, year = y, fuel = f)
            val HY = dev.semanti.scan.core.vehicle.Brand.HYUNDAI
            val niro = P.forVehicle(ev(B, "니로", "DE", 2020))
            check("공개 강제구동 정의: 확인된 차종만", niro.size == 3 && niro.all { dev.semanti.scan.core.actuator.ActuatorSafety.check(it).ok && it.ecu == "770" } &&
                P.forVehicle(ev(B, "쏘울", "PS", 2016)).all { it.ecu == "771" } && P.forVehicle(ev(HY, "아이오닉 5", "NE", 2022)).isEmpty() &&
                P.forVehicle(ev(B, "니로", "DE", 2020, "하이브리드")).isEmpty() && P.forVehicle(ev(HY, "스타리아", "US4", 2025, "디젤")).isEmpty() && P.forVehicle(null).isEmpty(), niro.size)
            val S = dev.semanti.scan.core.special.SelfGuide
            check("진단기 없이 하는 방법", S.categories.all { id -> dev.semanti.scan.core.special.Special.CATALOG.any { it.id == id } } && S.of("epb")?.possible == false && S.of("oil_reset")?.possible == true)
        }
        check("모르는 코드 가려내기", dev.semanti.scan.core.obd.DtcText.unsure("C1611") && !dev.semanti.scan.core.obd.DtcText.unsure("P0171-00") && !dev.semanti.scan.core.obd.DtcText.unsure("P0304"))
        check("UDS 형식 P0171-00", dev.semanti.scan.core.obd.DtcText.describe("P0171-00").contains("희박"))

        println("== VIN · OBDb 신호")
        val vi = Vin.decode(sim.vin)
        check("VIN → 기아 2021", vi.brand == Brand.KIA && vi.modelYear == 2021, vi)
        val ss = SignalSet.parse("test", """{"commands":[{"hdr":"7B3","rax":"7BB","cmd":{"22":"0100"},"freq":1,"signals":[
            {"id":"T_IN","path":"Climate","fmt":{"bix":8,"len":8,"max":100,"min":-40,"add":-40,"div":2,"unit":"celsius"},"name":"Interior temp"},
            {"id":"T_OUT","path":"Climate","fmt":{"bix":16,"len":8,"max":215,"min":-40,"add":-40,"unit":"celsius"},"name":"Outside temp"}]}]}""")
        val readings = ss.read(uds, ss.find("temp"))
        check("OBDb 신호 2개 읽음", readings.size == 2 && readings.all { it.value != null }, readings.map { it.toMap() })
        check("실내 온도 1.0°C (0x52/2-40)", abs((readings.first { it.signal.id == "T_IN" }.value ?: 0.0) - 1.0) < 1e-9, readings.map { it.value })
        check("외기 30°C (0x46-40)", readings.first { it.signal.id == "T_OUT" }.value == 30.0)
        run {
            val ps = SignalSet.parse("probe", """{"commands":[
                {"hdr":"7B3","rax":"7BB","cmd":{"22":"0100"},"signals":[{"id":"A","path":"x","fmt":{"len":8},"name":"a"}]},
                {"hdr":"7B3","rax":"7BB","cmd":{"22":"0199"},"signals":[{"id":"B","path":"x","fmt":{"len":8},"name":"b"}]},
                {"hdr":"7A5","rax":"7AD","cmd":{"22":"0101"},"signals":[{"id":"C","path":"x","fmt":{"len":8},"name":"c"}]},
                {"hdr":"7A5","rax":"7AD","cmd":{"22":"0102"},"signals":[{"id":"D","path":"x","fmt":{"len":8},"name":"d"}]},
                {"hdr":"7A5","rax":"7AD","cmd":{"22":"0103"},"signals":[{"id":"E","path":"x","fmt":{"len":8},"name":"e"}]},
                {"hdr":"7A5","rax":"7AD","cmd":{"22":"0104"},"signals":[{"id":"F","path":"x","fmt":{"len":8},"name":"f"}]}]}""")
            val pr = dev.semanti.scan.core.vehicle.SignalProbe.run(uds, ps)
            check("응답 확인: 되는 것만 남김", pr.alive == setOf("7B3.7BB.220100") && pr.dead.size == 5 && pr.silentEcus == setOf("7A5"), pr)
            val D = dev.semanti.scan.core.uds.DidScan
            val told = mutableListOf<String>(); val oc = D.run(uds, "7B3", listOf("2101", "2200FF", "220100", "220101"), onHit = { told += it.request })
            check("항목 찾기: 찾는 대로 바로 알려 줌", told == listOf("220100"), told)
            check("항목 찾기: 답한 항목만", oc.hits.map { it.request } == listOf("220100") && oc.hits[0].body.size == 4, oc.hits.map { it.toMap() } to oc.note)
            val none = D.run(uds, "7A5", D.plan(Brand.KIA, dev.semanti.scan.core.uds.DidScan.Mode.QUICK))
            check("항목 찾기: 답 없는 제어기는 바로 멈춤", none.hits.isEmpty() && none.sent <= 8 && none.note != null, none.sent to none.note)
            check("항목 찾기: 계획 크기", D.plan(Brand.KIA, dev.semanti.scan.core.uds.DidScan.Mode.QUICK).size == 255 + 6 * 256 && D.plan(null, dev.semanti.scan.core.uds.DidScan.Mode.FULL).size == 255 + 65536 && D.plan(Brand.KIA, dev.semanti.scan.core.uds.DidScan.Mode.QUICK).all { it.startsWith("21") || it.startsWith("22") })
            val blocked = runCatching { D.run(uds, "7B3", listOf("2E010000")) }.exceptionOrNull()
            check("항목 찾기: 쓰기 요청은 막힘", blocked is SecurityException, blocked)
            val G = dev.semanti.scan.core.uds.DidGuess
            fun smp(rpm: Double, cool: Double) = dev.semanti.scan.core.uds.DidGuess.Sample(mapOf("rpm" to rpm, "coolant" to cool, "voltage" to 14.1),
                mapOf("22E001" to byteArrayOf(0x11, ((rpm * 4).toInt() shr 8).toByte(), ((rpm * 4).toInt() and 0xFF).toByte(), (cool + 40).toInt().toByte(), 0x00, 141.toByte())))
            val gs = G.guess(listOf(smp(700.0, 80.0), smp(1500.0, 81.0), smp(2200.0, 82.0)))
            check("뜻 추정: 회전수(강함)·냉각수(약함)·전압(약함)", gs.any { it.refKey == "rpm" && it.byteIndex == 1 && it.strong && it.formula == "(B*256+C)/4" } &&
                gs.any { it.refKey == "coolant" && it.byteIndex == 3 && !it.strong && it.formula == "D-40" } && gs.any { it.refKey == "voltage" && it.byteIndex == 5 && it.formula == "F*0.1" }, gs)
            check("뜻 추정: 한 번만 읽으면 안 냄", G.guess(listOf(smp(700.0, 80.0))).isEmpty())
        }

        println("== NVH")
        val sr = 48_000; val n = sr * 3
        val f1 = 812 / 60.0
        val a = FloatArray(n) { i -> val t = i.toDouble() / sr
            (0.3 * sin(2 * PI * f1 * 2 * t) + 0.12 * sin(2 * PI * f1 * 4 * t) + 0.05 * sin(2 * PI * 2400 * t)).toFloat() }
        val delay = 12
        val b = FloatArray(n) { i -> if (i >= delay) a[i - delay] * 0.9f else 0f }
        val res = NvhAnalyzer.analyze(listOf(a, b), sr, rpm = 812.0, cylinders = 4, nfft = 65536)
        val peaks = res["peaks"].arr().map { it.obj() }
        val p2 = peaks.firstOrNull { abs((it["hz"] as Double) - f1 * 2) < 0.5 }
        check("엔진 2차(점화) 피크 매칭", p2?.get("match")?.toString()?.contains("점화") == true, peaks)
        check("2.4kHz 벨트대 피크", peaks.any { abs((it["hz"] as Double) - 2400) < 2 })
        val rng = java.util.Random(3)
        val noise = FloatArray(16384) { (rng.nextGaussian() * 0.2).toFloat() + a[it] }
        val noiseB = FloatArray(16384) { i -> if (i >= delay) noise[i - delay] * 0.8f else 0f }
        val tau = Dsp.tdoa(noise, noiseB, sr, 0.001)
        check("방향: 지연 12샘플", abs(tau * sr - delay) < 0.5, tau * sr)

        println("== 센서 진단 · 기록 · 강제구동 · CAN · 지침서")
        val tmp = java.nio.file.Files.createTempDirectory("scan").toFile()
        val hist = dev.semanti.scan.core.history.ScanHistory(java.io.File(tmp, "h"))
        val man = dev.semanti.scan.core.manual.ManualIndex(java.io.File(tmp, "m.json"))
        man.addDocument("엔진 정비", listOf("점화 계통 점검. 점화코일 1차 저항을 측정한다. P0300 실화 시 점화플러그 간극 확인", "냉각 계통: 서모스탯 열림 온도 82도"))
        val ioTest = dev.semanti.scan.core.actuator.ActuatorTest("fan", "냉각팬 구동(시험 정의)", "냉각", "7E0", control = "2F123403FF", release = "2F123400", maxSeconds = 3, engine = "any")
        val host2 = object : VehicleHost {
            override val elm = elm
            override val signalSet: SignalSet? = null
            override fun connect() = mapOf("ok" to true)
            override fun status() = mapOf("adapter" to elm.version)
            override val history = hist
            override val manual = man
            override fun actuators() = listOf(ioTest, ioTest.copy(id = "srs", ecu = "7D2", name = "에어백 시험"))
            override val displacementL = 2.0
        }
        val reg2 = DiagnosticTools.build(host2, ApprovalGate { _, _, _, _ -> true })
        val diag = reg2.call("sensor_diagnose", mapOf("seconds" to 5))
        check("센서 진단 결과", !diag.isError && diag.text.contains("연료 보정 B1") && diag.text.contains("충전 전압"), diag.text.take(300))
        reg2.call("full_scan", mapOf("quick" to true)); reg2.call("full_scan", mapOf("quick" to true))
        check("스캔 기록 2개 저장", hist.list().size >= 1, hist.list().size)
        val cmp = dev.semanti.scan.core.history.ScanHistory.compare(
            mapOf("startedAt" to 1L, "obdDtcs" to listOf(mapOf("ecu" to "7E8", "code" to "P0300")), "systems" to emptyList<Any>()),
            mapOf("startedAt" to 2L, "obdDtcs" to listOf(mapOf("ecu" to "7E8", "code" to "P0171")), "systems" to emptyList<Any>()))
        check("비교: 사라짐·새로 생김", cmp["cleared"].toString().contains("P0300") && cmp["new"].toString().contains("P0171"), cmp)
        val case = dev.semanti.scan.core.community.RepairCase("c1", 0, "KNAGT41AXM5", "기아", "K5", 2021, 80000, listOf("P0300"), "공회전 떨림", "3번 코일 저항 무한대", "3번 점화코일", "점화코일 단선")
        val after = mapOf("obdDtcs" to emptyList<Any>(), "systems" to listOf(mapOf("ecu" to "7E0", "state" to "정상")))
        check("검증: 워밍업 부족", !dev.semanti.scan.core.community.RepairCase.verify(case, null, after, 1).first)
        check("검증: 통과", dev.semanti.scan.core.community.RepairCase.verify(case, null, after, 4).first)
        check("공개용에 VIN 11자리만", case.toPublic()["vin11"] == "KNAGT41AXM5" && !case.toPublic().containsKey("beforeScanId"))
        val act = reg2.call("actuator_run", mapOf("id" to "fan", "seconds" to 2))
        check("강제구동 실행·제어권 반환", !act.isError && act.text.contains("제어권 돌려주기: OK"), act.text)
        val srs = reg2.call("actuator_run", mapOf("id" to "srs"))
        check("에어백 강제구동 막힘", srs.isError && srs.text.contains("에어백"), srs.text)
        check("잘못된 정의(쓰기) 막힘", !dev.semanti.scan.core.actuator.ActuatorSafety.check(ioTest.copy(control = "2EF19001")).ok)
        val m8 = reg2.call("actuator_run", mapOf("mode08_tid" to "01"))
        check("Mode 08 시험", !m8.isError && m8.text.contains("받아들였"), m8.text)
        val mon = reg2.call("can_monitor", mapOf("seconds" to 1))
        check("CAN 모니터 ID 모음", !mon.isError && mon.text.contains("\"316\""), mon.text.take(200))
        check("모니터 뒤 정상 명령", obd.readPids(listOf(Pids.find("coolant")!!)).isNotEmpty())
        val sn = reg2.call("shop_notes", mapOf("query" to "P0171 공회전에서만 희박"))
        check("정비 수첩 도구: 코드와 말로 찾기", !sn.isError && "흡기 누설 찾기" in sn.text && "trap" in sn.text, sn.text.take(200))
        val ms = reg2.call("search_manual", mapOf("query" to "점화코일 저항"))
        check("내 지침서에서 근거 토막 찾기", man.passages("점화코일 저항이 얼마야?").firstOrNull()?.page == 1 && man.passages("P0300 어떻게 봐?").firstOrNull()?.page == 1 && man.passages("서모스탯 열림 온도는?").firstOrNull()?.page == 2)
        check("상관없는 질문엔 지침서를 붙이지 않기", man.passages("에어컨이 안 시원해").isEmpty() && man.passages("오늘 날씨 어때").isEmpty())
        check("수식 기호를 보통 글로", dev.semanti.scan.core.diag.Advisor.unmath("저항은 $0.79 \\ \\Omega \\pm 15\\%$, $20^\\circ\\text{C}$ 기준") == "저항은 0.79 Ω ± 15%, 20°C 기준", dev.semanti.scan.core.diag.Advisor.unmath("저항은 $0.79 \\ \\Omega \\pm 15\\%$, $20^\\circ\\text{C}$ 기준"))
        val longPage = (1..40).joinToString("\n\n") { "일반 안내 문단 $it 입니다. 이 문단에는 규정값이 없습니다. ".repeat(6) } + "\n\nP0300 점검: 점화코일 1차 저항 0.5~0.7 Ω, 플러그 간극 1.0~1.1 mm"
        val pg = dev.semanti.scan.core.diag.Advisor.page("점화 계통", longPage, listOf("P0300", "점화코일"))
        check("긴 지침서 화면은 필요한 토막만", "0.5~0.7" in pg.user && pg.user.length < 3600, "${pg.user.length}자")
        check("지침서 검색", !ms.isError && ms.text.contains("\"page\": 1"), ms.text.take(200))

        println("== 스캐너 추가 기능")
        check("DTC 인코딩 왕복", dev.semanti.scan.core.obd.Dtc.encode("C1611").let { (h, l) -> dev.semanti.scan.core.obd.Dtc.decode(h, l) } == "C1611")
        val m09 = reg2.call("obd_vehicle_info", emptyMap())
        check("Mode 09 CALID·CVN·ECU 이름", !m09.isError && m09.text.contains("DL3G20NF1A2B3C4D") && m09.text.contains("1A2B3C4D") && m09.text.contains("ECM-EngineControl"), m09.text.take(300))
        val ei = reg2.call("ecu_info", mapOf("ecu" to "7E0"))
        check("ECU 식별 정보", !ei.isError && ei.text.contains("39110-2M100") && ei.text.contains("KEFICO"), ei.text.take(300))
        val dd = reg2.call("uds_dtc_detail", mapOf("ecu" to "7E0", "code" to "P0300-00"))
        check("고장코드 스냅샷·발생 횟수", !dd.isError && dd.text.contains("\"did\": \"0C02\"") && dd.text.contains("\"value\": 5"), dd.text.take(400))
        val rd41 = reg2.call("obd_readiness", mapOf("this_cycle" to true))
        check("이번 주행 레디니스(PID 41)", !rd41.isError, rd41.text.take(200))
        val bt = dev.semanti.scan.core.obd.BatteryTest.analyze((0..60).map { i -> val t = i * 250L
            t to when { t < 3000 -> 12.55; t < 4500 -> 9.9 + (t % 500) / 1000.0; else -> 14.2 } })
        check("배터리 시험 판정", bt.rest == 12.55 && bt.crankMin != null && bt.crankMin!! < 10.5 && bt.running!! > 14.0 && bt.findings.none { it.level == SensorDiagnosis.Level.BAD }, bt.toMap())
        fun bats(end: Int, v: (Int) -> Double) = dev.semanti.scan.core.obd.BatteryTest.analyze((0..end / 250).map { i -> i * 250L to v(i * 250) })
        check("배터리 시험: 시동 직후의 낮은 전압은 고장으로 보지 않고, 오래 두어도 낮으면 말함", bats(7000) { if (it < 4000) 12.6 else if (it < 5000) 10.3 else 12.5 }.findings.first { it.item == "충전 전압" }.level == SensorDiagnosis.Level.INFO &&
            bats(15000) { if (it < 4000) 12.6 else if (it < 5000) 10.3 else 12.6 }.findings.first { it.item == "충전 전압" }.level == SensorDiagnosis.Level.WARN && bats(15000) { if (it < 4000) 12.4 else if (it < 5000) 10.1 else 11.8 }.findings.first { it.item == "충전 전압" }.level == SensorDiagnosis.Level.BAD)
        check("배터리 시험: 시동이 걸린 채 재면 '충분해요'라고 하지 않음", bats(5000) { 14.1 }.findings.first().let { it.level == SensorDiagnosis.Level.INFO && "막 끈" in it.detail })
        val btLive = dev.semanti.scan.core.obd.BatteryTest.record(elm, 0.5)
        check("배터리 전압 기록(ATRV)", btLive.size >= 2, btLive.size)
        val html = dev.semanti.scan.core.report.ReportHtml.render(report.toMap(), "기아 K5")
        check("HTML 리포트", html.startsWith("<!DOCTYPE html>") && html.contains("P0300") && html.contains("기아 K5") && !html.contains("<script"), html.length)

        println("== 24V 상용차")
        truckTests { n, c, d -> check(n, c, d) }
        println("== 키를 끈 채 꽂은 차 · 표준 OBD 를 안 하는 차")
        keyOffTests { n, c, d -> check(n, c, d) }
        println("== 세계 제조사: 주소와 통신 방식이 다른 가상 차들")
        worldTests { n, c, d -> check(n, c, d) }

        println("== 센서 이름 찾기")
        run {
            fun f(q: String) = Pids.ALL.filter { Pids.matches(q, it.name, it.key, it.unit) }.map { it.key }.toSet()
            check("흔히 부르는 말로도 찾음", listOf("산소" to "o2_b1s2", "O2" to "o2_b1s1", "수온" to "coolant", "알피엠" to "rpm", "맵센서" to "map", "연료 보정" to "ltft1", "연료보정 b1" to "stft1", "악셀" to "pedal_d", "진각" to "timing", "유온" to "oil_temp", "터보" to "vgt_act").all { (q, k) -> k in f(q) },
                listOf("산소", "수온", "맵센서", "연료보정 b1", "악셀").associateWith { f(it) })
            check("엉뚱한 것은 안 나옴", "coolant" !in f("산소") && "rpm" !in f("온도") && f("없는말").isEmpty())
        }

        println("== http 는 집 안 주소로만")
        check("집 안 주소", listOf("192.168.0.2", "10.0.0.5", "172.20.1.1", "127.0.0.1", "localhost", "mypc", "mypc.local", "100.101.102.103", "[fe80::1]", "fd12::3").all { dev.semanti.scan.core.agent.Lan.isLocal(it) })
        check("바깥 주소", listOf("8.8.8.8", "172.32.0.1", "192.169.0.1", "example.com", "192.168.0.2.example.com", "api.anthropic.com", "2606:4700::1", "100.128.0.1").none { dev.semanti.scan.core.agent.Lan.isLocal(it) })

        println("== 진단기와 첫인사")
        run {
            /** 첫 명령을 흘리거나(lose), 앞 연결이 하던 일이 남아 첫 글자에 멈추거나(busy), 이름이 ELM 이 아닌(other) 진단기 */
            class Odd(val car: FakeElm327 = FakeElm327(), var lose: Int = 0, var busy: Boolean = false, val other: Boolean = false) : dev.semanti.scan.core.elm.ElmTransport {
                override val name = "odd"; override fun close() = car.close()
                override fun write(data: ByteArray) { if (lose > 0) { lose--; return }; if (busy) { busy = false; car.write("ATMA\r".toByteArray()); car.write(data.copyOf(1)); car.write(data.copyOfRange(1, data.size)) } else car.write(data) }
                override fun read(buffer: ByteArray, timeoutMs: Long): Int { val n = car.read(buffer, timeoutMs); if (n == 0) Thread.sleep(minOf(timeoutMs, 20)); if (other && n > 0) String(buffer, 0, n, Charsets.US_ASCII).replace("ELM327", "OBD327").toByteArray(Charsets.US_ASCII).copyInto(buffer); return n }
            }
            fun meet(t: dev.semanti.scan.core.elm.ElmTransport) = runCatching { AdapterCalibrator(ElmConnection(t)).run("시험") }
            val vin = "KNAGT41AXM5123456"
            check("첫 명령을 흘려도 붙음", meet(Odd(lose = 1)).getOrNull()?.vin == vin)
            check("덜 적힌 명령이 남아 있어도 붙음", meet(FakeElm327().also { it.write("01".toByteArray()) }).getOrNull()?.vin == vin)
            check("앞 앱이 하던 일이 남아 있어도 붙음", meet(Odd(busy = true)).getOrNull()?.vin == vin)
            check("이름이 ELM 이 아닌 호환품도 씀", meet(Odd(other = true)).getOrNull()?.vin == vin)
            val t0 = System.currentTimeMillis(); val none = meet(Odd(lose = 99)).exceptionOrNull()?.message.orEmpty(); check("답이 없으면 15초 안에 무엇을 할지 알려 줌", "다시 꽂고" in none && System.currentTimeMillis() - t0 < 15_000, none)
        }

        println("== 와이파이 진단기")
        run {
            val home = java.net.InetAddress.getByName("127.0.0.1"); val srv = java.net.ServerSocket(0, 1, home); val car = FakeElm327()
            kotlin.concurrent.thread(isDaemon = true) {
                val s = srv.accept(); val x = ByteArray(256); val b = ByteArray(256); s.soTimeout = 5
                while (!s.isClosed) { val n = try { s.getInputStream().read(b) } catch (_: java.net.SocketTimeoutException) { 0 }; if (n < 0) break; if (n > 0) car.write(b.copyOf(n)); val k = car.read(x, 1); if (k > 0) s.getOutputStream().write(x, 0, k) }
            }
            val t = dev.semanti.scan.core.elm.TcpTransport("127.0.0.1", srv.localPort); val e = ElmConnection(t); e.reset(); e.probe()
            check("와이파이로 붙어 차까지 답을 받음", e.version.contains("ELM", true) && e.heard, e.version)
            t.close(); val gone = runCatching { e.command("ATRV", 500) }.exceptionOrNull()
            check("끊기면 끊겼다고 함", e.dead && gone is dev.semanti.scan.core.elm.ElmException, gone); srv.close()
            val none = runCatching { dev.semanti.scan.core.elm.TcpTransport("127.0.0.1", srv.localPort) }.exceptionOrNull()
            check("없는 주소면 무엇을 볼지 알려 줌", none is dev.semanti.scan.core.elm.ElmException && "와이파이" in none.message!!, none)
        }

        println("== 다리 인사")
        run {
            val out = mutableListOf<String>(); val pr = dev.semanti.scan.core.bridge.BridgeProtocol(dev.semanti.scan.core.tools.ToolRegistry(), "시험", { out += it }); pr.onOpen(); pr.shutdown()
            val h = Json.parse(out.first()).obj()
            check("다리에 일하는 순서를 같이 보냄(진단 흐름부터)", h.str("type") == "hello" && h.str("guide")!!.let { "diagnose(action=state)" in it && it.length < 4000 }, h.str("guide")?.length)
        }
        println("== 특수 기능")
        val sasDef = dev.semanti.scan.core.special.SpecialFunction("sas_test", "SAS 영점(시험)", "sas", "7D1", engine = "any", steps = listOf(
            dev.semanti.scan.core.special.SpecialStep("22F190", note = "읽기 확인"),
            dev.semanti.scan.core.special.SpecialStep("3101FF01", prompt = "핸들을 정중앙에 두세요"),
            dev.semanti.scan.core.special.SpecialStep("3103FF01", expect = "7103FF0100", poll = true, timeoutS = 5),
            dev.semanti.scan.core.special.SpecialStep("1101", note = "ECU 리셋")))
        check("특수 기능 정의 통과", dev.semanti.scan.core.special.Special.check(sasDef).ok, dev.semanti.scan.core.special.Special.check(sasDef))
        check("보안 접근 막힘", !dev.semanti.scan.core.special.Special.check(sasDef.copy(steps = listOf(dev.semanti.scan.core.special.SpecialStep("2701")))).ok)
        check("VIN 쓰기 막힘", !dev.semanti.scan.core.special.Special.check(sasDef.copy(steps = listOf(dev.semanti.scan.core.special.SpecialStep("2EF19041")))).ok)
        check("값 쓰기(2E·3D) 막힘(자동차관리법 35조 2항)", listOf("2E010001", "3D110001").all { w -> dev.semanti.scan.core.special.Special.check(sasDef.copy(steps = listOf(dev.semanti.scan.core.special.SpecialStep(w)))).let { !it.ok && "제35조" in it.reason } })
        check("중간 ECU 리셋 막힘", !dev.semanti.scan.core.special.Special.check(sasDef.copy(steps = listOf(dev.semanti.scan.core.special.SpecialStep("1101"), dev.semanti.scan.core.special.SpecialStep("22F190")))).ok)
        check("2F 되돌리기 없으면 막힘", !dev.semanti.scan.core.special.Special.check(sasDef.copy(steps = listOf(dev.semanti.scan.core.special.SpecialStep("2F01000301")))).ok)
        check("프로그래밍 세션 막힘", !dev.semanti.scan.core.special.Special.check(sasDef.copy(steps = listOf(dev.semanti.scan.core.special.SpecialStep("1002")))).ok)
        val prompts = mutableListOf<String>()
        val spRun = dev.semanti.scan.core.special.SpecialRunner(elm).run(sasDef, { p -> prompts += p; true })
        check("특수 기능 실행(확인·결과 반복 확인)", spRun.ok && prompts == listOf("핸들을 정중앙에 두세요") && spRun.log.any { it.contains("완료") }, spRun.log)
        val stop = dev.semanti.scan.core.special.SpecialRunner(elm).run(sasDef, { false })
        check("사람이 중단하면 멈춤", !stop.ok && stop.log.any { it.contains("중단") }, stop.log)
        check("특수 기능 뒤 일반 OBD", obd.readPids(listOf(Pids.find("coolant")!!)).isNotEmpty())
        check("24V 경고", dev.semanti.scan.core.j1939.J1939.voltageWarning(27.4) != null && dev.semanti.scan.core.j1939.J1939.voltageWarning(12.6) == null)

        println("== 여러 브랜드·정밀 스캔·AI 종합 분석")
        check("여러 PID 한 번에 읽기", obd.readPids(listOf("rpm", "coolant", "stft1", "ltft1").mapNotNull { Pids.find(it) }).size == 4 && elm.multiPidOk == true, elm.multiPidOk)
        check("브랜드별 주소 목록", dev.semanti.scan.core.uds.EcuHints.forBrand(dev.semanti.scan.core.vehicle.Brand.VOLKSWAGEN).any { it.tx == 0x713 && it.rxId == 0x77D } &&
            dev.semanti.scan.core.uds.EcuHints.forBrand(dev.semanti.scan.core.vehicle.Brand.CHEVROLET).any { it.rxId == 0x643 })
        val sim2 = FakeElm327(clone = false); val elm2 = ElmConnection(sim2)
        dev.semanti.scan.core.elm.AdapterCalibrator(elm2).run("데모2")
        val sw = UdsService(elm2).sweep()
        check("정밀 스캔: +8 이 아닌 응답 주소 알아내기(713→77D)", sw.any { it.tx == "713" && it.rx == "77D" } && sw.any { it.tx == "7D1" }, sw.map { it.tx + "→" + it.rx })
        check("알아낸 응답 주소로 고장코드 읽기", runCatching { UdsService(elm2).readDtcs("713") }.isSuccess && elm2.rxMap["713"] == "77D")
        val deepRep = FullScan(elm2).run("WVWZZZ1KZ8W123456", deep = true)
        check("VW VIN 전체 스캔(정밀)", deepRep.systems.any { it.tx == "713" && it.name.contains("ABS") }, deepRep.systems.map { it.tx + ":" + it.name + ":" + it.state })
        val snap = reg2.call("vehicle_snapshot", mapOf("seconds" to 5))
        check("AI 종합 분석 데이터", !snap.isError && snap.text.contains("\"sensors\"") && snap.text.contains("엔진 회전수") && snap.text.contains("misfirePerCylinder") && snap.text.contains("analysisGuide"), snap.text.take(300))
        val cap = reg2.call("data_capture", mapOf("seconds" to 5, "pids" to listOf("rpm", "coolant")))
        check("센서 기록", !cap.isError && cap.text.contains("\"series\"") && !cap.text.contains("_raw"), cap.text.take(200))

        println("== 소리·데이터 시간 맞추기")
        run {
            val sr = 16000; val dur = 4.0; val n = (sr * dur).toInt()
            fun trueRpm(tMs: Double) = 800 + 1200 * (tMs / 4000.0).coerceIn(0.0, 1.0)
            var ph = 0.0; val rnd = java.util.Random(3)
            val audio = FloatArray(n) { i -> val t = i * 1000.0 / sr; ph += 2 * Math.PI * (trueRpm(t) / 60 * 2) / sr; (0.5 * Math.sin(ph) + 0.05 * rnd.nextGaussian()).toFloat() }
            // 블루투스로 250ms 늦게 찍힌 회전수(값은 250ms 전 것)
            val track = (0..40).map { k -> val t = k * 100.0; dev.semanti.scan.core.nvh.OrderTracking.Sample(t, trueRpm(t - 250)) }
            val r = dev.semanti.scan.core.nvh.NvhAnalyzer.analyze(listOf(audio), sr, rpmTrack = track, rttMs = listOf(180.0, 220.0), nfft = 8192)
            @Suppress("UNCHECKED_CAST") val tm = r["timing"] as Map<String, Any?>
            val lag = (tm["estimatedLagMs"] as Number).toDouble()
            check("블루투스 지연 찾기(250ms)", tm["lagConfident"] == true && kotlin.math.abs(lag - 250) <= 40, tm)
            @Suppress("UNCHECKED_CAST") val op = r["orderPeaks"] as List<Map<String, Any?>>
            check("회전수가 변해도 차수로 잡기(2차 = 점화)", op.isNotEmpty() && kotlin.math.abs((op[0]["order"] as Number).toDouble() - 2.0) < 0.1 && op[0]["match"] == "점화 차수", op.take(2))
        }

        println("== 설명서 비교로 더한 기능")
        check("계산식", dev.semanti.scan.core.obd.Formula("(A*256+B)/4").eval(listOf(0x0C, 0x80)) == 800.0 && dev.semanti.scan.core.obd.Formula("{A:7}").eval(listOf(0x80)) == 1.0 && dev.semanti.scan.core.obd.Formula("A-40").eval(listOf(125)) == 85.0)
        val cp = dev.semanti.scan.core.obd.CustomPid("rpm2", "회전수(사용자)", "rpm", "", "010C", "(A*256+B)/4")
        val cpv = runCatching { cp.read(elm) }
        check("사용자 PID(표준 주소)", cpv.getOrNull()?.let { it in 600.0..1000.0 } == true, cpv)
        val cp2 = dev.semanti.scan.core.obd.CustomPid("vin1", "VIN 첫 글자", "", "7E0", "22F190", "A")
        check("사용자 PID(ECU 주소, DID)", runCatching { cp2.read(elm) }.getOrNull() == 'K'.code.toDouble())
        check("사용자 PID 쓰기 요청 막힘", dev.semanti.scan.core.obd.CustomPid("x", "x", "", "7E0", "2EF19041", "A").check() != null)
        val em = reg2.call("emission_precheck", emptyMap())
        check("배출가스 검사 준비(경고등·코드 있으면 불합격)", !em.isError && em.text.contains("\"level\": \"fail\""), em.text.take(300))
        val o2 = reg2.call("obd_o2_test", emptyMap())
        check("Mode 05 는 CAN 차에서 Mode 06 안내", o2.isError && o2.text.contains("Mode 06"), o2.text)

        println("== AI 진단 리뷰 · 글 도구 호출")
        val tc1 = dev.semanti.scan.core.agent.TextToolCalls.parse("먼저 볼게요 <tool_call>{\"name\": \"obd_read_pids\", \"arguments\": {\"pids\": [\"rpm\"]}}</tool_call>")
        val tc2 = dev.semanti.scan.core.agent.TextToolCalls.parse("<tool_call>\n<function=full_scan>\n<parameter=quick>\ntrue\n</parameter>\n</function>\n</tool_call>")
        check("글 도구 호출 읽기(JSON·XML 두 모양)", tc1.singleOrNull()?.let { it.first == "obd_read_pids" && (it.second["pids"] as List<*>) == listOf("rpm") } == true &&
            tc2.singleOrNull()?.let { it.first == "full_scan" && it.second["quick"] == true } == true, tc1 to tc2)
        check("답에서 도구 호출 지우기", dev.semanti.scan.core.agent.TextToolCalls.strip("<think>음</think>원인은 점화코일이에요 <tool_call>{}</tool_call>") == "원인은 점화코일이에요")
        val saved = mutableListOf<dev.semanti.scan.core.community.AiDiagnosis>()
        val dxHost = object : VehicleHost by host { override fun recordDiagnosis(d: dev.semanti.scan.core.community.AiDiagnosis): Boolean { saved += d; return true }; override val vin: String? get() = "KMHXX81CBMU123456" }
        val dxReg = DiagnosticTools.build(dxHost, ApprovalGate { _, _, _, _ -> true })
        val dxArgs = mapOf("codes" to listOf("p0301", "P0300"), "summary" to "1번 실화", "likely_causes" to listOf("점화코일", "점화플러그"), "model" to "claude-opus-5-5")
        val r1 = dxReg.call("record_diagnosis", dxArgs)
        check("AI 진단 남기기(Claude 앱은 모델이 밝힌 이름)", !r1.isError && saved.last().let { it.model == "claude-opus-5-5" && it.selfReported && it.via == "claude_app" && it.codes == listOf("P0301", "P0300") && it.vin11 == "KMHXX81CBMU" }, r1.text)
        dev.semanti.scan.core.community.AiCaller.with("gemma4-e2b", "local") { dxReg.call("record_diagnosis", dxArgs + ("model" to "거짓 이름")) }
        check("앱 안 AI 는 앱이 모델 이름을 채움", saved.last().let { it.model == "gemma4-e2b" && !it.selfReported && it.via == "local" })
        val graded = listOf(saved[0].copy(verdict = "hit", rightRank = 1), saved[1].copy(verdict = "miss"), saved[1].copy(id = "z", verdict = "partial"))
        val board = dev.semanti.scan.core.community.AiDiagnosis.scoreboard(graded)
        check("모델별 성적표", board.first()["model"] == "claude-opus-5-5" && board.first()["score"] == 100 && board.last()["score"] == 25, board)
        val case1 = dev.semanti.scan.core.community.RepairCase("c1", 0, "KMHXX81CBMU", "현대", "아반떼", 2021, null, listOf("P0301"), "", "", "코일", "1번 점화코일", diagnoses = graded.take(1))
        val case2 = dev.semanti.scan.core.community.RepairCase.fromMap(Json.parse(Json.stringify(case1.toMap())).obj())
        check("정비 기록에 AI 진단 리뷰 저장·공개", case2.diagnoses.singleOrNull()?.verdict == "hit" && (case1.toPublic()["aiDiagnoses"] as List<*>).size == 1 && saved[0].matches("KMHXX81CBMU", listOf("P0301")) && !saved[0].matches("KNAXX", listOf("P0301")))

        println("== 현장용어")
        val jf = dev.semanti.scan.core.obd.Jargon.annotate("앞 산소센서 히터 · 뒤 산소센서 · 냉각수 온도센서 · 공회전 실화 · 변속기")
        check("현장용어 부가설명(처음 한 번만)", jf == "앞 산소센서(현장: 오투센서) 히터 · 뒤 산소센서 · 냉각수 온도센서(현장: 수온센서) · 공회전(현장: 아이들) 실화(현장: 미스파이어) · 변속기(현장: 미션)", jf)
        check("현장용어 사전에 요청한 말", listOf("찐빠", "스베루", "기리까이", "야마").all { w -> dev.semanti.scan.core.obd.Jargon.TERMS.any { it.field == w } })
        val stH = object : VehicleHost by host { override val shopTerms: Boolean get() = true }
        val st = DiagnosticTools.build(stH, ApprovalGate { _, _, _, _ -> true }).call("shop_terms", emptyMap())
        check("AI 에게 현장용어 말투 알려 주기", !st.isError && st.text.contains("\"useShopTerms\": true") && st.text.contains("현장: 미션 스베루"))

        println("== 공개 데이터")
        val ox = dev.semanti.scan.core.data.ObdEx.get("P0301")
        check("OBDex 내장 자료(코드 9천여 개)", dev.semanti.scan.core.data.ObdEx.size > 9000 && ox != null && ox.causes.isNotEmpty() && ox.title.contains("Misfire"), ox?.title)
        // 코드마다 자리만 훑어 두고 하나씩 푸는 방식이, 통째로 푼 것과 한 글자도 다르지 않은지 전부 맞춰 봐요
        run { val whole = Json.parse(java.util.zip.GZIPInputStream(SelfTest::class.java.getResourceAsStream("/obdex.json.gz")!!).bufferedReader(Charsets.UTF_8).readText()).obj()
            val bad = whole.keys.filter { k -> val m = whole[k].obj(); val i = dev.semanti.scan.core.data.ObdEx.get(k); i == null || i.title != m["t"] || i.symptoms != m["s"].arr().map { it.toString() } || i.causes.map { it.second } != m["c"].arr().map { it.arr()[1].toString() } || i.related != m["r"].arr().map { it.toString() } }
            check("OBDex 하나씩 풀기 = 통째로 풀기", bad.isEmpty() && dev.semanti.scan.core.data.ObdEx.codes() == whole.keys, "다른 코드 ${bad.take(5)}, ${dev.semanti.scan.core.data.ObdEx.size}/${whole.size}") }
        val fakeNet = dev.semanti.scan.core.data.Nhtsa.Get { url -> when {
            url.contains("DecodeVinValues") -> "{\"Results\":[{\"Make\":\"KIA\",\"Model\":\"K5\",\"ModelYear\":\"2021\"}]}"
            url.contains("recallsByVehicle") -> "{\"results\":[{\"NHTSACampaignNumber\":\"21V000\",\"Component\":\"ENGINE\",\"Summary\":\"Piston rings\"}]}"
            url.contains("complaintsByVehicle") -> "{\"results\":[{\"components\":\"ENGINE\",\"summary\":\"CEL with P0301 misfire\"},{\"components\":\"AIR BAGS\",\"summary\":\"light on\"}]}"
            else -> error(url) } }
        val rH = object : VehicleHost by host { override val httpGet get() = fakeNet; override val vin: String? get() = "5XXG64J20MG000001" }
        val rl = DiagnosticTools.build(rH, ApprovalGate { _, _, _, _ -> true }).call("recall_lookup", mapOf("keywords" to listOf("P0301")))
        check("NHTSA 리콜·신고 조회(VIN 해석, 코드로 거르기)", !rl.isError && rl.text.contains("21V000") && rl.text.contains("\"matched\": 1") && rl.text.contains("car.go.kr"), rl.text.take(400))
        run { val urls = mutableListOf<String>(); dev.semanti.scan.core.data.Nhtsa.decodeVin({ urls += it; "{\"Results\":[{}]}" }, "5XXG64J20MG000001")
            check("차대번호 뒤 6자리는 밖으로 안 보냄", urls.single().let { "5XXG64J20MG" in it && "000001" !in it }, urls) }
        val di = reg2.call("dtc_info", mapOf("codes" to listOf("P0171", "P1326")))
        check("dtc_info: OBDex 원인 + 한국어 설명, 없는 코드 안내", !di.isError && di.text.contains("commonCauses") && di.text.contains("OBDex 에 없는 코드"), di.text.take(300))

        val mpEmpty = reg2.call("manual_page", emptyMap())
        val mpH = object : VehicleHost by host { override fun manualPage() = mapOf("shared" to true, "title" to "점화코일 점검", "text" to "1차 저항 0.5~0.7 Ω") }
        val mp = DiagnosticTools.build(mpH, ApprovalGate { _, _, _, _ -> true }).call("manual_page", emptyMap())
        check("보여 준 정비지침서 화면만 AI 가 읽음", mpEmpty.text.contains("\"shared\": false") && mp.text.contains("1차 저항"))

        println("== AI 정비지침서 탐색")
        val visited = mutableListOf<String>()
        val fakeBrowser = object : dev.semanti.scan.core.tools.ManualBrowser {
            var page = "home"
            fun view() = if (page == "home") mapOf("title" to "GSW", "url" to "https://gsw.kia.com/main", "text" to "정비지침서 검색",
                "elements" to listOf(mapOf("id" to 0, "text" to "검색어", "kind" to "input"), mapOf("id" to 1, "text" to "로그아웃", "kind" to "link"), mapOf("id" to 2, "text" to "비밀번호", "kind" to "password")))
                else mapOf("title" to "P0301", "url" to "https://gsw.kia.com/r", "text" to "점화코일 1차 저항 0.6 Ω", "elements" to listOf(mapOf("id" to 0, "text" to "점화코일 점검", "kind" to "link")))
            override fun read() = view().also { visited += "read" }
            override fun open(url: String) = view().also { visited += "open $url" }
            override fun click(id: Int) = view().also { visited += "click $id" }
            override fun type(id: Int, text: String, submit: Boolean): Map<String, Any?> { visited += "type $text"; page = "result"; return view() }
            override fun back() = view()
            override fun allowedHosts() = setOf("gsw.kia.com", "gsw.hyundai.com")
        }
        val mbH = object : VehicleHost by host { override fun manualBrowser() = fakeBrowser }
        val mb = DiagnosticTools.build(mbH, ApprovalGate { _, _, _, _ -> true })
        val m1 = mb.call("manual_browser", mapOf("action" to "read"))
        val m2 = mb.call("manual_browser", mapOf("action" to "click", "id" to 1))
        val m3 = mb.call("manual_browser", mapOf("action" to "type", "id" to 2, "text" to "abcd"))
        val m4 = mb.call("manual_browser", mapOf("action" to "open", "url" to "https://evil.example.com"))
        val m5 = mb.call("manual_browser", mapOf("action" to "type", "id" to 0, "text" to "P0301", "submit" to true))
        check("AI 탐색: 읽기·검색은 되고", !m1.isError && !m5.isError && m5.text.contains("1차 저항"), m5.text)
        check("AI 탐색: 로그아웃·비밀번호·다른 사이트는 막힘", m2.isError && m3.isError && m4.isError && visited.none { it.startsWith("click 1") || it.contains("evil") }, listOf(m2.text, m3.text, m4.text))
        val gT = longArrayOf(0); val g = dev.semanti.scan.core.tools.ManualGuard { gT[0] }
        repeat(60) { gT[0] += 2000; g.tick() }
        gT[0] += 2000
        check("AI 탐색: 10분 60번 제한", g.tick() != null)

        println("== 소리 비교 · 진동")
        fun tone(hz: List<Double>, amp: Double, sr: Int = 48000, sec: Double = 2.0, seed: Int = 1): FloatArray { val r = java.util.Random(seed.toLong()); return FloatArray((sr * sec).toInt()) { i -> ((hz.sumOf { kotlin.math.sin(2 * Math.PI * it * i / sr) } + r.nextGaussian() * 0.05) * amp).toFloat() } }
        val pBase = dev.semanti.scan.core.nvh.SoundCompare.profile(tone(listOf(53.3), 0.2), 48000, "정상", "내장", rpm = 800.0)
        val pNow = dev.semanti.scan.core.nvh.SoundCompare.profile(tone(listOf(53.3, 2500.0), 0.2, seed = 2), 48000, "지금", "내장", rpm = 820.0)
        val sCmp = dev.semanti.scan.core.nvh.SoundCompare.compare(pBase, pNow)
        @Suppress("UNCHECKED_CAST") val up = sCmp["louderBands"] as List<Map<String, Any?>>
        check("기준 녹음 비교: 새로 생긴 2.5kHz 대역 찾기", up.any { kotlin.math.abs((it["hz"] as Double) - 2519.8) < 1 }, sCmp["verdict"])
        val quiet = dev.semanti.scan.core.nvh.SoundCompare.profile(tone(listOf(53.3, 2500.0), 0.02, seed = 3), 48000, "멀리서", "내장")
        val sameShape = dev.semanti.scan.core.nvh.SoundCompare.compare(dev.semanti.scan.core.nvh.SoundCompare.profile(tone(listOf(53.3, 2500.0), 0.2, seed = 4), 48000, "가까이", "내장"), quiet)
        check("음량이 달라도 모양이 같으면 '비슷함'(보정 불필요)", (sameShape["louderBands"] as List<*>).isEmpty())
        check("지점 비교: 큰 쪽이 가까움", dev.semanti.scan.core.nvh.SoundCompare.spots(quiet.copy(label = "앞"), pNow.copy(label = "뒤"))["closer"] == "뒤")
        val rnd = java.util.Random(5)
        val vib = (0 until 2000).map { i -> val t = i * 2_500_000L; val v = (kotlin.math.sin(2 * Math.PI * 26.7 * t / 1e9) * 0.3).toFloat()
            dev.semanti.scan.core.nvh.Vibration.Sample(t + rnd.nextInt(300_000), v + (rnd.nextGaussian() * 0.02).toFloat(), 0.01f, 9.8f + v) }
        val va = dev.semanti.scan.core.nvh.Vibration.analyze(vib, 800.0, null, 4, 2.0)
        @Suppress("UNCHECKED_CAST") val vp = va["peaks"] as List<Map<String, Any?>>
        check("진동: 공회전 점화 차수(26.7Hz) 찾기", vp.any { kotlin.math.abs((it["hz"] as Double) - 26.7) < 1.0 && (it["match"] as? String)?.contains("점화") == true }, vp)

        println("== VIN 자동 읽기")
        check("VIN: Mode 09", dev.semanti.scan.core.vehicle.VinReader.read(elm)?.source == "OBD Mode 09")
        val elmNo09 = ElmConnection(FakeElm327(clone = false, noMode09Vin = true)).also { AdapterCalibrator(it).run("VIN 시험") {} }
        val v2 = dev.semanti.scan.core.vehicle.VinReader.read(elmNo09)
        check("VIN: Mode 09 없으면 UDS 22 F190 으로", v2?.vin == "KNAGT41AXM5123456" && v2.source.startsWith("UDS"), v2)
        check("VIN 형식 검사(I·O·Q 안 됨)", dev.semanti.scan.core.vehicle.VinReader.valid("KNAGT41AXM5123456") && !dev.semanti.scan.core.vehicle.VinReader.valid("KNAGT41AXM512345O"))

        println("== 스캐너 기능으로 더한 것")
        check("시스템 묶음(파워트레인·샤시·바디)", dev.semanti.scan.core.obd.SystemGroup.of("엔진 ECM", "7E0") == dev.semanti.scan.core.obd.SystemGroup.POWERTRAIN &&
            dev.semanti.scan.core.obd.SystemGroup.of("ABS · ESC") == dev.semanti.scan.core.obd.SystemGroup.CHASSIS && dev.semanti.scan.core.obd.SystemGroup.of("에어백 SRS") == dev.semanti.scan.core.obd.SystemGroup.BODY &&
            dev.semanti.scan.core.obd.SystemGroup.of("게이트웨이(19)") == dev.semanti.scan.core.obd.SystemGroup.NETWORK)
        run {
            val L = dev.semanti.scan.core.util.LogSummary
            val lines = mutableListOf("12-19 10:00:00.000  == [연결] 블루투스")
            repeat(300) { lines += "12-19 10:00:01.000  >> 010C"; lines += "12-19 10:00:01.030  << 41 0C 1A F8  (30ms)" }
            lines += "12-19 10:01:00.000  == [화면] 데이터"
            repeat(2000) { lines += "12-19 10:01:01.000  >> 010D"; lines += "12-19 10:01:01.050  << 41 0D 00  (50ms)" }
            lines += "12-19 10:02:00.000  >> 0105"; lines += "12-19 10:02:02.000  << (시간 초과) "
            repeat(500) { lines += "12-19 10:03:00.000  >> 010D"; lines += "12-19 10:03:00.040  << 41 0D 00  (40ms)" }
            val st = L.stats(lines)
            val sum = L.summarize(lines, "테스트 기기", listOf("crash-1.txt" to "IllegalStateException"), "지금")
            check("현장 기록 요약: 명령 통계", st.first { it.command == "010D" }.count == 2500 && st.first { it.command == "010C" }.maxMs == 30L && st.first { it.command == "0105" }.bad == 1)
            check("현장 기록 요약: 오류 앞뒤만 남기고 줄임", sum.contains("시간 초과") && sum.contains("== [화면]") && sum.contains("줄 건너뜀") && sum.contains("IllegalStateException") && sum.lines().size < 700)
        }
        run {
            val cat = dev.semanti.scan.core.vehicle.Catalog
            val g = cat.generationFor(dev.semanti.scan.core.vehicle.Brand.KIA, "K5", 2021)
            check("정밀 차종: 연식으로 세대 고르기", g?.code == "DL3" && cat.generationFor(dev.semanti.scan.core.vehicle.Brand.HYUNDAI, "쏘나타", 2016)?.code == "LF")
            check("정밀 차종: 기타 빼고 모든 제조사에 차종", dev.semanti.scan.core.vehicle.Brand.entries.filter { it != dev.semanti.scan.core.vehicle.Brand.OTHER }.all { cat.models(it).isNotEmpty() }, dev.semanti.scan.core.vehicle.Brand.entries.filter { cat.models(it).isEmpty() })
            check("정밀 차종: 세대마다 엔진·연식 정상", cat.ALL.size > 300 && cat.ALL.all { it.engines.isNotEmpty() && it.from >= 1990 && (it.to == null || it.to >= it.from) })
            check("정밀 차종: 고르는 목록 맨 앞에 정밀 목록의 차종", cat.ALL.groupBy { it.brand }.all { (b, l) -> val n = l.map { it.model }.distinct(); dev.semanti.scan.core.vehicle.Models.BY_BRAND[b]?.take(n.size) == n })
            check("정밀 차종: 같은 차종 세대 이름 겹침 없음", cat.ALL.groupBy { Triple(it.brand, it.model, it.code) }.all { it.value.size == 1 }, cat.ALL.groupBy { Triple(it.brand, it.model, it.code) }.filter { it.value.size > 1 }.keys)
            check("정밀 차종: 수입차 연식으로 세대", cat.generationFor(dev.semanti.scan.core.vehicle.Brand.BMW, "5시리즈", 2020)?.code == "G30" && cat.generationFor(dev.semanti.scan.core.vehicle.Brand.MERCEDES, "E클래스", 2024)?.code == "W214")
            check("정밀 차종: 연료·배기량으로 엔진", dev.semanti.scan.core.vehicle.VinResolve.pickEngine(g!!, "LPG", 2.0)?.code?.contains("L2.0") == true)
            val info = dev.semanti.scan.core.vehicle.Vin.decode("KNAGT41AXM5123456")
            check("VIN 규칙: 제조사·국가·공장", info.maker.startsWith("기아") && info.country == "한국" && info.plant == "화성" && info.valid && info.modelYear == 2021)
            check("VIN 규칙: 잘못된 VIN", !dev.semanti.scan.core.vehicle.Vin.decode("KNAGT41AXM51234O6").valid && !dev.semanti.scan.core.vehicle.Vin.decode("KNA123").valid)
            check("VIN 검사 숫자(북미)", dev.semanti.scan.core.vehicle.Vin.checkDigitOk("1M8GDM9AXKP042788"))
            val nh = mapOf("Model" to "Optima", "ModelYear" to "2017", "DisplacementL" to "2.4", "EngineCylinders" to "4", "FuelTypePrimary" to "Gasoline")
            val gu = dev.semanti.scan.core.vehicle.VinResolve.fromNhtsa(dev.semanti.scan.core.vehicle.Vin.decode("5XXGT4L35HG123456"), nh)
            check("NHTSA 해석 → 국내 차종·세대·엔진", gu?.model == "K5" && gu.generation == "JF" && gu.engineLabel.contains("세타II 2.4") && gu.fuel == "가솔린")
            val rec = dev.semanti.scan.core.vehicle.VehicleRecord("a", vin = "KNAGT41AXM5123456", brand = dev.semanti.scan.core.vehicle.Brand.KIA, model = "K5", generation = "DL3", fuel = "LPG", displacementL = 2.0, cylinders = 4, engineLabel = "LPG 2.0")
            val book = dev.semanti.scan.core.vehicle.VinBook.learn(emptyList(), rec)
            val again = dev.semanti.scan.core.vehicle.VinResolve.resolve("KNAGT41AXN5999999", book, null)
            check("배운 차대번호로 같은 앞자리 차 채우기", again.model == "K5" && again.generation == "DL3" && again.fuel == "LPG" && again.source.contains("배운") && again.year == 2022)
            check("배운 차대번호 저장·읽기", dev.semanti.scan.core.vehicle.VinBook.parse(dev.semanti.scan.core.vehicle.VinBook.dump(book)).single().engineLabel == "LPG 2.0")
            val un = dev.semanti.scan.core.vehicle.VinResolve.resolve("KNAGT41AXM5123456", emptyList(), { _ -> error("오프라인") })
            check("인터넷 없을 때 VIN 규칙만", un.model.isBlank() && un.year == 2021 && un.source.contains("VIN 규칙"))
        }
        run {
            val U = dev.semanti.scan.core.update.UpdateInfo
            val u = U.parse("""{"build":57,"sha":"3c4be2197c379cf6","built":"2026-12-20T00:51:10Z","size":76681831,"sha256":"ABCD","apk":"semanti-scan.apk","notes":["새 기능","",  "고침"]}""")
            check("업데이트 정보 읽기", u != null && u.build == 57 && u.short == "3c4be21" && u.sha256 == "abcd" && u.notes == listOf("새 기능", "고침"))
            check("업데이트: 빌드 번호 비교", u!!.newerThan(56, "x") && !u.newerThan(57, "3c4be21") && !u.newerThan(60, "y"))
            check("업데이트: 로컬 빌드는 커밋으로", u.newerThan(0, "aaaaaaa") && !u.newerThan(0, "3c4be21"))
            check("업데이트: 이상한 파일 이름·빈 정보 거부", U.parse("""{"build":5,"sha":"a","apk":"../x.apk"}""") == null && U.parse("{}") == null && U.parse("<html>") == null)
        }
        run {
            val S = dev.semanti.scan.core.nvh.OrderTracking.Sample::class
            fun tr(vararg p: Pair<Int, Int>) = p.map { dev.semanti.scan.core.nvh.OrderTracking.Sample(it.first.toDouble(), it.second.toDouble()) }
            val good = dev.semanti.scan.core.nvh.StartAnalysis.analyze(tr(0 to 0, 1500 to 0, 1700 to 250, 2000 to 260, 2300 to 900, 2600 to 1400, 3200 to 1100, 4000 to 800, 5000 to 760, 6000 to 750, 7000 to 755, 8000 to 752))
            check("시동 분석: 정상 흐름", good["ok"] == true && good["crankRpm"] == 260 && good["peakRpm"] == 1400 && (good["idleRpm"] as Int) in 740..770 && (good["notes"] as List<*>).single().toString().contains("정상"), good)
            val longCrank = dev.semanti.scan.core.nvh.StartAnalysis.analyze(tr(1000 to 220, 1500 to 230, 2000 to 210, 2500 to 240, 3000 to 230, 3600 to 700, 5000 to 900, 6000 to 650, 6500 to 850, 7000 to 640, 7500 to 860, 8000 to 650))
            check("시동 분석: 긴 크랭킹·흔들리는 공회전", (longCrank["notes"] as List<*>).let { n -> n.any { it.toString().contains("크랭킹이") } && n.any { it.toString().contains("흔들려요") } }, longCrank)
            val noStart = dev.semanti.scan.core.nvh.StartAnalysis.analyze(tr(1000 to 200, 1500 to 210, 2000 to 190, 2500 to 200))
            check("시동 분석: 안 걸림", noStart["ok"] == false && noStart["note"].toString().contains("안 걸렸어요"))
            val g = dev.semanti.scan.core.nvh.GuidePresets.build("start", listOf("세타2 엔진이면 시동 직후 엔진 아래쪽 소리도 들어 보세요"))
            check("안내 녹음: 시동 기본 안내·신호", g.cues.first().text.contains("시동") && g.vibration && g.steps.size == 5 && g.seconds in 2.0..10.0)
            check("안내 녹음: 모르는 상황·주행은 동승자", dev.semanti.scan.core.nvh.GuidePresets.build("what").situation == "custom" && dev.semanti.scan.core.nvh.GuidePresets.build("drive").needsHelper)
            if (S.simpleName == null) error("")
        }
        run {
            val K = dev.semanti.scan.core.obd.DtcKo
            check("고장코드 번역: 통신 끊김", K.translate("Lost Communication With ECM/PCM A") == "ECM/PCM A 통신 끊김", K.translate("Lost Communication With ECM/PCM A"))
            check("고장코드 번역: 센서 회로", K.translate("Mass or Volume Air Flow Sensor A Circuit Range/Performance") == "공기 유량(MAF) 센서 A 회로 범위·성능 이상")
            check("고장코드 설명: OBDex 코드는 한국어", dev.semanti.scan.core.obd.DtcText.describe("P2539").contains("저압") && dev.semanti.scan.core.obd.DtcText.source("P2539").contains("번역"))
            val total = listOf("P0000").size
            dev.semanti.scan.core.obd.DtcText.notes = { c -> if (c == "P1326") "노크 센서 감지 시스템(KSDS) 작동" else null }
            check("고장코드 설명: 이 기기 메모가 먼저", dev.semanti.scan.core.obd.DtcText.describe("P1326").startsWith("노크") && dev.semanti.scan.core.obd.DtcText.source("P1326").contains("저장"))
            dev.semanti.scan.core.obd.DtcText.notes = null
            check("고장코드 설명: 자료 없는 제조사 코드는 구조로", dev.semanti.scan.core.obd.DtcText.describe("P1FFE").contains("제조사") && total == 1)
            dev.semanti.scan.core.obd.DtcText.brand = { dev.semanti.scan.core.vehicle.Brand.KIA }
            check("제조사 코드: 기아 자료", dev.semanti.scan.core.obd.DtcText.describe("P1693") == "MIL 회로 고장" && dev.semanti.scan.core.obd.DtcText.source("P1693").contains("제조사"), dev.semanti.scan.core.obd.DtcText.describe("P1693"))
            dev.semanti.scan.core.obd.DtcText.brand = { dev.semanti.scan.core.vehicle.Brand.HYUNDAI }
            check("제조사 코드: 현대는 기아 자료를 참고로", dev.semanti.scan.core.obd.DtcText.describe("P1693").startsWith("참고: ") && dev.semanti.scan.core.obd.DtcText.source("P1693").contains("다를 수"))
            dev.semanti.scan.core.obd.DtcText.brand = { dev.semanti.scan.core.vehicle.Brand.FORD }; val fordU = dev.semanti.scan.core.obd.DtcText.describe("U1100")
            dev.semanti.scan.core.obd.DtcText.brand = { dev.semanti.scan.core.vehicle.Brand.OTHER }
            check("제조사 코드: 포드 통신망(SCP) 뜻은 포드에만", fordU.contains("SCP") && dev.semanti.scan.core.obd.DtcText.describe("U1100") == "통신 제조사 전용 코드(제조사 자료로 확인)", fordU + " / " + dev.semanti.scan.core.obd.DtcText.describe("U1100"))
            dev.semanti.scan.core.obd.DtcText.brand = null
            check("제조사 코드 DB 크기", dev.semanti.scan.core.data.MakerDtc.size > 9000, dev.semanti.scan.core.data.MakerDtc.size)
            check("센서 이름 번역", K.translate("Emission relevant misfires total, cylinder 1") == "배출가스 관련 실화 횟수 합계, 실린더 1" && K.translate("Automatic transmission fluid temperature") == "자동변속기 오일 온도", K.translate("Emission relevant misfires total, cylinder 1"))
            val O = dev.semanti.scan.core.vehicle.ObdbMap
            fun rec(b: dev.semanti.scan.core.vehicle.Brand, m: String, f: String = "가솔린", g: String = "") = dev.semanti.scan.core.vehicle.VehicleRecord("x", brand = b, model = m, fuel = f, generation = g)
            check("확장 센서 정의 찾기", O.repoFor(rec(dev.semanti.scan.core.vehicle.Brand.KIA, "K5", g = "DL3")) == "Kia-K5" && O.repoFor(rec(dev.semanti.scan.core.vehicle.Brand.KIA, "K5", g = "JF")) == "Kia-Optima" &&
                O.repoFor(rec(dev.semanti.scan.core.vehicle.Brand.HYUNDAI, "코나", "전기")) == "Hyundai-Kona-Electric" && O.repoFor(rec(dev.semanti.scan.core.vehicle.Brand.KGM, "토레스")) == null)
            check("확장 센서: 형제 차종 빌려 쓰기", O.candidates(rec(dev.semanti.scan.core.vehicle.Brand.KIA, "레이")).let { it.firstOrNull()?.repo == "Kia-Picanto" && !it.first().exact && it.first().why.isNotBlank() } &&
                O.candidates(rec(dev.semanti.scan.core.vehicle.Brand.KIA, "레이", "전기")).let { l -> l.none { it.exact } && l.none { it.repo == "Kia-Picanto" } } && O.candidates(rec(dev.semanti.scan.core.vehicle.Brand.KIA, "K5", g = "DL3")).first().exact &&
                O.candidates(rec(dev.semanti.scan.core.vehicle.Brand.KIA, "스포티지", "하이브리드")).first().repo == "Kia-Sportage-HEV" &&
                O.candidates(rec(dev.semanti.scan.core.vehicle.Brand.RENAULT_KOREA, "XM3 · 아르카나")).first().repo == "Renault-Captur", O.candidates(rec(dev.semanti.scan.core.vehicle.Brand.KIA, "스포티지", "하이브리드")))
            val cat2 = dev.semanti.scan.core.vehicle.Catalog; fun home(b: dev.semanti.scan.core.vehicle.Brand) = cat2.ALL.filter { it.brand == b }.map { it.model }.distinct()   // 국내에 나온 차만
            check("확장 센서: 국산 차종 절반 이상 연결", listOf(dev.semanti.scan.core.vehicle.Brand.HYUNDAI, dev.semanti.scan.core.vehicle.Brand.KIA, dev.semanti.scan.core.vehicle.Brand.GENESIS).flatMap { b -> home(b).map { rec(b, it) } }.let { l -> l.count { O.repoFor(it) != null } * 2 >= l.size }, listOf(dev.semanti.scan.core.vehicle.Brand.HYUNDAI, dev.semanti.scan.core.vehicle.Brand.KIA).flatMap { b -> home(b).filter { O.repoFor(rec(b, it)) == null } })
        }
        run {
            val V = dev.semanti.scan.core.vehicle.VehicleRecord::class
            val F = dev.semanti.scan.core.vehicle.Fit
            val ev = dev.semanti.scan.core.vehicle.VehicleRecord("e", brand = dev.semanti.scan.core.vehicle.Brand.HYUNDAI, model = "아이오닉 5", fuel = "전기")
            val mt = dev.semanti.scan.core.vehicle.VehicleRecord("m", brand = dev.semanti.scan.core.vehicle.Brand.HYUNDAI, model = "아반떼", fuel = "가솔린", transmission = "수동")
            check("차 맞춤: 전기차 엔진·변속기 없음, BMS 있을 수", F.system(0x7E0, "엔진 ECM", ev).level == dev.semanti.scan.core.vehicle.Fit.Level.NO && F.system(0x7E1, "변속기 TCM", ev).level == dev.semanti.scan.core.vehicle.Fit.Level.NO && F.system(0x7E4, "배터리 BMS", ev).level != dev.semanti.scan.core.vehicle.Fit.Level.NO)
            check("차 맞춤: 수동차 TCU 없음, 내연기관 BMS 없음", F.system(0x7E1, "변속기 TCM", mt).level == dev.semanti.scan.core.vehicle.Fit.Level.NO && F.system(0x7E4, "배터리 BMS", mt).level == dev.semanti.scan.core.vehicle.Fit.Level.NO && F.system(0x7E0, "엔진 ECM", mt).level != dev.semanti.scan.core.vehicle.Fit.Level.NO)
            val seen = mt.copy(ecus = listOf("7E1"), ecusCheckedAt = 1)
            check("차 맞춤: 지난 스캔에서 응답하면 있음", F.system(0x7E1, "변속기 TCM", seen).level == dev.semanti.scan.core.vehicle.Fit.Level.YES)
            check("차 맞춤: 도구", F.tool("obd", ev).level == dev.semanti.scan.core.vehicle.Fit.Level.MAYBE && F.tool("obd", mt).level == dev.semanti.scan.core.vehicle.Fit.Level.YES && F.tool("truck", mt).level == dev.semanti.scan.core.vehicle.Fit.Level.NO)
            check("차 맞춤: 스캔에서 뺄 제어기", F.skipOnScan(dev.semanti.scan.core.obd.FullScan.candidates(dev.semanti.scan.core.vehicle.Brand.HYUNDAI), ev).let { 0x7E0 in it && 0x7E1 in it && 0x7E4 !in it })
            check("차 기록: 변속기·응답 제어기 저장", dev.semanti.scan.core.vehicle.VehicleRecord.fromMap(seen.toMap()).let { it.transmission == "수동" && it.ecus == listOf("7E1") } && V.simpleName != null)
        }
        check("단위 변경", kotlin.math.abs(dev.semanti.scan.core.obd.Units.convert(100.0, "°C", "°F") - 212.0) < 1e-9 && kotlin.math.abs(dev.semanti.scan.core.obd.Units.convert(101.3, "kPa", "psi") - 14.69) < 0.01
            && kotlin.math.abs(dev.semanti.scan.core.obd.Units.convert(32.0, "psi", "kPa") - 220.6) < 0.1
            && kotlin.math.abs(dev.semanti.scan.core.obd.Units.convert(212.0, "°F", "°C") - 100.0) < 1e-9
            && kotlin.math.abs(dev.semanti.scan.core.obd.Units.convert(10.0, "kgf·m", "Nm") - 98.0665) < 1e-6
            && dev.semanti.scan.core.obd.Units.options("psi").first() == "kPa")
        val wg = dev.semanti.scan.core.obd.Wiggle.events(listOf(0L to 1.0, 100L to 1.1, 200L to 4.9, 300L to 5.2, 400L to 1.0, 500L to 0.1, 600L to 1.0), dev.semanti.scan.core.obd.Wiggle.Limit(0.5, 4.5))
        check("위글 테스트: 벗어난 구간 2개", wg.size == 2 && wg[0].peak == 5.2 && !wg[0].below && wg[1].below && wg[1].peak == 0.1, wg)
        val tr = dev.semanti.scan.core.util.ShopCalc.tire("225/45R17")
        check("타이어 1회전 거리(225/45R17 ≈ 1.993m)", kotlin.math.abs(tr.circumferenceM - 1.9927) < 0.001, tr)
        check("옴의 법칙·병렬 저항", dev.semanti.scan.core.util.ShopCalc.ohm(12.0, null, 4.0)["A"] == 3.0 && kotlin.math.abs(dev.semanti.scan.core.util.ShopCalc.parallel(listOf(100.0, 100.0)) - 50.0) < 1e-9)
        check("약어 사전", dev.semanti.scan.core.obd.Abbrev.search("ckp").first().ko.contains("크랭크") && dev.semanti.scan.core.obd.Abbrev.search("요소수").any { it.abbr == "SCR" })
        val vr1 = dev.semanti.scan.core.vehicle.VehicleRecord("a", vin = "KNAGT41AXM5123456", brand = dev.semanti.scan.core.vehicle.Brand.KIA, year = 2021, updatedAt = 1)
        val vr2 = dev.semanti.scan.core.vehicle.VehicleRecord("b", plate = "12가3456", vin = "KNAGT41AXM5123456", model = "K5", updatedAt = 2)
        val vrs = dev.semanti.scan.core.vehicle.VehicleRecord.upsert(listOf(vr1), vr2)
        check("차량 기록: 같은 VIN 이면 합치기", vrs.size == 1 && vrs[0].let { it.id == "a" && it.model == "K5" && it.plate == "12가3456" && it.brand == dev.semanti.scan.core.vehicle.Brand.KIA && it.year == 2021 }, vrs)

        val one = FullScan(elm).scanOne("7D1", "ABS · ESC")
        check("시스템 고르기 목록: 주소 겹침 없음", FullScan.candidates(null).let { c -> c.map { it.first }.distinct().size == c.size } && FullScan.candidates(dev.semanti.scan.core.vehicle.Brand.KIA).any { it.second.contains("ECM") })
        val sel = FullScan(elm).run("KNAGT41AXM5123456", only = setOf(0x7D1))
        check("제어기 골라서 스캔(ABS만)", sel.systems.isNotEmpty() && sel.systems.all { it.tx == "7D1" } && sel.obdDtcs.isEmpty(), sel.systems.map { it.tx })
        check("시스템 하나만 재검색", one.protocol == "UDS" && one.state != dev.semanti.scan.core.obd.SystemResult.State.ERROR && one.dtcs.all { it.state() in setOf("현재", "과거", "대기", "기록") }, one)
        check("DTC 상태(현재·과거·대기)", Dtc("P0301", status = 0x09, kind = Dtc.Kind.UDS).state() == "현재" && Dtc("P0301", status = 0x08, kind = Dtc.Kind.UDS).state() == "과거" && Dtc("P0301", kind = Dtc.Kind.PENDING).state() == "대기")

        // 2026-12-21 현장 기록(현대 KMF 상용차·스타리아, v1.5 클론)에서 나온 문제들을 가상 어댑터로 다시 만들어 확인해요
        println("== 현장 기록 재현: 전체 스캔 뒤 센서데이터 (인자 없는 ATCRA 가 ? 인 클론)")
        val livePids = listOf(Pids.find("rpm")!!, Pids.find("coolant")!!, Pids.find("stft1")!!, Pids.find("ltft1")!!, Pids.find("map")!!, Pids.find("ecu_voltage")!!)
        val fieldClone = FakeElm327.Quirks(noCraReset = true, noAr = true, maskOk = true)
        run {
            val e = ElmConnection(FakeElm327(quirks = fieldClone))
            val r = AdapterCalibrator(e).run("현장 클론")
            check("맞춤: 되는 방법(마스크)을 찾아 적어 둠", r.profile.rxReset == "MASK" && r.vin != null, r.profile)
            FullScan(e).run(r.vin)
            val v = ObdService(e).readPids(livePids)
            check("맞춤한 어댑터: 스캔 뒤에도 센서데이터가 옴", v.any { it.def.key == "rpm" } && v.size >= 5, v.map { it.def.key })
            e.monitor(0.05)
            check("버스 엿보기 뒤에도 센서데이터가 옴", ObdService(e).readPids(livePids).any { it.def.key == "rpm" })
        }
        run {
            // 고치기 전에 저장된 맞춤값(푸는 방법 칸이 없음)으로 바로 연결한 경우 = 현장 태블릿 그대로
            val e = ElmConnection(FakeElm327(quirks = fieldClone))
            var saved: dev.semanti.scan.core.elm.AdapterProfile? = null
            e.profile = dev.semanti.scan.core.elm.AdapterProfile(version = "ELM327 v1.5", cloneSuspected = true, supportsMask = true, obdTimeoutMs = 110)
            e.onProfileChanged = { saved = it }
            e.initialize()
            FullScan(e).run(null, brandHint = Brand.KIA)
            val v = ObdService(e).readPids(livePids)
            check("저장된 옛 맞춤값: 스캔 뒤에도 센서데이터가 옴", v.any { it.def.key == "rpm" }, e.log.tail(12))
            check("여러 PID 한 번에 묻기를 잘못 끄지 않음", e.multiPidOk == true, e.multiPidOk)
            check("찾은 방법을 맞춤값에 저장", saved?.rxReset == "MASK", saved)
        }
        run {
            // ATAR 에 OK 라고 하지만 실제로는 안 풀리는 어댑터: 응답이 없으면 0100 으로 방법을 하나씩 시험해 고쳐요
            val e = ElmConnection(FakeElm327(quirks = FakeElm327.Quirks(noCraReset = true, arDoesNothing = true, maskOk = true)))
            e.profile = dev.semanti.scan.core.elm.AdapterProfile(obdTimeoutMs = 110)
            e.initialize()
            FullScan(e).run(null, brandHint = Brand.KIA)
            val v = ObdService(e).readPids(livePids)
            check("말만 OK 인 ATAR: 스스로 다른 방법으로 고침", v.any { it.def.key == "rpm" } && e.profile.rxReset == "MASK" && e.rxResetVerified, e.profile.rxReset)
        }
        run {
            // 풀기 명령이 하나도 없는 어댑터: 엔진 응답 주소로 다시 거는 걸로라도 값이 와야 해요
            val e = ElmConnection(FakeElm327(quirks = FakeElm327.Quirks(noCraReset = true, noAr = true, maskOk = false)))
            val r = AdapterCalibrator(e).run("풀기 없음")
            FullScan(e).run(r.vin)
            check("풀기 명령이 없는 어댑터: 엔진 값은 옴", r.profile.rxReset == "PIN" && ObdService(e).readPids(livePids).any { it.def.key == "rpm" }, r.profile.rxReset)
        }

        println("== 현장 기록 재현: 고장코드 읽기 실패 (긴 응답 · 처리 중)")
        run {
            val e = ElmConnection(FakeElm327(quirks = FakeElm327.Quirks(manyDtcsOn = "7E0", bufferFrames = 51)))
            AdapterCalibrator(e).run("긴 응답")
            val (p, list) = UdsService(e).readDtcs("7E0")
            check("긴 목록(BUFFER FULL): 현재·임시·확정만 다시 읽음", p == UdsService.PROTO_ACTIVE_ONLY && list.map { it.code } == listOf("P0301"), "$p ${list.map { it.code }}")
            val (p2, list2) = UdsService(e).readDtcs("7E0", 0x50)
            check("더 좁힐 수 없으면 받은 데까지만", p2 == UdsService.PROTO_CUT && list2.size in 60..107, "$p2 ${list2.size}")
            val sys = FullScan(e).run(null, brandHint = Brand.KIA).systems.first { it.tx == "7E0" }
            check("전체 스캔: 읽기 실패가 아니라 고장으로 나옴", sys.state == dev.semanti.scan.core.obd.SystemResult.State.FAULT, sys)
        }
        run {
            val f = FakeElm327(quirks = FakeElm327.Quirks(pendingOn = "7E0"))
            val e = ElmConnection(f); AdapterCalibrator(e).run("처리 중")
            val u = UdsService(e)
            val (p, list) = u.readDtcs("7E0")
            check("'처리 중'(78) 뒤의 진짜 응답을 받음", p == "UDS" && list.map { it.code } == listOf("P0300", "P0171"), "$p ${list.map { it.code }}")
            val n0 = e.log.tail(400).count { it == ">> 1902FF" }
            val again = u.readDtcs("7E0").second
            check("같은 ECU 는 다음부터 한 번에", again.size == 2 && e.log.tail(400).count { it == ">> 1902FF" } - n0 == 1)
            val cl = u.clearDtcs("7E0")
            check("지우기는 '처리 중'에도 다시 보내지 않고 기다림", cl.positive && f.clearRequests == 1, "${cl.toMap()} ${f.clearRequests}")
            check("기다린 뒤 일반 요청은 평소대로", ObdService(e).readPids(livePids).isNotEmpty())
        }

        println("== 현장 기록 재현: 골라 둔 브랜드와 VIN 이 다를 때")
        check("KMF(현대 상용)는 현대", Vin.decode("KMFZBX7KCNU000000").brand == Brand.HYUNDAI)
        check("기아로 골라 둔 채 현대 KMF 차 → VIN 을 따름", Vin.contradicts("KMFZBX7KCNU000000", Brand.KIA))
        check("현대로 골라 둔 채 기아 KNA 차 → VIN 을 따름", Vin.contradicts("KNAGT41AXM5123456", Brand.HYUNDAI))
        check("제네시스는 현대 앞자리(KMH)여도 고른 걸 존중", !Vin.contradicts("KMHGN41DXKU000000", Brand.GENESIS))
        check("현대·기아가 같이 쓰는 5XY 는 고른 걸 존중", !Vin.contradicts("5XYZU3LB0DG000000", Brand.HYUNDAI) && !Vin.contradicts("KMFZBX7KCNU000000", Brand.OTHER))

        println("== 엔진 종류별 센서 진단 (디젤·LPG·하이브리드·전기)")
        run {
            fun items(l: List<SensorDiagnosis.Finding>) = l.map { it.item }
            fun rep(n: Int, v: Double) = List(n) { v }
            check("연료 이름·PID 51 → 엔진 종류", EngineKind.ofFuel("디젤") == EngineKind.DIESEL && EngineKind.ofFuel("수소") == EngineKind.EV && EngineKind.ofFuel("") == null &&
                EngineKind.ofObdFuelType(4) == EngineKind.DIESEL && EngineKind.ofObdFuelType(5) == EngineKind.LPG && EngineKind.ofObdFuelType(17) == EngineKind.HYBRID && EngineKind.ofObdFuelType(8) == EngineKind.EV && EngineKind.ofObdFuelType(0) == null)
            check("엔진 ECU 가 디젤이라 하면 기록(가솔린)보다 우선", EngineGuess.of("가솔린", null, true).kind == EngineKind.DIESEL && EngineGuess.of("디젤", null, false).kind == EngineKind.GASOLINE)
            check("기록이 없으면 OBD 로, 그것도 없으면 모름", EngineGuess.of(null, 5, false).kind == EngineKind.LPG && EngineGuess.of("", null, false).kind == EngineKind.GASOLINE && EngineGuess.of(null).kind == EngineKind.UNKNOWN && EngineGuess.of("하이브리드", null, false).kind == EngineKind.HYBRID)

            // 가상 디젤 차(연료 보정·점화 시기·O2 없음, 공회전 흡기 압력 100 kPa, 레일 30 MPa)를 끝까지 돌려 봐요
            EngineKind.recordFuel = { null }
            val e = ElmConnection(FakeElm327(quirks = FakeElm327.Quirks(diesel = true))); AdapterCalibrator(e).run("디젤")
            val o = ObdService(e)
            val guess = o.engineGuess()
            check("디젤 차: OBD 로 디젤임을 알아냄", guess.kind == EngineKind.DIESEL && e.compressionIgnition == true, guess)
            val sup = o.supportedPids(1).values.flatten().toSet()
            val idle = Pids.preset("공회전 점검", guess.kind, sup)
            check("디젤 차: 기본 묶음에 없는 항목이 안 들어감", "stft1" !in idle && "frp" in idle && idle.size >= 4 && idle.all { Pids.find(it)!!.pid in sup }, idle)
            check("가솔린 차: 기본 묶음 그대로", Pids.preset("공회전 점검", EngineKind.GASOLINE, null) == Pids.PRESETS.getValue("공회전 점검"))
            val defs = SensorDiagnosis.keysFor(guess.kind).mapNotNull { Pids.find(it) }.filter { it.pid in sup }
            val ser = HashMap<String, MutableList<Double>>()
            repeat(12) { o.readPids(defs).filter { it.ecu == "7E8" }.forEach { ser.getOrPut(it.def.key) { mutableListOf() }.add(it.value) } }
            val dz = SensorDiagnosis.analyze(ser, 10.0, 2.5, guess)
            check("디젤 차: 가솔린 항목(연료 보정·점화·진공 약함)으로 판정하지 않음", items(dz).none { it.startsWith("연료 보정") || it == "점화 시기" || it == "앞 산소센서" } && dz.none { it.detail.contains("진공이 약해요") }, items(dz))
            check("디젤 차: 레일 압력·흡기 압력·공기량 정상", listOf("연료 레일 압력", "공회전 흡기 압력", "공기 유량(MAF)", "공회전 안정").all { n -> dz.any { it.item == n && it.level == SensorDiagnosis.Level.OK } }, dz.map { it.item + ":" + it.level })
            check("진단 결과 맨 위에 어떤 기준으로 봤는지", dz.first().item == "진단 기준" && dz.first().detail.contains("디젤"), dz.first())
            val old = SensorDiagnosis.analyze(ser, 10.0, 2.5, EngineGuess(EngineKind.GASOLINE, "x"))
            check("(같은 값을 가솔린 기준으로 보면 '진공이 약해요'가 나옴 — 고치기 전 동작)", old.any { it.detail.contains("진공이 약해요") })
            check("종류를 몰라도 값 모양이 디젤이면 디젤 기준", SensorDiagnosis.analyze(ser, 10.0, 2.5).let { r -> r.first().detail.contains("디젤") && r.none { it.detail.contains("진공이 약해요") } })
            check("실시간 기준값도 디젤 기준(흡기 압력 100 은 정상, 20~45 아님)", dev.semanti.scan.core.obd.RefRanges.current["map"]?.let { dev.semanti.scan.core.obd.RefRanges.status(100.0, it) } == 0 && dev.semanti.scan.core.obd.RefRanges.current["stft1"] == null)

            val low = ElmConnection(FakeElm327(quirks = FakeElm327.Quirks(diesel = true, railMpa = 15))); low.profile = dev.semanti.scan.core.elm.AdapterProfile(obdTimeoutMs = 110); low.initialize()
            val lo = ObdService(low); val ser2 = HashMap<String, MutableList<Double>>()
            repeat(8) { lo.readPids(defs).filter { it.ecu == "7E8" }.forEach { ser2.getOrPut(it.def.key) { mutableListOf() }.add(it.value) } }
            check("디젤 차: 공회전 레일 압력 낮음 → 이상", SensorDiagnosis.analyze(ser2, 8.0, 2.5, lo.engineGuess()).any { it.item == "연료 레일 압력" && it.level == SensorDiagnosis.Level.BAD })
            val tool = DiagnosticTools.build(object : VehicleHost { override val elm = e; override val signalSet: SignalSet? = null
                override fun connect() = mapOf("ok" to true); override fun status() = mapOf("ok" to true) }, ApprovalGate { _, _, _, _ -> true }).call("sensor_diagnose", mapOf("seconds" to 5))
            check("AI 도구도 디젤 기준으로 판정", !tool.isError && tool.text.contains("연료 레일 압력") && !tool.text.contains("연료 보정 B1"), tool.text.take(200))

            // 하이브리드: READY 인데 엔진이 꺼져 있는 구간
            val hv = SensorDiagnosis.analyze(mapOf("rpm" to rep(10, 0.0), "speed" to rep(10, 0.0), "ecu_voltage" to rep(10, 14.1), "coolant" to rep(10, 62.0)), 10.0, 1.6, EngineGuess(EngineKind.HYBRID, "차량 기록: 하이브리드"))
            check("하이브리드: 엔진 꺼진 구간을 '시동 꺼짐'으로 보지 않음", hv.any { it.item == "보조배터리 전압" && it.level == SensorDiagnosis.Level.OK } && hv.none { it.level == SensorDiagnosis.Level.BAD || it.level == SensorDiagnosis.Level.WARN } && hv.any { it.detail.contains("엔진이 꺼져") }, hv.map { it.item + ":" + it.level })
            val hvOn = SensorDiagnosis.analyze(mapOf("rpm" to rep(10, 1250.0), "speed" to rep(10, 0.0), "ecu_voltage" to rep(10, 14.1), "coolant" to rep(10, 88.0), "stft1" to rep(10, 2.0), "ltft1" to rep(10, 14.0), "map" to rep(10, 70.0)), 10.0, 1.6, EngineGuess(EngineKind.HYBRID, "x"))
            check("하이브리드: 엔진이 돌면 연료 보정은 보고, 충전 중 흡기 압력은 '진공 약함'으로 안 봄", hvOn.any { it.item == "연료 보정 B1" && it.level == SensorDiagnosis.Level.WARN } && hvOn.none { it.item == "공회전 흡기 압력" }, hvOn.map { it.item + ":" + it.level })
            val evr = SensorDiagnosis.analyze(mapOf("ecu_voltage" to rep(10, 14.3), "speed" to rep(10, 0.0)), 10.0, null, EngineGuess(EngineKind.EV, "차량 기록: 전기"))
            check("전기차: 12V 만 보고 나머지는 안내", evr.any { it.item == "보조배터리 전압" && it.level == SensorDiagnosis.Level.OK } && evr.none { it.item == "엔진 상태" } && evr.any { it.detail.contains("확장 센서") }, evr.map { it.item })
            val ams = SensorDiagnosis.analyze(mapOf("rpm" to rep(10, 700.0), "speed" to rep(10, 0.0), "ecu_voltage" to rep(10, 12.7)), 10.0, null, EngineGuess(EngineKind.GASOLINE, "x"))
            check("발전 제어 차: 시동 중 12.7V 는 바로 '이상'이 아니라 '주의'", ams.any { it.item == "충전 전압" && it.level == SensorDiagnosis.Level.WARN })
            val lpg = SensorDiagnosis.analyze(mapOf("rpm" to rep(10, 720.0), "speed" to rep(10, 0.0), "throttle" to rep(10, 12.0), "coolant" to rep(10, 90.0), "stft1" to rep(10, 1.0), "ltft1" to rep(10, 3.0), "map" to rep(10, 33.0), "ecu_voltage" to rep(10, 14.0)), 10.0, 3.5, EngineGuess(EngineKind.LPG, "차량 기록: LPG"))
            check("LPG: 가솔린과 같은 규칙으로 정상 판정", lpg.first().detail.contains("LPG") && lpg.any { it.item == "연료 보정 B1" && it.level == SensorDiagnosis.Level.OK } && lpg.any { it.item == "공회전 흡기 압력" && it.level == SensorDiagnosis.Level.OK })
            EngineKind.current = EngineKind.UNKNOWN
        }

        println("== 현장 차(클론 어댑터 + 디젤)로 기능 전체 돌려 보기")
        run {
            EngineKind.recordFuel = { null }
            val e = ElmConnection(FakeElm327(quirks = FakeElm327.Quirks.FIELD)); AdapterCalibrator(e).run("현장")
            val host = object : VehicleHost { override val elm = e; override val signalSet: SignalSet? = null
                override fun connect() = mapOf("ok" to true); override fun status() = mapOf("ok" to true); override val displacementL: Double? = 2.2 }
            val tools = DiagnosticTools.build(host, ApprovalGate { _, _, _, _ -> false })
            val scan = FullScan(e).run(null, brandHint = Brand.HYUNDAI)
            fun st(tx: String) = scan.systems.first { it.tx == tx }
            check("엔진: '처리 중' + 긴 응답 + 찌꺼기 프레임을 넘어 고장코드를 읽음", st("7E0").state == dev.semanti.scan.core.obd.SystemResult.State.FAULT && st("7E0").dtcs.map { it.code } == listOf("P0301"), st("7E0"))
            check("ABS(KWP2000): 18 02 가 안 되면 18 00 으로 읽음", st("7D1").protocol == "KWP2000" && st("7D1").dtcs.map { it.code } == listOf("C1611") && st("7D1").state == dev.semanti.scan.core.obd.SystemResult.State.FAULT, st("7D1"))
            check("KWP 상태 '지금 있음'(60·E0)을 현재 고장으로 봄", UdsService.kwpStatus(0x60) == 0x09 && UdsService.kwpStatus(0xE0) == 0x89 && UdsService.kwpStatus(0x20) == 0x08 && UdsService.kwpStatus(0x00) == 0 &&
                st("7D1").dtcs.first().state() == "현재")
            check("읽기를 거절하는 제어기는 '읽기 실패'로(정상으로 두지 않음)", st("7D2").state == dev.semanti.scan.core.obd.SystemResult.State.ERROR && st("7D2").note?.contains("지원 안 하는 서비스") == true, st("7D2"))
            check("스캔 뒤 센서데이터가 옴", ObdService(e).readPids(Pids.preset("공회전 점검", EngineKind.DIESEL).mapNotNull { Pids.find(it) }).size >= 5)
            val calls = listOf("vehicle_info" to mapOf(), "full_scan" to mapOf(), "obd_read_dtcs" to mapOf(), "obd_readiness" to mapOf(), "obd_vehicle_info" to mapOf(), "obd_supported_pids" to mapOf(),
                "obd_read_pids" to mapOf("preset" to "공회전 점검"), "obd_read_pids" to mapOf("preset" to "연료 보정"), "obd_read_pids" to mapOf<String, Any?>(), "obd_freeze_frame" to mapOf(), "obd_mode06" to mapOf(), "emission_precheck" to mapOf(),
                "sensor_diagnose" to mapOf("seconds" to 5), "data_capture" to mapOf("seconds" to 5), "vehicle_snapshot" to mapOf("seconds" to 5), "ecu_scan" to mapOf(), "ecu_info" to mapOf("ecu" to "7E0"),
                "uds_read_dtcs" to mapOf("ecu" to "7E0"), "uds_read_dtcs" to mapOf("ecu" to "7D1"), "uds_read_did" to mapOf("ecu" to "7E0", "dids" to listOf("F190")), "battery_test" to mapOf("seconds" to 5), "can_monitor" to mapOf("seconds" to 1))
            val bad = calls.mapNotNull { (n, a) -> runCatching { tools.call(n, a) }.fold({ r -> if (r.isError || r.text.trim() in setOf("[]", "{}", "")) "$n: ${r.text.take(80)}" else null }, { "$n: $it" }) }
            check("읽기 전용 도구 22가지가 전부 값을 돌려줌", bad.isEmpty(), bad)
            val fuelTrim = tools.call("obd_read_pids", mapOf("preset" to "연료 보정")).text
            check("AI 도구의 묶음도 디젤 항목으로(레일 압력·공기량)", fuelTrim.contains("frp") && fuelTrim.contains("maf") && !fuelTrim.contains("stft1"), fuelTrim.take(120))
            val scanIds = tools.call("ecu_scan", mapOf()).text
            check("ECU 찾기: 같은 주소를 두 번 묻지 않음", Regex("\"ecu\": \"7E0\"").findAll(scanIds).count() == 1 && dev.semanti.scan.core.uds.EcuHints.forBrand(null).let { h -> h.map { it.tx }.distinct().size == h.size })
            check("스캔·도구를 다 돌린 뒤에도 센서데이터가 옴", ObdService(e).readPids(listOf(Pids.find("rpm")!!)).isNotEmpty())
            EngineKind.current = EngineKind.UNKNOWN
        }

        println("== 고장코드 찾기")
        run {
            val t0 = System.currentTimeMillis(); val s = dev.semanti.scan.core.obd.DtcSearch
            val a = s.find("P030"); check("앞자리로 찾기", a.size >= 10 && a.first().code == "P0300", a.take(3)); println("   색인 ${s.size}개 · ${System.currentTimeMillis() - t0}ms")
            check("말로 찾기", s.find("촉매 효율").any { it.code == "P0420" } && s.find("캠축").isNotEmpty(), s.find("촉매 효율").take(3))
            check("현대·기아 코드는 브랜드를 고르면 나옴", s.find("C1611", Brand.KIA).any { it.code == "C1611" })
        }

        println("== 표준 센서 항목(한 PID 에 여러 값)")
        run {
            fun d(k: String, vararg b: Int) = Pids.find(k)!!.decode(b)
            fun near(a: Double, b: Double) = kotlin.math.abs(a - b) < 0.02
            check("분사 시기·광역 산소센서·토크 계산식", near(d("inj_timing", 0x69, 0x00), 0.0) && near(d("lambda_b1s1", 0x80, 0x00, 0x20, 0x00), 1.0) && near(d("afs_v_b1s1", 0x80, 0x00, 0x20, 0x00), 1.0) && near(d("afs_ma_b1s1", 0x80, 0, 0x80, 0x00), 0.0) && near(d("torque_actual", 125), 0.0))
            check("레일 압력·과급압·DPF 차압 계산식", near(d("rail_cmd", 7, 0x0B, 0xB8, 0x0B, 0x54, 82), 30_000.0) && near(d("rail_act", 7, 0x0B, 0xB8, 0x0B, 0x54, 82), 29_000.0) && near(d("fuel_temp", 7, 0, 0, 0, 0, 82), 42.0) && near(d("boost_act", 3, 0, 0, 0x0C, 0x80), 100.0) && near(d("dpf_dp", 1, 0xFF, 0x9C), -1.0))
            check("없는 센서는 값을 안 만들기", d("egt_3", 3, 9, 0xC4, 8, 0x98, 0, 0, 0, 0).isNaN() && d("boost_cmd", 2, 1, 1, 1, 1).isNaN() && d("nox_1", 1, 0xFF, 0xFF, 0, 0).isNaN() && d("rail_act", 7, 0x0B).isNaN())
            val de = ElmConnection(FakeElm327(quirks = FakeElm327.Quirks(diesel = true))); AdapterCalibrator(de).run("디젤") {}; val o = ObdService(de); val keys = o.liveDefs().map { it.key }
            check("차가 주는 항목만 고르기", listOf("rail_cmd", "rail_act", "boost_act", "egt_1", "egt_2", "dpf_dp", "dpf_regen", "dpf_regen_km").all { it in keys } && listOf("egt_3", "egt_4", "dpf_in_p", "dpf_out_t", "stft1", "lambda_b1s1").none { it in keys }, keys)
            val v = o.readPids(o.liveDefs()).associate { it.def.key to it.value }
            check("표준·긴 항목 섞어 읽기", near(v["egt_2"] ?: 0.0, 180.0) && (v["rail_act"] ?: 0.0) in 29_000.0..31_000.0 && (v["rpm"] ?: 0.0) > 600 && v["odometer"] != null && Pids.find("dpf_regen")!!.label(v["dpf_regen"] ?: 9.0) == "안 함", v.size)
            check("상태 항목은 말로", Pids.find("fuel_sys1")!!.label(2.0) == "폐루프(정상)" && Pids.find("rpm")!!.label(700.0) == null)
            val ce = ElmConnection(FakeElm327(quirks = FakeElm327.Quirks(diesel = true, dpfClogged = true, railMpa = 24))); AdapterCalibrator(ce).run("디젤") {}
            val cf = dev.semanti.scan.core.diag.Collector.collect(ce, null, "기아 쏘렌토 2.2 디젤", 2.2, seconds = 2.0).let { it.copy(codes = listOf(dev.semanti.scan.core.diag.CodeFact("P2463", "P2463", "확정", "7E0", "엔진", "DPF 매연 축적"), dev.semanti.scan.core.diag.CodeFact("P0087", "P0087", "확정", "7E0", "엔진", "레일 압력 낮음"))) }
            val cs = dev.semanti.scan.core.diag.DiagSession(cf); val dv = cs.all().first { x -> x.problem.families.any { it.id == "dpf" } }; val rv = cs.all().first { x -> x.problem.families.any { it.id == "raillowd" } }
            check("디젤 근거: DPF 차압·재생 간격·레일 목표", dv.evidence.any { "DPF 차압" in it.text } && dv.evidence.any { "km 마다 재생" in it.text } && rv.evidence.any { "목표에 못 미쳐요" in it.text }, dv.evidence.map { it.text } + rv.evidence.map { it.text })
            check("디젤 시험: DPF 차압 재기 권하기", dv.tests.any { it.test.id == "dpf_2500" }, dv.tests.map { it.test.id })
        }
        println("== 정비 수첩")
        run {
            val craft = dev.semanti.scan.core.diag.Craft.default; val kb = dev.semanti.scan.core.diag.Kb.default; val adv = dev.semanti.scan.core.diag.Advisor
            val was = EngineKind.current; EngineKind.current = EngineKind.GASOLINE   // 앞 시험에서 디젤 차를 봤어도 휘발유 차로 봐요
            check("수첩에 빈 칸·없는 원인·대표 장 없는 원인 없음", craft.problems(kb).isEmpty(), craft.problems(kb).take(5))
            check("수첩 장수와 분야", craft.notes.size >= 250 && craft.areas.size == 12, craft.notes.size to craft.areas)
            // 말투가 다른 질문으로 찾기: 첫 장, 두 장 안, 상관없는 말
            var pos = 0; var one = 0; var two = 0; val miss = mutableListOf<String>(); val noise = mutableListOf<String>()
            SelfTest::class.java.getResourceAsStream("/craft_questions.tsv")!!.bufferedReader(Charsets.UTF_8).readLines().filter { it.isNotBlank() && !it.startsWith("#") }.forEach { l ->
                val (q, want) = l.split('\t').let { it[0] to it[1].split(',') }
                val got = craft.search(q, 2).map { it.note.title }
                if (want[0] == "-") { if (craft.pick(q, 2).any { it.title !in want }) noise += q; return@forEach }
                pos++; if (got.firstOrNull() in want) one++; if (got.any { it in want }) two++ else miss += "$q → $got"
            }
            check("수첩 찾기: 첫 장 95%·두 장 안 98% 이상", pos > 110 && one >= pos * 0.95 && two >= pos * 0.98, "$one/$two/$pos $miss")
            check("상관없는 말에는 수첩을 안 붙임", noise.isEmpty(), noise)
            check("디젤 장은 휘발유 차에 안 섞임(디젤을 물으면 나옴)", craft.search("인젝터 리턴량 어떻게 재", 3, EngineKind.GASOLINE).none { it.note.fuel == dev.semanti.scan.core.diag.FuelCond.DIESEL } && craft.search("디젤 인젝터 리턴량 어떻게 재", 1, EngineKind.GASOLINE).first().note.title == "인젝터 리턴량 시험")
            check("코드로 찾기: P0171 → 흡기 누설, P0087 디젤 → 레일압", craft.forCode("P0171", kb, EngineKind.GASOLINE).first().title == "흡기 누설 찾기" && craft.forCode("P0087", kb, EngineKind.DIESEL).first().title == "레일압 목표와 실제", craft.forCode("P0171", kb, EngineKind.GASOLINE).map { it.title })
            val q1 = adv.question(null, null, "촉매 코드 떴는데 촉매 갈면 돼?", null, "", 2)
            check("AI 질문에 수첩과 현장 말투 지시가 붙음", "《촉매 판정》\n핵심: " in q1.user && "존댓말" in q1.system && q1.user.length < 2200, q1.user.length)
            check("값만 물으면 수첩을 안 붙임", adv.notesFor("배터리 전압 얼마야?", null, dev.semanti.scan.core.diag.ReadOut("배터리·충전", "14.1V", listOf(dev.semanti.scan.core.diag.Row("전압", "14.1 V"))), 2).isEmpty())
            val ds = dev.semanti.scan.core.diag.DiagSession(DiagCli.cases().getValue("demo")); val dv = ds.view(ds.problems.first { it.families.any { f -> f.id == "misfire" } }.id)
            check("진단 중 '뭐부터 봐' → 1위 원인의 장", adv.notesFor("그래서 뭐부터 봐?", dv, null, 2, ds).first().title == "코일 바꿔 끼우기", adv.notesFor("그래서 뭐부터 봐?", dv, null, 2, ds).map { it.title })
            // 방법을 묻는 말과 증상만 말한 것 가르기
            val rt = dev.semanti.scan.core.diag.Router
            val asks = listOf("브레이크 밟으면 핸들 떨려 디스크 갈면 끝나?", "베어링 소리인지 타이어 소리인지 어떻게 갈라", "디피에프 막혔대 강제재생하면 돼?", "실화 3번만 나서 코일 갈았는데 그대로야", "터보 갈았는데 석 달만에 또 나갔어", "발전기 전압이 12.8인데 불량이야?", "흡기 누설 어떻게 찾아", "하이브리드 배터리 만지기 전에 뭐부터 해", "헤드볼트 재사용해도 돼?", "인젝터 교환했는데 코딩해야 돼?", "릴레이 살아있는지 확인하는 법", "휠너트 몇 토크로 조여", "코드 지우면 돼?", "에어컨 가스만 넣으면 돼?", "시동 안 걸리는데 뭐부터 봐?", "점화코일이 고장 나면 왜 차가 떨려요?", "서모스탯 고장나면 어떻게 돼?")
            val says = listOf("시동 걸 때 떨려", "배터리 괜찮아?", "냉각수 온도 정상이야?", "경고등 켜졌어 왜 그래?", "브레이크 밟으면 핸들이 떨려", "에어컨이 안 시원해", "차 상태 좀 봐줘", "코드 지워줘", "공회전에서 부조가 심해", "P0171이 뭐야?", "DPF 재생 해줘", "브레이크 밟으면 왜 떨려?", "시동이 안 걸려요")
            check("방법을 묻는 말은 수첩으로", asks.all { rt.how(it) }, asks.filter { !rt.how(it) })
            check("증상·값 읽기는 그대로 차에서", says.none { rt.how(it) }, says.filter { rt.how(it) })
            check("방법을 묻는 질문마다 수첩이 있음", asks.all { adv.notesFor(it, null, null, 2).isNotEmpty() }, asks.filter { adv.notesFor(it, null, null, 2).isEmpty() })
            check("답한 뒤 이어 갈 단추: 증상은 진단, 재생은 부가기능", rt.next(rt.route("브레이크 밟으면 핸들 떨려 디스크 갈면 끝나?"))?.second?.startsWith("diag:s_") == true && rt.next(rt.route("DPF 강제 재생하면 돼?"))?.second == "tool:special", rt.next(rt.route("브레이크 밟으면 핸들 떨려 디스크 갈면 끝나?")))
            check("질문 속 디젤 말 알아듣기(휘발유 차에 연결한 채로도)", dev.semanti.scan.core.diag.Craft.kindIn("디피에프 막혔대", EngineKind.GASOLINE) == EngineKind.DIESEL && dev.semanti.scan.core.diag.Craft.kindIn("점화코일 어떻게 봐", EngineKind.GASOLINE) == EngineKind.GASOLINE)
            check("이미 갈아 본 부품과 실린더 번호를 짚어 줌", adv.question(null, null, "실화 3번만 나서 코일 갈았는데 그대로야", null, "", 2).user.let { "코일은 이미 새것으로" in it && "3번 실린더를 말해" in it }, adv.question(null, null, "실화 3번만 나서 코일 갈았는데 그대로야", null, "", 2).user.takeLast(200))
            check("현장말 바꾸기: 사이드 슬립은 주차 브레이크가 아님", "주차 브레이크" !in dev.semanti.scan.core.obd.Jargon.hear("사이드 슬립 기준") && "주차 브레이크" in dev.semanti.scan.core.obd.Jargon.hear("사이드 브레이크가 안 풀려"))
            check("이대로 타도 되냐는 말에는 수첩 대신 운행 안내", adv.notesFor("이거 그냥 타도 돼?", dv, null, 2, ds).isEmpty())
            check("코드 질문에는 그 코드의 장", adv.notesFor("P0420 떴는데 촉매 갈면 돼?", null, null, 2).first().title == "촉매 판정", adv.notesFor("P0420 떴는데 촉매 갈면 돼?", null, null, 2).map { it.title })
            EngineKind.current = was
        }
        println("== 진단 흐름 (규칙 엔진)")
        run {
            val kb = dev.semanti.scan.core.diag.Kb.default
            check("진단 지식에 없는 이름·빈 칸 없음", kb.problems().isEmpty(), kb.problems().take(5))
            check("원인·고장·증상·시험 수", kb.causes.size >= 120 && kb.families.count { !it.symptom } >= 70 && kb.symptoms.size >= 22 && kb.tests.size >= 75, listOf(kb.causes.size, kb.families.size, kb.tests.size))
            val c = DiagCli.cases()
            fun s(n: String) = dev.semanti.scan.core.diag.DiagSession(c.getValue(n))
            val demo = s("demo"); val mis = demo.all().first { v -> v.problem.families.any { it.id == "misfire" } }
            check("데모: 실화와 희박을 한 문제로 묶음", mis.problem.families.any { it.id == "lean" }, mis.problem.id)
            check("데모: 3번 실린더를 짚음", mis.top.name.startsWith("3번 "), mis.top.name)
            check("데모: 첫 확인이 코일 바꿔 보기", mis.tests.first().test.id == "coil_swap", mis.tests.first().title)
            val cat = demo.all().first { it.problem.families.any { f -> f.id == "cat" } }
            check("촉매는 맨 뒤·앞 문제부터 고치라고 안내", demo.problems.last().id == cat.problem.id && cat.note != null && cat.shown.any { it.id == "follow" }, cat.note)
            check("상대 제어기가 살아 있으면 통신 코드는 급하지 않음", demo.problems.first().families.none { it.id == "can" }, demo.problems.map { it.title })
            // 답하면 순위가 바뀌고, 되돌리면 돌아옴
            val a1 = demo.answer(dev.semanti.scan.core.diag.Answer(mis.problem.id, "coil_swap", "o0"))
            check("코일을 따라 옮겨 감 → 코일 확인됨", a1.view(mis.problem.id).top.let { it.id == "coil" && it.confirmed && it.level == "확인됨" }, a1.view(mis.problem.id).top)
            val a2 = demo.answer(dev.semanti.scan.core.diag.Answer(mis.problem.id, "coil_swap", "o1"))
            check("그대로 있음 → 코일 배제, 다음 시험이 바뀜", a2.view(mis.problem.id).candidates.first { it.id == "coil" }.ruledOut && a2.view(mis.problem.id).tests.none { it.test.id == "coil_swap" }, a2.view(mis.problem.id).top)
            val a3 = demo.answer(dev.semanti.scan.core.diag.Answer(mis.problem.id, "trim_2500", "leak")).view(mis.problem.id)
            check("앱이 잰 값은 원인을 좁힐 뿐, '확인됨'은 직접 확인해야 됨", a3.top.id == "vleak" && !a3.top.confirmed && a3.top.level == "유력" && a3.tests.isNotEmpty() && !a3.settled, a3.top to a3.tests.map { it.title })
            check("되돌리기", a1.undo().view(mis.problem.id).top.p == mis.top.p)
            check("흡기 누설: 공회전에서만 희박", s("vleak").all().first().top.id == "vleak" && s("vleak").all().first().top.level == "유력")
            check("디젤: 연료 보정 이야기 없이 레일 압력으로", s("diesel").all().first().let { v -> v.evidence.none { "연료 보정" in it.text } && v.candidates.none { it.id in setOf("coil", "plug", "purge") } && v.top.id == "ffilter" }, s("diesel").all().first().top.name)
            check("과거 통신 코드 + 저전압 → 저전압 때 생긴 기록", s("comm").all().last().top.id == "lowv")
            check("증상만으로도 진단(시동 떨림 → 마운트)", s("shake").all().first().top.id == "mount")
            check("서모스탯", s("thermo").all().first().top.id == "thermo")
            check("AI 에게 넘기는 진단: 고치는 법까지, 너무 길지 않게", Json.stringify(demo.toMap()).let { "\"repair\"" in it && it.length < 14000 }, Json.stringify(demo.toMap()).length)
            check("모르는 코드도 배선·부품 순서로 볼 수 있음", s("odd").all().any { v -> v.problem.codes.any { it.code == "B2616" } && v.tests.isNotEmpty() })
            val wet = dev.semanti.scan.core.diag.DiagSession(c.getValue("demo").copy(note = "비 오는 날 유독 심해요"))
            check("손님 말이 근거로 들어감", wet.view(mis.problem.id).let { v -> v.evidence.any { it.text.startsWith("손님 말") } && v.candidates.first { it.id == "coil" }.p > mis.candidates.first { it.id == "coil" }.p })
            check("운행 안내", kb.drive(listOf("misfire", "lean"))?.level == "soon" && kb.drive(listOf("oilp"))?.level == "stop")
            // 측정 시험(가상 차)
            val car = FakeElm327(); val e = ElmConnection(car); AdapterCalibrator(e).run("측정") {}
            fun t(id: String) = kb.tests.first { it.id == id }
            dev.semanti.scan.core.diag.Measure.speedUp = 8.0
            val noRev = dev.semanti.scan.core.diag.Measure.run(e, t("trim_2500"), c.getValue("demo"), timeoutS = 1)
            check("회전수를 못 맞추면 결과를 지어내지 않음", noRev.outcome == null && "회전수 조건" in noRev.detail, noRev)
            car.demoPedal = 40.0
            val leak = dev.semanti.scan.core.diag.Measure.run(e, t("trim_2500"), c.getValue("demo"))
            check("2500rpm 에서 보정이 돌아오면 흡기 누설 쪽", leak.outcome == "leak", leak)
            car.demoPedal = 0.0
            check("충전 전압 측정", dev.semanti.scan.core.diag.Measure.run(e, t("charge_load"), c.getValue("demo")).outcome == "ok")
            val m0 = dev.semanti.scan.core.diag.Measure.run(e, t("misfire_now"), c.getValue("demo")); check("실화 수 다시 재기", m0.outcome in setOf("one", "none"), m0)
            dev.semanti.scan.core.diag.Measure.speedUp = 1.0
            check("페달 쓸기: 끊김·안 따라옴·정상", dev.semanti.scan.core.diag.Measure.sweepOutcome(listOf(0.0, 10.0, 25.0, 40.0, 2.0, 60.0, 75.0, 90.0, 60.0, 20.0), listOf(8.0, 15.0, 30.0, 45.0, 50.0, 62.0, 75.0, 88.0, 60.0, 25.0)).outcome == "gap" &&
                dev.semanti.scan.core.diag.Measure.sweepOutcome((0..12).map { it * 8.0 }, (0..12).map { 10 + it * 1.2 }).outcome == "stuck" && dev.semanti.scan.core.diag.Measure.sweepOutcome((0..12).map { it * 8.0 }, (0..12).map { 8 + it * 7.0 }).outcome == "ok")
            check("시동 녹음 결과 풀이", dev.semanti.scan.core.diag.Measure.capture(t("listen_start"), mapOf("startUp" to mapOf("ok" to true, "crankTimeS" to 0.8, "idleSwingRpm" to 12, "idleRpm" to 760), "vibration" to mapOf("rmsG" to 0.05))).outcome == "body")
            // 질문 가르기
            val R = dev.semanti.scan.core.diag.Router; val N = dev.semanti.scan.core.diag.Need.values().associateBy { it.name }
            val want = listOf("경고등 켜졌어 왜 그래?" to "CODES", "배터리 상태 어때?" to "BATTERY", "냉각수 온도 정상이야?" to "PIDS", "P0171이 뭐야?" to "CODE", "정기검사 받아도 돼?" to "EMISSION", "센서 값 이상한 거 있어?" to "SENSORS",
                "차 전체 진단해 줘" to "DIAGNOSE", "시동 걸 때 떨리는데 원인 찾아 줘" to "DIAGNOSE", "고장코드 지워 줘" to "CLEAR", "냉각팬 돌려 봐" to "ACTUATOR", "리콜 있어?" to "RECALL", "신호 대기할 때 부르르 떨려" to "DIAGNOSE", "실화 어느 실린더야?" to "MISFIRE", "레일 압력 얼마야" to "PIDS")
            val wrong = want.filter { (q, n) -> R.route(q)?.need != N[n] }.map { it.first + "→" + R.route(it.first)?.need }
            check("질문 14가지를 알맞은 읽기로 보냄", wrong.isEmpty(), wrong)
            val mixed = mapOf("비 오는 날 신호 대기할 때 부르르 떨리다가 시동이 꺼질 것 같아요" to "s_idleshake", "비 오는 날 신호 대기할 때 부르르 떨려요" to "s_idleshake", "떨리다가 시동이 꺼져요" to "s_stall", "아침에 시동 걸면 한참 덜덜 떨려요" to "s_startshake")
            check("여러 증상이 섞인 말", mixed.all { (q, id) -> R.symptomOf(q)?.id == id }, mixed.keys.map { it + "→" + R.symptomOf(it)?.id })
            check("증상 말 알아듣기", R.symptomOf("시동 걸 때 떨려요")?.id == "s_startshake" && R.symptomOf("브레이크 밟을 때 핸들이 떨려")?.id == "s_brakeshake" && R.symptomOf("언덕에서 힘이 없어요")?.id == "s_lowpower" && R.symptomOf("에어컨이 안 시원해")?.id == "s_ac",
                listOf("시동 걸 때 떨려요", "브레이크 밟을 때 핸들이 떨려", "언덕에서 힘이 없어요", "에어컨이 안 시원해").map { R.symptomOf(it)?.id })
            val says = mapOf("신호 대기할 때 부르르 떨려" to "s_idleshake", "고속도로 달릴 때 핸들이 떨려" to "s_highshake", "브레이크 밟으면 끼익 소리 나" to "s_brakenoise", "시동이 한참 돌다가 걸려" to "s_hardstart", "아침마다 배터리가 방전돼" to "s_battery",
                "방지턱 넘을 때 덜그럭" to "s_bump", "변속할 때 울컥해" to "s_shift", "달리다가 시동이 꺼졌어" to "s_stall", "하얀 연기 나" to "s_white", "스타터가 딸깍만 해" to "s_nocrank", "차가 떨려" to "s_idleshake", "안녕하세요" to null)
            val heardWrong = says.filter { (q, id) -> R.symptomOf(q)?.id != id }.map { it.key + "→" + R.symptomOf(it.key)?.id }
            check("여러 말투의 증상", heardWrong.isEmpty(), heardWrong)
            val shop = mapOf("미션 스베루 나요" to "s_shift", "쇼바에서 찌그덕 소리" to "s_bump", "세루모타가 안 돌아요" to "s_nocrank", "빳데리가 자꾸 나가요" to "s_battery", "오바히트 나요" to "s_overheat", "아이들에서 찐빠 나" to "s_idleshake", "브레끼 밟으면 떨려" to "s_brakeshake", "제동할 때 핸들 떨려요" to "s_brakeshake")
            val shopWrong = shop.filter { (q, id) -> R.symptomOf(q)?.id != id }.map { it.key + "→" + R.symptomOf(it.key)?.id }
            check("현장용어로 말해도 증상을 알아들음", shopWrong.isEmpty(), shopWrong)
            val finds = mapOf("제네레다 나갔나?" to "alt", "부란자 고장이면?" to "hpump", "분사압이 낮으면 어떻게 돼?" to "railreg", "미미 갈아야 돼?" to "mount", "인마니 에어 빨림" to "vleak", "써모스타트 언제 갈아" to "thermo", "터보 교환할 때 뭐 같이 해?" to "turbo", "세루모타 불량" to "starter")
            val findWrong = finds.filter { (q, id) -> kb.search(q, 3).none { it.id == id } }.map { it.key + "→" + kb.search(it.key, 3).map { c -> c.id } }
            check("현장용어로 부품 지식 찾기", findWrong.isEmpty(), findWrong)
            check("고장 묶음으로 답하기(레일 압력 낮음)", kb.topic("디젤인데 분사압이 낮으면 어떻게 돼?", dev.semanti.scan.core.obd.EngineKind.DIESEL)?.id == "raillowd" && kb.topic("오늘 날씨 어때?") == null, kb.topic("디젤인데 분사압이 낮으면 어떻게 돼?", dev.semanti.scan.core.obd.EngineKind.DIESEL)?.id)
            check("현장용어 풀이를 AI 에게 같이 줌", dev.semanti.scan.core.diag.Advisor.question(null, null, "미션 스베루 나면 어떻게 고쳐?", null, "", 2).user.let { "스베루=미끄러짐" in it && "고치는 법" in it }, dev.semanti.scan.core.diag.Advisor.question(null, null, "미션 스베루 나면 어떻게 고쳐?", null, "", 2).user)
            val rd = dev.semanti.scan.core.diag.Reads.run(e, R.route("배터리 상태 어때?")!!)!!
            check("배터리 질문: 읽고 바로 판정", "정상" in rd.verdict && rd.rows.any { "V" in it.value }, rd)
            check("코드 질문: 뜻·이 차에 있는지·흔한 원인", dev.semanti.scan.core.diag.Reads.run(e, R.route("P0171 뭐야")!!)!!.rows.let { r -> r.any { it.name == "이 차" && it.value.startsWith("지금") } && r.any { it.name == "흔한 원인 1" } })
            // AI 답 읽기
            val A = dev.semanti.scan.core.diag.Advisor
            val op = A.parse("""{"top":[{"id":"B","why":"3번 플러그 간극"},{"id":"Z","why":"없는 후보"}],"summary":"3번 실린더에서 실화가 60회 났어요."}""", mis)
            check("AI 답: 후보에 없는 것은 버림", op != null && op.picks.size == 1 && op.picks[0].first == mis.shown[1].key, op)
            check("AI 답: 끊긴 JSON 도 살림", A.parse("""{"top":[{"id":"A","why":"코일"}],"summary":"3번 실린더 점화 쪽이""", mis)?.picks?.size == 1)
            check("지어낸 숫자 찾기", A.strangeNumbers("수리비는 150,000원, 레일 압력은 18MPa, 1번부터 봐요", "레일 압력 18MPa") == listOf("150,000"), A.strangeNumbers("수리비는 150,000원, 레일 압력은 18MPa, 1번부터 봐요", "레일 압력 18MPa"))
            check("가격 질문은 AI 에게 안 맡김", R.fixed("수리비 얼마나 나와?") != null && R.fixed("이거 그냥 타도 돼?") == null)
            // AI 도구(MCP)로도 같은 흐름
            val treg = DiagnosticTools.build(object : VehicleHost by host { override val elm: ElmConnection? get() = e }, ApprovalGate { _, _, _, _ -> true })
            val st0 = Json.parse(treg.call("diagnose", mapOf("action" to "start", "note" to "공회전 때 떨려요")).text).obj()
            val p0 = st0["problems"].arr().map { it.obj() }.first { p -> p["codes"].arr().any { "P0300" in it.toString() } }
            check("AI 도구: 진단 시작 → 문제·원인·다음 시험", p0["causes"].arr().isNotEmpty() && p0["nextTests"].arr().any { it.obj()["test"] == "coil_swap" } && st0["symptom"] == "공회전 때 떨려요", p0.keys)
            val st1 = Json.parse(treg.call("diagnose", mapOf("action" to "answer", "problem" to p0["id"], "test" to "coil_swap", "outcome" to "o0")).text).obj()
            check("AI 도구: 답을 넣으면 확인됨", st1["problems"].arr().map { it.obj() }.first { it["id"] == p0["id"] }["causes"].arr().first().obj()["level"] == "확인됨")
            check("코드가 없어도 값이 크게 벗어나면 문제로", dev.semanti.scan.core.diag.DiagSession(c.getValue("vleak").copy(codes = emptyList())).problems.any { it.fromSensors && it.families.any { f -> f.id == "lean" } })
            check("AI 없이도 설명이 나옴", A.plain(demo, mis).length in 40..400 && "3번" in A.plain(demo, mis), A.plain(demo, mis))
        }

        println("== A모드 에이전트 (가짜 백엔드)")
        val fake = object : ChatBackend {
            override val label = "fake"
            var step = 0
            override fun complete(system: String, history: List<Turn>, tools: List<ToolSpec>): Turn.Assistant =
                if (step++ == 0) Turn.Assistant("", listOf(ToolCall("c1", "obd_read_dtcs", mapOf("kinds" to listOf("stored")))))
                else Turn.Assistant("확인했어요: " + (history.last() as Turn.ToolResults).results.first().second.length, emptyList())
        }
        val answer = AgentLoop(fake, reg).ask("고장 있어?")
        check("에이전트가 도구 부르고 답함", answer.startsWith("확인했어요"), answer)
        run {
            // 집 컴퓨터 모델은 한 번에 읽는 길이가 짧아요. 넘치면 앞의 대화를 덜고 이어서 답해야 해요
            val E = dev.semanti.scan.core.agent.AiError; var limit = 100_000; var calls = 0; var seen = 0; var last = 0
            val small = dev.semanti.scan.core.agent.HttpPost { _, _, body, _ -> val m = Json.parse(body).obj()["messages"].arr().map { it.obj() }.filter { it.str("role") != "system" }
                val size = m.sumOf { Json.stringify(it).length }; calls++; seen = m.size; last = size
                if (size > limit) 400 to """{"error":{"code":400,"message":"the request exceeds the available context size"}}"""
                else 200 to if (m.last().str("role") == "user") """{"choices":[{"message":{"content":"","tool_calls":[{"id":"t","function":{"name":"obd_read_dtcs","arguments":"{}"}}]}}]}""" else """{"choices":[{"message":{"content":"답"}}]}""" }
            val a = AgentLoop(dev.semanti.scan.core.agent.OpenAiCompatBackend(small, "http://10.0.0.2:8080", "m"), reg)
            a.ask("질문 0"); limit = last * 3   // 질문 세 개쯤에서 넘치게
            val all = (1..6).map { a.ask("질문 $it") }
            check("길어지면 앞의 대화를 덜고 계속 답함", all.all { it == "답" } && calls > 14 && a.history.size <= 12 && a.history.first() is Turn.User, "호출 $calls · 남은 말 ${a.history.size}")
            limit = 10; val before = a.history.size; val err = runCatching { a.ask("또") }.exceptionOrNull()
            check("그래도 안 되면 까닭을 말하고, 못 답한 질문은 안 남김", err is dev.semanti.scan.core.agent.AiError.TooLong && "새 진단" in err.message!! && a.history.none { it is Turn.User && it.text == "또" } && a.history.size <= before, err?.message)
            limit = 100_000; check("그다음 질문은 다시 답함", a.ask("다시") == "답", seen)
            var turns = 0; val had = a.history.size; val sent = calls; a.halted = { ++turns > 1 }   // 첫 답을 받고 나서 사람이 멈추기를 눌렀어요
            val cut = runCatching { a.ask("오래 걸리는 질문") }.exceptionOrNull(); a.halted = { false }
            check("멈추기를 누르면 도구를 쓰지 않고, 멈춘 질문은 안 남김", cut is java.util.concurrent.CancellationException && calls == sent + 1 && a.history.size == had && a.ask("이어서") == "답", "$cut · ${calls - sent}번")
            check("AI 오류를 할 일로 바꿔 말함", "키" in E.of("Claude API", 401, """{"error":{"message":"invalid x-api-key"}}""").message!! && "모델" in E.of("집 컴퓨터 AI", 404, """{"error":"model not found"}""").message!! && "조금 뒤" in E.of("Claude API", 529, "").message!!)
        }
        run {
            // 앞부분(도구 설명·지시문·지난 대화)을 싸게 다시 쓰는 표시: 지시문에 하나, 마지막 메시지 끝에 하나
            val bodies = mutableListOf<Map<String, Any?>>(); var n = 0
            val http = dev.semanti.scan.core.agent.HttpPost { _, _, body, _ -> bodies += Json.parse(body).obj()
                200 to if (n++ == 0) """{"content":[{"type":"tool_use","id":"a","name":"obd_read_dtcs","input":{}}]}""" else """{"content":[{"type":"text","text":"끝"}]}""" }
            AgentLoop(dev.semanti.scan.core.agent.AnthropicBackend(http, "k"), reg).ask("고장 있어?")
            fun marks(b: Map<String, Any?>) = b["messages"].arr().map { m -> m.obj()["content"].let { c -> if (c is String) 0 else c.arr().count { "cache_control" in it.obj() } } }
            check("Claude API 요청에 저장 표시(지시문 + 마지막 메시지만)", bodies.size == 2 && bodies.all { "cache_control" in it["system"].arr().last().obj() } && marks(bodies[0]) == listOf(1) && marks(bodies[1]) == listOf(0, 0, 1), bodies.map(::marks))
        }

        SmartTest.run(::check)
        CoachTest.run(::check)
        PlainTest.run(::check)
        println("== 무슨 소리인지"); SoundTest.run(::check)
        LegalTest.run(::check)
        TeslaTest.run(::check)
        println("== 글자를 흘리는 진단기"); noiseTests(::check)

        println("\n결과: 통과 $pass, 실패 $fail")
        if (fail > 0) kotlin.system.exitProcess(1)
    }
}
