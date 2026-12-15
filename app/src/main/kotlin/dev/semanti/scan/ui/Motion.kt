package dev.semanti.scan.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset

/**
 * 화면 전환 움직임. iOS 처럼 튕김 없는 스프링(감쇠 1)으로:
 *  - 하위 화면 열기(push): 새 화면이 오른쪽에서 밀려 들어오고, 이전 화면은 왼쪽으로 조금(1/4)만 물러나며 옅어져요.
 *  - 닫기(pop): 그 반대.
 *  - 탭 바꾸기: 살짝 커지며 나타나는 페이드(위치 이동 없음).
 */
object Motion {
    val slide = spring<IntOffset>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 420f)
    private val fadeSpec = spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 520f)

    fun push(): ContentTransform =
        (slideInHorizontally(slide) { it } + fadeIn(fadeSpec, 0.6f)) togetherWith (slideOutHorizontally(slide) { -it / 4 } + fadeOut(fadeSpec, 0.4f))

    fun pop(): ContentTransform =
        (slideInHorizontally(slide) { -it / 4 } + fadeIn(fadeSpec, 0.4f)) togetherWith (slideOutHorizontally(slide) { it } + fadeOut(fadeSpec))

    fun tab(): ContentTransform =
        (fadeIn(tween(220, delayMillis = 40)) + scaleIn(tween(260), initialScale = 0.985f)) togetherWith fadeOut(tween(120))
}

/** depth 가 커지면 push, 작아지면 pop 으로 움직이는 화면 바꾸기 */
@Composable
fun <T> PushContent(target: T, depth: (T) -> Int, modifier: Modifier = Modifier, content: @Composable AnimatedContentScope.(T) -> Unit) {
    AnimatedContent(target, modifier, transitionSpec = {
        if (depth(targetState) >= depth(initialState)) Motion.push() else Motion.pop()
    }, label = "push", content = content)
}
