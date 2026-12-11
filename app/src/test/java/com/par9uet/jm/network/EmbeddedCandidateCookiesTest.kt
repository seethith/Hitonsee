package com.par9uet.jm.network

import java.net.CookieManager
import java.net.CookiePolicy
import okhttp3.Cookie
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.JavaNetCookieJar
import org.junit.Assert.*
import org.junit.Test

class EmbeddedCandidateCookiesTest {
    private val url = "https://api.example.com/login".toHttpUrl()
    private val headers = Headers.Builder()
        .add("Set-Cookie", "AVS=anonymous; Domain=example.com; Path=/")
        .add("Set-Cookie", "__cflb=affinity; Path=/; Secure")
        .add("Content-Type", "application/json")
        .build()
    private val loginToken = Cookie.Builder().name("AVS").value("authenticated")
        .domain(url.host).path("/").build()

    private fun loginCookies(responseHeaders: Headers): List<Cookie> {
        val manager = CookieManager(null, CookiePolicy.ACCEPT_ALL)
        val jar = JavaNetCookieJar(manager)
        // BridgeInterceptor saves response headers before SDK login writes JSON `s`.
        manager.put(url.toUri(), mapOf("Set-Cookie" to responseHeaders.values("Set-Cookie")))
        jar.saveFromResponse(url, listOf(loginToken))
        return jar.loadForRequest(url)
    }

    @Test fun parentDomainTokenCanNeverOverrideTheExactLoginHost() {
        val parentToken = Cookie.Builder().name("AVS").value("anonymous")
            .domain("example.com").path("/").build()
        val cookies = listOf(parentToken, loginToken)
        assertEquals(2, cookies.count { it.name == "AVS" })
        for (order in listOf(cookies, cookies.reversed())) {
            assertEquals("authenticated", embeddedCookiesForRequest(order, url, listOf(url.host))
                .single { it.name == "AVS" }.value)
        }
    }

    @Test fun filteringHeadersLeavesOnlyJsonSessionAndPreservesAffinity() {
        val filtered = headers.withoutEmbeddedSessionCookie()
        assertEquals("application/json", filtered["Content-Type"])
        val cookies = loginCookies(filtered)
        assertEquals(1, cookies.count { it.name == "AVS" })
        assertEquals("affinity", cookies.single { it.name == "__cflb" }.value)
        assertEquals("authenticated", embeddedCookiesForRequest(cookies, url, listOf(url.host))
            .single { it.name == "AVS" }.value)
    }
}
