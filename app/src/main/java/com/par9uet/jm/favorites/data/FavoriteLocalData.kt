package com.par9uet.jm.favorites.data

import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.favorites.data.FavoriteMetadataPayload
import com.par9uet.jm.favorites.data.FavoriteRemoteItem
import com.par9uet.jm.favorites.data.FavoriteSyncDelta

/** L4 mutation capabilities for the Room-backed local Favorites snapshot. */
interface FavoriteLocalMutation {
    suspend fun addFromComic(accountId: Int, comic: Comic, folderId: Int = 0, confirmedRemote: Boolean = false)

    suspend fun remove(accountId: Int, albumIds: Collection<Int>, confirmedRemote: Boolean = false)

    /** Records a confirmed collection while preserving the cached comic and any known folders. */
    suspend fun acknowledgeCollected(accountId: Int, albumId: Int, fallbackComic: Comic?)

    suspend fun moveToFolder(accountId: Int, albumId: Int, folderId: Int)

    suspend fun cacheFolder(accountId: Int, folderId: Int, name: String)

    suspend fun cacheFolders(accountId: Int, folders: Map<Int, String>) {
        folders.forEach { (folderId, name) -> cacheFolder(accountId, folderId, name) }
    }

    suspend fun removeFolder(accountId: Int, folderId: Int)

    suspend fun renameFolder(accountId: Int, folderId: Int, name: String)
}

/** L4 snapshot operations used by the complete synchronization molecule. */
interface FavoriteLocalSync {
    /** A completed full snapshot is the per-account cache initialization marker. */
    suspend fun hasFullSnapshot(accountId: Int): Boolean

    /** Most recent successful completion across every folder of this account. */
    suspend fun lastSuccessfulSyncAt(accountId: Int): Long?

    /** The unfiltered membership order for the selected scope, independent of the visible grid. */
    suspend fun getScopeAlbumIds(accountId: Int, scopeFolderId: Int): List<Int>

    suspend fun getProtectedMemberships(accountId: Int, atMillis: Long): Map<Int, Boolean> = emptyMap()

    suspend fun reconcileLightweightSnapshot(
        accountId: Int,
        scopeFolderId: Int,
        remoteItems: List<FavoriteRemoteItem>,
        remoteFolders: Map<Int, String>,
        syncedAt: Long,
        earlyAddedIds: Set<Int> = emptySet(),
        confirmedMemberships: Map<Int, FavoriteMembershipEvidence> = emptyMap(),
        ignoreReceiptsBeforeMillis: Long? = null,
    ): FavoriteSyncDelta

    /**
     * Reconciles a verified incremental prefix (from early-stop pagination) without deleting or
     * altering cached tail items whose membership and order were mathematically verified.
     */
    suspend fun reconcileIncrementalPrefix(
        accountId: Int,
        scopeFolderId: Int,
        prefixItems: List<FavoriteRemoteItem>,
        expectedTailOrder: List<Int>,
        remoteFolders: Map<Int, String>,
        syncedAt: Long,
        earlyAddedIds: Set<Int> = emptySet(),
        ignoreReceiptsBeforeMillis: Long? = null,
    ): FavoriteSyncDelta

    /** Makes verified all-favorites items browsable and returns the IDs inserted in display order. */
    suspend fun mergeIncompleteSnapshot(
        accountId: Int,
        scopeFolderId: Int,
        remoteItems: List<FavoriteRemoteItem>,
        syncedAt: Long,
        insertAtFront: Boolean = false,
    ): List<Int>

    suspend fun replaceAllSnapshot(
        accountId: Int,
        remoteItems: List<FavoriteRemoteItem>,
        remoteFolders: Map<Int, String>,
        metadata: List<FavoriteMetadataPayload>,
        syncedAt: Long,
        forceRefreshedAt: Long,
        folderMemberships: Map<Int, List<Int>> = emptyMap(),
        ignoreReceiptsBeforeMillis: Long? = null,
    )

    suspend fun applyMetadata(accountId: Int, payloads: List<FavoriteMetadataPayload>, syncedAt: Long)

    suspend fun countInScope(accountId: Int, scopeFolderId: Int): Int

    suspend fun markSyncSuccess(accountId: Int, scopeFolderId: Int, syncedAt: Long)
}
