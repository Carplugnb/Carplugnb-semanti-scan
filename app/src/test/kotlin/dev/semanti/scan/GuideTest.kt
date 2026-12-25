package dev.semanti.scan

import dev.semanti.scan.core.diag.Kb
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.nvh.GuidePresets
import dev.semanti.scan.core.sim.DemoCar
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.concurrent.thread

/**
 * "지금 이걸 하세요" 안내가 앱 전체에서 제때 나오는지. 데모 차의 손은 안내에만 반응해서, 안내가 빠지면 일이 끝나지 않아요.
 * 돌리는 법: gradle :app:testDebugUnitTest --tests dev.semanti.scan.GuideTest -Plook=x
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GuideTest {
    private fun until(what: String, ms: Long, why: () -> Any? = { null }, ok: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!ok()) { if (System.currentTimeMillis() > end) throw AssertionError("$what — ${why()} · 지금 ${Guiding.now.value?.guide?.say} · 말한 것 ${Guiding.spoken.toList().takeLast(8)}"); Thread.sleep(30) } }
    private val done get() = DiagRunner.state.value.phase == DiagRunner.Phase.RESULT
    private fun now(say: String, ms: Long = 30_000) = until("'$say' 안내", ms) { Guiding.now.value?.guide?.say?.contains(say) == true }

    @Before fun open() { Guiding.demoHands = true; Guiding.spoken.clear(); AppGraph.settings.adapterType = AdapterType.DEMO; AppGraph.demoKeyOff = false; AppGraph.demoVin = null; AppGraph.disconnect(); AppGraph.connect(false); DiagRunner.reset() }
    @After fun close() { Guiding.demoHands = true; Guiding.halt(); AppGraph.disconnect(); AppGraph.demoKeyOff = false; until("안내 닫기", 15_000) { !Guiding.busy } }

    @Test fun batteryStepByStep() {
        val s = BatteryRunner.run()
        assertEquals(listOf("시동을 꺼 주세요", "그대로 두세요. 아직 걸지 않아요", "지금 시동을 거세요", "걸렸어요. 그대로 두세요", "다 쟀어요"), Guiding.spoken.toList())
        assertTrue("$s", s.error == null && s.result!!.crankMin!! < 11 && s.result!!.running!! > 13.5 && s.result!!.rest!! in 12.0..13.0); assertEquals(null, Guiding.now.value)
    }

    /** 아무도 따라 하지 않으면 계속 기다리고, 멈추거나 연결을 끊으면 바로 끝나요. 그동안 다른 재기는 시작하지 않아요 */
    @Test fun waitsAndStops() {
        Guiding.demoHands = false; BatteryRunner.start(); now("시동을 꺼 주세요"); Thread.sleep(4_000); now("시동을 꺼 주세요", 100)
        assertTrue("두 가지를 한꺼번에 재요", runCatching { Guiding.open("다른 것", "x", {}) }.exceptionOrNull()?.message?.contains("하는 중") == true)
        BatteryRunner.stop(); until("멈추기", 5_000) { !BatteryRunner.state.value.running && !Guiding.busy }; assertEquals("멈췄어요", BatteryRunner.state.value.error)
        BatteryRunner.start(); now("시동을 꺼 주세요"); AppGraph.disconnect(); until("연결을 끊으면 멈추기", 15_000) { !BatteryRunner.state.value.running && !Guiding.busy }; Thread.sleep(2_500); assertTrue("끊었는데 다시 붙었어요", !AppGraph.conn.value.connected)
    }

    /** 시동이 꺼진 차의 AI 진단: 걸어 달라고 하고, 걸리면 이어서 읽고, 재는 시험도 차례대로 */
    @Test fun diagnoseAsksToStart() {
        AppGraph.demoCar!!.demoEngine = DemoCar.Engine.OFF; DiagRunner.start(); until("진단", 90_000) { done }
        assertTrue("시동을 걸어 달라고 하지 않았어요 ${Guiding.spoken}", "시동을 걸어 주세요" in Guiding.spoken); assertTrue("걸린 뒤의 값이 아니에요", DiagRunner.state.value.session!!.facts.running)
        Guiding.spoken.clear(); val t = Kb.default.test("trim_2500")!!; DiagRunner.measure(t, t.title); until("연료 보정 재기", 60_000, { DiagRunner.state.value.measuring }) { DiagRunner.state.value.view!!.done.isNotEmpty() }
        val said = Guiding.spoken.toList(); assertTrue("$said", said.first().startsWith("가속 페달을 밟아") && "좋아요. 그대로 유지하세요" in said && "됐어요. 발을 떼세요" in said && said.last().startsWith("다 쟀어요. "))
        // 끈 채로 보기
        Guiding.demoHands = false; DiagRunner.reset(); AppGraph.demoCar!!.demoEngine = DemoCar.Engine.OFF; DiagRunner.start(); now("시동을 걸어 주세요", 60_000); Guiding.now.value!!.session.skip!!.invoke(); until("시동 없이 진단", 40_000) { done }; assertTrue(!DiagRunner.state.value.session!!.facts.running)
    }

    /** 키를 끈 채 검색을 누르면: 켜 달라고 하고, 켜면 다시 누르지 않아도 이어서 검색해요 */
    @Test fun scanWaitsForKey() {
        AppGraph.disconnect(); AppGraph.demoKeyOff = true; AppGraph.connect(false); AppGraph.lastReport.value = null; assertTrue(AppGraph.conn.value.connected); ScanRunner.start(ScanRunner.Request(quick = true)); until("켜자마자 검색", 60_000, { ScanRunner.state.value }) { AppGraph.lastReport.value != null }
        assertTrue("${Guiding.spoken}", "키를 켜 주세요" in Guiding.spoken); until("검색 끝", 5_000) { !ScanRunner.state.value.busy }
        AppGraph.demoCar!!.ignition = false; AppGraph.lastReport.value = null; Guiding.spoken.clear(); ScanRunner.start(ScanRunner.Request(quick = true)); until("붙은 뒤에 꺼도 이어서 검색", 60_000, { ScanRunner.state.value }) { AppGraph.lastReport.value != null }; assertTrue("${Guiding.spoken}", "키를 켜 주세요" in Guiding.spoken)
    }

    /** 센서 뜻 추정: 정말 밟은 것을 회전수로 보고 나서 읽어요 */
    @Test fun guessWithPedal() {
        val s = SensorHunt.state; SensorHunt.state.value = SensorHunt.State(tx = "7E0", car = AppGraph.currentVehicle.value?.id ?: "none", hits = listOf(dev.semanti.scan.core.uds.DidScan.Hit("22F190", byteArrayOf(0x62, 0xF1.toByte(), 0x90.toByte(), 1, 2))))
        AppGraph.demoCar!!.demoEngine = DemoCar.Engine.OFF; SensorHunt.guess(); until("뜻 추정", 60_000, { s.value }) { s.value.job == null }; assertTrue("${s.value}", s.value.error == null && s.value.message != null)
        assertTrue("${Guiding.spoken}", Guiding.spoken.first() == "시동을 걸어 주세요" && Guiding.spoken.count { it == "가속 페달을 살짝 밟고 계세요" } == 3 && Guiding.spoken.last() == "됐어요. 이제 발을 떼세요")
    }

    /** 시동 소리 녹음: 늦게 걸어도 그 순간이 녹음되고 회전수 흐름이 나와요 */
    @Test fun startRecording() {
        val r = arrayOfNulls<Map<String, Any?>>(1); val job = thread { r[0] = GuidedCapture.run(GuidePresets.build("start", sound = false)) }
        until("준비 화면", 5_000) { GuidedCapture.phase.value is GuidedCapture.Phase.Waiting }; GuidedCapture.start(); job.join(90_000)
        val s = r[0]!!["startUp"].obj(); assertTrue("${r[0]} · ${Guiding.spoken}", s["ok"] == true && (s["crankTimeS"] as Number).toDouble() in 0.2..2.0); assertTrue("${Guiding.spoken}", Guiding.spoken.let { it.indexOf("시동을 꺼 주세요") < it.indexOf("지금 시동을 거세요") && "지금 시동을 거세요" in it })
    }

    /** 24V 상용차: 전압이 두 배라도 같은 순서로, 너무 오래 걸리지 않게 */
    @Test fun truckBattery() {
        val car = dev.semanti.scan.core.vehicle.VehicleRecord("guideK", brand = dev.semanti.scan.core.vehicle.Brand.KIA, model = "K5", year = 2021)
        try {
            AppGraph.applyVehicle(dev.semanti.scan.core.vehicle.VehicleRecord("guideT", brand = dev.semanti.scan.core.vehicle.Brand.HYUNDAI, model = "엑시언트", year = 2021)); until("가상 트럭 연결", 90_000) { AppGraph.conn.value.let { it.connected && it.truck != null && it.busy == null } }
            Guiding.spoken.clear(); val t0 = System.currentTimeMillis(); val s = BatteryRunner.run(); val ms = System.currentTimeMillis() - t0
            assertTrue("$ms ms $s ${Guiding.spoken}", s.error == null && s.result!!.crankMin!! < 22 && s.result!!.running!! > 26 && ms < 60_000 && "지금 시동을 거세요" in Guiding.spoken)
        } finally { AppGraph.applyVehicle(car); until("승용차로", 90_000) { AppGraph.conn.value.let { it.connected && it.truck == null && it.busy == null } } }
    }

    /** 말로 알려 주기로 했는데 음량이 0이거나 한국어 목소리가 없으면 화면에 까닭이 나와요 */
    @Test fun saysWhyItIsSilent() {
        val am = AppGraph.app.getSystemService(android.media.AudioManager::class.java)!!; val music = android.media.AudioManager.STREAM_MUSIC; val was = am.getStreamVolume(music)
        am.setStreamVolume(music, 0, 0); assertTrue("${Voice.muted()}", Voice.muted() != null); am.setStreamVolume(music, was.coerceAtLeast(3), 0)
        Voice.warm(); org.robolectric.shadows.ShadowLooper.idleMainLooper(); assertTrue("${Voice.muted()}", Voice.muted().let { it == null || "한국어 목소리" in it })
    }

    /** AI 가 부른 오래 걸리는 일: 아직이면 그렇다고 답하고, 다시 부르면 처음부터 하지 않고 이어 받아요 */
    @Test fun longTask() {
        var n = 0; fun call() = LongTask.run("시험", 600) { n++; Thread.sleep(1_500); mapOf("n" to n) }
        assertEquals(true, call()!!["pending"]); assertEquals(true, call()!!["pending"]); Thread.sleep(800); assertEquals(1, call()!!["n"]); assertEquals(true, call()!!["pending"]); Thread.sleep(1_600); assertEquals(2, call()!!["n"])
        assertTrue(runCatching { LongTask.run("틀린 일") { error("까닭") } }.exceptionOrNull()?.message == "까닭")
    }
}
