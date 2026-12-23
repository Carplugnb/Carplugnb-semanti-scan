package dev.semanti.scan.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.layout

/**
 * 움직임. 시간과 가속은 머티리얼 3 의 값만 써요. 기기에서 애니메이션을 꺼 두면 모두 바로 바뀌어요.
 *  - 화면 넘기기: 앱 바와 기능키는 제자리에 있고 내용만 바뀌어요. 이전 내용이 먼저 사라진 다음(90ms) 새 내용이 누른 방향에서 30dp 밀려 들어와서, 두 화면의 글이 겹쳐 보이지 않아요.
 *  - 탭: 고른 탭 쪽에서 새 내용이 들어와요.
 *  - 나타날 때는 천천히 멈추고(Enter), 사라질 때는 빨리 빠져요(Exit).
 */
object Motion {
    val Enter = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val Exit = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    private const val OUT = 90; private const val IN = 210
    private val appear = fadeIn(tween(IN, OUT, LinearOutSlowInEasing)); private val vanish = fadeOut(tween(OUT, easing = FastOutLinearInEasing))

    /** 앞으로·뒤로. shift 는 밀리는 거리(px) */
    fun screen(forward: Boolean, shift: Int): ContentTransform { val d = if (forward) shift else -shift
        return ContentTransform(appear + slideInHorizontally(tween(OUT + IN, easing = Standard)) { d }, vanish + slideOutHorizontally(tween(OUT + IN, easing = Standard)) { -d }, sizeTransform = null) }

    /** 화면 한 칸이 통째로 바뀌는 것(진단 시작 → 읽는 중 → 결과) */
    fun fade(): ContentTransform = ContentTransform(appear, vanish, sizeTransform = null)

    /** 제자리에서 바뀌는 것(앱 바 제목, 기능키, 단추 이름) */
    fun through(): ContentTransform = ContentTransform(appear, vanish, sizeTransform = SizeTransform(clip = false) { _, _ -> tween(OUT + IN, easing = Standard) })

    // 펼칠 때 글은 제자리에 있고 가림막만 내려가요(글이 같이 미끄러지면 읽기 어려워요)
    val open: EnterTransition = expandVertically(tween(300, easing = Enter), expandFrom = Alignment.Top) + fadeIn(tween(150, 50))
    val close: ExitTransition = shrinkVertically(tween(200, easing = Exit), shrinkTowards = Alignment.Top) + fadeOut(tween(100))
    val openSide: EnterTransition = expandHorizontally(tween(300, easing = Enter), expandFrom = Alignment.Start) + fadeIn(tween(150, 50))
    val closeSide: ExitTransition = shrinkHorizontally(tween(200, easing = Exit), shrinkTowards = Alignment.Start) + fadeOut(tween(100))
}

/** 알림·찾기 칸처럼 내용을 밀고 나타나는 것. 갑자기 튀지 않고 펼쳐졌다 접혀요 */
@Composable
fun Reveal(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) = AnimatedVisibility(visible, modifier, enter = Motion.open, exit = Motion.close) { content() }

/** 값이 있을 때만 펼쳐지는 것. 접히는 동안에도 마지막 값을 보여 줘요 */
@Composable
fun <T : Any> Reveal(value: T?, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) { val last = remember { arrayOfNulls<Any>(1) }; if (value != null) last[0] = value
    @Suppress("UNCHECKED_CAST") AnimatedVisibility(value != null, modifier, enter = Motion.open, exit = Motion.close) { (last[0] as T?)?.let { content(it) } } }

/** 상태에 따라 다른 내용이 되는 자리. 이전 내용은 보던 그대로 사라지고 새 내용이 나타나요. key 가 같으면 값만 바뀐 것이라 움직이지 않아요 */
@Composable
fun <S : Any, K> Swap(state: S, key: K, modifier: Modifier = Modifier, spec: ContentTransform = Motion.through(), content: @Composable (S) -> Unit) {
    val held = remember { HashMap<K, S>() }; val k by rememberUpdatedState(key); val now by rememberUpdatedState(state)
    SideEffect { held[key] = state }
    val here = LocalScreen.current
    AnimatedContent(key, modifier, transitionSpec = { spec }, label = "swap") { x -> CompositionLocalProvider(LocalScreen provides ScreenRef(here.name, here.front && x == key)) { (if (x == k) now else held[x])?.let { content(it) } } }
}

/** 순서(order)가 바뀐 줄이 새 자리로 미끄러져 가요. 위쪽 내용이 펼쳐져서 밀린 것은 순서가 그대로라 따로 움직이지 않아요. 줄마다 key() 로 감싸서 써요 */
@Composable
fun Modifier.slideToPlace(order: Int): Modifier {
    val was = remember { intArrayOf(order) }
    val at = remember { floatArrayOf(Float.NaN) }; val off = remember { mutableFloatStateOf(0f) }; val moved = remember { mutableIntStateOf(0) }
    LaunchedEffect(moved.intValue) { if (off.floatValue != 0f) animate(off.floatValue, 0f, animationSpec = tween(350, easing = Motion.Standard)) { v, _ -> off.floatValue = v } }
    return layout { m, c -> val p = m.measure(c)
        layout(p.width, p.height) {
            val y = coordinates?.let { it.parentLayoutCoordinates?.localPositionOf(it, Offset.Zero)?.y }
            if (y != null) { if (was[0] != order && !at[0].isNaN()) { off.floatValue += at[0] - y; moved.intValue++; was[0] = order }; at[0] = y }
            p.placeWithLayer(0, 0) { translationY = off.floatValue }
        }
    }
}
