package com.par9uet.jm.ui.screens.readScreen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.core.AppHaptics
import com.par9uet.jm.data.models.READER_BG_BLACK
import com.par9uet.jm.data.models.READER_BG_GRAY
import com.par9uet.jm.data.models.READER_BG_WHITE
import com.par9uet.jm.data.models.READER_ORIENTATION_AUTO
import com.par9uet.jm.data.models.READER_ORIENTATION_LANDSCAPE
import com.par9uet.jm.data.models.READER_ORIENTATION_PORTRAIT
import com.par9uet.jm.data.models.READ_MODE_PAGE
import com.par9uet.jm.data.models.READ_MODE_RTL
import com.par9uet.jm.data.models.READ_MODE_SCROLL
import com.par9uet.jm.storage.ReaderDisplaySettings
import com.par9uet.jm.ui.components.MotionIconButton as IconButton
import com.par9uet.jm.ui.glass.tabletModalWidth
import com.par9uet.jm.ui.interaction.rememberFavoritePulse
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 方向 3 · 阅读器纯黑无界羽化顶栏：返回 + 书名/章节 + 收藏 + 缓存（零毛玻璃胶囊外壳）。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ReaderTopBar(
    title: String,
    subtitle: String?,
    isCollected: Boolean,
    showOnlineActions: Boolean,
    favoriteEnabled: Boolean,
    surfaceAlpha: Float = 1f,
    onBack: () -> Unit,
    onToggleCollect: () -> Unit,
    onLongClickCollect: () -> Unit = {},
    onCache: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val favoritePulse = rememberFavoritePulse()
    val hapticFeedback = LocalHapticFeedback.current
    // 丝绸 8 段非线性顶栏渐变：在白底漫画页上自然溶出，彻底消除生硬灰黑断层
    val topFeather = remember {
        Brush.verticalGradient(
            0.00f to Color.Black.copy(alpha = 0.92f),
            0.22f to Color.Black.copy(alpha = 0.86f),
            0.44f to Color.Black.copy(alpha = 0.72f),
            0.62f to Color.Black.copy(alpha = 0.50f),
            0.76f to Color.Black.copy(alpha = 0.28f),
            0.88f to Color.Black.copy(alpha = 0.11f),
            0.96f to Color.Black.copy(alpha = 0.03f),
            1.00f to Color.Transparent,
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .alpha(surfaceAlpha.coerceIn(0f, 1f))
            .background(topFeather)
            .statusBarsPadding()
            .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回",
                    tint = Color.White.copy(alpha = 0.92f),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = title.ifBlank { "阅读" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White.copy(alpha = 0.95f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank() && subtitle != title) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.56f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (showOnlineActions) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .combinedClickable(
                            enabled = favoriteEnabled,
                            role = Role.Button,
                            onClick = {
                                favoritePulse.trigger()
                                onToggleCollect()
                            },
                            onLongClick = {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLongClickCollect()
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isCollected) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = if (isCollected) "已收藏" else "收藏",
                        tint = if (!favoriteEnabled) {
                            Color.White.copy(alpha = 0.35f)
                        } else if (isCollected) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            Color.White.copy(alpha = 0.86f)
                        },
                        modifier = Modifier.graphicsLayer {
                            scaleX = favoritePulse.scale
                            scaleY = favoritePulse.scale
                        },
                    )
                }
                IconButton(onClick = onCache) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = "下载",
                        tint = Color.White.copy(alpha = 0.86f),
                    )
                }
            }
        }
    }
}

/**
 * 极简单页「阅读设置」底部抽屉：整合阅读模式、屏幕方向、亮度压暗、背景色、交互开关与宽度。
 * 采用零嵌套滚动树内抽屉，开合顺滑、零跳动。
 */
@Composable
internal fun ReaderSettingsSheet(
    settings: ReaderDisplaySettings,
    prefetchCount: Int,
    onReadModeSelected: (String) -> Unit,
    onOrientationSelected: (String) -> Unit,
    onBrightnessChanged: (enabled: Boolean, value: Int) -> Unit,
    onBackgroundSelected: (String) -> Unit,
    onTapTurnChanged: (Boolean) -> Unit,
    onVolumeKeyTurnChanged: (Boolean) -> Unit,
    onShowStatusHudChanged: (Boolean) -> Unit,
    onShowPageGapChanged: (Boolean) -> Unit,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    onWidthPercentChanged: (Int) -> Unit,
    onPrefetchCountChanged: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val entryProgress = remember { Animatable(0f) }
    var sheetHeightPx by remember { mutableStateOf(0f) }
    var dismissing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        entryProgress.animateTo(1f, spring(dampingRatio = 0.86f, stiffness = 460f))
    }

    fun animateDismiss() {
        if (dismissing) return
        dismissing = true
        scope.launch {
            entryProgress.animateTo(0f, tween(durationMillis = 160, easing = FastOutSlowInEasing))
            onDismiss()
        }
    }

    BackHandler(onBack = ::animateDismiss)

    val sheetMaxWidth = tabletModalWidth()
    val normalizedMode = when (settings.readMode) {
        READ_MODE_SCROLL -> READ_MODE_SCROLL
        READ_MODE_RTL -> READ_MODE_RTL
        else -> READ_MODE_PAGE
    }
    val brightnessLabel = when {
        !settings.customBrightnessEnabled -> "跟随系统"
        settings.brightness < 0 -> "夜间压暗 ${-settings.brightness}%"
        settings.brightness == 0 -> "系统最低"
        else -> "亮度 ${settings.brightness}%"
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f * entryProgress.value))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = ::animateDismiss,
                ),
        )
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .then(if (sheetMaxWidth != null) Modifier.widthIn(max = sheetMaxWidth) else Modifier)
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .onSizeChanged { sheetHeightPx = it.height.toFloat() }
                .graphicsLayer {
                    val offset = if (sheetHeightPx > 0f) (1f - entryProgress.value) * sheetHeightPx else 0f
                    translationY = offset.coerceAtLeast(0f)
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 10.dp, top = 12.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "阅读设置",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    IconButton(onClick = ::animateDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭阅读设置")
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // 1. 阅读模式（条漫 / 日漫右→左 / 页漫左→右）
                    ReaderSegmentedSettingRow(
                        label = "阅读模式",
                        options = listOf(
                            READ_MODE_SCROLL to "条漫",
                            READ_MODE_RTL to "日漫右→左",
                            READ_MODE_PAGE to "页漫左→右",
                        ),
                        selected = normalizedMode,
                        onSelect = onReadModeSelected,
                    )

                    // 2. 屏幕方向（自动 / 竖屏 / 横屏）
                    ReaderSegmentedSettingRow(
                        label = "屏幕方向",
                        options = listOf(
                            READER_ORIENTATION_AUTO to "自动",
                            READER_ORIENTATION_PORTRAIT to "竖屏",
                            READER_ORIENTATION_LANDSCAPE to "横屏",
                        ),
                        selected = settings.orientation,
                        onSelect = onOrientationSelected,
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    // 3. 自定义亮度 + 夜间压暗
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Brightness6,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "自定义亮度",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = brightnessLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Switch(
                                checked = settings.customBrightnessEnabled,
                                onCheckedChange = { enabled ->
                                    onBrightnessChanged(enabled, settings.brightness)
                                },
                            )
                        }
                        if (settings.customBrightnessEnabled) {
                            Slider(
                                value = settings.brightness.toFloat(),
                                onValueChange = { onBrightnessChanged(true, it.roundToInt()) },
                                valueRange = -75f..100f,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("夜间压暗", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("最亮", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    // 4. 背景颜色
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "背景颜色",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ReaderBackgroundSwatch(
                                label = "纯黑",
                                swatchColor = Color.Black,
                                labelOnLight = false,
                                selected = settings.background == READER_BG_BLACK,
                                onClick = { onBackgroundSelected(READER_BG_BLACK) },
                            )
                            ReaderBackgroundSwatch(
                                label = "深灰",
                                swatchColor = Color(0xFF23262E),
                                labelOnLight = false,
                                selected = settings.background == READER_BG_GRAY,
                                onClick = { onBackgroundSelected(READER_BG_GRAY) },
                            )
                            ReaderBackgroundSwatch(
                                label = "纯白",
                                swatchColor = Color(0xFFF5F5F5),
                                labelOnLight = true,
                                selected = settings.background == READER_BG_WHITE,
                                onClick = { onBackgroundSelected(READER_BG_WHITE) },
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    // 5. 高频阅读开关组
                    ReaderSettingSwitchRow(
                        title = "点击翻页",
                        subtitle = "关闭后单击屏幕任意位置仅呼出/隐藏菜单",
                        checked = settings.tapTurnEnabled,
                        onCheckedChange = onTapTurnChanged,
                    )
                    ReaderSettingSwitchRow(
                        title = "音量键翻页",
                        subtitle = "音量下键下一页，音量上键上一页",
                        checked = settings.volumeKeyTurnEnabled,
                        onCheckedChange = onVolumeKeyTurnChanged,
                    )
                    ReaderSettingSwitchRow(
                        title = "显示阅读信息",
                        subtitle = "阅读时在边角显示章节页码、时间与电量",
                        checked = settings.showStatusHud,
                        onCheckedChange = onShowStatusHudChanged,
                    )
                    ReaderSettingSwitchRow(
                        title = "图片间距",
                        subtitle = "条漫模式下在页与页之间保留细微间隔",
                        checked = settings.showPageGap,
                        onCheckedChange = onShowPageGapChanged,
                    )
                    ReaderSettingSwitchRow(
                        title = "保持屏幕常亮",
                        subtitle = "停留阅读时不自动息屏",
                        checked = settings.keepScreenOn,
                        onCheckedChange = onKeepScreenOnChanged,
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    // 6. 画面宽度（条漫模式）
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(
                                    text = "画面宽度",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = "条漫滚动模式下调整画面占屏宽度",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = "${settings.widthPercent}%",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Slider(
                            value = settings.widthPercent.toFloat(),
                            onValueChange = { onWidthPercentChanged((it / 5f).roundToInt() * 5) },
                            valueRange = 70f..100f,
                            steps = 5,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    // 7. 图片预加载张数（0 = 关闭，1..6 张）
                    val clampedPrefetch = prefetchCount.coerceIn(0, 6)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(
                                    text = "图片预加载",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = "提前加载后续页数，翻页更流畅",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = if (clampedPrefetch == 0) "关闭" else "$clampedPrefetch 张",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Slider(
                            value = clampedPrefetch.toFloat(),
                            onValueChange = { raw ->
                                val next = raw.roundToInt().coerceIn(0, 6)
                                if (next != clampedPrefetch) {
                                    AppHaptics.tick()
                                    onPrefetchCountChanged(next)
                                }
                            },
                            valueRange = 0f..6f,
                            steps = 5,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun ReaderSegmentedSettingRow(
    label: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { (id, text) ->
                val isSelected = id == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (isSelected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)
                            }
                        )
                        .border(
                            width = if (isSelected) 1.dp else 0.75.dp,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            },
                            shape = RoundedCornerShape(12.dp),
                        )
                        .clickable { onSelect(id) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = text,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReaderBackgroundSwatch(
    label: String,
    swatchColor: Color,
    labelOnLight: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    }
    Box(
        modifier = Modifier
            .height(30.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(swatchColor)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = borderColor,
                shape = RoundedCornerShape(10.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (labelOnLight) Color(0xFF1F2329) else Color(0xFFF0F2F7),
        )
    }
}

@Composable
private fun ReaderSettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}
