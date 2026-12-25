package dev.semanti.scan.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.RemoveCircle
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Assignment
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DirectionsCar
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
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
import dev.semanti.scan.core.diag.Replaced
import dev.semanti.scan.core.diag.ProblemView
import dev.semanti.scan.core.obd.SensorDiagnosis.Level
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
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

/** 전기차에는 시동·연기·변속 같은 말 대신 */
private val EV_SYMPTOMS = listOf("전원·충전" to listOf("s_evon", "s_evcharge", "s_battery"), "힘·거리" to listOf("s_evpower", "s_evrange"), "온도·공조" to listOf("s_overheat", "s_ac"), "제동·하체" to SYMPTOMS.last().second)

/** 차 종류에 맞는 증상 묶음 */
internal fun symptomGroups(kind: dev.semanti.scan.core.obd.EngineKind) = if (kind == dev.semanti.scan.core.obd.EngineKind.EV) EV_SYMPTOMS else SYMPTOMS

@Composable
fun DiagScreen(activity: MainActivity) {
    val st by DiagRunner.state.collectAsStateWithLifecycle()
    val bridge by AppGraph.bridge.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Swap(st, if (st.phase == DiagRunner.Phase.RESULT && st.view == null) "없음" else st.phase.name, Modifier.weight(1f).fillMaxWidth(), Motion.fade()) { s ->
            when (s.phase) {
                DiagRunner.Phase.IDLE -> StartPane(s)
                DiagRunner.Phase.READING -> ReadingPane(s)
                DiagRunner.Phase.RESULT -> if (s.view == null) NothingPane(s) else ResultPane(activity, s)
            }
        }
        val ctx = LocalContext.current
        val aiName = remember(st.phase, st.aiBusy) { AiEngine.name(ctx) }
        val keys = when (st.phase) {
            DiagRunner.Phase.IDLE -> listOf(FKey("고장코드로", Icons.Outlined.Assignment) { DiagRunner.start() }, if (dev.semanti.scan.TeslaRunner.active) FKey("테슬라 점검", Icons.Outlined.DirectionsCar) { Ui.openTool("tesla:1") } else FKey("시운전 감시", Icons.Outlined.DirectionsCar) { Ui.openTool("trip") }, FKey("지난 진단", Icons.Outlined.Undo) { Ui.openTool("history:1") }, FKey("AI 바꾸기", Icons.Outlined.SmartToy) { Ui.openSettings("ai") })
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
        FunctionKeys(keys, if (st.phase == DiagRunner.Phase.RESULT) listOfNotNull(FKey("AI 바꾸기 (지금: $aiName)", Icons.Outlined.SmartToy) { Ui.openSettings("ai") }, FKey("시운전 감시", Icons.Outlined.DirectionsCar) { Ui.openTool("trip") }.takeIf { !dev.semanti.scan.TeslaRunner.active }, FKey("지난 진단") { Ui.openTool("history:1") }) else emptyList())
    }
    st.customer?.let { txt -> CustomerDialog(activity, txt, st.customerBy) }
}

// ─────────── 시작 ───────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StartPane(st: DiagRunner.State) {
    val report by AppGraph.lastReport.collectAsStateWithLifecycle()
    val fresh = remember(report) { DiagRunner.freshReport() }
    var note by rememberSaveable { mutableStateOf("") }
    val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle(); val kind = DiagRunner.kindOf(veh); val ev = kind == dev.semanti.scan.core.obd.EngineKind.EV
    val found = remember(note, kind) { if (note.isBlank()) null else dev.semanti.scan.core.diag.Router.symptomOf(note, kind = kind) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = EDGE, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            st.error?.let { Warn(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Big(if (fresh != null) "방금 검색한 결과로" else "고장코드로 진단", fresh?.brief ?: "전체 시스템을 읽고 시작해요", Modifier.weight(1f), main = true) { DiagRunner.start(note = note) }
                if (fresh != null) Big("다시 검색하고 진단", "처음부터 새로 읽어요", Modifier.weight(1f)) { AppGraph.lastReport.value = null; DiagRunner.start(note = note) }
            }
            OutlinedTextField(note, { note = it.take(200) }, modifier = Modifier.typed(note).fillMaxWidth(), visualTransformation = KoWrap, label = { Text("손님 말 · 증상") }, placeholder = { Text(if (ev) "추운 날 급속 충전이 자꾸 끊겨요" else "비 오는 날 신호 대기할 때 부르르 떨려요") }, minLines = 2,
                supportingText = { Text(if (note.isBlank()) "언제 심한지, 이미 바꾼 부품이 있는지 적으면 원인 순위에 반영돼요" else found?.let { "'${it.title}' 로 볼게요" } ?: "아래에서 증상을 하나 고르거나 조금 더 적어 주세요") })
            if (note.isNotBlank()) Button(enabled = found != null, onClick = { DiagRunner.start(note = note) }) { Text("이 증상으로 진단") }
            (if (ev) EV_SYMPTOMS else SYMPTOMS).forEach { (g, ids) ->
                Text(g, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ids.mapNotNull { Kb.default.byId[it] }.forEach { f -> SuggestionChip(onClick = { DiagRunner.start(symptom = f.id, note = note) }, label = { Text(f.title) }) }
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
    Card(onClick, modifier, colors = CardDefaults.cardColors(containerColor = if (main) cs.primaryContainer else cs.surfaceContainer, contentColor = if (main) cs.onPrimaryContainer else cs.onSurface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(title, style = MaterialTheme.typography.titleMedium); Text(sub, style = MaterialTheme.typography.bodyMedium, color = if (main) cs.onPrimaryContainer else cs.onSurfaceVariant) }
    }
}

@Composable
private fun Warn(t: String) = Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer)) {
    Text(t, Modifier.fillMaxWidth().padding(16.dp), style = MaterialTheme.typography.bodyMedium)
}

// ─────────── 읽는 중 ───────────

@Composable
private fun ReadingPane(st: DiagRunner.State) {
    val scan by dev.semanti.scan.ScanRunner.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        CoachSeat("diag", Modifier.fillMaxWidth().padding(horizontal = sidePad))
        TableHead { HeadCell("차에서 읽는 것", Modifier.weight(1f)); HeadCell("결과", Modifier.weight(1.2f)) }
        st.steps.forEachIndexed { i, s ->
            val run = s.state == Collector.State.RUN
            TableRow(i, selected = run, minHeight = 56.dp) {
                Box(Modifier.width(col(40))) { when (s.state) {
                    Collector.State.RUN -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Collector.State.DONE -> Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.ok)
                    Collector.State.FAIL -> Icon(Icons.Outlined.ErrorOutline, null, tint = MaterialTheme.colorScheme.error)
                    else -> Icon(Icons.Outlined.RemoveCircleOutline, null, tint = MaterialTheme.colorScheme.outline)
                } }
                Text(s.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = if (run) FontWeight.Medium else null)
                Text(if (run && s.id == "codes" && scan.running) scan.step else s.result, Modifier.weight(1.2f), style = MaterialTheme.typography.bodyMedium, maxLines = 2)
            }
            Reveal(scan.frac.takeIf { run && s.id == "codes" && scan.running }) { Progress(it, Modifier.padding(horizontal = sidePad, vertical = 8.dp)) }
        }
        // 고장코드가 나오는 대로 보여 줘요(기다리는 동안 볼 것)
        val live = scan.live.filter { it.dtcs.isNotEmpty() }
        if (live.isNotEmpty()) {
            PaneTitle("지금까지 찾은 고장코드")
            live.flatMap { s -> s.dtcs.map { s to it } }.forEachIndexed { i, (s, d) -> TableRow(i) {
                Text(d.cell, Modifier.width(col(96)), fontWeight = FontWeight.Medium); Text(d.description, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(s.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
        }
        Text("시동이 꺼져 있으면 센서를 읽을 차례에 걸어 달라고 알려 드려요.", Modifier.padding(horizontal = sidePad, vertical = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ─────────── 문제 없음 ───────────

/** 엔진이 멈춘 채 잰 결과인지. 이때는 센서 판정을 거의 못 해요 */
private fun off(f: dev.semanti.scan.core.diag.Facts) = !f.running && f.kind != dev.semanti.scan.core.obd.EngineKind.EV && f.tesla == null

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NothingPane(st: DiagRunner.State) {
    val f = st.session?.facts
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Column(Modifier.padding(horizontal = EDGE, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (st.error ?: st.offline?.let { "$it." })?.let { Warn(it) }
                // 읽은 게 없으면 '이상 없음'이라고 하지 않아요
                Text(when { f == null || f.quiet -> "차에서 읽은 값이 없어요"; f.missed.isNotEmpty() -> "읽은 곳에는 고장코드가 없어요"; f.idle.isEmpty() -> "고장코드는 없어요"; f.odd.isNotEmpty() -> "고장코드는 없지만 살펴볼 값이 있어요"; f.usual.isNotEmpty() -> "고장코드는 없지만 평소와 달라진 값이 있어요"; off(f) -> "고장코드는 없어요"; else -> "고장코드도 벗어난 값도 없어요" }, style = MaterialTheme.typography.headlineSmall)
                Text(when { f == null || f.quiet -> "그래서 이상이 있는지 아직 알 수 없어요. 키 ON(시동)과 진단기를 확인하고 다시 측정하거나, 느껴지는 증상을 골라 주세요."
                    f.idle.isEmpty() -> "센서값은 읽지 못했어요. 시동을 걸고 다시 측정하거나, 느껴지는 증상을 골라 주세요."; f.odd.isNotEmpty() -> "아직 코드가 뜰 만큼은 아니에요. 증상이 있으면 아래에서 고르고, 없으면 며칠 뒤에 다시 재서 더 벌어지는지 보세요."
                    f.usual.isNotEmpty() -> "정상 범위 안이지만 ${if (f.usual.first().mine) "이 차가 멀쩡할 때와" else "같은 차종의 다른 차와"} 달라요. 증상이 있으면 아래에서 고르고, 없으면 며칠 뒤에 다시 재서 더 벌어지는지 보세요."; off(f) -> "시동을 끈 채 재서 연료·공기·점화 쪽 값은 아직 못 봤어요. 시동을 걸고 다시 측정하거나, 느껴지는 증상을 골라 주세요."; else -> "느껴지는 증상이 있으면 골라 주세요. 증상부터 원인을 좁혀요." }, Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodyLarge)
                if (f != null && f.missed.isNotEmpty()) Text("${f.missed.take(4).joinToString()}${if (f.missed.size > 4) " 등 ${f.missed.size}곳" else ""}의 고장코드는 끝까지 못 읽었어요. 여기에 고장이 있을 수 있으니 고장코드 화면에서 재검색해 보세요.", Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
                if (f != null && !f.idle.isEmpty()) f.odd.forEach { x -> Panel(Modifier.fillMaxWidth()) { Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(x.item, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); LevelText(x.level, Modifier) }
                    Text(x.evidence, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(x.detail, style = MaterialTheme.typography.bodyLarge)
                    val to = dev.semanti.scan.core.diag.Cluster.familyOf(x, f.kind); if (to != null) TextButton(onClick = { DiagRunner.look(to) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("이 값으로 원인 찾기") } else Spacer(Modifier.height(8.dp)) } } }
                f?.usual?.forEach { x -> Panel(Modifier.fillMaxWidth()) { Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(x.title, style = MaterialTheme.typography.titleMedium); Text(x.detail, Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    x.family?.let { to -> TextButton(onClick = { DiagRunner.look(to) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("이 값으로 원인 찾기") } } } } }
                if (f != null && f.usual.isNotEmpty()) TextButton(onClick = { DiagRunner.usualIsFine() }, Modifier.padding(bottom = 4.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("지금 값이 정상이에요 (새 평소 값으로 남기기)") }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SYMPTOMS.flatMap { it.second }.mapNotNull { Kb.default.byId[it] }.forEach { s -> SuggestionChip(onClick = { DiagRunner.start(symptom = s.id) }, label = { Text(s.title) }) }
                }
                f?.let { x -> if (dev.semanti.scan.core.diag.Usual.steady(x)) (if (dev.semanti.scan.core.diag.Usual.clean(x)) "이번 값을 이 차의 평소 값으로 남겨 뒀어요. 나중에 이상할 때 이 값과 견줘 볼게요." else null)
                    else if (x.running && x.kind != dev.semanti.scan.core.obd.EngineKind.EV && (x.coolant ?: 99.0) < 75) "엔진이 다 데워진 뒤 공회전에서 한 번 더 재면 이 차의 평소 값으로 남아요. 나중에 이상할 때 견줘 볼 수 있어요." else null
                }?.let { Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if (f != null && f.findings.isNotEmpty()) {
                TableHead { HeadCell("점검한 값", Modifier.weight(0.8f)); HeadCell("값", Modifier.weight(1f)); HeadCell("판정", Modifier.width(col(56))) }
                f.findings.filter { it.item != "진단 기준" }.forEachIndexed { i, x -> TableRow(i) { Text(x.item, Modifier.weight(0.8f)); Text(x.evidence, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); LevelText(x.level, Modifier.width(col(56))) } }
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
        if (s.problems.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = EDGE).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            s.problems.forEachIndexed { i, p -> PickChip(selected = p.id == v.problem.id, onClick = { DiagRunner.pick(p.id) }, label = { Text("${i + 1}. ${p.title}", maxLines = 1) }, modifier = Modifier.shown(p.id == v.problem.id)) }
        }
        st.error?.let { Column(Modifier.padding(horizontal = EDGE, vertical = 8.dp)) { Warn(it) } }
        st.offline?.let { Column(Modifier.padding(horizontal = EDGE)) { Notice("$it.", "통신 연결", false) { Ui.openSettings("link") } } }
        // 다른 문제를 고르면 맨 위부터 보여요
        Swap(st, v.problem.id, Modifier.weight(1f).fillMaxWidth(), Motion.fade()) { x -> val w = x.view ?: return@Swap
            if (twoPane) Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) { Head(x, w); Causes(w); Evidence(w) }
                Column(Modifier.weight(0.92f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(end = EDGE, top = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { Check(activity, x, w); Judge(x, w); Talk(x) }
            } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                val m = Modifier.padding(horizontal = EDGE)
                Head(x, w); Box(m) { Check(activity, x, w) }; Causes(w); Box(m.padding(top = 16.dp)) { Judge(x, w) }; Evidence(w); Box(m.padding(vertical = 16.dp)) { Talk(x) }
            }
        }
        AskBar(st)
    }
}

/** 묻고 답한 것 */
@Composable
internal fun Talk(st: DiagRunner.State) { if (st.chat.isNotEmpty() || st.aiBusy != null) Panel(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp)) { ChatLines(st) } } }

/** 문제 머리: 코드·운행 여부·먼저 볼 것 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Head(st: DiagRunner.State, v: ProblemView) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = EDGE, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(v.problem.title, style = MaterialTheme.typography.headlineSmall)
        if (v.problem.codes.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            v.problem.codes.distinctBy { it.code + it.system }.forEach { c -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(c.code, style = MaterialTheme.typography.titleMedium); Text(c.system, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant); StateTag(c.state) } }
        } else if (v.problem.fromSensors) Text("고장코드는 없지만 센서 값이 벗어나 있어요", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        st.session?.kb?.drive(v.problem.families.map { it.id })?.let { d ->
            val (bg, fg) = when (d.level) { "stop" -> cs.error to cs.onError; "soon" -> cs.tertiaryContainer to cs.onTertiaryContainer; else -> cs.okContainer to cs.onOkContainer }
            Row(verticalAlignment = Alignment.Top) {
                Tag(d.label, bg, fg)
                Text(d.text, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium)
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
    // 아주 좁은 폰이나 큰 글씨에서는 의심 정도를 이름 아래로 내려서 부품 이름이 낱말 가운데서 끊기지 않게 해요
    val stack = stackRows || androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 350
    if (!stack) TableHead { HeadCell("", Modifier.width(28.dp)); HeadCell("의심 원인", Modifier.weight(1f)); HeadCell("의심 정도", Modifier.width(col(128))) }
    v.shown.forEachIndexed { i, c -> androidx.compose.runtime.key(c.key) {
        Column(Modifier.slideToPlace(i).fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().clickable { open = if (open == c.key) null else c.key }.heightIn(min = 64.dp).padding(horizontal = sidePad, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${i + 1}", Modifier.width(28.dp), style = MaterialTheme.typography.titleMedium, color = if (i == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f).padding(end = 8.dp)) { Text(term(c.name), style = MaterialTheme.typography.bodyLarge, fontWeight = if (i == 0) FontWeight.Medium else null); Text("${c.part} · ${c.kind}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); if (stack) Meter(c, max, Modifier.fillMaxWidth().padding(top = 8.dp)) }
            if (!stack) Meter(c, max, Modifier.width(col(128)))
        }
        Reveal(open == c.key) { Why(c, v) }
        HorizontalDivider(Modifier.padding(horizontal = sidePad))
        }
    } }
    val rest = v.candidates.drop(v.shown.size)
    if (rest.isNotEmpty()) Text("가능성 낮음: " + rest.take(8).joinToString(" · ") { it.name.substringBefore('(').trim() } + if (rest.size > 8) " 외 ${rest.size - 8}" else "", Modifier.padding(horizontal = sidePad, vertical = 12.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Meter(c: Candidate, max: Double, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val col = when { c.confirmed -> cs.primary; c.ruledOut -> cs.outline; c.p >= 0.18 -> cs.primary; else -> cs.outline }
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(c.level, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = col, fontWeight = FontWeight.Medium); Text("${c.pct}%", style = MaterialTheme.typography.labelLarge) }
        val p by androidx.compose.animation.core.animateFloatAsState((c.p / max).toFloat().coerceIn(0.04f, 1f), androidx.compose.animation.core.tween(350, easing = Motion.Standard), label = "meter")
        LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth().padding(top = 4.dp), color = col, trackColor = cs.surfaceContainerHighest, drawStopIndicator = {})
    }
}

@Composable
private fun Why(c: Candidate, v: ProblemView) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(start = sidePad + 28.dp, end = sidePad, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (c.why.isNotBlank()) Text(c.why, style = MaterialTheme.typography.bodyMedium)
        c.reasons.filter { kotlin.math.abs(it.weight) >= 0.3 }.take(6).forEach { r ->
            // 더하기는 의심을 키운 근거, 빼기는 줄인 근거
            Row { Icon(if (r.weight > 0) Icons.Filled.AddCircle else Icons.Filled.RemoveCircle, if (r.weight > 0) "의심을 키움" else "의심을 줄임", Modifier.padding(end = 8.dp, top = 1.dp).size(20.dp), tint = if (r.weight > 0) cs.error else cs.outline); Text(r.text, style = MaterialTheme.typography.bodyMedium) }
        }
        Labeled("확인", c.how, MaterialTheme.typography.bodyMedium); Labeled("조치", c.fix, MaterialTheme.typography.bodyMedium); Workshop(c.id, Modifier.padding(start = 60.dp))
        // 이 원인을 다룬 수첩: 헛교환하기 쉬운 것만 바로 보이고, 나머지는 눌러서 띄워요
        val note = remember(c.id) { dev.semanti.scan.core.diag.Craft.default.byCause(c.id, dev.semanti.scan.core.obd.EngineKind.current).firstOrNull() }
        if (note != null) { Labeled("주의", note.trap, MaterialTheme.typography.bodyMedium); NoteLinks(listOf(note.title), Modifier.padding(start = 60.dp)) }
        // 다른 데서 이미 갈고 온 부품: 그 부품은 뒤로 미루고 배선·제어기를 앞으로 당겨요
        val swap = remember(c.key) { dev.semanti.scan.core.diag.Kb.default.test(Replaced.ID + c.key) }
        if (swap != null && v.done.none { it.first.id == swap.id }) { var ask by remember(c.key) { mutableStateOf(false) }
            TextButton(onClick = { ask = !ask }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) { Text("이미 바꾸거나 고쳐 봤어요") }
            Reveal(ask) { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { swap.outcomes.forEach { o -> Choice(o.label, Modifier.fillMaxWidth()) { DiagRunner.answer(swap, o.key) } } } }
        }
    }
}

/** 차 주인이 직접 하면 안 되는 작업이면 한 줄로. 현장용어를 켠 사람은 정비사라서 보여 주지 않아요 */
@Composable
private fun Workshop(id: String, modifier: Modifier) { if (!Ui.shopTerms.value) dev.semanti.scan.core.diag.Limits.workshopNote(id, dev.semanti.scan.core.obd.EngineKind.current)?.let { Text(it, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }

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
    // 제목만이 아니라 질문과 첫 답까지(320dp) 보이게요. 창이 그보다 낮으면 제목을 맨 위에 맞춰요
    val part = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.geometry.Rect(0f, 0f, 1f, 320.dp.toPx()) }
    LaunchedEffect(v.done.size, pick, m == null) { if (seen[0]) here.bringIntoView(part) else seen[0] = true }
    val cur = v.tests.firstOrNull { it.test.id == pick } ?: v.tests.firstOrNull()
    Panel(Modifier.fillMaxWidth()) {
        Box(Modifier.bringIntoViewRequester(here)) { PaneTitle(if (m != null) "재는 중" else if (v.settled) "결론" else "다음 확인") }
        // 답하면 카드가 다음 확인으로 바뀌어요. 이전 질문이 사라진 다음 새 질문이 나타나서 다른 질문인 줄 알 수 있어요
        Swap(Triple(st, v, cur), if (m != null) "재기 ${m.test.id}" else if (v.settled && pick == null) "결론" else "확인 ${cur?.test?.id}") { (x, w, t) ->
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                x.measuring?.let { Measuring(activity, it); return@Column }
                if (w.settled) {
                    Text(w.top.name + (if (w.top.confirmed) " — 원인으로 확인됐어요" else " — 거의 확실해요"), style = MaterialTheme.typography.titleMedium)
                    if (!w.top.confirmed) Labeled("확인", w.top.how)
                    Labeled("조치", w.top.fix); Workshop(w.top.id, Modifier.padding(start = 60.dp)); Labeled("고친 뒤", w.top.after)
                    Text("소거하고 다시 검색해서 코드가 안 돌아오는지도 보세요. '정비 기록'을 누르면 지금 내용이 채워져요.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = { Ui.openScan() }) { Text("고장코드 화면") }
                }
                if (t == null) { if (!w.settled) Text("앱이 아는 확인은 다 했어요. 순위 위에서부터 부품을 확인하고, 정비지침서의 코드별 점검 절차를 따라가세요.", style = MaterialTheme.typography.bodyLarge); return@Column }
                if (w.settled && pick == null) { TextButton(onClick = { pick = t.test.id }) { Text("더 확인하기") }; Done(w); return@Column }
                TestCard(activity, t)
                if (w.tests.size > 1) Column {
                    TextButton(onClick = { others = !others }) { Icon(if (others) Icons.Outlined.UnfoldLess else Icons.Outlined.UnfoldMore, null); Spacer(Modifier.width(8.dp)); Text("다른 확인 ${w.tests.size - 1}가지") }
                    Reveal(others) { Column { w.tests.filter { it.test.id != t.test.id }.take(8).forEachIndexed { i, o -> TableRow(i, onClick = { pick = o.test.id; others = false }) {
                        Text(o.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(if (o.test.auto) "앱이 재요" else cost(o.test.cost), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } } } }
                }
                // 가끔 나거나 힘을 쓸 때만 나는 고장: 달리면서 그 순간을 잡는 게 빨라요
                x.session?.let { s -> dev.semanti.scan.core.diag.Trip.advice(w, s.facts) }?.let { why -> Column { HorizontalDivider(Modifier.padding(bottom = 12.dp)); Text(why, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { Ui.openTool("trip") }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) { Icon(Icons.Outlined.DirectionsCar, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("시운전 감시로 잡기") } } }
                Done(w)
            }
        }
    }
}

/** 짧은 이름표와 한 문단 */
@Composable
private fun Labeled(name: String, text: String, style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyLarge) = Row {
    Text(name, Modifier.width(col(60)).padding(top = 1.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(term(text), Modifier.weight(1f), style = style)
}

private fun cost(c: Int) = when (c) { 1 -> "바로"; 2 -> "공구 조금"; 3 -> "장비 필요"; else -> "큰 작업" }

@Composable
private fun TestCard(activity: MainActivity, t: NextTest) {
    val cs = MaterialTheme.colorScheme
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    Text(t.title, style = MaterialTheme.typography.titleMedium)
    Text(term(t.test.how), style = MaterialTheme.typography.bodyLarge)
    if (t.splits.isNotBlank()) Text("갈리는 원인: ${t.splits}", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
    if (t.test.auto) {
        val block = Measure.blocked(t.test, conn.connected, dev.semanti.scan.core.obd.EngineKind.current)
        if (block != null) Text(block, color = cs.error, style = MaterialTheme.typography.bodyMedium)
        Button(enabled = block == null, onClick = { again(activity, t.test, t.title) }) { Text("측정 시작") }
        if (block == null && t.test.special != "resample") Text("할 일을 하나씩 말로 알려 드려요.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        Text("직접 확인했다면 결과를 고르세요", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
    }
    t.test.outcomes.filter { !(t.test.auto && it.effects.isEmpty()) }.forEach { o ->
        Choice(term(o.label), Modifier.fillMaxWidth()) { DiagRunner.answer(t.test, o.key) }
    }
}

@Composable
private fun Measuring(activity: MainActivity, m: DiagRunner.Measuring) {
    val cs = MaterialTheme.colorScheme; val now by dev.semanti.scan.Guiding.now.collectAsStateWithLifecycle()
    Text(m.title, style = MaterialTheme.typography.titleMedium)
    if (m.fail != null) {
        Text(m.fail, color = cs.error, style = MaterialTheme.typography.bodyLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(onClick = { again(activity, m.test, m.title) }) { Text("다시 재기") }; OutlinedButton(onClick = { DiagRunner.stopMeasure() }) { Text("닫기") } }
        return
    }
    CoachSeat("diag", Modifier.fillMaxWidth())
    // 첫 안내가 나오기 전(차에 무엇이 있는지 보는 동안)
    if (now?.session?.seat != "diag") { Text(term(m.test.how), style = MaterialTheme.typography.bodyLarge); androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth()); OutlinedButton(onClick = { DiagRunner.stopMeasure() }) { Text("멈추기") } }
}
/** 소리를 듣는 시험이면 마이크 허락부터 받고 재요 */
internal fun again(activity: MainActivity, t: dev.semanti.scan.core.diag.DiagTest, title: String) { if (Measure.needsCapture(t)) activity.withMic { DiagRunner.measure(t, title) } else DiagRunner.measure(t, title) }

/** 구독이 있어야 재는 시험인지. 이 판에는 구독이 없어요 */
internal fun paidTest(t: dev.semanti.scan.core.diag.DiagTest) = false
/** AI 가 쓴 글이라는 표시 */
@Composable
internal fun OpinionMark(op: dev.semanti.scan.core.diag.Opinion, v: ProblemView) = Text("생성형 AI 가 쓴 글이에요. 틀릴 수 있어요 · ${op.model}", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Done(v: ProblemView) {
    if (v.done.isEmpty()) return
    Text("확인한 것", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    v.done.forEachIndexed { i, (t, o) -> Row { Text("${i + 1}", Modifier.width(24.dp), color = MaterialTheme.colorScheme.primary); Text("${t.title} → ${o.label}" + v.doneDetail[i].let { if (it.isBlank()) "" else " ($it)" }, style = MaterialTheme.typography.bodyMedium) } }
}

// ─────────── 판단(규칙 또는 AI 소견) ───────────

@Composable
private fun Judge(st: DiagRunner.State, v: ProblemView) {
    val ctx = LocalContext.current; val cs = MaterialTheme.colorScheme
    val op = st.opinions[v.problem.id]; val ai = remember(st.phase, st.aiBusy) { AiEngine.current(ctx) }
    Panel(Modifier.fillMaxWidth().animateContentSize(androidx.compose.animation.core.tween(250, easing = Motion.Standard))) {
    PaneTitle(op?.let { "AI 소견 · ${it.model}" } ?: "판단") {
        if (st.aiBusy == null && ai != null && ai.smart >= 3) TextButton(onClick = { DiagRunner.opinion() }) { Text(if (op == null) "AI 소견 받기" else "다시 판단") }
    }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(term(op?.summary?.ifBlank { null } ?: Advisor.plain(st.session!!, v)), style = MaterialTheme.typography.bodyLarge)
        op?.picks?.forEachIndexed { i, (k, why) -> v.candidates.firstOrNull { it.key == k }?.let { c -> Row { Text("${i + 1}", Modifier.width(24.dp), color = cs.primary, fontWeight = FontWeight.Medium); Column { Text(c.name, fontWeight = FontWeight.Medium); Text(why, style = MaterialTheme.typography.bodyMedium) } } } }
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
    // 답이 창보다 길면 끝이 아니라 물은 말과 첫 줄부터 보이게 해요
    var tall by remember { androidx.compose.runtime.mutableIntStateOf(0) }; val most = with(androidx.compose.ui.platform.LocalDensity.current) { (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp - 320.dp).coerceAtLeast(120.dp).toPx() }
    LaunchedEffect(st.chat.lastOrNull(), st.aiBusy != null, st.aiPartial.length / 160) {
        val now = st.chat.lastOrNull()
        if (now !== DiagRunner.shownLine || (st.aiBusy != null && now?.mine == true)) {
            // 답의 높이는 조금 뒤에 정해져서, 정해지는 대로 다시 맞춰요
            kotlinx.coroutines.withTimeoutOrNull(700) { androidx.compose.runtime.snapshotFlow { tall }.collectLatest { h -> if (h > 0) last.bringIntoView(androidx.compose.ui.geometry.Rect(0f, 0f, 1f, minOf(h.toFloat(), most))) } }; DiagRunner.shownLine = now }
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        lines.take(from).forEach { ChatLine(it, st) }
        Column(Modifier.fillMaxWidth().bringIntoViewRequester(last).onSizeChanged { tall = it.height }.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            lines.drop(from).forEach { ChatLine(it, st) }
            st.aiBusy?.let { b ->
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(st.aiSince) { while (true) { now = System.currentTimeMillis(); delay(500) } }
                Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Text("$b · ${(now - st.aiSince).coerceAtLeast(0) / 1000}초", Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium); TextButton(onClick = { DiagRunner.stopAi() }) { Text("멈추기") } }
                if (st.aiPartial.isNotBlank() && !st.aiPartial.trimStart().startsWith("{")) Markdown(st.aiPartial)
            }
        }
    }
}

@Composable
private fun ColumnScope.ChatLine(l: DiagRunner.Line, st: DiagRunner.State) {
    val cs = MaterialTheme.colorScheme; val scope = rememberCoroutineScope(); val ctx = LocalContext.current
    if (l.mine) l.photo?.let { PhotoThumb(it, Modifier.align(Alignment.End)) }
    if (l.mine) Surface(color = cs.secondaryContainer, contentColor = cs.onSecondaryContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.align(Alignment.End)) { Text(l.text, Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) }
    else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        l.read?.let { r -> if (r.rows.isNotEmpty()) Column(Modifier.fillMaxWidth()) {
            TableHead { HeadCell(r.title, Modifier.weight(0.8f)); HeadCell("방금 읽은 값", Modifier.weight(1.1f)); HeadCell("판정", Modifier.width(col(48))) }
            r.rows.take(12).forEachIndexed { i, x -> TableRow(i, minHeight = 38.dp) { Text(x.name, Modifier.weight(0.8f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium); Column(Modifier.weight(1.1f)) { if (x.value.isNotBlank()) Text(x.value, style = MaterialTheme.typography.bodyMedium)
                if (x.note.isNotBlank()) Text(x.note, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }; LevelText(x.level.takeIf { it != Level.INFO }, Modifier.width(col(48))) } }
        } }
        Markdown(l.text)
        if (!Ui.easy) NoteLinks(l.notes)
        // 사진이 가리키는 결과는 제안일 뿐이에요. 눌러야 확인한 것으로 들어가요
        l.pick?.let { p -> if (DiagRunner.canPick(p, st.view)) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { if (!p.first.startsWith(Replaced.ID)) Text("사진으로는 이 결과에 가까워 보여요. 맞으면 누르세요.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant); Choice(p.third, Modifier.fillMaxWidth()) { DiagRunner.takePick(p) } } }
        if (l.odd.isNotEmpty()) Text("읽은 값에 없는 숫자예요: ${l.odd.take(4).joinToString()} — 믿기 전에 확인하세요", style = MaterialTheme.typography.bodySmall, color = cs.error)
        val speaking by dev.semanti.scan.Voice.state.collectAsStateWithLifecycle()
        if (l.pick?.first?.startsWith(Replaced.ID) != true) TextButton(onClick = { if (speaking.speaking) dev.semanti.scan.Voice.hush() else dev.semanti.scan.Voice.say(l.text) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) { Icon(if (speaking.speaking) Icons.Outlined.Stop else Icons.AutoMirrored.Outlined.VolumeUp, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(if (speaking.speaking) "그만 읽기" else "읽어 주기") }
        if (l.model.isNotBlank()) Text("AI 가 쓴 답 · 틀릴 수 있어요 · ${l.model} · ${"%.0f".format(l.seconds)}초", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        l.go?.let { (label, to) -> OutlinedButton(onClick = { when {
            to == "scan" -> Ui.openScan(); to == "symptoms" -> easySymptoms(); to == "map" -> findShop(ctx); to.startsWith("settings:") -> Ui.openSettings(to.removePrefix("settings:")); to.startsWith("diag:") -> DiagRunner.start(symptom = to.removePrefix("diag:").ifBlank { null }); to.startsWith("tool:") -> Ui.openTool(to.removePrefix("tool:")); to == "connect" -> scope.launch { withContext(Dispatchers.IO) { AppGraph.connect(false) } } } }) { Text(label) } }
    }
}

@Composable
internal fun AskBar(st: DiagRunner.State) {
    var input by rememberSaveable { mutableStateOf("") }
    fun send() { val q = input.trim(); if (q.isNotEmpty()) { input = ""; DiagRunner.ask(q) } }
    val ctx = LocalContext.current; val voice by dev.semanti.scan.Voice.state.collectAsStateWithLifecycle()
    // 말로 물은 것은 답도 말로 읽어 줘요
    fun hear() = dev.semanti.scan.Voice.listen { t -> if (!DiagRunner.ask(t, aloud = true)) Ui.snack("지금 쓰는 답을 마치면 이어서 답할게요") }
    val mic = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok -> if (ok) hear() else Ui.snack("마이크 권한이 있어야 말을 들을 수 있어요") }
    val photo = rememberPhotoAsk { if (!DiagRunner.askPhoto(it, input.trim())) Ui.snack("지금 쓰는 답을 마치면 사진을 볼게요"); input = "" }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { dev.semanti.scan.Voice.cancel() } }
    Column {
    Reveal(voice.listening) { Listening(voice) }
    if (voice.askOut) AlertDialog(onDismissRequest = { dev.semanti.scan.Voice.cancel() }, title = { Text("말소리를 밖으로 보내도 될까요?") },
        text = { Text("이 기기는 한국어를 기기 안에서 알아듣지 못해요. 계속하면 말소리가 이 기기의 음성 서비스(보통 구글)로 가서 글로 바뀌어요. 앱은 소리를 저장하지 않아요. 한 번 허락하면 다음부터는 묻지 않아요.") },
        confirmButton = { Button(onClick = { dev.semanti.scan.Voice.allowOut() }) { Text("계속") } }, dismissButton = { TextButton(onClick = { dev.semanti.scan.Voice.cancel() }) { Text("취소") } })
    Reveal(voice.error) { e -> Row(Modifier.fillMaxWidth().padding(horizontal = EDGE), verticalAlignment = Alignment.CenterVertically) { Text(e, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error); TextButton(onClick = { dev.semanti.scan.Voice.clearError() }) { Text("닫기") } } }
    Row(Modifier.fillMaxWidth().padding(horizontal = EDGE, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val cs = MaterialTheme.colorScheme
        // 머티리얼 3 검색 바와 같은 모양(둥근 끝, surfaceContainerHigh)
        TextField(input, { input = it }, modifier = Modifier.weight(1f), placeholder = { Text(if (Ui.easy) (if (st.view != null) "이대로 타도 돼요?" else "경고등이 켜졌는데 타도 돼요?") else if (st.view != null) "이 차에 대해 묻기" else if (dev.semanti.scan.TeslaRunner.active) "배터리 괜찮아? · BMS_a035 뭐야?" else "배터리 괜찮아? · P0171 뭐야?", maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true, enabled = st.aiBusy == null, shape = CircleShape,
            colors = TextFieldDefaults.colors(focusedContainerColor = cs.surfaceContainerHigh, unfocusedContainerColor = cs.surfaceContainerHigh, disabledContainerColor = cs.surfaceContainerHigh, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent),
            trailingIcon = { Row(Modifier.padding(end = 4.dp)) {
                photo()
                if (input.isBlank()) IconButton(onClick = { if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) hear() else mic.launch(android.Manifest.permission.RECORD_AUDIO) }, enabled = st.aiBusy == null && !voice.listening) { Icon(Icons.Outlined.Mic, "말로 묻기") }
                else IconButton(onClick = { send() }, enabled = st.aiBusy == null) { Icon(Icons.AutoMirrored.Outlined.Send, "보내기") }
            } },
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Send), keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { send() }))
    }
    }
}

/** 듣는 중: 알아들은 말이 바로 보이고, 다 말했으면 눌러요(가만히 있으면 저절로 끝나요) */
@Composable
private fun Listening(v: dev.semanti.scan.Voice.State) = Panel(Modifier.fillMaxWidth().padding(horizontal = EDGE)) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(v.partial.ifBlank { "듣고 있어요. 차에 대해 물어보세요" }, style = MaterialTheme.typography.titleMedium, color = if (v.partial.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
    val l by androidx.compose.animation.core.animateFloatAsState(v.level, label = "voice"); LinearProgressIndicator(progress = { l }, Modifier.fillMaxWidth(), drawStopIndicator = {})
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(onClick = { dev.semanti.scan.Voice.enough() }, enabled = v.partial.isNotBlank()) { Text("다 말했어요") }; TextButton(onClick = { dev.semanti.scan.Voice.cancel() }) { Text("취소") } }
} }

/** 앱을 떠나는 글이라 AI 가 썼으면 글 안에 적어요(인공지능기본법의 표시) */
private const val BY_AI = "\n\n(생성형 AI 가 초안을 쓴 글이에요)"

@Composable
private fun CustomerDialog(activity: MainActivity, text: String, by: String) {
    var t by remember(text) { mutableStateOf(if (by.isBlank()) text else text + BY_AI) }
    AlertDialog(onDismissRequest = { DiagRunner.closeCustomer() }, properties = STAY, title = { Text("손님에게 보낼 설명") },
        text = { OutlinedTextField(t, { t = it }, visualTransformation = KoWrap, modifier = Modifier.typed(t).fillMaxWidth().heightIn(min = 160.dp)) },
        confirmButton = { Button(onClick = { activity.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, t), "보내기")); DiagRunner.closeCustomer() }) { Text("보내기") } },
        dismissButton = { TextButton(onClick = { activity.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("설명", t)); DiagRunner.closeCustomer() }) { Text("복사") } })
}

