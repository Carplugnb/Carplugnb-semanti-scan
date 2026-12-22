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
import androidx.compose.material.icons.outlined.ElectricCar
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Handyman
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
        ToolEntry("actuator", "강제구동", Icons.Outlined.PowerSettingsNew),
        ToolEntry("special", "부가기능", Icons.Outlined.Build),
        ToolEntry("signals", "확장 센서", Icons.Outlined.ElectricCar),
        ToolEntry("ecuinfo", "시스템 사양", Icons.Outlined.Memory),
        ToolEntry("truck", "대형 상용차", Icons.Outlined.LocalShipping),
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
fun ToolsScreen(activity: MainActivity) {
    val place by Ui.place.collectAsStateWithLifecycle()
    PushContent(place.tool.takeIf { place.tab == Tab.TOOLS }, { if (it == null) 0 else 1 }) { id ->
        val sub = id?.substringAfter(':', "")?.toIntOrNull()
        when (id?.substringBefore(':')) {
            null -> ToolList()
            "obd" -> ObdScreen(sub)
            "battery" -> BatteryScreen()
            "nvh" -> NvhScreen(activity, sub)
            "actuator" -> ActuatorScreen()
            "special" -> SpecialScreen()
            "signals" -> SignalsScreen(sub)
            "ecuinfo" -> EcuInfoScreen()
            "truck" -> TruckScreen()
            "lookup" -> DtcLookupScreen(activity)
            "manualweb" -> ManualScreen(activity, sub)
            "recall" -> RecallScreen(activity)
            "utility" -> UtilityScreen(sub)
            "history" -> HistoryScreen(activity, sub)
            "repair" -> RepairScreen()
            "vehicles" -> VehicleRecordsScreen()
        }
    }
}

fun toolTitle(id: String): String = GROUPS.flatMap { it.second }.firstOrNull { it.id == id.substringBefore(':') }?.title ?: "도구"

/** 전체 도구: 묶음별 아이콘. 이 차에 해당 없는 기능은 흐리게 */
@Composable
private fun ToolList() {
    val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cols = if (maxWidth > 900.dp) 8 else if (maxWidth > 560.dp) 5 else 3
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GROUPS.forEach { (g, items) ->
                Text(g, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
                TileGrid(items, cols) { t, m ->
                    val no = remember(t.id, veh) { Fit.tool(t.id, veh) }.level == Fit.Level.NO
                    IconTile(t.title + if (no) "\n해당 없음" else "", t.icon, m, dim = no) { Ui.openTool(t.id) }
                }
            }
        }
    }
}
