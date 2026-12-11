package com.par9uet.jm.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.desktop.core.DesktopDownloadManager
import com.par9uet.jm.desktop.core.DesktopDownloadedComic
import com.par9uet.jm.desktop.core.DesktopImagePipeline
import com.par9uet.jm.desktop.core.DesktopJmClient
import com.par9uet.jm.desktop.core.DesktopStorage
import kotlinx.coroutines.delay

enum class DesktopMainTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    HOME("首页", Icons.Rounded.Home, Icons.Outlined.Home),
    FAVORITES("收藏", Icons.Rounded.Bookmark, Icons.Outlined.BookmarkBorder),
    HISTORY("历史", Icons.Rounded.History, Icons.Outlined.History),
    USER("个人", Icons.Rounded.Person, Icons.Outlined.Person),
    SETTINGS("设置", Icons.Rounded.Settings, Icons.Outlined.Settings),
}

sealed interface DesktopRoute {
    data object RootTabs : DesktopRoute
    data class Search(val initialQuery: String = "") : DesktopRoute
    data object Weekly : DesktopRoute
    data object Dinner : DesktopRoute
    data class ComicDetail(val comicId: Int, val initialComic: Comic? = null) : DesktopRoute
    data class Reader(
        val comic: Comic,
        val chapterId: Int,
        val startPage: Int = 0,
        val localOnly: Boolean = false,
    ) : DesktopRoute
    data object MyComments : DesktopRoute
    data object History : DesktopRoute
    data object Downloads : DesktopRoute
    data class DownloadDetail(val downloaded: DesktopDownloadedComic) : DesktopRoute
    data object DownloadQueue : DesktopRoute
    data object ContentFilter : DesktopRoute
    data object Notifications : DesktopRoute
    data object SignIn : DesktopRoute
    data object Settings : DesktopRoute
    data object Logs : DesktopRoute
}

@Composable
fun HitonseeDesktopApp(
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    autoBootstrap: Boolean = true,
    onRegisterWindowKeyHandler: (((KeyEvent) -> Boolean)?) -> Unit = {},
    onRegisterWindowMagnifyHandler: (((Double) -> Unit)?) -> Unit = {},
    onDarkThemeChanged: (Boolean) -> Unit = {},
) {
    val storage = remember { DesktopStorage() }
    val client = remember { DesktopJmClient(storage) }
    val imagePipeline = remember { DesktopImagePipeline(client) }
    val downloadManager = remember { DesktopDownloadManager(storage, client, imagePipeline) }

    val settings by storage.settings.collectAsState()
    var activeTab by remember { mutableStateOf(DesktopMainTab.HOME) }
    val backStack = remember { mutableStateListOf<DesktopRoute>(DesktopRoute.RootTabs) }
    var refreshSignal by remember { mutableIntStateOf(0) }
    val readerKeyHandlerState = remember { mutableStateOf<((KeyEvent) -> Boolean)?>(null) }

    var toastText by remember { mutableStateOf<String?>(null) }
    var toastSeq by remember { mutableIntStateOf(0) }

    fun showToast(msg: String) {
        if (msg.isBlank() || msg.contains("coroutine was canceled", ignoreCase = true)) return
        toastText = msg
        toastSeq++
    }

    LaunchedEffect(toastSeq) {
        if (toastText != null) {
            delay(2200L)
            toastText = null
        }
    }

    LaunchedEffect(autoBootstrap) {
        if (autoBootstrap) client.bootstrap()
    }

    LaunchedEffect(settings.darkTheme) {
        onDarkThemeChanged(settings.darkTheme)
    }

    fun navigate(route: DesktopRoute) {
        backStack.add(route)
    }

    fun popBack() {
        if (backStack.size > 1) {
            backStack.removeAt(backStack.lastIndex)
        }
    }

    val currentRoute = backStack.lastOrNull() ?: DesktopRoute.RootTabs
    val currentRouteState by rememberUpdatedState(currentRoute)

    val dispatchKeyEvent: (KeyEvent) -> Boolean = remember {
        { ev ->
            val route = currentRouteState
            if (route is DesktopRoute.Reader) {
                readerKeyHandlerState.value?.invoke(ev) ?: false
            } else if (ev.type != KeyEventType.KeyDown) {
                false
            } else {
                val isCmdOrCtrl = ev.isMetaPressed || ev.isCtrlPressed
                when {
                    ev.key == Key.Escape && backStack.size > 1 -> {
                        popBack()
                        true
                    }
                    isCmdOrCtrl && ev.key == Key.F -> {
                        if (route !is DesktopRoute.Search) navigate(DesktopRoute.Search())
                        true
                    }
                    route is DesktopRoute.RootTabs && ((isCmdOrCtrl && ev.key == Key.R) || ev.key == Key.F5) -> {
                        refreshSignal++
                        true
                    }
                    else -> false
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onRegisterWindowKeyHandler(dispatchKeyEvent)
        onDispose { onRegisterWindowKeyHandler(null) }
    }

    HitonseeDesktopTheme(
        paletteId = settings.paletteId,
        darkTheme = settings.darkTheme,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .onPreviewKeyEvent(dispatchKeyEvent),
        ) {
            // Seamless pure-black OLED macOS title bar strip (transparentTitleBar + fullWindowContent)
            if (isDesktopMacOs && !isFullscreen) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                        .background(MaterialTheme.colorScheme.background),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Hitonsee",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    )
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            // Keep RootTabs always mounted underneath sub-routes (hidden with zero layout cost)
            // so returning from Detail/Reader/Search NEVER loses Home/Favorites scroll position or data!
            Box(modifier = Modifier.keepAliveVisibility(currentRoute is DesktopRoute.RootTabs)) {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val useSideRail = maxWidth >= 680.dp
                    if (useSideRail) {
                        Row(modifier = Modifier.fillMaxSize()) {
                            DesktopLeftNavRail(
                                activeTab = activeTab,
                                onSelect = { activeTab = it },
                            )
                            Box(
                                modifier = Modifier
                                    .width(0.5.dp)
                                    .fillMaxHeight()
                                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                            )
                            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                RootTabContent(
                                    activeTab = activeTab,
                                    client = client,
                                    imagePipeline = imagePipeline,
                                    storage = storage,
                                    downloadManager = downloadManager,
                                    refreshSignal = refreshSignal,
                                    onSelectTab = { activeTab = it },
                                    onNavigate = ::navigate,
                                    onShowToast = ::showToast,
                                )
                            }
                        }
                    } else {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                RootTabContent(
                                    activeTab = activeTab,
                                    client = client,
                                    imagePipeline = imagePipeline,
                                    storage = storage,
                                    downloadManager = downloadManager,
                                    refreshSignal = refreshSignal,
                                    onSelectTab = { activeTab = it },
                                    onNavigate = ::navigate,
                                    onShowToast = ::showToast,
                                )
                            }
                            DesktopBottomNavBar(
                                activeTab = activeTab,
                                onSelect = { activeTab = it },
                            )
                        }
                    }
                }
            }

            when (currentRoute) {
                is DesktopRoute.RootTabs -> Unit

                is DesktopRoute.Search -> DesktopSearchScreen(
                    initialQuery = currentRoute.initialQuery,
                    client = client,
                    imagePipeline = imagePipeline,
                    storage = storage,
                    onBack = ::popBack,
                    onOpenComic = { comic -> navigate(DesktopRoute.ComicDetail(comic.id, comic)) },
                    onOpenComicId = { id -> navigate(DesktopRoute.ComicDetail(id, null)) },
                    onShowToast = ::showToast,
                )

                is DesktopRoute.Weekly -> DesktopWeeklyScreen(
                    client = client,
                    imagePipeline = imagePipeline,
                    storage = storage,
                    onBack = ::popBack,
                    onOpenComic = { comic -> navigate(DesktopRoute.ComicDetail(comic.id, comic)) },
                )

                is DesktopRoute.Dinner -> DesktopDinnerScreen(
                    client = client,
                    imagePipeline = imagePipeline,
                    onBack = ::popBack,
                    onOpenComicId = { id -> navigate(DesktopRoute.ComicDetail(id, null)) },
                )

                is DesktopRoute.ComicDetail -> DesktopComicDetailScreen(
                    comicId = currentRoute.comicId,
                    initialComic = currentRoute.initialComic,
                    client = client,
                    imagePipeline = imagePipeline,
                    storage = storage,
                    downloadManager = downloadManager,
                    onBack = ::popBack,
                    onOpenComic = { c -> navigate(DesktopRoute.ComicDetail(c.id, c)) },
                    onSearchQuery = { q -> navigate(DesktopRoute.Search(q)) },
                    onStartRead = { comic, chId, page, localOnly ->
                        navigate(DesktopRoute.Reader(comic, chId, page, localOnly))
                    },
                    onShowToast = ::showToast,
                )

                is DesktopRoute.Reader -> DesktopReaderScreen(
                    comic = currentRoute.comic,
                    initialChapterId = currentRoute.chapterId,
                    initialPageIndex = currentRoute.startPage,
                    localOnly = currentRoute.localOnly,
                    isFullscreen = isFullscreen,
                    onToggleFullscreen = onToggleFullscreen,
                    client = client,
                    imagePipeline = imagePipeline,
                    storage = storage,
                    downloadManager = downloadManager,
                    onBack = ::popBack,
                    onShowToast = ::showToast,
                    onRegisterKeyHandler = { handler -> readerKeyHandlerState.value = handler },
                    onRegisterMagnifyHandler = onRegisterWindowMagnifyHandler,
                )

                is DesktopRoute.MyComments -> DesktopMyCommentsScreen(
                    client = client,
                    onBack = ::popBack,
                    onOpenComicId = { id -> navigate(DesktopRoute.ComicDetail(id, null)) },
                )

                is DesktopRoute.History -> DesktopHistoryScreen(
                    imagePipeline = imagePipeline,
                    storage = storage,
                    onBack = ::popBack,
                    onOpenComicId = { id -> navigate(DesktopRoute.ComicDetail(id, null)) },
                    onShowToast = ::showToast,
                )

                is DesktopRoute.Downloads -> DesktopDownloadsScreen(
                    imagePipeline = imagePipeline,
                    storage = storage,
                    downloadManager = downloadManager,
                    onBack = ::popBack,
                    onOpenQueue = { navigate(DesktopRoute.DownloadQueue) },
                    onOpenDownloadDetail = { dl -> navigate(DesktopRoute.DownloadDetail(dl)) },
                    onShowToast = ::showToast,
                )

                is DesktopRoute.DownloadDetail -> DesktopDownloadDetailScreen(
                    downloaded = currentRoute.downloaded,
                    imagePipeline = imagePipeline,
                    storage = storage,
                    downloadManager = downloadManager,
                    onBack = ::popBack,
                    onStartOfflineRead = { comic, chId ->
                        navigate(DesktopRoute.Reader(comic, chId, 0, localOnly = true))
                    },
                    onOpenOnlineDetail = { id -> navigate(DesktopRoute.ComicDetail(id, null)) },
                    onShowToast = ::showToast,
                )

                is DesktopRoute.DownloadQueue -> DesktopDownloadQueueScreen(
                    downloadManager = downloadManager,
                    onBack = ::popBack,
                )

                is DesktopRoute.ContentFilter -> DesktopContentFilterScreen(
                    storage = storage,
                    onBack = ::popBack,
                )

                is DesktopRoute.Notifications -> DesktopNotificationsScreen(
                    client = client,
                    onBack = ::popBack,
                )

                is DesktopRoute.SignIn -> DesktopSignInScreen(
                    client = client,
                    onBack = ::popBack,
                    onShowToast = ::showToast,
                )

                is DesktopRoute.Settings -> DesktopSettingsScreen(
                    client = client,
                    storage = storage,
                    onBack = ::popBack,
                    onOpenLogs = { navigate(DesktopRoute.Logs) },
                    onShowToast = ::showToast,
                )

                is DesktopRoute.Logs -> DesktopLogViewerScreen(
                    onBack = ::popBack,
                    onShowToast = ::showToast,
                )
            }

            // Bottom Toast Overlay (auto-dismisses quickly & clickable to dismiss immediately)
            androidx.compose.animation.AnimatedVisibility(
                visible = toastText != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 26.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 10.dp,
                    modifier = Modifier.clickable { toastText = null },
                ) {
                    Text(
                        text = toastText.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    )
                }
            }
            }
        }
    }
}

/**
 * Keeps a composable tree mounted in memory (preserving scroll position & loaded data)
 * while removing it completely from layout, draw, and pointer hit-testing when hidden.
 */
private fun Modifier.keepAliveVisibility(visible: Boolean): Modifier =
    (if (visible) this else this.clearAndSetSemantics {})
        .layout { measurable, constraints ->
            if (visible) {
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) {
                    placeable.place(0, 0)
                }
            } else {
                layout(0, 0) {}
            }
        }

@Composable
private fun RootTabContent(
    activeTab: DesktopMainTab,
    client: DesktopJmClient,
    imagePipeline: DesktopImagePipeline,
    storage: DesktopStorage,
    downloadManager: DesktopDownloadManager,
    refreshSignal: Int,
    onSelectTab: (DesktopMainTab) -> Unit,
    onNavigate: (DesktopRoute) -> Unit,
    onShowToast: (String) -> Unit,
) {
    // Keep root tabs alive so switching tabs preserves scroll position & loaded data!
    Box(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxSize().keepAliveVisibility(activeTab == DesktopMainTab.HOME)) {
            DesktopHomeScreen(
                client = client,
                imagePipeline = imagePipeline,
                storage = storage,
                refreshSignal = if (activeTab == DesktopMainTab.HOME) refreshSignal else 0,
                onOpenSearch = { onNavigate(DesktopRoute.Search()) },
                onOpenDinner = { onNavigate(DesktopRoute.Dinner) },
                onOpenWeekly = { onNavigate(DesktopRoute.Weekly) },
                onOpenComic = { comic -> onNavigate(DesktopRoute.ComicDetail(comic.id, comic)) },
                onShowToast = onShowToast,
            )
        }
        Box(modifier = Modifier.fillMaxSize().keepAliveVisibility(activeTab == DesktopMainTab.FAVORITES)) {
            DesktopFavoritesScreen(
                client = client,
                imagePipeline = imagePipeline,
                storage = storage,
                downloadManager = downloadManager,
                refreshSignal = if (activeTab == DesktopMainTab.FAVORITES) refreshSignal else 0,
                onOpenComic = { comic -> onNavigate(DesktopRoute.ComicDetail(comic.id, comic)) },
                onGoLogin = { onSelectTab(DesktopMainTab.USER) },
                onShowToast = onShowToast,
            )
        }
        Box(modifier = Modifier.fillMaxSize().keepAliveVisibility(activeTab == DesktopMainTab.HISTORY)) {
            DesktopHistoryScreen(
                imagePipeline = imagePipeline,
                storage = storage,
                onBack = {},
                onOpenComicId = { id -> onNavigate(DesktopRoute.ComicDetail(id, null)) },
                onShowToast = onShowToast,
                showBackButton = false,
            )
        }
        Box(modifier = Modifier.fillMaxSize().keepAliveVisibility(activeTab == DesktopMainTab.USER)) {
            DesktopUserScreen(
                client = client,
                imagePipeline = imagePipeline,
                storage = storage,
                onOpenSettings = { onSelectTab(DesktopMainTab.SETTINGS) },
                onOpenMyComments = { onNavigate(DesktopRoute.MyComments) },
                onOpenHistory = { onSelectTab(DesktopMainTab.HISTORY) },
                onOpenDownloads = { onNavigate(DesktopRoute.Downloads) },
                onOpenContentFilter = { onNavigate(DesktopRoute.ContentFilter) },
                onOpenNotifications = { onNavigate(DesktopRoute.Notifications) },
                onOpenSignIn = { onNavigate(DesktopRoute.SignIn) },
                onShowToast = onShowToast,
            )
        }
        Box(modifier = Modifier.fillMaxSize().keepAliveVisibility(activeTab == DesktopMainTab.SETTINGS)) {
            DesktopSettingsScreen(
                client = client,
                storage = storage,
                onBack = {},
                onOpenLogs = { onNavigate(DesktopRoute.Logs) },
                onShowToast = onShowToast,
                showBackButton = false,
            )
        }
    }
}

@Composable
private fun DesktopLeftNavRail(
    activeTab: DesktopMainTab,
    onSelect: (DesktopMainTab) -> Unit,
) {
    val topTabs = listOf(
        DesktopMainTab.HOME,
        DesktopMainTab.FAVORITES,
        DesktopMainTab.HISTORY,
        DesktopMainTab.USER,
    )
    Column(
        modifier = Modifier
            .width(68.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.background)
            .padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Spacer(Modifier.height(6.dp))
        topTabs.forEach { tab ->
            DesktopRailNavItem(
                tab = tab,
                selected = activeTab == tab,
                onClick = { onSelect(tab) },
            )
        }
        Spacer(Modifier.weight(1f))
        DesktopRailNavItem(
            tab = DesktopMainTab.SETTINGS,
            selected = activeTab == DesktopMainTab.SETTINGS,
            onClick = { onSelect(DesktopMainTab.SETTINGS) },
        )
    }
}

@Composable
private fun DesktopRailNavItem(
    tab: DesktopMainTab,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .width(52.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                else Color.Transparent
            )
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
    ) {
        Icon(
            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
            contentDescription = tab.label,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Text(
            text = tab.label,
            fontSize = 11.sp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DesktopBottomNavBar(
    activeTab: DesktopMainTab,
    onSelect: (DesktopMainTab) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.background,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().height(56.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DesktopMainTab.entries.forEach { tab ->
                val selected = activeTab == tab
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onSelect(tab) }
                        .padding(horizontal = 18.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                        contentDescription = tab.label,
                        tint = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                    if (selected) {
                        Spacer(Modifier.height(3.dp))
                        Box(
                            modifier = Modifier
                                .size(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
            }
        }
    }
}
