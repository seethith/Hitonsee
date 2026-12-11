package com.par9uet.jm.reader

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** A small dynamically resized permit pool; setting changes affect the next acquisition. */
internal class ReaderDynamicLimiter(initialLimit: Int) {
    @Volatile
    var limit: Int = initialLimit.coerceAtLeast(0)
        private set

    @Volatile
    private var inUse = 0
    private val availability = MutableStateFlow(0L)

    @Synchronized
    fun updateLimit(newLimit: Int) {
        val updated = newLimit.coerceAtLeast(0)
        if (limit == updated) return
        limit = updated
        availability.value++
    }

    @Synchronized
    fun tryAcquire(): Boolean {
        if (inUse >= limit) return false
        inUse++
        return true
    }

    suspend fun acquire() {
        while (true) {
            val revision = availability.value
            if (tryAcquire()) return
            availability.first { it != revision }
        }
    }

    @Synchronized
    fun release() {
        check(inUse > 0) { "Reader permit released without an acquisition" }
        inUse--
        availability.value++
    }

    suspend fun <T> withPermit(block: suspend () -> T): T {
        acquire()
        return try {
            block()
        } finally {
            release()
        }
    }

}
