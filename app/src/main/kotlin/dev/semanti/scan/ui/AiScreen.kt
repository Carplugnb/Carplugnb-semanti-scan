package dev.semanti.scan.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Splitscreen
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.ApprovalCenter
import dev.semanti.scan.ClaudeLauncher
import dev.semanti.scan.ai.AiEngine
import dev.semanti.scan.ai.LocalAgent
import dev.semanti.scan.ai.LocalModels
import dev.semanti.scan.bridge.BridgeService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

/** 어떤 AI 를 쓸지 고르고 준비하는 칸(환경설정 › AI). 진단 화면의 'AI 바꾸기'도 여기로 와요 */
@Composable
fun AiPane(activity: MainActivity) {
    val s = AppGraph.settings; val ctx = LocalContext.current
    var mode by remember { mutableStateOf(s.aiMode) }; var backend by remember { mutableStateOf(s.aiBackend) }; var tick by remember { mutableIntStateOf(0) }
    val dl by LocalModels.download.collectAsStateWithLifecycle(); val bridge by AppGraph.bridge.collectAsStateWithLifecycle()
    val ready = remember(mode, backend, tick, dl?.finished) { AiEngine.current(ctx) }
    val linked = mode == "claude_app" && s.bridgeUrl.isNotEmpty() && s.mcpSecret.isNotEmpty()
    ToolPage(keys = listOfNotNull(
        FKey("AI 진단", Icons.Outlined.SmartToy) { Ui.openAi() },
        if (mode == "claude_app") FKey("Claude 옆에 띄우기", Icons.Outlined.Splitscreen) { ClaudeLauncher.open(activity) } else null,
        if (linked) FKey("커넥터 주소 복사", Icons.Outlined.ContentCopy) { copySecret(ctx, "MCP", s.bridgeUrl.trimEnd('/') + "/mcp/" + s.mcpSecret) } else null,
    )) {
        Note("원인 순서는 앱의 정비 규칙이 정하고, 여기서 고른 AI 가 소견과 질문 답을 맡아요. 안 골라도 진단은 돼요.")
        AiPicker(mode, backend) { m, b -> b?.let { s.aiBackend = it; backend = it }; mode = m; s.aiMode = m }
        when {
            mode == "claude_app" -> {
                Note("켜 두면 Claude 가 시킨 일의 결과(고장코드, 센서값, 차종과 연식)가 내 Cloudflare 계정을 거쳐 Anthropic(미국)으로 가요. 차대번호 뒤 6자리와 차량번호는 가리고 보내요. 끄면 아무것도 가지 않아요.")
                PaneTitle("Claude 앱 연결") { Switch(bridge.running, { on -> if (on) BridgeService.start(activity) else BridgeService.stop(activity) }, enabled = linked) }
                KvRow(0, "상태", if (!linked) "연결 설정이 아직이에요" else bridge.detail.ifEmpty { if (bridge.running) "켜짐" else "꺼짐" })
                var open by remember { mutableStateOf(!linked) }
                if (open) { Block { BridgeSetupPanel() }; ManualLink() } else TextButton(onClick = { open = true }, modifier = Modifier.padding(horizontal = 4.dp)) { Text("연결 설정 다시 하기") }
                ActivityTable()
            }
            mode == "in_app" -> {
                ready?.let { KvRow(0, "준비됨", it.label, note = when (it.smart) { 1 -> "가벼운 모델이라 짧은 질문만 맡겨요. 원인 순서와 설명은 앱 규칙이 해요"; 2 -> "읽은 값과 정비 지식을 보고 질문에 답하고 손님 설명을 써요"
                    3 -> "질문 답에 더해, 근거를 보고 원인 순서를 검토한 소견까지 써요"; else -> "도구를 직접 써서 차를 더 읽고, 원인 순서를 검토해요" }) }
                when (backend) { "local" -> LocalModelTable(); "openai" -> HomeServer { tick++ }; else -> ApiKey(ready != null) { tick++ } }
            }
        }
    }
}

/** 쓸 AI 고르기: 한 줄에 하나, 고른 줄은 강조 */
@Composable
private fun AiPicker(mode: String, backend: String, onPick: (String, String?) -> Unit) {
    val ctx = LocalContext.current; val ram = remember { LocalModels.ramGb(ctx) }; val rec = remember { LocalModels.recommended(ctx) }
    class C(val m: String, val b: String?, val title: String, val body: String, val on: Boolean = true)
    val list = listOf(
        C("claude_app", null, "Claude 앱", "가장 똑똑해요. 평소 쓰는 Claude 앱이 이 기기의 진단기를 직접 써요 · 인터넷과 처음 한 번 연결 설정이 필요해요"),
        C("in_app", "local", "기기 안 AI", if (rec != null) "인터넷 없이 돼요 · 이 기기(램 %.0fGB)에는 %s · 처음 한 번 %.1fGB 를 받아요".format(ram, rec.name, rec.sizeMb / 1024.0) else if (!LocalModels.supported) "이 기기는 32비트라 기기 안 AI 를 못 써요" else "이 기기는 램이 %.0fGB 라 돌리기 어려워요".format(ram), rec != null),
        C("in_app", "anthropic", "Claude API", "API 키를 넣으면 앱 안에서 Claude 가 바로 답해요 · 키 사용료가 따로 나가요"),
        C("in_app", "openai", "집 컴퓨터 AI", "같은 와이파이의 컴퓨터에서 도는 큰 공개 모델(Qwen4 35B 등)에 붙어요 · 컴퓨터 램 24GB 이상"),
        C("", null, "AI 안 쓰기", "정비 규칙만으로 진단해요"),
    )
    val stack = stackRows; TableHead { HeadCell("쓸 AI", Modifier.width(col(120))); if (!stack) HeadCell("설명", Modifier.weight(1f)) }
    list.forEachIndexed { i, c -> val sel = mode == c.m && (c.b == null || backend == c.b)
        TableRow(i, selected = sel, minHeight = 56.dp, onClick = if (c.on) ({ if (c.b == "local" && AppGraph.settings.localModel.isEmpty() && rec != null) AppGraph.settings.localModel = rec.id; onPick(c.m, c.b) }) else null) {
            val name: @Composable (Modifier) -> Unit = { m -> Text(c.title, m, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = if (c.on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant) }
            val body: @Composable (Modifier) -> Unit = { m -> Text(c.body, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (stack) Column(Modifier.weight(1f)) { name(Modifier); body(Modifier) } else { name(Modifier.width(col(120)).padding(end = 8.dp)); body(Modifier.weight(1f)) }
            if (sel) Text("사용 중", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        } }
}

/** 기기 안 모델: 램으로 추천, 받기·고르기·지우기 */
@Composable
private fun LocalModelTable() {
    val ctx = LocalContext.current; val dl by LocalModels.download.collectAsStateWithLifecycle(); val rec = remember { LocalModels.recommended(ctx) }; val ram = remember { LocalModels.ramGb(ctx) + 0.5 }
    var selected by remember(dl?.finished) { mutableStateOf(AppGraph.settings.localModel) }; var tick by remember { mutableIntStateOf(0) }; var bye by remember { mutableStateOf<LocalModels.Model?>(null) }
    bye?.let { m -> AlertDialog(onDismissRequest = { bye = null }, title = { Text("모델을 지울까요?") }, text = { Text("${m.name} 파일 %.1fGB 를 지워요. 다시 쓰려면 처음부터 새로 받아야 해요.".format(m.sizeMb / 1024.0)) },
        confirmButton = { TextButton(onClick = { bye = null; LocalModels.delete(ctx, m); selected = AppGraph.settings.localModel; tick++ }) { Text("지우기") } }, dismissButton = { TextButton(onClick = { bye = null }) { Text("취소") } }) }
    TableHead { HeadCell("모델 · 남은 저장공간 %.1fGB".format(remember(tick, dl?.finished) { LocalModels.freeGb(ctx) }), Modifier.weight(1f)); HeadCell("", Modifier.width(col(92))) }
    LocalModels.CATALOG.forEachIndexed { i, m ->
        val ready = remember(tick, dl) { LocalModels.isReady(ctx, m) }; val mine = dl?.takeIf { it.id == m.id }; val getting = mine != null && !mine.finished && mine.error == null; val using = ready && selected == m.id
        TableRow(i, selected = using, minHeight = 60.dp) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(m.name + if (m == rec) " · 추천" else "", fontWeight = FontWeight.Medium)
                Text("%.1fGB · 램 %dGB 이상 · %s".format(m.sizeMb / 1024.0, m.minRamGb, m.note), style = MaterialTheme.typography.bodySmall, color = if (ram < m.minRamGb) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                if (mine?.error != null) Text("멈췄어요: ${mine.error} (다시 누르면 이어받아요)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                if (getting) { LinearProgressIndicator(progress = { if (mine!!.total > 0) mine.done.toFloat() / mine.total else 0f }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    Text(when { mine!!.total == 1L -> "다 받았어요. 원본과 같은 파일인지 확인하는 중…"; mine.total > 0 -> "%d%% · %.1f / %.1f GB · 다른 화면으로 가도 계속 받아요".format(mine.done * 100 / mine.total, mine.done / 1e9, mine.total / 1e9); else -> "연결하는 중…" }, style = MaterialTheme.typography.bodySmall) }
            }
            Column(Modifier.width(col(92))) { when {
                ready -> { if (using) Text("사용 중", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) else TextButton(onClick = { AppGraph.settings.localModel = m.id; selected = m.id; LocalAgent.drop() }) { Text("쓰기") }
                    TextButton(onClick = { bye = m }) { Text("지우기") } }
                getting -> TextButton(onClick = { LocalModels.cancel() }) { Text("멈춤") }
                else -> TextButton(enabled = dl == null || dl?.finished == true || dl?.error != null, onClick = { AppGraph.settings.localModel = m.id; LocalModels.start(ctx, m) }) { Text("받기") }
            } }
        }
    }
    Note("와이파이에서 받으세요. 모델은 이 기기 안에서만 돌아서 차 정보가 밖으로 나가지 않아요. Google Gemma 4 · Alibaba Qwen (Apache-2.0), Hugging Face 에서 받아요.")
}

@Composable
private fun HomeServer(onSaved: () -> Unit) {
    val s = AppGraph.settings; val ctx = LocalContext.current; var saved by remember { mutableStateOf<String?>(null) }
    var url by remember { mutableStateOf(s.aiBaseUrl.takeIf { it.contains(":8080") || (it.startsWith("http") && !s.aiModel.startsWith("claude")) } ?: "http://192.168.0.2:8080") }; var model by remember { mutableStateOf(s.aiModel.takeIf { !it.startsWith("claude") } ?: "qwen4-35b-a3b") }
    PaneTitle("집 컴퓨터에 AI 서버 켜기")
    Block {
        Text("1. 컴퓨터에 llama.cpp 를 설치해요.\n2. 아래 명령을 컴퓨터에서 실행해요(처음에 약 32GB 를 받아요).\n3. 컴퓨터의 와이파이 주소를 '서버 주소'에 넣어요.", style = MaterialTheme.typography.bodyMedium)
        Text(QWEN4_CMD, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        OutlinedButton(onClick = { ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("cmd", QWEN4_CMD)) }) { Text("명령 복사") }
        OutlinedTextField(url, { url = it }, label = { Text("서버 주소") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(model, { model = it }, label = { Text("모델 이름") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        androidx.compose.material3.Button(enabled = url.startsWith("http"), onClick = { s.aiBaseUrl = url.trim(); s.aiModel = model.trim().ifEmpty { "qwen4-35b-a3b" }; saved = "저장했어요"; onSaved() }) { Text("저장") }
        saved?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        Text("Ollama 나 LM Studio 처럼 OpenAI 호환 서버면 다른 모델도 돼요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ApiKey(has: Boolean, onSaved: () -> Unit) {
    val s = AppGraph.settings; var key by remember { mutableStateOf("") }; var model by remember { mutableStateOf(s.aiModel.takeIf { it.startsWith("claude") } ?: "claude-sonnet-5-6") }
    PaneTitle("Claude API")
    Block {
        Text(if (has) "키가 저장돼 있어요. 바꾸려면 새 키를 넣으세요." else "console.anthropic.com 에서 만든 키를 붙여 넣으세요. 키는 이 기기에만 저장돼요.", style = MaterialTheme.typography.bodyMedium)
        Text("물어볼 때마다 질문, 고른 사진, 차에서 읽은 값, 차종과 연식, 차대번호 앞 11자리가 Anthropic(미국)으로 가요. 차대번호 뒤 6자리와 차량번호는 가리고 보내요. 사진은 가리지 않아요. 얼마나 보관하는지는 Anthropic 의 약관을 따라요.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(key, { key = it.trim() }, label = { Text("API 키") }, singleLine = true, modifier = Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation())
        OutlinedTextField(model, { model = it.trim() }, label = { Text("모델") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Line { androidx.compose.material3.Button(enabled = (key.length > 20 || has) && model.startsWith("claude"), onClick = { if (key.isNotBlank()) s.apiKey = key; s.aiModel = model; key = ""; onSaved() }) { Text("저장") }
            if (has) TextButton(onClick = { s.apiKey = ""; onSaved() }) { Text("키 지우기") } }
    }
}

/** 이미 만든 값이 있을 때 직접 넣는 칸 */
@Composable
private fun ManualLink() {
    val s = AppGraph.settings; var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = !open }, modifier = Modifier.padding(horizontal = 4.dp)) { Text(if (open) "직접 넣기 접기" else "이미 만든 값이 있으면 직접 넣기") }
    if (open) Block {
        @Composable fun f(l: String, v0: String, hide: Boolean, save: (String) -> Unit) { var v by remember { mutableStateOf(v0) }; OutlinedTextField(v, { v = it; save(it.trim()) }, label = { Text(l) }, singleLine = true, modifier = Modifier.fillMaxWidth(), visualTransformation = if (hide) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None) }
        f("다리 주소 (https://…workers.dev)", s.bridgeUrl, false) { s.bridgeUrl = it }; f("폰 토큰 (PHONE_TOKEN)", s.phoneToken, true) { s.phoneToken = it }; f("커넥터 비밀값 (MCP_SECRET)", s.mcpSecret, true) { s.mcpSecret = it }
    }
}

/** Claude 가 이 앱의 진단기로 한 일 */
@Composable
private fun ActivityTable() {
    val items by AppGraph.activity.collectAsStateWithLifecycle(); val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.KOREA) }
    TableHead { HeadCell("Claude 가 한 일", Modifier.weight(1f)); HeadCell("결과", Modifier.width(col(48))) }
    if (items.isEmpty()) EmptyBody("아직 없어요", "연결한 뒤 Claude 앱에서 \"차 전체 진단해 줘\"처럼 말해 보세요")
    items.take(50).forEachIndexed { i, a -> TableRow(i) {
        Column(Modifier.weight(1f)) { Text(a.title, fontWeight = FontWeight.Medium); Text(fmt.format(Date(a.at)) + " · " + (if (a.summary.trimStart().take(1) in setOf("{", "[")) "%.1f초 걸림".format(a.ms / 1000.0) else a.summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2) }
        Text(when { a.blocked -> "막음"; a.ok -> "완료"; else -> "실패" }, Modifier.width(col(48)), style = MaterialTheme.typography.labelLarge, color = if (a.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
    } }
}

/** AI 가 승인이 필요한 일을 하려고 할 때: 어느 화면에서든 떠요. 길게 눌러야 허용돼요 */
@Composable
fun ApprovalOverlay() {
    val p by ApprovalCenter.current.collectAsStateWithLifecycle()
    val pending = p ?: return
    var left by remember(pending.id) { mutableStateOf(((pending.deadline - System.currentTimeMillis()) / 1000).toInt()) }
    LaunchedEffect(pending.id) { while (left > 0) { delay(1000); left = ((pending.deadline - System.currentTimeMillis()) / 1000).toInt() } }
    AlertDialog(onDismissRequest = {}, properties = DialogProperties(dismissOnClickOutside = false, dismissOnBackPress = false),
        title = { Text("AI 가 승인을 기다려요 · ${left.coerceAtLeast(0)}초") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(pending.title, style = MaterialTheme.typography.titleLarge); Text(pending.detail, style = MaterialTheme.typography.bodyLarge)
            if (pending.checks.isNotEmpty()) Text(pending.checks.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            HoldButton("길게 눌러 허용", Modifier.fillMaxWidth()) { ApprovalCenter.resolve(pending.id, true) }
        } }, confirmButton = { OutlinedButton(onClick = { ApprovalCenter.resolve(pending.id, false) }) { Text("거부") } })
}

/** 집 컴퓨터용 Qwen4-35B-A3B 실행 명령(llama.cpp, 도구 호출용 --jinja) */
private const val QWEN4_CMD = "llama-server -hf unsloth/Qwen4-35B-A3B-GGUF:UD-IQ4_XS --jinja --reasoning off -c 32768 --host 0.0.0.0 --port 8080"
