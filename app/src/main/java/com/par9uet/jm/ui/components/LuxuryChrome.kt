package com.par9uet.jm.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.ui.interaction.motionEnabled
import kotlin.math.roundToInt

/**
 * 上亮下暗的镜面发丝渐变边：替代生硬 1dp 纯色方框，营造暗夜黑曜石 / 玻璃器物边缘反光感。
 */
@Composable
fun specularRimBrush(
    accent: Color? = null,
    topAlphaDark: Float = 0.20f,
    bottomAlphaDark: Float = 0.04f,
): Brush {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return remember(isDark, accent, topAlphaDark, bottomAlphaDark) {
        if (isDark) {
            val topColor = accent?.copy(alpha = topAlphaDark + 0.08f) ?: Color.White.copy(alpha = topAlphaDark)
            val midColor = accent?.copy(alpha = bottomAlphaDark + 0.04f) ?: Color.White.copy(alpha = (topAlphaDark + bottomAlphaDark) * 0.38f)
            val bottomColor = Color.White.copy(alpha = bottomAlphaDark)
            Brush.verticalGradient(listOf(topColor, midColor, bottomColor))
        } else {
            val topColor = accent?.copy(alpha = 0.24f) ?: Color.Black.copy(alpha = 0.11f)
            val bottomColor = accent?.copy(alpha = 0.08f) ?: Color.Black.copy(alpha = 0.05f)
            Brush.verticalGradient(listOf(topColor, bottomColor))
        }
    }
}

private data class MeasuredTabSlot(val x: Float, val width: Float)

/**
 * 风格 A · 杂志编辑风主频道栏（左对齐大字排版 + 阻尼弹簧流光指示条）。
 * 无生硬贯穿底线，点击切换时指示条真实物理滑行并伴随字号/字重反差。
 */
@Composable
fun <T> KujiraEditorialChannelBar(
    items: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    itemSpacing: Dp = 18.dp,
    fontSizeSp: Float = 18.5f,
    barHeight: Dp = 42.dp,
    showIndicator: Boolean = false,
) {
    val hapticFeedback = LocalHapticFeedback.current
    val density = LocalDensity.current
    val motion = motionEnabled()
    val slots = remember { mutableStateMapOf<Int, MeasuredTabSlot>() }
    val selectedIndex = items.indexOf(selected).coerceAtLeast(0)
    val activeSlot = slots[selectedIndex]

    val indicatorX by animateFloatAsState(
        targetValue = activeSlot?.let { it.x + it.width * 0.22f } ?: 0f,
        animationSpec = if (motion) spring(dampingRatio = 0.76f, stiffness = 460f) else tween(0),
        label = "editorial-tab-x",
    )
    val indicatorWidthPx by animateFloatAsState(
        targetValue = activeSlot?.let { (it.width * 0.56f).coerceAtLeast(with(density) { 18.dp.toPx() }) } ?: 0f,
        animationSpec = if (motion) spring(dampingRatio = 0.76f, stiffness = 460f) else tween(0),
        label = "editorial-tab-w",
    )
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.tertiary
    val indicatorBrush = remember(primary, secondary) {
        Brush.horizontalGradient(
            listOf(
                primary.copy(alpha = 0.92f),
                primary,
                secondary.copy(alpha = 0.85f),
            )
        )
    }

    Box(
        modifier = modifier
            .height(barHeight)
            .padding(start = 4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxHeight(),
            horizontalArrangement = Arrangement.spacedBy(itemSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { index, item ->
                val isSelected = item == selected
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.36f)
                    },
                    animationSpec = tween(durationMillis = if (motion) 180 else 0),
                    label = "editorial-tab-color-$index",
                )
                val textScale by animateFloatAsState(
                    targetValue = if (isSelected) 1.0f else 0.84f,
                    animationSpec = if (motion) spring(dampingRatio = 0.78f, stiffness = 500f) else tween(0),
                    label = "editorial-tab-scale-$index",
                )
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .onGloballyPositioned { coords ->
                            val pos = coords.positionInParent()
                            val w = coords.size.width.toFloat()
                            if (w > 0f) {
                                val next = MeasuredTabSlot(pos.x, w)
                                if (slots[index] != next) slots[index] = next
                            }
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            if (!isSelected) {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(item)
                            }
                        }
                        .padding(horizontal = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = labelOf(item),
                        color = textColor,
                        fontSize = fontSizeSp.sp,
                        letterSpacing = (-0.3).sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier
                            .padding(bottom = if (showIndicator) 4.dp else 0.dp)
                            .graphicsLayer {
                                scaleX = textScale
                                scaleY = textScale
                            },
                    )
                }
            }
        }

        if (showIndicator && activeSlot != null && indicatorWidthPx > 1f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(bottom = 3.dp)
                    .offset { IntOffset(indicatorX.roundToInt(), 0) }
                    .width(with(density) { indicatorWidthPx.toDp() })
                    .height(2.5.dp)
                    .clip(CircleShape)
                    .background(indicatorBrush),
            )
        }
    }
}

/**
 * 方向 3 · 纯排版无框子筛选行（零胶囊底色、零描边）：
 * 仅以明暗对比与字重区分选中态，视觉零负担。
 */
@Composable
fun <T> KujiraSlidingPillGroup(
    items: List<T>,
    selected: T?,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hapticFeedback = LocalHapticFeedback.current
    val motion = motionEnabled()

    Row(
        modifier = modifier.height(28.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { index, item ->
            val isSelected = item == selected
            val fgColor by animateColorAsState(
                targetValue = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.40f)
                },
                animationSpec = tween(durationMillis = if (motion) 150 else 0),
                label = "borderless-sub-fg-$index",
            )
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        if (!isSelected) {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(item)
                        }
                    }
                    .padding(horizontal = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = labelOf(item),
                    color = fgColor,
                    fontSize = 13.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/**
 * 方向 3 · 无框纯文字子筛选项（排行 6 榜、分类 9 类、收藏文件夹条）：
 * 彻底告别圆胶囊包裹，极简明暗排版反差。
 */
@Composable
fun KujiraSoftFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hapticFeedback = LocalHapticFeedback.current
    val motion = motionEnabled()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && motion) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.74f, stiffness = 560f),
        label = "soft-pill-scale",
    )
    val fgColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.40f)
        },
        animationSpec = tween(durationMillis = if (motion) 150 else 0),
        label = "soft-pill-fg",
    )

    Box(
        modifier = modifier
            .height(28.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
            ) {
                if (!selected) {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
            }
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fgColor,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

/**
 * 方向 3 · 无框极简下拉文字触发器（零胶囊外壳、零描边，展开时微箭头平滑旋转 180°）。
 */
@Composable
fun KujiraGlassTriggerPill(
    label: String,
    leadingIcon: ImageVector,
    active: Boolean,
    expanded: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    maxLabelWidth: Dp = Dp.Unspecified,
) {
    val hapticFeedback = LocalHapticFeedback.current
    val motion = motionEnabled()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && motion) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 560f),
        label = "trigger-pill-scale",
    )
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = if (motion) spring(dampingRatio = 0.8f, stiffness = 460f) else tween(0),
        label = "trigger-chevron-rot",
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            active -> MaterialTheme.colorScheme.primary
            expanded -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.90f)
            else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.50f)
        },
        animationSpec = tween(durationMillis = if (motion) 150 else 0),
        label = "trigger-pill-fg",
    )

    Row(
        modifier = modifier
            .height(28.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
            ) {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            modifier = if (maxLabelWidth != Dp.Unspecified) Modifier.widthIn(max = maxLabelWidth) else Modifier,
            color = contentColor,
            fontSize = 13.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = contentDescription,
            tint = contentColor.copy(alpha = 0.78f),
            modifier = Modifier
                .size(15.dp)
                .graphicsLayer { rotationZ = chevronRotation },
        )
    }
}

/**
 * 真·透明羽化边缘横向滚动行（Offscreen DstIn 遮罩）：
 * 不依赖纯色遮盖，无论底层是暗色背景还是毛玻璃都自然渐隐，绝无色块接缝。
 */
@Composable
fun KujiraAlphaFadingHorizontalRow(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(4.dp),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    leftFadeWidth: Dp = 18.dp,
    rightFadeWidth: Dp = 28.dp,
    content: LazyListScope.() -> Unit,
) {
    val canScrollBackward by remember(listState) {
        derivedStateOf { listState.canScrollBackward }
    }
    val canScrollForward by remember(listState) {
        derivedStateOf { listState.canScrollForward }
    }
    val leftFadeAlpha by animateFloatAsState(
        targetValue = if (canScrollBackward) 1f else 0f,
        animationSpec = tween(durationMillis = 160),
        label = "alpha-fade-left",
    )
    val rightFadeAlpha by animateFloatAsState(
        targetValue = if (canScrollForward) 1f else 0f,
        animationSpec = tween(durationMillis = 160),
        label = "alpha-fade-right",
    )

    LazyRow(
        state = listState,
        modifier = modifier
            .height(30.dp)
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithContent {
                drawContent()
                val leftPx = leftFadeWidth.toPx()
                val rightPx = rightFadeWidth.toPx()
                if (leftFadeAlpha > 0.01f && leftPx > 0f) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Black.copy(alpha = 1f - leftFadeAlpha), Color.Black),
                            startX = 0f,
                            endX = leftPx,
                        ),
                        topLeft = Offset.Zero,
                        size = Size(leftPx, size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
                if (rightFadeAlpha > 0.01f && rightPx > 0f) {
                    val startX = (size.width - rightPx).coerceAtLeast(0f)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Black, Color.Black.copy(alpha = 1f - rightFadeAlpha)),
                            startX = startX,
                            endX = size.width,
                        ),
                        topLeft = Offset(startX, 0f),
                        size = Size(size.width - startX, size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
            },
        horizontalArrangement = horizontalArrangement,
        contentPadding = contentPadding,
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}
