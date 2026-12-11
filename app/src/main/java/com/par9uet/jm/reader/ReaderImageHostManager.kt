package com.par9uet.jm.reader

import com.par9uet.jm.image.JmImageHostHealth
import com.par9uet.jm.image.isJmImagePathAllowed
import com.par9uet.jm.image.isSdkJmImageHost
import com.par9uet.jm.image.normalizeJmImageHost
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Reader-specific URL rewriting over the shared JM host health state. */
internal class ReaderImageHostManager(
    private val healthManager: JmImageHostHealth,
) {
    fun orderedImageUrls(originUrl: String): List<String> {
        val url = originUrl.toHttpUrlOrNull() ?: return listOf(originUrl)
        if (
            url.scheme != "https" || url.port != 443 ||
            url.username.isNotEmpty() ||
            url.password.isNotEmpty() ||
            !canMirror(url.host, url.encodedPath)
        ) {
            return listOf(originUrl)
        }
        return healthManager.orderedHosts(url.host).map { host ->
            if (host == url.host) originUrl else replaceReaderImageHost(originUrl, host) ?: originUrl
        }.distinct()
    }

    fun preferredLatencyMillis(): Long? = healthManager.preferredLatencyMillis()

    fun hostLatencyMillis(url: String): Long? = healthManager.hostLatencyMillis(url)

    fun isHostCooling(url: String): Boolean = healthManager.isHostCooling(url)

    fun recentReaderBodyMillis(url: String): Long? = healthManager.recentReaderBodyMillis(url)

    fun networkGeneration(): Long = healthManager.networkGeneration.value

    fun knownHost(url: String): String? = normalizeJmImageHost(url)?.takeIf {
        healthManager.containsHost(it) || isSdkJmImageHost(it)
    }

    fun recordLatencySample(url: String, ttfbMillis: Long, bodyMillis: Long?, bytes: Long?) {
        healthManager.recordLatencySample(url, ttfbMillis, bodyMillis, bytes)
    }

    fun recordValidatedImage(url: HttpUrl) {
        val host = knownHost(url.toString()) ?: return
        healthManager.registerHost(host)
        healthManager.recordReaderImage(url)
    }

    /** 主机/网络级失败才调用；资源级失败（404/内容断言等）不全局惩罚 CDN。 */
    fun recordHostFailure(url: String) {
        healthManager.recordHostFailure(url)
    }

    private fun canMirror(host: String, path: String): Boolean {
        if (!isReaderImageMirrorPathAllowed(path)) return false
        if (healthManager.containsHost(host)) return true
        if (!isSdkJmImageHost(host)) return false
        healthManager.registerHost(host)
        return true
    }

}

internal fun replaceReaderImageHost(originalUrl: String, host: String): String? {
    val url = originalUrl.toHttpUrlOrNull() ?: return null
    if (url.scheme != "https" || host.isBlank()) return null
    return runCatching { url.newBuilder().host(host).build().toString() }.getOrNull()
}

internal fun isReaderImageMirrorPathAllowed(path: String): Boolean =
    isJmImagePathAllowed(path)
