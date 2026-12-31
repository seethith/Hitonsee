package com.par9uet.jm.favorites.data

import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.data.models.FavoriteSortOrder
import com.par9uet.jm.data.models.TagFilterLogic
import com.par9uet.jm.database.dao.FavoriteComicDao
import com.par9uet.jm.database.dao.FavoriteFolderDao
import com.par9uet.jm.database.dao.FavoriteMetadataTermDao
import com.par9uet.jm.database.model.FavoriteComicEntity
import com.par9uet.jm.favorites.model.FavoriteFolderPreview
import com.par9uet.jm.favorites.model.FavoriteLocalQuery
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Read-side implementation of the local Favorites snapshot. */
internal class FavoriteLocalQueryStore(
    private val comicDao: FavoriteComicDao,
    private val folderDao: FavoriteFolderDao,
    private val termDao: FavoriteMetadataTermDao,
) : FavoriteLocalQuery {
    override fun pagingSource(
        accountId: Int,
        blockedTagList: List<String>,
        searchText: String,
        selectedTags: Set<String>,
        selectedAuthors: Set<String>,
        folderId: Int,
        tagLogic: TagFilterLogic,
    ): PagingSource<Int, Comic> = pagingSourceWithOptions(
        accountId = accountId,
        blockedTagList = blockedTagList,
        searchText = searchText,
        selectedTags = selectedTags,
        selectedAuthors = selectedAuthors,
        folderId = folderId,
        tagLogic = tagLogic,
    )

    override fun pagingSourceWithOptions(
        accountId: Int,
        blockedTagList: List<String>,
        searchText: String,
        selectedTags: Set<String>,
        selectedAuthors: Set<String>,
        folderId: Int,
        tagLogic: TagFilterLogic,
        sortOrder: FavoriteSortOrder,
        excludedAlbumIds: Set<Int>,
    ): PagingSource<Int, Comic> = FavoriteComicPagingSource(
        comicDao.pagingSource(
            buildFavoritePagingQuery(
                accountId = accountId,
                blockedTagList = blockedTagList,
                searchText = searchText,
                selectedTags = selectedTags,
                selectedAuthors = selectedAuthors,
                folderId = folderId,
                tagLogic = tagLogic,
                sortOrder = sortOrder,
                excludedAlbumIds = excludedAlbumIds,
            )
        )
    )

    override fun observeFolders(accountId: Int): Flow<Map<String, String>> =
        folderDao.observeAll(accountId).map { folders ->
            linkedMapOf<String, String>().apply {
                put("0", folders.firstOrNull { it.folderId == 0 }?.name ?: "全部")
                folders.filter { it.folderId != 0 }
                    .forEach { put(it.folderId.toString(), it.name) }
            }
        }

    override fun observeFolderPreviews(accountId: Int): Flow<Map<Int, FavoriteFolderPreview>> =
        comicDao.observeFolderMembershipOrder(accountId).map { rows ->
            val byFolder = linkedMapOf<Int, MutableList<Int>>()
            val allDistinct = LinkedHashSet<Int>()
            for (row in rows) {
                byFolder.getOrPut(row.folderId) { mutableListOf() }.add(row.albumId)
                allDistinct.add(row.albumId)
            }
            buildMap {
                val allList = byFolder[0] ?: allDistinct.toList()
                put(
                    0,
                    FavoriteFolderPreview(
                        count = allDistinct.size.coerceAtLeast(allList.size),
                        coverComicIds = allList.take(3),
                    ),
                )
                for ((folderId, ids) in byFolder) {
                    if (folderId == 0) continue
                    put(
                        folderId,
                        FavoriteFolderPreview(
                            count = ids.size,
                            coverComicIds = ids.take(3),
                        ),
                    )
                }
            }
        }

    override fun observeIsFavorite(accountId: Int, albumId: Int): Flow<Boolean> =
        comicDao.observeFavoriteCount(accountId, albumId).map { it > 0 }

    override fun observeTagCounts(accountId: Int, folderId: Int): Flow<Map<String, Int>> =
        termDao.observeCounts(accountId, folderId, FAVORITE_TERM_TAG).map { counts ->
            counts.associate { it.value to it.count }
        }

    override fun observeAuthorCounts(accountId: Int, folderId: Int): Flow<Map<String, Int>> =
        termDao.observeCounts(accountId, folderId, FAVORITE_TERM_AUTHOR).map { counts ->
            counts.associate { it.value to it.count }
        }

    override fun observeMatchCount(
        accountId: Int,
        blockedTagList: List<String>,
        searchText: String,
        selectedTags: Set<String>,
        selectedAuthors: Set<String>,
        folderId: Int,
        tagLogic: TagFilterLogic,
    ): Flow<Int> = observeMatchCountWithOptions(
        accountId = accountId,
        blockedTagList = blockedTagList,
        searchText = searchText,
        selectedTags = selectedTags,
        selectedAuthors = selectedAuthors,
        folderId = folderId,
        tagLogic = tagLogic,
    )

    override fun observeMatchCountWithOptions(
        accountId: Int,
        blockedTagList: List<String>,
        searchText: String,
        selectedTags: Set<String>,
        selectedAuthors: Set<String>,
        folderId: Int,
        tagLogic: TagFilterLogic,
        excludedAlbumIds: Set<Int>,
    ): Flow<Int> = comicDao.observeMatchCount(
        buildFavoriteCountQuery(
            accountId = accountId,
            blockedTagList = blockedTagList,
            searchText = searchText,
            selectedTags = selectedTags,
            selectedAuthors = selectedAuthors,
            folderId = folderId,
            tagLogic = tagLogic,
            excludedAlbumIds = excludedAlbumIds,
        )
    )

    override suspend fun getCachedFolders(accountId: Int): Map<String, String> =
        folderDao.getAll(accountId).associate { it.folderId.toString() to it.name }
            .toMutableMap()
            .apply { putIfAbsent("0", "全部") }

    override suspend fun getComics(accountId: Int, albumIds: Collection<Int>): List<Comic> {
        val requestedIds = albumIds.distinct()
        if (accountId <= 0 || requestedIds.isEmpty()) return emptyList()
        val comicsById = requestedIds.chunked(500).flatMap { comicDao.getByIds(accountId, it) }
            .associateBy { it.albumId }
        return requestedIds.mapNotNull { comicsById[it]?.toComic() }
    }

    override suspend fun getAllAlbumIds(accountId: Int): Set<Int> {
        if (accountId <= 0) return emptySet()
        return comicDao.getAllAlbumIds(accountId).toSet()
    }

    override suspend fun getMatchingAlbumIds(
        accountId: Int,
        blockedTagList: List<String>,
        searchText: String,
        selectedTags: Set<String>,
        selectedAuthors: Set<String>,
        folderId: Int,
        tagLogic: TagFilterLogic,
        sortOrder: FavoriteSortOrder,
        excludedAlbumIds: Set<Int>,
    ): List<Int> {
        if (accountId <= 0) return emptyList()
        return comicDao.getMatchingAlbumIds(
            buildFavoriteIdsQuery(
                accountId = accountId,
                blockedTagList = blockedTagList,
                searchText = searchText,
                selectedTags = selectedTags,
                selectedAuthors = selectedAuthors,
                folderId = folderId,
                tagLogic = tagLogic,
                sortOrder = sortOrder,
                excludedAlbumIds = excludedAlbumIds,
            )
        )
    }

}

/** Maps Room favorite rows to [Comic] inside L4 so presentation never sees entities. */
private class FavoriteComicPagingSource(
    private val localSource: PagingSource<Int, FavoriteComicEntity>,
) : PagingSource<Int, Comic>() {
    init {
        localSource.registerInvalidatedCallback { invalidate() }
        registerInvalidatedCallback { localSource.invalidate() }
    }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Comic> =
        when (val result = localSource.load(params)) {
            is LoadResult.Error -> LoadResult.Error(result.throwable)
            is LoadResult.Invalid -> LoadResult.Invalid()
            is LoadResult.Page -> LoadResult.Page(
                // 去重主防线在 SQL GROUP BY；这里只做实体→领域映射。
                data = result.data.map { it.toComic() },
                prevKey = result.prevKey,
                nextKey = result.nextKey,
                itemsBefore = result.itemsBefore,
                itemsAfter = result.itemsAfter,
            )
        }

    override fun getRefreshKey(state: PagingState<Int, Comic>): Int? {
        val anchor = state.anchorPosition ?: return null
        val firstPage = state.pages.firstOrNull() ?: return null
        // Without placeholders, the anchor is relative to the currently presented window.
        val firstOffset = if (state.config.enablePlaceholders) 0 else firstPage.itemsBefore.coerceAtLeast(0)
        val anchoredRow = firstOffset + anchor
        return (anchoredRow - state.config.initialLoadSize / 2).coerceAtLeast(0)
    }
}
