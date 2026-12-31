package com.par9uet.jm.desktop.core

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import io.github.jukomu.jmcomic.core.crypto.JmImageTool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * High-speed Desktop image & cover pipeline (aligned with Android ReaderImagePipeline):
 * - Dedicated priority semaphores: visible pages (6-way) NEVER wait behind background prefetch (3-way)
 * - In-flight page deduplication: visible page joins an already-running prefetch instead of re-downloading
 * - Stale prefetch cancellation when reader jumps/scrolls away
 * - EWMA latency-ranked CDN pool with cross-domain-family interleaving
 * - Fast 120ms hedged racing for visible reader pages + Body-Stall throughput watchdog
 * - Native Skia decoding + JM anti-scrape vertical-slice descrambling
 */
class DesktopImagePipeline(
    private val client: DesktopJmClient,
) {
    private val coverSemaphore = Semaphore(12)
    private val visiblePageSemaphore = Semaphore(6)
    private val prefetchPageSemaphore = Semaphore(3)

    private data class InFlightPage(
        val deferred: Deferred<ImageBitmap?>,
        val waiters: AtomicInteger = AtomicInteger(0),
    )

    private val hostPenalties = ConcurrentHashMap<String, Long>()
    private val hostEwmaLatencyMs = ConcurrentHashMap<String, Double>()
    private val inFlightPages = ConcurrentHashMap<String, InFlightPage>()
    private val activePrefetchJobs = ConcurrentHashMap<String, Job>()

    private val coverCacheDir = File(DesktopPaths.cacheDir, "covers").apply { mkdirs() }
    private val pageCacheDir = File(DesktopPaths.cacheDir, "pages").apply { mkdirs() }

    private val memoryCacheLock = Any()
    private val memoryCache = LinkedHashMap<String, ImageBitmap>(128, 0.75f, true)
    private var memoryCacheBytes = 0L

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun estimateBitmapBytes(bmp: ImageBitmap): Long =
        bmp.width.toLong().coerceAtLeast(1L) * bmp.height.toLong().coerceAtLeast(1L) * 4L

    private fun getFromMemoryCache(key: String): ImageBitmap? = synchronized(memoryCacheLock) {
        memoryCache[key]
    }

    private fun containsInMemoryCache(key: String): Boolean = synchronized(memoryCacheLock) {
        memoryCache.containsKey(key)
    }

    private fun putInMemoryCache(key: String, bmp: ImageBitmap) = synchronized(memoryCacheLock) {
        val prev = memoryCache.put(key, bmp)
        if (prev != null) {
            memoryCacheBytes = (memoryCacheBytes - estimateBitmapBytes(prev)).coerceAtLeast(0L)
        }
        memoryCacheBytes += estimateBitmapBytes(bmp)
        val iter = memoryCache.entries.iterator()
        while (iter.hasNext() && (memoryCache.size > MAX_MEMORY_CACHE_ITEMS || memoryCacheBytes > MAX_MEMORY_CACHE_BYTES)) {
            val eldest = iter.next()
            memoryCacheBytes = (memoryCacheBytes - estimateBitmapBytes(eldest.value)).coerceAtLeast(0L)
            iter.remove()
        }
    }

    fun clearMemoryCache() = synchronized(memoryCacheLock) {
        memoryCache.clear()
        memoryCacheBytes = 0L
    }

    /** Synchronous RAM cache peek so single-page flipping renders Frame 0 with zero flicker. */
    fun getCachedChapterPage(page: DesktopChapterPage): ImageBitmap? =
        getFromMemoryCache("page:${page.photoId}:${page.filename}")

    suspend fun loadCover(comicId: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val key = "cover:$comicId"
        getFromMemoryCache(key)?.let { return@withContext it }

        val diskFile = File(coverCacheDir, "$comicId.img")
        if (diskFile.exists() && diskFile.length() > 128L) {
            val cached = runCatching { decodeSkiaBitmap(diskFile.readBytes()) }.getOrNull()
            if (cached != null) {
                putInMemoryCache(key, cached)
                return@withContext cached
            }
            runCatching { diskFile.delete() }
        }

        val path = "/media/albums/${comicId}_3x4.jpg"
        val bytes = fetchRacedBytes(
            path = path,
            shardSeed = comicId,
            semaphore = coverSemaphore,
            hedgeDelayMs = 300L,
        ) ?: return@withContext null
        val bmp = decodeSkiaBitmap(bytes) ?: return@withContext null
        writeBytesAtomic(diskFile, bytes)
        putInMemoryCache(key, bmp)
        bmp
    }

    suspend fun loadGenericUrl(url: String): ImageBitmap? = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext null
        val key = "url:$url"
        getFromMemoryCache(key)?.let { return@withContext it }
        val parsed = url.toHttpUrlOrNull()
        val bytes = if (parsed != null && isJmImagePath(parsed.encodedPath)) {
            val pathWithQuery = buildString {
                append(parsed.encodedPath)
                parsed.encodedQuery?.takeIf { it.isNotBlank() }?.let { append('?').append(it) }
            }
            fetchRacedBytes(
                path = pathWithQuery,
                shardSeed = url.hashCode(),
                semaphore = coverSemaphore,
                hedgeDelayMs = 300L,
                extraFallbackUrl = url,
            )
        } else {
            coverSemaphore.withPermit { fetchDirectBytes(url) }
        } ?: return@withContext null
        val bmp = decodeSkiaBitmap(bytes) ?: return@withContext null
        putInMemoryCache(key, bmp)
        bmp
    }

    suspend fun loadAvatar(rawAvatarUrl: String): ImageBitmap? = withContext(Dispatchers.IO) {
        if (rawAvatarUrl.isBlank()) return@withContext null
        val key = "avatar:$rawAvatarUrl"
        getFromMemoryCache(key)?.let { return@withContext it }
        val parsed = rawAvatarUrl.toHttpUrlOrNull()
        val bytes = if (parsed != null) {
            if (parsed.encodedPath.startsWith("/media/users/")) {
                fetchRacedBytes(
                    path = parsed.encodedPath,
                    shardSeed = rawAvatarUrl.hashCode(),
                    semaphore = coverSemaphore,
                    hedgeDelayMs = 300L,
                    extraFallbackUrl = rawAvatarUrl,
                )
            } else {
                coverSemaphore.withPermit { fetchDirectBytes(rawAvatarUrl) }
            }
        } else {
            val clean = if (rawAvatarUrl.startsWith("/")) rawAvatarUrl else "/media/users/$rawAvatarUrl"
            fetchRacedBytes(clean, shardSeed = rawAvatarUrl.hashCode(), semaphore = coverSemaphore, hedgeDelayMs = 300L)
        } ?: return@withContext null
        val bmp = decodeSkiaBitmap(bytes) ?: return@withContext null
        putInMemoryCache(key, bmp)
        bmp
    }

    suspend fun loadChapterPage(
        page: DesktopChapterPage,
        localFile: File? = null,
        isPrefetch: Boolean = false,
    ): ImageBitmap? = withContext(Dispatchers.IO) {
        val key = "page:${page.photoId}:${page.filename}"
        getFromMemoryCache(key)?.let { return@withContext it }

        val entry = inFlightPages.compute(key) { _, existing ->
            if (existing != null && !existing.deferred.isCancelled) {
                existing
            } else {
                val created = ioScope.async {
                    try {
                        loadChapterPageInternal(key, page, localFile, isPrefetch)
                    } finally {
                        inFlightPages.compute(key) { _, current ->
                            if (current?.deferred === coroutineContext[Job]) null else current
                        }
                    }
                }
                InFlightPage(created)
            }
        }!!

        entry.waiters.incrementAndGet()
        var decremented = false
        try {
            entry.deferred.await()
        } catch (ce: CancellationException) {
            decremented = true
            val remaining = entry.waiters.decrementAndGet()
            if (isPrefetch && remaining <= 0 && !entry.deferred.isCompleted) {
                entry.deferred.cancel()
            }
            throw ce
        } finally {
            if (!decremented) {
                entry.waiters.decrementAndGet()
            }
        }
    }

    private suspend fun loadChapterPageInternal(
        key: String,
        page: DesktopChapterPage,
        localFile: File?,
        isPrefetch: Boolean,
    ): ImageBitmap? {
        getFromMemoryCache(key)?.let { return it }

        // 1. Offline downloaded file (already descrambled)
        if (localFile != null && localFile.exists() && localFile.length() > 128L) {
            runCatching { decodeSkiaBitmap(localFile.readBytes()) }.getOrNull()?.let { bmp ->
                putInMemoryCache(key, bmp)
                return bmp
            }
        }

        // 2. Disk cache (raw bytes) — delete corrupted cache file and fall back to network
        val cacheFile = File(pageCacheDir, "${page.photoId}_${page.filename.replace('/', '_')}")
        if (cacheFile.exists() && cacheFile.length() > 128L) {
            val cachedBmp = runCatching { decodeAndDescramble(cacheFile.readBytes(), page) }.getOrNull()
            if (cachedBmp != null) {
                putInMemoryCache(key, cachedBmp)
                return cachedBmp
            }
            runCatching { cacheFile.delete() }
        }

        if (page.urlPath.isBlank()) return null

        val rawBytes = fetchRacedBytes(
            path = page.urlPath,
            shardSeed = (page.photoId.toInt() xor page.filename.hashCode()),
            semaphore = if (isPrefetch) prefetchPageSemaphore else visiblePageSemaphore,
            // Visible reader pages race at 120ms (matching Android's fast visible hedge!);
            // background prefetch hedges conservatively at 400ms to conserve bandwidth.
            hedgeDelayMs = if (isPrefetch) 400L else 120L,
        ) ?: return null

        val bmp = decodeAndDescramble(rawBytes, page) ?: return null
        writeBytesAtomic(cacheFile, rawBytes)
        putInMemoryCache(key, bmp)
        return bmp
    }

    suspend fun downloadAndDescrambleToPngBytes(page: DesktopChapterPage): ByteArray? = withContext(Dispatchers.IO) {
        val rawBytes = fetchRacedBytes(
            path = page.urlPath,
            shardSeed = (page.photoId.toInt() xor page.filename.hashCode()),
            semaphore = prefetchPageSemaphore,
            hedgeDelayMs = 350L,
        ) ?: return@withContext null
        val skia = decodeAndDescrambleSkia(rawBytes, page) ?: return@withContext null
        try {
            val data = skia.encodeToData(org.jetbrains.skia.EncodedImageFormat.WEBP, 90)
                ?: skia.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)
            data?.bytes
        } finally {
            skia.close()
        }
    }

    suspend fun downloadCoverBytes(comicId: Int): ByteArray? = withContext(Dispatchers.IO) {
        fetchRacedBytes("/media/albums/${comicId}_3x4.jpg", shardSeed = comicId, semaphore = coverSemaphore, hedgeDelayMs = 300L)
    }

    /**
     * Prefetches target window pages and cancels any stale prefetch jobs outside the active window
     * so fast scrolling never clogs the pipeline with pages you already scrolled past.
     */
    fun prefetchPages(pages: List<DesktopChapterPage>) {
        val keepKeys = pages.map { "page:${it.photoId}:${it.filename}" }.toSet()
        // Cancel stale prefetches outside the current reading window
        activePrefetchJobs.entries.toList().forEach { (k, job) ->
            if (k !in keepKeys) {
                job.cancel()
                activePrefetchJobs.remove(k)
            }
        }
        pages.forEach { page ->
            if (page.urlPath.isBlank()) return@forEach
            val key = "page:${page.photoId}:${page.filename}"
            if (containsInMemoryCache(key) || activePrefetchJobs[key]?.isActive == true) return@forEach
            val job = ioScope.async {
                try {
                    runCatching { loadChapterPage(page, isPrefetch = true) }
                } finally {
                    activePrefetchJobs.remove(key)
                }
            }
            activePrefetchJobs[key] = job
        }
    }

    fun cancelAllPrefetches() {
        activePrefetchJobs.values.forEach { it.cancel() }
        activePrefetchJobs.clear()
    }

    private fun isJmImagePath(path: String): Boolean =
        path.startsWith("/media/blogs/") ||
            path.startsWith("/media/albums/") ||
            path.startsWith("/media/photos/") ||
            path.startsWith("/media/users/") ||
            path.startsWith("/static/resources/images/")

    private fun orderedHosts(shardSeed: Int): List<String> {
        val now = System.currentTimeMillis()
        val base = client.imageHosts.value.distinct()
        val healthy = base.filter { (hostPenalties[it] ?: 0L) <= now }
        val pool = if (healthy.isNotEmpty()) healthy else base
        // Rank healthy hosts by measured EWMA latency (fast 180ms hosts stay pinned at front; slow 1500ms hosts sink)
        val ranked = pool.sortedWith(
            compareBy<String> { hostEwmaLatencyMs[it] ?: 360.0 }
                .thenBy { base.indexOf(it) }
        )
        val interleaved = interleaveByFamily(ranked)
        if (interleaved.size <= 2) return interleaved
        // Shard lightly across top-2 distinct-family hosts when BOTH are genuinely fast (< 450ms)
        val lat0 = hostEwmaLatencyMs[interleaved[0]] ?: 360.0
        val lat1 = hostEwmaLatencyMs[interleaved[1]] ?: 360.0
        return if (lat1 <= lat0 * 1.45 && lat1 < 450.0 && abs(shardSeed) % 2 == 1) {
            listOf(interleaved[1], interleaved[0]) + interleaved.drop(2)
        } else {
            interleaved
        }
    }

    private fun interleaveByFamily(hosts: List<String>): List<String> {
        if (hosts.size <= 2) return hosts
        val buckets = linkedMapOf<String, ArrayDeque<String>>()
        for (h in hosts) {
            buckets.getOrPut(domainFamily(h)) { ArrayDeque() }.addLast(h)
        }
        if (buckets.size <= 1) return hosts
        val out = ArrayList<String>(hosts.size)
        while (out.size < hosts.size) {
            var added = false
            for (q in buckets.values) {
                if (q.isNotEmpty()) {
                    out += q.removeFirst()
                    added = true
                }
            }
            if (!added) break
        }
        return out
    }

    private suspend fun fetchRacedBytes(
        path: String,
        shardSeed: Int,
        semaphore: Semaphore,
        hedgeDelayMs: Long = 200L,
        extraFallbackUrl: String? = null,
    ): ByteArray? = semaphore.withPermit {
        val hosts = orderedHosts(shardSeed)
        if (hosts.isEmpty()) {
            return@withPermit extraFallbackUrl?.let { fetchDirectBytes(it) }
        }
        val first = hosts.first()
        val second = hosts.drop(1).firstOrNull { domainFamily(it) != domainFamily(first) }
            ?: hosts.getOrNull(1)

        val winner = if (second != null) {
            coroutineScope {
                val primary = async(Dispatchers.IO) { fetchFromHost(first, path) }
                val backup = async(Dispatchers.IO) {
                    delay(hedgeDelayMs)
                    fetchFromHost(second, path)
                }
                try {
                    val firstDone = select<Pair<ByteArray?, Boolean>> {
                        primary.onAwait { it to true }
                        backup.onAwait { it to false }
                    }
                    if (firstDone.first != null) {
                        if (firstDone.second) backup.cancel() else primary.cancel()
                        firstDone.first
                    } else {
                        if (firstDone.second) backup.await() else primary.await()
                    }
                } catch (ce: CancellationException) {
                    primary.cancel()
                    backup.cancel()
                    throw ce
                }
            }
        } else {
            fetchFromHost(first, path)
        }
        if (winner != null) return@withPermit winner

        // Fallback through up to 3 remaining distinct-family hosts
        for (host in hosts.filterNot { it == first || it == second }.take(3)) {
            val bytes = fetchFromHost(host, path)
            if (bytes != null) return@withPermit bytes
        }
        if (!extraFallbackUrl.isNullOrBlank()) {
            return@withPermit fetchDirectBytes(extraFallbackUrl)
        }
        null
    }

    private suspend fun fetchFromHost(host: String, path: String): ByteArray? {
        val url = "https://$host$path"
        val t0 = System.currentTimeMillis()
        val bytes = fetchDirectBytes(url)
        val elapsedMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L).toDouble()
        if (bytes == null) {
            hostPenalties[host] = System.currentTimeMillis() + 60_000L
            hostEwmaLatencyMs[host] = ((hostEwmaLatencyMs[host] ?: 600.0) * 0.5 + 2500.0 * 0.5)
        } else {
            hostPenalties.remove(host)
            val prev = hostEwmaLatencyMs[host]
            hostEwmaLatencyMs[host] = if (prev == null) elapsedMs else (prev * 0.65 + elapsedMs * 0.35)
        }
        return bytes
    }

    /**
     * Fetches image bytes with cooperative OkHttp cancellation + Body-Stall watchdog:
     * - Cancelling the coroutine immediately calls `call.cancel()` so raced losers abort instantly
     *   instead of blocking `coroutineScope` exit (true min(t1, t2)).
     * - If a CDN node trickles < 8 KB/s after 2.5s elapsed or stalls with no progress for 4s,
     *   abort early so the raced backup / next healthy CDN completes immediately.
     */
    private suspend fun fetchDirectBytes(url: String): ByteArray? {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val req = Request.Builder()
            .url(url)
            .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
            .build()
        val call = client.imageHttpClient.newCall(req)
        val cancelHandle = ctx[Job]?.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        return try {
            call.execute().use { resp ->
                ctx.ensureActive()
                if (!resp.isSuccessful) return null
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                if (contentType.contains("text/html") || contentType.contains("application/json")) {
                    return null
                }
                val stream = resp.body.byteStream()
                val out = ByteArrayOutputStream(32 * 1024)
                val buf = ByteArray(16 * 1024)
                val bodyStartMs = System.currentTimeMillis()
                var lastProgressMs = bodyStartMs
                var totalRead = 0L
                while (true) {
                    ctx.ensureActive()
                    val n = stream.read(buf)
                    if (n < 0) break
                    val now = System.currentTimeMillis()
                    if (n > 0) {
                        out.write(buf, 0, n)
                        totalRead += n
                        lastProgressMs = now
                    }
                    val elapsed = now - bodyStartMs
                    // Body-stall check: < 8 KB/s after 2.5s OR 4s without progress
                    if ((elapsed > 2_500L && totalRead < (elapsed * 8L)) || (now - lastProgressMs > 4_000L)) {
                        call.cancel()
                        return null
                    }
                }
                val bytes = out.toByteArray()
                if (bytes.size < 128) null else bytes
            }
        } catch (ce: CancellationException) {
            call.cancel()
            throw ce
        } catch (_: Throwable) {
            if (!ctx[Job]?.isActive.let { it ?: true }) {
                throw CancellationException("Image fetch cancelled")
            }
            null
        } finally {
            cancelHandle?.dispose()
        }
    }

    private fun writeBytesAtomic(target: File, bytes: ByteArray) {
        runCatching {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.${System.nanoTime()}.tmp")
            try {
                tmp.writeBytes(bytes)
                try {
                    Files.move(
                        tmp.toPath(),
                        target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE,
                    )
                } catch (_: Throwable) {
                    Files.move(
                        tmp.toPath(),
                        target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                }
            } finally {
                if (tmp.exists()) runCatching { tmp.delete() }
            }
        }
    }

    private fun decodeSkiaBitmap(bytes: ByteArray): ImageBitmap? = runCatching {
        val img = Image.makeFromEncoded(bytes)
        try {
            img.toComposeImageBitmap()
        } finally {
            img.close()
        }
    }.getOrNull()

    private fun decodeAndDescramble(bytes: ByteArray, page: DesktopChapterPage): ImageBitmap? {
        val descrambled = decodeAndDescrambleSkia(bytes, page) ?: return null
        return try {
            descrambled.toComposeImageBitmap()
        } finally {
            descrambled.close()
        }
    }

    private fun decodeAndDescrambleSkia(bytes: ByteArray, page: DesktopChapterPage): Image? = runCatching {
        val src = Image.makeFromEncoded(bytes)
        val isGif = page.filename.endsWith(".gif", ignoreCase = true)
        // CRITICAL: JM anti-scrape MD5 hashes (photoId + filenameWithoutSuffix), e.g. "00001", NOT "00001.webp"!
        val filenameWithoutSuffix = page.filename.substringBeforeLast('.')
        val segments = if (isGif) 0 else runCatching {
            JmImageTool.calculateNumSegments(page.scrambleId, page.photoId, filenameWithoutSuffix)
        }.getOrDefault(0)

        if (segments <= 1) {
            return@runCatching src
        }

        val w = src.width
        val h = src.height
        val surface = Surface.makeRasterN32Premul(w, h)
        try {
            val canvas = surface.canvas
            val remainder = h % segments
            val baseHeight = h / segments
            var dstY = 0
            for (i in 0 until segments) {
                val sliceH = if (i == 0) baseHeight + remainder else baseHeight
                val srcY = if (i == 0) h - sliceH else h - baseHeight * (i + 1) - remainder
                canvas.drawImageRect(
                    src,
                    Rect.makeXYWH(0f, srcY.toFloat(), w.toFloat(), sliceH.toFloat()),
                    Rect.makeXYWH(0f, dstY.toFloat(), w.toFloat(), sliceH.toFloat()),
                )
                dstY += sliceH
            }
            surface.makeImageSnapshot()
        } finally {
            surface.close()
            src.close()
        }
    }.getOrNull()

    private fun domainFamily(host: String): String {
        val parts = host.lowercase().split('.')
        return if (parts.size >= 2) parts.takeLast(2).joinToString(".") else host.lowercase()
    }

    private companion object {
        const val MAX_MEMORY_CACHE_ITEMS = 180
        const val MAX_MEMORY_CACHE_BYTES = 192L * 1024L * 1024L
    }
}
