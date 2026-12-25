package dev.semanti.scan.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.Catalog
import dev.semanti.scan.core.vehicle.Engine
import dev.semanti.scan.core.vehicle.Models
import dev.semanti.scan.core.vehicle.VehicleRecord
import dev.semanti.scan.core.vehicle.Vin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 차종 선택: 제조사 → 차종 → 연식 → 연료·엔진. 차량번호·주행거리·메모도 같이 적어 두면 차량 기록이 돼요.
 * VIN 을 읽은 차는 제조사·연식이 미리 채워져요.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VehicleSelectDialog(initial: VehicleRecord?, onDone: () -> Unit) {
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var r by remember {
        mutableStateOf(initial ?: VehicleRecord("v${System.currentTimeMillis()}", vin = AppGraph.vinHere(), brand = conn.brand, year = conn.modelYear))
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
    AlertDialog(onDismissRequest = onDone, properties = STAY, title = { Text("차량 상세 입력") },
        text = {
            Column(Modifier.heightIn(max = 600.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // 0. 차대번호 — 먼저 넣으면 아래 칸이 채워져요
                Step("차대번호 (VIN)")
                OutlinedTextField(r.vin, { v -> r = r.copy(vin = v.uppercase().filter { it in 'A'..'Z' || it.isDigit() }.take(17)); vinNote = null }, label = { Text("17자리") },
                    supportingText = { Text("차에서 읽히면 자동으로 들어가요") },
                    singleLine = true, keyboardOptions = CODE_KEYS, textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace), modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val vi = remember(r.vin) { r.vin.takeIf { it.length >= 10 }?.let { Vin.decode(it) } }
                    Text(vi?.let { listOfNotNull(it.maker.ifBlank { null }, it.country.ifBlank { null }, it.modelYear?.let { y -> "${y}년형" }, it.plant.takeIf { p -> p.length > 1 }?.let { p -> "$p 공장" },
                        it.problem).joinToString(" · ") } ?: "", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                        color = if (vi?.valid != false) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                    FilledTonalButton(enabled = r.vin.length == 17 && !resolving, onClick = { fillFromVin() }) { Text(if (resolving) "찾는 중…" else "VIN으로 채우기") }
                }
                vinNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }

                Step("1. 제조사")
                var picking by remember { mutableStateOf(false) }
                DropButton(if (r.brand == Brand.OTHER) "제조사 고르기" else r.brand.label) { picking = true }
                if (picking) MakerDialog(r.brand, onDone = { picking = false }) { b -> if (b != null) {
                    if (r.brand != b) { r = r.copy(brand = b, model = "", generation = "", engineLabel = ""); modelQuery = "" }
                    customModel = Models.BY_BRAND[b] == null
                } }
                Step("2. 차종")
                Models.BY_BRAND[r.brand]?.let { all ->
                    // 차종이 많으면(현대·기아·BMW·벤츠…) 이름으로 찾기
                    if (all.size > 12) OutlinedTextField(modelQuery, { modelQuery = it.take(20) }, label = { Text("차종 찾기 (${all.size}개)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    val hit = remember(r.brand, modelQuery) { modelsOf(r.brand, modelQuery) }
                    val list = (if (r.model in all && r.model !in hit.take(24)) listOf(r.model) else emptyList()) + hit.take(24)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        list.forEach { m -> PickChip(selected = r.model == m && !customModel, onClick = {
                            if (r.model != m) {
                                if (r.model.isNotBlank()) { r = r.copy(fuel = "", displacementL = null, cylinders = null); dispText = "" }   // 앞에서 고른 차의 엔진이 따라가지 않게
                                r = r.copy(model = m, generation = Catalog.generationFor(r.brand, m, r.year)?.code ?: "", engineLabel = "", fuel = if (Catalog.electricOnly(r.brand, m)) "전기" else r.fuel)
                            }
                            customModel = false
                        }, label = { Text(m) }) }
                        PickChip(selected = customModel, onClick = { customModel = true; r = r.copy(model = "", generation = "", engineLabel = ""); customEngine = true }, label = { Text("목록에 없음") })
                    }
                    if (hit.size > 24) Text("${hit.size - 24}개가 더 있어요. 이름을 치면 나와요(영어도 돼요).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (customModel || Models.BY_BRAND[r.brand] == null)
                    OutlinedTextField(r.model, { r = r.copy(model = it.take(30)) }, label = { Text("차종 이름") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (gens.isNotEmpty()) {
                    Step("3. 세대")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        gens.forEach { g -> PickChip(selected = r.generation == g.code, onClick = {
                            r = r.copy(generation = g.code, year = r.year?.takeIf { g.covers(it) }, engineLabel = if (g.code == r.generation) r.engineLabel else "")
                        }, label = { Text(g.label) }) }
                    }
                }
                Step(if (gens.isNotEmpty()) "4. 연식" else "3. 연식")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val ys = gen?.let { g -> Models.years().filter { g.covers(it) } } ?: Models.years()
                    ys.forEach { y -> PickChip(selected = r.year == y, onClick = {
                        r = r.copy(year = y, generation = if (gen == null && gens.isNotEmpty()) Catalog.generationFor(r.brand, r.model, y)?.code ?: r.generation else r.generation)
                    }, label = { Text("$y") }) }
                }
                Step(if (gens.isNotEmpty()) "5. 엔진" else "4. 연료 · 엔진")
                val listed = gen?.engines?.isNotEmpty() == true      // 세계 목록의 차는 엔진이 안 적혀 있어요
                if (gen != null && listed) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        gen.engines.forEach { e -> PickChip(selected = !customEngine && r.engineLabel == e.title, onClick = { pickEngine(e) }, label = { Text(e.title) }) }
                        PickChip(selected = customEngine, onClick = { customEngine = true; r = r.copy(engineLabel = "") }, label = { Text("직접 입력") })
                    }
                } else if (gen == null && gens.any { it.engines.isNotEmpty() }) {
                    Text("세대를 고르면 그 세대의 엔진이 나와요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (gen == null || !listed || customEngine) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (if (Catalog.electricOnly(r.brand, r.model)) listOf("전기") else Models.FUELS).forEach { f -> PickChip(selected = r.fuel == f, onClick = { r = r.copy(fuel = f) }, label = { Text(f) }) }
                    }
                    if (Models.needsEngine(r.fuel)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(dispText, { v -> dispText = v.filter { it.isDigit() || it == '.' }.take(4); r = r.copy(displacementL = dispText.toDoubleOrNull()) }, label = { Text("배기량 L (예: 2.0)") }, singleLine = true, keyboardOptions = NUMBER_KEYS, modifier = Modifier.widthIn(max = col(180)))
                            listOf(3, 4, 6, 8).forEach { c -> PickChip(selected = r.cylinders == c, onClick = { r = r.copy(cylinders = c) }, label = { Text("${c}기통") }) }
                        }
                    }
                }
                if (Models.needsEngine(r.fuel))
                    Text("기통 수는 소리·진동 분석에서 엔진 차수를 계산할 때 써요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Step("변속기")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val auto = dev.semanti.scan.core.vehicle.Fit.transmission(r.copy(transmission = ""))
                    dev.semanti.scan.core.vehicle.Fit.transmissions(r).forEach { t ->
                        PickChip(selected = (r.transmission.ifBlank { auto }) == t, onClick = { r = r.copy(transmission = if (r.transmission == t) "" else t) }, label = { Text(t) })
                    }
                }
                Text("수동이면 변속기 제어기(TCU)를, 전기차면 엔진·변속기 제어기를 스캔에서 빼요. 고장코드 검색을 한 번 하면 이 차에 실제로 있는 시스템을 기억해요.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Step("차량 정보 (선택)")
                OutlinedTextField(r.plate, { r = r.copy(plate = it.take(12)) }, label = { Text("차량번호") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(r.mileageKm?.toString() ?: "", { v -> r = r.copy(mileageKm = v.filter(Char::isDigit).take(7).toIntOrNull()) }, label = { Text("주행거리 km") }, singleLine = true, keyboardOptions = NUMBER_KEYS, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(r.memo, { r = r.copy(memo = it.take(300)) }, label = { Text("메모 (고객·증상 등)") }, visualTransformation = KoWrap, minLines = 2, modifier = Modifier.typed(r.memo).fillMaxWidth())
            }
        },
        confirmButton = {
            Button(enabled = r.brand != Brand.OTHER || r.model.isNotBlank(), onClick = {
                saveAndApplyVehicle(r)
                onDone()
            }) { Text("이 차로 진단") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("취소") } })
}

@Composable
private fun Step(t: String) = Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
