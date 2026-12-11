package com.par9uet.jm.network

import android.content.SharedPreferences
import java.net.InetAddress

data class DohCacheEntry(
    val ips: List<String>,
    val expiresAtMillis: Long,
)

interface DohCacheStore {
    fun loadAll(): Map<String, DohCacheEntry>
    fun put(host: String, entry: DohCacheEntry)
    fun clear()
}

/**
 * Lightweight SharedPreferences-backed DNS cache for cold-start Stale-While-Revalidate (SWR).
 * Stores only resolved IP literals + expiry epoch millis, bounded to [MAX_ENTRIES] hosts.
 */
class SharedPreferencesDohCacheStore(
    private val prefs: SharedPreferences,
) : DohCacheStore {
    override fun loadAll(): Map<String, DohCacheEntry> {
        val raw = runCatching { prefs.all }.getOrNull() ?: return emptyMap()
        val result = linkedMapOf<String, DohCacheEntry>()
        for ((host, value) in raw) {
            val encoded = value as? String ?: continue
            val parsed = decode(encoded) ?: continue
            result[host.lowercase()] = parsed
        }
        return result
    }

    override fun put(host: String, entry: DohCacheEntry) {
        val key = host.lowercase()
        val validIps = entry.ips.mapNotNull { ip ->
            val trimmed = ip.trim()
            if (trimmed.isNotEmpty() && isSafeIpLiteral(trimmed)) trimmed else null
        }.distinct()
        if (validIps.isEmpty()) return
        val editor = prefs.edit()
        val existing = runCatching { prefs.all }.getOrNull().orEmpty()
        if (existing.size >= MAX_ENTRIES && key !in existing) {
            val oldestKey = existing.entries
                .mapNotNull { (k, v) -> decode(v as? String ?: return@mapNotNull null)?.let { k to it.expiresAtMillis } }
                .minByOrNull { it.second }
                ?.first
            if (oldestKey != null) editor.remove(oldestKey)
        }
        editor.putString(key, "${entry.expiresAtMillis}|${validIps.joinToString(",")}")
        editor.apply()
    }

    override fun clear() {
        prefs.edit().clear().apply()
    }

    private fun decode(encoded: String): DohCacheEntry? {
        val sep = encoded.indexOf('|')
        if (sep <= 0 || sep >= encoded.lastIndex) return null
        val expiresAt = encoded.substring(0, sep).toLongOrNull() ?: return null
        val ips = encoded.substring(sep + 1)
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() && isSafeIpLiteral(it) }
            .distinct()
        if (ips.isEmpty()) return null
        return DohCacheEntry(ips = ips, expiresAtMillis = expiresAt)
    }

    private fun isSafeIpLiteral(ip: String): Boolean {
        val looksLikeIp = ip.matches(IPV4_REGEX) || ip.contains(':')
        if (!looksLikeIp) return false
        return runCatching { InetAddress.getByName(ip) }.isSuccess
    }

    private companion object {
        const val MAX_ENTRIES = 128
        val IPV4_REGEX = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}$")
    }
}
