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

@Composable
fun AiScreen(activity: MainActivity) {
    val s = AppGraph.settings
    var mode by remember { mutableStateOf(s.aiMode) }
    var chatKey by remember { mutableStateOf(0) }
    fun choose(m: String) { mode = m; s.aiMode = m; chatKey++ }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > 840.dp
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("AI 정비사", style = MaterialTheme.typography.headlineSmall)
                    Text(when (mode) { "" -> "어떤 AI 를 쓸지 골라 주세요"; "claude_app" -> "Claude 앱과 연결해서 써요"; else -> aiLabel() },
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (mode != "") androidx.compose.material3.TextButton(onClick = { choose("") }) { Text("AI 바꾸기") }
            }
            ApprovalCard()
            if (mode == "") AiPicker(onPick = { m, backend -> backend?.let { s.aiBackend = it }; choose(m) })
            else if (mode == "claude_app") {
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(Modifier.weight(1f)) { ActivityList() }
                    Column(Modifier.width(380.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { BridgeCard(activity) }
                } else Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) { BridgeCard(activity); ActivityList() }
            } else androidx.compose.runtime.key(chatKey) { InAppChat() }
        }
    }
}

/** 지금 고른 앱 안 AI 를 쉬운 말로 */
private fun aiLabel(): String {
    val s = AppGraph.settings
    return when (s.aiBackend) {
        "local" -> "이 태블릿 안의 AI · " + (dev.semanti.scan.ai.LocalModels.byId(s.localModel)?.name ?: "모델을 받아야 해요")
        "openai" -> "집 컴퓨터의 AI · ${s.aiModel}"
        else -> "Claude API · ${s.aiModel}"
    }
}

/** 처음 쓰는 사람용: 쉬운 말로 된 큰 선택지 */
@Composable
private fun AiPicker(onPick: (String, String?) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val ram = remember { dev.semanti.scan.ai.LocalModels.ramGb(ctx) }
    val rec = remember { dev.semanti.scan.ai.LocalModels.recommended(ctx) }
    @Composable fun Choice(title: String, body: String, good: String, button: String, primary: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
        Card(colors = CardDefaults.cardColors(containerColor = if (primary) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(body, style = MaterialTheme.typography.bodyLarge)
                Text(good, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (primary) Button(enabled = enabled, onClick = onClick) { Text(button) } else OutlinedButton(enabled = enabled, onClick = onClick) { Text(button) }
            }
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Choice("Claude 앱으로 물어보기", "평소 쓰는 Claude 앱에서 \"차 전체 스캔해 줘\"라고 말하면, Claude 가 이 태블릿의 스캐너를 직접 써서 답해요.",
            "가장 똑똑해요 · 인터넷과 Claude 앱 필요 · 처음 한 번 연결 설정이 있어요", "이걸로 할게요", primary = true) { onPick("claude_app", null) }
        Choice("이 태블릿 안에서 (인터넷 없이)",
            if (rec != null) "이 기기(램 %.0fGB)에 맞는 AI 는 %s 예요. 처음 한 번 %.1fGB 를 받으면 그다음부터는 인터넷 없이 돼요.".format(ram, rec.name, rec.sizeMb / 1024.0)
            else "이 기기는 램이 %.0fGB 라 태블릿 안 AI 를 돌리기 어려워요. 위의 Claude 앱을 써 주세요.".format(ram),
            "지하 주차장·시골처럼 인터넷이 없을 때 좋아요 · 고장코드 설명과 간단한 진단 정도", "이걸로 할게요", primary = false, enabled = rec != null) {
            if (AppGraph.settings.localModel.isEmpty() && rec != null) AppGraph.settings.localModel = rec.id
            onPick("in_app", "local")
        }
        Choice("API 키가 있어요 (고급)", "Anthropic API 키를 넣으면 이 앱 안에서 바로 Claude 와 대화해요.", "키 사용료가 따로 나가요", "API 키로 쓰기", primary = false) { onPick("in_app", "anthropic") }
        Choice("집 컴퓨터의 큰 AI (고급)", "집 컴퓨터에서 Qwen4 35B 같은 큰 공개 모델을 돌리고, 태블릿은 같은 와이파이로 붙어요.",
            "컴퓨터 램 24GB 이상 권장 · 태블릿 안에는 너무 커서 못 넣어요(가장 작은 버전도 21GB)", "집 컴퓨터로 쓰기", primary = false) { onPick("in_app", "openai") }
    }
}

@Composable
private fun ApprovalCard() {
    val p by ApprovalCenter.current.collectAsStateWithLifecycle()
    val pending = p ?: return
    var left by remember(pending.id) { mutableStateOf(((pending.deadline - System.currentTimeMillis()) / 1000).toInt()) }
    LaunchedEffect(pending.id) { while (left > 0) { delay(1000); left = ((pending.deadline - System.currentTimeMillis()) / 1000).toInt() } }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Claude가 승인을 기다려요 · ${left.coerceAtLeast(0)}초", style = MaterialTheme.typography.labelLarge)
            Text(pending.title, style = MaterialTheme.typography.headlineSmall)
            Text(pending.detail, style = MaterialTheme.typography.bodyMedium)
            Text(pending.checks.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { ApprovalCenter.resolve(pending.id, false) }) { Text("거부") }
                HoldButton("길게 눌러 허용", Modifier.weight(1f)) { ApprovalCenter.resolve(pending.id, true) }
            }
        }
    }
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
            } else Text("환경설정 › AI 다리에서 주소·토큰을 넣어 주세요", style = MaterialTheme.typography.bodyMedium)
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

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun InAppChat() {
    val s = AppGraph.settings
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val local = s.aiBackend == "local"
    var tick by remember { mutableStateOf(0) }
    val lines = ChatSession.lines
    val busy by ChatSession.busy.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val progNow by ChatSession.progress.collectAsStateWithLifecycle()
    LaunchedEffect(lines.size, progNow?.phase, progNow?.partial?.length?.div(200)) { val n = lines.size + (if (progNow != null) 1 else 0); if (n > 0) listState.animateScrollToItem(n - 1) }
    LaunchedEffect(tick) { if (tick > 0) ChatSession.reset() }
    fun send(q: String) = ChatSession.send(ctx.applicationContext, q)
    val dl by dev.semanti.scan.ai.LocalModels.download.collectAsStateWithLifecycle()
    val ready = tick >= 0 && when (s.aiBackend) {
        "local" -> dev.semanti.scan.ai.LocalModels.byId(s.localModel)?.let { dev.semanti.scan.ai.LocalModels.isReady(ctx, it) } == true
        "openai" -> s.aiBaseUrl.startsWith("http") && s.aiModel.isNotBlank() && !s.aiModel.startsWith("claude")
        else -> s.apiKey.isNotBlank()
    } || dl?.finished == true
    val draft by Ui.aiDraft.collectAsStateWithLifecycle()
    LaunchedEffect(draft, ready) { val d = draft; if (d != null && ready && !busy) { Ui.aiDraft.value = null; send(d) } }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!ready) { InAppSetup { tick++ }; return@Column }
        if (lines.isEmpty()) {
            Text("이렇게 물어보세요", style = MaterialTheme.typography.titleMedium)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("경고등이 왜 켜졌어?", "시동 걸 때 떨리는데 원인 찾아 줘", "정기검사 받아도 돼?", "배터리 괜찮아?", "센서 값 이상한 거 있어?").forEach { q ->
                    androidx.compose.material3.SuggestionChip(onClick = { send(q) }, label = { Text(q) })
                }
            }
            Text("차에 스캐너를 꽂고 시동을 켠(또는 키 ON) 상태에서 물어보세요. AI 가 필요한 걸 알아서 읽어요." +
                if (s.aiBackend == "local") " 태블릿 안 AI 는 첫 질문 때 준비하느라 10~20초 걸려요." else "",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val prog by ChatSession.progress.collectAsStateWithLifecycle()
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(lines) { l ->
                Card(colors = CardDefaults.cardColors(containerColor = if (l.mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (l.mine) Text(l.text) else Markdown(l.text)
                        if (!l.mine && (l.steps.isNotEmpty() || l.totalMs > 0)) Text(
                            (l.steps.map { (n, ms) -> n.removePrefix("확인 중: ") + " %.0f초".format(ms / 1000.0) } + listOfNotNull(if (l.totalMs > 0) "전체 %.0f초".format(l.totalMs / 1000.0) else null)).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            prog?.let { p -> item { AiProgressCard(p) } }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = input, onValueChange = { input = it }, modifier = Modifier.weight(1f), placeholder = { Text(if (busy) "AI 가 차를 살펴보는 중이에요…" else "궁금한 걸 그냥 말로 적으세요") }, enabled = !busy)
            IconButton(enabled = !busy && input.isNotBlank(), onClick = { val q = input.trim(); input = ""; send(q) }) { Icon(Icons.AutoMirrored.Outlined.Send, "보내기") }
        }
    }
}


/** 앱 안 AI 준비: 고른 방식에 필요한 것만 한 화면에 */
@Composable
private fun InAppSetup(onSaved: () -> Unit) {
    val s = AppGraph.settings
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (s.aiBackend) {
            "local" -> {
                val dl by dev.semanti.scan.ai.LocalModels.download.collectAsStateWithLifecycle()
                val m = dev.semanti.scan.ai.LocalModels.byId(s.localModel) ?: dev.semanti.scan.ai.LocalModels.recommended(ctx)
                var more by remember { mutableStateOf(false) }
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (m == null) { Text("이 기기는 램이 작아서 태블릿 안 AI 를 돌리기 어려워요. 위의 'AI 바꾸기'에서 Claude 앱을 골라 주세요."); return@Column }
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


/** 진행 중인 AI 답의 상태: 지금 단계, 끝난 단계와 걸린 시간, 오는 중인 답 글자 */
data class AiProgress(val phase: String, val phaseStarted: Long, val started: Long, val done: List<Pair<String, Long>>, val partial: String = "")
data class ChatLine(val mine: Boolean, val text: String, val steps: List<Pair<String, Long>> = emptyList(), val totalMs: Long = 0)

/**
 * 앱 안 AI 대화는 화면 밖에서도 이어져요(AI 가 정비지침서 화면으로 넘어가 탐색하는 동안에도 답을 계속 만들어요).
 */
object ChatSession {
    val lines = androidx.compose.runtime.mutableStateListOf<ChatLine>()
    val busy = kotlinx.coroutines.flow.MutableStateFlow(false)
    val progress = kotlinx.coroutines.flow.MutableStateFlow<AiProgress?>(null)
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)
    private var loop: AgentLoop? = null
    private var loopKey = ""

    fun reset() { loop = null; loopKey = "" }

    private fun loopFor(): AgentLoop? {
        val s = AppGraph.settings
        if (s.aiBackend == "local") return null
        val ctxLine = AppGraph.vehicleContext()
        val key = listOf(s.aiBackend, s.aiBaseUrl, s.aiModel, s.apiKey.takeLast(6), s.termStyle, ctxLine).joinToString("|")
        if (loop == null || key != loopKey) {
            val backend = if (s.aiBackend == "openai") OpenAiCompatBackend(Http.post, s.aiBaseUrl, s.aiModel, s.apiKey)
                          else AnthropicBackend(Http.post, s.apiKey, s.aiModel.ifEmpty { "claude-sonnet-5-5" })
            loop = AgentLoop(backend, AppGraph.tools, extraSystem = listOf(if (s.termStyle == "shop") dev.semanti.scan.core.obd.Jargon.AI_STYLE else "", ctxLine).filter { it.isNotBlank() }.joinToString("\n"))
            loopKey = key
        }
        return loop
    }

    /** 단계 바꾸기(앞 단계는 걸린 시간과 함께 '끝남'으로) */
    private fun phase(name: String) {
        val now = System.currentTimeMillis()
        progress.update { p -> if (p == null) AiProgress(name, now, now, emptyList()) else if (p.phase == name) p
            else p.copy(phase = name, phaseStarted = now, done = p.done + (p.phase to (now - p.phaseStarted))) }
    }

    fun stop() {
        if (AppGraph.settings.aiBackend == "local") dev.semanti.scan.ai.LocalAgent.cancel()
    }

    fun send(ctx: android.content.Context, q: String) {
        if (q.isBlank() || busy.value) return
        lines += ChatLine(true, q); busy.value = true
        val now = System.currentTimeMillis()
        progress.value = AiProgress("질문 보내는 중", now, now, emptyList())
        val l = loopFor()
        scope.launch {
            val ans = withContext(Dispatchers.IO) {
                runCatching {
                    if (l == null) {
                        dev.semanti.scan.ai.LocalAgent.onStatus = { st -> scope.launch { phase(st) } }
                        try { dev.semanti.scan.ai.LocalAgent.ask(ctx, q) { part -> progress.update { it?.copy(partial = part) } } }
                        finally { dev.semanti.scan.ai.LocalAgent.onStatus = null }
                    } else {
                        scope.launch { phase(if (AppGraph.settings.aiBackend == "openai") "집 컴퓨터 AI 가 생각하는 중" else "Claude 가 생각하는 중") }
                        l.ask(q) { ev -> scope.launch { if (ev.startsWith("도구: ")) phase(ev.replace("도구: ", "확인 중: ")) else { phase("답 쓰는 중"); progress.update { it?.copy(partial = ev) } } } }
                    }
                }.getOrElse { "잘 안 됐어요: ${it.message}" }
            }
            val p = progress.value; val end = System.currentTimeMillis()
            val steps = p?.let { it.done + (it.phase to (end - it.phaseStarted)) }.orEmpty().filter { it.first.startsWith("확인 중") || it.first.startsWith("모델 여는") }
            lines += ChatLine(false, ans, steps, p?.let { end - it.started } ?: 0)
            progress.value = null; busy.value = false
        }
    }
}


/** AI 가 답을 만드는 동안: 지금 단계·걸린 시간·끝난 단계, 오는 대로 보이는 답, 멈추기 */
@Composable
private fun AiProgressCard(p: AiProgress) {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(p.started) { while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(250) } }
    val phaseS = (now - p.phaseStarted) / 1000; val totalS = (now - p.started) / 1000
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            p.done.forEach { (n, ms) -> Text("✓ $n · %.0f초".format(ms / 1000.0), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text("${p.phase} · ${phaseS}초", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text("전체 ${totalS}초", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (p.phase.startsWith("모델 여는")) {
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("모델 파일을 메모리에 올리고 있어요. 한 번 열면 앱을 끄기 전까지는 다음 질문부터 바로 답해요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (p.partial.isNotBlank()) Markdown(p.partial)
            if (AppGraph.settings.aiBackend == "local") androidx.compose.material3.TextButton(onClick = { ChatSession.stop() }) { Text("멈추기") }
        }
    }
}
