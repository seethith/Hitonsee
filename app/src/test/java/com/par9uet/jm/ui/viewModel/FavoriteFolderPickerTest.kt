package com.par9uet.jm.ui.viewModel

import com.par9uet.jm.core.ToastManager
import com.par9uet.jm.core.model.ConnectionModeStatus
import com.par9uet.jm.core.network.NetWorkResult
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.favorites.TestFavoriteSession
import com.par9uet.jm.favorites.data.FavoriteLocalMutation
import com.par9uet.jm.favorites.data.FavoriteMetadataPayload
import com.par9uet.jm.favorites.data.FavoriteRemoteMutation
import com.par9uet.jm.favorites.data.FavoriteRemotePage
import com.par9uet.jm.favorites.data.FavoriteRemoteQuery
import com.par9uet.jm.favorites.model.FavoriteLocalQuery
import com.par9uet.jm.favorites.usecase.CollectFavorite
import com.par9uet.jm.favorites.usecase.LoadFavoriteFolderChoices
import com.par9uet.jm.favorites.usecase.LocalFavoriteOperationGate
import com.par9uet.jm.favorites.inMemoryLocalChanges
import com.par9uet.jm.favorites.usecase.MoveFavorites
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FavoriteFolderPickerTest {
    private lateinit var scheduler: TestCoroutineScheduler

    @Before
    fun setUp() {
        scheduler = TestCoroutineScheduler()
        Dispatchers.setMain(StandardTestDispatcher(scheduler))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }
    private class FakeLocalMode(initial: Boolean = false) : ConnectionModeStatus {
        private val flow = MutableStateFlow(initial)
        override val isLocalModeFlow: StateFlow<Boolean> = flow
        override val isLocalMode: Boolean get() = flow.value
    }

    private class FakeLocalMutation : FavoriteLocalMutation {
        val added = mutableListOf<Pair<Int, Int>>()
        val moved = mutableListOf<Pair<Int, Int>>()
        val cachedFolders = mutableMapOf<Int, String>()

        override suspend fun addFromComic(accountId: Int, comic: Comic, folderId: Int, confirmedRemote: Boolean) {
            added += comic.id to folderId
        }
        override suspend fun remove(accountId: Int, albumIds: Collection<Int>, confirmedRemote: Boolean) = Unit
        override suspend fun acknowledgeCollected(accountId: Int, albumId: Int, fallbackComic: Comic?) = Unit
        override suspend fun moveToFolder(accountId: Int, albumId: Int, folderId: Int) {
            moved += albumId to folderId
        }
        override suspend fun cacheFolder(accountId: Int, folderId: Int, name: String) {
            cachedFolders[folderId] = name
        }
        override suspend fun removeFolder(accountId: Int, folderId: Int) = Unit
        override suspend fun renameFolder(accountId: Int, folderId: Int, name: String) = Unit
    }

    private class FakeRemoteMutation : FavoriteRemoteMutation {
        val collected = mutableListOf<Int>()
        val moved = mutableListOf<Pair<Int, Int>>()

        override suspend fun collectComic(comicId: Int): NetWorkResult<Unit> {
            collected += comicId
            return NetWorkResult.Success(Unit)
        }
        override suspend fun uncollectComic(comicId: Int): NetWorkResult<Unit> = NetWorkResult.Success(Unit)
        override suspend fun createFolder(name: String): NetWorkResult<Unit> = NetWorkResult.Success(Unit)
        override suspend fun deleteFolder(folderId: Int): NetWorkResult<Unit> = NetWorkResult.Success(Unit)
        override suspend fun renameFolder(folderId: Int, name: String): NetWorkResult<Unit> = NetWorkResult.Success(Unit)
        override suspend fun moveComicToFolder(comicId: Int, folderId: Int): NetWorkResult<Unit> {
            moved += comicId to folderId
            return NetWorkResult.Success(Unit)
        }
    }

    private class FakeLocalQuery(
        var folders: Map<String, String> = emptyMap(),
    ) : FavoriteLocalQuery {
        override fun pagingSource(
            accountId: Int,
            blockedTagList: List<String>,
            searchText: String,
            selectedTags: Set<String>,
            selectedAuthors: Set<String>,
            folderId: Int,
            tagLogic: com.par9uet.jm.data.models.TagFilterLogic,
        ) = throw UnsupportedOperationException()

        override fun observeFolders(accountId: Int) = emptyFlow<Map<String, String>>()
        override fun observeIsFavorite(accountId: Int, albumId: Int) = emptyFlow<Boolean>()
        override fun observeTagCounts(accountId: Int, folderId: Int) = emptyFlow<Map<String, Int>>()
        override fun observeAuthorCounts(accountId: Int, folderId: Int) = emptyFlow<Map<String, Int>>()
        override fun observeMatchCount(
            accountId: Int,
            blockedTagList: List<String>,
            searchText: String,
            selectedTags: Set<String>,
            selectedAuthors: Set<String>,
            folderId: Int,
            tagLogic: com.par9uet.jm.data.models.TagFilterLogic,
        ) = emptyFlow<Int>()

        override suspend fun getCachedFolders(accountId: Int): Map<String, String> = folders
        override suspend fun getComics(accountId: Int, albumIds: Collection<Int>): List<Comic> = emptyList()
    }

    private class FakeRemoteQuery(
        var remoteFolders: Map<Int, String> = emptyMap(),
    ) : FavoriteRemoteQuery {
        override suspend fun getFavorites(folderId: Int, page: Int): FavoriteRemotePage =
            FavoriteRemotePage(emptyList(), remoteFolders, 0, 1)

        override suspend fun getMetadata(albumId: Int): FavoriteMetadataPayload =
            throw UnsupportedOperationException()
    }

    private fun comic(id: Int, name: String, isCollect: Boolean) = Comic(
        id = id,
        name = name,
        description = "",
        readCount = 0,
        likeCount = 0,
        commentCount = 0,
        tagList = emptyList(),
        roleList = emptyList(),
        workList = emptyList(),
        price = 0,
        isCollect = isCollect,
    )

    @Test
    fun `uncollected comic collects directly into chosen custom folder`() = runTest(StandardTestDispatcher(scheduler)) {
        val session = TestFavoriteSession(accountId = 7)
        val localMode = FakeLocalMode(false)
        val localMutation = FakeLocalMutation()
        val remoteMutation = FakeRemoteMutation()
        val localQuery = FakeLocalQuery(mapOf("10" to "韩漫", "20" to "全彩"))
        val remoteQuery = FakeRemoteQuery()
        val gate = LocalFavoriteOperationGate()
        val pickerJob = kotlinx.coroutines.SupervisorJob()
        val pickerScope = kotlinx.coroutines.CoroutineScope(StandardTestDispatcher(testScheduler) + pickerJob)
        val picker = FavoriteFolderPicker(
            scope = pickerScope,
            session = session,
            localMode = localMode,
            loadChoices = LoadFavoriteFolderChoices(localQuery, remoteQuery, session, localMutation),
            collectFavorite = CollectFavorite(remoteMutation, localMutation, session, localMode, inMemoryLocalChanges(), gate),
            moveFavorites = MoveFavorites(remoteMutation, localMutation, session, localMode, gate),
            toastManager = ToastManager(),
        )

        picker.open(101)
        advanceUntilIdle()
        val state = picker.state.value
        assertNotNull(state)
        assertEquals(mapOf(0 to "默认", 10 to "韩漫", 20 to "全彩"), state?.folders)

        var saved = false
        picker.choose(comic(id = 101, name = "A", isCollect = false), 10) { saved = true }
        advanceUntilIdle()
        pickerJob.cancel()

        assertTrue(saved)
        assertNull(picker.state.value)
        assertEquals(listOf(101 to 10), remoteMutation.moved)
        assertEquals(listOf(101 to 10), localMutation.added)
        assertTrue(remoteMutation.collected.isEmpty())
    }

    @Test
    fun `already collected comic moves to folder and choosing default is a safe no-op`() = runTest(StandardTestDispatcher(scheduler)) {
        val session = TestFavoriteSession(accountId = 7)
        val localMode = FakeLocalMode(false)
        val localMutation = FakeLocalMutation()
        val remoteMutation = FakeRemoteMutation()
        val localQuery = FakeLocalQuery(mapOf("10" to "韩漫"))
        val remoteQuery = FakeRemoteQuery()
        val gate = LocalFavoriteOperationGate()
        val pickerJob = kotlinx.coroutines.SupervisorJob()
        val pickerScope = kotlinx.coroutines.CoroutineScope(StandardTestDispatcher(testScheduler) + pickerJob)
        val picker = FavoriteFolderPicker(
            scope = pickerScope,
            session = session,
            localMode = localMode,
            loadChoices = LoadFavoriteFolderChoices(localQuery, remoteQuery, session, localMutation),
            collectFavorite = CollectFavorite(remoteMutation, localMutation, session, localMode, inMemoryLocalChanges(), gate),
            moveFavorites = MoveFavorites(remoteMutation, localMutation, session, localMode, gate),
            toastManager = ToastManager(),
        )

        // Default choice on an already-collected comic must NOT call remote collect toggle.
        picker.open(202)
        advanceUntilIdle()
        picker.choose(comic(id = 202, name = "B", isCollect = true), 0) {}
        advanceUntilIdle()
        assertTrue(remoteMutation.collected.isEmpty())
        assertTrue(remoteMutation.moved.isEmpty())

        // Choosing a custom folder moves the already-collected comic.
        picker.open(202)
        advanceUntilIdle()
        picker.choose(comic(id = 202, name = "B", isCollect = true), 10) {}
        advanceUntilIdle()
        pickerJob.cancel()
        assertEquals(listOf(202 to 10), remoteMutation.moved)
        assertEquals(listOf(202 to 10), localMutation.moved)
    }

    @Test
    fun `local mode refuses to open folder picker`() = runTest(StandardTestDispatcher(scheduler)) {
        val session = TestFavoriteSession(accountId = 7)
        val localMode = FakeLocalMode(true)
        val localMutation = FakeLocalMutation()
        val remoteMutation = FakeRemoteMutation()
        val localQuery = FakeLocalQuery(mapOf("10" to "韩漫"))
        val remoteQuery = FakeRemoteQuery()
        val gate = LocalFavoriteOperationGate()
        val picker = FavoriteFolderPicker(
            scope = backgroundScope,
            session = session,
            localMode = localMode,
            loadChoices = LoadFavoriteFolderChoices(localQuery, remoteQuery, session, localMutation),
            collectFavorite = CollectFavorite(remoteMutation, localMutation, session, localMode, inMemoryLocalChanges(), gate),
            moveFavorites = MoveFavorites(remoteMutation, localMutation, session, localMode, gate),
            toastManager = ToastManager(),
        )

        picker.open(303)
        advanceUntilIdle()
        assertNull(picker.state.value)
    }
}
