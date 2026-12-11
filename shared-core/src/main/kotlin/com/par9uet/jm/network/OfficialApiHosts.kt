package com.par9uet.jm.network

/**
 * Single source of truth for JM official API fallback hosts verified by JMComic-Shelf (`config.rs`)
 * and excluded hosts (`www.cdnutc.me`), shared across Android, macOS, and Windows clients.
 */
val SHELF_VERIFIED_API_DOMAINS: List<String> = listOf(
    "www.cdnbea.net",
    "www.cdnhth.net",
    "www.cdnhjk.net",
    "www.cdnutc.cc",
    "www.cdngwc.net",
    "www.cdngwc.club",
)

val EXCLUDED_API_DOMAINS: Set<String> = setOf("www.cdnutc.me")
