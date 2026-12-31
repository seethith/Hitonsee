package com.par9uet.jm.ui.screens.tabScreen

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.par9uet.jm.R
import com.par9uet.jm.ui.glass.GlassStyle
import com.par9uet.jm.ui.navigation.MainTab

@Composable
fun BottomNavigationBarComponent(
    selectedTab: MainTab,
    onTabSelected: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
    navigationBarInset: androidx.compose.ui.unit.Dp = 0.dp,
    pagerPosition: Float? = null,
) {
    PrimaryGlassBottomBar(
        selectedTab = selectedTab,
        onTabSelected = onTabSelected,
        modifier = modifier,
        navigationBarInset = navigationBarInset,
        pagerPosition = pagerPosition,
    )
}

@Composable
fun PrimaryGlassBottomBar(
    selectedTab: MainTab,
    onTabSelected: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
    style: GlassStyle = GlassStyle.Default,
    navigationBarInset: androidx.compose.ui.unit.Dp = 0.dp,
    pagerPosition: Float? = null,
) {
    // 丝绸级 8 段非线性 S 曲线底部羽化：彻底消除硬黑横带折痕，封面自然溶入纯黑
    val hapticFeedback = LocalHapticFeedback.current
    val bgColor = MaterialTheme.colorScheme.background
    val featherBrush = remember(bgColor) {
        Brush.verticalGradient(
            0.00f to Color.Transparent,
            0.16f to bgColor.copy(alpha = 0.03f),
            0.32f to bgColor.copy(alpha = 0.11f),
            0.48f to bgColor.copy(alpha = 0.27f),
            0.64f to bgColor.copy(alpha = 0.52f),
            0.78f to bgColor.copy(alpha = 0.78f),
            0.90f to bgColor.copy(alpha = 0.94f),
            1.00f to bgColor,
        )
    }
    val barHeight = 52.dp
    val featherHeadroom = 36.dp
    val animatedIndex by animateFloatAsState(
        targetValue = selectedTab.index.toFloat(),
        animationSpec = tween(
            durationMillis = 260,
            easing = FastOutSlowInEasing,
        ),
        label = "borderless-selected-tab",
    )
    val livePosition = (pagerPosition ?: animatedIndex)
        .coerceIn(0f, MainTab.ordered.lastIndex.toFloat())
    val travelFraction = livePosition - livePosition.toInt().toFloat()
    val dotStretchX = 1f + 0.85f * sin(travelFraction * PI).toFloat()

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(barHeight + featherHeadroom + navigationBarInset)
            .background(featherBrush)
            .padding(top = featherHeadroom, bottom = navigationBarInset),
        contentAlignment = Alignment.BottomCenter,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .width(268.dp)
                .height(barHeight),
        ) {
            val itemWidth = maxWidth / MainTab.ordered.size
            val dotWidth = 5.dp

            Row(modifier = Modifier.fillMaxSize()) {
                MainTab.ordered.forEach { tab ->
                    val isSelected = tab == selectedTab
                    val proximity = (1f - abs(livePosition - tab.index.toFloat())).coerceIn(0f, 1f)
                    val contentColor = lerp(
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.36f),
                        MaterialTheme.colorScheme.onSurface,
                        proximity,
                    )
                    val iconScale = 0.94f + 0.08f * proximity
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Tab,
                                onClick = {
                                    if (!isSelected) {
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    onTabSelected(tab)
                                },
                            )
                            .semantics(mergeDescendants = true) {
                                contentDescription = tab.navigationLabel
                                selected = isSelected
                                role = Role.Tab
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(bottom = 8.dp)
                                .graphicsLayer {
                                    scaleX = iconScale
                                    scaleY = iconScale
                                },
                        ) {
                            MainTabIcon(
                                tab = tab,
                                contentDescription = null,
                                tint = contentColor,
                            )
                        }
                    }
                }
            }

            // 跟随 Pager 实时滑行并微拉伸的单色光学纯白点睛光点
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(bottom = 8.dp)
                    .offset {
                        val centerOffsetPx = (itemWidth * (livePosition + 0.5f) - dotWidth / 2f).roundToPx()
                        IntOffset(x = centerOffsetPx, y = 0)
                    }
                    .size(dotWidth)
                    .graphicsLayer { scaleX = dotStretchX }
                    .clip(CircleShape)
                    .background(Color(0xFFF2F0EB)),
            )
        }
    }
}

/** 平板左侧悬浮导航按钮几何。 */
internal object TabletFloatingNavDefaults {
    val width = 72.dp
    val outerMargin = 12.dp
    val itemHeight = 64.dp

    /** 设置一级页横屏双侧留白；竖屏仅在显示悬浮导航时用于左侧避让。 */
    val settingsHorizontalInset: Dp = width + outerMargin + 12.dp
}

/**
 * 平板左侧悬浮玻璃导航：与手机底栏同一套高斯模糊表面，三入口垂直居中。
 * 必须画在 `GlassCaptureHost` 的 overlay 内，否则会退化成纯色。
 */
@Composable
fun TabletFloatingNavigationButtons(
    selectedTab: MainTab,
    onTabSelected: (MainTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.width(TabletFloatingNavDefaults.width),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            MainTab.ordered.forEach { tab ->
                val isSelected = tab == selectedTab
                val contentColor = if (isSelected) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.42f)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(TabletFloatingNavDefaults.itemHeight)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (isSelected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                            } else {
                                Color.Transparent
                            },
                        )
                        .clickable(
                            role = Role.Tab,
                            onClick = { onTabSelected(tab) },
                        )
                        .semantics(mergeDescendants = true) {
                            contentDescription = tab.navigationLabel
                            selected = isSelected
                            role = Role.Tab
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        MainTabIcon(
                            tab = tab,
                            contentDescription = null,
                            tint = contentColor,
                        )
                        Text(
                            text = tab.navigationLabel,
                            color = contentColor,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MainTabIcon(
    tab: MainTab,
    contentDescription: String? = tab.navigationLabel,
    tint: Color? = null,
) {
    val resolvedTint = tint ?: LocalContentColor.current
    when (tab) {
        MainTab.Home -> Icon(
            painter = painterResource(R.drawable.home_icon),
            contentDescription = contentDescription,
            tint = resolvedTint,
        )
        MainTab.Collect -> Icon(
            imageVector = Icons.Filled.Bookmark,
            contentDescription = contentDescription,
            tint = resolvedTint,
        )
        MainTab.Settings -> Icon(
            painter = painterResource(R.drawable.person_icon),
            contentDescription = contentDescription,
            tint = resolvedTint,
        )
    }
}
