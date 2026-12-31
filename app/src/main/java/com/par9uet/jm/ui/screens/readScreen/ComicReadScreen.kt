package com.par9uet.jm.ui.screens.readScreen
import com.par9uet.jm.ui.components.ReimuLoadingIndicator

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.KeyEvent
import android.view.WindowManager
import com.par9uet.jm.MainActivity
import com.par9uet.jm.data.models.READER_BG_BLACK
import com.par9uet.jm.data.models.READER_BG_GRAY
import com.par9uet.jm.data.models.READER_BG_WHITE
import com.par9uet.jm.data.models.READER_ORIENTATION_LANDSCAPE
import com.par9uet.jm.data.models.READER_ORIENTATION_PORTRAIT
import com.par9uet.jm.data.models.READ_MODE_RTL
import com.par9uet.jm.data.models.READ_MODE_SCROLL
import com.par9uet.jm.ui.navigation.HierarchicalBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import com.par9uet.jm.ui.components.MotionButton as Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.par9uet.jm.ui.components.MotionTextButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.data.models.ComicChapter
import com.par9uet.jm.session.SessionReadiness
import com.par9uet.jm.ui.glass.GlassCaptureHost
import com.par9uet.jm.ui.glass.GlassBackdropMode
import com.par9uet.jm.ui.glass.GlassModal
import com.par9uet.jm.ui.glass.GlassSurfaceStyle
import com.par9uet.jm.ui.navigation.LocalMainNavController
import com.par9uet.jm.ui.screens.FavoriteFolderDialog
import com.par9uet.jm.ui.viewModel.ComicReadViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComicReadScreen(
    comicId: Int,
    historyId: Int = -1,
    localOnly: Boolean = false,
    fromStart: Boolean = false,
    comicReadViewModel: ComicReadViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val mainNavController = LocalMainNavController.current
    val isShowToolbar by comicReadViewModel.isShowToolBar
    val size = comicReadViewModel.size
    var currentIndexState by comicReadViewModel.currentIndexState
    val readMode by comicReadViewModel.readMode.collectAsState()
    val prefetchCount by comicReadViewModel.prefetchCount.collectAsState()
    val readerSettings by comicReadViewModel.readerSettings.collectAsState()
    val authState by comicReadViewModel.authState.collectAsState()
    val favoriteMembership by comicReadViewModel.favoriteMembership.collectAsState()
    val folderPicker by comicReadViewModel.favoriteFolderPicker.collectAsState()
    val comicPicState by comicReadViewModel.comicPicState.collectAsState()
    val comicDetailState by comicReadViewModel.comicDetailState.collectAsState()
    val localChapterList by comicReadViewModel.localChapterList.collectAsState()
    val readHistory by comicReadViewModel.readHistoryState.collectAsState()
    val comic = comicDetailState.data
    val picker = folderPicker?.takeIf { it.comicId == comic?.id }
    // A parent id equal to the chapter id carries no series information; let the VM resolve it.
    val historyKeyHint = historyId.takeIf { it > 0 && it != comicId } ?: -1
    val loading = comicPicState.isLoading
    val initialReaderIndex = if (size > 0) currentIndexState.coerceIn(0, size - 1) else 0
    val lazyListState = rememberLazyListState(initialFirstVisibleItemIndex = initialReaderIndex)
    val pagerState = rememberPagerState(initialPage = initialReaderIndex) { size }
    val zoomState = rememberReaderZoomState()
    val readerScope = rememberCoroutineScope()
    var targetIndex by remember { mutableIntStateOf(initialReaderIndex) }
    var activeDialog by remember { mutableStateOf<ReadPanelDialog?>(null) }
    val hasModalOpen = activeDialog != null || picker != null
    var selectedCacheChapterIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var autoReadActive by remember { mutableStateOf(false) }
    var showAutoReadBar by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    var loadedComicId by comicReadViewModel.loadedComicId
    val readHistoryComicId by comicReadViewModel.readHistoryComicId
    val readChapterIds = remember(readHistory, readHistoryComicId) {
        if (readHistoryComicId > 0) {
            comicReadViewModel.readChapterIds(readHistoryComicId)
        } else {
            emptySet()
        }
    }
    val readableChapters = if (localOnly) {
        localChapterList
    } else {
        comic?.comicChapterList.orEmpty()
    }
    val chapterIndex = remember(readableChapters, comicId) {
        readableChapters.indexOfFirst { it.id == comicId }
    }
    val previousChapter = remember(readableChapters, chapterIndex) {
        readableChapters.getOrNull(chapterIndex - 1)
    }
    val nextChapter = remember(readableChapters, chapterIndex) {
        readableChapters.getOrNull(chapterIndex + 1)
    }
    val hasMultipleChapters = remember(readableChapters, comicId) {
        readableChapters.size > 1 || readableChapters.any { it.id > 0 && it.id != comicId }
    }
    val currentChapterLabel = remember(readableChapters, chapterIndex, comic?.name) {
        resolveReaderChapterLabel(readableChapters, chapterIndex, comic?.name)
    }

    fun exitReader() {
        autoReadActive = false
        comicReadViewModel.endReading(comicId, localOnly)
        mainNavController.popBackStack()
    }

    fun stepPageByVolumeKey(delta: Int) {
        if (size <= 0) return
        autoReadActive = false
        val next = (currentIndexState + delta).coerceIn(0, size - 1)
        if (next == currentIndexState) return
        zoomState.reset()
        currentIndexState = next
        targetIndex = next
        comicReadViewModel.decodeIndex(next, context)
    }

    fun navigateToChapter(chapter: ComicChapter?, fromBeginning: Boolean = false) {
        if (chapter == null) return
        autoReadActive = false
        val targetRoute = if (localOnly) {
            "localComicRead/${chapter.id}"
        } else {
            val seriesId = comic?.seriesId?.toIntOrNull()
                ?.takeIf { it > 0 && it != comicId }
                ?: historyKeyHint.takeIf { it > 0 }
                ?: readHistoryComicId.takeIf { it > 0 && it != comicId }
            val query = buildList {
                seriesId?.let { add("historyId=$it") }
                if (fromBeginning) add("fromStart=true")
            }
            "comicRead/${chapter.id}" + if (query.isNotEmpty()) "?${query.joinToString("&")}" else ""
        }
        val currentDestinationId = mainNavController.currentBackStackEntry?.destination?.id
        mainNavController.navigate(targetRoute) {
            if (currentDestinationId != null) {
                popUpTo(currentDestinationId) { inclusive = true }
            }
        }
    }

    fun updateIndexFromReader(value: Float) {
        val target = value.toInt().coerceIn(0, maxOf(0, size - 1))
        if (target != currentIndexState) {
            zoomState.reset()
            currentIndexState = target
        }
    }

    fun jumpToIndex(index: Int) {
        if (size <= 0) return

        val target = index.coerceIn(0, size - 1)
        zoomState.reset()
        currentIndexState = target
        targetIndex = target
        comicReadViewModel.decodeIndex(target, context)
        comicReadViewModel.showToolBar()
    }

    // 用户能看到页码的地方只有底部工具栏（ToolsBar 是 currentIndexState 的纯函数，显示错必然是
    // 这个值错）。所以工具栏可见期间就按阅读器的**真实位置**持续对账：无论上游哪条同步链路
    // （翻页观察者、程序化滚动标志）曾经卡住，只要用户看得见工具栏，页码就是对的。
    //
    // 不做成"只在 false→true 那一刻检查"：真实位置和滚动状态都进 key，位置变了、滚动结束了
    // 都会再对一次账，补上"滑动还没停稳就点开工具栏"的那个窗口。
    //
    // 正在滚动（含程序化动画、拖页底滑块）时一律让位：那一刻页码本来就**故意**不等于真实位置——
    // 滑块正被用户拖着、或翻页动画还没走完，此时写回会把动画拽回旧页。
    val readerPage = readerVisiblePage(readMode, lazyListState, pagerState)
    val readerScrolling = readerIsScrolling(readMode, lazyListState, pagerState)
    LaunchedEffect(isShowToolbar, readMode, size, readerPage, readerScrolling) {
        if (!isShowToolbar || size <= 0) return@LaunchedEffect
        // 等一帧再判断：刚被要求跳页时，驱动它的那条链路要到这一帧才把 isScrollInProgress
        // 立起来。不等的话会把"拖到第 3 页"这种正在执行的请求当成页码过期，立刻拽回旧页。
        withFrameNanos { }
        if (readerIsScrolling(readMode, lazyListState, pagerState)) return@LaunchedEffect
        val page = readerVisiblePage(readMode, lazyListState, pagerState)
        if (page !in 0 until size) return@LaunchedEffect
        if (currentIndexState != page) {
            currentIndexState = page
            comicReadViewModel.decodeIndex(page, context)
        }
        // targetIndex 也要跟上：它还停在被卡住的旧页时，任何一次"targetIndex / list.size 变化"
        // 都会让阅读器跳回那一页（ComicPageRead 的 animateScrollToPage、ComicScrollRead 的
        // scrollToItem 都认这个旧目标）。这里写成真实页后，两个消费方都会看到"已在目标页"而空转。
        if (targetIndex != page) {
            targetIndex = page
        }
    }

    LaunchedEffect(comicId, historyId, localOnly) {
        if (localOnly) {
            comicReadViewModel.clearComicDetail()
            comicReadViewModel.getLocalComicPicList(comicId)
        } else {
            comicReadViewModel.getComicDetail(comicId, historyKeyHint)
            comicReadViewModel.getComicPicList(comicId, historyKeyHint)
        }
    }

    // Metadata and pages arrive independently. Restore only once both the real history key and
    // page count exist; a callback captured before metadata loaded otherwise always restored 0.
    LaunchedEffect(comicId, size, readHistoryComicId, loading) {
        if (!loading && size > 0 && readHistoryComicId > 0) {
            if (loadedComicId != comicId) {
                currentIndexState = if (fromStart) {
                    0
                } else {
                    comicReadViewModel.lastReadPageIndex(readHistoryComicId, comicId)
                        .coerceIn(0, size - 1)
                }
                loadedComicId = comicId
            }
            targetIndex = currentIndexState.coerceIn(0, size - 1)
            val resumeTitle = comic?.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: currentChapterLabel.takeIf { it.isNotBlank() }
            comicReadViewModel.beginReading(comicId, localOnly, resumeTitle)
            zoomState.reset()
            comicReadViewModel.decodeIndex(targetIndex, context)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    // Progress always saves; the resume mark is owned by beginReading/endReading so an
    // explicit back cannot be undone by this dispose-time checkpoint.
    val saveProgress by rememberUpdatedState {
        if (size > 0 && readHistoryComicId > 0 && loadedComicId == comicId) {
            val resumeTitle = comic?.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: currentChapterLabel.takeIf { it.isNotBlank() }
            comicReadViewModel.saveReadProgress(readHistoryComicId, comicId, currentIndexState, size)
            comicReadViewModel.markReading(comicId, localOnly, resumeTitle)
        }
    }
    DisposableEffect(lifecycleOwner, comicId) {
        val observer = LifecycleEventObserver { _, event ->
            // Process death need not call onDispose. ON_STOP is the durable background checkpoint.
            if (event == Lifecycle.Event.ON_STOP) {
                saveProgress()
                comicReadViewModel.hideToolBar()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            saveProgress()
            comicReadViewModel.dismissFavoriteFolderPicker(comicId)
        }
    }

    // 数据加载完成或阅读模式切换后，保持停留在当前页码
    LaunchedEffect(size, loadedComicId, readMode) {
        if (size > 0 && loadedComicId == comicId) {
            val idx = currentIndexState.coerceIn(0, size - 1)
            targetIndex = idx
            if (readMode == READ_MODE_SCROLL) {
                lazyListState.scrollToItem(idx)
            } else {
                pagerState.scrollToPage(idx)
            }
        }
    }

    // 自动阅读循环：条漫按帧丝滑匀速滚动，页漫/日漫按间隔自动翻页；到底或用户点击即自动暂停。
    LaunchedEffect(autoReadActive, readMode, readerSettings.autoScrollSpeed, size, hasModalOpen) {
        if (!autoReadActive || size <= 0 || hasModalOpen) return@LaunchedEffect
        val speed = readerSettings.autoScrollSpeed.coerceIn(1, 10)
        if (readMode == READ_MODE_SCROLL) {
            val pxPerSecond = with(density) { (36f + (speed - 1) * 32f).dp.toPx() }
            var lastFrameNs = withFrameNanos { it }
            while (isActive && autoReadActive) {
                val frameNs = withFrameNanos { it }
                val dtSec = ((frameNs - lastFrameNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                lastFrameNs = frameNs
                if (dtSec > 0f) {
                    if (!lazyListState.canScrollForward) {
                        autoReadActive = false
                        break
                    }
                    lazyListState.scrollBy(pxPerSecond * dtSec)
                }
            }
        } else {
            val intervalMs = (8_500L - (speed - 1) * 750L).coerceAtLeast(1_500L)
            while (isActive && autoReadActive) {
                delay(intervalMs)
                if (!autoReadActive) break
                val nextPage = pagerState.currentPage + 1
                if (nextPage >= size) {
                    autoReadActive = false
                    break
                }
                pagerState.animateScrollToPage(nextPage)
            }
        }
    }

    val view = LocalView.current
    val controller = remember(view, context) {
        val window = context.findActivity()?.window
        if (window == null) {
            null
        } else {
            WindowInsetsControllerCompat(window, view).apply {
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }
    LaunchedEffect(isShowToolbar) {
        if (isShowToolbar) {
            autoReadActive = false
            // Show/hide BOTH system bars together: splitting them dispatches two separate
            // inset changes, which makes the underlying page relayout twice (visible jump
            // when the navigation bar/dock reappears after leaving the reader).
            controller?.show(WindowInsetsCompat.Type.systemBars())
        } else {
            showAutoReadBar = false
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    // 屏幕常亮、方向锁定、自定义亮度均仅在阅读器内生效，退出时完整还原。
    LaunchedEffect(readerSettings.keepScreenOn) {
        val window = context.findActivity()?.window ?: return@LaunchedEffect
        if (readerSettings.keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    LaunchedEffect(readerSettings.customBrightnessEnabled, readerSettings.brightness) {
        val window = context.findActivity()?.window ?: return@LaunchedEffect
        val attrs = window.attributes
        attrs.screenBrightness = if (!readerSettings.customBrightnessEnabled) {
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        } else if (readerSettings.brightness <= 0) {
            0.01f
        } else {
            (readerSettings.brightness / 100f).coerceIn(0.01f, 1f)
        }
        window.attributes = attrs
    }
    val initialOrientation = remember(context) {
        context.findActivity()?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
    LaunchedEffect(readerSettings.orientation) {
        val activity = context.findActivity() ?: return@LaunchedEffect
        activity.requestedOrientation = when (readerSettings.orientation) {
            READER_ORIENTATION_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            READER_ORIENTATION_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    val windowOwner = remember { Any() }
    DisposableEffect(context, windowOwner) {
        activeReaderWindowOwner.set(windowOwner)
        val activity = context.findActivity()
        val window = activity?.window
        onDispose {
            // During chapter-to-chapter NavHost transition the new chapter mounts before the old
            // chapter disposes; only reset shared window state if no newer chapter took ownership.
            if (!activeReaderWindowOwner.compareAndSet(windowOwner, null)) return@onDispose
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (window != null) {
                val attrs = window.attributes
                attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = attrs
            }
            activity?.requestedOrientation = initialOrientation
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    // 音量键翻页：仅在阅读器前台、未打开弹窗且开关开启时接管音量键。
    val latestStepPage by rememberUpdatedState(::stepPageByVolumeKey)
    val volumeKeyOwner = remember { Any() }
    DisposableEffect(context, volumeKeyOwner, readerSettings.volumeKeyTurnEnabled, hasModalOpen, size) {
        val mainActivity = context.findActivity() as? MainActivity
        if (mainActivity != null && readerSettings.volumeKeyTurnEnabled && !hasModalOpen && size > 0) {
            mainActivity.setVolumeKeyHandler(volumeKeyOwner) { event ->
                when (event.keyCode) {
                    KeyEvent.KEYCODE_VOLUME_DOWN -> {
                        if (event.action == KeyEvent.ACTION_DOWN) latestStepPage(1)
                        true
                    }

                    KeyEvent.KEYCODE_VOLUME_UP -> {
                        if (event.action == KeyEvent.ACTION_DOWN) latestStepPage(-1)
                        true
                    }

                    else -> false
                }
            }
        } else {
            mainActivity?.clearVolumeKeyHandler(volumeKeyOwner)
        }
        onDispose {
            mainActivity?.clearVolumeKeyHandler(volumeKeyOwner)
        }
    }

    HierarchicalBackHandler {
        controller?.show(WindowInsetsCompat.Type.systemBars())
        // Latch exit BEFORE popBackStack so dispose-time markReading cannot revive it.
        exitReader()
    }

    val readerBackgroundColor = when (readerSettings.background) {
        READER_BG_BLACK -> Color.Black
        READER_BG_GRAY -> Color(0xFF1C1E24)
        READER_BG_WHITE -> Color(0xFFF7F7F7)
        else -> Color.Black
    }
    val nightDimAlpha = if (readerSettings.customBrightnessEnabled && readerSettings.brightness < 0) {
        (-readerSettings.brightness / 100f).coerceIn(0f, 0.75f)
    } else {
        0f
    }

    // The reader is a full-screen NavHost destination: keep its first frame opaque so the
    // sliding navigation spring never shows the previous screen through the loading state.
    // 阅读器内页启用真实高斯模糊（强度见 GlassMaterialStyle.ReaderBlurRadius，当前与全局一致），
    // 不再走 Frosted 色块。
    GlassCaptureHost(
        modifier = Modifier.fillMaxSize(),
        backdropMode = GlassBackdropMode.Blur,
        sourceContent = {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = readerBackgroundColor,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (loading) {
                        ReimuLoadingIndicator(modifier = Modifier.align(Alignment.Center))
                    } else if (size <= 0) {
                        Column(
                            modifier = Modifier.align(Alignment.Center).padding(horizontal = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = comicPicState.errorMsg.orEmpty().ifBlank { "暂无可阅读图片" },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            if (!localOnly && comicPicState.isError) {
                                Button(onClick = { comicReadViewModel.getComicPicList(comicId, historyKeyHint) }) {
                                    Text("重试")
                                }
                            }
                        }
                    } else {
                        ReaderChapterEdgePullContainer(
                            isVertical = readMode == READ_MODE_SCROLL,
                            isRtl = readMode == READ_MODE_RTL,
                            enabled = hasMultipleChapters && !zoomState.isZoomed && !hasModalOpen,
                            hasPreviousChapter = previousChapter != null,
                            hasNextChapter = nextChapter != null,
                            onTriggerPrevious = { navigateToChapter(previousChapter) },
                            onTriggerNext = { navigateToChapter(nextChapter, fromBeginning = true) },
                        ) {
                            if (readMode == READ_MODE_SCROLL) {
                                ComicScrollRead(
                                    lazyListState = lazyListState,
                                    pagerState = pagerState,
                                    targetIndex = targetIndex,
                                    zoomState = zoomState,
                                    widthFraction = readerSettings.widthPercent / 100f,
                                    showPageGap = readerSettings.showPageGap,
                                    tapTurnEnabled = readerSettings.tapTurnEnabled,
                                    onUserTap = { autoReadActive = false },
                                    onUpdateSliderValue = { updateIndexFromReader(it) }
                                )
                            } else {
                                ComicPageRead(
                                    lazyListState = lazyListState,
                                    pagerState = pagerState,
                                    targetIndex = targetIndex,
                                    zoomState = zoomState,
                                    reverseLayout = readMode == READ_MODE_RTL,
                                    tapTurnEnabled = readerSettings.tapTurnEnabled,
                                    onUserTap = { autoReadActive = false },
                                    tapOnly = readMode == "tap",
                                    onUpdateSliderValue = { updateIndexFromReader(it) }
                                )
                            }
                        }
                    }
                    if (nightDimAlpha > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = nightDimAlpha)),
                        )
                    }
                }
            }
        },
        overlayContent = {
            if (!loading && size > 0) {
                val miniStatusPageIndex = if (loadedComicId == comicId && readerPage in 0 until size) {
                    readerPage
                } else {
                    currentIndexState
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    ReaderMiniStatusOverlay(
                        visible = readerSettings.showStatusHud && !isShowToolbar && !hasModalOpen,
                        chapterLabel = currentChapterLabel,
                        currentPageIndex = miniStatusPageIndex,
                        totalPages = size,
                        isLightBackground = readerSettings.background == READER_BG_WHITE,
                    )
                    // 顶部纯黑无界羽化控台：干脆弹簧滑入 + 利落收起，与底栏及四角 HUD 统一节奏
                    AnimatedVisibility(
                        modifier = Modifier.align(Alignment.TopCenter),
                        visible = isShowToolbar,
                        enter = slideInVertically(
                            initialOffsetY = { fullHeight -> -fullHeight },
                            animationSpec = androidx.compose.animation.core.spring(
                                dampingRatio = 0.88f,
                                stiffness = 540f,
                            ),
                        ),
                        exit = slideOutVertically(
                            targetOffsetY = { fullHeight -> -fullHeight },
                            animationSpec = tween(
                                durationMillis = 175,
                                easing = androidx.compose.animation.core.FastOutSlowInEasing,
                            ),
                        )
                    ) {
                        val glassAlpha by transition.animateFloat(
                            transitionSpec = { tween(durationMillis = 170) },
                            label = "readerTopBarGlassAlpha",
                        ) { state ->
                            if (state == EnterExitState.Visible) 1f else 0f
                        }
                        ReaderTopBar(
                            title = comic?.name.orEmpty(),
                            subtitle = if (hasMultipleChapters) currentChapterLabel else null,
                            isCollected = comic?.isCollect == true,
                            showOnlineActions = !localOnly && comic != null,
                            favoriteEnabled = authState == SessionReadiness.Unauthenticated ||
                                (authState == SessionReadiness.Authenticated && favoriteMembership?.albumId == comic?.id &&
                                    favoriteMembership?.collected != null),
                            surfaceAlpha = glassAlpha,
                            modifier = Modifier.graphicsLayer {
                                translationY = -(1f - glassAlpha) * 8.dp.toPx()
                            },
                            onBack = {
                                controller?.show(WindowInsetsCompat.Type.systemBars())
                                exitReader()
                            },
                            onToggleCollect = {
                                if (authState == SessionReadiness.Unauthenticated) {
                                    mainNavController.navigate("login")
                                } else {
                                    comic?.let { currentComic ->
                                        if (currentComic.isCollect) {
                                            comicReadViewModel.unCollect(currentComic.id)
                                        } else {
                                            comicReadViewModel.collect(currentComic.id)
                                        }
                                    }
                                }
                            },
                            onLongClickCollect = {
                                if (authState == SessionReadiness.Unauthenticated) {
                                    mainNavController.navigate("login")
                                } else {
                                    comic?.let { currentComic ->
                                        comicReadViewModel.hideToolBar()
                                        comicReadViewModel.openFavoriteFolderPicker(currentComic.id)
                                    }
                                }
                            },
                            onCache = {
                                comic?.let { currentComic ->
                                    if (currentComic.comicChapterList.isEmpty()) {
                                        comicReadViewModel.downloadComic(currentComic)
                                    } else {
                                        comicReadViewModel.hideToolBar()
                                        selectedCacheChapterIds =
                                            currentComic.comicChapterList.map { it.id }.toSet()
                                        activeDialog = ReadPanelDialog.Cache
                                    }
                                }
                            },
                        )
                    }
                    // 底部纯黑无界控台：与顶栏同步干脆弹簧滑入与快速收起
                    AnimatedVisibility(
                        modifier = Modifier.align(Alignment.BottomCenter),
                        visible = isShowToolbar,
                        enter = slideInVertically(
                            initialOffsetY = { fullHeight -> fullHeight },
                            animationSpec = androidx.compose.animation.core.spring(
                                dampingRatio = 0.88f,
                                stiffness = 540f,
                            ),
                        ),
                        exit = slideOutVertically(
                            targetOffsetY = { fullHeight -> fullHeight },
                            animationSpec = tween(
                                durationMillis = 175,
                                easing = androidx.compose.animation.core.FastOutSlowInEasing,
                            ),
                        )
                    ) {
                        val glassAlpha by transition.animateFloat(
                            transitionSpec = { tween(durationMillis = 170) },
                            label = "readerBottomControlsGlassAlpha",
                        ) { state ->
                            if (state == EnterExitState.Visible) 1f else 0f
                        }
                        ToolsBar(
                            modifier = Modifier.graphicsLayer {
                                translationY = (1f - glassAlpha) * 8.dp.toPx()
                            },
                            currentIndex = currentIndexState,
                            pageCount = size,
                            hasMultipleChapters = hasMultipleChapters,
                            previousChapterEnabled = previousChapter != null,
                            nextChapterEnabled = nextChapter != null,
                            autoReadActive = autoReadActive,
                            showAutoReadBar = showAutoReadBar,
                            autoScrollSpeed = readerSettings.autoScrollSpeed,
                            showResetZoom = zoomState.isZoomed,
                            surfaceAlpha = glassAlpha,
                            onPreviousChapter = { navigateToChapter(previousChapter) },
                            onNextChapter = { navigateToChapter(nextChapter, fromBeginning = true) },
                            onPageSelected = { jumpToIndex(it) },
                            onResetZoom = { zoomState.animateReset(readerScope) },
                            onOpenChapters = {
                                if (readableChapters.isNotEmpty()) {
                                    comicReadViewModel.hideToolBar()
                                    activeDialog = ReadPanelDialog.Chapter
                                }
                            },
                            onToggleAutoReadBar = {
                                if (autoReadActive) {
                                    autoReadActive = false
                                } else {
                                    showAutoReadBar = !showAutoReadBar
                                }
                            },
                            onToggleAutoReadRunning = {
                                if (autoReadActive) {
                                    autoReadActive = false
                                } else {
                                    showAutoReadBar = false
                                    comicReadViewModel.hideToolBar()
                                    autoReadActive = true
                                }
                            },
                            onAutoScrollSpeedChange = { comicReadViewModel.setAutoScrollSpeed(it) },
                            onCloseAutoReadBar = {
                                autoReadActive = false
                                showAutoReadBar = false
                            },
                            onOpenSettings = {
                                comicReadViewModel.hideToolBar()
                                activeDialog = ReadPanelDialog.Settings
                            },
                        )
                    }
                }
            }
            // 阅读器统一使用渐变磨砂，避免对漫画大图重复捕获并执行 RenderEffect。
            // 面板仍须留在 overlayContent 内，共享宿主的材质、定位和主题更新。
            when (activeDialog) {
                ReadPanelDialog.Cache -> {
                    val currentComic = comic
                    if (currentComic != null) {
                        ChapterCachePickerDialog(
                            chapters = currentComic.comicChapterList,
                            selectedChapterIds = selectedCacheChapterIds,
                            onSelectedChange = { selectedCacheChapterIds = it },
                            onDismiss = {
                                activeDialog = null
                                comicReadViewModel.showToolBar()
                            },
                            onConfirm = {
                                val selectedChapters = currentComic.comicChapterList
                                    .filter { it.id in selectedCacheChapterIds }
                                comicReadViewModel.downloadChapters(currentComic, selectedChapters)
                                activeDialog = null
                                selectedCacheChapterIds = emptySet()
                                comicReadViewModel.showToolBar()
                            }
                        )
                    }
                }

                ReadPanelDialog.Chapter -> {
                    if (readableChapters.isNotEmpty()) {
                        ChapterPickerDialog(
                            title = "跳转章节",
                            chapters = readableChapters,
                            currentChapterId = comicId,
                            readChapterIds = readChapterIds,
                            onDismiss = {
                                activeDialog = null
                                comicReadViewModel.showToolBar()
                            },
                            onSelect = { chapter ->
                                activeDialog = null
                                navigateToChapter(chapter)
                            }
                        )
                    }
                }

                ReadPanelDialog.Settings -> {
                    ReaderSettingsSheet(
                        settings = readerSettings,
                        prefetchCount = prefetchCount,
                        onReadModeSelected = { comicReadViewModel.setReadMode(it) },
                        onOrientationSelected = { comicReadViewModel.setReaderOrientation(it) },
                        onBrightnessChanged = { enabled, value ->
                            comicReadViewModel.setReaderBrightness(enabled, value)
                        },
                        onBackgroundSelected = { comicReadViewModel.setReaderBackground(it) },
                        onTapTurnChanged = { comicReadViewModel.setTapTurnEnabled(it) },
                        onVolumeKeyTurnChanged = { comicReadViewModel.setVolumeKeyTurnEnabled(it) },
                        onShowStatusHudChanged = { comicReadViewModel.setShowStatusHud(it) },
                        onShowPageGapChanged = { comicReadViewModel.setShowPageGap(it) },
                        onKeepScreenOnChanged = { comicReadViewModel.setKeepScreenOn(it) },
                        onWidthPercentChanged = { comicReadViewModel.setReaderWidthPercent(it) },
                        onPrefetchCountChanged = { comicReadViewModel.setPrefetchCount(it) },
                        onDismiss = {
                            activeDialog = null
                            comicReadViewModel.showToolBar()
                        },
                    )
                }

                null -> Unit
            }
            if (picker != null && comic != null) {
                FavoriteFolderDialog(
                    folders = picker.folders,
                    moving = comic.isCollect,
                    isLoading = picker.isLoading,
                    isSubmitting = picker.isSubmitting,
                    errorMessage = picker.errorMessage,
                    onChoose = { folderId -> comicReadViewModel.collectToFolder(comic.id, folderId) },
                    onRetry = { comicReadViewModel.openFavoriteFolderPicker(comic.id) },
                    onDismiss = { comicReadViewModel.dismissFavoriteFolderPicker(comic.id) },
                    reader = true,
                )
            }
        },
    )
}

private enum class ReadPanelDialog {
    Cache,
    Chapter,
    Settings,
}

/** 阅读器当前真实页码：滚动模式看第一张可见页，其余模式看 Pager 的当前页。 */
private fun readerVisiblePage(
    readMode: String,
    lazyListState: LazyListState,
    pagerState: PagerState,
): Int = if (readMode == "scroll") lazyListState.firstVisibleItemIndex else pagerState.currentPage

/** 阅读器是否正在滚动（含程序化翻页动画）。 */
private fun readerIsScrolling(
    readMode: String,
    lazyListState: LazyListState,
    pagerState: PagerState,
): Boolean = if (readMode == "scroll") {
    lazyListState.isScrollInProgress
} else {
    pagerState.isScrollInProgress
}

@Composable
private fun ChapterCachePickerDialog(
    chapters: List<ComicChapter>,
    selectedChapterIds: Set<Int>,
    onSelectedChange: (Set<Int>) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val allChapterIds = remember(chapters) { chapters.map { it.id }.toSet() }
    val allSelected = chapters.isNotEmpty() && selectedChapterIds.containsAll(allChapterIds)

    GlassModal(
        visible = true,
        onDismissRequest = onDismiss,
        surfaceId = "chapter-cache-picker-glass",
        modifier = Modifier.widthIn(max = 420.dp),
        style = GlassSurfaceStyle.reader(cornerRadius = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = "选择下载章节", style = MaterialTheme.typography.titleLarge)
            if (chapters.isEmpty()) {
                Text(text = "暂无可选章节")
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onSelectedChange(if (allSelected) emptySet() else allChapterIds)
                        }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = allSelected,
                        onCheckedChange = { checked ->
                            onSelectedChange(if (checked) allChapterIds else emptySet())
                        }
                    )
                    Text(text = if (allSelected) "取消全选" else "全选")
                }
                LazyColumn(modifier = Modifier.weight(1f, fill = false).heightIn(max = 360.dp)) {
                    itemsIndexed(chapters) { index, chapter ->
                        val selected = chapter.id in selectedChapterIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectedChange(
                                        if (selected) {
                                            selectedChapterIds - chapter.id
                                        } else {
                                            selectedChapterIds + chapter.id
                                        }
                                    )
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = selected,
                                onCheckedChange = { checked ->
                                    onSelectedChange(
                                        if (checked) {
                                            selectedChapterIds + chapter.id
                                        } else {
                                            selectedChapterIds - chapter.id
                                        }
                                    )
                                }
                            )
                            Text(
                                text = chapter.name.ifBlank { "第 ${index + 1} 章" },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(onClick = onDismiss) {
                    Text(text = "取消")
                }
                Button(
                    onClick = onConfirm,
                    enabled = selectedChapterIds.isNotEmpty()
                ) {
                    Text(text = "开始下载")
                }
            }
        }
    }
}

@Composable
private fun ChapterPickerDialog(
    title: String,
    chapters: List<ComicChapter>,
    currentChapterId: Int?,
    readChapterIds: Set<Int>,
    onDismiss: () -> Unit,
    onSelect: (ComicChapter) -> Unit,
) {
    val listState = rememberLazyListState()
    val currentIndex = remember(chapters, currentChapterId) {
        chapters.indexOfFirst { it.id == currentChapterId }
    }
    LaunchedEffect(currentIndex, chapters.size) {
        if (currentIndex >= 0) {
            listState.scrollToItem(currentIndex)
        }
    }
    GlassModal(
        visible = true,
        onDismissRequest = onDismiss,
        surfaceId = "chapter-picker-glass",
        modifier = Modifier.widthIn(max = 420.dp),
        style = GlassSurfaceStyle.reader(cornerRadius = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleLarge)
            if (chapters.isEmpty()) {
                Text(text = "暂无可选章节")
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f, fill = false).heightIn(max = 360.dp)
                ) {
                    itemsIndexed(chapters) { index, chapter ->
                        val selected = chapter.id == currentChapterId
                        val read = chapter.id in readChapterIds
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(chapter) }
                                .padding(vertical = 4.dp),
                            shape = RoundedCornerShape(18.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else if (read) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            },
                            contentColor = if (selected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else if (read) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            tonalElevation = if (selected) 3.dp else 0.dp
                        ) {
                            Text(
                                text = chapter.name.ifBlank { "第 ${index + 1} 章" },
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(onClick = onDismiss) {
                    Text(text = "取消")
                }
            }
        }
    }
}

private val activeReaderWindowOwner = java.util.concurrent.atomic.AtomicReference<Any?>(null)

private tailrec fun android.content.Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}
