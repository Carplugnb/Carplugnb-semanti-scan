package dev.semanti.scan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * 강제구동·부가기능 화면 위에 붙는 작은 센서데이터 창(지스캔 강제구동 화면의 아래쪽 센서데이터 칸).
 * 켜 둔 동안만 읽어요. 어댑터는 한 번에 한 명령만 보내니까 시험 명령과 번갈아 나가요.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveMini(title: String = "센서데이터 같이 보기") {
    var on by remember { mutableStateOf(false) }
    var preset by remember { mutableStateOf("공회전 점검") }
    val values = remember { mutableStateMapOf<String, Pair<Double, Pair<Double, Double>>>() } // 값, (최소, 최대)
    LaunchedEffect(on, preset) {
        values.clear()
        if (!on) return@LaunchedEffect
        val defs = Pids.preset(preset, dev.semanti.scan.core.obd.EngineKind.current).mapNotNull { Pids.find(it) }
        while (isActive) {
            val e = AppGraph.elm
            if (e != null) withContext(Dispatchers.IO) { runCatching { ObdService(e).readPids(defs) }.getOrNull() }
                ?.filter { it.ecu == "7E8" || defs.size < 2 }?.forEach { v ->
                    val old = values[v.def.key]
                    values[v.def.key] = v.value to ((old?.second?.first ?: v.value).coerceAtMost(v.value) to (old?.second?.second ?: v.value).coerceAtLeast(v.value))
                }
            delay(if (e == null) 1000 else 150)
        }
    }
    OutlinedCard {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Switch(on, { on = it })
            }
            if (on) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pids.PRESETS.keys.forEach { p -> FilterChip(selected = p == preset, onClick = { preset = p }, label = { Text(p) }) }
                }
                if (AppGraph.elm == null) Text("어댑터가 연결되지 않았어요", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pids.preset(preset, dev.semanti.scan.core.obd.EngineKind.current).mapNotNull { Pids.find(it) }.forEach { d ->
                        val v = values[d.key]
                        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.small, modifier = Modifier.widthIn(min = 150.dp)) {
                            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                Text(d.name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                Text((v?.first?.let { fmt1(it) } ?: "–") + " ${d.unit}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                v?.second?.let { (mn, mx) -> Text("${fmt1(mn)} ~ ${fmt1(mx)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun fmt1(v: Double) = if (kotlin.math.abs(v) >= 100) "%.0f".format(v) else "%.1f".format(v)
