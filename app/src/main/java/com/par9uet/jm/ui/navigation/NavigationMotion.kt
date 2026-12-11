package com.par9uet.jm.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt

object NavigationMotion {
    const val HierarchicalSpringStiffness = 620f
    const val HierarchicalSpringDampingRatio = 0.96f
    const val BackgroundParallaxFraction = 0.28f
    const val BackgroundDepthScale = 0.965f
    const val BackgroundDimAlpha = 0.42f
    const val MainTabAnimationDurationMillis = 280

    val HierarchicalSpring: FiniteAnimationSpec<IntOffset> = spring(
        stiffness = HierarchicalSpringStiffness,
        dampingRatio = HierarchicalSpringDampingRatio,
    )

    private val DepthFloatSpring: FiniteAnimationSpec<Float> = spring(
        stiffness = HierarchicalSpringStiffness,
        dampingRatio = HierarchicalSpringDampingRatio,
    )

    val MainTabAnimationSpec: FiniteAnimationSpec<Float> = spring(
        dampingRatio = 0.92f,
        stiffness = 460f,
    )

    fun hierarchicalEnter(): EnterTransition =
        slideInHorizontally(
            animationSpec = HierarchicalSpring,
            initialOffsetX = { fullWidth -> fullWidth },
        ) + fadeIn(
            animationSpec = tween(durationMillis = 140),
            initialAlpha = 0.92f,
        )

    fun hierarchicalExit(): ExitTransition =
        slideOutHorizontally(
            animationSpec = HierarchicalSpring,
            targetOffsetX = { fullWidth ->
                -(fullWidth * BackgroundParallaxFraction).roundToInt()
            },
        ) + scaleOut(
            animationSpec = DepthFloatSpring,
            targetScale = BackgroundDepthScale,
        ) + fadeOut(
            animationSpec = DepthFloatSpring,
            targetAlpha = BackgroundDimAlpha,
        )

    fun hierarchicalPopEnter(): EnterTransition =
        slideInHorizontally(
            animationSpec = HierarchicalSpring,
            initialOffsetX = { fullWidth ->
                -(fullWidth * BackgroundParallaxFraction).roundToInt()
            },
        ) + scaleIn(
            animationSpec = DepthFloatSpring,
            initialScale = BackgroundDepthScale,
        ) + fadeIn(
            animationSpec = DepthFloatSpring,
            initialAlpha = BackgroundDimAlpha,
        )

    fun hierarchicalPopExit(): ExitTransition =
        slideOutHorizontally(
            animationSpec = HierarchicalSpring,
            targetOffsetX = { fullWidth -> fullWidth },
        )

    /**
     * 侧滑预测性返回的进/出动画，与 [hierarchicalPopEnter]/[hierarchicalPopExit] 保持完全一致的景深弹簧语言。
     */
    fun predictivePopEnter(@Suppress("UNUSED_PARAMETER") swipeEdge: Int): EnterTransition =
        hierarchicalPopEnter()

    fun predictivePopExit(@Suppress("UNUSED_PARAMETER") swipeEdge: Int): ExitTransition =
        hierarchicalPopExit()
}
