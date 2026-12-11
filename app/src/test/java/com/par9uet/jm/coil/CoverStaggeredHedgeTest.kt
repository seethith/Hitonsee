package com.par9uet.jm.coil

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class CoverStaggeredHedgeTest {
    @Test
    fun fastPrimaryWinsWithoutStartingBackup() = runTest {
        val backupCalls = AtomicInteger(0)
        val result = fetchCoverWithStaggeredHedge(
            hedgeDelayMs = 800L,
            primary = {
                delay(50L)
                "primary"
            },
            backup = {
                backupCalls.incrementAndGet()
                "backup"
            },
        )
        assertEquals("primary", result)
        assertEquals(0, backupCalls.get())
    }

    @Test
    fun slowPrimaryTriggersBackupAndFasterBackupWinsAndDiscardsLoser() = runTest {
        val discarded = mutableListOf<String>()
        val releasePrimary = CompletableDeferred<Unit>()
        val result = fetchCoverWithStaggeredHedge(
            hedgeDelayMs = 100L,
            primary = {
                releasePrimary.await()
                "primary-late"
            },
            backup = {
                delay(20L)
                "backup-fast"
            },
            onDiscard = { discarded += it },
        )
        assertEquals("backup-fast", result)
        assertEquals(emptyList<String>(), discarded)
    }

    @Test
    fun fastPrimaryFailureFallsBackToBackupImmediately() = runTest {
        val backupCalls = AtomicInteger(0)
        val result = fetchCoverWithStaggeredHedge(
            hedgeDelayMs = 800L,
            primary = { throw IOException("502") },
            backup = {
                backupCalls.incrementAndGet()
                "backup-recovered"
            },
        )
        assertEquals("backup-recovered", result)
        assertEquals(1, backupCalls.get())
    }
}
