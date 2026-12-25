package dev.semanti.scan.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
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
import dev.semanti.scan.core.heavy.Volts
import dev.semanti.scan.core.vehicle.Brand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * 정비용 스캐너 화면 틀: 위 앱 바(뒤로·제목·캡처·홈) → 차량 줄 → 표 → 아래 앱 바(기능키).
 * 순서와 이름은 스캐너를 따르고, 부품은 모두 머티리얼 3 기본 부품이에요. 기능키 가운데 제일 많이 누르는 하나는 FAB 로 둬요.
 * 세로가 짧은 창(휴대전화 가로·화면 분할)에서는 앱 바를 한 줄로 합치고 기능키를 옆 레일이나 낮은 바로 바꿔서 내용이 들어갈 자리를 지켜요.
 */

/** 위 앱 바와 차량 줄. 넓거나 세로가 짧은 창에서는 차량이 앱 바 안으로 들어가고, 적는 중이라 자리가 모자라면(typing) 차량 줄을 접어요 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanTopBar(title: String, system: String?, canBack: Boolean, typing: Boolean, onBack: () -> Unit, onHome: () -> Unit, onCapture: () -> Unit) {
    val short = shortWindow; val wide = twoPane; val bar = MaterialTheme.colorScheme.surfaceContainer
    Column { BarText(1.3f) {
        TopAppBar(title = { AnimatedContent(title, transitionSpec = { Motion.through() }, label = "title") { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } }, expandedHeight = if (short) 48.dp else TopAppBarDefaults.TopAppBarExpandedHeight, colors = TopAppBarDefaults.topAppBarColors(containerColor = bar),
            navigationIcon = { AnimatedVisibility(canBack, enter = Motion.openSide, exit = Motion.closeSide) { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") } } },
            actions = {
                if (wide) VehicleInfo(system, Modifier.widthIn(max = if (short) 400.dp else 620.dp).padding(end = 8.dp), fill = false)
                // 첫 화면에서는 갈 곳이 없으니 빼요. 캡처 단추는 늘 맨 오른쪽 같은 자리예요
                AnimatedVisibility(canBack, enter = Motion.openSide, exit = Motion.closeSide) { IconButton(onClick = onHome) { Icon(Icons.Outlined.Home, "첫 화면") } }
                IconButton(onClick = onCapture) { Icon(Icons.Outlined.PhotoCamera, "화면 캡처") }
            })
        if (!wide) Reveal(!typing) { Surface(color = bar, modifier = Modifier.fillMaxWidth()) { VehicleInfo(system, Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(start = EDGE - 8.dp, end = EDGE).height(48.dp), fill = true) } }
    } }
}

/** 지금 진단하는 차 / 시스템, 통신 상태와 전압. 차를 누르면 차종 선택, 통신을 누르면 연결 */
@Composable
private fun VehicleInfo(system: String?, modifier: Modifier, fill: Boolean) {
    val c by AppGraph.conn.collectAsStateWithLifecycle()
    val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    val hunt by dev.semanti.scan.SensorHunt.state.collectAsStateWithLifecycle(); val place by Ui.place.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography
    // 차 이름은 진하게, 세대·연식·엔진은 옅게
    val name = veh?.let { v -> listOf(v.brand.short.takeIf { v.brand != Brand.OTHER }, v.model) } ?: listOf(c.brand.short.takeIf { c.brand != Brand.OTHER })
    val more = veh?.let { v -> listOf(v.gen, v.year?.toString(), v.engineLabel.ifBlank { v.engine }) } ?: listOf(c.modelYear?.toString())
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
        val tesla = dev.semanti.scan.core.tesla.TeslaCars.isTesla(veh); val key by dev.semanti.scan.TeslaRunner.state.collectAsStateWithLifecycle()
        if (tesla && !c.connected) { TeslaChip(key, c.busy != null); return@Row }   // 블루투스로만 붙은 테슬라는 진단기가 없어도 연결된 거예요
        // 통신 칩: 이어져 있으면 전압까지 한 칸에 보여 줘서 좁은 폰에서도 차 이름이 잘리지 않아요
        val lost = !c.connected; val demo = AppGraph.demoCar != null; val busy = c.busy != null; val volt = c.voltage.takeIf { !lost }; val weak = volt != null && if (!Volts.truck) volt < 11.8 || volt > 16 else if (Volts.converted(volt)) volt < 11.0 else volt < 23.6 || volt > 30
        val (bg, fg) = when { weak || lost && !busy -> cs.errorContainer to cs.onErrorContainer; !lost && demo -> cs.tertiaryContainer to cs.onTertiaryContainer; else -> Color.Transparent to cs.onSurface }
        AssistChip(onClick = { if (lost) scope.launch { withContext(Dispatchers.IO) { AppGraph.connect(false) } } else Ui.openSettings("link") }, enabled = !busy || !lost, modifier = Modifier.padding(start = 8.dp).animateContentSize(tween(200, easing = Motion.Standard)),
            label = { Text(if (!lost) listOfNotNull(if (demo) "데모" else if (volt == null) "연결됨" else null, volt?.let { "%.1fV".format(it) }).joinToString(" ") else if (busy) "연결 중…" else "통신 끊김 · 연결", maxLines = 1) },
            leadingIcon = { Icon(if (lost) Icons.Outlined.BluetoothDisabled else if (demo) Icons.Outlined.Science else Icons.Outlined.BluetoothConnected, if (lost) null else if (demo) "데모 차량에 연결됨" else "통신 연결됨", Modifier.size(AssistChipDefaults.IconSize)) },
            colors = AssistChipDefaults.assistChipColors(containerColor = bg, labelColor = fg, leadingIconContentColor = if (bg == Color.Transparent) cs.primary else fg), border = if (bg == Color.Transparent) AssistChipDefaults.assistChipBorder(true) else null)
    }
}

/** 진단기 없이 쓰는 테슬라의 통신 칩: 누르면 테슬라 연결 화면으로 */
@Composable
private fun TeslaChip(t: dev.semanti.scan.TeslaRunner.State, busy: Boolean) { val on = t.key == dev.semanti.scan.TeslaRunner.Key.ON; val cs = MaterialTheme.colorScheme; val demo = on && AppGraph.settings.adapterType == dev.semanti.scan.AdapterType.DEMO
    AssistChip(onClick = { Ui.openTool("tesla:0") }, modifier = Modifier.padding(start = 8.dp), label = { Text(if (on) (if (demo) "데모 " else "") + (t.snap.v("soc")?.let { "%.0f%%".format(it) } ?: "연결됨") else if (busy) "연결 중…" else "테슬라 연결", maxLines = 1) },
        leadingIcon = { Icon(if (!on) Icons.Outlined.BluetoothDisabled else if (demo) Icons.Outlined.Science else Icons.Outlined.BluetoothConnected, null, Modifier.size(AssistChipDefaults.IconSize)) },
        colors = AssistChipDefaults.assistChipColors(containerColor = if (demo) cs.tertiaryContainer else Color.Transparent, labelColor = if (demo) cs.onTertiaryContainer else cs.onSurface, leadingIconContentColor = if (demo) cs.onTertiaryContainer else cs.primary), border = if (demo) null else AssistChipDefaults.assistChipBorder(true))
}

// ─────────── 기능키 ───────────

/** 기능키 하나. hold 는 길게 눌러야 실행(소거·강제구동 시작), main 은 그 화면에서 제일 많이 누르는 키(FAB) */
class FKey(val label: String, val icon: ImageVector? = null, val selected: Boolean = false, val enabled: Boolean = true, val hold: Boolean = false, val danger: Boolean = false, val main: Boolean = false, val onClick: () -> Unit) {
    fun same(o: FKey) = label == o.label && icon == o.icon && selected == o.selected && enabled == o.enabled && hold == o.hold && danger == o.danger && main == o.main
    fun calling(f: () -> Unit) = FKey(label, icon, selected, enabled, hold, danger, main, f)
}

/**
 * 화면이 정한 기능키를 모아 두는 자리. 바는 화면 밖(Root)에 하나만 있어서 화면이 넘어가도 제자리에 있고 키만 바뀌어요.
 * 화면이 값 때문에 자주 다시 그려져도 키의 모습이 그대로면 바는 다시 그리지 않고, 누를 때는 늘 최신 동작을 불러요.
 */
class KeySlot {
    class Keys(val screen: String, val keys: List<FKey>, val more: List<FKey>)
    var shown by mutableStateOf<Keys?>(null); private set
    private var live: List<FKey> = emptyList()
    fun put(screen: String, keys: List<FKey>, more: List<FKey>) {
        live = keys + more; val s = shown
        fun eq(a: List<FKey>, b: List<FKey>) = a.size == b.size && a.indices.all { a[it].same(b[it]) }
        if (s != null && s.screen == screen && eq(s.keys, keys) && eq(s.more, more)) return
        // 사라지는 화면의 키를 늦게 눌러도 새 화면의 엉뚱한 기능이 불리지 않게 화면 이름을 확인해요
        fun wrap(l: List<FKey>, from: Int) = l.mapIndexed { i, k -> k.calling { if (shown?.screen == screen) live.getOrNull(from + i)?.onClick?.invoke() } }
        shown = Keys(screen, wrap(keys, 0), wrap(more, keys.size))
    }
    fun leave(screen: String) { if (shown?.screen == screen) shown = null }
}
/** 지금 그리는 화면의 이름과, 그 화면이 앞에 나와 있는지(사라지는 중이면 false) */
class ScreenRef(val name: String, val front: Boolean)
val LocalKeySlot = staticCompositionLocalOf<KeySlot?> { null }
val LocalScreen = compositionLocalOf { ScreenRef("", true) }

/** 이 화면의 기능키. 화면 맨 아래 바에 놓이고, 자리가 모자라면 남는 기능은 '기능' 안에 모여요. 길게 누르는 키는 늘 앞쪽에 둬서 메뉴 안으로 숨지 않게 해요 */
@Composable
fun FunctionKeys(keys: List<FKey>, more: List<FKey> = emptyList()) {
    val slot = LocalKeySlot.current; val here = LocalScreen.current
    if (slot == null) KeyBar(keys, more)   // 화면을 가득 채우는 창(차종 선택)은 창 안에 바를 둬요
    else if (here.front) { SideEffect { slot.put(here.name, keys, more) }; DisposableEffect(slot, here.name) { onDispose { slot.leave(here.name) } } }
}

/** 아래 앱 바 자리. 키가 없는 화면이나 키보드가 올라온 동안에는 접혀요. hold 면 키가 정해지기 전에도 자리를 잡아 둬요(창이 열리자마자 목록이 줄어들지 않게) */
@Composable
fun KeyBarHost(slot: KeySlot, hidden: Boolean, hold: Boolean = false) = AnimatedContent(slot.shown.takeIf { !hidden }, contentKey = { it?.screen }, transitionSpec = { Motion.through() }, contentAlignment = Alignment.BottomCenter, label = "keys") { k ->
    if (k != null) KeyBar(k.keys, k.more) else Spacer(Modifier.fillMaxWidth().height(if (!hold || hidden) 0.dp else if (shortWindow) 56.dp else 80.dp))
}

/** 세로가 짧은 창(휴대전화 가로)에서는 기능키가 오른쪽 레일로 가서 내용이 보이는 높이를 지켜요 */
@Composable
fun KeyRailHost(slot: KeySlot, hold: Boolean = false) = AnimatedContent(slot.shown, contentKey = { it?.screen }, transitionSpec = { Motion.through() }, label = "keys") { k -> if (k != null) KeyRail(k.keys, k.more) else Spacer(Modifier.fillMaxHeight().width(if (hold) 88.dp else 0.dp)) }

@Composable
private fun KeyBar(keys: List<FKey>, more: List<FKey>) = BarText(1.15f) { BoxWithConstraints(Modifier.fillMaxWidth()) {
    val main = keys.firstOrNull { it.main }; val rest = keys.filter { it !== main }; val short = shortWindow
    val slots = ((maxWidth - 24.dp - (if (main != null) 156.dp else 0.dp)) / 64.dp).toInt().coerceIn(2, 8)
    val menu = more.isNotEmpty() || rest.size > slots
    val shown = if (menu) rest.take(slots - 1) else rest; val hidden = rest.drop(shown.size) + more; val up = remember { booleanArrayOf(false) }; SideEffect { up[0] = true }
    val actions: @Composable () -> Unit = {
        // 넓은 화면에서 키가 몇 개 없을 때 서로 멀리 떨어지지 않게
        Row(Modifier.widthIn(max = 112.dp * (shown.size + if (menu) 1 else 0))) { shown.forEach { k -> Key(k, Modifier.weight(1f), short, up[0]) }; if (menu) MenuKey(hidden, Modifier.weight(1f), short) }
    }
    if (short) Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { actions() }; main?.let { MainKey(it, Modifier.height(48.dp)) } }
    else BottomAppBar(windowInsets = WindowInsets(0), floatingActionButton = main?.let { m -> { MainKey(m) } }, actions = { actions() })
} }

@Composable
private fun KeyRail(keys: List<FKey>, more: List<FKey>) = BarText(1.15f) { BoxWithConstraints(Modifier.width(88.dp).fillMaxHeight()) {
    val main = keys.firstOrNull { it.main }; val rest = keys.filter { it !== main }
    val slots = ((maxHeight - 8.dp - (if (main != null) 72.dp else 0.dp)) / 56.dp).toInt().coerceIn(1, 7)
    val menu = more.isNotEmpty() || rest.size > slots
    val shown = if (menu) rest.take(slots - 1) else rest; val hidden = rest.drop(shown.size) + more; val up = remember { booleanArrayOf(false) }; SideEffect { up[0] = true }
    Column(Modifier.fillMaxSize().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        shown.forEach { k -> Key(k, Modifier.fillMaxWidth(), true, up[0]) }; if (menu) MenuKey(hidden, Modifier.fillMaxWidth(), true)
        Spacer(Modifier.weight(1f)); main?.let { MainKey(it, Modifier.size(80.dp, 64.dp), stacked = true) }
    }
} }

/** 자리가 모자라 넘친 기능 */
@Composable
private fun MenuKey(hidden: List<FKey>, modifier: Modifier, short: Boolean) = Box(modifier) { var open by remember { mutableStateOf(false) }
    Key(FKey("기능", Icons.Outlined.Apps, selected = open) { open = true }, Modifier.fillMaxWidth(), short)
    DropdownMenu(open, { open = false }) { hidden.forEach { k ->
        DropdownMenuItem(text = { Text(k.label) }, enabled = k.enabled, leadingIcon = k.icon?.let { ic -> { Icon(ic, null) } }, trailingIcon = if (k.selected) ({ Icon(Icons.Filled.Check, null) }) else null, onClick = { open = false; k.onClick() })
    } }
}

/** 그 화면의 첫 번째 할 일(이름이 있는 FAB). 지금 못 누르면 비활성 단추 색으로 자리를 지켜요 */
@Composable
private fun MainKey(k: FKey, modifier: Modifier = Modifier, stacked: Boolean = false) {
    val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography
    // 같은 자리에서 '재검색'이 '중지'로 바뀌는 순간에 두 번 누른 것이 새 단추에 걸리지 않게 잠깐 쉬어요
    val since = remember(k.label) { android.os.SystemClock.uptimeMillis() }; val click by rememberUpdatedState { if (android.os.SystemClock.uptimeMillis() - since > 350) k.onClick() }
    val bg by animateColorAsState(if (!k.enabled) cs.onSurface.copy(alpha = 0.12f).compositeOver(cs.surfaceContainer) else if (k.danger) cs.error else cs.primaryContainer, tween(200), label = "fab")
    val fg by animateColorAsState(if (!k.enabled) cs.onSurface.copy(alpha = 0.38f) else if (k.danger) cs.onError else cs.onPrimaryContainer, tween(200), label = "fabText")
    Surface(onClick = { click() }, modifier = modifier.semantics { role = Role.Button }, enabled = k.enabled, shape = FloatingActionButtonDefaults.extendedFabShape, color = bg, contentColor = fg) {
        AnimatedContent(k.label to k.icon, transitionSpec = { Motion.through() }, contentAlignment = Alignment.Center, label = "main") { (label, icon) ->
            if (stacked) Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { icon?.let { Icon(it, null) }; Text(label, Modifier.padding(top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = ty.labelMedium) }
            else Row(Modifier.heightIn(min = 48.dp).widthIn(min = 80.dp).padding(horizontal = 20.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) { icon?.let { Icon(it, null); Spacer(Modifier.width(12.dp)) }; Text(label, maxLines = 1, style = ty.labelLarge) }
        }
    }
}

/** 기능키: 아이콘(고른 상태면 표시 알약) + 이름. 크기와 색은 머티리얼 3 내비게이션 바 항목과 같아요 */
@Composable
private fun Key(k: FKey, modifier: Modifier, short: Boolean, late: Boolean = false) {
    val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography
    val progress = remember { Animatable(0f) }; val scope = rememberCoroutineScope(); val click by rememberUpdatedState(k.onClick)
    // 탭을 바꾸거나 상태가 바뀌어 키가 달라지면 그 키만 이전 이름이 사라진 뒤 새 이름이 나타나요
    var face by remember { mutableStateOf(k.label to k.icon) }; val seen = remember { Animatable(if (late) 0f else 1f) }   // late: 바가 이미 떠 있는데 나중에 생긴 키
    LaunchedEffect(k.label, k.icon) { if (face != k.label to k.icon) { seen.animateTo(0f, tween(90, easing = FastOutLinearInEasing)); face = k.label to k.icon }; seen.animateTo(1f, tween(210, easing = LinearOutSlowInEasing)) }
    val pill by animateFloatAsState(if (k.selected) 1f else 0f, tween(200, easing = Motion.Standard), label = "pill")
    val fg by animateColorAsState(when { !k.enabled -> cs.onSurface.copy(alpha = 0.38f); progress.value > 0.5f -> cs.onError; k.danger -> cs.error; k.selected -> cs.onSecondaryContainer; else -> cs.onSurfaceVariant }, tween(150), label = "key")
    val name = if (progress.value > 0f) cs.error else if (k.selected && k.enabled) cs.onSurface else fg
    val touch = if (!k.enabled) Modifier.semantics { disabled() } else if (!k.hold) Modifier.clickable(role = Role.Button) { click() } else Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown()
            val job = scope.launch { fillWhileHeld(progress) { click() } }
            waitForUpOrCancellation(); job.cancel(); scope.launch { progress.animateTo(0f, tween(150)) }
        }
    }
    Column(modifier.height(if (short) 56.dp else 72.dp).clip(MaterialTheme.shapes.medium).then(touch), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(56.dp, if (k.hold && short) 20.dp else if (k.hold || short) 26.dp else 32.dp).clip(CircleShape).drawBehind {
            if (pill > 0f) drawRoundRect(cs.secondaryContainer.copy(alpha = pill), Offset(size.width * (1 - pill) / 2, 0f), Size(size.width * pill, size.height), CornerRadius(size.height / 2))
            if (progress.value > 0f) drawRect(cs.error, size = Size(size.width * progress.value, size.height))
        }, contentAlignment = Alignment.Center) { face.second?.let { Icon(it, null, Modifier.size(if (k.hold && short) 20.dp else 24.dp).graphicsLayer { alpha = seen.value }, tint = fg) } }
        Text(face.first, Modifier.padding(top = if (k.hold || short) 0.dp else 4.dp).graphicsLayer { alpha = seen.value }, color = name, style = ty.labelMedium, maxLines = if (k.hold || short) 1 else 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        if (k.hold) Text("길게 누르기", color = name, style = ty.labelSmall, maxLines = 1)
    }
}

// ─────────── 목록과 표 ───────────

/** 표 머리글 */
@Composable
fun TableHead(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    Row(modifier.fillMaxWidth().padding(horizontal = sidePad).padding(top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, content = content)

@Composable
fun HeadCell(text: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Start) =
    Text(text, if (align == TextAlign.Start) modifier.padding(end = 4.dp) else modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge, textAlign = align, maxLines = 2, overflow = TextOverflow.Ellipsis)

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
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis); trailing()
    }

/** 첫 화면·도구 모음의 카드: 위에 아이콘, 아래에 이름. main 은 첫 화면에서 제일 많이 누르는 것 */
@Composable
fun IconTile(title: String, icon: ImageVector, modifier: Modifier = Modifier, main: Boolean = false, dim: Boolean = false, note: String = "", height: Dp = 96.dp, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography
    Card(onClick, modifier.fillMaxHeight().heightIn(min = height).alpha(if (dim) 0.38f else 1f), colors = CardDefaults.cardColors(containerColor = if (main) cs.primaryContainer else cs.surfaceContainer, contentColor = if (main) cs.onPrimaryContainer else cs.onSurface)) {
        Column(Modifier.fillMaxSize().padding(if (height >= 112.dp) 16.dp else 12.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(icon, null, tint = if (main) cs.onPrimaryContainer else cs.primary); if (note.isNotBlank()) Text(note, Modifier.padding(start = 8.dp), style = ty.labelSmall, maxLines = 2) }
            // 두 배로 키운 글씨도 낱말이 끊기지 않는 크기까지만 커져요
            BarText(1.7f) { Text(title, Modifier.padding(top = 4.dp), style = if (height >= 112.dp) ty.titleMedium else ty.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** 칸 수를 맞춘 격자(스크롤 안에서 쓰는 작은 목록용) */
@Composable
fun <T> TileGrid(items: List<T>, cols: Int, tile: @Composable (T, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(cols).forEach { row ->
            // 이름이 길어 한 칸이 커지면 같은 줄이 함께 커져요
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEach { tile(it, Modifier.weight(1f)) }; repeat(cols - row.size) { Spacer(Modifier.weight(1f)) } }
        }
    }
}
