package dev.semanti.scan

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.obd.ScanReport
import dev.semanti.scan.core.sim.FakeTeslaKey
import dev.semanti.scan.core.tesla.TVal
import dev.semanti.scan.core.tesla.TeslaBus
import dev.semanti.scan.core.tesla.TeslaCan
import dev.semanti.scan.core.tesla.TeslaCar
import dev.semanti.scan.core.tesla.TeslaCars
import dev.semanti.scan.core.tesla.TeslaCheck
import dev.semanti.scan.core.tesla.TeslaDecode
import dev.semanti.scan.core.tesla.TeslaException
import dev.semanti.scan.core.tesla.TeslaItems
import dev.semanti.scan.core.tesla.TeslaKey
import dev.semanti.scan.core.tesla.TeslaPipe
import dev.semanti.scan.core.tesla.TeslaSnap
import dev.semanti.scan.core.tesla.TeslaState
import dev.semanti.scan.core.vehicle.VinReader
import dev.semanti.scan.transport.TeslaGatt
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * 테슬라 읽기. 두 길이 따로 돌고 읽은 값은 한데 모여요.
 * - 블루투스 열쇠: 진단기 없이 차와 직접. 읽기 전용 열쇠라 차를 움직일 수 없어요
 * - 어댑터 케이블: 진단기로 통신선을 듣기만. 셀 전압·절연·경고 번호까지 나와요
 * 화면이 보는 동안에만 계속 읽고, 안 보면 쉬어요(차가 잠들지 못해 배터리가 닳지 않게).
 */
object TeslaRunner {
    enum class Key { NONE, FINDING, LINKING, NEED, PAIRING, ON }
    data class State(
        val key: Key = Key.NONE, val keyError: String? = null, /** 카드 키를 기다리는 남은 초 */ val left: Int = 0, val asleep: Boolean = false, val keyAt: Long = 0,
        val wired: Boolean = false, val fast: Boolean = false, val busy: String? = null, val frac: Float? = null, val error: String? = null, val busAt: Long = 0,
        val snap: TeslaSnap = TeslaSnap(),
    ) {
        val on get() = key == Key.ON || wired
        /** 경고 번호를 들을 수 있는지(2020년까지의 S·X 는 자리가 공개돼 있지 않아요) */
        val alerts get() = wired && snap.body != TeslaCan.Body.SX
    }
    val state = MutableStateFlow(State())

    /** 화면이 지금 보고 있는 묶음. null 이면 아무도 안 봐요. 화면이 바뀔 때 새 화면이 먼저 말하고 앞 화면이 나중에 떠나도 새것이 남게 표를 주고받아요 */
    class Look(val groups: Set<String>)
    @Volatile private var looking: Look? = null; @Volatile private var lookedAt = 0L
    fun look(groups: Set<String>) = Look(groups).also { looking = it; lookedAt = System.currentTimeMillis() }
    fun leave(l: Look) { if (looking === l) { looking = null; lookedAt = System.currentTimeMillis() } }

    val active get() = TeslaCars.isTesla(AppGraph.currentVehicle.value)
    /** 다른 차를 고르면 앞 차의 것을 남기지 않아요 */
    fun reset() { dropKey(); near = null; state.update { State(wired = it.wired, fast = it.fast).takeIf { _ -> bus != null } ?: State() } }
    /** 블루투스로 읽은 값 넣기. 케이블로 방금 들은 같은 값이 있으면 그쪽이 더 자세해서 그대로 둬요 */
    private fun merge(v: Map<String, TVal>, f: State.() -> State = { this }) { val now = System.currentTimeMillis()
        state.update { s -> s.f().copy(snap = s.snap.plus(v.filterKeys { k -> s.snap.values[k]?.let { !it.ble && now - it.at < 60_000 } != true })) } }

    // ── 블루투스 열쇠 ─────────────────────────────────────────────

    @Volatile private var pipe: TeslaPipe? = null; @Volatile private var car: TeslaCar? = null; @Volatile private var stopKey = false
    /** 블루투스로 읽은 차의 차대번호. 케이블에 꽂힌 차가 다른 테슬라면 블루투스를 놓고 그 차의 값도 버려요(두 차의 값이 섞이지 않게) */
    @Volatile private var keyOf: String? = null
    private fun onlyThis(vin: String) { val k = keyOf ?: return; if (k == vin) return
        keyOf = null; dropKey(); near = null; FieldLog.event("테슬라", "케이블의 차가 달라서 블루투스를 놓음"); state.update { it.copy(keyAt = 0, asleep = false, snap = it.snap.copy(values = it.snap.values.filterValues { v -> !v.ble })) } }
    /** 연결 시도마다 다른 번호. 끊거나 새로 붙은 뒤에 늦게 끝난 앞 시도가 상태를 바꾸지 못하게 */
    private val turn = AtomicInteger()
    /** 지금 차의 차대번호(열쇠와 블루투스 이름이 차대번호로 정해져요) */
    fun vin(): String? = listOf(AppGraph.currentVehicle.value?.vin, AppGraph.conn.value.vin).firstOrNull { !it.isNullOrBlank() && VinReader.valid(it) && TeslaCars.modelOf(it) != null }
    private val demo get() = AppGraph.settings.adapterType == AdapterType.DEMO
    /** 차를 찾는 단계가 필요한지(블루투스 주소를 아직 모름) */
    fun needFind(): Boolean = !demo && vin()?.let { TeslaKeys.get(it)?.mac.isNullOrBlank() } != false
    fun finding() { stopKey = false; state.update { it.copy(key = Key.FINDING, keyError = null) } }
    fun notFound(why: String?) = state.update { if (it.key == Key.FINDING) it.copy(key = Key.NONE, keyError = why) else it }
    /** 찾은 차를 기억하고 바로 붙어요. 다음부터는 찾지 않고 이 주소로 붙어요 */
    fun found(vin: String, dev: BluetoothDevice) {
        if (state.value.key != Key.FINDING) return
        runCatching { TeslaKeys.key(vin); TeslaKeys.remember(vin, mac = dev.address) }.onFailure { return notFound("열쇠를 이 기기에 저장하지 못했어요: ${it.message}") }
        near = dev; state.update { it.copy(key = Key.NONE) }; connectKey()
    }
    /** 방금 찾은 기기. 주소만으로 만든 것보다 확실해요 */
    @Volatile private var near: BluetoothDevice? = null

    /** 붙어서 열쇠가 등록돼 있는지까지 확인해요 */
    @SuppressLint("MissingPermission")
    fun connectKey() {
        val vin = vin() ?: run { state.update { it.copy(keyError = "차대번호를 먼저 넣어 주세요") }; return }
        if (state.value.key != Key.NONE) return
        state.update { it.copy(key = Key.LINKING, keyError = null) }; stopKey = false; lookedAt = System.currentTimeMillis(); val me = turn.incrementAndGet()
        thread(name = "tesla-key", isDaemon = true) {
            try {
                val p: TeslaPipe = if (demo) (demoCar?.takeIf { it.vin == vin } ?: FakeTeslaKey(vin, tapMs = 4500).also { demoCar = it }) else {
                    val mac = TeslaKeys.get(vin)?.mac?.ifBlank { null } ?: error("차를 먼저 찾아 주세요")
                    TeslaGatt.open(AppGraph.app, near?.takeIf { it.address == mac } ?: AppGraph.app.getSystemService(BluetoothManager::class.java)!!.adapter.getRemoteDevice(mac))
                }
                if (turn.get() != me) { p.close(); return@thread }
                pipe = p; keyOf = vin; val c = TeslaCar(p, vin, if (demo) demoKey else TeslaKeys.key(vin)); car = c
                val b = TeslaDecode.body(c.body()); merge(b) { copy(asleep = b["asleep"]?.s == "잠듦") }
                val ok = c.hello(TeslaCar.Domain.SECURITY); keep(vin, ok)
                FieldLog.event("테슬라", "블루투스 연결 · 열쇠 " + if (ok) "등록됨" else "아직 없음")
                state.update { it.copy(key = if (ok) Key.ON else Key.NEED) }
                if (ok) readLoop(c, p); idle(p)
            } catch (e: Throwable) { fail(e, me) }
        }
    }
    @Volatile private var demoCar: FakeTeslaKey? = null; private val demoKey by lazy { TeslaKey.create() }
    /** 화면 촬영용: 아직 등록하지 않은 데모 차로 */
    internal fun demoFresh() { demoCar = null }
    /** 데모에서 만든 열쇠는 남기지 않아요 */
    private fun keep(vin: String, on: Boolean) { if (!demo) TeslaKeys.remember(vin, paired = on) }
    /** 이 기기가 이 차에 등록돼 있는지(블루투스로 확인하기 전에도 지난번 결과로) */
    fun paired(): Boolean = vin()?.let { if (demo) demoCar?.vin == it && state.value.key == Key.ON else TeslaKeys.get(it)?.paired } == true

    /** 카드 키를 기다리며 읽기 전용 열쇠를 등록해요 */
    fun pair() {
        val c = car ?: return; val p = pipe ?: return; val vin = c.vin; if (state.value.key != Key.NEED) return
        state.update { it.copy(key = Key.PAIRING, keyError = null, left = 60) }; stopKey = false; val me = turn.get()
        fun tell(t: String) { if (Guiding.voice.value) Voice.tell(t) }; tell("지금 카드 키를 차 안의 카드 읽는 자리에 대 주세요")
        thread(name = "tesla-pair", isDaemon = true) {
            try {
                c.pair(60, { stopKey }) { s -> if (s != state.value.left) { state.update { it.copy(left = s) }; if (s == 45 || s == 25) tell("카드 키를 대고, 차 화면에서 확인을 눌러 주세요") } }
                keep(vin, true); FieldLog.event("테슬라", "읽기 전용 열쇠 등록됨"); tell("열쇠가 등록됐어요"); state.update { it.copy(key = Key.ON) }
                readLoop(c, p, fresh = true); idle(p)
            } catch (e: TeslaException) { if (e.kind == TeslaException.Kind.LOST) fail(e, me) else if (turn.get() == me) state.update { it.copy(key = Key.NEED, keyError = e.message.takeIf { !stopKey }) } } catch (e: Throwable) { fail(e, me) }
        }
    }
    fun stopPair() { stopKey = true }
    fun dropKey() { stopKey = true; turn.incrementAndGet(); car = null; pipe?.let { p -> pipe = null; thread(isDaemon = true) { p.close() } }; state.update { it.copy(key = Key.NONE, keyError = null) } }
    private fun fail(e: Throwable, me: Int) { if (turn.get() != me) return
        val p = pipe; pipe = null; car = null; runCatching { p?.close() }; FieldLog.event("오류", "테슬라 블루투스: ${e.message}")
        state.update { it.copy(key = Key.NONE, keyError = if (e is SecurityException) "블루투스 권한이 없어요. 권한을 허용하고 다시 눌러 주세요" else e.message ?: "연결하지 못했어요") } }
    /** 등록을 기다리는 동안: 멀어져서 끊긴 것을 알아채고, 화면을 오래 떠나 있으면 차를 놓아 줘요 */
    private fun idle(p: TeslaPipe) { while (pipe === p && state.value.key != Key.ON) { if ((p as? TeslaGatt)?.lost == true && state.value.key == Key.NEED) throw TeslaException(TeslaException.Kind.LOST, TeslaGatt.LOST)
        if (state.value.key == Key.NEED && looking == null && System.currentTimeMillis() - lookedAt > REST) { dropKey(); return }; Thread.sleep(500) } }
    private const val REST = 120_000L

    private val WANT = mapOf(TeslaItems.BATTERY to TeslaState.CHARGE, TeslaItems.CHARGE to TeslaState.CHARGE, TeslaItems.HEAT to TeslaState.CLIMATE, TeslaItems.WHEEL to TeslaState.TIRES, TeslaItems.DRIVE to TeslaState.DRIVE, TeslaItems.BODY to TeslaState.CLOSURES, TeslaItems.CAR to TeslaState.SOFTWARE)
    /** @param fresh 방금 등록한 열쇠. 차 화면 쪽이 새 열쇠를 알기까지 몇 초 걸려요 */
    private fun readLoop(c: TeslaCar, p: TeslaPipe, fresh: Boolean = false) {
        var first = true; var quiet = 0; val t0 = System.currentTimeMillis(); val skip = HashSet<TeslaState>()   // 이 차의 소프트웨어가 주지 않는 묶음
        while (pipe === p && !stopKey) {
            val see = looking; val now = System.currentTimeMillis()
            // 화면을 떠난 지 2분이 지나면 차를 놓아 줘요
            if (!first && see == null) { if (now - lookedAt > REST) { FieldLog.event("테슬라", "보는 화면이 없어 블루투스를 끊음"); dropKey(); return }; Thread.sleep(500); continue }
            try {
                val list = if (first || quiet > 0) TeslaState.entries else see!!.groups.mapNotNull { WANT[it] }.distinct()
                for (s in list - skip) { if (pipe !== p || stopKey) return
                    val v = try { TeslaDecode.state(c.read(s)) } catch (e: TeslaException) { if (e.kind != TeslaException.Kind.BAD && e.kind != TeslaException.Kind.DENIED || skip.size + 1 >= TeslaState.entries.size) throw e; skip += s; FieldLog.event("오류", "테슬라 ${s.label}: ${e.message}"); continue }
                    merge(v) { copy(keyAt = System.currentTimeMillis(), asleep = false, keyError = null) } }
                if (first) TeslaCheck.look(state.value.snap).count { it.level > 0 }.let { n -> FieldLog.event("테슬라", "블루투스 값 ${state.value.snap.values.size}개 · 살펴볼 것 $n") }
                first = false; quiet = 0; pause(p, 3000)
            } catch (e: TeslaException) {
                when (e.kind) {
                    // 화면 쪽만 잠들었을 때: 열쇠는 그대로고 문을 열면 다시 돼요
                    TeslaException.Kind.NO_ANSWER -> { quiet++; val b = TeslaDecode.body(c.body()); merge(b) { copy(asleep = true) }; pause(p, 4000) }
                    TeslaException.Kind.BUSY -> pause(p, 2000)
                    TeslaException.Kind.NOT_PAIRED -> if (fresh && System.currentTimeMillis() - t0 < 20_000) pause(p, 1500) else { keep(c.vin, false); state.update { it.copy(key = Key.NEED, keyError = "이 열쇠가 차에서 지워졌어요. 다시 등록해 주세요") }; return }
                    else -> throw e
                }
            }
        }
    }
    private fun pause(p: TeslaPipe, ms: Long) { val end = System.currentTimeMillis() + ms; while (pipe === p && !stopKey && System.currentTimeMillis() < end) Thread.sleep(100) }

    // ── 어댑터 케이블 ─────────────────────────────────────────────

    @Volatile private var bus: TeslaBus? = null; private val busLock = ReentrantLock()

    /** 테슬라를 고르지 않았는데 답이 없는 차가 테슬라인지 살짝 들어 봐요. 보내는 것은 없어요 */
    fun sniff(e: ElmConnection): Boolean = runCatching { TeslaBus(e).let { b -> (b.open(quick = true) is TeslaBus.Found.Tesla).also { if (!it) b.close() } } }.getOrDefault(false)

    /** 진단기가 붙었을 때 [AppGraph.connect] 가 불러요. 안 되면 까닭을 돌려줘요 */
    fun attach(e: ElmConnection): String? {
        val b = TeslaBus(e); val f = b.open(); FieldLog.event("테슬라", "통신선: " + (TeslaBus.say(f) ?: "${b.can.body?.label}${if (b.fast) " · 빠른 듣기" else ""}"))
        TeslaBus.say(f)?.let { b.close(); bus = null; state.update { s -> s.copy(wired = false, error = it) }; return it }
        bus = b; state.update { it.copy(wired = true, fast = b.fast, error = null) }
        thread(name = "tesla-bus", isDaemon = true) { busLoop(b) }
        return null
    }
    fun detach() { bus = null; state.update { it.copy(wired = false, busy = null, frac = null) } }

    private fun busLoop(b: TeslaBus) {
        try {
            busLock.withLock { hear(b, { false }) { t, f -> state.update { it.copy(busy = t, frac = f) } } }
            while (bus === b) {
                val see = looking; if (see == null) { Thread.sleep(300); continue }
                val a = b.can.heard.values.sum(); busLock.withLock { if (bus === b) b.sweep(see.groups, quick = true, stop = { bus !== b || looking?.groups != see.groups }) }
                put(b); if (b.can.heard.values.sum() == a) Thread.sleep(1000)   // 차가 잠들었거나 이 묶음에 신호가 없어요
            }
        } catch (e: Throwable) { if (bus === b) { FieldLog.event("오류", "테슬라 듣기: ${e.message}"); state.update { it.copy(busy = null, frac = null, error = e.message) } } }
    }
    /** 끊거나 다른 차를 고른 뒤에 늦게 온 값은 버려요. 그대로 두면 앞 테슬라가 다시 골라져요 */
    private fun put(b: TeslaBus) { if (bus !== b) return; val s = b.snap(); s.s("vin")?.let(::onlyThis); state.update { it.copy(busAt = System.currentTimeMillis(), snap = TeslaSnap(s.body, it.snap.values.filterValues { v -> v.ble } + s.values, s.cells, s.flags, s.alerts, s.heard, s.alertsAt)) }
        s.s("vin")?.let { v -> AppGraph.teslaVin(v) { bus === b } } }

    /** 값 한 바퀴 + 경고 한 바퀴 */
    private fun hear(b: TeslaBus, stop: () -> Boolean, onStep: (String, Float) -> Unit) {
        val share = if (b.can.body == TeslaCan.Body.M3) 0.5f else 1f
        b.sweep(stop = { bus !== b || stop() }) { i, n -> onStep("값 듣는 중 $i/$n", share * i / n.coerceAtLeast(1)); put(b) }
        if (share < 1f) b.alerts({ bus !== b || stop() }) { u, i, n -> onStep("경고 듣는 중 · $u", 0.5f + 0.5f * i / n.coerceAtLeast(1)) }
        put(b); state.update { it.copy(busy = null, frac = null) }
    }

    /** 고장코드 검색 자리에서 부르는 것: 처음부터 다시 듣고 검색 결과 모양으로 돌려줘요 */
    fun scan(stop: () -> Boolean, onStep: (String, Float) -> Unit): ScanReport {
        val b = bus ?: error(state.value.error ?: if (state.value.key == Key.ON) KEY_ONLY else "어댑터 케이블에 꽂은 진단기를 먼저 연결해 주세요")
        val t0 = System.currentTimeMillis()
        busLock.withLock { try { hear(b, stop) { t, f -> onStep(t, f); state.update { it.copy(busy = t, frac = f) } } } finally { state.update { it.copy(busy = null, frac = null) } } }
        if (bus !== b) error(AppGraph.conn.value.error ?: "연결이 바뀌어서 듣기를 멈췄어요")
        val cut = stop(); val s = state.value.snap
        if (!cut && s.body == TeslaCan.Body.SX) error("이 연식의 모델 S·X 는 경고 번호를 내보내는 자리가 공개돼 있지 않아요. 배터리와 센서 값은 '테슬라' 화면에 있어요")
        if (!cut && (s.heard.isEmpty() || s.alertsAt < t0)) error(TeslaBus.SLEEPING)
        return TeslaCheck.report(s, t0, (System.currentTimeMillis() - t0) / 1000.0, cut)
    }

    const val KEY_ONLY = "경고 번호는 어댑터 케이블로만 들려요. 블루투스로 읽은 값은 '테슬라' 화면에 있어요"

    /** AI 도구가 읽는 것 */
    fun forAi(fresh: Boolean): Map<String, Any?>? {
        if (!active) return null
        if (fresh && bus != null) runCatching { scan({ false }) { _, _ -> } }
        val s = state.value.snap; if (s.empty) return null
        return TeslaCheck.toMap(s) + mapOf("bluetoothKey" to state.value.key.name, "asleep" to state.value.asleep)
    }
}
