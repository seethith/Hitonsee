package com.par9uet.jm.reader

import com.par9uet.jm.image.JM_IMAGE_BODY_REFERENCE_BYTES
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class ReaderVisibleSourcePolicy(
    val urls: List<String>,
    val hedgeEnabled: Boolean,
)

/**
 * Ranks visible-page image candidates by interleaving registrable domain families so an outage or
 * missing shard on one CDN family (e.g. `jmapiproxy2.cc`) immediately fails over to a different
 * family (e.g. `jmapiproxy1.cc` -> `18comic.vip`) instead of exhausting sibling subdomains first.
 *
 * Allows up to [MAX_VISIBLE_SOURCE_ATTEMPTS] candidates (bounded overall by the 20s visible-load
 * deadline). Eager 100ms header hedging pauses only on severely slow links (>= 1500ms).
 */
internal fun readerVisibleSourcePolicy(
    orderedUrls: List<String>,
    fastestKnownLatencyMillis: Long?,
): ReaderVisibleSourcePolicy {
    val urls = interleaveImageUrlsByDomainFamily(orderedUrls).take(MAX_VISIBLE_SOURCE_ATTEMPTS)
    val degraded = fastestKnownLatencyMillis != null &&
        fastestKnownLatencyMillis >= DEGRADED_HEDGE_LATENCY_MILLIS
    return ReaderVisibleSourcePolicy(
        urls = urls,
        hedgeEnabled = urls.size >= 2 && !degraded,
    )
}

/**
 * Round-robins distinct URLs across registrable domain families (e.g. `jmapiproxy2.cc`,
 * `jmapiproxy1.cc`, `18comic.vip`), preserving the relative health ranking within each family.
 */
internal fun interleaveImageUrlsByDomainFamily(orderedUrls: List<String>): List<String> {
    val distinct = orderedUrls.distinct()
    if (distinct.size <= 2) return distinct
    val buckets = linkedMapOf<String, ArrayDeque<String>>()
    for (url in distinct) {
        val family = imageDomainFamilyKey(url)
        buckets.getOrPut(family) { ArrayDeque() }.addLast(url)
    }
    if (buckets.size <= 1) return distinct
    val result = ArrayList<String>(distinct.size)
    while (result.size < distinct.size) {
        var addedAny = false
        for (queue in buckets.values) {
            if (queue.isNotEmpty()) {
                result += queue.removeFirst()
                addedAny = true
            }
        }
        if (!addedAny) break
    }
    return result
}

/**
 * 跨图床家族按页分流：偶数页主选第 1 家族，奇数页在满足健康且延迟接近条件时主选第 2 家族，
 * 避免多页并发全部挤在同一个限速节点上，将晚高峰可用吞吐直接叠加为双家族并行。
 */
internal fun shardInterleavedUrlsForPage(
    interleavedUrls: List<String>,
    pageIndex: Int,
    isHostCooling: (String) -> Boolean,
    hostLatencyMillis: (String) -> Long?,
): List<String> {
    if (interleavedUrls.size < 2 || pageIndex % 2 == 0) return interleavedUrls
    val primary = interleavedUrls[0]
    val secondary = interleavedUrls[1]
    if (imageDomainFamilyKey(primary) == imageDomainFamilyKey(secondary)) return interleavedUrls
    if (isHostCooling(secondary)) return interleavedUrls

    val primaryLatency = hostLatencyMillis(primary)
    val secondaryLatency = hostLatencyMillis(secondary)
    val canShard = when {
        primaryLatency != null && secondaryLatency != null ->
            secondaryLatency <= (primaryLatency * 3L / 2L) + 150L
        // 主节点已极快 (<300ms) 且次家族尚无样本时不冒进；主节点偏慢或无样本时允许分流并顺带预热次家族。
        primaryLatency != null && secondaryLatency == null -> primaryLatency >= 300L
        else -> true
    }
    if (!canShard) return interleavedUrls

    val result = ArrayList<String>(interleavedUrls.size)
    result += secondary
    result += primary
    for (i in 2 until interleavedUrls.size) {
        result += interleavedUrls[i]
    }
    return result
}

private fun imageDomainFamilyKey(url: String): String {
    val host = url.toHttpUrlOrNull()?.host?.lowercase() ?: return url
    val labels = host.split('.').filter { it.isNotBlank() }
    return if (labels.size >= 2) "${labels[labels.size - 2]}.${labels.last()}" else host
}

/** A measured, substantially faster primary is worth a brief wait for a large response. */
internal fun readerPrimaryHeaderGraceMillis(
    responseBytes: Long,
    primaryBodyMillis: Long?,
    alternateBodyMillis: Long?,
): Long {
    if (responseBytes !in MIN_BODY_AWARE_HEDGE_BYTES..READER_MAX_SOURCE_BYTES ||
        primaryBodyMillis == null || alternateBodyMillis == null || alternateBodyMillis <= primaryBodyMillis
    ) return 0L
    val transferAdvantage = (alternateBodyMillis - primaryBodyMillis) * responseBytes / JM_IMAGE_BODY_REFERENCE_BYTES
    return if (transferAdvantage < MIN_BODY_HEDGE_ADVANTAGE_MILLIS) 0L
    else (transferAdvantage / 3).coerceAtMost(MAX_BODY_HEDGE_GRACE_MILLIS)
}

internal suspend fun <T> withReaderVisibleLoadDeadline(
    timeoutMillis: Long,
    load: suspend () -> T,
): T = try {
    withTimeout(timeoutMillis.coerceAtLeast(1L)) { load() }
} catch (error: TimeoutCancellationException) {
    throw ReaderImageException("图片加载超时，请重试", error)
}

internal const val MAX_VISIBLE_SOURCE_ATTEMPTS = 18
private const val DEGRADED_HEDGE_LATENCY_MILLIS = 1_500L
private const val MIN_BODY_AWARE_HEDGE_BYTES = 512L * 1024L
private const val MIN_BODY_HEDGE_ADVANTAGE_MILLIS = 1_200L
private const val MAX_BODY_HEDGE_GRACE_MILLIS = 600L
