package dev.semanti.scan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.outlined.ElectricBolt
import androidx.compose.material.icons.outlined.ElectricCar
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LocalShipping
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
import dev.semanti.scan.core.vehicle.Catalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class M(val title: String, val icon: ImageVector, val go: () -> Unit, val id: String = "")

/** 도구 화면 열기 */
private fun tool(id: String): () -> Unit = { Ui.openTool(id) }

/** 첫 화면: 큰 메뉴 세 개 + 기능 아이콘. 설명 글 없이 아이콘과 이름만 */
@Composable
fun HomeScreen(activity: MainActivity) {
    val scope = rememberCoroutineScope()
    val c by AppGraph.conn.collectAsStateWithLifecycle(); val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    val truck = Catalog.isTruck(veh); val tesla = dev.semanti.scan.core.tesla.TeslaCars.isTesla(veh); val key by dev.semanti.scan.TeslaRunner.state.collectAsStateWithLifecycle()
    val main = listOf(
        M("차량 진단", Icons.Outlined.CarRepair, { Ui.openSystems() }),
        M("고장코드 검색", Icons.Outlined.Search, { Ui.openScan(dev.semanti.scan.ScanRunner.Request(), null) }),
        if (tesla) M("테슬라 연결", Icons.Outlined.ElectricBolt, tool("tesla:0")) else M("OBD-II", Icons.Outlined.Checklist, tool("obd")),
    )
    val menu = listOf(
        M("센서데이터 진단", Icons.AutoMirrored.Outlined.ShowChart, { Ui.openLive() }),
        M("강제구동", Icons.Outlined.PowerSettingsNew, tool("actuator"), "actuator"),
        M("부가기능", Icons.Outlined.Build, tool("special"), "special"),
        M("시스템 사양", Icons.Outlined.Memory, tool("ecuinfo"), "ecuinfo"),
        if (truck) M("상용차 통신", Icons.Outlined.LocalShipping, tool("truck")) else M("확장 센서", Icons.Outlined.ElectricCar, tool("signals"), "signals"),
        M("멀티 데이터", Icons.Outlined.StackedLineChart, { Ui.openLive(true) }, "multi"),
        M("배터리·충전", Icons.Outlined.BatteryChargingFull, tool("battery")),
        M("소리·진동", Icons.Outlined.GraphicEq, tool("nvh")),
        M("정비지침서", Icons.AutoMirrored.Outlined.MenuBook, tool("manualweb")),
        M("진단 기록", Icons.Outlined.History, tool("history:0")),
        M("진단 리포트", Icons.Outlined.Description, tool("history:2")),
        M("AI 진단", Icons.Outlined.SmartToy, { Ui.openAi() }),
    ).let { l -> if (tesla) l.sortedBy { it.id.isNotEmpty() } else l }   // 테슬라는 없는 기능이 많아서 되는 것부터 놔요
    // 세로가 짧거나 글씨를 키운 화면은 알림까지 한꺼번에 밀어 봐요. 그 밖에는 알림 아래 남는 높이를 칸이 나눠 가져서 아래가 비거나 잘리지 않아요
    val tight = shortWindow || narrowWindow && androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f
    Column(Modifier.fillMaxSize()) {
        if (!tight) Column(Modifier.fillMaxWidth().padding(horizontal = EDGE)) { HomeNotices() }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val cols = tileCols(if (maxWidth > 700.dp && shortWindow || maxWidth > 900.dp) 6 else if (maxWidth > 560.dp) 4 else 3); val top = tileCols(3)
            val rows = (menu.size + cols - 1) / cols + (main.size + top - 1) / top
            val unit = if (tight) 88.dp else ((maxHeight - 32.dp - 8.dp * (rows - 1)) / rows.toFloat()).coerceIn(88.dp, 184.dp)
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = EDGE, vertical = if (shortWindow) 8.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (tight) Column { HomeNotices() }
                // 제일 많이 누르는 고장코드 검색만 브랜드색으로
                val tile: @Composable (M, Modifier) -> Unit = { m, mod -> val no = truck && m.id in TRUCK_NO || tesla && m.id.isNotEmpty(); IconTile(m.title, m.icon, mod, main = m === main[1], dim = no, note = if (no) "해당 없음" else "", height = unit, onClick = m.go) }
                // 두 묶음의 줄 수가 같으면 이어서 놔요(큰 글씨 두 줄 배치에서 가운데 칸이 비지 않게)
                if (top == cols) TileGrid(main + menu, cols, tile) else { TileGrid(main, top, tile); TileGrid(menu, cols, tile) }
            }
        }
        FunctionKeys(listOf(
            FKey("차종 선택", Icons.Outlined.DirectionsCar) { Ui.selectVehicle.value = true },
            if (tesla && !c.connected) FKey("통신 연결", Icons.Outlined.Bluetooth, enabled = c.busy == null) { Ui.openTool("tesla:0") }
            else if (c.connected) FKey("통신 끊기", Icons.Outlined.BluetoothDisabled) { scope.launch { withContext(Dispatchers.IO) { AppGraph.disconnect() } } }
            else FKey(if (c.busy != null) "연결 중" else "통신 연결", Icons.Outlined.Bluetooth, enabled = c.busy == null) { scope.launch { withContext(Dispatchers.IO) { AppGraph.connect(false) } } },
            FKey("차량 기록", Icons.Outlined.History, onClick = tool("vehicles")),
            FKey("전체 도구", Icons.Outlined.Apps) { Ui.openTools() },
            FKey("환경설정", Icons.Outlined.Settings) { Ui.openSettings() },
        ))
    }
}

/** 24V 상용차에 없는 기능. 테슬라에는 이름이 적힌 칸이 모두 없어요 */
private val TRUCK_NO = setOf("actuator", "special")

/** 첫 화면 위쪽의 알림: 꺼짐 기록, 연결 문제, 전압 주의, 데모 차량 */
@Composable
internal fun HomeNotices() {
    val scope = rememberCoroutineScope()
    val c by AppGraph.conn.collectAsStateWithLifecycle(); val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    val truck = Catalog.isTruck(veh); val tesla = dev.semanti.scan.core.tesla.TeslaCars.isTesla(veh); val key by dev.semanti.scan.TeslaRunner.state.collectAsStateWithLifecycle()
    val demo = AppGraph.settings.adapterType == dev.semanti.scan.AdapterType.DEMO
    if (remember { dev.semanti.scan.FieldLog.unseenCrash() }) Notice("지난번에 앱이 갑자기 꺼졌어요. 기록을 보내 주면 원인을 같이 찾을 수 있어요.", "기록 보내기", true) { Ui.openSettings("log") }
    val upd by dev.semanti.scan.AppUpdater.state.collectAsStateWithLifecycle()
    Reveal((upd as? dev.semanti.scan.AppUpdater.State.Available)?.info) { a -> Notice("새 버전 #${a.build}" + (a.notes.firstOrNull()?.let { " · $it" } ?: ""), "업데이트", false) { Ui.openSettings("update") } }
    Reveal(c.error.takeIf { !c.connected && c.busy == null && !(tesla && key.on) }) { if (tesla) Notice(it, "테슬라 연결", true) { Ui.openTool("tesla:0") } else if (it == AppGraph.LOST) Notice(it, "다시 연결", true) { scope.launch(Dispatchers.IO) { AppGraph.connect(false) } } else Notice(it, "통신 연결", true) { Ui.openSettings("link") } }
    // 24V 상용차: 붙었는데 말이 안 통하면 다시 찾기로, 고른 차가 승용차인데 24V 가 재지면 바로 알려 줘요
    Reveal(c.error.takeIf { c.connected && truck && c.busy == null }) { Notice(it, "통신 찾기", true) { Ui.openTool("truck") } }
    // 승용차: 진단기는 붙었는데 차가 답하지 않을 때(대부분 키 OFF)
    Reveal(c.error.takeIf { c.connected && !truck && c.busy == null }) { Notice(it, "다시 찾기", true) { scope.launch(Dispatchers.IO) { AppGraph.elm?.let { e -> runCatching { AppGraph.ensureCar(e) } } } } }
    Reveal("24V 차에 꽂혀 있어요. 12V 전용 진단기라면 바로 빼 주세요. 24V용이면 차종을 상용차로 골라 주세요.".takeIf { c.connected && !truck && (c.voltage ?: 0.0) > 18 }) { Notice(it, "차종 선택", true) { Ui.selectVehicle.value = true } }
    // 처음에는 데모 차량으로 연결돼요. 실제 차에 꽂고도 데모를 보고 있는 일이 없게 알려 줘요(일반인용은 큰 카드가 말해 줘요)
    if (demo && !Ui.easy) Notice(if (c.connected || c.busy != null || key.on) "지금은 데모 차량이에요. 차에 꽂은 진단기가 있으면 골라 주세요." else "아직 진단기를 고르지 않았어요. 고르기 전에는 데모 차량으로 연결돼요.", "진단기 고르기", false) { Ui.openSettings("link") }
}

@Composable
internal fun Notice(text: String, action: String, warn: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(Modifier.padding(top = if (shortWindow) 8.dp else 16.dp), colors = CardDefaults.cardColors(containerColor = if (warn) cs.errorContainer else cs.surfaceContainer, contentColor = if (warn) cs.onErrorContainer else cs.onSurface)) {
        val button: @Composable () -> Unit = { if (action.isNotBlank()) TextButton(onClick = onClick, colors = if (warn) ButtonDefaults.textButtonColors(contentColor = cs.onErrorContainer) else ButtonDefaults.textButtonColors()) { Text(action) } }
        // 글씨를 키운 폰이나 긴 글에서는 단추를 글 아래로 내려서 글이 좁은 기둥이 되지 않게 해요
        if (stackRows || text.length > 60 && androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600) Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = if (action.isBlank()) 12.dp else 4.dp)) { Text(text, Modifier.padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium); Box(Modifier.align(Alignment.End)) { button() } }
        else Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) { Text(text, Modifier.weight(1f).padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium); button() }
    }
}
