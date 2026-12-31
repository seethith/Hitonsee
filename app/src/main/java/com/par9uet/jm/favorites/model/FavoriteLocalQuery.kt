package com.par9uet.jm.favorites.model

import androidx.paging.PagingSource
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.data.models.FavoriteSortOrder
import com.par9uet.jm.data.models.TagFilterLogic
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** 收藏夹可视化封面叠卡预览摘要：该夹本数 + 前 3 本代表封面 ID。 */
data class FavoriteFolderPreview(
    val count: Int = 0,
    val coverComicIds: List<Int> = emptyList(),
)

/** L4 query capabilities for the Room-backed local Favorites snapshot. */
interface FavoriteLocalQuery {
    fun pagingSource(
        accountId: Int,
        blockedTagList: List<String>,
        searchText: String,
        selectedTags: Set<String>,
        selectedAuthors: Set<String>,
        folderId: Int,
        tagLogic: TagFilterLogic,
    ): PagingSource<Int, Comic>

    fun pagingSourceWithOptions(
        accountId: Int,
        blockedTagList: List<String>,
        searchText: String,
        selectedTags: Set<String>,
        selectedAuthors: Set<String>,
        folderId: Int,
        tagLogic: TagFilterLogic,
        sortOrder: FavoriteSortOrder = FavoriteSortOrder.DEFAULT,
        excludedAlbumIds: Set<Int> = emptySet(),
    ): PagingSource<Int, Comic> = pagingSource(
        accountId = accountId,
        blockedTagList = blockedTagList,
        searchText = searchText,
        selectedTags = selectedTags,
        selectedAuthors = selectedAuthors,
        folderId = folderId,
        tagLogic = tagLogic,
    )

    fun observeFolders(accountId: Int): Flow<Map<String, String>>

    fun observeFolderPreviews(accountId: Int): Flow<Map<Int, FavoriteFolderPreview>> = flowOf(emptyMap())

    /**
     * 本地收藏快照里是否有这本漫画。
     *
     * 「已收藏」的唯一判据就是它：云端详情里的 `is_favorite` 在多端互踢、换设备或同步
     * 落后时都会与本地不一致，照它显示会出现「明明收藏了却显示未收藏」。
     */
    fun observeIsFavorite(accountId: Int, albumId: Int): Flow<Boolean>

    fun observeTagCounts(accountId: Int, folderId: Int): Flow<Map<String, Int>>

    fun observeAuthorCounts(accountId: Int, folderId: Int): Flow<Map<String, Int>>

    fun observeMatchCount(
        accountId: Int,
        blockedTagList: List<String>,
        searchText: String,
        selectedTags: Set<String>,
        selectedAuthors: Set<String>,
        folderId: Int,
        tagLogic: TagFilterLogic,
    ): Flow<Int>

    fun observeMatchCountWithOptions(
        accountId: Int,
        blockedTagList: List<String>,
        searchText: String,
        selectedTags: Set<String>,
        selectedAuthors: Set<String>,
        folderId: Int,
        tagLogic: TagFilterLogic,
        excludedAlbumIds: Set<Int> = emptySet(),
    ): Flow<Int> = observeMatchCount(
        accountId = accountId,
        blockedTagList = blockedTagList,
        searchText = searchText,
        selectedTags = selectedTags,
        selectedAuthors = selectedAuthors,
        folderId = folderId,
        tagLogic = tagLogic,
    )

    suspend fun getCachedFolders(accountId: Int): Map<String, String>

    suspend fun getComics(accountId: Int, albumIds: Collection<Int>): List<Comic>

    suspend fun getAllAlbumIds(accountId: Int): Set<Int> = emptySet()

    suspend fun getMatchingAlbumIds(
        accountId: Int,
        blockedTagList: List<String>,
        searchText: String,
        selectedTags: Set<String>,
        selectedAuthors: Set<String>,
        folderId: Int,
        tagLogic: TagFilterLogic,
        sortOrder: FavoriteSortOrder = FavoriteSortOrder.DEFAULT,
        excludedAlbumIds: Set<Int> = emptySet(),
    ): List<Int> = emptyList()

}
