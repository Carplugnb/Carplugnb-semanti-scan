package dev.semanti.scan.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.heavy.Volts
import dev.semanti.scan.DiagRunner
import dev.semanti.scan.core.obd.BatteryTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** 배터리 · 시동 · 충전 시험: 정지 전압 → 크랭킹 최저 전압 → 충전 전압 */
@Composable
fun BatteryScreen() {
    val scope = rememberCoroutineScope(); val conn by AppGraph.conn.collectAsStateWithLifecycle()
    var secs by remember { mutableIntStateOf(15) }
    val samples = remember { mutableStateListOf<Pair<Long, Double>>() }
    var running by remember { mutableStateOf(false) }
    var stop by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<BatteryTest.Result?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    fun start() {
        samples.clear(); result = null; err = null; running = true; stop = false
        AppGraph.demoCar?.let { car -> car.demoRest(); scope.launch(Dispatchers.IO) { Thread.sleep(3500); car.demoCrank() } }   // 데모 차량은 시동을 흉내 내요
        scope.readCar(needCar = false, block = { e -> BatteryTest.record(e, secs.toDouble(), { stop }) { t, v -> scope.launch(Dispatchers.Main) { samples += t to v } } }) { r ->
            r.onSuccess { result = BatteryTest.analyze(it) }.onFailure { err = it.message }; running = false
        }
    }
    val cs = MaterialTheme.colorScheme
    ToolPage(keys = listOf(
        if (running) FKey("멈추기", Icons.Outlined.Stop, danger = true) { stop = true } else FKey("측정 시작", Icons.Outlined.PlayArrow, main = true) { start() },
        FKey("${secs}초 동안", Icons.Outlined.Timer, enabled = !running) { secs = when (secs) { 10 -> 15; 15 -> 25; else -> 10 } },
        FKey("AI 진단", Icons.Outlined.SmartToy, enabled = !running) { DiagRunner.start(symptom = "s_battery"); Ui.openAi() },
    )) {
        if (!running && result == null) conn.voltage?.let { v ->
            TableHead { HeadCell("지금 전압", Modifier.weight(1f)); HeadCell("", Modifier.weight(1f)) }
            val w = v / Volts.k(v)   // 24V 차는 반으로 나눠 같은 기준으로 봐요
            KvRow(0, "진단 단자 전압", "%.1f V".format(v), note = when { Volts.converted(v) -> Volts.CONVERTED; w >= 13.2 -> "시동 중이면 충전 정상이에요"; w >= 12.4 -> "시동을 끈 상태면 충분해요"; w >= 12.1 -> "시동을 끈 상태면 조금 모자라요"; else -> "배터리가 약해요. 시동 시험을 해 보세요" })
        }
        if (samples.isEmpty() && result == null && err == null) EmptyBody("시동을 끈 상태에서 '측정 시작'을 누르세요", "화면이 말할 때 시동을 걸면 정지 전압 · 크랭킹 최저 전압 · 충전 전압을 재요. 차에는 아무것도 보내지 않아요")
        if (running) Panel(Modifier.fillMaxWidth().padding(horizontal = EDGE)) { Column(Modifier.padding(16.dp)) {
            Text(if ((samples.lastOrNull()?.first ?: 0) < 3000) "시동은 아직 걸지 마세요" else if ((samples.lastOrNull()?.first ?: 0) < 9000) "지금 시동을 거세요" else "그대로 두세요", style = MaterialTheme.typography.headlineSmall, color = cs.primary)
            samples.lastOrNull()?.let { Text("%.2f V".format(it.second), style = MaterialTheme.typography.displaySmall) }
        } }
        StatusLine(null, err)
        if (samples.size > 1) Panel(Modifier.fillMaxWidth().padding(horizontal = EDGE, vertical = 8.dp)) { val end = samples.last().first
            MultiChart(listOf(ChartSeries("v", "전압", "V", cs.primary, samples.toList())), end, maxOf(end, secs * 1000L), Modifier.fillMaxWidth().height(208.dp).padding(16.dp), normalized = false) }
        result?.let { r ->
            TableHead { HeadCell("항목", Modifier.weight(1f)); HeadCell("측정값", Modifier.weight(1f)); HeadCell("판정", Modifier.width(col(48))) }
            r.findings.forEachIndexed { i, f -> KvRow(i, f.item, f.evidence, f.level, f.detail) }
        }
    }
}
