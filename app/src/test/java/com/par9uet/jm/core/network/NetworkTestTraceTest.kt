package com.par9uet.jm.core.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NetworkTestTraceTest {
    @Before
    @After
    fun clear() = NetworkTestTrace.clear()

    @Test
    fun imageTrafficCannotEvictTheLoginFailure() {
        NetworkTestTrace.record(NetworkTestOperation.LOGIN, NetworkTestOutcome.HTTP_ERROR, "api.example", 500)
        repeat(100) {
            NetworkTestTrace.record(NetworkTestOperation.READER_FETCH, NetworkTestOutcome.SUCCESS, "cdn.example", bytes = 500)
        }
        val entries = NetworkTestTrace.events.value
        assertEquals(20, entries.count { it.operation == NetworkTestOperation.READER_FETCH })
        assertEquals(500, entries.single { it.operation == NetworkTestOperation.LOGIN }.httpStatus)
    }

    @Test
    fun traceOnlyAcceptsHostNamesInTheHostField() {
        for (value in listOf("https://api.example/private?token=value", "user@api.example", "127.0.0.1")) {
            NetworkTestTrace.record(NetworkTestOperation.COMMENTS, NetworkTestOutcome.HTTP_ERROR, value)
        }
        assertTrue(NetworkTestTrace.events.value.isNotEmpty())
        NetworkTestTrace.events.value.forEach { assertNull(it.host) }
    }

    @Test
    fun `chapter failures and same-read recovery survive cover traffic and a later clean read`() = runTest {
        val olderEntered = CompletableDeferred<Unit>()
        val finishOlder = CompletableDeferred<Unit>()
        val older = async {
            NetworkTestTrace.trackChapterLoad(outcome = { it }) {
                NetworkTestTrace.record(
                    NetworkTestOperation.CHAPTER, NetworkTestOutcome.EMPTY_CONTENT, "empty.example",
                    chapterEndpoint = ChapterTraceEndpoint.CHAPTER,
                )
                olderEntered.complete(Unit)
                finishOlder.await()
                NetworkTestOutcome.EMPTY_CONTENT
            }
        }
        olderEntered.await()
        NetworkTestTrace.trackChapterLoad(outcome = { it }) {
            withContext(Dispatchers.Default) {
                NetworkTestTrace.record(
                    NetworkTestOperation.CHAPTER, NetworkTestOutcome.HTTP_ERROR, "failed.example", httpStatus = 503,
                    chapterEndpoint = ChapterTraceEndpoint.CHAPTER,
                )
                NetworkTestTrace.record(
                    NetworkTestOperation.CHAPTER, NetworkTestOutcome.SUCCESS, "alternate.example",
                    chapterEndpoint = ChapterTraceEndpoint.COMIC_READ,
                )
            }
            NetworkTestOutcome.SUCCESS
        }
        finishOlder.complete(Unit)
        older.await()
        assertTrue(checkNotNull(NetworkTestTrace.chapterHistory.value.latest).recovered)

        NetworkTestTrace.trackChapterLoad(outcome = { it }) { NetworkTestOutcome.SUCCESS }
        NetworkTestTrace.record(
            NetworkTestOperation.READER_FETCH, NetworkTestOutcome.SUCCESS, "image.example", durationMs = 2_000, ttfbMs = 600,
        )
        repeat(30) {
            NetworkTestTrace.record(NetworkTestOperation.COVER_FETCH, NetworkTestOutcome.SUCCESS, "cover.example")
            NetworkTestTrace.record(NetworkTestOperation.READER_FETCH, NetworkTestOutcome.SUCCESS, "image.example", durationMs = 40, ttfbMs = 20)
        }
        NetworkTestTrace.clear()

        val history = NetworkTestTrace.chapterHistory.value
        assertEquals(emptyList<NetworkTestEvent>(), history.latest?.attempts)
        assertEquals("empty.example", history.lastFailure?.attempts?.single()?.host)
        assertEquals(503, history.lastRecovery?.attempts?.last()?.httpStatus)
        assertEquals(ChapterTraceEndpoint.COMIC_READ, history.lastRecovery?.attempts?.first()?.chapterEndpoint)
        assertEquals(2_000L, history.slowImage?.durationMs)
        assertEquals(600L, history.slowImage?.ttfbMs)
    }

    @Test
    fun `sync summary retains routed page across context switches event clearing and later diagnostic`() = runTest {
        NetworkTestTrace.trackFavoriteSync(FavoriteTraceScope.ALL) {
            withContext(Dispatchers.Default) {
                NetworkTestTrace.noteFavoriteSyncPage(FavoriteTraceScope.FOLDER, 8)
                val operation = NetworkTestTrace.favoriteReadOperation()
                assertEquals(NetworkTestOperation.FAVORITE_SYNC_PAGE, operation)
                NetworkTestTrace.record(
                    operation, NetworkTestOutcome.HTTP_ERROR, "sync.example", httpStatus = 503,
                    favoritePage = 8, favoriteScope = FavoriteTraceScope.FOLDER,
                )
            }
            NetWorkResult.Error("synthetic", kind = NetworkErrorKind.Server)
        }
        val before = checkNotNull(NetworkTestTrace.favoriteSyncHistory.value.latest)
        assertEquals(FavoriteSyncTraceStatus.FAILED, before.status)
        assertEquals(FavoriteTraceScope.ALL, before.scope)
        assertEquals(8, before.currentPage)
        assertEquals(503, before.lastPageFailure?.httpStatus)
        assertEquals("sync.example", before.lastPageAttempt?.host)

        NetworkTestTrace.clear()
        NetworkTestTrace.withFavoriteReadOnlyCheck {
            val operation = NetworkTestTrace.favoriteReadOperation()
            assertEquals(NetworkTestOperation.FAVORITES_CHECK, operation)
            NetworkTestTrace.record(operation, NetworkTestOutcome.HTTP_ERROR, "check.example", httpStatus = 500)
        }
        assertEquals(NetworkTestOperation.FAVORITES, NetworkTestTrace.favoriteReadOperation())
        assertEquals(before, NetworkTestTrace.favoriteSyncHistory.value.latest)
        assertEquals(500, NetworkTestTrace.events.value.single().httpStatus)
    }

    @Test
    fun `summary distinguishes session missing before send from session rejected`() = runTest {
        for (sent in listOf(false, true)) {
            NetworkTestTrace.trackFavoriteSync(FavoriteTraceScope.FOLDER) {
                NetworkTestTrace.noteFavoriteSyncPage(FavoriteTraceScope.FOLDER, 1)
                NetWorkResult.Error(
                    message = "synthetic",
                    kind = NetworkErrorKind.Authentication,
                    cause = RoutedSessionRequiredException("api.example", requestSent = sent, replayAllowed = false),
                )
            }
            val summary = checkNotNull(NetworkTestTrace.favoriteSyncHistory.value.latest)
            assertEquals(
                if (sent) FavoriteSyncTraceStatus.AUTH_REJECTED else FavoriteSyncTraceStatus.AUTH_SKIPPED,
                summary.status,
            )
            assertEquals("api.example", summary.rejectedHost)
            assertNull(summary.lastPageAttempt)
        }
    }

    @Test
    fun `verified snapshot counts survive separately from a later filtered list sample`() = runTest {
        NetworkTestTrace.trackFavoriteSync(FavoriteTraceScope.FOLDER) {
            NetworkTestTrace.noteFavoriteSnapshotVerified(remoteTotal = 42, readItems = 42)
            withContext(Dispatchers.Default) {
                NetworkTestTrace.noteFavoriteSnapshotReconciled(localInScope = 39, localAll = 51)
            }
            NetWorkResult.Success(Unit)
        }
        NetworkTestTrace.noteFavoriteListCounts(visible = 0, localAll = 51)
        NetworkTestTrace.clear()

        assertEquals(FavoriteSnapshotTraceCounts(42, 42, 39, 51), NetworkTestTrace.favoriteSyncHistory.value.latest?.snapshotCounts)
        assertEquals(0, NetworkTestTrace.favoriteListCounts.value?.visible)
        assertEquals(51, NetworkTestTrace.favoriteListCounts.value?.localAll)
    }

    @Test
    fun `subsequent local auth suppression does not erase the prior paging failure`() = runTest {
        NetworkTestTrace.trackFavoriteSync(FavoriteTraceScope.ALL) {
            NetworkTestTrace.noteFavoriteSyncDecodedPage(FavoriteTraceScope.ALL, 1, 44, 20, 20)
            NetworkTestTrace.record(
                NetworkTestOperation.FAVORITE_SYNC_PAGE, NetworkTestOutcome.HTTP_ERROR, "read.example",
                httpStatus = 500, favoritePage = 2, favoriteScope = FavoriteTraceScope.ALL,
            )
            NetWorkResult.Error("synthetic", kind = NetworkErrorKind.Server)
        }
        val first = checkNotNull(NetworkTestTrace.favoriteSyncHistory.value.latest)
        NetworkTestTrace.trackFavoriteSync(FavoriteTraceScope.ALL) {
            NetworkTestTrace.record(NetworkTestOperation.SESSION, NetworkTestOutcome.SESSION_BACKOFF, "read.example")
            NetWorkResult.Error("synthetic", kind = NetworkErrorKind.Authentication)
        }
        NetworkTestTrace.clear()

        val history = NetworkTestTrace.favoriteSyncHistory.value
        assertEquals(NetworkTestOutcome.SESSION_BACKOFF, history.latest?.lastAuthStatus?.outcome)
        assertEquals(first, history.completedFailures[1])
        assertEquals(500, first.lastPageFailure?.httpStatus)
        assertEquals(listOf(FavoriteDecodedPageTrace(FavoriteTraceScope.ALL, 1, 44, 20, 20)), first.decodedPages)
    }

    @Test
    fun `requested scope first page transport evidence survives long pagination and event clearing`() = runTest {
        val cache = FavoriteHttpCacheTrace(FavoriteHttpResponseSource.NETWORK, 75, FavoriteUpstreamCacheStatus.HIT)
        NetworkTestTrace.trackFavoriteSync(FavoriteTraceScope.ALL) {
            for (page in 1..25) {
                NetworkTestTrace.record(
                    NetworkTestOperation.FAVORITE_SYNC_PAGE, NetworkTestOutcome.SUCCESS, "read.example",
                    httpStatus = 200, favoritePage = page, favoriteScope = FavoriteTraceScope.ALL, favoriteHttpCache = cache,
                )
            }
            NetworkTestTrace.record(
                NetworkTestOperation.FAVORITE_SYNC_PAGE, NetworkTestOutcome.SUCCESS, "read.example",
                httpStatus = 200, favoritePage = 1, favoriteScope = FavoriteTraceScope.FOLDER, favoriteHttpCache = cache,
            )
            NetWorkResult.Success(Unit)
        }
        NetworkTestTrace.clear()

        val summary = checkNotNull(NetworkTestTrace.favoriteSyncHistory.value.latest)
        assertEquals(FavoriteTraceScope.FOLDER, summary.lastPageAttempt?.favoriteScope)
        val firstPage = summary.firstPageResponses.single()
        assertEquals(FavoriteTraceScope.ALL, firstPage.favoriteScope)
        assertEquals(1, firstPage.favoritePage)
        assertEquals(cache, firstPage.favoriteHttpCache)
    }

    @Test
    fun `late failure keeps evidence while the latest sync remains unchanged`() = runTest {
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val older = async {
            NetworkTestTrace.trackFavoriteSync(FavoriteTraceScope.ALL) {
                entered.complete(Unit)
                finish.await()
                NetworkTestTrace.noteFavoriteSyncDecodedPage(FavoriteTraceScope.ALL, 2, 44, 1, 0)
                NetWorkResult.Error("synthetic", kind = NetworkErrorKind.Parsing)
            }
        }
        entered.await()
        NetworkTestTrace.trackFavoriteSync(FavoriteTraceScope.FOLDER) { NetWorkResult.Success(Unit) }
        finish.complete(Unit)
        older.await()

        val history = NetworkTestTrace.favoriteSyncHistory.value
        assertEquals(FavoriteTraceScope.FOLDER, history.latest?.scope)
        assertEquals(FavoriteSyncTraceStatus.SUCCESS, history.latest?.status)
        assertEquals(FavoriteDecodedPageTrace(FavoriteTraceScope.ALL, 2, 44, 1, 0), history.completedFailures.first().decodedPages.single())
    }
}
