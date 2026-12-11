package com.par9uet.jm.network

import com.google.gson.JsonParser
import com.par9uet.jm.core.network.FavoriteHttpCacheTrace
import com.par9uet.jm.core.network.FavoriteHttpResponseSource
import com.par9uet.jm.core.network.FavoriteUpstreamCacheStatus
import com.par9uet.jm.core.network.NetworkTestOperation
import com.par9uet.jm.core.network.NetworkTestTrace
import com.par9uet.jm.core.network.OfficialApiSignature
import com.par9uet.jm.storage.CookieStorage
import com.par9uet.jm.storage.DohPreferences
import com.par9uet.jm.storage.DohPreferencesEditor
import com.par9uet.jm.storage.DohSettingsState
import io.github.jukomu.jmcomic.api.model.FavoriteQuery
import io.github.jukomu.jmcomic.core.constant.JmConstants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class EmbeddedFavoriteRequestTest {
    private val host = "authenticated.example"

    @Test fun `routed favorite reads send explicit scope sort and revalidation directives`() {
        val visited = mutableListOf<Request>()
        val client = OkHttpClient.Builder()
            .addInterceptor(EmbeddedApiRoutingInterceptor(null, { listOf(host) }, fixedHost = host) { request, trusted ->
                request.withEmbeddedFavoriteReadOptions(trusted)
            })
            .addInterceptor { chain ->
                val request = chain.request()
                visited += request
                val query = request.url
                val compatible = query.queryParameter("folder_id") == "0" && query.queryParameter("o") == "mr"
                val body = if (compatible) encryptedPage() else """{"code":500}"""
                val status = if (compatible) 200 else 500
                val metadata = responseBuilder(request, status).build()
                responseBuilder(request, status).networkResponse(metadata)
                    .header("Age", "91").header("CF-Cache-Status", "hit").body(body.toResponseBody()).build()
            }.build()

        val original = Request.Builder().url("https://$host/favorite?page=1")
            .header("Tokenparam", OfficialApiSignature.tokenParam(TIMESTAMP)).build()
        client.newCall(original).execute().use { assertEquals(200, it.code) }
        assertEquals(1, visited.size)
        val request = visited.single()
        assertEquals(setOf("page", "folder_id", "o"), request.url.queryParameterNames)
        assertEquals("1", request.url.queryParameter("page"))
        assertEquals("0", request.url.queryParameter("folder_id"))
        assertEquals("mr", request.url.queryParameter("o"))
        assertTrue(request.cacheControl.noCache)
        assertTrue(request.cacheControl.noStore)
        assertNull(request.body)
        val observation = NetworkTestTrace.events.value.first { it.operation == NetworkTestOperation.FAVORITES }
        assertEquals(1, observation.favoritePage)
        assertEquals(FavoriteHttpCacheTrace(FavoriteHttpResponseSource.NETWORK, 91, FavoriteUpstreamCacheStatus.HIT), observation.favoriteHttpCache)
    }

    @Test fun `routed trace distinguishes a revalidated response and discards invalid cache headers`() {
        val client = OkHttpClient.Builder()
            .addInterceptor(EmbeddedApiRoutingInterceptor(null, { listOf(host) }, fixedHost = host))
            .addInterceptor { chain ->
                val request = chain.request()
                responseBuilder(request, 200)
                    .networkResponse(responseBuilder(request, 304).build())
                    .cacheResponse(responseBuilder(request, 200).build())
                    .header("Age", "91,91")
                    .header("CF-Cache-Status", "HIT; private detail")
                    .header("X-Cache", "HIT from private.cache.example")
                    .body(encryptedPage().toResponseBody()).build()
            }.build()
        val original = Request.Builder().url("https://$host/favorite?page=1")
            .header("Tokenparam", OfficialApiSignature.tokenParam(TIMESTAMP)).build()
        NetworkTestTrace.withFavoriteReadOnlyCheck {
            client.newCall(original).execute().use { assertEquals(200, it.code) }
        }

        val observation = NetworkTestTrace.events.value.first { it.operation == NetworkTestOperation.FAVORITES_CHECK }
        assertEquals(FavoriteHttpCacheTrace(FavoriteHttpResponseSource.REVALIDATED_LOCAL_CACHE, null, null), observation.favoriteHttpCache)
    }

    @Test fun `revalidation preserves explicit pagination and sort`() {
        val explicit = Request.Builder().url("https://$host/favorite?page=3&folder_id=42&o=mp")
            .header("Cache-Control", "max-age=60").build()
        val request = explicit.withEmbeddedFavoriteReadOptions(listOf(host))
        assertEquals(explicit.url, request.url)
        assertEquals(listOf("no-cache, no-store"), request.headers("Cache-Control"))
    }

    @Test fun `update sort uses explicit wire value and comparison leaves route health unchanged`() {
        val alternate = "other.example"
        val candidates = listOf(host, alternate)
        val routes = EmbeddedDomainPinning(host, null).apply {
            updateCandidates(candidates)
            attempted(host, currentGeneration())
            record(host, currentGeneration(), latencyMs = 150, failure = null, endpoint = EmbeddedApiEndpoint.FAVORITES)
        }
        val visited = mutableListOf<Request>()
        var status = 200
        val client = OkHttpClient.Builder()
            .addInterceptor(EmbeddedApiRoutingInterceptor(routes, { candidates }) { request, trusted ->
                request.withEmbeddedFavoriteReadOptions(trusted)
            })
            .addInterceptor { chain ->
                val request = chain.request().also(visited::add)
                val timestamp = checkNotNull(request.header("Tokenparam")).substringBefore(',')
                responseBuilder(request, status).body(encryptedPage(timestamp).toResponseBody()).build()
            }.build()
        val query = FavoriteQuery.Builder().folderId(7).page(2).build()
        val request = embeddedFavoriteRequest(query, EmbeddedFavoriteSort.UPDATE_TIME).forOptionalFavoriteRead(alternate)
        client.newCall(request).execute().use { assertEquals(200, it.code) }

        val sent = visited.single()
        assertEquals(alternate, sent.url.host)
        assertEquals("7", sent.url.queryParameter("folder_id"))
        assertEquals("2", sent.url.queryParameter("page"))
        assertEquals("mp", sent.url.queryParameter("o"))
        assertTrue(sent.cacheControl.noCache && sent.cacheControl.noStore)
        assertEquals(host, routes.state.value.currentHost)
        assertEquals(host, routes.candidates(endpoint = EmbeddedApiEndpoint.FAVORITES).first())
        assertNull(routes.state.value.lines.single { it.host == alternate }.lastSuccessAt)

        val healthAfterSuccess = routes.state.value
        status = 503
        assertThrows(EmbeddedApiException::class.java) { client.newCall(request).execute().close() }
        assertEquals(healthAfterSuccess, routes.state.value)
    }

    @Test fun `membership proof is a signed fresh read requiring the exact host session and an explicit boolean`() {
        val request = embeddedFavoriteMembershipRequest(host, 42)
        assertEquals("GET", request.method)
        assertEquals("/album", request.url.encodedPath)
        assertEquals(setOf("id"), request.url.queryParameterNames)
        assertEquals("42", request.url.queryParameter("id"))
        val timestamp = checkNotNull(request.header("Tokenparam")).substringBefore(',')
        assertEquals(OfficialApiSignature.token(timestamp), request.header("Token"))
        assertTrue(request.cacheControl.noCache && request.cacheControl.noStore)

        val session = Cookie.Builder().name("AVS").value("example-session").hostOnlyDomain(host).path("/").secure().build()
        val foreignSession = Cookie.Builder().name("AVS").value("foreign").hostOnlyDomain("other.example").path("/").secure().build()
        request.requireOptionalFavoriteSession(listOf(session))
        for (cookies in listOf(emptyList(), listOf(foreignSession))) {
            assertThrows(EmbeddedApiException::class.java) { request.requireOptionalFavoriteSession(cookies) }
        }
        assertThrows(EmbeddedApiException::class.java) {
            request.newBuilder().url(request.url.newBuilder().host("other.example").build()).build()
                .requireOptionalFavoriteSession(listOf(foreignSession))
        }

        fun membership(json: String) = parseEmbeddedFavoriteMembership(JsonParser.parseString(json), 42)
        assertEquals(true, membership("""{"id":42,"is_favorite":true}"""))
        assertEquals(false, membership("""{"id":"42","is_favorite":false}"""))
        for (json in listOf(
            """{"id":41,"is_favorite":true}""", """{"id":42,"is_favorite":0}""",
            """{"id":42,"is_favorite":"false"}""", """{"id":42}""", "[]",
        )) assertNull(membership(json))
    }

    @Test fun `only one alternate snapshot with saved same account sessions is available per primary snapshot`() = runBlocking {
        val primary = JmConstants.DEFAULT_API_DOMAINS[0]
        val alternate = JmConstants.DEFAULT_API_DOMAINS[1]
        fun session(host: String) = Cookie.Builder().name("AVS").value("test-session").hostOnlyDomain(host).path("/").build()
        val storage = object : CookieStorage {
            override val state = MutableStateFlow<List<Cookie>?>(listOf(session(primary), session(alternate)))
            override fun get(): List<Cookie> = state.value.orEmpty()
            override fun isBoundToAccount(accountId: Int): Boolean = accountId == 17
            override fun set(cookieStore: List<Cookie>): Boolean = error("Unexpected session write")
            override fun remove() = error("Unexpected session revocation")
        }
        val settings = object : DohPreferences {
            override val doh = MutableStateFlow(DohSettingsState(enabled = false))
        }
        val editor = Proxy.newProxyInstance(DohPreferencesEditor::class.java.classLoader,
            arrayOf(DohPreferencesEditor::class.java)) { _, _, _ -> error("Unexpected DNS preference change") } as DohPreferencesEditor
        val manager = EmbeddedClientManager(storage, DohManager(settings, editor), EmbeddedUserAgentProvider { null },
            OkHttpClient(), EmbeddedRequestLanguageProvider { null })
        val client = AuthenticatedEmbeddedClient(manager, object : AuthenticatedRequestGate {
            override suspend fun awaitReady() = Unit
            override suspend fun <T> run(block: suspend () -> T): T = error("Unbound comparison tried to execute a request")
        })

        assertNull(client.withAlternateFavoriteReadSnapshot(17) { error("Primary snapshot required") })
        client.withFavoriteReadSnapshot {
            assertNull(client.withAlternateFavoriteReadSnapshot(18) { error("Account mismatch") })
            assertNull(client.getFavoriteMembership(42))
            assertEquals("comparison", client.withAlternateFavoriteReadSnapshot(17) {
                assertNull(client.withAlternateFavoriteReadSnapshot(17) { error("Nested comparison") })
                assertNull(client.getFavoriteMembership(42))
                "comparison"
            })
            assertNull(client.withAlternateFavoriteReadSnapshot(17) { error("Comparison budget exhausted") })
        }
        storage.state.value = listOf(session(primary))
        client.withFavoriteReadSnapshot {
            assertNull(client.withAlternateFavoriteReadSnapshot(17) { error("Alternate has no exact cookie") })
        }
    }

    @Test fun `explicit cache evidence invalidates album membership proof`() {
        val request = embeddedFavoriteMembershipRequest(host, 42)
        val timestamp = checkNotNull(request.header("Tokenparam")).substringBefore(',')
        val encoded = encryptedData("""{"id":42,"is_favorite":false}""", timestamp)
        fun response() = responseBuilder(request, 200).body(encoded.toResponseBody())
        response().build().use { assertEquals(false, it.readEmbeddedFavoriteMembership(42)) }
        val cached = listOf(
            response().header("Age", "1").build(),
            response().header("CF-Cache-Status", "HIT").build(),
            response().cacheResponse(responseBuilder(request, 200).build()).build(),
        )
        cached.forEach { it.use { assertNull(it.readEmbeddedFavoriteMembership(42)) } }
    }

    @Test fun `other paths untrusted hosts cleartext and writes keep their existing policy`() {
        val write = Request.Builder().url("https://$host/favorite")
            .post(FormBody.Builder().add("aid", "1").build()).build()
        val foreign = Request.Builder().url("https://foreign.example/favorite?page=1").build()
        val cleartext = Request.Builder().url("http://$host/favorite?page=1").build()
        val otherPath = Request.Builder().url("https://$host/favorite_folder").build()
        for (request in listOf(write, foreign, cleartext, otherPath)) {
            assertSame(request, request.withEmbeddedFavoriteReadOptions(listOf(host)))
        }
    }

    private fun encryptedPage(timestamp: String = TIMESTAMP): String =
        encryptedData("""{"total":"0","list":[],"folder_list":[]}""", timestamp)

    private fun encryptedData(payload: String, timestamp: String): String {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(OfficialApiSignature.token(timestamp).toByteArray(), "AES"))
        return """{"code":200,"data":"${Base64.getEncoder().encodeToString(cipher.doFinal(payload.toByteArray()))}"}"""
    }

    private fun responseBuilder(request: Request, status: Int): Response.Builder =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("synthetic")

    private companion object { const val TIMESTAMP = "1700000000" }
}
