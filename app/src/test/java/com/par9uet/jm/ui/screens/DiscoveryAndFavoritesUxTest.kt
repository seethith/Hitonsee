package com.par9uet.jm.ui.screens

import com.par9uet.jm.data.models.FavoriteSortOrder
import com.par9uet.jm.data.models.TagFilterLogic
import com.par9uet.jm.favorites.data.buildFavoriteIdsQuery
import com.par9uet.jm.favorites.data.buildFavoritePagingQuery
import com.par9uet.jm.ui.components.computeDragScrollTarget
import com.par9uet.jm.ui.components.computeFastScrollTargetIndex
import com.par9uet.jm.ui.components.computeGridScrollFraction
import com.par9uet.jm.ui.screens.readScreen.computeChapterPullProgress
import com.par9uet.jm.ui.viewModel.HomeRankingBoard
import com.par9uet.jm.ui.viewModel.pickPersonalizedRecommendTag
import com.par9uet.jm.utils.formatAlbumAddTimeCompact
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class DiscoveryAndFavoritesUxTest {
    @Test
    fun `extractDirectComicId matches plain digits and JM-prefixed codes only`() {
        assertEquals(422866, extractDirectComicId("422866"))
        assertEquals(422866, extractDirectComicId("JM422866"))
        assertEquals(422866, extractDirectComicId("  jm 422866  "))
        assertNull(extractDirectComicId("123"))
        assertNull(extractDirectComicId("原神 422866"))
        assertNull(extractDirectComicId(""))
    }

    @Test
    fun `pickPersonalizedRecommendTag ignores generic noise tags and selects weighted favorite tag`() {
        val tags = mapOf(
            "中文" to 100,
            "漢化" to 90,
            "全彩" to 80,
            "纯爱" to 12,
        )
        assertEquals("纯爱", pickPersonalizedRecommendTag(tags, Random(1)))
        assertNull(pickPersonalizedRecommendTag(mapOf("中文" to 50, "汉化" to 20), Random(1)))
    }

    @Test
    fun `home ranking boards expose exactly the six official endpoints`() {
        assertEquals(
            listOf(
                "builtin_day_hot",
                "builtin_week_hot",
                "builtin_month_hot",
                "builtin_all_hot",
                "builtin_most_liked",
                "builtin_most_images",
            ),
            HomeRankingBoard.entries.map { it.backendCategoryId },
        )
    }

    @Test
    fun `formatAlbumAddTimeCompact formats numeric dates without Chinese suffixes`() {
        val previous = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
        try {
            assertEquals("", formatAlbumAddTimeCompact(""))
            assertEquals("2024-03-15", formatAlbumAddTimeCompact("2024-3-15"))
            assertEquals("2024-12-01", formatAlbumAddTimeCompact("2024/12/1 08:30:00"))
            assertEquals("2026-03-06", formatAlbumAddTimeCompact("1772762965"))
        } finally {
            TimeZone.setDefault(previous)
        }
    }

    @Test
    fun `computeChapterPullProgress clamps smoothly for both prev and next directions`() {
        assertEquals(0f, computeChapterPullProgress(0f, 100f), 0.0001f)
        assertEquals(0.5f, computeChapterPullProgress(50f, 100f), 0.0001f)
        assertEquals(1f, computeChapterPullProgress(-140f, 100f), 0.0001f)
        assertEquals(0f, computeChapterPullProgress(50f, 0f), 0.0001f)
    }

    @Test
    fun `computeFastScrollTargetIndex clamps fraction and applies header offset`() {
        assertEquals(1, computeFastScrollTargetIndex(0f, itemCount = 100, headerOffset = 1))
        assertEquals(100, computeFastScrollTargetIndex(1f, itemCount = 100, headerOffset = 1))
        assertEquals(51, computeFastScrollTargetIndex(0.5f, itemCount = 100, headerOffset = 1))
        assertEquals(0, computeFastScrollTargetIndex(-0.5f, itemCount = 1, headerOffset = 0))
    }

    @Test
    fun `computeGridScrollFraction interpolates smoothly with constant viewport rows`() {
        // 99 items in 3 columns = 33 rows; viewport = 900px, stride = 300px => 3 viewport rows => maxScrollRows = 30.
        val rowStart = computeGridScrollFraction(
            firstVisibleItemIndex = 1,
            firstVisibleItemScrollOffset = 0,
            rowStridePx = 300,
            viewportHeightPx = 900,
            totalContentCount = 99,
            headerOffset = 1,
            columns = 3,
        )
        val rowMid = computeGridScrollFraction(
            firstVisibleItemIndex = 1,
            firstVisibleItemScrollOffset = 150,
            rowStridePx = 300,
            viewportHeightPx = 900,
            totalContentCount = 99,
            headerOffset = 1,
            columns = 3,
        )
        val nextRowStart = computeGridScrollFraction(
            firstVisibleItemIndex = 4,
            firstVisibleItemScrollOffset = 0,
            rowStridePx = 300,
            viewportHeightPx = 900,
            totalContentCount = 99,
            headerOffset = 1,
            columns = 3,
        )
        assertEquals(0f, rowStart, 0.0001f)
        assertEquals(0.5f / 30f, rowMid, 0.0001f)
        assertEquals(1.0f / 30f, nextRowStart, 0.0001f)

        val (dragIdx, dragSub) = computeDragScrollTarget(
            fraction = 0.5f,
            rowStridePx = 300,
            viewportHeightPx = 900,
            totalContentCount = 99,
            headerOffset = 1,
            columns = 3,
        )
        assertEquals(1 + 15 * 3, dragIdx)
        assertEquals(0, dragSub)
    }

    @Test
    fun `favorite queries respect oldest sort order and unread exclusion`() {
        val oldestSql = buildFavoritePagingQuery(
            accountId = 1,
            blockedTagList = emptyList(),
            searchText = "",
            selectedTags = emptySet(),
            selectedAuthors = emptySet(),
            folderId = 0,
            tagLogic = TagFilterLogic.AND,
            sortOrder = FavoriteSortOrder.OLDEST,
            excludedAlbumIds = setOf(101, 202),
        ).sql
        assertTrue(oldestSql.contains("ORDER BY MIN(m.remoteOrder) DESC, c.albumId DESC"))
        assertTrue(oldestSql.contains("c.albumId NOT IN (101,202)"))

        val idsSql = buildFavoriteIdsQuery(
            accountId = 1,
            blockedTagList = emptyList(),
            searchText = "",
            selectedTags = emptySet(),
            selectedAuthors = emptySet(),
            folderId = 0,
            tagLogic = TagFilterLogic.AND,
        ).sql
        assertTrue(idsSql.startsWith("SELECT c.albumId FROM favorite_comics"))
    }
}
