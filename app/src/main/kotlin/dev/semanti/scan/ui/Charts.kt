package dev.semanti.scan.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/** 그래프에 그릴 한 항목: (시간 ms, 값) 목록 */
class ChartSeries(val key: String, val name: String, val unit: String, val color: Color, val points: List<Pair<Long, Double>>)

/** 여러 항목을 구분하기 쉬운 색. 항목 이름도 이 색이라 바탕과 4.5:1 넘게 차이 나는 톤만 써요 */
private val ON_LIGHT = listOf(0xFFD81B60, 0xFF1565C0, 0xFF2E7D32, 0xFFC8400F, 0xFF8E24AA, 0xFF00796B, 0xFF8F6300, 0xFF455A64).map { Color(it) }
private val ON_DARK = listOf(0xFFF06292, 0xFF64B5F6, 0xFF81C784, 0xFFFF8A65, 0xFFCE93D8, 0xFF4DB6AC, 0xFFFFCA28, 0xFFB0BEC5).map { Color(it) }
val SeriesColors: List<Color> @Composable @ReadOnlyComposable get() = if (MaterialTheme.colorScheme.isDark) ON_DARK else ON_LIGHT

/** 시간순 목록에서 t 이하 마지막 칸 번호(이분 탐색). 매 화면마다 전체를 훑지 않게 해요 */
fun idxAtOrBefore(points: List<Pair<Long, Double>>, t: Long): Int {
    var lo = 0; var hi = points.size - 1; var ans = -1
    while (lo <= hi) { val mid = (lo + hi) ushr 1; if (points[mid].first <= t) { ans = mid; lo = mid + 1 } else hi = mid - 1 }
    return ans
}
fun valueAt(points: List<Pair<Long, Double>>, t: Long): Double? = idxAtOrBefore(points, t).let { i -> if (i >= 0) points[i].second else points.firstOrNull()?.second }
/** [from, to] 구간을 복사 없이 잘라 보기 */
fun slice(points: List<Pair<Long, Double>>, from: Long, to: Long): List<Pair<Long, Double>> {
    val end = idxAtOrBefore(points, to); if (end < 0) return emptyList()
    val start = idxAtOrBefore(points, from - 1) + 1
    return if (start > end) emptyList() else points.subList(start, end + 1)
}

/**
 * 센서 그래프: 같은 시간축에 여러 항목.
 * normalized=true 면 항목마다 자기 최소~최대로 맞춰 겹쳐 그려요(단위가 달라도 모양 비교).
 * 손가락으로 누르거나 끌면 커서가 생기고, 그 시점 값을 onCursor 로 알려요.
 */
@Composable
fun MultiChart(
    series: List<ChartSeries>, endT: Long, windowMs: Long, modifier: Modifier = Modifier,
    normalized: Boolean = true, markers: List<Long> = emptyList(), cursorT: Long? = null, onCursor: (Long?) -> Unit = {},
    cursorB: Long? = null, limits: Pair<Double?, Double?>? = null,
) {
    val limitColor = MaterialTheme.colorScheme.error
    val grid = MaterialTheme.colorScheme.outlineVariant
    val cursorColor = MaterialTheme.colorScheme.onSurface
    val markerColor = MaterialTheme.colorScheme.tertiary
    val startT = endT - windowMs
    val st by rememberUpdatedState(startT)
    val win by rememberUpdatedState(windowMs)
    val cb by rememberUpdatedState(onCursor)
    Canvas(modifier
        .pointerInput(Unit) { detectTapGestures { o -> cb(st + (o.x / size.width * win).toLong()) } }
        .pointerInput(Unit) { detectDragGestures { change, _ -> cb(st + (change.position.x / size.width * win).toLong().coerceIn(0, win)) } }
    ) {
        // 격자
        for (i in 1..3) drawLine(grid, Offset(0f, size.height * i / 4), Offset(size.width, size.height * i / 4), 1f)
        for (i in 1..5) drawLine(grid, Offset(size.width * i / 6, 0f), Offset(size.width * i / 6, size.height), 1f)
        val visible = series.map { s -> s to slice(s.points, startT - 2000, endT) }
        val all = visible.flatMap { it.second.map { p -> p.second } }
        var gMin = all.minOrNull() ?: 0.0; var gMax = all.maxOrNull() ?: 1.0
        if (limits != null && !normalized) { limits.first?.let { gMin = minOf(gMin, it) }; limits.second?.let { gMax = maxOf(gMax, it) } }
        visible.forEach { (s, pts) ->
            if (pts.size < 2) return@forEach
            val mn = if (normalized) pts.minOf { it.second } else gMin
            val mx = if (normalized) pts.maxOf { it.second } else gMax
            val span = (mx - mn).takeIf { it > 1e-9 } ?: 1.0
            val path = Path()
            pts.forEachIndexed { i, (t, v) ->
                val x = ((t - startT).toFloat() / windowMs) * size.width
                val y = size.height * (0.05f + 0.9f * (1 - ((v - mn) / span).toFloat()))
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, s.color, style = Stroke(width = 2.dp.toPx()))
        }
        markers.filter { it in startT..endT }.forEach { m ->
            val x = ((m - startT).toFloat() / windowMs) * size.width
            drawLine(markerColor, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)))
        }
        cursorT?.takeIf { it in startT..endT }?.let { c ->
            val x = ((c - startT).toFloat() / windowMs) * size.width
            drawLine(cursorColor, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
        }
        cursorB?.takeIf { it in startT..endT }?.let { c ->
            val x = ((c - startT).toFloat() / windowMs) * size.width
            drawLine(markerColor, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        }
        // 위글 테스트 기준선(한 항목 그래프일 때)
        if (limits != null && !normalized && all.isNotEmpty()) {
            val lo = gMin; val hi = gMax; val span = (hi - lo).takeIf { it > 1e-9 } ?: 1.0
            listOfNotNull(limits.first, limits.second).forEach { lv ->
                val y = size.height * (0.05f + 0.9f * (1 - ((lv - lo) / span).toFloat()))
                drawLine(limitColor, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f)))
            }
        }
    }
}
