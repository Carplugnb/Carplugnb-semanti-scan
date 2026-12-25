package dev.semanti.scan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.DiagRunner
import dev.semanti.scan.TripRunner
import dev.semanti.scan.Voice
import dev.semanti.scan.core.diag.TripEvent
import dev.semanti.scan.core.obd.Pids
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 시운전 감시: 켜 두고 달리면 이상한 순간을 앱이 잡아 앞뒤 몇 초를 남겨요. 잡은 것은 AI 진단의 근거가 돼요 */
@Composable
fun TripScreen() {
    val last by TripRunner.state.collectAsStateWithLifecycle(); val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle(); val conn by AppGraph.conn.collectAsStateWithLifecycle()
    val here = remember(veh, conn.vin, conn.brand, conn.modelYear) { TripRunner.carName() }; val st = if (last.running || last.car == here || last.car.isBlank()) last else TripRunner.State()
    val past by TripRunner.past.collectAsStateWithLifecycle()
    var voice by remember { mutableStateOf(AppGraph.settings.tripVoice == "1") }
    val shown = if (st.running || st.ended) st.events else emptyList()
    ToolPage(keys = listOf(
        if (st.running) FKey("끝내기", Icons.Outlined.Stop, danger = true) { TripRunner.finish() } else FKey(if (Ui.easy) (if (st.ended) "다시 지켜보기" else "지켜보기 시작") else if (st.ended) "다시 감시" else "감시 시작", Icons.Outlined.PlayArrow, main = shown.isEmpty()) { TripRunner.start() },
        FKey(if (voice) "말로 알림 켬" else "말로 알림 끔", if (voice) Icons.AutoMirrored.Outlined.VolumeUp else Icons.AutoMirrored.Outlined.VolumeOff, selected = voice) { voice = !voice; AppGraph.settings.tripVoice = if (voice) "1" else "0"; if (voice) Voice.say("이상이 생기거나 다음에 할 일이 있으면 이렇게 말해 줄게요") else Voice.hush() },
        // 이상을 잡고 끝났으면 다음 할 일은 원인 찾기예요
        FKey(if (Ui.easy) "원인 찾기" else "AI 진단", Icons.Outlined.SmartToy, main = !st.running && shown.isNotEmpty(), enabled = !st.running) { DiagRunner.start(); Ui.openAi() },
    )) {
        if (!st.running && !st.ended && st.error == null) if (Ui.easy) EmptyBody("'지켜보기 시작'을 누르고 평소처럼 달리세요", "달리는 동안 앱이 차를 지켜보다가 이상한 순간을 잡아 둬요. 화면은 볼 필요가 없어요. 이상이 생기면 말로 알려 드려요. 값을 읽기만 하고 차를 바꾸지 않아요") else EmptyBody("'감시 시작'을 누르고 평소처럼 달리세요", "신호가 순간 끊기거나, 힘을 쓸 때 연료·과급이 모자라거나, 실화·과열·충전 이상이 생기면 앱이 그 순간을 잡아 둬요. 달리는 동안에는 화면을 가리고, 멈추면 다시 보여요.")
        if (st.running || st.ended) Now(st)
        StatusLine(st.waiting, st.error)
        if (shown.isNotEmpty()) Events("잡은 이상 ${shown.size}", shown)
        else if (st.ended) Note(if (st.covered.all { it.second }) "잡은 이상이 없어요. 여러 상황에서 달려 봤으니 달리는 중의 고장은 아닐 가능성이 커요." else "잡은 이상이 없어요. 아직 안 해 본 상황(${st.covered.filter { !it.second }.joinToString("·") { easySpot(it.first) }})이 있어서 이상이 없다고 말하기는 일러요.")
        if (!st.running) { val old = if (st.ended) past.drop(1) else past
            if (old.isNotEmpty()) { PaneTitle(if (Ui.easy) "지난번에 지켜본 것" else "지난 시운전"); old.forEach { Old(it) } } }
    }
}

/** 잡은 이상의 이름. 일반인용은 쉬운 말로 */
private fun easyTrip(e: TripEvent) = if (Ui.easy) dev.semanti.scan.core.diag.Plain.default.trip(e.kind, e.title) else e.title
private fun easySpot(name: String) = if (Ui.easy && name == "공회전") "서 있기" else name
private fun easyWhen(cond: String) = Regex("(\\d+)km/h").find(cond)?.groupValues?.get(1)?.toIntOrNull()?.let { if (it < 3) "서 있을 때" else "시속 ${it}km로 달릴 때" } ?: "달리는 동안"

/** 지금 상태와 해 본 상황, 다음에 할 것 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Now(st: TripRunner.State) = Panel(Modifier.fillMaxWidth().padding(horizontal = EDGE)) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (st.running) (if (st.events.isEmpty()) "지켜보고 있어요" else "이상 ${st.events.size}가지를 잡았어요") else if (Ui.easy) "지켜보기를 마쳤어요" else "시운전을 마쳤어요", style = MaterialTheme.typography.headlineSmall, color = if (st.events.any { it.severe }) cs.error else cs.onSurface)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Figure("시간", clock(st.seconds)); Figure("거리", "%.1fkm".format(st.km))
            if (st.running) { st.speed?.let { Figure("속도", "${it}km/h") }; st.rpm?.let { Figure("회전수", "${it}rpm") } }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { st.covered.forEach { (name, done) ->
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(if (done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked, if (done) "해 봤어요" else "아직", Modifier.size(20.dp), tint = if (done) cs.ok else cs.outline); Text(easySpot(name), Modifier.padding(start = 4.dp), style = MaterialTheme.typography.bodyMedium, color = if (done) cs.onSurface else cs.onSurfaceVariant) } } }
        if (st.running && st.covered.isNotEmpty()) Text(dev.semanti.scan.core.diag.Trip.next(st.covered) ?: "볼 것은 다 봤어요. 끝낼 때까지 계속 지켜볼게요", style = MaterialTheme.typography.bodyLarge)
    }
}
@Composable
private fun Figure(name: String, value: String) = Column { Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(value, style = MaterialTheme.typography.titleLarge) }
private fun clock(s: Double): String { val x = s.toInt(); return if (x >= 3600) "%d:%02d:%02d".format(x / 3600, x / 60 % 60, x % 60) else "%d:%02d".format(x / 60, x % 60) }

/** 잡은 이상 표. 누르면 그 앞뒤 몇 초의 그래프가 펼쳐져요 */
@Composable
private fun Events(title: String, list: List<TripEvent>) {
    var open by remember { mutableStateOf<String?>(null) }; val cs = MaterialTheme.colorScheme
    PaneTitle(title)
    list.forEachIndexed { i, e -> androidx.compose.runtime.key(e.kind) { Column {
        TableRow(i, minHeight = 64.dp, onClick = if (Ui.easy) null else ({ open = if (open == e.kind) null else e.kind })) {   // 그래프는 센서 이름을 알아야 읽을 수 있어서 전문가용에만
            Column(Modifier.weight(1f).padding(end = 12.dp, top = 4.dp, bottom = 4.dp)) {
                Text(easyTrip(e), style = MaterialTheme.typography.bodyLarge, fontWeight = if (e.severe) FontWeight.Medium else null, color = if (e.severe) cs.error else cs.onSurface)
                Text(if (Ui.easy) easyWhen(e.cond) else listOf(e.value, e.cond).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
            Column(Modifier.width(col(64)), horizontalAlignment = Alignment.End) { Text(clock(e.at), style = MaterialTheme.typography.labelLarge); if (e.times > 1) Text("${e.times}번", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant) }
        }
        Reveal(open == e.kind) { Clip(e) }
    } } }
}

@Composable
private fun Clip(e: TripEvent) {
    val cs = MaterialTheme.colorScheme; val colors = listOf(cs.primary, cs.tertiary, cs.secondary, cs.error)
    val series = remember(e.clip.size, e.kind) { e.keys.mapIndexedNotNull { i, k -> val p = e.clip.mapNotNull { (t, v) -> v[k]?.let { (t * 1000).toLong() to it } }; val d = Pids.find(k); if (p.size < 2) null else ChartSeries(k, d?.name ?: k, d?.unit ?: "", colors[i % colors.size], p) } }
    Column(Modifier.fillMaxWidth().padding(horizontal = sidePad, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (series.isEmpty()) { Text("그 순간의 값이 남아 있지 않아요", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant); return@Column }
        val a = series.minOf { it.points.first().first }; val b = series.maxOf { it.points.last().first }
        MultiChart(series, b, (b - a).coerceAtLeast(1000), Modifier.fillMaxWidth().height(160.dp))
        series.forEach { s -> Row(verticalAlignment = Alignment.CenterVertically) { Text(s.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = s.color); val lo = s.points.minOf { it.second }; val hi = s.points.maxOf { it.second }
            Text("${num(lo)}~${num(hi)}${s.unit}", style = MaterialTheme.typography.bodyMedium) } }
    }
}
private fun num(v: Double) = if (kotlin.math.abs(v) < 20) "%.1f".format(v) else "%.0f".format(v)

@Composable
private fun Old(s: TripRunner.Saved) {
    var open by remember(s.at) { mutableStateOf(false) }
    val day = remember(s.at) { SimpleDateFormat("M월 d일 HH:mm", Locale.KOREA).format(Date(s.at)) }
    KvRow(0, day, if (s.events.isNotEmpty()) "이상 ${s.events.size}" else if (s.covered.any { it.second }) "잡은 이상 없음" else "판단하기 짧음", note = listOf(s.car, "${clock(s.seconds)} · %.1fkm".format(s.km)).filter { it.isNotBlank() }.joinToString(" · "), onClick = { open = !open })
    Reveal(open) { Column { if (s.events.isEmpty()) Note("해 본 상황: " + s.covered.filter { it.second }.joinToString("·") { easySpot(it.first) }.ifBlank { "거의 없음" }) else Events("잡은 이상", s.events); TextButton(onClick = { TripRunner.delete(s.at) }, Modifier.padding(horizontal = 8.dp)) { Text("이 기록 지우기") } } }
}
