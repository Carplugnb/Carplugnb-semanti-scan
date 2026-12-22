package dev.semanti.scan.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.vehicle.Brand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * 정비용 스캐너 화면 틀: 위쪽 상태줄(뒤로·제목·캡처·홈) → 차량 줄 → 표 → 바닥에 붙은 기능키.
 * 색과 글꼴은 앱 테마(Material 3)를 그대로 쓰고, 배치만 스캐너 순서를 따라요.
 */

/** 위쪽 띠 색: 밝은 화면에선 브랜드색, 어두운 화면에선 짙은 회색 */
@Composable
fun barColors(): Pair<Color, Color> {
    val cs = MaterialTheme.colorScheme
    return if (cs.surface.luminance() < 0.5f) cs.surfaceContainerHighest to cs.onSurface else cs.primary to cs.onPrimary
}

@Composable
fun ScanTopBar(title: String, canBack: Boolean, onBack: () -> Unit, onHome: () -> Unit, onCapture: () -> Unit, modifier: Modifier = Modifier) {
    val (_, fg) = barColors()
    Row(modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(96.dp)) { if (canBack) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로", tint = fg) } }
        Text(title, Modifier.weight(1f), color = fg, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.width(96.dp), horizontalArrangement = Arrangement.End) {
            IconButton(onClick = onCapture) { Icon(Icons.Outlined.PhotoCamera, "화면 캡처", tint = fg) }
            IconButton(onClick = onHome) { Icon(Icons.Outlined.Home, "첫 화면", tint = fg) }
        }
    }
}

/** 차량 줄: 지금 진단하는 차 / 시스템, 통신 상태. 누르면 차종 선택 */
@Composable
fun VehicleStrip(system: String?) {
    val c by AppGraph.conn.collectAsStateWithLifecycle()
    val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    val hunt by dev.semanti.scan.SensorHunt.state.collectAsStateWithLifecycle(); val place by Ui.place.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val car = veh?.let { v -> listOf(v.brand.label.takeIf { v.brand != Brand.OTHER }, v.model, v.generation, v.year?.toString(), v.engineLabel.ifBlank { v.engine }) }
        ?: listOf(c.brand.label.takeIf { c.brand != Brand.OTHER }, c.modelYear?.toString())
    val text = car.filterNot { it.isNullOrBlank() }.joinToString(" / ")
    Surface(color = cs.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().height(40.dp).padding(start = 12.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).fillMaxHeight().clickable { Ui.selectVehicle.value = true }, verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.DirectionsCar, "차종 선택", Modifier.size(20.dp), tint = cs.primary); Spacer(Modifier.width(8.dp))
                Text((text.ifBlank { "차종을 선택하세요" }) + (system?.let { " / $it" } ?: ""), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            // 다른 화면에 가 있어도 도는 일: 누르면 그 화면으로
            hunt.job?.takeIf { place.tool?.startsWith("signals") != true }?.let { j ->
                Box(Modifier.fillMaxHeight().clickable { Ui.openTool("signals:${j.tab}") }.padding(horizontal = 6.dp), contentAlignment = Alignment.Center) { Text("${j.label} ${(hunt.frac * 100).toInt()}%", style = MaterialTheme.typography.labelLarge, color = cs.primary, maxLines = 1) }
                Spacer(Modifier.width(4.dp))
            }
            if (c.connected) {
                c.voltage?.let { v -> Text("%.1fV".format(v), style = MaterialTheme.typography.labelLarge, color = if (v < 11.8 || v > 16) cs.error else cs.onSurface); Spacer(Modifier.width(10.dp)) }
                Box(Modifier.size(9.dp).clip(CircleShape).background(cs.primary)); Spacer(Modifier.width(5.dp))
                Text(if (AppGraph.demoCar != null) "데모 연결" else "통신 연결", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            } else Row(Modifier.fillMaxHeight().clickable(enabled = c.busy == null) { scope.launch { withContext(Dispatchers.IO) { AppGraph.connect(false) } } }, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(cs.error)); Spacer(Modifier.width(5.dp))
                Text(if (c.busy != null) "연결 중…" else "통신 끊김 · 연결", style = MaterialTheme.typography.labelLarge, color = cs.error, maxLines = 1)
            }
        }
    }
}

/** 기능키 하나. hold 는 길게 눌러야 실행(소거·강제구동 시작) */
class FKey(val label: String, val icon: ImageVector? = null, val selected: Boolean = false, val enabled: Boolean = true, val hold: Boolean = false, val danger: Boolean = false, val onClick: () -> Unit)

/**
 * 바닥에 붙은 기능키 줄. 칸 너비가 모두 같고, 자리가 모자라면 남는 기능은 맨 오른쪽 '기능' 키 안에 모여요.
 * 길게 누르는 키는 늘 앞쪽에 둬서 메뉴 안으로 숨지 않게 해요.
 */
@Composable
fun FunctionKeys(keys: List<FKey>, more: List<FKey> = emptyList()) {
    val cs = MaterialTheme.colorScheme
    Column {
        HorizontalDivider(color = cs.outlineVariant)
        BoxWithConstraints(Modifier.fillMaxWidth().background(cs.surfaceContainerHigh)) {
            val slots = (maxWidth / 84.dp).toInt().coerceIn(4, 9)
            val needMenu = more.isNotEmpty() || keys.size > slots
            val shown = if (needMenu) keys.take(slots - 1) else keys
            val hidden = keys.drop(shown.size) + more
            Row(Modifier.fillMaxWidth().height(66.dp), verticalAlignment = Alignment.CenterVertically) {
                shown.forEachIndexed { i, k -> if (i > 0) VerticalDivider(Modifier.padding(vertical = 10.dp), color = cs.outlineVariant); Key(k) }
                if (needMenu) {
                    VerticalDivider(Modifier.padding(vertical = 10.dp), color = cs.outlineVariant)
                    var open by remember { mutableStateOf(false) }
                    Box(Modifier.weight(1f)) {
                        Row { Key(FKey("기능", Icons.Outlined.Apps, selected = open) { open = true }) }
                        DropdownMenu(open, { open = false }) {
                            hidden.forEach { k ->
                                DropdownMenuItem(text = { Text(k.label, fontWeight = if (k.selected) FontWeight.Bold else null, color = if (k.selected) cs.primary else Color.Unspecified) }, enabled = k.enabled,
                                    leadingIcon = k.icon?.let { ic -> { Icon(ic, null) } }, onClick = { open = false; k.onClick() })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.Key(k: FKey) {
    val cs = MaterialTheme.colorScheme
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val click by rememberUpdatedState(k.onClick)
    val base = if (k.danger) cs.error else cs.primary
    val filled = k.selected || progress.value > 0.5f
    val fg = when { filled && k.danger -> cs.onError; filled -> cs.onPrimary; k.danger -> cs.error; else -> cs.onSurface }
    val touch = if (!k.enabled) Modifier else if (!k.hold) Modifier.clickable { click() } else Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown()
            val job = scope.launch { progress.animateTo(1f, tween(1200, easing = LinearEasing)); click(); progress.snapTo(0f) }
            waitForUpOrCancellation(); job.cancel(); scope.launch { progress.animateTo(0f, tween(150)) }
        }
    }
    Column(Modifier.weight(1f).fillMaxHeight().background(if (k.selected) base else Color.Transparent)
        .drawBehind { drawRect(base, size = Size(size.width * progress.value, size.height)) }.then(touch).alpha(if (k.enabled) 1f else 0.38f).padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        k.icon?.let { Icon(it, null, Modifier.size(if (k.hold) 20.dp else 24.dp), tint = fg); Spacer(Modifier.height(if (k.hold) 0.dp else 3.dp)) }
        Text(k.label, color = fg, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        if (k.hold) Text("길게 누르기", color = fg, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp), maxLines = 1)
    }
}

// ─────────── 표 ───────────

/** 표 머리글 줄 */
@Composable
fun TableHead(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val (bg, _) = barColors()
    Row(modifier.fillMaxWidth().background(bg).height(34.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable
fun HeadCell(text: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Start) =
    Text(text, modifier, color = barColors().second, style = MaterialTheme.typography.labelLarge, textAlign = align, maxLines = 1)

/** 표 한 줄: 줄무늬 바탕, 고른 줄은 강조색 */
@Composable
fun TableRow(index: Int, selected: Boolean = false, minHeight: Dp = 44.dp, onClick: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    val bg = if (selected) cs.primaryContainer else if (index % 2 == 1) cs.surfaceContainerLow else cs.surface
    Row(Modifier.fillMaxWidth().background(bg).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).heightIn(min = minHeight).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

/** 화면 안 구역 제목 줄(위 칸·아래 칸 나눌 때) */
@Composable
fun PaneTitle(text: String, trailing: @Composable RowScope.() -> Unit = {}) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); trailing()
        }
    }
}

/** 첫 화면·도구 모음의 아이콘 칸 */
@Composable
fun IconTile(title: String, icon: ImageVector, modifier: Modifier = Modifier, big: Boolean = false, dim: Boolean = false, height: Dp = if (big) 116.dp else 92.dp, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    // 어두운 화면에선 큰 칸이 눈부시지 않게 짙은 강조색을 써요
    val dark = cs.surface.luminance() < 0.5f
    val bigBg = if (dark) cs.primaryContainer else cs.primary
    val bigFg = if (dark) cs.onPrimaryContainer else cs.onPrimary
    Surface(onClick = onClick, color = if (big) bigBg else cs.surfaceContainer, contentColor = if (big) bigFg else cs.onSurface, shape = MaterialTheme.shapes.small,
        modifier = modifier.height(height).alpha(if (dim) 0.45f else 1f)) {
        Column(Modifier.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(icon, null, Modifier.size(if (big) 44.dp else if (height > 104.dp) 36.dp else 30.dp), tint = if (big) bigFg else cs.primary)
            Spacer(Modifier.height(if (big) 8.dp else 6.dp))
            Text(title, style = if (big) MaterialTheme.typography.titleMedium else if (height > 104.dp) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 칸 수를 맞춘 격자(스크롤 안에서 쓰는 작은 목록용) */
@Composable
fun <T> TileGrid(items: List<T>, cols: Int, tile: @Composable (T, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(cols).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEach { tile(it, Modifier.weight(1f)) }; repeat(cols - row.size) { Spacer(Modifier.weight(1f)) } }
        }
    }
}
