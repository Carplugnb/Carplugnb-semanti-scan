package dev.semanti.scan.core

import dev.semanti.scan.core.diag.*
import dev.semanti.scan.core.elm.AdapterCalibrator
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.obd.*
import dev.semanti.scan.core.sim.FakeElm327

/** 진단 규칙을 글로 뽑아 보는 도구(사람이 읽고 다듬을 때, 모델 시험용 글을 만들 때). 인자: show | prompts */
object DiagCli {
    fun code(c: String, state: String = "확정", tx: String = "7E0", sys: String = "엔진") = CodeFact(c, c, state, tx, sys, DtcText.describe(c))
    fun st(v: Double, sd: Double = 0.5) = Stat(20, v - sd * 2, v + sd * 2, v, sd)

    fun cases(): Map<String, Facts> = linkedMapOf(
        "demo" to run { val sim = FakeElm327(); val e = ElmConnection(sim); AdapterCalibrator(e).run("d") {}; Collector.collect(e, null, "기아 K5 (DL3) 2.0 가솔린", 2.0, seconds = 3.0) },
        "vleak" to Facts("현대 아반떼 (AD) 1.6 가솔린", EngineGuess(EngineKind.GASOLINE, "차량 기록"), 1.6, 98_000, listOf(code("P0171")), "P0171", mapOf("rpm" to 720.0, "speed" to 0.0, "load" to 28.0, "coolant" to 88.0),
            mapOf("rpm" to st(740.0, 22.0), "stft1" to st(9.0), "ltft1" to st(14.0), "maf" to st(2.6, .1), "map" to st(41.0), "coolant" to st(90.0), "ecu_voltage" to st(14.1, .05), "speed" to st(0.0, 0.0), "o2_b1s1" to Stat(20, .1, .8, .4, .2)), misfire = mapOf(1 to 0, 2 to 1, 3 to 0, 4 to 0)),
        "diesel" to Facts("기아 쏘렌토 (UM) 2.2 디젤", EngineGuess(EngineKind.DIESEL, "차량 기록"), 2.2, 162_000, listOf(code("P0087"), code("P0299", "대기")), "P0087", mapOf("rpm" to 2900.0, "load" to 91.0, "speed" to 82.0, "coolant" to 90.0),
            mapOf("rpm" to st(790.0, 14.0), "frp" to st(17_500.0, 900.0), "maf" to st(9.8, .3), "map" to st(101.0), "baro" to st(100.0, 0.0), "coolant" to st(88.0), "ecu_voltage" to st(14.2, .05), "speed" to st(0.0, 0.0))),
        "comm" to Facts("현대 그랜저 (IG) 2.4", EngineGuess(EngineKind.GASOLINE, "차량 기록"), 2.4, 71_000, listOf(code("C1611", "과거", "7D1", "ABS/ESC"), code("U0100", "과거", "7D4", "전동 조향"), code("B1102", "과거", "7D2", "에어백")),
            idle = mapOf("rpm" to st(700.0, 8.0), "ecu_voltage" to st(14.3, .05), "coolant" to st(88.0), "stft1" to st(1.0), "ltft1" to st(2.0), "speed" to st(0.0, 0.0)), answered = setOf("7E0", "7E1", "7D1", "7D4", "7D2")),
        "shake" to Facts("기아 레이 1.0", EngineGuess(EngineKind.GASOLINE, "차량 기록"), 1.0, 124_000, emptyList(), symptom = "s_startshake", note = "시동 걸 때 차가 덜덜 떨려요. 걸리고 나면 괜찮아요",
            idle = mapOf("rpm" to st(760.0, 9.0), "ecu_voltage" to st(14.1, .05), "coolant" to st(84.0), "stft1" to st(1.5), "ltft1" to st(-2.0), "map" to st(33.0), "speed" to st(0.0, 0.0)), misfire = mapOf(1 to 0, 2 to 0, 3 to 1), answered = setOf("7E0")),
        "thermo" to Facts("현대 포터2 2.5 디젤", EngineGuess(EngineKind.DIESEL, "차량 기록"), 2.5, 208_000, listOf(code("P0128")), "P0128", mapOf("rpm" to 1900.0, "speed" to 64.0, "coolant" to 58.0),
            mapOf("rpm" to st(800.0, 9.0), "coolant" to st(61.0), "runtime" to st(1500.0, 1.0), "ecu_voltage" to st(14.0, .05), "speed" to st(0.0, 0.0))),
        "noengine" to Facts("쉐보레 말리부", EngineGuess(EngineKind.GASOLINE, "x"), null, null, emptyList(), symptom = "s_nocrank", note = "버튼 누르면 딸깍 소리만 나요", idle = emptyMap(), adapterV = 11.7, answered = setOf("7E0")),
        "odd" to Facts("르노 SM6", EngineGuess(EngineKind.GASOLINE, "x"), null, null, listOf(code("P2BB9"), code("P0113"), code("B2616", "확정", "7A0", "바디"))),
    )

    fun show(name: String, s: DiagSession) {
        println("\n######## $name · 문제 ${s.problems.size}개")
        s.all().forEach { v ->
            println("== [${v.problem.order}] ${v.problem.title}  코드 ${v.problem.codes.joinToString { it.code + "(" + it.state + ")" }}")
            v.note?.let { println("   ※ $it") }
            v.evidence.forEach { println("   · ${it.text}") }
            v.shown.forEach { c -> println("   %3d%% %-4s %s   ← %s".format(c.pct, c.level, c.name, c.reasons.take(3).joinToString(" | ") { "%+.1f ".format(it.weight) + it.text.take(28) })) }
            v.tests.take(4).forEach { println("   ▷ %.2f %s%s  (%s)".format(it.gain, if (it.test.auto) "[측정] " else "", it.title, it.splits)) }
            println("   글: ${Advisor.plain(s, v)}")
        }
    }

    @JvmStatic fun main(a: Array<String>) {
        Kb.default.problems().forEach { println("KB: $it") }
        val c = cases()
        when (a.getOrNull(0)) {
            "prompts" -> { val out = linkedMapOf<String, Any?>()
                c.forEach { (n, f) -> val s = DiagSession(f); val v = s.view(s.problems.first().id)
                    listOf(1, 2, 3).forEach { sm -> val q = Advisor.opinion(s, v, sm); out["$n/$sm"] = mapOf("system" to q.system, "user" to q.user, "schema" to q.schema, "max" to q.maxTokens, "plain" to Advisor.plain(s, v)) } }
                println("@@JSON" + Json.stringify(out)) }
            "ask" -> { val sim = FakeElm327(); val e = ElmConnection(sim); AdapterCalibrator(e).run("d") {}; val car = "기아 K5 (DL3) 2.0 가솔린"
                val s = DiagSession(c.getValue("demo")); val v = s.view(s.problems.first { it.families.any { f -> f.id == "misfire" } }.id)
                val out = linkedMapOf<String, Any?>()
                listOf("경고등 켜졌어 왜 그래?" to false, "배터리 상태 어때?" to false, "냉각수 온도 정상이야?" to false, "P0171이 뭐야?" to false, "정기검사 받아도 돼?" to false, "센서 값 이상한 거 있어?" to false,
                    "코일이랑 플러그 중에 뭐부터 봐?" to true, "이거 그냥 타도 돼?" to true, "수리비 얼마나 나와?" to true, "왜 3번만 그래?" to true, "점화플러그는 언제 갈아?" to false, "디젤 분사압이 낮으면 어떻게 돼?" to false, "안녕 뭐 할 수 있어?" to false,
                    "그래서 어떻게 고쳐?" to true, "코일만 바꾸면 끝이야?" to true, "터보 교환할 때 뭐 같이 갈아야 돼?" to false, "서모스탯 고장이면 어떻게 고쳐?" to false, "미션 스베루 나면 뭐부터 봐?" to false, "제네레다 나갔는지 어떻게 알아?" to false, "디젤인데 분사압이 낮으면 어떻게 돼?" to false).forEach { (q, inS) ->
                    val r = Router.route(q); val rd = if (r == null || inS) null else Reads.run(e, r, null, 2.0, car, seconds = 1.0)
                    listOf(1, 2).forEach { sm -> val a2 = Advisor.question(s.takeIf { inS }, v.takeIf { inS }, q, rd, car, sm); out["$q/$sm"] = mapOf("system" to a2.system, "user" to a2.user, "route" to (r?.need?.name ?: "-"), "max" to a2.maxTokens) } }
                println("@@JSON" + Json.stringify(out)) }
            "manual" -> {
                val doc = """점화 계통 (Kappa 1.6 MPI)
점화코일 1차 코일 저항: 0.79 Ω ±15% (20℃)
점화코일 2차 코일 저항: 5.9 kΩ ±15%
점화플러그 간극: 1.0~1.1 mm, 체결 토크 1.5~2.5 kgf·m

P0300 고장 진단 절차
1. 점화스위치를 끄고 점화코일 커넥터를 분리한다.
2. 점화스위치 ON 상태에서 커넥터 1번 단자와 접지 사이 전압을 측정한다. 규정값: 배터리 전압
3. 코일 단품 저항을 측정한다. 규정값을 벗어나면 점화코일을 교환한다.
4. 이상이 없으면 점화플러그를 탈거하여 전극 마모와 간극을 점검한다.
주의: 엔진이 뜨거울 때 점화플러그를 풀면 나사산이 손상될 수 있으므로 냉각된 후 작업한다."""
                val out = linkedMapOf<String, Any?>(); val car = "현대 아반떼 (AD) 1.6 가솔린"
                val pg = Advisor.page("점화 계통 점검", doc, listOf("P0300", "점화코일")); out["page"] = mapOf("system" to pg.system, "user" to pg.user, "max" to pg.maxTokens)
                val idx = dev.semanti.scan.core.manual.ManualIndex(java.io.File.createTempFile("manual", ".json").apply { delete() }); idx.addDocument("AD 정비지침서", listOf("냉각 계통. 서모스탯 열림 온도 82℃, 완전 열림 95℃. 라디에이터 캡 개방 압력 1.1 kgf/cm²", doc))
                listOf("점화코일 저항 규정값이 얼마야?", "점화플러그 토크 얼마로 조여?", "서모스탯은 몇 도에 열려?", "타이밍 체인 교환 주기 알려줘").forEach { q -> val a2 = Advisor.question(null, null, q, null, car, 2, manual = idx.passages(q).map { "${it.doc} ${it.page}쪽" to it.text }); out[q] = mapOf("system" to a2.system, "user" to a2.user, "max" to a2.maxTokens) }
                println("@@JSON" + Json.stringify(out)) }
            // 실무 질문에 수첩을 붙인 글(작은 모델 말투·정확도 시험용). craftask <질문 파일> [모델 수준]
            "craftask" -> { val out = linkedMapOf<String, Any?>(); val sm = a.getOrNull(2)?.toInt() ?: 2
                java.io.File(a[1]).readLines().filter { it.isNotBlank() }.forEach { q -> val x = Advisor.question(null, null, q, null, "", sm); out[q] = mapOf("system" to x.system, "user" to x.user, "max" to x.maxTokens, "notes" to Advisor.notesFor(q, null, null, sm).map { it.title }) }
                val s = DiagSession(c.getValue("demo")); val v = s.view(s.problems.first { it.families.any { f -> f.id == "misfire" } }.id)
                listOf("그래서 뭐부터 봐?", "코일만 갈면 돼?", "손님한테 뭐라고 해?").forEach { q -> val x = Advisor.question(s, v, q, null, "기아 K5 (DL3) 2.0 가솔린", sm); out["[진단 중] $q"] = mapOf("system" to x.system, "user" to x.user, "max" to x.maxTokens, "notes" to Advisor.notesFor(q, v, null, sm, s).map { it.title }) }
                println("@@JSON" + Json.stringify(out)) }
            // 정비 수첩 찾기 시험: craft <질문 파일(한 줄에 하나)> [json] · 무엇이 걸리는지 보거나, 모델 시험에 쓸 글을 뽑아요
            "craft" -> { val qs = java.io.File(a[1]).readLines().filter { it.isNotBlank() }; val out = linkedMapOf<String, Any?>()
                Craft.default.problems(Kb.default).forEach { println("수첩: $it") }
                qs.forEachIndexed { i, q -> val h = Craft.default.search(q, 3); if (a.getOrNull(2) == "json") out["$i"] = Craft.default.pick(q, 2).joinToString("\n\n") { it.text() }
                    else println("$i\t$q\t" + h.joinToString(" | ") { "%.1f%s %s".format(it.score, if (it.named) "*" else "", it.note.title) }) }
                if (out.isNotEmpty()) println("@@JSON" + Json.stringify(out)) }
            else -> c.filter { a.size < 2 || it.key in a.drop(1) }.forEach { (n, f) -> show(n, DiagSession(f)) }
        }
    }
}
