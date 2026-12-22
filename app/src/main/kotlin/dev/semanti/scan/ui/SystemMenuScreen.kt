package dev.semanti.scan.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.obd.SystemGroup

/**
 * 시스템 기능 메뉴(지스캔 흐름): 차종 선택 → 시스템 선택 다음에 나오는 화면.
 * 고른 제어기에서 할 일을 스캐너와 같은 순서로 보여 줘요 — 고장코드 진단 · 센서데이터 진단 · 강제구동 · 부가기능 · 시스템 사양.
 * 다른 탭에 다녀와도 이 시스템 안에 머물러요. 뒤로 가기나 진단 탭을 한 번 더 누르면 시스템 선택으로 돌아가요.
 */
@Composable
fun SystemMenuScreen(activity: MainActivity) {
    val sys by Ui.system.collectAsStateWithLifecycle()
    val report by AppGraph.lastReport.collectAsStateWithLifecycle()
    val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val cur = sys ?: return
    val tx = cur.first; val name = cur.second
    val hex = "%03X".format(tx)
    val state = report?.systems?.firstOrNull { it.tx.equals(hex, true) }
    val engine = tx == 0x7E0
    BackHandler { Ui.system.value = null }

    data class F(val title: String, val desc: String, val icon: ImageVector, val go: () -> Unit)
    fun tool(id: String): () -> Unit = { Ui.tab.value = Tab.TOOLS; Ui.tool.value = id }
    val items = listOf(
        F("고장코드 진단", "이 시스템의 고장코드 검색 · 소거 · 고장상황 데이터", Icons.Outlined.Search) {
            Ui.quick.value = false; Ui.deep.value = false; Ui.only.value = setOf(tx); Ui.scanOpen.value = true
        },
        if (engine) F("센서데이터 진단", "실시간 값 · 그래프 · 고정출력 · 기록", Icons.AutoMirrored.Outlined.ShowChart) { Ui.liveMulti.value = false; Ui.tab.value = Tab.LIVE }
        else F("센서데이터 진단", "이 제어기 값은 제조사 항목(확장 센서)으로 봐요", Icons.AutoMirrored.Outlined.ShowChart, tool("signals")),
        F("강제구동", "부품을 직접 움직여 확인", Icons.Outlined.PowerSettingsNew, tool("actuator")),
        F("부가기능", "리셋 · 학습 · 영점 · 정비 모드", Icons.Outlined.Build, tool("special")),
        F("시스템 사양", "제어기 부품번호 · 소프트웨어", Icons.Outlined.Memory, tool("ecuinfo")),
    )

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cols = if (maxWidth > 840.dp) 3 else 2
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { Ui.system.value = null }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "시스템 선택으로") }
                GroupPill(SystemGroup.of(name, hex))
                Spacer(Modifier.padding(start = 10.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleLarge, maxLines = 1)
                    val car = veh?.title ?: listOfNotNull(conn.brand.label.takeIf { conn.brand != dev.semanti.scan.core.vehicle.Brand.OTHER }, conn.modelYear?.toString()).joinToString(" ")
                    Text(listOf(car, hex).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // 지난 검색에서 본 이 시스템 상태
                if (state != null) Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("지난 검색", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(when {
                                state.dtcs.isNotEmpty() -> state.dtcs.joinToString(" · ") { it.full }
                                state.state == dev.semanti.scan.core.obd.SystemResult.State.NO_RESPONSE -> "이 제어기가 응답하지 않았어요(이 차에 없을 수 있어요)"
                                else -> state.note ?: "고장코드 없음"
                            }, style = MaterialTheme.typography.bodyLarge, maxLines = 2)
                        }
                        Text(systemStateText(state), color = systemStateColor(state), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
                items.chunked(cols).forEach { row ->
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { f -> MenuTile(f.title, f.desc, f.icon, Modifier.weight(1f).fillMaxHeight(), f.go) }
                        repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                if (!conn.connected) Text("어댑터가 연결되지 않았어요. 고장코드 진단은 누르면 연결부터 하고, 나머지는 첫 화면에서 연결한 뒤 써 주세요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
