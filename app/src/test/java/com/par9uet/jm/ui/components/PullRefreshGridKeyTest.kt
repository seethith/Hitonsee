package com.par9uet.jm.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class PullRefreshGridKeyTest {
    @Test
    fun fallsBackSafelyWhenPlaceholderFillsOrListGrowsAfterSnapshot() {
        val stableKeys = listOf<Any?>(101, null)

        // Normal stable key hit
        assertEquals(101, resolvePagingGridItemKey(0, "a", true, stableKeys) { 101 })

        // Placeholder in snapshot became non-null before itemKey ran -> must not throw NPE
        assertEquals("202#1", resolvePagingGridItemKey(1, "b", true, stableKeys) { 202 })

        // Paging list grew past snapshot size -> must not throw IndexOutOfBoundsException
        assertEquals("303#2", resolvePagingGridItemKey(2, "c", true, stableKeys) { 303 })

        // Null item still yields placeholder key
        assertEquals("paging_placeholder_1", resolvePagingGridItemKey(1, null, true, stableKeys) { 202 })
    }
}
