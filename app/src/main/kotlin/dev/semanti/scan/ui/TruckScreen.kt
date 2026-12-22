package dev.semanti.scan.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.j1939.J1939
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** 대형 상용차(트럭 · 버스 · 건설기계) SAE J1939 */
@Composable
fun TruckScreen() {
    val scope = rememberCoroutineScope()
    var res by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var values by remember { mutableStateOf<List<Map<String, Any?>>>(emptyList()) }
    var live by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }; var msg by remember { mutableStateOf<String?>(null) }
    var agreed by remember { mutableStateOf(false) }
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    LaunchedEffect(live) {
        if (!live) return@LaunchedEffect
        val e = AppGraph.elm ?: run { err = "진단기가 연결되지 않았어요"; live = false; return@LaunchedEffect }
        withContext(Dispatchers.IO) { runCatching { J1939.enter(e) }.onFailure { err = it.message; live = false } }
        try { while (isActive && live) { withContext(Dispatchers.IO) { runCatching { J1939.decodeParams(J1939.listen(e, 1.0)) } }.onSuccess { values = it }.onFailure { err = it.message }; delay(200) } }
        finally { withContext(Dispatchers.IO + NonCancellable) { J1939.exit(e) } }
    }
    fun scan() { busy = "버스를 듣는 중…"; err = null; msg = null; scope.readCar({ e -> J1939.scan(e, 3.0) }) { r -> busy = null; r.onSuccess { res = it }.onFailure { err = it.message } } }
    val faults = res?.let { r -> listOf("activeFaults", "previousFaults").sumOf { k -> r[k].arr().sumOf { it.obj()["dtcs"].arr().size } } } ?: 0
    ToolPage(keys = listOf(
        FKey("고장코드 검색", Icons.Outlined.Search, enabled = agreed && busy == null && !live) { scan() },
        if (live) FKey("멈추기", Icons.Outlined.Stop, danger = true) { live = false } else FKey("센서데이터", Icons.Outlined.PlayArrow, enabled = agreed && busy == null) { err = null; live = true },
        FKey("소거 (DM11)", Icons.Outlined.DeleteOutline, enabled = agreed && busy == null && !live && faults > 0, hold = true, danger = true) { busy = "고장코드 소거 중…"; scope.readCar({ e -> J1939.clear(e) }) { r -> busy = null; r.onSuccess { msg = it; scan() }.onFailure { err = it.message } } },
    )) {
        Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer) { Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text("24V 차에 12V 전용 어댑터를 꽂으면 타 버려요", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("대형 트럭·버스는 대부분 24V 예요. 24V 지원이라고 적힌 어댑터나 24V→12V 변환 어댑터를 쓰세요. 포터·봉고·스타리아 같은 소형 상용차는 첫 화면의 차량 진단으로 하면 돼요.", style = MaterialTheme.typography.bodyMedium)
            conn.voltage?.let { v -> Text("지금 전압 %.1fV".format(v) + if (v > 16) " — 24V 계통이에요" else "", fontWeight = FontWeight.Bold) }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(agreed, { agreed = it }); Text("24V 지원 어댑터(또는 변환 어댑터)를 쓰고 있어요") }
        } }
        StatusLine(busy, err, msg)
        res?.str("voltageWarning")?.let { Note(it, error = true) }; res?.str("note")?.let { Note(it, error = true) }
        res?.let { r -> listOf("activeFaults" to "현재 고장 (DM1)", "previousFaults" to "과거 고장 (DM2)").forEach { (k, title) ->
            val groups = r[k].arr().map { it.obj() }; val all = groups.flatMap { g -> g["dtcs"].arr().map { it.obj() } }
            TableHead { HeadCell("SPN · FMI", Modifier.width(110.dp)); HeadCell("$title ${all.size}", Modifier.weight(1f)); HeadCell("횟수", Modifier.width(48.dp)) }
            val lamps = groups.flatMap { g -> g["lamps"].obj().let { l -> listOfNotNull("배출 경고등".takeIf { l["mil"] == true }, "빨간 정지등".takeIf { l["redStop"] == true }, "노란 경고등".takeIf { l["amberWarning"] == true }, "보호등".takeIf { l["protect"] == true }) } }.distinct()
            if (lamps.isNotEmpty()) Note("켜진 표시등: " + lamps.joinToString(" · "), error = "빨간 정지등" in lamps)
            if (all.isEmpty()) TableRow(0) { Text("없음") }
            all.forEachIndexed { i, d -> TableRow(i) { Text("${d["spn"]} · ${d["fmi"]}", Modifier.width(110.dp), fontWeight = FontWeight.Bold); Column(Modifier.weight(1f)) { Text("${d.str("name")} — ${d.str("failure")}", style = MaterialTheme.typography.bodyMedium); Text("${d.str("sourceName")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Text("${d["count"]}", Modifier.width(48.dp)) } }
        } }
        val shown = if (live) values else res?.get("values").arr().map { it.obj() }
        if (shown.isNotEmpty()) { TableHead { HeadCell(if (live) "센서데이터 (실시간)" else "검색할 때 값", Modifier.weight(1f)); HeadCell("값", Modifier.weight(1f)) }; shown.forEachIndexed { i, v -> KvRow(i, v.str("name") ?: "", "${v["value"]} ${v.str("unit") ?: ""}") } }
        res?.let { r -> TableHead { HeadCell("차량 정보", Modifier.weight(1f)); HeadCell("", Modifier.weight(1f)) }; KvRow(0, "차대번호", r.str("vin") ?: "응답 없음")
            r["components"].arr().map { it.obj() }.forEachIndexed { i, c -> KvRow(i + 1, c.str("source") ?: "", c["id"].arr().joinToString(" · ")) }
            Note("응답한 장치: " + r["modules"].arr().joinToString { it.obj().str("name") ?: "" }) }
        if (faults > 0) Note("소거하면 현재 고장(DM1)이 사라져요. 원인이 남아 있으면 다시 떠요. 시동을 끄고(키 ON) 세운 채로 하세요.")
    }
}
