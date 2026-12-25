package dev.semanti.scan

import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.FullScan
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.ScanReport
import dev.semanti.scan.core.obd.SystemResult
import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.uds.EcuHints
import dev.semanti.scan.core.uds.Route
import dev.semanti.scan.core.vehicle.Fit
import dev.semanti.scan.core.vehicle.UnitSeen
import dev.semanti.scan.core.vehicle.VehicleRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 고장코드 검색·소거. 화면과 따로 돌아서 다른 화면에 다녀와도 이어지고, 중지할 수 있고, 시스템이 끝나는 대로 결과가 보여요.
 */
object ScanRunner {
    /** 무엇을 검색할지. only = 고른 제어기만, focus = 한 시스템 안에서 하는 검색(지난 결과에 끼워 넣어요) */
    data class Request(val quick: Boolean = false, val deep: Boolean = false, val only: Set<Int>? = null, val focus: Pair<Int, String>? = null)
    data class State(val running: Boolean = false, val step: String = "", val frac: Float = 0f, val live: List<SystemResult> = emptyList(),
        /** 이번에 볼 시스템(요청 주소, 이름). 화면이 칸을 미리 늘어놓고 끝나는 대로 채워요 */ val plan: List<Pair<String, String>> = emptyList(), val message: String? = null, val error: String? = null, val clearing: Boolean = false) {
        val busy get() = running || clearing
    }

    val state = MutableStateFlow(State())
    var last = Request(); private set
    @Volatile private var stop = false
    /** '중지'를 누르려는 순간 검색이 끝나면 같은 자리의 '재검색'이 눌려요. 끝난 직후 잠깐은 그 누름을 받지 않아요(직접 멈췄으면 두 번 눌린 것만 걸러요) */
    @Volatile private var quietUntil = 0L
    val justEnded get() = System.currentTimeMillis() < quietUntil
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start(r: Request) { if (state.value.busy) return; val again = AppGraph.lastReport.value != null
        // 같은 결과가 나오면 화면이 그대로라, 다시 본 것인지 알 수 없어요
        scope.launch { runCatching { run(r) }.onSuccess { if (again && !it.stopped) dev.semanti.scan.ui.Ui.snack("다시 검색했어요 · " + it.brief) } } }
    fun stop() { stop = true; state.update { it.copy(step = "멈추는 중") } }
    fun say(text: String?) = state.update { it.copy(message = text, error = null) }

    /** 지금 스레드에서 검색해요(AI 진단도 이걸 불러요). 결과는 lastReport·진단 기록·차량 기록에 남아요 */
    @Synchronized
    fun run(r: Request, onStep: (String, Float) -> Unit = { _, _ -> }): ScanReport {
        stop = false; last = r
        state.value = State(running = true, step = "시작")
        if (TeslaRunner.active) return tesla(onStep)
        FieldLog.event("스캔", if (r.quick) "엔진만" else if (r.only != null) "선택 ${r.only.size}개: " + r.only.joinToString(",") { "%03X".format(it) } else if (r.deep) "정밀" else "전체")
        try {
            val e = AppGraph.link()
            state.update { it.copy(step = "차와 통신 확인") }
            AppGraph.wakeCar(e, "고장코드 검색", stopped = { stop })
            val brand = AppGraph.conn.value.brand.takeIf { it != Brand.OTHER } ?: AppGraph.currentVehicle.value?.brand
            // 이 차에 구조상 없는 제어기(전기차 엔진, 수동차 TCU 등)는 묻지 않아요. 정밀 스캔은 전부 훑어요
            val cands = AppGraph.systems(brand ?: Brand.OTHER); val car = e.truck == null
            val skip = if (r.deep || r.only != null || !car && e.protocol.is29bit) emptySet() else Fit.skipOnScan(if (car) EcuHints.forBrand(brand).map { it.tx to it.name } else cands, AppGraph.currentVehicle.value)
            if (skip.isNotEmpty()) FieldLog.event("스캔", "이 차에 없는 시스템 건너뜀: " + skip.joinToString(",") { "%03X".format(it) })
            // 칸을 미리 늘어놓는 건 주소를 아는 차만. 상용차는 지난 검색에서 만난 제어기를 알 때만 그렇게 해요(없는 제어기 칸을 만들지 않게)
            val known = AppGraph.currentVehicle.value?.ecus.orEmpty()
            if (!r.quick && e.truck != null && (e.protocol.is29bit || !e.protocol.isCan)) { if (known.isNotEmpty() || r.only != null) state.update { s -> s.copy(plan = cands.map { (tx, n) -> "%03X".format(tx) to n }.filter { (h, _) -> if (r.only != null) h.toInt(16) in r.only else h in known }) } }
            else if (!r.quick && car && (e.home ?: e.protocol).isCan) state.update { s -> s.copy(plan = cands.filter { (tx, _) -> if (r.only != null) tx in r.only else tx !in skip }.map { (tx, n) -> "%03X".format(tx) to n }) }
            val met = if (car) AppGraph.currentVehicle.value?.units.orEmpty().associate { it.tx to (it.rx to it.name) } else emptyMap()
            val fresh = FullScan(e).run(AppGraph.conn.value.vin, r.quick, r.deep, r.only, brand, skip, met, stop = { stop },
                onSystem = { s -> state.update { it.copy(live = it.live.filterNot { x -> x.tx == s.tx } + s) } }) { t, f -> state.update { it.copy(step = if (stop) "멈추는 중" else t, frac = f) }; onStep(t, f) }
            // 차가 아무 답도 안 했으면 결과로 남기지 않아요('고장코드 없음'처럼 보이지 않게). 지난 결과는 그대로 둬요
            if (r.only == null && fresh.silent && !fresh.stopped) error(if (r.quick && e.heard) "엔진이 표준 OBD 에 답하지 않아요. 키 ON 인지 확인하고, 그대로면 '전체 다시 검색'을 눌러 주세요" else AppGraph.noAnswer())
            val out = merge(r, fresh)
            finish(r, out); quietUntil = System.currentTimeMillis() + if (stop) 300 else 700
            state.value = State(message = if (out.stopped) "검색을 멈췄어요. 보지 못한 시스템은 '검색 안 함'으로 표시돼요" else null)
            return out
        } catch (ex: Throwable) {
            quietUntil = System.currentTimeMillis() + 700; state.value = State(error = ex.message ?: ex.javaClass.simpleName); FieldLog.event("오류", "스캔 실패: ${ex.message}")
            throw ex
        }
    }

    /** 테슬라: 묻는 대신 통신선에 떠 있는 경고 번호를 들어요. 결과 화면·보고서·기록은 다른 차와 같아요 */
    private fun tesla(onStep: (String, Float) -> Unit): ScanReport {
        FieldLog.event("스캔", "테슬라 경고 듣기")
        try {
            // 블루투스로만 붙은 차에서 없는 진단기를 찾느라 기다리지 않아요
            if (AppGraph.elm == null && TeslaRunner.state.value.key == TeslaRunner.Key.ON) error(TeslaRunner.KEY_ONLY)
            val e = AppGraph.link(); AppGraph.ensureCar(e)
            val out = TeslaRunner.scan({ stop }) { t, f -> state.update { it.copy(step = if (stop) "멈추는 중" else t, frac = f) }; onStep(t, f) }.let { x -> if (x.vin == null) x.copy(vin = AppGraph.conn.value.vin) else x }
            AppGraph.lastReport.value = out; runCatching { AppGraph.history.save(out.toMap() + mapOf("tesla" to dev.semanti.scan.core.tesla.TeslaCheck.brief(TeslaRunner.state.value.snap))) }; quietUntil = System.currentTimeMillis() + if (stop) 300 else 700
            val codes = out.systems.flatMap { s -> s.dtcs.map { it.full } }
            AppGraph.currentVehicle.value?.let { v -> AppGraph.saveVehicles(VehicleRecord.upsert(AppGraph.vehicles.value, v.copy(updatedAt = System.currentTimeMillis(), lastSummary = if (codes.isEmpty()) "경고 없음" + (if (out.missed.isEmpty()) "" else " · 못 들은 곳 ${out.missed.size}") else "경고 ${codes.size}개 · " + codes.take(5).joinToString()))) }
            FieldLog.event("스캔 끝", "%.1f초 · 제어기 %d · 경고 %s".format(out.seconds, out.systems.count { it.state.read }, codes.joinToString(",")))
            state.value = State(message = if (out.stopped) "듣기를 멈췄어요. 못 들은 제어기는 목록에 없어요" else null)
            return out
        } catch (ex: Throwable) { quietUntil = System.currentTimeMillis() + 700; state.value = State(error = ex.message ?: ex.javaClass.simpleName); FieldLog.event("오류", "테슬라 스캔 실패: ${ex.message}"); throw ex }
    }

    /** 고른 시스템만 다시 읽은 결과는 지난 검색 결과에 끼워 넣어요(다른 시스템 상태가 지워지지 않게) */
    private fun merge(r: Request, fresh: ScanReport): ScanReport {
        val prev = AppGraph.lastReport.value; val only = r.only
        if (only == null || r.focus == null || prev == null || prev.vin != fresh.vin) return fresh
        return prev.copy(startedAt = fresh.startedAt, seconds = fresh.seconds, stopped = fresh.stopped,
            obdDtcs = if (only.any { AppGraph.isEngine("%03X".format(it)) }) fresh.obdDtcs else prev.obdDtcs, readiness = if (only.any { AppGraph.isEngine("%03X".format(it)) }) fresh.readiness else prev.readiness, obdUnread = if (only.any { AppGraph.isEngine("%03X".format(it)) }) fresh.obdUnread else prev.obdUnread,
            systems = prev.systems.map { o -> fresh.systems.firstOrNull { n -> n.tx == o.tx } ?: o } + fresh.systems.filter { n -> prev.systems.none { o -> o.tx == n.tx } })
    }

    private fun finish(r: Request, it: ScanReport) {
        AppGraph.lastReport.value = it; runCatching { AppGraph.history.save(it.toMap()) }
        FieldLog.event("스캔 끝", "%.1f초 · 고장 %d · 정상 %d · 무응답 %d · 오류 %d%s".format(it.seconds, it.faultCount, it.okCount, it.silentCount, it.systems.count { s -> s.state == SystemResult.State.ERROR }, if (it.stopped) " · 중간에 멈춤" else ""))
        // 지금 차량 기록에 이번 결과 한 줄 남기기
        AppGraph.currentVehicle.value?.let { v ->
            val codes = it.systems.flatMap { s -> s.dtcs.map { d -> d.full } } + it.obdDtcs.map { d -> d.full }
            // 끝까지 한 전체 스캔이면 실제로 응답한 제어기를 기억해요(다음부터 이 차에 있는 시스템만 골라 보여 줌)
            val full = !r.quick && r.only == null && !it.stopped && it.systems.isNotEmpty()
            val met = it.systems.filter { s -> s.state != SystemResult.State.NO_RESPONSE && s.state != SystemResult.State.SKIPPED && (s.protocol != "OBD-II" || AppGraph.conn.value.truck != null) }; val seen = met.map { s -> s.tx.uppercase() }
            val e = AppGraph.elm; val units = if (e == null || e.truck != null) emptyList() else met.map { s -> UnitSeen(s.tx.uppercase(), e.rxMap[s.tx.uppercase()] ?: Route.rxOf(s.tx.uppercase()), s.name) }
            val nv = v.copy(updatedAt = System.currentTimeMillis(), lastSummary = if (codes.isEmpty()) (if (it.systems.any { s -> s.state.read } || it.readiness.isNotEmpty()) "고장코드 없음" + (if (it.missed.isEmpty()) "" else " · 못 읽은 곳 ${it.missed.size}") else v.lastSummary) else "고장 ${codes.distinct().size}개 · " + codes.distinct().take(5).joinToString())
                .let { x -> if (full && seen.isNotEmpty()) x.copy(ecus = seen, ecusCheckedAt = System.currentTimeMillis(), units = units) else x }
            AppGraph.saveVehicles(VehicleRecord.upsert(AppGraph.vehicles.value, nv))
            AppGraph.vehicles.value.firstOrNull { x -> x.id == v.id }?.let { x -> AppGraph.currentVehicle.value = x }
        }
    }

    /** 시스템 하나만 다시 읽기. "OBD" 는 표준 OBD 코드 */
    fun rescan(tx: String, name: String) {
        if (state.value.busy) return
        if (TeslaRunner.active) { start(Request()); return }   // 제어기 하나만 골라 물을 수 없어요. 전체를 다시 들어요
        scope.launch {
            state.value = State(running = true, step = "$name 재검색", frac = 0.5f)
            val one = runCatching { FullScan(AppGraph.link().also { AppGraph.ensureCar(it) }).scanOne(tx, name) }
            one.onSuccess { sr ->
                AppGraph.lastReport.value?.let { r -> AppGraph.lastReport.value = if (tx == "OBD") r.copy(obdDtcs = sr.dtcs, obdUnread = unread(sr)) else r.copy(systems = if (r.systems.any { it.tx == tx }) r.systems.map { if (it.tx == tx) sr else it } else r.systems + sr) }
                state.value = State(message = "$name: " + if (sr.state == SystemResult.State.OK) "고장코드 없음" else if (sr.dtcs.isNotEmpty()) "고장코드 ${sr.dtcs.size}개" else sr.state.label)
            }.onFailure { state.value = State(error = "$name 재검색 실패: ${it.message}") }
        }
    }

    /** 표준 OBD 를 다시 물었는데 답이 없었거나 일부만 읽었으면 '없음'이 아니라 '못 읽음'으로 남겨요 */
    private fun unread(s: SystemResult) = if (s.state.read && s.note == null) emptyList() else listOf("표준 OBD")

    /** 에어백(SRS) — 전체 소거에서 빼요. 7D2 는 현대·기아에서만 에어백이고 다른 회사는 다른 데 써서 이름으로 봐요 */
    fun isAirbag(s: SystemResult) = AIRBAG.containsMatchIn(s.name) || s.tx.uppercase() in setOf("7D2", "7DA") && dev.semanti.scan.core.data.HkDtc.isHk(AppGraph.conn.value.brand)
    private val AIRBAG = Regex("에어백|승객 감지|\\bSRS\\b|\\bACU\\b|\\bSDM\\b", RegexOption.IGNORE_CASE)

    /**
     * 고장코드 소거 → 바로 다시 읽어서 정말 없어졌는지 확인해요. 화면에서 길게 눌러야만 불려요.
     * @param focusHex 한 시스템 안에서 누르면 그 시스템만(다른 시스템 코드는 건드리지 않아요)
     * @param onDone (소거 전 결과, 소거 뒤 결과)
     */
    fun clear(focus: Pair<Int, String>?, onDone: (ScanReport, ScanReport) -> Unit = { _, _ -> }) {
        val before = AppGraph.lastReport.value ?: return
        if (state.value.busy) return
        if (TeslaRunner.active) { say("테슬라 경고는 고치면 저절로 사라져요. 이 앱은 지우는 명령을 보내지 않아요"); return }
        val hex = focus?.first?.let { "%03X".format(it) }
        scope.launch {
            state.value = State(clearing = true, step = if (focus != null) "${focus.second} 고장코드 소거" else "전체 고장코드 소거", frac = 0.1f)
            runCatching {
                val e = AppGraph.link(); AppGraph.ensureCar(e)
                // 앞 차의 검색 결과로 이 차를 지우지 않게(다시 붙는 동안 차가 바뀌었을 수 있어요)
                if (AppGraph.lastReport.value !== before || before.vin != null && AppGraph.conn.value.vin != null && before.vin != AppGraph.conn.value.vin) error("다른 차에 꽂혀 있어요. 이 차를 먼저 검색해 주세요")
                val targets = before.systems.filter { hex == null || it.tx.equals(hex, true) }
                val todo = targets.filter { it.dtcs.isNotEmpty() && (hex != null || !isAirbag(it)) }
                val bad = mutableListOf<String>()
                todo.forEachIndexed { i, s -> state.update { it.copy(step = "${s.name} 소거", frac = 0.1f + 0.4f * i / todo.size) }
                    if (!runCatching { FullScan(e).clearOne(s.tx) }.getOrDefault(false)) bad += s.name }
                var obd = ""
                if (before.obdDtcs.isNotEmpty() && (hex == null || AppGraph.isEngine(hex))) {
                    val ok = runCatching { ObdService(e).clearDtcs().values.any { it } }.getOrDefault(false)
                    obd = if (ok) " · 표준 OBD 소거됨" else " · 표준 OBD 는 못 지움"; if (!ok) bad += "표준 OBD"
                }
                FieldLog.event("소거", "시스템 ${todo.size - bad.size}/${todo.size}$obd" + if (bad.isNotEmpty()) " · 실패: ${bad.joinToString()}" else "")
                // 소거한 곳만 다시 읽어 확인
                state.update { it.copy(step = "다시 읽어 확인하는 중", frac = 0.6f) }
                Thread.sleep(600)
                val fs = FullScan(e)
                val first = fs.scanMany(todo.map { it.tx to it.name })
                // 지운 직후에는 바빠서 답을 못 하는 제어기가 있어요. 조금 기다렸다가 그런 곳만 한 번 더 물어요
                val late = first.values.filter { !it.state.read }
                val after = if (late.isEmpty()) first else { Thread.sleep(1500); first + fs.scanMany(late.map { it.tx to it.name }) }
                val obdRead = before.obdDtcs.isNotEmpty() && (hex == null || AppGraph.isEngine(hex))
                val obdOne = if (obdRead) fs.scanOne("OBD", "표준 OBD") else null; val obdNow = obdOne?.dtcs ?: before.obdDtcs
                val mute = after.values.filter { !it.state.read }.map { it.name } + if (obdOne != null && !obdOne.state.read) listOf("표준 OBD") else emptyList()
                val now = before.copy(startedAt = System.currentTimeMillis(), systems = before.systems.map { after[it.tx] ?: it }, obdDtcs = obdNow, obdUnread = if (obdOne == null) before.obdUnread else unread(obdOne))
                AppGraph.lastReport.value = now; runCatching { AppGraph.history.save(now.toMap()) }
                // 다시 뜬 코드는 이번에 소거한 곳에서만 세요. 한 시스템만 소거했을 때 건드리지도 않은 엔진 코드를 '다시 떴다'고 하면 안 돼요
                // 영구 코드는 원래 소거로 안 지워져요. 다시 뜬 고장으로 세지 않고 따로 알려요
                val (kept, live) = (if (obdRead) obdNow else emptyList()).partition { it.kind == Dtc.Kind.PERMANENT }
                val back = (after.values.flatMap { it.dtcs.map { d: Dtc -> d.full } } + live.map { it.full }).distinct(); val stay = kept.map { it.full }.filter { it !in back }.distinct(); val who = focus?.let { it.second + ": " }.orEmpty()
                val air = hex == null && targets.any { isAirbag(it) && it.dtcs.isNotEmpty() }
                state.value = State(message = who + (if (back.isEmpty()) (if (mute.isEmpty()) (if (stay.isEmpty()) "소거 뒤 다시 읽어 보니 고장코드가 없어요" else "소거했어요. 영구 코드 ${stay.take(5).joinToString()} 은(는) 고친 뒤 차가 스스로 확인하면 없어져요") else "소거했는데 ${mute.joinToString()} 이(가) 다시 읽을 때 답하지 않았어요. 잠시 뒤 재검색해서 확인하세요") else "소거 뒤 바로 다시 뜬 코드가 있어요: " + back.take(5).joinToString()) +
                    (if (bad.isNotEmpty()) " · 못 지운 시스템: ${bad.joinToString()} — 시동을 끄고 키 ON 에서 다시 해 보세요. 요즘 차는 제조사 보안 때문에 전용 장비로만 지워지기도 해요" else "") + (if (air) " · 에어백은 건너뛰었어요(시스템 상세에서 따로 소거하세요)" else ""))
                onDone(before, now)
            }.onFailure { state.value = State(error = "소거 실패: ${it.message}") }
        }
    }
}
