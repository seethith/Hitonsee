package com.par9uet.jm.desktop.core

import com.par9uet.jm.network.DOH_SERVER_CUSTOM
import com.par9uet.jm.network.DohPacketParser
import com.par9uet.jm.network.DohServer
import com.par9uet.jm.network.builtinDohServers
import com.par9uet.jm.network.resolveDohServer
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Pure-JVM DNS-over-HTTPS resolver reusing `:shared-core`'s [DohServer] and [DohPacketParser]:
 * - Connects DIRECT (`Proxy.NO_PROXY`) to domestic built-in DoH endpoints so Windows WinHTTP/WPAD
 *   never stalls DNS queries; custom overseas DoH endpoints honor the user's configured proxy.
 * - Single-flight deduplication per hostname so 12 concurrent cover loads send only ONE DoH query.
 * - Automatic failover across built-in domestic DoH providers (Tencent <-> AliDNS); system DNS
 *   fallback is never cached so poisoned IPs never stick for 30s.
 */
class DesktopDohDns(
    private val settingsProvider: () -> DesktopSettings,
) : Dns {
    private data class CacheEntry(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long,
    )

    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val inFlightLocks = ConcurrentHashMap<String, Any>()

    private val bootstrapDns = Dns { host ->
        val candidates = buildList {
            add(currentServer())
            addAll(builtinDohServers)
        }
        val matched = candidates.firstOrNull { server ->
            server.bootstrapHost != null &&
                host.equals(server.bootstrapHost, ignoreCase = true) &&
                server.bootstrapIps.isNotEmpty()
        }
        if (matched != null) {
            matched.bootstrapIps.map(InetAddress::getByName)
        } else {
            Dns.SYSTEM.lookup(host)
        }
    }

    private val directBootstrapClient: OkHttpClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .dispatcher(Dispatcher().apply {
            maxRequests = 32
            maxRequestsPerHost = 16
        })
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .callTimeout(2500, TimeUnit.MILLISECONDS)
        .dns(bootstrapDns)
        .build()

    private val customProxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            val s = settingsProvider()
            return when (s.proxyMode) {
                DesktopProxyMode.NONE -> listOf(Proxy.NO_PROXY)
                DesktopProxyMode.HTTP -> {
                    val host = s.proxyHost.trim()
                    if (host.isBlank() || s.proxyPort !in 1..65535) listOf(Proxy.NO_PROXY)
                    else listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress(host, s.proxyPort)))
                }
                DesktopProxyMode.SOCKS -> {
                    val host = s.proxyHost.trim()
                    if (host.isBlank() || s.proxyPort !in 1..65535) listOf(Proxy.NO_PROXY)
                    else listOf(Proxy(Proxy.Type.SOCKS, InetSocketAddress(host, s.proxyPort)))
                }
            }
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: java.io.IOException?) {
            DesktopLog.error("DoH", "自定义 DoH 代理连接失败: $uri", ioe)
        }
    }

    private val customBootstrapClient: OkHttpClient = directBootstrapClient.newBuilder()
        .proxy(null)
        .proxySelector(customProxySelector)
        .build()

    fun clearCache() {
        cache.clear()
    }

    fun currentServer(): DohServer {
        val s = settingsProvider()
        return resolveDohServer(s.dohServerId, "自定义 DoH", s.customDohUrl)
    }

    private fun failoverServers(primary: DohServer): List<DohServer> {
        val list = ArrayList<DohServer>(4)
        list += primary
        // Distinct built-in failover providers (e.g., Tencent <-> AliDNS)
        val seenEndpoints = mutableSetOf(primary.endpointUrl)
        for (builtin in builtinDohServers) {
            if (builtin.id != primary.id && seenEndpoints.add(builtin.endpointUrl)) {
                list += builtin
            }
        }
        return list
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val settings = settingsProvider()
        if (!settings.dohEnabled) return Dns.SYSTEM.lookup(hostname)
        // Skip IP literals or localhost
        if (hostname == "localhost" || hostname.all { it.isDigit() || it == '.' || it == ':' }) {
            return Dns.SYSTEM.lookup(hostname)
        }
        val primary = currentServer()
        val key = "${primary.id}:${hostname.lowercase()}"
        val now = System.currentTimeMillis()
        cache[key]?.let { entry ->
            if (entry.expiresAtMs > now && entry.addresses.isNotEmpty()) {
                return entry.addresses
            }
        }

        // Single-flight per hostname: avoids 12-way DoH thundering herd on Windows/macOS cold start
        val lock = inFlightLocks.computeIfAbsent(key) { Any() }
        return synchronized(lock) {
            val recheckedNow = System.currentTimeMillis()
            cache[key]?.let { entry ->
                if (entry.expiresAtMs > recheckedNow && entry.addresses.isNotEmpty()) {
                    return@synchronized entry.addresses
                }
            }
            var lastError: Throwable? = null
            for (server in failoverServers(primary)) {
                val result = runCatching {
                    val records = queryType(server, hostname, DohPacketParser.TYPE_A)
                    if (records.isEmpty()) throw UnknownHostException("DoH 无 A 记录: $hostname")
                    records
                }
                val records = result.getOrNull()
                if (records != null) {
                    val ttlMs = (records.minOf { it.ttlSeconds }.coerceIn(60L, 1800L)) * 1000L
                    val addresses = records.map { it.address }
                    cache[key] = CacheEntry(addresses, recheckedNow + ttlMs)
                    return@synchronized addresses
                }
                lastError = result.exceptionOrNull()
            }
            DesktopLog.error("DoH", "所有 DoH 解析 $hostname 均失败，临时回退系统 DNS（不缓存）", lastError)
            Dns.SYSTEM.lookup(hostname)
        }
    }

    private fun queryType(server: DohServer, hostname: String, type: Int) =
        (if (server.id == DOH_SERVER_CUSTOM) customBootstrapClient else directBootstrapClient).newCall(
            Request.Builder()
                .url(server.endpointUrl)
                .header("Accept", "application/dns-message")
                .post(buildDnsQuery(hostname, type).toRequestBody("application/dns-message".toMediaType()))
                .build()
        ).execute().use { resp ->
            if (!resp.isSuccessful) throw UnknownHostException("DoH HTTP ${resp.code}")
            val bytes = resp.body.bytes()
            DohPacketParser.parse(bytes, type)
        }

    private fun buildDnsQuery(hostname: String, type: Int): ByteArray {
        val out = ByteArrayOutputStream()
        // Header: ID=0, Flags=0x0100 (RD), QDCOUNT=1, AN/NS/AR=0
        out.write(byteArrayOf(0x00, 0x00, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
        hostname.trimEnd('.').split('.').forEach { label ->
            val bytes = label.toByteArray(Charsets.US_ASCII)
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0x00)
        // QTYPE & QCLASS(IN)
        out.write((type shr 8) and 0xff)
        out.write(type and 0xff)
        out.write(0x00)
        out.write(DohPacketParser.CLASS_IN)
        return out.toByteArray()
    }
}
