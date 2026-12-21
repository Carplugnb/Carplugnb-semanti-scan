package dev.semanti.scan.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.PidDef
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.obd.SensorDiagnosis
import dev.semanti.scan.core.obd.Stats
import dev.semanti.scan.core.obd.Units
import dev.semanti.scan.core.obd.Wiggle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 항목 정보: 표준 PID 이거나 "c:<id>" 사용자 PID(다른 제어기 값 — 멀티 데이터) */
private data class Item(val key: String, val name: String, val unit: String, val system: String)

private fun itemOf(key: String): Item? {
    if (key.startsWith("c:")) return AppGraph.customPids.value.firstOrNull { it.key == key }?.let { Item(key, it.name, it.unit, it.header.ifBlank { "OBD" }) }
    return Pids.find(key)?.let { Item(key, it.name, it.unit, "엔진(OBD)") }
}

private fun loadGroups(): List<Pair<String, List<String>>> = runCatching {
    Json.parse(AppGraph.settings.liveGroups).arr().map { g -> g.obj().let { (it["name"] as String) to it["keys"].arr().map { k -> k.toString() } } }
}.getOrElse { emptyList() }
private fun saveGroups(g: List<Pair<String, List<String>>>) { AppGraph.settings.liveGroups = Json.stringify(g.map { mapOf("name" to it.first, "keys" to it.second) }) }

/**
 * 센서데이터(지스캔 식):
 *  보기 — 목록(텍스트) · 바 그래프 · 그래프 · 겹쳐 보기
 *  그룹 — 기본 그룹 + 사용자 그룹(저장·삭제·순서), 항목 검색
 *  누르면 맨 위에 고정, 고정출력(고정한 것만), 단위 변경, 초기화(최소·최대 다시)
 *  위글 테스트 — 항목별 최소·최대 기준, 벗어나면 소리·진동 알림, 벗어난 구간만 보기
 *  멈춘 뒤 A·B 커서로 시간 차이·값 차이, 마커, 녹화(앱 안 저장 + CSV 보내기), 저장데이터 다시 보기
 *  멀티 데이터 — '내가 만든 PID'(다른 제어기 값)도 같이
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveScreen(activity: MainActivity) {
    val multi by Ui.liveMulti.collectAsStateWithLifecycle()
    val customs by AppGraph.customPids.collectAsStateWithLifecycle()
    var supported by remember { mutableStateOf<List<PidDef>>(Pids.ALL) }
    // 엔진 종류(가솔린·디젤·LPG·하이브리드·전기): 기본 항목·기준값·진단 규칙이 이걸 따라요
    var engine by remember { mutableStateOf(dev.semanti.scan.core.obd.EngineGuess.UNKNOWN) }
    var selected by remember { mutableStateOf(Pids.PRESETS.getValue("공회전 점검")) }
    var group by remember { mutableStateOf<String?>("공회전 점검") }
    var userGroups by remember { mutableStateOf(loadGroups()) }
    val data = remember { mutableStateMapOf<String, List<Pair<Long, Double>>>() }
    var view by remember { mutableStateOf(0) }              // 0 목록, 1 바, 2 그래프, 3 겹쳐 보기
    val pinned = remember { mutableStateListOf<String>() }
    var fixedOnly by remember { mutableStateOf(false) }
    val units = remember { mutableStateMapOf<String, String>() }
    var resetAt by remember { mutableStateOf(0L) }
    var paused by remember { mutableStateOf(false) }
    var frozenEnd by remember { mutableStateOf(0L) }
    var windowS by remember { mutableStateOf(60) }
    var cursor by remember { mutableStateOf<Long?>(null) }
    var cursorB by remember { mutableStateOf<Long?>(null) }
    var abMode by remember { mutableStateOf(false) }
    val markers = remember { mutableStateListOf<Long>() }
    var recording by remember { mutableStateOf(false) }
    var recStart by remember { mutableStateOf(0L) }
    // 녹화는 화면 버퍼(최근 몇 분)와 따로 모아요 — 길게 녹화해도 앞부분이 안 잘리게
    val recBuf = remember { StringBuilder() }
    var recKeys by remember { mutableStateOf<List<String>>(emptyList()) }
    var recRows by remember { mutableStateOf(0) }
    var markPending by remember { mutableStateOf(false) }
    val tone = remember { runCatching { android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 90) }.getOrNull() }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { tone?.release() } }
    var rate by remember { mutableStateOf(0.0) }
    var err by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var picker by remember { mutableStateOf(false) }
    var saveGroup by remember { mutableStateOf(false) }
    var manageGroups by remember { mutableStateOf(false) }
    var wiggleDlg by remember { mutableStateOf(false) }
    var wiggle by remember { mutableStateOf(false) }
    var holeOnly by remember { mutableStateOf(false) }
    val limits = remember { mutableStateMapOf<String, Wiggle.Limit>() }
    var lastAlert by remember { mutableStateOf(0L) }
    var recDlg by remember { mutableStateOf(false) }
    var diag by remember { mutableStateOf<List<SensorDiagnosis.Finding>?>(null) }
    var diagRunning by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    val scope = rememberCoroutineScope()
    val recDir = remember { File(activity.filesDir, "recordings").apply { mkdirs() } }
    val items = selected.mapNotNull { itemOf(it) }
    LaunchedEffect(err) { err?.let { dev.semanti.scan.FieldLog.event("오류", "센서데이터: $it") } }
    LaunchedEffect(selected) { dev.semanti.scan.FieldLog.event("센서데이터", selected.joinToString(",")) }
    val shotOpt by Ui.shotOpt.collectAsStateWithLifecycle()
    LaunchedEffect(shotOpt) { view = when (shotOpt) { "bar" -> 1; "graph" -> 2; "overlay" -> 3; else -> 0 }; if (shotOpt == "pin") { pinned.clear(); pinned.add("ltft1") } }

    fun loadCsv(lines: List<String>, label: String) {
        runCatching {
            val head = lines.first().split(',')
            val cols = head.drop(1).map { it.substringBefore('(') }
            val base = System.currentTimeMillis() - 3_600_000
            val loaded = HashMap<String, MutableList<Pair<Long, Double>>>()
            var end = base; markers.clear()
            lines.drop(1).forEach { l ->
                val f = l.split(','); val t = base + (f[0].toLongOrNull() ?: return@forEach); end = maxOf(end, t)
                cols.forEachIndexed { i, k -> if (k == "marker") { if (f.getOrNull(i + 1) == "M") markers += t } else f.getOrNull(i + 1)?.toDoubleOrNull()?.let { v -> loaded.getOrPut(k) { mutableListOf() } += t to v } }
            }
            val keys = loaded.keys.filter { itemOf(it) != null }
            require(keys.isNotEmpty()) { "알아볼 수 있는 항목이 없어요" }
            paused = true; data.clear(); keys.forEach { data[it] = loaded.getValue(it) }
            selected = keys; group = null; frozenEnd = end; cursor = null; cursorB = null; resetAt = 0
            val span = end - (loaded.values.minOfOrNull { it.first().first } ?: end)
            windowS = listOf(30, 60, 300).firstOrNull { it * 1000L >= span } ?: 300
            toast = "저장데이터 '$label' 를 열었어요(멈춤). A·B 커서로 비교할 수 있어요. ▶ 를 누르면 다시 실시간이에요."
        }.onFailure { err = "불러오기 실패: ${it.message}" }
    }
    val loader = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { loadCsv(activity.contentResolver.openInputStream(uri)!!.bufferedReader().readLines().filter { it.isNotBlank() }, uri.lastPathSegment ?: "파일") }
    }

    // 지원 항목 알아내기(연결돼 있으면 한 번)
    LaunchedEffect(AppGraph.elm) {
        val e = AppGraph.elm ?: return@LaunchedEffect
        val sup = withContext(Dispatchers.IO) { runCatching { ObdService(e).supportedPids(1).values.flatten().toSet() }.getOrElse { emptySet() } }
        if (sup.isNotEmpty()) supported = Pids.ALL.filter { it.pid in sup }
        engine = withContext(Dispatchers.IO) { runCatching { ObdService(e).engineGuess() }.getOrDefault(dev.semanti.scan.core.obd.EngineGuess.UNKNOWN) }
        // 기본 묶음을 보고 있으면 이 차에 있는 항목으로 바꿔요(디젤에 연료 보정처럼 없는 항목이 빈 줄로 남지 않게)
        group?.takeIf { it in Pids.PRESETS }?.let { g -> selected = Pids.preset(g, engine.kind, sup) }
    }
    // 멀티 데이터로 열면 사용자 PID 를 같이 넣어요
    LaunchedEffect(multi) { if (multi && customs.isNotEmpty()) { selected = (selected + customs.take(8).map { it.key }).distinct(); group = null } }
    // 읽기 루프
    LaunchedEffect(selected, paused, diagRunning) {
        if (paused || diagRunning) return@LaunchedEffect
        val defs = selected.mapNotNull { k -> if (k.startsWith("c:")) null else Pids.find(k) }
        val cps = selected.mapNotNull { k -> if (k.startsWith("c:")) AppGraph.customPids.value.firstOrNull { it.key == k } else null }
        // 화면은 1초에 약 12번만 새로 그려요 — 값은 읽는 대로 모아 두었다가 한 번에 넘겨요(태블릿 실측 끊김 줄이기)
        val pend = HashMap<String, MutableList<Pair<Long, Double>>>()
        var lastPub = 0L; var rowsPending = 0
        var silentRounds = 0
        while (isActive) {
            val e = AppGraph.elm
            if (e == null) { err = "어댑터가 연결되지 않았어요"; delay(1000); continue }
            val t0 = System.currentTimeMillis()
            val vals = withContext(Dispatchers.IO) {
                val m = HashMap<String, Double>()
                if (defs.isNotEmpty()) runCatching { ObdService(e).readPids(defs) }.onSuccess { list -> val main = list.filter { v -> v.ecu == "7E8" || list.none { it.ecu == "7E8" } }; main.forEach { m[it.def.key] = it.value } }.onFailure { err = it.message }
                cps.forEach { c -> runCatching { c.read(e) }.onSuccess { m[c.key] = it } }
                m
            }
            // 읽는 동안 멈춤·저장데이터 열기가 눌렸으면 이번 값은 버려요(불러온 기록을 실시간 값이 덮어쓰지 않게)
            if (paused || !isActive) break
            if (vals.isNotEmpty()) { err = null; silentRounds = 0 }
            // 연결은 돼 있는데 값이 하나도 안 오면 빈 화면으로 두지 않고 알려요
            else if ((defs.isNotEmpty() || cps.isNotEmpty()) && ++silentRounds == 3) err = "차가 값을 보내지 않아요 — 시동(IG ON)을 확인하고, 그대로면 설정에서 어댑터를 다시 연결해 주세요"
            val t = System.currentTimeMillis()
            val tm = (t0 + t) / 2   // 측정 시각 = 보낸 때와 받은 때의 가운데(블루투스 지연의 절반을 보정)
            // 화면 버퍼: 최근 5분 30초(가장 긴 보기 5분 + 여유)만 남겨요
            vals.forEach { (k, v) -> pend.getOrPut(k) { ArrayList() }.add(tm to v) }
            if (recording && vals.isNotEmpty()) {
                recBuf.append(tm - recStart); recKeys.forEach { k -> recBuf.append(','); vals[k]?.let { recBuf.append("%.3f".format(java.util.Locale.US, it)) } }
                recBuf.append(','); if (markPending) { recBuf.append('M'); markPending = false }; recBuf.append('\n'); rowsPending++
            }
            // 위글 테스트 알림
            if (wiggle && System.currentTimeMillis() - lastAlert > 1500 && vals.any { (k, v) -> limits[k]?.outside(v) == true }) {
                lastAlert = System.currentTimeMillis()
                runCatching { tone?.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 300) }
                runCatching { (activity.getSystemService(android.os.Vibrator::class.java))?.vibrate(android.os.VibrationEffect.createOneShot(200, 200)) }
            }
            if (t - lastPub >= 80) {
                pend.forEach { (k, l) -> data[k] = ((data[k] ?: emptyList()) + l).let { x -> if (x.first().first < tm - 330_000) x.dropWhile { it.first < tm - 330_000 } else x } }
                pend.clear(); if (rowsPending > 0) { recRows += rowsPending; rowsPending = 0 }
                now = t; rate = 1000.0 / (t - t0).coerceAtLeast(1); lastPub = t
            }
            delay(30)
        }
    }

    val endT = if (paused) frozenEnd else now
    val firstT = items.mapNotNull { data[it.key]?.firstOrNull()?.first }.minOrNull()
    val windowMs = if (firstT == null) windowS * 1000L else (endT - firstT).coerceIn(5_000L, windowS * 1000L)
    // 보이는 순서: 고정한 항목이 맨 위, 고정출력이면 고정한 것만
    val ordered = (items.filter { it.key in pinned } + items.filter { it.key !in pinned }).filter { !fixedOnly || pinned.isEmpty() || it.key in pinned }
    val series = ordered.mapIndexed { i, it ->
        val to = units[it.key] ?: it.unit
        ChartSeries(it.key, it.name, to, SeriesColors[items.indexOf(it).coerceAtLeast(0) % SeriesColors.size],
            // 단위를 안 바꿨으면 원래 목록을 그대로 써요(매 화면 복사하지 않게)
            data[it.key].orEmpty().let { l -> if (resetAt > 0) l.subList((idxAtOrBefore(l, resetAt - 1) + 1).coerceAtMost(l.size), l.size) else l }
                .let { l -> if (to == it.unit) l else l.map { p -> p.first to Units.convert(p.second, it.unit, to) } })
    }
    val tNow = cursor ?: endT

    fun startRecording() {
        recBuf.setLength(0); recRows = 0; markPending = false; markers.clear()
        recKeys = selected.toList(); recStart = System.currentTimeMillis(); recording = true
        recBuf.append("time_ms,").append(recKeys.joinToString(",") { k -> "$k(${itemOf(k)?.unit ?: ""})" }).append(",marker\n")
    }
    fun stopRecording(share: Boolean = true) {
        recording = false
        val name = (AppGraph.currentVehicle.value?.plate?.ifBlank { null } ?: AppGraph.conn.value.brand.label) + "_" + java.text.SimpleDateFormat("MMdd_HHmmss", java.util.Locale.KOREA).format(java.util.Date())
        val f = File(recDir, "$name.csv").apply { writeText(recBuf.toString()) }
        dev.semanti.scan.FieldLog.event("녹화 저장", "$name · ${recRows}줄" + if (share) "" else " (화면을 떠나서 자동 저장)")
        toast = "저장데이터 '$name' 저장(${recRows}줄) · 더보기 › 저장데이터 분석에서 다시 볼 수 있어요"
        if (!share) return
        // 공유는 내보내기 폴더(cache/exports)의 복사본으로 — 앱 안 녹화 폴더는 밖에 열지 않아요. 공유가 실패해도 녹화는 이미 저장됐어요
        runCatching {
            val out = File(File(activity.cacheDir, "exports").apply { mkdirs() }, f.name).also { f.copyTo(it, overwrite = true) }
            val uri = FileProvider.getUriForFile(activity, activity.packageName + ".files", out)
            activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "녹화 CSV 보내기"))
        }.onFailure { toast = "저장은 됐지만 보내기 창을 못 열었어요: ${it.message}"; dev.semanti.scan.FieldLog.event("오류", "녹화 보내기: ${it.message}") }
    }
    // 녹화 중에 다른 탭으로 가도 녹화가 사라지지 않게, 화면을 떠날 때 지금까지를 저장해요
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { if (recording) stopRecording(share = false) } }
    fun runDiag() {
        diagRunning = true; diag = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val e = AppGraph.elm ?: error("어댑터가 연결되지 않았어요")
                    val guess = runCatching { ObdService(e).engineGuess() }.getOrDefault(engine)
                    val keys = SensorDiagnosis.keysFor(guess.kind).mapNotNull { Pids.find(it) }.filter { d -> supported.any { it.pid == d.pid } }
                    val s = HashMap<String, MutableList<Double>>(); val t0 = System.currentTimeMillis()
                    while (System.currentTimeMillis() - t0 < 10_000) ObdService(e).readPids(keys).filter { it.ecu == "7E8" || keys.size < 3 }.forEach { s.getOrPut(it.def.key) { mutableListOf() }.add(it.value) }
                    SensorDiagnosis.analyze(s, (System.currentTimeMillis() - t0) / 1000.0, AppGraph.settings.displacementL.toDoubleOrNull(), guess)
                }.getOrElse { listOf(SensorDiagnosis.Finding("진단", SensorDiagnosis.Level.BAD, it.message ?: "실패", "")) }
            }
            diag = res; diagRunning = false
        }
    }
    val onCursor: (Long?) -> Unit = { t ->
        if (!paused) { paused = true; frozenEnd = now }
        if (abMode && cursor != null) cursorB = t else cursor = t
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val narrow = maxWidth < 600.dp
    Column(Modifier.fillMaxSize().padding(horizontal = if (narrow) 16.dp else 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var menu by remember { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (multi) "멀티 데이터" else "센서데이터", style = if (narrow) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall, maxLines = 1)
                Text("%.1f회/초 · %d개 항목%s%s%s".format(rate, items.size, if (paused) " · 멈춤" else "", if (recording) " · 녹화 중 ${recRows}줄" else "", if (wiggle) " · 위글 테스트" else ""),
                    style = MaterialTheme.typography.bodySmall, color = if (recording || wiggle) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { paused = !paused; if (paused) frozenEnd = now else { cursor = null; cursorB = null } }) { Icon(if (paused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause, if (paused) "다시 읽기" else "멈춤") }
            if (!narrow) IconButton(onClick = { markers += (cursor ?: now); if (recording) markPending = true; dev.semanti.scan.FieldLog.event("마커", "센서데이터") }) { Icon(Icons.Outlined.Flag, "마커") }
            IconButton(onClick = { if (!recording) startRecording() else stopRecording() }) {
                Icon(if (recording) Icons.Outlined.Stop else Icons.Outlined.FiberManualRecord, if (recording) "녹화 멈추고 저장" else "녹화",
                    tint = if (recording) MaterialTheme.colorScheme.error else androidx.compose.material3.LocalContentColor.current)
            }
            if (!narrow) IconButton(onClick = { Capture.shoot(activity, "sensor") { toast = it } }) { Icon(Icons.Outlined.PhotoCamera, "화면 캡처") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "더보기") }
                DropdownMenu(menu, { menu = false }) {
                    if (narrow) DropdownMenuItem(text = { Text("마커 찍기") }, onClick = { menu = false; markers += (cursor ?: now); if (recording) markPending = true; dev.semanti.scan.FieldLog.event("마커", "센서데이터") })
                    if (narrow) DropdownMenuItem(text = { Text("화면 캡처") }, onClick = { menu = false; Capture.shoot(activity, "sensor") { toast = it } })
                    if (narrow) DropdownMenuItem(text = { Text(if (diagRunning) "센서 진단 중…" else "센서 진단(10초)") }, enabled = !diagRunning, onClick = { menu = false; runDiag() })
                    DropdownMenuItem(text = { Text("항목 고르기 · 검색") }, onClick = { menu = false; picker = true })
                    DropdownMenuItem(text = { Text("지금 항목을 사용자 그룹으로 저장") }, onClick = { menu = false; saveGroup = true })
                    DropdownMenuItem(text = { Text("사용자 그룹 관리") }, onClick = { menu = false; manageGroups = true })
                    DropdownMenuItem(text = { Text(if (fixedOnly) "고정출력 해제(전체 보기)" else "고정출력(고정한 항목만)") }, onClick = { menu = false; fixedOnly = !fixedOnly })
                    DropdownMenuItem(text = { Text("초기화(최소·최대 다시)") }, onClick = { menu = false; resetAt = System.currentTimeMillis(); markers.clear(); cursor = null; cursorB = null })
                    DropdownMenuItem(text = { Text("위글 테스트 설정") }, onClick = { menu = false; wiggleDlg = true })
                    DropdownMenuItem(text = { Text(if (abMode) "A·B 커서 끄기" else "A·B 커서(두 지점 비교)") }, onClick = { menu = false; abMode = !abMode; cursorB = null })
                    DropdownMenuItem(text = { Text("저장데이터 분석(녹화 다시 보기)") }, onClick = { menu = false; recDlg = true })
                    DropdownMenuItem(text = { Text(if (multi) "엔진 데이터만 보기" else "멀티 데이터(다른 제어기 같이)") }, onClick = { menu = false; Ui.liveMulti.value = !multi })
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SingleChoiceSegmentedButtonRow(Modifier.weight(1f).widthIn(max = 520.dp)) {
                listOf("목록", "바", "그래프", "겹침").forEachIndexed { i, l -> SegmentedButton(selected = view == i, onClick = { view = i }, shape = SegmentedButtonDefaults.itemShape(i, 4), icon = {}) { Text(l, maxLines = 1, softWrap = false) } }
            }
            if (!narrow) FilledTonalButton(enabled = !diagRunning, onClick = { runDiag() }) { Text(if (diagRunning) "진단 중…" else "센서 진단", maxLines = 1) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Pids.PRESETS.keys.forEach { p -> FilterChip(selected = p == group, onClick = { group = p; selected = Pids.preset(p, engine.kind, supported.takeIf { it.size < Pids.ALL.size }?.map { it.pid }?.toSet()) }, label = { Text(p) }) }
            userGroups.forEach { (n, keys) -> FilterChip(selected = group == "u:$n", onClick = { group = "u:$n"; selected = keys }, label = { Text("★ $n") }) }
            if (group == null) FilterChip(selected = true, onClick = {}, label = { Text("직접 고른 항목") })
            Spacer(Modifier.width(8.dp))
            listOf(30, 60, 300).forEach { w -> FilterChip(selected = windowS == w, onClick = { windowS = w }, label = { Text(if (w < 60) "${w}초" else "${w / 60}분") }) }
        }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        toast?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        if (multi && customs.isEmpty()) Text("멀티 데이터: 엔진 말고 다른 제어기 값(변속기 오일 온도 등)은 도구 › '내가 만든 PID'로 정의하면 여기 같이 나와요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // A·B 커서 비교
        if (cursor != null && (abMode || cursorB != null)) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(10.dp)) {
                    val b = cursorB
                    Text(if (b == null) "그래프를 한 번 더 누르면 B 지점이에요" else "A→B  %.2f초".format((b - cursor!!) / 1000.0), fontWeight = FontWeight.SemiBold)
                    if (b != null) series.take(6).forEach { s ->
                        val va = valueAt(s.points, cursor!!); val vb = valueAt(s.points, b)
                        if (va != null && vb != null) Text("${s.name}: ${fmt(va)} → ${fmt(vb)} ${s.unit} (${if (vb >= va) "+" else ""}${fmt(vb - va)})", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        diag?.let { DiagnosisCard(it) { diag = null } }
        // 위글 테스트: 벗어난 구간만 보기
        if (wiggle && holeOnly) {
            val ev = series.flatMap { s -> limits[s.key]?.let { l -> Wiggle.events(data[s.key].orEmpty().filter { it.first >= resetAt }, l).map { s to it } }.orEmpty() }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text("기준을 벗어난 구간 ${ev.size}개", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onErrorContainer)
                    ev.takeLast(8).forEach { (s, e) -> Text("${s.name}: ${if (e.below) "최저" else "최고"} ${fmt(e.peak)} ${itemOf(s.key)?.unit ?: ""} · %.1f초 동안".format((e.end - e.start) / 1000.0), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.clickable { if (!paused) { paused = true; frozenEnd = now }; cursor = e.start }) }
                }
            }
        }

        val togglePin: (String) -> Unit = { k -> if (k in pinned) pinned.remove(k) else pinned.add(0, k) }
        val cycleUnit: (String) -> Unit = { k -> itemOf(k)?.let { it0 -> val opts = Units.options(it0.unit); val cur = units[k] ?: it0.unit; units[k] = opts[(opts.indexOf(cur) + 1) % opts.size] } }
        when (view) {
            0 -> LazyColumn(Modifier.fillMaxSize()) {
                items(series, key = { it.key }) { s -> ListRow(s, tNow, windowMs, s.key in pinned, limits[s.key].takeIf { wiggle }, valueAt(data[s.key].orEmpty(), tNow), itemOf(s.key)?.unit ?: s.unit, { togglePin(s.key) }, { cycleUnit(s.key) }); HorizontalDivider() }
                item { Text("항목을 누르면 맨 위에 고정돼요 · 단위를 누르면 바뀌어요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp)) }
            }
            1 -> LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(series, key = { it.key }) { s -> BarRow(s, tNow, windowMs, s.key in pinned) { togglePin(s.key) } }
            }
            2 -> LazyVerticalGrid(GridCells.Adaptive(320.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(series, key = { it.key }) { s ->
                    OutlinedCard {
                        Column(Modifier.padding(12.dp)) {
                            ValueHeader(s, tNow, windowMs)
                            val lim = limits[s.key]?.takeIf { wiggle }
                            MultiChart(listOf(s), endT, windowMs, Modifier.fillMaxWidth().height(110.dp), normalized = false, markers = markers, cursorT = cursor, onCursor = onCursor,
                                cursorB = cursorB, limits = lim?.let { l -> val u = itemOf(s.key)?.unit ?: s.unit; l.min?.let { Units.convert(it, u, s.unit) } to l.max?.let { Units.convert(it, u, s.unit) } })
                        }
                    }
                }
            }
            else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth > 700.dp
                val shown = series.take(6)
                val chart: @Composable (Modifier) -> Unit = { m ->
                    Card(m, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                        MultiChart(shown, endT, windowMs, Modifier.fillMaxSize().padding(12.dp), normalized = true, markers = markers, cursorT = cursor, onCursor = onCursor, cursorB = cursorB)
                    }
                }
                val legend: @Composable (Modifier) -> Unit = { m ->
                    LazyColumn(m, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(shown, key = { it.key }) { s -> ValueTile(s, tNow, windowMs, compact = true) }
                        if (series.size > 6) item { Text("겹쳐 보기는 앞의 6개까지만 그려요(고정한 항목이 먼저)", style = MaterialTheme.typography.bodySmall) }
                    }
                }
                if (wide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) { chart(Modifier.weight(1f).fillMaxSize()); legend(Modifier.width(260.dp)) }
                else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) { chart(Modifier.fillMaxWidth().height(260.dp)); legend(Modifier.weight(1f)) }
            }
        }
    }

    }
    if (picker) {
        val tmp = remember { mutableStateListOf<String>().apply { addAll(selected) } }
        var q by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { picker = false },
            title = { Text("항목 고르기 (${tmp.size}/20)") },
            text = {
                Column {
                    OutlinedTextField(q, { q = it }, placeholder = { Text("검색 (예: 온도, 산소, rpm)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyColumn(Modifier.heightIn(max = 440.dp)) {
                        val all = supported.map { Item(it.key, it.name, it.unit, "엔진(OBD)") } + customs.map { Item(it.key, it.name, it.unit, it.header.ifBlank { "OBD" }) }
                        items(all.filter { q.isBlank() || it.name.contains(q, true) || it.key.contains(q, true) || it.unit.contains(q, true) }, key = { it.key }) { d ->
                            Row(Modifier.fillMaxWidth().clickable { if (d.key in tmp) tmp.remove(d.key) else if (tmp.size < 20) tmp.add(d.key) }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = d.key in tmp, onCheckedChange = { c -> if (c && tmp.size < 20) tmp.add(d.key) else tmp.remove(d.key) })
                                Text("${d.name} (${d.unit})" + if (d.key.startsWith("c:")) " · ${d.system}" else "", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selected = tmp.toList(); group = null; picker = false }) { Text("적용") } },
            dismissButton = { TextButton(onClick = { picker = false }) { Text("취소") } })
    }
    if (saveGroup) {
        var n by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { saveGroup = false }, title = { Text("사용자 그룹 저장") },
            text = { OutlinedTextField(n, { n = it.take(16) }, label = { Text("그룹 이름 (예: 변속 충격)") }, singleLine = true) },
            confirmButton = { TextButton(enabled = n.isNotBlank(), onClick = { userGroups = userGroups.filter { it.first != n } + (n to selected); saveGroups(userGroups); group = "u:$n"; saveGroup = false }) { Text("저장") } },
            dismissButton = { TextButton(onClick = { saveGroup = false }) { Text("취소") } })
    }
    if (manageGroups) AlertDialog(onDismissRequest = { manageGroups = false }, title = { Text("사용자 그룹 관리") },
        text = {
            Column {
                if (userGroups.isEmpty()) Text("저장한 그룹이 없어요. 더보기 › '지금 항목을 사용자 그룹으로 저장'")
                userGroups.forEachIndexed { i, (n, keys) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("$n (${keys.size}개)", Modifier.weight(1f))
                        TextButton(enabled = i > 0, onClick = { userGroups = userGroups.toMutableList().apply { add(i - 1, removeAt(i)) }; saveGroups(userGroups) }) { Text("위로") }
                        TextButton(onClick = { userGroups = userGroups.filterIndexed { j, _ -> j != i }; saveGroups(userGroups) }) { Text("삭제") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { manageGroups = false }) { Text("닫기") } })
    if (wiggleDlg) {
        val tmp = remember { mutableStateMapOf<String, Pair<String, String>>().apply { items.forEach { put(it.key, (limits[it.key]?.min?.toString() ?: "") to (limits[it.key]?.max?.toString() ?: "")) } } }
        AlertDialog(onDismissRequest = { wiggleDlg = false }, title = { Text("위글 테스트") },
            text = {
                Column(Modifier.heightIn(max = 480.dp)) {
                    Text("배선·커넥터를 흔들면서 값이 튀는지 봐요. 기준을 벗어나면 소리와 진동으로 알려요(무음이면 안 들려요). 단위는 원래 단위예요.", style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(holeOnly, { holeOnly = it }); Text("벗어난 구간만 따로 보기") }
                    LazyColumn {
                        items(items, key = { it.key }) { it0 ->
                            val (mn, mx) = tmp[it0.key] ?: ("" to "")
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("${it0.name}", Modifier.weight(1f), maxLines = 2, style = MaterialTheme.typography.bodySmall)
                                OutlinedTextField(mn, { v -> tmp[it0.key] = v to mx }, label = { Text("최소") }, singleLine = true, modifier = Modifier.width(84.dp))
                                OutlinedTextField(mx, { v -> tmp[it0.key] = mn to v }, label = { Text("최대") }, singleLine = true, modifier = Modifier.width(84.dp))
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = {
                limits.clear(); tmp.forEach { (k, p) -> val l = Wiggle.Limit(p.first.toDoubleOrNull(), p.second.toDoubleOrNull()); if (l.min != null || l.max != null) limits[k] = l }
                wiggle = limits.isNotEmpty(); wiggleDlg = false
            }) { Text(if (tmp.values.any { it.first.isNotBlank() || it.second.isNotBlank() }) "켜기" else "적용") } },
            dismissButton = { TextButton(onClick = { wiggle = false; limits.clear(); wiggleDlg = false }) { Text("끄기") } })
    }
    if (recDlg) {
        var files by remember { mutableStateOf(recDir.listFiles()?.filter { it.extension == "csv" }?.sortedByDescending { it.lastModified() }.orEmpty()) }
        AlertDialog(onDismissRequest = { recDlg = false }, title = { Text("저장데이터 분석") },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    if (files.isEmpty()) item { Text("녹화한 기록이 없어요. ● 를 눌러 녹화하고 ■ 로 멈추면 저장돼요.") }
                    items(files, key = { it.name }) { f ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(f.nameWithoutExtension, Modifier.weight(1f).clickable { recDlg = false; loadCsv(f.readLines().filter { it.isNotBlank() }, f.nameWithoutExtension) })
                            TextButton(onClick = { f.delete(); files = files - f }) { Text("삭제") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { recDlg = false; loader.launch(arrayOf("text/*", "text/csv", "application/octet-stream")) }) { Text("다른 파일 열기") } },
            dismissButton = { TextButton(onClick = { recDlg = false }) { Text("닫기") } })
    }
}

/** 목록(텍스트) 모드 한 줄: 이름 · 값 · 단위(누르면 변경) · 최소/최대 */
@Composable
private fun ListRow(s: ChartSeries, t: Long, windowMs: Long, pinned: Boolean, limit: Wiggle.Limit?, vBase: Double?, baseUnit: String, onPin: () -> Unit, onUnit: () -> Unit) {
    val v = valueAt(s.points, t)
    val win = slice(s.points, t - windowMs, t).map { it.second }
    val st = Stats.of(win)
    val ref = dev.semanti.scan.core.obd.RefRanges.current[s.key]
    val out = (limit != null && vBase != null && limit.outside(vBase)) || (ref != null && vBase != null && dev.semanti.scan.core.obd.RefRanges.status(vBase, ref) != 0)
    Row(Modifier.fillMaxWidth().background(if (pinned) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent).clickable(onClick = onPin)
        .padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(s.color)); Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(s.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (pinned) FontWeight.SemiBold else null)
            st?.let { Text("최소 ${fmt(it.min)} · 최대 ${fmt(it.max)}" + (ref?.takeIf { baseUnit == s.unit }?.let { r -> " · 기준 ${fmt(r.min)}~${fmt(r.max)}" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Text(v?.let { fmt(it) } ?: "–", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = if (out) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified)
        if (Units.options(baseUnit).size > 1) TextButton(onClick = onUnit) { Text(s.unit, maxLines = 1) }
        else Text(s.unit, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.widthIn(min = 56.dp).padding(start = 12.dp))
    }
}

/** 바 그래프 모드: 기준값이 있으면 기준 범위, 없으면 지금까지 최소~최대 안에서 위치 */
@Composable
private fun BarRow(s: ChartSeries, t: Long, windowMs: Long, pinned: Boolean, onPin: () -> Unit) {
    val v = valueAt(s.points, t)
    val win = slice(s.points, t - windowMs, t).map { it.second }
    val st = Stats.of(win)
    val lo = st?.min ?: 0.0; val hi = st?.max ?: 1.0
    val span = (hi - lo).takeIf { it > 1e-9 } ?: 1.0
    val frac = v?.let { ((it - lo) / span).toFloat().coerceIn(0.02f, 1f) } ?: 0f
    Column(Modifier.fillMaxWidth().clickable(onClick = onPin)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = if (pinned) FontWeight.SemiBold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text((v?.let { fmt(it) } ?: "–") + " ${s.unit}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        Box(Modifier.fillMaxWidth().height(18.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(s.color))
        }
        Text("${fmt(lo)} ~ ${fmt(hi)} (지금까지)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ValueHeader(s: ChartSeries, t: Long, windowMs: Long) {
    val win = slice(s.points, t - windowMs, t).map { it.second }
    val st = Stats.of(win)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(s.color))
        Spacer(Modifier.width(8.dp))
        Text(s.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(valueAt(s.points, t)?.let { fmt(it) } ?: "–", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(" ${s.unit}", style = MaterialTheme.typography.bodyMedium)
    }
    st?.let { Text("최소 ${fmt(it.min)} · 평균 ${fmt(it.avg)} · 최대 ${fmt(it.max)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
private fun ValueTile(s: ChartSeries, t: Long, windowMs: Long, compact: Boolean = false) {
    OutlinedCard {
        Column(Modifier.padding(if (compact) 10.dp else 16.dp)) {
            ValueHeader(s, t, windowMs)
            dev.semanti.scan.core.obd.RefRanges.current[s.key]?.let { r ->
                val v = s.points.lastOrNull { it.first <= t }?.second
                val st = v?.let { dev.semanti.scan.core.obd.RefRanges.status(it, r) } ?: 0
                Text((if (st == 0) "기준 " else if (st < 0) "기준보다 낮음 · " else "기준보다 높음 · ") + "${fmt(r.min)}~${fmt(r.max)} (${r.note})",
                    style = MaterialTheme.typography.bodySmall, color = if (st == 0) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
            if (!compact) Sparkline(slice(s.points, t - windowMs, t).map { it.second }, Modifier.fillMaxWidth().height(36.dp), s.color)
        }
    }
}

@Composable
fun DiagnosisCard(list: List<SensorDiagnosis.Finding>, onClose: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("센서 진단 결과", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("닫기") }
            }
            list.sortedBy { if (it.item == "진단 기준") -1 else listOf(SensorDiagnosis.Level.BAD, SensorDiagnosis.Level.WARN, SensorDiagnosis.Level.INFO, SensorDiagnosis.Level.OK).indexOf(it.level) }.forEach { f ->
                Row(verticalAlignment = Alignment.Top) {
                    Text(f.level.label, color = when (f.level) { SensorDiagnosis.Level.BAD -> MaterialTheme.colorScheme.error; SensorDiagnosis.Level.WARN -> MaterialTheme.colorScheme.tertiary; SensorDiagnosis.Level.OK -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.onSurfaceVariant },
                        fontWeight = FontWeight.Bold, modifier = Modifier.width(44.dp))
                    Column(Modifier.weight(1f)) {
                        Text(f.item + " · " + f.detail, style = MaterialTheme.typography.bodyMedium)
                        Text(f.evidence, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Text("엔진 종류에 맞춘 일반 기준이에요. 정비지침서 기준값이 있으면 그쪽이 우선이에요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun fmt(v: Double) = if (kotlin.math.abs(v) >= 100) "%.0f".format(v) else "%.1f".format(v)
