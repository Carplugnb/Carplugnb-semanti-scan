package dev.semanti.scan.ui

import androidx.compose.foundation.layout.wrapContentWidth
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import dev.semanti.scan.core.obd.CustomPid
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.Emission
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Performance
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.obd.Trip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun Page(content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 1000.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { content() }

@Composable
private fun Hint(t: String) = Text(t, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Big(label: String, value: String, modifier: Modifier = Modifier) = Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
    Column(Modifier.padding(16.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Medium)
    }
}

private fun noElm(): Nothing = error("스캐너가 연결되지 않았어요. 홈에서 먼저 연결해 주세요.")

// ─────────────────────────── 정기검사 미리 보기 ───────────────────────────
@Composable
fun EmissionScreen() {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var v by remember { mutableStateOf<Emission.Verdict?>(null) }
    var pending by remember { mutableStateOf<List<String>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }
    Page {
        Hint("검사소 가기 전에 확인해요. 경고등, 고장코드, 차 스스로 하는 점검(자기진단)이 끝났는지를 봐요. 시동을 켜거나 키를 ON 으로 두세요. 차에는 아무것도 보내지 않아요.")
        Button(enabled = !busy, onClick = {
            busy = true; err = null
            scope.launch {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val o = ObdService(AppGraph.elm ?: noElm())
                        val dtcs = listOf(Dtc.Kind.STORED, Dtc.Kind.PENDING, Dtc.Kind.PERMANENT).flatMap { k -> runCatching { o.readDtcs(k) }.getOrElse { emptyList() } }
                        Emission.check(o.readiness(), dtcs) to dtcs.filter { it.kind == Dtc.Kind.PENDING }.map { it.code }
                    }
                }.onSuccess { v = it.first; pending = it.second }.onFailure { err = it.message }
                busy = false
            }
        }) { Text(if (busy) "확인 중…" else "확인하기") }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        v?.let { r ->
            val (bg, fg) = when (r.level) {
                "pass" -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                "warn" -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
                else -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
            }
            Card(colors = CardDefaults.cardColors(containerColor = bg, contentColor = fg)) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(when (r.level) { "pass" -> "통과할 가능성이 높아요"; "warn" -> "조금 더 타고 가세요"; "unknown" -> "확인하지 못했어요"; else -> "지금 가면 떨어질 수 있어요" }, style = MaterialTheme.typography.headlineSmall)
                    Text(r.title)
                    r.reasons.forEach { Text("· $it") }
                    if (pending.isNotEmpty()) Text("· 아직 확정 안 된(대기) 코드: ${pending.joinToString()} — 문제가 계속되면 곧 경고등이 켜질 수 있어요")
                }
            }
            Hint("검사 기준은 나라·연식·연료마다 달라요. 이건 미리 보기예요.")
        }
    }
}

// ─────────────────────────── 연비 · 트립 ───────────────────────────
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TripScreen() {
    val scope = rememberCoroutineScope()
    var fuel by remember { mutableStateOf(Trip.Fuel.forKind(dev.semanti.scan.core.obd.EngineKind.current)) }
    var trip by remember { mutableStateOf(Trip(fuel)) }
    var job by remember { mutableStateOf<Job?>(null) }
    var tick by remember { mutableStateOf(0) }
    var speed by remember { mutableStateOf(0.0) }
    var err by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }
    Page {
        Hint("차속과 연료 사용량으로 연비를 계산해요. 차가 연료 소비율(PID 5E)을 주면 그대로, 아니면 공기량으로 추정해요(±10% 정도). 경유는 공기량으로 추정할 수 없어서 연료 소비율을 주는 차만 연비가 나와요. 화면을 켜 둔 동안만 기록해요.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Trip.Fuel.values().forEach { f -> FilterChip(selected = fuel == f, enabled = job == null, onClick = { fuel = f; trip = Trip(f) }, label = { Text(f.label) }) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (job == null) Button(onClick = {
                err = null
                job = scope.launch(Dispatchers.IO) {
                    runCatching {
                        val o = ObdService(AppGraph.elm ?: noElm())
                        val defs = listOfNotNull(Pids.find("speed"), Pids.find("fuel_rate"), Pids.find("maf"))
                        while (isActive) {
                            val vals = o.readPids(defs).associate { it.def.key to it.value }
                            speed = vals["speed"] ?: 0.0
                            trip.add(System.currentTimeMillis(), speed, vals["fuel_rate"], vals["maf"]); tick++
                            delay(500)
                        }
                    }.onFailure { if (it !is kotlinx.coroutines.CancellationException) err = it.message }
                }
            }) { Text("기록 시작") } else OutlinedButton(onClick = { job?.cancel(); job = null }) { Text("멈추기") }
            TextButton(onClick = { trip.reset(); tick++ }) { Text("처음부터") }
        }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val t = trip.also { tick }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Big("지금 연비", t.instant?.let { "%.1f km/L".format(100 / it) } ?: if (t.instantLh != null) "%.1f L/h (정차)".format(t.instantLh) else "—")
            Big("평균 연비", t.averageKmL?.let { "%.1f km/L".format(it) } ?: "—")
            Big("거리", "%.2f km".format(t.distanceKm))
            Big("쓴 연료", "%.2f L".format(t.fuelL))
            Big("시간 (정차)", "%d분 (%d분)".format((t.seconds / 60).toInt(), (t.idleSeconds / 60).toInt()))
            Big("CO2", "%.2f kg".format(t.co2Kg))
            Big("차속", "%.0f km/h".format(speed))
        }
    }
}

// ─────────────────────────── 가속 · 제동 측정 ───────────────────────────
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PerformanceScreen() {
    val scope = rememberCoroutineScope()
    val samples = remember { mutableStateListOf<Performance.S>() }
    var job by remember { mutableStateOf<Job?>(null) }
    var mass by remember { mutableStateOf("1500") }
    var err by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }
    Page {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer)) {
            Text("서킷이나 막힌 곳에서만 재세요. 운전 중에는 화면을 보지 마세요. 공공도로에서 급가속·급제동은 위험하고 불법이에요.", Modifier.padding(16.dp))
        }
        Hint("차속 PID 로 재요(초당 여러 번 읽고 사이를 이어서 계산). 전문 GPS 장비보다 0.1~0.3초쯤 오차가 있어요.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (job == null) Button(onClick = {
                samples.clear(); err = null
                job = scope.launch(Dispatchers.IO) {
                    runCatching {
                        val o = ObdService(AppGraph.elm ?: noElm()); val sp = Pids.find("speed")!!
                        while (isActive) {
                            val t0 = System.currentTimeMillis()
                            val v = o.readPids(listOf(sp)).firstOrNull()?.value ?: continue
                            val t1 = System.currentTimeMillis()
                            withContext(Dispatchers.Main) { samples += Performance.S((t0 + t1) / 2, v); if (samples.size > 6000) samples.removeAt(0) }
                        }
                    }.onFailure { if (it !is kotlinx.coroutines.CancellationException) err = it.message }
                }
            }) { Text("측정 준비 (정차 상태에서)") } else OutlinedButton(onClick = { job?.cancel(); job = null }) { Text("끝내기") }
            OutlinedTextField(mass, { mass = it.filter(Char::isDigit) }, label = { Text("차 무게+사람 kg (출력 추정용)") }, singleLine = true, modifier = Modifier.widthIn(max = 260.dp))
        }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val s = samples.toList()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Big("지금", "%.0f km/h".format(s.lastOrNull()?.kmh ?: 0.0))
            Big("0→60", Performance.accel(s, 0.0, 60.0)?.let { "%.2f 초".format(it) } ?: "—")
            Big("0→100", Performance.accel(s, 0.0, 100.0)?.let { "%.2f 초".format(it) } ?: "—")
            Big("60→100 (추월)", Performance.accel(s, 60.0, 100.0)?.let { "%.2f 초".format(it) } ?: "—")
            Big("400m", Performance.distance(s, 400.0)?.let { "%.2f 초 · %.0f km/h".format(it.first, it.second) } ?: "—")
            Big("100→0 제동", Performance.braking(s, 100.0)?.let { "%.1f 초 · %.0f m".format(it.first, it.second) } ?: "—")
            Big("최대 출력(추정)", mass.toDoubleOrNull()?.let { m -> Performance.peakPowerKw(s, m) }?.let { "%.0f kW · %.0f 마력".format(it, it * 1.36) } ?: "—")
        }
        Hint("출력은 바퀴 기준 대략값이에요(공기·구름 저항만 간단히 보정). 엔진 카탈로그 값보다 낮게 나오는 게 정상이에요.")
    }
}

// ─────────────────────────── 내가 만든 PID ───────────────────────────
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomPidScreen() {
    val list by AppGraph.customPids.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val values = remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var editing by remember { mutableStateOf<CustomPid?>(null) }
    Page {
        Hint("표준 OBD 에 없는 값(예: 변속기 오일 온도)을 직접 정의해서 읽어요. 응답의 첫 데이터 바이트가 A, 다음이 B… 예: (A*256+B)/10, A-40, {A:7}(A의 7번 비트). 읽기 요청(01·09·21·22)만 돼요 — 쓰기는 막혀 있어요.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { editing = CustomPid("p${System.currentTimeMillis()}", "", "", "7E0", "22", "A") }) { Text("새로 만들기") }
            OutlinedButton(enabled = list.isNotEmpty(), onClick = {
                scope.launch {
                    val r = withContext(Dispatchers.IO) { list.associate { p -> p.id to runCatching { "%.2f %s".format(p.read(AppGraph.elm ?: noElm()), p.unit) }.getOrElse { "읽기 실패: ${it.message}" } } }
                    values.value = r
                }
            }) { Text("전부 읽기") }
        }
        list.forEach { p ->
            ListItem(headlineContent = { Text(p.name.ifBlank { p.request }) },
                supportingContent = { Text("${p.header.ifBlank { "기능 주소" }} · ${p.request} · ${p.formula}" + (values.value[p.id]?.let { "\n→ $it" } ?: "")) },
                trailingContent = { TextButton(onClick = { editing = p }) { Text("고치기") } })
        }
        editing?.let { e0 ->
            var e by remember(e0.id) { mutableStateOf(e0) }
            val problem = e.check()
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(e.name, { e = e.copy(name = it) }, label = { Text("이름 (예: 변속기 오일 온도)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(e.header, { e = e.copy(header = it.uppercase().trim()) }, label = { Text("ECU 주소 (예: 7E1, 비우면 기능 주소)") }, singleLine = true, modifier = Modifier.widthIn(min = 200.dp))
                        OutlinedTextField(e.request, { e = e.copy(request = it.uppercase().replace(" ", "")) }, label = { Text("요청 (예: 2101, 22F40D)") }, singleLine = true, modifier = Modifier.widthIn(min = 200.dp))
                        OutlinedTextField(e.formula, { e = e.copy(formula = it) }, label = { Text("계산식") }, singleLine = true, modifier = Modifier.widthIn(min = 200.dp))
                        OutlinedTextField(e.unit, { e = e.copy(unit = it) }, label = { Text("단위") }, singleLine = true, modifier = Modifier.widthIn(min = 100.dp))
                    }
                    problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = problem == null, onClick = { AppGraph.saveCustomPids(list.filter { it.id != e.id } + e); editing = null }) { Text("저장") }
                        OutlinedButton(enabled = problem == null, onClick = {
                            scope.launch { val r = withContext(Dispatchers.IO) { runCatching { "%.3f %s".format(e.read(AppGraph.elm ?: noElm()), e.unit) }.getOrElse { "실패: ${it.message}" } }; values.value = values.value + (e.id to r) }
                        }) { Text("한 번 읽어 보기") }
                        TextButton(onClick = { AppGraph.saveCustomPids(list.filter { it.id != e.id }); editing = null }) { Text("삭제") }
                    }
                    values.value[e.id]?.let { Text("→ $it", style = MaterialTheme.typography.titleMedium) }
                }
            }
        }
        Hint("AI 도 이 목록을 읽을 수 있어요(custom_pid_read). 차종별 PID 는 OBDb·인터넷 자료를 참고하세요 — 앱에는 넣어 두지 않았어요.")
    }
}


// ─────────────────────────── 현장용어 사전 ───────────────────────────
@Composable
fun JargonScreen() {
    val shop by Ui.shopTerms.collectAsStateWithLifecycle()
    var q by remember { mutableStateOf("") }
    Page {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("현장용어 덧붙이기", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            androidx.compose.material3.Switch(checked = shop, onCheckedChange = { on -> Ui.shopTerms.value = on; AppGraph.settings.termStyle = if (on) "shop" else "standard"; dev.semanti.scan.ai.LocalAgent.reset() })
        }
        Hint("켜면 고장코드 설명과 AI 답변의 표준어 옆에 현장용어를 괄호로 붙여요. 예: 산소센서(현장: 오투센서), 변속기 미끄러짐(현장: 미션 스베루). 고객용 리포트에는 안 붙여요.")
        OutlinedTextField(q, { q = it }, label = { Text("찾기 (현장어나 표준어)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        dev.semanti.scan.core.obd.Jargon.TERMS.filter { q.isBlank() || it.field.contains(q) || it.standard.contains(q) || it.meaning.contains(q) }.forEach { t ->
            ListItem(headlineContent = { Text("${t.field}  →  ${t.standard}", fontWeight = FontWeight.Medium) }, supportingContent = { Text(t.meaning) })
        }
    }
}


// ─────────────────────────── 리콜 · 결함 신고 ───────────────────────────
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecallScreen(activity: MainActivity) {
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var make by remember { mutableStateOf(when (conn.brand.name) { "KIA" -> "KIA"; "GENESIS" -> "GENESIS"; else -> "HYUNDAI" }) }
    var model by remember { mutableStateOf("") }
    var year by remember { mutableStateOf(conn.modelYear?.toString() ?: "") }
    var kw by remember { mutableStateOf(AppGraph.lastReport.value?.obdDtcs?.joinToString(" ") { it.code } ?: "") }
    var busy by remember { mutableStateOf(false) }
    var res by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    val http = remember { dev.semanti.scan.core.data.Nhtsa.Get { dev.semanti.scan.Http.get(it) } }
    Page {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("국내 리콜 · 무상수리", style = MaterialTheme.typography.titleMedium)
                Text("자동차리콜센터(국토교통부)에서 차대번호로 조회해요. 차대번호를 복사해 두고 사이트를 열어요.", style = MaterialTheme.typography.bodyMedium)
                Button(onClick = {
                    conn.vin?.let { v -> activity.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("VIN", v)) }
                    activity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(dev.semanti.scan.core.data.KoreaRecall.URL)))
                }) { Text(if (conn.vin != null) "차대번호 복사하고 열기" else "자동차리콜센터 열기") }
            }
        }
        Text("미국 리콜 · 소비자 결함 신고 (NHTSA)", style = MaterialTheme.typography.titleMedium)
        Hint("같은 차가 미국에도 팔렸다면 미국 리콜과 소비자 신고에서 흔한 고장을 볼 수 있어요. 미국 판매 이름으로 적어 주세요(예: 쏘나타 → Sonata, K5 → K5 또는 Optima, 투싼 → Tucson).")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("HYUNDAI", "KIA", "GENESIS").forEach { m -> FilterChip(selected = make == m, onClick = { make = m }, label = { Text(m) }) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(model, { model = it }, label = { Text("모델 (미국 이름)") }, singleLine = true, modifier = Modifier.widthIn(min = 180.dp))
            OutlinedTextField(year, { year = it.filter(Char::isDigit).take(4) }, label = { Text("연식") }, singleLine = true, modifier = Modifier.widthIn(min = 100.dp))
            OutlinedTextField(kw, { kw = it }, label = { Text("거를 말 (고장코드·부품, 띄어쓰기)") }, singleLine = true, modifier = Modifier.widthIn(min = 240.dp))
        }
        Button(enabled = !busy && model.isNotBlank() && year.length == 4, onClick = {
            busy = true; err = null
            scope.launch {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val y = year.toInt()
                        mapOf("recalls" to dev.semanti.scan.core.data.Nhtsa.recalls(http, make, model, y),
                            "complaints" to dev.semanti.scan.core.data.Nhtsa.complaints(http, make, model, y, kw.split(' ', ',').filter { it.isNotBlank() }))
                    }
                }.onSuccess { res = it }.onFailure { err = "조회 실패: ${it.message}" }
                busy = false
            }
        }) { Text(if (busy) "찾는 중…" else "조회") }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        res?.let { r ->
            @Suppress("UNCHECKED_CAST") val recalls = r["recalls"] as List<Map<String, Any?>>
            @Suppress("UNCHECKED_CAST") val cp = r["complaints"] as Map<String, Any?>
            Text("리콜 ${recalls.size}건", style = MaterialTheme.typography.titleSmall)
            recalls.forEach { x -> ListItem(headlineContent = { Text("${x["component"]} · ${x["campaign"]}") }, supportingContent = { Text("${x["summary"] ?: ""}\n조치: ${x["remedy"] ?: "-"}", maxLines = 6) }) }
            Text("소비자 신고 ${cp["total"]}건 중 거른 것 ${cp["matched"]}건", style = MaterialTheme.typography.titleSmall)
            @Suppress("UNCHECKED_CAST") (cp["topComponents"] as List<Map<String, Any?>>).takeIf { it.isNotEmpty() }?.let { tc ->
                Text("신고가 많은 부위: " + tc.joinToString(" · ") { "${it["component"]} ${it["count"]}" }, style = MaterialTheme.typography.bodyMedium)
            }
            @Suppress("UNCHECKED_CAST") (cp["complaints"] as List<Map<String, Any?>>).forEach { c ->
                ListItem(headlineContent = { Text("${c["components"]}") }, supportingContent = { Text("${c["summary"] ?: ""}", maxLines = 5) })
            }
            Hint("출처: NHTSA(미국 도로교통안전국) 공개 데이터. 소비자 신고는 확인되지 않은 경험담(영어)이에요. AI 에게 \"리콜이랑 신고 같이 봐 줘\"라고 하면 요약해 줘요.")
        }
    }
}
