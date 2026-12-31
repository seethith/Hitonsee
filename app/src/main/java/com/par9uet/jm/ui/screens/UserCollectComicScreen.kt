package com.par9uet.jm.ui.screens

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.math.abs
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import coil.compose.AsyncImage
import com.par9uet.jm.R
import com.par9uet.jm.core.AppHaptics
import com.par9uet.jm.data.models.FavoriteSortOrder
import com.par9uet.jm.favorites.model.FavoritesFilter
import com.par9uet.jm.favorites.model.FavoritesIntent
import com.par9uet.jm.favorites.presentation.FavoritesViewModel
import com.par9uet.jm.ui.components.Comic
import com.par9uet.jm.ui.components.KujiraAlphaFadingHorizontalRow
import com.par9uet.jm.ui.components.KujiraSoftFilterPill
import com.par9uet.jm.ui.components.LazyGridFastScrollOverlay
import com.par9uet.jm.ui.components.PrefetchDiskCoversBelowViewport
import com.par9uet.jm.ui.components.PullRefreshAndLoadMoreGrid
import com.par9uet.jm.ui.components.adaptiveComicGridCells
import com.par9uet.jm.ui.components.comicGridMinCellSize
import com.par9uet.jm.ui.interaction.ScrollLinkedChromeState
import com.par9uet.jm.ui.interaction.motionEnabled
import com.par9uet.jm.ui.interaction.rememberRestoringGridState
import com.par9uet.jm.ui.models.favoritesListPositionKey
import com.par9uet.jm.ui.viewModel.UserViewModel
import com.par9uet.jm.utils.log
import org.koin.compose.viewmodel.koinActivityViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UserCollectComicScreen(
    favoritesViewModel: FavoritesViewModel = koinActivityViewModel(),
    userViewModel: UserViewModel = koinActivityViewModel(),
    topContentPadding: Dp = 0.dp,
    bottomContentPadding: Dp = 0.dp,
    chromeState: ScrollLinkedChromeState? = null,
) {
    val favoritesState by favoritesViewModel.gridUiState.collectAsState()
    val readComicIds by favoritesViewModel.readComicIds.collectAsState()
    val collectComicLazyPagingItems = favoritesViewModel.collectComicPager.collectAsLazyPagingItems()
    val selectedFolderId = favoritesState.selectedFolderId
    val collectEditState = favoritesState.selection
    val miscSettings by userViewModel.misc.collectAsState()
    var hasLoggedFirstLocalContent by remember { mutableStateOf(false) }
    val favoritesOpenedAt = remember { SystemClock.elapsedRealtime() }

    LaunchedEffect(collectComicLazyPagingItems.itemCount, selectedFolderId) {
        if (!hasLoggedFirstLocalContent && collectComicLazyPagingItems.itemCount > 0) {
            log(
                "FavoritesUI",
                "first local content visible folder=$selectedFolderId " +
                    "count=${collectComicLazyPagingItems.itemCount} " +
                    "duration=${SystemClock.elapsedRealtime() - favoritesOpenedAt}ms",
            )
            hasLoggedFirstLocalContent = true
        }
    }

    // 方案 A：彻底消除重复的文件夹文字胶囊行，仅在有生效筛选条件时显示可移除筛选标签条
    val hasActiveFilterChips = favoritesState.filter.activeFilterCount > 0
    val hasHeaderSlot = hasActiveFilterChips
    val headerOffset = if (hasHeaderSlot) 1 else 0

    val favoriteItemCount = collectComicLazyPagingItems.itemCount
    val favoriteAppendComplete = collectComicLazyPagingItems.loadState.append.let {
        it is LoadState.NotLoading && it.endOfPaginationReached
    }
    // 滚动位置走全局位置记录，key = 文件夹 + 有效筛选条件（含排序/未读）：
    val positionKey = remember(favoritesState.selectedFolderId, favoritesState.filter) {
        favoritesListPositionKey(
            folderId = favoritesState.selectedFolderId,
            searchText = favoritesState.filter.searchText,
            tags = favoritesState.filter.selectedTags,
            authors = favoritesState.filter.selectedAuthors,
            tagLogic = "${favoritesState.filter.tagLogic.name}|${favoritesState.filter.sortOrder.name}|${favoritesState.filter.unreadOnly}",
        )
    }
    val gridState = rememberRestoringGridState(
        key = positionKey,
        itemCount = favoriteItemCount + headerOffset,
        appendComplete = favoriteAppendComplete,
    )

    // 1:1 像素跟手推拉顶/底栏：下滑跟手推走，松手自动吸合，到顶/搜索/多选自动展开
    val density = LocalDensity.current
    val chromeTravelPx = with(density) { 68.dp.toPx() }
    val topGuardPx = with(density) { 24.dp.toPx() }
    val motion = motionEnabled()
    val isNearTop by remember(gridState, topGuardPx) {
        derivedStateOf {
            gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset < topGuardPx.toInt()
        }
    }
    LaunchedEffect(isNearTop, positionKey, collectEditState.editing, favoritesState.searchActive) {
        if (isNearTop || collectEditState.editing || favoritesState.searchActive) {
            chromeState?.reveal(animate = motion)
        }
    }
    val favoritesChromeNestedScroll = remember(
        gridState,
        chromeTravelPx,
        topGuardPx,
        collectEditState.editing,
        favoritesState.searchActive,
        chromeState,
        motion,
    ) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val state = chromeState ?: return Offset.Zero
                if (collectEditState.editing || favoritesState.searchActive) {
                    state.reveal(animate = motion)
                    return Offset.Zero
                }
                val pastTop = gridState.firstVisibleItemIndex > 0 ||
                    gridState.firstVisibleItemScrollOffset > topGuardPx
                state.onScrollDelta(
                    availableY = available.y,
                    travelPx = chromeTravelPx,
                    allowCollapse = pastTop,
                )
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                val state = chromeState ?: return Velocity.Zero
                val nearTop = gridState.firstVisibleItemIndex == 0 &&
                    gridState.firstVisibleItemScrollOffset < topGuardPx.toInt()
                state.settle(
                    forceReveal = nearTop || collectEditState.editing || favoritesState.searchActive,
                    animate = motion,
                )
                return Velocity.Zero
            }
        }
    }
    PrefetchDiskCoversBelowViewport(
        gridState = gridState,
        itemCount = favoriteItemCount + headerOffset,
        comicIdAt = { index ->
            collectComicLazyPagingItems.peek((index - headerOffset).coerceAtLeast(0))?.let { c ->
                c.seriesId.toIntOrNull()?.takeIf { it > 0 } ?: c.id
            }
        },
    )

    val pullRefreshState = rememberPullToRefreshState()
    val pullEnabled = !collectEditState.editing && !favoritesState.searchActive
    val pullHaptic = LocalHapticFeedback.current
    val reachedRefreshThreshold by remember(pullRefreshState) {
        derivedStateOf { pullRefreshState.distanceFraction >= 1f }
    }
    var hadReachedThreshold by remember { mutableStateOf(false) }
    LaunchedEffect(reachedRefreshThreshold) {
        if (reachedRefreshThreshold && !hadReachedThreshold) {
            AppHaptics.confirm()
        }
        hadReachedThreshold = reachedRefreshThreshold
    }

    val gridWithFastScroller: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(favoritesChromeNestedScroll),
        ) {
            PullRefreshAndLoadMoreGrid(
                modifier = Modifier.fillMaxSize(),
                lazyPagingItems = collectComicLazyPagingItems,
                key = { it.id },
                columns = adaptiveComicGridCells(
                    columns = miscSettings.gridColumns.collect,
                    minSize = comicGridMinCellSize(),
                ),
                gridState = gridState,
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Top),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(
                    start = 10.dp,
                    top = topContentPadding + 4.dp,
                    end = 10.dp,
                    bottom = 14.dp + bottomContentPadding,
                ),
                enablePullRefresh = false,
                stableItemKeys = true,
                emptyListText = if (favoritesState.syncFailed) {
                    "本机暂无已同步的收藏，下拉或点击同步图标重试"
                } else {
                    "当前列表暂无收藏"
                },
                headerContent = if (hasHeaderSlot) {
                    {
                        FavoritesGridHeaderBar(
                            filter = favoritesState.filter,
                            onRemoveTag = {
                                favoritesViewModel.onIntent(FavoritesIntent.TagFilterRemoved(it))
                            },
                            onRemoveAuthor = {
                                favoritesViewModel.onIntent(FavoritesIntent.AuthorFilterRemoved(it))
                            },
                            onResetSort = {
                                favoritesViewModel.onIntent(FavoritesIntent.SortOrderChanged(FavoriteSortOrder.DEFAULT))
                            },
                            onClearUnreadOnly = {
                                favoritesViewModel.onIntent(FavoritesIntent.UnreadOnlyToggled(false))
                            },
                            onClearAllFilters = {
                                favoritesViewModel.onIntent(FavoritesIntent.FilterCleared)
                            },
                        )
                    }
                } else {
                    null
                },
            ) { comic ->
                Comic(
                    comic = comic,
                    editing = collectEditState.editing,
                    selected = comic.id in collectEditState.selectedComicIds,
                    readBadgeText = null,
                    showReadHairline = false,
                    onLongClick = {
                        favoritesViewModel.onIntent(FavoritesIntent.ComicLongPressed(comic.id))
                    },
                    onToggleSelected = {
                        favoritesViewModel.onIntent(FavoritesIntent.ComicSelectionToggled(comic.id))
                    },
                )
            }

            LazyGridFastScrollOverlay(
                gridState = gridState,
                itemCount = favoriteItemCount,
                headerOffset = headerOffset,
                topPadding = topContentPadding,
                bottomPadding = bottomContentPadding,
            )
        }
    }

    val showInitialCacheLoader =
        favoritesState.isBuildingInitialCache &&
            collectComicLazyPagingItems.itemCount == 0

    Box(modifier = Modifier.fillMaxSize()) {
        if (showInitialCacheLoader) {
            InitialFavoritesCacheLoader(
                modifier = Modifier.fillMaxSize(),
                topContentPadding = topContentPadding,
            )
        } else if (pullEnabled) {
            com.par9uet.jm.ui.components.HitonseePullToRefreshBox(
                isRefreshing = favoritesState.isManualSyncing,
                onRefresh = { favoritesViewModel.onIntent(FavoritesIntent.ManualSync) },
                state = pullRefreshState,
                isError = favoritesState.syncFailed,
                indicatorTopPadding = topContentPadding,
                modifier = Modifier.fillMaxSize(),
            ) {
                gridWithFastScroller()
            }
        } else {
            gridWithFastScroller()
        }
    }
}

@Composable
private fun FavoritesGridHeaderBar(
    filter: FavoritesFilter,
    onRemoveTag: (String) -> Unit,
    onRemoveAuthor: (String) -> Unit,
    onResetSort: () -> Unit,
    onClearUnreadOnly: () -> Unit,
    onClearAllFilters: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (filter.activeFilterCount > 0) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (filter.sortOrder != FavoriteSortOrder.DEFAULT) {
                    item(key = "active_sort") {
                        RemovableFilterPill(
                            label = filter.sortOrder.label,
                            onRemove = onResetSort,
                        )
                    }
                }
                if (filter.unreadOnly) {
                    item(key = "active_unread") {
                        RemovableFilterPill(
                            label = "仅看未读",
                            onRemove = onClearUnreadOnly,
                        )
                    }
                }
                items(filter.selectedTags.toList(), key = { "active_tag_$it" }) { tag ->
                    RemovableFilterPill(
                        label = "#$tag",
                        onRemove = { onRemoveTag(tag) },
                    )
                }
                items(filter.selectedAuthors.toList(), key = { "active_author_$it" }) { author ->
                    RemovableFilterPill(
                        label = author,
                        onRemove = { onRemoveAuthor(author) },
                    )
                }
                if (filter.activeFilterCount > 1) {
                    item(key = "active_clear_all") {
                        Text(
                            text = "清空",
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onClearAllFilters)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RemovableFilterPill(
    label: String,
    onRemove: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onRemove),
    ) {
        Row(
            modifier = Modifier.padding(start = 9.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "移除 $label",
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/** 首次构建收藏夹缓存的等待动画：GIF 居中，下方固定提示文案。 */
@Composable
private fun InitialFavoritesCacheLoader(
    modifier: Modifier = Modifier,
    topContentPadding: Dp = 0.dp,
) {
    Column(
        modifier = modifier.padding(top = topContentPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AsyncImage(
            model = R.drawable.reimu_loading,
            contentDescription = null,
            modifier = Modifier.size(96.dp),
            // 48x48 像素风源图放大一倍；最近邻插值保持像素边缘干净。
            filterQuality = FilterQuality.None,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "初次构建收藏夹缓存需要较长时间，请稍后。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
