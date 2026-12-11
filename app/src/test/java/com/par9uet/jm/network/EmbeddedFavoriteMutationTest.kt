package com.par9uet.jm.network

import com.par9uet.jm.core.network.NetWorkResult
import com.par9uet.jm.core.network.NetworkErrorKind
import com.par9uet.jm.core.network.OfficialApiSignature
import com.par9uet.jm.data.comic.toFavoriteMutationResult
import okhttp3.FormBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedFavoriteMutationTest {
    @Test
    fun `favorite toggle signs a post with the album id as the sole form field`() {
        val timestamp = "1700000000"
        val request = embeddedFavoriteMutationRequest(42, timestamp)
        val form = request.body as FormBody

        assertEquals("POST", request.method)
        assertEquals("/favorite", request.url.encodedPath)
        assertNull(request.url.query)
        assertEquals(1, form.size)
        assertEquals("aid", form.name(0))
        assertEquals("42", form.value(0))
        assertEquals(OfficialApiSignature.token(timestamp), request.header("Token"))
        assertEquals(OfficialApiSignature.tokenParam(timestamp), request.header("Tokenparam"))
    }

    @Test
    fun `only a successful explicit server direction confirms a toggle`() {
        assertEquals(EmbeddedFavoriteMutationOutcome.ADDED, parseEmbeddedFavoriteMutation("""{"status":"ok","type":"add"}"""))
        assertEquals(EmbeddedFavoriteMutationOutcome.REMOVED, parseEmbeddedFavoriteMutation("""{"status":"ok","type":"remove"}"""))

        val unconfirmed = listOf(
            """{"status":"error","type":"add"}""",
            """{"status":"ok"}""",
            """{"status":"ok","type":"other"}""",
            """{"status":"ok","type":true}""",
            """{"status":true,"type":"remove"}""",
            "true", "false", "null", "[]", "{",
        )
        unconfirmed.forEach { assertEquals(EmbeddedFavoriteMutationOutcome.UNCONFIRMED, parseEmbeddedFavoriteMutation(it)) }
    }

    @Test
    fun `opposite and ambiguous results never acknowledge the requested local mutation`() {
        val added = EmbeddedFavoriteMutationOutcome.ADDED
        val removed = EmbeddedFavoriteMutationOutcome.REMOVED
        assertTrue(added.toFavoriteMutationResult(added) is NetWorkResult.Success)
        assertTrue(removed.toFavoriteMutationResult(removed) is NetWorkResult.Success)

        val opposite = removed.toFavoriteMutationResult(added) as NetWorkResult.Error
        assertEquals(NetworkErrorKind.Server, opposite.kind)
        assertTrue(opposite.message.contains("实际执行了取消收藏"))
        assertEquals(NetworkErrorKind.Server, (added.toFavoriteMutationResult(removed) as NetWorkResult.Error).kind)

        val unknown = EmbeddedFavoriteMutationOutcome.UNCONFIRMED.toFavoriteMutationResult(added) as NetWorkResult.Error
        assertEquals(NetworkErrorKind.Parsing, unknown.kind)
        assertTrue(unknown.message.contains("未确认收藏变更"))
    }

    @Test
    fun `server cache flush serializes toggle and revert and retries a transient revert drop once`() {
        val sentinelIds = mutableListOf<Int>()
        val sequence = ArrayDeque(listOf(
            EmbeddedFavoriteMutationOutcome.ADDED,
            EmbeddedFavoriteMutationOutcome.REMOVED,
        ))
        val ok = syncEmbeddedFavoriteServerCache(sentinelAlbumId = 468_984) { id ->
            sentinelIds += id
            sequence.removeFirst()
        }
        assertTrue(ok)
        assertEquals(listOf(468_984, 468_984), sentinelIds)

        var unconfirmedCalls = 0
        org.junit.Assert.assertFalse(syncEmbeddedFavoriteServerCache {
            unconfirmedCalls++
            EmbeddedFavoriteMutationOutcome.UNCONFIRMED
        })
        assertEquals(1, unconfirmedCalls)

        var revertCalls = 0
        val recovered = syncEmbeddedFavoriteServerCache {
            when (++revertCalls) {
                1 -> EmbeddedFavoriteMutationOutcome.REMOVED
                2 -> throw java.io.EOFException("stale socket")
                else -> EmbeddedFavoriteMutationOutcome.ADDED
            }
        }
        assertTrue(recovered)
        assertEquals(3, revertCalls)
    }
}
