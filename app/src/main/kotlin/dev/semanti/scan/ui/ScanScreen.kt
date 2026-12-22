package dev.semanti.scan.ui

import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.foundation.background
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Splitscreen
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.ClaudeLauncher
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.FullScan
import dev.semanti.scan.core.obd.Mode06Result
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.SystemResult
import dev.semanti.scan.core.obd.SystemGroup
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Refresh
import dev.semanti.scan.core.uds.UdsService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 소거할 고장코드가 있는지(한 시스템만 볼 때는 그 시스템만) */
private fun targetsHaveCodes(r: dev.semanti.scan.core.obd.ScanReport, focusHex: String?): Boolean =
    if (focusHex == null) r.systems.any { it.dtcs.isNotEmpty() } || r.obdDtcs.isNotEmpty()
    else r.systems.any { it.tx.equals(focusHex, true) && it.dtcs.isNotEmpty() } || (focusHex == "7E0" && r.obdDtcs.isNotEmpty())

/** 에어백(SRS) 시스템 — 전체 지우기에서 빼요 */
private fun isAirbag(s: SystemResult) = s.tx.uppercase() in setOf("7D2", "7DA") || Regex("에어백|SRS|ACU|SDM", RegexOption.IGNORE_CASE).containsMatchIn(s.name)

/** 시스템 상태를 스캐너에서 쓰는 말로(고장 n · 고장코드 없음 · 진단통신 실패 · 응답 없음) */
fun systemStateText(s: SystemResult): String = when (s.state) {
    SystemResult.State.FAULT -> "고장 ${s.dtcs.size}"
    SystemResult.State.NO_RESPONSE -> "응답 없음"
    SystemResult.State.ERROR -> "진단통신 실패"
    else -> if (s.dtcs.isEmpty()) "고장코드 없음" else "과거 ${s.dtcs.size}"
}

@Composable
fun systemStateColor(s: SystemResult): androidx.compose.ui.graphics.Color = when (s.state) {
    SystemResult.State.FAULT, SystemResult.State.ERROR -> MaterialTheme.colorScheme.error
    SystemResult.State.OK -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** 시스템 묶음 색: 테마 색 역할만 써요(파워트레인=primary, 샤시=secondary, 바디=tertiary, 네트워크=회색) */
@Composable
fun groupColors(g: SystemGroup): Pair<androidx.compose.ui.graphics.Color, androidx.compose.ui.graphics.Color> = when (g) {
    SystemGroup.POWERTRAIN -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    SystemGroup.CHASSIS -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    SystemGroup.BODY -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
    SystemGroup.NETWORK -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
fun GroupPill(g: SystemGroup) {
    val (bg, fg) = groupColors(g)
    androidx.compose.material3.Surface(color = bg, shape = MaterialTheme.shapes.small) {
        Text(g.letter.toString(), color = fg, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp))
    }
}

@Composable
fun DtcStateChip(d: Dtc) {
    val st = d.state()
    val (bg, fg) = when (st) {
        "현재", "확정", "영구" -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        "대기" -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
    androidx.compose.material3.Surface(color = bg, shape = MaterialTheme.shapes.small) { Text(st, color = fg, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ScanScreen(activity: MainActivity) {
    val open by Ui.scanOpen.collectAsStateWithLifecycle()
    val quick by Ui.quick.collectAsStateWithLifecycle()
    val report by AppGraph.lastReport.collectAsStateWithLifecycle()
    var progress by remember { mutableStateOf<Pair<String, Float>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(0) }
    var group by remember { mutableStateOf<SystemGroup?>(null) }
    var byCode by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<String?>(null) }
    var selCode by remember { mutableStateOf<String?>(null) }   // 표에서 고른 코드(상세에서 이것만 보여요)
    var toast by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    // 시스템 기능 메뉴에서 '고장코드 진단'으로 들어왔으면 그 시스템만 다뤄요(검색·목록·소거 모두)
    val focus by Ui.system.collectAsStateWithLifecycle()
    val focusHex = focus?.first?.let { "%03X".format(it) }

    fun run(q: Boolean) = scope.launch {
        error = null; progress = "시작" to 0f
        if (focus != null && Ui.only.value == null) Ui.only.value = setOf(focus!!.first)
        val only = Ui.only.value
        dev.semanti.scan.FieldLog.event("스캔", if (q) "엔진만" else if (only != null) "선택 ${only.size}개: " + only.joinToString(",") { "%03X".format(it) } else if (Ui.deep.value) "정밀" else "전체")
        val r = withContext(Dispatchers.IO) {
            runCatching {
                if (AppGraph.elm == null) AppGraph.connect(false)
                val e = AppGraph.elm ?: throw IllegalStateException(AppGraph.conn.value.error ?: "어댑터가 연결되지 않았어요")
                val brand = AppGraph.conn.value.brand.takeIf { it != dev.semanti.scan.core.vehicle.Brand.OTHER } ?: AppGraph.currentVehicle.value?.brand
                // 이 차에 구조상 없는 제어기(전기차 엔진, 수동차 TCU 등)는 묻지 않아요. 정밀 스캔은 전부 훑어요
                val skip = if (Ui.deep.value || only != null) emptySet() else dev.semanti.scan.core.vehicle.Fit.skipOnScan(FullScan.candidates(brand), AppGraph.currentVehicle.value)
                if (skip.isNotEmpty()) dev.semanti.scan.FieldLog.event("스캔", "이 차에 없는 시스템 건너뜀: " + skip.joinToString(",") { "%03X".format(it) })
                FullScan(e).run(AppGraph.conn.value.vin, q, Ui.deep.value, only, brand, skip) { t, f -> progress = t to f }.also { Ui.deep.value = false; Ui.only.value = null }
            }
        }
        progress = null
        r.onSuccess { fresh ->
            // 한 시스템만 다시 읽은 결과는 지난 전체 검색 결과에 끼워 넣어요(다른 시스템 상태가 지워지지 않게)
            val prev = AppGraph.lastReport.value
            val it = if (focus != null && only != null && prev != null && prev.vin == fresh.vin) prev.copy(
                startedAt = fresh.startedAt, seconds = fresh.seconds,
                obdDtcs = if (0x7E0 in only) fresh.obdDtcs else prev.obdDtcs, readiness = if (0x7E0 in only) fresh.readiness else prev.readiness,
                systems = prev.systems.map { o -> fresh.systems.firstOrNull { n -> n.tx == o.tx } ?: o } + fresh.systems.filter { n -> prev.systems.none { o -> o.tx == n.tx } }) else fresh
            AppGraph.lastReport.value = it; runCatching { AppGraph.history.save(it.toMap()) }
            dev.semanti.scan.FieldLog.event("스캔 끝", "%.1f초 · 고장 %d · 정상 %d · 무응답 %d · 오류 %d".format(it.seconds, it.faultCount, it.okCount, it.silentCount, it.systems.count { s -> s.state == SystemResult.State.ERROR }))
            selected = null; selCode = null; Ui.scanOpen.value = false
            // 지금 차량 기록에 이번 결과 한 줄 남기기
            AppGraph.currentVehicle.value?.let { v ->
                val codes = it.systems.flatMap { s -> s.dtcs.map { d -> d.full } } + it.obdDtcs.map { d -> d.full }
                // 전체 스캔이면 실제로 응답한 제어기를 기억해요(다음부터 이 차에 있는 시스템만 골라 보여 줌)
                val full = !q && only == null && it.systems.isNotEmpty()
                val seen = it.systems.filter { s -> s.state != SystemResult.State.NO_RESPONSE && s.tx.length == 3 }.map { s -> s.tx.uppercase() }
                val nv = v.copy(updatedAt = System.currentTimeMillis(), lastSummary = if (codes.isEmpty()) "고장코드 없음" else "고장 ${codes.distinct().size}개 · " + codes.distinct().take(5).joinToString())
                    .let { x -> if (full && seen.isNotEmpty()) x.copy(ecus = seen, ecusCheckedAt = System.currentTimeMillis()) else x }
                AppGraph.saveVehicles(dev.semanti.scan.core.vehicle.VehicleRecord.upsert(AppGraph.vehicles.value, nv))
                AppGraph.vehicles.value.firstOrNull { x -> x.id == v.id }?.let { x -> AppGraph.currentVehicle.value = x }
            }
        }.onFailure { error = it.message; dev.semanti.scan.FieldLog.event("오류", "스캔 실패: ${it.message}") }
    }
    fun rescan(tx: String, name: String) = scope.launch {
        toast = "$name 재검색 중…"
        val one = withContext(Dispatchers.IO) { runCatching { FullScan(AppGraph.elm ?: error("연결 안 됨")).scanOne(tx, name) } }
        one.onSuccess { sr -> AppGraph.lastReport.value?.let { r -> AppGraph.lastReport.value = if (tx == "OBD") r.copy(obdDtcs = sr.dtcs) else r.copy(systems = r.systems.map { if (it.tx == tx) sr else it }) }; toast = "$name: ${sr.state.label}" + if (sr.dtcs.isNotEmpty()) " · 코드 ${sr.dtcs.size}개" else "" }
            .onFailure { toast = "재검색 실패: ${it.message}" }
    }
    fun clearAll() = scope.launch {
        val r = AppGraph.lastReport.value ?: return@launch
        toast = if (focusHex != null) "${focus?.second} 고장코드 소거 중…" else "전체 고장코드 소거 중…"
        val msg = withContext(Dispatchers.IO) {
            runCatching {
                val e = AppGraph.elm ?: error("연결 안 됨")
                var ok = 0; var fail = 0
                // 한 시스템 안에 들어와 있으면 그 시스템만 소거해요(다른 시스템 코드는 건드리지 않음)
                val targets = r.systems.filter { focusHex == null || it.tx.equals(focusHex, true) }
                targets.filter { it.dtcs.isNotEmpty() && !it.tx.startsWith("BMW") && !isAirbag(it) }.forEach { s -> if (runCatching { UdsService(e).clearDtcs(s.tx).positive }.getOrDefault(false)) ok++ else fail++ }
                if (r.obdDtcs.isNotEmpty() && (focusHex == null || focusHex == "7E0")) runCatching { ObdService(e).clearDtcs() }
                "소거한 시스템 $ok 개" + (if (fail > 0) " · 못 지움 $fail 개" else "") + (if (targets.any { isAirbag(it) && it.dtcs.isNotEmpty() }) " · 에어백은 건너뜀(시스템 상세에서 따로 소거하세요)" else "")
            }.getOrElse { "실패: ${it.message}" }
        }
        toast = "$msg · 재검색해서 확인하세요"
    }
    LaunchedEffect(open) { if (open == true) run(quick) }
    val shotOpt by Ui.shotOpt.collectAsStateWithLifecycle()
    LaunchedEffect(shotOpt) { byCode = shotOpt == "codes" || shotOpt == "detail"; if (shotOpt == "detail") AppGraph.lastReport.value?.systems?.firstOrNull { it.state == SystemResult.State.FAULT }?.let { selected = it.tx; selCode = it.dtcs.firstOrNull()?.full } }

    var full by remember { mutableStateOf(false) }      // 상세를 화면 가득
    var finding by remember { mutableStateOf(false) }   // 찾기 줄
    val aiAsk: () -> Unit = {
        AppGraph.lastReport.value?.let { r ->
            val one = focusHex?.let { h -> r.systems.firstOrNull { it.tx.equals(h, true) } }
            ClaudeLauncher.open(activity, if (one != null) "${one.name} 고장코드 진단 결과야. 원인 후보와 점검 순서를 정리해 줘.\n" + Json.stringify(one.toMap())
                else "차량 전체 고장코드 검색 결과야. 원인 후보와 점검 순서를 정리해 줘.\n" + Json.stringify(r.toMap()))
        }
    }
    // 한 시스템만 볼 때는 바로 고장코드 표로
    val codeView = byCode || focusHex != null

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > 840.dp
        val narrow = maxWidth < 600.dp
        Column(Modifier.fillMaxSize()) {
            val r = report
            if (focusHex != null) PaneTitle("${focus?.second}  ·  $focusHex")
            else Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                    listOf("시스템", "고장코드").forEachIndexed { i, l -> SegmentedButton(selected = byCode == (i == 1), onClick = { byCode = i == 1 }, shape = SegmentedButtonDefaults.itemShape(i, 2), icon = {}) { Text(l, maxLines = 1) } }
                }
                if (r != null) Column(Modifier.padding(start = 12.dp), horizontalAlignment = Alignment.End) {
                    Text("검색 시간 ${"%.1f".format(r.seconds)}초", style = MaterialTheme.typography.labelMedium)
                    Text(java.text.SimpleDateFormat("M/d HH:mm", java.util.Locale.KOREA).format(java.util.Date(r.startedAt)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            progress?.let { (t, f) ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("통신 중 · $t", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1); Text("${(f * 100).toInt()}%", style = MaterialTheme.typography.labelLarge)
                }
                LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth())
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp)) }
            toast?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) }
            if (r == null) Spacer(Modifier.weight(1f)) else {
                fun matchQ(s: SystemResult) = query.isBlank() || s.name.contains(query, true) || s.tx.contains(query, true) || s.dtcs.any { it.full.contains(query, true) || it.description.contains(query) }
                val shown = r.systems.filter { s ->
                    (codeView || when (filter) { 1 -> s.state == SystemResult.State.FAULT || s.state == SystemResult.State.ERROR; 2 -> s.state == SystemResult.State.OK; 3 -> s.state == SystemResult.State.NO_RESPONSE; else -> true }) &&
                        (group == null || SystemGroup.of(s.name, s.tx) == group) && matchQ(s) && (focusHex == null || s.tx.equals(focusHex, true))
                }.sortedBy { SystemGroup.of(it.name, it.tx).ordinal }
                val obdSys = SystemResult("OBD", "표준 OBD (배출가스)", if (r.obdDtcs.isEmpty()) SystemResult.State.OK else SystemResult.State.FAULT, "OBD-II", r.obdDtcs)
                val obdOk = (r.obdDtcs.isNotEmpty() || r.readiness.isNotEmpty()) && (group == null || group == SystemGroup.POWERTRAIN) && (focusHex == null || focusHex == "7E0")
                val list: @Composable (Modifier) -> Unit = { m ->
                    Column(m) {
                        if (focusHex == null) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (!codeView) listOf("전체 ${r.systems.size}", "고장 ${r.faultCount}", "정상 ${r.okCount}", "응답 없음 ${r.silentCount}").forEachIndexed { i, l -> androidx.compose.material3.FilterChip(selected = filter == i, onClick = { filter = i }, label = { Text(l) }) }
                            SystemGroup.entries.forEach { g -> androidx.compose.material3.FilterChip(selected = group == g, onClick = { group = if (group == g) null else g }, label = { Text(g.label) },
                                leadingIcon = { androidx.compose.foundation.layout.Box(Modifier.width(5.dp).height(18.dp).background(groupBar(g))) }) }
                        }
                        if (finding) androidx.compose.material3.OutlinedTextField(query, { query = it }, placeholder = { Text("시스템·코드 찾기") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp))
                        if (!codeView) androidx.compose.foundation.lazy.grid.LazyVerticalGrid(androidx.compose.foundation.lazy.grid.GridCells.Adaptive(if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600) 170.dp else 210.dp), Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (obdOk && filter < 2 && query.isBlank()) item { SystemCard(obdSys.name, "OBD", obdSys, selected == "OBD") { selected = "OBD"; selCode = null } }
                            items(shown.size) { i -> shown[i].let { s -> SystemCard(s.name, s.tx, s, selected == s.tx) { selected = s.tx; selCode = null } } }
                        } else {
                            val codes = shown.flatMap { s -> s.dtcs.filter { d -> query.isBlank() || d.full.contains(query, true) || d.description.contains(query) || s.name.contains(query, true) }.map { s to it } } +
                                // 같은 코드가 엔진 줄에 이미 있으면 표준 OBD 쪽은 겹쳐 보여주지 않아요
                                (if (obdOk) r.obdDtcs.filter { o -> shown.none { s -> s.dtcs.any { it.full == o.full } } }.map { obdSys to it } else emptyList())
                            TableHead {
                                if (focusHex == null && !narrow) HeadCell("시스템", Modifier.width(130.dp))
                                HeadCell("고장코드", Modifier.width(96.dp)); HeadCell("고장코드명", Modifier.weight(1f)); HeadCell("상태", Modifier.width(56.dp), androidx.compose.ui.text.style.TextAlign.Center)
                            }
                            LazyColumn(Modifier.weight(1f)) {
                                if (codes.isEmpty()) item { Text(if (progress != null) "" else "고장코드가 없습니다", Modifier.fillMaxWidth().padding(28.dp), style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                                items(codes.size) { i ->
                                    val (s, d) = codes[i]
                                    TableRow(i, selected = selected == s.tx && selCode == d.full, onClick = { selected = s.tx; selCode = d.full }) {
                                        if (focusHex == null && !narrow) Text(s.name, Modifier.width(130.dp).padding(end = 6.dp), style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                        Column(Modifier.width(96.dp)) {
                                            Text(d.full, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                                            if (focusHex == null && narrow) Text(s.name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                        }
                                        Text(d.description, Modifier.weight(1f).padding(end = 6.dp), style = MaterialTheme.typography.bodyMedium)
                                        androidx.compose.foundation.layout.Box(Modifier.width(56.dp), contentAlignment = Alignment.Center) { DtcStateChip(d) }
                                    }
                                }
                            }
                        }
                    }
                }
                val pane: @Composable (Modifier) -> Unit = { m ->
                    Column(m) {
                        val sr = if (selected == "OBD") obdSys else r.systems.firstOrNull { it.tx == selected }
                        PaneTitle((sr?.name ?: "") + " 상세" + (sr?.dtcs?.size?.takeIf { it > 0 }?.let { " · 고장코드 $it" } ?: "")) {
                            IconButton(onClick = { full = !full }) { Icon(if (full) Icons.Outlined.UnfoldLess else Icons.Outlined.UnfoldMore, if (full) "작게" else "크게") }
                            IconButton(onClick = { selected = null; full = false }) { Icon(Icons.Outlined.Close, "닫기") }
                        }
                        Detail(activity, selected, Modifier.weight(1f).fillMaxWidth(), onRescan = { tx, name -> rescan(tx, name) }, only = selCode)
                    }
                }
                val open = selected != null
                if (open && full) pane(Modifier.weight(1f).fillMaxWidth())
                else if (wide) Row(Modifier.weight(1f).fillMaxWidth()) {
                    list(Modifier.weight(1f))
                    if (open) { androidx.compose.material3.VerticalDivider(); pane(Modifier.weight(0.9f)) }
                } else {
                    list(Modifier.weight(1f).fillMaxWidth())
                    if (open) pane(Modifier.weight(1f).fillMaxWidth())
                }
            }
            // 바닥 기능키(스캐너와 같은 자리)
            val busy = progress != null
            FunctionKeys(
                listOfNotNull(
                    FKey("재검색", Icons.Outlined.Refresh, enabled = !busy) { run(false) },
                    FKey(if (focusHex != null) "소거" else "전체 소거", Icons.Outlined.DeleteOutline, enabled = !busy && r != null && targetsHaveCodes(r, focusHex), hold = true, danger = true) { clearAll() },
                    FKey("센서데이터", Icons.AutoMirrored.Outlined.ShowChart) { Ui.liveMulti.value = false; Ui.tab.value = Tab.LIVE },
                    FKey("강제구동", Icons.Outlined.PowerSettingsNew) { Ui.toolFromList.value = false; Ui.tab.value = Tab.TOOLS; Ui.tool.value = "actuator" },
                    FKey("부가기능", Icons.Outlined.Build) { Ui.toolFromList.value = false; Ui.tab.value = Tab.TOOLS; Ui.tool.value = "special" },
                    FKey("AI 분석", Icons.Outlined.SmartToy, enabled = r != null, onClick = aiAsk),
                ),
                listOf(
                    FKey("찾기", Icons.Outlined.Search, selected = finding) { finding = !finding; if (!finding) query = "" },
                    FKey("진단 리포트", Icons.Outlined.Description) { Ui.toolFromList.value = false; Ui.tab.value = Tab.TOOLS; Ui.tool.value = "report" },
                ),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Detail(activity: MainActivity, tx: String?, modifier: Modifier, onRescan: (String, String) -> Unit, only: String? = null) {
    val report by AppGraph.lastReport.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var extra by remember(tx) { mutableStateOf<String?>(null) }
    var mode06 by remember(tx) { mutableStateOf<List<Mode06Result>>(emptyList()) }
    val r = report ?: return
    val isObd = tx == "OBD"
    val sys = r.systems.firstOrNull { it.tx == tx }
    if (!isObd && sys == null) { Text("시스템을 골라 주세요", modifier = modifier.padding(24.dp)); return }
    val allDtcs: List<Dtc> = if (isObd) r.obdDtcs else sys!!.dtcs
    val dtcs = allDtcs.filter { it.full == only }.ifEmpty { allDtcs }
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val sysName = if (isObd) "표준 OBD" else sys!!.name
        val grp = if (isObd) SystemGroup.POWERTRAIN else SystemGroup.of(sys!!.name, sys.tx)
        Row(verticalAlignment = Alignment.CenterVertically) {
            GroupPill(grp); Spacer(Modifier.width(8.dp))
            Text(if (isObd) "표준 OBD" else "${sys!!.name} · ${sys.tx}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            androidx.compose.material3.TextButton(onClick = { onRescan(if (isObd) "OBD" else sys!!.tx, sysName) }) { Text("이 시스템 재검색") }
        }
        // 스마트 링크(지스캔): 이 시스템과 관련된 기능으로 바로 가기
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (grp == SystemGroup.POWERTRAIN) SuggestionChip(onClick = { Ui.liveMulti.value = false; Ui.tab.value = Tab.LIVE }, label = { Text("센서데이터 진단") })
            SuggestionChip(onClick = { Ui.tab.value = Tab.TOOLS; Ui.tool.value = "actuator" }, label = { Text("강제구동") })
            SuggestionChip(onClick = { Ui.tab.value = Tab.TOOLS; Ui.tool.value = "special" }, label = { Text("부가기능") })
            if (!isObd) SuggestionChip(onClick = { Ui.tab.value = Tab.TOOLS; Ui.tool.value = "ecuinfo" }, label = { Text("시스템 사양") })
        }
        if (dtcs.isEmpty()) Text("고장코드 없음", style = MaterialTheme.typography.headlineSmall)
        dtcs.forEach { d ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(d.full, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                val shop by Ui.shopTerms.collectAsStateWithLifecycle()
                val notes by dev.semanti.scan.DtcNotes.notes.collectAsStateWithLifecycle()
                Text(term(remember(d.code, notes) { d.description }, shop), style = MaterialTheme.typography.titleMedium)
                var editing by remember(d.code) { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(remember(d.code, notes) { dev.semanti.scan.core.obd.DtcText.source(d.code) } + (notes[d.code.take(5)]?.source?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f, fill = false))
                    androidx.compose.material3.TextButton(onClick = { editing = true }) { Text(if (notes.containsKey(d.code.take(5))) "설명 고치기" else "설명 적기") }
                }
                if (editing) {
                    var txt by remember { mutableStateOf(notes[d.code.take(5)]?.text ?: "") }
                    androidx.compose.material3.AlertDialog(onDismissRequest = { editing = false }, title = { Text("${d.code} 설명") },
                        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("정비지침서나 경험으로 확인한 뜻을 한 줄로 적어 두면 이 태블릿에서 계속 보여요(최대 80자). 비우고 저장하면 지워요.", style = MaterialTheme.typography.bodySmall)
                            androidx.compose.material3.OutlinedTextField(txt, { txt = it.take(80) }, singleLine = false, minLines = 2, modifier = Modifier.fillMaxWidth())
                        } },
                        confirmButton = { Button(onClick = { dev.semanti.scan.DtcNotes.save(d.code, txt, "직접 적음"); editing = false }) { Text("저장") } },
                        dismissButton = { androidx.compose.material3.TextButton(onClick = { editing = false }) { Text("취소") } })
                }
                // 현대·기아: 이 코드를 다룬 제조사 기술회보(NHTSA 공개 원문)
                run {
                    val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle()
                    val conn by AppGraph.conn.collectAsStateWithLifecycle()
                    val b = conn.brand.takeIf { it != dev.semanti.scan.core.vehicle.Brand.OTHER } ?: veh?.brand
                    val list = remember(d.code, b, veh) { dev.semanti.scan.core.data.HkDtc.bulletins(d.code, b, veh?.model, veh?.year) }
                    if (list.isNotEmpty()) {
                        var all by remember(d.code) { mutableStateOf(false) }
                        val fit = list.count { it.fits(veh?.model, veh?.year) }
                        Text("제조사 기술회보 ${list.size}건" + if (fit > 0) " · 이 차에 맞는 것 ${fit}건" else "", style = MaterialTheme.typography.titleSmall)
                        Text("미국 NHTSA 에 공개된 북미용 원문(영문 PDF)이에요. 국내 차와 부품·절차가 다를 수 있어요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        (if (all) list else list.take(3)).forEach { t ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text((if (t.fits(veh?.model, veh?.year)) "● " else "") + "${t.number} · ${t.date}", style = MaterialTheme.typography.bodyMedium)
                                    Text(t.cars.joinToString { it.label }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                                }
                                androidx.compose.material3.TextButton(onClick = { runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(t.url))) } }) { Text("원문") }
                            }
                        }
                        if (list.size > 3) androidx.compose.material3.TextButton(onClick = { all = !all }) { Text(if (all) "접기" else "${list.size - 3}건 더 보기") }
                    }
                }
                // 자료에 없는 코드: AI 가 아는 뜻을 '추정'으로 보여 주고, 맞다고 확인하면 이 기기에 저장해요
                if (remember(d.code, notes) { dev.semanti.scan.core.obd.DtcText.unsure(d.code) }) {
                    var guess by remember(d.code) { mutableStateOf<String?>(null) }
                    var asking by remember(d.code) { mutableStateOf(false) }
                    var gmsg by remember(d.code) { mutableStateOf<String?>(null) }
                    androidx.compose.material3.Card(colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("이 코드의 정확한 뜻이 앱 자료에 없어요.", style = MaterialTheme.typography.titleSmall)
                            guess?.let { g ->
                                Text("AI 추정: $g", style = MaterialTheme.typography.titleMedium)
                                Text("AI 가 기억하는 내용이라 틀릴 수 있어요. 정비지침서나 실제 점검으로 맞는지 확인한 뒤 저장하세요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            gmsg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (guess == null) FilledTonalButton(enabled = !asking, onClick = {
                                    if (AppGraph.settings.aiMode != "in_app") {
                                        ClaudeLauncher.open(activity, "${AppGraph.conn.value.brand.label} 차에서 ${d.full} 코드가 떴는데 앱 자료에 뜻이 없어. 이 제조사에서 이 코드의 뜻을 아는 대로 알려 주고, 확실하지 않으면 그렇다고 말해 줘.")
                                    } else {
                                        asking = true; gmsg = "AI 에게 묻는 중…"
                                        scope.launch {
                                            val v = AppGraph.currentVehicle.value
                                            val r = withContext(Dispatchers.IO) { runCatching { dev.semanti.scan.ai.AiQuick.dtcMeaning(activity.applicationContext, d.code.take(5), AppGraph.conn.value.brand.label, listOfNotNull(v?.model, v?.generation, v?.year?.toString()).filter { it.isNotBlank() }.joinToString(" ")) } }
                                            asking = false
                                            r.onSuccess { g -> guess = g; gmsg = if (g == null) "AI 도 이 코드의 뜻을 모른대요. 정비지침서에서 찾아보세요." else null }
                                                .onFailure { gmsg = "AI 에게 묻지 못했어요: ${it.message}" }
                                        }
                                    }
                                }) { Text("AI 추정 보기") }
                                else {
                                    Button(onClick = { dev.semanti.scan.DtcNotes.save(d.code, guess!!, "AI 추정 · 내가 확인함"); guess = null }) { Text("맞아요, 저장") }
                                    androidx.compose.material3.TextButton(onClick = { guess = null }) { Text("버리기") }
                                }
                                OutlinedButton(onClick = {
                                    val q = "정비지침서 사이트에서 ${d.full} 코드의 뜻을 manual_browser 로 직접 찾아 줘. 로그인은 내가 해 뒀어. " +
                                        "찾으면 save_dtc_note 로 내 말로 쓴 한 줄 설명(80자 이내)과 출처(차종·연식)를 저장하고, 못 찾으면 못 찾았다고 말해 줘."
                                    if (AppGraph.settings.aiMode == "in_app") { Ui.aiDraft.value = q; Ui.tab.value = Tab.AI } else ClaudeLauncher.open(activity, q)
                                }) { Text("정비지침서에서 뜻 찾기") }
                            }
                        }
                    }
                }
                // 상태정보(지스캔): 현재·과거, 경고등, 이번 주행 진단 완료 여부
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DtcStateChip(d)
                    d.milRequested?.let { Text(if (it) "경고등 켜짐 요청" else "경고등 요청 없음", style = MaterialTheme.typography.bodyMedium) }
                    d.testIncompleteThisCycle?.let { Text(if (it) "· 이번 주행 진단 아직 안 끝남" else "· 이번 주행 진단 끝남", style = MaterialTheme.typography.bodyMedium) }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SuggestionChip(onClick = {}, label = { Text(d.kind.label) })
                    d.statusFlags().forEach { f -> SuggestionChip(onClick = {}, label = { Text(f) }) }
                    if (d.ecu.isNotEmpty() && isObd) SuggestionChip(onClick = {}, label = { Text("ECU ${d.ecu}") })
                }
                dev.semanti.scan.core.data.ObdEx.get(d.code)?.takeIf { it.causes.isNotEmpty() }?.let { info ->
                    var open by remember(d.code) { mutableStateOf(false) }
                    androidx.compose.material3.TextButton(onClick = { open = !open }) { Text(if (open) "흔한 원인 접기" else "흔한 원인 ${info.causes.size}개 보기 (영문 참고자료)") }
                    if (open) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        info.causes.forEach { (lk, c) -> Text("· $c" + if (lk.isNotEmpty()) "  — 가능성 $lk" else "", style = MaterialTheme.typography.bodyMedium) }
                        if (info.symptoms.isNotEmpty()) Text("증상: " + info.symptoms.joinToString(" / "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("일반적인 경향이에요. 이 차에서 맞는지는 실시간 데이터로 확인하세요. 출처: OBDex (CC0)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val brand = AppGraph.conn.value.brand.label
                        ClaudeLauncher.open(activity, "$brand 차에서 ${d.full} [${d.description}] (${d.kind.label}${d.statusFlags().takeIf { it.isNotEmpty() }?.joinToString(", ", " · ") ?: ""}) 코드가 떴어. " + (if (Ui.shopTerms.value) "표준어로 답하되 현장용어를 괄호로 덧붙여 줘(shop_terms 참고). " else "") +
                            "연결된 Semanti Scan 도구로 프리즈 프레임과 관련 데이터를 더 읽고 원인 후보와 점검 순서를 알려 줘.")
                    }) { Text("Claude에게 묻기") }
                    FilledTonalButton(onClick = {
                        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode("${AppGraph.conn.value.brand.label} ${d.code}"))))
                    }) { Text("웹에서 찾기") }
                    OutlinedButton(onClick = {
                        val q = "정비지침서 사이트에서 ${d.full} [${d.description}] 관련 고장 진단 절차와 규정값을 manual_browser 로 직접 찾아서 정리해 줘. 로그인은 내가 해 뒀어. " +
                            "이 코드의 뜻을 찾으면 save_dtc_note 로 내 말로 쓴 한 줄 설명(80자 이내)과 출처(차종·연식)를 저장해 줘."
                        if (AppGraph.settings.aiMode == "in_app") { Ui.aiDraft.value = q; Ui.tab.value = Tab.AI } else ClaudeLauncher.open(activity, q)
                    }) { Text("정비지침서에서 AI가 찾기") }
                    if (!isObd) OutlinedButton(onClick = {
                        scope.launch {
                            extra = withContext(Dispatchers.IO) {
                                runCatching {
                                    val u = UdsService(AppGraph.elm ?: error("연결 안 됨"))
                                    val snap = dev.semanti.scan.core.uds.UdsExtras.snapshot(u, sys!!.tx, d.code, d.ftb)
                                    val ext = dev.semanti.scan.core.uds.UdsExtras.extended(u, sys.tx, d.code, d.ftb)
                                    "${d.full} 상세\n· 스냅샷: " + (if (snap["ok"] == true) (snap["records"] as List<*>).joinToString("; ") { r -> (r as Map<*, *>).let { m -> "레코드 ${m["record"]}" + (m["did"]?.let { " · DID $it = ${m["data"]}" } ?: " · ${m["raw"]}") } }.ifEmpty { "저장된 스냅샷 없음" } else "읽기 거부 (${snap["reason"]})") +
                                        "\n· 확장 데이터: " + (if (ext["ok"] == true) (ext["records"] as List<*>).joinToString { r -> (r as Map<*, *>).let { "레코드 ${it["record"]} = ${it["value"]}" } }.ifEmpty { ext["raw"].toString() } else "읽기 거부 (${ext["reason"]})") +
                                        "\n레코드 01 은 많은 차에서 발생 횟수예요. 뜻은 제조사마다 달라요."
                                }.getOrElse { "실패: ${it.message}" }
                            }
                        }
                    }) { Text("고장상황 데이터 · 발생 횟수") }
                    if (d.code.startsWith("P030")) OutlinedButton(onClick = {
                        scope.launch { mode06 = withContext(Dispatchers.IO) { runCatching { AppGraph.elm?.let { ObdService(it).mode06((0xA1..0xAD).toList()) } ?: emptyList() }.getOrElse { extra = it.message; emptyList() } } }
                    }) { Text("실린더별 실화") }
                }
            }
        }
        if (mode06.isNotEmpty()) {
            SectionTitle("Mode 06 · 실화 카운트")
            mode06.filter { it.tid == 0x0B || it.tid == 0x0C }.forEach { m -> KeyValueRow(dev.semanti.scan.core.obd.Mode06Names.mid(m.mid) + " · " + dev.semanti.scan.core.obd.Mode06Names.tid(m.mid, m.tid), m.value.toString()) }
        }
        if (isObd) {
            r.readiness.forEach { rd ->
                SectionTitle("레디니스 · ${rd.ecu}")
                rd.monitors.filter { it.available }.forEach { m -> KeyValueRow(m.name, if (m.complete) "완료" else "미완료") }
            }
            OutlinedButton(onClick = {
                scope.launch {
                    extra = withContext(Dispatchers.IO) {
                        runCatching { AppGraph.elm?.let { e -> ObdService(e).freezeFrame().joinToString("\n\n") { f -> "${f.ecu} · ${f.dtc ?: "-"}\n" + f.values.joinToString("\n") { "${it.def.name}: ${"%.1f".format(it.value)} ${it.def.unit}" } } } ?: "연결 안 됨" }.getOrElse { it.message }
                    }
                }
            }) { Text("프리즈 프레임 읽기") }
            OutlinedButton(onClick = {
                scope.launch {
                    extra = withContext(Dispatchers.IO) {
                        runCatching { AppGraph.elm?.let { e -> ObdService(e).readiness(thisCycle = true).joinToString("\n\n") { rd -> "이번 주행 모니터 · ${rd.ecu}\n" + rd.monitors.filter { it.available }.joinToString("\n") { m -> "${m.name}: ${if (m.complete) "완료" else "미완료"}" } } } ?: "연결 안 됨" }.getOrElse { it.message }
                    }
                }
            }) { Text("이번 주행 모니터") }
        }
        extra?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (dtcs.isNotEmpty()) {
            Text("소거 전에: 차속 0 · 시동 끔(IG ON) · 소거하면 레디니스도 초기화돼요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HoldButton("길게 눌러 소거") {
                scope.launch {
                    extra = withContext(Dispatchers.IO) {
                        runCatching {
                            val e = AppGraph.elm ?: error("연결 안 됨")
                            if (isObd) "지움: " + ObdService(e).clearDtcs() else UdsService(e).clearDtcs(sys!!.tx).toMap().toString()
                        }.getOrElse { "실패: ${it.message}" }
                    }
                }
            }
        }
    }
}
