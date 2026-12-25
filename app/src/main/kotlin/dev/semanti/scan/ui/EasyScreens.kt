package dev.semanti.scan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BluetoothDisabled
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.Handyman
import androidx.compose.material.icons.outlined.Healing
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.QuestionAnswer
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.DiagRunner
import dev.semanti.scan.core.diag.Plain
import dev.semanti.scan.core.diag.Plain.Urgency
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/*
 * 일반인용 첫 화면과 쓰는 방식 고르기. 진단은 전문가용과 똑같이 하고, 보여 주는 말과 할 수 있는 일만 달라요.
 */

/** 일반인용 화면의 이름 */
fun easyTitle(p: Place): String = when (p.tab) {
    Tab.HOME -> if (p.step == Step.MENU) "Semanti Scan" else "전문가용 기능"
    Tab.LIVE -> "지금 상태"
    Tab.AI -> "내 차 점검"
    Tab.SETTINGS -> settingsTitle(p.tool)
    Tab.TOOLS -> when (p.tool?.substringBefore(':')) { "battery" -> "배터리 점검"; "trip" -> "달리며 지켜보기"; "obd" -> "정기검사 미리 보기"; "recall" -> "리콜 확인"; "history" -> "지난 점검"; else -> if (p.proOnly) "전문가용 기능" else toolTitle(p.tool ?: "") }
}

// ─────────── 쓰는 방식 고르기 ───────────

/** 처음 한 번: 누가 쓰는지. 고르기 전에는 닫히지 않고, 환경설정에서 언제든 바꿔요 */
@Composable
fun ModeDialog(onPicked: () -> Unit) {
    val mode by Ui.mode.collectAsStateWithLifecycle(); if (mode != null) return
    AlertDialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false), title = { Text("어떻게 쓰실 거예요?") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Mode.entries.forEach { m -> OutlinedCard(onClick = { Ui.setMode(m); onPicked() }, Modifier.fillMaxWidth()) { Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(m.icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(m.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface); Text(m.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } } }
            Text("환경설정에서 언제든 바꿀 수 있어요. 차와 기록은 그대로예요.", style = MaterialTheme.typography.bodyMedium)
        } }, confirmButton = {})
}

/** 환경설정의 '쓰는 방식' */
@Composable
internal fun ModePane() = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
    val mode by Ui.mode.collectAsStateWithLifecycle()
    Mode.entries.forEachIndexed { i, m -> TableRow(i, selected = m == mode, minHeight = 88.dp, onClick = { Ui.setMode(m) }) {
        RadioButton(m == mode, null)
        Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(m.title, style = MaterialTheme.typography.titleMedium); Text(m.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    } }
    Note("진단은 두 방식이 똑같이 해요. 보여 주는 말과 할 수 있는 일만 달라요. 일반인용에서는 차에 명령을 보내는 기능을 숨기고, AI 도 쉬운 말로 답해요.")
}

/** 일반인용에서 전문가용 화면으로 온 때(알림이나 AI 답의 단추로) */
@Composable
internal fun ProGate() = ToolPage(keys = listOf(FKey("전문가용으로", Icons.Outlined.Handyman, main = true) { toPro() }, FKey("내 차 점검", Icons.Outlined.FactCheck) { Ui.openAi() })) {
    EmptyBody("전문가용에만 있는 화면이에요", "차에 명령을 보내거나 정비 지식이 있어야 읽을 수 있어요. 필요하면 전문가용으로 바꿔 쓰고, 환경설정에서 되돌릴 수 있어요")
}
private fun toPro() { Ui.setMode(Mode.PRO); Ui.snack("전문가용으로 바꿨어요. 환경설정 › 쓰는 방식에서 되돌릴 수 있어요") }

/** 지금 보는 결과가 데모 차량의 것인지 */
internal val DemoResult get() = AppGraph.settings.adapterType == dev.semanti.scan.AdapterType.DEMO

/** 통신 연결 화면 위쪽: 처음 꽂는 사람에게 순서를 알려 줘요 */
@Composable
internal fun EasyLinkHelp() = Panel(Modifier.fillMaxWidth().padding(horizontal = EDGE, vertical = 8.dp)) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text("처음이면 이 순서대로 하세요", style = MaterialTheme.typography.titleMedium)
    listOf("운전석 무릎 위쪽, 핸들 아래에 있는 네모난 단자에 진단기를 꽂아요.", "키를 켜거나 시동을 걸어요.", "블루투스 진단기는 아래 '블루투스 설정'에서 먼저 등록해요. 비밀번호는 보통 1234나 0000이에요.", "여기로 돌아와 목록에서 고르고 '통신 연결'을 눌러요. 목록에 없으면 '블루투스 LE'를 골라 찾아 보세요.")
        .forEachIndexed { i, t -> Row { Text("${i + 1}", Modifier.width(24.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary); Text(t, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge) } }
} }

// ─────────── 급한 정도 ───────────

/** 급한 정도의 색(바탕, 글자)과 그림. 빨강은 타지 말아야 할 때만 써요 */
internal class Look(val bg: Color, val fg: Color, val icon: ImageVector)
@Composable
internal fun lookOf(u: Urgency): Look = MaterialTheme.colorScheme.let { cs -> when (u) {
    Urgency.STOP -> Look(cs.error, cs.onError, Icons.Outlined.ErrorOutline)
    Urgency.SOON -> Look(cs.tertiaryContainer, cs.onTertiaryContainer, Icons.Outlined.WarningAmber)
    Urgency.CHECK -> Look(cs.tertiaryContainer, cs.onTertiaryContainer, Icons.Outlined.Handyman)
    Urgency.OK, Urgency.CLEAR -> Look(cs.okContainer, cs.onOkContainer, Icons.Outlined.CheckCircle)
    Urgency.UNKNOWN -> Look(cs.surfaceContainerHigh, cs.onSurface, Icons.Outlined.HelpOutline)
} }
@Composable
internal fun UrgencyTag(u: Urgency, modifier: Modifier = Modifier) { val l = lookOf(u); Tag(u.short, l.bg, l.fg, modifier) }

/** 결과를 한눈에: 그림 · 큰 제목 · 까닭 */
@Composable
internal fun StatusCard(u: Urgency, title: String, text: String, modifier: Modifier = Modifier, more: @Composable ColumnScope.() -> Unit = {}) { val l = lookOf(u)
    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = l.bg, contentColor = l.fg)) { Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Icon(l.icon, null, Modifier.size(32.dp)); Text(title, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.headlineSmall) }
        if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodyLarge)
        more()
    } }
}

internal val DAY = SimpleDateFormat("M월 d일 HH:mm", Locale.KOREA)

// ─────────── 첫 화면 ───────────

private class E(val title: String, val text: String, val icon: ImageVector, val go: () -> Unit)

/** 일반인용 첫 화면: 큰 '내 차 점검' 하나와 할 수 있는 일들 */
@Composable
fun EasyHome(activity: MainActivity) {
    val scope = rememberCoroutineScope(); val c by AppGraph.conn.collectAsStateWithLifecycle(); val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    val tesla = dev.semanti.scan.core.tesla.TeslaCars.isTesla(veh); val ev = DiagRunner.kindOf(veh) == dev.semanti.scan.core.obd.EngineKind.EV
    val items = listOfNotNull(
        E("증상으로 찾기", if (ev) "충전, 소리, 떨림, 거리" else "시동, 소리, 떨림, 연기", Icons.Outlined.Healing) { easySymptoms() },
        E("배터리 점검", if (tesla) "충전량과 배터리 상태" else "시동 걸 힘과 충전", Icons.Outlined.BatteryChargingFull) { Ui.openTool("battery") }.takeIf { tesla || !ev },   // 시동을 거는 순간을 재는 시험이라 다른 전기차에는 맞지 않아요
        E("지금 상태", if (ev) "배터리와 온도" else "온도, 충전, 남은 기름", Icons.Outlined.Speed) { Ui.openLive() },
        E("달리며 지켜보기", "이상한 순간을 잡아요", Icons.Outlined.Route) { Ui.openTool("trip") }.takeIf { !tesla },
        E("정기검사 미리 보기", "붙을 수 있을지 봐요", Icons.Outlined.FactCheck) { Ui.openTool("obd:0") }.takeIf { !tesla && !ev },
        E("리콜 확인", "무상수리 대상인지", Icons.Outlined.ReportProblem) { Ui.openTool("recall") },
        E("지난 점검", "그동안 본 결과", Icons.Outlined.History) { Ui.openTool("history") },
        E("물어보기", "이대로 타도 돼요?", Icons.Outlined.QuestionAnswer) { Ui.openAi() },
    )
    val wide = twoPane; val cols = 2
    val grid: @Composable () -> Unit = { TileGrid(items, cols) { e, m -> EasyTile(e, m) } }
    Column(Modifier.fillMaxSize()) {
        val gap = if (shortWindow) 8.dp else 16.dp
        if (wide) Row(Modifier.weight(1f).fillMaxWidth().padding(horizontal = EDGE), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = gap)) { HomeNotices(); CheckCard(Modifier.padding(top = gap)) }
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = gap)) { grid() }
        } else Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = EDGE).padding(bottom = gap)) { HomeNotices(); CheckCard(Modifier.padding(vertical = gap)); grid() }
        FunctionKeys(listOf(
            FKey("차종 선택", Icons.Outlined.DirectionsCar) { Ui.selectVehicle.value = true },
            if (tesla && !c.connected) FKey("차 연결", Icons.Outlined.Bluetooth, enabled = c.busy == null) { Ui.openTool("tesla:0") }
            else if (c.connected) FKey("연결 끊기", Icons.Outlined.BluetoothDisabled) { scope.launch(Dispatchers.IO) { AppGraph.disconnect() } }
            else FKey(if (c.busy != null) "연결 중" else "차 연결", Icons.Outlined.Bluetooth, enabled = c.busy == null) { scope.launch(Dispatchers.IO) { AppGraph.connect(false) } },
            FKey("환경설정", Icons.Outlined.Settings) { Ui.openSettings() },
            FKey("전문가용", Icons.Outlined.Handyman) { toPro() },
        ))
    }
}

/** 증상 고르기부터: 보고 있던 결과는 지난 점검에 남아 있어요 */
internal fun easySymptoms() { if (DiagRunner.state.value.phase == DiagRunner.Phase.RESULT) DiagRunner.reset(); Ui.openAi() }

@Composable
private fun EasyTile(e: E, modifier: Modifier) { val cs = MaterialTheme.colorScheme; val ty = MaterialTheme.typography
    Card(e.go, modifier.fillMaxHeight().heightIn(min = if (shortWindow) 88.dp else 104.dp), colors = CardDefaults.cardColors(containerColor = cs.surfaceContainer, contentColor = cs.onSurface)) {
        Column(Modifier.fillMaxSize().padding(if (narrowWindow) 12.dp else 16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Icon(e.icon, null, tint = cs.primary)
            Column(Modifier.padding(top = 8.dp)) { Text(e.title, style = if (narrowWindow) ty.titleSmall else ty.titleMedium); Text(e.text, style = ty.bodySmall, color = cs.onSurfaceVariant) }
        }
    }
}

/** 제일 큰 단추: 아직 안 했으면 점검 시작, 했으면 마지막 결과 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CheckCard(modifier: Modifier) {
    val st by DiagRunner.state.collectAsStateWithLifecycle(); val log by DiagRunner.log.collectAsStateWithLifecycle(); val veh by AppGraph.currentVehicle.collectAsStateWithLifecycle(); val cs = MaterialTheme.colorScheme
    val go = { DiagRunner.start(); Ui.openAi() }
    val r = remember(st.session, st.phase) { st.session?.takeIf { st.phase == DiagRunner.Phase.RESULT }?.let { Plain.default.report(it) } }
    when {
        st.phase == DiagRunner.Phase.READING -> Card(onClick = { Ui.openAi() }, modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = cs.primaryContainer, contentColor = cs.onPrimaryContainer)) { Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("차를 읽고 있어요", style = MaterialTheme.typography.headlineSmall); LinearProgressIndicator(Modifier.fillMaxWidth(), color = LocalContentColor.current, trackColor = LocalContentColor.current.copy(alpha = 0.24f)); Text("누르면 어디까지 했는지 보여요", style = MaterialTheme.typography.bodyLarge) } }
        r != null -> StatusCard(r.urgency, (if (DemoResult) "데모 차량: " else "") + r.title, r.cards.firstOrNull()?.let { it.title + (if (r.cards.size > 1) " 외 ${r.cards.size - 1}가지" else "") } ?: r.text, modifier) {
            val fg = LocalContentColor.current
            Text("${DAY.format(Date(st.id))}에 본 결과예요", style = MaterialTheme.typography.bodyMedium, color = fg.copy(alpha = 0.8f))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { Ui.openAi() }, colors = ButtonDefaults.buttonColors(containerColor = fg, contentColor = lookOf(r.urgency).bg)) { Text("결과 보기") }
                TextButton(onClick = go, colors = ButtonDefaults.textButtonColors(contentColor = fg)) { Text("다시 점검") }
            }
        }
        // 진단기를 고르기 전에는 데모 차량으로 연결돼요. 남의 차 결과를 내 차로 알지 않게 먼저 고르게 해요
        AppGraph.settings.adapterType == dev.semanti.scan.AdapterType.DEMO -> Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = cs.primaryContainer, contentColor = cs.onPrimaryContainer)) { Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Outlined.FactCheck, null, Modifier.size(32.dp)); Text("내 차 점검", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.headlineSmall) }
            Text("차에 꽂은 진단기를 먼저 골라 주세요. 진단기가 없으면 데모 차량으로 둘러볼 수 있어요.", style = MaterialTheme.typography.bodyLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { Ui.openSettings("link") }, colors = ButtonDefaults.buttonColors(containerColor = cs.onPrimaryContainer, contentColor = cs.primaryContainer)) { Text("진단기 고르기") }
                TextButton(onClick = go, colors = ButtonDefaults.textButtonColors(contentColor = cs.onPrimaryContainer)) { Text("데모로 둘러보기") }
            }
        } }
        else -> Card(onClick = go, modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = cs.primaryContainer, contentColor = cs.onPrimaryContainer)) { Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Outlined.FactCheck, null, Modifier.size(32.dp)); Text("내 차 점검", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.headlineSmall) }
            Text("누르면 차 전체를 읽고, 지금 타도 되는지부터 알려 드려요. 1~2분쯤 걸려요.", style = MaterialTheme.typography.bodyLarge)
            // 이 차를 전에 본 적이 있으면 그때 결과를 한 줄로
            val last = remember(log, veh) { veh?.let { v -> log.firstOrNull { m -> m["car"]?.toString()?.startsWith(v.title) == true } }?.let { Plain.default.past(it) } }
            last?.let { Text("지난 점검 ${DAY.format(Date(it.id))} · ${it.title}", style = MaterialTheme.typography.bodyMedium, color = LocalContentColor.current.copy(alpha = 0.8f)) }
        } }
    }
}
