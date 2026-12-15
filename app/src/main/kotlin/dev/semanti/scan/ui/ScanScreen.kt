package dev.semanti.scan.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Splitscreen
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.ClaudeLauncher
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.FullScan
import dev.semanti.scan.core.obd.Mode06Result
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.SystemResult
import dev.semanti.scan.core.uds.UdsService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanScreen(activity: MainActivity) {
    val open by Ui.scanOpen.collectAsStateWithLifecycle()
    val quick by Ui.quick.collectAsStateWithLifecycle()
    val report by AppGraph.lastReport.collectAsStateWithLifecycle()
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    var progress by remember { mutableStateOf<Pair<String, Float>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(1) }
    var selected by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun run(q: Boolean) = scope.launch {
        error = null; progress = "시작" to 0f
        val r = withContext(Dispatchers.IO) {
            runCatching {
                if (AppGraph.elm == null) AppGraph.connect(false)
                val e = AppGraph.elm ?: throw IllegalStateException(AppGraph.conn.value.error ?: "어댑터가 연결되지 않았어요")
                FullScan(e).run(AppGraph.conn.value.vin, q, Ui.deep.value) { t, f -> progress = t to f }.also { Ui.deep.value = false }
            }
        }
        progress = null
        r.onSuccess { AppGraph.lastReport.value = it; runCatching { AppGraph.history.save(it.toMap()) }; selected = it.systems.firstOrNull { s -> s.state == SystemResult.State.FAULT }?.tx; Ui.scanOpen.value = false }
            .onFailure { error = it.message }
    }
    LaunchedEffect(open) { if (open == true) run(quick) }
    androidx.activity.compose.BackHandler { Ui.scanOpen.value = null }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > 840.dp
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { Ui.scanOpen.value = null }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") }
                Text("스캔 결과", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (report != null && wide) {
                    OutlinedButton(onClick = { run(false) }, enabled = progress == null) { Text("다시 스캔") }
                    Spacer(Modifier.width(8.dp))
                }
                report?.let { r ->
                    FilledTonalButton(onClick = { ClaudeLauncher.open(activity, "차량 전체 스캔 결과야. 원인 후보와 점검 순서를 정리해 줘.\n" + Json.stringify(r.toMap())) }) {
                        Text("Claude에게 묻기")
                    }
                }
            }
            progress?.let { (t, f) ->
                Column(Modifier.padding(24.dp)) {
                    Text(t, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth())
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(24.dp)) }
            val r = report ?: return@Column
            val counts = listOf(r.systems.size, r.faultCount, r.okCount, r.silentCount)
            val labels = listOf("전체", "고장", "정상", "무응답")
            val shown = r.systems.filter { when (filter) { 1 -> it.state == SystemResult.State.FAULT || it.state == SystemResult.State.ERROR; 2 -> it.state == SystemResult.State.OK; 3 -> it.state == SystemResult.State.NO_RESPONSE; else -> true } }
            val list: @Composable (Modifier) -> Unit = { m ->
                Column(m) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(16.dp)) {
                        labels.forEachIndexed { i, l ->
                            SegmentedButton(selected = filter == i, onClick = { filter = i }, shape = SegmentedButtonDefaults.itemShape(i, labels.size)) { Text("$l ${counts[i]}") }
                        }
                    }
                    if (r.obdDtcs.isNotEmpty() || r.readiness.isNotEmpty()) {
                        ListItem(headlineContent = { Text("표준 OBD (배출가스)") },
                            supportingContent = { Text("코드 ${r.obdDtcs.size}개 · 경고등 " + if (r.readiness.any { it.mil }) "켜짐" else "꺼짐") },
                            modifier = Modifier.clickable { selected = "OBD" },
                            colors = ListItemDefaults.colors(containerColor = if (selected == "OBD") MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface))
                    }
                    LazyColumn {
                        items(shown, key = { it.tx }) { s ->
                            ListItem(
                                headlineContent = { Text(s.name, fontWeight = FontWeight.Medium) },
                                supportingContent = { Text((s.dtcs.takeIf { it.isNotEmpty() }?.joinToString(" · ") { it.full }?.let { "$it\n" } ?: "") + s.tx + (s.protocol?.let { " · $it" } ?: "") + (s.note?.let { " · $it" } ?: "")) },
                                leadingContent = {
                                    Icon(when (s.state) { SystemResult.State.FAULT, SystemResult.State.ERROR -> Icons.Outlined.WarningAmber; SystemResult.State.OK -> Icons.Outlined.CheckCircle; else -> Icons.Outlined.HelpOutline },
                                        null, tint = if (s.state == SystemResult.State.FAULT) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                                },
                                trailingContent = { Text(if (s.state == SystemResult.State.FAULT) "고장 ${s.dtcs.size}" else s.state.label, color = if (s.state == SystemResult.State.FAULT) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) },
                                colors = ListItemDefaults.colors(containerColor = if (selected == s.tx) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface),
                                modifier = Modifier.clickable { selected = s.tx },
                            )
                        }
                    }
                }
            }
            if (wide) {
                Row(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    list(Modifier.width(380.dp))
                    Card(Modifier.weight(1f).padding(start = 16.dp, bottom = 16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                        Detail(activity, selected, Modifier.fillMaxSize())
                    }
                }
            } else {
                list(Modifier.fillMaxSize())
                if (selected != null) ModalBottomSheet(onDismissRequest = { selected = null }) { Detail(activity, selected, Modifier.fillMaxWidth()) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Detail(activity: MainActivity, tx: String?, modifier: Modifier) {
    val report by AppGraph.lastReport.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var extra by remember(tx) { mutableStateOf<String?>(null) }
    var mode06 by remember(tx) { mutableStateOf<List<Mode06Result>>(emptyList()) }
    val r = report ?: return
    val isObd = tx == "OBD"
    val sys = r.systems.firstOrNull { it.tx == tx }
    if (!isObd && sys == null) { Text("왼쪽에서 시스템을 골라 주세요", modifier = modifier.padding(24.dp)); return }
    val dtcs: List<Dtc> = if (isObd) r.obdDtcs else sys!!.dtcs
    Column(modifier.verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(if (isObd) "표준 OBD" else "${sys!!.name} · ${sys.tx}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (dtcs.isEmpty()) Text("고장코드 없음", style = MaterialTheme.typography.headlineSmall)
        dtcs.forEach { d ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(d.full, style = MaterialTheme.typography.displaySmall)
                val shop by Ui.shopTerms.collectAsStateWithLifecycle()
                Text(term(d.description, shop), style = MaterialTheme.typography.titleLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SuggestionChip(onClick = {}, label = { Text(d.kind.label) })
                    d.statusFlags().forEach { f -> SuggestionChip(onClick = {}, label = { Text(f) }) }
                    if (d.ecu.isNotEmpty() && isObd) SuggestionChip(onClick = {}, label = { Text("ECU ${d.ecu}") })
                }
                dev.semanti.scan.core.data.ObdEx.get(d.code)?.takeIf { it.causes.isNotEmpty() }?.let { info ->
                    var open by remember(d.code) { mutableStateOf(false) }
                    androidx.compose.material3.TextButton(onClick = { open = !open }) { Text(if (open) "흔한 원인 접기" else "흔한 원인 ${info.causes.size}개 보기 (영문 참고자료)") }
                    if (open) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        info.causes.forEach { (lk, c) -> Text("· $c" + if (lk.isNotEmpty()) "  — 가능성 $lk" else "", style = MaterialTheme.typography.bodyMedium) }
                        if (info.symptoms.isNotEmpty()) Text("증상: " + info.symptoms.joinToString(" / "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("일반적인 경향이에요. 이 차에서 맞는지는 실시간 데이터로 확인하세요. 출처: OBDex (CC0)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val brand = AppGraph.conn.value.brand.label
                        ClaudeLauncher.open(activity, "$brand 차에서 ${d.full} [${d.description}] (${d.kind.label}${d.statusFlags().takeIf { it.isNotEmpty() }?.joinToString(", ", " · ") ?: ""}) 코드가 떴어. " + (if (Ui.shopTerms.value) "표준어로 답하되 현장용어를 괄호로 덧붙여 줘(shop_terms 참고). " else "") +
                            "연결된 Semanti Scan 도구로 프리즈 프레임과 관련 데이터를 더 읽고 원인 후보와 점검 순서를 알려 줘.")
                    }) { Text("Claude에게 묻기") }
                    FilledTonalButton(onClick = {
                        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode("${AppGraph.conn.value.brand.label} ${d.code}"))))
                    }) { Text("웹에서 찾기") }
                    OutlinedButton(onClick = {
                        val q = "정비지침서 사이트에서 ${d.full} [${d.description}] 관련 고장 진단 절차와 규정값을 manual_browser 로 직접 찾아서 정리해 줘. 로그인은 내가 해 뒀어."
                        if (AppGraph.settings.aiMode == "in_app") { Ui.aiDraft.value = q; Ui.tab.value = Tab.AI } else ClaudeLauncher.open(activity, q)
                    }) { Text("정비지침서에서 AI가 찾기") }
                    if (!isObd) OutlinedButton(onClick = {
                        scope.launch {
                            extra = withContext(Dispatchers.IO) {
                                runCatching {
                                    val u = UdsService(AppGraph.elm ?: error("연결 안 됨"))
                                    val snap = dev.semanti.scan.core.uds.UdsExtras.snapshot(u, sys!!.tx, d.code, d.ftb)
                                    val ext = dev.semanti.scan.core.uds.UdsExtras.extended(u, sys.tx, d.code, d.ftb)
                                    "${d.full} 상세\n· 스냅샷: " + (if (snap["ok"] == true) (snap["records"] as List<*>).joinToString("; ") { r -> (r as Map<*, *>).let { m -> "레코드 ${m["record"]}" + (m["did"]?.let { " · DID $it = ${m["data"]}" } ?: " · ${m["raw"]}") } }.ifEmpty { "저장된 스냅샷 없음" } else "읽기 거부 (${snap["reason"]})") +
                                        "\n· 확장 데이터: " + (if (ext["ok"] == true) (ext["records"] as List<*>).joinToString { r -> (r as Map<*, *>).let { "레코드 ${it["record"]} = ${it["value"]}" } }.ifEmpty { ext["raw"].toString() } else "읽기 거부 (${ext["reason"]})") +
                                        "\n레코드 01 은 많은 차에서 발생 횟수예요. 뜻은 제조사마다 달라요."
                                }.getOrElse { "실패: ${it.message}" }
                            }
                        }
                    }) { Text("스냅샷 · 발생 횟수") }
                    if (d.code.startsWith("P030")) OutlinedButton(onClick = {
                        scope.launch { mode06 = withContext(Dispatchers.IO) { runCatching { AppGraph.elm?.let { ObdService(it).mode06((0xA1..0xAD).toList()) } ?: emptyList() }.getOrElse { extra = it.message; emptyList() } } }
                    }) { Text("실린더별 실화") }
                }
            }
        }
        if (mode06.isNotEmpty()) {
            SectionTitle("Mode 06 · 실화 카운트")
            mode06.filter { it.tid == 0x0B || it.tid == 0x0C }.forEach { m -> KeyValueRow(dev.semanti.scan.core.obd.Mode06Names.mid(m.mid) + " · " + dev.semanti.scan.core.obd.Mode06Names.tid(m.mid, m.tid), m.value.toString()) }
        }
        if (isObd) {
            r.readiness.forEach { rd ->
                SectionTitle("레디니스 · ${rd.ecu}")
                rd.monitors.filter { it.available }.forEach { m -> KeyValueRow(m.name, if (m.complete) "완료" else "미완료") }
            }
            OutlinedButton(onClick = {
                scope.launch {
                    extra = withContext(Dispatchers.IO) {
                        runCatching { AppGraph.elm?.let { e -> ObdService(e).freezeFrame().joinToString("\n\n") { f -> "${f.ecu} · ${f.dtc ?: "-"}\n" + f.values.joinToString("\n") { "${it.def.name}: ${"%.1f".format(it.value)} ${it.def.unit}" } } } ?: "연결 안 됨" }.getOrElse { it.message }
                    }
                }
            }) { Text("프리즈 프레임 읽기") }
            OutlinedButton(onClick = {
                scope.launch {
                    extra = withContext(Dispatchers.IO) {
                        runCatching { AppGraph.elm?.let { e -> ObdService(e).readiness(thisCycle = true).joinToString("\n\n") { rd -> "이번 주행 모니터 · ${rd.ecu}\n" + rd.monitors.filter { it.available }.joinToString("\n") { m -> "${m.name}: ${if (m.complete) "완료" else "미완료"}" } } } ?: "연결 안 됨" }.getOrElse { it.message }
                    }
                }
            }) { Text("이번 주행 모니터") }
        }
        extra?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (dtcs.isNotEmpty()) {
            Text("지우기 전에: 차속 0 · 시동 끔(IG ON) · 지우면 레디니스도 초기화돼요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HoldButton("길게 눌러 지우기") {
                scope.launch {
                    extra = withContext(Dispatchers.IO) {
                        runCatching {
                            val e = AppGraph.elm ?: error("연결 안 됨")
                            if (isObd) "지움: " + ObdService(e).clearDtcs() else UdsService(e).clearDtcs(sys!!.tx).toMap().toString()
                        }.getOrElse { "실패: ${it.message}" }
                    }
                }
            }
        }
    }
}
