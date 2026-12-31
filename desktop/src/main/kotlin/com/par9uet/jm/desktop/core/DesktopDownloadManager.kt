package com.par9uet.jm.desktop.core

import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.data.models.ComicChapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

enum class DownloadTaskStatus(val label: String) {
    PENDING("等待中"),
    DOWNLOADING("下载中"),
    PAUSED("已暂停"),
    FAILED("失败"),
    COMPLETED("已完成"),
}

data class DesktopDownloadTask(
    val id: String,
    val comicId: Int,
    val comicTitle: String,
    val authors: List<String>,
    val tags: List<String>,
    val chapterId: Int,
    val chapterName: String,
    val completedPages: Int = 0,
    val totalPages: Int = 0,
    val status: DownloadTaskStatus = DownloadTaskStatus.PENDING,
    val error: String = "",
)

class DesktopDownloadManager(
    private val storage: DesktopStorage,
    private val client: DesktopJmClient,
    private val imagePipeline: DesktopImagePipeline,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _tasks = MutableStateFlow<List<DesktopDownloadTask>>(emptyList())
    val tasks: StateFlow<List<DesktopDownloadTask>> = _tasks.asStateFlow()

    private val queueLock = Any()
    private var workerRunning = false
    private var workerJob: Job? = null

    fun close() {
        scope.cancel()
    }

    fun enqueueComic(comic: Comic, chapters: List<ComicChapter>? = null) {
        val targetChapters = chapters?.takeIf { it.isNotEmpty() }
            ?: comic.comicChapterList.takeIf { it.isNotEmpty() }
            ?: listOf(ComicChapter(id = comic.id, name = "全一话"))

        var addedCount = 0
        _tasks.update { current ->
            val existingIds = current.map { it.id }.toSet()
            val newTasks = targetChapters.mapNotNull { ch ->
                val taskId = "${comic.id}_${ch.id}"
                if (taskId in existingIds) null
                else DesktopDownloadTask(
                    id = taskId,
                    comicId = comic.id,
                    comicTitle = comic.name,
                    authors = comic.authorList,
                    tags = comic.tagList,
                    chapterId = ch.id,
                    chapterName = ch.name,
                )
            }
            addedCount = newTasks.size
            if (newTasks.isEmpty()) current else current + newTasks
        }
        if (addedCount == 0) return
        DesktopLog.info("Download", "已加入 $addedCount 个下载任务: ${comic.name}")
        pumpQueue()
    }

    fun pauseTask(taskId: String) {
        updateTask(taskId) {
            if (it.status == DownloadTaskStatus.DOWNLOADING || it.status == DownloadTaskStatus.PENDING) {
                it.copy(status = DownloadTaskStatus.PAUSED)
            } else it
        }
    }

    fun resumeTask(taskId: String) {
        updateTask(taskId) {
            if (it.status == DownloadTaskStatus.PAUSED || it.status == DownloadTaskStatus.FAILED) {
                it.copy(status = DownloadTaskStatus.PENDING, error = "")
            } else it
        }
        pumpQueue()
    }

    fun cancelTask(taskId: String) {
        _tasks.update { current -> current.filterNot { it.id == taskId } }
    }

    fun pauseAll() {
        _tasks.update { current ->
            current.map {
                if (it.status == DownloadTaskStatus.PENDING || it.status == DownloadTaskStatus.DOWNLOADING) {
                    it.copy(status = DownloadTaskStatus.PAUSED)
                } else it
            }
        }
    }

    fun resumeAll() {
        _tasks.update { current ->
            current.map {
                if (it.status == DownloadTaskStatus.PAUSED || it.status == DownloadTaskStatus.FAILED) {
                    it.copy(status = DownloadTaskStatus.PENDING, error = "")
                } else it
            }
        }
        pumpQueue()
    }

    fun clearCompletedAndFailed() {
        _tasks.update { current ->
            current.filter {
                it.status == DownloadTaskStatus.PENDING ||
                    it.status == DownloadTaskStatus.DOWNLOADING ||
                    it.status == DownloadTaskStatus.PAUSED
            }
        }
    }

    fun localChapterDir(comicId: Int, chapterId: Int): File =
        File(File(storage.downloadDir(), "JM$comicId"), "ch_$chapterId")

    fun localCoverFile(comicId: Int): File =
        File(File(storage.downloadDir(), "JM$comicId"), "cover.jpg")

    private fun pumpQueue() {
        synchronized(queueLock) {
            if (workerRunning) return
            workerRunning = true
            workerJob = scope.launch {
                try {
                    while (true) {
                        val next = synchronized(queueLock) {
                            val candidate = _tasks.value.firstOrNull { it.status == DownloadTaskStatus.PENDING }
                            if (candidate == null) {
                                workerRunning = false
                            }
                            candidate
                        } ?: break
                        executeTask(next)
                    }
                } finally {
                    synchronized(queueLock) {
                        workerRunning = false
                    }
                }
            }
        }
    }

    private suspend fun executeTask(task: DesktopDownloadTask) {
        var started = false
        updateTask(task.id) {
            if (it.status == DownloadTaskStatus.PENDING) {
                started = true
                it.copy(status = DownloadTaskStatus.DOWNLOADING, error = "")
            } else {
                it
            }
        }
        if (!started) return
        try {
            val comicDir = File(storage.downloadDir(), "JM${task.comicId}").apply { mkdirs() }
            val coverFile = File(comicDir, "cover.jpg")
            if (!coverFile.exists()) {
                imagePipeline.downloadCoverBytes(task.comicId)?.let { coverFile.writeBytes(it) }
            }

            val chapterData = client.fetchChapter(task.chapterId).getOrThrow()
            val pages = chapterData.pages
            updateTask(task.id) {
                if (it.status == DownloadTaskStatus.DOWNLOADING) {
                    it.copy(totalPages = pages.size, completedPages = 0)
                } else it
            }

            val chDir = File(comicDir, "ch_${task.chapterId}").apply { mkdirs() }
            val savedFiles = mutableListOf<String>()
            for ((index, page) in pages.withIndex()) {
                // Check pause or cancel
                val current = _tasks.value.firstOrNull { it.id == task.id }
                if (current == null || current.status == DownloadTaskStatus.PAUSED) {
                    return
                }
                val fileName = "%04d.webp".format(index + 1)
                val outFile = File(chDir, fileName)
                if (!outFile.exists() || outFile.length() < 128L) {
                    val bytes = imagePipeline.downloadAndDescrambleToPngBytes(page)
                        ?: error("第 ${index + 1} 页图片下载失败")
                    outFile.writeBytes(bytes)
                }
                savedFiles += fileName
                updateTask(task.id) {
                    if (it.status == DownloadTaskStatus.DOWNLOADING) {
                        it.copy(completedPages = index + 1)
                    } else it
                }
            }

            val currentBeforeComplete = _tasks.value.firstOrNull { it.id == task.id }
            if (currentBeforeComplete == null || currentBeforeComplete.status == DownloadTaskStatus.PAUSED) {
                return
            }

            val existing = storage.downloads.value.firstOrNull { it.comicId == task.comicId }
            val mergedChapters = (existing?.chapters.orEmpty().filterNot { it.chapterId == task.chapterId } +
                DesktopDownloadedChapter(
                    chapterId = task.chapterId,
                    chapterName = task.chapterName,
                    pageFiles = savedFiles,
                )).sortedBy { it.chapterId }

            storage.upsertDownload(
                DesktopDownloadedComic(
                    comicId = task.comicId,
                    title = task.comicTitle,
                    authors = task.authors,
                    tags = task.tags,
                    chapters = mergedChapters,
                )
            )
            updateTask(task.id) {
                if (it.status == DownloadTaskStatus.DOWNLOADING) {
                    it.copy(status = DownloadTaskStatus.COMPLETED)
                } else it
            }
            DesktopLog.info("Download", "下载完成: ${task.comicTitle} - ${task.chapterName} (${savedFiles.size} 页)")
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            DesktopLog.error("Download", "下载失败: ${task.comicTitle}", t)
            updateTask(task.id) {
                if (it.status == DownloadTaskStatus.PAUSED) {
                    it
                } else {
                    it.copy(
                        status = DownloadTaskStatus.FAILED,
                        error = t.message ?: t.javaClass.simpleName,
                    )
                }
            }
        }
    }

    private fun updateTask(taskId: String, transform: (DesktopDownloadTask) -> DesktopDownloadTask) {
        _tasks.update { current -> current.map { if (it.id == taskId) transform(it) else it } }
    }
}
