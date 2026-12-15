package dev.semanti.scan.ui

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
    var mode by remember { mutableStateOf(0) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > 840.dp
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("AI 연결", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                SingleChoiceSegmentedButtonRow {
                    listOf("Claude 앱 (MCP)", "앱 안에서").forEachIndexed { i, l ->
                        SegmentedButton(selected = mode == i, onClick = { mode = i }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(l) }
                    }
                }
            }
            ApprovalCard()
            if (mode == 0) {
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(Modifier.weight(1f)) { ActivityList() }
                    Column(Modifier.width(380.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { BridgeCard(activity) }
                } else Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) { BridgeCard(activity); ActivityList() }
            } else InAppChat()
        }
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
            } else Text("설정 › AI 다리에서 주소·토큰을 넣어 주세요", style = MaterialTheme.typography.bodyMedium)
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

@Composable
private fun InAppChat() {
    val s = AppGraph.settings
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val local = s.aiBackend == "local"
    val loop = remember {
        if (local) null else {
            val backend = if (s.aiBackend == "openai") OpenAiCompatBackend(Http.post, s.aiBaseUrl, s.aiModel, s.apiKey)
                          else AnthropicBackend(Http.post, s.apiKey, s.aiModel.ifEmpty { "claude-sonnet-5-5" })
            AgentLoop(backend, AppGraph.tools)
        }
    }
    val lines = remember { mutableStateListOf<Pair<Boolean, String>>() }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) listState.animateScrollToItem(lines.size - 1) }
    Column(Modifier.fillMaxSize()) {
        if (local) {
            val m = dev.semanti.scan.ai.LocalModels.byId(s.localModel)
            Text(if (m != null && dev.semanti.scan.ai.LocalModels.isReady(ctx, m)) "기기 안 모델 · ${m.name} · 오프라인으로 동작해요(처음 질문은 모델을 불러오느라 10초쯤 걸려요)"
                 else "기기 안 모델을 아직 받지 않았어요. 설정 › 앱 안 AI 에서 받아 주세요.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (s.aiBackend != "openai" && s.apiKey.isEmpty()) Text("설정 › 앱 안 AI 에서 API 키를 넣거나, 집 서버(OpenAI 호환) 주소를 넣어 주세요.", color = MaterialTheme.colorScheme.error)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(lines) { (mine, t) ->
                Card(colors = CardDefaults.cardColors(containerColor = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)) {
                    Text(t, modifier = Modifier.padding(12.dp))
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = input, onValueChange = { input = it }, modifier = Modifier.weight(1f), placeholder = { Text("예: 시동 걸 때 떨리는데 원인 찾아 줘") }, enabled = !busy)
            IconButton(enabled = !busy && input.isNotBlank(), onClick = {
                val q = input.trim(); input = ""; lines += true to q; busy = true
                scope.launch {
                    val ans = withContext(Dispatchers.IO) { runCatching { if (loop == null) dev.semanti.scan.ai.LocalAgent.ask(ctx, q) else loop.ask(q) { ev -> if (ev.startsWith("도구: ")) lines += false to ev } }.getOrElse { "오류: ${it.message}" } }
                    lines += false to ans; busy = false
                }
            }) { Icon(Icons.AutoMirrored.Outlined.Send, "보내기") }
        }
    }
}
