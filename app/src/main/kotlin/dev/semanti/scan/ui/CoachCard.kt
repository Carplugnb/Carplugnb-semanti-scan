package dev.semanti.scan.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.Guiding
import dev.semanti.scan.core.diag.Guide

/*
 * 재는 동안의 안내. 태블릿을 보닛에 올려 두고 운전석에서도 읽히게 지금 할 일 한 줄만 크게 하고,
 * 움직여야 할 때와 그대로 기다릴 때는 바탕색으로 갈라요.
 */

/** 이 화면이 그리는 안내 자리. 같은 이름([Guiding.Session.seat])의 안내가 있을 때만 나와요. 화면을 떠났거나 창이 낮아서 본문 안에 다 안 들어가면 [CoachFloat] 이 맡아요 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CoachSeat(seat: String, modifier: Modifier = Modifier) {
    if (shortWindow) return
    if (LocalScreen.current.front) DisposableEffect(seat) { Guiding.sit(seat); onDispose { Guiding.leave(seat) } }
    val now by Guiding.now.collectAsStateWithLifecycle(); val here = remember { BringIntoViewRequester() }; val mine = now?.takeIf { it.session.seat == seat }
    // 할 일이 바뀔 때마다 그 한 줄이 보이게. 카드가 창보다 길면 아래쪽이 아니라 위쪽(할 일)을 맞춰요
    val head = with(LocalDensity.current) { Rect(0f, 0f, 1f, 168.dp.toPx()) }
    LaunchedEffect(mine?.session, mine?.guide?.say?.takeIf { mine.guide.act }) { if (mine != null) { withFrameNanos { }; withFrameNanos { }; here.bringIntoView(head) } }
    Column(modifier.bringIntoViewRequester(here)) { Reveal(mine) { CoachCard(it) } }
}

/** 다른 화면을 보고 있거나 AI 가 시켰을 때: 화면 위쪽에 떠서 할 일을 알려요. 아래 화면은 그대로 쓸 수 있어요 */
@Composable
fun CoachFloat(modifier: Modifier = Modifier) {
    val now by Guiding.now.collectAsStateWithLifecycle(); val seats by Guiding.seats.collectAsStateWithLifecycle()
    Reveal(now?.takeIf { it.session.seat !in seats }, modifier) { n ->
        Surface(Modifier.padding(horizontal = 12.dp, vertical = 8.dp).widthIn(max = 640.dp), shape = MaterialTheme.shapes.medium, shadowElevation = 6.dp) { CoachCard(n, floating = true) }
    }
}

@Composable
fun CoachCard(n: Guiding.Now, floating: Boolean = false, title: String = n.session.title) {
    val cs = MaterialTheme.colorScheme; val on = n.guide.act
    val bg by animateColorAsState(if (on) cs.primaryContainer else cs.surfaceContainerHigh, label = "bg"); val fg by animateColorAsState(if (on) cs.onPrimaryContainer else cs.onSurface, label = "fg")
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = bg, contentColor = fg) {
        CoachBody(n, (if (floating) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 16.dp), title.takeIf { floating })
    }
}

/** 안내의 속: 몇 번째 할 일인지 → 지금 할 일 → 방법 → 회전수와 남은 시간 → 멈추기 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CoachBody(n: Guiding.Now, modifier: Modifier, title: String?) {
    val g = n.guide; val ty = MaterialTheme.typography; val soft = LocalContentColor.current.copy(alpha = 0.78f); val voice by Guiding.voice.collectAsStateWithLifecycle(); val short = shortWindow
    Column(modifier, verticalArrangement = Arrangement.spacedBy(if (short) 4.dp else 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val at = g.at.coerceIn(0, g.plan.size - 1)
            Text((title?.let { "$it  " } ?: "") + "${at + 1}/${g.plan.size}  ${g.plan[at]}", Modifier.weight(1f), style = ty.labelLarge, color = soft)
            IconButton(onClick = { Guiding.setVoice(!voice) }) { Icon(if (voice) Icons.AutoMirrored.Outlined.VolumeUp else Icons.AutoMirrored.Outlined.VolumeOff, if (voice) "말소리 끄기" else "말소리 켜기") }
        }
        Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(if (short) 8.dp else 12.dp)) {
            if (voice) unheard()?.let { Text(it, style = ty.bodyMedium) }
            Steps(g)
            // 떨어진 데서도 읽히게 자리가 되는 만큼 크게
            BoxWithConstraints { val big = if (short || narrowPane) ty.headlineSmall else if (maxWidth > 560.dp) ty.displayMedium else ty.displaySmall
                Swap(g.say, g.say) { t -> Text(t, Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Assertive }, style = big) } }
            // 낮은 창에서는 방법보다 눈금이 먼저 보여야 해요
            if (g.more.isNotBlank() && !(short && g.band != null)) Text(g.more, style = if (short) ty.bodyMedium else ty.bodyLarge, color = soft)
            g.rpm?.let { r -> if (g.band != null) Gauge(r, g.band!!) else Figure("%,d".format(r), "rpm", if (Ui.easy) "" else g.value) } ?: g.value.takeIf { it.isNotBlank() }?.let { Figure(it, "", "") }
            if (g.rpm != null && g.band != null && g.value.isNotBlank() && !Ui.easy) Text(g.value, style = ty.titleMedium)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = n.session.stop, colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = LocalContentColor.current)) { Text("멈추기") }
                g.skip?.let { s -> TextButton(onClick = { n.session.skip?.invoke() }, colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current)) { Text(s) } }
                g.left?.let { Text("${it}초 남았어요", Modifier.padding(start = 8.dp), style = ty.titleMedium) }
            }
        }
    }
}

/** 말로 알려 주기로 했는데 안 들리는 까닭. 음량을 올리면 저절로 사라져요 */
@Composable
fun unheard(): String? = produceState<String?>(null) { while (true) { value = dev.semanti.scan.Voice.muted(); kotlinx.coroutines.delay(1_000) } }.value

/** 할 일마다 한 칸. 끝난 칸은 차고, 하는 중인 칸은 진행만큼 차요 */
@Composable
private fun Steps(g: Guide) = Row(Modifier.fillMaxWidth().clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    val c = LocalContentColor.current
    g.plan.indices.forEach { i ->
        val f by animateFloatAsState(if (i < g.at) 1f else if (i == g.at) (g.progress ?: 0.0).toFloat().coerceIn(0f, 1f) else 0f, label = "step")
        Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(c.copy(alpha = if (i == g.at) 0.3f else 0.14f))) { Box(Modifier.fillMaxWidth(f).fillMaxHeight().background(c)) }
    }
}

@Composable
private fun Figure(big: String, unit: String, more: String) = Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(big, style = MaterialTheme.typography.headlineMedium); if (unit.isNotEmpty()) Text(unit, Modifier.padding(bottom = 3.dp), style = MaterialTheme.typography.titleMedium)
    if (more.isNotBlank()) Text(more, Modifier.padding(start = 12.dp, bottom = 3.dp), style = MaterialTheme.typography.titleMedium)
}

/** 회전수 눈금: 맞춰야 할 자리와 지금 자리. 숫자를 읽지 않아도 더 밟을지 놓을지 보여요 */
@Composable
private fun Gauge(rpm: Int, band: IntRange) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val cs = MaterialTheme.colorScheme; val c = LocalContentColor.current; val top = maxOf(4_000, band.last * 3 / 2); val at by animateFloatAsState((rpm.toFloat() / top).coerceIn(0f, 1f), label = "rpm")
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("%,d".format(rpm), style = MaterialTheme.typography.headlineMedium); Text("rpm", Modifier.padding(bottom = 3.dp), style = MaterialTheme.typography.titleMedium)
        Text("맞출 곳 %,d~%,d".format(band.first, band.last), Modifier.padding(start = 12.dp, bottom = 3.dp), style = MaterialTheme.typography.titleSmall)
    }
    val zone = if (rpm in band) cs.ok else cs.primary
    Canvas(Modifier.fillMaxWidth().height(28.dp).clearAndSetSemantics { }) {
        val h = 12.dp.toPx(); val y = (size.height - h) / 2; val r = CornerRadius(h / 2)
        drawRoundRect(c.copy(alpha = 0.14f), Offset(0f, y), Size(size.width, h), r)
        drawRoundRect(zone, Offset(size.width * band.first / top, y), Size(size.width * (band.last - band.first) / top, h), r)
        val w = 6.dp.toPx(); drawRoundRect(c, Offset((size.width - w) * at, 0f), Size(w, size.height), CornerRadius(w / 2))
    }
}
