package dev.semanti.scan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.BatteryRunner
import dev.semanti.scan.DiagRunner
import dev.semanti.scan.ScanRunner
import dev.semanti.scan.core.diag.Plain
import dev.semanti.scan.core.diag.Plain.Urgency
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.heavy.Volts
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.PidDef
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/*
 * 일반인용의 나머지 화면: 지금 상태 · 배터리 점검 · 지난 점검.
 */

// ─────────── 지금 상태 ───────────

/** 계기판에 안 나오는 값까지 쉬운 말로. 차가 보내지 않는 값은 칸이 안 나와요 */
@Composable
fun EasyLive() {
    val car by AppGraph.carKey.collectAsStateWithLifecycle(); val conn by AppGraph.conn.collectAsStateWithLifecycle(); val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    var vals by remember(car) { mutableStateOf<Map<String, Double>>(emptyMap()) }; var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(car) {
        var asked: ElmConnection? = null; var defs = emptyList<PidDef>(); var miss = 0
        while (isActive) {
            val e = AppGraph.elm
            if (e == null) { vals = emptyMap(); err = AppGraph.conn.value.let { c -> if (c.busy != null) null else c.error ?: "진단기를 연결하면 값이 나와요" }; delay(800); continue }
            if (ScanRunner.state.value.busy || DiagRunner.state.value.phase == DiagRunner.Phase.READING || dev.semanti.scan.Guiding.busy) { delay(600); continue }   // 다른 일이 차를 읽는 동안에는 비켜 줘요
            val r = withContext(Dispatchers.IO) { runCatching {
                AppGraph.ensureCar(e); val o = ObdService(e)
                if (asked !== e) { val live = o.liveDefs(); defs = Plain.NOW.mapNotNull { k -> live.firstOrNull { it.key == k } }; asked = e }
                ObdService.engineOnly(o.readPids(defs)).associate { it.def.key to it.value }
            } }
            r.onSuccess { m -> if (m.isNotEmpty()) { miss = 0; err = null; vals = vals + m } else if (++miss >= 3) err = "차가 값을 보내지 않아요. 키를 켰는지 보세요" }.onFailure { vals = emptyMap(); err = it.message; delay(2500) }
            delay(500)
        }
    }
    val p = Plain.default; val ev = DiagRunner.kindOf(veh) == EngineKind.EV; val k = if (Volts.truck) 2.0 else 1.0
    // 단자 전압은 값을 못 읽는 차에서도 진단기가 재 줘요
    val volt = vals["ecu_voltage"] ?: conn.voltage.takeIf { conn.connected && vals.isNotEmpty() }; val on = if (ev) volt?.let { it / k >= 13.0 } else vals["rpm"]?.let { it > 300 }
    val list = Plain.NOW.mapNotNull { key -> (if (key == "ecu_voltage") volt else vals[key])?.let { p.now(key, it, on, k) } }
    val worst = list.filter { it.urgency != null && it.urgency!! <= Urgency.CHECK }.sortedBy { it.urgency!!.ordinal }
    ToolPage(keys = listOf(FKey("내 차 점검", Icons.Outlined.FactCheck, main = true) { DiagRunner.start(); Ui.openAi() })) {
        Column(Modifier.fillMaxWidth().padding(horizontal = EDGE).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (list.isEmpty()) { if (err != null) EmptyBody("아직 값이 없어요", err!!) else StatusLine("차에서 값을 읽는 중이에요"); return@Column }
            StatusCard(worst.firstOrNull()?.urgency ?: Urgency.CLEAR, if (worst.isEmpty()) "지금 이상한 값은 없어요" else worst.first().let { "${it.name} ${it.value}" }, if (worst.isEmpty()) (if (on == false && !ev) "시동을 걸면 충전과 온도까지 볼 수 있어요" else "여기 나온 값만 본 거예요. 고장이 있는지는 '내 차 점검'으로 보세요") else worst.first().text + ".")
            err?.let { Note(it, error = true) }
            TileGrid(list, if (twoPane) 4 else if (narrowWindow) 2 else 3) { x, m -> NowTile(x, m) }
        }
    }
}

@Composable
private fun NowTile(x: Plain.Now, modifier: Modifier) { val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography; val l = x.urgency?.takeIf { it <= Urgency.CHECK }?.let { lookOf(it) }
    Card(modifier.fillMaxHeight(), colors = CardDefaults.cardColors(containerColor = l?.bg ?: cs.surfaceContainer, contentColor = l?.fg ?: cs.onSurface)) { Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(x.name, style = ty.titleSmall, color = l?.fg ?: cs.onSurfaceVariant); Text(x.value, style = ty.headlineMedium); if (x.text.isNotBlank()) Text(x.text, style = ty.bodyMedium)
    } }
}

// ─────────── 배터리 점검 ───────────

@Composable
internal fun EasyBattery() {
    val st by BatteryRunner.state.collectAsStateWithLifecycle(); val p = Plain.default; val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography
    ToolPage(keys = listOf(if (st.running) FKey("멈추기", Icons.Outlined.Stop, danger = true) { BatteryRunner.stop() } else FKey(if (st.result == null) "점검 시작" else "다시 점검", Icons.Outlined.PlayArrow, main = true) { BatteryRunner.start() })) {
        CoachSeat("battery", Modifier.fillMaxWidth().padding(horizontal = EDGE))
        if (!st.running && st.result == null && st.error == null) EmptyBody("'점검 시작'을 누르고 운전석으로 가세요", "시동을 끄고 거는 때를 하나씩 크게 보여 주고 말로도 알려 드려요. 시동을 걸 때까지 기다리니 서두르지 않아도 돼요")
        StatusLine(null, st.error)
        st.result?.let { r -> val b = remember(r) { p.battery(r.findings) }
            Column(Modifier.fillMaxWidth().padding(horizontal = EDGE, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusCard(b.urgency, b.title, b.text + ".")
                b.rows.forEach { x -> Panel(Modifier.fillMaxWidth()) { Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    val (icon, tint) = when (x.urgency) { null -> Icons.Outlined.HelpOutline to cs.outline; Urgency.OK, Urgency.CLEAR -> Icons.Outlined.CheckCircle to cs.ok; Urgency.SOON, Urgency.STOP -> Icons.Outlined.WarningAmber to cs.error; else -> Icons.Outlined.WarningAmber to cs.tertiary }
                    Icon(icon, null, Modifier.size(28.dp), tint = tint)
                    Column(Modifier.weight(1f).padding(horizontal = 16.dp)) { Text(x.name, style = ty.titleMedium); Text(x.text, style = ty.bodyLarge) }
                    if (x.value.isNotBlank()) Text(x.value, style = ty.titleMedium, color = cs.onSurfaceVariant)
                } } }
            }
        }
    }
}

// ─────────── 지난 점검 ───────────

@Composable
fun EasyHistory() {
    val log by DiagRunner.log.collectAsStateWithLifecycle(); val p = Plain.default; val ty = MaterialTheme.typography; val cs = MaterialTheme.colorScheme
    val list = remember(log) { log.map { p.past(it) } }; var open by remember { mutableStateOf<Long?>(null) }
    ToolPage(keys = listOf(FKey("내 차 점검", Icons.Outlined.FactCheck, main = true) { DiagRunner.start(); Ui.openAi() })) {
        if (list.isEmpty()) EmptyBody("지난 점검이 없어요", "'내 차 점검'을 하면 결과가 저절로 여기에 남아요")
        list.forEachIndexed { i, x -> val more = x.found.isNotEmpty()
            TableRow(i, minHeight = 80.dp, onClick = if (more) ({ open = if (open == x.id) null else x.id }) else null) {
                Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(x.title, style = ty.titleMedium); Text(listOf(DAY.format(Date(x.id)), x.car).filter { it.isNotBlank() }.joinToString(" · "), style = ty.bodyMedium, color = cs.onSurfaceVariant) }
                UrgencyTag(x.urgency); if (more) Icon(if (open == x.id) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (open == x.id) "접기" else "펼치기", Modifier.padding(start = 8.dp))
            }
            Reveal(open == x.id) { Column(Modifier.fillMaxWidth().padding(horizontal = sidePad, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { x.found.forEach { (t, codes) -> Column { Text(t, style = ty.bodyLarge); if (codes.isNotBlank()) Text("고장코드 $codes", style = ty.bodyMedium, color = cs.onSurfaceVariant) } } } }
        }
    }
}
