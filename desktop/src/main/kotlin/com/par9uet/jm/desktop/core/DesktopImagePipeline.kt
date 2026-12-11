package com.par9uet.jm.desktop.core

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import io.github.jukomu.jmcomic.core.crypto.JmImageTool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * High-speed Desktop image & cover pipeline:
 * - Cross-domain-family CDN interleaving & 180ms hedged racing
 * - Separate cover (12-way) & reader page (6-way) concurrency pools so covers never starve pages
 * - Native Skia WebP/JPEG/PNG decoding + JM anti-scrape vertical-slice descrambling
 * - Bounded LRU ImageBitmap memory cache + disk cache
 */
class DesktopImagePipeline(
    private val client: DesktopJmClient,
) {
    private val coverSemaphore = Semaphore(12)
    private val pageSemaphore = Semaphore(6)
    private val hostPenalties = ConcurrentHashMap<String, Long>()
    private val hostEwmaLatencyMs = ConcurrentHashMap<String, Double>()
    private val coverCacheDir = File(DesktopPaths.cacheDir, "covers").apply { mkdirs() }
    private val pageCacheDir = File(DesktopPaths.cacheDir, "pages").apply { mkdirs() }

    private val memoryCache: MutableMap<String, ImageBitmap> = Collections.synchronizedMap(
        object : LinkedHashMap<String, ImageBitmap>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean =
                size > 180
        }
    )

    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun clearMemoryCache() {
        memoryCache.clear()
    }

    /** Synchronous RAM cache peek so single-page flipping renders Frame 0 with zero flicker. */
    fun getCachedChapterPage(page: DesktopChapterPage): ImageBitmap? =
        memoryCache["page:${page.photoId}:${page.filename}"]

    suspend fun loadCover(comicId: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val key = "cover:$comicId"
        memoryCache[key]?.let { return@withContext it }

        val diskFile = File(coverCacheDir, "$comicId.img")
        if (diskFile.exists() && diskFile.length() > 128L) {
            decodeSkiaBitmap(diskFile.readBytes())?.let { bmp ->
                memoryCache[key] = bmp
                return@withContext bmp
            }
        }

        val path = "/media/albums/${comicId}_3x4.jpg"
        val bytes = fetchRacedBytes(path, shardSeed = comicId, semaphore = coverSemaphore)
            ?: return@withContext null
        val bmp = decodeSkiaBitmap(bytes) ?: return@withContext null
        runCatching { diskFile.writeBytes(bytes) }
        memoryCache[key] = bmp
        bmp
    }

    suspend fun loadGenericUrl(url: String): ImageBitmap? = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext null
        val key = "url:$url"
        memoryCache[key]?.let { return@withContext it }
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
                extraFallbackUrl = url,
            )
        } else {
            coverSemaphore.withPermit { fetchDirectBytes(url) }
        } ?: return@withContext null
        val bmp = decodeSkiaBitmap(bytes) ?: return@withContext null
        memoryCache[key] = bmp
        bmp
    }

    suspend fun loadAvatar(rawAvatarUrl: String): ImageBitmap? = withContext(Dispatchers.IO) {
        if (rawAvatarUrl.isBlank()) return@withContext null
        val key = "avatar:$rawAvatarUrl"
        memoryCache[key]?.let { return@withContext it }
        val parsed = rawAvatarUrl.toHttpUrlOrNull()
        val bytes = if (parsed != null) {
            if (parsed.encodedPath.startsWith("/media/users/")) {
                fetchRacedBytes(
                    path = parsed.encodedPath,
                    shardSeed = rawAvatarUrl.hashCode(),
                    semaphore = coverSemaphore,
                    extraFallbackUrl = rawAvatarUrl,
                )
            } else {
                coverSemaphore.withPermit { fetchDirectBytes(rawAvatarUrl) }
            }
        } else {
            val clean = if (rawAvatarUrl.startsWith("/")) rawAvatarUrl else "/media/users/$rawAvatarUrl"
            fetchRacedBytes(clean, shardSeed = rawAvatarUrl.hashCode(), semaphore = coverSemaphore)
        } ?: return@withContext null
        val bmp = decodeSkiaBitmap(bytes) ?: return@withContext null
        memoryCache[key] = bmp
        bmp
    }

    suspend fun loadChapterPage(
        page: DesktopChapterPage,
        localFile: File? = null,
    ): ImageBitmap? = withContext(Dispatchers.IO) {
        val key = "page:${page.photoId}:${page.filename}"
        memoryCache[key]?.let { return@withContext it }

        // 1. Offline downloaded file (already descrambled PNG/WebP or raw)
        if (localFile != null && localFile.exists() && localFile.length() > 128L) {
            decodeSkiaBitmap(localFile.readBytes())?.let { bmp ->
                memoryCache[key] = bmp
                return@withContext bmp
            }
        }

        // 2. Disk cache (raw bytes)
        val cacheFile = File(pageCacheDir, "${page.photoId}_${page.filename.replace('/', '_')}")
        val rawBytes = if (cacheFile.exists() && cacheFile.length() > 128L) {
            cacheFile.readBytes()
        } else {
            fetchRacedBytes(
                path = page.urlPath,
                shardSeed = (page.photoId.toInt() xor page.filename.hashCode()),
                semaphore = pageSemaphore,
            )?.also { bytes -> runCatching { cacheFile.writeBytes(bytes) } }
        } ?: return@withContext null

        val bmp = decodeAndDescramble(rawBytes, page) ?: return@withContext null
        memoryCache[key] = bmp
        bmp
    }

    suspend fun downloadAndDescrambleToPngBytes(page: DesktopChapterPage): ByteArray? = withContext(Dispatchers.IO) {
        val rawBytes = fetchRacedBytes(
            path = page.urlPath,
            shardSeed = (page.photoId.toInt() xor page.filename.hashCode()),
            semaphore = pageSemaphore,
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
        fetchRacedBytes("/media/albums/${comicId}_3x4.jpg", shardSeed = comicId, semaphore = coverSemaphore)
    }

    fun prefetchPages(pages: List<DesktopChapterPage>) {
        pages.forEach { page ->
            val key = "page:${page.photoId}:${page.filename}"
            if (memoryCache.containsKey(key)) return@forEach
            prefetchScope.async {
                runCatching { loadChapterPage(page) }
            }
        }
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
        // Only shard lightly across top-2 distinct-family hosts when BOTH are genuinely fast (< 450ms)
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
        extraFallbackUrl: String? = null,
    ): ByteArray? = semaphore.withPermit {
        val hosts = orderedHosts(shardSeed)
        if (hosts.isEmpty()) {
            return@withPermit extraFallbackUrl?.let { fetchDirectBytes(it) }
        }
        val first = hosts.first()
        val second = hosts.drop(1).firstOrNull { domainFamily(it) != domainFamily(first) }
            ?: hosts.getOrNull(1)

        // Hedged race: start primary; only hedge to a second distinct family if primary takes > 350ms
        // (avoids wasting 2x sockets/bandwidth when primary responds in ~180ms!).
        val winner = if (second != null) {
            coroutineScope {
                val primary = async(Dispatchers.IO) { fetchFromHost(first, path) }
                val backup = async(Dispatchers.IO) {
                    delay(350L)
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

    private fun fetchFromHost(host: String, path: String): ByteArray? {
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

    private fun fetchDirectBytes(url: String): ByteArray? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                .build()
            client.imageHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                if (contentType.contains("text/html") || contentType.contains("application/json")) {
                    return null
                }
                val bytes = resp.body.bytes()
                if (bytes.size < 128) null else bytes
            }
        }.getOrNull()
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
}
