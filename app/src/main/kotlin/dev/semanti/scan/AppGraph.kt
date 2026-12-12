package dev.semanti.scan

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
    val brand: Brand = Brand.OTHER,
    val modelYear: Int? = null,
    val calibration: CalibrationReport? = null,
    val steps: List<CalibrationStep> = emptyList(),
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

    fun init(a: Application) {
        app = a; settings = Settings(a); audio = AudioCapture(a)
        loadCachedSignalSet()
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
                "obdbSignalSet" to AppGraph.signalSet.value?.let { "${it.name} (${it.signalCount}개 신호)" }, "error" to c.error)
        }
        override fun nvhCapture(seconds: Double, withRpm: Boolean): Map<String, Any?>? {
            if (foreground <= 0) throw IllegalStateException("앱을 화면에 띄워 둔 상태에서만 녹음할 수 있어요(분할 화면 OK)")
            return audio.captureAndAnalyze(seconds, withRpm)
        }
    }

    private fun openTransport(): ElmTransport {
        val s = settings
        return when (s.adapterType) {
            AdapterType.DEMO -> FakeElm327(latencyMs = 15)
            AdapterType.BT_CLASSIC -> BluetoothSppTransport(app, s.btAddress.ifEmpty { throw IllegalStateException("설정에서 블루투스 어댑터를 골라 주세요") })
            AdapterType.BLE -> BleUartTransport(app, s.bleAddress.ifEmpty { throw IllegalStateException("설정에서 BLE 어댑터를 찾아 골라 주세요") })
            AdapterType.USB -> UsbSerialTransport(app, s.usbBaud)
            AdapterType.WIFI -> {
                // 인터넷 없는 OBD 와이파이에 붙어 있어도 소켓이 그 와이파이로 나가게 해요
                val cm = app.getSystemService(ConnectivityManager::class.java)
                val wifi = cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
                TcpTransport(s.wifiHost, s.wifiPort.toIntOrNull() ?: 35000, wifi?.socketFactory ?: javax.net.SocketFactory.getDefault())
            }
        }
    }

    private fun adapterId(): String = when (settings.adapterType) {
        AdapterType.BT_CLASSIC -> "bt:" + settings.btAddress; AdapterType.BLE -> "ble:" + settings.bleAddress
        AdapterType.WIFI -> "wifi:" + settings.wifiHost; AdapterType.USB -> "usb"; AdapterType.DEMO -> "demo"
    }

    /** 어댑터 연결. 처음이거나 forceCalibrate 면 "어댑터 맞춤"을 하고 결과를 어댑터별로 저장해요. 백그라운드 스레드에서 불러요. */
    @Synchronized fun connect(forceCalibrate: Boolean) {
        disconnect()
        conn.update { it.copy(busy = "연결 중…", error = null, steps = emptyList(), adapterLabel = settings.adapterType.label) }
        try {
            val t = openTransport()
            val e = ElmConnection(t)
            val saved = settings.profileFor(adapterId())
            var report: CalibrationReport? = null
            if (saved == null || forceCalibrate) {
                report = AdapterCalibrator(e).run(t.name) { step -> conn.update { c -> c.copy(steps = (c.steps.filter { it.index != step.index } + step).sortedBy { it.index }, busy = step.title + "…") } }
                settings.saveProfile(adapterId(), report.profile)
            } else {
                e.profile = saved
                e.initialize()
            }
            elm = e
            val vin = report?.vin ?: runCatching { ObdService(e).readVin() }.getOrNull()
            val vi = vin?.let { Vin.decode(it) }
            val brand = settings.brandOverride.takeIf { it.isNotEmpty() }?.let { runCatching { Brand.valueOf(it) }.getOrNull() } ?: vi?.brand ?: Brand.OTHER
            conn.update {
                it.copy(adapterLabel = t.name, connected = true, busy = null, protocol = e.protocol.label, grade = e.profile.grade,
                    clone = e.profile.cloneSuspected, voltage = runCatching { e.batteryVoltage() }.getOrNull(), vin = vin, brand = brand,
                    modelYear = vi?.modelYear, calibration = report ?: it.calibration)
            }
        } catch (ex: Exception) {
            conn.update { it.copy(connected = false, busy = null, error = ex.message ?: ex.javaClass.simpleName) }
        }
    }

    fun disconnect() { elm?.close(); elm = null; conn.update { it.copy(connected = false) } }

    fun setBrand(b: Brand?) {
        settings.brandOverride = b?.name ?: ""
        val auto = conn.value.vin?.let { Vin.decode(it).brand } ?: Brand.OTHER
        conn.update { it.copy(brand = b ?: auto) }
    }

    fun refreshVoltage() { elm?.let { e -> runCatching { e.batteryVoltage() }.getOrNull()?.let { v -> conn.update { it.copy(voltage = v) } } } }

    /** OBDb 차종 신호 정의 내려받기(github raw) → 앱 안에 보관 */
    fun downloadSignalSet(repo: String) {
        val text = Http.get(SignalSet.sourceUrl(repo.trim()))
        val ss = SignalSet.parse(repo.trim(), text)
        File(app.filesDir, "obdb.json").writeText(text)
        settings.obdbRepo = repo.trim()
        signalSet.value = ss
    }

    private fun loadCachedSignalSet() {
        val f = File(app.filesDir, "obdb.json")
        if (f.exists() && settings.obdbRepo.isNotEmpty()) signalSet.value = runCatching { SignalSet.parse(settings.obdbRepo, f.readText()) }.getOrNull()
    }

    fun rpmAndSpeed(): Pair<Double?, Double?> {
        val e = elm ?: return null to null
        val v = runCatching { ObdService(e).readPids(listOfNotNull(Pids.find("rpm"), Pids.find("speed"))) }.getOrElse { emptyList() }
        return v.firstOrNull { it.def.key == "rpm" }?.value to v.firstOrNull { it.def.key == "speed" }?.value
    }

    fun context(): Context = app
}
