package com.par9uet.jm.ui.viewModel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExtractCodeExtractionTest {
    @Test
    fun extractsExplicitJmCodeOrStandaloneDigitsWithoutJoiningYear() {
        assertEquals("422866", extractComicCode("2026年推荐 JM422866 必看"))
        assertEquals("422866", extractComicCode("2026年推荐 422866 必看"))
        assertEquals("422866", extractComicCode("422 866"))
        assertEquals("999999999999999", extractComicCode("999999999999999"))
        assertNull(extractComicCode("没有任何数字"))
    }
}
