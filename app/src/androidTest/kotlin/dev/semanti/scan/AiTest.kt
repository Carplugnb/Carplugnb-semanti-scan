package dev.semanti.scan

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import dev.semanti.scan.ai.LocalAgent
import dev.semanti.scan.ai.LocalModels
import dev.semanti.scan.ui.Ui
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import kotlin.math.abs

/**
 * 기기 안 AI 를 진짜로 받아서 열고 물어봐요. 모델이 몇 GB 이고 에뮬레이터는 CPU 로만 돌아서 오래 걸려요. scripts/ai.sh 로만 돌려요.
 * 물은 말과 답은 ai.txt 에 적어요.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class AiTest : Hand() {
    private val ctx get() = inst.targetContext
    private val m = LocalModels.byId(InstrumentationRegistry.getArguments().getString("model") ?: "gemma4-e2b")!!
    private fun note(s: String) = File(out, "ai.txt").appendText(s + "\n")
    private fun use() { AppGraph.settings.aiMode = "in_app"; AppGraph.settings.aiBackend = "local" }
    private val st get() = DiagRunner.state.value
    private fun mem() = android.os.Debug.MemoryInfo().also { android.os.Debug.getMemoryInfo(it) }.totalPss / 1024

    @Test fun a01_download() {
        use(); ui { Ui.openSettings("ai") }; see("남은 저장공간"); see(m.name); val t = System.currentTimeMillis()
        if (!LocalModels.isReady(ctx, m)) { val y = spot(By.pkg(pkg).textStartsWith(m.name), 5000)!!.y; hit(spots(By.pkg(pkg).text("받기")).minBy { abs(it.y - y) }) }
        until("모델 받기", 25 * 60_000, { LocalModels.download.value }) { LocalModels.download.value?.error != null || LocalModels.isReady(ctx, m) && LocalModels.download.value?.finished != false }
        assertEquals(null, LocalModels.download.value?.error); assertEquals(m.id, AppGraph.settings.localModel); see("사용 중"); note("받기 ${m.name}: ${(System.currentTimeMillis() - t) / 1000}초")
    }

    /** 앞 검사가 기다리다 끝났어도 그 답이 다음 검사로 넘어가지 않게 멈춰 둬요 */
    @org.junit.After fun calm() { if (st.aiBusy != null) { DiagRunner.stopAi(); runCatching { until("멈추기", 120_000) { st.aiBusy == null } } } }

    /** 화면 맨 아래 묻는 칸에 적고 보내요(위쪽 '손님 말' 칸이 아니라) */
    private fun send(q: String) {
        val box = fresh(8000) { d.findObjects(By.pkg(pkg).clazz("android.widget.EditText")).maxByOrNull { it.visibleCenter.y } } ?: throw AssertionError("묻는 칸이 없어요"); box.text = q; Thread.sleep(500)
        hit(spot(By.pkg(pkg).desc("보내기"), 5000) ?: throw AssertionError("보내기 단추가 없어요")); until("보내기", 8000) { st.chat.any { it.mine && it.text == q } }
    }
    private fun ask(q: String, min: Int = 20): String {
        val n = st.chat.size; val t = System.currentTimeMillis(); send(q)
        until("'$q' 답", 20 * 60_000, { st.aiBusy ?: st.aiError }) { st.aiBusy == null && (st.chat.size >= n + 2 || st.aiError != null) }
        assertEquals(null, st.aiError); val a = st.chat.last(); note("\n[$q] ${(System.currentTimeMillis() - t) / 1000}초 · ${LocalAgent.backendLabel} · ${a.model} · 메모리 ${mem()}MB\n${a.text}\n수첩: ${a.notes} · 의심 숫자: ${a.odd}")
        assertTrue("답이 너무 짧아요: ${a.text}", a.text.length >= min); assertTrue("한국어가 아니에요: ${a.text}", a.text.count { it in '가'..'힣' } * 2 > a.text.count { it.isLetter() }); return a.text
    }

    @Test fun a02_ask() {
        use(); freshCar(); ui { DiagRunner.reset(); Ui.openAi() }; Thread.sleep(700); val a = ask("브레이크액은 언제 갈아야 해요?"); assertTrue("AI 가 답하지 않았어요", st.chat.last().model == m.name); see(a.take(12))
        ask("그걸 안 갈면 어떻게 되는데?")
    }

    /** 차를 읽고 진단한 뒤, 그 진단을 두고 물어요 */
    @Test fun a03_diagnoseAndAsk() {
        use(); scanned(); ui { DiagRunner.reset(); Ui.openAi() }; Thread.sleep(500); tap("방금 검색한 결과로"); until("진단", 60_000) { st.phase == DiagRunner.Phase.RESULT }
        if (m.smart >= 3) { until("소견", 20 * 60_000, { st.aiBusy ?: st.aiError }) { st.aiBusy == null && (st.opinions.isNotEmpty() || st.aiError != null) }; assertEquals(null, st.aiError); note("\n[소견] ${st.opinions}") }
        ask("점화코일부터 갈아도 돼?"); ui { DiagRunner.customerNote() }; val t = System.currentTimeMillis(); until("손님 설명", 20 * 60_000, { st.aiBusy ?: st.aiError }) { st.aiBusy == null && (st.customer != null || st.aiError != null) }
        note("\n[손님 설명] ${(System.currentTimeMillis() - t) / 1000}초\n${st.customer}"); assertEquals(null, st.aiError); assertTrue(st.customer!!.length > 40); if (st.customerBy.isNotBlank()) see("생성형 AI 가 초안을 쓴 글이에요"); ui { DiagRunner.closeCustomer() }
    }

    /** 일반인용: 같은 모델이 차 주인에게 하는 말로 답하는지. 화면에 이미 답이 있는 말은 모델을 부르지 않고 바로 답해요 */
    @Test fun a06_easy() {
        use(); scanned(); try { ui { Ui.setMode(dev.semanti.scan.ui.Mode.EASY); DiagRunner.reset(); DiagRunner.start(); Ui.openAi() }; until("점검", 120_000) { st.phase == DiagRunner.Phase.RESULT }; Thread.sleep(600)
            val t = System.currentTimeMillis(); send("이대로 타도 돼?"); until("바로 답", 15_000) { st.aiBusy == null && st.chat.last().let { !it.mine } }; assertTrue(st.chat.last().text, "빨리 고쳐야 해요" in st.chat.last().text); note("\n[일반인용: 이대로 타도 돼?] ${System.currentTimeMillis() - t}ms\n${st.chat.last().text}")
            listOf("점화코일이 고장 나면 왜 차가 떨려요?", "엔진오일은 언제 갈아요?", "정비소에서 코일이랑 플러그를 다 갈자는데 그래야 해요?").forEach { q -> val a = ask(q); assertTrue("차 주인에게 배선을 만지라고 해요: $a", listOf("커넥터를 빼", "멀티미터", "차 밑").none { it in a }) }
        } finally { ui { Ui.setMode(dev.semanti.scan.ui.Mode.PRO) } }
    }

    /** 답이 길어지면 멈출 수 있고, 멈춘 뒤에도 다시 물을 수 있어요 */
    @Test fun a04_stop() {
        use(); ui { DiagRunner.reset(); Ui.openAi() }; Thread.sleep(500); send("겨울철 차량 관리 방법을 하나하나 자세히 설명해 줘")
        until("답이 나오기 시작", 15 * 60_000, { st.aiBusy ?: st.aiError }) { st.aiPartial.length > 10 || st.aiBusy == null }; DiagRunner.stopAi(); until("멈추기", 30_000, { st.aiBusy }) { st.aiBusy == null }; assertEquals("멈춘 걸 오류로 알려요", null, st.aiError); note("\n[멈춤] ${st.chat.lastOrNull()?.text?.take(80)} · 오류 ${st.aiError}")
        ui { DiagRunner.reset() }; ask("엔진오일 점도는 뭘 보고 골라?")
    }

    /** 사진: 볼 수 있는 모델은 사진 속 글자를 읽고, 못 보는 모델은 못 본다고 말해요 */
    @Test fun a05_photo() {
        use(); ui { DiagRunner.reset(); Ui.openAi() }; Thread.sleep(500); val t = System.currentTimeMillis(); val sees = LocalAgent.sees(ctx, m); note("\n[사진 보기] ${m.name}: $sees"); ui { DiagRunner.askPhoto(picture("5W-30"), "이 통에 뭐라고 적혀 있어?") }
        until("사진 답", 25 * 60_000, { st.aiBusy ?: st.aiError }) { st.aiBusy == null && (st.chat.lastOrNull()?.mine == false || st.aiError != null) }; assertEquals(null, st.aiError); val a = st.chat.last().text; note("[사진] ${(System.currentTimeMillis() - t) / 1000}초 · ${LocalAgent.backendLabel} · 메모리 ${mem()}MB\n$a")
        if (sees) assertTrue("사진 속 글자를 못 읽었어요: $a", "5W" in a.uppercase()) else assertTrue(a, "사진을 못 봐요" in a)
    }
}
