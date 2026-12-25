package dev.semanti.scan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.ElectricBolt
import androidx.compose.material.icons.outlined.ElectricCar
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Handyman
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.vehicle.Fit

private class ToolEntry(val id: String, val title: String, val icon: ImageVector)

/** 전체 도구. id 는 화면 이동(Ui.openTool)과 화면 촬영이 같이 써요. 'id:n' 이면 그 화면의 n 번째 탭 */
private val GROUPS = listOf(
    "차에 연결해서" to listOf(
        ToolEntry("obd", "OBD-II", Icons.Outlined.Checklist),
        ToolEntry("battery", "배터리·충전", Icons.Outlined.BatteryChargingFull),
        ToolEntry("nvh", "소리·진동", Icons.Outlined.GraphicEq),
        ToolEntry("trip", "시운전 감시", Icons.Outlined.Route),
        ToolEntry("actuator", "강제구동", Icons.Outlined.PowerSettingsNew),
        ToolEntry("special", "부가기능", Icons.Outlined.Build),
        ToolEntry("signals", "확장 센서", Icons.Outlined.ElectricCar),
        ToolEntry("ecuinfo", "시스템 사양", Icons.Outlined.Memory),
        ToolEntry("truck", "상용차 통신", Icons.Outlined.LocalShipping),
        ToolEntry("tesla", "테슬라", Icons.Outlined.ElectricBolt),
    ),
    "자료" to listOf(
        ToolEntry("lookup", "고장코드 찾기", Icons.Outlined.Search),
        ToolEntry("manualweb", "정비지침서", Icons.AutoMirrored.Outlined.MenuBook),
        ToolEntry("recall", "리콜", Icons.Outlined.ReportProblem),
        ToolEntry("utility", "유틸리티", Icons.Outlined.Calculate),
    ),
    "기록" to listOf(
        ToolEntry("history", "진단 기록", Icons.Outlined.History),
        ToolEntry("repair", "정비 기록", Icons.Outlined.Handyman),
        ToolEntry("vehicles", "차량 기록", Icons.Outlined.DirectionsCar),
    ),
)

@Composable
fun ToolsScreen(activity: MainActivity, id: String?) {
    val sub = id?.substringAfter(':', "")?.toIntOrNull(); val name = id?.substringBefore(':')
    val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    if (name != null && dev.semanti.scan.core.tesla.TeslaCars.isTesla(veh) && Fit.tool(name, veh).level == Fit.Level.NO) { NoTesla(); return }
    when (name) {
        null -> ToolList()
        "obd" -> ObdScreen(sub)
        "battery" -> BatteryScreen()
        "nvh" -> NvhScreen(activity, sub)
        "trip" -> TripScreen()
        "actuator" -> ActuatorScreen()
        "special" -> SpecialScreen()
        "signals" -> SignalsScreen(sub)
        "ecuinfo" -> EcuInfoScreen()
        "truck" -> TruckScreen()
        "tesla" -> TeslaScreen(activity, sub)
        "lookup" -> DtcLookupScreen(activity)
        "manualweb" -> ManualScreen(activity, sub)
        "recall" -> RecallScreen(activity)
        "utility" -> UtilityScreen(sub)
        "history" -> HistoryScreen(activity, sub)
        "repair" -> RepairScreen()
        "vehicles" -> VehicleRecordsScreen()
    }
}

fun toolTitle(id: String): String = GROUPS.flatMap { it.second }.firstOrNull { it.id == id.substringBefore(':') }?.title ?: "도구"

/** 테슬라에 없는 기능: 까닭과 대신 볼 곳 */
@Composable
private fun NoTesla() = ToolPage(keys = listOf(FKey("테슬라 화면", Icons.Outlined.ElectricBolt, main = true) { Ui.openTool("tesla") }, FKey("고장코드", Icons.Outlined.Search) { Ui.openScan(null, null) })) {
    EmptyBody("테슬라에서는 쓰지 않는 기능이에요", "테슬라는 이 기능이 쓰는 표준 진단에 답하지 않아요. 배터리와 센서 값은 '테슬라'에서, 경고 번호는 '고장코드'에서 봐 주세요")
}

/** 전체 도구: 묶음별 아이콘. 이 차에 해당 없는 기능은 흐리게 */
@Composable
private fun ToolList() {
    val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cols = tileCols(if (maxWidth > 900.dp) 8 else if (maxWidth > 560.dp) 5 else 3)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = EDGE, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GROUPS.forEach { (g, items) ->
                Text(g, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
                // 테슬라는 없는 기능이 많아서 되는 것부터 놔요
                TileGrid(if (dev.semanti.scan.core.tesla.TeslaCars.isTesla(veh)) items.sortedBy { if (it.id == "tesla") 0 else if (Fit.tool(it.id, veh).level == Fit.Level.NO) 2 else 1 } else items, cols) { t, m ->
                    val no = remember(t.id, veh) { Fit.tool(t.id, veh) }.level == Fit.Level.NO
                    IconTile(t.title, t.icon, m, dim = no, note = if (no) "해당 없음" else "") { Ui.openTool(t.id) }
                }
            }
        }
    }
}
