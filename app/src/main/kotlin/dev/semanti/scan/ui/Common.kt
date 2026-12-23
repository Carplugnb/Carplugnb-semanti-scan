package dev.semanti.scan.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

/** 상태 칩(점 + 글) */
@Composable
fun StatusChip(text: String, ok: Boolean?) {
    AssistChip(onClick = {}, label = { Text(text) }, leadingIcon = {
        Box(Modifier.size(8.dp).clip(CircleShape).background(when (ok) { true -> MaterialTheme.colorScheme.ok; false -> MaterialTheme.colorScheme.error; null -> MaterialTheme.colorScheme.outline }))
    })
}

/**
 * 길게 누르는 동안 채워지다가 다 차면 실행해요. 시간은 애니메이션이 아니라 시계로 재요.
 * 기기에서 애니메이션을 꺼 두면(접근성 › 애니메이션 삭제) 애니메이션은 곧바로 끝나서, 그걸로 재면 톡 건드리기만 해도 실행돼요.
 */
internal suspend fun fillWhileHeld(progress: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>, ms: Long = 1200, done: () -> Unit) {
    val t0 = android.os.SystemClock.uptimeMillis()
    while (true) { val f = (android.os.SystemClock.uptimeMillis() - t0) / ms.toFloat(); if (f >= 1f) break; progress.snapTo(f); androidx.compose.runtime.withFrameNanos { } }
    progress.snapTo(1f); done(); progress.snapTo(0f)
}

/** 길게 눌러야 실행되는 버튼(지우기·승인). 1.2초 동안 채워져요. */
@Composable
fun HoldButton(text: String, modifier: Modifier = Modifier, danger: Boolean = true, onConfirmed: () -> Unit) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope(); val click by rememberUpdatedState(onConfirmed)
    val base = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val on = if (danger) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary
    Surface(
        shape = RoundedCornerShape(20.dp), color = base.copy(alpha = 0.16f), contentColor = base,
        // 누르는 자리는 48dp. 화면을 읽어 주는 기능으로 쓸 때도 길게 누르기로 실행할 수 있어요
        modifier = modifier.minimumInteractiveComponentSize().heightIn(min = 40.dp).semantics { role = Role.Button; onLongClick(text) { click(); true } }.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown()
                val job = scope.launch { fillWhileHeld(progress) { click() } }
                waitForUpOrCancellation()
                job.cancel(); scope.launch { progress.animateTo(0f, tween(150)) }
            }
        },
    ) {
        Box(Modifier.drawBehind { drawRect(base, size = Size(size.width * progress.value, size.height)) }, contentAlignment = Alignment.Center) {
            Text(text, color = if (progress.value > 0.5f) on else base, fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        }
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
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(k, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(v, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
    }
}

/** 영문 대문자와 숫자만 넣는 칸(차대번호·고장코드·제어기 주소)의 자판 */
internal val CODE_KEYS = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii)
/** 숫자만 넣는 칸의 자판 */
internal val NUMBER_KEYS = KeyboardOptions(keyboardType = KeyboardType.Decimal)
/** 글을 적는 창: 창 밖을 잘못 눌러도 닫히지 않아요(뒤로 가기와 취소로는 닫혀요) */
internal val STAY = DialogProperties(dismissOnClickOutside = false)

/** 대화창. 모양은 머티리얼 3 기본 그대로이고, 태블릿을 눕힌 것처럼 낮은 창에서도 위아래 가장자리에 붙지 않게 여백만 지켜요. 이 패키지의 대화창은 모두 이걸 써요 */
@Composable
fun AlertDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, modifier: Modifier = Modifier, dismissButton: (@Composable () -> Unit)? = null, icon: (@Composable () -> Unit)? = null,
                title: (@Composable () -> Unit)? = null, text: (@Composable () -> Unit)? = null, properties: DialogProperties = DialogProperties()) =
    androidx.compose.material3.AlertDialog(onDismissRequest, confirmButton, modifier.padding(vertical = if (shortWindow) 8.dp else 32.dp), dismissButton, icon, title, text, properties = properties)

/** 다른 앱(브라우저 등)으로 열기. 열 앱이 없으면 눌러도 아무 일이 없는 것처럼 보이지 않게 알려 줘요 */
fun openOut(ctx: android.content.Context, i: android.content.Intent, no: String) { runCatching { ctx.startActivity(i) }.onFailure { Ui.snack(no) } }
fun openWeb(ctx: android.content.Context, url: String) = openOut(ctx, android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)), "웹 브라우저를 열지 못했어요")
