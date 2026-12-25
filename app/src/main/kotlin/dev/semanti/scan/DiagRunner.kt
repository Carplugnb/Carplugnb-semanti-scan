package dev.semanti.scan

import dev.semanti.scan.ai.AiEngine
import dev.semanti.scan.ai.LocalAgent
import dev.semanti.scan.core.agent.AgentLoop
import dev.semanti.scan.core.community.AiDiagnosis
import dev.semanti.scan.core.community.RepairCase
import dev.semanti.scan.core.diag.Advisor
import dev.semanti.scan.core.diag.Answer
import dev.semanti.scan.core.diag.Collector
import dev.semanti.scan.core.diag.Craft
import dev.semanti.scan.core.diag.CraftNote
import dev.semanti.scan.core.diag.DiagSession
import dev.semanti.scan.core.diag.DiagTest
import dev.semanti.scan.core.diag.Kb
import dev.semanti.scan.core.diag.Measure
import dev.semanti.scan.core.diag.Need
import dev.semanti.scan.core.diag.Opinion
import dev.semanti.scan.core.diag.Plain
import dev.semanti.scan.core.diag.ProblemView
import dev.semanti.scan.core.diag.ReadOut
import dev.semanti.scan.core.diag.Reads
import dev.semanti.scan.core.diag.Route
import dev.semanti.scan.core.diag.Replaced
import dev.semanti.scan.core.diag.Router
import dev.semanti.scan.core.json.put
import dev.semanti.scan.core.tesla.TeslaAsk
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.nvh.GuidePresets
import dev.semanti.scan.core.obd.EngineGuess
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.Jargon
import dev.semanti.scan.core.obd.ScanReport
import dev.semanti.scan.core.sim.FakeElm327
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/**
 * AI 진단 한 건을 굴리는 곳: 차 읽기 → 문제·원인 순위 → 확인 시험 → 다시 순위. 화면과 따로 돌아서 다른 화면에 다녀와도 이어져요.
 * 순위는 정비 규칙이 정하고(AI 없이도 끝까지 돼요), AI 는 그 위에서 소견·질문 답을 맡아요. Claude 앱(MCP)도 이 한 건을 같이 써요.
 */
object DiagRunner {
    enum class Phase { IDLE, READING, RESULT }

    /** 질문·답 한 줄. read = 답하려고 방금 차에서 읽은 값, go = 눌러서 갈 화면, notes = 답에 쓴 정비 수첩 제목 */
    data class Line(val mine: Boolean, val text: String, val read: ReadOut? = null, val go: Pair<String, String>? = null, val model: String = "", val odd: List<String> = emptyList(), val seconds: Double = 0.0, val notes: List<String> = emptyList(),
                    /** 물을 때 같이 보여 준 사진 */ val photo: ByteArray? = null, /** 사진이 가리키는 확인 결과(시험 이름표 → 결과). 사람이 눌러야 답이 돼요 */ val pick: Triple<String, String, String>? = null)
    data class Measuring(val problem: String, val test: DiagTest, val title: String, val fail: String? = null)

    data class State(
        val phase: Phase = Phase.IDLE, val steps: List<Collector.Step> = emptyList(), val scanStep: String = "", val scanFrac: Float = 0f,
        val session: DiagSession? = null, val problem: String? = null, val measuring: Measuring? = null,
        val opinions: Map<String, Opinion> = emptyMap(), val aiBusy: String? = null, val aiPartial: String = "", val aiSince: Long = 0L, val aiError: String? = null,
        val chat: List<Line> = emptyList(), val error: String? = null, val id: Long = 0L, val customer: String? = null, /** 손님 글을 쓴 AI. 비어 있으면 앱 규칙이 쓴 글 */ val customerBy: String = "",
        /** 어느 차를 읽은 진단인지(차대번호) */ val vin: String? = null,
        /** 차와 연결하지 못한 채 본 결과면, 무엇을 보고 낸 결과인지 */ val offline: String? = null,
    ) {
        val view: ProblemView? get() = session?.let { s -> (problem?.takeIf { p -> s.problems.any { it.id == p } } ?: s.problems.firstOrNull()?.id)?.let { s.view(it) } }
    }

    val state = MutableStateFlow(State())
    /** 지난 진단(최근 60건): 무엇을 보고 어디까지 좁혔는지 */
    val log = MutableStateFlow<List<Map<String, Any?>>>(emptyList())
    /** 정비 기록 화면이 열리면 채워 넣을 새 기록 */
    val repairDraft = MutableStateFlow<RepairCase?>(null)
    /** 화면에 보여 준 마지막 문답(다른 화면에 다녀와도 다시 옮기지 않게) */
    @Volatile var shownLine: Line? = null
    @Volatile private var stop = false
    /** 센서를 읽기 전에 시동이 걸리기를 기다리는 시간(초) */
    private const val WAIT = 90
    /** '시동 없이 보기'를 눌렀는지 */
    @Volatile private var cold = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var agent: AgentLoop? = null; private var agentKey = ""

    fun init() { log.value = runCatching { Json.parse(logFile().readText()).arr().map { it.obj() } }.getOrElse { emptyList() } }
    private var warmed = false
    /** 처음 검색하고 물을 때 기다리지 않게 큰 자료를 미리 열어 둬요. 첫 화면을 그리는 데 방해되지 않게 화면이 뜬 다음에 해요. 우선순위는 낮추지 않아요(그 사이 누가 이 자료를 찾으면 느린 코어를 기다리게 돼요) */
    fun warm() { if (warmed) return; warmed = true
        kotlin.concurrent.thread(name = "warm") { runCatching { dev.semanti.scan.core.obd.DtcText.warm(); Kb.default; Craft.default; dev.semanti.scan.core.vehicle.WorldCatalog.search("가") } } }
    private fun logFile() = File(AppGraph.app.filesDir, "diaglog.json")

    // ── 시작 ──

    /** 방금 한 고장코드 검색 결과를 쓸 수 있는지(20분 안, 끝까지 한 검색) */
    fun freshReport(): ScanReport? = AppGraph.lastReport.value?.takeIf { !it.stopped && System.currentTimeMillis() - it.startedAt < 20 * 60_000 }

    /**
     * @param symptom 증상 묶음 id(고른 타일). 글(note)만 있으면 글에서 찾아요
     * @param report 이 결과로 바로 시작(고장코드 화면의 'AI 진단'). 없으면 최근 결과를 쓰거나 새로 검색해요
     */
    fun start(symptom: String? = null, note: String = "", report: ScanReport? = null) {
        if (state.value.phase == Phase.READING) return
        scope.launch { startNow(symptom, note, report) }
    }

    /** 차량 기록의 연료로 본 차 종류. 적혀 있지 않으면 마지막으로 읽어서 안 종류 */
    fun kindOf(v: dev.semanti.scan.core.vehicle.VehicleRecord?): EngineKind = EngineKind.ofFuel(v?.fuel) ?: EngineKind.current

    /** 센서를 읽기 전에 시동이 꺼져 있으면 걸어 달라고 부탁하는 안내. 끝나면(null) 닫아요 */
    private class Ask { private var ses: Guiding.Session? = null
        fun show(g: dev.semanti.scan.core.diag.Guide?) { if (g == null) { ses?.close(); ses = null } else (ses ?: Guiding.open("AI 진단", "diag", stop = { skip() }, skip = { cold = true }).also { ses = it }).show(g) } }

    /** 일반인용으로 쓰는 중인지: 답을 쉬운 말로 하고, 스캐너 화면 대신 쉬운 화면으로 보내요 */
    private val easy get() = AppGraph.settings.easy
    /** 처음 펼쳐 보일 문제. 일반인용은 고른 증상, 없으면 제일 급한 것 */
    private fun first(s: DiagSession): String? = (if (easy) Plain.default.report(s).cards.let { l -> l.firstOrNull { s.facts.symptom != null && s.facts.symptom in it.id.split('+') } ?: l.firstOrNull() }?.id else null) ?: s.problems.firstOrNull()?.id

    @Synchronized
    private fun startNow(symptom: String?, note: String, report: ScanReport?): DiagSession? {
        stop = false; cold = false
        val sym = symptom ?: note.takeIf { it.isNotBlank() }?.let { Router.symptomOf(it, kind = kindOf(AppGraph.currentVehicle.value))?.id }
        val id = System.currentTimeMillis(); val was = state.value; val swap = AppGraph.swaps.value
        state.update { State(phase = Phase.READING, steps = Collector.PLAN.map { (k, t) -> Collector.Step(k, t, Collector.State.SKIP) }, chat = it.chat, id = id) }
        FieldLog.event("AI 진단", "시작: ${sym?.let { Kb.default.byId[it]?.title } ?: "고장코드로"}")
        agent = null
        val v = AppGraph.currentVehicle.value
        val car = v?.let { listOf(it.title, it.engine.takeIf { e -> e.isNotBlank() && e !in it.title } ?: "").filter { x -> x.isNotBlank() }.joinToString(" ") } ?: AppGraph.conn.value.let { c -> listOf(c.brand.label, c.modelYear?.toString() ?: "").joinToString(" ").trim() }
        val km = v?.mileageKm
        val out = runCatching {
            if (TeslaRunner.active) return@runCatching tesla(car, km, sym, note, report)
            val e = runCatching { AppGraph.link() }.getOrNull()
            // 키를 끈 채 붙어 있으면 다시 찾아봐요. 그래도 답이 없으면 증상을 고른 때만 증상으로 이어 가요
            if (e != null) runCatching { AppGraph.wakeCar(e, "AI 진단", if (sym in dev.semanti.scan.core.diag.Coach.NO_START) "키를 켜 주세요" else "키를 켜고 시동을 걸어 주세요", "diag", skip = "차 없이 보기".takeIf { sym != null || report != null }, stopped = { stop }) }.onFailure { if (sym == null && report == null) throw it }
            if (e == null) {
                // 차 없이도 증상·지난 코드로는 볼 수 있어요. 지난 코드는 언제 읽은 것인지 같이 말해요. 일반인용은 지난 기록을 지금 상태로 알기 쉬워서 증상을 고른 때만 이어 가요
                val codes = (report ?: AppGraph.lastReport.value)
                if (sym == null && (codes == null || easy && report == null)) error(AppGraph.conn.value.error ?: "진단기가 연결되지 않았어요. 연결하거나 증상을 골라 주세요")
                state.update { it.copy(offline = "차와 연결하지 못해서 " + (if (codes == null) "고른 증상만으로 봤어요" else "${ago(codes.startedAt)}에 읽은 고장코드로 봤어요. 지금은 다를 수 있어요")) }
                val f = Collector.offline(sym, note, car, EngineGuess.of(v?.fuel).kind).copy(codes = codes?.let { Collector.codesOf(it) }.orEmpty(), mileageKm = km)
                state.update { it.copy(steps = listOf(Collector.Step("codes", "차와 연결 안 됨", Collector.State.FAIL, "읽은 값 없이 증상만으로 봐요"))) }
                f
            } else Collector.collect(e, report?.takeIf { it === AppGraph.lastReport.value } ?: freshReport(), car, AppGraph.settings.displacementL.toDoubleOrNull(), km, sym, note, stop = { stop }, waitS = WAIT, skip = { cold }, onGuide = Ask()::show,
                scan = { ScanRunner.run(ScanRunner.Request()) { t, f -> state.update { it.copy(scanStep = t, scanFrac = f) } } }) { st ->
                state.update { s -> s.copy(steps = s.steps.map { if (it.id == st.id) st else it }) }
            }
        }
        // 다시 점검하다 연결이 안 되면 보고 있던 결과를 지우지 않고 까닭만 알려요
        val f = out.getOrElse { ex -> val say = ex.message ?: "읽지 못했어요"; state.update { if (was.phase == Phase.RESULT && was.session != null && swap == AppGraph.swaps.value) was.copy(error = say, chat = it.chat, measuring = null, aiBusy = null, aiPartial = "") else it.copy(phase = Phase.IDLE, error = say) }; FieldLog.event("오류", "AI 진단: ${ex.message}"); return null }
        val s = DiagSession(known(f, v?.model ?: AppGraph.settings.vehicleModel))
        state.update { it.copy(phase = Phase.RESULT, session = s, problem = first(s), error = null, vin = AppGraph.conn.value.vin) }
        FieldLog.event("AI 진단", "문제 ${s.problems.size}개: " + s.all().joinToString(" / ") { "${it.problem.title} → ${it.top.name} ${it.top.pct}%" })
        // 일반인용은 화면을 안 보고 있어도 끝난 줄 알게 결과 한 줄을 말해 줘요
        if (easy && Guiding.voice.value) Voice.tell("점검이 끝났어요. " + Plain.default.report(s).title)
        save(); autoOpinion()
        return s
    }

    /** 테슬라: 들은 값과 경고 번호로 진단해요. 케이블이 붙어 있는데 아직 경고를 안 들었으면 한 바퀴 듣고 시작해요 */
    private fun tesla(car: String, km: Int?, sym: String?, note: String, report: ScanReport?): dev.semanti.scan.core.diag.Facts {
        fun step(id: String, t: String, st: Collector.State, r: String = "") = state.update { s -> s.copy(steps = s.steps.filterNot { it.id == id } + Collector.Step(id, t, st, r)) }
        state.update { it.copy(steps = listOf(Collector.Step("alerts", "경고 번호", Collector.State.RUN), Collector.Step("values", "배터리와 센서 값", Collector.State.RUN))) }
        val now = System.currentTimeMillis(); val fresh = (report ?: AppGraph.lastReport.value)?.let { now - it.startedAt < 20 * 60_000 } == true && TeslaRunner.state.value.snap.alertsAt > 0
        val why = if (fresh) null else runCatching { ScanRunner.run(ScanRunner.Request()) { t, f -> state.update { it.copy(scanStep = t, scanFrac = f) } } }.exceptionOrNull()?.message
        val s = TeslaRunner.state.value.snap; if (s.empty && sym == null) error(why ?: "아직 읽은 값이 없어요. '테슬라' 화면에서 먼저 연결해 주세요")
        step("alerts", "경고 번호", if (s.alertsAt > 0) Collector.State.DONE else Collector.State.SKIP, if (s.alertsAt > 0) s.alerts.count { it.level > 0 }.let { if (it == 0) "떠 있는 경고 없음" else "${it}개" } else "블루투스로는 안 들려요")
        step("values", "배터리와 센서 값", if (s.values.isEmpty()) Collector.State.FAIL else Collector.State.DONE, "${s.values.size}개 · 살펴볼 것 ${dev.semanti.scan.core.tesla.TeslaCheck.look(s).count { it.level > 0 }}")
        return Collector.tesla(s, car, km, sym, note, (System.currentTimeMillis() - now) / 1000.0)
    }

    /** 이 차에 대해 앱이 이미 아는 것: 내 정비 기록에서 배운 것, 요즘 한 시운전에서 잡은 것, 평소 값과 달라진 것 */
    private fun known(f: dev.semanti.scan.core.diag.Facts, model: String) = AppGraph.conn.value.let { c -> f.copy(past = runCatching { dev.semanti.scan.core.diag.Learned.from(AppGraph.cases.value, brand = c.brand.label, model = model, vin11 = c.vin?.take(11) ?: "", kind = f.kind) }.getOrDefault(emptyList()), trip = TripRunner.recent(c.vin, TripRunner.carName())) }.let { UsualBook.meet(it) }

    /** 읽는 중이면 그만 읽고 지금까지 읽은 것으로 결과를 내요 */
    fun skip() { if (ScanRunner.state.value.running) ScanRunner.stop() else stop = true }
    /** 다른 차에 꽂았으면 앞 차의 진단을 닫아요(지난 진단에 남아 있어요) */
    fun leaveOldCar(vin: String?, sure: Boolean = false) { val st = state.value; if (st.phase == Phase.RESULT && (sure || st.vin != null && vin != null && st.vin != vin) || sure && st.phase == Phase.IDLE && st.chat.isNotEmpty()) reset() }
    fun reset() { turn++; stopAi(); agent = null; state.value = State() }
    /** 진단을 닫을 때마다 늘어나요. 앞 차를 보고 쓰던 AI 답이 늦게 와서 다음 차의 대화에 끼지 않게 */
    @Volatile private var turn = 0
    /** 코드는 없지만 벗어난 값이 있을 때: 그 값을 고장으로 보고 원인을 좁혀요 */
    fun look(family: String) {
        state.update { s -> val n = s.session?.let { it.copy(facts = it.facts.copy(look = it.facts.look + family)) } ?: return; s.copy(session = n, problem = n.problems.firstOrNull { p -> p.families.any { it.id == family } }?.id) }
        FieldLog.event("AI 진단", "값으로 원인 찾기: ${Kb.default.byId[family]?.title}"); save(); autoOpinion()
    }
    /** 평소와 다르다고 나온 값이 실은 정상일 때(부품을 갈았거나 조건이 달랐을 때) */
    fun usualIsFine() { val s = state.value.session ?: return; UsualBook.accept(s.facts); state.update { it.copy(session = s.copy(facts = s.facts.copy(usual = emptyList()))) }; dev.semanti.scan.ui.Ui.snack("지금 값을 이 차의 새 평소 값으로 남겼어요") }
    fun pick(problem: String) { state.update { it.copy(problem = problem, measuring = null) }; autoOpinion() }

    // ── 확인 시험 ──

    fun answer(test: DiagTest, outcome: String, detail: String = "") {
        val v = state.value.view ?: return
        apply(v.problem.id, test, outcome, detail)
    }
    private fun apply(pid: String, test: DiagTest, outcome: String, detail: String, facts: dev.semanti.scan.core.diag.Facts? = null) {
        state.update { s -> s.session?.let { d -> s.copy(session = (if (facts != null) d.copy(facts = facts) else d).answer(Answer(pid, test.id, outcome, detail)), measuring = null, opinions = s.opinions - pid) } ?: s }
        FieldLog.event("AI 진단", "확인: ${test.title} → ${test.outcomes.firstOrNull { it.key == outcome }?.label} $detail")
        save()
    }
    fun undo() { state.update { s -> s.copy(session = s.session?.undo(), measuring = null) }; save() }

    /** 앱이 직접 재는 시험. 화면에 조건(회전수)과 진행이 보여요 */
    fun measure(test: DiagTest, title: String) { val pid = state.value.view?.problem?.id ?: return; scope.launch { measureNow(pid, test, title) } }
    private fun measureNow(pid: String, test: DiagTest, title: String): Measure.Result {
        val s = state.value.session ?: return Measure.Result(null, "진단을 먼저 시작해 주세요")
        stop = false
        state.update { it.copy(measuring = Measuring(pid, test, title)) }
        var ses: Guiding.Session? = null
        val r = runCatching {
            if (Measure.needsCapture(test)) {
                if (androidx.core.content.ContextCompat.checkSelfPermission(AppGraph.app, android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) Measure.Result(null, "마이크 권한이 필요해요. '다시 재기'를 누르고 허용해 주세요")
                else Measure.capture(test, GuidedCapture.run(GuidePresets.build(test.special!!.substringAfter(':'))))
            } else { ses = Guiding.open(title, "diag", stop = ::stopMeasure); Measure.run(AppGraph.link(), test, s.facts, { stop }, { g -> ses?.show(g) }, relink = { BatteryRunner.relink { stop } }) }
        }.getOrElse { Measure.Result(null, it.message ?: "재지 못했어요") }
        ses?.close(if (stop) null else if (r.outcome == null) "못 쟀어요. 화면을 봐 주세요" else "다 쟀어요. " + test.outcomes.firstOrNull { it.key == r.outcome }?.label.orEmpty())
        if (r.outcome == null) state.update { it.copy(measuring = it.measuring?.copy(fail = r.detail)) } else apply(pid, test, r.outcome!!, r.detail, r.facts)
        return r
    }
    fun stopMeasure() { stop = true; GuidedCapture.cancel(); state.update { if (it.measuring?.fail != null) it.copy(measuring = null) else it } }

    /** 센서만 다시 재서 근거를 새로 계산해요(답한 시험은 그대로) */
    fun resample() {
        val s = state.value.session ?: return; val e = AppGraph.elm ?: return say("진단기가 연결되지 않았어요")
        if (state.value.phase == Phase.READING) return
        scope.launch {
            stop = false; cold = false; state.update { it.copy(phase = Phase.READING, steps = Collector.PLAN.map { (k, t) -> Collector.Step(k, t, Collector.State.SKIP) }) }
            val f = runCatching { AppGraph.wakeCar(e, "AI 진단", "키를 켜고 시동을 걸어 주세요", "diag", stopped = { stop }); Collector.collect(e, AppGraph.lastReport.value ?: error("고장코드 결과가 없어요"), s.facts.vehicle, s.facts.displacementL, s.facts.mileageKm, s.facts.symptom, s.facts.note, stop = { stop }, waitS = WAIT, skip = { cold }, onGuide = Ask()::show) { st -> state.update { x -> x.copy(steps = x.steps.map { if (it.id == st.id) st else it }) } } }
            state.update { x -> x.copy(phase = Phase.RESULT, session = f.getOrNull()?.let { s.copy(facts = known(it, AppGraph.currentVehicle.value?.model ?: AppGraph.settings.vehicleModel).copy(look = s.facts.look)) } ?: s, error = f.exceptionOrNull()?.message, opinions = emptyMap(), offline = x.offline.takeIf { f.isFailure }) }
            save()
        }
    }
    private fun say(t: String) = state.update { it.copy(error = t) }
    private fun ago(at: Long) = ((System.currentTimeMillis() - at) / 60_000).let { m -> if (m < 1) "방금 전" else if (m < 60) "${m}분 전" else if (m < 24 * 60) "${m / 60}시간 전" else "${m / 60 / 24}일 전" }

    // ── AI 소견 ──

    private fun autoOpinion() {
        val ai = AiEngine.current(AppGraph.app) ?: return; val v = state.value.view ?: return
        // 후보를 고를 만한 모델만 알아서 불러요. 작은 모델은 질문할 때만
        if (ai.smart >= 3 && v.problem.id !in state.value.opinions && state.value.aiBusy == null) opinion()
    }

    fun opinion() {
        val s = state.value.session ?: return; val v = state.value.view ?: return
        val ai = AiEngine.current(AppGraph.app) ?: return
        val me = turn; val id = state.value.id
        withAi("소견 정리") {
            if (me != turn || state.value.id != id) return@withAi   // 기다리는 사이에 진단을 새로 시작했어요
            val t0 = System.currentTimeMillis()
            val text = ai.complete(Advisor.opinion(s, v, ai.smart, easy)) { p -> state.update { it.copy(aiPartial = p) } }
            val op = Advisor.parse(text, v)?.copy(model = ai.label, seconds = (System.currentTimeMillis() - t0) / 1000.0) ?: error("AI 답을 읽지 못했어요")
            state.update { x -> if (me != turn || x.id != id) x else x.copy(opinions = x.opinions + (v.problem.id to op), session = x.session?.let { d -> if (op.picks.isEmpty()) d else d.vote(v.problem.id, op.picks.map { it.first }, if (ai.smart >= 4) 1.6 else 0.8) }) }
            save()
        }
    }

    /** 손님에게 보낼 설명문 */
    fun customerNote() {
        val s = state.value.session ?: return; val v = state.value.view ?: return
        val plain = Advisor.plainCustomer(s, v); val ai = AiEngine.current(AppGraph.app)
        if (ai == null || ai.smart < 2) { state.update { it.copy(customer = plain, customerBy = "") }; return }
        val me = turn
        withAi("손님 설명 쓰기") {
            val ask = Advisor.customerNote(s, v); val t = ai.complete(ask) { p -> state.update { it.copy(aiPartial = p) } }
            val own = t.length < 20 || Advisor.strangeNumbers(t, ask.user).isNotEmpty(); state.update { if (me != turn) it else it.copy(customer = if (own) plain else t, customerBy = if (own) "" else ai.label) }
        }
    }
    fun closeCustomer() = state.update { it.copy(customer = null) }

    private fun withAi(name: String, block: () -> Unit) {
        // 거의 같은 순간에 둘이 들어와도 하나만 먼저 하고, 나머지는 버리지 않고 기다려요
        var mine = false; state.update { s -> mine = s.aiBusy == null; if (mine) s.copy(aiBusy = name, aiPartial = "", aiSince = System.currentTimeMillis(), aiError = null) else s }
        if (!mine) { later { withAi(name, block) }; return }
        val me = turn; halt = false
        scope.launch {
            LocalAgent.onStatus = { st -> state.update { if (me == turn) it.copy(aiBusy = st) else it } }
            val r = runCatching(block)
            LocalAgent.onStatus = null
            val bad = r.exceptionOrNull()?.takeIf { it !is java.util.concurrent.CancellationException && !halt }   // 사람이 멈춘 것은 오류가 아니에요
            state.update { if (me == turn) it.copy(aiBusy = null, aiPartial = "", aiError = bad?.message?.take(400)) else it }
            bad?.let { FieldLog.event("오류", "AI: ${it.message?.take(300)}") }
        }
    }
    fun stopAi() { halt = true; LocalAgent.cancel(); Http.stopAsk() }
    /** 사람이 '멈추기'를 눌렀는지. 멈춘 것은 오류로 알리지 않아요 */
    @Volatile private var halt = false

    // ── 질문 ──

    /** AI 가 다른 답을 쓰는 동안 온 사진과 말을 버리지 않아요. 끝나면 이어서 해요 */
    private fun later(then: () -> Unit): Boolean { if (state.value.aiBusy == null) return false
        scope.launch { if (kotlinx.coroutines.withTimeoutOrNull(900_000) { state.first { it.aiBusy == null } } != null) then() }; return true }

    /** aloud 면 답을 소리 내어 읽어 줘요(말로 물었을 때). 돌려주는 값은 바로 시작했는지(false 면 앞 답이 끝난 뒤에 해요) */
    fun ask(q: String, aloud: Boolean = false): Boolean { if (q.isBlank()) return true; if (later { ask(q, aloud) }) return false; askNow(q, aloud); return true }
    private fun askNow(q: String, aloud: Boolean) {
        if (aloud) scope.launch { val n = state.value.chat.size; kotlinx.coroutines.withTimeoutOrNull(900_000) { state.first { s -> s.aiBusy == null && s.chat.lastOrNull()?.let { !it.mine && (s.chat.size > n || it !== s.chat.getOrNull(n)) } == true } }?.let { s -> s.chat.last().let { Voice.say(it.text) } } }
        state.update { it.copy(chat = (it.chat + Line(true, q)).takeLast(60)) }
        val me = turn; fun reply(l: Line) = state.update { if (me == turn) it.copy(chat = (it.chat + l).takeLast(60)) else it }
        // "코일 갈아도 그대로야" 처럼 이미 바꾼 부품을 말하면, 확인한 것으로 적어 둘지 물어봐요
        state.value.view?.let { v -> Replaced.from(q, v.candidates.map { it.key }).filter { id -> v.done.none { it.first.id == Replaced.ID + id } }.take(2).forEach { id -> val name = Replaced.part(v.candidates.first { it.key == id }.name)
            reply(Line(false, "${Advisor.josa(name, "은", "는")} 이미 바꿔 봤는데 그대로인 거죠? 적어 두면 순위를 다시 계산해요.", pick = Triple(Replaced.ID + id, Replaced.SAME, "네, 바꿔도 그대로예요"))) } }
        dev.semanti.scan.core.diag.Limits.stop(q)?.let { reply(Line(false, it.say)); return }   // 법으로 막힌 일은 어느 AI 에게도 넘기지 않아요
        // 일반인용: 불이나 브레이크처럼 급한 말은 AI 를 기다리지 않고 바로 답하고, 자주 묻는 말도 작은 모델에게 맡기지 않아요
        val faq = if (easy) Plain.default.faq(q, state.value.session != null, kindOf(AppGraph.currentVehicle.value) == EngineKind.EV) else null
        if (faq != null && (faq.urgent || (AiEngine.current(AppGraph.app)?.smart ?: 0) <= 2)) { reply(Line(false, faq.answer + ".", go = faq.go)); return }
        Router.fixed(q)?.let { f -> reply(Line(false, (if (easy) Plain.default.reply(q, state.value.session, state.value.view, general = false) else null) ?: f)); return }
        // "손님한테 뭐라고 해?" 는 손님 설명 쓰기로
        if (!easy && state.value.view != null && Regex("손님.*(뭐라|설명|말하|말해|전해|얘기|이야기)").containsMatchIn(q)) { reply(Line(false, "손님에게 보낼 글을 써서 띄울게요. 다시 보려면 아래 '손님 설명'을 누르세요.")); customerNote(); return }
        withAi("질문 살펴보는 중") {
            val t0 = System.currentTimeMillis(); val ai = AiEngine.current(AppGraph.app); val st = state.value
            var route = Router.route(q)
            // 방법을 묻는 말이면 진단을 새로 시작하거나 화면만 열어 주지 않고 수첩으로 답한 뒤, 그 일은 단추로 붙여요
            val next = Router.next(route)?.takeIf { Router.how(q) && Advisor.notesFor(q, null, null, 1).isNotEmpty() && (!easy || it.second.startsWith("diag:") || it.second == "tool:recall") }
                ?.let { n -> if (easy && n.second.startsWith("diag:")) Plain.default.symptom(n.second.removePrefix("diag:"))?.let { "'${it.title}'부터 점검하기" to n.second } ?: n else n }
            if (next != null || Router.care(q) && Advisor.notesFor(q, null, null, 1).isNotEmpty()) route = null
            val going = if (easy) easyGo(route, q) else go(route, q)
            if (going != null) { reply(going); return@withAi }
            // 테슬라: 이미 들은 값에서 골라요. 아직 없으면 연결 화면으로
            val tesla = if (TeslaRunner.active) TeslaAsk.read(q, route?.need, TeslaRunner.state.value.snap).takeIf { next == null && !Router.how(q) } else null
            if (tesla != null && tesla.verdict == TeslaAsk.NONE) { reply(Line(false, "아직 테슬라에서 읽은 값이 없어요. 블루투스나 어댑터 케이블로 먼저 연결해 주세요.", go = "테슬라 연결" to "tool:tesla:0")); return@withAi }
            if (ai != null && ai.backend != null) { reply(cloud(ai, q, t0)); return@withAi }
            // 낱말로 못 갈랐고 진단 중도 아니면, 무엇을 읽어야 하는지 AI 에게 고르게 해요(정해진 말 가운데서만)
            if (route == null && next == null && st.session == null && ai != null && ai.smart >= 2 && !Router.how(q) && !Advisor.knows(q)) {
                val pick = runCatching { Json.parse(ai.complete(Router.classify(q))).obj()["need"]?.toString() }.getOrNull()
                Router.CHOICES[pick]?.takeIf { it != Need.NONE && it != Need.DIAGNOSE }?.let { route = Route(it) }
            }
            val r = route
            val read = tesla ?: r?.takeIf { !TeslaRunner.active || it.need == Need.CODE }?.takeIf { it.need != Need.DIAGNOSE }?.let { x ->
                state.update { it.copy(aiBusy = "${x.need.label} 읽는 중") }
                if (x.need != Need.CODE) runCatching { AppGraph.link() }
                if (x.need != Need.CODE && x.need != Need.BATTERY) AppGraph.elm?.let { e -> runCatching { AppGraph.ensureCar(e) } }
                runCatching { Reads.run(AppGraph.elm.takeIf { !TeslaRunner.active }, x, freshReport(), AppGraph.settings.displacementL.toDoubleOrNull(), AppGraph.currentVehicle.value?.title ?: "") }.getOrElse { e -> ReadOut(x.need.label, "읽지 못했어요: ${e.message}", emptyList()) }
            }
            if (r != null && r.need != Need.DIAGNOSE && read == null && !TeslaRunner.active) { reply(Line(false, "차와 연결해야 읽을 수 있어요. 아래 '통신 연결'을 눌러 주세요.", go = "통신 연결" to "connect")); return@withAi }
            // 일반인용: 타도 되는지, 정비소에 뭐라고 할지처럼 화면에 이미 답이 있는 말은 작은 모델에게 다시 쓰게 하지 않아요
            if (easy && (read == null || r?.need == Need.CODE) && (ai == null || ai.smart <= 2)) Plain.default.reply(q, st.session, st.view, kind = st.session?.facts?.kind ?: EngineKind.current, general = false)?.let { reply(Line(false, it)); return@withAi }
            // 규칙이 이미 답을 아는 질문은 작은 모델에게 다시 쓰게 하지 않아요(값을 틀리게 옮길 수 있어서)
            if (ai == null || (read != null && ai.smart < 2) || read == null && Advisor.verbatim(q, ai.smart) && Advisor.notesFor(q, st.view, null, 1, st.session).isNotEmpty()) {
                reply(if (read != null) ruleRead(q, read, st) else ruleAnswer(q, st).let { if (next != null) it.copy(go = next) else it }); return@withAi
            }
            val before = state.value.chat.dropLast(1).zipWithNext().filter { (a, b) -> a.mine && !b.mine }.map { (a, b) -> a.text to b.text }
            val man = if (read == null || r?.need == Need.CODE) AppGraph.manual.passages(q).map { "${it.doc} ${it.page}쪽" to it.text } else emptyList()
            val ses = st.session.takeIf { read == null || r?.need == Need.CODE }; val vw = st.view.takeIf { read == null || r?.need == Need.CODE }
            state.update { it.copy(aiBusy = "정비 수첩 찾는 중") }
            val notes = Advisor.notesFor(q, vw, read, ai.smart, ses, before = before.lastOrNull()?.first)
            val ask = Advisor.question(ses, vw, q, read, AppGraph.currentVehicle.value?.title ?: "", ai.smart, before, manual = man, notes = notes, owner = easy)
            val txt = Advisor.fill(Advisor.tidy(ai.complete(if (Ui.shop) ask.copy(system = ask.system + " " + Jargon.AI_STYLE) else ask) { p -> state.update { it.copy(aiPartial = p) } }, 900), notes, ai.smart)
            reply(Line(false, txt.ifBlank { read?.verdict ?: "답을 만들지 못했어요. 조금 다르게 물어봐 주세요." }, read, model = ai.label, odd = Advisor.strangeNumbers(txt, ask.user), seconds = (System.currentTimeMillis() - t0) / 1000.0, notes = notes.map { it.title }, go = next))
        }
    }
    /** 사진으로 묻기. 지금 하던 확인이 눈으로 보는 것이면 그 결과까지 골라 줘요 */
    fun askPhoto(jpeg: ByteArray, q: String): Boolean { if (later { askPhoto(jpeg, q) }) return false; photoNow(jpeg, q); return true }
    private fun photoNow(jpeg: ByteArray, q: String) {
        val me = turn; fun reply(l: Line) = state.update { if (me == turn) it.copy(chat = (it.chat + l).takeLast(60)) else it }
        state.update { it.copy(chat = (it.chat + Line(true, q.ifBlank { "이 사진 봐 줘" }, photo = jpeg)).takeLast(60)) }
        dev.semanti.scan.core.diag.Limits.stop(q)?.let { return reply(Line(false, it.say)) }
        val ai = AiEngine.current(AppGraph.app) ?: return reply(Line(false, "사진은 AI 가 있어야 볼 수 있어요. 사진을 보는 모델(Gemma 4)이나 Claude 를 골라 주세요.", go = "AI 고르기" to "settings:ai"))
        withAi("사진 보는 중") {
            val t0 = System.currentTimeMillis()
            if (!ai.sees) { reply(Line(false, "지금 고른 ${ai.label} 는 사진을 못 봐요. Gemma 4 나 Claude 로 바꾸면 볼 수 있어요.", go = "AI 바꾸기" to "settings:ai")); return@withAi }
            val st = state.value; val test = st.view?.tests?.firstOrNull()?.takeIf { st.measuring == null && !it.test.auto && st.view?.settled != true && (!easy || Plain.default.check(it.test) != null) }
            val ask = Advisor.photo(st.session, st.view, q, test, ai.smart, jpeg, easy)
            val r = Advisor.parsePhoto(ai.complete(ask) { p -> state.update { it.copy(aiPartial = p) } }, test)
            reply(Line(false, r.text, model = ai.label, seconds = (System.currentTimeMillis() - t0) / 1000.0, odd = Advisor.strangeNumbers(r.text, ask.user), pick = r.outcome?.let { o -> test?.let { Triple(it.test.id, o.key, o.label) } }))
        }
    }
    /** 사진에서 고른 결과를 지금 확인의 답으로 넣어요 */
    fun takePick(p: Triple<String, String, String>) {
        if (p.first.startsWith(Replaced.ID)) { Kb.default.test(p.first)?.let { answer(it, p.second) }; return }
        val t = state.value.view?.tests?.firstOrNull { it.test.id == p.first }?.test ?: return; answer(t, p.second, "사진으로 봄") }
    /** 지금 누를 수 있는 제안인지(진단이 바뀌었거나 이미 답했으면 아니에요) */
    fun canPick(p: Triple<String, String, String>, v: ProblemView?) = v != null && if (p.first.startsWith(Replaced.ID)) v.done.none { it.first.id == p.first } && v.candidates.any { Replaced.ID + it.key == p.first } else v.tests.any { it.test.id == p.first }

    /** AI 없이 읽은 값으로 답하기. 방법까지 물었으면 수첩의 헛교환 주의를 덧붙여요 */
    private fun ruleRead(q: String, read: ReadOut, st: State): Line { if (easy) return Line(false, Plain.default.reply(q, null, null).takeIf { read.title.matches(Regex("[PCBU][0-9A-F]{4}.*")) } ?: read.verdict, read.takeIf { r -> r.rows.size <= 4 }); val n = Advisor.notesFor(q, st.view, read, 1, st.session).firstOrNull()
        return Line(false, read.verdict + (n?.let { "\n\n**${it.key}** ${it.shop}\n\n**헛교환·주의** ${it.trap}" } ?: ""), read, notes = listOfNotNull(n?.title)) }
    /** 정비지침서 화면(사용자가 '보여 주기'를 누른 것)을 앱 안 AI 로 정리해요 */
    fun readPage() {
        val p = AppGraph.manualPage.value ?: return; val ai = AiEngine.current(AppGraph.app) ?: return
        val codes = AppGraph.lastReport.value?.let { r -> (r.obdDtcs.map { it.code } + r.systems.flatMap { s -> s.dtcs.map { it.code } }).distinct() }.orEmpty()
        state.update { it.copy(chat = (it.chat + Line(true, "정비지침서 화면 정리: ${p["title"]}")).takeLast(60)) }
        withAi("지침서 읽는 중") {
            val t0 = System.currentTimeMillis()
            val top = state.value.view?.shown?.take(2)?.map { it.name }.orEmpty()
            val ask = Advisor.page(p["title"]?.toString() ?: "", p["text"]?.toString() ?: "", (codes + top).take(6), if (ai.smart >= 4) 16000 else 3000)
            val txt = Advisor.lines(ai.complete(ask) { t -> state.update { it.copy(aiPartial = t) } })
            state.update { it.copy(chat = (it.chat + Line(false, txt.ifBlank { "이 화면에서 정리할 내용을 찾지 못했어요." }, model = ai.label, odd = Advisor.strangeNumbers(txt, ask.user), seconds = (System.currentTimeMillis() - t0) / 1000.0)).takeLast(60)) }
        }
    }
    private object Ui { val shop get() = AppGraph.settings.termStyle == "shop" && !AppGraph.settings.easy }

    /** 일반인용: 스캐너 화면 대신 쉬운 화면으로 보내거나 지금 결과로 답해요. null 이면 하던 대로 값을 읽거나 AI 에게 물어요 */
    private fun easyGo(r: Route?, q: String): Line? { val st = state.value; val p = Plain.default
        if (TeslaRunner.active) return go(r, q)
        // 낱말로 못 갈랐어도 "어디가 고장이야?"는 점검 결과를 묻는 말이에요
        val need = r?.need ?: if (Plain.asksAll(q)) Need.CODES else if (st.session == null && Plain.asksResult(q)) return Line(false, "아직 점검한 결과가 없어서 알 수 없어요. 차를 먼저 점검해 주세요.", go = "차 전체 점검" to "diag:") else null
        return when (need) {
            Need.CLEAR -> Line(false, "고장 기록은 고친 다음에 지우는 게 좋아요. 고치지 않고 지우면 경고등이 곧 다시 켜지고, 정비사가 볼 기록도 없어져요. 점검 결과 아래쪽 '고친 다음에 기록 지우기'에서 길게 누르면 지워져요.")
            Need.ACTUATOR, Need.SPECIAL -> Line(false, "부품을 움직이거나 설정을 바꾸는 일은 전문가용에만 있어요. 잘못하면 차가 움직이거나 설정이 틀어질 수 있어서 정비소에 맡기는 게 안전해요.", go = "쓰는 방식" to "settings:mode")
            Need.EMISSION -> Line(false, "정기검사에 붙을 수 있을지 미리 볼 수 있어요.", go = "정기검사 미리 보기" to "tool:obd:0")
            Need.SOUND -> Line(false, "어떤 소리인지 골라 주시면 거기서부터 찾아 볼게요.", go = "증상 고르기" to "symptoms")
            Need.CODES, Need.SENSORS, Need.MISFIRE, Need.FREEZE -> st.session?.let { Line(false, p.summary(it)) }
                ?: Line(false, "차를 점검해서 알려 드릴게요.").also { scope.launch { startNow(null, "", null) } }
            Need.DIAGNOSE -> { val sym = r?.symptom; val stop = sym?.let { p.danger(it.id) }
                if (st.session != null && sym == null) Line(false, p.summary(st.session))
                else if (st.session != null && sym?.id == st.session.facts.symptom) stop?.let { Line(false, it) }
                // 타면 안 되는 증상은 그 말부터 해요. 읽는 화면으로 넘어가면 못 보니 점검은 단추로
                else if (stop != null) Line(false, "$stop 세운 다음에 점검하면 왜 그런지 찾아 볼 수 있어요.", go = "이 증상으로 점검" to "diag:${sym.id}")
                else { scope.launch { startNow(sym?.id, q, null) }; Line(false, (sym?.let { "'${p.symptom(it.id)?.title ?: it.title}' 증상부터 볼게요. " } ?: "") + "차를 점검해서 알려 드릴게요.") } }
            Need.RECALL -> goMore(r, q)
            else -> null
        }
    }

    /** 다른 화면에서 해야 하는 일은 말로 답하지 않고 그 화면을 열어 줘요 */
    private fun go(r: Route?, q: String): Line? = when (r?.need) {
        Need.CLEAR, Need.ACTUATOR, Need.SPECIAL -> if (TeslaRunner.active) Line(false, "테슬라에는 명령을 보내지 않아요. 경고는 고치면 저절로 사라지고, 부품 시험과 학습은 차 화면의 서비스 모드에서 해요.", go = "테슬라 화면" to "tool:tesla:1") else goCar(r.need)
        else -> goMore(r, q)
    }
    private fun goCar(n: Need): Line? = when (n) {
        Need.CLEAR -> Line(false, "소거는 고장코드 화면에서 '소거'를 길게 눌러야 돼요. 지우면 고장상황 데이터도 사라지니 원인을 먼저 보세요.", go = "고장코드 화면" to "scan")
        Need.ACTUATOR -> Line(false, "부품을 움직이는 시험은 강제구동 화면에서 직접 길게 눌러야 시작돼요.", go = "강제구동" to "tool:actuator")
        Need.SPECIAL -> Line(false, "학습·영점·재생 같은 작업은 부가기능에 있어요.", go = "부가기능" to "tool:special")
        else -> null
    }
    private fun goMore(r: Route?, q: String): Line? = when (r?.need) {
        Need.RECALL -> Line(false, "리콜·무상수리는 차대번호로 조회해요.", go = "리콜 조회" to "tool:recall")
        Need.SOUND -> Line(false, "기기를 어디에 두고 언제 무엇을 할지 화면이 안내해 줘요.", go = "소리·진동" to "tool:nvh")
        Need.DIAGNOSE -> { val sym = r.symptom
            // 이미 같은 증상을 보고 있으면 이어서 답해요
            if (state.value.session != null && (sym == null || sym.id == state.value.session?.facts?.symptom)) null
            else { scope.launch { startNow(sym?.id, q, null) }; Line(false, (sym?.let { "'${it.title}' 증상으로 " } ?: "") + "진단을 시작했어요. 차에서 값을 읽고 원인 순서를 보여 드릴게요.") } }
        else -> null
    }

    /** AI 가 없을 때: 진단 결과와 정비 지식에서 바로 답해요 */
    private fun ruleAnswer(q: String, st: State): Line {
        val v = st.view; val s = st.session
        if (easy) return Plain.default.reply(q, s, v, kind = s?.facts?.kind ?: EngineKind.current)?.let { Line(false, it) }
            ?: Line(false, "이 질문은 AI 가 있어야 답할 수 있어요. 환경설정 › AI 에서 하나 골라 두면 자유롭게 물어볼 수 있어요. 증상, 고장코드, '이대로 타도 돼요?' 같은 말은 AI 없이도 답해 드려요.", go = "AI 고르기" to "settings:ai")
        val t = q.replace(" ", "")
        if (v != null && s != null) {
            if (Advisor.asksRepair(q) && Kb.default.search(q, 1, s.facts.kind).none { k -> v.shown.none { it.id == k.id } })
                return Line(false, (if (v.top.confirmed) "" else "아직 원인이 확정되지 않았어요. ${v.tests.firstOrNull()?.let { "'${it.title}' 부터 하고 " } ?: ""}바꾸는 게 좋아요.\n") + "${v.top.name}: ${v.top.fix}. 고친 뒤 ${v.top.after}")
            if (listOf("타도", "운행", "몰아도", "괜찮").any { it in t }) s.kb.drive(v.problem.families.map { it.id })?.let { return Line(false, "${it.label} · ${it.text}") }
            if (listOf("뭐부터", "먼저", "다음", "어떻게확인", "확인").any { it in t }) v.tests.firstOrNull()?.let { return Line(false, "'${it.title}' 부터 하세요. ${it.test.how}") }
        }
        // 수첩에 맞는 장이 있으면 그 장을 그대로 보여 줘요
        Advisor.notesFor(q, v, null, 1, s, before = st.chat.dropLast(1).lastOrNull { it.mine }?.text).firstOrNull()?.let { n -> return Line(false, "**${n.key}**\n\n${n.shop}\n\n**헛교환·주의** ${n.trap}\n\n**기준** ${n.spec}", notes = listOf(n.title)) }
        val k = Kb.default.search(q, 2, s?.facts?.kind ?: EngineKind.current)
        if (k.isNotEmpty()) return Line(false, k.joinToString("\n") { "${it.name}: " + if (Advisor.asksRepair(q)) "${it.fix}. 고친 뒤 ${it.after}" else "${it.why}. ${it.how}" })
        return Line(false, (if (v != null) Advisor.plain(s!!, v) + "\n" else "") + "자유롭게 묻고 답하려면 아래 'AI 바꾸기'에서 AI 를 골라 주세요. 코드(P0171)·증상·센서 이름은 AI 없이도 물어볼 수 있어요.")
    }

    /** API·집 컴퓨터의 큰 모델: 도구를 직접 쓰게 하고, 지금 진단을 함께 넘겨요 */
    private fun cloud(ai: AiEngine, q: String, t0: Long): Line {
        val ctx = listOf(if (easy) Plain.AUDIENCE else if (Ui.shop) Jargon.AI_STYLE else "", AppGraph.vehicleContext(), state.value.session?.let { "The tablet is showing this diagnosis right now (same object as the diagnose tool, action=state). Build on it:\n" + Json.stringify(it.toMap()).take(14000) } ?: "").filter { it.isNotBlank() }.joinToString("\n")
        val key = "${ai.modelId}|$easy|${state.value.id}|${state.value.session?.answers?.size}"
        if (agent == null || agentKey != key) { agent = AgentLoop(ai.backend!!, AppGraph.tools, extraSystem = ctx).also { n -> n.halted = { halt }; agent?.history?.takeLast(8)?.dropWhile { it !is dev.semanti.scan.core.agent.Turn.User }?.let { h -> n.history += h } }; agentKey = key }
        val txt = agent!!.ask(q) { ev -> state.update { it.copy(aiBusy = if (ev.startsWith("도구: ")) ev.replace("도구: ", "확인 중 · ") else "답 쓰는 중", aiPartial = if (ev.startsWith("도구: ")) it.aiPartial else ev) } }
        return Line(false, txt, model = ai.label, seconds = (System.currentTimeMillis() - t0) / 1000.0)
    }

    // ── 기록·넘기기 ──

    private fun save() {
        val st = state.value; val s = st.session ?: return; val v = st.view ?: return
        val op = st.opinions[v.problem.id]; val ai = if (op != null) AiEngine.current(AppGraph.app) else null
        runCatching {
            AppGraph.saveDiagnosis(AiDiagnosis("dx_${st.id}", st.id, op?.model ?: "앱 규칙", ai?.via ?: "rule", false, st.vin?.take(11) ?: "", v.problem.codes.map { it.code }.distinct(),
                op?.summary?.ifBlank { null } ?: Advisor.plain(s, v), v.shown.take(5).map { it.name }))
            val row = linkedMapOf<String, Any?>("id" to st.id, "at" to st.id, "car" to s.facts.vehicle) + s.toMap()
            log.value = (listOf(row) + log.value.filter { (it["id"] as? Number)?.toLong() != st.id }).take(60)
            logFile().put(Json.stringify(log.value))
        }.onFailure { FieldLog.event("오류", "진단 저장: ${it.message}") }
    }

    /** 정비 기록으로: 증상·코드·근거·확인한 시험을 채운 새 기록을 만들어요 */
    fun toRepair() {
        val st = state.value; val s = st.session ?: return; val v = st.view ?: return; val c = AppGraph.conn.value
        repairDraft.value = RepairCase("case_${System.currentTimeMillis()}", System.currentTimeMillis(), c.vin?.take(11) ?: "", c.brand.label, AppGraph.settings.vehicleModel, c.modelYear, s.facts.mileageKm,
            v.problem.codes.map { it.code }.distinct(), listOfNotNull(s.facts.symptom?.let { s.kb.byId[it]?.title }, s.facts.note.ifBlank { null }).joinToString(" · "),
            (v.evidence.map { it.text } + v.done.mapIndexed { i, (t, o) -> "${t.title}: ${o.label} ${v.doneDetail[i]}".trim() }).joinToString("\n"), "", if (v.top.confirmed) v.top.name else "",
            beforeScanId = AppGraph.beforeScan(), diagnoses = AppGraph.diagnoses.value.filter { it.id == "dx_${st.id}" }, cause = if (v.top.confirmed) v.top.id else "")
    }

    /** Claude 앱에 넘길 글 */
    fun handoff(): String {
        val s = state.value.session ?: return "차 전체를 진단해 줘. Semanti Scan 의 diagnose 도구(action=start)로 시작해."
        val on = AppGraph.bridge.value.connected
        return "내 기기의 Semanti Scan 이 이 차를 읽고 원인 순서를 정리했어. 근거를 검토해서 순위가 맞는지, 빠진 원인이 있는지 말해 주고 다음 확인을 하나씩 안내해 줘." +
            (if (on) " diagnose 도구(action=state / answer / measure)로 기기 화면과 같은 진단을 이어서 쓸 수 있어." else "") + "\n" + Json.stringify(s.toMap())
    }

    // ── AI 도구(MCP)에서 부를 때 ──

    fun tool(action: String, a: Map<String, Any?>): Map<String, Any?>? {
        fun ses() = state.value.session ?: throw IllegalArgumentException("먼저 action=start 로 진단을 시작해 주세요")
        fun test() = Kb.default.test(a["test"].toString()) ?: throw IllegalArgumentException("없는 시험이에요: ${a["test"]}")
        when (action) {
            // 시동을 기다리거나 안내대로 따라 하는 동안은 오래 걸려요
            "start" -> { val note = listOfNotNull(a["symptom"] as? String, a["note"] as? String).joinToString(" ").trim()
                return LongTask.run("start $note") { startNow(null, note, null) ?: throw IllegalStateException(state.value.error ?: "진단을 시작하지 못했어요"); ses().toMap() } }
            "answer" -> { ses(); val t = test(); val o = t.outcomes.firstOrNull { it.key == a["outcome"] || it.label == a["outcome"] } ?: throw IllegalArgumentException("결과는 ${t.outcomes.joinToString { it.key + "=" + it.label }} 가운데 하나예요")
                apply(a["problem"] as? String ?: ses().problems.first().id, t, o.key, "") }
            "measure" -> { ses(); val t = test(); if (!t.auto) throw IllegalArgumentException("앱이 재는 시험이 아니에요. 사용자에게 부탁하고 action=answer 로 넣어 주세요")
                val pid = a["problem"] as? String ?: ses().problems.first().id
                return LongTask.run("measure $pid ${t.id}") { val r = measureNow(pid, t, t.title); if (r.outcome == null) mapOf("measured" to false, "reason" to r.detail) else ses().toMap() } }
            "undo" -> undo()
            else -> ses()
        }
        return ses().toMap()
    }
}
