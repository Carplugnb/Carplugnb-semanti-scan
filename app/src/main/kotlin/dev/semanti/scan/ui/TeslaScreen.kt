package dev.semanti.scan.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Cable
import androidx.compose.material.icons.outlined.Contactless
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AdapterType
import dev.semanti.scan.AppGraph
import dev.semanti.scan.DiagRunner
import dev.semanti.scan.ScanRunner
import dev.semanti.scan.TeslaKeys
import dev.semanti.scan.TeslaRunner
import dev.semanti.scan.TeslaRunner.Key
import dev.semanti.scan.core.obd.SensorDiagnosis.Level
import dev.semanti.scan.core.tesla.TeslaAlerts
import dev.semanti.scan.core.tesla.TeslaCars
import dev.semanti.scan.core.tesla.TeslaCheck
import dev.semanti.scan.core.tesla.TeslaItems
import dev.semanti.scan.core.tesla.TFind
import dev.semanti.scan.core.vehicle.VehicleRecord
import dev.semanti.scan.core.vehicle.VinReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 보던 탭과 묶음 */
internal object TeslaUi { var tab by mutableIntStateOf(0); var group by mutableStateOf(TeslaItems.BATTERY) }
private val TABS = listOf("연결", "점검", "센서")

/**
 * 테슬라: 표준 진단에 답하지 않아서 따로 둔 화면. 연결 → 점검(값을 판정한 결과) → 센서(읽은 값 그대로).
 * 경고 번호는 다른 차의 고장코드처럼 '고장코드 검색'에서 봐요.
 */
@Composable
fun TeslaScreen(activity: MainActivity, start: Int?) {
    OpenTab(start) { TeslaUi.tab = it }
    val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    if (!TeslaCars.isTesla(veh)) { ToolPage(keys = listOf(FKey("차종 선택", Icons.Outlined.DirectionsCar, main = true) { Ui.selectVehicle.value = true })) { EmptyBody("테슬라를 먼저 골라 주세요", "차종과 연식에 맞는 연결 방법과 케이블을 알려 줘요") }; return }
    Tabbed(TABS, TeslaUi.tab, { TeslaUi.tab = it }) { when (it) { 0 -> LinkTab(activity); 1 -> CheckTab(); else -> SensorTab() } }
}

/** 이 화면이 앞에 보이는 동안에만 이 묶음을 계속 읽어요 */
@Composable
private fun Watch(groups: Set<String>) { if (LocalScreen.current.front) LifecycleResumeEffect(groups) { val l = TeslaRunner.look(groups); onPauseOrDispose { TeslaRunner.leave(l) } } }

private fun openCodes(listen: Boolean) = Ui.openScan(if (listen) ScanRunner.Request() else null, null)
private fun askAi() { DiagRunner.start(report = AppGraph.lastReport.value); Ui.openAi() }

// ─────────── 연결 ───────────

@Composable
private fun LinkTab(activity: MainActivity) {
    val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle(); val conn by AppGraph.conn.collectAsStateWithLifecycle(); val t by TeslaRunner.state.collectAsStateWithLifecycle()
    Watch(setOf(TeslaItems.BATTERY))
    var typing by rememberSaveable { mutableStateOf(false) }; var forgetting by rememberSaveable { mutableStateOf(false) }
    val vin = remember(veh, conn.vin) { TeslaRunner.vin() }; val ways = remember(veh) { TeslaCars.ways(veh) }; val demo = AppGraph.settings.adapterType == AdapterType.DEMO
    ToolPage(keys = listOf(
        FKey("점검", Icons.Outlined.FactCheck, enabled = !t.snap.empty, main = true) { TeslaUi.tab = 1 },
        FKey("고장코드", Icons.Outlined.Search, enabled = t.alerts) { openCodes(true) },
        FKey("AI 진단", Icons.Outlined.SmartToy, enabled = !t.snap.empty) { askAi() },
        FKey("차종 선택", Icons.Outlined.DirectionsCar) { Ui.selectVehicle.value = true },
    ), more = listOf(
        FKey("차 다시 찾기", enabled = vin != null && !demo && t.key == Key.NONE) { TeslaFind.start(activity, vin!!) },
        FKey("이 기기의 열쇠 지우기", enabled = vin != null && !demo && t.key != Key.PAIRING && TeslaKeys.get(vin) != null) { forgetting = true },
    )) {
        KvRow(0, "차종", listOfNotNull(veh!!.model.ifBlank { "모델을 골라 주세요" }, veh!!.gen.ifBlank { null }, veh!!.year?.toString()).joinToString(" "), long = false) { Ui.selectVehicle.value = true }
        KvRow(1, "차대번호", vin ?: "넣기", note = if (vin == null) "블루투스로 붙을 때 필요해요. 케이블로 붙으면 저절로 읽어요" else "", long = vin != null) { typing = true }
        val key: @Composable (Modifier) -> Unit = { m -> WayPanel(m, "블루투스", "진단기 없이 읽어요. 충전 · 주행가능거리 · 타이어 · 온도 · 문 상태가 나와요") { KeyWay(activity, vin, ways) { typing = true } } }
        val cable: @Composable (Modifier) -> Unit = { m -> WayPanel(m, "어댑터 케이블", if (ways.alerts) "지금 쓰는 진단기를 케이블에 꽂아 들어요. 셀 전압 · 배터리 건강 · 절연 · 저전압 배터리 · 냉각 · 경고 번호까지 나와요" else "지금 쓰는 진단기를 케이블에 꽂아 들어요. 셀 전압 · 배터리 용량 · 온도 · 저전압이 나와요. 이 연식은 경고 번호가 나오지 않아요") { CableWay(ways) } }
        Column(Modifier.padding(horizontal = EDGE, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (twoPane) Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(16.dp)) { key(Modifier.weight(1f).fillMaxHeight()); cable(Modifier.weight(1f).fillMaxHeight()) }
            else if (ways.key == false) { cable(Modifier.fillMaxWidth()); key(Modifier.fillMaxWidth()) } else { key(Modifier.fillMaxWidth()); cable(Modifier.fillMaxWidth()) }
        }
        Note("두 길 모두 읽기만 해요. 차에 명령을 보내거나 설정을 바꾸지 않아요.")
        Note("손님 차라면 열쇠를 등록하기 전에 차주에게 알리고, 일이 끝나면 차 화면의 '제어 › 잠금'에서 등록한 열쇠를 지워 주세요.")
    }
    if (typing) VinDialog(veh!!, vin) { typing = false }
    if (forgetting && vin != null) AlertDialog(onDismissRequest = { forgetting = false }, title = { Text("이 기기의 열쇠를 지울까요?") }, text = { Text("다시 읽으려면 카드 키로 새로 등록해야 해요. 차에 남은 열쇠는 차 화면의 '제어 › 잠금'에서 따로 지워 주세요.") },
        confirmButton = { TextButton(onClick = { TeslaRunner.dropKey(); TeslaKeys.forget(vin); forgetting = false; Ui.snack("이 기기에서 열쇠를 지웠어요") }) { Text("지우기") } }, dismissButton = { TextButton(onClick = { forgetting = false }) { Text("취소") } })
}

@Composable
private fun WayPanel(modifier: Modifier, title: String, sub: String, content: @Composable ColumnScope.() -> Unit) = Panel(modifier) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(title, style = MaterialTheme.typography.titleLarge); Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        content()
    }
}

/** 순서가 있는 할 일 */
@Composable
private fun Steps(vararg s: String) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { s.forEachIndexed { i, x -> Row { Text("${i + 1}", Modifier.width(col(24)), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary); Text(x, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium) } } }
@Composable
private fun Error(text: String?) = Reveal(text) { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
@Composable
private fun Busy(text: String, frac: Float? = null) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(text, style = MaterialTheme.typography.bodyMedium); if (frac != null) Progress(frac) else androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth()) }

@Composable
private fun ColumnScope.KeyWay(activity: MainActivity, vin: String?, ways: TeslaCars.Ways, askVin: () -> Unit) {
    val t by TeslaRunner.state.collectAsStateWithLifecycle(); val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography
    if (ways.key == false) { Text(ways.keyNote, style = ty.bodyMedium); return }
    // 권한이나 블루투스 설정에 다녀오면 다시 봐요
    var tick by remember { mutableIntStateOf(0) }; LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    val allowed = remember(tick) { AppGraph.settings.adapterType == AdapterType.DEMO || TeslaFind.allowed(activity) }
    if (ways.key == null && ways.keyNote.isNotBlank() && t.key == Key.NONE) Text("2021년에 나온 새 모델(플레드)부터 돼요", style = ty.bodyMedium)
    Error(t.keyError)
    when (t.key) {
        Key.NONE -> {
            val known = remember(vin, t.key) { TeslaRunner.paired() }
            if (known) Text("이 기기는 이 차에 등록돼 있어요. 차 옆에서 누르면 바로 붙어요.", style = ty.bodyMedium)
            else Steps("차 옆에서 '블루투스 연결'을 누르고, S 로 시작하는 기기가 뜨면 허용해요", "'열쇠 등록'을 누르고 카드 키를 차 안의 카드 읽는 자리에 대요", "차 화면에 뜨는 창에서 확인을 눌러요")
            if (!allowed) Button(onClick = { activity.askPermissions(); tick++ }) { Text("블루투스 권한 허용") }
            else Button(onClick = { if (vin == null) askVin() else if (TeslaRunner.needFind()) TeslaFind.start(activity, vin) else TeslaRunner.connectKey() }) { Icon(Icons.Outlined.Bluetooth, null, Modifier.padding(end = 8.dp)); Text("블루투스 연결") }
            // 기억한 주소로 안 붙으면 처음부터 다시 찾는 길을 바로 보여 줘요
            if (t.keyError != null && vin != null && allowed && AppGraph.settings.adapterType != AdapterType.DEMO && !TeslaRunner.needFind()) TextButton(onClick = { TeslaFind.start(activity, vin) }) { Text("차 다시 찾기") }
        }
        Key.FINDING -> { Busy("차를 찾는 중"); TextButton(onClick = { TeslaRunner.notFound(null) }) { Text("그만 찾기") } }
        Key.LINKING -> { Busy("차에 붙는 중"); TextButton(onClick = { TeslaRunner.dropKey() }) { Text("그만두기") } }
        Key.NEED -> {
            Text("열쇠를 한 번 등록해야 해요. 읽기만 되는 열쇠라서 문을 열거나 차를 움직일 수 없어요.", style = ty.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(onClick = { TeslaRunner.pair() }) { Icon(Icons.Outlined.Contactless, null, Modifier.padding(end = 8.dp)); Text("열쇠 등록") }; TextButton(onClick = { TeslaRunner.dropKey() }) { Text("끊기") } }
        }
        Key.PAIRING -> {
            Callout(cs.tertiaryContainer, cs.onTertiaryContainer) {
                Text("지금 카드 키를 대 주세요", style = ty.titleLarge)
                Text("컵홀더 뒤나 무선 충전대 쪽의 카드 읽는 자리예요. 그다음 차 화면에서 확인을 눌러요.", style = ty.bodyMedium)
                Text("남은 시간 ${t.left}초", style = ty.labelLarge); Progress(t.left / 60f)
            }
            TextButton(onClick = { TeslaRunner.stopPair() }) { Text("등록 멈추기") }
        }
        Key.ON -> {
            Facts("soc", "range"); Reveal(t.asleep) { Text("차가 잠들어 있어요. 문을 열거나 화면을 켜면 이어서 읽어요", style = ty.bodyMedium) }
            Ago("마지막으로 읽음", t.keyAt); OutlinedButton(onClick = { TeslaRunner.dropKey() }) { Text("블루투스 끊기") }
        }
    }
}

@Composable
private fun ColumnScope.CableWay(ways: TeslaCars.Ways) {
    val t by TeslaRunner.state.collectAsStateWithLifecycle(); val conn by AppGraph.conn.collectAsStateWithLifecycle(); val ty = MaterialTheme.typography; val scope = rememberCoroutineScope()
    if (ways.plug == null) { Text("이 차에 맞는 케이블은 아직 알려져 있지 않아요. 블루투스로 읽어 주세요.", style = ty.bodyMedium); return }
    if (t.wired) {
        Facts("soc", "cell_diff"); t.busy?.let { Busy(it, t.frac) } ?: Ago("마지막으로 들음", t.busAt)
        Error(t.error); OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { AppGraph.disconnect() } }) { Text("케이블 끊기") }
        return
    }
    @Composable fun row(name: String, text: String) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(name, style = ty.labelLarge, color = MaterialTheme.colorScheme.primary); Text(text, style = ty.bodyMedium) }
    row("케이블", ways.plug!!); row("꽂는 자리", ways.where!!); row("지킬 것", TeslaCars.CARE.joinToString("\n"))
    conn.busy?.let { Busy(it) } ?: Error(t.error ?: conn.error)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = conn.busy == null, onClick = { scope.launch(Dispatchers.IO) { if (AppGraph.elm == null) AppGraph.connect(false) else AppGraph.elm?.let { e -> runCatching { AppGraph.ensureCar(e) } } } }) { Icon(Icons.Outlined.Cable, null, Modifier.padding(end = 8.dp)); Text("케이블 연결") }
        TextButton(onClick = { Ui.openSettings("link") }) { Text("진단기 고르기") }
    }
}

/** 붙은 것을 바로 알 수 있는 큰 값 두 개 */
@Composable
private fun Facts(vararg keys: String) { val t by TeslaRunner.state.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) { keys.forEach { k -> val it = TeslaItems.BY.getValue(k)
        Column(Modifier.weight(1f)) { Text(it.name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(t.snap.values[k]?.let { v -> it.text(v) } ?: "읽는 중", style = MaterialTheme.typography.headlineSmall) } } } }

/** '3초 전'처럼 흘러가는 시각 */
@Composable
private fun Ago(what: String, at: Long) { if (at <= 0) return
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }; LaunchedEffect(at) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    Text("$what · ${ago(now - at)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
private fun ago(ms: Long) = (ms / 1000).let { s -> if (s < 3) "방금" else if (s < 60) "${s}초 전" else if (s < 3600) "${s / 60}분 전" else "${s / 3600}시간 전" }

@Composable
private fun VinDialog(car: VehicleRecord, now: String?, onClose: () -> Unit) {
    var v by rememberSaveable { mutableStateOf(now.orEmpty()) }; val whole = v.length == 17; val tesla = whole && VinReader.valid(v) && TeslaCars.modelOf(v) != null
    AlertDialog(onDismissRequest = onClose, properties = STAY, title = { Text("차대번호") }, text = {
        OutlinedTextField(v, { x -> v = x.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(17) }, label = { Text("17자리") }, singleLine = true, modifier = Modifier.fillMaxWidth(), isError = whole && !tesla,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
            supportingText = { Text(if (whole && !tesla) "테슬라 차대번호가 아니에요. 다시 봐 주세요" else "앞유리 왼쪽 아래나 차 화면의 '제어 › 소프트웨어'에 있어요") }) },
        confirmButton = { Button(enabled = tesla, onClick = {
            if (v != now) { TeslaRunner.reset(); val model = TeslaCars.modelOf(v)!!
                val rec = car.copy(vin = v, vinSource = "직접 고름", model = car.model.ifBlank { model }, year = car.year ?: dev.semanti.scan.core.vehicle.Vin.decode(v).modelYear, updatedAt = System.currentTimeMillis())
                AppGraph.saveVehicles(listOf(rec) + AppGraph.vehicles.value.filter { it.id != rec.id }); AppGraph.applyVehicle(rec, keepConnection = true) }
            onClose() }) { Text("저장") } }, dismissButton = { TextButton(onClick = onClose) { Text("취소") } })
}

// ─────────── 점검 ───────────

private val CHECKED = setOf(TeslaItems.BATTERY, TeslaItems.CHARGE, TeslaItems.LOW, TeslaItems.HEAT, TeslaItems.MOTOR, TeslaItems.WHEEL)

/** 판정 이름표: 위험·수리는 빨강, 점검은 주의색, 정상은 글자만 */
@Composable
internal fun JudgeTag(level: Int, modifier: Modifier = Modifier) = MaterialTheme.colorScheme.let { cs -> when (level) {
    3 -> Tag(TeslaAlerts.LEVELS[3], cs.error, cs.onError, modifier); 2 -> Tag(TeslaAlerts.LEVELS[2], cs.errorContainer, cs.onErrorContainer, modifier); 1 -> Tag(TeslaAlerts.LEVELS[1], cs.tertiaryContainer, cs.onTertiaryContainer, modifier)
    else -> Text("정상", modifier, style = MaterialTheme.typography.labelLarge, color = cs.ok) } }

/** 숫자와 단위가 줄 끝에서 갈라지지 않게 */
private fun String.tied() = replace(UNIT, "$1\u00A0$2")
private val UNIT = Regex("(\\d) (mV|V|kWh|kW|kΩ|bar|L/분|A)(?![A-Za-z])")

@Composable
private fun FindRow(i: Int, f: TFind) = TableRow(i) {
    Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(f.title.tied(), style = MaterialTheme.typography.bodyLarge); Text(f.detail.tied(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    Row(Modifier.width(col(72)), horizontalArrangement = Arrangement.End) { JudgeTag(f.level) }
}

@Composable
private fun CheckTab() {
    Watch(CHECKED)
    val t by TeslaRunner.state.collectAsStateWithLifecycle(); val finds = remember(t.snap) { TeslaCheck.look(t.snap) }; val bad = finds.filter { it.level > 0 }; val up = t.snap.alerts.filter { it.level > 0 }
    ToolPage(keys = listOf(
        FKey("AI 진단", Icons.Outlined.SmartToy, enabled = !t.snap.empty, main = true) { askAi() },
        FKey("고장코드", Icons.Outlined.Search, enabled = t.alerts) { openCodes(t.snap.alertsAt == 0L) },
        FKey("센서", Icons.AutoMirrored.Outlined.ShowChart, enabled = !t.snap.empty) { TeslaUi.tab = 2 },
    )) {
        StatusLine(t.busy, t.error, null, t.frac)
        if (t.snap.empty) { EmptyBody(if (t.busy != null) "읽는 대로 여기에 나와요" else "아직 읽은 값이 없어요", if (t.busy != null) "" else "'연결'에서 블루투스나 어댑터 케이블로 연결해 주세요"); return@ToolPage }
        TableHead { HeadCell(if (bad.isEmpty()) "살펴볼 것이 없어요" else "살펴볼 것 ${bad.size + if (up.isEmpty()) 0 else 1}", Modifier.weight(1f)); HeadCell("판정", Modifier.width(col(72)), androidx.compose.ui.text.style.TextAlign.End) }
        if (up.isNotEmpty()) TableRow(0, onClick = { openCodes(false) }) {
            Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { Text("떠 있는 경고 ${up.size}개", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary); Text(up.take(3).joinToString(" · ") { it.text } + if (up.size > 3) " 외 ${up.size - 3}개" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Row(Modifier.width(col(72)), horizontalArrangement = Arrangement.End) { JudgeTag(up.maxOf { it.level }) }
        }
        bad.forEachIndexed { i, f -> FindRow(i + 1, f) }
        val good = finds.filter { it.level == 0 }
        if (good.isNotEmpty()) { TableHead { HeadCell("괜찮은 것 ${good.size}", Modifier.weight(1f)) }; good.forEachIndexed { i, f -> FindRow(i, f) } }
        Note(if (!t.wired) "블루투스로는 셀 전압 · 절연 · 저전압 배터리 · 경고 번호를 볼 수 없어요. 어댑터 케이블로 연결하면 나와요." else "기준은 일반적인 전기차 정비 지식이에요. 테슬라 규정값이 있으면 그 값이 먼저예요.")
        // 케이블이 이어 주지 않는 통신선에 있는 것. 안 보이는 것을 멀쩡하다고 여기지 않게
        TeslaCheck.otherLine(t.snap).takeIf { it.isNotEmpty() }?.let { Note("${TeslaCheck.names(it)}의 경고는 다른 통신선에 있어서 이 케이블로는 안 들려요. 차 화면의 서비스 모드에서 봐 주세요." + if (t.snap.v("tp_fl") == null) " 타이어 공기압은 블루투스로 연결하면 나와요." else "") }
    }
}

// ─────────── 센서 ───────────

@Composable
private fun SensorTab() {
    val t by TeslaRunner.state.collectAsStateWithLifecycle()
    val has = remember(t.snap.values.keys) { TeslaItems.GROUPS.filter { g -> TeslaItems.ALL.any { it.group == g && it.key in t.snap.values } } }
    val g = TeslaUi.group.takeIf { it in has } ?: has.firstOrNull() ?: TeslaItems.BATTERY; Watch(setOf(g))
    ToolPage(keys = listOf(
        FKey("점검", Icons.Outlined.FactCheck, enabled = !t.snap.empty, main = true) { TeslaUi.tab = 1 },
        FKey("고장코드", Icons.Outlined.Search, enabled = t.alerts) { openCodes(t.snap.alertsAt == 0L) },
        FKey("AI 진단", Icons.Outlined.SmartToy, enabled = !t.snap.empty) { askAi() },
    )) {
        StatusLine(t.busy, t.error, null, t.frac)
        if (has.isEmpty()) { EmptyBody(if (t.busy != null) "읽는 대로 여기에 나와요" else "아직 읽은 값이 없어요", if (t.busy != null) "" else "'연결'에서 블루투스나 어댑터 케이블로 연결해 주세요"); return@ToolPage }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = EDGE), horizontalArrangement = Arrangement.spacedBy(8.dp)) { has.forEach { x -> PickChip(selected = g == x, onClick = { TeslaUi.group = x }, label = { Text(x) }, modifier = Modifier.shown(g == x)) } }
        Row(Modifier.padding(horizontal = EDGE).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) { if (t.wired) Ago("케이블", t.busAt); if (t.key == Key.ON) Ago("블루투스", t.keyAt) }
        if (g == TeslaItems.BATTERY && t.snap.cells.size > 1) CellChart(t.snap.cells)
        TableHead { HeadCell("항목", Modifier.weight(1f)); HeadCell("값", Modifier.weight(1f)) }
        val judged = remember(t.snap) { TeslaCheck.byValue(TeslaCheck.look(t.snap)) }
        TeslaItems.ALL.filter { it.group == g && it.key in t.snap.values }.forEachIndexed { i, it -> val v = t.snap.values.getValue(it.key)
            KvRow(i, it.name, it.text(v).tied(), judged[it.key]?.takeIf { f -> f.level > 0 }?.let { f -> if (f.level == 1) Level.WARN else Level.BAD }, it.note, long = it.key == "vin") }
    }
}

/** 셀 전압: 가장 낮은 셀과 높은 셀만 색으로 짚어요. 고른 배터리가 들쭉날쭉해 보이지 않게 눈금을 적어도 50mV 폭으로 잡아요 */
@Composable
private fun CellChart(cells: List<Double>) {
    val cs = MaterialTheme.colorScheme; val lo = cells.indices.minBy { cells[it] }; val hi = cells.indices.maxBy { cells[it] }
    val mid = (cells[lo] + cells[hi]) / 2; val half = maxOf(0.025, (cells[hi] - cells[lo]) / 2 * 1.15); val base = cs.outlineVariant
    Panel(Modifier.fillMaxWidth().padding(horizontal = EDGE, vertical = 8.dp)) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("셀 전압 ${cells.size}개", style = MaterialTheme.typography.titleMedium)
        Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = "셀 전압 막대그래프" }) {
            val step = size.width / cells.size; val w = maxOf(1f, step - maxOf(1f, step * 0.25f)); val r = CornerRadius(minOf(w / 2, 2.dp.toPx()))
            cells.forEachIndexed { i, v -> val h = (((v - (mid - half)) / (2 * half)).toFloat().coerceIn(0f, 1f) * size.height * 0.94f + size.height * 0.06f); drawRoundRect(if (i == lo) cs.error else if (i == hi) cs.onSurface else base, Offset(i * step, size.height - h), Size(w, h), r) }
        }
        Mark(cs.error, "가장 낮은 셀", "${lo + 1}번 · %.3f V".format(cells[lo])); Mark(cs.onSurface, "가장 높은 셀", "${hi + 1}번 · %.3f V".format(cells[hi]))
    } }
}
@Composable
private fun Mark(c: Color, name: String, value: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Canvas(Modifier.padding(end = 8.dp).width(12.dp).height(12.dp)) { drawRoundRect(c, cornerRadius = CornerRadius(2.dp.toPx())) }
    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(value, style = MaterialTheme.typography.titleSmall)
}
