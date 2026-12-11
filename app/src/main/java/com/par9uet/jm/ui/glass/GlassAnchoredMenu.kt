package com.par9uet.jm.ui.glass

import com.par9uet.jm.ui.navigation.HierarchicalBackHandler
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateInt
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal enum class GlassMenuAlignment {
    START,
    CENTER,
    END,
}

@Stable
internal class GlassAnchoredMenuState {
    var expanded by mutableStateOf(false)
        private set
    var anchorBounds by mutableStateOf<Rect?>(null)
        private set

    fun open() {
        if (anchorBounds != null) expanded = true
    }

    fun dismiss() {
        expanded = false
    }

    fun updateAnchor(bounds: Rect) {
        anchorBounds = bounds
    }
}

@Composable
internal fun rememberGlassAnchoredMenuState(): GlassAnchoredMenuState =
    remember { GlassAnchoredMenuState() }

internal fun Modifier.glassMenuAnchor(state: GlassAnchoredMenuState): Modifier =
    onGloballyPositioned { state.updateAnchor(it.boundsInRoot()) }

internal fun calculateGlassMenuPosition(
    anchorBounds: Rect,
    rootSize: IntSize,
    menuSize: IntSize,
    marginPx: Int,
    gapPx: Int,
    alignment: GlassMenuAlignment,
): IntOffset {
    val preferredX = when (alignment) {
        GlassMenuAlignment.START -> anchorBounds.left
        GlassMenuAlignment.CENTER -> anchorBounds.center.x - menuSize.width / 2f
        GlassMenuAlignment.END -> anchorBounds.right - menuSize.width
    }.roundToInt()
    val maxX = (rootSize.width - menuSize.width - marginPx).coerceAtLeast(marginPx)
    val x = preferredX.coerceIn(marginPx, maxX)

    val below = anchorBounds.bottom.roundToInt() + gapPx
    val above = anchorBounds.top.roundToInt() - gapPx - menuSize.height
    val maxY = (rootSize.height - menuSize.height - marginPx).coerceAtLeast(marginPx)
    val y = when {
        below + menuSize.height <= rootSize.height - marginPx -> below
        above >= marginPx -> above
        else -> below.coerceIn(marginPx, maxY)
    }
    return IntOffset(x, y)
}

/** A real in-host glass menu; no Popup/window is created. */
@Composable
internal fun GlassAnchoredMenu(
    state: GlassAnchoredMenuState,
    surfaceId: String,
    modifier: Modifier = Modifier,
    alignment: GlassMenuAlignment = GlassMenuAlignment.START,
    width: Dp = 240.dp,
    menuMaxHeight: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val anchorBounds = state.anchorBounds ?: return
    val visibleState = remember {
        MutableTransitionState(initialState = false)
    }
    visibleState.targetState = state.expanded
    val visibleTransition = rememberTransition(
        transitionState = visibleState,
        label = "glass-menu-visible",
    )
    val density = LocalDensity.current
    val slidePx = with(density) { 6.dp.roundToPx() }
    val surfaceAlpha by visibleTransition.animateFloat(
        transitionSpec = { tween(if (targetState) 170 else 130) },
        label = "glass-menu-alpha",
    ) { if (it) 1f else 0f }
    val surfaceScale by visibleTransition.animateFloat(
        transitionSpec = {
            if (targetState) {
                spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium)
            } else {
                tween(130)
            }
        },
        label = "glass-menu-scale",
    ) { if (it) 1f else 0.94f }
    val slideOffset by visibleTransition.animateInt(
        transitionSpec = {
            if (targetState) {
                spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium)
            } else {
                tween(130)
            }
        },
        label = "glass-menu-slide",
    ) { if (it) 0 else -slidePx }
    if (!visibleTransition.isRunning && !visibleState.currentState) return

    HierarchicalBackHandler(onBack = state::dismiss)

    var containerOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { containerBounds ->
                containerOriginInRoot = containerBounds.positionInRoot()
            },
    ) {
        val rootSize = with(density) { IntSize(maxWidth.roundToPx(), maxHeight.roundToPx()) }
        val widthPx = with(density) { width.roundToPx() }
        val maxHeightPx = with(density) { menuMaxHeight.roundToPx() }
        val marginPx = with(density) { 8.dp.roundToPx() }
        val gapPx = with(density) { 6.dp.roundToPx() }
        // Anchor 用 boundsInRoot（整窗坐标）；菜单容器可能只占窗口一部分
        // （例如被其它 chrome 包在内容区）。先转成容器本地坐标再定位。
        val localAnchor = anchorBounds.translate(
            -containerOriginInRoot.x,
            -containerOriginInRoot.y,
        )
        var measuredMenuSize by remember { mutableStateOf(IntSize.Zero) }
        val position = calculateGlassMenuPosition(
            anchorBounds = localAnchor,
            rootSize = rootSize,
            menuSize = measuredMenuSize.takeIf { it.width > 0 && it.height > 0 }
                ?: IntSize(widthPx, maxHeightPx),
            marginPx = marginPx,
            gapPx = gapPx,
            alignment = alignment,
        )
        val outsideInteraction = remember { MutableInteractionSource() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = outsideInteraction,
                    indication = null,
                    onClick = state::dismiss,
                ),
        )
        // 方向 3 · 极简纯黑浮层菜单：告别模糊毛玻璃大圆团，改用 10dp 利落暗夜实底 + 极细 0.5dp 发丝线。
        val resolvedAlpha = surfaceAlpha * if (measuredMenuSize == IntSize.Zero) 0f else 1f
        Surface(
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset { IntOffset(position.x, position.y + slideOffset) }
                .width(width)
                .heightIn(max = menuMaxHeight)
                .onSizeChanged { measuredMenuSize = it }
                .graphicsLayer {
                    alpha = resolvedAlpha
                    scaleX = surfaceScale
                    scaleY = surfaceScale
                    transformOrigin = TransformOrigin(0.5f, 0f)
                },
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            shadowElevation = 12.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(5.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun GlassMenuItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    selected: Boolean = false,
) {
    val hapticFeedback = LocalHapticFeedback.current
    val itemBg = if (selected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    } else {
        Color.Transparent
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(itemBg)
            .clickable {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                modifier = Modifier.size(19.dp),
                tint = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                },
            )
            Spacer(Modifier.size(10.dp))
        }
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.94f)
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (selected) {
            Spacer(Modifier.size(8.dp))
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "已选择",
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
internal fun GlassMenuDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
    )
}
