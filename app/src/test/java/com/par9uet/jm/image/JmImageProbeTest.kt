package com.par9uet.jm.image

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import okio.ByteString.Companion.decodeHex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class JmImageProbeTest {
    private val client = OkHttpClient.Builder()
        .connectTimeout(1L, TimeUnit.SECONDS)
        .readTimeout(1L, TimeUnit.SECONDS)
        .build()

    @Test
    fun rangeGetChecksDownloadedImagePrefixAndMeasuresTtfb() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(
                MockResponse.Builder().code(206)
                    .addHeader("Content-Type", "image/jpeg")
                    .addHeader("Content-Range", "bytes 0-11/640000")
                    .body(Buffer().write("ffd8ffe000104a4649460001".decodeHex()))
                    .build(),
            )

            val result = probeJmImage(client, server.url("/media/albums/example.jpg"))

            assertEquals(JmImageProbeOutcome.IMAGE, result.outcome)
            assertNotNull(result.ttfbMillis)
            val request = server.takeRequest(1L, TimeUnit.SECONDS)!!
            assertEquals("GET", request.method)
            assertEquals("bytes=0-31", request.headers["Range"])
            assertEquals("identity", request.headers["Accept-Encoding"])
            assertNull(request.headers["Cookie"])
        }
    }

    @Test
    fun missingResourceInvalidContentAndServerFailureHaveDistinctOutcomes() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().code(404).build())
            server.enqueue(MockResponse.Builder().code(416).build())
            server.enqueue(MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 8-16/128").build())
            server.enqueue(
                MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 0-3/128").body("html").build(),
            )
            server.enqueue(MockResponse.Builder().code(503).build())
            val url = server.url("/media/albums/example.jpg")

            assertEquals(JmImageProbeOutcome.RESOURCE_UNAVAILABLE, probeJmImage(client, url).outcome)
            assertEquals(JmImageProbeOutcome.RANGE_UNSUPPORTED, probeJmImage(client, url).outcome)
            assertEquals(JmImageProbeOutcome.RANGE_UNSUPPORTED, probeJmImage(client, url).outcome)
            assertEquals(JmImageProbeOutcome.INVALID_CONTENT, probeJmImage(client, url).outcome)
            assertEquals(JmImageProbeOutcome.HOST_FAILURE, probeJmImage(client, url).outcome)
        }
    }

    @Test
    fun ignoredRangeReturnsBeforeDownloadingFullResponse() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(
                MockResponse.Builder().code(200).body("x".repeat(64 * 1024))
                    .bodyDelay(2L, TimeUnit.SECONDS)
                    .build(),
            )

            val result = withTimeout(1_000L) {
                probeJmImage(client, server.url("/media/photos/1/example.webp"))
            }

            assertEquals(JmImageProbeOutcome.RANGE_UNSUPPORTED, result.outcome)
            assertNull(result.ttfbMillis)
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun probeTimeoutIsAHostFailure() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().headersDelay(1L, TimeUnit.SECONDS).build())
            val shortTimeoutClient = client.newBuilder().readTimeout(150L, TimeUnit.MILLISECONDS).build()

            val probe = probeJmImage(shortTimeoutClient, server.url("/media/albums/example.jpg"))

            assertEquals(JmImageProbeOutcome.HOST_FAILURE, probe.outcome)
        }
    }
}
