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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.BluetoothConnected
import androidx.compose.material.icons.outlined.BluetoothDisabled
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.vehicle.Brand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * 정비용 스캐너 화면 틀: 위 앱 바(뒤로·제목·캡처·홈) → 차량 줄 → 표 → 아래 앱 바(기능키).
 * 순서와 이름은 스캐너를 따르고, 부품은 모두 머티리얼 3 기본 부품이에요. 기능키 가운데 제일 많이 누르는 하나는 FAB 로 둬요.
 */

/** 위 앱 바와 차량 줄. 넓은 화면에서는 차량이 앱 바 안으로 들어가요 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanTopBar(title: String, system: String?, canBack: Boolean, onBack: () -> Unit, onHome: () -> Unit, onCapture: () -> Unit) {
    val wide = LocalConfiguration.current.screenWidthDp >= 840; val bar = MaterialTheme.colorScheme.surfaceContainer
    Column {
        TopAppBar(title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }, colors = TopAppBarDefaults.topAppBarColors(containerColor = bar),
            navigationIcon = { if (canBack) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") } },
            actions = {
                if (wide) VehicleInfo(system, Modifier.widthIn(max = 620.dp).padding(end = 8.dp), fill = false)
                IconButton(onClick = onCapture) { Icon(Icons.Outlined.PhotoCamera, "화면 캡처") }
                IconButton(onClick = onHome) { Icon(Icons.Outlined.Home, "첫 화면") }
            })
        if (!wide) Surface(color = bar, modifier = Modifier.fillMaxWidth()) { VehicleInfo(system, Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(start = EDGE - 8.dp, end = EDGE).height(48.dp), fill = true) }
    }
}

/** 지금 진단하는 차 / 시스템, 전압, 통신 상태. 차를 누르면 차종 선택, 통신을 누르면 연결 */
@Composable
private fun VehicleInfo(system: String?, modifier: Modifier, fill: Boolean) {
    val c by AppGraph.conn.collectAsStateWithLifecycle()
    val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    val hunt by dev.semanti.scan.SensorHunt.state.collectAsStateWithLifecycle(); val place by Ui.place.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography
    // 차 이름은 진하게, 세대·연식·엔진은 옅게
    val name = veh?.let { v -> listOf(v.brand.label.takeIf { v.brand != Brand.OTHER }, v.model) } ?: listOf(c.brand.label.takeIf { c.brand != Brand.OTHER })
    val more = veh?.let { v -> listOf(v.generation, v.year?.toString(), v.engineLabel.ifBlank { v.engine }) } ?: listOf(c.modelYear?.toString())
    val head = name.filterNot { it.isNullOrBlank() }.joinToString(" "); val tail = (more + system.takeIf { !fill }).filterNot { it.isNullOrBlank() }.joinToString("  ")
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f, fill = fill).height(48.dp).clip(MaterialTheme.shapes.small).clickable { Ui.selectVehicle.value = true }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.DirectionsCar, "차종 선택", tint = cs.onSurfaceVariant)
            Text(buildAnnotatedString {
                append(head.ifBlank { if (tail.isBlank()) "차종을 선택하세요" else "" })
                if (tail.isNotBlank()) { if (head.isNotBlank()) append("  "); withStyle(SpanStyle(color = cs.onSurfaceVariant)) { append(tail) } }
            }, Modifier.padding(start = 12.dp).weight(1f, fill = false), style = ty.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Filled.ArrowDropDown, null, tint = cs.onSurfaceVariant)
        }
        // 다른 화면에 가 있어도 도는 일: 누르면 그 화면으로
        hunt.job?.takeIf { place.tool?.startsWith("signals") != true }?.let { j -> TextButton(onClick = { Ui.openTool("signals:${j.tab}") }) { Text("${j.label} ${(hunt.frac * 100).toInt()}%", maxLines = 1) } }
        val lost = !c.connected; val demo = AppGraph.demoCar != null; val busy = c.busy != null
        if (!lost) c.voltage?.let { v -> Text("%.1fV".format(v), Modifier.padding(horizontal = 12.dp), style = ty.labelLarge, color = if (v < 11.8 || v > 16) cs.error else cs.onSurface) }
        val (bg, fg) = when { !lost && demo -> cs.tertiaryContainer to cs.onTertiaryContainer; lost && !busy -> cs.errorContainer to cs.onErrorContainer; else -> Color.Transparent to cs.onSurface }
        AssistChip(onClick = { if (lost) scope.launch { withContext(Dispatchers.IO) { AppGraph.connect(false) } } else Ui.openSettings("link") }, enabled = !busy || !lost,
            label = { Text(if (!lost) (if (demo) "데모 연결" else "통신 연결") else if (busy) "연결 중…" else "통신 끊김 · 연결", maxLines = 1) },
            leadingIcon = { Icon(if (lost) Icons.Outlined.BluetoothDisabled else if (demo) Icons.Outlined.Science else Icons.Outlined.BluetoothConnected, null, Modifier.size(AssistChipDefaults.IconSize)) },
            colors = AssistChipDefaults.assistChipColors(containerColor = bg, labelColor = fg, leadingIconContentColor = if (bg == Color.Transparent) cs.primary else fg), border = if (bg == Color.Transparent) AssistChipDefaults.assistChipBorder(true) else null)
    }
}

/** 기능키 하나. hold 는 길게 눌러야 실행(소거·강제구동 시작), main 은 그 화면에서 제일 많이 누르는 키(FAB) */
class FKey(val label: String, val icon: ImageVector? = null, val selected: Boolean = false, val enabled: Boolean = true, val hold: Boolean = false, val danger: Boolean = false, val main: Boolean = false, val onClick: () -> Unit)

/**
 * 아래 앱 바. 기능키가 왼쪽부터 놓이고, main 키는 오른쪽 끝 FAB 가 돼요. 자리가 모자라면 남는 기능은 '기능' 안에 모여요.
 * 길게 누르는 키는 늘 앞쪽에 둬서 메뉴 안으로 숨지 않게 해요.
 */
@Composable
fun FunctionKeys(keys: List<FKey>, more: List<FKey> = emptyList()) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val main = keys.firstOrNull { it.main }; val rest = keys.filter { it !== main }
    val slots = ((maxWidth - 24.dp - (if (main != null) 156.dp else 0.dp)) / 64.dp).toInt().coerceIn(2, 8)
    val needMenu = more.isNotEmpty() || rest.size > slots
    val shown = if (needMenu) rest.take(slots - 1) else rest; val hidden = rest.drop(shown.size) + more
    BottomAppBar(windowInsets = WindowInsets(0), floatingActionButton = main?.let { m -> { MainKey(m) } }, actions = {
        // 넓은 화면에서 키가 몇 개 없을 때 서로 멀리 떨어지지 않게
        Row(Modifier.widthIn(max = 112.dp * (shown.size + if (needMenu) 1 else 0))) {
            shown.forEach { k -> Key(k, Modifier.weight(1f)) }
            if (needMenu) Box(Modifier.weight(1f)) { var open by remember { mutableStateOf(false) }
                Key(FKey("기능", Icons.Outlined.Apps, selected = open) { open = true }, Modifier.fillMaxWidth())
                DropdownMenu(open, { open = false }) { hidden.forEach { k ->
                    DropdownMenuItem(text = { Text(k.label) }, enabled = k.enabled, leadingIcon = k.icon?.let { ic -> { Icon(ic, null) } }, trailingIcon = if (k.selected) ({ Icon(Icons.Filled.Check, null) }) else null, onClick = { open = false; k.onClick() })
                } }
            }
        }
    })
}

/** 그 화면의 첫 번째 할 일(이름이 있는 FAB). 지금 못 누르면 비활성 단추 색으로 자리를 지켜요 */
@Composable
private fun MainKey(k: FKey) {
    val cs = MaterialTheme.colorScheme
    val body: @Composable RowScope.() -> Unit = { k.icon?.let { Icon(it, null); Spacer(Modifier.width(12.dp)) }; Text(k.label, maxLines = 1, style = MaterialTheme.typography.labelLarge) }
    if (k.enabled) ExtendedFloatingActionButton(k.onClick, elevation = FloatingActionButtonDefaults.bottomAppBarFabElevation(), containerColor = if (k.danger) cs.error else cs.primaryContainer, contentColor = if (k.danger) cs.onError else cs.onPrimaryContainer, content = body)
    else Surface(onClick = {}, enabled = false, shape = FloatingActionButtonDefaults.extendedFabShape, color = cs.onSurface.copy(alpha = 0.12f), contentColor = cs.onSurface.copy(alpha = 0.38f)) {
        Row(Modifier.height(56.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, content = body) }
}

/** 기능키: 아이콘(고른 상태면 표시 알약) + 이름. 크기와 색은 머티리얼 3 내비게이션 바 항목과 같아요 */
@Composable
private fun Key(k: FKey, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography
    val progress = remember { Animatable(0f) }; val scope = rememberCoroutineScope(); val click by rememberUpdatedState(k.onClick)
    val fg = when { !k.enabled -> cs.onSurface.copy(alpha = 0.38f); progress.value > 0.5f -> cs.onError; k.danger -> cs.error; k.selected -> cs.onSecondaryContainer; else -> cs.onSurfaceVariant }
    val touch = if (!k.enabled) Modifier.semantics { disabled() } else if (!k.hold) Modifier.clickable(role = Role.Button) { click() } else Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown()
            val job = scope.launch { progress.animateTo(1f, tween(1200, easing = LinearEasing)); click(); progress.snapTo(0f) }
            waitForUpOrCancellation(); job.cancel(); scope.launch { progress.animateTo(0f, tween(150)) }
        }
    }
    Column(modifier.height(72.dp).clip(MaterialTheme.shapes.medium).then(touch), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(56.dp, if (k.hold) 26.dp else 32.dp).clip(CircleShape).background(if (k.selected) cs.secondaryContainer else Color.Transparent).drawBehind { drawRect(cs.error, size = Size(size.width * progress.value, size.height)) }, contentAlignment = Alignment.Center) {
            k.icon?.let { Icon(it, null, Modifier.size(24.dp), tint = fg) } }
        Text(k.label, Modifier.padding(top = if (k.hold) 0.dp else 4.dp), color = if (progress.value > 0f) cs.error else if (k.selected && k.enabled) cs.onSurface else fg, style = ty.labelMedium, maxLines = if (k.hold) 1 else 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        if (k.hold) Text("길게 누르기", color = if (progress.value > 0f) cs.error else fg, style = ty.labelSmall, maxLines = 1)
    }
}

// ─────────── 목록과 표 ───────────

/** 표 머리글 */
@Composable
fun TableHead(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    Row(modifier.fillMaxWidth().padding(horizontal = sidePad).padding(top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, content = content)

@Composable
fun HeadCell(text: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Start) =
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge, textAlign = align, maxLines = 1)

/** 표 한 줄: 아래에 구분선, 고른 줄은 secondaryContainer */
@Composable
fun TableRow(index: Int, selected: Boolean = false, minHeight: Dp = 48.dp, onClick: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(if (selected) cs.secondaryContainer else Color.Transparent).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)) {
        CompositionLocalProvider(LocalContentColor provides if (selected) cs.onSecondaryContainer else LocalContentColor.current) {
            Row(Modifier.fillMaxWidth().heightIn(min = minHeight).padding(horizontal = sidePad, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, content = content) }
        HorizontalDivider(Modifier.padding(horizontal = sidePad))
    }
}

/** 화면 안 구역 제목 */
@Composable
fun PaneTitle(text: String, trailing: @Composable RowScope.() -> Unit = {}) =
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = sidePad, end = if (LocalOnCell.current) 4.dp else EDGE - 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); trailing()
    }

/** 첫 화면·도구 모음의 카드: 위에 아이콘, 아래에 이름. main 은 첫 화면에서 제일 많이 누르는 것 */
@Composable
fun IconTile(title: String, icon: ImageVector, modifier: Modifier = Modifier, main: Boolean = false, dim: Boolean = false, note: String = "", height: Dp = 96.dp, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography
    Card(onClick, modifier.height(height).alpha(if (dim) 0.38f else 1f), colors = CardDefaults.cardColors(containerColor = if (main) cs.primaryContainer else cs.surfaceContainer, contentColor = if (main) cs.onPrimaryContainer else cs.onSurface)) {
        Column(Modifier.fillMaxSize().padding(if (height >= 112.dp) 16.dp else 12.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(icon, null, tint = if (main) cs.onPrimaryContainer else cs.primary); if (note.isNotBlank()) Text(note, Modifier.padding(start = 8.dp), style = ty.labelSmall, maxLines = 1) }
            Text(title, style = if (height >= 112.dp) ty.titleMedium else ty.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
