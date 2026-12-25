package dev.semanti.scan.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.heavy.HeavyEcus
import dev.semanti.scan.core.heavy.Volts
import dev.semanti.scan.core.obd.SystemGroup
import dev.semanti.scan.core.obd.SystemResult
import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.Fit

/** 시스템 한 칸: 이름과 상태. 고장이 있으면 카드 전체가 error 색이라 멀리서도 보여요 */
@Composable
fun SystemCard(name: String, hex: String, result: SystemResult?, selected: Boolean = false, modifier: Modifier = Modifier, wait: String? = null, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography
    val n = result?.dtcs?.size ?: 0; val fault = n > 0 && result!!.state == SystemResult.State.FAULT; val quiet = n == 0 && (result != null && result.state != SystemResult.State.OK || result == null && wait != null)
    val (bg, fg) = when { fault -> cs.errorContainer to cs.onErrorContainer; quiet -> cs.surface to cs.onSurfaceVariant; else -> cs.surfaceContainer to cs.onSurface }
    val alert = hex in dev.semanti.scan.core.tesla.TeslaAlerts.UNITS || name.length > 10 && !hex.startsWith("OBD")   // 테슬라 제어기 이름표(VCFRONT)나 긴 이름 옆의 주소는 아랫줄에
    val shade by animateColorAsState(bg, tween(250), label = "card")   // 결과가 들어오는 순간 색이 번지듯 바뀌어요
    Card(onClick, modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = shade, contentColor = fg), border = if (selected) BorderStroke(2.dp, cs.primary) else if (quiet) CardDefaults.outlinedCardBorder() else null) {
        Column(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f, fill = false), style = ty.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!hex.startsWith("OBD") && !alert) Text(HeavyEcus.shown(hex), Modifier.padding(start = 8.dp), style = ty.bodySmall, color = if (fault) fg else cs.onSurfaceVariant)
            }
            if (result == null && wait == "읽는 중") Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp); Text("읽는 중", Modifier.padding(start = 8.dp), style = ty.bodyMedium, maxLines = 1) }
            else Row(verticalAlignment = Alignment.CenterVertically) { Text(when { result != null && heard(result) -> systemStateText(result); fault -> "고장 $n"; n > 0 -> "과거 $n"; else -> when (result?.state) { null -> wait ?: "검색 전"; SystemResult.State.NO_RESPONSE -> "응답 없음"; SystemResult.State.ERROR -> "통신 실패"; SystemResult.State.SKIPPED -> "검색 안 함"; else -> "정상" } },
                style = ty.bodyMedium, maxLines = 1, color = when { fault -> fg; n > 0 -> cs.onSurfaceVariant; result?.state == SystemResult.State.OK -> cs.ok; result?.state == SystemResult.State.ERROR -> cs.error; else -> cs.onSurfaceVariant })
                if (alert) Text(HeavyEcus.shown(hex), Modifier.weight(1f), style = ty.bodySmall, color = if (fault) fg else cs.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1) }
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
    val all = remember(brand, veh, conn.truck, report) { AppGraph.systems(brand, veh).filter { (tx, n) -> Fit.system(tx, n, veh).level != Fit.Level.NO } }
    fun st(tx: Int) = report?.systems?.firstOrNull { it.tx.equals("%03X".format(tx), true) }
    val (live, silent) = all.partition { st(it.first)?.state != SystemResult.State.NO_RESPONSE }
    val groups = (if (showSilent) all else live).groupBy { (tx, n) -> SystemGroup.of(n, "%03X".format(tx)) }.toSortedMap(compareBy { it.ordinal })
    fun search(q: Boolean, deep: Boolean, only: Set<Int>?) = Ui.openScan(dev.semanti.scan.ScanRunner.Request(q, deep, only), null)

    Column(Modifier.fillMaxSize()) {
        LazyVerticalGrid(GridCells.Adaptive(if (narrowWindow) col(156) else col(210)), Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = EDGE, end = EDGE, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            groups.forEach { (g, list) ->
                item(key = "h${g.name}", span = { GridItemSpan(maxLineSpan) }) {
                    Text(g.label, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
                }
                items(list, key = { it.first }) { (tx, name) -> SystemCard(name, "%03X".format(tx), st(tx), modifier = Modifier.animateItem()) { Ui.openSystem(tx, name) } }
            }
            if (silent.isNotEmpty()) item(key = "silent", span = { GridItemSpan(maxLineSpan) }) {
                TextButton(onClick = { showSilent = !showSilent }) { Text(if (showSilent) "응답 없던 시스템 숨기기" else "지난 검색에서 응답 없던 시스템 ${silent.size}개 보기") }
            }
        }
        FunctionKeys(listOf(
            FKey("전체 검색", Icons.Outlined.Search, main = true) { search(false, false, null) },
            FKey("선택 검색", Icons.Outlined.Checklist) { picking = true },
            FKey("엔진만", Icons.Outlined.Speed) { search(true, false, null) },
            FKey("정밀 검색", Icons.Outlined.ManageSearch) { search(false, true, null) },
            FKey("검색 결과", Icons.AutoMirrored.Outlined.ListAlt, enabled = report != null) { Ui.openScan() },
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
fun SystemMenuScreen(sys: Pair<Int, String>?) {
    val report by AppGraph.lastReport.collectAsStateWithLifecycle()
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val cur = sys ?: return
    val tx = cur.first; val name = cur.second
    val hex = "%03X".format(tx)
    val state = report?.systems?.firstOrNull { it.tx.equals(hex, true) }
    class F(val title: String, val note: String, val icon: ImageVector, val go: () -> Unit)
    fun tool(id: String): () -> Unit = { Ui.openTool(id) }
    val items = listOf(
        F("고장코드 진단", state?.let { systemStateText(it) } ?: "", Icons.Outlined.Search) { Ui.openScan(dev.semanti.scan.ScanRunner.Request(only = setOf(tx), focus = cur)) },
        // 엔진 말고 다른 제어기 값은 제조사 항목(확장 센서)으로 읽어요
        if (tx == 0x7E0 || Volts.truck) F("센서데이터 진단", "", Icons.AutoMirrored.Outlined.ShowChart) { Ui.openLive() }
        else F("센서데이터 진단", "제조사 항목", Icons.AutoMirrored.Outlined.ShowChart, tool("signals")),
        F("강제구동", "", Icons.Outlined.PowerSettingsNew, tool("actuator")),
        F("부가기능", "", Icons.Outlined.Build, tool("special")),
        F("시스템 사양", "", Icons.Outlined.Memory, tool("ecuinfo")),
    ).filter { !Volts.truck || it.title != "강제구동" && it.title != "부가기능" }   // 상용차용 정의는 아직 없어요
    Column(Modifier.fillMaxSize().padding(top = 8.dp)) {
        PaneTitle("$name  ·  ${HeavyEcus.shown(hex)}")
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            items.forEachIndexed { i, f ->
                TableRow(i, minHeight = 56.dp, onClick = f.go) {
                    Icon(f.icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(16.dp))
                    Text(f.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    if (f.note.isNotBlank()) Text(f.note, style = MaterialTheme.typography.labelLarge, color = if (f.title == "고장코드 진단" && state != null) systemStateColor(state) else MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (state != null && state.dtcs.isNotEmpty()) {
                CodeHead(false); state.dtcs.forEachIndexed { i, d -> CodeRow(i, d, null) { Ui.openScan() } }
            }
            if (!conn.connected) Text("통신이 연결되지 않았어요. 위 차량 줄 오른쪽을 눌러 연결해 주세요.", Modifier.padding(horizontal = sidePad, vertical = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        FunctionKeys(items.take(4).map { FKey(it.title.removeSuffix(" 진단"), it.icon, main = it === items[0], onClick = it.go) })
    }
}
