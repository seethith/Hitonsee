package com.par9uet.jm.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.desktop.core.DesktopDownloadManager
import com.par9uet.jm.desktop.core.DesktopImagePipeline
import com.par9uet.jm.desktop.core.DesktopJmClient
import com.par9uet.jm.desktop.core.DesktopStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun DesktopFavoritesScreen(
    client: DesktopJmClient,
    imagePipeline: DesktopImagePipeline,
    storage: DesktopStorage,
    downloadManager: DesktopDownloadManager,
    refreshSignal: Int,
    onOpenComic: (Comic) -> Unit,
    onGoLogin: () -> Unit,
    onShowToast: (String) -> Unit,
) {
    val user by client.user.collectAsState()
    val settings by storage.settings.collectAsState()
    val history by storage.history.collectAsState()
    val readIds = remember(history) { history.map { it.comicId }.toSet() }
    val scope = rememberCoroutineScope()

    var selectedFolderId by remember { mutableIntStateOf(0) }
    var folders by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var comics by remember { mutableStateOf<List<Comic>>(emptyList()) }
    var totalItems by remember { mutableIntStateOf(0) }
    var currentPage by remember { mutableIntStateOf(1) }
    var totalPages by remember { mutableIntStateOf(1) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var loadMoreFailedPage by remember { mutableIntStateOf(-1) }
    var lastLoadMoreMs by remember { mutableStateOf(0L) }
    var refreshSuccess by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var searchActive by remember { mutableStateOf(false) }
    var localQuery by remember { mutableStateOf("") }
    var unreadOnly by remember { mutableStateOf(false) }
    var sortByUpdate by remember { mutableStateOf(false) }

    var selectionMode by remember { mutableStateOf(false) }
    val selectedIds = remember { mutableStateListOf<Int>() }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var showRenameFolderDialog by remember { mutableStateOf(false) }
    var renameFolderDraft by remember { mutableStateOf("") }
    var showDeleteFolderConfirm by remember { mutableStateOf(false) }
    var showBatchMoveDialog by remember { mutableStateOf(false) }

    val gridState = rememberLazyGridState()

    suspend fun loadPage(page: Int, isRefresh: Boolean = false) {
        if (user == null) return
        if (page == 1) {
            loading = true
            errorMsg = null
            loadMoreFailedPage = -1
        } else {
            if (loadingMore || page > totalPages || page == loadMoreFailedPage) return
            loadingMore = true
        }
        try {
            client.fetchFavorites(selectedFolderId, page, sortByUpdate)
                .onSuccess { res ->
                    folders = res.folders
                    comics = if (page == 1) res.comics else (comics + res.comics).distinctBy { it.id }
                    currentPage = res.currentPage
                    totalPages = res.totalPages
                    totalItems = res.totalItems
                    loadMoreFailedPage = -1
                    if (isRefresh) {
                        refreshSuccess = true
                        delay(600)
                        refreshSuccess = false
                    }
                }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    if (page == 1) {
                        errorMsg = err.message ?: "收藏加载失败"
                    } else {
                        loadMoreFailedPage = page
                        onShowToast("加载更多失败，请稍后刷新重试")
                    }
                }
        } catch (ce: CancellationException) {
            throw ce
        } finally {
            loading = false
            loadingMore = false
        }
    }

    LaunchedEffect(user?.id, selectedFolderId, sortByUpdate) {
        if (user != null) {
            if (comics.isNotEmpty() && gridState.layoutInfo.totalItemsCount > 0) {
                gridState.scrollToItem(0)
            }
            loadPage(1)
        }
    }

    LaunchedEffect(refreshSignal) {
        if (refreshSignal > 0 && user != null) {
            loadPage(1, isRefresh = true)
        }
    }

    val displayedComics = remember(comics, localQuery, unreadOnly, readIds) {
        comics.filter { comic ->
            val matchUnread = !unreadOnly || comic.id !in readIds
            val q = localQuery.trim().lowercase()
            val matchQuery = q.isBlank() ||
                comic.name.lowercase().contains(q) ||
                comic.authorList.any { it.lowercase().contains(q) } ||
                comic.id.toString().contains(q)
            matchUnread && matchQuery
        }
    }

    // Continuous infinite pagination: read loading/loadingMore inside snapshotFlow so transitions
    // re-evaluate cleanly, while launching loadPage on scope so it NEVER self-cancels (loads all 100+ favorites!).
    LaunchedEffect(gridState) {
        snapshotFlow {
            val info = gridState.layoutInfo
            val total = info.totalItemsCount
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val canTrigger = user != null &&
                total > 0 &&
                last >= total - 4 &&
                !loading &&
                !loadingMore &&
                currentPage < totalPages &&
                currentPage + 1 != loadMoreFailedPage
            if (canTrigger) currentPage + 1 else -1
        }.collect { nextPage ->
            if (nextPage > 1 && user != null && !loading && !loadingMore) {
                val now = System.currentTimeMillis()
                val waitMs = 400L - (now - lastLoadMoreMs)
                if (waitMs > 0L) delay(waitMs)
                if (user != null && !loading && !loadingMore && currentPage + 1 == nextPage && nextPage <= totalPages) {
                    lastLoadMoreMs = System.currentTimeMillis()
                    scope.launch { loadPage(nextPage) }
                }
            }
        }
    }

    if (user == null) {
        DesktopEmptyOrError(
            message = "登录后即可同步与管理你的云端收藏夹",
            actionLabel = "前往登录",
            onAction = onGoLogin,
        )
        return
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Bar (Normal / Selection / Inline Search)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    selectionMode -> {
                        IconButton(onClick = { selectionMode = false; selectedIds.clear() }) {
                            Icon(Icons.Rounded.Close, contentDescription = "退出多选")
                        }
                        Text(
                            "已选 ${selectedIds.size}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = {
                            if (selectedIds.size == displayedComics.size) selectedIds.clear()
                            else {
                                selectedIds.clear()
                                selectedIds.addAll(displayedComics.map { it.id })
                            }
                        }) {
                            Icon(Icons.Rounded.SelectAll, contentDescription = "全选")
                        }
                        IconButton(
                            enabled = selectedIds.isNotEmpty(),
                            onClick = {
                                val chosen = comics.filter { it.id in selectedIds }
                                chosen.forEach { downloadManager.enqueueComic(it) }
                                onShowToast("已将 ${chosen.size} 部漫画加入下载队列")
                                selectionMode = false
                                selectedIds.clear()
                            },
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = "批量下载")
                        }
                        IconButton(
                            enabled = selectedIds.isNotEmpty(),
                            onClick = { showBatchMoveDialog = true },
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.DriveFileMove, contentDescription = "移动到收藏夹")
                        }
                        IconButton(
                            enabled = selectedIds.isNotEmpty(),
                            onClick = {
                                val targets = selectedIds.toList()
                                scope.launch {
                                    targets.forEach { id -> client.toggleFavorite(id) }
                                    onShowToast("已移除 ${targets.size} 部收藏")
                                    selectionMode = false
                                    selectedIds.clear()
                                    loadPage(1, isRefresh = true)
                                }
                            },
                        ) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "取消收藏",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }

                    searchActive -> {
                        Surface(
                            modifier = Modifier.weight(1f).height(38.dp),
                            shape = RoundedCornerShape(9.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(8.dp))
                                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                    if (localQuery.isEmpty()) {
                                        Text("筛选收藏中的书名 / 作者 / 编号", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    BasicTextField(
                                        value = localQuery,
                                        onValueChange = { localQuery = it },
                                        singleLine = true,
                                        textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 13.5.sp),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                IconButton(
                                    onClick = { localQuery = ""; searchActive = false },
                                    modifier = Modifier.size(26.dp),
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = "关闭搜索", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }

                    else -> {
                        Text(
                            "我的收藏",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "$totalItems",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { showCreateFolderDialog = true }) {
                            Icon(Icons.Rounded.Add, contentDescription = "新建收藏夹")
                        }
                        IconButton(
                            enabled = !loading,
                            onClick = { scope.launch { loadPage(1, isRefresh = true) } },
                        ) {
                            if (refreshSuccess) {
                                Icon(Icons.Rounded.Check, contentDescription = "已同步", tint = Color(0xFF34D399))
                            } else if (loading) {
                                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            } else {
                                Icon(Icons.Rounded.Refresh, contentDescription = "同步收藏")
                            }
                        }
                        IconButton(onClick = { searchActive = true }) {
                            Icon(Icons.Rounded.Search, contentDescription = "搜索收藏")
                        }
                        IconButton(onClick = {
                            sortByUpdate = !sortByUpdate
                            onShowToast(if (sortByUpdate) "已切换为：按更新时间排序" else "已切换为：按收藏时间排序")
                        }) {
                            Icon(
                                Icons.Rounded.SwapVert,
                                contentDescription = if (sortByUpdate) "按更新时间" else "按收藏时间",
                                tint = if (sortByUpdate) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        IconButton(onClick = { unreadOnly = !unreadOnly }) {
                            Icon(
                                Icons.Rounded.FilterList,
                                contentDescription = if (unreadOnly) "显示全部" else "仅看未读",
                                tint = if (unreadOnly) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            // Folder Tabs Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val allFolders = buildList {
                    add(0 to "全部")
                    folders.entries.forEach { (k, v) ->
                        val fid = k.toIntOrNull() ?: return@forEach
                        val label = v.trim()
                        if (fid != 0 && label.isNotBlank() && label != "全部") {
                            add(fid to label)
                        }
                    }
                }.distinctBy { it.first }
                allFolders.forEach { (fid, name) ->
                    val active = selectedFolderId == fid
                    Text(
                        text = name,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else Color.Transparent)
                            .clickable { selectedFolderId = fid }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
                if (selectedFolderId != 0) {
                    val activeFolderName = folders[selectedFolderId.toString()].orEmpty()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        IconButton(
                            onClick = {
                                renameFolderDraft = activeFolderName
                                showRenameFolderDialog = true
                            },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = "重命名收藏夹", modifier = Modifier.size(15.dp))
                        }
                        IconButton(
                            onClick = { showDeleteFolderConfirm = true },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "删除收藏夹",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
                if (unreadOnly) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.clickable { unreadOnly = false },
                    ) {
                        Text(
                            "仅看未读 ×",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            )

            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val cols = minOf(settings.gridColumns.coerceIn(2, 8), (maxWidth.value / 175f).toInt().coerceIn(2, 8))
                when {
                    loading && comics.isEmpty() -> DesktopLoadingCenter("正在同步云端收藏...")
                    errorMsg != null && comics.isEmpty() -> DesktopEmptyOrError(
                        message = errorMsg ?: "加载失败",
                        actionLabel = "重试",
                        onAction = { scope.launch { loadPage(1, isRefresh = true) } },
                    )
                    displayedComics.isEmpty() -> DesktopEmptyOrError("当前筛选条件下暂无收藏漫画")
                    else -> {
                        Box(modifier = Modifier.fillMaxSize()) {
                            LazyVerticalGrid(
                                state = gridState,
                                columns = GridCells.Fixed(cols),
                                contentPadding = PaddingValues(18.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                items(displayedComics, key = { it.id }) { comic ->
                                    val isSelected = comic.id in selectedIds
                                    DesktopComicCoverCard(
                                        comic = comic,
                                        imagePipeline = imagePipeline,
                                        badgeText = if (comic.id in readIds) "已读" else null,
                                        selected = if (selectionMode) isSelected else null,
                                        onSecondaryClick = {
                                            if (!selectionMode) selectionMode = true
                                            if (comic.id !in selectedIds) selectedIds.add(comic.id)
                                        },
                                        onClick = {
                                            if (selectionMode) {
                                                if (isSelected) selectedIds.remove(comic.id) else selectedIds.add(comic.id)
                                            } else {
                                                onOpenComic(comic)
                                            }
                                        },
                                    )
                                }
                                if (loadingMore && !isDesktopWindows) {
                                    item(span = { GridItemSpan(maxLineSpan) }) {
                                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                                        }
                                    }
                                }
                            }
                            DesktopFastScrollbar(gridState)
                        }
                    }
                }
            }
        }

        // Create Folder Dialog
        DesktopModalOverlay(
            visible = showCreateFolderDialog,
            onDismiss = { showCreateFolderDialog = false },
            maxWidthDp = 380,
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("新建收藏夹", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    placeholder = { Text("输入收藏夹名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClick = { showCreateFolderDialog = false }) { Text("取消") }
                    Button(
                        enabled = newFolderName.isNotBlank(),
                        onClick = {
                            val name = newFolderName.trim()
                            showCreateFolderDialog = false
                            newFolderName = ""
                            scope.launch {
                                client.createFavoriteFolder(name)
                                    .onSuccess {
                                        onShowToast("已创建收藏夹「$name」")
                                        loadPage(1, isRefresh = true)
                                    }
                                    .onFailure { onShowToast("创建失败：${it.message}") }
                            }
                        },
                    ) { Text("创建") }
                }
            }
        }

        // Rename Folder Dialog
        DesktopModalOverlay(
            visible = showRenameFolderDialog,
            onDismiss = { showRenameFolderDialog = false },
            maxWidthDp = 380,
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("重命名收藏夹", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = renameFolderDraft,
                    onValueChange = { renameFolderDraft = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClick = { showRenameFolderDialog = false }) { Text("取消") }
                    Button(
                        enabled = renameFolderDraft.isNotBlank(),
                        onClick = {
                            val newName = renameFolderDraft.trim()
                            showRenameFolderDialog = false
                            scope.launch {
                                client.renameFavoriteFolder(selectedFolderId.toString(), newName)
                                    .onSuccess {
                                        onShowToast("已重命名为「$newName」")
                                        loadPage(1, isRefresh = true)
                                    }
                                    .onFailure { onShowToast("重命名失败：${it.message}") }
                            }
                        },
                    ) { Text("保存") }
                }
            }
        }

        // Delete Folder Confirm
        DesktopConfirmDialog(
            visible = showDeleteFolderConfirm,
            title = "删除收藏夹",
            message = "确定要删除当前自定义收藏夹吗？",
            confirmText = "删除",
            destructive = true,
            onConfirm = {
                val fid = selectedFolderId.toString()
                showDeleteFolderConfirm = false
                scope.launch {
                    client.deleteFavoriteFolder(fid)
                        .onSuccess {
                            selectedFolderId = 0
                            onShowToast("已删除收藏夹")
                            loadPage(1, isRefresh = true)
                        }
                        .onFailure { onShowToast("删除失败：${it.message}") }
                }
            },
            onDismiss = { showDeleteFolderConfirm = false },
        )

        // Batch Move to Folder Dialog
        DesktopModalOverlay(
            visible = showBatchMoveDialog,
            onDismiss = { showBatchMoveDialog = false },
            maxWidthDp = 380,
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("移动 ${selectedIds.size} 部漫画至文件夹", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                val targetFolders = listOf("0" to "默认收藏夹") + folders.entries.map { it.key to it.value }
                targetFolders.forEach { (fid, fname) ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val ids = selectedIds.toList()
                                showBatchMoveDialog = false
                                scope.launch {
                                    ids.forEach { cid -> client.moveFavorite(cid, fid) }
                                    selectionMode = false
                                    selectedIds.clear()
                                    onShowToast("已移动至「$fname」")
                                    loadPage(1, isRefresh = true)
                                }
                            },
                    ) {
                        Text(fname, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                    }
                }
            }
        }
    }
}
