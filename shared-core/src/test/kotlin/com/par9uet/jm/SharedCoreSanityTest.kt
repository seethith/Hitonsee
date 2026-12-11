package com.par9uet.jm

import com.par9uet.jm.core.network.OfficialApiSignature
import com.par9uet.jm.image.JM_IMAGE_HOSTS
import com.par9uet.jm.image.normalizeJmImageHost
import com.par9uet.jm.network.EXCLUDED_API_DOMAINS
import com.par9uet.jm.network.SHELF_VERIFIED_API_DOMAINS
import com.par9uet.jm.network.builtinDohServers
import com.par9uet.jm.utils.formatBytes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedCoreSanityTest {
    @Test
    fun apiAndImageHostPoolsAreValidAndNonEmpty() {
        assertTrue(SHELF_VERIFIED_API_DOMAINS.isNotEmpty())
        assertTrue(SHELF_VERIFIED_API_DOMAINS.none { it in EXCLUDED_API_DOMAINS })
        assertTrue(JM_IMAGE_HOSTS.isNotEmpty())
        assertEquals("cdn-msp2.jmapiproxy2.cc", normalizeJmImageHost("https://cdn-msp2.jmapiproxy2.cc/"))
        assertTrue(builtinDohServers.size >= 4)
        assertEquals(32, OfficialApiSignature.token("1700000000").length)
        assertEquals("1.0 KB", formatBytes(1024L))
        assertFalse(OfficialApiSignature.tokenParam("1700000000").isBlank())
    }
}
