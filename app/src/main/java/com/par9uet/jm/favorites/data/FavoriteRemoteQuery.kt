package com.par9uet.jm.favorites.data

import com.par9uet.jm.core.concurrent.backgroundIoDispatcher
import com.par9uet.jm.network.AuthenticatedEmbeddedClient
import com.par9uet.jm.network.EmbeddedApiException
import com.par9uet.jm.network.EmbeddedClientManager
import com.par9uet.jm.network.EmbeddedFavoritePage
import com.par9uet.jm.network.embeddedResponseFailure
import io.github.jukomu.jmcomic.api.model.FavoriteQuery
import io.github.jukomu.jmcomic.api.model.JmAlbum
import io.github.jukomu.jmcomic.api.model.JmAlbumMeta
import kotlinx.coroutines.withContext

data class FavoriteRemotePage(
    val items: List<FavoriteRemoteItem>,
    val folders: Map<Int, String>,
    val totalItems: Int,
    val totalPages: Int,
    /** Optional page capacity reported by the server. Completeness still uses verified IDs. */
    val reportedCount: Int? = null,
)

/** L4 remote query capability for the persistent Favorites snapshot. */
interface FavoriteRemoteQuery {
    suspend fun <T> withSnapshot(manualRefresh: Boolean = false, block: suspend () -> T): T = block()

    /** Forces the server to flush its per-account favorite list cache before reading. */
    suspend fun invalidateServerCache(): Boolean = false

    /** Optional comparison against another already-authenticated exact-domain mirror. */
    suspend fun <T> withAlternateSnapshot(accountId: Int, block: suspend () -> T): T? = null

    suspend fun getFavorites(
        folderId: Int,
        page: Int,
    ): FavoriteRemotePage

    /** Reads the same scope with the upstream update-time sort. Null means unavailable. */
    suspend fun getFavoritesByUpdateTime(folderId: Int, page: Int): FavoriteRemotePage? = null

    /** Returns only explicit membership from an authenticated album response on the primary route. */
    suspend fun getFavoriteMembership(albumId: Int): Boolean? = null

    suspend fun getMetadata(albumId: Int): FavoriteMetadataPayload
}

/** Adapts the embedded JM API and its response models to feature-facing sync data. */
class EmbeddedFavoriteRemoteQuery(
    private val authenticatedEmbeddedClient: AuthenticatedEmbeddedClient,
    private val embeddedClientManager: EmbeddedClientManager,
) : FavoriteRemoteQuery {
    override suspend fun <T> withSnapshot(manualRefresh: Boolean, block: suspend () -> T): T =
        authenticatedEmbeddedClient.withFavoriteReadSnapshot(bypassCooldownDelay = manualRefresh, block = block)

    override suspend fun invalidateServerCache(): Boolean = withContext(backgroundIoDispatcher()) {
        authenticatedEmbeddedClient.invalidateFavoriteServerCache()
    }

    override suspend fun <T> withAlternateSnapshot(accountId: Int, block: suspend () -> T): T? =
        authenticatedEmbeddedClient.withAlternateFavoriteReadSnapshot(accountId, block)

    override suspend fun getFavorites(
        folderId: Int,
        page: Int,
    ): FavoriteRemotePage = withContext(backgroundIoDispatcher()) {
        requireNotNull(
            authenticatedEmbeddedClient.getFavorites(FavoriteQuery.Builder().folderId(folderId).page(page).build())
        ).toRemotePage()
    }

    override suspend fun getFavoritesByUpdateTime(folderId: Int, page: Int): FavoriteRemotePage? =
        withContext(backgroundIoDispatcher()) {
            try {
                authenticatedEmbeddedClient.getFavoritesByUpdateTime(FavoriteQuery.Builder().folderId(folderId).page(page).build())
                    ?.toRemotePage()
            } catch (_: EmbeddedApiException) {
                null
            }
        }

    override suspend fun getFavoriteMembership(albumId: Int): Boolean? = withContext(backgroundIoDispatcher()) {
        authenticatedEmbeddedClient.getFavoriteMembership(albumId)
    }

    override suspend fun getMetadata(albumId: Int): FavoriteMetadataPayload = withContext(backgroundIoDispatcher()) {
        embeddedClientManager.getAlbum(albumId.toString()).toFavoriteMetadataPayload()
    }
}

internal fun EmbeddedFavoritePage.toRemotePage(): FavoriteRemotePage {
    val reportedPages = fields.reportedCount?.takeIf { it > 0 }?.let { count ->
        ((fields.total.toLong() + count - 1) / count).toInt()
    } ?: 0
    return FavoriteRemotePage(
        items = content.content().orEmpty().map { it.toFavoriteRemoteItem() },
        folders = content.folderList().orEmpty().mapKeys { (id, _) ->
            id.toIntOrNull() ?: throw embeddedResponseFailure()
        },
        totalItems = fields.total,
        totalPages = reportedPages,
        reportedCount = fields.reportedCount,
    )
}

private fun JmAlbumMeta.toFavoriteRemoteItem(): FavoriteRemoteItem {
    val albumId = id().toIntOrNull()?.takeIf { it > 0 } ?: throw embeddedResponseFailure()
    return FavoriteRemoteItem(
        albumId = albumId,
        title = title().orEmpty(),
        authors = authors().orEmpty(),
        description = description().orEmpty(),
        image = image().orEmpty(),
        tags = tags().orEmpty(),
        categoryId = category()?.id(),
        categoryTitle = category()?.title(),
        subCategoryId = subCategory()?.id(),
        subCategoryTitle = subCategory()?.title(),
    )
}

private fun JmAlbum.toFavoriteMetadataPayload() = FavoriteMetadataPayload(
    albumId = id().toIntOrNull() ?: 0,
    title = title().orEmpty(),
    description = description().orEmpty(),
    authors = authors().orEmpty(),
    tags = tags().orEmpty(),
    roles = actors().orEmpty(),
    works = works().orEmpty(),
)
