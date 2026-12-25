package dev.semanti.scan.core

import dev.semanti.scan.core.diag.Answer
import dev.semanti.scan.core.diag.CodeFact
import dev.semanti.scan.core.diag.DiagSession
import dev.semanti.scan.core.diag.Facts
import dev.semanti.scan.core.diag.Kb
import dev.semanti.scan.core.diag.Plain
import dev.semanti.scan.core.diag.Plain.Urgency
import dev.semanti.scan.core.diag.Stat
import dev.semanti.scan.core.obd.DtcText
import dev.semanti.scan.core.obd.EngineGuess
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.vehicle.Brand

/** 일반인용 말: 빠진 말이 없고, 급한 정도가 진단 지식과 같고, 못 읽은 것을 '이상 없음'이라고 하지 않는지 */
object PlainTest {
    private fun st(v: Double) = Stat(20, v, v, v, 0.0)
    private val warm = mapOf("rpm" to st(750.0), "coolant" to st(90.0), "ecu_voltage" to st(14.1), "stft1" to st(1.0), "ltft1" to st(2.0))
    private fun code(c: String, state: String = "현재", system: String = "엔진 ECM") = CodeFact(c, c, state, "7E0", system, DtcText.describe(c))
    private fun facts(vararg c: CodeFact, kind: EngineKind = EngineKind.GASOLINE, idle: Map<String, Stat> = warm, missed: List<String> = emptyList(), symptom: String? = null) =
        Facts(vehicle = "기아 K5", engine = EngineGuess(kind, "x"), codes = c.toList(), idle = idle, answered = setOf("7E0"), missed = missed, symptom = symptom)

    fun run(ok: (String, Boolean, Any?) -> Unit) {
        println("== 일반인용 말")
        val kb = Kb.default; val p = Plain.default; val was = DtcText.brand; DtcText.brand = { Brand.KIA }
        try {
            ok("모든 고장·증상·원인에 쉬운 말이 있고 어려운 말이 없음", p.problems(kb).isEmpty(), p.problems(kb).take(12))
            fun rep(f: Facts) = p.report(DiagSession(f))
            rep(facts(code("P0300"), code("P0171", "대기"), code("C1611", "과거", "ABS"))).let { r ->
                ok("실화: 빨리 고쳐야 하고, 깜빡이면 세우라고 함", r.urgency == Urgency.SOON && r.cards.first().title == "엔진이 고르게 돌지 않아요" && "깜빡" in r.text && "세우" in r.text, "${r.urgency} ${r.cards.map { it.title }} ${r.text}")
                ok("지나간 코드는 따로 모으고 급하다고 하지 않음", r.old.size == 1 && r.old.first().codes.single().code == "C1611" && r.cards.none { it.old }, r.old.map { it.title })
                ok("의심되는 곳은 쉬운 이름과 수리 크기로", r.cards.first().suspects.let { l -> l.isNotEmpty() && l.size <= 3 && l.all { it.part.text.isNotBlank() && it.part.size in 0..3 } }, r.cards.first().suspects.map { it.part.name to it.level })
            }
            rep(facts(code("P0420"), code("P0217"))).let { r -> ok("제일 급한 것이 맨 앞: 과열이면 타지 말라고 함", r.urgency == Urgency.STOP && r.title == "지금 타지 마세요" && r.cards.first().codes.single().code == "P0217" && r.cards.last().urgency == Urgency.OK, r.cards.map { it.title to it.urgency }) }
            rep(facts(code("P0455"))).let { r -> ok("주유구 캡부터 잠가 보라고 함", r.urgency == Urgency.OK && r.cards.single().tries.any { "주유구 캡" in it.text }, r.cards.single().tries.map { it.text }) }
            rep(facts()).let { r -> ok("고장이 없으면 없다고", r.urgency == Urgency.CLEAR && r.cards.isEmpty(), r.text) }
            rep(facts(missed = listOf("브레이크 ABS"))).let { r -> ok("못 읽은 곳이 있으면 '고장이 없어요'로 끝내지 않음", r.urgency == Urgency.CHECK && "못 읽은" in r.text && r.title == "읽은 곳에는 고장이 없어요", "${r.title} ${r.text}") }
            rep(facts(idle = emptyMap())).let { r -> ok("센서를 못 읽었으면 엔진 상태는 모른다고 함", r.urgency == Urgency.CHECK && "몰라요" in r.text, r.text) }
            rep(facts(idle = mapOf("rpm" to st(0.0), "ecu_voltage" to st(12.4)))).let { r -> ok("시동을 끈 채면 그렇다고 함", "시동을 끈 채" in r.text, r.text) }
            rep(Facts()).let { r -> ok("읽은 것이 없으면 아직 모른다고 함", r.urgency == Urgency.UNKNOWN && r.cards.isEmpty(), r.title) }
            rep(facts(code("P1ZZZ"))).let { r -> ok("모르는 코드도 어느 쪽인지 말하고 정비소로 보냄", r.cards.single().let { it.urgency == Urgency.CHECK && it.title.endsWith("고장 기록이 있어요") }, r.cards.map { it.title to it.text }) }
            // 확인하고 답하면 의심이 좁혀져요. 일반인용에 나오는 확인은 부품을 빼는 일이 아니어야 해요
            val s = DiagSession(facts(code("P0301"))); val v = s.view(s.problems.first().id)
            ok("일반인용 확인은 앱이 재거나 보고 답하는 것만", p.next(v, 9).let { l -> l.isNotEmpty() && l.none { it.first.test.id in setOf("coil_swap", "plug_look", "comp_test", "leak_spray") } }, p.next(v, 9).map { it.first.test.id })
            ok("정비소에 할 말: 코드와 의심, 먼저 할 확인", p.ask(v, p.card(s, v)).let { "P0301" in it && "점화코일" in it && "바꾸기 전에" in it }, p.ask(v, p.card(s, v)))
            val done = s.answer(Answer(s.problems.first().id, "coil_swap", "o0")).let { it to it.view(it.problems.first().id) }
            ok("확인이 끝나면 확인됐다고 함", p.card(done.first, done.second).let { it.settled && it.suspects.first().level == "확인됐어요" } && "확인됐어요" in p.ask(done.second, p.card(done.first, done.second)), p.ask(done.second, p.card(done.first, done.second)))
            ok("정비사에게 보여 줄 글: 코드 · 상태 · 의심 · 못 읽은 곳", p.shopNote(DiagSession(facts(code("P0301"), code("C1611", "과거", "ABS"), missed = listOf("에어백"))), "기아 K5 2021", 52_000, "2026-12-25").let { "P0301(현재, 엔진 ECM)" in it && "지나간 코드: C1611" in it && "못 읽은 곳: 에어백" in it && "52,000km" in it }, null)
            // 지난 점검과 지금 상태
            fun past(f: Facts) = p.past(dev.semanti.scan.core.json.Json.parse(dev.semanti.scan.core.json.Json.stringify(linkedMapOf<String, Any?>("id" to 5L, "at" to 5L, "car" to "기아 K5") + DiagSession(f).toMap())).let { (it as Map<*, *>).mapKeys { e -> e.key.toString() } })
            past(facts(code("P0300"), code("P0420"), code("C1611", "과거", "ABS"))).let { x -> ok("지난 점검: 제일 급한 것과 개수, 지나간 코드는 빼고", x.urgency == Urgency.SOON && x.title == "엔진이 고르게 돌지 않아요 외 1가지" && x.found.size == 2 && x.found.first().second == "P0300", "${x.urgency} ${x.title} ${x.found}") }
            ok("지난 점검: 고장이 없던 날과 못 읽은 날", past(facts()).urgency == Urgency.CLEAR && past(facts(missed = listOf("ABS"))).urgency == Urgency.CHECK && past(Facts()).urgency == Urgency.UNKNOWN, null)
            ok("지금 상태: 과열은 세우라 하고, 시동을 껐을 때와 걸었을 때의 전압을 가림", p.now("coolant", 118.0, true)!!.let { it.urgency == Urgency.STOP && "세우" in it.text } && p.now("coolant", 90.0, true)!!.urgency == Urgency.OK && p.now("ecu_voltage", 12.5, false)!!.urgency == Urgency.OK && p.now("ecu_voltage", 12.3, true)!!.urgency == Urgency.SOON && p.now("ecu_voltage", 27.8, true, 2.0)!!.urgency == Urgency.OK && Plain.NOW.all { p.now(it, 50.0, true) != null }, null)
            // 배터리 점검: 시험의 판정이 어떻게 나와도 쉬운 말 하나로 모아져야 해요
            fun volts(rest: Double, crank: Double, run: Double, started: Boolean? = true) = p.battery(dev.semanti.scan.core.obd.BatteryTest.analyze((0..60).map { i -> val t = i * 200L; t to if (t < 4000) rest else if (t < 5000) crank else run }, started).findings)
            ok("배터리 점검: 멀쩡함 · 약함 · 충전 안 됨 · 충전 과다 · 안 걸림을 가림", volts(12.7, 10.6, 14.2).let { it.urgency == Urgency.CLEAR && it.rows.size == 3 && it.rows.all { r -> r.urgency == Urgency.OK } } && volts(12.5, 8.9, 14.2).let { it.urgency == Urgency.SOON && "약해요" in it.title } &&
                volts(12.4, 10.2, 11.9).let { it.urgency == Urgency.SOON && it.title == "충전이 안 돼요" } && volts(12.6, 10.4, 15.6).title == "충전이 너무 세요" && volts(12.6, 10.4, 12.3, false).let { "시동이 안 걸렸어요" in it.title } && volts(12.7, 12.6, 12.7).urgency == Urgency.UNKNOWN,
                listOf(volts(12.7, 10.6, 14.2), volts(12.5, 8.9, 14.2), volts(12.4, 10.2, 11.9), volts(12.6, 10.4, 15.6), volts(12.6, 10.4, 12.3, false), volts(12.7, 12.6, 12.7)).map { "${it.urgency} ${it.title} ${it.rows.map { r -> r.name + r.value + r.text }}" })
            ok("배터리 점검: 재다가 진단기가 꺼졌으면 약하다고 하고 잰 값처럼 보이지 않게", p.battery(dev.semanti.scan.core.obd.BatteryTest.analyze((0..12).map { it * 200L to if (it < 10) 12.4 else 11.2 }, null, true).findings).let { it.urgency == Urgency.CHECK && it.rows.any { r -> r.key == "crank" && (r.value.isBlank() || "아래" in r.value) } }, null)
            // 묻는 말
            ok("타도 되냐는 말에는 급한 정도로, 코드에는 쉬운 뜻으로 답함", p.reply("이대로 타도 돼?", s, v)!!.let { it.startsWith("빨리 고쳐야 해요") } && p.reply("P0420 뭐야?", null, null)!!.let { "P0420" in it && "급한 고장은 아니에요" in it } && p.reply("수리비 얼마나 나와?", s, v)!!.let { "앱이 알 수 없어요" in it && "점화코일" in it }, listOf(p.reply("이대로 타도 돼?", s, v), p.reply("P0420 뭐야?", null, null)))
            ok("정비소에 뭐라고 할지, 직접 할 수 있는지, 무엇부터 볼지", "P0301" in p.reply("정비소 가서 뭐라고 해?", s, v)!! && p.reply("내가 직접 고칠 수 있어?", s, v)!!.isNotBlank() && p.reply("뭐부터 하면 돼?", s, v)!!.isNotBlank() && p.reply("점화코일이 뭐야?", null, null)!!.contains("점화코일"), listOf(p.reply("뭐부터 하면 돼?", s, v), p.reply("점화코일이 뭐야?", null, null)))
            fun faq(q: String, checked: Boolean = false, ev: Boolean = false) = p.faq(q, checked, ev)
            ok("전기차에는 엔진오일 · 점프 · 배터리 수명을 다르게 답함", "엔진오일이 없어요" in faq("엔진오일 언제 갈아야 해?", ev = true)!!.answer && "8~10년" in faq("배터리 수명 얼마나 돼?", ev = true)!!.answer && "3~5년" in faq("배터리 수명 얼마나 돼?")!!.answer && "다른 차를 살려 주면 안" in faq("점프 어떻게 해?", ev = true)!!.answer && "119" in faq("차에 불이 났어요", ev = true)!!.answer && "섞지 말고" in faq("냉각수에 물 넣어도 돼?", ev = true)!!.answer, listOf("엔진오일 언제 갈아야 해?", "배터리 수명 얼마나 돼?").map { faq(it, ev = true)?.answer })
            ok("다칠 수 있는 일은 급한 답: 불 · 연기 · 냄새 · 브레이크 · 빨간 경고등 · 혼유", mapOf("차에 불이 났어요" to "119", "엔진에서 연기가 나요" to "내려서", "타는 냄새가 나요" to "세우고", "브레이크가 안 들어요" to "타지 마세요", "브레이크가 갑자기 안 잡혀요" to "타지 마세요", "빨간 경고등 켜졌어요" to "세우라는", "엔진오일 경고등 떴어요" to "시동을 끄세요", "엔진 경고등이 깜빡여요" to "세우세요",
                "휘발유차에 경유 넣었어요" to "시동을 걸지", "차가 물에 잠겼어요" to "시동을 걸지", "고속도로에서 차가 멈췄어요" to "1588-2504", "급발진하면 어떻게 해?" to "두 발로").all { (q, a) -> listOf(true, false).all { c -> faq(q, c)?.let { it.urgent && a in it.answer } == true } }, listOf("차에 불이 났어요", "브레이크가 안 들어요").map { faq(it)?.answer })
            ok("비슷한 말에 급한 답을 하지 않음", listOf("전조등 불이 나갔어요", "브레이크등이 안 들어와요", "브레이크 밟으면 소리나요", "검은 연기가 나요", "기름을 많이 먹어요", "엔진오일이 자꾸 줄어요", "신호 대기 중에 멈춰 있으면 떨려요", "휘발유차에 고급휘발유 넣어도 돼?", "정비소 가서 뭐라고 말해?", "시동이 안 걸려요", "배터리가 자꾸 방전돼요").all { faq(it) == null },
                listOf("전조등 불이 나갔어요", "브레이크등이 안 들어와요", "검은 연기가 나요").map { faq(it)?.answer })
            ok("자주 묻는 말: 경고등 색 · 오일 주기 · 공기압 · 점프 · 바가지", mapOf("노란 경고등이 떴어요" to "색부터", "엔진오일 언제 갈아야 해?" to "설명서", "타이어 공기압 몇이 맞아?" to "스티커", "점프 어떻게 해?" to "빨간 선", "정비소에서 바가지 안 쓰려면?" to "견적서", "정비소에서 코일이랑 플러그를 다 갈자는데 그래야 해요?" to "무엇을 보고", "고마워!" to "도움").all { (q, a) -> faq(q)?.let { !it.urgent && a in it.answer } == true } && faq("노란 경고등이 떴어요", true) == null && faq("안녕하세요 시동이 안 걸려요") == null, null)
            ok("점검 결과를 물으면 결과로, 부품을 물으면 그 부품으로", "찾은 문제" in p.reply("지금 고장 뭐 있어?", s, v)!! && p.reply("왜 이런 거야?", s, v)!!.startsWith("엔진이 고르게") && p.reply("점화코일이 뭐야?", s, v)!!.let { "전기를 보내" in it && "의심되는 곳" in it } && "점화코일" in p.reply("부품 뭐 갈아야 돼?", s, v)!! && p.reply("점화코일이 고장 나면 왜 차가 떨려요?", s, v, general = false) == null && "전기를 보내" in p.reply("점화코일이 고장 나면 어떻게 돼?", null, null)!! && p.reply("차에서 덜컹거려요", null, null) == null, listOf("지금 고장 뭐 있어?", "왜 이런 거야?", "점화코일이 뭐야?", "부품 뭐 갈아야 돼?").map { p.reply(it, s, v) })
            ok("낱말 뜻: 무엇인지만 말하고 고장 났다고 하지 않음", mapOf("실린더가 뭐야?" to "연료를 태우는 칸", "서모스탯이 뭐예요?" to "길을 막고", "촉매가 뭐야?" to "나쁜 성분", "엔진오일이 뭐야" to "미끄럽게", "ABS가 뭐야?" to "잠기지 않게", "산소센서가 뭐죠" to "연료 양", "냉각팬이 뭐야?" to "선풍기").all { (q, a) -> p.reply(q, null, null)?.let { a in it && listOf("굳었어요", "모자라거나", "줄었어요").none { w -> w in it } } == true } && p.reply("흡기 매니폴드가 뭐야?", s, v) == null && p.reply("원인이 뭐야?", s, v)!!.startsWith("엔진이 고르게"),
                listOf("흡기 매니폴드가 뭐야?", "실린더가 뭐야?", "서모스탯이 뭐예요?", "촉매가 뭐야?", "엔진오일이 뭐야", "냉각팬이 뭐야?").map { p.reply(it, null, null) })
            // 사람들이 하는 말로 증상을 알아들어야 해요
            val talk = mapOf("시동이 안 걸려요" to "s_nocrank", "시동이 안걸려" to "s_nocrank", "키를 돌려도 반응이 없어" to "s_nocrank", "시동이 잘 안 걸려요" to "s_hardstart", "엔진은 도는데 시동이 안 걸려" to "s_nostart", "브레이크가 안 들어요" to "s_brakesoft", "차에서 덜컹거리는 소리가 나요" to "s_bump", "기어가 안 바뀌어" to "s_shift", "속도가 안 올라가요" to "s_lowpower",
                "머플러에서 까만 연기" to "s_black", "핸들 놓으면 오른쪽으로 가요" to "s_pull", "달리다가 시동이 꺼졌어" to "s_stall", "신호 대기할 때 차가 떨려" to "s_idleshake", "변속할 때 덜컹해요" to "s_shift", "브레이크등이 안 들어와요" to null)
            ok("사람들이 하는 말로 증상을 알아들음", talk.all { (q, id) -> dev.semanti.scan.core.diag.Router.symptomOf(q, kb, EngineKind.GASOLINE)?.id == id } && dev.semanti.scan.core.diag.Router.symptomOf("속도가 안 나", kb, EngineKind.EV)?.id == "s_evpower", talk.map { (q, id) -> q to dev.semanti.scan.core.diag.Router.symptomOf(q, kb, EngineKind.GASOLINE)?.id to id }.filter { it.first.second != it.second })
            ok("경고등을 꺼 달라는 말은 지우기로, 저절로 꺼졌다는 말은 아님", listOf("경고등 끄는 방법", "경고등 좀 꺼 줘", "고장코드 지워 줘").all { dev.semanti.scan.core.diag.Router.route(it)?.need == dev.semanti.scan.core.diag.Need.CLEAR } && dev.semanti.scan.core.diag.Router.route("경고등이 꺼졌어요")?.need != dev.semanti.scan.core.diag.Need.CLEAR, null)
            ok("제조사 코드와 모르는 코드도 쉬운 말", listOf("P1ZZZ", "C1611", "B1346", "U0100").all { p.code(it).title.isNotBlank() } && p.code("P1326", kind = EngineKind.GASOLINE).title.isNotBlank(), listOf("C1611", "B1346", "U0100").map { p.code(it).title })
            // 평소와 달라지기만 한 값에는 고장 이름을 붙이지 않아요
            rep(facts().copy(usual = listOf(dev.semanti.scan.core.diag.Shift("map", "흡기압", 43.0, 32.0, "kPa", true, 3, 27, 1.6, emptyMap(), "map", "높아요"), dev.semanti.scan.core.diag.Shift("throttle", "스로틀 열림", 21.0, 14.0, "%", true, 3, 27, 1.5, emptyMap(), null, "커요")))).let { r ->
                ok("평소와 달라진 값: 무엇이 얼마나 달라졌는지만 말하고 고장이라고 하지 않음", r.urgency == Urgency.CHECK && r.look.size == 2 && r.look.all { it.first.title == "평소와 달라진 값이 있어요" } && r.look[0].let { "공기 압력" in it.first.text && "평소 32" in it.first.text && it.second == "map" }, r.look.map { it.first.title to it.first.text }) }
            // 정기검사 미리 보기
            fun ready(mil: Boolean, left: Int) = listOf(dev.semanti.scan.core.obd.Readiness("7E8", mil, if (mil) 1 else 0, false, (1..5).map { dev.semanti.scan.core.obd.Readiness.Monitor("점검 $it", true, it > left) }))
            fun inspect(mil: Boolean, left: Int, vararg c: String): List<String> { val d = c.map { dev.semanti.scan.core.obd.Dtc(it, kind = dev.semanti.scan.core.obd.Dtc.Kind.STORED) }; val r = ready(mil, left); return p.inspection(dev.semanti.scan.core.obd.Emission.check(r, d), r, d) }
            ok("정기검사: 경고등 · 남은 기록 · 안 끝난 점검을 쉬운 말로", inspect(true, 0, "P0420").let { it.size == 2 && "경고등" in it[0] && "1개" in it[1] } && inspect(false, 3).single().let { "3가지" in it && "며칠" in it } && inspect(false, 0).single().startsWith("경고등이 꺼져"), listOf(inspect(true, 0, "P0420"), inspect(false, 3), inspect(false, 0)))
            // AI: 일반인용이면 말투와 도구가 달라져요
            val host = object : dev.semanti.scan.core.tools.VehicleHost { override val elm: dev.semanti.scan.core.elm.ElmConnection? = null; override val signalSet: dev.semanti.scan.core.vehicle.SignalSet? = null
                override fun connect(): Map<String, Any?> = emptyMap(); override fun status(): Map<String, Any?> = emptyMap(); override val owner = true; override fun diagnose(action: String, a: Map<String, Any?>): Map<String, Any?> = mapOf("problems" to emptyList<Any>()) }
            val reg = dev.semanti.scan.core.tools.DiagnosticTools.build(host, dev.semanti.scan.core.tools.ApprovalGate { _, _, _, _ -> true })
            ok("일반인용: AI 가 부품을 움직이거나 설정을 바꾸려 하면 거절", listOf(reg.call("actuator_run", mapOf("mode08_tid" to "01")), reg.call("special_run", mapOf("id" to "x"))).all { it.isError && "전문가용" in it.text }, reg.call("actuator_run", mapOf("mode08_tid" to "01")).text)
            ok("일반인용: 진단 도구의 결과에 누구에게 말하는지를 붙임", "ordinary car owner" in reg.call("diagnose", mapOf("action" to "state")).text, reg.call("diagnose", mapOf("action" to "state")).text.take(200))
            val easy = dev.semanti.scan.core.diag.Advisor.question(s, v, "이대로 타도 돼?", null, "", 2, owner = true); val pro = dev.semanti.scan.core.diag.Advisor.question(s, v, "이대로 타도 돼?", null, "", 2)
            ok("일반인용 질문: 차 주인에게 하는 말투와 화면에 보여 준 결과를 줌", "차 주인" in easy.system && "[지금 타도 되나] 빨리 고쳐야 해요" in easy.user && "[정비소에서 할 말]" in easy.user && "차 주인" !in pro.system && "[지금 타도 되나]" !in pro.user, easy.user.takeLast(600))
            ok("일반인용 소견과 사진도 쉬운 말로", listOf(1, 2, 4).all { n -> val a = dev.semanti.scan.core.diag.Advisor.opinion(s, v, n, true); "차 주인" in a.system + a.user && "차 주인" !in dev.semanti.scan.core.diag.Advisor.opinion(s, v, n).let { it.system + it.user } } && "차 주인" in dev.semanti.scan.core.diag.Advisor.photo(s, v, "", null, 4, ByteArray(0), true).system, null)
            // 전기차에 오일 막대 이야기를 하지 않아요
            ok("전기차에는 엔진 이야기를 하지 않음", kb.families.filter { it.fuel.ok(EngineKind.EV) }.all { f -> p.card(DiagSession(facts(symptom = f.id, kind = EngineKind.EV)).let { it }, DiagSession(facts(symptom = f.id, kind = EngineKind.EV)).let { x -> x.view(x.problems.first { q -> q.families.any { it.id == f.id } }.id) }).tries.none { "오일" in it.text || "주유" in it.text } }, null)
            // 에어백과 고전압: 두 모드 모두 배선을 흔들거나 재 보라고 하지 않아요
            val bad = listOf("wiggle", "supply", "ecu_pin", "wire_ohm", "sensor_swap"); val danger = kb.families.filter { it.id in dev.semanti.scan.core.diag.Ranker.HANDS_OFF }.mapNotNull { f -> val x = DiagSession(facts(code(f.codes.first().first), kind = if (f.id == "srs") EngineKind.GASOLINE else EngineKind.EV)); x.problems.firstOrNull { q -> q.families.any { it.id == f.id } }?.let { f to x.view(it.id) } }
            ok("에어백·고전압은 배선을 흔들거나 재 보라고 하지 않음", danger.size >= 8 && danger.all { (f, v2) -> v2.tests.none { it.test.id.substringBefore('@') in bad && it.test.id.endsWith("@" + f.id) } && v2.candidates.filter { it.key.endsWith("@" + f.id) && it.id != "_ecu" && it.id != "_soft" }.all { "흔들" !in it.how + it.after && ("자격" in it.how || "3분" in it.how) } }, danger.map { (f, v2) -> f.id to v2.tests.map { it.test.id }.filter { it.substringBefore('@') in bad } })
            // 답을 어떻게 골라도 앱이 멈추지 않아야 해요
            var n = 0; kb.tests.forEach { t -> p.check(t)?.let { c -> t.outcomes.forEach { o -> if (p.answer(t, o).isNotBlank()) n++ }; if (c.answers.isNotEmpty() && c.answers.size != t.outcomes.size) n = -9999 } }; ok("모든 확인의 답에 쉬운 말", n > 100, n)
        } finally { DtcText.brand = was }
    }
}
/** 일반인용 말만 따로 보는 개발용 실행기 */
object PlainMain { @JvmStatic fun main(a: Array<String>) { var bad = 0; PlainTest.run { n, ok, i -> println((if (ok) "  ok   " else "  FAIL ") + n + (if (ok) "" else "  $i")); if (!ok) bad++ }; println("실패 $bad")
    if ("show" in a) for (c in listOf("P0301", "P0420", "P0455", "C1200", "P0217", "B1346", "U0100", "P2002", "P0562")) { val k = if (c == "P2002") EngineKind.DIESEL else EngineKind.GASOLINE; val s = DiagSession(Facts("기아 K5", EngineGuess(k, "x"), codes = listOf(CodeFact(c, c, "현재", "7E0", "엔진", DtcText.describe(c))), answered = setOf("7E0"))); val v = s.all().first(); val x = Plain.default.card(s, v)
        println("\n[$c] ${x.urgency.title} — ${x.title}\n  ${x.text}\n  ${x.ride}"); x.suspects.forEach { println("  · ${it.part.name} (${it.level}, ${it.part.sizeWord}) ${it.part.text}${it.workshop?.let { w -> " [정비업소: $w]" } ?: ""}") }; x.tries.forEach { println("  해 볼 것: ${it.text} ${it.go ?: ""}") }; Plain.default.next(v, 3).forEach { println("  확인: ${it.second.title}") }; println("  말: ${Plain.default.ask(v, x)}") }
    System.exit(if (bad > 0) 1 else 0) } }
