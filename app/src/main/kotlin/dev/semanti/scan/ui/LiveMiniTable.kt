package dev.semanti.scan.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
                Box(Modifier.padding(end = 8.dp)) { DropButton(preset) { menu = true } }
                DropdownMenu(menu, { menu = false }) { Pids.presetNames(EngineKind.current).forEach { p -> DropdownMenuItem(text = { Text(p) }, onClick = { preset = p; menu = false }) } }
            }
        }
        // 좁은 폰은 이름이 잘리지 않게 값과 단위만. 최소·최대는 센서데이터 진단 화면에 있어요
        val wide = !narrowWindow && !(shortWindow && twoPane)
        TableHead { HeadCell("센서명", Modifier.weight(1f)); HeadCell("센서값", Modifier.width(if (wide) col(76) else col(112)), TextAlign.End)
            if (wide) { HeadCell("단위", Modifier.width(col(56)).padding(start = 8.dp)); HeadCell("최소", Modifier.width(col(60)), TextAlign.End); HeadCell("최대", Modifier.width(col(60)), TextAlign.End) } }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(defs.size) { i ->
                val d = defs[i]; val v = vals[d.key]; val word = v?.let { d.label(it.first) }
                TableRow(i, minHeight = 40.dp) {
                    Text(d.name, Modifier.weight(1f).padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text((word ?: f(v?.first)) + if (wide || word != null || v == null) "" else " ${d.unit}", Modifier.width(if (wide) col(76) else col(112)), fontWeight = FontWeight.Medium, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (wide) {
                        Text(d.unit, Modifier.width(col(56)).padding(start = 8.dp), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        Text(f(v?.second), Modifier.width(col(60)), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End, maxLines = 1)
                        Text(f(v?.third), Modifier.width(col(60)), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** 값을 보면서 하는 작업: 위에 센서데이터, 아래에 할 일. 휴대전화를 눕히면 왼쪽과 오른쪽으로 나눠요 */
@Composable
fun WithLive(show: Boolean, modifier: Modifier = Modifier, body: @Composable (Modifier) -> Unit) = BoxWithConstraints(modifier) {
    val h = maxHeight * 0.42f; val w = maxWidth * 0.44f; val tight = maxWidth * 0.55f < 480.dp
    if (twoPane && shortWindow) Row(Modifier.fillMaxSize()) {
        // 접히는 동안에는 아직 좁으니 다 접힌 다음에 넓은 표로 바꿔요
        val fold = remember { MutableTransitionState(show) }.apply { targetState = show }
        AnimatedVisibility(fold, enter = Motion.openSide, exit = Motion.closeSide) { Row { LiveMiniTable(Modifier.width(w).fillMaxHeight()); VerticalDivider() } }
        CompositionLocalProvider(LocalTight provides ((show || fold.currentState) && tight)) { body(Modifier.weight(1f).fillMaxHeight()) }
    } else Column(Modifier.fillMaxSize()) {
        Reveal(show) { Column { LiveMiniTable(Modifier.height(h).fillMaxWidth()); HorizontalDivider() } }
        body(Modifier.weight(1f).fillMaxWidth())
    }
}
