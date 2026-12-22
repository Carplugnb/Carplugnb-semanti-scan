package dev.semanti.scan.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.StackedLineChart
import androidx.compose.material.icons.outlined.Splitscreen
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.ClaudeLauncher
import dev.semanti.scan.core.obd.ScanReport
import dev.semanti.scan.core.obd.SystemResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val MODES = listOf(
    Triple("엔진만", "표준 OBD 고장코드·레디니스만 · 몇 초", 0),
    Triple("전체", "제조사 ECU 주소를 찾아 모든 시스템의 고장코드 · 30초 안팎", 1),
    Triple("정밀", "모든 주소를 훑어 목록에 없는 ECU까지 · 1분 안팎", 2),
    Triple("선택", "고른 시스템만 · 몇 초", 3),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(activity: MainActivity) {
    val report by AppGraph.lastReport.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var mode by remember { mutableIntStateOf(1) }
    var selecting by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(parseSystems(AppGraph.settings.scanSystems)) }
    val shotOpt by Ui.shotOpt.collectAsStateWithLifecycle()
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val curVeh by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    // 연결 전에는 골라 둔 차의 제조사로 시스템 목록을 보여줘요
    val scanBrand = conn.brand.takeIf { it != dev.semanti.scan.core.vehicle.Brand.OTHER } ?: curVeh?.brand ?: conn.brand
    LaunchedEffect(shotOpt) { selecting = shotOpt == "select"; if (shotOpt == "pick") { mode = 3; picking = true } }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth > 840.dp
        val cols = if (maxWidth > 520.dp) 3 else 2
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp)) {
            Text("진단", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    if (remember { dev.semanti.scan.FieldLog.unseenCrash() }) Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.large) {
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("지난번에 앱이 갑자기 꺼졌어요. 기록을 보내 주면 원인을 같이 찾을 수 있어요.", Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer)
                            TextButton(onClick = { Ui.tab.value = Tab.SETTINGS }) { Text("기록 보내기") }
                        }
                    }
                    val upd by dev.semanti.scan.AppUpdater.state.collectAsStateWithLifecycle()
                    (upd as? dev.semanti.scan.AppUpdater.State.Available)?.let { a ->
                        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.large) {
                            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("새 버전이 있어요 · #${a.info.build}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                                    a.info.notes.firstOrNull()?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer, maxLines = 2) }
                                }
                                TextButton(onClick = { Ui.tab.value = Tab.SETTINGS }) { Text("업데이트") }
                            }
                        }
                    }
                    Vehicle(onConnect = { scope.launch { withContext(Dispatchers.IO) { AppGraph.connect(false) } } }, onSelect = { selecting = true })
                    // 고장코드 검색(지스캔 FCS): 가장 많이 쓰는 기능이라 맨 위에 크게
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("고장코드 검색", style = MaterialTheme.typography.titleLarge)
                            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                MODES.forEachIndexed { i, (label, _, _) ->
                                    SegmentedButton(selected = mode == i, onClick = { mode = i }, shape = SegmentedButtonDefaults.itemShape(i, MODES.size), icon = {}) { Text(label, maxLines = 1) }
                                }
                            }
                            Text(MODES[mode].second, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (mode == 3) {
                                val names = remember(picked, scanBrand) { val c = dev.semanti.scan.core.obd.FullScan.candidates(scanBrand).toMap(); picked.map { c[it] ?: "%03X".format(it) } }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(if (picked.isEmpty()) "아직 고른 시스템이 없어요" else "${picked.size}개: " + names.joinToString(", "), Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    OutlinedButton(onClick = { picking = true }) { Text("시스템 고르기") }
                                }
                            }
                            Button(enabled = mode != 3 || picked.isNotEmpty(), onClick = {
                                Ui.quick.value = mode == 0; Ui.deep.value = mode == 2; Ui.only.value = if (mode == 3) picked else null; Ui.scanOpen.value = true
                            }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                                Text(if (mode == 3) "고른 시스템 검색" else "고장코드 검색 시작", style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                    // 시스템 선택(지스캔): 제어기를 고르면 그 시스템의 기능 메뉴로 들어가요
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
                            Text("시스템 선택", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp))
                            Text("제어기를 고르면 고장코드 진단 · 센서데이터 진단 · 강제구동 · 부가기능으로 들어가요", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 6.dp))
                            SystemList(scanBrand, curVeh, report) { tx, name -> Ui.system.value = tx to name }
                        }
                    }
                    MenuGrid(activity, cols)
                    if (!wide) LastScan(report)
                }
                if (wide) Column(Modifier.width(420.dp)) { LastScan(report) }
            }
        }
    }
    if (selecting) VehicleSelectDialog(AppGraph.currentVehicle.value) { selecting = false }
    if (picking) SystemPickerDialog(scanBrand, picked, curVeh, onDone = { set -> if (set != null) { picked = set; AppGraph.settings.scanSystems = set.joinToString(",") { "%03X".format(it) } }; picking = false })
}

private fun parseSystems(s: String): Set<Int> = s.split(',').mapNotNull { it.trim().toIntOrNull(16) }.toSet()

/** 지스캔 메인 화면처럼 진단 기능을 큰 칸으로 */
@Composable
private fun MenuGrid(activity: MainActivity, cols: Int) {
    data class M(val title: String, val desc: String, val icon: ImageVector, val go: () -> Unit)
    fun tool(id: String): () -> Unit = { Ui.tab.value = Tab.TOOLS; Ui.tool.value = id }
    val items = listOf(
        M("센서데이터 진단", "실시간 값 · 그래프 · 고정출력 · 기록", Icons.AutoMirrored.Outlined.ShowChart) { Ui.liveMulti.value = false; Ui.tab.value = Tab.LIVE },
        M("강제구동", "부품을 직접 움직여 확인", Icons.Outlined.PowerSettingsNew, tool("actuator")),
        M("부가기능", "리셋 · 학습 · 영점 · 정비 모드", Icons.Outlined.Build, tool("special")),
        M("시스템 사양", "제어기 부품번호 · 소프트웨어", Icons.Outlined.Memory, tool("ecuinfo")),
        M("OBD-II · 정기검사", "레디니스 · 배출가스 미리 보기", Icons.Outlined.Checklist, tool("emission")),
        M("멀티 데이터", "여러 제어기 값을 한 화면에", Icons.Outlined.StackedLineChart) { Ui.liveMulti.value = true; Ui.tab.value = Tab.LIVE },
        M("AI 종합 분석", "센서 값으로 원인 찾기", Icons.Outlined.Insights, tool("snapshot")),
        M("소리 · 진동", "소음 차수 · 떨림 분석", Icons.Outlined.GraphicEq, tool("nvh")),
        M("차량 기록", "차량번호 · 고객 메모 · 지난 진단", Icons.Outlined.DirectionsCar, tool("vehicles")),
        M("유틸리티", "단위 변환 · 계산기 · 약어 사전", Icons.Outlined.Calculate, tool("utility")),
        M("Claude 옆에 띄우기", "분할 화면으로 같이 보기", Icons.Outlined.Splitscreen) { ClaudeLauncher.open(activity) },
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.chunked(cols).forEach { row ->
            Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { m -> MenuTile(m.title, m.desc, m.icon, Modifier.weight(1f).fillMaxHeight(), m.go) }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** 기능 한 칸(첫 화면 메뉴와 시스템 기능 메뉴가 같이 써요) */
@Composable
fun MenuTile(title: String, desc: String, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = modifier.heightIn(min = 108.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
        }
    }
}

/**
 * 시스템 선택 목록: 이 차(제조사)의 제어기를 파워트레인·샤시·바디 묶음 순서로 보여 주고, 지난 검색 결과가 있으면 상태를 옆에 붙여요.
 * 구조상 이 차에 없는 시스템(전기차의 엔진 등)은 빼요.
 */
@Composable
private fun SystemList(brand: dev.semanti.scan.core.vehicle.Brand, vehicle: dev.semanti.scan.core.vehicle.VehicleRecord?, report: ScanReport?, onOpen: (Int, String) -> Unit) {
    val shown = remember(brand, vehicle) {
        dev.semanti.scan.core.obd.FullScan.candidates(brand)
            .filter { (tx, n) -> dev.semanti.scan.core.vehicle.Fit.system(tx, n, vehicle).level != dev.semanti.scan.core.vehicle.Fit.Level.NO }
            .sortedBy { (tx, n) -> dev.semanti.scan.core.obd.SystemGroup.of(n, "%03X".format(tx)).ordinal }
    }
    fun stateOf(tx: Int) = report?.systems?.firstOrNull { it.tx.equals("%03X".format(tx), true) }
    // 지난 검색에서 응답이 없던 제어기는 접어 둬요(이 차에 없는 경우가 많아 목록만 길어져요)
    val (answering, silent) = shown.partition { stateOf(it.first)?.state != SystemResult.State.NO_RESPONSE }
    var showSilent by remember { mutableStateOf(false) }
    @Composable fun row(tx: Int, name: String) {
        val hex = "%03X".format(tx)
        val st = stateOf(tx)
        Row(Modifier.fillMaxWidth().clickable { onOpen(tx, name) }.heightIn(min = 52.dp).padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GroupPill(dev.semanti.scan.core.obd.SystemGroup.of(name, hex))
            Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (st != null) Text(systemStateText(st), color = systemStateColor(st), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Column {
        answering.forEach { (tx, name) -> row(tx, name) }
        if (silent.isNotEmpty()) {
            TextButton(onClick = { showSilent = !showSilent }, modifier = Modifier.padding(horizontal = 8.dp)) { Text(if (showSilent) "응답 없던 시스템 접기" else "지난 검색에서 응답 없던 시스템 ${silent.size}개 보기") }
            if (showSilent) silent.forEach { (tx, name) -> row(tx, name) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Vehicle(onConnect: () -> Unit, onSelect: () -> Unit) {
    val c by AppGraph.conn.collectAsStateWithLifecycle()
    val bridge by AppGraph.bridge.collectAsStateWithLifecycle()
    val rec by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    val title = rec?.takeIf { it.vin.isBlank() || it.vin == c.vin || c.vin == null }?.title
                        ?: listOfNotNull(c.brand.label.takeIf { c.brand != dev.semanti.scan.core.vehicle.Brand.OTHER }, c.modelYear?.toString()).joinToString(" ").ifBlank { "차종을 골라 주세요" }
                    Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    val sub = listOfNotNull(rec?.engine?.ifBlank { null }, rec?.plate?.ifBlank { null }).joinToString(" · ")
                    if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodyLarge)
                    Text(c.vin ?: rec?.vin?.ifBlank { null } ?: if (c.connected) "차대번호를 못 읽었어요 · '차종 선택'에서 직접 넣을 수 있어요" else "VIN 없음", style = MaterialTheme.typography.bodyMedium,
                        fontFamily = if (c.vin != null || rec?.vin?.isNotBlank() == true) FontFamily.Monospace else null, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = onSelect) { Text("차종 선택") }
                    TextButton(onClick = { Ui.tab.value = Tab.TOOLS; Ui.tool.value = "vehicles" }) { Text("차량 기록") }
                }
            }
            if (c.connected) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Fact("어댑터", c.adapterLabel + (c.grade?.let { " · ${it}등급" } ?: "") + if (c.clone) " · 클론" else "")
                    Fact("통신", c.protocol.removePrefix("ISO 15765-4 ").ifEmpty { "-" })
                    Fact("배터리", c.voltage?.let { "%.1f V".format(it) } ?: "-", warn = c.voltage?.let { it < 11.8 || it > 16 } == true)
                    Fact("Claude 연결", if (bridge.connected) "연결됨" else "꺼짐")
                }
            } else {
                Text(c.busy ?: c.error ?: "어댑터가 연결되지 않았어요", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = onConnect, enabled = c.busy == null) { Text(if (c.busy != null) "연결 중…" else "연결") }
                    Text("어댑터 종류는 설정에서 골라요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            dev.semanti.scan.core.j1939.J1939.voltageWarning(c.voltage)?.let { w ->
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
                    Text(w, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String, warn: Boolean = false) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = if (warn) MaterialTheme.colorScheme.error else Color.Unspecified)
    }
}

@Composable
private fun LastScan(report: ScanReport?) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("지난 스캔", style = MaterialTheme.typography.titleMedium)
                    Text(report?.let { SimpleDateFormat("M월 d일 HH:mm", Locale.KOREA).format(Date(it.startedAt)) } ?: "아직 없어요",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (report != null) TextButton(onClick = { Ui.scanOpen.value = false }) { Text("결과 보기") }
            }
            if (report == null) return@Column
            Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Count("고장", report.faultCount + if (report.obdDtcs.isNotEmpty() && report.systems.none { it.tx == "7E0" }) 1 else 0, MaterialTheme.colorScheme.error)
                Count("정상", report.okCount, MaterialTheme.colorScheme.onSurface)
                Count("응답 없음", report.silentCount, MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val faults = report.systems.filter { it.state == SystemResult.State.FAULT }.flatMap { s -> s.dtcs.map { s to it } }
            if (faults.isEmpty() && report.obdDtcs.isEmpty()) Text("고장코드 없음", Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            faults.take(6).forEach { (s, d) ->
                HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                ListItem(
                    modifier = Modifier.clickable { Ui.scanOpen.value = false },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    overlineContent = { Text(s.name) },
                    headlineContent = { Text(d.full, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold) },
                    supportingContent = { Text(d.description) },
                )
            }
            if (faults.size > 6) Text("외 ${faults.size - 6}개", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Count(label: String, n: Int, color: Color) {
    Column {
        Text(n.toString(), style = MaterialTheme.typography.headlineSmall, color = if (n == 0) MaterialTheme.colorScheme.onSurfaceVariant else color)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
