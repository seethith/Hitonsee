package com.par9uet.jm.favorites.usecase

import com.par9uet.jm.favorites.TestFavoriteSession
import com.par9uet.jm.favorites.data.FavoriteLocalSync
import com.par9uet.jm.favorites.data.FavoriteRemotePage
import com.par9uet.jm.favorites.data.FavoriteRemoteQuery
import com.par9uet.jm.core.network.NetWorkResult
import com.par9uet.jm.core.network.FavoriteSnapshotIncompleteReason
import com.par9uet.jm.core.network.NetworkErrorKind
import com.par9uet.jm.core.network.AuthenticatedSessionRequiredException
import io.github.jukomu.jmcomic.api.exception.NetworkException
import io.github.jukomu.jmcomic.api.exception.ParseResponseException
import io.github.jukomu.jmcomic.api.exception.ResponseException
import com.par9uet.jm.favorites.data.FavoriteMetadataPayload
import com.par9uet.jm.favorites.data.FavoriteMembershipEvidence
import com.par9uet.jm.favorites.data.FavoriteRemoteItem
import com.par9uet.jm.favorites.data.FavoriteSyncDelta
import com.par9uet.jm.favorites.data.IncompleteFavoriteSnapshotException
import com.par9uet.jm.favorites.model.FavoriteCloudRefreshBaseline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class SyncFavoritesTest {
    @Test fun `large metadata batches use bounded workers and preserve comic order`() = runTest {
        val active = java.util.concurrent.atomic.AtomicInteger()
        val peak = java.util.concurrent.atomic.AtomicInteger()
        val session = TestFavoriteSession()
        val local = LocalSnapshot()
        val remote = Remote().apply {
            pageHandler = { _, _ -> FavoriteRemotePage(
                (1..1_000).map { FavoriteRemoteItem(it, "item $it") }, mapOf(0 to "全部"), 1_000, 1,
            ) }
            metadataHandler = { id ->
                peak.accumulateAndGet(active.incrementAndGet(), ::maxOf)
                try {
                    kotlinx.coroutines.yield()
                    FavoriteMetadataPayload(id, "item", "", emptyList(), emptyList(), emptyList(), emptyList())
                } finally { active.decrementAndGet() }
            }
        }
        val result = SyncFavorites(remote, local, session) { 0L }.synchronize(session.snapshot())
        assertTrue(result is NetWorkResult.Success)
        assertEquals((1..1_000).toList(), local.appliedMetadata)
        assertTrue(peak.get() in 1..4)
        assertEquals(0, active.get())
    }

    @Test
    fun `network failures explain how to recover`() = runTest {
        val session = TestFavoriteSession()
        val remote = Remote().apply {
            pageHandler = { _, _ -> throw java.net.SocketTimeoutException("timeout") }
        }
        val result = SyncFavorites(remote, LocalSnapshot(), session) { 0L }
            .synchronize(session.snapshot()) as NetWorkResult.Error
        assertTrue(result.message.startsWith("网络连接失败"))
        assertTrue(result.message.contains("连接超时"))
        assertEquals(NetworkErrorKind.Network, result.kind)
    }

    @Test
    fun `force refresh keeps the verified list if detail enrichment fails`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot()
        val remote = Remote().apply {
            metadataHandler = { throw java.net.SocketTimeoutException("timeout") }
        }
        val result = SyncFavorites(remote, local, session) { 0L }
            .synchronize(session.snapshot(), force = true) as NetWorkResult.Success
        assertEquals(0, result.data.metadataFetched)
        assertEquals(listOf(7 to listOf(11)), local.replacements)
        assertTrue(local.markedSuccessful)
    }

    @Test
    fun `a detail response from a different comic cannot update any favorite`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot()
        val remote = Remote().apply {
            metadataHandler = { FavoriteMetadataPayload(99, "unrelated", "", emptyList(), emptyList(), emptyList(), emptyList()) }
        }
        val result = SyncFavorites(remote, local, session) { 0L }.synchronize(session.snapshot(), force = true)
        assertTrue(result is NetWorkResult.Success)
        assertTrue(local.appliedMetadata.isEmpty())
        assertEquals(listOf(7 to listOf(11)), local.replacements)
    }

    @Test
    fun `sync keeps structured SDK failures and their original cause`() = runTest {
        val failures = listOf(
            NetworkException("offline") to NetworkErrorKind.Network,
            AuthenticatedSessionRequiredException() to NetworkErrorKind.Authentication,
            ResponseException("expired", 401) to NetworkErrorKind.Authentication,
            ResponseException("denied", 403) to NetworkErrorKind.Server,
            ResponseException("unavailable", 503) to NetworkErrorKind.Server,
            ParseResponseException("invalid payload") to NetworkErrorKind.Parsing,
            IllegalStateException("local write failed") to NetworkErrorKind.Unknown,
        )
        for ((failure, kind) in failures) {
            val session = TestFavoriteSession()
            val local = LocalSnapshot()
            val remote = Remote().apply { pageHandler = { _, _ -> throw failure } }
            val result = SyncFavorites(remote, local, session) { 0L }
                .synchronize(session.snapshot()) as NetWorkResult.Error
            assertEquals(kind, result.kind)
            // Coroutine stack recovery can add a copy above the original exception.
            assertTrue(generateSequence(result.cause) { it.cause }.any { it === failure })
            assertEquals((failure as? ResponseException)?.errorCode ?: -1, result.code)
            assertFalse(local.markedSuccessful)
        }
    }

    @Test
    fun `SDK wrapped cancellation is not reported as a sync error`() = runTest {
        val session = TestFavoriteSession()
        val cancellation = CancellationException("cancelled")
        val remote = Remote().apply {
            pageHandler = { _, _ -> throw NetworkException("interrupted", cancellation) }
        }
        try {
            SyncFavorites(remote, LocalSnapshot(), session) { 0L }.synchronize(session.snapshot())
            fail("Cancellation must propagate")
        } catch (error: CancellationException) {
            assertSame(cancellation, error)
        }
    }

    private class LocalSnapshot : FavoriteLocalSync {
        override suspend fun hasFullSnapshot(accountId: Int): Boolean = false
        override suspend fun lastSuccessfulSyncAt(accountId: Int): Long? = null
        override suspend fun getScopeAlbumIds(accountId: Int, scopeFolderId: Int): List<Int> = scopeOrder

        var scopeOrder = emptyList<Int>()
        val replacements = mutableListOf<Pair<Int, List<Int>>>()
        val reconciliations = mutableListOf<List<Int>>()
        val incrementalReconciliations = mutableListOf<Pair<List<Int>, List<Int>>>()
        val reconciledFolderCatalogs = mutableListOf<Map<Int, String>>()
        var earlyAdditionsAtCommit = emptySet<Int>()
        var protectedMemberships = emptyMap<Int, Boolean>()
        var confirmedAtCommit = emptyMap<Int, FavoriteMembershipEvidence>()
        var ignoredReceiptsBefore: Long? = null
        val partialMerges = mutableListOf<Pair<Int, List<Int>>>()
        var markedSuccessful = false
        var completedAt: Long? = null
        var onReplace: () -> Unit = {}
        val appliedMetadata = mutableListOf<Int>()
        override suspend fun replaceAllSnapshot(
            accountId: Int, remoteItems: List<FavoriteRemoteItem>, remoteFolders: Map<Int, String>,
            metadata: List<FavoriteMetadataPayload>, syncedAt: Long, forceRefreshedAt: Long,
            folderMemberships: Map<Int, List<Int>>, ignoreReceiptsBeforeMillis: Long?,
        ) {
            ignoredReceiptsBefore = ignoreReceiptsBeforeMillis
            replacements += accountId to remoteItems.map { it.albumId }
            onReplace()
        }
        override suspend fun reconcileLightweightSnapshot(
            accountId: Int, scopeFolderId: Int, remoteItems: List<FavoriteRemoteItem>,
            remoteFolders: Map<Int, String>, syncedAt: Long, earlyAddedIds: Set<Int>,
            confirmedMemberships: Map<Int, FavoriteMembershipEvidence>, ignoreReceiptsBeforeMillis: Long?,
        ): FavoriteSyncDelta {
            val ids = remoteItems.map { it.albumId }
            reconciliations += ids
            reconciledFolderCatalogs += remoteFolders
            earlyAdditionsAtCommit = earlyAddedIds
            confirmedAtCommit = confirmedMemberships
            ignoredReceiptsBefore = ignoreReceiptsBeforeMillis
            return FavoriteSyncDelta(0, 0, 0, remoteItems.size, ids)
        }
        override suspend fun reconcileIncrementalPrefix(
            accountId: Int, scopeFolderId: Int, prefixItems: List<FavoriteRemoteItem>,
            expectedTailOrder: List<Int>, remoteFolders: Map<Int, String>, syncedAt: Long,
            earlyAddedIds: Set<Int>, ignoreReceiptsBeforeMillis: Long?,
        ): FavoriteSyncDelta {
            val prefixIds = prefixItems.map { it.albumId }
            val tailSet = expectedTailOrder.toHashSet()
            val addedIds = prefixIds.filter { it !in tailSet }
            val mergedOrder = addedIds + expectedTailOrder
            incrementalReconciliations += prefixIds to expectedTailOrder
            reconciliations += mergedOrder
            reconciledFolderCatalogs += remoteFolders
            earlyAdditionsAtCommit = earlyAddedIds
            ignoredReceiptsBefore = ignoreReceiptsBeforeMillis
            scopeOrder = mergedOrder
            return FavoriteSyncDelta(
                added = addedIds.size,
                removed = 0,
                changed = addedIds.size,
                unchanged = expectedTailOrder.size,
                metadataIds = addedIds,
            )
        }
        override suspend fun getProtectedMemberships(accountId: Int, atMillis: Long) = protectedMemberships
        override suspend fun mergeIncompleteSnapshot(
            accountId: Int, scopeFolderId: Int, remoteItems: List<FavoriteRemoteItem>, syncedAt: Long,
            insertAtFront: Boolean,
        ): List<Int> {
            assertEquals(0, scopeFolderId)
            val ids = remoteItems.map { it.albumId }
            partialMerges += accountId to ids
            if (insertAtFront) scopeOrder = (ids + scopeOrder).distinct()
            return ids
        }
        override suspend fun countInScope(accountId: Int, scopeFolderId: Int): Int = 0

        override suspend fun applyMetadata(accountId: Int, payloads: List<FavoriteMetadataPayload>, syncedAt: Long) {
            appliedMetadata += payloads.map { it.albumId }
        }
        override suspend fun markSyncSuccess(accountId: Int, scopeFolderId: Int, syncedAt: Long) { markedSuccessful = true; completedAt = syncedAt }
    }

    @Test
    fun `manual all refresh shows new first page entries before checking the rest`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot().apply { scopeOrder = listOf(11, 12, 13) }
        val remote = Remote().apply {
            pageHandler = { _, page ->
                if (page > 1) {
                    assertEquals(listOf(9, 11, 12, 13), local.scopeOrder)
                    assertTrue(local.reconciliations.isEmpty())
                    assertFalse(local.markedSuccessful)
                }
                val id = if (page == 1) 9 else page + 9
                pageWithItems(id..id, total = 3).copy(reportedCount = 1)
            }
        }

        val result = SyncFavorites(remote, local, session, elapsedRealtime = { 0L })
            .synchronize(session.snapshot(), recheckUnchanged = true)

        assertTrue(result is NetWorkResult.Success)
        assertEquals(listOf(7 to listOf(9)), local.partialMerges)
        assertEquals(listOf(listOf(9, 11, 12)), local.reconciliations)
        assertEquals(setOf(9), local.earlyAdditionsAtCommit)
        assertTrue(local.markedSuccessful)
    }

    @Test
    fun `first page returned after an account change cannot publish a favorite`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot().apply { scopeOrder = listOf(11, 12) }
        val remote = Remote().apply {
            pageHandler = { _, _ -> pageWithItems(9..9, total = 3).copy(reportedCount = 1) }
        }
        session.afterNextBound = { session.switchAccount(8) }

        val result = SyncFavorites(remote, local, session, elapsedRealtime = { 0L })
            .synchronize(session.snapshot(), recheckUnchanged = true)

        assertTrue(result is NetWorkResult.Error)
        assertTrue(local.partialMerges.isEmpty())
        assertTrue(local.reconciliations.isEmpty())
    }

    @Test
    fun `manual refresh publishes a fresh header before requesting the remaining pages`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot().apply { scopeOrder = listOf(11, 12) }
        val requests = mutableListOf<Int>()
        var displayReady = false
        val remote = Remote().apply {
            pageHandler = { _, number ->
                requests += number
                if (number > 1) assertTrue(displayReady)
                val id = number + 9
                pageWithItems(id..id, total = 3)
            }
        }

        val result = SyncFavorites(remote, local, session, elapsedRealtime = { 0L })
            .synchronize(session.snapshot(), recheckUnchanged = true) { displayReady = displayReady || it.displayReady }

        assertTrue(result is NetWorkResult.Success)
        assertEquals(listOf(1, 2, 3), requests)
        assertEquals(listOf(listOf(10, 11, 12)), local.reconciliations)
    }

    @Test
    fun `deferred recheck detects switched favorites even when the total stays the same`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot().apply { scopeOrder = listOf(11) }
        var requests = 0
        val remote = Remote().apply {
            pageHandler = { _, _ ->
                val id = if (++requests == 1) 11 else 12
                pageWithItems(id..id, total = 1)
            }
        }
        val sync = SyncFavorites(remote, local, session, elapsedRealtime = { 0L })
        val first = sync.synchronize(session.snapshot(), recheckUnchanged = true) as NetWorkResult.Success
        val result = sync.probeCloudRefresh(session.snapshot(), 0, checkNotNull(first.data.cloudRefreshBaseline)) {}
        assertTrue(result is NetWorkResult.Success)
        assertEquals(listOf(listOf(11), listOf(12)), local.reconciliations)
        assertEquals(2, requests)
    }

    @Test
    fun `unchanged head after manual refresh does not download later pages a second time`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot().apply { scopeOrder = listOf(11, 12) }
        val requests = mutableListOf<Int>()
        val remote = Remote().apply {
            pageHandler = { _, number ->
                requests += number
                val id = number + 10
                pageWithItems(id..id, total = 2)
            }
        }
        val result = SyncFavorites(remote, local, session, elapsedRealtime = { 0L })
            .synchronize(session.snapshot(), recheckUnchanged = true)
        assertNotNull((result as NetWorkResult.Success).data.cloudRefreshBaseline)
        assertEquals(listOf(1, 2), requests)
        assertEquals(listOf(listOf(11, 12)), local.reconciliations)
    }

    @Test
    fun `same-host second sort confirms an external addition and deletion without mixing pages`() = runBlocking {
        val session = TestFavoriteSession()
        val local = LocalSnapshot().apply { scopeOrder = listOf(11, 12, 13) }
        val canonicalPages = mutableListOf<Int>()
        val comparisonPages = mutableListOf<Int>()
        val remote = Remote().apply {
            pageHandler = { _, page ->
                canonicalPages += page
                pageWithItems(11..11, total = 3)
            }
            updateTimeHandler = { _, page ->
                comparisonPages += page
                val id = listOf(14, 13, 11)[page - 1]
                pageWithItems(id..id, total = 3)
            }
            membershipHandler = { id ->
                when (id) {
                    14 -> true
                    12 -> false
                    else -> null
                }
            }
        }

        val result = SyncFavorites(remote, local, session, elapsedRealtime = { 0L })
            .synchronize(session.snapshot(), recheckUnchanged = true) as NetWorkResult.Success

        assertEquals(listOf(1), canonicalPages)
        assertEquals(listOf(1, 2, 3), comparisonPages)
        assertEquals(listOf(listOf(14, 11, 13)), local.reconciliations)
        assertEquals(mapOf(14 to true, 12 to false), local.confirmedAtCommit.mapValues { it.value.collected })
        assertFalse(result.data.cloudResultUnconfirmed)
    }

    @Test
    fun `a same account alternate snapshot exposes a removal on the stale primary`() = runBlocking {
        val session = TestFavoriteSession()
        val local = LocalSnapshot().apply { scopeOrder = listOf(11, 12) }
        val remote = Remote().apply {
            pageHandler = { _, _ -> pageWithItems(11..11, total = 2) }
            alternatePageHandler = { _, _ -> pageWithItems(11..11, total = 1) }
            updateTimeHandler = { _, _ -> error("The verified alternate snapshot is sufficient") }
            membershipHandler = { id -> if (id == 12) false else null }
        }

        val result = SyncFavorites(remote, local, session, elapsedRealtime = { 0L })
            .synchronize(session.snapshot(), recheckUnchanged = true) as NetWorkResult.Success

        assertFalse(result.data.cloudResultUnconfirmed)
        assertEquals(listOf(listOf(11)), local.reconciliations)
        assertEquals(mapOf(12 to false), local.confirmedAtCommit.mapValues { it.value.collected })
    }

    @Test
    fun `a divergent source cannot remove favorites when album membership still confirms them`() = runBlocking {
        val session = TestFavoriteSession()
        val local = LocalSnapshot().apply { scopeOrder = listOf(11, 12) }
        val remote = Remote().apply {
            pageHandler = { _, _ -> pageWithItems(11..11, total = 2) }
            updateTimeHandler = { _, _ -> pageWithItems(11..11, total = 1) }
            membershipHandler = { true }
        }
        val sync = SyncFavorites(remote, local, session, elapsedRealtime = { 0L })

        val result = sync.synchronize(session.snapshot(), recheckUnchanged = true) as NetWorkResult.Success
        assertTrue(result.data.cloudResultUnconfirmed)
        assertFalse(local.markedSuccessful)
        assertTrue(local.reconciliations.isEmpty())

        remote.membershipHandler = { false }
        val confirmed = sync.probeCloudRefresh(session.snapshot(), 0, checkNotNull(result.data.cloudRefreshBaseline)) {}
            as NetWorkResult.Success
        assertFalse(confirmed.data.cloudResultUnconfirmed)
        assertEquals(listOf(listOf(11)), local.reconciliations)
        assertEquals(mapOf(12 to false), local.confirmedAtCommit.mapValues { it.value.collected })
    }

    @Test
    fun `direct cloud removal can supersede a protected local add only with independent evidence`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot().apply {
            scopeOrder = listOf(12, 11)
            protectedMemberships = mapOf(12 to true)
        }
        val remote = Remote().apply { membershipHandler = { id -> if (id == 12) false else null } }

        val result = SyncFavorites(remote, local, session, elapsedRealtime = { 0L })
            .synchronize(session.snapshot(), recheckUnchanged = true) as NetWorkResult.Success

        assertFalse(result.data.cloudResultUnconfirmed)
        assertEquals(mapOf(12 to false), local.confirmedAtCommit.mapValues { it.value.collected })
    }

    @Test
    fun `delayed check only reads the head until the external favorite appears`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot().apply { scopeOrder = listOf(11, 12) }
        val baseline = FavoriteCloudRefreshBaseline(albumOrder = listOf(11, 12), firstPageIds = listOf(11))
        val calls = mutableListOf<Int>()
        var externalFavoriteVisible = false
        val remote = Remote().apply {
            pageHandler = { _, page ->
                calls += page
                val id = if (externalFavoriteVisible) page + 9 else page + 10
                pageWithItems(id..id, total = if (externalFavoriteVisible) 3 else 2)
            }
        }
        val sync = SyncFavorites(remote, local, session, elapsedRealtime = { 0L })
        val first = sync.probeCloudRefresh(session.snapshot(), 0, baseline) {} as NetWorkResult.Success
        assertSame(baseline, first.data.cloudRefreshBaseline)
        assertEquals(listOf(1), calls)
        assertTrue(local.reconciliations.isEmpty())
        assertFalse(local.markedSuccessful)

        externalFavoriteVisible = true
        val second = sync.probeCloudRefresh(session.snapshot(), 0, baseline) {} as NetWorkResult.Success
        assertNull(second.data.cloudRefreshBaseline)
        assertEquals(listOf(1, 1, 2, 3), calls)
        assertEquals(listOf(listOf(10, 11, 12)), local.reconciliations)
        assertEquals(listOf(emptyMap<Int, String>()), local.reconciledFolderCatalogs)
        assertTrue(local.markedSuccessful)
    }

    @Test
    fun `delayed check skips the network after a newer local favorite changed the baseline`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot().apply { scopeOrder = listOf(12, 11) }
        val baseline = FavoriteCloudRefreshBaseline(albumOrder = listOf(11), firstPageIds = listOf(11))
        val remote = Remote().apply { pageHandler = { _, _ -> error("Superseded refresh reached the network") } }
        val sync = SyncFavorites(remote, local, session, elapsedRealtime = { 0L })
        val result = sync.probeCloudRefresh(session.snapshot(), 0, baseline) {} as NetWorkResult.Success
        assertNull(result.data.cloudRefreshBaseline)
        assertTrue(local.reconciliations.isEmpty())
        assertFalse(local.markedSuccessful)
    }

    @Test
    fun `manual refresh preserves a concurrent local favorite mutation`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot().apply { scopeOrder = listOf(11) }
        val remote = Remote().apply {
            pageHandler = { _, _ ->
                local.scopeOrder = listOf(12, 11)
                pageWithItems(11..11, total = 1)
            }
        }
        val result = SyncFavorites(remote, local, session, elapsedRealtime = { 0L })
            .synchronize(session.snapshot(), recheckUnchanged = true)
        assertTrue(result is NetWorkResult.Error)
        assertTrue(local.reconciliations.isEmpty())
        assertFalse(local.markedSuccessful)
    }

    @Test
    fun `short overlapping pages continue beyond the SDK page estimate`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot()
        val requestedPages = mutableListOf<Int>()
        val idRanges = listOf(1..16, 16..30, 31..45, 46..60, 61..80)
        val remote = Remote().apply {
            pageHandler = { _, number ->
                requestedPages += number
                pageWithItems(idRanges[number - 1], total = 80, estimatedPages = 4)
            }
        }

        val result = SyncFavorites(remote, local, session, elapsedRealtime = { 0L })
            .synchronize(session.snapshot(), force = true)

        assertTrue(result is NetWorkResult.Success)
        assertEquals(listOf(1, 2, 3, 4, 5), requestedPages)
        assertEquals(listOf(7 to (1..80).toList()), local.replacements)
        assertTrue(local.partialMerges.isEmpty())
    }

    @Test
    fun `changed total starts one fresh scan and commits only that complete result`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot()
        val requestedPages = mutableListOf<Int>()
        var starts = 0
        val remote = Remote().apply {
            pageHandler = { _, number ->
                requestedPages += number
                if (number == 1) starts++
                when {
                    starts == 1 && number == 1 -> pageWithItems(11..12, total = 4)
                    starts == 1 -> pageWithItems(13..14, total = 3)
                    number == 1 -> pageWithItems(21..22, total = 3)
                    else -> pageWithItems(23..23, total = 3)
                }
            }
        }

        val result = SyncFavorites(remote, local, session, elapsedRealtime = { 0L })
            .synchronize(session.snapshot())

        assertTrue(result is NetWorkResult.Success)
        assertEquals(listOf(1, 2, 1, 2), requestedPages)
        assertEquals(listOf(listOf(21, 22, 23)), local.reconciliations)
        assertTrue(local.partialMerges.isEmpty())
    }

    @Test
    fun `repeated stale last page keeps latest verified rows without reconciling an incomplete list`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot()
        val requestedPages = mutableListOf<Int>()
        var starts = 0
        val remote = Remote().apply {
            pageHandler = { _, number ->
                requestedPages += number
                if (number == 1) starts++
                pageWithItems(if (starts == 1) 11..12 else 21..22, total = 3)
            }
        }

        val result = SyncFavorites(remote, local, session, elapsedRealtime = { 0L })
            .synchronize(session.snapshot()) as NetWorkResult.Error

        assertEquals(NetworkErrorKind.Parsing, result.kind)
        assertEquals(FavoriteSnapshotIncompleteReason.REPEATED_PAGE, (result.cause as IncompleteFavoriteSnapshotException).reason)
        assertEquals("已显示已读取的收藏，剩余条目待同步。请稍后重试。", result.message)
        assertEquals(listOf(1, 2, 1, 2), requestedPages)
        assertEquals(listOf(7 to listOf(21, 22)), local.partialMerges)
        assertTrue(local.reconciliations.isEmpty())
        assertFalse(local.markedSuccessful)
    }

    @Test
    fun `force refresh may expose verified global items when a folder is incomplete but strict alignment cannot`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot()
        val nestedPages = mutableListOf<Int>()
        val remote = Remote().apply {
            pageHandler = { folder, number ->
                if (folder == 0) {
                    pageWithItems(11..12, total = 2).copy(folders = mapOf(0 to "全部", 9 to "自定义"))
                } else {
                    nestedPages += number
                    pageWithItems(if (number == 1) 11..11 else IntRange.EMPTY, total = 2)
                }
            }
        }
        val sync = SyncFavorites(remote, local, session, elapsedRealtime = { 0L })

        val partial = sync.synchronize(session.snapshot(), force = true) as NetWorkResult.Error
        assertEquals("已读取全部收藏，收藏夹分组尚未同步。请稍后重试。", partial.message)
        assertEquals(listOf(7 to listOf(11, 12)), local.partialMerges)
        assertEquals(listOf(1, 2, 1, 2), nestedPages)
        val strict = sync.synchronize(session.snapshot(), force = true, allowPartial = false) as NetWorkResult.Error
        assertTrue(strict.message.contains("已保留本地收藏"))
        assertEquals(1, local.partialMerges.size)
        assertTrue(local.replacements.isEmpty())
        assertFalse(local.markedSuccessful)
    }

    @Test
    fun `incomplete custom folder never adds those rows to the all favorites cache`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot()
        val remote = Remote().apply {
            pageHandler = { _, _ -> pageWithItems(11..11, total = 2) }
        }

        val result = SyncFavorites(remote, local, session, elapsedRealtime = { 0L })
            .synchronize(session.snapshot(), folderId = 9)

        assertTrue(result is NetWorkResult.Error)
        assertTrue(local.partialMerges.isEmpty())
        assertTrue(local.reconciliations.isEmpty())
    }

    private class Remote : FavoriteRemoteQuery {
        var invalidateHandler: suspend () -> Boolean = { false }
        var pageHandler: suspend (Int, Int) -> FavoriteRemotePage = { _, _ -> page() }
        var alternatePageHandler: (suspend (Int, Int) -> FavoriteRemotePage)? = null
        var updateTimeHandler: suspend (Int, Int) -> FavoriteRemotePage? = { _, _ -> null }
        var membershipHandler: suspend (Int) -> Boolean? = { null }
        private var readingAlternate = false
        var metadataHandler: suspend (Int) -> FavoriteMetadataPayload = { id ->
            FavoriteMetadataPayload(id, "item", "", emptyList(), emptyList(), emptyList(), emptyList())
        }
        override suspend fun invalidateServerCache(): Boolean = invalidateHandler()
        override suspend fun getFavorites(folderId: Int, page: Int) =
            if (readingAlternate) checkNotNull(alternatePageHandler)(folderId, page) else pageHandler(folderId, page)

        override suspend fun <T> withAlternateSnapshot(accountId: Int, block: suspend () -> T): T? {
            if (alternatePageHandler == null) return null
            readingAlternate = true
            return try {
                block()
            } finally {
                readingAlternate = false
            }
        }
        override suspend fun getFavoritesByUpdateTime(folderId: Int, page: Int) = updateTimeHandler(folderId, page)
        override suspend fun getFavoriteMembership(albumId: Int) = membershipHandler(albumId)
        override suspend fun getMetadata(albumId: Int) = metadataHandler(albumId)
    }

    @Test
    fun `account switch stops paging before requesting another accounts data`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot()
        val remote = Remote()
        var pages = 0
        remote.pageHandler = { _, _ ->
            pages++
            pageWithItems(11..11, total = 2)
        }
        // 会话转换在绑定批次内不可能生效（真实实现由 boundRemoteGate 串行化），
        // 只能在绑定块释放之后排进去。第一页取回后立刻切账号，第二页就拿不到绑定会话。
        session.afterNextBound = { session.switchAccount(8) }
        val sync = SyncFavorites(remote, local, session) { 0L }
        val result = sync.synchronize(session.snapshot(), force = true)
        assertTrue(result is NetWorkResult.Error)
        assertEquals(1, pages)
        assertTrue(local.replacements.isEmpty())
    }

    @Test
    fun `A B A during a page cannot commit the old snapshot`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot()
        val remote = Remote()
        remote.pageHandler = { _, _ -> page() }
        // 账号回到 A，但 generation 已前进两次：只比 accountId 会误判成「还是当前会话」。
        session.afterNextBound = {
            session.switchAccount(8)
            session.switchAccount(7)
        }
        val sync = SyncFavorites(remote, local, session) { 0L }
        val result = sync.synchronize(session.snapshot(), force = true)
        assertTrue(result is NetWorkResult.Error)
        assertTrue(local.replacements.isEmpty())
    }

    @Test
    fun `force refresh commits only a complete snapshot and always reads all folders`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot()
        val remote = Remote()
        val requestedFolders = mutableListOf<Int>()
        remote.pageHandler = { folder, _ -> requestedFolders += folder; page() }
        val sync = SyncFavorites(remote, local, session) { 0L }
        assertTrue(sync.synchronize(session.snapshot(), folderId = 9, force = true) is NetWorkResult.Success)
        assertEquals(listOf(0), requestedFolders)
        assertEquals(listOf(7 to listOf(11)), local.replacements)

        remote.pageHandler = { _, _ -> FavoriteRemotePage(listOf(FavoriteRemoteItem(11, "item")),
            mapOf(0 to "全部"), totalItems = 2, totalPages = 1) }
        assertTrue(sync.synchronize(session.snapshot(), force = true) is NetWorkResult.Error)
        assertEquals(1, local.replacements.size)
    }

    @Test
    fun `snapshot rejects repeated pages and a changing remote total before local reconciliation`() = runTest {
        for (secondTotal in listOf(2, 3)) {
            val session = TestFavoriteSession()
            val local = LocalSnapshot()
            val remote = Remote().apply {
                pageHandler = { _, page -> FavoriteRemotePage(listOf(FavoriteRemoteItem(11, "item")),
                    mapOf(0 to "全部"), totalItems = if (page == 1) 2 else secondTotal, totalPages = 2) }
            }
            val result = SyncFavorites(remote, local, session) { 0L }
                .synchronize(session.snapshot()) as NetWorkResult.Error
            assertEquals(NetworkErrorKind.Parsing, result.kind)
            assertFalse(local.markedSuccessful)
            assertTrue(local.appliedMetadata.isEmpty())
        }
    }

    @Test
    fun `metadata cancellation propagates without marking sync successful`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot()
        val remote = Remote().apply { metadataHandler = { throw CancellationException("cancelled") } }
        val sync = SyncFavorites(remote, local, session) { 0L }
        try {
            sync.synchronize(session.snapshot())
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            assertFalse(local.markedSuccessful)
        }
    }

    @Test
    fun `A B A during metadata cannot update the already committed account snapshot`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot()
        val remote = Remote().apply {
            metadataHandler = { id ->
                session.switchAccount(8)
                session.switchAccount(7)
                FavoriteMetadataPayload(id, "item", "", emptyList(), emptyList(), emptyList(), emptyList())
            }
        }
        val sync = SyncFavorites(remote, local, session) { 0L }
        assertTrue(sync.synchronize(session.snapshot(), force = true) is NetWorkResult.Error)
        assertEquals(listOf(7 to listOf(11)), local.replacements)
        assertTrue(local.appliedMetadata.isEmpty())
        assertFalse(local.markedSuccessful)
    }

    @Test
    fun `lightweight completion time is recorded after slow metadata finishes`() = runTest {
        var clock = 1_000L
        val local = LocalSnapshot()
        val session = TestFavoriteSession()
        val remote = Remote().apply {
            metadataHandler = { id ->
                clock = 90_000L
                FavoriteMetadataPayload(id, "item", "", emptyList(), emptyList(), emptyList(), emptyList())
            }
        }
        val sync = SyncFavorites(remote, local, session, wallTimeMillis = { clock }, elapsedRealtime = { 0L })
        assertTrue(sync.synchronize(session.snapshot()) is NetWorkResult.Success)
        assertEquals(90_000L, local.completedAt)
    }

    @Test
    fun `full refresh completion time is recorded after the snapshot commit`() = runTest {
        var clock = 1_000L
        val local = LocalSnapshot().apply { onReplace = { clock = 120_000L } }
        val session = TestFavoriteSession()
        val sync = SyncFavorites(Remote(), local, session, wallTimeMillis = { clock }, elapsedRealtime = { 0L })
        assertTrue(sync.synchronize(session.snapshot(), force = true) is NetWorkResult.Success)
        assertEquals(120_000L, local.completedAt)
    }

    @Test
    fun `manual refresh after server cache flush skips comparison probes and supersedes stale receipts`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot().apply {
            scopeOrder = listOf(12, 11)
            protectedMemberships = mapOf(12 to true)
        }
        var clock = 5_000L
        var flushed = false
        val remote = Remote().apply {
            invalidateHandler = {
                flushed = true
                clock = 5_100L
                true
            }
            pageHandler = { _, _ ->
                assertTrue("Server cache must be flushed before reading page 1", flushed)
                pageWithItems(11..11, total = 1)
            }
            updateTimeHandler = { _, _ -> error("Update-time comparison must be skipped after cache flush") }
            membershipHandler = { error("Per-album confirmation must be skipped after cache flush") }
        }

        val result = SyncFavorites(remote, local, session, wallTimeMillis = { clock }, elapsedRealtime = { 0L })
            .synchronize(session.snapshot(), recheckUnchanged = true) as NetWorkResult.Success

        assertTrue(flushed)
        assertNull(result.data.cloudRefreshBaseline)
        assertFalse(result.data.cloudResultUnconfirmed)
        assertEquals(listOf(listOf(11)), local.reconciliations)
        assertEquals(5_000L, local.ignoredReceiptsBefore)
        assertTrue(local.markedSuccessful)
    }

    @Test
    fun `deferred metadata manual refresh finishes immediately and enriches later`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot().apply { scopeOrder = listOf(11) }
        var metadataCalls = 0
        val remote = Remote().apply {
            invalidateHandler = { true }
            pageHandler = { _, _ -> pageWithItems(12..13, total = 2) }
            metadataHandler = { id ->
                metadataCalls++
                FavoriteMetadataPayload(id, "item $id", "", emptyList(), listOf("tag"), emptyList(), emptyList())
            }
        }
        val sync = SyncFavorites(remote, local, session, wallTimeMillis = { 10_000L }, elapsedRealtime = { 0L })

        val result = sync.synchronize(session.snapshot(), recheckUnchanged = true, deferMetadata = true) as NetWorkResult.Success

        assertEquals(0, metadataCalls)
        assertEquals(0, result.data.metadataFetched)
        assertEquals(listOf(12, 13), result.data.pendingMetadataIds)
        assertTrue(local.markedSuccessful)
        assertTrue(local.appliedMetadata.isEmpty())

        sync.enrichMetadata(session.snapshot(), result.data.pendingMetadataIds)
        assertEquals(2, metadataCalls)
        assertEquals(listOf(12, 13), local.appliedMetadata)
    }

    @Test
    fun `incremental early-stop finishes on page 1 when only new head items were added`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot().apply { scopeOrder = listOf(10, 9, 8, 7, 6) }
        val fetchedPages = mutableListOf<Int>()
        val remote = Remote().apply {
            invalidateHandler = { true }
            pageHandler = { _, page ->
                fetchedPages += page
                when (page) {
                    1 -> FavoriteRemotePage(
                        items = listOf(12, 11, 10, 9).map { FavoriteRemoteItem(it, "item $it") },
                        folders = mapOf(0 to "全部"),
                        totalItems = 7,
                        totalPages = 2,
                        reportedCount = 4,
                    )
                    else -> error("Should early-stop on page 1 without requesting page $page")
                }
            }
        }

        val result = SyncFavorites(remote, local, session, wallTimeMillis = { 20_000L }, elapsedRealtime = { 0L })
            .synchronize(session.snapshot(), recheckUnchanged = true, deferMetadata = true) as NetWorkResult.Success

        assertEquals(listOf(1), fetchedPages)
        assertEquals(1, local.incrementalReconciliations.size)
        assertEquals(listOf(12, 11, 10, 9, 8, 7, 6), local.scopeOrder)
        assertEquals(2, result.data.added)
        assertEquals(0, result.data.removed)
        assertEquals(listOf(12, 11), result.data.pendingMetadataIds)
    }

    @Test
    fun `incremental early-stop falls back to full scan when an item was deleted`() = runTest {
        val session = TestFavoriteSession()
        val local = LocalSnapshot().apply { scopeOrder = listOf(10, 9, 8, 7) }
        val fetchedPages = mutableListOf<Int>()
        val remote = Remote().apply {
            invalidateHandler = { true }
            pageHandler = { _, page ->
                fetchedPages += page
                when (page) {
                    1 -> FavoriteRemotePage(
                        items = listOf(10, 9).map { FavoriteRemoteItem(it, "item $it") },
                        folders = mapOf(0 to "全部"),
                        totalItems = 3,
                        totalPages = 2,
                        reportedCount = 2,
                    )
                    2 -> FavoriteRemotePage(
                        items = listOf(7).map { FavoriteRemoteItem(it, "item $it") },
                        folders = mapOf(0 to "全部"),
                        totalItems = 3,
                        totalPages = 2,
                        reportedCount = 1,
                    )
                    else -> error("Unexpected page $page")
                }
            }
        }

        val result = SyncFavorites(remote, local, session, wallTimeMillis = { 20_000L }, elapsedRealtime = { 0L })
            .synchronize(session.snapshot(), recheckUnchanged = true, deferMetadata = true)

        assertTrue(result is NetWorkResult.Success)
        assertEquals(listOf(1, 2), fetchedPages)
        assertTrue(local.incrementalReconciliations.isEmpty())
        assertEquals(listOf(listOf(10, 9, 7)), local.reconciliations)
    }

    companion object {
        private fun pageWithItems(ids: IntRange, total: Int, estimatedPages: Int = 0) = FavoriteRemotePage(
            items = ids.map { FavoriteRemoteItem(it, "item $it") },
            folders = mapOf(0 to "全部"), totalItems = total, totalPages = estimatedPages,
        )

        private fun page(totalPages: Int = 1) = FavoriteRemotePage(
            items = listOf(FavoriteRemoteItem(11, "item")),
            folders = mapOf(0 to "全部"), totalItems = 1, totalPages = totalPages,
        )
    }
}
