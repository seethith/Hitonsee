package com.par9uet.jm.ui.screens.tabScreen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.ui.glass.AppGlassTopBar
import com.par9uet.jm.ui.glass.AppGlassTopBarDefaults
import com.par9uet.jm.ui.glass.GlassAnchoredMenu
import com.par9uet.jm.ui.glass.GlassMenuAlignment
import com.par9uet.jm.ui.glass.GlassMenuDivider
import com.par9uet.jm.ui.glass.GlassMenuItem
import com.par9uet.jm.ui.glass.GlassCaptureHost
import com.par9uet.jm.ui.glass.GlassStyle
import com.par9uet.jm.ui.glass.rememberGlassAnchoredMenuState
import com.par9uet.jm.favorites.model.FavoritesIntent
import com.par9uet.jm.favorites.presentation.FavoritesViewModel
import com.par9uet.jm.ui.interaction.ScrollAwareNavigationState
import com.par9uet.jm.ui.interaction.ScrollLinkedChromeState
import com.par9uet.jm.ui.interaction.motionEnabled
import com.par9uet.jm.ui.screens.TabletLayoutMinWidth
import com.par9uet.jm.session.SessionReadiness
import com.par9uet.jm.ui.navigation.MainTab
import com.par9uet.jm.ui.navigation.NavigationMotion
import com.par9uet.jm.ui.navigation.openLoginForGuestTab
import com.par9uet.jm.ui.navigation.shouldIgnoreTabSelection
import com.par9uet.jm.ui.screens.HomeArcRadialWheelOverlay
import com.par9uet.jm.ui.screens.HomeDialAction
import com.par9uet.jm.ui.screens.HomeEhViewerSearchBar
import com.par9uet.jm.ui.screens.HomePrimaryChannel
import com.par9uet.jm.ui.screens.HomeScreen
import com.par9uet.jm.ui.screens.FavoritesModalHost
import com.par9uet.jm.ui.screens.rememberHomeArcDialState
import com.par9uet.jm.ui.screens.resolveDialModeForState
import com.par9uet.jm.ui.screens.resolveHomePrimaryChannel
import com.par9uet.jm.ui.screens.resolveMinimalHomeTopTitle
import com.par9uet.jm.ui.navigation.LocalMainNavController
import com.par9uet.jm.ui.models.LocalTabletLayoutEnabled
import com.par9uet.jm.ui.components.LocalCoverWorkActive
import com.par9uet.jm.ui.components.MotionButton
import com.par9uet.jm.ui.components.isCoverPageVisible
import com.par9uet.jm.ui.screens.UserCollectComicScreen
import com.par9uet.jm.ui.screens.UserScreen
import com.par9uet.jm.ui.viewModel.HomeBrowseOrder
import com.par9uet.jm.ui.viewModel.HomeViewModel
import com.par9uet.jm.ui.viewModel.UserViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinActivityViewModel

@Composable
fun TabScreen(
    tabName: String,
    homeViewModel: HomeViewModel = koinActivityViewModel(),
    favoritesViewModel: FavoritesViewModel = koinActivityViewModel(),
    userViewModel: UserViewModel = koinActivityViewModel(),
) {
    val mainNavController = LocalMainNavController.current
    val authState by userViewModel.authState.collectAsState()
    val isAuthenticated = authState == SessionReadiness.Authenticated
    val canShowAuthenticatedUi = authState != SessionReadiness.Unauthenticated
    val hasUnreadNotifications by homeViewModel.hasUnreadNotifications.collectAsState()
    val onHomeSearch = { mainNavController.navigate("comicSearch") }
    val onHomeDinner = { mainNavController.navigate("dinner") }
    val onHomeWeekly = { mainNavController.navigate("comicRecommend") }
    val initialTab = MainTab.fromRoute(tabName) ?: MainTab.Home
    val pagerState = rememberPagerState(
        initialPage = initialTab.index,
        pageCount = { MainTab.ordered.size },
    )
    val coroutineScope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    val homeState by homeViewModel.homeState.collectAsState()
    val homePromoteSections = remember(homeState.categories) {
        homeState.categories.filter { it.id.startsWith("net_") }
    }
    val activeHomeChannel = resolveHomePrimaryChannel(homeState.selectedCategoryId)
    var lastDiscoverCategoryId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(homeState.selectedCategoryId) {
        val currentId = homeState.selectedCategoryId
        if (currentId != null && resolveHomePrimaryChannel(currentId) == HomePrimaryChannel.DISCOVER) {
            lastDiscoverCategoryId = currentId
        }
    }
    val homePromoteMenuState = rememberGlassAnchoredMenuState()
    val homeBrowseSortMenuState = rememberGlassAnchoredMenuState()
    val homeDialState = rememberHomeArcDialState()
    var homeHeaderScrollFraction by remember { mutableFloatStateOf(0f) }
    val homeChromeState = remember(coroutineScope) { ScrollLinkedChromeState(coroutineScope) }
    val favoritesChromeState = remember(coroutineScope) { ScrollLinkedChromeState(coroutineScope) }
    DisposableEffect(homeChromeState, favoritesChromeState) {
        onDispose {
            homeChromeState.dispose()
            favoritesChromeState.dispose()
        }
    }
    var favoritesFolderDeckExpanded by remember { mutableStateOf(false) }
    val favoritesFolderMenuState = rememberGlassAnchoredMenuState()
    val favoritesState by favoritesViewModel.folderUiState.collectAsState()
    val favoritesFolderPreviews by favoritesViewModel.folderPreviews.collectAsState()
    val selectedFavoriteFolderId = favoritesState.selectedFolderId
    val favoriteFolderList = favoritesState.folders

    fun dispatchHomeDialAction(action: HomeDialAction) {
        homeChromeState.reveal(animate = true)
        when (action) {
            is HomeDialAction.SelectCategory -> homeViewModel.selectHomeCategory(action.categoryId)
            is HomeDialAction.SelectRankingBoard -> homeViewModel.selectRankingBoard(action.board)
            is HomeDialAction.SelectBrowseGenre -> homeViewModel.selectBrowseFilter(genre = action.genre)
            is HomeDialAction.SelectDiscover -> homeViewModel.selectDiscoverMode(action.mode)
            HomeDialAction.OpenWeekly -> onHomeWeekly()
            HomeDialAction.OpenDinner -> onHomeDinner()
        }
    }

    // Only one programmatic pager animation may run at a time; the last click wins.
    var tabNavigationJob by remember { mutableStateOf<Job?>(null) }
    var tabNavigationGeneration by remember { mutableIntStateOf(0) }
    // While a programmatic animation is active, the bottom bar shows its target page.
    var pendingTargetPage by remember { mutableIntStateOf(-1) }
    val selectedTab = MainTab.fromIndex(
        when {
            pendingTargetPage >= 0 -> pendingTargetPage
            pagerState.isScrollInProgress -> pagerState.currentPage
            else -> pagerState.settledPage
        }
    )

    LaunchedEffect(selectedTab) {
        favoritesFolderMenuState.dismiss()
        favoritesFolderDeckExpanded = false
        homePromoteMenuState.dismiss()
        homeBrowseSortMenuState.dismiss()
        if (selectedTab != MainTab.Home) {
            homeDialState.dismiss()
            homeChromeState.reveal(animate = false)
        }
        if (selectedTab != MainTab.Collect) {
            favoritesChromeState.reveal(animate = false)
        }
    }

    fun selectTab(tab: MainTab) {
        if (mainNavController.openLoginForGuestTab(tab, userViewModel.authState.value == SessionReadiness.Unauthenticated)) {
            tabNavigationGeneration++
            tabNavigationJob?.cancel()
            tabNavigationJob = null
            pendingTargetPage = -1
            return
        }
        val targetIndex = tab.index
        if (shouldIgnoreTabSelection(
                settledPage = pagerState.settledPage,
                pendingTargetPage = pendingTargetPage.takeIf { it >= 0 },
                isScrollInProgress = pagerState.isScrollInProgress,
                requestedPage = targetIndex,
            )
        ) {
            return
        }
        tabNavigationJob?.cancel()
        pendingTargetPage = targetIndex
        val generation = ++tabNavigationGeneration
        tabNavigationJob = coroutineScope.launch {
            try {
                pagerState.animateScrollToPage(
                    page = targetIndex,
                    animationSpec = NavigationMotion.MainTabAnimationSpec,
                )
            } finally {
                // Only the latest click may clear the pending target; superseded jobs must
                // leave the newer target untouched.
                if (tabNavigationGeneration == generation) {
                    pendingTargetPage = -1
                }
            }
        }
    }

    // TabScreen reports visibility and authentication transitions; Favorites owns the policy
    // and decides whether those transitions should start a sync.
    LaunchedEffect(pagerState.settledPage) {
        favoritesViewModel.onIntent(
            if (pagerState.settledPage == MainTab.Collect.index) {
                FavoritesIntent.Entered
            } else {
                FavoritesIntent.Left
            }
        )
        if (pagerState.settledPage != MainTab.Collect.index) {
            favoritesFolderMenuState.dismiss()
            keyboardController?.hide()
        }
    }
    LaunchedEffect(isAuthenticated) {
        favoritesViewModel.onIntent(FavoritesIntent.AccountStateChanged(isAuthenticated))
    }

    BoxWithConstraints {
        // 平板模式由设置开关决定（首次安装会询问）；组合根 ProvideTabletLayout 统一注入。
        val useNavigationRail = LocalTabletLayoutEnabled.current
        // 导航按钮（首页/收藏/设置）是否隐藏：未显式设置时跟随平板布局——平板默认隐藏。
        val miscSettings by homeViewModel.misc.collectAsState()
        val hideNavigation = miscSettings.hideNavigationButtons ?: useNavigationRail
        val wideSettingsLayout = useNavigationRail && maxWidth >= TabletLayoutMinWidth && maxWidth > maxHeight
        // Portrait uses the available width; only an enabled floating rail needs left clearance.
        val settingsStartPadding by animateDpAsState(
            if (useNavigationRail && (wideSettingsLayout || !hideNavigation)) TabletFloatingNavDefaults.settingsHorizontalInset else 16.dp,
            tween(if (motionEnabled()) 240 else 0), label = "settings-start-padding",
        )
        val settingsEndPadding by animateDpAsState(
            if (wideSettingsLayout) TabletFloatingNavDefaults.settingsHorizontalInset else 16.dp,
            tween(if (motionEnabled()) 240 else 0), label = "settings-end-padding",
        )
        val navigationVisibility = remember(useNavigationRail, selectedTab) {
            ScrollAwareNavigationState(coroutineScope)
        }
        DisposableEffect(navigationVisibility, hideNavigation) {
            onDispose { navigationVisibility.dispose() }
        }
        val anchoredMenuMaxHeight = maxHeight * 0.56f
        val glassStyle = GlassStyle.Default
        val navigationBarInset = with(LocalDensity.current) {
            WindowInsets.navigationBars.getBottom(this).toDp()
        }
        val statusBarInset = with(LocalDensity.current) {
            WindowInsets.statusBars.getTop(this).toDp()
        }
        // 方向 3 · 纯黑无界顶栏高度统一为 56dp，内容区紧贴上方呈现最大画面占比。
        val homeTopContentPadding = statusBarInset + 56.dp
        val favoritesTopContentPadding = statusBarInset + 56.dp
        val settingsTopContentPadding = statusBarInset + 56.dp
        val contentBottomPadding =
            if (useNavigationRail || hideNavigation) {
                // 平板或隐藏导航时只保留系统手势区，内容不再给底栏让位。
                navigationBarInset
            } else {
                56.dp + navigationBarInset
            }

        val pagerContent: @Composable (Modifier) -> Unit = { pagerModifier ->
            HorizontalPager(
                state = pagerState,
                modifier = pagerModifier,
                key = { page -> MainTab.fromIndex(page).route },
                // There are only three primary pages; retain them to preserve scroll and
                // paging composition state without recreating work on every tab switch.
                beyondViewportPageCount = MainTab.ordered.lastIndex,
                userScrollEnabled = !homeDialState.isOpen && !favoritesFolderDeckExpanded,
            ) { page ->
                val coverWorkActive by remember(pagerState, page) {
                    derivedStateOf {
                        isCoverPageVisible(page, pagerState.currentPage, pagerState.currentPageOffsetFraction)
                    }
                }
                CompositionLocalProvider(LocalCoverWorkActive provides coverWorkActive) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                if (motionEnabled()) {
                                    val pageOffset = kotlin.math.abs(
                                        (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                                    ).coerceIn(0f, 1f)
                                    val depthScale = 1f - 0.016f * pageOffset
                                    scaleX = depthScale
                                    scaleY = depthScale
                                    alpha = 1f - 0.22f * pageOffset
                                }
                            },
                    ) {
                        when (MainTab.fromIndex(page)) {
                            MainTab.Home -> HomeScreen(
                                isActive = selectedTab == MainTab.Home,
                                topContentPadding = homeTopContentPadding,
                                bottomContentPadding = contentBottomPadding,
                                promoteMenuState = homePromoteMenuState,
                                browseSortMenuState = homeBrowseSortMenuState,
                                onScrollFractionChange = { homeHeaderScrollFraction = it },
                                dialState = homeDialState,
                                onDialAction = ::dispatchHomeDialAction,
                                chromeState = homeChromeState,
                            )
                            MainTab.Collect -> if (canShowAuthenticatedUi) {
                                UserCollectComicScreen(
                                    favoritesViewModel = favoritesViewModel,
                                    topContentPadding = favoritesTopContentPadding,
                                    bottomContentPadding = contentBottomPadding,
                                    chromeState = favoritesChromeState,
                                )
                            } else {
                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text("登录后查看收藏", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    MotionButton(onClick = { selectTab(MainTab.Collect) }) { Text("登录") }
                                }
                            }
                            MainTab.Settings -> UserScreen(
                                onOpenFavorites = {
                                    favoritesViewModel.onIntent(FavoritesIntent.FolderSelected(0))
                                    selectTab(MainTab.Collect)
                                },
                                hasUnreadNotifications = hasUnreadNotifications,
                                topContentPadding = settingsTopContentPadding,
                                bottomContentPadding = contentBottomPadding,
                                startContentPadding = settingsStartPadding,
                                endContentPadding = settingsEndPadding,
                            )
                        }
                    }
                }
            }
        }

        // 手机/平板共用 1:1 像素跟手丝绸 chrome（绘制期读浮点，零重组）
        val minimalHomeTitle = remember(homeState, homePromoteSections) {
            resolveMinimalHomeTopTitle(homeState, homePromoteSections)
        }
        val currentDialMode = remember(homeState.selectedCategoryId, homePromoteSections.size) {
            resolveDialModeForState(homeState, homePromoteSections.isNotEmpty())
        }

        val glassChrome: @Composable () -> Unit = {
            Box(Modifier.fillMaxSize()) {
                if (selectedTab == MainTab.Home) {
                    HomeEhViewerSearchBar(
                        statusBarInset = statusBarInset,
                        channelLabel = minimalHomeTitle,
                        selectedCategoryId = homeState.selectedCategoryId,
                        browseOrderLabel = homeState.browseOrder.label,
                        browseSortMenuState = homeBrowseSortMenuState,
                        interactive = !homeDialState.isOpen && homeChromeState.isMostlyVisible,
                        onOpenDial = {
                            homeChromeState.reveal(animate = true)
                            homeDialState.openFromButton(currentDialMode)
                        },
                        onSearch = onHomeSearch,
                        onRefreshDiscover = { homeViewModel.refreshSelectedHomeCategory(isUserPull = true) },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .graphicsLayer {
                                val collapse = if (homeDialState.isOpen) 0f else homeChromeState.collapseFraction
                                val hideOffsetPx = statusBarInset.toPx() + 84.dp.toPx()
                                translationY = -collapse * hideOffsetPx
                                alpha = (1f - collapse * 1.15f).coerceIn(0f, 1f)
                            },
                    )
                } else if (selectedTab == MainTab.Collect && canShowAuthenticatedUi) {
                    FavoritesVisualFolderDeckOverlay(
                        expanded = favoritesFolderDeckExpanded,
                        topBarBottomOffset = statusBarInset + 54.dp,
                        selectedFolderId = selectedFavoriteFolderId,
                        folders = favoriteFolderList,
                        folderPreviews = favoritesFolderPreviews,
                        onSelectFolder = { folderId ->
                            favoritesViewModel.onIntent(FavoritesIntent.FolderSelected(folderId))
                        },
                        onManageFolders = {
                            favoritesViewModel.onIntent(FavoritesIntent.FolderManagementOpened)
                        },
                        onDismiss = { favoritesFolderDeckExpanded = false },
                    )
                    FavoritesVariableGlassTopBar(
                        statusBarInset = statusBarInset,
                        favoritesViewModel = favoritesViewModel,
                        folderMenuState = favoritesFolderMenuState,
                        folderDeckExpanded = favoritesFolderDeckExpanded,
                        onToggleFolderDeck = {
                            favoritesChromeState.reveal(animate = true)
                            favoritesFolderDeckExpanded = !favoritesFolderDeckExpanded
                        },
                        onDismissFolderDeck = { favoritesFolderDeckExpanded = false },
                        interactive = favoritesFolderDeckExpanded || favoritesChromeState.isMostlyVisible,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .graphicsLayer {
                                val collapse = if (favoritesFolderDeckExpanded) 0f else favoritesChromeState.collapseFraction
                                val hideOffsetPx = statusBarInset.toPx() + 84.dp.toPx()
                                translationY = -collapse * hideOffsetPx
                                alpha = (1f - collapse * 1.15f).coerceIn(0f, 1f)
                            },
                    )
                } else if (selectedTab == MainTab.Settings) {
                    val settingsBg = MaterialTheme.colorScheme.background
                    val settingsTopFeather = remember(settingsBg) {
                        Brush.verticalGradient(
                            0.0f to settingsBg,
                            0.80f to settingsBg.copy(alpha = 0.92f),
                            1.0f to Color.Transparent,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(statusBarInset + 56.dp)
                            .background(settingsTopFeather)
                            .padding(top = statusBarInset, start = 16.dp, end = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = MainTab.Settings.topBarTitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 19.sp,
                            letterSpacing = (-0.3).sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        com.par9uet.jm.ui.components.MotionIconButton(
                            onClick = { mainNavController.navigate("appLocalSetting") },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = androidx.compose.material.icons.Icons.Rounded.Settings,
                                contentDescription = "设置",
                                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.94f),
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                }
                if (!useNavigationRail && !hideNavigation) {
                    val livePagerPosition = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                        .coerceIn(0f, MainTab.ordered.lastIndex.toFloat())
                    BottomNavigationBarComponent(
                        selectedTab = selectedTab,
                        onTabSelected = { tab ->
                            val canTap = when (selectedTab) {
                                MainTab.Home -> homeDialState.isOpen || homeChromeState.isMostlyVisible
                                MainTab.Collect -> !canShowAuthenticatedUi || favoritesFolderDeckExpanded || favoritesChromeState.isMostlyVisible
                                MainTab.Settings -> true
                            }
                            if (canTap) selectTab(tab)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .graphicsLayer {
                                val swipeReveal = 1f - (kotlin.math.abs(pagerState.currentPageOffsetFraction) / 0.16f).coerceIn(0f, 1f)
                                val collapse = when {
                                    selectedTab == MainTab.Home && !homeDialState.isOpen ->
                                        homeChromeState.collapseFraction * swipeReveal
                                    selectedTab == MainTab.Collect && canShowAuthenticatedUi && !favoritesFolderDeckExpanded ->
                                        favoritesChromeState.collapseFraction * swipeReveal
                                    else -> 0f
                                }
                                val hideOffsetPx = 92.dp.toPx() + navigationBarInset.toPx()
                                translationY = collapse * hideOffsetPx
                                alpha = (1f - collapse * 1.15f).coerceIn(0f, 1f)
                            },
                        navigationBarInset = navigationBarInset,
                        pagerPosition = livePagerPosition,
                    )
                }
                if (selectedTab == MainTab.Home) {
                    GlassAnchoredMenu(
                        state = homeBrowseSortMenuState,
                        surfaceId = "home-browse-sort-glass-menu",
                        alignment = GlassMenuAlignment.END,
                        width = 160.dp,
                        menuMaxHeight = anchoredMenuMaxHeight,
                    ) {
                        HomeBrowseOrder.entries.forEach { order ->
                            GlassMenuItem(
                                text = order.label,
                                leadingIcon = Icons.AutoMirrored.Rounded.Sort,
                                selected = order == homeState.browseOrder,
                                onClick = {
                                    homeBrowseSortMenuState.dismiss()
                                    homeViewModel.selectBrowseFilter(order = order)
                                },
                            )
                        }
                    }
                    HomeArcRadialWheelOverlay(
                        state = homeDialState,
                        homeState = homeState,
                        promoteSections = homePromoteSections,
                        onAction = ::dispatchHomeDialAction,
                    )
                }
                if (selectedTab == MainTab.Collect && canShowAuthenticatedUi) {
                    GlassAnchoredMenu(
                        state = favoritesFolderMenuState,
                        surfaceId = "favorites-folder-glass-menu",
                        alignment = GlassMenuAlignment.START,
                        width = 236.dp,
                        menuMaxHeight = anchoredMenuMaxHeight,
                    ) {
                        GlassMenuItem(
                            text = "全部收藏",
                            leadingIcon = Icons.Rounded.Bookmarks,
                            selected = selectedFavoriteFolderId == 0,
                            onClick = {
                                favoritesFolderMenuState.dismiss()
                                favoritesViewModel.onIntent(FavoritesIntent.FolderSelected(0))
                            },
                        )
                        favoriteFolderList.entries
                            .filter { it.key != "0" }
                            .forEach { (folderId, folderName) ->
                                val numericFolderId = folderId.toIntOrNull()
                                    ?: return@forEach
                                GlassMenuItem(
                                    text = folderName,
                                    leadingIcon = Icons.Rounded.Folder,
                                    selected = selectedFavoriteFolderId == numericFolderId,
                                    onClick = {
                                        favoritesFolderMenuState.dismiss()
                                        favoritesViewModel.onIntent(
                                            FavoritesIntent.FolderSelected(numericFolderId)
                                        )
                                    },
                                )
                            }
                        GlassMenuDivider()
                        GlassMenuItem(
                            text = "管理收藏夹",
                            leadingIcon = Icons.Rounded.Folder,
                            onClick = {
                                favoritesFolderMenuState.dismiss()
                                favoritesViewModel.onIntent(FavoritesIntent.FolderManagementOpened)
                            },
                        )
                    }
                }
                if (selectedTab == MainTab.Collect && canShowAuthenticatedUi) {
                    FavoritesModalHost(favoritesViewModel)
                }
            }
        }

        if (useNavigationRail) {
            // 内容占满整宽；导航按钮悬浮在左侧 overlay，不再占布局位。
            GlassCaptureHost(
                modifier = Modifier.fillMaxSize(),
                sourceContent = {
                    pagerContent(Modifier.fillMaxSize().then(
                        if (hideNavigation) Modifier else Modifier.nestedScroll(navigationVisibility)
                    ))
                },
                overlayContent = {
                    Box(modifier = Modifier.fillMaxSize()) {
                        AnimatedVisibility(
                            visible = !hideNavigation && navigationVisibility.visible,
                            modifier = Modifier.align(Alignment.CenterStart),
                            enter = slideInHorizontally(tween(180)) { -it },
                            exit = slideOutHorizontally(tween(180)) { -it },
                        ) {
                            TabletFloatingNavigationButtons(
                                selectedTab = selectedTab,
                                onTabSelected = ::selectTab,
                                modifier = Modifier.padding(start = TabletFloatingNavDefaults.outerMargin),
                            )
                        }
                        glassChrome()
                    }
                },
            )
        } else {
            GlassCaptureHost(
                modifier = Modifier.fillMaxSize(),
                sourceContent = {
                    pagerContent(Modifier.fillMaxSize())
                },
                overlayContent = glassChrome,
            )
        }
    }
}
