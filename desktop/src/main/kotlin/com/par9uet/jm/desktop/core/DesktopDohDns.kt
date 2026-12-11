package com.par9uet.jm.desktop.core

import com.par9uet.jm.network.DohPacketParser
import com.par9uet.jm.network.DohServer
import com.par9uet.jm.network.resolveDohServer
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Pure-JVM DNS-over-HTTPS resolver reusing `:shared-core`'s [DohServer] and [DohPacketParser]:
 * - Connects DIRECT (`Proxy.NO_PROXY`) to domestic DoH endpoints so Windows WinHTTP/WPAD or overseas proxies
 *   never stall DNS queries.
 * - Single-flight deduplication per hostname so 12 concurrent cover loads send only ONE DoH query.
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

    private val bootstrapClient: OkHttpClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .dispatcher(Dispatcher().apply {
            maxRequests = 32
            maxRequestsPerHost = 16
        })
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .callTimeout(2500, TimeUnit.MILLISECONDS)
        .dns { host ->
            val server = currentServer()
            if (server.bootstrapHost != null &&
                host.equals(server.bootstrapHost, ignoreCase = true) &&
                server.bootstrapIps.isNotEmpty()
            ) {
                server.bootstrapIps.map(InetAddress::getByName)
            } else {
                Dns.SYSTEM.lookup(host)
            }
        }
        .build()

    fun clearCache() {
        cache.clear()
    }

    fun currentServer(): DohServer {
        val s = settingsProvider()
        return resolveDohServer(s.dohServerId, "自定义 DoH", s.customDohUrl)
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val settings = settingsProvider()
        if (!settings.dohEnabled) return Dns.SYSTEM.lookup(hostname)
        // Skip IP literals or localhost
        if (hostname == "localhost" || hostname.all { it.isDigit() || it == '.' || it == ':' }) {
            return Dns.SYSTEM.lookup(hostname)
        }
        val key = "${currentServer().id}:${hostname.lowercase()}"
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
            runCatching {
                val server = currentServer()
                val records = queryType(server, hostname, DohPacketParser.TYPE_A)
                if (records.isEmpty()) throw UnknownHostException("DoH 无 A 记录: $hostname")
                val ttlMs = (records.minOf { it.ttlSeconds }.coerceIn(60L, 1800L)) * 1000L
                val addresses = records.map { it.address }
                cache[key] = CacheEntry(addresses, recheckedNow + ttlMs)
                addresses
            }.getOrElse { err ->
                DesktopLog.error("DoH", "解析 $hostname 降级到系统 DNS", err)
                val fallback = Dns.SYSTEM.lookup(hostname)
                if (fallback.isNotEmpty()) {
                    cache[key] = CacheEntry(fallback, recheckedNow + 30_000L)
                }
                fallback
            }
        }
    }

    private fun queryType(server: DohServer, hostname: String, type: Int) =
        bootstrapClient.newCall(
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
