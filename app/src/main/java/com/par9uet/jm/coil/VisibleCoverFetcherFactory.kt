package com.par9uet.jm.coil

import android.net.Uri
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.Fetcher
import coil.fetch.DrawableResult
import coil.fetch.SourceResult
import coil.request.Options
import com.par9uet.jm.core.network.NetworkTestOperation
import com.par9uet.jm.core.network.NetworkTestOutcome
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.FileSystem
import okio.Path.Companion.toOkioPath

/**
 * Memory hits bypass fetchers. Local thumbnail hits and existing disk entries use a dedicated
 * disk permit pool so slow network downloads never stall cached covers.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class VisibleCoverFetcherFactory(
    private val thumbnailCache: CoverThumbnailCache? = null,
    maxNetworkFetches: Int = 2,
) : Fetcher.Factory<Uri> {
    private val scheduler = CoverFetchScheduler(maxParallelism = maxNetworkFetches, diskMaxParallelism = 6)
    private val fetchDispatcher = Dispatchers.IO.limitedParallelism(maxNetworkFetches + 6)

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
        if (data.scheme != "https" && data.scheme != "http") return null
        val gate = options.parameters.value<CoverWorkGate>(CoverWorkGateParameter) ?: return null
        val ownIndex = imageLoader.components.fetcherFactories.indexOfFirst { it.first === this }
        if (ownIndex < 0) return null
        val delegate = imageLoader.components.newFetcher(data, options, imageLoader, ownIndex + 1)?.first
            ?: return null
        return Fetcher {
            val queuedAt = System.nanoTime()
            withContext(fetchDispatcher) {
                gate.awaitReady()
                val cacheKey = options.diskCacheKey ?: data.toString()
                // Fast path: serve compact local WebP thumbnail directly for grid-sized requests.
                if (options.diskCachePolicy.readEnabled &&
                    thumbnailCache != null &&
                    thumbnailCache.isEligibleSize(options)
                ) {
                    val thumb = thumbnailCache.getIfPresent(cacheKey)
                    if (thumb != null) {
                        return@withContext scheduler.fetch(gate, cached = true) {
                            traceCoverStage(NetworkTestOperation.COVER_FETCH, data.host, queuedAt,
                                { NetworkTestOutcome.DISK_CACHE }) {
                                SourceResult(
                                    source = ImageSource(
                                        file = thumb.toOkioPath(),
                                        fileSystem = FileSystem.SYSTEM,
                                        diskCacheKey = null,
                                    ),
                                    mimeType = "image/webp",
                                    dataSource = DataSource.DISK,
                                )
                            }
                        }
                    }
                }
                val cached = options.diskCachePolicy.readEnabled &&
                    imageLoader.diskCache?.openSnapshot(cacheKey)
                        ?.use { true } == true
                val diskOnly = !options.networkCachePolicy.readEnabled
                scheduler.fetch(gate, cached || diskOnly) {
                    traceCoverStage(NetworkTestOperation.COVER_FETCH, data.host, queuedAt, { result ->
                        when (result) {
                            is SourceResult -> result.dataSource.coverTraceOutcome()
                            is DrawableResult -> result.dataSource.coverTraceOutcome()
                            null -> NetworkTestOutcome.EMPTY_CONTENT
                        }
                    }) {
                        val routeCheck = options.parameters.value<() -> Boolean>(CoverRouteCheckParameter)
                        if (!cached && !diskOnly && routeCheck?.invoke() == true) throw CoverHostCoolingException()
                        val backupUrl = if (!cached && !diskOnly) {
                            options.parameters.value<String>(CoverBackupUrlParameter)
                                ?.takeIf { it.isNotBlank() && it != data.toString() }
                        } else null
                        val backupDelegate = backupUrl?.let { url ->
                            imageLoader.components.newFetcher(Uri.parse(url), options, imageLoader, ownIndex + 1)?.first
                        }
                        if (backupDelegate != null) {
                            fetchCoverWithStaggeredHedge(
                                hedgeDelayMs = COVER_HEDGE_DELAY_MS,
                                primary = { delegate.fetch() },
                                backup = { backupDelegate.fetch() },
                                onDiscard = { discarded ->
                                    if (discarded is SourceResult) {
                                        runCatching { discarded.source.close() }
                                    }
                                },
                            )
                        } else {
                            delegate.fetch()
                        }
                    }
                }
            }
        }
    }

    private companion object {
        // 封面通常 20~50KB，健康节点 150~300ms 返回；超过 500ms 立刻跨家族竞速，缩短尾延迟。
        const val COVER_HEDGE_DELAY_MS = 500L
    }
}

/**
 * Staggered hedged cover fetch: waits up to [hedgeDelayMs] for [primary]; if [primary] fails
 * quickly, falls through to [backup] immediately; if [primary] is still pending past
 * [hedgeDelayMs], races [backup] in parallel and cancels/discards the slower candidate.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun <T> fetchCoverWithStaggeredHedge(
    hedgeDelayMs: Long,
    primary: suspend () -> T,
    backup: (suspend () -> T)?,
    onDiscard: (T) -> Unit = {},
): T = supervisorScope {
    if (backup == null || hedgeDelayMs <= 0L) {
        return@supervisorScope primary()
    }
    suspend fun runCancellable(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (ce: kotlinx.coroutines.CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }
    val primaryTask = async { runCancellable(primary) }
    val early = withTimeoutOrNull(hedgeDelayMs) { primaryTask.await() }
    if (early != null) {
        if (early.isSuccess) return@supervisorScope early.getOrThrow()
        return@supervisorScope backup()
    }
    val backupTask = async { runCancellable(backup) }
    var winner: T? = null
    var hasWinner = false
    try {
        val (firstOutcome, otherTask) = select<Pair<Result<T>, Deferred<Result<T>>>> {
            primaryTask.onAwait { it to backupTask }
            backupTask.onAwait { it to primaryTask }
        }
        if (firstOutcome.isSuccess) {
            winner = firstOutcome.getOrThrow()
            hasWinner = true
            return@supervisorScope winner
        }
        val secondOutcome = otherTask.await()
        if (secondOutcome.isSuccess) {
            winner = secondOutcome.getOrThrow()
            hasWinner = true
            return@supervisorScope winner
        }
        throw checkNotNull(firstOutcome.exceptionOrNull() ?: secondOutcome.exceptionOrNull())
    } finally {
        for (task in listOf(primaryTask, backupTask)) {
            if (task.isActive) task.cancel()
            task.invokeOnCompletion {
                if (!task.isCancelled) {
                    val done = runCatching { task.getCompleted() }.getOrNull()
                    if (done != null && done.isSuccess) {
                        val value = done.getOrThrow()
                        if (!hasWinner || value !== winner) {
                            onDiscard(value)
                        }
                    }
                }
            }
        }
    }
}
