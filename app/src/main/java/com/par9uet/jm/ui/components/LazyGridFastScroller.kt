package com.par9uet.jm.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.core.AppHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** 根据拖动比例把滚动条映射回目标条目下标。 */
internal fun computeFastScrollTargetIndex(
    fraction: Float,
    itemCount: Int,
    headerOffset: Int = 0,
): Int {
    if (itemCount <= 1) return headerOffset.coerceAtLeast(0)
    val clamped = fraction.coerceIn(0f, 1f)
    return headerOffset.coerceAtLeast(0) + ((itemCount - 1) * clamped).roundToInt()
}

/**
 * 基于恒定视口行数（而非抖动的 visibleItemsInfo.size）计算连续滚动比例，
 * 彻底消除快速滑动时新行进出视口引发的分母抖动与滑块抽搐。
 */
internal fun computeGridScrollFraction(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    rowStridePx: Int,
    viewportHeightPx: Int,
    totalContentCount: Int,
    headerOffset: Int,
    columns: Int,
): Float {
    val safeCols = columns.coerceAtLeast(1)
    if (totalContentCount <= safeCols || rowStridePx <= 0 || viewportHeightPx <= 0) return 0f
    val totalRows = ceil(totalContentCount / safeCols.toFloat())
    val viewportRows = viewportHeightPx / rowStridePx.toFloat()
    val maxScrollRows = (totalRows - viewportRows).coerceAtLeast(0.001f)

    val logicalIndex = (firstVisibleItemIndex - headerOffset).coerceAtLeast(0)
    val currentRow = floor(logicalIndex / safeCols.toFloat())
    val subRow = if (firstVisibleItemIndex >= headerOffset) {
        (firstVisibleItemScrollOffset.toFloat() / rowStridePx.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    return ((currentRow + subRow) / maxScrollRows).coerceIn(0f, 1f)
}

/** 拖动滑块时将比例换算为行首索引 + 行内像素偏移，拖动同样顺滑不跳格。 */
internal fun computeDragScrollTarget(
    fraction: Float,
    rowStridePx: Int,
    viewportHeightPx: Int,
    totalContentCount: Int,
    headerOffset: Int,
    columns: Int,
): Pair<Int, Int> {
    val safeCols = columns.coerceAtLeast(1)
    val safeHeader = headerOffset.coerceAtLeast(0)
    if (totalContentCount <= safeCols || rowStridePx <= 0 || viewportHeightPx <= 0) {
        return computeFastScrollTargetIndex(fraction, totalContentCount, safeHeader) to 0
    }
    val totalRows = ceil(totalContentCount / safeCols.toFloat())
    val viewportRows = viewportHeightPx / rowStridePx.toFloat()
    val maxScrollRows = (totalRows - viewportRows).coerceAtLeast(0f)
    val targetRowFloat = (fraction.coerceIn(0f, 1f) * maxScrollRows).coerceAtLeast(0f)
    val rowIndex = floor(targetRowFloat).toInt()
    val itemIndex = (safeHeader + rowIndex * safeCols).coerceAtMost(safeHeader + totalContentCount - 1)
    val subOffsetPx = ((targetRowFloat - rowIndex) * rowStridePx).roundToInt().coerceAtLeast(0)
    return itemIndex to subOffsetPx
}

/**
 * 极简右侧快速滚动条（GPU 零重组零重排版本）：
 * - 平时完全隐藏不占空间，滑动或拖动时从右缘柔和滑入，停止 1.1s 后平滑淡出；
 * - 滚动比例使用恒定视口行数公式 + 零内存分配扫描，并通过 `graphicsLayer { translationY }` 纯 GPU 阶段更新；
 * - 拖动时带行内像素偏移量，且合并去重协程，快速甩滑与拖动均保持 120Hz 顺滑。
 */
@Composable
fun LazyGridFastScrollOverlay(
    gridState: LazyGridState,
    itemCount: Int,
    topPadding: Dp,
    bottomPadding: Dp,
    modifier: Modifier = Modifier,
    headerOffset: Int = 0,
    minItemsForFastScroll: Int = 24,
) {
    val density = LocalDensity.current
    val currentItemCount by rememberUpdatedState(itemCount)
    val currentHeaderOffset by rememberUpdatedState(headerOffset)
    // 缓存最近一次有效行高与列数，避免顶部 header 刚离开视口的单帧瞬态跳变。
    val cachedMetrics = remember { intArrayOf(0, 3) } // [rowStridePx, columns]

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var barVisible by remember { mutableStateOf(false) }

    val scrolling = gridState.isScrollInProgress
    LaunchedEffect(scrolling, isDragging) {
        if (scrolling || isDragging) {
            barVisible = true
        } else if (barVisible) {
            delay(1_100L)
            barVisible = false
        }
    }

    fun readLayoutMetrics(): Triple<Int, Int, Int> {
        val layoutInfo = gridState.layoutInfo
        val visible = layoutInfo.visibleItemsInfo
        var firstContent: LazyGridItemInfo? = null
        val offset = currentHeaderOffset
        for (i in visible.indices) {
            val item = visible[i]
            if (item.index >= offset) {
                firstContent = item
                break
            }
        }
        if (firstContent != null) {
            val topY = firstContent.offset.y
            var cols = 0
            for (i in visible.indices) {
                val item = visible[i]
                if (item.index >= offset && item.offset.y == topY) {
                    cols++
                }
            }
            val stride = firstContent.size.height + layoutInfo.mainAxisItemSpacing
            if (stride > 0) cachedMetrics[0] = stride
            if (cols > 0) cachedMetrics[1] = cols
        }
        val viewportPx = (
            layoutInfo.viewportEndOffset -
                layoutInfo.viewportStartOffset -
                layoutInfo.beforeContentPadding -
                layoutInfo.afterContentPadding
            ).coerceAtLeast(1)
        return Triple(cachedMetrics[0], cachedMetrics[1], viewportPx)
    }

    // 拖动时仅消费最新比例，带像素偏移平滑定位，避免堆积 scrollToItem 协程。
    LaunchedEffect(isDragging) {
        if (!isDragging) return@LaunchedEffect
        snapshotFlow { dragFraction }
            .distinctUntilChanged()
            .collectLatest { fraction ->
                val (stride, cols, viewportPx) = readLayoutMetrics()
                val (targetIndex, subOffset) = computeDragScrollTarget(
                    fraction = fraction,
                    rowStridePx = stride,
                    viewportHeightPx = viewportPx,
                    totalContentCount = currentItemCount,
                    headerOffset = currentHeaderOffset,
                    columns = cols,
                )
                gridState.scrollToItem(targetIndex, subOffset)
            }
    }

    val shouldShow = barVisible && itemCount >= minItemsForFastScroll
    val barProgress by animateFloatAsState(
        targetValue = if (shouldShow) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (shouldShow) 140 else 260,
            easing = FastOutSlowInEasing,
        ),
        label = "fast-scroll-progress",
    )
    val thumbWidth by animateDpAsState(
        targetValue = if (isDragging) 7.dp else 4.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 540f),
        label = "fast-scroll-thumb-width",
    )
    val thumbColor by animateColorAsState(
        targetValue = if (isDragging) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.44f)
        },
        animationSpec = tween(durationMillis = 120),
        label = "fast-scroll-thumb-color",
    )
    val bubbleProgress by animateFloatAsState(
        targetValue = if (isDragging) 1f else 0f,
        animationSpec = if (isDragging) {
            spring(dampingRatio = 0.80f, stiffness = 520f)
        } else {
            tween(durationMillis = 150, easing = FastOutSlowInEasing)
        },
        label = "fast-scroll-bubble-progress",
    )

    if (itemCount < minItemsForFastScroll || barProgress <= 0.005f) return

    val thumbHeight = 48.dp
    val thumbHeightPx = with(density) { thumbHeight.toPx() }
    val hiddenSlideOffsetPx = with(density) { 10.dp.toPx() }

    Box(modifier = modifier.fillMaxSize()) {
        BoxWithConstraints(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .padding(top = topPadding + 12.dp, bottom = bottomPadding + 20.dp, end = 3.dp)
                .width(26.dp)
                .graphicsLayer {
                    alpha = barProgress
                    translationX = (1f - barProgress) * hiddenSlideOffsetPx
                },
        ) {
            val trackHeightPx = with(density) { maxHeight.toPx() }
            val travelPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)

            fun readContinuousFraction(): Float {
                if (isDragging) return dragFraction
                val (stride, cols, viewportPx) = readLayoutMetrics()
                return computeGridScrollFraction(
                    firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                    firstVisibleItemScrollOffset = gridState.firstVisibleItemScrollOffset,
                    rowStridePx = stride,
                    viewportHeightPx = viewportPx,
                    totalContentCount = currentItemCount,
                    headerOffset = currentHeaderOffset,
                    columns = cols,
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(travelPx) {
                        detectVerticalDragGestures(
                            onDragStart = { startOffset ->
                                isDragging = true
                                AppHaptics.tick()
                                dragFraction = ((startOffset.y - thumbHeightPx / 2f) / travelPx).coerceIn(0f, 1f)
                            },
                            onVerticalDrag = { change, _ ->
                                change.consume()
                                dragFraction = ((change.position.y - thumbHeightPx / 2f) / travelPx).coerceIn(0f, 1f)
                            },
                            onDragEnd = { isDragging = false },
                            onDragCancel = { isDragging = false },
                        )
                    },
            ) {
                // 纯 Draw/GPU 阶段位移：滚动全程零重组、零 Relayout，120Hz 丝滑跟手。
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .graphicsLayer {
                            translationY = readContinuousFraction() * travelPx
                        }
                        .padding(end = 2.dp)
                        .width(thumbWidth)
                        .height(thumbHeight)
                        .clip(RoundedCornerShape(50))
                        .background(thumbColor),
                )
            }

            if (bubbleProgress > 0.01f) {
                val displayIndex = ((dragFraction * (itemCount - 1)).roundToInt() + 1)
                    .coerceIn(1, itemCount)
                val bubbleOffsetX = with(density) { -30.dp.toPx() }
                val bubbleSlideX = with(density) { 8.dp.toPx() }
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .graphicsLayer {
                            alpha = bubbleProgress
                            val s = 0.90f + 0.10f * bubbleProgress
                            scaleX = s
                            scaleY = s
                            translationX = bubbleOffsetX + (1f - bubbleProgress) * bubbleSlideX
                            translationY = dragFraction * travelPx
                        },
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                ) {
                    Text(
                        text = "$displayIndex / $itemCount",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
