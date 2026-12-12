package dev.semanti.scan.ui

import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun LiveScreen(activity: MainActivity) {
    var preset by remember { mutableStateOf(Pids.PRESETS.keys.first()) }
    val series = remember { mutableStateMapOf<String, List<Double>>() }
    var recording by remember { mutableStateOf(false) }
    val rows = remember { mutableStateListOf<String>() }
    var error by remember { mutableStateOf<String?>(null) }
    var rate by remember { mutableStateOf(0.0) }
    val defs = Pids.PRESETS.getValue(preset).mapNotNull { Pids.find(it) }

    LaunchedEffect(preset) {
        series.clear()
        while (isActive) {
            val e = AppGraph.elm
            if (e == null) { error = "어댑터가 연결되지 않았어요"; delay(1000); continue }
            val t0 = System.currentTimeMillis()
            val vals = withContext(Dispatchers.IO) { runCatching { ObdService(e).readPids(defs) }.getOrElse { error = it.message; emptyList() } }
            if (vals.isNotEmpty()) error = null
            vals.filter { it.ecu == "7E8" || vals.none { v -> v.ecu == "7E8" } }.forEach { v -> series[v.def.key] = ((series[v.def.key] ?: emptyList()) + v.value).takeLast(120) }
            if (recording) rows += (listOf(System.currentTimeMillis().toString()) + defs.map { d -> series[d.key]?.lastOrNull()?.let { "%.3f".format(it) } ?: "" }).joinToString(",")
            rate = 1000.0 / (System.currentTimeMillis() - t0).coerceAtLeast(1)
            delay(50)
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("실시간 데이터", style = MaterialTheme.typography.headlineSmall)
                Text("%.1f회/초 · %d개 항목".format(rate, defs.size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!recording) Button(onClick = { rows.clear(); rows += (listOf("time_ms") + defs.map { "${it.key}(${it.unit})" }).joinToString(","); recording = true }) {
                Icon(Icons.Outlined.FiberManualRecord, null); Spacer(Modifier.width(8.dp)); Text("녹화")
            } else Button(onClick = { recording = false }) { Icon(Icons.Outlined.Stop, null); Spacer(Modifier.width(8.dp)); Text("멈춤 · ${rows.size - 1}줄") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(enabled = !recording && rows.size > 1, onClick = {
                val dir = File(activity.cacheDir, "exports").apply { mkdirs() }
                val f = File(dir, "live_${System.currentTimeMillis()}.csv").apply { writeText(rows.joinToString("\n")) }
                val uri = FileProvider.getUriForFile(activity, activity.packageName + ".files", f)
                activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "CSV 보내기"))
            }) { Text("CSV 내보내기") }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pids.PRESETS.keys.forEach { p -> FilterChip(selected = p == preset, onClick = { preset = p }, label = { Text(p) }) }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        LazyVerticalGrid(GridCells.Adaptive(220.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(defs, key = { it.key }) { d ->
                val s = series[d.key].orEmpty()
                OutlinedCard {
                    Column(Modifier.padding(16.dp)) {
                        Text(d.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(s.lastOrNull()?.let { fmt(it) } ?: "–", style = MaterialTheme.typography.displaySmall)
                            Spacer(Modifier.width(6.dp)); Text(d.unit, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 6.dp))
                        }
                        Sparkline(s.takeLast(60), Modifier.fillMaxWidth().height(40.dp))
                        if (s.size > 1) Text("최근 ${fmt(s.takeLast(60).min())} – ${fmt(s.takeLast(60).max())}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private fun fmt(v: Double) = if (kotlin.math.abs(v) >= 100) "%.0f".format(v) else "%.1f".format(v)
