package com.par9uet.jm.ui.screens.readScreen

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.par9uet.jm.core.AppHaptics
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val CHAPTER_PULL_RESISTANCE = 0.42f

/**
 * 计算弹性拉动进度（0f..1f）与是否跨过切章阈值，供 UI 与单元测试复用。
 */
internal fun computeChapterPullProgress(
    pullPx: Float,
    thresholdPx: Float,
): Float {
    if (thresholdPx <= 0f) return 0f
    return (abs(pullPx) / thresholdPx).coerceIn(0f, 1f)
}

/**
 * 阅读器首尾页弹性拉动切章容器：
 * - 仅响应用户手指主动越界拖拽（[NestedScrollSource.UserInput]），绝不被惯性余滑误触发；
 * - 带物理阻尼位移 + 环形进度条 + 阈值触觉反馈 + 箭头翻转，手感与常规翻页明确区分；
 * - 同时支持条漫（上下拉）与日漫/页漫（左右拉）。
 */
@Composable
internal fun ReaderChapterEdgePullContainer(
    isVertical: Boolean,
    isRtl: Boolean,
    enabled: Boolean,
    hasPreviousChapter: Boolean,
    hasNextChapter: Boolean,
    onTriggerPrevious: () -> Unit,
    onTriggerNext: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val thresholdPx = with(density) { 72.dp.toPx() }
    val maxPullPx = with(density) { 112.dp.toPx() }

    // pullOffset > 0 表示拉向上一章；pullOffset < 0 表示拉向下一章。
    val pullOffset = remember { Animatable(0f) }
    var crossedThreshold by remember { mutableStateOf(false) }

    val latestEnabled by rememberUpdatedState(enabled)
    val latestVertical by rememberUpdatedState(isVertical)
    val latestRtl by rememberUpdatedState(isRtl)
    val latestHasPrev by rememberUpdatedState(hasPreviousChapter)
    val latestHasNext by rememberUpdatedState(hasNextChapter)
    val latestOnPrev by rememberUpdatedState(onTriggerPrevious)
    val latestOnNext by rememberUpdatedState(onTriggerNext)

    LaunchedEffect(enabled, isVertical, isRtl) {
        if (!enabled && pullOffset.value != 0f) {
            crossedThreshold = false
            pullOffset.snapTo(0f)
        }
    }

    // 把屏幕位移映射到统一的“正=上一章，负=下一章”轴。
    fun screenDeltaToChapterDelta(available: Offset): Float = when {
        latestVertical -> available.y
        latestRtl -> -available.x
        else -> available.x
    }

    fun chapterDeltaToScreenOffset(delta: Float): Offset = when {
        latestVertical -> Offset(0f, delta)
        latestRtl -> Offset(-delta, 0f)
        else -> Offset(delta, 0f)
    }

    fun updatePull(newValue: Float) {
        val clamped = newValue.coerceIn(-maxPullPx, maxPullPx)
        val canTrigger = (clamped > 0f && latestHasPrev) || (clamped < 0f && latestHasNext)
        val nowCrossed = canTrigger && abs(clamped) >= thresholdPx
        if (nowCrossed && !crossedThreshold) {
            AppHaptics.confirm()
        }
        crossedThreshold = nowCrossed
        scope.launch { pullOffset.snapTo(clamped) }
    }

    val nestedScrollConnection = remember(thresholdPx, maxPullPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!latestEnabled || source != NestedScrollSource.UserInput) return Offset.Zero
                val current = pullOffset.value
                if (current == 0f) return Offset.Zero
                val delta = screenDeltaToChapterDelta(available)
                // 用户往反方向推回，先消费掉弹性拉动偏移，防止误滚动内容
                if ((current > 0f && delta < 0f) || (current < 0f && delta > 0f)) {
                    val damped = delta * CHAPTER_PULL_RESISTANCE
                    val next = if (current > 0f) {
                        (current + damped).coerceAtLeast(0f)
                    } else {
                        (current + damped).coerceAtMost(0f)
                    }
                    val consumedChapterDelta = (next - current) / CHAPTER_PULL_RESISTANCE
                    updatePull(next)
                    return chapterDeltaToScreenOffset(consumedChapterDelta)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (!latestEnabled || source != NestedScrollSource.UserInput) return Offset.Zero
                val delta = screenDeltaToChapterDelta(available)
                if (delta == 0f) return Offset.Zero
                val next = pullOffset.value + delta * CHAPTER_PULL_RESISTANCE
                updatePull(next)
                return available
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                val current = pullOffset.value
                if (current == 0f) return Velocity.Zero
                val triggerPrev = current >= thresholdPx && latestHasPrev
                val triggerNext = current <= -thresholdPx && latestHasNext
                crossedThreshold = false
                if (triggerPrev) {
                    pullOffset.snapTo(0f)
                    latestOnPrev()
                } else if (triggerNext) {
                    pullOffset.snapTo(0f)
                    latestOnNext()
                } else {
                    pullOffset.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMedium,
                        ),
                    )
                }
                return available
            }
        }
    }

    val pullDirection by remember {
        androidx.compose.runtime.derivedStateOf {
            when {
                pullOffset.value > 1f -> 1
                pullOffset.value < -1f -> -1
                else -> 0
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(nestedScrollConnection),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    // Draw-phase read: dragging edge pull translates the layer without recomposing reader content.
                    val visualShift = pullOffset.value * 0.55f
                    if (isVertical) {
                        translationY = visualShift
                    } else {
                        translationX = if (isRtl) -visualShift else visualShift
                    }
                },
        ) {
            content()
        }

        if (pullDirection != 0) {
            val isPrevPull = pullDirection > 0
            val hasTarget = if (isPrevPull) hasPreviousChapter else hasNextChapter
            val progress = computeChapterPullProgress(pullOffset.value, thresholdPx)
            val ready = hasTarget && progress >= 1f
            val indicatorAlignment = when {
                isVertical && isPrevPull -> Alignment.TopCenter
                isVertical && !isPrevPull -> Alignment.BottomCenter
                !isRtl && isPrevPull -> Alignment.CenterStart
                !isRtl && !isPrevPull -> Alignment.CenterEnd
                isRtl && isPrevPull -> Alignment.CenterEnd
                else -> Alignment.CenterStart
            }
            val baseIcon = when {
                !hasTarget -> Icons.Rounded.Remove
                isVertical && isPrevPull -> Icons.Rounded.ArrowDownward
                isVertical && !isPrevPull -> Icons.Rounded.ArrowUpward
                !isRtl && isPrevPull -> Icons.Rounded.ChevronRight
                !isRtl && !isPrevPull -> Icons.Rounded.ChevronLeft
                isRtl && isPrevPull -> Icons.Rounded.ChevronLeft
                else -> Icons.Rounded.ChevronRight
            }

            ChapterPullIndicatorBox(
                hasTarget = hasTarget,
                progress = if (hasTarget) progress else 0f,
                ready = ready,
                icon = baseIcon,
                modifier = Modifier
                    .align(indicatorAlignment)
                    .then(
                        when (indicatorAlignment) {
                            Alignment.TopCenter -> Modifier.statusBarsPadding().padding(top = 18.dp)
                            Alignment.BottomCenter -> Modifier.navigationBarsPadding().padding(bottom = 20.dp)
                            else -> Modifier.padding(horizontal = 16.dp)
                        }
                    )
                    .alpha((progress * 1.6f).coerceIn(0.25f, 1f)),
            )
        }
    }
}

@Composable
private fun ChapterPullIndicatorBox(
    hasTarget: Boolean,
    progress: Float,
    ready: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
) {
    val bgColor by animateColorAsState(
        targetValue = if (ready) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.96f)
        } else {
            Color(0xFF101014).copy(alpha = 0.92f)
        },
        animationSpec = tween(140),
        label = "chapter-pull-bg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (ready) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
        } else {
            Color.White.copy(alpha = 0.14f)
        },
        animationSpec = tween(140),
        label = "chapter-pull-border",
    )
    val fgColor by animateColorAsState(
        targetValue = when {
            ready -> MaterialTheme.colorScheme.onPrimaryContainer
            hasTarget -> Color.White.copy(alpha = 0.92f)
            else -> Color.White.copy(alpha = 0.45f)
        },
        animationSpec = tween(140),
        label = "chapter-pull-fg",
    )
    val iconRotation by animateFloatAsState(
        targetValue = if (ready) 180f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 520f),
        label = "chapter-pull-arrow",
    )
    val boxScale by animateFloatAsState(
        targetValue = if (ready) 1.08f else 1f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 560f),
        label = "chapter-pull-scale",
    )
    val ringColor = MaterialTheme.colorScheme.primary
    val ringTrackColor = Color.White.copy(alpha = 0.16f)

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = boxScale
                scaleY = boxScale
            }
            .size(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(width = 0.75.dp, color = borderColor, shape = RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (hasTarget) {
            Canvas(modifier = Modifier.size(28.dp)) {
                val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                drawArc(
                    color = ringTrackColor,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    style = stroke,
                )
                if (progress > 0.01f) {
                    drawArc(
                        color = ringColor,
                        startAngle = -90f,
                        sweepAngle = 360f * progress.coerceIn(0f, 1f),
                        useCenter = false,
                        style = stroke,
                    )
                }
            }
        }
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fgColor,
            modifier = Modifier
                .size(16.dp)
                .rotate(iconRotation),
        )
    }
}
