package dev.semanti.scan.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.special.Special
import dev.semanti.scan.core.special.SpecialFunction
import dev.semanti.scan.core.special.SpecialRunner
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 특수 기능(리셋·학습·보정·재생) */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpecialScreen() {
    val defs by AppGraph.specials.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var open by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf<String?>(null) }
    val log = remember { mutableStateListOf<String>() }
    var ask by remember { mutableStateOf<Pair<String, CompletableFuture<Boolean>>?>(null) }
    var paste by rememberSaveable { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var pick by remember { mutableStateOf<String?>(null) }; val rows = rememberLazyListState()
    // 넣은 정의는 목록 맨 위로 올라가요. 보던 자리에 가려지지 않게 맨 위로 가서 바로 펼쳐 줘요
    fun add(list: List<SpecialFunction>) { if (list.isEmpty()) error("정의를 찾지 못했어요. 형식을 확인해 주세요"); AppGraph.saveSpecials((defs.filter { d -> list.none { it.id == d.id } } + list)); msg = "정의 ${list.size}개를 넣었어요"; pick = list.firstOrNull()?.category; scope.launch { rows.scrollToItem(0) } }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { add(SpecialFunction.listFrom(Json.parse(ctx.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }))) }.onFailure { msg = "불러오기 실패: ${it.message}" }
    }

    fun run(f: SpecialFunction) {
        running = f.id; log.clear(); dev.semanti.scan.FieldLog.event("부가기능", f.name)
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    SpecialRunner(AppGraph.elm ?: error("어댑터가 연결되지 않았어요")).run(f,
                        confirm = { p -> val fut = CompletableFuture<Boolean>(); ask = p to fut; runCatching { fut.get(10, TimeUnit.MINUTES) }.getOrDefault(false).also { ask = null } },
                        onLog = { s -> scope.launch(Dispatchers.Main) { log += s } })
                }
            }
            r.onFailure { log += "막힘·실패: ${it.message}" }
            running = null
        }
    }

    // 확인을 기다리는 중에 화면을 떠나면 '아니오'로 끝내요(차 제어기를 붙잡은 채 기다리지 않게)
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { ask?.second?.complete(false) } }

    val G = dev.semanti.scan.core.special.SelfGuide
    val cs = MaterialTheme.colorScheme
    // 시스템 안에서 들어왔으면 그 제어기의 정의만 실행 칸에 보여요
    val place by Ui.place.collectAsStateWithLifecycle(); val focus = place.system
    val focusHex = focus?.first?.let { "%03X".format(it) }
    var allSystems by remember { mutableStateOf(false) }
    val shown = if (focusHex != null && !allSystems) defs.filter { it.ecu.equals(focusHex, true) } else defs
    var live by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    // 실행 가능 → 일반 절차 → 주의 → 정의 필요 → 미지원 순서
    fun kind(id: String) = when { shown.any { it.category == id } -> 0; G.of(id)?.possible == true -> 1; G.of(id) != null -> 2; id in Special.UNSUPPORTED -> 4; else -> 3 }
    val list = Special.CATALOG.sortedBy { kind(it.id) }

    val c = list.firstOrNull { it.id == pick }; var full by remember { mutableStateOf(false) }; val short = shortWindow
    // 닫히는 동안에도 보던 내용을 그대로 보여 줘요
    val last = remember { arrayOfNulls<Special.Category>(1) }; if (c != null) last[0] = c
    InnerBack(c != null && !twoPane) { pick = null; full = false }
    Column(Modifier.fillMaxSize()) {
        WithLive(live, Modifier.weight(1f).fillMaxWidth()) { m -> ListDetail(c != null, full, { full = it }, { pick = null; full = false }, m, list = { pad -> val stack = stackRows; Column(Modifier.padding(top = if (short) 0.dp else 8.dp)) {
            PaneTitle("부가기능 (${list.size})" + (if (focusHex != null && !allSystems) " · ${focus?.second}" else "")) {
                if (focusHex != null) TextButton(onClick = { allSystems = !allSystems }) { Text(if (allSystems) "이 시스템만" else "전체 시스템") }
            }
            if (!stack) TableHead { HeadCell("기능", Modifier.weight(1f)); HeadCell("구분", Modifier.width(col(110)), TextAlign.End) }
            val ls = rows
            // 고른 줄이 시트에 가려지면 보이는 데까지 올려요
            LaunchedEffect(pick) { if (pick != null && pad > 0.dp) ls.layoutInfo.run { visibleItemsInfo.firstOrNull { it.key == pick }?.let { it.offset + it.size - (viewportEndOffset - afterContentPadding) }?.takeIf { it > 0 }?.let { ls.animateScrollBy(it.toFloat()) } } }
            androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f).fillMaxWidth(), ls, contentPadding = PaddingValues(bottom = pad)) {
                items(list.size, key = { list[it].id }) { i ->
                    val x = list[i]; val k = kind(x.id); val color = when (k) { 0, 1 -> cs.ok; else -> cs.onSurfaceVariant }
                    val what = when (k) { 0 -> "실행 가능 ${shown.count { it.category == x.id }}"; 1 -> "직접 하는 절차"; 2 -> "진단기 필요"; 3 -> "정의 필요"; else -> "미지원" }
                    TableRow(i, selected = pick == x.id, minHeight = 48.dp, onClick = { pick = if (pick == x.id) null else x.id }) {
                        Column(Modifier.weight(1f)) { Text(if (k == 1) G.label(x.id, x.name) else x.name, style = MaterialTheme.typography.bodyLarge); if (stack) Text(what, style = MaterialTheme.typography.labelLarge, color = color) }
                        if (!stack) Text(what, Modifier.width(col(110)), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End, color = color)
                    }
                }
            }
        } }) { last[0]?.let { c -> Column {
            val mine = shown.filter { it.category == c.id }
            PaneTitle(c.name) { TextButton(onClick = { pick = null; full = false }) { Text("닫기") } }
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(androidx.compose.runtime.key(c.id) { rememberScrollState() }).padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(c.desc + (c.when_.takeIf { it.isNotBlank() && it != "—" }?.let { " · $it" } ?: "") + if (c.id in Special.UNSUPPORTED) " · " + Special.whyNot(c.id) else "", style = MaterialTheme.typography.bodyMedium)
                mine.forEach { f ->
                    val v = Special.check(f)
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(f.name, fontWeight = FontWeight.Medium)
                            Text("${f.ecu} · ${f.steps.size}단계 · " + when (f.engine) { "on" -> "시동 켠 상태"; "off" -> "시동 끈 상태(IG ON)"; else -> "시동 무관" } +
                                (f.vehicles.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "") + (f.source.takeIf { it.isNotBlank() }?.let { " · 출처 $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { open = if (open == f.id) null else f.id }) { Text(if (open == f.id) "접기" else "단계 보기") }
                    }
                    if (open == f.id) f.steps.forEachIndexed { i, st ->
                        Text("${i + 1}. " + (st.prompt?.let { "[사람 확인] $it → " } ?: "") + st.send + (st.note.takeIf { it.isNotBlank() }?.let { " — $it" } ?: "") + if (st.poll) " (결과 기다림)" else "", style = MaterialTheme.typography.bodySmall)
                    }
                    if (f.note.isNotBlank()) Text(f.note, style = MaterialTheme.typography.bodySmall)
                    if (!v.ok) Text("실행 불가: ${v.reason}", color = cs.error)
                    else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        HoldButton(if (running == f.id) "실행 중…" else "길게 눌러 실행") { if (running == null) run(f) }
                        TextButton(onClick = { AppGraph.saveSpecials(defs.filter { it.id != f.id }) }) { Text("지우기") }
                    }
                }
                if (mine.isNotEmpty()) Text("정차·시동 조건·배터리 전압을 먼저 확인하고 시작해요. 사람이 할 일은 단계마다 확인을 받아요.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                log.forEach { Text("· $it", style = MaterialTheme.typography.bodyMedium) }
                // 진단기 명령 없이 하는 일반 절차
                G.of(c.id)?.let { g ->
                    HorizontalDivider()
                    Text(if (g.possible) "진단기 명령 없이 하는 절차 — ${G.label(c.id, c.name)}" else "진단기 없이 끝낼 수 없는 작업이에요", style = MaterialTheme.typography.titleSmall, color = if (g.possible) cs.onSurface else cs.error)
                    g.steps.forEachIndexed { i, s -> Text(if (g.possible) "${i + 1}. $s" else "· $s", style = MaterialTheme.typography.bodyMedium) }
                    if (g.check.isNotBlank()) Text("확인: ${g.check}", style = MaterialTheme.typography.bodyMedium, color = cs.primary)
                    Text("여러 차에 두루 통하는 일반 절차예요. 정확한 조건은 취급설명서·정비지침서가 먼저예요.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
        } } } }
        FunctionKeys(listOf(
            FKey("센서데이터", Icons.AutoMirrored.Outlined.ShowChart, selected = live) { live = !live },
            FKey("AI에게 묻기", Icons.Outlined.SmartToy, enabled = c != null) {
                val v = AppGraph.currentVehicle.value
                val car = listOfNotNull(v?.brand?.label, v?.model, v?.gen, v?.year?.toString(), v?.engineLabel).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "내 차" }
                val q = "$car 의 '${c?.name}' 작업을 진단기 없이 할 수 있는지, 있으면 정확한 순서와 조건을 정비지침서에서 찾아 알려 줘. 확실하지 않은 건 그렇다고 말해 줘."
                (ctx as? MainActivity)?.let { askBigAi(it, q) }
            },
            FKey("정의 넣기", Icons.Outlined.FileOpen) { importing = true },
            FKey("강제구동", Icons.Outlined.PowerSettingsNew) { Ui.openTool("actuator") },
        ))
    }
    msg?.let { m -> AlertDialog(onDismissRequest = { msg = null }, text = { Text(m) }, confirmButton = { TextButton(onClick = { msg = null }) { Text("확인") } }) }
    if (importing) AlertDialog(onDismissRequest = { importing = false }, properties = STAY, title = { Text("부가기능 정의 넣기") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("차종마다 주소와 순서가 달라서 정의(JSON)를 넣어야 실행돼요. 직접 확인했거나 공개 라이선스로 받은 정의만 쓰세요.", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { importing = false; importer.launch(arrayOf("application/json", "text/*")) }) { Text("JSON 파일 불러오기") }
                OutlinedTextField(paste, { paste = it }, label = { Text("또는 JSON 붙여넣기") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                Text("""형식: {"functions":[{"id":"sas_k5","name":"SAS 영점","category":"sas","ecu":"7D1","engine":"on","steps":[{"send":"31 01 xx xx","prompt":"핸들을 정중앙에"},{"send":"31 03 xx xx","expect":"71 03 xx xx 00","poll":true},{"send":"11 01"}],"vehicles":"차종","source":"출처"}]}""",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                Text("category: " + Special.CATALOG.joinToString { it.id }, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(enabled = paste.isNotBlank(), onClick = { importing = false; runCatching { add(SpecialFunction.listFrom(Json.parse(paste))); paste = "" }.onFailure { msg = "형식 오류: ${it.message}" } }) { Text("추가") } },
        dismissButton = { TextButton(onClick = { importing = false }) { Text("닫기") } })

    androidx.compose.runtime.LaunchedEffect(ask) { ask?.let { if (dev.semanti.scan.Guiding.voice.value) dev.semanti.scan.Voice.tell(it.first) } }
    ask?.let { (p, fut) ->
        AlertDialog(onDismissRequest = {},
            title = { Text("직접 해 주세요") },
            text = { Text(p, style = MaterialTheme.typography.titleMedium) },
            confirmButton = { TextButton(onClick = { fut.complete(true) }) { Text("했어요, 계속") } },
            dismissButton = { TextButton(onClick = { fut.complete(false) }) { Text("중단") } })
    }
}
