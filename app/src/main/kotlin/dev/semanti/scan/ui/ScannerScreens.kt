package dev.semanti.scan.ui

import androidx.compose.foundation.layout.wrapContentWidth
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.obd.BatteryTest
import dev.semanti.scan.core.obd.DtcText
import dev.semanti.scan.core.obd.Mode06Names
import dev.semanti.scan.core.obd.Mode06Result
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.SensorDiagnosis
import dev.semanti.scan.core.obd.SystemResult
import dev.semanti.scan.core.report.ReportHtml
import dev.semanti.scan.core.uds.UdsExtras
import dev.semanti.scan.core.uds.UdsService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
private fun Page(content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 1000.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { content() }

@Composable
private fun Hint(t: String) = Text(t, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

// ─────────────────────────── ECU 정보 ───────────────────────────
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EcuInfoScreen() {
    val report by AppGraph.lastReport.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var m09 by remember { mutableStateOf<List<Map<String, Any?>>?>(null) }
    val ident = remember { mutableStateListOf<Pair<String, List<Map<String, Any?>>>>() }
    // 시스템 기능 메뉴에서 들어왔으면 그 제어기가 미리 골라져 있어요
    var tx by remember { mutableStateOf(Ui.system.value?.first?.let { "%03X".format(it) } ?: "7E0") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    val systems = report?.systems?.filter { it.state != SystemResult.State.NO_RESPONSE }.orEmpty()
    fun readIdent(list: List<String>) {
        busy = true; err = null
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val u = UdsService(AppGraph.elm ?: error("어댑터가 연결되지 않았어요"))
                    list.forEach { t -> val r = UdsExtras.ident(u, t); withContext(Dispatchers.Main) { ident.removeAll { it.first == t }; ident += t to r } }
                }.onFailure { err = it.message }
            }
            busy = false
        }
    }
    Page {
        Hint("부품 번호·소프트웨어 버전·보정 ID를 읽어요. 소프트웨어 업데이트(리플래시) 적용 여부나 부품 교체 확인에 써요. 읽기만 해요.")
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("표준 보정 정보 (Mode 09)", style = MaterialTheme.typography.titleMedium)
                Button(enabled = !busy, onClick = { scope.launch { m09 = withContext(Dispatchers.IO) { runCatching { ObdService(AppGraph.elm ?: error("어댑터가 연결되지 않았어요")).vehicleInfo() }.getOrElse { err = it.message; null } } } }) { Text("읽기") }
                m09?.let { if (it.isEmpty()) Text("응답이 없어요(오래된 차는 지원 안 할 수 있어요)") }
                m09?.forEach { e ->
                    Text("${e.str("ecu")}" + (e.str("ecuName")?.let { " · $it" } ?: ""), fontWeight = FontWeight.Bold)
                    e["calibrationIds"].arr().forEachIndexed { i, c -> KeyValueRow("보정 ID ${i + 1}", c.toString()) }
                    e["cvn"].arr().forEachIndexed { i, c -> KeyValueRow("CVN ${i + 1}", c.toString()) }
                }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ECU 식별 정보 (UDS)", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(tx, { tx = it.uppercase().take(8) }, label = { Text("ECU 주소") }, singleLine = true, modifier = Modifier.widthIn(max = 160.dp))
                    Button(enabled = !busy, onClick = { readIdent(listOf(tx)) }) { Text("읽기") }
                    if (systems.isNotEmpty()) OutlinedButton(enabled = !busy, onClick = { readIdent(systems.map { it.tx }) }) { Text("스캔된 ${systems.size}개 전부") }
                }
                if (busy) Text("읽는 중…")
                ident.forEach { (t, list) ->
                    HorizontalDivider()
                    Text(t + (systems.firstOrNull { it.tx == t }?.let { " · ${it.name}" } ?: ""), fontWeight = FontWeight.Bold)
                    if (list.isEmpty()) Text("대답한 항목이 없어요", style = MaterialTheme.typography.bodySmall)
                    list.forEach { KeyValueRow(it.str("name") ?: "", it.str("value") ?: "") }
                }
            }
        }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

// ─────────────────────────── Mode 06 전체 ───────────────────────────
@Composable
fun Mode06Screen() {
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<Mode06Result>>(emptyList()) }
    var failOnly by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Hint("ECU가 스스로 돌린 감시 시험(촉매·O2·EGR·증발가스·실화 등)의 값과 합격 범위예요. 경고등이 켜지기 전 경계선 부품을 찾는 데 좋아요. CAN 차만 돼요.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(enabled = !busy, onClick = {
                busy = true; err = null
                scope.launch { rows = withContext(Dispatchers.IO) { runCatching { ObdService(AppGraph.elm ?: error("어댑터가 연결되지 않았어요")).mode06() }.getOrElse { err = it.message; emptyList() } }; busy = false }
            }) { Text(if (busy) "읽는 중…" else "전부 읽기") }
            Checkbox(failOnly, { failOnly = it }); Text("불합격만")
            if (rows.isNotEmpty()) Text("${rows.size}개 · 불합격 ${rows.count { !it.pass }}", Modifier.padding(start = 8.dp))
        }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        LazyColumn(Modifier.weight(1f)) {
            items(rows.filter { !failOnly || !it.pass }) { m ->
                val span = (m.max - m.min).coerceAtLeast(1)
                val margin = minOf(m.value - m.min, m.max - m.value).toDouble() / span
                ListItem(
                    headlineContent = { Text(Mode06Names.mid(m.mid) + " · " + Mode06Names.tid(m.mid, m.tid)) },
                    supportingContent = { Text("${m.ecu} · MID %02X TID %02X · 범위 ${m.min} ~ ${m.max}".format(m.mid, m.tid) + if (m.pass && margin < 0.1) " · 경계선에 가까워요" else "") },
                    trailingContent = { Text(m.value.toString() + if (m.pass) "" else "  불합격", style = MaterialTheme.typography.titleMedium,
                        color = if (!m.pass) MaterialTheme.colorScheme.error else if (margin < 0.1) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface) },
                )
                HorizontalDivider()
            }
        }
    }
}

// ─────────────────────────── 배터리·시동·충전 ───────────────────────────
@Composable
fun BatteryScreen() {
    val scope = rememberCoroutineScope()
    var secs by remember { mutableStateOf(15) }
    val samples = remember { mutableStateListOf<Pair<Long, Double>>() }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<BatteryTest.Result?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    Page {
        Hint("시동을 끈 상태(키 ON 또는 OFF)에서 시작하고, 안내가 나오면 시동을 거세요. 공회전까지 기록해서 정지 전압·크랭킹 최저 전압·충전 전압을 판정해요. 차에는 아무것도 보내지 않아요.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf(10, 15, 25).forEach { s -> FilterChip(selected = secs == s, onClick = { secs = s }, label = { Text("${s}초") }) }
            Button(enabled = !running, onClick = {
                samples.clear(); result = null; err = null; running = true
                scope.launch {
                    val r = withContext(Dispatchers.IO) {
                        runCatching { BatteryTest.record(AppGraph.elm ?: error("어댑터가 연결되지 않았어요"), secs.toDouble()) { t, v -> scope.launch(Dispatchers.Main) { samples += t to v } } }
                    }
                    r.onSuccess { result = BatteryTest.analyze(it) }.onFailure { err = it.message }
                    running = false
                }
            }) { Text(if (running) "기록 중…" else "시작") }
        }
        if (running) Text(if ((samples.lastOrNull()?.first ?: 0) < 3000) "3초 뒤 시동을 걸어 주세요…" else "지금 시동을 거세요", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        samples.lastOrNull()?.let { Text("%.2f V".format(it.second), style = MaterialTheme.typography.displaySmall) }
        if (samples.size > 1) Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            val end = samples.last().first
            MultiChart(listOf(ChartSeries("v", "전압", "V", MaterialTheme.colorScheme.primary, samples.toList())), end, maxOf(end, secs * 1000L), Modifier.fillMaxWidth().height(200.dp).padding(12.dp), normalized = false)
        }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        result?.let { DiagnosisCard(it.findings) { result = null } }
    }
}

// ─────────────────────────── 고장코드 찾기 ───────────────────────────
@Composable
fun DtcLookupScreen(activity: MainActivity) {
    var q by remember { mutableStateOf("") }
    val code = q.trim().uppercase()
    val valid = Regex("[PCBU][0-3][0-9A-F]{3}").matches(code)
    Page {
        Hint("차와 연결하지 않아도 고장코드 뜻을 찾아봐요. 제조사 고유 코드(P1xxx, C1xxx 등)는 일반 범위 설명만 나와요.")
        OutlinedTextField(q, { q = it.uppercase().take(8) }, label = { Text("고장코드 (예: P0420)") }, singleLine = true, modifier = Modifier.widthIn(max = 320.dp))
        if (valid) {
            Text(code, style = MaterialTheme.typography.displaySmall)
            Text(term(DtcText.describe(code)), style = MaterialTheme.typography.titleLarge)
            Text(when (code[0]) { 'P' -> "파워트레인(엔진·변속기)"; 'C' -> "섀시(제동·조향·서스펜션)"; 'B' -> "바디(에어백·편의장치)"; else -> "통신 네트워크" } +
                " · " + if (code[1] == '0' || (code[0] == 'P' && code[1] == '2') || (code[0] == 'U' && code[1] == '3')) "표준 코드" else "제조사 고유 코드",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { Ui.tool.value = "manual" }) { Text("정비지침서에서 찾기") }
                OutlinedButton(onClick = { activity.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com/search?q=" + android.net.Uri.encode("${AppGraph.conn.value.brand.label} $code")))) }) { Text("웹에서 찾기") }
            }
        } else if (code.isNotEmpty()) Text("P/C/B/U + 숫자 4자리로 넣어 주세요")
    }
}

// ─────────────────────────── 진단 리포트 ───────────────────────────
@Composable
fun ReportScreen(activity: MainActivity) {
    val entries = remember { AppGraph.history.list() }
    var picked by remember { mutableStateOf(entries.firstOrNull()?.id) }
    var shop by remember { mutableStateOf("") }
    var mileage by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("M/d HH:mm", Locale.KOREA) }
    fun make(): File? {
        val rep = picked?.let { AppGraph.history.load(it) } ?: return null
        val conn = AppGraph.conn.value
        val vehicle = listOf(conn.brand.label.takeIf { conn.brand.name != "OTHER" }, AppGraph.settings.vehicleModel, conn.modelYear?.toString()).filterNotNull().filter { it.isNotBlank() }.joinToString(" ")
        val extra = buildList { if (mileage.isNotBlank()) add("주행거리" to "$mileage km"); if (shop.isNotBlank()) add("점검" to shop); if (note.isNotBlank()) add("소견" to note) }
        val dir = File(activity.cacheDir, "exports").apply { mkdirs() }
        return File(dir, "진단리포트_${System.currentTimeMillis()}.html").apply { writeText(ReportHtml.render(rep, vehicle, extra)) }
    }
    fun uri(f: File) = FileProvider.getUriForFile(activity, activity.packageName + ".files", f)
    Page {
        Hint("저장된 고장코드 검색 결과를 인쇄용 리포트(HTML)로 만들어요. 브라우저에서 열고 \"PDF로 저장\"하면 고객용 진단서가 돼요.")
        if (entries.isEmpty()) { Text("저장된 스캔이 없어요. 첫 화면에서 고장코드 검색을 먼저 해 주세요."); return@Page }
        entries.take(8).forEach { e ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(picked == e.id, { picked = e.id })
                Text(fmt.format(Date(e.at)) + " · 고장 시스템 ${e.faults}" + (e.vin?.let { " · $it" } ?: ""))
            }
        }
        OutlinedTextField(mileage, { mileage = it.filter(Char::isDigit) }, label = { Text("주행거리 km (선택)") }, singleLine = true, modifier = Modifier.widthIn(max = 240.dp))
        OutlinedTextField(shop, { shop = it }, label = { Text("점검자·업체 (선택)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(note, { note = it }, label = { Text("소견 (선택)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { make()?.let { f -> activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/html").putExtra(Intent.EXTRA_STREAM, uri(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "리포트 보내기")) } }) { Text("보내기") }
            OutlinedButton(onClick = { make()?.let { f -> runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri(f), "text/html").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } } }) { Text("열어 보기") }
        }
    }
}
