package dev.semanti.scan.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import dev.semanti.scan.FieldLog
import dev.semanti.scan.core.elm.hexToBytes
import dev.semanti.scan.core.elm.toHex
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.obd.CustomPid
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.uds.DidGuess
import dev.semanti.scan.core.uds.DidScan
import dev.semanti.scan.core.uds.UdsService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 항목 찾기: 공개된 확장 센서 정의가 없는 차에서, 제어기가 답하는 읽기 항목을 찾아 보여 줘요.
 * 읽기 요청(22·21)만 보내요. 뜻은 표준 센서 값과 비교해 추정만 하고, 맞는지는 사용자가 확인해요.
 */
@Composable
fun DidFinderScreen() {
    val scope = rememberCoroutineScope()
    val vehicle by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    val conn by AppGraph.conn.collectAsStateWithLifecycle()
    var tx by remember { mutableStateOf("7E0") }
    var mode by remember { mutableStateOf(DidScan.Mode.QUICK) }
    var hits by remember { mutableStateOf<List<DidScan.Hit>>(emptyList()) }
    var guesses by remember { mutableStateOf<Map<String, List<DidGuess.Guess>>>(emptyMap()) }
    var busy by remember { mutableStateOf<String?>(null) }
    var frac by remember { mutableStateOf(0f) }
    var msg by remember { mutableStateOf<String?>(null) }
    val stop = remember { AtomicBoolean(false) }
    val txOk = Regex("[0-9A-F]{3}|[0-9A-F]{8}").matches(tx)

    // 이 차·이 제어기에서 전에 찾아 둔 결과
    LaunchedEffect(tx, vehicle?.id) {
        guesses = emptyMap()
        hits = if (!txOk) emptyList() else withContext(Dispatchers.IO) {
            runCatching { Json.parse(AppGraph.didFile(tx).readText()).obj()["hits"].arr().map { h -> DidScan.Hit(h.obj().str("request")!!, h.obj().str("data")!!.hexToBytes()) } }.getOrElse { emptyList() }
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("공개된 정의가 없는 차에서 제어기가 답하는 항목을 직접 찾아요. 읽기 요청만 보내고 아무것도 쓰지 않아요. " +
            "세워 둔 차에서 시동 키 ON(뜻 추정은 공회전)으로 해 주세요. 찾은 값의 뜻은 추정이라 맞는지 직접 확인해야 해요.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(tx, { tx = it.uppercase().trim().take(8) }, label = { Text("제어기 주소") }, singleLine = true, isError = !txOk, modifier = Modifier.widthIn(max = 150.dp))
            val known = (vehicle?.ecus.orEmpty().ifEmpty { listOf("7E0", "7E1", "7D1", "7A0") }).take(12)
            known.forEach { a -> FilterChip(selected = tx == a, onClick = { tx = a }, label = { Text(a) }) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            DidScan.Mode.values().forEach { m ->
                val n = remember(m, conn.brand) { DidScan.plan(conn.brand, m).size }
                FilterChip(selected = mode == m, enabled = busy == null, onClick = { mode = m }, label = { Text("${m.label} · 약 ${maxOf(1, n / 600)}분") })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (busy == null) {
                Button(enabled = txOk, onClick = {
                    stop.set(false); busy = "준비 중…"; frac = 0f; msg = null
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { runCatching {
                            val e = AppGraph.elm ?: error("어댑터가 연결되지 않았어요. 홈에서 먼저 연결해 주세요.")
                            DidScan.run(UdsService(e), tx, DidScan.plan(conn.brand, mode), { d, t, h -> frac = d.toFloat() / t; busy = "찾는 중 $d/$t · 찾은 항목 ${h}개" }, { stop.get() })
                        } }
                        busy = null
                        r.onSuccess { oc ->
                            if (oc.hits.isNotEmpty()) {
                                hits = (oc.hits + hits).distinctBy { it.request }.sortedBy { it.request }
                                withContext(Dispatchers.IO) { runCatching { AppGraph.didFile(tx).writeText(Json.stringify(mapOf("tx" to tx, "at" to System.currentTimeMillis(), "hits" to hits.map { it.toMap() }))) } }
                            }
                            msg = (oc.note?.let { "$it " } ?: "") + "요청 ${oc.sent}개 중 ${oc.hits.size}개가 답했어요."
                            FieldLog.event("항목 찾기", "$tx ${mode.label}: ${oc.sent}개 요청, ${oc.hits.size}개 응답" + (oc.note?.let { " · $it" } ?: ""))
                        }.onFailure { msg = "실패: ${it.message}" }
                    }
                }) { Text("찾기 시작") }
                OutlinedButton(enabled = hits.isNotEmpty(), onClick = {
                    stop.set(false); busy = "뜻 추정 준비 중…"; frac = 0f; msg = null
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { runCatching {
                            val e = AppGraph.elm ?: error("어댑터가 연결되지 않았어요.")
                            val uds = UdsService(e); val obd = ObdService(e)
                            val defs = listOf("coolant", "iat", "rpm", "speed", "map", "throttle", "ecu_voltage").mapNotNull { Pids.find(it) }
                            val targets = hits.take(120)
                            val samples = mutableListOf<DidGuess.Sample>()
                            repeat(5) { n ->
                                if (stop.get()) return@repeat
                                busy = "뜻 추정 ${n + 1}/5 · 가속 페달을 살짝 밟았다 놓아 주세요"; frac = n / 5f
                                val refs = obd.readPids(defs).associate { (if (it.def.key == "ecu_voltage") "voltage" else it.def.key) to it.value }.toMutableMap()
                                if ("voltage" !in refs) e.batteryVoltage()?.let { refs["voltage"] = it }
                                val bodies = targets.mapNotNull { h -> runCatching { uds.request(tx, h.request).data }.getOrNull()?.let { d -> h.request to DidScan.Hit(h.request, d).body } }.toMap()
                                samples += DidGuess.Sample(refs, bodies)
                                Thread.sleep(1500)
                            }
                            DidGuess.guess(samples)
                        } }
                        busy = null
                        r.onSuccess { g -> guesses = g.groupBy { it.request }
                            msg = if (g.isEmpty()) "표준 센서 값과 맞아떨어지는 자리를 못 찾았어요. 시동이 걸려 있는지 확인해 주세요."
                                  else "추정 ${g.size}건(강함 ${g.count { it.strong }}건). '약함'은 값이 안 변해 우연일 수 있어요." }
                            .onFailure { msg = "실패: ${it.message}" }
                    }
                }) { Text("뜻 추정 (공회전, 약 30초)") }
            } else {
                Text(busy ?: "", Modifier.weight(1f)); TextButton(onClick = { stop.set(true) }) { Text("멈추기") }
            }
        }
        if (busy != null) LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
        msg?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        if (hits.isEmpty() && busy == null) Text("아직 찾은 항목이 없어요. 엔진은 보통 7E0, 변속기는 7E1 이에요. 고장코드 검색을 한 번 하면 이 차에 있는 제어기 주소가 위에 나와요.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val pids by AppGraph.customPids.collectAsStateWithLifecycle()
        LazyColumn(Modifier.weight(1f)) {
            items(hits, key = { it.request }) { h ->
                val gs = guesses[h.request].orEmpty()
                ListItem(
                    headlineContent = { Text("${h.request.take(2)} ${h.request.drop(2)} · ${h.body.size}바이트" + if (gs.isNotEmpty()) " · " + gs.joinToString { it.label } else "") },
                    supportingContent = {
                        Column {
                            Text(h.body.toHex(" ").take(240), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                            gs.forEach { g -> Text("${('A' + g.byteIndex)}번째 바이트부터 · 식 ${g.formula} ${g.unit}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                        }
                    },
                    trailingContent = {
                        val saved = pids.any { it.header == tx && it.request == h.request }
                        TextButton(enabled = !saved, onClick = {
                            val g = gs.firstOrNull()
                            val p = CustomPid("f${System.currentTimeMillis()}", (g?.let { it.refName + " (추정)" } ?: "찾은 항목") + " $tx ${h.request}", g?.unit ?: "", tx, h.request, g?.formula ?: "A")
                            AppGraph.saveCustomPids(pids + p)
                            msg = "'내가 만든 PID'에 넣었어요. 이름과 계산식은 거기서 고칠 수 있어요."
                        }) { Text(if (saved) "넣음" else "내 PID로") }
                    },
                )
            }
        }
    }
}
