package dev.semanti.scan.ui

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
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(activity: MainActivity) {
    val report by AppGraph.lastReport.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var mode by remember { mutableIntStateOf(1) }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth > 840.dp
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp)) {
            Text("진단", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    Vehicle(onConnect = { scope.launch { withContext(Dispatchers.IO) { AppGraph.connect(false) } } })
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            MODES.forEachIndexed { i, (label, _, _) ->
                                SegmentedButton(selected = mode == i, onClick = { mode = i }, shape = SegmentedButtonDefaults.itemShape(i, MODES.size), icon = {}) { Text(label, maxLines = 1) }
                            }
                        }
                        Text(MODES[mode].second, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = { Ui.quick.value = mode == 0; Ui.deep.value = mode == 2; Ui.scanOpen.value = true }, modifier = Modifier.weight(1f).height(52.dp)) {
                                Text("스캔 시작", style = MaterialTheme.typography.titleMedium)
                            }
                            OutlinedButton(onClick = { Ui.tab.value = Tab.TOOLS; Ui.tool.value = "snapshot" }, modifier = Modifier.weight(1f).height(52.dp)) {
                                Text("AI 종합 분석", style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                    if (!wide) LastScan(report)
                    Shortcuts(activity)
                }
                if (wide) Column(Modifier.width(420.dp)) { LastScan(report) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Vehicle(onConnect: () -> Unit) {
    val c by AppGraph.conn.collectAsStateWithLifecycle()
    val bridge by AppGraph.bridge.collectAsStateWithLifecycle()
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (c.connected) {
                Column {
                    Text(listOfNotNull(c.brand.label, c.modelYear?.toString()).joinToString(" "), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    Text(c.vin ?: if (c.connected) "차대번호를 못 읽었어요 · 설정 › 차량에서 직접 넣을 수 있어요" else "VIN 없음", style = MaterialTheme.typography.bodyMedium,
                        fontFamily = if (c.vin != null) FontFamily.Monospace else null, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Fact("어댑터", c.adapterLabel + (c.grade?.let { " · ${it}등급" } ?: "") + if (c.clone) " · 클론" else "")
                    Fact("통신", c.protocol.removePrefix("ISO 15765-4 ").ifEmpty { "-" })
                    Fact("배터리", c.voltage?.let { "%.1f V".format(it) } ?: "-", warn = c.voltage?.let { it < 11.8 || it > 16 } == true)
                    Fact("Claude 연결", if (bridge.connected) "연결됨" else "꺼짐")
                }
            } else {
                Text(c.busy ?: c.error ?: "어댑터가 연결되지 않았어요", style = MaterialTheme.typography.titleLarge)
                Text("설정에서 어댑터 종류(블루투스 · BLE · 와이파이 · USB · 데모)를 고를 수 있어요", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onConnect, enabled = c.busy == null) { Text(if (c.busy != null) "연결 중…" else "연결") }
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

@Composable
private fun Shortcuts(activity: MainActivity) {
    val items = listOf<Triple<String, ImageVector, () -> Unit>>(
        Triple("실시간 데이터", Icons.AutoMirrored.Outlined.ShowChart) { Ui.tab.value = Tab.LIVE },
        Triple("소리 분석", Icons.Outlined.GraphicEq) { Ui.tab.value = Tab.TOOLS; Ui.tool.value = "nvh" },
        Triple("Claude 옆에 띄우기", Icons.Outlined.Splitscreen) { ClaudeLauncher.open(activity) },
    )
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
        Column {
            items.forEachIndexed { i, (t, ic, go) ->
                ListItem(modifier = Modifier.clickable(onClick = go), colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    leadingContent = { Icon(ic, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }, headlineContent = { Text(t) },
                    trailingContent = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline) })
                if (i < items.lastIndex) HorizontalDivider(Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            }
        }
    }
    Spacer(Modifier.height(8.dp))
}
