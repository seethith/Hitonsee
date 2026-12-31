package com.par9uet.jm.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import kotlin.math.abs
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Whatshot
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.par9uet.jm.contentfilter.filterBlockedTags
import com.par9uet.jm.core.AppHaptics
import com.par9uet.jm.ui.components.Comic
import com.par9uet.jm.ui.components.ComicSkeleton
import com.par9uet.jm.ui.components.CoverViewportItem
import com.par9uet.jm.ui.components.KujiraAlphaFadingHorizontalRow
import com.par9uet.jm.ui.components.KujiraEditorialChannelBar
import com.par9uet.jm.ui.components.KujiraGlassTriggerPill
import com.par9uet.jm.ui.components.KujiraSlidingPillGroup
import com.par9uet.jm.ui.components.KujiraSoftFilterPill
import com.par9uet.jm.ui.components.LazyGridFastScrollOverlay
import com.par9uet.jm.ui.components.LocalComicGridScrolling
import com.par9uet.jm.ui.components.PrefetchDiskCoversBelowViewport
import com.par9uet.jm.ui.components.adaptiveComicGridCells
import com.par9uet.jm.ui.components.comicGridMinCellSize
import com.par9uet.jm.ui.components.rememberVisibleCoverKeys
import com.par9uet.jm.ui.glass.AppGlassTopBar
import com.par9uet.jm.ui.glass.GlassAnchoredMenuState
import com.par9uet.jm.ui.glass.glassMenuAnchor
import com.par9uet.jm.ui.interaction.ScrollLinkedChromeState
import com.par9uet.jm.ui.interaction.motionEnabled
import com.par9uet.jm.ui.interaction.rememberRestoringGridState
import com.par9uet.jm.ui.models.ListPositionKeyHome
import com.par9uet.jm.ui.viewModel.HomeBrowseGenre
import com.par9uet.jm.ui.viewModel.HomeBrowseOrder
import com.par9uet.jm.ui.viewModel.HomeDiscoverMode
import com.par9uet.jm.ui.viewModel.HomeRankingBoard
import com.par9uet.jm.ui.viewModel.HomeViewModel
import org.koin.compose.viewmodel.koinActivityViewModel
import com.par9uet.jm.ui.components.MotionIconButton as IconButton
import com.par9uet.jm.ui.components.MotionTextButton as TextButton

private const val TEXT_SEARCH = "\u641c\u7d22"
private const val CATEGORY_LOADING_SKELETON_COUNT = 18

internal enum class HomePrimaryChannel(val label: String) {
    DISCOVER("发现"),
    RANKING("排行"),
    BROWSE("分类"),
}

private enum class HomeDiscoverQuickTab(val label: String) {
    LATEST("最新"),
    FOR_YOU("猜你喜欢"),
    RANDOM("随机推荐"),
}

internal fun resolveHomeCategoryTitle(
    categories: List<HomeViewModel.HomeCategoryInfo>,
    selectedCategoryId: String?,
): String {
    return categories.firstOrNull { it.id == selectedCategoryId }?.title ?: "首页"
}

internal fun resolveHomePrimaryChannel(selectedCategoryId: String?): HomePrimaryChannel = when (selectedCategoryId) {
    HomeViewModel.CATEGORY_RANKING -> HomePrimaryChannel.RANKING
    HomeViewModel.CATEGORY_BROWSE -> HomePrimaryChannel.BROWSE
    HomeViewModel.CATEGORY_LATEST,
    HomeViewModel.CATEGORY_DISCOVER -> HomePrimaryChannel.DISCOVER
    else -> if (selectedCategoryId?.startsWith("net_") == true) {
        HomePrimaryChannel.DISCOVER
    } else {
        HomePrimaryChannel.DISCOVER
    }
}

private val DISCOVER_TAG_REGEX = Regex("#[^\\s·]+")

/** 从推荐副标题提取精简展示标签，告别冗长灰字行。 */
private fun formatCompactDiscoverHint(subtitleHint: String, discoverMode: HomeDiscoverMode): String {
    val hashTag = DISCOVER_TAG_REGEX.find(subtitleHint)?.value
    if (hashTag != null) return "偏好推荐 · $hashTag"
    return when {
        discoverMode == HomeDiscoverMode.RANDOM -> "随机灵感漫游"
        subtitleHint.contains("收藏更多") -> "多收藏几本，推荐更懂你"
        else -> "随机精选推荐"
    }
}

@Composable
private fun HomeSkeleton(
    gridColumns: Int,
    minSize: Dp,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        modifier = modifier.fillMaxSize(),
        state = gridState,
        columns = adaptiveComicGridCells(gridColumns, minSize = minSize),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Top),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(
            start = 12.dp,
            end = 12.dp,
            top = topContentPadding,
            bottom = 16.dp + bottomContentPadding,
        ),
    ) {
        items(CATEGORY_LOADING_SKELETON_COUNT) {
            ComicSkeleton()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeScreen(
    homeViewModel: HomeViewModel = koinActivityViewModel(),
    topContentPadding: Dp = 0.dp,
    bottomContentPadding: Dp = 0.dp,
    isActive: Boolean = true,
    promoteMenuState: GlassAnchoredMenuState? = null,
    browseSortMenuState: GlassAnchoredMenuState? = null,
    onScrollFractionChange: ((Float) -> Unit)? = null,
    dialState: HomeArcDialState? = null,
    onDialAction: ((HomeDialAction) -> Unit)? = null,
    chromeState: ScrollLinkedChromeState? = null,
) {
    val homeState by homeViewModel.homeState.collectAsState()
    val preferenceRecommendEnabled by homeViewModel.preferenceRecommendEnabled.collectAsState()
    val blockedTags by homeViewModel.blockedTags.collectAsState()
    val miscSettings by homeViewModel.misc.collectAsState()
    val gridMinCellSize = comicGridMinCellSize()
    val selectedCategoryId = homeState.selectedCategoryId
    val selectedState = selectedCategoryId?.let { homeState.states[it] }
    val showSkeleton = homeState.categories.isEmpty() || selectedCategoryId == null
    val currentContent = selectedState?.content.orEmpty()
    val comicList = remember(currentContent, blockedTags) {
        currentContent.filterBlockedTags(blockedTags).distinctBy { it.id }
    }
    val promoteSections = remember(homeState.categories) {
        homeState.categories.filter { it.id.startsWith("net_") }
    }
    val activeChannel = resolveHomePrimaryChannel(selectedCategoryId)

    val activeFilterKey = remember(
        selectedCategoryId,
        homeState.rankingBoard,
        homeState.browseGenre,
        homeState.browseOrder,
        homeState.discoverMode,
    ) {
        when (selectedCategoryId) {
            HomeViewModel.CATEGORY_RANKING -> "$selectedCategoryId|${homeState.rankingBoard.key}"
            HomeViewModel.CATEGORY_BROWSE -> "$selectedCategoryId|${homeState.browseGenre.key}|${homeState.browseOrder.key}"
            HomeViewModel.CATEGORY_DISCOVER -> "$selectedCategoryId|${homeState.discoverMode.key}"
            else -> selectedCategoryId ?: "-1"
        }
    }
    val gridState = rememberRestoringGridState(
        key = "$ListPositionKeyHome|$activeFilterKey",
        itemCount = comicList.size,
    )
    val visibleCoverKeys = rememberVisibleCoverKeys(gridState)
    val isGridScrolling = remember(gridState) { { gridState.isScrollInProgress } }

    // 顶栏滚动响应式玻璃显隐：在最顶部时纯净通透，上滑超过 36dp 平滑浮现磨砂玻璃质感
    val density = LocalDensity.current
    val scrollRevealThresholdPx = with(density) { 36.dp.toPx() }
    val targetHeaderBackdropAlpha by remember(gridState, scrollRevealThresholdPx) {
        derivedStateOf {
            if (gridState.firstVisibleItemIndex > 0) 1f
            else (gridState.firstVisibleItemScrollOffset / scrollRevealThresholdPx).coerceIn(0f, 1f)
        }
    }
    val animatedHeaderBackdropAlpha by animateFloatAsState(
        targetValue = targetHeaderBackdropAlpha,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "home-top-bar-scroll-alpha",
    )
    LaunchedEffect(animatedHeaderBackdropAlpha) {
        onScrollFractionChange?.invoke(animatedHeaderBackdropAlpha)
    }

    val appLanguage by homeViewModel.appLanguage.collectAsState()
    LaunchedEffect(preferenceRecommendEnabled, appLanguage) {
        homeViewModel.refreshHome()
    }
    LifecycleStartEffect(homeViewModel, isActive) {
        homeViewModel.setHomeActive(isActive)
        onStopOrDispose { homeViewModel.setHomeActive(false) }
    }

    if (showSkeleton) {
        HomeSkeleton(
            gridColumns = miscSettings.gridColumns.home,
            minSize = gridMinCellSize,
            topContentPadding = topContentPadding,
            bottomContentPadding = bottomContentPadding,
            gridState = gridState,
        )
        return
    }

    // 双环拨盘接管全部频道与子项，首页主体彻底告别第二行筛选栏
    val headerItemCount = 0

    // 1:1 像素跟手推拉顶/底栏：向下滚动按像素推走，松手自动弹簧吸合，到顶或切频道自动浮现
    val chromeTravelPx = with(density) { 68.dp.toPx() }
    val topGuardPx = with(density) { 24.dp.toPx() }
    val chromeMotion = motionEnabled()
    val isNearTop by remember(gridState, topGuardPx) {
        derivedStateOf {
            gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset < topGuardPx.toInt()
        }
    }
    LaunchedEffect(isNearTop, activeFilterKey) {
        if (isNearTop) {
            chromeState?.reveal(animate = chromeMotion)
        }
    }
    LaunchedEffect(activeFilterKey) {
        chromeState?.reveal(animate = chromeMotion)
    }
    val homeChromeNestedScroll = remember(gridState, chromeTravelPx, topGuardPx, chromeState, chromeMotion) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val state = chromeState ?: return Offset.Zero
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
                state.settle(forceReveal = nearTop, animate = chromeMotion)
                return Velocity.Zero
            }
        }
    }

    val shouldLoadMore by remember(gridState, comicList.size, headerItemCount) {
        derivedStateOf {
            val total = comicList.size
            if (total == 0) return@derivedStateOf false
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible >= headerItemCount + total - 6
        }
    }
    LaunchedEffect(shouldLoadMore, selectedState?.hasMore, selectedState?.isLoadingMore, activeFilterKey) {
        if (shouldLoadMore && selectedState?.hasMore == true && !selectedState.isLoadingMore) {
            homeViewModel.loadMoreSelectedCategory()
        }
    }

    PrefetchDiskCoversBelowViewport(
        gridState = gridState,
        itemCount = comicList.size + headerItemCount,
        comicIdAt = { index ->
            comicList.getOrNull(index - headerItemCount)?.let { c ->
                c.seriesId.toIntOrNull()?.takeIf { it > 0 } ?: c.id
            }
        },
    )

    val pullRefreshState = rememberPullToRefreshState()
    val hapticFeedback = LocalHapticFeedback.current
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

    val motion = motionEnabled()
    val channelEntrance = remember { Animatable(1f) }
    LaunchedEffect(activeFilterKey) {
        if (motion) {
            channelEntrance.snapTo(0f)
            channelEntrance.animateTo(1f, tween(durationMillis = 220, easing = FastOutSlowInEasing))
        } else {
            channelEntrance.snapTo(1f)
        }
    }
    val cardRisePx = with(density) { 8.dp.toPx() }

    val edgeBackGuardPx = with(density) { 8.dp.toPx() }
    val scrubCommitTravelPx = with(density) { 36.dp.toPx() }
    var containerHeightPx by remember { mutableStateOf(0f) }
    val currentDialMode = remember(homeState.selectedCategoryId, promoteSections.size) {
        resolveDialModeForState(homeState, promoteSections.isNotEmpty())
    }

    val rightSwipeDialModifier = if (dialState != null && onDialAction != null) {
        Modifier
            .onSizeChanged { containerHeightPx = it.height.toFloat() }
            .pointerInput(dialState, onDialAction, currentDialMode, edgeBackGuardPx, scrubCommitTravelPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (dialState.isOpen || down.position.x < edgeBackGuardPx) return@awaitEachGesture
                    val startPos = down.position
                    var triggered = false

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break

                        if (!change.pressed) {
                            if (triggered) {
                                val canCommit = dialState.canCommitOnScrubRelease(scrubCommitTravelPx)
                                val chosenAction = dialState.hoveredOuterAction
                                if (canCommit && chosenAction != null) {
                                    AppHaptics.confirm()
                                    onDialAction(chosenAction)
                                    dialState.finishLiveScrub(shouldClose = true)
                                } else {
                                    dialState.finishLiveScrub(shouldClose = false)
                                }
                            }
                            break
                        }

                        if (!triggered) {
                            if (change.isConsumed) break
                            val dx = change.position.x - startPos.x
                            val dy = change.position.y - startPos.y
                            val slop = viewConfiguration.touchSlop
                            if (abs(dy) > slop && abs(dy) >= abs(dx)) {
                                break
                            }
                            if (dx < -slop && abs(dx) > abs(dy)) {
                                break
                            }
                            if (dx > slop && dx > abs(dy) * 1.3f) {
                                triggered = true
                                change.consume()
                                val height = containerHeightPx.coerceAtLeast(1f)
                                chromeState?.reveal(animate = motion)
                                dialState.startRightSwipeScrub(
                                    initialMode = currentDialMode,
                                    originYFraction = startPos.y / height,
                                    pointerInWindow = change.position,
                                )
                            }
                        } else {
                            change.consume()
                            dialState.updateLiveScrub(change.position)
                        }
                    }
                }
            }
    } else {
        Modifier
    }

    CompositionLocalProvider(LocalComicGridScrolling provides isGridScrolling) {
        com.par9uet.jm.ui.components.HitonseePullToRefreshBox(
            isRefreshing = selectedState?.isRefreshing == true,
            onRefresh = { homeViewModel.refreshSelectedHomeCategory(isUserPull = true) },
            state = pullRefreshState,
            isError = selectedState?.isError == true,
            indicatorTopPadding = topContentPadding,
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(homeChromeNestedScroll),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(rightSwipeDialModifier),
            ) {
                LazyVerticalGrid(
                    modifier = Modifier.fillMaxSize(),
                    state = gridState,
                    columns = adaptiveComicGridCells(
                        columns = miscSettings.gridColumns.home,
                        minSize = gridMinCellSize,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Top),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(
                        start = 10.dp,
                        end = 10.dp,
                        top = topContentPadding + 4.dp,
                        bottom = 16.dp + bottomContentPadding,
                    ),
                ) {

                    if (selectedState?.isLoading == true && currentContent.isEmpty()) {
                        items(CATEGORY_LOADING_SKELETON_COUNT) {
                            ComicSkeleton()
                        }
                    } else if (selectedState != null && selectedState.isError && comicList.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = null,
                                    modifier = Modifier.size(48.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                )
                                Text(
                                    text = selectedState.errorMsg ?: "加载失败",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                TextButton(onClick = { homeViewModel.refreshSelectedHomeCategory() }) {
                                    Text("重试")
                                }
                            }
                        }
                    }

                    itemsIndexed(items = comicList, key = { _, item -> item.id }) { index, comic ->
                        CoverViewportItem(visibleCoverKeys, comic.id) {
                            Comic(
                                comic = comic,
                                modifier = Modifier.graphicsLayer {
                                    val progress = channelEntrance.value
                                    if (progress < 0.999f && index < 6) {
                                        val staggerDelay = index * 0.08f
                                        val local = ((progress - staggerDelay) / (1f - staggerDelay)).coerceIn(0f, 1f)
                                        alpha = 0.84f + 0.16f * local
                                        translationY = (1f - local) * cardRisePx
                                    }
                                },
                            )
                        }
                    }

                    if (selectedState?.isLoadingMore == true) {
                        item(key = "home_load_more_spinner", span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                            }
                        }
                    } else if (comicList.isNotEmpty() && selectedState != null && !selectedState.hasMore &&
                        !selectedState.isLoading && !selectedState.isRefreshing
                    ) {
                        item(key = "home_footer_end", span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 14.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (selectedCategoryId == HomeViewModel.CATEGORY_DISCOVER) {
                                        "下拉刷新换一批"
                                    } else {
                                        "已加载全部"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                )
                            }
                        }
                    }

                    if (comicList.isEmpty() && !(selectedState?.isLoading == true) &&
                        !(selectedState?.isError == true)
                    ) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = null,
                                    modifier = Modifier.size(48.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                )
                                Text(
                                    text = if (blockedTags.isNotEmpty()) "当前分类的漫画均被标签排除过滤" else "暂无漫画",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (blockedTags.isNotEmpty()) {
                                    Text(
                                        text = "可在 设置 → 标签排除 中调整",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    )
                                }
                            }
                        }
                    }
                }

                LazyGridFastScrollOverlay(
                    gridState = gridState,
                    itemCount = comicList.size,
                    headerOffset = headerItemCount,
                    topPadding = topContentPadding,
                    bottomPadding = bottomContentPadding,
                )

                // 左缘极微弱工业导引丝：跟随当前拨盘配色，滚动或打开拨盘时自动隐去
                if (dialState != null) {
                    val edgeHintAlpha by animateFloatAsState(
                        targetValue = if (!dialState.isOpen && !gridState.isScrollInProgress) 0.42f else 0f,
                        animationSpec = tween(durationMillis = if (motion) 220 else 0),
                        label = "home-left-dial-edge-hint",
                    )
                    if (edgeHintAlpha > 0.01f) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = 2.5.dp)
                                .width(2.dp)
                                .height(42.dp)
                                .graphicsLayer { alpha = edgeHintAlpha }
                                .clip(CircleShape)
                                .background(OpticalMonoDialPalette.accent),
                        )
                    }
                }
            }
        }
    }
}

/** 排行：官方原生支持的 6 个真实榜单单行居中平均分布。 */
@Composable
private fun HomeRankingSubBar(
    selectedBoard: HomeRankingBoard,
    onSelectBoard: (HomeRankingBoard) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HomeRankingBoard.entries.forEach { item ->
            KujiraSoftFilterPill(
                label = item.label,
                selected = item == selectedBoard,
                onClick = { onSelectBoard(item) },
            )
        }
    }
}

/**
 * 分类：左侧可横向滑动的柔光分类胶囊（真透明边缘羽化），
 * 右侧轻盈玻璃质感排序触发器，展开原生模糊玻璃菜单。
 */
@Composable
private fun HomeBrowseSubBar(
    selectedGenre: HomeBrowseGenre,
    selectedOrder: HomeBrowseOrder,
    sortMenuState: GlassAnchoredMenuState?,
    onSelectGenre: (HomeBrowseGenre) -> Unit,
) {
    val listState = rememberLazyListState()
    val selectedIndex = HomeBrowseGenre.entries.indexOf(selectedGenre).coerceAtLeast(0)
    LaunchedEffect(selectedIndex) {
        val visible = listState.layoutInfo.visibleItemsInfo
        if (visible.isNotEmpty() && visible.none { it.index == selectedIndex }) {
            listState.animateScrollToItem(selectedIndex)
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KujiraAlphaFadingHorizontalRow(
            listState = listState,
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = PaddingValues(end = 16.dp),
            rightFadeWidth = 30.dp,
        ) {
            itemsIndexed(HomeBrowseGenre.entries, key = { _, item -> "genre_${item.key}" }) { _, item ->
                KujiraSoftFilterPill(
                    label = item.label,
                    selected = item == selectedGenre,
                    onClick = { onSelectGenre(item) },
                )
            }
        }
        KujiraGlassTriggerPill(
            label = selectedOrder.label,
            leadingIcon = Icons.AutoMirrored.Rounded.Sort,
            active = false,
            expanded = sortMenuState?.expanded == true,
            contentDescription = "切换排序",
            modifier = if (sortMenuState != null) Modifier.glassMenuAnchor(sortMenuState) else Modifier,
            onClick = { sortMenuState?.open() },
        )
    }
}

/**
 * 发现：左侧为轻量玻璃专题触发器（展开实景毛玻璃菜单），
 * 右侧为物理滑行柔光胶囊组「最新 / 猜你喜欢 / 随机推荐」；
 * 猜你喜欢 / 随机推荐下方以精巧可点微条直接一键换一批。
 */
@Composable
private fun HomeDiscoverSubBar(
    selectedCategoryId: String?,
    discoverMode: HomeDiscoverMode,
    promoteSections: List<HomeViewModel.HomeCategoryInfo>,
    subtitleHint: String?,
    promoteMenuState: GlassAnchoredMenuState?,
    onSelectLatest: () -> Unit,
    onSelectDiscoverMode: (HomeDiscoverMode) -> Unit,
    onSelectPromote: (String) -> Unit,
    onRefreshDiscover: () -> Unit,
) {
    val hapticFeedback = LocalHapticFeedback.current
    val isPromoteActive = selectedCategoryId?.startsWith("net_") == true
    val isLatestActive = selectedCategoryId == HomeViewModel.CATEGORY_LATEST
    val isDiscoverModeActive = selectedCategoryId == HomeViewModel.CATEGORY_DISCOVER
    val activePromote = promoteSections.firstOrNull { it.id == selectedCategoryId } ?: promoteSections.firstOrNull()
    val activeQuickTab = when {
        isLatestActive -> HomeDiscoverQuickTab.LATEST
        isDiscoverModeActive && discoverMode == HomeDiscoverMode.FOR_YOU -> HomeDiscoverQuickTab.FOR_YOU
        isDiscoverModeActive && discoverMode == HomeDiscoverMode.RANDOM -> HomeDiscoverQuickTab.RANDOM
        else -> null
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (promoteSections.isNotEmpty() && activePromote != null) {
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    KujiraGlassTriggerPill(
                        label = if (isPromoteActive) activePromote.title else "专题",
                        leadingIcon = Icons.Rounded.Explore,
                        active = isPromoteActive,
                        expanded = promoteMenuState?.expanded == true,
                        maxLabelWidth = 96.dp,
                        contentDescription = "选择官方专题",
                        modifier = if (promoteMenuState != null) Modifier.glassMenuAnchor(promoteMenuState) else Modifier,
                        onClick = {
                            if (!isPromoteActive && promoteSections.size == 1) {
                                onSelectPromote(activePromote.id)
                            } else {
                                promoteMenuState?.open()
                            }
                        },
                    )
                }
            } else {
                Box(modifier = Modifier.weight(1f))
            }

            KujiraSlidingPillGroup(
                items = HomeDiscoverQuickTab.entries,
                selected = activeQuickTab,
                labelOf = { it.label },
                onSelect = { tab ->
                    when (tab) {
                        HomeDiscoverQuickTab.LATEST -> onSelectLatest()
                        HomeDiscoverQuickTab.FOR_YOU -> onSelectDiscoverMode(HomeDiscoverMode.FOR_YOU)
                        HomeDiscoverQuickTab.RANDOM -> onSelectDiscoverMode(HomeDiscoverMode.RANDOM)
                    }
                },
            )
        }

        if (isDiscoverModeActive && !subtitleHint.isNullOrBlank()) {
            val compactText = remember(subtitleHint, discoverMode) {
                formatCompactDiscoverHint(subtitleHint, discoverMode)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = compactText,
                    modifier = Modifier.weight(1f, fill = false),
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.42f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onRefreshDiscover()
                        }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "换一批",
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = "换一批",
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.58f),
                    )
                }
            }
        }
    }
}

/**
 * 无框丝绸羽化顶栏（与底栏 8 段非线性纯黑渐变上下镜像对称）：
 * - 零方框、零硬边、零状态栏缝隙；
 * - 左端：单色光学双环拨盘图标 + 当前频道名（点击呼出拨盘）；
 * - 中段整片留白 + 右端搜索图标：全宽大片触区直达搜索（分类页右端切排序，探索页右端换一批）。
 */
@Composable
internal fun HomeEhViewerSearchBar(
    statusBarInset: Dp,
    channelLabel: String,
    selectedCategoryId: String?,
    browseOrderLabel: String,
    browseSortMenuState: GlassAnchoredMenuState?,
    interactive: Boolean = true,
    onOpenDial: () -> Unit,
    onSearch: () -> Unit,
    onRefreshDiscover: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgColor = MaterialTheme.colorScheme.background
    val topFeather = remember(bgColor) {
        Brush.verticalGradient(
            0.00f to bgColor,
            0.12f to bgColor.copy(alpha = 0.94f),
            0.26f to bgColor.copy(alpha = 0.82f),
            0.44f to bgColor.copy(alpha = 0.58f),
            0.62f to bgColor.copy(alpha = 0.30f),
            0.78f to bgColor.copy(alpha = 0.11f),
            0.90f to bgColor.copy(alpha = 0.03f),
            1.00f to Color.Transparent,
        )
    }
    val isBrowse = selectedCategoryId == HomeViewModel.CATEGORY_BROWSE
    val isDiscover = selectedCategoryId == HomeViewModel.CATEGORY_DISCOVER
    val featherTail = 24.dp

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(statusBarInset + 56.dp + featherTail)
            .background(topFeather)
            .padding(top = statusBarInset, bottom = featherTail, start = 12.dp, end = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 左端：单色光学双环图标 + 当前频道名（点击呼出拨盘）
            Row(
                modifier = Modifier
                    .height(48.dp)
                    .clickable(
                        enabled = interactive,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onOpenDial,
                    )
                    .semantics {
                        contentDescription = "打开频道拨盘"
                        role = Role.Button
                    }
                    .padding(end = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HomeDialTriggerIcon(
                    tint = Color(0xFFE8E8EE),
                    accentColor = OpticalMonoDialPalette.accent,
                )
                Text(
                    text = channelLabel,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.2).sp,
                    color = Color(0xFFF5F5F7),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // 中段透明大片触区：轻点任意空白直达搜索，无视觉方框负担
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clickable(
                        enabled = interactive,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onSearch,
                    )
                    .semantics {
                        contentDescription = TEXT_SEARCH
                        role = Role.Button
                    },
            )

            // 右端：极简无框裸功能键（分类=排序、探索=换一批、其余=搜索微标）
            when {
                isBrowse -> {
                    Row(
                        modifier = Modifier
                            .height(44.dp)
                            .then(
                                if (browseSortMenuState != null) {
                                    Modifier.glassMenuAnchor(browseSortMenuState)
                                } else {
                                    Modifier
                                },
                            )
                            .clickable(
                                enabled = interactive,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = { browseSortMenuState?.open() },
                            )
                            .semantics {
                                contentDescription = "切换排序"
                                role = Role.Button
                            }
                            .padding(horizontal = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Sort,
                            contentDescription = null,
                            tint = Color(0xFFD6D6DC),
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = browseOrderLabel,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFFD6D6DC),
                            maxLines = 1,
                        )
                    }
                }

                isDiscover -> {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clickable(
                                enabled = interactive,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = {
                                    AppHaptics.tick()
                                    onRefreshDiscover()
                                },
                            )
                            .semantics {
                                contentDescription = "换一批"
                                role = Role.Button
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = Color(0xFFD6D6DC),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                else -> {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clickable(
                                enabled = interactive,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onSearch,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = Color(0xFFD6D6DC),
                            modifier = Modifier.size(23.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun HomeGlassTopBar(
    statusBarInset: Dp,
    modifier: Modifier = Modifier,
    title: String = "Hitonsee",
    activeChannel: HomePrimaryChannel = HomePrimaryChannel.DISCOVER,
    onSelectChannel: ((HomePrimaryChannel) -> Unit)? = null,
    backdropAlpha: Float = 1f,
    onSearch: () -> Unit,
    onDinner: () -> Unit,
    onWeekly: () -> Unit,
) {
    // 方向 3 · 纯黑无界顶栏：去除胶囊外框与毛玻璃糊底，改用纯黑羽化渐变 + 极简裸图标。
    val bgColor = MaterialTheme.colorScheme.background
    val topFeather = remember(bgColor, backdropAlpha) {
        val tailAlpha = 0.72f + 0.24f * backdropAlpha.coerceIn(0f, 1f)
        Brush.verticalGradient(
            0.0f to bgColor,
            0.78f to bgColor.copy(alpha = tailAlpha),
            1.0f to Color.Transparent,
        )
    }
    val iconTint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(statusBarInset + 56.dp)
            .background(topFeather)
            .padding(top = statusBarInset, start = 10.dp, end = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (onSelectChannel != null) {
                    KujiraEditorialChannelBar(
                        items = HomePrimaryChannel.entries,
                        selected = activeChannel,
                        labelOf = { it.label },
                        onSelect = onSelectChannel,
                        itemSpacing = 18.dp,
                        fontSizeSp = 19f,
                        barHeight = 40.dp,
                        showIndicator = false,
                    )
                } else {
                    Text(
                        modifier = Modifier.padding(start = 4.dp),
                        text = title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 19.sp,
                        letterSpacing = (-0.3).sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onSearch,
                    modifier = Modifier.size(42.dp),
                ) {
                    Icon(
                        Icons.Rounded.Search,
                        contentDescription = TEXT_SEARCH,
                        modifier = Modifier.size(23.dp),
                        tint = iconTint,
                    )
                }
                IconButton(
                    onClick = onDinner,
                    modifier = Modifier.size(42.dp),
                ) {
                    Icon(
                        Icons.Rounded.Restaurant,
                        contentDescription = "食堂",
                        modifier = Modifier.size(22.dp),
                        tint = iconTint,
                    )
                }
                IconButton(
                    onClick = onWeekly,
                    modifier = Modifier.size(42.dp),
                ) {
                    Icon(
                        Icons.Rounded.Whatshot,
                        contentDescription = "每周推荐",
                        modifier = Modifier.size(23.dp),
                        tint = iconTint,
                    )
                }
            }
        }
    }
}
