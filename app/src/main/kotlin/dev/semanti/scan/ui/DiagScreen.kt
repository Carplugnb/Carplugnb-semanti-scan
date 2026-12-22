package dev.semanti.scan.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.RemoveCircle
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Assignment
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.Splitscreen
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.ClaudeLauncher
import dev.semanti.scan.DiagRunner
import dev.semanti.scan.ai.AiEngine
import dev.semanti.scan.core.diag.Advisor
import dev.semanti.scan.core.diag.Candidate
import dev.semanti.scan.core.diag.Collector
import dev.semanti.scan.core.diag.Kb
import dev.semanti.scan.core.diag.Measure
import dev.semanti.scan.core.diag.NextTest
import dev.semanti.scan.core.diag.ProblemView
import dev.semanti.scan.core.obd.SensorDiagnosis.Level
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * AI 진단: 증상이나 고장코드에서 시작 → 차 읽기 → 문제별 원인 순위와 근거 → 다음 확인(앱이 재거나 결과를 고르기) → 순위가 바뀜.
 * 묻고 답하기는 맨 아래 한 줄이에요. 대화창이 아니라 진단표가 주인공이에요.
 */

/** 증상 타일 묶음(진단 지식의 증상 id) */
private val SYMPTOMS = listOf(
    "시동" to listOf("s_nocrank", "s_nostart", "s_hardstart", "s_startshake", "s_stall", "s_battery"),
    "엔진·힘" to listOf("s_idleshake", "s_lowpower", "s_enginenoise", "s_fuel", "s_shift"),
    "온도·연기" to listOf("s_overheat", "s_black", "s_white", "s_blue", "s_ac"),
    "제동·하체" to listOf("s_brakeshake", "s_brakenoise", "s_brakesoft", "s_highshake", "s_drivenoise", "s_bump", "s_pull"),
)

@Composable
fun DiagScreen(activity: MainActivity) {
    val st by DiagRunner.state.collectAsStateWithLifecycle()
    val bridge by AppGraph.bridge.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (st.phase) {
                DiagRunner.Phase.IDLE -> StartPane(st)
                DiagRunner.Phase.READING -> ReadingPane(st)
                DiagRunner.Phase.RESULT -> if (st.view == null) NothingPane(st) else ResultPane(activity, st)
            }
        }
        val ctx = LocalContext.current
        val aiName = remember(st.phase, st.aiBusy) { AiEngine.name(ctx) }
        val keys = when (st.phase) {
            DiagRunner.Phase.IDLE -> listOf(FKey("고장코드로", Icons.Outlined.Assignment) { DiagRunner.start() }, FKey("지난 진단", Icons.Outlined.Undo) { Ui.openTool("history:1") }, FKey("AI 바꾸기", Icons.Outlined.SmartToy) { Ui.openSettings("ai") })
            DiagRunner.Phase.READING -> listOf(FKey("건너뛰기", Icons.Outlined.SkipNext) { DiagRunner.skip() }, FKey("AI 바꾸기", Icons.Outlined.SmartToy) { Ui.openSettings("ai") })
            else -> listOf(
                FKey("다시 측정", Icons.Outlined.Refresh, main = true, enabled = st.measuring == null) { DiagRunner.resample() },
                FKey("되돌리기", Icons.Outlined.Undo, enabled = st.session?.answers?.isNotEmpty() == true) { DiagRunner.undo() },
                FKey("정비 기록", Icons.Outlined.Assignment, enabled = st.view != null) { DiagRunner.toRepair(); Ui.openTool("repair") },
                FKey("손님 설명", Icons.Outlined.Sms, enabled = st.view != null && st.aiBusy == null) { DiagRunner.customerNote() },
                FKey(if (bridge.connected) "Claude 이어서" else "Claude에게", Icons.Outlined.Splitscreen) { ClaudeLauncher.open(activity, DiagRunner.handoff()) },
                FKey("새 진단", Icons.Outlined.Add) { DiagRunner.reset() },
            )
        }
        FunctionKeys(keys, if (st.phase == DiagRunner.Phase.RESULT) listOf(FKey("AI 바꾸기 (지금: $aiName)", Icons.Outlined.SmartToy) { Ui.openSettings("ai") }, FKey("지난 진단") { Ui.openTool("history:1") }) else emptyList())
    }
    st.customer?.let { txt -> CustomerDialog(activity, txt) }
}

// ─────────── 시작 ───────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StartPane(st: DiagRunner.State) {
    val report by AppGraph.lastReport.collectAsStateWithLifecycle()
    val fresh = remember(report) { DiagRunner.freshReport() }
    var note by remember { mutableStateOf("") }
    val found = remember(note) { if (note.isBlank()) null else dev.semanti.scan.core.diag.Router.symptomOf(note) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = EDGE).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            st.error?.let { Warn(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Big(if (fresh != null) "방금 검색한 결과로" else "고장코드로 진단", fresh?.let { "고장 시스템 ${it.faultCount}개" } ?: "전체 시스템을 읽고 시작해요", Modifier.weight(1f), main = true) { DiagRunner.start() }
                if (fresh != null) Big("다시 검색하고 진단", "처음부터 새로 읽어요", Modifier.weight(1f)) { AppGraph.lastReport.value = null; DiagRunner.start() }
            }
            Field(note, { note = it.take(200) }, modifier = Modifier.fillMaxWidth(), label = { Text("손님 말 · 증상") }, placeholder = { Text("비 오는 날 신호 대기할 때 부르르 떨려요") }, minLines = 2,
                supportingText = { Text(if (note.isBlank()) "언제·어떤 상황에서 심한지 적으면 원인 순위에 반영돼요" else found?.let { "'${it.title}' 로 볼게요" } ?: "아래에서 증상을 하나 고르거나 조금 더 적어 주세요") })
            if (note.isNotBlank()) Button(enabled = found != null, onClick = { DiagRunner.start(note = note) }) { Text("이 증상으로 진단") }
            SYMPTOMS.forEach { (g, ids) ->
                Text(g, Modifier.padding(start = 14.dp, top = 8.dp), style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ids.mapNotNull { Kb.default.byId[it] }.forEach { f -> Choice(f.title) { DiagRunner.start(symptom = f.id, note = note) } }
                }
            }
            if (st.chat.isNotEmpty()) Panel(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp)) { ChatLines(st) } }
        }
        AskBar(st)
    }
}

@Composable
private fun Big(title: String, sub: String, modifier: Modifier, main: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onClick, color = if (main) cs.primary else cs.cell, contentColor = if (main) cs.onPrimary else cs.onSurface, shape = MaterialTheme.shapes.large, modifier = modifier) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) { Text(title, style = MaterialTheme.typography.titleMedium); Text(sub, Modifier.alpha(0.75f), style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun Warn(t: String) = Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer, shape = MaterialTheme.shapes.small) {
    Text(t, Modifier.fillMaxWidth().padding(12.dp), style = MaterialTheme.typography.bodyMedium)
}

// ─────────── 읽는 중 ───────────

@Composable
private fun ReadingPane(st: DiagRunner.State) {
    val scan by dev.semanti.scan.ScanRunner.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TableHead { HeadCell("차에서 읽는 것", Modifier.weight(1f)); HeadCell("결과", Modifier.weight(1.2f)) }
        st.steps.forEachIndexed { i, s ->
            val run = s.state == Collector.State.RUN
            TableRow(i, selected = run, minHeight = 52.dp) {
                Box(Modifier.width(32.dp)) { when (s.state) {
                    Collector.State.RUN -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Collector.State.DONE -> Icon(Icons.Outlined.CheckCircle, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.ok)
                    Collector.State.FAIL -> Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
                    else -> Icon(Icons.Outlined.RemoveCircleOutline, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.outline)
                } }
                Text(s.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = if (run) FontWeight.SemiBold else null)
                Text(if (run && s.id == "codes" && scan.running) scan.step else s.result, Modifier.weight(1.2f), style = MaterialTheme.typography.bodyMedium, maxLines = 2)
            }
            if (run && s.id == "codes" && scan.running) LinearProgressIndicator(progress = { scan.frac }, modifier = Modifier.fillMaxWidth().padding(horizontal = sidePad, vertical = 8.dp))
        }
        // 고장코드가 나오는 대로 보여 줘요(기다리는 동안 볼 것)
        val live = scan.live.filter { it.dtcs.isNotEmpty() }
        if (live.isNotEmpty()) {
            PaneTitle("지금까지 찾은 고장코드")
            live.flatMap { s -> s.dtcs.map { s to it } }.forEachIndexed { i, (s, d) -> TableRow(i) {
                Text(d.full, Modifier.width(96.dp), fontWeight = FontWeight.Bold); Text(d.description, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(s.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
        }
        Text("시동을 걸어 둔 채 기다리면 센서 근거까지 같이 봐요.", Modifier.padding(horizontal = sidePad, vertical = 14.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ─────────── 문제 없음 ───────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NothingPane(st: DiagRunner.State) {
    val f = st.session?.facts
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Column(Modifier.padding(horizontal = EDGE, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("고장코드도 벗어난 값도 없어요", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.headlineSmall)
                Text("느껴지는 증상이 있으면 골라 주세요. 증상부터 원인을 좁혀요.", Modifier.padding(start = 8.dp, bottom = 4.dp), style = MaterialTheme.typography.bodyLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SYMPTOMS.flatMap { it.second }.mapNotNull { Kb.default.byId[it] }.forEach { s -> Choice(s.title) { DiagRunner.start(symptom = s.id) } }
                }
            }
            if (f != null && f.findings.isNotEmpty()) {
                TableHead { HeadCell("점검한 값", Modifier.weight(0.8f)); HeadCell("값", Modifier.weight(1f)); HeadCell("판정", Modifier.width(56.dp)) }
                f.findings.filter { it.item != "진단 기준" }.forEachIndexed { i, x -> TableRow(i) { Text(x.item, Modifier.weight(0.8f)); Text(x.evidence, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); LevelText(x.level, Modifier.width(56.dp)) } }
            }
            if (st.chat.isNotEmpty()) Panel(Modifier.fillMaxWidth().padding(EDGE)) { Column(Modifier.padding(16.dp)) { ChatLines(st) } }
        }
        AskBar(st)
    }
}

// ─────────── 결과 ───────────

@Composable
private fun ResultPane(activity: MainActivity, st: DiagRunner.State) {
    val s = st.session ?: return; val v = st.view ?: return
    Column(Modifier.fillMaxSize()) {
        if (s.problems.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = EDGE), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            s.problems.forEachIndexed { i, p -> PickChip(selected = p.id == v.problem.id, onClick = { DiagRunner.pick(p.id) }, label = { Text("${i + 1}. ${p.title}", maxLines = 1) }) }
        }
        st.error?.let { Column(Modifier.padding(horizontal = EDGE, vertical = 6.dp)) { Warn(it) } }
        // 다른 문제를 고르면 맨 위부터 보여요
        androidx.compose.runtime.key(v.problem.id) { BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (maxWidth > 840.dp) Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) { Head(st, v); Causes(v); Evidence(v) }
                Column(Modifier.weight(0.92f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(end = EDGE, top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Check(activity, st, v); Judge(st, v); Talk(st) }
            } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                val m = Modifier.padding(horizontal = EDGE)
                Head(st, v); Box(m) { Check(activity, st, v) }; Causes(v); Box(m.padding(top = 12.dp)) { Judge(st, v) }; Evidence(v); Box(m.padding(vertical = 8.dp)) { Talk(st) }
            }
        } }
        AskBar(st)
    }
}

/** 묻고 답한 것 */
@Composable
private fun Talk(st: DiagRunner.State) { if (st.chat.isNotEmpty() || st.aiBusy != null) Panel(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp)) { ChatLines(st) } } }

/** 문제 머리: 코드·운행 여부·먼저 볼 것 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Head(st: DiagRunner.State, v: ProblemView) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = EDGE + 6.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(v.problem.title, style = MaterialTheme.typography.headlineSmall)
        if (v.problem.codes.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            v.problem.codes.distinctBy { it.code + it.system }.forEach { c -> Surface(color = cs.cell, shape = androidx.compose.foundation.shape.CircleShape) { Row(Modifier.padding(start = 14.dp, end = 5.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(c.code, style = MaterialTheme.typography.labelLarge); Text(c.system, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant); StateBadge(c.state) } } }
        } else if (v.problem.fromSensors) Text("고장코드는 없지만 센서 값이 벗어나 있어요", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        st.session?.kb?.drive(v.problem.families.map { it.id })?.let { d ->
            val (bg, fg) = when (d.level) { "stop" -> cs.error to cs.onError; "soon" -> cs.tertiaryContainer to cs.onTertiaryContainer; else -> cs.okContainer to cs.ok }
            Row(verticalAlignment = Alignment.Top) {
                Badge(d.label, bg, fg)
                Text(d.text, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        v.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = cs.error) }
    }
}

/** 원인 순위 표. 줄을 누르면 왜 의심하는지와 확인 방법이 펼쳐져요 */
@Composable
private fun Causes(v: ProblemView) {
    var open by remember(v.problem.id, v.top.key) { mutableStateOf<String?>(v.top.key) }   // 1번이 바뀌면 새 1번을 펼쳐요
    val max = v.top.p.coerceAtLeast(0.01)
    TableHead { HeadCell("", Modifier.width(28.dp)); HeadCell("의심 원인", Modifier.weight(1f)); HeadCell("의심 정도", Modifier.width(128.dp)) }
    v.shown.forEachIndexed { i, c ->
        // 펼친 원인은 이름과 설명이 한 칸이에요
        Column(Modifier.fillMaxWidth().padding(horizontal = EDGE).padding(top = if (i == 0) 0.dp else 2.dp).clip(if (open == c.key) MaterialTheme.shapes.large else MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.cell)) {
        Row(Modifier.fillMaxWidth().clickable { open = if (open == c.key) null else c.key }.heightIn(min = 58.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${i + 1}", Modifier.width(28.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = if (i == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f).padding(end = 8.dp)) { Text(term(c.name), style = MaterialTheme.typography.bodyLarge, fontWeight = if (i == 0) FontWeight.SemiBold else null); Text("${c.part} · ${c.kind}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Meter(c, max)
        }
        AnimatedVisibility(open == c.key) { Why(c) }
        }
    }
    val rest = v.candidates.drop(v.shown.size)
    if (rest.isNotEmpty()) Text("가능성 낮음: " + rest.take(8).joinToString(" · ") { it.name.substringBefore('(').trim() } + if (rest.size > 8) " 외 ${rest.size - 8}" else "", Modifier.padding(horizontal = EDGE + 14.dp, vertical = 10.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Meter(c: Candidate, max: Double) {
    val cs = MaterialTheme.colorScheme
    val col = when { c.confirmed -> cs.primary; c.ruledOut -> cs.outline; c.p >= 0.18 -> cs.primary; else -> cs.outline }
    Column(Modifier.width(128.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(c.level, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = col, fontWeight = FontWeight.SemiBold); Text("${c.pct}%", style = MaterialTheme.typography.labelLarge) }
        Box(Modifier.fillMaxWidth().padding(top = 3.dp).height(6.dp).clip(androidx.compose.foundation.shape.CircleShape).background(cs.surfaceContainerHigh)) { Box(Modifier.fillMaxWidth((c.p / max).toFloat().coerceIn(0.04f, 1f)).height(6.dp).clip(androidx.compose.foundation.shape.CircleShape).background(col)) }
    }
}

@Composable
private fun Why(c: Candidate) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(start = 42.dp, end = 16.dp, top = 2.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (c.why.isNotBlank()) Text(c.why, style = MaterialTheme.typography.bodyMedium)
        c.reasons.filter { kotlin.math.abs(it.weight) >= 0.3 }.take(6).forEach { r ->
            // 더하기는 의심을 키운 근거, 빼기는 줄인 근거
            Row { Icon(if (r.weight > 0) Icons.Rounded.AddCircle else Icons.Rounded.RemoveCircle, if (r.weight > 0) "의심을 키움" else "의심을 줄임", Modifier.padding(end = 8.dp, top = 1.dp).size(18.dp), tint = if (r.weight > 0) cs.error else cs.outline); Text(r.text, style = MaterialTheme.typography.bodyMedium) }
        }
        Labeled("확인", c.how, MaterialTheme.typography.bodyMedium); Labeled("조치", c.fix, MaterialTheme.typography.bodyMedium)
        // 이 원인을 다룬 수첩: 헛교환하기 쉬운 것만 바로 보이고, 나머지는 눌러서 띄워요
        val note = remember(c.id) { dev.semanti.scan.core.diag.Craft.default.byCause(c.id, dev.semanti.scan.core.obd.EngineKind.current).firstOrNull() }
        if (note != null) { Labeled("주의", note.trap, MaterialTheme.typography.bodyMedium); NoteLinks(listOf(note.title), Modifier.padding(start = 60.dp)) }
    }
}

/** 차에서 읽은 근거 전부 */
@Composable
private fun Evidence(v: ProblemView) {
    if (v.evidence.isEmpty()) return
    PaneTitle("차에서 읽은 근거 ${v.evidence.size}")
    v.evidence.forEachIndexed { i, e -> TableRow(i, minHeight = 40.dp) { Text(e.text, style = MaterialTheme.typography.bodyMedium) } }
}

// ─────────── 다음 확인 ───────────

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Check(activity: MainActivity, st: DiagRunner.State, v: ProblemView) {
    var pick by remember(v.problem.id, v.done.size) { mutableStateOf<String?>(null) }
    var others by remember(v.problem.id, v.done.size) { mutableStateOf(false) }
    val m = st.measuring
    // 다른 확인을 고르거나 답하면 내용이 바뀌는 자리가 화면 밖일 수 있어서 그쪽으로 옮겨 줘요
    val here = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val seen = remember { booleanArrayOf(false) }
    androidx.compose.runtime.LaunchedEffect(v.done.size, pick, m == null) { if (seen[0]) here.bringIntoView() else seen[0] = true }
    Panel(Modifier.fillMaxWidth()) {
    Box(Modifier.bringIntoViewRequester(here)) { PaneTitle(if (m != null) "재는 중" else if (v.settled) "결론" else "다음 확인") }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (m != null) { Measuring(m, st); return@Column }
        val cur = v.tests.firstOrNull { it.test.id == pick } ?: v.tests.firstOrNull()
        if (v.settled) {
            Text(v.top.name + (if (v.top.confirmed) " — 원인으로 확인됐어요" else " — 거의 확실해요"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (!v.top.confirmed) Labeled("확인", v.top.how)
            Labeled("조치", v.top.fix); Labeled("고친 뒤", v.top.after)
            Text("소거하고 다시 검색해서 코드가 안 돌아오는지도 보세요. '정비 기록'을 누르면 지금 내용이 채워져요.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SoftButton(onClick = { Ui.openScan() }) { Text("고장코드 화면") }
        }
        if (cur == null) { if (!v.settled) Text("앱이 아는 확인은 다 했어요. 순위 위에서부터 부품을 확인하고, 정비지침서의 코드별 점검 절차를 따라가세요.", style = MaterialTheme.typography.bodyLarge); return@Column }
        if (v.settled && pick == null) { TextButton(onClick = { pick = cur.test.id }) { Text("더 확인하기") }; Done(v); return@Column }
        TestCard(activity, cur)
        if (v.tests.size > 1) {
            TextButton(onClick = { others = !others }) { Icon(if (others) Icons.Outlined.UnfoldLess else Icons.Outlined.UnfoldMore, null); Spacer(Modifier.width(6.dp)); Text("다른 확인 ${v.tests.size - 1}가지") }
            if (others) v.tests.filter { it.test.id != cur.test.id }.take(8).forEachIndexed { i, t -> TableRow(i, onClick = { pick = t.test.id; others = false }) {
                Text(t.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(if (t.test.auto) "앱이 재요" else cost(t.test.cost), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        }
        Done(v)
    }
    }
}

/** 짧은 이름표와 한 문단 */
@Composable
private fun Labeled(name: String, text: String, style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyLarge) = Row {
    Text(name, Modifier.width(60.dp).padding(top = 1.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(term(text), Modifier.weight(1f), style = style)
}

private fun cost(c: Int) = when (c) { 1 -> "바로"; 2 -> "공구 조금"; 3 -> "장비 필요"; else -> "큰 작업" }

@Composable
private fun TestCard(activity: MainActivity, t: NextTest) {
    val cs = MaterialTheme.colorScheme
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    Text(t.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Text(term(t.test.how), style = MaterialTheme.typography.bodyLarge)
    if (t.splits.isNotBlank()) Text("갈리는 원인: ${t.splits}", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
    if (t.test.auto) {
        val block = Measure.blocked(t.test, conn.connected, dev.semanti.scan.core.obd.EngineKind.current)
        if (block != null) Text(block, color = cs.error, style = MaterialTheme.typography.bodyMedium)
        Button(enabled = block == null, onClick = { if (Measure.needsCapture(t.test)) activity.askMic(); DiagRunner.measure(t.test, t.title) }) { Text("측정 시작") }
        Text("직접 확인했다면 결과를 고르세요", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
    }
    t.test.outcomes.filter { !(t.test.auto && it.effects.isEmpty()) }.forEach { o ->
        Choice(term(o.label), Modifier.fillMaxWidth()) { DiagRunner.answer(t.test, o.key) }
    }
}

@Composable
private fun Measuring(m: DiagRunner.Measuring, st: DiagRunner.State) {
    val cs = MaterialTheme.colorScheme; val l = m.live
    Text(m.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    if (m.fail != null) {
        Text(m.fail, color = cs.error, style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(onClick = { DiagRunner.measure(m.test, m.title) }) { Text("다시 재기") }; SoftButton(onClick = { DiagRunner.stopMeasure() }) { Text("닫기") } }
        return
    }
    Text(l?.message ?: m.test.how, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = if (l?.phase == Measure.Phase.WAIT) cs.tertiary else cs.primary)
    l?.rpm?.let { r -> Row(verticalAlignment = Alignment.Bottom) { Text("$r", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold); Text(" rpm" + (l.band?.let { "  ·  ${it.first}~${it.last} 유지" } ?: ""), Modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.bodyLarge) } }
    if (!l?.value.isNullOrBlank()) Text(l!!.value, style = MaterialTheme.typography.bodyLarge)
    LinearProgressIndicator(progress = { (l?.progress ?: 0.0).toFloat() }, modifier = Modifier.fillMaxWidth())
    SoftButton(onClick = { DiagRunner.stopMeasure() }) { Text("멈추기") }
}

@Composable
private fun Done(v: ProblemView) {
    if (v.done.isEmpty()) return
    Text("확인한 것", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    v.done.forEachIndexed { i, (t, o) -> Row { Text("${i + 1}", Modifier.width(24.dp), color = MaterialTheme.colorScheme.primary); Text("${t.title} → ${o.label}" + v.doneDetail[i].let { if (it.isBlank()) "" else " ($it)" }, style = MaterialTheme.typography.bodyMedium) } }
}

// ─────────── 판단(규칙 또는 AI 소견) ───────────

@Composable
private fun Judge(st: DiagRunner.State, v: ProblemView) {
    val ctx = LocalContext.current; val cs = MaterialTheme.colorScheme
    val op = st.opinions[v.problem.id]; val ai = remember(st.phase, st.aiBusy) { AiEngine.current(ctx) }
    Panel(Modifier.fillMaxWidth()) {
    PaneTitle(op?.let { "AI 소견 · ${it.model}" } ?: "판단") {
        if (st.aiBusy == null && ai != null && ai.smart >= 3) TextButton(onClick = { DiagRunner.opinion() }) { Text(if (op == null) "AI 소견 받기" else "다시 판단") }
    }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(term(op?.summary?.ifBlank { null } ?: Advisor.plain(st.session!!, v)), style = MaterialTheme.typography.bodyLarge)
        op?.picks?.forEachIndexed { i, (k, why) -> v.candidates.firstOrNull { it.key == k }?.let { c -> Row { Text("${i + 1}", Modifier.width(24.dp), color = cs.primary, fontWeight = FontWeight.Bold); Column { Text(c.name, fontWeight = FontWeight.SemiBold); Text(why, style = MaterialTheme.typography.bodyMedium) } } } }
        if (op != null) Text("생성형 AI 가 쓴 소견이에요. 바꾸기 전에 위 확인을 먼저 하세요.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        st.aiError?.let { Text("AI: $it", color = cs.error, style = MaterialTheme.typography.bodyMedium) }
        if (op == null && ai == null) Text("AI 없이 정비 규칙으로 판단했어요.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
    }
}

// ─────────── 묻고 답하기 ───────────

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ChatLines(st: DiagRunner.State) {
    if (st.chat.isEmpty() && st.aiBusy == null) return
    val lines = st.chat.takeLast(16); val from = lines.indexOfLast { it.mine }.coerceAtLeast(0)
    // 묻는 칸은 아래에 있는데 답은 긴 화면 맨 끝에 붙어서, 새로 묻거나 답이 오면 마지막 문답이 보이게 옮겨 줘요
    val last = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    LaunchedEffect(st.chat.lastOrNull(), st.aiBusy != null, st.aiPartial.length / 160) {
        val now = st.chat.lastOrNull()
        if (now !== DiagRunner.shownLine || (st.aiBusy != null && now?.mine == true)) { repeat(2) { androidx.compose.runtime.withFrameNanos { } }; last.bringIntoView(); DiagRunner.shownLine = now }
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        lines.take(from).forEach { ChatLine(it) }
        Column(Modifier.fillMaxWidth().bringIntoViewRequester(last).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            lines.drop(from).forEach { ChatLine(it) }
            st.aiBusy?.let { b ->
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(st.aiSince) { while (true) { now = System.currentTimeMillis(); delay(500) } }
                Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Text("$b · ${(now - st.aiSince).coerceAtLeast(0) / 1000}초", Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium); TextButton(onClick = { DiagRunner.stopAi() }) { Text("멈추기") } }
                if (st.aiPartial.isNotBlank() && !st.aiPartial.trimStart().startsWith("{")) Markdown(st.aiPartial)
            }
        }
    }
}

@Composable
private fun ColumnScope.ChatLine(l: DiagRunner.Line) {
    val cs = MaterialTheme.colorScheme; val scope = rememberCoroutineScope()
    if (l.mine) Surface(color = cs.primaryContainer, contentColor = cs.onPrimaryContainer, shape = MaterialTheme.shapes.small, modifier = Modifier.align(Alignment.End)) { Text(l.text, Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) }
    else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        l.read?.let { r -> if (r.rows.isNotEmpty()) Column(Modifier.fillMaxWidth()) {
            TableHead { HeadCell(r.title, Modifier.weight(0.8f)); HeadCell("방금 읽은 값", Modifier.weight(1.1f)); HeadCell("판정", Modifier.width(48.dp)) }
            r.rows.take(12).forEachIndexed { i, x -> TableRow(i, minHeight = 38.dp) { Text(x.name, Modifier.weight(0.8f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold); Column(Modifier.weight(1.1f)) { if (x.value.isNotBlank()) Text(x.value, style = MaterialTheme.typography.bodyMedium)
                if (x.note.isNotBlank()) Text(x.note, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }; LevelText(x.level.takeIf { it != Level.INFO }, Modifier.width(48.dp)) } }
        } }
        Markdown(l.text)
        NoteLinks(l.notes)
        if (l.odd.isNotEmpty()) Text("읽은 값에 없는 숫자예요: ${l.odd.take(4).joinToString()} — 믿기 전에 확인하세요", style = MaterialTheme.typography.bodySmall, color = cs.error)
        if (l.model.isNotBlank()) Text("AI 가 쓴 답 · 틀릴 수 있어요 · ${l.model} · ${"%.0f".format(l.seconds)}초", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        l.go?.let { (label, to) -> SoftButton(onClick = { when {
            to == "scan" -> Ui.openScan(); to.startsWith("diag:") -> DiagRunner.start(symptom = to.removePrefix("diag:")); to.startsWith("tool:") -> Ui.openTool(to.removePrefix("tool:")); to == "connect" -> scope.launch { withContext(Dispatchers.IO) { AppGraph.connect(false) } } } }) { Text(label) } }
    }
}

@Composable
private fun AskBar(st: DiagRunner.State) {
    var input by remember { mutableStateOf("") }
    fun send() { val q = input.trim(); if (q.isNotEmpty()) { input = ""; DiagRunner.ask(q) } }
    Row(Modifier.fillMaxWidth().padding(horizontal = EDGE).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Field(input, { input = it }, modifier = Modifier.weight(1f).heightIn(min = 48.dp), placeholder = { Text(if (st.view != null) "이 차에 대해 묻기 (왜 3번만 그래?)" else "배터리 괜찮아? · P0171 뭐야?", maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true, enabled = st.aiBusy == null, shape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp),
            trailingIcon = { val on = st.aiBusy == null && input.isNotBlank(); val cs = MaterialTheme.colorScheme
                androidx.compose.material3.FilledIconButton(onClick = { send() }, enabled = on, modifier = Modifier.padding(end = 4.dp).size(42.dp), colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(disabledContainerColor = cs.surface)) { Icon(Icons.Rounded.ArrowUpward, "보내기") } },
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Send), keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { send() }))
    }
}

@Composable
private fun CustomerDialog(activity: MainActivity, text: String) {
    var t by remember(text) { mutableStateOf(text) }
    AskDialog(onDismissRequest = { DiagRunner.closeCustomer() }, title = { Text("손님에게 보낼 설명") },
        text = { Field(t, { t = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp)) },
        confirmButton = { Button(onClick = { activity.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, t), "보내기")); DiagRunner.closeCustomer() }) { Text("보내기") } },
        dismissButton = { TextButton(onClick = { activity.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("설명", t)); DiagRunner.closeCustomer() }) { Text("복사") } })
}

