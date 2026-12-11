package com.par9uet.jm.utils

import android.app.ApplicationExitInfo
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CrashLogRecorderTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun writesFormatsAndConsumesCrashReportOnce() {
        val file = File(tempFolder.root, "last_crash.log")
        val report = CrashLogRecorder.formatCrashReport(
            threadName = "main",
            throwable = IllegalStateException("boom"),
            versionName = "1.5.4-test18",
            timestampMillis = 1_700_000_000_000L,
        )
        assertTrue(report.contains("IllegalStateException: boom"))
        assertTrue(report.contains("thread=main"))
        assertTrue(report.contains("version=1.5.4-test18"))

        CrashLogRecorder.writeCrashFile(file, report)
        assertTrue(file.isFile)

        val imported = mutableListOf<String>()
        assertTrue(CrashLogRecorder.consumePendingCrash(file) { imported += it })
        assertEquals(1, imported.size)
        assertTrue(imported.single().contains("IllegalStateException: boom"))
        assertFalse(file.exists())

        // Consuming a second time returns false so stale crashes are not duplicated.
        assertFalse(CrashLogRecorder.consumePendingCrash(file) { imported += it })
    }

    @Test
    fun classifiesAndFormatsProcessExitReasons() {
        assertTrue(CrashLogRecorder.isAbnormalExitReason(ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertTrue(CrashLogRecorder.isAbnormalExitReason(ApplicationExitInfo.REASON_ANR))
        assertTrue(CrashLogRecorder.isAbnormalExitReason(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertFalse(CrashLogRecorder.isAbnormalExitReason(ApplicationExitInfo.REASON_USER_REQUESTED))
        assertFalse(CrashLogRecorder.isAbnormalExitReason(ApplicationExitInfo.REASON_FREEZER))

        val report = CrashLogRecorder.formatProcessExitReport(
            reason = ApplicationExitInfo.REASON_CRASH_NATIVE,
            status = 11,
            importance = 100,
            pssKb = 150L * 1024L,
            rssKb = 220L * 1024L,
            timestampMillis = 1_700_000_000_000L,
            description = "RenderThread SIGSEGV",
            traceSnippet = "backtrace #00 libhwui.so",
        )
        assertTrue(report.contains("reason=CRASH_NATIVE"))
        assertTrue(report.contains("status=11"))
        assertTrue(report.contains("pss=150MB"))
        assertTrue(report.contains("rss=220MB"))
        assertTrue(report.contains("desc=RenderThread SIGSEGV"))
        assertTrue(report.contains("backtrace #00 libhwui.so"))
    }

    private fun assertEquals(expected: Int, actual: Int) {
        org.junit.Assert.assertEquals(expected, actual)
    }
}
