package dev.semanti.scan.ui

import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.j1939.J1939
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 대형 상용차(트럭·버스·건설기계) J1939 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TruckScreen() {
    val scope = rememberCoroutineScope()
    var res by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var values by remember { mutableStateOf<List<Map<String, Any?>>>(emptyList()) }
    var live by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var agreed by remember { mutableStateOf(false) }
    val conn by AppGraph.conn.collectAsStateWithLifecycle()

    LaunchedEffect(live) {
        if (!live) return@LaunchedEffect
        val e = AppGraph.elm ?: run { err = "어댑터가 연결되지 않았어요"; live = false; return@LaunchedEffect }
        withContext(Dispatchers.IO) { runCatching { J1939.enter(e) }.onFailure { err = it.message; live = false } }
        try {
            while (isActive && live) {
                withContext(Dispatchers.IO) { runCatching { J1939.decodeParams(J1939.listen(e, 1.0)) } }.onSuccess { values = it }.onFailure { err = it.message }
                delay(200)
            }
        } finally { withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) { J1939.exit(e) } }
    }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 1000.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("대형 트럭·버스·건설기계용(SAE J1939)이에요. 포터·봉고·스타리아 같은 소형 상용차는 첫 화면의 차량 진단으로 하면 돼요.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("24V 차량 주의 — 어댑터가 고장 날 수 있어요", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                Text("대형 트럭·버스는 대부분 24V예요. 싼 ELM327(특히 미니형)은 12V 전용이라 꽂는 순간 타 버릴 수 있어요. 반드시 24V 지원이라고 적힌 어댑터를 쓰거나, 24V→12V OBD 변환 어댑터를 사이에 끼우세요.\n9핀(Deutsch) 단자 차는 9핀→16핀 변환 케이블도 필요해요. 어댑터가 J1939(ATSP A)를 지원해야 해요.",
                    color = MaterialTheme.colorScheme.onErrorContainer)
                conn.voltage?.let { v -> Text("지금 측정 전압: %.1fV".format(v) + if (v > 16) " — 24V 계통이에요" else "", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(agreed, { agreed = it })
                    Text("24V 지원 어댑터(또는 변환 어댑터)를 쓰고 있어요", color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = agreed && busy == null && !live, onClick = {
                busy = "듣는 중…"; err = null
                scope.launch { res = withContext(Dispatchers.IO) { runCatching { J1939.scan(AppGraph.elm ?: error("어댑터가 연결되지 않았어요"), 3.0) }.getOrElse { err = it.message; null } }; busy = null }
            }) { Text(busy ?: "고장코드·정보 스캔") }
            Row(verticalAlignment = Alignment.CenterVertically) { Text("실시간 값"); Switch(live, { live = it }, Modifier.padding(start = 8.dp), enabled = agreed && busy == null) }
        }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        val shown = if (live) values else res?.get("values").arr().map { it.obj() }
        if (shown.isNotEmpty()) Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(20.dp)) {
                Text(if (live) "실시간 값" else "스캔 시점 값", style = MaterialTheme.typography.titleMedium)
                shown.forEach { v -> KeyValueRow(v.str("name") ?: "", "${v["value"]} ${v.str("unit") ?: ""}") }
            }
        }

        res?.let { r ->
            r.str("voltageWarning")?.let { Text(it, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold) }
            r.str("note")?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("차량 정보", style = MaterialTheme.typography.titleMedium)
                    KeyValueRow("VIN", r.str("vin") ?: "응답 없음")
                    r["components"].arr().map { it.obj() }.forEach { c -> KeyValueRow(c.str("source") ?: "", c["id"].arr().joinToString(" · ")) }
                    Text("응답 장치: " + r["modules"].arr().joinToString { it.obj().str("name") ?: "" }, style = MaterialTheme.typography.bodySmall)
                }
            }
            listOf("activeFaults" to "현재 고장 (DM1)", "previousFaults" to "과거 고장 (DM2)").forEach { (k, title) ->
                val groups = r[k].arr().map { it.obj() }
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        val all = groups.flatMap { g -> g["dtcs"].arr().map { it.obj() } }
                        if (all.isEmpty()) Text("없음")
                        groups.forEach { g ->
                            val lamps = g["lamps"].obj()
                            if (lamps.values.any { it == true }) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (lamps["mil"] == true) SuggestionChip({}, { Text("배출 경고등") })
                                if (lamps["redStop"] == true) SuggestionChip({}, { Text("빨간 정지등") })
                                if (lamps["amberWarning"] == true) SuggestionChip({}, { Text("노란 경고등") })
                                if (lamps["protect"] == true) SuggestionChip({}, { Text("보호등") })
                            }
                            g["dtcs"].arr().map { it.obj() }.forEach { d ->
                                Text("SPN ${d["spn"]} · FMI ${d["fmi"]}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                                Text("${d.str("name")} — ${d.str("failure")}", style = MaterialTheme.typography.bodyLarge)
                                Text("${d.str("sourceName")} · 발생 ${d["count"]}회", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
            Text("지우면 현재 고장(DM1)이 사라져요. 원인이 남아 있으면 다시 떠요. 시동 끔(키 ON)·정차 상태에서 하세요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HoldButton("길게 눌러 고장코드 소거 (DM11)") {
                scope.launch { err = withContext(Dispatchers.IO) { runCatching { J1939.clear(AppGraph.elm ?: error("연결 안 됨")) }.getOrElse { "실패: ${it.message}" } } }
            }
        }
    }
}
