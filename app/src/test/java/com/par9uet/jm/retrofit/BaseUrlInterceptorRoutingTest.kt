package com.par9uet.jm.retrofit

import com.par9uet.jm.retrofit.interceptor.BaseUrlInterceptor
import com.par9uet.jm.storage.ApiEndpointPreference
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BaseUrlInterceptorRoutingTest {
    @Test
    fun followsSharedRankedEndpointsAndReportsOutcomes() {
        val visited = mutableListOf<String>()
        val outcomes = mutableListOf<Triple<String, Long, Boolean>>()
        val pref = object : ApiEndpointPreference {
            override val apiEndpoint = MutableStateFlow("https://www.cdnbea.net")
        }
        val interceptor = BaseUrlInterceptor(
            apiEndpointPreference = pref,
            rankedEndpoints = { listOf("https://www.cdnhth.net", "https://www.cdnhjk.net") },
            onEndpointOutcome = { host, latencyMs, succeeded ->
                outcomes += Triple(host, latencyMs, succeeded)
            },
        )
        val client = OkHttpClient.Builder()
            .addInterceptor(interceptor)
            .addInterceptor { chain ->
                val req = chain.request()
                val host = req.url.host
                visited += host
                if (host == "www.cdnhth.net") throw IOException("simulated timeout")
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("ok".toResponseBody())
                    .build()
            }
            .build()

        client.newCall(Request.Builder().url("https://www.cdnbea.net/setting").build()).execute().use {
            assertEquals(200, it.code)
        }
        assertEquals(listOf("www.cdnhth.net", "www.cdnhjk.net"), visited)
        assertEquals(2, outcomes.size)
        assertEquals("www.cdnhth.net", outcomes[0].first)
        assertEquals(false, outcomes[0].third)
        assertEquals("www.cdnhjk.net", outcomes[1].first)
        assertEquals(true, outcomes[1].third)
        assertTrue(outcomes[1].second >= 0L)
    }
}
