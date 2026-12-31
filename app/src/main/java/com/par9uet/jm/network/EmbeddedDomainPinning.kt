package com.par9uet.jm.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class EmbeddedApiFailureKind(val label: String) {
    DNS("DNS"), TLS("TLS"), TIMEOUT("超时"), TRANSPORT("传输"),
    HTTP("HTTP"), BUSINESS("业务"), RESPONSE("响应解析"), EMPTY_IMAGES("空图片列表"),
    ENDPOINT("线路接口暂不可用"),
    COOLDOWN("线路正在冷却，请稍后重试"),
    NO_ROUTE("暂无可用线路"),
}

internal data class EmbeddedApiFailure(
    val kind: EmbeddedApiFailureKind,
    val code: Int? = null,
    val retryable: Boolean = false,
    val retryAfterMillis: Long? = null,
) {
    fun description(): String = when (kind) {
        EmbeddedApiFailureKind.ENDPOINT -> code?.let { "${kind.label}（HTTP $it）" } ?: kind.label
        else -> listOfNotNull(kind.label, code).joinToString(" ")
    }
}

internal enum class EmbeddedApiEndpoint(val path: String) {
    LOGIN("/login"), FAVORITES("/favorite"), COMMENTS("/forum"), ALBUM("/album"),
    TRACKING("/album_sertracking"), CHAPTER("/chapter"), SETTINGS("/setting");

    companion object {
        fun forPath(path: String): EmbeddedApiEndpoint? = entries.firstOrNull { it.path == path }
    }
}

internal data class EmbeddedApiEndpointFailure(
    val failure: EmbeddedApiFailure,
    val retryAfter: Long,
    val failedAt: Long,
)

internal data class EmbeddedApiLine(
    val host: String,
    val latencyMs: Long? = null,
    val lastSuccessAt: Long? = null,
    val failures: Int = 0,
    val retryAfter: Long = 0L,
    val failedAt: Long = 0L,
    val lastFailure: EmbeddedApiFailure? = null,
    val endpointFailures: Map<EmbeddedApiEndpoint, EmbeddedApiEndpointFailure> = emptyMap(),
    /** Peak EWMA decayed latency in ms (Finagle/Linkerd model). */
    val peakEwmaMs: Double? = null,
    val lastSampleAt: Long = 0L,
    /** Decayed recent error rate in [0.0, 1.0]. */
    val errorEwma: Double = 0.0,
    val inflight: Int = 0,
)

internal class EmbeddedCooldownProbe(
    val host: String,
    private val release: (EmbeddedCooldownProbe) -> Unit,
) : AutoCloseable {
    override fun close() = release(this)
}

internal data class EmbeddedApiRoutes(
    val currentHost: String? = null,
    val preferredHost: String? = null,
    val manualHost: String? = null,
    val lines: List<EmbeddedApiLine> = emptyList(),
)

/** Route policy layered over the SDK's complete, dynamically discovered domain list. */
internal class EmbeddedDomainPinning(
    savedHost: String?,
    manualHost: String?,
    private val saveHost: (String) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lines = linkedMapOf<String, EmbeddedApiLine>()
    private val endpointPreferred = mutableMapOf<EmbeddedApiEndpoint, String>()
    private val activeRechecks = mutableMapOf<EmbeddedApiEndpoint, EmbeddedCooldownProbe>()
    private val lastRecheckAt = mutableMapOf<EmbeddedApiEndpoint, Long>()
    private var preferred = savedHost
    private var manual = manualHost
    private var current: String? = null
    private var generation = 0L
    private var freshFavoriteSession: Pair<String, Long>? = null
    private val _state = MutableStateFlow(EmbeddedApiRoutes())
    val state = _state.asStateFlow()

    @Synchronized
    fun updateCandidates(hosts: List<String>) {
        // The SDK replaces its CopyOnWriteArrayList by clearing and repopulating it.
        // Keep the last valid list during that short empty window.
        val clean = hosts.mapNotNull(::normalizeEmbeddedApiHost).distinct()
        if (clean.isEmpty() || lines.keys.toList() == clean) return
        val old = lines.toMap()
        lines.clear()
        clean.forEach { host -> lines[host] = old[host] ?: EmbeddedApiLine(host) }
        endpointPreferred.values.removeAll { it !in lines }
        freshFavoriteSession = freshFavoriteSession?.takeIf { it.first in lines }
        if (current !in lines) current = null
        publish()
    }

    @Synchronized
    fun candidates(
        excluding: Set<String> = emptySet(),
        endpoint: EmbeddedApiEndpoint? = null,
        includeGlobalCooldown: Boolean = false,
    ): List<String> {
        val available = lines.values.filter { it.host !in excluding }
        val time = now()
        val ready = available.filter {
            (it.retryAfter <= time || (includeGlobalCooldown && !it.hasServerHold(time))) &&
                (endpoint?.let(it.endpointFailures::get)?.retryAfter ?: 0L) <= time
        }
        val bestReadyCost = ready
            .filter { it.lastSuccessAt != null }
            .minOfOrNull { it.peakEwmaCost(time) }
        val preferredForEndpoint = endpoint?.let(endpointPreferred::get)?.takeIf { host ->
            val line = lines[host] ?: return@takeIf false
            if (bestReadyCost == null) true
            else {
                val cost = line.peakEwmaCost(time)
                cost <= (bestReadyCost * 2.0).coerceAtLeast(bestReadyCost + 500.0)
            }
        }
        return ready.sortedWith(
            compareByDescending<EmbeddedApiLine> { it.host == manual }
                .thenByDescending { preferredForEndpoint != null && it.host == preferredForEndpoint }
                .thenByDescending { it.lastSuccessAt != null && it.failures == 0 }
                .thenBy { line ->
                    val rawCost = line.peakEwmaCost(time)
                    if (line.host == preferred) (rawCost - PEAK_EWMA_PREFERRED_HYSTERESIS_MS).coerceAtLeast(0.0) else rawCost
                }
                .thenByDescending { it.host == preferred },
        ).map { it.host }
    }

    /** Tracks active in-flight requests per host so Peak EWMA naturally spreads concurrent load. */
    @Synchronized
    fun onRequestStarted(host: String, expectedGeneration: Long) {
        if (expectedGeneration != generation) return
        val old = lines[host] ?: return
        lines[host] = old.copy(inflight = old.inflight + 1)
    }

    @Synchronized
    fun onRequestFinished(host: String, expectedGeneration: Long) {
        if (expectedGeneration != generation) return
        val old = lines[host] ?: return
        if (old.inflight > 0) lines[host] = old.copy(inflight = old.inflight - 1)
    }

    /** True once at least one route has produced a verified API response in the current network epoch. */
    @Synchronized
    fun hasVerifiedRoute(): Boolean = lines.values.any { it.lastSuccessAt != null && it.lastFailure == null }

    @Synchronized
    fun allowConnection(host: String): Boolean = host in lines

    @Synchronized
    fun noteSessionActivated(host: String?) {
        freshFavoriteSession = host?.takeIf { it in lines }?.let { it to now() }
    }

    /** A safe read may test a cooled route when no normal route is available in its scope. */
    @Synchronized
    fun acquireCooldownProbe(
        endpoint: EmbeddedApiEndpoint,
        allowedHosts: Set<String>? = null,
        bypassDelay: Boolean = false,
    ): EmbeddedCooldownProbe? {
        if (endpoint !in recheckEndpoints || endpoint in activeRechecks || activeRechecks.size >= MAX_ACTIVE_RECHECKS) return null
        val time = now()
        val relevant = lines.values.filter { allowedHosts == null || it.host in allowedHosts }
        if (relevant.any { it.cooldownUntil(endpoint) <= time }) return null
        val freshHost = if (endpoint == EmbeddedApiEndpoint.FAVORITES) {
            freshFavoriteSession?.takeIf { (_, at) -> time - at < RECHECK_DELAY_MS }?.first
        } else null
        val throttled = !bypassDelay && lastRecheckAt[endpoint]?.let { time - it < RECHECK_DELAY_MS } == true
        val line = relevant.asSequence()
            .filterNot { it.hasServerHold(time) || it.endpointFailures[endpoint]?.hasServerHold(time) == true }
            .filter { bypassDelay || it.host == freshHost || (!throttled && time - it.latestCoolingFailure(endpoint, time) >= RECHECK_DELAY_MS) }
            .minWithOrNull(compareByDescending<EmbeddedApiLine> { it.host == freshHost }
                .thenBy { it.cooldownUntil(endpoint) }
                .thenByDescending { it.host == manual }
                .thenByDescending { it.host == endpointPreferred[endpoint] }
                .thenBy { it.latencyMs ?: Long.MAX_VALUE }) ?: return null
        lastRecheckAt[endpoint] = time
        if (line.host == freshHost) freshFavoriteSession = null
        return EmbeddedCooldownProbe(line.host) { lease -> synchronized(this) {
            if (activeRechecks[endpoint] === lease) activeRechecks.remove(endpoint)
        } }.also { activeRechecks[endpoint] = it }
    }

    @Synchronized
    fun unavailableFailure(endpoint: EmbeddedApiEndpoint?, allowedHosts: Set<String>? = null): EmbeddedApiFailure {
        val time = now()
        val cooling = lines.values.any { (allowedHosts == null || it.host in allowedHosts) && it.cooldownUntil(endpoint) > time }
        return EmbeddedApiFailure(if (cooling) EmbeddedApiFailureKind.COOLDOWN else EmbeddedApiFailureKind.NO_ROUTE)
    }

    @Synchronized
    fun selectManually(host: String?): Boolean {
        if (host != null && host !in lines) return false
        manual = host
        if (host != null) {
            val time = now()
            lines[host]?.let { line -> lines[host] = line.copy(
                retryAfter = line.retryAfter.takeIf { line.hasServerHold(time) } ?: 0L,
                endpointFailures = line.endpointFailures.filterValues { it.hasServerHold(time) },
            ) }
        }
        publish()
        return true
    }

    @Synchronized
    fun currentGeneration(): Long = generation

    @Synchronized
    fun resetNetwork() {
        generation++
        current = null
        endpointPreferred.clear()
        activeRechecks.clear()
        lastRecheckAt.clear()
        freshFavoriteSession = null
        lines.replaceAll { host, _ -> EmbeddedApiLine(host) }
        publish()
    }

    @Synchronized
    fun attempted(host: String, expectedGeneration: Long) {
        if (expectedGeneration != generation || host !in lines || current == host) return
        current = host
        publish()
    }

    @Synchronized
    fun record(
        host: String,
        expectedGeneration: Long,
        latencyMs: Long,
        failure: EmbeddedApiFailure?,
        probe: Boolean = false,
        endpoint: EmbeddedApiEndpoint? = null,
    ) {
        if (expectedGeneration != generation) return
        val old = lines[host] ?: return
        val time = now()
        val globalHold = old.hasServerHold(time)
        val endpointHold = endpoint?.let(old.endpointFailures::get)?.takeIf { it.hasServerHold(time) }
        if (failure == null) {
            val decayedLatency = updatePeakEwma(old.peakEwmaMs, old.lastSampleAt, latencyMs.coerceAtLeast(1L).toDouble(), time)
            val decayedError = decayEwma(old.errorEwma, old.lastSampleAt, 0.0, time)
            lines[host] = old.copy(
                latencyMs = latencyMs,
                lastSuccessAt = time,
                failures = if (globalHold) old.failures else 0,
                retryAfter = if (globalHold) old.retryAfter else 0L,
                failedAt = if (globalHold) old.failedAt else 0L,
                lastFailure = old.lastFailure.takeIf { globalHold },
                endpointFailures = if (endpoint != null && endpointHold == null) {
                    old.endpointFailures - endpoint
                } else old.endpointFailures,
                peakEwmaMs = decayedLatency,
                lastSampleAt = time,
                errorEwma = decayedError,
            )
            if (!probe && endpoint != null) {
                endpointPreferred[endpoint] = host
            } else if (!probe) {
                prefer(host)
            }
        } else if (failure.retryAfterMillis != null) {
            val retryAt = time + failure.retryAfterMillis.coerceAtMost(Long.MAX_VALUE - time)
            val nextError = decayEwma(old.errorEwma, old.lastSampleAt, 1.0, time)
            if (endpoint != null) {
                if (endpointPreferred[endpoint] == host) endpointPreferred.remove(endpoint)
                lines[host] = old.copy(
                    endpointFailures = old.endpointFailures + (
                        endpoint to EmbeddedApiEndpointFailure(failure, maxOf(retryAt, endpointHold?.retryAfter ?: 0L), time)
                    ),
                    errorEwma = nextError,
                    lastSampleAt = time,
                )
            } else {
                endpointPreferred.values.removeAll { it == host }
                lines[host] = old.copy(
                    retryAfter = maxOf(old.retryAfter, retryAt),
                    failedAt = time,
                    lastFailure = failure,
                    errorEwma = nextError,
                    lastSampleAt = time,
                )
            }
        } else if (endpoint != null && failure.isEndpointFailure() && endpointHold == null) {
            // A failing favorite, album or forum handler says little about other endpoints on the same host.
            if (endpointPreferred[endpoint] == host) endpointPreferred.remove(endpoint)
            val nextError = decayEwma(old.errorEwma, old.lastSampleAt, 1.0, time)
            lines[host] = old.copy(
                endpointFailures = old.endpointFailures + (
                    endpoint to EmbeddedApiEndpointFailure(failure, time + ENDPOINT_COOLDOWN_MS, time)
                ),
                errorEwma = nextError,
                lastSampleAt = time,
            )
        } else if (endpointHold != null || globalHold) {
            // A late response from a request sent before the deadline cannot replace a server hold.
        } else if (failure.kind == EmbeddedApiFailureKind.ENDPOINT) {
            if (endpoint != null && endpointPreferred[endpoint] == host) endpointPreferred.remove(endpoint)
            lines[host] = old.copy(lastFailure = failure, errorEwma = decayEwma(old.errorEwma, old.lastSampleAt, 1.0, time), lastSampleAt = time)
        } else if (failure.kind == EmbeddedApiFailureKind.EMPTY_IMAGES) {
            // Even corroborated missing pages are endpoint/ID-specific.
            lines[host] = old.copy(lastFailure = failure)
        } else if (failure.retryable &&
            !(probe && old.lastSuccessAt != null && old.lastSuccessAt > time - latencyMs)
        ) {
            endpointPreferred.values.removeAll { it == host }
            val streak = (old.failures + 1).coerceAtMost(MAX_BACKOFF_STEP)
            val backoffMs = (BASE_COOLDOWN_MS shl (streak - 1)).coerceAtMost(MAX_GLOBAL_COOLDOWN_MS)
            lines[host] = old.copy(
                failures = streak,
                retryAfter = time + backoffMs,
                failedAt = time,
                lastFailure = failure,
                errorEwma = decayEwma(old.errorEwma, old.lastSampleAt, 1.0, time),
                lastSampleAt = time,
            )
        } else {
            lines[host] = old.copy(lastFailure = failure)
        }
        publish()
    }

    @Synchronized
    fun finishProbing(expectedGeneration: Long, successfulHosts: Collection<String>, reselect: Boolean) {
        if (expectedGeneration != generation) return
        val best = successfulHosts.mapNotNull(lines::get).minByOrNull { it.latencyMs ?: Long.MAX_VALUE }
        if (best != null && (reselect || preferred !in lines || lines[preferred]?.retryAfter?.let { it > now() } == true)) {
            prefer(best.host)
        }
        publish()
    }

    private fun prefer(host: String) {
        if (preferred == host) return
        preferred = host
        saveHost(host)
    }

    private fun publish() {
        _state.value = EmbeddedApiRoutes(current, candidates().firstOrNull(), manual, lines.values.toList())
    }

    /**
     * Returns normal ready candidates, or when every allowed host is in local cooldown (with no
     * explicit server Retry-After hold), returns the earliest-expiring hosts so failover/manual
     * retries are never permanently deadlocked (matching JMComic-Shelf's `lines.rs` contract).
     */
    @Synchronized
    fun candidatesOrLocalFallback(
        excluding: Set<String> = emptySet(),
        endpoint: EmbeddedApiEndpoint? = null,
        allowedHosts: Set<String>? = null,
    ): List<String> {
        val ready = candidates(excluding, endpoint).filter { allowedHosts == null || it in allowedHosts }
        if (ready.isNotEmpty()) return ready
        val time = now()
        return lines.values.asSequence()
            .filter { it.host !in excluding && (allowedHosts == null || it.host in allowedHosts) }
            .filterNot { it.hasServerHold(time) || (endpoint != null && it.endpointFailures[endpoint]?.hasServerHold(time) == true) }
            .sortedWith(
                compareBy<EmbeddedApiLine> { it.cooldownUntil(endpoint) }
                    .thenByDescending { it.host == manual }
                    .thenByDescending { endpoint != null && it.host == endpointPreferred[endpoint] }
                    .thenBy { it.latencyMs ?: Long.MAX_VALUE },
            )
            .map { it.host }
            .toList()
    }

    companion object {
        private const val BASE_COOLDOWN_MS = 10_000L
        private const val MAX_GLOBAL_COOLDOWN_MS = 30_000L
        private const val ENDPOINT_COOLDOWN_MS = 12_000L
        private const val MAX_BACKOFF_STEP = 3
        private const val RECHECK_DELAY_MS = 5_000L
        private const val MAX_ACTIVE_RECHECKS = 3
        private val recheckEndpoints = setOf(
            EmbeddedApiEndpoint.ALBUM, EmbeddedApiEndpoint.CHAPTER,
            EmbeddedApiEndpoint.FAVORITES, EmbeddedApiEndpoint.TRACKING,
            EmbeddedApiEndpoint.COMMENTS, EmbeddedApiEndpoint.SETTINGS,
        )
    }
}

private fun EmbeddedApiLine.peakEwmaCost(now: Long): Double {
    val base = peakEwmaMs ?: latencyMs?.coerceAtLeast(1L)?.toDouble() ?: return Double.MAX_VALUE
    val decayedErr = if (lastSampleAt > 0L) decayEwma(errorEwma, lastSampleAt, 0.0, now) else errorEwma
    val loadFactor = 1.0 + inflight.coerceAtLeast(0).toDouble()
    val errorPenalty = 1.0 + 4.0 * decayedErr.coerceIn(0.0, 1.0)
    return base * loadFactor * errorPenalty
}

private const val PEAK_EWMA_TAU_MS = 30_000.0
private const val PEAK_EWMA_PREFERRED_HYSTERESIS_MS = 50.0

/** Finagle Peak EWMA: immediately tracks latency spikes upward and decays smoothly over [PEAK_EWMA_TAU_MS]. */
internal fun updatePeakEwma(previous: Double?, lastSampleAt: Long, sampleMs: Double, now: Long): Double {
    if (previous == null || lastSampleAt <= 0L) return sampleMs
    if (sampleMs > previous) return sampleMs
    val dt = (now - lastSampleAt).coerceAtLeast(0L).toDouble()
    val w = kotlin.math.exp(-dt / PEAK_EWMA_TAU_MS)
    return previous * w + sampleMs * (1.0 - w)
}

internal fun decayEwma(previous: Double, lastSampleAt: Long, sample: Double, now: Long): Double {
    if (lastSampleAt <= 0L) return sample
    val dt = (now - lastSampleAt).coerceAtLeast(0L).toDouble()
    val w = kotlin.math.exp(-dt / PEAK_EWMA_TAU_MS)
    return previous * w + sample * (1.0 - w)
}

private fun EmbeddedApiLine.cooldownUntil(endpoint: EmbeddedApiEndpoint?): Long =
    maxOf(retryAfter, endpoint?.let(endpointFailures::get)?.retryAfter ?: 0L)

private fun EmbeddedApiLine.latestCoolingFailure(endpoint: EmbeddedApiEndpoint, now: Long): Long =
    maxOf(failedAt.takeIf { retryAfter > now } ?: 0L,
        endpointFailures[endpoint]?.takeIf { it.retryAfter > now }?.failedAt ?: 0L)

private fun EmbeddedApiLine.hasServerHold(now: Long): Boolean =
    retryAfter > now && lastFailure?.retryAfterMillis != null

private fun EmbeddedApiEndpointFailure.hasServerHold(now: Long): Boolean =
    retryAfter > now && failure.retryAfterMillis != null

private fun EmbeddedApiFailure.isEndpointFailure(): Boolean =
    retryable && kind in setOf(
        EmbeddedApiFailureKind.ENDPOINT, EmbeddedApiFailureKind.HTTP,
        EmbeddedApiFailureKind.BUSINESS, EmbeddedApiFailureKind.RESPONSE,
    )

private val hostPattern = Regex("[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?")

internal fun normalizeEmbeddedApiHost(raw: String): String? {
    val name = raw.trim().lowercase()
    if (!name.matches(hostPattern) || '.' !in name) return null
    return runCatching { okhttp3.HttpUrl.Builder().scheme("https").host(name).build().host }.getOrNull()
}
