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
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.SensorHunt
import dev.semanti.scan.core.elm.toHex
import dev.semanti.scan.core.obd.CustomPid
import dev.semanti.scan.core.obd.DtcKo
import dev.semanti.scan.core.uds.DidScan
import dev.semanti.scan.core.uds.UdsService
import dev.semanti.scan.core.vehicle.ObdbMap
import dev.semanti.scan.core.vehicle.SignalSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private object SigState { var tab by mutableIntStateOf(0); val picked = mutableStateListOf<String>(); var tx by mutableStateOf("7E0") }
private val TABS = listOf("제조사 항목", "항목 찾기", "내 항목")

/** 확장 센서: 표준 OBD 에 없는 제조사 데이터. 공개 정의(OBDb) · 이 차가 답하는 항목 찾기 · 직접 만든 항목 */
@Composable
fun SignalsScreen(start: Int? = null) {
    OpenTab(start) { SigState.tab = it }
    Tabbed(TABS, SigState.tab, { SigState.tab = it }) { when (it) { 0 -> MakerTab(); 1 -> FindTab(); else -> MineTab() } }
}

// ─────────── 제조사 항목 ───────────

@Composable
private fun MakerTab() {
    val ss by AppGraph.signalSet.collectAsStateWithLifecycle()
    val status by AppGraph.signalStatus.collectAsStateWithLifecycle()
    val alive by AppGraph.signalAlive.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var q by rememberSaveable { mutableStateOf("") }
    var group by remember { mutableStateOf<String?>(null) }
    // 시스템을 골라 들어왔으면(예: 변속기) 그 제어기 항목부터 보여 줘요
    val place by Ui.place.collectAsStateWithLifecycle(); val sys = place.system?.takeIf { it.first != 0x7E0 }; val sysHex = sys?.let { "%03X".format(it.first) }
    var onlySys by remember(sysHex) { mutableStateOf(sysHex != null) }
    var onlyAlive by remember { mutableStateOf(AppGraph.signalAlive.value != null) }
    val picked = SigState.picked
    val carKey by AppGraph.carKey.collectAsStateWithLifecycle()
    val readings = remember(ss, carKey) { mutableStateMapOf<String, SignalSet.Reading>() }   // 앞 차나 앞 정의로 읽은 값을 이어 보여 주지 않아요
    LaunchedEffect(ss) { ss?.find("")?.mapTo(HashSet()) { (c, s) -> "${c.key}/${s.id}" }?.let { all -> picked.retainAll(all) } }
    var live by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf(false) }
    val set = ss
    LaunchedEffect(live, picked.toList(), readings) {
        if (!live) return@LaunchedEffect
        var mute = 0
        while (isActive) {
            val st = AppGraph.signalSet.value; val e = AppGraph.elm
            if (st == null || e == null) { err = "진단기가 연결되지 않았어요"; live = false; break }
            val wanted = st.find("").filter { (c, s) -> "${c.key}/${s.id}" in picked }
            withContext(Dispatchers.IO) { runCatching { st.read(UdsService(e), wanted) } }.onSuccess { rs -> rs.forEach { readings[it.signal.id] = it }
                if (rs.any { it.value != null }) { mute = 0; err = null } else if (++mute == 3) err = "고른 항목에 차가 답하지 않아요. 키가 켜져 있는지 보고, '응답 확인'으로 이 차에서 되는 항목을 찾아보세요" }.onFailure { err = it.message }
            delay(250)
        }
    }
    val hunt by SensorHunt.state.collectAsStateWithLifecycle(); val probing = hunt.job == SensorHunt.Job.PROBE
    LaunchedEffect(alive) { if (alive != null) onlyAlive = true }
    ToolPage(scroll = false, keys = listOfNotNull(
        if (live) FKey("멈추기", Icons.Outlined.Stop, danger = true) { live = false } else FKey("읽기 시작", Icons.Outlined.PlayArrow, enabled = picked.isNotEmpty() && set != null, main = true) { err = null; live = true },
        if (probing) FKey("확인 중지", Icons.Outlined.Stop) { SensorHunt.stop() } else FKey("응답 확인", Icons.Outlined.FactCheck, enabled = set != null && hunt.job == null) { live = false; err = null; msg = null; set?.let { SensorHunt.probe(it) } },
        FKey("그래프·녹화", Icons.AutoMirrored.Outlined.ShowChart, enabled = picked.isNotEmpty() && set != null) { live = false; LiveState.addMaker(picked.toList()); Ui.openLive(true) },
        FKey("답하는 것만", Icons.Outlined.FilterList, enabled = alive != null, selected = onlyAlive && alive != null) { onlyAlive = !onlyAlive },
        if (set == null) FKey("차종 선택", Icons.Outlined.DirectionsCar) { Ui.selectVehicle.value = true } else FKey("정의 바꾸기", Icons.Outlined.Download) { naming = true },
    ), more = listOf(FKey("고른 것 비우기", enabled = picked.isNotEmpty()) { live = false; picked.clear() }, FKey("응답 확인 결과 지우기", enabled = alive != null) { AppGraph.saveSignalAlive(null); onlyAlive = false })) {
        if (status.isNotBlank()) Note(status)
        val mine = hunt.last == SensorHunt.Job.PROBE
        StatusLine(hunt.step.takeIf { probing }, err ?: hunt.error.takeIf { mine }, msg ?: hunt.message.takeIf { mine }, if (probing) hunt.frac else null)
        if (set == null) { EmptyBody("이 차의 공개 정의가 아직 없어요", "차종을 고르면 저절로 받아요. 정의가 없는 차는 '항목 찾기'에서 이 차가 답하는 항목을 직접 찾을 수 있어요"); return@ToolPage }
        Block { OutlinedTextField(q, { q = it }, label = { Text("찾기 (${set.signalCount}개 항목)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { if (sys != null) PickChip(selected = onlySys, onClick = { onlySys = !onlySys }, label = { Text("${sys.second}만") }); ObdbMap.GROUPS.forEach { (l, _) -> PickChip(selected = group == l, onClick = { group = if (group == l) null else l }, label = { Text(l) }) } } }
        val shown = remember(set, q, group, onlyAlive, alive, onlySys, sysHex) {
            val keys = ObdbMap.GROUPS.firstOrNull { it.first == group }?.second; val qq = q.trim().lowercase()
            set.find("").map { it to DtcKo.translate(it.second.name) }.filter { (cs, ko) ->
                val hay = (cs.second.name + " " + cs.second.path + " " + cs.second.id).lowercase()
                (!onlySys || sysHex == null || cs.first.hdr.equals(sysHex, true)) && (!onlyAlive || alive == null || cs.first.key in alive!!) && (keys == null || keys.any { hay.contains(it) }) && (qq.isEmpty() || hay.contains(qq) || ko.lowercase().contains(qq))
            }.take(300)
        }
        TableHead { HeadCell("", Modifier.width(col(44))); HeadCell("항목 · 고른 것 ${picked.size}/24", Modifier.weight(1f)); HeadCell("현재값", Modifier.width(col(120)), TextAlign.End) }
        LazyColumn(Modifier.weight(1f)) {
            if (shown.isEmpty()) item { EmptyBody(if (onlySys && sys != null) "공개 정의에 ${sys.second} 항목이 없어요" else "맞는 항목이 없어요", if (onlySys) "위 '${sys?.second}만'을 끄면 다른 제어기 항목이 보여요. '항목 찾기'로 직접 찾아볼 수도 있어요" else "찾는 말이나 묶음을 바꿔 보세요") }
            itemsIndexed(shown, key = { _, (cs, _) -> "${cs.first.key}/${cs.second.id}" }) { i, (cs, ko) ->
                val (c, s) = cs; val id = "${c.key}/${s.id}"; val on = id in picked
                TableRow(i, selected = on, onClick = { if (on) picked -= id else if (picked.size < 24) picked += id }) {
                    Checkbox(on, null, Modifier.width(col(44)))
                    Column(Modifier.weight(1f).padding(end = 8.dp)) { Text(ko, style = MaterialTheme.typography.bodyLarge); Text("${s.name} · ${c.hdr} ${c.request}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
                    Text(readings[s.id]?.let { r -> r.text ?: r.value?.let { "%.2f".format(it).removeSuffix(".00") + " " + SignalSet.unitLabel(s.fmt.unit) } ?: "–" } ?: "", Modifier.width(col(120)), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.End)
                }
            }
            item { Note("데이터: OBDb (github.com/OBDb, CC BY-SA 4.0). 이름은 영문을 자동 번역한 거예요. '응답 확인'을 하면 이 차에서 실제로 되는 것만 남아요.") }
        }
    }
    if (naming) { var repo by remember { mutableStateOf(AppGraph.settings.obdbRepo) }
        AlertDialog(onDismissRequest = { naming = false }, properties = STAY, title = { Text("차종 정의 직접 받기") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text("차종을 고르면 저절로 받아요. 다른 정의를 써 보려면 OBDb 저장소 이름을 넣으세요. 비우고 받으면 차종에 맞는 것으로 돌아가요."); OutlinedTextField(repo, { repo = it }, placeholder = { Text("Kia-EV6") }, singleLine = true) } },
            confirmButton = { Button(onClick = { naming = false; scope.launch { val r = withContext(Dispatchers.IO) { runCatching { AppGraph.downloadSignalSet(repo) } }; msg = if (r.isSuccess) (if (repo.isBlank()) "차종에 맞는 정의로 돌아갔어요" else "'$repo' 정의를 받았어요") else null; err = r.exceptionOrNull()?.let { "받지 못했어요: ${it.message}" } } }) { Text("받기") } }, dismissButton = { TextButton(onClick = { naming = false }) { Text("취소") } }) }
}

// ─────────── 항목 찾기 ───────────

/** 공개 정의가 없는 차에서 제어기가 답하는 읽기 항목을 찾아요. 읽기 요청(22·21)만 보내요. 다른 화면에 가 있어도 계속 찾아요 */
@Composable
private fun FindTab() {
    val vehicle by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val pids by AppGraph.customPids.collectAsStateWithLifecycle()
    val hunt by SensorHunt.state.collectAsStateWithLifecycle()
    val busy = hunt.job == SensorHunt.Job.FIND || hunt.job == SensorHunt.Job.GUESS; val mine = hunt.last == SensorHunt.Job.FIND || hunt.last == SensorHunt.Job.GUESS
    val tx = if (busy) hunt.tx else SigState.tx
    var mode by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(DidScan.Mode.QUICK) }
    val hits = if (hunt.tx == tx) hunt.hits else emptyList(); val guesses = hunt.guesses
    val txOk = Regex("[0-9A-F]{3}|[0-9A-F]{8}").matches(tx)
    LaunchedEffect(tx, vehicle?.id) { if (txOk) SensorHunt.show(tx) }   // 이 차·이 제어기에서 전에 찾아 둔 결과
    ToolPage(scroll = false, keys = listOf(
        if (busy) FKey("멈추기", Icons.Outlined.Stop, danger = true) { SensorHunt.stop() } else FKey("찾기 시작", Icons.Outlined.Search, enabled = txOk && hunt.job == null, main = true) { SensorHunt.find(tx, mode) },
        FKey("뜻 추정", Icons.Outlined.Lightbulb, enabled = hunt.job == null && hits.isNotEmpty()) { SensorHunt.guess() })) {
        Block {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(tx, { SigState.tx = it.uppercase().trim().take(8) }, label = { Text("제어기 주소") }, singleLine = true, keyboardOptions = CODE_KEYS, enabled = !busy, isError = !txOk, modifier = Modifier.widthIn(max = col(140)))
                (vehicle?.ecus.orEmpty().ifEmpty { listOf("7E0", "7E1", "7D1", "7A0") }).take(12).forEach { a -> PickChip(selected = tx == a, enabled = !busy, onClick = { SigState.tx = a }, label = { Text(a) }) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { DidScan.Mode.values().forEach { m -> val n = remember(m, conn.brand) { DidScan.plan(conn.brand, m).size }
                PickChip(selected = mode == m, enabled = !busy, onClick = { mode = m }, label = { Text("${m.label} · 약 ${maxOf(1, n / 600)}분") }) } }
        }
        StatusLine(hunt.step.takeIf { busy }, hunt.error.takeIf { mine }, hunt.message.takeIf { mine }, if (busy) hunt.frac else null)
        TableHead { HeadCell("요청", Modifier.width(col(96))); HeadCell("응답 · 뜻", Modifier.weight(1f)); HeadCell("", Modifier.width(col(76))) }
        LazyColumn(Modifier.weight(1f)) {
            if (hits.isEmpty()) item { if (busy) EmptyBody("찾는 대로 여기에 나와요", "다른 화면에 가 있어도 계속 찾아요. 멈춰도 그때까지 찾은 건 남아요") else  EmptyBody("아직 찾은 항목이 없어요", "세워 둔 차에서 키 ON(뜻 추정은 공회전)으로 하세요. 읽기 요청만 보내고 아무것도 쓰지 않아요. 엔진은 보통 7E0, 변속기는 7E1 이에요") }
            itemsIndexed(hits, key = { _, h -> h.request }) { i, h -> val gs = guesses[h.request].orEmpty()
                TableRow(i) {
                    Text("${h.request.take(2)} ${h.request.drop(2)}", Modifier.width(col(96)), fontWeight = FontWeight.Medium)
                    Column(Modifier.weight(1f)) { Text(h.body.toHex(" ").take(160), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall); gs.forEach { g -> Text("${g.label} · ${('A' + g.byteIndex)}번째 바이트 · ${g.formula} ${g.unit}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) } }
                    val saved = pids.any { it.header == tx && it.request == h.request }
                    TextButton(enabled = !saved, modifier = Modifier.width(col(76)), onClick = { val g = gs.firstOrNull()
                        AppGraph.saveCustomPids(pids + CustomPid("f${System.currentTimeMillis()}", (g?.let { it.refName + " (추정)" } ?: "찾은 항목") + " $tx ${h.request}", g?.unit ?: "", tx, h.request, g?.formula ?: "A")); SensorHunt.note("'내 항목'에 넣었어요. 이름과 계산식은 거기서 고쳐요") }) { Text(if (saved) "넣음" else "넣기") }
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
    ToolPage(keys = listOf(
        FKey("전부 읽기", Icons.Outlined.Refresh, enabled = list.isNotEmpty() && busy == null, main = true) { read(list) },
        FKey("새로 만들기", Icons.Outlined.Add) { editing = CustomPid("p${System.currentTimeMillis()}", "", "", "7E0", "22", "A") })) {
        StatusLine(busy, err)
        TableHead { HeadCell("이름", Modifier.weight(1f)); HeadCell("값", Modifier.weight(1f)) }
        if (list.isEmpty()) EmptyBody("직접 만든 항목이 없어요", "제조사 데이터를 요청과 계산식으로 정의해서 읽어요. 예: 요청 2101 · 계산식 (A*256+B)/10. 읽기 요청만 돼요")
        list.forEachIndexed { i, p -> KvRow(i, p.name.ifBlank { p.request }, values[p.id] ?: "–", note = "${p.header.ifBlank { "기능 주소" }} · ${p.request} · ${p.formula}") { editing = p } }
    }
    editing?.let { e0 ->
        var e by remember(e0.id) { mutableStateOf(e0) }; val problem = e.check()
        AlertDialog(onDismissRequest = { editing = null }, properties = STAY, title = { Text("항목 정의") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(e.name, { e = e.copy(name = it) }, label = { Text("이름") }, placeholder = { Text("변속기 오일 온도") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Line {
                    OutlinedTextField(e.header, { e = e.copy(header = it.uppercase().trim()) }, label = { Text("제어기 주소") }, singleLine = true, keyboardOptions = CODE_KEYS, modifier = Modifier.weight(1f))
                    OutlinedTextField(e.request, { e = e.copy(request = it.uppercase().replace(" ", "")) }, label = { Text("요청") }, placeholder = { Text("2101") }, singleLine = true, keyboardOptions = CODE_KEYS, modifier = Modifier.weight(1f))
                }
                Line {
                    OutlinedTextField(e.formula, { e = e.copy(formula = it) }, label = { Text("계산식") }, placeholder = { Text("(A*256+B)/10") }, singleLine = true, keyboardOptions = CODE_KEYS, modifier = Modifier.weight(2f))
                    OutlinedTextField(e.unit, { e = e.copy(unit = it) }, label = { Text("단위") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Text("응답의 첫 데이터 바이트가 A, 다음이 B 예요. {A:7} 은 A 의 7번 비트예요.", style = MaterialTheme.typography.bodySmall)
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                values[e.id]?.let { Text("읽은 값: $it", style = MaterialTheme.typography.titleMedium) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedButton(enabled = problem == null, onClick = { read(listOf(e)) }) { Text("한 번 읽어 보기") }; TextButton(onClick = { AppGraph.saveCustomPids(list.filter { it.id != e.id }); editing = null }) { Text("삭제") } }
            }
        }, confirmButton = { Button(enabled = problem == null, onClick = { AppGraph.saveCustomPids(list.filter { it.id != e.id } + e); editing = null }) { Text("저장") } }, dismissButton = { TextButton(onClick = { editing = null }) { Text("취소") } })
    }
}
