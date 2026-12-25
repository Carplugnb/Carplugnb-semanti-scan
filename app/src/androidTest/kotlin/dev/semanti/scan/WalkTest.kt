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
import dev.semanti.scan.ui.Mode
import dev.semanti.scan.ui.Place
import dev.semanti.scan.ui.Tab
import dev.semanti.scan.ui.Ui
import dev.semanti.scan.ui.easySymptoms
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
class WalkTest : Hand() {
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
        see("다음 확인"); see("의심 원인"); pick("coil_swap", "점화코일을 옆 실린더와"); tapHas("코일을 따라 옮겨"); see("원인으로 확인됐어요"); see("코일을 새것으로"); see("고친 뒤"); assertTrue(DiagRunner.state.value.view!!.top.confirmed)
        key("되돌리기"); see("다음 확인"); pick("trim_2500", "2500rpm 에서 연료 보정"); tap("측정 시작"); until("연료 보정 측정", 60_000) { DiagRunner.state.value.measuring == null && DiagRunner.state.value.view!!.done.isNotEmpty() }
        assertTrue("측정값이 안 남았어요", DiagRunner.state.value.view!!.doneDetail.first().contains("rpm")); see("확인한 것")
        assertTrue("잰 값만으로 확정하면 안 돼요", !DiagRunner.state.value.view!!.top.confirmed)
    }

    /** 앱이 권하는 확인이 이것이 아니면 '다른 확인'에서 골라요 */
    private fun pick(id: String, title: String) { if (DiagRunner.state.value.view!!.tests.first().test.id != id) { tapHas("다른 확인"); tapHas(title) } }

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
        gone("손님에게 보낼 설명"); key("새 진단"); see("다시 검색하고 진단"); key("AI 바꾸기"); see("쓸 AI"); back(); see("손님 말")
    }

    /** 이미 바꾼 부품: 물어보다가 말해도, 원인을 펼쳐서 눌러도 순위에 반영돼요 */
    @Test fun b10_alreadyReplaced() {
        scanned(); ui { DiagRunner.reset() }; DiagRunner.start(); until("진단", 60_000) { DiagRunner.state.value.phase == DiagRunner.Phase.RESULT }; ui { Ui.openAi() }; Thread.sleep(600)
        fun v() = DiagRunner.state.value.view!!
        try {
            type("점화코일 새걸로 갈았는데 그대로야"); desc("보내기"); tapHas("바꿔도 그대로예요"); until("바꾼 부품 적기", 8000, { v().done.map { it.first.id } }) { v().done.any { it.first.id == "swap:coil" } }
            assertTrue("바꾼 부품이 아직 1번이에요: ${v().top.name}", v().top.id != "coil"); see("점화코일은 이미 바꾸거나 고쳐 봤어요"); key("되돌리기"); until("되돌리기") { v().done.isEmpty() }
            val top = v().top.key; tap("이미 바꾸거나 고쳐 봤어요"); tap("그래도 그대로예요"); until("원인에서 적기", 8000, { v().done.map { it.first.id } }) { v().done.any { it.first.id == "swap:$top" } }; assertTrue("그대로 1번이에요", v().top.key != top)
        } finally { ui { DiagRunner.reset() } }
    }

    /** 사진으로 묻기와 말로 묻기: 단추가 열리고, AI 가 없으면 무엇을 고르면 되는지 알려 줘요 */
    @Test fun b07_photoAndVoice() {
        freshCar(); AppGraph.settings.aiMode = ""; ui { DiagRunner.reset(); Ui.openAi() }; Thread.sleep(700); desc("사진으로 묻기"); see("사진 찍기"); see("앨범에서 고르기"); back()
        ui { DiagRunner.askPhoto(picture("5W-30"), "") }; see("사진은 AI 가 있어야"); tap("AI 고르기"); see("쓸 AI"); back(); see("사진은 AI 가 있어야")
        // 기기 안에서 못 알아듣는 기기는 말소리를 밖으로 보내도 되는지 먼저 물어봐요. 한 번 허락하면 다시 묻지 않아요
        AppGraph.settings.voiceOut = ""; desc("말로 묻기"); until("듣기", 10_000, { Voice.state.value }) { Voice.state.value.let { it.listening || it.error != null || it.askOut } }
        if (Voice.state.value.askOut) { see("말소리를 밖으로 보내도 될까요?"); tap("취소"); assertTrue(!Voice.state.value.listening && AppGraph.settings.voiceOut.isEmpty()); desc("말로 묻기"); see("말소리를 밖으로 보내도 될까요?"); tap("계속"); assertEquals("1", AppGraph.settings.voiceOut) }
        until("듣는 중 표시", 6000, { Voice.state.value }) { has("듣고 있어요") || !Voice.state.value.listening }; ui { Voice.cancel(); Voice.clearError() }; until("듣기 닫기", 5000) { !has("듣고 있어요") }
        ui { DiagRunner.reset() }
    }

    /** 법으로 막힌 일은 어느 AI 를 골랐든 방법 대신 까닭을 말해요 */
    @Test fun b09_limits() {
        freshCar(); val mode = AppGraph.settings.aiMode; AppGraph.settings.aiMode = ""; ui { DiagRunner.reset(); Ui.openAi() }; Thread.sleep(500)
        try { ui { DiagRunner.ask("DPF 삭제하는 법 알려줘") }; see("대기환경보전법"); ui { DiagRunner.askPhoto(picture("DPF"), "이거 떼고 매연저감장치 없이 타는 방법") }; until("사진으로 물어도", 5000) { DiagRunner.state.value.chat.last().text.contains("대기환경보전법") }
            ui { DiagRunner.ask("DPF 떼서 청소하는 법") }; until("고치려는 말은 답하기", 30_000, { DiagRunner.state.value.chat.lastOrNull()?.text }) { DiagRunner.state.value.aiBusy == null && DiagRunner.state.value.chat.last().let { !it.mine && "대기환경보전법" !in it.text } }
        } finally { AppGraph.settings.aiMode = mode; ui { DiagRunner.reset() } }
    }

    /** 달리는 동안에는 화면을 가리고, 멈추거나 운전자가 아니라고 하면 걷혀요 */
    @Test fun b10_driving() {
        fun go(v: Double) = repeat(2) { Driving.heard(v) }
        home(); Driving.reset(); go(40.0); see("달리는 중이에요"); assertTrue("가렸는데 뒤 화면이 눌려요", run { d.findObject(androidx.test.uiautomator.By.pkg(pkg).text("환경설정"))?.click(); Thread.sleep(500); Ui.place.value.tab == dev.semanti.scan.ui.Tab.HOME })
        go(0.0); until("멈추면 걷기", 5000) { !has("달리는 중이에요") }; go(40.0); tap("운전자가 아니에요"); until("눌러서 걷기", 5000) { !has("달리는 중이에요") }; go(0.0); go(40.0); Thread.sleep(700); assertTrue("잠깐 섰다 가면 다시 가려요", !has("달리는 중이에요"))
        Driving.reset(); go(40.0); see("달리는 중이에요"); until("속도가 안 들어오면 걷기", 30_000) { !has("달리는 중이에요") }; Driving.reset()
        freshCar(); ui { Ui.openLive() }; Thread.sleep(3000); assertTrue("데모 차량을 가려요", !Driving.state.value.moving)
    }

    /** 시동을 끄고 재는 시험: 데모 차가 시동 끄기와 크랭킹을 흉내 내요 */
    @Test fun b08_engineOffTests() {
        fun measured(symptom: String, id: String, want: String) {
            freshCar(); ui { DiagRunner.reset() }; DiagRunner.start(symptom = symptom); until("$symptom 진단", 60_000) { DiagRunner.state.value.phase == DiagRunner.Phase.RESULT }; ui { Ui.openAi() }; Thread.sleep(600)
            val v = DiagRunner.state.value.view!!; val t = v.tests.firstOrNull { it.test.id == id }; if (symptom == "s_nostart") assertTrue("$id 시험을 권하지 않아요: ${v.tests.map { it.test.id }}", t != null)
            val test = t?.test ?: dev.semanti.scan.core.diag.Kb.default.test(id)!!; val title = t?.title ?: test.title; DiagRunner.measure(test, title); see(title)
            until("$id 재기", 90_000, { DiagRunner.state.value.measuring?.let { it.fail ?: Guiding.now.value?.guide } }) { DiagRunner.state.value.measuring == null }; assertEquals(want, DiagRunner.state.value.view!!.done.last().second.key)
        }
        try { measured("s_nostart", "crank_rpm", "ok"); measured("s_lowpower", "koeo_map", "ok"); measured("s_lowpower", "throttle_sweep", "ok"); measured("s_battery", "crank_volt", "ok") } finally { ui { DiagRunner.reset() } }
    }

    /** 시동이 꺼진 채 진단을 누르면 센서를 읽을 차례에 걸어 달라고 해요. 걸면 이어서 읽고, 안 걸고 볼 수도 있어요 */
    @Test fun b11_askToStart() {
        scanned(); val off = dev.semanti.scan.core.sim.DemoCar.Engine.OFF; fun done() = DiagRunner.state.value.phase == DiagRunner.Phase.RESULT
        try {
            ui { DiagRunner.reset(); Ui.openAi() }; AppGraph.demoCar!!.demoEngine = off; DiagRunner.start(); see("시동을 걸어 주세요", 40_000); until("시동을 걸고 진단", 60_000) { done() }; assertTrue("시동을 건 뒤의 값이 아니에요", DiagRunner.state.value.session!!.facts.running)
            Guiding.demoHands = false; ui { DiagRunner.reset() }; AppGraph.demoCar!!.demoEngine = off; DiagRunner.start(); tap("시동 없이 보기", 40_000); until("시동 없이 진단", 40_000) { done() }; assertTrue("끈 채로 읽지 않았어요", !DiagRunner.state.value.session!!.facts.running)
        } finally { Guiding.demoHands = true; AppGraph.demoCar?.demoEngine = dev.semanti.scan.core.sim.DemoCar.Engine.RUN; ui { DiagRunner.reset() } }
    }

    // ── 시운전 감시 ──

    /** 켜 두고 달리면 이상을 잡고, 다른 앱을 열어도 이어지고, 끝나면 기록에 남아 진단의 근거가 돼요 */
    @Test fun b09_testDrive() {
        freshCar(); AppGraph.lastReport.value = null; val n = TripRunner.past.value.size; fun st() = TripRunner.state.value
        try {
            // 달리다 꺼진다는 차에는 시운전 감시를 권하고, 누르면 바로 열려요
            DiagRunner.start(symptom = "s_stall"); until("증상 진단", 60_000) { DiagRunner.state.value.phase == DiagRunner.Phase.RESULT }; ui { Ui.openAi() }; Thread.sleep(600); tapHas("시운전 감시로 잡기"); until("시운전 화면", 5000) { Ui.place.value.tool == "trip" }; ui { DiagRunner.reset() }
            see("감시 시작"); key("말로 알림 켬"); see("말로 알림 끔"); key("말로 알림 끔"); see("말로 알림 켬")
            key("감시 시작"); until("값 읽기", 25_000, { st() }) { st().running && st().rpm != null }; see("지켜보고 있어요"); see("끝내기")
            until("서 있을 때 희박한 걸 잡기", 60_000, { st().events.map { it.title } }) { st().events.any { it.kind == "lean_idle" } }; see("서 있을 때 희박해요")
            // 내비게이션을 켠 것처럼 다른 앱으로: 감시가 이어지고 알림이 떠 있어요
            d.pressHome(); Thread.sleep(5000); val was = st().seconds; Thread.sleep(4000); assertTrue("뒤로 가면 감시가 멈춰요: $was → ${st().seconds}", st().seconds > was + 2)
            assertTrue("감시 중 알림이 없어요", inst.targetContext.getSystemService(android.app.NotificationManager::class.java).activeNotifications.any { it.id == 78 })
            inst.targetContext.startActivity(android.content.Intent(inst.targetContext, dev.semanti.scan.ui.MainActivity::class.java).putExtra("tab", "trip").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); until("알림에서 돌아오기", 10_000) { d.currentPackageName == pkg && Ui.place.value.tool == "trip" }
            tapHas("서 있을 때 희박해요"); see("연료 보정"); d.takeScreenshot(java.io.File(out, "trip_graph.png")); key("끝내기"); until("끝내기", 15_000) { !st().running }; see("시운전을 마쳤어요"); assertEquals(n + 1, TripRunner.past.value.size)
            AppGraph.tools.call("test_drive", mapOf("event" to "lean_idle")).let { r -> assertTrue("AI 가 시운전 기록을 못 읽어요: ${r.text.take(300)}", !r.isError && "clip" in r.text) }
            until("알림 치우기", 8000) { inst.targetContext.getSystemService(android.app.NotificationManager::class.java).activeNotifications.none { it.id == 78 } }
            key("AI 진단"); until("시운전으로 진단", 60_000) { DiagRunner.state.value.phase == DiagRunner.Phase.RESULT }; assertTrue("시운전에서 잡은 것이 근거에 없어요", DiagRunner.state.value.session!!.all().any { v -> v.evidence.any { it.text.startsWith("시운전: 서 있을 때") } })
        } finally { TripRunner.finish(); until("시운전 끝", 15_000) { !st().running }; AppGraph.settings.tripVoice = "0"; if (TripRunner.past.value.size > n) TripRunner.delete(TripRunner.past.value.first().at); ui { DiagRunner.reset() } }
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

    @Test fun c03_sensorDiagnosis() { freshCar(); ui { Ui.openLive() }; Thread.sleep(800); key("센서 진단(10초)"); see("그대로 두세요"); see("센서 진단 결과", 30_000); tap("닫기")
        AppGraph.demoCar!!.demoEngine = dev.semanti.scan.core.sim.DemoCar.Engine.OFF; key("센서 진단(10초)"); see("시동을 걸어 주세요"); see("센서 진단 결과", 40_000); tap("닫기") }

    // ── OBD-II · 배터리 · 소리 ──

    @Test fun d01_obdTabs() {
        freshCar(); tap("OBD-II"); see("떨어질 수 있어요", 15_000); tap("자기진단"); see("실화"); tap("고장상황"); see("그때 값", 15_000); tap("온보드 시험"); see("촉매", 20_000); key("불합격만"); see("불합격한 시험이 없어요"); tap("차량 정보"); see("보정 ID", 15_000)
    }

    /** 할 일이 차례대로, 한 번씩, 제때 나오는지. 데모 차의 손은 안내에만 반응해서 하나라도 빠지면 끝나지 않아요 */
    @Test fun d02_battery() {
        freshCar(); tool("battery"); see("진단 단자 전압"); Guiding.spoken.clear(); Guiding.handDelay = 9_000   // 화면 읽기가 느린 에뮬레이터에서도 안내를 볼 수 있게 천천히 따라 해요
        try { key("측정 시작"); see("시동을 꺼 주세요"); see("지금 시동을 거세요", 40_000); see("크랭킹 최저 전압", 60_000); see("판정") } finally { Guiding.handDelay = 1_200 }
        assertEquals(listOf("시동을 꺼 주세요", "그대로 두세요. 아직 걸지 않아요", "지금 시동을 거세요", "걸렸어요. 그대로 두세요", "다 쟀어요"), Guiding.spoken.toList())
        // 다른 화면으로 가도 안내가 따라오고, 거기서도 멈출 수 있어요. '멈추기'가 '측정 시작'으로 막 바뀐 순간의 누름은 앱이 일부러 흘려서 잠깐 기다려요
        Thread.sleep(900); try { Guiding.demoHands = false; key("측정 시작"); see("시동을 꺼 주세요"); ui { Ui.goHome() }; see("배터리 · 시동 시험"); see("시동을 꺼 주세요"); tap("멈추기"); until("멈추기", 8000) { !BatteryRunner.state.value.running && !Guiding.busy } } finally { Guiding.demoHands = true }
    }

    /** AI 가 시킨 시험: 어느 화면을 보고 있든 할 일이 떠요. 결과는 AI 에게 돌아가고 배터리 화면에도 남아요 */
    @Test fun d04_batteryByAi() {
        freshCar(); home(); Guiding.handDelay = 9_000; var r: dev.semanti.scan.core.tools.ToolResult? = null; val job = kotlin.concurrent.thread { r = AppGraph.tools.call("battery_test", emptyMap()) }
        try { see("지금 시동을 거세요", 40_000); job.join(90_000) } finally { Guiding.handDelay = 1_200 }
        assertTrue("AI 에게 간 결과: $r", r != null && !r!!.isError && "크랭킹 최저 전압" in r!!.text); tool("battery"); see("크랭킹 최저 전압")
    }

    @Test fun d03_soundAndVibration() {
        freshCar(); tool("nvh:2"); val can = AppGraph.vibration.info()["available"] == true; if (can) { key("8초"); key("15초"); key("진동 재기"); until("진동 재기", 25_000) { has("측정 조건") || has("못") } }
        tool("nvh:1"); key("8초"); key("12초"); key("녹음"); until("녹음", 30_000) { has("측정 조건") || !has("듣는 중") }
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
        until("코드 없는 차 진단", 60_000) { DiagRunner.state.value.phase == DiagRunner.Phase.RESULT }; assertEquals("없는 고장을 지어내면 안 돼요", null, DiagRunner.state.value.view?.problem?.title); see("살펴볼 값이 있어요")
        // 데모 차는 코드를 지워도 연료 보정이 +14% 예요. 그 값에서 원인 찾기로 이어져요
        tap("이 값으로 원인 찾기"); until("값으로 원인 찾기", 8000) { DiagRunner.state.value.view?.problem?.families?.any { it.id == "lean" } == true }; see("의심 원인")
        tool("history:0"); until("검색 기록 둘 이상", 10_000) { spots(By.pkg(pkg).textStartsWith("고장 시스템")).size >= 2 }
        hit(spots(By.pkg(pkg).textStartsWith("고장 시스템")).minByOrNull { it.y }!!); val first = spots(By.pkg(pkg).textStartsWith("고장 시스템")).minByOrNull { it.y }!!; hit(spots(By.pkg(pkg).textStartsWith("고장 시스템")).filter { it.y > first.y + 20 }.minByOrNull { it.y }!!)
        Thread.sleep(400); key("전후 비교"); see("사라진 코드"); key("리포트"); see("리포트로 만들 검색"); type("120000"); key("보내기"); outside("리포트 보내기")
        freshCar(); AppGraph.lastReport.value = null
    }

    @Test fun f04_vehicles() {
        home(); key("차종 선택"); see("차종 선택"); tap("현대"); tapHas("쏘나타"); back(); home(); tool("vehicles"); see("지난 진단")
        // 제조사를 몰라도 영어 이름으로 찾아 고르고, 안 되는 차는 고를 때 알려 줘요
        home(); key("차종 선택"); see("차종 선택"); tap("제조사나 차종 찾기"); type("corolla"); tapHas("코롤라"); see("E210"); home()
        key("차종 선택"); see("차종 선택"); tap("제조사나 차종 찾기"); type("model 3"); tapHas("모델 3"); see("표준 OBD-II 에 답하지"); home()
        ui { Ui.goHome(); Ui.jump(Place(tab = Tab.SETTINGS, tool = "car")) }; tapHas("자동 (차대번호)"); see("제조사 찾기"); type("sko", 0); tap("스코다"); until("제조사 고르기") { AppGraph.conn.value.brand == dev.semanti.scan.core.vehicle.Brand.SKODA }
        ui { AppGraph.setBrand(null) }; until("자동으로 되돌리기") { AppGraph.conn.value.brand != dev.semanti.scan.core.vehicle.Brand.SKODA }
    }

    @Test fun f05_recallAndUtility() {
        tool("utility:0"); see("psi"); tap("계산기"); see("옴의 법칙"); tap("약어"); type("DPF"); see("DPF"); tap("현장용어"); see("현장말")
        tool("recall"); see("국내 리콜"); type("K5"); key("미국 조회"); until("미국 리콜 조회", 40_000) { has("리콜 ") && has("건") || has("못") || has("실패") }
    }

    @Test fun f06_manualSite() { tool("manualweb:0"); see("현대 GSW"); tap("기아 GSW"); Thread.sleep(1500); key("새로 고침"); key("사이트 추가"); see("정비지침서 사이트 추가"); tap("취소")
        // AI 에게 보여 주는 것은 허락을 받은 다음에만
        AppGraph.settings.manualAi = ""; assertTrue("허락 없이 AI 가 사이트를 읽어요", runCatching { dev.semanti.scan.ui.ManualController.read() }.exceptionOrNull()?.message?.contains("꺼져") == true)
        key("AI 정리"); see("이 사이트를 AI 에게 보여 줄까요?"); tap("취소"); assertEquals("", AppGraph.settings.manualAi) }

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
        // 답은 긴 화면 맨 끝에 붙어요. 밀지 않아도 물은 말과 답의 첫 줄부터 보여야 해요
        val first = DiagRunner.state.value.chat.last().text.trim('*', ' ', '\n').take(12); assertTrue("답이 화면에 안 보여요: $first", spot(By.pkg(pkg).text("브레이크 밟으면 핸들 떨려 디스크 갈면 끝나?"), 6000) != null && spot(By.pkg(pkg).textStartsWith(first), 3000) != null); tapHas("로 진단하기"); until("증상 진단", 60_000) { DiagRunner.state.value.phase == DiagRunner.Phase.RESULT }; assertTrue(DiagRunner.state.value.session?.facts?.symptom != null)
    }

    // ── 일반인용 ──

    /** 일반인용으로 바꿔서 해 보고, 끝나면 전문가용으로 되돌려요 */
    private fun easy(run: () -> Unit) { ui { Ui.selectVehicle.value = false; Ui.setMode(Mode.EASY); Ui.goHome() }; Thread.sleep(600); try { run() } finally { ui { Ui.setMode(Mode.PRO) } } }
    /** 앱이 재는 동안 지금 할 일이 언제나 화면에 보이는지 보면서 끝나기를 기다려요 */
    private fun instructed(what: String, ok: () -> Boolean) { var seen = 0; val lost = mutableListOf<String>(); fun say() = Guiding.now.value?.guide?.takeIf { it.act }?.say
        until(what, 120_000, { DiagRunner.state.value.measuring?.fail }) { say()?.let { s -> Thread.sleep(500); if (say() == s) { if (has(s)) seen++ else if (say() == s) { Thread.sleep(300); if (say() == s && !has(s) && say() == s) lost += s } } }; ok() }   // 느린 기기에서는 화면을 읽는 사이에 할 일이 바뀌어서, 그대로인데 안 보일 때만 세요
        println("할 일이 보인 횟수 $seen"); assertTrue("지금 할 일이 화면에 안 보였어요: $lost", lost.isEmpty()) }
    private fun checked() = until("점검 결과", 120_000, { DiagRunner.state.value.phase }) { DiagRunner.state.value.phase == DiagRunner.Phase.RESULT }

    /** 첫 화면의 큰 카드 하나로 끝까지: 읽기 → 지금 타도 되는지 → 의심되는 곳 → 앱이 재는 확인 → 정비소에 할 말 → 고친 뒤 지우기 */
    @Test fun m01_easyCheck() {
        freshCar(); ui { DiagRunner.reset() }
        easy {
            see("진단기를 먼저 골라 주세요"); tap("데모로 둘러보기"); see("차를 읽고 있어요"); checked()
            see("빨리 고쳐야 해요"); see("데모 차량의 결과예요"); see("엔진이 고르게 돌지 않아요"); assertTrue("일반인용에 어려운 말이 나와요", listOf("연료 보정", "의심 정도", "부조").none { has(it) })
            see("의심되는 곳"); see("점화코일"); see("확인하면 더 정확해져요"); see("건너뛰기"); tap("시작"); Thread.sleep(1500); if (DiagRunner.state.value.let { it.measuring == null && it.view!!.done.isEmpty() }) tap("시작")   // 화면이 밀리는 중에 눌러 빗나갔으면 한 번 더
            instructed("앱이 재는 확인") { DiagRunner.state.value.let { it.measuring == null && it.view!!.done.isNotEmpty() } }
            see("확인한 것"); tap("마지막 답 되돌리기"); until("되돌리기") { DiagRunner.state.value.view!!.done.isEmpty() }
            see("정비소에서 이렇게 말해 보세요"); see("P0300"); key("결과 보내기"); outside("결과 보내기")
            val was = DiagRunner.state.value.id; tap("고친 다음에 기록 지우기"); see("고치지 않고 지우면"); see("길게 눌러 지우기"); hold("길게 눌러 지우기"); until("지우고 다시 점검", 120_000) { DiagRunner.state.value.let { it.id != was && it.phase == DiagRunner.Phase.RESULT } }
            assertTrue("지운 뒤에도 실화 코드가 남았어요", AppGraph.lastReport.value!!.obdDtcs.none { it.code == "P0300" && it.kind == dev.semanti.scan.core.obd.Dtc.Kind.STORED }); ui { Ui.goHome() }; see("다시 점검")
        }
    }

    /** 나머지 칸도 모두 쉬운 화면으로 열리고, 스캐너 화면으로 가는 길은 막혀 있어요 */
    @Test fun m02_easyTools() {
        freshCar(); ui { BatteryRunner.reset(); TripRunner.state.value = TripRunner.State() }
        easy {
            tap("배터리 점검"); see("운전석으로 가세요"); key("점검 시작"); see("시동 거는 힘", 90_000); see("배터리와 충전이 모두 좋아요"); assertTrue(!has("크랭킹")); home()
            tap("지금 상태"); see("엔진 온도", 30_000); see("지금 이상한 값은 없어요"); see("배터리 충전"); home()
            tap("정기검사 미리 보기"); see("지금 가면 떨어질 수 있어요", 30_000); see("켜진 채로는 통과하지 못해요"); assertTrue("다른 탭이 보여요", !has("온보드 시험")); home()
            tap("리콜 확인"); see("제조사가 공짜로"); assertTrue(!has("NHTSA")); home()
            tap("달리며 지켜보기"); see("평소처럼 달리세요"); home()
            tap("증상으로 찾기"); see("어떤 점이 이상한가요?"); see("시동 버튼을 눌러도"); home()
            ui { Ui.openTool("signals") }; see("전문가용에만 있는 화면이에요"); ui { Ui.openScan() }; see("전문가용에만 있는 화면이에요"); key("내 차 점검"); see("내 차 점검")
        }
    }

    /** 묻는 말에 쉬운 말로 답하고, AI 가 시켜도 부품을 움직이지 않아요 */
    @Test fun m03_easyAsk() {
        freshCar(); AppGraph.lastReport.value = null
        easy {
            ui { DiagRunner.reset(); DiagRunner.start(); Ui.openAi() }; checked(); Thread.sleep(600)
            fun ask(q: String, want: String) { type(q); desc("보내기"); until("'$q' 답", 30_000) { DiagRunner.state.value.let { it.aiBusy == null && it.chat.lastOrNull()?.mine == false && it.chat.getOrNull(it.chat.size - 2)?.text == q } }; val a = DiagRunner.state.value.chat.last().text; assertTrue("'$q' 의 답: $a", want in a); until("'$q' 의 답이 밀지 않아도 보이기", 5_000) { has(want) } }
            ask("이대로 타도 돼?", "빨리 고쳐야 해요"); ask("지금 고장 뭐 있어?", "찾은 문제"); ask("점화코일이 뭐야?", "의심되는 곳"); ask("브레이크가 안 들어요", "타지 마세요"); ask("P0420 뭐야?", "급한 고장은 아니에요"); ask("정비소 가서 뭐라고 말해?", "P0300"); ask("강제구동 해 줘", "정비소에 맡기는 게"); ask("정기검사 통과할까?", "미리 볼 수 있어요"); see("정기검사 미리 보기")
            val r = AppGraph.tools.call("actuator_run", mapOf("mode08_tid" to "01")); assertTrue(r.text, r.isError && "전문가용" in r.text); assertTrue("ordinary car owner" in AppGraph.tools.call("diagnose", mapOf("action" to "state")).text)
        }
    }

    /** 연결이 끊긴 채 다시 점검하면 까닭을 말하고 보던 결과는 남겨요. 전에 읽은 것을 지금 읽은 것처럼 보여 주지 않아요 */
    @Test fun m05_easyNoCar() {
        freshCar(); ui { DiagRunner.reset() }; val s = AppGraph.settings
        easy {
            try {
                ui { DiagRunner.start(); Ui.openAi() }; checked(); see("데모 차량의 결과예요"); AppGraph.disconnect(); s.adapterType = AdapterType.WIFI; s.wifiHost = "127.0.0.1"; s.wifiPort = "9"
                key("다시 점검"); until("연결 안 됨", 40_000) { DiagRunner.state.value.let { it.phase == DiagRunner.Phase.RESULT && it.error != null } }; see("연결하지 못했어요"); see("진단기 연결"); see("엔진이 고르게 돌지 않아요")
                ui { easySymptoms() }; tap("엔진 온도가 올라가요"); until("증상으로 이어 보기", 40_000) { DiagRunner.state.value.let { it.phase == DiagRunner.Phase.RESULT && it.offline != null } }; see("고른 증상만으로 봤어요"); see("지금 타지 마세요")
            } finally { s.adapterType = AdapterType.DEMO; AppGraph.connect(false) }
        }
    }

    /** 두 방식은 같은 결과를 봐요. 바꿔도 다시 읽지 않고, 고른 것이 남아요 */
    @Test fun m04_switchMode() {
        scanned(); ui { DiagRunner.reset(); DiagRunner.start() }; checked(); val id = DiagRunner.state.value.id
        easy {
            see("결과 보기"); key("전문가용"); see("고장코드 검색"); assertEquals("pro", AppGraph.settings.mode); tap("AI 진단"); see("의심 원인"); assertEquals(id, DiagRunner.state.value.id)
            ui { Ui.goHome(); Ui.openSettings("mode") }; tapHas("쉬운 말로 알려"); see("결과 보기"); assertEquals("easy", AppGraph.settings.mode); tap("결과 보기"); see("정비소에서 이렇게 말해 보세요"); assertEquals(id, DiagRunner.state.value.id)
            ui { Ui.goHome() }; tap("지난 점검"); tapHas("엔진이 고르게 돌지 않아요"); see("고장코드 P0")
        }
        // 전에 쓰던 사람에게도 한 번 물어봐요. 고르기 전에는 뒤로 가기로 닫히지 않아요
        ui { AppGraph.settings.mode = ""; Ui.goHome(); Ui.mode.value = null }; see("어떻게 쓰실 거예요?"); d.pressBack(); Thread.sleep(700); see("어떻게 쓰실 거예요?"); tap("일반인용"); see("증상으로 찾기"); ui { Ui.setMode(Mode.PRO) }
    }

    // ── 환경설정 ──

    @Test fun g01_settings() {
        home(); key("환경설정"); Thread.sleep(400)
        fun pane(id: String, title: String) { ui { Ui.goHome(); Ui.openSettings(id) }; see(title); Thread.sleep(300) }
        pane("link", "데모 차량"); tap("블루투스"); Thread.sleep(400); tap("와이파이"); see("진단기 IP"); tap("USB 유선"); see("속도"); tap("데모 차량"); assertEquals(AdapterType.DEMO, AppGraph.settings.adapterType); key("통신 연결".takeIf { !AppGraph.conn.value.connected } ?: "다시 연결"); until("연결", 30_000) { AppGraph.conn.value.connected && AppGraph.conn.value.busy == null }
        key("어댑터 맞춤"); until("어댑터 맞춤", 40_000) { AppGraph.conn.value.steps.size >= 7 && AppGraph.conn.value.busy == null }; see("등급")
        pane("car", "제조사"); pane("view", "화면 밝기"); tapHas("어둡게"); assertEquals("dark", Ui.dark.value); tap("밝게"); tap("현장용어 덧붙이기"); assertTrue(Ui.shopTerms.value); tap("현장용어 덧붙이기"); assertTrue(!Ui.shopTerms.value)
        pane("update", "지금 버전"); key("업데이트 확인"); until("업데이트 확인", 40_000) { has("최신이에요") || has("새 버전") || has("못") }
        pane("log", "모인 기록"); key("기록 보내기"); outside("기록 보내기")
        val sent = java.io.File(inst.targetContext.cacheDir, "exports").listFiles()!!.filter { "_기록_" in it.name }.maxByOrNull { it.lastModified() }!!.readText()
        assertTrue("보낸 기록에 차가 안 적혔어요", "KNAGT41AXM5******" in sent && "7E8" in sent); val open = sent.lineSequence().filter { l -> listOf("123456", "31 32 33 34 35 36", "313233343536").any { it in l } }.toList(); assertTrue("보낸 기록에 차대번호가 남았어요: ${open.take(3).map { it.take(300) }}", open.isEmpty()); pane("about", "알아 두세요"); key("개인정보"); see("이 기기에만 남는 것"); see("Claude API 에 물을 때"); back(); see("알아 두세요"); key("오픈소스"); see("OkHttp"); see("OBDb")
    }

    @Test fun g02_aiPane() {
        ui { Ui.openSettings("ai") }
        // 램이 모자란 기기에서는 고를 수 없고 그 까닭을 말해야 해요
        if (dev.semanti.scan.ai.LocalModels.recommended(inst.targetContext) == null) see("돌리기 어려워요") else { tap("기기 안 AI"); see("모델"); see("받기") }
        tap("Claude API"); see("API 키"); tap("집 컴퓨터 AI"); see("서버 주소"); tap("Claude 앱"); see("비밀값 만들기"); tap("AI 안 쓰기"); assertEquals("", AppGraph.settings.aiMode)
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
            tool("battery"); see("진단 단자 전압"); key("측정 시작"); see("크랭킹 최저 전압", 90_000); see("판정")
            listOf("obd", "trip", "nvh", "actuator", "special", "signals:0", "ecuinfo", "lookup", "history:0", "history:2", "vehicles").forEach { tool(it); assertTrue("$it 화면에서 앱이 사라졌어요", d.hasObject(By.pkg(pkg))) }
            // 시운전 감시: 달리면 떨어지는 브레이크 공기압을 잡아요
            tool("trip"); key("감시 시작"); until("트럭 시운전", 90_000, { TripRunner.state.value }) { TripRunner.state.value.events.any { it.kind == "air_low" } }; see("달리는데 브레이크 공기압이 낮아요"); key("끝내기"); until("끝내기", 20_000) { !TripRunner.state.value.running }; TripRunner.past.value.firstOrNull()?.let { TripRunner.delete(it.at) }
            // 키를 끈 차: 까닭을 말해 주고, 키를 켜면 다시 찾아요
            (AppGraph.demoCar as dev.semanti.scan.core.sim.FakeTruck).ignition = false
            tool("truck"); key("다시 찾기"); see("못 찾았어요", 120_000); see("배터리 차단 스위치"); home(); see("차가 답하지 않아요")
            (AppGraph.demoCar as dev.semanti.scan.core.sim.FakeTruck).ignition = true
            tap("통신 찾기"); key("통신 찾기"); until("키를 켠 뒤 찾기", 120_000) { AppGraph.conn.value.let { it.busy == null && it.truck != null } }; see("WWH-OBD")
        } finally {
            AppGraph.lastReport.value = null; ui { AppGraph.applyVehicle(car) }; until("승용차로 돌아오기", 90_000) { AppGraph.conn.value.let { it.connected && it.truck == null && it.busy == null } }; assertFalse(dev.semanti.scan.core.heavy.Volts.truck)
            tool("truck"); assertTrue("승용차인데 앞 트럭의 통신 실패가 남아 있어요", !has("못 찾았어요")); home()
        }
    }

    // ── 테슬라 ──

    /** 테슬라를 고르면 듣기만 하는 연결로 다시 붙어서 점검 · 센서 · 경고 · AI 진단이 이어지고, 블루투스 열쇠도 등록돼요. 다른 차로 돌아오면 평소처럼 돼요 */
    @Test fun t04_tesla() {
        freshCar(); AppGraph.lastReport.value = null; val car = AppGraph.currentVehicle.value!!; val t = TeslaRunner.state; TeslaRunner.demoFresh()
        tidy("t04_tesla", {
            AppGraph.lastReport.value = null; if (AppGraph.currentVehicle.value?.id != car.id || AppGraph.elm?.listenOnly != false) { ui { AppGraph.applyVehicle(car) }; until("뒷정리", 90_000) { AppGraph.conn.value.let { it.connected && it.busy == null } && AppGraph.elm?.listenOnly == false } }
        }) {
            ui { dev.semanti.scan.ui.saveAndApplyVehicle(dev.semanti.scan.core.vehicle.VehicleRecord("walkT", plate = "123가4568", brand = dev.semanti.scan.core.vehicle.Brand.TESLA, model = "모델 Y", year = 2021, fuel = "전기")) }
            until("가상 테슬라 연결", 60_000, { AppGraph.conn.value }) { AppGraph.conn.value.let { it.connected && it.busy == null } && t.value.wired }; home(); see("테슬라 연결"); see("해당 없음")
            tap("테슬라 연결"); see("어댑터 케이블"); until("값과 경고 한 바퀴", 120_000, { t.value.busy }) { t.value.busy == null && t.value.snap.alertsAt > 0 }; assertEquals("LRWYGCEK5MC123456", AppGraph.currentVehicle.value?.vin)
            key("점검"); see("떠 있는 경고"); see("셀 전압이 벌어짐"); see("배터리 건강"); ui { Ui.openTool("tesla:2") }; see("셀 전압 96개"); tapAcross("타이어·브레이크", "구동 배터리"); see("앞 왼쪽 디스크")
            home(); tap("고장코드 검색"); until("경고 듣기", 120_000) { AppGraph.lastReport.value != null && !ScanRunner.state.value.busy }; see("배터리 제어기"); assertTrue("테슬라에 소거 단추가 있어요", !has("전체 소거")); tap("고장코드"); tapHas("BMS_a064"); see("고치면 저절로 사라져요"); if (inst.targetContext.resources.configuration.screenWidthDp < 840) back()
            tool("obd"); see("테슬라에서는 쓰지 않는 기능이에요"); key("테슬라 화면"); see("앞 왼쪽 디스크"); ui { Ui.openTool("tesla:0") }; see("블루투스 연결"); tap("블루투스 연결"); until("블루투스", 20_000, { t.value.keyError }) { t.value.key == TeslaRunner.Key.NEED }; tap("열쇠 등록"); see("지금 카드 키를 대 주세요"); until("열쇠 등록", 30_000, { t.value.keyError }) { t.value.key == TeslaRunner.Key.ON && t.value.keyAt > 0 }; see("주행가능거리")
            // 공기압은 보통 케이블이 이어 주지 않는 통신선에 있어서 블루투스로만 나와요
            ui { Ui.openTool("tesla:2") }; see("뒤 오른쪽 공기압")
            home(); ui { DiagRunner.reset() }; tap("AI 진단"); see("충전이 안 돼요"); assertTrue("전기차에 엔진 증상이 나와요", !has("스타터가 안 돌아요")); tap("방금 검색한 결과로"); until("테슬라 진단", 60_000, { DiagRunner.state.value.error }) { DiagRunner.state.value.phase == DiagRunner.Phase.RESULT }; see("고전압 배터리")
            ui { DiagRunner.ask("타이어 공기압 얼마야?") }; until("묻고 답하기", 60_000, { DiagRunner.state.value.chat.lastOrNull()?.text }) { DiagRunner.state.value.aiBusy == null && DiagRunner.state.value.chat.lastOrNull()?.let { !it.mine && it.read?.rows.orEmpty().any { r -> "뒤 오른쪽" in r.name } } == true }
            listOf("battery", "trip", "actuator", "special", "signals:0", "ecuinfo", "nvh", "recall", "history:0", "history:2", "vehicles", "manualweb:0").forEach { tool(it); assertTrue("$it 화면에서 앱이 사라졌어요", d.hasObject(By.pkg(pkg))) }
            assertEquals("차에 무언가를 보냈어요", 0, (AppGraph.demoCar as dev.semanti.scan.core.sim.FakeTesla).sent)
            // 테슬라 값을 듣고 있는 화면에서 바로 다른 차를 골라도, 늦게 온 값이 테슬라를 다시 고르지 않아요
            ui { Ui.openTool("tesla:2") }; see("셀 전압 96개"); Thread.sleep(1500); ui { AppGraph.applyVehicle(car) }; until("다른 차로 돌아오기", 90_000, { AppGraph.conn.value }) { AppGraph.conn.value.let { it.connected && it.busy == null } && AppGraph.elm?.listenOnly == false }
            Thread.sleep(3000); assertEquals("고른 차가 바뀌었어요", car.id, AppGraph.currentVehicle.value?.id); assertFalse(TeslaRunner.state.value.wired)
            home(); see("OBD-II"); assertTrue("앞 테슬라의 칩이 남아 있어요", !has("테슬라 연결")); scanned()
        }
    }

    /** 키를 끈 채 꽂은 승용차: '고장코드 없음'이라고 하지 않고 까닭을 말해 주며, 키를 켜면 다시 연결하지 않아도 이어져요 */
    @Test fun t02_keyOff() {
        AppGraph.demoKeyOff = true; AppGraph.lastReport.value = null
        try {
            AppGraph.disconnect(); AppGraph.settings.adapterType = AdapterType.DEMO; AppGraph.connect(false); assertTrue("진단기 연결", AppGraph.conn.value.connected); home(); see("차가 답하지 않아요"); see("다시 찾기")
            // 키를 켜 달라고 하고 기다려요. 멈추면 까닭을 말하고, 결과로 남기지 않아요
            Guiding.demoHands = false; tap("고장코드 검색"); see("키를 켜 주세요", 40_000); tap("멈추기"); until("답이 없다고 알려 주기", 40_000) { ScanRunner.state.value.error != null }; see("차가 답하지 않아요"); assertEquals("답이 없던 검색은 결과로 남기지 않아요", null, AppGraph.lastReport.value)
            tool("obd"); see("차가 답하지 않아요"); ui { LiveState.data.clear(); Ui.goHome(); Ui.openLive() }; see("차가 답하지 않아요")
            AppGraph.demoCar!!.ignition = true
            until("키를 켠 뒤 저절로 값이 나오기", 40_000) { LiveState.data["rpm"]?.isNotEmpty() == true }; assertTrue("차대번호까지 이어서 읽기", AppGraph.conn.value.vin != null); home(); until("알림 닫기", 5000) { !has("차가 답하지 않아요") }
            tap("고장코드 검색"); until("키를 켠 뒤 검색", 60_000) { AppGraph.lastReport.value != null && !ScanRunner.state.value.busy }; assertTrue("ABS·에어백까지 찾기", AppGraph.lastReport.value!!.systems.count { it.state.answered } >= 7)
            // 붙은 뒤에 키를 껐어도: 켜 달라고 하고, 켜면 다시 누르지 않아도 이어서 검색해요
            AppGraph.demoCar!!.ignition = false; AppGraph.lastReport.value = null; Guiding.demoHands = true; ScanRunner.start(ScanRunner.Request()); see("키를 켜 주세요", 40_000); until("켜자마자 이어서 검색", 90_000) { AppGraph.lastReport.value != null && !ScanRunner.state.value.busy }
        } finally { AppGraph.demoKeyOff = false; freshCar(); AppGraph.lastReport.value = null }
    }

    /** 진단기를 뽑아 다른 차에 옮겨 꽂기: 끊긴 걸 알려 주고, 앞 차의 결과를 이 차의 것으로 보여 주지 않아요 */
    @Test fun t03_swapCar() {
        freshCar(); ScanRunner.start(ScanRunner.Request()); until("첫 차 검색", 60_000) { !ScanRunner.state.value.busy && AppGraph.lastReport.value != null }; tool("obd:4"); see("KNAGT41AXM5123456", 20_000)
        fun pull() { (AppGraph.demoCar as dev.semanti.scan.core.sim.FakeElm327).unplugged = true }
        try {
            AppGraph.demoVin = "KMHL14JA5MA098765"; pull(); until("뽑힌 걸 알아채기", 20_000) { !AppGraph.conn.value.connected }; home(); see("진단기와 연결이 끊겼어요"); tap("다시 연결")
            until("다른 차에 붙기", 40_000) { AppGraph.conn.value.let { it.connected && it.vin == AppGraph.demoVin && it.busy == null } }; see("다른 차에 꽂혔어요"); assertEquals("앞 차의 결과가 남아 있어요", null, AppGraph.lastReport.value)
            ui { Ui.goHome(); Ui.openScan(null, null) }; see("아직 검색한 적이 없어요"); tool("obd:4"); see("KMHL14JA5MA098765", 20_000)
            // 센서데이터를 보다가 끊기면 저절로 다시 붙어요
            ui { Ui.goHome(); Ui.openLive() }; until("값", 30_000) { LiveState.data["rpm"]?.isNotEmpty() == true }; pull(); val at = System.currentTimeMillis()
            until("저절로 다시 붙어 값이 이어지기", 50_000) { LiveState.lastValue > at + 1000 && AppGraph.conn.value.connected }
        } finally { AppGraph.demoVin = null; freshCar(); AppGraph.lastReport.value = null }
    }

    /** 떼고 나서 꽂기 전에 다음 차를 고르기: 앞 차의 사양 · 고장코드 · 차대번호가 남지 않고, 앞 차의 기록도 그대로예요 */
    @Test fun t05_nextCar() {
        scanned(); val car = AppGraph.currentVehicle.value!!; val vin = AppGraph.conn.value.vin!!; fun blanks() = spots(By.pkg(pkg).text("–")).size
        tidy("t05_nextCar", { ui { AppGraph.applyVehicle(car) }; freshCar(); AppGraph.lastReport.value = null }) {
            tool("ecuinfo"); see("읽은 항목"); val none = blanks(); key("전체 읽기"); until("시스템 사양 읽기", 60_000) { !has("읽는 중") && blanks() < none }
            AppGraph.disconnect(); ui { dev.semanti.scan.ui.saveAndApplyVehicle(dev.semanti.scan.core.vehicle.VehicleRecord("walkN", vin = AppGraph.vinHere(), brand = car.brand, model = "모하비", year = 2012)) }
            see("고장코드 검색을 한 번 하면"); until("앞 차의 사양 비우기", 5000, { blanks() }) { blanks() >= 2 }
            ui { Ui.goHome(); Ui.openScan(null, null) }; see("아직 검색한 적이 없어요"); ui { Ui.goHome(); Ui.openSettings("car") }; see("모하비"); assertTrue("앞 차의 차대번호가 남아 있어요", !has(vin))
            assertEquals("앞 차의 기록이 바뀌었어요", car.model, AppGraph.vehicles.value.first { it.vin == vin }.model)
        }
    }

    /** 모든 칸을 한 번씩 열어 봐요: 하나라도 열다가 꺼지면 여기서 걸려요 */
    @Test fun h01_openEverything() {
        scanned()
        listOf("obd", "trip", "battery", "nvh", "actuator", "special", "signals:0", "signals:1", "signals:2", "ecuinfo", "truck", "tesla:0", "tesla:1", "tesla:2", "lookup", "manualweb:0", "manualweb:1", "manualweb:2", "recall", "utility:0", "utility:1", "utility:2", "utility:3", "history:0", "history:1", "history:2", "repair", "vehicles").forEach { tool(it); assertTrue("$it 화면에서 앱이 사라졌어요", d.hasObject(By.pkg(pkg))) }
        d.pressBack(); assertTrue(d.hasObject(By.pkg(pkg)))
        // 끊긴 상태에서도 열리는지
        AppGraph.disconnect(); listOf("obd", "trip", "battery", "nvh", "actuator", "special", "signals:0", "ecuinfo", "truck", "tesla").forEach { tool(it); assertTrue("끊긴 채 $it 화면에서 앱이 사라졌어요", d.hasObject(By.pkg(pkg))) }; ui { Ui.openLive() }; Thread.sleep(1500); ui { Ui.openAi() }; Thread.sleep(500)
    }

    /** 목록을 밀어 봐도 멈추지 않는지 */
    @Test fun h02_scrollLists() { freshCar(); ui { Ui.openLive() }; Thread.sleep(1500); repeat(4) { d.swipe(d.displayWidth / 2, d.displayHeight * 3 / 5, d.displayWidth / 2, d.displayHeight / 5, 8); Thread.sleep(200) }; repeat(4) { d.swipe(d.displayWidth / 2, d.displayHeight / 4, d.displayWidth / 2, d.displayHeight * 3 / 5, 8); Thread.sleep(200) }; assertTrue(d.hasObject(By.pkg(pkg))) }
}
