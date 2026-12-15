package dev.semanti.scan.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.ElectricCar
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private data class ToolEntry(val id: String, val title: String, val desc: String, val icon: ImageVector)

private val TOOLS = listOf(
    ToolEntry("snapshot", "AI 종합 분석", "센서 데이터 전부 모아 Claude가 원인 분석", Icons.Outlined.AutoAwesome),
    ToolEntry("special", "특수 기능", "오일 리셋·SAS 영점·스로틀 학습·EPB·DPF 재생·인젝터 코딩 등", Icons.Outlined.Tune),
    ToolEntry("truck", "대형 상용차 (J1939)", "트럭·버스·건설기계 SPN/FMI 고장코드·실시간 값", Icons.Outlined.LocalShipping),
    ToolEntry("ecuinfo", "ECU 정보", "부품 번호·SW 버전·보정 ID(Mode 09)", Icons.Outlined.Memory),
    ToolEntry("mode06", "온보드 시험 결과 (Mode 06)", "촉매·O2·EGR·실화 시험값과 합격 범위", Icons.Outlined.Checklist),
    ToolEntry("battery", "배터리 · 시동 · 충전 시험", "크랭킹 최저 전압, 충전 전압 판정", Icons.Outlined.BatteryChargingFull),
    ToolEntry("report", "진단 리포트", "스캔 결과를 고객용 리포트(PDF)로", Icons.Outlined.Description),
    ToolEntry("lookup", "고장코드 찾기", "연결 없이 코드 뜻 찾기", Icons.Outlined.Search),
    ToolEntry("actuator", "강제구동", "냉각팬·펌프 같은 부품을 직접 움직여 확인", Icons.Outlined.PowerSettingsNew),
    ToolEntry("repair", "정비 기록", "증상·점검·교체 부품·진짜 원인 기록, 수리 검증", Icons.Outlined.Groups),
    ToolEntry("history", "스캔 기록 · 전후 비교", "저장된 스캔, 수리 전후 코드 비교", Icons.Outlined.CompareArrows),
    ToolEntry("dashboard", "주행 대시보드 · HUD", "큰 숫자, 좌우 반전, 경고 알림", Icons.Outlined.Speed),
    ToolEntry("signals", "차종 데이터 (EV 배터리 등)", "OBDb 제조사 신호: 배터리·타이어·도어", Icons.Outlined.ElectricCar),
    ToolEntry("nvh", "소리 분석 (NVH)", "마이크로 소음 주파수·차수·방향", Icons.Outlined.GraphicEq),
    ToolEntry("can", "CAN 모니터", "버스에 도는 프레임 엿보기(읽기 전용)", Icons.Outlined.Lan),
    ToolEntry("manual", "정비지침서 검색", "내가 넣은 PDF를 기기 안에서 검색", Icons.AutoMirrored.Outlined.MenuBook),
    ToolEntry("accessory", "보조기기", "BLE 기기 찾기·값 보기(드라이버 추가 예정)", Icons.Outlined.Bluetooth),
)

@Composable
fun ToolsScreen(activity: MainActivity) {
    val open by Ui.tool.collectAsStateWithLifecycle()
    if (open != null) {
        BackHandler { Ui.tool.value = null }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { Ui.tool.value = null }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "도구 목록") }
                Text(TOOLS.firstOrNull { it.id == open }?.title ?: "", style = MaterialTheme.typography.titleMedium)
            }
            Box(Modifier.weight(1f)) {
                when (open) {
                    "snapshot" -> SnapshotScreen(activity)
                    "special" -> SpecialScreen()
                    "truck" -> TruckScreen()
                    "ecuinfo" -> EcuInfoScreen()
                    "mode06" -> Mode06Screen()
                    "battery" -> BatteryScreen()
                    "report" -> ReportScreen(activity)
                    "lookup" -> DtcLookupScreen(activity)
                    "actuator" -> ActuatorScreen()
                    "repair" -> RepairScreen()
                    "history" -> HistoryScreen()
                    "dashboard" -> DashboardScreen()
                    "signals" -> SignalsScreen()
                    "nvh" -> NvhScreen(activity)
                    "can" -> CanMonitorScreen()
                    "manual" -> ManualScreen()
                    "accessory" -> AccessoryScreen()
                }
            }
        }
        return
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("도구", style = MaterialTheme.typography.headlineSmall)
        LazyVerticalGrid(GridCells.Adaptive(260.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(TOOLS, key = { it.id }) { t ->
                Card(Modifier.heightIn(min = 96.dp).clickable { Ui.tool.value = t.id }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(t.icon, null, tint = MaterialTheme.colorScheme.primary)
                        Column {
                            Text(t.title, style = MaterialTheme.typography.titleMedium)
                            Text(t.desc, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
