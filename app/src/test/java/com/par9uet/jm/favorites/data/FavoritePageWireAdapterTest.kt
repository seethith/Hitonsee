package com.par9uet.jm.favorites.data

import com.par9uet.jm.core.network.OfficialApiSignature
import com.par9uet.jm.network.EmbeddedApiException
import com.par9uet.jm.network.EmbeddedApiFailureKind
import com.par9uet.jm.network.embeddedFavoriteRequest
import com.par9uet.jm.network.parseEmbeddedFavoritePage
import io.github.jukomu.jmcomic.api.model.FavoriteQuery
import io.github.jukomu.jmcomic.core.constant.JmConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class FavoritePageWireAdapterTest {
    @Test
    fun `page capacity comes from decrypted response instead of SDK fixed twenty`() {
        val result = parseEmbeddedFavoritePage(
            """{"total":"23","count":7,"list":[{"id":"42","name":"example"}],"folder_list":[{"FID":"4","name":"Folder"}]}""",
            query(folder = 0, page = 1),
        ).toRemotePage()

        assertEquals(23, result.totalItems)
        assertEquals(7, result.reportedCount)
        assertEquals(4, result.totalPages)
        assertEquals(listOf(42), result.items.map { it.albumId })
        assertEquals("Folder", result.folders[4])
    }

    @Test
    fun `missing capacity remains unknown while returned IDs and total are preserved`() {
        val result = parseEmbeddedFavoritePage(
            """{"total":23,"list":[{"id":"42"}]}""",
            query(folder = 4, page = 2),
        ).toRemotePage()

        assertEquals(23, result.totalItems)
        assertEquals(listOf(42), result.items.map { it.albumId })
        assertNull(result.reportedCount)
        assertEquals(0, result.totalPages)
    }

    @Test
    fun `invalid total and missing authoritative folder catalog remain failures`() {
        for (payload in listOf(
            """{"total":-1,"list":[],"folder_list":[]}""",
            """{"total":"bogus","list":[],"folder_list":[]}""",
            """{"total":0,"count":20,"list":[]}""",
        )) {
            val error = assertThrows(EmbeddedApiException::class.java) {
                parseEmbeddedFavoritePage(payload, query(folder = 0, page = 1))
            }
            assertEquals(EmbeddedApiFailureKind.RESPONSE, error.failure.kind)
        }
    }

    @Test
    fun `advisory count and stale total do not discard usable favorite rows`() {
        val result = parseEmbeddedFavoritePage(
            """{"total":1,"count":"bogus","list":[{"id":"41"},{"id":"42"}],"folder_list":[]}""",
            query(folder = 0, page = 1),
        ).toRemotePage()
        assertEquals(1, result.totalItems)
        assertNull(result.reportedCount)
        assertEquals(listOf(41, 42), result.items.map { it.albumId })
    }

    @Test
    fun `read keeps SDK route shape and official signature time`() {
        val scoped = embeddedFavoriteRequest(query(folder = 4, page = 2))
        assertEquals("GET", scoped.method)
        assertEquals(JmConstants.PLACEHOLDER_HOST, scoped.url.host)
        assertEquals("/favorite", scoped.url.encodedPath)
        assertEquals("4", scoped.url.queryParameter("folder_id"))
        assertEquals("2", scoped.url.queryParameter("page"))
        val timestamp = checkNotNull(scoped.header("Tokenparam")).substringBefore(',')
        assertEquals(OfficialApiSignature.token(timestamp), scoped.header("Token"))
        assertNull(embeddedFavoriteRequest(query(folder = 0, page = 1)).url.queryParameter("folder_id"))
    }

    private fun query(folder: Int, page: Int): FavoriteQuery =
        FavoriteQuery.Builder().folderId(folder).page(page).build()
}
