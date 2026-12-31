package com.par9uet.jm.favorites.data

import android.os.SystemClock
import androidx.room.withTransaction
import com.par9uet.jm.database.AppDatabase
import com.par9uet.jm.database.dao.FavoriteComicDao
import com.par9uet.jm.database.dao.FavoriteFolderDao
import com.par9uet.jm.database.dao.FavoriteFolderMembershipDao
import com.par9uet.jm.database.dao.FavoriteMetadataDao
import com.par9uet.jm.database.dao.FavoriteMetadataTermDao
import com.par9uet.jm.database.dao.FavoriteSyncStateDao
import com.par9uet.jm.database.model.FavoriteFolderEntity
import com.par9uet.jm.database.model.FavoriteFolderMembershipEntity
import com.par9uet.jm.database.model.FavoriteMembershipReceipt
import com.par9uet.jm.database.model.FavoriteSyncStateEntity
import com.par9uet.jm.utils.log

private const val FAVORITE_RECEIPT_WINDOW_MS = 3 * 60_000L

/** Snapshot reconciliation used by the complete Favorites synchronization molecule. */
internal class FavoriteLocalSyncStore(
    private val database: AppDatabase,
    private val comicDao: FavoriteComicDao,
    private val folderDao: FavoriteFolderDao,
    private val membershipDao: FavoriteFolderMembershipDao,
    private val metadataDao: FavoriteMetadataDao,
    private val termDao: FavoriteMetadataTermDao,
    private val syncStateDao: FavoriteSyncStateDao,
) : FavoriteLocalSync {
    override suspend fun hasFullSnapshot(accountId: Int): Boolean =
        syncStateDao.get(accountId, FAVORITE_SCOPE_ALL)?.lastForceRefreshAt?.let { it > 0L } == true

    override suspend fun lastSuccessfulSyncAt(accountId: Int): Long? =
        syncStateDao.lastSuccessfulSyncAt(accountId)

    override suspend fun getScopeAlbumIds(accountId: Int, scopeFolderId: Int): List<Int> =
        membershipDao.getAlbumIds(accountId, scopeFolderId)

    override suspend fun getProtectedMemberships(accountId: Int, atMillis: Long): Map<Int, Boolean> =
        database.favoriteMembershipReceiptDao().getAll(accountId)
            .filter { atMillis - it.acknowledgedAt < FAVORITE_RECEIPT_WINDOW_MS }
            .associate { it.albumId to it.collected }

    override suspend fun reconcileLightweightSnapshot(
        accountId: Int,
        scopeFolderId: Int,
        remoteItems: List<FavoriteRemoteItem>,
        remoteFolders: Map<Int, String>,
        syncedAt: Long,
        earlyAddedIds: Set<Int>,
        confirmedMemberships: Map<Int, FavoriteMembershipEvidence>,
        ignoreReceiptsBeforeMillis: Long?,
    ): FavoriteSyncDelta {
        val transactionStartedAt = SystemClock.elapsedRealtime()
        val delta = database.withTransaction {
            val receipts = activeReceipts(accountId, syncedAt, ignoreReceiptsBeforeMillis).toMutableMap()
            if (scopeFolderId == FAVORITE_SCOPE_ALL && confirmedMemberships.isNotEmpty()) {
                val remoteIds = remoteItems.mapTo(hashSetOf()) { it.albumId }
                for ((id, proof) in confirmedMemberships) {
                    if ((id in remoteIds) != proof.collected ||
                        (receipts[id]?.acknowledgedAt ?: Long.MIN_VALUE) >= proof.checkedAt
                    ) continue
                    val receipt = FavoriteMembershipReceipt(accountId, id, proof.collected, proof.checkedAt)
                    database.favoriteMembershipReceiptDao().upsert(receipt)
                    receipts[id] = receipt
                }
            }
            val remoteById = remoteItems.filterNot { receipts[it.albumId]?.collected == false }
                .distinctBy { it.albumId }.associateBy { it.albumId }
            val oldScopeOrder = getScopeAlbumIds(accountId, scopeFolderId)
            val oldScopeIds = oldScopeOrder.toSet()
            val retained = oldScopeOrder.filter { it !in remoteById && receipts[it]?.collected == true }
            val scopeOrder = retained + remoteById.keys
            val scopeOrderById = scopeOrder.withIndex().associate { it.value to it.index }
            val removedIds = oldScopeIds - scopeOrderById.keys
            val updateGlobalOrder = scopeFolderId == FAVORITE_SCOPE_ALL
            val existing = remoteById.keys.chunked(500).flatMap { comicDao.getByIds(accountId, it) }.associateBy { it.albumId }
            val planned = planFavoriteSync(oldScopeIds, existing - earlyAddedIds, remoteById.values.toList())
            val existingMetadataById = if (remoteById.isEmpty()) {
                emptyMap()
            } else {
                remoteById.keys.chunked(500).flatMap { metadataDao.getByIds(accountId, it) }.associateBy { it.albumId }
            }
            val incompleteMetadataIds = remoteById.values
                .filter { item ->
                    val local = existing[item.albumId]
                    local?.metadataComplete != true &&
                        (local == null || !local.matchesLightweight(item))
                }
                .map { it.albumId }
            val existingTermsByAlbum = if (incompleteMetadataIds.isEmpty()) {
                emptyMap()
            } else {
                incompleteMetadataIds.chunked(500).flatMap { termDao.getForAlbums(accountId, it) }
                    .groupBy { it.albumId }
            }

            if (oldScopeOrder != scopeOrder) {
                if (scopeFolderId == FAVORITE_SCOPE_ALL && removedIds.isNotEmpty()) {
                    // The all-favorites snapshot is authoritative. Remove memberships in every
                    // folder only after all remote pages have completed successfully.
                    removedIds.chunked(500).forEach { membershipDao.deleteForAlbums(accountId, it) }
                } else {
                    membershipDao.deleteForScope(accountId, scopeFolderId)
                }
                val memberships = scopeOrder.mapIndexed { index, albumId ->
                    FavoriteFolderMembershipEntity(
                        accountId = accountId,
                        folderId = scopeFolderId,
                        albumId = albumId,
                        remoteOrder = index,
                        lastSyncedAt = syncedAt,
                    )
                }
                if (memberships.isNotEmpty()) membershipDao.upsertAll(memberships)
            }

            remoteById.values.forEach { item ->
                val local = existing[item.albumId]
                // Keep the last complete metadata while a refresh is in flight. If a normal
                // metadata request fails, the previous filter/index state remains usable and
                // the next sync will schedule the item again from the lightweight diff.
                val keepFullMetadata = local?.metadataComplete == true
                val order = resolveGlobalOrderAfterScopeSync(
                    scopeFolderId = scopeFolderId,
                    scopeIndex = scopeOrderById.getValue(item.albumId),
                    existingGlobalOrder = local?.lastFavoriteOrder ?: 0,
                )
                val lightweightChanged = local == null || !local.matchesLightweight(item)
                val orderChanged = updateGlobalOrder && local != null && local.lastFavoriteOrder != order
                val shouldUpdateComic = lightweightChanged || orderChanged
                if (shouldUpdateComic) {
                    val nextComic = item.toComicEntity(
                        accountId = accountId,
                        order = order,
                        syncedAt = syncedAt,
                        existing = local,
                        keepFullMetadata = keepFullMetadata,
                    )
                    // List metadata may differ from the retained detail metadata. Only the
                    // merged row, not that remote difference, can justify invalidating Paging.
                    if (local == null || !local.sameSnapshotContent(nextComic)) {
                        comicDao.upsert(nextComic)
                    }
                }
                if (!keepFullMetadata && lightweightChanged) {
                    val nextMetadata = item.toIncompleteMetadata(accountId, syncedAt)
                    val currentMetadata = existingMetadataById[item.albumId]
                    if (currentMetadata == null || !currentMetadata.sameSnapshotContent(nextMetadata)) {
                        metadataDao.upsert(nextMetadata)
                    }
                    val nextTerms = item.toTerms(accountId)
                    if (existingTermsByAlbum[item.albumId].orEmpty().toSet() != nextTerms.toSet()) {
                        termDao.replaceTerms(accountId, item.albumId, nextTerms)
                    }
                }
            }
            updateFolders(
                accountId = accountId,
                remoteFolders = remoteFolders,
                syncedAt = syncedAt,
                removeMissing = scopeFolderId == FAVORITE_SCOPE_ALL,
            )
            comicDao.deleteOrphans(accountId)
            metadataDao.deleteOrphans(accountId)
            termDao.deleteOrphans(accountId)
            planned.copy(removed = (removedIds - earlyAddedIds).size, unchanged = planned.unchanged + retained.size)
        }
        log(
            "FavoritesStore",
            "reconcile account=$accountId folder=$scopeFolderId remote=${remoteItems.size} " +
                "transaction=${SystemClock.elapsedRealtime() - transactionStartedAt}ms",
        )

        return delta
    }

    override suspend fun reconcileIncrementalPrefix(
        accountId: Int,
        scopeFolderId: Int,
        prefixItems: List<FavoriteRemoteItem>,
        expectedTailOrder: List<Int>,
        remoteFolders: Map<Int, String>,
        syncedAt: Long,
        earlyAddedIds: Set<Int>,
        ignoreReceiptsBeforeMillis: Long?,
    ): FavoriteSyncDelta {
        val transactionStartedAt = SystemClock.elapsedRealtime()
        val delta = database.withTransaction {
            val receipts = activeReceipts(accountId, syncedAt, ignoreReceiptsBeforeMillis)
            val prefixById = prefixItems.filterNot { receipts[it.albumId]?.collected == false }
                .distinctBy { it.albumId }.associateBy { it.albumId }
            val tailSet = expectedTailOrder.toHashSet()
            val newPrefixIds = prefixById.keys.filter { it !in tailSet }
            val scopeOrder = newPrefixIds + expectedTailOrder
            val scopeOrderById = scopeOrder.withIndex().associate { it.value to it.index }
            val oldScopeOrder = getScopeAlbumIds(accountId, scopeFolderId)
            val preStageScopeIds = oldScopeOrder.toSet() - earlyAddedIds
            val updateGlobalOrder = scopeFolderId == FAVORITE_SCOPE_ALL
            val existing = prefixById.keys.chunked(500).flatMap { comicDao.getByIds(accountId, it) }
                .associateBy { it.albumId }
            val planned = planFavoriteSync(preStageScopeIds, existing - earlyAddedIds, prefixById.values.toList())
            val existingMetadataById = if (prefixById.isEmpty()) {
                emptyMap()
            } else {
                prefixById.keys.chunked(500).flatMap { metadataDao.getByIds(accountId, it) }.associateBy { it.albumId }
            }
            val incompleteMetadataIds = prefixById.values
                .filter { item ->
                    val local = existing[item.albumId]
                    local?.metadataComplete != true &&
                        (local == null || !local.matchesLightweight(item))
                }
                .map { it.albumId }
            val existingTermsByAlbum = if (incompleteMetadataIds.isEmpty()) {
                emptyMap()
            } else {
                incompleteMetadataIds.chunked(500).flatMap { termDao.getForAlbums(accountId, it) }
                    .groupBy { it.albumId }
            }

            if (oldScopeOrder != scopeOrder || earlyAddedIds.isNotEmpty()) {
                membershipDao.deleteForScope(accountId, scopeFolderId)
                val memberships = scopeOrder.mapIndexed { index, albumId ->
                    FavoriteFolderMembershipEntity(
                        accountId = accountId,
                        folderId = scopeFolderId,
                        albumId = albumId,
                        remoteOrder = index,
                        lastSyncedAt = syncedAt,
                    )
                }
                if (memberships.isNotEmpty()) membershipDao.upsertAll(memberships)
            }

            prefixById.values.forEach { item ->
                val local = existing[item.albumId]
                val keepFullMetadata = local?.metadataComplete == true
                val order = resolveGlobalOrderAfterScopeSync(
                    scopeFolderId = scopeFolderId,
                    scopeIndex = scopeOrderById.getValue(item.albumId),
                    existingGlobalOrder = local?.lastFavoriteOrder ?: 0,
                )
                val lightweightChanged = local == null || !local.matchesLightweight(item)
                val orderChanged = updateGlobalOrder && local != null && local.lastFavoriteOrder != order
                if (lightweightChanged || orderChanged) {
                    val nextComic = item.toComicEntity(
                        accountId = accountId,
                        order = order,
                        syncedAt = syncedAt,
                        existing = local,
                        keepFullMetadata = keepFullMetadata,
                    )
                    if (local == null || !local.sameSnapshotContent(nextComic)) {
                        comicDao.upsert(nextComic)
                    }
                }
                if (!keepFullMetadata && lightweightChanged) {
                    val nextMetadata = item.toIncompleteMetadata(accountId, syncedAt)
                    val currentMetadata = existingMetadataById[item.albumId]
                    if (currentMetadata == null || !currentMetadata.sameSnapshotContent(nextMetadata)) {
                        metadataDao.upsert(nextMetadata)
                    }
                    val nextTerms = item.toTerms(accountId)
                    if (existingTermsByAlbum[item.albumId].orEmpty().toSet() != nextTerms.toSet()) {
                        termDao.replaceTerms(accountId, item.albumId, nextTerms)
                    }
                }
            }
            updateFolders(
                accountId = accountId,
                remoteFolders = remoteFolders,
                syncedAt = syncedAt,
                removeMissing = scopeFolderId == FAVORITE_SCOPE_ALL,
            )
            val untouchedTailCount = (expectedTailOrder.size - prefixById.keys.count { it in tailSet }).coerceAtLeast(0)
            planned.copy(removed = 0, unchanged = planned.unchanged + untouchedTailCount)
        }
        log(
            "FavoritesStore",
            "reconcileIncremental account=$accountId folder=$scopeFolderId prefix=${prefixItems.size} " +
                "tail=${expectedTailOrder.size} transaction=${SystemClock.elapsedRealtime() - transactionStartedAt}ms",
        )
        return delta
    }

    override suspend fun replaceAllSnapshot(
        accountId: Int,
        remoteItems: List<FavoriteRemoteItem>,
        remoteFolders: Map<Int, String>,
        metadata: List<FavoriteMetadataPayload>,
        syncedAt: Long,
        forceRefreshedAt: Long,
        folderMemberships: Map<Int, List<Int>>,
        ignoreReceiptsBeforeMillis: Long?,
    ) {
        val metadataById = metadata.associateBy { it.albumId }
        val transactionStartedAt = SystemClock.elapsedRealtime()
        database.withTransaction {
            val receipts = activeReceipts(accountId, syncedAt, ignoreReceiptsBeforeMillis)
            val remoteIds = remoteItems.mapTo(hashSetOf()) { it.albumId }
            val remoteById = remoteItems.filterNot { receipts[it.albumId]?.collected == false }
                .distinctBy { it.albumId }.associateBy { it.albumId }
            val existingMemberships = membershipDao.getAll(accountId)
            val retained = existingMemberships.filter { it.albumId !in remoteIds && receipts[it.albumId]?.collected == true }
                .groupBy { it.folderId }
            val globalOrder = retained[FAVORITE_SCOPE_ALL].orEmpty().map { it.albumId } + remoteById.keys
            val desiredMemberships = buildList {
                globalOrder.forEachIndexed { index, id ->
                    add(FavoriteFolderMembershipEntity(accountId, FAVORITE_SCOPE_ALL, id, index, syncedAt))
                }
                val customFolders = (folderMemberships.keys + retained.keys).filter { it > FAVORITE_SCOPE_ALL }.distinct()
                for (folderId in customFolders) {
                    val ids = retained[folderId].orEmpty().map { it.albumId } +
                        folderMemberships[folderId].orEmpty().filter { it in remoteById }.distinct()
                    ids.forEachIndexed { index, id ->
                        add(FavoriteFolderMembershipEntity(accountId, folderId, id, index, syncedAt))
                    }
                }
            }
            val retainedGlobalCount = retained[FAVORITE_SCOPE_ALL].orEmpty().size
            val membershipChanged = existingMemberships.map { it.copy(lastSyncedAt = 0L) }.toSet() !=
                desiredMemberships.map { it.copy(lastSyncedAt = 0L) }.toSet()
            if (membershipChanged) {
                membershipDao.deleteAll(accountId)
                if (desiredMemberships.isNotEmpty()) membershipDao.upsertAll(desiredMemberships)
            }

            val existingComics = comicDao.getAll(accountId).associateBy { it.albumId }
            val existingMetadata = metadataDao.getAll(accountId).associateBy { it.albumId }
            val existingTermsByAlbum = termDao.getAll(accountId).groupBy { it.albumId }
            remoteById.values.forEachIndexed { index, item ->
                val current = existingComics[item.albumId]
                val full = metadataById[item.albumId]
                val keepFullMetadata = current?.metadataComplete == true
                val base = item.toComicEntity(
                    accountId = accountId,
                    order = index + retainedGlobalCount,
                    syncedAt = syncedAt,
                    existing = current,
                    keepFullMetadata = keepFullMetadata,
                )
                val nextComic = if (full == null) base else base.copy(
                    authorList = full.authors.normalized(),
                    tagList = full.tags.normalized().ifEmpty { item.categoryTags() },
                    roleList = full.roles.normalized(),
                    workList = full.works.normalized(),
                    title = full.title.ifBlank { item.title },
                    description = full.description,
                    metadataComplete = true,
                    metadataUpdatedAt = syncedAt,
                )
                if (current == null || !current.sameSnapshotContent(nextComic)) comicDao.upsert(nextComic)
                if (full == null && keepFullMetadata) return@forEachIndexed
                val nextMetadata = full?.toEntity(accountId, syncedAt) ?: item.toIncompleteMetadata(accountId, syncedAt)
                val previousMetadata = existingMetadata[item.albumId]
                if (previousMetadata == null || !previousMetadata.sameSnapshotContent(nextMetadata)) {
                    metadataDao.upsert(nextMetadata)
                }
                val nextTerms = full?.toTerms(accountId, item) ?: item.toTerms(accountId)
                if (existingTermsByAlbum[item.albumId].orEmpty().toSet() != nextTerms.toSet()) {
                    termDao.replaceTerms(accountId, item.albumId, nextTerms)
                }
            }
            updateFolders(accountId, remoteFolders, syncedAt)
            comicDao.deleteOrphans(accountId)
            metadataDao.deleteOrphans(accountId)
            termDao.deleteOrphans(accountId)
            syncStateDao.upsert(
                FavoriteSyncStateEntity(
                    accountId = accountId,
                    scopeFolderId = FAVORITE_SCOPE_ALL,
                    lastSuccessfulSyncAt = syncedAt,
                    lastForceRefreshAt = forceRefreshedAt,
                    generation = syncedAt,
                )
            )
        }
        log(
            "FavoritesStore",
            "force replace account=$accountId remote=${remoteItems.size} " +
                "transaction=${SystemClock.elapsedRealtime() - transactionStartedAt}ms",
        )
    }

    override suspend fun countInScope(accountId: Int, scopeFolderId: Int): Int =
        comicDao.countInFolder(accountId, scopeFolderId)

    override suspend fun mergeIncompleteSnapshot(
        accountId: Int,
        scopeFolderId: Int,
        remoteItems: List<FavoriteRemoteItem>,
        syncedAt: Long,
        insertAtFront: Boolean,
    ): List<Int> {
        if (scopeFolderId != FAVORITE_SCOPE_ALL || remoteItems.isEmpty()) return emptyList()
        return database.withTransaction {
            val receipts = activeReceipts(accountId, syncedAt)
            val cached = membershipDao.getAlbumIds(accountId, scopeFolderId).toHashSet()
            val additions = remoteItems.filter { receipts[it.albumId]?.collected != false && cached.add(it.albumId) }
            if (additions.isEmpty()) return@withTransaction emptyList()
            val firstOrder = if (insertAtFront) {
                membershipDao.minRemoteOrder(accountId, scopeFolderId) - additions.size
            } else {
                membershipDao.maxRemoteOrder(accountId, scopeFolderId) + 1
            }
            val existing = additions.map { it.albumId }.chunked(500)
                .flatMap { comicDao.getByIds(accountId, it) }.mapTo(hashSetOf()) { it.albumId }
            val memberships = additions.mapIndexed { index, item ->
                val order = firstOrder + index
                if (item.albumId !in existing) {
                    comicDao.upsert(item.toComicEntity(accountId, order, syncedAt, existing = null, keepFullMetadata = false))
                    metadataDao.upsert(item.toIncompleteMetadata(accountId, syncedAt))
                    termDao.replaceTerms(accountId, item.albumId, item.toTerms(accountId))
                }
                FavoriteFolderMembershipEntity(accountId, scopeFolderId, item.albumId, order, syncedAt)
            }
            membershipDao.upsertAll(memberships)
            memberships.map { it.albumId }
        }
    }

    /** Recently confirmed membership takes precedence over a possibly lagging list on any mirror. */
    private suspend fun activeReceipts(
        accountId: Int,
        syncedAt: Long,
        ignoreBeforeMillis: Long? = null,
    ): Map<Int, FavoriteMembershipReceipt> {
        val dao = database.favoriteMembershipReceiptDao()
        val (active, expired) = dao.getAll(accountId).partition {
            syncedAt - it.acknowledgedAt < FAVORITE_RECEIPT_WINDOW_MS &&
                (ignoreBeforeMillis == null || it.acknowledgedAt >= ignoreBeforeMillis)
        }
        expired.map { it.albumId }.chunked(500).forEach { dao.deleteByIds(accountId, it) }
        return active.associateBy { it.albumId }
    }

    override suspend fun applyMetadata(accountId: Int, payloads: List<FavoriteMetadataPayload>, syncedAt: Long) {
        if (payloads.isEmpty()) return
        database.withTransaction {
            for (payload in payloads) {
                applyMetadataToComic(accountId, payload, syncedAt)
            }
        }
    }

    private suspend fun applyMetadataToComic(accountId: Int, payload: FavoriteMetadataPayload, syncedAt: Long) {
        val existing = comicDao.getByIds(accountId, listOf(payload.albumId)).firstOrNull() ?: return
        val nextComic = existing.copy(
            title = payload.title.ifBlank { existing.title },
            description = payload.description,
            authorList = payload.authors.normalized(),
            tagList = payload.tags.normalized().ifEmpty { existing.categoryTags() },
            roleList = payload.roles.normalized(),
            workList = payload.works.normalized(),
            metadataComplete = true,
            metadataUpdatedAt = syncedAt,
        )
        if (!existing.sameSnapshotContent(nextComic)) comicDao.upsert(nextComic)

        val nextMetadata = payload.toEntity(accountId, syncedAt)
        val existingMetadata = metadataDao.getByIds(accountId, listOf(payload.albumId)).firstOrNull()
        if (existingMetadata == null || !existingMetadata.sameSnapshotContent(nextMetadata)) {
            metadataDao.upsert(nextMetadata)
        }

        val nextTerms = payload.toTerms(accountId, existing.toRemoteItem())
        val existingTerms = termDao.getForAlbums(accountId, listOf(payload.albumId)).toSet()
        if (existingTerms != nextTerms.toSet()) {
            termDao.replaceTerms(accountId, payload.albumId, nextTerms)
        }
    }

    override suspend fun markSyncSuccess(accountId: Int, scopeFolderId: Int, syncedAt: Long) {
        val previous = syncStateDao.get(accountId, scopeFolderId)
        syncStateDao.upsert(
            FavoriteSyncStateEntity(
                accountId = accountId,
                scopeFolderId = scopeFolderId,
                lastSuccessfulSyncAt = syncedAt,
                lastForceRefreshAt = previous?.lastForceRefreshAt ?: 0L,
                generation = syncedAt,
            )
        )
    }

    private suspend fun updateFolders(
        accountId: Int,
        remoteFolders: Map<Int, String>,
        syncedAt: Long,
        removeMissing: Boolean = true,
    ) {
        if (remoteFolders.isEmpty()) return
        val normalized = remoteFolders.toMutableMap().apply { putIfAbsent(0, "全部") }
        val existingById = folderDao.getAll(accountId).associateBy { it.folderId }
        val changed = normalized.mapNotNull { (id, name) ->
            val next = FavoriteFolderEntity(accountId, id, name, syncedAt)
            next.takeUnless { existingById[id]?.sameSnapshotContent(next) == true }
        }
        if (changed.isNotEmpty()) folderDao.upsertAll(changed)
        val oldIds = existingById.keys
        val removed = if (removeMissing) oldIds - normalized.keys else emptySet()
        if (removed.isNotEmpty()) {
            folderDao.deleteByIds(accountId, removed.toList())
            removed.filter { it != FAVORITE_SCOPE_ALL }
                .forEach { membershipDao.deleteForScope(accountId, it) }
        }
    }
}
