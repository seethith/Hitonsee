package com.par9uet.jm.retrofit.interceptor

import com.par9uet.jm.storage.ApiEndpointPreference
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

class BaseUrlInterceptor(
    private val apiEndpointPreference: ApiEndpointPreference,
    private val fallbackEndpoints: List<String> = emptyList(),
    /** Optional unified route health ordering from the shared API route table. */
    private val rankedEndpoints: () -> List<String> = { emptyList() },
    /** Reports public Retrofit GET latency/failure back into the shared route health table. */
    private val onEndpointOutcome: (host: String, latencyMs: Long, succeeded: Boolean) -> Unit = { _, _, _ -> },
) : Interceptor {

    private fun getBaseUrl() = apiEndpointPreference.apiEndpoint.value

    private fun candidateEndpoints(): List<String> {
        val primary = getBaseUrl()
        val ranked = rankedEndpoints().filter { it.startsWith("https://") }
        val pool = (ranked + fallbackEndpoints).distinct()
        if (pool.isEmpty() || (primary !in pool && fallbackEndpoints.isNotEmpty() && primary !in fallbackEndpoints)) {
            return listOf(primary)
        }
        return buildList(pool.size + 1) {
            // Ranked healthy lines from the shared route table come first when the user is on
            // the default catalog; custom user URLs stay pinned first.
            if (ranked.isNotEmpty()) {
                addAll(ranked)
                if (primary !in this) add(primary)
            } else {
                add(primary)
            }
            pool.forEach { if (it !in this) add(it) }
        }
    }

    private fun rewriteRequest(request: Request, baseUrl: String): Request {
        val parsed = baseUrl.toHttpUrlOrNull()
        val newUrl = if (parsed != null) {
            request.url.newBuilder()
                .scheme(parsed.scheme)
                .host(parsed.host)
                .apply {
                    // Only override port when the base URL explicitly specifies a non-default port;
                    // otherwise keep the original request's port (preserves MockWebServer in tests).
                    if (parsed.port != okhttp3.HttpUrl.defaultPort(parsed.scheme)) {
                        port(parsed.port)
                    }
                }
                .build()
        } else {
            request.url.newBuilder()
                .scheme(baseUrl.split("://")[0])
                .host(baseUrl.split("://")[1].removeSuffix("/"))
                .build()
        }
        return request.newBuilder().url(newUrl).build()
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val candidates = if (original.method == "GET") candidateEndpoints() else listOf(getBaseUrl())
        var lastError: IOException? = null

        for ((index, baseUrl) in candidates.withIndex()) {
            val isLast = index == candidates.lastIndex
            val request = rewriteRequest(original, baseUrl)
            val host = request.url.host
            val startedAt = System.nanoTime()
            try {
                val response = chain.proceed(request)
                val elapsedMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                val looksLikeHtmlHijack = contentType.contains("text/html")
                if (response.isSuccessful && !looksLikeHtmlHijack) {
                    onEndpointOutcome(host, elapsedMs, true)
                    return response
                }
                onEndpointOutcome(host, elapsedMs, false)
                if (isLast) return response
                // OkHttp forbids starting another exchange while the previous response is open.
                response.close()
            } catch (error: IOException) {
                val elapsedMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                onEndpointOutcome(host, elapsedMs, false)
                lastError = error
                if (isLast) throw error
            }
        }
        throw lastError ?: IOException("无可用 API 节点")
    }
}
