package dev.semanti.scan.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.semanti.scan.AppGraph
import dev.semanti.scan.ClaudeLauncher
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun NvhScreen(activity: MainActivity) {
    val inputs = remember { AppGraph.audio.inputs() }
    val mics = remember { AppGraph.audio.micInfo() }
    var seconds by remember { mutableStateOf(4) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("소리 분석 (NVH)", style = MaterialTheme.typography.headlineSmall)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(16.dp)) {
                SectionTitle("이 기기의 마이크 ${maxOf(inputs.size, mics.size)}개")
                inputs.forEach { Text("· ${it.label} (${it.channels}채널)", style = MaterialTheme.typography.bodyMedium) }
                mics.forEach { Text("· ${it.name} — ${it.location}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text(if (mics.size >= 2 || inputs.any { it.channels >= 2 }) "마이크가 2개 이상이라 소리 방향(좌/우)도 추정해요" else "마이크 1개: 주파수·차수 분석만 해요",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SingleChoiceSegmentedButtonRow(Modifier.width(260.dp)) {
                listOf(2, 4, 8).forEachIndexed { i, s -> SegmentedButton(selected = seconds == s, onClick = { seconds = s }, shape = SegmentedButtonDefaults.itemShape(i, 3)) { Text("${s}초") } }
            }
            Spacer(Modifier.width(16.dp))
            Button(enabled = !busy, onClick = {
                if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) activity.askMic()
                else {
                    busy = true; error = null
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { runCatching { AppGraph.audio.captureAndAnalyze(seconds.toDouble(), AppGraph.elm != null) } }
                        busy = false
                        r.onSuccess { result = it }.onFailure { error = it.message }
                    }
                }
            }) { Icon(Icons.Outlined.Mic, null); Spacer(Modifier.width(8.dp)); Text(if (busy) "듣는 중…" else "녹음하고 분석") }
        }
        Text("소리 나는 곳 가까이 기기를 두세요. 차가 연결돼 있으면 회전수·차속을 같이 읽어 엔진·바퀴 차수와 맞춰 봐요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        result?.let { r ->
            val peaks = r["peaks"].arr().map { it.obj() }
            Card {
                Column(Modifier.padding(16.dp)) {
                    KeyValueRow("소리 크기 (상대값)", "${r["levelDbfs"]} dBFS")
                    r["rpm"]?.let { KeyValueRow("회전수 · 차속", "$it rpm · ${r["speedKmh"] ?: "-"} km/h") }
                    SpectrumBars(peaks.map { (it["hz"] as Number).toDouble() to (it["db"] as Number).toDouble() }, Modifier.fillMaxWidth().height(120.dp).padding(vertical = 8.dp))
                    peaks.forEach { p ->
                        ListItem(headlineContent = { Text("${p["hz"]} Hz · ${p["band"]}") },
                            supportingContent = { Text((p["match"] as? String) ?: "차수와 안 맞음 (다른 부품일 수 있어요)") },
                            trailingContent = { Text("+${p["prominenceDb"]} dB") })
                    }
                    r["orderPeaks"].arr().map { it.obj() }.takeIf { it.isNotEmpty() }?.let { ops ->
                        SectionTitle("차수 (회전수에 맞춰 정렬)")
                        ops.forEach { p -> KeyValueRow("${p["order"]}차" + ((p["match"] as? String)?.let { " · $it" } ?: ""), "+${p["prominenceDb"]} dB") }
                    }
                    r["timing"]?.obj()?.takeIf { it.isNotEmpty() }?.let { t ->
                        SectionTitle("소리·데이터 시간 맞춤")
                        KeyValueRow("어댑터 왕복 시간", "${t["adapterRttMs"] ?: "-"} ms (흔들림 ${t["adapterRttJitterMs"] ?: "-"} ms)")
                        KeyValueRow("보정한 시간차", "${t["appliedLagMs"]} ms")
                        KeyValueRow("녹음 중 회전수", "${t["rpmMin"]} ~ ${t["rpmMax"]} rpm · ${t["rpmSamples"]}회 읽음")
                        Text(t["note"].toString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    r["direction"]?.obj()?.takeIf { it.isNotEmpty() }?.let { d ->
                        SectionTitle("방향")
                        KeyValueRow("더 가까운 쪽", d["closerTo"].toString())
                        KeyValueRow("각도 · 지연", "${d["angleDeg"]}° · ${d["delayMs"]} ms")
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { ClaudeLauncher.open(activity, "차에서 나는 소리를 분석했어. 원인 후보를 정리해 줘.\n" + Json.stringify(r)) }) { Text("Claude에게 결과 보내기") }
                }
            }
        }
    }
}
