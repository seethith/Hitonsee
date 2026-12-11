package com.par9uet.jm.ui.screens.readScreen

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.data.models.ComicChapter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val ReaderHudContentColor = Color.White.copy(alpha = 0.90f)
private val ReaderHudSecondaryColor = Color.White.copy(alpha = 0.60f)
private val ReaderHudLightContentColor = Color(0xFF1A1C22).copy(alpha = 0.86f)
private val ReaderHudLightSecondaryColor = Color(0xFF1A1C22).copy(alpha = 0.50f)
private val ReaderHudTextStyle = TextStyle(
    fontSize = 11.sp,
    lineHeight = 14.sp,
    fontWeight = FontWeight.Medium,
    fontFeatureSettings = "tnum",
    shadow = Shadow(
        color = Color.Black.copy(alpha = 0.88f),
        offset = Offset(0f, 1f),
        blurRadius = 4f,
    ),
)
private val ReaderHudLightTextStyle = TextStyle(
    fontSize = 11.sp,
    lineHeight = 14.sp,
    fontWeight = FontWeight.Medium,
    fontFeatureSettings = "tnum",
    shadow = Shadow(
        color = Color.White.copy(alpha = 0.92f),
        offset = Offset(0f, 0.5f),
        blurRadius = 3f,
    ),
)

@Immutable
internal data class ReaderSystemStatus(
    val timeText: String,
    val batteryPercent: Int?,
    val isCharging: Boolean,
)

internal fun resolveReaderChapterLabel(
    chapters: List<ComicChapter>,
    chapterIndex: Int,
    fallbackTitle: String?,
): String {
    if (chapterIndex in chapters.indices) {
        val name = chapters[chapterIndex].name.trim()
        return name.ifEmpty { "第${chapterIndex + 1}话" }
    }
    return fallbackTitle?.trim().orEmpty()
}

internal fun formatReaderProgressText(
    chapterLabel: String,
    currentPageIndex: Int,
    totalPages: Int,
): String {
    if (totalPages <= 0) return ""
    val page = (currentPageIndex + 1).coerceIn(1, totalPages)
    val pagePart = "$page/$totalPages"
    val cleanLabel = chapterLabel.trim()
    return if (cleanLabel.isNotEmpty()) "$cleanLabel · $pagePart" else pagePart
}

internal fun computeBatteryPercent(level: Int, scale: Int): Int? {
    if (level < 0 || scale <= 0) return null
    return ((level * 100f) / scale).toInt().coerceIn(0, 100)
}

internal fun formatReaderBatteryText(
    levelPercent: Int?,
    isCharging: Boolean,
): String {
    val percent = levelPercent?.coerceIn(0, 100) ?: return ""
    return if (isCharging) "⚡$percent%" else "$percent%"
}

private fun formatCurrentTime(nowMillis: Long = System.currentTimeMillis()): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(nowMillis))

private fun extractBatteryStatus(intent: Intent?): Pair<Int?, Boolean> {
    if (intent == null) return null to false
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
    val percent = computeBatteryPercent(level, scale)
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
        (status == BatteryManager.BATTERY_STATUS_FULL && plugged != 0)
    return percent to charging
}

@Composable
private fun rememberReaderSystemStatus(): ReaderSystemStatus {
    val context = LocalContext.current
    var status by remember(context) {
        val stickyBattery = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val (percent, charging) = extractBatteryStatus(stickyBattery)
        mutableStateOf(
            ReaderSystemStatus(
                timeText = formatCurrentTime(),
                batteryPercent = percent,
                isCharging = charging,
            )
        )
    }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_TIME_TICK,
                    Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_TIMEZONE_CHANGED,
                    -> {
                        status = status.copy(timeText = formatCurrentTime())
                    }

                    Intent.ACTION_BATTERY_CHANGED -> {
                        val (percent, charging) = extractBatteryStatus(intent)
                        status = status.copy(
                            batteryPercent = percent,
                            isCharging = charging,
                        )
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        val sticky = runCatching { context.registerReceiver(receiver, filter) }.getOrNull()
        if (sticky != null && sticky.action == Intent.ACTION_BATTERY_CHANGED) {
            val (percent, charging) = extractBatteryStatus(sticky)
            status = status.copy(
                timeText = formatCurrentTime(),
                batteryPercent = percent,
                isCharging = charging,
            )
        }
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    return status
}

/**
 * 阅读器迷你状态浮标：工具栏收起时常驻，不拦截点击手势。
 * - 左下角：当前章节信息 + `已读/总页数`
 * - 右上角：系统时间 + 设备电量
 */
@Composable
internal fun ReaderMiniStatusOverlay(
    visible: Boolean,
    chapterLabel: String,
    currentPageIndex: Int,
    totalPages: Int,
    isLightBackground: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (totalPages <= 0) return
    val systemStatus = rememberReaderSystemStatus()
    val pageText = remember(currentPageIndex, totalPages) {
        val page = (currentPageIndex + 1).coerceIn(1, totalPages)
        "$page/$totalPages"
    }
    val cleanChapterLabel = remember(chapterLabel) { chapterLabel.trim() }
    val batteryText = remember(systemStatus.batteryPercent, systemStatus.isCharging) {
        formatReaderBatteryText(systemStatus.batteryPercent, systemStatus.isCharging)
    }
    val hudStyle = if (isLightBackground) ReaderHudLightTextStyle else ReaderHudTextStyle
    val primaryColor = if (isLightBackground) ReaderHudLightContentColor else ReaderHudContentColor
    val secondaryColor = if (isLightBackground) ReaderHudLightSecondaryColor else ReaderHudSecondaryColor
    val chargingColor = if (isLightBackground) Color(0xFF1F7A38) else Color(0xFF9BE7A8)
    val lowBatteryColor = if (isLightBackground) Color(0xFFC62828) else Color(0xFFFF8A80)

    AnimatedVisibility(
        visible = visible,
        modifier = modifier.fillMaxSize(),
        enter = fadeIn(animationSpec = tween(durationMillis = 210, delayMillis = 60)),
        exit = fadeOut(animationSpec = tween(durationMillis = 90)),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
        ) {
            val bottomPillMaxWidth = maxWidth * 0.5f

            // 右上角：无框极简系统时间 + 电量（纯白背景自动切换深色字）
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 8.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = systemStatus.timeText,
                    style = hudStyle,
                    color = primaryColor,
                    maxLines = 1,
                )
                if (batteryText.isNotEmpty()) {
                    Text(
                        text = batteryText,
                        style = hudStyle,
                        color = if (systemStatus.isCharging) {
                            chargingColor
                        } else if ((systemStatus.batteryPercent ?: 100) <= 15) {
                            lowBatteryColor
                        } else {
                            primaryColor
                        },
                        maxLines = 1,
                    )
                }
            }

            // 左下角：无框极简章节/漫画名 + 页码进度（整条 <= 屏宽 50%，文字超长省略，页码永不省略）
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .navigationBarsPadding()
                    .padding(bottom = 8.dp, start = 2.dp)
                    .widthIn(max = bottomPillMaxWidth),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (cleanChapterLabel.isNotEmpty()) {
                    Text(
                        text = cleanChapterLabel,
                        modifier = Modifier.weight(1f, fill = false),
                        style = hudStyle,
                        color = primaryColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "·",
                        style = hudStyle,
                        color = secondaryColor,
                        maxLines = 1,
                    )
                }
                Text(
                    text = pageText,
                    style = hudStyle,
                    color = primaryColor,
                    maxLines = 1,
                )
            }
        }
    }
}
