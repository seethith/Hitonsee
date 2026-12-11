package com.par9uet.jm.network

import com.par9uet.jm.core.network.AuthenticatedSessionRequiredException
import com.par9uet.jm.core.network.RoutedSessionRequiredException
import com.par9uet.jm.core.network.BoundAuthenticatedRequest
import com.par9uet.jm.core.network.NetworkErrorKind
import com.par9uet.jm.core.network.NetworkTestOperation
import com.par9uet.jm.core.network.NetworkTestOutcome
import com.par9uet.jm.core.network.NetworkTestTrace
import com.par9uet.jm.core.network.isFormBodyNullParameter
import com.par9uet.jm.core.SessionRecoveryException
import com.par9uet.jm.utils.logError
import com.google.gson.JsonParser
import io.github.jukomu.jmcomic.api.exception.ParseResponseException
import io.github.jukomu.jmcomic.api.exception.ResponseException
import io.github.jukomu.jmcomic.api.model.FavoriteQuery
import io.github.jukomu.jmcomic.core.client.impl.JmApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** The single entry point for requests that require an authenticated Embedded session. */
class AuthenticatedEmbeddedClient(
    private val embeddedClientManager: EmbeddedClientManager,
    private val requestGate: AuthenticatedRequestGate,
) {
    private val clientProvider = embeddedClientManager::getClient
    private val albumProvider = embeddedClientManager::getAlbum

    suspend fun getAlbum(id: String): io.github.jukomu.jmcomic.api.model.JmAlbum? =
        withClient { albumProvider(id) }

    suspend fun <T> withClient(
        replayAfterRejection: Boolean = true,
        block: (JmApiClient) -> T,
    ): T? = withClient(replayAfterRejection, endpoint = null, block)

    internal suspend fun invalidateFavoriteServerCache(): Boolean {
        val snapshot = coroutineContext[FavoriteReadSnapshot]?.takeIf { it.comparisonAccountId == null } ?: return false
        val host = snapshot.host
        return requestGate.run {
            checkRouteGeneration(snapshot.route)
            try {
                // Zero-net-mutation cache flush: if the first POST gets 401 before writing,
                // session recovery can safely replay the refresh once.
                runOnHost(host, replayAfterRejection = true, EmbeddedApiEndpoint.FAVORITES) { client ->
                    syncEmbeddedFavoriteServerCache(client)
                } == true
            } catch (error: ResponseException) {
                if (error.isAuthenticationFailure()) throw error
                if (error.errorCode in 500..599 && snapshot.attempt == 1) {
                    throw EmbeddedApiException(
                        EmbeddedApiFailure(EmbeddedApiFailureKind.HTTP, error.errorCode, retryable = true),
                    )
                }
                false
            }
        }
    }

    internal suspend fun getFavorites(query: FavoriteQuery): EmbeddedFavoritePage? {
        val snapshot = coroutineContext[FavoriteReadSnapshot]
        if (snapshot?.comparisonAccountId != null) {
            return readOptionalFavoritePage(snapshot, query, EmbeddedFavoriteSort.FAVORITE_TIME)
                ?: throw OptionalFavoriteReadUnavailable()
        }
        val read: (JmApiClient) -> EmbeddedFavoritePage = { readEmbeddedFavoritePage(it, query) }
        if (snapshot == null) return withClient(replayAfterRejection = true, endpoint = EmbeddedApiEndpoint.FAVORITES, block = read)
        val host = snapshot.host
        suspend fun readPage(): EmbeddedFavoritePage? = requestGate.run {
            checkRouteGeneration(snapshot.route)
            runOnHost(host, replayAfterRejection = true, EmbeddedApiEndpoint.FAVORITES, read).also {
                if (it != null) snapshot.pageVerified()
            }
        }
        return try {
            readPage()
        } catch (error: Exception) {
            if (error is CancellationException || !error.isTransientEmbeddedServerFailure() || !snapshot.claimRetry()) throw error
            NetworkTestTrace.record(NetworkTestOperation.FAVORITE_SYNC, NetworkTestOutcome.RETRY, host, attempt = 2)
            delay(250)
            readPage()
        }
    }

    internal suspend fun getFavoritesByUpdateTime(query: FavoriteQuery): EmbeddedFavoritePage? {
        val snapshot = coroutineContext[FavoriteReadSnapshot]?.takeIf { it.comparisonAccountId == null } ?: return null
        return readOptionalFavoritePage(snapshot, query, EmbeddedFavoriteSort.UPDATE_TIME)
    }

    internal suspend fun getFavoriteMembership(albumId: Int): Boolean? {
        if (albumId <= 0) return null
        val snapshot = coroutineContext[FavoriteReadSnapshot]?.takeIf { it.comparisonAccountId == null && it.hasVerifiedPage }
            ?: return null
        return readOptionalFavoriteData(
            snapshot, EmbeddedApiEndpoint.ALBUM, embeddedFavoriteMembershipRequest(snapshot.host, albumId),
        ) { it.readEmbeddedFavoriteMembership(albumId) }
    }

    private suspend fun readOptionalFavoritePage(
        snapshot: FavoriteReadSnapshot,
        query: FavoriteQuery,
        sort: EmbeddedFavoriteSort,
    ): EmbeddedFavoritePage? = readOptionalFavoriteData(
        snapshot, EmbeddedApiEndpoint.FAVORITES, embeddedFavoriteRequest(query, sort).forOptionalFavoriteRead(snapshot.host),
    ) { parseEmbeddedFavoritePage(it.readEmbeddedPayload().toString(), query) }

    private suspend fun <T> readOptionalFavoriteData(
        snapshot: FavoriteReadSnapshot,
        endpoint: EmbeddedApiEndpoint,
        request: Request,
        transform: (Response) -> T,
    ): T? {
        // The outer favorite session gate holds the account for the entire read. An optional
        // comparison never invokes the general executor, which may recover a rejected login.
        val boundRequest = coroutineContext[BoundAuthenticatedRequest.Key] ?: return null
        return optionalFavoriteRead {
            requestGate.run {
                checkRouteGeneration(snapshot.route)
                boundRequest.checkRoute(snapshot.host)
                if (snapshot.comparisonAccountId?.let { !embeddedClientManager.hasStoredSessionForAccount(it) } == true) {
                    return@run null
                }
                withTimeoutOrNull(OPTIONAL_FAVORITE_READ_TIMEOUT_MS) {
                    embeddedClientManager.optionalAuthenticatedReadCall(request, endpoint)?.readEmbeddedResponse(transform)
                }.also { checkRouteGeneration(snapshot.route) }
            }
        }
    }

    internal suspend fun <T> withAlternateFavoriteReadSnapshot(accountId: Int, block: suspend () -> T): T? {
        val primary = coroutineContext[FavoriteReadSnapshot] ?: return null
        if (primary.comparisonAccountId != null || accountId <= 0 || !embeddedClientManager.hasStoredSessionForAccount(accountId)) {
            return null
        }
        val alternate = selectAuthenticatedRoute(
            EmbeddedApiEndpoint.FAVORITES, excluding = setOf(primary.host), allowCooldownProbe = false,
        ) ?: return null
        if (alternate.generation != primary.route.generation || !primary.comparisonClaimed.compareAndSet(false, true)) return null
        return optionalFavoriteRead {
            withPinnedFavoriteRoute(FavoriteReadSnapshot(alternate, accountId), block)
        }
    }

    internal suspend fun <T> withFavoriteReadSnapshot(
        bypassCooldownDelay: Boolean = false,
        block: suspend () -> T,
    ): T {
        if (coroutineContext[FavoriteReadSnapshot] != null) return block()
        requestGate.awaitReady()
        val endpoint = EmbeddedApiEndpoint.FAVORITES
        val tried = linkedSetOf<String>()
        val comparisonClaimed = AtomicBoolean()
        var firstError: Exception? = null
        var probeUsed = false

        for (attempt in 1..MAX_AUTHENTICATED_FAILOVER_ATTEMPTS) {
            val selection = selectOrFailoverAuthenticatedRoute(
                endpoint = endpoint,
                excluding = tried,
                allowCooldownProbe = !probeUsed,
                bypassCooldownDelay = bypassCooldownDelay,
                allowFailoverRelogin = true,
            ) ?: if (firstError != null) {
                throw firstError
            } else {
                unavailableAuthenticatedRoute(embeddedClientManager.selectedAuthenticatedApiHost(endpoint = endpoint), endpoint)
            }
            if (selection.probe != null) probeUsed = true
            tried += selection.host
            if (attempt > 1) {
                NetworkTestTrace.record(NetworkTestOperation.FAVORITE_SYNC, NetworkTestOutcome.SNAPSHOT_RESTART, selection.host, attempt = attempt)
            }
            try {
                return withPinnedFavoriteRoute(
                    FavoriteReadSnapshot(selection, comparisonClaimed = comparisonClaimed, attempt = attempt),
                    block,
                )
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                val rejected = error is RoutedSessionRequiredException && error.requestSent
                val recoveryPaused = (error as? SessionRecoveryException)?.error?.kind == NetworkErrorKind.Network
                val retryableRoute = rejected || recoveryPaused || error.isEmbeddedRouteFailure() ||
                    (error as? ResponseException)?.errorCode in 500..599
                if (!retryableRoute) throw error
                firstError = if (firstError == null) error else prioritizeAuthenticatedRouteFailure(firstError, error)
            }
        }
        throw checkNotNull(firstError)
    }

    internal suspend fun <T> withClient(
        replayAfterRejection: Boolean,
        endpoint: EmbeddedApiEndpoint?,
        block: (JmApiClient) -> T,
    ): T? = requestGate.run {
        val canRecheck = replayAfterRejection && (endpoint == EmbeddedApiEndpoint.TRACKING || endpoint == EmbeddedApiEndpoint.FAVORITES)
        val canFailoverRelogin = replayAfterRejection && coroutineContext[BoundAuthenticatedRequest.Key] == null
        val tried = linkedSetOf<String>()
        var firstError: Exception? = null
        var probeUsed = false
        val maxAttempts = if (replayAfterRejection) MAX_AUTHENTICATED_FAILOVER_ATTEMPTS else 1

        for (attempt in 1..maxAttempts) {
            val selection = selectOrFailoverAuthenticatedRoute(
                endpoint = endpoint,
                excluding = tried,
                allowCooldownProbe = canRecheck && !probeUsed,
                bypassCooldownDelay = false,
                allowFailoverRelogin = canFailoverRelogin,
            ) ?: if (firstError != null) {
                throw firstError
            } else {
                unavailableAuthenticatedRoute(embeddedClientManager.selectedAuthenticatedApiHost(endpoint = endpoint), endpoint)
            }
            if (selection.probe != null) probeUsed = true
            tried += selection.host
            try {
                return@run runOnRoute(selection, replayAfterRejection, endpoint, block)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                val temporarySessionFailure = (error as? SessionRecoveryException)?.error?.kind == NetworkErrorKind.Network
                val routeRejected = error is RoutedSessionRequiredException
                val retryableRoute = replayAfterRejection && (
                    error.isEmbeddedRouteFailure() || temporarySessionFailure || routeRejected ||
                        (error as? ResponseException)?.errorCode in 500..599
                    )
                if (!retryableRoute) throw error
                firstError = if (firstError == null) error else prioritizeAuthenticatedRouteFailure(firstError, error)
            }
        }
        throw checkNotNull(firstError)
    }

    private suspend fun selectOrFailoverAuthenticatedRoute(
        endpoint: EmbeddedApiEndpoint?,
        excluding: Set<String>,
        allowCooldownProbe: Boolean,
        bypassCooldownDelay: Boolean,
        allowFailoverRelogin: Boolean,
    ): AuthenticatedRoute? {
        selectAuthenticatedRoute(endpoint, excluding, allowCooldownProbe, bypassCooldownDelay)?.let { return it }
        if (!allowFailoverRelogin || coroutineContext[BoundAuthenticatedRequest.Key] != null) return null
        val attemptedFailovers = excluding.toMutableSet()
        repeat(MAX_FAILOVER_RELOGIN_ATTEMPTS) {
            val backupHost = embeddedClientManager.selectFailoverApiHost(attemptedFailovers, endpoint) ?: return null
            attemptedFailovers += backupHost
            if (embeddedClientManager.hasAuthenticatedSession(backupHost)) {
                return AuthenticatedRoute(backupHost, embeddedClientManager.currentApiNetworkGeneration())
            }
            if (requestGate.establishSessionOnHost(backupHost) &&
                embeddedClientManager.hasAuthenticatedSession(backupHost)
            ) {
                return AuthenticatedRoute(backupHost, embeddedClientManager.currentApiNetworkGeneration())
            }
        }
        return null
    }

    private fun selectAuthenticatedRoute(
        endpoint: EmbeddedApiEndpoint?,
        excluding: Set<String> = emptySet(),
        allowCooldownProbe: Boolean,
        bypassCooldownDelay: Boolean = false,
    ): AuthenticatedRoute? {
        val generation = embeddedClientManager.currentApiNetworkGeneration()
        val host = embeddedClientManager.selectedAuthenticatedApiHost(excluding, endpoint, requireStoredSession = true)
        if (host != null) return AuthenticatedRoute(host, generation)
        if (!allowCooldownProbe || endpoint == null) return null
        val probe = embeddedClientManager.acquireAuthenticatedCooldownProbe(endpoint, excluding, bypassCooldownDelay) ?: return null
        val operation = when (endpoint) {
            EmbeddedApiEndpoint.FAVORITES -> NetworkTestOperation.FAVORITE_SYNC
            EmbeddedApiEndpoint.TRACKING -> NetworkTestOperation.TRACKING
            else -> NetworkTestOperation.API
        }
        NetworkTestTrace.record(operation, NetworkTestOutcome.COOLDOWN_PROBE, probe.host)
        return AuthenticatedRoute(probe.host, generation, probe)
    }

    private suspend fun <T> withPinnedFavoriteRoute(snapshot: FavoriteReadSnapshot, block: suspend () -> T): T =
        try {
            checkRouteGeneration(snapshot.route)
            withContext(snapshot) { block() }.also { checkRouteGeneration(snapshot.route) }
        } finally {
            snapshot.route.probe?.close()
        }

    private suspend fun <T> runOnRoute(
        route: AuthenticatedRoute,
        replayAfterRejection: Boolean,
        endpoint: EmbeddedApiEndpoint?,
        block: (JmApiClient) -> T,
    ): T? = try {
        checkRouteGeneration(route)
        runOnHost(route.host, replayAfterRejection, endpoint, block)
    } finally {
        route.probe?.close()
    }

    private fun checkRouteGeneration(route: AuthenticatedRoute) {
        if (embeddedClientManager.currentApiNetworkGeneration() != route.generation) {
            throw EmbeddedApiException(EmbeddedApiFailure(EmbeddedApiFailureKind.NO_ROUTE))
        }
    }

    /** Read-only startup probe must not wait on the readiness it is responsible for resolving. */
    fun probeSession() {
        val host = embeddedClientManager.selectedAuthenticatedApiHost(endpoint = EmbeddedApiEndpoint.FAVORITES)
            ?: unavailableAuthenticatedRoute(null, EmbeddedApiEndpoint.FAVORITES)
        try {
            probeSession(host)
        } catch (error: Exception) {
            if (error is CancellationException || (error !is RoutedSessionRequiredException && !error.isEmbeddedRouteFailure())) throw error
            val fallback = embeddedClientManager.selectedAuthenticatedApiHost(
                setOf(host), EmbeddedApiEndpoint.FAVORITES, requireStoredSession = true,
            ) ?: throw error
            try {
                probeSession(fallback)
            } catch (fallbackError: Exception) {
                throw prioritizeAuthenticatedRouteFailure(error, fallbackError)
            }
        }
    }

    private fun probeSession(host: String) {
        val query = FavoriteQuery.Builder().folderId(0).page(1).build()
        requireNotNull(callOnHost(host, replayAfterRejection = true, EmbeddedApiEndpoint.FAVORITES) { client ->
            client.getFavorites(query, false)
        })
        embeddedClientManager.noteAuthenticatedHost(host)
        NetworkTestTrace.record(NetworkTestOperation.SESSION, NetworkTestOutcome.SUCCESS, host)
    }

    private suspend fun <T> runOnHost(
        host: String,
        replayAfterRejection: Boolean,
        endpoint: EmbeddedApiEndpoint?,
        block: (JmApiClient) -> T,
    ): T? {
        val boundRequest = coroutineContext[BoundAuthenticatedRequest.Key]
        boundRequest?.checkRoute?.invoke(host)
        return callOnHost(host, replayAfterRejection, endpoint) { client ->
            if (!replayAfterRejection) boundRequest?.recordMutationStarted()
            block(client)
        }.also {
            if (endpoint == EmbeddedApiEndpoint.FAVORITES) embeddedClientManager.noteAuthenticatedHost(host)
            boundRequest?.recordSuccess(host)
        }
    }

    private fun <T> callOnHost(
        host: String,
        replayAfterRejection: Boolean,
        endpoint: EmbeddedApiEndpoint?,
        block: (JmApiClient) -> T,
    ): T? {
        if (!embeddedClientManager.hasAuthenticatedSession(host)) {
            unavailableAuthenticatedRoute(host, endpoint)
        }
        return embeddedClientManager.withAuthenticatedHost(host) { call(host, replayAfterRejection, block) }
    }

    private fun unavailableAuthenticatedRoute(host: String?, endpoint: EmbeddedApiEndpoint?): Nothing {
        if (host != null && !embeddedClientManager.hasStoredSessionOnKnownRoute()) {
            NetworkTestTrace.record(NetworkTestOperation.SESSION, NetworkTestOutcome.SESSION_MISSING, host)
            if (endpoint == EmbeddedApiEndpoint.TRACKING) {
                NetworkTestTrace.record(NetworkTestOperation.TRACKING, NetworkTestOutcome.SESSION_MISSING, host)
            }
            throw RoutedSessionRequiredException(host, requestSent = false, replayAllowed = false)
        }
        val failure = embeddedClientManager.unavailableAuthenticatedRoute(endpoint)
        when (endpoint) {
            EmbeddedApiEndpoint.TRACKING -> NetworkTestTrace.record(NetworkTestOperation.TRACKING, failure.traceOutcome())
            EmbeddedApiEndpoint.FAVORITES -> if (NetworkTestTrace.favoriteReadOperation() == NetworkTestOperation.FAVORITE_SYNC_PAGE) {
                NetworkTestTrace.record(NetworkTestOperation.FAVORITE_SYNC_PAGE, failure.traceOutcome())
            }
            else -> Unit
        }
        throw EmbeddedApiException(failure)
    }

    private fun <T> call(host: String, replayAfterRejection: Boolean, block: (JmApiClient) -> T): T? =
        try {
            block(clientProvider())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: ParseResponseException) {
            // Recover only this exact wrapped username failure; a generic parse error must
            // still propagate. This does not cover SDK 1.1.8's direct IllegalStateException
            // before ApiParser, verified by EmbeddedUsernameCacheTest's public submit call.
            if (error.isUpstreamCommentUsernameMappingFailure()) {
                null
            } else {
                throw error
            }
        } catch (error: ResponseException) {
            if (error.isAuthenticationFailure()) {
                logError("AuthEmbedded", "session rejected host=$host HTTP=${error.errorCode}")
                NetworkTestTrace.record(NetworkTestOperation.SESSION, NetworkTestOutcome.SESSION_REJECTED,
                    host, error.errorCode, 401.takeIf { error.errorCode != 401 })
                throw RoutedSessionRequiredException(host, requestSent = true, replayAllowed = replayAfterRejection)
            }
            logError("AuthEmbedded", "request rejected host=$host HTTP=${error.errorCode}")
            throw ResponseException("内置 API 拒绝请求（HTTP ${error.errorCode}）", error.errorCode)
        } catch (error: NullPointerException) {
            // OkHttp FormBody.Builder.add 收到 Kotlin 非空参数为 null 时崩溃。
            //
            // 注意：日志里那条 message 只说明「某个 add 的 value 是 null」，**不说是谁调的**。
            // 保留调用栈帮助定位 SDK 问题，但异常本身不证明会话失效。
            // 栈里没有凭据，可以安全落盘。
            if (error.isFormBodyNullParameter()) {
                logError(
                    "AuthEmbedded",
                    "SDK FormBody null parameter（不判定为会话失效）；调用栈=" +
                        error.stackTrace.take(FORM_BODY_STACK_FRAMES).joinToString(" <- ") { frame ->
                            "${frame.className.substringAfterLast('.')}.${frame.methodName}:${frame.lineNumber}"
                        },
                )
            }
            throw error
        }
}

private data class AuthenticatedRoute(val host: String, val generation: Long, val probe: EmbeddedCooldownProbe? = null)

private class FavoriteReadSnapshot(
    val route: AuthenticatedRoute,
    val comparisonAccountId: Int? = null,
    val comparisonClaimed: AtomicBoolean = AtomicBoolean(),
    val attempt: Int = 1,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<FavoriteReadSnapshot>

    val host: String get() = route.host
    @Volatile var hasVerifiedPage = false
        private set
    private val retriesLeft = AtomicInteger(2)

    fun pageVerified() { hasVerifiedPage = true }

    fun claimRetry(): Boolean = (route.probe == null || hasVerifiedPage) &&
        retriesLeft.getAndUpdate { remaining -> (remaining - 1).coerceAtLeast(0) } > 0
}

private const val OPTIONAL_FAVORITE_READ_TIMEOUT_MS = 4_000L
private const val MAX_AUTHENTICATED_FAILOVER_ATTEMPTS = 3
private const val MAX_FAILOVER_RELOGIN_ATTEMPTS = 2

private class OptionalFavoriteReadUnavailable : IOException()

private suspend fun <T> optionalFavoriteRead(block: suspend () -> T): T? = try {
    block()
} catch (_: IOException) {
    null
} catch (_: AuthenticatedSessionRequiredException) {
    null
} catch (_: SessionRecoveryException) {
    null
} catch (_: ParseResponseException) {
    null
}

/** An alternate 401 after a transport failure is not permission to send credentials there. */
internal fun prioritizeAuthenticatedRouteFailure(first: Exception, alternate: Exception): Exception = when {
    alternate is CancellationException -> alternate
    first is RoutedSessionRequiredException && first.requestSent &&
        (alternate is RoutedSessionRequiredException || alternate.isEmbeddedRouteFailure()) -> first
    first !is RoutedSessionRequiredException && alternate is RoutedSessionRequiredException -> first
    first is SessionRecoveryException -> first
    else -> alternate
}

/**
 * Matches only the modeled wrapped username failure, not every SDK submit failure:
 * an IllegalStateException with message "Username is required for this operation. Please login
 * first." wrapped by ParseResponseException("Failed to parse comment submit result API JSON").
 */
internal fun ParseResponseException.isUpstreamCommentUsernameMappingFailure(): Boolean =
    message == "Failed to parse comment submit result API JSON" &&
        cause is IllegalStateException &&
        cause?.message == "Username is required for this operation. Please login first."

/** Require a protocol code, never infer authentication failure from human-readable prose. */
internal fun ResponseException.isAuthenticationFailure(): Boolean {
    if (errorCode == 401) return true
    if (errorCode !in 200..299) return false
    // The SDK wraps business-code rejection with the original HTTP status and JSON body.
    val payload = message.orEmpty().substringAfter("error message: ", "")
    return runCatching {
        JsonParser.parseString(payload).asJsonObject.get("code")?.asInt == 401
    }.getOrDefault(false)
}

/**
 * FormBody null 参数 NPE 落栈的帧数上限。
 * 只取前若干帧就够定位调用方（栈顶是 okhttp，紧接着就是我们/SDK 的调用点）。
 */
private const val FORM_BODY_STACK_FRAMES = 12
