package dev.semanti.scan.ui

import androidx.compose.foundation.layout.wrapContentWidth
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.actuator.ActuatorRunner
import dev.semanti.scan.core.actuator.ActuatorSafety
import dev.semanti.scan.core.actuator.ActuatorTest
import dev.semanti.scan.core.community.RepairCase
import androidx.compose.material3.RadioButton
import dev.semanti.scan.core.history.ScanHistory
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.obd.SystemResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val dateFmt = SimpleDateFormat("M/d HH:mm", Locale.KOREA)

@Composable
private fun Panel(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium); content()
        }
    }
}

@Composable
private fun ScrollPage(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 1000.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { content() }
}

// ─────────────────────────── 강제구동 ───────────────────────────
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActuatorScreen() {
    val tests by AppGraph.actuators.collectAsStateWithLifecycle()
    val vehicle by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    val builtIn = remember(vehicle) { dev.semanti.scan.core.actuator.PublicActuators.forVehicle(vehicle) }
    val scope = rememberCoroutineScope()
    var log by remember { mutableStateOf<List<String>>(emptyList()) }
    var busy by remember { mutableStateOf<String?>(null) }
    var paste by remember { mutableStateOf("") }
    val ctx = LocalContext.current
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) log = listOf(runCatching {
            val text = ctx.contentResolver.openInputStream(uri)!!.bufferedReader().readText()
            val list = ActuatorTest.listFrom(Json.parse(text)); AppGraph.saveActuators((tests + list).distinctBy { it.id }); "정의 ${list.size}개를 불러왔어요"
        }.getOrElse { "불러오기 실패: ${it.message}" })
    }
    fun run(label: String, block: (ActuatorRunner) -> ActuatorRunner.Result) {
        busy = label; log = listOf("$label 준비 중…"); dev.semanti.scan.FieldLog.event("강제구동", label)
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { block(ActuatorRunner(AppGraph.elm ?: error("어댑터가 연결되지 않았어요"))) } }
            log = r.fold({ it.log + (if (it.ok) "완료" else "실행 안 됨") }, { listOf("막힘·실패: ${it.message}") }); busy = null
            dev.semanti.scan.FieldLog.event("강제구동 끝", "$label: " + log.lastOrNull())
        }
    }
    ScrollPage {
        Text("정차한 상태에서만, 길게 눌러야 실행돼요. 정해진 시간이 지나면(오류가 나도) ECU에 제어권을 자동으로 돌려줘요. 에어백 계통은 막혀 있고, 보안 접근이 필요한 항목은 지원하지 않아요.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LiveMini("센서데이터 같이 보기 (구동 중 값 변화 확인)")
        // 시스템 기능 메뉴에서 들어왔으면 그 제어기의 구동 항목만 보여요(스캐너처럼 시스템 안에서 고르기)
        val focus by Ui.system.collectAsStateWithLifecycle()
        val focusHex = focus?.first?.let { "%03X".format(it) }
        var allSystems by remember { mutableStateOf(false) }
        val shownTests = (builtIn + tests).let { l -> if (focusHex != null && !allSystems) l.filter { it.ecu.equals(focusHex, true) } else l }
        if (focusHex != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (allSystems) "모든 시스템의 구동 항목을 보는 중" else "${focus?.second} 구동 항목만 보는 중", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { allSystems = !allSystems }) { Text(if (allSystems) "이 시스템만" else "전체 시스템 보기") }
        }
        if (focusHex == null || focusHex == "7E0" || allSystems) Panel("표준 시험 (OBD Mode 08)") {
            ActuatorSafety.MODE08.forEach { t ->
                ListItem(headlineContent = { Text(t.name) }, supportingContent = { Text(t.note) },
                    trailingContent = { HoldButton(if (busy == t.name) "실행 중" else "길게 눌러 실행", danger = false) { if (busy == null) run(t.name) { it.runMode08(t.tid) } } })
            }
        }
        Panel("제조사 시험 (UDS 입출력 제어)") {
            if (builtIn.isNotEmpty()) Text("이 차종은 공개 정의(${dev.semanti.scan.core.actuator.PublicActuators.SOURCE})가 앱에 들어 있어요. 국내 사양에서는 아직 확인하지 못했으니 처음엔 짧게 눌러 보세요.", style = MaterialTheme.typography.bodyMedium)
            else if (tests.isEmpty()) Text("이 차종에 맞는 정의가 없어요. 앱에 든 공개 정의는 쏘울 EV · 니로 EV(DE) · 코나 일렉트릭(OS) · 아이오닉 일렉트릭(2019~)의 등화·열선뿐이에요. 직접 확인했거나 공개 라이선스로 공유된 정의(JSON)는 아래에서 불러올 수 있어요.", style = MaterialTheme.typography.bodyMedium)
            if (shownTests.isEmpty() && (builtIn + tests).isNotEmpty()) Text("이 시스템에 해당하는 구동 정의가 없어요. '전체 시스템 보기'로 다른 정의를 확인하거나 이 제어기용 정의를 불러와 주세요.", style = MaterialTheme.typography.bodyMedium)
            shownTests.forEach { t ->
                val v = ActuatorSafety.check(t)
                var secs by remember(t.id) { mutableStateOf(t.maxSeconds.coerceAtMost(5).toFloat()) }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${t.name} · ${t.group}", style = MaterialTheme.typography.titleSmall)
                    Text("${t.ecu} · ${t.control} → ${t.release} · ${if (t.engine == "on") "시동 켠 상태" else if (t.engine == "off") "시동 끈 상태(IG ON)" else "시동 무관"}" + (t.source.takeIf { it.isNotBlank() }?.let { " · 출처 $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                    if (t.note.isNotBlank()) Text(t.note, style = MaterialTheme.typography.bodySmall)
                    if (!v.ok) Text("실행 불가: ${v.reason}", color = MaterialTheme.colorScheme.error)
                    else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("${secs.toInt()}초"); Slider(secs, { secs = it }, valueRange = 1f..t.maxSeconds.toFloat(), modifier = Modifier.weight(1f))
                        HoldButton(if (busy == t.name) "실행 중" else "길게 눌러 실행") { if (busy == null) run(t.name) { it.run(t, secs.toInt()) } }
                        if (tests.any { it.id == t.id }) TextButton(onClick = { AppGraph.saveActuators(tests.filter { it.id != t.id }) }) { Text("지우기") }
                    }
                    HorizontalDivider()
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "text/*")) }) { Text("JSON 파일 불러오기") }
            }
            OutlinedTextField(paste, { paste = it }, label = { Text("또는 정의 JSON 붙여넣기") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
            Text("형식: {\"tests\":[{\"id\":\"fan_low\",\"name\":\"냉각팬 저속\",\"group\":\"냉각\",\"ecu\":\"7E0\",\"control\":\"2F<DID>03<값>\",\"release\":\"2F<DID>00\",\"maxSeconds\":5,\"engine\":\"off\",\"source\":\"출처\"}]}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(enabled = paste.isNotBlank(), onClick = {
                log = listOf(runCatching { val list = ActuatorTest.listFrom(Json.parse(paste)); AppGraph.saveActuators((tests + list).distinctBy { it.id }); paste = ""; "정의 ${list.size}개 추가" }.getOrElse { "형식 오류: ${it.message}" })
            }) { Text("추가") }
        }
        if (log.isNotEmpty()) Panel("실행 기록") { log.forEach { Text("· $it", style = MaterialTheme.typography.bodyMedium) } }
    }
}

// ─────────────────────────── 스캔 기록 · 비교 ───────────────────────────
@Composable
fun HistoryScreen() {
    var entries by remember { mutableStateOf(AppGraph.history.list()) }
    val picked = remember { mutableStateListOf<String>() }
    var result by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var detail by remember { mutableStateOf<String?>(null) }
    ScrollPage {
        Text("고장코드 검색 결과는 자동으로 저장돼요. 두 개를 고르면 수리 전후를 비교해요(오래된 쪽이 '전').", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Panel("저장된 스캔 ${entries.size}개") {
            if (entries.isEmpty()) Text("아직 없어요. 진단 탭에서 고장코드 검색을 해 보세요.")
            entries.forEach { e ->
                Row(Modifier.fillMaxWidth().clickable { detail = if (detail == e.id) null else e.id }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = e.id in picked, onCheckedChange = { c -> if (c) { if (picked.size >= 2) picked.removeAt(0); picked += e.id } else picked.remove(e.id) })
                    Column(Modifier.weight(1f)) {
                        Text(dateFmt.format(Date(e.at)) + " · 고장 시스템 ${e.faults}", style = MaterialTheme.typography.titleSmall)
                        Text(e.vin ?: "VIN 없음", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { AppGraph.history.delete(e.id); entries = AppGraph.history.list(); picked.remove(e.id) }) { Text("지우기") }
                }
                if (detail == e.id) AppGraph.history.load(e.id)?.let { m ->
                    val codes = ScanHistory.codes(m)
                    Text(if (codes.isEmpty()) "고장코드 없음" else codes.joinToString("\n") { "${it.ecu} · ${it.code} · ${dev.semanti.scan.core.obd.DtcText.describe(it.code)}" }, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 48.dp))
                }
            }
            Button(enabled = picked.size == 2, onClick = {
                val (a, b) = picked.map { id -> entries.first { it.id == id } }.sortedBy { it.at }
                result = ScanHistory.compare(AppGraph.history.load(a.id)!!, AppGraph.history.load(b.id)!!)
            }) { Text("두 스캔 비교") }
        }
        result?.let { r ->
            Panel("비교 결과") {
                @Suppress("UNCHECKED_CAST")
                fun list(k: String) = (r[k] as List<Map<String, Any?>>).joinToString("\n") { "${it["ecu"]} · ${it["code"]} · ${dev.semanti.scan.core.obd.DtcText.describe(it["code"].toString())}" }.ifEmpty { "없음" }
                Text("사라진 코드 (고쳐짐)", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary); Text(list("cleared"))
                Text("새로 생긴 코드", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error); Text(list("new"))
                Text("그대로 남은 코드", fontWeight = FontWeight.Bold); Text(list("remaining"))
            }
        }
    }
}

// ─────────────────────────── 정비 기록 · 커뮤니티 ───────────────────────────
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RepairScreen() {
    val cases by AppGraph.cases.collectAsStateWithLifecycle()
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<RepairCase?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    var q by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Map<String, Any?>>>(emptyList()) }
    var roots by remember { mutableStateOf<List<Map<String, Any?>>>(emptyList()) }

    fun newCase(): RepairCase {
        val rep = AppGraph.lastReport.value
        val codes = rep?.let { r -> (r.obdDtcs.map { it.code } + r.systems.filter { it.state == SystemResult.State.FAULT }.flatMap { s -> s.dtcs.map { it.code } }).distinct() }.orEmpty()
        return RepairCase("case_${System.currentTimeMillis()}", System.currentTimeMillis(), conn.vin?.take(11) ?: "", conn.brand.label,
            AppGraph.settings.vehicleModel, conn.modelYear, null, codes, "", "", "", "", beforeScanId = AppGraph.history.list().firstOrNull()?.id)
    }

    ScrollPage {
        if (!AppGraph.COMMUNITY_OPEN) Text("커뮤니티 공유·검색은 아직 준비 중이에요. 지금은 내 정비 기록만 이 기기에 저장돼요.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (AppGraph.COMMUNITY_OPEN) Panel("커뮤니티 수리 사례 찾기") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(q, { q = it.uppercase() }, label = { Text("고장코드 (예: P0300)") }, singleLine = true, modifier = Modifier.weight(1f))
                Button(enabled = q.length == 5, onClick = {
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { runCatching { AppGraph.communitySearch(q, conn.vin?.take(8)) } }
                        r.onSuccess { m ->
                            val mm = m.obj(); found = mm["result"].obj()["cases"].arr().map { it.obj() }; roots = mm["stats"].obj()["rootCauses"].arr().map { it.obj() }
                            msg = if (m == null) "환경설정 › AI 다리 주소를 넣으면 커뮤니티를 쓸 수 있어요" else "${found.size}건"
                        }.onFailure { msg = "검색 실패: ${it.message}" }
                    }
                }) { Text("찾기") }
            }
            if (roots.isNotEmpty()) {
                Text("자주 나온 진짜 원인", fontWeight = FontWeight.Bold)
                roots.forEach { Text("· ${it.str("root")} — ${it["n"]}건 (검증 ${it["verified"] ?: 0})") }
            }
            found.forEach { c ->
                ListItem(headlineContent = { Text("${c.str("brand")} ${c.str("model")} ${c["year"] ?: ""} · ${c["codes"].arr().joinToString()}" + if (c["verified"] == true) " · 검증됨" else "") },
                    supportingContent = { Text("원인: ${c.str("rootCause")}\n부품: ${c.str("parts")}\n점검: ${c.str("checks")}") })
            }
            Text("커뮤니티 데이터는 CC BY-SA 4.0 공개 자료예요. 참고용이고 정답이 아닐 수 있어요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        msg?.let { Text(it) }
        val board = remember(cases) { AppGraph.scoreboard() }
        if (board.isNotEmpty()) Panel("AI 성적표 (내가 채점한 것)") {
            Text("고친 뒤 실제 원인과 비교해 매긴 점수예요. 맞음 1점 · 일부 맞음 0.5점.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            board.forEach { b ->
                ListItem(headlineContent = { Text("${b["model"]} · ${b["score"]}점") },
                    supportingContent = { Text("채점 ${b["graded"]}건 · 맞음 ${b["hit"]} · 일부 ${b["partial"]} · 틀림 ${b["miss"]} · 첫 후보가 정답 ${b["firstGuessRight"]}건") })
            }
        }
        Panel("내 정비 기록 ${cases.size}건") {
            Button(onClick = { editing = newCase() }) { Text("새 기록 (지난 스캔 코드로 채우기)") }
            cases.forEach { c ->
                ListItem(headlineContent = { Text(c.codes.joinToString().ifEmpty { "코드 없음" } + " · " + c.rootCause.ifEmpty { "원인 미기록" }) },
                    supportingContent = { Text(dateFmt.format(Date(c.createdAt)) + (if (c.verified) " · 검증됨" else "") + (if (c.uploaded) " · 공유함" else "")) },
                    trailingContent = { TextButton(onClick = { editing = c }) { Text("열기") } })
            }
        }
        editing?.let { c0 -> CaseEditor(c0, onDone = { editing = null }, onMsg = { msg = it }) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CaseEditor(c0: RepairCase, onDone: () -> Unit, onMsg: (String) -> Unit) {
    var c by remember(c0.id) { mutableStateOf(c0) }
    var consent by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val scans = remember { AppGraph.history.list() }
    Panel("정비 기록") {
        @Composable fun field(label: String, v: String, lines: Int = 1, set: (String) -> Unit) =
            OutlinedTextField(v, set, label = { Text(label) }, modifier = Modifier.fillMaxWidth(), minLines = lines)
        field("고장코드 (쉼표로)", c.codes.joinToString(", ")) { c = c.copy(codes = it.split(',', ' ').map { s -> s.trim().uppercase() }.filter { s -> s.length >= 5 }) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(c.model, { c = c.copy(model = it); AppGraph.settings.vehicleModel = it }, label = { Text("차종 (예: K5 DL3 2.0)") }, singleLine = true, modifier = Modifier.widthIn(min = 200.dp))
            OutlinedTextField(c.mileageKm?.toString() ?: "", { c = c.copy(mileageKm = it.filter(Char::isDigit).toIntOrNull()) }, label = { Text("주행거리 km") }, singleLine = true, modifier = Modifier.widthIn(min = 140.dp))
        }
        field("증상", c.symptoms, 2) { c = c.copy(symptoms = it) }
        field("점검한 것 · 측정값", c.checks, 3) { c = c.copy(checks = it) }
        field("교체·수리한 부품", c.parts, 2) { c = c.copy(parts = it) }
        field("결국 진짜 원인", c.rootCause, 2) { c = c.copy(rootCause = it) }
        DiagnosisReview(c) { c = it }
        Text("수리 전 스캔: ${c.beforeScanId?.let { id -> scans.firstOrNull { it.id == id }?.let { dateFmt.format(Date(it.at)) } } ?: "없음"}  ·  수리 뒤 스캔: ${c.afterScanId?.let { id -> scans.firstOrNull { it.id == id }?.let { dateFmt.format(Date(it.at)) } } ?: "없음"}")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            scans.take(6).forEach { s -> FilterChip(selected = c.afterScanId == s.id, onClick = { c = c.copy(afterScanId = s.id) }, label = { Text("뒤: " + dateFmt.format(Date(s.at))) }) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                scope.launch {
                    val w = withContext(Dispatchers.IO) { runCatching { AppGraph.elm?.let { ObdService(it).readPids(listOfNotNull(Pids.find("warmups"))).firstOrNull()?.value?.toInt() } }.getOrNull() }
                    val before = c.beforeScanId?.let { AppGraph.history.load(it) }; val after = c.afterScanId?.let { AppGraph.history.load(it) }
                    val (ok, why) = RepairCase.verify(c, before, after, w ?: c.afterWarmups)
                    c = c.copy(afterWarmups = w ?: c.afterWarmups, verified = ok); onMsg(why)
                }
            }) { Text("수리 검증 (워밍업 횟수 읽기)") }
            Button(onClick = { AppGraph.saveCase(c); onMsg("저장했어요"); onDone() }) { Text("저장") }
            TextButton(onClick = { AppGraph.deleteCase(c.id); onDone() }) { Text("삭제") }
        }
        if (AppGraph.COMMUNITY_OPEN) {
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(consent, { consent = it }); Text(RepairCase.CONSENT, style = MaterialTheme.typography.bodySmall) }
        Button(enabled = consent && c.codes.isNotEmpty() && c.rootCause.length >= 2 && c.vin11.length >= 3, onClick = {
            scope.launch { val r = withContext(Dispatchers.IO) { runCatching { AppGraph.saveCase(c); AppGraph.communityUpload(c) } }; onMsg(r.getOrElse { it.message ?: "실패" }) }
        }) { Text("커뮤니티에 공유") }
        if (c.vin11.length < 3) Text("차와 연결해 VIN을 읽어야 공유할 수 있어요(앞 11자리만 올라가요)", style = MaterialTheme.typography.bodySmall)
        }
    }
}


/**
 * AI 진단 리뷰: 이 고장을 어떤 AI 가 뭐라고 했는지 보고, 진짜 원인과 비교해 채점해요.
 * AI 가 진단하면서 남긴 기록(같은 차·겹치는 고장코드)을 자동으로 보여 주고, 다른 곳에서 물어본 건 직접 적을 수 있어요.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiagnosisReview(c: RepairCase, set: (RepairCase) -> Unit) {
    val pending by AppGraph.diagnoses.collectAsStateWithLifecycle()
    val candidates = pending.filter { d -> c.diagnoses.none { it.id == d.id } && d.matches(c.vin11, c.codes) }
    var adding by remember { mutableStateOf(false) }
    HorizontalDivider()
    Text("AI 진단 리뷰", style = MaterialTheme.typography.titleSmall)
    Text("AI가 뭐라고 했는지와 실제로 뭐가 문제였는지를 같이 남겨 두면, 어느 AI가 잘 맞히는지 알 수 있어요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    c.diagnoses.forEach { d ->
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${d.model} · ${d.viaLabel}" + (if (d.selfReported) " (모델이 밝힌 이름)" else ""), fontWeight = FontWeight.Bold)
                Text(dateFmt.format(Date(d.at)) + (if (d.codes.isNotEmpty()) " · " + d.codes.joinToString() else ""), style = MaterialTheme.typography.bodySmall)
                if (d.summary.isNotBlank()) Text(d.summary, style = MaterialTheme.typography.bodyMedium)
                d.causes.forEachIndexed { i, cause ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = d.rightRank == i + 1, onClick = { set(c.copy(diagnoses = c.diagnoses.map { if (it.id == d.id) it.copy(rightRank = if (d.rightRank == i + 1) null else i + 1) else it })) })
                        Text("${i + 1}. $cause")
                    }
                }
                if (d.causes.isNotEmpty()) Text("진짜 원인이 후보에 있었다면 그 줄을 눌러 주세요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("이 진단, 맞았나요?", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("hit" to "맞음", "partial" to "일부 맞음", "miss" to "틀림").forEach { (k, l) ->
                        FilterChip(selected = d.verdict == k, onClick = { set(c.copy(diagnoses = c.diagnoses.map { if (it.id == d.id) it.copy(verdict = if (d.verdict == k) null else k) else it })) }, label = { Text(l) })
                    }
                    TextButton(onClick = { set(c.copy(diagnoses = c.diagnoses.filter { it.id != d.id })) }) { Text("빼기") }
                }
                OutlinedTextField(d.note, { v -> set(c.copy(diagnoses = c.diagnoses.map { if (it.id == d.id) it.copy(note = v.take(300)) else it })) },
                    label = { Text("한마디 (예: 코일은 맞았는데 플러그도 같이 갈아야 했음)") }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
    if (candidates.isNotEmpty()) {
        Text("이 고장에 대해 AI가 남긴 진단 ${candidates.size}개", style = MaterialTheme.typography.labelLarge)
        candidates.forEach { d ->
            ListItem(headlineContent = { Text("${d.model} · ${d.viaLabel}") },
                supportingContent = { Text(dateFmt.format(Date(d.at)) + " · " + d.causes.take(3).joinToString(" / "), maxLines = 2) },
                trailingContent = { TextButton(onClick = { set(c.copy(diagnoses = c.diagnoses + d)) }) { Text("붙이기") } })
        }
    }
    if (adding) ManualDiagnosis(c, onAdd = { set(c.copy(diagnoses = c.diagnoses + it)); adding = false }, onCancel = { adding = false })
    else OutlinedButton(onClick = { adding = true }) { Text("다른 곳에서 물어본 AI 진단 직접 적기") }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManualDiagnosis(c: RepairCase, onAdd: (dev.semanti.scan.core.community.AiDiagnosis) -> Unit, onCancel: () -> Unit) {
    var model by remember { mutableStateOf("") }
    var summary by remember { mutableStateOf("") }
    var causes by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("어떤 AI였나요?", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Claude", "ChatGPT", "Gemini", "기타").forEach { m -> FilterChip(selected = model.startsWith(m), onClick = { model = m }, label = { Text(m) }) }
        }
        OutlinedTextField(model, { model = it }, label = { Text("모델 이름 (아는 만큼, 예: Claude Opus 5.5)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(summary, { summary = it }, label = { Text("AI가 한 말 요약") }, minLines = 2, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(causes, { causes = it }, label = { Text("AI가 말한 원인 후보 (한 줄에 하나, 가능성 높은 순)") }, minLines = 3, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = model.isNotBlank() && causes.isNotBlank(), onClick = {
                onAdd(dev.semanti.scan.core.community.AiDiagnosis("dx_${System.currentTimeMillis()}", System.currentTimeMillis(), model.trim().take(60), "manual", false,
                    c.vin11, c.codes, summary.trim(), causes.lines().map { it.trim().trimStart('-', '·', '*', ' ') }.filter { it.isNotEmpty() }.take(8)))
            }) { Text("추가") }
            TextButton(onClick = onCancel) { Text("취소") }
        }
    }
}
