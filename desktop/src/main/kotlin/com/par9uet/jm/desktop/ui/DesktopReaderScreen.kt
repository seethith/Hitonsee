package com.par9uet.jm.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.NavigateBefore
import androidx.compose.material.icons.automirrored.rounded.NavigateNext
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.data.models.ComicChapter
import com.par9uet.jm.desktop.core.DesktopChapterPage
import com.par9uet.jm.desktop.core.DesktopDownloadManager
import com.par9uet.jm.desktop.core.DesktopHistoryItem
import com.par9uet.jm.desktop.core.DesktopImagePipeline
import com.par9uet.jm.desktop.core.DesktopJmClient
import com.par9uet.jm.desktop.core.DesktopReadMode
import com.par9uet.jm.desktop.core.DesktopStorage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun DesktopReaderScreen(
    comic: Comic,
    initialChapterId: Int,
    initialPageIndex: Int,
    localOnly: Boolean,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    client: DesktopJmClient,
    imagePipeline: DesktopImagePipeline,
    storage: DesktopStorage,
    downloadManager: DesktopDownloadManager,
    onBack: () -> Unit,
    onShowToast: (String) -> Unit,
    onRegisterKeyHandler: (((KeyEvent) -> Boolean)?) -> Unit = {},
    onRegisterMagnifyHandler: (((Double) -> Unit)?) -> Unit = {},
) {
    val settings by storage.settings.collectAsState()
    val downloads by storage.downloads.collectAsState()
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }

    val chapters = remember(comic, downloads, localOnly) {
        if (localOnly) {
            downloads.firstOrNull { it.comicId == comic.id }?.chapters
                ?.map { ComicChapter(id = it.chapterId, name = it.chapterName) }
                ?: listOf(ComicChapter(id = initialChapterId, name = "本地章节"))
        } else {
            comic.comicChapterList.takeIf { it.isNotEmpty() }
                ?: listOf(ComicChapter(id = comic.id, name = "全一话"))
        }
    }

    var currentChapterId by remember(comic.id, initialChapterId) { mutableIntStateOf(initialChapterId) }
    val currentChapterIndex = remember(chapters, currentChapterId) {
        chapters.indexOfFirst { it.id == currentChapterId }.coerceAtLeast(0)
    }
    val currentChapterName = chapters.getOrNull(currentChapterIndex)?.name ?: "第 1 话"

    var pages by remember { mutableStateOf<List<DesktopChapterPage>>(emptyList()) }
    var localFiles by remember { mutableStateOf<List<File?>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var currentPageIndex by remember(currentChapterId) {
        mutableIntStateOf(if (currentChapterId == initialChapterId) initialPageIndex.coerceAtLeast(0) else 0)
    }
    var showOverlay by remember { mutableStateOf(false) }
    var showChaptersSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showShortcutsModal by remember { mutableStateOf(false) }
    var autoScrollActive by remember { mutableStateOf(false) }
    var isFavorite by remember(comic.id) { mutableStateOf(comic.isCollect) }
    var draggingSlider by remember { mutableStateOf(false) }
    var sliderDraftPage by remember { mutableFloatStateOf(0f) }

    // Smooth Zoom + Pan state (high stiffness tracks live macOS trackpad pinch cleanly while keeping double-tap smooth)
    var targetZoom by remember { mutableFloatStateOf(1f) }
    val zoom by animateFloatAsState(
        targetValue = targetZoom,
        animationSpec = spring(dampingRatio = 0.9f, stiffness = 900f),
    )
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    val listState = rememberLazyListState()

    // Live system clock for top-right HUD
    var clockText by remember { mutableStateOf(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))) }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
        while (true) {
            clockText = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
            delay(15_000L)
        }
    }

    val scrollItemOffset = if (currentChapterIndex > 0) 1 else 0

    // Load chapter pages (local offline or network)
    LaunchedEffect(currentChapterId, localOnly) {
        loading = true
        errorMsg = null
        targetZoom = 1f
        panOffset = Offset.Zero

        val localDir = downloadManager.localChapterDir(comic.id, currentChapterId)
        val localMeta = downloads.firstOrNull { it.comicId == comic.id }
            ?.chapters?.firstOrNull { it.chapterId == currentChapterId }

        if (localMeta != null && localMeta.pageFiles.isNotEmpty() && localDir.exists()) {
            val files = localMeta.pageFiles.map { File(localDir, it) }
            localFiles = files
            pages = files.mapIndexed { idx, file ->
                DesktopChapterPage(
                    photoId = currentChapterId.toLong(),
                    scrambleId = 0L,
                    filename = file.name,
                    urlPath = "",
                    rawUrl = "",
                )
            }
            loading = false
            val targetIdx = currentPageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
            currentPageIndex = targetIdx
            if (settings.readMode == DesktopReadMode.SCROLL) {
                scope.launch { listState.scrollToItem(targetIdx + scrollItemOffset) }
            }
        } else if (localOnly) {
            errorMsg = "本地章节文件不存在"
            loading = false
        } else {
            var scrollTarget = 0
            client.fetchChapter(currentChapterId)
                .onSuccess { data ->
                    localFiles = List(data.pages.size) { null }
                    pages = data.pages
                    val targetIdx = currentPageIndex.coerceIn(0, (data.pages.size - 1).coerceAtLeast(0))
                    currentPageIndex = targetIdx
                    scrollTarget = targetIdx
                }
                .onFailure {
                    errorMsg = it.message ?: "章节加载失败"
                }
            loading = false
            if (settings.readMode == DesktopReadMode.SCROLL) {
                scope.launch { listState.scrollToItem(scrollTarget + scrollItemOffset) }
            }
        }
    }

    // Track scroll page index in SCROLL mode (accounting for optional prev-chapter-bar at index 0)
    val visibleScrollIndex by remember {
        derivedStateOf { listState.firstVisibleItemIndex }
    }
    LaunchedEffect(settings.readMode) {
        if (settings.readMode == DesktopReadMode.SCROLL && pages.isNotEmpty()) {
            listState.scrollToItem(currentPageIndex.coerceIn(0, pages.lastIndex) + scrollItemOffset)
        }
    }
    LaunchedEffect(visibleScrollIndex, settings.readMode, pages.size, scrollItemOffset) {
        if (settings.readMode == DesktopReadMode.SCROLL && pages.isNotEmpty()) {
            val mapped = (visibleScrollIndex - scrollItemOffset).coerceIn(0, pages.lastIndex)
            currentPageIndex = mapped
        }
    }

    // Silent bidirectional prefetch (prev page + ahead pages so single-page flipping hits RAM synchronously!)
    LaunchedEffect(currentPageIndex, pages) {
        if (pages.isNotEmpty() && !localOnly) {
            val targets = buildList {
                if (currentPageIndex > 0) add(pages[currentPageIndex - 1])
                val start = (currentPageIndex + 1).coerceAtMost(pages.size)
                val end = (currentPageIndex + 1 + settings.readerPreloadCount.coerceIn(1, 10)).coerceAtMost(pages.size)
                if (start < end) addAll(pages.subList(start, end))
            }.filter { it.urlPath.isNotBlank() }
            if (targets.isNotEmpty()) {
                imagePipeline.prefetchPages(targets)
            }
        }
    }

    // Record local history
    fun persistProgress() {
        if (pages.isEmpty()) return
        storage.recordHistory(
            DesktopHistoryItem(
                comicId = comic.id,
                title = comic.name,
                author = comic.authorList.joinToString(", "),
                chapterId = currentChapterId,
                chapterName = currentChapterName,
                pageIndex = currentPageIndex,
                totalPages = pages.size,
            )
        )
    }

    LaunchedEffect(currentPageIndex, currentChapterId, pages.size) {
        if (pages.isNotEmpty()) persistProgress()
    }
    DisposableEffect(Unit) {
        onDispose {
            persistProgress()
            imagePipeline.cancelAllPrefetches()
        }
    }

    // Auto-scroll coroutine
    LaunchedEffect(autoScrollActive, settings.readMode) {
        if (!autoScrollActive) return@LaunchedEffect
        while (autoScrollActive) {
            if (settings.readMode == DesktopReadMode.SCROLL) {
                listState.scrollBy(6f)
                delay(16L)
            } else {
                delay(3200L)
                if (currentPageIndex < pages.lastIndex) {
                    currentPageIndex++
                } else {
                    autoScrollActive = false
                }
            }
        }
    }

    fun switchChapter(delta: Int) {
        val nextIdx = currentChapterIndex + delta
        if (nextIdx !in chapters.indices) {
            onShowToast(if (delta < 0) "已经是第一章" else "已经是最后一章")
            return
        }
        val nextCh = chapters[nextIdx]
        currentPageIndex = 0
        currentChapterId = nextCh.id
        if (listState.layoutInfo.totalItemsCount > 0) {
            scope.launch { listState.scrollToItem(0) }
        }
        onShowToast("已切换至：${nextCh.name}")
    }

    fun jumpToPage(index: Int) {
        val clamped = index.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        currentPageIndex = clamped
        if (settings.readMode == DesktopReadMode.SCROLL) {
            scope.launch { listState.scrollToItem(clamped + scrollItemOffset) }
        }
    }

    fun nextPage() {
        if (currentPageIndex < pages.lastIndex) jumpToPage(currentPageIndex + 1)
        else if (currentChapterIndex < chapters.lastIndex) switchChapter(1)
        else onShowToast("已是最后一页")
    }

    fun prevPage() {
        if (currentPageIndex > 0) jumpToPage(currentPageIndex - 1)
        else if (currentChapterIndex > 0) switchChapter(-1)
        else onShowToast("已是第一页")
    }

    // Trackpad & mouse wheel smoothing state for single-page (LTR/RTL) flipping
    val scrollStateHolder = remember {
        object {
            var accumulator = 0f
            var lastEventMs = 0L
            var lastFlipMs = 0L
        }
    }

    fun handleReaderKeyEvent(ev: KeyEvent): Boolean {
        if (ev.type != KeyEventType.KeyDown) return false
        val ch = ev.utf16CodePoint.takeIf { it > 0 }?.toChar()
        val isCmdOrCtrl = ev.isCtrlPressed || ev.isMetaPressed
        return when {
            ev.key == Key.Escape -> {
                when {
                    showShortcutsModal -> showShortcutsModal = false
                    showSettingsSheet -> showSettingsSheet = false
                    showChaptersSheet -> showChaptersSheet = false
                    showOverlay -> showOverlay = false
                    isFullscreen -> onToggleFullscreen()
                    else -> onBack()
                }
                true
            }
            ch == '?' || ch == '？' -> {
                showShortcutsModal = !showShortcutsModal
                true
            }
            ev.key == Key.F || ch == 'f' || ch == 'F' -> {
                onToggleFullscreen()
                true
            }
            ev.key == Key.H || ch == 'h' || ch == 'H' -> {
                storage.updateSettings { it.copy(showReaderHud = !it.showReaderHud) }
                true
            }
            ev.key == Key.LeftBracket || ch == '[' || ch == '【' -> {
                switchChapter(-1)
                true
            }
            ev.key == Key.RightBracket || ch == ']' || ch == '】' -> {
                switchChapter(1)
                true
            }
            ev.key == Key.DirectionDown || ev.key == Key.S -> {
                if (settings.readMode == DesktopReadMode.SCROLL) {
                    scope.launch { listState.scrollBy(280f) }
                } else nextPage()
                true
            }
            ev.key == Key.DirectionUp || ev.key == Key.W -> {
                if (settings.readMode == DesktopReadMode.SCROLL) {
                    scope.launch { listState.scrollBy(-280f) }
                } else prevPage()
                true
            }
            ev.key == Key.Spacebar || ev.key == Key.PageDown -> {
                if (settings.readMode == DesktopReadMode.SCROLL) {
                    scope.launch { listState.scrollBy(640f) }
                } else nextPage()
                true
            }
            ev.key == Key.PageUp -> {
                if (settings.readMode == DesktopReadMode.SCROLL) {
                    scope.launch { listState.scrollBy(-640f) }
                } else prevPage()
                true
            }
            ev.key == Key.DirectionRight || ev.key == Key.D -> {
                if (settings.readMode == DesktopReadMode.RTL) prevPage() else nextPage()
                true
            }
            ev.key == Key.DirectionLeft || ev.key == Key.A -> {
                if (settings.readMode == DesktopReadMode.RTL) nextPage() else prevPage()
                true
            }
            isCmdOrCtrl && (ev.key == Key.Equals || ch == '+' || ch == '=') -> {
                targetZoom = (targetZoom + 0.25f).coerceIn(1f, 3f)
                true
            }
            isCmdOrCtrl && (ev.key == Key.Minus || ch == '-') -> {
                targetZoom = (targetZoom - 0.25f).coerceIn(1f, 3f)
                if (targetZoom <= 1.02f) panOffset = Offset.Zero
                true
            }
            isCmdOrCtrl && (ev.key == Key.Zero || ch == '0') -> {
                targetZoom = 1f
                panOffset = Offset.Zero
                true
            }
            else -> false
        }
    }

    // Register key handler at Window level so shortcuts ALWAYS work even after clicking buttons/sliders!
    DisposableEffect(
        settings.readMode,
        settings.showReaderHud,
        currentPageIndex,
        currentChapterIndex,
        pages.size,
        chapters.size,
        showOverlay,
        showChaptersSheet,
        showSettingsSheet,
        showShortcutsModal,
        isFullscreen,
        targetZoom,
    ) {
        onRegisterKeyHandler(::handleReaderKeyEvent)
        onDispose { onRegisterKeyHandler(null) }
    }

    // Register macOS native trackpad two-finger pinch-to-zoom handler
    DisposableEffect(Unit) {
        onRegisterMagnifyHandler { delta ->
            val next = (targetZoom * (1f + delta.toFloat() * 1.45f)).coerceIn(1f, 3.5f)
            targetZoom = next
            if (next <= 1.02f) panOffset = Offset.Zero
        }
        onDispose { onRegisterMagnifyHandler(null) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onPointerEvent(PointerEventType.Scroll) { ev ->
                val scrollDelta = ev.changes.firstOrNull()?.scrollDelta ?: Offset.Zero
                val deltaX = scrollDelta.x
                val deltaY = scrollDelta.y
                if (ev.keyboardModifiers.isCtrlPressed || ev.keyboardModifiers.isMetaPressed) {
                    val step = (deltaY.coerceIn(-2.5f, 2.5f)) * 0.08f
                    targetZoom = (targetZoom - step).coerceIn(1f, 3f)
                    if (targetZoom <= 1.02f) panOffset = Offset.Zero
                } else if (settings.readMode != DesktopReadMode.SCROLL) {
                    val useHorizontal = abs(deltaX) > abs(deltaY) * 1.15f
                    val raw = if (useHorizontal) deltaX else deltaY
                    if (abs(raw) < 0.01f) return@onPointerEvent
                    val now = System.currentTimeMillis()
                    // Cooldown completely absorbs macOS trackpad momentum inertia so 1 swipe = strictly 1 page!
                    if (now - scrollStateHolder.lastFlipMs < 380L) {
                        scrollStateHolder.accumulator = 0f
                        scrollStateHolder.lastEventMs = now
                        return@onPointerEvent
                    }
                    val idleGap = now - scrollStateHolder.lastEventMs
                    if (idleGap > 220L) {
                        scrollStateHolder.accumulator = 0f
                    }
                    scrollStateHolder.lastEventMs = now
                    val isDiscreteWheelClick = idleGap > 160L && abs(raw) >= 0.95f && abs(scrollStateHolder.accumulator) < 0.01f
                    scrollStateHolder.accumulator += raw
                    if (isDiscreteWheelClick || abs(scrollStateHolder.accumulator) >= 2.0f) {
                        val positive = scrollStateHolder.accumulator > 0f
                        val goNext = if (useHorizontal && settings.readMode == DesktopReadMode.RTL) !positive else positive
                        if (goNext) nextPage() else prevPage()
                        scrollStateHolder.accumulator = 0f
                        scrollStateHolder.lastFlipMs = now
                    }
                }
            },
    ) {
        when {
            loading -> DesktopLoadingCenter("正在加载章节图片...")
            errorMsg != null -> DesktopEmptyOrError(
                message = errorMsg ?: "章节加载失败",
                actionLabel = "返回",
                onAction = onBack,
            )
            pages.isEmpty() -> DesktopEmptyOrError("本章节暂无图片", "返回", onBack)
            else -> {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { showOverlay = !showOverlay },
                                onDoubleTap = {
                                    if (targetZoom > 1.05f) {
                                        targetZoom = 1f
                                        panOffset = Offset.Zero
                                    } else {
                                        targetZoom = 2.0f
                                    }
                                },
                            )
                        }
                        .pointerInput(targetZoom) {
                            if (targetZoom > 1.05f) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    panOffset += dragAmount
                                }
                            }
                        }
                        .graphicsLayer {
                            scaleX = zoom
                            scaleY = zoom
                            translationX = panOffset.x
                            translationY = panOffset.y
                        },
                ) {
                    val widthFraction = (settings.readerWidthPercent.coerceIn(40, 100) / 100f)

                    if (settings.readMode == DesktopReadMode.SCROLL) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            LazyColumn(
                                state = listState,
                                horizontalAlignment = Alignment.CenterHorizontally,
                                contentPadding = PaddingValues(vertical = 12.dp),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                if (currentChapterIndex > 0) {
                                    item(key = "prev-chapter-bar") {
                                        ChapterEdgeSwitchTile(
                                            label = "上一章：${chapters[currentChapterIndex - 1].name}",
                                            isNext = false,
                                            onClick = { switchChapter(-1) },
                                        )
                                    }
                                }
                                itemsIndexed(pages, key = { idx, p -> "${p.photoId}_${p.filename}_$idx" }) { idx, page ->
                                    ReaderPageImageItem(
                                        page = page,
                                        localFile = localFiles.getOrNull(idx),
                                        imagePipeline = imagePipeline,
                                        modifier = Modifier.fillMaxWidth(widthFraction),
                                    )
                                }
                                if (currentChapterIndex < chapters.lastIndex) {
                                    item(key = "next-chapter-bar") {
                                        ChapterEdgeSwitchTile(
                                            label = "下一章：${chapters[currentChapterIndex + 1].name}",
                                            isNext = true,
                                            onClick = { switchChapter(1) },
                                        )
                                    }
                                }
                            }
                            DesktopFastScrollbar(listState)
                        }
                    } else {
                        // Single Page Mode (LTR or RTL) — respects widthFraction, zero-flash RAM sync, optional slide animation
                        val idx = currentPageIndex.coerceIn(0, pages.lastIndex)
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            val renderPage: @Composable (Int) -> Unit = { pageIdx ->
                                val safeIdx = pageIdx.coerceIn(0, pages.lastIndex)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(widthFraction)
                                        .fillMaxHeight()
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    ReaderPageImageItem(
                                        page = pages[safeIdx],
                                        localFile = localFiles.getOrNull(safeIdx),
                                        imagePipeline = imagePipeline,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }

                            if (settings.readerPageAnimation) {
                                val isRtl = settings.readMode == DesktopReadMode.RTL
                                AnimatedContent(
                                    targetState = idx,
                                    transitionSpec = {
                                        val forward = targetState > initialState
                                        val dir = if (isRtl) (if (forward) -1 else 1) else (if (forward) 1 else -1)
                                        (slideInHorizontally(tween(185)) { w -> (w * 0.16f).toInt() * dir } +
                                            fadeIn(tween(160))) togetherWith
                                            (slideOutHorizontally(tween(185)) { w -> -(w * 0.16f).toInt() * dir } +
                                                fadeOut(tween(140)))
                                    },
                                    label = "reader-page-turn",
                                ) { targetIdx ->
                                    renderPage(targetIdx)
                                }
                            } else {
                                renderPage(idx)
                            }

                            // Subtle side click zones for quick mouse turning
                            Row(modifier = Modifier.fillMaxSize()) {
                                Box(
                                    modifier = Modifier
                                        .weight(0.22f)
                                        .fillMaxSize()
                                        .clickable(
                                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                            indication = null,
                                            onClick = { if (settings.readMode == DesktopReadMode.RTL) nextPage() else prevPage() },
                                        ),
                                )
                                Spacer(Modifier.weight(0.56f))
                                Box(
                                    modifier = Modifier
                                        .weight(0.22f)
                                        .fillMaxSize()
                                        .clickable(
                                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                            indication = null,
                                            onClick = { if (settings.readMode == DesktopReadMode.RTL) prevPage() else nextPage() },
                                        ),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Brightness Dimming Overlay
        if (settings.readerDimPercent > 0) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = (settings.readerDimPercent.coerceIn(0, 75) / 100f))),
            )
        }

        // Quad-Corner Minimal HUD (Matches Android Hitonsee: bottom-left title/chapter + page, top-right clock)
        if (settings.showReaderHud && !showOverlay && pages.isNotEmpty()) {
            // Top-right System Time
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 10.dp, end = 14.dp),
                shape = RoundedCornerShape(6.dp),
                color = Color.Black.copy(alpha = 0.52f),
            ) {
                Text(
                    text = clockText,
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 11.5.sp,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }

            // Bottom-left Chapter & Page Pill (never exceeds half width, page count never truncated)
            BoxWithConstraints(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 14.dp, bottom = 10.dp),
            ) {
                Surface(
                    modifier = Modifier.widthIn(max = maxWidth * 0.48f),
                    shape = RoundedCornerShape(6.dp),
                    color = Color.Black.copy(alpha = 0.56f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "${comic.name} · $currentChapterName",
                            color = Color.White.copy(alpha = 0.84f),
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text(
                            text = "${currentPageIndex + 1}/${pages.size}",
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // Top Overlay Bar (Click to reveal)
        AnimatedVisibility(
            visible = showOverlay,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Surface(
                color = Color(0xEB0B0C10),
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回 (Esc)", tint = Color.White)
                    }
                    Column(modifier = Modifier.weight(1f).padding(horizontal = 6.dp)) {
                        Text(
                            comic.name,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "$currentChapterName · ${currentPageIndex + 1}/${pages.size} · 缩放 ${(zoom * 100).toInt()}%",
                            color = Color.White.copy(alpha = 0.68f),
                            fontSize = 11.5.sp,
                            maxLines = 1,
                        )
                    }
                    IconButton(onClick = { showShortcutsModal = true }) {
                        Icon(
                            imageVector = Icons.Rounded.Keyboard,
                            contentDescription = "快捷键与手势 (?)",
                            tint = Color.White.copy(alpha = 0.88f),
                        )
                    }
                    IconButton(onClick = {
                        if (client.user.value == null) {
                            onShowToast("请先登录账号后再收藏")
                        } else {
                            scope.launch {
                                client.toggleFavorite(comic.id)
                                    .onSuccess {
                                        isFavorite = !isFavorite
                                        onShowToast(if (isFavorite) "已加入收藏" else "已取消收藏")
                                    }
                                    .onFailure { onShowToast("收藏操作失败：${it.message}") }
                            }
                        }
                    }) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                            contentDescription = "收藏漫画",
                            tint = if (isFavorite) MaterialTheme.colorScheme.primary else Color.White,
                        )
                    }
                    IconButton(onClick = onToggleFullscreen) {
                        Icon(
                            imageVector = if (isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                            contentDescription = "全屏切换 (F)",
                            tint = Color.White,
                        )
                    }
                }
            }
        }

        // Bottom Compact Overlay Bar (Matches Android Hitonsee: floating page bubble on drag + 3 icon-only actions)
        AnimatedVisibility(
            visible = showOverlay && pages.isNotEmpty(),
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp, start = 24.dp, end = 24.dp),
            ) {
                if (draggingSlider) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xEE14161D),
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.padding(bottom = 8.dp),
                    ) {
                        Text(
                            text = "${sliderDraftPage.toInt() + 1} / ${pages.size}",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xEB0B0C10),
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    modifier = Modifier.widthIn(max = 620.dp).fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { switchChapter(-1) },
                                enabled = currentChapterIndex > 0,
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.NavigateBefore, contentDescription = "上一章", tint = Color.White)
                            }
                            Slider(
                                value = if (draggingSlider) sliderDraftPage else currentPageIndex.toFloat(),
                                onValueChange = {
                                    draggingSlider = true
                                    sliderDraftPage = it
                                },
                                onValueChangeFinished = {
                                    draggingSlider = false
                                    jumpToPage(sliderDraftPage.toInt())
                                },
                                valueRange = 0f..(pages.size - 1).coerceAtLeast(1).toFloat(),
                                modifier = Modifier.weight(1f).height(28.dp),
                            )
                            IconButton(
                                onClick = { switchChapter(1) },
                                enabled = currentChapterIndex < chapters.lastIndex,
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.NavigateNext, contentDescription = "下一章", tint = Color.White)
                            }
                        }

                        // 3 Icon-Only Actions: 目录 / 自动 / 设置
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = { showChaptersSheet = true }) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.FormatListBulleted,
                                    contentDescription = "目录",
                                    tint = Color.White,
                                )
                            }
                            IconButton(onClick = {
                                autoScrollActive = !autoScrollActive
                                onShowToast(if (autoScrollActive) "已开启自动滚动" else "已暂停自动滚动")
                            }) {
                                Icon(
                                    imageVector = if (autoScrollActive) Icons.Rounded.PauseCircleOutline else Icons.Rounded.PlayCircleOutline,
                                    contentDescription = "自动翻页",
                                    tint = if (autoScrollActive) MaterialTheme.colorScheme.primary else Color.White,
                                )
                            }
                            IconButton(onClick = { showSettingsSheet = true }) {
                                Icon(Icons.Rounded.Tune, contentDescription = "阅读设置", tint = Color.White)
                            }
                        }
                    }
                }
            }
        }

        // Chapters Drawer Modal
        DesktopModalOverlay(
            visible = showChaptersSheet,
            onDismiss = { showChaptersSheet = false },
            maxWidthDp = 420,
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("章节目录 (${chapters.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(chapters) { _, ch ->
                        val active = ch.id == currentChapterId
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showChaptersSheet = false
                                    currentPageIndex = 0
                                    currentChapterId = ch.id
                                    if (listState.layoutInfo.totalItemsCount > 0) {
                                        scope.launch { listState.scrollToItem(0) }
                                    }
                                },
                        ) {
                            Text(
                                ch.name,
                                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            )
                        }
                    }
                }
            }
        }

        // Single-page Reader Settings Modal (Matches Android Hitonsee)
        DesktopModalOverlay(
            visible = showSettingsSheet,
            onDismiss = { showSettingsSheet = false },
            maxWidthDp = 460,
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("阅读设置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                // Reading Mode
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("阅读模式", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        DesktopReadMode.entries.forEach { mode ->
                            val active = settings.readMode == mode
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { storage.updateSettings { it.copy(readMode = mode) } },
                            ) {
                                Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        mode.label,
                                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            }
                        }
                    }
                }

                // Reader Width % (Applies to both Scroll & Single-Page modes)
                Column {
                    Row(Modifier.fillMaxWidth()) {
                        Text("画面宽度", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.weight(1f))
                        Text("${settings.readerWidthPercent}%", color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = settings.readerWidthPercent.toFloat(),
                        onValueChange = { v -> storage.updateSettings { it.copy(readerWidthPercent = v.toInt()) } },
                        valueRange = 40f..100f,
                    )
                }

                // Dimming
                Column {
                    Row(Modifier.fillMaxWidth()) {
                        Text("夜间压暗滤镜", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.weight(1f))
                        Text("${settings.readerDimPercent}%", color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = settings.readerDimPercent.toFloat(),
                        onValueChange = { v -> storage.updateSettings { it.copy(readerDimPercent = v.toInt()) } },
                        valueRange = 0f..75f,
                    )
                }

                // Preload pages
                Column {
                    Row(Modifier.fillMaxWidth()) {
                        Text("向后预加载页数", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.weight(1f))
                        Text("${settings.readerPreloadCount} 页", color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = settings.readerPreloadCount.toFloat(),
                        onValueChange = { v -> storage.updateSettings { it.copy(readerPreloadCount = v.toInt()) } },
                        valueRange = 1f..10f,
                        steps = 8,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("页漫翻页动画", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "关闭后直接无闪烁瞬切页面",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.readerPageAnimation,
                        onCheckedChange = { checked -> storage.updateSettings { it.copy(readerPageAnimation = checked) } },
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("显示四角迷你阅读浮标 (H)", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(
                        checked = settings.showReaderHud,
                        onCheckedChange = { checked -> storage.updateSettings { it.copy(showReaderHud = checked) } },
                    )
                }
            }
        }

        // Clean Keyboard Shortcuts & Gestures Cheat-Sheet Modal (opened via top-right keyboard icon or ?)
        DesktopModalOverlay(
            visible = showShortcutsModal,
            onDismiss = { showShortcutsModal = false },
            maxWidthDp = 420,
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("快捷键与触控手势", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                val modKey = remember {
                    if (System.getProperty("os.name").lowercase().contains("mac")) "⌘" else "Ctrl"
                }
                val shortcuts = listOf(
                    "↑ / ↓ / ← / → / 空格" to "滚动或翻页",
                    "双指滑动 / 滚轮" to "条漫滚动 / 页漫单页翻页",
                    "双指捏合 / $modKey+滚轮" to "平滑缩放画面（双击还原）",
                    "$modKey + / - / 0" to "放大 / 缩小 / 重置缩放",
                    "[  /  ]" to "上一章 / 下一章",
                    "F" to "切换全屏沉浸模式",
                    "H" to "显示 / 隐藏四角阅读浮标",
                    "?  /  Esc" to "快捷键面板 / 返回退出",
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    shortcuts.forEach { (keyLabel, desc) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Text(
                                    text = keyLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderPageImageItem(
    page: DesktopChapterPage,
    localFile: File?,
    imagePipeline: DesktopImagePipeline,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.FillWidth,
) {
    // Synchronous RAM cache peek prevents the 1-frame black/spinner flash on page turns!
    val cachedOnFrame0 = remember(page.photoId, page.filename, localFile?.path) {
        imagePipeline.getCachedChapterPage(page)
    }
    var bitmap by remember(page.photoId, page.filename, localFile?.path) { mutableStateOf(cachedOnFrame0) }
    var loading by remember(page.photoId, page.filename, localFile?.path) { mutableStateOf(cachedOnFrame0 == null) }
    var retryKey by remember(page.photoId, page.filename) { mutableIntStateOf(0) }

    LaunchedEffect(page.photoId, page.filename, retryKey, localFile?.path) {
        if (bitmap == null || retryKey > 0) {
            loading = true
            bitmap = imagePipeline.loadChapterPage(page, localFile)
            loading = false
        }
    }

    val bmp = bitmap
    if (bmp != null) {
        val ratio = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()).coerceIn(0.02f, 5f)
        Image(
            bitmap = bmp,
            contentDescription = page.filename,
            contentScale = contentScale,
            modifier = if (contentScale == ContentScale.FillWidth) {
                modifier.aspectRatio(ratio)
            } else {
                modifier
            },
        )
    } else {
        Box(
            modifier = modifier
                .height(420.dp)
                .background(Color(0xFF0A0B0E)),
            contentAlignment = Alignment.Center,
        ) {
            if (loading) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.clickable { retryKey++ }.padding(16.dp),
                ) {
                    Icon(Icons.Rounded.BrokenImage, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(30.dp))
                    Text("图片加载失败，点击重试", color = Color.Gray, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun ChapterEdgeSwitchTile(
    label: String,
    isNext: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF13151C),
        border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.14f)),
        modifier = Modifier
            .padding(vertical = 18.dp, horizontal = 24.dp)
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (!isNext) {
                Icon(Icons.AutoMirrored.Rounded.NavigateBefore, contentDescription = null, tint = Color.White)
                Spacer(Modifier.width(6.dp))
            }
            Text(label, color = Color.White, fontWeight = FontWeight.Medium, fontSize = 13.5.sp)
            if (isNext) {
                Spacer(Modifier.width(6.dp))
                Icon(Icons.AutoMirrored.Rounded.NavigateNext, contentDescription = null, tint = Color.White)
            }
        }
    }
}
