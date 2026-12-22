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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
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
 * 정비용 스캐너 화면 틀: 제목 줄(뒤로·제목·캡처·홈) → 차량 줄 → 표 → 바닥 기능키.
 * 순서와 이름은 스캐너를 따르고, 모습은 Theme.kt 의 규칙(옅은 바탕 + 흰 판 + 강조색은 누르는 것에만)을 따라요.
 */

/** 화면 가장자리에서 칸까지 */
val EDGE = 12.dp

@Composable
fun ScanTopBar(title: String, canBack: Boolean, onBack: () -> Unit, onHome: () -> Unit, onCapture: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().height(56.dp).padding(start = if (canBack) 4.dp else 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (canBack) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "뒤로") }
        Text(title, Modifier.weight(1f).padding(start = if (canBack) 4.dp else 0.dp), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        IconButton(onClick = onCapture) { Icon(Icons.Outlined.PhotoCamera, "화면 캡처", tint = cs.onSurfaceVariant) }
        IconButton(onClick = onHome) { Icon(Icons.Outlined.Home, "첫 화면", tint = cs.onSurfaceVariant) }
    }
}

/** 차량 줄: 지금 진단하는 차 / 시스템, 통신 상태. 누르면 차종 선택 */
@Composable
fun VehicleStrip(system: String?) {
    val c by AppGraph.conn.collectAsStateWithLifecycle()
    val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    val hunt by dev.semanti.scan.SensorHunt.state.collectAsStateWithLifecycle(); val place by Ui.place.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography
    // 차 이름은 진하게, 세대·연식·엔진은 옅게
    val name = veh?.let { v -> listOf(v.brand.label.takeIf { v.brand != Brand.OTHER }, v.model) } ?: listOf(c.brand.label.takeIf { c.brand != Brand.OTHER })
    val more = veh?.let { v -> listOf(v.generation, v.year?.toString(), v.engineLabel.ifBlank { v.engine }) } ?: listOf(c.modelYear?.toString())
    val head = name.filterNot { it.isNullOrBlank() }.joinToString(" "); val tail = (more + system).filterNot { it.isNullOrBlank() }.joinToString("  ")
    Surface(color = cs.cell, shape = CircleShape, modifier = Modifier.padding(horizontal = EDGE).padding(bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth().height(46.dp).padding(start = 6.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).clickable { Ui.selectVehicle.value = true }, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(CircleShape).background(cs.primaryContainer), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.DirectionsCar, "차종 선택", Modifier.size(20.dp), tint = cs.onPrimaryContainer) }
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(head.ifBlank { if (tail.isBlank()) "차종을 선택하세요" else "" }) }
                    if (tail.isNotBlank()) { if (head.isNotBlank()) append("  "); withStyle(SpanStyle(color = cs.onSurfaceVariant)) { append(tail) } }
                }, Modifier.padding(horizontal = 10.dp), style = ty.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // 다른 화면에 가 있어도 도는 일: 누르면 그 화면으로
            hunt.job?.takeIf { place.tool?.startsWith("signals") != true }?.let { j ->
                Box(Modifier.fillMaxHeight().clip(CircleShape).clickable { Ui.openTool("signals:${j.tab}") }.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) { Text("${j.label} ${(hunt.frac * 100).toInt()}%", style = ty.labelLarge, color = cs.primary, maxLines = 1) }
            }
            val lost = !c.connected; val demo = AppGraph.demoCar != null
            if (!lost) c.voltage?.let { v -> Text("%.1fV".format(v), Modifier.padding(horizontal = 8.dp), style = ty.labelLarge, color = if (v < 11.8 || v > 16) cs.error else cs.onSurface) }
            Row(Modifier.height(34.dp).clip(CircleShape).background(if (!lost) (if (demo) cs.tertiaryContainer else cs.okContainer) else if (c.busy != null) cs.secondaryContainer else cs.errorContainer)
                .then(if (lost && c.busy == null) Modifier.clickable { scope.launch { withContext(Dispatchers.IO) { AppGraph.connect(false) } } } else Modifier).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (!lost) (if (demo) "데모 연결" else "통신 연결") else if (c.busy != null) "연결 중…" else "통신 끊김 · 연결", style = ty.labelMedium, maxLines = 1,
                    color = if (!lost) (if (demo) cs.onTertiaryContainer else cs.ok) else if (c.busy != null) cs.onSurfaceVariant else cs.onErrorContainer)
            }
        }
    }
}

/** 기능키 하나. hold 는 길게 눌러야 실행(소거·강제구동 시작), main 은 그 화면에서 제일 많이 누르는 키 */
class FKey(val label: String, val icon: ImageVector? = null, val selected: Boolean = false, val enabled: Boolean = true, val hold: Boolean = false, val danger: Boolean = false, val main: Boolean = false, val onClick: () -> Unit)

/**
 * 바닥에 붙은 기능키 줄. 칸 너비가 모두 같고, 자리가 모자라면 남는 기능은 맨 오른쪽 '기능' 키 안에 모여요.
 * 길게 누르는 키는 늘 앞쪽에 둬서 메뉴 안으로 숨지 않게 해요.
 */
@Composable
fun FunctionKeys(keys: List<FKey>, more: List<FKey> = emptyList()) {
    val cs = MaterialTheme.colorScheme
    Surface(color = cs.cell, shape = RoundedCornerShape(26.dp), modifier = Modifier.padding(start = EDGE, end = EDGE, top = 8.dp, bottom = 8.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val slots = (maxWidth / 80.dp).toInt().coerceIn(4, 9)
            val needMenu = more.isNotEmpty() || keys.size > slots
            val shown = if (needMenu) keys.take(slots - 1) else keys
            val hidden = keys.drop(shown.size) + more
            Row(Modifier.fillMaxWidth().height(70.dp).padding(5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                shown.forEach { k -> Key(k) }
                if (needMenu) {
                    var open by remember { mutableStateOf(false) }
                    Box(Modifier.weight(1f)) {
                        Row { Key(FKey("기능", Icons.Rounded.Apps, selected = open) { open = true }) }
                        Menu(open, { open = false }) {
                            hidden.forEach { k ->
                                DropdownMenuItem(text = { Text(k.label, style = MaterialTheme.typography.bodyLarge, fontWeight = if (k.selected) FontWeight.Bold else null, color = if (k.selected) cs.primary else Color.Unspecified) }, enabled = k.enabled,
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
    val filled = (k.main && k.enabled) || progress.value > 0.5f
    val fg = when { filled && k.danger -> cs.onError; filled -> cs.onPrimary; k.danger -> cs.error; k.selected -> cs.onPrimaryContainer; else -> cs.onSurface }
    val touch = if (!k.enabled) Modifier else if (!k.hold) Modifier.clickable { click() } else Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown()
            val job = scope.launch { progress.animateTo(1f, tween(1200, easing = LinearEasing)); click(); progress.snapTo(0f) }
            waitForUpOrCancellation(); job.cancel(); scope.launch { progress.animateTo(0f, tween(150)) }
        }
    }
    Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(21.dp)).background(if (k.main && k.enabled) base else if (k.selected) cs.primaryContainer else Color.Transparent)
        .drawBehind { drawRect(base, size = Size(size.width * progress.value, size.height)) }.then(touch).alpha(if (k.enabled) 1f else 0.36f).padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        k.icon?.let { Icon(it, null, Modifier.size(if (k.hold) 20.dp else 24.dp), tint = fg); Spacer(Modifier.height(if (k.hold) 0.dp else 3.dp)) }
        Text(k.label, color = fg, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        if (k.hold) Text("길게 누르기", color = fg, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp), maxLines = 1)
    }
}

// ─────────── 표 ───────────

/** 표 머리글: 띠 없이 작은 회색 글 */
@Composable
fun TableHead(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    Row(modifier.fillMaxWidth().padding(horizontal = if (LocalOnCell.current) 12.dp else EDGE + 14.dp).padding(top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, content = content)

@Composable
fun HeadCell(text: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Start) =
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, textAlign = align, maxLines = 1)

/** 표 한 줄: 저마다 떨어진 흰 칸(흰 판 위에서는 회색 칸), 고른 줄은 강조색 */
@Composable
fun TableRow(index: Int, selected: Boolean = false, minHeight: Dp = 46.dp, onClick: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = if (LocalOnCell.current) 0.dp else EDGE).padding(top = if (index == 0) 0.dp else 2.dp).clip(if (selected) MaterialTheme.shapes.medium else ROW)
        .background(if (selected) cs.primaryContainer else rowColor).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).heightIn(min = minHeight).padding(horizontal = if (LocalOnCell.current) 12.dp else 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}
private val ROW = RoundedCornerShape(9.dp)

/** 화면 안 구역 제목 */
@Composable
fun PaneTitle(text: String, trailing: @Composable RowScope.() -> Unit = {}) =
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = if (LocalOnCell.current) 16.dp else EDGE + 14.dp, end = if (LocalOnCell.current) 4.dp else EDGE), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); trailing()
    }

/** 첫 화면·도구 모음의 칸: 왼쪽 위 아이콘, 왼쪽 아래 이름. big 은 첫 화면 큰 칸, soft 면 옅은 강조색 */
@Composable
fun IconTile(title: String, icon: ImageVector, modifier: Modifier = Modifier, big: Boolean = false, soft: Boolean = false, dim: Boolean = false, note: String = "", height: Dp = if (big) 116.dp else 92.dp, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography
    Surface(onClick = onClick, color = if (big && !soft) cs.primary else cs.cell, contentColor = if (big && !soft) cs.onPrimary else cs.onSurface, shape = if (big) MaterialTheme.shapes.extraLarge else MaterialTheme.shapes.large,
        modifier = modifier.height(height).alpha(if (dim) 0.45f else 1f)) {
        // 칸이 크면 아이콘과 글도 같이 커져요
        val roomy = height > (if (big) 170.dp else 124.dp)
        Column(Modifier.padding(if (big) 16.dp else 12.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (big && !soft) Icon(icon, null, Modifier.size(if (roomy) 44.dp else 34.dp)) else IconBox(icon, if (big) (if (roomy) 52 else 40) else if (roomy) 46 else 36)
                if (note.isNotBlank()) Text(note, Modifier.padding(start = 6.dp), style = ty.labelSmall, maxLines = 1)
            }
            WordText(title, if (big) (if (roomy) ty.titleLarge else ty.titleMedium) else if (roomy) ty.titleSmall else ty.labelLarge)
        }
    }
}

/** 짧은 이름. 줄을 바꿔야 하면 낱말 사이에서만 바꿔요("고장코드 / 검색"). 안드로이드 12 까지는 한글을 아무 데서나 끊어서, 글자 사이에 안 보이는 이음표(U+2060)를 넣어요 */
@Composable
private fun WordText(s: String, style: TextStyle) = Text(remember(s) { s.split(' ').joinToString(" ") { it.toList().joinToString("\u2060") } }, Modifier.clearAndSetSemantics { text = AnnotatedString(s) }, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)

/** 칸 수를 맞춘 격자(스크롤 안에서 쓰는 작은 목록용) */
@Composable
fun <T> TileGrid(items: List<T>, cols: Int, tile: @Composable (T, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(cols).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEach { tile(it, Modifier.weight(1f)) }; repeat(cols - row.size) { Spacer(Modifier.weight(1f)) } }
        }
    }
}
