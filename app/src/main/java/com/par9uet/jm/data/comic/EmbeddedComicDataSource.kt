package com.par9uet.jm.data.comic

import com.par9uet.jm.data.comic.mapper.isPlaceholderAlbumMeta
import com.par9uet.jm.data.comic.mapper.toCommentListItem
import com.par9uet.jm.data.comic.mapper.toComicDetailResponse
import com.par9uet.jm.data.comic.mapper.toComicListResponse
import com.par9uet.jm.data.comic.mapper.toHomeListItem
import com.par9uet.jm.data.models.ComicSearchOrderFilter
import com.par9uet.jm.core.BaseRepository
import com.par9uet.jm.network.AuthenticatedEmbeddedClient
import com.par9uet.jm.network.DeviceWebViewUserAgent
import com.par9uet.jm.image.isClearlyNonImageContentType
import com.par9uet.jm.network.EmbeddedChapterLoad
import com.par9uet.jm.network.EmbeddedClientManager
import com.par9uet.jm.network.EmbeddedFavoriteMutationOutcome
import com.par9uet.jm.network.submitEmbeddedComment
import com.par9uet.jm.network.toggleEmbeddedFavorite
import com.par9uet.jm.network.EmbeddedSearchDate
import com.par9uet.jm.network.EmbeddedSearchDateScope
import com.par9uet.jm.retrofit.model.CollectComicResponse
import com.par9uet.jm.retrofit.model.ComicDetailResponse
import com.par9uet.jm.retrofit.model.ComicListResponse
import com.par9uet.jm.retrofit.model.ComicPicListResponse
import com.par9uet.jm.retrofit.model.CommentComicResponse
import com.par9uet.jm.retrofit.model.CommentListResponse
import com.par9uet.jm.retrofit.model.HomeSwiperComicListItemResponse
import com.par9uet.jm.core.network.NetWorkResult
import com.par9uet.jm.core.network.NetworkErrorKind
import com.par9uet.jm.core.network.FavoriteToggleMismatch
import com.par9uet.jm.retrofit.model.WeekRecommendComicResponse
import com.par9uet.jm.retrofit.model.WeekResponse
import com.par9uet.jm.utils.log
import com.par9uet.jm.utils.logError
import io.github.jukomu.jmcomic.api.enums.Category
import io.github.jukomu.jmcomic.api.enums.FavoriteFolderType
import io.github.jukomu.jmcomic.api.enums.ForumMode
import io.github.jukomu.jmcomic.api.enums.OrderBy
import io.github.jukomu.jmcomic.api.enums.SearchMainTag
import io.github.jukomu.jmcomic.api.enums.TimeOption
import io.github.jukomu.jmcomic.api.model.ForumQuery
import io.github.jukomu.jmcomic.api.model.JmAlbumMeta
import io.github.jukomu.jmcomic.api.model.JmImage
import io.github.jukomu.jmcomic.api.model.JmPromoteCategory
import io.github.jukomu.jmcomic.api.model.SearchQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

internal fun EmbeddedFavoriteMutationOutcome.toFavoriteMutationResult(
    expected: EmbeddedFavoriteMutationOutcome,
): NetWorkResult<CollectComicResponse> = when {
    this == EmbeddedFavoriteMutationOutcome.UNCONFIRMED -> NetWorkResult.Error(
        "服务端未确认收藏变更结果，请刷新收藏后查看",
        kind = NetworkErrorKind.Parsing,
    )
    this != expected -> {
        val actual = if (this == EmbeddedFavoriteMutationOutcome.ADDED) "收藏" else "取消收藏"
        NetWorkResult.Error(
            "服务端实际执行了$actual",
            kind = NetworkErrorKind.Server,
            cause = FavoriteToggleMismatch(collected = this == EmbeddedFavoriteMutationOutcome.ADDED),
        )
    }
    else -> NetWorkResult.Success(CollectComicResponse(
        msg = "success",
        status = "ok",
        type = if (this == EmbeddedFavoriteMutationOutcome.ADDED) "collect" else "uncollect",
    ))
}

interface ComicEmbeddedDataSource {
    suspend fun getComicDetail(id: Int): NetWorkResult<ComicDetailResponse>
    suspend fun collectComic(id: Int): NetWorkResult<CollectComicResponse>
    suspend fun unCollectComic(id: Int): NetWorkResult<CollectComicResponse>
    suspend fun getHomeCategory(
        categoryId: String,
        page: Int = 1,
    ): NetWorkResult<List<HomeSwiperComicListItemResponse.ListItem>>

    suspend fun getPromoteMore(
        id: String,
        title: String,
        type: String,
        slug: String,
        filterVal: String,
        page: Int,
    ): NetWorkResult<List<HomeSwiperComicListItemResponse.ListItem>> =
        NetWorkResult.Success(emptyList())

    suspend fun getHotTags(): NetWorkResult<List<String>>

    suspend fun getComicPicList(id: Int): NetWorkResult<ComicPicListResponse>
    suspend fun getComicList(
        page: Int,
        order: ComicSearchOrderFilter,
        searchContent: String,
        year: String = "",
        month: String = "",
    ): NetWorkResult<ComicListResponse>

    suspend fun getWeekData(): NetWorkResult<WeekResponse>
    suspend fun getWeekRecommendComicList(
        page: Int,
        categoryId: String,
        typeId: String,
    ): NetWorkResult<WeekRecommendComicResponse>

    suspend fun getCommentList(page: Int, comicId: Int): NetWorkResult<CommentListResponse>
    suspend fun comment(
        content: String,
        comicId: Int,
        commentId: Int?,
    ): NetWorkResult<CommentComicResponse>

    suspend fun createFavoriteFolder(name: String): NetWorkResult<Unit>
    suspend fun deleteFavoriteFolder(folderId: String): NetWorkResult<Unit>
    suspend fun renameFavoriteFolder(folderId: String, newName: String): NetWorkResult<Unit>
    suspend fun moveComicToFolder(comicId: Int, folderId: String): NetWorkResult<Unit>
    suspend fun getComicIdsByTag(tagName: String, maxPages: Int): Set<Int>
    suspend fun downloadImageBytes(comicId: Int, imageIndex: Int): ByteArray?
}

class EmbeddedComicDataSource(
    private val embeddedClientManager: EmbeddedClientManager,
    private val authenticatedEmbeddedClient: AuthenticatedEmbeddedClient,
    private val dohManager: com.par9uet.jm.network.DohManager,
    private val connectionPool: okhttp3.ConnectionPool,
) : BaseRepository(), ComicEmbeddedDataSource {
    companion object {
        private const val IMAGE_CACHE_MAX = 32
        /** Stream-time hard cap for fallback image bytes (matches reader source limit). */
        private const val FALLBACK_IMAGE_MAX_BYTES = 40L * 1024L * 1024L
        private val imageCache: MutableMap<Int, List<JmImage>> =
            object : LinkedHashMap<Int, List<JmImage>>(IMAGE_CACHE_MAX, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, List<JmImage>>): Boolean =
                    size > IMAGE_CACHE_MAX
            }
    }

    private val cleanHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(dohManager)
            .proxySelector(dohManager.proxySelector)
            .connectionPool(connectionPool)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    override suspend fun getComicDetail(id: Int): NetWorkResult<ComicDetailResponse> =
        safeEmbeddedCall("内置 API 获取漫画详情失败") {
            embeddedClientManager.getAlbum(id.toString()).toComicDetailResponse()
        }

    override suspend fun collectComic(id: Int): NetWorkResult<CollectComicResponse> =
        changeFavorite(id, EmbeddedFavoriteMutationOutcome.ADDED)

    override suspend fun unCollectComic(id: Int): NetWorkResult<CollectComicResponse> =
        changeFavorite(id, EmbeddedFavoriteMutationOutcome.REMOVED)

    private suspend fun changeFavorite(
        id: Int,
        expected: EmbeddedFavoriteMutationOutcome,
    ): NetWorkResult<CollectComicResponse> {
        val operation = if (expected == EmbeddedFavoriteMutationOutcome.ADDED) "内置 API 收藏失败" else "内置 API 取消收藏失败"
        return when (val result = safeEmbeddedCall(operation) {
            requireNotNull(authenticatedEmbeddedClient.withClient(replayAfterRejection = false) { client ->
                toggleEmbeddedFavorite(client, id)
            })
        }) {
            is NetWorkResult.Error -> result
            is NetWorkResult.Success -> result.data.toFavoriteMutationResult(expected)
        }
    }

    override suspend fun getHotTags(): NetWorkResult<List<String>> =
        safeEmbeddedCall("内置 API 获取热门标签失败") {
            withEmbeddedClient { client ->
                client.getHotTags()
                    .orEmpty()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
            }
        }

    override suspend fun getPromoteMore(
        id: String,
        title: String,
        type: String,
        slug: String,
        filterVal: String,
        page: Int,
    ): NetWorkResult<List<HomeSwiperComicListItemResponse.ListItem>> =
        safeEmbeddedCall("内置 API 获取发现更多失败") {
            val safePage = page.coerceAtLeast(1)
            val client = getEmbeddedClient()
            val section = JmPromoteCategory(
                id,
                title,
                slug,
                type.ifBlank { "promote" },
                filterVal,
                emptyList(),
            )
            client.getPromoteList(section, safePage).content().toValidHomeListItems()
        }

    override suspend fun getHomeCategory(
        categoryId: String,
        page: Int,
    ): NetWorkResult<List<HomeSwiperComicListItemResponse.ListItem>> =
        safeEmbeddedCall("内置 API 获取首页分类失败") {
            val safePage = page.coerceAtLeast(1)
            val client = getEmbeddedClient()
            when {
                categoryId == "builtin_latest" ->
                    client.getLatest(safePage).content().toValidHomeListItems()

                categoryId == "builtin_day_hot" ->
                    client.getCategories(
                        SearchQuery.Builder()
                            .orderBy(OrderBy.MOST_VIEWED).time(TimeOption.TODAY).page(safePage).build()
                    ).content().toValidHomeListItems()

                categoryId == "builtin_week_hot" ->
                    client.getCategories(
                        SearchQuery.Builder()
                            .orderBy(OrderBy.MOST_VIEWED).time(TimeOption.WEEK).page(safePage).build()
                    ).content().toValidHomeListItems()

                categoryId == "builtin_month_hot" ->
                    client.getCategories(
                        SearchQuery.Builder()
                            .orderBy(OrderBy.MOST_VIEWED).time(TimeOption.MONTH).page(safePage).build()
                    ).content().toValidHomeListItems()

                categoryId == "builtin_all_hot" ->
                    client.getCategories(
                        SearchQuery.Builder()
                            .orderBy(OrderBy.MOST_VIEWED).time(TimeOption.ALL).page(safePage).build()
                    ).content().toValidHomeListItems()

                categoryId == "builtin_most_liked" ->
                    client.getCategories(
                        SearchQuery.Builder()
                            .orderBy(OrderBy.MOST_LIKED).time(TimeOption.ALL).page(safePage).build()
                    ).content().toValidHomeListItems()

                categoryId == "builtin_random" ->
                    if (safePage == 1) {
                        client.getRandomRecommend().toValidHomeListItems()
                    } else {
                        emptyList()
                    }

                categoryId == "builtin_doujin" ->
                    client.getCategories(
                        SearchQuery.Builder().category(Category.DOUJIN).page(safePage).build()
                    ).content().toValidHomeListItems()

                categoryId == "builtin_single" ->
                    client.getCategories(
                        SearchQuery.Builder().category(Category.SINGLE).page(safePage).build()
                    ).content().toValidHomeListItems()

                categoryId == "builtin_short" ->
                    client.getCategories(
                        SearchQuery.Builder().category(Category.SHORT).page(safePage).build()
                    ).content().toValidHomeListItems()

                categoryId == "builtin_other" ->
                    client.getCategories(
                        SearchQuery.Builder().category(Category.OTHER).page(safePage).build()
                    ).content().toValidHomeListItems()

                categoryId == "builtin_korean" ->
                    client.getCategories(
                        SearchQuery.Builder().category(Category.KOREAN).page(safePage).build()
                    ).content().toValidHomeListItems()

                categoryId == "builtin_american" ->
                    client.getCategories(
                        SearchQuery.Builder().category(Category.AMERICAN).page(safePage).build()
                    ).content().toValidHomeListItems()

                categoryId == "builtin_cosplay" ->
                    client.getCategories(
                        SearchQuery.Builder().category(Category.COSPLAY).page(safePage).build()
                    ).content().toValidHomeListItems()

                categoryId == "builtin_3d" ->
                    client.getCategories(
                        SearchQuery.Builder().category(Category.IMAGE_3D).page(safePage).build()
                    ).content().toValidHomeListItems()

                categoryId == "builtin_most_images" ->
                    client.getCategories(
                        SearchQuery.Builder()
                            .orderBy(OrderBy.MOST_IMAGES).time(TimeOption.ALL).page(safePage).build()
                    ).content().toValidHomeListItems()

                categoryId.startsWith("builtin_cat:") -> {
                    val parts = categoryId.split(":")
                    val category = parseCategory(parts.getOrNull(1))
                    val order = parseOrderBy(parts.getOrNull(2), OrderBy.LATEST)
                    client.getCategories(
                        SearchQuery.Builder()
                            .category(category)
                            .orderBy(order)
                            .time(TimeOption.ALL)
                            .page(safePage)
                            .build()
                    ).content().toValidHomeListItems()
                }

                else -> throw IllegalArgumentException("未知首页分类: $categoryId")
            }
        }

    private fun List<JmAlbumMeta>?.toValidHomeListItems(): List<HomeSwiperComicListItemResponse.ListItem> =
        orEmpty()
            .filterNot { it.isPlaceholderAlbumMeta() }
            .map { it.toHomeListItem() }

    private fun parseOrderBy(raw: String?, fallback: OrderBy): OrderBy = when (raw) {
        "latest" -> OrderBy.LATEST
        "views" -> OrderBy.MOST_VIEWED
        "likes" -> OrderBy.MOST_LIKED
        "images" -> OrderBy.MOST_IMAGES
        else -> fallback
    }

    private fun parseCategory(raw: String?): Category = when (raw) {
        "doujin" -> Category.DOUJIN
        "single" -> Category.SINGLE
        "short" -> Category.SHORT
        "other" -> Category.OTHER
        "korean" -> Category.KOREAN
        "american" -> Category.AMERICAN
        "cosplay" -> Category.COSPLAY
        "3d" -> Category.IMAGE_3D
        else -> Category.ALL
    }

    override suspend fun getComicPicList(id: Int): NetWorkResult<ComicPicListResponse> =
        withContext(Dispatchers.IO) {
            try {
                when (val chapter = embeddedClientManager.getChapterImages(id.toString())) {
                    is EmbeddedChapterLoad.Images -> {
                        synchronized(imageCache) { imageCache[id] = chapter.images }
                        NetWorkResult.Success(buildComicPicListResponse(
                            id = id,
                            photoAlbumId = chapter.albumId,
                            photoScrambleId = chapter.scrambleId,
                            images = chapter.images,
                        ))
                    }
                    is EmbeddedChapterLoad.Empty -> NetWorkResult.Error(
                        when {
                            chapter.confirmedZero -> "此章节暂无图片"
                            chapter.expectedPages -> "章节有页数，但暂时未能取得图片列表"
                            else -> "暂时未能取得章节图片列表"
                        },
                    )
                    is EmbeddedChapterLoad.Failed -> NetWorkResult.Error(
                        "内置 API 获取图片列表失败（${chapter.failures.joinToString(" / ") { it.description() }}）",
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logError("EmbeddedApi", "chapter load type=${error.javaClass.simpleName}")
                NetWorkResult.Error("内置 API 获取图片列表失败（响应解析）")
            }
        }

    override suspend fun getComicList(
        page: Int,
        order: ComicSearchOrderFilter,
        searchContent: String,
        year: String,
        month: String,
    ): NetWorkResult<ComicListResponse> = safeEmbeddedCall("内置 API 搜索漫画失败") {
        withEmbeddedClient { client ->
            val query = SearchQuery.Builder()
                .text(searchContent)
                .page(page)
                .orderBy(order.toEmbeddedOrderBy())
                .build()
            // SDK 的 SearchQuery 没有 y/m；在 search() 调用期间注入，由拦截器补到 /search 上。
            EmbeddedSearchDateScope.withDate(EmbeddedSearchDate(year = year, month = month)) {
                client.search(query)
            }.toComicListResponse(searchContent)
        }
    }

    override suspend fun getWeekData(): NetWorkResult<WeekResponse> =
        safeEmbeddedCall("内置 API 获取周刊数据失败") {
            withEmbeddedClient { client ->
                val picks = client.getWeeklyPicksList()
                WeekResponse(
                    categories = picks.categories.map { category ->
                        WeekResponse.CategoryItem(
                            id = category.id(),
                            time = category.time(),
                            title = category.title(),
                        )
                    },
                    type = picks.type.map { type ->
                        WeekResponse.TypeItem(id = type.id(), title = type.title())
                    },
                )
            }
        }

    override suspend fun getWeekRecommendComicList(
        page: Int,
        categoryId: String,
        typeId: String,
    ): NetWorkResult<WeekRecommendComicResponse> =
        safeEmbeddedCall("内置 API 获取周刊详情失败") {
            withEmbeddedClient { client ->
                val detail = client.getWeeklyPicksDetail(categoryId)
                val validItems = detail.list.orEmpty().filterNot { it.isPlaceholderAlbumMeta() }
                WeekRecommendComicResponse(
                    total = validItems.size,
                    list = validItems.map { albumMeta ->
                        WeekRecommendComicResponse.ListItem(
                            id = albumMeta.id(),
                            author = albumMeta.authors().joinToString(", "),
                            description = albumMeta.description(),
                            name = albumMeta.title(),
                            image = albumMeta.image() ?: "",
                            category = WeekRecommendComicResponse.ListItem.Category(
                                id = albumMeta.category()?.id(),
                                title = albumMeta.category()?.title(),
                            ),
                            category_sub = WeekRecommendComicResponse.ListItem.Category(
                                id = albumMeta.subCategory()?.id(),
                                title = albumMeta.subCategory()?.title(),
                            ),
                            is_favorite = false,
                            update_at = 0,
                        )
                    },
                )
            }
        }

    override suspend fun getCommentList(
        page: Int,
        comicId: Int,
    ): NetWorkResult<CommentListResponse> =
        safeEmbeddedCall("内置 API 获取评论列表失败") {
            withEmbeddedClient { client ->
                val query = ForumQuery.album(comicId.toString())
                    .mode(ForumMode.ALL)
                    .page(page)
                    .build()
                val commentList = client.getComments(query)
                CommentListResponse(
                    list = commentList.list.map { it.toCommentListItem() },
                    total = commentList.total.toString(),
                )
            }
        }

    override suspend fun comment(
        content: String,
        comicId: Int,
        commentId: Int?,
    ): NetWorkResult<CommentComicResponse> = safeEmbeddedCall("内置 API 评论失败") {
        authenticatedEmbeddedClient.withClient(replayAfterRejection = false) { client ->
            submitEmbeddedComment(client, comicId.toString(), content, commentId?.toString())
        }
        CommentComicResponse(
            msg = "success",
            status = "ok",
            aid = comicId,
            cid = 0,
            spoiler = "0",
        )
    }

    override suspend fun createFavoriteFolder(name: String): NetWorkResult<Unit> =
        manageFavoriteFolder(FavoriteFolderType.ADD, "0", name, "创建收藏夹失败")

    override suspend fun deleteFavoriteFolder(folderId: String): NetWorkResult<Unit> =
        manageFavoriteFolder(FavoriteFolderType.DELETE, folderId, "", "删除收藏夹失败")

    override suspend fun renameFavoriteFolder(
        folderId: String,
        newName: String,
    ): NetWorkResult<Unit> = manageFavoriteFolder(
        FavoriteFolderType.EDIT,
        folderId,
        newName,
        "重命名收藏夹失败",
    )

    override suspend fun moveComicToFolder(
        comicId: Int,
        folderId: String,
    ): NetWorkResult<Unit> = manageFavoriteFolder(
        FavoriteFolderType.MOVE,
        folderId,
        "",
        "移动漫画到收藏夹失败",
        comicId.toString(),
    )

    override suspend fun getComicIdsByTag(tagName: String, maxPages: Int): Set<Int> {
        if (tagName.isBlank()) return emptySet()
        return withContext(Dispatchers.IO) {
            try {
                val client = getEmbeddedClient()
                val ids = mutableSetOf<Int>()
                for (page in 1..maxPages.coerceAtLeast(1)) {
                    val query = SearchQuery.Builder()
                        .text(tagName)
                        .mainTag(SearchMainTag.TAG)
                        .page(page)
                        .build()
                    val result = try {
                        client.search(query)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logError("EmbeddedComicDataSource", "搜索标签 [$tagName] 第${page}页失败：${e.message}")
                        break
                    }
                    val content = result.content().orEmpty()
                    if (content.isEmpty()) break
                    content.forEach { meta ->
                        meta.id().toIntOrNull()?.let { ids += it }
                    }
                    if (result.totalItems() <= page * 20) break
                    if (page < maxPages) delay(150)
                }
                log("EmbeddedComicDataSource", "标签 [$tagName] 获取到 ${ids.size} 个漫画ID")
                ids
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logError("EmbeddedComicDataSource", "获取标签 [$tagName] 漫画ID失败：${e.message}")
                emptySet()
            }
        }
    }

    override suspend fun downloadImageBytes(comicId: Int, imageIndex: Int): ByteArray? {
        val image = synchronized(imageCache) { imageCache[comicId]?.getOrNull(imageIndex) } ?: return null
        val imageUrl = fixImageUrl(image.getDownloadUrl())
        return withContext(Dispatchers.IO) {
            try {
                cleanHttpClient.newCall(buildImageRequest(imageUrl)).execute().use { response ->
                    if (!response.isSuccessful) {
                        logError(
                            "EmbeddedComicDataSource",
                            "下载图片失败 comicId=$comicId index=$imageIndex: HTTP ${response.code}",
                        )
                        return@withContext null
                    }
                    if (isClearlyNonImageContentType(response.header("Content-Type"))) return@withContext null
                    val body = response.body
                    val declared = body.contentLength()
                    if (declared == 0L) return@withContext null
                    if (declared > FALLBACK_IMAGE_MAX_BYTES) {
                        logError(
                            "EmbeddedComicDataSource",
                            "下载图片过大 comicId=$comicId index=$imageIndex size=$declared",
                        )
                        return@withContext null
                    }
                    // Stream with a hard cap so a huge body cannot OOM before any check.
                    val out = java.io.ByteArrayOutputStream()
                    body.byteStream().use { input ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var total = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            total += read
                            if (total > FALLBACK_IMAGE_MAX_BYTES) {
                                logError(
                                    "EmbeddedComicDataSource",
                                    "下载图片超过上限 comicId=$comicId index=$imageIndex",
                                )
                                return@withContext null
                            }
                            out.write(buffer, 0, read)
                        }
                    }
                    out.takeIf { it.size() > 0 }?.toByteArray()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logError(
                    "EmbeddedComicDataSource",
                    "下载图片异常 comicId=$comicId index=$imageIndex: type=${e.javaClass.simpleName}",
                )
                null
            }
        }
    }

    private suspend fun manageFavoriteFolder(
        type: FavoriteFolderType,
        folderId: String,
        name: String,
        operation: String,
        comicId: String = "",
    ): NetWorkResult<Unit> = safeEmbeddedCall<Unit>("内置 API $operation") {
        authenticatedEmbeddedClient.withClient(replayAfterRejection = false) { client ->
            client.manageFavoriteFolder(type, folderId, name, comicId)
        }
    }

    private fun ComicSearchOrderFilter.toEmbeddedOrderBy(): OrderBy = when (this) {
        ComicSearchOrderFilter.NEWEST -> OrderBy.LATEST
        ComicSearchOrderFilter.MOST_VIEWED -> OrderBy.MOST_VIEWED
        ComicSearchOrderFilter.MOST_PIC_COUNT -> OrderBy.MOST_IMAGES
        ComicSearchOrderFilter.MOST_LIKE_COUNT -> OrderBy.MOST_LIKED
    }

    private fun getEmbeddedClient() = embeddedClientManager.getClient()

    private suspend fun <T> withEmbeddedClient(
        block: suspend (io.github.jukomu.jmcomic.core.client.impl.JmApiClient) -> T,
    ): T =
        block(getEmbeddedClient())

    private fun fixImageUrl(url: String): String = fixEmbeddedImageUrl(url)

    private fun buildImageRequest(url: String): Request = Request.Builder()
        .url(url)
        .get()
        .header("User-Agent", DeviceWebViewUserAgent.currentOrChromeFallback())
        .header("Referer", "https://18comic.vip")
        .build()
}

internal fun buildComicPicListResponse(
    id: Int,
    photoAlbumId: String?,
    photoScrambleId: String?,
    images: List<JmImage>,
): ComicPicListResponse {
    return ComicPicListResponse(
        list = images.map { fixEmbeddedImageUrl(it.getDownloadUrl()) },
        __aId = photoAlbumId?.toIntOrNull() ?: id,
        __scrambleId = photoScrambleId?.toIntOrNull()
            ?: images.firstOrNull()?.scrambleId()?.toIntOrNull()
            ?: 0,
        __speed = "0",
    )
}

internal fun fixEmbeddedImageUrl(url: String): String {
    val secondHttps = url.indexOf("https://", 8)
    return if (secondHttps > 0) url.substring(secondHttps) else url
}
