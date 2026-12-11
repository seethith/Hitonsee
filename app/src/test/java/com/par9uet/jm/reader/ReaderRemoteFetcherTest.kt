package com.par9uet.jm.reader

import java.io.File
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.Dispatcher
import mockwebserver3.RecordedRequest
import okhttp3.Call
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReaderRemoteFetcherTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val servers = mutableListOf<MockWebServer>()

    @After
    fun tearDown() {
        servers.forEach { server -> runCatching { server.close() } }
    }

    @Test
    fun fastHeadersAndSlowBodyDoNotStartSecondary() = runBlocking {
        val primary = server(
            MockResponse.Builder()
                .code(200)
                .headersDelay(20L, TimeUnit.MILLISECONDS)
                .bodyDelay(500L, TimeUnit.MILLISECONDS)
                .body("PRIMARY")
                .build(),
        )
        val secondary = server(MockResponse.Builder().code(200).body("SECONDARY").build())
        val filesCreated = AtomicInteger()
        val secondaryStarted = AtomicInteger()
        val fetcher = fetcher(
            observer = object : ReaderRemoteObserver {
                override fun onHedgeSecondaryStarted() {
                    secondaryStarted.incrementAndGet()
                }
            },
            filesCreated = filesCreated,
        )

        val result = withTimeout(3_000L) {
            fetcher.fetchHedged(
                primaryUrl = primary.url("/media/photos/1/1.webp").toString(),
                secondaryUrl = secondary.url("/media/photos/1/1.webp").toString(),
                delayMillis = 100L,
                acquirePermit = ::unboundedPermit,
                shouldPreempt = { false },
            )
        }

        assertEquals("PRIMARY", result.file.readText())
        assertEquals(1, primary.requestCount)
        assertEquals(0, secondary.requestCount)
        assertEquals(1, filesCreated.get())
        assertEquals(0, secondaryStarted.get())
    }

    @Test
    fun queuedSecondaryIsNotCountedUntilItsHttpCallIsEnqueued() = runBlocking {
        val primary = server(
            MockResponse.Builder()
                .code(200)
                .headersDelay(150L, TimeUnit.MILLISECONDS)
                .body("PRIMARY")
                .build(),
        )
        val secondary = server(MockResponse.Builder().code(200).body("SECONDARY").build())
        val scheduler = ReaderNetworkScheduler(totalConcurrency = 1, initialBackgroundConcurrency = 1)
        val secondaryStarted = AtomicInteger()
        val fetcher = fetcher(
            observer = object : ReaderRemoteObserver {
                override fun onHedgeSecondaryStarted() {
                    secondaryStarted.incrementAndGet()
                }
            },
        )

        val result = fetcher.fetchHedged(
            primaryUrl = primary.url("/media/photos/queued.webp").toString(),
            secondaryUrl = secondary.url("/media/photos/queued.webp").toString(),
            delayMillis = 50L,
            acquirePermit = {
                scheduler.acquire(
                    isVisible = { true },
                    hasVisibleRequest = { true },
                )
            },
            shouldPreempt = { false },
        )

        assertEquals("PRIMARY", result.file.readText())
        assertEquals(0, secondary.requestCount)
        assertEquals(0, secondaryStarted.get())
    }

    @Test
    fun slowPrimaryHeadersStartSecondaryAndCancelPrimaryCall() = runBlocking {
        val primary = server(
            MockResponse.Builder()
                .code(200)
                .headersDelay(600L, TimeUnit.MILLISECONDS)
                .body("PRIMARY")
                .build(),
        )
        val secondary = server(MockResponse.Builder().code(200).body("SECONDARY").build())
        val calls = ConcurrentHashMap<String, Call>()
        val secondaryStarted = AtomicInteger()
        val fetcher = fetcher(
            observer = object : ReaderRemoteObserver {
                override fun onRequestStarted(
                    url: String,
                    candidate: ReaderRemoteCandidate,
                    call: Call,
                ) {
                    calls[url] = call
                }

                override fun onHedgeSecondaryStarted() {
                    secondaryStarted.incrementAndGet()
                }
            },
        )
        val primaryUrl = primary.url("/media/photos/2/1.webp").toString()

        val result = withTimeout(3_000L) {
            fetcher.fetchHedged(
                primaryUrl = primaryUrl,
                secondaryUrl = secondary.url("/media/photos/2/1.webp").toString(),
                delayMillis = 100L,
                acquirePermit = ::unboundedPermit,
                shouldPreempt = { false },
            )
        }

        assertEquals("SECONDARY", result.file.readText())
        assertEquals(1, secondary.requestCount)
        assertEquals(1, secondaryStarted.get())
        assertTrue(calls.getValue(primaryUrl).isCanceled())
    }

    @Test
    fun recentFasterBodyLetsPrimaryWinLargeImageWithoutReadingTheOtherBody() = runBlocking {
        val body = "X".repeat(512 * 1024)
        val releasePrimary = CountDownLatch(1)
        val primary = MockWebServer().also { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (releasePrimary.await(2, TimeUnit.SECONDS)) MockResponse.Builder().body(body).build()
                    else MockResponse.Builder().code(500).build()
            }
            server.start()
            servers += server
        }
        val secondary = server(MockResponse.Builder().body(body).build())
        val primaryUrl = primary.url("/media/photos/2/1.webp").toString()
        val secondaryUrl = secondary.url("/media/photos/2/1.webp").toString()
        val files = AtomicInteger()
        val calls = ConcurrentHashMap<String, Call>()

        val result = fetcher(callCapturingObserver(calls), files).fetchHedged(
            primaryUrl, secondaryUrl, delayMillis = 75L,
            acquirePermit = ::unboundedPermit, shouldPreempt = { false },
            primaryHeaderGraceMillis = { size ->
                releasePrimary.countDown()
                readerPrimaryHeaderGraceMillis(size, primaryBodyMillis = 200L, alternateBodyMillis = 1_500L)
            },
        )

        assertEquals(primaryUrl, result.url)
        assertEquals(body.length.toLong(), result.file.length())
        assertEquals(1, primary.requestCount)
        assertEquals(1, secondary.requestCount)
        assertEquals(1, files.get())
        assertTrue(calls.getValue(secondaryUrl).isCanceled())
    }

    @Test
    fun expiredGraceUsesOpenedAlternateWithoutLearningItsBufferedTransferRate() = runBlocking {
        val primary = server(MockResponse.Builder().headersDelay(1_500, TimeUnit.MILLISECONDS).body("PRIMARY").build())
        val secondary = server(MockResponse.Builder().body("SECONDARY").build())
        val secondaryUrl = secondary.url("/media/photos/2/1.webp").toString()
        val completedTiming = AtomicReference<ReaderRemoteTiming>()
        val fetcher = fetcher(observer = object : ReaderRemoteObserver {
            override fun onRequestCompleted(
                url: String,
                candidate: ReaderRemoteCandidate,
                timing: ReaderRemoteTiming,
                error: Throwable?,
            ) {
                if (error == null) completedTiming.set(timing)
            }
        })
        val result = fetcher.fetchHedged(
            primary.url("/media/photos/2/1.webp").toString(), secondaryUrl, delayMillis = 50L,
            acquirePermit = ::unboundedPermit, shouldPreempt = { false },
            primaryHeaderGraceMillis = { 100L },
        )

        assertEquals(secondaryUrl, result.url)
        assertEquals(1, secondary.requestCount)
        assertNull(checkNotNull(completedTiming.get()).bodyMillis)
    }

    @Test
    fun immediateHttpFailureFallsBackWithoutWaitingForHedgeDelay() = runBlocking {
        val primary = server(MockResponse.Builder().code(500).build())
        val secondary = server(MockResponse.Builder().code(200).body("SECONDARY").build())
        val fetcher = fetcher()
        val startedAt = System.nanoTime()

        val result = withTimeout(3_000L) {
            fetcher.fetchHedged(
                primaryUrl = primary.url("/media/photos/3/1.webp").toString(),
                secondaryUrl = secondary.url("/media/photos/3/1.webp").toString(),
                delayMillis = 500L,
                acquirePermit = ::unboundedPermit,
                shouldPreempt = { false },
            )
        }
        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

        assertEquals("SECONDARY", result.file.readText())
        assertEquals(1, primary.requestCount)
        assertEquals(1, secondary.requestCount)
        assertTrue("fallback waited for the full hedge delay: ${elapsedMillis}ms", elapsedMillis < 400L)
    }

    @Test
    fun headersTimeoutReleasesPermitAndFallsBack() = runBlocking {
        val primary = server(
            MockResponse.Builder().code(200).headersDelay(1L, TimeUnit.SECONDS).body("PRIMARY").build(),
        )
        val secondary = server(MockResponse.Builder().code(200).body("SECONDARY").build())
        val timedOut = AtomicBoolean()
        val fetcher = fetcher(
            headersTimeoutMillis = 180L,
            observer = object : ReaderRemoteObserver {
                override fun onRequestCompleted(
                    url: String,
                    candidate: ReaderRemoteCandidate,
                    timing: ReaderRemoteTiming,
                    error: Throwable?,
                ) {
                    if (candidate == ReaderRemoteCandidate.PRIMARY) {
                        timedOut.set(error is SocketTimeoutException)
                    }
                }
            },
        )
        val scheduler = ReaderNetworkScheduler(totalConcurrency = 1, initialBackgroundConcurrency = 1)

        val result = withTimeout(2_000L) {
            fetcher.fetchHedged(
                primary.url("/page.webp").toString(),
                secondary.url("/page.webp").toString(),
                delayMillis = 500L,
                acquirePermit = { scheduler.acquire(isVisible = { true }, hasVisibleRequest = { true }) },
                shouldPreempt = { false },
            )
        }

        assertEquals("SECONDARY", result.file.readText())
        assertTrue(timedOut.get())
    }

    @Test
    fun missingEmptyAndExplicitNonImageResponsesFallBack() = runBlocking {
        val responses = listOf(
            MockResponse.Builder().code(404).build(),
            MockResponse.Builder().code(200).body("").build(),
            MockResponse.Builder().code(200).addHeader("Content-Type", "text/html")
                .body("<html>maintenance</html>").build(),
        )
        for (response in responses) {
            val primary = server(response)
            val secondary = server(MockResponse.Builder().body("SECONDARY").build())
            val filesCreated = AtomicInteger()
            val fetcher = fetcher(filesCreated = filesCreated)

            val result = fetcher.fetchHedged(
                primary.url("/page.webp").toString(),
                secondary.url("/page.webp").toString(),
                delayMillis = 500L,
                acquirePermit = ::unboundedPermit,
                shouldPreempt = { false },
            )

            assertEquals("SECONDARY", result.file.readText())
            assertEquals(1, filesCreated.get())
        }
    }

    @Test
    fun invalidHeaderWinnerReopensCanceledMirrorOnlyOnce() = runBlocking {
        val primary = server(
            MockResponse.Builder().headersDelay(200L, TimeUnit.MILLISECONDS).body("INVALID").build(),
        )
        val secondary = server(
            MockResponse.Builder().headersDelay(500L, TimeUnit.MILLISECONDS).body("SECONDARY").build(),
        )
        secondary.enqueue(MockResponse.Builder().body("SECONDARY").build())
        val filesCreated = AtomicInteger()
        val released = AtomicInteger()
        val fetcher = fetcher(
            filesCreated = filesCreated,
            validateTemporary = { file -> check(file.readText() == "SECONDARY") },
        )

        val result = withTimeout(2_000L) {
            fetcher.fetchHedged(
                primary.url("/page.webp").toString(),
                secondary.url("/page.webp").toString(),
                delayMillis = 35L,
                acquirePermit = { ReaderNetworkPermit { released.incrementAndGet() } },
                shouldPreempt = { false },
            )
        }

        assertEquals("SECONDARY", result.file.readText())
        assertEquals(1, primary.requestCount)
        assertEquals(2, secondary.requestCount)
        assertEquals(3, released.get())
        assertEquals(2, filesCreated.get())
        assertEquals(1, temporaryFolder.root.listFiles().orEmpty().count { it.isFile })
    }

    @Test
    fun cancellationDuringBodyClosesCallAndFreesPermit() = runBlocking {
        val server = server(
            MockResponse.Builder().body("PRIMARY").bodyDelay(3L, TimeUnit.SECONDS).build(),
        )
        val filesCreated = AtomicInteger()
        val released = AtomicInteger()
        val calls = ConcurrentHashMap<String, Call>()
        val fetcher = fetcher(observer = callCapturingObserver(calls), filesCreated = filesCreated)
        val url = server.url("/page.webp").toString()
        val load = async(Dispatchers.Default) {
            fetcher.fetch(url, { ReaderNetworkPermit { released.incrementAndGet() } }, { false })
        }
        withTimeout(1_000L) {
            while (filesCreated.get() == 0) delay(5L)
        }

        withTimeout(1_000L) { load.cancelAndJoin() }

        assertTrue(calls.getValue(url).isCanceled())
        assertEquals(1, released.get())
        assertTrue(temporaryFolder.root.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun hedgeCreatesOnlyWinnerFileAndCancelsLoser() = runBlocking {
        val primary = server(
            MockResponse.Builder()
                .code(200)
                .headersDelay(500L, TimeUnit.MILLISECONDS)
                .body("PRIMARY")
                .build(),
        )
        val secondary = server(MockResponse.Builder().code(200).body("SECONDARY").build())
        val calls = ConcurrentHashMap<String, Call>()
        val filesCreated = AtomicInteger()
        val loserCanceled = AtomicInteger()
        val observer = object : ReaderRemoteObserver {
            override fun onRequestStarted(
                url: String,
                candidate: ReaderRemoteCandidate,
                call: Call,
            ) {
                calls[url] = call
            }

            override fun onHedgeLoserCanceled() {
                loserCanceled.incrementAndGet()
            }
        }
        val fetcher = fetcher(observer, filesCreated)
        val primaryUrl = primary.url("/media/photos/4/1.webp").toString()

        val result = fetcher.fetchHedged(
            primaryUrl = primaryUrl,
            secondaryUrl = secondary.url("/media/photos/4/1.webp").toString(),
            delayMillis = 50L,
            acquirePermit = ::unboundedPermit,
            shouldPreempt = { false },
        )

        assertEquals("SECONDARY", result.file.readText())
        assertEquals(1, filesCreated.get())
        assertEquals(1, temporaryFolder.root.listFiles().orEmpty().count { it.isFile })
        assertEquals(1, loserCanceled.get())
        assertTrue(calls.getValue(primaryUrl).isCanceled())
    }

    @Test
    fun backgroundPreemptionReleasesSlotForVisibleHedge() = runBlocking {
        val background = server(
            MockResponse.Builder()
                .code(200)
                .body("x".repeat(256 * 1024))
                .throttleBody(1_024L, 100L, TimeUnit.MILLISECONDS)
                .build(),
        )
        val primary = server(
            MockResponse.Builder()
                .code(200)
                .headersDelay(600L, TimeUnit.MILLISECONDS)
                .body("PRIMARY")
                .build(),
        )
        val secondary = server(MockResponse.Builder().code(200).body("SECONDARY").build())
        val scheduler = ReaderNetworkScheduler(totalConcurrency = 2, initialBackgroundConcurrency = 1)
        val hasVisible = AtomicBoolean(false)
        val calls = ConcurrentHashMap<String, Call>()
        val filesCreated = AtomicInteger()
        val preempted = CompletableDeferred<Unit>()
        val fetcher = fetcher(
            observer = callCapturingObserver(calls),
            filesCreated = filesCreated,
        )
        val backgroundUrl = background.url("/media/photos/background.webp").toString()
        val backgroundJob = async(Dispatchers.Default) {
            try {
                fetcher.fetch(
                    url = backgroundUrl,
                    acquirePermit = {
                        scheduler.acquire(
                            isVisible = { false },
                            hasVisibleRequest = hasVisible::get,
                        )
                    },
                    shouldPreempt = hasVisible::get,
                )
            } catch (_: ReaderBackgroundPreempted) {
                preempted.complete(Unit)
            }
        }
        assertTrue(background.takeRequest(1L, TimeUnit.SECONDS) != null)
        withTimeout(1_000L) {
            while (filesCreated.get() < 1) delay(5L)
        }

        hasVisible.set(true)
        val result = withTimeout(3_000L) {
            fetcher.fetchHedged(
                primaryUrl = primary.url("/media/photos/visible.webp").toString(),
                secondaryUrl = secondary.url("/media/photos/visible.webp").toString(),
                delayMillis = 100L,
                acquirePermit = {
                    scheduler.acquire(
                        isVisible = { true },
                        hasVisibleRequest = hasVisible::get,
                    )
                },
                shouldPreempt = { false },
            )
        }

        assertEquals("SECONDARY", result.file.readText())
        withTimeout(1_000L) { preempted.await() }
        backgroundJob.await()
        assertEquals(1, secondary.requestCount)
        assertTrue(calls.getValue(backgroundUrl).isCanceled())
        assertEquals(2, filesCreated.get())
        assertEquals(1, temporaryFolder.root.listFiles().orEmpty().count { it.isFile })
    }

    @Test
    fun sourceRegistryDeduplicatesPrefetchVisibleAndDownloadConsumers() = runBlocking {
        val server = server(
            MockResponse.Builder()
                .code(200)
                .headersDelay(40L, TimeUnit.MILLISECONDS)
                .bodyDelay(200L, TimeUnit.MILLISECONDS)
                .body("SOURCE")
                .build(),
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val tracker = ReaderVisibleRequestTracker()
        val registry = ReaderInFlightRegistry<String, File>(scope, visibleRequestTracker = tracker)
        val scheduler = ReaderNetworkScheduler(totalConcurrency = 2, initialBackgroundConcurrency = 1)
        val loaderCalls = AtomicInteger()
        val fetcher = fetcher()
        val url = server.url("/media/photos/shared.webp").toString()

        suspend fun load(priority: ReaderRequestPriority): File = registry.request("logical-source", priority) { handle ->
            loaderCalls.incrementAndGet()
            fetcher.fetch(
                url = url,
                acquirePermit = {
                    scheduler.acquire(
                        isVisible = { handle.isVisible },
                        hasVisibleRequest = { handle.hasVisibleRequest },
                    )
                },
                shouldPreempt = { !handle.isVisible && handle.hasVisibleRequest },
            ).getOrThrow().file
        }

        val prefetch = async(Dispatchers.Default) { load(ReaderRequestPriority.PREFETCH) }
        assertTrue(server.takeRequest(1L, TimeUnit.SECONDS) != null)
        val visible = async { load(ReaderRequestPriority.VISIBLE) }
        val download = async { load(ReaderRequestPriority.BACKGROUND) }

        val first = prefetch.await()
        assertSame(first, visible.await())
        assertSame(first, download.await())
        assertEquals(1, loaderCalls.get())
        assertEquals(1, server.requestCount)
        scope.cancel()
    }

    @Test
    fun `mid-stream body stall triggers backup rescue and cleans up slow primary`() = runBlocking {
        val slowBytes = ByteArray(256 * 1024) { 0x2A }
        val fastBytes = ByteArray(32 * 1024) { 0x5B }
        // Primary sends headers immediately (< hedgeDelay) and then crawls at 2 KB/s.
        val slowPrimary = server(
            MockResponse.Builder()
                .code(200)
                .setHeader("Content-Type", "image/webp")
                .body(okio.Buffer().write(slowBytes))
                .throttleBody(bytesPerPeriod = 1_024L, period = 500L, unit = TimeUnit.MILLISECONDS)
                .build(),
        )
        val fastBackup = server(
            MockResponse.Builder()
                .code(200)
                .setHeader("Content-Type", "image/webp")
                .body(okio.Buffer().write(fastBytes))
                .build(),
        )
        val filesCreated = AtomicInteger()
        val permitsOpen = AtomicInteger()
        val fetcher = ReaderRemoteFetcher(
            client = OkHttpClient.Builder()
                .connectTimeout(2L, TimeUnit.SECONDS)
                .readTimeout(4L, TimeUnit.SECONDS)
                .callTimeout(5L, TimeUnit.SECONDS)
                .build(),
            createTemporary = {
                File(
                    temporaryFolder.root,
                    "stall-${filesCreated.incrementAndGet()}.tmp",
                ).apply { createNewFile() }
            },
            discardTemporary = File::delete,
            validateTemporary = { file ->
                check(file.isFile && file.length() > 0L)
                null
            },
            maxSourceBytes = 2L * 1024L * 1024L,
            readChunkBytes = 1_024,
            headersTimeoutMillis = 2_000L,
            bodyStallGraceMillis = 120L,
            bodyStallMinBytesPerSec = 30L * 1024L,
            bodyStallMinRemainingBytes = 64L * 1024L,
        )

        val backupUrl = fastBackup.url("/media/photos/rescue.webp").toString()
        val result = fetcher.fetchHedged(
            primaryUrl = slowPrimary.url("/media/photos/stall.webp").toString(),
            secondaryUrl = backupUrl,
            delayMillis = 1_000L,
            acquirePermit = {
                permitsOpen.incrementAndGet()
                ReaderNetworkPermit { permitsOpen.decrementAndGet() }
            },
            shouldPreempt = { false },
        )

        assertEquals(backupUrl, result.url)
        assertEquals(fastBytes.size.toLong(), result.file.length())
        assertEquals(0, permitsOpen.get())
        // Only the winning temporary file remains on disk; slow primary's partial file was deleted.
        val remainingFiles = temporaryFolder.root.listFiles().orEmpty().toList()
        assertEquals(listOf(result.file), remainingFiles)
    }

    private fun server(response: MockResponse): MockWebServer = MockWebServer().also { server ->
        server.enqueue(response)
        server.start()
        servers += server
    }

    private fun fetcher(
        observer: ReaderRemoteObserver = object : ReaderRemoteObserver {},
        filesCreated: AtomicInteger = AtomicInteger(),
        headersTimeoutMillis: Long = 2_000L,
        validateTemporary: (File) -> Unit = { file -> check(file.isFile && file.length() > 0L) },
    ): ReaderRemoteFetcher = ReaderRemoteFetcher(
        client = OkHttpClient.Builder()
            .connectTimeout(2L, TimeUnit.SECONDS)
            .readTimeout(2L, TimeUnit.SECONDS)
            .callTimeout(3L, TimeUnit.SECONDS)
            .build(),
        createTemporary = {
            File(
                temporaryFolder.root,
                "source-${filesCreated.incrementAndGet()}.tmp",
            ).apply { createNewFile() }
        },
        discardTemporary = File::delete,
        validateTemporary = { file ->
            validateTemporary(file)
            null
        },
        maxSourceBytes = 2L * 1024L * 1024L,
        readChunkBytes = 1_024,
        observer = observer,
        headersTimeoutMillis = headersTimeoutMillis,
    )

    private fun callCapturingObserver(calls: ConcurrentHashMap<String, Call>) =
        object : ReaderRemoteObserver {
            override fun onRequestStarted(
                url: String,
                candidate: ReaderRemoteCandidate,
                call: Call,
            ) {
                calls[url] = call
            }
        }

    private suspend fun unboundedPermit(): ReaderNetworkPermit = ReaderNetworkPermit {}
}
