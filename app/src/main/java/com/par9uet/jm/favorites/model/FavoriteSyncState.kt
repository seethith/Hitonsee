package com.par9uet.jm.favorites.model
data class FavoriteSyncProgress(
    val completed: Int = 0,
    val total: Int = 0,
    val phase: String = "",
    val displayReady: Boolean = false,
)

data class FavoriteSyncReport(
    val added: Int,
    val removed: Int,
    val changed: Int,
    val unchanged: Int,
    val metadataFetched: Int,
    val cloudRefreshBaseline: FavoriteCloudRefreshBaseline? = null,
    val cloudResultUnconfirmed: Boolean = false,
    val pendingMetadataIds: List<Int> = emptyList(),
)

/** In-memory comparison data for delayed reads. Only the originating session and scope use it. */
class FavoriteCloudRefreshBaseline internal constructor(
    internal val albumOrder: List<Int>,
    internal val firstPageIds: List<Int>,
    internal val declaredTotal: Int = albumOrder.size,
    internal val retryConflictingMembership: Boolean = false,
)
