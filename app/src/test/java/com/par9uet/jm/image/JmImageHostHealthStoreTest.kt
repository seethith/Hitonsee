package com.par9uet.jm.image

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JmImageHostHealthStoreTest {
    @Test
    fun healthyHostOutranksCoolingHost() {
        val clock = MutableClock(10_000L)
        val store = store(clock)
        store.recordLatencySample("a.example", 80L)
        store.recordLatencySample("b.example", 20L)
        store.recordHostFailure("b.example")

        assertEquals(listOf("a.example", "b.example"), store.orderedHosts())
        assertEquals(setOf("b.example"), store.snapshot().failedHosts)
    }

    @Test
    fun preferredHealthyHostReceivesPreferenceAheadOfFasterHost() {
        val store = store()
        store.restore(
            JmImageHostPersistence(
                preferredHost = "a.example",
                latencies = mapOf(
                    "a.example" to JmImageHostLatency(90L, 1L),
                    "b.example" to JmImageHostLatency(20L, 1L),
                ),
            )
        )

        assertEquals(listOf("a.example", "b.example"), store.orderedHosts())
    }

    @Test
    fun latencyRanksHostsWhenThereIsNoPreferredHost() {
        val store = store()
        store.restore(
            JmImageHostPersistence(
                preferredHost = null,
                latencies = mapOf(
                    "a.example" to JmImageHostLatency(90L, 1L),
                    "b.example" to JmImageHostLatency(20L, 1L),
                ),
            )
        )

        assertEquals(listOf("b.example", "a.example"), store.orderedHosts())
    }

    @Test
    fun shelfVerifiedImageHostsArePrioritizedAndNeverTruncated() {
        val hosts = JM_IMAGE_HOSTS
        assertEquals(SHELF_VERIFIED_IMAGE_HOSTS, hosts.take(SHELF_VERIFIED_IMAGE_HOSTS.size))
        val defaultStore = JmImageHostHealthStore()
        val active = defaultStore.hosts()
        assertTrue(SHELF_VERIFIED_IMAGE_HOSTS.all { it in active })
        assertTrue(active.size >= SHELF_VERIFIED_IMAGE_HOSTS.size)
    }

    @Test
    fun failedPreferredHostIsDemoted() {
        val store = store()
        store.restore(
            JmImageHostPersistence(
                preferredHost = "a.example",
                latencies = mapOf(
                    "a.example" to JmImageHostLatency(20L, 1L),
                    "b.example" to JmImageHostLatency(40L, 1L),
                ),
            )
        )
        store.recordHostFailure("https://a.example/media/albums/1_3x4.jpg")

        assertEquals("b.example", store.preferredHost.value)
        assertEquals(listOf("b.example", "a.example"), store.orderedHosts())
    }

    @Test
    fun cooldownExpiryMakesHostEligibleAgain() {
        val clock = MutableClock(10_000L)
        val store = store(clock)
        store.recordHostFailure("a.example")
        assertEquals(listOf("b.example", "a.example"), store.orderedHosts("a.example"))

        clock.nowMillis += 1_001L

        assertEquals(listOf("a.example", "b.example"), store.orderedHosts("a.example"))
        assertTrue(store.snapshot().failedHosts.isEmpty())
    }

    @Test
    fun persistedPreferredAndLatencyRestoreIncludingDynamicHost() {
        val original = store(maxHosts = 4)
        original.registerHost("https://dynamic.example/")
        original.recordLatencySample("a.example", 60L)
        original.recordLatencySample("dynamic.example", 15L)
        val persistence = original.persistence()

        val restored = store(maxHosts = 4)
        restored.restore(persistence)

        assertEquals("dynamic.example", restored.preferredHost.value)
        assertEquals(15L, restored.snapshot().latencyMillis["dynamic.example"])
        assertTrue("dynamic.example" in restored.snapshot().hosts)
    }

    @Test
    fun networkChangeClearsNetworkSpecificRankingAndCooldown() {
        val store = store()
        store.recordLatencySample("a.example", 30L)
        store.recordHostFailure("b.example")
        val generation = store.networkGeneration.value

        store.onNetworkChanged()

        val snapshot = store.snapshot()
        assertNull(snapshot.preferredHost)
        assertTrue(snapshot.latencyMillis.isEmpty())
        assertTrue(snapshot.failedHosts.isEmpty())
        assertEquals(generation + 1L, store.networkGeneration.value)
    }

    private fun store(
        clock: MutableClock = MutableClock(10_000L),
        maxHosts: Int = 2,
    ) = JmImageHostHealthStore(
        knownHosts = listOf("a.example", "b.example"),
        clockMillis = clock::read,
        cooldownMillis = 1_000L,
        maxHosts = maxHosts,
    )

    private class MutableClock(var nowMillis: Long) {
        fun read(): Long = nowMillis
    }

    @Test
    fun recordHealthyClearsFailureWithoutTouchingLatency() {
        val clock = MutableClock(10_000L)
        val store = store(clock)
        store.recordLatencySample("a.example", 50L)
        store.recordHostFailure("a.example")
        assertEquals(setOf("a.example"), store.snapshot().failedHosts)

        assertTrue(store.recordHealthy("a.example"))
        assertFalse(store.recordHealthy("a.example"))

        val snapshot = store.snapshot()
        assertTrue(snapshot.failedHosts.isEmpty())
        // 延迟测量保持不变，未被注入伪样本
        assertEquals(50L, snapshot.latencyMillis["a.example"])
    }

    @Test
    fun recordLatencySampleUpdatesEwma() {
        val store = store()

        store.recordLatencySample("a.example", 100L)
        assertEquals(100L, store.snapshot().latencyMillis["a.example"])

        store.recordLatencySample("a.example", 200L)
        assertEquals(150L, store.snapshot().latencyMillis["a.example"])
    }

    @Test
    fun fullPageTransferCanDemoteTheFastestHeadersWithoutChangingReportedTtfb() {
        val store = store()
        store.recordLatencySample("a.example", 40L)
        store.recordLatencySample("b.example", 75L)
        assertEquals("a.example", store.preferredHost.value)

        store.recordLatencySample("a.example", 40L, bodyMillis = 1_000L, bytes = 256L * 1024)
        store.recordLatencySample("b.example", 75L, bodyMillis = 100L, bytes = 256L * 1024)

        assertEquals(listOf("b.example", "a.example"), store.orderedHosts())
        assertEquals(40L, store.snapshot().latencyMillis["a.example"])
    }

    @Test
    fun onlyRecentPageBodiesOnTheCurrentNetworkInformReaderTransferSelection() {
        val clock = MutableClock(10_000L)
        val store = store(clock)
        store.recordLatencySample("a.example", 30, bodyMillis = 14_000L, bytes = 1_550_000L)
        assertEquals(2_367L, store.recentReaderBodyMillis("a.example"))
        clock.nowMillis += 10 * 60_000L + 1
        store.recordLatencySample("a.example", 30)
        store.recordLatencySample("a.example", 30, bodyMillis = 200L, bytes = 128L)
        assertNull(store.recentReaderBodyMillis("a.example"))

        store.recordLatencySample("b.example", 80, bodyMillis = 400L, bytes = 512L * 1_024)
        assertEquals(200L, store.recentReaderBodyMillis("b.example"))
        store.onNetworkChanged()
        assertNull(store.recentReaderBodyMillis("b.example"))
    }

    @Test
    fun recentValidatedPageReplacesFallbackWithoutExposingItsPathOrRepeatingTheBatchKey() {
        val clock = MutableClock(10_000L)
        val store = store(clock)
        val page = "https://a.example/media/photos/1234/0001.webp?t=42".toHttpUrl()
        assertEquals(JmImageProbeSource.PUBLIC_COVER, store.probeTarget().source)

        store.recordReaderImage(page)
        val target = store.probeTarget()
        assertEquals(JmImageProbeSource.RECENT_READER_IMAGE, target.source)
        assertEquals("https://b.example/media/photos/1234/0001.webp?t=42", target.forHost("b.example").toString())
        assertEquals(mapOf("a.example" to 10_000L), store.snapshot().recentReaderSuccessMillis)
        assertFalse(store.snapshot().toString().contains(page.encodedPath))
        assertFalse(store.persistence().toString().contains(page.encodedPath))

        clock.nowMillis += 1_000L
        store.recordReaderImage(page)
        assertEquals(target.sampleVersion, store.probeTarget().sampleVersion)
        clock.nowMillis += 601_000L
        assertEquals(JmImageProbeSource.PUBLIC_COVER, store.probeTarget().source)
        assertTrue(store.snapshot().recentReaderSuccessMillis.isEmpty())
    }

    @Test
    fun untrustedAndSignedUrlsNeverBecomeCrossMirrorSamples() {
        val store = store()
        store.recordReaderImage("https://unknown.example/media/photos/1234/0001.webp".toHttpUrl())
        store.recordReaderImage("https://a.example/media/photos/1234/0001.webp?token=secret".toHttpUrl())
        store.recordReaderImage("https://a.example/media/photos/1234/0001.webp?t=secret".toHttpUrl())

        assertEquals(JmImageProbeSource.PUBLIC_COVER, store.probeTarget().source)
        assertEquals(setOf("a.example"), store.snapshot().recentReaderSuccessMillis.keys)
    }

    @Test
    fun rangeResultsKeepRealReaderLatencyAndSuccessEvidenceSeparate() {
        val store = store()
        val generation = store.networkGeneration.value
        val source = JmImageProbeSource.RECENT_READER_IMAGE
        store.recordReaderImage("https://a.example/media/photos/1234/0001.webp".toHttpUrl())
        store.recordLatencySample("a.example", 290L, bodyMillis = 2_100L, bytes = 645L * 1024)
        store.recordProbe("a.example", JmImageProbeResult(JmImageProbeOutcome.IMAGE, 50L), generation, source)
        assertEquals(290L, store.snapshot().latencyMillis["a.example"])
        store.recordProbe("a.example", JmImageProbeResult(JmImageProbeOutcome.RANGE_UNSUPPORTED), generation, source)

        val snapshot = store.snapshot()
        assertEquals(JmImageProbeOutcome.RANGE_UNSUPPORTED, snapshot.probeOutcomes["a.example"])
        assertEquals(source, snapshot.probeSources["a.example"])
        assertTrue("a.example" in snapshot.recentReaderSuccessMillis)
        assertTrue(snapshot.failedHosts.isEmpty())
    }

    @Test
    fun recordHealthyDoesNotInjectLatencyForUnmeasuredHost() {
        val store = store()

        assertFalse(store.recordHealthy("a.example"))

        assertNull(store.snapshot().latencyMillis["a.example"])
    }

    @Test
    fun recordHealthyCanRestoreMissingPreferredHostFromSavedLatency() {
        val store = store()
        store.restore(
            JmImageHostPersistence(
                preferredHost = null,
                latencies = mapOf("a.example" to JmImageHostLatency(50L, 1L)),
            )
        )

        assertTrue(store.recordHealthy("a.example"))
        assertEquals("a.example", store.preferredHost.value)
        assertFalse(store.recordHealthy("a.example"))
    }

    @Test
    fun resourceProbeFailuresDoNotCoolOrPromoteAMirror() {
        val store = store()
        val generation = store.networkGeneration.value
        store.recordLatencySample("a.example", 30L)
        store.recordProbe("a.example", JmImageProbeResult(JmImageProbeOutcome.RESOURCE_UNAVAILABLE), generation)
        store.recordProbe("b.example", JmImageProbeResult(JmImageProbeOutcome.INVALID_CONTENT), generation)

        val snapshot = store.snapshot()
        assertTrue(snapshot.failedHosts.isEmpty())
        assertEquals(mapOf("a.example" to 30L), snapshot.latencyMillis)
        assertEquals(JmImageProbeOutcome.RESOURCE_UNAVAILABLE, snapshot.probeOutcomes["a.example"])
        assertEquals(JmImageProbeOutcome.INVALID_CONTENT, snapshot.probeOutcomes["b.example"])
    }

    @Test
    fun probeFromOldNetworkCannotOverwriteCurrentState() {
        val store = store()
        val generation = store.networkGeneration.value
        store.onNetworkChanged()
        store.recordProbe("a.example", JmImageProbeResult(JmImageProbeOutcome.HOST_FAILURE), generation)
        store.recordProbe("b.example", JmImageProbeResult(JmImageProbeOutcome.IMAGE, 10L), generation)

        val snapshot = store.snapshot()
        assertTrue(snapshot.failedHosts.isEmpty())
        assertTrue(snapshot.latencyMillis.isEmpty())
        assertTrue(snapshot.probeOutcomes.isEmpty())
    }
}
