package dev.semanti.scan

import android.content.Intent
import android.graphics.Point
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.StaleObjectException
import dev.semanti.scan.ui.LiveState
import dev.semanti.scan.ui.MainActivity
import dev.semanti.scan.ui.Place
import dev.semanti.scan.ui.Tab
import dev.semanti.scan.ui.Ui
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        override fun failed(e: Throwable, desc: Description) { d.takeScreenshot(File(out, "FAIL_${desc.methodName}.png")); File(out, "FAIL_${desc.methodName}.txt").writeText("${e.message}\n화면: ${Ui.place.value}\n" + fresh(3000) { d.findObjects(By.pkg(pkg)).mapNotNull { runCatching { it.text ?: it.contentDescription }.getOrNull() } }.orEmpty().filter { it.isNotBlank() }.distinct().joinToString(" | ")) }
        override fun succeeded(desc: Description) { d.takeScreenshot(File(out, "ok_${desc.methodName}.png")) }
    }

    // ── 손 ── (화면이 계속 새로 그려져서, 찾은 물건이 아니라 '자리'만 받아 바로 눌러요. 접근성 정보는 매번 새로 읽어요)

    private fun ui(f: () -> Unit) = inst.runOnMainSync(f)
    private fun until(what: String, ms: Long = 15_000, ok: () -> Boolean) { val t = System.currentTimeMillis(); while (!ok()) { if (System.currentTimeMillis() - t > ms) throw AssertionError("$what — ${ms / 1000}초를 기다려도 안 돼요"); Thread.sleep(120) } }
    private fun <T> fresh(ms: Long, f: () -> T?): T? { val end = System.currentTimeMillis() + ms; while (true) { inst.uiAutomation.clearCache(); val r = try { f() } catch (_: StaleObjectException) { null }; if (r != null) return r; if (System.currentTimeMillis() > end) return null; Thread.sleep(150) } }
    private fun spots(s: BySelector): List<Point> = fresh(1500) { d.findObjects(s).map { it.visibleCenter }.ifEmpty { null } }.orEmpty()
    private fun spot(s: BySelector, ms: Long): Point? = fresh(ms) { d.findObject(s)?.visibleCenter }
    private fun hit(p: Point) { d.click(p.x, p.y); Thread.sleep(400) }
    private fun has(text: String): Boolean = fresh(0) { if (d.hasObject(By.pkg(pkg).textContains(text))) true else null } == true
    private fun see(text: String, ms: Long = 15_000) { spot(By.pkg(pkg).textContains(text), ms) ?: scrollTo(text) ?: throw AssertionError("'$text' 가 화면에 없어요") }
    private fun desc(label: String) = hit(spot(By.pkg(pkg).desc(label), 10_000) ?: throw AssertionError("'$label' 단추가 없어요"))
    /** 글자 그대로인 것을 눌러요. 화면 아래에 있으면 밀어 올려서 찾아요 */
    private fun tap(text: String, ms: Long = 6000) = hit(spot(By.pkg(pkg).text(text), ms) ?: scrollTo(text) ?: throw AssertionError("'$text' 가 화면에 없어서 누르지 못했어요"))
    private fun tapHas(text: String, ms: Long = 6000) = hit(spot(By.pkg(pkg).textContains(text), ms) ?: scrollTo(text) ?: throw AssertionError("'$text' 가 들어간 것이 화면에 없어요"))
    /** 넓은 화면은 왼쪽·오른쪽 칸이 따로 밀려서 둘 다 밀어 봐요 */
    private fun scrollTo(text: String): Point? {
        val w = d.displayWidth; val h = d.displayHeight
        for (x in listOf(w / 3, w * 3 / 4)) { repeat(6) { spot(By.pkg(pkg).textContains(text), 0)?.takeIf { it.y < h * 0.88 }?.let { return it }; d.swipe(x, h * 3 / 5, x, h * 3 / 10, 24); Thread.sleep(400) } }
        return spot(By.pkg(pkg).textContains(text), 0)
    }
    /** 바닥 기능키: 자리가 모자라 '기능' 안에 들어갔으면 열어서 눌러요 */
    private fun key(label: String) {
        fun bottom(t: String) = spots(By.pkg(pkg).text(t)).filter { it.y > d.displayHeight * 0.72 }.maxByOrNull { it.y }
        val b = bottom(label) ?: run { Thread.sleep(600); bottom(label) }
        if (b != null) { hit(b); return }
        // 메뉴가 펼쳐지는 동안에는 자리가 움직이고, 뒤 화면의 긴 알림 글도 같은 말로 시작할 수 있어요
        fun item() = fresh(6000) { d.findObjects(By.pkg(pkg).textStartsWith(label)).filter { it.text.length <= label.length + 12 }.map { it.visibleCenter }.maxByOrNull { it.y } }
        hit(bottom("기능") ?: throw AssertionError("기능키 '$label' 가 없어요")); item(); Thread.sleep(400); hit(item() ?: throw AssertionError("'기능' 안에 '$label' 가 없어요"))
    }
    private fun hold(label: String) { val c = fresh(8000) { d.findObjects(By.pkg(pkg).text(label)).map { it.visibleCenter }.maxByOrNull { it.y } } ?: throw AssertionError("길게 누를 '$label' 가 없어요"); d.swipe(c.x, c.y, c.x, c.y, 360); Thread.sleep(400) }
    private fun type(text: String, nth: Int = 0) { fresh(10_000) { d.findObjects(By.pkg(pkg).clazz("android.widget.EditText")).getOrNull(nth)?.let { it.text = text; true } } ?: throw AssertionError("글 넣는 칸이 없어요"); Thread.sleep(500) }
    private fun back() { d.pressBack(); Thread.sleep(700) }
    private fun home() { ui { Ui.selectVehicle.value = false; Ui.goHome() }; Thread.sleep(500) }
    private fun tool(id: String) { ui { Ui.goHome(); Ui.openTool(id) }; Thread.sleep(700) }
    /** 다른 앱(보내기 창 등)이 떴다가 돌아오기 */
    private fun outside(what: String) { until("$what 창이 안 떠요", 10_000) { d.currentPackageName != pkg || d.hasObject(By.pkg("com.android.intentresolver")) || d.hasObject(By.pkg("android")) }; Thread.sleep(700); d.pressBack(); Thread.sleep(900); if (d.currentPackageName != pkg) { d.pressBack(); Thread.sleep(900) } }

    /** 지운 적 없는 새 데모 차량에 붙기 */
    private fun freshCar() { AppGraph.disconnect(); AppGraph.settings.adapterType = AdapterType.DEMO; AppGraph.connect(false); assertTrue("데모 차량에 연결하지 못했어요: ${AppGraph.conn.value.error}", AppGraph.conn.value.connected) }
    private fun scanned() { if (AppGraph.lastReport.value?.obdDtcs.isNullOrEmpty()) { freshCar(); ScanRunner.start(ScanRunner.Request()); until("고장코드 검색", 60_000) { !ScanRunner.state.value.busy && AppGraph.lastReport.value != null } } }

    @Before fun open() {
        Configurator.getInstance().waitForIdleTimeout = 0; Configurator.getInstance().waitForSelectorTimeout = 0
        listOf("BLUETOOTH_CONNECT", "BLUETOOTH_SCAN", "POST_NOTIFICATIONS", "RECORD_AUDIO", "ACCESS_FINE_LOCATION").forEach { runCatching { inst.uiAutomation.grantRuntimePermission(pkg, "android.permission.$it") } }
        inst.targetContext.startActivity(Intent(inst.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        // 느린 에뮬레이터에서 런처가 '응답 없음' 창을 띄우면 닫아요
        until("앱 켜기", 40_000) { d.findObject(By.res("android", "aerr_wait"))?.click(); d.currentPackageName == pkg }; home()
        see("고장코드 검색", 30_000)
    }

    // ── 연결 · 고장코드 ──

    @Test fun a01_connect() {
        AppGraph.settings.adapterType = AdapterType.DEMO; AppGraph.disconnect(); home(); see("통신 끊김"); see("아직 진단기를 고르지 않았어요"); key("통신 연결"); until("연결", 30_000) { AppGraph.conn.value.connected }; see("통신 끊기"); see("기아")
        // 데모 차량이라는 걸 알리고, 거기서 바로 진단기를 고르러 갈 수 있어야 해요
        see("지금은 데모 차량이에요"); tap("진단기 고르기"); see("블루투스 LE"); home()
        key("통신 끊기"); until("끊기") { !AppGraph.conn.value.connected }; see("통신 끊김")
    }

    @Test fun a02_fullScanAndDetail() {
        freshCar(); AppGraph.lastReport.value = null
        tap("고장코드 검색"); until("전체 검색", 60_000) { AppGraph.lastReport.value != null && !ScanRunner.state.value.busy }
        see("엔진 ECM"); tap("고장코드"); tap("P0300"); see("흔한 원인"); key("강제구동"); until("강제구동 열기") { Ui.place.value.tool == "actuator" }; see("구동 항목"); back()
        // 돌아오면 보던 표와 고른 코드가 그대로여야 해요
        see("P0171"); see("P0300 ".trim()); see("상세")
        // AI 가 도구로 부른 검색도 앱의 검색이라 결과가 화면과 기록에 남아요
        AppGraph.lastReport.value = null; val byAi = AppGraph.tools.call("full_scan", emptyMap()); assertTrue("AI 검색 결과에 기록 이름이 없어요: ${byAi.toString().take(200)}", byAi.toString().contains("scan_")); assertTrue("AI 가 부른 검색이 화면에 안 남아요", AppGraph.lastReport.value != null)
    }

    @Test fun a03_pickSystems() {
        freshCar(); tap("차량 진단"); key("선택 검색"); tap("모두 해제"); tap("변속기 TCM"); tapHas("1개"); until("선택 검색", 30_000) { !ScanRunner.state.value.busy && ScanRunner.last.only == setOf(0x7E1) && AppGraph.lastReport.value?.systems?.any { it.tx == "7E1" } == true }
        AppGraph.lastReport.value = null
    }

    @Test fun a04_systemMenuAndBack() {
        scanned(); tap("차량 진단"); tap("엔진 ECM"); see("진단 기능 선택"); tap("센서데이터 진단"); see("센서명"); back(); see("진단 기능 선택"); tap("시스템 사양"); see("읽은 항목"); back(); tap("부가기능"); back(); see("진단 기능 선택"); back(); see("시스템 선택"); back(); assertEquals(Place(), Ui.place.value)
    }

    @Test fun a05_rescanStop() {
        // 느린 진단기처럼 답을 늦춰야 다 찾기 전에 멈출 수 있어요
        scanned(); AppGraph.demoCar!!.latencyMs = 150; ui { Ui.openScan(null, null) }; Thread.sleep(700); key("재검색"); key("중지"); until("중지", 20_000) { !ScanRunner.state.value.busy }; assertEquals("중지했으면 멈춘 검색이어야 해요", true, AppGraph.lastReport.value?.stopped); see("멈춤"); AppGraph.demoCar!!.latencyMs = 15
        Thread.sleep(500); key("재검색"); until("다시 검색", 60_000) { !ScanRunner.state.value.busy && AppGraph.lastReport.value?.stopped == false }
    }

    // ── AI 진단 ──

    @Test fun b01_diagnoseAnswerUndoMeasure() {
        scanned(); ui { DiagRunner.reset() }; tap("AI 진단"); tap("방금 검색한 결과로"); until("진단", 60_000) { DiagRunner.state.value.phase == DiagRunner.Phase.RESULT }
        see("다음 확인"); see("의심 원인"); tapHas("코일을 따라 옮겨"); see("원인으로 확인됐어요"); see("코일을 새것으로"); see("고친 뒤"); assertTrue(DiagRunner.state.value.view!!.top.confirmed)
        key("되돌리기"); see("다음 확인"); tapHas("다른 확인"); tapHas("2500rpm 에서 연료 보정"); tap("측정 시작"); until("연료 보정 측정", 60_000) { DiagRunner.state.value.measuring == null && DiagRunner.state.value.view!!.done.isNotEmpty() }
        assertTrue("측정값이 안 남았어요", DiagRunner.state.value.view!!.doneDetail.first().contains("rpm")); see("확인한 것")
        assertTrue("잰 값만으로 확정하면 안 돼요", !DiagRunner.state.value.view!!.top.confirmed)
    }

    @Test fun b02_askAndRepairRecord() {
        scanned(); if (DiagRunner.state.value.view == null) { DiagRunner.start(); until("진단", 60_000) { DiagRunner.state.value.phase == DiagRunner.Phase.RESULT } }
        ui { Ui.openAi() }; Thread.sleep(500); type("배터리 괜찮아?"); desc("보내기"); until("답", 20_000) { DiagRunner.state.value.aiBusy == null && DiagRunner.state.value.chat.lastOrNull()?.mine == false }
        assertTrue("전압을 읽고 답해야 해요: ${DiagRunner.state.value.chat.last().text}", DiagRunner.state.value.chat.last().read?.rows?.any { "V" in it.value } == true)
        type("수리비 얼마나 나와?"); desc("보내기"); until("고정 답") { DiagRunner.state.value.chat.last().let { !it.mine && "지어내" in it.text } }
        val n = AppGraph.cases.value.size; key("정비 기록"); see("P0300"); see("결국 진짜 원인"); key("저장"); until("저장") { AppGraph.cases.value.size == n + 1 }; tapHas("P0300"); key("수리 검증"); until("검증 글", 8000) { has("수리 뒤") || has("검색") }; hold("삭제"); until("지우기") { AppGraph.cases.value.size == n }
    }

    @Test fun b03_symptomStart() {
        scanned(); ui { DiagRunner.reset() }; tap("AI 진단"); type("미션 스베루 나요"); see("변속할 때 울컥거리거나 미끄러져요' 로 볼게요"); type("아침에 시동 걸 때 덜덜 떨려요"); see("시동 걸 때 떨려요' 로 볼게요"); tap("이 증상으로 진단"); until("증상 진단", 60_000) { DiagRunner.state.value.phase == DiagRunner.Phase.RESULT }
        assertTrue(DiagRunner.state.value.session!!.problems.any { p -> p.families.any { it.id == "s_startshake" } }); see("손님 말"); key("손님 설명"); see("손님에게 보낼 설명"); back()
        key("새 진단"); see("다시 검색하고 진단"); key("AI 바꾸기"); see("쓸 AI"); back(); see("손님 말")
    }

    // ── 센서데이터 ──

    @Test fun c01_liveViewsPinKeep() {
        freshCar(); tap("센서데이터 진단"); see("엔진 회전수", 10_000); until("값", 15_000) { LiveState.data["rpm"]?.isNotEmpty() == true }
        tap("냉각수 온도"); assertTrue("냉각수 온도가 고정돼야 해요", "coolant" in LiveState.pinned); key("고정출력"); until("고정출력") { !has("흡기 온도") }; key("고정 해제")
        desc("그래프"); see("최대"); ui { Ui.goHome() }; Thread.sleep(500); tap("센서데이터 진단"); assertEquals("보기가 그대로여야 해요", 2, LiveState.view); assertTrue("coolant" in LiveState.pinned)
        desc("바 그래프"); desc("텍스트"); key("정지"); assertTrue(LiveState.paused); key("시작"); assertTrue(!LiveState.paused); ui { LiveState.pinned.clear() }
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
        freshCar(); tool("signals:1"); val n = AppGraph.customPids.value.size; type("7B3"); key("찾기 시작"); until("찾는 대로 나오기", 60_000) { SensorHunt.state.value.hits.isNotEmpty() }
        // 다른 화면에 다녀와도 계속 찾고, 찾은 것이 그대로 있어야 해요
        ui { Ui.goHome() }; Thread.sleep(600); assertTrue("다른 화면에 가면 멈춰요", SensorHunt.state.value.job != null || SensorHunt.state.value.message != null); tool("signals:1"); see("넣기")
        if (SensorHunt.state.value.job != null) key("멈추기"); until("멈추기") { SensorHunt.state.value.job == null }; tap("넣기"); until("내 항목에 넣기") { AppGraph.customPids.value.size == n + 1 }
        tap("내 항목"); key("전부 읽기"); until("값 읽기", 15_000) { !has("읽는 중") }; tapHas("7B3"); see("항목 정의"); tap("삭제"); until("삭제") { AppGraph.customPids.value.size == n }
        key("새로 만들기"); see("계산식"); tap("취소")
    }

    @Test fun e04_makerItemsToGraph() {
        freshCar(); val set = File(inst.targetContext.filesDir, "obdb").apply { mkdirs() }
        AppGraph.signalSet.value = dev.semanti.scan.core.vehicle.SignalSet.parse("시험 정의", """{"commands":[{"hdr":"7E1","rax":"7E9","cmd":{"22":"F190"},"signals":[{"id":"T1","name":"Transmission fluid temperature","path":"Transmission","fmt":{"len":8,"add":-40,"unit":"celsius"}}]},{"hdr":"7E0","rax":"7E8","cmd":{"22":"F190"},"signals":[{"id":"E1","name":"Engine oil pressure","path":"Engine","fmt":{"len":8,"unit":"kilopascal"}}]}]}""")
        assertTrue(set.exists()); AppGraph.signalAlive.value = null; tool("signals:0"); tapHas("7E0 22F190"); key("읽기 시작"); until("제조사 값", 12_000) { has("kPa") }; key("그래프·녹화"); until("멀티 데이터") { Ui.place.value.multi && LiveState.selected.any { it.startsWith("s:") } }
        until("그래프에 제조사 값", 15_000) { LiveState.data.keys.any { it.startsWith("s:") } }; ui { LiveState.selected = listOf("rpm", "coolant") }; AppGraph.signalSet.value = null
    }

    @Test fun e05_ecuInfo() { scanned(); tool("ecuinfo"); key("전체 읽기"); until("시스템 사양 읽기", 60_000) { !has("읽는 중") && (has("부품 번호") || spots(By.pkg(pkg).text("–")).size < 7) } }

    // ── 자료 · 기록 ──

    @Test fun f01_lookup() { tool("lookup"); type("P0420"); see("촉매"); type("캠축"); see("P0"); type("ZZZZ"); see("찾지 못했어요") }

    @Test fun f02_myManual() {
        AppGraph.manual.addDocument("시험 지침서", listOf("점화 계통. 점화코일 1차 저항 0.5~0.7 Ω. P0300 실화가 나오면 플러그 간극 1.0~1.1 mm 확인", "냉각 계통. 서모스탯 열림 온도 82도")); tool("manualweb:1"); see("시험 지침서"); type("점화코일 저항"); key("찾기"); see("찾은 곳"); see("0.5~0.7"); tap("닫기"); tap("빼기"); until("빼기") { AppGraph.manual.docs.isEmpty() }
    }

    @Test fun f03_historyCompareReport() {
        freshCar(); AppGraph.lastReport.value = null; scanned()
        // 지우고 다시 검색 → 전후 비교
        ui { Ui.openScan(null, null) }; Thread.sleep(500); hold("전체 소거"); until("소거하고 다시 검색", 90_000) { !ScanRunner.state.value.busy && ScanRunner.state.value.message != null }; assertTrue("지운 뒤엔 코드가 없어야 해요", AppGraph.lastReport.value!!.obdDtcs.isEmpty())
        // 코드가 없는 차에서도 AI 진단이 끝까지 가야 해요
        ui { AppGraph.lastReport.value = AppGraph.lastReport.value!!.let { r -> r.copy(systems = r.systems.map { it.copy(dtcs = emptyList()) }) }; DiagRunner.reset(); Ui.openAi(); DiagRunner.start() }
        until("코드 없는 차 진단", 60_000) { DiagRunner.state.value.phase == DiagRunner.Phase.RESULT }; assertEquals("없는 고장을 지어내면 안 돼요", null, DiagRunner.state.value.view?.problem?.title); see("벗어난 값도 없어요")
        tool("history:0"); until("검색 기록 둘 이상", 10_000) { spots(By.pkg(pkg).textStartsWith("고장 시스템")).size >= 2 }
        hit(spots(By.pkg(pkg).textStartsWith("고장 시스템")).minByOrNull { it.y }!!); val first = spots(By.pkg(pkg).textStartsWith("고장 시스템")).minByOrNull { it.y }!!; hit(spots(By.pkg(pkg).textStartsWith("고장 시스템")).filter { it.y > first.y + 20 }.minByOrNull { it.y }!!)
        Thread.sleep(400); key("전후 비교"); see("사라진 코드"); key("리포트"); see("리포트로 만들 검색"); type("120000"); key("보내기"); outside("리포트 보내기")
        freshCar(); AppGraph.lastReport.value = null
    }

    @Test fun f04_vehicles() {
        home(); key("차종 선택"); see("차종 선택"); tap("현대"); tapHas("쏘나타"); back(); home(); tool("vehicles"); see("지난 진단")
        // 제조사를 몰라도 영어 이름으로 찾아 고르고, 안 되는 차는 고를 때 알려 줘요
        home(); key("차종 선택"); see("차종 선택"); type("corolla"); tapHas("코롤라"); see("E210"); home()
        key("차종 선택"); see("차종 선택"); type("model 3"); tapHas("모델 3"); see("표준 OBD-II 에 답하지"); home()
        ui { Ui.goHome(); Ui.jump(Place(tab = Tab.SETTINGS, tool = "car")) }; tapHas("자동 (차대번호)"); see("제조사 고르기"); type("sko", 0); tap("스코다"); until("제조사 고르기") { AppGraph.conn.value.brand == dev.semanti.scan.core.vehicle.Brand.SKODA }
        ui { AppGraph.setBrand(null) }; until("자동으로 되돌리기") { AppGraph.conn.value.brand != dev.semanti.scan.core.vehicle.Brand.SKODA }
    }

    @Test fun f05_recallAndUtility() {
        tool("utility:0"); see("psi"); tap("계산기"); see("옴의 법칙"); tap("약어"); type("DPF"); see("DPF"); tap("현장용어"); see("현장말")
        tool("recall"); see("국내 리콜"); type("K5"); key("미국 조회"); until("미국 리콜 조회", 40_000) { has("리콜 ") && has("건") || has("못") || has("실패") }
    }

    @Test fun f06_manualSite() { tool("manualweb:0"); see("현대 GSW"); tap("기아 GSW"); Thread.sleep(1500); key("새로 고침"); key("사이트 추가"); see("정비지침서 사이트 추가"); tap("취소") }

    @Test fun f07_shopNotes() {
        tool("manualweb:2"); see("정비 수첩 2", 25_000); type("공회전에서만 연료 보정이 높아"); tap("연료 보정 읽는 법"); see("현장에서 보는 순서"); see("헛교환·주의"); see("왜 그런가")
        // 좁은 화면은 글이 화면을 다 써서 '목록' 으로 돌아가요
        fun list() { if (spot(By.pkg(pkg).text("목록"), 800) != null) key("목록") }
        list(); type("브레이크 떨림"); tap("브레이크 저더(제동 떨림)"); see("판정 기준"); key("AI 에게 묻기")
        until("수첩으로 답하기", 60_000) { DiagRunner.state.value.aiBusy == null && DiagRunner.state.value.chat.lastOrNull()?.let { !it.mine && "브레이크 저더(제동 떨림)" in it.notes } == true }
        tapHas("정비 수첩 · 브레이크 저더"); see("왜 그런가"); tap("닫기")
    }

    /** 방법을 묻는 말에는 진단을 새로 시작하지 않고 답한 뒤, 진단 단추를 붙여요 */
    @Test fun b06_howToQuestion() {
        freshCar(); ui { DiagRunner.reset(); Ui.openAi() }; Thread.sleep(500); type("브레이크 밟으면 핸들 떨려 디스크 갈면 끝나?", 1); desc("보내기")
        until("수첩으로 답하기", 60_000) { DiagRunner.state.value.aiBusy == null && DiagRunner.state.value.chat.lastOrNull()?.let { !it.mine && it.notes.isNotEmpty() } == true }
        assertEquals("진단이 저절로 시작되면 안 돼요", DiagRunner.Phase.IDLE, DiagRunner.state.value.phase)
        // 답은 긴 화면 맨 끝에 붙어요. 밀지 않아도 보여야 해요
        assertTrue("답이 화면에 안 보여요", spot(By.pkg(pkg).textContains("로 진단하기"), 6000) != null); tapHas("로 진단하기"); until("증상 진단", 60_000) { DiagRunner.state.value.phase == DiagRunner.Phase.RESULT }; assertTrue(DiagRunner.state.value.session?.facts?.symptom != null)
    }

    // ── 환경설정 ──

    @Test fun g01_settings() {
        home(); key("환경설정"); Thread.sleep(400)
        fun pane(id: String, title: String) { ui { Ui.goHome(); Ui.openSettings(id) }; see(title); Thread.sleep(300) }
        pane("link", "데모 차량"); tap("블루투스"); Thread.sleep(400); tap("와이파이"); see("진단기 IP"); tap("USB 유선"); see("속도"); tap("데모 차량"); assertEquals(AdapterType.DEMO, AppGraph.settings.adapterType); key("통신 연결".takeIf { !AppGraph.conn.value.connected } ?: "다시 연결"); until("연결", 30_000) { AppGraph.conn.value.connected && AppGraph.conn.value.busy == null }
        key("어댑터 맞춤"); until("어댑터 맞춤", 40_000) { AppGraph.conn.value.steps.size >= 7 && AppGraph.conn.value.busy == null }; see("등급")
        pane("car", "제조사"); pane("view", "화면 밝기"); tapHas("어둡게"); assertEquals("dark", Ui.dark.value); tap("밝게"); tap("현장용어 덧붙이기"); assertTrue(Ui.shopTerms.value); tap("현장용어 덧붙이기"); assertTrue(!Ui.shopTerms.value)
        pane("update", "지금 버전"); key("업데이트 확인"); until("업데이트 확인", 40_000) { has("최신이에요") || has("새 버전") || has("못") }
        pane("log", "모인 기록"); key("기록 보내기"); outside("기록 보내기"); pane("about", "알아 두세요"); key("오픈소스"); see("OkHttp"); see("OBDb")
    }

    @Test fun g02_aiPane() {
        ui { Ui.openSettings("ai") }; tap("기기 안 AI"); see("모델"); see("받기"); tap("Claude API"); see("API 키"); tap("집 컴퓨터 AI"); see("서버 주소"); tap("Claude 앱"); see("비밀값 만들기"); tap("AI 안 쓰기"); assertEquals("", AppGraph.settings.aiMode)
    }

    @Test fun g03_rotateKeepsPlace() {
        scanned(); ui { Ui.openAi() }; val p = Ui.place.value; val n = d.displayRotation; if (n % 2 == 0) d.setOrientationLeft() else d.setOrientationNatural(); Thread.sleep(2500); assertEquals(p, Ui.place.value); assertTrue(d.hasObject(By.pkg(pkg))); if (n % 2 == 0) d.setOrientationNatural() else d.setOrientationLeft(); Thread.sleep(1500)
    }

    // ── 돌리기 · 뒤로 · 적던 글 ──

    private fun turned(f: () -> Unit) { val n = d.displayRotation; if (n % 2 == 0) d.setOrientationLeft() else d.setOrientationNatural(); Thread.sleep(2500); try { f() } finally { if (n % 2 == 0) d.setOrientationNatural() else d.setOrientationLeft(); Thread.sleep(1500) } }

    /** 기기를 돌리거나 다른 화면에 다녀와도 적던 글이 남아야 해요 */
    @Test fun i01_typedTextStays() {
        freshCar(); ui { DiagRunner.reset(); Ui.openAi() }; Thread.sleep(600); type("비 오는 날 떨려요"); turned { see("비 오는 날 떨려요") }; see("비 오는 날 떨려요"); key("AI 바꾸기"); see("쓸 AI"); back(); see("비 오는 날 떨려요")
    }

    /** 돌려도 녹화가 이어지고, 고른 코드와 상세가 그대로여야 해요 */
    @Test fun i02_rotateKeepsWork() {
        freshCar(); ui { Ui.openLive() }; until("값", 15_000) { LiveState.data["rpm"]?.isNotEmpty() == true }; key("기록"); see("기록 "); turned { see("기록 정지") }; key("기록 정지"); outside("보내기")
        scanned(); ui { Ui.goHome(); Ui.openScan(null, null) }; Thread.sleep(500); tap("고장코드"); tap("P0300"); see("상세"); turned { see("상세"); see("P0300") }; see("상세")
    }

    /** 폰에서는 상세 시트가 올라와 있으면 '뒤로'와 화살표가 시트부터 닫아요 */
    @Test fun i03_backClosesSheetFirst() {
        scanned(); ui { Ui.goHome(); Ui.openScan(null, null) }; Thread.sleep(500); tap("고장코드"); tap("P0300"); see("상세"); val here = Ui.place.value
        if (!Ui.wide) { back(); until("시트 닫기", 5000) { !has("상세") }; assertEquals(here, Ui.place.value); tap("P0300"); see("상세"); desc("뒤로"); until("화살표로 시트 닫기", 5000) { !has("상세") }; assertEquals(here, Ui.place.value) }
        back(); until("화면 나가기", 5000) { Ui.place.value != here }
    }

    /** 고장코드 칸에 한 글자씩 쳐도 들어가고, 저장하지 않고 나가려 하면 물어봐요 */
    @Test fun i04_unsavedRepairNote() {
        freshCar(); AppGraph.lastReport.value = null; tool("repair"); val n = AppGraph.cases.value.size; key("새 기록"); see("결국 진짜 원인"); hit(spot(By.pkg(pkg).clazz("android.widget.EditText"), 5000)!!); Thread.sleep(800); d.executeShellCommand("input text P0420"); Thread.sleep(1200); assertTrue("친 글이 사라져요", has("P0420"))
        back(); if (!has("저장하지 않은 내용")) back(); see("저장하지 않은 내용"); tap("저장"); until("저장") { AppGraph.cases.value.size == n + 1 }; assertEquals(listOf("P0420"), AppGraph.cases.value.maxByOrNull { it.createdAt }!!.codes); tapHas("P0420"); hold("삭제"); until("지우기") { AppGraph.cases.value.size == n }
    }

    // ── 24V 상용차 ──

    /** 차종에서 상용차를 고르면 24V 안내가 뜨고, 가상 트럭에 다시 붙어서 일반 차와 같은 순서로 검색 · 상세 · 소거 · 센서데이터가 이어져요 */
    @Test fun t01_truck() {
        freshCar(); AppGraph.lastReport.value = null; AppGraph.settings.truckQuiet = ""; AppGraph.settings.truckSeen = ""
        val car = AppGraph.currentVehicle.value!!
        try {
            home(); key("차종 선택"); see("제조사"); tap("현대"); tapHas("엑시언트"); key("확인"); see("24V 차예요"); see("변환 젠더"); tap("확인")
            until("가상 트럭 연결", 90_000) { AppGraph.conn.value.let { it.connected && it.truck != null && it.busy == null } }; see("상용차 통신"); see("해당 없음")
            tap("고장코드 검색"); until("전체 검색", 120_000) { AppGraph.lastReport.value != null && !ScanRunner.state.value.busy }
            see("브레이크 ABS"); see("변속기"); tap("고장코드"); tapHas("SPN 1087"); see("브레이크 공기압"); see("SAE J1939"); if (inst.targetContext.resources.configuration.screenWidthDp < 840) back()
            hold("전체 소거"); until("전체 소거", 90_000) { !ScanRunner.state.value.busy && AppGraph.lastReport.value!!.faultCount == 0 }; see("고장코드가 없어요")
            ui { Ui.openLive() }; see("엔진 회전수", 40_000); tapHas(if (has("직접 고른 항목")) "직접 고른 항목" else "전체 항목"); tap("공기 브레이크"); see("공기"); until("공기압 값", 30_000) { has("848") }
            tool("truck"); see("통신 방식"); see("WWH-OBD"); key("다시 찾기"); Thread.sleep(1500); until("다시 찾기", 90_000) { AppGraph.conn.value.let { it.busy == null && it.truck != null } }; key("방송 듣기"); see("방송하는 장치", 60_000)
            tool("battery"); see("진단 단자 전압"); key("측정 시작"); see("크랭킹", 25_000); see("판정")
            listOf("obd", "nvh", "actuator", "special", "signals:0", "ecuinfo", "lookup", "history:0", "history:2", "vehicles").forEach { tool(it); assertTrue("$it 화면에서 앱이 사라졌어요", d.hasObject(By.pkg(pkg))) }
            // 키를 끈 차: 까닭을 말해 주고, 키를 켜면 다시 찾아요
            (AppGraph.demoCar as dev.semanti.scan.core.sim.FakeTruck).ignition = false
            tool("truck"); key("다시 찾기"); see("못 찾았어요", 120_000); see("배터리 차단 스위치"); home(); see("차가 답하지 않아요")
            (AppGraph.demoCar as dev.semanti.scan.core.sim.FakeTruck).ignition = true
            tap("통신 찾기"); key("통신 찾기"); until("키를 켠 뒤 찾기", 120_000) { AppGraph.conn.value.let { it.busy == null && it.truck != null } }; see("WWH-OBD")
        } finally {
            AppGraph.lastReport.value = null; ui { AppGraph.applyVehicle(car) }; until("승용차로 돌아오기", 90_000) { AppGraph.conn.value.let { it.connected && it.truck == null && it.busy == null } }; assertFalse(dev.semanti.scan.core.heavy.Volts.truck)
        }
    }

    /** 키를 끈 채 꽂은 승용차: '고장코드 없음'이라고 하지 않고 까닭을 말해 주며, 키를 켜면 다시 연결하지 않아도 이어져요 */
    @Test fun t02_keyOff() {
        AppGraph.demoKeyOff = true; AppGraph.lastReport.value = null
        try {
            AppGraph.disconnect(); AppGraph.settings.adapterType = AdapterType.DEMO; AppGraph.connect(false); assertTrue("진단기 연결", AppGraph.conn.value.connected); home(); see("차가 답하지 않아요"); see("다시 찾기")
            tap("고장코드 검색"); until("답이 없다고 알려 주기", 40_000) { ScanRunner.state.value.error != null }; see("차가 답하지 않아요"); assertEquals("답이 없던 검색은 결과로 남기지 않아요", null, AppGraph.lastReport.value)
            tool("obd"); see("차가 답하지 않아요"); ui { LiveState.data.clear(); Ui.goHome(); Ui.openLive() }; see("차가 답하지 않아요")
            AppGraph.demoCar!!.ignition = true
            until("키를 켠 뒤 저절로 값이 나오기", 40_000) { LiveState.data["rpm"]?.isNotEmpty() == true }; assertTrue("차대번호까지 이어서 읽기", AppGraph.conn.value.vin != null); home(); until("알림 닫기", 5000) { !has("차가 답하지 않아요") }
            tap("고장코드 검색"); until("키를 켠 뒤 검색", 60_000) { AppGraph.lastReport.value != null && !ScanRunner.state.value.busy }; assertTrue("ABS·에어백까지 찾기", AppGraph.lastReport.value!!.systems.count { it.state.answered } >= 7)
        } finally { AppGraph.demoKeyOff = false; freshCar(); AppGraph.lastReport.value = null }
    }

    /** 진단기를 뽑아 다른 차에 옮겨 꽂기: 끊긴 걸 알려 주고, 앞 차의 결과를 이 차의 것으로 보여 주지 않아요 */
    @Test fun t03_swapCar() {
        freshCar(); ScanRunner.start(ScanRunner.Request()); until("첫 차 검색", 60_000) { !ScanRunner.state.value.busy && AppGraph.lastReport.value != null }; tool("obd:4"); see("KNAGT41AXM5123456", 20_000)
        fun pull() { (AppGraph.demoCar as dev.semanti.scan.core.sim.FakeElm327).unplugged = true }
        try {
            AppGraph.demoVin = "KMHL14JA5MA098765"; pull(); until("뽑힌 걸 알아채기", 20_000) { !AppGraph.conn.value.connected }; home(); see("진단기와 연결이 끊겼어요"); tap("다시 연결")
            until("다른 차에 붙기", 40_000) { AppGraph.conn.value.let { it.connected && it.vin == AppGraph.demoVin && it.busy == null } }; assertEquals("앞 차의 결과가 남아 있어요", null, AppGraph.lastReport.value)
            ui { Ui.goHome(); Ui.openScan(null, null) }; see("아직 검색한 적이 없어요"); tool("obd:4"); see("KMHL14JA5MA098765", 20_000)
            // 센서데이터를 보다가 끊기면 저절로 다시 붙어요
            ui { Ui.goHome(); Ui.openLive() }; until("값", 30_000) { LiveState.data["rpm"]?.isNotEmpty() == true }; pull(); val at = System.currentTimeMillis()
            until("저절로 다시 붙어 값이 이어지기", 50_000) { LiveState.lastValue > at + 1000 && AppGraph.conn.value.connected }
        } finally { AppGraph.demoVin = null; freshCar(); AppGraph.lastReport.value = null }
    }

    /** 모든 칸을 한 번씩 열어 봐요: 하나라도 열다가 꺼지면 여기서 걸려요 */
    @Test fun h01_openEverything() {
        scanned()
        listOf("obd", "battery", "nvh", "actuator", "special", "signals:0", "signals:1", "signals:2", "ecuinfo", "truck", "lookup", "manualweb:0", "manualweb:1", "manualweb:2", "recall", "utility:0", "utility:1", "utility:2", "utility:3", "history:0", "history:1", "history:2", "repair", "vehicles").forEach { tool(it); assertTrue("$it 화면에서 앱이 사라졌어요", d.hasObject(By.pkg(pkg))) }
        d.pressBack(); assertTrue(d.hasObject(By.pkg(pkg)))
        // 끊긴 상태에서도 열리는지
        AppGraph.disconnect(); listOf("obd", "battery", "nvh", "actuator", "special", "signals:0", "ecuinfo", "truck").forEach { tool(it); assertTrue("끊긴 채 $it 화면에서 앱이 사라졌어요", d.hasObject(By.pkg(pkg))) }; ui { Ui.openLive() }; Thread.sleep(1500); ui { Ui.openAi() }; Thread.sleep(500)
    }

    /** 목록을 밀어 봐도 멈추지 않는지 */
    @Test fun h02_scrollLists() { freshCar(); ui { Ui.openLive() }; Thread.sleep(1500); repeat(4) { d.swipe(d.displayWidth / 2, d.displayHeight * 3 / 5, d.displayWidth / 2, d.displayHeight / 5, 8); Thread.sleep(200) }; repeat(4) { d.swipe(d.displayWidth / 2, d.displayHeight / 4, d.displayWidth / 2, d.displayHeight * 3 / 5, 8); Thread.sleep(200) }; assertTrue(d.hasObject(By.pkg(pkg))) }
}
