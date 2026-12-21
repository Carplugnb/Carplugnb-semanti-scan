package dev.semanti.scan.ui

import androidx.compose.foundation.layout.wrapContentWidth
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AdapterType
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.elm.CalibrationStep
import dev.semanti.scan.core.vehicle.Brand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("MissingPermission")
@Composable
fun SettingsScreen(activity: MainActivity) {
    val s = AppGraph.settings
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val sig by AppGraph.signalSet.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var type by remember { mutableStateOf(s.adapterType) }
    var msg by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 900.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("설정", style = MaterialTheme.typography.headlineSmall)

        // ── 어댑터
        Section("어댑터") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AdapterType.entries.forEach { t -> FilterChip(selected = type == t, onClick = { type = t; s.adapterType = t }, label = { Text(t.label) }) }
            }
            when (type) {
                AdapterType.BT_CLASSIC -> {
                    val bonded = remember { runCatching { activity.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices?.toList() }.getOrNull().orEmpty() }
                    var sel by remember { mutableStateOf(s.btAddress) }
                    Text("먼저 안드로이드 블루투스 설정에서 ELM327과 페어링해 주세요(PIN 보통 1234 또는 0000).", style = MaterialTheme.typography.bodySmall)
                    bonded.forEach { d ->
                        Row(Modifier.fillMaxWidth().clickable { sel = d.address; s.btAddress = d.address; s.btName = d.name ?: "" }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = sel == d.address, onClick = { sel = d.address; s.btAddress = d.address; s.btName = d.name ?: "" })
                            Text("${d.name ?: "이름 없음"} · ${d.address}")
                        }
                    }
                    if (bonded.isEmpty()) Text("페어링된 기기가 없어요(또는 블루투스 권한이 없어요)", color = MaterialTheme.colorScheme.error)
                }
                AdapterType.BLE -> {
                    val found = remember { mutableStateListOf<Pair<String, String>>() }
                    var sel by remember { mutableStateOf(s.bleAddress) }
                    var scanning by remember { mutableStateOf(false) }
                    OutlinedButton(enabled = !scanning, onClick = {
                        activity.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner?.let { sc ->
                            found.clear(); scanning = true
                            val cb = object : ScanCallback() {
                                override fun onScanResult(callbackType: Int, result: ScanResult) {
                                    val n = result.device.name ?: return
                                    if (found.none { it.second == result.device.address }) found += n to result.device.address
                                }
                            }
                            sc.startScan(cb)
                            scope.launch { delay(8000); runCatching { sc.stopScan(cb) }; scanning = false }
                        }
                    }) { Text(if (scanning) "찾는 중…" else "BLE 어댑터 찾기 (8초)") }
                    found.forEach { (n, a) ->
                        Row(Modifier.fillMaxWidth().clickable { sel = a; s.bleAddress = a; s.bleName = n }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = sel == a, onClick = { sel = a; s.bleAddress = a; s.bleName = n }); Text("$n · $a")
                        }
                    }
                    if (found.isEmpty() && s.bleName.isNotEmpty()) Text("저장된 기기: ${s.bleName}")
                }
                AdapterType.WIFI -> {
                    Field("동글 IP", s.wifiHost) { s.wifiHost = it }
                    Field("포트", s.wifiPort) { s.wifiPort = it }
                    Text("태블릿을 먼저 동글 와이파이(보통 WiFi_OBDII)에 연결해 주세요. 인터넷이 없다는 경고가 떠도 그대로 두세요.", style = MaterialTheme.typography.bodySmall)
                }
                AdapterType.USB -> {
                    Field("속도 (auto 또는 38400 등)", s.usbBaud) { s.usbBaud = it }
                    Text("OTG 케이블로 USB ELM327 을 꽂아 주세요. FTDI·CH340·CP210x·PL2303 칩을 지원해요.", style = MaterialTheme.typography.bodySmall)
                }
                AdapterType.DEMO -> Text("가상 기아 차량(고장 P0300·P0171·C1611)으로 모든 기능을 미리 써 볼 수 있어요.", style = MaterialTheme.typography.bodySmall)
            }
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = conn.busy == null, onClick = { scope.launch { withContext(Dispatchers.IO) { AppGraph.connect(false) } } }) { Text(if (conn.connected) "다시 연결" else "연결") }
                OutlinedButton(enabled = conn.busy == null, onClick = { scope.launch { withContext(Dispatchers.IO) { AppGraph.connect(true) } } }) { Text("어댑터 맞춤 다시 하기") }
                if (conn.connected) OutlinedButton(onClick = { AppGraph.disconnect() }) { Text("끊기") }
            }
            conn.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (conn.steps.isNotEmpty()) {
                HorizontalDivider()
                Text("어댑터 맞춤", style = MaterialTheme.typography.titleSmall)
                conn.steps.forEach { st ->
                    ListItem(headlineContent = { Text("${st.index}. ${st.title}") },
                        supportingContent = { Text(st.detail + if (st.chips.isNotEmpty()) "\n" + st.chips.joinToString("  ") { (n, ok) -> (if (ok) "✓ " else "✗ ") + n } else "") },
                        leadingContent = {
                            Icon(when (st.state) { CalibrationStep.State.OK -> Icons.Outlined.CheckCircle; CalibrationStep.State.WARN -> Icons.Outlined.WarningAmber; CalibrationStep.State.FAIL -> Icons.Outlined.ErrorOutline; else -> Icons.Outlined.HourglassTop }, null,
                                tint = if (st.state == CalibrationStep.State.OK) MaterialTheme.colorScheme.primary else if (st.state == CalibrationStep.State.RUNNING) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.error)
                        })
                }
                conn.calibration?.let { Text("등급 ${it.profile.grade} · ${it.summary}", style = MaterialTheme.typography.titleMedium) }
            }
        }

        // ── 현장 기록
        UpdateSection(activity)
        FieldLogSection(activity)

        // ── 차량
        Section("차량") {
            Text(conn.vin?.let { "차대번호 $it · ${conn.vinSource ?: ""}" } ?: "차대번호를 아직 못 읽었어요", style = MaterialTheme.typography.titleMedium)
            var mv by remember { mutableStateOf(s.manualVin) }
            val mvOk = mv.isBlank() || dev.semanti.scan.core.vehicle.VinReader.valid(mv)
            OutlinedTextField(mv, { mv = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(17); if (mv.isBlank() || dev.semanti.scan.core.vehicle.VinReader.valid(mv)) AppGraph.setManualVin(mv) },
                label = { Text("차대번호 직접 입력 (자동으로 못 읽는 차만)") }, singleLine = true, isError = !mvOk, modifier = Modifier.fillMaxWidth(),
                supportingText = { Text(if (!mvOk) "17자리, 영문 I·O·Q 는 안 들어가요 (${mv.length}/17)" else "앞유리 아래·운전석 문 기둥·자동차등록증에 있어요. 차에서 읽히면 그게 먼저예요.") })
            Text("VIN으로 브랜드를 자동으로 알아내요. 틀렸으면 직접 골라 주세요. 앱 색이 브랜드에 맞춰 바뀌어요.", style = MaterialTheme.typography.bodySmall)
            var brandSel by remember { mutableStateOf(s.brandOverride) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = brandSel.isEmpty(), onClick = { brandSel = ""; AppGraph.setBrand(null) }, label = { Text("자동 (VIN)") })
                Brand.entries.forEach { b -> FilterChip(selected = brandSel == b.name, onClick = { brandSel = b.name; AppGraph.setBrand(b) }, label = { Text(b.label) }) }
            }
            var repo by remember { mutableStateOf(s.obdbRepo) }
            OutlinedTextField(repo, { repo = it }, label = { Text("차종 데이터 (OBDb 저장소 이름, 예: Kia-K5, Hyundai-Kona-Electric)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { scope.launch { msg = withContext(Dispatchers.IO) { runCatching { AppGraph.downloadSignalSet(repo); "불러왔어요" }.getOrElse { "실패: ${it.message}" } } } }) { Text("불러오기") }
                Text(sig?.let { "${it.name} · 신호 ${it.signalCount}개" } ?: "없음", style = MaterialTheme.typography.bodyMedium)
            }
            Text("차종 데이터: OBDb (github.com/OBDb), CC BY-SA 4.0", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            msg?.let { Text(it) }
        }

        // ── AI 다리
        Section("AI 다리 (Claude 앱 · MCP)") {
            BridgeSetupPanel()
            var manual by remember { mutableStateOf(false) }
            androidx.compose.material3.TextButton(onClick = { manual = !manual }) { Text(if (manual) "직접 넣기 접기" else "이미 만든 값이 있으면 직접 넣기") }
            if (manual) {
                Field("다리 주소 (https://…workers.dev)", s.bridgeUrl) { s.bridgeUrl = it }
                Field("폰 토큰 (PHONE_TOKEN)", s.phoneToken, secret = true) { s.phoneToken = it }
                Field("커넥터 비밀값 (MCP_SECRET)", s.mcpSecret, secret = true) { s.mcpSecret = it }
                Text("여기서 바꾼 값은 이 화면을 다시 열면 위 순서에도 반영돼요.", style = MaterialTheme.typography.bodySmall)
            }
        }

        // ── 앱 안 AI
        Section("앱 안 AI") {
            var be by remember { mutableStateOf(s.aiBackend) }
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = be == "local", onClick = { be = "local"; s.aiBackend = be }, label = { Text("기기 안 모델(오프라인)") })
                FilterChip(selected = be == "anthropic", onClick = { be = "anthropic"; s.aiBackend = be }, label = { Text("Claude API") })
                FilterChip(selected = be == "openai", onClick = { be = "openai"; s.aiBackend = be }, label = { Text("OpenAI 호환 (Ollama 등)") })
            }
            if (be == "local") LocalModelPanel()
            else {
                Field("모델", s.aiModel) { s.aiModel = it }
                Field("API 키", s.apiKey, secret = true) { s.apiKey = it }
                if (be == "openai") Field("서버 주소", s.aiBaseUrl) { s.aiBaseUrl = it }
            }
        }

        // ── 소리 분석 · 화면
        Section("소리 분석 · 화면 · 용어") {
            Field("실린더 수", s.cylinders) { s.cylinders = it }
            Field("타이어 둘레 (m)", s.tireCircM) { s.tireCircM = it }
            Field("배기량 (L, 센서 진단용)", s.displacementL) { s.displacementL = it }
            Field("차종 이름 (정비 기록용)", s.vehicleModel) { s.vehicleModel = it }
            Field("소리·데이터 시간차 보정 (ms, 보통 0 — 자동으로 맞춰요)", s.nvhOffsetMs) { s.nvhOffsetMs = it }
            var ts by remember { mutableStateOf(s.termStyle) }
            Text("용어", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("standard" to "표준어", "shop" to "현장용어 덧붙이기 (찐빠·스베루·야마…)").forEach { (k, l) ->
                    FilterChip(selected = ts == k, onClick = { ts = k; s.termStyle = k; Ui.shopTerms.value = k == "shop"; dev.semanti.scan.ai.LocalAgent.reset() }, label = { Text(l) })
                }
            }
            Text("켜면 고장코드 설명과 AI 답변에서 표준어 옆에 현장용어를 괄호로 붙여요. 예: 변속기(현장: 미션). 고객용 리포트에는 안 붙여요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            var dm by remember { mutableStateOf(s.darkMode) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("system" to "시스템", "light" to "밝게", "dark" to "어둡게").forEach { (k, l) ->
                    FilterChip(selected = dm == k, onClick = { dm = k; s.darkMode = k; Ui.dark.value = k }, label = { Text(l) })
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun Field(label: String, initial: String, secret: Boolean = false, save: (String) -> Unit) {
    var v by remember { mutableStateOf(initial) }
    OutlinedTextField(v, { v = it; save(it) }, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
}


/** 기기 안 모델: 램으로 추천, 내려받기·고르기·지우기 */
@Composable
internal fun LocalModelPanel() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val dl by dev.semanti.scan.ai.LocalModels.download.collectAsStateWithLifecycle()
    val ram = remember { dev.semanti.scan.ai.LocalModels.ramGb(ctx) }
    val rec = remember { dev.semanti.scan.ai.LocalModels.recommended(ctx) }
    var selected by remember { mutableStateOf(AppGraph.settings.localModel) }
    var tick by remember { mutableStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("이 기기 램 %.1fGB · 남은 저장공간 %.1fGB".format(ram, dev.semanti.scan.ai.LocalModels.freeGb(ctx)), style = MaterialTheme.typography.bodyMedium)
        Text(rec?.let { "추천: ${it.name}" } ?: "램이 작아서 기기 안 모델은 권하지 않아요. Claude(다리·API)를 쓰세요.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("인터넷 없이 고장코드 설명·센서 진단 풀이·간단한 점검 안내를 해요. 여러 신호를 엮는 깊은 분석은 Claude가 더 정확해요. 모델은 Wi-Fi에서 받으세요(1.6~3.7GB).",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        dev.semanti.scan.ai.LocalModels.CATALOG.forEach { m ->
            key(m.id, tick, dl) {
                val ready = dev.semanti.scan.ai.LocalModels.isReady(ctx, m)
                val mine = dl?.takeIf { it.id == m.id }
                androidx.compose.material3.ListItem(
                    headlineContent = { Text(m.name + (if (m == rec) " · 추천" else "") + (if (selected == m.id && ready) " · 사용 중" else "")) },
                    supportingContent = {
                        Column {
                            Text("${"%.1f".format(m.sizeMb / 1024.0)}GB · 램 ${m.minRamGb}GB 이상 · ${m.note}")
                            when {
                                mine?.error != null -> Text("실패: ${mine.error} (다시 누르면 이어받아요)", color = MaterialTheme.colorScheme.error)
                                mine != null && !mine.finished && mine.total > 0 -> {
                                    androidx.compose.material3.LinearProgressIndicator(progress = { mine.done.toFloat() / mine.total }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                                    Text("%.2f / %.2f GB".format(mine.done / 1e9, mine.total / 1e9), style = MaterialTheme.typography.bodySmall)
                                }
                                mine != null && !mine.finished -> Text("연결 중…", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    },
                    trailingContent = {
                        Row {
                            when {
                                ready && selected != m.id -> TextButton(onClick = { AppGraph.settings.localModel = m.id; selected = m.id; dev.semanti.scan.ai.LocalAgent.unload() }) { Text("쓰기") }
                                ready -> TextButton(onClick = { dev.semanti.scan.ai.LocalModels.delete(ctx, m); selected = AppGraph.settings.localModel; tick++ }) { Text("지우기") }
                                mine != null && !mine.finished && mine.error == null -> TextButton(onClick = { dev.semanti.scan.ai.LocalModels.cancel() }) { Text("멈춤") }
                                else -> TextButton(enabled = dl == null || dl?.finished == true || dl?.error != null, onClick = { dev.semanti.scan.ai.LocalModels.start(ctx, m) }) { Text("받기") }
                            }
                        }
                    })
            }
        }
        Text("모델: Google Gemma 4, Alibaba Qwen2.5·Qwen3.5 (Apache-2.0) · LiteRT-LM 형식으로 Hugging Face 에서 받아요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 현장 기록: PC 없이 차에서 생긴 문제를 그대로 보내기 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FieldLogSection(activity: MainActivity) {
    val s = AppGraph.settings
    var on by remember { mutableStateOf(s.fieldLog != "0") }
    var size by remember { mutableStateOf(runCatching { dev.semanti.scan.FieldLog.flush() }.let { dev.semanti.scan.FieldLog.sizeBytes() }) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun share(zip: Boolean) {
        busy = true; note = null
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = java.io.File(activity.cacheDir, "exports").apply { mkdirs() }
                    val stamp = java.text.SimpleDateFormat("MMdd_HHmm", java.util.Locale.KOREA).format(java.util.Date())
                    val info = AppGraph.fieldInfo()
                    if (zip) java.io.File(dir, "SemantiScan_기록_$stamp.zip").also { dev.semanti.scan.FieldLog.zipTo(it, info) }
                    else java.io.File(dir, "SemantiScan_기록_$stamp.txt").also { it.writeText(dev.semanti.scan.FieldLog.summary(info)) }
                }
            }
            busy = false
            r.onSuccess { f ->
                s.lastCrash = System.currentTimeMillis().toString()
                val uri = androidx.core.content.FileProvider.getUriForFile(activity, activity.packageName + ".files", f)
                activity.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType(if (zip) "application/zip" else "text/plain").putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), "현장 기록 보내기"))
                note = "${f.name} (${f.length() / 1024}KB)"
            }.onFailure { note = "만들기 실패: ${it.message}" }
        }
    }
    Section("현장 기록 (PC 없이 문제 보내기)") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("차와 주고받은 통신·앱에서 일어난 일을 이 기기에 남겨요", style = MaterialTheme.typography.bodyMedium)
                Text("지금 ${size / 1024}KB · 최대 약 8MB · 보내기를 누를 때만 밖으로 나가요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(on, { v -> on = v; s.fieldLog = if (v) "1" else "0"; dev.semanti.scan.FieldLog.enabled = v })
        }
        Text("차에 꽂고 쓰다가 이상한 순간에 캡처(카메라) 버튼이나 마커를 누르면 그 시점이 기록에 표시돼요. 끝나고 '기록 보내기'를 눌러 Claude 앱 채팅에 첨부하면 돼요. 비밀번호·API 키·차량번호·메모는 들어가지 않고, 차대번호(VIN)는 들어가요.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !busy, onClick = { share(false) }) { Text(if (busy) "만드는 중…" else "기록 보내기 (요약)") }
            OutlinedButton(enabled = !busy, onClick = { share(true) }) { Text("원본 전체 (zip)") }
            TextButton(enabled = !busy, onClick = { dev.semanti.scan.FieldLog.clear(); size = dev.semanti.scan.FieldLog.sizeBytes(); note = "기록을 지웠어요" }) { Text("지우기") }
        }
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    }
}

/** 앱 업데이트: 새 빌드 확인 → 받기(진행률) → 시스템 설치 창 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpdateSection(activity: MainActivity) {
    val s = AppGraph.settings
    val st by dev.semanti.scan.AppUpdater.state.collectAsStateWithLifecycle()
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var auto by remember { mutableStateOf(s.autoUpdate != "0") }
    var askPerm by remember { mutableStateOf(false) }
    var confirmConnected by remember { mutableStateOf<java.io.File?>(null) }
    val U = dev.semanti.scan.AppUpdater
    fun check() = scope.launch { withContext(Dispatchers.IO) { U.check() } }
    fun install(f: java.io.File) {
        if (!U.canInstall(activity)) { askPerm = true; return }
        if (conn.connected) { confirmConnected = f; return }
        U.install(activity, f)
    }
    Section("앱 업데이트") {
        Text("지금 버전 ${U.current}", style = MaterialTheme.typography.bodyMedium)
        when (val x = st) {
            is dev.semanti.scan.AppUpdater.State.Checking -> Text("확인하는 중…", style = MaterialTheme.typography.bodySmall)
            is dev.semanti.scan.AppUpdater.State.UpToDate -> Text("최신 버전이에요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            is dev.semanti.scan.AppUpdater.State.Available -> UpdateNotes(x.info)
            is dev.semanti.scan.AppUpdater.State.Downloading -> {
                UpdateNotes(x.info)
                androidx.compose.material3.LinearProgressIndicator(progress = { if (x.total > 0) (x.done.toFloat() / x.total).coerceIn(0f, 1f) else 0f }, modifier = Modifier.fillMaxWidth())
                Text("받는 중 ${x.done / 1048576}MB / ${x.total / 1048576}MB", style = MaterialTheme.typography.bodySmall)
            }
            is dev.semanti.scan.AppUpdater.State.Ready -> { UpdateNotes(x.info); Text("받기 끝 · 확인 완료(SHA-256)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            is dev.semanti.scan.AppUpdater.State.Failed -> Text(x.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            else -> {}
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (val x = st) {
                is dev.semanti.scan.AppUpdater.State.Available -> Button(onClick = { scope.launch { withContext(Dispatchers.IO) { U.download(activity, x.info) } } }) { Text("받기 (${x.info.size / 1048576}MB)") }
                is dev.semanti.scan.AppUpdater.State.Ready -> Button(onClick = { install(x.file) }) { Text("설치") }
                is dev.semanti.scan.AppUpdater.State.Failed -> x.info?.let { i -> Button(onClick = { scope.launch { withContext(Dispatchers.IO) { U.download(activity, i) } } }) { Text("다시 받기") } }
                else -> {}
            }
            OutlinedButton(enabled = st !is dev.semanti.scan.AppUpdater.State.Checking && st !is dev.semanti.scan.AppUpdater.State.Downloading, onClick = { check() }) { Text("업데이트 확인") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("하루 한 번 자동으로 확인 (받기·설치는 직접)", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(auto, { v -> auto = v; s.autoUpdate = if (v) "1" else "0" })
        }
        Text("설치하면 앱이 다시 시작돼요. 차량 기록·설정·현장 기록은 그대로 남아요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (askPerm) AlertDialog(onDismissRequest = { askPerm = false }, title = { Text("설치 허용이 필요해요") },
        text = { Text("안드로이드가 이 앱에서 받은 APK 를 설치해도 되는지 한 번 물어봐요. 다음 화면에서 'Semanti Scan'의 '이 출처 허용'을 켜고 돌아와서 다시 '설치'를 눌러 주세요.") },
        confirmButton = { Button(onClick = { askPerm = false; U.openInstallPermission(activity) }) { Text("설정 열기") } },
        dismissButton = { TextButton(onClick = { askPerm = false }) { Text("취소") } })
    confirmConnected?.let { f ->
        AlertDialog(onDismissRequest = { confirmConnected = null }, title = { Text("차와 연결되어 있어요") },
            text = { Text("설치하면 앱이 다시 시작되면서 연결과 진행 중인 측정·녹화가 끊겨요. 지금 설치할까요?") },
            confirmButton = { Button(onClick = { confirmConnected = null; U.install(activity, f) }) { Text("설치") } },
            dismissButton = { TextButton(onClick = { confirmConnected = null }) { Text("나중에") } })
    }
}

@Composable
private fun UpdateNotes(info: dev.semanti.scan.core.update.UpdateInfo) {
    Text("새 버전 #${info.build} · ${info.short}", style = MaterialTheme.typography.titleSmall)
    info.notes.take(6).forEach { Text("· $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}
