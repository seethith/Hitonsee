package com.par9uet.jm.storage

import javax.crypto.spec.SecretKeySpec
import com.par9uet.jm.core.model.User
import okhttp3.Cookie
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureCookieSessionTest {
    private val prefs = InMemorySharedPreferences()
    private val startupPrefs = InMemorySharedPreferences()
    private val secret = SecretKeySpec(ByteArray(32) { 4 }, "AES")
    private val secureStorage = SecureStorage(prefs, startupPrefs, cryptoManager = CryptoManager { secret })
    private var now = 1_700_000_000_000L

    private fun store() = SecureCookieStorage(secureStorage) { now }
    private fun cookie(value: String, host: String = "18comic.vip") = Cookie.Builder().name("AVS").value(value)
        .hostOnlyDomain(host).path("/").build()

    @Test fun `JWT and AVS persist together and non-session cookie updates keep JWT`() {
        val first = store()
        assertTrue(first.setSession(listOf(cookie("one")), "jwt-one"))
        val restarted = store()
        assertEquals("one", restarted.get().single().value)
        assertEquals("jwt-one", restarted.bearerToken())
        assertEquals("jwt-one", restarted.bearerToken("18comic.vip"))
        assertNull(restarted.bearerToken("sibling.example"))

        assertTrue(restarted.set(listOf(cookie("two"))))
        assertEquals("jwt-one", store().bearerToken())
        assertEquals("two", store().get().single().value)

        now += 60 * 60 * 1_000L
        assertNull(store().bearerToken())
        store().remove()
        assertTrue(store().get().isEmpty())
        assertNull(store().bearerToken())
    }

    @Test fun `recovering another host preserves separate JWTs and changing accounts replaces them`() {
        val firstHost = "first.example"
        val secondHost = "second.example"
        val first = cookie("one", firstHost)
        val second = cookie("two", secondHost)
        val user = User.create().copy(id = 7)
        assertTrue(store().setAuthenticatedSession(listOf(first), "jwt-one", user, firstHost, false))
        assertTrue(store().setAuthenticatedSession(listOf(first, second), "jwt-two", user, secondHost, true))
        assertEquals("jwt-one", store().bearerToken(firstHost))
        assertEquals("jwt-two", store().bearerToken(secondHost))

        assertTrue(store().setAuthenticatedSession(listOf(second), "jwt-other", user.copy(id = 8), secondHost, false))
        assertNull(store().bearerToken(firstHost))
        assertEquals("jwt-other", store().bearerToken(secondHost))
    }

    @Test fun `legacy cookie session remains readable without a JWT`() {
        assertTrue(secureStorage.set("cookie", listOf(cookie("legacy"))) is StorageWriteResult.Success)
        val migrated = store()
        assertEquals("legacy", migrated.get().single().value)
        assertNull(migrated.bearerToken())
        assertTrue(migrated.setSession(listOf(cookie("new")), "jwt-new"))
        assertEquals("jwt-new", store().bearerToken())
    }

    @Test fun `corrupt new session does not revive a legacy account`() {
        assertTrue(secureStorage.set("cookie", listOf(cookie("old-account"))) is StorageWriteResult.Success)
        prefs.edit().putString("auth_session", "corrupt").commit()

        assertTrue(store().get().isEmpty())
        assertNull(store().bearerToken())
    }
}
