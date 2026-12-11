package com.par9uet.jm.cache

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.par9uet.jm.reader.ReaderDecodeProfile
import com.par9uet.jm.reader.decodeReaderDecodedFile
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReaderCorruptImageCacheTest {
    @Test
    fun corruptDecodedCacheIsAMissAndCanBeReplaced() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val cacheFile = File.createTempFile("reader-test-", ".webp", context.cacheDir)
        val replacement = Bitmap.createBitmap(8, 16, Bitmap.Config.ARGB_8888)
        try {
            cacheFile.writeText("not an image")
            assertNull(decodeReaderDecodedFile(cacheFile, ReaderDecodeProfile.HIGH))

            cacheFile.outputStream().use { output ->
                assertTrue(replacement.compress(Bitmap.CompressFormat.PNG, 100, output))
            }
            val decoded = checkNotNull(decodeReaderDecodedFile(cacheFile, ReaderDecodeProfile.HIGH))
            try {
                assertEquals(8, decoded.bitmap.width)
                assertEquals(16, decoded.bitmap.height)
            } finally {
                decoded.bitmap.recycle()
            }
        } finally {
            replacement.recycle()
            cacheFile.delete()
        }
    }
}
