package com.par9uet.jm.ui.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal object AppGlassTopBarDefaults {
    val ContentHeight = 56.dp
}

/**
 * 方向 3 · 纯黑无界羽化顶栏：取代高噪声全宽毛玻璃顶栏，
 * 滚动内容从纯黑羽化渐变下自然隐去，把玻璃质感克制保留给弹层与阅读器控台。
 */
@Composable
internal fun AppGlassTopBar(
    surfaceId: String,
    statusBarInset: Dp,
    modifier: Modifier = Modifier,
    surfaceAlpha: Float = 1f,
    backdropAlpha: Float = surfaceAlpha,
    navigationIcon: @Composable RowScope.() -> Unit = {},
    title: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val bgColor = MaterialTheme.colorScheme.background
    val effectiveBackdropAlpha = backdropAlpha.coerceIn(0f, 1f)
    val featherBrush = remember(bgColor, effectiveBackdropAlpha) {
        Brush.verticalGradient(
            0.0f to bgColor.copy(alpha = (0.98f * effectiveBackdropAlpha).coerceIn(0f, 1f)),
            0.80f to bgColor.copy(alpha = (0.90f * effectiveBackdropAlpha).coerceIn(0f, 1f)),
            1.0f to Color.Transparent,
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(statusBarInset + AppGlassTopBarDefaults.ContentHeight)
            .background(featherBrush)
            .alpha(surfaceAlpha.coerceIn(0f, 1f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = statusBarInset, start = 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            navigationIcon()
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.CenterStart,
            ) {
                title()
            }
            actions()
        }
    }
}
