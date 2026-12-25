package dev.semanti.scan

import dev.semanti.scan.core.diag.Kb
import dev.semanti.scan.core.diag.Plain
import dev.semanti.scan.core.sim.DemoCar
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 일반인용으로 점검하고 묻고 확인해 봐요. 진단은 전문가용과 같고, 말과 갈 수 있는 곳만 달라야 해요.
 * 돌리는 법: gradle :app:testDebugUnitTest --tests dev.semanti.scan.EasyTest -Plook=x
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EasyTest {
    private val p = Plain.default
    private val st get() = DiagRunner.state.value
    private fun until(what: String, ms: Long, why: () -> Any? = { null }, ok: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!ok()) { if (System.currentTimeMillis() > end) throw AssertionError("$what — ${why()}"); Thread.sleep(20) } }
    private fun check(symptom: String? = null) { val was = st.id; DiagRunner.start(symptom = symptom); until("점검", 90_000, { st.error }) { st.id != was && st.phase == DiagRunner.Phase.RESULT } }
    private fun ask(q: String): DiagRunner.Line { val n = st.chat.size; DiagRunner.ask(q); until("'$q' 답", 30_000) { st.let { it.aiBusy == null && it.chat.size >= n + 2 && !it.chat.last().mine } }; return st.chat.last() }
    /** 정비사 말이 섞였는지 */
    private fun plain(what: String, t: String) = HARD.forEach { w -> assertTrue("$what 에 '$w' 가 나와요: $t", w !in t) }

    @Before fun open() { AppGraph.settings.mode = "easy"; Guiding.demoHands = true; Guiding.spoken.clear(); AppGraph.settings.adapterType = AdapterType.DEMO; AppGraph.demoKeyOff = false; AppGraph.demoVin = null; AppGraph.disconnect(); AppGraph.connect(false); DiagRunner.reset() }
    @After fun close() { AppGraph.settings.mode = "pro"; Guiding.halt(); AppGraph.disconnect(); until("안내 닫기", 15_000) { !Guiding.busy } }

    /** 급한 것부터 펼치고, 증상을 골랐으면 그 증상을 펼쳐요. 확인을 끝까지 해도 쉬운 말만 나와요 */
    @Test fun checkToTheEnd() {
        check(); val s = st.session!!; val r = p.report(s); assertEquals(Plain.Urgency.SOON, r.urgency); assertEquals(r.cards.first().id, st.problem)
        r.cards.forEach { c -> plain(c.title, listOf(c.title, c.text, c.ride, c.note.orEmpty()).plus(c.tries.map { it.text }).plus(c.suspects.map { it.part.name + it.part.text }).joinToString(" ")) }
        var n = 0; var told = false; while (n++ < 9) { val v = st.view!!; val (t, k) = p.next(v, 9).firstOrNull { !it.first.test.id.startsWith("listen") } ?: break; plain("확인 '${k.title}'", k.title + k.how + t.test.outcomes.joinToString { p.answer(t.test, it) }); val was = v.done.size
            println("· 확인 $n: ${k.title}${if (t.test.auto) " (앱이 재요)" else ""}")
            if (t.test.auto) { Guiding.spoken.clear(); DiagRunner.measure(t.test, k.title); until("재기 ${k.title}", 120_000, { st.measuring?.fail }) { st.view!!.done.size == was + 1 }; plain("말로 하는 안내", Guiding.spoken.joinToString(" ").replace("rpm", "")); if (Guiding.spoken.isNotEmpty()) told = true }
            else DiagRunner.answer(t.test, t.test.outcomes.first().key)
            until("답이 남기 ${k.title}", 5_000) { st.view!!.done.size == was + 1 } }
        assertTrue("재는 동안 할 일을 한 번도 말하지 않았어요", told)
        assertTrue("확인할 것이 하나도 없었어요", n > 1); val v = st.view!!; val c = p.card(st.session!!, v); assertTrue("의심되는 곳이 없어요", c.suspects.isNotEmpty()); assertTrue(p.ask(v, c), "P0300" in p.ask(v, c))
        DiagRunner.undo(); assertEquals(v.done.size - 1, st.view!!.done.size)
        DiagRunner.reset(); check("s_idleshake"); assertTrue("고른 증상이 안 펼쳐졌어요 ${st.problem}", "s_idleshake" in st.problem!!.split('+')); assertEquals("s_idleshake", st.session!!.facts.symptom)
    }

    /** 묻는 말: 화면에 있는 답은 AI 없이, 스캐너에서 할 일은 쉬운 화면이나 정비소로 */
    @Test fun questions() {
        check()
        listOf("이대로 타도 돼?" to "빨리 고쳐야 해요", "수리비 얼마나 나와?" to "두 곳 넘게 견적", "정비소 가서 뭐라고 말해?" to "P0300", "내가 직접 고칠 수 있어?" to "맡기는 게", "P0420 뭐야?" to "급한 고장은 아니에요", "뭐부터 해 보면 돼?" to "해 보세요", "점화코일이 뭐야?" to "의심되는 곳", "부품 뭐 갈아야 돼?" to "점화코일",
            "지금 고장 뭐 있어?" to "찾은 문제", "왜 이런 거야?" to "고르게 돌지", "노란 경고등이 떴어요" to "찾은 문제", "고장코드 지워 줘" to "고친 다음에", "경고등 끄는 방법" to "고친 다음에", "강제구동 해 줘" to "정비소에 맡기는 게", "정기검사 통과할까?" to "미리 볼 수 있어요",
            "브레이크가 안 들어요" to "타지 마세요", "브레이크가 밀려요" to "타지 마세요", "타는 냄새가 나요" to "119", "엔진오일 언제 갈아야 해?" to "설명서", "배터리 방전됐어 어떻게 해?" to "긴급출동").forEach { (q, want) -> val a = ask(q); println("· $q → ${a.text.replace("\n", " ")}" + (a.go?.let { "  [${it.first}]" } ?: "")); assertTrue("'$q' 의 답: ${a.text}", want in a.text); plain("'$q' 의 답", a.text.substringBefore("부품을 바꾸기 전에")); assertEquals("'$q' 에 점검을 다시 시작했어요", DiagRunner.Phase.RESULT, st.phase) }
        assertTrue("지우라고 했더니 물어보지 않고 지웠어요", AppGraph.lastReport.value!!.obdDtcs.isNotEmpty())
        // 점검한 결과가 없을 때: 급한 말은 바로, 결과가 있어야 하는 말은 점검부터 하라고
        DiagRunner.reset(); listOf("경고등이 켜졌는데 타도 돼요?" to "색부터", "빨간 경고등 켜졌어요" to "세우라는", "급한 거야?" to "점검한 결과가 없어서", "그거 비싸?" to "점검한 결과가 없어서").forEach { (q, want) -> val a = ask(q); assertTrue("'$q' 의 답: ${a.text}", want in a.text && a.go != null); assertEquals(DiagRunner.Phase.IDLE, st.phase) }
        ask("시동이 안 걸려요"); until("증상으로 점검", 90_000) { st.phase == DiagRunner.Phase.RESULT }; assertEquals("s_nocrank", st.session!!.facts.symptom)
        // 어느 AI 가 불러도 부품을 움직이지 않고, 답은 차 주인에게 하도록 알려요
        listOf("actuator_run" to mapOf("mode08_tid" to "01"), "special_run" to mapOf("id" to "oil_reset")).forEach { (t, a) -> val x = AppGraph.tools.call(t, a); assertTrue("$t: ${x.text}", x.isError) }
        assertTrue("ordinary car owner" in AppGraph.tools.call("diagnose", mapOf("action" to "state")).text); AppGraph.settings.mode = "pro"; assertTrue("ordinary car owner" !in AppGraph.tools.call("diagnose", mapOf("action" to "state")).text)
        // 전문가용으로 바꾸면 같은 진단에 정비사 말로 답해요
        val id = st.id; assertTrue(ask("이대로 타도 돼?").text.isNotBlank()); assertEquals(id, st.id)
    }

    /** 시동이 꺼져 있으면 걸어 달라고 하고, 차에 연결이 안 되면 앞의 결과를 지금 상태처럼 보여 주지 않아요 */
    @Test fun engineOffAndNoCar() {
        AppGraph.demoCar!!.demoEngine = DemoCar.Engine.OFF; check(); assertTrue("${Guiding.spoken}", "시동을 걸어 주세요" in Guiding.spoken); assertTrue(st.session!!.facts.running); assertEquals(null, st.offline)
        val was = st.id; AppGraph.disconnect(); AppGraph.settings.adapterType = AdapterType.WIFI; AppGraph.settings.wifiHost = "127.0.0.1"; AppGraph.settings.wifiPort = "9"
        try {
            // 결과를 보다가 다시 점검: 까닭만 알리고 보던 결과는 남겨요
            DiagRunner.start(); until("연결 안 됨", 60_000, { st.phase }) { st.phase == DiagRunner.Phase.RESULT && st.error != null }; println("· 연결 안 됨 → ${st.error}"); plain("연결 안 될 때", st.error!!); assertEquals(was, st.id)
            // 처음부터: 전에 읽은 기록이 있어도 지금 상태인 것처럼 보여 주지 않아요
            DiagRunner.reset(); assertTrue(AppGraph.lastReport.value != null); DiagRunner.start(); until("연결 안 됨", 60_000, { st.phase }) { st.phase == DiagRunner.Phase.IDLE && st.error != null }; assertEquals(null, st.session)
            // 증상을 고르면 이어 가되 무엇으로 봤는지 말해요
            check("s_overheat"); println("· 전에 읽은 것 → ${st.offline}"); assertTrue("${st.offline}", "읽은 고장코드로" in st.offline!!)
            DiagRunner.reset(); AppGraph.lastReport.value = null; check("s_overheat"); println("· 증상만 → ${st.offline}"); assertTrue("${st.offline}", "증상만으로" in st.offline!!); assertEquals("s_overheat", st.problem); assertTrue("증상만으로 계산한" in p.shopNote(st.session!!, "", null, ""))
        } finally { AppGraph.settings.adapterType = AdapterType.DEMO }
        AppGraph.connect(false); check(); assertEquals(null, st.offline); assertTrue("차에서 읽은 값으로" in p.shopNote(st.session!!, "", null, ""))
    }

    /** 모든 고장 묶음과 그 원인이 쉬운 말로 있어요 */
    @Test fun everyWord() { assertEquals(emptyList<String>(), p.problems(Kb.default)) }

    private companion object { val HARD = listOf("부조", "연료 보정", "연료보정", "롱텀", "숏텀", "LTFT", "STFT", "공연비", "의심 정도", "프리즈", "대시포트", "크랭킹", "듀티", "헛교환", "UDS", "DID", "PID") }
}
