package com.par9uet.jm.data.models

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JmPlaceholderFilterTest {
    @Test
    fun `drops official zq draft entries with no author and no description`() {
        assertTrue(
            isJmPlaceholderComic(
                id = 1497673,
                name = "zq",
                authors = emptyList(),
                description = "",
                updateAt = 0L,
            ),
        )
        assertTrue(
            isJmPlaceholderComic(
                id = 1497674,
                name = "zq",
                authors = listOf(""),
                description = null,
                updateAt = null,
            ),
        )
        assertTrue(
            isJmPlaceholderComic(
                id = 1497675,
                name = "zq01",
                authors = emptyList(),
                description = "",
                updateAt = 0L,
            ),
        )
    }

    @Test
    fun `preserves real comics even when image or author is empty`() {
        assertFalse(
            isJmPlaceholderComic(
                id = 1136963,
                name = "我的升級方式不太對勁",
                authors = listOf("柴又"),
                description = "",
                updateAt = 1797069043L,
            ),
        )
        assertFalse(
            isJmPlaceholderComic(
                id = 99,
                name = "无分类",
                authors = emptyList(),
                description = "",
                updateAt = 0L,
            ),
        )
        assertFalse(
            isJmPlaceholderComic(
                id = 123,
                name = "zq",
                authors = listOf("真实作者"),
                description = "",
                updateAt = 0L,
            ),
        )
        assertFalse(
            isJmPlaceholderComic(
                id = 124,
                name = "AI",
                authors = emptyList(),
                description = "真实简介",
                updateAt = 0L,
            ),
        )
    }
}
