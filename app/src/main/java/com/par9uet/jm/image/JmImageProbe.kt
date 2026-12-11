package com.par9uet.jm.image

import com.par9uet.jm.network.DeviceWebViewUserAgent
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8

internal enum class JmImageProbeOutcome {
    IMAGE,
    RESOURCE_UNAVAILABLE,
    RANGE_UNSUPPORTED,
    INVALID_CONTENT,
    HOST_FAILURE,
}

internal enum class JmImageProbeSource {
    RECENT_READER_IMAGE,
    PUBLIC_COVER,
}

internal data class JmImageProbeResult(
    val outcome: JmImageProbeOutcome,
    val ttfbMillis: Long? = null,
)

/** Process-local target. The URL is never part of a diagnostic snapshot or preferences. */
internal class JmImageProbeTarget(private val recentImage: HttpUrl?, val sampleVersion: Long) {
    val source = if (recentImage == null) JmImageProbeSource.PUBLIC_COVER else JmImageProbeSource.RECENT_READER_IMAGE

    fun forHost(host: String): HttpUrl = recentImage?.newBuilder()?.host(host)?.build()
        ?: "https://$host/media/albums/220980_3x4.jpg".toHttpUrl()
}

internal fun readerImageProbeSample(url: HttpUrl): HttpUrl? {
    if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    if (!readerSamplePath.matches(url.encodedPath)) return null
    // Allow numeric cache busters. Queries with signed URLs or other credentials never enter probes.
    if (url.queryParameterNames.any { name ->
            name !in readerCacheBusters || url.queryParameterValues(name).any { value ->
                value == null || value.length !in 1..24 || value.any { it !in '0'..'9' }
            }
        }
    ) return null
    return url.newBuilder().fragment(null).build()
}

/** Reads only a confirmed byte range. A server that ignores Range is disconnected. */
internal suspend fun probeJmImage(client: OkHttpClient, url: HttpUrl): JmImageProbeResult =
    suspendCancellableCoroutine { continuation ->
        val call = client.newCall(
            Request.Builder()
                .url(url)
                .cacheControl(CacheControl.FORCE_NETWORK)
                .header("Range", "bytes=0-${PROBE_BYTES - 1}")
                .header("Accept-Encoding", "identity")
                .header("Accept", "image/webp,image/*,*/*;q=0.8")
                .header("X-Requested-With", "com.JMComic3.app")
                .header("User-Agent", DeviceWebViewUserAgent.currentOrChromeFallback())
                .header("Referer", "https://18comic.vip")
                .build(),
        )
        val startedAt = System.nanoTime()
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resume(probeFailure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                val ttfbMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                    .coerceAtLeast(1)
                val result = try {
                    response.use { probeResponse(call, it, ttfbMillis) }
                } catch (error: IOException) {
                    probeFailure(error)
                }
                continuation.resume(result)
            }
        })
    }

private fun probeResponse(call: Call, response: Response, ttfbMillis: Long): JmImageProbeResult {
    if (response.code != 206) {
        call.cancel()
        val outcome = when {
            response.code == 405 || response.code == 416 || response.code == 501 || response.isSuccessful ->
                JmImageProbeOutcome.RANGE_UNSUPPORTED
            classifyHttpCodeFailure(response.code) == ImageHostFailureKind.HOST_FAILURE ->
                JmImageProbeOutcome.HOST_FAILURE
            else -> JmImageProbeOutcome.RESOURCE_UNAVAILABLE
        }
        return JmImageProbeResult(outcome)
    }

    val range = contentRangePattern.matchEntire(response.header("Content-Range").orEmpty())
    val rangeEnd = range?.groupValues?.get(1)?.toIntOrNull()
    val total = range?.groupValues?.get(2)?.let { if (it == "*") Long.MAX_VALUE else it.toLongOrNull() }
    val length = response.body.contentLength()
    if (
        rangeEnd == null || rangeEnd !in 0 until PROBE_BYTES ||
        total == null || total <= rangeEnd || length > rangeEnd + 1L
    ) {
        call.cancel()
        return JmImageProbeResult(JmImageProbeOutcome.RANGE_UNSUPPORTED)
    }
    if (isClearlyNonImageContentType(response.header("Content-Type"))) {
        call.cancel()
        return JmImageProbeResult(JmImageProbeOutcome.INVALID_CONTENT)
    }
    val prefix = response.peekBody(rangeEnd + 1L).byteString()
    // Closing an unbounded response can otherwise drain additional bytes to reuse the connection.
    if (length < 0L) call.cancel()
    return if (prefix.size == rangeEnd + 1 && hasImageSignature(prefix)) {
        JmImageProbeResult(JmImageProbeOutcome.IMAGE, ttfbMillis)
    } else {
        JmImageProbeResult(JmImageProbeOutcome.INVALID_CONTENT)
    }
}

private fun probeFailure(error: IOException): JmImageProbeResult =
    if (classifyImageHostFailure(error) == ImageHostFailureKind.HOST_FAILURE) {
        JmImageProbeResult(JmImageProbeOutcome.HOST_FAILURE)
    } else {
        JmImageProbeResult(JmImageProbeOutcome.INVALID_CONTENT)
    }

internal fun isClearlyNonImageContentType(rawContentType: String?): Boolean {
    val contentType = rawContentType?.substringBefore(';')?.trim()?.lowercase() ?: return false
    return contentType.startsWith("text/") ||
        contentType.endsWith("+json") || contentType.endsWith("+xml") ||
        contentType == "application/json" || contentType == "application/xml"
}

private val imageSignatures = listOf(
    "ffd8ff".decodeHex(),
    "89504e470d0a1a0a".decodeHex(),
    "GIF87a".encodeUtf8(),
    "GIF89a".encodeUtf8(),
)
private const val PROBE_BYTES = 32
private val contentRangePattern = Regex("bytes 0-([0-9]{1,2})/([0-9]+|\\*)", RegexOption.IGNORE_CASE)
private val readerSamplePath = Regex("/media/photos/[0-9]+/[a-z0-9_.-]+\\.(?:webp|jpe?g|png|gif)", RegexOption.IGNORE_CASE)
private val readerCacheBusters = setOf("t", "ts", "v")
private val webpRiff = "RIFF".encodeUtf8()
private val webpBrand = "WEBP".encodeUtf8()

private fun hasImageSignature(bytes: ByteString): Boolean =
    imageSignatures.any(bytes::startsWith) ||
        (bytes.startsWith(webpRiff) && bytes.rangeEquals(8, webpBrand, 0, webpBrand.size))
