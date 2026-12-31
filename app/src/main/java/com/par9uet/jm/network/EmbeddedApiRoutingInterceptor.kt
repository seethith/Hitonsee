package com.par9uet.jm.network

import com.par9uet.jm.BuildConfig
import com.par9uet.jm.core.network.FavoriteHttpCacheTrace
import com.par9uet.jm.core.network.FavoriteHttpResponseSource
import com.par9uet.jm.core.network.FavoriteTraceScope
import com.par9uet.jm.core.network.FavoriteUpstreamCacheStatus
import com.par9uet.jm.core.network.NetworkTestOperation
import com.par9uet.jm.core.network.NetworkTestOutcome
import com.par9uet.jm.core.network.NetworkTestTrace
import com.par9uet.jm.utils.log
import io.github.jukomu.jmcomic.core.constant.JmConstants
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.IOException
import java.net.HttpURLConnection.HTTP_NOT_MODIFIED
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference

internal data class EmbeddedApiRouteOverride(
    val host: String,
    val validateAtCaller: Boolean = false,
    /** A verified session is required at send time, and success should not change the preferred route. */
    val optionalAuthenticatedRead: Boolean = false,
)

internal class EmbeddedApiRoutingInterceptor(
    private val routes: EmbeddedDomainPinning?,
    private val sdkDomains: () -> List<String>,
    private val fixedHost: String? = null,
    private val authenticatedHost: () -> String? = { null },
    private val hedgeCallFactory: ((Request) -> Call)? = null,
    private val coldStartHedgeDelayMs: Long = COLD_START_HEDGE_DELAY_MS,
    private val warmHedgeDelayMs: Long = WARM_HEDGE_DELAY_MS,
    private val prepare: (Request, Collection<String>) -> Request = { request, _ -> request },
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        routes?.updateCandidates(sdkDomains())
        val trusted = routes?.state?.value?.lines?.map { it.host } ?: sdkDomains()
        val override = original.tag(EmbeddedApiRouteOverride::class.java)
        if (override != null && override.host !in trusted) {
            throw EmbeddedApiException(EmbeddedApiFailure(EmbeddedApiFailureKind.NO_ROUTE))
        }
        if (!original.url.isHttps || (original.url.host != JmConstants.PLACEHOLDER_HOST && original.url.host !in trusted)) {
            return chain.proceed(prepare(original, emptyList()))
        }
        // The SDK also sends explicit, unauthenticated HEAD probes to individual domains.
        if (original.method == "HEAD" && original.url.host in trusted) return chain.proceed(original)
        val endpoint = EmbeddedApiEndpoint.forPath(original.url.encodedPath)
        val read = original.method == "GET"
        val favoriteRead = read && endpoint == EmbeddedApiEndpoint.FAVORITES
        val optionalRead = override?.optionalAuthenticatedRead == true
        val operation = when {
            optionalRead && favoriteRead -> NetworkTestOperation.FAVORITE_COMPARE_PAGE
            optionalRead && endpoint == EmbeddedApiEndpoint.ALBUM -> NetworkTestOperation.FAVORITE_MEMBERSHIP_CHECK
            favoriteRead -> NetworkTestTrace.favoriteReadOperation()
            else -> original.networkTestOperation()
        }
        val page = if (favoriteRead) original.url.queryParameter("page")?.toIntOrNull() ?: 1 else null
        val scope = if (favoriteRead) {
            val folder = original.url.queryParameter("folder_id")
            if (folder == null || folder == "0") FavoriteTraceScope.ALL else FavoriteTraceScope.FOLDER
        } else null
        val boundHost = override?.host ?: fixedHost ?: authenticatedHost()
        val candidates = when {
            boundHost != null -> listOf(boundHost).filter { it in trusted }
            routes != null -> routes.candidates(endpoint = endpoint)
            else -> trusted
        }
        val generation = routes?.currentGeneration() ?: 0L
        val probe = if (read && boundHost == null && candidates.isEmpty() && endpoint != null) {
            routes?.acquireCooldownProbe(endpoint)
        } else null
        val fallbackCandidates = if (probe == null && read && boundHost == null && candidates.isEmpty() && endpoint == null) {
            routes?.candidatesOrLocalFallback(endpoint = null).orEmpty()
        } else emptyList()
        val attempts = when {
            probe != null -> {
                NetworkTestTrace.record(operation, NetworkTestOutcome.COOLDOWN_PROBE, probe.host)
                listOf(probe.host)
            }
            candidates.isNotEmpty() -> candidates.take(if (read && boundHost == null) MAX_GET_ATTEMPTS else 1)
            else -> fallbackCandidates.take(MAX_GET_ATTEMPTS)
        }
        try {
            var failure: EmbeddedApiFailure? = null
            val startIndex = if (read && boundHost == null && override?.validateAtCaller != true &&
                hedgeCallFactory != null && attempts.size >= 2
            ) {
                val hedgeDelay = if (routes?.hasVerifiedRoute() == true) warmHedgeDelayMs else coldStartHedgeDelayMs
                val raced = tryStaggeredHedgedGet(
                    chain = chain,
                    original = original,
                    trusted = trusted,
                    firstHost = attempts[0],
                    secondHost = attempts[1],
                    hedgeDelayMs = hedgeDelay,
                    generation = generation,
                    endpoint = endpoint,
                    operation = operation,
                    page = page,
                    scope = scope,
                    favoriteRead = favoriteRead,
                    optionalRead = optionalRead,
                    callFactory = hedgeCallFactory,
                )
                if (raced.response != null) return raced.response
                failure = raced.lastFailure
                2
            } else {
                0
            }
            for (index in startIndex until attempts.size) {
                val host = attempts[index]
                if (chain.call().isCanceled()) throw IOException("API request cancelled")
                val target = original.newBuilder()
                    .url(original.url.newBuilder().host(host).build())
                    // The SDK supplies gzip explicitly. Removing it lets OkHttp decompress
                    // before the application-level envelope and login inspection.
                    .removeHeader("Accept-Encoding")
                    .build()
                val request = prepare(target, trusted).forSingleTransmission()
                val start = System.nanoTime()
                val report = override?.validateAtCaller != true
                if (!optionalRead) {
                    routes?.attempted(host, generation)
                    routes?.onRequestStarted(host, generation)
                }
                val response = try {
                    val connection = if (read) chain
                        .withConnectTimeout(CONNECT_ATTEMPT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        .withReadTimeout(READ_ATTEMPT_TIMEOUT_SECONDS, TimeUnit.SECONDS) else chain
                    proceedWithStaleConnectionRetry(connection, request, read)
                } catch (error: IOException) {
                    if (!optionalRead) routes?.onRequestFinished(host, generation)
                    if (chain.call().isCanceled()) throw error
                    failure = error.toEmbeddedApiFailure()
                    if (report) {
                        val elapsed = elapsedMs(start)
                        if (!optionalRead) routes?.record(host, generation, elapsed, failure, endpoint = endpoint)
                        NetworkTestTrace.record(operation, failure.traceOutcome(), host, durationMs = elapsed, attempt = index + 1,
                            favoritePage = page, favoriteScope = scope)
                    }
                    if (!read || !failure.retryable) throw EmbeddedApiException(failure)
                    continue
                }
                if (!report) {
                    if (!optionalRead) routes?.onRequestFinished(host, generation)
                    return response
                }
                val ttfb = elapsedMs(start)
                val outcome = try {
                    if (read) response.validateEmbeddedGet() else response.readEmbeddedEnvelope()
                    null
                } catch (error: IOException) {
                    error.toEmbeddedApiFailure()
                } catch (error: RuntimeException) {
                    if (!optionalRead) routes?.onRequestFinished(host, generation)
                    response.close()
                    throw error
                }
                if (!optionalRead) routes?.onRequestFinished(host, generation)
                val elapsed = elapsedMs(start)
                // A POST's envelope success alone does not prove that its mutation was applied.
                if (!optionalRead && (outcome != null || read)) {
                    routes?.record(host, generation, elapsed, outcome, endpoint = endpoint)
                }
                NetworkTestTrace.record(
                    operation, outcome.traceOutcome(), host, httpStatus = response.code,
                    businessCode = outcome?.takeIf { it.kind == EmbeddedApiFailureKind.BUSINESS }?.code,
                    durationMs = elapsed, ttfbMs = ttfb, attempt = index + 1,
                    favoritePage = page, favoriteScope = scope,
                    favoriteHttpCache = if (BuildConfig.DEBUG && favoriteRead) response.favoriteHttpCache() else null,
                )
                if (outcome == null) return response
                log("EmbeddedApi", "host=$host failure=${outcome.description()}")
                if (chain.call().isCanceled()) {
                    response.close()
                    throw IOException("API request cancelled")
                }
                if ((!read && outcome.kind == EmbeddedApiFailureKind.RESPONSE) ||
                    (outcome.kind == EmbeddedApiFailureKind.ENDPOINT && outcome.code == 401 && (!read || !outcome.retryable))
                ) {
                    response.close()
                    throw EmbeddedApiException(outcome)
                }
                if (!read || !outcome.retryable) return response.withSafeEmbeddedError(outcome)
                response.close()
                failure = outcome
            }
            if (failure == null) {
                failure = routes?.unavailableFailure(endpoint) ?: EmbeddedApiFailure(EmbeddedApiFailureKind.NO_ROUTE)
                NetworkTestTrace.record(operation, failure.traceOutcome(), favoritePage = page, favoriteScope = scope)
            }
            throw EmbeddedApiException(failure)
        } finally {
            probe?.close()
        }
    }

    private fun Request.forSingleTransmission(): Request {
        if (method == "GET" || method == "HEAD") return this
        val delegate = body ?: return this
        return newBuilder().method(method, object : RequestBody() {
            override fun contentType() = delegate.contentType()
            override fun contentLength() = delegate.contentLength()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
        }).build()
    }

    private data class HedgedRaceResult(
        val response: Response?,
        val lastFailure: EmbeddedApiFailure?,
    )

    private data class HedgedAttemptOutcome(
        val host: String,
        val attemptIndex: Int,
        val response: Response? = null,
        val failure: EmbeddedApiFailure? = null,
        val nonRetryableResponse: Response? = null,
        val throwFailure: Boolean = false,
    )

    /**
     * Happy-Eyeballs / Tail-at-Scale staggered hedged GET for public read-only requests:
     * starts the preferred candidate immediately; if it hasn't returned a valid response within
     * [hedgeDelayMs], launches the second candidate concurrently and returns the first valid winner,
     * immediately cancelling the slower loser.
     */
    private fun tryStaggeredHedgedGet(
        chain: Interceptor.Chain,
        original: Request,
        trusted: Collection<String>,
        firstHost: String,
        secondHost: String,
        hedgeDelayMs: Long,
        generation: Long,
        endpoint: EmbeddedApiEndpoint?,
        operation: NetworkTestOperation,
        page: Int?,
        scope: FavoriteTraceScope?,
        favoriteRead: Boolean,
        optionalRead: Boolean,
        callFactory: (Request) -> Call,
    ): HedgedRaceResult {
        fun buildRequest(host: String): Request = prepare(
            original.newBuilder()
                .url(original.url.newBuilder().host(host).build())
                .removeHeader("Accept-Encoding")
                .build(),
            trusted,
        )

        fun launch(host: String, attemptIndex: Int): Pair<Call, CompletableFuture<HedgedAttemptOutcome>> {
            val future = CompletableFuture<HedgedAttemptOutcome>()
            val request = buildRequest(host)
            val start = System.nanoTime()
            if (!optionalRead) {
                routes?.attempted(host, generation)
                routes?.onRequestStarted(host, generation)
            }
            val call = callFactory(request)
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!optionalRead) routes?.onRequestFinished(host, generation)
                    if (call.isCanceled()) {
                        future.complete(HedgedAttemptOutcome(host, attemptIndex, failure = e.toEmbeddedApiFailure()))
                        return
                    }
                    val fail = e.toEmbeddedApiFailure()
                    val elapsed = elapsedMs(start)
                    if (!optionalRead) routes?.record(host, generation, elapsed, fail, endpoint = endpoint)
                    NetworkTestTrace.record(operation, fail.traceOutcome(), host, durationMs = elapsed, attempt = attemptIndex,
                        favoritePage = page, favoriteScope = scope)
                    future.complete(HedgedAttemptOutcome(host, attemptIndex, failure = fail, throwFailure = !fail.retryable))
                }

                override fun onResponse(call: Call, response: Response) {
                    val ttfb = elapsedMs(start)
                    val outcome = try {
                        response.validateEmbeddedGet()
                        null
                    } catch (error: IOException) {
                        error.toEmbeddedApiFailure()
                    } catch (error: RuntimeException) {
                        if (!optionalRead) routes?.onRequestFinished(host, generation)
                        response.close()
                        future.completeExceptionally(error)
                        return
                    }
                    if (!optionalRead) routes?.onRequestFinished(host, generation)
                    val elapsed = elapsedMs(start)
                    if (!optionalRead) routes?.record(host, generation, elapsed, outcome, endpoint = endpoint)
                    NetworkTestTrace.record(
                        operation, outcome.traceOutcome(), host, httpStatus = response.code,
                        businessCode = outcome?.takeIf { it.kind == EmbeddedApiFailureKind.BUSINESS }?.code,
                        durationMs = elapsed, ttfbMs = ttfb, attempt = attemptIndex,
                        favoritePage = page, favoriteScope = scope,
                        favoriteHttpCache = if (BuildConfig.DEBUG && favoriteRead) response.favoriteHttpCache() else null,
                    )
                    if (outcome == null) {
                        if (!future.complete(HedgedAttemptOutcome(host, attemptIndex, response = response))) {
                            response.close()
                        }
                        return
                    }
                    log("EmbeddedApi", "host=$host failure=${outcome.description()}")
                    if (outcome.kind == EmbeddedApiFailureKind.ENDPOINT && outcome.code == 401 && !outcome.retryable) {
                        response.close()
                        future.complete(HedgedAttemptOutcome(host, attemptIndex, failure = outcome, throwFailure = true))
                        return
                    }
                    if (!outcome.retryable) {
                        val safe = response.withSafeEmbeddedError(outcome)
                        if (!future.complete(HedgedAttemptOutcome(host, attemptIndex, nonRetryableResponse = safe))) {
                            safe.close()
                        }
                        return
                    }
                    response.close()
                    future.complete(HedgedAttemptOutcome(host, attemptIndex, failure = outcome))
                }
            })
            return call to future
        }

        fun awaitOutcome(
            future: CompletableFuture<HedgedAttemptOutcome>,
            timeoutMs: Long,
        ): HedgedAttemptOutcome? {
            val deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(1L))
            while (true) {
                if (chain.call().isCanceled()) throw IOException("API request cancelled")
                val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNs - System.nanoTime())
                if (remainingMs <= 0L) return null
                try {
                    return future.get(minOf(remainingMs, 50L), TimeUnit.MILLISECONDS)
                } catch (_: TimeoutException) {
                    // Loop to check outer call cancellation promptly.
                }
            }
        }

        val (firstCall, firstFuture) = launch(firstHost, 1)
        var secondCall: Call? = null
        var secondFuture: CompletableFuture<HedgedAttemptOutcome>? = null
        try {
            val early = awaitOutcome(firstFuture, hedgeDelayMs)
            if (early != null) {
                if (early.response != null) return HedgedRaceResult(early.response, null)
                if (early.nonRetryableResponse != null) return HedgedRaceResult(early.nonRetryableResponse, null)
                if (early.throwFailure && early.failure != null) throw EmbeddedApiException(early.failure)
                if (chain.call().isCanceled()) throw IOException("API request cancelled")
                val (c2, f2) = launch(secondHost, 2)
                secondCall = c2
                secondFuture = f2
                val r2 = awaitOutcome(f2, HEDGE_TOTAL_WAIT_MS)
                    ?: run {
                        c2.cancel()
                        return HedgedRaceResult(null, EmbeddedApiFailure(EmbeddedApiFailureKind.TIMEOUT, retryable = true))
                    }
                if (r2.response != null) return HedgedRaceResult(r2.response, null)
                if (r2.nonRetryableResponse != null) return HedgedRaceResult(r2.nonRetryableResponse, null)
                if (r2.throwFailure && r2.failure != null) throw EmbeddedApiException(r2.failure)
                return HedgedRaceResult(null, r2.failure ?: early.failure)
            }

            if (chain.call().isCanceled()) throw IOException("API request cancelled")
            val (c2, f2) = launch(secondHost, 2)
            secondCall = c2
            secondFuture = f2
            val winner = CompletableFuture<HedgedAttemptOutcome>()
            val firstDone = AtomicReference<HedgedAttemptOutcome?>()
            fun handle(res: HedgedAttemptOutcome, otherCall: Call) {
                if (res.response != null || res.nonRetryableResponse != null) {
                    if (winner.complete(res)) {
                        otherCall.cancel()
                    } else {
                        res.response?.close()
                        res.nonRetryableResponse?.close()
                    }
                } else {
                    val prev = firstDone.getAndSet(res)
                    if (prev != null) {
                        winner.complete(res)
                    }
                }
            }
            firstFuture.whenComplete { res, err ->
                if (err != null) handle(HedgedAttemptOutcome(firstHost, 1, failure = EmbeddedApiFailure(EmbeddedApiFailureKind.TRANSPORT, retryable = true)), c2)
                else handle(res, c2)
            }
            f2.whenComplete { res, err ->
                if (err != null) handle(HedgedAttemptOutcome(secondHost, 2, failure = EmbeddedApiFailure(EmbeddedApiFailureKind.TRANSPORT, retryable = true)), firstCall)
                else handle(res, firstCall)
            }
            val result = awaitOutcome(winner, HEDGE_TOTAL_WAIT_MS) ?: run {
                firstCall.cancel()
                c2.cancel()
                return HedgedRaceResult(null, EmbeddedApiFailure(EmbeddedApiFailureKind.TIMEOUT, retryable = true))
            }
            if (result.response != null) return HedgedRaceResult(result.response, null)
            if (result.nonRetryableResponse != null) return HedgedRaceResult(result.nonRetryableResponse, null)
            if (result.throwFailure && result.failure != null) throw EmbeddedApiException(result.failure)
            return HedgedRaceResult(null, result.failure)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            firstCall.cancel()
            secondCall?.cancel()
            throw IOException("API request cancelled", interrupted)
        } catch (error: java.util.concurrent.ExecutionException) {
            firstCall.cancel()
            secondCall?.cancel()
            val cause = error.cause
            if (cause is RuntimeException) throw cause
            if (cause is IOException) throw cause
            throw IOException(cause)
        } finally {
            if (chain.call().isCanceled()) {
                firstCall.cancel()
                secondCall?.cancel()
            }
            firstFuture.whenComplete { res, _ -> if (firstCall.isCanceled()) { res?.response?.close(); res?.nonRetryableResponse?.close() } }
            secondFuture?.whenComplete { res, _ -> if (secondCall?.isCanceled() == true) { res?.response?.close(); res?.nonRetryableResponse?.close() } }
        }
    }

    companion object {
        const val MAX_GET_ATTEMPTS = 3
        private const val CONNECT_ATTEMPT_TIMEOUT_SECONDS = 5
        private const val READ_ATTEMPT_TIMEOUT_SECONDS = 10
        private const val STALE_CONNECTION_RETRY_MAX_MS = 1_500L
        private const val COLD_START_HEDGE_DELAY_MS = 300L
        private const val WARM_HEDGE_DELAY_MS = 1_200L
        private const val HEDGE_TOTAL_WAIT_MS = 12_000L
    }
}

/**
 * Since the shared client disables OkHttp's automatic connection retry (to keep POSTs single-shot),
 * an idle keep-alive socket closed by the server or proxy fails a GET immediately with EOF/reset.
 * Retry that exact GET once on a fresh connection before cooling the host.
 */
private fun proceedWithStaleConnectionRetry(
    chain: Interceptor.Chain,
    request: Request,
    isRead: Boolean,
): Response {
    val start = System.nanoTime()
    return try {
        chain.proceed(request)
    } catch (error: IOException) {
        if (!isRead || chain.call().isCanceled() || elapsedMs(start) >= 1_500L || !error.isStaleConnectionDrop()) {
            throw error
        }
        chain.proceed(request)
    }
}

private fun IOException.isStaleConnectionDrop(): Boolean {
    if (this is java.io.EOFException) return true
    val name = javaClass.simpleName
    if (name == "StreamResetException" || name == "ConnectionShutdownException") return true
    val msg = message.orEmpty().lowercase(Locale.ROOT)
    return this is java.net.SocketException && (
        "reset" in msg || "broken pipe" in msg || "closed" in msg || "abort" in msg
    ) || "unexpected end of stream" in msg
}

private fun elapsedMs(start: Long): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)

internal fun Response.favoriteHttpCache(): FavoriteHttpCacheTrace {
    val source = when {
        cacheResponse != null && networkResponse?.code == HTTP_NOT_MODIFIED -> FavoriteHttpResponseSource.REVALIDATED_LOCAL_CACHE
        networkResponse != null -> FavoriteHttpResponseSource.NETWORK
        cacheResponse != null -> FavoriteHttpResponseSource.LOCAL_CACHE
        else -> FavoriteHttpResponseSource.UNKNOWN
    }
    val ageSeconds = headers.values("Age").singleOrNull()
        ?.takeIf { it.length in 1..10 && it.all { character -> character in '0'..'9' } }
        ?.toLong()
        ?.takeIf { it <= 2_147_483_648L }
    val cloudflareStatus = cacheStatusValue("CF-Cache-Status")
    val upstreamStatus = FavoriteUpstreamCacheStatus.entries.firstOrNull { it.name == cloudflareStatus }
        ?: when (cacheStatusValue("X-Cache")) {
            "HIT", "HIT FROM CLOUDFRONT" -> FavoriteUpstreamCacheStatus.HIT
            "MISS", "MISS FROM CLOUDFRONT" -> FavoriteUpstreamCacheStatus.MISS
            "REVALIDATED", "REFRESHHIT FROM CLOUDFRONT" -> FavoriteUpstreamCacheStatus.REVALIDATED
            else -> null
        }
    return FavoriteHttpCacheTrace(source, ageSeconds, upstreamStatus)
}

private fun Response.cacheStatusValue(header: String): String? = headers.values(header).singleOrNull()
    ?.takeIf { it.length <= 32 }?.uppercase(Locale.ROOT)

private fun Request.networkTestOperation(): NetworkTestOperation = when (url.encodedPath) {
    EmbeddedApiEndpoint.LOGIN.path -> NetworkTestOperation.LOGIN
    EmbeddedApiEndpoint.FAVORITES.path, "/favorite_folder" -> NetworkTestOperation.FAVORITES
    EmbeddedApiEndpoint.COMMENTS.path, "/comment" -> NetworkTestOperation.COMMENTS
    EmbeddedApiEndpoint.ALBUM.path -> NetworkTestOperation.ALBUM
    EmbeddedApiEndpoint.TRACKING.path -> NetworkTestOperation.TRACKING
    "/setting" -> NetworkTestOperation.PROBE
    else -> NetworkTestOperation.API
}
