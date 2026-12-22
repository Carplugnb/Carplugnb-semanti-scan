package dev.semanti.scan.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.semanti.scan.AppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 위쪽 띠가 늘 짙은 색이라 상태 표시줄 글자는 밝게
        enableEdgeToEdge(statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        Ui.dark.value = AppGraph.settings.darkMode
        Ui.shopTerms.value = AppGraph.settings.termStyle == "shop"
        handle(intent)
        setContent {
            val conn by AppGraph.conn.collectAsStateWithLifecycle()
            val dark by Ui.dark.collectAsStateWithLifecycle()
            ScanTheme(conn.brand, dark) { Root(this) }
        }
        askPermissions()
    }

    override fun onUserInteraction() { super.onUserInteraction(); Ui.touchedAt = System.currentTimeMillis() }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    private fun handle(i: Intent?) {
        if (i?.getStringExtra("tab") == "ai") Ui.openAi()
        // 화면 캡처용(디버그 빌드만): 데모 차량에 붙어서 원하는 화면을 열어요. CI 에뮬레이터가 써요.
        val shot = i?.getStringExtra("shot") ?: return
        if (!dev.semanti.scan.BuildConfig.SHOTS) return   // 배포 APK 에선 다른 앱이 이걸로 설정을 바꾸지 못하게
        lifecycleScope.launch(Dispatchers.IO) {
            if (AppGraph.elm == null) { AppGraph.settings.adapterType = dev.semanti.scan.AdapterType.DEMO; AppGraph.connect(false) }
            val e = AppGraph.elm
            if (e != null && AppGraph.lastReport.value == null) runCatching {
                val r = dev.semanti.scan.core.obd.FullScan(e).run(AppGraph.conn.value.vin)
                AppGraph.lastReport.value = r; AppGraph.history.save(r.toMap())
            }
            withContext(Dispatchers.Main) {
                Ui.dark.value = when { shot.startsWith("dark:") -> "dark"; else -> "light" }
                val s = shot.removePrefix("dark:").substringBefore('#')
                val opt = shot.substringAfter('#', ""); Ui.shotOpt.value = opt
                Ui.selectVehicle.value = opt == "select"
                val sys = if (opt == "system") 0x7E0 to "엔진 ECM" else null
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

    /** 화면 촬영용: 진단을 미리 돌려 둬요 */
    private fun shotDiag(opt: String) {
        val d = dev.semanti.scan.DiagRunner
        when (opt) {
            "start" -> d.reset()
            "howto" -> { d.reset(); d.ask("촉매 코드 떴는데 촉매 갈면 돼?") }
            "symptom" -> d.start(symptom = "s_startshake", note = "아침 첫 시동 때 덜덜 떨려요")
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

    fun askMic() = ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 2)
}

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
            val working = dev.semanti.scan.ScanRunner.state.value.busy || dev.semanti.scan.DiagRunner.state.value.measuring != null || dev.semanti.scan.SensorHunt.state.value.job != null
            val rest = (if (Ui.place.value.tab == Tab.LIVE) 60 else 10) * 60_000L
            view.keepScreenOn = AppGraph.conn.value.connected && (working || System.currentTimeMillis() - Ui.touchedAt < rest)
            kotlinx.coroutines.delay(5000)
        }
    }
}

@Composable
fun Root(activity: MainActivity) {
    KeepAwake()
    val place by Ui.place.collectAsStateWithLifecycle()
    val picking by Ui.selectVehicle.collectAsStateWithLifecycle()
    GuideOverlay()      // AI 안내 녹음 창(어느 화면에서든)
    ApprovalOverlay()   // Claude 승인 창(어느 화면에서든)
    androidx.compose.runtime.LaunchedEffect(place) { dev.semanti.scan.FieldLog.event("화면", titleOf(place) + (place.system?.let { " · ${it.second}" } ?: "")) }
    val atRoot = place == Place()
    Ui.wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp > 760
    androidx.activity.compose.BackHandler(enabled = !atRoot && !picking) { Ui.back() }
    val (barBg, _) = barColors()
    // 스캐너처럼 위쪽 상태줄 → 차량 줄 → 본문(아래쪽 기능키는 화면마다) 순서로 쌓아요
    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        val side = WindowInsets.safeDrawing.only(androidx.compose.foundation.layout.WindowInsetsSides.Horizontal)
        ScanTopBar(titleOf(place), !atRoot, { Ui.back() }, { Ui.goHome() }, { Capture.shoot(activity, "screen") },
            Modifier.background(barBg).windowInsetsPadding(WindowInsets.safeDrawing.only(androidx.compose.foundation.layout.WindowInsetsSides.Top + androidx.compose.foundation.layout.WindowInsetsSides.Horizontal)))
        Box(Modifier.windowInsetsPadding(side)) { VehicleStrip(place.system?.second?.takeIf { place.tab != Tab.AI && place.tab != Tab.SETTINGS }) }
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(androidx.compose.foundation.layout.WindowInsetsSides.Bottom + androidx.compose.foundation.layout.WindowInsetsSides.Horizontal))) {
            // 화면마다 스크롤·고른 줄을 기억해 뒀다가 '뒤로' 오면 그대로 보여 줘요. 새로 연 화면은 처음부터
            val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            val shown = androidx.compose.runtime.remember { arrayOf(place.screen) }
            if (shown[0] != place.screen) { if (Ui.forward) holder.removeState(place.screen); shown[0] = place.screen }
            androidx.compose.animation.AnimatedContent(place, contentKey = { it.screen }, transitionSpec = { if (Ui.forward) Motion.push() else Motion.pop() }, label = "screen") { p ->
                holder.SaveableStateProvider(p.screen) {
                    when (p.tab) {
                        // 첫 화면 → 시스템 선택 → 기능 선택 → 고장코드 화면 순서로 깊어져요
                        Tab.HOME -> when (p.step) { Step.SCAN -> ScanScreen(activity, p.system); Step.SYSTEM -> SystemMenuScreen(p.system); Step.SYSTEMS -> SystemSelectScreen(); Step.MENU -> HomeScreen(activity) }
                        Tab.LIVE -> LiveScreen(activity)
                        Tab.TOOLS -> ToolsScreen(activity, p.tool)
                        Tab.AI -> DiagScreen(activity)
                        Tab.SETTINGS -> SettingsScreen(activity, p.tool)
                    }
                }
            }
        }
    }
    if (picking) VehicleSelectScreen(AppGraph.currentVehicle.value) { Ui.selectVehicle.value = false }
}
