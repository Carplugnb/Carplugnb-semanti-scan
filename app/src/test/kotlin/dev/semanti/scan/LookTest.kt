package dev.semanti.scan

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import dev.semanti.scan.ui.MainActivity
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 에뮬레이터 없이 이 컴퓨터에서 진짜 화면을 그려 PNG 로 저장해요(scripts/look.sh). 모습을 고칠 때 빨리 보려고 써요.
 * 한 줄에 하나: 파일이름 크기(p 폰 · t 태블릿 세로 · l 태블릿 가로) 화면 [기다릴 초] [브랜드] [누를 곳 x,y(dp) …]
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class LookTest {
    private val size = mapOf("p" to "w393dp-h873dp-port-notnight-440dpi", "t" to "w900dp-h1280dp-port-notnight-xhdpi", "l" to "w1280dp-h900dp-land-notnight-xhdpi")

    private fun spin(ms: Long) { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS); Thread.sleep(3) } }

    /** 화면의 한 곳을 눌렀다 떼기(창이 떠 있으면 그 창 안) */
    private fun tap(v: android.view.View, x: Float, y: Float) { val t = android.os.SystemClock.uptimeMillis(); val d = v.resources.displayMetrics.density
        listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP).forEach { a -> android.view.MotionEvent.obtain(t, android.os.SystemClock.uptimeMillis(), a, x * d, y * d, 0).let { v.dispatchTouchEvent(it); it.recycle() }; spin(60) } }

    @Test fun draw() {
        val out = File(System.getProperty("look.out")!!).apply { mkdirs() }
        File(System.getProperty("look.list")!!).readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { it.split(Regex("\\s+")) }.groupBy { it[1] }.forEach { (sz, l) ->
            RuntimeEnvironment.setQualifiers("ko-rKR-" + size.getValue(sz))
            val c = Robolectric.buildActivity(MainActivity::class.java, Intent().putExtra("shot", l[0][2])).setup(); spin(7000)
            l.forEach { a -> val name = a[0]; val shot = a[2]; val b0 = a.getOrNull(4)?.let { dev.semanti.scan.core.vehicle.Brand.valueOf(it) }
                AppGraph.conn.value = AppGraph.conn.value.copy(brand = b0 ?: dev.semanti.scan.core.vehicle.Brand.KIA); AppGraph.currentVehicle.value = AppGraph.currentVehicle.value?.copy(brand = b0 ?: dev.semanti.scan.core.vehicle.Brand.KIA, model = if (b0 == null) "" else "차종 이름")
                c.newIntent(Intent().putExtra("shot", shot)); spin((a.getOrElse(3) { "2.5" }.toDouble() * 1000).toLong())
                a.drop(5).forEach { p -> val (x, y) = p.split(",").map { it.toFloat() }; tap(ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView ?: c.get().window.decorView, x, y); spin(900) }
                val v = c.get().window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); val cv = Canvas(b); v.draw(cv)
                ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView?.let { d -> cv.drawColor(0x66000000); cv.save(); cv.translate((v.width - d.width) / 2f, (v.height - d.height) / 2f); d.draw(cv); cv.restore() }
                File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; println("그림 $name ${b.width}x${b.height}")
            }
            c.pause().stop().destroy()
        }
    }
}
