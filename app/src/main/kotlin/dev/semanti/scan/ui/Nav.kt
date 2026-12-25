package dev.semanti.scan.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.vector.ImageVector
import dev.semanti.scan.AppGraph
import dev.semanti.scan.ScanRunner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class Tab(val label: String, val icon: ImageVector) {
    HOME("진단", Icons.Outlined.Search), LIVE("센서데이터", Icons.AutoMirrored.Outlined.ShowChart),
    TOOLS("도구", Icons.Outlined.Build), AI("AI 진단", Icons.Outlined.SmartToy), SETTINGS("환경설정", Icons.Outlined.Settings)
}

/** 진단 탭 안의 단계: 첫 화면 → 시스템 선택 → 진단 기능 선택 → 고장코드 */
enum class Step { MENU, SYSTEMS, SYSTEM, SCAN }

/** 누가 쓰는 화면인지. 일반인용은 쉬운 말과 차 주인이 할 수 있는 일만, 전문가용은 스캐너 화면 그대로. 같은 차와 같은 기록을 써서 바꿔도 다시 읽지 않아요 */
enum class Mode(val id: String, val title: String, val text: String, val icon: ImageVector) {
    EASY("easy", "일반인용", "지금 타도 되는지, 무엇이 문제인지, 정비소에서 뭐라고 말할지 쉬운 말로 알려 드려요", Icons.Outlined.DirectionsCar),
    PRO("pro", "전문가용", "고장코드와 센서 값, 원인 순위, 확인 시험까지 스캐너 화면 그대로 써요", Icons.Outlined.Build)
}
/** 일반인용에서도 여는 도구. 나머지는 정비 지식이 있어야 읽을 수 있거나 차에 명령을 보내는 화면이에요 */
private val EASY_TOOLS = setOf("battery", "trip", "recall", "obd", "history", "vehicles", "tesla", "truck")

/** 화면 위치 하나. 지나온 위치를 쌓아 두면 '뒤로'가 늘 바로 앞 화면으로 가요 */
data class Place(
    val tab: Tab = Tab.HOME, val step: Step = Step.MENU,
    /** 스캐너처럼 들어가 있는 시스템(요청 주소, 이름). 강제구동·부가기능·센서데이터로 넘어가도 이어져요 */
    val system: Pair<Int, String>? = null,
    /** 도구 탭에서 연 화면(null 이면 전체 도구), 환경설정에서 연 칸 */
    val tool: String? = null, val multi: Boolean = false,
) {
    /** 전문가용에서만 여는 화면인지 */
    val proOnly get() = when (tab) { Tab.HOME -> step != Step.MENU; Tab.TOOLS -> tool?.substringBefore(':') !in EASY_TOOLS; else -> false }
    /** 같은 화면으로 볼 열쇠: 이게 바뀔 때만 화면이 넘어가고, 화면마다 스크롤·고른 줄을 따로 기억해요 */
    val screen get() = (if (Ui.easy) "easy " else "") + when (tab) {
        Tab.HOME -> "home:$step" + (if (step == Step.SYSTEM || step == Step.SCAN) ":${system?.first ?: ""}" else "")
        Tab.TOOLS -> "tool:" + (tool?.substringBefore(':') ?: "")
        // 넓은 화면은 위쪽 탭으로 칸만 바뀌고, 폰은 목록에서 들어가요
        Tab.SETTINGS -> if (tool == null || Ui.wide) "settings" else "settings:pane"
        else -> tab.name
    }
}

/** 화면 상태. 작은 앱이라 내비게이션 라이브러리 없이 둬요. */
object Ui {
    private val now = MutableStateFlow(Place())
    val place: StateFlow<Place> = now
    private val trail = ArrayDeque<Place>()
    /** 방금 앞으로 갔는지(화면이 밀려 들어오는 방향, 새로 연 화면은 맨 위부터) */
    var forward = true; private set
    /** 환경설정을 목록 없이 탭으로 보여 줄 만큼 넓은지 */
    var wide = false

    fun go(p: Place) {
        if (p == now.value) return
        trail.addLast(now.value); while (trail.size > 40) trail.removeFirst()
        forward = true; now.value = p
    }
    /** 스캐너의 '뒤로' */
    fun back() { forward = false; now.value = trail.removeLastOrNull() ?: Place() }
    fun goHome() { trail.clear(); forward = false; now.value = Place() }
    /** 제조사가 다른 차로 바뀌면, 들어가 있던 앞 차의 시스템(주소)에서 나와요 */
    fun leaveSystem() { val p = now.value; if (p.system == null) return; if (p.tab == Tab.HOME) goHome() else { trail.clear(); now.value = p.copy(system = null) } }
    /** 화면 안에서 한 단계 들어가 있으면(상세 시트, 고치는 글) 앱 바의 화살표도 거기부터 닫아요 */
    internal val inner = ArrayList<() -> Unit>()
    fun up() { inner.lastOrNull()?.invoke() ?: back() }
    val atRoot get() = now.value == Place()

    fun openTool(id: String) = go(now.value.copy(tab = Tab.TOOLS, tool = if (tesla && id == "battery") "tesla:2".also { TeslaUi.group = dev.semanti.scan.core.tesla.TeslaItems.BATTERY } else id))
    fun openTools() = go(Place(tab = Tab.TOOLS, system = now.value.system))
    /** 테슬라는 센서값과 시스템을 전용 화면에서 봐요 */
    fun openLive(multi: Boolean = false) = if (tesla) openTool("tesla:2") else go(now.value.copy(tab = Tab.LIVE, tool = null, multi = multi))
    fun setMulti(multi: Boolean) { now.value = now.value.copy(multi = multi) }
    fun openAi() = go(now.value.copy(tab = Tab.AI, tool = null))
    fun openSettings(pane: String? = null) = go(Place(tab = Tab.SETTINGS, tool = pane))
    /** 환경설정 안에서 칸만 바꾸기('뒤로'에 칸마다 쌓이지 않게) */
    fun setPane(pane: String) { now.value = Place(tab = Tab.SETTINGS, tool = pane) }
    fun openSystems() = if (tesla) openTool("tesla:1") else go(Place(step = Step.SYSTEMS))
    private val tesla get() = dev.semanti.scan.TeslaRunner.active
    fun openSystem(tx: Int, name: String) = go(Place(step = Step.SYSTEM, system = tx to name))
    /** 고장코드 화면. req 를 주면 그 검색을 바로 시작해요 */
    fun openScan(req: ScanRunner.Request? = null, system: Pair<Int, String>? = now.value.system) {
        go(Place(step = Step.SCAN, system = system)); req?.let { ScanRunner.start(it) }
    }

    /** 마지막으로 화면을 만진 때(화면 꺼짐 막기에 써요) */
    @Volatile var touchedAt = System.currentTimeMillis()

    val selectVehicle = MutableStateFlow(false)      // 차종 선택 화면
    /** 일반인용인지 전문가용인지. null 이면 아직 안 골랐어요(첫 화면 위에 묻는 창이 떠요) */
    val mode = MutableStateFlow<Mode?>(null)
    val easy get() = mode.value == Mode.EASY
    fun setMode(m: Mode) { dev.semanti.scan.AppGraph.settings.mode = m.id; if (mode.value == m) return; mode.value = m; goHome() }
    val dark = MutableStateFlow("system")
    val shopTerms = MutableStateFlow(false)          // 현장용어 부가설명 붙이기
    val shotOpt = MutableStateFlow("")               // 화면 촬영(CI)용 보기 옵션

    /** 잠깐 보였다 사라지는 알림 */
    val snacks = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 8)
    fun snack(text: String) { snacks.tryEmit(text) }

    /** 검사용: 지금 바닥에 놓인 기능키(앱 화면 "main", 차종 선택 창 "vehicle") */
    internal val slots = HashMap<String, KeySlot>()

    /** 화면 촬영·검사용: 지나온 길 없이 바로 그 자리로 */
    fun jump(p: Place) { trail.clear(); forward = true; now.value = p }
}

/** 정비사 화면 글: 켜져 있으면 표준어 옆에 현장용어를 괄호로 붙여요(고객 리포트에는 안 붙여요) */
fun term(text: String, shop: Boolean = Ui.shopTerms.value) = if (shop && !Ui.easy) dev.semanti.scan.core.obd.Jargon.annotate(text) else text

/** 앱 안 AI 를 쓰도록 골랐는지(아니면 Claude 앱) */
fun inAppAi() = AppGraph.settings.aiMode == "in_app"

/** 화면 안의 '뒤로'. 기기의 뒤로 가기와 앱 바의 화살표가 똑같이 움직여요 */
@Composable
fun InnerBack(enabled: Boolean, onBack: () -> Unit) {
    val on = enabled && LocalScreen.current.front; val go by rememberUpdatedState(onBack)
    BackHandler(on) { go() }
    if (on) DisposableEffect(Unit) { val f = { go() }; Ui.inner += f; onDispose { Ui.inner -= f } }
}
