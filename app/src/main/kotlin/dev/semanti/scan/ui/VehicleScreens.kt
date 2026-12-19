package dev.semanti.scan.ui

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
    var r by remember {
        mutableStateOf(initial ?: VehicleRecord("v${System.currentTimeMillis()}", vin = conn.vin ?: "", brand = conn.brand, year = conn.modelYear))
    }
    var dispText by remember { mutableStateOf(r.displacementL?.toString() ?: "") }
    var customModel by remember { mutableStateOf(r.model.isNotBlank() && Models.BY_BRAND[r.brand]?.contains(r.model) != true) }
    AlertDialog(onDismissRequest = onDone, title = { Text("차종 선택") },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Step("1. 제조사")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (Models.BY_BRAND.keys + listOf(Brand.BMW, Brand.MERCEDES, Brand.AUDI, Brand.VOLKSWAGEN, Brand.TOYOTA, Brand.LEXUS, Brand.HONDA, Brand.TESLA, Brand.VOLVO, Brand.OTHER)).forEach { b ->
                        FilterChip(selected = r.brand == b, onClick = { r = r.copy(brand = b, model = if (r.brand == b) r.model else ""); customModel = Models.BY_BRAND[b] == null }, label = { Text(b.label) })
                    }
                }
                Step("2. 차종")
                Models.BY_BRAND[r.brand]?.let { list ->
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        list.forEach { m -> FilterChip(selected = r.model == m && !customModel, onClick = { r = r.copy(model = m); customModel = false }, label = { Text(m) }) }
                        FilterChip(selected = customModel, onClick = { customModel = true; r = r.copy(model = "") }, label = { Text("목록에 없음") })
                    }
                }
                if (customModel || Models.BY_BRAND[r.brand] == null)
                    OutlinedTextField(r.model, { r = r.copy(model = it.take(30)) }, label = { Text("차종 이름") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Step("3. 연식")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Models.years().forEach { y -> FilterChip(selected = r.year == y, onClick = { r = r.copy(year = y) }, label = { Text("$y") }) }
                }
                Step("4. 연료 · 엔진")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Models.FUELS.forEach { f -> FilterChip(selected = r.fuel == f, onClick = { r = r.copy(fuel = f) }, label = { Text(f) }) }
                }
                if (Models.needsEngine(r.fuel)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(dispText, { v -> dispText = v.filter { it.isDigit() || it == '.' }.take(4); r = r.copy(displacementL = dispText.toDoubleOrNull()) }, label = { Text("배기량 L (예: 2.0)") }, singleLine = true, modifier = Modifier.widthIn(max = 180.dp))
                        listOf(3, 4, 6, 8).forEach { c -> FilterChip(selected = r.cylinders == c, onClick = { r = r.copy(cylinders = c) }, label = { Text("${c}기통") }) }
                    }
                    Text("기통 수는 소리·진동 분석에서 엔진 차수를 계산할 때 써요", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Step("5. 차량 정보 (선택)")
                OutlinedTextField(r.plate, { r = r.copy(plate = it.take(12)) }, label = { Text("차량번호") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(r.mileageKm?.toString() ?: "", { v -> r = r.copy(mileageKm = v.filter(Char::isDigit).take(7).toIntOrNull()) }, label = { Text("주행거리 km") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(r.vin, { v -> r = r.copy(vin = v.uppercase().filter { it.isLetterOrDigit() }.take(17)) }, label = { Text("차대번호 (차에서 읽히면 자동)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(r.memo, { r = r.copy(memo = it.take(300)) }, label = { Text("메모 (고객·증상 등)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(enabled = r.brand != Brand.OTHER || r.model.isNotBlank(), onClick = {
                val rec = r.copy(updatedAt = System.currentTimeMillis())
                // 고치는 중이면(같은 기록) 그대로 바꿔 넣어요 — 지운 칸도 지운 대로. 새 기록은 VIN·번호판이 같은 기록과 합쳐요
                val list = AppGraph.vehicles.value
                AppGraph.saveVehicles(if (list.any { it.id == rec.id }) (listOf(rec) + list.filter { it.id != rec.id }) else VehicleRecord.upsert(list, rec))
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
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp).widthIn(max = 1000.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                        if (v.vin.isNotBlank()) Text(v.vin, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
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
