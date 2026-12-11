package com.par9uet.jm.favorites.usecase

import android.os.SystemClock
import com.par9uet.jm.BuildConfig
import com.par9uet.jm.favorites.data.FavoriteLocalSync
import com.par9uet.jm.favorites.data.FavoriteRemoteQuery
import com.par9uet.jm.favorites.data.FavoriteRemotePage
import com.par9uet.jm.favorites.data.FavoritePageBatchReader
import com.par9uet.jm.favorites.data.FavoriteSyncDelta
import com.par9uet.jm.favorites.data.IncompleteFavoriteSnapshotException
import com.par9uet.jm.favorites.data.causeChainText
import com.par9uet.jm.favorites.data.readFavoriteSnapshotPages
import com.par9uet.jm.favorites.data.readFavoritePageBatch
import com.par9uet.jm.favorites.data.toFavoriteSyncError
import com.par9uet.jm.core.network.NetWorkResult
import com.par9uet.jm.core.network.FavoriteSnapshotIncompleteReason
import com.par9uet.jm.core.network.FavoriteRefreshRecheck
import com.par9uet.jm.core.network.FavoriteTraceScope
import com.par9uet.jm.core.network.NetworkTestOperation
import com.par9uet.jm.core.network.NetworkTestOutcome
import com.par9uet.jm.core.network.NetworkTestTrace
import com.par9uet.jm.favorites.data.FAVORITE_SCOPE_ALL
import com.par9uet.jm.favorites.data.FavoriteMetadataPayload
import com.par9uet.jm.favorites.data.FavoriteMembershipEvidence
import com.par9uet.jm.favorites.data.FavoriteRemoteItem
import com.par9uet.jm.favorites.model.FavoriteSyncProgress
import com.par9uet.jm.favorites.model.FavoriteSyncReport
import com.par9uet.jm.favorites.model.FavoriteCloudRefreshBaseline
import com.par9uet.jm.favorites.model.FavoriteSession
import com.par9uet.jm.favorites.model.FavoriteSessionSnapshot
import com.par9uet.jm.utils.log
import com.par9uet.jm.utils.logError
import kotlinx.coroutines.CancellationException
import com.par9uet.jm.core.concurrent.backgroundIoDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Coordinates persistent favorite synchronization without owning favorite persistence. */
class SyncFavorites(
    private val remoteQuery: FavoriteRemoteQuery,
    private val localSync: FavoriteLocalSync,
    private val session: FavoriteSession,
    private val wallTimeMillis: () -> Long = System::currentTimeMillis,
    private val elapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
) {
    private data class RemoteFavoriteSnapshot(
        val items: List<FavoriteRemoteItem>,
        val declaredCount: Int,
        val folders: Map<Int, String>,
        val firstPageIds: List<Int>,
        val folderMemberships: Map<Int, List<Int>> = emptyMap(),
        val isIncrementalPrefix: Boolean = false,
    )

    private data class FavoriteRefreshRead(
        val snapshot: RemoteFavoriteSnapshot?,
        val followUp: FavoriteCloudRefreshBaseline? = null,
        val confirmedMemberships: Map<Int, FavoriteMembershipEvidence> = emptyMap(),
        val cloudResultUnconfirmed: Boolean = false,
    )

    private data class MetadataFetchResult(
        val payloads: List<FavoriteMetadataPayload>,
        val failures: Int,
    )

    suspend fun synchronize(
        sessionSnapshot: FavoriteSessionSnapshot,
        folderId: Int = FAVORITE_SCOPE_ALL,
        force: Boolean = false,
        allowPartial: Boolean = true,
        recheckUnchanged: Boolean = false,
        deferMetadata: Boolean = false,
        onProgress: (FavoriteSyncProgress) -> Unit = {},
    ): NetWorkResult<FavoriteSyncReport> = NetworkTestTrace.trackFavoriteSync(
        if (force || folderId == FAVORITE_SCOPE_ALL) FavoriteTraceScope.ALL else FavoriteTraceScope.FOLDER,
    ) {
        synchronizeSnapshot(sessionSnapshot, folderId, force, allowPartial, recheckUnchanged, deferMetadata, null, onProgress)
    }

    /** Backfills full comic metadata (tags/roles/works) without keeping the toolbar spinner active. */
    suspend fun enrichMetadata(sessionSnapshot: FavoriteSessionSnapshot, ids: List<Int>) {
        if (ids.isEmpty() || !session.isCurrent(sessionSnapshot)) return
        val metadata = fetchFavoriteMetadata(sessionSnapshot, ids) {}
        if (metadata.payloads.isEmpty()) return
        session.withCurrentSession(sessionSnapshot) {
            localSync.applyMetadata(sessionSnapshot.accountId, metadata.payloads, wallTimeMillis())
        }
    }

    internal suspend fun probeCloudRefresh(
        sessionSnapshot: FavoriteSessionSnapshot,
        folderId: Int,
        baseline: FavoriteCloudRefreshBaseline,
        onProgress: (FavoriteSyncProgress) -> Unit,
    ): NetWorkResult<FavoriteSyncReport> = NetworkTestTrace.trackFavoriteSync(
        if (folderId == FAVORITE_SCOPE_ALL) FavoriteTraceScope.ALL else FavoriteTraceScope.FOLDER,
    ) {
        synchronizeSnapshot(
            sessionSnapshot, folderId, force = false, allowPartial = false,
            recheckUnchanged = false, deferMetadata = false, cloudBaseline = baseline, onProgress = onProgress,
        )
    }

    private suspend fun synchronizeSnapshot(
        sessionSnapshot: FavoriteSessionSnapshot,
        folderId: Int,
        force: Boolean,
        allowPartial: Boolean,
        recheckUnchanged: Boolean,
        deferMetadata: Boolean,
        cloudBaseline: FavoriteCloudRefreshBaseline?,
        onProgress: (FavoriteSyncProgress) -> Unit,
    ): NetWorkResult<FavoriteSyncReport> {
        val accountId = sessionSnapshot.accountId
        val scopeFolderId = if (force) FAVORITE_SCOPE_ALL else folderId
        val startedAt = elapsedRealtime()
        val isExplicitRefresh = recheckUnchanged && cloudBaseline == null
        log("FavoritesSync", "start force=$force manual=$recheckUnchanged")
        var localOrder: List<Int>? = null
        var stagedHeadOrder: List<Int>? = null
        var serverCacheInvalidatedAt: Long? = null
        return try {
            if (!session.isCurrent(sessionSnapshot)) return NetWorkResult.Error("登录账号已变化")
            if ((recheckUnchanged && !force) || cloudBaseline != null) {
                localOrder = session.withCurrentSession(sessionSnapshot) { localSync.getScopeAlbumIds(accountId, scopeFolderId) }
                    ?: return NetWorkResult.Error("登录账号已变化")
            }
            if (cloudBaseline != null && localOrder != cloudBaseline.albumOrder) {
                NetworkTestTrace.noteFavoriteRefreshRecheck(FavoriteRefreshRecheck.FOLLOW_UP_SUPERSEDED)
                return unchangedCloudResult(unconfirmed = cloudBaseline.retryConflictingMembership)
            }
            val onFirstPage: (suspend (FavoriteRemotePage) -> Unit)? =
                if (recheckUnchanged && !force && allowPartial && scopeFolderId == FAVORITE_SCOPE_ALL) {
                    { page ->
                        if (stagedHeadOrder == null) {
                            stagedHeadOrder = stageManualRefreshHead(sessionSnapshot, checkNotNull(localOrder), page)
                        }
                    }
                } else null
            val read = remoteQuery.withSnapshot(manualRefresh = isExplicitRefresh) {
                if (isExplicitRefresh) {
                    val flushStartedAt = wallTimeMillis()
                    val flushed = session.withBoundRemoteSession(sessionSnapshot) {
                        remoteQuery.invalidateServerCache()
                    } ?: error("登录账号已变化")
                    if (flushed) serverCacheInvalidatedAt = flushStartedAt
                }
                val startOrder = localOrder
                if (startOrder != null) {
                    return@withSnapshot readInteractiveRefresh(
                        sessionSnapshot, scopeFolderId, startOrder, cloudBaseline,
                        serverCacheInvalidated = serverCacheInvalidatedAt != null,
                        onProgress = onProgress, onFirstPage = onFirstPage,
                    )
                }
                FavoriteRefreshRead(fetchRemoteFavoriteSnapshot(
                    sessionSnapshot = sessionSnapshot,
                    folderId = scopeFolderId,
                    includeAllFolderMemberships = force,
                    onProgress = onProgress,
                    parallelPairs = force,
                ))
            }
            val snapshot = read.snapshot ?: return unchangedCloudResult(read.followUp, read.cloudResultUnconfirmed)
            val syncedAt = wallTimeMillis()
            val verifiedItemCount = if (snapshot.isIncrementalPrefix) snapshot.declaredCount else snapshot.items.size
            NetworkTestTrace.noteFavoriteSnapshotVerified(snapshot.declaredCount, verifiedItemCount)
            var localMembershipChanged = false
            var followUp = read.followUp
            val delta = session.withCurrentSession(sessionSnapshot) {
                val expectedOrder = stagedHeadOrder ?: localOrder
                if (expectedOrder != null && localSync.getScopeAlbumIds(accountId, scopeFolderId) != expectedOrder) {
                    localMembershipChanged = true
                    return@withCurrentSession null
                }
                val applied = if (force) {
                    // The authoritative list is usable as soon as all pages and memberships
                    // are verified. Comic details are independent, best-effort enrichment.
                    localSync.replaceAllSnapshot(
                        accountId = accountId,
                        remoteItems = snapshot.items,
                        remoteFolders = snapshot.folders,
                        folderMemberships = snapshot.folderMemberships,
                        metadata = emptyList(),
                        syncedAt = syncedAt,
                        forceRefreshedAt = syncedAt,
                        ignoreReceiptsBeforeMillis = serverCacheInvalidatedAt,
                    )
                    FavoriteSyncDelta(
                        added = snapshot.items.size,
                        removed = 0,
                        changed = snapshot.items.size,
                        unchanged = 0,
                        metadataIds = snapshot.items.map { it.albumId },
                    )
                } else if (snapshot.isIncrementalPrefix && localOrder != null) {
                    localSync.reconcileIncrementalPrefix(
                        accountId = accountId,
                        scopeFolderId = scopeFolderId,
                        prefixItems = snapshot.items,
                        expectedTailOrder = localOrder,
                        remoteFolders = if (cloudBaseline == null) snapshot.folders else emptyMap(),
                        syncedAt = syncedAt,
                        earlyAddedIds = stagedHeadOrder?.let { it.toSet() - localOrder.toSet() }.orEmpty(),
                        ignoreReceiptsBeforeMillis = serverCacheInvalidatedAt,
                    )
                } else {
                    localSync.reconcileLightweightSnapshot(
                        accountId = accountId,
                        scopeFolderId = scopeFolderId,
                        remoteItems = snapshot.items,
                        // Delayed membership checks must not overwrite folder edits made since the tap.
                        remoteFolders = if (cloudBaseline == null) snapshot.folders else emptyMap(),
                        syncedAt = syncedAt,
                        earlyAddedIds = stagedHeadOrder?.let { it.toSet() - checkNotNull(localOrder).toSet() }.orEmpty(),
                        confirmedMemberships = read.confirmedMemberships,
                        ignoreReceiptsBeforeMillis = serverCacheInvalidatedAt,
                    )
                }
                if (followUp?.retryConflictingMembership == true) {
                    followUp = FavoriteCloudRefreshBaseline(
                        localSync.getScopeAlbumIds(accountId, scopeFolderId), snapshot.firstPageIds,
                        snapshot.declaredCount, retryConflictingMembership = true,
                    )
                }
                if (BuildConfig.DEBUG) {
                    recordLocalSnapshotCounts(accountId, scopeFolderId)
                    if (!force) NetworkTestTrace.noteFavoriteSnapshotChanges(applied.added, applied.removed)
                }
                if (deferMetadata && !read.cloudResultUnconfirmed) {
                    localSync.markSyncSuccess(accountId, scopeFolderId, syncedAt)
                }
                applied
            } ?: return NetWorkResult.Error(if (localMembershipChanged) "收藏在刷新期间发生变化，请再刷新一次" else "登录账号已变化")
            if (recheckUnchanged && !force) {
                onProgress(FavoriteSyncProgress(verifiedItemCount, snapshot.declaredCount, "收藏列表已核验", displayReady = true))
            }
            val metadataFetched: Int
            val pendingMetadataIds: List<Int>
            if (deferMetadata) {
                metadataFetched = 0
                pendingMetadataIds = delta.metadataIds.distinct()
            } else {
                val metadata = fetchFavoriteMetadata(sessionSnapshot, delta.metadataIds, onProgress)
                session.withCurrentSession(sessionSnapshot) {
                    localSync.applyMetadata(accountId, metadata.payloads, syncedAt)
                    if (!read.cloudResultUnconfirmed) localSync.markSyncSuccess(accountId, scopeFolderId, wallTimeMillis())
                } ?: return NetWorkResult.Error("登录账号已变化")
                metadataFetched = metadata.payloads.size
                pendingMetadataIds = emptyList()
            }
            val elapsed = elapsedRealtime() - startedAt
            if (read.cloudResultUnconfirmed) NetworkTestTrace.noteFavoriteSyncUnconfirmed()
            else NetworkTestTrace.record(NetworkTestOperation.FAVORITE_SYNC, NetworkTestOutcome.SUCCESS, durationMs = elapsed)
            log(
                "FavoritesSync",
                "remote=${snapshot.items.size}/${snapshot.declaredCount} incremental=${snapshot.isIncrementalPrefix} " +
                    "added=${delta.added} removed=${delta.removed} " +
                    "metadataFetch=$metadataFetched deferredMetadata=${pendingMetadataIds.size} " +
                    "serverCacheFlushed=${serverCacheInvalidatedAt != null} duration=${elapsed}ms",
            )
            NetWorkResult.Success(
                FavoriteSyncReport(
                    added = delta.added,
                    removed = delta.removed,
                    changed = delta.changed,
                    unchanged = delta.unchanged,
                    metadataFetched = metadataFetched,
                    cloudRefreshBaseline = followUp,
                    cloudResultUnconfirmed = read.cloudResultUnconfirmed,
                    pendingMetadataIds = pendingMetadataIds,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (cloudBaseline != null) NetworkTestTrace.noteFavoriteRefreshRecheck(FavoriteRefreshRecheck.FOLLOW_UP_UNAVAILABLE)
            var classified = e.toFavoriteSyncError()
            if (e is IncompleteFavoriteSnapshotException) {
                if (allowPartial && scopeFolderId == FAVORITE_SCOPE_ALL && e.partialItems.isNotEmpty()) {
                    try {
                        val merged = session.withCurrentSession(sessionSnapshot) {
                            val expectedOrder = stagedHeadOrder ?: localOrder
                            if (expectedOrder != null && localSync.getScopeAlbumIds(accountId, scopeFolderId) != expectedOrder) {
                                return@withCurrentSession false
                            }
                            localSync.mergeIncompleteSnapshot(accountId, scopeFolderId, e.partialItems, wallTimeMillis())
                            if (BuildConfig.DEBUG) recordLocalSnapshotCounts(accountId, scopeFolderId)
                            true
                        }
                        if (merged == true) {
                            val message = if (e.hasVerifiedAllItems) {
                                "已读取全部收藏，收藏夹分组尚未同步。请稍后重试。"
                            } else {
                                "已显示已读取的收藏，剩余条目待同步。请稍后重试。"
                            }
                            classified = classified.copy(message = message)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (mergeError: Exception) {
                        logError("FavoritesSync", "partial cache merge failed " + mergeError.causeChainText())
                    }
                }
                NetworkTestTrace.record(
                    NetworkTestOperation.FAVORITE_SYNC,
                    NetworkTestOutcome.INCOMPLETE_SNAPSHOT,
                    durationMs = elapsedRealtime() - startedAt,
                    favoriteIncompleteReason = e.reason,
                )
            }
            logError(
                "FavoritesSync",
                "synchronize FAILED force=$force " +
                    "kind=${classified.kind} code=${classified.code} " +
                    "uiMessage=${classified.message} " +
                    "cause=${e.causeChainText()} " +
                    "duration=${elapsedRealtime() - startedAt}ms",
            )
            classified
        }
    }

    /** Expose new albums from a validated full first page while preserving existing memberships. */
    private suspend fun stageManualRefreshHead(
        snapshot: FavoriteSessionSnapshot,
        expectedOrder: List<Int>,
        page: FavoriteRemotePage,
    ): List<Int>? {
        val items = page.items
        if (items.isEmpty() || page.reportedCount != items.size || items.size >= page.totalItems) return null
        if (items.any { it.albumId <= 0 } || items.distinctBy { it.albumId }.size != items.size) return null
        val existing = expectedOrder.toHashSet()
        val additions = items.filterNot { it.albumId in existing }
        if (additions.isEmpty()) return null
        val accountId = snapshot.accountId
        return try {
            session.withCurrentSession(snapshot) {
                if (localSync.getScopeAlbumIds(accountId, FAVORITE_SCOPE_ALL) != expectedOrder) return@withCurrentSession null
                val inserted = localSync.mergeIncompleteSnapshot(
                    accountId, FAVORITE_SCOPE_ALL, additions, wallTimeMillis(), insertAtFront = true,
                )
                if (inserted.isEmpty()) null else inserted + expectedOrder
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            logError("FavoritesSync", "Could not publish the first favorite page: ${error.causeChainText()}")
            null
        }
    }

    private fun unchangedCloudResult(
        baseline: FavoriteCloudRefreshBaseline? = null,
        unconfirmed: Boolean = false,
    ): NetWorkResult<FavoriteSyncReport> {
        if (unconfirmed) NetworkTestTrace.noteFavoriteSyncUnconfirmed()
        return NetWorkResult.Success(FavoriteSyncReport(
            0, 0, 0, 0, 0, cloudRefreshBaseline = baseline, cloudResultUnconfirmed = unconfirmed,
        ))
    }

    private suspend fun readInteractiveRefresh(
        sessionSnapshot: FavoriteSessionSnapshot,
        folderId: Int,
        localOrder: List<Int>,
        previousCheck: FavoriteCloudRefreshBaseline?,
        serverCacheInvalidated: Boolean,
        onProgress: (FavoriteSyncProgress) -> Unit,
        onFirstPage: (suspend (FavoriteRemotePage) -> Unit)?,
    ): FavoriteRefreshRead {
        val head = readFavoriteHead(sessionSnapshot, folderId)
        val headIds = head.items.map { it.albumId }
        val sameLocalHead = head.matchesHead(localOrder.size, localOrder.take(headIds.size))
        val samePreviousHead = previousCheck != null && head.matchesHead(previousCheck.declaredTotal, previousCheck.firstPageIds)
        val validHead = (head.reportedCount == null || head.reportedCount == headIds.size) && headIds.all { it > 0 } &&
            headIds.distinct().size == headIds.size && head.totalItems >= headIds.size &&
            (head.totalItems == 0 || headIds.isNotEmpty())
        if (validHead) {
            onFirstPage?.invoke(head)
            onProgress(FavoriteSyncProgress(headIds.size, head.totalItems, "后台核对收藏", displayReady = true))
        }

        // Once the server cache has been explicitly flushed via the sentinel toggle pair,
        // the pages returned on this route are already fresh and authoritative — skip the slow
        // multi-source comparison, per-album probes, and delayed follow-up rechecks, and enable
        // incremental early-stop pagination when only additions (or no changes) occurred.
        if (serverCacheInvalidated) {
            val localSet = if (folderId == FAVORITE_SCOPE_ALL && localOrder.isNotEmpty()) {
                localOrder.toHashSet()
            } else null
            val earlyStop: ((List<FavoriteRemoteItem>, Int) -> Boolean)? =
                if (localSet != null) {
                    { scannedItems, declaredTotal ->
                        canEarlyStopIncrementalFavoriteScan(scannedItems, declaredTotal, localOrder, localSet)
                    }
                } else null
            val snapshot = fetchRemoteFavoriteSnapshot(
                sessionSnapshot, folderId, false, onProgress, initialPage = head, parallelPairs = true,
                canEarlyStop = earlyStop,
            )
            val unchanged = if (snapshot.isIncrementalPrefix) {
                snapshot.declaredCount == localOrder.size
            } else {
                snapshot.items.map { it.albumId } == localOrder
            }
            NetworkTestTrace.noteFavoriteRefreshRecheck(
                if (unchanged) FavoriteRefreshRecheck.UNCHANGED else FavoriteRefreshRecheck.CHANGED,
            )
            return FavoriteRefreshRead(snapshot = snapshot)
        }

        if (validHead && folderId == FAVORITE_SCOPE_ALL && (sameLocalHead || samePreviousHead)) {
            val localIds = localOrder.toHashSet()
            val comparison = readCloudComparison(sessionSnapshot, localIds)
            if (comparison != null) {
                val remoteById = comparison.items.associateBy { it.albumId }
                val differences = (remoteById.keys - localIds).associateWith { true } +
                    (localIds - remoteById.keys).associateWith { false }
                if (differences.isNotEmpty()) {
                    val confirmed = confirmCloudMemberships(sessionSnapshot, differences)
                    if (confirmed.size == differences.size) {
                        NetworkTestTrace.noteFavoriteRefreshRecheck(FavoriteRefreshRecheck.CORROBORATED)
                        // The comparison may be ordered by update time. Keep the existing order
                        // of retained comics and place verified additions above them.
                        val added = comparison.items.filter { it.albumId !in localIds }
                        val retained = localOrder.mapNotNull(remoteById::get)
                        return FavoriteRefreshRead(
                            comparison.copy(items = added + retained, folders = emptyMap()),
                            confirmedMemberships = confirmed,
                        )
                    }
                    NetworkTestTrace.noteFavoriteRefreshRecheck(FavoriteRefreshRecheck.CONFLICTING)
                    val retry = FavoriteCloudRefreshBaseline(localOrder, headIds, head.totalItems, retryConflictingMembership = true)
                    return FavoriteRefreshRead(snapshot = null, followUp = retry, cloudResultUnconfirmed = true)
                }
            }
        }

        if (validHead && samePreviousHead && (sameLocalHead || !previousCheck.retryConflictingMembership)) {
            NetworkTestTrace.noteFavoriteRefreshRecheck(FavoriteRefreshRecheck.FOLLOW_UP_UNCHANGED)
            return FavoriteRefreshRead(null, previousCheck, cloudResultUnconfirmed = previousCheck.retryConflictingMembership)
        }

        val snapshot = fetchRemoteFavoriteSnapshot(
            sessionSnapshot, folderId, false, onProgress, initialPage = head, parallelPairs = true,
        )
        val remoteIds = snapshot.items.map { it.albumId }
        val protectedMemberships = if (folderId == FAVORITE_SCOPE_ALL) session.withCurrentSession(sessionSnapshot) {
            localSync.getProtectedMemberships(sessionSnapshot.accountId, wallTimeMillis())
        }.orEmpty() else emptyMap()
        val remoteSet = remoteIds.toHashSet()
        val conflicts = protectedMemberships.mapNotNull { (id, collected) ->
            val remoteCollected = id in remoteSet
            if (remoteCollected == collected) null else id to remoteCollected
        }.toMap()
        val confirmed = confirmCloudMemberships(sessionSnapshot, conflicts)
        val unconfirmed = confirmed.size != conflicts.size
        val followUp = if (remoteIds == localOrder || unconfirmed) FavoriteCloudRefreshBaseline(
            localOrder, snapshot.firstPageIds, snapshot.declaredCount, retryConflictingMembership = unconfirmed,
        ) else null
        NetworkTestTrace.noteFavoriteRefreshRecheck(when {
            unconfirmed -> FavoriteRefreshRecheck.CONFLICTING
            confirmed.isNotEmpty() -> FavoriteRefreshRecheck.CORROBORATED
            previousCheck != null -> FavoriteRefreshRecheck.FOLLOW_UP_CHANGED
            remoteIds == localOrder -> FavoriteRefreshRecheck.UNCHANGED
            else -> FavoriteRefreshRecheck.CHANGED
        })
        return FavoriteRefreshRead(snapshot, followUp, confirmed, unconfirmed)
    }

    private suspend fun readCloudComparison(
        sessionSnapshot: FavoriteSessionSnapshot,
        localIds: Set<Int>,
    ): RemoteFavoriteSnapshot? {
        suspend fun compare(updateTime: Boolean): RemoteFavoriteSnapshot? {
            val head = session.withBoundRemoteSession(sessionSnapshot) {
                if (updateTime) remoteQuery.getFavoritesByUpdateTime(FAVORITE_SCOPE_ALL, 1)
                else remoteQuery.getFavorites(FAVORITE_SCOPE_ALL, 1)
            } ?: return null
            if (head.totalItems == localIds.size && head.items.all { it.albumId in localIds }) return null
            return fetchRemoteFavoriteSnapshot(
                sessionSnapshot, FAVORITE_SCOPE_ALL, false, onProgress = {},
                initialPage = head, parallelPairs = true, updateTime = updateTime,
            )
        }
        return withTimeoutOrNull(CLOUD_COMPARISON_BUDGET_MS) {
            optionalCloudRead { remoteQuery.withAlternateSnapshot(sessionSnapshot.accountId) { compare(updateTime = false) } }
                ?: optionalCloudRead { compare(updateTime = true) }
        }
    }

    private suspend fun confirmCloudMemberships(
        sessionSnapshot: FavoriteSessionSnapshot,
        expected: Map<Int, Boolean>,
    ): Map<Int, FavoriteMembershipEvidence> {
        if (expected.isEmpty() || expected.size > MAX_MEMBERSHIP_CONFIRMATIONS) return emptyMap()
        return withTimeoutOrNull(CLOUD_COMPARISON_BUDGET_MS) {
            buildMap {
                for ((id, collected) in expected) {
                    val checkedAt = wallTimeMillis()
                    val actual = optionalCloudRead {
                        session.withBoundRemoteSession(sessionSnapshot) { remoteQuery.getFavoriteMembership(id) }
                    }
                    if (actual == collected) put(id, FavoriteMembershipEvidence(collected, checkedAt))
                }
            }
        }.orEmpty()
    }

    private suspend fun <T> optionalCloudRead(block: suspend () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun readFavoriteHead(sessionSnapshot: FavoriteSessionSnapshot, folderId: Int): FavoriteRemotePage {
        val scope = if (folderId == FAVORITE_SCOPE_ALL) FavoriteTraceScope.ALL else FavoriteTraceScope.FOLDER
        NetworkTestTrace.noteFavoriteSyncPage(scope, 1)
        return checkNotNull(session.withBoundRemoteSession(sessionSnapshot) { remoteQuery.getFavorites(folderId, 1) })
    }

    private fun FavoriteRemotePage.matchesHead(total: Int, ids: List<Int>): Boolean =
        totalItems == total && items.map { it.albumId }.distinct() == ids

    private suspend fun recordLocalSnapshotCounts(accountId: Int, scopeFolderId: Int) {
        try {
            val localCount = localSync.countInScope(accountId, scopeFolderId)
            val allCount = if (scopeFolderId == FAVORITE_SCOPE_ALL) localCount
                else localSync.countInScope(accountId, FAVORITE_SCOPE_ALL)
            NetworkTestTrace.noteFavoriteSnapshotReconciled(localCount, allCount)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            log("FavoritesSync", "local snapshot count unavailable")
        }
    }

    private suspend fun fetchRemoteFavoriteSnapshot(
        sessionSnapshot: FavoriteSessionSnapshot,
        folderId: Int,
        includeAllFolderMemberships: Boolean,
        onProgress: (FavoriteSyncProgress) -> Unit,
        progressPhase: String = "收藏页面",
        initialPage: FavoriteRemotePage? = null,
        parallelPairs: Boolean = false,
        updateTime: Boolean = false,
        canEarlyStop: ((List<FavoriteRemoteItem>, Int) -> Boolean)? = null,
    ): RemoteFavoriteSnapshot {
        val startedAt = elapsedRealtime()
        val verified = withContext(backgroundIoDispatcher()) {
            var seed = initialPage
            suspend fun getPage(page: Int): FavoriteRemotePage = if (updateTime) {
                checkNotNull(remoteQuery.getFavoritesByUpdateTime(folderId, page))
            } else remoteQuery.getFavorites(folderId, page)
            val batchReader: FavoritePageBatchReader? = if (parallelPairs) {
                { pages, acceptPage ->
                    session.withBoundRemoteSession(sessionSnapshot) {
                        readFavoritePageBatch(
                            pages = pages,
                            readPage = ::getPage,
                            acceptPage = acceptPage,
                        )
                    } ?: error("登录账号已变化")
                }
            } else null
            readFavoriteSnapshotPages(
                folderId = folderId,
                onProgress = { readCount, declaredTotal ->
                    onProgress(FavoriteSyncProgress(readCount, declaredTotal, progressPhase))
                },
                readPageBatch = batchReader,
                canEarlyStop = canEarlyStop,
            ) { page ->
                val firstPage = seed
                seed = null
                firstPage ?: session.withBoundRemoteSession(sessionSnapshot) {
                    getPage(page)
                } ?: error("登录账号已变化")
            }
        }
        val snapshot = RemoteFavoriteSnapshot(
            verified.items,
            verified.declaredCount,
            verified.folders,
            verified.firstPageIds,
            isIncrementalPrefix = verified.isIncrementalPrefix,
        )
        log(
            "FavoritesSync",
            "favorite pages folder=$folderId remote=${snapshot.items.size} " +
                "duration=${elapsedRealtime() - startedAt}ms",
        )
        if (!includeAllFolderMemberships) return snapshot

        val folderMemberships = try {
            snapshot.folders.keys
                .filter { it > FAVORITE_SCOPE_ALL }
                .associateWith { nestedFolderId ->
                    fetchRemoteFavoriteSnapshot(
                        sessionSnapshot = sessionSnapshot,
                        folderId = nestedFolderId,
                        includeAllFolderMemberships = false,
                        onProgress = onProgress,
                        progressPhase = "收藏夹 $nestedFolderId",
                    ).items.map { it.albumId }
                }
        } catch (incomplete: IncompleteFavoriteSnapshotException) {
            throw incomplete.withPartialItems(snapshot.items, hasVerifiedAllItems = true)
        }
        val allIds = snapshot.items.mapTo(hashSetOf()) { it.albumId }
        if (folderMemberships.values.any { ids -> ids.any { it !in allIds } }) {
            throw IncompleteFavoriteSnapshotException(
                FavoriteSnapshotIncompleteReason.UNKNOWN_FOLDER_ITEMS,
                partialItems = snapshot.items,
                hasVerifiedAllItems = true,
            )
        }
        return snapshot.copy(folderMemberships = folderMemberships)
    }

    private suspend fun fetchFavoriteMetadata(
        sessionSnapshot: FavoriteSessionSnapshot,
        ids: List<Int>,
        onProgress: (FavoriteSyncProgress) -> Unit,
    ): MetadataFetchResult = coroutineScope {
        val distinctIds = ids.distinct()
        if (distinctIds.isEmpty()) return@coroutineScope MetadataFetchResult(emptyList(), 0)
        val startedAt = elapsedRealtime()
        val resultsByIndex = arrayOfNulls<Result<FavoriteMetadataPayload>>(distinctIds.size)
        val lock = Any()
        var nextIndex = 0
        var completed = 0
        // Keep a fixed worker set even for thousands of missing records. A semaphore around
        // one coroutine per comic still allocates and schedules the entire collection up front.
        List(minOf(FAVORITE_METADATA_CONCURRENCY, distinctIds.size)) {
            async(backgroundIoDispatcher()) {
                while (true) {
                    val index = synchronized(lock) {
                        if (nextIndex == distinctIds.size) return@async
                        nextIndex++
                    }
                    val result = try {
                        check(session.isCurrent(sessionSnapshot)) { "登录账号已变化" }
                        val requestedId = distinctIds[index]
                        val metadata = remoteQuery.getMetadata(requestedId)
                        check(metadata.albumId == requestedId && metadata.title.isNotBlank()) { "漫画详情与请求不匹配" }
                        check(session.isCurrent(sessionSnapshot)) { "登录账号已变化" }
                        Result.success(metadata)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                    synchronized(lock) {
                        resultsByIndex[index] = result
                        completed++
                        onProgress(FavoriteSyncProgress(completed, distinctIds.size, "漫画元数据"))
                    }
                }
            }
        }.awaitAll()
        val results = resultsByIndex.map { checkNotNull(it) }
        val failures = results.count { it.isFailure }
        log(
            "FavoritesSync",
            "metadata enrichment requested=${distinctIds.size} success=${results.size - failures} " +
                "failures=$failures duration=${elapsedRealtime() - startedAt}ms",
        )
        MetadataFetchResult(
            payloads = results.mapNotNull { it.getOrNull() },
            failures = failures,
        )
    }

    private companion object {
        const val FAVORITE_METADATA_CONCURRENCY = 4
        const val CLOUD_COMPARISON_BUDGET_MS = 12_000L
        const val MAX_MEMBERSHIP_CONFIRMATIONS = 4
    }
}

/**
 * Modeled on JMComic-Shelf's `favorites_index.rs::update`: when a freshly flushed all-favorites
 * scan sees only new head items followed by an exact prefix of the existing local order, AND the
 * server-declared total equals `localOrder.size + newIds.size`, no removals or reorderings
 * occurred in the tail, so pagination can safely stop immediately.
 */
internal fun canEarlyStopIncrementalFavoriteScan(
    scannedItems: List<FavoriteRemoteItem>,
    declaredTotal: Int,
    localOrder: List<Int>,
    localSet: Set<Int> = localOrder.toHashSet(),
): Boolean {
    if (localOrder.isEmpty() || scannedItems.isEmpty()) return false
    val scannedIds = scannedItems.map { it.albumId }
    val newIds = scannedIds.filter { it !in localSet }
    val seenOldIds = scannedIds.filter { it in localSet }
    if (seenOldIds.isEmpty()) return false
    if (declaredTotal != localOrder.size + newIds.size) return false
    return scannedIds == newIds + localOrder.take(seenOldIds.size)
}
