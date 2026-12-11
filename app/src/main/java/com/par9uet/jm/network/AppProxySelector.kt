package com.par9uet.jm.network

import com.par9uet.jm.storage.DohPreferences
import com.par9uet.jm.storage.DohSettingsState
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/**
 * Dynamic process-wide [ProxySelector] allowing hot-switching between system proxy, standalone
 * HTTP proxy, and standalone SOCKS5 proxy without rebuilding any [okhttp3.OkHttpClient].
 */
class AppProxySelector internal constructor(
    private val settingsProvider: () -> DohSettingsState,
    private val systemFallback: () -> ProxySelector? = { ProxySelector.getDefault() },
) : ProxySelector() {
    constructor(dohPreferences: DohPreferences) : this(
        settingsProvider = { dohPreferences.doh.value },
    )

    override fun select(uri: URI?): List<Proxy> {
        if (uri == null) return listOf(Proxy.NO_PROXY)
        val targetHost = uri.host?.lowercase()
        if (targetHost == null || isLoopbackHost(targetHost)) {
            return listOf(Proxy.NO_PROXY)
        }
        val state = settingsProvider()
        val mode = state.proxyMode.trim().lowercase()
        val host = state.proxyHost.trim()
        val port = state.proxyPort
        if (host.isNotBlank() && port in 1..65535) {
            when (mode) {
                MODE_HTTP -> return listOf(
                    Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(host, port)),
                )
                MODE_SOCKS -> return listOf(
                    Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved(host, port)),
                )
            }
        }
        val fallback = systemFallback()
        if (fallback != null && fallback !== this) {
            val selected = runCatching { fallback.select(uri) }.getOrNull()
            if (!selected.isNullOrEmpty()) return selected
        }
        return listOf(Proxy.NO_PROXY)
    }

    override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
        val mode = settingsProvider().proxyMode.trim().lowercase()
        if (mode != MODE_HTTP && mode != MODE_SOCKS) {
            val fallback = systemFallback()
            if (fallback != null && fallback !== this) {
                runCatching { fallback.connectFailed(uri, sa, ioe) }
            }
        }
    }

    private fun isLoopbackHost(host: String): Boolean =
        host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]"

    private companion object {
        const val MODE_HTTP = "http"
        const val MODE_SOCKS = "socks"
    }
}
