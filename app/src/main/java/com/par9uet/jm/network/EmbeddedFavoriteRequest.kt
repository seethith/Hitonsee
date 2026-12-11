package com.par9uet.jm.network

import com.google.gson.JsonElement
import com.par9uet.jm.core.network.FavoriteUpstreamCacheStatus
import io.github.jukomu.jmcomic.core.constant.JmConstants
import okhttp3.CacheControl
import okhttp3.Cookie
import okhttp3.Request
import okhttp3.Response

private val favoriteReadCacheControl = CacheControl.Builder().noCache().noStore().build()

internal enum class EmbeddedFavoriteSort(val wireValue: String) {
    FAVORITE_TIME("mr"), UPDATE_TIME("mp"),
}

/** Request fresh favorite pages with the reference API client's explicit scope and sort. */
internal fun Request.withEmbeddedFavoriteReadOptions(apiDomains: Collection<String>): Request {
    if (method != "GET" || !url.isHttps || url.host !in apiDomains || url.encodedPath != "/${JmConstants.API_FAVORITE}") {
        return this
    }
    val builder = url.newBuilder()
    if (url.queryParameter("page").isNullOrEmpty()) {
        builder.setQueryParameter("page", "1")
    }
    if (url.queryParameter("folder_id").isNullOrEmpty()) {
        builder.setQueryParameter("folder_id", "0")
    }
    if (url.queryParameter("o").isNullOrEmpty()) {
        builder.setQueryParameter("o", EmbeddedFavoriteSort.FAVORITE_TIME.wireValue)
    }
    return newBuilder().url(builder.build()).cacheControl(favoriteReadCacheControl).build()
}

internal fun Request.forOptionalFavoriteRead(host: String): Request = newBuilder()
    .cacheControl(favoriteReadCacheControl)
    .tag(EmbeddedApiRouteOverride::class.java, EmbeddedApiRouteOverride(host, optionalAuthenticatedRead = true))
    .build()

/** Checked against the committed cookies selected at the network boundary. */
internal fun Request.requireOptionalFavoriteSession(cookies: List<Cookie>) {
    val route = tag(EmbeddedApiRouteOverride::class.java)?.takeIf { it.optionalAuthenticatedRead } ?: return
    if (method != "GET" || !url.isHttps || url.host != route.host || !hasEmbeddedSessionCookie(cookies, route.host)) {
        throw EmbeddedApiException(EmbeddedApiFailure(EmbeddedApiFailureKind.NO_ROUTE))
    }
}

internal fun embeddedFavoriteMembershipRequest(host: String, albumId: Int): Request =
    embeddedApiGet(host, JmConstants.API_ALBUM) { addQueryParameter("id", albumId.toString()) }
        .forOptionalFavoriteRead(host)

internal fun Response.readEmbeddedFavoriteMembership(albumId: Int): Boolean? {
    val cache = favoriteHttpCache()
    if (cacheResponse != null || (cache.ageSeconds ?: 0L) > 0L || cache.upstreamStatus in cachedMembershipStatuses) return null
    return parseEmbeddedFavoriteMembership(readEmbeddedPayload(), albumId)
}

private val cachedMembershipStatuses = setOf(
    FavoriteUpstreamCacheStatus.HIT, FavoriteUpstreamCacheStatus.REVALIDATED,
    FavoriteUpstreamCacheStatus.STALE, FavoriteUpstreamCacheStatus.UPDATING,
)

internal fun parseEmbeddedFavoriteMembership(payload: JsonElement, albumId: Int): Boolean? {
    if (albumId <= 0 || !payload.isJsonObject) return null
    val album = payload.asJsonObject
    val id = album.get("id")?.takeIf { it.isJsonPrimitive }?.asString
        ?.takeIf { it.all { character -> character in '0'..'9' } }?.toIntOrNull()
    if (id != albumId) return null
    return album.get("is_favorite")?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive
        ?.takeIf { it.isBoolean }?.asBoolean
}
