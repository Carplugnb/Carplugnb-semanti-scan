package dev.semanti.scan.ui

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.IntOffset

/**
 * 화면 전환 움직임. iOS 처럼 튕김 없는 스프링(감쇠 1)으로:
 *  - 하위 화면 열기(push): 새 화면이 오른쪽에서 밀려 들어오고, 이전 화면은 왼쪽으로 조금(1/4)만 물러나며 옅어져요.
 *  - 닫기(pop): 그 반대.
 */
object Motion {
    val slide = spring<IntOffset>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 420f)
    private val fadeSpec = spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 520f)

    fun push(): ContentTransform =
        (slideInHorizontally(slide) { it } + fadeIn(fadeSpec, 0.6f)) togetherWith (slideOutHorizontally(slide) { -it / 4 } + fadeOut(fadeSpec, 0.4f))

    fun pop(): ContentTransform =
        (slideInHorizontally(slide) { -it / 4 } + fadeIn(fadeSpec, 0.4f)) togetherWith (slideOutHorizontally(slide) { it } + fadeOut(fadeSpec))
}
