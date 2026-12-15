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
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.PidDef
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.obd.SensorDiagnosis
import dev.semanti.scan.core.obd.Stats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 실시간 데이터 (GDS 식): 지원 항목 전체에서 골라 여러 개 동시 보기,
 * 숫자 / 개별 그래프 / 겹쳐 보기, 일시정지 후 커서로 되짚기, 마커, 녹화·CSV, 센서 진단.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveScreen(activity: MainActivity) {
    var supported by remember { mutableStateOf<List<PidDef>>(Pids.ALL) }
    var selected by remember { mutableStateOf(Pids.PRESETS.getValue("공회전 점검")) }
    var preset by remember { mutableStateOf<String?>("공회전 점검") }
    val data = remember { mutableStateMapOf<String, List<Pair<Long, Double>>>() }
    var view by remember { mutableStateOf(1) }              // 0 숫자, 1 그래프, 2 겹쳐 보기
    var paused by remember { mutableStateOf(false) }
    var frozenEnd by remember { mutableStateOf(0L) }
    var windowS by remember { mutableStateOf(60) }
    var cursor by remember { mutableStateOf<Long?>(null) }
    val markers = remember { mutableStateListOf<Long>() }
    var recording by remember { mutableStateOf(false) }
    var recStart by remember { mutableStateOf(0L) }
    var rate by remember { mutableStateOf(0.0) }
    var err by remember { mutableStateOf<String?>(null) }
    var picker by remember { mutableStateOf(false) }
    var diag by remember { mutableStateOf<List<SensorDiagnosis.Finding>?>(null) }
    var diagRunning by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    val scope = rememberCoroutineScope()
    val defs = selected.mapNotNull { Pids.find(it) }
    // 녹화해 둔 CSV 다시 보기: 멈춘 상태로 불러와 커서로 되짚어요
    val loader = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val lines = activity.contentResolver.openInputStream(uri)!!.bufferedReader().readLines().filter { it.isNotBlank() }
            val head = lines.first().split(',')
            val cols = head.drop(1).map { it.substringBefore('(') }
            val base = System.currentTimeMillis() - 3_600_000
            val loaded = HashMap<String, MutableList<Pair<Long, Double>>>()
            var end = base; markers.clear()
            lines.drop(1).forEach { l ->
                val f = l.split(','); val t = base + (f[0].toLongOrNull() ?: return@forEach); end = maxOf(end, t)
                cols.forEachIndexed { i, k -> if (k == "marker") { if (f.getOrNull(i + 1) == "M") markers += t } else f.getOrNull(i + 1)?.toDoubleOrNull()?.let { v -> loaded.getOrPut(k) { mutableListOf() } += t to v } }
            }
            val keys = loaded.keys.filter { Pids.find(it) != null }
            require(keys.isNotEmpty()) { "알아볼 수 있는 항목이 없어요" }
            paused = true; data.clear(); keys.forEach { data[it] = loaded.getValue(it) }
            selected = keys; preset = null; frozenEnd = end; cursor = null
            val span = end - (loaded.values.minOfOrNull { it.first().first } ?: end)
            windowS = listOf(30, 60, 300).firstOrNull { it * 1000L >= span } ?: 300
            err = "불러온 기록이에요(멈춤). ▶ 를 누르면 다시 실시간으로 읽어요."
        }.onFailure { err = "불러오기 실패: ${it.message}" }
    }

    // 지원 항목 알아내기(연결돼 있으면 한 번)
    LaunchedEffect(AppGraph.elm) {
        val e = AppGraph.elm ?: return@LaunchedEffect
        val sup = withContext(Dispatchers.IO) { runCatching { ObdService(e).supportedPids(1).values.flatten().toSet() }.getOrElse { emptySet() } }
        if (sup.isNotEmpty()) supported = Pids.ALL.filter { it.pid in sup }
    }
    // 읽기 루프
    LaunchedEffect(selected, paused, diagRunning) {
        if (paused || diagRunning) return@LaunchedEffect
        while (isActive) {
            val e = AppGraph.elm
            if (e == null) { err = "어댑터가 연결되지 않았어요"; delay(1000); continue }
            val t0 = System.currentTimeMillis()
            val vals = withContext(Dispatchers.IO) { runCatching { ObdService(e).readPids(defs) }.getOrElse { err = it.message; emptyList() } }
            if (vals.isNotEmpty()) err = null
            val t = System.currentTimeMillis()
            val tm = (t0 + t) / 2   // 측정 시각 = 보낸 때와 받은 때의 가운데(블루투스 지연의 절반을 보정)
            val main = vals.filter { v -> v.ecu == "7E8" || vals.none { it.ecu == "7E8" } }
            main.forEach { v -> data[v.def.key] = ((data[v.def.key] ?: emptyList()) + (tm to v.value)).takeLast(6000) }
            now = t
            rate = 1000.0 / (t - t0).coerceAtLeast(1)
            delay(30)
        }
    }

    val endT = if (paused) frozenEnd else now
    // 막 시작해서 데이터가 창보다 짧으면, 있는 만큼으로 펼쳐 보여줘요(오른쪽 끝에 몰리지 않게)
    val firstT = defs.mapNotNull { data[it.key]?.firstOrNull()?.first }.minOrNull()
    val windowMs = if (firstT == null) windowS * 1000L else (endT - firstT).coerceIn(5_000L, windowS * 1000L)
    val series = defs.mapIndexed { i, d -> ChartSeries(d.key, d.name, d.unit, SeriesColors[i % SeriesColors.size], data[d.key].orEmpty()) }

    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        fun stopRecording() {
                recording = false
                val dir = File(activity.cacheDir, "exports").apply { mkdirs() }
                val times = defs.flatMap { d -> data[d.key].orEmpty().filter { it.first >= recStart }.map { it.first } }.distinct().sorted()
                val csv = buildString {
                    append("time_ms,"); append(defs.joinToString(",") { "${it.key}(${it.unit})" }); append(",marker\n")
                    times.forEach { t -> append(t - recStart); defs.forEach { d -> append(','); valueAt(data[d.key].orEmpty(), t)?.let { append("%.3f".format(it)) } }; append(','); if (markers.any { kotlin.math.abs(it - t) < 300 }) append('M'); append('\n') }
                }
                val f = File(dir, "live_${System.currentTimeMillis()}.csv").apply { writeText(csv) }
                val uri = FileProvider.getUriForFile(activity, activity.packageName + ".files", f)
                activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "녹화 CSV 보내기"))
        }
        fun runDiag() {
                diagRunning = true; diag = null
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            val e = AppGraph.elm ?: error("어댑터가 연결되지 않았어요")
                            val keys = SensorDiagnosis.KEYS.mapNotNull { Pids.find(it) }.filter { d -> supported.any { it.pid == d.pid } }
                            val s = HashMap<String, MutableList<Double>>(); val t0 = System.currentTimeMillis()
                            while (System.currentTimeMillis() - t0 < 10_000) ObdService(e).readPids(keys).filter { it.ecu == "7E8" || keys.size < 3 }.forEach { s.getOrPut(it.def.key) { mutableListOf() }.add(it.value) }
                            SensorDiagnosis.analyze(s, (System.currentTimeMillis() - t0) / 1000.0, AppGraph.settings.displacementL.toDoubleOrNull())
                        }.getOrElse { listOf(SensorDiagnosis.Finding("진단", SensorDiagnosis.Level.BAD, it.message ?: "실패", "")) }
                    }
                    diag = res; diagRunning = false
                }
        }
        var menu by remember { mutableStateOf(false) }
        // 1줄: 제목 + 멈춤·마커·녹화 + 더보기
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("실시간 데이터", style = MaterialTheme.typography.headlineSmall)
                Text("%.1f회/초 · %d개 항목%s%s".format(rate, defs.size, if (paused) " · 멈춤" else "", if (recording) " · 녹화 중" else ""),
                    style = MaterialTheme.typography.bodySmall, color = if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { paused = !paused; if (paused) frozenEnd = now else cursor = null }) { Icon(if (paused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause, if (paused) "다시 읽기" else "멈춤") }
            IconButton(onClick = { markers += (cursor ?: now) }) { Icon(Icons.Outlined.Flag, "마커") }
            IconButton(onClick = { if (!recording) { recording = true; recStart = now; markers.clear() } else stopRecording() }) {
                Icon(if (recording) Icons.Outlined.Stop else Icons.Outlined.FiberManualRecord, if (recording) "녹화 멈추고 CSV" else "녹화",
                    tint = if (recording) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "더보기") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("항목 고르기") }, onClick = { menu = false; picker = true })
                    DropdownMenuItem(text = { Text("녹화 기록 불러오기") }, onClick = { menu = false; loader.launch(arrayOf("text/*", "text/csv", "application/octet-stream")) })
                }
            }
        }
        // 2줄: 보기 방식 + 센서 진단
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SingleChoiceSegmentedButtonRow(Modifier.weight(1f).widthIn(max = 420.dp)) {
                listOf("숫자", "그래프", "겹침").forEachIndexed { i, l -> SegmentedButton(selected = view == i, onClick = { view = i }, shape = SegmentedButtonDefaults.itemShape(i, 3), icon = {}) { Text(l, maxLines = 1) } }
            }
            FilledTonalButton(enabled = !diagRunning, onClick = { runDiag() }) { Text(if (diagRunning) "진단 중…" else "센서 진단", maxLines = 1) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Pids.PRESETS.keys.forEach { p -> FilterChip(selected = p == preset, onClick = { preset = p; selected = Pids.PRESETS.getValue(p) }, label = { Text(p) }) }
            if (preset == null) FilterChip(selected = true, onClick = {}, label = { Text("직접 고른 항목") })
            Spacer(Modifier.width(8.dp))
            listOf(30, 60, 300).forEach { w -> FilterChip(selected = windowS == w, onClick = { windowS = w }, label = { Text(if (w < 60) "${w}초" else "${w / 60}분") }) }
        }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        diag?.let { DiagnosisCard(it) { diag = null } }

        when (view) {
            0 -> LazyVerticalGrid(GridCells.Adaptive(200.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(series, key = { it.key }) { s -> ValueTile(s, cursor ?: endT, windowMs) }
            }
            1 -> LazyVerticalGrid(GridCells.Adaptive(320.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(series, key = { it.key }) { s ->
                    OutlinedCard {
                        Column(Modifier.padding(12.dp)) {
                            ValueHeader(s, cursor ?: endT, windowMs)
                            MultiChart(listOf(s), endT, windowMs, Modifier.fillMaxWidth().height(110.dp), normalized = false, markers = markers, cursorT = cursor,
                                onCursor = { if (!paused) { paused = true; frozenEnd = now }; cursor = it })
                        }
                    }
                }
            }
            else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth > 700.dp
                val shown = series.take(6)
                val chart: @Composable (Modifier) -> Unit = { m ->
                    Card(m, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                        MultiChart(shown, endT, windowMs, Modifier.fillMaxSize().padding(12.dp), normalized = true, markers = markers, cursorT = cursor,
                            onCursor = { if (!paused) { paused = true; frozenEnd = now }; cursor = it })
                    }
                }
                val legend: @Composable (Modifier) -> Unit = { m ->
                    LazyColumn(m, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(shown, key = { it.key }) { s -> ValueTile(s, cursor ?: endT, windowMs, compact = true) }
                        if (series.size > 6) item { Text("겹쳐 보기는 앞의 6개까지만 그려요", style = MaterialTheme.typography.bodySmall) }
                    }
                }
                if (wide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) { chart(Modifier.weight(1f).fillMaxSize()); legend(Modifier.width(260.dp)) }
                else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) { chart(Modifier.fillMaxWidth().height(260.dp)); legend(Modifier.weight(1f)) }
            }
        }
    }

    if (picker) {
        val tmp = remember { mutableStateListOf<String>().apply { addAll(selected) } }
        AlertDialog(onDismissRequest = { picker = false },
            title = { Text("항목 고르기 (${tmp.size}개)") },
            text = {
                LazyColumn(Modifier.heightIn(max = 480.dp)) {
                    items(supported, key = { it.key }) { d ->
                        Row(Modifier.fillMaxWidth().clickable { if (d.key in tmp) tmp.remove(d.key) else if (tmp.size < 16) tmp.add(d.key) }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = d.key in tmp, onCheckedChange = { c -> if (c && tmp.size < 16) tmp.add(d.key) else tmp.remove(d.key) })
                            Text("${d.name} (${d.unit})", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selected = tmp.toList(); preset = null; picker = false }) { Text("적용") } },
            dismissButton = { TextButton(onClick = { picker = false }) { Text("취소") } })
    }
}

@Composable
private fun ValueHeader(s: ChartSeries, t: Long, windowMs: Long) {
    val win = s.points.filter { it.first >= t - windowMs && it.first <= t }.map { it.second }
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
            // 기준값(일반 가솔린 온간 공회전): 벗어나면 빨갛게 — 정비지침서 값이 우선이에요
            dev.semanti.scan.core.obd.RefRanges.DEFAULT[s.key]?.let { r ->
                val v = s.points.lastOrNull { it.first <= t }?.second
                val st = v?.let { dev.semanti.scan.core.obd.RefRanges.status(it, r) } ?: 0
                Text((if (st == 0) "기준 " else if (st < 0) "기준보다 낮음 · " else "기준보다 높음 · ") + "${fmt(r.min)}~${fmt(r.max)} (${r.note})",
                    style = MaterialTheme.typography.bodySmall, color = if (st == 0) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
            if (!compact) Sparkline(s.points.filter { it.first >= t - windowMs && it.first <= t }.map { it.second }, Modifier.fillMaxWidth().height(36.dp), s.color)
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
            list.sortedBy { listOf(SensorDiagnosis.Level.BAD, SensorDiagnosis.Level.WARN, SensorDiagnosis.Level.INFO, SensorDiagnosis.Level.OK).indexOf(it.level) }.forEach { f ->
                Row(verticalAlignment = Alignment.Top) {
                    Text(f.level.label, color = when (f.level) { SensorDiagnosis.Level.BAD -> MaterialTheme.colorScheme.error; SensorDiagnosis.Level.WARN -> MaterialTheme.colorScheme.tertiary; SensorDiagnosis.Level.OK -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.onSurfaceVariant },
                        fontWeight = FontWeight.Bold, modifier = Modifier.width(44.dp))
                    Column(Modifier.weight(1f)) {
                        Text(f.item + " · " + f.detail, style = MaterialTheme.typography.bodyMedium)
                        Text(f.evidence, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Text("일반 가솔린 기준이에요. 정비지침서 기준값이 있으면 그쪽이 우선이에요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun fmt(v: Double) = if (kotlin.math.abs(v) >= 100) "%.0f".format(v) else "%.1f".format(v)
