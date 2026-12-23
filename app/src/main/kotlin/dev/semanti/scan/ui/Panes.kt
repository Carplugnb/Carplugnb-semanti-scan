package dev.semanti.scan.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 눕히거나 세우면 목록 맨 앞 칸(거르기·찾기)이 생겼다 없어져요. 맨 위를 보고 있었으면 맨 위에 다시 맞춰서 첫 줄이 반쯤 잘려 보이지 않게 해요 */
@Composable
fun SettleTop(first: () -> Int, then: suspend () -> Unit = {}, toTop: suspend () -> Unit) {
    val short = shortWindow; val was = remember { booleanArrayOf(short) }
    // 돌리는 순간에는 새 방향에 앞 창 크기가 한두 장 섞여 와요. 자리를 잡은 뒤에 맞춰요(기기가 도는 동안이라 눈에 안 띄어요)
    LaunchedEffect(short) { if (was[0] != short) { was[0] = short; delay(150); if (first() <= 1) toTop(); then() } }
}

/** 목록이 통째로 새 배치로 바뀌는 중인지. 이때는 칸이 저마다 새 자리로 날아가지 않아요 */
val LocalReflow = compositionLocalOf { false }

/**
 * 목록과 상세를 같이 두는 틀. 넓은 창은 오른쪽 카드, 좁은 창은 아래에서 올라오는 시트예요(머티리얼 3 목록-상세, 표준 하단 시트).
 *  - 시트는 손잡이를 끌어서 반쯤 · 가득 사이를 오가고, 아래로 끝까지 내리면 닫혀요.
 *  - 움직이는 동안에는 자리만 다시 잡고 내용은 다시 그리지 않아서 느린 태블릿에서도 끊기지 않아요.
 *  - 칸 표(cells)는 옆에 상세가 열려 폭이 줄면 칸들이 줄을 옮겨요. 서로 엇갈려 날아다니지 않게, 이전 배치가 사라진 다음 새 배치가 나타나요.
 * list 에 주는 값은 시트가 가리는 높이예요(목록 아래 여백으로 써서 마지막 줄까지 올려 볼 수 있게).
 */
@Composable
fun ListDetail(open: Boolean, full: Boolean, onFull: (Boolean) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier, cells: Boolean = false, list: @Composable (Dp) -> Unit, detail: @Composable () -> Unit) = BoxWithConstraints(modifier.clipToBounds()) {
    val side = twoPane; val whole = (if (side) constraints.maxWidth else constraints.maxHeight).toFloat()
    // 화면 분할처럼 낮은 창에서는 반쪽 시트에 글이 몇 줄 안 들어가서 바로 가득 열어요
    val part = if (side) whole * 0.48f else if (maxHeight < 360.dp) whole else whole * 0.56f
    val goal = if (!open) 0f else if (full) whole else part
    val shown = remember(side) { Animatable(goal) }; val scope = rememberCoroutineScope()
    suspend fun go(to: Float) = shown.animateTo(to, tween(if (to > shown.value) 350 else 220, easing = if (to > shown.value) Motion.Enter else Motion.Exit))
    LaunchedEffect(goal) { go(goal) }
    val there by remember(side) { derivedStateOf { shown.value > 0.5f } }
    // 닫히는 동안에는 열려 있던 크기 그대로 밀려 나가요(글이 좁아지며 다시 접히지 않게)
    val last = remember { floatArrayOf(part) }; if (goal > 0f) last[0] = goal
    val drag = if (side) Modifier else Modifier.draggable(rememberDraggableState { dy -> scope.launch { shown.snapTo((shown.value - dy).coerceIn(0f, whole)) } }, Orientation.Vertical, onDragStopped = { v ->
        val stops = listOf(0f, part, whole).distinct(); val now = shown.value
        val to = if (v > 900) stops.last { it < now || it == 0f } else if (v < -900) stops.first { it > now || it == whole } else stops.minBy { kotlin.math.abs(it - now) }
        if (to == 0f) onClose() else onFull(to == whole && part != whole); scope.launch { go(to) }
    })
    val pad = with(androidx.compose.ui.platform.LocalDensity.current) { (if (side || goal == 0f) 0f else part).toDp() }
    val calm = side && cells; var narrow by remember(side) { mutableStateOf(open) }; var turning by remember { mutableStateOf(false) }; val ink = remember(side) { Animatable(1f) }
    LaunchedEffect(open, calm) {
        if (!calm) { narrow = open; turning = false; ink.snapTo(1f); return@LaunchedEffect }
        if (narrow != open) { turning = true; ink.animateTo(0f, tween(90, easing = FastOutLinearInEasing)); narrow = open; withFrameNanos { } }
        ink.animateTo(1f, tween(210, easing = LinearOutSlowInEasing)); turning = false
    }
    val tight = side && maxWidth * 0.5f < 480.dp   // 나눠 쓰면 한쪽이 폰보다 좁아지는 창
    Layout(content = {
        CompositionLocalProvider(LocalTight provides (tight && (if (calm) narrow else open || there)), LocalReflow provides turning) { Box(Modifier.graphicsLayer { alpha = ink.value }) { list(pad) } }
        if (there || open) CompositionLocalProvider(LocalTight provides tight) { Box { DetailFrame(side, drag, detail) } }
    }) { ms, c ->
        val v = shown.value; val size = maxOf(v, last[0]).roundToInt()
        val l = ms[0].measure(if (side) Constraints.fixed((whole - (if (!calm) minOf(v, part) else if (narrow) part else 0f)).roundToInt(), c.maxHeight) else Constraints.fixed(c.maxWidth, c.maxHeight))
        val d = ms.getOrNull(1)?.measure(if (side) Constraints.fixed(size, c.maxHeight) else Constraints.fixed(c.maxWidth, size))
        layout(c.maxWidth, c.maxHeight) { l.place(0, 0); d?.place(if (side) c.maxWidth - v.roundToInt() else 0, if (side) 0 else c.maxHeight - v.roundToInt()) }
    }
}

@Composable
private fun DetailFrame(side: Boolean, drag: Modifier, detail: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme; val gap = if (shortWindow) 8.dp else 16.dp
    Surface(if (side) Modifier.padding(end = EDGE, top = gap, bottom = gap) else Modifier, shape = if (side) MaterialTheme.shapes.medium else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), color = cs.surfaceContainerLow) {
        CompositionLocalProvider(LocalOnCell provides true) { androidx.compose.foundation.layout.Column {
            if (!side) Box(Modifier.fillMaxWidth().height(24.dp).then(drag), contentAlignment = Alignment.Center) { Box(Modifier.size(32.dp, 4.dp).clip(CircleShape).background(cs.onSurfaceVariant.copy(alpha = 0.4f))) }
            Box(if (side) Modifier else drag) { detail() }
        } }
    }
}
