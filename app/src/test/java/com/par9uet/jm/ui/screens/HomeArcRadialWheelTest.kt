package com.par9uet.jm.ui.screens

import androidx.compose.ui.geometry.Offset
import com.par9uet.jm.ui.viewModel.HomeBrowseGenre
import com.par9uet.jm.ui.viewModel.HomeDiscoverMode
import com.par9uet.jm.ui.viewModel.HomeRankingBoard
import com.par9uet.jm.ui.viewModel.HomeViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeArcRadialWheelTest {
    private val samplePromotes = listOf(
        HomeViewModel.HomeCategoryInfo("net_0", "C108&推薦本本"),
        HomeViewModel.HomeCategoryInfo("net_1", "連載更新→右滑看更多→"),
        HomeViewModel.HomeCategoryInfo("net_2", "禁漫去碼&全彩化"),
        HomeViewModel.HomeCategoryInfo("net_3", "禁漫漢化組"),
        HomeViewModel.HomeCategoryInfo("net_4", "韓漫更新"),
    )

    @Test
    fun `sanitizePromoteTitle cleans noisy arrows and traditional suffixes`() {
        assertEquals("C108推荐", sanitizePromoteTitle("C108&推薦本本"))
        assertEquals("连载更新", sanitizePromoteTitle("連載更新→右滑看更多→"))
        assertEquals("去码全彩", sanitizePromoteTitle("禁漫去碼&全彩化"))
        assertEquals("禁漫汉化", sanitizePromoteTitle("禁漫漢化組"))
        assertEquals("韩漫更新", sanitizePromoteTitle("韓漫更新"))
    }

    @Test
    fun `shortenDialLabel adapts future Comiket numbers and concise Chinese tags`() {
        assertEquals("C108", shortenDialLabel("C108推荐"))
        assertEquals("C109", shortenDialLabel("C109推荐"))
        assertEquals("连载", shortenDialLabel("连载更新"))
        assertEquals("去码", shortenDialLabel("去码全彩"))
        assertEquals("汉化", shortenDialLabel("禁漫汉化"))
        assertEquals("韩漫", shortenDialLabel("韩漫更新"))
    }

    @Test
    fun `inner mode ring exposes 4 orthogonal modes and maps outer ring cleanly`() {
        val inner = buildInnerModeSectors(HomeDialMode.RANKING, hasPromoteSections = true)
        assertEquals(listOf("专题", "排行", "分类", "探索"), inner.map { it.shortLabel })
        assertTrue(inner[1].isActive)

        val uiState = HomeViewModel.HomeUIState(
            categories = samplePromotes + HomeViewModel.EMBEDDED_CATEGORIES,
            selectedCategoryId = HomeViewModel.CATEGORY_RANKING,
            rankingBoard = HomeRankingBoard.ALL,
        )
        val rankingOuter = buildOuterOptionSectors(HomeDialMode.RANKING, uiState, samplePromotes)
        assertEquals(listOf("日榜", "周榜", "月榜", "总榜", "最多喜欢", "最多图片"), rankingOuter.map { it.shortLabel })
        assertTrue(rankingOuter[3].isActive)

        val exploreOuter = buildOuterOptionSectors(HomeDialMode.EXPLORE, uiState, samplePromotes)
        assertEquals(listOf("最新", "猜你", "随机", "周刊", "食堂"), exploreOuter.map { it.shortLabel })

        val topicsOuter = buildOuterOptionSectors(HomeDialMode.TOPICS, uiState, samplePromotes)
        assertEquals(listOf("C108", "连载", "去码", "汉化", "韩漫"), topicsOuter.map { it.shortLabel })

        val browseOuter = buildOuterOptionSectors(HomeDialMode.BROWSE, uiState, samplePromotes)
        assertEquals(9, browseOuter.size)
        assertEquals("Cos", browseOuter[6].shortLabel)
    }

    @Test
    fun `hitTestAnnularDial distinguishes hub, inner mode ring, outer option ring, and outside`() {
        val uiState = HomeViewModel.HomeUIState(
            categories = samplePromotes + HomeViewModel.EMBEDDED_CATEGORIES,
            selectedCategoryId = HomeViewModel.CATEGORY_DISCOVER,
            discoverMode = HomeDiscoverMode.RANDOM,
        )
        val inner = buildInnerModeSectors(HomeDialMode.EXPLORE, hasPromoteSections = true)
        val outer = buildOuterOptionSectors(HomeDialMode.EXPLORE, uiState, samplePromotes)
        val pivot = Offset(0f, 500f)

        val hubHit = hitTestAnnularDial(
            pointer = Offset(30f, 500f),
            pivot = pivot,
            hubRadiusPx = 56f,
            innerInnerR = 60f,
            innerOuterR = 136f,
            outerInnerR = 140f,
            outerOuterR = 224f,
            extraOuterSlopPx = 30f,
            innerSectors = inner,
            outerSectors = outer,
        )
        assertEquals(DialHitResult.Hub, hubHit)

        val outsideHit = hitTestAnnularDial(
            pointer = Offset(310f, 500f),
            pivot = pivot,
            hubRadiusPx = 56f,
            innerInnerR = 60f,
            innerOuterR = 136f,
            outerInnerR = 140f,
            outerOuterR = 224f,
            extraOuterSlopPx = 30f,
            innerSectors = inner,
            outerSectors = outer,
        )
        assertEquals(DialHitResult.Outside, outsideHit)

        val innerHit = hitTestAnnularDial(
            pointer = Offset(98f, 470f),
            pivot = pivot,
            hubRadiusPx = 56f,
            innerInnerR = 60f,
            innerOuterR = 136f,
            outerInnerR = 140f,
            outerOuterR = 224f,
            extraOuterSlopPx = 30f,
            innerSectors = inner,
            outerSectors = outer,
        )
        assertTrue(innerHit is DialHitResult.Inner)

        // Outer ring at angle 0° -> middle item of 5 ("随机")
        val outerHit = hitTestAnnularDial(
            pointer = Offset(185f, 500f),
            pivot = pivot,
            hubRadiusPx = 56f,
            innerInnerR = 60f,
            innerOuterR = 136f,
            outerInnerR = 140f,
            outerOuterR = 224f,
            extraOuterSlopPx = 30f,
            innerSectors = inner,
            outerSectors = outer,
        )
        assertTrue(outerHit is DialHitResult.Outer)
        assertEquals("随机", (outerHit as DialHitResult.Outer).sector.shortLabel)
    }

    @Test
    fun `resolveMinimalHomeTopTitle formats every channel cleanly`() {
        assertEquals(
            "C108推荐",
            resolveMinimalHomeTopTitle(
                HomeViewModel.HomeUIState(selectedCategoryId = "net_0"),
                samplePromotes,
            ),
        )
        assertEquals(
            "排行榜 · 月榜",
            resolveMinimalHomeTopTitle(
                HomeViewModel.HomeUIState(
                    selectedCategoryId = HomeViewModel.CATEGORY_RANKING,
                    rankingBoard = HomeRankingBoard.MONTH,
                ),
                samplePromotes,
            ),
        )
        assertEquals(
            "分类 · 韩漫",
            resolveMinimalHomeTopTitle(
                HomeViewModel.HomeUIState(
                    selectedCategoryId = HomeViewModel.CATEGORY_BROWSE,
                    browseGenre = HomeBrowseGenre.KOREAN,
                ),
                samplePromotes,
            ),
        )
    }
}
