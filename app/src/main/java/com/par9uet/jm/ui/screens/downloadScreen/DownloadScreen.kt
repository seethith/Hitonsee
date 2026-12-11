package com.par9uet.jm.ui.screens.downloadScreen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.ExperimentalMaterial3Api
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.par9uet.jm.ui.components.BackIconButton
import com.par9uet.jm.ui.components.CommonScaffold
import com.par9uet.jm.ui.components.LazyGridFastScrollOverlay
import com.par9uet.jm.ui.components.LocalComicGridScrolling
import com.par9uet.jm.ui.components.MotionFilledTonalButton as FilledTonalButton
import com.par9uet.jm.ui.components.MotionIconButton as IconButton
import com.par9uet.jm.ui.components.adaptiveComicGridCells
import com.par9uet.jm.ui.components.comicGridMinCellSize
import com.par9uet.jm.ui.glass.AppGlassTopBar
import com.par9uet.jm.ui.glass.ChromeMode
import com.par9uet.jm.ui.glass.GlassConfirmDialog
import com.par9uet.jm.ui.glass.GlassTopBarModeTransition
import com.par9uet.jm.ui.interaction.rememberRestoringGridState
import com.par9uet.jm.ui.navigation.HierarchicalBackHandler
import com.par9uet.jm.ui.navigation.LocalMainNavController
import com.par9uet.jm.ui.screens.LocalInlineSearchBar
import com.par9uet.jm.ui.viewModel.DownloadViewModel
import com.par9uet.jm.utils.formatBytes
import org.koin.compose.viewmodel.koinActivityViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadScreen(
    downloadViewModel: DownloadViewModel = koinActivityViewModel(),
) {
    val mainNavController = LocalMainNavController.current
    val completeGroups by downloadViewModel.completeGroups.collectAsState()
    val activeGroups by downloadViewModel.activeGroups.collectAsState()
    val errorGroups by downloadViewModel.errorGroups.collectAsState()
    val downloadBytes by downloadViewModel.downloadBytes.collectAsState()
    val editState by downloadViewModel.editState.collectAsState()
    val miscSettings by downloadViewModel.misc.collectAsState()

    var searchActive by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var pendingDeleteIds by remember { mutableStateOf<Set<Int>?>(null) }
    var isRefreshing by remember { mutableStateOf(false) }
    val refreshScope = rememberCoroutineScope()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                downloadViewModel.refreshDownloadSize()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val normalizedQuery = remember(searchQuery) { searchQuery.trim().lowercase() }
    val filteredComplete = remember(completeGroups, normalizedQuery) {
        if (normalizedQuery.isEmpty()) {
            completeGroups
        } else {
            completeGroups.filter { group ->
                group.name.lowercase().contains(normalizedQuery) ||
                    group.authorList.any { it.lowercase().contains(normalizedQuery) } ||
                    group.id.toString().contains(normalizedQuery)
            }
        }
    }

    HierarchicalBackHandler(enabled = editState.editing || searchActive) {
        if (editState.editing) {
            downloadViewModel.clearSelection()
        } else if (searchActive) {
            searchActive = false
            searchQuery = ""
        }
    }

    val subtitleText = remember(completeGroups.size, downloadBytes) {
        when {
            completeGroups.isEmpty() -> null
            downloadBytes != null && downloadBytes!! > 0L ->
                "${completeGroups.size} 部 · ${formatBytes(downloadBytes!!)}"
            else -> "${completeGroups.size} 部"
        }
    }

    CommonScaffold(
        title = "下载",
        variableTopBar = { statusBarInset ->
            DownloadVariableTopBar(
                statusBarInset = statusBarInset,
                subtitle = subtitleText,
                editing = editState.editing,
                searchActive = searchActive,
                searchQuery = searchQuery,
                visibleCount = filteredComplete.size,
                hasCompletedItems = completeGroups.isNotEmpty(),
                selectedCount = editState.selectedIds.size,
                activeCount = activeGroups.size,
                errorCount = errorGroups.size,
                onOpenQueue = { mainNavController.navigate("downloadQueue") },
                onEnterSearch = { searchActive = true },
                onSearchQueryChange = { searchQuery = it },
                onExitSearch = {
                    searchActive = false
                    searchQuery = ""
                },
                onExitSelection = downloadViewModel::clearSelection,
                onSelectAll = { downloadViewModel.toggleSelectAll(filteredComplete) },
                onRedownload = downloadViewModel::redownloadSelected,
                onDelete = { pendingDeleteIds = editState.selectedIds },
            )
        },
        overlayContent = {
            GlassConfirmDialog(
                visible = pendingDeleteIds != null,
                title = "删除下载",
                message = "确定删除选中的已下载漫画吗？删除后需要重新下载。",
                confirmText = "删除",
                destructive = true,
                surfaceId = "download-delete-glass-confirm",
                onConfirm = {
                    pendingDeleteIds?.let { ids -> downloadViewModel.deleteMany(ids) }
                    pendingDeleteIds = null
                },
                onDismiss = { pendingDeleteIds = null },
            )
        },
    ) { topContentPadding, bottomContentPadding ->
        com.par9uet.jm.ui.components.HitonseePullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = {
                refreshScope.launch {
                    isRefreshing = true
                    downloadViewModel.refreshDownloadSize()
                    delay(320)
                    isRefreshing = false
                }
            },
            indicatorTopPadding = topContentPadding,
            modifier = Modifier.fillMaxSize(),
        ) {
            if (filteredComplete.isEmpty()) {
                DownloadEmptyState(
                    topContentPadding = topContentPadding,
                    isSearching = normalizedQuery.isNotEmpty(),
                    activeCount = activeGroups.size,
                    errorCount = errorGroups.size,
                    onOpenQueue = { mainNavController.navigate("downloadQueue") },
                )
            } else {
                val gridState = rememberRestoringGridState(
                    key = "download_complete_grid|$normalizedQuery",
                    itemCount = filteredComplete.size,
                )
                val isGridScrolling = remember(gridState) { { gridState.isScrollInProgress } }
                CompositionLocalProvider(LocalComicGridScrolling provides isGridScrolling) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyVerticalGrid(
                            state = gridState,
                            modifier = Modifier.fillMaxSize(),
                            columns = adaptiveComicGridCells(
                                columns = miscSettings.gridColumns.download,
                                minSize = comicGridMinCellSize(),
                            ),
                            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Top),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(
                                start = 12.dp,
                                end = 12.dp,
                                top = topContentPadding + 12.dp,
                                bottom = bottomContentPadding + 12.dp,
                            ),
                        ) {
                            items(
                                items = filteredComplete,
                                key = { it.id },
                            ) { group ->
                                DownloadCoverGridItem(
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
                                )
                            }
                        }
                        LazyGridFastScrollOverlay(
                            gridState = gridState,
                            itemCount = filteredComplete.size,
                            topPadding = topContentPadding,
                            bottomPadding = bottomContentPadding,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadVariableTopBar(
    statusBarInset: Dp,
    subtitle: String?,
    editing: Boolean,
    searchActive: Boolean,
    searchQuery: String,
    visibleCount: Int,
    hasCompletedItems: Boolean,
    selectedCount: Int,
    activeCount: Int,
    errorCount: Int,
    onOpenQueue: () -> Unit,
    onEnterSearch: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onExitSearch: () -> Unit,
    onExitSelection: () -> Unit,
    onSelectAll: () -> Unit,
    onRedownload: () -> Unit,
    onDelete: () -> Unit,
) {
    val mode = if (editing) ChromeMode.SELECTION else ChromeMode.NORMAL
    GlassTopBarModeTransition(
        targetState = mode,
        statusBarInset = statusBarInset,
        modifier = Modifier.fillMaxWidth(),
    ) { targetMode, surfaceAlpha ->
        when (targetMode) {
            ChromeMode.NORMAL -> if (searchActive) {
                AppGlassTopBar(
                    surfaceId = "download-top-bar-search",
                    statusBarInset = statusBarInset,
                    surfaceAlpha = surfaceAlpha,
                    navigationIcon = {
                        IconButton(onClick = onExitSearch) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "退出搜索")
                        }
                    },
                    title = {
                        LocalInlineSearchBar(
                            value = searchQuery,
                            placeholder = "搜索书名 / 作者 / 编号",
                            onValueChange = onSearchQueryChange,
                            onClear = { onSearchQueryChange("") },
                        )
                    },
                )
            } else {
                AppGlassTopBar(
                    surfaceId = "download-top-bar-normal",
                    statusBarInset = statusBarInset,
                    surfaceAlpha = surfaceAlpha,
                    navigationIcon = { BackIconButton() },
                    title = {
                        Column(verticalArrangement = Arrangement.Center) {
                            Text(
                                text = "下载",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    fontSize = 11.sp,
                                    lineHeight = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.50f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                    actions = {
                        // 下载队列入口：有活跃下载时显示旋转进度环 + 任务数角标；有失败任务时亮红点
                        IconButton(onClick = onOpenQueue, modifier = Modifier.size(44.dp)) {
                            Box(
                                modifier = Modifier.size(32.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (activeCount > 0) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(28.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.Downloading,
                                    contentDescription = if (activeCount > 0) "正在下载 $activeCount 项" else "下载队列",
                                    modifier = Modifier.size(if (activeCount > 0) 17.dp else 23.dp),
                                    tint = when {
                                        activeCount > 0 -> MaterialTheme.colorScheme.primary
                                        errorCount > 0 -> MaterialTheme.colorScheme.error
                                        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
                                    },
                                )
                                val badgeCount = activeCount + errorCount
                                if (badgeCount > 0) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .clip(CircleShape)
                                            .background(
                                                if (activeCount > 0) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.error
                                            )
                                            .padding(horizontal = 4.dp, vertical = 0.5.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = if (badgeCount > 99) "99+" else "$badgeCount",
                                            fontSize = 9.sp,
                                            lineHeight = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (activeCount > 0) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.onError
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        if (hasCompletedItems) {
                            IconButton(onClick = onEnterSearch, modifier = Modifier.size(44.dp)) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = "搜索已下载",
                                    modifier = Modifier.size(23.dp),
                                )
                            }
                        }
                    },
                )
            }

            ChromeMode.SELECTION -> AppGlassTopBar(
                surfaceId = "download-top-bar-selection",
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
                    IconButton(onClick = onSelectAll, modifier = Modifier.size(42.dp)) {
                        Icon(Icons.Rounded.SelectAll, contentDescription = "全选")
                    }
                    IconButton(onClick = onRedownload, modifier = Modifier.size(42.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "重下")
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(42.dp)) {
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

@Composable
private fun DownloadEmptyState(
    topContentPadding: Dp,
    isSearching: Boolean,
    activeCount: Int,
    errorCount: Int,
    onOpenQueue: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topContentPadding),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(horizontal = 32.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.DownloadDone,
                contentDescription = null,
                modifier = Modifier.size(60.dp),
                tint = MaterialTheme.colorScheme.outlineVariant,
            )
            Text(
                text = when {
                    isSearching -> "没有匹配的已下载漫画"
                    activeCount > 0 -> "正在下载 $activeCount 部漫画"
                    errorCount > 0 -> "有 $errorCount 个任务下载失败"
                    else -> "暂无已下载漫画"
                },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!isSearching) {
                val queueTotal = activeCount + errorCount
                if (queueTotal > 0) {
                    FilledTonalButton(onClick = onOpenQueue) {
                        Text("查看下载队列（$queueTotal）")
                    }
                } else {
                    Text(
                        text = "从漫画详情页点击下载即可离线阅读",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
        }
    }
}
