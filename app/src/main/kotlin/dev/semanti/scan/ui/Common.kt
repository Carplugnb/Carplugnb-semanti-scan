package dev.semanti.scan.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** 상태 칩(점 + 글) */
@Composable
fun StatusChip(text: String, ok: Boolean?) {
    AssistChip(onClick = {}, label = { Text(text) }, leadingIcon = {
        Box(Modifier.size(8.dp).clip(CircleShape).background(when (ok) { true -> Color(0xFF1E8E3E); false -> MaterialTheme.colorScheme.error; null -> MaterialTheme.colorScheme.outline }))
    })
}

/** 길게 눌러야 실행되는 버튼(지우기·승인). 1.2초 동안 채워져요. */
@Composable
fun HoldButton(text: String, modifier: Modifier = Modifier, danger: Boolean = true, onConfirmed: () -> Unit) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val base = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val on = if (danger) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary
    Surface(
        shape = RoundedCornerShape(20.dp), color = base.copy(alpha = 0.16f), contentColor = base,
        modifier = modifier.height(40.dp).pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown()
                val job = scope.launch {
                    progress.animateTo(1f, tween(1200, easing = LinearEasing))
                    onConfirmed(); progress.snapTo(0f)
                }
                waitForUpOrCancellation()
                job.cancel(); scope.launch { progress.animateTo(0f, tween(150)) }
            }
        },
    ) {
        Box(Modifier.fillMaxHeight().drawBehind { drawRect(base, size = Size(size.width * progress.value, size.height)) }, contentAlignment = Alignment.Center) {
            Text(text, color = if (progress.value > 0.5f) on else base, fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 20.dp))
        }
    }
}

/**
 * 화면 아래에 두는 기능 버튼 줄(스캐너의 하단 기능 버튼). 아이콘만 있는 작은 버튼 대신 글자가 있는 큰 버튼이라
 * 손에 익은 자리에서 바로 누를 수 있어요. 버튼이 많으면 옆으로 밀어서 봐요.
 */
@Composable
fun FunctionBar(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.large, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

/** 기능 버튼 하나. selected 면 켜져 있는 상태(고정출력·기록 중 등)를 색으로 보여 줘요 */
@Composable
fun FunctionButton(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, selected: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    androidx.compose.material3.FilledTonalButton(onClick = onClick, enabled = enabled, modifier = Modifier.height(48.dp),
        colors = if (selected) androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(containerColor = cs.primary, contentColor = cs.onPrimary)
                 else androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp)) {
        if (icon != null) { androidx.compose.material3.Icon(icon, null, Modifier.size(20.dp)); androidx.compose.foundation.layout.Spacer(Modifier.size(6.dp)) }
        Text(text, maxLines = 1)
    }
}

/** 작은 꺾은선 */
@Composable
fun Sparkline(values: List<Double>, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val mn = values.min(); val mx = values.max(); val span = (mx - mn).takeIf { it > 1e-9 } ?: 1.0
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = size.width * i / (values.size - 1); val y = size.height * (1 - ((v - mn) / span).toFloat())
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(width = 2.dp.toPx()))
    }
}

/** 스펙트럼 막대(NVH) */
@Composable
fun SpectrumBars(peaks: List<Pair<Double, Double>>, modifier: Modifier = Modifier, maxHz: Double = 4000.0) {
    val c = MaterialTheme.colorScheme.primary; val axis = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier) {
        drawLine(axis, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        val mx = peaks.maxOfOrNull { it.second } ?: return@Canvas
        val mn = (peaks.minOfOrNull { it.second } ?: mx) - 10
        peaks.forEach { (hz, db) ->
            val x = (kotlin.math.log10(hz.coerceAtLeast(10.0) / 10) / kotlin.math.log10(maxHz / 10)).toFloat() * size.width
            val h = ((db - mn) / (mx - mn).coerceAtLeast(1.0)).toFloat() * size.height
            drawLine(c, Offset(x, size.height), Offset(x, size.height - h), 4.dp.toPx())
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = modifier.padding(vertical = 8.dp))

@Composable
fun KeyValueRow(k: String, v: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(k, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(v, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
    }
}
