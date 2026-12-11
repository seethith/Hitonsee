package com.par9uet.jm.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.data.models.ComicChapter
import com.par9uet.jm.desktop.core.DesktopDiagnosticLine
import com.par9uet.jm.desktop.core.DesktopDownloadManager
import com.par9uet.jm.desktop.core.DesktopDownloadedComic
import com.par9uet.jm.desktop.core.DesktopImagePipeline
import com.par9uet.jm.desktop.core.DesktopJmClient
import com.par9uet.jm.desktop.core.DesktopLog
import com.par9uet.jm.desktop.core.DesktopNotificationItem
import com.par9uet.jm.desktop.core.DesktopProxyMode
import com.par9uet.jm.desktop.core.DesktopReleaseInfo
import com.par9uet.jm.desktop.core.DesktopStorage
import com.par9uet.jm.desktop.core.DownloadTaskStatus
import com.par9uet.jm.network.DOH_SERVER_CUSTOM
import com.par9uet.jm.network.builtinDohServers
import com.par9uet.jm.utils.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.net.URI
import javax.swing.JFileChooser

// ---------------------------------------------------------------------------
// 1. Local History Screen
// ---------------------------------------------------------------------------
@Composable
fun DesktopHistoryScreen(
    imagePipeline: DesktopImagePipeline,
    storage: DesktopStorage,
    onBack: () -> Unit,
    onOpenComicId: (Int) -> Unit,
    onShowToast: (String) -> Unit,
    showBackButton: Boolean = true,
) {
    val history by storage.history.collectAsState()
    val settings by storage.settings.collectAsState()
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var showClearConfirm by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshSuccess by remember { mutableStateOf(false) }

    suspend fun refreshHistory() {
        refreshing = true
        delay(220L)
        refreshing = false
        refreshSuccess = true
        delay(650L)
        refreshSuccess = false
    }

    val filtered = remember(history, query) {
        val q = query.trim().lowercase()
        if (q.isBlank()) history else history.filter {
            it.title.lowercase().contains(q) || it.author.lowercase().contains(q) || it.comicId.toString().contains(q)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.fillMaxSize()) {
            DesktopSubTopBar(
                title = "阅读历史",
                subtitle = "${history.size} 部",
                onBack = onBack,
                showBackButton = showBackButton,
                actions = {
                    DesktopRefreshActionButton(
                        refreshing = refreshing,
                        successFlash = refreshSuccess,
                        onRefresh = { scope.launch { refreshHistory() } },
                    )
                    if (history.isNotEmpty()) {
                        IconButton(onClick = { showClearConfirm = true }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "清空历史", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                },
            )
            InlineLocalSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索书名 / 作者 / 编号",
            )
            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val cols = minOf(settings.gridColumns.coerceIn(2, 8), (maxWidth.value / 175f).toInt().coerceIn(2, 8))
                if (filtered.isEmpty()) {
                    DesktopEmptyOrError("暂无本地阅读历史")
                } else {
                    val gridState = rememberLazyGridState()
                    DesktopMacPullToRefreshBox(
                        isRefreshing = refreshing,
                        atTop = { gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0 },
                        onRefresh = { refreshHistory() },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        LazyVerticalGrid(
                            state = gridState,
                            columns = GridCells.Fixed(cols),
                            contentPadding = PaddingValues(18.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(filtered, key = { it.comicId }) { item ->
                                val comic = Comic.create(
                                    id = item.comicId,
                                    name = item.title,
                                    authorList = if (item.author.isNotBlank()) listOf(item.author) else emptyList(),
                                )
                                DesktopComicCoverCard(
                                    comic = comic,
                                    imagePipeline = imagePipeline,
                                    badgeText = if (item.totalPages > 0) "${item.pageIndex + 1}/${item.totalPages}" else null,
                                    onClick = { onOpenComicId(item.comicId) },
                                    onSecondaryClick = {
                                        storage.removeHistory(item.comicId)
                                        onShowToast("已从历史记录移除")
                                    },
                                )
                            }
                        }
                        DesktopFastScrollbar(gridState)
                    }
                }
            }
        }
        DesktopConfirmDialog(
            visible = showClearConfirm,
            title = "清空阅读历史",
            message = "确定要清空全部 ${history.size} 条本地阅读历史吗？",
            confirmText = "清空",
            destructive = true,
            onConfirm = {
                showClearConfirm = false
                storage.clearHistory()
                onShowToast("已清空阅读历史")
            },
            onDismiss = { showClearConfirm = false },
        )
    }
}

// ---------------------------------------------------------------------------
// 2. Downloads Bookshelf & Standalone Download Queue Screen
// ---------------------------------------------------------------------------
@Composable
fun DesktopDownloadsScreen(
    imagePipeline: DesktopImagePipeline,
    storage: DesktopStorage,
    downloadManager: DesktopDownloadManager,
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenDownloadDetail: (DesktopDownloadedComic) -> Unit,
    onShowToast: (String) -> Unit,
) {
    val downloads by storage.downloads.collectAsState()
    val tasks by downloadManager.tasks.collectAsState()
    val settings by storage.settings.collectAsState()
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var totalBytes by remember { mutableLongStateOf(0L) }
    var deleteTargetId by remember { mutableStateOf<Int?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshSuccess by remember { mutableStateOf(false) }

    val activeTaskCount = remember(tasks) {
        tasks.count { it.status == DownloadTaskStatus.DOWNLOADING || it.status == DownloadTaskStatus.PENDING }
    }

    suspend fun refreshDownloads() {
        refreshing = true
        totalBytes = withContext(Dispatchers.IO) { storage.calculateDownloadsSizeBytes() }
        refreshing = false
        refreshSuccess = true
        delay(650L)
        refreshSuccess = false
    }

    LaunchedEffect(downloads) {
        totalBytes = withContext(Dispatchers.IO) { storage.calculateDownloadsSizeBytes() }
    }

    val filtered = remember(downloads, query) {
        val q = query.trim().lowercase()
        if (q.isBlank()) downloads else downloads.filter {
            it.title.lowercase().contains(q) ||
                it.authors.any { a -> a.lowercase().contains(q) } ||
                it.comicId.toString().contains(q)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.fillMaxSize()) {
            DesktopSubTopBar(
                title = "下载",
                subtitle = "${downloads.size} 部 · ${formatBytes(totalBytes)}",
                onBack = onBack,
                actions = {
                    DesktopRefreshActionButton(
                        refreshing = refreshing,
                        successFlash = refreshSuccess,
                        onRefresh = { scope.launch { refreshDownloads() } },
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (activeTaskCount > 0) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.clickable(onClick = onOpenQueue),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (activeTaskCount > 0) {
                                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
                            } else {
                                Icon(Icons.Rounded.Downloading, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            Text(
                                text = if (activeTaskCount > 0) "下载队列 ($activeTaskCount)" else "下载队列",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (activeTaskCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                },
            )
            InlineLocalSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "搜索已下载书名 / 作者 / 编号",
            )
            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val cols = minOf(settings.gridColumns.coerceIn(2, 8), (maxWidth.value / 175f).toInt().coerceIn(2, 8))
                if (filtered.isEmpty()) {
                    DesktopEmptyOrError("暂无已下载的离线漫画")
                } else {
                    val gridState = rememberLazyGridState()
                    DesktopMacPullToRefreshBox(
                        isRefreshing = refreshing,
                        atTop = { gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0 },
                        onRefresh = { refreshDownloads() },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        LazyVerticalGrid(
                            state = gridState,
                            columns = GridCells.Fixed(cols),
                            contentPadding = PaddingValues(18.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(filtered, key = { it.comicId }) { dl ->
                                val comic = Comic.create(dl.comicId, dl.title, dl.authors).copy(
                                    tagList = dl.tags,
                                    comicChapterList = dl.chapters.map { ComicChapter(it.chapterId, it.chapterName) },
                                )
                                DesktopComicCoverCard(
                                    comic = comic,
                                    imagePipeline = imagePipeline,
                                    localCoverFile = downloadManager.localCoverFile(dl.comicId),
                                    badgeText = "已下载 ${dl.chapters.size} 章",
                                    onClick = { onOpenDownloadDetail(dl) },
                                    onSecondaryClick = { deleteTargetId = dl.comicId },
                                )
                            }
                        }
                        DesktopFastScrollbar(gridState)
                    }
                }
            }
        }
        DesktopConfirmDialog(
            visible = deleteTargetId != null,
            title = "删除离线漫画",
            message = "将从本地磁盘删除该漫画的所有已下载章节文件，确定继续吗？",
            confirmText = "删除",
            destructive = true,
            onConfirm = {
                deleteTargetId?.let { storage.removeDownload(it) }
                deleteTargetId = null
                onShowToast("已删除本地下载")
            },
            onDismiss = { deleteTargetId = null },
        )
    }
}

@Composable
fun DesktopDownloadQueueScreen(
    downloadManager: DesktopDownloadManager,
    onBack: () -> Unit,
) {
    val tasks by downloadManager.tasks.collectAsState()
    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        DesktopSubTopBar(
            title = "下载队列",
            subtitle = "${tasks.size} 个任务",
            onBack = onBack,
            actions = {
                IconButton(onClick = { downloadManager.resumeAll() }) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = "全部继续")
                }
                IconButton(onClick = { downloadManager.pauseAll() }) {
                    Icon(Icons.Rounded.Pause, contentDescription = "全部暂停")
                }
                TextButton(onClick = { downloadManager.clearCompletedAndFailed() }) {
                    Text("清理已完成")
                }
            },
        )
        if (tasks.isEmpty()) {
            DesktopEmptyOrError("下载队列为空")
        } else {
            LazyColumn(
                contentPadding = PaddingValues(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(tasks, key = { it.id }) { task ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(task.comicTitle, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${task.chapterName} · ${task.status.label}" +
                                            if (task.totalPages > 0) " (${task.completedPages}/${task.totalPages})" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (task.status == DownloadTaskStatus.FAILED) MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (task.error.isNotBlank()) {
                                        Text(task.error, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                    }
                                }
                                if (task.status == DownloadTaskStatus.DOWNLOADING || task.status == DownloadTaskStatus.PENDING) {
                                    IconButton(onClick = { downloadManager.pauseTask(task.id) }) {
                                        Icon(Icons.Rounded.Pause, contentDescription = "暂停")
                                    }
                                } else if (task.status == DownloadTaskStatus.PAUSED || task.status == DownloadTaskStatus.FAILED) {
                                    IconButton(onClick = { downloadManager.resumeTask(task.id) }) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = "继续/重试")
                                    }
                                }
                                IconButton(onClick = { downloadManager.cancelTask(task.id) }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "移除")
                                }
                            }
                            if (task.totalPages > 0) {
                                LinearProgressIndicator(
                                    progress = { (task.completedPages.toFloat() / task.totalPages.toFloat()).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp)),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 3. Content Filter Screen (Blocked Tags + Comment Keyword Filter)
// ---------------------------------------------------------------------------
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopContentFilterScreen(
    storage: DesktopStorage,
    onBack: () -> Unit,
) {
    val settings by storage.settings.collectAsState()
    var tab by remember { mutableIntStateOf(0) } // 0 = tags, 1 = comments
    var input by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        DesktopSubTopBar(title = "标签排除与评论过滤", onBack = onBack)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            listOf("标签排除 (${settings.blockedTags.size})", "评论过滤 (${settings.blockedCommentKeywords.size})").forEachIndexed { idx, label ->
                val active = tab == idx
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.clickable { tab = idx },
                ) {
                    Text(
                        label,
                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text(if (tab == 0) "输入要屏蔽的标签名..." else "输入要过滤的评论关键词...") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                enabled = input.isNotBlank(),
                onClick = {
                    val value = input.trim()
                    input = ""
                    if (tab == 0) {
                        storage.updateSettings { s -> s.copy(blockedTags = (s.blockedTags + value).distinct()) }
                    } else {
                        storage.updateSettings { s -> s.copy(blockedCommentKeywords = (s.blockedCommentKeywords + value).distinct()) }
                    }
                },
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("添加")
            }
        }
        val activeList = if (tab == 0) settings.blockedTags else settings.blockedCommentKeywords
        Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(20.dp)) {
            if (activeList.isEmpty()) {
                DesktopEmptyOrError(if (tab == 0) "暂未设置屏蔽标签" else "暂未设置评论过滤词")
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    activeList.forEach { item ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(item, style = MaterialTheme.typography.bodySmall)
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "删除",
                                    modifier = Modifier.size(15.dp).clickable {
                                        if (tab == 0) storage.updateSettings { s -> s.copy(blockedTags = s.blockedTags - item) }
                                        else storage.updateSettings { s -> s.copy(blockedCommentKeywords = s.blockedCommentKeywords - item) }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 4. Notifications Screen
// ---------------------------------------------------------------------------
@Composable
fun DesktopNotificationsScreen(
    client: DesktopJmClient,
    onBack: () -> Unit,
) {
    var items by remember { mutableStateOf<List<DesktopNotificationItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshSuccess by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    suspend fun loadNotifications(isRefresh: Boolean = false) {
        loading = true
        error = null
        client.fetchNotifications()
            .onSuccess {
                items = it
                if (isRefresh) {
                    refreshSuccess = true
                    delay(650L)
                    refreshSuccess = false
                }
            }
            .onFailure { error = it.message ?: "通知加载失败" }
        loading = false
    }

    LaunchedEffect(Unit) { loadNotifications() }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        DesktopSubTopBar(
            title = "站内通知",
            onBack = onBack,
            actions = {
                DesktopRefreshActionButton(
                    refreshing = loading,
                    successFlash = refreshSuccess,
                    onRefresh = { scope.launch { loadNotifications(isRefresh = true) } },
                )
            },
        )
        when {
            loading && items.isEmpty() -> DesktopLoadingCenter("正在加载通知...")
            error != null && items.isEmpty() -> DesktopEmptyOrError(error ?: "加载失败")
            items.isEmpty() -> DesktopEmptyOrError("暂无站内通知")
            else -> Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(items) { n ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                0.5.dp,
                                if (n.unread) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = n.unread && n.id.isNotBlank()) {
                                    scope.launch {
                                        client.markNotificationRead(n.id).onSuccess {
                                            items = items.map { cur -> if (cur.id == n.id) cur.copy(unread = false) else cur }
                                        }
                                    }
                                },
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (n.unread) {
                                        Box(Modifier.size(7.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                                    }
                                    Text(n.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    if (n.unread) {
                                        Text("点击标已读", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                                Text(n.content, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (n.time.isNotBlank()) {
                                    Text(n.time, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                DesktopFastScrollbar(listState)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 5. Settings Screen (Palette, Language, Grid, DoH/Proxy/Diagnostics, Download Dir, Logs, Updates)
// ---------------------------------------------------------------------------
@Composable
fun DesktopSettingsScreen(
    client: DesktopJmClient,
    storage: DesktopStorage,
    onBack: () -> Unit,
    onOpenLogs: () -> Unit,
    onShowToast: (String) -> Unit,
    showBackButton: Boolean = true,
) {
    val settings by storage.settings.collectAsState()
    val scope = rememberCoroutineScope()

    var customDohDraft by remember(settings.customDohUrl) { mutableStateOf(settings.customDohUrl) }
    var proxyHostDraft by remember(settings.proxyHost) { mutableStateOf(settings.proxyHost) }
    var proxyPortDraft by remember(settings.proxyPort) { mutableStateOf(settings.proxyPort.toString()) }

    var runningDiag by remember { mutableStateOf(false) }
    var apiDiag by remember { mutableStateOf<List<DesktopDiagnosticLine>>(emptyList()) }
    var cdnDiag by remember { mutableStateOf<List<DesktopDiagnosticLine>>(emptyList()) }

    var checkingUpdate by remember { mutableStateOf(false) }
    var latestRelease by remember { mutableStateOf<DesktopReleaseInfo?>(null) }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        DesktopSubTopBar(title = "设置", onBack = onBack, showBackButton = showBackButton)

        val settingsScroll = rememberScrollState()
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(settingsScroll),
                contentAlignment = Alignment.TopCenter,
            ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // Appearance
                SettingsCardSection("外观与显示") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("纯黑 OLED 深色模式", style = MaterialTheme.typography.bodyLarge)
                            Text("推荐开启以获得纯黑无界沉浸阅读体验", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = settings.darkTheme,
                            onCheckedChange = { dark -> storage.updateSettings { it.copy(darkTheme = dark) } },
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    Text("主题强调色", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        desktopPalettePresets.forEach { preset ->
                            val active = settings.paletteId == preset.id
                            val swatch = if (settings.darkTheme) preset.darkPrimary else preset.lightPrimary
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (active) swatch.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(if (active) 1.2.dp else 0.5.dp, if (active) swatch else MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { storage.updateSettings { it.copy(paletteId = preset.id) } },
                            ) {
                                Row(
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                ) {
                                    Box(Modifier.size(10.dp).clip(CircleShape).background(swatch))
                                    Text(preset.name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    Column {
                        Row(Modifier.fillMaxWidth()) {
                            Text("书架最大列数", style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.weight(1f))
                            Text("${settings.gridColumns} 列", color = MaterialTheme.colorScheme.primary)
                        }
                        Slider(
                            value = settings.gridColumns.toFloat(),
                            onValueChange = { v -> storage.updateSettings { it.copy(gridColumns = v.toInt()) } },
                            valueRange = 2f..8f,
                            steps = 5,
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("内容语言", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("zh-CN" to "简体中文", "zh-TW" to "繁體中文").forEach { (code, label) ->
                                val active = settings.contentLanguage == code
                                Surface(
                                    shape = RoundedCornerShape(7.dp),
                                    color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier.clickable { storage.updateSettings { it.copy(contentLanguage = code) } },
                                ) {
                                    Text(
                                        label,
                                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Network, DoH & Proxy
                SettingsCardSection("网络、DoH 与代理") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("启用内置 DNS-over-HTTPS (DoH)", style = MaterialTheme.typography.bodyLarge)
                            Text("绕过本地 DNS 污染，直连 JM 官方线路与图片 CDN", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = settings.dohEnabled,
                            onCheckedChange = { enabled ->
                                storage.updateSettings { it.copy(dohEnabled = enabled) }
                                client.dohDns.clearCache()
                            },
                        )
                    }
                    if (settings.dohEnabled) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            (builtinDohServers.map { it.id to it.name } + (DOH_SERVER_CUSTOM to "自定义")).forEach { (id, name) ->
                                val active = settings.dohServerId == id
                                Surface(
                                    shape = RoundedCornerShape(7.dp),
                                    color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier.clickable {
                                        storage.updateSettings { it.copy(dohServerId = id) }
                                        client.dohDns.clearCache()
                                    },
                                ) {
                                    Text(
                                        name,
                                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                        if (settings.dohServerId == DOH_SERVER_CUSTOM) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = customDohDraft,
                                    onValueChange = { customDohDraft = it },
                                    placeholder = { Text("https://example.com/dns-query") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                Button(onClick = {
                                    storage.updateSettings { it.copy(customDohUrl = customDohDraft.trim()) }
                                    client.dohDns.clearCache()
                                    onShowToast("已保存自定义 DoH")
                                }) { Text("保存") }
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    Text("代理设置", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DesktopProxyMode.entries.forEach { mode ->
                            val active = settings.proxyMode == mode
                            Surface(
                                shape = RoundedCornerShape(7.dp),
                                color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.clickable { storage.updateSettings { it.copy(proxyMode = mode) } },
                            ) {
                                Text(
                                    mode.label,
                                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                    if (settings.proxyMode != DesktopProxyMode.NONE) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = proxyHostDraft,
                                onValueChange = { proxyHostDraft = it },
                                label = { Text("主机") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = proxyPortDraft,
                                onValueChange = { proxyPortDraft = it },
                                label = { Text("端口") },
                                singleLine = true,
                                modifier = Modifier.width(110.dp),
                            )
                            Button(onClick = {
                                val p = proxyPortDraft.toIntOrNull() ?: 7890
                                storage.updateSettings { it.copy(proxyHost = proxyHostDraft.trim(), proxyPort = p) }
                                onShowToast("代理配置已生效")
                            }) { Text("应用") }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            enabled = !runningDiag,
                            onClick = {
                                runningDiag = true
                                scope.launch {
                                    val (api, cdn) = client.runDiagnostics()
                                    apiDiag = api
                                    cdnDiag = cdn
                                    runningDiag = false
                                }
                            },
                        ) {
                            if (runningDiag) {
                                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(if (runningDiag) "探测中..." else "运行 API / CDN 线路诊断")
                        }
                    }
                    if (apiDiag.isNotEmpty() || cdnDiag.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("API 线路", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            apiDiag.forEach { line ->
                                Text(
                                    "${if (line.ok) "✓" else "✗"} ${line.host} · ${line.latencyMs}ms · ${line.detail}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (line.ok) Color(0xFF34D399) else MaterialTheme.colorScheme.error,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text("图片 CDN 线路", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            cdnDiag.forEach { line ->
                                Text(
                                    "${if (line.ok) "✓" else "✗"} ${line.host} · ${line.latencyMs}ms · ${line.detail}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (line.ok) Color(0xFF34D399) else MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }

                // Storage & Download Directory
                SettingsCardSection("存储与下载目录") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("下载目录", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                storage.downloadDir().absolutePath,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        OutlinedButton(onClick = {
                            val chooser = JFileChooser(storage.downloadDir()).apply {
                                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                                dialogTitle = "选择 Hitonsee 下载目录"
                            }
                            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                                val selected = chooser.selectedFile
                                if (selected != null) {
                                    storage.updateSettings { it.copy(customDownloadDir = selected.absolutePath) }
                                    onShowToast("已切换下载目录")
                                }
                            }
                        }) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("更改")
                        }
                    }
                }

                // Logs & About / Updates
                SettingsCardSection("日志与关于") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = onOpenLogs) { Text("查看运行日志") }
                        OutlinedButton(
                            enabled = !checkingUpdate,
                            onClick = {
                                checkingUpdate = true
                                scope.launch {
                                    client.fetchLatestGithubRelease()
                                        .onSuccess { rel ->
                                            latestRelease = rel
                                            onShowToast("当前最新版本：${rel.tagName}")
                                        }
                                        .onFailure { onShowToast("检查更新失败：${it.message}") }
                                    checkingUpdate = false
                                }
                            },
                        ) {
                            Text(if (checkingUpdate) "检查中..." else "检查 GitHub 更新")
                        }
                    }
                    latestRelease?.let { rel ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "GitHub 最新版本：${rel.tagName}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                runCatching {
                                    if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI(rel.htmlUrl))
                                }
                            }) { Text("打开发布页") }
                        }
                    }
                    Text(
                        "Hitonsee Desktop · GPL-3.0 开源 · 基于 Utolaris/Kujira-Manga 与 JUKOMU/JMComic-Api-Java 演进",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            }
            DesktopFastScrollbar(settingsScroll)
        }
    }
}

// ---------------------------------------------------------------------------
// 6. Log Viewer Screen
// ---------------------------------------------------------------------------
@Composable
fun DesktopLogViewerScreen(
    onBack: () -> Unit,
    onShowToast: (String) -> Unit,
) {
    val entries by DesktopLog.entries.collectAsState()
    var onlyErrors by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val shown = remember(entries, onlyErrors) {
        if (onlyErrors) entries.filter { it.isError } else entries
    }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        DesktopSubTopBar(
            title = "运行日志",
            subtitle = "${shown.size} 条",
            onBack = onBack,
            actions = {
                TextButton(onClick = { onlyErrors = !onlyErrors }) {
                    Text(if (onlyErrors) "显示全部" else "仅看错误")
                }
                IconButton(onClick = {
                    clipboard.setText(AnnotatedString(DesktopLog.formatAll()))
                    onShowToast("已复制日志到剪贴板")
                }) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "复制日志")
                }
                IconButton(onClick = {
                    runCatching { DesktopLog.exportToDownloads() }
                        .onSuccess { file -> onShowToast("已导出到 ${file.absolutePath}") }
                        .onFailure { onShowToast("导出失败：${it.message}") }
                }) {
                    Icon(Icons.Rounded.SaveAlt, contentDescription = "导出日志")
                }
                IconButton(onClick = { DesktopLog.clear(); onShowToast("日志已清空") }) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "清空")
                }
            },
        )
        if (shown.isEmpty()) {
            DesktopEmptyOrError("暂无日志记录")
        } else {
            val logListState = rememberLazyListState()
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = logListState,
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(shown.asReversed()) { entry ->
                        Text(
                            text = "[${entry.time}] [${if (entry.isError) "E" else "I"}/${entry.tag}] ${entry.message}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = if (entry.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                DesktopFastScrollbar(logListState)
            }
        }
    }
}

@Composable
private fun SettingsCardSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun InlineLocalSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp)
            .height(40.dp),
        shape = RoundedCornerShape(9.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(placeholder, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 13.5.sp),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (value.isNotEmpty()) {
                IconButton(onClick = { onValueChange("") }, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "清除", modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}
