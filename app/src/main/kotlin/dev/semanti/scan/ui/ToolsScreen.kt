package dev.semanti.scan.ui

import androidx.compose.runtime.remember
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ElectricCar
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private data class ToolEntry(val id: String, val title: String, val desc: String, val icon: ImageVector)
private data class ToolGroup(val title: String, val items: List<ToolEntry>)

private val GROUPS = listOf(
    ToolGroup("분석", listOf(
        ToolEntry("snapshot", "AI 종합 분석", "센서 데이터를 전부 모아 Claude가 원인을 좁혀요", Icons.Outlined.Insights),
        ToolEntry("mode06", "온보드 시험 결과", "Mode 06 · 촉매·O2·EGR·실화 시험값과 합격 범위", Icons.Outlined.Checklist),
        ToolEntry("nvh", "소리 분석", "주파수·엔진 차수·방향", Icons.Outlined.GraphicEq),
        ToolEntry("battery", "배터리 · 시동 · 충전", "크랭킹 최저 전압, 충전 전압", Icons.Outlined.BatteryChargingFull),
        ToolEntry("emission", "정기검사 미리 보기", "경고등 · 고장코드 · 자기진단 완료 여부로 통과 가능성 확인", Icons.Outlined.Checklist),
    )),
    ToolGroup("시험 · 기능", listOf(
        ToolEntry("actuator", "강제구동", "냉각팬·펌프 같은 부품을 직접 움직여 확인", Icons.Outlined.PowerSettingsNew),
        ToolEntry("special", "부가기능", "오일 리셋 · SAS 영점 · 스로틀 학습 · EPB · DPF 재생", Icons.Outlined.Tune),
    )),
    ToolGroup("차량 정보", listOf(
        ToolEntry("recall", "리콜 · 결함 신고", "국내 리콜 조회 바로가기 · 미국 NHTSA 리콜과 소비자 신고", Icons.Outlined.Search),
        ToolEntry("ecuinfo", "시스템 사양", "ECU 부품 번호 · SW 버전 · 보정 ID", Icons.Outlined.Memory),
        ToolEntry("signals", "확장 센서 (제조사 항목)", "변속기 오일 온도 · 실화·노크 · 배터리 센서 · EV 배터리 · 타이어", Icons.Outlined.ElectricCar),
        ToolEntry("didscan", "항목 찾기 (실험)", "공개 정의가 없는 차에서 제어기가 답하는 센서 항목 찾기 · 읽기만", Icons.Outlined.Search),
        ToolEntry("truck", "대형 상용차 (J1939)", "트럭 · 버스 · 건설기계", Icons.Outlined.LocalShipping),
        ToolEntry("can", "CAN 모니터", "버스 프레임 엿보기(읽기만)", Icons.Outlined.Lan),
    )),
    ToolGroup("기록 · 자료", listOf(
        ToolEntry("history", "스캔 기록 · 전후 비교", "저장된 스캔, 수리 전후 코드 비교", Icons.Outlined.CompareArrows),
        ToolEntry("report", "진단 리포트", "고객용 리포트(PDF로 저장)", Icons.Outlined.Description),
        ToolEntry("repair", "정비 기록", "증상 · 점검 · 부품 · 진짜 원인", Icons.Outlined.Groups),
        ToolEntry("manualweb", "정비지침서 (현대·기아 GSW 등)", "직접 로그인해서 보고, 필요한 화면만 AI에게 보여 주기", Icons.AutoMirrored.Outlined.MenuBook),
        ToolEntry("manual", "정비지침서 검색", "내 PDF를 기기 안에서 검색", Icons.AutoMirrored.Outlined.MenuBook),
        ToolEntry("lookup", "고장코드 찾기", "연결 없이 코드 뜻 찾기", Icons.Outlined.Search),
        ToolEntry("vehicles", "차량 기록", "차량번호 · 고객 메모 · 지난 진단, 골라서 바로 진단", Icons.Outlined.Search),
        ToolEntry("utility", "유틸리티", "단위 변환 · 정비 계산기 · 약어 사전", Icons.Outlined.Tune),
        ToolEntry("jargon", "현장용어 사전", "찐빠 · 스베루 · 기리까이 · 야마 … 표준어 뜻", Icons.AutoMirrored.Outlined.MenuBook),
    )),
    ToolGroup("기타", listOf(
        ToolEntry("dashboard", "주행 대시보드 · HUD", "큰 숫자, 좌우 반전, 경고", Icons.Outlined.Speed),
        ToolEntry("trip", "연비 · 트립 컴퓨터", "순간·평균 연비, 주행 거리, CO2", Icons.Outlined.Speed),
        ToolEntry("perf", "가속 · 제동 측정", "0→100km/h, 400m, 100→0 제동, 출력 추정", Icons.Outlined.Speed),
        ToolEntry("custompid", "내가 만든 PID", "제조사 데이터를 계산식으로 직접 정의해 읽기", Icons.Outlined.Tune),
        ToolEntry("accessory", "보조기기", "BLE 기기 찾기 · 값 보기", Icons.Outlined.Bluetooth),
    )),
)
private val ALL = GROUPS.flatMap { it.items }

@Composable
fun ToolsScreen(activity: MainActivity) {
    val open by Ui.tool.collectAsStateWithLifecycle()
    PushContent(open, { if (it == null) 0 else 1 }) { id ->
        if (id == null) ToolList() else Column(Modifier.fillMaxSize()) {
            BackHandler { Ui.tool.value = null }
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { Ui.tool.value = null }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "도구 목록") }
                Text(ALL.firstOrNull { it.id == id }?.title ?: "", style = MaterialTheme.typography.titleLarge)
            }
            Box(Modifier.weight(1f)) {
                when (id) {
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
                    "didscan" -> DidFinderScreen()
                    "nvh" -> NvhScreen(activity)
                    "can" -> CanMonitorScreen()
                    "manual" -> ManualScreen()
                    "accessory" -> AccessoryScreen()
                    "emission" -> EmissionScreen()
                    "trip" -> TripScreen()
                    "perf" -> PerformanceScreen()
                    "custompid" -> CustomPidScreen()
                    "jargon" -> JargonScreen()
                    "vehicles" -> VehicleRecordsScreen()
                    "utility" -> UtilityScreen()
                    "recall" -> RecallScreen(activity)
                    "manualweb" -> ManualBrowserScreen(activity)
                }
            }
        }
    }
}

@Composable
private fun ToolList() {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val twoCol = maxWidth > 900.dp
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp)) {
            Text("도구", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 8.dp))
            if (twoCol) Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(24.dp)) {
                Column(Modifier.weight(1f)) { GROUPS.filterIndexed { i, _ -> i % 2 == 0 }.forEach { Group(it) } }
                Column(Modifier.weight(1f)) { GROUPS.filterIndexed { i, _ -> i % 2 == 1 }.forEach { Group(it) } }
            } else GROUPS.forEach { Group(it) }
        }
    }
}

@Composable
private fun Group(g: ToolGroup) {
    val veh by dev.semanti.scan.AppGraph.currentVehicle.collectAsStateWithLifecycle()
    val F = dev.semanti.scan.core.vehicle.Fit
    Text(g.title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp, start = 4.dp))
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp)) {
        Column {
            g.items.forEachIndexed { i, t ->
                val v = remember(t.id, veh) { F.tool(t.id, veh) }
                val no = v.level == dev.semanti.scan.core.vehicle.Fit.Level.NO
                ListItem(
                    modifier = Modifier.clickable { Ui.tool.value = t.id },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    leadingContent = { Icon(t.icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                    headlineContent = { Text(t.title, color = if (no) MaterialTheme.colorScheme.onSurfaceVariant else androidx.compose.ui.graphics.Color.Unspecified) },
                    supportingContent = {
                        Column {
                            Text(t.desc, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            if (v.reason.isNotBlank()) Text((if (no) "이 차엔 해당 없음 · " else "이 차에선 ") + v.reason, style = MaterialTheme.typography.bodySmall,
                                color = if (no) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary)
                        }
                    },
                    trailingContent = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline) },
                )
                if (i < g.items.lastIndex) HorizontalDivider(Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            }
        }
    }
}
