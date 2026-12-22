package dev.semanti.scan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab as M3Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.Catalog
import dev.semanti.scan.core.vehicle.Models
import dev.semanti.scan.core.vehicle.VehicleRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 차량 기록에 저장하고 이 차로 진단 시작(차종 선택 화면과 상세 입력 창이 같이 써요) */
fun saveAndApplyVehicle(r: VehicleRecord) {
    val rec = r.copy(updatedAt = System.currentTimeMillis(), vinSource = if (r.vinSource.isBlank() && r.vin.isNotBlank()) "직접 고름" else r.vinSource)
    // 고치는 중이면(같은 기록) 그대로 바꿔 넣어요 — 지운 칸도 지운 대로. 새 기록은 VIN·번호판이 같은 기록과 합쳐요
    val list = AppGraph.vehicles.value
    AppGraph.saveVehicles(if (list.any { it.id == rec.id }) (listOf(rec) + list.filter { it.id != rec.id }) else VehicleRecord.upsert(list, rec))
    AppGraph.learnVin(rec)
    AppGraph.vehicles.value.firstOrNull { (rec.vin.isNotBlank() && it.vin == rec.vin) || it.id == rec.id || (rec.plate.isNotBlank() && it.plate == rec.plate) }?.let { AppGraph.applyVehicle(it) }
}

/**
 * 차종 선택: 제조사 │ 차종 │ 세대·연식 │ 엔진 을 칸으로 나눠 왼쪽부터 골라요(스캐너의 차종 선택 화면).
 * 좁은 화면에선 같은 순서를 한 칸씩. 목록에 없는 차·차량번호·메모는 '상세 입력'에서.
 */
@Composable
fun VehicleSelectScreen(initial: VehicleRecord?, onDone: () -> Unit) {
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    fun fresh() = VehicleRecord("v${System.currentTimeMillis()}", vin = conn.vin ?: "", brand = conn.brand, year = conn.modelYear)
    // 지금 차를 다른 차로 바꾸는 경우가 많아서, 차종을 바꾸면 새 기록으로 만들어요(예전 기록을 덮어쓰지 않게)
    var r by remember { mutableStateOf(initial ?: fresh()) }
    var detail by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var step by remember { mutableIntStateOf(0) }
    fun edited(n: VehicleRecord): VehicleRecord = if (initial != null && n.id == initial.id && initial.model.isNotBlank() && (n.brand != initial.brand || n.model != initial.model))
        VehicleRecord("v${System.currentTimeMillis()}", vin = conn.vin ?: "", brand = n.brand, model = n.model, generation = n.generation, year = n.year) else n

    val gens = remember(r.brand, r.model) { Catalog.generations(r.brand, r.model) }
    val gen = gens.firstOrNull { it.code == r.generation }
    val years = gen?.let { g -> Models.years().filter { g.covers(it) } } ?: Models.years()

    val brandCol: @Composable (Modifier) -> Unit = { m -> Zone("제조사", Brand.entries.toList(), { it.label }, r.brand, m) { b -> if (b != r.brand) r = edited(r.copy(brand = b, model = "", generation = "", engineLabel = "", year = null)); step = 1 } }
    val modelCol: @Composable (Modifier) -> Unit = { m -> Zone("차종", Models.BY_BRAND[r.brand].orEmpty(), { it }, r.model, m, "이 제조사는 목록이 없어요.\n'상세 입력'에서 직접 적어 주세요") { x ->
        if (x != r.model) r = edited(r.copy(model = x, generation = Catalog.generations(r.brand, x).singleOrNull()?.code ?: Catalog.generationFor(r.brand, x, r.year)?.code ?: "", engineLabel = "")); step = 2 } }
    val genCol: @Composable (Modifier) -> Unit = { m -> Zone("세대", gens.map { it.code }, { c -> gens.first { it.code == c }.label }, r.generation, m, if (r.model.isBlank()) "차종을 먼저 고르세요" else "세대 정보 없음") { c ->
        val g = gens.first { it.code == c }; r = r.copy(generation = c, year = r.year?.takeIf { g.covers(it) }, engineLabel = if (c == r.generation) r.engineLabel else "") } }
    val yearCol: @Composable (Modifier) -> Unit = { m -> Zone("연식", years, { "$it" }, r.year, m) { y ->
        r = r.copy(year = y, generation = if (gen == null && gens.isNotEmpty()) Catalog.generationFor(r.brand, r.model, y)?.code ?: r.generation else r.generation); step = 3 } }
    val engCol: @Composable (Modifier) -> Unit = { m ->
        if (gen != null) Zone("엔진", gen.engines, { it.title }, gen.engines.firstOrNull { it.title == r.engineLabel }, m) { e -> r = r.copy(engineLabel = e.title, fuel = e.fuel, displacementL = e.displacementL, cylinders = e.cylinders) }
        else Zone("연료", if (r.model.isBlank()) emptyList() else Models.FUELS, { it }, r.fuel, m, "차종을 먼저 고르세요") { f -> r = r.copy(fuel = f) }
    }
    val txCol: @Composable (Modifier) -> Unit = { m ->
        val auto = dev.semanti.scan.core.vehicle.Fit.transmission(r.copy(transmission = ""))
        Zone("변속기", dev.semanti.scan.core.vehicle.Fit.TRANSMISSIONS, { it }, r.transmission.ifBlank { auto }, m) { t -> r = r.copy(transmission = t) }
    }

    Dialog(onDismissRequest = onDone, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val (bar, _) = barColors()
        Column(Modifier.fillMaxSize().background(bar).windowInsetsPadding(WindowInsets.safeDrawing).background(MaterialTheme.colorScheme.surface)) {
            Row(Modifier.fillMaxWidth().background(bar)) { Text("차종 선택", Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = barColors().second, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
            PaneTitle(listOf(r.brand.label.takeIf { r.brand != Brand.OTHER }, r.model, r.generation, r.year?.toString(), r.engineLabel.ifBlank { r.fuel }).filterNot { it.isNullOrBlank() }.joinToString(" / ").ifBlank { "왼쪽부터 차례로 고르세요" })
            msg?.let { Text(it, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                if (maxWidth > 600.dp) Row(Modifier.fillMaxSize().padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    brandCol(Modifier.weight(0.85f)); modelCol(Modifier.weight(1.15f))
                    Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(6.dp)) { genCol(Modifier.weight(0.45f)); yearCol(Modifier.weight(0.55f)) }
                    Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(6.dp)) { engCol(Modifier.weight(0.6f)); txCol(Modifier.weight(0.4f)) }
                } else Column(Modifier.fillMaxSize()) {
                    ScrollableTabRow(step, edgePadding = 0.dp) { listOf("제조사", "차종", "세대·연식", "엔진·변속기").forEachIndexed { i, t -> M3Tab(step == i, { step = i }, text = { Text(t) }) } }
                    Column(Modifier.weight(1f).padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        when (step) { 0 -> brandCol(Modifier.weight(1f)); 1 -> modelCol(Modifier.weight(1f)); 2 -> { genCol(Modifier.weight(0.45f)); yearCol(Modifier.weight(0.55f)) }; else -> { engCol(Modifier.weight(0.6f)); txCol(Modifier.weight(0.4f)) } }
                    }
                }
            }
            FunctionKeys(listOf(
                FKey("확인", Icons.Outlined.Check, enabled = r.brand != Brand.OTHER || r.model.isNotBlank()) { saveAndApplyVehicle(r); onDone() },
                FKey(if (busy) "읽는 중" else "VIN 자동", Icons.Outlined.QrCodeScanner, enabled = !busy) {
                    val vin = conn.vin ?: r.vin
                    if (vin.length != 17) msg = if (conn.connected) "차에서 차대번호를 못 읽었어요. '상세 입력'에서 17자리를 직접 넣을 수 있어요." else "통신을 연결하면 차대번호로 자동 선택해요. '상세 입력'에서 직접 넣어도 돼요."
                    else { busy = true; msg = "차대번호로 찾는 중…"; scope.launch {
                        val g = withContext(Dispatchers.IO) { runCatching { AppGraph.resolveVin(vin) }.getOrNull() }; busy = false
                        if (g == null) msg = "차대번호를 해석하지 못했어요" else {
                            // 다른 차의 정보가 섞이지 않게 새로 채워요
                            r = g.apply((if (initial?.vin == vin) r else fresh()).copy(vin = vin, brand = g.brand, model = "", generation = "", engineLabel = "", year = null))
                            msg = if (g.model.isBlank()) "제조사·연식만 알 수 있었어요. 차종은 골라 주세요(고르면 다음부터 자동)" else "${g.source}에서 채웠어요. 맞는지 확인하세요"
                        }
                    } }
                },
                FKey("초기화", Icons.Outlined.Refresh) { r = fresh().copy(brand = Brand.OTHER, year = null, vin = conn.vin ?: ""); step = 0; msg = null },
                FKey("상세 입력", Icons.Outlined.EditNote) { detail = true },
                FKey("차량 기록", Icons.Outlined.History) { onDone(); Ui.toolFromList.value = false; Ui.tab.value = Tab.TOOLS; Ui.tool.value = "vehicles" },
                FKey("취소", Icons.Outlined.Close) { onDone() },
            ))
        }
    }
    if (detail) VehicleSelectDialog(r) { detail = false; onDone() }
}

/** 고르기 칸 하나: 머리글 + 목록. 고른 줄은 진하게, 열 때 고른 줄이 보이게 */
@Composable
private fun <T> Zone(title: String, list: List<T>, label: (T) -> String, selected: T?, modifier: Modifier, empty: String = "", onPick: (T) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val state = rememberLazyListState()
    LaunchedEffect(list) { val i = list.indexOf(selected); if (i > 3) state.scrollToItem(i - 2) }
    Surface(modifier, color = cs.surfaceContainerLow, shape = MaterialTheme.shapes.extraSmall) {
        Column(Modifier.fillMaxSize()) {
            TableHead { HeadCell(title) }
            if (list.isEmpty()) Text(empty, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = state) {
                items(list) { x ->
                    val on = x == selected
                    Row(Modifier.fillMaxWidth().background(if (on) cs.primary else androidx.compose.ui.graphics.Color.Transparent).clickable { onPick(x) }.heightIn(min = 44.dp).padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(label(x), color = if (on) cs.onPrimary else cs.onSurface, style = MaterialTheme.typography.bodyMedium, fontWeight = if (on) FontWeight.SemiBold else null, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
