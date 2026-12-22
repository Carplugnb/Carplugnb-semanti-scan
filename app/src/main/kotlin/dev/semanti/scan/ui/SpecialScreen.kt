package dev.semanti.scan.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.special.Special
import dev.semanti.scan.core.special.SpecialFunction
import dev.semanti.scan.core.special.SpecialRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** 특수 기능(리셋·학습·보정·재생) */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpecialScreen() {
    val defs by AppGraph.specials.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var open by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf<String?>(null) }
    val log = remember { mutableStateListOf<String>() }
    var ask by remember { mutableStateOf<Pair<String, CompletableFuture<Boolean>>?>(null) }
    var paste by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    fun add(list: List<SpecialFunction>) { AppGraph.saveSpecials((defs.filter { d -> list.none { it.id == d.id } } + list)); msg = "정의 ${list.size}개를 넣었어요" }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { add(SpecialFunction.listFrom(Json.parse(ctx.contentResolver.openInputStream(uri)!!.bufferedReader().readText()))) }.onFailure { msg = "불러오기 실패: ${it.message}" }
    }

    fun run(f: SpecialFunction) {
        running = f.id; log.clear(); dev.semanti.scan.FieldLog.event("부가기능", f.name)
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    SpecialRunner(AppGraph.elm ?: error("어댑터가 연결되지 않았어요")).run(f,
                        confirm = { p -> val fut = CompletableFuture<Boolean>(); ask = p to fut; runCatching { fut.get(10, TimeUnit.MINUTES) }.getOrDefault(false).also { ask = null } },
                        onLog = { s -> scope.launch(Dispatchers.Main) { log += s } })
                }
            }
            r.onFailure { log += "막힘·실패: ${it.message}" }
            running = null
        }
    }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 1000.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("정비 뒤에 하는 리셋·학습·보정이에요. 차종마다 주소와 순서가 달라서 앱에는 메뉴만 있고, 정의(JSON)를 불러와야 실행돼요. 직접 확인했거나 공개 라이선스로 받은 정의만 쓰세요.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("정차·시동 조건·배터리 전압을 먼저 확인하고, 길게 눌러야 시작해요. 핸들 돌리기처럼 사람이 할 일은 단계마다 확인을 받아요. 보안 접근이 필요한 기능(키 등록 등)과 소프트웨어 업데이트는 지원하지 않아요.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        // 시스템 기능 메뉴에서 들어왔으면 그 제어기의 부가기능만 보여요
        val focus by Ui.system.collectAsStateWithLifecycle()
        val focusHex = focus?.first?.let { "%03X".format(it) }
        var allSystems by remember { mutableStateOf(false) }
        val shown = if (focusHex != null && !allSystems) defs.filter { it.ecu.equals(focusHex, true) } else defs
        if (focusHex != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (allSystems) "모든 시스템의 부가기능을 보는 중" else "${focus?.second} 부가기능만 보는 중" + if (shown.isEmpty() && defs.isNotEmpty()) " · 이 시스템용 정의가 없어요" else "",
                style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { allSystems = !allSystems }) { Text(if (allSystems) "이 시스템만" else "전체 시스템 보기") }
        }
        val withDefs = Special.CATALOG.filter { c -> shown.any { it.category == c.id } }
        val empty = Special.CATALOG.filter { c -> shown.none { it.category == c.id } }
        withDefs.forEach { c ->
            val mine = shown.filter { it.category == c.id }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.name, style = MaterialTheme.typography.titleMedium)
                            Text(c.desc + (c.when_.takeIf { it.isNotBlank() && it != "—" }?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("${mine.size}개", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    mine.forEach { f ->
                        val v = Special.check(f)
                        HorizontalDivider()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(f.name, fontWeight = FontWeight.SemiBold)
                                Text("${f.ecu} · ${f.steps.size}단계 · " + when (f.engine) { "on" -> "시동 켠 상태"; "off" -> "시동 끈 상태(IG ON)"; else -> "시동 무관" } +
                                    (f.vehicles.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "") + (f.source.takeIf { it.isNotBlank() }?.let { " · 출처 $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = { open = if (open == f.id) null else f.id }) { Text(if (open == f.id) "접기" else "단계 보기") }
                        }
                        if (open == f.id) f.steps.forEachIndexed { i, st ->
                            Text("${i + 1}. " + (st.prompt?.let { "[사람 확인] $it → " } ?: "") + st.send + (st.note.takeIf { it.isNotBlank() }?.let { " — $it" } ?: "") + if (st.poll) " (결과 기다림)" else "",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (f.note.isNotBlank()) Text(f.note, style = MaterialTheme.typography.bodySmall)
                        if (!v.ok) Text("실행 불가: ${v.reason}", color = MaterialTheme.colorScheme.error)
                        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            HoldButton(if (running == f.id) "실행 중…" else "길게 눌러 실행") { if (running == null) run(f) }
                            TextButton(onClick = { AppGraph.saveSpecials(defs.filter { it.id != f.id }) }) { Text("지우기") }
                        }
                    }
                }
            }
        }

        // 스캐너 명령 없이도 되는 일반 절차 — 정의가 없어도 쓸 수 있어요
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("진단기 명령 없이 하는 방법", style = MaterialTheme.typography.titleMedium)
                Text("여러 차에 두루 통하는 일반 절차예요. 앱은 차에 아무것도 보내지 않아요. 정확한 조건은 취급설명서·정비지침서가 먼저예요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                var pick by remember { mutableStateOf<String?>(null) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Special.CATALOG.filter { dev.semanti.scan.core.special.SelfGuide.of(it.id) != null }.sortedByDescending { dev.semanti.scan.core.special.SelfGuide.of(it.id)!!.possible }.forEach { c ->
                        FilterChip(selected = pick == c.id, onClick = { pick = if (pick == c.id) null else c.id },
                            label = { Text(dev.semanti.scan.core.special.SelfGuide.label(c.id, c.name) + if (dev.semanti.scan.core.special.SelfGuide.of(c.id)!!.possible) "" else " · 주의") })
                    }
                }
                pick?.let { id -> dev.semanti.scan.core.special.SelfGuide.of(id)?.let { g ->
                    if (!g.possible) Text("진단기 없이 끝낼 수 없는 작업이에요", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleSmall)
                    g.steps.forEachIndexed { i, s -> Text(if (g.possible) "${i + 1}. $s" else "· $s", style = MaterialTheme.typography.bodyMedium) }
                    if (g.check.isNotBlank()) Text("확인: ${g.check}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    OutlinedButton(onClick = {
                        val v = AppGraph.currentVehicle.value
                        val car = listOfNotNull(v?.brand?.label, v?.model, v?.generation, v?.year?.toString(), v?.engineLabel).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "내 차" }
                        val name = Special.CATALOG.first { it.id == id }.name
                        val q = "$car 의 '$name' 작업을 진단기 없이 할 수 있는지, 있으면 정확한 순서와 조건을 정비지침서에서 찾아 알려 줘. 확실하지 않은 건 그렇다고 말해 줘."
                        if (AppGraph.settings.aiMode == "in_app") { Ui.aiDraft.value = q; Ui.tab.value = Tab.AI } else (ctx as? android.app.Activity)?.let { dev.semanti.scan.ClaudeLauncher.open(it, q) }
                    }) { Text("이 차 방법을 AI에게 묻기") }
                } }
            }
        }

        // 정의가 없는 기능은 한 묶음으로 작게 — 기능마다 큰 칸을 만들면 "정의 없음"만 줄줄이 보여요
        if (empty.isNotEmpty()) Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (withDefs.isEmpty()) "기능 목록 · 아직 불러온 정의가 없어요" else "정의를 불러오면 쓸 수 있는 기능 ${empty.size}개", style = MaterialTheme.typography.titleMedium)
                Text("아래 '정의 넣기'에서 JSON 을 불러오면 그 기능이 위에 실행 칸으로 올라와요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                var info by remember { mutableStateOf<String?>(null) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    empty.forEach { c ->
                        val off = c.id in Special.UNSUPPORTED
                        FilterChip(selected = info == c.id, enabled = true, onClick = { info = if (info == c.id) null else c.id },
                            label = { Text(c.name + if (off) " · 미지원" else "") })
                    }
                }
                empty.firstOrNull { it.id == info }?.let { c ->
                    Text(c.desc + (c.when_.takeIf { it.isNotBlank() && it != "—" }?.let { " · $it" } ?: "") + if (c.id in Special.UNSUPPORTED) " · 보안 접근이 필요해 지원하지 않아요" else "",
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        LiveMini("센서데이터 같이 보기 (학습·보정 중 값 확인)")

        if (log.isNotEmpty()) Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
            Column(Modifier.padding(16.dp)) { Text("실행 기록", style = MaterialTheme.typography.titleMedium); log.forEach { Text("· $it", style = MaterialTheme.typography.bodyMedium) } }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("정의 넣기", style = MaterialTheme.typography.titleMedium)
                OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "text/*")) }) { Text("JSON 파일 불러오기") }
                OutlinedTextField(paste, { paste = it }, label = { Text("또는 JSON 붙여넣기") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                Button(enabled = paste.isNotBlank(), onClick = { runCatching { add(SpecialFunction.listFrom(Json.parse(paste))); paste = "" }.onFailure { msg = "형식 오류: ${it.message}" } }) { Text("추가") }
                Text("""형식: {"functions":[{"id":"sas_k5","name":"SAS 영점","category":"sas","ecu":"7D1","engine":"on","steps":[{"send":"31 01 xx xx","prompt":"핸들을 정중앙에"},{"send":"31 03 xx xx","expect":"71 03 xx xx 00","poll":true},{"send":"11 01"}],"vehicles":"차종","source":"출처"}]}""",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("category: " + Special.CATALOG.joinToString { it.id }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                msg?.let { Text(it) }
            }
        }
    }

    ask?.let { (p, fut) ->
        AlertDialog(onDismissRequest = {},
            title = { Text("직접 해 주세요") },
            text = { Text(p, style = MaterialTheme.typography.titleMedium) },
            confirmButton = { TextButton(onClick = { fut.complete(true) }) { Text("했어요, 계속") } },
            dismissButton = { TextButton(onClick = { fut.complete(false) }) { Text("중단") } })
    }
}
