package dev.semanti.scan.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.DiagRunner
import dev.semanti.scan.core.diag.Craft
import dev.semanti.scan.core.diag.CraftNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 정비 수첩: 기능장 시험 범위를 현장에서 보는 순서로 쓴 글을 찾아보는 칸(정비지침서 화면의 셋째 탭).
 * 같은 글을 앱 안 AI 도 읽고 답해요. 인터넷이 없어도 돼요.
 */
@Composable
internal fun NotesTab() {
    val craft by produceState<Craft?>(null) { value = withContext(Dispatchers.Default) { Craft.default } }
    var q by rememberSaveable { mutableStateOf("") }
    var area by rememberSaveable { mutableStateOf("") }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val c = craft
    val list = remember(c, q, area) {
        when { c == null -> emptyList(); q.trim().length >= 2 -> c.search(q, 30).filter { it.score >= 2.0 }.map { it.note }.filter { area.isEmpty() || it.area == area }; area.isEmpty() -> c.notes; else -> c.notes.filter { it.area == area } }
    }
    val note = c?.find(open ?: "")
    val shot by Ui.shotOpt.collectAsStateWithLifecycle()
    LaunchedEffect(shot) { if (shot == "note") open = "브레이크 저더(제동 떨림)" }   // 화면 촬영용
    val wide = twoPane; val short = shortWindow; val shift = with(LocalDensity.current) { 30.dp.roundToPx() }
    // 찾는 말이나 분야를 바꾸면 맨 위부터. 한 장을 읽고 돌아오면 보던 자리 그대로
    val ls = key(q, area) { rememberLazyListState() }; SettleTop({ ls.firstVisibleItemIndex }) { ls.scrollToItem(0) }
    InnerBack(!wide && note != null) { open = null }
    val find: @Composable () -> Unit = {
        OutlinedTextField(q, { q = it }, label = { Text("증상·부품·시험 이름") }, placeholder = { Text("공회전에서만 연료 보정이 높아", maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true,
            trailingIcon = { if (q.isNotEmpty()) IconButton(onClick = { q = "" }) { Icon(Icons.Outlined.Close, "지우기") } },
            modifier = Modifier.fillMaxWidth().padding(horizontal = EDGE).padding(bottom = 4.dp), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = EDGE), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PickChip(area.isEmpty(), { area = "" }, { Text("전체") })
            c?.areas?.forEach { a -> PickChip(area == a, { area = if (area == a) "" else a }, { Text(a) }) }
        }
    }
    ToolPage(scroll = false, keys = listOfNotNull(
        FKey("AI 에게 묻기", Icons.Outlined.SmartToy, enabled = q.isNotBlank() || note != null) { val ask = note?.let { "${it.title} 어떻게 봐?" } ?: q.trim(); Ui.openAi(); DiagRunner.ask(ask) },
        if (!wide && note != null) FKey("목록", Icons.AutoMirrored.Outlined.List) { open = null } else null,
    )) {
        if (c == null) { StatusLine("수첩 여는 중"); return@ToolPage }
        if (wide) {
            if (!short) find()
            Row(Modifier.weight(1f).fillMaxWidth()) {
                NoteList(list, open, q, ls, find.takeIf { short }, Modifier.weight(0.42f).fillMaxHeight()) { open = it; focus.clearFocus() }
                Panel(Modifier.weight(0.58f).fillMaxHeight().padding(end = EDGE, top = if (short) 0.dp else 16.dp, bottom = if (short) 8.dp else 16.dp)) {
                    AnimatedContent(note, contentKey = { it?.title }, transitionSpec = { Motion.through() }, label = "note") { n -> if (n != null) NotePane(n) else EmptyBody("왼쪽에서 고르세요", "무엇부터 보는지, 헛교환하기 쉬운 것, 판정 숫자가 적혀 있어요. 숫자는 두루 맞는 어림값이라 정비지침서 값이 있으면 그쪽이 먼저예요") }
                }
            }
        } else AnimatedContent(note, Modifier.weight(1f).fillMaxWidth(), contentKey = { it?.title }, transitionSpec = { Motion.screen(targetState != null, shift) }, label = "note") { n ->
            if (n != null) NotePane(n) else Column { if (!short) find(); NoteList(list, open, q, ls, find.takeIf { short }, Modifier.weight(1f).fillMaxWidth()) { open = it; focus.clearFocus() } }
        }
    }
}

@Composable
private fun NoteList(list: List<CraftNote>, open: String?, q: String, state: LazyListState, head: (@Composable () -> Unit)?, modifier: Modifier, onPick: (String) -> Unit) = LazyColumn(modifier, state) {
    // 세로가 짧은 창에서는 찾는 칸도 목록과 같이 밀려 올라가요
    if (head != null) item(key = "find") { Column { head() } }
    item(key = "head") { TableHead { HeadCell("정비 수첩 ${list.size}", Modifier.weight(1f)) } }
    if (list.isEmpty()) item(key = "none") { EmptyBody("'${q.trim()}' 와 맞는 글이 없어요", "부품이나 증상 이름으로 짧게 적어 보세요") }
    itemsIndexed(list, key = { _, n -> n.title }) { i, n -> TableRow(i, selected = n.title == open, minHeight = 48.dp, onClick = { onPick(n.title) }) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) { Text(term(n.title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium); Text(term(n.key), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    } }
}

@Composable
private fun NotePane(n: CraftNote) = key(n.title) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = sidePad, vertical = 16.dp)) {
        Text(term(n.title), style = MaterialTheme.typography.headlineSmall); Text(n.area, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        NoteBody(n)
    }
}

/** 수첩 한 장의 본문. 문장마다 줄을 나눠서 차 옆에 두고 읽기 쉽게 해요 */
@Composable
internal fun NoteBody(n: CraftNote) {
    val cs = MaterialTheme.colorScheme
    Text(term(n.key), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
    Part("현장에서 보는 순서", n.shop, cs.primary); Part("헛교환·주의", n.trap, cs.error); Part("판정 기준", n.spec, cs.primary); Part("왜 그런가", n.why, cs.primary)
}

@Composable
private fun Part(name: String, text: String, color: Color) = Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(name, style = MaterialTheme.typography.labelLarge, color = color, fontWeight = FontWeight.Medium)
    remember(text) { text.split(SENTENCE).filter { it.isNotBlank() } }.forEach { Text(term(it), style = MaterialTheme.typography.bodyLarge) }
}
private val SENTENCE = Regex("(?<=[요다]\\.)\\s+")

/** 보던 화면을 떠나지 않고 수첩 한 장을 띄워요 */
@Composable
fun NoteDialog(title: String, onClose: () -> Unit) {
    val n = remember(title) { Craft.default.find(title) } ?: return
    AlertDialog(onDismissRequest = onClose, confirmButton = { TextButton(onClick = onClose) { Text("닫기") } }, title = { Text(term(n.title)) },
        text = { Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) { NoteBody(n) } })
}

/** "정비 수첩 · 제목" 칩. 누르면 그 자리에서 띄워요 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun NoteLinks(titles: List<String>, modifier: Modifier = Modifier) {
    if (titles.isEmpty()) return
    var open by remember { mutableStateOf<String?>(null) }
    androidx.compose.foundation.layout.FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) { titles.forEach { t -> AssistChip(onClick = { open = t }, label = { Text("정비 수첩 · ${term(t)}") }) } }
    open?.let { NoteDialog(it) { open = null } }
}
