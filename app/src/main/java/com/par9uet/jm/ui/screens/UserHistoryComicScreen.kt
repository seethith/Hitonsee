package com.par9uet.jm.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.ui.components.BackIconButton
import com.par9uet.jm.ui.components.Comic
import com.par9uet.jm.ui.components.CommonScaffold
import com.par9uet.jm.ui.components.LocalComicGridScrolling
import com.par9uet.jm.ui.components.MotionIconButton as IconButton
import com.par9uet.jm.ui.components.adaptiveComicGridCells
import com.par9uet.jm.ui.components.comicGridMinCellSize
import com.par9uet.jm.ui.glass.AppGlassTopBar
import com.par9uet.jm.ui.glass.ChromeMode
import com.par9uet.jm.ui.glass.GlassConfirmDialog
import com.par9uet.jm.ui.glass.GlassTopBarModeTransition
import com.par9uet.jm.ui.interaction.rememberRestoringGridState
import com.par9uet.jm.ui.models.ListPositionKeyHistory
import com.par9uet.jm.ui.navigation.HierarchicalBackHandler
import com.par9uet.jm.ui.viewModel.UserViewModel
import org.koin.compose.viewmodel.koinActivityViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserHistoryComicScreen(
    userViewModel: UserViewModel = koinActivityViewModel(),
) {
    val historyEditState by userViewModel.historyEditState.collectAsState()
    val miscSettings by userViewModel.misc.collectAsState()
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    var searchActive by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var isRefreshing by remember { mutableStateOf(false) }
    val refreshScope = rememberCoroutineScope()

    val localHistory by userViewModel.localHistoryEntries.collectAsState()
    val allComics = remember(localHistory) { localHistory.map { it.toComic() } }
    val normalizedQuery = remember(searchQuery) { searchQuery.trim().lowercase() }
    val comics = remember(allComics, normalizedQuery) {
        if (normalizedQuery.isEmpty()) {
            allComics
        } else {
            allComics.filter { comic ->
                comic.name.lowercase().contains(normalizedQuery) ||
                    comic.authorList.any { it.lowercase().contains(normalizedQuery) } ||
                    comic.id.toString().contains(normalizedQuery)
            }
        }
    }
    val selectedComics = remember(allComics, historyEditState.selectedComicIds) {
        allComics.filter { it.id in historyEditState.selectedComicIds }
    }

    LaunchedEffect(historyEditState.editing) {
        if (!historyEditState.editing) showDeleteConfirmDialog = false
    }
    HierarchicalBackHandler(enabled = historyEditState.editing || searchActive) {
        if (historyEditState.editing) {
            userViewModel.clearHistorySelection()
        } else if (searchActive) {
            searchActive = false
            searchQuery = ""
        }
    }

    CommonScaffold(
        title = "历史观看",
        variableTopBar = { statusBarInset ->
            HistoryVariableTopBar(
                statusBarInset = statusBarInset,
                editing = historyEditState.editing,
                searchActive = searchActive,
                searchQuery = searchQuery,
                totalCount = allComics.size,
                visibleCount = comics.size,
                selectedCount = historyEditState.selectedComicIds.size,
                onEnterSearch = { searchActive = true },
                onSearchQueryChange = { searchQuery = it },
                onExitSearch = {
                    searchActive = false
                    searchQuery = ""
                },
                onExitSelection = userViewModel::clearHistorySelection,
                onSelectAll = { userViewModel.toggleSelectAllLocalHistory(comics.map { it.id }) },
                onDownload = { userViewModel.cacheHistoryComics(selectedComics) },
                onDelete = { showDeleteConfirmDialog = true },
            )
        },
        overlayContent = {
            HistoryDeleteGlassConfirm(
                visible = showDeleteConfirmDialog,
                selectedCount = historyEditState.selectedComicIds.size,
                onConfirm = {
                    userViewModel.deleteLocalHistoryComics(selectedComics)
                    showDeleteConfirmDialog = false
                },
                onDismiss = { showDeleteConfirmDialog = false },
            )
        },
    ) { topContentPadding, bottomContentPadding ->
        com.par9uet.jm.ui.components.HitonseePullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = {
                refreshScope.launch {
                    isRefreshing = true
                    userViewModel.reloadLocalHistory()
                    delay(320)
                    isRefreshing = false
                }
            },
            indicatorTopPadding = topContentPadding,
            modifier = Modifier.fillMaxSize(),
        ) {
            if (comics.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = topContentPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (normalizedQuery.isNotEmpty()) "没有匹配的历史记录" else "暂无观看历史",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                val gridState = rememberRestoringGridState(
                    key = "$ListPositionKeyHistory|local|$normalizedQuery",
                    itemCount = comics.size,
                )
                val isGridScrolling = remember(gridState) { { gridState.isScrollInProgress } }
                CompositionLocalProvider(LocalComicGridScrolling provides isGridScrolling) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyVerticalGrid(
                            state = gridState,
                            modifier = Modifier.fillMaxSize(),
                            columns = adaptiveComicGridCells(
                                columns = miscSettings.gridColumns.history,
                                minSize = comicGridMinCellSize(),
                            ),
                            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Top),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(
                                start = 12.dp,
                                end = 12.dp,
                                top = topContentPadding + 12.dp,
                                bottom = bottomContentPadding,
                            ),
                        ) {
                            items(
                                items = comics,
                                key = { it.id },
                            ) { comic ->
                                Comic(
                                    comic = comic,
                                    editing = historyEditState.editing,
                                    selected = comic.id in historyEditState.selectedComicIds,
                                    onLongClick = {
                                        if (historyEditState.editing) {
                                            userViewModel.toggleLocalHistorySelected(comic.id)
                                        } else {
                                            userViewModel.enterLocalHistoryEdit(comic.id)
                                        }
                                    },
                                    onToggleSelected = {
                                        userViewModel.toggleLocalHistorySelected(comic.id)
                                    },
                                )
                            }
                        }
                        com.par9uet.jm.ui.components.LazyGridFastScrollOverlay(
                            gridState = gridState,
                            itemCount = comics.size,
                            topPadding = topContentPadding,
                            bottomPadding = bottomContentPadding,
                        )
                    }
                }
            }
        }
    }
}

/** Reference implementation for the shared glass confirmation design. */
@Composable
private fun HistoryDeleteGlassConfirm(
    visible: Boolean,
    selectedCount: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    GlassConfirmDialog(
        visible = visible,
        title = "删除历史记录",
        message = "确定要删除选中的 $selectedCount 条历史记录吗？",
        confirmText = "删除",
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        destructive = true,
        surfaceId = "history-delete-glass-confirm",
    )
}

@Composable
private fun HistoryVariableTopBar(
    statusBarInset: Dp,
    editing: Boolean,
    searchActive: Boolean,
    searchQuery: String,
    totalCount: Int,
    visibleCount: Int,
    selectedCount: Int,
    onEnterSearch: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onExitSearch: () -> Unit,
    onExitSelection: () -> Unit,
    onSelectAll: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    val mode = if (editing) ChromeMode.SELECTION else ChromeMode.NORMAL
    GlassTopBarModeTransition(
        targetState = mode,
        statusBarInset = statusBarInset,
        modifier = Modifier.fillMaxWidth(),
    ) { targetMode, surfaceAlpha ->
        when (targetMode) {
            ChromeMode.NORMAL -> if (searchActive) {
                AppGlassTopBar(
                    surfaceId = "history-top-bar-search",
                    statusBarInset = statusBarInset,
                    surfaceAlpha = surfaceAlpha,
                    navigationIcon = {
                        IconButton(onClick = onExitSearch) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "退出搜索")
                        }
                    },
                    title = {
                        LocalInlineSearchBar(
                            value = searchQuery,
                            placeholder = "搜索书名 / 作者 / 编号",
                            onValueChange = onSearchQueryChange,
                            onClear = { onSearchQueryChange("") },
                        )
                    },
                )
            } else {
                AppGlassTopBar(
                    surfaceId = "history-top-bar-normal",
                    statusBarInset = statusBarInset,
                    surfaceAlpha = surfaceAlpha,
                    navigationIcon = {
                        BackIconButton()
                    },
                    title = {
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "历史观看",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (totalCount > 0) {
                                Text(
                                    text = "$totalCount",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                                    maxLines = 1,
                                    modifier = Modifier.padding(bottom = 1.dp),
                                )
                            }
                        }
                    },
                    actions = {
                        if (totalCount > 0) {
                            IconButton(onClick = onEnterSearch, modifier = Modifier.size(42.dp)) {
                                Icon(
                                    Icons.Rounded.Search,
                                    contentDescription = "搜索历史",
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    },
                )
            }

            ChromeMode.SELECTION -> AppGlassTopBar(
                surfaceId = "history-top-bar-selection",
                statusBarInset = statusBarInset,
                surfaceAlpha = surfaceAlpha,
                navigationIcon = {
                    IconButton(onClick = onExitSelection) {
                        Icon(Icons.Rounded.Close, contentDescription = "退出编辑")
                    }
                },
                title = {
                    Text(
                        text = "已选择 $selectedCount 项",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    IconButton(onClick = onSelectAll) {
                        Icon(Icons.Rounded.SelectAll, contentDescription = "全选")
                    }
                    IconButton(onClick = onDownload) {
                        Icon(Icons.Rounded.Download, contentDescription = "下载")
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            Icons.Rounded.Delete,
                            contentDescription = "删除",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                },
            )
        }
    }
}

@Composable
internal fun LocalInlineSearchBar(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    onClear: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboardController?.show()
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(focusRequester),
            singleLine = true,
            maxLines = 1,
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                color = MaterialTheme.colorScheme.onSurface,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            decorationBox = { innerTextField ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (value.isEmpty()) {
                            Text(
                                text = placeholder,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                    if (value.isNotEmpty()) {
                        IconButton(onClick = onClear, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "清除",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            },
        )
    }
}
