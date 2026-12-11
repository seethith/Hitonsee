package com.par9uet.jm.desktop.ui

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.desktop.core.DesktopImagePipeline
import com.par9uet.jm.desktop.core.DesktopJmClient
import com.par9uet.jm.desktop.core.DesktopLog
import com.par9uet.jm.desktop.core.DesktopPromoteSection
import com.par9uet.jm.desktop.core.DesktopStorage
import io.github.jukomu.jmcomic.api.enums.Category
import io.github.jukomu.jmcomic.api.enums.OrderBy
import io.github.jukomu.jmcomic.api.enums.TimeOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class HomePrimaryTab(val label: String) {
    DISCOVER("发现"),
    RANKING("排行"),
    CATEGORY("分类"),
}

enum class DiscoverMode(val label: String) {
    PROMOTE("推荐"),
    LATEST("最新"),
    GUESS("猜你喜欢"),
    RANDOM("随机推荐"),
}

data class RankingPreset(
    val label: String,
    val orderBy: OrderBy,
    val timeOption: TimeOption,
)

private val rankingPresets = listOf(
    RankingPreset("日榜", OrderBy.MOST_VIEWED, TimeOption.TODAY),
    RankingPreset("周榜", OrderBy.MOST_VIEWED, TimeOption.WEEK),
    RankingPreset("月榜", OrderBy.MOST_VIEWED, TimeOption.MONTH),
    RankingPreset("总榜", OrderBy.MOST_VIEWED, TimeOption.ALL),
    RankingPreset("最多喜欢", OrderBy.MOST_LIKED, TimeOption.ALL),
    RankingPreset("最多图片", OrderBy.MOST_IMAGES, TimeOption.ALL),
)

private val categoryItems: List<Pair<Category, String>> = listOf(
    Category.ALL to "全部",
    Category.DOUJIN to "同人",
    Category.SINGLE to "单本",
    Category.SHORT to "短篇",
    Category.OTHER to "其他",
    Category.KOREAN to "韩漫",
    Category.AMERICAN to "美漫",
    Category.COSPLAY to "Cosplay",
    Category.IMAGE_3D to "3D",
)

private val sortItems: List<Pair<OrderBy, String>> = listOf(
    OrderBy.LATEST to "最新",
    OrderBy.MOST_VIEWED to "最多浏览",
    OrderBy.MOST_LIKED to "最多喜欢",
    OrderBy.MOST_IMAGES to "最多图片",
)

@Composable
fun DesktopHomeScreen(
    client: DesktopJmClient,
    imagePipeline: DesktopImagePipeline,
    storage: DesktopStorage,
    refreshSignal: Int,
    onOpenSearch: () -> Unit,
    onOpenDinner: () -> Unit,
    onOpenWeekly: () -> Unit,
    onOpenComic: (Comic) -> Unit,
    onShowToast: (String) -> Unit,
) {
    val settings by storage.settings.collectAsState()
    val history by storage.history.collectAsState()
    val readIds = remember(history) { history.map { it.comicId }.toSet() }
    val blockedSet = remember(settings.blockedTags) { settings.blockedTags.map { it.lowercase() }.toSet() }
    val scope = rememberCoroutineScope()

    var primaryTab by remember { mutableStateOf(HomePrimaryTab.DISCOVER) }
    var discoverMode by remember { mutableStateOf(DiscoverMode.PROMOTE) }
    var promoteSections by remember { mutableStateOf<List<DesktopPromoteSection>>(emptyList()) }
    var selectedPromoteIndex by remember { mutableIntStateOf(0) }
    var promoteMenuExpanded by remember { mutableStateOf(false) }

    var rankingIndex by remember { mutableIntStateOf(0) }
    var selectedCategory by remember { mutableStateOf(Category.ALL) }
    var selectedSort by remember { mutableStateOf(OrderBy.LATEST) }
    var sortMenuExpanded by remember { mutableStateOf(false) }

    var comics by remember { mutableStateOf<List<Comic>>(emptyList()) }
    var forYouSampledTag by remember { mutableStateOf<String?>(null) }
    var currentPage by remember { mutableIntStateOf(1) }
    var totalPages by remember { mutableIntStateOf(1) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var loadMoreFailedPage by remember { mutableIntStateOf(-1) }
    var lastLoadMoreMs by remember { mutableStateOf(0L) }
    var refreshSuccessFlash by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val gridState = rememberLazyGridState()

    fun filterBlocked(list: List<Comic>): List<Comic> {
        if (blockedSet.isEmpty()) return list
        return list.filterNot { comic ->
            (comic.tagList + comic.roleList + comic.workList).any { it.lowercase() in blockedSet }
        }
    }

    suspend fun loadPage(page: Int, isRefresh: Boolean = false) {
        if (page == 1) {
            loading = true
            errorMsg = null
            loadMoreFailedPage = -1
        } else {
            if (loadingMore || page > totalPages || page == loadMoreFailedPage) return
            loadingMore = true
        }
        try {
            when (primaryTab) {
                HomePrimaryTab.DISCOVER -> {
                    when (discoverMode) {
                        DiscoverMode.PROMOTE -> {
                            var sections = promoteSections
                            if (sections.isEmpty() || isRefresh) {
                                DesktopLog.info("Home", "fetchPromoteSections start")
                                sections = client.fetchPromoteSections().getOrThrow()
                                DesktopLog.info("Home", "fetchPromoteSections done: ${sections.size} sections, first=${sections.firstOrNull()?.initialComics?.size} comics")
                                promoteSections = sections
                                if (selectedPromoteIndex >= sections.size) selectedPromoteIndex = 0
                            }
                            val active = sections.getOrNull(selectedPromoteIndex)
                            if (active == null) {
                                comics = emptyList()
                                totalPages = 1
                            } else if (page == 1 && active.initialComics.isNotEmpty()) {
                                // Always use freshly fetched /promote section content on page 1 (both initial & refresh!)
                                // so refreshing "连载更新" or "C108&推荐本本" never jumps to unrelated /promote_list items.
                                comics = filterBlocked(active.initialComics)
                                currentPage = 1
                                totalPages = 5
                            } else {
                                val res = client.fetchPromoteMore(active.raw, page).getOrThrow()
                                val prevSize = comics.size
                                val merged = if (page == 1) res.comics else (comics + res.comics).distinctBy { it.id }
                                comics = filterBlocked(merged)
                                currentPage = res.currentPage
                                // Stop cleanly if /promote_list returned no new unique comics
                                totalPages = if (page > 1 && merged.size == prevSize) currentPage else res.totalPages
                            }
                        }
                        DiscoverMode.LATEST -> {
                            val res = client.fetchLatest(page).getOrThrow()
                            val merged = if (page == 1) res.comics else (comics + res.comics).distinctBy { it.id }
                            comics = filterBlocked(merged)
                            currentPage = res.currentPage
                            totalPages = res.totalPages
                        }
                        DiscoverMode.GUESS -> {
                            val (sampledTag, list) = client.fetchForYouRecommendations().getOrThrow()
                            forYouSampledTag = sampledTag
                            comics = filterBlocked(list)
                            currentPage = 1
                            totalPages = 1
                        }
                        DiscoverMode.RANDOM -> {
                            val list = client.fetchRandomRecommend().getOrThrow()
                            val merged = if (page == 1) list else (comics + list).distinctBy { it.id }
                            comics = filterBlocked(merged)
                            currentPage = 1
                            totalPages = 1
                        }
                    }
                }
                HomePrimaryTab.RANKING -> {
                    val preset = rankingPresets[rankingIndex]
                    val res = client.fetchCategoryOrRanking(
                        category = Category.ALL,
                        orderBy = preset.orderBy,
                        timeOption = preset.timeOption,
                        page = page,
                    ).getOrThrow()
                    val merged = if (page == 1) res.comics else (comics + res.comics).distinctBy { it.id }
                    comics = filterBlocked(merged)
                    currentPage = res.currentPage
                    totalPages = res.totalPages
                }
                HomePrimaryTab.CATEGORY -> {
                    val res = client.fetchCategoryOrRanking(
                        category = selectedCategory,
                        orderBy = selectedSort,
                        timeOption = TimeOption.ALL,
                        page = page,
                    ).getOrThrow()
                    val merged = if (page == 1) res.comics else (comics + res.comics).distinctBy { it.id }
                    comics = filterBlocked(merged)
                    currentPage = res.currentPage
                    totalPages = res.totalPages
                }
            }
            if (isRefresh) {
                refreshSuccessFlash = true
                delay(650)
                refreshSuccessFlash = false
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            DesktopLog.error("Home", "loadPage(tab=$primaryTab, mode=$discoverMode, page=$page) 失败", t)
            if (page == 1) {
                errorMsg = t.message ?: "加载失败，请检查网络或 DoH 设置"
            } else {
                loadMoreFailedPage = page
                onShowToast("加载更多失败，请稍后刷新重试")
            }
        } finally {
            loading = false
            loadingMore = false
        }
    }

    LaunchedEffect(primaryTab, discoverMode, selectedPromoteIndex, rankingIndex, selectedCategory, selectedSort) {
        if (comics.isNotEmpty() && gridState.layoutInfo.totalItemsCount > 0) {
            gridState.scrollToItem(0)
        }
        loadPage(1)
    }

    LaunchedEffect(refreshSignal) {
        if (refreshSignal > 0) {
            loadPage(1, isRefresh = true)
        }
    }

    // Continuous infinite pagination: read loading/loadingMore inside snapshotFlow so transitions
    // from loadingMore=true -> false re-evaluate cleanly, while launching loadPage on scope so it NEVER self-cancels!
    LaunchedEffect(gridState) {
        snapshotFlow {
            val info = gridState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val canTrigger = total > 0 &&
                lastVisible >= total - 4 &&
                !loading &&
                !loadingMore &&
                currentPage < totalPages &&
                currentPage + 1 != loadMoreFailedPage
            if (canTrigger) currentPage + 1 else -1
        }.collect { nextPage ->
            if (nextPage > 1 && !loading && !loadingMore) {
                val now = System.currentTimeMillis()
                val waitMs = 400L - (now - lastLoadMoreMs)
                if (waitMs > 0L) delay(waitMs)
                if (!loading && !loadingMore && currentPage + 1 == nextPage && nextPage <= totalPages) {
                    lastLoadMoreMs = System.currentTimeMillis()
                    scope.launch { loadPage(nextPage) }
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        // Top Header Bar (Matches Hitonsee Android: 发现 / 排行 / 分类 on left, actions on right)
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val wideSearchPill = maxWidth >= 620.dp
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .padding(horizontal = if (wideSearchPill) 18.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(if (wideSearchPill) 22.dp else 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HomePrimaryTab.entries.forEach { tab ->
                        val active = primaryTab == tab
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { primaryTab = tab }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = tab.label,
                                fontSize = if (active) 20.sp else 17.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                maxLines = 1,
                                softWrap = false,
                            )
                            Spacer(Modifier.height(3.dp))
                            Box(
                                modifier = Modifier
                                    .width(if (active) 18.dp else 0.dp)
                                    .height(2.5.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                        }
                    }
                }

                Spacer(Modifier.weight(1f))

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { scope.launch { loadPage(1, isRefresh = true) } },
                        enabled = !loading,
                    ) {
                        if (refreshSuccessFlash) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "刷新成功",
                                tint = Color(0xFF34D399),
                                modifier = Modifier.size(22.dp),
                            )
                        } else if (loading) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "刷新 (F5 / Cmd+R)",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    IconButton(onClick = onOpenDinner) {
                        Icon(
                            imageVector = Icons.Rounded.Restaurant,
                            contentDescription = "绅夜食堂",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    IconButton(onClick = onOpenWeekly) {
                        Icon(
                            imageVector = Icons.Rounded.LocalFireDepartment,
                            contentDescription = "每周必看",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    if (wideSearchPill) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                            modifier = Modifier.clickable(onClick = onOpenSearch),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = "搜索",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(17.dp),
                                )
                                val searchShortcutHint = remember {
                                    if (System.getProperty("os.name").lowercase().contains("mac")) "⌘F" else "Ctrl+F"
                                }
                                Text(
                                    text = "搜索 / JM号  $searchShortcutHint",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    } else {
                        IconButton(onClick = onOpenSearch) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = "搜索",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
        }

        // Secondary Sub-bar
        when (primaryTab) {
            HomePrimaryTab.DISCOVER -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Left: Official Promote Dropdown Selector
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        val activeTitle = promoteSections.getOrNull(selectedPromoteIndex)?.title ?: "官方推荐"
                        val isPromote = discoverMode == DiscoverMode.PROMOTE
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isPromote) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                    else Color.Transparent
                                )
                                .clickable {
                                    discoverMode = DiscoverMode.PROMOTE
                                    if (promoteSections.isNotEmpty()) promoteMenuExpanded = true
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = activeTitle,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (isPromote) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isPromote) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                tint = if (isPromote) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = promoteMenuExpanded,
                            onDismissRequest = { promoteMenuExpanded = false },
                        ) {
                            promoteSections.forEachIndexed { idx, sec ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            sec.title,
                                            fontWeight = if (idx == selectedPromoteIndex) FontWeight.Bold else FontWeight.Normal,
                                            color = if (idx == selectedPromoteIndex) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurface,
                                        )
                                    },
                                    onClick = {
                                        selectedPromoteIndex = idx
                                        discoverMode = DiscoverMode.PROMOTE
                                        promoteMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }

                    Spacer(Modifier.width(10.dp))

                    // Right: 最新 / 猜你喜欢 / 随机推荐
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(DiscoverMode.LATEST, DiscoverMode.GUESS, DiscoverMode.RANDOM).forEach { mode ->
                            val active = discoverMode == mode
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        if (discoverMode == mode && mode == DiscoverMode.RANDOM) {
                                            scope.launch { loadPage(1, isRefresh = true) }
                                        } else {
                                            discoverMode = mode
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            HomePrimaryTab.RANKING -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    rankingPresets.forEachIndexed { idx, preset ->
                        val active = idx == rankingIndex
                        Text(
                            text = preset.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = if (active) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                    else Color.Transparent
                                )
                                .clickable { rankingIndex = idx }
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }
            }

            HomePrimaryTab.CATEGORY -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        categoryItems.forEach { (cat, label) ->
                            val active = selectedCategory == cat
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                        else Color.Transparent
                                    )
                                    .clickable { selectedCategory = cat }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(16.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant),
                    )
                    Spacer(Modifier.width(10.dp))
                    Box {
                        val sortLabel = sortItems.firstOrNull { it.first == selectedSort }?.second ?: "最新"
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { sortMenuExpanded = true }
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(sortLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        DropdownMenu(
                            expanded = sortMenuExpanded,
                            onDismissRequest = { sortMenuExpanded = false },
                        ) {
                            sortItems.forEach { (order, label) ->
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    onClick = {
                                        selectedSort = order
                                        sortMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (primaryTab == HomePrimaryTab.DISCOVER && (discoverMode == DiscoverMode.GUESS || discoverMode == DiscoverMode.RANDOM)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (discoverMode == DiscoverMode.GUESS) {
                        forYouSampledTag?.let { "按本地偏好「$it」抽样推荐" } ?: "按本地偏好随机抽样推荐"
                    } else "全站随机发现",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { scope.launch { loadPage(1, isRefresh = true) } }
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Rounded.Shuffle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                    Text("换一批", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        )

        // Content Grid
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val adaptiveColumns = remember(maxWidth, settings.gridColumns) {
                val maxFit = (maxWidth.value / 175f).toInt().coerceIn(2, 8)
                minOf(settings.gridColumns.coerceIn(2, 8), maxFit)
            }

            when {
                loading && comics.isEmpty() -> DesktopLoadingCenter("正在连接优选线路...")
                errorMsg != null && comics.isEmpty() -> DesktopEmptyOrError(
                    message = errorMsg ?: "加载失败",
                    actionLabel = "重试",
                    onAction = { scope.launch { loadPage(1, isRefresh = true) } },
                )
                comics.isEmpty() -> DesktopEmptyOrError(
                    message = "当前栏目暂无漫画",
                    actionLabel = "刷新",
                    onAction = { scope.launch { loadPage(1, isRefresh = true) } },
                )
                else -> {
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyVerticalGrid(
                            state = gridState,
                            columns = GridCells.Fixed(adaptiveColumns),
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
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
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
