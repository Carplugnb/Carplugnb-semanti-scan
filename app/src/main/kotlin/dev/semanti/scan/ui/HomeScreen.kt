package dev.semanti.scan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BluetoothDisabled
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CarRepair
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.ElectricCar
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.StackedLineChart
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class M(val title: String, val icon: ImageVector, val go: () -> Unit)

/** 도구 화면 열기 */
private fun tool(id: String): () -> Unit = { Ui.openTool(id) }

/** 첫 화면: 큰 메뉴 세 개 + 기능 아이콘. 설명 글 없이 아이콘과 이름만 */
@Composable
fun HomeScreen(activity: MainActivity) {
    val scope = rememberCoroutineScope()
    val c by AppGraph.conn.collectAsStateWithLifecycle()
    val main = listOf(
        M("차량 진단", Icons.Outlined.CarRepair) { Ui.openSystems() },
        M("고장코드 검색", Icons.Outlined.Search) { Ui.openScan(dev.semanti.scan.ScanRunner.Request(), null) },
        M("OBD-II", Icons.Outlined.Checklist, tool("obd")),
    )
    val menu = listOf(
        M("센서데이터 진단", Icons.AutoMirrored.Outlined.ShowChart) { Ui.openLive() },
        M("강제구동", Icons.Outlined.PowerSettingsNew, tool("actuator")),
        M("부가기능", Icons.Outlined.Build, tool("special")),
        M("시스템 사양", Icons.Outlined.Memory, tool("ecuinfo")),
        M("확장 센서", Icons.Outlined.ElectricCar, tool("signals")),
        M("멀티 데이터", Icons.Outlined.StackedLineChart) { Ui.openLive(true) },
        M("배터리·충전", Icons.Outlined.BatteryChargingFull, tool("battery")),
        M("소리·진동", Icons.Outlined.GraphicEq, tool("nvh")),
        M("정비지침서", Icons.AutoMirrored.Outlined.MenuBook, tool("manualweb")),
        M("진단 기록", Icons.Outlined.History, tool("history:0")),
        M("진단 리포트", Icons.Outlined.Description, tool("history:2")),
        M("AI 진단", Icons.Outlined.SmartToy) { Ui.openAi() },
    )
    Column(Modifier.fillMaxSize()) {
        // 알림은 칸 위에 따로 둬요. 칸은 남는 높이에 맞춰져서 알림이 있어도 아래가 잘리지 않아요
        Column(Modifier.fillMaxWidth().padding(horizontal = EDGE)) {
            if (remember { dev.semanti.scan.FieldLog.unseenCrash() }) Notice("지난번에 앱이 갑자기 꺼졌어요. 기록을 보내 주면 원인을 같이 찾을 수 있어요.", "기록 보내기", true) { Ui.openSettings("log") }
            val upd by dev.semanti.scan.AppUpdater.state.collectAsStateWithLifecycle()
            (upd as? dev.semanti.scan.AppUpdater.State.Available)?.let { a -> Notice("새 버전 #${a.info.build}" + (a.info.notes.firstOrNull()?.let { " · $it" } ?: ""), "업데이트", false) { Ui.openSettings("update") } }
            if (!c.connected && c.busy == null) c.error?.let { Notice(it, "통신 연결", true) { Ui.openSettings("link") } }
            dev.semanti.scan.core.j1939.J1939.voltageWarning(c.voltage)?.let { Notice(it, "", true) {} }
            // 처음에는 데모 차량으로 연결돼요. 실제 차에 꽂고도 데모를 보고 있는 일이 없게 알려 줘요
            if (AppGraph.settings.adapterType == dev.semanti.scan.AdapterType.DEMO && c.busy == null) Notice(if (c.connected) "지금은 데모 차량이에요. 차에 꽂은 진단기가 있으면 골라 주세요." else "아직 진단기를 고르지 않았어요. 고르기 전에는 데모 차량으로 연결돼요.", "진단기 고르기", false) { Ui.openSettings("link") }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val cols = if (maxWidth > 900.dp) 6 else if (maxWidth > 560.dp) 4 else 3
            // 남는 높이를 칸에 나눠 줘서 태블릿에서 아래가 비지 않게 해요
            val rows = (menu.size + cols - 1) / cols
            val unit = ((maxHeight - 32.dp - 8.dp * rows) / (rows + 1f)).coerceIn(if (maxWidth < 400.dp) 88.dp else 84.dp, 184.dp)   // 좁은 폰은 이름이 두 줄이 돼서 88dp 는 있어야 해요
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = EDGE, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // 제일 많이 누르는 고장코드 검색만 브랜드색으로
                TileGrid(main, 3) { m, mod -> IconTile(m.title, m.icon, mod, main = m === main[1], height = unit, onClick = m.go) }
                TileGrid(menu, cols) { m, mod -> IconTile(m.title, m.icon, mod, height = unit, onClick = m.go) }
            }
        }
        FunctionKeys(listOf(
            FKey("차종 선택", Icons.Outlined.DirectionsCar) { Ui.selectVehicle.value = true },
            if (c.connected) FKey("통신 끊기", Icons.Outlined.BluetoothDisabled) { scope.launch { withContext(Dispatchers.IO) { AppGraph.disconnect() } } }
            else FKey(if (c.busy != null) "연결 중" else "통신 연결", Icons.Outlined.Bluetooth, enabled = c.busy == null) { scope.launch { withContext(Dispatchers.IO) { AppGraph.connect(false) } } },
            FKey("차량 기록", Icons.Outlined.History, onClick = tool("vehicles")),
            FKey("전체 도구", Icons.Outlined.Apps) { Ui.openTools() },
            FKey("환경설정", Icons.Outlined.Settings) { Ui.openSettings() },
        ))
    }
}

@Composable
private fun Notice(text: String, action: String, warn: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(Modifier.padding(top = 16.dp), colors = CardDefaults.cardColors(containerColor = if (warn) cs.errorContainer else cs.surfaceContainer, contentColor = if (warn) cs.onErrorContainer else cs.onSurface)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f).padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 3)
            if (action.isNotBlank()) TextButton(onClick = onClick, colors = if (warn) ButtonDefaults.textButtonColors(contentColor = cs.onErrorContainer) else ButtonDefaults.textButtonColors()) { Text(action) }
        }
    }
}
