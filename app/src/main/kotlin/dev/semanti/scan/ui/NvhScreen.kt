package dev.semanti.scan.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.DiagRunner
import dev.semanti.scan.GuidedCapture
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.nvh.GuidePresets
import dev.semanti.scan.core.nvh.SoundCompare
import dev.semanti.scan.core.nvh.SoundProfile
import dev.semanti.scan.core.obd.SensorDiagnosis.Level
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val NTABS = listOf("상황별 녹음", "소리", "진동")

/** 소리 · 진동: 상황을 고르면 안내대로 녹음, 또는 소리·떨림만 따로 재기 */
@Composable
fun NvhScreen(activity: MainActivity, start: Int? = null) {
    var tab by androidx.compose.runtime.saveable.rememberSaveable(start) { mutableIntStateOf(start ?: 0) }
    Tabbed(NTABS, tab, { tab = it }) { when (it) { 0 -> GuidedTab(activity); 1 -> SoundTab(activity); else -> VibTab() } }
}

private fun micOk(a: MainActivity) = ContextCompat.checkSelfPermission(a, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

@Composable
private fun GuidedTab(activity: MainActivity) {
    val scope = rememberCoroutineScope()
    var pick by remember { mutableStateOf("start") }
    var busy by remember { mutableStateOf<String?>(null) }; var err by remember { mutableStateOf<String?>(null) }
    var res by remember { mutableStateOf<Map<String, Any?>?>(null) }
    val names = listOf("start" to "시동 걸 때", "idle" to "공회전", "rev" to "회전수 올릴 때", "drive" to "주행 중", "brake" to "제동할 때", "steering" to "핸들 돌릴 때")
    val req = remember(pick) { GuidePresets.build(pick) }
    ToolPage(keys = listOf(
        FKey("녹음 시작", Icons.Outlined.PlayArrow, enabled = busy == null, main = true) { if (!micOk(activity)) activity.askMic() else { busy = "안내를 따라 주세요"; err = null
            scope.launch { val r = withContext(Dispatchers.IO) { runCatching { GuidedCapture.run(req) } }; busy = null; r.onSuccess { if (it["cancelled"] == true) err = it["reason"]?.toString() else res = it }.onFailure { err = it.message } } } },
        FKey("AI 진단", Icons.Outlined.SmartToy) { DiagRunner.start(symptom = when (pick) { "start" -> "s_startshake"; "idle" -> "s_idleshake"; "brake" -> "s_brakeshake"; "steering" -> "s_bump"; "drive" -> "s_drivenoise"; else -> "s_enginenoise" }); Ui.openAi() },
    )) {
        TableHead { HeadCell("언제 나는 소리·떨림인가요", Modifier.weight(1f)); HeadCell("시간", Modifier.width(col(56))) }
        names.forEachIndexed { i, (k, n) -> TableRow(i, selected = pick == k, onClick = { pick = k; res = null }) { Text(n, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = if (pick == k) FontWeight.Medium else null); Text("${GuidePresets.build(k).seconds.toInt()}초", Modifier.width(col(56))) } }
        StatusLine(busy, err)
        if (res == null) { PaneTitle("이렇게 해요"); req.steps.forEachIndexed { i, s -> TableRow(i) { Text("${i + 1}", Modifier.width(28.dp), fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary); Text(s, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium) } } }
        res?.let { r ->
            r["startUp"].obj().takeIf { it.isNotEmpty() }?.let { s ->
                PaneTitle("시동 흐름"); var i = 0
                s["crankRpm"]?.let { KvRow(i++, "크랭킹 회전수", "$it rpm") }; s["crankTimeS"]?.let { KvRow(i++, "크랭킹 시간", "${it}초", if ((it as Number).toDouble() > 2) Level.WARN else Level.OK) }; s["peakRpm"]?.let { KvRow(i++, "시동 직후 최고", "$it rpm") }
                s["idleRpm"]?.let { KvRow(i++, "공회전", "$it rpm") }; s["idleSwingRpm"]?.let { KvRow(i++, "공회전 흔들림", "±$it rpm", if ((it as Number).toDouble() > 35) Level.WARN else Level.OK) }
                s["notes"].arr().forEach { Note(it.toString()) }; s["note"]?.let { Note(it.toString(), error = true) }
            }
            r["vibration"].obj().takeIf { it.isNotEmpty() }?.let { Peaks("떨림 ${it["rmsG"]}g", it, "prominenceDb") }
            r["sound"].obj().takeIf { it.isNotEmpty() && it["error"] == null }?.let { Peaks("소리", it, "prominenceDb") }
            r["note"]?.let { Note(it.toString()) }
        }
    }
}

/** 주파수 봉우리 표: 어느 부품 차수와 맞는지 */
@Composable
private fun Peaks(title: String, r: Map<String, Any?>, key: String) {
    TableHead { HeadCell("$title · 주파수", Modifier.weight(0.7f)); HeadCell("맞는 부품", Modifier.weight(1f)); HeadCell("세기", Modifier.width(col(64))) }
    val ps = r["peaks"].arr().map { it.obj() }
    if (r["muted"] == true) TableRow(0) { Text(dev.semanti.scan.core.nvh.NvhAnalyzer.MUTED, color = MaterialTheme.colorScheme.error) }
    else if (ps.isEmpty()) TableRow(0) { Text("두드러진 소리·떨림이 없어요") }
    ps.forEachIndexed { i, p -> TableRow(i, minHeight = 40.dp) { Text("${p["hz"]} Hz" + (p["band"]?.let { " · $it" } ?: ""), Modifier.weight(0.7f), fontWeight = FontWeight.Medium); Text((p["match"] as? String) ?: "차수와 안 맞음", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text("+${p[key]} dB", Modifier.width(col(64)), style = MaterialTheme.typography.bodyMedium) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SoundTab(activity: MainActivity) {
    val scope = rememberCoroutineScope(); val profiles by AppGraph.soundProfiles.collectAsStateWithLifecycle()
    var inputs by remember { mutableStateOf(AppGraph.audio.inputs()) }; var sel by remember { mutableStateOf(AppGraph.audio.selected) }; val mics = remember { AppGraph.audio.micInfo() }
    var sec by remember { mutableIntStateOf(4) }; var busy by remember { mutableStateOf<String?>(null) }; var err by remember { mutableStateOf<String?>(null) }
    var res by remember { mutableStateOf<Map<String, Any?>?>(null) }; var cmp by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var spot by remember { mutableStateOf<SoundProfile?>(null) }; var naming by remember { mutableStateOf(false) }
    ToolPage(keys = listOf(
        FKey(if (busy != null) "듣는 중" else "녹음", Icons.Outlined.Mic, enabled = busy == null, main = true) { if (!micOk(activity)) activity.askMic() else { busy = "듣는 중… 기기를 움직이지 마세요"; err = null; cmp = null
            scope.launch { val r = withContext(Dispatchers.IO) { runCatching { AppGraph.audio.captureAndAnalyze(sec.toDouble(), AppGraph.elm != null) } }; busy = null; r.onSuccess { res = it }.onFailure { err = it.message } } } },
        FKey("${sec}초", Icons.Outlined.Timer) { sec = when (sec) { 2 -> 4; 4 -> 8; else -> 2 } },
        FKey("기준 저장", Icons.Outlined.Save, enabled = res != null) { naming = true },
        FKey(if (spot == null) "A 지점 저장" else "B 와 비교", Icons.Outlined.CompareArrows, enabled = res != null) { if (spot == null) { spot = AppGraph.audio.lastProfile("A 지점"); if (spot != null) Ui.snack("A 지점을 저장했어요. 다른 곳에 대고 녹음한 뒤 'B 와 비교'를 누르세요") } else { cmp = AppGraph.audio.lastProfile("B 지점")?.let { SoundCompare.spots(spot!!, it) }; spot = null } },
    )) {
        Block { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PickChip(selected = sel == null, onClick = { sel = null; AppGraph.audio.selected = null }, label = { Text("이 기기 마이크") })
            inputs.filter { it.type != android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC }.forEach { i -> PickChip(selected = sel == i.id, onClick = { sel = i.id; AppGraph.audio.selected = i.id }, label = { Text(i.label) }) }
            TextButton(onClick = { inputs = AppGraph.audio.inputs() }) { Text("이어폰 찾기") }
        } }
        StatusLine(busy, err, if (spot != null) "A 지점을 저장했어요. 다른 곳에 대고 녹음한 뒤 'B 와 비교'를 누르세요" else null)
        cmp?.let { c -> PaneTitle("비교"); (c["verdict"] ?: c["closer"]?.let { "소리 나는 곳에 더 가까운 쪽: $it (${c["levelDeltaDb"]} dB 차이)" })?.let { Text(it.toString(), Modifier.padding(horizontal = sidePad, vertical = 8.dp), style = MaterialTheme.typography.titleMedium) }
            c["louderBands"].arr().map { it.obj() }.forEachIndexed { i, b -> KvRow(i, b["band"].toString(), "+${b["deltaDb"]} dB") }; c["warnings"].arr().forEach { Note(it.toString()) } }
        val r = res
        if (r == null) EmptyBody("소리 나는 곳 가까이 기기를 두고 녹음하세요", "차가 연결돼 있으면 회전수·차속을 같이 읽어 엔진·바퀴 차수와 맞춰 봐요. 블루투스 이어폰을 무선 마이크로 쓸 수도 있어요(뜨겁거나 도는 부품 근처엔 두지 마세요). 소리는 분석만 하고 저장하지 않아요")
        else {
            val ps = r["peaks"].arr().map { it.obj() }
            Panel(Modifier.fillMaxWidth().padding(horizontal = EDGE)) { SpectrumBars(ps.map { (it["hz"] as Number).toDouble() to (it["db"] as Number).toDouble() }, Modifier.fillMaxWidth().height(128.dp).padding(16.dp)) }
            Peaks("소리", r, "prominenceDb")
            r["orderPeaks"].arr().map { it.obj() }.takeIf { it.isNotEmpty() }?.let { ops -> TableHead { HeadCell("차수 (회전수에 맞춰 정렬)", Modifier.weight(1f)); HeadCell("세기", Modifier.weight(1f)) }; ops.forEachIndexed { i, p -> KvRow(i, "${p["order"]}차" + ((p["match"] as? String)?.let { " · $it" } ?: ""), "+${p["prominenceDb"]} dB") } }
            TableHead { HeadCell("측정 조건", Modifier.weight(1f)); HeadCell("", Modifier.weight(1f)) }; var i = 0
            KvRow(i++, "소리 크기(상대값)", "${r["levelDbfs"]} dBFS"); r["rpm"]?.let { KvRow(i++, "회전수 · 차속", "$it rpm · ${r["speedKmh"] ?: "-"} km/h") }
            r["direction"].obj().takeIf { it.isNotEmpty() }?.let { d -> KvRow(i++, "더 가까운 쪽", "${d["closerTo"]} · ${d["angleDeg"]}°") }
            r["timing"].obj().takeIf { it.isNotEmpty() }?.let { t -> KvRow(i++, "소리·데이터 시간차 보정", "${t["appliedLagMs"]} ms", note = "녹음 중 회전수 ${t["rpmMin"]}~${t["rpmMax"]} rpm") }
        }
        if (profiles.isNotEmpty()) { TableHead { HeadCell("저장한 기준과 비교", Modifier.weight(1f)); HeadCell("", Modifier.width(col(72))) }
            profiles.sortedByDescending { it.at }.forEachIndexed { k, b -> TableRow(k, onClick = if (res != null) ({ cmp = AppGraph.audio.lastProfile("지금")?.let { SoundCompare.compare(b, it) } }) else null) { Text(b.label + (b.rpm?.let { " · ${it.toInt()}rpm" } ?: ""), Modifier.weight(1f)); TextButton(onClick = { AppGraph.saveProfiles(profiles.filter { it.label != b.label }) }) { Text("지우기") } } } }
        Note("마이크 ${maxOf(inputs.size, mics.size)}개" + if (mics.size >= 2 || inputs.any { it.channels >= 2 }) " · 소리 방향(좌/우)도 추정해요" else " · 주파수와 차수만 봐요")
    }
    if (naming) { var n by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { naming = false }, properties = STAY, title = { Text("기준으로 저장") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text("정상일 때나 수리 뒤 소리를 저장해 두면 다음에 비교할 수 있어요."); OutlinedTextField(n, { n = it }, placeholder = { Text("정상 공회전") }, singleLine = true) } },
            confirmButton = { Button(enabled = n.isNotBlank(), onClick = { AppGraph.audio.lastProfile(n)?.let { p -> AppGraph.saveProfiles(profiles.filter { it.label != p.label } + p) }; naming = false }) { Text("저장") } }, dismissButton = { TextButton(onClick = { naming = false }) { Text("취소") } }) }
}

@Composable
private fun VibTab() {
    val info = remember { AppGraph.vibration.info() }; val scope = rememberCoroutineScope()
    var sec by remember { mutableIntStateOf(8) }; var busy by remember { mutableStateOf<String?>(null) }; var err by remember { mutableStateOf<String?>(null) }
    var res by remember { mutableStateOf<Map<String, Any?>?>(null) }
    ToolPage(keys = listOf(
        FKey("진동 재기", Icons.Outlined.Vibration, enabled = busy == null && info["available"] == true) { busy = "재는 중… 기기를 움직이지 마세요"; err = null
            scope.launch { val r = withContext(Dispatchers.IO) { runCatching { AppGraph.vibration.capture(sec.toDouble()) } }; busy = null; r.onSuccess { res = it }.onFailure { err = it.message } } },
        FKey("${sec}초", Icons.Outlined.Timer) { sec = when (sec) { 4 -> 8; 8 -> 15; else -> 4 } },
    )) {
        StatusLine(busy, err ?: if (info["available"] != true) info["note"]?.toString() else null)
        val r = res
        if (r == null) EmptyBody("떨림이 느껴지는 곳에 기기를 평평하게 두고 재세요", "시트 위 · 센터 콘솔이 좋아요. 손에 들면 손 떨림이 섞여요. ${info["note"] ?: ""}")
        else { Peaks("떨림", r, "prominenceDb"); TableHead { HeadCell("측정 조건", Modifier.weight(1f)); HeadCell("", Modifier.weight(1f)) }
            KvRow(0, "진동 세기", "${r["rmsG"]} g"); KvRow(1, "센서 속도", "초당 ${r["sensorRateHz"]}번 · ${r["maxHz"]}Hz 까지"); r["rpm"]?.let { KvRow(2, "회전수 · 차속", "$it rpm · ${r["speedKmh"] ?: "-"} km/h") } }
    }
}
