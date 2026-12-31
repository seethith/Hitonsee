package com.par9uet.jm.reader

import android.app.ActivityManager
import android.content.Context
import androidx.core.net.toUri
import com.par9uet.jm.cache.CacheBudget
import com.par9uet.jm.core.network.NetworkTestOperation
import com.par9uet.jm.core.network.NetworkTestOutcome
import com.par9uet.jm.core.network.NetworkTestTrace
import com.par9uet.jm.image.JmImageHostHealthManager
import com.par9uet.jm.network.DohManager
import com.par9uet.jm.reader.atom.ReaderBitmapCache
import com.par9uet.jm.reader.atom.ReaderImageDiskCache
import com.par9uet.jm.reader.atom.readerBitmapCacheBudgetBytes
import com.par9uet.jm.reader.coordinator.ReaderRemoteTelemetry
import com.par9uet.jm.reader.molecule.ReaderSourceLoader
import com.par9uet.jm.storage.ReaderPreferences
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** L2 coordinator for reader request priority, decode order and resource ownership. */
class ReaderImagePipeline internal constructor(
    context: Context,
    private val readerPreferences: ReaderPreferences,
    imageHostHealthManager: JmImageHostHealthManager,
    dohManager: DohManager,
    connectionPool: okhttp3.ConnectionPool,
    private val cacheBudgetMb: StateFlow<Int>,
    private val downloadExemptFromCacheLimit: StateFlow<Boolean>,
) {
    private val appContext = context.applicationContext
    val networkGeneration: StateFlow<Long> = imageHostHealthManager.networkGeneration
    private val activityManager = appContext.getSystemService(ActivityManager::class.java)
    // Manifest declares android:largeHeap="true"; use largeMemoryClass so flagship devices whose
    // standard memoryClass is 256MB aren't misclassified as low-RAM single-slot devices.
    private val memoryClassMb = activityManager?.let {
        maxOf(it.memoryClass, it.largeMemoryClass)
    } ?: 256
    private val lowRamDevice = activityManager?.isLowRamDevice ?: false
    private val imageWorkConcurrency =
        ReaderConcurrencyPolicy.imageWorkConcurrency(lowRamDevice, memoryClassMb)
    private val decodeConcurrency = imageWorkConcurrency
    private val networkConcurrency = when {
        lowRamDevice || imageWorkConcurrency <= 1 -> 1
        memoryClassMb >= 512 -> 6
        else -> 4
    }

    private val scopeJob = SupervisorJob()
    private val scope = CoroutineScope(scopeJob + Dispatchers.IO)
    private val networkScheduler = ReaderNetworkScheduler(
        totalConcurrency = networkConcurrency,
        initialBackgroundConcurrency = backgroundNetworkLimit(readerPreferences.prefetchCount.value),
    )
    private val decodeLimiter = ReaderDynamicLimiter(decodeConcurrency)
    private val backgroundDecodeLimiter = if (decodeConcurrency > 1) {
        ReaderDynamicLimiter(decodeConcurrency - 1)
    } else {
        null
    }
    private val bitmapCache = ReaderBitmapCache(readerBitmapCacheBudgetBytes(memoryClassMb))
    // 构造期就按当前总预算落上限；后续变更由 observeCacheBudget 立刻回收（不依赖下一次写入）。
    private val diskCache = ReaderImageDiskCache(
        directory = File(appContext.cacheDir, "reader_pages"),
        scope = scope,
        maxBytes = CacheBudget.readerDiskCacheBytes(
            cacheBudgetMb.value,
            downloadExemptFromCacheLimit.value,
        ),
    )
    private val visibleRequestTracker = ReaderVisibleRequestTracker()
    private val requests = ReaderInFlightRegistry<ReaderInFlightKey, ReaderDecodedPage>(
        scope = scope,
        visibleRequestTracker = visibleRequestTracker,
    )

    // DoH is shared by the HTTP client; CDN ordering remains in the source molecule.
    // 放宽整包硬超时至 25s，避免慢速稳定下载的大长图在 10s 被误砍；真正停滞的节点由读流进展看门狗与 Body-Stall 切线。
    private val httpClient = OkHttpClient.Builder()
        .dns(dohManager)
        .proxySelector(dohManager.proxySelector)
        .connectionPool(connectionPool)
        .dispatcher(okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 12
        })
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .build()
    private val imageHostManager = ReaderImageHostManager(imageHostHealthManager)
    private val sourceLoader = ReaderSourceLoader(
        scope = scope,
        visibleRequestTracker = visibleRequestTracker,
        diskCache = diskCache,
        networkScheduler = networkScheduler,
        imageHostManager = imageHostManager,
        httpClient = httpClient,
        remoteObserver = ReaderRemoteTelemetry(imageHostManager),
        hedgeEnabled = networkConcurrency > 1,
    )

    init {
        appContext.registerComponentCallbacks(bitmapCache)
        observePrefetchConcurrency()
        observeCacheBudget()
    }

    suspend fun loadVisiblePage(page: ReaderPage): ReaderDecodedPage =
        withReaderVisibleLoadDeadline(VISIBLE_LOAD_TIMEOUT_MILLIS) {
            request(page, ReaderRequestPriority.VISIBLE, currentProfile())
        }

    /** Download work is background throughput, not a visible request. */
    suspend fun loadForDownload(page: ReaderPage): ReaderDecodedPage =
        request(page, ReaderRequestPriority.BACKGROUND, ReaderDecodeProfile.DOWNLOAD)

    suspend fun prefetchPage(page: ReaderPage) {
        if (imageWorkConcurrency == 1) {
            prefetchPageSource(page)
        } else {
            request(page, ReaderRequestPriority.PREFETCH, currentProfile())
        }
    }

    /** Source-only warming keeps a single-slot device responsive and avoids bitmap heap growth. */
    suspend fun prefetchPageSource(page: ReaderPage) {
        sourceLoader.prefetchSource(page)
    }

    internal fun adaptivePrefetchPolicy(
        configuredDistance: Int,
        jumpDistance: Int,
        directionStreak: Int,
        pageVelocity: Float,
        turboMode: Boolean,
    ): ReaderPrefetchPolicy = readerAdaptivePrefetchPolicy(
        configuredDistance = configuredDistance,
        memoryClassMb = memoryClassMb,
        lowRamDevice = lowRamDevice,
        singleNetworkSlot = imageWorkConcurrency == 1,
        jumpDistance = jumpDistance,
        directionStreak = directionStreak,
        pageVelocity = pageVelocity,
        networkLatencyMillis = imageHostManager.preferredLatencyMillis(),
        turboMode = turboMode,
    )

    fun cancelPrefetch(pageKey: ReaderPageKey): Boolean {
        val decodedCancelled = requests.cancelPrefetchMatching {
            it.page.stableIdentity() == pageKey.stableIdentity()
        } > 0
        val sourceCancelled = sourceLoader.cancelPrefetch(pageKey)
        return decodedCancelled || sourceCancelled
    }

    fun cancelPrefetchForComic(comicId: Int) {
        if (comicId <= 0) return
        requests.cancelPrefetchMatching { it.page.comicId == comicId }
        sourceLoader.cancelPrefetchForComic(comicId)
    }

    fun cancelAllPrefetch() {
        requests.cancelAllPrefetch()
        sourceLoader.cancelAllPrefetch()
    }

    fun clearMemoryCache() = bitmapCache.clear()

    suspend fun clearDiskCache() = withContext(Dispatchers.IO) { diskCache.clear() }

    fun close() {
        appContext.unregisterComponentCallbacks(bitmapCache)
        requests.cancelAllPrefetch()
        sourceLoader.cancelAllPrefetch()
        diskCache.close()
        scopeJob.cancel()
        bitmapCache.clear()
        httpClient.dispatcher.cancelAll()
        httpClient.connectionPool.evictAll()
    }

    private fun backgroundNetworkLimit(prefetchCount: Int): Int = when {
        networkConcurrency >= 6 -> if (prefetchCount >= 4) 3 else 2
        networkConcurrency >= 4 -> if (prefetchCount >= 5) 3 else 2
        networkConcurrency >= 3 -> if (prefetchCount >= 5) 2 else 1
        else -> 1
    }

    private fun observePrefetchConcurrency() {
        scope.launch {
            readerPreferences.prefetchCount.collect { count ->
                networkScheduler.updateBackgroundLimit(backgroundNetworkLimit(count))
            }
        }
    }

    /**
     * 总预算变化（「缓存控制」调档、无限制、备份恢复）后立刻把阅读磁盘缓存压回新份额。
     *
     * 组件各管各的份额：Coil 侧由 `CoverImageLoaderHolder` 重建 loader 生效，阅读侧原先只在
     * 构造期读一次值，把额度调到已用之下时 reader_pages 会一直挂在旧上限上。这里订阅同一个
     * 设置流，`updateMaxBytes` 内部按 LRU 立即回收。
     */
    private fun observeCacheBudget() {
        scope.launch {
            combine(cacheBudgetMb, downloadExemptFromCacheLimit) { totalMb, exempt ->
                CacheBudget.readerDiskCacheBytes(totalMb, exempt)
            }.collect { diskCache.updateMaxBytes(it) }
        }
    }

    private suspend fun request(
        page: ReaderPage,
        priority: ReaderRequestPriority,
        profile: ReaderDecodeProfile,
    ): ReaderDecodedPage {
        val canonicalPageKey = canonicalPageKey(page.key)
        if (profile != ReaderDecodeProfile.DOWNLOAD) {
            bitmapCache.get(canonicalPageKey, profile)?.let { cached ->
                recordMemoryHit()
                return cached
            }
        }

        val inFlightKey = ReaderInFlightKey(canonicalPageKey, profile.cacheToken)
        return requests.request(inFlightKey, priority) { handle ->
            performLoad(page, priority, profile, canonicalPageKey, handle)
        }
    }

    private suspend fun performLoad(
        page: ReaderPage,
        priority: ReaderRequestPriority,
        profile: ReaderDecodeProfile,
        canonicalPageKey: ReaderPageKey,
        handle: ReaderLoadHandle,
    ): ReaderDecodedPage = withContext(Dispatchers.IO) {
        if (profile != ReaderDecodeProfile.DOWNLOAD) {
            bitmapCache.get(canonicalPageKey, profile)?.let { cached ->
                recordMemoryHit()
                return@withContext cached
            }
        }

        val decodedFile = diskCache.decodedFile(page.key, profile)
        if (page.originSrc.startsWith("content://")) {
            val temporary = diskCache.createSourceTempFile()
            try {
                val uri = page.originSrc.toUri()
                requireNotNull(appContext.contentResolver.openInputStream(uri)) {
                    "无法打开本地页面输入流：$uri"
                }.use { input ->
                    temporary.outputStream().use { output -> input.copyTo(output) }
                }
                return@withContext decodeAndCache(
                    cachePageKey = canonicalPageKey,
                    decoded = withDecodePriority(handle) {
                        recordDecode(NetworkTestOutcome.SUCCESS) { decodeReaderRawFile(temporary, page, profile) }
                    },
                    decodedFile = decodedFile,
                    profile = profile,
                )
            } finally { diskCache.discardTemporary(temporary) }
        }
        val localFile = page.localFile
        if (localFile?.isFile == true) {
            return@withContext decodeAndCache(
                cachePageKey = canonicalPageKey,
                decoded = withDecodePriority(handle) {
                    recordDecode(NetworkTestOutcome.SUCCESS) { decodeReaderRawFile(localFile, page, profile) }
                },
                decodedFile = decodedFile,
                profile = profile,
            )
        }

        if (profile != ReaderDecodeProfile.DOWNLOAD && decodedFile.isFile) {
            val cached = withDecodePriority(handle) {
                recordDecode(NetworkTestOutcome.DISK_CACHE) { decodeReaderDecodedFile(decodedFile, profile) }
            }
            if (cached != null) {
                runCatching { decodedFile.setLastModified(System.currentTimeMillis()) }
                bitmapCache.put(canonicalPageKey, profile, cached.bitmap)
                return@withContext ReaderDecodedPage(cached.bitmap, cached.aspectRatio)
            }
            decodedFile.delete()
        }

        var sourceLease = sourceLoader.acquire(
            page = page,
            priority = priority,
            retryFromDecode = false,
            parentHandle = handle,
        )
        var retriedAfterDecodeFailure = false
        var decodedPage: ReaderDecodedPage? = null
        try {
            while (decodedPage == null) {
                val decoded = try {
                    withDecodePriority(handle) {
                        val outcome = if (sourceLease.source.persistent) NetworkTestOutcome.DISK_CACHE
                        else NetworkTestOutcome.SUCCESS
                        recordDecode(outcome) {
                            decodeReaderRawFile(sourceLease.file, page, profile, sourceLease.source.validatedBounds)
                        }
                    }
                } catch (error: Throwable) {
                    if (
                        !retriedAfterDecodeFailure &&
                        shouldInvalidateSourceAfterDecodeFailure(error)
                    ) {
                        retriedAfterDecodeFailure = true
                        val failedSourceUrl = sourceLease.source.remoteUrl
                        sourceLoader.invalidate(page.key, sourceLease)
                        sourceLease.release()
                        sourceLease = sourceLoader.acquire(
                            page = page,
                            priority = priority,
                            retryFromDecode = true,
                            failedSourceUrl = failedSourceUrl,
                            parentHandle = handle,
                        )
                        continue
                    }
                    throw error
                }
                sourceLoader.promote(
                    sourceLease = sourceLease,
                    forcePersistence = priority == ReaderRequestPriority.VISIBLE || handle.isVisible,
                )
                decodedPage = decodeAndCache(
                    cachePageKey = canonicalPageKey,
                    decoded = decoded,
                    decodedFile = decodedFile,
                    profile = profile,
                )
            }
        } finally {
            sourceLease.release()
        }
        checkNotNull(decodedPage)
    }

    private fun decodeAndCache(
        cachePageKey: ReaderPageKey,
        decoded: DecodedReaderImage,
        decodedFile: File,
        profile: ReaderDecodeProfile,
    ): ReaderDecodedPage {
        if (profile != ReaderDecodeProfile.DOWNLOAD) {
            bitmapCache.put(cachePageKey, profile, decoded.bitmap)
            diskCache.scheduleDecodedCacheWrite(decodedFile, decoded.bitmap, profile.webpQuality)
        }
        return ReaderDecodedPage(decoded.bitmap, decoded.aspectRatio)
    }

    private fun recordMemoryHit() {
        NetworkTestTrace.record(NetworkTestOperation.READER_DECODE, NetworkTestOutcome.MEMORY_CACHE, durationMs = 0L)
    }

    private inline fun <T> recordDecode(success: NetworkTestOutcome, decode: () -> T): T {
        val startedAt = System.nanoTime()
        var outcome = NetworkTestOutcome.INVALID_RESPONSE
        try {
            return decode().also { if (it != null) outcome = success }
        } finally {
            NetworkTestTrace.record(
                NetworkTestOperation.READER_DECODE,
                outcome,
                durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt),
            )
        }
    }

    private suspend fun <T> withDecodePriority(
        handle: ReaderLoadHandle,
        block: suspend () -> T,
    ): T {
        if (handle.isVisible) return decodeLimiter.withPermit(block)
        val backgroundLimiter = backgroundDecodeLimiter
        if (backgroundLimiter == null) {
            if (handle.priority == ReaderRequestPriority.PREFETCH) {
                handle.awaitVisible()
            } else {
                handle.awaitBackgroundTurn()
            }
            return decodeLimiter.withPermit(block)
        }
        if (backgroundLimiter.limit <= 0 && handle.priority == ReaderRequestPriority.PREFETCH) {
            while (!handle.isVisible && backgroundLimiter.limit <= 0) {
                delay(PRIORITY_RETRY_DELAY_MILLIS)
            }
            if (handle.isVisible) return decodeLimiter.withPermit(block)
        } else if (backgroundLimiter.limit <= 0) {
            handle.awaitBackgroundTurn()
            return decodeLimiter.withPermit(block)
        }

        while (true) {
            if (handle.isVisible) return decodeLimiter.withPermit(block)
            if (backgroundLimiter.tryAcquire()) {
                if (handle.isVisible) {
                    backgroundLimiter.release()
                    continue
                }
                return try {
                    decodeLimiter.withPermit(block)
                } finally {
                    backgroundLimiter.release()
                }
            }
            delay(PRIORITY_RETRY_DELAY_MILLIS)
        }
    }

    private fun canonicalPageKey(pageKey: ReaderPageKey): ReaderPageKey =
        pageKey.copy(sourceIdentity = readerLogicalSourceIdentity(pageKey.sourceIdentity))

    private fun currentProfile(): ReaderDecodeProfile = ReaderDecodeProfile.HIGH

    private fun shouldInvalidateSourceAfterDecodeFailure(error: Throwable): Boolean =
        error !is CancellationException && error !is OutOfMemoryError

    private companion object {
        const val PRIORITY_RETRY_DELAY_MILLIS = 24L
        const val VISIBLE_LOAD_TIMEOUT_MILLIS = 24_000L
    }
}
