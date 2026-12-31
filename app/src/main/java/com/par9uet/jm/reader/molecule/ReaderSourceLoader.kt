package com.par9uet.jm.reader.molecule

import com.par9uet.jm.reader.MAX_VISIBLE_SOURCE_ATTEMPTS
import com.par9uet.jm.reader.READER_MAX_SOURCE_BYTES
import com.par9uet.jm.reader.ReaderBackgroundPreempted
import com.par9uet.jm.reader.ReaderImageException
import com.par9uet.jm.reader.ReaderImageHostManager
import com.par9uet.jm.reader.ReaderInFlightLease
import com.par9uet.jm.reader.ReaderInFlightRegistry
import com.par9uet.jm.reader.ReaderLoadHandle
import com.par9uet.jm.reader.ReaderNetworkPermit
import com.par9uet.jm.reader.ReaderNetworkScheduler
import com.par9uet.jm.reader.ReaderPage
import com.par9uet.jm.reader.ReaderPageKey
import com.par9uet.jm.reader.ReaderRemoteAttempt
import com.par9uet.jm.reader.ReaderRemoteFetcher
import com.par9uet.jm.reader.ReaderRemoteObserver
import com.par9uet.jm.reader.ReaderRequestPriority
import com.par9uet.jm.reader.ReaderVisibleRequestTracker
import com.par9uet.jm.reader.atom.ReaderImageDiskCache
import com.par9uet.jm.reader.atom.ReaderSourceFile
import com.par9uet.jm.reader.interleaveImageUrlsByDomainFamily
import com.par9uet.jm.reader.readerCacheKey
import com.par9uet.jm.reader.readerVisibleSourcePolicy
import com.par9uet.jm.reader.readerPrimaryHeaderGraceMillis
import com.par9uet.jm.reader.shardInterleavedUrlsForPage
import com.par9uet.jm.reader.validateReaderSourceFile
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** L3 source molecule: cache lookup, CDN policy, remote fetch and repository fallback. */
internal class ReaderSourceLease internal constructor(
    internal val source: ReaderSourceFile,
    private val lease: ReaderInFlightLease<ReaderSourceFile>,
) {
    val file: File
        get() = source.file

    fun release() = lease.release()
}

internal class ReaderSourceLoader(
    scope: CoroutineScope,
    visibleRequestTracker: ReaderVisibleRequestTracker,
    private val diskCache: ReaderImageDiskCache,
    private val networkScheduler: ReaderNetworkScheduler,
    private val imageHostManager: ReaderImageHostManager,
    httpClient: OkHttpClient,
    remoteObserver: ReaderRemoteObserver,
    private val hedgeEnabled: Boolean,
) {
    private val sourceRequests = ReaderInFlightRegistry<String, ReaderSourceFile>(
        scope = scope,
        visibleRequestTracker = visibleRequestTracker,
        onEntryReleased = diskCache::releaseSource,
    )
    private val remoteFetcher = ReaderRemoteFetcher(
        client = httpClient,
        createTemporary = diskCache::createSourceTempFile,
        discardTemporary = diskCache::discardTemporary,
        validateTemporary = ::validateReaderSourceFile,
        maxSourceBytes = READER_MAX_SOURCE_BYTES,
        readChunkBytes = NETWORK_READ_CHUNK_BYTES,
        observer = remoteObserver,
        networkGeneration = imageHostManager::networkGeneration,
    )

    suspend fun prefetchSource(page: ReaderPage) {
        withContext(Dispatchers.IO) {
            if (page.localFile?.isFile == true || page.originSrc.startsWith("content://")) return@withContext
            sourceRequests.request(sourceInFlightKey(page.key), ReaderRequestPriority.PREFETCH) { handle ->
                val source = loadSourceFile(
                    page = page,
                    priority = ReaderRequestPriority.PREFETCH,
                    handle = handle,
                    retryFromDecode = false,
                )
                if (!source.persistent) {
                    diskCache.promoteSourceIfNeeded(source)
                }
                source
            }
        }
    }

    suspend fun acquire(
        page: ReaderPage,
        priority: ReaderRequestPriority,
        retryFromDecode: Boolean,
        failedSourceUrl: String? = null,
        parentHandle: ReaderLoadHandle? = null,
    ): ReaderSourceLease {
        val lease = sourceRequests.acquire(
            key = sourceInFlightKey(page.key),
            priority = priority,
            parentHandle = parentHandle,
        ) { handle ->
            loadSourceFile(
                page = page,
                priority = priority,
                handle = handle,
                retryFromDecode = retryFromDecode,
                failedSourceUrl = failedSourceUrl,
            )
        }
        return ReaderSourceLease(lease.value, lease)
    }

    suspend fun promote(sourceLease: ReaderSourceLease, forcePersistence: Boolean) {
        diskCache.promoteSourceIfNeeded(sourceLease.source, forcePersistence)
    }

    suspend fun invalidate(pageKey: ReaderPageKey, sourceLease: ReaderSourceLease) {
        diskCache.invalidateSource(sourceLease.source)
        sourceRequests.invalidate(sourceInFlightKey(pageKey))
    }

    fun cancelPrefetch(pageKey: ReaderPageKey): Boolean =
        sourceRequests.cancelPrefetch(sourceInFlightKey(pageKey))

    fun cancelPrefetchForComic(comicId: Int) {
        val prefix = "$comicId|"
        sourceRequests.cancelPrefetchMatching { it.startsWith(prefix) }
    }

    fun cancelAllPrefetch() = sourceRequests.cancelAllPrefetch()

    private suspend fun loadSourceFile(
        page: ReaderPage,
        priority: ReaderRequestPriority,
        handle: ReaderLoadHandle,
        retryFromDecode: Boolean,
        failedSourceUrl: String? = null,
    ): ReaderSourceFile {
        diskCache.acquireCachedSource(page.key)?.let { source ->
            return source
        }
        return fetchSourceFile(
            page = page,
            handle = handle,
            persistSourceCache = priority != ReaderRequestPriority.BACKGROUND,
            preferFallback = retryFromDecode,
            failedSourceUrl = failedSourceUrl,
        )
    }

    private suspend fun fetchSourceFile(
        page: ReaderPage,
        handle: ReaderLoadHandle,
        persistSourceCache: Boolean,
        preferFallback: Boolean,
        failedSourceUrl: String?,
    ): ReaderSourceFile {
        val generation = diskCache.currentGeneration()
        var networkError: Throwable? = null

        suspend fun fetchFallback(): ReaderSourceFile? {
            val fallbackFetcher = page.fallbackFetcher ?: return null
            var bytes: ByteArray?
            while (true) {
                try {
                    bytes = withNetworkRequestPriority(handle) { fallbackFetcher() }
                    break
                } catch (_: ReaderBackgroundPreempted) {
                    handle.awaitBackgroundTurn()
                }
            }
            if (bytes == null || bytes.isEmpty() || bytes.size.toLong() > READER_MAX_SOURCE_BYTES) {
                return null
            }
            val temporary = diskCache.createSourceTempFile()
            return try {
                FileOutputStream(temporary).use { it.write(bytes) }
                val bounds = validateReaderSourceFile(temporary)
                diskCache.transientSource(
                    pageKey = page.key,
                    file = temporary,
                    generation = generation,
                    persistAfterValidation = persistSourceCache,
                    validatedBounds = bounds,
                )
            } catch (error: Throwable) {
                diskCache.discardTemporary(temporary)
                throw error
            }
        }

        suspend fun fetchRemote(): ReaderSourceFile {
            val urls = imageHostManager.orderedImageUrls(page.originSrc)
                .sortedBy { it == failedSourceUrl }
            if (urls.isEmpty()) throw ReaderImageException("图片地址为空")
            var lastError: Throwable? = null
            val visiblePolicy = readerVisibleSourcePolicy(
                orderedUrls = urls,
                fastestKnownLatencyMillis = imageHostManager.preferredLatencyMillis(),
            )
            val shardedVisibleUrls = shardInterleavedUrlsForPage(
                interleavedUrls = visiblePolicy.urls,
                pageIndex = page.pageIndex,
                isHostCooling = imageHostManager::isHostCooling,
                hostLatencyMillis = imageHostManager::hostLatencyMillis,
            )
            val shardedBackgroundUrls = shardInterleavedUrlsForPage(
                interleavedUrls = interleaveImageUrlsByDomainFamily(urls),
                pageIndex = page.pageIndex,
                isHostCooling = imageHostManager::isHostCooling,
                hostLatencyMillis = imageHostManager::hostLatencyMillis,
            ).take(MAX_BACKGROUND_SOURCE_ATTEMPTS)
            var remainingUrls: ArrayDeque<String> = ArrayDeque(
                if (handle.isVisible) {
                    shardedVisibleUrls
                } else {
                    shardedBackgroundUrls
                }
            )
            val triedUrls = LinkedHashSet<String>()
            var hedgedAttempted = false
            suspend fun runVisibleHedge(pair: List<String>): ReaderSourceFile? {
                hedgedAttempted = true
                triedUrls += pair
                val hedgeDelay = if (visiblePolicy.hedgeEnabled) {
                    VISIBLE_HEDGE_DELAY_MILLIS
                } else {
                    // On high-latency links (>1.5s), skip eager 100ms header hedging but keep
                    // delayed stall rescue and the mid-stream body throughput watchdog active.
                    DEGRADED_VISIBLE_HEDGE_DELAY_MILLIS
                }
                return try {
                    val winner = fetchRemoteHedged(
                        primaryUrl = pair[0],
                        secondaryUrl = pair[1],
                        handle = handle,
                        delayMillis = hedgeDelay,
                    )
                    diskCache.transientSource(
                        pageKey = page.key,
                        file = winner.file,
                        generation = generation,
                        persistAfterValidation = persistSourceCache,
                        remoteUrl = winner.url,
                        validatedBounds = winner.bounds,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    lastError = error
                    null
                }
            }

            if (handle.isVisible && hedgeEnabled && remainingUrls.size >= 2) {
                val pair = listOf(remainingUrls.removeFirst(), remainingUrls.removeFirst())
                runVisibleHedge(pair)?.let { return it }
            }
            var attempts = 0
            while (remainingUrls.isNotEmpty()) {
                // 预取中途升级为可见页后，若此前单节点已失败且尚未竞速，立刻扩展至完整可见候选池并启动双节点竞速兜底。
                if (handle.isVisible && hedgeEnabled && !hedgedAttempted) {
                    val upgraded = shardedVisibleUrls.filterNot { it in triedUrls }
                    if (upgraded.size >= 2) {
                        runVisibleHedge(upgraded.take(2))?.let { return it }
                        remainingUrls = ArrayDeque(upgraded.drop(2))
                        continue
                    } else if (upgraded.isNotEmpty()) {
                        remainingUrls = ArrayDeque(upgraded)
                    }
                }
                val url = remainingUrls.removeFirst()
                if (!triedUrls.add(url)) continue
                if (handle.isVisible && attempts >= MAX_VISIBLE_SOURCE_ATTEMPTS) break
                attempts++
                val attempt = fetchRemoteCandidate(url, handle)
                attempt.getOrNull()?.let { winner ->
                    return diskCache.transientSource(
                        pageKey = page.key,
                        file = winner.file,
                        generation = generation,
                        persistAfterValidation = persistSourceCache,
                        remoteUrl = winner.url,
                        validatedBounds = winner.bounds,
                    )
                }
                lastError = attempt.exceptionOrNull() ?: lastError
            }
            throw lastError ?: ReaderImageException("网络错误")
        }

        if (preferFallback && !handle.isVisible) {
            try {
                fetchFallback()?.let { return it }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                networkError = error
            }
        }

        while (true) {
            try {
                return fetchRemote()
            } catch (error: CancellationException) {
                throw error
            } catch (_: ReaderBackgroundPreempted) {
                handle.awaitBackgroundTurn()
            } catch (error: Throwable) {
                networkError = error
                break
            }
        }

        if (!preferFallback && !handle.isVisible) {
            try {
                fetchFallback()?.let { return it }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                networkError = error
            }
        }
        throw ReaderImageException("网络错误", networkError)
    }

    private suspend fun fetchRemoteCandidate(
        url: String,
        handle: ReaderLoadHandle,
    ): Result<ReaderRemoteAttempt> = remoteFetcher.fetch(
        url = url,
        acquirePermit = { acquireNetworkPermit(handle) },
        shouldPreempt = { shouldYieldNetwork(handle) },
    )

    private suspend fun fetchRemoteHedged(
        primaryUrl: String,
        secondaryUrl: String,
        handle: ReaderLoadHandle,
        delayMillis: Long = VISIBLE_HEDGE_DELAY_MILLIS,
    ): ReaderRemoteAttempt = remoteFetcher.fetchHedged(
        primaryUrl = primaryUrl,
        secondaryUrl = secondaryUrl,
        delayMillis = delayMillis,
        acquirePermit = { acquireNetworkPermit(handle) },
        shouldPreempt = { shouldYieldNetwork(handle) },
        primaryHeaderGraceMillis = { bytes ->
            readerPrimaryHeaderGraceMillis(
                bytes,
                imageHostManager.recentReaderBodyMillis(primaryUrl),
                imageHostManager.recentReaderBodyMillis(secondaryUrl),
            )
        },
    )

    private suspend fun acquireNetworkPermit(handle: ReaderLoadHandle): ReaderNetworkPermit =
        networkScheduler.acquire(
            isVisible = { handle.isVisible },
            hasVisibleRequest = { handle.hasVisibleRequest },
        )

    private suspend fun <T> withNetworkRequestPriority(
        handle: ReaderLoadHandle,
        block: suspend () -> T,
    ): T {
        val permit = acquireNetworkPermit(handle)
        return try {
            if (shouldYieldNetwork(handle)) {
                throw ReaderBackgroundPreempted()
            }
            block()
        } finally {
            permit.close()
        }
    }

    private fun shouldYieldNetwork(handle: ReaderLoadHandle): Boolean =
        !handle.isVisible && networkScheduler.shouldYieldBackground(handle.hasVisibleRequest)

    private fun sourceInFlightKey(pageKey: ReaderPageKey): String =
        "${pageKey.comicId}|${readerCacheKey(pageKey, "source")}"

    private companion object {
        const val NETWORK_READ_CHUNK_BYTES = 32 * 1024
        const val VISIBLE_HEDGE_DELAY_MILLIS = 100L
        // 晚高峰高延迟时仍保持 250ms 积极跨家族竞速，缩短慢节点尾延迟。
        const val DEGRADED_VISIBLE_HEDGE_DELAY_MILLIS = 250L
        const val MAX_BACKGROUND_SOURCE_ATTEMPTS = 4
    }
}
