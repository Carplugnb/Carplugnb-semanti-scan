package dev.semanti.scan.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.Healing
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.DiagRunner
import dev.semanti.scan.ScanRunner
import dev.semanti.scan.core.diag.Collector
import dev.semanti.scan.core.diag.DiagSession
import dev.semanti.scan.core.diag.Kb
import dev.semanti.scan.core.diag.Measure
import dev.semanti.scan.core.diag.Plain
import dev.semanti.scan.core.diag.ProblemView
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.EngineKind
import java.util.Date

/*
 * 일반인용 '내 차 점검': 증상 고르기 → 차 읽기 → 지금 타도 되는지 · 무엇이 문제인지 · 해 볼 일 · 정비소에 할 말.
 * 진단은 DiagRunner 하나를 전문가용과 같이 써서, 쓰는 방식을 바꿔도 결과가 그대로 이어져요.
 */

@Composable
fun EasyCheck(activity: MainActivity) {
    val st by DiagRunner.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Swap(st, st.phase, Modifier.weight(1f).fillMaxWidth(), Motion.fade()) { s -> when (s.phase) { DiagRunner.Phase.IDLE -> EasyStart(s); DiagRunner.Phase.READING -> EasyReading(s); DiagRunner.Phase.RESULT -> EasyResult(activity, s) } }
        FunctionKeys(when (st.phase) {
            DiagRunner.Phase.IDLE -> listOf(FKey("차 전체 점검", Icons.Outlined.FactCheck, main = true) { DiagRunner.start() }, FKey("지난 점검", Icons.Outlined.History) { Ui.openTool("history") })
            DiagRunner.Phase.READING -> listOf(FKey("그만 읽기", Icons.Outlined.SkipNext) { DiagRunner.skip() })
            else -> listOf(
                FKey("결과 보내기", Icons.Outlined.Share, main = true, enabled = st.session != null) { st.session?.let { share(activity, it, st.id) } },
                FKey("다시 점검", Icons.Outlined.Refresh, enabled = st.measuring == null) { AppGraph.lastReport.value = null; DiagRunner.start(symptom = st.session?.facts?.symptom, note = st.session?.facts?.note ?: "") },
                FKey("정비소 찾기", Icons.Outlined.Place) { findShop(activity) },
                FKey("증상 고르기", Icons.Outlined.Healing) { DiagRunner.reset() },
            )
        })
    }
}

/** 지도 앱에서 가까운 정비소를 찾아요. 어디에 있는지는 지도 앱만 알아요 */
internal fun findShop(ctx: android.content.Context) = openOut(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode("자동차 정비소"))), "지도 앱을 열지 못했어요")

/** 정비사에게 보여 주거나 가족에게 보낼 글 */
private fun share(activity: MainActivity, s: DiagSession, at: Long) {
    val v = AppGraph.currentVehicle.value; val text = (if (DemoResult) "(데모 차량으로 해 본 결과예요)\n" else "") + Plain.default.shopNote(s, s.facts.vehicle, s.facts.mileageKm ?: v?.mileageKm, DAY.format(Date(at)))
    activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "점검 결과 보내기"))
}

// ─────────── 시작: 증상 고르기 ───────────

private val GROUP = mapOf("엔진·힘" to "엔진과 힘", "온도·연기" to "온도와 연기", "제동·하체" to "브레이크와 바퀴", "전원·충전" to "전원과 충전", "힘·거리" to "힘과 거리", "온도·공조" to "온도와 에어컨")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EasyStart(st: DiagRunner.State) {
    val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography; val p = Plain.default
    var note by rememberSaveable { mutableStateOf("") }
    val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle(); val kind = DiagRunner.kindOf(veh)
    val found = remember(note, kind) { if (note.isBlank()) null else dev.semanti.scan.core.diag.Router.symptomOf(note, kind = kind) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = EDGE, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            st.error?.let { Notice(it, "진단기 연결", true) { Ui.openSettings("link") } }
            Text("어떤 점이 이상한가요?", style = ty.headlineSmall)
            Text("고르면 그 증상부터 봐요. 딱히 없으면 아래 '차 전체 점검'을 누르세요.", style = ty.bodyLarge, color = cs.onSurfaceVariant)
            symptomGroups(kind).forEach { (g, ids) ->
                Text(GROUP[g] ?: g, Modifier.padding(top = 8.dp), style = ty.titleSmall, color = cs.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { ids.filter { it in Kb.default.byId }.forEach { id -> SuggestionChip(onClick = { DiagRunner.start(symptom = id, note = note) }, label = { Text(p.symptom(id)?.title ?: Kb.default.byId[id]!!.title) }) } }
            }
            OutlinedTextField(note, { note = it.take(200) }, modifier = Modifier.typed(note).fillMaxWidth().padding(top = 8.dp), visualTransformation = KoWrap, label = { Text("직접 적기") },
                placeholder = { Text(if (kind == EngineKind.EV) "추운 날 급속 충전이 자꾸 끊겨요" else "비 오는 날 신호 대기할 때 부르르 떨려요") }, minLines = 2,
                supportingText = { Text(if (note.isBlank()) "언제 심한지, 최근에 바꾼 것이 있는지 적으면 더 잘 찾아요" else found?.let { "'${p.symptom(it.id)?.title ?: it.title}'로 볼게요" } ?: "위에서 증상을 하나 고르거나 조금 더 적어 주세요") })
            if (note.isNotBlank()) Button(enabled = found != null, onClick = { DiagRunner.start(note = note) }) { Text("이 증상으로 점검") }
            Talk(st)
        }
        AskBar(st)
    }
}

// ─────────── 읽는 중 ───────────

@Composable
private fun EasyReading(st: DiagRunner.State) {
    val scan by ScanRunner.state.collectAsStateWithLifecycle(); val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography; val p = Plain.default
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = EDGE, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        CoachSeat("diag", Modifier.fillMaxWidth())
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Text("차를 읽고 있어요", style = ty.headlineSmall); Text("1~2분쯤 걸려요. 시동을 걸어야 할 때가 되면 화면과 말로 알려 드려요.", style = ty.bodyLarge, color = cs.onSurfaceVariant) }
        Column { st.steps.forEachIndexed { i, s ->
            val run = s.state == Collector.State.RUN; val reading = run && s.id == "codes" && scan.running
            TableRowFlat(i) {
                Box(Modifier.size(24.dp)) { when (s.state) {
                    Collector.State.RUN -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Collector.State.DONE -> Icon(Icons.Outlined.CheckCircle, null, tint = cs.ok)
                    Collector.State.FAIL -> Icon(Icons.Outlined.ErrorOutline, null, tint = cs.error)
                    else -> Icon(if (st.steps.drop(i + 1).any { it.state != Collector.State.SKIP }) Icons.Outlined.RemoveCircleOutline else Icons.Outlined.RadioButtonUnchecked, null, tint = cs.outline)
                } }
                Text(p.step(s.id, s.title), Modifier.weight(1f).padding(start = 16.dp), style = ty.bodyLarge, fontWeight = if (run) FontWeight.Medium else null)
                if (reading) Text("${(scan.frac * 100).toInt()}%", style = ty.labelLarge, color = cs.onSurfaceVariant)
            }
            Reveal(scan.frac.takeIf { reading }) { Progress(it, Modifier.padding(vertical = 8.dp)) }
        } }
        val n = scan.live.sumOf { it.dtcs.size }
        if (n > 0) Text("지금까지 고장 기록 ${n}개를 찾았어요. 다 읽으면 무슨 뜻인지 알려 드릴게요.", style = ty.bodyLarge)
    }
}
/** 여백을 이미 준 곳에 놓는 한 줄 */
@Composable
private fun TableRowFlat(i: Int, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) = Column { Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, content = content); HorizontalDivider() }

// ─────────── 결과 ───────────

@Composable
private fun EasyResult(activity: MainActivity, st: DiagRunner.State) {
    val s = st.session ?: return; val p = Plain.default; val r = remember(s) { p.report(s) }; val wide = twoPane
    // 지나간 고장만 있으면 고른 문제가 없어요
    val at = st.view?.problem?.id; val sel = r.cards.firstOrNull { it.id == at } ?: r.cards.firstOrNull()
    val main: @Composable ColumnScope.() -> Unit = {
        st.error?.let { Notice(it, "진단기 연결", true) { Ui.openSettings("link") } }
        st.offline?.let { Notice("$it.", "진단기 연결", false) { Ui.openSettings("link") } }
        if (DemoResult) Notice("데모 차량의 결과예요. 내 차를 보려면 진단기를 골라 주세요.", "진단기 고르기", false) { Ui.openSettings("link") }
        StatusCard(r.urgency, r.title, r.text.trimEnd('.') + ".", Modifier.padding(top = 16.dp)) { if ("깜빡" !in r.text) Text(Plain.WATCH, style = MaterialTheme.typography.bodyMedium) }
        if (r.cards.isNotEmpty()) Title(if (r.cards.size > 1) "찾은 문제 ${r.cards.size}가지" else "찾은 문제")
        r.cards.forEach { c -> androidx.compose.runtime.key(c.id) { Found(c, open = c.id == sel?.id, many = r.cards.size > 1, said = r.text, mine = s.facts.symptom != null && s.facts.symptom in c.id.split('+')) { if (!wide) s.view(c.id).let { v -> Details(activity, st, s, v, c) } } } }
        Rest(s, r)
    }
    Column(Modifier.fillMaxSize()) {
        if (wide) Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = EDGE), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 16.dp), content = main)
            Column(Modifier.weight(0.92f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                sel?.let { c -> Swap(st, c.id, Modifier.fillMaxWidth(), Motion.fade()) { x -> x.session?.let { n -> val k = remember(n, c.id) { p.card(n, n.view(c.id)) }; Panel(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp)) { Text(k.title, style = MaterialTheme.typography.titleLarge); Details(activity, x, n, n.view(c.id), k) } } } } }
                Talk(st)
            }
        } else Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = EDGE).padding(bottom = 16.dp)) { main(); Box(Modifier.padding(top = 16.dp)) { Talk(st) } }
        AskBar(st)
    }
}

@Composable
private fun Title(t: String) = Text(t, Modifier.padding(top = 24.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium)
@Composable
private fun Small(t: String) = Text(t, Modifier.padding(top = 20.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

/** 문제 하나. 여럿이면 고른 것만 펼쳐요 */
@Composable
private fun Found(c: Plain.Card, open: Boolean, many: Boolean, said: String, /** 고른 증상인지 */ mine: Boolean, details: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography; val wide = twoPane; val on = open && many && wide
    Card(Modifier.fillMaxWidth().padding(bottom = 8.dp), colors = CardDefaults.cardColors(containerColor = if (on) cs.secondaryContainer else cs.surfaceContainer, contentColor = if (on) cs.onSecondaryContainer else cs.onSurface)) {
        Column((if (many) Modifier.clickable { DiagRunner.pick(c.id) } else Modifier).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (mine && many) Text("고르신 증상", style = ty.labelLarge, color = cs.primary)
            Row(verticalAlignment = Alignment.CenterVertically) { Text(c.title, Modifier.weight(1f).padding(end = 8.dp), style = ty.titleLarge); UrgencyTag(c.urgency)
                if (many && !wide) Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.padding(start = 8.dp)) }
            Text(c.text + ".", style = ty.bodyLarge)
            if (c.ride != said) Text(c.ride + ".", style = ty.bodyMedium, color = if (on) cs.onSecondaryContainer else cs.onSurfaceVariant)
            c.note?.let { Text("$it.", style = ty.bodyMedium, color = if (on) cs.onSecondaryContainer else cs.onSurfaceVariant) }
        }
        if (!wide) Reveal(open) { Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) { details() } }
    }
}

/** 고른 문제의 자세한 것: 의심되는 곳 → 해 볼 일 → 확인 → 정비소에 할 말 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Details(activity: MainActivity, st: DiagRunner.State, s: DiagSession, v: ProblemView, c: Plain.Card) = Column(Modifier.fillMaxWidth()) {
    val p = Plain.default; val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography; val ctx = LocalContext.current
    if (c.suspects.isNotEmpty()) { Small(if (c.settled) "원인" else "의심되는 곳")
        c.suspects.forEach { x -> Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) { Text(x.part.name, style = ty.titleMedium); Text("${x.level} · ${x.part.sizeWord}", style = ty.bodyMedium, color = cs.onSurfaceVariant) }
            Text(x.part.text + "." + (if (x.workshop != null) " 정비업소에서만 고칠 수 있는 곳이에요." else ""), style = ty.bodyLarge)
        } } }
    if (c.tries.isNotEmpty()) { Small("직접 해 볼 수 있는 일")
        c.tries.forEach { t -> Column(Modifier.padding(vertical = 4.dp)) { Text(t.text + ".", style = ty.bodyLarge)
            t.go?.let { g -> TextButton(onClick = { Ui.openTool(g) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text(if (g == "recall") "리콜 확인하기" else "배터리 점검하기") } } } } }
    Checks(activity, st, v)
    st.opinions[v.problem.id]?.takeIf { it.summary.isNotBlank() }?.let { op -> Small("AI 설명"); Text(op.summary, style = ty.bodyLarge); OpinionMark(op, v) }
    Small("정비소에서 이렇게 말해 보세요")
    val say = remember(v) { p.ask(v, c) }; Text(say, style = ty.bodyLarge)
    TextButton(onClick = { ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("정비소에 할 말", say)); Ui.snack("복사했어요") }, contentPadding = androidx.compose.foundation.layout.PaddingValues(end = 12.dp)) { Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)); Text("복사", Modifier.padding(start = 8.dp)) }
    if (c.codes.isNotEmpty()) Text("고장코드 " + c.codes.take(6).joinToString(", ") { it.code }, style = ty.bodySmall, color = cs.onSurfaceVariant)
}

/** 확인하면 의심이 좁혀지는 일: 앱이 재거나 눈으로 보고 답하는 것만. 모르면 건너뛰어요 */
@Composable
private fun Checks(activity: MainActivity, st: DiagRunner.State, v: ProblemView) {
    val p = Plain.default; val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography; val conn by AppGraph.conn.collectAsStateWithLifecycle()
    var skip by rememberSaveable(v.problem.id) { mutableStateOf(listOf<String>()) }
    if (v.done.isNotEmpty()) { Small("확인한 것"); v.done.forEach { (t, o) -> Text("${p.check(t)?.title ?: t.title}: ${p.answer(t, o)}", Modifier.padding(vertical = 4.dp), style = ty.bodyLarge) }
        TextButton(onClick = { DiagRunner.undo() }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("마지막 답 되돌리기") } }
    val m = st.measuring?.takeIf { it.problem == v.problem.id }
    if (m != null) { Small(p.check(m.test)?.title ?: m.title); Measuring(m, p.check(m.test)?.how ?: m.test.how) { again(activity, m.test, m.title) }; return }
    val (t, k) = p.next(v, 9).firstOrNull { (t, _) -> t.test.id !in skip } ?: return
    Small("확인하면 더 정확해져요")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(k.title, style = ty.titleMedium); if (k.how.isNotBlank()) Text(k.how + ".", style = ty.bodyLarge)
        val pick = { if (DiagRunner.state.value.view?.problem?.id != v.problem.id) DiagRunner.pick(v.problem.id) }
        if (t.test.auto) { val block = if (paidTest(t.test)) "구독하면 앱이 재 드려요" else Measure.blocked(t.test, conn.connected, EngineKind.current)
            if (block != null) Text(block, style = ty.bodyMedium, color = cs.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(enabled = block == null, onClick = { pick(); again(activity, t.test, k.title) }) { Text("시작") }; TextButton(onClick = { skip = skip + t.test.id }) { Text("건너뛰기") } }
        } else { t.test.outcomes.forEach { o -> Choice(p.answer(t.test, o), Modifier.fillMaxWidth()) { pick(); DiagRunner.answer(t.test, o.key) } }; TextButton(onClick = { skip = skip + t.test.id }) { Text("모르겠어요") } }
    }
}

@Composable
private fun Measuring(m: DiagRunner.Measuring, how: String, again: () -> Unit) {
    val now by dev.semanti.scan.Guiding.now.collectAsStateWithLifecycle()
    if (m.fail != null) { Text(m.fail, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge); Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(onClick = again) { Text("다시 재기") }; OutlinedButton(onClick = { DiagRunner.stopMeasure() }) { Text("닫기") } }; return }
    CoachSeat("diag", Modifier.fillMaxWidth())
    if (now?.session?.seat != "diag") Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text("$how.", style = MaterialTheme.typography.bodyLarge); LinearProgressIndicator(Modifier.fillMaxWidth()); OutlinedButton(onClick = { DiagRunner.stopMeasure() }) { Text("멈추기") } }
}

/** 문제 아래에 붙는 것: 살펴볼 값 · 지나간 기록 · 못 읽은 곳 · 고친 다음에 지우기 */
@Composable
private fun Rest(s: DiagSession, r: Plain.Report) {
    val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography
    if (r.look.isNotEmpty()) { Title("고장은 아니지만 살펴볼 것")
        r.look.forEach { (say, fam) -> Panel(Modifier.fillMaxWidth().padding(bottom = 8.dp)) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(say.title, style = ty.titleMedium); Text(say.text + ".", style = ty.bodyLarge)
            if (fam != null) TextButton(onClick = { DiagRunner.look(fam) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("원인 찾아 보기") } } } } }
    if (r.missed.isNotEmpty()) { Title("못 읽은 곳"); Text("${r.missed.take(4).joinToString(", ")}${if (r.missed.size > 4) " 등 ${r.missed.size}곳" else ""}은 답이 없거나 끝까지 읽지 못했어요. 여기에 고장이 있는지는 몰라요. '다시 점검'을 눌러 보세요.", style = ty.bodyLarge) }
    if (r.old.isNotEmpty()) Fold("지나간 기록 ${r.old.size}가지", "예전에 있었다가 지금은 없는 고장이에요. 다시 나타나지 않으면 신경 쓰지 않아도 돼요.") { r.old.forEach { c -> Column(Modifier.padding(vertical = 8.dp)) { Text(c.title, style = ty.titleSmall); Text(c.codes.joinToString(", ") { it.code }, style = ty.bodySmall, color = cs.onSurfaceVariant) } } }
    val conn by AppGraph.conn.collectAsStateWithLifecycle(); val rep by AppGraph.lastReport.collectAsStateWithLifecycle(); val run by ScanRunner.state.collectAsStateWithLifecycle()
    if (s.facts.codes.isNotEmpty() && s.facts.tesla == null && conn.connected && rep != null) Fold("고친 다음에 기록 지우기", "고치고 나서 지우세요. 고치지 않고 지우면 경고등은 잠깐 꺼졌다가 다시 켜지고, 정비사가 볼 기록도 없어져요. 지운 뒤에는 며칠 타야 정기검사를 받을 수 있어요.") {
        if (run.clearing) { Text("기록을 지우고 다시 읽는 중이에요", style = ty.bodyLarge); Progress(run.frac, Modifier.padding(vertical = 8.dp)) }
        else HoldButton("길게 눌러 지우기", Modifier.padding(top = 8.dp)) { ScanRunner.clear(null) { _, after -> cleared(after) } }
        run.error?.let { Text(it, style = ty.bodyMedium, color = cs.error) }
    }
}
/** 지운 뒤 바로 다시 읽은 결과로 이어서 봐요 */
private fun cleared(after: dev.semanti.scan.core.obd.ScanReport) {
    val left = (after.obdDtcs + after.systems.flatMap { it.dtcs }).count { it.kind != Dtc.Kind.PERMANENT }
    Ui.snack(if (left == 0) "지웠어요. 다시 읽어 보니 고장 기록이 없어요" else "지웠지만 ${left}개는 바로 다시 나타났어요. 아직 고쳐지지 않은 고장이에요")
    DiagRunner.start(report = after)
}

/** 제목만 보이다가 누르면 펼쳐지는 것 */
@Composable
private fun Fold(title: String, text: String, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable(title.takeWhile { !it.isDigit() }) { mutableStateOf(false) }
    Panel(Modifier.fillMaxWidth().padding(top = 16.dp)) { Column {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) { Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (open) "접기" else "펼치기") }
        Reveal(open) { Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) { Text(text, style = MaterialTheme.typography.bodyLarge); content() } }
    } }
}
