package com.par9uet.jm.utils

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import com.par9uet.jm.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Captures uncaught JVM exceptions into a small private file (`filesDir/last_crash.log`) before
 * delegating to the system handler, and also imports Android 11+ OS-level process exit reasons
 * (`ApplicationExitInfo`, covering native SIGSEGV/RenderThread crashes, ANRs, LMK, and ROM
 * background freezer kills) into [LogBuffer] on the next launch.
 */
object CrashLogRecorder {
    private const val CRASH_FILE_NAME = "last_crash.log"
    private const val LAST_EXIT_TS_FILE_NAME = "last_exit_ts.txt"
    private const val MAX_REPORT_CHARS = 12_000
    private const val MAX_EXIT_TRACE_CHARS = 1_500
    private val installed = AtomicBoolean(false)
    private val handlingCrash = AtomicBoolean(false)

    fun install(context: Context) {
        val appContext = context.applicationContext
        val crashFile = File(appContext.filesDir, CRASH_FILE_NAME)
        consumePendingCrash(crashFile) { report ->
            LogBuffer.appendError("LastCrash", report)
        }
        recordHistoricalProcessExits(appContext)
        if (!installed.compareAndSet(false, true)) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (handlingCrash.compareAndSet(false, true)) {
                runCatching {
                    val report = formatCrashReport(
                        threadName = thread.name,
                        throwable = throwable,
                        versionName = BuildConfig.VERSION_NAME,
                        timestampMillis = System.currentTimeMillis(),
                    )
                    writeCrashFile(crashFile, report)
                }
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun recordHistoricalProcessExits(context: Context) {
        runCatching {
            val activityManager = context.getSystemService(ActivityManager::class.java) ?: return
            val reasons = activityManager.getHistoricalProcessExitReasons(context.packageName, 0, 5)
            if (reasons.isEmpty()) return
            val markerFile = File(context.filesDir, LAST_EXIT_TS_FILE_NAME)
            val lastSeenTimestamp = runCatching {
                markerFile.takeIf { it.isFile }?.readText(Charsets.UTF_8)?.trim()?.toLongOrNull()
            }.getOrNull() ?: 0L
            val fresh = reasons
                .filter { it.timestamp > lastSeenTimestamp }
                .sortedBy { it.timestamp }
            if (fresh.isEmpty()) return
            fresh.forEach { info ->
                val traceSnippet = runCatching {
                    info.traceInputStream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                        val buffer = CharArray(MAX_EXIT_TRACE_CHARS)
                        val count = reader.read(buffer)
                        if (count > 0) String(buffer, 0, count).trim() else null
                    }
                }.getOrNull()
                val report = formatProcessExitReport(
                    reason = info.reason,
                    status = info.status,
                    importance = info.importance,
                    pssKb = info.pss,
                    rssKb = info.rss,
                    timestampMillis = info.timestamp,
                    description = info.description,
                    traceSnippet = traceSnippet,
                )
                if (isAbnormalExitReason(info.reason)) {
                    LogBuffer.appendError("LastExit", report)
                } else {
                    LogBuffer.append("LastExit", report)
                }
            }
            val newestTimestamp = fresh.maxOf { it.timestamp }
            runCatching {
                markerFile.writeText(newestTimestamp.toString(), Charsets.UTF_8)
            }
        }
    }

    /**
     * 实时读取 Android 系统保存的最近 [limit] 次进程退出记录（不受已读时间戳过滤），
     * 方便用户在「查看日志 → 崩溃与退出」中直接排查之前的闪退/系统强杀原因。
     */
    fun readRecentSystemExits(context: Context, limit: Int = 8): List<String> = runCatching {
        val activityManager = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
        val reasons = activityManager.getHistoricalProcessExitReasons(context.packageName, 0, limit)
        reasons.map { info ->
            val traceSnippet = runCatching {
                info.traceInputStream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                    val buffer = CharArray(MAX_EXIT_TRACE_CHARS)
                    val count = reader.read(buffer)
                    if (count > 0) String(buffer, 0, count).trim() else null
                }
            }.getOrNull()
            formatProcessExitReport(
                reason = info.reason,
                status = info.status,
                importance = info.importance,
                pssKb = info.pss,
                rssKb = info.rss,
                timestampMillis = info.timestamp,
                description = info.description,
                traceSnippet = traceSnippet,
            )
        }
    }.getOrDefault(emptyList())

    internal fun consumePendingCrash(crashFile: File, onReport: (String) -> Unit): Boolean {
        if (!crashFile.isFile) return false
        val content = runCatching { crashFile.readText(Charsets.UTF_8) }.getOrNull()
        runCatching { crashFile.delete() }
        val trimmed = content?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        onReport(trimmed)
        return true
    }

    internal fun writeCrashFile(crashFile: File, report: String) {
        crashFile.parentFile?.mkdirs()
        FileOutputStream(crashFile, false).use { out ->
            out.write(report.toByteArray(Charsets.UTF_8))
            out.flush()
            runCatching { out.fd.sync() }
        }
    }

    internal fun formatCrashReport(
        threadName: String,
        throwable: Throwable,
        versionName: String,
        timestampMillis: Long,
    ): String {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val stack = sw.toString()
        val header = "上次运行发生未捕获崩溃 | time=${formatIso(timestampMillis)} | version=$versionName | thread=$threadName\n"
        val combined = header + stack
        return if (combined.length <= MAX_REPORT_CHARS) combined else combined.take(MAX_REPORT_CHARS) + "\n...(truncated)"
    }

    internal fun processExitReasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        ApplicationExitInfo.REASON_FREEZER -> "FREEZER"
        else -> "UNKNOWN($reason)"
    }

    internal fun isAbnormalExitReason(reason: Int): Boolean = when (reason) {
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_SIGNALED,
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
        ApplicationExitInfo.REASON_LOW_MEMORY,
        -> true
        else -> false
    }

    internal fun formatProcessExitReport(
        reason: Int,
        status: Int,
        importance: Int,
        pssKb: Long,
        rssKb: Long,
        timestampMillis: Long,
        description: String?,
        traceSnippet: String? = null,
    ): String = buildString {
        append("系统记录上次进程退出 | reason=").append(processExitReasonName(reason))
        append(" | status=").append(status)
        append(" | importance=").append(importance)
        append(" | pss=").append(pssKb / 1024L).append("MB")
        append(" | rss=").append(rssKb / 1024L).append("MB")
        append(" | time=").append(formatIso(timestampMillis))
        if (!description.isNullOrBlank()) {
            append("\ndesc=").append(description.trim())
        }
        if (!traceSnippet.isNullOrBlank()) {
            append("\ntrace=\n").append(traceSnippet.take(MAX_EXIT_TRACE_CHARS))
        }
    }
}
