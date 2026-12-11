package com.par9uet.jm.favorites.data

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.par9uet.jm.data.models.FavoriteSortOrder
import com.par9uet.jm.data.models.TagFilterLogic

private enum class FavoriteQueryMode {
    ROWS,
    COUNT,
    IDS,
}

internal fun buildFavoritePagingQuery(
    accountId: Int,
    blockedTagList: List<String>,
    searchText: String,
    selectedTags: Set<String>,
    selectedAuthors: Set<String>,
    folderId: Int,
    tagLogic: TagFilterLogic,
    sortOrder: FavoriteSortOrder = FavoriteSortOrder.DEFAULT,
    excludedAlbumIds: Set<Int> = emptySet(),
): SupportSQLiteQuery = buildFavoriteQuery(
    accountId = accountId,
    blockedTagList = blockedTagList,
    searchText = searchText,
    selectedTags = selectedTags,
    selectedAuthors = selectedAuthors,
    folderId = folderId,
    tagLogic = tagLogic,
    sortOrder = sortOrder,
    excludedAlbumIds = excludedAlbumIds,
    mode = FavoriteQueryMode.ROWS,
)

/** Count the same deduplicated, scoped result as paging, without loading comic rows. */
internal fun buildFavoriteCountQuery(
    accountId: Int,
    blockedTagList: List<String>,
    searchText: String,
    selectedTags: Set<String>,
    selectedAuthors: Set<String>,
    folderId: Int,
    tagLogic: TagFilterLogic,
    excludedAlbumIds: Set<Int> = emptySet(),
): SupportSQLiteQuery = buildFavoriteQuery(
    accountId = accountId,
    blockedTagList = blockedTagList,
    searchText = searchText,
    selectedTags = selectedTags,
    selectedAuthors = selectedAuthors,
    folderId = folderId,
    tagLogic = tagLogic,
    sortOrder = FavoriteSortOrder.DEFAULT,
    excludedAlbumIds = excludedAlbumIds,
    mode = FavoriteQueryMode.COUNT,
)

/** Return all matching album IDs for the current folder/filter (used for Select-All). */
internal fun buildFavoriteIdsQuery(
    accountId: Int,
    blockedTagList: List<String>,
    searchText: String,
    selectedTags: Set<String>,
    selectedAuthors: Set<String>,
    folderId: Int,
    tagLogic: TagFilterLogic,
    sortOrder: FavoriteSortOrder = FavoriteSortOrder.DEFAULT,
    excludedAlbumIds: Set<Int> = emptySet(),
): SupportSQLiteQuery = buildFavoriteQuery(
    accountId = accountId,
    blockedTagList = blockedTagList,
    searchText = searchText,
    selectedTags = selectedTags,
    selectedAuthors = selectedAuthors,
    folderId = folderId,
    tagLogic = tagLogic,
    sortOrder = sortOrder,
    excludedAlbumIds = excludedAlbumIds,
    mode = FavoriteQueryMode.IDS,
)

private fun buildFavoriteQuery(
    accountId: Int,
    blockedTagList: List<String>,
    searchText: String,
    selectedTags: Set<String>,
    selectedAuthors: Set<String>,
    folderId: Int,
    tagLogic: TagFilterLogic,
    sortOrder: FavoriteSortOrder,
    excludedAlbumIds: Set<Int>,
    mode: FavoriteQueryMode,
): SupportSQLiteQuery {
    val clauses = mutableListOf("c.accountId = ?")
    val args = mutableListOf<Any>(accountId)
    clauses += "m.folderId = ?"
    args += folderId

    // 仅看未读：用经校验的整数集合分块拼 NOT IN，绕过 SQLite 999 参数绑定上限且无注入风险。
    if (excludedAlbumIds.isNotEmpty()) {
        excludedAlbumIds.asSequence()
            .filter { it > 0 }
            .chunked(400)
            .forEach { chunk ->
                clauses += "c.albumId NOT IN (${chunk.joinToString(",")})"
            }
    }

    val query = searchText.trim().lowercase()
    if (query.isNotBlank()) {
        clauses += "(LOWER(c.title) LIKE ? OR EXISTS (SELECT 1 FROM favorite_metadata_terms s WHERE s.accountId = c.accountId AND s.albumId = c.albumId AND s.normalizedValue LIKE ?))"
        val pattern = "%$query%"
        args += pattern
        args += pattern
    }

    blockedTagList.map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct().forEach { tag ->
        clauses += "NOT EXISTS (SELECT 1 FROM favorite_metadata_terms b WHERE b.accountId = c.accountId AND b.albumId = c.albumId AND b.termType = ? AND b.normalizedValue = ?)"
        args += FAVORITE_TERM_TAG
        args += tag
    }

    val normalizedTags = selectedTags.map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct()
    when (tagLogic) {
        TagFilterLogic.AND -> normalizedTags.forEach { tag ->
            clauses += termExistsClause("t", FAVORITE_TERM_TAG)
            args += tag
        }
        TagFilterLogic.OR -> if (normalizedTags.isNotEmpty()) {
            clauses += normalizedTags.joinToString(" OR ", prefix = "(") { _ -> termExistsClause("t", FAVORITE_TERM_TAG) } + ")"
            normalizedTags.forEach { args += it }
        }
        TagFilterLogic.NOT -> normalizedTags.forEach { tag ->
            clauses += "NOT ${termExistsClause("t", FAVORITE_TERM_TAG)}"
            args += tag
        }
    }

    val normalizedAuthors = selectedAuthors.map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct()
    if (normalizedAuthors.isNotEmpty()) {
        clauses += normalizedAuthors.joinToString(" OR ", prefix = "(") { _ -> termExistsClause("a", FAVORITE_TERM_AUTHOR) } + ")"
        normalizedAuthors.forEach { args += it }
    }

    // Scope-aware ordering: each folder list follows its own synchronized membership order.
    val orderBy = when (sortOrder) {
        FavoriteSortOrder.DEFAULT -> "MIN(m.remoteOrder) ASC, c.albumId ASC"
        FavoriteSortOrder.OLDEST -> "MIN(m.remoteOrder) DESC, c.albumId DESC"
    }
    val selection = when (mode) {
        FavoriteQueryMode.ROWS -> "c.*"
        FavoriteQueryMode.COUNT,
        FavoriteQueryMode.IDS,
        -> "c.albumId"
    }
    val sql = "SELECT $selection FROM favorite_comics c " +
        "JOIN favorite_folder_memberships m ON m.accountId = c.accountId AND m.albumId = c.albumId " +
        "WHERE ${clauses.joinToString(" AND ")} " +
        "GROUP BY c.accountId, c.albumId"
    val finalSql = when (mode) {
        FavoriteQueryMode.COUNT -> "SELECT COUNT(*) FROM ($sql)"
        FavoriteQueryMode.ROWS,
        FavoriteQueryMode.IDS,
        -> "$sql ORDER BY $orderBy"
    }
    return SimpleSQLiteQuery(finalSql, args.toTypedArray())
}

private fun termExistsClause(alias: String, type: String): String =
    "EXISTS (SELECT 1 FROM favorite_metadata_terms $alias WHERE $alias.accountId = c.accountId AND $alias.albumId = c.albumId AND $alias.termType = '$type' AND $alias.normalizedValue = ?)"
