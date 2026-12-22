package dev.semanti.scan.ui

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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

/** 도구 화면 한 장. scroll=false 면 본문이 스스로 스크롤해요(긴 목록) */
@Composable
fun ToolPage(keys: List<FKey>, more: List<FKey> = emptyList(), tabs: List<String> = emptyList(), tab: Int = 0, onTab: (Int) -> Unit = {}, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        if (tabs.isNotEmpty()) TabStrip(tabs, tab, onTab)
        Column(Modifier.weight(1f).fillMaxWidth().then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(top = 8.dp), content = content)
        if (keys.isNotEmpty() || more.isNotEmpty()) FunctionKeys(keys, more)
    }
}

/** 화면 맨 위의 탭. 앱 바와 한 덩어리로 보이게 같은 색이고, 이름이 잘릴 만큼 좁으면 옆으로 밀어 봐요 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TabStrip(tabs: List<String>, tab: Int, onTab: (Int) -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)) {
    val bar = MaterialTheme.colorScheme.surfaceContainer
    val each: @Composable () -> Unit = { tabs.forEachIndexed { i, t -> androidx.compose.material3.Tab(tab == i, { onTab(i) }, text = { Text(t, maxLines = 1, overflow = TextOverflow.Ellipsis) }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant) } }
    // 이름 너비(한글 14dp, 그 밖 8dp)에 탭 여백 32dp 를 더해 모두 들어가면 나란히
    val need = tabs.maxOf { t -> t.sumOf { c -> if (c in '가'..'힣') 14 else 8 as Int } } + 32
    if (maxWidth / tabs.size >= need.dp) PrimaryTabRow(tab, containerColor = bar, tabs = each) else PrimaryScrollableTabRow(tab, containerColor = bar, edgePadding = 0.dp, tabs = each)
}

/** 글과 표의 좌우 여백. 카드 안에서는 카드 여백 16dp */
val sidePad: androidx.compose.ui.unit.Dp @Composable get() = if (LocalOnCell.current) 16.dp else EDGE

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
        if (busy != null) {
            Text(busy, Modifier.padding(horizontal = sidePad, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
            if (frac != null) LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth().padding(horizontal = sidePad)) else LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = sidePad))
        }
        error?.let { Note(it, error = true) }
        message?.let { Text(it, Modifier.padding(horizontal = sidePad, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
    }
}

/** 표 한 줄: 이름 · 값 · 판정 */
@Composable
fun KvRow(i: Int, name: String, value: String, level: Level? = null, note: String = "", onClick: (() -> Unit)? = null) = TableRow(i, onClick = onClick) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(name, style = MaterialTheme.typography.bodyLarge); if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    // 차대번호처럼 띄어쓰기 없이 긴 값은 한 줄에 들어가게 조금 작게
    Text(value, Modifier.weight(1f), style = if (value.length > 14 && ' ' !in value) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
        color = if (onClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    if (level != null) LevelText(level, Modifier.width(48.dp))
}

@Composable
fun LevelText(l: Level?, modifier: Modifier = Modifier) = Text(l?.label ?: "", modifier, style = MaterialTheme.typography.labelLarge, color = when (l) {
    Level.BAD -> MaterialTheme.colorScheme.error; Level.WARN -> MaterialTheme.colorScheme.tertiary; Level.OK -> MaterialTheme.colorScheme.ok; else -> MaterialTheme.colorScheme.onSurfaceVariant })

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
fun <T> CoroutineScope.readCar(block: (ElmConnection) -> T, onDone: (Result<T>) -> Unit) = launch {
    val r = withContext(Dispatchers.IO) { runCatching {
        if (AppGraph.elm == null) AppGraph.connect(false)
        block(AppGraph.elm ?: error(AppGraph.conn.value.error ?: "진단기가 연결되지 않았어요"))
    } }
    onDone(r)
}

/** 열 때 지정한 탭은 새로 열었을 때 한 번만 적용해요('뒤로' 왔을 때는 보던 탭 그대로) */
@Composable
fun OpenTab(start: Int?, set: (Int) -> Unit) {
    var done by rememberSaveable(start) { mutableStateOf(false) }
    LaunchedEffect(start) { if (!done) { start?.let(set); done = true } }
}
