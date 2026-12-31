package com.par9uet.jm.desktop.core

import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import com.par9uet.jm.network.DOH_SERVER_TENCENT
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

enum class DesktopReadMode(val label: String) {
    SCROLL("条漫滚动"),
    LTR("从左到右"),
    RTL("从右到左"),
}

enum class DesktopProxyMode(val label: String) {
    NONE("直连（跟随系统）"),
    HTTP("HTTP 代理"),
    SOCKS("SOCKS5 代理"),
}

data class DesktopSettings(
    val paletteId: String = "default",
    val darkTheme: Boolean = true,
    val gridColumns: Int = 5,
    val contentLanguage: String = "zh-CN", // zh-CN or zh-TW
    val dohEnabled: Boolean = true,
    val dohServerId: String = DOH_SERVER_TENCENT,
    val customDohUrl: String = "",
    val proxyMode: DesktopProxyMode = DesktopProxyMode.NONE,
    val proxyHost: String = "127.0.0.1",
    val proxyPort: Int = 7890,
    val readMode: DesktopReadMode = DesktopReadMode.SCROLL,
    val readerWidthPercent: Int = 72,
    val readerPreloadCount: Int = 4,
    val readerDimPercent: Int = 0,
    val readerPageAnimation: Boolean = true,
    val showReaderHud: Boolean = true,
    val blockedTags: List<String> = emptyList(),
    val blockedCommentKeywords: List<String> = emptyList(),
    val customDownloadDir: String = "",
    val savedUsername: String = "",
    val savedPasswordB64: String = "",
    val searchHistory: List<String> = emptyList(),
)

data class DesktopHistoryItem(
    val comicId: Int,
    val title: String,
    val author: String = "",
    val chapterId: Int = 0,
    val chapterName: String = "",
    val pageIndex: Int = 0,
    val totalPages: Int = 0,
    val updatedAt: Long = System.currentTimeMillis(),
)

data class DesktopDownloadedChapter(
    val chapterId: Int,
    val chapterName: String,
    val pageFiles: List<String> = emptyList(),
    val downloadedAt: Long = System.currentTimeMillis(),
)

data class DesktopDownloadedComic(
    val comicId: Int,
    val title: String,
    val authors: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val chapters: List<DesktopDownloadedChapter> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis(),
)

object DesktopPaths {
    val appDataDir: File by lazy {
        val os = System.getProperty("os.name").lowercase()
        val home = System.getProperty("user.home")
        val dir = when {
            os.contains("mac") -> File(home, "Library/Application Support/Hitonsee")
            os.contains("win") -> {
                val appData = System.getenv("APPDATA")
                if (!appData.isNullOrBlank()) File(appData, "Hitonsee") else File(home, "AppData/Roaming/Hitonsee")
            }
            else -> File(home, ".config/Hitonsee")
        }
        dir.apply { mkdirs() }
    }

    val cacheDir: File by lazy {
        val os = System.getProperty("os.name").lowercase()
        val home = System.getProperty("user.home")
        val dir = when {
            os.contains("mac") -> File(home, "Library/Caches/Hitonsee")
            os.contains("win") -> {
                val localAppData = System.getenv("LOCALAPPDATA")
                if (!localAppData.isNullOrBlank()) File(localAppData, "Hitonsee/Cache")
                else File(appDataDir, "cache")
            }
            else -> File(home, ".cache/Hitonsee")
        }
        dir.apply { mkdirs() }
    }

    val defaultDownloadDir: File by lazy {
        File(appDataDir, "downloads").apply { mkdirs() }
    }
}

class DesktopStorage {
    private val gson = GsonBuilder().setPrettyPrinting().create()
    private val settingsFile = File(DesktopPaths.appDataDir, "settings.json")
    private val historyFile = File(DesktopPaths.appDataDir, "history.json")
    private val downloadsFile = File(DesktopPaths.appDataDir, "downloads_index.json")

    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val settingsWriteMutex = Mutex()
    private val historyWriteMutex = Mutex()
    private val downloadsWriteMutex = Mutex()
    private val settingsPersistDirty = AtomicBoolean(false)
    private val historyPersistDirty = AtomicBoolean(false)
    private val downloadsPersistDirty = AtomicBoolean(false)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<DesktopSettings> = _settings.asStateFlow()

    private val _history = MutableStateFlow(loadHistory())
    val history: StateFlow<List<DesktopHistoryItem>> = _history.asStateFlow()

    private val _downloads = MutableStateFlow(loadDownloads())
    val downloads: StateFlow<List<DesktopDownloadedComic>> = _downloads.asStateFlow()

    fun downloadDir(): File {
        val custom = _settings.value.customDownloadDir.trim()
        val dir = if (custom.isNotBlank()) File(custom) else DesktopPaths.defaultDownloadDir
        return dir.apply { mkdirs() }
    }

    fun updateSettings(transform: (DesktopSettings) -> DesktopSettings) {
        _settings.update(transform)
        schedulePersist(settingsWriteMutex, settingsPersistDirty, settingsFile) { _settings.value }
    }

    fun saveCredentials(username: String, password: String) {
        val encoded = if (password.isNotEmpty()) {
            Base64.getEncoder().encodeToString(password.toByteArray(Charsets.UTF_8))
        } else {
            ""
        }
        updateSettings { it.copy(savedUsername = username, savedPasswordB64 = encoded) }
    }

    fun savedPassword(): String {
        val raw = _settings.value.savedPasswordB64
        if (raw.isBlank()) return ""
        return runCatching {
            String(Base64.getDecoder().decode(raw), Charsets.UTF_8)
        }.getOrDefault("")
    }

    fun clearCredentials() {
        updateSettings { it.copy(savedUsername = "", savedPasswordB64 = "") }
    }

    fun addSearchHistory(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        updateSettings { s ->
            val updated = (listOf(trimmed) + s.searchHistory.filterNot { it.equals(trimmed, ignoreCase = true) })
                .take(24)
            s.copy(searchHistory = updated)
        }
    }

    fun removeSearchHistory(query: String) {
        updateSettings { s -> s.copy(searchHistory = s.searchHistory.filterNot { it == query }) }
    }

    fun clearSearchHistory() {
        updateSettings { it.copy(searchHistory = emptyList()) }
    }

    fun recordHistory(item: DesktopHistoryItem) {
        _history.update { current ->
            val list = current.toMutableList()
            list.removeAll { it.comicId == item.comicId }
            list.add(0, item.copy(updatedAt = System.currentTimeMillis()))
            list.take(500)
        }
        schedulePersist(historyWriteMutex, historyPersistDirty, historyFile) { _history.value }
    }

    fun findHistory(comicId: Int): DesktopHistoryItem? =
        _history.value.firstOrNull { it.comicId == comicId }

    fun removeHistory(comicId: Int) {
        _history.update { current -> current.filterNot { it.comicId == comicId } }
        schedulePersist(historyWriteMutex, historyPersistDirty, historyFile) { _history.value }
    }

    fun clearHistory() {
        _history.value = emptyList()
        schedulePersist(historyWriteMutex, historyPersistDirty, historyFile) { _history.value }
    }

    fun upsertDownload(comic: DesktopDownloadedComic) {
        _downloads.update { current ->
            val list = current.toMutableList()
            list.removeAll { it.comicId == comic.comicId }
            list.add(0, comic.copy(updatedAt = System.currentTimeMillis()))
            list
        }
        schedulePersist(downloadsWriteMutex, downloadsPersistDirty, downloadsFile) { _downloads.value }
    }

    fun removeDownload(comicId: Int) {
        _downloads.update { current -> current.filterNot { it.comicId == comicId } }
        schedulePersist(downloadsWriteMutex, downloadsPersistDirty, downloadsFile) { _downloads.value }
        persistScope.launch {
            runCatching { File(downloadDir(), "JM$comicId").deleteRecursively() }
        }
    }

    private fun schedulePersist(
        mutex: Mutex,
        dirty: AtomicBoolean,
        file: File,
        snapshotProvider: () -> Any,
    ) {
        if (!dirty.compareAndSet(false, true)) return
        persistScope.launch {
            mutex.withLock {
                while (dirty.getAndSet(false)) {
                    val latest = snapshotProvider()
                    saveJson(file, latest)
                }
            }
        }
    }

    fun calculateCacheSizeBytes(): Long = directorySize(DesktopPaths.cacheDir)

    fun clearDiskCache() {
        DesktopPaths.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    fun calculateDownloadsSizeBytes(): Long = directorySize(downloadDir())

    private fun directorySize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun loadSettings(): DesktopSettings {
        if (!settingsFile.exists()) return DesktopSettings()
        return runCatching {
            gson.fromJson(settingsFile.readText(Charsets.UTF_8), DesktopSettings::class.java)
                ?: DesktopSettings()
        }.getOrDefault(DesktopSettings())
    }

    private fun loadHistory(): List<DesktopHistoryItem> {
        if (!historyFile.exists()) return emptyList()
        return runCatching {
            val type = object : TypeToken<List<DesktopHistoryItem>>() {}.type
            gson.fromJson<List<DesktopHistoryItem>>(historyFile.readText(Charsets.UTF_8), type)
                ?: emptyList()
        }.getOrDefault(emptyList())
    }

    private fun loadDownloads(): List<DesktopDownloadedComic> {
        if (!downloadsFile.exists()) return emptyList()
        return runCatching {
            val type = object : TypeToken<List<DesktopDownloadedComic>>() {}.type
            gson.fromJson<List<DesktopDownloadedComic>>(downloadsFile.readText(Charsets.UTF_8), type)
                ?: emptyList()
        }.getOrDefault(emptyList())
    }

    private fun saveJson(file: File, value: Any) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.${System.nanoTime()}.tmp")
            try {
                tmp.writeText(gson.toJson(value), Charsets.UTF_8)
                try {
                    Files.move(
                        tmp.toPath(),
                        file.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE,
                    )
                } catch (_: Throwable) {
                    Files.move(
                        tmp.toPath(),
                        file.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                }
            } finally {
                if (tmp.exists()) runCatching { tmp.delete() }
            }
        }.onFailure { DesktopLog.error("Storage", "写入 ${file.name} 失败", it) }
    }
}
