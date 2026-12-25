package dev.semanti.scan.ui

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Splitscreen
import androidx.compose.material.icons.outlined.StackedLineChart
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.obd.DtcKo
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.PidDef
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.obd.SensorDiagnosis
import dev.semanti.scan.core.obd.Stats
import dev.semanti.scan.core.obd.Units
import dev.semanti.scan.core.obd.Wiggle
import dev.semanti.scan.core.vehicle.SignalSet
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 항목 정보: 표준 PID, "c:<id>" 내가 만든 항목, "s:<요청>/<신호>" 제조사 항목(다른 제어기 값 — 멀티 데이터) */
private data class Item(val key: String, val name: String, val unit: String, val system: String)

/** 제조사 항목(공개 정의)을 열쇠로 바로 찾기 */
private object Maker {
    private var of: SignalSet? = null; private var map: Map<String, Pair<SignalSet.Command, SignalSet.Signal>> = emptyMap(); private val names = HashMap<String, String>()
    @Synchronized fun all(): Map<String, Pair<SignalSet.Command, SignalSet.Signal>> { val s = AppGraph.signalSet.value; if (s !== of) { of = s; names.clear(); map = s?.find("").orEmpty().associateBy { (c, x) -> "s:${c.key}/${x.id}" } }; return map }
    @Synchronized fun name(k: String): String = names.getOrPut(k) { all()[k]?.second?.name?.let { DtcKo.translate(it) } ?: k }
}

/** 이 값이 어디서 오는지: 상용차 방송에만 있는 항목은 J1939, 나머지는 엔진에 물어서 */
private fun from(d: PidDef) = if (d.pid >= dev.semanti.scan.core.j1939.J1939.PID_BASE) "J1939 방송" else "엔진(OBD)"
private fun itemOf(key: String): Item? = when {
    key.startsWith("c:") -> AppGraph.customPids.value.firstOrNull { it.key == key }?.let { Item(key, it.name, it.unit, it.header.ifBlank { "OBD" }) }
    key.startsWith("s:") -> Maker.all()[key]?.let { (c, x) -> Item(key, Maker.name(key), SignalSet.unitLabel(x.fmt.unit), c.hdr) }
    else -> Pids.find(key)?.let { Item(key, it.name, it.unit, from(it)) }
}

/** 다른 화면에 다녀와도 고른 항목·보기·고정·기준·그래프가 그대로 남게 화면 밖에 둬요 */
object LiveState {
    var supported by mutableStateOf<List<PidDef>>(Pids.ALL)
    /** 엔진 종류(가솔린·디젤·LPG·하이브리드·전기): 기본 항목·기준값·진단 규칙이 이걸 따라요 */
    var engine by mutableStateOf(dev.semanti.scan.core.obd.EngineGuess.UNKNOWN)
    var selected by mutableStateOf(Pids.PRESETS.getValue("공회전 점검")); var group by mutableStateOf<String?>("공회전 점검"); var touched by mutableStateOf(false)
    val data = mutableStateMapOf<String, List<Pair<Long, Double>>>()
    /** 0 목록, 1 바, 2 그래프, 3 겹쳐 보기 */
    var view by mutableStateOf(0); val pinned = mutableStateListOf<String>(); var fixedOnly by mutableStateOf(false); var twoCol by mutableStateOf(false)
    val units = mutableStateMapOf<String, String>(); var resetAt by mutableStateOf(0L); var windowS by mutableStateOf(60)
    var paused by mutableStateOf(false); var frozenEnd by mutableStateOf(0L); var cursor by mutableStateOf<Long?>(null); var cursorB by mutableStateOf<Long?>(null); var abMode by mutableStateOf(false); val markers = mutableStateListOf<Long>()
    var wiggle by mutableStateOf(false); var holeOnly by mutableStateOf(false); val limits = mutableStateMapOf<String, Wiggle.Limit>()
    /** 어느 연결에서 확인한 지원 항목인지(차를 바꿔 꽂으면 다시 확인) */
    var checkedFor by mutableStateOf<Any?>(null); var lastValue = 0L; var car = ""

    /** 확장 센서에서 고른 제조사 항목을 실시간 화면으로 */
    fun addMaker(ids: List<String>) { val k = ids.map { "s:$it" }; selected = (selected.filter { !it.startsWith("s:") }.let { l -> if (group == ALL_ITEMS) l.take(6) else l } + k).distinct(); group = null; touched = true; paused = false; view = 0 }
}

private fun loadGroups(): List<Pair<String, List<String>>> = runCatching {
    Json.parse(AppGraph.settings.liveGroups).arr().map { g -> g.obj().let { (it["name"] as String) to it["keys"].arr().map { k -> k.toString() } } }
}.getOrElse { emptyList() }
private fun saveGroups(g: List<Pair<String, List<String>>>) { AppGraph.settings.liveGroups = Json.stringify(g.map { mapOf("name" to it.first, "keys" to it.second) }) }

/**
 * 센서데이터(스캐너 식):
 *  보기 — 목록(텍스트) · 바 그래프 · 그래프 · 겹쳐 보기
 *  그룹 — 기본 그룹 + 사용자 그룹(저장·삭제·순서), 항목 검색
 *  누르면 맨 위에 고정, 고정출력(고정한 것만), 단위 변경, 초기화(최소·최대 다시)
 *  위글 테스트 — 항목별 최소·최대 기준, 벗어나면 소리·진동 알림, 벗어난 구간만 보기
 *  멈춘 뒤 A·B 커서로 시간 차이·값 차이, 마커, 녹화(앱 안 저장 + CSV 보내기), 저장데이터 다시 보기
 *  멀티 데이터 — '내가 만든 PID'(다른 제어기 값)도 같이
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveScreen(activity: MainActivity) {
    val place by Ui.place.collectAsStateWithLifecycle(); val multi = place.multi
    val customs by AppGraph.customPids.collectAsStateWithLifecycle()
    val L = LiveState
    var supported by L::supported; var engine by L::engine; var selected by L::selected; var group by L::group; var touched by L::touched
    var userGroups by remember { mutableStateOf(loadGroups()) }
    val data = L.data; var view by L::view; val pinned = L.pinned; var fixedOnly by L::fixedOnly; var twoCol by L::twoCol
    val units = L.units; var resetAt by L::resetAt; var windowS by L::windowS
    var paused by L::paused; var frozenEnd by L::frozenEnd; var cursor by L::cursor; var cursorB by L::cursorB; var abMode by L::abMode; val markers = L.markers
    var recording by remember { mutableStateOf(false) }
    var recStart by remember { mutableStateOf(0L) }
    // 녹화는 화면 버퍼(최근 몇 분)와 따로 모아요 — 길게 녹화해도 앞부분이 안 잘리게
    val recBuf = remember { StringBuilder() }
    var recKeys by remember { mutableStateOf<List<String>>(emptyList()) }
    var recRows by remember { mutableStateOf(0) }
    var markPending by remember { mutableStateOf(false) }
    val tone = remember { runCatching { android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 90) }.getOrNull() }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { tone?.release() } }
    var rate by remember { mutableStateOf(0.0) }
    var err by remember { mutableStateOf<String?>(null) }
    var picker by remember { mutableStateOf(false) }
    var saveGroup by remember { mutableStateOf(false) }
    var manageGroups by remember { mutableStateOf(false) }
    var wiggleDlg by remember { mutableStateOf(false) }
    var wiggle by L::wiggle; var holeOnly by L::holeOnly; val limits = L.limits
    var lastAlert by remember { mutableStateOf(0L) }
    var recDlg by remember { mutableStateOf(false) }
    var diag by remember { mutableStateOf<List<SensorDiagnosis.Finding>?>(null) }
    var diagRunning by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    val scope = rememberCoroutineScope()
    val recDir = remember { File(activity.filesDir, "recordings").apply { mkdirs() } }
    val items = selected.mapNotNull { itemOf(it) }
    LaunchedEffect(err) { err?.let { dev.semanti.scan.FieldLog.event("오류", "센서데이터: $it") } }
    LaunchedEffect(selected) { dev.semanti.scan.FieldLog.event("센서데이터", selected.joinToString(",")) }
    val shotOpt by Ui.shotOpt.collectAsStateWithLifecycle()
    LaunchedEffect(shotOpt) { if (shotOpt.isNotEmpty() || dev.semanti.scan.BuildConfig.SHOTS) { view = when (shotOpt) { "bar" -> 1; "graph" -> 2; "overlay" -> 3; else -> 0 }; pinned.clear(); if (shotOpt == "pin") pinned.add("ltft1") } }

    fun loadCsv(lines: List<String>, label: String) {
        runCatching {
            val head = lines.first().split(',')
            val cols = head.drop(1).map { it.substringBefore('(') }
            val base = System.currentTimeMillis() - 3_600_000
            val loaded = HashMap<String, MutableList<Pair<Long, Double>>>()
            var end = base; markers.clear()
            lines.drop(1).forEach { l ->
                val f = l.split(','); val t = base + (f[0].toLongOrNull() ?: return@forEach); end = maxOf(end, t)
                cols.forEachIndexed { i, k -> if (k == "marker") { if (f.getOrNull(i + 1) == "M") markers += t } else f.getOrNull(i + 1)?.toDoubleOrNull()?.let { v -> loaded.getOrPut(k) { mutableListOf() } += t to v } }
            }
            val keys = loaded.keys.filter { itemOf(it) != null }
            require(keys.isNotEmpty()) { "알아볼 수 있는 항목이 없어요" }
            paused = true; data.clear(); keys.forEach { data[it] = loaded.getValue(it) }
            selected = keys; group = null; frozenEnd = end; cursor = null; cursorB = null; resetAt = 0
            val span = end - (loaded.values.minOfOrNull { it.first().first } ?: end)
            windowS = listOf(30, 60, 300).firstOrNull { it * 1000L >= span } ?: 300
            Ui.snack("저장데이터 '$label' 를 열었어요(멈춤). A·B 커서로 비교할 수 있어요. '시작'을 누르면 다시 실시간이에요.")
        }.onFailure { err = "불러오기 실패: ${it.message}" }
    }
    val loader = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { loadCsv(activity.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readLines() }.filter { it.isNotBlank() }, uri.lastPathSegment ?: "파일") }
    }

    // 처음 열면 이 차에 있는 항목부터 물어요. 그동안 임시 목록을 보여 줬다가 통째로 바꾸지 않고, 확인하는 중이라고 알려요
    var asleep by remember { mutableStateOf(false) }   // 진단기는 붙었는데 차가 답하지 않는 중(키 OFF)
    val checking = AppGraph.elm.let { it != null && L.checkedFor !== it } && !touched && !paused && !asleep
    // 지원 항목 알아내기(연결마다 한 번)
    LaunchedEffect(AppGraph.elm, asleep) {
        val e = AppGraph.elm ?: return@LaunchedEffect
        if (asleep) return@LaunchedEffect
        // 오래 떠나 있었으면 그래프를 새로 그려요(빈 시간이 긴 직선으로 이어지지 않게)
        if (!paused && System.currentTimeMillis() - L.lastValue > 5_000) data.clear()
        if (L.checkedFor === e) return@LaunchedEffect
        if (withContext(Dispatchers.IO) { runCatching { AppGraph.ensureCar(e) } }.onFailure { err = it.message }.isFailure) { asleep = true; return@LaunchedEffect }
        AppGraph.carKey.value.let { k -> if (L.car != k) { if (!paused) data.clear(); L.car = k } }   // 앞 차의 그래프에 이 차의 값을 잇지 않아요
        val live = withContext(Dispatchers.IO) { runCatching { ObdService(e).liveDefs() }.getOrElse { emptyList() } }
        if (live.isNotEmpty()) supported = live
        engine = withContext(Dispatchers.IO) { runCatching { ObdService(e).engineGuess() }.getOrDefault(dev.semanti.scan.core.obd.EngineGuess.UNKNOWN) }
        // 기본 묶음을 보고 있으면 이 차에 있는 항목으로 바꿔요(디젤에 연료 보정처럼 없는 항목이 빈 줄로 남지 않게)
        // 앞 차에만 있던 항목(상용차 공기압 등)만 골라 둔 채 다른 차에 붙었을 때도 바꿔요
        val gone = live.isNotEmpty() && selected.none { k -> k[1] == ':' || live.any { it.key == k } }
        if (group == ALL_ITEMS || !touched || gone) { if (live.isNotEmpty()) { group = ALL_ITEMS; selected = supported.map { it.key } }; touched = true }
        else group?.takeIf { it in Pids.presetNames(engine.kind) }?.let { g -> selected = Pids.preset(g, engine.kind, live.map { it.pid }.toSet()).filter { k -> live.isEmpty() || live.any { it.key == k } } }
        L.checkedFor = e
    }
    // 멀티 데이터로 열면 내 항목을 같이 넣어요
    LaunchedEffect(multi) { if (multi && customs.isNotEmpty() && selected.none { it.startsWith("c:") || it.startsWith("s:") }) { selected = (selected.let { l -> if (group == ALL_ITEMS) l.take(6) else l } + customs.take(8).map { it.key }).distinct(); group = null } }
    // 읽기 루프
    val reading = if (fixedOnly && pinned.isNotEmpty()) selected.filter { it in pinned } else selected
    LaunchedEffect(reading, paused, diagRunning, checking) {
        if (paused || diagRunning || checking) return@LaunchedEffect
        val defs = reading.mapNotNull { k -> if (k[1] == ':') null else Pids.find(k) }
        val makers = reading.filter { it.startsWith("s:") }.mapNotNull { Maker.all()[it] }
        val cps = reading.mapNotNull { k -> if (k.startsWith("c:")) AppGraph.customPids.value.firstOrNull { it.key == k } else null }
        // 화면은 1초에 약 12번만 새로 그려요 — 값은 읽는 대로 모아 두었다가 한 번에 넘겨요(태블릿 실측 끊김 줄이기)
        val pend = HashMap<String, MutableList<Pair<Long, Double>>>()
        var lastPub = 0L; var rowsPending = 0
        var silentRounds = 0; var cut = false; val pace = dev.semanti.scan.core.obd.PidPace()
        while (isActive) {
            val e = AppGraph.elm
            if (e == null) {
                // 시동을 걸 때나 진단기가 흔들려 끊긴 거면 이 화면에 있는 동안 다시 붙여 봐요
                val lost = AppGraph.lost; err = if (lost) "진단기와 연결이 끊겨서 다시 붙이는 중이에요" else "어댑터가 연결되지 않았어요"; cut = true; silentRounds = 0
                if (lost) withContext(Dispatchers.IO) { AppGraph.connect(false) }
                if (AppGraph.elm == null) delay(if (lost) 4000 else 1000); continue
            }
            if (cut) { cut = false; err = null }   // 다시 붙었으면 앞의 알림은 지워요
            // 키를 끈 채 붙어 있으면 값을 묻는 대신 차를 다시 찾아요. 켜지면 저절로 이어서 읽어요
            if (asleep) {
                val r = withContext(Dispatchers.IO) { runCatching { AppGraph.ensureCar(e) } }
                if (r.isSuccess) { err = null; asleep = false; delay(50) } else { err = r.exceptionOrNull()?.message; delay(3000) }
                continue
            }
            val t0 = System.currentTimeMillis()
            val vals = withContext(Dispatchers.IO) {
                val m = HashMap<String, Double>()
                if (defs.isNotEmpty()) runCatching { ObdService(e).readPids(pace.next(defs)) }.onSuccess { list -> val main = ObdService.engineOnly(list); main.forEach { m[it.def.key] = it.value } }.onFailure { err = it.message }
                cps.forEach { c -> runCatching { c.read(e) }.onSuccess { m[c.key] = it } }
                if (makers.isNotEmpty()) runCatching { AppGraph.signalSet.value?.read(dev.semanti.scan.core.uds.UdsService(e), makers) }.getOrNull()?.let { rs ->
                    makers.forEach { (c, x) -> rs.firstOrNull { it.signal === x }?.value?.let { v -> m["s:${c.key}/${x.id}"] = v } } }
                m
            }
            // 읽는 동안 멈춤·저장데이터 열기가 눌렸으면 이번 값은 버려요(불러온 기록을 실시간 값이 덮어쓰지 않게)
            if (paused || !isActive) break
            if (vals.isNotEmpty()) { err = null; silentRounds = 0; L.lastValue = System.currentTimeMillis() }
            // 연결은 돼 있는데 값이 하나도 안 오면 빈 화면으로 두지 않고 알려요
            else if ((defs.isNotEmpty() || cps.isNotEmpty() || makers.isNotEmpty()) && ++silentRounds == 3) err = "차가 값을 보내지 않아요 — 시동(IG ON)을 확인하고, 그대로면 첫 화면에서 통신을 다시 연결해 주세요"
            val t = System.currentTimeMillis()
            val tm = (t0 + t) / 2   // 측정 시각 = 보낸 때와 받은 때의 가운데(블루투스 지연의 절반을 보정)
            // 화면 버퍼: 최근 5분 30초(가장 긴 보기 5분 + 여유)만 남겨요
            vals.forEach { (k, v) -> pend.getOrPut(k) { ArrayList() }.add(tm to v) }
            if (recording && vals.isNotEmpty()) {
                recBuf.append(tm - recStart); recKeys.forEach { k -> recBuf.append(','); vals[k]?.let { recBuf.append("%.3f".format(java.util.Locale.US, it)) } }
                recBuf.append(','); if (markPending) { recBuf.append('M'); markPending = false }; recBuf.append('\n'); rowsPending++
            }
            // 위글 테스트 알림
            if (wiggle && System.currentTimeMillis() - lastAlert > 1500 && vals.any { (k, v) -> limits[k]?.outside(v) == true }) {
                lastAlert = System.currentTimeMillis()
                runCatching { tone?.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 300) }
                runCatching { (activity.getSystemService(android.os.Vibrator::class.java))?.vibrate(android.os.VibrationEffect.createOneShot(200, 200)) }
            }
            if (t - lastPub >= 80) {
                pend.forEach { (k, l) -> data[k] = ((data[k] ?: emptyList()) + l).let { x -> if (x.first().first < tm - 330_000) x.dropWhile { it.first < tm - 330_000 } else x } }
                pend.clear(); if (rowsPending > 0) { recRows += rowsPending; rowsPending = 0 }
                now = t; rate = if (vals.isEmpty()) 0.0 else 1000.0 / (t - t0).coerceAtLeast(1); lastPub = t
            }
            delay(8)
        }
    }

    val endT = if (paused) frozenEnd else now
    val firstT = items.mapNotNull { data[it.key]?.firstOrNull()?.first }.minOrNull()
    val windowMs = if (firstT == null) windowS * 1000L else (endT - firstT).coerceIn(5_000L, windowS * 1000L)
    // 보이는 순서: 고정한 항목이 맨 위, 고정출력이면 고정한 것만
    val ordered = (items.filter { it.key in pinned } + items.filter { it.key !in pinned }).filter { !fixedOnly || pinned.isEmpty() || it.key in pinned }
    val series = ordered.mapIndexed { i, it ->
        val to = units[it.key] ?: it.unit
        ChartSeries(it.key, it.name, to, SeriesColors[items.indexOf(it).coerceAtLeast(0) % SeriesColors.size],
            // 단위를 안 바꿨으면 원래 목록을 그대로 써요(매 화면 복사하지 않게)
            data[it.key].orEmpty().let { l -> if (resetAt > 0) l.subList((idxAtOrBefore(l, resetAt - 1) + 1).coerceAtMost(l.size), l.size) else l }
                .let { l -> if (to == it.unit) l else l.map { p -> p.first to Units.convert(p.second, it.unit, to) } })
    }
    val tNow = cursor ?: endT

    fun startRecording() {
        recBuf.setLength(0); recRows = 0; markPending = false; markers.clear()
        recKeys = selected.toList(); recStart = System.currentTimeMillis(); recording = true
        recBuf.append("time_ms,").append(recKeys.joinToString(",") { k -> "$k(${itemOf(k)?.unit ?: ""})" }).append(",marker\n")
    }
    fun stopRecording(share: Boolean = true) {
        recording = false
        // 차량번호 칸에는 무엇이든 적을 수 있어서, 파일 이름에 못 쓰는 글자는 빼요
        val who = (AppGraph.currentVehicle.value?.plate?.ifBlank { null } ?: AppGraph.conn.value.brand.short).filter { it.isLetterOrDigit() || it == '-' }.take(24)
        val name = who + "_" + java.text.SimpleDateFormat("MMdd_HHmmss", java.util.Locale.KOREA).format(java.util.Date())
        val f = File(recDir, "$name.csv")
        runCatching { f.writeText(recBuf.toString()) }.onFailure { Ui.snack("녹화를 저장하지 못했어요: ${it.message}"); dev.semanti.scan.FieldLog.event("오류", "녹화 저장: ${it.message}"); return }
        dev.semanti.scan.FieldLog.event("녹화 저장", "$name · ${recRows}줄" + if (share) "" else " (화면을 떠나서 자동 저장)")
        Ui.snack("저장데이터 '$name' 저장(${recRows}줄) · 저장데이터 키로 다시 볼 수 있어요")
        if (!share) return
        // 공유는 내보내기 폴더(cache/exports)의 복사본으로 — 앱 안 녹화 폴더는 밖에 열지 않아요. 공유가 실패해도 녹화는 이미 저장됐어요
        runCatching {
            val out = File(File(activity.cacheDir, "exports").apply { mkdirs() }, f.name).also { f.copyTo(it, overwrite = true) }
            val uri = FileProvider.getUriForFile(activity, activity.packageName + ".files", out)
            activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "녹화 CSV 보내기"))
        }.onFailure { Ui.snack("저장은 됐지만 보내기 창을 못 열었어요: ${it.message}"); dev.semanti.scan.FieldLog.event("오류", "녹화 보내기: ${it.message}") }
    }
    // 녹화 중에 다른 탭으로 가도 녹화가 사라지지 않게, 화면을 떠날 때 지금까지를 저장해요
    val left = remember { booleanArrayOf(false) }   // 화면을 떠났으면 재던 센서 진단도 그만둬요(결과를 보여 줄 데가 없어요)
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { left[0] = true; if (recording) stopRecording(share = false) } }
    fun runDiag() {
        diagRunning = true; diag = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                var ses: dev.semanti.scan.Guiding.Session? = null; var halt = false; var cold = false; val plan = listOf("시동 걸기", "10초 그대로 두기"); fun quit() = halt || left[0]
                runCatching {
                    val e = AppGraph.elm ?: error("어댑터가 연결되지 않았어요")
                    AppGraph.wakeCar(e, "센서 진단", "키를 켜고 시동을 걸어 주세요", stopped = ::quit)
                    ses = dev.semanti.scan.Guiding.open("센서 진단", "live", stop = { halt = true }, skip = { cold = true })
                    val guess = runCatching { ObdService(e).engineGuess() }.getOrDefault(engine)
                    val keys = SensorDiagnosis.keysFor(guess.kind).mapNotNull { Pids.find(it) }.filter { d -> supported.any { it.pid == d.pid } }
                    // 시동이 꺼져 있으면 값 대부분은 판정할 수 없어요. 걸릴 때까지 기다렸다가 모아요
                    dev.semanti.scan.core.diag.Coach.running(e, guess.kind, 90, "센서 값은 시동이 걸려 있어야 판정할 수 있어요.", plan[1], ::quit, { cold }) { ses?.show(it) }
                    val s = HashMap<String, MutableList<Double>>(); val t0 = System.currentTimeMillis()
                    while (System.currentTimeMillis() - t0 < 10_000 && !quit()) { ObdService.engineOnly(ObdService(e).readPids(keys)).forEach { s.getOrPut(it.def.key) { mutableListOf() }.add(it.value) }
                        val dt = System.currentTimeMillis() - t0; ses?.show(dev.semanti.scan.core.diag.Guide(plan, 1, "그대로 두세요", "10초 동안 값을 모아 판정해요. 페달은 밟지 마세요", key = "hold", progress = dt / 10_000.0, left = ((10_000 - dt) / 1000 + 1).toInt().coerceAtLeast(1))) }
                    if (quit()) error("멈췄어요")
                    // 값이 하나도 안 왔으면 '시동이 꺼졌다'고 짐작하지 않고, 못 읽었다고 말해요
                    if (s.isEmpty()) error("차가 값을 보내지 않아요. 시동(IG ON)과 진단기를 확인하고 다시 해 주세요")
                    SensorDiagnosis.analyze(s, (System.currentTimeMillis() - t0) / 1000.0, AppGraph.settings.displacementL.toDoubleOrNull(), guess)
                }.getOrElse { listOf(SensorDiagnosis.Finding("판정하지 못했어요", SensorDiagnosis.Level.INFO, it.message ?: "값을 읽지 못했어요", "")) }.also { ses?.close(if (quit()) null else if (it.first().item == "판정하지 못했어요") "판정하지 못했어요. 화면을 봐 주세요" else "다 봤어요. 결과는 화면에 있어요") }.takeIf { !quit() }
            }
            diag = res; diagRunning = false
        }
    }
    val onCursor: (Long?) -> Unit = { t ->
        if (!paused) { paused = true; frozenEnd = now }
        if (abMode && cursor != null) cursorB = t else cursor = t
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val narrow = maxWidth < 600.dp; val tiny = maxWidth < 350.dp
    val twoColOk = maxWidth > 840.dp; val maxH = maxHeight
    Column(Modifier.fillMaxSize()) {
        val info: @Composable (Modifier) -> Unit = { m -> Text(if (checking) "이 차에 있는 항목을 확인하는 중" else (if (rate > 0) "%d개 항목, 1초에 %.1f번 읽어요".format(items.size, rate) else "${items.size}개 항목") + "%s%s%s".format(if (paused) " · 정지" else "", if (recording) " · 기록 ${recRows}줄" else "", if (wiggle) " · 위글" else ""), m,
            style = MaterialTheme.typography.bodySmall, maxLines = 1, color = if (recording || wiggle) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
        // 보기 방식. 글씨를 키운 폰에서는 묶음 이름이 잘리지 않게 아래 줄로 내려요
        val stacked = narrow && (tiny || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f)
        val ways: @Composable (Modifier) -> Unit = { m -> SingleChoiceSegmentedButtonRow(m) { val ways = listOf(Icons.AutoMirrored.Outlined.FormatListBulleted to "텍스트", Icons.AutoMirrored.Outlined.Notes to "바 그래프", Icons.AutoMirrored.Outlined.ShowChart to "그래프", Icons.Outlined.StackedLineChart to "겹침")
            ways.forEachIndexed { i, (ic, d) -> SegmentedButton(view == i, { view = i }, SegmentedButtonDefaults.itemShape(i, ways.size), icon = {}) { Icon(ic, d, Modifier.size(SegmentedButtonDefaults.IconSize)) } }
        } }
        // 도구 줄: 그룹 고르기 · 항목 수/속도 · 보기 방식(텍스트/바/그래프/겹침)
        Row(Modifier.fillMaxWidth().padding(horizontal = EDGE).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            var gm by remember { mutableStateOf(false) }
            Box(if (narrow) Modifier.weight(1f).padding(end = 8.dp) else Modifier) {
                DropButton(if (checking) ALL_ITEMS else group?.removePrefix("u:") ?: "직접 고른 항목") { gm = true }
                DropdownMenu(gm, { gm = false }) {
                    DropdownMenuItem(text = { Text("전체 항목") }, onClick = { gm = false; group = ALL_ITEMS; selected = supported.map { it.key }; fixedOnly = false })
                    Pids.presetNames(engine.kind).forEach { p -> DropdownMenuItem(text = { Text(p) }, onClick = { gm = false; group = p; selected = Pids.preset(p, engine.kind, supported.takeIf { it.size < Pids.ALL.size }?.map { it.pid }?.toSet()) }) }
                    userGroups.forEach { (n, keys) -> DropdownMenuItem(text = { Text("★ $n") }, onClick = { gm = false; group = "u:$n"; selected = keys }) }
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("항목 직접 고르기") }, onClick = { gm = false; picker = true })
                    DropdownMenuItem(text = { Text("지금 항목을 사용자 그룹으로 저장") }, onClick = { gm = false; saveGroup = true })
                    DropdownMenuItem(text = { Text("사용자 그룹 관리") }, onClick = { gm = false; manageGroups = true })
                }
            }
            if (!narrow) info(Modifier.weight(1f).padding(horizontal = 16.dp))
            if (!stacked) ways(if (narrow) Modifier.width(192.dp) else Modifier)
        }
        if (stacked) ways(Modifier.fillMaxWidth().padding(horizontal = EDGE))
        if (narrow) info(Modifier.padding(horizontal = sidePad))
        Reveal(err) { Text(it, Modifier.padding(horizontal = sidePad, vertical = 4.dp), color = MaterialTheme.colorScheme.error) }
        if (multi && selected.none { it.startsWith("c:") || it.startsWith("s:") }) Text("엔진 말고 다른 제어기 값(변속기 오일 온도 등)은 '항목선택'이나 전체 도구 › 확장 센서에서 골라 주세요.", Modifier.padding(horizontal = sidePad, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // A·B 커서 비교. 표 위의 카드는 창 높이의 절반까지만 커지고 그 안에서 밀어 봐요(표가 밀려나 안 보이지 않게)
        val card = Modifier.heightIn(max = maxH * 0.5f)
        Reveal(cursor?.takeIf { abMode || cursorB != null }?.let { it to cursorB }) { (at, b) ->
            Panel(Modifier.padding(horizontal = EDGE, vertical = 8.dp)) {
                Column(card.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(16.dp)) {
                    Text(if (b == null) "그래프를 한 번 더 누르면 B 지점이에요" else "A→B  %.2f초".format((b - at) / 1000.0), fontWeight = FontWeight.Medium)
                    if (b != null) series.take(6).forEach { s ->
                        val va = valueAt(s.points, at); val vb = valueAt(s.points, b)
                        if (va != null && vb != null) Text("${s.name}: ${fmt(va)} → ${fmt(vb)} ${s.unit} (${if (vb >= va) "+" else ""}${fmt(vb - va)})", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        Reveal(diag) { DiagnosisCard(it, card) { diag = null } }
        // 위글 테스트: 벗어난 구간만 보기
        if (wiggle && holeOnly) {
            val ev = series.flatMap { s -> limits[s.key]?.let { l -> Wiggle.events(data[s.key].orEmpty().filter { it.first >= resetAt }, l).map { s to it } }.orEmpty() }
            Card(Modifier.padding(horizontal = EDGE, vertical = 8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("기준을 벗어난 구간 ${ev.size}개", fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onErrorContainer)
                    ev.takeLast(8).forEach { (s, e) -> Text("${s.name}: ${if (e.below) "최저" else "최고"} ${fmt(e.peak)} ${itemOf(s.key)?.unit ?: ""} · %.1f초 동안".format((e.end - e.start) / 1000.0), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.clickable { if (!paused) { paused = true; frozenEnd = now }; cursor = e.start }) }
                }
            }
        }

        val togglePin: (String) -> Unit = { k -> if (k in pinned) pinned.remove(k) else pinned.add(0, k) }
        val cycleUnit: (String) -> Unit = { k -> itemOf(k)?.let { it0 -> val opts = Units.options(it0.unit); val cur = units[k] ?: it0.unit; units[k] = opts[(opts.indexOf(cur) + 1) % opts.size] } }
        AnimatedContent(if (checking) -1 else if (view == 1) 0 else view, Modifier.weight(1f).fillMaxWidth(), transitionSpec = { Motion.fade() }, label = "view") { way ->
        when (way) {
            -1 -> Box(Modifier.fillMaxSize()) { androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = EDGE, vertical = 8.dp)) }
            0 -> {
                val row: @Composable (Int, ChartSeries, Boolean) -> Unit = { i, s, compact ->
                    DataRow(i, s, tNow, windowMs, !paused, s.key in pinned, limits[s.key].takeIf { wiggle }, valueAt(data[s.key].orEmpty(), tNow), itemOf(s.key)?.unit ?: s.unit, bar = view == 1, compact = compact, { togglePin(s.key) }, { cycleUnit(s.key) })
                }
                if (twoCol && twoColOk) {
                    // 전체보기: 좌우 두 단
                    val half = (series.size + 1) / 2
                    val st = androidx.compose.foundation.rememberScrollState()
                    Column(Modifier.fillMaxSize()) {
                        Row { repeat(2) { Box(Modifier.weight(1f)) { DataHead(true) } } }
                        Row(Modifier.weight(1f).verticalScroll(st)) {
                            Column(Modifier.weight(1f)) { series.take(half).forEachIndexed { i, s -> row(i, s, true) } }
                            Column(Modifier.weight(1f)) { series.drop(half).forEachIndexed { i, s -> row(i, s, true) } }
                        }
                    }
                } else Column(Modifier.fillMaxSize()) {
                    DataHead(narrow)
                    // 고른 항목은 목록 밖 맨 위에 붙여 둬서, 아래로 내려도 계속 보여요
                    val top = series.filter { it.key in pinned }; val rest = series.filter { it.key !in pinned }
                    if (top.isNotEmpty() && rest.isNotEmpty()) { Column(Modifier.heightIn(max = maxH * 0.45f).verticalScroll(androidx.compose.foundation.rememberScrollState())) { top.forEachIndexed { i, s -> row(i, s, narrow) } } }
                    val shown = rest.ifEmpty { top }; val ls = androidx.compose.foundation.lazy.rememberLazyListState()
                    // 항목 묶음이 바뀌면 맨 위부터(앞 항목이 화면 위로 숨지 않게)
                    LaunchedEffect(selected) { ls.scrollToItem(0) }
                    LazyColumn(Modifier.weight(1f), ls) { items(shown.size, key = { shown[it].key }) { i -> row(i, shown[i], narrow) } }
                }
            }
            2 -> LazyColumn(Modifier.fillMaxSize()) {
                // 고른 항목이 있으면 그것만 크게, 없으면 모두
                val gs = series.filter { it.key in pinned }.ifEmpty { series }
                items(gs, key = { it.key }) { s ->
                    val lim = limits[s.key]?.takeIf { wiggle }
                    Column { Row(Modifier.fillMaxWidth().height((if (gs.size <= 3) 184.dp else 128.dp) * textScale).padding(horizontal = EDGE)) {
                        Column(Modifier.weight(1f).padding(end = 8.dp, top = 12.dp, bottom = 8.dp)) {
                            Text(s.name, style = MaterialTheme.typography.labelLarge, color = s.color, maxLines = 2)
                            MultiChart(listOf(s), endT, windowMs, Modifier.fillMaxWidth().weight(1f), normalized = false, markers = markers, cursorT = cursor, onCursor = onCursor,
                                cursorB = cursorB, limits = lim?.let { l -> val u = itemOf(s.key)?.unit ?: s.unit; l.min?.let { Units.convert(it, u, s.unit) } to l.max?.let { Units.convert(it, u, s.unit) } })
                        }
                        val st = Stats.of(slice(s.points, tNow - windowMs, tNow).map { it.second })
                        Column(Modifier.width(col(104)).fillMaxHeight().padding(start = 8.dp, top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
                            // 상태를 말로 보여 주는 항목은 최소·최대가 뜻이 없어서 지금 상태만 보여요
                            val word = valueAt(s.points, tNow)?.let { Pids.find(s.key)?.label(it) }
                            if (word != null) { Spacer(Modifier.height(1.dp)); Text(word, style = MaterialTheme.typography.titleSmall, maxLines = 3, textAlign = androidx.compose.ui.text.style.TextAlign.End); Spacer(Modifier.height(1.dp)) }
                            else {
                                Text("최대 ${st?.let { fmt(it.max) } ?: "–"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text((valueAt(s.points, tNow)?.let { fmt(it) } ?: "–") + " ${s.unit}", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                                Text("최소 ${st?.let { fmt(it.min) } ?: "–"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }; HorizontalDivider(Modifier.padding(horizontal = EDGE)) }
                }
            }
            else -> BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = EDGE)) {
                val wide = maxWidth > 560.dp; val room = maxHeight; val side = minOf(280.dp, maxWidth * 0.42f)
                val shown = series.take(6)
                val chart: @Composable (Modifier) -> Unit = { m ->
                    OutlinedCard(m) {
                        MultiChart(shown, endT, windowMs, Modifier.fillMaxSize().padding(16.dp), normalized = true, markers = markers, cursorT = cursor, onCursor = onCursor, cursorB = cursorB)
                    }
                }
                val legend: @Composable (Modifier) -> Unit = { m ->
                    LazyColumn(m, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(shown, key = { it.key }) { s -> ValueTile(s, tNow, windowMs, compact = true) }
                        if (series.size > 6) item { Text("겹쳐 보기는 앞의 6개까지만 그려요(고정한 항목이 먼저)", style = MaterialTheme.typography.bodySmall) }
                    }
                }
                if (wide) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) { chart(Modifier.weight(1f).fillMaxSize().padding(bottom = 16.dp)); legend(Modifier.width(side)) }
                else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) { chart(Modifier.fillMaxWidth().height(minOf(260.dp, room * 0.6f))); legend(Modifier.weight(1f)) }
            }
        }
        }
        // 바닥 기능키
        val jump: (String) -> Unit = { id -> Ui.openTool(id) }
        FunctionKeys(
            listOf(
                FKey(if (paused) "시작" else "정지", if (paused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause, selected = paused) { paused = !paused; if (paused) frozenEnd = now else { cursor = null; cursorB = null } },
                FKey(if (fixedOnly) "고정 해제" else "고정출력", Icons.Outlined.PushPin, selected = fixedOnly) { if (!fixedOnly && pinned.isEmpty()) Ui.snack("왼쪽 칸을 눌러 항목을 고른 뒤 고정출력을 누르세요. 고른 항목만 읽어서 더 빨라져요") else fixedOnly = !fixedOnly },
                FKey(if (recording) "기록 정지" else "기록", if (recording) Icons.Outlined.Stop else Icons.Outlined.FiberManualRecord, selected = recording, enabled = !checking) { if (!recording) startRecording() else stopRecording() },
                FKey("초기화", Icons.Outlined.RestartAlt) { resetAt = System.currentTimeMillis(); markers.clear(); cursor = null; cursorB = null },
                FKey("항목선택", Icons.Outlined.Checklist) { picker = true },
                FKey("저장데이터", Icons.Outlined.FolderOpen) { recDlg = true },
            ),
            listOfNotNull(
                if (twoColOk) FKey(if (twoCol) "한 단으로" else "전체보기(두 단)", Icons.Outlined.Splitscreen, selected = twoCol) { twoCol = !twoCol } else null,
                FKey(if (diagRunning) "센서 진단 중…" else "센서 진단(10초)", Icons.Outlined.Insights, enabled = !diagRunning) { runDiag() },
                FKey("시점 표시", Icons.Outlined.Flag) { markers += (cursor ?: now); if (recording) markPending = true; dev.semanti.scan.FieldLog.event("마커", "센서데이터"); Ui.snack("지금 시점을 표시했어요. 그래프에 세로줄로 보여요" + if (recording) ". 녹화 파일에도 남아요" else "") },
                // 두 지점은 그래프에서만 고를 수 있어서 표를 보고 있으면 그래프로 바꿔 줘요
                FKey("A·B 커서(두 지점 비교)", null, selected = abMode) { abMode = !abMode; cursorB = null; if (abMode) { if (view < 2) view = 2; Ui.snack("그래프에서 견줄 두 곳을 차례로 누르세요") } },
                FKey("위글 테스트", null, selected = wiggle) { wiggleDlg = true },
                *listOf(30 to "30초", 60 to "1분", 300 to "5분").map { (s, n) -> FKey("그래프 시간 $n", null, selected = windowS == s) { windowS = s; Ui.snack("그래프와 최소·최대에 최근 ${n}을 보여 줘요") } }.toTypedArray(),
                FKey(if (multi) "엔진 데이터만 보기" else "멀티 데이터(다른 제어기 같이)", null, selected = multi) { Ui.setMulti(!multi) },
            ) + if (dev.semanti.scan.core.heavy.Volts.truck) emptyList() else listOf(FKey("강제구동", Icons.Outlined.PowerSettingsNew) { jump("actuator") }, FKey("부가기능", Icons.Outlined.Build) { jump("special") }),
        )
    }

    }
    if (picker) {
        val tmp = remember { mutableStateListOf<String>().apply { addAll(selected) } }
        var q by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { picker = false }, properties = STAY,
            title = { Text("항목 고르기 (${tmp.size})") },
            text = {
                Column {
                    OutlinedTextField(q, { q = it }, placeholder = { Text("검색 (예: 온도, 산소). 제조사 항목은 검색하면 나와요") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyColumn(Modifier.heightIn(max = 440.dp)) {
                        val alive = AppGraph.signalAlive.value
                        val all = supported.map { Item(it.key, it.name, it.unit, from(it)) } + customs.map { Item(it.key, it.name, it.unit, it.header.ifBlank { "OBD" }) } +
                            Maker.all().filter { (k, v) -> k in tmp || (q.isNotBlank() && (alive == null || v.first.key in alive)) }.keys.mapNotNull { itemOf(it) }
                        items(all.filter { q.isBlank() || Pids.matches(q, it.name, it.key, it.unit) }, key = { it.key }) { d ->
                            Row(Modifier.fillMaxWidth().clickable { if (d.key in tmp) tmp.remove(d.key) else tmp.add(d.key) }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = d.key in tmp, onCheckedChange = { c -> if (c) tmp.add(d.key) else tmp.remove(d.key) })
                                Text(d.name + (if (d.unit.isBlank()) "" else " (${d.unit})") + if (d.key[1] == ':') " · ${d.system}" else "", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selected = tmp.toList(); group = null; picker = false }) { Text("적용") } },
            dismissButton = { TextButton(onClick = { picker = false }) { Text("취소") } })
    }
    if (saveGroup) {
        var n by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { saveGroup = false }, properties = STAY, title = { Text("사용자 그룹 저장") },
            text = { OutlinedTextField(n, { n = it.take(16) }, label = { Text("그룹 이름 (예: 변속 충격)") }, singleLine = true) },
            confirmButton = { TextButton(enabled = n.isNotBlank(), onClick = { userGroups = userGroups.filter { it.first != n } + (n to selected); saveGroups(userGroups); group = "u:$n"; saveGroup = false }) { Text("저장") } },
            dismissButton = { TextButton(onClick = { saveGroup = false }) { Text("취소") } })
    }
    if (manageGroups) AlertDialog(onDismissRequest = { manageGroups = false }, title = { Text("사용자 그룹 관리") },
        text = {
            Column {
                if (userGroups.isEmpty()) Text("저장한 그룹이 없어요. 위쪽 묶음 이름을 눌러 '지금 항목을 사용자 그룹으로 저장'을 고르세요")
                userGroups.forEachIndexed { i, (n, keys) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("$n (${keys.size}개)", Modifier.weight(1f))
                        TextButton(enabled = i > 0, onClick = { userGroups = userGroups.toMutableList().apply { add(i - 1, removeAt(i)) }; saveGroups(userGroups) }) { Text("위로") }
                        TextButton(onClick = { userGroups = userGroups.filterIndexed { j, _ -> j != i }; saveGroups(userGroups) }) { Text("삭제") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { manageGroups = false }) { Text("닫기") } })
    if (wiggleDlg) {
        val tmp = remember { mutableStateMapOf<String, Pair<String, String>>().apply { items.forEach { put(it.key, (limits[it.key]?.min?.toString() ?: "") to (limits[it.key]?.max?.toString() ?: "")) } } }
        AlertDialog(onDismissRequest = { wiggleDlg = false }, properties = STAY, title = { Text("위글 테스트") },
            text = {
                Column(Modifier.heightIn(max = 480.dp)) {
                    Text("배선·커넥터를 흔들면서 값이 튀는지 봐요. 기준을 벗어나면 소리와 진동으로 알려요(무음이면 안 들려요). 단위는 원래 단위예요.", style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(holeOnly, { holeOnly = it }); Text("벗어난 구간만 따로 보기") }
                    LazyColumn {
                        items(items, key = { it.key }) { it0 ->
                            val (mn, mx) = tmp[it0.key] ?: ("" to "")
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("${it0.name}", Modifier.weight(1f), maxLines = 2, style = MaterialTheme.typography.bodySmall)
                                OutlinedTextField(mn, { v -> tmp[it0.key] = v to mx }, label = { Text("최소") }, singleLine = true, modifier = Modifier.width(col(84)))
                                OutlinedTextField(mx, { v -> tmp[it0.key] = mn to v }, label = { Text("최대") }, singleLine = true, modifier = Modifier.width(col(84)))
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = {
                limits.clear(); tmp.forEach { (k, p) -> val l = Wiggle.Limit(p.first.toDoubleOrNull(), p.second.toDoubleOrNull()); if (l.min != null || l.max != null) limits[k] = l }
                wiggle = limits.isNotEmpty(); wiggleDlg = false
            }) { Text(if (tmp.values.any { it.first.isNotBlank() || it.second.isNotBlank() }) "켜기" else "적용") } },
            dismissButton = { TextButton(onClick = { wiggle = false; limits.clear(); wiggleDlg = false }) { Text("끄기") } })
    }
    if (recDlg) {
        var files by remember { mutableStateOf(recDir.listFiles()?.filter { it.extension == "csv" }?.sortedByDescending { it.lastModified() }.orEmpty()) }
        AlertDialog(onDismissRequest = { recDlg = false }, title = { Text("저장데이터 분석") },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    if (files.isEmpty()) item { Text("녹화한 기록이 없어요. 아래 '기록'을 누르고, 끝나면 '기록 정지'를 누르면 저장돼요.") }
                    items(files, key = { it.name }) { f ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(f.nameWithoutExtension, Modifier.weight(1f).clickable { recDlg = false; loadCsv(f.readLines().filter { it.isNotBlank() }, f.nameWithoutExtension) })
                            TextButton(onClick = { f.delete(); files = files - f }) { Text("삭제") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { recDlg = false; loader.launch(arrayOf("text/*", "text/csv", "application/octet-stream")) }) { Text("다른 파일 열기") } },
            dismissButton = { TextButton(onClick = { recDlg = false }) { Text("닫기") } })
    }
}

private const val ALL_ITEMS = "전체 항목"

/** 표 머리글. compact(폰·두 단)면 최소·최대 칸은 빼요 */
@Composable
private fun DataHead(compact: Boolean) { if (!stackRows) TableHead {
    HeadCell("", Modifier.width(40.dp)); HeadCell("센서명", Modifier.weight(1f)); HeadCell("센서값", Modifier.width(col(84)), androidx.compose.ui.text.style.TextAlign.End); HeadCell("단위", Modifier.width(col(60)).padding(start = 8.dp))
    if (!compact) { HeadCell("최소", Modifier.width(col(72)), androidx.compose.ui.text.style.TextAlign.End); HeadCell("최대", Modifier.width(col(72)), androidx.compose.ui.text.style.TextAlign.End); HeadCell("기준", Modifier.width(col(96)), androidx.compose.ui.text.style.TextAlign.End) }
} }

/** 센서데이터 한 줄: 고르기 칸 · 센서명 · 값 · 단위(누르면 변경) · 최소 · 최대 · 기준. bar 면 이름 칸 뒤에 막대 */
@Composable
private fun DataRow(i: Int, s: ChartSeries, t: Long, windowMs: Long, live: Boolean, pinned: Boolean, limit: Wiggle.Limit?, vBase: Double?, baseUnit: String, bar: Boolean, compact: Boolean, onPin: () -> Unit, onUnit: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val v = valueAt(s.points, t)
    // 이 항목만 답이 끊겼으면 마지막 값을 지금 값처럼 보여 주지 않아요
    val stale = live && s.points.isNotEmpty() && t - s.points.last().first > 30_000
    val st = Stats.of(slice(s.points, t - windowMs, t).map { it.second })
    val ref = dev.semanti.scan.core.obd.RefRanges.current[s.key]
    val out = (limit != null && vBase != null && limit.outside(vBase)) || (ref != null && vBase != null && dev.semanti.scan.core.obd.RefRanges.status(vBase, ref) != 0)
    val end = androidx.compose.ui.text.style.TextAlign.End
    TableRow(i, selected = pinned, onClick = onPin) {
        Box(Modifier.width(40.dp)) { Icon(if (pinned) Icons.Filled.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, if (pinned) "고름" else "고르기", tint = if (pinned) cs.primary else cs.onSurfaceVariant) }
        val label = v?.let { Pids.find(s.key)?.label(it) }; val many = Units.options(baseUnit).size > 1; val stack = stackRows
        Box(Modifier.weight(1f).heightIn(min = 32.dp), contentAlignment = Alignment.CenterStart) {
            if (bar) {
                val lo = ref?.min ?: st?.min ?: 0.0; val hi = ref?.max ?: st?.max ?: 1.0
                val pad = (hi - lo).takeIf { it > 1e-9 }?.times(if (ref != null) 0.5 else 0.0) ?: 0.5
                val frac = v?.let { ((it - lo + pad) / (hi - lo + 2 * pad).coerceAtLeast(1e-9)).toFloat().coerceIn(0.01f, 1f) } ?: 0f
                // 값이 1초에 열 번 넘게 와도 막대는 이어서 움직여요. 그리는 단계에서만 바뀌어서 줄을 다시 짜지 않아요
                val w = animateFloatAsState(frac, tween(120, easing = LinearEasing), label = "bar"); val shade by animateColorAsState(if (out) cs.errorContainer else cs.secondaryContainer, tween(150), label = "barColor")
                Box(Modifier.matchParentSize().clip(MaterialTheme.shapes.extraSmall).drawBehind { drawRoundRect(shade, size = Size(size.width * w.value, size.height), cornerRadius = CornerRadius(4.dp.toPx())) })
            }
            Column(Modifier.padding(start = if (bar) 8.dp else 0.dp)) {
                Text(s.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = if (pinned) FontWeight.Medium else null)
                if (stale) Text("새 값이 안 와요 · ${(t - s.points.last().first) / 1000}초 전 값", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                if (stack) Row(verticalAlignment = Alignment.CenterVertically) { Text(label ?: v?.let { fmt(it) } ?: "–", style = MaterialTheme.typography.titleMedium, color = if (stale) cs.outline else if (out) cs.error else androidx.compose.ui.graphics.Color.Unspecified, maxLines = 1)
                    if (label == null) Text(s.unit, Modifier.then(if (many) Modifier.clickable(onClick = onUnit) else Modifier).padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = if (many) cs.primary else cs.onSurfaceVariant, maxLines = 1) }
            }
        }
        if (stack) return@TableRow
        if (label != null) Text(label, Modifier.width(col(144)).padding(start = 8.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        else { Text(v?.let { fmt(it) } ?: "–", Modifier.width(col(84)), style = MaterialTheme.typography.titleMedium, color = if (stale) cs.outline else if (out) cs.error else androidx.compose.ui.graphics.Color.Unspecified, textAlign = end, maxLines = 1)
        Text(s.unit, Modifier.width(col(60)).then(if (many) Modifier.clickable(onClick = onUnit) else Modifier).padding(start = 8.dp, top = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.bodySmall, color = if (many) cs.primary else cs.onSurfaceVariant, maxLines = 1) }
        if (!compact) {
            if (label != null) { androidx.compose.foundation.layout.Spacer(Modifier.width(col(240))); return@TableRow }
            Text(st?.let { fmt(it.min) } ?: "–", Modifier.width(col(72)), style = MaterialTheme.typography.bodySmall, textAlign = end, maxLines = 1)
            Text(st?.let { fmt(it.max) } ?: "–", Modifier.width(col(72)), style = MaterialTheme.typography.bodySmall, textAlign = end, maxLines = 1)
            Text(ref?.takeIf { baseUnit == s.unit }?.let { "${fmt(it.min)}~${fmt(it.max)}" } ?: "", Modifier.width(col(96)), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, textAlign = end, maxLines = 1)
        }
    }
}

@Composable
private fun ValueHeader(s: ChartSeries, t: Long, windowMs: Long) {
    val win = slice(s.points, t - windowMs, t).map { it.second }
    val st = Stats.of(win)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(s.color))
        Spacer(Modifier.width(8.dp))
        Text(s.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(valueAt(s.points, t)?.let { fmt(it) } ?: "–", style = MaterialTheme.typography.titleLarge)
        Text(" ${s.unit}", style = MaterialTheme.typography.bodyMedium)
    }
    st?.let { Text("최소 ${fmt(it.min)} · 평균 ${fmt(it.avg)} · 최대 ${fmt(it.max)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
private fun ValueTile(s: ChartSeries, t: Long, windowMs: Long, compact: Boolean = false) {
    Panel {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            ValueHeader(s, t, windowMs)
            dev.semanti.scan.core.obd.RefRanges.current[s.key]?.let { r ->
                val v = s.points.lastOrNull { it.first <= t }?.second
                val st = v?.let { dev.semanti.scan.core.obd.RefRanges.status(it, r) } ?: 0
                Text((if (st == 0) "기준 " else if (st < 0) "기준보다 낮음 · " else "기준보다 높음 · ") + "${fmt(r.min)}~${fmt(r.max)} (${r.note})",
                    style = MaterialTheme.typography.bodySmall, color = if (st == 0) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
            if (!compact) Sparkline(slice(s.points, t - windowMs, t).map { it.second }, Modifier.fillMaxWidth().height(36.dp), s.color)
        }
    }
}

@Composable
fun DiagnosisCard(list: List<SensorDiagnosis.Finding>, size: Modifier = Modifier, onClose: () -> Unit) {
    Panel(Modifier.padding(horizontal = EDGE, vertical = 8.dp)) {
        Column(size.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("센서 진단 결과", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("닫기") }
            }
            list.sortedBy { if (it.item == "진단 기준") -1 else listOf(SensorDiagnosis.Level.BAD, SensorDiagnosis.Level.WARN, SensorDiagnosis.Level.INFO, SensorDiagnosis.Level.OK).indexOf(it.level) }.forEach { f ->
                Row(verticalAlignment = Alignment.Top) {
                    Text(f.level.label, color = when (f.level) { SensorDiagnosis.Level.BAD -> MaterialTheme.colorScheme.error; SensorDiagnosis.Level.WARN -> MaterialTheme.colorScheme.tertiary; SensorDiagnosis.Level.OK -> MaterialTheme.colorScheme.ok; else -> MaterialTheme.colorScheme.onSurfaceVariant },
                        fontWeight = FontWeight.Medium, modifier = Modifier.width(col(44)))
                    Column(Modifier.weight(1f)) {
                        Text(f.item + " · " + f.detail, style = MaterialTheme.typography.bodyMedium)
                        Text(f.evidence, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Text("엔진 종류에 맞춘 일반 기준이에요. 정비지침서 기준값이 있으면 그쪽이 우선이에요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun fmt(v: Double) = if (kotlin.math.abs(v) >= 100) "%.0f".format(v) else "%.1f".format(v)
