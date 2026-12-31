package com.par9uet.jm.image

import io.github.jukomu.jmcomic.core.constant.JmConstants
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Official image CDN hosts verified by JMComic-Shelf (`lines.rs`), prioritized ahead of the
 * remaining SDK defaults so high-availability `jmapiproxy2.cc` / `jmapiproxy1.cc` mirrors are
 * never truncated out of the active candidate pool.
 */
val SHELF_VERIFIED_IMAGE_HOSTS: List<String> = listOf(
    "cdn-msp2.jmapiproxy2.cc",
    "cdn-msp.jmapiproxy2.cc",
    "cdn-msp3.jmapiproxy2.cc",
    "cdn-msp2.jmapiproxy1.cc",
    "cdn-msp3.jmapiproxy1.cc",
    "cdn-msp3.18comic.vip",
)

/** Snapshot of Shelf-verified hosts followed by the SDK's current defaults. */
val JM_IMAGE_HOSTS: List<String>
    get() = (SHELF_VERIFIED_IMAGE_HOSTS + JmConstants.DEFAULT_IMAGE_DOMAINS).distinct()

private val dynamicJmImageHosts = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

fun registerDynamicJmImageHost(raw: String?) {
    val normalized = normalizeJmImageHost(raw) ?: return
    dynamicJmImageHosts.add(normalized)
}

fun isSdkJmImageHost(host: String): Boolean =
    SHELF_VERIFIED_IMAGE_HOSTS.any { it.equals(host, ignoreCase = true) } ||
        JmConstants.DEFAULT_IMAGE_DOMAINS.any { it.equals(host, ignoreCase = true) }

fun isKnownJmImageHost(host: String): Boolean =
    isSdkJmImageHost(host) || host.lowercase() in dynamicJmImageHosts

fun normalizeJmImageHost(raw: String?): String? {
    val value = raw?.trim()?.trimEnd('/').orEmpty()
    if (value.isBlank()) return null
    val parsed = (if (value.contains("://")) value else "https://$value").toHttpUrlOrNull()
        ?: return null
    if (
        parsed.scheme != "https" ||
        parsed.port != 443 ||
        parsed.username.isNotEmpty() ||
        parsed.password.isNotEmpty()
    ) {
        return null
    }
    val host = parsed.host.lowercase()
    if (
        host.length > 253 ||
        host.contains("..") ||
        host.any { it == '/' || it == '?' || it == '#' } ||
        host.split('.').any { label ->
            label.isEmpty() || label.length > 63 ||
                label.first().let { !it.isLetterOrDigit() } ||
                label.last().let { !it.isLetterOrDigit() } ||
                label.any { character -> !character.isLetterOrDigit() && character != '-' }
        }
    ) {
        return null
    }
    return host
}

fun isJmImagePathAllowed(path: String): Boolean =
    path.startsWith("/media/photos/") || path.startsWith("/media/albums/")
