package dev.semanti.scan.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.DiagRunner
import dev.semanti.scan.GuidedCapture
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.nvh.GuidePresets
import dev.semanti.scan.core.nvh.SoundCompare
import dev.semanti.scan.core.nvh.SoundProfile
import dev.semanti.scan.core.nvh.SoundVerdict
import dev.semanti.scan.core.diag.Kb
import dev.semanti.scan.core.obd.SensorDiagnosis.Level
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val NTABS = listOf("상황별 녹음", "소리", "진동")

/** 소리 · 진동: 상황을 고르면 안내대로 녹음해서 무슨 소리에 가까운지 판정, 또는 소리·떨림만 따로 재기 */
@Composable
fun NvhScreen(activity: MainActivity, start: Int? = null) {
    var tab by androidx.compose.runtime.saveable.rememberSaveable(start) { mutableIntStateOf(start ?: 0) }
    Tabbed(NTABS, tab, { tab = it }) { when (it) { 0 -> GuidedTab(activity); 1 -> SoundTab(activity); else -> VibTab() } }
}


/** 이 소리를 근거로 이어서 진단해요. 고장 소리를 못 찾았으면 고른 상황의 증상으로 */
private fun diagnose(sound: Map<String, Any?>?, situation: String, other: String) {
    val f = sound?.get("verdict").obj()["findings"].arr().map { it.obj() }.firstOrNull { it["fine"] != true }
    DiagRunner.start(symptom = f?.let { SoundVerdict.symptomOf(it["id"].toString(), situation) } ?: other, note = f?.let { "${Kb.SOUND}: ${it["title"]}. ${it["why"]}" } ?: ""); Ui.openAi()
}

/** 무슨 소리에 가까운지: 판정 · 한 사이클 그림 · 의심할 곳 · 가려내는 방법 */
@Composable
private fun Heard(sound: Map<String, Any?>) {
    val v = sound["verdict"].obj(); if (v.isEmpty()) return
    val fs = v["findings"].arr().map { it.obj() }; val wave = v["rhythm"].obj()["wave"].arr().mapNotNull { (it as? Number)?.toFloat() }
    fs.forEachIndexed { k, f -> val fine = f["fine"] == true; val strong = f["strength"] == "뚜렷함"
        Panel(Modifier.fillMaxWidth().padding(start = EDGE, end = EDGE, top = if (k == 0) 0.dp else 16.dp, bottom = 8.dp)) { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!fine) Tag(if (strong) "뚜렷해요" else "그럴 수도 있어요", if (strong) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer, if (strong) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer)
            Text(f["title"].toString(), style = MaterialTheme.typography.titleLarge)
            Text(f["why"].toString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (wave.size > 8 && f["id"] in setOf("tick", "knock", "rough", "even")) Cycle(wave, if (fine) 0 else if (f["id"] == "knock") 2 else 1)
        } }
        val causes = f["causes"].arr().mapNotNull { Kb.default.causes[it.toString()] }
        if (causes.isNotEmpty()) { TableHead { HeadCell("의심되는 곳", Modifier.weight(0.8f)); HeadCell("보는 방법", Modifier.weight(1.2f)) }
            causes.forEachIndexed { i, c -> TableRow(i) { Text(c.name, Modifier.weight(0.8f).padding(end = 12.dp), fontWeight = FontWeight.Medium); Text(c.how, Modifier.weight(1.2f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium) } } }
        f["check"].arr().takeIf { it.isNotEmpty() }?.let { cs -> TableHead { HeadCell(if (fine) "참고" else "이렇게 가려내요", Modifier.weight(1f)) }
            cs.forEachIndexed { i, c -> TableRow(i) { if (!fine) Text("${i + 1}", Modifier.width(28.dp), fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary); Text(c.toString(), Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium) } } }
    }
    v["notes"].arr().forEach { Note(it.toString()) }
    if (fs.any { it["fine"] != true }) Note("소리만 듣고 부품을 바꾸지 마세요. 위의 방법으로 하나씩 가려낸 뒤에 바꿔요")
}

/** 크랭크가 두 바퀴 도는 동안 소리가 커지는 자리. 하나만 솟으면 밸브 쪽이나 한 기통, 마주 보고 둘이면 크랭크 쪽이에요. [marks] 개의 자리만 색을 넣고, 고른 폭발 소리는 그대로 둬요 */
@Composable
private fun Cycle(wave: List<Float>, marks: Int) {
    val bar = MaterialTheme.colorScheme.outline; val hot = MaterialTheme.colorScheme.error; val line = MaterialTheme.colorScheme.outlineVariant
    val lo = wave.min(); val hi = maxOf(wave.max(), lo + 0.4f)
    Canvas(Modifier.fillMaxWidth().height(96.dp).semantics { contentDescription = "크랭크 두 바퀴 동안의 소리 세기 그림" }) {
        val w = size.width / wave.size; val mid = (wave.max() - lo) * 0.5f + lo; val top = wave.indexOf(wave.max())
        fun hit(i: Int) = (0 until marks).any { m -> val d = kotlin.math.abs(i - (top + m * wave.size / 2) % wave.size); minOf(d, wave.size - d) <= wave.size / 16 }
        wave.forEachIndexed { i, a -> val h = (a - lo) / (hi - lo) * (size.height - 4.dp.toPx()) + 2.dp.toPx(); drawRect(if (a > mid && hit(i)) hot else bar, Offset(i * w + w * 0.15f, size.height - h), Size(w * 0.7f, h)) }
        drawLine(line, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 1.dp.toPx())
    }
    Row(Modifier.fillMaxWidth()) { listOf("크랭크 첫 바퀴", "둘째 바퀴").forEach { Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GuidedTab(activity: MainActivity) {
    val scope = rememberCoroutineScope()
    var pick by remember { mutableStateOf("start") }
    var busy by remember { mutableStateOf<String?>(null) }; var err by remember { mutableStateOf<String?>(null) }
    val past by GuidedCapture.past.collectAsStateWithLifecycle(); val res = past[pick]
    val names = listOf("start" to "시동 걸 때", "idle" to "공회전", "rev" to "회전수 올릴 때", "drive" to "주행 중", "brake" to "제동할 때", "steering" to "핸들 돌릴 때")
    val req = remember(pick) { GuidePresets.build(pick) }
    ToolPage(keys = listOf(
        FKey("녹음 시작", Icons.Outlined.PlayArrow, enabled = busy == null, main = true) { activity.withMic { busy = "안내를 따라 주세요"; err = null; GuidedCapture.past.value -= pick
            scope.launch { val r = withContext(Dispatchers.IO) { runCatching { GuidedCapture.run(req) } }; busy = null; r.onSuccess { if (it["cancelled"] == true) err = it["reason"]?.toString() }.onFailure { err = it.message } } } },
        FKey("AI 진단", Icons.Outlined.SmartToy) { diagnose(res?.get("sound").obj(), pick, when (pick) { "start" -> "s_startshake"; "idle" -> "s_idleshake"; "brake" -> "s_brakeshake"; "steering" -> "s_bump"; "drive" -> "s_drivenoise"; else -> "s_enginenoise" }) },
    )) {
        PaneTitle("언제 나는 소리·떨림인가요")
        Block { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { names.forEach { (k, n) -> PickChip(selected = pick == k, enabled = busy == null, onClick = { pick = k; err = null }, label = { Text(n) }) } } }
        StatusLine(busy, err)
        if (res == null) { PaneTitle("이렇게 해요"); req.steps.forEachIndexed { i, s -> TableRow(i) { Text("${i + 1}", Modifier.width(28.dp), fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary); Text(s, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium) } } }
        res?.let { r ->
            Heard(r["sound"].obj()); r["sound"].obj()["error"]?.let { Note(it.toString(), error = true) }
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
    TableHead { HeadCell("$title · 주파수", Modifier.weight(0.7f)); HeadCell("엔진·바퀴의 몇 차", Modifier.weight(1f)); HeadCell("세기", Modifier.width(col(64))) }
    val ps = r["peaks"].arr().map { it.obj() }
    if (r["muted"] == true) TableRow(0) { Text(dev.semanti.scan.core.nvh.NvhAnalyzer.MUTED, color = MaterialTheme.colorScheme.error) }
    else if (ps.isEmpty()) TableRow(0) { Text("두드러진 소리·떨림이 없어요") }
    ps.forEachIndexed { i, p -> TableRow(i, minHeight = 40.dp) { Text("${p["hz"]} Hz" + (p["band"]?.let { " · $it" } ?: ""), Modifier.weight(0.7f), fontWeight = FontWeight.Medium); Text((p["match"] as? String) ?: "차수와 안 맞음", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text("+${p[key]} dB", Modifier.width(col(64)), style = MaterialTheme.typography.bodyMedium) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SoundTab(activity: MainActivity) {
    val scope = rememberCoroutineScope(); val profiles by AppGraph.soundProfiles.collectAsStateWithLifecycle()
    var inputs by remember { mutableStateOf(AppGraph.audio.inputs()) }; var sel by remember { mutableStateOf(AppGraph.audio.selected) }; val car = AppGraph.settings.currentVehicle
    var sec by remember { mutableIntStateOf(8) }; var busy by remember { mutableStateOf<String?>(null) }; var err by remember { mutableStateOf<String?>(null) }
    val res by AppGraph.audio.last.collectAsStateWithLifecycle(); var cmp by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var spot by remember { mutableStateOf<SoundProfile?>(null) }; var naming by remember { mutableStateOf(false) }
    ToolPage(keys = listOf(
        FKey(if (busy != null) "듣는 중" else "녹음", Icons.Outlined.Mic, enabled = busy == null, main = true) { activity.withMic { busy = "듣는 중… 기기를 움직이지 마세요"; err = null; cmp = null
            scope.launch { val r = withContext(Dispatchers.IO) { runCatching { AppGraph.audio.captureAndAnalyze(sec.toDouble(), AppGraph.elm != null) } }; busy = null; r.onFailure { err = it.message } } } },
        FKey("${sec}초", Icons.Outlined.Timer) { sec = when (sec) { 5 -> 8; 8 -> 12; else -> 5 } },
        FKey("AI 진단", Icons.Outlined.SmartToy, enabled = res != null) { diagnose(res, "idle", "s_enginenoise") },
        FKey("기준 저장", Icons.Outlined.Save, enabled = res != null) { naming = true },
        FKey(if (spot == null) "두 곳 비교" else "B 와 비교", Icons.Outlined.CompareArrows, enabled = res != null) { if (spot == null) { spot = AppGraph.audio.lastProfile("A 지점"); if (spot != null) Ui.snack("여기를 A 지점으로 저장했어요. 다른 곳에 대고 녹음한 뒤 'B 와 비교'를 누르세요") } else { cmp = AppGraph.audio.lastProfile("B 지점")?.let { SoundCompare.spots(spot!!, it) }; spot = null } },
    )) {
        Block { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PickChip(selected = sel == null, onClick = { sel = null; AppGraph.audio.selected = null }, label = { Text("이 기기 마이크") })
            inputs.filter { it.type != android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC }.forEach { i -> PickChip(selected = sel == i.id, onClick = { sel = i.id; AppGraph.audio.selected = i.id }, label = { Text(i.label) }) }
            TextButton(onClick = { inputs = AppGraph.audio.inputs() }) { Text("이어폰 찾기") }
        } }
        StatusLine(busy, err, if (spot != null) "A 지점을 저장했어요. 다른 곳에 대고 녹음한 뒤 'B 와 비교'를 누르세요" else null)
        cmp?.let { c -> PaneTitle("비교"); (c["verdict"] ?: c["closer"]?.let { val gap = "(${kotlin.math.abs((c["levelDeltaDb"] as? Number)?.toDouble() ?: 0.0)} dB 차이)"; if (it == "비슷함") "${c["what"]}가 두 곳에서 비슷해요 $gap" else "${c["what"]}가 더 큰 쪽: $it $gap" })?.let { Text(it.toString(), Modifier.padding(horizontal = sidePad, vertical = 8.dp), style = MaterialTheme.typography.titleMedium) }
            c["louderBands"].arr().map { it.obj() }.forEachIndexed { i, b -> KvRow(i, b["band"].toString(), "+${b["deltaDb"]} dB") }; c["warnings"].arr().forEach { Note(it.toString()) }; c["note"]?.let { Note(it.toString()) } }
        val r = res
        if (r == null) EmptyBody("시동을 건 채 소리 나는 곳 가까이에서 녹음하세요", "밸브 쪽 딱딱 소리, 벨트 끼익 소리, 새는 소리에 가까운지 알려 줘요. 진단기가 연결돼 있으면 회전수와 박자를 맞춰 봐서 더 정확해요. 도는 부품과 뜨거운 곳에는 가까이 대지 마세요. 소리는 분석만 하고 저장하지 않아요")
        else {
            Heard(r)
            val ps = r["peaks"].arr().map { it.obj() }
            if (ps.isNotEmpty()) Panel(Modifier.fillMaxWidth().padding(horizontal = EDGE)) { SpectrumBars(ps.map { (it["hz"] as Number).toDouble() to (it["db"] as Number).toDouble() }, Modifier.fillMaxWidth().height(128.dp).padding(16.dp)) }
            Peaks("소리", r, "prominenceDb")
            r["orderPeaks"].arr().map { it.obj() }.takeIf { it.isNotEmpty() }?.let { ops -> TableHead { HeadCell("차수 (회전수에 맞춰 정렬)", Modifier.weight(1f)); HeadCell("세기", Modifier.weight(1f)) }; ops.forEachIndexed { i, p -> KvRow(i, "${p["order"]}차" + ((p["match"] as? String)?.let { " · $it" } ?: ""), "+${p["prominenceDb"]} dB") } }
            TableHead { HeadCell("측정 조건", Modifier.weight(1f)); HeadCell("", Modifier.weight(1f)) }; var i = 0
            KvRow(i++, "소리 크기(상대값)", "${r["levelDbfs"]} dBFS"); r["rpm"]?.let { KvRow(i++, "회전수 · 차속", "$it rpm · ${r["speedKmh"] ?: "-"} km/h") }
            r["direction"].obj().takeIf { it.isNotEmpty() }?.let { d -> KvRow(i++, "더 가까운 쪽", "${d["closerTo"]} · ${d["angleDeg"]}°") }
            r["timing"].obj().takeIf { it.isNotEmpty() }?.let { t -> KvRow(i++, "소리·데이터 시간차 보정", "${t["appliedLagMs"]} ms", note = "녹음 중 회전수 ${t["rpmMin"]}~${t["rpmMax"]} rpm") }
        }
        val mine = profiles.filter { it.car.isEmpty() || car.isEmpty() || it.car == car }   // 다른 차의 기준과 견주면 뜻이 없어요
        if (mine.isNotEmpty()) { TableHead { HeadCell("저장한 기준과 비교", Modifier.weight(1f)); HeadCell("", Modifier.width(col(72))) }
            mine.sortedByDescending { it.at }.forEachIndexed { k, b -> TableRow(k, onClick = if (res != null) ({ cmp = AppGraph.audio.lastProfile("지금")?.let { SoundCompare.compare(b, it) } }) else null) { Text(b.label + (b.rpm?.let { " · ${it.toInt()}rpm" } ?: ""), Modifier.weight(1f)); TextButton(onClick = { AppGraph.saveProfiles(profiles.filter { it !== b }) }) { Text("지우기") } } } }
        if (sel != null && inputs.firstOrNull { it.id == sel }?.bluetooth == true) Note("블루투스 마이크는 높은 소리를 못 들어요. 끼익 소리와 새는 소리는 이 기기 마이크로 녹음하세요")
    }
    if (naming) { var n by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { naming = false }, properties = STAY, title = { Text("기준으로 저장") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text("정상일 때나 수리 뒤 소리를 저장해 두면 다음에 비교할 수 있어요."); OutlinedTextField(n, { n = it }, placeholder = { Text("정상 공회전") }, singleLine = true) } },
            confirmButton = { Button(enabled = n.isNotBlank(), onClick = { AppGraph.audio.lastProfile(n)?.let { p -> AppGraph.saveProfiles(profiles.filter { it.label != p.label || it.car != p.car } + p) }; naming = false }) { Text("저장") } }, dismissButton = { TextButton(onClick = { naming = false }) { Text("취소") } }) }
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
