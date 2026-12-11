package com.par9uet.jm.ui.screens.tabScreen

import com.par9uet.jm.ui.navigation.HierarchicalBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.Icon
import com.par9uet.jm.ui.components.MotionIconButton as IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.ui.components.FavoriteSyncIconButton
import com.par9uet.jm.ui.glass.GlassAnchoredMenuState
import com.par9uet.jm.ui.glass.glassMenuAnchor
import com.par9uet.jm.favorites.model.FavoriteSyncUiState
import com.par9uet.jm.favorites.model.FavoritesIntent
import com.par9uet.jm.favorites.presentation.FavoritesViewModel

internal enum class FavoritesToolbarMode {
    NORMAL,
    SEARCH,
    SELECTION,
}

internal fun resolveFavoritesToolbarMode(
    searchActive: Boolean,
    selectedCount: Int,
): FavoritesToolbarMode = when {
    selectedCount > 0 -> FavoritesToolbarMode.SELECTION
    searchActive -> FavoritesToolbarMode.SEARCH
    else -> FavoritesToolbarMode.NORMAL
}

internal object FavoritesToolbarDefaults {
    val toolbarHeight = 58.dp
    val outerMargin = 8.dp
    val controlHeight = 50.dp
}

internal fun resolveFavoriteFolderTitle(
    selectedFolderId: Int,
    folderList: Map<String, String>,
): String = if (selectedFolderId == 0) {
    "我的收藏"
} else {
    folderList[selectedFolderId.toString()] ?: "我的收藏"
}

@Composable
private fun FavoritesSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    onClear: () -> Unit,
    requestInitialFocus: Boolean,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    if (requestInitialFocus) {
        LaunchedEffect(Unit) {
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.focusRequester(focusRequester),
        singleLine = true,
        maxLines = 1,
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            color = MaterialTheme.colorScheme.onSurface,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        decorationBox = { innerTextField ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = "搜索漫画名 / 作者 / 标签",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
                if (value.isNotEmpty()) {
                    IconButton(onClick = onClear, modifier = Modifier.size(42.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "清除")
                    }
                }
            }
        },
    )
}


@Composable
private fun FavoritesGlassFolderTitle(
    title: String,
    count: String?,
    menuState: GlassAnchoredMenuState,
    modifier: Modifier = Modifier,
) {
    val hapticFeedback = LocalHapticFeedback.current
    Box(
        modifier = modifier
            .glassMenuAnchor(menuState)
            .clickable {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                menuState.open()
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (count != null) {
                Text(
                    text = count,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun FavoritesVariableGlassTopBar(
    statusBarInset: Dp,
    favoritesViewModel: FavoritesViewModel,
    folderMenuState: GlassAnchoredMenuState,
    modifier: Modifier = Modifier,
) {
    val state by favoritesViewModel.uiState.collectAsState()
    val listCounts by favoritesViewModel.listCounts.collectAsState()
    val selectedFolderId = state.selectedFolderId
    val selectedCount = state.selection.selectedComicIds.size
    val mode = resolveFavoritesToolbarMode(state.searchActive, selectedCount)
    val keyboardController = LocalSoftwareKeyboardController.current
    val title = resolveFavoriteFolderTitle(selectedFolderId, state.folders)
    val count = listCounts?.takeIf { it.folderId == selectedFolderId }?.let {
        if (it.visible == it.localAll && selectedFolderId == 0) "本机 ${it.localAll} 部"
        else "${it.visible} / 本机 ${it.localAll} 部"
    }
    val activeFilterCount = state.filter.activeFilterCount

    fun exitSearch() {
        favoritesViewModel.onIntent(FavoritesIntent.SearchExited)
        keyboardController?.hide()
    }

    LaunchedEffect(selectedCount) {
        if (selectedCount > 0 && state.searchActive) exitSearch()
    }
    LaunchedEffect(mode) {
        if (mode != FavoritesToolbarMode.SEARCH) keyboardController?.hide()
        if (mode != FavoritesToolbarMode.NORMAL) folderMenuState.dismiss()
    }
    HierarchicalBackHandler(enabled = mode != FavoritesToolbarMode.NORMAL) {
        when (mode) {
            FavoritesToolbarMode.SEARCH -> exitSearch()
            FavoritesToolbarMode.SELECTION -> favoritesViewModel.onIntent(FavoritesIntent.SelectionCleared)
            FavoritesToolbarMode.NORMAL -> Unit
        }
    }

    val modeTransition = updateTransition(targetState = mode, label = "favorites-toolbar-mode")
    val normalSurfaceAlpha by modeTransition.animateFloat(
        transitionSpec = { tween(260) },
        label = "favorites-normal-glass-alpha",
    ) { if (it == FavoritesToolbarMode.NORMAL) 1f else 0f }
    val searchSurfaceAlpha by modeTransition.animateFloat(
        transitionSpec = { tween(260) },
        label = "favorites-search-glass-alpha",
    ) { if (it == FavoritesToolbarMode.SEARCH) 1f else 0f }
    val selectionSurfaceAlpha by modeTransition.animateFloat(
        transitionSpec = { tween(260) },
        label = "favorites-selection-glass-alpha",
    ) { if (it == FavoritesToolbarMode.SELECTION) 1f else 0f }

    val bgColor = MaterialTheme.colorScheme.background
    val topFeather = remember(bgColor) {
        Brush.verticalGradient(
            0.0f to bgColor,
            0.80f to bgColor.copy(alpha = 0.92f),
            1.0f to Color.Transparent,
        )
    }

    modeTransition.AnimatedContent(
        modifier = modifier
            .fillMaxWidth()
            .height(statusBarInset + 56.dp)
            .background(topFeather),
        transitionSpec = {
            (fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 18 }) togetherWith
                (fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { -it / 18 })
        },
        contentAlignment = Alignment.TopCenter,
    ) { targetMode ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = statusBarInset,
                    start = 12.dp,
                    end = 6.dp,
                ),
        ) {
            when (targetMode) {
                FavoritesToolbarMode.NORMAL -> FavoritesNormalGlassContent(
                    title = title,
                    count = count,
                    isSyncing = state.sync.isSyncing || state.isLocalModeSyncing,
                    sync = state.sync,
                    isLocalMode = state.isLocalMode,
                    pendingComicCount = state.pendingComicCount,
                    activeFilterCount = activeFilterCount,
                    surfaceAlpha = normalSurfaceAlpha,
                    folderMenuState = folderMenuState,
                    onSync = {
                        favoritesViewModel.onIntent(FavoritesIntent.ManualSync)
                    },
                    onSearch = {
                        folderMenuState.dismiss()
                        favoritesViewModel.onIntent(FavoritesIntent.SearchEntered)
                    },
                    onFilter = {
                        folderMenuState.dismiss()
                        favoritesViewModel.onIntent(FavoritesIntent.FilterOpened)
                    },
                )

                FavoritesToolbarMode.SEARCH -> FavoritesSearchGlassContent(
                    value = state.filter.searchText,
                    surfaceAlpha = searchSurfaceAlpha,
                    onValueChange = { query ->
                        favoritesViewModel.onIntent(FavoritesIntent.SearchChanged(query))
                    },
                    onClear = {
                        favoritesViewModel.onIntent(FavoritesIntent.SearchChanged(""))
                    },
                    onBack = ::exitSearch,
                )

                FavoritesToolbarMode.SELECTION -> FavoritesSelectionGlassContent(
                    selectedCount = selectedCount,
                    surfaceAlpha = selectionSurfaceAlpha,
                    onClose = {
                        favoritesViewModel.onIntent(FavoritesIntent.SelectionCleared)
                    },
                    onSelectAll = {
                        favoritesViewModel.onIntent(FavoritesIntent.SelectAllToggled)
                    },
                    onDownload = {
                        favoritesViewModel.onIntent(FavoritesIntent.DownloadSelected)
                    },
                    onMove = {
                        favoritesViewModel.onIntent(FavoritesIntent.MoveSelected)
                    },
                    onDelete = {
                        favoritesViewModel.onIntent(FavoritesIntent.UncollectSelected)
                    },
                )
            }
        }
    }
}

@Composable
private fun FavoritesNormalGlassContent(
    title: String,
    count: String?,
    isSyncing: Boolean,
    sync: FavoriteSyncUiState,
    isLocalMode: Boolean,
    pendingComicCount: Int?,
    activeFilterCount: Int,
    surfaceAlpha: Float,
    folderMenuState: GlassAnchoredMenuState,
    onSync: () -> Unit,
    onSearch: () -> Unit,
    onFilter: () -> Unit,
) {
    // 方向 3 · 纯黑无界收藏顶栏：拆掉三个臃肿的悬浮圆胶囊，
    // 左侧为左对齐极简大标题 + 微弱等宽计数，右侧三枚裸图标。
    val hapticFeedback = LocalHapticFeedback.current
    val iconTint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)
    val shortCount = remember(count) {
        count?.replace("本机 ", "")?.replace(" 部", "")
    }
    Row(
        modifier = Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .glassMenuAnchor(folderMenuState)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    folderMenuState.open()
                }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 19.sp,
                letterSpacing = (-0.3).sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = "切换收藏夹",
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.48f),
                modifier = Modifier
                    .size(16.dp)
                    .padding(bottom = 1.dp),
            )
            if (!shortCount.isNullOrBlank()) {
                Text(
                    text = shortCount,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                    modifier = Modifier.padding(bottom = 1.dp),
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val manualProgress = sync.takeIf { isSyncing && it.isManualRefresh }
            FavoriteSyncIconButton(
                isSyncing = isSyncing,
                hasError = sync.errorMessage != null,
                hasSynced = sync.hasSynced,
                isLocalMode = isLocalMode,
                pendingComicCount = pendingComicCount,
                onClick = onSync,
                isBackgroundSyncing = sync.isBackgroundSyncing,
                refreshQueued = sync.refreshQueued,
                cloudResultUnconfirmed = sync.cloudResultUnconfirmed,
                progressCounter = manualProgress?.takeIf { it.total > 0 }
                    ?.let { "${it.completed.coerceIn(0, it.total)}/${it.total}" },
                progressPhase = manualProgress?.phase?.takeIf(String::isNotBlank),
            )
            IconButton(onClick = onSearch, modifier = Modifier.size(44.dp)) {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = "搜索收藏",
                    tint = iconTint,
                    modifier = Modifier.size(23.5.dp),
                )
            }
            IconButton(onClick = onFilter, modifier = Modifier.size(44.dp)) {
                Icon(
                    Icons.Rounded.FilterList,
                    contentDescription = "筛选",
                    modifier = Modifier.size(23.5.dp),
                    tint = if (activeFilterCount > 0) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        iconTint
                    },
                )
            }
        }
    }
}

@Composable
private fun FavoritesSearchGlassContent(
    value: String,
    surfaceAlpha: Float,
    onValueChange: (String) -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
            Icon(
                Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "退出搜索",
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f),
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .height(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer),
            contentAlignment = Alignment.CenterStart,
        ) {
            FavoritesSearchField(
                value = value,
                onValueChange = onValueChange,
                onClear = onClear,
                requestInitialFocus = true,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun FavoritesSelectionGlassContent(
    selectedCount: Int,
    surfaceAlpha: Float,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onDownload: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose, modifier = Modifier.size(38.dp)) {
            Icon(Icons.Rounded.Close, contentDescription = "退出选择")
        }
        Text(
            text = "已选 $selectedCount",
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 6.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onSelectAll, modifier = Modifier.size(42.dp)) {
                Icon(Icons.Rounded.SelectAll, contentDescription = "全选", modifier = Modifier.size(23.dp))
            }
            IconButton(onClick = onDownload, modifier = Modifier.size(42.dp)) {
                Icon(Icons.Rounded.Download, contentDescription = "下载", modifier = Modifier.size(23.dp))
            }
            IconButton(onClick = onMove, modifier = Modifier.size(42.dp)) {
                Icon(Icons.AutoMirrored.Rounded.DriveFileMove, contentDescription = "移动", modifier = Modifier.size(23.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(42.dp)) {
                Icon(
                    Icons.Rounded.Delete,
                    contentDescription = "取消收藏",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(23.dp),
                )
            }
        }
    }
}

