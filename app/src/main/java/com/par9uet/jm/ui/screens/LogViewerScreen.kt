package com.par9uet.jm.ui.screens

import android.content.ClipData
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.core.AppHaptics
import com.par9uet.jm.ui.components.CommonScaffold
import com.par9uet.jm.ui.components.MotionCard as Card
import com.par9uet.jm.ui.components.MotionIconButton as IconButton
import com.par9uet.jm.utils.CrashLogRecorder
import com.par9uet.jm.utils.LogBuffer
import com.par9uet.jm.utils.LogEntry
import com.par9uet.jm.utils.LogExporter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val LongPressFlashMillis = 280L
private const val NewLogHighlightMillis = 1000L

private enum class LogFilterTab(val label: String) {
    CRASH_AND_EXIT("崩溃与退出"),
    ERRORS("仅错误"),
    ALL("全部"),
}

@Composable
fun LogViewerScreen() {
    val clipboard = LocalClipboard.current
    val clipboardScope = rememberCoroutineScope()
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val navigationBarInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }

    var selectedTab by remember { mutableStateOf(LogFilterTab.CRASH_AND_EXIT) }
    var logs by remember { mutableStateOf(LogBuffer.getLogs()) }
    val systemExits = remember(context) { CrashLogRecorder.readRecentSystemExits(context, limit = 8) }

    val crashLogs = remember(logs) {
        logs.filter { it.tag == "LastCrash" || it.tag == "LastExit" }
    }
    val errorLogs = remember(logs) {
        logs.filter { it.level == "E" }
    }
    val visibleLogs = remember(selectedTab, logs, crashLogs, errorLogs) {
        when (selectedTab) {
            LogFilterTab.CRASH_AND_EXIT -> crashLogs
            LogFilterTab.ERRORS -> errorLogs
            LogFilterTab.ALL -> logs
        }
    }

    var seenFrom by remember { mutableIntStateOf(logs.size) }
    var highlightedIndices by remember { mutableStateOf(emptySet<Int>()) }
    var highlightGeneration by remember { mutableIntStateOf(0) }

    fun markBottomSeenAndHighlight() {
        if (logs.size <= seenFrom) {
            seenFrom = logs.size
            return
        }
        val batch = (seenFrom until logs.size).toSet()
        seenFrom = logs.size
        highlightGeneration++
        val generation = highlightGeneration
        highlightedIndices = batch
        scope.launch {
            delay(NewLogHighlightMillis)
            if (highlightGeneration == generation) {
                highlightedIndices = emptySet()
            }
        }
    }

    fun scrollToBottom() {
        val lastIndex = visibleLogs.lastIndex
        if (lastIndex >= 0) {
            markBottomSeenAndHighlight()
            scope.launch { listState.animateScrollToItem(lastIndex) }
        }
    }

    fun buildCopyPayload(): String = buildString {
        if (selectedTab == LogFilterTab.CRASH_AND_EXIT) {
            if (systemExits.isNotEmpty()) {
                appendLine("=== 系统记录最近进程退出（Android ApplicationExitInfo）===")
                systemExits.forEachIndexed { i, text ->
                    appendLine("[${i + 1}] $text")
                }
                appendLine()
            }
            if (crashLogs.isNotEmpty()) {
                appendLine("=== 应用内崩溃 / 退出日志 ===")
                crashLogs.forEach { appendLine(it.formatted) }
            }
            if (isBlank()) {
                append("暂无崩溃或异常退出记录")
            }
        } else {
            val target = visibleLogs.takeLast(120)
            target.forEach { appendLine(it.formatted) }
        }
    }.trim()

    LaunchedEffect(Unit) {
        while (true) {
            delay(2000)
            val next = LogBuffer.getLogs()
            if (next.size < logs.size) {
                seenFrom = next.size
                highlightedIndices = emptySet()
            }
            logs = next
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            total to lastVisible
        }.collect { (total, lastVisible) ->
            if (total <= 0) return@collect
            if (lastVisible >= total - 1) {
                markBottomSeenAndHighlight()
            }
        }
    }

    CommonScaffold(
        title = "查看日志",
        actions = {
            IconButton(
                onClick = {
                    val payload = buildCopyPayload()
                    clipboardScope.launch {
                        val ok = runCatching {
                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("hitonsee_log", payload)))
                        }.isSuccess
                        if (ok) {
                            AppHaptics.success()
                            Toast.makeText(
                                context,
                                "已复制「${selectedTab.label}」内容到剪贴板",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                },
            ) {
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = "复制当前日志",
                )
            }
            IconButton(
                onClick = {
                    val snapshot = LogBuffer.getLogs()
                    if (snapshot.isEmpty() && systemExits.isEmpty()) {
                        Toast.makeText(context, "暂无日志可分享", Toast.LENGTH_SHORT).show()
                        return@IconButton
                    }
                    runCatching {
                        val intent = LogExporter.createShareIntent(context, snapshot)
                        context.startActivity(Intent.createChooser(intent, "分享 Hitonsee 日志"))
                    }.onFailure {
                        Toast.makeText(context, "分享失败：${it.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
                    }
                },
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = "分享日志",
                )
            }
            IconButton(
                onClick = {
                    val snapshot = LogBuffer.getLogs()
                    if (snapshot.isEmpty()) {
                        Toast.makeText(context, "暂无日志可导出", Toast.LENGTH_SHORT).show()
                        return@IconButton
                    }
                    val result = runCatching {
                        LogExporter.exportToPublicDownloads(context, snapshot)
                    }
                    val message = result.fold(
                        onSuccess = { "已保存到手机：$it" },
                        onFailure = { "导出失败：${it.message ?: "未知错误"}" },
                    )
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                },
            ) {
                Icon(
                    imageVector = Icons.Rounded.FileDownload,
                    contentDescription = "保存到下载目录",
                )
            }
        },
        overlayContent = {
            if (selectedTab != LogFilterTab.CRASH_AND_EXIT && visibleLogs.isNotEmpty()) {
                val interactionSource = remember { MutableInteractionSource() }
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = navigationBarInset + 16.dp)
                        .size(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    shadowElevation = 4.dp,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable(
                                interactionSource = interactionSource,
                                indication = null,
                                onClick = ::scrollToBottom,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "回到底部",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        },
    ) { topContentPadding, bottomContentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topContentPadding),
        ) {
            // 顶部三档筛选条：默认停在「崩溃与退出」，排障一眼直达
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    LogFilterTab.entries.forEach { tab ->
                        val active = selectedTab == tab
                        val count = when (tab) {
                            LogFilterTab.CRASH_AND_EXIT -> systemExits.size + crashLogs.size
                            LogFilterTab.ERRORS -> errorLogs.size
                            LogFilterTab.ALL -> logs.size
                        }
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { selectedTab = tab },
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            },
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (count > 0) "${tab.label} ($count)" else tab.label,
                                    fontSize = 12.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (active) {
                                        MaterialTheme.colorScheme.onSurface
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

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                state = listState,
                contentPadding = PaddingValues(
                    top = 4.dp,
                    bottom = bottomContentPadding + 72.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (selectedTab == LogFilterTab.CRASH_AND_EXIT) {
                    item(key = "exit_hint") {
                        Text(
                            text = "点右上角「复制」可直接发给开发者排障；「下载」会保存到手机 Download/Hitonsee/ 目录。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                    if (systemExits.isNotEmpty()) {
                        item(key = "system_exit_title") {
                            Text(
                                text = "系统内核记录（最近 ${systemExits.size} 次进程退出）",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                            )
                        }
                        itemsIndexed(systemExits, key = { i, _ -> "sys_exit_$i" }) { _, report ->
                            val isCrash = report.contains("CRASH") || report.contains("ANR") ||
                                report.contains("LOW_MEMORY") || report.contains("SIGNALED")
                            SystemExitCard(
                                report = report,
                                emphasized = isCrash,
                                onLongClickCopy = {
                                    clipboardScope.launch {
                                        if (runCatching {
                                                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("exit", report)))
                                            }.isSuccess
                                        ) {
                                            AppHaptics.success()
                                            Toast.makeText(context, "已复制该条退出记录", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                            )
                        }
                    }
                    if (crashLogs.isNotEmpty()) {
                        item(key = "app_crash_title") {
                            Text(
                                text = "应用内捕获崩溃 / 退出（${crashLogs.size}）",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                            )
                        }
                    }
                }

                if (visibleLogs.isEmpty() && (selectedTab != LogFilterTab.CRASH_AND_EXIT || systemExits.isEmpty())) {
                    item(key = "empty_logs") {
                        Text(
                            modifier = Modifier.padding(vertical = 32.dp),
                            text = when (selectedTab) {
                                LogFilterTab.CRASH_AND_EXIT -> "暂无崩溃或系统退出记录"
                                LogFilterTab.ERRORS -> "暂无错误日志"
                                LogFilterTab.ALL -> "暂无日志"
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                itemsIndexed(visibleLogs, key = { index, entry -> "${selectedTab.name}_${entry.seq}_$index" }) { index, entry ->
                    LogItem(
                        entry = entry,
                        highlighted = selectedTab == LogFilterTab.ALL && index in highlightedIndices,
                        onLongClickCopy = {
                            clipboardScope.launch {
                                val copied = runCatching {
                                    clipboard.setClipEntry(
                                        ClipEntry(ClipData.newPlainText("log", entry.formatted)),
                                    )
                                }.isSuccess
                                if (copied) {
                                    AppHaptics.success()
                                    Toast.makeText(context, "已复制该条日志", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SystemExitCard(
    report: String,
    emphasized: Boolean,
    onLongClickCopy: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (emphasized) {
                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.28f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = {}, onLongClick = onLongClickCopy),
    ) {
        Text(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            text = report,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = FontFamily.Monospace,
                lineHeight = 17.sp,
            ),
            color = if (emphasized) {
                MaterialTheme.colorScheme.onErrorContainer
            } else {
                MaterialTheme.colorScheme.onSurface
            },
        )
    }
}

@Composable
private fun LogItem(
    entry: LogEntry,
    highlighted: Boolean,
    onLongClickCopy: () -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    var flashPrimary by remember { mutableStateOf(false) }

    LaunchedEffect(flashPrimary) {
        if (flashPrimary) {
            delay(LongPressFlashMillis)
            flashPrimary = false
        }
    }

    val emphasized = flashPrimary || highlighted
    val defaultBg = when (entry.level) {
        "E" -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val defaultText = when (entry.level) {
        "E" -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val bgColor = if (emphasized) primary else defaultBg
    val textColor = if (emphasized) onPrimary else defaultText

    Card(
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = bgColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {},
                onLongClick = {
                    onLongClickCopy()
                    flashPrimary = true
                },
            ),
    ) {
        Text(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .horizontalScroll(rememberScrollState()),
            text = entry.formatted,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = FontFamily.Monospace,
            ),
            color = textColor,
        )
    }
}
