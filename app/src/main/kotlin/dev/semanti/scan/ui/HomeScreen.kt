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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Splitscreen
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.ClaudeLauncher
import dev.semanti.scan.core.obd.SystemResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(activity: MainActivity) {
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val bridge by AppGraph.bridge.collectAsStateWithLifecycle()
    val report by AppGraph.lastReport.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth > 840.dp
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("진단", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusChip(if (conn.connected) "어댑터 ${conn.grade ?: ""}등급" else (conn.busy ?: "어댑터 끊김"), if (conn.connected) true else if (conn.busy != null) null else false)
                if (conn.protocol.isNotEmpty()) StatusChip(conn.protocol.removePrefix("ISO 15765-4 "), conn.connected)
                StatusChip(if (bridge.connected) "AI 브리지" else "AI 꺼짐", if (bridge.connected) true else null)
                conn.voltage?.let { StatusChip("%.1f V".format(it), it > 11.8 && it < 16.0) }
            }
            dev.semanti.scan.core.j1939.J1939.voltageWarning(conn.voltage)?.let { w ->
                Spacer(Modifier.heightIn(12.dp))
                androidx.compose.material3.Card(colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Text(w, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.titleSmall)
                }
            }
            Spacer(Modifier.heightIn(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    VehicleCard(onConnect = { scope.launch { withContext(Dispatchers.IO) { AppGraph.connect(false) } } })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ExtendedFloatingActionButton(onClick = { Ui.quick.value = false; Ui.scanOpen.value = true },
                            icon = { Icon(Icons.Outlined.Search, null) }, text = { Text("전체 스캔") })
                        OutlinedButton(onClick = { Ui.quick.value = true; Ui.scanOpen.value = true }) { Text("엔진만 빠르게") }
                        OutlinedButton(onClick = { Ui.quick.value = false; Ui.deep.value = true; Ui.scanOpen.value = true }) { Text("정밀 스캔") }
                    }
                    androidx.compose.material3.FilledTonalButton(onClick = { Ui.tab.value = Tab.TOOLS; Ui.tool.value = "snapshot" }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.AutoAwesome, null); Spacer(Modifier.width(8.dp)); Text("AI 종합 분석 — 센서 데이터 전부 모아 원인 찾기")
                    }
                    val tiles = listOf(
                        Triple("고장코드", Icons.Outlined.WarningAmber) { Ui.quick.value = true; Ui.scanOpen.value = true },
                        Triple("실시간 데이터", Icons.AutoMirrored.Outlined.ShowChart) { Ui.tab.value = Tab.LIVE },
                        Triple("레디니스", Icons.Outlined.CheckCircle) { Ui.quick.value = true; Ui.scanOpen.value = true },
                        Triple("소리 분석", Icons.Outlined.GraphicEq) { Ui.tab.value = Tab.TOOLS; Ui.tool.value = "nvh" },
                        Triple("정밀 스캔(모든 주소)", Icons.Outlined.Memory) { Ui.quick.value = false; Ui.deep.value = true; Ui.scanOpen.value = true },
                        Triple("Claude 옆에 띄우기", Icons.Outlined.Splitscreen) { ClaudeLauncher.open(activity) },
                    )
                    val cols = if (wide) 3 else 2
                    tiles.chunked(cols).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { (t, ic, go) -> Tile(t, ic, Modifier.weight(1f), go) }
                            repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    if (!wide) LastScan(report)
                }
                if (wide) Column(Modifier.width(360.dp)) { LastScan(report) }
            }
        }
    }
}

@Composable
private fun VehicleCard(onConnect: () -> Unit) {
    val c by AppGraph.conn.collectAsStateWithLifecycle()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.fillMaxWidth().padding(24.dp)) {
            if (c.connected) {
                Text(c.vin ?: "VIN 없음", style = MaterialTheme.typography.labelLarge)
                Text(listOfNotNull(c.brand.label, c.modelYear?.toString()).joinToString(" · "), style = MaterialTheme.typography.displaySmall)
                Text(c.adapterLabel + if (c.clone) " · 클론 추정" else "", style = MaterialTheme.typography.bodyLarge)
            } else {
                Text(c.error ?: "어댑터를 연결해 주세요", style = MaterialTheme.typography.titleLarge)
                Text("설정에서 어댑터 종류(블루투스·BLE·와이파이·USB·데모)를 고를 수 있어요", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.heightIn(12.dp))
                Button(onClick = onConnect, enabled = c.busy == null) { Text(c.busy ?: "연결") }
            }
        }
    }
}

@Composable
private fun Tile(text: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Card(modifier = modifier.heightIn(min = 72.dp).clickable(onClick = onClick), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Text(text, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun LastScan(report: dev.semanti.scan.core.obd.ScanReport?) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(report?.let { "지난 스캔 · " + SimpleDateFormat("M/d HH:mm", Locale.KOREA).format(Date(it.startedAt)) } ?: "아직 스캔 기록이 없어요",
                style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (report != null) TextButton(onClick = { Ui.scanOpen.value = false }) { Text("전체 보기") }
        }
        val faults = report?.systems?.filter { it.state == SystemResult.State.FAULT }?.flatMap { s -> s.dtcs.map { s to it } }.orEmpty().take(4)
        faults.forEach { (s, d) ->
            ListItem(headlineContent = { Text(d.code, fontWeight = FontWeight.SemiBold) }, supportingContent = { Text("${d.description} · ${s.name}") },
                trailingContent = { Text(d.kind.label, color = MaterialTheme.colorScheme.error) },
                modifier = Modifier.clickable { Ui.scanOpen.value = false })
        }
        if (report != null && faults.isEmpty()) Text("고장 없음", modifier = Modifier.padding(16.dp))
        Spacer(Modifier.heightIn(8.dp))
    }
}
