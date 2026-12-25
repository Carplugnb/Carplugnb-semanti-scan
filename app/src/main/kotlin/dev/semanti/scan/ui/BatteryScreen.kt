package dev.semanti.scan.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.BatteryRunner
import dev.semanti.scan.core.heavy.Volts
import dev.semanti.scan.DiagRunner

/** 배터리 · 시동 · 충전 시험: 시동 끄기 → 쉬는 전압 → 시동 걸기 → 충전 전압. 언제 무엇을 할지는 안내 카드가 하나씩 알려 줘요 */
@Composable
fun BatteryScreen() {
    if (Ui.easy) { EasyBattery(); return }
    val conn by AppGraph.conn.collectAsStateWithLifecycle(); val st by BatteryRunner.state.collectAsStateWithLifecycle(); val cs = MaterialTheme.colorScheme
    ToolPage(keys = listOf(
        if (st.running) FKey("멈추기", Icons.Outlined.Stop, danger = true) { BatteryRunner.stop() } else FKey("측정 시작", Icons.Outlined.PlayArrow, main = true) { BatteryRunner.start() },
        FKey("AI 진단", Icons.Outlined.SmartToy, enabled = !st.running) { DiagRunner.start(symptom = "s_battery"); Ui.openAi() },
    )) {
        CoachSeat("battery", Modifier.fillMaxWidth().padding(horizontal = EDGE))
        if (!st.running && st.result == null) conn.voltage?.let { v ->
            TableHead { HeadCell("지금 전압", Modifier.weight(1f)); HeadCell("", Modifier.weight(1f)) }
            val w = v / Volts.k(v)   // 24V 차는 반으로 나눠 같은 기준으로 봐요
            KvRow(0, "진단 단자 전압", "%.1f V".format(v), note = when { Volts.converted(v) -> Volts.CONVERTED; w >= 13.2 -> "시동 중이면 충전 정상이에요"; w >= 12.4 -> "시동을 끈 상태면 충분해요"; w >= 12.1 -> "시동을 끈 상태면 조금 모자라요"; else -> "배터리가 약해요. 시동 시험을 해 보세요" })
        }
        if (!st.running && st.samples.isEmpty() && st.result == null && st.error == null) EmptyBody("'측정 시작'을 누르고 운전석으로 가세요", "시동을 끄고 거는 때를 하나씩 크게 보여 주고 말로도 알려 드려요. 시동을 걸 때까지 기다리니 서두르지 않아도 돼요. 전압과 회전수를 읽기만 해요")
        StatusLine(null, st.error)
        if (st.samples.size > 1) Panel(Modifier.fillMaxWidth().padding(horizontal = EDGE, vertical = 8.dp)) { val end = st.samples.last().first
            MultiChart(listOf(ChartSeries("v", "전압", "V", cs.primary, st.samples)), end, maxOf(end, 15_000), Modifier.fillMaxWidth().height(208.dp).padding(16.dp), normalized = false) }
        st.result?.let { r ->
            TableHead { HeadCell("항목", Modifier.weight(1f)); HeadCell("측정값", Modifier.weight(1f)); HeadCell("판정", Modifier.width(col(48))) }
            r.findings.forEachIndexed { i, f -> KvRow(i, f.item, f.evidence, f.level, f.detail) }
        }
    }
}
