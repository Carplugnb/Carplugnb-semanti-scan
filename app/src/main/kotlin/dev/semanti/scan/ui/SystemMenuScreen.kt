package dev.semanti.scan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.ListAlt
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.ManageSearch
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.obd.FullScan
import dev.semanti.scan.core.obd.SystemGroup
import dev.semanti.scan.core.obd.SystemResult
import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.Fit

/** 시스템 묶음 줄 색(칸 왼쪽 세로 막대) */
@Composable
fun groupBar(g: SystemGroup) = when (g) {
    SystemGroup.POWERTRAIN -> MaterialTheme.colorScheme.primary
    SystemGroup.CHASSIS -> MaterialTheme.colorScheme.secondary
    SystemGroup.BODY -> MaterialTheme.colorScheme.tertiary
    SystemGroup.NETWORK -> MaterialTheme.colorScheme.outline
}

/** 시스템 한 칸: 왼쪽 묶음 색 막대 · 이름 · 오른쪽 고장 개수(또는 상태) */
@Composable
fun SystemCard(name: String, hex: String, result: SystemResult?, selected: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onClick, color = if (selected) cs.primaryContainer else cs.surfaceContainerLow, shape = MaterialTheme.shapes.extraSmall) {
        Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(5.dp).fillMaxHeight().background(groupBar(SystemGroup.of(name, hex))))
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!hex.startsWith("OBD")) Text(hex, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
            Column(Modifier.width(66.dp).padding(end = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val n = result?.dtcs?.size ?: 0
                if (n > 0) { Text("$n", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = systemStateColor(result!!)); Text(if (result.state == SystemResult.State.FAULT) "고장코드" else "과거", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant) }
                else Text(when (result?.state) { null -> "–"; SystemResult.State.NO_RESPONSE -> "응답 없음"; SystemResult.State.ERROR -> "통신 실패"; else -> "정상" }, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                    color = when (result?.state) { SystemResult.State.OK -> cs.primary; SystemResult.State.ERROR -> cs.error; else -> cs.onSurfaceVariant })
            }
        }
    }
}

private fun parseSystems(s: String): Set<Int> = s.split(',').mapNotNull { it.trim().toIntOrNull(16) }.toSet()

/** 시스템 선택: 이 차의 제어기를 파워트레인·샤시·바디 묶음으로. 고르면 그 시스템의 진단 기능으로 들어가요 */
@Composable
fun SystemSelectScreen() {
    val report by AppGraph.lastReport.collectAsStateWithLifecycle()
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    val shotOpt by Ui.shotOpt.collectAsStateWithLifecycle()
    // 연결 전에는 골라 둔 차의 제조사로 시스템 목록을 보여줘요
    val brand = conn.brand.takeIf { it != Brand.OTHER } ?: veh?.brand ?: conn.brand
    var picking by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(parseSystems(AppGraph.settings.scanSystems)) }
    var showSilent by remember { mutableStateOf(false) }
    LaunchedEffect(shotOpt) { picking = shotOpt == "pick" }
    // 구조상 이 차에 없는 시스템(전기차의 엔진 등)은 빼요
    val all = remember(brand, veh) { FullScan.candidates(brand).filter { (tx, n) -> Fit.system(tx, n, veh).level != Fit.Level.NO } }
    fun st(tx: Int) = report?.systems?.firstOrNull { it.tx.equals("%03X".format(tx), true) }
    val (live, silent) = all.partition { st(it.first)?.state != SystemResult.State.NO_RESPONSE }
    val groups = (if (showSilent) all else live).groupBy { (tx, n) -> SystemGroup.of(n, "%03X".format(tx)) }.toSortedMap(compareBy { it.ordinal })
    fun search(q: Boolean, deep: Boolean, only: Set<Int>?) { Ui.quick.value = q; Ui.deep.value = deep; Ui.only.value = only; Ui.scanOpen.value = true }

    Column(Modifier.fillMaxSize()) {
        LazyVerticalGrid(GridCells.Adaptive(if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600) 170.dp else 210.dp), Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            groups.forEach { (g, list) ->
                item(key = "h${g.name}", span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).background(groupBar(g))); Spacer(Modifier.width(8.dp))
                        Text(g.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    }
                }
                items(list, key = { it.first }) { (tx, name) -> SystemCard(name, "%03X".format(tx), st(tx)) { Ui.system.value = tx to name } }
            }
            if (silent.isNotEmpty()) item(key = "silent", span = { GridItemSpan(maxLineSpan) }) {
                TextButton(onClick = { showSilent = !showSilent }) { Text(if (showSilent) "응답 없던 시스템 숨기기" else "지난 검색에서 응답 없던 시스템 ${silent.size}개 보기") }
            }
        }
        FunctionKeys(listOf(
            FKey("전체 검색", Icons.Outlined.Search) { search(false, false, null) },
            FKey("선택 검색", Icons.Outlined.Checklist) { picking = true },
            FKey("엔진만", Icons.Outlined.Speed) { search(true, false, null) },
            FKey("정밀 검색", Icons.Outlined.ManageSearch) { search(false, true, null) },
            FKey("검색 결과", Icons.AutoMirrored.Outlined.ListAlt, enabled = report != null) { Ui.scanOpen.value = false },
            FKey("차종 선택", Icons.Outlined.DirectionsCar) { Ui.selectVehicle.value = true },
        ))
    }
    if (picking) SystemPickerDialog(brand, picked, veh, onDone = { set ->
        picking = false
        if (set != null) { picked = set; AppGraph.settings.scanSystems = set.joinToString(",") { "%03X".format(it) }; if (set.isNotEmpty()) search(false, false, set) }
    })
}

/** 진단 기능 선택: 고른 시스템에서 할 일을 스캐너와 같은 순서의 목록으로 */
@Composable
fun SystemMenuScreen(activity: MainActivity) {
    val sys by Ui.system.collectAsStateWithLifecycle()
    val report by AppGraph.lastReport.collectAsStateWithLifecycle()
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val cur = sys ?: return
    val tx = cur.first; val name = cur.second
    val hex = "%03X".format(tx)
    val state = report?.systems?.firstOrNull { it.tx.equals(hex, true) }
    class F(val title: String, val note: String, val icon: ImageVector, val go: () -> Unit)
    fun tool(id: String): () -> Unit = { Ui.toolFromList.value = false; Ui.tab.value = Tab.TOOLS; Ui.tool.value = id }
    val items = listOf(
        F("고장코드 진단", state?.let { systemStateText(it) } ?: "", Icons.Outlined.Search) { Ui.quick.value = false; Ui.deep.value = false; Ui.only.value = setOf(tx); Ui.scanOpen.value = true },
        // 엔진 말고 다른 제어기 값은 제조사 항목(확장 센서)으로 읽어요
        if (tx == 0x7E0) F("센서데이터 진단", "", Icons.AutoMirrored.Outlined.ShowChart) { Ui.liveMulti.value = false; Ui.tab.value = Tab.LIVE }
        else F("센서데이터 진단", "제조사 항목", Icons.AutoMirrored.Outlined.ShowChart, tool("signals")),
        F("강제구동", "", Icons.Outlined.PowerSettingsNew, tool("actuator")),
        F("부가기능", "", Icons.Outlined.Build, tool("special")),
        F("시스템 사양", "", Icons.Outlined.Memory, tool("ecuinfo")),
    )
    Column(Modifier.fillMaxSize()) {
        PaneTitle("$name  ·  $hex")
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            items.forEach { f ->
                Row(Modifier.fillMaxWidth().clickable(onClick = f.go).height(64.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(f.icon, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(16.dp))
                    Text(f.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (f.note.isNotBlank()) Text(f.note, style = MaterialTheme.typography.labelLarge, color = if (f.title == "고장코드 진단" && state != null) systemStateColor(state) else MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider()
            }
            if (state != null && state.dtcs.isNotEmpty()) {
                TableHead { HeadCell("고장코드", Modifier.width(100.dp)); HeadCell("고장코드명", Modifier.weight(1f)); HeadCell("상태", Modifier.width(56.dp)) }
                state.dtcs.forEachIndexed { i, d -> TableRow(i, onClick = { Ui.scanOpen.value = false }) {
                    Text(d.full, Modifier.width(100.dp), fontWeight = FontWeight.SemiBold); Text(d.description, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Box(Modifier.width(56.dp)) { DtcStateChip(d) }
                } }
            }
            if (!conn.connected) Text("통신이 연결되지 않았어요. 위 차량 줄 오른쪽을 눌러 연결해 주세요.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        FunctionKeys(listOf(
            FKey("고장코드", Icons.Outlined.Search, onClick = items[0].go), FKey("센서데이터", Icons.AutoMirrored.Outlined.ShowChart, onClick = items[1].go),
            FKey("강제구동", Icons.Outlined.PowerSettingsNew, onClick = items[2].go), FKey("부가기능", Icons.Outlined.Build, onClick = items[3].go),
        ))
    }
}
