package dev.semanti.scan.ui

import kotlinx.coroutines.flow.update
import androidx.compose.foundation.layout.size
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Splitscreen
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.ApprovalCenter
import dev.semanti.scan.ClaudeLauncher
import dev.semanti.scan.Http
import dev.semanti.scan.bridge.BridgeService
import dev.semanti.scan.core.agent.AgentLoop
import dev.semanti.scan.core.agent.AnthropicBackend
import dev.semanti.scan.core.agent.OpenAiCompatBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** AI 탭: 진단 화면이 먼저고, 어떤 AI 를 쓸지는 'AI 바꾸기' 안에 있어요 */
@Composable
fun AiScreen(activity: MainActivity) {
    val place by Ui.place.collectAsStateWithLifecycle()
    if (place.tool == "setup") AiSetupScreen(activity) else DiagScreen(activity)
}

/** 어떤 AI 를 쓸지 고르고 준비하는 화면 */
@Composable
fun AiSetupScreen(activity: MainActivity) {
    val s = AppGraph.settings
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var mode by remember { mutableStateOf(s.aiMode) }
    var backend by remember { mutableStateOf(s.aiBackend) }
    var tick by remember { mutableStateOf(0) }
    val dl by dev.semanti.scan.ai.LocalModels.download.collectAsStateWithLifecycle()
    fun choose(m: String, b: String?) { b?.let { s.aiBackend = it; backend = it }; mode = m; s.aiMode = m }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > 840.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("진단 순위는 앱의 정비 규칙이 정하고, 여기서 고른 AI 가 소견과 질문 답을 맡아요. AI 를 안 골라도 진단은 돼요.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            AiPicker(mode, backend) { m, b -> choose(m, b) }
            when {
                mode == "claude_app" -> if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { Column(Modifier.weight(1f)) { BridgeCard(activity) }; Column(Modifier.weight(1f)) { ActivityList() } } else { BridgeCard(activity); ActivityList() }
                mode == "in_app" -> androidx.compose.runtime.key(backend, tick, dl?.finished) {
                    val ready = dev.semanti.scan.ai.AiEngine.current(ctx)
                    if (ready == null) InAppSetup { tick++ } else {
                        Text("준비됐어요 · ${ready.label}", style = MaterialTheme.typography.titleMedium)
                        Text(when (ready.smart) { 1 -> "가벼운 모델이라 짧은 질문만 맡겨요. 원인 순위와 설명은 앱 규칙이 해요."; 2 -> "읽은 값과 정비 지식을 보고 질문에 답하고, 손님 설명을 써 줘요. 원인 순위는 앱 규칙이 정해요."; 3 -> "질문 답에 더해, 원인 후보를 직접 골라 소견을 내요."; else -> "도구를 직접 써서 더 읽어 보고, 순위에 이견도 내요." }, style = MaterialTheme.typography.bodyLarge)
                        Button(onClick = { Ui.back() }) { Text("진단으로 돌아가기") }
                        if (backend == "local") LocalModelPanel() else if (backend == "anthropic") OutlinedButton(onClick = { s.apiKey = ""; tick++ }) { Text("API 키 바꾸기") } else OutlinedButton(onClick = { s.aiModel = "claude-sonnet-5-5"; tick++ }) { Text("서버 바꾸기") }
                    }
                }
            }
        }
    }
}

/** 쓸 AI 고르기: 한 줄에 하나, 고른 줄은 강조 */
@Composable
private fun AiPicker(mode: String, backend: String, onPick: (String, String?) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val ram = remember { dev.semanti.scan.ai.LocalModels.ramGb(ctx) }
    val rec = remember { dev.semanti.scan.ai.LocalModels.recommended(ctx) }
    data class C(val m: String, val b: String?, val title: String, val body: String, val on: Boolean = true)
    val list = listOf(
        C("claude_app", null, "Claude 앱", "가장 똑똑해요. 평소 쓰는 Claude 앱이 이 태블릿의 진단기를 직접 써요 · 인터넷과 처음 한 번 연결 설정이 필요해요"),
        C("in_app", "local", "태블릿 안 AI", if (rec != null) "인터넷 없이 돼요 · 이 기기(램 %.0fGB)에는 %s · 처음 한 번 %.1fGB 를 받아요".format(ram, rec.name, rec.sizeMb / 1024.0) else "이 기기는 램이 %.0fGB 라 돌리기 어려워요".format(ram), rec != null),
        C("in_app", "anthropic", "Claude API", "API 키를 넣으면 앱 안에서 Claude 가 바로 답해요 · 키 사용료가 따로 나가요"),
        C("in_app", "openai", "집 컴퓨터 AI", "같은 와이파이의 컴퓨터에서 도는 큰 공개 모델(Qwen4 35B 등)에 붙어요 · 컴퓨터 램 24GB 이상"),
        C("", null, "AI 안 쓰기", "정비 규칙만으로 진단해요"),
    )
    Column {
        TableHead { HeadCell("쓸 AI", Modifier.width(120.dp)); HeadCell("설명", Modifier.weight(1f)) }
        list.forEachIndexed { i, c ->
            val sel = mode == c.m && (c.b == null || backend == c.b)
            TableRow(i, selected = sel, minHeight = 56.dp, onClick = if (c.on) ({ if (c.b == "local" && AppGraph.settings.localModel.isEmpty() && rec != null) AppGraph.settings.localModel = rec.id; onPick(c.m, c.b) }) else null) {
                Text(c.title, Modifier.width(120.dp).padding(end = 8.dp), style = MaterialTheme.typography.bodyLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = if (c.on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
                Text(c.body, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (sel) Text("사용 중", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/** Claude 가 승인이 필요한 일을 하려고 할 때: 어느 화면에서든 떠요. 길게 눌러야 허용돼요 */
@Composable
fun ApprovalOverlay() {
    val p by ApprovalCenter.current.collectAsStateWithLifecycle()
    val pending = p ?: return
    var left by remember(pending.id) { mutableStateOf(((pending.deadline - System.currentTimeMillis()) / 1000).toInt()) }
    LaunchedEffect(pending.id) { while (left > 0) { delay(1000); left = ((pending.deadline - System.currentTimeMillis()) / 1000).toInt() } }
    androidx.compose.material3.AlertDialog(onDismissRequest = {}, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false, dismissOnBackPress = false),
        title = { Text("Claude 가 승인을 기다려요 · ${left.coerceAtLeast(0)}초") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(pending.title, style = MaterialTheme.typography.titleLarge); Text(pending.detail, style = MaterialTheme.typography.bodyLarge)
            if (pending.checks.isNotEmpty()) Text(pending.checks.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            HoldButton("길게 눌러 허용", Modifier.fillMaxWidth()) { ApprovalCenter.resolve(pending.id, true) }
        } }, confirmButton = { OutlinedButton(onClick = { ApprovalCenter.resolve(pending.id, false) }) { Text("거부") } })
}

@Composable
private fun BridgeCard(activity: MainActivity) {
    val b by AppGraph.bridge.collectAsStateWithLifecycle()
    val s = AppGraph.settings
    val mcpUrl = s.bridgeUrl.trimEnd('/') + "/mcp/" + s.mcpSecret
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("다리 (MCP)", style = MaterialTheme.typography.titleMedium)
                    Text(b.detail.ifEmpty { "꺼짐" }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = b.running, onCheckedChange = { on -> if (on) BridgeService.start(activity) else BridgeService.stop(activity) })
            }
            if (s.bridgeUrl.isNotEmpty() && s.mcpSecret.isNotEmpty()) {
                Text("Claude 커넥터 주소", style = MaterialTheme.typography.labelLarge)
                Text(mcpUrl.replace(s.mcpSecret, "••••" + s.mcpSecret.takeLast(4)), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = {
                    activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("MCP", mcpUrl))
                }) { Text("주소 복사") }
            } else Text("환경설정 › AI 에서 주소·토큰을 넣어 주세요", style = MaterialTheme.typography.bodyMedium)
            Button(onClick = { ClaudeLauncher.open(activity) }) { Icon(Icons.Outlined.Splitscreen, null); Spacer(Modifier.width(8.dp)); Text("Claude 옆에 띄우기") }
        }
    }
}

@Composable
private fun ActivityList() {
    val items by AppGraph.activity.collectAsStateWithLifecycle()
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.KOREA) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Text("AI 활동 기록", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp, top = 16.dp))
        if (items.isEmpty()) Text("아직 없어요. Claude 앱에서 \"차 전체 스캔해 줘\"처럼 말해 보세요.", modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
        items.take(50).forEach { a ->
            ListItem(
                overlineContent = { Text(fmt.format(Date(a.at)) + " · ${a.ms}ms") },
                headlineContent = { Text(a.title) },
                supportingContent = { Text(a.summary, maxLines = 2) },
                trailingContent = { Text(when { a.blocked -> "막음"; a.ok -> "완료"; else -> "실패" }, color = if (a.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) },
            )
        }
    }
}

/** 앱 안 AI 준비: 고른 방식에 필요한 것만 한 화면에 */
@Composable
private fun InAppSetup(onSaved: () -> Unit) {
    val s = AppGraph.settings
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (s.aiBackend) {
            "local" -> {
                val dl by dev.semanti.scan.ai.LocalModels.download.collectAsStateWithLifecycle()
                val m = dev.semanti.scan.ai.LocalModels.byId(s.localModel) ?: dev.semanti.scan.ai.LocalModels.recommended(ctx)
                var more by remember { mutableStateOf(false) }
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (m == null) { Text("이 기기는 램이 작아서 태블릿 안 AI 를 돌리기 어려워요. 위에서 Claude 앱을 골라 주세요."); return@Column }
                        Text("한 번만 받으면 돼요", style = MaterialTheme.typography.titleLarge)
                        Text("${m.name} · %.1fGB · ${m.note}".format(m.sizeMb / 1024.0), style = MaterialTheme.typography.bodyLarge)
                        Text("와이파이에서 받으세요. 받는 동안 다른 화면으로 가도 계속 받아요.", style = MaterialTheme.typography.bodyMedium)
                        val mine = dl?.takeIf { it.id == m.id }
                        when {
                            mine?.error != null -> { Text("멈췄어요: ${mine.error}", color = MaterialTheme.colorScheme.error); Button(onClick = { dev.semanti.scan.ai.LocalModels.start(ctx, m) }) { Text("이어서 받기") } }
                            mine != null && !mine.finished -> {
                                androidx.compose.material3.LinearProgressIndicator(progress = { if (mine.total > 0) mine.done.toFloat() / mine.total else 0f }, modifier = Modifier.fillMaxWidth())
                                Text(when { mine.total == 1L && mine.done == 1L -> "다 받았어요. 파일이 원본과 같은지 확인하는 중…"; mine.total > 0 -> "%d%% · %.1f / %.1f GB".format(mine.done * 100 / mine.total, mine.done / 1e9, mine.total / 1e9); else -> "연결 중…" })
                                OutlinedButton(onClick = { dev.semanti.scan.ai.LocalModels.cancel() }) { Text("잠깐 멈추기") }
                            }
                            else -> Button(onClick = { s.localModel = m.id; dev.semanti.scan.ai.LocalModels.start(ctx, m) }) { Text("받기 시작") }
                        }
                    }
                }
                androidx.compose.material3.TextButton(onClick = { more = !more }) { Text(if (more) "모델 목록 닫기" else "다른 모델 고르기 (잘 아는 분만)") }
                if (more) LocalModelPanel()
            }
            "openai" -> {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("집 컴퓨터에 AI 서버 켜기", style = MaterialTheme.typography.titleLarge)
                        Text("1. 컴퓨터에 llama.cpp 를 설치해요.\n2. 아래 명령을 컴퓨터에서 실행해요(Qwen4 35B, 약 32GB 받음).\n3. 컴퓨터의 와이파이 주소를 아래 '서버 주소'에 넣어요.", style = MaterialTheme.typography.bodyLarge)
                        val cmd = QWEN4_CMD
                        Text(cmd, style = MaterialTheme.typography.bodySmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                        OutlinedButton(onClick = { ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("cmd", cmd)) }) { Text("명령 복사") }
                        var url by remember { mutableStateOf(s.aiBaseUrl.takeIf { it.contains(":8080") } ?: "http://192.168.0.2:8080") }
                        var model by remember { mutableStateOf(s.aiModel.takeIf { !it.startsWith("claude") } ?: "qwen4-35b-a3b") }
                        OutlinedTextField(url, { url = it }, label = { Text("서버 주소") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(model, { model = it }, label = { Text("모델 이름 (기록용)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Text("컴퓨터 램 24GB 이상이 좋아요. Ollama 나 LM Studio 처럼 OpenAI 호환 서버면 다른 것도 돼요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(enabled = url.startsWith("http"), onClick = { s.aiBaseUrl = url.trim(); s.aiModel = model.trim().ifEmpty { "qwen4-35b-a3b" }; onSaved() }) { Text("저장하고 시작") }
                    }
                }
            }
            else -> {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("API 키 넣기", style = MaterialTheme.typography.titleLarge)
                        Text("console.anthropic.com 에서 만든 키(sk-ant- 로 시작)를 붙여 넣으세요. 키는 이 태블릿에만 저장돼요.", style = MaterialTheme.typography.bodyLarge)
                        var key by remember { mutableStateOf("") }
                        OutlinedTextField(key, { key = it.trim() }, label = { Text("API 키") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                        Button(enabled = key.length > 20, onClick = { s.apiKey = key; if (s.aiModel.isBlank() || !s.aiModel.startsWith("claude")) s.aiModel = "claude-sonnet-5-5"; onSaved() }) { Text("저장하고 시작") }
                    }
                }
            }
        }
    }
}

/** 집 컴퓨터용 Qwen4-35B-A3B 실행 명령(llama.cpp, 도구 호출용 --jinja) */
private const val QWEN4_CMD = "llama-server -hf unsloth/Qwen4-35B-A3B-GGUF:UD-IQ4_XS --jinja --reasoning off -c 16384 --host 0.0.0.0 --port 8080"
