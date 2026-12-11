package com.par9uet.jm.repository.impl

import com.par9uet.jm.core.network.NetWorkResult
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadApiSwrCacheTest {
    @Test
    fun freshHitSkipsFetcherAndSingleFlightCoalescesConcurrentMisses() = runTest {
        var now = 1_000L
        val cache = ReadApiSwrCache(backgroundScope = backgroundScope, nowMillis = { now })
        val calls = AtomicInteger(0)
        val release = CompletableDeferred<Unit>()

        val first = async {
            cache.getOrFetch("detail:42", freshTtlMs = 60_000L, staleTtlMs = 300_000L) {
                calls.incrementAndGet()
                release.await()
                NetWorkResult.Success("comic-42")
            }
        }
        val second = async {
            cache.getOrFetch("detail:42", freshTtlMs = 60_000L, staleTtlMs = 300_000L) {
                calls.incrementAndGet()
                NetWorkResult.Success("should-not-run")
            }
        }
        testScheduler.runCurrent()
        release.complete(Unit)

        assertEquals(NetWorkResult.Success("comic-42"), first.await())
        assertEquals(NetWorkResult.Success("comic-42"), second.await())
        assertEquals(1, calls.get())

        // Subsequent fresh hit returns in 0ms without calling fetcher.
        now += 30_000L
        val cached = cache.getOrFetch("detail:42", freshTtlMs = 60_000L, staleTtlMs = 300_000L) {
            calls.incrementAndGet()
            NetWorkResult.Success("fresh-fetch")
        }
        assertEquals(NetWorkResult.Success("comic-42"), cached)
        assertEquals(1, calls.get())
    }

    @Test
    fun staleHitReturnsImmediatelyAndRefreshesInBackground() = runTest {
        var now = 1_000L
        val cache = ReadApiSwrCache(backgroundScope = backgroundScope, nowMillis = { now })
        val calls = AtomicInteger(0)

        val initial = cache.getOrFetch("album:7", freshTtlMs = 10_000L, staleTtlMs = 60_000L) {
            NetWorkResult.Success("v${calls.incrementAndGet()}")
        }
        assertEquals(NetWorkResult.Success("v1"), initial)

        // Advance past fresh TTL but inside stale window -> SWR returns v1 immediately and refreshes to v2.
        now += 20_000L
        val stale = cache.getOrFetch("album:7", freshTtlMs = 10_000L, staleTtlMs = 60_000L) {
            delay(10L)
            NetWorkResult.Success("v${calls.incrementAndGet()}")
        }
        assertEquals(NetWorkResult.Success("v1"), stale)

        testScheduler.advanceTimeBy(100L)
        testScheduler.runCurrent()
        val updated = cache.getOrFetch("album:7", freshTtlMs = 10_000L, staleTtlMs = 60_000L) {
            NetWorkResult.Success("v${calls.incrementAndGet()}")
        }
        assertEquals(NetWorkResult.Success("v2"), updated)
        assertEquals(2, calls.get())
    }

    @Test
    fun errorsAndRejectedValuesAreNeverCachedAndInvalidateMatchingWorks() = runTest {
        val cache = ReadApiSwrCache()
        val calls = AtomicInteger(0)

        val err = cache.getOrFetch<List<String>>("list:1", 60_000L, 120_000L) {
            calls.incrementAndGet()
            NetWorkResult.Error("temporary")
        }
        assertTrue(err is NetWorkResult.Error)

        val empty = cache.getOrFetch("list:1", 60_000L, 120_000L, shouldCache = { it.isNotEmpty() }) {
            calls.incrementAndGet()
            NetWorkResult.Success(emptyList<String>())
        }
        assertEquals(NetWorkResult.Success(emptyList<String>()), empty)

        val populated = cache.getOrFetch("list:1", 60_000L, 120_000L, shouldCache = { it.isNotEmpty() }) {
            calls.incrementAndGet()
            NetWorkResult.Success(listOf("ok"))
        }
        assertEquals(NetWorkResult.Success(listOf("ok")), populated)
        assertEquals(3, calls.get())

        cache.invalidateMatching { it.startsWith("list:") }
        cache.getOrFetch("list:1", 60_000L, 120_000L) {
            calls.incrementAndGet()
            NetWorkResult.Success(listOf("reloaded"))
        }
        assertEquals(4, calls.get())
    }
}
