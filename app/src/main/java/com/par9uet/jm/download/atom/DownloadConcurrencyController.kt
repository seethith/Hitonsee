package com.par9uet.jm.download.atom

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * AIMD (Additive Increase / Multiplicative Decrease) concurrency controller for comic downloads.
 *
 * - Starts at [initialConcurrency] so healthy connections saturate bandwidth immediately.
 * - After [increaseThreshold] consecutive successes, increments concurrency by 1 up to
 *   [maxConcurrency].
 * - On any transport or timeout failure, halves concurrency (clamped at [minConcurrency]) and
 *   resets the success streak so congested or rate-limiting CDNs recover cleanly.
 */
class DownloadConcurrencyController(
    initialConcurrency: Int = DEFAULT_INITIAL_CONCURRENCY,
    private val minConcurrency: Int = DEFAULT_MIN_CONCURRENCY,
    private val maxConcurrency: Int = DEFAULT_MAX_CONCURRENCY,
    private val increaseThreshold: Int = DEFAULT_INCREASE_THRESHOLD,
) {
    private val lock = Mutex()
    private var limit = initialConcurrency.coerceIn(minConcurrency, maxConcurrency)
    private var inFlight = 0
    private var consecutiveSuccesses = 0
    private val waiters = ArrayDeque<CompletableDeferred<Unit>>()

    init {
        require(minConcurrency >= 1) { "minConcurrency must be >= 1" }
        require(maxConcurrency >= minConcurrency) { "maxConcurrency must be >= minConcurrency" }
        require(increaseThreshold >= 1) { "increaseThreshold must be >= 1" }
    }

    suspend fun currentLimit(): Int = lock.withLock { limit }

    suspend fun onSuccess(): Int = lock.withLock {
        consecutiveSuccesses++
        if (consecutiveSuccesses >= increaseThreshold) {
            consecutiveSuccesses = 0
            if (limit < maxConcurrency) {
                limit++
                wakeWaitersLocked()
            }
        }
        limit
    }

    suspend fun onFailure(): Int = lock.withLock {
        consecutiveSuccesses = 0
        limit = (limit / 2).coerceAtLeast(minConcurrency)
        limit
    }

    suspend fun <T> withPermit(block: suspend () -> T): T {
        acquire()
        try {
            return block()
        } finally {
            withContext(NonCancellable) {
                release()
            }
        }
    }

    private suspend fun acquire() {
        while (true) {
            val waiter = lock.withLock {
                if (inFlight < limit) {
                    inFlight++
                    return
                }
                CompletableDeferred<Unit>().also { waiters.addLast(it) }
            }
            try {
                waiter.await()
            } catch (t: Throwable) {
                withContext(NonCancellable) {
                    lock.withLock {
                        if (!waiters.remove(waiter)) {
                            // Already woken before cancellation; pass the slot to the next waiter.
                            wakeWaitersLocked()
                        }
                    }
                }
                throw t
            }
        }
    }

    private suspend fun release() {
        lock.withLock {
            inFlight = (inFlight - 1).coerceAtLeast(0)
            wakeWaitersLocked()
        }
    }

    private fun wakeWaitersLocked() {
        var available = (limit - inFlight).coerceAtLeast(0)
        while (available > 0 && waiters.isNotEmpty()) {
            val waiter = waiters.removeFirst()
            if (waiter.complete(Unit)) {
                available--
            }
        }
    }

    companion object {
        const val DEFAULT_INITIAL_CONCURRENCY = 3
        const val DEFAULT_MIN_CONCURRENCY = 1
        const val DEFAULT_MAX_CONCURRENCY = 6
        const val DEFAULT_INCREASE_THRESHOLD = 4
    }
}
