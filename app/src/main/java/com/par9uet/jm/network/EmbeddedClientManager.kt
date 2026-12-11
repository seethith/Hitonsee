package com.par9uet.jm.network


import android.content.SharedPreferences
import com.google.gson.JsonParser
import com.par9uet.jm.core.network.AuthAttemptOrigin
import com.par9uet.jm.core.network.NetworkTestOperation
import com.par9uet.jm.core.network.NetworkTestOutcome
import com.par9uet.jm.core.network.NetworkTestTrace
import com.par9uet.jm.storage.CookieStorage
import com.par9uet.jm.utils.log
import com.par9uet.jm.utils.logError
import io.github.jukomu.jmcomic.api.enums.ClientType
import io.github.jukomu.jmcomic.api.exception.ResponseException
import io.github.jukomu.jmcomic.api.model.JmUserInfo
import io.github.jukomu.jmcomic.core.client.impl.JmApiClient
import io.github.jukomu.jmcomic.core.config.JmConfiguration
import io.github.jukomu.jmcomic.core.net.OkHttpBuilder
import io.github.jukomu.jmcomic.core.constant.JmConstants
import io.github.jukomu.jmcomic.core.net.interceptor.RetryAndDomainRedirectInterceptor
import io.github.jukomu.jmcomic.core.net.provider.JmDomainManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.Duration
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * 共享内置 API 客户端管理器。
 * 所有活动认证请求共享同一个 JmApiClient。登录本身在隔离 candidate client 上完成；
 * UserManager 通过 generation 校验后，才把完整认证 cookie 提升到活动客户端，避免登录
 * 网络阶段提前改写 A 的 shared client。这样 POST 请求仍能共享 AVS 会话，同时 transition
 * 期间不会把 shared client 悄悄切成另一个账号。
 *
 * 会话持久化不变量：
 * 1. CookieStorage 只保存“活动会话”的完整 cookie 快照（含 JMComic-Api-Java 登录时根据
 *    JSON 字段 "s" 构造的 AVS cookie），而不是响应 Set-Cookie 的子集。
 * 2. 活动客户端创建时通过 [JmApiClient.setCookies] 恢复会话；候选验证/隔离客户端
 *    （persistCookies = false）从不读写 CookieStorage。
 * 3. 所有可能改动存储/共享客户端的操作都带 session generation 守卫：
 *    clearSession() 使旧 generation 失效，迟到响应或陈旧候选结果无法恢复已清除的会话。
 * 4. 登录成功后的 cookie 提交由 UserManager 在会话锁内完成（activateCandidateSession），
 *    网络请求本身不持有该锁。
 *
 * The client is created on the first embedded-API request, never while the application shell is
 * starting. Domain probing therefore belongs to the request path and cannot delay TTID/TTI.
 */
class EmbeddedClientManager(
    private val cookieStorage: CookieStorage,
    private val dohManager: DohManager,
    private val userAgentProvider: EmbeddedUserAgentProvider,
    /**
     * 共享的、无 cookie 的 DoH 基座客户端（见 `di/AppModule.kt` 的 OkHttpClient 清单）。
     * 域名重赛探针由它 `.newBuilder()` 派生，避免再新造客户端、也避免绕开 DoH。
     */
    private val baseHttpClient: OkHttpClient,
    /** 内置 API 请求的 `lang` 取值来源（用户设置，默认简体）。 */
    private val languageProvider: EmbeddedRequestLanguageProvider,
    private val routePreferences: SharedPreferences? = null,
) {
    sealed class EmbeddedLoginResult {
        /**
         * @param sessionCookies 登录完成后从客户端自身 CookieJar 读取的完整认证 cookie
         * 状态。JMComic-Api-Java 在 login() 内部解析 JSON 字段 "s" 并构造 AVS
         * cookie 写入 CookieJar，因此该快照包含 AVS，而响应头 Set-Cookie 不包含。
         */
        data class Success(
            val userInfo: JmUserInfo,
            val sessionCookies: List<Cookie>,
            val jwtToken: String?,
            val networkGeneration: Long,
            val clientSessionGeneration: Long,
        ) : EmbeddedLoginResult()

        data class Failure(
            val exception: ResponseException,
            val businessCode: Int?,
        ) : EmbeddedLoginResult()
    }

    private data class SharedClient(
        val contentClient: LanguageAwareJmApiClient,
        val domainManager: JmDomainManager,
        val httpClient: OkHttpClient,
        val clientSessionGeneration: Long,
    ) {
        val client: JmApiClient get() = contentClient.client
    }

    private data class WarmupEpoch(val network: Long, val session: Long)

    internal enum class DiscoveryStatus { SDK_DEFAULTS, SDK_READY, DYNAMIC_LIST }

    @Volatile
    private var sharedClient: SharedClient? = null
    @Volatile
    internal var discoveryStatus = DiscoveryStatus.SDK_DEFAULTS
        private set
    private val authenticationHost = ThreadLocal<String?>()
    @Volatile
    private var lastAuthenticatedHost: String? = null
    private val routes = EmbeddedDomainPinning(
        savedHost = routePreferences?.getString(PREF_LAST_HOST, null),
        manualHost = routePreferences?.getString(PREF_MANUAL_HOST, null),
        saveHost = { host -> routePreferences?.edit()?.putString(PREF_LAST_HOST, host)?.apply() },
    ).apply { updateCandidates(mergedEmbeddedApiDomains(JmConstants.DEFAULT_API_DOMAINS)) }
    internal val routeState = routes.state
    private val probeMutex = Mutex()
    private var warmupEpoch: WarmupEpoch? = null
    private var activeWarmup: Call? = null

    private val sharedSessionGeneration = AtomicLong(0L)

    /** `/login` 尝试的滑动窗口时间戳，仅供 [recordLoginAttempt] 的密度观测，不参与业务判断。 */
    private val loginAttemptTimestamps = ArrayDeque<Long>()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Process-owned: candidate clients share this executor and must not shut it down on close.
    // Idle workers expire so logging out leaves no permanent SDK worker threads behind.
    private val clientExecutor = EmbeddedTaskExecutor(
        ThreadPoolExecutor(2, 2, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()).apply {
            threadFactory = java.util.concurrent.ThreadFactory { task ->
                Thread({
                    runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
                    task.run()
                }, "jm-sdk-background")
            }
            allowCoreThreadTimeOut(true)
        },
        onFailure = { log("EmbeddedApi", "SDK 初始化失败 type=${it.javaClass.simpleName}") },
    )

    fun getClient(): JmApiClient = getSharedClient().client

    fun getAlbum(id: String) = getSharedClient().contentClient.getAlbum(id)

    internal suspend fun getChapterImages(id: String): EmbeddedChapterLoad {
        val shared = getSharedClient()
        routes.updateCandidates(mergedEmbeddedApiDomains(shared.domainManager.domainSnapshot()))
        return EmbeddedChapterReader(shared.httpClient, routes).load(id)
    }

    internal fun selectedApiHost(excluding: Set<String> = emptySet()): String? {
        sharedClient?.let { routes.updateCandidates(mergedEmbeddedApiDomains(it.domainManager.domainSnapshot())) }
        return routes.candidates(excluding).firstOrNull()
    }

    /** Exposes the unified Peak-EWMA ranked API base URLs to the Retrofit public client. */
    fun rankedPublicApiBaseUrls(): List<String> {
        sharedClient?.let { routes.updateCandidates(mergedEmbeddedApiDomains(it.domainManager.domainSnapshot())) }
        return routes.candidatesOrLocalFallback().map { "https://$it" }
    }

    /** Feeds public Retrofit GET results back into the shared route health table. */
    fun recordPublicEndpointOutcome(host: String, latencyMs: Long, succeeded: Boolean) {
        val normalized = normalizeEmbeddedApiHost(host) ?: return
        val generation = routes.currentGeneration()
        val failure = if (succeeded) null else EmbeddedApiFailure(EmbeddedApiFailureKind.TRANSPORT, retryable = true)
        routes.record(normalized, generation, latencyMs.coerceAtLeast(1L), failure, probe = true)
    }

    internal fun selectedAuthenticatedApiHost(
        excluding: Set<String> = emptySet(),
        endpoint: EmbeddedApiEndpoint? = null,
        requireStoredSession: Boolean = false,
    ): String? {
        sharedClient?.let { routes.updateCandidates(mergedEmbeddedApiDomains(it.domainManager.domainSnapshot())) }
        return preferredAuthenticatedHost(routes.candidates(excluding, endpoint), requireStoredSession)
    }

    /** Picks the healthiest trusted API candidate (even without a stored session) for Shelf-style failover relogin. */
    internal fun selectFailoverApiHost(
        excluding: Set<String>,
        endpoint: EmbeddedApiEndpoint?,
    ): String? {
        sharedClient?.let { routes.updateCandidates(mergedEmbeddedApiDomains(it.domainManager.domainSnapshot())) }
        val loginReady = routes.candidates(excluding, EmbeddedApiEndpoint.LOGIN, includeGlobalCooldown = true).toSet()
        val endpointReady = routes.candidates(excluding, endpoint)
        return endpointReady.firstOrNull { it in loginReady }
            ?: endpointReady.firstOrNull()
            ?: routes.candidatesOrLocalFallback(excluding, endpoint).firstOrNull { it in loginReady }
    }

    private fun preferredAuthenticatedHost(candidates: List<String>, requireStoredSession: Boolean): String? {
        val stored = cookieStorage.getOrNull().orEmpty()
        return selectEmbeddedAuthenticatedHost(
            candidates,
            routes.state.value.manualHost,
            lastAuthenticatedHost ?: stored.lastOrNull(Cookie::isEmbeddedSessionCookie)?.domain,
            stored,
            requireStoredSession,
        )
    }

    internal fun hasAuthenticatedSession(host: String): Boolean =
        hasEmbeddedSessionCookie(cookieStorage.getOrNull().orEmpty(), host)

    internal fun hasStoredSessionForAccount(accountId: Int): Boolean = cookieStorage.isBoundToAccount(accountId)

    internal fun optionalAuthenticatedReadCall(request: Request, endpoint: EmbeddedApiEndpoint): Call? {
        val host = request.tag(EmbeddedApiRouteOverride::class.java)?.takeIf { it.optionalAuthenticatedRead }?.host
            ?: return null
        val shared = getSharedClient()
        routes.updateCandidates(shared.domainManager.domainSnapshot())
        if (host !in routes.candidates(endpoint = endpoint) || !hasAuthenticatedSession(host)) return null
        return shared.httpClient.newCall(request)
    }

    internal fun hasStoredSessionOnKnownRoute(): Boolean = knownAuthenticatedHosts().isNotEmpty()

    internal fun unavailableAuthenticatedRoute(endpoint: EmbeddedApiEndpoint?): EmbeddedApiFailure =
        routes.unavailableFailure(endpoint, knownAuthenticatedHosts())

    internal fun acquireAuthenticatedCooldownProbe(
        endpoint: EmbeddedApiEndpoint,
        excluding: Set<String>,
        bypassDelay: Boolean = false,
    ): EmbeddedCooldownProbe? {
        sharedClient?.let { routes.updateCandidates(it.domainManager.domainSnapshot()) }
        val allowed = knownAuthenticatedHosts() - excluding
        return if (allowed.isEmpty()) null else routes.acquireCooldownProbe(endpoint, allowed, bypassDelay)
    }

    internal fun currentApiNetworkGeneration(): Long = routes.currentGeneration()

    private fun knownAuthenticatedHosts(): Set<String> {
        val stored = cookieStorage.getOrNull().orEmpty()
        return routes.state.value.lines.mapNotNullTo(mutableSetOf()) { line ->
            line.host.takeIf { hasEmbeddedSessionCookie(stored, it) }
        }
    }

    internal fun noteAuthenticatedHost(host: String) {
        synchronized(this) {
            if (hasAuthenticatedSession(host)) lastAuthenticatedHost = host
        }
    }

    internal fun <T> withAuthenticatedHost(host: String?, block: () -> T): T {
        val previous = authenticationHost.get()
        authenticationHost.set(host)
        return try {
            block()
        } finally {
            if (previous == null) authenticationHost.remove() else authenticationHost.set(previous)
        }
    }

    internal fun setManualApiHost(host: String?): Boolean {
        if (!routes.selectManually(host)) return false
        routePreferences?.edit()?.putString(PREF_MANUAL_HOST, host)?.apply()
        return true
    }

    internal fun onNetworkChanged() {
        val shared = synchronized(this) {
            routes.resetNetwork()
            activeWarmup?.cancel()
            sharedClient
        } ?: return
        shared.httpClient.connectionPool.evictAll()
        cleanupScope.launch { probeRoutes(shared, refreshDiscovery = false, reselect = true, warmConnection = true) }
    }

    internal suspend fun probeApiRoutes(): EmbeddedApiRoutes =
        probeRoutes(getSharedClient(), refreshDiscovery = true, reselect = true)

    private fun getSharedClient(): SharedClient =
        sharedClient ?: synchronized(this) {
            sharedClient ?: createClient(
                persistCookies = true,
                clientSessionGeneration = sharedSessionGeneration.get(),
            ).also { active ->
                sharedClient = active
                cleanupScope.launch { initializeSdkDiscovery(active) }
                cleanupScope.launch {
                    // The SDK may refresh the default list asynchronously. Do not block first use.
                    withTimeoutOrNull(SDK_DISCOVERY_GRACE_MS) {
                        while (!active.domainManager.isInitialized()) delay(100L)
                    }
                    val firstDomains = active.domainManager.domainSnapshot()
                    probeRoutes(active, refreshDiscovery = false, reselect = false, warmConnection = true)
                    if (!active.domainManager.isInitialized()) {
                        withTimeoutOrNull(LATE_DISCOVERY_GRACE_MS) {
                            while (!active.domainManager.isInitialized()) delay(250L)
                        }
                    }
                    if (active.domainManager.domainSnapshot() != firstDomains) {
                        probeRoutes(active, refreshDiscovery = false, reselect = false)
                    }
                }
            }
        }

    private suspend fun initializeSdkDiscovery(shared: SharedClient) {
        val generation = routes.currentGeneration()
        val bootstrap = createClient(persistCookies = false, clientSessionGeneration = null)
        val defaults = bootstrap.domainManager.domainSnapshot()
        // In v1.1.13 an initialization failure shuts down its own Dispatcher. Keep it isolated.
        val initialization = bootstrap.client.initializeAsync()
        var initialized = false
        var lastObserved = defaults
        fun adoptDiscoveredDomains() = synchronized(this) {
            if (routes.currentGeneration() != generation || !isCurrentSession(shared.clientSessionGeneration)) return@synchronized
            val observed = bootstrap.domainManager.domainSnapshot().mapNotNull(::normalizeEmbeddedApiHost).distinct()
            if (observed == lastObserved) return@synchronized
            lastObserved = observed
            if (observed.isNotEmpty() && observed != defaults && observed != shared.domainManager.domainSnapshot()) {
                val merged = mergedEmbeddedApiDomains(observed)
                shared.domainManager.updateDomains(merged)
                routes.updateCandidates(merged)
            }
            if (observed.isNotEmpty() && observed != defaults) discoveryStatus = DiscoveryStatus.DYNAMIC_LIST
        }
        try {
            withTimeoutOrNull(LATE_DISCOVERY_GRACE_MS) {
                while (!initialization.isDone && routes.currentGeneration() == generation &&
                    isCurrentSession(shared.clientSessionGeneration)
                ) {
                    adoptDiscoveredDomains()
                    delay(100L)
                }
            }
            adoptDiscoveredDomains()
            initialized = initialization.isDone && !initialization.isCompletedExceptionally
        } finally {
            if (!initialization.isDone) initialization.cancel(true)
            closeAsync(bootstrap.client)
            synchronized(this) {
                if (routes.currentGeneration() == generation && isCurrentSession(shared.clientSessionGeneration)) {
                    shared.domainManager.setInitialized(true)
                    if (initialized && discoveryStatus == DiscoveryStatus.SDK_DEFAULTS) {
                        discoveryStatus = DiscoveryStatus.SDK_READY
                    }
                    if (!initialized) log("EmbeddedApi", "SDK 配置初始化未完成，继续使用已知候选线路")
                }
            }
        }
    }

    /**
     * 候选会话验证：在隔离客户端上验证凭据。成功后返回候选会话的完整 cookie 快照
     * （含 AVS）。候选客户端不读写 CookieStorage、不影响共享客户端，验证完成后即关闭；
     * 是否提升为活动会话由 UserManager 按 generation 决定。
     *
     * @param origin 区分用户提交与已有会话恢复。拒绝原因需结合请求密度和错误上下文判断。
     */
    suspend fun verifyCandidate(
        username: String,
        password: String,
        origin: AuthAttemptOrigin = AuthAttemptOrigin.UNSPECIFIED,
        loginHostOverride: String? = null,
    ): EmbeddedLoginResult {
        if (loginHostOverride == null && origin in setOf(AuthAttemptOrigin.REQUEST_RECOVERY, AuthAttemptOrigin.SYNC_RECOVERY)) {
            throw EmbeddedLoginRouteUnavailableException()
        }
        val networkGeneration = routes.currentGeneration()
        val clientSessionGeneration = sharedSessionGeneration.get()
        val loginHost = chooseLoginHost(
            loginHostOverride,
            networkGeneration,
            preferFavoriteHealth = origin == AuthAttemptOrigin.MANUAL,
            allowUnauthenticatedOverride = origin == AuthAttemptOrigin.FAILOVER_RECOVERY,
        )
            ?: throw EmbeddedLoginRouteUnavailableException().also {
                NetworkTestTrace.record(NetworkTestOperation.LOGIN, NetworkTestOutcome.NO_ROUTE, loginHostOverride)
            }
        if (!loginLeaseIsCurrent(loginHost, networkGeneration, clientSessionGeneration)) throw EmbeddedLoginRouteUnavailableException()
        val loginBusinessCode = ThreadLocal<Int?>()
        val loginJwtToken = ThreadLocal<String?>()
        loginBusinessCode.set(null)
        val candidate = createClient(
            persistCookies = false,
            loginBusinessCode = loginBusinessCode,
            loginJwtToken = loginJwtToken,
            clientSessionGeneration = null,
            loginHost = loginHost,
        ).client
        val attempt = recordLoginAttempt(origin)
        val start = System.nanoTime()
        return try {
            // Preserve backend affinity without sharing the active authentication token.
            val loginUrl = okhttp3.HttpUrl.Builder().scheme("https").host(loginHost).build()
            candidate.setCookies(cookieStorage.getOrNull().orEmpty().filter {
                it.name == "__cflb" && it.domain == loginHost &&
                    it.expiresAt > System.currentTimeMillis() && it.matches(loginUrl)
            })
            if (!loginLeaseIsCurrent(loginHost, networkGeneration, clientSessionGeneration)) throw EmbeddedLoginRouteUnavailableException()
            val userInfo = candidate.login(username, password)
            if (!loginLeaseIsCurrent(loginHost, networkGeneration, clientSessionGeneration)) throw EmbeddedLoginRouteUnavailableException()
            val sessionCookies = candidate.getCookies().filter { it.domain == loginHost }
            log("Login", "verifyCandidate success host=$loginHost origin=$origin attempt=$attempt")
            if (!hasEmbeddedSessionCookie(sessionCookies, loginHost)) {
                recordLoginRouteFailure(loginHost, networkGeneration, start)
                logError("Login", "verifyCandidate session unavailable host=$loginHost")
            } else {
                routes.record(loginHost, networkGeneration, elapsedSince(start), null, endpoint = EmbeddedApiEndpoint.LOGIN)
            }
            EmbeddedLoginResult.Success(userInfo, sessionCookies, loginJwtToken.get(), networkGeneration, clientSessionGeneration)
        } catch (e: CancellationException) {
            throw e
        } catch (e: EmbeddedLoginRouteUnavailableException) {
            throw e
        } catch (e: ResponseException) {
            val httpCode = e.errorCode
            val businessCode = loginBusinessCode.get()
            if (httpCode == 404 || httpCode == 429 || httpCode in 500..599 || businessCode?.let { it in 500..599 } == true) {
                recordLoginRouteFailure(loginHost, networkGeneration, start, httpCode.takeIf { it > 0 })
            }
            logError(
                "Login",
                "verifyCandidate FAILURE origin=$origin attempt=$attempt " +
                    "businessCode=${loginBusinessCode.get()} " +
                    "httpCode=${e.errorCode}",
            )
            EmbeddedLoginResult.Failure(e, loginBusinessCode.get())
        } catch (e: Exception) {
            recordLoginRouteFailure(loginHost, networkGeneration, start)
            throw e
        } finally {
            loginBusinessCode.remove()
            loginJwtToken.remove()
            closeAsync(candidate)
        }
    }

    private fun loginLeaseIsCurrent(host: String, networkGeneration: Long, clientSessionGeneration: Long): Boolean =
        routes.currentGeneration() == networkGeneration &&
            isCurrentSession(clientSessionGeneration) && routes.allowConnection(host)

    private suspend fun chooseLoginHost(
        hostOverride: String?,
        networkGeneration: Long,
        preferFavoriteHealth: Boolean,
        allowUnauthenticatedOverride: Boolean = false,
    ): String? {
        val shared = getSharedClient()
        routes.updateCandidates(mergedEmbeddedApiDomains(shared.domainManager.domainSnapshot()))
        if (routes.currentGeneration() != networkGeneration) return null
        if (hostOverride != null) {
            val trustedAndReady = routes.allowConnection(hostOverride) &&
                hostOverride in routes.candidates(endpoint = EmbeddedApiEndpoint.LOGIN, includeGlobalCooldown = allowUnauthenticatedOverride)
            if (!trustedAndReady) return null
            // Automatic 401 recovery stays on the exact previously authenticated host;
            // explicit failover recovery may establish a new per-host session on a healthy mirror.
            return hostOverride.takeIf { allowUnauthenticatedOverride || hasAuthenticatedSession(it) }
        }
        val available = routes.candidates(endpoint = EmbeddedApiEndpoint.LOGIN, includeGlobalCooldown = true)
        val favoriteReady = if (preferFavoriteHealth) {
            routes.candidates(endpoint = EmbeddedApiEndpoint.FAVORITES, includeGlobalCooldown = true).toSet()
        } else emptySet()
        val ready = available.filter { it in favoriteReady }.ifEmpty { available }
        val preferred = routes.state.value.manualHost?.takeIf { it in available }
            ?: preferredAuthenticatedHost(ready, requireStoredSession = true)
        val candidates = (listOfNotNull(preferred) + ready).distinct().take(3)
        selectEmbeddedLoginHost(candidates, preferred) { verifyPublicLoginRoute(it, networkGeneration) }?.let { return it }
        withTimeoutOrNull(SDK_DISCOVERY_GRACE_MS) {
            while (!shared.domainManager.isInitialized()) delay(100L)
        }
        if (routes.currentGeneration() != networkGeneration) return null
        routes.updateCandidates(shared.domainManager.domainSnapshot())
        val next = routes.candidates(candidates.toSet(), EmbeddedApiEndpoint.LOGIN, includeGlobalCooldown = true)
            .firstOrNull() ?: return null
        return next.takeIf { verifyPublicLoginRoute(it, networkGeneration) }
    }

    private suspend fun verifyPublicLoginRoute(host: String, generation: Long): Boolean {
        if (routes.currentGeneration() != generation) return false
        val now = System.currentTimeMillis()
        if (routes.state.value.lines.any { it.host == host && it.hasRecentProtocolSuccess(now) }) return true
        val request = embeddedPublicApiProbeRequest(host)
            .withEmbeddedUserAgent(userAgentProvider.userAgent())
            .withEmbeddedLang(listOf(host), languageProvider.language())
        val start = System.nanoTime()
        var status: Int? = null
        val failure = try {
            val confirmed = withTimeoutOrNull(LOGIN_PROBE_TIMEOUT_MS) {
                domainProbeClient.newCall(request).readEmbeddedResponse {
                    status = it.code
                    it.validateEmbeddedPublicApiProbe()
                }
                true
            }
            if (confirmed == true) null else EmbeddedApiFailure(EmbeddedApiFailureKind.TIMEOUT, retryable = true)
        } catch (error: IOException) {
            error.toEmbeddedApiFailure()
        }
        val elapsed = elapsedSince(start)
        NetworkTestTrace.record(NetworkTestOperation.PROBE, failure.traceOutcome(), host, status,
            failure?.code?.takeIf { failure.kind == EmbeddedApiFailureKind.BUSINESS }, elapsed)
        log("Login", "preflight host=$host result=${failure?.description() ?: "ok"} ms=$elapsed")
        return failure == null && routes.currentGeneration() == generation && routes.allowConnection(host)
    }

    private fun recordLoginRouteFailure(host: String, generation: Long, start: Long, status: Int? = null) {
        routes.record(host, generation, elapsedSince(start),
            EmbeddedApiFailure(EmbeddedApiFailureKind.ENDPOINT, status, retryable = true),
            endpoint = EmbeddedApiEndpoint.LOGIN)
    }

    private fun elapsedSince(start: Long): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)

    /** Observe login density without inferring a server-side risk-control policy. */
    private fun recordLoginAttempt(origin: AuthAttemptOrigin): Int {
        val now = System.currentTimeMillis()
        val count = synchronized(loginAttemptTimestamps) {
            loginAttemptTimestamps.addLast(now)
            while (loginAttemptTimestamps.isNotEmpty() &&
                now - loginAttemptTimestamps.first() > LOGIN_ATTEMPT_WINDOW_MS
            ) {
                loginAttemptTimestamps.removeFirst()
            }
            loginAttemptTimestamps.size
        }
        val windowSeconds = LOGIN_ATTEMPT_WINDOW_MS / 1_000
        log("Login", "login attempt origin=$origin windowCount=$count/${windowSeconds}s")
        if (count >= LOGIN_ATTEMPT_BURST_THRESHOLD) {
            logError(
                "Login",
                "登录请求过于密集：${windowSeconds}s 内第 $count 次（本次 origin=$origin）。" +
                    "服务端可能把自动重登软拒绝成「無效的用戶名和/或密碼」，" +
                    "该报文与「凭据真的失效」在 code 上无法区分。",
            )
        }
        return count
    }

    /**
     * 把验证通过的候选会话提升为活动会话：持久化完整 cookie（含 AVS），并同步到已存在的
     * 共享客户端 CookieJar。
     *
     * **故意不把 username 写进共享客户端内存缓存。** JMComic-Api-Java 在 cookie 失效后会用
     * `login(username, decryptPasswordFromMemory())` 自动重登；共享客户端从不持有密码，
     * 一旦写入 username 就会在 `FormBody.Builder.add` 上 NPE（“Parameter specified as non-null”）。
     * 401 应由 [com.par9uet.jm.session.UserManager] 用本地保存的密码走恢复登录。
     * 评论成功后的 username 映射由 [AuthenticatedEmbeddedClient] 的 ParseResponseException 兜底。
     *
     * 调用方（UserManager）必须在持有会话锁、且确认用户 session generation 仍然有效之后
     * 调用；本方法内部再用内置会话 generation 做第二道守卫。
     *
     * @param username 保留已有调用契约，用户名不写入 SDK 内存。
     */
    @Suppress("UNUSED_PARAMETER")
    fun activateCandidateSession(
        cookies: List<Cookie>,
        jwtToken: String?,
        username: String?,
        identity: com.par9uet.jm.core.model.User,
        preserveOtherHosts: Boolean = false,
        expectedNetworkGeneration: Long? = null,
        expectedClientSessionGeneration: Long? = null,
    ): Boolean {
        val sessionHost = cookies.lastOrNull { it.isEmbeddedSessionCookie() }?.domain ?: return false
        if (!hasEmbeddedSessionCookie(cookies, sessionHost)) return false
        val persistenceGeneration = sharedSessionGeneration.get()
        return synchronized(this) {
            runCatching {
                if (!isCurrentSession(persistenceGeneration)) return false
                if (expectedClientSessionGeneration != null && !isCurrentSession(expectedClientSessionGeneration)) return false
                if (expectedNetworkGeneration != null &&
                    (routes.currentGeneration() != expectedNetworkGeneration || !routes.allowConnection(sessionHost))
                ) return false
                val previous = cookieStorage.getOrNull() ?: return false
                val shared = getSharedClient()
                if (!isCurrentSession(shared.clientSessionGeneration)) {
                    logError(
                        "Login",
                        "activateCandidateSession: shared client generation stale " +
                            "(${shared.clientSessionGeneration} vs $persistenceGeneration)",
                    )
                    return false
                }
                val verified = cookies.filter { it.domain == sessionHost }
                val keep = preserveOtherHosts && cookieStorage.isBoundToAccount(identity.id)
                val committed = if (keep) {
                    mergeEmbeddedCookies(previous.filterNot { it.domain == sessionHost }, verified)
                } else verified
                try {
                    shared.client.setCookies(committed)
                    if (!cookieStorage.setAuthenticatedSession(committed, jwtToken, identity, sessionHost, keep)) {
                        shared.client.setCookies(previous)
                        logError("Login", "activateCandidateSession: storage failed; retained previous cookies")
                        return false
                    }
                } catch (error: Exception) {
                    shared.client.setCookies(previous)
                    throw error
                }
                // 不写 cacheUsername：见方法注释（FormBody null / SDK 自动重登）。
                lastAuthenticatedHost = sessionHost
                routes.noteSessionActivated(sessionHost)
                NetworkTestTrace.record(NetworkTestOperation.SESSION, NetworkTestOutcome.SESSION_RESTORED, sessionHost)
                log("Login", "activateCandidateSession: shared client cookies applied ok")
                true
            }.getOrElse { error ->
                logError("Login", "activateCandidateSession failed type=${error.javaClass.simpleName}")
                false
            }
        }
    }

    /**
     * 清除内存中的内置 API 会话（不发送登出请求）。断开客户端也会丢弃 JMComic 私有的
     * username/加密密码缓存，并让旧 generation 失效，之后的迟到响应无法再写入存储。
     */
    fun clearSession() {
        val staleClient = synchronized(this) {
            sharedSessionGeneration.incrementAndGet()
            activeWarmup?.cancel()
            lastAuthenticatedHost = null
            routes.noteSessionActivated(null)
            sharedClient?.also { sharedClient = null }
        }
        staleClient?.client?.setCookies(emptyList())
        staleClient?.client?.let(::closeAsync)
    }

    private val domainProbeClient: OkHttpClient by lazy {
        baseHttpClient.forEmbeddedPublicProbe()
    }

    private fun claimWarmup(shared: SharedClient, generation: Long, request: Request): Call? = synchronized(this) {
        val epoch = WarmupEpoch(generation, shared.clientSessionGeneration)
        if (warmupEpoch == epoch || routes.currentGeneration() != generation ||
            !isCurrentSession(shared.clientSessionGeneration)
        ) return@synchronized null
        // Reuse the SDK connection address and pool while keeping the probe on its own dispatcher.
        val call = shared.httpClient.forEmbeddedPublicProbe(domainProbeClient.dispatcher).newCall(request)
        warmupEpoch = epoch
        activeWarmup = call
        call
    }

    private suspend fun probeRoutes(
        shared: SharedClient,
        refreshDiscovery: Boolean,
        reselect: Boolean,
        warmConnection: Boolean = false,
    ): EmbeddedApiRoutes = probeMutex.withLock {
        if (!isCurrentSession(shared.clientSessionGeneration)) return@withLock routes.state.value
        if (refreshDiscovery) {
            val before = shared.domainManager.domainSnapshot()
            withContext(Dispatchers.IO) { shared.client.updateDomains() }
            if (isCurrentSession(shared.clientSessionGeneration) && shared.domainManager.domainSnapshot() != before) {
                discoveryStatus = DiscoveryStatus.DYNAMIC_LIST
            }
        }
        if (!isCurrentSession(shared.clientSessionGeneration)) return@withLock routes.state.value
        routes.updateCandidates(mergedEmbeddedApiDomains(shared.domainManager.domainSnapshot()))
        val generation = routes.currentGeneration()
        val hosts = routes.state.value.lines.map { it.host }.take(MAX_PROBE_HOSTS)
        val warmHost = if (warmConnection) {
            routes.candidates(endpoint = EmbeddedApiEndpoint.SETTINGS).firstOrNull { it in hosts }
        } else null
        val limiter = Semaphore(4)
        val successes = coroutineScope {
            val orderedHosts = if (warmHost == null) hosts else listOf(warmHost) + (hosts - warmHost)
            orderedHosts.map { host ->
                async {
                    limiter.withPermit {
                        if (routes.currentGeneration() != generation ||
                            !isCurrentSession(shared.clientSessionGeneration)
                        ) return@withPermit null
                        val start = System.nanoTime()
                        val request = embeddedPublicApiProbeRequest(host)
                            .withEmbeddedUserAgent(userAgentProvider.userAgent())
                            .withEmbeddedLang(listOf(host), languageProvider.language())
                        val warmup = if (host == warmHost) claimWarmup(shared, generation, request) else null
                        val failure = try {
                            (warmup ?: domainProbeClient.newCall(request)).readEmbeddedResponse { response ->
                                response.validateEmbeddedPublicApiProbe()
                            }
                            null
                        } catch (error: IOException) {
                            error.toEmbeddedApiFailure()
                        } finally {
                            if (warmup != null) synchronized(this@EmbeddedClientManager) {
                                if (activeWarmup === warmup) activeWarmup = null
                            }
                        }
                        if (isCurrentSession(shared.clientSessionGeneration)) {
                            routes.record(host, generation,
                                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), failure,
                                probe = true, endpoint = EmbeddedApiEndpoint.SETTINGS)
                        }
                        host.takeIf { failure == null }
                    }
                }
            }.awaitAll().filterNotNull()
        }
        if (isCurrentSession(shared.clientSessionGeneration)) routes.finishProbing(generation, successes, reselect)
        routes.state.value
    }

    private fun createClient(
        persistCookies: Boolean,
        loginBusinessCode: ThreadLocal<Int?> = ThreadLocal(),
        loginJwtToken: ThreadLocal<String?>? = null,
        clientSessionGeneration: Long?,
        loginHost: String? = null,
    ): SharedClient {
        val bootstrap = !persistCookies && loginHost == null
        val initialDomains = if (persistCookies) routes.state.value.lines.map { it.host } else listOfNotNull(loginHost)
        val config = JmConfiguration.Builder()
            .clientType(ClientType.API)
            .executor(clientExecutor)
            .timeout(Duration.ofSeconds(12))
            .retryTimes(0)
            .apply { if (initialDomains.isNotEmpty()) apiDomains(initialDomains) }
            .imageTimeout(Duration.ofSeconds(60))
            .downloadThreadPoolSize(2)
            .domainProbeTimeoutMs(3_000)
            .build()
        val context = OkHttpBuilder.build(config)
        val domainManager = context.domainManager
        fun sdkDomains(): List<String> = loginHost?.let(::listOf) ?: mergedEmbeddedApiDomains(domainManager.domainSnapshot())
        val routing = EmbeddedApiRoutingInterceptor(
            routes = routes.takeIf { persistCookies },
            sdkDomains = ::sdkDomains,
            fixedHost = loginHost,
            authenticatedHost = authenticationHost::get,
            hedgeCallFactory = if (persistCookies) ({ req -> baseHttpClient.newCall(req) }) else null,
        ) { original, trusted ->
            original
                .withEmbeddedLang(trusted, EmbeddedRequestLanguageScope.current(languageProvider))
                .withEmbeddedSearchDate(trusted)
                .withEmbeddedFavoriteReadOptions(trusted)
                .withEmbeddedUserAgent(userAgentProvider.userAgent())
                .withOfficialApiRequest(trusted)
        }
        val clientWithCookieInjection = context.client.newBuilder()
            .dns(dohManager)
            .proxySelector(dohManager.proxySelector)
            .apply { interceptors().removeAll { it is RetryAndDomainRedirectInterceptor } }
            .callTimeout(if (bootstrap) 4 else 25, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .addInterceptor(routing)
            .addInterceptor { chain ->
                val response = chain.proceed(chain.request())
                if (!persistCookies) captureLoginBusinessCode(response.request, response, loginBusinessCode, loginJwtToken)
                response
            }
            .addNetworkInterceptor { chain ->
                val original = chain.request()
                val trusted = sdkDomains()
                val isTrusted = original.url.isHttps && original.url.host in trusted
                val optional = original.tag(EmbeddedApiRouteOverride::class.java)?.optionalAuthenticatedRead == true
                val request = if (persistCookies) {
                    synchronized(this) {
                        val allowed = if (isTrusted && isCurrentSession(clientSessionGeneration)) {
                            embeddedCookiesForRequest(cookieStorage.getOrNull().orEmpty(), original.url, trusted)
                        } else emptyList()
                        original.requireOptionalFavoriteSession(allowed)
                        val jwt = if (allowed.any(Cookie::isEmbeddedSessionCookie)) {
                            cookieStorage.bearerToken(original.url.host)
                        } else null
                        original.withEmbeddedAuthHeaders(allowed, jwt, trusted)
                    }
                } else if (isTrusted) original else original.withEmbeddedAuthHeaders(emptyList(), null, emptyList())
                val response = chain.proceed(request)
                if (optional) return@addNetworkInterceptor response.newBuilder().removeHeader("Set-Cookie").build()
                if (persistCookies && isTrusted) {
                    synchronized(this) {
                        if (isCurrentSession(clientSessionGeneration)) {
                            persistEmbeddedResponseCookies(
                                cookieStorage,
                                Cookie.parseAll(request.url, response.headers).filter { it.domain == request.url.host },
                            )
                        }
                    }
                }
                // SDK candidate login writes AVS to its jar from the decrypted JSON s field.
                // Strip response AVS before BridgeInterceptor saves ordinary Set-Cookie headers.
                response.newBuilder().headers(response.headers.withoutEmbeddedSessionCookie()).build()
            }
            .build()
        val sdk = JmApiClient(config, clientWithCookieInjection, context.cookieManager, domainManager)
        if (persistCookies && isCurrentSession(clientSessionGeneration)) restoreSessionIntoClient(sdk)
        return SharedClient(
            LanguageAwareJmApiClient(sdk, config.cachePool, languageProvider),
            domainManager,
            clientWithCookieInjection,
            clientSessionGeneration ?: -1L,
        )
    }

    /**
     * 把持久化的完整会话（含 AVS）恢复到客户端自身的 CookieJar。
     *
     * 故意**不**把 UserStorage 里的 username 写进客户端内存缓存：
     * cookie 恢复没有加密密码，一旦服务端踢登录（多端互踢），库会在
     * `executePostRequest` 里用 `login(username, null)` 自动重登，
     * 直接在 `FormBody.Builder.add` 抛
     * "Parameter specified as non-null is null"。
     * 评论成功后的 username 映射已有 `AuthenticatedEmbeddedClient` 兜底。
     */
    private fun restoreSessionIntoClient(client: JmApiClient) {
        // null = Keystore 暂不可读，跳过恢复；不可当成空会话写入。
        val storedCookies = cookieStorage.getOrNull() ?: return
        if (storedCookies.isEmpty()) return
        runCatching { client.setCookies(storedCookies) }
            .onFailure { log("EmbeddedClientManager: 恢复内置 API 会话失败：" + it.javaClass.simpleName) }
    }

    private fun isCurrentSession(clientSessionGeneration: Long?): Boolean {
        return clientSessionGeneration != null &&
            sharedSessionGeneration.get() == clientSessionGeneration
    }

    private fun closeAsync(client: JmApiClient) {
        cleanupScope.launch {
            try {
                client.close()
            } catch (e: Exception) {
                log("关闭内置 API 客户端失败：" + e.javaClass.simpleName)
            }
        }
    }

    /**
     * JmApiResponse validates the JSON business code, while ResponseException.errorCode is built
     * from the HTTP status. Capture the former before the library consumes the response body.
     * JmApiClient.login() is synchronous, so the ThreadLocal associates the code with this login
     * call even when another login is using the shared client concurrently.
     */
    private fun captureLoginBusinessCode(
        request: okhttp3.Request,
        response: okhttp3.Response,
        businessCode: ThreadLocal<Int?>,
        loginJwtToken: ThreadLocal<String?>?,
    ) {
        if (request.url.pathSegments.lastOrNull() != "login") return
        try {
            val json = JsonParser.parseString(response.peekBody(LOGIN_RESPONSE_PEEK_BYTES).string()).asJsonObject
            val code = json.get("code")?.takeUnless { it.isJsonNull }?.asInt
            businessCode.set(code)
            loginJwtToken?.set(officialLoginJwt(json, request.header("Tokenparam")))
            log("Login", "login HTTP=${response.code} businessCode=$code")
        } catch (e: CancellationException) {
            throw e
        } catch (error: Exception) {
            logError("Login", "login response type=${error.javaClass.simpleName} HTTP=${response.code}")
        }
    }

    private companion object {
        private const val LOGIN_RESPONSE_PEEK_BYTES = 256L * 1024L
        private const val PREF_LAST_HOST = "last_api_host"
        private const val PREF_MANUAL_HOST = "manual_api_host"
        private const val SDK_DISCOVERY_GRACE_MS = 1_500L
        private const val LATE_DISCOVERY_GRACE_MS = 16_000L
        private const val LOGIN_PROBE_TIMEOUT_MS = 3_500L
        private const val MAX_PROBE_HOSTS = 12

        /** Diagnostic window only; recovery uses its own 30s–300s cooldown. */
        private const val LOGIN_ATTEMPT_WINDOW_MS = 300_000L
        private const val LOGIN_ATTEMPT_BURST_THRESHOLD = 3
    }
}

/** Preserve the transport address and connection pool without any session or response cache hooks. */
internal fun OkHttpClient.forEmbeddedPublicProbe(probeDispatcher: Dispatcher = dispatcher): OkHttpClient =
    newBuilder()
        .apply {
            interceptors().clear()
            networkInterceptors().clear()
        }
        .dispatcher(probeDispatcher)
        .cache(null)
        .cookieJar(CookieJar.NO_COOKIES)
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .callTimeout(4, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

private fun JmDomainManager.domainSnapshot(): List<String> = domains.toTypedArray().asList()

/**
 * Official API hosts verified by JMComic-Shelf (`config.rs`) merged with SDK-discovered hosts,
 * excluding `www.cdnutc.me` which official clients filter out.
 */
internal val SHELF_VERIFIED_API_DOMAINS: List<String> = listOf(
    "www.cdnbea.net",
    "www.cdnhth.net",
    "www.cdnhjk.net",
    "www.cdnutc.cc",
    "www.cdngwc.net",
    "www.cdngwc.club",
)

private val EXCLUDED_API_DOMAINS: Set<String> = setOf("www.cdnutc.me")

internal fun mergedEmbeddedApiDomains(sdkDomains: Collection<String>): List<String> =
    (SHELF_VERIFIED_API_DOMAINS + sdkDomains)
        .mapNotNull(::normalizeEmbeddedApiHost)
        .filterNot { it in EXCLUDED_API_DOMAINS }
        .distinct()
