package com.par9uet.jm.core.network

import com.par9uet.jm.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

internal enum class NetworkTestOperation {
    API, PROBE, LOGIN, SESSION, FAVORITES, FAVORITES_CHECK, FAVORITE_SYNC, FAVORITE_SYNC_PAGE,
    FAVORITE_COMPARE_PAGE, FAVORITE_MEMBERSHIP_CHECK,
    COMMENTS, ALBUM, TRACKING, CHAPTER, COVER_FETCH, COVER_NETWORK, COVER_DECODE, COVER_DISPLAY,
    READER_FETCH, READER_DECODE, READER_FIRST_PAGE,
}

internal enum class NetworkTestOutcome {
    SUCCESS, HTTP_ERROR, BUSINESS_ERROR, INVALID_RESPONSE, ENDPOINT_UNAVAILABLE, DNS_ERROR,
    TLS_ERROR, TIMEOUT, TRANSPORT_ERROR, NO_ROUTE, SESSION_MISSING, SESSION_REJECTED, SESSION_RESTORED, SESSION_BACKOFF,
    MEMORY_CACHE, DISK_CACHE, CANCELLED, EMPTY_CONTENT, RETRY, SNAPSHOT_RESTART, INCOMPLETE_SNAPSHOT,
    COOLDOWN, COOLDOWN_PROBE,
}

internal enum class FavoriteTraceScope { ALL, FOLDER }

internal enum class ChapterTraceEndpoint { CHAPTER, COMIC_READ, CHAPTER_TEMPLATE }

internal enum class FavoriteRefreshRecheck {
    UNCHANGED, CHANGED, UNAVAILABLE, FOLLOW_UP_UNCHANGED, FOLLOW_UP_CHANGED, FOLLOW_UP_UNAVAILABLE, FOLLOW_UP_SUPERSEDED,
    CORROBORATED, CONFLICTING,
}

internal enum class FavoriteHttpResponseSource { NETWORK, LOCAL_CACHE, REVALIDATED_LOCAL_CACHE, UNKNOWN }

internal enum class FavoriteUpstreamCacheStatus { HIT, MISS, REVALIDATED, STALE, UPDATING, BYPASS, DYNAMIC, EXPIRED }

internal data class FavoriteHttpCacheTrace(
    val source: FavoriteHttpResponseSource,
    val ageSeconds: Long?,
    val upstreamStatus: FavoriteUpstreamCacheStatus?,
)

internal enum class FavoriteSnapshotIncompleteReason {
    INVALID_TOTAL, CHANGING_TOTAL, TOTAL_EXCEEDED, EMPTY_PAGE, REPEATED_PAGE, PAGE_LIMIT, UNKNOWN_FOLDER_ITEMS,
}

internal enum class FavoriteSyncTraceStatus {
    RUNNING, SUCCESS, FAILED, AUTH_REQUIRED, AUTH_SKIPPED, AUTH_REJECTED, INCOMPLETE, UNCONFIRMED, CANCELLED,
}

internal data class NetworkTestEvent(
    val operation: NetworkTestOperation,
    val outcome: NetworkTestOutcome,
    val host: String?,
    val httpStatus: Int?,
    val businessCode: Int?,
    val durationMs: Long?,
    val ttfbMs: Long?,
    val atMillis: Long,
    val attempt: Int?,
    val bytes: Long?,
    val favoritePage: Int? = null,
    val favoriteScope: FavoriteTraceScope? = null,
    val queueMs: Long? = null,
    val downloadMs: Long? = null,
    val favoriteHttpCache: FavoriteHttpCacheTrace? = null,
    val chapterEndpoint: ChapterTraceEndpoint? = null,
)

internal data class ChapterTraceSummary(
    val startedAtMillis: Long,
    val outcome: NetworkTestOutcome? = null,
    val durationMs: Long? = null,
    val attempts: List<NetworkTestEvent> = emptyList(),
) {
    val recovered: Boolean
        get() = outcome == NetworkTestOutcome.SUCCESS && attempts.any { it.outcome.isChapterFailure() }
}

internal data class ChapterTraceHistory(
    val latest: ChapterTraceSummary? = null,
    val lastFailure: ChapterTraceSummary? = null,
    val lastRecovery: ChapterTraceSummary? = null,
    val slowImage: NetworkTestEvent? = null,
) {
    val hasResults: Boolean get() = latest != null || slowImage != null
}

internal data class FavoriteSyncTraceSummary(
    val scope: FavoriteTraceScope,
    val startedAtMillis: Long,
    val status: FavoriteSyncTraceStatus = FavoriteSyncTraceStatus.RUNNING,
    val durationMs: Long? = null,
    val currentPage: Int? = null,
    val currentScope: FavoriteTraceScope? = null,
    val lastPageAttempt: NetworkTestEvent? = null,
    val lastPageFailure: NetworkTestEvent? = null,
    val lastAuthStatus: NetworkTestEvent? = null,
    val rejectedHost: String? = null,
    val snapshotCounts: FavoriteSnapshotTraceCounts = FavoriteSnapshotTraceCounts(),
    val decodedPages: List<FavoriteDecodedPageTrace> = emptyList(),
    val incompleteReason: FavoriteSnapshotIncompleteReason? = null,
    val refreshRecheck: FavoriteRefreshRecheck? = null,
    val firstPageResponses: List<NetworkTestEvent> = emptyList(),
)

internal data class FavoriteDecodedPageTrace(
    val scope: FavoriteTraceScope,
    val page: Int,
    val declaredTotal: Int?,
    val decodedCount: Int,
    val acceptedCount: Int,
    val reportedCount: Int? = null,
)

internal data class FavoriteSyncTraceHistory(
    val latest: FavoriteSyncTraceSummary? = null,
    val completedFailures: List<FavoriteSyncTraceSummary> = emptyList(),
)

internal data class FavoriteSnapshotTraceCounts(
    val remoteTotal: Int? = null,
    val readItems: Int? = null,
    val localInScope: Int? = null,
    val localAll: Int? = null,
    val added: Int? = null,
    val removed: Int? = null,
)

internal data class FavoriteListTraceCounts(val visible: Int, val localAll: Int, val atMillis: Long)

/** Debug-only, in-memory diagnostics. Callers supply only enums, public hosts and measurements. */
internal object NetworkTestTrace {
    private const val MAX_PER_OPERATION = 20
    private const val MAX_SYNC_FAILURES = 3
    private const val MAX_DECODED_PAGES = 8
    private const val MAX_FAVORITE_FIRST_PAGE_RESPONSES = 4
    private const val MAX_CHAPTER_ATTEMPTS = 8
    private const val SLOW_READER_IMAGE_MS = 1_000L
    private val dnsName = Regex("[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?")
    private val _events = MutableStateFlow<List<NetworkTestEvent>>(emptyList())
    val events = _events.asStateFlow()
    private val _favoriteSyncHistory = MutableStateFlow(FavoriteSyncTraceHistory())
    val favoriteSyncHistory = _favoriteSyncHistory.asStateFlow()
    private val _favoriteListCounts = MutableStateFlow<FavoriteListTraceCounts?>(null)
    val favoriteListCounts = _favoriteListCounts.asStateFlow()
    private val _chapterHistory = MutableStateFlow(ChapterTraceHistory())
    val chapterHistory = _chapterHistory.asStateFlow()
    private val chapterLock = Any()
    private val chapter = ThreadLocal<ChapterRun>()
    private var latestChapter: ChapterRun? = null
    private val favoriteSyncLock = Any()
    private val favoriteSync = ThreadLocal<FavoriteSyncRun>()
    private val favoriteCheck = ThreadLocal<Boolean>()
    private var latestFavoriteSync: FavoriteSyncRun? = null

    private class FavoriteSyncRun(var summary: FavoriteSyncTraceSummary)
    private class ChapterRun(var summary: ChapterTraceSummary)

    suspend fun <T> trackChapterLoad(
        outcome: (T) -> NetworkTestOutcome,
        block: suspend () -> T,
    ): T {
        if (!BuildConfig.DEBUG || chapter.get() != null) return block()
        val trace = ChapterRun(ChapterTraceSummary(System.currentTimeMillis()))
        val startedAt = System.nanoTime()
        synchronized(chapterLock) {
            latestChapter = trace
            _chapterHistory.update { it.copy(latest = trace.summary) }
        }
        fun finish(result: NetworkTestOutcome) = synchronized(chapterLock) {
            val completed = trace.summary.copy(
                outcome = result,
                durationMs = (System.nanoTime() - startedAt) / 1_000_000,
            )
            trace.summary = completed
            _chapterHistory.update {
                it.copy(
                    latest = if (latestChapter === trace) completed else it.latest,
                    lastFailure = if (result.isChapterFailure()) completed else it.lastFailure,
                    lastRecovery = if (completed.recovered) completed else it.lastRecovery,
                )
            }
        }
        return try {
            // Preserve the original exception when leaving the temporary coroutine context.
            withContext(chapter.asContextElement(trace)) { runCatching { block() } }.getOrThrow().also {
                finish(outcome(it))
            }
        } catch (error: CancellationException) {
            finish(NetworkTestOutcome.CANCELLED)
            throw error
        } catch (error: Exception) {
            finish(NetworkTestOutcome.INVALID_RESPONSE)
            throw error
        }
    }

    fun favoriteReadOperation(): NetworkTestOperation = when {
        favoriteCheck.get() == true -> NetworkTestOperation.FAVORITES_CHECK
        favoriteSync.get() != null -> NetworkTestOperation.FAVORITE_SYNC_PAGE
        else -> NetworkTestOperation.FAVORITES
    }

    fun <T> withFavoriteReadOnlyCheck(block: () -> T): T {
        if (!BuildConfig.DEBUG) return block()
        val previous = favoriteCheck.get()
        favoriteCheck.set(true)
        return try {
            block()
        } finally {
            if (previous == null) favoriteCheck.remove() else favoriteCheck.set(previous)
        }
    }

    suspend fun <T> trackFavoriteSync(
        scope: FavoriteTraceScope,
        block: suspend () -> NetWorkResult<T>,
    ): NetWorkResult<T> {
        if (!BuildConfig.DEBUG || favoriteSync.get() != null) return block()
        val trace = FavoriteSyncRun(FavoriteSyncTraceSummary(scope, System.currentTimeMillis()))
        val startedAt = System.nanoTime()
        synchronized(favoriteSyncLock) {
            latestFavoriteSync = trace
            _favoriteSyncHistory.value = _favoriteSyncHistory.value.copy(latest = trace.summary)
        }
        fun finish(status: FavoriteSyncTraceStatus, rejectedHost: String? = null) = synchronized(favoriteSyncLock) {
            val terminal = when {
                status == FavoriteSyncTraceStatus.FAILED && trace.summary.status == FavoriteSyncTraceStatus.INCOMPLETE ->
                    FavoriteSyncTraceStatus.INCOMPLETE
                status == FavoriteSyncTraceStatus.SUCCESS && trace.summary.status == FavoriteSyncTraceStatus.UNCONFIRMED ->
                    FavoriteSyncTraceStatus.UNCONFIRMED
                else -> status
            }
            val completed = trace.summary.copy(
                status = terminal,
                durationMs = (System.nanoTime() - startedAt) / 1_000_000,
                rejectedHost = sanitizedHost(rejectedHost),
            )
            trace.summary = completed
            val history = _favoriteSyncHistory.value
            val failures = if (terminal.isFailure()) {
                (listOf(completed) + history.completedFailures).take(MAX_SYNC_FAILURES)
            } else history.completedFailures
            _favoriteSyncHistory.value = history.copy(
                latest = if (latestFavoriteSync === trace) completed else history.latest,
                completedFailures = failures,
            )
        }
        return try {
            // Carry any explicit cancellation out of the thread-local context before rethrowing.
            withContext(favoriteSync.asContextElement(trace)) { runCatching { block() } }.getOrThrow().also { result ->
                when (result) {
                    is NetWorkResult.Success -> finish(FavoriteSyncTraceStatus.SUCCESS)
                    is NetWorkResult.Error -> {
                        val rejection = result.sessionRouteRejection
                        val status = when {
                            rejection?.requestSent == false -> FavoriteSyncTraceStatus.AUTH_SKIPPED
                            rejection?.requestSent == true -> FavoriteSyncTraceStatus.AUTH_REJECTED
                            result.kind == NetworkErrorKind.Authentication -> FavoriteSyncTraceStatus.AUTH_REQUIRED
                            else -> FavoriteSyncTraceStatus.FAILED
                        }
                        finish(status, rejection?.host)
                    }
                }
            }
        } catch (error: CancellationException) {
            finish(FavoriteSyncTraceStatus.CANCELLED)
            throw error
        } catch (error: Exception) {
            val status = when (error) {
                is RoutedSessionRequiredException -> if (error.requestSent) {
                    FavoriteSyncTraceStatus.AUTH_REJECTED
                } else FavoriteSyncTraceStatus.AUTH_SKIPPED
                is AuthenticatedSessionRequiredException -> FavoriteSyncTraceStatus.AUTH_REQUIRED
                else -> FavoriteSyncTraceStatus.FAILED
            }
            finish(status, (error as? RoutedSessionRequiredException)?.host)
            throw error
        }
    }

    fun noteFavoriteSyncPage(scope: FavoriteTraceScope, page: Int) {
        if (!BuildConfig.DEBUG || page <= 0) return
        updateFavoriteSync(favoriteSync.get()) { it.copy(currentPage = page, currentScope = scope) }
    }

    fun noteFavoriteSyncDecodedPage(
        scope: FavoriteTraceScope,
        page: Int,
        declaredTotal: Int,
        decodedCount: Int,
        acceptedCount: Int,
        reportedCount: Int? = null,
    ) {
        if (!BuildConfig.DEBUG || page <= 0 || decodedCount < 0 || acceptedCount < 0) return
        val decoded = FavoriteDecodedPageTrace(
            scope, page, declaredTotal.takeIf { it >= 0 }, decodedCount, acceptedCount, reportedCount?.takeIf { it >= 0 },
        )
        updateFavoriteSync(favoriteSync.get()) {
            it.copy(decodedPages = (listOf(decoded) + it.decodedPages).take(MAX_DECODED_PAGES))
        }
    }

    fun noteFavoriteSnapshotVerified(remoteTotal: Int, readItems: Int) {
        if (!BuildConfig.DEBUG || remoteTotal < 0 || readItems < 0) return
        updateFavoriteSync(favoriteSync.get()) {
            it.copy(snapshotCounts = FavoriteSnapshotTraceCounts(remoteTotal = remoteTotal, readItems = readItems))
        }
    }

    fun noteFavoriteSnapshotReconciled(localInScope: Int, localAll: Int? = null) {
        if (!BuildConfig.DEBUG || localInScope < 0) return
        updateFavoriteSync(favoriteSync.get()) {
            it.copy(snapshotCounts = it.snapshotCounts.copy(
                localInScope = localInScope,
                localAll = localAll?.takeIf { count -> count >= 0 },
            ))
        }
    }

    fun noteFavoriteSnapshotChanges(added: Int, removed: Int) {
        if (!BuildConfig.DEBUG || added < 0 || removed < 0) return
        updateFavoriteSync(favoriteSync.get()) {
            it.copy(snapshotCounts = it.snapshotCounts.copy(added = added, removed = removed))
        }
    }

    fun noteFavoriteRefreshRecheck(outcome: FavoriteRefreshRecheck) {
        if (!BuildConfig.DEBUG) return
        updateFavoriteSync(favoriteSync.get()) { it.copy(refreshRecheck = outcome) }
    }

    fun noteFavoriteSyncUnconfirmed() {
        if (!BuildConfig.DEBUG) return
        updateFavoriteSync(favoriteSync.get()) { it.copy(status = FavoriteSyncTraceStatus.UNCONFIRMED) }
    }

    fun noteFavoriteListCounts(visible: Int, localAll: Int) {
        if (!BuildConfig.DEBUG || visible < 0 || localAll < 0) return
        _favoriteListCounts.update { previous ->
            if (previous != null && previous.visible == visible && previous.localAll == localAll) previous
            else FavoriteListTraceCounts(visible, localAll, System.currentTimeMillis())
        }
    }

    fun record(
        operation: NetworkTestOperation,
        outcome: NetworkTestOutcome,
        host: String? = null,
        httpStatus: Int? = null,
        businessCode: Int? = null,
        durationMs: Long? = null,
        ttfbMs: Long? = null,
        attempt: Int? = null,
        bytes: Long? = null,
        favoritePage: Int? = null,
        favoriteScope: FavoriteTraceScope? = null,
        queueMs: Long? = null,
        downloadMs: Long? = null,
        favoriteIncompleteReason: FavoriteSnapshotIncompleteReason? = null,
        favoriteHttpCache: FavoriteHttpCacheTrace? = null,
        chapterEndpoint: ChapterTraceEndpoint? = null,
    ) {
        if (!BuildConfig.DEBUG) return
        val event = NetworkTestEvent(
            operation, outcome, sanitizedHost(host), httpStatus, businessCode, durationMs, ttfbMs,
            System.currentTimeMillis(), attempt, bytes, favoritePage?.takeIf { it > 0 }, favoriteScope,
            queueMs?.takeIf { it >= 0 }, downloadMs?.takeIf { it >= 0 }, favoriteHttpCache, chapterEndpoint,
        )
        if (operation == NetworkTestOperation.FAVORITE_SYNC_PAGE && outcome != NetworkTestOutcome.COOLDOWN_PROBE) {
            updateFavoriteSync(favoriteSync.get()) {
                val firstPageResponses = if (event.favoritePage == 1 && favoriteScope == it.scope && favoriteHttpCache != null) {
                    (listOf(event) + it.firstPageResponses).take(MAX_FAVORITE_FIRST_PAGE_RESPONSES)
                } else it.firstPageResponses
                it.copy(
                    currentPage = event.favoritePage ?: it.currentPage,
                    currentScope = favoriteScope ?: it.currentScope,
                    lastPageAttempt = event,
                    lastPageFailure = if (outcome == NetworkTestOutcome.SUCCESS) it.lastPageFailure else event,
                    firstPageResponses = firstPageResponses,
                )
            }
        } else if (operation == NetworkTestOperation.SESSION &&
            (outcome == NetworkTestOutcome.SESSION_MISSING || outcome == NetworkTestOutcome.SESSION_REJECTED ||
                outcome == NetworkTestOutcome.SESSION_BACKOFF)
        ) {
            updateFavoriteSync(favoriteSync.get()) { it.copy(lastAuthStatus = event) }
        } else if (operation == NetworkTestOperation.FAVORITE_SYNC && outcome == NetworkTestOutcome.INCOMPLETE_SNAPSHOT) {
            updateFavoriteSync(favoriteSync.get()) {
                it.copy(status = FavoriteSyncTraceStatus.INCOMPLETE, incompleteReason = favoriteIncompleteReason)
            }
        } else if (operation == NetworkTestOperation.CHAPTER) {
            chapter.get()?.let { trace ->
                synchronized(chapterLock) {
                    trace.summary = trace.summary.copy(attempts = (listOf(event) + trace.summary.attempts).take(MAX_CHAPTER_ATTEMPTS))
                    if (latestChapter === trace) _chapterHistory.update { it.copy(latest = trace.summary) }
                }
            }
        } else if (operation == NetworkTestOperation.READER_FETCH && outcome == NetworkTestOutcome.SUCCESS &&
            durationMs != null && durationMs >= SLOW_READER_IMAGE_MS && ttfbMs != null
        ) {
            _chapterHistory.update { it.copy(slowImage = event) }
        }
        _events.update { entries ->
            if (entries.count { it.operation == operation } < MAX_PER_OPERATION) {
                listOf(event) + entries
            } else {
                val oldest = entries.indexOfLast { it.operation == operation }
                listOf(event) + entries.filterIndexed { index, _ -> index != oldest }
            }
        }
    }

    fun clear() {
        _events.value = emptyList()
    }

    private fun updateFavoriteSync(
        trace: FavoriteSyncRun?,
        transform: (FavoriteSyncTraceSummary) -> FavoriteSyncTraceSummary,
    ) {
        if (trace == null) return
        synchronized(favoriteSyncLock) {
            trace.summary = transform(trace.summary)
            if (latestFavoriteSync === trace) {
                _favoriteSyncHistory.value = _favoriteSyncHistory.value.copy(latest = trace.summary)
            }
        }
    }

    private fun FavoriteSyncTraceStatus.isFailure(): Boolean = when (this) {
        FavoriteSyncTraceStatus.RUNNING, FavoriteSyncTraceStatus.CANCELLED, FavoriteSyncTraceStatus.SUCCESS -> false
        else -> true
    }

    private fun sanitizedHost(host: String?): String? = host?.lowercase()?.takeIf {
        it.length <= 253 && '.' in it && dnsName.matches(it) && it.any(Char::isLetter)
    }
}

private fun NetworkTestOutcome.isChapterFailure(): Boolean = when (this) {
    NetworkTestOutcome.SUCCESS, NetworkTestOutcome.CANCELLED, NetworkTestOutcome.COOLDOWN_PROBE,
    NetworkTestOutcome.RETRY -> false
    else -> true
}
