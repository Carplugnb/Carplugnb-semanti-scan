package dev.semanti.scan

import android.content.Intent
import android.graphics.Point
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import dev.semanti.scan.ui.MainActivity
import dev.semanti.scan.ui.Ui
import org.junit.After
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File

/**
 * 움직임 녹화: 애니메이션을 켠 채 화면을 넘기고 열고 닫으면서 녹화해요(scripts/motion.sh). 눈으로 볼 자료를 만드는 거라 판정은 하지 않아요.
 * 언제 무엇을 눌렀는지(ms)를 같이 적어 둬서, 나중에 그 순간의 프레임만 뽑아 볼 수 있어요.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class MotionTest {
    private val inst = InstrumentationRegistry.getInstrumentation(); private val d = UiDevice.getInstance(inst); private val pkg = inst.targetContext.packageName
    private val out = File(inst.targetContext.getExternalFilesDir(null), "motion").apply { mkdirs() }
    private var t0 = 0L; private val log = StringBuilder(); private var name = ""

    private fun sh(c: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(c)).bufferedReader().readText()
    private fun ui(f: () -> Unit) = inst.runOnMainSync(f)
    private fun find(ms: Long = 40_000, f: () -> Point?): Point { val end = SystemClock.uptimeMillis() + ms
        while (true) { inst.freshTree(); try { f() } catch (_: StaleObjectException) { null }?.let { return it }; if (SystemClock.uptimeMillis() > end) { runCatching { d.takeScreenshot(File(out, "fail-$name.png")); d.dumpWindowHierarchy(File(out, "fail-$name.xml")) }; throw AssertionError("누를 것을 못 찾았어요: $log") }; Thread.sleep(100) } }
    private fun act(what: String, wait: Long = 1100, f: () -> Unit) { log.append(SystemClock.uptimeMillis() - t0).append('\t').append(what).append('\n'); f(); Thread.sleep(wait) }
    private fun tap(text: String, wait: Long = 1100) { val p = find { d.findObjects(By.pkg(pkg).text(text)).map { it.visibleCenter }.minByOrNull { it.y } }; act(text, wait) { d.click(p.x, p.y) } }
    private fun key(text: String, wait: Long = 1100) { val p = find { d.findObjects(By.pkg(pkg).text(text)).map { it.visibleCenter }.maxByOrNull { it.y } }; act("키 $text", wait) { d.click(p.x, p.y) } }
    private fun desc(text: String, wait: Long = 1100) { val p = find { d.findObject(By.pkg(pkg).desc(text))?.visibleCenter }; act(text, wait) { d.click(p.x, p.y) } }
    /** 화면 아래에 숨어 있으면 보일 때까지 밀어 올려요 */
    private fun reveal(text: String) { Thread.sleep(500); repeat(4) { inst.freshTree(); if (d.findObject(By.pkg(pkg).text(text)) != null) return; act("밀어 올리기", 700) { d.swipe(d.displayWidth / 2, d.displayHeight * 6 / 10, d.displayWidth / 2, d.displayHeight * 4 / 10, 25) } } }
    private fun back(wait: Long = 1100) = act("뒤로", wait) { d.pressBack() }

    private fun film(n: String, f: () -> Unit) {
        name = n; log.setLength(0); sh("dumpsys gfxinfo $pkg reset"); val pipe = inst.uiAutomation.executeShellCommand("screenrecord --bit-rate 12000000 --time-limit 120 /sdcard/$n.mp4"); t0 = SystemClock.uptimeMillis(); val w = Stall().apply { start() }; Thread.sleep(1200)
        try { f() } finally { w.on = false; sh("pkill -2 screenrecord"); Thread.sleep(1500); pipe.close(); File(out, "$n.txt").writeText(log.toString()); File(out, "$n-stall.txt").writeText(w.out.toString()); File(out, "$n-gfx.txt").writeText(sh("dumpsys gfxinfo $pkg").lineSequence().filter { "Total frames" in it || "Janky" in it || "percentile" in it }.joinToString("\n")) }
    }

    /** 화면이 멈춘 때 잡기: 화면 스레드가 0.25초 넘게 대답이 없으면, 그동안 무엇을 하고 있었는지 20ms 마다 들여다보고 많이 나온 순서로 적어요 */
    private inner class Stall : Thread("stall") {
        @Volatile var on = true; val out = StringBuilder()
        private val main = android.os.Looper.getMainLooper(); private val h = android.os.Handler(main)
        private fun where(): String { val st = main.thread.stackTrace; val mine = st.filter { it.className.startsWith("dev.semanti") }.map { it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber }
            val top = st.firstOrNull { !it.className.startsWith("java.") && !it.className.startsWith("kotlin.") }?.let { it.className.substringAfterLast('.') + "." + it.methodName } ?: "?"
            return if (mine.isEmpty()) st.filter { !it.className.startsWith("java.") }.take(7).joinToString(" < ") { it.className.substringAfterLast('.') + "." + it.methodName } else top + " < " + mine.take(3).joinToString(" < ") }
        override fun run() { while (on) {
            val ok = java.util.concurrent.CountDownLatch(1); val s = SystemClock.uptimeMillis(); h.post { ok.countDown() }; val seen = HashMap<String, Int>()
            if (!ok.await(120, java.util.concurrent.TimeUnit.MILLISECONDS)) while (on && !ok.await(20, java.util.concurrent.TimeUnit.MILLISECONDS)) seen.merge(where(), 1, Int::plus)
            val ms = SystemClock.uptimeMillis() - s
            if (ms > 250) { out.append(s - t0).append("\t멈춤 ").append(ms).append("ms\n"); val all = seen.values.sum().coerceAtLeast(1); seen.entries.sortedByDescending { it.value }.take(6).forEach { (k, v) -> out.append("\t\t").append(v * 100 / all).append("% ").append(k).append('\n') } }
            sleep(30)
        } }
    }

    @Before fun open() {
        Configurator.getInstance().waitForIdleTimeout = 0; Configurator.getInstance().waitForSelectorTimeout = 0
        listOf("BLUETOOTH_CONNECT", "BLUETOOTH_SCAN", "POST_NOTIFICATIONS", "RECORD_AUDIO", "ACCESS_FINE_LOCATION").forEach { runCatching { inst.uiAutomation.grantRuntimePermission(pkg, "android.permission.$it") } }
        AppGraph.settings.adapterType = AdapterType.DEMO; dev.semanti.scan.ui.FirstNotice.done(); AppGraph.settings.mode = "pro"
        inst.targetContext.startActivity(Intent(inst.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)); ui { Ui.selectVehicle.value = false; Ui.goHome() }   // 앞 녹화가 도중에 끝나도 첫 화면부터
        // 느린 에뮬레이터에서 런처가 '응답 없음' 창을 띄우면 닫아요
        find(40_000) { d.findObject(By.res("android", "aerr_wait"))?.click(); d.findObject(By.pkg(pkg).text("고장코드 검색"))?.visibleCenter }; if (!AppGraph.conn.value.connected) AppGraph.connect(false); ui { Ui.goHome() }; Thread.sleep(1500)
    }

    @After fun natural() { runCatching { d.setOrientationNatural() } }

    @Test fun m1_scanSheet() = film("m1_scan") { AppGraph.demoCar?.latencyMs = 60   // 진짜 블루투스 진단기만큼 느리게
        tap("고장코드 검색", 6000); tap("고장코드"); tap("P0300"); desc("크게"); desc("작게"); if (inst.targetContext.resources.configuration.screenWidthDp < 840) back()   // 넓은 화면은 상세가 옆 칸이라 닫을 게 없어요
        tap("시스템"); tap("변속기 TCM", 1500); desc("닫기"); key("재검색", 250); inst.freshTree(); d.findObjects(By.pkg(pkg).text("중지")).map { it.visibleCenter }.maxByOrNull { it.y }?.let { p -> act("중지", 1500) { d.click(p.x, p.y) } }; back()
    }

    @Test fun m2_live() = film("m2_live") { tap("센서데이터 진단", 2500); desc("바 그래프", 1500); desc("그래프", 1500); desc("겹침", 1500); desc("텍스트"); tap("냉각수 온도"); back() }

    @Test fun m3_tools() = film("m3_tools") {
        key("전체 도구"); tap("부가기능"); tap("조향각 센서 다시 맞추기"); tap("공회전 다시 학습"); back(); back(); tap("강제구동", 2000); key("센서데이터"); key("센서데이터"); back(); tap("OBD-II", 2500); tap("자기진단"); tap("고장상황", 1800); tap("온보드 시험", 1800); back(); back()
    }

    @Test fun m4_ai() { AppGraph.demoCar?.latencyMs = 15; if (AppGraph.lastReport.value?.stopped != false) { ScanRunner.start(ScanRunner.Request()); val end = SystemClock.uptimeMillis() + 60_000; while (AppGraph.lastReport.value?.stopped != false && SystemClock.uptimeMillis() < end) Thread.sleep(200) }
        ui { DiagRunner.reset() }
        film("m4_ai") { tap("AI 진단"); tap("방금 검색한 결과로", 2500); key("건너뛰기", 3000); reveal("공회전에서만 희박해요"); tap("공회전에서만 희박해요", 1500); key("되돌리기", 1500); act("다른 문제", 1200) { val p = find { d.findObject(By.pkg(pkg).textStartsWith("2. "))?.visibleCenter }; d.click(p.x, p.y) }; back() }
    }

    @Test fun m5_pickCar() = film("m5_car") { key("차종 선택", 1500); tap("현대"); act("쏘나타") { val p = find { d.findObject(By.pkg(pkg).textStartsWith("쏘나타"))?.visibleCenter }; d.click(p.x, p.y) }; desc("닫기"); key("환경설정"); tap("화면 · 용어"); back(); back() }

    @Test fun m6_rotate() = film("m6_rotate") { ui { Ui.openScan(null, null) }; Thread.sleep(800); tap("고장코드"); tap("P0300", 1500); act("눕히기", 3000) { if (d.displayWidth < d.displayHeight) d.setOrientationLeft() else d.setOrientationRight() }; act("세우기", 3000) { d.setOrientationNatural() }; back()
        ui { Ui.goHome(); Ui.openLive() }; Thread.sleep(2500); act("센서데이터 눕히기", 3000) { if (d.displayWidth < d.displayHeight) d.setOrientationLeft() else d.setOrientationRight() }; act("센서데이터 세우기", 3000) { d.setOrientationNatural() } }
}
