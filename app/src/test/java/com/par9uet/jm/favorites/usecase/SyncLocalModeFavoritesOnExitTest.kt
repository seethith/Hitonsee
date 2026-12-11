package com.par9uet.jm.favorites.usecase

import com.par9uet.jm.core.network.NetWorkResult
import com.par9uet.jm.favorites.InMemoryLocalChanges
import com.par9uet.jm.favorites.TestFavoriteSession
import com.par9uet.jm.favorites.data.FavoriteMetadataPayload
import com.par9uet.jm.favorites.data.FavoriteRemoteItem
import com.par9uet.jm.favorites.data.FavoriteRemoteMutation
import com.par9uet.jm.favorites.data.FavoriteRemotePage
import com.par9uet.jm.favorites.data.FavoriteRemoteQuery
import com.par9uet.jm.storage.LocalFavoriteChange
import com.par9uet.jm.storage.LocalFavoriteChangeManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncLocalModeFavoritesOnExitTest {
    private class FakeRemoteQuery(private val remoteIds: Set<Int>) : FavoriteRemoteQuery {
        override suspend fun getFavorites(folderId: Int, page: Int) = FavoriteRemotePage(
            items = remoteIds.map { FavoriteRemoteItem(albumId = it, title = "t$it") },
            folders = mapOf(0 to "全部"),
            totalItems = remoteIds.size,
            totalPages = 1,
        )
        override suspend fun getMetadata(albumId: Int): FavoriteMetadataPayload =
            FavoriteMetadataPayload(albumId, "", "", emptyList(), emptyList(), emptyList(), emptyList())
    }

    private class FakeRemoteMutation : FavoriteRemoteMutation {
        val collected = mutableListOf<Int>()
        val uncollected = mutableListOf<Int>()
        var failCollect = false
        override suspend fun collectComic(comicId: Int): NetWorkResult<Unit> {
            collected += comicId
            return if (failCollect) NetWorkResult.Error("busy") else NetWorkResult.Success(Unit)
        }
        override suspend fun uncollectComic(comicId: Int): NetWorkResult<Unit> {
            uncollected += comicId
            return NetWorkResult.Success(Unit)
        }
        override suspend fun createFolder(name: String) = NetWorkResult.Success(Unit)
        override suspend fun deleteFolder(folderId: Int) = NetWorkResult.Success(Unit)
        override suspend fun renameFolder(folderId: Int, name: String) = NetWorkResult.Success(Unit)
        override suspend fun moveComicToFolder(comicId: Int, folderId: Int) = NetWorkResult.Success(Unit)
    }

    @Test
    fun `only explicit changes replay, including uncollect, and other accounts stay untouched`() = runTest {
        val store = InMemoryLocalChanges(
            listOf(
                LocalFavoriteChange(7, 3, true),
                LocalFavoriteChange(7, 2, false),
                LocalFavoriteChange(8, 9, true),
            )
        )
        val session = TestFavoriteSession(7)
        val remote = FakeRemoteMutation()
        val result = SyncLocalModeFavoritesOnExit(
            FakeRemoteQuery(setOf(1, 2)), remote, LocalFavoriteChangeManager(store), session,
        )(session.snapshot())

        assertTrue(result is NetWorkResult.Success)
        assertEquals(listOf(3), remote.collected)
        assertEquals(listOf(2), remote.uncollected)
        // 已结算的意图被清掉，别的账号那条原样保留。
        assertEquals(listOf(LocalFavoriteChange(8, 9, true)), store.storedOrNull())
    }

    @Test
    fun `failed collect stays pending for retry`() = runTest {
        val store = InMemoryLocalChanges(listOf(LocalFavoriteChange(7, 3, true)))
        val session = TestFavoriteSession(7)
        val remote = FakeRemoteMutation().apply { failCollect = true }
        val result = SyncLocalModeFavoritesOnExit(
            FakeRemoteQuery(setOf(1)), remote, LocalFavoriteChangeManager(store), session,
        )(session.snapshot()) as NetWorkResult.Success

        assertEquals(1, result.data.failed)
        assertEquals(listOf(LocalFavoriteChange(7, 3, true)), store.storedOrNull())
    }

    @Test
    fun `remote change on a short second page is settled without sending a toggle`() = runTest {
        val pending = LocalFavoriteChange(7, 3, true)
        val store = InMemoryLocalChanges(listOf(pending))
        val session = TestFavoriteSession(7)
        val remote = FakeRemoteMutation()
        val requestedPages = mutableListOf<Int>()
        val query = object : FavoriteRemoteQuery by FakeRemoteQuery(emptySet()) {
            override suspend fun getFavorites(folderId: Int, page: Int): FavoriteRemotePage {
                requestedPages += page
                val ids = if (page == 1) listOf(1, 2) else listOf(3)
                return FavoriteRemotePage(ids.map { FavoriteRemoteItem(it, "item") }, mapOf(0 to "全部"),
                    totalItems = 3, totalPages = 1, reportedCount = 2)
            }
        }

        val result = SyncLocalModeFavoritesOnExit(query, remote, LocalFavoriteChangeManager(store), session)(
            session.snapshot(),
        ) as NetWorkResult.Success

        assertEquals(listOf(1, 2), requestedPages)
        assertEquals(1, result.data.skippedAlreadyRemote)
        assertTrue(remote.collected.isEmpty())
        assertTrue(store.storedOrNull().orEmpty().isEmpty())
    }

    @Test
    fun `incomplete remote snapshot leaves pending changes and sends no toggles`() = runTest {
        val pending = LocalFavoriteChange(7, 3, true)
        val store = InMemoryLocalChanges(listOf(pending))
        val session = TestFavoriteSession(7)
        val remote = FakeRemoteMutation()
        val query = object : FavoriteRemoteQuery by FakeRemoteQuery(emptySet()) {
            override suspend fun getFavorites(folderId: Int, page: Int): FavoriteRemotePage {
                val items = if (page == 1) listOf(FavoriteRemoteItem(1, "item")) else emptyList()
                return FavoriteRemotePage(items, mapOf(0 to "全部"), totalItems = 2, totalPages = 1)
            }
        }

        val result = SyncLocalModeFavoritesOnExit(query, remote, LocalFavoriteChangeManager(store), session)(
            session.snapshot(),
        )

        assertTrue(result is NetWorkResult.Error)
        assertTrue(remote.collected.isEmpty())
        assertTrue(remote.uncollected.isEmpty())
        assertEquals(listOf(pending), store.storedOrNull())
    }

    @Test
    fun `an unreadable store reports it instead of pretending the queue is empty`() = runTest {
        // Corrupted / TemporaryUnavailable 会映射成 null。契约明确要求调用方不得当成空队列
        // （当成空队列会把「待重放的收藏改动」静默丢掉），所以必须报错并保持不写。
        val store = InMemoryLocalChanges(listOf(LocalFavoriteChange(7, 3, true))).apply {
            readUnavailable = true
        }
        val session = TestFavoriteSession(7)
        val remote = FakeRemoteMutation()

        val result = SyncLocalModeFavoritesOnExit(
            FakeRemoteQuery(setOf(1)), remote, LocalFavoriteChangeManager(store), session,
        )(session.snapshot())

        assertTrue(result is NetWorkResult.Error)
        assertEquals("本地收藏记录暂时不可读，请重试", (result as NetWorkResult.Error).message)
        assertTrue(remote.collected.isEmpty())
        assertTrue(remote.uncollected.isEmpty())
        assertEquals(0, store.writeAttempts)
    }

    @Test
    fun `stale account cannot replay changes`() = runTest {
        val store = InMemoryLocalChanges(listOf(LocalFavoriteChange(7, 3, true)))
        val session = TestFavoriteSession(7)
        val snapshot = session.snapshot()
        session.switchAccount(8)
        val remote = FakeRemoteMutation()
        val result = SyncLocalModeFavoritesOnExit(
            FakeRemoteQuery(emptySet()), remote, LocalFavoriteChangeManager(store), session,
        )(snapshot)

        assertTrue(result is NetWorkResult.Error)
        assertTrue(remote.collected.isEmpty())
        assertEquals(1, store.storedOrNull()?.size)
    }
}
