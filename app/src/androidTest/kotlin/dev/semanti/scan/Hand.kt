package dev.semanti.scan

import android.content.Intent
import android.graphics.Point
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import dev.semanti.scan.ui.FirstNotice
import dev.semanti.scan.ui.MainActivity
import dev.semanti.scan.ui.Ui
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File

/** 눌러 보는 검사(WalkTest · KeysTest)가 같이 쓰는 손. 실패하면 그 순간 화면을 남겨요 */
abstract class Hand {
    protected val inst = InstrumentationRegistry.getInstrumentation()
    protected val d: UiDevice = UiDevice.getInstance(inst)
    protected val pkg = inst.targetContext.packageName
    protected val out = File(inst.targetContext.getExternalFilesDir(null), "walk").apply { mkdirs() }

    @get:Rule val onFail = object : TestWatcher() {
        override fun failed(e: Throwable, desc: Description) = shoot(desc.methodName, e)
        override fun succeeded(desc: Description) { d.takeScreenshot(File(out, "ok_${desc.methodName}.png")) }
    }

    private fun shoot(name: String, e: Throwable) { d.takeScreenshot(File(out, "FAIL_${name}.png")); File(out, "FAIL_${name}.txt").writeText("${e.message}\n화면: ${Ui.place.value}\n" + fresh(3000) { d.findObjects(By.pkg(pkg)).mapNotNull { runCatching { it.text ?: it.contentDescription }.getOrNull() } }.orEmpty().filter { it.isNotBlank() }.distinct().joinToString(" | ")) }
    /** 하던 일이 실패하면 그 순간의 화면을 남겨요. 뒷정리까지 실패해도 처음 실패한 까닭이 가려지지 않아요 */
    protected fun tidy(name: String, after: () -> Unit, work: () -> Unit) {
        try { work() } catch (e: Throwable) { runCatching { shoot(name + "_at", e) }; runCatching(after); throw e }
        after()
    }

    // ── 손 ── (화면이 계속 새로 그려져서, 찾은 물건이 아니라 '자리'만 받아 바로 눌러요. 접근성 정보는 매번 새로 읽어요)

    protected fun ui(f: () -> Unit) = inst.runOnMainSync(f)
    protected fun until(what: String, ms: Long = 15_000, why: () -> Any? = { null }, ok: () -> Boolean) { val t = System.currentTimeMillis(); while (!ok()) { if (System.currentTimeMillis() - t > ms) throw AssertionError("$what — ${ms / 1000}초를 기다려도 안 돼요" + (why()?.let { " ($it)" } ?: "")); Thread.sleep(120) } }
    protected fun <T> fresh(ms: Long, f: () -> T?): T? { val end = System.currentTimeMillis() + ms; while (true) { inst.freshTree(); val r = try { f() } catch (_: StaleObjectException) { null }; if (r != null) return r; if (System.currentTimeMillis() > end) return null; Thread.sleep(150) } }
    protected fun spots(s: BySelector): List<Point> = fresh(1500) { d.findObjects(s).map { it.visibleCenter }.ifEmpty { null } }.orEmpty()
    protected fun spot(s: BySelector, ms: Long): Point? = fresh(ms) { d.findObject(s)?.visibleCenter }
    protected fun hit(p: Point) { d.click(p.x, p.y); Thread.sleep(400) }
    protected fun has(text: String): Boolean = fresh(0) { if (d.hasObject(By.pkg(pkg).textContains(text))) true else null } == true
    protected fun see(text: String, ms: Long = 15_000) { spot(By.pkg(pkg).textContains(text), ms) ?: scrollTo(text) ?: throw AssertionError("'$text' 가 화면에 없어요") }
    protected fun desc(label: String) = hit(spot(By.pkg(pkg).desc(label), 10_000) ?: throw AssertionError("'$label' 단추가 없어요"))
    /** 글자 그대로인 것을 눌러요. 화면 아래에 있으면 밀어 올려서 찾아요 */
    protected fun tap(text: String, ms: Long = 6000) = hit(spot(By.pkg(pkg).text(text), ms) ?: scrollTo(text) ?: throw AssertionError("'$text' 가 화면에 없어서 누르지 못했어요"))
    protected fun tapHas(text: String, ms: Long = 6000) = hit(spot(By.pkg(pkg).textContains(text), ms) ?: scrollTo(text) ?: throw AssertionError("'$text' 가 들어간 것이 화면에 없어요"))
    /** 옆으로 밀리는 줄에서 찾아 눌러요. [beside] 는 그 줄에 지금 보이는 글 */
    protected fun tapAcross(text: String, beside: String) { val y = (spot(By.pkg(pkg).text(beside), 10_000) ?: throw AssertionError("'$beside' 가 화면에 없어요")).y; val w = d.displayWidth
        repeat(7) { spot(By.pkg(pkg).text(text), 500)?.let { hit(it); return }; d.swipe(w * 3 / 4, y, w / 4, y, 24); Thread.sleep(500) }; throw AssertionError("'$text' 가 옆으로 밀어도 없어요") }
    /** 목록의 줄 누르기: 글 적는 칸과 맨 위 차 이름 줄은 빼요 */
    protected fun tapRow(text: String, ms: Long = 6000) { val top = d.displayHeight * 0.16
        hit(fresh(ms) { d.findObjects(By.pkg(pkg).textContains(text)).filter { it.className != "android.widget.EditText" }.map { it.visibleCenter }.filter { it.y > top }.minByOrNull { it.y } } ?: throw AssertionError("'$text' 줄이 화면에 없어요")) }
    /** 넓은 화면은 왼쪽·오른쪽 칸이 따로 밀려서 둘 다 밀어 봐요. 낮은 상세 칸에서는 지나칠 수 있어서, 없으면 거꾸로도 훑어요 */
    protected fun scrollTo(text: String): Point? {
        val w = d.displayWidth; val h = d.displayHeight; val xs = listOf(w / 3, w * 3 / 4)
        fun look() = spot(By.pkg(pkg).textContains(text), 0)?.takeIf { it.y < h * 0.88 }
        for (x in xs) repeat(8) { look()?.let { return it }; d.swipe(x, h * 3 / 5, x, h * 2 / 5, 24); Thread.sleep(400) }
        return look() ?: seekUp(text)
    }
    /** 위로 밀려 올라간 것을 다시 내려서 찾아요. 아래에 펼친 상세 칸 안에서 밀어요 */
    private fun seekUp(text: String): Point? {
        val w = d.displayWidth; val h = d.displayHeight
        for (x in listOf(w * 3 / 4, w / 3)) repeat(8) { d.swipe(x, h * 62 / 100, x, h * 82 / 100, 24); Thread.sleep(400); spot(By.pkg(pkg).textContains(text), 0)?.takeIf { it.y < h * 0.88 }?.let { return it } }
        return null
    }
    protected fun seeUp(text: String) { spot(By.pkg(pkg).textContains(text), 800) ?: seekUp(text) ?: throw AssertionError("'$text' 가 화면에 없어요(위로 밀어 봄)") }
    /** 기능키를 누르고 바뀔 때까지. 화면이 넘어가는 중이라 누름이 먹지 않았으면 한 번 더 눌러요 */
    protected fun keyUntil(label: String, what: String, ms: Long, why: () -> Any? = { null }, ok: () -> Boolean) {
        key(label); val t = System.currentTimeMillis(); while (!ok() && System.currentTimeMillis() - t < 4000) Thread.sleep(200); if (!ok()) runCatching { key(label) }; until(what, ms, why, ok)
    }
    /** 바닥 기능키: 자리가 모자라 '기능' 안에 들어갔으면 열어서 눌러요 */
    protected fun key(label: String) {
        fun bottom(t: String) = spots(By.pkg(pkg).text(t)).filter { it.y > d.displayHeight * 0.72 }.maxByOrNull { it.y }
        val b = bottom(label) ?: run { Thread.sleep(600); bottom(label) }
        if (b != null) { hit(b); return }
        // 무선을 끊고 붙이는 동안에는 기능키가 조금 늦게 바뀌어요
        if (bottom("기능") == null) { val end = System.currentTimeMillis() + 5000; while (System.currentTimeMillis() < end) { Thread.sleep(300); bottom(label)?.let { hit(it); return } } }
        // 메뉴가 펼쳐지는 동안에는 자리가 움직이고, 뒤 화면의 긴 알림 글도 같은 말로 시작할 수 있어요
        fun item() = fresh(6000) { d.findObjects(By.pkg(pkg).textStartsWith(label)).filter { it.text.length <= label.length + 12 }.map { it.visibleCenter }.maxByOrNull { it.y } }
        hit(bottom("기능") ?: throw AssertionError("기능키 '$label' 가 없어요")); item(); Thread.sleep(400); hit(item() ?: throw AssertionError("'기능' 안에 '$label' 가 없어요"))
    }
    protected fun hold(label: String) { val c = fresh(8000) { d.findObjects(By.pkg(pkg).text(label)).map { it.visibleCenter }.maxByOrNull { it.y } } ?: throw AssertionError("길게 누를 '$label' 가 없어요"); d.swipe(c.x, c.y, c.x, c.y, 360); Thread.sleep(400) }
    /** 글 적는 칸에 넣기. 칸이 화면 아래에 있으면 밀어 올려요 */
    protected fun type(text: String, nth: Int = 0) {
        fun put(ms: Long) = fresh(ms) { d.findObjects(By.pkg(pkg).clazz("android.widget.EditText")).getOrNull(nth)?.let { it.text = text; true } }
        if (put(5000) == null) { val w = d.displayWidth; val h = d.displayHeight; if ((1..6).none { d.swipe(w / 2, h * 3 / 5, w / 2, h * 3 / 10, 24); Thread.sleep(400); put(300) != null }) throw AssertionError("글 넣는 칸이 없어요") }
        Thread.sleep(500)
    }
    protected fun back() { d.pressBack(); Thread.sleep(700) }
    /** 뒤로 눌러 닫은 창이 정말 닫혔는지. 창이 막 뜨는 중에 누른 '뒤로'는 느린 기기에서 사라질 때가 있어서 한 번 더 눌러요 */
    protected fun gone(text: String) { for (i in 0 until 3) { if (!has(text)) return; Thread.sleep(800); if (has(text)) back() }; assertTrue("'$text' 창이 안 닫혀요", !has(text)) }
    protected fun home() { ui { Ui.selectVehicle.value = false; Ui.goHome() }; Thread.sleep(500) }
    protected fun tool(id: String) { ui { Ui.goHome(); Ui.openTool(id) }; Thread.sleep(700) }
    /** 다른 앱(보내기 창 등)이 떴다가 돌아오기 */
    protected fun outside(what: String) { until("$what 창이 안 떠요", 10_000) { d.currentPackageName != pkg || d.hasObject(By.pkg("com.android.intentresolver")) || d.hasObject(By.pkg("android")) }; Thread.sleep(700); d.pressBack(); Thread.sleep(900); if (d.currentPackageName != pkg) { d.pressBack(); Thread.sleep(900) } }

    /** 글자를 크게 적은 그림(사진 대신) */
    protected fun picture(text: String): ByteArray { val b = android.graphics.Bitmap.createBitmap(640, 400, android.graphics.Bitmap.Config.ARGB_8888); android.graphics.Canvas(b).apply { drawColor(android.graphics.Color.rgb(250, 205, 60)); drawText(text, 40f, 250f, android.graphics.Paint().apply { color = android.graphics.Color.BLACK; textSize = 150f; isFakeBoldText = true; isAntiAlias = true }) }
        return java.io.ByteArrayOutputStream().also { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray() }

    /** 지운 적 없는 새 데모 차량에 붙기 */
    protected fun freshCar() { Guiding.demoHands = true; if (Guiding.busy) { Guiding.halt(); until("하던 재기 멈추기", 15_000) { !Guiding.busy } }; AppGraph.disconnect(); AppGraph.settings.adapterType = AdapterType.DEMO; AppGraph.connect(false); assertTrue("데모 차량에 연결하지 못했어요: ${AppGraph.conn.value.error}", AppGraph.conn.value.connected) }
    protected fun scanned() { if (AppGraph.lastReport.value?.obdDtcs.isNullOrEmpty()) { freshCar(); ScanRunner.start(ScanRunner.Request()); until("고장코드 검색", 60_000) { !ScanRunner.state.value.busy && AppGraph.lastReport.value != null } } }

    /** 권한 주기. 안드로이드 8 에는 검사용 명령이 없어서 셸로 줘요(없는 권한이면 그냥 넘어가요) */
    private fun allow(p: String) { if (android.os.Build.VERSION.SDK_INT >= 28) runCatching { inst.uiAutomation.grantRuntimePermission(pkg, p) } else runCatching { android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("pm grant $pkg $p")).use { it.readBytes() } } }

    /** 검사마다 먼저: 권한을 주고 앱을 새로 켜서 첫 화면까지. 처음 켜는 검사만 따로 해요 */
    @Before fun open() = ready()
    protected open fun ready() {
        Configurator.getInstance().waitForIdleTimeout = 0; Configurator.getInstance().waitForSelectorTimeout = 0
        listOf("BLUETOOTH_CONNECT", "BLUETOOTH_SCAN", "POST_NOTIFICATIONS", "RECORD_AUDIO", "ACCESS_FINE_LOCATION").forEach { allow("android.permission.$it") }
        FirstNotice.done(); AppGraph.settings.mode = "pro"   // 처음 안내와 쓰는 방식 고르기는 FirstRunTest 가 봐요. 일반인용은 m 검사들이
        inst.targetContext.startActivity(Intent(inst.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        // 느린 에뮬레이터에서 런처가 '응답 없음' 창을 띄우면 닫아요
        until("앱 켜기", 40_000) { d.findObject(By.res("android", "aerr_wait"))?.click(); if (d.hasObject(By.res("android", "aerr_restart"))) d.pressBack(); d.currentPackageName == pkg }; home()
        see("고장코드 검색", 30_000)
    }
}

/** 접근성 정보를 새로 읽게 해요. 안드로이드 13 까지는 그런 명령이 없어서, 같은 설정을 다시 넣어 묵은 것을 버리게 해요 */
internal fun android.app.Instrumentation.freshTree() { if (android.os.Build.VERSION.SDK_INT >= 34) uiAutomation.clearCache() else uiAutomation.run { serviceInfo = serviceInfo } }
