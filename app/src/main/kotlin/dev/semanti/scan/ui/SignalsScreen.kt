package dev.semanti.scan.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.FieldLog
import dev.semanti.scan.core.elm.hexToBytes
import dev.semanti.scan.core.elm.toHex
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.obd.CustomPid
import dev.semanti.scan.core.obd.DtcKo
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.uds.DidGuess
import dev.semanti.scan.core.uds.DidScan
import dev.semanti.scan.core.uds.UdsService
import dev.semanti.scan.core.vehicle.ObdbMap
import dev.semanti.scan.core.vehicle.SignalProbe
import dev.semanti.scan.core.vehicle.SignalSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

private object SigState { var tab by mutableIntStateOf(0); val picked = mutableStateListOf<String>(); var tx by mutableStateOf("7E0") }
private val TABS = listOf("제조사 항목", "항목 찾기", "내 항목")

/** 확장 센서: 표준 OBD 에 없는 제조사 데이터. 공개 정의(OBDb) · 이 차가 답하는 항목 찾기 · 직접 만든 항목 */
@Composable
fun SignalsScreen(start: Int? = null) {
    LaunchedEffect(start) { start?.let { SigState.tab = it } }
    when (SigState.tab) { 0 -> MakerTab(); 1 -> FindTab(); else -> MineTab() }
}

// ─────────── 제조사 항목 ───────────

@Composable
private fun MakerTab() {
    val ss by AppGraph.signalSet.collectAsStateWithLifecycle()
    val status by AppGraph.signalStatus.collectAsStateWithLifecycle()
    val alive by AppGraph.signalAlive.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf("") }
    var group by remember { mutableStateOf<String?>(null) }
    // 시스템을 골라 들어왔으면(예: 변속기) 그 제어기 항목부터 보여 줘요
    val place by Ui.place.collectAsStateWithLifecycle(); val sys = place.system?.takeIf { it.first != 0x7E0 }; val sysHex = sys?.let { "%03X".format(it.first) }
    var onlySys by remember(sysHex) { mutableStateOf(sysHex != null) }
    var probe by remember { mutableStateOf<String?>(null) }
    val probeStop = remember { AtomicBoolean(false) }
    var onlyAlive by remember { mutableStateOf(AppGraph.signalAlive.value != null) }
    val picked = SigState.picked
    val readings = remember { mutableStateMapOf<String, SignalSet.Reading>() }
    var live by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf(false) }
    val set = ss
    LaunchedEffect(live, picked.toList()) {
        if (!live) return@LaunchedEffect
        while (isActive) {
            val st = AppGraph.signalSet.value; val e = AppGraph.elm
            if (st == null || e == null) { err = "진단기가 연결되지 않았어요"; live = false; break }
            val wanted = st.find("").filter { (c, s) -> "${c.key}/${s.id}" in picked }
            withContext(Dispatchers.IO) { runCatching { st.read(UdsService(e), wanted) } }.onSuccess { rs -> rs.forEach { readings[it.signal.id] = it } }.onFailure { err = it.message }
            delay(250)
        }
    }
    fun check() {
        val st = set ?: return
        live = false; probeStop.set(false); probe = "응답 확인 준비 중"; err = null; msg = null
        scope.readCar({ e -> SignalProbe.run(UdsService(e), st, { d, t, a -> probe = "응답 확인 $d/$t · 답한 요청 ${a}개" }, { probeStop.get() }) }) { r ->
            probe = null
            r.onSuccess { res ->
                if (res.stopped) msg = "응답 확인을 멈췄어요(저장하지 않았어요)"
                else if (res.alive.isEmpty()) err = "답한 항목이 하나도 없어요. 키 ON 인지 확인해 주세요"
                else { AppGraph.saveSignalAlive(res.alive); onlyAlive = true; msg = "요청 ${res.checked}개 중 ${res.alive.size}개가 답했어요" + if (res.silentEcus.isNotEmpty()) " · 답 없는 제어기 ${res.silentEcus.joinToString()}" else "" }
            }.onFailure { err = "응답 확인을 못 했어요: ${it.message}" }
        }
    }
    ToolPage(tabs = TABS, tab = 0, onTab = { SigState.tab = it }, scroll = false, keys = listOfNotNull(
        if (live) FKey("멈추기", Icons.Outlined.Stop, danger = true) { live = false } else FKey("읽기 시작", Icons.Outlined.PlayArrow, enabled = picked.isNotEmpty() && set != null) { err = null; live = true },
        if (probe != null) FKey("확인 중지", Icons.Outlined.Stop) { probeStop.set(true) } else FKey("응답 확인", Icons.Outlined.FactCheck, enabled = set != null) { check() },
        FKey("그래프·녹화", Icons.AutoMirrored.Outlined.ShowChart, enabled = picked.isNotEmpty() && set != null) { live = false; LiveState.addMaker(picked.toList()); Ui.openLive(true) },
        FKey("답하는 것만", Icons.Outlined.FilterList, enabled = alive != null, selected = onlyAlive && alive != null) { onlyAlive = !onlyAlive },
        if (set == null) FKey("차종 선택", Icons.Outlined.DirectionsCar) { Ui.selectVehicle.value = true } else FKey("정의 바꾸기", Icons.Outlined.Download) { naming = true },
    ), more = listOf(FKey("고른 것 비우기", enabled = picked.isNotEmpty()) { live = false; picked.clear() }, FKey("응답 확인 결과 지우기", enabled = alive != null) { AppGraph.saveSignalAlive(null); onlyAlive = false })) {
        if (status.isNotBlank()) Note(status)
        StatusLine(probe, err, msg)
        if (set == null) { EmptyBody("이 차의 공개 정의가 아직 없어요", "차종을 고르면 저절로 받아요. 정의가 없는 차는 '항목 찾기'에서 이 차가 답하는 항목을 직접 찾을 수 있어요"); return@ToolPage }
        Block { OutlinedTextField(q, { q = it }, label = { Text("찾기 (${set.signalCount}개 항목)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { if (sys != null) FilterChip(selected = onlySys, onClick = { onlySys = !onlySys }, label = { Text("${sys.second}만") }); ObdbMap.GROUPS.forEach { (l, _) -> FilterChip(selected = group == l, onClick = { group = if (group == l) null else l }, label = { Text(l) }) } } }
        val shown = remember(set, q, group, onlyAlive, alive, onlySys, sysHex) {
            val keys = ObdbMap.GROUPS.firstOrNull { it.first == group }?.second; val qq = q.trim().lowercase()
            set.find("").map { it to DtcKo.translate(it.second.name) }.filter { (cs, ko) ->
                val hay = (cs.second.name + " " + cs.second.path + " " + cs.second.id).lowercase()
                (!onlySys || sysHex == null || cs.first.hdr.equals(sysHex, true)) && (!onlyAlive || alive == null || cs.first.key in alive!!) && (keys == null || keys.any { hay.contains(it) }) && (qq.isEmpty() || hay.contains(qq) || ko.lowercase().contains(qq))
            }.take(300)
        }
        TableHead { HeadCell("", Modifier.width(44.dp)); HeadCell("항목 · 고른 것 ${picked.size}/24", Modifier.weight(1f)); HeadCell("현재값", Modifier.width(120.dp), TextAlign.End) }
        LazyColumn(Modifier.weight(1f)) {
            if (shown.isEmpty()) item { EmptyBody(if (onlySys && sys != null) "공개 정의에 ${sys.second} 항목이 없어요" else "맞는 항목이 없어요", if (onlySys) "위 '${sys?.second}만'을 끄면 다른 제어기 항목이 보여요. '항목 찾기'로 직접 찾아볼 수도 있어요" else "찾는 말이나 묶음을 바꿔 보세요") }
            itemsIndexed(shown, key = { _, (cs, _) -> "${cs.first.key}/${cs.second.id}" }) { i, (cs, ko) ->
                val (c, s) = cs; val id = "${c.key}/${s.id}"; val on = id in picked
                TableRow(i, selected = on, onClick = { if (on) picked -= id else if (picked.size < 24) picked += id }) {
                    Checkbox(on, null, Modifier.width(44.dp))
                    Column(Modifier.weight(1f).padding(end = 8.dp)) { Text(ko, style = MaterialTheme.typography.bodyLarge); Text("${s.name} · ${c.hdr} ${c.request}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
                    Text(readings[s.id]?.let { r -> (r.text ?: r.value?.let { "%.2f".format(it).removeSuffix(".00") } ?: "–") + " " + SignalSet.unitLabel(s.fmt.unit) } ?: "", Modifier.width(120.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.End)
                }
            }
            item { Note("데이터: OBDb (github.com/OBDb, CC BY-SA 4.0). 이름은 영문을 자동 번역한 거예요. '응답 확인'을 하면 이 차에서 실제로 되는 것만 남아요.") }
        }
    }
    if (naming) { var repo by remember { mutableStateOf(AppGraph.settings.obdbRepo) }
        AlertDialog(onDismissRequest = { naming = false }, title = { Text("차종 정의 직접 받기") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text("차종을 고르면 저절로 받아요. 다른 정의를 써 보려면 OBDb 저장소 이름을 넣으세요."); OutlinedTextField(repo, { repo = it }, placeholder = { Text("Kia-EV6") }, singleLine = true) } },
            confirmButton = { Button(onClick = { naming = false; scope.launch { val r = withContext(Dispatchers.IO) { runCatching { AppGraph.downloadSignalSet(repo) } }; msg = if (r.isSuccess) "'$repo' 정의를 받았어요" else null; err = r.exceptionOrNull()?.let { "받지 못했어요: ${it.message}" } } }) { Text("받기") } }, dismissButton = { TextButton(onClick = { naming = false }) { Text("취소") } }) }
}

// ─────────── 항목 찾기 ───────────

/** 공개 정의가 없는 차에서 제어기가 답하는 읽기 항목을 찾아요. 읽기 요청(22·21)만 보내요 */
@Composable
private fun FindTab() {
    val scope = rememberCoroutineScope()
    val vehicle by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val pids by AppGraph.customPids.collectAsStateWithLifecycle()
    val tx = SigState.tx
    var mode by remember { mutableStateOf(DidScan.Mode.QUICK) }
    var hits by remember { mutableStateOf<List<DidScan.Hit>>(emptyList()) }
    var guesses by remember { mutableStateOf<Map<String, List<DidGuess.Guess>>>(emptyMap()) }
    var busy by remember { mutableStateOf<String?>(null) }
    var frac by remember { mutableStateOf(0f) }
    var msg by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    val stop = remember { AtomicBoolean(false) }
    val txOk = Regex("[0-9A-F]{3}|[0-9A-F]{8}").matches(tx)
    LaunchedEffect(tx, vehicle?.id) {   // 이 차·이 제어기에서 전에 찾아 둔 결과
        guesses = emptyMap()
        hits = if (!txOk) emptyList() else withContext(Dispatchers.IO) { runCatching { Json.parse(AppGraph.didFile(tx).readText()).obj()["hits"].arr().map { h -> DidScan.Hit(h.obj().str("request")!!, h.obj().str("data")!!.hexToBytes()) } }.getOrElse { emptyList() } }
    }
    fun find() {
        stop.set(false); busy = "준비 중"; frac = 0f; msg = null; err = null
        scope.readCar({ e -> DidScan.run(UdsService(e), tx, DidScan.plan(conn.brand, mode), { d, t, h -> frac = d.toFloat() / t; busy = "찾는 중 $d/$t · 찾은 항목 ${h}개" }, { stop.get() }) }) { r ->
            busy = null
            r.onSuccess { oc ->
                if (oc.hits.isNotEmpty()) { hits = (oc.hits + hits).distinctBy { it.request }.sortedBy { it.request }
                    scope.launch(Dispatchers.IO) { runCatching { AppGraph.didFile(tx).writeText(Json.stringify(mapOf("tx" to tx, "at" to System.currentTimeMillis(), "hits" to hits.map { it.toMap() }))) } } }
                msg = (oc.note?.let { "$it " } ?: "") + "요청 ${oc.sent}개 중 ${oc.hits.size}개가 답했어요"
                FieldLog.event("항목 찾기", "$tx ${mode.label}: ${oc.sent}개 요청, ${oc.hits.size}개 응답" + (oc.note?.let { " · $it" } ?: ""))
            }.onFailure { err = "찾지 못했어요: ${it.message}" }
        }
    }
    fun guess() {
        stop.set(false); busy = "뜻 추정 준비 중"; frac = 0f; msg = null; err = null
        scope.readCar({ e ->
            val uds = UdsService(e); val obd = ObdService(e); val defs = listOf("coolant", "iat", "rpm", "speed", "map", "throttle", "ecu_voltage").mapNotNull { Pids.find(it) }
            val targets = hits.take(120); val samples = mutableListOf<DidGuess.Sample>()
            for (n in 0 until 5) { if (stop.get()) break
                busy = "뜻 추정 ${n + 1}/5 · 가속 페달을 살짝 밟았다 놓아 주세요"; frac = n / 5f
                val refs = obd.readPids(defs).associate { (if (it.def.key == "ecu_voltage") "voltage" else it.def.key) to it.value }.toMutableMap()
                if ("voltage" !in refs) e.batteryVoltage()?.let { refs["voltage"] = it }
                samples += DidGuess.Sample(refs, targets.mapNotNull { h -> runCatching { uds.request(tx, h.request).data }.getOrNull()?.let { d -> h.request to DidScan.Hit(h.request, d).body } }.toMap()); Thread.sleep(1500) }
            DidGuess.guess(samples)
        }) { r -> busy = null
            r.onSuccess { g -> guesses = g.groupBy { it.request }; msg = if (g.isEmpty()) "표준 센서 값과 맞아떨어지는 자리를 못 찾았어요. 시동이 걸려 있는지 확인해 주세요" else "추정 ${g.size}건(강함 ${g.count { it.strong }}건). '약함'은 값이 안 변해 우연일 수 있어요" }.onFailure { err = "추정하지 못했어요: ${it.message}" } }
    }
    ToolPage(tabs = TABS, tab = 1, onTab = { SigState.tab = it }, scroll = false, keys = listOf(
        if (busy != null) FKey("멈추기", Icons.Outlined.Stop, danger = true) { stop.set(true) } else FKey("찾기 시작", Icons.Outlined.Search, enabled = txOk) { find() },
        FKey("뜻 추정", Icons.Outlined.Lightbulb, enabled = busy == null && hits.isNotEmpty()) { guess() })) {
        Block {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(tx, { SigState.tx = it.uppercase().trim().take(8) }, label = { Text("제어기 주소") }, singleLine = true, isError = !txOk, modifier = Modifier.widthIn(max = 140.dp))
                (vehicle?.ecus.orEmpty().ifEmpty { listOf("7E0", "7E1", "7D1", "7A0") }).take(12).forEach { a -> FilterChip(selected = tx == a, onClick = { SigState.tx = a }, label = { Text(a) }) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { DidScan.Mode.values().forEach { m -> val n = remember(m, conn.brand) { DidScan.plan(conn.brand, m).size }
                FilterChip(selected = mode == m, enabled = busy == null, onClick = { mode = m }, label = { Text("${m.label} · 약 ${maxOf(1, n / 600)}분") }) } }
        }
        StatusLine(busy, err, msg, if (busy != null) frac else null)
        TableHead { HeadCell("요청", Modifier.width(96.dp)); HeadCell("응답 · 추정한 뜻", Modifier.weight(1f)); HeadCell("", Modifier.width(76.dp)) }
        LazyColumn(Modifier.weight(1f)) {
            if (hits.isEmpty() && busy == null) item { EmptyBody("아직 찾은 항목이 없어요", "세워 둔 차에서 키 ON(뜻 추정은 공회전)으로 하세요. 읽기 요청만 보내고 아무것도 쓰지 않아요. 엔진은 보통 7E0, 변속기는 7E1 이에요") }
            itemsIndexed(hits, key = { _, h -> h.request }) { i, h -> val gs = guesses[h.request].orEmpty()
                TableRow(i) {
                    Text("${h.request.take(2)} ${h.request.drop(2)}", Modifier.width(96.dp), fontWeight = FontWeight.SemiBold)
                    Column(Modifier.weight(1f)) { Text(h.body.toHex(" ").take(160), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall); gs.forEach { g -> Text("${g.label} · ${('A' + g.byteIndex)}번째 바이트 · ${g.formula} ${g.unit}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) } }
                    val saved = pids.any { it.header == tx && it.request == h.request }
                    TextButton(enabled = !saved, modifier = Modifier.width(76.dp), onClick = { val g = gs.firstOrNull()
                        AppGraph.saveCustomPids(pids + CustomPid("f${System.currentTimeMillis()}", (g?.let { it.refName + " (추정)" } ?: "찾은 항목") + " $tx ${h.request}", g?.unit ?: "", tx, h.request, g?.formula ?: "A")); msg = "'내 항목'에 넣었어요. 이름과 계산식은 거기서 고쳐요" }) { Text(if (saved) "넣음" else "넣기") }
                }
            }
        }
    }
}

// ─────────── 내 항목 ───────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MineTab() {
    val list by AppGraph.customPids.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var values by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var editing by remember { mutableStateOf<CustomPid?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    fun read(l: List<CustomPid>) { busy = "읽는 중…"; err = null; scope.readCar({ e -> l.associate { p -> p.id to runCatching { "%.2f %s".format(p.read(e), p.unit) }.getOrElse { "읽지 못함: ${it.message}" } } }) { r -> busy = null; r.onSuccess { values = values + it }.onFailure { err = it.message } } }
    ToolPage(tabs = TABS, tab = 2, onTab = { SigState.tab = it }, keys = listOf(
        FKey("전부 읽기", Icons.Outlined.Refresh, enabled = list.isNotEmpty() && busy == null) { read(list) },
        FKey("새로 만들기", Icons.Outlined.Add) { editing = CustomPid("p${System.currentTimeMillis()}", "", "", "7E0", "22", "A") })) {
        StatusLine(busy, err)
        TableHead { HeadCell("이름", Modifier.weight(1f)); HeadCell("값", Modifier.weight(1f)) }
        if (list.isEmpty()) EmptyBody("직접 만든 항목이 없어요", "제조사 데이터를 요청과 계산식으로 정의해서 읽어요. 예: 요청 2101 · 계산식 (A*256+B)/10. 읽기 요청만 돼요")
        list.forEachIndexed { i, p -> KvRow(i, p.name.ifBlank { p.request }, values[p.id] ?: "–", note = "${p.header.ifBlank { "기능 주소" }} · ${p.request} · ${p.formula}") { editing = p } }
    }
    editing?.let { e0 ->
        var e by remember(e0.id) { mutableStateOf(e0) }; val problem = e.check()
        AlertDialog(onDismissRequest = { editing = null }, title = { Text("항목 정의") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(e.name, { e = e.copy(name = it) }, label = { Text("이름") }, placeholder = { Text("변속기 오일 온도") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(e.header, { e = e.copy(header = it.uppercase().trim()) }, label = { Text("제어기 주소") }, singleLine = true, modifier = Modifier.widthIn(max = 140.dp))
                    OutlinedTextField(e.request, { e = e.copy(request = it.uppercase().replace(" ", "")) }, label = { Text("요청") }, placeholder = { Text("2101") }, singleLine = true, modifier = Modifier.widthIn(max = 140.dp))
                    OutlinedTextField(e.formula, { e = e.copy(formula = it) }, label = { Text("계산식") }, placeholder = { Text("(A*256+B)/10") }, singleLine = true, modifier = Modifier.widthIn(max = 180.dp))
                    OutlinedTextField(e.unit, { e = e.copy(unit = it) }, label = { Text("단위") }, singleLine = true, modifier = Modifier.widthIn(max = 100.dp))
                }
                Text("응답의 첫 데이터 바이트가 A, 다음이 B 예요. {A:7} 은 A 의 7번 비트예요.", style = MaterialTheme.typography.bodySmall)
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                values[e.id]?.let { Text("읽은 값: $it", style = MaterialTheme.typography.titleMedium) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedButton(enabled = problem == null, onClick = { read(listOf(e)) }) { Text("한 번 읽어 보기") }; TextButton(onClick = { AppGraph.saveCustomPids(list.filter { it.id != e.id }); editing = null }) { Text("삭제") } }
            }
        }, confirmButton = { Button(enabled = problem == null, onClick = { AppGraph.saveCustomPids(list.filter { it.id != e.id } + e); editing = null }) { Text("저장") } }, dismissButton = { TextButton(onClick = { editing = null }) { Text("취소") } })
    }
}
