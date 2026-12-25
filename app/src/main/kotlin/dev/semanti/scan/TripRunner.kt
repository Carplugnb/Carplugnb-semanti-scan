package dev.semanti.scan

import dev.semanti.scan.core.diag.Collector
import dev.semanti.scan.core.diag.Trip
import dev.semanti.scan.core.diag.TripEvent
import dev.semanti.scan.core.diag.TripWatch
import dev.semanti.scan.core.json.Json
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj
import dev.semanti.scan.core.json.put
import dev.semanti.scan.core.obd.Dtc
import dev.semanti.scan.core.obd.EngineKind
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.PidPace
import dev.semanti.scan.core.obd.Pids
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** 시운전 감시: 달리는 동안 값을 계속 읽어 [TripWatch] 에 넘기고, 잡은 이상을 알리고, 끝나면 남겨 둬요. 화면을 떠나도 이어져요 */
object TripRunner {
    data class State(val running: Boolean = false, val waiting: String? = null, val seconds: Double = 0.0, val km: Double = 0.0, val speed: Int? = null, val rpm: Int? = null, val events: List<TripEvent> = emptyList(),
                     val covered: List<Pair<String, Boolean>> = emptyList(), val error: String? = null, val ended: Boolean = false,
                     /** 끝났을 때의 차. 다른 차로 바꾸면 화면에서 치워요 */
                     val car: String = "")
    data class Saved(val at: Long, val car: String, val vin: String?, val seconds: Double, val km: Double, val covered: List<Pair<String, Boolean>>, val events: List<TripEvent>) {
        fun toMap() = linkedMapOf("at" to at, "car" to car, "vin" to vin, "seconds" to seconds, "km" to km, "covered" to covered.map { mapOf("name" to it.first, "done" to it.second) }, "events" to events.map { it.toMap() })
        companion object {
            private fun num(x: Any?) = (x as? Number)?.toDouble() ?: 0.0
            fun of(m: Map<String, Any?>) = Saved(num(m["at"]).toLong(), m["car"]?.toString() ?: "", m["vin"] as? String, num(m["seconds"]), num(m["km"]), m["covered"].arr().map { it.obj() }.map { it["name"].toString() to (it["done"] == true) }, m["events"].arr().map { TripEvent.fromMap(it.obj()) })
        }
    }
    val state = MutableStateFlow(State())
    /** 지난 시운전(최근 20번) */
    val past = MutableStateFlow<List<Saved>>(emptyList())
    @Volatile private var stop = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private fun file() = File(AppGraph.app.filesDir, "trips.json")
    fun init() { past.value = runCatching { Json.parse(file().readText()).arr().map { Saved.of(it.obj()) } }.getOrElse { emptyList() } }

    /** 이 차로 사흘 안에 한 시운전에서 잡은 것. 진단이 근거로 써요 */
    fun recent(vin: String?, car: String): List<TripEvent> = past.value.firstOrNull { System.currentTimeMillis() - it.at < 3 * 86_400_000L && (if (vin != null && it.vin != null) it.vin == vin else it.car == car) }?.events.orEmpty()

    fun start() {
        if (state.value.running) return
        stop = false; state.value = State(running = true, waiting = "차와 연결하는 중이에요")
        FieldLog.event("시운전", "시작"); TripService.start(AppGraph.app)
        scope.launch { val r = runCatching { drive() }; r.exceptionOrNull()?.let { x -> state.update { it.copy(error = x.message ?: "읽지 못했어요") }; FieldLog.event("오류", "시운전: ${x.message}") }
            AppGraph.demoCar?.demoDrive = false; state.update { it.copy(running = false, waiting = null, ended = it.seconds > 0, car = carName()) } }
    }
    fun finish() { stop = true }

    private fun drive() {
        val e = AppGraph.link(); AppGraph.wakeCar(e, "시운전 감시", "시동을 걸어 주세요", waitS = 90, stopped = { stop })
        val o = ObdService(e); val kind = o.engineGuess().kind; val live = runCatching { o.liveDefs() }.getOrElse { emptyList() }.map { it.key }.toSet()
        val defs = (Trip.fast(kind) + Trip.slow(kind)).distinct().filter { live.isEmpty() || it in live }.mapNotNull { Pids.find(it) }
        if (defs.none { it.key == "rpm" || it.key == "speed" }) error("이 차는 달리는 동안 볼 값(회전수·속도)을 보내지 않아요")
        // 못 읽었으면 null. 처음에 못 읽은 것을 '없음'으로 여기면, 있던 코드가 달리다가 새로 뜬 것처럼 보여요
        fun codes(x: ObdService): Set<String>? = runCatching { (x.readDtcs(Dtc.Kind.STORED) + x.readDtcs(Dtc.Kind.PENDING)).map { it.code }.toSet() }.getOrNull()
        var known = codes(o); val counts = kind.spark && e.protocol.isCan && runCatching { misses(o).isNotEmpty() }.getOrDefault(false)
        val w = TripWatch(kind); val pace = PidPace(); val t0 = System.currentTimeMillis(); var shown = 0L; var silent = 0; var nextMiss = 25.0; var nextCode = 20.0; var hurt = e.hurts
        AppGraph.demoCar?.demoDrive = true
        if (counts) w.misfire(0.0, misses(o))
        var told = -1
        while (!stop) {
            val link = AppGraph.elm
            if (link == null || link.dead) { state.update { it.copy(waiting = "진단기와 연결이 끊겨서 다시 붙이는 중이에요") }; runCatching { AppGraph.connect(false) }; if (AppGraph.elm == null) nap(2_000); continue }
            val x = if (link === e) o else ObdService(link)
            val v = runCatching { ObdService.engineOnly(x.readPids(pace.next(defs))) }.getOrElse { emptyList() }
            val t = (System.currentTimeMillis() - t0) / 1000.0
            if (v.isEmpty()) { if (++silent == 6) state.update { it.copy(waiting = "차가 답하지 않아요. 키가 켜져 있는지 봐 주세요") }; nap(250); continue }
            if (silent >= 6) state.update { it.copy(waiting = null) }; silent = 0
            if (link.hurts != hurt) { hurt = link.hurts; w.shaky(t) }
            val m = v.associate { it.def.key to it.value }; val got = ArrayList(w.feed(t, m))
            // 실화 수와 새 코드는 가끔만. 힘껏 달리는 중에는 다른 값을 놓치지 않게 미뤄요
            val calm = (m["load"] ?: 0.0) < 60
            if (counts && t > nextMiss && calm) { nextMiss = t + 25; runCatching { misses(x) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { c -> w.misfire(t, c)?.let { got += it } } }
            if (t > nextCode && calm) { nextCode = t + 20; codes(x)?.let { now -> val was = known; if (was == null) known = now else (now - was).takeIf { it.isNotEmpty() }?.let { fresh ->
                // 깨진 답이 없는 코드로 읽힐 수 있어서, 한 번 더 읽어 그대로일 때만 알려요
                codes(x)?.let { twice -> val real = fresh.filter { it in twice }; if (real.isNotEmpty()) { known = was + real; w.codes(t, real)?.let { got += it } } } } } }
            got.filter { it.times == 1 }.forEach { alert(it) }
            if (System.currentTimeMillis() - shown > 250 || got.isNotEmpty()) { shown = System.currentTimeMillis()
                state.update { it.copy(waiting = null, seconds = t, km = w.distanceKm, speed = m["speed"]?.toInt() ?: it.speed, rpm = m["rpm"]?.toInt() ?: it.rpm, events = w.events, covered = w.covered()) }
                // 다음에 할 것을 한 번씩만. 이상을 알리는 말과 겹치면 다음 차례에 해요
                val c = w.covered(); val n = c.count { it.second }; if (n != told && got.isEmpty() && !Voice.state.value.speaking) { val next = Trip.next(c); if (AppGraph.settings.tripVoice == "1") Voice.tell(if (next == null) "볼 것은 다 봤어요. 끝낼 때까지 계속 지켜볼게요" else (if (told < 0) "지켜보고 있어요. " else "됐어요. ") + next); told = n } }
        }
        if (w.seconds > 5) save(Saved(System.currentTimeMillis(), carName(), AppGraph.conn.value.vin, w.seconds, w.distanceKm, w.covered(), w.events))
        state.update { it.copy(seconds = w.seconds, km = w.distanceKm, events = w.events, covered = w.covered()) }
        FieldLog.event("시운전", "끝: ${w.seconds.toInt()}초 ${"%.1f".format(w.distanceKm)}km · " + (w.events.joinToString(" / ") { "${it.title} ${it.value} ×${it.times}" }.ifBlank { "이상 없음" }))
    }
    private fun nap(ms: Long) { val end = System.currentTimeMillis() + ms; while (!stop && System.currentTimeMillis() < end) Thread.sleep(50) }
    private fun misses(o: ObdService) = Collector.misfireOf(o.mode06((0xA2..0xA9).toList()), 0x0C)
    /** 진단 화면이 쓰는 차 이름과 같아야 나중에 이 시운전을 찾을 수 있어요 */
    fun carName(): String = AppGraph.currentVehicle.value?.title ?: AppGraph.conn.value.let { c -> listOf(c.brand.label, c.modelYear?.toString() ?: "").joinToString(" ").trim() }
    private fun save(s: Saved) { past.value = (listOf(s) + past.value).take(20); runCatching { file().put(Json.stringify(past.value.map { it.toMap() })) }.onFailure { FieldLog.event("오류", "시운전 저장: ${it.message}") } }
    fun delete(at: Long) { past.value = past.value.filter { it.at != at }; runCatching { file().put(Json.stringify(past.value.map { it.toMap() })) } }

    /** 보지 않아도 알게: 진동과 소리, 켜 두었으면 말로도 */
    private fun alert(e: TripEvent) {
        FieldLog.event("시운전", "잡음: ${e.title} ${e.value} (${e.cond})")
        runCatching { AppGraph.app.getSystemService(android.os.Vibrator::class.java)?.vibrate(android.os.VibrationEffect.createOneShot(if (e.severe) 500 else 200, 200)) }
        if (AppGraph.settings.tripVoice == "1") Voice.tell((if (AppGraph.settings.easy) dev.semanti.scan.core.diag.Plain.default.trip(e.kind, e.title) else e.title) + (if (e.severe) ". 안전한 곳에서 확인하세요" else ""))
        else runCatching { android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 90).let { t -> t.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 300); Thread { Thread.sleep(600); t.release() }.start() } }
    }
}
