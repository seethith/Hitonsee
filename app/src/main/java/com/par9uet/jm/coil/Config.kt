package com.par9uet.jm.coil

import android.app.ActivityManager
import android.content.Context
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import java.util.concurrent.TimeUnit
import com.par9uet.jm.BuildConfig
import com.par9uet.jm.cache.CacheBudget
import com.par9uet.jm.cache.getCommonCacheDir
import com.par9uet.jm.image.isClearlyNonImageContentType
import com.par9uet.jm.network.DeviceWebViewUserAgent
import com.par9uet.jm.network.applyAppHttpDefaults
import java.io.IOException
import okhttp3.Cache
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient

private val cdnHeaderInterceptor = Interceptor { chain ->
    val request = chain.request().newBuilder()
        .header("User-Agent", DeviceWebViewUserAgent.currentOrChromeFallback())
        .header("Referer", "https://18comic.vip")
        .build()
    chain.proceed(request)
}

/**
 * 封面脏响应保护：拦截非图片 HTML/报错页及 0 字节空包，防止写入磁盘缓存；
 * 遇到 0 字节空响应时附带秒级 `?ts=` 重试 1 次以击穿 CDN 边缘坏缓存，仍无效则抛出异常触发镜像切换。
 */
private val coverPayloadGuardInterceptor = Interceptor { chain ->
    val request = chain.request()
    var response = chain.proceed(request)
    if (!response.isSuccessful) return@Interceptor response
    if (isClearlyNonImageContentType(response.header("Content-Type"))) {
        response.close()
        throw IOException("封面响应格式无效")
    }
    if (response.body.contentLength() == 0L) {
        response.close()
        if (request.url.queryParameter("ts") == null) {
            val cacheBustedUrl = request.url.newBuilder()
                .addQueryParameter("ts", (System.currentTimeMillis() / 1_000L).toString())
                .build()
            response = chain.proceed(request.newBuilder().url(cacheBustedUrl).build())
            if (!response.isSuccessful) return@Interceptor response
            if (isClearlyNonImageContentType(response.header("Content-Type"))) {
                response.close()
                throw IOException("封面响应格式无效")
            }
            if (response.body.contentLength() == 0L) {
                response.close()
                throw IOException("封面响应为空")
            }
            return@Interceptor response
        }
        throw IOException("封面响应为空")
    }
    response
}

/**
 * 封面专用 ImageLoader：独立 Dispatcher，连接池与 CDN 客户端共享。
 * 传输层上限：全局 12、每 host 4；带门控参数的封面由 Fetcher 再按设备限流。
 */
internal fun createAsyncImageLoader(
    context: Context,
    dns: Dns,
    thumbnailCache: CoverThumbnailCache,
    coverDiskCacheMb: Int = CacheBudget.coverDiskCacheMb(CacheBudget.DEFAULT_TOTAL_MB),
    connectionPool: ConnectionPool,
    httpCache: Cache? = null,
): ImageLoader {
    val coverDispatcher = Dispatcher().apply {
        maxRequests = 24
        maxRequestsPerHost = 6
    }
    val activityManager = context.getSystemService(ActivityManager::class.java)
    val visibleFetches = if (activityManager?.isLowRamDevice != false) 2 else 6
    return ImageLoader.Builder(context)
        .components {
            add(VisibleCoverFetcherFactory(thumbnailCache, visibleFetches))
            add(VisibleCoverDecoderFactory(thumbnailCache))
            add(coil.decode.ImageDecoderDecoder.Factory())
        }
        .memoryCache {
            MemoryCache.Builder(context)
                .maxSizePercent(0.20)
                .build()
        }
        .callFactory {
            val imageClient = OkHttpClient.Builder()
                .applyAppHttpDefaults(
                    dns = dns,
                    connectionPool = connectionPool,
                    // Coil owns its dedicated DiskCache + CoverThumbnailCache; omit OkHttp http_cache
                    // so covers do not duplicate on disk or evict API responses from the 20MB pool.
                    cache = null,
                    connectSeconds = 12,
                    readSeconds = 25,
                    writeSeconds = 25,
                    callSeconds = 35,
                )
                .retryOnConnectionFailure(true)
                .addInterceptor(cdnHeaderInterceptor)
                .dispatcher(coverDispatcher)
                .build()
            val coverClient = imageClient.newBuilder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS)
                .callTimeout(10, TimeUnit.SECONDS)
                .addInterceptor(coverPayloadGuardInterceptor)
                .apply { if (BuildConfig.DEBUG) eventListenerFactory { CoverNetworkTiming() } }
                .build()
            Call.Factory { request ->
                val client = if (coverPath.matches(request.url.encodedPath)) coverClient else imageClient
                client.newCall(request)
            }
        }
        // coverDiskCacheMb 已是组件配额（MB，由总预算 × COVER_SHARE 推导），
        // 这里只换算字节，不得再当作总额度二次分享额。
        .diskCache {
            DiskCache.Builder()
                .directory(getCommonCacheDir(context))
                .maxSizeBytes(CacheBudget.componentMbToBytes(coverDiskCacheMb))
                .build()
        }
        .build()
}

private val coverPath = Regex("/media/albums/[0-9]+_3x4\\.jpg")
