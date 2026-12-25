package dev.semanti.scan.ui

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class Pane(val id: String, val title: String, val note: String, val icon: ImageVector)

private val PANES = listOf(
    Pane("mode", "쓰는 방식", "일반인용 · 전문가용", Icons.Outlined.Person),
    Pane("link", "통신 연결", "진단기 고르기 · 연결 · 어댑터 맞춤", Icons.Outlined.Bluetooth),
    Pane("car", "차량 정보", "차대번호 · 제조사 · 배기량", Icons.Outlined.DirectionsCar),
    Pane("ai", "AI", "쓸 AI 고르기 · 모델 받기 · Claude 앱 연결", Icons.Outlined.SmartToy),
    Pane("view", "화면 · 용어", "밝기 · 말소리 · 현장용어", Icons.Outlined.TextFields),
    Pane("update", "업데이트", "새 버전 확인 · 받기 · 설치", Icons.Outlined.SystemUpdate),
    Pane("log", "현장 기록", "문제가 생겼을 때 기록 보내기", Icons.Outlined.History),
    Pane("about", "앱 정보", "버전 · 개인정보 · 데이터 출처", Icons.Outlined.Info),
)

fun settingsTitle(pane: String?): String = PANES.firstOrNull { it.id == pane }?.let { "환경설정 · ${it.title}" } ?: "환경설정"

/** 환경설정: 넓은 화면은 위쪽 탭, 폰은 목록에서 골라 들어가요 */
@Composable
fun SettingsScreen(activity: MainActivity, pane: String?) {
    Box(Modifier.fillMaxSize()) {
        val wide = Ui.wide
        val id = pane ?: if (wide) "link" else null
        val pick: @Composable (String) -> Unit = { p -> when (p) {
            "mode" -> ModePane(); "link" -> LinkPane(activity); "car" -> CarPane(); "ai" -> AiPane(activity); "view" -> ViewPane(); "update" -> UpdatePane(activity); "log" -> LogPane(activity); else -> AboutPane(activity)
        } }
        if (id == null) PaneList() else if (wide) Tabbed(PANES.map { it.title }, PANES.indexOfFirst { it.id == id }.coerceAtLeast(0), { Ui.setPane(PANES[it].id) }) { pick(PANES[it].id) } else pick(id)
    }
}

@Composable
private fun PaneList() = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
    PANES.forEachIndexed { i, p -> TableRow(i, minHeight = 72.dp, onClick = { Ui.openSettings(p.id) }) {
        Icon(p.icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        val words = Ui.easy && p.id == "view"   // 일반인용에는 현장용어가 없어요
        Column(Modifier.weight(1f).padding(start = 16.dp)) { Text(if (words) "화면 · 말소리" else p.title, style = MaterialTheme.typography.bodyLarge); Text(if (words) "밝기 · 말로 알려 주기" else p.note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    } }
}

// ─────────── 통신 연결 ───────────

private val OBD_NAME = Regex("obd|elm|v-?link|vgate|icar|carista|veepeak|konnwei|autel|scan|bluedriver|obdlink|stn", RegexOption.IGNORE_CASE)

@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("MissingPermission")
@Composable
private fun LinkPane(activity: MainActivity) {
    val s = AppGraph.settings; val c by AppGraph.conn.collectAsStateWithLifecycle(); val scope = rememberCoroutineScope()
    var type by remember { mutableStateOf(s.adapterType) }; var tick by remember { mutableIntStateOf(0) }
    val allowed = remember(tick) { Build.VERSION.SDK_INT < 31 || ContextCompat.checkSelfPermission(activity, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED }
    val adapter = remember { activity.getSystemService(BluetoothManager::class.java)?.adapter }
    // 블루투스 설정이나 권한 창에 다녀오면 목록과 상태를 저절로 다시 읽어요
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    // 알림창에서 블루투스를 켜고 끄거나 페어링이 끝난 때에도(이 화면을 떠나지 않아서 위의 것으로는 몰라요)
    DisposableEffect(allowed) {
        val r = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { tick++; if (adapter?.isEnabled == true) AppGraph.forget(dev.semanti.scan.transport.BluetoothSppTransport.OFF) } }
        ContextCompat.registerReceiver(activity, r, IntentFilter(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED).apply { addAction(android.bluetooth.BluetoothDevice.ACTION_BOND_STATE_CHANGED) }, ContextCompat.RECEIVER_EXPORTED)
        onDispose { runCatching { activity.unregisterReceiver(r) } }
    }
    val off = remember(tick, type) { type in setOf(AdapterType.BT_CLASSIC, AdapterType.BLE) && adapter?.isEnabled != true }
    val bonded = remember(tick, type) { if (!allowed) emptyList() else runCatching { adapter?.bondedDevices?.toList() }.getOrNull().orEmpty().sortedByDescending { OBD_NAME.containsMatchIn(it.name ?: "") } }
    val found = remember { mutableStateListOf<Pair<String, String>>() }; var scanning by remember { mutableStateOf(false) }; var none by remember { mutableStateOf<String?>(null) }
    var sel by remember(type) { mutableStateOf(if (type == AdapterType.BLE) s.bleAddress else s.btAddress) }
    fun link(calibrate: Boolean) { scope.launch { withContext(Dispatchers.IO) { AppGraph.connect(calibrate) }; if (AppGraph.conn.value.connected) Ui.snack("연결했어요 · ${AppGraph.conn.value.adapterLabel}") } }
    fun ble() {
        // 안드로이드 11 까지는 위치 권한이 있어야 블루투스 LE 기기가 보여요
        if (Build.VERSION.SDK_INT < 31 && ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) { activity.askPermissions(); return }
        if (Build.VERSION.SDK_INT < 31 && activity.getSystemService(android.location.LocationManager::class.java)?.let { !androidx.core.location.LocationManagerCompat.isLocationEnabled(it) } == true) { found.clear(); none = "기기의 위치가 꺼져 있어서 찾지 못해요. 알림창에서 위치를 켜고 다시 찾아 주세요. 안드로이드 11 까지는 켜져 있어야 블루투스 LE 기기가 보여요"; return }
        val sc = adapter?.bluetoothLeScanner ?: run { tick++; return }; found.clear(); scanning = true; none = null
        val cb = object : ScanCallback() {
            // 이름은 처음엔 광고 안에만 있기도 해요
            override fun onScanResult(callbackType: Int, result: ScanResult) { val n = result.device.name ?: result.scanRecord?.deviceName ?: return; if (found.none { it.second == result.device.address }) found += n to result.device.address }
            override fun onScanFailed(errorCode: Int) { none = "찾기를 시작하지 못했어요($errorCode). 블루투스를 껐다 켜고 다시 해 주세요" }
        }
        runCatching { sc.startScan(null, android.bluetooth.le.ScanSettings.Builder().setScanMode(android.bluetooth.le.ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb) }.onFailure { none = "찾기를 시작하지 못했어요: ${it.message}" }
        scope.launch { try { delay(8000) } finally { runCatching { sc.stopScan(cb) }; scanning = false }; if (found.isEmpty() && none == null) none = "찾은 진단기가 없어요" } }
    ToolPage(keys = listOfNotNull(
        FKey(if (c.busy != null) "연결 중" else if (c.connected) "다시 연결" else "통신 연결", Icons.Outlined.Bluetooth, enabled = c.busy == null, main = true) { link(false) },
        if (type == AdapterType.BLE) FKey(if (scanning) "찾는 중" else "진단기 찾기", Icons.Outlined.BluetoothSearching, enabled = !scanning && allowed && !off) { ble() } else null,
        if (type == AdapterType.BT_CLASSIC) FKey("블루투스 설정", Icons.Outlined.Settings) { runCatching { activity.startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) }; tick++ } else null,
        if (type == AdapterType.BT_CLASSIC) FKey("목록 새로", Icons.Outlined.Refresh) { tick++ } else null,
        FKey("어댑터 맞춤", Icons.Outlined.Tune, enabled = c.busy == null) { link(true) },
        FKey("통신 끊기", Icons.Outlined.BluetoothDisabled, enabled = c.connected) { scope.launch(Dispatchers.IO) { AppGraph.disconnect() } },
    )) {
        Block { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { AdapterType.entries.forEach { t -> PickChip(selected = type == t, onClick = { type = t; s.adapterType = t }, label = { Text(t.label) }) } } }
        if (Ui.easy && (type == AdapterType.DEMO || !c.connected)) EasyLinkHelp()
        StatusLine(c.busy, c.error)
        if (!allowed && type in setOf(AdapterType.BT_CLASSIC, AdapterType.BLE)) Block {
            Text("블루투스 권한이 없어서 진단기를 볼 수 없어요", color = MaterialTheme.colorScheme.error)
            Line { Button(onClick = { activity.askPermissions(); tick++ }) { Text("권한 허용") }; TextButton(onClick = { activity.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))) }) { Text("앱 설정 열기") }; TextButton(onClick = { tick++ }) { Text("다시 확인") } }
        }
        else if (off) Block {
            Text(if (adapter == null) "이 기기에는 블루투스가 없어요. 와이파이나 USB 진단기를 써 주세요" else "블루투스가 꺼져 있어요", color = MaterialTheme.colorScheme.error)
            if (adapter != null) Button(onClick = { runCatching { activity.startActivity(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE)) } }) { Text("블루투스 켜기") }
        }
        @Composable fun device(i: Int, name: String, addr: String, pick: () -> Unit) = TableRow(i, selected = sel == addr, onClick = pick) { RadioButton(sel == addr, null)
            Column(Modifier.weight(1f).padding(start = 8.dp)) { Text(name, fontWeight = FontWeight.Medium); Text(addr, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (OBD_NAME.containsMatchIn(name)) Text("진단기 이름", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
        when (type) {
            AdapterType.BT_CLASSIC -> {
                TableHead { HeadCell("페어링한 기기", Modifier.weight(1f)) }
                if (bonded.isEmpty() && allowed && !off) EmptyBody("페어링한 진단기가 없어요", "아래 '블루투스 설정'에서 ELM327 을 먼저 페어링해 주세요. PIN 은 보통 1234 또는 0000 이에요")
                bonded.forEachIndexed { i, d -> device(i, d.name ?: "이름 없음", d.address) { sel = d.address; s.btAddress = d.address; s.btName = d.name ?: "" } }
            }
            AdapterType.BLE -> {
                TableHead { HeadCell("블루투스 LE 진단기", Modifier.weight(1f)) }
                val list = (found.toList() + listOf(s.bleName to s.bleAddress).filter { it.second.isNotBlank() && found.none { f -> f.second == it.second } }).sortedByDescending { OBD_NAME.containsMatchIn(it.first) }
                if (list.isEmpty() && !off) EmptyBody(if (scanning) "찾는 중이에요" else none ?: "아래 '진단기 찾기'를 눌러 주세요", "차에 꽂고 키 ON 상태에서 찾으면 잘 보여요")
                if (list.isNotEmpty()) none?.let { Note(it, error = true) }
                list.forEachIndexed { i, (n, a) -> device(i, n.ifBlank { "저장한 기기" }, a) { sel = a; s.bleAddress = a; s.bleName = n } }
            }
            AdapterType.WIFI -> Block { Text("이 기기를 먼저 진단기 와이파이(보통 WiFi_OBDII)에 연결해 주세요. 인터넷이 없다는 알림은 그대로 두세요.", style = MaterialTheme.typography.bodyMedium)
                Line { SaveField("진단기 IP", s.wifiHost, Modifier.weight(1f)) { s.wifiHost = it }; SaveField("포트", s.wifiPort, Modifier.width(col(120)), number = true) { s.wifiPort = it } } }
            AdapterType.USB -> Block { Text("OTG 케이블로 USB ELM327 을 꽂아 주세요. FTDI · CH340 · CP210x · PL2303 칩을 지원해요.", style = MaterialTheme.typography.bodyMedium); SaveField("속도 (auto 또는 38400 등)", s.usbBaud, Modifier.widthIn(max = 260.dp)) { s.usbBaud = it } }
            AdapterType.DEMO -> Note("차 없이 모든 화면을 써 볼 수 있는 가상 차량이에요. 차종 선택에서 24V 상용차를 고르면 가상 트럭으로, 테슬라를 고르면 가상 테슬라로 바뀌어요. 실제 차에 꽂을 때는 위에서 연결 방식을 바꾸세요.")
        }
        if (c.connected) { TableHead { HeadCell("연결 상태", Modifier.weight(1f)); HeadCell("", Modifier.weight(1f)) }
            KvRow(0, "진단기", listOfNotNull(c.adapterLabel, AppGraph.elm?.version).filter { it.isNotBlank() }.joinToString(" · ")); KvRow(1, "통신 방식", c.protocol); KvRow(2, "차량 전압", c.voltage?.let { "%.1f V".format(it) } ?: "–")
            c.grade?.let { KvRow(3, "어댑터 등급", it.toString() + if (c.clone) " · 복제품 같아요" else "", if (it <= 'B') Level.OK else Level.WARN) } }
        if (c.steps.isNotEmpty()) { TableHead { HeadCell("어댑터 맞춤", Modifier.weight(1f)); HeadCell("결과", Modifier.width(col(56))) }
            c.steps.forEachIndexed { i, st -> TableRow(i) { Column(Modifier.weight(1f)) { Text("${st.index}. ${st.title}"); if (st.detail.isNotBlank()) Text(st.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (st.chips.isNotEmpty()) Text(st.chips.joinToString("  ") { (n, ok) -> (if (ok) "O " else "X ") + n }, style = MaterialTheme.typography.bodySmall) }
                Text(when (st.state) { CalibrationStep.State.OK -> "정상"; CalibrationStep.State.WARN -> "주의"; CalibrationStep.State.FAIL -> "실패"; else -> "…" }, Modifier.width(col(56)), style = MaterialTheme.typography.labelLarge, color = when (st.state) { CalibrationStep.State.OK -> MaterialTheme.colorScheme.ok; CalibrationStep.State.WARN -> MaterialTheme.colorScheme.tertiary; CalibrationStep.State.FAIL -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.onSurfaceVariant }) } }
            c.calibration?.let { Note("등급 ${it.profile.grade} · ${it.summary}") } }
    }
}

// ─────────── 차량 정보 ───────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CarPane() {
    val s = AppGraph.settings; val c by AppGraph.conn.collectAsStateWithLifecycle(); val v by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    var mv by remember { mutableStateOf(s.manualVin) }; val ok = mv.isBlank() || VinReader.valid(mv); var brand by remember { mutableStateOf(s.brandOverride) }
    ToolPage(keys = listOf(FKey("차종 선택", Icons.Outlined.DirectionsCar) { Ui.selectVehicle.value = true }, FKey("차량 기록", Icons.Outlined.History) { Ui.openTool("vehicles") })) {
        TableHead { HeadCell("지금 차", Modifier.weight(1f)); HeadCell("", Modifier.weight(1f)) }
        KvRow(0, "차종", v?.title?.ifBlank { null } ?: "아직 안 골랐어요", long = c.vin != null); KvRow(1, "차대번호", c.vin ?: "읽지 못했어요", note = c.vinSource ?: "")
        PaneTitle("차대번호 직접 입력")
        Block { OutlinedTextField(mv, { mv = it.uppercase().filter { ch -> ch in 'A'..'Z' || ch.isDigit() }.take(17); if (mv.isBlank() || VinReader.valid(mv)) AppGraph.setManualVin(mv) }, label = { Text("차에서 저절로 안 읽힐 때만") }, singleLine = true, keyboardOptions = CODE_KEYS, isError = !ok, modifier = Modifier.fillMaxWidth(),
            supportingText = { Text(if (!ok) "17자리, 영문 I·O·Q 는 안 들어가요 (${mv.length}/17)" else "앞유리 아래 · 운전석 문 기둥 · 자동차등록증에 있어요") }) }
        PaneTitle("제조사")
        var picking by remember { mutableStateOf(false) }; val chosen = brand.takeIf { it.isNotEmpty() }?.let { n -> Brand.entries.firstOrNull { it.name == n } }
        Block { DropButton(chosen?.label ?: "자동 (차대번호)") { picking = true } }
        if (picking) MakerDialog(chosen, "자동 (차대번호)", { picking = false }) { b -> brand = b?.name ?: ""; AppGraph.setBrand(b) }
        PaneTitle("진단 계산에 쓰는 값")
        val nums = listOf<@Composable (Modifier) -> Unit>({ m -> SaveField("배기량 L (공기량 판정)", s.displacementL, m, number = true) { s.displacementL = it } }, { m -> SaveField("실린더 수 (소리 분석)", s.cylinders, m, number = true) { s.cylinders = it } },
            { m -> SaveField("타이어 둘레 m (바퀴 차수)", s.tireCircM, m, number = true) { s.tireCircM = it } }, { m -> SaveField("소리 시간차 보정 ms", s.nvhOffsetMs, m, number = true) { s.nvhOffsetMs = it } })
        Block { TileGrid(nums, if (narrowPane) 1 else if (twoPane && !shortWindow) 4 else 2) { f, m -> f(m) }; Text("차종을 고르면 저절로 채워져요. 타이어 둘레는 도구 › 유틸리티 › 계산기에서 구할 수 있어요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

// ─────────── 화면 · 용어 ───────────

@Composable
private fun ViewPane() {
    val s = AppGraph.settings; val dark by Ui.dark.collectAsStateWithLifecycle(); val shop by Ui.shopTerms.collectAsStateWithLifecycle()
    ToolPage(keys = emptyList()) {
        TableHead { HeadCell("화면 밝기", Modifier.weight(1f)) }
        listOf("system" to "기기 설정 따라가기", "light" to "밝게", "dark" to "어둡게 (야간 작업)").forEachIndexed { i, (k, l) -> TableRow(i, selected = dark == k, onClick = { s.darkMode = k; Ui.dark.value = k }) { RadioButton(dark == k, null); Text(l, Modifier.padding(start = 8.dp)) } }
        val guide by dev.semanti.scan.Guiding.voice.collectAsStateWithLifecycle(); var trip by remember { mutableStateOf(s.tripVoice == "1") }; val tripOn = { on: Boolean -> trip = on; s.tripVoice = if (on) "1" else "0" }
        androidx.compose.runtime.LaunchedEffect(Unit) { dev.semanti.scan.Voice.warm() }; val deaf = unheard(); val ctx = androidx.compose.ui.platform.LocalContext.current
        TableHead { HeadCell("말소리", Modifier.weight(1f)) }
        TableRow(0, minHeight = 60.dp, onClick = { dev.semanti.scan.Guiding.setVoice(!guide) }) { Column(Modifier.weight(1f)) { Text("재는 동안 할 일을 말하기"); Text(deaf?.takeIf { guide } ?: "'지금 시동을 거세요', '발을 떼세요'처럼 할 일이 바뀔 때마다 말해요", style = MaterialTheme.typography.bodySmall, color = if (deaf != null && guide) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }; Switch(guide, { dev.semanti.scan.Guiding.setVoice(it) }) }
        if (guide && deaf != null && dev.semanti.scan.Voice.noKorean) TableRow(1, onClick = { openOut(ctx, android.content.Intent("com.android.settings.TTS_SETTINGS"), "이 기기의 설정 앱에서 '글자 읽어주기'를 찾아 주세요") }) { Text("기기의 목소리 설정 열기", Modifier.weight(1f), color = MaterialTheme.colorScheme.primary) }
        TableRow(1, minHeight = 60.dp, onClick = { tripOn(!trip) }) { Column(Modifier.weight(1f)) { Text("시운전 중에 말하기"); Text("잡은 이상과 다음에 할 일을 말해요. 끄면 신호음만 내요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Switch(trip, { tripOn(it) }) }
        if (Ui.easy) return@ToolPage   // 일반인용은 늘 쉬운 말로 보여 줘요
        TableHead { HeadCell("용어", Modifier.weight(1f)) }
        TableRow(0, minHeight = 60.dp, onClick = { setShopTerms(!shop) }) { Column(Modifier.weight(1f)) { Text("현장용어 덧붙이기"); Text("고장코드 설명과 AI 답에 괄호로 붙여요. 예: 변속기(현장: 미션). 고객용 리포트에는 안 붙여요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Switch(shop, { setShopTerms(it) }) }
    }
}

@Composable
private fun SaveField(label: String, initial: String, modifier: Modifier = Modifier.fillMaxWidth(), secret: Boolean = false, number: Boolean = false, save: (String) -> Unit) {
    var v by remember { mutableStateOf(initial) }
    OutlinedTextField(v, { v = it; save(it) }, label = { Text(label) }, singleLine = true, modifier = modifier, visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Decimal) else KeyboardOptions.Default)
}

// ─────────── 업데이트 ───────────

/** 새 빌드 확인 → 받기(진행률) → 시스템 설치 창 */
@Composable
private fun UpdatePane(activity: MainActivity) {
    val s = AppGraph.settings; val st by AppUpdater.state.collectAsStateWithLifecycle(); val conn by AppGraph.conn.collectAsStateWithLifecycle(); val scope = rememberCoroutineScope()
    var auto by remember { mutableStateOf(s.autoUpdate != "0") }; var askPerm by remember { mutableStateOf(false) }; var confirm by remember { mutableStateOf<File?>(null) }
    fun install(f: File) { if (!AppUpdater.canInstall(activity)) askPerm = true else if (conn.connected && AppGraph.demoCar == null) confirm = f else AppUpdater.install(activity, f) }
    fun download(i: UpdateInfo) = scope.launch { withContext(Dispatchers.IO) { AppUpdater.download(activity, i) } }
    val x = st; val working = x is AppUpdater.State.Checking || x is AppUpdater.State.Downloading
    ToolPage(keys = listOfNotNull(
        when (x) { is AppUpdater.State.Available -> FKey("받기 ${x.info.size / 1048576}MB", Icons.Outlined.Download) { download(x.info) }; is AppUpdater.State.Ready -> FKey("설치", Icons.Outlined.InstallMobile) { install(x.file) }
            is AppUpdater.State.Failed -> x.info?.let { i -> FKey("다시 받기", Icons.Outlined.Download) { download(i) } }; else -> null },
        FKey("업데이트 확인", Icons.Outlined.Refresh, enabled = !working, main = true) { scope.launch { withContext(Dispatchers.IO) { AppUpdater.check() } } })) {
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
private fun LogPane(activity: MainActivity) {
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
    ToolPage(keys = listOf(FKey("기록 보내기", Icons.Outlined.Share, enabled = busy == null, main = true) { share(false) }, FKey("원본 전체", Icons.Outlined.FolderZip, enabled = busy == null) { share(true) },
        FKey("지우기", Icons.Outlined.DeleteOutline, hold = true, danger = true) { FieldLog.clear(); size = FieldLog.sizeBytes(); msg = "기록을 지웠어요" })) {
        if (remember { FieldLog.unseenCrash() }) Note("지난번에 앱이 갑자기 꺼졌어요. '기록 보내기'를 누르고 Claude 앱 채팅에 붙여 주면 원인을 찾을 수 있어요.", error = true)
        StatusLine(busy, err, msg)
        TableHead { HeadCell("기록", Modifier.weight(1f)); HeadCell("", Modifier.weight(1f)) }
        KvRow(0, "모인 기록", "${size / 1024}KB", note = "최대 약 8MB, 오래된 것부터 지워져요")
        TableRow(1, minHeight = 56.dp) { Column(Modifier.weight(1f)) { Text("기록 남기기"); Text("차와 주고받은 통신과 앱에서 일어난 일을 이 기기에만 남겨요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Switch(on, { on = it; s.fieldLog = if (it) "1" else "0"; FieldLog.enabled = it }) }
        Note("차에서 이상한 순간에 위쪽 카메라 단추를 누르면 그 시점이 기록에 표시돼요. 끝나고 '기록 보내기'를 누르세요. 비밀번호 · API 키 · 차량번호 · 메모는 들어가지 않고, 차대번호는 뒤 6자리를 가려요.")
    }
}

// ─────────── 앱 정보 ───────────

@Composable
private fun AboutPane(activity: MainActivity) {
    fun open(u: String) = openWeb(activity, u)
    var licenses by remember { mutableStateOf(false) }; var privacy by remember { mutableStateOf(Ui.shotOpt.value == "privacy") }
    InnerBack(licenses || privacy) { licenses = false; privacy = false }
    ToolPage(keys = listOf(FKey("개인정보", Icons.Outlined.PrivacyTip, selected = privacy) { privacy = !privacy; licenses = false },
        FKey("오픈소스", Icons.Outlined.Description, selected = licenses) { licenses = !licenses; privacy = false },
        FKey("소스 코드", Icons.AutoMirrored.Outlined.OpenInNew) { open(REPO) }, FKey("문제 알리기", Icons.AutoMirrored.Outlined.OpenInNew) { open("$REPO/issues") })) {
        if (privacy) { PrivacyPage(); return@ToolPage }
        if (licenses) { Note("이 앱은 아래 프로그램과 자료를 써요. 누르면 라이선스 전문이 열려요."); LicenseList(); return@ToolPage }
        TableHead { HeadCell("앱", Modifier.weight(1f)); HeadCell("", Modifier.weight(1f)) }
        KvRow(0, "Semanti Scan", BuildConfig.VERSION_NAME, note = "Semanti Labs · Apache-2.0"); KvRow(1, "기기", "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
        KvRow(2, "개인정보", "어디에 남고 언제 밖으로 나가는지", onClick = { privacy = true }); KvRow(3, "오픈소스 라이선스", "프로그램 · 자료 · AI 모델", onClick = { licenses = true })
        TableHead { HeadCell("알아 두세요", Modifier.weight(1f)) }
        Note("원인 후보와 점검 순서는 앱에 든 정비 규칙이 계산한 추정이에요. 부품을 바꾸기 전에 확인 시험을 하고, 규정값은 그 차 정비지침서를 따르세요.")
        Note("AI 진단의 소견과 답은 생성형 인공지능이 써요. 틀릴 수 있으니 값과 부품을 직접 확인하세요.")
        Note("차 주인이 직접 할 수 있는 정비는 자동차관리법 시행규칙 별표 9에 정해져 있어요. 엔진 안쪽, 변속기, 조향, 고전압, 배출가스 장치는 정비업소에 맡기세요.")
        Note("앱의 진단과 리포트는 점검·정비명세서, 중고차 성능·상태점검기록부, 자동차검사를 대신하지 않아요. 앱은 제어기의 소프트웨어나 설정을 바꾸지 않아요.")
        Note("자동차 제조사 · ELM327 제조사 · Anthropic 과는 관계가 없어요. 회사와 제품 이름은 맞는 차와 기기를 알려 주려고만 써요.")
    }
}
private const val REPO = "https://github.com/Carplugnb/Carplugnb-semanti-scan"
