package dev.semanti.scan.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.ClaudeLauncher
import dev.semanti.scan.ScanRunner
import dev.semanti.scan.core.heavy.HeavyEcus
import dev.semanti.scan.core.heavy.Volts
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.DtcText
import dev.semanti.scan.core.obd.tidy
import dev.semanti.scan.core.obd.SystemGroup
import dev.semanti.scan.core.obd.SystemResult
import dev.semanti.scan.core.uds.UdsService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 소거할 고장코드가 있는지(한 시스템만 볼 때는 그 시스템만) */
private fun targetsHaveCodes(r: dev.semanti.scan.core.obd.ScanReport, focusHex: String?): Boolean =
    if (focusHex == null) r.systems.any { it.dtcs.isNotEmpty() } || r.obdDtcs.isNotEmpty()
    else r.systems.any { it.tx.equals(focusHex, true) && it.dtcs.isNotEmpty() } || (AppGraph.isEngine(focusHex) && r.obdDtcs.isNotEmpty())

/** 묻지 않고 들어서 안 것인지(테슬라) */
internal fun heard(s: SystemResult) = s.protocol == dev.semanti.scan.core.tesla.TeslaCheck.PROTOCOL

/** 시스템 상태를 스캐너에서 쓰는 말로(고장 n · 고장코드 없음 · 진단통신 실패 · 응답 없음) */
fun systemStateText(s: SystemResult): String = if (heard(s)) when (s.state) { SystemResult.State.FAULT -> "고장 ${s.dtcs.size}"; SystemResult.State.NO_RESPONSE -> "안 들림"; SystemResult.State.ERROR -> "못 들음"; else -> if (s.dtcs.isEmpty()) "정상" else "점검 ${s.dtcs.size}" } else when (s.state) {
    SystemResult.State.FAULT -> "고장 ${s.dtcs.size}"
    SystemResult.State.NO_RESPONSE -> "응답 없음"
    SystemResult.State.ERROR -> "진단통신 실패"
    SystemResult.State.SKIPPED -> "검색 안 함"
    else -> if (s.dtcs.isEmpty()) "고장코드 없음" else "과거 ${s.dtcs.size}"
}

@Composable
fun systemStateColor(s: SystemResult): androidx.compose.ui.graphics.Color = when (s.state) {
    SystemResult.State.FAULT, SystemResult.State.ERROR -> MaterialTheme.colorScheme.error
    SystemResult.State.OK -> MaterialTheme.colorScheme.ok
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** 시스템 묶음 글자(P·C·B·U) */
@Composable
fun GroupPill(g: SystemGroup) = Tag(g.letter.toString(), MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)

@Composable
fun DtcStateChip(d: Dtc) = dev.semanti.scan.core.tesla.TeslaCheck.alertOf(d.code)?.let { JudgeTag(it.level) } ?: StateTag(d.state())

/** 고장코드 표가 비었을 때 할 말. 응답이 없거나 못 읽은 시스템을 '고장코드 없음'이라고 하지 않아요 */
private fun emptyText(r: dev.semanti.scan.core.obd.ScanReport, focusHex: String?): Pair<String, String> {
    if (focusHex != null) {
        val s = r.systems.firstOrNull { it.tx.equals(focusHex, true) }
        return if (s != null && heard(s)) when (s.state) { SystemResult.State.NO_RESPONSE -> "이 케이블로는 안 들려요"; SystemResult.State.ERROR -> "경고 신호를 못 들었어요"; else -> "떠 있는 경고가 없어요" } to (s.note ?: "") else when (s?.state) {
            SystemResult.State.OK, SystemResult.State.FAULT -> "고장코드가 없습니다" to (s.note ?: "")
            SystemResult.State.NO_RESPONSE -> "이 시스템이 응답하지 않았어요" to (s.note ?: "이 차에 없는 시스템이거나 전원·통신이 끊긴 거예요. IG ON 인지 확인하고 재검색하세요")
            SystemResult.State.ERROR -> "고장코드를 읽지 못했어요" to (s.note ?: "재검색해 보고, 계속 그러면 환경설정에서 어댑터 맞춤을 다시 해 주세요")
            else -> "아직 이 시스템을 검색하지 않았어요" to "아래 '재검색'을 눌러 주세요"
        }
    }
    if (r.protocol == dev.semanti.scan.core.tesla.TeslaCheck.PROTOCOL) return "떠 있는 경고가 없어요" to listOfNotNull("경고 신호를 들은 제어기 ${r.systems.count { it.state.read }}개", if (r.missed.isEmpty()) null else "못 들은 제어기 ${r.missed.size}개", if (r.silentCount == 0) null else "다른 통신선이라 안 들리는 제어기 ${r.silentCount}개").joinToString(" · ")
    val err = r.missed.size; val skip = r.systems.count { it.state == SystemResult.State.SKIPPED }
    val answered = r.okCount + r.faultCount
    return if (answered == 0) "응답한 시스템이 없어요" to "IG ON 인지, 진단기가 제대로 꽂혔는지 확인하고 다시 검색하세요" + if (Volts.truck) "" else ". 24V 트럭·버스는 차종을 먼저 골라야 통신이 돼요"
        else "고장코드가 없습니다" to listOfNotNull("응답한 시스템 ${answered}개", if (err > 0) "읽기 실패 ${err}개" else null, if (skip > 0) "검색 안 함 ${skip}개" else null).joinToString(" · ")
}

/** 시스템 한 칸. result 가 없으면 아직 차례가 안 온 시스템이에요 */
private class Cell(val tx: String, val name: String, val result: SystemResult?)

/** 고장코드 한 줄. 좁은 폰은 시스템을 코드 아래에 작게, 글씨를 키운 폰은 두 줄로 쌓아요 */
@Composable
fun CodeRow(i: Int, d: Dtc, system: String?, selected: Boolean = false, onClick: (() -> Unit)? = null) = TableRow(i, selected = selected, onClick = onClick) {
    val ty = MaterialTheme.typography; val grey = MaterialTheme.colorScheme.onSurfaceVariant; val narrow = narrowPane
    val notes by dev.semanti.scan.DtcNotes.notes.collectAsStateWithLifecycle(); val what = remember(d, notes) { d.description }   // 직접 적은 설명이 바로 보이게
    if (stackRows) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(d.full, style = ty.titleMedium, maxLines = 1); Text(system.orEmpty(), Modifier.weight(1f).padding(horizontal = 8.dp), style = ty.labelSmall, color = grey, maxLines = 1, overflow = TextOverflow.Ellipsis); DtcStateChip(d) }
        Text(what, style = ty.bodyMedium)
    } else {
        if (system != null && !narrow) Text(system, Modifier.width(col(130)).padding(end = 8.dp), style = ty.bodySmall, maxLines = 2)
        Column(Modifier.width(col(codeCol(d.code)))) {
            Text(d.cell, style = ty.titleMedium, maxLines = 2)
            if (system != null && narrow) Text(system.substringBefore(" ("), Modifier.padding(end = 8.dp), style = ty.labelSmall, color = grey, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text(what, Modifier.weight(1f).padding(end = 8.dp), style = ty.bodyMedium)
        Box(Modifier.width(col(56)), contentAlignment = Alignment.Center) { DtcStateChip(d) }
    }
}

/** 테슬라 경고 번호(VCFRONT_a183)는 길어서 칸을 넓혀요 */
private fun codeCol(code: String) = if ('_' in code) 124 else 96

/** CodeRow 의 머리글 */
@Composable
fun CodeHead(system: Boolean, name: String = "고장코드명", state: String = "상태", code: String = "") { if (!stackRows) TableHead {
    if (system && !narrowPane) HeadCell("시스템", Modifier.width(col(130)))
    HeadCell("고장코드", Modifier.width(col(codeCol(code)))); HeadCell(name, Modifier.weight(1f)); HeadCell(state, Modifier.width(col(56)), TextAlign.Center)
} }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScanScreen(activity: MainActivity, focus: Pair<Int, String>?) {
    val report by AppGraph.lastReport.collectAsStateWithLifecycle()
    val run by ScanRunner.state.collectAsStateWithLifecycle(); val conn by AppGraph.conn.collectAsStateWithLifecycle()
    // 강제구동 같은 화면에 다녀와도 보던 표·고른 코드가 그대로 남아요
    var filter by rememberSaveable { mutableStateOf(0) }
    var group by rememberSaveable { mutableStateOf<SystemGroup?>(null) }
    var byCode by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var selCode by rememberSaveable { mutableStateOf<String?>(null) }   // 표에서 고른 코드(상세에서 이것만 보여요)
    // 시스템 기능 메뉴에서 '고장코드 진단'으로 들어왔으면 그 시스템만 다뤄요(검색·목록·소거 모두)
    val focusHex = focus?.first?.let { "%03X".format(it) }
    // 검색 중에는 볼 시스템을 미리 다 늘어놓고 끝나는 대로 제자리에서 채워요. 지난 결과와 섞이거나 칸이 튀지 않아요
    val tesla = dev.semanti.scan.TeslaRunner.active
    val plan = if (run.running && focusHex == null) run.plan else emptyList()
    val r = if (run.running && focusHex == null && !tesla) dev.semanti.scan.core.obd.ScanReport(System.currentTimeMillis(), 0.0, null, "", emptyList(), emptyList(), run.live) else report

    /** 재검색: 지난번과 같은 방식(엔진만·선택·정밀)으로 */
    fun again() = ScanRunner.start(if (focus != null) ScanRunner.Request(only = setOf(focus.first), focus = focus) else ScanRunner.last.copy(focus = null).let { if (it.only != null && ScanRunner.last.focus != null) ScanRunner.Request() else it })
    LaunchedEffect(report?.startedAt) { if (report?.systems?.none { it.tx == selected } == true && selected != "OBD") { selected = null; selCode = null } }
    val shotOpt by Ui.shotOpt.collectAsStateWithLifecycle()
    LaunchedEffect(shotOpt) { if (shotOpt.isNotEmpty()) { byCode = shotOpt == "codes" || shotOpt == "detail"; if (shotOpt == "detail") AppGraph.lastReport.value?.systems?.firstOrNull { it.state == SystemResult.State.FAULT }?.let { selected = it.tx; selCode = it.dtcs.firstOrNull()?.full } else selected = null } }

    var full by rememberSaveable { mutableStateOf(false) }      // 상세를 화면 가득
    var finding by rememberSaveable { mutableStateOf(false) }   // 찾기 줄
    val codeView = byCode || focusHex != null           // 한 시스템만 볼 때는 바로 고장코드 표로
    val open = selected != null && !run.running
    fun close() { selected = null; full = false }
    // 폰에서 시트가 올라와 있으면 '뒤로'는 시트부터 닫아요
    InnerBack(open && !twoPane) { close() }

    Column(Modifier.fillMaxSize()) {
        if (focusHex != null) PaneTitle("${focus.second}  ·  ${HeavyEcus.shown(focusHex)}") else TabStrip(listOf("시스템", "고장코드"), if (byCode) 1 else 0) { byCode = it == 1 }
        // 끝나는 순간 상태가 비워져요. 접히는 동안에는 마지막 단계와 %를 그대로 보여 줘요
        Reveal(run.takeIf { it.busy }) { run ->
            Column(Modifier.padding(horizontal = sidePad, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text((if (run.clearing) "" else "통신 중 · ") + run.step, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis); Text("${(run.frac * 100).toInt()}%", style = MaterialTheme.typography.labelLarge)
                }
                Progress(run.frac, Modifier.padding(top = 8.dp))
            }
        }
        Reveal(run.error) { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = sidePad, vertical = 8.dp)) }
        Reveal(run.message) { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = sidePad, vertical = 8.dp)) }
        if (r == null) Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            if (!run.busy) Text("아직 검색한 적이 없어요. '검색'을 눌러 주세요.", Modifier.padding(horizontal = sidePad), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        } else {
            val order = remember(conn.brand) { AppGraph.systems(conn.brand).withIndex().associate { (i, x) -> "%03X".format(x.first) to i } }
            val cells = (plan.map { (tx, n) -> Cell(tx, n, r.systems.firstOrNull { it.tx.equals(tx, true) }) } + r.systems.filter { s -> plan.none { it.first.equals(s.tx, true) } }.map { Cell(it.tx, it.name, it) })
                .sortedWith(compareBy({ SystemGroup.of(it.name, it.tx).ordinal }, { order[it.tx] ?: 999 }))
            fun matchQ(c: Cell) = query.isBlank() || c.name.contains(query, true) || c.tx.contains(query, true) || c.result?.dtcs.orEmpty().any { it.full.contains(query, true) || it.description.contains(query) }
            val shown = cells.filter { c -> val st = c.result?.state
                (codeView || when (filter) { 1 -> st == SystemResult.State.FAULT || st == SystemResult.State.ERROR; 2 -> st == SystemResult.State.OK; 3 -> st == SystemResult.State.NO_RESPONSE || st == SystemResult.State.SKIPPED; else -> true }) &&
                    (group == null || SystemGroup.of(c.name, c.tx) == group) && matchQ(c) && (focusHex == null || c.tx.equals(focusHex, true))
            }
            val obdSys = r.obdSystem(r.obdDtcs.tidy())
            val obdOk = (r.obdDtcs.isNotEmpty() || r.readiness.isNotEmpty() || r.obdUnread.isNotEmpty() && !r.silent) && (group == null || group == SystemGroup.POWERTRAIN) && (focusHex == null || AppGraph.isEngine(focusHex))
            val now = run.step.removeSuffix(" 고장코드")
            // 칸 표 안에 넣을 때는 표가 이미 여백을 주니까 따로 주지 않아요
            val chips: @Composable (Boolean) -> Unit = { codes ->
                if (focusHex == null) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = if (shortWindow && !codes) 0.dp else EDGE).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!codes) listOf("전체 ${cells.size}", "고장 ${r.faultCount}", "정상 ${r.okCount}", "${if (tesla) "안 들림" else "응답 없음"} ${r.silentCount}").forEachIndexed { i, l -> PickChip(selected = filter == i, onClick = { filter = i }, label = { Text(l) }) }
                    SystemGroup.entries.forEach { g -> PickChip(selected = group == g, onClick = { group = if (group == g) null else g }, label = { Text(g.label) }) }
                }
            }
            val short = shortWindow; val shift = with(androidx.compose.ui.platform.LocalDensity.current) { 30.dp.roundToPx() }
            // 시트가 닫히는 동안에도 보던 내용을 그대로 보여 줘요
            val last = remember { arrayOfNulls<String>(2) }; if (open) { last[0] = selected; last[1] = selCode }
            ListDetail(open, full, { full = it }, { close() }, Modifier.weight(1f).fillMaxWidth(), cells = !codeView, list = { pad ->
                val hidden by rememberUpdatedState(pad)   // 돌리는 순간에는 앞 배치의 값이 한 번 더 와요. 자리를 잡은 뒤의 값으로 봐요
                // 시스템 ↔ 고장코드도 탭이라 고른 쪽에서 밀려 들어와요
                AnimatedContent(codeView, Modifier.fillMaxSize(), transitionSpec = { Motion.screen(targetState, shift) }, label = "view") { codesTab -> Column {
                    if (!short) chips(codesTab)
                    Reveal(finding) { OutlinedTextField(query, { query = it }, placeholder = { Text("시스템·코드 찾기") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = EDGE, vertical = 8.dp)) }
                    if (!codesTab) {
                        val gs = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
                        // 시트가 가린 줄이면 그만큼 밀어 올려서 고른 칸이 보이게
                        suspend fun show() { if (open && hidden > 0.dp) gs.layoutInfo.run { visibleItemsInfo.firstOrNull { it.key == selected }?.let { it.offset.y + it.size.height - (viewportEndOffset - afterContentPadding) }?.takeIf { it > 0 }?.let { gs.animateScrollBy(it.toFloat()) } } }
                        LaunchedEffect(open, selected) { withFrameNanos { }; show() }
                        SettleTop({ gs.firstVisibleItemIndex }, { show() }) { gs.scrollToItem(0) }
                        // 표준 OBD 칸은 검색하는 동안에도 자리를 지켜요(끝나는 순간 다른 칸이 밀리지 않게)
                        val obdPlan = plan.any { AppGraph.isEngine(it.first) } && conn.truck?.let { it.unitsOnly || it.dialect == dev.semanti.scan.core.elm.Dialect.J1939 } != true && (group == null || group == SystemGroup.POWERTRAIN)
                        val obdCard = (obdOk || obdPlan) && filter < 2 && query.isBlank()
                        // 옆에 상세가 열려 칸이 줄을 옮기면 고른 칸이 화면 밖으로 밀려날 수 있어요. 새 배치가 나타나기 전에 보이게 맞춰요
                        val side = twoPane
                        LaunchedEffect(open, selected, side) { if (open && side) androidx.compose.runtime.snapshotFlow { gs.layoutInfo.viewportSize.width }.collect {
                            val i = gs.layoutInfo.visibleItemsInfo.firstOrNull { it.key == selected }; val at = if (selected == "OBD") 0 else shown.indexOfFirst { it.tx == selected } + if (obdCard) 1 else 0
                            if (at >= 0 && (i == null || i.offset.y < 0 || i.offset.y + i.size.height > gs.layoutInfo.viewportEndOffset)) gs.scrollToItem(at + if (short) 2 else 1)
                        } }
                        LazyVerticalGrid(GridCells.Adaptive(if (narrowPane) col(156) else col(210)), Modifier.weight(1f).fillMaxWidth(), gs, contentPadding = PaddingValues(start = EDGE, end = EDGE, top = 8.dp, bottom = 16.dp + pad),
                            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (short) item(key = "chips", span = { GridItemSpan(maxLineSpan) }) { chips(false) }
                            item(key = "time", span = { GridItemSpan(maxLineSpan) }) { Text(if (run.running) "끝난 시스템부터 결과가 나와요" else java.text.SimpleDateFormat("M월 d일 HH:mm", java.util.Locale.KOREA).format(java.util.Date(r.startedAt)) + "에 ${"%.1f".format(r.seconds)}초 동안 검색했어요" + if (r.stopped) "(중간에 멈춤)" else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            // 보여 줄 칸이 없으면 빈 화면 대신 까닭을 적어요
                            if (shown.isEmpty() && !obdCard && !run.busy) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                                val (big, small) = when { query.isNotBlank() -> "'$query' 에 맞는 시스템이 없어요" to ""; cells.isEmpty() -> emptyText(r, null); filter == 1 && group == null -> "고장코드가 있는 시스템이 없어요" to ""; else -> "여기에 해당하는 시스템이 없어요" to "" }
                                EmptyBody(big, small)
                            }
                            if (obdCard) item(key = "OBD") { SystemCard(obdSys.name, "OBD", obdSys.takeIf { !obdPlan }, selected == "OBD", wait = if (!obdPlan) null else if (run.frac < 0.14f) "읽는 중" else "읽음") { if (!obdPlan) { selected = "OBD"; selCode = null } } }
                            items(shown, key = { it.tx }) { c -> SystemCard(c.name, c.tx, c.result, selected == c.tx, Modifier.animateItem(placementSpec = if (LocalReflow.current) null else spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = androidx.compose.ui.unit.IntOffset.VisibilityThreshold)), wait = if (!run.running) null else if (c.name == now) "읽는 중" else "대기") { if (c.result != null) { selected = c.tx; selCode = null } } }
                        }
                    } else {
                        val codes = shown.mapNotNull { it.result }.flatMap { s -> s.dtcs.filter { d -> query.isBlank() || d.full.contains(query, true) || d.description.contains(query) || s.name.contains(query, true) }.map { s to it } } +
                            // 같은 코드가 엔진 줄에 이미 있으면 표준 OBD 쪽은 겹쳐 보여주지 않아요
                            (if (obdOk) obdSys.dtcs.filter { o -> shown.none { c -> c.result?.dtcs.orEmpty().any { it.full == o.full } } }.map { obdSys to it } else emptyList())
                        val keys = remember(codes) { val n = HashMap<String, Int>(); codes.map { (s, d) -> val k = "${s.tx}/${d.full}"; "$k/${n.merge(k, 1, Int::plus)}" } }
                        val ls = androidx.compose.foundation.lazy.rememberLazyListState()
                        suspend fun show() { if (open && hidden > 0.dp) ls.layoutInfo.run { visibleItemsInfo.firstOrNull { (it.key as? String)?.startsWith("$selected/$selCode/") == true }?.let { it.offset + it.size - (viewportEndOffset - afterContentPadding) }?.takeIf { it > 0 }?.let { ls.animateScrollBy(it.toFloat()) } } }
                        LaunchedEffect(open, selected, selCode) { withFrameNanos { }; show() }
                        SettleTop({ ls.firstVisibleItemIndex }, { show() }) { ls.scrollToItem(0) }
                        if (!short) CodeHead(focusHex == null, code = codes.firstOrNull()?.second?.code.orEmpty())
                        LazyColumn(Modifier.weight(1f), ls, contentPadding = PaddingValues(bottom = pad)) {
                            if (short) item(key = "chips") { chips(true); CodeHead(focusHex == null, code = codes.firstOrNull()?.second?.code.orEmpty()) }
                            if (codes.isEmpty() && !run.busy) item(key = "empty") { val (big, small) = if (query.isBlank()) emptyText(r, focusHex) else ("'$query' 에 맞는 코드가 없어요" to ""); EmptyBody(big, small) }
                            items(codes.size, key = { keys[it] }) { i -> val (s, d) = codes[i]
                                Box(Modifier.animateItem()) { CodeRow(i, d, s.name.takeIf { focusHex == null }, selected == s.tx && selCode == d.full) { selected = s.tx; selCode = d.full } } }
                        }
                    }
                } }
            }) {
                val at = if (open) selected else last[0]; val code = if (open) selCode else last[1]
                Column {
                    val sr = if (at == "OBD") obdSys else r.systems.firstOrNull { it.tx == at }
                    PaneTitle((sr?.name ?: "") + " 상세" + (sr?.dtcs?.size?.takeIf { it > 0 }?.let { " · 고장코드 $it" } ?: "")) {
                        IconButton(onClick = { full = !full }) { Icon(if (full) Icons.Outlined.UnfoldLess else Icons.Outlined.UnfoldMore, if (full) "작게" else "크게") }
                        IconButton(onClick = { close() }) { Icon(Icons.Outlined.Close, "닫기") }
                    }
                    Detail(activity, at, Modifier.weight(1f).fillMaxWidth(), onRescan = { tx, name -> ScanRunner.rescan(tx, name) }, only = code)
                }
            }
        }
        // 바닥 기능키(스캐너와 같은 자리). 검색을 시작하면 같은 자리의 단추가 '중지'로 바뀌어요
        FunctionKeys(
            listOfNotNull(
                if (run.running) FKey("중지", Icons.Outlined.Close, danger = true, main = true) { ScanRunner.stop() } else FKey(if (r == null) "검색" else if (tesla) "다시 듣기" else "재검색", Icons.Outlined.Refresh, enabled = !run.busy, main = true) { if (!ScanRunner.justEnded) again() },
                FKey(if (focusHex != null) "소거" else "전체 소거", Icons.Outlined.DeleteOutline, enabled = !run.busy && report != null && targetsHaveCodes(report!!, focusHex), hold = true, danger = true) { ScanRunner.clear(focus) }.takeIf { !tesla },
                FKey("AI 진단", Icons.Outlined.SmartToy, enabled = report != null && !run.busy) { dev.semanti.scan.DiagRunner.start(report = AppGraph.lastReport.value); Ui.openAi() },
                FKey("센서데이터", Icons.AutoMirrored.Outlined.ShowChart) { Ui.openLive() },
                FKey("강제구동", Icons.Outlined.PowerSettingsNew) { Ui.openTool("actuator") }.takeIf { !Volts.truck && !tesla },
                FKey("부가기능", Icons.Outlined.Build) { Ui.openTool("special") }.takeIf { !Volts.truck && !tesla },
                FKey("테슬라 점검", Icons.Outlined.FactCheck) { Ui.openTool("tesla:1") }.takeIf { tesla },
            ),
            listOfNotNull(
                FKey("찾기", Icons.Outlined.Search, selected = finding) { finding = !finding; if (!finding) query = "" },
                FKey("전체 다시 검색", Icons.Outlined.Refresh, enabled = !run.busy) { ScanRunner.start(ScanRunner.Request()); if (focus != null) Ui.openScan(system = null) }.takeIf { !tesla },
                FKey("진단 리포트", Icons.Outlined.Description, enabled = report != null) { Ui.openTool("history:2") },
            ),
        )
    }
}

/** 고른 고장코드(또는 시스템) 자세히: 뜻 → 상태 → 원인 → 할 일 → 자료 순서 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Detail(activity: MainActivity, tx: String?, modifier: Modifier, onRescan: (String, String) -> Unit, only: String? = null) {
    val report by AppGraph.lastReport.collectAsStateWithLifecycle()
    val r = report ?: return
    val isObd = tx == "OBD"
    val sys = r.systems.firstOrNull { it.tx == tx }
    if (!isObd && sys == null) { Text("시스템을 골라 주세요", modifier = modifier.padding(24.dp)); return }
    val allDtcs: List<Dtc> = if (isObd) r.obdDtcs else sys!!.dtcs
    val dtcs = allDtcs.filter { it.full == only }.ifEmpty { allDtcs }
    val sysName = if (isObd) "표준 OBD" else sys!!.name
    val grp = if (isObd) SystemGroup.POWERTRAIN else SystemGroup.of(sys!!.name, sys.tx); val tesla = dev.semanti.scan.TeslaRunner.active
    Column(modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // 답이 없었거나 못 읽은 시스템을 '고장코드 없음'이라고 하지 않아요
        if (dtcs.isEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val (big, small) = if (!isObd) emptyText(r, tx) else if (r.obdUnread.isEmpty()) "고장코드 없음" to "" else "고장코드를 읽지 못했어요" to r.obdSystem().note.orEmpty()
            Text(big, style = MaterialTheme.typography.headlineSmall); if (small.isNotBlank()) Text(small, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        else if (isObd && r.obdUnread.isNotEmpty()) Text(r.obdSystem().note.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        dtcs.forEach { d -> CodeDetail(activity, d, sys?.tx, isObd) }
        // 스마트 링크: 이 시스템과 관련된 기능으로 바로 가기
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GroupPill(grp); Spacer(Modifier.width(8.dp))
                Text(if (isObd) sysName else "$sysName · ${HeavyEcus.shown(sys!!.tx)}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                TextButton(onClick = { onRescan(if (isObd) "OBD" else sys!!.tx, sysName) }) { Text(if (tesla) "다시 듣기" else "이 시스템 재검색") }
            }
            if (tesla) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { AssistChip(onClick = { Ui.openTool("tesla:1") }, label = { Text("테슬라 점검") }); AssistChip(onClick = { Ui.openLive() }, label = { Text("센서데이터 진단") }) }
            else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isObd) AssistChip(onClick = { Ui.openTool("obd:0") }, label = { Text("정기검사·자기진단") })
                AssistChip(onClick = { if (grp == SystemGroup.POWERTRAIN || Volts.truck) Ui.openLive() else Ui.openTool("signals:0") }, label = { Text("센서데이터 진단") })
                if (!Volts.truck) AssistChip(onClick = { Ui.openTool("actuator") }, label = { Text("강제구동") })
                if (!Volts.truck) AssistChip(onClick = { Ui.openTool("special") }, label = { Text("부가기능") })
                if (!isObd) AssistChip(onClick = { Ui.openTool("ecuinfo") }, label = { Text("시스템 사양") })
            }
        }
        if (dtcs.isNotEmpty() && tesla) Text("고치면 저절로 사라져요. 그대로면 차 화면의 서비스 모드에서 같은 번호를 확인해요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else if (dtcs.isNotEmpty()) {
            Text("소거 전에: 차속 0 · 시동 끔(IG ON) · 소거하면 자기진단 완료 표시도 초기화돼요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HoldButton("길게 눌러 이 시스템 소거") {
                val t = if (isObd) 0x7E0 else sys!!.tx.toIntOrNull(16)
                if (t == null) ScanRunner.say("이 시스템은 앱에서 소거할 수 없어요") else ScanRunner.clear(t to sysName)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CodeDetail(activity: MainActivity, d: Dtc, tx: String?, isObd: Boolean) {
    val scope = rememberCoroutineScope(); val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography
    val shop by Ui.shopTerms.collectAsStateWithLifecycle(); val notes by dev.semanti.scan.DtcNotes.notes.collectAsStateWithLifecycle()
    var extra by remember(d.full, tx) { mutableStateOf<String?>(null) }
    var editing by remember(d.code) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Text(d.full, style = ty.headlineSmall); DtcStateChip(d) }
        Text(term(remember(d.code, notes) { d.description }, shop), style = ty.titleMedium)
        // 상태정보: 경고등, 이번 주행 진단, 상태 비트
        val st = listOfNotNull(d.milRequested?.let { if (it) "경고등 켜짐 요청" else "경고등 요청 없음" }, d.testIncompleteThisCycle?.let { if (it) "이번 주행 진단 아직 안 끝남" else "이번 주행 진단 끝남" }) + d.statusFlags()
        val alert = remember(d.code) { dev.semanti.scan.core.tesla.TeslaCheck.alertOf(d.code) }
        if (st.isNotEmpty() && alert == null) Text(st.joinToString(" · "), style = ty.bodySmall, color = cs.onSurfaceVariant)
        // 상용차 코드는 승용차에서 쓰는 P 코드로도 알려 줘요(지침서·부품상에서 찾기 쉽게)
        if (d.isSpn) dev.semanti.scan.core.j1939.SpnMap.alias(d.code).takeIf { it != d.code }?.let { Text("승용차 코드로는 $it 에 해당해요", style = ty.bodyMedium) }
        CodeKnowledge(d.code)
        if (remember(d.code, notes) { dev.semanti.scan.core.obd.DtcText.unsure(d.code) }) UnsureCode(activity, d)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { dev.semanti.scan.DiagRunner.start(report = AppGraph.lastReport.value); Ui.openAi() }) { Text("AI 진단") }
            if (isObd) OutlinedButton(onClick = { Ui.openTool("obd:2") }) { Text("고장상황 데이터") }
            else if (tx != null && !d.isSpn && alert == null && !dev.semanti.scan.core.heavy.KLine.isTx(tx)) OutlinedButton(onClick = { scope.launch { extra = "읽는 중…"; extra = withContext(Dispatchers.IO) { faultData(tx, d) } } }) { Text("고장상황 · 발생 횟수") }
            if (d.code.startsWith("P030")) OutlinedButton(onClick = { Ui.openTool("obd:3") }) { Text("실린더별 실화") }
            if (alert == null) OutlinedButton(onClick = { askBigAi(activity, "정비지침서 사이트에서 ${d.full} [${d.description}] 관련 고장 진단 절차와 규정값을 manual_browser 로 직접 찾아서 정리해 줘. 로그인은 내가 해 뒀어. 이 코드의 뜻을 찾으면 save_dtc_note 로 내 말로 쓴 한 줄 설명(80자 이내)과 출처(차종·연식)를 저장해 줘.") }) { Text("지침서에서 찾기") }
            TextButton(onClick = { openWeb(activity, "https://www.google.com/search?q=" + Uri.encode("${AppGraph.conn.value.brand.query} ${d.code}".trim())) }) { Text("웹에서 찾기") }
        }
        // 단추 아래에 붙는 답이 시트 밖에 있으면 안 나온 줄 알아요. 보이는 데까지 올려요
        val answer = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }; LaunchedEffect(extra) { if (extra != null) { withFrameNanos { }; answer.bringIntoView() } }
        extra?.let { Text(it, Modifier.bringIntoViewRequester(answer), style = ty.bodyMedium) }
        androidx.compose.runtime.CompositionLocalProvider(LocalFlush provides true) { Bulletins(activity, d.code) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(remember(d.code, notes) { dev.semanti.scan.core.obd.DtcText.source(d.code) } + (notes[DtcText.key(d.code)]?.source?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""), style = ty.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f, fill = false))
            TextButton(onClick = { editing = true }) { Text(if (notes.containsKey(DtcText.key(d.code))) "설명 고치기" else "설명 적기") }
        }
    }
    if (editing) {
        var txt by remember { mutableStateOf(notes[DtcText.key(d.code)]?.text ?: "") }
        AlertDialog(onDismissRequest = { editing = false }, properties = STAY, title = { Text("${d.code} 설명") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("정비지침서나 경험으로 확인한 뜻을 한 줄로 적어 두면 이 기기에서 계속 보여요(최대 80자). 비우고 저장하면 지워요.", style = ty.bodySmall)
                OutlinedTextField(txt, { txt = it.take(80) }, visualTransformation = KoWrap, singleLine = false, minLines = 2, modifier = Modifier.typed(txt).fillMaxWidth())
            } }, confirmButton = { Button(onClick = { dev.semanti.scan.DtcNotes.save(d.code, txt, "직접 적음"); editing = false }) { Text("저장") } }, dismissButton = { TextButton(onClick = { editing = false }) { Text("취소") } })
    }
}

/** 제어기에 저장된 고장상황(스냅샷)과 확장 데이터 */
private fun faultData(tx: String, d: Dtc): String = runCatching {
    val u = UdsService(AppGraph.elm ?: error("진단기가 연결되지 않았어요"))
    val snap = dev.semanti.scan.core.uds.UdsExtras.snapshot(u, tx, d.code, d.ftb); val ext = dev.semanti.scan.core.uds.UdsExtras.extended(u, tx, d.code, d.ftb)
    val a = if (snap["ok"] == true) (snap["records"] as List<*>).joinToString("; ") { r -> (r as Map<*, *>).let { m -> "레코드 ${m["record"]}" + (m["did"]?.let { " · 항목 $it = ${m["data"]}" } ?: " · ${m["data"]}") } }.ifEmpty { snap["raw"].toString() } else "이 제어기는 주지 않아요"
    val b = if (ext["ok"] == true) (ext["records"] as List<*>).joinToString { r -> (r as Map<*, *>).let { "레코드 ${it["record"]} = ${it["value"]}" } }.ifEmpty { ext["raw"].toString() } else "이 제어기는 주지 않아요"
    "고장상황: $a\n발생 횟수 등: $b\n레코드 01 은 많은 차에서 발생 횟수예요. 뜻은 제조사마다 달라요."
}.getOrElse { "읽지 못했어요: ${it.message}" }

/** 현대·기아·제네시스: 이 코드를 다룬 제조사 기술회보(NHTSA 공개 원문) */
@Composable
private fun Bulletins(activity: MainActivity, code: String) {
    val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle(); val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val b = conn.brand.takeIf { it != dev.semanti.scan.core.vehicle.Brand.OTHER } ?: veh?.brand
    val list = remember(code, b, veh) { dev.semanti.scan.core.data.HkDtc.bulletins(code, b, veh?.model, veh?.year) }
    if (list.isEmpty()) return
    var all by remember(code) { mutableStateOf(false) }
    val fit = list.count { it.fits(veh?.model, veh?.year) }
    Column {
        TableHead { HeadCell("제조사 기술회보 ${list.size}건" + (if (fit > 0) " · 이 차에 맞는 것 ${fit}건" else ""), Modifier.weight(1f)) }
        (if (all) list else list.take(3)).forEachIndexed { i, t -> TableRow(i, minHeight = 40.dp) {
            Column(Modifier.weight(1f)) {
                Text((if (t.fits(veh?.model, veh?.year)) "● " else "") + "${t.number} · ${t.date}", style = MaterialTheme.typography.bodyMedium)
                Text(t.cars.joinToString { it.label }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = { openWeb(activity, t.url) }) { Text("원문") }
        } }
        if (list.size > 3) TextButton(onClick = { all = !all }) { Text(if (all) "접기" else "${list.size - 3}건 더 보기") }
        Text("미국에 공개된 북미용 원문(영문 PDF)이에요. 국내 차와 부품·절차가 다를 수 있어요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 자료에 없는 코드: AI 가 아는 뜻을 '추정'으로 보여 주고, 맞다고 확인하면 이 기기에 저장해요 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnsureCode(activity: MainActivity, d: Dtc) {
    val scope = rememberCoroutineScope(); val ty = MaterialTheme.typography; val cs = MaterialTheme.colorScheme
    var guess by remember(d.code) { mutableStateOf<String?>(null) }; var asking by remember(d.code) { mutableStateOf(false) }; var msg by remember(d.code) { mutableStateOf<String?>(null) }
    fun ask() {
        if (!dev.semanti.scan.ai.AiQuick.available(activity)) { ClaudeLauncher.open(activity, "${AppGraph.conn.value.brand.short} 차에서 ${d.full} 코드가 떴는데 앱 자료에 뜻이 없어. 이 제조사에서 이 코드의 뜻을 아는 대로 알려 주고, 확실하지 않으면 확실하지 않다고 말해 줘. 맞는 뜻을 찾으면 save_dtc_note 로 한 줄(80자 이내) 저장해 줘."); return }
        asking = true; msg = "AI 에게 묻는 중…"
        scope.launch { val v = AppGraph.currentVehicle.value
            val r = withContext(Dispatchers.IO) { runCatching { dev.semanti.scan.ai.AiQuick.dtcMeaning(activity.applicationContext, DtcText.key(d.code), AppGraph.conn.value.brand.label, listOfNotNull(v?.model, v?.generation, v?.year?.toString(), v?.engine).filter { it.isNotBlank() }.joinToString(" ")) } }
            asking = false; r.onSuccess { g -> guess = g; msg = if (g == null) "AI 도 이 코드의 뜻을 모른대요. 정비지침서에서 찾아보세요." else null }.onFailure { msg = "AI 에게 묻지 못했어요: ${it.message}" } }
    }
    androidx.compose.material3.OutlinedCard { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("이 코드의 정확한 뜻이 앱 자료에 없어요.", style = ty.titleSmall)
        if (dev.semanti.scan.TeslaRunner.active) Text("차 화면의 서비스 모드에서 같은 번호를 열면 테슬라가 적은 설명이 나와요.", style = ty.bodyMedium)
        guess?.let { g -> Text("AI 추정: $g", style = ty.titleMedium); Text("AI 가 기억하는 내용이라 틀릴 수 있어요. 정비지침서나 실제 점검으로 확인한 뒤 저장하세요.", style = ty.bodySmall, color = cs.onSurfaceVariant) }
        msg?.let { Text(it, style = ty.bodySmall, color = cs.onSurfaceVariant) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (guess == null) FilledTonalButton(enabled = !asking, onClick = { ask() }) { Text("AI 추정 보기") }
            else { Button(onClick = { dev.semanti.scan.DtcNotes.save(d.code, guess!!, "AI 추정 · 내가 확인함"); guess = null }) { Text("맞아요, 저장") }; TextButton(onClick = { guess = null }) { Text("버리기") } }
        }
    } }
}

/** 이 코드에 대한 정비 지식: 계속 타도 되는지, 흔한 원인과 그 까닭. brand = 지금 차가 아니라 고른 제조사의 코드로 볼 때 */
@Composable
fun CodeKnowledge(code: String, brand: dev.semanti.scan.core.vehicle.Brand? = null) {
    val kb = dev.semanti.scan.core.diag.Kb.default
    val kind = dev.semanti.scan.core.obd.EngineKind.current
    fun <T> look(run: () -> T): T = if (brand == null) run() else dev.semanti.scan.core.obd.DtcText.forBrand(brand, run)
    val fam = remember(code, kind, brand) { look { dev.semanti.scan.core.diag.Cluster.about(kb, code, kind) } }
    val cs = MaterialTheme.colorScheme
    if (fam != null) {
        Text(fam.desc, style = MaterialTheme.typography.bodyLarge)
        kb.drive(listOf(fam.id))?.let { Text("${it.label} · ${it.text}", style = MaterialTheme.typography.bodyMedium, color = if (it.level == "stop") cs.error else cs.onSurfaceVariant) }
        androidx.compose.runtime.CompositionLocalProvider(LocalFlush provides true) { Column {
            TableHead { HeadCell("흔한 원인", Modifier.weight(0.9f)); HeadCell("왜 이런 코드가 뜨나", Modifier.weight(1.4f)) }
            fam.causes.entries.sortedByDescending { it.value }.take(4).forEachIndexed { i, (id, _) ->
                val c = kb.causes.getValue(id)
                TableRow(i, minHeight = 40.dp) { Text(term(c.name.replace("{t}", fam.target)), Modifier.weight(0.9f).padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium); Text(c.why, Modifier.weight(1.4f), style = MaterialTheme.typography.bodySmall) }
            }
        } }
    }
    NoteLinks(remember(code, kind, brand) { look { dev.semanti.scan.core.diag.Craft.default.forCode(code, kb, kind).map { it.title } } })
    dev.semanti.scan.core.data.ObdEx.get(code)?.takeIf { it.causes.isNotEmpty() }?.let { info ->
        var open by remember(code) { mutableStateOf(false) }
        AssistChip(onClick = { open = !open }, label = { Text(if (open) "영문 참고자료 접기" else "영문 참고자료 ${info.causes.size}개 (OBDex)") })
        if (open) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            info.causes.forEach { (lk, c) -> Text("· $c" + if (lk.isNotEmpty()) "  — 가능성 $lk" else "", style = MaterialTheme.typography.bodyMedium) }
            if (info.symptoms.isNotEmpty()) Text("증상: " + info.symptoms.joinToString(" / "), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            Text("일반적인 경향이에요. 출처: OBDex (CC0)", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

/** 도구를 직접 쓰는 큰 AI 에게 맡길 일(지침서 탐색 등): 앱 안 큰 모델이면 그쪽, 아니면 Claude 앱 */
fun askBigAi(activity: MainActivity, q: String) {
    if (dev.semanti.scan.ai.AiEngine.current(activity)?.backend != null) { dev.semanti.scan.DiagRunner.ask(q); Ui.openAi() } else ClaudeLauncher.open(activity, q)
}
