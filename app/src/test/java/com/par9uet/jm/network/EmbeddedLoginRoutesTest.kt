package com.par9uet.jm.network

import com.google.gson.JsonParser
import com.par9uet.jm.core.network.OfficialApiSignature
import com.par9uet.jm.core.network.RoutedSessionRequiredException
import com.par9uet.jm.core.model.User
import com.par9uet.jm.storage.CookieStorage
import com.par9uet.jm.storage.DohPreferences
import com.par9uet.jm.storage.DohPreferencesEditor
import com.par9uet.jm.storage.DohSettingsState
import io.github.jukomu.jmcomic.core.constant.JmConstants
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.lang.reflect.Proxy
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class EmbeddedLoginRoutesTest {
    private val primary = "fast.example"
    private val restored = "restored.example"
    private val timestamp = "1700000000"

    @Test fun `stored credentials precede an unverified manual or publicly faster host`() {
        val candidates = listOf(primary, restored)
        val cookie = Cookie.Builder().name("AVS").value("synthetic").hostOnlyDomain(restored).path("/").build()
        assertEquals(restored, selectEmbeddedAuthenticatedHost(candidates, null, null, listOf(cookie)))
        assertEquals(restored, selectEmbeddedAuthenticatedHost(candidates, primary, restored, listOf(cookie)))
        assertEquals(primary, selectEmbeddedAuthenticatedHost(listOf(primary), null, restored, listOf(cookie)))
        assertEquals(null, selectEmbeddedAuthenticatedHost(listOf(primary), null, restored, listOf(cookie), requireStoredSession = true))
    }

    @Test fun `login endpoint cooldown changes the next login without blocking favorite reads`() {
        val routes = EmbeddedDomainPinning(savedHost = primary, manualHost = null, now = { 0L })
        routes.updateCandidates(listOf(primary, restored))
        routes.record(primary, routes.currentGeneration(), 10,
            EmbeddedApiFailure(EmbeddedApiFailureKind.ENDPOINT, 404, retryable = true),
            endpoint = EmbeddedApiEndpoint.LOGIN)
        assertEquals(listOf(restored), routes.candidates(endpoint = EmbeddedApiEndpoint.LOGIN))
        assertEquals(listOf(primary, restored), routes.candidates(endpoint = EmbeddedApiEndpoint.FAVORITES))
    }

    @Test fun `alternate 401 cannot turn a primary server or transport failure into credential recovery`() {
        val alternate = RoutedSessionRequiredException(restored, requestSent = true, replayAllowed = true)
        for (failure in listOf(
            EmbeddedApiFailure(EmbeddedApiFailureKind.HTTP, 500, retryable = true),
            EmbeddedApiFailure(EmbeddedApiFailureKind.TIMEOUT, retryable = true),
        )) {
            val primaryFailure = EmbeddedApiException(failure)
            assertSame(primaryFailure, prioritizeAuthenticatedRouteFailure(primaryFailure, alternate))
        }
        val primary401 = RoutedSessionRequiredException(primary, requestSent = true, replayAllowed = true)
        assertSame(primary401, prioritizeAuthenticatedRouteFailure(primary401, alternate))
    }

    @Test fun `late login results cannot read or replace saved cookies after network change or logout`() {
        var reads = 0
        val storage = object : CookieStorage {
            override val state = MutableStateFlow<List<Cookie>?>(null)
            override fun get(): List<Cookie> {
                reads++
                error("Stale login must stop before touching storage")
            }
            override fun set(cookieStore: List<Cookie>): Boolean = error("Unexpected storage write")
            override fun remove() = Unit
        }
        val settings = object : DohPreferences {
            override val doh = MutableStateFlow(DohSettingsState(enabled = false))
        }
        val editor = Proxy.newProxyInstance(DohPreferencesEditor::class.java.classLoader,
            arrayOf(DohPreferencesEditor::class.java)) { _, _, _ -> error("Unexpected DNS preference change") } as DohPreferencesEditor
        val manager = EmbeddedClientManager(storage, DohManager(settings, editor), EmbeddedUserAgentProvider { null },
            OkHttpClient(), EmbeddedRequestLanguageProvider { null })
        val host = JmConstants.DEFAULT_API_DOMAINS.first()
        val cookie = Cookie.Builder().name("AVS").value("synthetic").hostOnlyDomain(host).path("/").build()

        manager.onNetworkChanged()
        assertFalse(manager.activateCandidateSession(listOf(cookie), null, null, User.create(),
            expectedNetworkGeneration = 0L, expectedClientSessionGeneration = 0L))
        manager.clearSession()
        assertFalse(manager.activateCandidateSession(listOf(cookie), null, null, User.create(),
            expectedNetworkGeneration = 1L, expectedClientSessionGeneration = 0L))
        assertEquals(0, reads)
    }

    @Test fun `public settings probe requires a decrypted nonempty settings object`() {
        val probe = embeddedPublicApiProbeRequest(primary)
        assertEquals("GET", probe.method)
        assertEquals("/setting", probe.url.encodedPath)
        assertNotNull(probe.header("Tokenparam"))
        assertNull(probe.header("Cookie"))
        assertNull(probe.body)
        response(200, encrypted("""{"jm3_version":"2.1.14"}"""), path = "/setting").use { it.validateEmbeddedPublicApiProbe() }
        response(200, encrypted("{}"), path = "/setting").use {
            assertEquals(EmbeddedApiFailureKind.RESPONSE,
                assertThrows(EmbeddedApiException::class.java) { it.validateEmbeddedPublicApiProbe() }.failure.kind)
        }
    }

    @Test fun `public probe warms the production socket without loading or storing session cookies`() {
        var responseCookieWrites = 0
        val business = OkHttpClient.Builder()
            .cookieJar(object : CookieJar {
                override fun loadForRequest(url: HttpUrl): List<Cookie> = listOf(
                    Cookie.Builder().name("AVS").value("synthetic").hostOnlyDomain(url.host).path("/").build(),
                )

                override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                    responseCookieWrites++
                }
            })
            .addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("Authorization", "Bearer synthetic").build())
            }
            .addNetworkInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("X-Test-Business", "present").build())
            }
            .build()
        val detectorDispatcher = Dispatcher()
        val probe = business.forEmbeddedPublicProbe(detectorDispatcher)
        try {
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse.Builder().code(200)
                    .addHeader("Set-Cookie", "AVS=ignore-probe-response; Path=/")
                    .body(encrypted("""{"jm3_version":"2.1.14"}""")).build())
                server.enqueue(MockResponse.Builder().code(200).body("{}").build())
                val settings = Request.Builder().url(server.url("/setting"))
                    .header("Tokenparam", OfficialApiSignature.tokenParam(timestamp)).build()
                probe.newCall(settings).execute().use { it.validateEmbeddedPublicApiProbe() }
                assertEquals(0, responseCookieWrites)
                business.newCall(Request.Builder().url(server.url("/album")).build()).execute().use { it.body.string() }

                val publicRequest = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
                val businessRequest = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
                assertEquals(publicRequest.connectionIndex, businessRequest.connectionIndex)
                assertNull(publicRequest.headers["Cookie"])
                assertNull(publicRequest.headers["Authorization"])
                assertNull(publicRequest.headers["X-Test-Business"])
                assertEquals("AVS=synthetic", businessRequest.headers["Cookie"])
                assertEquals("Bearer synthetic", businessRequest.headers["Authorization"])
                assertEquals("present", businessRequest.headers["X-Test-Business"])
                assertSame(probe.connectionPool, business.connectionPool)
                assertSame(probe.sslSocketFactory, business.sslSocketFactory)
                assertSame(detectorDispatcher, probe.dispatcher)
            }
        } finally {
            business.connectionPool.evictAll()
            business.dispatcher.executorService.shutdown()
            detectorDispatcher.executorService.shutdown()
        }
    }

    @Test fun `preflight skips HTTP 404 and 500 and respects candidate budget before sending credentials`() = runTest {
        val calls = mutableListOf<String>()
        val third = "third.example"
        val winner = selectEmbeddedLoginHost(listOf(primary, restored, third, "unused.example")) { host ->
            calls += host
            delay(10)
            val status = when (host) {
                primary -> 404
                restored -> 500
                else -> 200
            }
            runCatching {
                val body = if (status == 200) encrypted("""{"jm3_version":"2.1.14"}""") else """{"code":$status,"data":[]}"""
                response(status, body, path = "/setting").use { it.validateEmbeddedPublicApiProbe() }
            }.isSuccess
        }
        assertEquals(listOf(primary, restored, third), calls)
        assertEquals(third, winner)
    }

    @Test fun `public API success can qualify explicit login even when anonymous favorite reads fail`() = runTest {
        val failing = "failed.example"
        val now = 10_000L
        val routes = EmbeddedDomainPinning(savedHost = failing, manualHost = null, now = { now })
        routes.updateCandidates(listOf(failing, restored))
        routes.record(restored, routes.currentGeneration(), 10L, null)
        routes.record(failing, routes.currentGeneration(), 10L,
            EmbeddedApiFailure(EmbeddedApiFailureKind.HTTP, 500, retryable = true),
            endpoint = EmbeddedApiEndpoint.FAVORITES)
        val probed = mutableListOf<Pair<String, String>>()
        val postHosts = mutableListOf<String>()
        val currentLines = routes.state.value.lines
        val selected = selectEmbeddedLoginHost(routes.candidates(endpoint = EmbeddedApiEndpoint.LOGIN, includeGlobalCooldown = true)) { host ->
            if (currentLines.any { it.host == host && it.hasRecentProtocolSuccess(now) }) return@selectEmbeddedLoginHost true
            probed += host to embeddedPublicApiProbeRequest(host).url.encodedPath
            false
        }
        selected?.let(postHosts::add)
        assertEquals(listOf(restored), postHosts)
        assertEquals(0, probed.count { (_, path) -> path == "/favorite" })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun `cold login takes first verified probe but preserves an authenticated preference`() = runTest {
        val hosts = listOf(primary, restored)
        suspend fun probe(host: String): Boolean {
            delay(if (host == primary) 1_000 else 10)
            return true
        }
        assertEquals(restored, selectEmbeddedLoginHost(hosts, supported = ::probe))
        assertEquals(10L, currentTime)
        assertEquals(primary, selectEmbeddedLoginHost(hosts, preferredHost = primary, supported = ::probe))
        assertEquals(1_010L, currentTime)
    }

    @Test fun `favorites requires an explicit usable snapshot and recognizes structured inner denial`() {
        requireEmbeddedFavoritePayload(JsonParser.parseString("""{"total":"0","list":[]}"""))
        requireEmbeddedFavoritePayload(JsonParser.parseString("""{"total":1,"list":[{"id":"52"}]}"""))
        for (invalid in listOf("{}", """{"list":[]}""", """{"total":2,"list":[{"id":""}]}""")) {
            val error = assertThrows(EmbeddedApiException::class.java) { requireEmbeddedFavoritePayload(JsonParser.parseString(invalid)) }
            assertEquals(EmbeddedApiFailureKind.RESPONSE, error.failure.kind)
        }
        response(200, encrypted("""{"code":401}""")).use {
            val error = assertThrows(EmbeddedApiException::class.java) { it.validateEmbeddedGet() }
            assertEquals(EmbeddedApiFailureKind.BUSINESS, error.failure.kind)
            assertEquals(401, error.failure.code)
        }
    }

    private fun encrypted(plain: String): String {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(OfficialApiSignature.token(timestamp).toByteArray(), "AES"))
        val data = Base64.getEncoder().encodeToString(cipher.doFinal(plain.toByteArray()))
        return """{"code":200,"data":"$data"}"""
    }

    private fun response(status: Int, body: String, path: String = "/favorite?page=1"): Response =
        Response.Builder().request(Request.Builder().url("https://$primary$path")
            .header("Tokenparam", OfficialApiSignature.tokenParam(timestamp)).build())
            .protocol(Protocol.HTTP_1_1).code(status).message("test").header("Content-Type", "application/json")
            .body(body.toResponseBody("application/json".toMediaType())).build()
}
