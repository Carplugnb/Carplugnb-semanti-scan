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
import androidx.compose.material3.HorizontalDivider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.fillMaxSize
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
    var kind by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(Modifier.padding(start = 24.dp, top = 12.dp).width(280.dp)) {
            listOf("소리", "진동").forEachIndexed { i, l -> SegmentedButton(selected = kind == i, onClick = { kind = i }, shape = SegmentedButtonDefaults.itemShape(i, 2), icon = {}) { Text(l, maxLines = 1) } }
        }
        if (kind == 0) SoundPane(activity) else VibrationPane()
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SoundPane(activity: MainActivity) {
    var inputs by remember { mutableStateOf(AppGraph.audio.inputs()) }
    var sel by remember { mutableStateOf(AppGraph.audio.selected) }
    val profiles by AppGraph.soundProfiles.collectAsStateWithLifecycle()
    var compare by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var spotA by remember { mutableStateOf<dev.semanti.scan.core.nvh.SoundProfile?>(null) }
    var saveName by remember { mutableStateOf("") }
    val mics = remember { AppGraph.audio.micInfo() }
    var seconds by remember { mutableStateOf(4) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(16.dp)) {
                SectionTitle("어떤 마이크로 들을까요")
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.FilterChip(selected = sel == null, onClick = { sel = null; AppGraph.audio.selected = null }, label = { Text("이 기기 마이크") })
                    inputs.filter { it.type != android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC }.forEach { i ->
                        androidx.compose.material3.FilterChip(selected = sel == i.id, onClick = { sel = i.id; AppGraph.audio.selected = i.id }, label = { Text(i.label) })
                    }
                    androidx.compose.material3.TextButton(onClick = { inputs = AppGraph.audio.inputs() }) { Text("이어폰 다시 찾기") }
                }
                Text("에어팟·갤럭시 버즈 같은 블루투스 이어폰을 연결하면 무선 마이크로 쓸 수 있어요. 이어폰 한쪽을 소리 나는 곳 가까이(휠하우스·범퍼 안쪽 등) 두고 녹음하세요. " +
                    "통화용 마이크라 8kHz 까지만 듣고, 블루투스 지연은 회전수 변화로 맞춰요. 뜨겁거나 돌아가는 부품 근처엔 두지 마세요.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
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
                    OutlinedButton(onClick = { ClaudeLauncher.open(activity, "차에서 나는 소리를 분석했어. 원인 후보를 정리해 줘.\n" + Json.stringify(r + (compare?.let { mapOf("baselineCompare" to it) } ?: emptyMap()))) }) { Text("Claude에게 결과 보내기") }
                }
            }
            // ── 보정 없이 비교하기
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle("비교하기 (마이크 보정 필요 없음)")
                    Text("같은 마이크로 잰 두 소리를 비교해요. 음량·거리 차이는 지우고 소리 모양만 봐서 마이크 보정이 필요 없어요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.OutlinedTextField(saveName, { saveName = it }, label = { Text("기준 이름 (예: 정상 공회전)") }, singleLine = true, modifier = Modifier.weight(1f))
                        Button(onClick = {
                            AppGraph.audio.lastProfile(saveName.ifBlank { "기준 " + java.text.SimpleDateFormat("M/d HH:mm", java.util.Locale.KOREA).format(java.util.Date()) })?.let { p ->
                                AppGraph.saveProfiles(profiles.filter { it.label != p.label } + p); saveName = "" }
                        }) { Text("이 소리를 기준으로 저장") }
                    }
                    if (profiles.isNotEmpty()) {
                        Text("저장된 기준과 비교", style = MaterialTheme.typography.labelLarge)
                        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            profiles.sortedByDescending { it.at }.forEach { b ->
                                androidx.compose.material3.AssistChip(onClick = { compare = AppGraph.audio.lastProfile("지금")?.let { dev.semanti.scan.core.nvh.SoundCompare.compare(b, it) } },
                                    label = { Text(b.label + (b.rpm?.let { " · ${it.toInt()}rpm" } ?: "")) })
                            }
                        }
                    }
                    Text("지점 비교: 같은 마이크를 A 에 대고 녹음 → 'A 로 저장' → B 에 대고 녹음 → 'B 와 비교'", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { spotA = AppGraph.audio.lastProfile("A 지점") }) { Text(if (spotA == null) "A 로 저장" else "A 다시 저장") }
                        OutlinedButton(enabled = spotA != null, onClick = { compare = AppGraph.audio.lastProfile("B 지점")?.let { dev.semanti.scan.core.nvh.SoundCompare.spots(spotA!!, it) } }) { Text("B 와 비교") }
                    }
                    compare?.let { c ->
                        HorizontalDivider()
                        (c["verdict"] ?: c["closer"]?.let { "소리 나는 곳에 더 가까운 쪽: $it (${c["levelDeltaDb"]} dB 차이)" })?.let { Text(it.toString(), style = MaterialTheme.typography.titleMedium) }
                        c["louderBands"].arr().map { it.obj() }.forEach { b -> KeyValueRow(b["band"].toString(), "+${b["deltaDb"]} dB") }
                        c["warnings"].arr().forEach { w -> Text("· $w", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
                        c["note"]?.let { Text(it.toString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        }
    }
}

@Composable
private fun VibrationPane() {
    val info = remember { AppGraph.vibration.info() }
    var seconds by remember { mutableStateOf(8) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionTitle("이 기기의 진동 센서")
                Text(if (info["available"] == true) "가속도 센서 사용 가능 · ${info["name"]}" else "진동 분석을 쓸 수 없어요", style = MaterialTheme.typography.bodyLarge)
                Text(info["note"].toString(), style = MaterialTheme.typography.bodyMedium)
                Text(if (info["gyroscope"] == true) "자이로도 있지만 진동 분석엔 가속도 센서만 써요" else "자이로가 없어도 괜찮아요 — 가속도 센서만 써요",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text("떨림이 느껴지는 곳(시트 위·핸들·센터콘솔)에 기기를 평평하게 단단히 두고 재세요. 손에 들면 손 떨림이 섞여요. 차가 연결돼 있으면 회전수·차속과 맞춰 어느 부품 떨림인지 알려 줘요.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            SingleChoiceSegmentedButtonRow(Modifier.width(260.dp)) {
                listOf(4, 8, 15).forEachIndexed { i, s -> SegmentedButton(selected = seconds == s, onClick = { seconds = s }, shape = SegmentedButtonDefaults.itemShape(i, 3)) { Text("${s}초") } }
            }
            Spacer(Modifier.width(16.dp))
            Button(enabled = !busy && info["available"] == true, onClick = {
                busy = true; error = null
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runCatching { AppGraph.vibration.capture(seconds.toDouble()) } }
                    busy = false; r.onSuccess { result = it }.onFailure { error = it.message }
                }
            }) { Text(if (busy) "재는 중… 기기를 움직이지 마세요" else "진동 재기") }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        result?.let { r ->
            Card {
                Column(Modifier.padding(16.dp)) {
                    KeyValueRow("진동 세기", "${r["rmsG"]} g")
                    KeyValueRow("센서 속도", "초당 ${r["sensorRateHz"]}번 · ${r["maxHz"]}Hz 까지")
                    r["rpm"]?.let { KeyValueRow("회전수 · 차속", "$it rpm · ${r["speedKmh"] ?: "-"} km/h") }
                    r["peaks"].arr().map { it.obj() }.forEach { p ->
                        ListItem(headlineContent = { Text("${p["hz"]} Hz") }, supportingContent = { Text((p["match"] as? String) ?: "차수와 안 맞음") }, trailingContent = { Text("+${p["prominenceDb"]} dB") })
                    }
                    Text(r["note"].toString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
