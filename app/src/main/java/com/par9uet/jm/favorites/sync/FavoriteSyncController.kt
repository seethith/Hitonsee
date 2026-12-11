package com.par9uet.jm.favorites.sync

import com.par9uet.jm.favorites.model.FavoriteSession
import com.par9uet.jm.favorites.model.FavoriteSessionSnapshot
import com.par9uet.jm.favorites.data.FAVORITE_SCOPE_ALL
import com.par9uet.jm.favorites.data.causeChainText
import com.par9uet.jm.favorites.data.toFavoriteSyncError
import com.par9uet.jm.favorites.model.FavoriteSyncUiState
import com.par9uet.jm.core.network.NetWorkResult
import com.par9uet.jm.core.network.FavoriteTraceScope
import com.par9uet.jm.core.network.NetworkTestTrace
import com.par9uet.jm.core.network.withAuthenticationRecovery
import com.par9uet.jm.core.network.sessionRouteRejection
import com.par9uet.jm.favorites.model.FavoriteCloudRefreshBaseline
import com.par9uet.jm.favorites.model.FavoriteSyncProgress
import com.par9uet.jm.favorites.model.FavoriteSyncReport
import com.par9uet.jm.utils.logError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.flow.first
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

enum class FavoriteSyncRequestKind {
    AUTO,
    MANUAL,
    FORCE,
}

interface FavoriteSyncRequester {
    val state: StateFlow<FavoriteSyncUiState>

    fun request(kind: FavoriteSyncRequestKind, folderId: Int = 0)

    /** Starts a full cache build for an account that has never completed one. */
    suspend fun initializeForLogin()
    /** Includes startup's asynchronously scheduled cooldown lookup, not just active page requests. */
    suspend fun awaitIdle() { state.first { !it.isSyncing } }
}

/** Owns the application sync job, its session, progress and shared completion cooldown. */
class FavoriteSyncController(
    private val session: FavoriteSession,
    private val syncOperation: suspend (
        snapshot: FavoriteSessionSnapshot,
        folderId: Int,
        force: Boolean,
        manualRefresh: Boolean,
        onProgress: (FavoriteSyncProgress) -> Unit,
    ) -> NetWorkResult<FavoriteSyncReport>,
    private val applicationScope: CoroutineScope,
    private val localMode: com.par9uet.jm.core.model.ConnectionModeStatus,
    private val autoSyncCoordinator: FavoriteAutoSyncCoordinator = FavoriteAutoSyncCoordinator(),
    private val hasFullSnapshot: suspend (Int) -> Boolean = { false },
    private val onCacheInitialized: () -> Unit = {},
    private val lastSuccessfulSyncAt: suspend (Int) -> Long? = { null },
    private val workContext: CoroutineContext = EmptyCoroutineContext,
    private val cloudProbe: (suspend (
        FavoriteSessionSnapshot, Int, FavoriteCloudRefreshBaseline, (FavoriteSyncProgress) -> Unit,
    ) -> NetWorkResult<FavoriteSyncReport>)? = null,
    private val enrichMetadata: (suspend (FavoriteSessionSnapshot, List<Int>) -> Unit)? = null,
) : FavoriteSyncRequester {
    private data class ExplicitRefresh(val folderId: Int, val force: Boolean)
    private data class CloudProbe(val baseline: FavoriteCloudRefreshBaseline, val attempt: Int)

    private val lock = Any()
    private val _state = MutableStateFlow(FavoriteSyncUiState())
    override val state: StateFlow<FavoriteSyncUiState> = _state.asStateFlow()
    private var observedSession = session.snapshot()
    private var requestGeneration = 0L
    private var syncJob: Job? = null
    private var automaticRequestJob: Job? = null
    private var cloudProbeDelayJob: Job? = null
    private var metadataEnrichmentJob: Job? = null
    private var pendingInitialAccount: Int? = null
    private var pendingRefresh: ExplicitRefresh? = null

    init {
        applicationScope.launch {
            session.sessionFlow.distinctUntilChanged().collect {
                synchronized(lock) { refreshSession() }
            }
        }
        applicationScope.launch {
            localMode.isLocalModeFlow.collect { isLocal ->
                if (isLocal && localMode.isLocalMode) synchronized(lock) {
                    requestGeneration++
                    syncJob?.cancel()
                    syncJob = null
                    automaticRequestJob?.cancel()
                    automaticRequestJob = null
                    cancelCloudProbeDelay()
                    cancelMetadataEnrichment()
                    pendingInitialAccount = null
                    pendingRefresh = null
                    autoSyncCoordinator.reset()
                    _state.value = FavoriteSyncUiState()
                }
            }
        }
    }

    override suspend fun awaitIdle() {
        while (true) {
            val jobs = synchronized(lock) { listOfNotNull(automaticRequestJob, syncJob).filter { !it.isCompleted } }
            if (jobs.isEmpty()) return
            jobs.joinAll()
        }
    }

    /** Completion from the local-mode exit/force-align workflow shares the toolbar state. */
    fun onExternalSyncSucceeded(snapshot: FavoriteSessionSnapshot) = synchronized(lock) {
        refreshSession()
        if (!session.isCurrent(snapshot) || localMode.isLocalMode || _state.value.isSyncing) return@synchronized
        _state.value = FavoriteSyncUiState(hasSynced = true)
        autoSyncCoordinator.onSyncSucceeded()
    }

    override suspend fun initializeForLogin() {
        val snapshot = session.snapshot()
        if (snapshot.accountId <= 0 || localMode.isLocalMode || hasFullSnapshot(snapshot.accountId)) return
        synchronized(lock) {
            refreshSession()
            if (!session.isCurrent(snapshot) || localMode.isLocalMode) return
            pendingInitialAccount = snapshot.accountId
            if (!_state.value.isSyncing) startSync(FAVORITE_SCOPE_ALL, force = true, initial = true)
        }
    }

    override fun request(kind: FavoriteSyncRequestKind, folderId: Int) {
        synchronized(lock) {
            refreshSession()
            // 本地模式不打远端同步，避免登录态被踢时把 401 风暴拉满。
            if (localMode.isLocalMode) return
            if (observedSession.accountId <= 0) return
            when (kind) {
                FavoriteSyncRequestKind.AUTO -> {
                    requestAutomaticSync(folderId)
                }
                FavoriteSyncRequestKind.MANUAL -> requestExplicitRefresh(ExplicitRefresh(folderId, force = false))
                FavoriteSyncRequestKind.FORCE -> requestExplicitRefresh(ExplicitRefresh(FAVORITE_SCOPE_ALL, force = true))
            }
        }
    }

    private fun requestExplicitRefresh(request: ExplicitRefresh) {
        if (_state.value.isSyncing) {
            // Replace the pending manual scope on each tap and retain any explicit full rebuild.
            if (request.force || pendingRefresh?.force != true) {
                pendingRefresh = request
                _state.update { it.copy(refreshQueued = true) }
            }
        } else {
            startSync(request.folderId, request.force, manualRefresh = true)
        }
    }

    private fun refreshSession() {
        val current = session.snapshot()
        if (current == observedSession) return
        val accountChanged = current.accountId != observedSession.accountId
        observedSession = current
        requestGeneration++
        syncJob?.cancel()
        syncJob = null
        automaticRequestJob?.cancel()
        automaticRequestJob = null
        cancelCloudProbeDelay()
        cancelMetadataEnrichment()
        pendingInitialAccount = null
        pendingRefresh = null
        if (accountChanged) autoSyncCoordinator.reset()
        _state.value = FavoriteSyncUiState()
    }

    private fun requestAutomaticSync(folderId: Int) {
        if (_state.value.isSyncing || automaticRequestJob?.isActive == true) return
        val snapshot = observedSession
        lateinit var job: Job
        job = applicationScope.launch(workContext, start = CoroutineStart.LAZY) {
            try {
                val completedAt = lastSuccessfulSyncAt(snapshot.accountId)
                synchronized(lock) {
                    if (automaticRequestJob !== job || !session.isCurrent(snapshot) || localMode.isLocalMode) {
                        return@synchronized
                    }
                    val result = autoSyncCoordinator.request(folderId, _state.value.isSyncing, completedAt)
                    if (result is FavoriteAutoRequestResult.StartNow) {
                        startSync(result.folderId, force = false)
                    } else if (!_state.value.isSyncing && _state.value.errorMessage == null &&
                        !_state.value.cloudResultUnconfirmed
                    ) {
                        // A skipped idle request means the completion cooldown is still active.
                        // Restore its persisted success after process restart/session renewal.
                        _state.update { it.copy(hasSynced = true) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // Failed storage reads must not start an unguarded request or crash startup.
                logError("FavoritesSync", "Cannot read completion cooldown: ${error.message}")
            } finally {
                synchronized(lock) {
                    if (automaticRequestJob === job) automaticRequestJob = null
                }
            }
        }
        automaticRequestJob = job
        job.start()
    }

    private fun cancelCloudProbeDelay() {
        cloudProbeDelayJob?.cancel()
        cloudProbeDelayJob = null
    }

    private fun cancelMetadataEnrichment() {
        metadataEnrichmentJob?.cancel()
        metadataEnrichmentJob = null
    }

    private fun scheduleMetadataEnrichment(snapshot: FavoriteSessionSnapshot, ids: List<Int>) {
        val enrich = enrichMetadata ?: return
        if (ids.isEmpty()) return
        cancelMetadataEnrichment()
        lateinit var job: Job
        job = applicationScope.launch(workContext, start = CoroutineStart.LAZY) {
            try {
                enrich(snapshot, ids)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                logError("FavoritesSync", "background metadata enrichment failed: ${error.causeChainText()}")
            } finally {
                synchronized(lock) {
                    if (metadataEnrichmentJob === job) metadataEnrichmentJob = null
                }
            }
        }
        metadataEnrichmentJob = job
        job.start()
    }

    private fun scheduleCloudProbe(snapshot: FavoriteSessionSnapshot, folderId: Int, probe: CloudProbe) {
        if (cloudProbe == null) return
        val waitMs = CLOUD_PROBE_DELAYS_MS.getOrNull(probe.attempt) ?: return
        cancelCloudProbeDelay()
        lateinit var job: Job
        job = applicationScope.launch(workContext, start = CoroutineStart.LAZY) {
            delay(waitMs)
            synchronized(lock) {
                if (cloudProbeDelayJob !== job) return@synchronized
                cloudProbeDelayJob = null
                if (!session.isCurrent(snapshot) || localMode.isLocalMode || _state.value.isSyncing ||
                    automaticRequestJob?.isActive == true
                ) return@synchronized
                startSync(folderId, force = false, probe = probe)
            }
        }
        cloudProbeDelayJob = job
        job.start()
    }

    private fun startSync(
        folderId: Int,
        force: Boolean,
        initial: Boolean = false,
        manualRefresh: Boolean = false,
        probe: CloudProbe? = null,
    ) {
        if (probe == null) {
            cancelCloudProbeDelay()
            cancelMetadataEnrichment()
        }
        val snapshot = observedSession
        val generation = ++requestGeneration
        val previousState = _state.value
        _state.value = FavoriteSyncUiState(
            isSyncing = true,
            isForceRefresh = force,
            isInitialBuild = initial,
            isManualRefresh = manualRefresh && !force,
            displayReady = probe != null,
            refreshQueued = pendingRefresh != null,
            cloudResultUnconfirmed = previousState.cloudResultUnconfirmed,
        )
        val job = applicationScope.launch(workContext, start = CoroutineStart.LAZY) {
            var failure: NetWorkResult.Error? = null
            var report: FavoriteSyncReport? = null
            var cancelled = false
            var notifyCacheInitialized = false
            try {
                val onProgress: (FavoriteSyncProgress) -> Unit = { progress ->
                    synchronized(lock) {
                        if (isCurrentRequest(snapshot, generation) && _state.value.isSyncing) {
                            _state.update {
                                it.copy(
                                    completed = progress.completed,
                                    total = progress.total,
                                    phase = progress.phase,
                                    displayReady = it.displayReady || (it.isManualRefresh && progress.displayReady),
                                )
                            }
                        }
                    }
                }
                val result = NetworkTestTrace.trackFavoriteSync(
                    if (force || folderId == FAVORITE_SCOPE_ALL) FavoriteTraceScope.ALL else FavoriteTraceScope.FOLDER,
                ) {
                    if (probe != null) {
                        checkNotNull(cloudProbe).invoke(snapshot, folderId, probe.baseline, onProgress)
                    } else {
                        withAuthenticationRecovery(
                            isCurrent = { session.isCurrent(snapshot) },
                            recover = { session.recoverExpiredSession(snapshot, it.sessionRouteRejection?.host) },
                        ) {
                            syncOperation(snapshot, folderId, force, manualRefresh, onProgress)
                        }
                    }
                }
                when (result) {
                    is NetWorkResult.Success -> report = result.data
                    is NetWorkResult.Error -> failure = result
                }
            } catch (error: CancellationException) {
                cancelled = true
                throw error
            } catch (error: Exception) {
                failure = error.toFavoriteSyncError()
            } finally {
                synchronized(lock) {
                    if (isCurrentRequest(snapshot, generation)) {
                        syncJob = null
                        val succeeded = report != null
                        val unconfirmed = report?.cloudResultUnconfirmed == true
                        val confirmed = succeeded && !unconfirmed
                        if (succeeded) _state.update { it.copy(cloudResultUnconfirmed = unconfirmed) }
                        if (failure != null) {
                            val f = failure
                            val chain = f.cause?.causeChainText() ?: f.message
                            logError(
                                "FavoritesSync",
                                "sync FAILED folder=$folderId force=$force " +
                                    "kind=${f.kind} code=${f.code} message=${f.message} cause=$chain",
                            )
                        }
                        if (confirmed && probe == null) autoSyncCoordinator.onSyncSucceeded()
                        if (confirmed && force && pendingInitialAccount == snapshot.accountId) {
                            pendingInitialAccount = null
                            notifyCacheInitialized = true
                        }
                        val canContinue = !cancelled && !localMode.isLocalMode && applicationScope.isActive
                        if (!canContinue) pendingRefresh = null
                        val next = pendingRefresh
                        val needsInitialBuild = pendingInitialAccount == snapshot.accountId
                        when {
                            // A queued full rebuild also fulfills initial cache construction.
                            canContinue && (confirmed || probe != null) && needsInitialBuild && next?.force != true ->
                                startSync(FAVORITE_SCOPE_ALL, force = true, initial = true)
                            next != null -> {
                                pendingRefresh = null
                                startSync(next.folderId, next.force, initial = needsInitialBuild && next.force, manualRefresh = true)
                            }
                            probe != null && !succeeded -> _state.value = previousState
                            failure == null -> _state.value = FavoriteSyncUiState(
                                hasSynced = confirmed,
                                cloudResultUnconfirmed = unconfirmed || (cancelled && previousState.cloudResultUnconfirmed),
                            )
                            else -> _state.value = _state.value.copy(
                                isSyncing = false,
                                displayReady = false,
                                refreshQueued = false,
                                errorMessage = failure.message,
                                errorKind = failure.kind,
                            )
                        }
                        val baseline = report?.cloudRefreshBaseline
                        if (canContinue && requestGeneration == generation && baseline != null &&
                            (probe != null || (manualRefresh && !force))
                        ) {
                            scheduleCloudProbe(snapshot, folderId, CloudProbe(baseline, (probe?.attempt ?: -1) + 1))
                        }
                        val pendingMetadataIds = report?.pendingMetadataIds.orEmpty()
                        if (canContinue && requestGeneration == generation && confirmed && pendingMetadataIds.isNotEmpty()) {
                            scheduleMetadataEnrichment(snapshot, pendingMetadataIds)
                        }
                    }
                }
                if (notifyCacheInitialized && session.isCurrent(snapshot)) onCacheInitialized()
            }
        }
        syncJob = job
        job.start()
    }

    private fun isCurrentRequest(snapshot: FavoriteSessionSnapshot, generation: Long): Boolean =
        requestGeneration == generation && session.isCurrent(snapshot)

    private companion object {
        val CLOUD_PROBE_DELAYS_MS = listOf(4_000L, 8_000L)
    }
}
