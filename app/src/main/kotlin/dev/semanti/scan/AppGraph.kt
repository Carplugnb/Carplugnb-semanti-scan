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
    /** 차량 기록(지스캔 차량 등록) — 가장 최근이 맨 앞 */
    val vehicles = MutableStateFlow<List<dev.semanti.scan.core.vehicle.VehicleRecord>>(emptyList())
    /** 지금 고른 차량 기록 */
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
        loadCachedSignalSet(); loadActuators(); loadCases(); loadSpecials(); loadDiagnoses(); loadCustomPids(); loadProfiles(); loadVehicles(); DiagRunner.init()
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
        override val history get() = AppGraph.history
        override val manual get() = AppGraph.manual
        override fun actuators() = AppGraph.actuators.value + dev.semanti.scan.core.actuator.PublicActuators.forVehicle(currentVehicle.value)
        override fun specials() = AppGraph.specials.value
        override fun communitySearch(code: String, wmi: String?): Any? = AppGraph.communitySearch(code, wmi)
        override val vin: String? get() = conn.value.vin
        override fun customPids() = AppGraph.customPids.value
        override val shopTerms: Boolean get() = settings.termStyle == "shop"
        override val httpGet get() = dev.semanti.scan.core.data.Nhtsa.Get { Http.get(it) }
        override fun manualPage(): Map<String, Any?>? = AppGraph.manualPage.value
        override fun manualBrowser(): dev.semanti.scan.core.tools.ManualBrowser = dev.semanti.scan.ui.ManualController
        override fun recordDiagnosis(d: dev.semanti.scan.core.community.AiDiagnosis): Boolean { AppGraph.saveDiagnosis(d); return true }
        override fun diagnose(action: String, a: Map<String, Any?>): Map<String, Any?>? = DiagRunner.tool(action, a)
        override fun saveDtcNote(code: String, text: String, source: String): Boolean = DtcNotes.save(code, text, source)
        override val communityEnabled get() = COMMUNITY_OPEN
        override val displacementL: Double? get() = settings.displacementL.toDoubleOrNull()
        override fun nvhCapture(seconds: Double, withRpm: Boolean): Map<String, Any?>? {
            if (foreground <= 0) throw IllegalStateException("앱을 화면에 띄워 둔 상태에서만 녹음할 수 있어요(분할 화면 OK)")
            return audio.captureAndAnalyze(seconds, withRpm)
        }
        override fun vibrationCapture(seconds: Double): Map<String, Any?>? {
            if (vibration.info()["available"] != true) return null
            return vibration.capture(seconds)
        }
        override fun guidedCapture(req: dev.semanti.scan.core.nvh.GuideRequest): Map<String, Any?>? {
            if (foreground <= 0) throw IllegalStateException("앱을 화면에 띄워 둔 상태에서만 안내 녹음을 할 수 있어요")
            return GuidedCapture.run(req)
        }
        override fun soundCompare(baseLabel: String?): Map<String, Any?>? {
            val base = soundProfiles.value.let { l -> if (baseLabel.isNullOrBlank()) l.maxByOrNull { it.at } else l.firstOrNull { it.label == baseLabel } } ?: return null
            val now = audio.lastProfile("방금 녹음") ?: return null
            return dev.semanti.scan.core.nvh.SoundCompare.compare(base, now)
        }
    }

    /** 데모 차량일 때만: 측정 시험에서 페달·시동을 흉내 내요 */
    @Volatile var demoCar: FakeElm327? = null; private set
    private fun openTransport(): ElmTransport {
        val s = settings; demoCar = null
        return when (s.adapterType) {
            AdapterType.DEMO -> FakeElm327(latencyMs = 15).also { demoCar = it }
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
        FieldLog.event("연결", "${settings.adapterType.label}" + if (forceCalibrate) " · 어댑터 맞춤 다시" else "")
        try {
            val t = openTransport()
            val e = ElmConnection(t)
            val saved = settings.profileFor(adapterId())
            // 연결 중에 알아낸 것(수신 필터 푸는 방법)도 어댑터별 맞춤값에 남겨서 다음 연결부터 바로 써요
            val id = adapterId()
            e.onProfileChanged = { p -> runCatching { settings.saveProfile(id, p) } }
            var report: CalibrationReport? = null
            if (saved == null || forceCalibrate) {
                report = AdapterCalibrator(e).run(t.name) { step -> conn.update { c -> c.copy(steps = (c.steps.filter { it.index != step.index } + step).sortedBy { it.index }, busy = step.title + "…") } }
                settings.saveProfile(adapterId(), report.profile)
            } else {
                e.profile = saved
                e.initialize()
            }
            elm = e
            val auto = report?.vin?.takeIf { dev.semanti.scan.core.vehicle.VinReader.valid(it) }?.let { dev.semanti.scan.core.vehicle.VinReader.Result(it, "OBD Mode 09") }
                ?: runCatching { dev.semanti.scan.core.vehicle.VinReader.read(e) }.getOrNull()
            val manual = settings.manualVin.takeIf { dev.semanti.scan.core.vehicle.VinReader.valid(it) }
            val vin = auto?.vin ?: manual
            val vinSource = auto?.source ?: manual?.let { "직접 입력" }
            val vi = vin?.let { Vin.decode(it) }
            // 다른 차를 꽂았으면(VIN 이 지금 차량 기록과 다르면) 예전에 고른 브랜드는 버려요
            if (vin != null && currentVehicle.value?.vin?.let { it.isNotBlank() && it != vin } == true) { settings.brandOverride = ""; settings.currentVehicle = ""; currentVehicle.value = null }
            // 골라 둔 브랜드가 이 VIN 으로는 나올 수 없으면(기아로 골라 둔 채 현대 KMF 차를 꽂은 경우) 고른 걸 버리고 VIN 을 따라요
            val picked = settings.brandOverride.takeIf { it.isNotEmpty() }?.let { runCatching { Brand.valueOf(it) }.getOrNull() }
            if (vin != null && picked != null && Vin.contradicts(vin, picked)) {
                FieldLog.event("차대번호", "골라 둔 브랜드(${picked.label})가 VIN 과 안 맞아 VIN 제조사(${vi?.brand?.label})를 따라요")
                settings.brandOverride = ""
                if (currentVehicle.value?.vin.isNullOrBlank()) { settings.currentVehicle = ""; currentVehicle.value = null }
            }
            val brand = settings.brandOverride.takeIf { it.isNotEmpty() }?.let { runCatching { Brand.valueOf(it) }.getOrNull() } ?: vi?.brand ?: Brand.OTHER
            conn.update {
                it.copy(adapterLabel = t.name, connected = true, busy = null, protocol = e.protocol.label, grade = e.profile.grade,
                    clone = e.profile.cloneSuspected, voltage = runCatching { e.batteryVoltage() }.getOrNull(), vin = vin, vinSource = vinSource, brand = brand,
                    modelYear = vi?.modelYear, calibration = report ?: it.calibration)
            }
            // 차량 기록: VIN 으로 예전에 본 차면 차종·엔진을 불러오고, 처음 본 차면 새로 등록해요
            if (vin != null) {
                // 차대번호 없이 미리 골라 둔 차(차종 선택)가 있으면 그 기록에 VIN 을 붙여요
                val old = vehicles.value.firstOrNull { it.vin == vin } ?: currentVehicle.value?.takeIf { it.vin.isBlank() && !Vin.contradicts(vin, it.brand) }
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
                saveVehicles(dev.semanti.scan.core.vehicle.VehicleRecord.upsert(vehicles.value, rec))
                vehicles.value.firstOrNull { it.vin == vin }?.let { applyVehicle(it, keepConnection = true) }
            }
            conn.value.let { c -> FieldLog.event("연결됨", "${c.adapterLabel} · ${c.protocol} · 등급 ${c.grade} · 클론 의심 ${c.clone} · ${c.voltage}V · VIN ${c.vin ?: "없음"}(${c.vinSource ?: "-"}) · ${c.brand.label} ${c.modelYear ?: ""}") }
        } catch (ex: Exception) {
            FieldLog.event("오류", "연결 실패: ${ex.message ?: ex.javaClass.simpleName}")
            conn.update { it.copy(connected = false, busy = null, error = ex.message ?: ex.javaClass.simpleName) }
        }
    }

    /** 차대번호 직접 입력(자동으로 못 읽는 차) — 빈 값이면 지워요 */
    fun setManualVin(v: String) {
        val vin = v.trim().uppercase()
        settings.manualVin = vin
        if (dev.semanti.scan.core.vehicle.VinReader.valid(vin) && (conn.value.vinSource == null || conn.value.vinSource == "직접 입력")) {
            val vi = Vin.decode(vin)
            val brand = settings.brandOverride.takeIf { it.isNotEmpty() }?.let { runCatching { Brand.valueOf(it) }.getOrNull() } ?: vi.brand
            conn.update { it.copy(vin = vin, vinSource = "직접 입력", brand = brand, modelYear = vi.modelYear) }
        }
    }

    fun disconnect() { if (elm != null) FieldLog.event("연결 끊음"); elm?.close(); elm = null; conn.update { it.copy(connected = false) } }

    /** 현장 기록 보내기에 붙는 상황 정보(비밀번호·API 키·차량번호·메모는 넣지 않아요) */
    fun fieldInfo(): String = buildString {
        val c = conn.value
        append("앱 ${BuildConfig.VERSION_NAME} · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})\n")
        append("어댑터 종류: ${settings.adapterType.label} · 이름: ${c.adapterLabel.ifBlank { "-" }} · 연결: ${c.connected} · 바쁨: ${c.busy ?: "-"}\n")
        append("통신: ${c.protocol ?: "-"} · 등급: ${c.grade ?: "-"} · 클론 의심: ${c.clone} · 전압: ${c.voltage ?: "-"}V\n")
        elm?.let { e -> append("어댑터 버전: ${e.version} · 맞춤값: ${e.profile}\n") }
        append("VIN: ${c.vin ?: "없음"} (${c.vinSource ?: "-"}) · 브랜드: ${c.brand.label} · 연식: ${c.modelYear ?: "-"}\n")
        currentVehicle.value?.let { v -> append("고른 차: ${v.title} · ${v.fuel} ${v.engine}\n") }
        c.error?.let { append("마지막 오류: $it\n") }
        c.steps.forEach { st -> append("맞춤 ${st.index}. ${st.title}: ${st.detail}\n") }
        lastReport.value?.let { r -> append("마지막 전체 스캔: ${"%.1f".format(r.seconds)}초 · 고장 ${r.faultCount} · 정상 ${r.okCount} · 무응답 ${r.silentCount} · 표준 OBD 코드 ${r.obdDtcs.size}\n")
            r.systems.forEach { s -> append("  ${s.tx} ${s.name}: ${s.state.label}${s.dtcs.takeIf { it.isNotEmpty() }?.joinToString(prefix = " ", separator = ",") { it.full } ?: ""}${s.note?.let { " ($it)" } ?: ""}\n") } }
    }

    fun setBrand(b: Brand?) {
        settings.brandOverride = b?.name ?: ""
        val auto = conn.value.vin?.let { Vin.decode(it).brand } ?: Brand.OTHER
        conn.update { it.copy(brand = b ?: auto) }
    }

    fun refreshVoltage() { elm?.let { e -> runCatching { e.batteryVoltage() }.getOrNull()?.let { v -> conn.update { it.copy(voltage = v) } } } }

    /** OBDb 차종 신호 정의 내려받기(github raw) → 앱 안에 보관 */
    fun downloadSignalSet(repo: String) {
        val name = repo.trim()
        val text = Http.get(SignalSet.sourceUrl(name))
        val ss = SignalSet.parse(name, text)
        File(app.filesDir, "obdb.json").writeText(text)
        runCatching { File(app.filesDir, "obdb").apply { mkdirs() }.resolve("$name.json").writeText(text) }   // 차종별 보관(오프라인에서 차 바꿀 때)
        settings.obdbRepo = name
        signalSet.value = ss
    }

    /** 확장 센서 정의 상태(화면 표시용) */
    val signalStatus = MutableStateFlow("")
    /** 지금 쓰는 정의가 어디서 왔는지(형제 차종이면 exact=false) */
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
        if (alive == null) f.delete() else f.writeText(dev.semanti.scan.core.json.Json.stringify(alive.toList()))
        signalAlive.value = alive
        FieldLog.event("확장 센서", if (alive == null) "응답 확인 지움" else "응답 확인: ${alive.size}개 요청이 답함 ($repo)")
    }

    /** 고른 차에 맞는 확장 센서 정의를 자동으로 맞춰요: 정확한 정의 → 형제 차종 정의 순서로, 받아 둔 게 있으면 그걸 써요 */
    fun ensureSignalSet(r: dev.semanti.scan.core.vehicle.VehicleRecord?) {
        val cands = dev.semanti.scan.core.vehicle.ObdbMap.candidates(r)
        if (cands.isEmpty()) {
            signalRef.value = null
            signalStatus.value = if (r?.model.isNullOrBlank()) "" else "${r?.model}: 공개된 확장 센서 정의가 없어요. 확장 센서 화면의 '항목 찾기'로 이 차가 답하는 항목을 직접 찾을 수 있어요."
            return
        }
        fun label(ref: dev.semanti.scan.core.vehicle.ObdbMap.Ref) = if (ref.exact) "${ref.repo} · ${signalSet.value?.signalCount}개 항목"
            else "${r?.model}: 형제 차종 정의(${ref.repo})를 참고로 쓰고 있어요 — ${ref.why}. '응답 확인'을 눌러 이 차에서 되는 것만 남기세요."
        cands.firstOrNull { it.repo == settings.obdbRepo && signalSet.value != null }?.let { signalRef.value = it; loadAlive(it.repo, r); signalStatus.value = label(it); return }
        kotlin.concurrent.thread(name = "obdb") {
            var used: dev.semanti.scan.core.vehicle.ObdbMap.Ref? = null; var netFail = false
            for (ref in cands) {
                val cached = File(app.filesDir, "obdb/${ref.repo}.json")
                val text = runCatching {
                    if (cached.exists()) cached.readText() else { signalStatus.value = "${ref.repo} 확장 센서 정의 받는 중…"; Http.get(SignalSet.sourceUrl(ref.repo)) }
                }.getOrElse { netFail = true; null } ?: continue
                val ss = runCatching { SignalSet.parse(ref.repo, text) }.getOrNull() ?: continue
                if (ss.signalCount < 5) continue      // 저장소는 있는데 아직 비어 있는 차종 → 다음 후보
                runCatching { File(app.filesDir, "obdb").apply { mkdirs() }.resolve("${ref.repo}.json").writeText(text); File(app.filesDir, "obdb.json").writeText(text) }
                settings.obdbRepo = ref.repo; signalSet.value = ss; used = ref; break
            }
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
        if (f.exists() && settings.obdbRepo.isNotEmpty()) signalSet.value = runCatching { SignalSet.parse(settings.obdbRepo, f.readText()) }.getOrNull()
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
        actFile().writeText(dev.semanti.scan.core.json.Json.stringify(mapOf("tests" to list.map { it.toMap() }), pretty = true)); actuators.value = list
    }

    // ── 특수 기능 정의(사용자가 불러온 JSON) ─────────────────────────
    private fun spFile() = File(app.filesDir, "specials.json")
    private fun loadSpecials() { specials.value = runCatching { dev.semanti.scan.core.special.SpecialFunction.listFrom(dev.semanti.scan.core.json.Json.parse(spFile().readText())) }.getOrElse { emptyList() } }
    fun saveSpecials(list: List<dev.semanti.scan.core.special.SpecialFunction>) {
        spFile().writeText(dev.semanti.scan.core.json.Json.stringify(mapOf("functions" to list.map { it.toMap() }), pretty = true)); specials.value = list
    }

    // ── 수리 기록 ───────────────────────────────────────────────
    private fun caseFile() = File(app.filesDir, "cases.json")
    private fun loadCases() { cases.value = runCatching { dev.semanti.scan.core.json.Json.parse(caseFile().readText()).arr().map { dev.semanti.scan.core.community.RepairCase.fromMap(it.obj()) } }.getOrElse { emptyList() } }
    fun saveCase(c: dev.semanti.scan.core.community.RepairCase) {
        val list = (cases.value.filter { it.id != c.id } + c).sortedByDescending { it.createdAt }
        caseFile().writeText(dev.semanti.scan.core.json.Json.stringify(list.map { it.toMap() })); cases.value = list
        val attached = c.diagnoses.map { it.id }.toSet()
        if (diagnoses.value.any { it.id in attached }) { val rest = diagnoses.value.filter { it.id !in attached }; dxFile().writeText(dev.semanti.scan.core.json.Json.stringify(rest.map { it.toMap() })); diagnoses.value = rest }
    }
    fun deleteCase(id: String) { val list = cases.value.filter { it.id != id }; caseFile().writeText(dev.semanti.scan.core.json.Json.stringify(list.map { it.toMap() })); cases.value = list }

    /** AI 에게 알려 줄 지금 차 정보(연료·변속기·실제로 있는 제어기) — 없는 시스템을 묻지 않게 */
    fun vehicleContext(): String {
        val r = currentVehicle.value ?: return ""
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
        runCatching { vbFile().writeText(dev.semanti.scan.core.vehicle.VinBook.dump(list)) }; vinBook.value = list
    }
    /** 네트워크를 쓰니 화면 스레드에서 부르지 마세요 */
    fun resolveVin(vin: String): dev.semanti.scan.core.vehicle.VinGuess =
        dev.semanti.scan.core.vehicle.VinResolve.resolve(vin, vinBook.value) { v -> dev.semanti.scan.core.data.Nhtsa.decodeVin({ Http.get(it) }, v) }

    // ── 차량 기록 ───────────────────────────────────────────────
    private fun vFile() = File(app.filesDir, "vehicles.json")
    private fun loadVehicles() {
        vehicles.value = runCatching { dev.semanti.scan.core.json.Json.parse(vFile().readText()).arr().map { dev.semanti.scan.core.vehicle.VehicleRecord.fromMap(it.obj()) } }.getOrElse { emptyList() }
        currentVehicle.value = vehicles.value.firstOrNull { it.id == settings.currentVehicle }
        loadVinBook()
        DtcNotes.init(app.filesDir)
        dev.semanti.scan.core.obd.DtcText.brand = { conn.value.brand.takeIf { it != Brand.OTHER } ?: currentVehicle.value?.brand }
        // 센서 진단·기준값이 엔진 종류(가솔린·디젤·LPG·하이브리드·전기)를 따르게, 고른 차의 연료를 알려 줘요
        dev.semanti.scan.core.obd.EngineKind.recordFuel = { currentVehicle.value?.fuel?.ifBlank { null } ?: settings.fuel.ifBlank { null } }
        ensureSignalSet(currentVehicle.value)
    }
    fun saveVehicles(list: List<dev.semanti.scan.core.vehicle.VehicleRecord>) {
        vFile().writeText(dev.semanti.scan.core.json.Json.stringify(list.map { it.toMap() })); vehicles.value = list
        currentVehicle.value?.let { c -> currentVehicle.value = list.firstOrNull { it.id == c.id } }
    }
    /** 차량 기록을 지금 차로: 차종·연식·엔진을 설정에 채우고, 브랜드 색도 바꿔요 */
    fun applyVehicle(r: dev.semanti.scan.core.vehicle.VehicleRecord, keepConnection: Boolean = false) {
        settings.currentVehicle = r.id
        currentVehicle.value = r
        if (r.model.isNotBlank()) settings.vehicleModel = r.model
        r.displacementL?.let { settings.displacementL = it.toString() }
        r.cylinders?.let { settings.cylinders = it.toString() }
        settings.fuel = r.fuel
        if (r.brand != Brand.OTHER && !keepConnection) settings.brandOverride = r.brand.name
        if (r.vin.isNotBlank() && conn.value.vin == null && !keepConnection) settings.manualVin = r.vin
        conn.update { it.copy(brand = if (r.brand != Brand.OTHER) r.brand else it.brand, modelYear = r.year ?: it.modelYear) }
        ensureSignalSet(r)
    }
    fun deleteVehicle(id: String) { saveVehicles(vehicles.value.filter { it.id != id }); if (settings.currentVehicle == id) { settings.currentVehicle = ""; currentVehicle.value = null } }

    // ── 소리 기준 녹음 ─────────────────────────────────────────
    private fun spFile2() = File(app.filesDir, "sound_profiles.json")
    private fun loadProfiles() { soundProfiles.value = runCatching { dev.semanti.scan.core.json.Json.parse(spFile2().readText()).arr().map { dev.semanti.scan.core.nvh.SoundProfile.fromMap(it.obj()) } }.getOrElse { emptyList() } }
    fun saveProfiles(list: List<dev.semanti.scan.core.nvh.SoundProfile>) { spFile2().writeText(dev.semanti.scan.core.json.Json.stringify(list.map { it.toMap() })); soundProfiles.value = list }

    // ── 사용자 PID ─────────────────────────────────────────────
    private fun cpFile() = File(app.filesDir, "custom_pids.json")
    private fun loadCustomPids() { customPids.value = runCatching { dev.semanti.scan.core.obd.CustomPid.listFrom(dev.semanti.scan.core.json.Json.parse(cpFile().readText())) }.getOrElse { emptyList() } }
    fun saveCustomPids(list: List<dev.semanti.scan.core.obd.CustomPid>) {
        cpFile().writeText(dev.semanti.scan.core.json.Json.stringify(mapOf("pids" to list.map { it.toMap() }), pretty = true)); customPids.value = list
    }

    // ── AI 진단 리뷰 ────────────────────────────────────────────
    private fun dxFile() = File(app.filesDir, "diagnoses.json")
    private fun loadDiagnoses() { diagnoses.value = runCatching { dev.semanti.scan.core.json.Json.parse(dxFile().readText()).arr().map { dev.semanti.scan.core.community.AiDiagnosis.fromMap(it.obj()) } }.getOrElse { emptyList() } }
    @Synchronized fun saveDiagnosis(d: dev.semanti.scan.core.community.AiDiagnosis) {
        val list = (listOf(d) + diagnoses.value.filter { it.id != d.id }).take(200)
        dxFile().writeText(dev.semanti.scan.core.json.Json.stringify(list.map { it.toMap() })); diagnoses.value = list
    }
    @Synchronized fun removeDiagnosis(id: String) {
        val list = diagnoses.value.filter { it.id != id }
        dxFile().writeText(dev.semanti.scan.core.json.Json.stringify(list.map { it.toMap() })); diagnoses.value = list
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
