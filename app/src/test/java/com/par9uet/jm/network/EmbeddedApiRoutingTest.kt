package com.par9uet.jm.network

import com.par9uet.jm.core.network.OfficialApiSignature
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import okio.GzipSink
import okio.buffer
import okhttp3.FormBody
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.net.SocketTimeoutException
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class EmbeddedApiRoutingTest {
    private val primary = "first.example"
    private val alternate = "second.example"
    private val candidates = listOf(primary, alternate)
    private var clock = 1_000L
    private val routes = EmbeddedDomainPinning(null, null, now = { clock }).apply { updateCandidates(candidates) }
    private val visited = CopyOnWriteArrayList<Pair<String, String>>()
    private val server = MockWebServer()
    private lateinit var client: OkHttpClient
    private var timeoutHost: String? = null

    @Before
    fun start() {
        server.start()
        client = OkHttpClient.Builder().retryOnConnectionFailure(false).followRedirects(false)
            .addInterceptor(EmbeddedApiRoutingInterceptor(routes, { candidates }))
            .addInterceptor { chain ->
                val request = chain.request()
                visited += request.url.host to request.url.encodedPath
                if (request.url.host == timeoutHost) throw SocketTimeoutException("simulated read inactivity")
                val local = server.url(request.url.encodedPath).newBuilder().encodedQuery(request.url.encodedQuery).build()
                chain.proceed(request.newBuilder().header("X-Test-Host", request.url.host).url(local).build())
            }
            .build()
    }

    @After
    fun close() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
        server.close()
    }

    @Test
    fun validFirstRouteIsTheOnlyAttempt() {
        dispatch { json(it, """{"data":123}""") }
        client.newCall(embeddedApiGet(primary, "setting")).execute().use { assertEquals(200, it.code) }
        assertEquals(listOf(primary to "/setting"), visited.toList())
        assertEquals(primary, routes.state.value.preferredHost)
    }

    @Test
    fun gzipIsDecodedBeforeEnvelopeInspection() {
        dispatch { request ->
            assertEquals("gzip", request.headers["Accept-Encoding"])
            val encoded = cipherPayload(request, "{\"img_host\":\"image.example\"}")
            val compressed = Buffer()
            GzipSink(compressed).buffer().use { it.writeUtf8("""{"code":200,"data":"$encoded"}""") }
            MockResponse.Builder().code(200).addHeader("Content-Encoding", "gzip").body(compressed).build()
        }
        val request = embeddedApiGet(primary, "setting").newBuilder().header("Accept-Encoding", "gzip, deflate").build()
        client.newCall(request).execute().use { assertEquals(200, it.code) }
        assertEquals(listOf(primary), visited.map { it.first })
    }

    @Test
    fun authenticatedOperationStaysOnItsVerifiedHost() {
        val routed = client.newBuilder().apply {
            interceptors()[0] = EmbeddedApiRoutingInterceptor(
                routes,
                { candidates },
                authenticatedHost = { alternate },
            )
        }.build()
        dispatch { reply(500, "temporary") }
        assertThrows(EmbeddedApiException::class.java) {
            routed.newCall(embeddedApiGet(primary, "setting")).execute().close()
        }
        assertEquals(listOf(alternate), visited.map { it.first })
    }

    @Test
    fun timeoutSwitchesRouteAndReportsFailure() {
        timeoutHost = primary
        dispatch { json(it, """{"data":123}""") }
        client.newCall(embeddedApiGet(primary, "setting")).execute().close()
        assertEquals(candidates, visited.map { it.first })
        assertEquals(EmbeddedApiFailureKind.TIMEOUT, routes.state.value.lines.first().lastFailure?.kind)
        assertEquals(alternate, routes.state.value.preferredHost)
    }

    @Test
    fun http500SwitchesRoute() {
        dispatch { if (it.host() == primary) reply(500, "backend unavailable") else json(it, "{}") }
        client.newCall(embeddedApiGet(primary, "setting")).execute().close()
        assertEquals(candidates, visited.map { it.first })
        val line = routes.state.value.lines.first()
        assertEquals(500, line.endpointFailures[EmbeddedApiEndpoint.SETTINGS]?.failure?.code)
        assertEquals(null, line.lastFailure)
    }

    @Test
    fun htmlForum404FallsBackWithoutPoisoningTheWholeApiHost() {
        routes.record(primary, routes.currentGeneration(), 20L, null)
        dispatch { request ->
            if (request.host() == primary && request.url.encodedPath == "/forum") {
                reply(404, "<!doctype html><html>server page</html>")
            } else {
                json(request, """{"total":0,"list":[]}""")
            }
        }
        val forum = embeddedApiGet(primary, "forum") { addQueryParameter("mode", "all") }
        client.newCall(forum).execute().use { assertEquals(200, it.code) }
        client.newCall(forum).execute().close()
        client.newCall(embeddedApiGet(primary, "setting")).execute().close()
        assertEquals(listOf(primary, alternate, alternate, primary), visited.map { it.first })
        assertEquals(0, routes.state.value.lines.first().failures)
    }

    @Test
    fun jsonNotFoundStaysA404AndDropsUntrustedErrorText() {
        dispatch { reply(404, """{"code":404,"msg":"private response"}""") }
        client.newCall(embeddedApiGet(primary, "forum")).execute().use {
            assertEquals(404, it.code)
            assertEquals("""{"code":404}""", it.body.string())
        }
        assertEquals(listOf(primary), visited.map { it.first })
    }

    @Test
    fun markup401IsAnEndpointFailureRatherThanAnAccountRejection() {
        dispatch { reply(401, "<html>unexpected gateway response</html>") }
        val routed = client.newBuilder().apply {
            interceptors()[0] = EmbeddedApiRoutingInterceptor(routes, { candidates }, authenticatedHost = { primary })
        }.build()
        val get = embeddedApiGet(primary, "favorite")
        val failedRead = assertThrows(EmbeddedApiException::class.java) { routed.newCall(get).execute().close() }
        assertEquals(EmbeddedApiFailureKind.ENDPOINT, failedRead.failure.kind)
        val post = get.newBuilder().post(FormBody.Builder().add("id", "42").build()).build()
        val failedWrite = assertThrows(EmbeddedApiException::class.java) { routed.newCall(post).execute().close() }
        assertEquals(EmbeddedApiFailureKind.ENDPOINT, failedWrite.failure.kind)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun retryAfterOnAnAuthenticatedReadDoesNotRequestAnotherHost() {
        dispatch { MockResponse.Builder().code(503).addHeader("Retry-After", "60").body("busy").build() }
        client.newCall(embeddedApiGet(primary, "favorite")).execute().use { assertEquals(503, it.code) }
        assertEquals(listOf(primary), visited.map { it.first })
    }

    @Test
    fun subscription500DoesNotCoolAlbumOrFavoritesOnTheSameHost() {
        val routed = client.newBuilder().apply {
            interceptors()[0] = EmbeddedApiRoutingInterceptor(routes, { candidates }, authenticatedHost = { primary })
        }.build()
        dispatch { reply(500, "temporary") }
        assertThrows(EmbeddedApiException::class.java) {
            routed.newCall(embeddedApiGet(primary, "album_sertracking")).execute().close()
        }
        assertEquals(listOf(alternate), routes.candidates(endpoint = EmbeddedApiEndpoint.TRACKING))
        assertTrue(primary in routes.candidates(endpoint = EmbeddedApiEndpoint.ALBUM))
        assertTrue(primary in routes.candidates(endpoint = EmbeddedApiEndpoint.FAVORITES))
    }

    @Test
    fun albumRetryCanRecoverWhileAllKnownAlbumLinesAreCooling() {
        val endpoint = EmbeddedApiEndpoint.ALBUM
        for (host in candidates) {
            routes.record(host, routes.currentGeneration(), 400L,
                EmbeddedApiFailure(EmbeddedApiFailureKind.HTTP, 500, retryable = true), endpoint = endpoint)
        }
        val request = embeddedApiGet(primary, "album") { addQueryParameter("id", "42") }
        val blocked = assertThrows(EmbeddedApiException::class.java) { client.newCall(request).execute().close() }
        assertEquals(EmbeddedApiFailureKind.COOLDOWN, blocked.failure.kind)
        assertEquals(0, visited.size)
        clock += 5_000L
        dispatch { json(it, """{"id":"42"}""") }
        client.newCall(request).execute().use { assertEquals(200, it.code) }
        val recovered = visited.single().first
        assertEquals(listOf(recovered), routes.candidates(endpoint = endpoint))
    }

    @Test
    fun authoritativeFavoritesPageRequiresExplicitFolderCatalog() {
        dispatch { request ->
            val data = if (request.host() == primary) """{"list":[],"total":"0"}"""
            else """{"list":[],"total":"0","folder_list":[]}"""
            json(request, data)
        }
        client.newCall(embeddedApiGet(primary, "favorite") { addQueryParameter("page", "1") })
            .execute().use { assertEquals(200, it.code) }
        assertEquals(candidates, visited.map { it.first })
        assertEquals(EmbeddedApiFailureKind.RESPONSE,
            routes.state.value.lines.first().endpointFailures[EmbeddedApiEndpoint.FAVORITES]?.failure?.kind)
    }

    @Test
    fun malformedForumPayloadFallsBackToAValidEmptyPage() {
        dispatch { request ->
            json(request, if (request.host() == primary) "{}" else """{"total":"0","list":[]}""")
        }
        client.newCall(embeddedApiGet(primary, "forum")).execute().use { assertEquals(200, it.code) }
        assertEquals(candidates, visited.map { it.first })
    }

    @Test
    fun htmlAndInvalidCiphertextAreClassifiedAsResponseFailures() {
        dispatch { if (it.host() == primary) reply(200, "<html>other site</html>")
            else reply(200, """{"code":200,"data":"not-an-encrypted-result"}""") }
        val failure = assertThrows(EmbeddedApiException::class.java) {
            client.newCall(embeddedApiGet(primary, "setting")).execute().close()
        }
        assertEquals(EmbeddedApiFailureKind.RESPONSE, failure.failure.kind)
        assertEquals(candidates, visited.map { it.first })
    }

    @Test
    fun businessRejectionDoesNotFailOverUnlessItIsTransient() {
        dispatch { reply(200, """{"code":401,"data":null}""") }
        client.newCall(embeddedApiGet(primary, "setting")).execute().close()
        assertEquals(listOf(primary), visited.map { it.first })
        assertEquals(EmbeddedApiFailureKind.BUSINESS, routes.state.value.lines.first().lastFailure?.kind)
        assertEquals(0, routes.state.value.lines.first().failures)
    }

    @Test
    fun allRoutesFailWithinAvailableAttemptBudget() {
        dispatch { reply(500, "fail") }
        val failure = assertThrows(EmbeddedApiException::class.java) {
            client.newCall(embeddedApiGet(primary, "setting")).execute().close()
        }
        assertEquals(500, failure.failure.code)
        assertEquals(candidates, visited.map { it.first })
    }

    @Test
    fun postDoesNotReplayEvenWhenHttp503AsksForImmediateRetry() {
        dispatch {
            MockResponse.Builder().code(503).addHeader("Retry-After", "0").body("busy").build()
        }
        val request = embeddedApiGet(primary, "favorite").newBuilder()
            .post(FormBody.Builder().add("id", "42").build()).build()
        client.newCall(request).execute().use { assertEquals(503, it.code) }
        assertEquals(listOf(primary to "/favorite"), visited.toList())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun loginPostReceivingHtml404IsNeverReplayed() {
        dispatch { reply(404, "<html>unexpected script</html>") }
        val request = embeddedApiGet(primary, "login").newBuilder()
            .post(FormBody.Builder().add("username", "placeholder").build()).build()
        client.newCall(request).execute().use {
            assertEquals(404, it.code)
            assertEquals("""{"code":404}""", it.body.string())
        }
        assertEquals(listOf(primary to "/login"), visited.toList())
        assertEquals(listOf(alternate), routes.candidates(endpoint = EmbeddedApiEndpoint.LOGIN))
        assertEquals(candidates, routes.candidates())
    }

    @Test
    fun readEndpointRecoversAfterPhotoFailure() = runBlocking {
        dispatch { if (it.url.encodedPath == "/chapter") reply(500, "temporary")
            else json(it, """{"id":"42","total_page":1,"scramble_id":"7","images":["001.webp"]}""") }
        val result = EmbeddedChapterReader(client, routes).load("42") as EmbeddedChapterLoad.Images
        assertEquals("7", result.scrambleId)
        assertEquals(1, result.images.size)
        assertEquals(listOf(primary to "/chapter", primary to "/comic_read"), visited.toList())
    }

    @Test
    fun validPhotoUsesSdkScrambleTemplateAndSkipsReadFallback() = runBlocking {
        dispatch {
            if (it.url.encodedPath == "/chapter") json(it, """{"id":"42","images":["001.webp"]}""")
            else reply(200, "<script>var scramble_id = 246810;</script>")
        }
        val result = EmbeddedChapterReader(client, routes).load("42") as EmbeddedChapterLoad.Images
        assertEquals("246810", result.scrambleId)
        assertEquals(listOf(primary to "/chapter", primary to "/chapter_view_template"), visited.toList())
    }

    @Test
    fun slowPhotoOverlapsTemplateOnTheSameHost() = runBlocking {
        val template = CountDownLatch(1)
        dispatch { request ->
            if (request.url.encodedPath == "/chapter") {
                if (template.await(3, TimeUnit.SECONDS)) json(request, """{"id":"42","images":["001.webp"]}""")
                else reply(500, "template did not overlap")
            } else {
                template.countDown()
                reply(200, "<script>var scramble_id = 246810;</script>")
            }
        }
        val result = EmbeddedChapterReader(client, routes).load("42") as EmbeddedChapterLoad.Images
        assertEquals("246810", result.scrambleId)
        assertEquals(listOf(primary to "/chapter", primary to "/chapter_view_template"), visited.toList())
    }

    @Test
    fun upstreamMissingComicSentinelDoesNotCountAsBadCiphertext() = runBlocking {
        dispatch { reply(200, """{"code":200,"data":[]}""") }
        assertEquals(EmbeddedChapterLoad.Empty(false), EmbeddedChapterReader(client, routes).load("42"))
        assertEquals(4, visited.size)
        assertEquals(0, routes.state.value.lines.first().failures)
        assertNull(routes.state.value.lines.first().lastFailure)
    }

    @Test
    fun genuinelyEmptyChapterDoesNotPenalizeOrProbeOtherRoute() = runBlocking {
        dispatch { json(it, """{"id":"42","total_page":0,"images":null}""") }
        assertEquals(EmbeddedChapterLoad.Empty(false, confirmedZero = true), EmbeddedChapterReader(client, routes).load("42"))
        assertEquals(listOf(primary to "/chapter", primary to "/comic_read"), visited.toList())
        assertEquals(0, routes.state.value.lines.first().failures)
    }

    @Test
    fun emptyImagesWithoutPageCountFailOverWithinTheSameOpen() = runBlocking {
        routes.record(primary, routes.currentGeneration(), 5, null, endpoint = EmbeddedApiEndpoint.FAVORITES)
        dispatch { request ->
            assertEquals("no-cache, no-store", request.headers["Cache-Control"])
            if (request.host() == primary) {
                json(request, """{"id":"42","images":[]}""")
            } else {
                json(request, """{"id":"42","scramble_id":8,"images":["002.webp"]}""")
            }
        }
        val reader = EmbeddedChapterReader(client, routes)
        val result = reader.load("42") as EmbeddedChapterLoad.Images
        assertEquals("002.webp", result.images.single().filename())
        assertEquals(listOf(primary to "/chapter", primary to "/comic_read", alternate to "/chapter"), visited.toList())
        assertEquals(primary, routes.candidates(endpoint = EmbeddedApiEndpoint.FAVORITES).first())
        assertNull(routes.state.value.lines.first().lastFailure)

        visited.clear()
        assertTrue(reader.load("42") is EmbeddedChapterLoad.Images)
        assertEquals(listOf(alternate to "/chapter"), visited.toList())
    }

    @Test
    fun emptyImagesForAnotherChapterAreAnInvalidResponse() = runBlocking {
        dispatch { request -> json(request, """{"id":"41","total_page":0,"images":[]}""") }
        val result = EmbeddedChapterReader(client, routes).load("42") as EmbeddedChapterLoad.Failed
        assertEquals(listOf(EmbeddedApiFailureKind.RESPONSE), result.failures.map { it.kind })
        assertEquals(4, visited.size)
    }

    @Test
    fun anAmbiguousEmptyCanCheckAnEligibleCoolingAlternate() = runBlocking {
        routes.record(alternate, routes.currentGeneration(), 10,
            EmbeddedApiFailure(EmbeddedApiFailureKind.TIMEOUT, retryable = true), endpoint = EmbeddedApiEndpoint.CHAPTER)
        clock += 6_000L
        assertEquals(listOf(primary), routes.candidates(endpoint = EmbeddedApiEndpoint.CHAPTER))
        dispatch { request ->
            if (request.host() == primary) json(request, """{"id":"42","images":[]}""")
            else json(request, """{"id":"42","scramble_id":8,"images":["002.webp"]}""")
        }
        assertTrue(EmbeddedChapterReader(client, routes).load("42") is EmbeddedChapterLoad.Images)
        assertEquals(listOf(primary to "/chapter", primary to "/comic_read", alternate to "/chapter"), visited.toList())
        assertEquals(alternate, routes.candidates(endpoint = EmbeddedApiEndpoint.CHAPTER).first())
    }

    @Test
    fun oneZeroPageResultDoesNotSettleAnUnverifiedChapter() = runBlocking {
        dispatch { request ->
            when {
                request.host() == alternate -> json(request, """{"id":"42","scramble_id":8,"images":["002.webp"]}""")
                request.url.encodedPath == "/chapter" -> json(request, """{"id":"42","total_page":0,"images":[]}""")
                else -> reply(404, """{"code":404}""")
            }
        }
        assertTrue(EmbeddedChapterReader(client, routes).load("42") is EmbeddedChapterLoad.Images)
        assertEquals(listOf(primary to "/chapter", primary to "/comic_read", alternate to "/chapter"), visited.toList())
    }

    @Test
    fun aChapterRetryAfterDoesNotTriggerASecondReadingPathOnThatHost() = runBlocking {
        dispatch { request ->
            if (request.host() == primary) MockResponse.Builder().code(503).addHeader("Retry-After", "30").build()
            else json(request, """{"id":"42","scramble_id":8,"images":["002.webp"]}""")
        }
        assertTrue(EmbeddedChapterReader(client, routes).load("42") is EmbeddedChapterLoad.Images)
        assertEquals(listOf(primary to "/chapter", alternate to "/chapter"), visited.toList())
        assertEquals(listOf(alternate), routes.candidates(endpoint = EmbeddedApiEndpoint.CHAPTER))
    }

    @Test
    fun reportedPageCountTriggersUncachedAlternateRead() = runBlocking {
        dispatch {
            if (it.host() == primary) {
                json(it, """{"id":"42","total_page":12,"images":[]}""")
            } else {
                json(it, """{"id":"42","scramble_id":8,"images":["002.webp"]}""")
            }
        }
        val result = EmbeddedChapterReader(client, routes).load("42") as EmbeddedChapterLoad.Images
        assertEquals("8", result.scrambleId)
        assertEquals("002.webp", result.images.single().filename())
        assertEquals(listOf(primary to "/chapter", primary to "/comic_read", alternate to "/chapter"), visited.toList())
    }

    @Test
    fun bothReadingEndpointsReportFailuresWithinTwoHosts() = runBlocking {
        dispatch { if (it.url.encodedPath == "/chapter") reply(500, "down")
            else reply(200, """{"code":503,"data":null}""") }
        val result = EmbeddedChapterReader(client, routes).load("42") as EmbeddedChapterLoad.Failed
        assertEquals(setOf(EmbeddedApiFailureKind.HTTP, EmbeddedApiFailureKind.BUSINESS), result.failures.map { it.kind }.toSet())
        assertEquals(4, visited.size)
    }

    @Test
    fun staleKeepAliveDropOnAuthenticatedGetRetriesOnceWithoutCoolingHost() {
        var attempts = 0
        val routed = OkHttpClient.Builder().retryOnConnectionFailure(false).followRedirects(false)
            .addInterceptor(EmbeddedApiRoutingInterceptor(routes, { candidates }, authenticatedHost = { primary }))
            .addInterceptor { chain ->
                val request = chain.request()
                attempts++
                if (attempts == 1) throw java.io.EOFException("unexpected end of stream")
                val local = server.url(request.url.encodedPath).newBuilder().encodedQuery(request.url.encodedQuery).build()
                chain.proceed(request.newBuilder().url(local).build())
            }
            .build()
        try {
            dispatch { json(it, """{"img_host":"image.example"}""") }
            routed.newCall(embeddedApiGet(primary, "setting")).execute().use { assertEquals(200, it.code) }
            assertEquals(2, attempts)
            assertEquals(0, routes.state.value.lines.first().failures)
        } finally {
            routed.dispatcher.executorService.shutdown()
            routed.connectionPool.evictAll()
        }
    }

    @Test
    fun staggeredHedgedGetRacesSecondaryWhenPrimaryStallsAndNeverHedgesPost() {
        val primaryStarted = CountDownLatch(1)
        val releasePrimary = CountDownLatch(1)
        val hedgedVisited = CopyOnWriteArrayList<String>()
        val rawClient = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .addInterceptor { chain ->
                val req = chain.request()
                val host = req.url.host
                hedgedVisited += host
                if (host == primary) {
                    primaryStarted.countDown()
                    releasePrimary.await(3, TimeUnit.SECONDS)
                }
                val local = server.url(req.url.encodedPath).newBuilder().encodedQuery(req.url.encodedQuery).build()
                chain.proceed(req.newBuilder().url(local).header("X-Test-Host", host).build())
            }
            .build()
        val hedgedClient = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .addInterceptor(
                EmbeddedApiRoutingInterceptor(
                    routes = routes,
                    sdkDomains = { candidates },
                    hedgeCallFactory = { req -> rawClient.newCall(req) },
                    coldStartHedgeDelayMs = 40L,
                    warmHedgeDelayMs = 80L,
                ),
            )
            .addInterceptor { chain ->
                val req = chain.request()
                val host = req.url.host
                hedgedVisited += host
                val local = server.url(req.url.encodedPath).newBuilder().encodedQuery(req.url.encodedQuery).build()
                chain.proceed(req.newBuilder().url(local).header("X-Test-Host", host).build())
            }
            .build()
        try {
            dispatch { req ->
                val tag = if (req.host() == alternate) "alternate-win" else "primary-win"
                json(req, """{"img_host":"$tag"}""")
            }
            hedgedClient.newCall(embeddedApiGet(primary, "setting")).execute().use { resp ->
                assertEquals(200, resp.code)
                assertTrue(primaryStarted.await(1, TimeUnit.SECONDS))
                assertTrue(alternate in hedgedVisited)
            }

            // POST must NEVER be hedged (only 1 single attempt on the current preferred host).
            hedgedVisited.clear()
            releasePrimary.countDown()
            val postReq = embeddedApiGet(primary, "favorite").newBuilder()
                .post(FormBody.Builder().add("id", "42").build())
                .build()
            hedgedClient.newCall(postReq).execute().use { assertEquals(200, it.code) }
            assertEquals(listOf(alternate), hedgedVisited.toList())
        } finally {
            releasePrimary.countDown()
            hedgedClient.dispatcher.executorService.shutdown()
            hedgedClient.connectionPool.evictAll()
            rawClient.dispatcher.executorService.shutdown()
            rawClient.connectionPool.evictAll()
        }
    }

    private fun dispatch(block: (RecordedRequest) -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = block(request)
        }
    }

    private fun RecordedRequest.host(): String? = headers["X-Test-Host"]

    private fun reply(code: Int, body: String): MockResponse =
        MockResponse.Builder().code(code).body(body).build()

    private fun json(request: RecordedRequest, payload: String): MockResponse =
        reply(200, """{"code":200,"data":"${cipherPayload(request, payload)}"}""")

    private fun cipherPayload(request: RecordedRequest, payload: String): String {
        val timestamp = requireNotNull(request.headers["Tokenparam"]).substringBefore(',')
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(OfficialApiSignature.token(timestamp).toByteArray(), "AES"))
        return Base64.getEncoder().encodeToString(cipher.doFinal(payload.toByteArray()))
    }
}
