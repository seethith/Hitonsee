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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Numbers
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.desktop.core.DesktopImagePipeline
import com.par9uet.jm.desktop.core.DesktopJmClient
import com.par9uet.jm.desktop.core.DesktopStorage
import io.github.jukomu.jmcomic.api.enums.OrderBy
import io.github.jukomu.jmcomic.api.enums.TimeOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val searchOrderOptions = listOf(
    OrderBy.LATEST to "最新",
    OrderBy.MOST_VIEWED to "最多浏览",
    OrderBy.MOST_LIKED to "最多喜欢",
    OrderBy.MOST_IMAGES to "最多图片",
)

private val searchTimeOptions = listOf(
    TimeOption.ALL to "全部时间",
    TimeOption.TODAY to "今日",
    TimeOption.WEEK to "本周",
    TimeOption.MONTH to "本月",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopSearchScreen(
    initialQuery: String,
    client: DesktopJmClient,
    imagePipeline: DesktopImagePipeline,
    storage: DesktopStorage,
    onBack: () -> Unit,
    onOpenComic: (Comic) -> Unit,
    onOpenComicId: (Int) -> Unit,
    onShowToast: (String) -> Unit,
) {
    val settings by storage.settings.collectAsState()
    val history by storage.history.collectAsState()
    val readIds = remember(history) { history.map { it.comicId }.toSet() }
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }

    var input by remember(initialQuery) { mutableStateOf(initialQuery) }
    var activeQuery by remember(initialQuery) { mutableStateOf(initialQuery.trim()) }
    var orderBy by remember { mutableStateOf(OrderBy.LATEST) }
    var timeOption by remember { mutableStateOf(TimeOption.ALL) }

    var hotTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var comics by remember { mutableStateOf<List<Comic>>(emptyList()) }
    var currentPage by remember { mutableIntStateOf(1) }
    var totalPages by remember { mutableIntStateOf(1) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var loadMoreFailedPage by remember { mutableIntStateOf(-1) }
    var lastLoadMoreMs by remember { mutableStateOf(0L) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var showExtractDialog by remember { mutableStateOf(false) }
    var extractText by remember { mutableStateOf("") }

    val gridState = rememberLazyGridState()

    val directJmId = remember(input) {
        val cleaned = input.trim().removePrefix("JM").removePrefix("jm")
        if (cleaned.length in 4..8 && cleaned.all { it.isDigit() }) cleaned.toIntOrNull() else null
    }

    suspend fun runSearch(query: String, page: Int) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        if (page == 1) {
            storage.addSearchHistory(trimmed)
            loading = true
            errorMsg = null
            loadMoreFailedPage = -1
        } else {
            if (loadingMore || page > totalPages || page == loadMoreFailedPage) return
            loadingMore = true
        }
        try {
            val res = client.searchComics(trimmed, orderBy, timeOption, page).getOrThrow()
            comics = if (page == 1) res.comics else (comics + res.comics).distinctBy { it.id }
            currentPage = res.currentPage
            totalPages = res.totalPages
            loadMoreFailedPage = -1
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            if (page == 1) {
                errorMsg = t.message ?: "搜索失败"
            } else {
                loadMoreFailedPage = page
                onShowToast("加载更多失败，请稍后重试")
            }
        } finally {
            loading = false
            loadingMore = false
        }
    }

    LaunchedEffect(Unit) {
        runCatching { hotTags = client.fetchHotTags().getOrDefault(emptyList()) }
        if (initialQuery.isBlank()) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    LaunchedEffect(activeQuery, orderBy, timeOption) {
        if (activeQuery.isNotBlank()) {
            if (comics.isNotEmpty() && gridState.layoutInfo.totalItemsCount > 0) {
                gridState.scrollToItem(0)
            }
            runSearch(activeQuery, 1)
        }
    }

    // Continuous infinite pagination via snapshotFlow + scope.launch (immune to loadingMore cancellation)
    LaunchedEffect(gridState) {
        snapshotFlow {
            val info = gridState.layoutInfo
            val total = info.totalItemsCount
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val canTrigger = activeQuery.isNotBlank() &&
                total > 0 &&
                last >= total - 4 &&
                !loading &&
                !loadingMore &&
                currentPage < totalPages &&
                currentPage + 1 != loadMoreFailedPage
            if (canTrigger) currentPage + 1 else -1
        }.collect { nextPage ->
            if (nextPage > 1 && activeQuery.isNotBlank() && !loading && !loadingMore) {
                val now = System.currentTimeMillis()
                val waitMs = 400L - (now - lastLoadMoreMs)
                if (waitMs > 0L) delay(waitMs)
                if (activeQuery.isNotBlank() && !loading && !loadingMore && currentPage + 1 == nextPage && nextPage <= totalPages) {
                    lastLoadMoreMs = System.currentTimeMillis()
                    scope.launch { runSearch(activeQuery, nextPage) }
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.fillMaxSize()) {
            DesktopSubTopBar(
                title = "搜索",
                onBack = onBack,
                actions = {
                    IconButton(onClick = { showExtractDialog = true }) {
                        Icon(
                            imageVector = Icons.Rounded.Numbers,
                            contentDescription = "提取 JM 编码",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                },
            )

            // Search Bar Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(19.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (input.isEmpty()) {
                                Text(
                                    text = "漫画名 / 作者 / +标签 / JM号",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            BasicTextField(
                                value = input,
                                onValueChange = { input = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 14.sp,
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = {
                                        val q = input.trim()
                                        if (q.isNotBlank()) activeQuery = q
                                    },
                                ),
                                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                            )
                        }
                        if (input.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    input = ""
                                    activeQuery = ""
                                    comics = emptyList()
                                },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "清空", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .height(44.dp)
                        .clickable {
                            val q = input.trim()
                            if (q.isNotBlank()) activeQuery = q
                        },
                ) {
                    Box(modifier = Modifier.padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                        Text(
                            "搜索",
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }

                if (directJmId != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .height(44.dp)
                            .clickable { onOpenComicId(directJmId) },
                    ) {
                        Box(modifier = Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                            Text(
                                "直达 JM$directJmId",
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }

            if (activeQuery.isBlank()) {
                // History & Hot Tags
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    if (settings.searchHistory.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("搜索历史", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.weight(1f))
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { storage.clearSearchHistory() }
                                        .padding(horizontal = 6.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text("清空", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                settings.searchHistory.forEach { item ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .clickable {
                                                    input = item
                                                    activeQuery = item
                                                }
                                                .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text(item, style = MaterialTheme.typography.bodySmall)
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "删除",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .clickable { storage.removeSearchHistory(item) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (hotTags.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.LocalFireDepartment,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text("热门搜索", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                hotTags.forEach { tag ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                        modifier = Modifier.clickable {
                                            input = tag
                                            activeQuery = tag
                                        },
                                    ) {
                                        Text(
                                            tag,
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // Sort & Time Filter Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    searchOrderOptions.forEach { (ord, label) ->
                        val active = orderBy == ord
                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = if (active) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.clickable { orderBy = ord },
                        ) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    searchTimeOptions.forEach { (tm, label) ->
                        val active = timeOption == tm
                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = if (active) MaterialTheme.colorScheme.secondaryContainer
                            else Color.Transparent,
                            modifier = Modifier.clickable { timeOption = tm },
                        ) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    val cols = remember(maxWidth, settings.gridColumns) {
                        minOf(settings.gridColumns.coerceIn(2, 8), (maxWidth.value / 175f).toInt().coerceIn(2, 8))
                    }
                    when {
                        loading && comics.isEmpty() -> DesktopLoadingCenter("正在搜索「$activeQuery」...")
                        errorMsg != null && comics.isEmpty() -> DesktopEmptyOrError(
                            message = errorMsg ?: "搜索失败",
                            actionLabel = "重试",
                            onAction = { scope.launch { runSearch(activeQuery, 1) } },
                        )
                        comics.isEmpty() -> DesktopEmptyOrError("未找到相关漫画")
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
                                    items(comics, key = { it.id }) { comic ->
                                        DesktopComicCoverCard(
                                            comic = comic,
                                            imagePipeline = imagePipeline,
                                            badgeText = if (comic.id in readIds) "已读" else null,
                                            onClick = { onOpenComic(comic) },
                                        )
                                    }
                                    if (loadingMore && !isDesktopWindows) {
                                        item(span = { GridItemSpan(maxLineSpan) }) {
                                            Box(
                                                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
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
        }

        // JM Code Extractor Modal
        DesktopModalOverlay(
            visible = showExtractDialog,
            onDismiss = { showExtractDialog = false },
            maxWidthDp = 460,
        ) {
            val extractedIds = remember(extractText) {
                Regex("\\d{5,8}").findAll(extractText).mapNotNull { it.value.toIntOrNull() }.distinct().toList()
            }
            Column(
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("提取 JM 编码", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = extractText,
                    onValueChange = { extractText = it },
                    placeholder = { Text("粘贴包含车牌号的任意文本...") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (extractedIds.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        extractedIds.forEach { id ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.clickable {
                                    showExtractDialog = false
                                    onOpenComicId(id)
                                },
                            ) {
                                Text(
                                    "打开 JM$id",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { showExtractDialog = false }) { Text("关闭") }
                }
            }
        }
    }
}
