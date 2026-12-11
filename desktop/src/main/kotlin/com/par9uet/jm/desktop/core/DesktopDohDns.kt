package com.par9uet.jm.desktop.core

import com.par9uet.jm.network.DohPacketParser
import com.par9uet.jm.network.DohServer
import com.par9uet.jm.network.resolveDohServer
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Pure-JVM DNS-over-HTTPS resolver reusing `:shared-core`'s [DohServer] and [DohPacketParser].
 */
class DesktopDohDns(
    private val settingsProvider: () -> DesktopSettings,
) : Dns {
    private data class CacheEntry(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long,
    )

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    private val bootstrapClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .callTimeout(4, TimeUnit.SECONDS)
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
        return runCatching {
            val server = currentServer()
            val records = queryType(server, hostname, DohPacketParser.TYPE_A)
            if (records.isEmpty()) throw UnknownHostException("DoH 无 A 记录: $hostname")
            val ttlMs = (records.minOf { it.ttlSeconds }.coerceIn(60L, 1800L)) * 1000L
            val addresses = records.map { it.address }
            cache[key] = CacheEntry(addresses, now + ttlMs)
            addresses
        }.getOrElse { err ->
            DesktopLog.error("DoH", "解析 $hostname 降级到系统 DNS", err)
            Dns.SYSTEM.lookup(hostname)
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
