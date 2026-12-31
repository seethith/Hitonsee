package com.par9uet.jm.ui.viewModel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.par9uet.jm.core.network.NetWorkResult
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.data.models.ComicSearchOrderFilter
import com.par9uet.jm.data.models.HomeComicSwiperItem
import com.par9uet.jm.repository.ComicRepository
import com.par9uet.jm.startup.StartupHomeLoad
import com.par9uet.jm.storage.ContentLanguagePreferences
import com.par9uet.jm.storage.RecommendationPreferences
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.random.Random

/** The Home landing page is always the server/catalog's current second page. */
internal fun <T> swapFirstTwoHomePages(input: List<T>): List<T> {
    if (input.size < 2) return input
    return buildList(input.size) {
        add(input[1])
        add(input[0])
        addAll(input.drop(2))
    }
}

/** 禁漫官方 `/categories/filter` 原生支持的 6 个真实排行榜维度。 */
enum class HomeRankingBoard(
    val key: String,
    val label: String,
    val backendCategoryId: String,
) {
    DAY("day", "日榜", "builtin_day_hot"),
    WEEK("week", "周榜", HomeViewModel.CATEGORY_RANKING),
    MONTH("month", "月榜", "builtin_month_hot"),
    ALL("all", "总榜", "builtin_all_hot"),
    MOST_LIKED("likes", "最多喜欢", "builtin_most_liked"),
    MOST_IMAGES("images", "最多图片", "builtin_most_images"),
}

enum class HomeBrowseGenre(val key: String, val label: String) {
    ALL("all", "全部"),
    DOUJIN("doujin", "同人"),
    SINGLE("single", "单本"),
    SHORT("short", "短篇"),
    KOREAN("korean", "韩漫"),
    AMERICAN("american", "美漫"),
    COSPLAY("cosplay", "Cosplay"),
    IMAGE_3D("3d", "3D"),
    OTHER("other", "其他"),
}

enum class HomeBrowseOrder(val key: String, val label: String) {
    LATEST("latest", "最新"),
    VIEWS("views", "热门"),
    LIKES("likes", "喜欢"),
}

enum class HomeDiscoverMode(val key: String, val label: String) {
    FOR_YOU("for_you", "猜你喜欢"),
    RANDOM("random", "随机推荐"),
}

/** 本地偏好画像快照（仅在本地用于「猜你喜欢」抽样，不上传任何数据）。 */
data class HomePersonalProfile(
    val tagCounts: Map<String, Int> = emptyMap(),
    val favoritedComicIds: Set<Int> = emptySet(),
)

private val GENERIC_RECOMMEND_STOP_TAGS = setOf(
    "中文", "漢化", "汉化", "全彩", "無修正", "无修正", "无修", "無修",
    "禁漫漢化組", "禁漫汉化组", "单行本", "單行本", "同人", "短篇",
    "長篇", "长篇", "生肉", "日文", "日语", "日語", "韓漫", "韩漫",
    "美漫", "3d", "cosplay", "其他", "完結", "完结", "連載中", "连载中",
    "去碼", "去码", "繁體", "繁体", "簡體", "简体", "c104", "c105", "c106", "c107", "c108",
)

/** 从本地收藏标签统计中过滤泛化标签后，按频次加权随机挑选 1 个兴趣标签。 */
internal fun pickPersonalizedRecommendTag(
    tagCounts: Map<String, Int>,
    random: Random = Random.Default,
): String? {
    val weighted = tagCounts.entries
        .filter { (tag, count) ->
            val trimmed = tag.trim()
            count > 0 && trimmed.length >= 2 && trimmed.lowercase() !in GENERIC_RECOMMEND_STOP_TAGS
        }
        .sortedByDescending { it.value }
        .take(15)
    if (weighted.isEmpty()) return null
    val totalWeight = weighted.sumOf { it.value.coerceAtLeast(1) }
    var ticket = random.nextInt(totalWeight)
    for ((tag, count) in weighted) {
        ticket -= count.coerceAtLeast(1)
        if (ticket < 0) return tag.trim()
    }
    return weighted.first().key.trim()
}

class HomeViewModel(
    private val comicRepository: ComicRepository,
    private val recommendationPreferences: RecommendationPreferences,
    private val contentPreferences: com.par9uet.jm.storage.ContentPreferences,
    private val miscSettingsPreferences: com.par9uet.jm.storage.MiscSettingsPreferences,
    unreadStatus: com.par9uet.jm.notification.model.NotificationUnreadStatus,
    contentLanguagePreferences: ContentLanguagePreferences,
    private val startupHome: StartupHomeLoad = StartupHomeLoad(),
    private val personalProfileProvider: (suspend () -> HomePersonalProfile)? = null,
) : ViewModel() {
    /** HomeScreen collects these instead of service-locating LocalSettingManager. */
    val preferenceRecommendEnabled = recommendationPreferences.preferenceRecommendEnabled
    val blockedTags = contentPreferences.blockedTags
    val misc = miscSettingsPreferences.misc
    val hasUnreadNotifications = unreadStatus.hasUnread
    val appLanguage = contentLanguagePreferences.appLanguage

    /**
     * 首页分类描述：id 供仓库加载，title 为展示名。
     * content 是该栏目的完整列表，来自 /promote；首次点击前不进正文，避免首屏一次灌入全部栏目。
     */
    data class HomeCategoryInfo(
        val id: String,
        val title: String,
        val content: List<Comic> = emptyList(),
        val promoteMeta: HomeComicSwiperItem? = null,
    )

    data class HomeCategoryLoadState(
        val content: List<Comic> = emptyList(),
        val isLoading: Boolean = false,
        val isRefreshing: Boolean = false,
        val isLoadingMore: Boolean = false,
        val hasMore: Boolean = false,
        val loadedPage: Int = 0,
        val isError: Boolean = false,
        val errorMsg: String? = null,
        val subtitleHint: String? = null,
    )

    data class HomeUIState(
        val categories: List<HomeCategoryInfo> = emptyList(),
        val selectedCategoryId: String? = null,
        val states: Map<String, HomeCategoryLoadState> = emptyMap(),
        val rankingBoard: HomeRankingBoard = HomeRankingBoard.WEEK,
        val browseGenre: HomeBrowseGenre = HomeBrowseGenre.ALL,
        val browseOrder: HomeBrowseOrder = HomeBrowseOrder.LATEST,
        val discoverMode: HomeDiscoverMode = HomeDiscoverMode.FOR_YOU,
    )

    private val _homeState = MutableStateFlow(HomeUIState())
    val homeState = _homeState.asStateFlow()

    private data class HomeRequestToken(
        val topologyGeneration: Long,
        val requestGeneration: Long,
        val key: String,
    )

    private var homeTopologyGeneration = 0L
    private var homeRequestGeneration = 0L
    private var lastPreferenceRecommendEnabled: Boolean? = null
    private var lastAppLanguage = appLanguage.value
    private val homeCategoryCache = mutableMapOf<String, HomeCategoryLoadState>()
    private var networkHomeCache: List<HomeComicSwiperItem>? = null
    private val activeCategoryLoads = mutableMapOf<String, HomeRequestToken>()
    private val activeLoadMoreKeys = mutableSetOf<String>()
    private var homeActive = false
    private var promoteRetryNeeded = false
    private var promoteRetryAttempt = 0
    private var promoteRetryJob: Job? = null

    companion object {
        const val CATEGORY_LATEST = "builtin_latest"
        /** 保留原 ID 兼容既有测试与位置记忆，界面以「排行」聚合日/周/月/总榜。 */
        const val CATEGORY_RANKING = "builtin_week_hot"
        const val CATEGORY_BROWSE = "builtin_browse"
        const val CATEGORY_DISCOVER = "builtin_discover"
        const val CATEGORY_RANDOM = "builtin_random"

        private const val NETWORK_CATEGORY_PREFIX = "net_"
        private const val PROMOTE_LOAD_KEY = "promote_sections"
        private const val MIN_PAGE_SIZE_FOR_MORE = 10
        private val PROMOTE_RETRY_DELAYS_MS = listOf(2_000L, 5_000L, 15_000L, 30_000L, 60_000L)

        val EMBEDDED_CATEGORIES = swapFirstTwoHomePages(
            listOf(
                HomeCategoryInfo(CATEGORY_LATEST, "最新"),
                HomeCategoryInfo(CATEGORY_RANKING, "排行"),
                HomeCategoryInfo(CATEGORY_BROWSE, "分类"),
                HomeCategoryInfo(CATEGORY_DISCOVER, "发现"),
            )
        )
    }

    /**
     * Rebuild Home from Embedded categories plus the optional network recommendation feed.
     * 只有选中栏目会立即加载；推荐栏目与内置分类都在用户点击后才取完整列表。
     */
    fun refreshHome() {
        val recommendEnabled = recommendationPreferences.preferenceRecommendEnabled.value
        val languageChanged = appLanguage.value != lastAppLanguage
        if (languageChanged) {
            homeCategoryCache.clear()
            networkHomeCache = null
        }
        val topologyChanged = recommendEnabled != lastPreferenceRecommendEnabled || languageChanged
        if (topologyChanged) {
            promoteRetryJob?.cancel()
            promoteRetryJob = null
            promoteRetryNeeded = false
            promoteRetryAttempt = 0
            homeTopologyGeneration++
            activeCategoryLoads.clear()
            activeLoadMoreKeys.clear()
            _homeState.update {
                HomeUIState(
                    rankingBoard = it.rankingBoard,
                    browseGenre = it.browseGenre,
                    browseOrder = it.browseOrder,
                    discoverMode = it.discoverMode,
                )
            }
        }
        lastPreferenceRecommendEnabled = recommendEnabled
        lastAppLanguage = appLanguage.value

        if (recommendEnabled) {
            val cached = networkHomeCache
            if (cached != null) {
                applyPromoteHome(cached)
            } else {
                loadPromoteSections()
            }
        } else {
            applyEmbeddedHome()
        }
        _homeState.value.selectedCategoryId?.let { selected ->
            if (_homeState.value.categories.any { it.id == selected }) ensureCategoryLoaded(selected)
        }
    }

    /** L1 reports visible Home + started lifecycle; retry policy stays in this coordinator. */
    fun setHomeActive(active: Boolean) {
        if (homeActive == active) return
        homeActive = active
        if (!active) {
            promoteRetryJob?.cancel()
            promoteRetryJob = null
        } else if (shouldRetryPromote()) {
            promoteRetryAttempt = 0
            loadPromoteSections()
        }
    }

    private fun shouldRetryPromote(): Boolean =
        homeActive && recommendationPreferences.preferenceRecommendEnabled.value &&
            lastPreferenceRecommendEnabled == true && promoteRetryNeeded && networkHomeCache == null

    private fun schedulePromoteRetry() {
        if (!shouldRetryPromote() || promoteRetryJob?.isActive == true) return
        val retryDelay = PROMOTE_RETRY_DELAYS_MS[promoteRetryAttempt]
        promoteRetryAttempt = (promoteRetryAttempt + 1).coerceAtMost(PROMOTE_RETRY_DELAYS_MS.lastIndex)
        promoteRetryJob = viewModelScope.launch {
            delay(retryDelay)
            promoteRetryJob = null
            if (shouldRetryPromote()) loadPromoteSections()
        }
    }

    fun selectHomeCategory(categoryId: String) {
        val current = _homeState.value
        if (current.categories.none { it.id == categoryId }) return
        if (current.selectedCategoryId == categoryId) {
            ensureCategoryLoaded(categoryId)
            return
        }
        _homeState.update { it.copy(selectedCategoryId = categoryId) }
        ensureCategoryLoaded(categoryId)
    }

    fun selectRankingBoard(board: HomeRankingBoard) {
        val current = _homeState.value
        if (current.rankingBoard == board && current.selectedCategoryId == CATEGORY_RANKING) return
        _homeState.update {
            it.copy(
                selectedCategoryId = CATEGORY_RANKING,
                rankingBoard = board,
            )
        }
        ensureCategoryLoaded(CATEGORY_RANKING, force = false, clearContent = false)
    }

    fun selectBrowseFilter(
        genre: HomeBrowseGenre = _homeState.value.browseGenre,
        order: HomeBrowseOrder = _homeState.value.browseOrder,
    ) {
        val current = _homeState.value
        if (current.browseGenre == genre && current.browseOrder == order &&
            current.selectedCategoryId == CATEGORY_BROWSE
        ) return
        _homeState.update {
            it.copy(
                selectedCategoryId = CATEGORY_BROWSE,
                browseGenre = genre,
                browseOrder = order,
            )
        }
        ensureCategoryLoaded(CATEGORY_BROWSE, force = false, clearContent = false)
    }

    fun selectDiscoverMode(mode: HomeDiscoverMode) {
        val current = _homeState.value
        val alreadyHere = current.selectedCategoryId == CATEGORY_DISCOVER && current.discoverMode == mode
        if (alreadyHere) {
            ensureCategoryLoaded(CATEGORY_DISCOVER)
            return
        }
        _homeState.update {
            it.copy(
                selectedCategoryId = CATEGORY_DISCOVER,
                discoverMode = mode,
            )
        }
        ensureCategoryLoaded(CATEGORY_DISCOVER, force = false, clearContent = false)
    }

    /** Explicit retry or pull-to-refresh for the currently selected category. */
    fun refreshSelectedHomeCategory(isUserPull: Boolean = false) {
        val selected = _homeState.value.selectedCategoryId ?: return
        ensureCategoryLoaded(selected, force = true, isUserPull = isUserPull)
    }

    /** 加载当前可分页栏目的下一页。 */
    fun loadMoreSelectedCategory() {
        val snapshot = _homeState.value
        val categoryId = snapshot.selectedCategoryId ?: return
        if (!supportsPagination(categoryId)) return
        val state = snapshot.states[categoryId] ?: return
        if (state.isLoading || state.isRefreshing || state.isLoadingMore || !state.hasMore) return

        val queryKey = resolveBackendCategoryKey(categoryId, snapshot)
        val nextPage = (state.loadedPage.coerceAtLeast(1)) + 1
        val loadKey = "$categoryId|$queryKey|$nextPage"
        if (!activeLoadMoreKeys.add(loadKey)) return

        val promoteMeta = if (isPromoteCategory(categoryId)) {
            snapshot.categories.firstOrNull { it.id == categoryId }?.promoteMeta
        } else {
            null
        }
        if (isPromoteCategory(categoryId) && promoteMeta == null) return

        val topologyAtStart = homeTopologyGeneration
        updateCategoryState(categoryId, state.copy(isLoadingMore = true))
        viewModelScope.launch {
            try {
                val result = if (promoteMeta != null) {
                    comicRepository.getPromoteSectionPage(
                        section = promoteMeta,
                        page = nextPage,
                    )
                } else {
                    comicRepository.getEmbeddedHomeCategoryPage(
                        categoryId = queryKey,
                        page = nextPage,
                        forceRefresh = false,
                    )
                }
                ensureActive()
                if (topologyAtStart != homeTopologyGeneration) return@launch
                if (resolveBackendCategoryKey(categoryId, _homeState.value) != queryKey) return@launch

                val latest = _homeState.value.states[categoryId] ?: return@launch
                when (result) {
                    is NetWorkResult.Error -> {
                        updateCategoryState(categoryId, latest.copy(isLoadingMore = false))
                    }

                    is NetWorkResult.Success -> {
                        val existingIds = latest.content.mapTo(HashSet()) { it.id }
                        val newItems = result.data.filter { existingIds.add(it.id) }
                        val hasMore = result.data.size >= MIN_PAGE_SIZE_FOR_MORE && newItems.isNotEmpty()
                        val updated = latest.copy(
                            content = latest.content + newItems,
                            isLoadingMore = false,
                            hasMore = hasMore,
                            loadedPage = if (newItems.isNotEmpty()) nextPage else latest.loadedPage,
                        )
                        homeCategoryCache[queryKey] = updated
                        updateCategoryState(categoryId, updated)
                    }
                }
            } finally {
                activeLoadMoreKeys.remove(loadKey)
            }
        }
    }

    private fun supportsPagination(categoryId: String): Boolean =
        isPromoteCategory(categoryId) || categoryId in setOf(
            CATEGORY_LATEST,
            CATEGORY_RANKING,
            CATEGORY_BROWSE,
        )

    internal fun resolveBackendCategoryKey(
        categoryId: String,
        snapshot: HomeUIState = _homeState.value,
    ): String = when (categoryId) {
        CATEGORY_RANKING -> snapshot.rankingBoard.backendCategoryId
        CATEGORY_BROWSE -> "builtin_cat:${snapshot.browseGenre.key}:${snapshot.browseOrder.key}"
        CATEGORY_DISCOVER -> when (snapshot.discoverMode) {
            HomeDiscoverMode.FOR_YOU -> "builtin_for_you"
            HomeDiscoverMode.RANDOM -> CATEGORY_RANDOM
        }

        else -> categoryId
    }

    private fun ensureCategoryLoaded(
        categoryId: String,
        force: Boolean = false,
        isUserPull: Boolean = false,
        clearContent: Boolean = false,
    ) {
        val snapshot = _homeState.value
        val state = snapshot.states[categoryId]
        val active = activeCategoryLoads[categoryId]
        if (!force && active?.topologyGeneration == homeTopologyGeneration) return
        if (!force && hydrateCategory(categoryId)) return

        if (isPromoteCategory(categoryId)) {
            loadPromoteSections(
                force = force,
                loadingCategoryId = categoryId,
                isUserPull = isUserPull,
            )
            return
        }

        val queryKey = resolveBackendCategoryKey(categoryId, snapshot)
        if (!force && !isUserPull) {
            homeCategoryCache[queryKey]?.let { cachedState ->
                updateCategoryState(categoryId, cachedState)
                return
            }
        }

        val token = newHomeRequestToken(categoryId)
        activeCategoryLoads[categoryId] = token
        val keepExistingContent = !clearContent && state != null && state.content.isNotEmpty()
        updateCategoryState(
            categoryId,
            (state ?: HomeCategoryLoadState()).copy(
                content = if (keepExistingContent) state.content else emptyList(),
                isLoading = !isUserPull || !keepExistingContent,
                isRefreshing = isUserPull,
                isLoadingMore = false,
                isError = false,
                errorMsg = null,
            )
        )
        viewModelScope.launch {
            try {
                if (!isCurrentHomeRequest(token, requireCategory = true)) return@launch
                if (categoryId == CATEGORY_DISCOVER && snapshot.discoverMode == HomeDiscoverMode.FOR_YOU) {
                    loadForYouCategory(token, categoryId, forceRefresh = force || isUserPull)
                    return@launch
                }

                val forceNetwork = force || isUserPull
                val result = if (forceNetwork) {
                    comicRepository.getEmbeddedHomeCategoryPage(
                        categoryId = queryKey,
                        page = 1,
                        forceRefresh = true,
                    )
                } else {
                    comicRepository.getEmbeddedHomeCategory(queryKey)
                }
                ensureActive()
                if (!isCurrentHomeRequest(token, requireCategory = true)) return@launch

                when (result) {
                    is NetWorkResult.Error -> {
                        val current = _homeState.value.states[categoryId] ?: HomeCategoryLoadState()
                        updateCategoryState(
                            categoryId,
                            current.copy(
                                isLoading = false,
                                isRefreshing = false,
                                isError = true,
                                errorMsg = result.message,
                            )
                        )
                    }

                    is NetWorkResult.Success -> {
                        val canPage = supportsPagination(categoryId) &&
                            result.data.size >= MIN_PAGE_SIZE_FOR_MORE
                        val loadedState = HomeCategoryLoadState(
                            content = result.data,
                            hasMore = canPage,
                            loadedPage = 1,
                            subtitleHint = if (queryKey == CATEGORY_RANDOM) {
                                "下拉刷新换一批随机推荐"
                            } else {
                                null
                            },
                        )
                        homeCategoryCache[queryKey] = loadedState
                        updateCategoryState(categoryId, loadedState)
                    }
                }
            } finally {
                if (activeCategoryLoads[categoryId] == token) {
                    activeCategoryLoads.remove(categoryId)
                }
            }
        }.also(startupHome::track)
    }

    /** 本地兴趣标签驱动的「猜你喜欢」：无外部推荐接口时基于本地收藏高频标签抽样，无收藏则回退随机推荐。 */
    private suspend fun loadForYouCategory(
        token: HomeRequestToken,
        categoryId: String,
        forceRefresh: Boolean,
    ) {
        val profile = runCatching { personalProfileProvider?.invoke() }.getOrNull()
        val pickedTag = profile?.let { pickPersonalizedRecommendTag(it.tagCounts) }
        val favoritedIds = profile?.favoritedComicIds.orEmpty()

        var comics: List<Comic> = emptyList()
        var hint: String? = null
        var lastError: String? = null

        if (pickedTag != null) {
            val randomPage = Random.nextInt(1, 5)
            val order = if (Random.nextBoolean()) {
                ComicSearchOrderFilter.MOST_LIKE_COUNT
            } else {
                ComicSearchOrderFilter.NEWEST
            }
            when (val searchResult = comicRepository.getComicList(randomPage, order, pickedTag)) {
                is NetWorkResult.Success -> {
                    val filtered = searchResult.data.items.filterNot { it.id in favoritedIds }
                    comics = filtered.ifEmpty { searchResult.data.items }
                    if (comics.isNotEmpty()) {
                        hint = "基于你的收藏偏好 · #$pickedTag · 下拉换一批"
                    }
                }

                is NetWorkResult.Error -> {
                    lastError = searchResult.message
                }
            }
        }

        if (comics.isEmpty()) {
            when (
                val fallback = comicRepository.getEmbeddedHomeCategoryPage(
                    categoryId = CATEGORY_RANDOM,
                    page = 1,
                    forceRefresh = forceRefresh,
                )
            ) {
                is NetWorkResult.Success -> {
                    comics = fallback.data.filterNot { it.id in favoritedIds }.ifEmpty { fallback.data }
                    hint = if (pickedTag == null) {
                        "收藏更多漫画后推荐更准 · 下拉换一批"
                    } else {
                        "随机精选推荐 · 下拉换一批"
                    }
                }

                is NetWorkResult.Error -> {
                    lastError = fallback.message
                }
            }
        }

        currentCoroutineContext().ensureActive()
        if (!isCurrentHomeRequest(token, requireCategory = true)) return

        if (comics.isNotEmpty()) {
            val loadedState = HomeCategoryLoadState(
                content = comics,
                hasMore = false,
                loadedPage = 1,
                subtitleHint = hint,
            )
            homeCategoryCache["builtin_for_you"] = loadedState
            updateCategoryState(categoryId, loadedState)
        } else {
            val current = _homeState.value.states[categoryId] ?: HomeCategoryLoadState()
            updateCategoryState(
                categoryId,
                current.copy(
                    isLoading = false,
                    isRefreshing = false,
                    isError = true,
                    errorMsg = lastError ?: "暂无推荐内容",
                )
            )
        }
    }

    private fun loadPromoteSections(
        force: Boolean = false,
        loadingCategoryId: String? = null,
        isUserPull: Boolean = false,
    ) {
        val active = activeCategoryLoads[PROMOTE_LOAD_KEY]
        if (!force && active?.topologyGeneration == homeTopologyGeneration) return
        promoteRetryJob?.cancel()
        promoteRetryJob = null

        val token = newHomeRequestToken(PROMOTE_LOAD_KEY)
        activeCategoryLoads[PROMOTE_LOAD_KEY] = token
        loadingCategoryId?.let { categoryId ->
            val current = _homeState.value.states[categoryId] ?: HomeCategoryLoadState()
            updateCategoryState(
                categoryId,
                current.copy(
                    isLoading = !isUserPull || current.content.isEmpty(),
                    isRefreshing = isUserPull,
                    isError = false,
                    errorMsg = null,
                ),
            )
        }
        viewModelScope.launch {
            try {
                if (!isCurrentHomeRequest(token)) return@launch
                val result = if (force || isUserPull) {
                    comicRepository.getNetworkHomePage(forceRefresh = true)
                } else {
                    comicRepository.getNetworkHomePage()
                }
                ensureActive()
                if (!isCurrentHomeRequest(token)) return@launch
                when (result) {
                    is NetWorkResult.Success -> {
                        val hasContent = result.data.isNotEmpty()
                        promoteRetryNeeded = !hasContent
                        if (hasContent) {
                            networkHomeCache = result.data
                            promoteRetryAttempt = 0
                            applyPromoteHome(result.data, clearRefreshing = true)
                        } else {
                            val cached = networkHomeCache
                            if (cached != null) {
                                applyPromoteHome(cached, clearRefreshing = true)
                            } else {
                                applyEmbeddedHome()
                            }
                        }
                    }

                    is NetWorkResult.Error -> {
                        promoteRetryNeeded = true
                        when {
                            loadingCategoryId != null -> {
                                val current = _homeState.value.states[loadingCategoryId]
                                    ?: HomeCategoryLoadState()
                                updateCategoryState(
                                    loadingCategoryId,
                                    current.copy(
                                        isLoading = false,
                                        isRefreshing = false,
                                        isError = true,
                                        errorMsg = result.message,
                                    ),
                                )
                            }

                            else -> applyEmbeddedHome()
                        }
                    }
                }
            } finally {
                if (activeCategoryLoads[PROMOTE_LOAD_KEY] == token) {
                    activeCategoryLoads.remove(PROMOTE_LOAD_KEY)
                    schedulePromoteRetry()
                }
            }
        }.also(startupHome::track)
    }

    private fun applyPromoteHome(
        categories: List<HomeComicSwiperItem>,
        clearRefreshing: Boolean = false,
    ) {
        val promoteSections = categories.filter { it.list.isNotEmpty() }
        if (promoteSections.isEmpty()) {
            applyEmbeddedHome()
            return
        }
        if (clearRefreshing) {
            homeCategoryCache.keys.removeAll { it.startsWith(NETWORK_CATEGORY_PREFIX) }
        }
        val networkInfos = swapFirstTwoHomePages(promoteSections).map { item ->
            HomeCategoryInfo(
                id = networkCategoryId(item.id),
                title = item.title,
                content = item.list,
                promoteMeta = item,
            )
        }
        val allInfos = networkInfos + EMBEDDED_CATEGORIES
        val validIds = allInfos.mapTo(mutableSetOf()) { it.id }
        val currentSnapshot = _homeState.value
        val newStates = currentSnapshot.states
            .filterKeys { it in validIds }
            .toMutableMap()
        EMBEDDED_CATEGORIES.forEach { info ->
            val key = resolveBackendCategoryKey(info.id, currentSnapshot)
            homeCategoryCache[key]?.let { cached ->
                newStates[info.id] = cached
            }
        }
        val selected = currentSnapshot.selectedCategoryId
            ?.takeIf { it in validIds }
            ?: networkInfos.first().id
        if (allInfos.any { it.id.startsWith(NETWORK_CATEGORY_PREFIX) }) {
            allInfos.firstOrNull { it.id == selected && it.content.isNotEmpty() }
                ?.let { info ->
                    val existing = newStates[info.id]
                    val keepPaginated = !clearRefreshing && existing != null &&
                        existing.loadedPage > 1 && existing.content.size > info.content.size
                    val canPage = info.promoteMeta != null && info.content.size >= MIN_PAGE_SIZE_FOR_MORE
                    val resolved = if (keepPaginated) {
                        existing
                    } else {
                        existing?.copy(
                            content = info.content,
                            isLoading = false,
                            isRefreshing = if (clearRefreshing) false else existing.isRefreshing,
                            isLoadingMore = false,
                            hasMore = canPage,
                            loadedPage = 1,
                            isError = false,
                            errorMsg = null,
                        ) ?: HomeCategoryLoadState(
                            content = info.content,
                            hasMore = canPage,
                            loadedPage = 1,
                        )
                    }
                    newStates[info.id] = resolved
                    homeCategoryCache[info.id] = resolved
                }
        }
        _homeState.value = currentSnapshot.copy(
            categories = allInfos,
            selectedCategoryId = selected,
            states = newStates,
        )
    }

    private fun applyEmbeddedHome() {
        val validIds = EMBEDDED_CATEGORIES.mapTo(mutableSetOf()) { it.id }
        val currentSnapshot = _homeState.value
        val states = currentSnapshot.states
            .filterKeys { it in validIds }
            .toMutableMap()
        EMBEDDED_CATEGORIES.forEach { info ->
            val key = resolveBackendCategoryKey(info.id, currentSnapshot)
            homeCategoryCache[key]?.let { cached ->
                states[info.id] = cached
            }
        }
        val selected = currentSnapshot.selectedCategoryId
            ?.takeIf { it in validIds }
            ?: EMBEDDED_CATEGORIES.first().id
        _homeState.value = currentSnapshot.copy(
            categories = EMBEDDED_CATEGORIES,
            selectedCategoryId = selected,
            states = states,
        )
        ensureCategoryLoaded(selected)
    }

    private fun hydrateCategory(categoryId: String): Boolean {
        val snapshot = _homeState.value
        val key = resolveBackendCategoryKey(categoryId, snapshot)
        val cachedState = homeCategoryCache[key]
        if (cachedState != null && cachedState.content.isNotEmpty()) {
            updateCategoryState(categoryId, cachedState)
            return true
        }
        val promoteInfo = snapshot.categories.firstOrNull { it.id == categoryId }
        val promoteContent = promoteInfo?.content
        if (promoteContent.isNullOrEmpty()) return false
        val canPage = promoteInfo.promoteMeta != null && promoteContent.size >= MIN_PAGE_SIZE_FOR_MORE
        val initialState = HomeCategoryLoadState(
            content = promoteContent,
            hasMore = canPage,
            loadedPage = 1,
        )
        homeCategoryCache[key] = initialState
        updateCategoryState(categoryId, initialState)
        return true
    }

    private fun updateCategoryState(
        categoryId: String,
        loadState: HomeCategoryLoadState,
    ) {
        _homeState.update {
            it.copy(states = it.states + (categoryId to loadState))
        }
    }

    private fun networkCategoryId(rawId: String): String = "$NETWORK_CATEGORY_PREFIX$rawId"

    private fun isPromoteCategory(categoryId: String): Boolean =
        categoryId.startsWith(NETWORK_CATEGORY_PREFIX)

    private fun newHomeRequestToken(key: String): HomeRequestToken =
        HomeRequestToken(
            topologyGeneration = homeTopologyGeneration,
            requestGeneration = ++homeRequestGeneration,
            key = key,
        )

    private fun isCurrentHomeRequest(
        token: HomeRequestToken,
        requireCategory: Boolean = false,
    ): Boolean =
        token.topologyGeneration == homeTopologyGeneration &&
            activeCategoryLoads[token.key] == token &&
            (!requireCategory || _homeState.value.categories.any { it.id == token.key })
}
