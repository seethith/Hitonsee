package com.par9uet.jm.network

import com.par9uet.jm.storage.DohPreferences
import com.par9uet.jm.storage.DohPreferencesEditor
import com.par9uet.jm.utils.applyCertificateTrust
import com.par9uet.jm.core.concurrent.backgroundIoDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.ProxySelector
import java.net.UnknownHostException
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * How long a replaced resolver stays alive so its in-flight lookups can finish. Roughly one DNS
 * round trip on a slow mobile link; only the retired object waits, new lookups use the new one.
 */
private const val ResolverRetireGraceMillis = 5_000L
private const val DohStaleWhileRevalidateMaxMillis = 24L * 60L * 60L * 1000L

data class DohRuntimeStatus(
    val active: Boolean = false,
    val serverName: String = "",
    val serverUrl: String = "",
    val cacheEntryCount: Int = 0,
    val lastError: String = "",
)

data class DohLatencyResult(
    val elapsedMs: Long? = null,
    val error: String = "",
)

/**
 * A process-wide DNS implementation for all app-owned OkHttp clients.
 * The DoH bootstrap client deliberately uses system DNS (or a fixed bootstrap IP)
 * so resolving the DNS server never recurses into this resolver.
 */
class DohManager internal constructor(
    private val dohPrefs: DohPreferences,
    private val dohEditor: DohPreferencesEditor,
    private val cacheStore: DohCacheStore? = null,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val onProxyChanged: () -> Unit = {},
    private val configureBootstrap: (OkHttpClient.Builder, DohServer, Boolean) -> Unit = { builder, _, useDeviceCertificates ->
        builder.applyCertificateTrust(useDeviceCertificates)
    },
) : Dns {
    constructor(dohPrefs: DohPreferences, dohEditor: DohPreferencesEditor) : this(
        dohPrefs = dohPrefs,
        dohEditor = dohEditor,
        cacheStore = null,
    )

    /** Dynamic process-wide proxy selector shared by all app-owned OkHttp clients. */
    val proxySelector: ProxySelector = AppProxySelector(dohPrefs)

    private val random = SecureRandom()
    private val _status = MutableStateFlow(DohRuntimeStatus())
    val status = _status.asStateFlow()
    private val _latencyState = MutableStateFlow<Map<String, DohLatencyResult>>(emptyMap())
    val latencyState = _latencyState.asStateFlow()

    @Volatile
    private var sessionEnabled = dohPrefs.doh.value.let { it.enabled && it.autoStart }

    @Volatile
    private var resolverKey = ""

    @Volatile
    private var resolver: DohResolver? = null

    @Volatile
    private var resolverFailure: String = ""

    @Volatile
    private var networkGeneration = 0L

    override fun lookup(hostname: String): List<InetAddress> {
        val setting = dohPrefs.doh.value
        val (selectedResolver, generation) = synchronized(this) { ensureResolver() to networkGeneration }
        if (selectedResolver != null) {
            return try {
                selectedResolver.lookup(hostname).also {
                    if (generation != networkGeneration) throw UnknownHostException("网络已切换，请重试")
                    publishLookupStatus(selectedResolver, generation, lastError = "")
                }
            } catch (error: Exception) {
                val failure = error as? UnknownHostException ?: UnknownHostException("DoH 解析失败").apply {
                    initCause(error)
                }
                publishLookupStatus(selectedResolver, generation, lastError = failure.message.orEmpty())
                throw failure
            }
        }
        // A user-enabled DoH connection must never silently fall back to a system
        // resolver. Failing the request makes the status visible and guarantees
        // that app-owned requests are either resolved through DoH or not sent.
        if (sessionEnabled && setting.enabled) {
            throw UnknownHostException(resolverFailure.ifBlank { "DoH 解析器未就绪" })
        }
        return Dns.SYSTEM.lookup(hostname)
            .filter { address -> dohPrefs.doh.value.preferIpv6 || address is Inet4Address }
            .sortedWith(compareBy<InetAddress> { it is Inet6Address })
    }

    /** @return true only when the preference write confirmed; runtime then follows the write. */
    fun setEnabled(enabled: Boolean): Boolean {
        if (!dohEditor.persistEnabled(enabled)) return false
        sessionEnabled = enabled
        rebuildResolver()
        return true
    }

    fun setAutoStart(enabled: Boolean): Boolean = dohEditor.persistAutoStart(enabled)

    fun setAutoSelectFastest(enabled: Boolean): Boolean =
        dohEditor.persistAutoSelectFastest(enabled)

    /**
     * Probes built-in routes with at most two concurrent requests and selects the fastest response.
     *
     * Deliberately not part of [init]: the probe is best-effort and must never delay the first
     * screen or the authenticated startup traffic. A switch retires the previous resolver, so the
     * caller should let that traffic settle before invoking this (see the retire grace below).
     *
     * @return the winning server, or null when auto-select is off, DoH is inactive, or nothing
     *         answered.
     */
    suspend fun autoSelectFastest(): DohServer? {
        val setting = dohPrefs.doh.value
        if (!setting.autoSelectFastest) return null
        if (!sessionEnabled || !setting.enabled) return null
        val generation = networkGeneration

        val probes = coroutineScope {
            val permits = Semaphore(2)
            builtinDohServers.map { server -> async { permits.withPermit { server to testServer(server) } } }.awaitAll()
        }
        val winner = probes
            .mapNotNull { (server, result) -> result.elapsedMs?.let { server to it } }
            .minByOrNull { (_, elapsedMs) -> elapsedMs }
            ?.first
            ?: return null
        return synchronized(this) {
            if (networkGeneration != generation || dohPrefs.doh.value != setting || !sessionEnabled) {
                null
            } else {
                if (winner.id != setting.serverId) selectServer(winner.id)
                winner
            }
        }
    }

    fun selectServer(serverId: String): Boolean {
        if (!dohEditor.persistServer(serverId)) return false
        rebuildResolver()
        return true
    }

    fun saveCustomServer(name: String, url: String): Boolean {
        require(isValidDohUrl(url)) { "请输入 HTTPS DoH 地址" }
        if (!dohEditor.persistCustomServer(name, url)) return false
        rebuildResolver()
        return true
    }

    fun setUseDeviceCertificates(enabled: Boolean): Boolean {
        if (!dohEditor.persistUseDeviceCertificates(enabled)) return false
        rebuildResolver()
        return true
    }

    fun setPreferIpv6(enabled: Boolean): Boolean {
        if (!dohEditor.persistPreferIpv6(enabled)) return false
        rebuildResolver()
        return true
    }

    fun saveProxy(mode: String, host: String, port: Int): Boolean {
        if (!dohEditor.persistProxy(mode, host, port)) return false
        onNetworkChanged()
        onProxyChanged()
        return true
    }

    @Synchronized
    fun clearCache() {
        resolver?.clearCache()
        cacheStore?.clear()
        publishStatus(lastError = "")
    }

    @Synchronized
    internal fun onNetworkChanged() {
        networkGeneration++
        _latencyState.value = emptyMap()
        cacheStore?.clear()
        rebuildResolver(cancelPrevious = true)
    }

    suspend fun testServer(server: DohServer): DohLatencyResult = withContext(backgroundIoDispatcher()) {
        val startedAt = System.nanoTime()
        val generation = networkGeneration
        val result = try {
            val setting = dohPrefs.doh.value
            val resolver = DohResolver(
                server = server,
                preferIpv6 = setting.preferIpv6,
                useDeviceCertificates = setting.useDeviceCertificates,
                random = random,
                proxySelector = proxySelector,
                cacheStore = null,
                nowMillis = nowMillis,
                configureBootstrap = configureBootstrap,
                enableFailover = false,
            )
            try {
                resolver.lookup("www.qq.com")
                DohLatencyResult(elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt))
            } finally {
                resolver.close()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            DohLatencyResult(error = error.message ?: "测试失败")
        }
        synchronized(this@DohManager) {
            if (networkGeneration != generation) {
                DohLatencyResult(error = "网络已切换，请重试")
            } else {
                _latencyState.value = _latencyState.value + (server.id to result)
                result
            }
        }
    }

    /** Activates DoH at app start according to the persisted enable/auto-start choices. */
    suspend fun init() {
        val setting = dohPrefs.doh.value
        sessionEnabled = setting.enabled && setting.autoStart
        // If a client already resolved a host, retain its resolver and in-flight lookups.
        ensureResolver()
    }

    // Rebuild publishes the key before constructing the TLS client. Readers must take the
    // same lock or they can accept the new key while still seeing the old (possibly null) resolver.
    @Synchronized
    private fun ensureResolver(): DohResolver? {
        val setting = dohPrefs.doh.value
        val key = setting.resolverKey(sessionEnabled)
        if (key != resolverKey) rebuildResolver()
        return resolver
    }

    @Synchronized
    private fun rebuildResolver(cancelPrevious: Boolean = false) {
        val setting = dohPrefs.doh.value
        val key = setting.resolverKey(sessionEnabled)
        resolverKey = key
        resolverFailure = ""
        val previousResolver = resolver
        resolver = if (sessionEnabled && setting.enabled) {
            runCatching {
                DohResolver(
                    server = setting.toDohServer(),
                    preferIpv6 = setting.preferIpv6,
                    useDeviceCertificates = setting.useDeviceCertificates,
                    random = random,
                    proxySelector = proxySelector,
                    cacheStore = cacheStore,
                    nowMillis = nowMillis,
                    configureBootstrap = configureBootstrap,
                )
            }.onFailure { error ->
                resolverFailure = error.message ?: "DoH 解析器初始化失败"
            }.getOrNull()
        } else {
            null
        }
        // Switching resolvers cancels outstanding lookups on the previous resolver (close →
        // cancelAll), which surfaces to the caller as a failed request. Retiring it on a delay
        // instead lets lookups already in flight finish - this is what makes a startup auto-switch
        // safe while the first requests are still resolving.
        if (cancelPrevious) {
            previousResolver?.close()
        } else if (previousResolver != null && previousResolver !== resolver) {
            Thread {
                runCatching { Thread.sleep(ResolverRetireGraceMillis) }
                runCatching { previousResolver.close() }
            }.apply { isDaemon = true }.start()
        }
        publishStatus(lastError = resolverFailure)
    }

    @Synchronized
    private fun publishLookupStatus(source: DohResolver, generation: Long, lastError: String) {
        if (resolver === source && networkGeneration == generation) publishStatus(lastError)
    }

    private fun publishStatus(lastError: String = _status.value.lastError) {
        val activeResolver = resolver
        _status.value = DohRuntimeStatus(
            active = activeResolver != null,
            serverName = activeResolver?.server?.name.orEmpty(),
            serverUrl = activeResolver?.server?.displayUrl.orEmpty(),
            cacheEntryCount = activeResolver?.cacheSize ?: 0,
            lastError = lastError,
        )
    }
}

private class DohResolver(
    val server: DohServer,
    private val preferIpv6: Boolean,
    useDeviceCertificates: Boolean,
    private val random: SecureRandom,
    proxySelector: ProxySelector,
    private val cacheStore: DohCacheStore?,
    private val nowMillis: () -> Long,
    configureBootstrap: (OkHttpClient.Builder, DohServer, Boolean) -> Unit,
    private val enableFailover: Boolean = true,
) : Dns {
    private data class CachedAddress(
        val addresses: List<InetAddress>,
        val expiresAt: Long,
    )

    @Volatile
    private var cache = ConcurrentHashMap<String, CachedAddress>()
    private val refreshingHosts = ConcurrentHashMap.newKeySet<String>()
    private val inFlightLocks = ConcurrentHashMap<String, Any>()
    @Volatile
    private var closed = false
    val cacheSize: Int get() = cache.size

    private val failoverServers: List<DohServer> = buildList {
        add(server)
        if (enableFailover && server.id != DOH_SERVER_CUSTOM) {
            val seenEndpoints = mutableSetOf(server.endpointUrl)
            builtinDohServers.forEach { builtin ->
                if (builtin.id != server.id && seenEndpoints.add(builtin.endpointUrl)) {
                    add(builtin)
                }
            }
        }
    }

    private val bootstrapDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val matched = failoverServers.firstOrNull { candidate ->
                candidate.bootstrapHost != null &&
                    hostname.equals(candidate.bootstrapHost, ignoreCase = true) &&
                    candidate.bootstrapIps.isNotEmpty()
            }
            return if (matched != null) {
                matched.bootstrapIps.map { InetAddress.getByName(it) }
            } else {
                Dns.SYSTEM.lookup(hostname).let { addresses ->
                    if (preferIpv6) addresses else addresses.filterIsInstance<Inet4Address>()
                }
            }
        }
    }
    private val client = OkHttpClient.Builder()
        .dns(bootstrapDns)
        .proxySelector(proxySelector)
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .apply { configureBootstrap(this, server, useDeviceCertificates) }
        .build()

    init {
        preloadPersistentCache()
    }

    override fun lookup(hostname: String): List<InetAddress> {
        if (hostname.isIpLiteral()) {
            val address = InetAddress.getByName(hostname)
            if (!preferIpv6 && address !is Inet4Address) {
                throw UnknownHostException("IPv6 已关闭：$hostname")
            }
            return listOf(address)
        }
        val key = hostname.lowercase()
        val now = nowMillis()
        val activeCache = cache
        val cached = activeCache[key]
        if (cached != null) {
            if (cached.expiresAt > now) {
                return cached.addresses
            }
            if (now - cached.expiresAt <= DohStaleWhileRevalidateMaxMillis) {
                // Stale-While-Revalidate: return the last known IP immediately (0ms) and refresh
                // in the background so cold starts and post-TTL bursts never stall on DoH RTT.
                scheduleBackgroundRefresh(hostname, key, activeCache)
                return cached.addresses
            }
        }
        return resolveAndCache(hostname, key, activeCache)
    }

    private fun resolveAndCache(
        hostname: String,
        key: String,
        targetCache: ConcurrentHashMap<String, CachedAddress>,
    ): List<InetAddress> {
        val lock = inFlightLocks.computeIfAbsent(key) { Any() }
        return synchronized(lock) {
            val recheckedNow = nowMillis()
            val cached = targetCache[key]
            if (cached != null && cached.expiresAt > recheckedNow) {
                return@synchronized cached.addresses
            }
            // IPv6 is opt-in. When disabled, do not even query AAAA records so a device
            // without IPv6 routing cannot fail before trying the usable IPv4 address.
            var lastError: Throwable? = null
            var records: List<DohDnsRecord> = emptyList()
            for (candidateServer in failoverServers) {
                if (closed || cache !== targetCache) break
                val attempt = runCatching {
                    if (preferIpv6) {
                        val aaaa = runCatching { resolve(hostname, DohPacketParser.TYPE_AAAA, candidateServer) }
                            .getOrDefault(emptyList())
                        if (closed || cache !== targetCache) {
                            throw UnknownHostException("网络已切换，请重试")
                        }
                        val a = runCatching { resolve(hostname, DohPacketParser.TYPE_A, candidateServer) }
                            .getOrElse { aErr ->
                                if (aaaa.isNotEmpty()) emptyList() else throw aErr
                            }
                        (aaaa + a).distinctBy { it.address.hostAddress }
                    } else {
                        resolve(hostname, DohPacketParser.TYPE_A, candidateServer)
                            .distinctBy { it.address.hostAddress }
                    }
                }
                val resolved = attempt.getOrNull()
                if (!resolved.isNullOrEmpty()) {
                    records = resolved
                    break
                }
                lastError = attempt.exceptionOrNull()
                if (closed || cache !== targetCache) break
            }
            if (closed || cache !== targetCache) {
                throw UnknownHostException("网络已切换，请重试")
            }
            if (records.isEmpty()) {
                val cause = lastError
                if (cause is UnknownHostException) throw cause
                throw UnknownHostException("DoH 未返回 $hostname 的地址").apply {
                    if (cause != null) initCause(cause)
                }
            }
            val ttlSeconds = records.minOf { it.ttlSeconds }.coerceIn(20L, 24 * 60 * 60L)
            val addresses = records.map { it.address }
            val expiresAt = nowMillis() + ttlSeconds * 1000L
            targetCache[key] = CachedAddress(addresses, expiresAt)
            cacheStore?.put(
                key,
                DohCacheEntry(
                    ips = addresses.mapNotNull { it.hostAddress },
                    expiresAtMillis = expiresAt,
                ),
            )
            addresses
        }
    }

    private fun scheduleBackgroundRefresh(
        hostname: String,
        key: String,
        targetCache: ConcurrentHashMap<String, CachedAddress>,
    ) {
        if (closed || !refreshingHosts.add(key)) return
        Thread {
            try {
                if (!closed && cache === targetCache) {
                    runCatching { resolveAndCache(hostname, key, targetCache) }
                }
            } finally {
                refreshingHosts.remove(key)
            }
        }.apply {
            isDaemon = true
            name = "doh-swr-$key"
        }.start()
    }

    private fun preloadPersistentCache() {
        val persisted = cacheStore?.loadAll().orEmpty()
        if (persisted.isEmpty()) return
        val now = nowMillis()
        for ((host, entry) in persisted) {
            if (now - entry.expiresAtMillis > DohStaleWhileRevalidateMaxMillis) continue
            val addresses = entry.ips.mapNotNull { ip ->
                runCatching { InetAddress.getByName(ip) }.getOrNull()
                    ?.takeIf { preferIpv6 || it is Inet4Address }
            }
            if (addresses.isNotEmpty()) {
                cache[host.lowercase()] = CachedAddress(addresses, entry.expiresAtMillis)
            }
        }
    }

    fun clearCache() {
        cache = ConcurrentHashMap()
        refreshingHosts.clear()
    }

    fun close() {
        closed = true
        refreshingHosts.clear()
        client.dispatcher.cancelAll()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    private fun resolve(hostname: String, type: Int, targetServer: DohServer = server): List<DohDnsRecord> {
        val query = createQuery(hostname, type)
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(query)
        val endpoint = targetServer.endpointUrl.toHttpUrlOrNull()
            ?: throw UnknownHostException("DoH 地址无效")
        val request = Request.Builder()
            .url(endpoint.newBuilder().addQueryParameter("dns", encoded).build())
            .header("Accept", "application/dns-message")
            .header("User-Agent", "Kujira-Manga-DoH")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw UnknownHostException("DoH 服务返回 HTTP ${response.code}")
            }
            val bytes = response.body.bytes()
            return DohPacketParser.parse(bytes, type)
        }
    }

    private fun createQuery(hostname: String, type: Int): ByteArray {
        val labels = hostname.trimEnd('.').split('.')
        if (labels.isEmpty() || labels.any { it.isBlank() || it.length > 63 }) {
            throw UnknownHostException("域名格式无效：$hostname")
        }
        return ByteArrayOutputStream().apply {
            val id = random.nextInt(0x10000)
            writeU16(id)
            writeU16(0x0100) // Recursion desired.
            writeU16(1)
            writeU16(0)
            writeU16(0)
            writeU16(0)
            labels.forEach { label ->
                val bytes = label.toByteArray(Charsets.US_ASCII)
                write(bytes.size)
                write(bytes)
            }
            write(0)
            writeU16(type)
            writeU16(DohPacketParser.CLASS_IN)
        }.toByteArray()
    }

    private fun ByteArrayOutputStream.writeU16(value: Int) {
        write((value shr 8) and 0xff)
        write(value and 0xff)
    }

}

private fun com.par9uet.jm.storage.DohSettingsState.toDohServer(): DohServer = resolveDohServer(
    selectedId = serverId,
    customName = customServerName,
    customUrl = customServerUrl,
)

internal fun com.par9uet.jm.storage.DohSettingsState.resolverKey(sessionEnabled: Boolean): String = listOf(
    enabled,
    sessionEnabled,
    serverId,
    customServerName,
    customServerUrl,
    useDeviceCertificates,
    preferIpv6,
).joinToString("|")

private fun String.isIpLiteral(): Boolean =
    matches(Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}$")) || contains(':')
