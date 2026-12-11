package com.par9uet.jm.network

import com.par9uet.jm.data.models.PROXY_MODE_HTTP
import com.par9uet.jm.data.models.PROXY_MODE_SOCKS
import com.par9uet.jm.data.models.PROXY_MODE_SYSTEM
import com.par9uet.jm.storage.DohSettingsState
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Test

class AppProxySelectorTest {
    private val targetUri = URI.create("https://www.cdnbea.net/setting")

    @Test
    fun selectsHttpAndSocksProxiesAndBypassesLoopback() {
        var state = DohSettingsState(
            proxyMode = PROXY_MODE_HTTP,
            proxyHost = "127.0.0.1",
            proxyPort = 7890,
        )
        val systemProxy = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("10.0.0.2", 8080))
        val fallback = object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> = listOf(systemProxy)
            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
        }
        val selector = AppProxySelector(
            settingsProvider = { state },
            systemFallback = { fallback },
        )

        val httpProxy = selector.select(targetUri).single()
        assertEquals(Proxy.Type.HTTP, httpProxy.type())
        val httpAddr = httpProxy.address() as InetSocketAddress
        assertEquals("127.0.0.1", httpAddr.hostString)
        assertEquals(7890, httpAddr.port)

        // Loopback targets always bypass proxy.
        assertEquals(listOf(Proxy.NO_PROXY), selector.select(URI.create("http://127.0.0.1:8080/health")))
        assertEquals(listOf(Proxy.NO_PROXY), selector.select(URI.create("http://localhost:8080/health")))

        // Hot-switch to SOCKS5.
        state = state.copy(proxyMode = PROXY_MODE_SOCKS, proxyHost = "proxy.local", proxyPort = 1080)
        val socksProxy = selector.select(targetUri).single()
        assertEquals(Proxy.Type.SOCKS, socksProxy.type())
        val socksAddr = socksProxy.address() as InetSocketAddress
        assertEquals("proxy.local", socksAddr.hostString)
        assertEquals(1080, socksAddr.port)

        // Hot-switch back to System.
        state = state.copy(proxyMode = PROXY_MODE_SYSTEM)
        assertEquals(listOf(systemProxy), selector.select(targetUri))

        // Invalid host falls back cleanly to system proxy.
        state = state.copy(proxyMode = PROXY_MODE_HTTP, proxyHost = "   ", proxyPort = 7890)
        assertEquals(listOf(systemProxy), selector.select(targetUri))
    }
}
