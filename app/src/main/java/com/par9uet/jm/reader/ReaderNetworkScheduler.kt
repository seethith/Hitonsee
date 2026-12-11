package com.par9uet.jm.reader

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay

internal class ReaderNetworkPermit(
    private val releaseAction: () -> Unit,
) : AutoCloseable {
    private val released = AtomicBoolean(false)

    override fun close() {
        if (released.compareAndSet(false, true)) releaseAction()
    }
}

/**
 * Bounds active HTTP calls. Background permits are independent from foreground permits, and a
 * final priority check after acquiring the global slot prevents queued speculative work from
 * jumping ahead of a newly visible page.
 */
internal class ReaderNetworkScheduler(
    totalConcurrency: Int,
    initialBackgroundConcurrency: Int,
) {
    private val totalLimiter = ReaderDynamicLimiter(totalConcurrency.coerceAtLeast(1))
    private val waitingForeground = AtomicInteger()
    private val backgroundLimiter = if (totalConcurrency > 1) {
        ReaderDynamicLimiter(
            initialBackgroundConcurrency.coerceIn(1, totalConcurrency - 1),
        )
    } else {
        null
    }

    fun updateBackgroundLimit(limit: Int) {
        val background = backgroundLimiter ?: return
        background.updateLimit(limit.coerceIn(1, totalLimiter.limit - 1))
    }

    /** A single-slot device yields immediately. Other devices yield when a visible call needs a slot. */
    fun shouldYieldBackground(hasVisibleRequest: Boolean): Boolean =
        waitingForeground.get() > 0 || (backgroundLimiter == null && hasVisibleRequest)

    suspend fun acquire(
        isVisible: () -> Boolean,
        hasVisibleRequest: () -> Boolean,
    ): ReaderNetworkPermit {
        val background = backgroundLimiter
        while (true) {
            if (isVisible()) return acquireForegroundPermit()
            if (!shouldYieldBackground(hasVisibleRequest()) && background?.tryAcquire() != false) {
                if (totalLimiter.tryAcquire()) {
                    if (isVisible()) {
                        background?.release()
                        return ReaderNetworkPermit { totalLimiter.release() }
                    }
                    if (!shouldYieldBackground(hasVisibleRequest())) {
                        return ReaderNetworkPermit {
                            totalLimiter.release()
                            background?.release()
                        }
                    }
                    totalLimiter.release()
                }
                background?.release()
            }
            delay(PRIORITY_RETRY_DELAY_MILLIS)
        }
    }

    private suspend fun acquireForegroundPermit(): ReaderNetworkPermit {
        if (!totalLimiter.tryAcquire()) {
            waitingForeground.incrementAndGet()
            try {
                totalLimiter.acquire()
            } finally {
                waitingForeground.decrementAndGet()
            }
        }
        return ReaderNetworkPermit { totalLimiter.release() }
    }

    private companion object {
        private const val PRIORITY_RETRY_DELAY_MILLIS = 12L
    }
}
