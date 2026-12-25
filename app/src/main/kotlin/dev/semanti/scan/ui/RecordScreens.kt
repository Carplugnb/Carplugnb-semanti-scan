package dev.semanti.scan.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.DiagRunner
import dev.semanti.scan.core.community.AiDiagnosis
import dev.semanti.scan.core.community.RepairCase
import dev.semanti.scan.core.history.ScanHistory
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.obd.DtcText
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.obd.SystemResult
import dev.semanti.scan.core.report.ReportHtml
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val dateFmt = SimpleDateFormat("M/d HH:mm", Locale.KOREA)
private object HistTab { var tab by mutableIntStateOf(0) }
private val HTABS = listOf("고장코드 검색", "AI 진단", "리포트")

/** 진단 기록: 저장된 검색(수리 전후 비교) · AI 진단 · 고객용 리포트 */
@Composable
fun HistoryScreen(activity: MainActivity, start: Int? = null) {
    OpenTab(start) { HistTab.tab = it }
    Tabbed(HTABS, HistTab.tab, { HistTab.tab = it }) { when (it) { 0 -> ScanLog(); 1 -> DiagLog(); else -> ReportTab(activity) } }
}

@Composable
private fun ScanLog() {
    var entries by remember { mutableStateOf(AppGraph.history.list()) }
    val picked = remember { mutableStateListOf<String>() }
    var cmp by remember { mutableStateOf<Map<String, Any?>?>(null) }
    ToolPage(keys = listOf(
        FKey("전후 비교", Icons.Outlined.CompareArrows, enabled = picked.size == 2) { val (a, b) = picked.map { id -> entries.first { it.id == id } }.sortedBy { it.at }; val x = AppGraph.history.load(a.id); val y = AppGraph.history.load(b.id); if (x != null && y != null) cmp = ScanHistory.compare(x, y) },
        FKey("리포트", Icons.Outlined.Share, enabled = picked.isNotEmpty()) { ReportPick.id = picked.last(); HistTab.tab = 2 },
        FKey("지우기", Icons.Outlined.DeleteOutline, enabled = picked.isNotEmpty(), hold = true, danger = true) { picked.toList().forEach { AppGraph.history.delete(it) }; picked.clear(); cmp = null; entries = AppGraph.history.list() },
    )) {
        cmp?.let { r ->
            PaneTitle("전후 비교") { TextButton(onClick = { cmp = null }) { Text("닫기") } }
            listOf("cleared" to "사라진 코드 (고쳐짐)", "unchecked" to "확인 못 한 코드 (답이 없었음)", "new" to "새로 생긴 코드", "remaining" to "그대로 남은 코드").forEach { (k, t) ->
                @Suppress("UNCHECKED_CAST") val l = r[k] as List<Map<String, Any?>>
                if (k == "unchecked" && l.isEmpty()) return@forEach
                TableHead { HeadCell("$t ${l.size}", Modifier.weight(1f)) }
                if (l.isEmpty()) TableRow(0, minHeight = 36.dp) { Text("없음", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                l.forEachIndexed { i, c -> TableRow(i, minHeight = 36.dp) { Text("${c["code"]}", Modifier.width(col(96)), fontWeight = FontWeight.Medium); Text(DtcText.describe(c["code"].toString()), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium) } }
            }
        }
        TableHead { HeadCell("", Modifier.width(col(44))); if (!stackRows) HeadCell("검색한 때", Modifier.width(col(100))); HeadCell("결과", Modifier.weight(1f)) }
        if (entries.isEmpty()) EmptyBody("저장된 검색이 없어요", "고장코드 검색 결과는 저절로 저장돼요. 두 개를 고르면 수리 전후를 비교해요")
        entries.forEachIndexed { i, e -> val on = e.id in picked
            TableRow(i, selected = on, onClick = { if (on) picked.remove(e.id) else { if (picked.size >= 2) picked.removeAt(0); picked += e.id } }) {
                Checkbox(on, null, Modifier.width(col(44))); val stack = stackRows; if (!stack) Text(dateFmt.format(Date(e.at)), Modifier.width(col(100)), style = MaterialTheme.typography.bodyLarge)
                Column(Modifier.weight(1f)) { if (stack) Text(dateFmt.format(Date(e.at)), style = MaterialTheme.typography.bodyMedium); Text(e.text, fontWeight = FontWeight.Medium); LongText(e.vin ?: "차대번호 없음", MaterialTheme.typography.bodySmall, MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            val codes = remember(e.id, on) { if (on) AppGraph.history.load(e.id)?.let { m -> ScanHistory.codes(m).distinctBy { it.code + it.ecu }.take(20) } else null }
            Reveal(codes) { l -> Column(Modifier.padding(vertical = 8.dp)) { l.forEach { c -> Row(Modifier.fillMaxWidth().padding(start = sidePad + (if (stackRows) 0.dp else col(44)), end = sidePad, top = 4.dp, bottom = 4.dp)) { Text(c.code, Modifier.width(col(100)), fontWeight = FontWeight.Medium); Text(DtcText.describe(c.code), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium) } } } }
        }
    }
}

@Composable
private fun DiagLog() {
    val log by DiagRunner.log.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<Any?>(null) }
    ToolPage(keys = listOf(FKey("새 진단", Icons.Outlined.SmartToy, main = true) { DiagRunner.reset(); Ui.openAi() })) {
        TableHead { HeadCell("진단한 때", Modifier.width(col(100))); HeadCell("문제 · 1순위", Modifier.weight(1f)) }
        if (log.isEmpty()) EmptyBody("지난 진단이 없어요", "AI 진단을 하면 근거와 확인한 시험까지 저절로 남아요")
        log.forEachIndexed { i, m ->
            val ps = m["problems"].arr().map { it.obj() }; val first = ps.firstOrNull(); val top = first?.get("causes").arr().firstOrNull().obj()
            TableRow(i, selected = open == m["id"], onClick = { open = if (open == m["id"]) null else m["id"] }) {
                Text(dateFmt.format(Date((m["at"] as? Number)?.toLong() ?: 0)), Modifier.width(col(100)))
                Column(Modifier.weight(1f)) { Text(first?.str("title") ?: if (m["quiet"] == true) "읽은 값 없음" else if (m["unreadUnits"].arr().isNotEmpty()) "읽은 곳에는 고장코드 없음" else if (m["oddReadings"].arr().isNotEmpty()) "고장코드 없음 · 살펴볼 값 ${m["oddReadings"].arr().size}" else "문제 없음", fontWeight = FontWeight.Medium); Text(listOfNotNull(m.str("car")?.ifBlank { null }, top.str("name")?.let { "$it ${top["percent"]}%" }).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Reveal(open == m["id"]) { Column { ps.forEach { p -> Column(Modifier.padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(p.str("title") ?: "", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                p["codes"].arr().forEach { Text(it.toString(), style = MaterialTheme.typography.bodyMedium) }
                p["causes"].arr().map { it.obj() }.take(4).forEachIndexed { k, c -> Text("${k + 1}. ${c.str("name")} ${c["percent"]}% ${c.str("level")}", style = MaterialTheme.typography.bodyMedium, fontWeight = if (k == 0) FontWeight.Medium else null) }
                p["done"].arr().forEach { Text("확인: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text("근거: " + p["evidence"].arr().joinToString(" / "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } } } }
        }
    }
}

private object ReportPick { var id by mutableStateOf<String?>(null) }

@Composable
private fun ReportTab(activity: MainActivity) {
    val entries = remember { AppGraph.history.list() }
    val picked = ReportPick.id?.takeIf { p -> entries.any { it.id == p } } ?: entries.firstOrNull()?.id
    var shop by rememberSaveable { mutableStateOf("") }; var km by rememberSaveable { mutableStateOf(AppGraph.currentVehicle.value?.mileageKm?.toString() ?: "") }
    var note by remember { mutableStateOf(DiagRunner.state.value.let { s -> s.session?.let { d -> s.view?.let { v -> dev.semanti.scan.core.diag.Advisor.plainCustomer(d, v) } } } ?: "") }
    fun make(): File? {
        val rep = picked?.let { AppGraph.history.load(it) } ?: return null; val c = AppGraph.conn.value
        val vehicle = AppGraph.currentVehicle.value?.title ?: listOf(c.brand.short.takeIf { c.brand.name != "OTHER" }, AppGraph.settings.vehicleModel, c.modelYear?.toString()).filterNotNull().filter { it.isNotBlank() }.joinToString(" ")
        val extra = buildList { if (km.isNotBlank()) add("주행거리" to "$km km"); if (shop.isNotBlank()) add("점검" to shop); if (note.isNotBlank()) add("소견" to note) }
        return File(File(activity.cacheDir, "exports").apply { mkdirs() }, "진단리포트_${System.currentTimeMillis()}.html").apply { writeText(ReportHtml.render(rep, vehicle, extra)) }
    }
    fun uri(f: File) = FileProvider.getUriForFile(activity, activity.packageName + ".files", f)
    ToolPage(keys = listOf(
        FKey("보내기", Icons.Outlined.Share, enabled = picked != null, main = true) { make()?.let { f -> activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/html").putExtra(Intent.EXTRA_STREAM, uri(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "리포트 보내기")) } },
        FKey("열어 보기", Icons.Outlined.Visibility, enabled = picked != null) { make()?.let { f -> openOut(activity, Intent(Intent.ACTION_VIEW).setDataAndType(uri(f), "text/html").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "리포트를 열 수 있는 앱이 없어요. '보내기'로 다른 앱에 보내 주세요") } },
    )) {
        TableHead { HeadCell("리포트로 만들 검색", Modifier.weight(1f)) }
        if (entries.isEmpty()) EmptyBody("저장된 검색이 없어요", "고장코드 검색을 먼저 해 주세요")
        entries.take(6).forEachIndexed { i, e -> TableRow(i, selected = picked == e.id, onClick = { ReportPick.id = e.id }) { RadioButton(picked == e.id, null); Text(dateFmt.format(Date(e.at)) + "  ·  고장 시스템 ${e.faults}", Modifier.padding(start = 8.dp)) } }
        Block {
            OutlinedTextField(km, { km = it.filter(Char::isDigit) }, label = { Text("주행거리 km") }, singleLine = true, keyboardOptions = NUMBER_KEYS, modifier = Modifier.widthIn(max = col(240)))
            OutlinedTextField(shop, { shop = it }, label = { Text("점검자 · 업체") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(note, { note = it }, label = { Text("소견") }, visualTransformation = KoWrap, minLines = 3, modifier = Modifier.typed(note).fillMaxWidth())
        }
        Note("브라우저에서 열고 'PDF로 저장'하면 고객용 진단서가 돼요.")
    }
}

// ─────────── 정비 기록 ───────────

/** 정비 기록: 증상 · 점검 · 부품 · 진짜 원인. AI 진단이 맞았는지도 여기서 채점해요 */
@Composable
fun RepairScreen() {
    val cases by AppGraph.cases.collectAsStateWithLifecycle()
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val draft by DiagRunner.repairDraft.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<RepairCase?>(null) }
    LaunchedEffect(draft) { draft?.let { editing = it; DiagRunner.repairDraft.value = null } }
    fun newCase(): RepairCase {
        val codes = AppGraph.lastReport.value?.let { r -> (r.obdDtcs.map { it.code } + r.systems.filter { it.state == SystemResult.State.FAULT }.flatMap { s -> s.dtcs.map { it.code } }).distinct() }.orEmpty()
        return RepairCase("case_${System.currentTimeMillis()}", System.currentTimeMillis(), (conn.vin ?: AppGraph.currentVehicle.value?.vin)?.take(11) ?: "", conn.brand.label, AppGraph.settings.vehicleModel, conn.modelYear, AppGraph.currentVehicle.value?.mileageKm, codes, "", "", "", "", beforeScanId = AppGraph.beforeScan())
    }
    val board = remember(cases) { AppGraph.scoreboard() }; val shift = with(androidx.compose.ui.platform.LocalDensity.current) { 30.dp.roundToPx() }
    Swap(editing ?: NO_CASE, editing?.id, Modifier.fillMaxSize(), Motion.screen(editing != null, shift)) { e -> if (e !== NO_CASE) CaseEditor(e) { editing = null } else ToolPage(keys = listOf(FKey("새 기록", Icons.Outlined.Add, main = true) { editing = newCase() }, FKey("AI 진단", Icons.Outlined.SmartToy) { Ui.openAi() })) {
        TableHead { HeadCell("날짜", Modifier.width(col(92))); HeadCell("코드 · 원인", Modifier.weight(1f)); HeadCell("확인", Modifier.width(col(56))) }
        if (cases.isEmpty()) EmptyBody("정비 기록이 없어요", "AI 진단에서 '정비 기록'을 누르면 증상·코드·확인한 시험이 채워진 채로 시작돼요")
        cases.forEachIndexed { i, c -> TableRow(i, onClick = { editing = c }) {
            Text(dateFmt.format(Date(c.createdAt)), Modifier.width(col(92)))
            Column(Modifier.weight(1f)) { Text(c.rootCause.ifBlank { "원인 아직 안 적음" }, fontWeight = FontWeight.Medium); Text(c.codes.joinToString().ifEmpty { c.symptoms.ifBlank { "코드 없음" } }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
            Text(if (c.verified) "검증됨" else "", Modifier.width(col(56)), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        } }
        if (board.isNotEmpty()) {
            TableHead { HeadCell("AI 성적표 (내가 채점한 것)", Modifier.weight(1f)); HeadCell("점수", Modifier.width(col(56))) }
            board.forEachIndexed { i, b -> TableRow(i) { Column(Modifier.weight(1f)) { Text("${b["model"]}", fontWeight = FontWeight.Medium); Text("채점 ${b["graded"]}건 · 맞음 ${b["hit"]} · 일부 ${b["partial"]} · 틀림 ${b["miss"]} · 첫 후보가 정답 ${b["firstGuessRight"]}건", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Text("${b["score"]}", Modifier.width(col(56)), style = MaterialTheme.typography.titleMedium) } }
        }
    } }
}

private val NO_CASE = RepairCase("", 0, "", "", "", null, null, emptyList(), "", "", "", "")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CaseEditor(c0: RepairCase, onDone: () -> Unit) {
    var c by remember(c0.id) { mutableStateOf(c0) }; var codes by remember(c0.id) { mutableStateOf(c0.codes.joinToString(", ")) }
    var asking by remember { mutableStateOf(false) }; var kept by remember(c0.id) { mutableStateOf(c0) }; val left = remember { booleanArrayOf(false) }
    fun leave() { left[0] = true; onDone() }
    // 홈 단추처럼 묻지 못하고 떠나는 길로 가면 적던 글을 저장해 둬요
    DisposableEffect(Unit) { onDispose { if (!left[0] && c != kept) AppGraph.saveCase(c) } }
    var busy by remember { mutableStateOf<String?>(null) }; var msg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val scans = remember { AppGraph.history.list() }
    // 적던 글이 뒤로 가기 한 번에 사라지지 않게 물어봐요
    InnerBack(true) { if (c == kept) leave() else asking = true }
    if (asking) AlertDialog(onDismissRequest = { asking = false }, title = { Text("저장하지 않은 내용이 있어요") }, text = { Text("저장하고 나갈까요?") },
        confirmButton = { TextButton(onClick = { asking = false; AppGraph.saveCase(c); leave() }) { Text("저장") } }, dismissButton = { TextButton(onClick = { asking = false; leave() }) { Text("저장 안 함") } })
    fun verify() { busy = "수리 뒤 워밍업 횟수 읽는 중…"
        scope.launch {
            val w = withContext(Dispatchers.IO) { runCatching { AppGraph.elm?.let { ObdService(it).readPids(listOfNotNull(Pids.find("warmups"))).firstOrNull()?.value?.toInt() } }.getOrNull() }
            val (ok, why) = RepairCase.verify(c, c.beforeScanId?.let { AppGraph.history.load(it) }, c.afterScanId?.let { AppGraph.history.load(it) }, w ?: c.afterWarmups)
            c = c.copy(afterWarmups = w ?: c.afterWarmups, verified = ok); msg = why; busy = null
        } }
    ToolPage(keys = listOf(FKey("저장", Icons.Outlined.Save, main = true) { AppGraph.saveCase(c); leave() }, FKey("수리 검증", Icons.Outlined.Verified, enabled = busy == null) { verify() }, FKey("재검색", Icons.Outlined.Search) { AppGraph.saveCase(c); kept = c; Ui.openScan(dev.semanti.scan.ScanRunner.Request(), null) }, FKey("삭제", Icons.Outlined.DeleteOutline, hold = true, danger = true) { AppGraph.deleteCase(c.id); leave() })) {
        StatusLine(busy, null, msg)
        Block {
            @Composable fun field(label: String, v: String, lines: Int = 1, set: (String) -> Unit) = OutlinedTextField(v, set, label = { Text(label) }, visualTransformation = KoWrap, modifier = Modifier.typed(v).fillMaxWidth(), minLines = lines)
            // 적는 중인 글은 그대로 두고, 다섯 글자가 넘은 것만 코드로 읽어요
            field("고장코드 (쉼표로)", codes) { codes = it; c = c.copy(codes = it.split(',', ' ').map { s -> s.trim().uppercase() }.filter { s -> s.length >= 5 }) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(c.model, { c = c.copy(model = it); AppGraph.settings.vehicleModel = it }, label = { Text("차종") }, singleLine = true, modifier = Modifier.widthIn(min = col(200)))
                OutlinedTextField(c.mileageKm?.toString() ?: "", { c = c.copy(mileageKm = it.filter(Char::isDigit).toIntOrNull()) }, label = { Text("주행거리 km") }, singleLine = true, keyboardOptions = NUMBER_KEYS, modifier = Modifier.widthIn(min = col(140)))
            }
            field("증상", c.symptoms, 2) { c = c.copy(symptoms = it) }
            field("점검한 것 · 측정값", c.checks, 3) { c = c.copy(checks = it) }
            field("교체·수리한 부품", c.parts, 2) { c = c.copy(parts = it) }
            field("결국 진짜 원인", c.rootCause, 2) { c = c.copy(rootCause = it) }
        }
        PaneTitle("수리 전후 검색")
        Block {
            Text("수리 전: ${c.beforeScanId?.let { id -> scans.firstOrNull { it.id == id }?.let { dateFmt.format(Date(it.at)) } } ?: "없음"}", style = MaterialTheme.typography.bodyLarge)
            Text("수리 뒤 검색을 고르면 코드가 사라졌는지 확인해요", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { scans.filter { it.id != c.beforeScanId }.take(6).forEach { s -> PickChip(selected = c.afterScanId == s.id, onClick = { c = c.copy(afterScanId = s.id) }, label = { Text(dateFmt.format(Date(s.at))) }) } }
        }
        Review(c) { c = it }
        if (AppGraph.COMMUNITY_OPEN) ShareCase(c) { msg = it }
    }
}

/** 커뮤니티에 공유(지금은 닫혀 있어요 — AppGraph.COMMUNITY_OPEN) */
@Composable
private fun ShareCase(c: RepairCase, say: (String) -> Unit) {
    var consent by remember { mutableStateOf(false) }; val scope = rememberCoroutineScope()
    PaneTitle("커뮤니티에 공유")
    Block {
        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(consent, { consent = it }); Text(RepairCase.CONSENT, style = MaterialTheme.typography.bodySmall) }
        Button(enabled = consent && c.codes.isNotEmpty() && c.rootCause.length >= 2 && c.vin11.length >= 3, onClick = {
            scope.launch { val r = withContext(Dispatchers.IO) { runCatching { AppGraph.saveCase(c); AppGraph.communityUpload(c) } }; say(r.getOrElse { it.message ?: "공유하지 못했어요" }) }
        }) { Text("공유") }
        if (c.vin11.length < 3) Text("차와 연결해 차대번호를 읽어야 공유할 수 있어요(앞 11자리만 올라가요)", style = MaterialTheme.typography.bodySmall)
    }
}

/** AI 진단 채점: 이 고장을 어떤 AI(또는 앱 규칙)가 뭐라고 했고, 실제로 맞았는지 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Review(c: RepairCase, set: (RepairCase) -> Unit) {
    val pending by AppGraph.diagnoses.collectAsStateWithLifecycle()
    val cand = pending.filter { d -> c.diagnoses.none { it.id == d.id } && d.matches(c.vin11, c.codes) }
    var adding by remember { mutableStateOf(false) }
    fun edit(d: AiDiagnosis, f: (AiDiagnosis) -> AiDiagnosis) = set(c.copy(diagnoses = c.diagnoses.map { if (it.id == d.id) f(it) else it }))
    PaneTitle("AI 진단 채점")
    if (c.diagnoses.isEmpty() && cand.isEmpty()) Note("고친 뒤 진짜 원인과 비교해 채점해 두면 어느 AI 가 잘 맞히는지 쌓여요.")
    c.diagnoses.forEach { d -> Block {
        Text(d.who + if (d.selfReported) " (모델이 밝힌 이름)" else "", fontWeight = FontWeight.Medium)
        if (d.summary.isNotBlank()) Text(d.summary, style = MaterialTheme.typography.bodyMedium)
        d.causes.forEachIndexed { i, cause -> Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(d.rightRank == i + 1, { edit(d) { it.copy(rightRank = if (d.rightRank == i + 1) null else i + 1) } }); Text("${i + 1}. $cause") } }
        Text("진짜 원인이 있던 줄을 고르고, 맞았는지 눌러 주세요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("hit" to "맞음", "partial" to "일부 맞음", "miss" to "틀림").forEach { (k, l) -> PickChip(selected = d.verdict == k, onClick = { edit(d) { it.copy(verdict = if (d.verdict == k) null else k) } }, label = { Text(l) }) }
            TextButton(onClick = { set(c.copy(diagnoses = c.diagnoses.filter { it.id != d.id })) }) { Text("빼기") }
        }
        OutlinedTextField(d.note, { v -> edit(d) { it.copy(note = v.take(300)) } }, label = { Text("한마디") }, visualTransformation = KoWrap, modifier = Modifier.typed(d.note).fillMaxWidth())
    } }
    cand.take(4).forEachIndexed { i, d -> TableRow(i) { Column(Modifier.weight(1f)) { Text(d.who, fontWeight = FontWeight.Medium); Text(dateFmt.format(Date(d.at)) + " · " + d.causes.take(3).joinToString(" / "), style = MaterialTheme.typography.bodySmall, maxLines = 2) }; TextButton(onClick = { set(c.copy(diagnoses = c.diagnoses + d)) }) { Text("붙이기") } } }
    Block {
        if (!adding) OutlinedButton(onClick = { adding = true }) { Text("다른 곳에서 물어본 AI 진단 적기") }
        else { var model by remember { mutableStateOf("") }; var sum by remember { mutableStateOf("") }; var causes by remember { mutableStateOf("") }
            OutlinedTextField(model, { model = it }, label = { Text("AI 이름") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(sum, { sum = it }, label = { Text("한 말 요약") }, visualTransformation = KoWrap, minLines = 2, modifier = Modifier.typed(sum).fillMaxWidth())
            OutlinedTextField(causes, { causes = it }, label = { Text("말한 원인 (한 줄에 하나, 가능성 높은 순)") }, visualTransformation = KoWrap, minLines = 3, modifier = Modifier.typed(causes).fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = model.isNotBlank() && causes.isNotBlank(), onClick = { set(c.copy(diagnoses = c.diagnoses + AiDiagnosis("dx_${System.currentTimeMillis()}", System.currentTimeMillis(), model.trim().take(60), "manual", false, c.vin11, c.codes, sum.trim(), causes.lines().map { it.trim().trimStart('-', '·', '*', ' ') }.filter { it.isNotEmpty() }.take(8)))); adding = false }) { Text("추가") }
                TextButton(onClick = { adding = false }) { Text("취소") }
            } }
    }
}
