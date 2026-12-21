package dev.semanti.scan.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.uds.UdsService
import dev.semanti.scan.core.vehicle.SignalSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

// ─────────────────────────── 주행 대시보드 · HUD ───────────────────────────
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen() {
    val keys = remember { mutableStateListOf("speed", "rpm", "coolant", "ecu_voltage") }
    val values = remember { mutableStateMapOf<String, Double>() }
    var mirror by remember { mutableStateOf(false) }
    var hotC by remember { mutableStateOf("110") }
    var lowV by remember { mutableStateOf("12.0") }
    var highRpm by remember { mutableStateOf("6000") }
    var err by remember { mutableStateOf<String?>(null) }
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    LaunchedEffect(keys.toList()) {
        val defs = keys.mapNotNull { Pids.find(it) }
        while (isActive) {
            val e = AppGraph.elm
            if (e == null) { err = "어댑터가 연결되지 않았어요"; delay(1000); continue }
            withContext(Dispatchers.IO) { runCatching { ObdService(e).readPids(defs) } }
                .onSuccess { vs -> err = null; vs.filter { v -> v.ecu == "7E8" || vs.none { it.ecu == "7E8" } }.forEach { values[it.def.key] = it.value } }
                .onFailure { err = it.message }
            delay(100)
        }
    }
    val alerts = buildList {
        values["coolant"]?.let { v -> hotC.toDoubleOrNull()?.let { if (v >= it) add("냉각수 ${v.toInt()}°C — 과열 주의") } }
        values["ecu_voltage"]?.let { v -> lowV.toDoubleOrNull()?.let { if (v in 1.0..it) add("전압 %.1fV — 충전 계통 확인".format(v)) } }
        values["rpm"]?.let { v -> highRpm.toDoubleOrNull()?.let { if (v >= it) add("회전수 ${v.toInt()}rpm") } }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("speed", "rpm", "coolant", "ecu_voltage", "load", "iat", "throttle", "fuel_level", "maf").forEach { k ->
                Pids.find(k)?.let { d -> FilterChip(selected = k in keys, onClick = { if (k in keys) keys.remove(k) else if (keys.size < 6) keys.add(k) }, label = { Text(d.name) }) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) { Text("HUD 반전"); Switch(mirror, { mirror = it }, Modifier.padding(start = 8.dp)) }
        }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        alerts.forEach { a -> Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) { Text(a, Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onErrorContainer) } }
        Box(Modifier.weight(1f).graphicsLayer { scaleX = if (mirror) -1f else 1f }) {
            LazyVerticalGrid(GridCells.Adaptive(280.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(keys.toList(), key = { it }) { k ->
                    val d = Pids.find(k) ?: return@items
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                        Column(Modifier.fillMaxWidth().padding(20.dp)) {
                            Text(d.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(values[k]?.let { if (k == "ecu_voltage") "%.1f".format(it) else "%.0f".format(it) } ?: "–", fontSize = 72.sp, fontWeight = FontWeight.SemiBold)
                                Text(" " + d.unit, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 14.dp))
                            }
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(hotC, { hotC = it }, label = { Text("과열 경고 °C") }, singleLine = true, modifier = Modifier.widthIn(max = 160.dp))
            OutlinedTextField(lowV, { lowV = it }, label = { Text("저전압 경고 V") }, singleLine = true, modifier = Modifier.widthIn(max = 160.dp))
            OutlinedTextField(highRpm, { highRpm = it }, label = { Text("회전수 경고") }, singleLine = true, modifier = Modifier.widthIn(max = 160.dp))
        }
    }
}

// ─────────────────────────── 차종 데이터 (OBDb) ───────────────────────────
@Composable
fun SignalsScreen() {
    val ss by AppGraph.signalSet.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var repo by remember { mutableStateOf(AppGraph.settings.obdbRepo) }
    var q by remember { mutableStateOf("") }
    var group by remember { mutableStateOf<String?>(null) }
    var probe by remember { mutableStateOf<String?>(null) }
    val probeStop = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var onlyAlive by remember { mutableStateOf(AppGraph.signalAlive.value != null) }
    val picked = remember { mutableStateListOf<String>() }
    val readings = remember { mutableStateMapOf<String, SignalSet.Reading>() }
    var live by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(live, picked.toList()) {
        if (!live) return@LaunchedEffect
        while (isActive) {
            val set = AppGraph.signalSet.value; val e = AppGraph.elm
            if (set == null || e == null) { msg = "차종 정의와 어댑터 연결이 필요해요"; live = false; break }
            val wanted = set.find("").filter { (c, s) -> "${c.key}/${s.id}" in picked }
            withContext(Dispatchers.IO) { runCatching { set.read(UdsService(e), wanted) } }
                .onSuccess { rs -> rs.forEach { readings[it.signal.id] = it } }.onFailure { msg = it.message }
            delay(300)
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("제조사 확장 센서예요: 변속기 오일 온도, 실린더별 실화·노크 지각, 배터리 센서, EV 배터리 셀 전압, 타이어 압력 같은 항목이에요. 차종을 고르면 그 차 정의를 자동으로 받아요. " +
            "데이터: OBDb(github.com/OBDb, CC BY-SA 4.0) · 이름은 영문 원문을 자동 번역한 거예요.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val status by AppGraph.signalStatus.collectAsStateWithLifecycle()
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        LaunchedEffect(ss?.name) { ss?.name?.let { repo = it } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(repo, { repo = it }, label = { Text("차종 정의 이름 (자동 · 직접 바꾸려면 예: Kia-EV6)") }, singleLine = true, modifier = Modifier.weight(1f))
            Button(onClick = { scope.launch { msg = withContext(Dispatchers.IO) { runCatching { AppGraph.downloadSignalSet(repo); "받았어요" }.getOrElse { "실패: ${it.message}" } } } }) { Text("받기") }
        }
        msg?.let { Text(it) }
        val set = ss ?: run {
            Text("아직 받은 차종 정의가 없어요.")
            OutlinedButton(onClick = { Ui.tool.value = "didscan" }) { Text("항목 찾기로 직접 찾아보기") }
            return@Column
        }
        // 응답 확인: 이 차에서 실제로 답하는 요청만 남겨요(국내 사양·형제 차종 정의에서 안 되는 항목 걸러 내기)
        val alive by AppGraph.signalAlive.collectAsStateWithLifecycle()
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (probe == null) OutlinedButton(onClick = {
                live = false; probeStop.set(false); probe = "준비 중…"
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runCatching {
                        val e = AppGraph.elm ?: error("어댑터가 연결되지 않았어요")
                        dev.semanti.scan.core.vehicle.SignalProbe.run(UdsService(e), set, { d, t, a -> probe = "확인 중 $d/$t · 응답 ${a}개" }, { probeStop.get() })
                    } }
                    probe = null
                    r.onSuccess { res ->
                        if (res.stopped) msg = "응답 확인을 멈췄어요(저장하지 않았어요)."
                        else if (res.alive.isEmpty()) msg = "답한 항목이 하나도 없어요. 시동 키 ON 인지 확인해 주세요(저장하지 않았어요)."
                        else { AppGraph.saveSignalAlive(res.alive); onlyAlive = true
                            msg = "요청 ${res.checked}개 중 ${res.alive.size}개가 답했어요." + if (res.silentEcus.isNotEmpty()) " 답 없는 제어기: ${res.silentEcus.joinToString()}" else "" }
                    }.onFailure { msg = "응답 확인 실패: ${it.message}" }
                }
            }) { Text(if (alive == null) "응답 확인 (1~3분)" else "응답 다시 확인") }
            else { Text(probe ?: ""); TextButton(onClick = { probeStop.set(true) }) { Text("멈추기") } }
            if (alive != null && probe == null) {
                FilterChip(selected = onlyAlive, onClick = { onlyAlive = !onlyAlive }, label = { Text("이 차에서 답하는 것만 (${set.commands.filter { it.key in alive!! }.sumOf { it.signals.size }}개)") })
                TextButton(onClick = { AppGraph.saveSignalAlive(null); onlyAlive = false }) { Text("확인 결과 지우기") }
            }
            TextButton(onClick = { Ui.tool.value = "didscan" }) { Text("항목 찾기") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(q, { q = it }, label = { Text("신호 찾기 (${set.signalCount}개)") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            dev.semanti.scan.core.vehicle.ObdbMap.GROUPS.forEach { (label, _) -> FilterChip(selected = group == label, onClick = { group = if (group == label) null else label }, label = { Text(label) }) }
        }
        val shown = remember(set, q, group, onlyAlive, alive) {
            val keys = dev.semanti.scan.core.vehicle.ObdbMap.GROUPS.firstOrNull { it.first == group }?.second
            val qq = q.trim().lowercase()
            set.find("").map { it to dev.semanti.scan.core.obd.DtcKo.translate(it.second.name) }.filter { (cs, ko) ->
                val hay = (cs.second.name + " " + cs.second.path + " " + cs.second.id).lowercase()
                (!onlyAlive || alive == null || cs.first.key in alive!!) && (keys == null || keys.any { hay.contains(it) }) && (qq.isEmpty() || hay.contains(qq) || ko.lowercase().contains(qq))
            }.take(300)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("고른 신호 ${picked.size}개", Modifier.weight(1f))
            Text("실시간 읽기"); Switch(live, { live = it && picked.isNotEmpty() })
        }
        LazyColumn(Modifier.weight(1f)) {
            items(shown, key = { (cs, _) -> "${cs.first.key}/${cs.second.id}" }) { (cs, ko) ->
                val (c, s) = cs
                val id = "${c.key}/${s.id}"
                ListItem(
                    leadingContent = { Checkbox(id in picked, { on -> if (on && picked.size < 24) picked += id else picked -= id }) },
                    headlineContent = { Text(ko) },
                    supportingContent = { Text("${s.name} · ${c.hdr} ${c.request}", style = MaterialTheme.typography.bodySmall) },
                    trailingContent = { readings[s.id]?.let { r -> Text((r.text ?: r.value?.let { "%.2f".format(it) } ?: "–") + " " + SignalSet.unitLabel(s.fmt.unit), style = MaterialTheme.typography.titleMedium) } },
                )
            }
        }
    }
}

// ─────────────────────────── CAN 모니터 ───────────────────────────
@Composable
fun CanMonitorScreen() {
    val scope = rememberCoroutineScope()
    var secs by remember { mutableStateOf("3") }
    var filter by remember { mutableStateOf("") }
    var res by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var onlyChanging by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("버스에 흐르는 프레임을 잠깐 엿봐요(읽기만, 아무것도 보내지 않아요). 많은 차가 OBD 단자에서 게이트웨이로 막혀 있어 안 보일 수 있고, 싼 어댑터는 버퍼가 금방 차요.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(secs, { secs = it }, label = { Text("초") }, singleLine = true, modifier = Modifier.widthIn(max = 100.dp))
            OutlinedTextField(filter, { filter = it.uppercase() }, label = { Text("ID 필터 (예: 316, 비우면 전부)") }, singleLine = true, modifier = Modifier.weight(1f))
            Button(enabled = !busy, onClick = {
                busy = true; err = null
                scope.launch {
                    withContext(Dispatchers.IO) { runCatching { (AppGraph.elm ?: error("어댑터가 연결되지 않았어요")).monitor((secs.toDoubleOrNull() ?: 3.0).coerceIn(0.5, 20.0), filter.ifBlank { null }) } }
                        .onSuccess { res = it }.onFailure { err = it.message }
                    busy = false
                }
            }) { Text(if (busy) "듣는 중…" else "엿보기") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(onlyChanging, { onlyChanging = it }); Text("값이 바뀌는 ID만") }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        res?.let { r ->
            Text("프레임 ${r["frames"]}개" + if (r["bufferFull"] == true) " · 버퍼 가득 참(일부만 보여요)" else "")
            val ids = r["ids"].arr().map { it.obj() }.filter { !onlyChanging || it["changing"] == true }
            LazyColumn(Modifier.weight(1f)) {
                items(ids, key = { it.str("id") ?: "" }) { m ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(m.str("id") ?: "", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(min = 72.dp))
                        Text("${m["hz"]}Hz", modifier = Modifier.widthIn(min = 64.dp))
                        Text(m.str("last")?.chunked(2)?.joinToString(" ") ?: "", fontFamily = FontFamily.Monospace,
                            color = if (m["changing"] == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

// ─────────────────────────── 정비지침서 검색 ───────────────────────────
@Composable
fun ManualScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var docs by remember { mutableStateOf(AppGraph.manual.docs) }
    var q by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<dev.semanti.scan.core.manual.ManualIndex.Hit>>(emptyList()) }
    var busy by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            for (u in uris) {
                val name = displayName(ctx, u)
                busy = "$name 읽는 중…"
                val r = withContext(Dispatchers.IO) { runCatching { AppGraph.manual.addDocument(name, extractPages(ctx, u, name)) } }
                if (r.isFailure) busy = "$name 실패: ${r.exceptionOrNull()?.message}"
            }
            docs = AppGraph.manual.docs; if (busy?.contains("실패") != true) busy = null
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("내가 가진 정비지침서·자료(PDF, 텍스트)를 넣으면 이 기기 안에서만 색인하고 검색해요. 어디에도 올라가지 않아요. AI도 search_manual 도구로 같이 찾아봐요. 스캔한 그림 PDF는 글자가 없어서 검색이 안 돼요.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { picker.launch(arrayOf("application/pdf", "text/*")) }) { Text("자료 넣기") }
            Text("${docs.size}개 문서 · ${AppGraph.manual.size}쪽", Modifier.weight(1f))
        }
        busy?.let { Text(it) }
        docs.forEach { d -> Row(verticalAlignment = Alignment.CenterVertically) { Text(d, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); TextButton(onClick = { AppGraph.manual.removeDocument(d); docs = AppGraph.manual.docs }) { Text("빼기") } } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(q, { q = it }, label = { Text("찾을 말 (예: P0300 점화코일 저항)") }, singleLine = true, modifier = Modifier.weight(1f))
            Button(enabled = q.isNotBlank(), onClick = { hits = AppGraph.manual.search(q, 20) }) { Text("찾기") }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(hits, key = { "${it.doc}#${it.page}" }) { h ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("${h.doc} · ${h.page}쪽", style = MaterialTheme.typography.titleSmall)
                        Text(h.snippet, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

private fun displayName(ctx: Context, u: Uri): String =
    ctx.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: u.lastPathSegment ?: "문서"

private fun extractPages(ctx: Context, u: Uri, name: String): List<String> {
    val input = ctx.contentResolver.openInputStream(u) ?: error("열 수 없어요")
    if (!name.lowercase().endsWith(".pdf")) return input.bufferedReader().use { it.readText() }.chunked(3000)
    return input.use { s ->
        PDDocument.load(s).use { doc ->
            val strip = PDFTextStripper()
            (1..doc.numberOfPages).map { p -> strip.startPage = p; strip.endPage = p; strip.getText(doc) }
        }
    }
}

// ─────────────────────────── 보조기기 (BLE 탐색기) ───────────────────────────
@SuppressLint("MissingPermission")
@Composable
fun AccessoryScreen() {
    val ctx = LocalContext.current
    val adapter = remember { (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter }
    val found = remember { mutableStateMapOf<String, Pair<String, Int>>() }
    var scanning by remember { mutableStateOf(false) }
    var gatt by remember { mutableStateOf<BluetoothGatt?>(null) }
    var status by remember { mutableStateOf("") }
    val chars = remember { mutableStateListOf<String>() }
    val log = remember { mutableStateListOf<String>() }
    val cb = remember {
        object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) { found[r.device.address] = ((r.device.name ?: r.scanRecord?.deviceName ?: "(이름 없음)") to r.rssi) }
        }
    }
    DisposableEffect(Unit) { onDispose { runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) }; runCatching { gatt?.close() } } }
    LaunchedEffect(scanning) { if (scanning) { delay(10_000); runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) }; scanning = false } }

    fun connect(addr: String) {
        gatt?.close(); chars.clear(); log.clear(); status = "$addr 연결 중…"
        val g = adapter.getRemoteDevice(addr).connectGatt(ctx, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, s: Int, n: Int) { if (n == BluetoothProfile.STATE_CONNECTED) { status = "연결됨, 서비스 찾는 중"; g.discoverServices() } else status = "끊김" }
            override fun onServicesDiscovered(g: BluetoothGatt, s: Int) {
                status = "서비스 ${g.services.size}개"
                g.services.forEach { sv -> sv.characteristics.forEach { c ->
                    val p = c.properties
                    chars += "${sv.uuid.toString().take(8)} / ${c.uuid}" + (if (p and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) " [알림]" else "") + (if (p and BluetoothGattCharacteristic.PROPERTY_READ != 0) " [읽기]" else "")
                    if (p and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) enableNotify(g, c)
                } }
            }
            @Deprecated("API 33 미만")
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) { @Suppress("DEPRECATION") onData(c.uuid.toString(), c.value ?: ByteArray(0)) }
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, v: ByteArray) { onData(c.uuid.toString(), v) }
            fun onData(u: String, v: ByteArray) { log.add(0, u.take(8) + "  " + v.joinToString(" ") { "%02X".format(it) }); if (log.size > 200) log.removeAt(log.lastIndex) }
        })
        gatt = g
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("블루투스 보조기기(배터리 테스터, 타이어 압력 센서, 온도계, 멀티미터 등)를 찾아 보내는 값을 그대로 보여줘요. 기기별 해석(드라이버)은 하나씩 추가할 예정이에요. 값 형식을 알면 이슈로 알려 주세요.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(enabled = !scanning && adapter?.isEnabled == true, onClick = { found.clear(); scanning = true; adapter.bluetoothLeScanner?.startScan(cb) }) { Text(if (scanning) "찾는 중…" else "주변 기기 찾기 (10초)") }
            if (gatt != null) OutlinedButton(onClick = { gatt?.close(); gatt = null; status = "" }) { Text("끊기") }
            Text(status)
        }
        if (adapter?.isEnabled != true) Text("블루투스가 꺼져 있어요", color = MaterialTheme.colorScheme.error)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LazyColumn(Modifier.weight(1f)) {
                items(found.entries.sortedByDescending { it.value.second }, key = { it.key }) { (addr, v) ->
                    ListItem(modifier = Modifier.clickable { runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) }; scanning = false; connect(addr) },
                        headlineContent = { Text(v.first) }, supportingContent = { Text("$addr · ${v.second}dBm") })
                }
            }
            if (gatt != null) LazyColumn(Modifier.weight(1f)) {
                items(chars) { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                items(log) { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
            }
        }
    }
}

private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

@SuppressLint("MissingPermission")
private fun enableNotify(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
    g.setCharacteristicNotification(c, true)
    val d = c.getDescriptor(CCCD) ?: return
    if (android.os.Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
    else { @Suppress("DEPRECATION") run { d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(d) } }
}
