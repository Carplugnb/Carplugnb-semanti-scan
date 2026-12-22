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

enum class Tab(val label: String, val icon: ImageVector) {
    HOME("진단", Icons.Outlined.Search), LIVE("센서데이터", Icons.AutoMirrored.Outlined.ShowChart),
    TOOLS("도구", Icons.Outlined.Build), AI("AI", Icons.Outlined.SmartToy), SETTINGS("환경설정", Icons.Outlined.Settings)
}

/** 화면 상태(탭·하위 화면·다크 모드). 작은 앱이라 내비게이션 라이브러리 없이 둬요. */
object Ui {
    val tab = MutableStateFlow(Tab.HOME)
    val shotOpt = MutableStateFlow("")                // 화면 촬영(CI)용 보기 옵션: codes · bar · graph · select
    val scanOpen = MutableStateFlow<Boolean?>(null)   // null: 홈, false: 결과 보기, true: 새로 스캔(빠르게 여부는 quick)
    val quick = MutableStateFlow(false)
    val deep = MutableStateFlow(false)               // 정밀 스캔(모든 주소 훑기)
    val only = MutableStateFlow<Set<Int>?>(null)     // 고른 시스템만 스캔(요청 주소). null 이면 전체
    /** 시스템 선택에서 고른 제어기(요청 주소, 이름). 스캐너처럼 이 시스템의 기능 메뉴로 들어가 있는 상태 */
    val system = MutableStateFlow<Pair<Int, String>?>(null)
    val dark = MutableStateFlow("system")
    val tool = MutableStateFlow<String?>(null)        // 도구 탭 안에서 연 화면
    val shopTerms = MutableStateFlow(false)           // 현장용어 부가설명 붙이기
    val aiDraft = MutableStateFlow<String?>(null)
    val systems = MutableStateFlow(false)            // 시스템 선택 화면이 열려 있는지
    val selectVehicle = MutableStateFlow(false)      // 차종 선택 화면
    val toolFromList = MutableStateFlow(false)       // 전체 도구에서 골라 들어왔는지(뒤로 가면 목록으로)

    fun goHome() { scanOpen.value = null; system.value = null; systems.value = false; tool.value = null; toolFromList.value = false; tab.value = Tab.HOME }
    /** 스캐너의 '뒤로': 지금 화면에서 한 단계 위로 */
    fun back() {
        when {
            tab.value == Tab.TOOLS && tool.value != null && toolFromList.value -> { tool.value = null; toolFromList.value = false }
            tab.value != Tab.HOME -> { tool.value = null; toolFromList.value = false; tab.value = Tab.HOME }
            scanOpen.value != null -> scanOpen.value = null
            system.value != null -> system.value = null
            else -> systems.value = false
        }
    }
    val liveMulti = MutableStateFlow(false)          // 센서데이터를 멀티 데이터(여러 제어기)로 열기     // 다른 화면에서 앱 안 AI 에게 바로 보낼 질문
}

/** 정비사 화면 글: 켜져 있으면 표준어 옆에 현장용어를 괄호로 붙여요(고객 리포트에는 안 붙여요) */
fun term(text: String, shop: Boolean = Ui.shopTerms.value) = if (shop) dev.semanti.scan.core.obd.Jargon.annotate(text) else text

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

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    private fun handle(i: Intent?) {
        if (i?.getStringExtra("tab") == "ai") Ui.tab.value = Tab.AI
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
                Ui.shotOpt.value = shot.substringAfter('#', "")
                Ui.tool.value = null; Ui.scanOpen.value = null; Ui.toolFromList.value = false
                Ui.selectVehicle.value = Ui.shotOpt.value == "select"; Ui.systems.value = Ui.shotOpt.value in setOf("systems", "pick")
                Ui.system.value = if (Ui.shotOpt.value == "system") 0x7E0 to "엔진 ECM" else null
                when {
                    s == "home" -> Ui.tab.value = Tab.HOME
                    s == "scan" -> { Ui.tab.value = Tab.HOME; Ui.scanOpen.value = false }
                    s == "live" -> Ui.tab.value = Tab.LIVE
                    s == "tools" -> Ui.tab.value = Tab.TOOLS
                    s.startsWith("tool:") -> { Ui.tab.value = Tab.TOOLS; Ui.tool.value = s.removePrefix("tool:") }
                    s == "ai" -> Ui.tab.value = Tab.AI
                    s == "settings" -> Ui.tab.value = Tab.SETTINGS
                }
            }
        }
    }

    private fun askPermissions() {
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
private fun titleOf(tab: Tab, scan: Boolean?, sys: Pair<Int, String>?, systems: Boolean, tool: String?, multi: Boolean): String = when (tab) {
    Tab.HOME -> when { scan != null -> if (sys != null) "고장코드 진단" else "고장코드 검색"; sys != null -> "진단 기능 선택"; systems -> "시스템 선택"; else -> "Semanti Scan" }
    Tab.LIVE -> if (multi) "센서데이터 진단 · 멀티" else "센서데이터 진단"
    Tab.TOOLS -> tool?.let { toolTitle(it) } ?: "전체 도구"
    Tab.AI -> "AI 정비사"
    Tab.SETTINGS -> "환경설정"
}

@Composable
fun Root(activity: MainActivity) {
    val tab by Ui.tab.collectAsStateWithLifecycle()
    val scan by Ui.scanOpen.collectAsStateWithLifecycle()
    val toolNow by Ui.tool.collectAsStateWithLifecycle()
    val sys by Ui.system.collectAsStateWithLifecycle()
    val systems by Ui.systems.collectAsStateWithLifecycle()
    val multi by Ui.liveMulti.collectAsStateWithLifecycle()
    val picking by Ui.selectVehicle.collectAsStateWithLifecycle()
    GuideOverlay()   // AI 안내 녹음 창(어느 화면에서든)
    androidx.compose.runtime.LaunchedEffect(tab, toolNow, scan, sys) { dev.semanti.scan.FieldLog.event("화면", tab.label + (toolNow?.let { " › $it" } ?: "") +
        (if (tab == Tab.HOME && sys != null) " › ${sys?.second}" else "") + if (scan != null && tab == Tab.HOME) " › 고장코드 검색" else "") }
    val atRoot = tab == Tab.HOME && scan == null && sys == null && !systems
    androidx.activity.compose.BackHandler(enabled = !atRoot) { Ui.back() }
    val (barBg, _) = barColors()
    // 스캐너처럼 위쪽 상태줄 → 차량 줄 → 본문(아래쪽 기능키는 화면마다) 순서로 쌓아요
    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        val side = WindowInsets.safeDrawing.only(androidx.compose.foundation.layout.WindowInsetsSides.Horizontal)
        ScanTopBar(titleOf(tab, scan, sys, systems, toolNow, multi), !atRoot, { Ui.back() }, { Ui.goHome() }, { Capture.shoot(activity, "screen") },
            Modifier.background(barBg).windowInsetsPadding(WindowInsets.safeDrawing.only(androidx.compose.foundation.layout.WindowInsetsSides.Top + androidx.compose.foundation.layout.WindowInsetsSides.Horizontal)))
        Box(Modifier.windowInsetsPadding(side)) { VehicleStrip(sys?.second?.takeIf { tab != Tab.AI && tab != Tab.SETTINGS }) }
        Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(androidx.compose.foundation.layout.WindowInsetsSides.Bottom + androidx.compose.foundation.layout.WindowInsetsSides.Horizontal))) {
            androidx.compose.animation.AnimatedContent(tab, transitionSpec = { Motion.tab() }, label = "tab") { t ->
                when (t) {
                    // 첫 화면 → 시스템 선택 → 기능 선택 → 고장코드 화면 순서로 깊어져요
                    Tab.HOME -> PushContent(if (scan != null) 3 else if (sys != null) 2 else if (systems) 1 else 0, { it }) { depth ->
                        when (depth) { 3 -> ScanScreen(activity); 2 -> SystemMenuScreen(activity); 1 -> SystemSelectScreen(); else -> HomeScreen(activity) }
                    }
                    Tab.LIVE -> LiveScreen(activity)
                    Tab.TOOLS -> ToolsScreen(activity)
                    Tab.AI -> AiScreen(activity)
                    Tab.SETTINGS -> SettingsScreen(activity)
                }
            }
        }
    }
    if (picking) VehicleSelectScreen(AppGraph.currentVehicle.value) { Ui.selectVehicle.value = false }
}
