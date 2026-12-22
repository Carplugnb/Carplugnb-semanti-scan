package dev.semanti.scan

import android.content.Intent
import android.graphics.Point
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import dev.semanti.scan.ui.LiveState
import dev.semanti.scan.ui.MainActivity
import dev.semanti.scan.ui.Place
import dev.semanti.scan.ui.Ui
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File

/**
 * 데모 차량으로 화면을 실제로 눌러 가며 도는 검사. 사람이 손으로 하던 '기능마다 한 번씩 써 보기'예요.
 * CI 의 walk 작업이 태블릿 크기와 폰 크기로 한 번씩 돌려요. 실패하면 그 순간 화면을 남겨요.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class WalkTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val d: UiDevice = UiDevice.getInstance(inst)
    private val pkg = inst.targetContext.packageName
    private val out = File(inst.targetContext.getExternalFilesDir(null), "walk").apply { mkdirs() }

    @get:Rule val onFail = object : TestWatcher() {
        override fun failed(e: Throwable, desc: Description) { d.takeScreenshot(File(out, "FAIL_${desc.methodName}.png")); File(out, "FAIL_${desc.methodName}.txt").writeText("${e.message}\n화면: ${Ui.place.value}\n" + d.findObjects(By.pkg(pkg)).mapNotNull { runCatching { it.text ?: it.contentDescription }.getOrNull() }.filter { it.isNotBlank() }.distinct().joinToString(" | ")) }
        override fun succeeded(desc: Description) { d.takeScreenshot(File(out, "ok_${desc.methodName}.png")) }
    }

    // ── 손 ──

    private fun ui(f: () -> Unit) = inst.runOnMainSync(f)
    private fun until(what: String, ms: Long = 15_000, ok: () -> Boolean) { val t = System.currentTimeMillis(); while (!ok()) { if (System.currentTimeMillis() - t > ms) throw AssertionError("$what — ${ms / 1000}초를 기다려도 안 돼요"); Thread.sleep(120) } }
    private fun get(s: BySelector, what: String, ms: Long = 5000): UiObject2 = d.wait(Until.findObject(s), ms) ?: throw AssertionError("'$what' 가 화면에 없어요")
    private fun has(text: String) = d.hasObject(By.pkg(pkg).textContains(text))
    private fun see(text: String, ms: Long = 6000) { get(By.pkg(pkg).textContains(text), text, ms) }
    private fun gone(text: String, ms: Long = 6000) = until("'$text' 가 사라지지 않아요", ms) { !has(text) }
    private fun center(o: UiObject2): Point = o.visibleCenter
    /** 글자 그대로인 것을 눌러요. 화면 아래에 있으면 밀어 올려서 찾아요 */
    private fun tap(text: String, ms: Long = 4000) { val o = d.wait(Until.findObject(By.pkg(pkg).text(text)), ms) ?: scrollTo(text) ?: throw AssertionError("'$text' 가 화면에 없어서 누르지 못했어요"); val c = center(o); d.click(c.x, c.y); Thread.sleep(350) }
    private fun tapHas(text: String, ms: Long = 4000) { val o = d.wait(Until.findObject(By.pkg(pkg).textContains(text)), ms) ?: scrollTo(text) ?: throw AssertionError("'$text' 가 들어간 것이 화면에 없어요"); val c = center(o); d.click(c.x, c.y); Thread.sleep(350) }
    private fun scrollTo(text: String): UiObject2? { repeat(7) { d.findObject(By.pkg(pkg).textContains(text))?.let { return it }; val w = d.displayWidth; val h = d.displayHeight; d.swipe(w / 3, h * 3 / 5, w / 3, h * 3 / 10, 24); Thread.sleep(350) }; return d.findObject(By.pkg(pkg).textContains(text)) }
    /** 바닥 기능키: 자리가 모자라 '기능' 안에 들어갔으면 열어서 눌러요 */
    private fun key(label: String) {
        fun bottom() = d.findObjects(By.pkg(pkg).text(label)).filter { center(it).y > d.displayHeight * 0.75 }.maxByOrNull { center(it).y }
        val b = bottom() ?: run { Thread.sleep(500); bottom() }
        if (b != null) { val c = center(b); d.click(c.x, c.y) } else { val m = d.findObjects(By.pkg(pkg).text("기능")).maxByOrNull { center(it).y } ?: throw AssertionError("기능키 '$label' 가 없어요"); val c = center(m); d.click(c.x, c.y); Thread.sleep(400); tapHas(label) }
        Thread.sleep(400)
    }
    private fun hold(label: String) { val o = d.findObjects(By.pkg(pkg).text(label)).maxByOrNull { center(it).y } ?: throw AssertionError("길게 누를 '$label' 가 없어요"); val c = center(o); d.swipe(c.x, c.y, c.x, c.y, 360); Thread.sleep(400) }
    private fun type(text: String, nth: Int = 0) { val f = d.findObjects(By.pkg(pkg).clazz("android.widget.EditText")); assertTrue("글 넣는 칸이 없어요", f.size > nth); f[nth].text = text; Thread.sleep(400) }
    private fun back() { d.pressBack(); Thread.sleep(500) }
    private fun home() { ui { Ui.selectVehicle.value = false; Ui.goHome() }; Thread.sleep(400) }
    private fun tool(id: String) { ui { Ui.goHome(); Ui.openTool(id) }; Thread.sleep(600) }
    /** 다른 앱(보내기 창 등)이 떴다가 돌아오기 */
    private fun outside(what: String) { until("$what 창이 안 떠요", 8000) { d.currentPackageName != pkg || d.hasObject(By.pkg("com.android.intentresolver")) || d.hasObject(By.pkg("android")) }; Thread.sleep(700); d.pressBack(); Thread.sleep(700); if (d.currentPackageName != pkg) { d.pressBack(); Thread.sleep(700) } }

    /** 지운 적 없는 새 데모 차량에 붙기 */
    private fun freshCar() { AppGraph.disconnect(); AppGraph.settings.adapterType = AdapterType.DEMO; AppGraph.connect(false); assertTrue("데모 차량에 연결하지 못했어요: ${AppGraph.conn.value.error}", AppGraph.conn.value.connected) }
    private fun scanned() { if (AppGraph.lastReport.value?.obdDtcs.isNullOrEmpty()) { freshCar(); ScanRunner.start(ScanRunner.Request()); until("고장코드 검색", 60_000) { !ScanRunner.state.value.busy && AppGraph.lastReport.value != null } } }

    @Before fun open() {
        Configurator.getInstance().waitForIdleTimeout = 0; Configurator.getInstance().waitForSelectorTimeout = 0
        listOf("BLUETOOTH_CONNECT", "BLUETOOTH_SCAN", "POST_NOTIFICATIONS", "RECORD_AUDIO", "ACCESS_FINE_LOCATION").forEach { runCatching { inst.uiAutomation.grantRuntimePermission(pkg, "android.permission.$it") } }
        inst.targetContext.startActivity(Intent(inst.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        d.wait(Until.hasObject(By.pkg(pkg).depth(0)), 20_000); home()
        see("고장코드 검색", 20_000)
    }

    // ── 연결 · 고장코드 ──

    @Test fun a01_connect() {
        AppGraph.disconnect(); see("통신 끊김"); key("통신 연결"); until("연결", 30_000) { AppGraph.conn.value.connected }; see("통신 끊기"); see("기아")
        key("통신 끊기"); until("끊기") { !AppGraph.conn.value.connected }; see("통신 끊김")
    }

    @Test fun a02_fullScanAndDetail() {
        freshCar(); AppGraph.lastReport.value = null
        tap("고장코드 검색"); until("전체 검색", 60_000) { AppGraph.lastReport.value != null && !ScanRunner.state.value.busy }
        see("엔진 ECM"); tap("고장코드"); tap("P0300"); see("흔한 원인"); see("점화"); tap("지침서에서 찾기".let { "강제구동" }); assertEquals("actuator", Ui.place.value.tool); back(); see("P0171")
    }

    @Test fun a03_pickSystems() {
        freshCar(); tap("차량 진단"); key("선택 검색"); tap("모두 해제"); tap("변속기 TCM"); tapHas("1개"); until("선택 검색", 30_000) { !ScanRunner.state.value.busy && ScanRunner.last.only == setOf(0x7E1) && AppGraph.lastReport.value?.systems?.any { it.tx == "7E1" } == true }
        AppGraph.lastReport.value = null
    }

    @Test fun a04_systemMenuAndBack() {
        scanned(); tap("차량 진단"); tap("엔진 ECM"); see("진단 기능 선택"); tap("센서데이터 진단"); see("센서명"); back(); see("진단 기능 선택"); tap("시스템 사양"); see("읽은 항목"); back(); tap("부가기능"); back(); see("진단 기능 선택"); back(); see("시스템 선택"); back(); assertEquals(Place(), Ui.place.value)
    }

    @Test fun a05_rescanStop() {
        scanned(); ui { Ui.openScan(null, null) }; key("재검색"); key("중지"); until("중지", 20_000) { !ScanRunner.state.value.busy }; see("멈춤"); key("재검색"); until("다시 검색", 60_000) { !ScanRunner.state.value.busy && AppGraph.lastReport.value?.stopped == false }
    }

    // ── AI 진단 ──

    @Test fun b01_diagnoseAnswerUndoMeasure() {
        scanned(); ui { DiagRunner.reset() }; tap("AI 진단"); tap("방금 검색한 결과로"); until("진단", 60_000) { DiagRunner.state.value.phase == DiagRunner.Phase.RESULT }
        see("다음 확인"); see("의심 원인"); tapHas("코일을 따라 옮겨"); see("원인으로 확인됐어요"); assertTrue(DiagRunner.state.value.view!!.top.confirmed)
        key("되돌리기"); see("다음 확인"); tapHas("다른 확인"); tapHas("2500rpm 에서 연료 보정"); tap("측정 시작"); until("연료 보정 측정", 60_000) { DiagRunner.state.value.measuring == null && DiagRunner.state.value.view!!.done.isNotEmpty() }
        assertTrue("측정값이 안 남았어요", DiagRunner.state.value.view!!.doneDetail.first().contains("rpm")); see("확인한 것")
    }

    @Test fun b02_askAndRepairRecord() {
        scanned(); if (DiagRunner.state.value.view == null) { DiagRunner.start(); until("진단", 60_000) { DiagRunner.state.value.phase == DiagRunner.Phase.RESULT } }
        ui { Ui.openAi() }; Thread.sleep(500); type("배터리 괜찮아?"); get(By.pkg(pkg).desc("보내기"), "보내기").click(); until("답", 20_000) { DiagRunner.state.value.aiBusy == null && DiagRunner.state.value.chat.lastOrNull()?.mine == false }
        assertTrue("전압을 읽고 답해야 해요: ${DiagRunner.state.value.chat.last().text}", DiagRunner.state.value.chat.last().read?.rows?.any { "V" in it.value } == true)
        type("수리비 얼마나 나와?"); get(By.pkg(pkg).desc("보내기"), "보내기").click(); until("고정 답") { DiagRunner.state.value.chat.last().let { !it.mine && "지어내" in it.text } }
        val n = AppGraph.cases.value.size; key("정비 기록"); see("결국 진짜 원인"); see("P0300"); key("저장"); until("저장") { AppGraph.cases.value.size == n + 1 }; tapHas("P0300"); key("수리 검증"); until("검증 글", 8000) { has("수리 뒤") || has("검색") }; hold("삭제"); until("지우기") { AppGraph.cases.value.size == n }
    }

    @Test fun b03_symptomStart() {
        scanned(); ui { DiagRunner.reset() }; tap("AI 진단"); type("아침에 시동 걸 때 덜덜 떨려요"); see("로 볼게요"); if (d.displayHeight < d.displayWidth) back(); tap("이 증상으로 진단"); until("증상 진단", 60_000) { DiagRunner.state.value.phase == DiagRunner.Phase.RESULT }
        assertTrue(DiagRunner.state.value.session!!.problems.any { p -> p.families.any { it.id == "s_startshake" } }); see("손님 말"); key("손님 설명"); see("손님에게 보낼 설명"); back()
        key("새 진단"); see("다시 검색하고 진단"); key("AI 바꾸기"); see("쓸 AI"); back(); see("손님 말")
    }

    // ── 센서데이터 ──

    @Test fun c01_liveViewsPinKeep() {
        freshCar(); tap("센서데이터 진단"); see("엔진 회전수", 10_000); until("값", 15_000) { LiveState.data["rpm"]?.isNotEmpty() == true }
        tap("냉각수 온도"); assertTrue("냉각수 온도가 고정돼야 해요", "coolant" in LiveState.pinned); key("고정출력"); until("고정출력") { !has("흡기 온도") }; key("고정 해제")
        get(By.pkg(pkg).desc("그래프"), "그래프").click(); see("최대"); ui { Ui.goHome() }; Thread.sleep(500); tap("센서데이터 진단"); assertEquals("보기가 그대로여야 해요", 2, LiveState.view); assertTrue("coolant" in LiveState.pinned)
        get(By.pkg(pkg).desc("바 그래프"), "바 그래프").click(); get(By.pkg(pkg).desc("텍스트"), "텍스트").click(); key("정지"); assertTrue(LiveState.paused); key("시작"); assertTrue(!LiveState.paused); ui { LiveState.pinned.clear() }
    }

    @Test fun c02_recordAndReplay() {
        freshCar(); ui { Ui.openLive() }; until("값", 15_000) { LiveState.data["rpm"]?.isNotEmpty() == true }; key("기록"); Thread.sleep(3500); key("기록 정지"); outside("보내기")
        ui { Ui.goHome(); Ui.openLive() }; Thread.sleep(500); key("저장데이터"); see("저장데이터 분석"); tapHas("기아_"); see("를 열었어요"); assertTrue(LiveState.paused); key("시작"); ui { LiveState.group = null; LiveState.selected = listOf("rpm", "coolant") }
    }

    @Test fun c03_sensorDiagnosis() { freshCar(); ui { Ui.openLive() }; Thread.sleep(800); key("센서 진단(10초)"); see("센서 진단 결과", 30_000); tap("닫기") }

    // ── OBD-II · 배터리 · 소리 ──

    @Test fun d01_obdTabs() {
        freshCar(); tap("OBD-II"); see("떨어질 수 있어요", 15_000); tap("자기진단"); see("실화"); tap("고장상황"); see("그때 값", 15_000); tap("온보드 시험"); see("촉매", 20_000); key("불합격만"); see("불합격한 시험이 없어요"); tap("차량 정보"); see("보정 ID", 15_000)
    }

    @Test fun d02_battery() { freshCar(); tool("battery"); see("진단 단자 전압"); key("15초 동안"); key("25초 동안"); key("측정 시작"); see("크랭킹", 25_000); see("판정") }

    @Test fun d03_soundAndVibration() {
        freshCar(); tool("nvh:2"); val can = AppGraph.vibration.info()["available"] == true; if (can) { key("8초"); key("15초"); key("진동 재기"); until("진동 재기", 25_000) { has("측정 조건") || has("못") } }
        tool("nvh:1"); key("4초"); key("8초"); key("녹음"); until("녹음", 30_000) { has("측정 조건") || !has("듣는 중") }
    }

    // ── 강제구동 · 부가기능 · 확장 센서 ──

    @Test fun e01_actuator() {
        freshCar(); AppGraph.currentVehicle.value = null; tool("actuator"); see("구동 항목"); tapHas("증발가스 누설 검사"); hold("시작"); until("강제구동 결과", 30_000) { has("요청") && !has("작동 중") }; key("주의사항"); back()
    }

    @Test fun e02_special() { freshCar(); tool("special"); tapHas("엔진오일 교환 주기 초기화"); see("확인:"); key("센서데이터"); see("센서명") }

    @Test fun e03_findItemsAndKeep() {
        freshCar(); tool("signals:1"); val n = AppGraph.customPids.value.size; key("찾기 시작"); until("찾은 항목", 90_000) { has("넣기") || !has("멈추기") }; if (has("멈추기")) key("멈추기"); tap("넣기"); until("내 항목에 넣기") { AppGraph.customPids.value.size == n + 1 }
        tap("내 항목"); key("전부 읽기"); until("값 읽기", 15_000) { !has("읽는 중") }; tapHas("7E0"); see("항목 정의"); tap("삭제"); until("삭제") { AppGraph.customPids.value.size == n }
        key("새로 만들기"); see("계산식"); tap("취소")
    }

    @Test fun e04_makerItemsToGraph() {
        freshCar(); val set = File(inst.targetContext.filesDir, "obdb").apply { mkdirs() }
        AppGraph.signalSet.value = dev.semanti.scan.core.vehicle.SignalSet.parse("시험 정의", """{"commands":[{"hdr":"7E1","rax":"7E9","cmd":{"22":"F190"},"signals":[{"id":"T1","name":"Transmission fluid temperature","path":"Transmission","fmt":{"len":8,"add":-40,"unit":"celsius"}}]},{"hdr":"7E0","rax":"7E8","cmd":{"22":"F190"},"signals":[{"id":"E1","name":"Engine oil pressure","path":"Engine","fmt":{"len":8,"unit":"kilopascal"}}]}]}""")
        assertTrue(set.exists()); AppGraph.signalAlive.value = null; tool("signals:0"); tapHas("7E0 22F190"); key("읽기 시작"); until("제조사 값", 12_000) { has("kPa") }; key("그래프·녹화"); until("멀티 데이터") { Ui.place.value.multi && LiveState.selected.any { it.startsWith("s:") } }
        until("그래프에 제조사 값", 15_000) { LiveState.data.keys.any { it.startsWith("s:") } }; ui { LiveState.selected = listOf("rpm", "coolant") }; AppGraph.signalSet.value = null
    }

    @Test fun e05_ecuInfo() { scanned(); tool("ecuinfo"); key("전체 읽기"); until("시스템 사양 읽기", 60_000) { !has("읽는 중") && (has("부품 번호") || d.findObjects(By.pkg(pkg).text("–")).size < 7) } }

    // ── 자료 · 기록 ──

    @Test fun f01_lookup() { tool("lookup"); type("P0420"); see("촉매"); type("캠축"); see("P0"); type("ZZZZ"); Thread.sleep(500); assertTrue(!has("P0420")) }

    @Test fun f02_myManual() {
        AppGraph.manual.addDocument("시험 지침서", listOf("점화 계통. 점화코일 1차 저항 0.5~0.7 Ω. P0300 실화가 나오면 플러그 간극 1.0~1.1 mm 확인", "냉각 계통. 서모스탯 열림 온도 82도")); tool("manualweb:1"); see("시험 지침서"); type("점화코일 저항"); key("찾기"); see("찾은 곳"); see("0.5~0.7"); tap("닫기"); tap("빼기"); until("빼기") { AppGraph.manual.docs.isEmpty() }
    }

    @Test fun f03_historyCompareReport() {
        freshCar(); AppGraph.lastReport.value = null; scanned()
        // 지우고 다시 검색 → 전후 비교
        ui { Ui.openScan(null, null) }; Thread.sleep(500); hold("전체 소거"); until("소거하고 다시 검색", 90_000) { !ScanRunner.state.value.busy && ScanRunner.state.value.message != null }; assertTrue("지운 뒤엔 코드가 없어야 해요", AppGraph.lastReport.value!!.obdDtcs.isEmpty())
        tool("history:0"); val rows = d.findObjects(By.pkg(pkg).textContains("고장 시스템")); assertTrue("검색 기록이 둘 이상이어야 해요", rows.size >= 2); rows.take(2).map { center(it) }.let { (a, b) -> d.click(a.x, a.y); Thread.sleep(300); b }.let { b -> d.findObjects(By.pkg(pkg).textContains("고장 시스템")).map { center(it) }.filter { it.y > b.y - 5 }.minByOrNull { it.y }!!.let { d.click(it.x, it.y) } }
        Thread.sleep(400); key("전후 비교"); see("사라진 코드"); key("리포트"); see("리포트로 만들 검색"); type("120000"); key("보내기"); outside("리포트 보내기")
        freshCar(); AppGraph.lastReport.value = null
    }

    @Test fun f04_vehicles() {
        home(); key("차종 선택"); see("차종 선택"); tap("현대"); tapHas("쏘나타"); back(); home(); tool("vehicles"); see("지난 진단")
    }

    @Test fun f05_recallAndUtility() {
        tool("utility:0"); see("psi"); tap("계산기"); see("옴의 법칙"); tap("약어"); type("DPF"); see("DPF"); tap("현장용어"); see("현장말")
        tool("recall"); see("국내 리콜"); type("K5"); key("미국 조회"); until("미국 리콜 조회", 40_000) { has("리콜 ") && has("건") || has("못") || has("실패") }
    }

    @Test fun f06_manualSite() { tool("manualweb:0"); see("현대 GSW"); tap("기아 GSW"); Thread.sleep(1500); key("새로 고침"); key("사이트 추가"); see("정비지침서 사이트 추가"); tap("취소") }

    // ── 환경설정 ──

    @Test fun g01_settings() {
        home(); key("환경설정"); Thread.sleep(400)
        fun pane(id: String, title: String) { ui { Ui.goHome(); Ui.openSettings(id) }; see(title); Thread.sleep(300) }
        pane("link", "데모 차량"); tap("블루투스"); Thread.sleep(400); tap("와이파이"); see("진단기 IP"); tap("USB 유선"); see("속도"); tap("데모 차량"); assertEquals(AdapterType.DEMO, AppGraph.settings.adapterType); key("통신 연결".takeIf { !AppGraph.conn.value.connected } ?: "다시 연결"); until("연결", 30_000) { AppGraph.conn.value.connected && AppGraph.conn.value.busy == null }
        key("어댑터 맞춤"); until("어댑터 맞춤", 40_000) { AppGraph.conn.value.steps.size >= 7 && AppGraph.conn.value.busy == null }; see("등급")
        pane("car", "제조사"); pane("view", "화면 밝기"); tapHas("어둡게"); assertEquals("dark", Ui.dark.value); tap("밝게"); tap("현장용어 덧붙이기"); assertTrue(Ui.shopTerms.value); tap("현장용어 덧붙이기"); assertTrue(!Ui.shopTerms.value)
        pane("update", "지금 버전"); key("업데이트 확인"); until("업데이트 확인", 40_000) { has("최신이에요") || has("새 버전") || has("못") }
        pane("log", "모인 기록"); key("기록 보내기"); outside("기록 보내기"); pane("about", "OBDb")
    }

    @Test fun g02_aiPane() {
        ui { Ui.openSettings("ai") }; tap("태블릿 안 AI"); see("모델"); see("받기"); tap("Claude API"); see("API 키"); tap("집 컴퓨터 AI"); see("서버 주소"); tap("Claude 앱"); see("비밀값 만들기"); tap("AI 안 쓰기"); assertEquals("", AppGraph.settings.aiMode)
    }

    @Test fun g03_rotateKeepsPlace() {
        scanned(); ui { Ui.openAi() }; val p = Ui.place.value; val n = d.displayRotation; if (n % 2 == 0) d.setOrientationLeft() else d.setOrientationNatural(); Thread.sleep(2500); assertEquals(p, Ui.place.value); assertTrue(d.hasObject(By.pkg(pkg))); if (n % 2 == 0) d.setOrientationNatural() else d.setOrientationLeft(); Thread.sleep(1500)
    }

    /** 모든 칸을 한 번씩 열어 봐요: 하나라도 열다가 꺼지면 여기서 걸려요 */
    @Test fun h01_openEverything() {
        scanned()
        listOf("obd", "battery", "nvh", "actuator", "special", "signals:0", "signals:1", "signals:2", "ecuinfo", "truck", "lookup", "manualweb:0", "manualweb:1", "recall", "utility:0", "utility:1", "utility:2", "utility:3", "history:0", "history:1", "history:2", "repair", "vehicles").forEach { tool(it); assertTrue("$it 화면에서 앱이 사라졌어요", d.hasObject(By.pkg(pkg))) }
        d.pressBack(); assertTrue(d.hasObject(By.pkg(pkg)))
        // 끊긴 상태에서도 열리는지
        AppGraph.disconnect(); listOf("obd", "battery", "nvh", "actuator", "special", "signals:0", "ecuinfo", "truck").forEach { tool(it); assertTrue("끊긴 채 $it 화면에서 앱이 사라졌어요", d.hasObject(By.pkg(pkg))) }; ui { Ui.openLive() }; Thread.sleep(1500); ui { Ui.openAi() }; Thread.sleep(500)
    }

    /** 목록을 밀어 봐도 멈추지 않는지 */
    @Test fun h02_scrollLists() { freshCar(); ui { Ui.openLive() }; Thread.sleep(1500); d.findObject(By.pkg(pkg).scrollable(true))?.let { it.fling(Direction.DOWN); it.fling(Direction.UP) }; assertTrue(d.hasObject(By.pkg(pkg))) }
}
