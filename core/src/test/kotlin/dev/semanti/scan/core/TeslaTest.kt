package dev.semanti.scan.core

import dev.semanti.scan.core.diag.Collector
import dev.semanti.scan.core.diag.DiagSession
import dev.semanti.scan.core.agent.Outgoing
import dev.semanti.scan.core.diag.Kb
import dev.semanti.scan.core.diag.Need
import dev.semanti.scan.core.diag.Reads
import dev.semanti.scan.core.diag.Router
import dev.semanti.scan.core.elm.AdapterCalibrator
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.obd.DtcText
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.report.ReportHtml
import dev.semanti.scan.core.sim.FakeElm327
import dev.semanti.scan.core.sim.FakeTesla
import dev.semanti.scan.core.sim.FakeTeslaKey
import dev.semanti.scan.core.tesla.*
import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.Fit
import dev.semanti.scan.core.vehicle.VehicleRecord
import java.math.BigInteger
import java.security.SecureRandom
import kotlin.math.abs

/** 테슬라: 공식 규격의 시험 값, 가상 차와 주고받기, 통신선 풀이, 경고 번호, 판정과 진단 */
object TeslaTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    /** 정해 둔 값을 차례로 내놓는 난수(공식 문서의 예시를 그대로 따라 하려고) */
    private class Fixed(vararg v: String) : SecureRandom() { private val q = ArrayDeque(v.map { s -> ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }); override fun nextBytes(b: ByteArray) { q.removeFirst().copyInto(b) } }
    private class Script(val answer: ByteArray) : TeslaPipe { var sent: ByteArray? = null; private var left = 1; override fun send(msg: ByteArray) { sent = msg }; override fun receive(timeoutMs: Long) = if (left-- > 0) answer else null; override fun close() {} }

    /** 공개 신호표(model3dbc, MIT)를 다른 도구(cantools)로 읽어 만든 줄과 그 값 */
    private val ROWS = """
132408EF3E80000FF0F|pack_v=364.16;pack_a=590.1
29217773C72C70A3B00|soc=79.7;soc_min=79.1;soc_max=80.3;new_kwh=77.8
352EDAA5292AA448611|full_kwh=74.9;left_kwh=59.7;buffer_kwh=3.5
3321403918DBEF0|bat_max=32.5;bat_min=30.5
3321D1FC207103E|cell_max=3.982;cell_min=3.972;cell_max_no=17;cell_min_no=63;cell_diff=10
2126174094A03151806|iso=3210;contactor=닫힘;bms=충전
20AD2352BED3405|hvil=배터리 위 덮개가 열림
252F41400AD8704C909|regen_max=53.64
2D2C05D809DE710401F|chg_a_max=432.7;dis_a_max=1024
3D25BE5B60139D7CC01|kwh_out=28763.483;kwh_in=30201.657
2B45F8916E100|dcdc_v=13.7109375;dcdc_a=22.5
2240859EF8C12BC2C62|dcdc=작동 중
32120E16469027D0300|cool_bat=-4.0;cool_pt=-1.0;cool_level=정상;brk_fluid=모자람;ambient=12.5;washer=정상
24149A2EC0D21B805|flow_bat=7.3;flow_bat_goal=8.1;flow_pt=5.5;flow_pt_goal=6.6;radiator=열을 못 식힘
376465C614948648200|f_stator=57;f_inv=52;f_inv_pct=40;f_stator_pct=52
315465C614948648203|r_stator=57;r_inv=52;r_inv_pct=40;r_stator_pct=52
264E6DB4E47BA000000|line_v=237.8286;line_a=31.5;line_kw=7.1
214B984A43166866132|dc_v=344.604551;dc_a=119.9707236
25D6A7E08CF2E0EB846|chg_cable=꽂힘;chg_latch=막힘;chg_door=열림
204A2064C1ED796481B|chg_unit=켜짐;chg_grid=삼상
31F7EA274F5648C7895|tp_fl=3.15;tp_fr=2.9;tp_rl=2.5;tp_rr=3.0
219027EF0CE01|tp_fr=3.15
3FEFA9823C821|brk_fl=210;brk_fr=190;brk_rl=90;brk_rr=95
257397C9EB76A050000|speed=162.8
3B680A63803|odo=54044.288
118FB2845046FE40200|gear=R;pedal=44.4
2A8B3C4750FB65E80E3|comp=고장;comp_w=1230
261098C44FD6D1946F1|lv_v=13.13559984;lv_a=-3.5
26102002107E001A07F|lv_temp=18.25;lv_goal=13.8
3F2004E61BC00000000|kwh_ac=12345.678
3F2014E61BC00000000|kwh_dc=12345.678
3F2024E61BC00000000|kwh_regen=12345.678""".trim().lines()

    fun run(check: (String, Boolean, Any?) -> Unit) {
        crypto(check); keyless(check); decode(check); alerts(check); wire(check); judge(check); cars(check); guard(check); words(check); ask(check); leak(check)
    }
    private fun kind(b: () -> Any?): Any? = try { b() } catch (e: TeslaException) { e.kind.name + " " + e.message } catch (e: Exception) { "뜻밖 $e" }

    private fun crypto(check: (String, Boolean, Any?) -> Unit) {
        // teslamotors/vehicle-command protocol.md 에 공개된 시험 열쇠와 값
        val car = hex("04c7a1f47138486aa4729971494878d33b1a24e39571f748a6e16c5955b3d877d3a6aaa0e955166474af5d32c410f439a2234137ad1bb085fd4e8813c958f11d97")
        val key = TeslaKey.of(BigInteger("2538CDC29A97C19C1E99A637D6CF4F8C970C118B56EDE1E6323E6D162C4B30DB", 16), hex("04b2b6bc68c2da0665ce656815594996c62394edd8bea905fe781a754fe6a845a714330902f225e9269d466e05b349981fda9d85cc23c6fb444aa73b629105dc6e"))
        val k = key.shared(car); check("테슬라: 공통 열쇠가 공식 예시와 같음", hex(k) == "1b2fce19967b79db696f909cff89ea9a", hex(k))
        val meta = TeslaCar.tlv(0, byteArrayOf(5)) + TeslaCar.tlv(1, byteArrayOf(3)) + TeslaCar.tlv(2, "5YJ30123456789ABC".toByteArray()) + TeslaCar.tlv(3, hex("4c463f9cc0d3d26906e982ed224adde6")) + TeslaCar.tlv(4, TeslaCar.be32(2655)) + TeslaCar.tlv(5, TeslaCar.be32(7)) + TeslaCar.tlv(7, TeslaCar.be32(2)) + TeslaCar.END
        val box = TeslaKey.seal(k, hex("dbf79447fa156674dae1caed"), TeslaKey.sha256(meta), hex("120452020801"))
        check("테슬라: 잠근 글이 공식 예시와 같음", hex(meta) == "000105010103021135594a333031323334353637383941424303104c463f9cc0d3d26906e982ed224adde6040400000a5f050400000007070400000002ff" && hex(box) == "38038e8c0f2ec228e0ff64991481db3a7bbc133696c5", hex(box))
        val at = "2c907bd76c640d360b3027dc7404efde"; val id = "1588d5a30eabc6f8fc9a951b11f6fd11"
        val info = "0806124104c7a1f47138486aa4729971494878d33b1a24e39571f748a6e16c5955b3d877d3a6aaa0e955166474af5d32c410f439a2234137ad1bb085fd4e8813c958f11d971a104c463f9cc0d3d26906e982ed224adde6255a0a0000"
        fun answer(tag: String) = Pb.build { msg(6) { bytes(2, hex(at)) }; msg(7) { num(1, 3) }; msg(13) { msg(6) { bytes(1, hex(tag)) } }; bytes(15, hex(info)); bytes(50, hex(id)) }
        val good = Script(answer("996c1fe38331be138f8039c194b14db2198846ed7d8251e6749284d7b32ea002"))
        check("테슬라: 공식 예시의 인사를 받아들임", TeslaCar(good, "5YJ30123456789ABC", key, Fixed(at, id)).hello(TeslaCar.Domain.SCREEN), null)
        check("테슬라: 인사 요청이 공식 예시와 같음", Pb.parse(good.sent!!).let { it.msg(6)?.int(1) == 3 && hex(it.msg(7)!!.bytes(2)!!) == at && hex(it.msg(14)!!.bytes(1)!!) == hex(key.public) && hex(it.bytes(51)!!) == id }, null)
        check("테슬라: 확인표가 다른 인사는 안 받음", kind { TeslaCar(Script(answer("006c1fe38331be138f8039c194b14db2198846ed7d8251e6749284d7b32ea002")), "5YJ30123456789ABC", key, Fixed(at, id)).hello(TeslaCar.Domain.SCREEN, 300) } != true, null)
        check("테슬라: 차대번호가 다르면 안 받음", kind { TeslaCar(Script(answer("996c1fe38331be138f8039c194b14db2198846ed7d8251e6749284d7b32ea002")), "5YJ30123456789ABD", key, Fixed(at, id)).hello(TeslaCar.Domain.SCREEN, 300) } != true, null)
        check("테슬라: 곡선 밖의 열쇠는 거절", runCatching { key.shared(car.copyOf().also { it[64] = (it[64] + 1).toByte() }) }.isFailure, null)
        check("테슬라: 블루투스 이름 셈", TeslaKey.beacon("5YJS0000000000000") == "S1a87a5a75f3df858C" && TeslaKey.BEACON.matches("S1a87a5a75f3df858C"), TeslaKey.beacon("5YJS0000000000000"))
        val back = TeslaKey.unpack(TeslaKey.create().pack()); check("테슬라: 열쇠를 저장했다 꺼내도 같음", hex(back.shared(car)) == hex(TeslaKey.unpack(back.pack()).shared(car)), null)
        val fr = TeslaFrames { 0L }; val m1 = ByteArray(300) { it.toByte() }; val m2 = ByteArray(5) { 9 }; val all = TeslaFrames.wrap(m1) + TeslaFrames.wrap(m2)
        val got = all.toList().chunked(20).flatMap { fr.add(it.toByteArray()) }; check("테슬라: 조각난 메시지를 이어 붙임", got.size == 2 && got[0].contentEquals(m1) && got[1].contentEquals(m2), got.size)
        var now = 0L; val late = TeslaFrames { now }; late.add(byteArrayOf(0, 9, 1)); now = 1500; check("테슬라: 1초 넘게 끊긴 조각은 버림", late.add(TeslaFrames.wrap(m2)).size == 1, null)
    }

    private fun keyless(check: (String, Boolean, Any?) -> Unit) {
        val key = TeslaKey.create(); val f = FakeTeslaKey(tapMs = 200); val c = TeslaCar(f, f.vin, key)
        check("테슬라: 등록 전에도 문·잠듦은 읽힘", TeslaDecode.body(c.body())["asleep"]?.s == "깨어 있음", null)
        check("테슬라: 등록 전 값 읽기는 등록 안내로", kind { c.read(TeslaState.CHARGE) }.toString().startsWith("NOT_PAIRED"), null)
        f.trouble += "deny"; check("테슬라: 차 화면에서 거절하면 까닭을 말함", kind { c.pair(5) }.toString().contains("거절을 눌렀어요"), null)
        c.pair(10); check("테슬라: 카드 키로 읽기 전용 열쇠 등록", c.hello(TeslaCar.Domain.SCREEN) && f.refused == 0, f.refused)
        val v = TeslaState.entries.flatMap { TeslaDecode.state(c.read(it)).entries }.associate { it.key to it.value }
        check("테슬라: 블루투스 값 풀이", v["soc"]?.v == 62.0 && abs(v["range"]!!.v!! - 323.5) < 0.2 && v["chg"]?.s == "연결 안 됨" && v["tp_warn"]?.s == "낮음: 뒤 오른쪽" && abs(v["odo"]!!.v!! - 68_410.5) < 1 && v["gear"]?.s == "P" && v["inside"]?.v == 22.5, v)
        check("테슬라: 이름표 없는 값이 없음", v.keys.all { it in TeslaItems.BY }, v.keys.filter { it !in TeslaItems.BY })
        for ((t, n) in listOf("busy" to "바쁘다고 하면", "epoch" to "차가 다시 켜지면", "forge" to "가짜 인사가 끼어들면", "spoil" to "도중에 바뀐 답이 오면")) { f.trouble += t; val x = kind { (if (t == "forge") TeslaCar(f, f.vin, key) else c).read(TeslaState.CHARGE).msg(3)?.int(114) }; check("테슬라: $n 다시 맞춰 읽음", x == 62 && f.trouble.isEmpty(), x) }
        f.asleep = true; val z = kind { c.read(TeslaState.CHARGE, 700) }; check("테슬라: 잠든 차는 깨우라고 말함", z.toString().startsWith("NO_ANSWER") && TeslaDecode.body(c.body())["asleep"]?.s == "잠듦", z); f.asleep = false
        val other = kind { TeslaCar(f, f.vin, TeslaKey.create()).read(TeslaState.CHARGE) }; check("테슬라: 등록 안 된 열쇠는 못 읽음", other.toString().startsWith("NOT_PAIRED"), other)
        check("테슬라: 읽기 말고는 아무것도 시키지 않음(위치도 안 물음)", f.refused == 0 && f.askedPlace == 0, listOf(f.refused, f.askedPlace))
    }

    private fun decode(check: (String, Boolean, Any?) -> Unit) {
        val by = TeslaCan.M3.associateBy { it.id }; val bad = mutableListOf<String>(); var n = 0
        ROWS.forEach { r -> val (h, want) = r.split('|'); val f = TFrame.parse(h)!!; val c = TeslaCan(); c.feed(f, by.getValue(f.id))
            want.split(';').forEach { kv -> val (k, v) = kv.split('='); val g = c.values[k]; n++; if (!(g?.s == v || g?.v != null && v.toDoubleOrNull()?.let { abs(it - g.v!!) < 0.001 } == true)) bad += "$k $v ≠ ${g?.s ?: g?.v}" } }
        check("테슬라: 통신선 값 ${n}개가 공개 신호표와 같음", bad.isEmpty() && n > 70, bad)
        check("테슬라: 신호 번호가 겹치지 않음", TeslaCan.M3.map { it.id }.distinct().size == TeslaCan.M3.size && TeslaCan.SX.map { it.id }.distinct().size == TeslaCan.SX.size, null)
        // 자리가 바뀐 0x352: 새 방식을 옛 방식으로 읽으면 안 돼요
        val c = TeslaCan(); val s = by.getValue(0x352); fun le(v: Int) = "%02X%02X".format(v and 0xFF, v shr 8)
        c.feed(TFrame.parse("3520000" + le(3620) + le(2244) + le(2250))!!, s); c.feed(TFrame.parse("3520100" + le(330) + le(2200) + le(1300))!!, s)
        check("테슬라: 바뀐 배터리 용량 자리를 알아봄", abs(c.v("full_kwh")!! - 72.4) < 0.01 && abs(c.v("left_kwh")!! - 44.88) < 0.01 && abs(c.v("buffer_kwh")!! - 3.3) < 0.01, c.values)
        val e = TeslaCan(); e.feed(TFrame.parse("29217773C72C7FF3F00".replace("FF3F", "FF03"))!!, by.getValue(0x292)); check("테슬라: 비워 보낸 새 차 용량(1023)은 쓰지 않음", "new_kwh" !in e.values && "soc" in e.values, e.values)
        // 어댑터가 글자를 흘린 줄: 처음에 온전한 줄을 본 뒤로는 짧은 줄을 버려요
        val d = TeslaCan(); val v = by.getValue(0x132); d.feed(TFrame.parse("132408EF3E80000FF0F")!!, v); val p = d.feed(TFrame.parse("132408EE80000FF0F")!!, v); check("테슬라: 글자가 빠진 줄은 버림", p == null && d.v("pack_a") == 590.1, d.v("pack_a"))
        check("테슬라: 이상한 줄은 읽지 않음", listOf("132", "1324", "BUFFER FULL", "132408EF3E80000FF0F11", "1324G").all { TFrame.parse(it) == null }, null)
        check("테슬라: 값의 이름표가 모두 있음", TeslaItems.ALL.map { it.key }.distinct().size == TeslaItems.ALL.size && TeslaItems.ALL.all { it.group in TeslaItems.GROUPS }, null)
    }

    private fun alerts(check: (String, Boolean, Any?) -> Unit) {
        fun page(id: Int, p: Int, vararg bits: Int): TFrame { var w = p.toLong(); bits.forEach { w = w or (1L shl (4 + it)) }; return TFrame.parse("%03X".format(id) + (0..7).joinToString("") { "%02X".format((w shr (8 * it)) and 0xFF) })!! }
        fun codes(f: TFrame) = TeslaAlerts.read(f)!!.second.map { TAlert(TeslaAlerts.moduleOf(f.id)!!, it).code }
        check("테슬라: 경고 번호 셈(쪽 나뉨)", codes(page(0x320, 0, 34)) == listOf("BMS_a035") && codes(page(0x320, 2, 30)) == listOf("BMS_a151") && codes(page(0x371, 0, 0)) == listOf("RCM_a000"), codes(page(0x320, 2, 30)))
        check("테슬라: 경고 번호 셈(한 줄)", codes(TFrame.parse("35A0000000020000000")!!) == listOf("DI_a166") && codes(TFrame.parse("1230100000000000000")!!) == listOf("UI_a001"), codes(TFrame.parse("35A0000000020000000")!!))
        check("테슬라: 경고 없음", TeslaAlerts.read(TFrame.parse("3200000000000000000")!!) == (0 to emptyList<Int>()), null)
        val all = TeslaAlerts.UNITS.keys.flatMap { m -> (0..700).mapNotNull { n -> TeslaAlerts.find(m, n)?.let { Triple(m, n, it) } } }
        check("테슬라: 경고 풀이 ${all.size}개의 단계와 갈래가 맞음", all.size > 1500 && all.all { it.third.level in 0..3 && it.third.text.length in 4..70 && (it.third.family.isEmpty() || it.third.family in Kb.default.byId) }, all.filter { it.third.text.length !in 4..70 || it.third.family.isNotEmpty() && it.third.family !in Kb.default.byId }.take(5).map { "${it.first} ${it.second} ${it.third.family} ${it.third.text}" })
        // 사용설명서에 공개된 번호 몇 개
        check("테슬라: 공개된 번호의 뜻", "절연" in TAlert("BMS", 151).text && "교환" in TAlert("VCFRONT", 182).text && "고장 아님" in TAlert("DI", 166).text && TAlert("DI", 166).level == 0 && "콘센트에 전기" in TAlert("PCS", 52).text && TAlert("BMS", 599).let { !it.known && it.level == 1 }, null)
        check("테슬라: 고장코드 화면도 번호를 알아봄", DtcText.describe("BMS_a035") == "고전압 절연 저항이 낮음" && !DtcText.unsure("BMS_a035") && DtcText.unsure("BMS_a599") && TeslaCheck.alertOf("P0300") == null && TeslaCheck.alertOf("ABC_a001") == null, DtcText.describe("BMS_a035"))
    }

    /** 차가 5배로 빨리 말하니 기다리는 시간도 줄여요 */
    private val quick = { System.currentTimeMillis() * 4 }
    private fun listen(k: FakeTesla.Kind, faults: Set<String>, stn: Boolean = true, chassis: Boolean = false, block: (TeslaBus, FakeTesla, TeslaSnap) -> Unit) {
        val t = FakeTesla(k, stn, pace = 5, chassis = chassis); t.faults = faults; val e = ElmConnection(t); AdapterCalibrator(e).run("검사", findCar = false)
        val b = TeslaBus(e, clock = quick); b.open(); b.sweep(); b.alerts(); block(b, t, b.snap()); b.close()
    }

    private fun wire(check: (String, Boolean, Any?) -> Unit) {
        listen(FakeTesla.Kind.Y2021, setOf("cell", "tire", "lv")) { b, t, s ->
            check("테슬라: 모델 Y 를 알아보고 셀 96개를 다 읽음", s.body == TeslaCan.Body.M3 && s.cells.size == 96 && s.v("cell_min_no") == 41.0 && s.v("cell_diff")!! in 58.0..66.0, listOf(s.body, s.cells.size, s.v("cell_diff")))
            check("테슬라: 용량·건강·차대번호", abs(s.v("soh")!! - 88.2) < 0.2 && s.s("vin") == t.kind.vin && s.v("fast_share")!! in 35.0..36.0, listOf(s.v("soh"), s.s("vin")))
            check("테슬라: 떠 있는 경고만 나옴", s.alerts.map { it.code }.toSet() == setOf("BMS_a064", "BMS_a137", "VCFRONT_a183", "VCFRONT_a174", "VCSEC_a221", "DI_a166", "UI_a001"), s.alerts.map { it.code })
            check("테슬라: 다른 통신선의 제어기는 '못 들음'이 아니라 '안 들림'", TeslaCheck.unheard(s).isEmpty() && TeslaCheck.otherLine(s) == listOf("ESP", "IBST", "EPAS3S") && s.v("tp_rr") == null, listOf(TeslaCheck.unheard(s), TeslaCheck.otherLine(s)))
            check("테슬라: 듣기만 하고 차에 아무것도 안 보냄", t.sent == 0, t.sent)
            t.faults = emptySet(); b.alerts(); check("테슬라: 고친 뒤 다시 들으면 경고가 사라짐", b.snap().alerts.none { it.level > 0 }, b.snap().alerts.map { it.code })
            t.ignition = false; val at = b.alertsAt; val f = TeslaBus(ElmConnection(t).also { AdapterCalibrator(it).run("검사", findCar = false) }, clock = quick).open(); check("테슬라: 잠든 차는 조용하다고 말함", f == TeslaBus.Found.Silent && TeslaBus.say(f)!!.contains("깨우고") && at > 0, f)
        }
        listen(FakeTesla.Kind.Y2021, setOf("tire"), chassis = true) { _, _, s -> check("테슬라: 섀시 통신선까지 이어진 케이블이면 공기압과 조향·브레이크 경고도 읽음", s.v("tp_rr") == 2.2 && s.heard.containsAll(TeslaAlerts.CHASSIS) && "EPAS3P" !in s.heard && TeslaCheck.otherLine(s).isEmpty(), s.heard) }
        listen(FakeTesla.Kind.M3OLD, emptySet(), chassis = true) { _, _, s -> check("테슬라: 옛 소프트웨어(2019)의 자리도 읽음", abs(s.v("full_kwh")!! - 72.4) < 0.11 && s.v("dcdc_v")!! in 13.6..13.8 && s.v("tp_rr")!! > 2.8 && s.v("r_stator") == 52.0 && s.v("buffer_kwh") == 3.5, s.values.mapValues { it.value.v ?: it.value.s }) }
        listen(FakeTesla.Kind.M3LFP, setOf("cell")) { _, _, s -> check("테슬라: 인산철 106셀은 더 엄한 기준으로 봄", s.cells.size == 106 && TeslaCheck.lfp(s) == true && TeslaCheck.look(s).any { it.level == 3 && "셀 전압" in it.title }, listOf(s.cells.size, TeslaCheck.lfp(s))) }
        listen(FakeTesla.Kind.S2016, setOf("cell")) { _, t, s -> check("테슬라: 모델 S(2016)도 셀·용량·온도를 읽음", s.body == TeslaCan.Body.SX && s.cells.size == 96 && abs(s.v("full_kwh")!! - 72.6) < 0.01 && s.v("bat_max")!! in 22.0..23.0 && s.s("vin") == t.kind.vin && abs(s.v("pack_a")!! - 1.6) < 1, s.values.mapValues { it.value.v ?: it.value.s }) }
        // 느린 클론: 번호를 하나씩 골라 들어요
        val t = FakeTesla(FakeTesla.Kind.Y2021, stn = false, pace = 5); val e = ElmConnection(t); AdapterCalibrator(e).run("검사", findCar = false); val b = TeslaBus(e, clock = quick); b.open(); b.sweep(setOf(TeslaItems.BATTERY))
        check("테슬라: 클론 진단기로도 배터리를 다 읽음", !b.fast && b.snap().cells.size == 96 && b.snap().v("iso") == 2460.0 && b.snap().v("pack_v")!! in 366.0..370.0, b.snap().values.keys)
    }

    private fun judge(check: (String, Boolean, Any?) -> Unit) {
        listen(FakeTesla.Kind.Y2021, setOf("cell", "tire", "lv")) { _, _, s ->
            val ses = DiagSession(Collector.tesla(s, "모델 Y")); val bat = ses.all().firstOrNull { v -> v.problem.families.any { it.id == "hvbat" } }
            check("테슬라: 약한 셀을 배터리 문제로 세우고 셀을 첫째로 봄", bat?.top?.id == "hvcell" && bat.top.p > 0.6, ses.all().map { it.problem.title to it.top.name })
            check("테슬라: 고전압 배선을 흔들거나 재라고 하지 않음", bat!!.tests.none { it.test.id.substringBefore('@') in setOf("wiggle", "supply", "wire_ohm", "ecu_pin", "sensor_swap") } && bat.tests.none { it.test.id == "hv_cells" }, bat.tests.map { it.test.id })
            check("테슬라: 공기압은 센서 고장이 아니라 새는 것부터 봄", ses.all().first { v -> v.problem.codes.any { it.code == "VCSEC_a221" } }.top.id == "tleak", null)
            check("테슬라: 알림뿐인 번호는 문제로 세우지 않음", ses.all().flatMap { it.problem.codes }.none { it.code in setOf("DI_a166", "UI_a001", "VCFRONT_a174") }, null)
            check("테슬라: 시동·발전기·엔진 회전수 시험은 안 권함", ses.all().flatMap { it.tests }.none { it.test.rpm != null || it.test.id in setOf("crank_volt", "alt_out", "belt_look", "clear_back") }, ses.all().flatMap { it.tests }.map { it.test.id })
            val r = TeslaCheck.report(s, 0, 1.0); check("테슬라: 검색 결과 모양", r.faultCount == 3 && r.okCount >= 10 && r.vin == s.s("vin") && r.systems.first { it.tx == "BMS" }.dtcs.any { it.full == "BMS_a064" && it.state() == "현재" } && !r.silent, r.toMap())
            check("테슬라: 안 들리는 곳과 못 들은 곳을 결과에서 빼지 않음", r.missed.isEmpty() && r.silentCount == 3 && r.systems.first { it.tx == "ESP" }.note == TeslaCheck.OTHER_LINE && s.copy(heard = s.heard - "BMS").let { q -> TeslaCheck.report(q, 0, 1.0).missed == listOf("배터리 제어기") && Collector.tesla(q, "").missed == listOf("배터리 제어기") }, r.systems.map { "${it.tx} ${it.state}" })
        }
        listen(FakeTesla.Kind.Y2021, setOf("iso", "weld", "hvil", "coolant", "pump", "dcdc")) { _, _, s ->
            val l = TeslaCheck.look(s); check("테슬라: 위험한 것이 맨 앞에", l.takeWhile { it.level == 3 }.size >= 4 && l.any { "절연" in it.title && it.level == 3 } && l.any { "릴레이가 붙음" in it.title }, l.map { "${it.level} ${it.title}" })
            val ses = DiagSession(Collector.tesla(s, "모델 Y")); check("테슬라: 절연 문제는 운행 금지", ses.all().any { v -> v.problem.families.any { it.id == "hviso" } && ses.kb.drive(v.problem.families.map { it.id })?.level == "stop" }, null)
        }
        // 고장을 하나씩만 넣어 첫 원인과 할 일을 봐요
        val first = mapOf("cell" to "hvcell", "iso" to "hviso", "lv" to "hvsupply", "dcdc" to "hvsupply", "coolant" to "hvcool", "tire" to "tleak", "weld" to "hvcont", "hvil" to "hvil", "pump" to "_act")
        val got = first.keys.associateWith { f -> var r: Pair<String, List<String>> = "" to emptyList(); listen(FakeTesla.Kind.Y2021, setOf(f)) { _, _, s -> val x = DiagSession(Collector.tesla(s, "모델 Y")); r = x.all().first().top.id to x.all().flatMap { v -> v.tests.map { it.test.id } } }; r }
        check("테슬라: 고장 하나하나의 첫 원인이 맞고 다음 할 일이 있음", first.all { (f, c) -> got.getValue(f).let { it.first == c && it.second.isNotEmpty() } }, got.map { "${it.key} ${it.value.first} ${it.value.second.size}" })
        check("테슬라: 위험한 것이 떠 있으면 끝까지 충전해 보라고 하지 않음", "hv_balance" in got.getValue("cell").second && "hv_balance" !in got.getValue("weld").second, got.getValue("weld").second)
        // 표시는 까닭이 된 값에만: 바람 빠진 바퀴가 아닌 바퀴에 '이상'이 붙으면 안 돼요
        val marks = mapOf("tire" to setOf("tp_rr"), "cell" to setOf("cell_diff"), "iso" to setOf("iso"), "coolant" to setOf("cool_level"), "pump" to setOf("flow_bat"), "hvil" to setOf("hvil"), "weld" to setOf("contactor", "bms"))
        val seen = marks.keys.associateWith { f -> var r = emptySet<String>(); listen(FakeTesla.Kind.Y2021, setOf(f), chassis = true) { _, _, s -> r = TeslaCheck.byValue(TeslaCheck.look(s)).filterValues { it.level > 0 }.keys.filter { it in TeslaItems.BY }.toSet() }; r }
        check("테슬라: 이상 표시가 까닭이 된 값에만 붙음", seen == marks, seen)
        val flat = TeslaSnap(TeslaCan.Body.M3, mapOf("tp_fl" to TVal(2.5), "tp_fr" to TVal(2.9), "tp_rl" to TVal(1.4), "tp_rr" to TVal(1.9))).let { TeslaCheck.look(it) }
        check("테슬라: 여러 바퀴가 낮으면 정도마다 나눠 말함", flat.map { it.level to it.keys } == listOf(2 to listOf("tp_rl", "tp_rr"), 1 to listOf("tp_fl")) && "뒤 왼쪽 1.40" in flat[0].detail && "앞 왼쪽 2.50" in flat[1].detail, flat)
        val calm = TeslaSnap(TeslaCan.Body.M3, mapOf("cell_diff" to TVal(9.0), "cell_max" to TVal(3.85), "cell_min" to TVal(3.841), "soc" to TVal(62.0), "pack_a" to TVal(1.0), "iso" to TVal(3000.0), "lv_v" to TVal(13.6), "dcdc" to TVal(s = "작동 중")))
        check("테슬라: 멀쩡한 차는 문제가 없음", TeslaCheck.look(calm).none { it.level > 0 } && DiagSession(Collector.tesla(calm, "")).problems.isEmpty(), TeslaCheck.look(calm).filter { it.level > 0 }.map { it.title })
        val drive = calm.copy(values = calm.values + mapOf("cell_diff" to TVal(56.0), "pack_a" to TVal(80.0), "speed" to TVal(60.0))); check("테슬라: 달리는 중의 셀 차이는 고장이라 하지 않음", TeslaCheck.look(drive).none { it.level > 0 }, null)
        val li = calm.copy(values = calm.values + mapOf("lv_v" to TVal(15.6))); check("테슬라: 16V 리튬 배터리를 과충전으로 보지 않음", TeslaCheck.look(li).none { it.level > 0 } && TeslaCheck.lithium12(li), null)
    }

    private fun cars(check: (String, Boolean, Any?) -> Unit) {
        fun w(m: String, y: Int?, g: String = "") = TeslaCars.ways(VehicleRecord("t", brand = Brand.TESLA, model = m, year = y, generation = g))
        check("테슬라: 연식마다 케이블이 다름", "26핀" in w("모델 Y", 2022).plug!! && "26핀" in w("모델 3", 2021).plug!! && "옛 20핀" in w("모델 3", 2018).plug!! && "주니퍼" in w("모델 Y", 2026).plug!! && "하이랜드" in w("모델 3", 2024).plug!! && "2021년 이후" in w("모델 S", 2023).plug!! && "2015년 9월~" in w("모델 X", 2018).plug!!, w("모델 Y", 2022))
        check("테슬라: 중간에 바뀐 연식은 두 가지를 함께 말함", listOf(w("모델 3", 2023), w("모델 Y", 2025)).all { "새 모델 전용" in it.plug!! && "26핀" in it.plug!! } && "20핀이라" in w("모델 3", 2019).where!!, w("모델 3", 2023))
        check("테슬라: 블루투스가 안 되는 차를 앎", w("모델 S", 2017).key == false && w("모델 X", 2020).key == false && w("모델 S", 2021).key == null && w("모델 S", 2022).key == true && w("모델 3", 2018).key == true && w("사이버트럭", 2024).let { it.key == true && it.plug == null } && w("로드스터", 2010).key == false, null)
        check("테슬라: 경고 번호는 옛 S·X 만 빠짐", !w("모델 S", 2018).alerts && w("모델 S", 2023).alerts && w("모델 3", 2020).alerts && w("", null).alerts, null)
        check("테슬라: 차대번호로 차종을 앎", TeslaCars.modelOf("5YJ3E1EA0JF000000") == "모델 3" && TeslaCars.modelOf("LRWYGCEK0PC000000") == "모델 Y" && TeslaCars.modelOf("5YJSA1E20FF000000") == "모델 S" && TeslaCars.modelOf("KMHLM41ABRU000000") == null, listOf("5YJ3E1EA0JF000000", "LRWYGCEK0PC000000").map { TeslaCars.modelOf(it) })
        val t = VehicleRecord("t", brand = Brand.TESLA, model = "모델 Y", year = 2022, fuel = "전기"); val k = VehicleRecord("k", brand = Brand.HYUNDAI, model = "아반떼", year = 2021, fuel = "휘발유")
        check("테슬라: 되는 화면과 안 되는 화면", Fit.tool("tesla", t).level == Fit.Level.YES && Fit.tool("tesla", k).level == Fit.Level.NO && listOf("obd", "actuator", "special", "ecuinfo", "trip").all { Fit.tool(it, t).level == Fit.Level.NO } && Fit.tool("obd", k).level != Fit.Level.NO, null)
    }

    private fun ask(check: (String, Boolean, Any?) -> Unit) {
        listen(FakeTesla.Kind.Y2021, setOf("cell", "tire", "lv"), chassis = true) { _, _, s ->
            fun q(t: String) = TeslaAsk.read(t, Router.route(t)?.need, s)
            val html = ReportHtml.render(TeslaCheck.report(s, 0, 1.0).toMap() + mapOf("tesla" to TeslaCheck.brief(s)), "모델 Y"); check("테슬라: 리포트에 배터리 점검이 들어가고 표준 OBD 말은 안 나옴", "배터리 건강 88.2%" in html && "BMS_a064" in html && "고장 경고가 뜬 제어기 3" in html && "표준 OBD" !in html && "지금 실패" !in html, html.substringAfter("</style>").take(1500))
            check("테슬라에 묻기: 공기압만 골라 답함", q("타이어 공기압 얼마야?").let { r -> r != null && "뒤 오른쪽" in r.verdict && r.rows.size >= 4 && r.rows.none { "셀" in it.name } }, q("타이어 공기압 얼마야?"))
            check("테슬라에 묻기: 배터리", q("배터리 괜찮아?").let { r -> r != null && "셀 전압이 벌어짐" in r.verdict && r.rows.any { it.name == "배터리 건강" } }, q("배터리 괜찮아?")?.verdict)
            check("테슬라에 묻기: 경고", q("경고등 뭐 떠 있어?").let { r -> r != null && r.verdict == "떠 있는 경고 4개" && r.rows.any { it.name == "BMS_a064" } }, q("경고등 뭐 떠 있어?"))
            check("테슬라에 묻기: 번호의 뜻", Router.route("BMS_a035 뭐야?").let { it?.need == Need.CODE && it.codes == listOf("BMS_a035") } && Router.route("bms a35 뭐야")?.codes == listOf("BMS_a035") && Reads.run(null, Router.route("vcfront_a183 뜻이 뭐야?")!!)!!.verdict.contains("저전압 배터리"), Router.route("BMS_a035 뭐야?"))
            check("테슬라에 묻기: 엔진 차 항목은 없다고 말함", q("정기검사 통과돼?")!!.verdict == "테슬라에는 없는 항목이에요" && q("브레이크 패드 어떻게 갈아?") == null, q("정기검사 통과돼?"))
            check("테슬라에 묻기: 차 상태를 물으면 진단으로", TeslaAsk.read("차 상태 봐 줘", Need.DIAGNOSE, s) == null, null)
        }
        val ble = TeslaSnap().plus(mapOf("soc" to TVal(62.0, ble = true), "tp_fl" to TVal(2.9, ble = true)))
        check("테슬라에 묻기: 블루투스로 안 나오는 값은 케이블을 권함", "어댑터 케이블" in TeslaAsk.read("12V 전압 괜찮아?", Need.BATTERY, ble)!!.verdict && TeslaAsk.read("배터리 괜찮아?", Need.BATTERY, TeslaSnap())!!.verdict == TeslaAsk.NONE, TeslaAsk.read("12V 전압 괜찮아?", Need.BATTERY, ble))
        // 못 본 것까지 괜찮다고 하지 않기
        listen(FakeTesla.Kind.Y2021, emptySet()) { _, _, s -> val air = TeslaAsk.read("타이어 공기압 얼마야?", Need.SENSORS, s)!!.verdict; val on = TeslaAsk.read("경고 있어?", Need.CODES, s)!!.verdict
            check("테슬라에 묻기: 보통 케이블로는 공기압과 조향·브레이크 경고를 못 본다고 말함", "블루투스로 연결" in air && "떠 있는 경고가 없어요" in on && "이 케이블로 안 들리는 제어기: 자세 제어·ABS, 브레이크 부스터, 조향 보조" in on && "못 들은" !in on, listOf(air, on)) }
        check("테슬라에 묻기: 블루투스로만 본 배터리는 못 본 것을 함께 말함", TeslaAsk.read("배터리 괜찮아?", Need.BATTERY, ble)!!.verdict.let { "셀 전압" in it && "어댑터 케이블" in it } && "경고 번호는" in TeslaAsk.read("뭐 이상한 거 있어?", Need.SENSORS, ble)!!.verdict, TeslaAsk.read("배터리 괜찮아?", Need.BATTERY, ble))
        val ok = TeslaSnap(TeslaCan.Body.M3, mapOf("lv_v" to TVal(13.6), "soc" to TVal(62.0), "cell_diff" to TVal(9.0)), alertsAt = 1L, heard = setOf("BMS"))
        check("테슬라에 묻기: 값이 멀쩡해도 자가 시험과 경고를 빠뜨리지 않음", "합선" in TeslaAsk.read("12V 배터리 괜찮아?", Need.BATTERY, ok.copy(flags = setOf("lv_short")))!!.verdict && TeslaAsk.read("배터리 괜찮아?", Need.BATTERY, ok.copy(alerts = listOf(TeslaCheck.alertOf("BMS_a151")!!)))!!.let { "BMS_a151" in it.verdict && it.rows.first().name == "BMS_a151" }, TeslaAsk.read("배터리 괜찮아?", Need.BATTERY, ok))
        check("테슬라에 묻기: 못 들은 제어기가 있으면 경고가 없다고만 하지 않음", TeslaAsk.read("경고 있어?", Need.CODES, ok)!!.verdict.let { "못 들은 제어기" in it && "앞 차체 제어기" in it }, TeslaAsk.read("경고 있어?", Need.CODES, ok)?.verdict)
        val ev = EngineKind.EV; val says = mapOf("충전이 자꾸 끊겨요" to "s_evcharge", "아침에 차가 안 켜져요" to "s_evon", "겨울 되니 주행거리가 확 줄었어요" to "s_evrange", "밟아도 힘이 없어요" to "s_evpower", "브레이크 밟을 때 떨려요" to "s_brakeshake", "전비가 나빠졌어요" to "s_evrange")
        check("전기차: 손님 말을 전기차 증상으로 알아들음", says.all { (q, id) -> Router.symptomOf(q, kind = ev)?.id == id }, says.keys.map { it to Router.symptomOf(it, kind = ev)?.id })
        check("전기차: 엔진 증상은 안 물어보고, 엔진 차에는 전기차 증상이 안 섞임", Kb.default.symptomsFor(ev).map { it.id }.let { l -> l.none { it in setOf("s_nocrank", "s_nostart", "s_black", "s_white", "s_blue", "s_shift", "s_idleshake", "s_enginenoise") } && l.containsAll(listOf("s_evon", "s_evcharge", "s_evrange", "s_evpower", "s_battery")) } && Router.symptomOf("밟아도 힘이 없어요", kind = EngineKind.GASOLINE)?.id == "s_lowpower" && Kb.default.symptomsFor(EngineKind.HYBRID).none { it.id.startsWith("s_ev") }, Kb.default.symptomsFor(ev).map { it.id })
    }

    /** 기록 보내기에 차대번호가 남지 않게 */
    private fun leak(check: (String, Boolean, Any?) -> Unit) {
        val vin = "LRWYGCEK5MC123456"; fun hx(s: String) = s.map { "%02X".format(it.code) }.joinToString("")
        val m3 = listOf("12-25 10:00:00.000  << 3줄 40510" + "00000000" + hx(vin.take(3)) + " | 40511" + hx(vin.substring(3, 10)) + " | 40512" + hx(vin.takeLast(7)), "12-25 10:00:00.100  << 1줄 40512" + hx(vin.takeLast(7)), "12-25 10:00:01.000  << 1줄 508 01 " + vin.substring(7, 14).map { "%02X".format(it.code) }.joinToString(" "), "12-25 10:00:01.000  << 1줄 50802" + hx(vin.takeLast(3)) + "00000000")
        val out = Outgoing.cleanLog(m3 + "12-25 10:00:02.000  << 1줄 1324CE8C80000FF0F")
        check("기록: 테슬라가 늘 내보내는 차대번호의 뒤를 가림", out.take(4).none { hx("123456") in it.replace(" ", "") || hx("456") in it.replace(" ", "") } && out[4].endsWith("1324CE8C80000FF0F") && out[0].contains("40512**************"), out)
    }

    private fun words(check: (String, Boolean, Any?) -> Unit) {
        val old = DtcText.brand
        try { DtcText.brand = { Brand.TESLA }; val kb = Kb.default; val fams = listOf("hvbat", "hviso", "hvrelay", "hvcoolf", "ecpump", "ecomp", "ldc", "charge", "motorinv", "tlow")
            val all = fams.flatMap { f -> val x = kb.byId.getValue(f); listOf(x.title, x.desc, x.target) + x.causes.keys.mapNotNull { kb.causes[it] }.flatMap { listOf(it.name, it.how, it.why, it.fix, it.after) } + kb.tests.filter { f in it.families }.flatMap { t -> listOf(t.title, t.how) + t.outcomes.map { it.label } } }
            val bad = all.filter { Regex("ICCU|LDC|안전 플러그|READY|레디|하이브리드").containsMatchIn(it) }.distinct(); check("테슬라: 다른 차 부품 이름과 고전압 차단 방법을 그대로 쓰지 않음", bad.isEmpty() && kb.byId.getValue("ldc").title == "저전압 충전(DC-DC)", bad)
        } finally { DtcText.brand = old }
        check("테슬라: 다른 차에는 원래 말 그대로", "ICCU" in Kb.default.byId.getValue("ldc").title, null)
    }

    private fun guard(check: (String, Boolean, Any?) -> Unit) {
        val t = FakeTesla(FakeTesla.Kind.Y2021, pace = 5); val e = ElmConnection(t); AdapterCalibrator(e).run("검사", findCar = false); e.listenOnly = true
        val said = listOf("0100", "03", "04", "22F190", "10 03", "3E00").map { c -> runCatching { e.command(c) }.exceptionOrNull()?.message }
        check("테슬라: 묻는 명령은 어느 화면이 보내도 막힘", said.all { it == ElmConnection.LISTEN_ONLY } && runCatching { e.command("ATRV") }.isSuccess && t.sent == 0, said)
        val b = TeslaBus(e, clock = quick); check("테슬라: 막아 둔 채로도 듣기는 됨", b.open() is TeslaBus.Found.Tesla && b.sweep(setOf(TeslaItems.BATTERY)).let { b.snap().v("soc") != null } && t.sent == 0, null)
        // 차종을 안 고른 차에서 잠깐 들어 보기: 테슬라가 아니면 진단기를 그대로 돌려줘요
        val n = ElmConnection(FakeElm327()); AdapterCalibrator(n).run("검사"); val q = TeslaBus(n, clock = quick); val f = q.open(quick = true); q.close()
        check("테슬라: 다른 차를 테슬라로 보지 않고, 듣고 나서도 평소처럼 통신함", f == TeslaBus.Found.Silent && runCatching { ObdService(n).supportedPids().isNotEmpty() }.getOrDefault(false), f)
    }
}

/** TeslaTest 만 따로 돌리는 개발용 실행기 */
object TeslaMain { @JvmStatic fun main(a: Array<String>) { var bad = 0; val t = System.currentTimeMillis(); TeslaTest.run { n, ok, i -> println((if (ok) "  ok   " else "  FAIL ") + n + if (ok) "" else " — $i"); if (!ok) bad++ }; println((if (bad == 0) "ALL OK" else "$bad FAIL") + " ${System.currentTimeMillis() - t}ms"); System.exit(if (bad == 0) 0 else 1) } }
