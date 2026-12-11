package com.par9uet.jm.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.par9uet.jm.core.AppHaptics
import kotlinx.coroutines.delay

private val RefreshSuccessGreen = Color(0xFF4CAF50)
private const val SuccessHoldMillis = 520L

private enum class RefreshVisualStage { PULLING, LOADING, SUCCESS }

/**
 * 全站统一下拉刷新容器：
 * - 下拉阶段：随距离平滑旋转并触发过阈值触感反馈；
 * - 刷新中：居中纯黑质感圆盘 + 主题色细圈；
 * - 刷新成功：先弹簧切出绿色对勾 ✓ 停留约 520ms 明确反馈成功，再顺滑收回顶部。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HitonseePullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    indicatorTopPadding: Dp = 0.dp,
    isError: Boolean = false,
    state: PullToRefreshState = rememberPullToRefreshState(),
    content: @Composable BoxScope.() -> Unit,
) {
    var sawRefreshing by remember { mutableStateOf(false) }
    var showSuccessCheck by remember { mutableStateOf(false) }

    LaunchedEffect(isRefreshing) {
        if (isRefreshing) {
            sawRefreshing = true
            showSuccessCheck = false
        } else if (sawRefreshing) {
            sawRefreshing = false
            if (!isError) {
                showSuccessCheck = true
                AppHaptics.success()
                delay(SuccessHoldMillis)
                showSuccessCheck = false
            }
        }
    }

    val reachedThreshold by remember(state) {
        derivedStateOf { state.distanceFraction >= 1f }
    }
    var hadReachedThreshold by remember { mutableStateOf(false) }
    LaunchedEffect(reachedThreshold) {
        if (reachedThreshold && !hadReachedThreshold) {
            AppHaptics.confirm()
        }
        hadReachedThreshold = reachedThreshold
    }

    val effectiveRefreshing = isRefreshing || showSuccessCheck

    PullToRefreshBox(
        isRefreshing = effectiveRefreshing,
        onRefresh = {
            if (!effectiveRefreshing) onRefresh()
        },
        state = state,
        modifier = modifier,
        indicator = {
            HitonseePullRefreshIndicator(
                state = state,
                isRefreshing = isRefreshing,
                showSuccessCheck = showSuccessCheck,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = indicatorTopPadding),
            )
        },
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HitonseePullRefreshIndicator(
    state: PullToRefreshState,
    isRefreshing: Boolean,
    showSuccessCheck: Boolean,
    modifier: Modifier = Modifier,
) {
    val effectiveRefreshing = isRefreshing || showSuccessCheck
    val stage = when {
        showSuccessCheck -> RefreshVisualStage.SUCCESS
        isRefreshing -> RefreshVisualStage.LOADING
        else -> RefreshVisualStage.PULLING
    }

    val containerColor by animateColorAsState(
        targetValue = if (showSuccessCheck) {
            Color(0xFF16281A)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
        animationSpec = tween(180),
        label = "refresh-pill-bg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (showSuccessCheck) {
            RefreshSuccessGreen.copy(alpha = 0.72f)
        } else if (state.distanceFraction >= 1f || isRefreshing) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.40f)
        },
        animationSpec = tween(180),
        label = "refresh-pill-border",
    )

    PullToRefreshDefaults.IndicatorBox(
        state = state,
        isRefreshing = effectiveRefreshing,
        modifier = modifier,
        containerColor = Color.Transparent,
        elevation = 0.dp,
    ) {
        Surface(
            modifier = Modifier.size(40.dp),
            shape = CircleShape,
            color = containerColor,
            border = BorderStroke(0.8.dp, borderColor),
            shadowElevation = 6.dp,
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = stage,
                    transitionSpec = {
                        if (targetState == RefreshVisualStage.SUCCESS) {
                            (scaleIn(
                                initialScale = 0.55f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMedium,
                                ),
                            ) + fadeIn(tween(150))) togetherWith (scaleOut(
                                targetScale = 0.7f,
                                animationSpec = tween(120),
                            ) + fadeOut(tween(120)))
                        } else {
                            fadeIn(tween(140)) togetherWith fadeOut(tween(110))
                        }
                    },
                    label = "refresh-stage-content",
                ) { currentStage ->
                    when (currentStage) {
                        RefreshVisualStage.SUCCESS -> {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "刷新成功",
                                tint = RefreshSuccessGreen,
                                modifier = Modifier.size(22.dp),
                            )
                        }

                        RefreshVisualStage.LOADING -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.4.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        RefreshVisualStage.PULLING -> {
                            val fraction = state.distanceFraction.coerceIn(0f, 1.35f)
                            val ready = fraction >= 1f
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "下拉刷新",
                                tint = if (ready) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface.copy(
                                        alpha = (0.35f + fraction * 0.55f).coerceIn(0.35f, 0.90f),
                                    )
                                },
                                modifier = Modifier
                                    .size(20.dp)
                                    .graphicsLayer {
                                        rotationZ = fraction * 240f
                                        val s = (0.78f + fraction * 0.22f).coerceAtMost(1.06f)
                                        scaleX = s
                                        scaleY = s
                                    },
                            )
                        }
                    }
                }
            }
        }
    }
}
