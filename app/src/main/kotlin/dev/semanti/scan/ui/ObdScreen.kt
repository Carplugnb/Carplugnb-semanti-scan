package dev.semanti.scan.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.semanti.scan.AppGraph
import dev.semanti.scan.ScanRunner
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.str
import dev.semanti.scan.core.obd.tidy
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.DtcText
import dev.semanti.scan.core.obd.Emission
import dev.semanti.scan.core.obd.Mode06Names
import dev.semanti.scan.core.obd.Mode06Result
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Readiness
import dev.semanti.scan.core.obd.SensorDiagnosis.Level

/** OBD-II 메뉴에서 읽은 것(다른 화면에 다녀와도 남아 있어요) */
private object ObdState {
    var tab by mutableIntStateOf(0)
    var ready by mutableStateOf<List<Readiness>?>(null); var cycle by mutableStateOf<List<Readiness>>(emptyList()); var dtcs by mutableStateOf<List<Dtc>>(emptyList())
    /** 끝까지 못 읽은 고장코드 종류. 비어 있지 않으면 '없음'이 아니라 '모름'이에요 */ var unread by mutableStateOf<List<String>>(emptyList())
    var freeze by mutableStateOf<List<ObdService.FreezeFrame>?>(null)
    var tests by mutableStateOf<List<Mode06Result>?>(null); var o2 by mutableStateOf<List<Map<String, Any?>>>(emptyList())
    var info by mutableStateOf<List<Map<String, Any?>>?>(null)
    /** 어느 차에서 읽은 값인지. 차를 바꿔 꽂으면 앞 차의 판정을 보여 주지 않게 비워요 */
    var car = ""
    fun of(key: String) { if (car == key) return; car = key; ready = null; cycle = emptyList(); dtcs = emptyList(); unread = emptyList(); freeze = null; tests = null; o2 = emptyList(); info = null }
}

/** OBD-II 진단: 모든 차에 공통인 표준 진단. 정기검사 준비 · 자기진단 · 고장상황 · 온보드 시험 · 차량 정보 */
private val OTABS = listOf("정기검사", "자기진단", "고장상황", "온보드 시험", "차량 정보")

@Composable
fun ObdScreen(start: Int? = null) {
    val s = ObdState; val scope = rememberCoroutineScope()
    val run by ScanRunner.state.collectAsStateWithLifecycle(); val car by AppGraph.carKey.collectAsStateWithLifecycle()
    remember(car) { s.of(car); car }
    var busy by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var failOnly by remember { mutableStateOf(false) }
    fun read(again: Boolean = false) {
        if (busy != null) return
        err = null; busy = "읽는 중…"
        val t = s.tab
        scope.readCar({ e -> val o = ObdService(e)
            when (t) {
                0, 1 -> { val r = o.readiness(); val c = runCatching { o.readiness(thisCycle = true) }.getOrElse { emptyList() }
                    val d = o.allDtcs(ready = r); { s.ready = r; s.cycle = c; s.dtcs = d.list; s.unread = d.unread } }
                2 -> { val f = o.freezeFrame(); { s.freeze = f } }
                3 -> if (e.protocol.isCan) { val m = o.mode06(); { s.tests = m; s.o2 = emptyList() } } else { val x = o.o2Tests(); { s.o2 = x; s.tests = emptyList() } }
                else -> { val i = o.vehicleInfo(); { s.info = i } }
            }
        }) { r -> busy = null; r.onSuccess { s.of(AppGraph.carKey.value); it(); if (again) Ui.snack("다시 읽었어요") }.onFailure { err = it.message } }
    }
    val easy = Ui.easy; OpenTab(if (easy) 0 else start) { s.tab = it }
    // 처음 여는 칸은 바로 읽어요
    LaunchedEffect(s.tab, car) { val none = when (s.tab) { 0, 1 -> s.ready == null; 2 -> s.freeze == null; 3 -> s.tests == null; else -> s.info == null }; if (none && AppGraph.elm != null) read() }

    val page: @Composable (Int) -> Unit = { t -> ToolPage(
        keys = if (easy) listOf(FKey(if (AppGraph.elm == null) "연결하고 보기" else "다시 보기", Icons.Outlined.Refresh, enabled = busy == null, main = true) { read(again = true) }) else listOf(
            FKey(if (AppGraph.elm == null) "연결하고 읽기" else "다시 읽기", Icons.Outlined.Refresh, enabled = busy == null, main = true) { read(again = true) },
            FKey("고장코드 화면", Icons.Outlined.Search) { Ui.openScan(ScanRunner.Request(quick = true), null) },
            FKey("OBD 소거", Icons.Outlined.DeleteOutline, enabled = busy == null && !run.busy && s.dtcs.isNotEmpty(), hold = true, danger = true) {
                if (AppGraph.lastReport.value == null) err = "소거 전에 고장코드를 한 번 검색해 주세요(지우기 전 기록을 남겨요)" else ScanRunner.clear(0x7E0 to "표준 OBD") { _, _ -> s.ready = null; s.dtcs = emptyList(); s.unread = emptyList() }
            },
        ) + (if (t == 3) listOf(FKey("불합격만", Icons.Outlined.FilterList, selected = failOnly) { failOnly = !failOnly }) else emptyList()),
    ) {
        // 사라지는 탭에는 새 탭이 읽는 중이라는 줄을 끼워 넣지 않아요(내용이 밀려 보여요)
        val here = t == s.tab; StatusLine((busy ?: run.step.takeIf { run.clearing }).takeIf { here }, (err ?: run.error).takeIf { here }, run.message.takeIf { here })
        when (t) {
            0 -> Inspection(s.ready, s.dtcs, s.unread)
            1 -> Monitors(s.ready, s.cycle)
            2 -> Freeze(s.freeze)
            3 -> Tests(s.tests, s.o2, failOnly)
            else -> Info(s.info)
        }
    } }
    // 일반인용은 정기검사 하나만 봐요
    if (easy) page(0) else Tabbed(OTABS, s.tab, { s.tab = it; err = null }, page)
}

@Composable
private fun Inspection(ready: List<Readiness>?, dtcs: List<Dtc>, unread: List<String>) {
    if (ready == null) { EmptyBody("시동을 켜거나 키를 ON 으로 두고 읽어 주세요", "경고등 · 고장코드 · 자기진단 완료 여부로 정기검사 통과 가능성을 봐요"); return }
    val v = Emission.check(ready, dtcs, unread); val cs = MaterialTheme.colorScheme
    val (bg, fg) = when (v.level) { "pass" -> cs.okContainer to cs.onOkContainer; "warn", "unknown" -> cs.tertiaryContainer to cs.onTertiaryContainer; else -> cs.errorContainer to cs.onErrorContainer }
    Callout(bg, fg) {
        Text(when (v.level) { "pass" -> "통과할 가능성이 높아요"; "warn" -> "조금 더 타고 가세요"; "unknown" -> "확인하지 못했어요"; else -> "지금 가면 떨어질 수 있어요" }, style = MaterialTheme.typography.headlineSmall)
        (if (Ui.easy) dev.semanti.scan.core.diag.Plain.default.inspection(v, ready, dtcs) else v.reasons).forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
    }
    if (Ui.easy) { EasyInspection(dtcs, unread); return }
    CodeHead(false, "내용", "종류")
    val list = dtcs.tidy()
    if (list.isEmpty() && ready.isNotEmpty()) TableRow(0) { Text(if (unread.isEmpty()) "고장코드 없음" else "고장코드를 끝까지 못 읽었어요", style = MaterialTheme.typography.bodyLarge) }
    list.forEachIndexed { i, d -> CodeRow(i, d, null) }
    if (dtcs.any { it.kind == Dtc.Kind.PENDING }) Note("대기 코드는 아직 확정 전이에요. 문제가 계속되면 곧 경고등이 켜질 수 있어요")
    if (dtcs.any { it.kind == Dtc.Kind.PERMANENT }) Note("영구 코드는 소거해도 안 지워져요. 고친 뒤 차가 스스로 정상이라고 확인하면 없어져요")
    Note("검사 기준은 나라·연식·연료마다 달라요. 이건 미리 보기예요.")
}

/** 일반인용: 남은 고장 기록을 쉬운 말로 */
@Composable
private fun EasyInspection(dtcs: List<Dtc>, unread: List<String>) {
    val p = dev.semanti.scan.core.diag.Plain.default; val list = dtcs.filter { it.kind != Dtc.Kind.PENDING }.distinctBy { it.code }
    if (list.isNotEmpty()) TableHead { HeadCell("검사에 걸리는 고장 기록", Modifier.weight(1f)) }
    list.forEachIndexed { i, d -> TableRow(i, minHeight = 64.dp) { Column(Modifier.weight(1f)) { Text(p.code(d.code).title, style = MaterialTheme.typography.bodyLarge); Text(d.code + (if (d.kind == Dtc.Kind.PERMANENT) " · 고친 뒤 며칠 타면 저절로 없어져요" else ""), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } } }
    if (list.isEmpty()) Note(if (unread.isEmpty()) "검사에 걸리는 고장 기록은 없어요." else "고장 기록을 끝까지 못 읽었어요. 다시 봐 주세요.")
    Note("검사장은 이것 말고도 등, 타이어, 브레이크, 매연을 함께 봐요. 기준은 연식과 연료마다 달라서, 이건 미리 보기예요.")
}

@Composable
private fun Monitors(ready: List<Readiness>?, cycle: List<Readiness>) {
    if (ready == null) { EmptyBody("아직 읽지 않았어요", "차가 스스로 하는 점검(레디니스)이 끝났는지 봐요"); return }
    if (ready.isEmpty()) { EmptyBody("응답이 없어요", "키 ON 인지 확인하고 다시 읽어 주세요"); return }
    ready.forEach { r ->
        KvRow(0, "엔진 경고등", if (r.mil) "켜짐" else "꺼짐", if (r.mil) Level.BAD else Level.OK, "확정 고장코드 ${r.dtcCount}개")
        TableHead { HeadCell("제어기 ${r.ecu}", Modifier.weight(1f)); HeadCell("지운 뒤", Modifier.width(col(72))); HeadCell("이번 주행", Modifier.width(col(76))) }
        val now = cycle.firstOrNull { it.ecu == r.ecu }?.monitors.orEmpty().associateBy { it.name }
        r.monitors.filter { it.available }.forEachIndexed { i, m -> TableRow(i + 1, minHeight = 40.dp) {
            Text(m.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Done(m.complete, Modifier.width(col(72))); now[m.name]?.let { Done(it.complete, Modifier.width(col(76))) } ?: Text("-", Modifier.width(col(76)))
        } }
    }
    Note("미완료는 고장이 아니라 아직 점검할 조건(냉간 시동, 정속 주행 등)이 안 된 거예요. 고장코드를 지우면 전부 미완료로 돌아가요.")
}
@Composable
private fun Done(ok: Boolean, m: Modifier) = Text(if (ok) "완료" else "미완료", m, style = MaterialTheme.typography.labelLarge, color = if (ok) MaterialTheme.colorScheme.ok else MaterialTheme.colorScheme.tertiary)

@Composable
private fun Freeze(f: List<ObdService.FreezeFrame>?) {
    if (f == null) { EmptyBody("아직 읽지 않았어요", "고장코드가 뜬 순간의 회전수·부하·온도(프리즈 프레임)예요"); return }
    val has = f.filter { it.dtc != null }
    if (has.isEmpty()) { EmptyBody("저장된 고장상황 데이터가 없어요", "확정된 배출가스 코드가 있을 때만 남아요. 소거하면 같이 지워져요"); return }
    has.forEach { x ->
        PaneTitle("${x.dtc} · ${DtcText.describe(x.dtc!!)}")
        TableHead { HeadCell("그때 값", Modifier.weight(1f)); HeadCell("제어기 ${x.ecu}", Modifier.weight(1f)) }
        x.values.forEachIndexed { i, v -> KvRow(i, v.def.name, "%.1f".format(v.value).removeSuffix(".0") + " " + v.def.unit) }
    }
}

@Composable
private fun Tests(list: List<Mode06Result>?, o2: List<Map<String, Any?>>, failOnly: Boolean) {
    if (list == null) { EmptyBody("아직 읽지 않았어요", "제어기가 스스로 돌린 시험(촉매·산소센서·EGR·증발가스·실화)의 값과 합격 범위예요. 경고등이 켜지기 전 경계선 부품을 찾는 데 좋아요"); return }
    if (o2.isNotEmpty()) {   // CAN 이전 차: 산소센서 시험(Mode 05)
        TableHead { HeadCell("산소센서 시험", Modifier.weight(1f)); HeadCell("값", Modifier.weight(1f)) }
        o2.forEachIndexed { i, m -> KvRow(i, listOfNotNull(m.str("sensor"), m.str("test") ?: m.str("name")).joinToString(" · "), "${m["value"] ?: m["raw"]} ${m.str("unit") ?: ""}") }; return
    }
    if (list.isEmpty()) { EmptyBody("이 차는 온보드 시험 값을 주지 않아요"); return }
    val shown = list.filter { !failOnly || !it.pass }
    // 좁은 폰은 값과 범위 칸을 줄이고, 글씨까지 키웠으면 이름 아래로 내려요
    val narrow = narrowWindow; val stack = stackRows; val wv = if (narrow) col(68) else col(88); val wr = if (narrow) col(96) else col(110)
    Text("시험 ${list.count { it.done }}개 · 불합격 ${list.count { !it.pass }}개" + list.count { !it.done }.let { if (it == 0) "" else " · 아직 안 돌린 시험 ${it}개" }, Modifier.padding(horizontal = sidePad).padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
    if (!stack) TableHead { HeadCell("시험", Modifier.weight(1f)); HeadCell("값", Modifier.width(wv)); HeadCell("합격 범위", Modifier.width(wr)); HeadCell("판정", Modifier.width(col(48))) }
    if (shown.isEmpty()) EmptyBody("불합격한 시험이 없어요")
    shown.forEachIndexed { i, m ->
        // 실화 수는 합격 범위가 0~65535 라 늘 '정상'으로 나와요. 세어진 수로 봐요
        val miss = m.mid in 0xA1..0xAD && (m.tid == 0x0B || m.tid == 0x0C)
        val range = if (miss) "적을수록 좋음" else m.range; val value = if (miss) "${m.value}" else m.text
        TableRow(i) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) { Text(Mode06Names.mid(m.mid), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium); Text(Mode06Names.tid(m.mid, m.tid), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (stack) Text("$value · $range", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium) }
            if (!stack) { Text(value, Modifier.width(wv), fontWeight = FontWeight.Medium); Text(range, Modifier.width(wr), style = MaterialTheme.typography.bodyMedium) }
            LevelText(if (!m.done && !miss) null else if (!m.pass) Level.BAD else if (m.near || (miss && m.value >= 10)) Level.WARN else Level.OK, Modifier.width(col(48)))
        }
    }
}

@Composable
private fun Info(list: List<Map<String, Any?>>?) {
    if (list == null) { EmptyBody("아직 읽지 않았어요", "차대번호 · 보정 ID(CAL ID) · 보정 확인 번호(CVN)예요. 소프트웨어 업데이트 여부를 볼 때 써요"); return }
    AppGraph.conn.value.vin?.let { KvRow(0, "차대번호", it, note = AppGraph.conn.value.vinSource ?: "", long = true) }
    if (list.isEmpty()) { EmptyBody("응답이 없어요", "오래된 차는 지원하지 않을 수 있어요"); return }
    list.forEach { e ->
        TableHead { HeadCell("제어기 ${e.str("ecu") ?: ""}" + (e.str("ecuName")?.let { " · $it" } ?: ""), Modifier.weight(1f)) }
        var i = 0
        e["calibrationIds"].arr().forEach { c -> KvRow(i++, "보정 ID", c.toString(), long = true) }
        e["cvn"].arr().forEach { c -> KvRow(i++, "보정 확인 번호(CVN)", c.toString(), long = true) }
    }
    Note("다른 제어기의 부품 번호·소프트웨어 버전은 '시스템 사양'에서 읽어요.")
}
