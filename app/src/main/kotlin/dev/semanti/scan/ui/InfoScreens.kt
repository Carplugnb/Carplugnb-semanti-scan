package dev.semanti.scan.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CarRepair
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.Http
import dev.semanti.scan.core.heavy.HeavyEcus
import dev.semanti.scan.core.data.HkDtc
import dev.semanti.scan.core.data.KoreaRecall
import dev.semanti.scan.core.data.Nhtsa
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.obd.DtcSearch
import dev.semanti.scan.core.obd.DtcText
import dev.semanti.scan.core.obd.SystemResult
import dev.semanti.scan.core.uds.UdsExtras
import dev.semanti.scan.core.uds.UdsService
import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.VehicleRecord
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ─────────── 시스템 사양 ───────────

/** 시스템 사양: 제어기마다 부품 번호 · 소프트웨어 버전. 읽기만 해요 */
@Composable
fun EcuInfoScreen() {
    val report by AppGraph.lastReport.collectAsStateWithLifecycle()
    val place by Ui.place.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val got = remember { mutableStateListOf<Pair<String, List<Map<String, Any?>>>>() }
    // 응답한 시스템만. 시스템 기능 메뉴에서 들어왔으면 그 제어기가 맨 위에 있어요
    val list = remember(report, place.system) {
        val live = report?.systems?.filter { it.state != SystemResult.State.NO_RESPONSE && it.state != SystemResult.State.SKIPPED }?.map { it.tx to it.name }.orEmpty()
        val cur = place.system?.let { "%03X".format(it.first) to it.second }
        (listOfNotNull(cur) + live).distinctBy { it.first }.ifEmpty { if (dev.semanti.scan.core.heavy.Volts.truck) AppGraph.systems(AppGraph.conn.value.brand).take(4).map { (a, n) -> "%03X".format(a) to n } else listOf("7E0" to "엔진 ECM", "7E1" to "자동변속기 TCM") }
    }
    var tx by remember { mutableStateOf(list.first().first) }
    var busy by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    fun read(t: List<String>) {
        busy = "읽는 중…"; err = null
        // 못 읽은 것과 '답하지 않는 제어기'를 섞지 않아요
        scope.readCar({ e -> t.mapIndexedNotNull { i, x -> busy = "읽는 중 ${i + 1}/${t.size}"; val r = runCatching { HeavyEcus.ident(e, x) }; r.onSuccess { v -> scope.launch(Dispatchers.Main) { got.removeAll { it.first == x }; got += x to v } }; if (r.isFailure) list.firstOrNull { it.first == x }?.second ?: x else null } }) { r ->
            busy = null; err = r.exceptionOrNull()?.message ?: r.getOrNull()?.takeIf { it.isNotEmpty() }?.let { "읽지 못한 시스템: ${it.take(4).joinToString()}${if (it.size > 4) " 등 ${it.size}개" else ""}. 진단기 연결을 보고 다시 읽어 주세요" } }
    }
    LaunchedEffect(Unit) { if (AppGraph.elm != null && place.system != null) read(listOf(tx)) }
    ToolPage(keys = listOf(FKey("읽기", Icons.Outlined.Refresh, enabled = busy == null, main = true) { read(listOf(tx)) }, FKey("전체 읽기", Icons.Outlined.SelectAll, enabled = busy == null) { read(list.map { it.first }) })) {
        StatusLine(busy, err)
        TableHead { HeadCell("시스템", Modifier.weight(1f)); HeadCell("주소", Modifier.width(col(72))); HeadCell("읽은 항목", Modifier.width(col(72))) }
        list.forEachIndexed { i, (t, n) ->
            val r = got.firstOrNull { it.first == t }?.second
            TableRow(i, selected = tx == t, onClick = { tx = t; if (r == null && busy == null) read(listOf(t)) }) { Text(n, Modifier.weight(1f).padding(end = 8.dp), style = MaterialTheme.typography.bodyLarge); Text(HeavyEcus.shown(t), Modifier.width(col(72)), style = MaterialTheme.typography.bodyMedium); Text(r?.let { "${it.size}" } ?: "–", Modifier.width(col(72))) }
            if (tx == t && r != null) { if (r.isEmpty()) Note("이 제어기는 사양을 답하지 않아요"); r.forEachIndexed { k, m -> KvRow(k, m.str("name") ?: "", m.str("value") ?: "") } }
        }
        if (report == null) Note("고장코드 검색을 한 번 하면 이 차에 있는 시스템이 모두 나와요.")
    }
}

// ─────────── 고장코드 찾기 ───────────

/** 고장코드 찾기: 차와 연결 없이 코드 앞자리나 말로 찾아요 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DtcLookupScreen(activity: MainActivity) {
    var q by rememberSaveable { mutableStateOf("") }
    var brand by rememberSaveable { mutableStateOf(AppGraph.conn.value.brand.takeIf { it != Brand.OTHER } ?: AppGraph.currentVehicle.value?.brand ?: Brand.KIA) }
    var hits by remember { mutableStateOf<List<DtcSearch.Hit>>(emptyList()) }
    var open by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val shotOpt by Ui.shotOpt.collectAsStateWithLifecycle()
    LaunchedEffect(shotOpt) { if (shotOpt.startsWith("q:")) { q = shotOpt.drop(2); open = q } }
    LaunchedEffect(q, brand) {
        if (q.isBlank()) { hits = emptyList(); return@LaunchedEffect }
        delay(250); busy = true; hits = withContext(Dispatchers.Default) { DtcSearch.find(q, brand) }; busy = false
        if (hits.size == 1) open = hits.first().code
    }
    ToolPage(keys = listOf(
        FKey("웹에서 찾기", Icons.Outlined.Language, enabled = open != null) { openWeb(activity, "https://www.google.com/search?q=" + Uri.encode("${brand.query} $open".trim())) },
        FKey("정비지침서", Icons.Outlined.Search) { Ui.openTool("manualweb") },
    ), scroll = false) {
        Block {
            OutlinedTextField(q, { q = it.take(40); open = null }, label = { Text("고장코드나 말") }, placeholder = { Text("P0420 · SPN 3251 · 촉매") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            var picking by remember { mutableStateOf(false) }; val near = listOf(Brand.HYUNDAI, Brand.KIA, Brand.GENESIS)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                near.forEach { b -> PickChip(selected = brand == b, onClick = { brand = b }, label = { Text(b.label) }) }
                if (brand in near) PickChip(selected = false, onClick = { picking = true }, label = { Text("다른 제조사") }) else DropButton(if (brand == Brand.OTHER) "제조사 모름" else brand.label) { picking = true }
            }
            if (picking) MakerDialog(brand, onDone = { picking = false }) { b -> brand = b ?: Brand.OTHER }
        }
        if (busy) StatusLine("찾는 중…")
        LazyColumn(Modifier.weight(1f)) {
            if (q.isBlank()) item { EmptyBody("코드 앞자리만 넣어도 돼요", "앱 안 자료에서 찾아요(인터넷 필요 없음). 뜻을 모르는 제조사 코드는 '모름'이라고 나와요") }
            else if (hits.isEmpty() && !busy) item { val c = q.trim().uppercase()
                if (Regex("[PCBU][0-3][0-9A-F]{3}").matches(c) || dev.semanti.scan.core.j1939.SpnText.of(c) != null) { TableRow(0) { Text(c, Modifier.width(col(88)), fontWeight = FontWeight.Medium); Text(DtcText.describe(c), Modifier.weight(1f)) }; Block { CodeKnowledge(c, brand) } } else EmptyBody("찾지 못했어요", "P0420 같은 코드, 상용차 SPN 번호, 부품 이름으로 찾을 수 있어요") }
            items(hits.size) { i -> val h = hits[i]
                Column {
                    TableRow(i, selected = open == h.code, onClick = { open = if (open == h.code) null else h.code }) { Text(h.code, Modifier.width(col(88)), fontWeight = FontWeight.Medium); Text(term(h.title), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium) }
                    Reveal(open == h.code) { Block {
                        CodeKnowledge(h.code, brand)
                        val v = AppGraph.currentVehicle.value; val b = remember(h.code, brand) { HkDtc.bulletins(h.code, brand, v?.model, v?.year) }
                        if (b.isNotEmpty()) { Text("제조사 기술회보 ${b.size}건 (미국 공개 원문)", style = MaterialTheme.typography.titleSmall)
                            b.take(5).forEach { t -> TextButton(onClick = { openWeb(activity, t.url) }) { Text("${t.number} · ${t.date} · ${t.cars.joinToString { it.label }.take(60)}", maxLines = 2, overflow = TextOverflow.Ellipsis) } } }
                    } }
                }
            }
        }
    }
}

// ─────────── 리콜 ───────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecallScreen(activity: MainActivity) {
    val conn by AppGraph.conn.collectAsStateWithLifecycle(); val vin = conn.vin ?: AppGraph.currentVehicle.value?.vin?.ifBlank { null }
    val scope = rememberCoroutineScope()
    var brand by rememberSaveable { mutableStateOf(conn.brand.takeIf { it != Brand.OTHER } ?: AppGraph.currentVehicle.value?.brand?.takeIf { it != Brand.OTHER } ?: Brand.HYUNDAI) }; val make = brand.en.uppercase()
    var model by rememberSaveable { mutableStateOf(AppGraph.currentVehicle.value?.takeIf { it.brand == brand }.let { dev.semanti.scan.core.vehicle.VinResolve.usName(it) }) }
    var year by rememberSaveable { mutableStateOf((conn.modelYear ?: AppGraph.currentVehicle.value?.year)?.toString() ?: "") }
    var kw by rememberSaveable { mutableStateOf(AppGraph.lastReport.value?.obdDtcs?.map { it.code }?.distinct()?.joinToString(" ") ?: "") }
    var busy by remember { mutableStateOf<String?>(null) }
    var res by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    val http = remember { Nhtsa.Get { Http.get(it) } }
    fun search() {
        busy = "미국 NHTSA 에서 찾는 중…"; err = null
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { val y = year.toInt(); mapOf("recalls" to Nhtsa.recalls(http, make, model, y), "complaints" to Nhtsa.complaints(http, make, model, y, kw.split(' ', ',').filter { it.isNotBlank() })) } }
                .onSuccess { res = it }.onFailure { err = "조회하지 못했어요: ${it.message}" }
            busy = null
        }
    }
    ToolPage(keys = listOfNotNull(
        FKey("국내 리콜", Icons.Outlined.ContentCopy, main = true) {
            vin?.let { v -> activity.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("VIN", v)) }
            openWeb(activity, KoreaRecall.URL)
        },
        FKey("미국 조회", Icons.Outlined.Search, enabled = busy == null && model.isNotBlank() && year.length == 4) { search() }.takeIf { !Ui.easy },
    )) {
        PaneTitle("국내 리콜 · 무상수리")
        Note("아래 '국내 리콜'을 누르면 자동차리콜센터(국토교통부)가 열려요." + if (vin != null) " 차대번호를 복사해 드리니 거기에 붙여 넣으세요." else " 차대번호로 조회해요.")
        if (Ui.easy) { Note("리콜은 제조사가 공짜로 고쳐 주는 거예요. 대상이면 그 회사 서비스센터에 전화해서 예약하세요."); return@ToolPage }
        PaneTitle("미국 리콜 · 소비자 결함 신고 (NHTSA)")
        Block {
            var picking by remember { mutableStateOf(false) }
            DropButton(brand.label) { picking = true }
            if (picking) MakerDialog(brand, onDone = { picking = false }) { b -> if (b != null && b != Brand.OTHER && b != brand) { brand = b; model = "" } }
            val ofModel: @Composable (Modifier) -> Unit = { m -> OutlinedTextField(model, { model = it }, label = { Text("모델 (미국 이름)") }, placeholder = { Text("영어 이름") }, singleLine = true, modifier = m) }
            val ofYear: @Composable (Modifier) -> Unit = { m -> OutlinedTextField(year, { year = it.filter(Char::isDigit).take(4) }, label = { Text("연식") }, singleLine = true, keyboardOptions = NUMBER_KEYS, modifier = m) }
            val ofWord: @Composable (Modifier) -> Unit = { m -> OutlinedTextField(kw, { kw = it }, label = { Text("거를 말 (고장코드·부품)") }, singleLine = true, modifier = m) }
            if (stackRows) { ofModel(Modifier.fillMaxWidth()); ofYear(Modifier.fillMaxWidth()); ofWord(Modifier.fillMaxWidth()) }
            else if (narrowPane) { Line { ofModel(Modifier.weight(1f)); ofYear(Modifier.width(col(104))) }; ofWord(Modifier.fillMaxWidth()) }
            else Line { ofModel(Modifier.weight(1f)); ofYear(Modifier.width(col(120))); ofWord(Modifier.weight(1.4f)) }
        }
        StatusLine(busy, err)
        res?.let { r ->
            @Suppress("UNCHECKED_CAST") val recalls = r["recalls"] as List<Map<String, Any?>>
            @Suppress("UNCHECKED_CAST") val cp = r["complaints"] as Map<String, Any?>
            TableHead { HeadCell("리콜 ${recalls.size}건", Modifier.weight(1f)) }
            if (recalls.isEmpty()) TableRow(0) { Text("이 이름과 연식으로 나온 리콜이 없어요. 모델 이름이 미국에서 쓰는 영어 이름과 다르면 못 찾아요", style = MaterialTheme.typography.bodyMedium) }
            recalls.forEachIndexed { i, x -> TableRow(i) { Column { Text("${x["component"]} · ${x["campaign"]}", fontWeight = FontWeight.Medium); Text("${x["summary"] ?: ""}\n조치: ${x["remedy"] ?: "-"}", style = MaterialTheme.typography.bodySmall, maxLines = 6) } } }
            TableHead { HeadCell("소비자 신고 ${cp["total"]}건 중 거른 것 ${cp["matched"]}건", Modifier.weight(1f)) }
            @Suppress("UNCHECKED_CAST") (cp["topComponents"] as List<Map<String, Any?>>).takeIf { it.isNotEmpty() }?.let { tc -> Note("신고가 많은 부위: " + tc.joinToString(" · ") { "${it["component"]} ${it["count"]}" }) }
            @Suppress("UNCHECKED_CAST") (cp["complaints"] as List<Map<String, Any?>>).forEachIndexed { i, c -> TableRow(i) { Column { Text("${c["components"]}", fontWeight = FontWeight.Medium); Text("${c["summary"] ?: ""}", style = MaterialTheme.typography.bodySmall, maxLines = 5) } } }
            Note("미국에 팔린 차 기준이고, 소비자 신고는 확인되지 않은 경험담(영어)이에요.")
        }
    }
}

// ─────────── 차량 기록 ───────────

/** 차량 기록: 예전에 본 차를 골라 바로 진단 */
@Composable
fun VehicleRecordsScreen() {
    val list by AppGraph.vehicles.collectAsStateWithLifecycle()
    val current by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    var q by rememberSaveable { mutableStateOf("") }
    var sel by remember { mutableStateOf<String?>(null) }
    var edit by remember { mutableStateOf<VehicleRecord?>(null) }
    val df = remember { SimpleDateFormat("yy.MM.dd HH:mm", Locale.KOREA) }
    val shown = list.filter { q.isBlank() || listOf(it.plate, it.title, it.vin, it.memo).any { s -> s.contains(q, true) } }
    val cur = shown.firstOrNull { it.id == (sel ?: current?.id) }
    ToolPage(keys = listOf(
        FKey("이 차 진단", Icons.Outlined.CarRepair, enabled = cur != null, main = true) { cur?.let { AppGraph.applyVehicle(it); Ui.goHome() } },
        FKey("고치기", Icons.Outlined.Edit, enabled = cur != null) { edit = cur },
        FKey("새 차 등록", Icons.Outlined.Add) { edit = VehicleRecord("v${System.currentTimeMillis()}") },
    )) {
        Block { OutlinedTextField(q, { q = it }, label = { Text("차량 찾기") }, placeholder = { Text("차량번호 · 차종 · 차대번호 · 메모") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
        TableHead { HeadCell("차량", Modifier.weight(1f)); HeadCell("지난 진단", Modifier.weight(1f)) }
        if (shown.isEmpty()) EmptyBody("차량 기록이 없어요", "한 번 진단한 차는 차대번호로 저절로 등록돼요")
        shown.forEachIndexed { i, v ->
            TableRow(i, selected = cur?.id == v.id, minHeight = 60.dp, onClick = { sel = v.id }) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(v.title + if (current?.id == v.id) "  (지금 차)" else "", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    listOfNotNull(v.plate.ifBlank { null }, v.engine.ifBlank { null }, v.mileageKm?.let { "%,dkm".format(it) }).takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (v.vin.isNotBlank()) LongText(v.vin, MaterialTheme.typography.bodySmall, MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(Modifier.weight(1f)) { Text(v.lastSummary.ifBlank { "아직 없음" }, style = MaterialTheme.typography.bodyMedium, maxLines = 2); Text(df.format(Date(v.updatedAt)) + if (v.memo.isNotBlank()) " · ${v.memo}" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2) }
            }
        }
    }
    edit?.let { e -> VehicleSelectDialog(e) { edit = null } }
}
