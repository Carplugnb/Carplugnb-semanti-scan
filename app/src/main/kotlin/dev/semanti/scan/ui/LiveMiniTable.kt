package dev.semanti.scan.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** 강제구동·부가기능 화면 위 칸의 센서데이터 표. 어댑터는 한 번에 한 명령만 보내니까 시험 명령과 번갈아 나가요 */
@Composable
fun LiveMiniTable(modifier: Modifier) {
    var preset by remember { mutableStateOf("공회전 점검") }
    var menu by remember { mutableStateOf(false) }
    val vals = remember { mutableStateMapOf<String, Triple<Double, Double, Double>>() }   // 값, 최소, 최대
    var live by remember { mutableStateOf(AppGraph.elm?.liveDefs) }
    LaunchedEffect(AppGraph.elm) { AppGraph.elm?.let { e -> live = withContext(Dispatchers.IO) { runCatching { ObdService(e).liveDefs() }.getOrNull()?.ifEmpty { null } } } }
    val defs = remember(preset, live) { val l = live; Pids.preset(preset, EngineKind.current, l?.map { it.pid }?.toSet()).filter { k -> l == null || l.any { it.key == k } }.mapNotNull { Pids.find(it) } }
    LaunchedEffect(preset) {
        vals.clear()
        while (isActive) {
            val e = AppGraph.elm
            if (e != null) withContext(Dispatchers.IO) { runCatching { ObdService(e).readPids(defs) }.getOrNull() }
                ?.filter { it.ecu == "7E8" || defs.size < 2 }?.forEach { v -> val o = vals[v.def.key]; vals[v.def.key] = Triple(v.value, minOf(o?.second ?: v.value, v.value), maxOf(o?.third ?: v.value, v.value)) }
            delay(if (e == null) 1000 else 150)
        }
    }
    fun f(v: Double?) = if (v == null) "–" else if (kotlin.math.abs(v) >= 100) "%.0f".format(v) else "%.1f".format(v)
    Column(modifier) {
        PaneTitle("센서데이터 (${defs.size})") {
            Box {
                TextButton(onClick = { menu = true }) { Text("$preset ▾") }
                DropdownMenu(menu, { menu = false }) { Pids.presetNames(EngineKind.current).forEach { p -> DropdownMenuItem(text = { Text(p) }, onClick = { preset = p; menu = false }) } }
            }
        }
        TableHead { HeadCell("센서명", Modifier.weight(1f)); HeadCell("센서값", Modifier.width(76.dp), TextAlign.End); HeadCell("단위", Modifier.width(56.dp).padding(start = 8.dp)); HeadCell("최소", Modifier.width(60.dp), TextAlign.End); HeadCell("최대", Modifier.width(60.dp), TextAlign.End) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(defs.size) { i ->
                val d = defs[i]; val v = vals[d.key]
                TableRow(i, minHeight = 38.dp) {
                    Text(d.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    Text(v?.let { d.label(it.first) } ?: f(v?.first), Modifier.width(76.dp), fontWeight = FontWeight.Bold, textAlign = TextAlign.End, maxLines = 1)
                    Text(d.unit, Modifier.width(56.dp).padding(start = 8.dp), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    Text(f(v?.second), Modifier.width(60.dp), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End, maxLines = 1)
                    Text(f(v?.third), Modifier.width(60.dp), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End, maxLines = 1)
                }
            }
        }
    }
}
