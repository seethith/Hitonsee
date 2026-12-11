package com.par9uet.jm.network

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.Strictness
import io.github.jukomu.jmcomic.api.model.FavoriteQuery
import io.github.jukomu.jmcomic.api.model.JmFavoritePage
import io.github.jukomu.jmcomic.core.client.impl.JmApiClient
import io.github.jukomu.jmcomic.core.constant.JmConstants
import io.github.jukomu.jmcomic.core.net.model.JmApiResponse
import io.github.jukomu.jmcomic.core.parser.ApiParser

internal data class EmbeddedFavoritePageFields(
    val total: Int,
    val returned: Int,
    val reportedCount: Int?,
)

internal data class EmbeddedFavoritePage(
    val content: JmFavoritePage,
    val fields: EmbeddedFavoritePageFields,
)

/** The SDK model omits the wire count and calculates its page count from a fixed page size. */
internal fun readEmbeddedFavoritePage(client: JmApiClient, query: FavoriteQuery): EmbeddedFavoritePage {
    val request = embeddedFavoriteRequest(query)
    val timestamp = checkNotNull(request.header("Tokenparam")).substringBefore(',')
    val response = JmApiResponse(client.executeRequest(request), timestamp)
    response.requireSuccess()
    return parseEmbeddedFavoritePage(response.decodedData, query)
}

internal fun embeddedFavoriteRequest(query: FavoriteQuery, sort: EmbeddedFavoriteSort = EmbeddedFavoriteSort.FAVORITE_TIME) =
    embeddedApiGet(JmConstants.PLACEHOLDER_HOST, JmConstants.API_FAVORITE) {
        addQueryParameter("page", query.page.toString())
        if (query.folderId != 0) addQueryParameter("folder_id", query.folderId.toString())
        addQueryParameter("o", sort.wireValue)
    }

private val favoriteJson = GsonBuilder().setStrictness(Strictness.STRICT).create()

internal fun parseEmbeddedFavoritePage(decoded: String, query: FavoriteQuery): EmbeddedFavoritePage {
    val payload = try {
        favoriteJson.fromJson(decoded, JsonElement::class.java)
    } catch (_: RuntimeException) {
        throw embeddedResponseFailure()
    } ?: throw embeddedResponseFailure()
    val fields = requireEmbeddedFavoritePayload(payload, requireFolderCatalog = query.folderId == 0 && query.page == 1)
    val model = ApiParser.parseFavoritePage(decoded, query)
    if (model.totalItems() != fields.total || model.content().orEmpty().size != fields.returned) {
        throw embeddedResponseFailure()
    }
    return EmbeddedFavoritePage(model, fields)
}
