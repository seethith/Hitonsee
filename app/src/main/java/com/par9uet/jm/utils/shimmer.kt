package com.par9uet.jm.utils

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * 暗夜微流光骨架：低对比斜向光带平滑扫过，取代高反差频闪灰块。
 */
fun Modifier.shimmer(): Modifier = composed {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val progress = transition.animateFloat(
        initialValue = -0.6f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1550, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmerTranslate",
    )

    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val baseColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val highlightColor = if (isDark) {
        Color.White.copy(alpha = 0.08f)
    } else {
        Color.White.copy(alpha = 0.55f)
    }
    val sweepCenter = progress.value * 720f
    val beamHalfWidth = 220f
    val brush = Brush.linearGradient(
        colors = listOf(baseColor, highlightColor, baseColor),
        start = Offset(sweepCenter - beamHalfWidth, (sweepCenter - beamHalfWidth) * 0.55f),
        end = Offset(sweepCenter + beamHalfWidth, (sweepCenter + beamHalfWidth) * 0.55f),
    )

    background(baseColor).background(brush)
}
