package dev.semanti.scan.ui

import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.Models
import dev.semanti.scan.core.vehicle.Catalog
import dev.semanti.scan.core.vehicle.Engine
import dev.semanti.scan.core.vehicle.Vin
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.semanti.scan.core.vehicle.VehicleRecord
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 차종 선택(지스캔 순서): 제조사 → 차종 → 연식 → 연료·엔진. 차량번호·주행거리·메모도 같이 적어 두면 차량 기록이 돼요.
 * VIN 을 읽은 차는 제조사·연식이 미리 채워져요.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VehicleSelectDialog(initial: VehicleRecord?, onDone: () -> Unit) {
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var r by remember {
        mutableStateOf(initial ?: VehicleRecord("v${System.currentTimeMillis()}", vin = conn.vin ?: "", brand = conn.brand, year = conn.modelYear))
    }
    var dispText by remember { mutableStateOf(r.displacementL?.toString() ?: "") }
    var customModel by remember { mutableStateOf(r.model.isNotBlank() && Models.BY_BRAND[r.brand]?.contains(r.model) != true) }
    val gens = remember(r.brand, r.model, customModel) { if (customModel) emptyList() else Catalog.generations(r.brand, r.model) }
    val gen = gens.firstOrNull { it.code == r.generation }
    // 엔진: 목록에서 골랐거나(engineLabel 이 세대 엔진 중 하나) 직접 입력
    var customEngine by remember { mutableStateOf(r.engineLabel.isBlank() && (r.fuel.isNotBlank() || r.displacementL != null)) }
    var resolving by remember { mutableStateOf(false) }
    var modelQuery by remember { mutableStateOf("") }
    var vinNote by remember { mutableStateOf<String?>(null) }
    fun pickEngine(e: Engine) {
        r = r.copy(engineLabel = e.title, fuel = e.fuel, displacementL = e.displacementL, cylinders = e.cylinders); dispText = e.displacementL?.toString() ?: ""; customEngine = false
    }
    fun fillFromVin() {
        val vin = r.vin
        resolving = true; vinNote = null
        scope.launch {
            val g = withContext(Dispatchers.IO) { runCatching { AppGraph.resolveVin(vin) }.getOrNull() }
            resolving = false
            if (g == null) { vinNote = "차대번호를 해석하지 못했어요"; return@launch }
            // 사용자가 고른 칸은 그대로 두고 빈 칸만 채워요
            r = g.apply(r.copy(brand = if (r.brand == Brand.OTHER) g.brand else r.brand))
            dispText = r.displacementL?.toString() ?: dispText
            customModel = r.model.isNotBlank() && Models.BY_BRAND[r.brand]?.contains(r.model) != true
            customEngine = r.engineLabel.isBlank() && (r.fuel.isNotBlank() || r.displacementL != null)
            vinNote = if (g.model.isBlank()) "${g.source}: 제조사·연식만 알 수 있었어요. 차종은 직접 골라 주세요 (고르면 같은 앞자리 차는 다음부터 자동)" else "${g.source}에서 채웠어요"
        }
    }
    AlertDialog(onDismissRequest = onDone, title = { Text("차종 선택") },
        text = {
            Column(Modifier.heightIn(max = 600.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // 0. 차대번호 — 먼저 넣으면 아래 칸이 채워져요
                Step("차대번호 (VIN)")
                OutlinedTextField(r.vin, { v -> r = r.copy(vin = v.uppercase().filter { it.isLetterOrDigit() }.take(17)); vinNote = null }, label = { Text("17자리") },
                    supportingText = { Text("차에서 읽히면 자동으로 들어가요") },
                    singleLine = true, textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace), modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val vi = remember(r.vin) { r.vin.takeIf { it.length >= 10 }?.let { Vin.decode(it) } }
                    Text(vi?.let { listOfNotNull(it.maker.ifBlank { null }, it.country.ifBlank { null }, it.modelYear?.let { y -> "${y}년형" }, it.plant.takeIf { p -> p.length > 1 }?.let { p -> "$p 공장" },
                        it.problem).joinToString(" · ") } ?: "", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                        color = if (vi?.valid != false) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                    FilledTonalButton(enabled = r.vin.length == 17 && !resolving, onClick = { fillFromVin() }) { Text(if (resolving) "찾는 중…" else "VIN으로 채우기") }
                }
                vinNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }

                Step("1. 제조사")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Brand.entries.forEach { b ->
                        FilterChip(selected = r.brand == b, onClick = {
                            if (r.brand != b) { r = r.copy(brand = b, model = "", generation = "", engineLabel = ""); modelQuery = "" }
                            customModel = Models.BY_BRAND[b] == null
                        }, label = { Text(b.label) })
                    }
                }
                Step("2. 차종")
                Models.BY_BRAND[r.brand]?.let { all ->
                    // 차종이 많으면(현대·기아·BMW·벤츠…) 이름으로 찾기
                    if (all.size > 12) OutlinedTextField(modelQuery, { modelQuery = it.take(20) }, label = { Text("차종 찾기 (${all.size}개)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    val q = modelQuery.trim().replace(" ", "")
                    val list = if (q.isEmpty()) all else all.filter { it.replace(" ", "").contains(q, ignoreCase = true) || it == r.model }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        list.forEach { m -> FilterChip(selected = r.model == m && !customModel, onClick = {
                            if (r.model != m) r = r.copy(model = m, generation = Catalog.generationFor(r.brand, m, r.year)?.code ?: "", engineLabel = "")
                            customModel = false
                        }, label = { Text(m) }) }
                        FilterChip(selected = customModel, onClick = { customModel = true; r = r.copy(model = "", generation = "", engineLabel = ""); customEngine = true }, label = { Text("목록에 없음") })
                    }
                }
                if (customModel || Models.BY_BRAND[r.brand] == null)
                    OutlinedTextField(r.model, { r = r.copy(model = it.take(30)) }, label = { Text("차종 이름") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (gens.isNotEmpty()) {
                    Step("3. 세대")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        gens.forEach { g -> FilterChip(selected = r.generation == g.code, onClick = {
                            r = r.copy(generation = g.code, year = r.year?.takeIf { g.covers(it) }, engineLabel = if (g.code == r.generation) r.engineLabel else "")
                        }, label = { Text(g.label) }) }
                    }
                }
                Step(if (gens.isNotEmpty()) "4. 연식" else "3. 연식")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val ys = gen?.let { g -> Models.years().filter { g.covers(it) } } ?: Models.years()
                    ys.forEach { y -> FilterChip(selected = r.year == y, onClick = {
                        r = r.copy(year = y, generation = if (gen == null && gens.isNotEmpty()) Catalog.generationFor(r.brand, r.model, y)?.code ?: r.generation else r.generation)
                    }, label = { Text("$y") }) }
                }
                Step(if (gens.isNotEmpty()) "5. 엔진" else "4. 연료 · 엔진")
                if (gen != null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        gen.engines.forEach { e -> FilterChip(selected = !customEngine && r.engineLabel == e.title, onClick = { pickEngine(e) }, label = { Text(e.title) }) }
                        FilterChip(selected = customEngine, onClick = { customEngine = true; r = r.copy(engineLabel = "") }, label = { Text("직접 입력") })
                    }
                } else if (gens.isNotEmpty()) {
                    Text("세대를 고르면 그 세대의 엔진이 나와요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (gen == null || customEngine) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Models.FUELS.forEach { f -> FilterChip(selected = r.fuel == f, onClick = { r = r.copy(fuel = f) }, label = { Text(f) }) }
                    }
                    if (Models.needsEngine(r.fuel)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(dispText, { v -> dispText = v.filter { it.isDigit() || it == '.' }.take(4); r = r.copy(displacementL = dispText.toDoubleOrNull()) }, label = { Text("배기량 L (예: 2.0)") }, singleLine = true, modifier = Modifier.widthIn(max = 180.dp))
                            listOf(3, 4, 6, 8).forEach { c -> FilterChip(selected = r.cylinders == c, onClick = { r = r.copy(cylinders = c) }, label = { Text("${c}기통") }) }
                        }
                    }
                }
                if (Models.needsEngine(r.fuel))
                    Text("기통 수는 소리·진동 분석에서 엔진 차수를 계산할 때 써요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Step("변속기")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val auto = dev.semanti.scan.core.vehicle.Fit.transmission(r.copy(transmission = ""))
                    dev.semanti.scan.core.vehicle.Fit.TRANSMISSIONS.forEach { t ->
                        FilterChip(selected = (r.transmission.ifBlank { auto }) == t, onClick = { r = r.copy(transmission = if (r.transmission == t) "" else t) }, label = { Text(t) })
                    }
                }
                Text("수동이면 변속기 제어기(TCU)를, 전기차면 엔진·변속기 제어기를 스캔에서 빼요. 고장코드 검색을 한 번 하면 이 차에 실제로 있는 시스템을 기억해요.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Step("차량 정보 (선택)")
                OutlinedTextField(r.plate, { r = r.copy(plate = it.take(12)) }, label = { Text("차량번호") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(r.mileageKm?.toString() ?: "", { v -> r = r.copy(mileageKm = v.filter(Char::isDigit).take(7).toIntOrNull()) }, label = { Text("주행거리 km") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(r.memo, { r = r.copy(memo = it.take(300)) }, label = { Text("메모 (고객·증상 등)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(enabled = r.brand != Brand.OTHER || r.model.isNotBlank(), onClick = {
                val rec = r.copy(updatedAt = System.currentTimeMillis(), vinSource = if (r.vinSource.isBlank() && r.vin.isNotBlank()) "직접 고름" else r.vinSource)
                // 고치는 중이면(같은 기록) 그대로 바꿔 넣어요 — 지운 칸도 지운 대로. 새 기록은 VIN·번호판이 같은 기록과 합쳐요
                val list = AppGraph.vehicles.value
                AppGraph.saveVehicles(if (list.any { it.id == rec.id }) (listOf(rec) + list.filter { it.id != rec.id }) else VehicleRecord.upsert(list, rec))
                AppGraph.learnVin(rec)
                AppGraph.vehicles.value.firstOrNull { (rec.vin.isNotBlank() && it.vin == rec.vin) || it.id == rec.id || (rec.plate.isNotBlank() && it.plate == rec.plate) }?.let { AppGraph.applyVehicle(it) }
                onDone()
            }) { Text("이 차로 진단") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("취소") } })
}

@Composable
private fun Step(t: String) = Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

/** 차량 기록: 예전에 본 차를 골라 바로 진단 */
@Composable
fun VehicleRecordsScreen() {
    val list by AppGraph.vehicles.collectAsStateWithLifecycle()
    val current by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    var q by remember { mutableStateOf("") }
    var edit by remember { mutableStateOf<VehicleRecord?>(null) }
    var adding by remember { mutableStateOf(false) }
    val df = remember { SimpleDateFormat("yy.MM.dd HH:mm", Locale.KOREA) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 1000.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("한 번 진단한 차는 VIN 으로 자동 등록돼요. 차량번호·메모를 적어 두면 다음에 골라서 바로 진단할 수 있어요.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(q, { q = it }, label = { Text("찾기 (차량번호·차종·VIN·메모)") }, singleLine = true, modifier = Modifier.weight(1f))
            Button(onClick = { adding = true }) { Text("새 차 등록") }
        }
        val shown = list.filter { q.isBlank() || listOf(it.plate, it.title, it.vin, it.memo).any { s -> s.contains(q, true) } }
        if (shown.isEmpty()) Text("기록이 없어요", style = MaterialTheme.typography.bodyLarge)
        shown.forEach { v ->
            ListItem(
                overlineContent = { Text(listOf(v.plate.ifBlank { null }, df.format(Date(v.updatedAt))).filterNotNull().joinToString(" · ")) },
                headlineContent = { Text(v.title + if (current?.id == v.id) " · 지금 차" else "") },
                supportingContent = {
                    Column {
                        if (v.engine.isNotBlank() || v.mileageKm != null) Text(listOfNotNull(v.engine.ifBlank { null }, v.mileageKm?.let { "%,d km".format(it) }).joinToString(" · "))
                        if (v.vin.isNotBlank()) Text(v.vin + if (v.vinSource.isNotBlank()) "  · ${v.vinSource}" else "", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        if (v.memo.isNotBlank()) Text(v.memo, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                        if (v.lastSummary.isNotBlank()) Text("지난 진단: ${v.lastSummary}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                    }
                },
                trailingContent = {
                    Column(horizontalAlignment = Alignment.End) {
                        OutlinedButton(onClick = { AppGraph.applyVehicle(v); Ui.tool.value = null; Ui.tab.value = Tab.HOME }) { Text("이 차 진단") }
                        TextButton(onClick = { edit = v }) { Text("고치기") }
                    }
                })
            HorizontalDivider()
        }
    }
    edit?.let { e -> VehicleSelectDialog(e) { edit = null } }
    if (adding) VehicleSelectDialog(VehicleRecord("v${System.currentTimeMillis()}")) { adding = false }
}
