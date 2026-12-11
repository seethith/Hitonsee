package com.par9uet.jm.download.atom

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadConcurrencyControllerTest {
    @Test
    fun aimdIncreasesAdditivelyAfterThresholdAndHalvesOnFailure() = runTest {
        val controller = DownloadConcurrencyController(
            initialConcurrency = 3,
            minConcurrency = 1,
            maxConcurrency = 6,
            increaseThreshold = 4,
        )
        assertEquals(3, controller.currentLimit())

        repeat(3) { assertEquals(3, controller.onSuccess()) }
        assertEquals(4, controller.onSuccess())

        repeat(4) { controller.onSuccess() }
        assertEquals(5, controller.currentLimit())

        repeat(8) { controller.onSuccess() }
        assertEquals(6, controller.currentLimit())

        // Multiplicative decrease on congestion/failure.
        assertEquals(3, controller.onFailure())
        assertEquals(1, controller.onFailure())
        assertEquals(1, controller.onFailure())
    }

    @Test
    fun withPermitEnforcesLimitAndWakesWaiterOnLimitIncrease() = runTest {
        val controller = DownloadConcurrencyController(
            initialConcurrency = 1,
            minConcurrency = 1,
            maxConcurrency = 2,
            increaseThreshold = 1,
        )
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()

        val first = async {
            controller.withPermit {
                firstEntered.complete(Unit)
                releaseFirst.await()
            }
        }
        firstEntered.await()

        val second = async {
            controller.withPermit {
                secondEntered.complete(Unit)
            }
        }
        testScheduler.runCurrent()
        assertFalse(secondEntered.isCompleted)

        // Increasing limit wakes waiting coroutine immediately even while first still holds permit.
        assertEquals(2, controller.onSuccess())
        secondEntered.await()
        assertTrue(secondEntered.isCompleted)

        releaseFirst.complete(Unit)
        first.await()
        second.await()
    }
}
