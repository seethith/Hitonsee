package com.par9uet.jm.repository.impl

import com.par9uet.jm.core.network.NetWorkResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * Bounded in-memory LRU cache providing:
 * 1. **Single-Flight coalescing**: concurrent misses for the same key share one network call.
 * 2. **Stale-While-Revalidate (SWR)**: entries within [staleTtlMs] return immediately in 0ms while
 *    a deduplicated background refresh updates the cache.
 *
 * Errors and entries failing [shouldCache] are never cached.
 */
class ReadApiSwrCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val backgroundScope: CoroutineScope? = null,
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private data class Entry(
        val value: Any,
        val storedAtMs: Long,
        val freshTtlMs: Long,
        val staleTtlMs: Long,
    )

    private val lock = Any()
    private var generation = 0L
    private val entries = object : LinkedHashMap<String, Entry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean =
            size > maxEntries
    }
    private val inFlight = HashMap<String, Deferred<NetWorkResult<Any>>>()
    private val refreshing = HashSet<String>()

    @Suppress("UNCHECKED_CAST")
    suspend fun <T : Any> getOrFetch(
        key: String,
        freshTtlMs: Long,
        staleTtlMs: Long,
        shouldCache: (T) -> Boolean = { true },
        fetcher: suspend () -> NetWorkResult<T>,
    ): NetWorkResult<T> {
        val now = nowMillis()
        var staleHit: T? = null
        var triggerRefresh = false
        var existingFlight: Deferred<NetWorkResult<Any>>? = null
        var ownedDeferred: CompletableDeferred<NetWorkResult<Any>>? = null
        var requestGeneration = 0L

        synchronized(lock) {
            requestGeneration = generation
            val cached = entries[key]
            if (cached != null) {
                val age = (now - cached.storedAtMs).coerceAtLeast(0L)
                if (age <= cached.freshTtlMs) {
                    return NetWorkResult.Success(cached.value as T)
                }
                if (age <= cached.staleTtlMs) {
                    staleHit = cached.value as T
                    if (backgroundScope != null && refreshing.add(key)) {
                        triggerRefresh = true
                    }
                    return@synchronized
                }
                entries.remove(key)
            }
            val flight = inFlight[key]
            if (flight != null && flight.isActive) {
                existingFlight = flight
            } else if (backgroundScope != null) {
                val capturedGen = requestGeneration
                val shared = backgroundScope.async {
                    try {
                        val result = fetcher()
                        if (result is NetWorkResult.Success && shouldCache(result.data)) {
                            putEntry(key, result.data, freshTtlMs, staleTtlMs, capturedGen)
                        }
                        result as NetWorkResult<Any>
                    } finally {
                        synchronized(lock) {
                            if (inFlight[key] === coroutineContext[kotlinx.coroutines.Job]) {
                                inFlight.remove(key)
                            }
                        }
                    }
                }
                inFlight[key] = shared
                existingFlight = shared
            } else {
                val created = CompletableDeferred<NetWorkResult<Any>>()
                inFlight[key] = created
                ownedDeferred = created
            }
        }

        val hit = staleHit
        if (hit != null) {
            if (triggerRefresh) {
                val capturedGen = requestGeneration
                backgroundScope?.launch {
                    try {
                        val result = fetcher()
                        if (result is NetWorkResult.Success && shouldCache(result.data)) {
                            putEntry(key, result.data, freshTtlMs, staleTtlMs, capturedGen)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        // Keep serving last known data until stale window expires.
                    } finally {
                        synchronized(lock) { refreshing.remove(key) }
                    }
                }
            }
            return NetWorkResult.Success(hit)
        }

        existingFlight?.let { flight ->
            return flight.await() as NetWorkResult<T>
        }

        val owned = checkNotNull(ownedDeferred)
        return try {
            val result = fetcher()
            if (result is NetWorkResult.Success && shouldCache(result.data)) {
                putEntry(key, result.data, freshTtlMs, staleTtlMs, requestGeneration)
            }
            owned.complete(result as NetWorkResult<Any>)
            result
        } catch (cancelled: CancellationException) {
            owned.cancel(cancelled)
            throw cancelled
        } catch (error: Throwable) {
            owned.completeExceptionally(error)
            throw error
        } finally {
            synchronized(lock) {
                if (inFlight[key] === owned) inFlight.remove(key)
            }
        }
    }

    fun invalidate(key: String) {
        synchronized(lock) {
            generation++
            entries.remove(key)
            inFlight.remove(key)
            refreshing.remove(key)
        }
    }

    fun invalidateMatching(predicate: (String) -> Boolean) {
        synchronized(lock) {
            generation++
            val iterator = entries.keys.iterator()
            while (iterator.hasNext()) {
                if (predicate(iterator.next())) iterator.remove()
            }
            val flightIter = inFlight.keys.iterator()
            while (flightIter.hasNext()) {
                if (predicate(flightIter.next())) flightIter.remove()
            }
            refreshing.removeAll(predicate)
        }
    }

    fun clear() {
        synchronized(lock) {
            generation++
            entries.clear()
            inFlight.clear()
            refreshing.clear()
        }
    }

    private fun putEntry(
        key: String,
        value: Any,
        freshTtlMs: Long,
        staleTtlMs: Long,
        expectedGeneration: Long,
    ) {
        synchronized(lock) {
            if (expectedGeneration != generation) return
            entries[key] = Entry(
                value = value,
                storedAtMs = nowMillis(),
                freshTtlMs = freshTtlMs,
                staleTtlMs = staleTtlMs.coerceAtLeast(freshTtlMs),
            )
        }
    }

    private companion object {
        const val DEFAULT_MAX_ENTRIES = 96
    }
}
