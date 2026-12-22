package dev.semanti.scan.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.Icons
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
    // 시스템 안에서 들어왔으면 그 제어기의 구동 항목만 보여요
    val place by Ui.place.collectAsStateWithLifecycle(); val focus = place.system
    val focusHex = focus?.first?.let { "%03X".format(it) }
    val narrow = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600
    var allSystems by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    val secs = remember { androidx.compose.runtime.mutableStateMapOf<String, Int>() }
    var pick by remember { mutableStateOf<String?>(null) }
    val lastState = remember { androidx.compose.runtime.mutableStateMapOf<String, String>() }

    class Act(val id: String, val name: String, val sub: String, val cond: String, val max: Int, val blocked: String?, val go: (Int) -> Unit)
    val acts = (if (focusHex == null || focusHex == "7E0" || allSystems) ActuatorSafety.MODE08.map { t -> Act("m08_${t.tid}", t.name, "표준 시험 · ${t.note}", "정차 · IG ON", 0, null) { run(t.name) { it.runMode08(t.tid) } } } else emptyList()) +
        (builtIn + tests).filter { focusHex == null || allSystems || it.ecu.equals(focusHex, true) }.map { t ->
            val v = ActuatorSafety.check(t)
            Act(t.id, t.name, listOf(t.group, t.ecu, t.source).filter { it.isNotBlank() }.joinToString(" · "), when (t.engine) { "on" -> "정차 · 시동 ON"; "off" -> "정차 · 엔진 정지"; else -> "정차" }, t.maxSeconds, if (v.ok) null else v.reason) { n -> run(t.name) { it.run(t, n) } }
        }
    val cur = acts.firstOrNull { it.id == pick }
    // 끝나면 표의 작동상태 칸에 결과를 남겨요
    androidx.compose.runtime.LaunchedEffect(busy, log) { if (busy == null) acts.firstOrNull { lastState[it.id] == "작동 중" }?.let { lastState[it.id] = if (log.lastOrNull() == "완료") "완료" else "안 됨" } }

    Column(Modifier.fillMaxSize()) {
        LiveMiniTable(Modifier.weight(0.42f).fillMaxWidth())
        PaneTitle("강제구동 (${acts.size})" + (if (focusHex != null && !allSystems) " · ${focus?.second}" else "")) {
            if (focusHex != null) TextButton(onClick = { allSystems = !allSystems }) { Text(if (allSystems) "이 시스템만" else "전체 시스템") }
        }
        TableHead {
            HeadCell("구동 항목", Modifier.weight(1f)); if (!narrow) HeadCell("작동조건", Modifier.width(104.dp)); HeadCell("작동시간", Modifier.width(64.dp), androidx.compose.ui.text.style.TextAlign.Center); HeadCell("작동상태", Modifier.width(64.dp), androidx.compose.ui.text.style.TextAlign.Center)
        }
        androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(0.58f).fillMaxWidth()) {
            items(acts.size) { i ->
                val a = acts[i]
                TableRow(i, selected = pick == a.id, minHeight = 48.dp, onClick = { if (busy == null) pick = a.id }) {
                    Column(Modifier.weight(1f)) {
                        Text(a.name, style = MaterialTheme.typography.bodyLarge)
                        Text(a.blocked?.let { "실행 불가: $it" } ?: ((if (narrow) a.cond + " · " else "") + a.sub), style = MaterialTheme.typography.bodySmall, color = if (a.blocked != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (narrow) 4 else 2)
                    }
                    if (!narrow) Text(a.cond, Modifier.width(104.dp), style = MaterialTheme.typography.bodySmall)
                    Text(if (a.max > 0) "${secs[a.id] ?: a.max.coerceAtMost(5)}초" else "–", Modifier.width(64.dp), style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Text(lastState[a.id] ?: "–", Modifier.width(64.dp), style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = when (lastState[a.id]) { "안 됨" -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.primary })
                }
            }
            item {
                if (builtIn.isEmpty() && tests.isEmpty()) Text("이 차종에 맞는 제조사 구동 정의가 아직 없어요. 앱에 든 공개 정의는 쏘울 EV · 니로 EV(DE) · 코나 일렉트릭(OS) · 아이오닉 일렉트릭(2019~)의 등화·열선뿐이에요. 확인된 정의(JSON)는 '정의 넣기'로 추가할 수 있어요.",
                    Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                log.forEach { Text("· $it", Modifier.padding(horizontal = 12.dp, vertical = 1.dp), style = MaterialTheme.typography.bodySmall) }
            }
        }
        val n = cur?.let { secs[it.id] ?: it.max.coerceAtMost(5) } ?: 0
        FunctionKeys(listOf(
            FKey(if (busy != null) "작동 중" else "시작", Icons.Outlined.PlayArrow, enabled = cur != null && cur.blocked == null && busy == null, hold = true) { cur?.let { lastState[it.id] = "작동 중"; it.go(n) } },
            FKey("시간 −", Icons.Outlined.Remove, enabled = cur != null && cur.max > 0 && n > 1 && busy == null) { cur?.let { secs[it.id] = n - 1 } },
            FKey("시간 +", Icons.Outlined.Add, enabled = cur != null && n < cur.max && busy == null) { cur?.let { secs[it.id] = n + 1 } },
            FKey("정의 넣기", Icons.Outlined.FileOpen) { importing = true },
            FKey("주의사항", Icons.Outlined.Info) { info = true },
        ), listOfNotNull(
            cur?.takeIf { c -> tests.any { it.id == c.id } }?.let { c -> FKey("고른 정의 지우기", Icons.Outlined.DeleteOutline) { AppGraph.saveActuators(tests.filter { it.id != c.id }); pick = null } },
        ))
    }
    if (info) AlertDialog(onDismissRequest = { info = false }, title = { Text("강제구동 주의사항") }, confirmButton = { TextButton(onClick = { info = false }) { Text("확인") } },
        text = { Text("정차한 상태에서만 실행돼요. '시작'은 길게 눌러야 하고, 정해진 시간이 지나면(오류가 나도) ECU 에 제어권을 자동으로 돌려줘요. 에어백 계통은 막혀 있고, 보안 접근이 필요한 항목은 지원하지 않아요." +
            if (builtIn.isNotEmpty()) "\n\n앱에 든 정의(${dev.semanti.scan.core.actuator.PublicActuators.SOURCE})는 국내 사양에서 아직 확인하지 못했어요. 처음엔 짧게 눌러 보세요." else "") })
    if (importing) AlertDialog(onDismissRequest = { importing = false }, title = { Text("구동 정의 넣기") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("직접 확인했거나 공개 라이선스로 공유된 정의만 쓰세요.", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { importing = false; importer.launch(arrayOf("application/json", "text/*")) }) { Text("JSON 파일 불러오기") }
                OutlinedTextField(paste, { paste = it }, label = { Text("또는 정의 JSON 붙여넣기") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
                Text("형식: {\"tests\":[{\"id\":\"fan_low\",\"name\":\"냉각팬 저속\",\"group\":\"냉각\",\"ecu\":\"7E0\",\"control\":\"2F<DID>03<값>\",\"release\":\"2F<DID>00\",\"maxSeconds\":5,\"engine\":\"off\",\"source\":\"출처\"}]}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(enabled = paste.isNotBlank(), onClick = {
            log = listOf(runCatching { val list = ActuatorTest.listFrom(Json.parse(paste)); AppGraph.saveActuators((tests + list).distinctBy { it.id }); paste = ""; "정의 ${list.size}개 추가" }.getOrElse { "형식 오류: ${it.message}" }); importing = false
        }) { Text("추가") } }, dismissButton = { TextButton(onClick = { importing = false }) { Text("닫기") } })
}
