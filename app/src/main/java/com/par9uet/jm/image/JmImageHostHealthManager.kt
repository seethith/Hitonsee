package com.par9uet.jm.image

import android.content.Context
import android.os.SystemClock
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.Dispatcher
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal data class JmImageHostSnapshot(
    val hosts: List<String>,
    val preferredHost: String?,
    val latencyMillis: Map<String, Long>,
    val probeTimestamps: Map<String, Long>,
    val failedHosts: Set<String>,
    val probeOutcomes: Map<String, JmImageProbeOutcome>,
    val probeSources: Map<String, JmImageProbeSource>,
    val recentReaderSuccessMillis: Map<String, Long>,
)

internal data class JmImageHostLatency(
    val latencyMillis: Long,
    val probedAtMillis: Long,
)

internal data class JmImageHostPersistence(
    val preferredHost: String?,
    val latencies: Map<String, JmImageHostLatency>,
)

internal interface JmImageHostHealth {
    val preferredHost: StateFlow<String?>
    val networkGeneration: StateFlow<Long>
    fun registerHost(rawHost: String?): Boolean
    fun containsHost(rawHost: String?): Boolean
    fun isHostCooling(rawHost: String?): Boolean
    fun preferredLatencyMillis(): Long?
    fun hostLatencyMillis(rawHost: String?): Long? = null
    fun recentReaderBodyMillis(rawHost: String?): Long?
    fun orderedHosts(originHost: String? = null): List<String>
    /** TTFB and, for validated reader pages, a body transfer sample. */
    fun recordLatencySample(rawHost: String?, ttfbMillis: Long, bodyMillis: Long? = null, bytes: Long? = null)
    fun recordReaderImage(url: HttpUrl)

    /** 资源加载成功（如封面）：清除失败/冷却状态，但不注入延迟样本。返回是否发生恢复。 */
    fun recordHealthy(rawHost: String?): Boolean

    /** 主机/网络级失败：标记失败时间，进入冷却。 */
    fun recordHostFailure(rawHost: String?)
}

/** Pure, process-wide ranking state shared by Reader and cover routing. */
internal class JmImageHostHealthStore(
    knownHosts: List<String> = JM_IMAGE_HOSTS,
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val cooldownMillis: Long = JM_IMAGE_HOST_COOLDOWN_MILLIS,
    private val maxHosts: Int = MAX_JM_IMAGE_HOST_COUNT,
) : JmImageHostHealth {
    private data class HostState(
        var latencyMillis: Long? = null,
        var probeLatencyMillis: Long? = null,
        var estimatedBodyMillis: Long? = null,
        var lastBodySampleAtMillis: Long? = null,
        var lastLatencySampleAtMillis: Long = 0L,
        var lastReaderSuccessAtMillis: Long? = null,
        var probedAtMillis: Long = 0L,
        var failedAtMillis: Long = 0L,
        var probeOutcome: JmImageProbeOutcome? = null,
        var probeSource: JmImageProbeSource? = null,
    )

    private class RecentImage(val url: HttpUrl, val validatedAtMillis: Long)

    private val staticHosts = knownHosts.mapNotNull(::normalizeJmImageHost).distinct()
    private val configuredHosts = LinkedHashSet<String>()
    private val hostStates = mutableMapOf<String, HostState>()
    private var recentImage: RecentImage? = null
    private var sampleVersion = 0L
    private val _preferredHost = MutableStateFlow<String?>(null)
    private val _networkGeneration = MutableStateFlow(0L)

    override val preferredHost: StateFlow<String?> = _preferredHost.asStateFlow()
    override val networkGeneration: StateFlow<Long> = _networkGeneration.asStateFlow()

    @Synchronized
    override fun registerHost(rawHost: String?): Boolean {
        val host = normalizeJmImageHost(rawHost) ?: return false
        registerDynamicJmImageHost(host)
        if (host in staticHosts || host in configuredHosts) return false
        if (allHostsLocked().size >= maxHosts.coerceAtLeast(1)) return false
        configuredHosts += host
        hostStates.putIfAbsent(host, HostState())
        return true
    }

    @Synchronized
    fun restore(persistence: JmImageHostPersistence) {
        persistence.latencies.forEach { (rawHost, saved) ->
            val host = normalizeJmImageHost(rawHost) ?: return@forEach
            if (saved.latencyMillis !in 1..MAX_JM_IMAGE_HOST_LATENCY_MILLIS) return@forEach
            registerHost(host)
            if (host !in allHostsLocked()) return@forEach
            hostStates.getOrPut(host) { HostState() }.apply {
                probeLatencyMillis = saved.latencyMillis
                lastLatencySampleAtMillis = saved.probedAtMillis.coerceAtLeast(0L)
            }
        }
        _preferredHost.value = normalizeJmImageHost(persistence.preferredHost)
            ?.also { registerHost(it) }
            ?.takeIf { it in allHostsLocked() }
    }

    @Synchronized
    override fun orderedHosts(originHost: String?): List<String> {
        val origin = normalizeJmImageHost(originHost)
        val hosts = buildList {
            addAll(allHostsLocked())
            origin?.let(::add)
        }.distinct()
        val now = clockMillis()
        return orderJmImageHosts(
            candidates = hosts,
            originHost = origin,
            preferredHost = _preferredHost.value,
            latencyMillis = hosts.associateWith { hostStates[it]?.estimatedPageMillis() },
            failedAtMillis = hosts.associateWith { hostStates[it]?.failedAtMillis ?: 0L },
            nowMillis = now,
            cooldownMillis = cooldownMillis,
        )
    }

    @Synchronized
    override fun recordLatencySample(rawHost: String?, ttfbMillis: Long, bodyMillis: Long?, bytes: Long?) {
        val host = normalizeJmImageHost(rawHost) ?: return
        if (host !in allHostsLocked()) return
        val now = clockMillis()
        hostStates.getOrPut(host) { HostState() }.apply {
            failedAtMillis = 0L
            latencyMillis = jmImageHostDecayedEwma(
                previous = latencyMillis,
                lastSampleAtMillis = lastLatencySampleAtMillis,
                current = ttfbMillis.coerceAtLeast(1L),
                nowMillis = now,
            )
            if (bodyMillis != null && bytes != null && bodyMillis >= 8L && bytes >= MIN_TRANSFER_SAMPLE_BYTES) {
                val referenceMillis = (bodyMillis * JM_IMAGE_BODY_REFERENCE_BYTES / bytes)
                    .coerceIn(1L, MAX_REFERENCE_BODY_MILLIS)
                estimatedBodyMillis = jmImageHostDecayedEwma(
                    previous = estimatedBodyMillis,
                    lastSampleAtMillis = lastBodySampleAtMillis ?: 0L,
                    current = referenceMillis,
                    nowMillis = now,
                )
                lastBodySampleAtMillis = now
            }
            lastLatencySampleAtMillis = now
        }
        _preferredHost.value = fastestHealthyHostLocked()
    }

    @Synchronized
    override fun recordReaderImage(url: HttpUrl) {
        val host = normalizeJmImageHost(url.toString()) ?: return
        if (host !in allHostsLocked()) return
        val now = clockMillis()
        hostStates.getOrPut(host) { HostState() }.lastReaderSuccessAtMillis = now
        recordHealthy(host)
        readerImageProbeSample(url)?.let { sample ->
            if (recentImage?.url != sample) sampleVersion++
            recentImage = RecentImage(sample, now)
        }
    }

    @Synchronized
    fun probeTarget(): JmImageProbeTarget {
        val now = clockMillis()
        val sample = recentImage?.takeIf { now - it.validatedAtMillis in 0..RECENT_READER_IMAGE_MILLIS }
        if (sample == null && recentImage != null) sampleVersion++
        recentImage = sample
        return JmImageProbeTarget(sample?.url, sampleVersion)
    }

    @Synchronized
    override fun recordHealthy(rawHost: String?): Boolean {
        val host = normalizeJmImageHost(rawHost) ?: return false
        if (host !in allHostsLocked()) return false
        val state = hostStates.getOrPut(host) { HostState() }
        val wasCooling = state.failedAtMillis != 0L
        if (!wasCooling && _preferredHost.value != null) return false
        // 只清除失败/冷却状态；保留既有延迟测量，不注入伪延迟样本
        state.failedAtMillis = 0L
        val previousPreferredHost = _preferredHost.value
        _preferredHost.value = fastestHealthyHostLocked()
        return wasCooling || previousPreferredHost != _preferredHost.value
    }

    @Synchronized
    override fun recordHostFailure(rawHost: String?) {
        val host = normalizeJmImageHost(rawHost) ?: return
        if (host !in allHostsLocked()) return
        hostStates.getOrPut(host) { HostState() }.failedAtMillis = clockMillis()
        if (_preferredHost.value == host) {
            _preferredHost.value = fastestHealthyHostLocked()
        }
    }

    @Synchronized
    fun recordProbe(
        host: String,
        result: JmImageProbeResult,
        generation: Long,
        source: JmImageProbeSource = JmImageProbeSource.PUBLIC_COVER,
    ) {
        if (generation != _networkGeneration.value) return
        if (host !in allHostsLocked()) return
        val state = hostStates.getOrPut(host) { HostState() }.apply {
            probedAtMillis = clockMillis()
            probeOutcome = result.outcome
            probeSource = source
        }
        when (result.outcome) {
            JmImageProbeOutcome.IMAGE -> result.ttfbMillis?.let { latency ->
                state.failedAtMillis = 0L
                state.probeLatencyMillis = jmImageHostLatencyEwma(state.probeLatencyMillis, latency)
                if (state.latencyMillis == null) state.lastLatencySampleAtMillis = clockMillis()
                _preferredHost.value = fastestHealthyHostLocked()
            }
            JmImageProbeOutcome.HOST_FAILURE -> recordHostFailure(host)
            JmImageProbeOutcome.INVALID_CONTENT,
            JmImageProbeOutcome.RANGE_UNSUPPORTED,
            JmImageProbeOutcome.RESOURCE_UNAVAILABLE,
            -> Unit
        }
    }

    @Synchronized
    fun onNetworkChanged() {
        hostStates.values.forEach { state ->
            state.latencyMillis = null
            state.probeLatencyMillis = null
            state.estimatedBodyMillis = null
            state.lastBodySampleAtMillis = null
            state.lastLatencySampleAtMillis = 0L
            state.lastReaderSuccessAtMillis = null
            state.probedAtMillis = 0L
            state.failedAtMillis = 0L
            state.probeOutcome = null
            state.probeSource = null
        }
        _preferredHost.value = null
        _networkGeneration.value += 1L
    }

    @Synchronized
    override fun containsHost(rawHost: String?): Boolean {
        val host = normalizeJmImageHost(rawHost) ?: return false
        return host in allHostsLocked()
    }

    @Synchronized
    override fun isHostCooling(rawHost: String?): Boolean {
        val host = normalizeJmImageHost(rawHost) ?: return false
        val failedAt = hostStates[host]?.failedAtMillis ?: return false
        return failedAt > 0L && clockMillis() - failedAt in 0 until cooldownMillis
    }

    @Synchronized
    fun hosts(): List<String> = allHostsLocked()

    @Synchronized
    override fun preferredLatencyMillis(): Long? =
        _preferredHost.value?.let { hostStates[it]?.observedLatencyMillis() }

    @Synchronized
    override fun hostLatencyMillis(rawHost: String?): Long? {
        val host = normalizeJmImageHost(rawHost) ?: return null
        return hostStates[host]?.observedLatencyMillis()
    }

    @Synchronized
    override fun recentReaderBodyMillis(rawHost: String?): Long? {
        val host = normalizeJmImageHost(rawHost) ?: return null
        val state = hostStates[host] ?: return null
        val sampledAt = state.lastBodySampleAtMillis ?: return null
        return state.estimatedBodyMillis.takeIf { clockMillis() - sampledAt in 0..RECENT_READER_IMAGE_MILLIS }
    }

    @Synchronized
    fun snapshot(): JmImageHostSnapshot {
        val now = clockMillis()
        val hosts = allHostsLocked()
        return JmImageHostSnapshot(
            hosts = hosts,
            preferredHost = _preferredHost.value,
            latencyMillis = hosts.mapNotNull { host ->
                hostStates[host]?.observedLatencyMillis()?.let { host to it }
            }.toMap(),
            probeTimestamps = hosts.mapNotNull { host ->
                hostStates[host]?.probedAtMillis?.takeIf { it > 0L }?.let { host to it }
            }.toMap(),
            failedHosts = hosts.filter { host ->
                val failedAt = hostStates[host]?.failedAtMillis ?: 0L
                failedAt > 0L && now - failedAt in 0 until cooldownMillis
            }.toSet(),
            probeOutcomes = hosts.mapNotNull { host ->
                hostStates[host]?.probeOutcome?.let { host to it }
            }.toMap(),
            probeSources = hosts.mapNotNull { host ->
                hostStates[host]?.probeSource?.let { host to it }
            }.toMap(),
            recentReaderSuccessMillis = hosts.mapNotNull { host ->
                hostStates[host]?.lastReaderSuccessAtMillis
                    ?.takeIf { now - it in 0..RECENT_READER_IMAGE_MILLIS }
                    ?.let { host to it }
            }.toMap(),
        )
    }

    @Synchronized
    fun persistence(): JmImageHostPersistence = JmImageHostPersistence(
        preferredHost = _preferredHost.value,
        latencies = allHostsLocked().mapNotNull { host ->
            val state = hostStates[host] ?: return@mapNotNull null
            state.observedLatencyMillis()?.let { latency ->
                host to JmImageHostLatency(latency, state.lastLatencySampleAtMillis)
            }
        }.toMap(),
    )

    private fun allHostsLocked(): List<String> = (staticHosts + configuredHosts)
        .distinct()
        .take(maxHosts.coerceAtLeast(1))

    private fun HostState.observedLatencyMillis(): Long? = latencyMillis ?: probeLatencyMillis

    private fun HostState.estimatedPageMillis(): Long? = observedLatencyMillis()?.let { ttfb ->
        ttfb + (estimatedBodyMillis ?: DEFAULT_REFERENCE_BODY_MILLIS)
    }

    private fun fastestHealthyHostLocked(): String? {
        val hosts = allHostsLocked()
        return selectJmPreferredHost(
            candidates = hosts,
            latencyMillis = hosts.associateWith { hostStates[it]?.estimatedPageMillis() },
            failedAtMillis = hosts.associateWith { hostStates[it]?.failedAtMillis ?: 0L },
            nowMillis = clockMillis(),
            cooldownMillis = cooldownMillis,
        )
    }

    private companion object {
        const val MIN_TRANSFER_SAMPLE_BYTES = 64L * 1_024
        const val DEFAULT_REFERENCE_BODY_MILLIS = 200L
        const val MAX_REFERENCE_BODY_MILLIS = 3_000L
        const val RECENT_READER_IMAGE_MILLIS = 10L * 60_000L
    }
}

/** One application-level probe, persistence, and network-change controller. */
internal class JmImageHostHealthManager(
    context: Context,
    private val scope: CoroutineScope,
    configuredHostFlow: Flow<String>,
    // Prefer the DI-provided shared DoH / no-cookie client (see AppModule inventory).
    // The bare default exists only for JVM tests that never touch the network.
    baseHttpClient: OkHttpClient = OkHttpClient.Builder().build(),
    private val store: JmImageHostHealthStore = JmImageHostHealthStore(),
) : JmImageHostHealth {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    // Share DNS and the pool. The base client's debug logger prints URLs, so no interceptors
    // or HTTP cache are inherited when a recent reader path may be probed.
    private val probeClient = baseHttpClient.newBuilder()
        .apply {
            interceptors().clear()
            networkInterceptors().clear()
        }
        .cookieJar(CookieJar.NO_COOKIES)
        .dispatcher(Dispatcher())
        .cache(null)
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .callTimeout(4, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()
    private val probeMutex = Mutex()
    private var lastProbe: CompletedProbe? = null
    private val refreshInFlight = AtomicBoolean(false)
    private val refreshRequested = AtomicBoolean(false)
    private val persistInFlight = AtomicBoolean(false)
    private val persistRequested = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    override val preferredHost: StateFlow<String?> = store.preferredHost
    override val networkGeneration: StateFlow<Long> = store.networkGeneration

    init {
        store.restore(readPersistence())
        scope.launch(Dispatchers.IO) {
            configuredHostFlow.collectLatest { rawHost ->
                if (store.registerHost(rawHost)) scheduleRefresh()
            }
        }
        scheduleRefresh()
    }

    override fun orderedHosts(originHost: String?): List<String> = store.orderedHosts(originHost)

    override fun containsHost(rawHost: String?): Boolean = store.containsHost(rawHost)

    override fun isHostCooling(rawHost: String?): Boolean = store.isHostCooling(rawHost)

    override fun preferredLatencyMillis(): Long? = store.preferredLatencyMillis()

    override fun hostLatencyMillis(rawHost: String?): Long? = store.hostLatencyMillis(rawHost)

    override fun recentReaderBodyMillis(rawHost: String?): Long? = store.recentReaderBodyMillis(rawHost)

    fun snapshot(): JmImageHostSnapshot = store.snapshot()

    suspend fun probeNow(): JmImageHostSnapshot = probeMutex.withLock {
        val generation = networkGeneration.value
        JM_IMAGE_HOSTS.forEach(store::registerHost)
        val hosts = store.hosts()
        val target = store.probeTarget()
        val previous = lastProbe
        if (
            previous == null || previous.generation != generation || previous.hosts != hosts ||
            previous.sampleVersion != target.sampleVersion ||
            SystemClock.elapsedRealtime() - previous.completedAtMillis >= DUPLICATE_PROBE_WINDOW_MILLIS
        ) {
            refreshProbes(generation, hosts, target)
            lastProbe = CompletedProbe(generation, hosts, target.sampleVersion, SystemClock.elapsedRealtime())
        }
        store.snapshot()
    }

    override fun registerHost(rawHost: String?): Boolean {
        val added = store.registerHost(rawHost)
        if (added) scheduleRefresh()
        return added
    }

    override fun recordLatencySample(rawHost: String?, ttfbMillis: Long, bodyMillis: Long?, bytes: Long?) {
        store.recordLatencySample(rawHost, ttfbMillis, bodyMillis, bytes)
        schedulePersistence()
    }

    override fun recordReaderImage(url: HttpUrl) {
        store.recordReaderImage(url)
    }

    override fun recordHealthy(rawHost: String?): Boolean {
        val changed = store.recordHealthy(rawHost)
        if (changed) schedulePersistence()
        return changed
    }

    override fun recordHostFailure(rawHost: String?) {
        store.recordHostFailure(rawHost)
        schedulePersistence()
    }

    fun onNetworkChanged() {
        if (closed.get()) return
        store.onNetworkChanged()
        probeClient.dispatcher.cancelAll()
        persistNow()
        scheduleRefresh()
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        probeClient.dispatcher.cancelAll()
    }

    private fun scheduleRefresh() {
        if (closed.get()) return
        refreshRequested.set(true)
        if (!refreshInFlight.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            try {
                do {
                    refreshRequested.set(false)
                    probeNow()
                } while (refreshRequested.get() && !closed.get())
            } finally {
                refreshInFlight.set(false)
                if (refreshRequested.get() && !closed.get()) scheduleRefresh()
            }
        }
    }

    private suspend fun refreshProbes(
        generation: Long,
        hosts: List<String>,
        target: JmImageProbeTarget,
    ) = coroutineScope {
        if (closed.get()) return@coroutineScope
        val limiter = Semaphore(PROBE_CONCURRENCY)
        hosts.map { host ->
            async(Dispatchers.IO) {
                limiter.withPermit {
                    if (closed.get() || networkGeneration.value != generation) return@withPermit
                    val result = probeJmImage(probeClient, target.forHost(host))
                    if (!closed.get()) store.recordProbe(host, result, generation, target.source)
                }
            }
        }.awaitAll()
        persistNow()
    }

    private data class CompletedProbe(
        val generation: Long,
        val hosts: List<String>,
        val sampleVersion: Long,
        val completedAtMillis: Long,
    )

    private fun schedulePersistence() {
        if (closed.get()) return
        persistRequested.set(true)
        if (!persistInFlight.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            try {
                do {
                    persistRequested.set(false)
                    delay(PERSISTENCE_DEBOUNCE_MILLIS)
                    persistNow()
                } while (persistRequested.get() && !closed.get())
            } finally {
                persistInFlight.set(false)
                if (persistRequested.get() && !closed.get()) schedulePersistence()
            }
        }
    }

    private fun readPersistence(): JmImageHostPersistence {
        val latencies = preferences.getString(LATENCY_KEY, null)
            .orEmpty()
            .lineSequence()
            .mapNotNull { line ->
                val parts = line.split('|', limit = 3)
                val host = normalizeJmImageHost(parts.getOrNull(0)) ?: return@mapNotNull null
                val latency = parts.getOrNull(1)?.toLongOrNull()
                    ?.takeIf { it in 1..MAX_JM_IMAGE_HOST_LATENCY_MILLIS }
                    ?: return@mapNotNull null
                val probedAt = parts.getOrNull(2)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                host to JmImageHostLatency(latency, probedAt)
            }
            .toMap()
        return JmImageHostPersistence(
            preferredHost = preferences.getString(PREFERRED_HOST_KEY, null),
            latencies = latencies,
        )
    }

    private fun persistNow() {
        val persistence = store.persistence()
        val serialized = persistence.latencies.entries.joinToString("\n") { (host, value) ->
            "$host|${value.latencyMillis}|${value.probedAtMillis}"
        }.take(MAX_PREFERENCE_LENGTH)
        preferences.edit {
            putString(PREFERRED_HOST_KEY, persistence.preferredHost)
            putString(LATENCY_KEY, serialized)
        }
    }

    private companion object {
        private const val PREFERENCES_NAME = "reader_image_hosts"
        private const val PREFERRED_HOST_KEY = "preferred_host"
        private const val LATENCY_KEY = "latencies"
        private const val DUPLICATE_PROBE_WINDOW_MILLIS = 2_000L
        private const val PROBE_CONCURRENCY = 3
        private const val MAX_PREFERENCE_LENGTH = 4_096
        private const val PERSISTENCE_DEBOUNCE_MILLIS = 500L
    }
}

internal const val JM_IMAGE_HOST_COOLDOWN_MILLIS = 30_000L
internal const val MAX_JM_IMAGE_HOST_COUNT = 18
internal const val MAX_JM_IMAGE_HOST_LATENCY_MILLIS = 120_000L
/** Reference body size behind recent reader throughput estimates. */
internal const val JM_IMAGE_BODY_REFERENCE_BYTES = 256L * 1_024L

internal fun orderJmImageHosts(
    candidates: List<String>,
    originHost: String?,
    preferredHost: String?,
    latencyMillis: Map<String, Long?>,
    failedAtMillis: Map<String, Long>,
    nowMillis: Long,
    cooldownMillis: Long,
): List<String> = candidates.distinct().sortedWith(
    compareBy<String>(
        { host ->
            val failedAt = failedAtMillis[host] ?: 0L
            if (failedAt > 0L && nowMillis - failedAt in 0 until cooldownMillis) 1 else 0
        },
        { host -> if (host == preferredHost) 0 else 1 },
        { host -> latencyMillis[host] ?: Long.MAX_VALUE },
        { host -> if (host == originHost) 0 else 1 },
    ),
)

internal fun jmImageHostLatencyEwma(previous: Long?, current: Long): Long =
    if (previous == null) current else (previous + current) / 2L

private const val JM_IMAGE_EWMA_TAU_MS = 60_000.0

/** Time-decayed EWMA so recent reader throughput outweighs stale latency samples. */
internal fun jmImageHostDecayedEwma(
    previous: Long?,
    lastSampleAtMillis: Long,
    current: Long,
    nowMillis: Long,
): Long {
    if (previous == null || lastSampleAtMillis <= 0L) return current
    val dt = (nowMillis - lastSampleAtMillis).coerceAtLeast(0L).toDouble()
    if (dt == 0.0) return jmImageHostLatencyEwma(previous, current)
    val weight = kotlin.math.exp(-dt / JM_IMAGE_EWMA_TAU_MS)
    return (previous * weight + current * (1.0 - weight)).toLong().coerceAtLeast(1L)
}

internal fun selectJmPreferredHost(
    candidates: Collection<String>,
    latencyMillis: Map<String, Long?>,
    failedAtMillis: Map<String, Long>,
    nowMillis: Long,
    cooldownMillis: Long,
): String? = candidates
    .asSequence()
    .filter { host ->
        val failedAt = failedAtMillis[host] ?: 0L
        failedAt <= 0L || nowMillis - failedAt !in 0 until cooldownMillis
    }
    .mapNotNull { host -> latencyMillis[host]?.let { host to it } }
    .minByOrNull { it.second }
    ?.first
