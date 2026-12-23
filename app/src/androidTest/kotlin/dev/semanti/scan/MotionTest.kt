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
    private fun find(ms: Long = 8000, f: () -> Point?): Point { val end = SystemClock.uptimeMillis() + ms
        while (true) { inst.uiAutomation.clearCache(); try { f() } catch (_: StaleObjectException) { null }?.let { return it }; if (SystemClock.uptimeMillis() > end) throw AssertionError("누를 것을 못 찾았어요: $log"); Thread.sleep(100) } }
    private fun act(what: String, wait: Long = 1100, f: () -> Unit) { log.append(SystemClock.uptimeMillis() - t0).append('\t').append(what).append('\n'); f(); Thread.sleep(wait) }
    private fun tap(text: String, wait: Long = 1100) { val p = find { d.findObjects(By.pkg(pkg).text(text)).map { it.visibleCenter }.minByOrNull { it.y } }; act(text, wait) { d.click(p.x, p.y) } }
    private fun key(text: String, wait: Long = 1100) { val p = find { d.findObjects(By.pkg(pkg).text(text)).map { it.visibleCenter }.maxByOrNull { it.y } }; act("키 $text", wait) { d.click(p.x, p.y) } }
    private fun desc(text: String, wait: Long = 1100) { val p = find { d.findObject(By.pkg(pkg).desc(text))?.visibleCenter }; act(text, wait) { d.click(p.x, p.y) } }
    private fun back(wait: Long = 1100) = act("뒤로", wait) { d.pressBack() }

    private fun film(n: String, f: () -> Unit) {
        name = n; log.setLength(0); sh("dumpsys gfxinfo $pkg reset"); val pipe = inst.uiAutomation.executeShellCommand("screenrecord --bit-rate 12000000 --time-limit 120 /sdcard/$n.mp4"); t0 = SystemClock.uptimeMillis(); Thread.sleep(1200)
        try { f() } finally { sh("pkill -2 screenrecord"); Thread.sleep(1500); pipe.close(); File(out, "$n.txt").writeText(log.toString()); File(out, "$n-gfx.txt").writeText(sh("dumpsys gfxinfo $pkg").lineSequence().filter { "Total frames" in it || "Janky" in it || "percentile" in it }.joinToString("\n")) }
    }

    @Before fun open() {
        Configurator.getInstance().waitForIdleTimeout = 0; Configurator.getInstance().waitForSelectorTimeout = 0
        listOf("BLUETOOTH_CONNECT", "BLUETOOTH_SCAN", "POST_NOTIFICATIONS", "RECORD_AUDIO", "ACCESS_FINE_LOCATION").forEach { runCatching { inst.uiAutomation.grantRuntimePermission(pkg, "android.permission.$it") } }
        AppGraph.settings.adapterType = AdapterType.DEMO
        inst.targetContext.startActivity(Intent(inst.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        find(40_000) { d.findObject(By.pkg(pkg).text("고장코드 검색"))?.visibleCenter }; if (!AppGraph.conn.value.connected) AppGraph.connect(false); ui { Ui.goHome() }; Thread.sleep(1500)
    }

    @After fun natural() { runCatching { d.setOrientationNatural() } }

    @Test fun m1_scanSheet() = film("m1_scan") {
        tap("고장코드 검색", 6000); tap("고장코드"); tap("P0300"); desc("크게"); desc("작게"); back(); tap("시스템"); key("재검색", 1500); key("중지", 1500); back()
    }

    @Test fun m2_live() = film("m2_live") { tap("센서데이터 진단", 2500); desc("바 그래프", 1500); desc("그래프", 1500); desc("겹침", 1500); desc("텍스트"); tap("냉각수 온도"); back() }

    @Test fun m3_tools() = film("m3_tools") {
        key("전체 도구"); tap("부가기능"); tap("조향각 센서 다시 맞추기"); tap("공회전 다시 학습"); back(); back(); tap("강제구동", 2000); key("센서데이터"); key("센서데이터"); back(); tap("OBD-II", 2500); tap("자기진단"); tap("고장상황", 1800); tap("온보드 시험", 1800); back(); back()
    }

    @Test fun m4_ai() { if (AppGraph.lastReport.value == null) { ScanRunner.start(ScanRunner.Request()); val end = SystemClock.uptimeMillis() + 60_000; while (AppGraph.lastReport.value == null && SystemClock.uptimeMillis() < end) Thread.sleep(200) }
        ui { DiagRunner.reset() }
        film("m4_ai") { tap("AI 진단"); tap("방금 검색한 결과로", 2500); key("건너뛰기", 3000); tap("그 실린더에 그대로 있어요", 1500); key("되돌리기", 1500); act("다른 문제", 1200) { val p = find { d.findObject(By.pkg(pkg).textStartsWith("2. "))?.visibleCenter }; d.click(p.x, p.y) }; back() }
    }

    @Test fun m5_pickCar() = film("m5_car") { key("차종 선택", 1500); tap("현대"); act("쏘나타") { val p = find { d.findObject(By.pkg(pkg).textStartsWith("쏘나타"))?.visibleCenter }; d.click(p.x, p.y) }; desc("닫기"); key("환경설정"); tap("화면 · 용어"); back(); back() }

    @Test fun m6_rotate() = film("m6_rotate") { ui { Ui.openScan(null, null) }; Thread.sleep(800); tap("고장코드"); tap("P0300", 1500); act("눕히기", 3000) { if (d.displayWidth < d.displayHeight) d.setOrientationLeft() else d.setOrientationRight() }; act("세우기", 3000) { d.setOrientationNatural() }; back() }
}
