package dev.semanti.scan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.ElectricBolt
import androidx.compose.material.icons.outlined.Hearing
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.heavy.HeavySearch
import dev.semanti.scan.core.heavy.Volts
import dev.semanti.scan.core.j1939.J1939
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.obd.SensorDiagnosis.Level
import dev.semanti.scan.core.vehicle.Catalog

/** 24V 차에 무엇을 꽂아야 하는지 */
private const val PLUG = "쓸 수 있는 것은 둘 중 하나예요.\n· 입력 전압이 24V까지라고 적힌 진단기\n· 24V→12V 변환 젠더를 끼운 일반 진단기"
private const val PIN = "2004~2007년 마이티·카운티(D4DD 엔진)는 단자 배선이 달라서 전용 핀 젠더도 있어야 해요."

/** 24V 상용차를 고르면 꽂기 전에 한 번 알려 줘요 */
@Composable
fun TruckNotice() {
    val r by AppGraph.truckNotice.collectAsStateWithLifecycle(); val car = r ?: return
    fun close() { AppGraph.truckNotice.value = null }
    AlertDialog(onDismissRequest = ::close, icon = { Icon(Icons.Outlined.ElectricBolt, null) }, title = { Text("${car.model.ifBlank { "이 차" }}: 24V 차예요") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("12V 전용 진단기를 그대로 꽂으면 타 버려요. 흔한 ELM327 미니는 대부분 12V 전용이에요.", color = MaterialTheme.colorScheme.error)
            Text(PLUG)
            if (Catalog.needsPinAdapter(car)) Text(PIN)
        } },
        confirmButton = { TextButton(onClick = ::close) { Text("확인") } },
        dismissButton = { TextButton(onClick = { AppGraph.settings.truckQuiet = "1"; close() }) { Text("다시 안 보기") } })
}

/**
 * 상용차 통신: 24V 트럭·버스와 어떻게 말이 통했는지 보고 다시 찾는 화면. 고장코드·센서데이터는 승용차와 같은 화면에서 봐요.
 * '방송 듣기'는 차에 도는 J1939 방송을 그대로 받아서 어떤 장치가 있는지, 무슨 등이 켜졌는지 보여 줘요.
 */
@Composable
fun TruckScreen() {
    val scope = rememberCoroutineScope(); val cs = MaterialTheme.colorScheme
    val conn by AppGraph.conn.collectAsStateWithLifecycle(); val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle(); val tried by AppGraph.truckTried.collectAsStateWithLifecycle()
    var res by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }; var err by remember { mutableStateOf<String?>(null) }
    val picked = Catalog.isTruck(veh); val lost = conn.connected && conn.truck == null && tried.isNotEmpty()
    fun search() { val had = AppGraph.elm != null; busy = "통신 방식 찾는 중"; err = null; res = null; scope.readCar(needCar = false, block = { e -> Volts.truck = true; AppGraph.ensureTruck(e, again = had) }) { busy = null; err = it.exceptionOrNull()?.message } }
    fun listen() { busy = "방송 듣는 중"; err = null; scope.readCar({ e -> J1939.scan(e, 3.0) }) { r -> busy = null; r.onSuccess { res = it }.onFailure { err = it.message } } }
    val shot by Ui.shotOpt.collectAsStateWithLifecycle(); LaunchedEffect(shot) { if (shot == "bus") listen() }
    ToolPage(keys = listOfNotNull(
        if (!picked) FKey("차종 선택", Icons.Outlined.DirectionsCar) { Ui.selectVehicle.value = true } else null,
        FKey(if (conn.truck == null) "통신 찾기" else "다시 찾기", Icons.Outlined.TravelExplore, enabled = busy == null && conn.busy == null, main = conn.truck == null) { search() },
        FKey("고장코드", Icons.Outlined.Search, enabled = busy == null && conn.busy == null, main = conn.truck != null) { Ui.openScan(dev.semanti.scan.ScanRunner.Request(), null) },
        FKey("센서데이터", Icons.AutoMirrored.Outlined.ShowChart, enabled = busy == null) { Ui.openLive() },
        FKey("방송 듣기", Icons.Outlined.Hearing, enabled = busy == null && conn.busy == null) { listen() },
    )) {
        StatusLine(conn.busy ?: busy, err.takeIf { !lost })
        TableHead { HeadCell("통신 상태", Modifier.weight(1f)); HeadCell("", Modifier.weight(1f)) }
        KvRow(0, "차종", if (picked) veh!!.title else "상용차를 고르지 않았어요", note = if (picked) "" else "고르면 24V 기준과 제어기 이름이 맞춰져요")
        KvRow(1, "통신 방식", conn.truck?.label ?: if (lost) "못 찾았어요" else if (conn.connected) "아직 찾지 않았어요" else "연결 안 됨", if (lost) Level.BAD else null)
        val v = conn.voltage.takeIf { conn.connected }
        KvRow(2, "진단 단자 전압", v?.let { "%.1f V".format(it) } ?: "–", note = if (Volts.converted(v)) "변환 젠더가 만든 전압이라 배터리 상태는 알 수 없어요" else "")
        if (lost) Block { Text(HeavySearch.HELP, style = MaterialTheme.typography.bodyMedium) }
        Callout(cs.errorContainer, cs.onErrorContainer) {
            Text("12V 전용 진단기를 꽂으면 타 버려요", style = MaterialTheme.typography.titleMedium)
            Text(PLUG, style = MaterialTheme.typography.bodyMedium)
            if (!lost) Text(PIN, style = MaterialTheme.typography.bodyMedium)
        }
        res?.let { r ->
            r.str("note")?.let { Note(it, error = true) }
            val now = r["activeFaults"].arr().map { it.obj() }
            val lamps = now.flatMap { g -> g["lamps"].obj().let { l -> listOfNotNull("배출가스 경고등".takeIf { l["mil"] == true }, "빨간 정지등".takeIf { l["redStop"] == true }, "노란 경고등".takeIf { l["amberWarning"] == true }, "보호등".takeIf { l["protect"] == true }) } }.distinct()
            if (now.isNotEmpty()) Note(if (lamps.isEmpty()) "켜진 표시등이 없어요" else "켜진 표시등: " + lamps.joinToString(" · "), error = "빨간 정지등" in lamps)
            val dtcs = (now + r["previousFaults"].arr().map { it.obj() }).flatMap { g -> g["dtcs"].arr().map { (g.str("source") ?: "") to it.obj() } }.distinctBy { (s, d) -> "$s ${d["spn"]} ${d["fmi"]}" }
            if (dtcs.isNotEmpty()) { TableHead { HeadCell("고장 SPN · FMI", Modifier.width(col(120))); HeadCell("뜻", Modifier.weight(1f)); HeadCell("횟수", Modifier.width(col(48))) }
                dtcs.forEachIndexed { i, (src, d) -> TableRow(i) { Text("${d["spn"]} · ${d["fmi"]}", Modifier.width(col(120)), fontWeight = FontWeight.Medium)
                    Column(Modifier.weight(1f)) { Text("${d.str("name")}: ${d.str("failure")}", style = MaterialTheme.typography.bodyMedium); Text(src, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
                    Text("${d["count"]}", Modifier.width(col(48))) } } }
            val parts = r["components"].arr().map { it.obj() }.associate { (it.str("source") ?: "") to it["id"].arr().joinToString(" · ") }
            TableHead { HeadCell("방송하는 장치", Modifier.weight(1f)); HeadCell("부품 정보", Modifier.weight(1f)) }
            r["modules"].arr().map { it.obj() }.forEachIndexed { i, m -> KvRow(i, m.str("name") ?: "", parts[m.str("name")] ?: "–", note = "주소 ${m.str("address")}") }
            val vals = r["values"].arr().map { it.obj() }
            if (vals.isNotEmpty()) { TableHead { HeadCell("방송 값", Modifier.weight(1f)); HeadCell("들은 순간의 값", Modifier.weight(1f)) }
                vals.forEachIndexed { i, x -> KvRow(i, x.str("name") ?: "", "${x.str("text") ?: num(x["value"])} ${if (x.str("text") == null) x.str("unit") ?: "" else ""}".trim()) } }
        }
        if (tried.isNotEmpty()) { TableHead { HeadCell("해 본 통신 방식", Modifier.weight(1f)); HeadCell("결과", Modifier.weight(1f)) }; tried.forEachIndexed { i, (a, b) -> KvRow(i, a, b) } }
    }
}

private fun num(v: Any?): String = (v as? Number)?.toDouble()?.let { if (it % 1.0 == 0.0) "%,d".format(it.toLong()) else "%,.1f".format(it) } ?: ""
