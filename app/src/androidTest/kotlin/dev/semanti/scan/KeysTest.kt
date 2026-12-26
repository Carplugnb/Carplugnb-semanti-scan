package dev.semanti.scan

import android.graphics.Point
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.sim.FakeElm327
import dev.semanti.scan.core.tools.ToolResult
import dev.semanti.scan.ui.LiveState
import dev.semanti.scan.ui.Tab
import dev.semanti.scan.ui.Mode
import dev.semanti.scan.ui.Ui
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import kotlin.concurrent.thread

/**
 * 기능 점검: WalkTest 가 지나가지 않는 기능키와 창, 기기 밖과 잇는 길(와이파이 진단기 · 집 컴퓨터 AI · Claude 앱 다리 · 업데이트 받기)을 하나씩 써 봐요.
 * 마지막에는 화면마다 바닥 기능키를 하나도 빼지 않고 눌러 보고, 눌러도 아무 변화가 없는 키를 keys.txt 에 적어요.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class KeysTest : Hand() {
    private val ctx get() = inst.targetContext
    private fun idle() = !ScanRunner.state.value.busy && AppGraph.lastReport.value != null
    /** 단추와 뒤 화면의 기능키가 같은 이름일 때 창 안의 것(위쪽)을 눌러요 */
    private fun tapTop(text: String) = hit(fresh(8000) { d.findObjects(By.pkg(pkg).text(text)).map { it.visibleCenter }.minByOrNull { it.y } } ?: throw AssertionError("'$text' 가 화면에 없어요"))
    private fun codes(): List<String> = ObdService(AppGraph.elm!!).readDtcs(Dtc.Kind.STORED).map { it.code }

    // ── 고장코드 ──

    @Test fun k01_scanModes() {
        freshCar()
        fun go(k: String, ms: Long): Int { home(); tap("차량 진단"); see("전체 검색"); AppGraph.lastReport.value = null; key(k); until("$k 결과", ms) { idle() }; Thread.sleep(900); return AppGraph.lastReport.value!!.systems.count { it.state.answered } }
        val engine = go("엔진만", 40_000); assertTrue("엔진만 검색인데 코드가 없어요", AppGraph.lastReport.value!!.obdDtcs.isNotEmpty())
        val all = go("전체 검색", 60_000); assertTrue("전체 검색($all)이 엔진만($engine)보다 많이 찾아야 해요", all > engine)
        val deep = go("정밀 검색", 300_000); assertTrue("정밀 검색($deep)이 전체 검색($all)보다 적게 찾으면 안 돼요", deep >= all)
        // 찾기 · 다시 검색 · 다른 기능으로 넘어가기
        tap("시스템"); key("찾기"); type("7E1"); see("변속기 TCM"); until("찾기로 좁히기", 4000) { !has("엔진 ECM") }; key("찾기"); see("엔진 ECM")
        key("진단 리포트"); see("리포트로 만들 검색"); back(); key("센서데이터"); until("센서데이터로") { Ui.place.value.tab == Tab.LIVE }; back(); key("부가기능"); until("부가기능으로") { Ui.place.value.tool == "special" }; back()
        val at = AppGraph.lastReport.value!!.startedAt; key("전체 다시 검색"); until("다시 검색", 60_000) { idle() && AppGraph.lastReport.value!!.startedAt > at }
        key("AI 진단"); until("고장코드에서 AI 진단으로", 60_000) { Ui.place.value.tab == Tab.AI && DiagRunner.state.value.phase == DiagRunner.Phase.RESULT }
    }

    @Test fun k02_codeDetail() {
        freshCar(); AppGraph.lastReport.value = null; scanned(); ui { Ui.goHome(); Ui.openScan(null, null) }; Thread.sleep(600); tap("고장코드"); tapHas("C1611"); see("상세")
        tapHas("고장상황 · 발생 횟수"); until("제어기에 저장된 고장상황", 15_000) { has("고장상황:") }
        // 내가 적은 설명이 표에도 나오고, 지우면 원래대로
        tapHas("설명 적기"); see("C1611 설명"); type("시험으로 적은 설명"); tapTop("저장"); until("적은 설명이 표에", 6000) { has("시험으로 적은 설명") }; tapHas("설명 고치기"); type(""); tapTop("저장"); until("설명 지우기", 5000) { !has("시험으로 적은 설명") }
        // 이 시스템만 소거: 가상 차의 ABS 는 지금도 고장이라 바로 다시 떠요. 그 코드만 말해야 하고, 다른 시스템의 코드는 남아야 해요
        see("길게 눌러 이 시스템 소거"); hold("길게 눌러 이 시스템 소거"); until("한 시스템만 소거", 60_000, { ScanRunner.state.value }) { ScanRunner.state.value.let { !it.busy && it.message?.contains("다시 뜬 코드") == true } }
        val m = ScanRunner.state.value.message!!; assertTrue("소거하지 않은 코드를 말해요: $m", m.contains("C1611") && !m.contains("P0300")); assertTrue("다른 시스템 코드까지 지워졌어요", codes().contains("P0300"))
        // 엔진만 소거하면 엔진 코드만 없어져요
        ui { Ui.goHome(); Ui.openScan(null, 0x7E0 to "엔진 ECM") }; Thread.sleep(900); hold("소거"); until("엔진만 소거", 60_000, { ScanRunner.state.value }) { ScanRunner.state.value.let { !it.busy && it.message?.contains("고장코드가 없어요") == true } }
        assertTrue("엔진 코드가 남았어요", codes().isEmpty()); assertTrue("ABS 코드까지 없어졌어요", AppGraph.lastReport.value!!.systems.any { s -> s.dtcs.any { it.code == "C1611" } }); freshCar(); AppGraph.lastReport.value = null
    }

    /** AI 가 고장코드를 지우려 하면 사람이 길게 눌러야만 지워져요 */
    @Test fun k03_aiApproval() {
        freshCar(); home(); var got: ToolResult? = null
        fun ask() = thread { got = null; got = AppGraph.tools.call("obd_clear_dtcs", mapOf("reason" to "시험")) }
        var t = ask(); see("AI 가 승인을 기다려요"); tap("거부"); t.join(8000); assertTrue("거부했는데 지웠다고 해요: ${got?.text}", got!!.isError); assertTrue("거부했는데 코드가 지워졌어요", codes().contains("P0300"))
        t = ask(); see("길게 눌러 허용"); tap("길게 눌러 허용"); Thread.sleep(2500); assertTrue("짧게 눌렀는데 허용됐어요", ApprovalCenter.current.value != null && t.isAlive)
        hold("길게 눌러 허용"); t.join(30_000); assertFalse("허용했는데 안 됐어요: ${got?.text}", got!!.isError); assertTrue("허용했는데 코드가 남았어요", codes().isEmpty())
        // 바닥의 '길게 누르기' 키도 톡 건드려서는 아무 일도 없어야 해요(기기에서 애니메이션을 꺼 뒀을 때 바로 실행되던 적이 있어요)
        freshCar(); AppGraph.lastReport.value = null; scanned(); ui { Ui.goHome(); Ui.openScan(null, null) }; Thread.sleep(700); key("전체 소거"); Thread.sleep(2000); assertFalse("톡 건드렸는데 지우기 시작했어요", ScanRunner.state.value.busy); assertTrue(codes().contains("P0300"))
        tool("actuator"); tapHas("증발가스 누설 검사"); key("시작"); Thread.sleep(1500); assertFalse("톡 건드렸는데 구동을 시작했어요", has("작동 중") || has("준비 중")); AppGraph.lastReport.value = null
    }

    // ── 센서데이터 ──

    @Test fun k04_liveTools() {
        freshCar(); LiveState.markers.clear(); ui { Ui.openLive() }; until("값", 15_000) { LiveState.data["rpm"]?.isNotEmpty() == true }
        // 단위 바꾸기
        val c = spots(By.pkg(pkg).text("°C")); if (c.isNotEmpty()) { hit(c.first()); see("°F"); hit(spots(By.pkg(pkg).text("°F")).first()) }
        // 시점 표시 · 초기화 · 그래프 시간
        key("시점 표시"); until("시점 표시") { LiveState.markers.isNotEmpty() }; key("초기화"); until("초기화") { LiveState.markers.isEmpty() && LiveState.resetAt > 0 }
        key("그래프 시간 5분"); until("그래프 시간") { LiveState.windowS == 300 }; key("그래프 시간 30초"); until("그래프 시간") { LiveState.windowS == 30 }
        // A·B 커서: 그래프 두 곳을 눌러 사이의 차이
        desc("그래프"); see("최대"); Thread.sleep(2500); key("A·B 커서"); assertTrue(LiveState.abMode)
        fun chart(part: Float) { val y = spots(By.pkg(pkg).textStartsWith("최대")).minByOrNull { it.y }!!.y; hit(Point((d.displayWidth * part).toInt(), y + (56 * ctx.resources.displayMetrics.density).toInt())) }
        chart(0.25f); see("한 번 더 누르면 B 지점"); Thread.sleep(700); chart(0.55f); see("A→B"); key("A·B 커서"); key("시작"); assertFalse(LiveState.paused); desc("텍스트")
        // 사용자 그룹: 저장 → 고르기 → 지우기
        val group = { spots(By.pkg(pkg).textStartsWith(LiveState.group?.removePrefix("u:") ?: "직접 고른 항목")).minByOrNull { it.y }!! }
        hit(group()); tap("지금 항목을 사용자 그룹으로 저장"); type("시험 묶음"); tapTop("저장"); until("그룹 저장") { LiveState.group == "u:시험 묶음" }
        hit(group()); tap("사용자 그룹 관리"); see("시험 묶음 ("); tap("삭제"); tap("닫기")
        // 항목 고르기
        key("항목선택"); see("항목 고르기"); type("산소"); tapRow("산소"); tap("적용"); until("고른 항목이 표에") { LiveState.group == null }; ui { LiveState.selected = listOf("rpm", "coolant"); LiveState.windowS = 60 }
        if (ctx.resources.configuration.screenWidthDp > 840) { key("전체보기"); assertTrue(LiveState.twoCol); key("한 단으로"); assertFalse(LiveState.twoCol) }
        key("멀티 데이터"); until("멀티 데이터") { Ui.place.value.multi }; key("엔진 데이터만"); until("엔진만") { !Ui.place.value.multi }
    }

    @Test fun k05_wiggle() {
        freshCar(); ui { LiveState.selected = listOf("rpm"); LiveState.group = null; Ui.openLive() }; until("값", 15_000) { LiveState.data["rpm"]?.isNotEmpty() == true }
        key("위글 테스트"); see("배선·커넥터를 흔들면서"); val box = spot(By.pkg(pkg).checkable(true).checked(false), 3000); if (box != null) hit(box); type("5000", 0); tap("켜기"); until("위글 켜기") { LiveState.wiggle && LiveState.limits.isNotEmpty() }
        if (LiveState.holeOnly) see("기준을 벗어난 구간 1", 10_000); key("위글 테스트"); tap("끄기"); until("위글 끄기") { !LiveState.wiggle && LiveState.limits.isEmpty() }; ui { LiveState.holeOnly = false }
    }

    // ── 소리 · 배터리 ──

    @Test fun k06_guidedRecording() {
        freshCar(); tool("nvh:0"); tap("공회전"); key("녹음 시작"); see("아래대로 준비하고"); tap("취소"); see("취소했어요")
        key("녹음 시작"); see("아래대로 준비하고"); tapTop("녹음 시작"); see("녹음 중"); until("안내 녹음 끝", 90_000) { GuidedCapture.phase.value == null }; Thread.sleep(800)
        assertTrue("결과가 화면에 없어요", has("떨림") || has("소리") || has("못"))
        // 시동 걸 때: 걸라고 할 때까지, 그리고 걸 때까지 기다려요. 다른 상황을 고르면 앞 결과는 사라져요
        tap("시동 걸 때"); key("녹음 시작"); see("아래대로 준비하고"); tapTop("녹음 시작"); see("지금 시동을 거세요", 20_000); until("시동 녹음 끝", 90_000) { GuidedCapture.phase.value == null }; see("시동 흐름"); see("크랭킹 시간"); tap("공회전"); Thread.sleep(500)
        key("AI 진단"); until("소리 증상으로 진단", 60_000) { Ui.place.value.tab == Tab.AI && DiagRunner.state.value.session?.facts?.symptom in setOf("s_idleshake", "s_enginenoise") }   // 마이크에 고장 소리로 볼 만한 것이 들어왔으면 소리 증상으로
    }

    @Test fun k07_soundCompare() {
        freshCar(); AppGraph.saveProfiles(emptyList()); tool("nvh:1")
        fun can(k: String) = Ui.slots["main"]!!.shown?.keys?.any { it.label == k && it.enabled } == true
        key("녹음"); until("녹음", 30_000) { can("기준 저장") && can("녹음") }
        key("기준 저장"); see("기준으로 저장"); type("시험 기준"); tapTop("저장"); until("기준 저장") { AppGraph.soundProfiles.value.any { it.label == "시험 기준" } }; tapHas("시험 기준"); see("비교")
        key("두 곳 비교"); see("A 지점을 저장했어요"); key("녹음"); until("B 녹음 시작", 5000) { !can("녹음") }; until("B 녹음", 30_000) { can("녹음") && can("B 와 비교") }; key("B 와 비교"); see("dB 차이"); tapHas("지우기"); until("기준 지우기") { AppGraph.soundProfiles.value.isEmpty() }
    }

    @Test fun k08_batteryStopAndDiagnose() {
        freshCar(); tool("battery"); key("측정 시작"); Thread.sleep(1500); key("멈추기"); until("멈추기", 8000) { spots(By.pkg(pkg).text("측정 시작")).isNotEmpty() }
        key("AI 진단"); until("배터리 증상으로 진단", 60_000) { Ui.place.value.tab == Tab.AI && DiagRunner.state.value.session?.facts?.symptom == "s_battery" && DiagRunner.state.value.phase == DiagRunner.Phase.RESULT }
    }

    // ── 정의를 넣어 쓰는 기능 ──

    @Test fun k09_specialDefinition() {
        freshCar(); AppGraph.saveSpecials(emptyList()); tool("special"); key("정의 넣기"); see("부가기능 정의 넣기")
        type("""{"functions":[{"id":"sas_t","name":"SAS 영점(시험)","category":"sas","ecu":"7D1","engine":"any","steps":[{"send":"22F190"},{"send":"3101FF01","prompt":"핸들을 정중앙에 두세요"},{"send":"3103FF01","expect":"7103FF0100","poll":true,"timeoutS":5},{"send":"1101"}]}]}""")
        tap("추가"); see("정의 1개를 넣었어요"); tap("확인"); see("조향각 센서(SAS)"); see("SAS 영점(시험)"); tap("단계 보기"); see("핸들을 정중앙에")
        see("길게 눌러 실행"); hold("길게 눌러 실행"); see("직접 해 주세요"); tap("했어요, 계속"); see("완료", 30_000)
        // 사람이 중단하면 거기서 멈춰야 해요
        Thread.sleep(800); seeUp("길게 눌러 실행"); hold("길게 눌러 실행"); see("직접 해 주세요"); tap("중단"); see("중단했어요", 15_000); tapHas("지우기"); until("정의 지우기") { AppGraph.specials.value.isEmpty() }
        // 형식이 틀린 글은 까닭을 말해 줘요
        key("정의 넣기"); type("{틀린 글"); tap("추가"); see("형식 오류"); tap("확인")
    }

    @Test fun k10_actuatorDefinition() {
        freshCar(); AppGraph.saveActuators(emptyList()); tool("actuator"); key("정의 넣기"); see("구동 정의 넣기")
        type("""{"tests":[{"id":"fan_t","name":"냉각팬 구동(시험)","group":"냉각","ecu":"7E0","control":"2F123403FF","release":"2F123400","maxSeconds":3,"engine":"any"},{"id":"srs_t","name":"에어백 시험","group":"에어백","ecu":"7D2","control":"2F123403FF","release":"2F123400","maxSeconds":3}]}""")
        tap("추가"); see("정의 2개를 넣었어요"); tapHas("에어백 시험"); see("실행 불가"); tapHas("냉각팬 구동(시험)"); key("시간 −"); see("2초"); key("시간 +"); see("3초"); hold("시작"); until("구동 끝", 30_000) { spots(By.pkg(pkg).text("완료")).isNotEmpty() }
        key("고른 정의 지우기"); until("정의 지우기") { AppGraph.actuators.value.none { it.id == "fan_t" } }; AppGraph.saveActuators(emptyList())
    }

    @Test fun k11_makerItems() {
        freshCar(); AppGraph.signalSet.value = dev.semanti.scan.core.vehicle.SignalSet.parse("시험 정의", """{"commands":[{"hdr":"7E1","rax":"7E9","cmd":{"22":"F190"},"signals":[{"id":"T1","name":"Transmission fluid temperature","path":"Transmission","fmt":{"len":8,"add":-40,"unit":"celsius"}}]},{"hdr":"7E5","rax":"7ED","cmd":{"22":"ABCD"},"signals":[{"id":"X1","name":"Nobody answers","path":"Engine","fmt":{"len":8,"unit":"celsius"}}]}]}""")
        try {
            AppGraph.saveSignalAlive(null); tool("signals:0"); key("응답 확인"); until("응답 확인", 40_000) { SensorHunt.state.value.job == null && AppGraph.signalAlive.value != null }; assertEquals("답하는 항목만 남아야 해요: ${AppGraph.signalAlive.value}", 1, AppGraph.signalAlive.value!!.size)
            see("7E1 22F190"); assertFalse("답 없는 항목이 보여요", has("7E5 22ABCD")); key("답하는 것만"); see("7E5 22ABCD"); tapHas("7E1 22F190"); key("고른 것 비우기"); key("응답 확인 결과 지우기"); until("결과 지우기") { AppGraph.signalAlive.value == null }
            key("정의 바꾸기"); see("차종 정의 직접 받기"); tap("취소")
        } finally { AppGraph.saveSignalAlive(null); AppGraph.signalSet.value = null }
    }

    // ── 차량 ──

    @Test fun k12_vehicleVinAndRecord() {
        freshCar(); home(); key("차종 선택"); see("차종 선택"); key("VIN 자동"); until("차대번호로 고르기", 60_000) { has("채웠어요") || has("골라 주세요") }; key("초기화"); see("차례로 고르세요")
        key("상세 입력"); see("차량 상세 입력"); type("KMHL14JA5MA098765", 0); tap("VIN으로 채우기"); until("차대번호 풀기", 60_000) { has("에서 채웠어요") || has("골라 주세요") }; assertTrue("제조사가 안 채워졌어요", has("현대")); tap("취소"); home()
        val mine = AppGraph.currentVehicle.value!!; tool("vehicles"); see("지난 진단"); tapRow(mine.model.ifBlank { mine.brand.short }); key("고치기"); see("차량 상세 입력"); tap("취소"); key("새 차 등록"); see("차량 상세 입력"); tap("취소"); if (Ui.slots["main"]!!.shown!!.keys.none { it.label == "이 차 진단" && it.enabled }) tapRow(mine.model.ifBlank { mine.brand.short }); key("이 차 진단"); until("이 차 진단") { Ui.atRoot }
    }

    /** 제조사나 차종을 치는 동안 키보드가 올라와도 결과가 보여야 해요(태블릿을 눕혀 쓸 때 가렸던 적이 있어요) */
    @Test fun k13_searchWithKeyboard() {
        d.executeShellCommand("settings put secure show_ime_with_hard_keyboard 1")
        fun up() = d.executeShellCommand("dumpsys input_method").contains("mInputShown=true")
        try {
            home(); key("차종 선택"); see("차종 선택"); tap("제조사나 차종 찾기"); until("키보드", 10_000) { up() }
            d.executeShellCommand("input text sorento"); val top = kbTop(); val p = spot(By.pkg(pkg).textStartsWith("쏘렌토"), 8000) ?: throw AssertionError("쏘렌토가 안 보여요"); assertTrue("결과(${p.y})가 키보드($top) 뒤에 있어요", p.y < top)
            hit(p); until("고른 차종", 6000) { has("쏘렌토") && !up() }; assertTrue("고른 뒤에도 찾기 화면이에요", has("세대")); home()
            // 부가기능 정의처럼 창 안의 칸: 키보드가 올라와도 '추가' 단추까지 갈 수 있어야 해요
            tool("special"); key("정의 넣기"); hit(spot(By.pkg(pkg).clazz("android.widget.EditText"), 5000)!!); until("키보드", 10_000) { up() }; Thread.sleep(600); val add = spots(By.pkg(pkg).text("추가")).firstOrNull(); assertTrue("'추가' 단추가 키보드 뒤에 있어요: $add · ${kbTop()}", add != null && add.y < kbTop()); back(); home()
        } finally { d.executeShellCommand("settings put secure show_ime_with_hard_keyboard 0") }
    }
    private fun kbTop(): Int { val w = inst.uiAutomation.windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD } ?: return d.displayHeight; val r = android.graphics.Rect(); w.getBoundsInScreen(r); return r.top }

    // ── 자료 ──

    @Test fun k14_manualFiles() {
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }; val pdf = File(dir, "시험 지침서.pdf"); val doc = PdfDocument(); val paint = android.graphics.Paint().apply { textSize = 14f }
        listOf("점화 계통 점검. 점화코일 1차 저항 0.6 옴, 플러그 간극 1.0 밀리미터", "제동 계통 점검. 디스크 최소 두께 22 밀리미터").forEachIndexed { i, t -> val p = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, i + 1).create()); p.canvas.drawText(t, 40f, 80f, paint); doc.finishPage(p) }
        pdf.outputStream().use { doc.writeTo(it) }; doc.close()
        val uri = FileProvider.getUriForFile(ctx, "$pkg.files", pdf); val pages = dev.semanti.scan.ui.extractPages(ctx, uri, pdf.name); assertEquals("PDF 쪽수", 2, pages.size); assertTrue("PDF 글을 못 읽었어요: $pages", "점화코일" in pages[0] && "디스크" in pages[1])
        AppGraph.manual.addDocument("시험 PDF", pages); assertTrue("찾기", AppGraph.manual.search("디스크 두께", 5).any { it.doc == "시험 PDF" && it.page == 2 }); AppGraph.manual.removeDocument("시험 PDF")
        assertEquals("옛 한글 텍스트", "브레이크 디스크 22mm", dev.semanti.scan.ui.koText("브레이크 디스크 22mm".toByteArray(charset("MS949"))))
        tool("manualweb:1"); key("자료 넣기"); outside("파일 고르기")
    }

    @Test fun k15_captureAndReport() {
        scanned(); home(); val q = { ctx.contentResolver.query(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf("_id"), "relative_path LIKE ?", arrayOf("%SemantiScan%"), null)!!.use { it.count } }; val n = q()
        desc("화면 캡처"); outside("캡처 보내기"); assertEquals("사진첩에 저장", n + 1, q()); tool("history:2"); see("리포트로 만들 검색"); key("열어 보기"); until("리포트 열기", 10_000) { d.currentPackageName != pkg || has("열 수 있는 앱이 없어요") }; reopen()
    }
    /** 브라우저 같은 다른 앱에서 앱으로 돌아오기 */
    private fun reopen() { repeat(3) { if (d.currentPackageName != pkg || d.hasObject(By.pkg("com.android.intentresolver"))) { d.pressBack(); Thread.sleep(700) } }; if (d.currentPackageName != pkg) { open() } }

    // ── 기기 밖과 잇기 ──

    /** 와이파이 진단기: 고르기 → 주소 넣기 → 연결 → 전체 검색 → 끊김 알아채기 */
    @Test fun k16_wifiAdapter() {
        FakeWifiDongle().use { w -> val s = AppGraph.settings
            try {
                AppGraph.disconnect(); AppGraph.lastReport.value = null; ui { Ui.openSettings("link") }; tap("와이파이"); see("진단기 IP"); type("127.0.0.1", 0); type("${w.port}", 1); key("통신 연결"); until("와이파이 연결", 90_000, { AppGraph.conn.value.error }) { AppGraph.conn.value.let { it.connected && it.busy == null } }
                assertEquals("KNAGT41AXM5123456", AppGraph.conn.value.vin); home(); tap("고장코드 검색"); until("와이파이로 전체 검색", 90_000) { idle() }; assertTrue("코드가 없어요", AppGraph.lastReport.value!!.obdDtcs.isNotEmpty())
                home(); w.drop(); until("끊긴 걸 알아채기", 30_000) { !AppGraph.conn.value.connected }; see("연결이 끊겼어요"); tap("다시 연결"); until("다시 붙기", 60_000) { AppGraph.conn.value.let { it.connected && it.busy == null } }
                AppGraph.disconnect(); s.wifiPort = "1"; ui { Ui.goHome(); Ui.openSettings("link") }; Thread.sleep(900); keyUntil("통신 연결", "없는 진단기", 30_000, { AppGraph.conn.value }) { AppGraph.conn.value.let { it.busy == null && it.error != null } }; see("와이파이 진단기(127.0.0.1:1)에 연결하지 못했어요")
            } finally { s.wifiHost = "192.168.0.10"; s.wifiPort = "35000"; s.adapterType = AdapterType.DEMO; freshCar(); AppGraph.lastReport.value = null }
        }
    }

    /** 집 컴퓨터 AI: 주소를 넣고 물으면, AI 가 차를 읽고 답해요. 안 되면 까닭을 말해 줘요 */
    @Test fun k17_homeAi() {
        var step = 0
        FakeAiServer { r -> val tools = r["tools"] as? List<*>; step++; @Suppress("UNCHECKED_CAST") val last = (r["messages"] as List<Map<String, Any?>>).last()
            if (tools != null && last["role"] == "user") FakeAiServer.use("vehicle_info") else if (tools != null) FakeAiServer.say("차대번호는 " + (if ("KNAGT41AXM5123456" in last["content"].toString()) "KNAGT41AXM5123456" else "못 읽음") + " 이에요") else FakeAiServer.say("{}") }.use { ai ->
            try {
                freshCar(); ui { DiagRunner.reset(); Ui.openSettings("ai") }; tap("집 컴퓨터 AI"); see("서버 주소"); type("http://127.0.0.1:${ai.port}", 0); type("시험모델", 1); tap("저장"); see("저장했어요"); see("준비됨")
                key("AI 진단"); Thread.sleep(600); type("이 차 정보 자세히 읽어서 알려줄래", 1); desc("보내기"); until("집 컴퓨터 AI 의 답", 60_000, { DiagRunner.state.value.aiError }) { DiagRunner.state.value.aiBusy == null && DiagRunner.state.value.chat.lastOrNull()?.let { !it.mine } == true }
                assertTrue("AI 가 차를 읽지 못했어요: ${DiagRunner.state.value.chat.last().text}", "KNAGT41AXM5123456" in DiagRunner.state.value.chat.last().text); see("KNAGT41AXM5123456"); assertTrue("도구 목록을 안 보냈어요", ai.asked.any { (it["tools"] as? List<*>)?.size ?: 0 > 40 })
                // 서버가 꺼졌을 때 · 바깥 http 주소일 때
                ai.close(); ui { DiagRunner.ask("브레이크액 언제 갈아야 하는지 알려줄래") }; until("연결 실패 알리기", 60_000) { DiagRunner.state.value.aiBusy == null && DiagRunner.state.value.aiError != null }; assertTrue(DiagRunner.state.value.aiError!!, "연결하지 못했어요" in DiagRunner.state.value.aiError!!)
                AppGraph.settings.aiBaseUrl = "http://example.com:8080"; ui { DiagRunner.reset(); DiagRunner.ask("브레이크액 언제 갈아야 하는지 알려줄래") }; until("바깥 http 막기", 30_000) { DiagRunner.state.value.aiBusy == null && DiagRunner.state.value.aiError != null }; assertTrue(DiagRunner.state.value.aiError!!, "같은 와이파이" in DiagRunner.state.value.aiError!!)
            } finally { AppGraph.settings.aiMode = ""; AppGraph.settings.aiBackend = "anthropic"; AppGraph.settings.aiModel = "claude-sonnet-5-6"; AppGraph.settings.aiBaseUrl = "http://192.168.0.2:11434"; ui { DiagRunner.reset() } }
        }
    }

    /** 사진으로 묻기: 사진이 AI 에게 가고, 하던 확인의 결과를 골라 주면 눌러서 답으로 넣어요 */
    @Test fun k34_photoQuestion() {
        val labels = java.util.concurrent.CopyOnWriteArrayList<String>(); val st = { DiagRunner.state.value }
        FakeAiServer { r -> val all = r["messages"].toString(); if ("image_url" in all) labels += all.take(60); if ("고를 수 있는 결과" in all) FakeAiServer.say("{\"seen\":\"단자가 하얗게 녹슬었어요.\",\"pick\":\"A\"}") else if ("image_url" in all) FakeAiServer.say("노란 바탕에 5W-30 이라고 적혀 있어요.") else FakeAiServer.say("{}") }.use { ai -> val s = AppGraph.settings
            try {
                freshCar(); s.aiMode = "in_app"; s.aiBackend = "openai"; s.aiBaseUrl = "http://127.0.0.1:${ai.port}"; s.aiModel = "시험모델"; ui { DiagRunner.reset(); Ui.openAi() }; Thread.sleep(600)
                ui { DiagRunner.askPhoto(picture("5W-30"), "뭐라고 적혀 있어?") }; until("사진 답", 40_000, { st().aiError }) { st().aiBusy == null && st().chat.lastOrNull()?.mine == false }; see("5W-30 이라고"); assertEquals("사진이 AI 에게 안 갔어요", 1, labels.size)
                DiagRunner.start(symptom = "s_nocrank"); until("증상 진단", 60_000) { st().phase == DiagRunner.Phase.RESULT }; val eye = st().view!!.tests.first { !it.test.auto }; if (st().view!!.tests.first() != eye) return
                ui { DiagRunner.askPhoto(picture("녹"), "") }; until("결과 고르기", 40_000, { st().aiError }) { st().aiBusy == null && st().chat.lastOrNull()?.pick != null }; see("이 결과에 가까워 보여요"); val p = st().chat.last().pick!!; tapHas(p.third.take(14)); until("고른 결과가 답으로", 8000) { st().view!!.done.any { it.first.id == p.first && it.second.key == p.second } }
            } finally { s.aiMode = ""; s.aiBackend = "anthropic"; s.aiModel = "claude-sonnet-5-6"; s.aiBaseUrl = "http://192.168.0.2:11434"; ui { DiagRunner.reset() } }
        }
    }

    /** Claude 앱 연결: 스위치를 켜면 다리에 붙어 도구를 알리고, 부르면 차를 읽어 돌려주고, 다리가 다시 켜져도 저절로 붙어요 */
    @Test fun k18_claudeBridge() {
        val s = AppGraph.settings; val old = listOf(s.bridgeUrl, s.phoneToken, s.mcpSecret, s.aiMode)
        FakeBridge("시험토큰0123456789".toByteArray().joinToString("") { "%02x".format(it) }).use { b -> val token = "시험토큰0123456789".toByteArray().joinToString("") { "%02x".format(it) }
            try {
                freshCar(); s.bridgeUrl = "http://127.0.0.1:${b.port}"; s.phoneToken = token; s.mcpSecret = "0123456789abcdef0123"; s.aiMode = "claude_app"; ui { Ui.openSettings("ai") }; see("Claude 앱 연결"); see("커넥터 주소 복사")
                hit(spot(By.pkg(pkg).checkable(true), 5000)!!); val hello = b.wait(20_000) { it["type"] == "hello" }; assertTrue("다리에 안 붙어요: ${AppGraph.bridge.value.detail}", hello != null); assertTrue("도구가 모자라요", (hello!!["tools"] as List<*>).size > 50); see("Claude 가 이 기기의 진단기를 쓸 수 있어요")
                val r = b.call("vehicle_info"); assertTrue("도구 답: $r", r != null && "KNAGT41AXM5******" in r["text"].toString() && "123456" !in r["text"].toString())
                val w = b.call("uds_request", mapOf("ecu" to "7E0", "payload" to "2EF19001")); assertTrue("쓰기를 막아야 해요: $w", w != null && w["isError"] == true)
                // 앱을 뒤로 보내도 이어져야 해요(분할 화면에서 Claude 를 쓰는 동안)
                d.pressHome(); Thread.sleep(2500); assertTrue("뒤에 있을 때 답이 없어요", b.call("vehicle_info") != null); open()
                val n = b.links; b.restart(); until("다시 붙기", 30_000) { b.links > n && AppGraph.bridge.value.connected }; assertTrue(b.call("adapter_status") != null)
                ui { Ui.openSettings("ai") }; see("Claude 앱 연결"); hit(spot(By.pkg(pkg).checkable(true).checked(true), 5000)!!); until("끄기", 10_000) { !AppGraph.bridge.value.running }
                // 토큰이 다르면 까닭을 말해 줘요
                s.phoneToken = "다른값".hashCode().toString() + "000000000000000"; hit(spot(By.pkg(pkg).checkable(true).checked(false), 5000)!!); see("폰 토큰이 다리와 달라요", 20_000)
            } finally { dev.semanti.scan.bridge.BridgeService.stop(ctx); s.bridgeUrl = old[0]; s.phoneToken = old[1]; s.mcpSecret = old[2]; s.aiMode = old[3] }
        }
    }

    /** 업데이트: 확인 → 받기 → 원본과 같은지 확인 → 설치 허용 안내까지(설치는 사람이) */
    @Test fun k19_updateDownload() {
        ui { AppUpdater.state.value = AppUpdater.State.Idle; Ui.openSettings("update") }; see("지금 버전"); Thread.sleep(600); keyUntil("업데이트 확인", "새 버전 찾기", 40_000, { AppUpdater.state.value }) { AppUpdater.state.value.let { it is AppUpdater.State.Available || it is AppUpdater.State.UpToDate } }
        // 이 검사 빌드의 번호가 더 클 수도 있어요. 그때도 받는 길은 똑같이 써 봐요
        if (AppUpdater.state.value is AppUpdater.State.UpToDate) { val U = dev.semanti.scan.core.update.UpdateInfo; val latest = U.parse(Http.get(U.LATEST_URL))!!; ui { AppUpdater.state.value = AppUpdater.State.Available(latest) } }; see("바뀐 것")
        hit(fresh(5000) { d.findObjects(By.pkg(pkg).textStartsWith("받기 ")).map { it.visibleCenter }.maxByOrNull { it.y } }!!); until("받기", 240_000, { AppUpdater.state.value }) { AppUpdater.state.value.let { it is AppUpdater.State.Ready || it is AppUpdater.State.Failed } }; assertTrue("받기 실패: ${AppUpdater.state.value}", AppUpdater.state.value is AppUpdater.State.Ready)
        see("다 받았어요"); key("설치"); until("설치 안내", 10_000) { has("설치 허용이 필요해요") || d.currentPackageName != pkg }; if (has("설치 허용이 필요해요")) { tap("설정 열기"); outside("설치 허용 설정") } else reopen(); ui { AppUpdater.state.value = AppUpdater.State.Idle }
    }

    /** 기기 안 AI: 주소가 살아 있고 크기가 맞는지, 받기와 멈춤이 되는지 */
    @Test fun k20_modelDownload() {
        val M = dev.semanti.scan.ai.LocalModels
        for (m in M.CATALOG) Http.client.newCall(okhttp3.Request.Builder().url(m.url).header("Range", "bytes=0-15").build()).execute().use { r -> assertEquals("${m.name} 주소", 206, r.code); val total = r.header("Content-Range")!!.substringAfter('/').toLong() / 1048576.0; assertTrue("${m.name} 크기 $total MB (적어 둔 값 ${m.sizeMb})", total / m.sizeMb in 0.9..1.1) }
        val m = M.CATALOG.first(); if (M.freeGb(ctx) < m.sizeMb / 1024.0 + 0.6) return
        AppGraph.settings.aiMode = "in_app"; AppGraph.settings.aiBackend = "local"
        try { ui { Ui.openSettings("ai") }; see("남은 저장공간"); tap("받기"); until("모델 받기", 60_000, { M.download.value }) { (M.download.value?.done ?: 0) > 4_000_000 || M.download.value?.error != null }; assertEquals(null, M.download.value?.error); tap("멈춤"); until("멈춤", 8000) { M.download.value == null } }
        finally { M.cancel(); M.delete(ctx, m); AppGraph.settings.aiMode = "" }
    }

    // ── 모든 기능키 ──

    /** 화면마다 바닥 기능키를 하나도 빼지 않고 눌러 봐요. 앱이 꺼지거나 멈추면 여기서 걸리고, 눌러도 화면이 그대로인 키는 적어 둬요 */
    private fun everyKey(file: String, places: List<Pair<String, () -> Unit>>, slot: String = "main") {
        val log = File(out, file); log.writeText(""); val dead = mutableListOf<String>()
        fun ready() { if (!AppGraph.conn.value.connected || AppGraph.settings.adapterType != AdapterType.DEMO) freshCar(); if (AppGraph.lastReport.value?.obdDtcs.isNullOrEmpty()) scanned() }
        fun enter(go: () -> Unit) { if (d.currentPackageName != pkg) reopen(); ui { Ui.selectVehicle.value = false; Ui.goHome() }; Thread.sleep(250); ui(go); Thread.sleep(900) }
        // 값이 늘 바뀌는 화면이 많아서 숫자는 빼고 견줘요
        fun shown(): String = fresh(1500) { d.findObjects(By.pkg(pkg)).mapNotNull { o -> ((o.text ?: o.contentDescription)?.takeIf { it.isNotBlank() } ?: if (o.isCheckable) "칸" else null)?.let { it + if (o.isChecked || o.isSelected) "*" else "" } }.joinToString("|") }.orEmpty().replace(Regex("[0-9.,%]+"), "#")
        for ((name, go) in places) {
            fun now() = Ui.slots[slot]?.shown?.let { k -> (k.keys + k.more).map { it.label } }
            ready(); enter(go); var was = now(); for (i in 1..8) { Thread.sleep(500); val n = now(); if (n == was) break; was = n }   // 탭을 옮겨 여는 화면은 키가 한 번 바뀌어요
            val ks = Ui.slots[slot]?.shown?.let { it.keys + it.more }?.filter { it.enabled }?.map { it.label to it.hold } ?: emptyList()
            if (ks.isEmpty()) log.appendText("$name\t(키 없음)\n")
            for ((label, hold) in ks) {
                ready(); enter(go); val before = shown() + Ui.place.value; val t = System.currentTimeMillis()
                runCatching { if (hold) hold(label) else key(label) }.onFailure { log.appendText("$name\t$label\t못 누름: ${it.message}\n"); continue }
                Thread.sleep(700); val other = d.currentPackageName != pkg || d.hasObject(By.pkg("com.android.intentresolver")); val same = !other && shown() + Ui.place.value == before
                val late = java.util.concurrent.CountDownLatch(1); android.os.Handler(android.os.Looper.getMainLooper()).post { late.countDown() }; assertTrue("$name 에서 '$label' 을 누르자 화면이 멈췄어요", late.await(8, java.util.concurrent.TimeUnit.SECONDS))
                log.appendText("$name\t$label\t${if (other) "다른 앱" else if (same) "그대로" else "바뀜"}\t${System.currentTimeMillis() - t}ms\n"); if (same) dead += "$name · $label"
                if (other) reopen(); if (Guiding.busy) { Guiding.halt(); until("재기 멈추기", 15_000) { !Guiding.busy } }; if (ScanRunner.state.value.busy) { ScanRunner.stop(); until("검색 멈추기", 40_000) { !ScanRunner.state.value.busy } }
                if (TripRunner.state.value.running) { TripRunner.finish(); until("시운전 끝내기", 20_000) { !TripRunner.state.value.running } }; AppGraph.settings.tripVoice = "0"
            }
        }
        log.appendText("== 눌러도 그대로인 키: ${dead.size}\n" + dead.joinToString("\n") + "\n")
    }
    private fun t(id: String): Pair<String, () -> Unit> = id to { Ui.openTool(id) }
    private fun p(id: String, set: () -> Unit = {}): Pair<String, () -> Unit> = "설정 $id" to { set(); Ui.openSettings(id) }

    @Test fun k30_everyKeyDiagnosis() = everyKey("keys-1.txt", listOf("첫 화면" to {}, "시스템 선택" to { Ui.openSystems() }, "진단 기능(엔진)" to { Ui.openSystem(0x7E0, "엔진 ECM") }, "고장코드" to { Ui.openScan(null, null) }, "고장코드(ABS)" to { Ui.openScan(null, 0x7D1 to "브레이크 ABS/ESC") },
        "센서데이터" to { Ui.openLive() }, "AI 처음" to { DiagRunner.reset(); Ui.openAi() }, "전체 도구" to { Ui.openTools() }, t("obd:0"), t("obd:2"), t("obd:3"), t("obd:4")))
    @Test fun k31_everyKeyTools() = everyKey("keys-2.txt", listOf("trip", "battery", "nvh:0", "nvh:1", "nvh:2", "actuator", "special", "signals:0", "signals:1", "signals:2", "ecuinfo", "truck", "lookup", "manualweb:0", "manualweb:1", "manualweb:2", "recall", "utility:0", "utility:1").map { t(it) })
    @Test fun k32_everyKeyRecords() = everyKey("keys-3.txt", listOf("history:0", "history:1", "history:2", "repair", "vehicles").map { t(it) } + listOf(p("link") { AppGraph.settings.adapterType = AdapterType.DEMO }, p("car"), p("ai") { AppGraph.settings.aiMode = "" }, p("view"), p("log"), p("about")))
    /** 일반인용 화면의 기능키도 모두. '전문가용' 키가 방식을 바꾸니 들어갈 때마다 일반인용으로 되돌려요 */
    @Test fun k34_everyKeyEasy() {
        fun e(name: String, go: () -> Unit): Pair<String, () -> Unit> = "쉬운 $name" to { Ui.setMode(Mode.EASY); go() }
        try { everyKey("keys-5.txt", listOf(e("첫 화면") {}, e("증상 고르기") { DiagRunner.reset(); Ui.openAi() }, e("지금 상태") { Ui.openLive() }, e("배터리") { Ui.openTool("battery") }, e("정기검사") { Ui.openTool("obd:0") }, e("시운전") { Ui.openTool("trip") }, e("리콜") { Ui.openTool("recall") }, e("지난 점검") { Ui.openTool("history") }, e("막힌 화면") { Ui.openTool("signals") })) }
        finally { ui { Ui.setMode(Mode.PRO) } }
    }
    @Test fun k33_everyKeyVehicle() = everyKey("keys-4.txt", listOf("차종 선택" to { Ui.selectVehicle.value = true }), "vehicle")
}
