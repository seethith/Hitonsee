package com.par9uet.jm.database

import android.content.Context
import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.data.models.TagFilterLogic
import com.par9uet.jm.favorites.data.FavoriteMetadataPayload
import com.par9uet.jm.favorites.data.FavoriteMembershipEvidence
import com.par9uet.jm.favorites.data.FavoriteRemoteItem
import com.par9uet.jm.favorites.data.FavoriteStore
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises [FavoriteStore] on a **file backed** database instead of an in-memory one.
 *
 * The unit level suite uses Room's in-memory builder, which hides real SQLite behaviour:
 * file persistence across reopen, Unicode LIKE matching and index usage. These cases are the
 * ones that only fail on a device.
 */
@RunWith(AndroidJUnit4::class)
class FavoriteStoreRealDatabaseTest {
    private lateinit var context: Context
    private lateinit var databaseFile: File
    private lateinit var database: AppDatabase
    private lateinit var store: FavoriteStore

    private val accountA = 1001
    private val accountB = 1002

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        databaseFile = context.getDatabasePath("favorite-device-${System.nanoTime()}.db")
        databaseFile.parentFile?.mkdirs()
        open()
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase(databaseFile.name)
    }

    private fun open() {
        database = Room.databaseBuilder(context, AppDatabase::class.java, databaseFile.name).build()
        store = FavoriteStore(
            database,
            database.favoriteComicDao(),
            database.favoriteFolderDao(),
            database.favoriteFolderMembershipDao(),
            database.favoriteMetadataDao(),
            database.favoriteMetadataTermDao(),
            database.favoriteSyncStateDao(),
        )
    }

    private suspend fun seed(
        accountId: Int,
        items: List<FavoriteRemoteItem>,
        folders: Map<Int, String> = mapOf(0 to "全部"),
        /** folderId -> albumIds；folderId 0（全部）会被实现丢弃，不需要也不应该传。 */
        memberships: Map<Int, List<Int>> = emptyMap(),
    ) {
        val metadata = items.map {
            FavoriteMetadataPayload(
                albumId = it.albumId,
                title = it.title,
                description = it.description,
                authors = it.authors,
                tags = it.tags,
                roles = emptyList(),
                works = emptyList(),
            )
        }
        store.replaceAllSnapshot(
            accountId = accountId,
            remoteItems = items,
            remoteFolders = folders,
            metadata = metadata,
            syncedAt = 1_000L,
            forceRefreshedAt = 1_000L,
            folderMemberships = memberships,
        )
    }

    private suspend fun load(
        accountId: Int,
        searchText: String = "",
        blockedTagList: List<String> = emptyList(),
        selectedTags: Set<String> = emptySet(),
        folderId: Int = 0,
        tagLogic: TagFilterLogic = TagFilterLogic.AND,
        selectedAuthors: Set<String> = emptySet(),
    ): List<Comic> {
        val result = store.pagingSource(
            accountId = accountId,
            blockedTagList = blockedTagList,
            searchText = searchText,
            selectedTags = selectedTags,
            selectedAuthors = selectedAuthors,
            folderId = folderId,
            tagLogic = tagLogic,
        ).load(PagingSource.LoadParams.Refresh(null, 50, false))
        return (result as PagingSource.LoadResult.Page).data
    }

    @Test
    fun all161FavoritesCanBePagedAndRefreshKeepsTheDeepViewport() = runBlocking {
        val ids = (1..161).toList()
        seed(accountA, ids.map { FavoriteRemoteItem(it, "Comic $it") })
        fun source() = store.pagingSource(accountA, emptyList(), "", emptySet(), emptySet(), 0, TagFilterLogic.AND)
        val config = PagingConfig(pageSize = 36, initialLoadSize = 48, enablePlaceholders = false)
        val original = source()
        val first = original.load(PagingSource.LoadParams.Refresh(null, config.initialLoadSize, false))
            as PagingSource.LoadResult.Page
        val pages = mutableListOf(first)
        repeat(5) {
            val key = pages.last().nextKey ?: return@repeat
            pages += original.load(PagingSource.LoadParams.Append(key, config.pageSize, false))
                as PagingSource.LoadResult.Page
        }
        assertEquals(ids, pages.flatMap { page -> page.data.map { it.id } })
        assertEquals(null, pages.last().nextKey)
        assertEquals(161, store.countInScope(accountA, 0))

        val refreshKey = original.getRefreshKey(PagingState(pages, 105, config, 0))
        assertEquals(81, refreshKey)
        original.invalidate()
        val refreshed = source()
        val anchoredPage = refreshed.load(PagingSource.LoadParams.Refresh(refreshKey, config.initialLoadSize, false))
            as PagingSource.LoadResult.Page
        assertTrue(anchoredPage.data.any { it.id == 106 })
        assertEquals(87, refreshed.getRefreshKey(PagingState(listOf(anchoredPage), 30, config, 0)))
    }

    @Test
    fun partialAllSnapshotAddsObservedItemsWithoutDeletingOrReplacingSavedFavorites() = runBlocking {
        seed(accountA, listOf(FavoriteRemoteItem(1, "Kept"), FavoriteRemoteItem(2, "Other saved")))
        seed(accountB, listOf(FavoriteRemoteItem(4, "Another account")))
        store.mergeIncompleteSnapshot(accountA, 0, listOf(
            FavoriteRemoteItem(3, "New"), FavoriteRemoteItem(1, "Remote change"), FavoriteRemoteItem(3, "Duplicate"),
        ), syncedAt = 2_000L)

        assertEquals(listOf(1, 2, 3), load(accountA).map { it.id })
        assertEquals("Kept", load(accountA).first().name)
        assertEquals(1_000L, store.lastSuccessfulSyncAt(accountA))
        assertEquals(listOf(4), load(accountB).map { it.id })
    }

    @Test
    fun acknowledgedAddsAndRemovalsSurviveRestartAndAllSnapshotPaths() = runBlocking {
        val oldRemote = listOf(FavoriteRemoteItem(11, "Old"), FavoriteRemoteItem(12, "Removed"))
        val updatedRemote = oldRemote + FavoriteRemoteItem(21, "New on another client")
        seed(accountA, oldRemote)
        seed(accountB, oldRemote)
        store.addFromComic(accountA, Comic.create(20, "New on this client", emptyList()), confirmedRemote = true)
        store.remove(accountA, listOf(12), confirmedRemote = true)
        database.close()
        open()

        val writtenAt = database.favoriteMembershipReceiptDao().getAll(accountA).maxOf { it.acknowledgedAt }
        val folders = mapOf(0 to "全部")
        store.reconcileLightweightSnapshot(accountA, 0, updatedRemote, folders, writtenAt + 100L)
        assertEquals(listOf(20, 11, 21), load(accountA).map { it.id })

        store.replaceAllSnapshot(accountA, updatedRemote, folders, emptyList(), writtenAt + 200L, writtenAt + 200L)
        assertEquals(listOf(20, 11, 21), load(accountA).map { it.id })

        store.mergeIncompleteSnapshot(accountA, 0, oldRemote, writtenAt + 300L)
        assertEquals(listOf(20, 11, 21), load(accountA).map { it.id })
        assertEquals(listOf(11, 12), load(accountB).map { it.id })

        store.mergeIncompleteSnapshot(
            accountA, 0, listOf(FavoriteRemoteItem(22, "Latest")) + oldRemote,
            writtenAt + 400L, insertAtFront = true,
        )
        assertEquals(listOf(22, 20, 11, 21), load(accountA).map { it.id })
        assertFalse(store.observeIsFavorite(accountA, 12).first())

        store.reconcileLightweightSnapshot(accountA, 0, updatedRemote, folders, writtenAt + 180_001L)
        assertEquals(listOf(11, 12, 21), load(accountA).map { it.id })
        assertTrue(database.favoriteMembershipReceiptDao().getAll(accountA).isEmpty())
    }

    @Test
    fun cloudProofOverridesOnlyOlderLocalReceiptsAndSurvivesAStaleRead() = runBlocking {
        val cloud = listOf(FavoriteRemoteItem(11, "Kept"))
        val folders = mapOf(0 to "全部")
        seed(accountA, cloud)
        store.addFromComic(accountA, Comic.create(20, "Locally added", emptyList()), confirmedRemote = true)
        val writtenAt = database.favoriteMembershipReceiptDao().getAll(accountA).single().acknowledgedAt

        store.reconcileLightweightSnapshot(
            accountA, 0, cloud, folders, writtenAt + 100L,
            confirmedMemberships = mapOf(20 to FavoriteMembershipEvidence(false, writtenAt)),
        )
        assertEquals(listOf(20, 11), load(accountA).map { it.id })

        store.reconcileLightweightSnapshot(
            accountA, 0, cloud, folders, writtenAt + 200L,
            confirmedMemberships = mapOf(20 to FavoriteMembershipEvidence(false, writtenAt + 150L)),
        )
        assertEquals(listOf(11), load(accountA).map { it.id })

        store.reconcileLightweightSnapshot(
            accountA, 0, cloud + FavoriteRemoteItem(20, "Stale entry"), folders, writtenAt + 300L,
        )
        assertEquals(listOf(11), load(accountA).map { it.id })
        assertFalse(store.observeIsFavorite(accountA, 20).first())
    }

    @Test
    fun draftMatchCountAgreesWithPagingAcrossTagLogicAuthorsAndScope() = runBlocking {
        seed(
            accountA,
            listOf(
                FavoriteRemoteItem(101, "雨中科幻日常", tags = listOf("科幻", "日常"), authors = listOf("林间")),
                FavoriteRemoteItem(102, "雨中科幻", tags = listOf("科幻"), authors = listOf("山田")),
                FavoriteRemoteItem(103, "雨中日常", tags = listOf("日常"), authors = listOf("林间")),
                FavoriteRemoteItem(104, "风中日常", tags = listOf("日常", "屏蔽"), authors = listOf("林间")),
            ),
            folders = mapOf(0 to "全部", 2 to "精选"),
            memberships = mapOf(2 to listOf(101, 102, 104)),
        )
        seed(accountB, listOf(FavoriteRemoteItem(105, "雨中科幻", tags = listOf("科幻"))))
        suspend fun checkCount(
            expected: Int,
            tags: Set<String> = emptySet(),
            authors: Set<String> = emptySet(),
            logic: TagFilterLogic = TagFilterLogic.AND,
            folderId: Int = 0,
            search: String = "",
            blocked: List<String> = emptyList(),
        ) {
            val count = store.observeMatchCount(accountA, blocked, search, tags, authors, folderId, logic).first()
            assertEquals(expected, count)
            assertEquals(
                load(accountA, search, blocked, tags, folderId, logic, authors).size,
                count,
            )
        }
        checkCount(4)
        checkCount(1, tags = setOf("科幻", "日常"))
        checkCount(4, tags = setOf("科幻", "日常"), logic = TagFilterLogic.OR)
        checkCount(2, tags = setOf("科幻"), logic = TagFilterLogic.NOT)
        checkCount(1, tags = setOf("科幻", "日常"), authors = setOf("林间"),
            logic = TagFilterLogic.OR, folderId = 2, search = "雨", blocked = listOf("屏蔽"))
        checkCount(0, tags = setOf("科幻"), authors = setOf("不存在的作者"))
        checkCount(2, authors = setOf("林间", "山田"), folderId = 2, blocked = listOf("屏蔽"))
    }

    @Test
    fun syncCompletionIsSharedAcrossFoldersAccountScopedAndSurvivesReopening() = runBlocking {
        store.markSyncSuccess(accountA, 3, 1_000L)
        store.markSyncSuccess(accountA, 5, 2_000L)
        store.markSyncSuccess(accountB, 8, 9_000L)
        database.close()
        open()
        assertEquals(2_000L, store.lastSuccessfulSyncAt(accountA))
        assertEquals(9_000L, store.lastSuccessfulSyncAt(accountB))
        assertEquals(null, store.lastSuccessfulSyncAt(9999))
    }

    @Test
    fun snapshotSurvivesClosingAndReopeningTheDatabaseFile() = runBlocking {
        seed(accountA, listOf(FavoriteRemoteItem(11, "持久化漫画")))

        database.close()
        open()

        assertEquals(listOf(11), load(accountA).map { it.id })
    }

    @Test
    fun chineseSearchMatchesTitlesOnRealSqlite() = runBlocking {
        seed(
            accountA,
            listOf(
                FavoriteRemoteItem(21, "進擊的巨人"),
                FavoriteRemoteItem(22, "測試漫畫"),
                FavoriteRemoteItem(23, "Unrelated title"),
            ),
        )

        assertEquals(listOf(21), load(accountA, searchText = "巨人").map { it.id })
        assertEquals(listOf(22), load(accountA, searchText = "測試").map { it.id })
        assertEquals(3, load(accountA).size)
        assertTrue("不存在的关键词必须返回空", load(accountA, searchText = "不存在的关键词").isEmpty())
    }

    @Test
    fun blockedTagsAreExcludedFromThePagingResult() = runBlocking {
        seed(
            accountA,
            listOf(
                FavoriteRemoteItem(31, "含屏蔽标签", tags = listOf("NTR")),
                FavoriteRemoteItem(32, "正常标签", tags = listOf("恋爱")),
            ),
        )

        assertEquals(setOf(31, 32), load(accountA).map { it.id }.toSet())
        assertEquals(listOf(32), load(accountA, blockedTagList = listOf("NTR")).map { it.id })
    }

    @Test
    fun twoAccountsAreIsolatedInsideOneDatabaseFile() = runBlocking {
        seed(accountA, listOf(FavoriteRemoteItem(41, "账号 A 的收藏")))
        seed(accountB, listOf(FavoriteRemoteItem(42, "账号 B 的收藏")))

        assertEquals(listOf(41), load(accountA).map { it.id })
        assertEquals(listOf(42), load(accountB).map { it.id })
    }

    @Test
    fun folderScopeLimitsTheResultToItsMembers() = runBlocking {
        seed(
            accountA,
            items = listOf(
                FavoriteRemoteItem(51, "先读"),
                FavoriteRemoteItem(52, "稍后"),
            ),
            folders = mapOf(0 to "全部", 2 to "先读清单"),
            memberships = mapOf(2 to listOf(51)),
        )

        assertEquals(setOf(51, 52), load(accountA, folderId = 0).map { it.id }.toSet())
        assertEquals(listOf(51), load(accountA, folderId = 2).map { it.id })
        assertTrue("没有成员的文件夹必须返回空", load(accountA, folderId = 3).isEmpty())
    }

    @Test
    fun folderMembershipOrderDrivesThePagingOrderNotTheRemoteOrder() = runBlocking {
        seed(
            accountA,
            items = listOf(
                FavoriteRemoteItem(61, "第一篇"),
                FavoriteRemoteItem(62, "第二篇"),
                FavoriteRemoteItem(63, "第三篇"),
            ),
            folders = mapOf(0 to "全部", 2 to "自定义顺序"),
            memberships = mapOf(2 to listOf(63, 61, 62)),
        )

        assertEquals(listOf(61, 62, 63), load(accountA, folderId = 0).map { it.id })
        assertEquals(
            "每个文件夹各自维护同步下来的成员顺序",
            listOf(63, 61, 62),
            load(accountA, folderId = 2).map { it.id },
        )
    }

    @Test
    fun membershipForTheAllFolderIsIgnoredInsteadOfDuplicated() = runBlocking {
        seed(
            accountA,
            items = listOf(FavoriteRemoteItem(71, "唯一一条")),
            memberships = mapOf(0 to listOf(71), 2 to listOf(71)),
        )

        assertEquals(listOf(71), load(accountA, folderId = 0).map { it.id })
        assertEquals(listOf(71), load(accountA, folderId = 2).map { it.id })
    }
}
