package dev.semanti.scan.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.Catalog
import dev.semanti.scan.core.vehicle.Models
import dev.semanti.scan.core.vehicle.Support
import dev.semanti.scan.core.vehicle.VehicleRecord
import dev.semanti.scan.core.vehicle.Vin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 차량 기록에 저장하고 이 차로 진단 시작(차종 선택 화면과 상세 입력 창이 같이 써요) */
fun saveAndApplyVehicle(picked: VehicleRecord) {
    // 아직 앞 차에 연결된 채 다음 차를 고르기도 해요. 앞 차의 차대번호가 고른 차와 어긋나면 붙이지 않아요
    val r = if (picked.vin.isNotBlank() && picked.vin == AppGraph.conn.value.vin && Vin.contradicts(picked.vin, picked)) picked.copy(vin = "", vinSource = "") else picked
    val rec = r.copy(updatedAt = System.currentTimeMillis(), vinSource = if (r.vinSource.isBlank() && r.vin.isNotBlank()) "직접 고름" else r.vinSource)
    // 고치는 중이면(같은 기록) 그대로 바꿔 넣어요 — 지운 칸도 지운 대로. 새 기록은 VIN·번호판이 같은 기록과 합쳐요
    val list = AppGraph.vehicles.value
    AppGraph.saveVehicles(if (list.any { it.id == rec.id }) (listOf(rec) + list.filter { it.id != rec.id }) else VehicleRecord.upsert(list, rec))
    AppGraph.learnVin(rec)
    AppGraph.vehicles.value.firstOrNull { (rec.vin.isNotBlank() && it.vin == rec.vin) || it.id == rec.id || (rec.plate.isNotBlank() && it.plate == rec.plate) }?.let { AppGraph.applyVehicle(it) }
}

/**
 * 차종 선택: 제조사 │ 차종 │ 세대·연식 │ 엔진 을 칸으로 나눠 왼쪽부터 골라요(스캐너의 차종 선택 화면).
 * 넓은 창은 네 칸을 한꺼번에, 세운 태블릿은 두 칸씩 두 장, 휴대전화는 한 칸씩 넉 장. 칸이 좁아져서 이름이 꺾이지 않게 해요.
 * 찾기는 화면 전체를 써요. 제조사와 차종 이름을 같이 찾아요. 목록에 없는 차·차량번호·메모는 '상세 입력'에서.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VehicleSelectScreen(initial: VehicleRecord?, onDone: () -> Unit) {
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    fun fresh() = VehicleRecord("v${System.currentTimeMillis()}", vin = AppGraph.vinHere(), brand = conn.brand, year = conn.modelYear)
    // 지금 차를 다른 차로 바꾸는 경우가 많아서, 차종을 바꾸면 새 기록으로 만들어요(예전 기록을 덮어쓰지 않게)
    var r by remember { mutableStateOf(initial ?: fresh()) }
    var detail by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var step by remember { mutableIntStateOf(0) }
    var finding by remember { mutableStateOf(false) }; var find by remember { mutableStateOf("") }
    fun edited(n: VehicleRecord): VehicleRecord = if (initial != null && n.id == initial.id && initial.model.isNotBlank() && (n.brand != initial.brand || n.model != initial.model))
        VehicleRecord("v${System.currentTimeMillis()}", vin = AppGraph.vinHere(), brand = n.brand, model = n.model, generation = n.generation, year = n.year, engineLabel = n.engineLabel, fuel = n.fuel) else n

    val gens = remember(r.brand, r.model) { Catalog.generations(r.brand, r.model) }
    val gen = gens.firstOrNull { it.code == r.generation }
    val years = gen?.let { g -> Models.years().filter { g.covers(it) } } ?: Models.years()

    val low = LocalConfiguration.current.screenHeightDp < 600
    val steps = narrowWindow || shortWindow || low && !twoPane   // 한 단계씩 고르는 배치(칸 이름은 탭에 있어요)
    val pages = !steps && !twoPane                               // 두 칸씩 두 장(세운 태블릿)
    // 다른 차를 고르면 앞에서 고른 연료·배기량이 따라가지 않게 비워요
    fun pickModel(b: Brand, x: String) {
        if (b != r.brand || x != r.model) { val ev = Catalog.electricOnly(b, x); val y = r.year.takeIf { b == r.brand }
            r = edited(r.copy(brand = b, model = x, generation = Catalog.generations(b, x).singleOrNull()?.code ?: Catalog.generationFor(b, x, y)?.code ?: "", year = y, engineLabel = if (ev) "전기" else "", fuel = if (ev) "전기" else "", displacementL = null, cylinders = null, transmission = "")) }
        msg = Support.note(r); step = 2
    }
    fun pickBrand(b: Brand?) { if (b != null && b != r.brand) { r = edited(r.copy(brand = b, model = "", generation = "", engineLabel = "", year = null, fuel = "", displacementL = null, cylinders = null, transmission = "")); msg = null }; step = 1 }
    val pill: @Composable (Modifier) -> Unit = { m -> SearchPill("제조사나 차종 찾기", m) { find = ""; finding = true } }
    val brandCol: @Composable (Modifier) -> Unit = { m -> Zone(if (steps) "" else "제조사", m, if (steps) ({ pill(Modifier.fillMaxWidth()) }) else null) { MakerList(r.brand, "") { pickBrand(it) } } }
    val models = remember(r.brand) { Catalog.models(r.brand) }
    val modelCol: @Composable (Modifier) -> Unit = { m -> Zone(if (steps) "" else "차종", models, { it }, r.model, m, "제조사를 먼저 고르세요.\n목록에 없는 차는 '상세 입력'에서 직접 적어 주세요", { if (Catalog.isTruck(r.brand, it)) "24V" else "" }, { modelSub(r.brand, it) },
        if (steps && models.size > 15) ({ pill(Modifier.fillMaxWidth()) }) else null) { x -> pickModel(r.brand, x) } }
    val genCol: @Composable (Modifier) -> Unit = { m -> Zone("세대", gens.map { it.code }, { c -> gens.first { it.code == c }.label }, r.generation, m, if (r.model.isBlank()) "차종을 먼저 고르세요" else "세대 정보 없음") { c ->
        val g = gens.first { it.code == c }; r = r.copy(generation = c, year = r.year?.takeIf { g.covers(it) }, engineLabel = if (c == r.generation || g.engines.isEmpty()) r.engineLabel else g.engines.singleOrNull()?.takeIf { it.fuel == "전기" }?.title ?: ""); msg = Support.note(r) } }
    val yearCol: @Composable (Modifier) -> Unit = { m -> Zone("연식", years, { "$it" }, r.year, m) { y ->
        r = r.copy(year = y, generation = if (gen == null && gens.isNotEmpty()) Catalog.generationFor(r.brand, r.model, y)?.code ?: r.generation else r.generation); msg = Support.note(r); step = 3 } }
    val engCol: @Composable (Modifier) -> Unit = { m ->
        if (gen != null && gen.engines.isNotEmpty()) Zone("엔진", gen.engines, { it.title }, gen.engines.firstOrNull { it.title == r.engineLabel }, m) { e -> r = r.copy(engineLabel = e.title, fuel = e.fuel, displacementL = e.displacementL, cylinders = e.cylinders) }
        else Zone("연료", if (r.model.isBlank()) emptyList() else if (Catalog.electricOnly(r.brand, r.model)) listOf("전기") else Models.FUELS, { it }, r.fuel, m, "차종을 먼저 고르세요") { f -> r = r.copy(fuel = f) }
    }
    val txCol: @Composable (Modifier) -> Unit = { m ->
        val auto = dev.semanti.scan.core.vehicle.Fit.transmission(r.copy(transmission = ""))
        Zone("변속기", dev.semanti.scan.core.vehicle.Fit.transmissions(r), { it }, r.transmission.ifBlank { auto }, m) { t -> r = r.copy(transmission = t) }
    }

    Dialog(onDismissRequest = onDone, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        DialogBars()
        val bar = MaterialTheme.colorScheme.surfaceContainer; val short = shortWindow; val rail = short && !narrowWindow; val slot = remember { KeySlot().also { Ui.slots["vehicle"] = it } }
        val picked = listOf(r.brand.short.takeIf { r.brand != Brand.OTHER }, r.model, r.gen, r.year?.toString(), r.engineLabel.ifBlank { r.fuel }).filterNot { it.isNullOrBlank() }.joinToString("  ")
        // 두 칸씩 고르는 단계: 낮은 창에서는 옆으로, 폰을 세우면 위아래로 나눠요
        val pair: @Composable (Float, @Composable (Modifier) -> Unit, @Composable (Modifier) -> Unit) -> Unit = { part, one, two ->
            if (short || !narrowWindow) Row(Modifier.fillMaxSize()) { one(Modifier.weight(part)); VerticalDivider(); two(Modifier.weight(1 - part)) } else Column(Modifier.fillMaxSize()) { one(Modifier.weight(part)); HorizontalDivider(); two(Modifier.weight(1 - part)) }
        }
        AnimatedContent(finding, Modifier.fillMaxSize().background(bar), transitionSpec = { Motion.fade() }, label = "find") { searching ->
        if (searching) SearchPane(find, { find = it }, "제조사나 차종 이름(영어도 돼요)", { finding = false }, Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { MakerList(r.brand, find, onModel = { b, x -> pickModel(b, x); finding = false }) { pickBrand(it); finding = false } }
        }
        else CompositionLocalProvider(LocalKeySlot provides slot, LocalScreen provides ScreenRef("vehicle", true), LocalCards provides !steps) { Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            BarText(1.15f) { TopAppBar(actions = { if (!steps) pill(Modifier.padding(end = 8.dp).width(if (pages) 280.dp else 360.dp)) }, title = { Column {
                if (!short) Text("차종 선택")
                Text(picked.ifBlank { if (steps || pages) "제조사부터 차례로 고르세요" else "왼쪽부터 차례로 고르세요" }, style = if (short) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium, color = if (short) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } }, navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.Outlined.Close, "닫기") } }, expandedHeight = if (short) 48.dp else TopAppBarDefaults.TopAppBarExpandedHeight, windowInsets = WindowInsets(0), colors = TopAppBarDefaults.topAppBarColors(containerColor = bar)) }
            Row(Modifier.weight(1f)) {
                Surface(Modifier.weight(1f).fillMaxHeight(), color = MaterialTheme.colorScheme.surface) {
                    // 칸들을 담는 틀: 위에 알림, 아래에 나란한 칸
                    val zones: @Composable (@Composable RowScope.() -> Unit) -> Unit = { cols -> Column(Modifier.fillMaxSize().padding(EDGE), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Reveal(msg) { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp), content = cols)
                    } }
                    val stack: @Composable RowScope.(Float, @Composable (Modifier) -> Unit, @Composable (Modifier) -> Unit) -> Unit = { part, one, two -> Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(16.dp)) { one(Modifier.weight(part)); two(Modifier.weight(1 - part)) } }
                    if (pages) Tabbed(listOf("제조사 · 차종", "세대 · 연식 · 엔진"), step / 2, { step = it * 2 }) { t -> zones { if (t == 0) { brandCol(Modifier.weight(1f)); modelCol(Modifier.weight(1.2f)) } else { stack(0.45f, genCol, yearCol); stack(0.6f, engCol, txCol) } } }
                    else if (!steps) zones { brandCol(Modifier.weight(0.85f)); modelCol(Modifier.weight(1.15f)); stack(0.45f, genCol, yearCol); stack(0.6f, engCol, txCol) }
                    else Tabbed(listOf("제조사", "차종", "세대·연식", "엔진·변속기"), step, { step = it }) { t -> Column(Modifier.fillMaxSize()) {
                        Reveal(msg) { Note(it) }
                        Box(Modifier.weight(1f)) { when (t) { 0 -> brandCol(Modifier.fillMaxHeight()); 1 -> modelCol(Modifier.fillMaxHeight()); 2 -> pair(0.45f, genCol, yearCol); else -> pair(0.6f, engCol, txCol) } }
                    } }
                }
                if (rail) KeyRailHost(slot, hold = true)
            }
            if (!rail) KeyBarHost(slot, false, hold = true)
            FunctionKeys(listOf(
                FKey("확인", Icons.Outlined.Check, enabled = r.brand != Brand.OTHER || r.model.isNotBlank(), main = true) { saveAndApplyVehicle(r); onDone() },
                FKey(if (busy) "읽는 중" else "VIN 자동", Icons.Outlined.QrCodeScanner, enabled = !busy) {
                    val vin = AppGraph.vinHere().ifBlank { r.vin }
                    if (vin.length != 17) msg = if (conn.connected) "차에서 차대번호를 못 읽었어요. '상세 입력'에서 17자리를 직접 넣을 수 있어요." else "통신을 연결하면 차대번호로 자동 선택해요. '상세 입력'에서 직접 넣어도 돼요."
                    else { busy = true; msg = "차대번호로 찾는 중…"; scope.launch {
                        val g = withContext(Dispatchers.IO) { runCatching { AppGraph.resolveVin(vin) }.getOrNull() }; busy = false
                        if (g == null) msg = "차대번호를 해석하지 못했어요" else {
                            // 다른 차의 정보가 섞이지 않게 새로 채워요
                            r = g.apply((if (initial?.vin == vin) r else fresh()).copy(vin = vin, brand = g.brand, model = "", generation = "", engineLabel = "", year = null))
                            step = if (g.model.isBlank()) 1 else 2   // 다음에 고를 칸으로
                            msg = if (g.model.isBlank()) "제조사·연식만 알 수 있었어요. 차종은 골라 주세요(고르면 다음부터 자동)" else "${g.source}에서 채웠어요. 맞는지 확인하세요"
                        }
                    } }
                },
                FKey("초기화", Icons.Outlined.Refresh) { r = fresh().copy(brand = Brand.OTHER, year = null); step = 0; msg = null },
                FKey("상세 입력", Icons.Outlined.EditNote) { detail = true },
                FKey("차량 기록", Icons.Outlined.History) { onDone(); Ui.openTool("vehicles") },
            ))
        } }
        }
    }
    if (detail) VehicleSelectDialog(r) { detail = false; onDone() }
}

/** 칸을 카드로 나눠 놓는 배치인지(한 단계씩 고를 때는 화면 가득한 목록) */
private val LocalCards = compositionLocalOf { true }

/** 고르기 칸 하나: 머리글 + (있으면) 찾기 + 목록. 태블릿은 칸마다 카드, 휴대전화는 화면 가득한 목록 */
@Composable
private fun Zone(title: String, modifier: Modifier, find: (@Composable () -> Unit)?, list: @Composable () -> Unit) {
    val body: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize()) {
            if (title.isNotEmpty()) Text(title, Modifier.padding(start = 16.dp, top = if (shortWindow) 8.dp else 16.dp, bottom = if (shortWindow) 4.dp else 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            find?.let { f -> Box(Modifier.padding(start = 12.dp, end = 12.dp, top = if (title.isEmpty()) 8.dp else 0.dp, bottom = 4.dp)) { f() } }
            Box(Modifier.weight(1f)) { list() }
        }
    }
    if (LocalCards.current) Panel(modifier) { body() } else Box(modifier.fillMaxWidth()) { body() }
}

/** 이름 목록 칸. 열 때 고른 줄이 보이게 하고, 넓은 자리에서는 여러 칸으로 늘어놓아요 */
@Composable
private fun <T> Zone(title: String, list: List<T>, label: (T) -> String, selected: T?, modifier: Modifier, empty: String = "", mark: (T) -> String = { "" }, sub: (T) -> String = { "" }, find: (@Composable () -> Unit)? = null, onPick: (T) -> Unit) = Zone(title, modifier, find) {
    val state = rememberLazyGridState()
    // 목록이 바뀌거나 고른 것이 지워지면 처음부터. 누른 줄은 그 자리에 둬요
    val none = selected !in list
    LaunchedEffect(list, none) { val i = list.indexOf(selected); if (i < 0) state.scrollToItem(0) else if (state.layoutInfo.visibleItemsInfo.none { it.index == i }) state.scrollToItem(maxOf(0, i - 2)) }
    if (list.isEmpty()) Text(empty, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    LazyVerticalGrid(GridCells.Adaptive(260.dp), Modifier.fillMaxSize(), state) { items(list) { x -> PickRow(label(x), sub(x), mark(x), x == selected) { onPick(x) } } }
}
