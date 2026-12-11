package com.par9uet.jm.favorites.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

class FavoriteSnapshotPaginationTest {
    @Test
    fun `verified capacity enables successive pairs and preserves server page order`() = runTest {
        val singles = mutableListOf<Int>()
        val pairs = mutableListOf<Pair<Int, Int>>()
        val progress = mutableListOf<Int>()
        val result = readFavoriteSnapshotPages(
            folderId = 0,
            onProgress = { read, _ -> progress += read },
            readPagePair = { first, second, acceptFirst ->
                pairs += first to second
                val secondStarted = CompletableDeferred<Unit>()
                readFavoritePagePair(
                    readFirst = {
                        secondStarted.await()
                        page(first, total = 9)
                    },
                    readSecond = {
                        secondStarted.complete(Unit)
                        page(second, total = 9)
                    },
                    acceptFirst = acceptFirst,
                )
            },
        ) { page ->
            singles += page
            page(page, total = 9)
        }

        assertEquals(listOf(1), singles)
        assertEquals(listOf(2 to 3, 4 to 5), pairs)
        assertEquals(listOf(2, 4, 6, 8, 9), progress)
        assertEquals((1..9).toList(), result.items.map { it.albumId })
        assertEquals(listOf(1, 2), result.firstPageIds)
    }

    @Test
    fun `overlap inside a staged pair returns later reads to serial verification`() = runTest {
        val singles = mutableListOf<Int>()
        val pairs = mutableListOf<Pair<Int, Int>>()
        val result = readFavoriteSnapshotPages(
            folderId = 0,
            readPagePair = { first, second, acceptFirst ->
                pairs += first to second
                readFavoritePagePair(
                    readFirst = { page(2..3, total = 11) },
                    readSecond = { page(4..5, total = 11) },
                    acceptFirst = acceptFirst,
                )
            },
        ) { page ->
            singles += page
            val ids = if (page == 1) 1..2 else (page * 2 - 2)..(page * 2 - 1)
            page(ids, total = 11)
        }

        assertEquals(listOf(1, 4, 5, 6), singles)
        assertEquals(listOf(2 to 3), pairs)
        assertEquals((1..11).toList(), result.items.map { it.albumId })
    }

    @Test
    fun `a shorter listing or unknown capacity cannot schedule a pair`() = runTest {
        val scopes = listOf(4 to 2, 6 to null)
        for ((total, capacity) in scopes) {
            val singles = mutableListOf<Int>()
            val result = readFavoriteSnapshotPages(
                folderId = 0,
                readPagePair = { _, _, _ -> error("unexpected pair") },
            ) { page ->
                singles += page
                page(page, total).copy(reportedCount = capacity)
            }
            assertEquals((1..total / 2).toList(), singles)
            assertEquals((1..total).toList(), result.items.map { it.albumId })
        }
    }

    @Test
    fun `a transport failure in an unneeded partner does not discard a complete listing`() = runTest {
        val partnerStarted = CompletableDeferred<Unit>()
        val result = readFavoriteSnapshotPages(
            folderId = 0,
            readPagePair = { _, _, acceptFirst ->
                readFavoritePagePair(
                    readFirst = {
                        partnerStarted.await()
                        page(3..5, total = 5)
                    },
                    readSecond = {
                        partnerStarted.complete(Unit)
                        throw SocketTimeoutException()
                    },
                    acceptFirst = acceptFirst,
                )
            },
        ) { page ->
            assertEquals(1, page)
            page(1..2, total = 5)
        }

        assertEquals((1..5).toList(), result.items.map { it.albumId })
    }

    @Test
    fun `a required partner failure is propagated after accepting the first page of the pair`() = runTest {
        val failure = SocketTimeoutException()
        val progress = mutableListOf<Int>()
        val result = runCatching {
            readFavoriteSnapshotPages(
                folderId = 0,
                onProgress = { read, _ -> progress += read },
                readPagePair = { first, _, acceptFirst ->
                    readFavoritePagePair(
                        readFirst = { page(first, total = 5) },
                        readSecond = { throw failure },
                        acceptFirst = acceptFirst,
                    )
                },
            ) { page -> page(page, total = 5) }
        }

        assertSame(failure, result.exceptionOrNull())
        assertEquals(listOf(2, 4), progress)
    }

    @Test
    fun `changing total inside a pair restarts from page one without staging another pair`() = runTest {
        val singles = mutableListOf<Int>()
        var readFirstSnapshot = true
        val result = readFavoriteSnapshotPages(
            folderId = 0,
            readPagePair = { _, _, acceptFirst ->
                assertTrue(readFirstSnapshot)
                readFirstSnapshot = false
                readFavoritePagePair(
                    readFirst = { page(2, total = 6) },
                    readSecond = { page(3, total = 5) },
                    acceptFirst = acceptFirst,
                )
            },
        ) { page ->
            singles += page
            val offset = if (readFirstSnapshot) 0 else 10
            val ids = ((page - 1) * 2 + 1)..minOf(page * 2, 5)
            page(ids.map { it + offset }, total = 5)
        }

        assertEquals(listOf(1, 1, 2, 3), singles)
        assertEquals((11..15).toList(), result.items.map { it.albumId })
    }

    @Test
    fun `batch reader fetches up to four pages concurrently and delivers them in ascending order`() = runTest {
        val batches = mutableListOf<List<Int>>()
        val result = readFavoriteSnapshotPages(
            folderId = 0,
            readPageBatch = { pages, acceptPage ->
                batches += pages
                readFavoritePageBatch(
                    pages = pages,
                    readPage = { p -> page(p, total = 11) },
                    acceptPage = acceptPage,
                )
            },
        ) { p -> page(p, total = 11) }

        assertEquals(listOf(listOf(2, 3, 4, 5)), batches)
        assertEquals((1..11).toList(), result.items.map { it.albumId })
    }

    private fun page(number: Int, total: Int): FavoriteRemotePage =
        page(((number - 1) * 2 + 1)..minOf(number * 2, total), total)

    private fun page(ids: Iterable<Int>, total: Int): FavoriteRemotePage = FavoriteRemotePage(
        items = ids.map { FavoriteRemoteItem(it, "synthetic") },
        folders = emptyMap(),
        totalItems = total,
        totalPages = 0,
        reportedCount = 2,
    )
}
