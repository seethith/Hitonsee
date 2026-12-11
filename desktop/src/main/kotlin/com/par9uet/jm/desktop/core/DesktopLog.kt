package com.par9uet.jm.desktop.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class DesktopLogEntry(
    val time: String,
    val tag: String,
    val message: String,
    val isError: Boolean = false,
)

object DesktopLog {
    private const val MAX_ENTRIES = 800
    private val formatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    private val lock = Any()
    private val buffer = ArrayDeque<DesktopLogEntry>(MAX_ENTRIES)
    private val _entries = MutableStateFlow<List<DesktopLogEntry>>(emptyList())
    val entries: StateFlow<List<DesktopLogEntry>> = _entries.asStateFlow()

    fun info(tag: String, message: String) {
        append(tag, message, isError = false)
    }

    fun error(tag: String, message: String, throwable: Throwable? = null) {
        val full = if (throwable != null) {
            "$message | ${throwable.javaClass.simpleName}: ${throwable.message}"
        } else {
            message
        }
        append(tag, full, isError = true)
    }

    private fun append(tag: String, message: String, isError: Boolean) {
        val entry = DesktopLogEntry(
            time = LocalDateTime.now().format(formatter),
            tag = tag,
            message = message,
            isError = isError,
        )
        synchronized(lock) {
            if (buffer.size >= MAX_ENTRIES) buffer.removeFirst()
            buffer.addLast(entry)
            _entries.value = buffer.toList()
        }
        System.err.println("[${entry.time}] [${if (isError) "E" else "I"}/${entry.tag}] ${entry.message}")
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _entries.value = emptyList()
        }
    }

    fun formatAll(): String = _entries.value.joinToString("\n") { entry ->
        val level = if (entry.isError) "E" else "I"
        "[${entry.time}] [$level/${entry.tag}] ${entry.message}"
    }

    fun exportToDownloads(): File {
        val home = File(System.getProperty("user.home"))
        val downloads = File(home, "Downloads").takeIf { it.exists() || it.mkdirs() } ?: home
        val outDir = File(downloads, "Hitonsee").apply { mkdirs() }
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        val file = File(outDir, "hitonsee_desktop_$stamp.log")
        file.writeText(formatAll(), Charsets.UTF_8)
        return file
    }
}
