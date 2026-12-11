package com.par9uet.jm.network

import com.par9uet.jm.storage.DohPreferences
import com.par9uet.jm.storage.DohPreferencesEditor
import com.par9uet.jm.storage.DohSettingsState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DohManagerTest {
    @Test
    fun `disabled DoH uses system resolver and publishes inactive status`() {
        val prefs = FakePreferences(DohSettingsState(enabled = false, autoStart = false))
        val manager = DohManager(prefs, FakeEditor(prefs))

        val addresses = manager.lookup("127.0.0.1")

        assertEquals(listOf("127.0.0.1"), addresses.map { it.hostAddress })
        assertFalse(manager.status.value.active)
    }

    @Test
    fun `auto start remains off until explicitly enabled`() = runTest {
        val prefs = FakePreferences(DohSettingsState(enabled = true, autoStart = false))
        val editor = FakeEditor(prefs)
        val manager = DohManager(prefs, editor)

        manager.init()
        assertFalse(manager.status.value.active)

        manager.setEnabled(true)
        assertEquals(true, editor.enabled)

        // Whether the TLS client can be initialized in this JVM, an enabled DoH session must
        // never fall through to Dns.SYSTEM when the resolver is unavailable.
        if (!manager.status.value.active) {
            assertThrows(UnknownHostException::class.java) { manager.lookup("example.com") }
        }
    }

    @Test
    fun `server selection and custom server validation update persisted settings`() {
        val prefs = FakePreferences(DohSettingsState(enabled = false))
        val editor = FakeEditor(prefs)
        val manager = DohManager(prefs, editor)

        manager.selectServer(DOH_SERVER_ALIDNS)
        assertEquals(DOH_SERVER_ALIDNS, editor.serverId)

        manager.saveCustomServer("测试", "https://dns.example/dns-query")
        assertEquals(DOH_SERVER_CUSTOM, editor.serverId)
        assertEquals("测试", editor.customName)
        assertEquals("https://dns.example/dns-query", editor.customUrl)
    }

    @Test
    fun `auto select fastest preference round-trips through the editor`() {
        val prefs = FakePreferences(DohSettingsState())
        val manager = DohManager(prefs, FakeEditor(prefs))

        assertEquals(true, manager.setAutoSelectFastest(false))
        assertFalse(prefs.doh.value.autoSelectFastest)
    }

    @Test
    fun `auto select is skipped without probing when disabled or DoH is inactive`() = runTest {
        // Both guards must return before any probe is attempted, otherwise a disabled feature would
        // still pay for four DNS lookups on every launch.
        val autoSelectOff = FakePreferences(
            DohSettingsState(enabled = true, autoStart = true, autoSelectFastest = false)
        )
        assertEquals(null, DohManager(autoSelectOff, FakeEditor(autoSelectOff)).autoSelectFastest())

        val dohOff = FakePreferences(
            DohSettingsState(enabled = false, autoStart = true, autoSelectFastest = true)
        )
        assertEquals(null, DohManager(dohOff, FakeEditor(dohOff)).autoSelectFastest())
    }

    @Test
    fun `resolves a DNS response and reuses the address until the network changes`() {
        val requests = AtomicInteger()
        val manager = fakeResolver { _, request -> answer(request, requests.incrementAndGet()) }

        assertEquals("192.0.2.1", manager.lookup(TEST_HOST).single().hostAddress)
        assertEquals("192.0.2.1", manager.lookup(TEST_HOST).single().hostAddress)
        assertEquals(1, requests.get())
        assertEquals(1, manager.status.value.cacheEntryCount)

        manager.onNetworkChanged()

        assertEquals(0, manager.status.value.cacheEntryCount)
        assertEquals("192.0.2.2", manager.lookup(TEST_HOST).single().hostAddress)
        assertEquals(2, requests.get())
    }

    @Test
    fun `DoH HTTP failure stays visible and the selected server resolves independently`() {
        val manager = fakeResolver { server, request ->
            if (server.id == DOH_SERVER_TENCENT) response(request, code = 503) else answer(request, 9)
        }

        assertThrows(UnknownHostException::class.java) { manager.lookup(TEST_HOST) }
        assertTrue(manager.status.value.lastError.contains("503"))

        assertTrue(manager.selectServer(DOH_SERVER_ALIDNS))
        assertEquals("192.0.2.9", manager.lookup(TEST_HOST).single().hostAddress)
        assertEquals("阿里 DNS", manager.status.value.serverName)
        assertEquals("", manager.status.value.lastError)
    }

    @Test
    fun `a DNS answer from the previous network cannot be used or cached`() {
        val receivedOldRequest = CountDownLatch(1)
        val completeOldRequest = CountDownLatch(1)
        val requests = AtomicInteger()
        val manager = fakeResolver { _, request ->
            val index = requests.incrementAndGet()
            if (index == 1) {
                receivedOldRequest.countDown()
                check(completeOldRequest.await(5, TimeUnit.SECONDS))
            }
            answer(request, index)
        }
        val executor = Executors.newSingleThreadExecutor()

        try {
            val previous = executor.submit { manager.lookup(TEST_HOST) }
            assertTrue(receivedOldRequest.await(5, TimeUnit.SECONDS))

            manager.onNetworkChanged()
            completeOldRequest.countDown()

            val failure = assertThrows(ExecutionException::class.java) { previous.get(5, TimeUnit.SECONDS) }
            assertTrue(failure.cause is UnknownHostException)
            assertEquals("", manager.status.value.lastError)
            assertEquals(0, manager.status.value.cacheEntryCount)
            assertEquals("192.0.2.2", manager.lookup(TEST_HOST).single().hostAddress)
            assertEquals(2, requests.get())
        } finally {
            completeOldRequest.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun persistentCacheServesFreshEntryAndSwrRefreshesStaleEntryInBackground() {
        var now = 1_000_000L
        val stored = mutableMapOf<String, DohCacheEntry>(
            TEST_HOST to DohCacheEntry(ips = listOf("192.0.2.55"), expiresAtMillis = now + 60_000L),
        )
        val store = object : DohCacheStore {
            override fun loadAll(): Map<String, DohCacheEntry> = stored.toMap()
            override fun put(host: String, entry: DohCacheEntry) {
                stored[host] = entry
            }
            override fun clear() {
                stored.clear()
            }
        }
        val refreshed = CountDownLatch(1)
        val requests = AtomicInteger(0)
        val prefs = FakePreferences(DohSettingsState())
        val manager = DohManager(
            dohPrefs = prefs,
            dohEditor = FakeEditor(prefs),
            cacheStore = store,
            nowMillis = { now },
        ) { builder, _, _ ->
            builder.addInterceptor { chain ->
                requests.incrementAndGet()
                val resp = answer(chain.request(), lastOctet = 88)
                refreshed.countDown()
                resp
            }
        }

        // Fresh persistent entry hits in 0ms with zero network requests.
        assertEquals("192.0.2.55", manager.lookup(TEST_HOST).single().hostAddress)
        assertEquals(0, requests.get())

        // Advance past TTL (within 24h SWR window): immediately returns stale IP and triggers background refresh.
        now += 120_000L
        assertEquals("192.0.2.55", manager.lookup(TEST_HOST).single().hostAddress)
        assertTrue(refreshed.await(5, TimeUnit.SECONDS))
        // Wait briefly for store.put to settle after response creation.
        val deadline = System.currentTimeMillis() + 2_000L
        while (stored[TEST_HOST]?.ips != listOf("192.0.2.88") && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        assertEquals(listOf("192.0.2.88"), stored[TEST_HOST]?.ips)
        assertEquals("192.0.2.88", manager.lookup(TEST_HOST).single().hostAddress)
        assertEquals(1, requests.get())
    }

    private fun fakeResolver(respond: (DohServer, Request) -> Response): DohManager {
        val prefs = FakePreferences(DohSettingsState())
        return DohManager(prefs, FakeEditor(prefs)) { builder, server, _ ->
            builder.addInterceptor { chain -> respond(server, chain.request()) }
        }
    }

    private fun answer(request: Request, lastOctet: Int): Response {
        val query = Base64.getUrlDecoder().decode(request.url.queryParameter("dns"))
        val answer = ByteBuffer.allocate(query.size + 16).apply {
            put(query)
            putShort(2, 0x8180.toShort())
            putShort(6, 1)
            putShort(0xc00c.toShort())
            putShort(DohPacketParser.TYPE_A.toShort())
            putShort(DohPacketParser.CLASS_IN.toShort())
            putInt(120)
            putShort(4)
            put(byteArrayOf(192.toByte(), 0, 2, lastOctet.toByte()))
        }.array()
        return response(request, body = answer)
    }

    private fun response(request: Request, code: Int = 200, body: ByteArray = byteArrayOf()): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("fixture")
            .body(body.toResponseBody())
            .build()

    private class FakePreferences(initial: DohSettingsState) : DohPreferences {
        override val doh = MutableStateFlow(initial)
    }

    private class FakeEditor(private val prefs: FakePreferences) : DohPreferencesEditor {
        var enabled = prefs.doh.value.enabled
        var serverId = prefs.doh.value.serverId
        var customName = prefs.doh.value.customServerName
        var customUrl = prefs.doh.value.customServerUrl

        override fun persistEnabled(enabled: Boolean): Boolean {
            this.enabled = enabled
            prefs.doh.value = prefs.doh.value.copy(enabled = enabled)
            return true
        }

        override fun persistAutoStart(enabled: Boolean): Boolean {
            prefs.doh.value = prefs.doh.value.copy(autoStart = enabled)
            return true
        }

        override fun persistAutoSelectFastest(enabled: Boolean): Boolean {
            prefs.doh.value = prefs.doh.value.copy(autoSelectFastest = enabled)
            return true
        }

        override fun persistServer(serverId: String): Boolean {
            this.serverId = serverId
            prefs.doh.value = prefs.doh.value.copy(serverId = serverId)
            return true
        }

        override fun persistCustomServer(name: String, url: String): Boolean {
            serverId = DOH_SERVER_CUSTOM
            customName = name
            customUrl = url
            prefs.doh.value = prefs.doh.value.copy(
                serverId = DOH_SERVER_CUSTOM,
                customServerName = name,
                customServerUrl = url,
            )
            return true
        }

        override fun persistUseDeviceCertificates(enabled: Boolean): Boolean {
            prefs.doh.value = prefs.doh.value.copy(useDeviceCertificates = enabled)
            return true
        }

        override fun persistPreferIpv6(enabled: Boolean): Boolean {
            prefs.doh.value = prefs.doh.value.copy(preferIpv6 = enabled)
            return true
        }
    }

    private companion object {
        const val TEST_HOST = "chapter.example"
    }
}
