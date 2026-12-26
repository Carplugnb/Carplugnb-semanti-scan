package dev.semanti.scan

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import dev.semanti.scan.ui.MainActivity
import dev.semanti.scan.ui.textProbe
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
 * 에뮬레이터 없이 이 컴퓨터에서 진짜 화면을 그려 PNG 로 저장하고(scripts/look.sh), 깨진 곳을 찾아 audit.txt 에 적어요.
 * 한 줄에 하나: 파일이름 크기[@글씨배율] 화면 [기다릴 초] [브랜드] [누를 곳 x,y(dp) …]
 * 누를 곳 대신 film:x,y:장수:간격ms 를 쓰면 누른 뒤의 움직임을 프레임으로 찍어요(파일이름-01.png …).
 * tap:글자 는 그 글이 적힌 곳을 누르고(빈칸은 _), type:몇째:글자 는 그 입력칸에 글을 넣고, wait:ms 는 한 번 그린 뒤 그만큼 더 기다려요.
 * 첫 줄에 #font=경로앞부분 을 적으면 그 글꼴(경로앞부분-Regular.otf · Medium · Bold)로 그려요. 중국판 태블릿은 가운뎃점이 한 글자 폭이라 이것으로 봐요.
 * live:ms 는 그동안 16ms 마다 그리며 기다려요(답이 오면 저절로 밀려 올라가는 것처럼, 자리를 잡아 가며 움직이는 화면을 볼 때).
 * ime:높이dp 는 그만큼 키보드를 올려요(ime:0 이면 내려요). 첫 줄 무리에 #bars=상태표시줄dp,아래줄dp 를 적으면 진짜 기기처럼 그 자리를 비우고, 크기 y·Y 는 기기 전체 크기가 돼요.
 * turn:번수:간격ms 는 그 화면을 연 채 눕혔다 세우기를 되풀이해요. 돌리는 순간 앱이 꺼지면 어느 화면인지 audit.txt 에 남아요.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class LookTest {
    /** s 아주 작은 폰 · n 작은 폰 · p 폰 · w 폰 가로 · h 화면 분할 · k 키보드가 올라온 폰 · f 접는 폰 · t 태블릿 세로 · l 태블릿 가로 · y 8.8인치 태블릿 세로 · Y 8.8인치 태블릿 가로 · v 그 태블릿을 세워 반으로 나눈 창 · V 눕혀 반으로 나눈 창 (상태 표시줄과 제스처 자리 48dp 를 뺀 높이) */
    private val size = mapOf("s" to "w320dp-h520dp-port-notnight-xhdpi", "n" to "w360dp-h592dp-port-notnight-xhdpi", "p" to "w393dp-h873dp-port-notnight-440dpi", "w" to "w800dp-h336dp-land-notnight-xhdpi",
        "h" to "w411dp-h400dp-land-notnight-xhdpi", "k" to "w393dp-h545dp-port-notnight-xhdpi", "f" to "w673dp-h800dp-port-notnight-xhdpi", "t" to "w900dp-h1280dp-port-notnight-xhdpi", "l" to "w1280dp-h900dp-land-notnight-xhdpi",
        "y" to "w692dp-h1041dp-port-notnight-440dpi", "Y" to "w1105dp-h628dp-land-notnight-440dpi", "v" to "w692dp-h500dp-land-notnight-440dpi", "V" to "w548dp-h628dp-port-notnight-440dpi",
        "T" to "w692dp-h3000dp-port-notnight-xhdpi", "N" to "w360dp-h3600dp-port-notnight-xhdpi")   // 아주 긴 화면: 스크롤해야 보이는 데까지 한 장에

    /** 진짜 기기처럼 16ms 마다 그려 자리를 잡으면서 기다려요. 자리를 재서 저절로 밀리는 화면은 이렇게 해야 움직여요 */
    private fun live(v: View, ms: Long) { val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); val cv = Canvas(b); repeat((ms / 16).toInt()) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS); v.draw(cv); Thread.sleep(4) }; b.recycle() }
    private fun spin(ms: Long) { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS); Thread.sleep(3) }; repeat(40) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS) } }   // 마지막 40장은 움직임이 끝까지 가게

    /** 만든 소리를 방금 녹음한 것처럼 넣어요: tick 밸브 · squeal 벨트 · even 고른 엔진 · none 엔진 소리가 아님 · 그 밖에는 48kHz 한 채널 wav 파일의 자리(회전수를 모르는 3기통으로) */
    private fun heard(kind: String) {
        val file = File(kind).takeIf { it.isFile }?.readBytes()?.let { b -> val s = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN); FloatArray(minOf((b.size - 44) / 2, 480_000)) { s.getShort(44 + it * 2) / 32768f } }
        val sr = 48_000; val n = file?.size ?: (sr * 8); val r = java.util.Random(3); val f = 780 / 120.0; val x = FloatArray(n); var low = 0.0
        for (i in 0 until n) { val t = i.toDouble() / sr; val cyc = t * f; low += 0.12 * (r.nextGaussian() - low); val hit = Math.exp(-((cyc * 4) % 1.0) / 4 / f / 0.012)
            var v = if (kind == "none") 0.004 * r.nextGaussian() else 0.04 * (0.25 + hit) * low * 4 + 0.001 * r.nextGaussian()
            if (kind == "tick") { val d = ((cyc + 0.3) % 1.0) / f; v += 0.09 * Math.exp(-d / 0.0016) * Math.sin(2 * Math.PI * 5_200 * d) }
            if (kind == "squeal") v += 0.06 * (0.6 + 0.4 * Math.sin(2 * Math.PI * f * t)) * Math.sin(2 * Math.PI * 2_650 * t) + 0.03 * Math.sin(2 * Math.PI * 5_300 * t)
            x[i] = v.toFloat() }
        val track = List(50) { dev.semanti.scan.core.nvh.OrderTracking.Sample(it * 160.0, 780.0) }
        val s = if (file != null) dev.semanti.scan.core.nvh.NvhAnalyzer.analyze(listOf(file), sr, cylinders = 3, nfft = 16384) else dev.semanti.scan.core.nvh.NvhAnalyzer.analyze(listOf(x), sr, rpm = 780.0, speedKmh = 0.0, nfft = 16384, rpmTrack = if (kind == "none") emptyList() else track, situation = "idle")
        AppGraph.audio.last.value = s; GuidedCapture.past.value = mapOf("idle" to mapOf("situation" to "idle", "sound" to s), "start" to mapOf("situation" to "start", "sound" to s, "startUp" to mapOf("ok" to true, "crankRpm" to 231, "crankTimeS" to 0.8, "peakRpm" to 1310, "idleRpm" to 780, "idleSwingRpm" to 9, "notes" to listOf("회전수 흐름은 정상 범위예요."))))
    }

    /** 화면의 한 곳을 눌렀다 떼기(창이 떠 있으면 그 창 안) */
    private fun touch(v: View, x: Float, y: Float) { val t = android.os.SystemClock.uptimeMillis(); val d = v.resources.displayMetrics.density
        listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP).forEach { a -> android.view.MotionEvent.obtain(t, android.os.SystemClock.uptimeMillis(), a, x * d, y * d, 0).let { v.dispatchTouchEvent(it); it.recycle() }; ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS) } }

    /** 상태 표시줄 · 아래 줄 · 키보드 자리를 그 창에 알려 줘요 */
    private var bars = 0 to 0
    private fun insets(v: View, ime: Int = 0) { val d = v.resources.displayMetrics.density; fun px(dp: Int) = (dp * d).toInt()
        val t = android.view.WindowInsets.Type.statusBars(); val b = android.view.WindowInsets.Type.navigationBars(); val k = android.view.WindowInsets.Type.ime()
        v.dispatchApplyWindowInsets(android.view.WindowInsets.Builder().setInsets(t, android.graphics.Insets.of(0, px(bars.first), 0, 0)).setInsets(b, android.graphics.Insets.of(0, 0, 0, px(bars.second)))
            .setInsets(k, android.graphics.Insets.of(0, 0, 0, px(ime))).setVisible(t, bars.first > 0).setVisible(b, bars.second > 0).setVisible(k, ime > 0).build()) }

    private fun dialog() = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView
    private fun save(v: View, f: File) { val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); val cv = Canvas(b); v.draw(cv)
        dialog()?.let { d -> cv.drawColor(0x66000000); cv.save(); cv.translate((v.width - d.width) / 2f, (v.height - d.height) / 2f); d.draw(cv); cv.restore() }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    /** 눕혔다 세우기를 되풀이하고 처음 모양으로 돌려놔요(창 크기도 진짜로 바꿔요). 꺼지면 그 까닭을 돌려줘요 */
    private fun turn(c: org.robolectric.android.controller.ActivityController<MainActivity>, sz: String, times: Int, ms: Long): String? {
        val q = size.getValue(sz.substringBefore('@')); val (w, h) = Regex("w(\\d+)dp-h(\\d+)dp").find(q)!!.destructured; val v = c.get().window.decorView
        return runCatching { repeat(times + times % 2) { i -> val (a, b) = if (i % 2 == 0) h to w else w to h
            RuntimeEnvironment.setQualifiers("ko-rKR-" + q.replace("w${w}dp-h${h}dp", "w${a}dp-h${b}dp").replace(Regex("-(port|land)-"), if (a.toInt() > b.toInt()) "-land-" else "-port-")); RuntimeEnvironment.setFontScale(sz.substringAfter('@', "1").toFloat())
            c.configurationChange(c.get().resources.configuration)
            org.robolectric.shadow.api.Shadow.extract<Any>(View::class.java.getMethod("getViewRootImpl").invoke(v)).let { it.javaClass.getMethod("callDispatchResized").invoke(it) }
            // 진짜 기기처럼 16ms 마다 한 장씩 그려요. 그리지 않으면 자리 잡기가 밀려서 있을 수 없는 배치가 섞여요
            val cv = Canvas(Bitmap.createBitmap(1600, 1600, Bitmap.Config.ARGB_8888)); repeat((ms / 16).toInt()) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS); v.draw(cv) }
            check(v.width > v.height == a.toInt() > b.toInt()) { "창이 안 돌았어요 ${v.width}x${v.height}" }
        } }.exceptionOrNull()?.let { it.cause?.toString() ?: it.toString() }
    }

    @Test fun draw() {
        // 프레임을 16ms 마다 한 장씩: 이렇게 안 하면 움직임이 시작하자마자 끝나 있어요
        org.robolectric.shadows.ShadowChoreographer.setPaused(true); org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16))
        val out = File(System.getProperty("look.out")!!).apply { mkdirs() }; val audit = StringBuilder()
        File(System.getProperty("look.list")!!).readLines().firstOrNull { it.startsWith("#font=") }?.substringAfter('=')?.trim()?.let { p ->
            dev.semanti.scan.ui.fontProbe = androidx.compose.ui.text.font.FontFamily(listOf("Regular" to 400, "Medium" to 500, "Bold" to 700).map { (n, w) -> androidx.compose.ui.text.font.Font(File("$p-$n.otf"), androidx.compose.ui.text.font.FontWeight(w)) }) }
        File(System.getProperty("look.list")!!).readLines().firstOrNull { it.startsWith("#bars=") }?.substringAfter('=')?.split(",")?.let { bars = it[0].trim().toInt() to it[1].trim().toInt() }
        File(System.getProperty("look.list")!!).readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { it.split(Regex("\\s+")) }.groupBy { it[1] }.forEach { (sz, l) ->
            RuntimeEnvironment.setQualifiers("ko-rKR-" + size.getValue(sz.substringBefore('@')).replace(Regex("-h(\\d+)dp")) { "-h${it.groupValues[1].toInt() + bars.first + bars.second}dp" }); RuntimeEnvironment.setFontScale(sz.substringAfter('@', "1").toFloat())
            val texts = LinkedHashMap<String, TextLayoutResult>(); textProbe = { s, r -> texts[s] = r }
            val c = Robolectric.buildActivity(MainActivity::class.java, Intent().putExtra("shot", l[0][2])).setup(); spin(7000)
            l.forEach { a -> val name = a[0]; val shot = a[2]; val b0 = a.getOrNull(4)?.let { dev.semanti.scan.core.vehicle.Brand.valueOf(it) }
                if ("truck:" !in shot && "tesla:" !in shot) { AppGraph.conn.value = AppGraph.conn.value.copy(brand = b0 ?: dev.semanti.scan.core.vehicle.Brand.KIA); AppGraph.currentVehicle.value = AppGraph.currentVehicle.value?.copy(brand = b0 ?: dev.semanti.scan.core.vehicle.Brand.KIA, model = if (b0 == null) "" else "차종 이름") }   // "truck:화면" 은 데모 24V 상용차 그대로
                if (shot.endsWith("#select")) { c.newIntent(Intent().putExtra("shot", "home")); spin(400) }   // 앞에서 고르던 창을 닫고 처음부터
                if ("#heard-" in shot) heard(shot.substringAfter("#heard-"))
                c.newIntent(Intent().putExtra("shot", shot)); val v = c.get().window.decorView
                if (bars.first > 0) insets(v)
                a.firstOrNull { it.startsWith("roll:") }?.split(":")?.let { q -> repeat(q[1].toInt()) { i -> val end = System.currentTimeMillis() + 60; while (System.currentTimeMillis() < end) Thread.sleep(5); repeat(q[2].toInt() / 16) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS) }; save(v, File(out, "%s-%02d.png".format(name, i))) } }   // 누르지 않고 화면을 연 순간부터 찍어요
                a.firstOrNull { it.startsWith("turn:") }?.split(":")?.let { t -> spin(1200); turn(c, sz, t[1].toInt(), t[2].toLong())?.let { audit.append("$name\t$sz\t돌리면 꺼짐\t$it\n"); println("돌리면 꺼짐 $name $it") } }
                // 값이 계속 바뀌는 화면은 여기서 자리 잡기(레이아웃)가 뒤로 밀려서, 한 번 그려 자리를 잡게 한 다음 더 기다려요
                val nap = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); fun draw() { v.draw(Canvas(nap)); dialog()?.draw(Canvas(nap)) }
                spin(300); draw(); spin((a.getOrElse(3) { "2.5" }.toDouble() * 1000).toLong()); draw(); spin(300); draw(); nap.recycle(); spin(100); if (bars.first > 0) dialog()?.let { insets(it); spin(600) }
                a.drop(5).filter { !it.startsWith("roll:") && !it.startsWith("turn:") }.forEach { p -> if (p.startsWith("film:")) { val q = p.split(":"); val (x, y) = q[1].split(",").map { it.toFloat() }; touch(dialog() ?: v, x, y)
                        repeat(q[2].toInt()) { i -> save(v, File(out, "%s-%02d.png".format(name, i))); repeat(q[3].toInt() / 16) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS) } }; spin(600) }
                    else if (p.startsWith("tap:")) { if (!Audit.tap(dialog() ?: v, p.removePrefix("tap:").replace('_', ' '))) { println("못 누름 $name $p"); audit.append("$name\t$sz\t못 누름\t$p\n") }; live(v, 600); spin(600); if (bars.first > 0) dialog()?.let { insets(it) }; dialog()?.let { d -> d.draw(Canvas(Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888))) }; spin(300) }
                    else if (p.startsWith("wait:")) { val w = dialog() ?: v; val b = Bitmap.createBitmap(w.width, w.height, Bitmap.Config.ARGB_8888); w.draw(Canvas(b)); spin(p.removePrefix("wait:").toLong()); w.draw(Canvas(b)); b.recycle(); spin(200) }   // 자리 잡기는 그릴 때 하니까 한 번 그리고 기다려요
                    else if (p.startsWith("live:")) live(dialog() ?: v, p.removePrefix("live:").toLong())
                    else if (p.startsWith("ime:")) { insets(dialog() ?: v, p.removePrefix("ime:").toInt()); spin(900) }
                    else if (p.startsWith("type:")) { val q = p.split(":", limit = 3); Audit.type(dialog() ?: v, q[1].toInt(), q[2].replace('_', ' ')); spin(900) }
                    else { val (x, y) = p.split(",").map { it.toFloat() }; touch(dialog() ?: v, x, y); spin(900) } }
                save(v, File(out, "$name.png")); println("그림 $name ${v.width}x${v.height}")
                Audit.check(listOfNotNull(dialog() ?: v), texts).forEach { audit.append(name).append('\t').append(sz).append('\t').append(it).append('\n') }
            }
            c.pause().stop().destroy(); textProbe = null
        }
        File(out, "audit.txt").writeText(audit.toString())
    }
}

/** 그려진 화면에서 깨진 곳 찾기: 말줄임, 낱말 가운데서 끊긴 줄, 화면 밖으로 잘린 것, 서로 겹친 글, 48dp 보다 작은 누름칸 */
private object Audit {
    private fun roots(v: View): List<RootForTest> = if (v is RootForTest) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { roots(v.getChildAt(it)) } else emptyList()
    private fun walk(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap { walk(it) }
    private fun name(n: SemanticsNode): String = n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text } ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") ?: n.children.firstNotNullOfOrNull { name(it).ifBlank { null } } ?: ""
    private fun up(n: SemanticsNode) = generateSequence(n.parent) { it.parent }
    private fun own(n: SemanticsNode) = (n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text } ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") ?: "").replace("\uFEFF", "")
    private fun all(v: View) = roots(v).flatMap { walk(it.semanticsOwner.unmergedRootSemanticsNode) }

    /** 글이 적힌 곳 누르기: 딱 맞는 것 먼저, 없으면 그 글로 시작하는 것 */
    fun tap(v: View, text: String): Boolean { val l = all(v); val n = l.firstOrNull { own(it) == text } ?: l.firstOrNull { own(it).startsWith(text) } ?: return false
        return generateSequence(n) { it.parent }.firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }?.invoke() ?: false }
    fun type(v: View, i: Int, text: String) { all(v).filter { it.config.contains(SemanticsActions.SetText) }[i].config[SemanticsActions.SetText].action!!.invoke(androidx.compose.ui.text.AnnotatedString(text)) }
    private fun word(a: Char, b: Char) = !a.isWhitespace() && !b.isWhitespace() && (a == '\uFEFF' || b == '\uFEFF' || (a.isLetterOrDigit() && b.isLetterOrDigit()))

    fun check(views: List<View>, texts: Map<String, TextLayoutResult>): List<String> {
        val out = ArrayList<String>()
        views.flatMap { roots(it) }.forEach { root -> val d = root.density.density; val all = walk(root.semanticsOwner.unmergedRootSemanticsNode); val screen = root.semanticsOwner.unmergedRootSemanticsNode.boundsInRoot
            val seen = all.filter { it.config.contains(SemanticsProperties.Text) }.flatMap { n -> n.config[SemanticsProperties.Text].map { it.text } }.toSet()
            texts.filterKeys { it in seen }.forEach { (s, r) ->
                if ((0 until r.lineCount).any { r.isLineEllipsized(it) }) out += "말줄임\t$s"
                else if (r.hasVisualOverflow) out += "글 잘림\t$s"
                val t = r.layoutInput.text.text; (0 until r.lineCount - 1).forEach { i -> val e = r.getLineEnd(i); if (e in 1 until t.length && word(t[e - 1], t[e])) out += "낱말 끊김\t" + s.take(60) }
            }
            val leaves = all.filter { it.config.contains(SemanticsProperties.Text) && it.boundsInRoot.width > 1 && it.boundsInRoot.height > 1 }
            all.forEach { n -> n.config.getOrNull(SemanticsProperties.EditableText)?.text?.takeIf { '\uFEFF' in it }?.let { out += "화면 읽기에 이음표\t" + it.take(40) } }
            all.forEach { n ->
                val click = n.config.contains(SemanticsActions.OnClick) && !n.config.contains(SemanticsProperties.Disabled); val text = n.config.contains(SemanticsProperties.Text); if (!click && !text) return@forEach
                val full = Rect(n.positionInRoot, androidx.compose.ui.geometry.Size(n.size.width.toFloat(), n.size.height.toFloat())); val b = n.boundsInRoot
                val vs = up(n).any { it.config.contains(SemanticsProperties.VerticalScrollAxisRange) }; val hs = up(n).any { it.config.contains(SemanticsProperties.HorizontalScrollAxisRange) }
                val off = b.width < 1 || b.height < 1   // 스크롤 안에서 아직 안 보이는 자리는 괜찮아요
                if (if (off) !vs && !hs else (!vs && full.height - b.height > 1.5f || !hs && full.width - b.width > 1.5f)) out += "잘려 나감\t${name(n).take(50)} (${((full.width - b.width) / d).toInt()}x${((full.height - b.height) / d).toInt()}dp)"
                val t = n.touchBoundsInRoot
                if (click && b.width > 1 && b.height > 1 && !vs && !hs && (t.width / d < 47.5f || t.height / d < 47.5f) && full.height - b.height < 1.5f) out += "누름칸 작음\t${name(n).take(40)} (${(t.width / d).toInt()}x${(t.height / d).toInt()}dp)"
            }
            leaves.forEachIndexed { i, a -> leaves.drop(i + 1).forEach { b -> if (up(b).none { it.id == a.id } && up(a).none { it.id == b.id }) { val x = a.boundsInRoot.intersect(b.boundsInRoot); if (x.width > 3 && x.height > 3) out += "겹침\t${name(a).take(30)} × ${name(b).take(30)}" } } }
            // 옆 칸 글과 4dp 도 안 떨어져 붙어 보이는 것(칸 너비가 아니라 글자가 그려진 끝을 봐요)
            // 빈 글과, 누르는 칸 안에서 여백을 둔 글(글자가 시작하는 자리를 몰라요)은 빼요
            fun ink(n: SemanticsNode): Pair<Float, Float>? = if (own(n).isBlank() || n.config.contains(SemanticsActions.OnClick)) null else texts[n.config[SemanticsProperties.Text].joinToString("") { it.text }]?.takeIf { it.lineCount > 0 }?.let { r -> n.positionInRoot.x + (0 until r.lineCount).minOf { r.getLineLeft(it) } to n.positionInRoot.x + (0 until r.lineCount).maxOf { r.getLineRight(it) } }
            leaves.forEach { a -> val ia = ink(a) ?: return@forEach; leaves.forEach { b -> if (a.id != b.id) { val ib = ink(b); if (ib != null) { val gap = ib.first - ia.second; val x = minOf(a.boundsInRoot.bottom, b.boundsInRoot.bottom) - maxOf(a.boundsInRoot.top, b.boundsInRoot.top)
                if (gap > -2f && gap < 4 * d && ib.first > ia.first && x > 6 * d) out += "붙음\t${name(a).take(24)} | ${name(b).take(24)}" } } } }
            if (screen.width < 1) out += "빈 화면\t"
        }
        return out.distinct()
    }
}
