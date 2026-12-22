package dev.semanti.scan.ui

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BluetoothDisabled
import androidx.compose.material.icons.outlined.BluetoothSearching
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AdapterType
import dev.semanti.scan.AppGraph
import dev.semanti.scan.AppUpdater
import dev.semanti.scan.BuildConfig
import dev.semanti.scan.FieldLog
import dev.semanti.scan.core.elm.CalibrationStep
import dev.semanti.scan.core.obd.SensorDiagnosis.Level
import dev.semanti.scan.core.update.UpdateInfo
import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.VinReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private class Pane(val id: String, val title: String, val note: String, val icon: ImageVector)

private val PANES = listOf(
    Pane("link", "통신 연결", "진단기 고르기 · 연결 · 어댑터 맞춤", Icons.Outlined.Bluetooth),
    Pane("car", "차량 정보", "차대번호 · 제조사 · 배기량", Icons.Outlined.DirectionsCar),
    Pane("ai", "AI", "쓸 AI 고르기 · 모델 받기 · Claude 앱 연결", Icons.Outlined.SmartToy),
    Pane("view", "화면 · 용어", "밝기 · 현장용어", Icons.Outlined.TextFields),
    Pane("update", "업데이트", "새 버전 확인 · 받기 · 설치", Icons.Outlined.SystemUpdate),
    Pane("log", "현장 기록", "문제가 생겼을 때 기록 보내기", Icons.Outlined.History),
    Pane("about", "앱 정보", "버전 · 데이터 출처", Icons.Outlined.Info),
)

fun settingsTitle(pane: String?): String = PANES.firstOrNull { it.id == pane }?.let { "환경설정 · ${it.title}" } ?: "환경설정"

/** 환경설정: 넓은 화면은 위쪽 탭, 폰은 목록에서 골라 들어가요 */
@Composable
fun SettingsScreen(activity: MainActivity) {
    val place by Ui.place.collectAsStateWithLifecycle()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > 760.dp
        val id = place.tool.takeIf { place.tab == Tab.SETTINGS } ?: if (wide) "link" else null
        if (id == null) PaneList() else {
            val tabs = if (wide) PANES.map { it.title } else emptyList(); val tab = PANES.indexOfFirst { it.id == id }; val on: (Int) -> Unit = { Ui.setPane(PANES[it].id) }
            when (id) {
                "link" -> LinkPane(activity, tabs, tab, on); "car" -> CarPane(tabs, tab, on); "ai" -> AiPane(activity, tabs, tab, on); "view" -> ViewPane(tabs, tab, on)
                "update" -> UpdatePane(activity, tabs, tab, on); "log" -> LogPane(activity, tabs, tab, on); else -> AboutPane(activity, tabs, tab, on)
            }
        }
    }
}

@Composable
private fun PaneList() = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
    PANES.forEachIndexed { i, p -> TableRow(i, minHeight = 64.dp, onClick = { Ui.openSettings(p.id) }) {
        Icon(p.icon, null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f).padding(start = 16.dp)) { Text(p.title, style = MaterialTheme.typography.titleMedium); Text(p.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    } }
}

// ─────────── 통신 연결 ───────────

private val OBD_NAME = Regex("obd|elm|v-?link|vgate|icar|carista|veepeak|konnwei|autel|scan|bluedriver|obdlink|stn", RegexOption.IGNORE_CASE)

@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("MissingPermission")
@Composable
private fun LinkPane(activity: MainActivity, tabs: List<String>, tab: Int, onTab: (Int) -> Unit) {
    val s = AppGraph.settings; val c by AppGraph.conn.collectAsStateWithLifecycle(); val scope = rememberCoroutineScope()
    var type by remember { mutableStateOf(s.adapterType) }; var tick by remember { mutableIntStateOf(0) }
    val allowed = remember(tick) { Build.VERSION.SDK_INT < 31 || ContextCompat.checkSelfPermission(activity, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED }
    val adapter = remember { activity.getSystemService(BluetoothManager::class.java)?.adapter }
    val bonded = remember(tick, type) { if (!allowed) emptyList() else runCatching { adapter?.bondedDevices?.toList() }.getOrNull().orEmpty().sortedByDescending { OBD_NAME.containsMatchIn(it.name ?: "") } }
    val found = remember { mutableStateListOf<Pair<String, String>>() }; var scanning by remember { mutableStateOf(false) }
    var sel by remember(type) { mutableStateOf(if (type == AdapterType.BLE) s.bleAddress else s.btAddress) }
    fun link(calibrate: Boolean) { scope.launch { withContext(Dispatchers.IO) { AppGraph.connect(calibrate) } } }
    fun ble() { val sc = adapter?.bluetoothLeScanner ?: return; found.clear(); scanning = true
        val cb = object : ScanCallback() { override fun onScanResult(callbackType: Int, result: ScanResult) { val n = result.device.name ?: return; if (found.none { it.second == result.device.address }) found += n to result.device.address } }
        runCatching { sc.startScan(cb) }; scope.launch { delay(8000); runCatching { sc.stopScan(cb) }; scanning = false } }
    ToolPage(tabs = tabs, tab = tab, onTab = onTab, keys = listOfNotNull(
        FKey(if (c.busy != null) "연결 중" else if (c.connected) "다시 연결" else "통신 연결", Icons.Outlined.Bluetooth, enabled = c.busy == null) { link(false) },
        if (type == AdapterType.BLE) FKey(if (scanning) "찾는 중" else "진단기 찾기", Icons.Outlined.BluetoothSearching, enabled = !scanning && allowed) { ble() } else null,
        if (type == AdapterType.BT_CLASSIC) FKey("블루투스 설정", Icons.Outlined.Settings) { runCatching { activity.startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) }; tick++ } else null,
        if (type == AdapterType.BT_CLASSIC) FKey("목록 새로", Icons.Outlined.Refresh) { tick++ } else null,
        FKey("어댑터 맞춤", Icons.Outlined.Tune, enabled = c.busy == null) { link(true) },
        FKey("통신 끊기", Icons.Outlined.BluetoothDisabled, enabled = c.connected) { AppGraph.disconnect() },
    )) {
        Block { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { AdapterType.entries.forEach { t -> FilterChip(selected = type == t, onClick = { type = t; s.adapterType = t }, label = { Text(t.label) }) } } }
        StatusLine(c.busy, c.error)
        if (!allowed && type in setOf(AdapterType.BT_CLASSIC, AdapterType.BLE)) Block {
            Text("블루투스 권한이 없어서 진단기를 볼 수 없어요", color = MaterialTheme.colorScheme.error)
            Line { Button(onClick = { activity.askPermissions(); tick++ }) { Text("권한 허용") }; TextButton(onClick = { activity.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))) }) { Text("앱 설정 열기") }; TextButton(onClick = { tick++ }) { Text("다시 확인") } }
        }
        @Composable fun device(i: Int, name: String, addr: String, pick: () -> Unit) = TableRow(i, selected = sel == addr, onClick = pick) { RadioButton(sel == addr, null)
            Column(Modifier.weight(1f).padding(start = 8.dp)) { Text(name, fontWeight = FontWeight.Medium); Text(addr, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (OBD_NAME.containsMatchIn(name)) Text("진단기 이름", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
        when (type) {
            AdapterType.BT_CLASSIC -> {
                TableHead { HeadCell("페어링한 기기", Modifier.weight(1f)) }
                if (bonded.isEmpty() && allowed) EmptyBody("페어링한 진단기가 없어요", "아래 '블루투스 설정'에서 ELM327 을 먼저 페어링해 주세요. PIN 은 보통 1234 또는 0000 이에요")
                bonded.forEachIndexed { i, d -> device(i, d.name ?: "이름 없음", d.address) { sel = d.address; s.btAddress = d.address; s.btName = d.name ?: "" } }
            }
            AdapterType.BLE -> {
                TableHead { HeadCell("블루투스 LE 진단기", Modifier.weight(1f)) }
                val list = (found.toList() + listOf(s.bleName to s.bleAddress).filter { it.second.isNotBlank() && found.none { f -> f.second == it.second } }).sortedByDescending { OBD_NAME.containsMatchIn(it.first) }
                if (list.isEmpty()) EmptyBody(if (scanning) "찾는 중이에요" else "아래 '진단기 찾기'를 눌러 주세요", "차에 꽂고 키 ON 상태에서 찾으면 잘 보여요")
                list.forEachIndexed { i, (n, a) -> device(i, n.ifBlank { "저장한 기기" }, a) { sel = a; s.bleAddress = a; s.bleName = n } }
            }
            AdapterType.WIFI -> Block { Text("태블릿을 먼저 진단기 와이파이(보통 WiFi_OBDII)에 연결해 주세요. 인터넷이 없다는 알림은 그대로 두세요.", style = MaterialTheme.typography.bodyMedium)
                Line { Field("진단기 IP", s.wifiHost, Modifier.weight(1f)) { s.wifiHost = it }; Field("포트", s.wifiPort, Modifier.width(120.dp), number = true) { s.wifiPort = it } } }
            AdapterType.USB -> Block { Text("OTG 케이블로 USB ELM327 을 꽂아 주세요. FTDI · CH340 · CP210x · PL2303 칩을 지원해요.", style = MaterialTheme.typography.bodyMedium); Field("속도 (auto 또는 38400 등)", s.usbBaud, Modifier.widthIn(max = 260.dp)) { s.usbBaud = it } }
            AdapterType.DEMO -> Note("차 없이 모든 화면을 써 볼 수 있는 가상 차량이에요(기아 · 고장 P0300 · P0171 · C1611). 실제 차에 꽂을 때는 위에서 연결 방식을 바꾸세요.")
        }
        if (c.connected) { TableHead { HeadCell("연결 상태", Modifier.weight(1f)); HeadCell("", Modifier.weight(1f)) }
            KvRow(0, "진단기", listOfNotNull(c.adapterLabel, AppGraph.elm?.version).filter { it.isNotBlank() }.joinToString(" · ")); KvRow(1, "통신 방식", c.protocol); KvRow(2, "차량 전압", c.voltage?.let { "%.1f V".format(it) } ?: "–")
            c.grade?.let { KvRow(3, "어댑터 등급", it.toString() + if (c.clone) " · 복제품 같아요" else "", if (it <= 'B') Level.OK else Level.WARN) } }
        if (c.steps.isNotEmpty()) { TableHead { HeadCell("어댑터 맞춤", Modifier.weight(1f)); HeadCell("결과", Modifier.width(56.dp)) }
            c.steps.forEachIndexed { i, st -> TableRow(i) { Column(Modifier.weight(1f)) { Text("${st.index}. ${st.title}"); if (st.detail.isNotBlank()) Text(st.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (st.chips.isNotEmpty()) Text(st.chips.joinToString("  ") { (n, ok) -> (if (ok) "O " else "X ") + n }, style = MaterialTheme.typography.bodySmall) }
                Text(when (st.state) { CalibrationStep.State.OK -> "정상"; CalibrationStep.State.WARN -> "주의"; CalibrationStep.State.FAIL -> "실패"; else -> "…" }, Modifier.width(56.dp), style = MaterialTheme.typography.labelLarge, color = when (st.state) { CalibrationStep.State.OK -> MaterialTheme.colorScheme.primary; CalibrationStep.State.WARN -> MaterialTheme.colorScheme.tertiary; CalibrationStep.State.FAIL -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.onSurfaceVariant }) } }
            c.calibration?.let { Note("등급 ${it.profile.grade} · ${it.summary}") } }
    }
}

// ─────────── 차량 정보 ───────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CarPane(tabs: List<String>, tab: Int, onTab: (Int) -> Unit) {
    val s = AppGraph.settings; val c by AppGraph.conn.collectAsStateWithLifecycle(); val v by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    var mv by remember { mutableStateOf(s.manualVin) }; val ok = mv.isBlank() || VinReader.valid(mv); var brand by remember { mutableStateOf(s.brandOverride) }
    ToolPage(tabs = tabs, tab = tab, onTab = onTab, keys = listOf(FKey("차종 선택", Icons.Outlined.DirectionsCar) { Ui.selectVehicle.value = true }, FKey("차량 기록", Icons.Outlined.History) { Ui.openTool("vehicles") })) {
        TableHead { HeadCell("지금 차", Modifier.weight(1f)); HeadCell("", Modifier.weight(1f)) }
        KvRow(0, "차종", v?.title?.ifBlank { null } ?: "아직 안 골랐어요"); KvRow(1, "차대번호", c.vin ?: "읽지 못했어요", note = c.vinSource ?: "")
        PaneTitle("차대번호 직접 입력")
        Block { OutlinedTextField(mv, { mv = it.uppercase().filter { ch -> ch.isLetterOrDigit() }.take(17); if (mv.isBlank() || VinReader.valid(mv)) AppGraph.setManualVin(mv) }, label = { Text("차에서 저절로 안 읽힐 때만") }, singleLine = true, isError = !ok, modifier = Modifier.fillMaxWidth(),
            supportingText = { Text(if (!ok) "17자리, 영문 I·O·Q 는 안 들어가요 (${mv.length}/17)" else "앞유리 아래 · 운전석 문 기둥 · 자동차등록증에 있어요") }) }
        PaneTitle("제조사")
        Block { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(selected = brand.isEmpty(), onClick = { brand = ""; AppGraph.setBrand(null) }, label = { Text("자동 (차대번호)") }); Brand.entries.forEach { b -> FilterChip(selected = brand == b.name, onClick = { brand = b.name; AppGraph.setBrand(b) }, label = { Text(b.label) }) } } }
        PaneTitle("진단 계산에 쓰는 값")
        Block { FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("배기량 L (공기량 판정)", s.displacementL, Modifier.width(200.dp), number = true) { s.displacementL = it }; Field("실린더 수 (소리 분석)", s.cylinders, Modifier.width(200.dp), number = true) { s.cylinders = it }
            Field("타이어 둘레 m (바퀴 차수)", s.tireCircM, Modifier.width(200.dp), number = true) { s.tireCircM = it }; Field("소리 시간차 보정 ms", s.nvhOffsetMs, Modifier.width(200.dp), number = true) { s.nvhOffsetMs = it }
        }; Text("차종을 고르면 저절로 채워져요. 타이어 둘레는 도구 › 유틸리티 › 계산기에서 구할 수 있어요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

// ─────────── 화면 · 용어 ───────────

@Composable
private fun ViewPane(tabs: List<String>, tab: Int, onTab: (Int) -> Unit) {
    val s = AppGraph.settings; val dark by Ui.dark.collectAsStateWithLifecycle(); val shop by Ui.shopTerms.collectAsStateWithLifecycle()
    ToolPage(tabs = tabs, tab = tab, onTab = onTab, keys = emptyList()) {
        TableHead { HeadCell("화면 밝기", Modifier.weight(1f)) }
        listOf("system" to "기기 설정 따라가기", "light" to "밝게", "dark" to "어둡게 (야간 작업)").forEachIndexed { i, (k, l) -> TableRow(i, selected = dark == k, onClick = { s.darkMode = k; Ui.dark.value = k }) { RadioButton(dark == k, null); Text(l, Modifier.padding(start = 8.dp)) } }
        TableHead { HeadCell("용어", Modifier.weight(1f)) }
        TableRow(0, minHeight = 60.dp, onClick = { setShopTerms(!shop) }) { Column(Modifier.weight(1f)) { Text("현장용어 덧붙이기"); Text("고장코드 설명과 AI 답에 괄호로 붙여요. 예: 변속기(현장: 미션). 고객용 리포트에는 안 붙여요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Switch(shop, { setShopTerms(it) }) }
    }
}

@Composable
private fun Field(label: String, initial: String, modifier: Modifier = Modifier.fillMaxWidth(), secret: Boolean = false, number: Boolean = false, save: (String) -> Unit) {
    var v by remember { mutableStateOf(initial) }
    OutlinedTextField(v, { v = it; save(it) }, label = { Text(label) }, singleLine = true, modifier = modifier, visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Decimal) else KeyboardOptions.Default)
}

// ─────────── 업데이트 ───────────

/** 새 빌드 확인 → 받기(진행률) → 시스템 설치 창 */
@Composable
private fun UpdatePane(activity: MainActivity, tabs: List<String>, tab: Int, onTab: (Int) -> Unit) {
    val s = AppGraph.settings; val st by AppUpdater.state.collectAsStateWithLifecycle(); val conn by AppGraph.conn.collectAsStateWithLifecycle(); val scope = rememberCoroutineScope()
    var auto by remember { mutableStateOf(s.autoUpdate != "0") }; var askPerm by remember { mutableStateOf(false) }; var confirm by remember { mutableStateOf<File?>(null) }
    fun install(f: File) { if (!AppUpdater.canInstall(activity)) askPerm = true else if (conn.connected && AppGraph.demoCar == null) confirm = f else AppUpdater.install(activity, f) }
    fun download(i: UpdateInfo) = scope.launch { withContext(Dispatchers.IO) { AppUpdater.download(activity, i) } }
    val x = st; val working = x is AppUpdater.State.Checking || x is AppUpdater.State.Downloading
    ToolPage(tabs = tabs, tab = tab, onTab = onTab, keys = listOfNotNull(
        when (x) { is AppUpdater.State.Available -> FKey("받기 ${x.info.size / 1048576}MB", Icons.Outlined.Download) { download(x.info) }; is AppUpdater.State.Ready -> FKey("설치", Icons.Outlined.InstallMobile) { install(x.file) }
            is AppUpdater.State.Failed -> x.info?.let { i -> FKey("다시 받기", Icons.Outlined.Download) { download(i) } }; else -> null },
        FKey("업데이트 확인", Icons.Outlined.Refresh, enabled = !working) { scope.launch { withContext(Dispatchers.IO) { AppUpdater.check() } } })) {
        TableHead { HeadCell("버전", Modifier.weight(1f)); HeadCell("", Modifier.weight(1f)) }
        KvRow(0, "지금 버전", AppUpdater.current)
        val info = when (x) { is AppUpdater.State.Available -> x.info; is AppUpdater.State.Downloading -> x.info; is AppUpdater.State.Ready -> x.info; is AppUpdater.State.Failed -> x.info; else -> null }
        info?.let { KvRow(1, "새 버전", "#${it.build} · ${it.short}") } ?: if (x is AppUpdater.State.UpToDate) KvRow(1, "새 버전", "최신이에요", Level.OK) else Unit
        StatusLine(when (x) { is AppUpdater.State.Checking -> "확인하는 중…"; is AppUpdater.State.Downloading -> "받는 중 ${x.done / 1048576}MB / ${x.total / 1048576}MB"; else -> null }, (x as? AppUpdater.State.Failed)?.message, if (x is AppUpdater.State.Ready) "다 받았어요. 원본과 같은 파일이에요(SHA-256 확인)" else null,
            (x as? AppUpdater.State.Downloading)?.let { if (it.total > 0) (it.done.toFloat() / it.total).coerceIn(0f, 1f) else 0f })
        info?.notes?.takeIf { it.isNotEmpty() }?.let { n -> TableHead { HeadCell("바뀐 것", Modifier.weight(1f)) }; n.take(8).forEachIndexed { i, t -> TableRow(i, minHeight = 38.dp) { Text(t, style = MaterialTheme.typography.bodyMedium) } } }
        TableHead { HeadCell("설정", Modifier.weight(1f)) }
        TableRow(0, minHeight = 56.dp) { Column(Modifier.weight(1f)) { Text("하루 한 번 저절로 확인"); Text("받기와 설치는 직접 눌러야 해요. 설치해도 차량 기록과 설정은 그대로 남아요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Switch(auto, { auto = it; s.autoUpdate = if (it) "1" else "0" }) }
    }
    if (askPerm) AlertDialog(onDismissRequest = { askPerm = false }, title = { Text("설치 허용이 필요해요") }, text = { Text("다음 화면에서 'Semanti Scan'의 '이 출처 허용'을 켜고 돌아와서 다시 '설치'를 눌러 주세요.") },
        confirmButton = { Button(onClick = { askPerm = false; AppUpdater.openInstallPermission(activity) }) { Text("설정 열기") } }, dismissButton = { TextButton(onClick = { askPerm = false }) { Text("취소") } })
    confirm?.let { f -> AlertDialog(onDismissRequest = { confirm = null }, title = { Text("차와 연결되어 있어요") }, text = { Text("설치하면 앱이 다시 시작되면서 연결과 측정·녹화가 끊겨요. 지금 설치할까요?") },
        confirmButton = { Button(onClick = { confirm = null; AppUpdater.install(activity, f) }) { Text("설치") } }, dismissButton = { TextButton(onClick = { confirm = null }) { Text("나중에") } }) }
}

// ─────────── 현장 기록 ───────────

/** PC 없이 차에서 생긴 문제를 그대로 보내기 */
@Composable
private fun LogPane(activity: MainActivity, tabs: List<String>, tab: Int, onTab: (Int) -> Unit) {
    val s = AppGraph.settings; val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(s.fieldLog != "0") }; var size by remember { mutableStateOf(runCatching { FieldLog.flush() }.let { FieldLog.sizeBytes() }) }
    var busy by remember { mutableStateOf<String?>(null) }; var msg by remember { mutableStateOf<String?>(null) }; var err by remember { mutableStateOf<String?>(null) }
    fun share(zip: Boolean) { busy = "기록 만드는 중…"; msg = null; err = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching {
                val dir = File(activity.cacheDir, "exports").apply { mkdirs() }; val stamp = SimpleDateFormat("MMdd_HHmm", Locale.KOREA).format(Date()); val info = AppGraph.fieldInfo()
                if (zip) File(dir, "SemantiScan_기록_$stamp.zip").also { FieldLog.zipTo(it, info) } else File(dir, "SemantiScan_기록_$stamp.txt").also { it.writeText(FieldLog.summary(info)) }
            } }
            busy = null
            r.onSuccess { f -> s.lastCrash = System.currentTimeMillis().toString()
                val uri = FileProvider.getUriForFile(activity, activity.packageName + ".files", f)
                activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(if (zip) "application/zip" else "text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "현장 기록 보내기"))
                msg = "${f.name} (${f.length() / 1024}KB)" }.onFailure { err = "기록을 만들지 못했어요: ${it.message}" }
        } }
    ToolPage(tabs = tabs, tab = tab, onTab = onTab, keys = listOf(FKey("기록 보내기", Icons.Outlined.Share, enabled = busy == null) { share(false) }, FKey("원본 전체", Icons.Outlined.FolderZip, enabled = busy == null) { share(true) },
        FKey("지우기", Icons.Outlined.DeleteOutline, hold = true, danger = true) { FieldLog.clear(); size = FieldLog.sizeBytes(); msg = "기록을 지웠어요" })) {
        if (remember { FieldLog.unseenCrash() }) Note("지난번에 앱이 갑자기 꺼졌어요. '기록 보내기'를 누르고 Claude 앱 채팅에 붙여 주면 원인을 찾을 수 있어요.", error = true)
        StatusLine(busy, err, msg)
        TableHead { HeadCell("기록", Modifier.weight(1f)); HeadCell("", Modifier.weight(1f)) }
        KvRow(0, "모인 기록", "${size / 1024}KB", note = "최대 약 8MB, 오래된 것부터 지워져요")
        TableRow(1, minHeight = 56.dp) { Column(Modifier.weight(1f)) { Text("기록 남기기"); Text("차와 주고받은 통신과 앱에서 일어난 일을 이 기기에만 남겨요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Switch(on, { on = it; s.fieldLog = if (it) "1" else "0"; FieldLog.enabled = it }) }
        Note("차에서 이상한 순간에 위쪽 카메라 단추를 누르면 그 시점이 기록에 표시돼요. 끝나고 '기록 보내기'를 누르세요. 비밀번호 · API 키 · 차량번호 · 메모는 들어가지 않고, 차대번호는 들어가요.")
    }
}

// ─────────── 앱 정보 ───────────

@Composable
private fun AboutPane(activity: MainActivity, tabs: List<String>, tab: Int, onTab: (Int) -> Unit) {
    fun open(u: String) { runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } }
    ToolPage(tabs = tabs, tab = tab, onTab = onTab, keys = listOf(FKey("소스 코드", Icons.AutoMirrored.Outlined.OpenInNew) { open(REPO) }, FKey("문제 알리기", Icons.AutoMirrored.Outlined.OpenInNew) { open("$REPO/issues") })) {
        TableHead { HeadCell("앱", Modifier.weight(1f)); HeadCell("", Modifier.weight(1f)) }
        KvRow(0, "Semanti Scan", BuildConfig.VERSION_NAME, note = "Semanti Labs · Apache-2.0"); KvRow(1, "기기", "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
        TableHead { HeadCell("쓰는 공개 데이터", Modifier.weight(1f)) }
        listOf("OBDb" to "차종별 확장 센서 정의 · CC BY-SA 4.0", "OBDex" to "고장코드 원인·증상 · CC0", "dtc-database (Wal33D)" to "제조사 고장코드 이름 · MIT", "NHTSA" to "미국 리콜 · 결함 신고 · 정비 회보 목록", "Open Vehicle Monitoring System" to "전기차 4종 등화 시험 · MIT").forEachIndexed { i, (a, b) ->
            TableRow(i) { Column { Text(a, fontWeight = FontWeight.Medium); Text(b, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } } }
        Note("원인 후보와 점검 순서는 앱에 든 정비 규칙이 계산한 추정이에요. 부품을 바꾸기 전에 확인 시험을 하고, 규정값은 그 차 정비지침서를 따르세요. 자동차 제조사·ELM327 제조사와는 관계가 없어요.")
    }
}
private const val REPO = "https://github.com/Carplugnb/Carplugnb-semanti-scan"
