package dev.semanti.scan.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.actuator.ActuatorRunner
import dev.semanti.scan.core.actuator.ActuatorSafety
import dev.semanti.scan.core.actuator.ActuatorTest
import dev.semanti.scan.core.json.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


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
    var paste by rememberSaveable { mutableStateOf("") }
    val ctx = LocalContext.current
    // 이름표(id)가 같으면 새로 넣은 정의로 바꿔요
    fun add(list: List<ActuatorTest>): String { if (list.isEmpty()) error("정의를 찾지 못했어요. 형식을 확인해 주세요"); AppGraph.saveActuators((list + tests).distinctBy { it.id }); return "정의 ${list.size}개를 넣었어요" }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) log = listOf(runCatching {
            val text = ctx.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            add(ActuatorTest.listFrom(Json.parse(text)))
        }.getOrElse { "불러오기 실패: ${it.message}" })
    }
    /** 혼자 일할 때 보닛 앞에서도 언제 작동하는지 알게 */
    fun cue(s: String) { if (dev.semanti.scan.Guiding.voice.value) when (s) { "구동 중" -> dev.semanti.scan.Voice.tell("지금 작동해요. 소리와 움직임을 확인하세요"); "끝" -> dev.semanti.scan.Voice.tell("끝났어요") } }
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
    var allSystems by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    val secs = remember { androidx.compose.runtime.mutableStateMapOf<String, Int>() }
    var pick by remember { mutableStateOf<String?>(null) }
    val lastState = remember { androidx.compose.runtime.mutableStateMapOf<String, String>() }

    class Act(val id: String, val name: String, val sub: String, val cond: String, val max: Int, val blocked: String?, val go: (Int) -> Unit)
    val truck = dev.semanti.scan.core.vehicle.Catalog.isTruck(vehicle)
    val acts = (if (!truck && (focusHex == null || focusHex == "7E0" || allSystems)) ActuatorSafety.MODE08.map { t -> Act("m08_${t.tid}", t.name, "표준 시험 · ${t.note}", "정차 · IG ON", 0, null) { run(t.name) { it.runMode08(t.tid) } } } else emptyList()) +
        (builtIn + tests).filter { focusHex == null || allSystems || it.ecu.equals(focusHex, true) }.map { t ->
            val v = ActuatorSafety.check(t)
            Act(t.id, t.name, listOf(t.group, t.ecu, t.source).filter { it.isNotBlank() }.joinToString(" · "), when (t.engine) { "on" -> "정차 · 시동 ON"; "off" -> "정차 · 엔진 정지"; else -> "정차" }, t.maxSeconds, if (v.ok) null else v.reason) { n -> run(t.name) { it.run(t, n, ::cue) } }
        }
    val cur = acts.firstOrNull { it.id == pick }
    // 끝나면 표의 작동상태 칸에 결과를 남겨요
    androidx.compose.runtime.LaunchedEffect(busy, log) { if (busy == null) acts.firstOrNull { lastState[it.id] == "작동 중" }?.let { lastState[it.id] = if (log.lastOrNull() == "완료") "완료" else "안 됨" } }

    // 화면 분할처럼 좁고 낮은 창은 구동 항목이 먼저 보이게 센서데이터를 접어 두고 시작해요
    val short = shortWindow; val narrowScreen = narrowWindow; var live by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(!(short && narrowScreen)) }
    // 마지막에 무슨 일이 있었는지 표 위에 바로 보여 줘요(자세한 기록은 표 아래)
    val said = log.lastOrNull(); val bad = said != null && listOf("막힘", "실행 안 됨", "불러오기 실패", "형식 오류").any { said.startsWith(it) }
    Column(Modifier.fillMaxSize()) {
        WithLive(live, Modifier.weight(1f).fillMaxWidth()) { m -> val narrow = narrowPane; val stack = stackRows; Column(m.padding(top = if (short) 0.dp else 8.dp)) {
            PaneTitle("강제구동 (${acts.size})" + (if (focusHex != null && !allSystems) " · ${focus?.second}" else "")) {
                if (focusHex != null) TextButton(onClick = { allSystems = !allSystems }) { Text(if (allSystems) "이 시스템만" else "전체 시스템") }
            }
            StatusLine(busy?.let { said ?: it }, said.takeIf { busy == null && bad }?.let { log.takeLast(2).joinToString(" · ") }, said.takeIf { busy == null && !bad })
            if (!stack) TableHead {
                HeadCell("구동 항목", Modifier.weight(1f)); if (!narrow) HeadCell("작동조건", Modifier.width(col(104))); HeadCell("작동시간", Modifier.width(col(64)), TextAlign.Center); HeadCell("작동상태", Modifier.width(col(64)), TextAlign.Center)
            }
            androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(acts.size) { i ->
                    val a = acts[i]; val time = if (a.max > 0) "${secs[a.id] ?: a.max.coerceAtMost(5)}초" else "–"; val state = lastState[a.id]
                    val stateColor = if (state == "안 됨") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    TableRow(i, selected = pick == a.id, minHeight = 48.dp, onClick = { if (busy == null) pick = a.id }) {
                        Column(Modifier.weight(1f).padding(vertical = 4.dp).padding(end = if (stack) 0.dp else 16.dp)) {
                            Text(a.name, style = MaterialTheme.typography.bodyLarge)
                            Text(a.blocked?.let { "실행 불가: $it" } ?: ((if (narrow) a.cond + " · " else "") + a.sub), style = MaterialTheme.typography.bodySmall, color = if (a.blocked != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                            if (stack) Text("작동시간 $time" + (state?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodyMedium, color = if (state != null) stateColor else androidx.compose.ui.graphics.Color.Unspecified)
                        }
                        if (stack) return@TableRow
                        if (!narrow) Text(a.cond, Modifier.width(col(104)), style = MaterialTheme.typography.bodySmall)
                        Text(time, Modifier.width(col(64)), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                        Text(state ?: "–", Modifier.width(col(64)), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = stateColor)
                    }
                }
                item {
                    if (builtIn.isEmpty() && tests.isEmpty()) Text(if (truck) "상용차 제어기에 맞는 구동 정의가 아직 없어요. 승용차용 정의는 제어기 주소가 달라서 보내지 않아요." else "이 차종에 맞는 제조사 구동 정의가 아직 없어요. 앱에 든 공개 정의는 쏘울 EV · 니로 EV(DE) · 코나 일렉트릭(OS) · 아이오닉 일렉트릭(2019~)의 등화·열선뿐이에요. 확인된 정의(JSON)는 '정의 넣기'로 추가할 수 있어요.",
                        Modifier.padding(horizontal = sidePad, vertical = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    log.forEach { Text("· $it", Modifier.padding(horizontal = sidePad, vertical = 1.dp), style = MaterialTheme.typography.bodySmall) }
                }
            }
        } }
        val n = cur?.let { secs[it.id] ?: it.max.coerceAtMost(5) } ?: 0
        FunctionKeys(listOf(
            FKey(if (busy != null) "작동 중" else "시작", Icons.Outlined.PlayArrow, enabled = cur != null && cur.blocked == null && busy == null, hold = true) { cur?.let { lastState[it.id] = "작동 중"; it.go(n) } },
            FKey("시간 −", Icons.Outlined.Remove, enabled = cur != null && cur.max > 0 && n > 1 && busy == null) { cur?.let { secs[it.id] = n - 1 } },
            FKey("시간 +", Icons.Outlined.Add, enabled = cur != null && n < cur.max && busy == null) { cur?.let { secs[it.id] = n + 1 } },
            FKey("센서데이터", Icons.AutoMirrored.Outlined.ShowChart, selected = live) { live = !live },
            FKey("주의사항", Icons.Outlined.Info) { info = true },
        ), listOfNotNull(
            FKey("정의 넣기", Icons.Outlined.FileOpen) { importing = true },
            cur?.takeIf { c -> tests.any { it.id == c.id } }?.let { c -> FKey("고른 정의 지우기", Icons.Outlined.DeleteOutline) { AppGraph.saveActuators(tests.filter { it.id != c.id }); pick = null } },
        ))
    }
    if (info) AlertDialog(onDismissRequest = { info = false }, title = { Text("강제구동 주의사항") }, confirmButton = { TextButton(onClick = { info = false }) { Text("확인") } },
        text = { Text("정차한 상태에서만 실행돼요. '시작'은 길게 눌러야 하고, 정해진 시간이 지나면(오류가 나도) ECU 에 제어권을 자동으로 돌려줘요. 에어백 계통은 막혀 있고, 보안 접근이 필요한 항목은 지원하지 않아요." +
            if (builtIn.isNotEmpty()) "\n\n앱에 든 정의(${dev.semanti.scan.core.actuator.PublicActuators.SOURCE})는 국내 사양에서 아직 확인하지 못했어요. 처음엔 짧게 눌러 보세요." else "") })
    if (importing) AlertDialog(onDismissRequest = { importing = false }, properties = STAY, title = { Text("구동 정의 넣기") },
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
            log = listOf(runCatching { add(ActuatorTest.listFrom(Json.parse(paste))).also { paste = "" } }.getOrElse { "형식 오류: ${it.message}" }); importing = false
        }) { Text("추가") } }, dismissButton = { TextButton(onClick = { importing = false }) { Text("닫기") } })
}
