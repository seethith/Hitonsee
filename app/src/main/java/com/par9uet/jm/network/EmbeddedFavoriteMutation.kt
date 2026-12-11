package com.par9uet.jm.network

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.Strictness
import com.par9uet.jm.core.network.OfficialApiSignature
import io.github.jukomu.jmcomic.api.exception.JmComicException
import io.github.jukomu.jmcomic.core.client.impl.JmApiClient
import io.github.jukomu.jmcomic.core.constant.JmConstants
import io.github.jukomu.jmcomic.core.net.model.JmApiResponse
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.Request
import java.io.IOException

internal const val DEFAULT_FAVORITE_SYNC_SENTINEL_ALBUM_ID = 468_984

internal enum class EmbeddedFavoriteMutationOutcome {
    ADDED,
    REMOVED,
    UNCONFIRMED,
}

/**
 * Forces the 18comic backend to flush its per-account `/favorite` read cache by performing a
 * strictly serialized toggle + revert pair on a sentinel album (mirroring JMComic-Shelf's
 * `sync_favorite_folder`, but serialized so the two toggles cannot race into the same direction).
 *
 * Returns `true` only when both requests succeed with opposite directions (zero net mutation).
 */
internal fun syncEmbeddedFavoriteServerCache(
    client: JmApiClient,
    sentinelAlbumId: Int = DEFAULT_FAVORITE_SYNC_SENTINEL_ALBUM_ID,
): Boolean = syncEmbeddedFavoriteServerCache(sentinelAlbumId) { albumId ->
    toggleEmbeddedFavorite(client, albumId)
}

internal fun syncEmbeddedFavoriteServerCache(
    sentinelAlbumId: Int = DEFAULT_FAVORITE_SYNC_SENTINEL_ALBUM_ID,
    toggle: (Int) -> EmbeddedFavoriteMutationOutcome,
): Boolean {
    val first = toggle(sentinelAlbumId)
    if (first == EmbeddedFavoriteMutationOutcome.UNCONFIRMED) return false
    val expectedRevert = if (first == EmbeddedFavoriteMutationOutcome.ADDED) {
        EmbeddedFavoriteMutationOutcome.REMOVED
    } else {
        EmbeddedFavoriteMutationOutcome.ADDED
    }
    var lastError: IOException? = null
    repeat(2) { attempt ->
        try {
            val second = toggle(sentinelAlbumId)
            return second == expectedRevert
        } catch (error: IOException) {
            lastError = error
            if (attempt == 1) throw error
        }
    }
    lastError?.let { throw it }
    return false
}

/** Reads the actual direction of the server's toggle from its single POST response. */
internal fun toggleEmbeddedFavorite(client: JmApiClient, albumId: Int): EmbeddedFavoriteMutationOutcome {
    val timestamp = (System.currentTimeMillis() / 1_000).toString()
    val request = embeddedFavoriteMutationRequest(albumId, timestamp)
    val response = JmApiResponse(client.executeRequest(request), timestamp)
    response.requireSuccess()
    val decoded = try {
        response.decodedData
    } catch (_: JmComicException) {
        return EmbeddedFavoriteMutationOutcome.UNCONFIRMED
    }
    return parseEmbeddedFavoriteMutation(decoded)
}

internal fun embeddedFavoriteMutationRequest(albumId: Int, timestamp: String): Request {
    val url = HttpUrl.Builder().scheme("https").host(JmConstants.PLACEHOLDER_HOST)
        .addPathSegment(JmConstants.API_FAVORITE).build()
    val body = FormBody.Builder().add("aid", albumId.toString()).build()
    return Request.Builder().url(url)
        .header("Token", OfficialApiSignature.token(timestamp))
        .header("Tokenparam", OfficialApiSignature.tokenParam(timestamp))
        .post(body)
        .build()
}

private val favoriteMutationJson = GsonBuilder().setStrictness(Strictness.STRICT).create()

internal fun parseEmbeddedFavoriteMutation(decoded: String): EmbeddedFavoriteMutationOutcome {
    val payload = try {
        favoriteMutationJson.fromJson(decoded, JsonObject::class.java)
    } catch (_: RuntimeException) {
        null
    } ?: return EmbeddedFavoriteMutationOutcome.UNCONFIRMED
    if (!payload.readString("status").equals("ok", ignoreCase = true)) {
        return EmbeddedFavoriteMutationOutcome.UNCONFIRMED
    }
    return when (payload.readString("type")) {
        "add" -> EmbeddedFavoriteMutationOutcome.ADDED
        "remove" -> EmbeddedFavoriteMutationOutcome.REMOVED
        else -> EmbeddedFavoriteMutationOutcome.UNCONFIRMED
    }
}

private fun JsonObject.readString(name: String): String? =
    get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
