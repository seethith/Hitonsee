package com.par9uet.jm.ui.viewModel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.par9uet.jm.contentfilter.filterBlockedComments
import com.par9uet.jm.data.models.Comment
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.data.models.ComicChapter
import com.par9uet.jm.data.models.ComicPicImageState
import com.par9uet.jm.download.coordinator.DownloadManager
import com.par9uet.jm.favorites.model.FavoriteSession
import com.par9uet.jm.favorites.model.FavoriteSessionSnapshot
import com.par9uet.jm.favorites.usecase.CollectFavorite
import com.par9uet.jm.favorites.usecase.LoadFavoriteFolderChoices
import com.par9uet.jm.favorites.usecase.MoveFavorites
import com.par9uet.jm.favorites.usecase.ObserveLocalFavorite
import com.par9uet.jm.favorites.usecase.ObservedFavoriteMembership
import com.par9uet.jm.favorites.usecase.UncollectFavorites
import com.par9uet.jm.repository.ComicRepository
import com.par9uet.jm.core.network.NetWorkResult
import com.par9uet.jm.core.network.FavoriteToggleMismatch
import com.par9uet.jm.core.ToastManager
import com.par9uet.jm.core.model.CommonUIState
import com.par9uet.jm.ui.pagingSource.ComicCommentPagingSource
import com.par9uet.jm.ui.state.CommentSubmissionGate
import com.par9uet.jm.core.AppHaptics
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val COMMENT_ERROR_VISIBLE_MILLIS = 5_000L

/** 保留最近访问的漫画评论缓存数（activity 级 VM，避免无界增长）。 */
private const val COMMENT_PAGER_CACHE_SIZE = 8

class ComicDetailViewModel(
    private val comicRepository: ComicRepository,
    private val toastManager: ToastManager,
    private val favoriteSession: FavoriteSession,
    private val collectFavorite: CollectFavorite,
    private val uncollectFavorites: UncollectFavorites,
    private val observeLocalFavorite: ObserveLocalFavorite,
    private val downloadManager: DownloadManager,
    private val userManager: com.par9uet.jm.session.UserManager,
    private val readHistoryManager: com.par9uet.jm.storage.ReadHistoryManager,
    private val contentPreferences: com.par9uet.jm.storage.ContentPreferences,
    private val localMode: com.par9uet.jm.core.model.ConnectionModeStatus,
    private val localBrowseHistory: com.par9uet.jm.storage.LocalBrowseHistoryManager,
    private val prefetchPageSource: (suspend (ComicPicImageState) -> Unit)? = null,
    private val detailPreloadDelayMillis: Long = DETAIL_PRELOAD_DELAY_MILLIS,
    miscSettingsPreferences: com.par9uet.jm.storage.MiscSettingsPreferences? = null,
    loadFavoriteFolderChoices: LoadFavoriteFolderChoices? = null,
    moveFavorites: MoveFavorites? = null,
) : ViewModel() {
    /** Detail / chapter / relate screens collect auth + history + filters via the VM. */
    val isLocalModeFlow = localMode.isLocalModeFlow
    val authState = userManager.authState
    val readHistoryState = readHistoryManager.readHistoryState
    val blockedTags = contentPreferences.blockedTags
    val misc = miscSettingsPreferences?.misc
        ?: MutableStateFlow(com.par9uet.jm.storage.MiscSettingsState())

    fun toast(msg: String) {
        toastManager.showAsync(msg)
    }

    data class LastReadSummary(
        val chapterId: Int,
        val chapterLabel: String?,
        val pageNumber: Int?,
        val totalPages: Int?,
    )

    fun lastReadChapterId(
        comic: Comic,
        history: Map<Int, com.par9uet.jm.storage.ComicReadHistory> = readHistoryState.value,
    ): Int? = readHistoryManager.lastReadChapterId(comic, history)

    fun lastReadSummary(
        comic: Comic,
        history: Map<Int, com.par9uet.jm.storage.ComicReadHistory> = readHistoryState.value,
    ): LastReadSummary? {
        val chapterId = readHistoryManager.lastReadChapterId(comic, history) ?: return null
        val key = readHistoryManager.historyKey(comic, comic.id)
        val entry = history[key]
        val hasMultiChapters = comic.comicChapterList.size > 1 ||
            comic.comicChapterList.any { it.id > 0 && it.id != comic.id }
        val chapterLabel = if (hasMultiChapters) {
            val idx = comic.comicChapterList.indexOfFirst { it.id == chapterId }
            val chapter = comic.comicChapterList.getOrNull(idx)
            val rawName = chapter?.name?.trim().orEmpty()
            val numberPrefix = if (idx >= 0) "第 ${idx + 1} 话" else null
            when {
                numberPrefix != null && rawName.isNotEmpty() && !rawName.contains(numberPrefix.replace(" ", "")) ->
                    "$numberPrefix · $rawName"
                rawName.isNotEmpty() -> rawName
                numberPrefix != null -> numberPrefix
                else -> null
            }
        } else {
            null
        }
        val totalPages = entry?.takeIf { it.lastChapterId == chapterId && it.lastChapterPageCount > 0 }
            ?.lastChapterPageCount
        val pageNumber = totalPages?.let { total ->
            (entry.lastPageIndex.coerceIn(0, total - 1)) + 1
        }
        return LastReadSummary(
            chapterId = chapterId,
            chapterLabel = chapterLabel,
            pageNumber = pageNumber,
            totalPages = totalPages,
        )
    }

    fun readChapterIdsForComic(comic: Comic): Set<Int> =
        readHistoryManager.readChapterIds(readHistoryManager.historyKey(comic, comic.id))

    private val _comicDetailState = MutableStateFlow<CommonUIState<Comic>>(
        CommonUIState(
            isLoading = true,
        )
    )
    val comicDetailState = _comicDetailState.asStateFlow()

    /** Comic id whose FULL detail has been fetched; a seed-only comic is not enough. */
    private var fullDetailComicId: Int? = null
    private var currentDetailLoadJob: Job? = null
    private var chapterPreloadJob: Job? = null
    private var preloadedChapterId: Int? = null
    private var detailRequestGeneration = 0L
    private var requestedDetailId: Int? = null

    /**
     * Seeds the state with the list-item the user just tapped so cover/title/author render on
     * the FIRST frame, then refreshes full detail in the background.
     */
    fun prepareDetail(comic: Comic) {
        currentDetailLoadJob?.cancel()
        chapterPreloadJob?.cancel()
        preloadedChapterId = null
        detailRequestGeneration++
        requestedDetailId = null
        _comicDetailState.value = CommonUIState(
            data = comic.copy(isCollect = currentFavoriteMembership(comic.id) == true),
            isLoading = true,
        )
        ensureFullComicDetail(comic.id)
    }

    /** Fetches full detail unless it is already loaded for this exact comic id. */
    private fun ensureFullComicDetail(id: Int) {
        if (fullDetailComicId == id && _comicDetailState.value.data?.id == id &&
            !_comicDetailState.value.isLoading
        ) {
            return
        }
        getComicDetail(id)
    }

    fun getComicDetail(id: Int) {
        currentDetailLoadJob?.cancel()
        chapterPreloadJob?.cancel()
        val requestGeneration = ++detailRequestGeneration
        requestedDetailId = id
        observeLocalFavoriteFlag(id)
        val currentState = _comicDetailState.value
        val hasMatchingSeed = currentState.data?.id == id
        if (!hasMatchingSeed) {
            fullDetailComicId = null
            _comicDetailState.value = CommonUIState(isLoading = true)
        } else {
            _comicDetailState.value = currentState.copy(
                isLoading = true,
                isError = false,
                errorMsg = "",
            )
        }
        currentDetailLoadJob = viewModelScope.launch {
            val data = comicRepository.getComicDetail(id)
            if (requestGeneration != detailRequestGeneration || requestedDetailId != id) {
                return@launch
            }
            when (data) {
                is NetWorkResult.Error -> {
                    val state = _comicDetailState.value
                    if (state.data?.id == id) {
                        // Keep only a matching seed visible; surface the failure non-blockingly.
                        _comicDetailState.value = state.copy(
                            isLoading = false,
                            isError = false,
                            errorMsg = data.message,
                        )
                    } else {
                        _comicDetailState.value = CommonUIState(
                            isLoading = false,
                            isError = true,
                            errorMsg = data.message,
                        )
                    }
                }

                is NetWorkResult.Success -> {
                    val state = _comicDetailState.value
                    if (state.data == null || state.data.id == id) {
                        fullDetailComicId = id
                        _comicDetailState.value = state.copy(
                            data = data.data.copy(isCollect = currentFavoriteMembership(id) == true),
                            isError = false,
                            errorMsg = "",
                        )
                        readHistoryManager.recordSeries(data.data)
                        if (!localMode.isLocalMode) {
                            scheduleTargetChapterPreload(data.data, requestGeneration)
                        }
                    }
                }
            }
            if (requestGeneration == detailRequestGeneration && requestedDetailId == id) {
                _comicDetailState.update { it.copy(isLoading = false) }
            }
        }
    }

    private val _collectComicState = MutableStateFlow(CommonUIState(data = null))
    val collectComicState = _collectComicState.asStateFlow()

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

    fun openFavoriteFolderPicker(id: Int) {
        if (!_collectComicState.value.isLoading && _comicDetailState.value.data?.id == id) {
            folderPicker?.open(id)
        }
    }

    fun dismissFavoriteFolderPicker(id: Int) {
        folderPicker?.dismiss(id)
    }

    fun collectToFolder(id: Int, folderId: Int) {
        if (_collectComicState.value.isLoading) return
        val comic = _comicDetailState.value.data?.takeIf { it.id == id } ?: return
        folderPicker?.choose(comic, folderId) { snapshot ->
            publishFavoriteMembership(ObservedFavoriteMembership(snapshot, id, true))
        }
    }

    private suspend fun commitFavoriteUiIfCurrent(
        snapshot: FavoriteSessionSnapshot,
        block: () -> Unit,
    ): Boolean = favoriteSession.withCurrentSession(snapshot) {
        block()
        true
    } == true

    private fun showStaleFavoriteAction() {
        _collectComicState.update {
            it.copy(isError = true, errorMsg = "登录状态已变化，请重试")
        }
    }

    private var localFavoriteJob: Job? = null
    private val _favoriteMembership = MutableStateFlow<ObservedFavoriteMembership?>(null)
    internal val favoriteMembership = _favoriteMembership.asStateFlow()

    private fun currentFavoriteMembership(albumId: Int, snapshot: FavoriteSessionSnapshot = favoriteSession.snapshot()): Boolean? =
        _favoriteMembership.value?.takeIf {
            it.albumId == albumId && it.snapshot == snapshot && favoriteSession.isCurrent(snapshot)
        }?.collected

    /** Keep the latest account-scoped Room membership even before comic metadata is available. */
    private fun observeLocalFavoriteFlag(albumId: Int) {
        localFavoriteJob?.cancel()
        _favoriteMembership.value = null
        localFavoriteJob = viewModelScope.launch {
            observeLocalFavorite.observeMembership(albumId).collect(::publishFavoriteMembership)
        }
    }

    private fun publishFavoriteMembership(observation: ObservedFavoriteMembership) {
        val snapshot = observation.snapshot
        if (requestedDetailId != observation.albumId || snapshot != favoriteSession.snapshot()) return
        if (snapshot.accountId > 0 && !favoriteSession.isCurrent(snapshot)) return
        _favoriteMembership.value = observation
        val collected = observation.collected == true
        _comicDetailState.update { state ->
            val data = state.data?.takeIf { it.id == observation.albumId && it.isCollect != collected }
                ?: return@update state
            state.copy(data = data.copy(isCollect = collected))
        }
    }

    private fun launchFavoriteAction(block: suspend () -> Unit) {
        if (_collectComicState.value.isLoading || folderPicker?.isSubmitting == true) return
        _collectComicState.update { it.copy(isLoading = true, isError = false, errorMsg = "") }
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _collectComicState.update {
                    it.copy(isError = true, errorMsg = error.message ?: "收藏操作失败，请重试")
                }
            } finally {
                _collectComicState.update { it.copy(isLoading = false) }
                val state = _collectComicState.value
                if (state.isError) toastManager.showAsync(state.errorMsg ?: "收藏操作失败，请重试")
            }
        }
    }

    fun collect(id: Int) {
        val snapshot = favoriteSession.snapshot()
        if (currentFavoriteMembership(id, snapshot) != false) return
        launchFavoriteAction {
            // One snapshot guards the whole action: remote toggle and local write both belong
            // to the account captured here, never to whoever is active after a mid-flight switch.
            val comic = _comicDetailState.value.data?.takeIf { it.id == id }
            if (comic == null) {
                _collectComicState.update {
                    it.copy(isLoading = false, isError = true, errorMsg = "漫画信息尚未加载")
                }
                return@launchFavoriteAction
            }
            when (val data = collectFavorite(snapshot, comic)) {
                is NetWorkResult.Error -> {
                    (data.cause as? FavoriteToggleMismatch)?.let { mismatch ->
                        commitFavoriteUiIfCurrent(snapshot) {
                            publishFavoriteMembership(ObservedFavoriteMembership(snapshot, id, mismatch.collected))
                        }
                    }
                    _collectComicState.update {
                        it.copy(
                            isError = true,
                            errorMsg = data.message
                        )
                    }
                }

                is NetWorkResult.Success -> {
                    val committed = commitFavoriteUiIfCurrent(snapshot) {
                        publishFavoriteMembership(ObservedFavoriteMembership(snapshot, id, true))
                        AppHaptics.success()
                        toastManager.showAsync("收藏成功")
                    }
                    if (!committed) showStaleFavoriteAction()
                }
            }
        }
    }

    fun unCollect(id: Int) {
        val snapshot = favoriteSession.snapshot()
        if (currentFavoriteMembership(id, snapshot) != true) return
        launchFavoriteAction {
            // Same session-bound discipline as collect: the canonical L3 use case owns both
            // the remote toggle and the local removal, for the snapshot's account only.
            val comic = _comicDetailState.value.data?.takeIf { it.id == id }
            val batch = uncollectFavorites(snapshot, listOf(id), fallbackComic = comic)
            when {
                batch.succeeded > 0 -> {
                    val committed = commitFavoriteUiIfCurrent(snapshot) {
                        publishFavoriteMembership(ObservedFavoriteMembership(snapshot, id, false))
                        toastManager.showAsync("取消收藏成功")
                    }
                    if (!committed) showStaleFavoriteAction()
                }

                else -> {
                    batch.confirmedCollected?.let { collected ->
                        commitFavoriteUiIfCurrent(snapshot) {
                            publishFavoriteMembership(ObservedFavoriteMembership(snapshot, id, collected))
                        }
                    }
                    _collectComicState.update {
                        val message = if (favoriteSession.isCurrent(snapshot)) {
                            batch.message ?: "取消收藏失败，请重试"
                        } else {
                            "登录状态已变化，请重试"
                        }
                        it.copy(isError = true, errorMsg = message)
                    }
                }
            }
        }
    }

    /** Fire-and-forget: DownloadManager owns scope, toast, and enqueue. */
    fun downloadComic(comic: Comic) {
        downloadManager.downloadComic(comic)
    }

    fun downloadChapters(comic: Comic, chapters: List<ComicChapter>) {
        downloadManager.downloadChapters(comic, chapters)
    }

    fun reset(id: Int?) {
        val currentDataId = _comicDetailState.value.data?.id
        // A seed whose full fetch FAILED stays valid for this id (non-blocking error page);
        // any other mismatched/stale seed must be dropped so the next comic cannot flash it.
        if (id != null && currentDataId == id &&
            (fullDetailComicId == id || _comicDetailState.value.isLoading)
        ) {
            return
        }
        currentDetailLoadJob?.cancel()
        localFavoriteJob?.cancel()
        _favoriteMembership.value = null
        detailRequestGeneration++
        requestedDetailId = null
        fullDetailComicId = null
        _comicDetailState.update {
            CommonUIState(
                isLoading = true,
            )
        }
    }

    private fun currentAccountId(): Int = favoriteSession.currentAccountId()

    // Per-comic cached flows: the detail screen is activity-scoped and reused across comic
    // ids, so each id gets its OWN cachedIn flow — a single shared one would replay the
    // previous comic's pages while the new refresh is loading. Returning from the reader
    // re-collects the cached flow and shows loaded pages immediately (no skeleton); the
    // screen then refreshes in the background and new comments prepend via paging diff.
    private val commentPagerCache =
        object : LinkedHashMap<Int, Flow<PagingData<Comment>>>(8, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<Int, Flow<PagingData<Comment>>>,
            ): Boolean = size > COMMENT_PAGER_CACHE_SIZE
        }

    fun commentPager(comicId: Int): Flow<PagingData<Comment>> =
        commentPagerCache.getOrPut(comicId) {
            Pager(
                config = PagingConfig(pageSize = 20, prefetchDistance = 6, initialLoadSize = 20),
                pagingSourceFactory = { ComicCommentPagingSource(comicRepository, comicId) },
            ).flow.cachedIn(viewModelScope).combine(contentPreferences.blockedCommentKeywords) { pages, keywords ->
                pages.filterBlockedComments(keywords)
            }
        }

    private val _commentComicState = MutableStateFlow(CommonUIState(data = null))
    val commentComicState = _commentComicState.asStateFlow()
    private val commentSubmissionGate = CommentSubmissionGate()
    private var commentErrorClearJob: Job? = null

    /**
     * Inline comment errors are transient: each new error cancels the previous clear job and
     * schedules a fresh ~5s timeout. Success and new submissions clear the message immediately.
     */
    private fun showTransientCommentError(message: String) {
        commentErrorClearJob?.cancel()
        _commentComicState.update {
            it.copy(isError = true, errorMsg = message)
        }
        commentErrorClearJob = viewModelScope.launch {
            delay(COMMENT_ERROR_VISIBLE_MILLIS)
            _commentComicState.update {
                it.copy(isError = false, errorMsg = "")
            }
        }
    }

    private fun clearCommentError() {
        commentErrorClearJob?.cancel()
        commentErrorClearJob = null
        _commentComicState.update {
            it.copy(isError = false, errorMsg = "")
        }
    }

    fun comment(
        content: String,
        comicId: Int,
        commentId: Int? = null,
        onSuccess: (() -> Unit)? = null
    ) {
        if (content.isBlank() || !commentSubmissionGate.tryAcquire()) return
        clearCommentError()
        _commentComicState.update {
            it.copy(isLoading = true)
        }
        viewModelScope.launch {
            try {
                when (val data = comicRepository.comment(content, comicId, commentId)) {
                    is NetWorkResult.Error -> {
                        showTransientCommentError(data.message.ifBlank { "发送评论失败" })
                        toastManager.showAsync(data.message)
                    }

                    is NetWorkResult.Success -> {
                        if (data.data.isSuccess) {
                            toastManager.showAsync(data.data.message.ifBlank { "发送成功" })
                            onSuccess?.invoke()
                        } else {
                            val message = data.data.message.ifBlank { "发送评论失败" }
                            showTransientCommentError(message)
                            toastManager.showAsync(message)
                        }
                    }
                }
            } finally {
                commentSubmissionGate.release()
                _commentComicState.update {
                    it.copy(isLoading = false)
                }
            }
        }
    }

    /**
     * Speculatively warms the chapter that "开始阅读 / 继续阅读" will open (its page list into the
     * shared repository SWR cache + its first/resume page raw bytes into reader disk cache) while
     * the user is reading the detail page. Cancelled immediately if the user navigates away.
     */
    private fun scheduleTargetChapterPreload(comic: Comic, generation: Long) {
        val targetChapterId = readHistoryManager.lastReadChapterId(comic)
            ?: comic.comicChapterList.firstOrNull()?.id?.takeIf { it > 0 }
            ?: comic.id
        if (targetChapterId <= 0 || targetChapterId == preloadedChapterId) return
        val historyKey = readHistoryManager.historyKey(comic, comic.id)
        val resumeIndex = readHistoryManager.lastReadPageIndex(historyKey, targetChapterId).coerceAtLeast(0)

        chapterPreloadJob?.cancel()
        preloadedChapterId = targetChapterId
        val job = viewModelScope.launch {
            if (detailPreloadDelayMillis > 0L) delay(detailPreloadDelayMillis)
            if (generation != detailRequestGeneration || localMode.isLocalMode) return@launch
            try {
                val pageList = (comicRepository.getComicPicList(targetChapterId) as? NetWorkResult.Success)
                    ?.data
                    ?.takeIf { it.urls.isNotEmpty() }
                    ?: return@launch
                val startIndex = resumeIndex.coerceIn(0, pageList.urls.lastIndex)
                val endIndex = minOf(pageList.urls.lastIndex, startIndex + DETAIL_PRELOAD_PAGE_COUNT - 1)
                for (pageIndex in startIndex..endIndex) {
                    if (generation != detailRequestGeneration || localMode.isLocalMode) break
                    val targetPage = ComicPicImageState(
                        index = pageIndex,
                        comicId = targetChapterId,
                        originSrc = pageList.urls[pageIndex],
                        __scrambleId = pageList.scrambleId,
                        __speed = pageList.speed,
                        imageFetcher = { comicRepository.downloadImageBytes(targetChapterId, pageIndex) },
                    )
                    prefetchPageSource?.invoke(targetPage)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // Speculative preload stays completely silent on failure.
            }
        }
        chapterPreloadJob = job
        job.invokeOnCompletion {
            if (chapterPreloadJob === job) chapterPreloadJob = null
        }
    }

    override fun onCleared() {
        chapterPreloadJob?.cancel()
        chapterPreloadJob = null
        super.onCleared()
    }

    private companion object {
        const val DETAIL_PRELOAD_DELAY_MILLIS = 0L
        const val DETAIL_PRELOAD_PAGE_COUNT = 3
    }
}
