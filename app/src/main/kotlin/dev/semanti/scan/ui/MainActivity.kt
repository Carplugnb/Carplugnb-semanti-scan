package dev.semanti.scan.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.semanti.scan.AppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()   // 상태 표시줄 글자색은 ScanTheme 이 앱 밝기에 맞춰요
        Ui.dark.value = AppGraph.settings.darkMode
        Ui.shopTerms.value = AppGraph.settings.termStyle == "shop"
        Ui.mode.value = Mode.entries.firstOrNull { it.id == AppGraph.settings.mode }
        // 화면 상태를 담아 두는 곳은 첫 화면을 그리기 전에 만들어 둬요. 그리는 도중에 다른 스레드가 처음 건드리면 앱이 꺼져요
        LiveState.paused
        FirstNotice.load(); handle(intent)
        setContent {
            val conn by AppGraph.conn.collectAsStateWithLifecycle()
            val dark by Ui.dark.collectAsStateWithLifecycle()
            ScanTheme(conn.brand, dark) { Root(this) }
        }
        window.decorView.postDelayed({ dev.semanti.scan.DiagRunner.warm() }, 1200)
        if (FirstNotice.seen.value && Ui.mode.value != null) askPermissions()   // 처음에는 안내를 읽고 쓰는 방식을 고른 다음에 물어봐요
    }

    /** 시스템의 기기 고르기 창(테슬라 찾기). 답은 창을 연 쪽으로 돌려줘요 */
    private var picked: ((Boolean, Intent?) -> Unit)? = null
    private val picker = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()) { r -> picked?.invoke(r.resultCode == RESULT_OK, r.data); picked = null }
    fun openPicker(s: android.content.IntentSender, onDone: (Boolean, Intent?) -> Unit) { picked = onDone; runCatching { picker.launch(androidx.activity.result.IntentSenderRequest.Builder(s).build()) }.onFailure { picked = null; onDone(false, null) } }

    override fun onUserInteraction() { super.onUserInteraction(); Ui.touchedAt = System.currentTimeMillis() }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    private fun handle(i: Intent?) {
        if (i?.getStringExtra("tab") == "ai") Ui.openAi()
        if (i?.getStringExtra("tab") == "trip") Ui.openTool("trip")
        // 화면 캡처용(디버그 빌드만): 데모 차량에 붙어서 원하는 화면을 열어요. CI 에뮬레이터가 써요.
        val shot = i?.getStringExtra("shot") ?: return
        if (!dev.semanti.scan.BuildConfig.SHOTS) return   // 배포 APK 에선 다른 앱이 이걸로 설정을 바꾸지 못하게
        if (shot.endsWith("#first")) FirstNotice.seen.value = false else FirstNotice.done()
        shotMode(shot)
        dev.semanti.scan.Driving.reset(); if (shot.endsWith("#drive")) repeat(2) { dev.semanti.scan.Driving.heard(60.0) }
        lifecycleScope.launch(Dispatchers.IO) {
            // "truck:화면" 은 데모 24V 상용차로
            if (shot.contains("truck:") && !dev.semanti.scan.core.vehicle.Catalog.isTruck(AppGraph.currentVehicle.value)) {
                AppGraph.settings.adapterType = dev.semanti.scan.AdapterType.DEMO; AppGraph.settings.truckQuiet = "1"; AppGraph.disconnect(); AppGraph.lastReport.value = null
                saveAndApplyVehicle(dev.semanti.scan.core.vehicle.VehicleRecord("shot24", plate = "81가3921", brand = dev.semanti.scan.core.vehicle.Brand.HYUNDAI, model = "엑시언트", generation = "엑시언트", year = 2022, fuel = "디젤", engineLabel = "디젤 12.7", displacementL = 12.7, cylinders = 6))
            }
            // "tesla:화면" 은 데모 테슬라로. #key 는 블루투스까지 붙은 모습, #need 는 열쇠 등록 전, #sx 는 2018년 모델 S
            if (shot.contains("tesla:")) shotTesla(shot.substringAfter('#', "")) else if (dev.semanti.scan.TeslaRunner.active) AppGraph.disconnect()
            // "#off" 는 키를 끈 차: 차가 답하지 않을 때의 화면
            val off = shot.endsWith("#off")
            if (off != AppGraph.demoKeyOff) { AppGraph.demoKeyOff = off; AppGraph.disconnect(); AppGraph.lastReport.value = null; dev.semanti.scan.DiagRunner.reset() }
            if (AppGraph.elm == null && !shot.contains("tesla:")) { AppGraph.settings.adapterType = dev.semanti.scan.AdapterType.DEMO; AppGraph.connect(false) }
            val e = AppGraph.elm
            if (e != null && AppGraph.lastReport.value == null && !off && !e.listenOnly) runCatching {
                val r = dev.semanti.scan.core.obd.FullScan(e).run(AppGraph.conn.value.vin)
                AppGraph.lastReport.value = r; AppGraph.history.save(r.toMap())
            }
            withContext(Dispatchers.Main) {
                Ui.dark.value = when { shot.startsWith("dark:") -> "dark"; else -> "light" }
                val s = shot.removePrefix("dark:").removePrefix("easy:").removePrefix("truck:").removePrefix("tesla:").substringBefore('#')
                val opt = shot.substringAfter('#', ""); Ui.shotOpt.value = opt
                shotGuide?.close(); shotGuide = null; if (opt != "measure") dev.semanti.scan.Guiding.halt(); dev.semanti.scan.GuidedCapture.phase.value = null; if (opt.startsWith("coach-")) shotCoach(s, opt.substringAfter('-'))
                Ui.selectVehicle.value = opt == "select"; AppGraph.truckNotice.value = if (opt == "notice") AppGraph.currentVehicle.value else null
                val sys = if (opt == "system") AppGraph.systems(AppGraph.conn.value.brand).first() else null
                Ui.jump(when {
                    s == "scan" -> Place(step = Step.SCAN, system = sys)
                    s == "live" -> Place(tab = Tab.LIVE)
                    s == "tools" -> Place(tab = Tab.TOOLS)
                    s.startsWith("tool:") -> Place(tab = Tab.TOOLS, tool = s.removePrefix("tool:"))
                    s == "ai" -> { shotDiag(opt); Place(tab = Tab.AI) }
                    s.startsWith("settings") -> Place(tab = Tab.SETTINGS, tool = opt.ifBlank { null })
                    opt == "systems" || opt == "pick" -> Place(step = Step.SYSTEMS)
                    opt == "system" -> Place(step = Step.SYSTEM, system = sys)
                    else -> Place()
                })
            }
        }
    }

    /** 화면 촬영: "easy:화면" 은 일반인용으로, "#mode" 는 쓰는 방식을 묻는 창으로. 나머지는 전문가용 */
    private fun shotMode(shot: String) { val m = if (shot.endsWith("#mode")) null else if ("easy:" in shot) Mode.EASY else Mode.PRO; AppGraph.settings.mode = m?.id ?: ""; Ui.mode.value = m }

    private fun shotTesla(opt: String) {
        val t = dev.semanti.scan.TeslaRunner; val id = if (opt == "sx") "shotS" else "shotT"
        fun wait(sec: Int, ok: () -> Boolean) { val end = System.currentTimeMillis() + sec * 1000L; while (!ok() && System.currentTimeMillis() < end) Thread.sleep(50) }
        AppGraph.settings.adapterType = dev.semanti.scan.AdapterType.DEMO
        if (AppGraph.currentVehicle.value?.id != id) { AppGraph.disconnect(); AppGraph.lastReport.value = null; dev.semanti.scan.DiagRunner.reset()
            val tesla = dev.semanti.scan.core.vehicle.Brand.TESLA
            saveAndApplyVehicle(if (opt == "sx") dev.semanti.scan.core.vehicle.VehicleRecord(id, plate = "12가3456", brand = tesla, model = "모델 S", year = 2016, fuel = "전기") else dev.semanti.scan.core.vehicle.VehicleRecord(id, plate = "123가4568", brand = tesla, model = "모델 Y", year = 2021, fuel = "전기")) }
        t.dropKey()
        if (opt == "bare" || opt == "need" || opt == "pair") { if (AppGraph.elm != null) AppGraph.disconnect(); t.reset(); t.demoFresh(); if (opt != "bare") { t.connectKey(); wait(5) { t.state.value.key == dev.semanti.scan.TeslaRunner.Key.NEED }; if (opt == "pair") t.pair() }; return }
        if (AppGraph.elm == null) AppGraph.connect(false)
        wait(60) { t.state.value.busy == null && t.state.value.snap.cells.isNotEmpty() }
        if (AppGraph.lastReport.value == null) runCatching { dev.semanti.scan.ScanRunner.run(dev.semanti.scan.ScanRunner.Request()) { _, _ -> } }
        if (opt == "key") { t.connectKey(); wait(5) { t.state.value.key == dev.semanti.scan.TeslaRunner.Key.NEED }; t.pair(); wait(12) { t.state.value.keyAt > 0 } }
    }

    /** 화면 촬영용: 재는 동안의 안내 한 장면. 그 화면에 안내 자리가 없으면 위에 떠요 */
    private fun shotCoach(screen: String, what: String) {
        val C = dev.semanti.scan.core.diag.Coach; val crank = dev.semanti.scan.core.diag.CrankCoach.PLAN; val rev = listOf("시동 걸기", "2,200~2,900rpm 맞추기", "8초 유지하기", "발 떼기"); val d = dev.semanti.scan.DiagRunner
        fun g(plan: List<String>, at: Int, say: String, more: String = "", act: Boolean = false, progress: Double? = null, left: Int? = null, rpm: Int? = null, band: IntRange? = null, value: String = "", skip: String? = null) = dev.semanti.scan.core.diag.Guide(plan, at, say, more, act, "", progress, left, rpm, band, value, false, skip)
        val guide = when (what) {
            "off" -> g(crank, 0, "시동을 꺼 주세요", "꺼지면 저절로 다음으로 넘어가요. 키는 켜 둬도, 빼도 괜찮아요", act = true, value = "14.1 V")
            "start" -> g(crank, 2, "지금 시동을 거세요", "걸 때까지 기다려요. ${C.START}", act = true, value = "12.5 V")
            "charge" -> g(crank, 3, "걸렸어요. 그대로 두세요", "충전 전압을 재고 있어요", progress = 0.55, left = 4, value = "14.1 V")
            "rev" -> g(rev, 1, "가속 페달을 밟아 2,500rpm 에 맞추세요", C.PARK, act = true, rpm = 1310, band = 2200..2900, value = "단기 연료 보정 +4.7%")
            "hold" -> g(rev, 2, "좋아요. 그대로 유지하세요", "이만큼만 밟고 있으면 돼요", progress = 0.4, left = 5, rpm = 2480, band = 2200..2900, value = "단기 연료 보정 +1.6%")
            else -> g(listOf("시동 걸기", "그대로 두고 센서 읽기"), 0, "시동을 걸어 주세요", "센서 값은 시동이 걸려 있어야 판정할 수 있어요. ${C.START}", act = true, rpm = 0, skip = "시동 없이 보기")
        }
        val seat = when { screen == "tool:battery" -> "battery"; screen == "tool:nvh:0" -> "guided"; screen == "ai" -> "diag"; else -> "float" }
        if (seat == "guided") dev.semanti.scan.GuidedCapture.phase.value = dev.semanti.scan.GuidedCapture.Phase.Recording(dev.semanti.scan.core.nvh.GuidePresets.build("start"))
        shotGuide = runCatching { dev.semanti.scan.Guiding.open(if (seat == "float") "센서 진단" else "재기", seat, {}, {}) }.getOrNull()?.also { it.show(guide) }
        if (seat == "diag") lifecycleScope.launch(Dispatchers.IO) { while (d.state.value.phase != dev.semanti.scan.DiagRunner.Phase.RESULT) Thread.sleep(100); Thread.sleep(1_200); val t = dev.semanti.scan.core.diag.Kb.default.test("trim_2500")!!; d.state.value.view?.let { v -> d.state.value = d.state.value.copy(measuring = dev.semanti.scan.DiagRunner.Measuring(v.problem.id, t, t.title)) } }
    }

    @Volatile private var seeding = false
    /** 화면 촬영용: 진단을 미리 돌려 둬요 */
    private fun shotDiag(opt: String) {
        val d = dev.semanti.scan.DiagRunner
        when (opt) {
            "start" -> d.reset()
            // 차와 연결하지 못한 채 본 결과("offline"), 다시 점검하다 연결이 안 된 때("failed")
            "offline", "failed" -> lifecycleScope.launch(Dispatchers.IO) { d.reset(); d.start(); while (d.state.value.phase != dev.semanti.scan.DiagRunner.Phase.RESULT) Thread.sleep(200)
                d.state.value = d.state.value.let { if (opt == "offline") it.copy(offline = "차와 연결하지 못해서 3분 전에 읽은 고장코드로 봤어요. 지금은 다를 수 있어요") else it.copy(error = "와이파이 진단기(192.168.0.10:35000)에 연결하지 못했어요. 이 기기가 진단기의 와이파이에 붙어 있는지, 주소와 포트가 맞는지 확인해 주세요") } }
            "howto" -> { d.reset(); d.ask("촉매 코드 떴는데 촉매 갈면 돼?") }
            "symptom" -> d.start(symptom = "s_startshake", note = "아침 첫 시동 때 덜덜 떨려요")
            "odd" -> lifecycleScope.launch(Dispatchers.IO) { runCatching { AppGraph.link().command("04") }; AppGraph.lastReport.value = AppGraph.lastReport.value?.let { r -> r.copy(systems = r.systems.map { it.copy(dtcs = emptyList()) }, obdDtcs = emptyList()) }; d.reset(); d.start() }
            // 고장은 없는데 평소와 달라진 차("usual"), 멀쩡해서 평소 값으로 남긴 차("kept")
            "usual", "kept" -> if (!seeding) lifecycleScope.launch(Dispatchers.IO) { seeding = true; d.reset(); d.start(); while (d.state.value.phase != dev.semanti.scan.DiagRunner.Phase.RESULT) Thread.sleep(200)
                fun st(v: Double) = dev.semanti.scan.core.diag.Stat(20, v, v, v, 0.0)
                val u = dev.semanti.scan.core.diag.Usual; val now = System.currentTimeMillis()
                fun car(map: Double, thr: Double) = d.state.value.session!!.facts.let { f -> f.copy(codes = emptyList(), usual = emptyList(), findings = emptyList(), misfire = emptyMap(), freezeDtc = null, freeze = emptyMap(), idle = f.idle + mapOf("map" to st(map), "throttle" to st(thr), "stft1" to st(0.5), "ltft1" to st(1.5))) }
                val was = (1..3).mapNotNull { i -> u.shot(car(31.0 + i % 2, 14.0), "A", "K5", now - i * 9 * 86_400_000L) }; val f = if (opt == "usual") car(43.0, 21.0) else car(32.0, 14.0)
                d.state.value = d.state.value.copy(session = dev.semanti.scan.core.diag.DiagSession(f.copy(usual = u.compare(f, was, "A", "K5", now))), problem = null); seeding = false }
            // 앱이 재는 시험을 막 시작한 모습(아무도 페달을 밟지 않은 채)
            "measure" -> if (!seeding) lifecycleScope.launch(Dispatchers.IO) { seeding = true; dev.semanti.scan.Guiding.demoHands = false; d.reset(); d.start(); while (d.state.value.phase != dev.semanti.scan.DiagRunner.Phase.RESULT) Thread.sleep(100); Thread.sleep(1_500); val t = dev.semanti.scan.core.diag.Kb.default.test("trim_2500")!!; d.measure(t, t.title); Thread.sleep(20_000); seeding = false }
            "stall" -> d.start(symptom = "s_stall", note = "달리다가 가끔 꺼져요")
            "noise" -> d.start(symptom = "s_enginenoise")
            "heard" -> d.start(symptom = "s_enginenoise", note = "소리 분석: 크랭크 두 바퀴에 한 번 딱딱거려요. 1초에 6.5번으로 캠축과 같은 박자예요")
            "answered" -> lifecycleScope.launch(Dispatchers.IO) { if (d.state.value.view == null) { d.start(); while (d.state.value.phase != dev.semanti.scan.DiagRunner.Phase.RESULT) Thread.sleep(200) }
                d.state.value.view?.tests?.firstOrNull { it.test.id == "coil_swap" }?.let { d.answer(it.test, "o0") } }
            else -> { d.reset(); d.start() }
        }
    }

    fun askPermissions() {
        val need = buildList {
            if (Build.VERSION.SDK_INT >= 31) { add(Manifest.permission.BLUETOOTH_CONNECT); add(Manifest.permission.BLUETOOTH_SCAN) }
            else add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        ActivityCompat.requestPermissions(this, need.toTypedArray(), 1)
    }

    private var afterMic: (() -> Unit)? = null
    /** 마이크를 쓰는 일: 허락을 받으면 이어서 바로 시작해요. 한 번 더 누르게 하지 않아요 */
    fun withMic(then: () -> Unit) {
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) { then(); return }
        afterMic = then; ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 2)
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults); if (requestCode != 2 || grantResults.isEmpty()) return
        val then = afterMic; afterMic = null
        if (grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) then?.invoke()
        else Ui.snack(if (ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)) "마이크를 허용해야 소리를 들을 수 있어요" else "마이크 권한이 꺼져 있어요. 기기 설정의 앱 권한에서 켜 주세요")
    }
}

private var shotGuide: dev.semanti.scan.Guiding.Session? = null

/** 앱 바에 쓰는 제목. 설정 안쪽은 넓은 화면에선 탭이, 폰에선 이름만으로 어디인지 알 수 있어서 짧게 써요 */
private fun barTitle(p: Place): String = if (Ui.easy && p.tab != Tab.SETTINGS) easyTitle(p) else if (p.tab == Tab.SETTINGS && Ui.wide) "환경설정" else titleOf(p).removePrefix("환경설정 · ")

/** 지금 화면 제목 */
private fun titleOf(p: Place): String = when (p.tab) {
    Tab.HOME -> when (p.step) { Step.SCAN -> if (p.system != null) "고장코드 진단" else "고장코드 검색"; Step.SYSTEM -> "진단 기능 선택"; Step.SYSTEMS -> "시스템 선택"; Step.MENU -> "Semanti Scan" }
    Tab.LIVE -> if (p.multi) "센서데이터 진단 · 멀티" else "센서데이터 진단"
    Tab.TOOLS -> p.tool?.let { toolTitle(it) } ?: "전체 도구"
    Tab.AI -> "AI 진단"
    Tab.SETTINGS -> settingsTitle(p.tool)
}

/** 차에 연결해 쓰는 동안은 화면이 꺼지지 않아요. 손대지 않고 오래 두면(10분, 센서데이터는 1시간) 기기 설정대로 꺼져요 */
@Composable
private fun KeepAwake() {
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.LaunchedEffect(view) {
        while (true) {
            val working = dev.semanti.scan.Guiding.busy || dev.semanti.scan.ScanRunner.state.value.busy || dev.semanti.scan.DiagRunner.state.value.measuring != null || dev.semanti.scan.SensorHunt.state.value.job != null || dev.semanti.scan.TripRunner.state.value.running
            val rest = (if (Ui.place.value.tab == Tab.LIVE) 60 else 10) * 60_000L
            view.keepScreenOn = (AppGraph.conn.value.connected || dev.semanti.scan.TeslaRunner.state.value.on) && (working || System.currentTimeMillis() - Ui.touchedAt < rest)
            kotlinx.coroutines.delay(5000)
        }
    }
}

@Composable
fun Root(activity: MainActivity) {
    KeepAwake()
    val place by Ui.place.collectAsStateWithLifecycle(); val car by AppGraph.currentVehicle.collectAsStateWithLifecycle()
    val picking by Ui.selectVehicle.collectAsStateWithLifecycle(); val mode by Ui.mode.collectAsStateWithLifecycle(); val easy = mode == Mode.EASY
    GuideOverlay()      // AI 안내 녹음 창(어느 화면에서든)
    TruckNotice()       // 24V 상용차를 골랐을 때 진단기 전압 안내
    ApprovalOverlay()   // Claude 승인 창(어느 화면에서든)
    FirstNoticeDialog(activity)   // 처음 켰을 때 한 번
    val noticed by FirstNotice.seen.collectAsStateWithLifecycle(); if (noticed) ModeDialog { activity.askPermissions() }   // 일반인용인지 전문가용인지
    androidx.compose.runtime.LaunchedEffect(place) { dev.semanti.scan.FieldLog.event("화면", (if (Ui.easy) "일반인용 · ${easyTitle(place)}" else titleOf(place)) + (place.system?.let { " · ${it.second}" } ?: "")) }
    // 다른 차로 바뀌면 화면이 들고 있던 앞 차의 결과를 버리고, 제조사까지 다르면 앞 차의 시스템에서도 나와요
    val swap by AppGraph.swaps.collectAsStateWithLifecycle(); val brand = car?.brand?.takeIf { it != dev.semanti.scan.core.vehicle.Brand.OTHER }; val lastBrand = remember { arrayOf(brand) }
    androidx.compose.runtime.LaunchedEffect(brand) { if (brand != null) { if (lastBrand[0] != null && lastBrand[0] != brand) Ui.leaveSystem(); lastBrand[0] = brand } }
    val atRoot = place == Place()
    Ui.wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp > 760
    androidx.activity.compose.BackHandler(enabled = !atRoot && !picking) { Ui.back() }
    // 스캐너처럼 앱 바 → 차량 줄 → 본문 → 기능키 순서로 쌓아요. 앱 바와 기능키는 제자리에 있고 본문만 바뀌어요
    val slot = remember { KeySlot().also { Ui.slots["main"] = it } }; val typing = typingTight(); val rail = shortWindow && !narrowWindow
    val safe = WindowInsets.safeDrawing; val shift = with(LocalDensity.current) { 30.dp.roundToPx() }
    val body: @Composable (Modifier) -> Unit = { m -> Surface(color = MaterialTheme.colorScheme.surface, modifier = m) { Box(Modifier.windowInsetsPadding(safe.only(if (rail) WindowInsetsSides.Start + WindowInsetsSides.Bottom else WindowInsetsSides.Horizontal))) {
        // 화면마다 스크롤·고른 줄을 기억해 뒀다가 '뒤로' 오면 그대로 보여 줘요. 새로 연 화면은 처음부터
        val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        val shown = remember { arrayOf(place.screen) }
        if (shown[0] != place.screen) { if (Ui.forward) holder.removeState(place.screen); shown[0] = place.screen }
        AnimatedContent(place, contentKey = { it.screen }, transitionSpec = { Motion.screen(Ui.forward, shift) }, label = "screen") { p ->
            CompositionLocalProvider(LocalKeySlot provides slot, LocalScreen provides ScreenRef(p.screen, p.screen == place.screen)) { holder.SaveableStateProvider(p.screen) { androidx.compose.runtime.key(swap) {
                if (easy && p.proOnly) ProGate() else when (p.tab) {
                    // 첫 화면 → 시스템 선택 → 기능 선택 → 고장코드 화면 순서로 깊어져요
                    Tab.HOME -> if (p.step == Step.MENU) Swap(mode ?: Mode.PRO, mode == Mode.EASY, Modifier.fillMaxSize(), Motion.fade()) { m -> if (m == Mode.EASY) EasyHome(activity) else HomeScreen(activity) } else when (p.step) { Step.SCAN -> ScanScreen(activity, p.system); Step.SYSTEM -> SystemMenuScreen(p.system); else -> SystemSelectScreen() }
                    Tab.LIVE -> if (dev.semanti.scan.core.tesla.TeslaCars.isTesla(car)) TeslaScreen(activity, 2) else if (easy) EasyLive() else LiveScreen(activity)   // 센서 화면을 켜 둔 채 테슬라를 고른 경우
                    Tab.TOOLS -> if (easy && p.tool?.startsWith("history") == true) EasyHistory() else ToolsScreen(activity, p.tool)
                    Tab.AI -> if (easy) EasyCheck(activity) else DiagScreen(activity)
                    Tab.SETTINGS -> SettingsScreen(activity, p.tool)
                }
            } } }
        }
        CoachFloat(Modifier.align(Alignment.TopCenter))
        Snacks(Modifier.align(Alignment.BottomCenter))
    } } }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxSize()) { Column(Modifier.fillMaxSize()) {
        ScanTopBar(barTitle(place), place.system?.second?.takeIf { place.tab != Tab.AI && place.tab != Tab.SETTINGS }, !atRoot, typing, { Ui.up() }, { Ui.goHome() }, { Capture.shoot(activity, "screen") })
        // 본문은 늘 같은 자리에 둬요. 기기를 돌려 기능키가 옆으로 가도 쓰던 글과 고른 줄이 그대로 남아요
        Row(Modifier.weight(1f)) { body(Modifier.weight(1f).fillMaxHeight()); if (rail) Box(Modifier.windowInsetsPadding(safe.only(WindowInsetsSides.End + WindowInsetsSides.Bottom))) { KeyRailHost(slot) } }
        if (!rail) Box(Modifier.windowInsetsPadding(safe.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))) { KeyBarHost(slot, typing) }
    } }
    if (picking) VehicleSelectScreen(AppGraph.currentVehicle.value) { Ui.selectVehicle.value = false }
    DriveCover()        // 달리는 동안에는 모든 화면을 가려요
}

/** 키보드가 올라와서 세로가 모자란지. 그동안은 차량 줄과 기능키를 접어서 적는 칸과 내용이 보이게 해요 */
@Composable
private fun typingTight(): Boolean {
    val ime = WindowInsets.ime; val d = LocalDensity.current; val h = LocalConfiguration.current.screenHeightDp
    return remember(d, h) { derivedStateOf { ime.getBottom(d).let { it > 0 && h - it / d.density < 600 } } }.value
}

/** 잠깐 알려 주고 스스로 사라지는 알림(저장했어요 등). 내용을 밀어내지 않아요 */
@Composable
private fun Snacks(modifier: Modifier) {
    val host = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { Ui.snacks.collect { host.currentSnackbarData?.dismiss(); launch { host.showSnackbar(it, duration = if (it.length > 24) SnackbarDuration.Long else SnackbarDuration.Short) } } }
    SnackbarHost(host, modifier)
}
