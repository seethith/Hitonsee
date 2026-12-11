package com.par9uet.jm.favorites.usecase

import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.favorites.data.FavoriteLocalMutation
import com.par9uet.jm.favorites.data.FavoriteRemoteMutation
import com.par9uet.jm.favorites.data.FavoriteDownloader
import com.par9uet.jm.favorites.model.FavoriteLocalQuery
import com.par9uet.jm.favorites.model.FavoriteSession
import com.par9uet.jm.favorites.model.FavoriteSessionSnapshot
import com.par9uet.jm.core.SessionRecoveryException
import com.par9uet.jm.core.network.withAuthenticationRecovery
import com.par9uet.jm.core.network.sessionRouteRejection
import com.par9uet.jm.core.network.NetWorkResult
import com.par9uet.jm.core.network.NetworkErrorKind
import com.par9uet.jm.core.network.FavoriteToggleMismatch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

data class FavoritesBatchResult(
    val succeeded: Int,
    val failed: Int,
    val message: String? = null,
    /** Actual server membership for a single request whose toggle returned the opposite direction. */
    val confirmedCollected: Boolean? = null,
)

/** Canonical "collect this comic into favorites" operation, session-bound end to end. */
class CollectFavorite(
    private val remoteMutation: FavoriteRemoteMutation,
    private val localMutation: FavoriteLocalMutation,
    private val session: FavoriteSession,
    private val localMode: com.par9uet.jm.core.model.ConnectionModeStatus,
    private val localChanges: com.par9uet.jm.storage.LocalFavoriteChangeManager,
    private val localOperationGate: LocalFavoriteOperationGate,
) {
    suspend operator fun invoke(
        sessionSnapshot: FavoriteSessionSnapshot,
        comic: Comic,
        folderId: Int = 0,
    ): NetWorkResult<Unit> {
        if (localOperationGate.isTransitioning()) return NetWorkResult.Error("收藏同步期间暂不可修改收藏夹")
        if (localMode.isLocalMode) {
            if (folderId != 0) return NetWorkResult.Error(com.par9uet.jm.core.model.LOCAL_MODE_UNAVAILABLE_MESSAGE)
            com.par9uet.jm.utils.log(
                "LocalModeSync",
                "collect LOCAL album=${comic.id} account=${sessionSnapshot.accountId} gen=${sessionSnapshot.generation}",
            )
            return localOperationGate.withLock {
                if (localOperationGate.isTransitioning()) return@withLock NetWorkResult.Error("收藏同步期间暂不可修改收藏夹")
                session.withCurrentSession(sessionSnapshot) {
                    if (!localMode.isLocalMode) return@withCurrentSession staleSessionError()
                    if (!localChanges.record(sessionSnapshot.accountId, comic.id, collect = true)) {
                        com.par9uet.jm.utils.logError("LocalModeSync", "collect LOCAL record failed album=${comic.id}")
                        return@withCurrentSession NetWorkResult.Error("本地收藏保存失败，请重试")
                    }
                    localMutation.addFromComic(sessionSnapshot.accountId, comic)
                    NetWorkResult.Success(Unit)
                } ?: staleSessionError()
            }
        }
        com.par9uet.jm.utils.log(
            "LocalModeSync",
            "collect REMOTE album=${comic.id} folder=$folderId account=${sessionSnapshot.accountId} gen=${sessionSnapshot.generation}",
        )
        return localOperationGate.withLock {
            if (localOperationGate.isTransitioning()) return@withLock NetWorkResult.Error("收藏同步期间暂不可修改收藏夹")
            // A rejected mutation can restore the session for subsequent user requests.
            session.withBoundMutation(sessionSnapshot) {
                val result = if (folderId == 0) {
                    remoteMutation.collectComic(comic.id)
                } else {
                    remoteMutation.moveComicToFolder(comic.id, folderId)
                }
                when (result) {
                    is NetWorkResult.Error -> {
                        if (folderId == 0 && (result.cause as? FavoriteToggleMismatch)?.collected == false) {
                            session.withCurrentSession(sessionSnapshot) {
                                localMutation.remove(sessionSnapshot.accountId, listOf(comic.id), confirmedRemote = true)
                            } ?: return@withBoundMutation staleSessionError()
                        }
                        com.par9uet.jm.utils.logError("LocalModeSync", "collect REMOTE failed album=${comic.id}: ${result.message}")
                        result
                    }
                    is NetWorkResult.Success -> {
                        val committed = session.withCurrentSession(sessionSnapshot) {
                            localMutation.addFromComic(
                                sessionSnapshot.accountId,
                                comic,
                                folderId = folderId,
                                confirmedRemote = true,
                            )
                        }
                        com.par9uet.jm.utils.log(
                            "LocalModeSync",
                            "collect REMOTE ok album=${comic.id} folder=$folderId localCommit=${committed != null}",
                        )
                        if (committed == null) staleSessionError() else result
                    }
                }
            }
        }
    }
}

class UncollectFavorites(
    private val remoteMutation: FavoriteRemoteMutation,
    private val localMutation: FavoriteLocalMutation,
    private val session: FavoriteSession,
    private val localMode: com.par9uet.jm.core.model.ConnectionModeStatus,
    private val localChanges: com.par9uet.jm.storage.LocalFavoriteChangeManager,
    private val localOperationGate: LocalFavoriteOperationGate,
) {
    suspend operator fun invoke(
        sessionSnapshot: FavoriteSessionSnapshot,
        comicIds: Collection<Int>,
        fallbackComic: Comic? = null,
    ): FavoritesBatchResult {
        val distinctIds = comicIds.distinct()
        if (localOperationGate.isTransitioning()) return FavoritesBatchResult(0, distinctIds.size, "收藏同步期间暂不可修改收藏夹")
        if (localMode.isLocalMode) {
            return localOperationGate.withLock {
                if (localOperationGate.isTransitioning()) return@withLock FavoritesBatchResult(0, distinctIds.size, "收藏同步期间暂不可修改收藏夹")
                session.withCurrentSession(sessionSnapshot) {
                    if (!localMode.isLocalMode) return@withCurrentSession FavoritesBatchResult(0, distinctIds.size)
                    var succeeded = 0
                    for (comicId in distinctIds) {
                        if (!localChanges.record(sessionSnapshot.accountId, comicId, collect = false)) continue
                        localMutation.remove(sessionSnapshot.accountId, listOf(comicId))
                        succeeded++
                    }
                    FavoritesBatchResult(succeeded = succeeded, failed = distinctIds.size - succeeded)
                } ?: FavoritesBatchResult(0, distinctIds.size)
            }
        }
        return localOperationGate.withLock {
            if (localOperationGate.isTransitioning()) return@withLock FavoritesBatchResult(0, distinctIds.size, "收藏同步期间暂不可修改收藏夹")
            var succeeded = 0
            var failed = 0
            var singleFailure: String? = null
            var singleConfirmedCollected: Boolean? = null
            val batchResult = session.withBoundMutation(sessionSnapshot) batch@{
                for (index in distinctIds.indices) {
                    if (!session.isCurrent(sessionSnapshot)) {
                        failed += distinctIds.size - index
                        break
                    }
                    val comicId = distinctIds[index]
                    when (val result = remoteMutation.uncollectComic(comicId)) {
                        is NetWorkResult.Error -> {
                            if (index == 0 && result.kind == NetworkErrorKind.Authentication) return@batch result
                            if ((result.cause as? FavoriteToggleMismatch)?.collected == true) {
                                session.withCurrentSession(sessionSnapshot) {
                                    localMutation.acknowledgeCollected(sessionSnapshot.accountId, comicId, fallbackComic)
                                } ?: return@batch staleSessionError()
                                if (distinctIds.size == 1) singleConfirmedCollected = true
                            }
                            if (distinctIds.size == 1) singleFailure = result.message
                            failed++
                        }
                        is NetWorkResult.Success -> {
                            val committed = session.withCurrentSession(sessionSnapshot) {
                                localMutation.remove(sessionSnapshot.accountId, listOf(comicId), confirmedRemote = true)
                            }
                            if (committed == null) {
                                failed += distinctIds.size - index
                                break
                            }
                            succeeded++
                        }
                    }
                }
                NetWorkResult.Success(Unit)
            }
            if (batchResult is NetWorkResult.Error) {
                failed = distinctIds.size - succeeded
                if (distinctIds.size == 1) singleFailure = batchResult.message
            }
            FavoritesBatchResult(succeeded, failed, singleFailure, singleConfirmedCollected)
        }
    }
}

class MoveFavorites(
    private val remoteMutation: FavoriteRemoteMutation,
    private val localMutation: FavoriteLocalMutation,
    private val session: FavoriteSession,
    private val localMode: com.par9uet.jm.core.model.ConnectionModeStatus,
    private val localOperationGate: LocalFavoriteOperationGate,
) {
    suspend operator fun invoke(
        sessionSnapshot: FavoriteSessionSnapshot,
        comicIds: Collection<Int>,
        folderId: Int,
    ): FavoritesBatchResult {
        if (localOperationGate.isTransitioning()) {
            return FavoritesBatchResult(0, comicIds.distinct().size, "收藏同步期间暂不可修改收藏夹")
        }
        if (localMode.isLocalMode) {
            return FavoritesBatchResult(succeeded = 0, failed = comicIds.distinct().size, message = com.par9uet.jm.core.model.LOCAL_MODE_UNAVAILABLE_MESSAGE)
        }
        val distinctIds = comicIds.distinct()
        var succeeded = 0
        var failed = 0
        val batchResult = session.withBoundMutation(sessionSnapshot) batch@{
            for (index in distinctIds.indices) {
                if (!session.isCurrent(sessionSnapshot)) {
                    failed += distinctIds.size - index
                    break
                }
                val comicId = distinctIds[index]
                when (val result = remoteMutation.moveComicToFolder(comicId, folderId)) {
                    is NetWorkResult.Error -> {
                        if (index == 0 && result.kind == NetworkErrorKind.Authentication) return@batch result
                        failed++
                    }
                    is NetWorkResult.Success -> {
                        val committed = session.withCurrentSession(sessionSnapshot) {
                            localMutation.moveToFolder(sessionSnapshot.accountId, comicId, folderId)
                        }
                        if (committed == null) {
                            failed += distinctIds.size - index
                            break
                        }
                        succeeded++
                    }
                }
            }
            NetWorkResult.Success(Unit)
        }
        if (batchResult is NetWorkResult.Error) {
            failed = distinctIds.size - succeeded
        }
        return FavoritesBatchResult(succeeded = succeeded, failed = failed)
    }
}

class CreateFavoriteFolder(
    private val remoteMutation: FavoriteRemoteMutation,
    private val session: FavoriteSession,
    private val localMode: com.par9uet.jm.core.model.ConnectionModeStatus,
    private val localOperationGate: LocalFavoriteOperationGate,
) {
    suspend operator fun invoke(
        sessionSnapshot: FavoriteSessionSnapshot,
        name: String,
    ): NetWorkResult<Unit> {
        if (localOperationGate.isTransitioning()) return NetWorkResult.Error("收藏同步期间暂不可修改收藏夹")
        if (localMode.isLocalMode) {
            return NetWorkResult.Error(com.par9uet.jm.core.model.LOCAL_MODE_UNAVAILABLE_MESSAGE)
        }
        return session.withBoundMutation(sessionSnapshot) {
            when (val result = remoteMutation.createFolder(name)) {
                is NetWorkResult.Error -> result
                is NetWorkResult.Success -> {
                    val committed = session.withCurrentSession(sessionSnapshot) {}
                    if (committed == null) staleSessionError() else result
                }
            }
        }
    }
}

class DeleteFavoriteFolder(
    private val remoteMutation: FavoriteRemoteMutation,
    private val localMutation: FavoriteLocalMutation,
    private val session: FavoriteSession,
    private val localMode: com.par9uet.jm.core.model.ConnectionModeStatus,
    private val localOperationGate: LocalFavoriteOperationGate,
) {
    suspend operator fun invoke(
        sessionSnapshot: FavoriteSessionSnapshot,
        folderId: Int,
    ): NetWorkResult<Unit> {
        if (localOperationGate.isTransitioning()) return NetWorkResult.Error("收藏同步期间暂不可修改收藏夹")
        if (localMode.isLocalMode) {
            return NetWorkResult.Error(com.par9uet.jm.core.model.LOCAL_MODE_UNAVAILABLE_MESSAGE)
        }
        return session.withBoundMutation(sessionSnapshot) {
            when (val result = remoteMutation.deleteFolder(folderId)) {
                is NetWorkResult.Error -> result
                is NetWorkResult.Success -> {
                    val committed = session.withCurrentSession(sessionSnapshot) {
                        localMutation.removeFolder(sessionSnapshot.accountId, folderId)
                    }
                    if (committed == null) staleSessionError() else result
                }
            }
        }
    }
}

class RenameFavoriteFolder(
    private val remoteMutation: FavoriteRemoteMutation,
    private val localMutation: FavoriteLocalMutation,
    private val session: FavoriteSession,
    private val localMode: com.par9uet.jm.core.model.ConnectionModeStatus,
    private val localOperationGate: LocalFavoriteOperationGate,
) {
    suspend operator fun invoke(
        sessionSnapshot: FavoriteSessionSnapshot,
        folderId: Int,
        name: String,
    ): NetWorkResult<Unit> {
        if (localOperationGate.isTransitioning()) return NetWorkResult.Error("收藏同步期间暂不可修改收藏夹")
        if (localMode.isLocalMode) {
            return NetWorkResult.Error(com.par9uet.jm.core.model.LOCAL_MODE_UNAVAILABLE_MESSAGE)
        }
        return session.withBoundMutation(sessionSnapshot) {
            when (val result = remoteMutation.renameFolder(folderId, name)) {
                is NetWorkResult.Error -> result
                is NetWorkResult.Success -> {
                    val committed = session.withCurrentSession(sessionSnapshot) {
                        localMutation.renameFolder(sessionSnapshot.accountId, folderId, name)
                    }
                    if (committed == null) staleSessionError() else result
                }
            }
        }
    }
}

class DownloadSelectedFavorites(
    private val localQuery: FavoriteLocalQuery,
    private val downloader: FavoriteDownloader,
) {
    suspend operator fun invoke(accountId: Int, comicIds: Collection<Int>) {
        downloader.downloadComics(localQuery.getComics(accountId, comicIds))
    }
}

/**
 * 「这本收藏了吗」的唯一判据：只看本地收藏快照，不看云端 `is_favorite`。
 *
 * 云端标志在多端互踢、换设备、同步落后时都会与本地不一致，照它显示就会出现
 * 「明明已收藏，进详情页却显示未收藏」。未登录（accountId <= 0）视为未收藏，
 * 账号切换时会重绑到新账号的查询，不会把 A 的状态漏给 B。
 */
class ObserveLocalFavorite(
    private val localQuery: FavoriteLocalQuery,
    private val session: FavoriteSession,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(albumId: Int): Flow<Boolean> =
        session.accountIdFlow
            .distinctUntilChanged()
            .flatMapLatest { accountId ->
                if (accountId <= 0) flowOf(false)
                else localQuery.observeIsFavorite(accountId, albumId)
            }
            .distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun observeMembership(albumId: Int): Flow<ObservedFavoriteMembership> =
        session.sessionFlow.flatMapLatest { snapshot ->
            if (snapshot.accountId <= 0) flowOf(ObservedFavoriteMembership(snapshot, albumId, false))
            else localQuery.observeIsFavorite(snapshot.accountId, albumId)
                .map { collected -> ObservedFavoriteMembership(snapshot, albumId, collected) }
                .onStart { emit(ObservedFavoriteMembership(snapshot, albumId, null)) }
        }.distinctUntilChanged()
}

internal data class ObservedFavoriteMembership(
    val snapshot: FavoriteSessionSnapshot,
    val albumId: Int,
    val collected: Boolean?,
)

private fun staleSessionError(): NetWorkResult.Error =
    NetWorkResult.Error("登录状态已变化，请重试")

private suspend fun FavoriteSession.withBoundMutation(
    snapshot: FavoriteSessionSnapshot,
    block: suspend () -> NetWorkResult<Unit>,
): NetWorkResult<Unit> = withAuthenticationRecovery(
    isCurrent = { isCurrent(snapshot) },
    recover = { recoverExpiredSession(snapshot, it.sessionRouteRejection?.host) },
    canReplay = { false },
) {
    try {
        withBoundRemoteSession(snapshot, block) ?: staleSessionError()
    } catch (error: SessionRecoveryException) {
        error.error
    }
}
