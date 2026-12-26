package dev.semanti.scan

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.semanti.scan.core.heavy.HeavySearch
import dev.semanti.scan.core.heavy.TruckLink
import dev.semanti.scan.core.heavy.Volts
import dev.semanti.scan.core.json.put
import dev.semanti.scan.core.sim.DemoCar
import dev.semanti.scan.core.sim.FakeTesla
import dev.semanti.scan.core.sim.FakeTruck
import dev.semanti.scan.core.vehicle.Catalog
import dev.semanti.scan.core.elm.AdapterCalibrator
import dev.semanti.scan.core.elm.CalibrationReport
import dev.semanti.scan.core.elm.CalibrationStep
import dev.semanti.scan.core.elm.ElmConnection
import dev.semanti.scan.core.elm.ElmTransport
import dev.semanti.scan.core.elm.TcpTransport
import dev.semanti.scan.core.obd.ObdService
import dev.semanti.scan.core.obd.Pids
import dev.semanti.scan.core.obd.ScanReport
import dev.semanti.scan.core.sim.FakeElm327
import dev.semanti.scan.core.tools.DiagnosticTools
import dev.semanti.scan.core.tools.ToolActivity
import dev.semanti.scan.core.tools.ToolObserver
import dev.semanti.scan.core.tools.ToolRegistry
import dev.semanti.scan.core.tools.VehicleHost
import dev.semanti.scan.core.vehicle.Brand
import dev.semanti.scan.core.vehicle.SignalSet
import dev.semanti.scan.core.vehicle.Vin
import dev.semanti.scan.nvh.AudioCapture
import dev.semanti.scan.transport.BleUartTransport
import dev.semanti.scan.transport.BluetoothSppTransport
import dev.semanti.scan.transport.UsbSerialTransport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import dev.semanti.scan.core.json.arr
import dev.semanti.scan.core.json.obj

/** 지금 연결 상태 (화면 위 상태 칩·AI 도구 둘 다 이걸 봐요) */
data class ConnState(
    val adapterLabel: String = "",
    val connected: Boolean = false,
    val busy: String? = null,
    val error: String? = null,
    val protocol: String = "",
    val grade: Char? = null,
    val clone: Boolean = false,
    val voltage: Double? = null,
    val vin: String? = null,
    val vinSource: String? = null,                // VIN 을 어떻게 알았는지(Mode 09, UDS, 직접 입력)
    val brand: Brand = Brand.OTHER,
    val modelYear: Int? = null,
    val calibration: CalibrationReport? = null,
    val steps: List<CalibrationStep> = emptyList(),
    /** 24V 상용차로 붙었으면 그 통신 방법. 승용차면 null */
    val truck: dev.semanti.scan.core.heavy.TruckLink? = null,
)

data class BridgeState(val running: Boolean = false, val connected: Boolean = false, val detail: String = "")

/** 앱 전체가 공유하는 것들. 작은 개인용 앱이라 DI 없이 한 곳에 모았어요. */
object AppGraph {
    lateinit var app: Application; private set
    lateinit var settings: Settings; private set
    @Volatile var foreground = 0

    val conn = MutableStateFlow(ConnState())
    val bridge = MutableStateFlow(BridgeState())
    val activity = MutableStateFlow<List<ToolActivity>>(emptyList())
    val lastReport = MutableStateFlow<ScanReport?>(null)
    val signalSet = MutableStateFlow<SignalSet?>(null)

    @Volatile var elm: ElmConnection? = null; private set
    lateinit var audio: AudioCapture; private set
    lateinit var vibration: dev.semanti.scan.nvh.VibrationCapture; private set
    /** 소리 기준 녹음(정상일 때·수리 뒤) */
    /** 차량 기록 — 가장 최근이 맨 앞 */
    val vehicles = MutableStateFlow<List<dev.semanti.scan.core.vehicle.VehicleRecord>>(emptyList())
    /** 지금 고른 차량 기록 */
    /** 24V 상용차를 새로 골랐을 때 띄우는 진단기 전압 안내(꽂기 전에 봐야 해서 고르는 순간에) */
    val truckNotice = MutableStateFlow<dev.semanti.scan.core.vehicle.VehicleRecord?>(null)
    val currentVehicle = MutableStateFlow<dev.semanti.scan.core.vehicle.VehicleRecord?>(null)
    val soundProfiles = MutableStateFlow<List<dev.semanti.scan.core.nvh.SoundProfile>>(emptyList())
    lateinit var history: dev.semanti.scan.core.history.ScanHistory; private set
    lateinit var manual: dev.semanti.scan.core.manual.ManualIndex; private set
    val actuators = MutableStateFlow<List<dev.semanti.scan.core.actuator.ActuatorTest>>(emptyList())
    val specials = MutableStateFlow<List<dev.semanti.scan.core.special.SpecialFunction>>(emptyList())
    val cases = MutableStateFlow<List<dev.semanti.scan.core.community.RepairCase>>(emptyList())
    /** 정비지침서 브라우저에서 사용자가 AI 에게 보여 준 화면 하나(메모리에만, 저장 안 함) */
    val manualPage = MutableStateFlow<Map<String, Any?>?>(null)
    val customPids = MutableStateFlow<List<dev.semanti.scan.core.obd.CustomPid>>(emptyList())
    /** 아직 정비 기록에 붙지 않은 AI 진단(최근 200개) */
    val diagnoses = MutableStateFlow<List<dev.semanti.scan.core.community.AiDiagnosis>>(emptyList())

    fun init(a: Application) {
        app = a; settings = Settings(a); audio = AudioCapture(a); vibration = dev.semanti.scan.nvh.VibrationCapture(a)
        history = dev.semanti.scan.core.history.ScanHistory(File(a.filesDir, "history"))
        manual = dev.semanti.scan.core.manual.ManualIndex(File(a.filesDir, "manual.json"))
        loadCachedSignalSet(); loadActuators(); loadCases(); loadSpecials(); loadDiagnoses(); loadCustomPids(); loadProfiles(); loadVehicles(); DiagRunner.init(); TripRunner.init(); Driving.init()
        // 다른 회사의 AI 로 나가는 글에서 이 기기가 아는 차대번호와 차량번호를 빠짐없이 가려요
        dev.semanti.scan.core.agent.Outgoing.book = { vehicles.value.flatMap { listOf(it.vin, it.plate) } + listOfNotNull(conn.value.vin, settings.manualVin) }
        // 보낸 파일(리포트 · 기록 · 사진)은 하루만 두고 지워요
        kotlin.concurrent.thread(isDaemon = true) { File(a.cacheDir, "exports").listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }?.forEach { it.delete() } }
        conn.update { it.copy(adapterLabel = settings.adapterType.label) }
    }

    /** MCP·A모드 공통 도구 — 앱에 한 벌만 있어요 */
    val tools: ToolRegistry by lazy {
        DiagnosticTools.build(host, ApprovalCenter, ToolObserver { a -> activity.update { (listOf(a) + it).take(200) } })
    }

    val host = object : VehicleHost {
        override val elm: ElmConnection? get() = AppGraph.elm
        override val signalSet: SignalSet? get() = AppGraph.signalSet.value
        override fun connect(): Map<String, Any?> { AppGraph.connect(false); return status() }
        override fun status(): Map<String, Any?> = conn.value.let { c ->
            mapOf<String, Any?>("adapter" to c.adapterLabel, "connected" to c.connected, "grade" to c.grade?.toString(), "cloneSuspected" to c.clone,
                "protocol" to c.protocol, "batteryV" to c.voltage, "vin" to c.vin, "brand" to c.brand.label, "modelYear" to c.modelYear,
                "systemVolts" to if (Volts.truck) 24 else 12, "heavyVehicleLink" to c.truck?.label, "tesla" to if (TeslaRunner.active) TeslaRunner.state.value.let { "bluetooth key ${it.key.name}, adapter cable ${if (it.wired) "listening" else "not connected"}; use tesla_read" } else null,
                "obdbSignalSet" to AppGraph.signalSet.value?.let { "${it.name} (${it.signalCount}개 신호)" }, "error" to c.error)
        }
        override val history get() = AppGraph.history
        override val manual get() = AppGraph.manual
        override fun actuators() = AppGraph.actuators.value + dev.semanti.scan.core.actuator.PublicActuators.forVehicle(currentVehicle.value)
        override fun specials() = AppGraph.specials.value
        override fun communitySearch(code: String, wmi: String?): Any? = AppGraph.communitySearch(code, wmi)
        override val vin: String? get() = conn.value.vin
        override fun scan(quick: Boolean, deep: Boolean) = ScanRunner.run(ScanRunner.Request(quick = quick, deep = deep))
        override fun tesla(fresh: Boolean) = TeslaRunner.forAi(fresh)
        override fun customPids() = AppGraph.customPids.value
        override val shopTerms: Boolean get() = settings.termStyle == "shop" && !settings.easy
        override val owner: Boolean get() = settings.easy
        override val httpGet get() = dev.semanti.scan.core.data.Nhtsa.Get { Http.get(it) }
        override fun manualPage(): Map<String, Any?>? = AppGraph.manualPage.value
        override fun manualBrowser(): dev.semanti.scan.core.tools.ManualBrowser = dev.semanti.scan.ui.ManualController
        override fun recordDiagnosis(d: dev.semanti.scan.core.community.AiDiagnosis): Boolean { AppGraph.saveDiagnosis(d); return true }
        override fun diagnose(action: String, a: Map<String, Any?>): Map<String, Any?>? = DiagRunner.tool(action, a)
        override fun testDrives() = TripRunner.past.value.map { it.toMap() }
        override fun saveDtcNote(code: String, text: String, source: String): Boolean = DtcNotes.save(code, text, source)
        override val communityEnabled get() = COMMUNITY_OPEN
        override val displacementL: Double? get() = settings.displacementL.toDoubleOrNull()
        override fun nvhCapture(seconds: Double, withRpm: Boolean, situation: String): Map<String, Any?>? {
            if (foreground <= 0) throw IllegalStateException("앱을 화면에 띄워 둔 상태에서만 녹음할 수 있어요(분할 화면 OK)")
            return audio.captureAndAnalyze(seconds, withRpm, situation).thin()
        }
        override fun vibrationCapture(seconds: Double): Map<String, Any?>? {
            if (vibration.info()["available"] != true) return null
            return vibration.capture(seconds)
        }
        override fun guidedCapture(req: dev.semanti.scan.core.nvh.GuideRequest): Map<String, Any?>? {
            if (foreground <= 0) throw IllegalStateException("앱을 화면에 띄워 둔 상태에서만 안내 녹음을 할 수 있어요")
            return LongTask.run("capture ${req.situation}") { GuidedCapture.run(req).let { r -> r["sound"].obj().takeIf { it.isNotEmpty() }?.let { s -> r + ("sound" to s.thin()) } ?: r } }
        }
        /** 화면에 그림으로 그리는 한 사이클 모양은 AI 에게는 숫자 더미라 빼요 */
        private fun Map<String, Any?>.thin(): Map<String, Any?> = this["verdict"].obj().takeIf { it.isNotEmpty() }?.let { v -> this + ("verdict" to v + ("rhythm" to v["rhythm"].obj().minus("wave"))) } ?: this
        override fun batteryTest(): Map<String, Any?>? = if (TeslaRunner.active) null else BatteryRunner.forAi()
        override fun soundCompare(baseLabel: String?): Map<String, Any?>? {
            val base = soundProfiles.value.let { l -> if (baseLabel.isNullOrBlank()) l.maxByOrNull { it.at } else l.firstOrNull { it.label == baseLabel } } ?: return null
            val now = audio.lastProfile("방금 녹음") ?: return null
            return dev.semanti.scan.core.nvh.SoundCompare.compare(base, now)
        }
    }

    /** 데모 차량일 때만: 측정 시험에서 페달·시동을 흉내 내요 */
    @Volatile var demoCar: DemoCar? = null; private set
    /** 검사용: 다음에 붙는 데모 차의 키를 끈 채로 */
    @Volatile var demoKeyOff = false
    /** 검사용: 다음에 붙는 데모 차의 차대번호(다른 차에 꽂은 것처럼) */
    @Volatile var demoVin: String? = null
    private fun openTransport(): ElmTransport {
        val s = settings; demoCar = null
        return when (s.adapterType) {
            // 상용차를 골라 두면 데모도 24V 상용차로
            AdapterType.DEMO -> if (TeslaRunner.active) FakeTesla(teslaKind(), stn = true, latencyMs = 15).also { it.ignition = !demoKeyOff; demoCar = it } else if (Catalog.isTruck(currentVehicle.value)) FakeTruck(latencyMs = 15).also { it.ignition = !demoKeyOff; demoCar = it } else (demoVin?.let { FakeElm327(latencyMs = 15, vin = it) } ?: FakeElm327(latencyMs = 15)).also { it.ignition = !demoKeyOff; demoCar = it }
            AdapterType.BT_CLASSIC -> BluetoothSppTransport(app, s.btAddress.ifEmpty { throw IllegalStateException("설정에서 블루투스 어댑터를 골라 주세요") })
            AdapterType.BLE -> BleUartTransport.open(app, s.bleAddress.ifEmpty { throw IllegalStateException("설정에서 BLE 어댑터를 찾아 골라 주세요") }, s.bleName)
            AdapterType.USB -> UsbSerialTransport(app, s.usbBaud)
            AdapterType.WIFI -> {
                // 인터넷 없는 OBD 와이파이에 붙어 있어도 소켓이 그 와이파이로 나가게 해요
                val cm = app.getSystemService(ConnectivityManager::class.java)
                val wifi = cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
                TcpTransport(s.wifiHost, s.wifiPort.toIntOrNull() ?: 35000, wifi?.socketFactory ?: javax.net.SocketFactory.getDefault())
            }
        }
    }

    /** 데모에서 고른 차와 같은 방식의 가상 테슬라 */
    private fun teslaKind() = currentVehicle.value.let { v -> if (!dev.semanti.scan.core.tesla.TeslaCars.ways(v).alerts) FakeTesla.Kind.S2016 else if ("모델 3" in v?.model.orEmpty()) (if ((v?.year ?: 2022) <= 2019) FakeTesla.Kind.M3OLD else FakeTesla.Kind.M3LFP) else FakeTesla.Kind.Y2021 }

    private fun adapterId(): String = when (settings.adapterType) {
        AdapterType.BT_CLASSIC -> "bt:" + settings.btAddress; AdapterType.BLE -> "ble:" + settings.bleAddress
        AdapterType.WIFI -> "wifi:" + settings.wifiHost; AdapterType.USB -> "usb"; AdapterType.DEMO -> if (TeslaRunner.active) "demoT" else if (Catalog.isTruck(currentVehicle.value)) "demo24" else "demo"
    }

    /** 어댑터 연결. 처음이거나 forceCalibrate 면 "어댑터 맞춤"을 하고 결과를 어댑터별로 저장해요. 백그라운드 스레드에서 불러요. */
    @Synchronized fun connect(forceCalibrate: Boolean) {
        // 붙는 사이에 테슬라로, 또는 테슬라에서 다른 차로 바꿔 골랐으면 그 차의 방식으로 한 번 더 붙어요
        for (i in 0..1) { join(forceCalibrate && i == 0); val e = elm ?: return; if (e.listenOnly == TeslaRunner.active) return }
    }
    private fun join(forceCalibrate: Boolean) {
        close()
        conn.update { it.copy(busy = "연결 중…", error = null, steps = emptyList(), adapterLabel = settings.adapterType.label) }
        FieldLog.event("연결", "${settings.adapterType.label}" + if (forceCalibrate) " · 어댑터 맞춤 다시" else "")
        var opened: ElmTransport? = null
        try {
            val t = openTransport().also { opened = it }
            val e = ElmConnection(t)
            val saved = settings.profileFor(adapterId())
            // 연결 중에 알아낸 것(수신 필터 푸는 방법)도 어댑터별 맞춤값에 남겨서 다음 연결부터 바로 써요
            val id = adapterId()
            e.onProfileChanged = { p -> runCatching { settings.saveProfile(id, p) } }
            var report: CalibrationReport? = null
            fun step(st: CalibrationStep) = conn.update { c -> c.copy(steps = (c.steps.filter { it.index != st.index } + st).sortedBy { it.index }, busy = st.title + "…") }
            // 24V 상용차는 통신 방식 찾는 순서가 달라요. 차를 골라 뒀거나, 차에 아무것도 보내기 전에 잰 전압이 24V 대면 그쪽으로 가요
            val picked24 = Catalog.isTruck(currentVehicle.value); val tesla = TeslaRunner.active
            e.listenOnly = tesla   // 테슬라에는 아무것도 묻지 않아요
            if (saved == null || forceCalibrate) {
                report = AdapterCalibrator(e).run(t.name, findCar = !picked24 && !tesla) { step(it) }
                settings.saveProfile(adapterId(), report.profile)
            } else { e.profile = saved; e.reset() }
            val volt = runCatching { e.batteryVoltage() }.getOrNull()
            if (tesla) { joinTesla(e, t.name, report, volt); return }
            Volts.truck = picked24 || volt != null && Volts.is24(volt)
            if (Volts.truck) report = findTruck(e, report, ::step)
            else {
                if (report == null) e.probe()
                // 자동 찾기에 답이 없으면 제어기에 직접 물어봐요(표준 OBD 를 안 하는 차). 그래도 없으면 키가 꺼진 거예요
                if (!e.heard && e.findCar(auto = false)) { step(CalibrationStep(6, "차량 통신 방식", e.protocol.label + " · 제어기에 직접 물어 찾음", CalibrationStep.State.OK)); report = report?.copy(steps = conn.value.steps, protocol = e.protocol) }
                // 어댑터 케이블로 테슬라에 꽂았는데 차종을 안 골랐을 수 있어요. 잠깐 들어 보고 맞으면 테슬라로 이어 가요
                if (!e.heard && (currentVehicle.value == null || currentVehicle.value?.brand == Brand.OTHER) && TeslaRunner.sniff(e)) {
                    applyVehicle(dev.semanti.scan.core.vehicle.VehicleRecord("v${System.currentTimeMillis()}", brand = Brand.TESLA, fuel = "전기").also { saveVehicles(dev.semanti.scan.core.vehicle.VehicleRecord.upsert(vehicles.value, it)) }, keepConnection = true)
                    e.listenOnly = true; joinTesla(e, t.name, report, volt); return
                }
            }
            elm = e; lost = false
            identify(e, t.name, report, volt)
            watch(e)
        } catch (ex: Exception) {
            FieldLog.event("오류", "연결 실패: ${ex.message ?: ex.javaClass.simpleName}")
            // 붙다가 말았으면 진단기를 놓아 줘요. 진단기는 한 번에 하나만 받아서, 쥐고 있으면 앱을 껐다 켤 때까지 다시 못 붙어요
            close(); runCatching { opened?.close() }
            conn.update { it.copy(connected = false, busy = null, error = if (ex is SecurityException) "블루투스 권한이 없어요. 환경설정 › 통신 연결에서 '권한 허용'을 누르고 다시 연결해 주세요" else ex.message ?: ex.javaClass.simpleName) }
        }
    }

    /** 테슬라: 묻지 않고 통신선을 듣기 시작해요. 차대번호는 첫 바퀴를 듣는 동안 저절로 알게 돼요 */
    private fun joinTesla(e: ElmConnection, label: String, report: CalibrationReport?, volt: Double?) {
        Volts.truck = false; e.truck = null; conn.update { it.copy(busy = "테슬라 통신 듣는 중") }
        val say = TeslaRunner.attach(e); elm = e; lost = false; knownCar = e
        val v = currentVehicle.value; val vin = v?.vin?.takeIf { it.isNotBlank() }
        val st = CalibrationStep(6, "차량 통신 방식", if (say == null) "테슬라 통신 듣기(보내는 것 없음)" else say, if (say == null) CalibrationStep.State.OK else CalibrationStep.State.FAIL)
        conn.update { c -> c.copy(steps = (c.steps.filter { it.index != 6 } + st).sortedBy { it.index }, adapterLabel = label, connected = true, busy = null, protocol = if (say == null) dev.semanti.scan.core.tesla.TeslaCheck.PROTOCOL else "–", truck = null, error = say, grade = e.profile.grade, clone = e.profile.cloneSuspected,
            voltage = volt, vin = vin, vinSource = vin?.let { FROM_RECORD }, brand = Brand.TESLA, modelYear = v?.year, calibration = report ?: c.calibration) }
        carKey.value = vin ?: "link" + System.identityHashCode(e)
        FieldLog.event("연결됨", "$label · 테슬라 · ${volt ?: "-"}V · ${say ?: "듣는 중"}"); watch(e)
    }
    /** 통신선에서 들은 테슬라 차대번호를 차량 기록에 붙여요. 다른 차면 앞 차의 결과를 비워요 */
    @Synchronized fun teslaVin(vin: String, still: () -> Boolean) {
        // 기다리는 사이에 다른 차로 바뀌었으면 그 차를 건드리지 않아요
        if (!still() || !TeslaRunner.active) return
        val e = elm ?: return; if (conn.value.vin == vin && currentVehicle.value?.vin == vin) return
        leaveOldCar(e, vin); val cur = currentVehicle.value
        val old = vehicles.value.firstOrNull { it.vin == vin } ?: cur?.takeIf { it.vin.isBlank() && it.brand == Brand.TESLA }
        val vi = Vin.decode(vin); var rec = (old?.copy(vin = vin, brand = Brand.TESLA, year = old.year ?: vi.modelYear) ?: dev.semanti.scan.core.vehicle.VehicleRecord("v${System.currentTimeMillis()}", vin = vin, brand = Brand.TESLA, year = vi.modelYear, fuel = "전기")).copy(updatedAt = System.currentTimeMillis())
        // 고른 차종과 차대번호가 다르면 차대번호가 맞아요(데모 차는 고른 차종 그대로)
        dev.semanti.scan.core.tesla.TeslaCars.modelOf(vin)?.let { m -> if (rec.model.isBlank() || demoCar == null && rec.model != m) rec = rec.copy(model = m, generation = "", engineLabel = "", year = vi.modelYear ?: rec.year, fuel = "전기") }
        saveVehicles(dev.semanti.scan.core.vehicle.VehicleRecord.upsert(vehicles.value, rec))
        vehicles.value.firstOrNull { it.vin == vin }?.let { applyVehicle(it, keepConnection = true) }
        conn.update { it.copy(vin = vin, vinSource = "통신선", modelYear = rec.year) }
    }

    /** 진단기를 뽑았거나 무선이 끊겨서 끊어진 상태인지(사용자가 끊은 게 아니라) */
    @Volatile var lost = false; private set
    const val LOST = "진단기와 연결이 끊겼어요. 뽑았다면 다시 꽂고 연결해 주세요"
    @Synchronized private fun dropped(e: ElmConnection) {
        if (elm !== e) return
        FieldLog.event("오류", "진단기와 연결이 끊김"); close(); lost = true; conn.update { it.copy(busy = null, error = LOST) }
    }
    /** 까닭이 사라진 연결 실패 글은 지워요(블루투스를 켰는데 '꺼져 있어요'가 남지 않게) */
    fun forget(why: String) = conn.update { if (it.error == why) it.copy(error = null) else it }
    /** 붙어 있는 동안 5초마다 전압을 새로 고치고, 진단기가 빠졌으면 바로 알려요 */
    private fun watch(e: ElmConnection) = kotlin.concurrent.thread(name = "link-watch", isDaemon = true) {
        var miss = 0
        while (elm === e) {
            Thread.sleep(5_000); if (elm !== e) break
            val r = runCatching { e.batteryVoltage(quiet = true) }
            r.getOrNull()?.let { v -> miss = 0; if (elm === e) conn.update { it.copy(voltage = v) } }
            if (r.exceptionOrNull() is dev.semanti.scan.core.elm.ElmTimeout) miss++   // 전압은 어댑터가 늘 답하는 명령이에요
            if (e.dead || miss >= 2) { dropped(e); break }
        }
    }
    /** 지금 쓸 연결. 없거나 끊겼으면 다시 붙여요. 다른 차에 옮겨 꽂았을 때도 이 길로 새로 붙어요 */
    fun link(): ElmConnection {
        elm?.let { if (it.dead) dropped(it) }
        if (elm == null) connect(false)
        return elm ?: error(conn.value.error ?: "진단기가 연결되지 않았어요")
    }

    /** 지금 붙은 차를 가리키는 값: 차대번호, 모르면 연결마다 다른 값. 앞 차에서 읽은 것을 이 차의 것으로 보여 주지 않는 데 써요 */
    val carKey = MutableStateFlow("")
    /** 다른 차로 바뀔 때마다 늘어나요. 화면이 들고 있던 앞 차의 결과(배터리 시험, 제어기 사양 등)를 새로 시작하게 해요 */
    val swaps = MutableStateFlow(0)
    /** 다른 차에 꽂았으면 앞 차의 결과를 비워요. 남겨 두면 앞 차의 고장코드로 이 차를 보거나 소거하게 돼요(진단 기록에는 남아 있어요) */
    private fun leaveOldCar(e: ElmConnection, vin: String?) {
        val r = lastReport.value
        // 차대번호를 견줄 수 없으면 오래된 결과만 비워요(같은 차에 다시 붙은 것일 수 있어서)
        if (r != null && (if (vin != null && r.vin != null) vin != r.vin else System.currentTimeMillis() - r.startedAt > 20 * 60_000)) lastReport.value = null
        val other = vin != null && dev.semanti.scan.core.vehicle.VinReader.valid(carKey.value) && carKey.value != vin
        if (other) { BatteryRunner.reset(); swaps.update { it + 1 }; dev.semanti.scan.ui.Ui.snack("다른 차에 꽂혔어요. 앞 차의 결과는 '진단 기록'에 있어요") }
        DiagRunner.leaveOldCar(vin, sure = other)
        carKey.value = vin ?: "link" + System.identityHashCode(e)
    }

    /** 차대번호·차종까지 알아본 연결. 키를 끈 채 붙었으면 null 로 두고, 켠 뒤에 이어서 알아봐요 */
    @Volatile private var knownCar: ElmConnection? = null

    /**
     * 차가 답하는지 확인해요. 고장코드 검색·센서값처럼 차와 말해야 하는 일은 이걸 먼저 불러요.
     * 키를 끈 채 붙어 있었으면 여기서 통신을 다시 찾고, 되면 차대번호와 차종까지 이어서 알아봐요. 안 되면 까닭을 담아 실패해요.
     */
    @Synchronized fun ensureCar(e: ElmConnection) {
        if (e.listenOnly) { if (!TeslaRunner.state.value.wired) TeslaRunner.attach(e).let { say -> conn.update { it.copy(error = say) }; if (say != null) error(say) }; return }
        if (Volts.truck) { ensureTruck(e); return }
        if (knownCar === e) return
        conn.update { it.copy(busy = "차와 통신 찾는 중", error = null) }
        val volt = runCatching { e.batteryVoltage() }.getOrNull()
        try {
            if (!runCatching { e.findCar() }.getOrDefault(false)) { conn.update { it.copy(error = noAnswer(), voltage = volt) }; error(noAnswer()) }
            identify(e, conn.value.adapterLabel, null, volt)
            // 어댑터 맞춤 화면에 남아 있던 '통신하지 못했어요'도 바로잡아요
            conn.update { c -> c.copy(steps = c.steps.map { s -> when (s.index) { 6 -> s.copy(detail = e.protocol.label, state = CalibrationStep.State.OK); 7 -> if (c.vin != null) s.copy(detail = c.vin, state = CalibrationStep.State.OK) else s; else -> s } }) }
        } finally { conn.update { it.copy(busy = null) } }
    }

    /**
     * 차가 답하지 않으면 키를 켜 달라고 하고, 켜면 저절로 이어 가요. 알려 주고 그만두면 켜고 와서 다시 눌러야 해요.
     * [waitS]초를 기다려도 안 켜면 [ensureCar] 처럼 까닭을 말하고 그만둬요. 처음에 답하던 차도 그사이 키를 껐을 수 있어서 한 번 물어봐요.
     * @param say 할 일 한마디 · @param skip 차 없이도 할 수 있는 일이면 건너뛰는 단추
     */
    fun wakeCar(e: ElmConnection, title: String, say: String = "키를 켜 주세요", seat: String = "wake", waitS: Int = 60, skip: String? = null, stopped: () -> Boolean = { false }) {
        // 상용차는 통신을 찾는 데만 수십 초가 걸리고, 듣기만 하는 연결은 물어볼 수 없어요
        if (e.listenOnly || Volts.truck) { ensureCar(e); return }
        fun up() = if (knownCar === e) runCatching { e.answers() }.getOrDefault(false) else runCatching { ensureCar(e) }.isSuccess
        if (up()) return
        if (dev.semanti.scan.core.vehicle.Support.limit(currentVehicle.value) != null) error(noAnswer())   // 원래 답하지 않는 차예요
        var quit = false; val ses = Guiding.open(title, seat, stop = { quit = true }, skip = { quit = true })
        try {
            val end = System.currentTimeMillis() + waitS * 1000L
            while (System.currentTimeMillis() < end && !quit && !stopped()) {
                if (e.dead) error("진단기와 연결이 끊겼어요. 다시 연결하고 해 주세요")
                ses.show(dev.semanti.scan.core.diag.Guide(listOf("키 켜기", "차에서 읽기"), 0, say, "차가 아직 답하지 않아요. 켜면 저절로 이어서 읽어요. ${dev.semanti.scan.core.diag.Coach.KEY}", act = true, key = "wake", skip = skip))
                if (up()) { conn.update { it.copy(error = null) }; return }
                Thread.sleep(300)
            }
        } finally { ses.close() }
        conn.update { it.copy(error = noAnswer()) }; error(noAnswer())
    }

    /** 차가 답하지 않을 때 할 말. 고른 차가 원래 안 되는 차면 그 까닭도 */
    fun noAnswer(): String = ScanReport.SILENT + dev.semanti.scan.core.vehicle.Support.limit(currentVehicle.value)?.let { ". $it" }.orEmpty()

    /** 붙은 차가 어떤 차인지: 차대번호 → 제조사 → 차량 기록 */
    private fun identify(e: ElmConnection, label: String, report: CalibrationReport?, volt: Double?) {
        // 차가 답하지 않으면(키 OFF) 차대번호를 묻느라 기다리지 않아요
        val silent = !Volts.truck && !e.heard
        knownCar = if (silent) null else e
        // 제조사마다 제어기 주소와 통신 방식이 달라요. 골라 둔 차가 있으면 그 제조사로 시작해요
        e.maker = settings.brandOverride.takeIf { it.isNotEmpty() }?.let { runCatching { Brand.valueOf(it) }.getOrNull() } ?: currentVehicle.value?.brand?.takeIf { it != Brand.OTHER }
        val auto = report?.vin?.takeIf { dev.semanti.scan.core.vehicle.VinReader.valid(it) }?.let { dev.semanti.scan.core.vehicle.VinReader.Result(it, "OBD Mode 09") }
            ?: if (silent) null else runCatching { dev.semanti.scan.core.vehicle.VinReader.read(e) }.getOrNull()
        // 차대번호를 읽는 사이에 끊었거나 다른 차를 골랐으면, 앞 차의 차대번호로 그 차를 덮지 않아요
        if (elm !== e || TeslaRunner.active) { conn.update { it.copy(busy = null) }; return }
        if (!silent) leaveOldCar(e, auto?.vin)
        // 못 읽었으면 고른 차의 차대번호를, 거기에도 없으면 직접 넣어 둔 것을 써요. 넣어 둔 것이 다른 차 기록의 것이면 쓰지 않아요(고른 차가 앞 차로 바뀌지 않게)
        val cur = currentVehicle.value; val own = cur?.vin?.takeIf { dev.semanti.scan.core.vehicle.VinReader.valid(it) }
        val typed = settings.manualVin.takeIf { m -> dev.semanti.scan.core.vehicle.VinReader.valid(m) && (cur == null || vehicles.value.none { it.vin == m }) }
        val vin = auto?.vin ?: own ?: typed
        val vinSource = auto?.source ?: own?.let { FROM_RECORD } ?: typed?.let { TYPED }
        val vi = vin?.let { Vin.decode(it) }
        // 다른 차를 꽂았으면(VIN 이 지금 차량 기록과 다르면) 예전에 고른 브랜드는 버려요
        if (vin != null && currentVehicle.value?.vin?.let { it.isNotBlank() && it != vin } == true) { settings.brandOverride = ""; settings.currentVehicle = ""; currentVehicle.value = null; freshCar() }
        // 골라 둔 브랜드가 이 VIN 으로는 나올 수 없으면(기아로 골라 둔 채 현대 KMF 차를 꽂은 경우) 고른 걸 버리고 VIN 을 따라요
        val picked = settings.brandOverride.takeIf { it.isNotEmpty() }?.let { runCatching { Brand.valueOf(it) }.getOrNull() }
        if (vin != null && picked != null && Vin.contradicts(vin, picked)) {
            FieldLog.event("차대번호", "골라 둔 브랜드(${picked.label})가 VIN 과 안 맞아 VIN 제조사(${vi?.brand?.label})를 따라요")
            settings.brandOverride = ""
            if (currentVehicle.value?.vin?.isBlank() == true) { settings.currentVehicle = ""; currentVehicle.value = null; freshCar() }
        }
        val brand = settings.brandOverride.takeIf { it.isNotEmpty() }?.let { runCatching { Brand.valueOf(it) }.getOrNull() } ?: vi?.brand ?: Brand.OTHER
        conn.update {
            it.copy(adapterLabel = label, connected = true, busy = null, protocol = e.truck?.label ?: e.protocol.label, truck = e.truck, error = if (Volts.truck && e.truck == null) HeavySearch.FAILED else if (silent) noAnswer() else null, grade = e.profile.grade,
                clone = e.profile.cloneSuspected, voltage = runCatching { e.batteryVoltage() }.getOrNull(), vin = vin, vinSource = vinSource, brand = brand,
                modelYear = vi?.modelYear, calibration = report ?: it.calibration)
        }
        // 차량 기록: VIN 으로 예전에 본 차면 차종·엔진을 불러오고, 처음 본 차면 새로 등록해요
        if (vin != null) {
            // 차대번호 없이 미리 골라 둔 차(차종 선택)가 있으면 그 기록에 VIN 을 붙여요
            val old = vehicles.value.firstOrNull { it.vin == vin } ?: currentVehicle.value?.takeIf { it.vin.isBlank() && !Vin.contradicts(vin, it) }
            // 예전에 브랜드가 잘못 붙은 채 저장된 기록(차종은 아직 안 고른 것)은 VIN 제조사로 바로잡아요
            val oldBrand = old?.let { if (it.model.isBlank() && vi != null && Vin.contradicts(vin, it.brand)) vi.brand else it.brand }
            var rec = (old?.copy(vin = vin, year = old.year ?: vi?.modelYear, brand = oldBrand ?: old.brand) ?: dev.semanti.scan.core.vehicle.VehicleRecord("v${System.currentTimeMillis()}", vin = vin, brand = brand, year = vi?.modelYear))
                .copy(updatedAt = System.currentTimeMillis())
            // Auto VIN: 차종을 아직 모르면 배운 차대번호 → NHTSA → VIN 규칙 순서로 채워요
            if (rec.model.isBlank()) {
                conn.update { it.copy(busy = "차대번호로 차종 찾는 중…") }
                val g = resolveVin(vin)
                rec = g.apply(rec)
                FieldLog.event("차대번호", "${g.source}: ${rec.title} ${rec.engine}")
                conn.update { it.copy(busy = null) }
            }
            if (elm !== e) return
            saveVehicles(dev.semanti.scan.core.vehicle.VehicleRecord.upsert(vehicles.value, rec))
            vehicles.value.firstOrNull { it.vin == vin }?.let { applyVehicle(it, keepConnection = true) }
        }
        // 상용차를 골라 둔 채 승용차에 꽂은 경우: 차대번호가 다른 차고, 통신도 전압도 승용차 같으면 12V 기준으로 돌아가요
        if (e.truck?.likeCar == true && vin != null && !Catalog.isTruck(currentVehicle.value) && volt != null && !Volts.is24(volt)) {
            e.truck = null; Volts.truck = false; truckTried.value = emptyList(); conn.update { it.copy(truck = null, protocol = e.protocol.label) }
        }
        rememberLink(e.truck); knowUnits(e)
        conn.value.let { c -> FieldLog.event(if (silent) "연결됨(차는 답 없음)" else "연결됨", "${c.adapterLabel} · ${c.protocol} · 등급 ${c.grade} · 클론 의심 ${c.clone} · ${c.voltage}V · VIN ${c.vin ?: "없음"}(${c.vinSource ?: "-"}) · ${c.brand.label} ${c.modelYear ?: ""}") }
    }

    /** 이 차의 제조사와, 지난 검색에서 알아낸 제어기 주소를 연결에 알려 줘요. 검색을 다시 하지 않아도 제어기 하나하나에 바로 물을 수 있어요 */
    private fun knowUnits(e: ElmConnection) {
        e.maker = conn.value.brand.takeIf { it != Brand.OTHER } ?: currentVehicle.value?.brand?.takeIf { it != Brand.OTHER }
        if (e.truck == null) currentVehicle.value?.units?.forEach { e.rxMap.putIfAbsent(it.tx, it.rx) }
    }

    /** 상용차 통신 방식 찾기. 지난번에 통한 방식이 있으면 그것부터 확인해요 */
    private fun findTruck(e: ElmConnection, report: CalibrationReport?, step: (CalibrationStep) -> Unit): CalibrationReport? {
        val s = HeavySearch(e) { n, of, what -> step(CalibrationStep(6, "차량 통신 방식", "$what ($n/$of)", CalibrationStep.State.RUNNING)); conn.update { it.copy(busy = "통신 방식 $what") } }
        val l = s.run(currentVehicle.value?.link?.let { TruckLink.parse(it) })
        FieldLog.event("상용차 통신", (l?.label ?: "못 찾음") + " · " + s.tried.joinToString(" / ") { "${it.first}=${it.second}" })
        truckTried.value = s.tried.toList()
        step(CalibrationStep(6, "차량 통신 방식", l?.label ?: "차와 통신하지 못했어요", if (l != null) CalibrationStep.State.OK else CalibrationStep.State.FAIL))
        return report?.copy(steps = conn.value.steps, protocol = e.protocol)
    }
    /** 통한 방식을 고른 상용차 기록에 적어 둬요(다음 연결은 이것부터) */
    private fun rememberLink(l: TruckLink?) {
        val v = currentVehicle.value ?: return
        if (l == null || v.link == l.code || !Catalog.isTruck(v)) return
        val nv = v.copy(link = l.code)
        saveVehicles(vehicles.value.map { if (it.id == nv.id) nv else it }); currentVehicle.value = nv
    }
    /** 상용차인데 아직 통신 방식을 못 찾았으면 다시 찾아요(키를 늦게 켠 경우). 다시 찾기 단추도 이걸 불러요 */
    @Synchronized fun ensureTruck(e: ElmConnection, again: Boolean = false) {
        if (!Volts.truck || e.truck != null && !again) return
        conn.update { it.copy(busy = "통신 방식 찾는 중", error = null) }
        try { findTruck(e, null) { st -> conn.update { c -> c.copy(steps = (c.steps.filter { it.index != st.index } + st).sortedBy { it.index }) } } }
        finally {
            val vin = if (e.truck != null && conn.value.vin == null) runCatching { dev.semanti.scan.core.vehicle.VinReader.read(e) }.getOrNull() else null
            conn.update { it.copy(busy = null, truck = e.truck, protocol = e.truck?.label ?: e.protocol.label, error = if (e.truck == null) HeavySearch.FAILED else null, vin = vin?.vin ?: it.vin, vinSource = vin?.source ?: it.vinSource) }
            rememberLink(e.truck)
        }
        if (e.truck == null) error(HeavySearch.FAILED)
    }
    /** 마지막으로 통신 방식을 찾을 때 해 본 것과 결과('대형 상용차' 화면) */
    val truckTried = MutableStateFlow<List<Pair<String, String>>>(emptyList())

    /** 엔진 제어기의 주소인지(화면·검색 정리용) */
    fun isEngine(tx: String) = dev.semanti.scan.core.heavy.HeavyEcus.isEngine(tx, conn.value.truck?.iso == true) ||
        !Volts.truck && tx.toIntOrNull(16)?.let { dev.semanti.scan.core.uds.EcuHints.isEngine(it, conn.value.brand) } == true
    /** 고른 차에서 검색할 수 있는 시스템(주소, 이름). 상용차는 통신 방법에 따라 주소가 달라요 */
    fun systems(brand: Brand, v: dev.semanti.scan.core.vehicle.VehicleRecord? = currentVehicle.value): List<Pair<Int, String>> {
        val link = conn.value.truck ?: v?.takeIf { Catalog.isTruck(it) }?.let { TruckLink.parse(it.link) ?: TruckLink(dev.semanti.scan.core.elm.ObdProtocol.CAN_29_500, dev.semanti.scan.core.elm.Dialect.WWH) }
        val base = dev.semanti.scan.core.obd.FullScan.candidates(brand, link)
        // 승용차: 이 차에서 만났던 제어기 가운데 제조사 목록에 없는 것도 고를 수 있게
        if (link == null) return base + v?.units.orEmpty().mapNotNull { u -> u.tx.toIntOrNull(16)?.takeIf { t -> base.none { it.first == t } }?.let { it to u.name } }
        // 지난 검색에서 만난 제어기가 목록에 없으면 더해요
        return base + lastReport.value?.systems.orEmpty().filter { s -> s.tx.length > 3 && base.none { "%03X".format(it.first).equals(s.tx, true) } }.mapNotNull { s -> s.tx.toIntOrNull(16)?.let { it to s.name } }
    }

    /** 차대번호 직접 입력(자동으로 못 읽는 차) — 빈 값이면 지워요 */
    fun setManualVin(v: String) {
        val vin = v.trim().uppercase()
        settings.manualVin = vin
        // 꽂혀 있는 차가 스스로 알려 준 차대번호가 있으면 그것이 맞아요
        if (dev.semanti.scan.core.vehicle.VinReader.valid(vin) && conn.value.let { !it.connected || it.vinSource == null || it.vinSource == TYPED || it.vinSource == FROM_RECORD }) {
            // 이미 아는 차의 차대번호면 그 차로, 고른 차의 것과 다르면 다른 차예요
            val cur = currentVehicle.value; val known = vehicles.value.firstOrNull { it.vin == vin }
            if (known != null) { if (known.id != cur?.id) applyVehicle(known); conn.update { it.copy(vin = vin, vinSource = TYPED) }; return }
            if (cur != null && cur.vin.isNotBlank()) { settings.currentVehicle = ""; currentVehicle.value = null; settings.brandOverride = ""; freshCar() }
            val vi = Vin.decode(vin)
            val brand = settings.brandOverride.takeIf { it.isNotEmpty() }?.let { runCatching { Brand.valueOf(it) }.getOrNull() } ?: vi.brand
            conn.update { it.copy(vin = vin, vinSource = TYPED, brand = brand, modelYear = vi.modelYear) }
        }
    }
    /** 차대번호를 안 곳: 직접 넣은 것, 고른 차량 기록에 있던 것 */
    const val TYPED = "직접 입력"; const val FROM_RECORD = "차량 기록"
    /** 새로 고르는 차에 붙일 차대번호: 지금 꽂혀 있는 차의 것이나, 아직 어느 차에도 안 붙은 직접 넣은 것. 떠난 차의 것을 붙이면 앞 차의 기록을 다음 차로 덮어쓰게 돼요 */
    fun vinHere(): String = conn.value.let { c -> c.vin?.takeIf { v -> c.connected || c.vinSource == TYPED && vehicles.value.none { it.vin == v } } }.orEmpty()

    fun disconnect() { if (elm != null) FieldLog.event("연결 끊음"); Guiding.halt(); close(); lost = false; Driving.reset() }
    private fun close() { TeslaRunner.detach(); elm?.close(); elm = null; knownCar = null; conn.update { it.copy(connected = false, truck = null) } }

    /** 현장 기록 보내기에 붙는 상황 정보(비밀번호·API 키·차량번호·메모는 넣지 않아요) */
    fun fieldInfo(): String = buildString {
        val c = conn.value
        append("앱 ${BuildConfig.VERSION_NAME} · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})\n")
        append("어댑터 종류: ${settings.adapterType.label} · 이름: ${c.adapterLabel.ifBlank { "-" }} · 연결: ${c.connected} · 바쁨: ${c.busy ?: "-"}\n")
        append("통신: ${c.protocol ?: "-"} · 등급: ${c.grade ?: "-"} · 클론 의심: ${c.clone} · 전압: ${c.voltage ?: "-"}V\n")
        elm?.let { e -> append("어댑터 버전: ${e.version} · 맞춤값: ${e.profile}\n") }
        append("VIN: ${c.vin ?: "없음"} (${c.vinSource ?: "-"}) · 브랜드: ${c.brand.label} · 연식: ${c.modelYear ?: "-"}\n")
        currentVehicle.value?.let { v -> append("고른 차: ${v.title} · ${v.fuel} ${v.engine}\n") }
        if (Volts.truck) append("24V 상용차 통신: ${c.truck?.label ?: "못 찾음"}\n" + truckTried.value.joinToString("") { "  ${it.first}: ${it.second}\n" })
        c.error?.let { append("마지막 오류: $it\n") }
        c.steps.forEach { st -> append("맞춤 ${st.index}. ${st.title}: ${st.detail}\n") }
        lastReport.value?.let { r -> append("마지막 전체 스캔: ${"%.1f".format(r.seconds)}초 · 고장 ${r.faultCount} · 정상 ${r.okCount} · 무응답 ${r.silentCount} · 표준 OBD 코드 ${r.obdDtcs.size}\n")
            r.systems.forEach { s -> append("  ${s.tx} ${s.name}: ${s.state.label}${s.dtcs.takeIf { it.isNotEmpty() }?.joinToString(prefix = " ", separator = ",") { it.full } ?: ""}${s.note?.let { " ($it)" } ?: ""}\n") } }
    }

    fun setBrand(b: Brand?) {
        settings.brandOverride = b?.name ?: ""
        val auto = conn.value.vin?.let { Vin.decode(it).brand } ?: Brand.OTHER
        conn.update { it.copy(brand = b ?: auto) }; elm?.let { knowUnits(it) }
    }


    /** OBDb 차종 신호 정의 내려받기(github raw) → 앱 안에 보관 */
    fun downloadSignalSet(repo: String) {
        val name = repo.trim().substringAfterLast('/')
        if (name.isEmpty()) { settings.obdbFor = ""; ensureSignalSet(currentVehicle.value); return }   // 비우면 차종에 맞는 정의로 돌아가요
        val text = Http.get(SignalSet.sourceUrl(name))
        val ss = SignalSet.parse(name, text); signalTurn.incrementAndGet()
        File(app.filesDir, "obdb.json").put(text)
        runCatching { File(app.filesDir, "obdb").apply { mkdirs() }.resolve("$name.json").put(text) }   // 차종별 보관(오프라인에서 차 바꿀 때)
        settings.obdbRepo = name; settings.obdbFor = currentVehicle.value?.id ?: "none"
        useSignalSet(ss); ownSignals(currentVehicle.value)
    }
    /** 직접 받은 정의를 쓰는 중이라고 적고, 이 차에서 확인해 둔 응답을 불러와요 */
    private fun ownSignals(r: dev.semanti.scan.core.vehicle.VehicleRecord?) { val name = settings.obdbRepo; signalRef.value = null; loadAlive(name, r); signalStatus.value = signalSet.value?.let { "$name · ${it.signalCount}개 항목 · 직접 고른 정의" } ?: "직접 고른 정의($name)를 불러오지 못했어요. '정의 바꾸기'에서 다시 받아 주세요" }
    /** 정의를 받는 사이에 다른 차를 고르면 앞 차의 정의가 늦게 와서 덮지 않게 */
    private val signalTurn = java.util.concurrent.atomic.AtomicInteger()
    /** 받은 정의 전체. 화면에는 지금 차의 연식에 해당하는 항목만 내놔요 */
    @Volatile private var signalAll: SignalSet? = null
    private fun useSignalSet(s: SignalSet?, year: Int? = currentVehicle.value?.year) { signalAll = s; signalSet.value = s?.forYear(year) }

    /** 확장 센서 정의 상태(화면 표시용) */
    val signalStatus = MutableStateFlow("")
    /** 지금 쓰는 정의가 어디서 왔는지(형제 차종이나 제조사 공통이면 exact=false) */
    val signalRef = MutableStateFlow<dev.semanti.scan.core.vehicle.ObdbMap.Ref?>(null)
    /** '응답 확인'으로 이 차에서 답한 요청들(없으면 아직 확인 안 함) */
    val signalAlive = MutableStateFlow<Set<String>?>(null)

    private fun aliveFile(repo: String, r: dev.semanti.scan.core.vehicle.VehicleRecord?) =
        File(app.filesDir, "obdb").apply { mkdirs() }.resolve("alive_${repo}_${(r?.id ?: "none").filter { it.isLetterOrDigit() }.take(40)}.json")
    private fun loadAlive(repo: String, r: dev.semanti.scan.core.vehicle.VehicleRecord?) {
        signalAlive.value = runCatching { dev.semanti.scan.core.json.Json.parse(aliveFile(repo, r).readText()).arr().map { it.toString() }.toSet() }.getOrNull()
    }
    fun saveSignalAlive(alive: Set<String>?) {
        val repo = signalSet.value?.name ?: return
        val f = aliveFile(repo, currentVehicle.value)
        if (alive == null) f.delete() else f.put(dev.semanti.scan.core.json.Json.stringify(alive.toList()))
        signalAlive.value = alive
        FieldLog.event("확장 센서", if (alive == null) "응답 확인 지움" else "응답 확인: ${alive.size}개 요청이 답함 ($repo)")
    }

    /** 고른 차에 맞는 확장 센서 정의를 자동으로 맞춰요: 정확한 정의 → 형제 차종 → 제조사 공통 순서로, 받아 둔 게 있으면 그걸 써요 */
    fun ensureSignalSet(r: dev.semanti.scan.core.vehicle.VehicleRecord?) {
        val me = signalTurn.incrementAndGet()
        // 이 차에 쓰려고 직접 받은 정의는 그대로 둬요
        if (settings.obdbRepo.isNotEmpty() && settings.obdbFor == (r?.id ?: "none")) {
            val own = settings.obdbRepo; useSignalSet(signalAll?.takeIf { it.name == own } ?: runCatching { SignalSet.parse(own, File(app.filesDir, "obdb/$own.json").readText()) }.getOrNull(), r?.year); ownSignals(r); return
        }
        val cands = dev.semanti.scan.core.vehicle.ObdbMap.candidates(r)
        // 앞 차의 정의를 이 차의 것처럼 두지 않아요. 같은 번호라도 차마다 계산식이 달라서 틀린 값이 나와요
        if (signalAll != null && cands.none { it.repo == signalAll?.name }) { useSignalSet(null); signalRef.value = null; signalAlive.value = null }
        if (cands.isEmpty()) {
            signalRef.value = null
            signalStatus.value = if (r?.model.isNullOrBlank()) "" else "${r?.model}: 공개된 확장 센서 정의가 없어요. 확장 센서 화면의 '항목 찾기'로 이 차가 답하는 항목을 직접 찾을 수 있어요."
            return
        }
        fun label(ref: dev.semanti.scan.core.vehicle.ObdbMap.Ref) = if (ref.exact) "${ref.repo} · ${signalSet.value?.signalCount}개 항목"
            else "${r?.model}: 딱 맞는 정의가 없어 ${ref.repo} 정의를 참고로 써요 — ${ref.why}. '응답 확인'을 눌러 이 차에서 되는 것만 남기세요."
        cands.firstOrNull { it.repo == settings.obdbRepo && signalAll?.name == it.repo }?.let { useSignalSet(signalAll, r?.year); signalRef.value = it; loadAlive(it.repo, r); signalStatus.value = label(it); return }
        kotlin.concurrent.thread(name = "obdb") {
            var used: dev.semanti.scan.core.vehicle.ObdbMap.Ref? = null; var netFail = false
            for (ref in cands) {
                if (signalTurn.get() != me) return@thread
                val cached = File(app.filesDir, "obdb/${ref.repo}.json")
                val text = runCatching {
                    if (cached.exists()) cached.readText() else { signalStatus.value = "${ref.repo} 확장 센서 정의 받는 중…"; Http.get(SignalSet.sourceUrl(ref.repo)) }
                }.getOrElse { netFail = true; null } ?: continue
                val ss = runCatching { SignalSet.parse(ref.repo, text) }.getOrNull() ?: continue
                if (ss.signalCount < 5) continue      // 저장소는 있는데 아직 비어 있는 차종 → 다음 후보
                runCatching { File(app.filesDir, "obdb").apply { mkdirs() }.resolve("${ref.repo}.json").put(text) }
                if (signalTurn.get() != me) return@thread
                runCatching { File(app.filesDir, "obdb.json").put(text) }
                settings.obdbRepo = ref.repo; useSignalSet(ss, r?.year); used = ref; break
            }
            if (signalTurn.get() != me) return@thread
            signalRef.value = used
            if (used != null) loadAlive(used.repo, r)
            signalStatus.value = used?.let { label(it) } ?: if (netFail) "확장 센서 정의를 못 받았어요(인터넷 확인): ${cands.first().repo}" else "${r?.model}: 공개 정의가 아직 비어 있어요. 확장 센서 화면의 '항목 찾기'를 써 보세요."
            FieldLog.event("확장 센서", signalStatus.value)
        }
    }

    // 항목 찾기 결과(차·제어기별 보관)
    fun didFile(tx: String) = File(app.filesDir, "didscan").apply { mkdirs() }.resolve("${(currentVehicle.value?.id ?: "none").filter { it.isLetterOrDigit() }.take(40)}_${tx.uppercase()}.json")

    private fun loadCachedSignalSet() {
        val f = File(app.filesDir, "obdb.json")
        if (f.exists() && settings.obdbRepo.isNotEmpty()) useSignalSet(runCatching { SignalSet.parse(settings.obdbRepo, f.readText()) }.getOrNull())
    }

    fun rpmAndSpeed(): Pair<Double?, Double?> {
        val e = elm ?: return null to null
        val v = runCatching { ObdService(e).readPids(listOfNotNull(Pids.find("rpm"), Pids.find("speed"))) }.getOrElse { emptyList() }
        return v.firstOrNull { it.def.key == "rpm" }?.value to v.firstOrNull { it.def.key == "speed" }?.value
    }

    fun context(): Context = app

    // ── 강제구동 정의(사용자가 불러온 JSON) ─────────────────────────
    private fun actFile() = File(app.filesDir, "actuators.json")
    private fun loadActuators() { actuators.value = runCatching { dev.semanti.scan.core.actuator.ActuatorTest.listFrom(dev.semanti.scan.core.json.Json.parse(actFile().readText())) }.getOrElse { emptyList() } }
    fun saveActuators(list: List<dev.semanti.scan.core.actuator.ActuatorTest>) {
        actFile().put(dev.semanti.scan.core.json.Json.stringify(mapOf("tests" to list.map { it.toMap() }), pretty = true)); actuators.value = list
    }

    // ── 특수 기능 정의(사용자가 불러온 JSON) ─────────────────────────
    private fun spFile() = File(app.filesDir, "specials.json")
    private fun loadSpecials() { specials.value = runCatching { dev.semanti.scan.core.special.SpecialFunction.listFrom(dev.semanti.scan.core.json.Json.parse(spFile().readText())) }.getOrElse { emptyList() } }
    fun saveSpecials(list: List<dev.semanti.scan.core.special.SpecialFunction>) {
        spFile().put(dev.semanti.scan.core.json.Json.stringify(mapOf("functions" to list.map { it.toMap() }), pretty = true)); specials.value = list
    }

    // ── 수리 기록 ───────────────────────────────────────────────
    private fun caseFile() = File(app.filesDir, "cases.json")
    private fun loadCases() { cases.value = runCatching { dev.semanti.scan.core.json.Json.parse(caseFile().readText()).arr().map { dev.semanti.scan.core.community.RepairCase.fromMap(it.obj()) } }.getOrElse { emptyList() } }
    fun saveCase(c: dev.semanti.scan.core.community.RepairCase) {
        val list = (cases.value.filter { it.id != c.id } + c).sortedByDescending { it.createdAt }
        caseFile().put(dev.semanti.scan.core.json.Json.stringify(list.map { it.toMap() })); cases.value = list
        val attached = c.diagnoses.map { it.id }.toSet()
        if (diagnoses.value.any { it.id in attached }) { val rest = diagnoses.value.filter { it.id !in attached }; dxFile().put(dev.semanti.scan.core.json.Json.stringify(rest.map { it.toMap() })); diagnoses.value = rest }
    }
    fun deleteCase(id: String) { val list = cases.value.filter { it.id != id }; caseFile().put(dev.semanti.scan.core.json.Json.stringify(list.map { it.toMap() })); cases.value = list }

    /** AI 에게 알려 줄 지금 차 정보(연료·변속기·실제로 있는 제어기) — 없는 시스템을 묻지 않게 */
    fun vehicleContext(): String {
        val r = currentVehicle.value ?: return ""
        if (TeslaRunner.active) return "지금 차: ${r.title}(테슬라). 표준 OBD·UDS 에는 답하지 않으니 tesla_read 로 읽은 값과 경고 번호만 써. 다른 읽기 도구는 막혀 있어."
        val parts = listOfNotNull(r.title, r.engine.ifBlank { null }, dev.semanti.scan.core.vehicle.Fit.transmission(r).ifBlank { null }?.let { "변속기 $it" },
            r.ecus.takeIf { it.isNotEmpty() }?.let { "지난 스캔에서 응답한 제어기 ${it.joinToString(",")}" })
        return "지금 차: " + parts.joinToString(" · ") + ". 이 차에 없는 시스템(예: 수동 변속기의 TCU, 전기차의 엔진)은 묻거나 읽지 마."
    }

    // ── 차대번호 해석(Auto VIN) ─────────────────────────────────
    val vinBook = MutableStateFlow<List<dev.semanti.scan.core.vehicle.VinPattern>>(emptyList())
    private fun vbFile() = File(app.filesDir, "vinbook.json")
    private fun loadVinBook() { vinBook.value = runCatching { dev.semanti.scan.core.vehicle.VinBook.parse(vbFile().readText()) }.getOrElse { emptyList() } }
    /** 차종을 확인한 차는 VIN 앞 8글자를 기억해 둬요(이 기기에만). 같은 앞자리 차는 다음부터 바로 채워져요 */
    fun learnVin(r: dev.semanti.scan.core.vehicle.VehicleRecord) {
        val list = dev.semanti.scan.core.vehicle.VinBook.learn(vinBook.value, r)
        if (list === vinBook.value) return
        runCatching { vbFile().put(dev.semanti.scan.core.vehicle.VinBook.dump(list)) }; vinBook.value = list
    }
    /** 네트워크를 쓰니 화면 스레드에서 부르지 마세요 */
    fun resolveVin(vin: String): dev.semanti.scan.core.vehicle.VinGuess {
        // 차 옆에는 인터넷이 없을 때가 많아요(와이파이 진단기에 붙으면 더 그래요). 되는지 먼저 보고, 되더라도 오래 붙들지 않아요. 연결이 그만큼 늦어지니까요
        val net: ((String) -> Map<String, String>)? = if (online()) { v -> dev.semanti.scan.core.data.Nhtsa.decodeVin({ Http.get(it, 6) }, v) } else null
        return dev.semanti.scan.core.vehicle.VinResolve.resolve(vin, vinBook.value, net)
    }
    /** 지금 붙어 있는 망으로 인터넷이 되는지 */
    private fun online(): Boolean = runCatching { val cm = app.getSystemService(ConnectivityManager::class.java); cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true }.getOrDefault(true)

    // ── 차량 기록 ───────────────────────────────────────────────
    private fun vFile() = File(app.filesDir, "vehicles.json")
    private fun loadVehicles() {
        vehicles.value = runCatching { dev.semanti.scan.core.json.Json.parse(vFile().readText()).arr().map { dev.semanti.scan.core.vehicle.VehicleRecord.fromMap(it.obj()) } }.getOrElse { emptyList() }
        currentVehicle.value = vehicles.value.firstOrNull { it.id == settings.currentVehicle }
        Volts.truck = Catalog.isTruck(currentVehicle.value)
        loadVinBook()
        DtcNotes.init(app.filesDir)
        dev.semanti.scan.core.obd.DtcText.brand = { conn.value.brand.takeIf { it != Brand.OTHER } ?: currentVehicle.value?.brand }
        // 센서 진단·기준값이 엔진 종류(가솔린·디젤·LPG·하이브리드·전기)를 따르게, 고른 차의 연료를 알려 줘요
        dev.semanti.scan.core.obd.EngineKind.recordFuel = { currentVehicle.value?.fuel?.ifBlank { null } ?: settings.fuel.ifBlank { null } }
        ensureSignalSet(currentVehicle.value)
    }
    fun saveVehicles(list: List<dev.semanti.scan.core.vehicle.VehicleRecord>) {
        vFile().put(dev.semanti.scan.core.json.Json.stringify(list.map { it.toMap() })); vehicles.value = list
        currentVehicle.value?.let { c -> currentVehicle.value = list.firstOrNull { it.id == c.id } }
    }
    /** 차량 기록을 지금 차로: 차종·연식·엔진을 설정에 채우고, 브랜드 색도 바꿔요 */
    fun applyVehicle(r: dev.semanti.scan.core.vehicle.VehicleRecord, keepConnection: Boolean = false) {
        val before = currentVehicle.value
        settings.currentVehicle = r.id
        currentVehicle.value = r
        val truck = Catalog.isTruck(r)
        // 핀 배치까지 다른 차는 '다시 안 보기'를 눌렀어도 한 번 알려 줘요
        if (!keepConnection && truck && settings.truckSeen != r.id) { settings.truckSeen = r.id; if (settings.truckQuiet != "1" || Catalog.needsPinAdapter(r)) truckNotice.value = r }
        val tesla = dev.semanti.scan.core.tesla.TeslaCars.isTesla(r); val was = dev.semanti.scan.core.tesla.TeslaCars.isTesla(before)
        val hop = (tesla || was) && (before?.id != r.id || tesla != was)   // 테슬라는 듣기만 하는 연결이라 묻는 연결과 서로 못 써요
        if (!keepConnection && (truck != Volts.truck || hop)) {
            // 승용차 ↔ 24V 상용차 ↔ 테슬라로 바꾸면 통신을 처음부터 다시 찾아야 해요. 앞 차의 결과도 남기지 않아요
            val linked = elm != null; if (linked) disconnect(); if (hop) TeslaRunner.reset()
            Volts.truck = truck; lastReport.value = null; truckTried.value = emptyList(); DiagRunner.leaveOldCar(null, sure = true); BatteryRunner.reset(); swaps.update { it + 1 }
            if (linked) kotlin.concurrent.thread(name = "reconnect") { connect(false) }
        } else if (!keepConnection) Volts.truck = truck || Volts.truck && elm?.truck != null
        // 앞 차에 붙어 있는 채로 다른 차를 골랐어요. 고른 차는 지금 꽂혀 있지 않으니 연결을 놓아서, 앞 차에서 읽은 것이 고른 차의 기록에 남지 않게 해요
        // (데모 차는 여러 차종을 둘러보는 것이라 그대로 둬요)
        val here = conn.value.let { c -> c.vin?.takeIf { c.connected && c.vinSource != TYPED && c.vinSource != FROM_RECORD } }
        if (!keepConnection && !hop && elm != null && here != null && r.vin != here && before?.id != r.id && (demoCar == null || demoVin != null)) { disconnect(); dev.semanti.scan.ui.Ui.snack("앞 차와의 연결을 끊었어요. 이 차에 꽂고 연결해 주세요") }
        if (before != null && before.id != r.id) freshCar()
        if (r.model.isNotBlank()) settings.vehicleModel = r.model
        r.displacementL?.let { settings.displacementL = it.toString() }
        r.cylinders?.let { settings.cylinders = it.toString() }
        settings.fuel = r.fuel
        dev.semanti.scan.core.obd.EngineKind.ofFuel(r.fuel)?.let { dev.semanti.scan.core.obd.EngineKind.current = it }
        if (r.brand != Brand.OTHER && !keepConnection) settings.brandOverride = r.brand.name
        conn.update { it.copy(brand = if (r.brand != Brand.OTHER) r.brand else it.brand, modelYear = r.year ?: it.modelYear) }
        if (!keepConnection) {
            if (settings.manualVin != r.vin) settings.manualVin = ""   // 직접 넣은 차대번호는 그 차에만 써요
            // 꽂기 전에 다음 차를 고른 거예요. 앞 차의 차대번호·고장코드·읽은 값을 이 차의 것으로 보이지 않게 해요(앞 차의 결과는 진단 기록에 남아 있어요)
            if (elm == null) {
                conn.update { it.copy(vin = r.vin.ifBlank { null }, vinSource = if (r.vin.isBlank()) null else FROM_RECORD, modelYear = r.year) }
                if (before != null && before.id != r.id && (r.vin.isBlank() || r.vin != before.vin)) { lastReport.value = null; DiagRunner.leaveOldCar(null, sure = true); carKey.value = "pick" + r.id; BatteryRunner.reset(); swaps.update { it + 1 } }
            }
        }
        elm?.let { knowUnits(it) }
        ensureSignalSet(r)
    }
    /** 앞 차에 딸린 값(차종 이름·배기량·기통 수·연료·타이어 둘레)을 비워요. 남겨 두면 다음 차의 공기량과 소리를 앞 차의 배기량·기통 수로 계산해요 */
    private fun freshCar() { audio.forget(); GuidedCapture.past.value = emptyMap(); settings.vehicleModel = ""; settings.displacementL = ""; settings.cylinders = "4"; settings.tireCircM = "2.0"; settings.fuel = ""; dev.semanti.scan.core.obd.EngineKind.current = dev.semanti.scan.core.obd.EngineKind.UNKNOWN }
    /** 정비 기록의 '수리 전'으로 붙일 검색: 이 차에서 가장 최근에 한 것. 다른 차의 검색을 붙이지 않아요 */
    fun beforeScan(): String? = (conn.value.vin ?: currentVehicle.value?.vin?.ifBlank { null })?.let { v -> history.list().firstOrNull { it.vin == v && !it.silent }?.id } ?: lastReport.value?.let { "scan_${it.startedAt}" }?.takeIf { history.load(it) != null }
    fun deleteVehicle(id: String) { UsualBook.forget(id, vehicles.value.firstOrNull { it.id == id }?.vin.orEmpty()); val vin = vehicles.value.firstOrNull { it.id == id }?.vin.orEmpty()
        saveVehicles(vehicles.value.filter { it.id != id }); if (vin.isNotBlank()) { if (settings.manualVin == vin) settings.manualVin = ""; if (elm == null) conn.update { if (it.vin == vin) it.copy(vin = null, vinSource = null) else it } }
        if (settings.currentVehicle == id) { settings.currentVehicle = ""; currentVehicle.value = null; freshCar() } }

    // ── 소리 기준 녹음 ─────────────────────────────────────────
    private fun spFile2() = File(app.filesDir, "sound_profiles.json")
    private fun loadProfiles() { soundProfiles.value = runCatching { dev.semanti.scan.core.json.Json.parse(spFile2().readText()).arr().map { dev.semanti.scan.core.nvh.SoundProfile.fromMap(it.obj()) } }.getOrElse { emptyList() } }
    fun saveProfiles(list: List<dev.semanti.scan.core.nvh.SoundProfile>) { spFile2().put(dev.semanti.scan.core.json.Json.stringify(list.map { it.toMap() })); soundProfiles.value = list }

    // ── 사용자 PID ─────────────────────────────────────────────
    private fun cpFile() = File(app.filesDir, "custom_pids.json")
    private fun loadCustomPids() { customPids.value = runCatching { dev.semanti.scan.core.obd.CustomPid.listFrom(dev.semanti.scan.core.json.Json.parse(cpFile().readText())) }.getOrElse { emptyList() } }
    fun saveCustomPids(list: List<dev.semanti.scan.core.obd.CustomPid>) {
        cpFile().put(dev.semanti.scan.core.json.Json.stringify(mapOf("pids" to list.map { it.toMap() }), pretty = true)); customPids.value = list
    }

    // ── AI 진단 리뷰 ────────────────────────────────────────────
    private fun dxFile() = File(app.filesDir, "diagnoses.json")
    private fun loadDiagnoses() { diagnoses.value = runCatching { dev.semanti.scan.core.json.Json.parse(dxFile().readText()).arr().map { dev.semanti.scan.core.community.AiDiagnosis.fromMap(it.obj()) } }.getOrElse { emptyList() } }
    @Synchronized fun saveDiagnosis(d: dev.semanti.scan.core.community.AiDiagnosis) {
        val list = (listOf(d) + diagnoses.value.filter { it.id != d.id }).take(200)
        dxFile().put(dev.semanti.scan.core.json.Json.stringify(list.map { it.toMap() })); diagnoses.value = list
    }
    @Synchronized fun removeDiagnosis(id: String) {
        val list = diagnoses.value.filter { it.id != id }
        dxFile().put(dev.semanti.scan.core.json.Json.stringify(list.map { it.toMap() })); diagnoses.value = list
    }
    /** 모델별 성적(내 기록 기준) */
    fun scoreboard() = dev.semanti.scan.core.community.AiDiagnosis.scoreboard(cases.value.flatMap { it.diagnoses })

    // ── 커뮤니티(다리 서버의 /api/cases) ───────────────────────────
    /** 커뮤니티는 아직 닫아 둬요(사용량 보호). 열 때 true + 다리의 COMMUNITY_ENABLED="true". */
    const val COMMUNITY_OPEN = false
    fun communityBase(): String? = settings.bridgeUrl.trim().trimEnd('/').takeIf { it.startsWith("http") }
    fun communitySearch(code: String, vin: String?): Any? {
        if (!COMMUNITY_OPEN) return null
        val base = communityBase() ?: return null
        val q = "code=" + java.net.URLEncoder.encode(code, "UTF-8") + (vin?.takeIf { it.isNotBlank() }?.let { "&vin=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "")
        val list = dev.semanti.scan.core.json.Json.parse(Http.get("$base/api/cases?$q"))
        val stats = runCatching { dev.semanti.scan.core.json.Json.parse(Http.get("$base/api/cases/stats?code=" + java.net.URLEncoder.encode(code, "UTF-8"))) }.getOrNull()
        return mapOf("result" to list, "stats" to stats)
    }
    fun communityUpload(c: dev.semanti.scan.core.community.RepairCase): String {
        if (!COMMUNITY_OPEN) throw IllegalStateException("커뮤니티는 아직 열리지 않았어요")
        val base = communityBase() ?: throw IllegalStateException("환경설정 › AI 에서 다리 주소를 넣어 주세요(커뮤니티 서버도 같은 주소예요)")
        val body = c.toPublic() + mapOf("consent" to true)
        val (code, text) = Http.postJson("$base/api/cases", dev.semanti.scan.core.json.Json.stringify(body))
        if (code !in 200..299) throw IllegalStateException("업로드 실패 $code: ${text.take(200)}")
        saveCase(c.copy(uploaded = true))
        return "올렸어요"
    }
}
