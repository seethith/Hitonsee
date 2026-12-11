package com.par9uet.jm.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedDomainPinningTest {
    private val first = "a.example"
    private val alternate = "b.example"
    private var time = 1_000L
    private var saved: String? = null

    private fun create(lastHost: String? = null) = EmbeddedDomainPinning(
        savedHost = lastHost,
        manualHost = null,
        saveHost = { saved = it },
        now = { time },
    ).apply { updateCandidates(listOf(first, alternate)) }

    @Test
    fun failureCoolsRouteAndExpiryMakesItEligibleAgain() {
        val routes = create()
        val generation = routes.currentGeneration()
        routes.record(first, generation, 0L, EmbeddedApiFailure(EmbeddedApiFailureKind.TLS, retryable = true))
        assertEquals(listOf(alternate), routes.candidates())
        time += 10_001L
        assertEquals(setOf(first, alternate), routes.candidates().toSet())
        routes.record(first, generation, 55L, null)
        assertEquals(0, routes.state.value.lines.first().failures)
    }

    @Test
    fun verifiedSuccessIsPersistedAndRestoredAgainstSdkList() {
        val routes = create()
        routes.record(alternate, routes.currentGeneration(), 25L, null)
        assertEquals(alternate, saved)
        assertEquals(alternate, create(saved).candidates().first())
        assertEquals(first, create("retired.example").candidates().first())
    }

    @Test
    fun networkGenerationRejectsLateOutcomesAndRetainsManualPreference() {
        val routes = create()
        val generation = routes.currentGeneration()
        assertTrue(routes.selectManually(alternate))
        routes.attempted(alternate, generation)
        routes.resetNetwork()
        routes.record(first, generation, 0L, EmbeddedApiFailure(EmbeddedApiFailureKind.TRANSPORT, retryable = true))
        routes.attempted(first, generation)
        assertEquals(listOf(alternate, first), routes.candidates())
        assertNull(routes.state.value.currentHost)
        assertNull(routes.state.value.lines.first().lastFailure)
    }

    @Test
    fun openCircuitsAndEmptyChapterDoNotCreateARetryStorm() {
        val routes = create()
        val generation = routes.currentGeneration()
        routes.record(first, generation, 20L, EmbeddedApiFailure(EmbeddedApiFailureKind.EMPTY_IMAGES))
        assertEquals(first, routes.candidates().first())
        for (host in listOf(first, alternate)) {
            routes.record(host, generation, 20L, EmbeddedApiFailure(EmbeddedApiFailureKind.HTTP, 500, true))
        }
        assertTrue(routes.candidates().isEmpty())
    }

    @Test
    fun favorite500OnlyCoolsFavoritesOnThatHostUntilVerifiedReadSucceeds() {
        val routes = create(first)
        val generation = routes.currentGeneration()
        val failure = EmbeddedApiFailure(EmbeddedApiFailureKind.HTTP, 500, retryable = true)
        routes.record(first, generation, 359L, failure, endpoint = EmbeddedApiEndpoint.FAVORITES)
        assertEquals(listOf(alternate), routes.candidates(endpoint = EmbeddedApiEndpoint.FAVORITES))
        assertEquals(listOf(first, alternate), routes.candidates())
        assertEquals(failure, routes.state.value.lines.first().endpointFailures[EmbeddedApiEndpoint.FAVORITES]?.failure)
        routes.record(first, generation, 400L, null, probe = true)
        assertEquals(listOf(alternate), routes.candidates(endpoint = EmbeddedApiEndpoint.FAVORITES))
        routes.record(first, generation, 586L, null, endpoint = EmbeddedApiEndpoint.FAVORITES)
        assertEquals(first, routes.candidates(endpoint = EmbeddedApiEndpoint.FAVORITES).first())
    }

    @Test
    fun explicitLoginCanRecheckAGloballyCooledHostButNeverAnOpenLoginCircuit() {
        val routes = create(first)
        val generation = routes.currentGeneration()
        val failure = EmbeddedApiFailure(EmbeddedApiFailureKind.TRANSPORT, retryable = true)
        routes.record(first, generation, 20L, failure)
        assertEquals(listOf(alternate), routes.candidates(endpoint = EmbeddedApiEndpoint.LOGIN))
        assertEquals(listOf(first, alternate), routes.candidates(endpoint = EmbeddedApiEndpoint.LOGIN, includeGlobalCooldown = true))
        routes.record(first, generation, 20L, EmbeddedApiFailure(EmbeddedApiFailureKind.ENDPOINT, 500, true),
            endpoint = EmbeddedApiEndpoint.LOGIN)
        assertEquals(listOf(alternate), routes.candidates(endpoint = EmbeddedApiEndpoint.LOGIN, includeGlobalCooldown = true))
    }

    @Test
    fun cooledFavoritesCanRecheckOnlyAHostWithAVerifiedSessionAndOneLeaseAtATime() {
        val routes = create(first)
        val failure = EmbeddedApiFailure(EmbeddedApiFailureKind.HTTP, 500, retryable = true)
        routes.record(first, routes.currentGeneration(), 347L, failure, endpoint = EmbeddedApiEndpoint.FAVORITES)
        val signedHosts = setOf(first)
        assertNull(routes.acquireCooldownProbe(EmbeddedApiEndpoint.FAVORITES, signedHosts))
        assertEquals(EmbeddedApiFailureKind.COOLDOWN,
            routes.unavailableFailure(EmbeddedApiEndpoint.FAVORITES, signedHosts).kind)
        time += 5_000L
        assertNull(routes.acquireCooldownProbe(EmbeddedApiEndpoint.FAVORITES, emptySet()))
        val lease = checkNotNull(routes.acquireCooldownProbe(EmbeddedApiEndpoint.FAVORITES, signedHosts))
        assertEquals(first, lease.host)
        time += 5_000L
        assertNull(routes.acquireCooldownProbe(EmbeddedApiEndpoint.FAVORITES, signedHosts))
        lease.close()
        routes.acquireCooldownProbe(EmbeddedApiEndpoint.FAVORITES, signedHosts)?.use {
            assertEquals(first, it.host)
        } ?: error("lease was not released")
    }

    @Test
    fun releasingAnOldNetworkProbeCannotUnlockTheNewProbe() {
        val routes = create(first)
        val failure = EmbeddedApiFailure(EmbeddedApiFailureKind.HTTP, 500, retryable = true)
        val endpoint = EmbeddedApiEndpoint.TRACKING
        val allowed = setOf(first)
        routes.record(first, routes.currentGeneration(), 20L, failure, endpoint = endpoint)
        time += 5_000L
        val old = checkNotNull(routes.acquireCooldownProbe(endpoint, allowed))
        routes.resetNetwork()
        routes.record(first, routes.currentGeneration(), 20L, failure, endpoint = endpoint)
        time += 5_000L
        val fresh = checkNotNull(routes.acquireCooldownProbe(endpoint, allowed))
        old.close()
        time += 5_000L
        assertNull(routes.acquireCooldownProbe(endpoint, allowed))
        fresh.close()
    }

    @Test
    fun publicSettings500DoesNotCoolSavedFavorites() {
        val routes = create(first)
        val generation = routes.currentGeneration()
        val failure = EmbeddedApiFailure(EmbeddedApiFailureKind.HTTP, 500, retryable = true)
        routes.record(first, generation, 359L, failure, probe = true, endpoint = EmbeddedApiEndpoint.SETTINGS)
        assertEquals(listOf(alternate), routes.candidates(endpoint = EmbeddedApiEndpoint.SETTINGS))
        assertEquals(first, routes.candidates(endpoint = EmbeddedApiEndpoint.FAVORITES).first())
        routes.record(first, generation, 20L, null, probe = true, endpoint = EmbeddedApiEndpoint.SETTINGS)
        assertEquals(first, routes.candidates(endpoint = EmbeddedApiEndpoint.SETTINGS).first())
    }

    @Test
    fun newlyActivatedFavoritesSessionGetsOneImmediateReadLeaseOnThatHost() {
        val routes = create(first)
        val endpoint = EmbeddedApiEndpoint.FAVORITES
        val failure = EmbeddedApiFailure(EmbeddedApiFailureKind.HTTP, 500, retryable = true)
        routes.record(first, routes.currentGeneration(), 20L, failure, endpoint = endpoint)
        routes.noteSessionActivated(first)
        assertNull(routes.acquireCooldownProbe(endpoint, emptySet()))
        checkNotNull(routes.acquireCooldownProbe(endpoint, setOf(first))).use { assertEquals(first, it.host) }
        assertNull(routes.acquireCooldownProbe(endpoint, setOf(first)))
    }

    @Test
    fun serverRetryAfterSurvivesManualSelectionAndCannotBeBypassedByRecheck() {
        val routes = create(first)
        val endpoint = EmbeddedApiEndpoint.FAVORITES
        val failure = EmbeddedApiFailure(EmbeddedApiFailureKind.HTTP, 429, retryAfterMillis = 60_000L)
        routes.record(first, routes.currentGeneration(), 50L, failure, endpoint = endpoint)
        routes.noteSessionActivated(first)
        assertNull(routes.acquireCooldownProbe(endpoint, setOf(first)))
        time += 6_000L
        routes.selectManually(first)
        assertEquals(listOf(alternate), routes.candidates(endpoint = endpoint))
        assertNull(routes.acquireCooldownProbe(endpoint, setOf(first)))
        time += 54_000L
        assertEquals(first, routes.candidates(endpoint = endpoint).first())
    }

    @Test
    fun manualRefreshCanBypassLocalCooldownDelayButStillHonorsServerRetryAfter() {
        val routes = create(first)
        val endpoint = EmbeddedApiEndpoint.FAVORITES
        routes.record(first, routes.currentGeneration(), 50L,
            EmbeddedApiFailure(EmbeddedApiFailureKind.TIMEOUT, retryable = true), endpoint = endpoint)
        assertNull(routes.acquireCooldownProbe(endpoint, setOf(first), bypassDelay = false))
        checkNotNull(routes.acquireCooldownProbe(endpoint, setOf(first), bypassDelay = true)).use {
            assertEquals(first, it.host)
        }
        routes.record(first, routes.currentGeneration(), 50L,
            EmbeddedApiFailure(EmbeddedApiFailureKind.HTTP, 429, retryAfterMillis = 60_000L), endpoint = endpoint)
        assertNull(routes.acquireCooldownProbe(endpoint, setOf(first), bypassDelay = true))
    }

    @Test
    fun allCoolingLinesFallBackToEarliestExpiringUnlessServerHeld() {
        val routes = create(first)
        val endpoint = EmbeddedApiEndpoint.FAVORITES
        routes.record(first, routes.currentGeneration(), 50L,
            EmbeddedApiFailure(EmbeddedApiFailureKind.HTTP, 500, retryable = true), endpoint = endpoint)
        time += 1_000L
        routes.record(alternate, routes.currentGeneration(), 50L,
            EmbeddedApiFailure(EmbeddedApiFailureKind.HTTP, 500, retryable = true), endpoint = endpoint)
        assertTrue(routes.candidates(endpoint = endpoint).isEmpty())
        assertEquals(listOf(first, alternate), routes.candidatesOrLocalFallback(endpoint = endpoint))

        routes.record(first, routes.currentGeneration(), 50L,
            EmbeddedApiFailure(EmbeddedApiFailureKind.HTTP, 429, retryAfterMillis = 60_000L), endpoint = endpoint)
        assertEquals(listOf(alternate), routes.candidatesOrLocalFallback(endpoint = endpoint))
    }

    @Test
    fun mergedEmbeddedApiDomainsIncludesShelfLinesAndExcludesFilteredMirror() {
        val merged = mergedEmbeddedApiDomains(listOf("www.cdnutc.club", "www.cdnutc.me", "www.cdnutc.cc"))
        assertTrue(SHELF_VERIFIED_API_DOMAINS.all { it in merged })
        assertTrue("www.cdnutc.club" in merged)
        assertTrue("www.cdnutc.me" !in merged)
        assertEquals(merged.distinct(), merged)
    }

    @Test
    fun peakEwmaSpikesImmediatelyOnSlowSampleAndBalancesInflightLoad() {
        val routes = create(first)
        val gen = routes.currentGeneration()
        routes.record(alternate, gen, 100L, null)
        routes.record(first, gen, 80L, null)
        assertEquals(listOf(first, alternate), routes.candidates())

        // High in-flight load on `first` shifts new requests to idle `alternate` (Peak EWMA * (1 + inflight)).
        routes.onRequestStarted(first, gen)
        routes.onRequestStarted(first, gen)
        assertEquals(listOf(alternate, first), routes.candidates())
        routes.onRequestFinished(first, gen)
        routes.onRequestFinished(first, gen)
        assertEquals(listOf(first, alternate), routes.candidates())

        // A sudden latency spike on `first` immediately jumps Peak EWMA upward, preferring `alternate`.
        routes.record(first, gen, 1_500L, null)
        assertEquals(listOf(alternate, first), routes.candidates())
    }
}
