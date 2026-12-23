package dev.semanti.scan.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.heavy.HeavyEcus
import dev.semanti.scan.core.obd.SystemGroup
import dev.semanti.scan.core.vehicle.Brand

/**
 * 스캐너의 '시스템 선택'처럼 검색할 제어기를 고르는 창. 파워트레인·샤시·바디·네트워크로 묶어 보여 주고,
 * 묶음 이름을 누르면 그 묶음을 한꺼번에 켜고 꺼요. 고른 건 다음에도 그대로 남아요.
 * onDone(null) 은 취소.
 */
@Composable
fun SystemPickerDialog(brand: Brand, initial: Set<Int>, vehicle: dev.semanti.scan.core.vehicle.VehicleRecord? = null, onDone: (Set<Int>?) -> Unit) {
    val F = dev.semanti.scan.core.vehicle.Fit
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val every = remember(brand, vehicle, conn.truck) { AppGraph.systems(brand, vehicle) }
    val verdict = remember(every, vehicle) { every.associate { (tx, n) -> tx to F.system(tx, n, vehicle) } }
    // 이 차에 구조상 없는 시스템은 아래로 접어 두고, 지난 스캔에서 응답한 것부터 보여요
    val all = remember(verdict) { every.filter { verdict[it.first]?.level != dev.semanti.scan.core.vehicle.Fit.Level.NO }.sortedBy { if (verdict[it.first]?.level == dev.semanti.scan.core.vehicle.Fit.Level.YES) 0 else 1 } }
    val absent = remember(verdict) { every.filter { verdict[it.first]?.level == dev.semanti.scan.core.vehicle.Fit.Level.NO } }
    var showAbsent by remember { mutableStateOf(false) }
    var sel by remember { mutableStateOf(initial.filter { id -> every.any { it.first == id } }.toSet().ifEmpty { all.filter { verdict[it.first]?.level == dev.semanti.scan.core.vehicle.Fit.Level.YES }.map { it.first }.toSet() }) }
    val groups = remember(all) { all.groupBy { (tx, name) -> SystemGroup.of(name, "%03X".format(tx)) }.toSortedMap(compareBy { it.ordinal }) }
    AlertDialog(onDismissRequest = { onDone(null) }, properties = STAY,
        title = { Text("검색할 시스템 고르기") },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
                Text(if (brand == Brand.OTHER) "제조사를 모르면 표준 주소만 보여요. 차종을 고르거나 차대번호를 읽으면 그 제조사의 시스템 목록이 나와요."
                    else if (dev.semanti.scan.core.uds.EcuHints.needsSweep(brand) && vehicle?.units.isNullOrEmpty()) "${dev.semanti.scan.core.diag.Advisor.josa(brand.short, "은", "는")} 공개된 제어기 주소가 적어 흔한 자리만 보여요. 전체 검색을 한 번 하면 이 차의 제어기를 찾아 여기에 기억해요."
                    else "${brand.short} 제어기 목록이에요. 엔진을 고르면 표준 OBD 고장코드·레디니스도 같이 봐요.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (vehicle != null && (absent.isNotEmpty() || vehicle.ecus.isNotEmpty())) Text(
                    listOfNotNull(vehicle.title, vehicle.ecus.takeIf { it.isNotEmpty() }?.let { "지난 고장코드 검색에서 ${it.size}개 응답" }, absent.takeIf { it.isNotEmpty() }?.let { "이 차에 없는 ${it.size}개는 뺐어요" }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (all.any { verdict[it.first]?.level == dev.semanti.scan.core.vehicle.Fit.Level.YES }) TextButton(onClick = { sel = all.filter { verdict[it.first]?.level == dev.semanti.scan.core.vehicle.Fit.Level.YES }.map { it.first }.toSet() }) { Text("이 차에 있는 것") }
                    TextButton(onClick = { sel = all.map { it.first }.toSet() }) { Text("모두") }
                    TextButton(onClick = { sel = emptySet() }) { Text("모두 해제") }
                }
                groups.forEach { (g, items) ->
                    val ids = items.map { it.first }.toSet()
                    val allOn = sel.containsAll(ids)
                    Row(Modifier.fillMaxWidth().clickable { sel = if (allOn) sel - ids else sel + ids }.padding(top = 12.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GroupPill(g)
                        Text("${items.count { it.first in sel }}/${items.size}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        Text(if (allOn) "묶음 해제" else "묶음 선택", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    items.forEach { (tx, name) ->
                        Row(Modifier.fillMaxWidth().clickable { sel = if (tx in sel) sel - tx else sel + tx }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = tx in sel, onCheckedChange = { sel = if (it) sel + tx else sel - tx })
                            Column(Modifier.weight(1f)) {
                                Text(name, style = MaterialTheme.typography.bodyLarge)
                                verdict[tx]?.reason?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (verdict[tx]?.level == dev.semanti.scan.core.vehicle.Fit.Level.YES) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                            Text(HeavyEcus.shown("%03X".format(tx)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (absent.isNotEmpty()) {
                    TextButton(onClick = { showAbsent = !showAbsent }) { Text(if (showAbsent) "이 차에 없는 시스템 접기" else "이 차에 없는 시스템 ${absent.size}개 보기") }
                    if (showAbsent) absent.forEach { (tx, name) ->
                        Row(Modifier.fillMaxWidth().clickable { sel = if (tx in sel) sel - tx else sel + tx }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = tx in sel, onCheckedChange = { sel = if (it) sel + tx else sel - tx })
                            Column(Modifier.weight(1f)) {
                                Text(name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(verdict[tx]?.reason ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(HeavyEcus.shown("%03X".format(tx)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { Button(enabled = sel.isNotEmpty(), onClick = { onDone(sel) }) { Text("${sel.size}개 고르기") } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("취소") } })
}
