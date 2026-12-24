package dev.semanti.scan.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.obd.SensorDiagnosis.Level
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * 도구 화면의 공통 틀: (탭) → 표 → 바닥 기능키. 어느 도구에 들어가도 읽는 자리와 누르는 자리가 같아요.
 */

/** 도구 화면 한 장. 탭이 있으면 Tabbed 안에 넣어요. scroll=false 면 본문이 스스로 스크롤해요(긴 목록) */
@Composable
fun ToolPage(keys: List<FKey>, more: List<FKey> = emptyList(), scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(top = 8.dp), content = content)
        if (keys.isNotEmpty() || more.isNotEmpty()) FunctionKeys(keys, more)
    }
}

/** 탭이 있는 화면. 탭 줄은 제자리에 있고 내용만 고른 탭 쪽에서 밀려 들어와요. 새 내용은 늘 맨 위부터 보여요 */
@Composable
fun Tabbed(tabs: List<String>, tab: Int, onTab: (Int) -> Unit, content: @Composable (Int) -> Unit) = Column(Modifier.fillMaxSize()) {
    TabStrip(tabs, tab, onTab)
    val here = LocalScreen.current; val shift = with(LocalDensity.current) { 30.dp.roundToPx() }
    AnimatedContent(tab, Modifier.weight(1f).fillMaxWidth(), transitionSpec = { Motion.screen(targetState > initialState, shift) }, label = "tab") { t ->
        CompositionLocalProvider(LocalScreen provides ScreenRef(here.name, here.front && t == tab)) { content(t) }
    }
}

/** 화면 맨 위의 탭. 앱 바와 한 덩어리로 보이게 같은 색이고, 이름이 잘릴 만큼 좁으면 옆으로 밀어 봐요 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TabStrip(tabs: List<String>, tab: Int, onTab: (Int) -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)) {
    // 구분선은 탭 너비와 상관없이 화면 끝까지. 탭 줄은 그 위에 투명하게 올려요
    HorizontalDivider(Modifier.align(Alignment.BottomCenter)); val bar = Color.Transparent
    val each: @Composable () -> Unit = { tabs.forEachIndexed { i, t -> androidx.compose.material3.Tab(tab == i, { onTab(i) }, text = { Text(t, maxLines = 1, overflow = TextOverflow.Ellipsis) }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant) } }
    // 이름 너비(한글 14dp, 그 밖 8dp, 글씨 배율만큼 크게)에 탭 여백 32dp 를 더해 모두 들어가면 나란히
    val need = tabs.maxOf { t -> t.sumOf { c -> if (c in '가'..'힣') 14 else 8 as Int } } * LocalDensity.current.fontScale + 32
    if (maxWidth / tabs.size >= need.dp) PrimaryTabRow(tab, containerColor = bar, divider = {}, tabs = each) else PrimaryScrollableTabRow(tab, containerColor = bar, edgePadding = 0.dp, divider = {}, tabs = each)
}

/** 글과 표의 좌우 여백. 카드 안에서는 카드 여백 16dp */
val sidePad: androidx.compose.ui.unit.Dp @Composable get() = if (LocalFlush.current) 0.dp else if (LocalOnCell.current) 16.dp else EDGE

/** 안내 글 한 토막 */
@Composable
fun Note(text: String, error: Boolean = false) = Text(text, Modifier.padding(horizontal = sidePad, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)

/** 지금 하는 일·오류·결과 알림. 아래로 밀어 둔 채 기능키를 눌러도 놓치지 않게, 알림이 생기면 그 자리가 보이도록 올라가요 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun StatusLine(busy: String?, error: String? = null, message: String? = null, frac: Float? = null) {
    val here = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    LaunchedEffect(busy != null, error, message) { if (busy != null || error != null || message != null) here.bringIntoView() }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(here)) {
        Reveal(busy?.let { it to frac }) { (b, frac) -> Column(Modifier.padding(bottom = 8.dp)) {
            Text(b, Modifier.padding(horizontal = sidePad, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
            if (frac != null) Progress(frac, Modifier.padding(horizontal = sidePad)) else LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = sidePad))
        } }
        Reveal(error) { Note(it, error = true) }
        Reveal(message) { Text(it, Modifier.padding(horizontal = sidePad, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
    }
}

/** 얼마나 했는지 아는 진행 막대. 값이 띄엄띄엄 와도 막대는 이어서 움직여요 */
@Composable
fun Progress(frac: Float, modifier: Modifier = Modifier) { val f by animateFloatAsState(frac.coerceIn(0f, 1f), ProgressIndicatorDefaults.ProgressAnimationSpec, label = "progress"); LinearProgressIndicator(progress = { f }, modifier = modifier.fillMaxWidth()) }

/**
 * 표 한 줄: 이름 · 값 · 판정
 * @param long 차대번호처럼 띄어쓰기 없이 긴 값. 좁은 폰에서는 한 줄에 들어가게 값 칸을 넓히고 조금 작게, 글씨까지 키웠으면 이름 아래로 내려요. 긴 값과 짧은 값이 섞인 표는 모든 줄에 같이 줘서 값이 한 줄로 맞게 해요
 */
@Composable
fun KvRow(i: Int, name: String, value: String, level: Level? = null, note: String = "", long: Boolean = value.length > 14 && ' ' !in value, onClick: (() -> Unit)? = null) = TableRow(i, onClick = onClick) {
    val under = long && stackRows; val wide = long && narrowPane
    Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(name, style = MaterialTheme.typography.bodyLarge); if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (under) LongText(value, MaterialTheme.typography.titleSmall, if (onClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
    // 판정이 있는 줄과 없는 줄이 섞여도 값이 같은 자리에서 시작해요
    if (!under) Row(Modifier.weight(if (wide) 1.4f else 1f), verticalAlignment = Alignment.CenterVertically) {
        Text(value, Modifier.weight(1f), style = if (wide) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium, color = if (onClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
        if (level != null) LevelText(level, Modifier.padding(start = 8.dp).width(col(40)))
    } else if (level != null) LevelText(level, Modifier.width(col(40)))
}

@Composable
fun LevelText(l: Level?, modifier: Modifier = Modifier) = Text(l?.label ?: "", modifier, style = MaterialTheme.typography.labelLarge, color = when (l) {
    Level.BAD -> MaterialTheme.colorScheme.error; Level.WARN -> MaterialTheme.colorScheme.tertiary; Level.OK -> MaterialTheme.colorScheme.ok; else -> MaterialTheme.colorScheme.onSurfaceVariant })

/** 차대번호처럼 한 덩어리로 읽어야 하는 긴 글. 두 줄로 끊기지 않게 자리에 맞춰 글씨를 줄여요 */
@Composable
fun LongText(text: String, style: androidx.compose.ui.text.TextStyle, color: Color, modifier: Modifier = Modifier) = BoxWithConstraints(modifier) {
    val m = androidx.compose.ui.text.rememberTextMeasurer(); val w = constraints.maxWidth; val d = LocalDensity.current
    val fit = remember(text, style, w, d) { val need = m.measure(text, style, softWrap = false, density = d).size.width; if (need <= w) style else style.copy(fontSize = style.fontSize * (w.toFloat() / need) * 0.98f) }
    Text(text, style = fit, color = color, maxLines = 1)
}

/** 비어 있을 때 */
@Composable
fun EmptyBody(title: String, sub: String = "") = Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
}

/** 입력칸 묶음 등 표가 아닌 내용의 여백 */
@Composable
fun Block(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = if (LocalOnCell.current) 16.dp else EDGE, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)

@Composable
fun Line(content: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = content)

/** 진단기에서 무언가 읽기: 연결이 끊겨 있으면 먼저 붙여 보고, 결과나 이유를 돌려줘요 */
fun <T> CoroutineScope.readCar(block: (ElmConnection) -> T, needCar: Boolean = true, onDone: (Result<T>) -> Unit) = launch {
    val r = withContext(Dispatchers.IO) { runCatching {
        block(AppGraph.link().also { if (needCar) AppGraph.ensureCar(it) })
    } }
    onDone(r)
}

/** 열 때 지정한 탭은 새로 열었을 때 한 번만 적용해요('뒤로' 왔을 때는 보던 탭 그대로) */
@Composable
fun OpenTab(start: Int?, set: (Int) -> Unit) {
    var done by rememberSaveable(start) { mutableStateOf(false) }
    LaunchedEffect(start) { if (!done) { start?.let(set); done = true } }
}
