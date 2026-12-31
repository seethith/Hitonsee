package com.par9uet.jm.ui.screens.readScreen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.core.AppHaptics
import com.par9uet.jm.ui.components.MotionFilledTonalIconButton as FilledTonalIconButton
import com.par9uet.jm.ui.components.MotionIconButton as IconButton
import com.par9uet.jm.ui.components.MotionTextButton as TextButton
import kotlin.math.roundToInt

@Composable
fun ToolsBar(
    modifier: Modifier = Modifier,
    currentIndex: Int,
    pageCount: Int,
    hasMultipleChapters: Boolean = true,
    previousChapterEnabled: Boolean,
    nextChapterEnabled: Boolean,
    autoReadActive: Boolean = false,
    showAutoReadBar: Boolean = false,
    autoScrollSpeed: Int = 3,
    showResetZoom: Boolean = false,
    surfaceAlpha: Float = 1f,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onPageSelected: (index: Int) -> Unit,
    onResetZoom: () -> Unit = {},
    onOpenChapters: () -> Unit = {},
    onToggleAutoReadBar: () -> Unit = {},
    onToggleAutoReadRunning: () -> Unit = {},
    onAutoScrollSpeedChange: (Int) -> Unit = {},
    onCloseAutoReadBar: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val lastIndex = (pageCount - 1).coerceAtLeast(0)
    val safeIndex = currentIndex.coerceIn(0, lastIndex)
    val currentPage = if (pageCount <= 0) 0 else safeIndex + 1

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var prevScrubFraction by remember { mutableFloatStateOf(0f) }
    var containerWidthPx by remember { mutableIntStateOf(0) }
    var bubbleWidthPx by remember { mutableIntStateOf(0) }
    val rawTilt = if (isScrubbing) ((scrubFraction - prevScrubFraction) * 180f).coerceIn(-5f, 5f) else 0f
    val bubbleTilt by animateFloatAsState(
        targetValue = rawTilt,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 420f),
        label = "reader-scrub-bubble-tilt",
    )

    // 丝绸 8 段非线性底栏渐变：加长顶部缓冲羽化，彻底告别白底漫画上的硬灰折痕
    val bottomFeather = remember {
        Brush.verticalGradient(
            0.00f to Color.Transparent,
            0.12f to Color.Black.copy(alpha = 0.04f),
            0.26f to Color.Black.copy(alpha = 0.14f),
            0.42f to Color.Black.copy(alpha = 0.34f),
            0.58f to Color.Black.copy(alpha = 0.60f),
            0.74f to Color.Black.copy(alpha = 0.82f),
            0.88f to Color.Black.copy(alpha = 0.93f),
            1.00f to Color.Black.copy(alpha = 0.97f),
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(surfaceAlpha.coerceIn(0f, 1f)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // 拖动进度点时在底栏上方实时悬浮极简页码标（6dp 利落直角，零圆药丸）
        Box(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .onSizeChanged { containerWidthPx = it.width },
        ) {
            val targetBubbleOffsetX = if (containerWidthPx > 0 && bubbleWidthPx > 0) {
                val trackInset = (containerWidthPx * 0.18f).coerceAtLeast(56f)
                val usable = (containerWidthPx - trackInset * 2f).coerceAtLeast(1f)
                val center = trackInset + usable * scrubFraction.coerceIn(0f, 1f)
                (center - bubbleWidthPx / 2f)
                    .coerceIn(0f, (containerWidthPx - bubbleWidthPx).coerceAtLeast(0).toFloat())
            } else {
                0f
            }
            val smoothBubbleOffsetX by animateFloatAsState(
                targetValue = targetBubbleOffsetX,
                animationSpec = spring(dampingRatio = 0.82f, stiffness = 700f),
                label = "reader-scrub-bubble-x",
            )
            androidx.compose.animation.AnimatedVisibility(
                visible = isScrubbing && pageCount > 0,
                enter = fadeIn(tween(100, easing = FastOutSlowInEasing)),
                exit = fadeOut(tween(140)),
                modifier = Modifier
                    .offset { IntOffset(smoothBubbleOffsetX.roundToInt(), 0) }
                    .graphicsLayer { rotationZ = bubbleTilt }
                    .onSizeChanged { bubbleWidthPx = it.width },
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = Color(0xEB111216),
                    border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.14f)),
                ) {
                    Text(
                        text = "$currentPage / $pageCount",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        // 丝绸羽化底控台（保持原有高度与底部按键布局不变）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(bottomFeather)
                .navigationBarsPadding()
                .padding(top = 24.dp, bottom = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AnimatedVisibility(
                    visible = showAutoReadBar,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xCC14151A),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            IconButton(
                                onClick = onToggleAutoReadRunning,
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(
                                    imageVector = if (autoReadActive) {
                                        Icons.Rounded.PauseCircleOutline
                                    } else {
                                        Icons.Rounded.PlayArrow
                                    },
                                    contentDescription = if (autoReadActive) "暂停自动阅读" else "开始自动阅读",
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Text(
                                text = "速度 $autoScrollSpeed",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.90f),
                                fontWeight = FontWeight.Medium,
                            )
                            Slider(
                                value = autoScrollSpeed.toFloat(),
                                onValueChange = { onAutoScrollSpeedChange(it.roundToInt().coerceIn(1, 10)) },
                                valueRange = 1f..10f,
                                steps = 8,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = onCloseAutoReadBar,
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "关闭自动阅读面板",
                                    modifier = Modifier.size(18.dp),
                                    tint = Color.White.copy(alpha = 0.62f),
                                )
                            }
                        }
                    }
                }

                if (showResetZoom) {
                    TextButton(
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                        onClick = onResetZoom,
                    ) {
                        Text(
                            text = "还原页面缩放",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                // 居中收窄的精密光学刻度滑轨行：缩短两侧宽度聚焦中段，单手拇指更易全幅拖动
                val sliderRowHorizontalPadding = if (hasMultipleChapters) 20.dp else 44.dp
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = sliderRowHorizontalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (hasMultipleChapters) {
                        IconButton(
                            enabled = previousChapterEnabled,
                            onClick = onPreviousChapter,
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.NavigateBefore,
                                contentDescription = "上一章",
                                tint = Color.White.copy(alpha = if (previousChapterEnabled) 0.88f else 0.30f),
                            )
                        }
                    }
                    PageProgressBar(
                        currentIndex = safeIndex,
                        pageCount = pageCount,
                        onPageSelected = onPageSelected,
                        onScrubStateChanged = { scrubbing, fraction ->
                            isScrubbing = scrubbing
                            if (scrubbing) {
                                prevScrubFraction = scrubFraction
                                scrubFraction = fraction
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    if (hasMultipleChapters) {
                        IconButton(
                            enabled = nextChapterEnabled,
                            onClick = onNextChapter,
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.NavigateNext,
                                contentDescription = "下一章",
                                tint = Color.White.copy(alpha = if (nextChapterEnabled) 0.88f else 0.30f),
                            )
                        }
                    }
                }

                // 极简纯图标快捷栏：仅保留 目录（多章） / 自动 / 设置
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (hasMultipleChapters) {
                        BottomQuickIconAction(
                            icon = Icons.AutoMirrored.Rounded.MenuBook,
                            contentDescription = "目录",
                            onClick = onOpenChapters,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    BottomQuickIconAction(
                        icon = if (autoReadActive) Icons.Rounded.PauseCircleOutline else Icons.Rounded.PlayCircleOutline,
                        contentDescription = if (autoReadActive) "暂停自动阅读" else "自动阅读",
                        active = autoReadActive || showAutoReadBar,
                        onClick = onToggleAutoReadBar,
                        modifier = Modifier.weight(1f),
                    )
                    BottomQuickIconAction(
                        icon = Icons.Rounded.Tune,
                        contentDescription = "阅读设置",
                        onClick = onOpenSettings,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun BottomQuickIconAction(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = if (active) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun PageProgressBar(
    currentIndex: Int,
    pageCount: Int,
    onPageSelected: (index: Int) -> Unit,
    onScrubStateChanged: (scrubbing: Boolean, fraction: Float) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val disabledColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.32f)
    var size by remember { mutableStateOf(IntSize.Zero) }
    var lastHapticPage by remember { mutableIntStateOf(currentIndex) }

    fun selectFromX(x: Float): Float {
        if (pageCount <= 1 || size.width <= 0) return 0f

        val fraction = (x / size.width).coerceIn(0f, 1f)
        val target = (fraction * (pageCount - 1)).roundToInt().coerceIn(0, pageCount - 1)
        if (target != lastHapticPage) {
            lastHapticPage = target
            AppHaptics.tick()
        }
        onPageSelected(target)
        return fraction
    }

    Box(
        modifier = modifier
            .height(32.dp)
            .onSizeChanged { size = it }
            .pointerInput(pageCount, size) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val initialFraction = selectFromX(down.position.x)
                    onScrubStateChanged(true, initialFraction)
                    try {
                        do {
                            val event = awaitPointerEvent()
                            event.changes.forEach { change ->
                                if (change.pressed) {
                                    val fraction = selectFromX(change.position.x)
                                    onScrubStateChanged(true, fraction)
                                    change.consume()
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        onScrubStateChanged(false, 0f)
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val trackHeight = 6.dp.toPx()
            val thumbRadius = 10.dp.toPx()
            val centerY = this.size.height / 2f
            val radius = trackHeight / 2f
            val activeFraction = if (pageCount <= 1) {
                0f
            } else {
                currentIndex.toFloat() / (pageCount - 1).toFloat()
            }.coerceIn(0f, 1f)
            val activeWidth = this.size.width * activeFraction
            val activeColor = if (pageCount > 1) primary else disabledColor

            drawRoundRect(
                color = trackColor,
                topLeft = Offset(0f, centerY - trackHeight / 2f),
                size = Size(this.size.width, trackHeight),
                cornerRadius = CornerRadius(radius, radius),
            )
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(0f, centerY - trackHeight / 2f),
                size = Size(activeWidth, trackHeight),
                cornerRadius = CornerRadius(radius, radius),
            )
            drawCircle(
                color = activeColor,
                radius = thumbRadius,
                center = Offset(activeWidth, centerY),
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.85f),
                radius = 3.dp.toPx(),
                center = Offset(activeWidth, centerY),
            )
        }
    }
}
