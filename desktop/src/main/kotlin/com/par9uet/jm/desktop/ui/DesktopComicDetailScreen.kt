package com.par9uet.jm.desktop.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.data.models.ComicChapter
import com.par9uet.jm.data.models.Comment
import com.par9uet.jm.desktop.core.DesktopDownloadManager
import com.par9uet.jm.desktop.core.DesktopImagePipeline
import com.par9uet.jm.desktop.core.DesktopJmClient
import com.par9uet.jm.desktop.core.DesktopStorage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jsoup.Jsoup

@OptIn(ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
fun DesktopComicDetailScreen(
    comicId: Int,
    initialComic: Comic?,
    client: DesktopJmClient,
    imagePipeline: DesktopImagePipeline,
    storage: DesktopStorage,
    downloadManager: DesktopDownloadManager,
    onBack: () -> Unit,
    onOpenComic: (Comic) -> Unit,
    onSearchQuery: (String) -> Unit,
    onStartRead: (comic: Comic, chapterId: Int, startPage: Int, localOnly: Boolean) -> Unit,
    onShowToast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val settings by storage.settings.collectAsState()
    val historyList by storage.history.collectAsState()
    val user by client.user.collectAsState()
    val lastHistory = remember(historyList, comicId) { historyList.firstOrNull { it.comicId == comicId } }

    var comic by remember(comicId) { mutableStateOf(initialComic) }
    var loading by remember(comicId) { mutableStateOf(true) }
    var refreshSuccess by remember(comicId) { mutableStateOf(false) }
    var errorMsg by remember(comicId) { mutableStateOf<String?>(null) }
    var isFavorite by remember(comicId) { mutableStateOf(initialComic?.isCollect == true) }
    var isLiked by remember(comicId) { mutableStateOf(false) }

    var showChaptersModal by remember { mutableStateOf(false) }
    var showDownloadModal by remember { mutableStateOf(false) }
    var showCommentsModal by remember { mutableStateOf(false) }
    var showFolderPicker by remember { mutableStateOf(false) }
    var favoriteFolders by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    suspend fun loadDetail(isRefresh: Boolean = false) {
        loading = true
        errorMsg = null
        client.fetchComicDetail(comicId)
            .onSuccess { fetched ->
                comic = fetched
                isFavorite = fetched.isCollect
                if (isRefresh) {
                    refreshSuccess = true
                    delay(650L)
                    refreshSuccess = false
                }
            }
            .onFailure {
                if (comic == null) errorMsg = it.message ?: "加载详情失败"
                else onShowToast("刷新详情失败：${it.message}")
            }
        loading = false
    }

    LaunchedEffect(comicId) { loadDetail() }

    val activeComic = comic
    val chapters = remember(activeComic) {
        activeComic?.comicChapterList?.takeIf { it.isNotEmpty() }
            ?: activeComic?.let { listOf(ComicChapter(id = it.id, name = "全一话")) }
            ?: emptyList()
    }

    fun toggleFavoriteAction() {
        if (user == null) {
            onShowToast("请先在个人页登录账号")
            return
        }
        scope.launch {
            client.toggleFavorite(comicId)
                .onSuccess {
                    isFavorite = !isFavorite
                    onShowToast(if (isFavorite) "已加入收藏" else "已取消收藏")
                }
                .onFailure { onShowToast("收藏操作失败：${it.message}") }
        }
    }

    fun openFolderPicker() {
        if (user == null) {
            onShowToast("请先登录账号")
            return
        }
        showFolderPicker = true
        scope.launch {
            client.fetchFavorites(0, 1).onSuccess { res ->
                favoriteFolders = mapOf("0" to "默认收藏夹") + res.folders
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.fillMaxSize()) {
            val displayComicId = activeComic?.id?.takeIf { it > 0 } ?: comicId
            DesktopSubTopBar(
                title = activeComic?.name ?: "JM$displayComicId",
                subtitle = "JM$displayComicId",
                onBack = onBack,
                actions = {
                    DesktopRefreshActionButton(
                        refreshing = loading,
                        successFlash = refreshSuccess,
                        onRefresh = { scope.launch { loadDetail(isRefresh = true) } },
                    )
                },
            )

            when {
                loading && activeComic == null -> DesktopLoadingCenter("正在加载漫画详情...")
                errorMsg != null && activeComic == null -> DesktopEmptyOrError(
                    message = errorMsg ?: "加载失败",
                    actionLabel = "重试",
                    onAction = {
                        scope.launch {
                            loading = true
                            errorMsg = null
                            client.fetchComicDetail(comicId)
                                .onSuccess { comic = it; isFavorite = it.isCollect }
                                .onFailure { errorMsg = it.message }
                            loading = false
                        }
                    },
                )
                activeComic != null -> {
                    BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        val containerWidth = maxWidth
                        val isWide = containerWidth >= 820.dp
                        val scrollState = rememberScrollState()

                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(scrollState)
                                .padding(horizontal = 24.dp, vertical = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(22.dp),
                        ) {
                            // Header Card: Cover + Metadata
                            val headerContent: @Composable () -> Unit = {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(
                                        text = activeComic.name,
                                        fontSize = 20.sp,
                                        lineHeight = 27.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )

                                    // Authors directly under title, highlighted in theme blue & clickable to search
                                    if (activeComic.authorList.isNotEmpty()) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            activeComic.authorList.forEach { author ->
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f),
                                                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                                                    modifier = Modifier.clickable { onSearchQuery(author) },
                                                ) {
                                                    Text(
                                                        text = author,
                                                        style = MaterialTheme.typography.labelLarge,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // JM ID (neutral muted, click to copy) + Update Date + Stats
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        val jmCode = "JM${activeComic.id.takeIf { it > 0 } ?: comicId}"
                                        Text(
                                            text = jmCode,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontWeight = FontWeight.Medium,
                                            style = MaterialTheme.typography.labelLarge,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .clickable {
                                                    clipboard.setText(AnnotatedString(jmCode))
                                                    onShowToast("已复制 $jmCode")
                                                },
                                        )
                                        val cleanDate = formatCompactDate(activeComic.addTime)
                                        if (cleanDate.isNotBlank()) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Schedule,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(14.dp),
                                                )
                                                Text(
                                                    cleanDate,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                        if (activeComic.likeCount > 0) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                            ) {
                                                Icon(
                                                    Icons.Rounded.FavoriteBorder,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(14.dp),
                                                )
                                                Text(
                                                    activeComic.likeCount.toString(),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                        if (activeComic.readCount > 0) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Visibility,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(14.dp),
                                                )
                                                Text(
                                                    activeComic.readCount.toString(),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }

                                    // Last read info
                                    if (lastHistory != null) {
                                        Text(
                                            text = "上次阅读：${lastHistory.chapterName.ifBlank { "第1话" }} · 第 ${lastHistory.pageIndex + 1} 页",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }

                                    // Primary Reading & Action Buttons (Uniform 38dp height & consistent brightness)
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        val actionHeight = 38.dp
                                        val actionShape = RoundedCornerShape(9.dp)
                                        val secondaryBg = MaterialTheme.colorScheme.surfaceContainerLow
                                        val secondaryBorder = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.9f))
                                        val secondaryContent = MaterialTheme.colorScheme.onSurface

                                        if (lastHistory != null) {
                                            Button(
                                                onClick = {
                                                    val chId = lastHistory.chapterId.takeIf { it > 0 }
                                                        ?: chapters.firstOrNull()?.id ?: activeComic.id
                                                    onStartRead(activeComic, chId, lastHistory.pageIndex, false)
                                                },
                                                shape = actionShape,
                                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                                                modifier = Modifier.height(actionHeight),
                                            ) {
                                                Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = null, modifier = Modifier.size(17.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("继续阅读", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                            }
                                            FilledTonalButton(
                                                onClick = {
                                                    val firstId = chapters.firstOrNull()?.id ?: activeComic.id
                                                    onStartRead(activeComic, firstId, 0, false)
                                                },
                                                shape = actionShape,
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                                modifier = Modifier.height(actionHeight),
                                            ) {
                                                Text("从头开始", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                            }
                                        } else {
                                            Button(
                                                onClick = {
                                                    val firstId = chapters.firstOrNull()?.id ?: activeComic.id
                                                    onStartRead(activeComic, firstId, 0, false)
                                                },
                                                shape = actionShape,
                                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                                                modifier = Modifier.height(actionHeight),
                                            ) {
                                                Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = null, modifier = Modifier.size(17.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("开始阅读", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                            }
                                        }

                                        if (chapters.size > 1) {
                                            Surface(
                                                shape = actionShape,
                                                color = secondaryBg,
                                                border = secondaryBorder,
                                                modifier = Modifier
                                                    .height(actionHeight)
                                                    .clip(actionShape)
                                                    .clickable { showChaptersModal = true },
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 14.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                ) {
                                                    Icon(Icons.AutoMirrored.Rounded.List, contentDescription = null, tint = secondaryContent, modifier = Modifier.size(17.dp))
                                                    Text("章节 (${chapters.size})", style = MaterialTheme.typography.labelLarge, color = secondaryContent, maxLines = 1)
                                                }
                                            }
                                        }

                                        Surface(
                                            shape = actionShape,
                                            color = if (isLiked) Color(0xFFFF5E7E).copy(alpha = 0.14f) else secondaryBg,
                                            border = if (isLiked) BorderStroke(0.8.dp, Color(0xFFFF5E7E).copy(alpha = 0.5f)) else secondaryBorder,
                                            modifier = Modifier
                                                .height(actionHeight)
                                                .clip(actionShape)
                                                .clickable {
                                                    if (user == null) {
                                                        onShowToast("请先登录账号")
                                                    } else {
                                                        scope.launch {
                                                            client.toggleLike(comicId)
                                                                .onSuccess {
                                                                    isLiked = !isLiked
                                                                    onShowToast(if (isLiked) "已点赞" else "已取消点赞")
                                                                }
                                                                .onFailure { onShowToast("点赞失败：${it.message}") }
                                                        }
                                                    }
                                                },
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                Icon(
                                                    imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                                    contentDescription = "点赞",
                                                    tint = if (isLiked) Color(0xFFFF5E7E) else secondaryContent,
                                                    modifier = Modifier.size(17.dp),
                                                )
                                                Text(
                                                    text = if (isLiked) "已赞" else "喜欢",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = if (isLiked) Color(0xFFFF5E7E) else secondaryContent,
                                                    maxLines = 1,
                                                )
                                            }
                                        }

                                        // Unified Split Favorite Button: exact same 38dp height & brightness as sibling buttons
                                        Surface(
                                            shape = actionShape,
                                            color = if (isFavorite) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else secondaryBg,
                                            border = if (isFavorite) BorderStroke(0.8.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)) else secondaryBorder,
                                            modifier = Modifier
                                                .height(actionHeight)
                                                .clip(actionShape)
                                                .onPointerEvent(PointerEventType.Press) { ev ->
                                                    if (ev.button == PointerButton.Secondary) openFolderPicker()
                                                },
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxHeight()
                                                        .clickable(onClick = ::toggleFavoriteAction)
                                                        .padding(start = 13.dp, end = 9.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                ) {
                                                    Icon(
                                                        imageVector = if (isFavorite) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                                                        contentDescription = "快速收藏",
                                                        tint = if (isFavorite) MaterialTheme.colorScheme.primary else secondaryContent,
                                                        modifier = Modifier.size(17.dp),
                                                    )
                                                    Text(
                                                        text = if (isFavorite) "已收藏" else "收藏",
                                                        style = MaterialTheme.typography.labelLarge,
                                                        color = if (isFavorite) MaterialTheme.colorScheme.primary else secondaryContent,
                                                        maxLines = 1,
                                                    )
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .width(0.8.dp)
                                                        .height(18.dp)
                                                        .background(
                                                            if (isFavorite) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                                                            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.9f),
                                                        ),
                                                )
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxHeight()
                                                        .clickable(onClick = ::openFolderPicker)
                                                        .padding(horizontal = 8.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.KeyboardArrowDown,
                                                        contentDescription = "选择收藏夹",
                                                        tint = if (isFavorite) MaterialTheme.colorScheme.primary else secondaryContent,
                                                        modifier = Modifier.size(17.dp),
                                                    )
                                                }
                                            }
                                        }

                                        Surface(
                                            shape = actionShape,
                                            color = secondaryBg,
                                            border = secondaryBorder,
                                            modifier = Modifier
                                                .height(actionHeight)
                                                .clip(actionShape)
                                                .clickable {
                                                    if (chapters.size <= 1) {
                                                        downloadManager.enqueueComic(activeComic, chapters)
                                                        onShowToast("已加入下载队列")
                                                    } else {
                                                        showDownloadModal = true
                                                    }
                                                },
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                Icon(Icons.Rounded.Download, contentDescription = null, tint = secondaryContent, modifier = Modifier.size(17.dp))
                                                Text("下载", style = MaterialTheme.typography.labelLarge, color = secondaryContent, maxLines = 1)
                                            }
                                        }

                                        Surface(
                                            shape = actionShape,
                                            color = secondaryBg,
                                            border = secondaryBorder,
                                            modifier = Modifier
                                                .height(actionHeight)
                                                .clip(actionShape)
                                                .clickable { showCommentsModal = true },
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = null, tint = secondaryContent, modifier = Modifier.size(16.dp))
                                                Text("评论 (${activeComic.commentCount})", style = MaterialTheme.typography.labelLarge, color = secondaryContent, maxLines = 1)
                                            }
                                        }
                                    }

                                    // Tags
                                    if (activeComic.tagList.isNotEmpty() || activeComic.workList.isNotEmpty() || activeComic.roleList.isNotEmpty()) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                                            verticalArrangement = Arrangement.spacedBy(7.dp),
                                            modifier = Modifier.padding(top = 4.dp),
                                        ) {
                                            (activeComic.workList + activeComic.roleList + activeComic.tagList).distinct().forEach { tag ->
                                                Surface(
                                                    shape = RoundedCornerShape(7.dp),
                                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                                                    modifier = Modifier.clickable { onSearchQuery("+$tag") },
                                                ) {
                                                    Text(
                                                        text = tag,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (activeComic.description.isNotBlank()) {
                                        var descExpanded by remember(activeComic.id) { mutableStateOf(false) }
                                        val isLongDesc = activeComic.description.length > 140 || activeComic.description.count { it == '\n' } >= 3
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                text = activeComic.description,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = if (descExpanded || !isLongDesc) Int.MAX_VALUE else 4,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (isLongDesc) {
                                                Text(
                                                    text = if (descExpanded) "收起简介" else "展开全部简介",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.clickable { descExpanded = !descExpanded },
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (isWide) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    DesktopAsyncCover(
                                        comicId = activeComic.id,
                                        imagePipeline = imagePipeline,
                                        modifier = Modifier
                                            .width(210.dp)
                                            .aspectRatio(0.75f)
                                            .clip(RoundedCornerShape(12.dp)),
                                    )
                                    Box(modifier = Modifier.weight(1f)) { headerContent() }
                                }
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                    DesktopAsyncCover(
                                        comicId = activeComic.id,
                                        imagePipeline = imagePipeline,
                                        modifier = Modifier
                                            .width(170.dp)
                                            .aspectRatio(0.75f)
                                            .clip(RoundedCornerShape(12.dp)),
                                    )
                                    headerContent()
                                }
                            }

                            // Related Comics Grid (inline, matching Android Hitonsee)
                            val related = remember(activeComic.relateComicList) {
                                activeComic.relateComicList.distinctBy { it.id }
                            }
                            if (related.isNotEmpty()) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(
                                        text = "相关推荐 (${related.size})",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    val cols = minOf(settings.gridColumns.coerceIn(2, 7), (containerWidth.value / 175f).toInt().coerceIn(2, 7))
                                    val rows = related.chunked(cols)
                                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                        rows.forEach { rowItems ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            ) {
                                                rowItems.forEach { rel ->
                                                    DesktopComicCoverCard(
                                                        comic = rel,
                                                        imagePipeline = imagePipeline,
                                                        onClick = { onOpenComic(rel) },
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                }
                                                repeat(cols - rowItems.size) {
                                                    Spacer(Modifier.weight(1f))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        DesktopFastScrollbar(scrollState)
                    }
                }
            }
        }

        // Chapters Picker Modal
        if (activeComic != null) {
            DesktopModalOverlay(
                visible = showChaptersModal,
                onDismiss = { showChaptersModal = false },
                maxWidthDp = 500,
            ) {
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("选择章节 (${chapters.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { showChaptersModal = false }) {
                            Icon(Icons.Rounded.Close, contentDescription = "关闭")
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(chapters, key = { it.id }) { ch ->
                            val isLast = lastHistory?.chapterId == ch.id
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isLast) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showChaptersModal = false
                                        onStartRead(activeComic, ch.id, 0, false)
                                    },
                            ) {
                                Text(
                                    text = ch.name,
                                    color = if (isLast) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Multi-Chapter Download Picker Modal
            DesktopModalOverlay(
                visible = showDownloadModal,
                onDismiss = { showDownloadModal = false },
                maxWidthDp = 500,
            ) {
                val selectedIds = remember(showDownloadModal) {
                    mutableStateListOf<Int>().apply { addAll(chapters.map { it.id }) }
                }
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("选择下载章节", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = {
                            if (selectedIds.size == chapters.size) selectedIds.clear()
                            else {
                                selectedIds.clear()
                                selectedIds.addAll(chapters.map { it.id })
                            }
                        }) {
                            Text(if (selectedIds.size == chapters.size) "取消全选" else "全选")
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(chapters, key = { it.id }) { ch ->
                            val checked = ch.id in selectedIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        if (checked) selectedIds.remove(ch.id) else selectedIds.add(ch.id)
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = {
                                        if (it) { if (ch.id !in selectedIds) selectedIds.add(ch.id) }
                                        else selectedIds.remove(ch.id)
                                    },
                                )
                                Text(ch.name, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        TextButton(onClick = { showDownloadModal = false }) { Text("取消") }
                        Button(
                            enabled = selectedIds.isNotEmpty(),
                            onClick = {
                                val chosen = chapters.filter { it.id in selectedIds }
                                downloadManager.enqueueComic(activeComic, chosen)
                                showDownloadModal = false
                                onShowToast("已创建 ${chosen.size} 个下载任务")
                            },
                        ) {
                            Text("开始下载 (${selectedIds.size})")
                        }
                    }
                }
            }

            // Folder Picker Modal (Right-click on Favorite)
            DesktopModalOverlay(
                visible = showFolderPicker,
                onDismiss = { showFolderPicker = false },
                maxWidthDp = 380,
            ) {
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("收藏到指定文件夹", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    val entries = favoriteFolders.entries.toList().ifEmpty { listOf(java.util.AbstractMap.SimpleEntry("0", "默认收藏夹")) }
                    entries.forEach { (fid, fname) ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showFolderPicker = false
                                    scope.launch {
                                        val op = if (isFavorite) client.moveFavorite(comicId, fid)
                                        else client.toggleFavorite(comicId, fid)
                                        op.onSuccess {
                                            isFavorite = true
                                            onShowToast("已保存到「$fname」")
                                        }.onFailure {
                                            onShowToast("保存失败：${it.message}")
                                        }
                                    }
                                },
                        ) {
                            Text(fname, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                        }
                    }
                }
            }

            // Comments Modal (on-demand popup matching Android Hitonsee!)
            if (showCommentsModal) {
                DesktopCommentsModal(
                    comicId = activeComic.id,
                    client = client,
                    imagePipeline = imagePipeline,
                    blockedKeywords = settings.blockedCommentKeywords,
                    isLoggedIn = user != null,
                    onDismiss = { showCommentsModal = false },
                    onShowToast = onShowToast,
                )
            }
        }
    }
}

@Composable
private fun DesktopCommentsModal(
    comicId: Int,
    client: DesktopJmClient,
    imagePipeline: DesktopImagePipeline,
    blockedKeywords: List<String>,
    isLoggedIn: Boolean,
    onDismiss: () -> Unit,
    onShowToast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var comments by remember { mutableStateOf<List<Comment>>(emptyList()) }
    var total by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(1) }
    var loading by remember { mutableStateOf(true) }
    var draft by remember { mutableStateOf("") }
    var replyTarget by remember { mutableStateOf<Comment?>(null) }
    var sending by remember { mutableStateOf(false) }

    val lowerKeywords = remember(blockedKeywords) { blockedKeywords.map { it.lowercase() }.filter { it.isNotBlank() } }

    suspend fun load(p: Int) {
        loading = true
        client.fetchComments(comicId, p)
            .onSuccess { (t, list) ->
                total = t
                val filtered = if (lowerKeywords.isEmpty()) list else list.filterNot { c ->
                    val plain = Jsoup.parse(c.content).text().lowercase()
                    lowerKeywords.any { kw -> plain.contains(kw) }
                }
                comments = if (p == 1) filtered else (comments + filtered).distinctBy { it.identityKey }
                page = p
            }
            .onFailure { onShowToast("评论加载失败：${it.message}") }
        loading = false
    }

    LaunchedEffect(comicId) { load(1) }

    DesktopModalOverlay(visible = true, onDismiss = onDismiss, maxWidthDp = 620) {
        Column(modifier = Modifier.fillMaxWidth().heightIn(min = 420.dp, max = 640.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("评论区 ($total)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, contentDescription = "关闭") }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (loading && comments.isEmpty()) {
                    DesktopLoadingCenter("正在加载评论...")
                } else if (comments.isEmpty()) {
                    DesktopEmptyOrError("暂无评论")
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(comments, key = { it.identityKey }) { c ->
                            CommentRowCard(
                                comment = c,
                                imagePipeline = imagePipeline,
                                onReply = { replyTarget = c },
                            )
                        }
                        if (comments.size < total) {
                            item {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    TextButton(
                                        enabled = !loading,
                                        onClick = { scope.launch { load(page + 1) } },
                                    ) {
                                        Text(if (loading) "加载中..." else "加载更多评论")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // Comment Composer
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                replyTarget?.let { rt ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "回复 @${rt.nickname}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "取消",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clickable { replyTarget = null },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        placeholder = { Text(if (isLoggedIn) "发表评论..." else "请先登录账号再评论") },
                        enabled = isLoggedIn && !sending,
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        enabled = isLoggedIn && !sending && draft.isNotBlank(),
                        onClick = {
                            val text = draft.trim()
                            sending = true
                            scope.launch {
                                client.postComment(comicId, text, replyTarget?.id)
                                    .onSuccess {
                                        draft = ""
                                        replyTarget = null
                                        onShowToast("评论已发送")
                                        load(1)
                                    }
                                    .onFailure { onShowToast("发送失败：${it.message}") }
                                sending = false
                            }
                        },
                    ) {
                        if (sending) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        else Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "发送", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentRowCard(
    comment: Comment,
    imagePipeline: DesktopImagePipeline,
    onReply: () -> Unit,
) {
    val cleanText = remember(comment.content) { Jsoup.parse(comment.content).text() }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopAsyncAvatar(
                    avatarUrl = comment.avatar,
                    imagePipeline = imagePipeline,
                    modifier = Modifier.size(28.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(comment.nickname, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(comment.time, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    "回复",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(onClick = onReply).padding(4.dp),
                )
            }
            Text(cleanText, style = MaterialTheme.typography.bodyMedium)
            if (comment.replyCommentList.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    comment.replyCommentList.forEach { reply ->
                        val replyText = remember(reply.content) { Jsoup.parse(reply.content).text() }
                        Text(
                            "${reply.nickname}：$replyText",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

private fun formatCompactDate(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return ""
    val epoch = trimmed.toLongOrNull()
    if (epoch != null && epoch > 100_000_000L) {
        val millis = if (epoch > 10_000_000_000L) epoch else epoch * 1000L
        return java.time.Instant.ofEpochMilli(millis)
            .atZone(java.time.ZoneId.systemDefault())
            .toLocalDate()
            .toString()
    }
    return trimmed.take(10)
}
