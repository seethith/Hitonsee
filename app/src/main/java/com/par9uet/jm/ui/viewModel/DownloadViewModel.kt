package com.par9uet.jm.ui.viewModel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.par9uet.jm.cache.CacheArea
import com.par9uet.jm.cache.atom.CacheFiles
import com.par9uet.jm.download.molecule.DownloadLibraryQueries
import com.par9uet.jm.download.model.DownloadItem
import com.par9uet.jm.download.model.DownloadItemGroup
import com.par9uet.jm.download.coordinator.DownloadManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class DownloadEditState(
    val editing: Boolean = false,
    val selectedIds: Set<Int> = emptySet()
)

class DownloadViewModel(
    private val queries: DownloadLibraryQueries,
    private val downloadManager: DownloadManager,
    private val miscSettingsPreferences: com.par9uet.jm.storage.MiscSettingsPreferences,
    private val cacheFiles: CacheFiles? = null,
) : ViewModel() {
    /** Download grid columns come from misc settings via the VM, not getKoin. */
    val misc = miscSettingsPreferences.misc

    private val _editState = MutableStateFlow(DownloadEditState())
    val editState = _editState.asStateFlow()

    private val completeList = queries.observeCompleteList()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val activeList = queries.observeActiveList()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val errorList = queries.observeErrorList()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val completeGroups = completeList
        .map { items -> withCoverResolution(DownloadLibraryQueries.groupItems(items), items) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeGroups = combine(activeList, completeList) { activeItems, completeItems ->
        withCoverResolution(
            DownloadLibraryQueries.groupActiveDownloads(activeItems, completeItems),
            activeItems + completeItems,
        )
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val errorGroups = errorList
        .map { items -> withCoverResolution(DownloadLibraryQueries.groupItems(items), items) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _downloadBytes = MutableStateFlow<Long?>(null)
    val downloadBytes = _downloadBytes.asStateFlow()

    init {
        if (cacheFiles != null) {
            viewModelScope.launch {
                completeList.collect {
                    refreshDownloadSize()
                }
            }
        }
    }

    fun refreshDownloadSize() {
        val files = cacheFiles ?: return
        viewModelScope.launch {
            runCatching {
                val sizes = files.scan()
                sizes.firstOrNull { it.area == CacheArea.DOWNLOAD }?.sizeBytes ?: 0L
            }.onSuccess { bytes ->
                _downloadBytes.value = bytes
            }
        }
    }

    fun toggleSelectAll(groups: List<DownloadItemGroup>) {
        val allIds = groups.flatMap { it.itemIds }.toSet()
        if (allIds.isEmpty()) return
        _editState.update { current ->
            val allSelected = allIds.all { it in current.selectedIds }
            val next = if (allSelected) current.selectedIds - allIds else current.selectedIds + allIds
            current.copy(editing = next.isNotEmpty(), selectedIds = next)
        }
    }

    fun pauseGroup(ids: Set<Int>) {
        if (ids.isEmpty()) return
        viewModelScope.launch { downloadManager.pauseDownloads(ids.toList()) }
    }

    fun resumeGroup(ids: Set<Int>) {
        if (ids.isEmpty()) return
        downloadManager.resumeDownloads(ids.toList())
    }

    fun redownloadGroup(ids: Set<Int>) {
        if (ids.isEmpty()) return
        downloadManager.redownloadDownloads(ids.toList())
    }

    fun pauseAllActive() {
        val ids = activeGroups.value.flatMap { it.itemIds }
        if (ids.isEmpty()) return
        viewModelScope.launch { downloadManager.pauseDownloads(ids) }
    }

    fun resumeAllActive() {
        val ids = activeGroups.value.flatMap { it.itemIds }
        if (ids.isEmpty()) return
        downloadManager.resumeDownloads(ids)
    }

    fun retryAllErrors() {
        val ids = errorGroups.value.flatMap { it.itemIds }
        if (ids.isEmpty()) return
        downloadManager.redownloadDownloads(ids)
    }

    fun enterEdit(ids: Set<Int>) {
        _editState.update {
            it.copy(editing = true, selectedIds = it.selectedIds + ids)
        }
    }

    fun toggleSelected(ids: Set<Int>) {
        _editState.update {
            val allSelected = ids.all { id -> id in it.selectedIds }
            val selected = if (allSelected) {
                it.selectedIds - ids
            } else {
                it.selectedIds + ids
            }
            it.copy(editing = selected.isNotEmpty(), selectedIds = selected)
        }
    }

    fun clearSelection() {
        _editState.update { DownloadEditState() }
    }

    fun deleteMany(ids: Set<Int>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            downloadManager.deleteDownloads(ids)
            com.par9uet.jm.core.AppHaptics.deleteMulti()
            _editState.update {
                val selected = it.selectedIds - ids
                it.copy(editing = selected.isNotEmpty(), selectedIds = selected)
            }
        }
    }

    fun pauseSelected() {
        val ids = _editState.value.selectedIds.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            downloadManager.pauseDownloads(ids)
            clearSelection()
        }
    }

    fun startSelected() {
        val ids = _editState.value.selectedIds.toList()
        if (ids.isEmpty()) return
        clearSelection()
        downloadManager.resumeDownloads(ids)
    }

    fun redownloadSelected() {
        val ids = _editState.value.selectedIds.toList()
        if (ids.isEmpty()) return
        downloadManager.redownloadDownloads(ids)
        clearSelection()
    }

    private fun withCoverResolution(
        groups: List<DownloadItemGroup>,
        sourceItems: List<DownloadItem>,
    ): List<DownloadItemGroup> {
        if (groups.isEmpty()) return groups
        val byGroupId = sourceItems.groupBy { item ->
            if (item.groupId != 0) item.groupId else item.id
        }
        return groups.map { group ->
            val items = byGroupId[group.id] ?: return@map group
            group.copy(coverPath = resolveGroupCoverPath(items, group.coverPath))
        }
    }
}

private fun resolveGroupCoverPath(items: List<DownloadItem>, fallbackCover: String): String {
    val directCover = items.firstNotNullOfOrNull { item ->
        item.coverPath.takeIf { it.isNotBlank() && File(it).exists() }
    }
    if (directCover != null) {
        return directCover
    }
    return items.firstNotNullOfOrNull { item ->
        val path = item.zipPath.takeIf { it.isNotBlank() } ?: return@firstNotNullOfOrNull null
        val file = File(path)
        val rootDir = when {
            file.isDirectory -> file.parentFile
            file.isFile -> file.parentFile
            else -> null
        }
        rootDir?.let { File(it, "cover.webp") }?.takeIf { it.exists() }?.absolutePath
    } ?: fallbackCover
}
