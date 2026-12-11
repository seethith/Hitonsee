package com.par9uet.jm.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.data.models.ComicChapter
import com.par9uet.jm.data.models.Comment
import com.par9uet.jm.desktop.core.DesktopDinnerArticle
import com.par9uet.jm.desktop.core.DesktopDinnerSummary
import com.par9uet.jm.desktop.core.DesktopDownloadManager
import com.par9uet.jm.desktop.core.DesktopDownloadedComic
import com.par9uet.jm.desktop.core.DesktopImagePipeline
import com.par9uet.jm.desktop.core.DesktopJmClient
import com.par9uet.jm.desktop.core.DesktopSignInDetail
import com.par9uet.jm.desktop.core.DesktopStorage
import com.par9uet.jm.desktop.core.DesktopWeeklyMeta
import com.par9uet.jm.utils.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.awt.Desktop
import java.io.File

// ---------------------------------------------------------------------------
// 1. Weekly Picks Screen (每周必看)
// ---------------------------------------------------------------------------
@Composable
fun DesktopWeeklyScreen(
    client: DesktopJmClient,
    imagePipeline: DesktopImagePipeline,
    storage: DesktopStorage,
    onBack: () -> Unit,
    onOpenComic: (Comic) -> Unit,
) {
    val settings by storage.settings.collectAsState()
    val history by storage.history.collectAsState()
    val readIds = remember(history) { history.map { it.comicId }.toSet() }
    val scope = rememberCoroutineScope()

    var meta by remember { mutableStateOf<DesktopWeeklyMeta?>(null) }
    var selectedPeriodIdx by remember { mutableIntStateOf(0) }
    var periodMenuExpanded by remember { mutableStateOf(false) }
    var comics by remember { mutableStateOf<List<Comic>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshSuccess by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val gridState = rememberLazyGridState()

    suspend fun loadPeriod(periodId: String, isRefresh: Boolean = false) {
        loading = true
        errorMsg = null
        client.fetchWeeklyDetail(periodId)
            .onSuccess {
                comics = it
                if (isRefresh) {
                    refreshSuccess = true
                    delay(650L)
                    refreshSuccess = false
                }
            }
            .onFailure { errorMsg = it.message ?: "加载周刊榜单失败" }
        loading = false
    }

    LaunchedEffect(Unit) {
        loading = true
        client.fetchWeeklyMeta()
            .onSuccess { m ->
                meta = m
                val first = m.periods.firstOrNull()
                if (first != null) loadPeriod(first.id)
                else loading = false
            }
            .onFailure {
                errorMsg = it.message ?: "加载每周必看目录失败"
                loading = false
            }
    }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val activePeriod = meta?.periods?.getOrNull(selectedPeriodIdx)
        val activePeriodLabel = activePeriod?.let {
            listOf(it.title.trim(), it.time.trim()).filter { s -> s.isNotBlank() }.joinToString(" · ")
                .ifBlank { "第 ${it.id} 期" }
        }
        DesktopSubTopBar(
            title = "每周必看",
            subtitle = activePeriodLabel,
            onBack = onBack,
            actions = {
                DesktopRefreshActionButton(
                    refreshing = loading,
                    successFlash = refreshSuccess,
                    onRefresh = { activePeriod?.let { scope.launch { loadPeriod(it.id, isRefresh = true) } } },
                )
                val periods = meta?.periods.orEmpty()
                if (periods.isNotEmpty()) {
                    Box {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.clickable { periodMenuExpanded = true },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    activePeriodLabel ?: "选择期数",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 220.dp),
                                )
                                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                        DropdownMenu(
                            expanded = periodMenuExpanded,
                            onDismissRequest = { periodMenuExpanded = false },
                        ) {
                            periods.forEachIndexed { idx, p ->
                                val itemLabel = listOf(p.title.trim(), p.time.trim())
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · ")
                                    .ifBlank { "第 ${p.id} 期" }
                                DropdownMenuItem(
                                    text = { Text(itemLabel) },
                                    onClick = {
                                        selectedPeriodIdx = idx
                                        periodMenuExpanded = false
                                        scope.launch { loadPeriod(p.id) }
                                    },
                                )
                            }
                        }
                    }
                }
            },
        )

        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val cols = minOf(settings.gridColumns.coerceIn(2, 8), (maxWidth.value / 175f).toInt().coerceIn(2, 8))
            when {
                loading -> DesktopLoadingCenter("正在加载每周必看...")
                errorMsg != null -> DesktopEmptyOrError(
                    message = errorMsg ?: "加载失败",
                    actionLabel = "重试",
                    onAction = {
                        activePeriod?.let { scope.launch { loadPeriod(it.id) } }
                    },
                )
                comics.isEmpty() -> DesktopEmptyOrError("本期暂无推荐漫画")
                else -> {
                    DesktopMacPullToRefreshBox(
                        isRefreshing = loading,
                        atTop = { gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0 },
                        onRefresh = { activePeriod?.let { loadPeriod(it.id, isRefresh = true) } },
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
                            items(comics, key = { it.id }) { comic ->
                                DesktopComicCoverCard(
                                    comic = comic,
                                    imagePipeline = imagePipeline,
                                    badgeText = if (comic.id in readIds) "已读" else null,
                                    onClick = { onOpenComic(comic) },
                                )
                            }
                        }
                        DesktopFastScrollbar(gridState)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 2. Dinner Articles Screen (绅夜食堂)
// ---------------------------------------------------------------------------
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopDinnerScreen(
    client: DesktopJmClient,
    imagePipeline: DesktopImagePipeline,
    onBack: () -> Unit,
    onOpenComicId: (Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var articles by remember { mutableStateOf<List<DesktopDinnerSummary>>(emptyList()) }
    var total by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(1) }
    var loading by remember { mutableStateOf(true) }
    var refreshSuccess by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var activeArticle by remember { mutableStateOf<DesktopDinnerArticle?>(null) }
    var loadingArticle by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    suspend fun loadPage(p: Int, isRefresh: Boolean = false) {
        loading = true
        errorMsg = null
        client.fetchDinnerList(p)
            .onSuccess { (cnt, list) ->
                total = cnt
                articles = if (p == 1) list else (articles + list).distinctBy { it.id }
                page = p
                if (isRefresh) {
                    refreshSuccess = true
                    delay(650L)
                    refreshSuccess = false
                }
            }
            .onFailure {
                if (p == 1) errorMsg = it.message ?: "绅夜食堂加载失败"
            }
        loading = false
    }

    LaunchedEffect(Unit) { loadPage(1) }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val opened = activeArticle
        if (opened != null) {
            DesktopSubTopBar(
                title = opened.title,
                subtitle = opened.date,
                onBack = { activeArticle = null },
            )
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (opened.linkedComicIds.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("文中关联漫画", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    opened.linkedComicIds.forEach { cid ->
                                        Surface(
                                            shape = RoundedCornerShape(7.dp),
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            modifier = Modifier.clickable { onOpenComicId(cid) },
                                        ) {
                                            Text(
                                                "打开 JM$cid",
                                                color = MaterialTheme.colorScheme.primary,
                                                style = MaterialTheme.typography.labelMedium,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    opened.blocks.forEach { block ->
                        block.imageUrl?.let { url ->
                            DesktopArticleImage(url = url, imagePipeline = imagePipeline)
                        }
                        block.text?.let { txt ->
                            Text(
                                text = txt,
                                style = MaterialTheme.typography.bodyLarge,
                                lineHeight = 25.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        } else {
            DesktopSubTopBar(
                title = "绅夜食堂",
                subtitle = if (total > 0) "共 $total 篇" else null,
                onBack = onBack,
                actions = {
                    DesktopRefreshActionButton(
                        refreshing = loading,
                        successFlash = refreshSuccess,
                        onRefresh = { scope.launch { loadPage(1, isRefresh = true) } },
                    )
                },
            )
            DesktopMacPullToRefreshBox(
                isRefreshing = loading,
                atTop = { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 },
                onRefresh = { loadPage(1, isRefresh = true) },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                when {
                    loading && articles.isEmpty() -> DesktopLoadingCenter("正在加载绅夜食堂...")
                    loadingArticle -> DesktopLoadingCenter("正在打开文章...")
                    errorMsg != null && articles.isEmpty() -> DesktopEmptyOrError(
                        message = errorMsg ?: "加载失败",
                        actionLabel = "重试",
                        onAction = { scope.launch { loadPage(1) } },
                    )
                    articles.isEmpty() -> DesktopEmptyOrError("暂无文章")
                    else -> {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(articles, key = { it.id }) { item ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            loadingArticle = true
                                            scope.launch {
                                                client.fetchDinnerArticle(item.id)
                                                    .onSuccess { activeArticle = it }
                                                loadingArticle = false
                                            }
                                        },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (item.coverUrl.isNotBlank()) {
                                            DesktopArticleImage(
                                                url = item.coverUrl,
                                                imagePipeline = imagePipeline,
                                                modifier = Modifier
                                                    .width(120.dp)
                                                    .height(76.dp)
                                                    .clip(RoundedCornerShape(8.dp)),
                                                contentScale = ContentScale.Crop,
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(
                                                item.title,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (item.date.isNotBlank()) {
                                                Text(
                                                    item.date,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            if (articles.size < total) {
                                item {
                                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                        TextButton(enabled = !loading, onClick = { scope.launch { loadPage(page + 1) } }) {
                                            Text(if (loading) "加载中..." else "加载更多文章")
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
    }
}

@Composable
private fun DesktopArticleImage(
    url: String,
    imagePipeline: DesktopImagePipeline,
    modifier: Modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)),
    contentScale: ContentScale = ContentScale.FillWidth,
) {
    var bmp by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url) {
        failed = false
        bmp = imagePipeline.loadGenericUrl(url)
        if (bmp == null) failed = true
    }
    val loaded = bmp
    if (loaded != null) {
        val ratio = (loaded.width.toFloat() / loaded.height.coerceAtLeast(1).toFloat()).coerceIn(0.3f, 3.5f)
        Image(
            bitmap = loaded,
            contentDescription = null,
            contentScale = contentScale,
            modifier = if (contentScale == ContentScale.FillWidth) modifier.aspectRatio(ratio) else modifier,
        )
    } else if (!failed) {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainer),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(strokeWidth = 1.5.dp, modifier = Modifier.size(16.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// 3. My Comments Screen (我的评论)
// ---------------------------------------------------------------------------
@Composable
fun DesktopMyCommentsScreen(
    client: DesktopJmClient,
    onBack: () -> Unit,
    onOpenComicId: (Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var comments by remember { mutableStateOf<List<Comment>>(emptyList()) }
    var total by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(1) }
    var loading by remember { mutableStateOf(true) }
    var refreshSuccess by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    suspend fun load(p: Int, isRefresh: Boolean = false) {
        loading = true
        errorMsg = null
        client.fetchUserComments(p)
            .onSuccess { (t, list) ->
                total = t
                comments = if (p == 1) list else (comments + list).distinctBy { it.identityKey }
                page = p
                if (isRefresh) {
                    refreshSuccess = true
                    delay(650L)
                    refreshSuccess = false
                }
            }
            .onFailure {
                if (p == 1) errorMsg = it.message ?: "我的评论加载失败"
            }
        loading = false
    }

    LaunchedEffect(Unit) { load(1) }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        DesktopSubTopBar(
            title = "我的评论",
            subtitle = if (total > 0) "共 $total 条" else null,
            onBack = onBack,
            actions = {
                DesktopRefreshActionButton(
                    refreshing = loading,
                    successFlash = refreshSuccess,
                    onRefresh = { scope.launch { load(1, isRefresh = true) } },
                )
            },
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading && comments.isEmpty() -> DesktopLoadingCenter("正在加载我的评论...")
                errorMsg != null && comments.isEmpty() -> DesktopEmptyOrError(errorMsg ?: "加载失败", "重试") {
                    scope.launch { load(1) }
                }
                comments.isEmpty() -> DesktopEmptyOrError("你还没有发表过评论")
                else -> {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(comments, key = { it.identityKey }) { c ->
                            val clean = remember(c.content) { Jsoup.parse(c.content).text() }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = c.comicId > 0) { onOpenComicId(c.comicId) },
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            c.sourceComicName.ifBlank { if (c.comicId > 0) "JM${c.comicId}" else "评论" },
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            c.time,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Text(clean, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                        if (comments.size < total) {
                            item {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    TextButton(enabled = !loading, onClick = { scope.launch { load(page + 1) } }) {
                                        Text(if (loading) "加载中..." else "加载更多评论")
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
}

// ---------------------------------------------------------------------------
// 4. Daily Sign-in Screen (每日签到)
// ---------------------------------------------------------------------------
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopSignInScreen(
    client: DesktopJmClient,
    onBack: () -> Unit,
    onShowToast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<DesktopSignInDetail?>(null) }
    var loading by remember { mutableStateOf(true) }
    var signing by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    suspend fun loadStatus() {
        loading = true
        errorMsg = null
        client.fetchDailySignInDetail()
            .onSuccess { detail = it }
            .onFailure { errorMsg = it.message ?: "获取签到信息失败" }
        loading = false
    }

    LaunchedEffect(Unit) { loadStatus() }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        DesktopSubTopBar(title = "每日签到", onBack = onBack)
        when {
            loading -> DesktopLoadingCenter("正在加载签到活动...")
            errorMsg != null -> DesktopEmptyOrError(errorMsg ?: "加载失败", "重试") {
                scope.launch { loadStatus() }
            }
            detail != null -> {
                val info = detail!!
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Column(
                        modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Rounded.CalendarMonth, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Text(info.eventName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                }
                                if (info.progress.isNotBlank()) {
                                    Text("当前进度：${info.progress}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                                }
                                Text(info.rewardSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(4.dp))
                                Button(
                                    enabled = !signing,
                                    onClick = {
                                        signing = true
                                        scope.launch {
                                            client.performDailySignIn(info.dailyId)
                                                .onSuccess {
                                                    onShowToast("今日签到成功！")
                                                    loadStatus()
                                                }
                                                .onFailure { onShowToast("签到结果：${it.message}") }
                                            signing = false
                                        }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    if (signing) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                    else Text("立即签到")
                                }
                            }
                        }

                        if (info.days.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text("本月签到记录", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        info.days.forEach { d ->
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (d.signed) MaterialTheme.colorScheme.primaryContainer
                                                else MaterialTheme.colorScheme.surfaceContainer,
                                                border = BorderStroke(
                                                    0.5.dp,
                                                    if (d.signed) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                                                    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                                ),
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    if (d.signed) {
                                                        Icon(
                                                            Icons.Rounded.CheckCircle,
                                                            contentDescription = null,
                                                            tint = Color(0xFF34D399),
                                                            modifier = Modifier.size(14.dp),
                                                        )
                                                    }
                                                    Text(
                                                        text = d.date.ifBlank { "第${d.dayNumber}天" } + if (d.bonus) " ★" else "",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = if (d.signed) MaterialTheme.colorScheme.primary
                                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 5. Offline Downloaded Comic Detail Screen (离线漫画详情页)
// ---------------------------------------------------------------------------
@Composable
fun DesktopDownloadDetailScreen(
    downloaded: DesktopDownloadedComic,
    imagePipeline: DesktopImagePipeline,
    storage: DesktopStorage,
    downloadManager: DesktopDownloadManager,
    onBack: () -> Unit,
    onStartOfflineRead: (comic: Comic, chapterId: Int) -> Unit,
    onOpenOnlineDetail: (Int) -> Unit,
    onShowToast: (String) -> Unit,
) {
    val comicDir = remember(downloaded.comicId) { File(storage.downloadDir(), "JM${downloaded.comicId}") }
    var sizeBytes by remember(downloaded.comicId) { mutableLongStateOf(0L) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val comicModel = remember(downloaded) {
        Comic.create(downloaded.comicId, downloaded.title, downloaded.authors).copy(
            tagList = downloaded.tags,
            comicChapterList = downloaded.chapters.map { ComicChapter(it.chapterId, it.chapterName) },
        )
    }

    LaunchedEffect(comicDir) {
        sizeBytes = withContext(Dispatchers.IO) {
            if (!comicDir.exists()) 0L else comicDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.fillMaxSize()) {
            DesktopSubTopBar(
                title = downloaded.title,
                subtitle = "已下载 ${downloaded.chapters.size} 章 · ${formatBytes(sizeBytes)}",
                onBack = onBack,
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.Top) {
                    DesktopAsyncCover(
                        comicId = downloaded.comicId,
                        imagePipeline = imagePipeline,
                        localCoverFile = downloadManager.localCoverFile(downloaded.comicId),
                        modifier = Modifier.width(160.dp).aspectRatio(0.75f).clip(RoundedCornerShape(10.dp)),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(downloaded.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("JM${downloaded.comicId}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                        if (downloaded.authors.isNotEmpty()) {
                            Text(downloaded.authors.joinToString(", "), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val totalPages = downloaded.chapters.sumOf { it.pageFiles.size }
                        Text(
                            "共 ${downloaded.chapters.size} 章 · $totalPages 张图片 · 占用 ${formatBytes(sizeBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "目录：${comicDir.absolutePath}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
                            Button(
                                onClick = {
                                    val firstCh = downloaded.chapters.firstOrNull()?.chapterId ?: downloaded.comicId
                                    onStartOfflineRead(comicModel, firstCh)
                                },
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("离线阅读")
                            }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        if (Desktop.isDesktopSupported() && comicDir.exists()) Desktop.getDesktop().open(comicDir)
                                    }.onFailure { onShowToast("无法打开目录：${it.message}") }
                                },
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("打开目录")
                            }
                            OutlinedButton(
                                onClick = { onOpenOnlineDetail(downloaded.comicId) },
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("在线详情")
                            }
                            TextButton(onClick = { showDeleteConfirm = true }) {
                                Text("删除本地文件", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                Text("已下载章节 (${downloaded.chapters.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    downloaded.chapters.forEach { ch ->
                        Surface(
                            shape = RoundedCornerShape(9.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onStartOfflineRead(comicModel, ch.chapterId) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(ch.chapterName, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                                Text(
                                    "${ch.pageFiles.size} 页",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        DesktopConfirmDialog(
            visible = showDeleteConfirm,
            title = "删除离线漫画",
            message = "确定要删除《${downloaded.title}》的本地下载文件吗？",
            confirmText = "删除",
            destructive = true,
            onConfirm = {
                showDeleteConfirm = false
                storage.removeDownload(downloaded.comicId)
                onShowToast("已删除本地下载")
                onBack()
            },
            onDismiss = { showDeleteConfirm = false },
        )
    }
}
