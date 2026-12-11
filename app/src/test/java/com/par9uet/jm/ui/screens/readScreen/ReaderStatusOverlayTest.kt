package com.par9uet.jm.ui.screens.readScreen

import com.par9uet.jm.data.models.ComicChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderStatusOverlayTest {
    @Test
    fun `chapter label prefers current chapter name then numbered fallback then comic title`() {
        val chapters = listOf(
            ComicChapter(id = 101, name = "第1话 序章"),
            ComicChapter(id = 102, name = "   "),
        )

        assertEquals("第1话 序章", resolveReaderChapterLabel(chapters, 0, "整本标题"))
        assertEquals("第2话", resolveReaderChapterLabel(chapters, 1, "整本标题"))
        assertEquals("整本标题", resolveReaderChapterLabel(chapters, -1, " 整本标题 "))
        assertEquals("", resolveReaderChapterLabel(emptyList(), -1, null))
    }

    @Test
    fun `progress text clamps one-based page index and joins chapter label cleanly`() {
        assertEquals("第3话 · 12/45", formatReaderProgressText("第3话", currentPageIndex = 11, totalPages = 45))
        assertEquals("1/45", formatReaderProgressText("", currentPageIndex = -2, totalPages = 45))
        assertEquals("45/45", formatReaderProgressText("  ", currentPageIndex = 99, totalPages = 45))
        assertEquals("", formatReaderProgressText("第3话", currentPageIndex = 0, totalPages = 0))
    }

    @Test
    fun `battery percent and formatting handle charging and edge inputs`() {
        assertEquals(82, computeBatteryPercent(level = 82, scale = 100))
        assertEquals(50, computeBatteryPercent(level = 1, scale = 2))
        assertNull(computeBatteryPercent(level = -1, scale = 100))
        assertNull(computeBatteryPercent(level = 50, scale = 0))

        assertEquals("82%", formatReaderBatteryText(82, isCharging = false))
        assertEquals("⚡82%", formatReaderBatteryText(82, isCharging = true))
        assertEquals("100%", formatReaderBatteryText(120, isCharging = false))
        assertEquals("", formatReaderBatteryText(null, isCharging = false))
    }
}
