package com.par9uet.jm.ui.viewModel
import com.par9uet.jm.reader.readerPageKey
import com.par9uet.jm.reader.toReaderPage

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.data.models.ComicChapter
import com.par9uet.jm.data.models.ComicPageList
import com.par9uet.jm.data.models.ComicPicImageState
import com.par9uet.jm.download.coordinator.DownloadManager
import com.par9uet.jm.repository.ComicRepository
import com.par9uet.jm.favorites.model.FavoriteSession
import com.par9uet.jm.favorites.model.FavoriteSessionSnapshot
import com.par9uet.jm.favorites.usecase.CollectFavorite
import com.par9uet.jm.favorites.usecase.LoadFavoriteFolderChoices
import com.par9uet.jm.favorites.usecase.MoveFavorites
import com.par9uet.jm.favorites.usecase.ObserveLocalFavorite
import com.par9uet.jm.favorites.usecase.ObservedFavoriteMembership
import com.par9uet.jm.favorites.usecase.UncollectFavorites
import com.par9uet.jm.core.network.NetWorkResult
import com.par9uet.jm.core.network.FavoriteToggleMismatch
import com.par9uet.jm.core.network.NetworkTestOperation
import com.par9uet.jm.core.network.NetworkTestOutcome
import com.par9uet.jm.core.network.NetworkTestTrace
import com.par9uet.jm.reader.molecule.LoadLocalChapter
import com.par9uet.jm.reader.ReaderImagePipeline
import com.par9uet.jm.reader.ReaderPageKey
import com.par9uet.jm.reader.readerPrefetchPlan
import com.par9uet.jm.reader.runReaderPrefetchSchedule
import com.par9uet.jm.storage.ReaderPreferences
import com.par9uet.jm.storage.ReadHistoryManager
import com.par9uet.jm.core.ToastManager
import com.par9uet.jm.core.model.CommonUIState
import com.par9uet.jm.core.AppHaptics
import com.par9uet.jm.utils.log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** UI-facing decode result; screens never touch ReaderImagePipeline. */
data class LoadedPageImage(
    val bitmap: ImageBitmap,
    val aspectRatio: Float,
)

class ComicReadViewModel(
    private val comicRepository: ComicRepository,
    private val readerImagePipeline: ReaderImagePipeline,
    private val readerPreferences: ReaderPreferences,
    private val loadLocalChapter: LoadLocalChapter,
    private val toastManager: ToastManager,
    private val readHistoryManager: ReadHistoryManager,
    private val favoriteSession: FavoriteSession,
    private val observeLocalFavorite: ObserveLocalFavorite,
    private val collectFavorite: CollectFavorite,
    private val uncollectFavorites: UncollectFavorites,
    private val downloadManager: DownloadManager,
    private val userManager: com.par9uet.jm.session.UserManager,
    private val readerResumeManager: com.par9uet.jm.storage.ReaderResumeManager,
    private val localMode: com.par9uet.jm.core.model.ConnectionModeStatus,
    private val localBrowseHistory: com.par9uet.jm.storage.LocalBrowseHistoryManager,
    loadFavoriteFolderChoices: LoadFavoriteFolderChoices? = null,
    moveFavorites: MoveFavorites? = null,
) : ViewModel() {
    /** Reader screen collects prefs/auth/history through the VM instead of getKoin. */
    val readMode = readerPreferences.readMode
    val readTapMode = readerPreferences.readTapMode
    val prefetchCount = readerPreferences.prefetchCount
    val readerSettings = readerPreferences.readerDisplaySettings
    val authState = userManager.authState
    val readHistoryState = readHistoryManager.readHistoryState
    val networkGeneration = readerImagePipeline.networkGeneration

    fun setReadMode(mode: String) {
        readerPreferences.updateReaderDisplaySettings { it.copy(readMode = mode) }
    }

    fun setReaderOrientation(orientation: String) {
        readerPreferences.updateReaderDisplaySettings { it.copy(orientation = orientation) }
    }

    fun setReaderBackground(background: String) {
        readerPreferences.updateReaderDisplaySettings { it.copy(background = background) }
    }

    fun setReaderBrightness(enabled: Boolean, value: Int) {
        readerPreferences.updateReaderDisplaySettings {
            it.copy(
                customBrightnessEnabled = enabled,
                brightness = value.coerceIn(-75, 100),
            )
        }
    }

    fun setTapTurnEnabled(enabled: Boolean) {
        readerPreferences.updateReaderDisplaySettings { it.copy(tapTurnEnabled = enabled) }
    }

    fun setVolumeKeyTurnEnabled(enabled: Boolean) {
        readerPreferences.updateReaderDisplaySettings { it.copy(volumeKeyTurnEnabled = enabled) }
    }

    fun setShowStatusHud(show: Boolean) {
        readerPreferences.updateReaderDisplaySettings { it.copy(showStatusHud = show) }
    }

    fun setShowPageGap(show: Boolean) {
        readerPreferences.updateReaderDisplaySettings { it.copy(showPageGap = show) }
    }

    fun setKeepScreenOn(keep: Boolean) {
        readerPreferences.updateReaderDisplaySettings { it.copy(keepScreenOn = keep) }
    }

    fun setReaderWidthPercent(percent: Int) {
        readerPreferences.updateReaderDisplaySettings { it.copy(widthPercent = percent.coerceIn(70, 100)) }
    }

    fun setAutoScrollSpeed(speed: Int) {
        readerPreferences.updateReaderDisplaySettings { it.copy(autoScrollSpeed = speed.coerceIn(1, 10)) }
    }

    fun setPrefetchCount(count: Int) {
        readerPreferences.setPrefetchCount(count.coerceIn(0, 6))
    }

    fun historyKey(comic: Comic?, fallbackId: Int): Int =
        readHistoryManager.historyKey(comic, fallbackId)

    fun lastReadPageIndex(comicKey: Int, chapterId: Int): Int =
        readHistoryManager.lastReadPageIndex(comicKey, chapterId)

    fun saveReadProgress(comicKey: Int, chapterId: Int, pageIndex: Int, pageCount: Int) =
        readHistoryManager.saveReadProgress(comicKey, chapterId, pageIndex, pageCount)

    fun readChapterIds(comicKey: Int): Set<Int> =
        readHistoryManager.readChapterIds(comicKey)

    fun beginReading(chapterId: Int, localOnly: Boolean, title: String? = null) =
        readerResumeManager.beginReading(chapterId, localOnly, title)

    fun markReading(chapterId: Int, localOnly: Boolean, title: String? = null) =
        readerResumeManager.markReading(chapterId, localOnly, title)

    fun endReading(chapterId: Int, localOnly: Boolean) =
        readerResumeManager.endReading(chapterId, localOnly)

    /** Foreground visible-page decode for ComicPicImage; parent passes this as a lambda. */
    suspend fun loadPageImage(state: ComicPicImageState): LoadedPageImage {
        val loaded = readerImagePipeline.loadVisiblePage(state.toReaderPage())
        state.updateAspectRatio(loaded.aspectRatio)
        return LoadedPageImage(loaded.bitmap.asImageBitmap(), loaded.aspectRatio)
    }

    var isShowToolBar = mutableStateOf(false)
    var currentIndexState = mutableIntStateOf(0)
    var loadedComicId = mutableIntStateOf(-1)
    var readHistoryComicId = mutableIntStateOf(-1)
    private val _comicPicState = MutableStateFlow(
        CommonUIState<List<ComicPicImageState>>(
            isLoading = true
        )
    )
    val comicPicState = _comicPicState.asStateFlow()
    private val _comicDetailState = MutableStateFlow(CommonUIState<Comic>())
    val comicDetailState = _comicDetailState.asStateFlow()
    private val _localChapterList = MutableStateFlow<List<ComicChapter>>(emptyList())
    val localChapterList = _localChapterList.asStateFlow()

    val size: Int get() = _comicPicState.value.data?.size ?: 0

    private var prefetchScheduleJob: Job? = null
    private var prefetchScheduleKeys = emptyList<ReaderPageKey>()
    private var prefetchScheduleSourceOnly = false
    private var prefetchScheduleParallelism = 1
    private var foregroundLoadJob: Job? = null
    private var foregroundIndex: Int? = null
    private var lastScheduledIndex: Int? = null
    private var lastDirection = 1
    private var directionStreak = 0
    private var lastDirectionAtMillis = 0L
    private var pageVelocity = 0f

    private var detailLoadJob: Job? = null
    private var detailLoadGeneration = 0L

    fun getComicDetail(comicId: Int, historyId: Int = -1) {
        detailLoadJob?.cancel()
        val generation = ++detailLoadGeneration
        observeLocalFavoriteFlag(comicId)
        detailLoadJob = viewModelScope.launch {
            _comicDetailState.update {
                it.copy(
                    data = it.data?.takeIf { comic -> comic.id == comicId },
                    isLoading = true,
                    isError = false,
                    errorMsg = ""
                )
            }
            val detail = comicRepository.getComicDetail(comicId)
            if (generation != detailLoadGeneration) return@launch
            when (detail) {
                is NetWorkResult.Error -> {
                    val key = historyId.takeIf { it > 0 }
                        ?: readHistoryManager.seriesComicForChapter(comicId)?.id
                        ?: comicId
                    readHistoryComicId.intValue = readHistoryManager.markRead(key, comicId)
                    _comicDetailState.update {
                        it.copy(
                            isError = true,
                            errorMsg = detail.message
                        )
                    }
                }

                is NetWorkResult.Success -> {
                    val comic = detail.data
                    if (comic.id != comicId) observeLocalFavoriteFlag(comic.id)
                    val key = historyId.takeIf { it > 0 }
                        ?: readHistoryManager.seriesComicForChapter(comicId)?.id
                        ?: readHistoryManager.historyKey(comic, comicId)
                    readHistoryComicId.intValue = readHistoryManager.markRead(key, comicId)
                    readHistoryManager.recordSeries(comic)
                    val historyComic = readHistoryManager.seriesComic(key)
                        ?: comic.takeIf { key == comicId }
                        ?: comic.copy(id = key)
                    localBrowseHistory.record(
                        favoriteSession.currentAccountId().coerceAtLeast(0),
                        historyComic,
                    )
                    _comicDetailState.update {
                        it.copy(
                            data = comic.copy(isCollect = currentFavoriteMembership(comic.id) == true)
                        )
                    }
                }
            }
            _comicDetailState.update {
                it.copy(isLoading = false)
            }
        }
    }

    fun clearComicDetail() {
        detailLoadJob?.cancel()
        detailLoadGeneration++
        localFavoriteJob?.cancel()
        observedFavoriteAlbumId = null
        _favoriteMembership.value = null
        _comicDetailState.update { CommonUIState() }
    }

    fun collect(comicId: Int) {
        updateCollectState(comicId, true)
    }

    fun unCollect(comicId: Int) {
        updateCollectState(comicId, false)
    }

    private var imageLoadJob: Job? = null
    private var imageLoadGeneration = 0L
    private var nextChapterPrefetchJob: Job? = null
    private var prefetchedNextChapterId: Int? = null
    private val prefetchedChapterPageLists = LinkedHashMap<Int, ComicPageList>()
    private var favoriteActionRunning = false
    private var localFavoriteJob: Job? = null
    private var observedFavoriteAlbumId: Int? = null
    private val _favoriteMembership = MutableStateFlow<ObservedFavoriteMembership?>(null)
    internal val favoriteMembership = _favoriteMembership.asStateFlow()

    private val folderPicker = if (loadFavoriteFolderChoices != null && moveFavorites != null) {
        FavoriteFolderPicker(
            viewModelScope,
            favoriteSession,
            localMode,
            loadFavoriteFolderChoices,
            collectFavorite,
            moveFavorites,
            toastManager,
        )
    } else {
        null
    }
    internal val favoriteFolderPicker = folderPicker?.state ?: MutableStateFlow<FavoriteFolderPickerState?>(null).asStateFlow()

    fun openFavoriteFolderPicker(comicId: Int) {
        if (!favoriteActionRunning && _comicDetailState.value.data?.id == comicId) {
            folderPicker?.open(comicId)
        }
    }

    fun dismissFavoriteFolderPicker(comicId: Int) {
        folderPicker?.dismiss(comicId)
    }

    fun collectToFolder(comicId: Int, folderId: Int) {
        if (favoriteActionRunning) return
        val comic = _comicDetailState.value.data?.takeIf { it.id == comicId } ?: return
        folderPicker?.choose(comic, folderId) { snapshot ->
            publishFavoriteMembership(ObservedFavoriteMembership(snapshot, comicId, true))
        }
    }

    private fun currentFavoriteMembership(albumId: Int, snapshot: FavoriteSessionSnapshot = favoriteSession.snapshot()): Boolean? =
        _favoriteMembership.value?.takeIf {
            it.albumId == albumId && it.snapshot == snapshot && favoriteSession.isCurrent(snapshot)
        }?.collected

    private fun observeLocalFavoriteFlag(albumId: Int) {
        localFavoriteJob?.cancel()
        observedFavoriteAlbumId = albumId
        _favoriteMembership.value = null
        localFavoriteJob = viewModelScope.launch {
            observeLocalFavorite.observeMembership(albumId).collect(::publishFavoriteMembership)
        }
    }

    private fun publishFavoriteMembership(observation: ObservedFavoriteMembership) {
        val snapshot = observation.snapshot
        if (observedFavoriteAlbumId != observation.albumId || snapshot != favoriteSession.snapshot()) return
        if (snapshot.accountId > 0 && !favoriteSession.isCurrent(snapshot)) return
        _favoriteMembership.value = observation
        val collected = observation.collected == true
        _comicDetailState.update { state ->
            val data = state.data?.takeIf { it.id == observation.albumId && it.isCollect != collected }
                ?: return@update state
            state.copy(data = data.copy(isCollect = collected))
        }
    }

    private fun updateCollectState(comicId: Int, targetCollect: Boolean) {
        if (favoriteActionRunning || folderPicker?.isSubmitting == true) return
        val comic = _comicDetailState.value.data?.takeIf { it.id == comicId } ?: return
        val snapshot = favoriteSession.snapshot()
        val isFavorite = currentFavoriteMembership(comicId, snapshot) ?: return
        if (isFavorite == targetCollect) return
        favoriteActionRunning = true
        viewModelScope.launch {
            try {
                val result = if (targetCollect) {
                    collectFavorite(snapshot, comic)
                } else {
                    val batch = uncollectFavorites(snapshot, listOf(comicId), fallbackComic = comic)
                    if (batch.succeeded > 0) NetWorkResult.Success(Unit)
                    else NetWorkResult.Error(
                        batch.message ?: "取消收藏失败，请重试",
                        cause = batch.confirmedCollected?.let(::FavoriteToggleMismatch),
                    )
                }
                when (result) {
                    is NetWorkResult.Error -> {
                        (result.cause as? FavoriteToggleMismatch)?.let { mismatch ->
                            favoriteSession.withCurrentSession(snapshot) {
                                publishFavoriteMembership(ObservedFavoriteMembership(snapshot, comicId, mismatch.collected))
                            }
                        }
                        toastManager.showAsync(result.message)
                    }
                    is NetWorkResult.Success -> {
                        favoriteSession.withCurrentSession(snapshot) {
                            publishFavoriteMembership(ObservedFavoriteMembership(snapshot, comicId, targetCollect))
                            if (targetCollect) AppHaptics.success()
                            toastManager.showAsync(if (targetCollect) "收藏成功" else "取消收藏成功")
                        } ?: toastManager.showAsync("登录状态已变化，请重试")
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                toastManager.showAsync(error.message ?: "收藏操作失败，请重试")
            } finally {
                favoriteActionRunning = false
            }
        }
    }

    fun getComicPicList(comicId: Int, historyKeyHint: Int = -1, onSuccess: (() -> Unit)? = null) {
        imageLoadJob?.cancel()
        val generation = ++imageLoadGeneration
        imageLoadJob = viewModelScope.launch {
            _localChapterList.value = emptyList()
            _comicPicState.update {
                it.copy(
                    isLoading = true,
                    isError = false,
                    errorMsg = ""
                )
            }
            resetReaderRequests()
            val cachedPageList = prefetchedChapterPageLists.remove(comicId)
            val data = cachedPageList?.let { NetWorkResult.Success(it) }
                ?: comicRepository.getComicPicList(comicId)
            if (generation != imageLoadGeneration) return@launch
            when (data) {
                is NetWorkResult.Error -> {
                    _comicPicState.update {
                        it.copy(
                            data = null,
                            isError = true,
                            errorMsg = data.message
                        )
                    }
                }

                is NetWorkResult.Success -> {
                    val firstPageStartedAt = System.nanoTime()
                    val pages = data.data.urls.mapIndexed { index, item ->
                        ComicPicImageState(
                            index,
                            comicId,
                            item,
                            data.data.scrambleId,
                            data.data.speed,
                            imageFetcher = {
                                comicRepository.downloadImageBytes(comicId, index)
                            }
                        )
                    }
                    _comicPicState.update {
                        it.copy(
                            data = pages,
                        )
                    }
                    if (pages.isNotEmpty()) {
                        val historyKey = historyKeyHint.takeIf { it > 0 }
                            ?: readHistoryManager.seriesComicForChapter(comicId)?.id
                            ?: comicId
                        val initialPage = if (loadedComicId.intValue == comicId) currentIndexState.intValue
                        else lastReadPageIndex(historyKey, comicId)
                        loadVisible(initialPage.coerceIn(0, pages.lastIndex), firstPageStartedAt)
                    }
                    onSuccess?.invoke()
                }
            }
            _comicPicState.update {
                it.copy(
                    isLoading = false
                )
            }
        }
    }

    fun getLocalComicPicList(comicId: Int, onSuccess: (() -> Unit)? = null) {
        imageLoadJob?.cancel()
        val generation = ++imageLoadGeneration
        imageLoadJob = viewModelScope.launch {
            _comicPicState.update { it.copy(isLoading = true, isError = false, errorMsg = "") }
            resetReaderRequests()
            try {
                val chapter = loadLocalChapter(comicId)
                if (generation != imageLoadGeneration) return@launch
                readHistoryComicId.intValue = readHistoryManager.markRead(chapter.groupId, comicId)
                _localChapterList.value = chapter.chapters
                check(chapter.imagePaths.isNotEmpty()) { "未找到本地缓存图片" }
                localBrowseHistory.record(
                    favoriteSession.currentAccountId().coerceAtLeast(0),
                    Comic.create(chapter.groupId, chapter.comicName, chapter.authorList),
                )
                _comicPicState.update {
                    it.copy(
                        data = chapter.imagePaths.mapIndexed { index, path ->
                            ComicPicImageState(index, comicId, path, Int.MAX_VALUE, "1")
                        },
                        isLoading = false,
                    )
                }
                onSuccess?.invoke()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _comicPicState.update {
                    it.copy(isLoading = false, isError = true, errorMsg = error.message ?: "本地缓存加载失败")
                }
            }
        }
    }

    fun decodeIndex(index: Int, @Suppress("UNUSED_PARAMETER") context: Context) {
        if (size <= 0 || index !in 0 until size) return
        val previous = lastScheduledIndex
        val direction = updateDirection(index)
        val jumpDistance = previous?.let { abs(index - it) } ?: 0
        loadVisible(index)
        schedulePrefetch(index, direction, jumpDistance, index, index)
    }

    fun decodeVisibleRange(
        firstIndex: Int,
        lastIndex: Int,
        @Suppress("UNUSED_PARAMETER") context: Context,
    ) {
        if (size <= 0) return
        val visibleStart = min(firstIndex, lastIndex).coerceIn(0, size - 1)
        val visibleEnd = max(firstIndex, lastIndex).coerceIn(0, size - 1)
        val previous = lastScheduledIndex
        val anchor = when {
            previous == null -> visibleEnd
            visibleEnd > previous -> visibleEnd
            visibleStart < previous -> visibleStart
            lastDirection >= 0 -> visibleEnd
            else -> visibleStart
        }
        val direction = updateDirection(anchor)
        val jumpDistance = previous?.let { abs(anchor - it) } ?: 0
        loadVisible(anchor)
        schedulePrefetch(anchor, direction, jumpDistance, visibleStart, visibleEnd)
    }

    fun prev(context: Context) {
        if (size <= 0) return
        hideToolBar()
        val index = max(0, currentIndexState.intValue - 1)
        currentIndexState.intValue = index
        decodeIndex(index, context)
    }

    fun next(context: Context) {
        if (size <= 0) return
        hideToolBar()
        val index = min(size - 1, currentIndexState.intValue + 1)
        currentIndexState.intValue = index
        decodeIndex(index, context)
    }

    private fun updateDirection(index: Int): Int {
        val previous = lastScheduledIndex
        val now = System.currentTimeMillis()
        if (previous == null) {
            lastDirection = 1
            directionStreak = 0
        } else if (index != previous) {
            val direction = if (index > previous) 1 else -1
            val elapsed = (now - lastDirectionAtMillis).coerceAtLeast(1L)
            val instantVelocity = abs(index - previous).toFloat() * 1_000f / elapsed
            pageVelocity = (pageVelocity * 0.65f + instantVelocity * 0.35f).coerceIn(0f, 8f)
            if (direction == lastDirection) {
                directionStreak++
            } else {
                lastDirection = direction
                directionStreak = 1
            }
        }
        lastDirectionAtMillis = now
        lastScheduledIndex = index
        return lastDirection
    }

    private fun loadVisible(index: Int, firstPageStartedAt: Long? = null) {
        val page = comicPicState.value.data?.getOrNull(index) ?: return
        if (foregroundLoadJob?.isActive == true && foregroundIndex == index) return
        foregroundLoadJob?.cancel()
        foregroundIndex = index
        foregroundLoadJob = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            var outcome = NetworkTestOutcome.SUCCESS
            try {
                readerImagePipeline.loadVisiblePage(page.toReaderPage())
            } catch (e: kotlinx.coroutines.CancellationException) {
                outcome = NetworkTestOutcome.CANCELLED
                throw e
            } catch (e: Exception) {
                outcome = NetworkTestOutcome.TRANSPORT_ERROR
                log("load visible failed type=${e.javaClass.simpleName}")
            } finally {
                firstPageStartedAt?.let { start ->
                    NetworkTestTrace.record(
                        NetworkTestOperation.READER_FIRST_PAGE,
                        outcome,
                        durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start),
                    )
                }
            }
        }
    }

    private fun schedulePrefetch(
        index: Int,
        direction: Int,
        jumpDistance: Int,
        visibleStart: Int,
        visibleEnd: Int,
    ) {
        val pages = comicPicState.value.data ?: return
        val prefetchCount = readerPreferences.prefetchCount.value
        val policy = readerImagePipeline.adaptivePrefetchPolicy(
            configuredDistance = prefetchCount,
            jumpDistance = jumpDistance,
            directionStreak = directionStreak,
            pageVelocity = pageVelocity,
            turboMode = prefetchCount >= 5,
        )
        val plannedIndices = readerPrefetchPlan(
            currentPageIndex = index,
            pageCount = pages.size,
            distance = policy.distance,
            direction = direction,
            includeOpposite = readerPreferences.readMode.value != "scroll",
            visibleStart = visibleStart,
            visibleEnd = visibleEnd,
        )
        val plannedPages = plannedIndices.mapNotNull { plannedIndex ->
            pages.getOrNull(plannedIndex)?.let { plannedIndex to it }
        }
        val desiredKeys = plannedPages.map { it.second.readerPageKey() }
        scheduleNextChapterPrefetch(index, pages)
        if (
            prefetchScheduleJob?.isActive == true &&
            desiredKeys == prefetchScheduleKeys &&
            policy.sourceOnly == prefetchScheduleSourceOnly &&
            policy.parallelism == prefetchScheduleParallelism
        ) {
            return
        }

        val staleKeys = prefetchScheduleKeys.toSet() - desiredKeys.toSet()
        val previousJob = prefetchScheduleJob
        previousJob?.cancel()
        previousJob?.invokeOnCompletion {
            staleKeys.forEach(readerImagePipeline::cancelPrefetch)
        }
        staleKeys.forEach(readerImagePipeline::cancelPrefetch)

        prefetchScheduleKeys = desiredKeys
        prefetchScheduleSourceOnly = policy.sourceOnly
        prefetchScheduleParallelism = policy.parallelism
        val job = viewModelScope.launch {
            runReaderPrefetchSchedule(plannedPages, policy.parallelism) { (plannedIndex, page) ->
                try {
                    if (policy.sourceOnly) {
                        readerImagePipeline.prefetchPageSource(page.toReaderPage())
                    } else {
                        readerImagePipeline.prefetchPage(page.toReaderPage())
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // Speculative failures remain silent; a later visible request retries because
                    // the failed in-flight entry is removed by the pipeline.
                    log("prefetch index $plannedIndex failed: ${e.message}")
                }
            }
        }
        prefetchScheduleJob = job
        job.invokeOnCompletion {
            if (prefetchScheduleJob === job) prefetchScheduleJob = null
        }
    }

    /**
     * When the reader reaches the last [NEXT_CHAPTER_PREFETCH_REMAINING_PAGES] pages of an online
     * chapter, speculatively fetch the next chapter's page list and warm its first
     * [NEXT_CHAPTER_PREFETCH_HEAD_PAGES] images into disk cache so chapter transitions feel instant.
     */
    private fun scheduleNextChapterPrefetch(currentIndex: Int, pages: List<ComicPicImageState>) {
        if (pages.isEmpty() || _localChapterList.value.isNotEmpty()) return
        // 读过 70% 或进入倒数 3 页时即提前静默预取下一话页表与前 3 页，滑到章末切下一话几乎零等待。
        val triggerIndex = minOf(
            (pages.size - NEXT_CHAPTER_PREFETCH_REMAINING_PAGES).coerceAtLeast(0),
            (pages.size * 7) / 10,
        )
        if (currentIndex < triggerIndex) return
        val chapters = _comicDetailState.value.data?.comicChapterList.orEmpty()
        if (chapters.size < 2) return
        val currentChapterId = loadedComicId.intValue.takeIf { it > 0 } ?: pages.firstOrNull()?.comicId ?: return
        val currentPos = chapters.indexOfFirst { it.id == currentChapterId }
        if (currentPos < 0 || currentPos + 1 >= chapters.size) return
        val nextChapterId = chapters[currentPos + 1].id
        if (nextChapterId <= 0 || nextChapterId == prefetchedNextChapterId) return

        nextChapterPrefetchJob?.cancel()
        prefetchedNextChapterId = nextChapterId
        val job = viewModelScope.launch {
            var fetched = false
            try {
                val pageList = prefetchedChapterPageLists[nextChapterId]
                    ?: when (val result = comicRepository.getComicPicList(nextChapterId)) {
                        is NetWorkResult.Success -> result.data.also { loaded ->
                            if (loaded.urls.isNotEmpty()) {
                                while (prefetchedChapterPageLists.size >= MAX_PREFETCHED_CHAPTER_LISTS) {
                                    val eldestKey = prefetchedChapterPageLists.keys.firstOrNull() ?: break
                                    prefetchedChapterPageLists.remove(eldestKey)
                                }
                                prefetchedChapterPageLists[nextChapterId] = loaded
                            }
                        }
                        is NetWorkResult.Error -> return@launch
                    }
                fetched = pageList.urls.isNotEmpty()
                pageList.urls.take(NEXT_CHAPTER_PREFETCH_HEAD_PAGES).forEachIndexed { pageIndex, url ->
                    val nextPage = ComicPicImageState(
                        pageIndex,
                        nextChapterId,
                        url,
                        pageList.scrambleId,
                        pageList.speed,
                        imageFetcher = { comicRepository.downloadImageBytes(nextChapterId, pageIndex) },
                    )
                    try {
                        readerImagePipeline.prefetchPageSource(nextPage.toReaderPage())
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        log("next-chapter prefetch chapter=$nextChapterId page=$pageIndex failed: ${e.message}")
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                log("next-chapter prefetch chapter=$nextChapterId failed: ${e.message}")
            } finally {
                if (!fetched && prefetchedNextChapterId == nextChapterId) {
                    prefetchedNextChapterId = null
                }
            }
        }
        nextChapterPrefetchJob = job
        job.invokeOnCompletion {
            if (nextChapterPrefetchJob === job) nextChapterPrefetchJob = null
        }
    }

    private fun resetReaderRequests() {
        foregroundLoadJob?.cancel()
        foregroundLoadJob = null
        foregroundIndex = null
        prefetchScheduleJob?.cancel()
        prefetchScheduleJob = null
        nextChapterPrefetchJob?.cancel()
        nextChapterPrefetchJob = null
        prefetchedNextChapterId = null
        prefetchScheduleKeys.forEach(readerImagePipeline::cancelPrefetch)
        prefetchScheduleKeys = emptyList()
        prefetchScheduleSourceOnly = false
        prefetchScheduleParallelism = 1
        // Scope prefetch cancellation to this chapter so chapter-to-chapter NavHost transitions
        // never abort the incoming chapter's already-started prefetches on old VM onCleared().
        val chapterId = loadedComicId.intValue
        if (chapterId > 0) {
            readerImagePipeline.cancelPrefetchForComic(chapterId)
        }
        lastScheduledIndex = null
        lastDirection = 1
        directionStreak = 0
        lastDirectionAtMillis = 0L
        pageVelocity = 0f
    }

    fun downloadComic(comic: Comic) {
        downloadManager.downloadComic(comic)
    }

    fun downloadChapters(comic: Comic, chapters: List<ComicChapter>) {
        downloadManager.downloadChapters(comic, chapters)
    }

    fun triggerToolBar() {
        isShowToolBar.value = !isShowToolBar.value
    }

    fun hideToolBar() {
        isShowToolBar.value = false
    }

    fun showToolBar() {
        isShowToolBar.value = true
    }

    override fun onCleared() {
        resetReaderRequests()
        prefetchedChapterPageLists.clear()
    }

    private companion object {
        const val NEXT_CHAPTER_PREFETCH_REMAINING_PAGES = 3
        const val NEXT_CHAPTER_PREFETCH_HEAD_PAGES = 3
        const val MAX_PREFETCHED_CHAPTER_LISTS = 2
    }
}
