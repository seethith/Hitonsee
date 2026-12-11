package com.par9uet.jm.ui.screens.downloadScreen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.download.model.DownloadItemStatus
import com.par9uet.jm.ui.components.BackIconButton
import com.par9uet.jm.ui.components.CommonScaffold
import com.par9uet.jm.ui.components.MotionIconButton as IconButton
import com.par9uet.jm.ui.components.MotionTextButton as TextButton
import com.par9uet.jm.ui.glass.AppGlassTopBar
import com.par9uet.jm.ui.glass.ChromeMode
import com.par9uet.jm.ui.glass.GlassConfirmDialog
import com.par9uet.jm.ui.glass.GlassTopBarModeTransition
import com.par9uet.jm.ui.navigation.HierarchicalBackHandler
import com.par9uet.jm.ui.navigation.LocalMainNavController
import com.par9uet.jm.ui.viewModel.DownloadViewModel
import org.koin.compose.viewmodel.koinActivityViewModel

@Composable
fun DownloadQueueScreen(
    downloadViewModel: DownloadViewModel = koinActivityViewModel(),
) {
    val mainNavController = LocalMainNavController.current
    val activeGroups by downloadViewModel.activeGroups.collectAsState()
    val errorGroups by downloadViewModel.errorGroups.collectAsState()
    val editState by downloadViewModel.editState.collectAsState()
    var pendingDeleteIds by remember { mutableStateOf<Set<Int>?>(null) }

    val activeItemIds = remember(activeGroups) { activeGroups.flatMap { it.itemIds }.toSet() }
    val showPauseResume = remember(editState.selectedIds, activeItemIds) {
        editState.selectedIds.any { it in activeItemIds }
    }

    HierarchicalBackHandler(enabled = editState.editing) {
        downloadViewModel.clearSelection()
    }

    CommonScaffold(
        title = "下载队列",
        variableTopBar = { statusBarInset ->
            DownloadQueueTopBar(
                statusBarInset = statusBarInset,
                editing = editState.editing,
                selectedCount = editState.selectedIds.size,
                activeCount = activeGroups.size,
                errorCount = errorGroups.size,
                showPauseResume = showPauseResume,
                onPauseAll = downloadViewModel::pauseAllActive,
                onResumeAll = downloadViewModel::resumeAllActive,
                onRetryAllErrors = downloadViewModel::retryAllErrors,
                onExitSelection = downloadViewModel::clearSelection,
                onPauseSelected = downloadViewModel::pauseSelected,
                onStartSelected = downloadViewModel::startSelected,
                onRedownloadSelected = downloadViewModel::redownloadSelected,
                onDeleteSelected = { pendingDeleteIds = editState.selectedIds },
            )
        },
        overlayContent = {
            GlassConfirmDialog(
                visible = pendingDeleteIds != null,
                title = "删除下载任务",
                message = "确定删除选中的下载任务吗？",
                confirmText = "删除",
                destructive = true,
                surfaceId = "download-queue-delete-confirm",
                onConfirm = {
                    pendingDeleteIds?.let { ids -> downloadViewModel.deleteMany(ids) }
                    pendingDeleteIds = null
                },
                onDismiss = { pendingDeleteIds = null },
            )
        },
    ) { topContentPadding, bottomContentPadding ->
        if (activeGroups.isEmpty() && errorGroups.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = topContentPadding),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DownloadDone,
                        contentDescription = null,
                        modifier = Modifier.size(56.dp),
                        tint = MaterialTheme.colorScheme.outlineVariant,
                    )
                    Text(
                        text = "当前没有进行中的下载任务",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = topContentPadding + 10.dp,
                    bottom = bottomContentPadding + 16.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (activeGroups.isNotEmpty()) {
                    item(key = "queue_active_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "正在下载（${activeGroups.size}）",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    items(activeGroups, key = { "active_${it.id}" }) { group ->
                        DownloadRowItem(
                            modifier = Modifier.fillMaxWidth(),
                            group = group,
                            editing = editState.editing,
                            selected = editState.selectedIds.containsAll(group.itemIds),
                            onClick = {
                                if (editState.editing) {
                                    downloadViewModel.toggleSelected(group.itemIds)
                                } else {
                                    mainNavController.navigate("downloadComicDetail/${group.id}")
                                }
                            },
                            onLongClick = { downloadViewModel.enterEdit(group.itemIds) },
                            onPrimaryAction = {
                                if (group.status == DownloadItemStatus.PAUSED) {
                                    downloadViewModel.resumeGroup(group.itemIds)
                                } else {
                                    downloadViewModel.pauseGroup(group.itemIds)
                                }
                            },
                            onCancel = { downloadViewModel.deleteMany(group.itemIds) },
                        )
                    }
                }

                if (errorGroups.isNotEmpty()) {
                    item(key = "queue_error_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "下载失败（${errorGroups.size}）",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            TextButton(onClick = downloadViewModel::retryAllErrors) {
                                Text("全部重试")
                            }
                        }
                    }
                    items(errorGroups, key = { "error_${it.id}" }) { group ->
                        DownloadRowItem(
                            modifier = Modifier.fillMaxWidth(),
                            group = group,
                            editing = editState.editing,
                            selected = editState.selectedIds.containsAll(group.itemIds),
                            onClick = {
                                if (editState.editing) {
                                    downloadViewModel.toggleSelected(group.itemIds)
                                } else {
                                    mainNavController.navigate("downloadComicDetail/${group.id}")
                                }
                            },
                            onLongClick = { downloadViewModel.enterEdit(group.itemIds) },
                            onPrimaryAction = { downloadViewModel.redownloadGroup(group.itemIds) },
                            onCancel = { downloadViewModel.deleteMany(group.itemIds) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadQueueTopBar(
    statusBarInset: Dp,
    editing: Boolean,
    selectedCount: Int,
    activeCount: Int,
    errorCount: Int,
    showPauseResume: Boolean,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onRetryAllErrors: () -> Unit,
    onExitSelection: () -> Unit,
    onPauseSelected: () -> Unit,
    onStartSelected: () -> Unit,
    onRedownloadSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
) {
    val mode = if (editing) ChromeMode.SELECTION else ChromeMode.NORMAL
    GlassTopBarModeTransition(
        targetState = mode,
        statusBarInset = statusBarInset,
        modifier = Modifier.fillMaxWidth(),
    ) { targetMode, surfaceAlpha ->
        when (targetMode) {
            ChromeMode.NORMAL -> AppGlassTopBar(
                surfaceId = "download-queue-top-bar-normal",
                statusBarInset = statusBarInset,
                surfaceAlpha = surfaceAlpha,
                navigationIcon = { BackIconButton() },
                title = {
                    val total = activeCount + errorCount
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "下载队列",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (total > 0) {
                            Text(
                                text = "$total",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                                maxLines = 1,
                                modifier = Modifier.padding(bottom = 1.dp),
                            )
                        }
                    }
                },
                actions = {
                    if (activeCount > 0) {
                        IconButton(onClick = onResumeAll, modifier = Modifier.size(42.dp)) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "全部继续")
                        }
                        IconButton(onClick = onPauseAll, modifier = Modifier.size(42.dp)) {
                            Icon(Icons.Rounded.Pause, contentDescription = "全部暂停")
                        }
                    } else if (errorCount > 0) {
                        IconButton(onClick = onRetryAllErrors, modifier = Modifier.size(42.dp)) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "全部重试")
                        }
                    }
                },
            )

            ChromeMode.SELECTION -> AppGlassTopBar(
                surfaceId = "download-queue-top-bar-selection",
                statusBarInset = statusBarInset,
                surfaceAlpha = surfaceAlpha,
                navigationIcon = {
                    IconButton(onClick = onExitSelection) {
                        Icon(Icons.Rounded.Close, contentDescription = "退出编辑")
                    }
                },
                title = {
                    Text(
                        text = "已选择 $selectedCount 项",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    if (showPauseResume) {
                        IconButton(onClick = onStartSelected, modifier = Modifier.size(42.dp)) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "继续")
                        }
                        IconButton(onClick = onPauseSelected, modifier = Modifier.size(42.dp)) {
                            Icon(Icons.Rounded.Pause, contentDescription = "暂停")
                        }
                    }
                    IconButton(onClick = onRedownloadSelected, modifier = Modifier.size(42.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "重下")
                    }
                    IconButton(onClick = onDeleteSelected, modifier = Modifier.size(42.dp)) {
                        Icon(
                            Icons.Rounded.Delete,
                            contentDescription = "删除",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                },
            )
        }
    }
}
