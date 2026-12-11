package com.par9uet.jm.favorites.data

import com.par9uet.jm.core.concurrent.backgroundIoDispatcher
import com.par9uet.jm.core.network.FavoriteSnapshotIncompleteReason
import com.par9uet.jm.core.network.FavoriteTraceScope
import com.par9uet.jm.core.network.NetworkTestTrace
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope

internal data class VerifiedFavoritePages(
    val items: List<FavoriteRemoteItem>,
    val declaredCount: Int,
    val folders: Map<Int, String>,
    val firstPageIds: List<Int>,
    val isIncrementalPrefix: Boolean = false,
)

internal data class FavoritePagePairTail(val page: FavoriteRemotePage?)

internal typealias FavoritePagePairReader = suspend (
    firstPage: Int,
    secondPage: Int,
    acceptFirst: (FavoriteRemotePage) -> Boolean,
) -> FavoritePagePairTail

internal typealias FavoritePageBatchReader = suspend (
    pages: List<Int>,
    acceptPage: (page: Int, response: FavoriteRemotePage) -> Boolean,
) -> Unit

/** The pair shares the caller's session lock. The first page decides whether the second is still needed. */
internal suspend fun readFavoritePagePair(
    readFirst: suspend () -> FavoriteRemotePage,
    readSecond: suspend () -> FavoriteRemotePage,
    acceptFirst: (FavoriteRemotePage) -> Boolean,
): FavoritePagePairTail = supervisorScope {
    val second = async(backgroundIoDispatcher()) { readSecond() }
    if (acceptFirst(readFirst())) {
        FavoritePagePairTail(second.await())
    } else {
        second.cancel()
        FavoritePagePairTail(null)
    }
}

/**
 * Fetches a bounded batch of pages concurrently (modeled on JMComic-Shelf's parallel page fetch)
 * and delivers results strictly in ascending page order, cancelling any remaining requests once
 * [acceptPage] signals completion.
 */
internal suspend fun readFavoritePageBatch(
    pages: List<Int>,
    readPage: suspend (Int) -> FavoriteRemotePage,
    acceptPage: (page: Int, response: FavoriteRemotePage) -> Boolean,
) = supervisorScope {
    val deferred = pages.map { page -> page to async(backgroundIoDispatcher()) { readPage(page) } }
    try {
        for ((index, entry) in deferred.withIndex()) {
            val (page, task) = entry
            val response = task.await()
            if (!acceptPage(page, response)) {
                for (rest in index + 1 until deferred.size) deferred[rest].second.cancel()
                break
            }
        }
    } catch (error: Throwable) {
        deferred.forEach { it.second.cancel() }
        throw error
    }
}

/** Verifies one scope by counting distinct items on the caller's pinned route. */
internal suspend fun readFavoriteSnapshotPages(
    folderId: Int,
    onProgress: (readCount: Int, declaredTotal: Int) -> Unit = { _, _ -> },
    readPagePair: FavoritePagePairReader? = null,
    readPageBatch: FavoritePageBatchReader? = null,
    canEarlyStop: ((scannedItems: List<FavoriteRemoteItem>, declaredTotal: Int) -> Boolean)? = null,
    readPage: suspend (Int) -> FavoriteRemotePage,
): VerifiedFavoritePages {
    val scope = if (folderId == FAVORITE_SCOPE_ALL) FavoriteTraceScope.ALL else FavoriteTraceScope.FOLDER
    val firstFailure = try {
        return readFavoritePages(scope, onProgress, readPage, readPagePair, readPageBatch, canEarlyStop)
    } catch (error: IncompleteFavoriteSnapshotException) {
        if (error.reason !in RESTARTABLE_INCOMPLETE_REASONS) throw error
        error
    }
    return try {
        readFavoritePages(scope, onProgress, readPage, canEarlyStop = canEarlyStop)
    } catch (error: IncompleteFavoriteSnapshotException) {
        // Stage one independently read scan. A union of two scans can include stale items.
        throw error.withPartialItems(error.partialItems.ifEmpty { firstFailure.partialItems })
    }
}

private suspend fun readFavoritePages(
    scope: FavoriteTraceScope,
    onProgress: (readCount: Int, declaredTotal: Int) -> Unit,
    readPage: suspend (Int) -> FavoriteRemotePage,
    readPagePair: FavoritePagePairReader? = null,
    readPageBatch: FavoritePageBatchReader? = null,
    canEarlyStop: ((scannedItems: List<FavoriteRemoteItem>, declaredTotal: Int) -> Boolean)? = null,
): VerifiedFavoritePages {
    val items = linkedMapOf<Int, FavoriteRemoteItem>()
    var expectedTotal: Int? = null
    var folders = emptyMap<Int, String>()
    var firstPageIds = emptyList<Int>()
    var pairCapacity: Int? = null

    fun acceptPage(page: Int, response: FavoriteRemotePage): VerifiedFavoritePages? {
        val declared = expectedTotal ?: response.totalItems.also { expectedTotal = it }
        val countBefore = items.size
        fun incomplete(reason: FavoriteSnapshotIncompleteReason) = IncompleteFavoriteSnapshotException(
            reason = reason,
            page = page,
            expectedTotal = declared,
            reportedTotal = response.totalItems,
            partialItems = items.values.toList(),
        )
        try {
            if (response.totalItems < 0) throw incomplete(FavoriteSnapshotIncompleteReason.INVALID_TOTAL)
            if (declared != response.totalItems) throw incomplete(FavoriteSnapshotIncompleteReason.CHANGING_TOTAL)
            if (page == 1) {
                folders = response.folders
                firstPageIds = response.items.map { it.albumId }.distinct()
                pairCapacity = response.reportedCount?.takeIf { it > 0 }
            }
            for (item in response.items) items.putIfAbsent(item.albumId, item)
            val capacity = pairCapacity
            if (capacity != null &&
                (response.reportedCount != capacity || response.items.size != capacity || items.size - countBefore != capacity)
            ) {
                pairCapacity = null
            }
            onProgress(items.size, declared)
            when {
                items.size == declared -> return VerifiedFavoritePages(
                    items.values.toList(), declared, folders.toMutableMap().apply { putIfAbsent(FAVORITE_SCOPE_ALL, "全部") },
                    firstPageIds,
                )
                items.size > declared -> throw incomplete(FavoriteSnapshotIncompleteReason.TOTAL_EXCEEDED)
                response.items.isEmpty() -> throw incomplete(FavoriteSnapshotIncompleteReason.EMPTY_PAGE)
                items.size == countBefore -> throw incomplete(FavoriteSnapshotIncompleteReason.REPEATED_PAGE)
                canEarlyStop != null && canEarlyStop(items.values.toList(), declared) -> {
                    onProgress(declared, declared)
                    return VerifiedFavoritePages(
                        items.values.toList(),
                        declared,
                        folders.toMutableMap().apply { putIfAbsent(FAVORITE_SCOPE_ALL, "全部") },
                        firstPageIds,
                        isIncrementalPrefix = true,
                    )
                }
                page == MAX_FAVORITE_SNAPSHOT_PAGES -> throw incomplete(FavoriteSnapshotIncompleteReason.PAGE_LIMIT)
            }
        } finally {
            NetworkTestTrace.noteFavoriteSyncDecodedPage(
                scope, page, response.totalItems, response.items.size, items.size - countBefore, response.reportedCount,
            )
        }
        return null
    }

    var page = 1
    while (true) {
        val capacity = pairCapacity
        val declared = expectedTotal
        if (readPageBatch != null && capacity != null && declared != null && page < MAX_FAVORITE_SNAPSHOT_PAGES &&
            items.size.toLong() + capacity < declared
        ) {
            val remainingItems = declared - items.size
            val estimatedPages = ((remainingItems.toLong() + capacity - 1) / capacity).toInt()
            val batchSize = minOf(FAVORITE_PAGE_BATCH_SIZE, estimatedPages, MAX_FAVORITE_SNAPSHOT_PAGES - page + 1)
            if (batchSize >= 2) {
                val batchPages = (page until page + batchSize).toList()
                batchPages.forEach { NetworkTestTrace.noteFavoriteSyncPage(scope, it) }
                var completed: VerifiedFavoritePages? = null
                var acceptedPages = 0
                readPageBatch(batchPages) { p, response ->
                    acceptedPages++
                    completed = acceptPage(p, response)
                    completed == null
                }
                completed?.let { return it }
                page += acceptedPages
                continue
            }
        }
        NetworkTestTrace.noteFavoriteSyncPage(scope, page)
        if (readPagePair != null && capacity != null && declared != null && page < MAX_FAVORITE_SNAPSHOT_PAGES &&
            items.size.toLong() + capacity < declared
        ) {
            var completed: VerifiedFavoritePages? = null
            val tail = readPagePair(page, page + 1) { response ->
                completed = acceptPage(page, response)
                completed == null
            }
            completed?.let { return it }
            page++
            NetworkTestTrace.noteFavoriteSyncPage(scope, page)
            acceptPage(page, checkNotNull(tail.page))?.let { return it }
        } else {
            acceptPage(page, readPage(page))?.let { return it }
        }
        page++
    }
}

internal const val FAVORITE_PAGE_BATCH_SIZE = 4
private const val MAX_FAVORITE_SNAPSHOT_PAGES = 1_000
private val RESTARTABLE_INCOMPLETE_REASONS = setOf(
    FavoriteSnapshotIncompleteReason.CHANGING_TOTAL,
    FavoriteSnapshotIncompleteReason.TOTAL_EXCEEDED,
    FavoriteSnapshotIncompleteReason.EMPTY_PAGE,
    FavoriteSnapshotIncompleteReason.REPEATED_PAGE,
)
