package com.par9uet.jm.repository.impl

import com.par9uet.jm.core.network.NetWorkResult
import com.par9uet.jm.core.network.map
import com.par9uet.jm.data.comic.ComicEmbeddedDataSource
import com.par9uet.jm.data.comic.NetworkHomeDataSource
import com.par9uet.jm.data.comic.mapper.toActionResult
import com.par9uet.jm.data.comic.mapper.toComic
import com.par9uet.jm.data.comic.mapper.toComicPage
import com.par9uet.jm.data.comic.mapper.toComicPageList
import com.par9uet.jm.data.comic.mapper.toComicSearchPage
import com.par9uet.jm.data.comic.mapper.toCommentPage
import com.par9uet.jm.data.comic.mapper.toHomeComicSwiperItem
import com.par9uet.jm.data.comic.mapper.toWeekData
import com.par9uet.jm.data.models.ActionResult
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.data.models.ComicPage
import com.par9uet.jm.data.models.ComicPageList
import com.par9uet.jm.data.models.ComicSearchOrderFilter
import com.par9uet.jm.data.models.ComicSearchPage
import com.par9uet.jm.data.models.CommentPage
import com.par9uet.jm.data.models.HomeComicSwiperItem
import com.par9uet.jm.data.models.WeekData
import com.par9uet.jm.repository.ComicRepository

/**
 * Embedded is the canonical JM business backend. The network data source is an explicit,
 * optional Home recommendation exception and never participates in normal business routing.
 *
 * wire DTO 在这一层就地映射成领域类型后返回，`retrofit/model` 不再越过本类。
 */
class ComicRepositoryImpl(
    private val networkHomeDataSource: NetworkHomeDataSource,
    private val embeddedDataSource: ComicEmbeddedDataSource,
    private val languageKey: () -> String = { "" },
    private val readCache: ReadApiSwrCache = ReadApiSwrCache(),
) : ComicRepository {
    private fun cacheKey(suffix: String): String = "${languageKey()}|$suffix"

    override suspend fun getComicDetail(id: Int): NetWorkResult<Comic> =
        readCache.getOrFetch(
            key = cacheKey("detail:$id"),
            freshTtlMs = DETAIL_FRESH_TTL_MS,
            staleTtlMs = DETAIL_STALE_TTL_MS,
        ) {
            embeddedDataSource.getComicDetail(id).map { it.toComic() }
        }

    override suspend fun collectComic(id: Int): NetWorkResult<Unit> =
        embeddedDataSource.collectComic(id).map { }

    override suspend fun unCollectComic(id: Int): NetWorkResult<Unit> =
        embeddedDataSource.unCollectComic(id).map { }

    override suspend fun getEmbeddedHomeCategory(
        categoryId: String,
    ): NetWorkResult<List<Comic>> = getEmbeddedHomeCategoryPage(categoryId, page = 1, forceRefresh = false)

    override suspend fun getEmbeddedHomeCategoryPage(
        categoryId: String,
        page: Int,
        forceRefresh: Boolean,
    ): NetWorkResult<List<Comic>> {
        val safePage = page.coerceAtLeast(1)
        // 随机推荐强制刷新时绝不走缓存，确保每次下拉都能拿到全新随机本子。
        if (categoryId == "builtin_random" && forceRefresh) {
            return embeddedDataSource.getHomeCategory(categoryId, safePage)
                .map { items -> items.map { it.toComic() } }
        }
        val key = cacheKey("homeCat:$categoryId:p$safePage")
        if (forceRefresh) readCache.invalidate(key)
        return readCache.getOrFetch(
            key = key,
            freshTtlMs = HOME_FRESH_TTL_MS,
            staleTtlMs = HOME_STALE_TTL_MS,
            shouldCache = { it.isNotEmpty() },
        ) {
            embeddedDataSource.getHomeCategory(categoryId, safePage)
                .map { items -> items.map { it.toComic() } }
        }
    }

    override suspend fun getNetworkHomePage(): NetWorkResult<List<HomeComicSwiperItem>> =
        getNetworkHomePage(forceRefresh = false)

    override suspend fun getNetworkHomePage(forceRefresh: Boolean): NetWorkResult<List<HomeComicSwiperItem>> {
        val key = cacheKey("netHome")
        if (forceRefresh) readCache.invalidate(key)
        return readCache.getOrFetch(
            key = key,
            freshTtlMs = HOME_FRESH_TTL_MS,
            staleTtlMs = HOME_STALE_TTL_MS,
            shouldCache = { it.isNotEmpty() },
        ) {
            networkHomeDataSource.getHomePage().map { items ->
                // Library and novels are separate products, not comic albums. Drop before mapping.
                items.filterNot { it.id == "1001" || it.id == "1002" }.map { it.toHomeComicSwiperItem() }
            }
        }
    }

    override suspend fun getPromoteSectionPage(
        section: HomeComicSwiperItem,
        page: Int,
    ): NetWorkResult<List<Comic>> {
        val safePage = page.coerceAtLeast(1)
        val key = cacheKey("homePromote:${section.id}:${section.type}:${section.slug}:p$safePage")
        return readCache.getOrFetch(
            key = key,
            freshTtlMs = HOME_FRESH_TTL_MS,
            staleTtlMs = HOME_STALE_TTL_MS,
            shouldCache = { it.isNotEmpty() },
        ) {
            embeddedDataSource.getPromoteMore(
                id = section.id,
                title = section.title,
                type = section.type,
                slug = section.slug,
                filterVal = section.filterVal,
                page = safePage,
            ).map { items -> items.map { it.toComic() } }
        }
    }

    override suspend fun getHotTags(): NetWorkResult<List<String>> =
        readCache.getOrFetch(
            key = cacheKey("hotTags"),
            freshTtlMs = HOT_TAGS_FRESH_TTL_MS,
            staleTtlMs = HOT_TAGS_STALE_TTL_MS,
            shouldCache = { it.isNotEmpty() },
        ) {
            embeddedDataSource.getHotTags()
        }

    override suspend fun getComicPicList(id: Int): NetWorkResult<ComicPageList> =
        readCache.getOrFetch(
            key = cacheKey("picList:$id"),
            freshTtlMs = CHAPTER_FRESH_TTL_MS,
            staleTtlMs = CHAPTER_STALE_TTL_MS,
            shouldCache = { it.urls.isNotEmpty() },
        ) {
            embeddedDataSource.getComicPicList(id).map { it.toComicPageList() }
        }

    override suspend fun downloadImageBytes(comicId: Int, imageIndex: Int): ByteArray? =
        embeddedDataSource.downloadImageBytes(comicId, imageIndex)

    override suspend fun getComicList(
        page: Int,
        order: ComicSearchOrderFilter,
        searchContent: String,
        year: String,
        month: String,
    ): NetWorkResult<ComicSearchPage> =
        embeddedDataSource.getComicList(page, order, searchContent, year, month)
            .map { it.toComicSearchPage() }

    override suspend fun getWeekData(): NetWorkResult<WeekData> =
        readCache.getOrFetch(
            key = cacheKey("weekData"),
            freshTtlMs = WEEK_DATA_FRESH_TTL_MS,
            staleTtlMs = WEEK_DATA_STALE_TTL_MS,
        ) {
            embeddedDataSource.getWeekData().map { it.toWeekData() }
        }

    override suspend fun getWeekRecommendComicList(
        page: Int,
        categoryId: String,
        typeId: String,
    ): NetWorkResult<ComicPage> =
        readCache.getOrFetch(
            key = cacheKey("weekList:$categoryId:$typeId:$page"),
            freshTtlMs = WEEK_LIST_FRESH_TTL_MS,
            staleTtlMs = WEEK_LIST_STALE_TTL_MS,
        ) {
            embeddedDataSource.getWeekRecommendComicList(page, categoryId, typeId)
                .map { it.toComicPage() }
        }

    override suspend fun getCommentList(
        page: Int,
        comicId: Int,
    ): NetWorkResult<CommentPage> =
        readCache.getOrFetch(
            key = cacheKey("comment:$comicId:$page"),
            freshTtlMs = COMMENT_FRESH_TTL_MS,
            staleTtlMs = COMMENT_STALE_TTL_MS,
        ) {
            embeddedDataSource.getCommentList(page, comicId).map { it.toCommentPage() }
        }

    override suspend fun comment(
        content: String,
        comicId: Int,
        commentId: Int?,
    ): NetWorkResult<ActionResult> =
        embeddedDataSource.comment(content, comicId, commentId).map { it.toActionResult() }.also { result ->
            if (result is NetWorkResult.Success) {
                readCache.invalidateMatching { key -> key.contains("|comment:$comicId:") }
            }
        }

    override suspend fun getComicIdsByTag(tagName: String, maxPages: Int): Set<Int> =
        embeddedDataSource.getComicIdsByTag(tagName, maxPages)

    private companion object {
        const val DETAIL_FRESH_TTL_MS = 60_000L
        const val DETAIL_STALE_TTL_MS = 5 * 60_000L
        const val CHAPTER_FRESH_TTL_MS = 5 * 60_000L
        const val CHAPTER_STALE_TTL_MS = 15 * 60_000L
        const val HOME_FRESH_TTL_MS = 60_000L
        const val HOME_STALE_TTL_MS = 5 * 60_000L
        const val WEEK_DATA_FRESH_TTL_MS = 5 * 60_000L
        const val WEEK_DATA_STALE_TTL_MS = 15 * 60_000L
        const val HOT_TAGS_FRESH_TTL_MS = 10 * 60_000L
        const val HOT_TAGS_STALE_TTL_MS = 30 * 60_000L
        const val WEEK_LIST_FRESH_TTL_MS = 2 * 60_000L
        const val WEEK_LIST_STALE_TTL_MS = 10 * 60_000L
        const val COMMENT_FRESH_TTL_MS = 45_000L
        const val COMMENT_STALE_TTL_MS = 3 * 60_000L
    }
}
