package com.par9uet.jm.ui.screens.tabScreen

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.core.AppHaptics
import com.par9uet.jm.favorites.model.FavoriteFolderPreview
import com.par9uet.jm.favorites.model.FavoritesIntent
import com.par9uet.jm.favorites.presentation.FavoritesViewModel
import com.par9uet.jm.ui.components.JmCoverImage
import com.par9uet.jm.ui.components.MotionIconButton as IconButton
import com.par9uet.jm.ui.glass.GlassAnchoredMenuState
import com.par9uet.jm.ui.interaction.motionEnabled
import com.par9uet.jm.ui.models.LocalRemoteImageHost
import com.par9uet.jm.ui.navigation.HierarchicalBackHandler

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

private val DeckRimBrush = Brush.verticalGradient(
    0.0f to Color.White.copy(alpha = 0.11f),
    1.0f to Color.White.copy(alpha = 0.025f),
)

private val DeckCardWidth = 112.dp
private val DeckCardHeight = 144.dp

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
        textStyle = TextStyle(
            color = Color(0xFFF2F0EB),
            fontSize = 15.sp,
            fontWeight = FontWeight.Normal,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        cursorBrush = SolidColor(Color(0xFFF2F0EB)),
        decorationBox = { innerTextField ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = "搜索漫画名 / 作者 / 标签",
                            color = Color(0xFF72727A),
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
                if (value.isNotEmpty()) {
                    IconButton(onClick = onClear, modifier = Modifier.size(38.dp)) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "清除",
                            tint = Color(0xFFB4B4BC),
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
        },
    )
}

/**
 * 与首页完全同源的无框丝绸羽化收藏顶栏（上下镜像 8 段非线性纯黑渐变）：
 * - 常态：左端「收藏夹名 + 本数 + 旋转箭头」展开实体叠层封面抽屉，中段空白与右端 `🔍` 直入收藏搜索，右端 `⇅` 筛选排序（已移除手动刷新键，改由下拉自动同步）；
 * - 搜索态：原地无框轻输入行；
 * - 多选态：清晰保留全选 / 下载 / 移动 / 取消收藏。
 */
@Composable
internal fun FavoritesVariableGlassTopBar(
    statusBarInset: Dp,
    favoritesViewModel: FavoritesViewModel,
    folderMenuState: GlassAnchoredMenuState,
    folderDeckExpanded: Boolean = false,
    onToggleFolderDeck: () -> Unit = { folderMenuState.open() },
    onDismissFolderDeck: () -> Unit = { folderMenuState.dismiss() },
    interactive: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val state by favoritesViewModel.uiState.collectAsState()
    val listCounts by favoritesViewModel.listCounts.collectAsState()
    val selectedFolderId = state.selectedFolderId
    val selectedCount = state.selection.selectedComicIds.size
    val mode = resolveFavoritesToolbarMode(state.searchActive, selectedCount)
    val keyboardController = LocalSoftwareKeyboardController.current
    val title = resolveFavoriteFolderTitle(selectedFolderId, state.folders)
    val shortCount = listCounts?.takeIf { it.folderId == selectedFolderId }?.let {
        if (it.visible == it.localAll && selectedFolderId == 0) "${it.localAll}"
        else "${it.visible}/${it.localAll}"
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
        if (mode != FavoritesToolbarMode.NORMAL) {
            folderMenuState.dismiss()
            onDismissFolderDeck()
        }
    }
    HierarchicalBackHandler(enabled = mode != FavoritesToolbarMode.NORMAL) {
        when (mode) {
            FavoritesToolbarMode.SEARCH -> exitSearch()
            FavoritesToolbarMode.SELECTION -> favoritesViewModel.onIntent(FavoritesIntent.SelectionCleared)
            FavoritesToolbarMode.NORMAL -> Unit
        }
    }

    val bgColor = MaterialTheme.colorScheme.background
    val topFeather = remember(bgColor) {
        Brush.verticalGradient(
            0.00f to bgColor,
            0.12f to bgColor.copy(alpha = 0.94f),
            0.26f to bgColor.copy(alpha = 0.82f),
            0.44f to bgColor.copy(alpha = 0.58f),
            0.62f to bgColor.copy(alpha = 0.30f),
            0.78f to bgColor.copy(alpha = 0.11f),
            0.90f to bgColor.copy(alpha = 0.03f),
            1.00f to Color.Transparent,
        )
    }
    val featherTail = 24.dp

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(statusBarInset + 56.dp + featherTail)
            .background(topFeather)
            .padding(top = statusBarInset, bottom = featherTail, start = 12.dp, end = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = mode,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            transitionSpec = {
                fadeIn(tween(180)) togetherWith fadeOut(tween(130))
            },
            label = "favorites-frameless-bar-mode",
        ) { targetMode ->
            when (targetMode) {
                FavoritesToolbarMode.NORMAL -> FavoritesFramelessNormalBar(
                    title = title,
                    shortCount = shortCount,
                    folderDeckExpanded = folderDeckExpanded,
                    activeFilterCount = activeFilterCount,
                    interactive = interactive,
                    onToggleFolderDeck = onToggleFolderDeck,
                    onSearch = {
                        onDismissFolderDeck()
                        favoritesViewModel.onIntent(FavoritesIntent.SearchEntered)
                    },
                    onFilter = {
                        onDismissFolderDeck()
                        favoritesViewModel.onIntent(FavoritesIntent.FilterOpened)
                    },
                )

                FavoritesToolbarMode.SEARCH -> FavoritesFramelessSearchBar(
                    value = state.filter.searchText,
                    onValueChange = { favoritesViewModel.onIntent(FavoritesIntent.SearchChanged(it)) },
                    onClear = { favoritesViewModel.onIntent(FavoritesIntent.SearchChanged("")) },
                    onBack = ::exitSearch,
                )

                FavoritesToolbarMode.SELECTION -> FavoritesFramelessSelectionBar(
                    selectedCount = selectedCount,
                    onClose = { favoritesViewModel.onIntent(FavoritesIntent.SelectionCleared) },
                    onSelectAll = { favoritesViewModel.onIntent(FavoritesIntent.SelectAllToggled) },
                    onDownload = { favoritesViewModel.onIntent(FavoritesIntent.DownloadSelected) },
                    onMove = { favoritesViewModel.onIntent(FavoritesIntent.MoveSelected) },
                    onDelete = { favoritesViewModel.onIntent(FavoritesIntent.UncollectSelected) },
                )
            }
        }
    }
}

@Composable
private fun FavoritesFramelessNormalBar(
    title: String,
    shortCount: String?,
    folderDeckExpanded: Boolean,
    activeFilterCount: Int,
    interactive: Boolean,
    onToggleFolderDeck: () -> Unit,
    onSearch: () -> Unit,
    onFilter: () -> Unit,
) {
    val arrowRotation by animateFloatAsState(
        targetValue = if (folderDeckExpanded) 180f else 0f,
        animationSpec = tween(durationMillis = if (motionEnabled()) 200 else 0, easing = FastOutSlowInEasing),
        label = "favorites-folder-arrow-rotation",
    )

    Row(
        modifier = Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 左端：文件夹名 + 极淡本数 + 旋转箭头，点击展开叠层封面抽屉
        Row(
            modifier = Modifier
                .height(48.dp)
                .clickable(
                    enabled = interactive,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = {
                        AppHaptics.tick()
                        onToggleFolderDeck()
                    },
                )
                .semantics {
                    contentDescription = "切换收藏夹"
                    role = Role.Button
                }
                .padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 18.sp,
                letterSpacing = (-0.2).sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFF5F5F7),
                modifier = Modifier.widthIn(max = 148.dp),
            )
            if (!shortCount.isNullOrBlank()) {
                Text(
                    text = shortCount,
                    maxLines = 1,
                    fontSize = 12.sp,
                    color = Color(0xFF8A8A94),
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = Color(0xFFA4A4AC),
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer { rotationZ = arrowRotation },
            )
        }

        // 中段空白透明触区：轻点直入收藏搜索
        Box(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .clickable(
                    enabled = interactive,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = onSearch,
                )
                .semantics {
                    contentDescription = "搜索收藏"
                    role = Role.Button
                },
        )

        // 右端：仅留极简裸搜索与裸筛选（移除手动刷新按钮，下拉自动同步）
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clickable(
                        enabled = interactive,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onSearch,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = Color(0xFFD6D6DC),
                    modifier = Modifier.size(23.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clickable(
                        enabled = interactive,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onFilter,
                    )
                    .semantics {
                        contentDescription = "筛选"
                        role = Role.Button
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.FilterList,
                    contentDescription = null,
                    modifier = Modifier.size(23.dp),
                    tint = if (activeFilterCount > 0) Color(0xFFF2F0EB) else Color(0xFFD6D6DC),
                )
                if (activeFilterCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 8.dp, end = 8.dp)
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFF2F0EB)),
                    )
                }
            }
        }
    }
}

@Composable
private fun FavoritesFramelessSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
            Icon(
                Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "退出搜索",
                tint = Color(0xFFE6E6EC),
                modifier = Modifier.size(21.dp),
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .height(40.dp),
        ) {
            FavoritesSearchField(
                value = value,
                onValueChange = onValueChange,
                onClear = onClear,
                requestInitialFocus = true,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(0.75.dp)
                    .background(Color.White.copy(alpha = 0.22f)),
            )
        }
    }
}

@Composable
private fun FavoritesFramelessSelectionBar(
    selectedCount: Int,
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
        IconButton(onClick = onClose, modifier = Modifier.size(40.dp)) {
            Icon(
                Icons.Rounded.Close,
                contentDescription = "退出选择",
                tint = Color(0xFFE6E6EC),
                modifier = Modifier.size(22.dp),
            )
        }
        Text(
            text = "已选 $selectedCount",
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFFF5F5F7),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onSelectAll, modifier = Modifier.size(42.dp)) {
                Icon(Icons.Rounded.SelectAll, contentDescription = "全选", tint = Color(0xFFE6E6EC), modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = onDownload, modifier = Modifier.size(42.dp)) {
                Icon(Icons.Rounded.Download, contentDescription = "下载", tint = Color(0xFFE6E6EC), modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = onMove, modifier = Modifier.size(42.dp)) {
                Icon(Icons.AutoMirrored.Rounded.DriveFileMove, contentDescription = "移动", tint = Color(0xFFE6E6EC), modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(42.dp)) {
                Icon(
                    Icons.Rounded.Delete,
                    contentDescription = "取消收藏",
                    tint = Color(0xFFE56B6F),
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

/**
 * 无外盒实体画册书匣抽屉（Frameless Album Deck）：
 * - 彻底拆除「大黑盒套小灰盒」外框：以顶部丝绸暗场直接承托悬浮书匣；
 * - 3 卡及以内自适应等宽铺满，永不裁切半边；超过 3 卡自然横滑；
 * - 展开瞬间每张书匣的 3 封面以物理弹簧从收拢态扇形舒展至 ±9°，选中态以底部光学纯白短杠标识。
 */
@Composable
internal fun FavoritesVisualFolderDeckOverlay(
    expanded: Boolean,
    topBarBottomOffset: Dp,
    selectedFolderId: Int,
    folders: Map<String, String>,
    folderPreviews: Map<Int, FavoriteFolderPreview>,
    onSelectFolder: (Int) -> Unit,
    onManageFolders: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = motionEnabled()
    HierarchicalBackHandler(enabled = expanded) {
        onDismiss()
    }

    val fanProgress = remember { Animatable(0f) }
    LaunchedEffect(expanded, motion) {
        if (expanded) {
            if (motion) {
                fanProgress.snapTo(0f)
                fanProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(dampingRatio = 0.74f, stiffness = 420f),
                )
            } else {
                fanProgress.snapTo(1f)
            }
        } else {
            fanProgress.snapTo(0f)
        }
    }

    val folderItems = remember(folders) {
        buildList {
            add(0 to "全部收藏")
            folders.entries
                .mapNotNull { (k, v) -> k.toIntOrNull()?.takeIf { it != 0 }?.let { it to v } }
                .forEach { add(it) }
        }
    }
    val totalCards = folderItems.size + 1
    val remoteHost = LocalRemoteImageHost.current
    val topBackdropBrush = remember {
        Brush.verticalGradient(
            0.00f to Color.Black.copy(alpha = 0.94f),
            0.52f to Color.Black.copy(alpha = 0.86f),
            0.78f to Color.Black.copy(alpha = 0.56f),
            0.92f to Color.Black.copy(alpha = 0.22f),
            1.00f to Color.Transparent,
        )
    }

    Box(modifier = modifier.fillMaxSize()) {
        // 丝绸暗场遮罩：点击空白即收起
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(durationMillis = if (motion) 180 else 0)),
            exit = fadeOut(tween(durationMillis = if (motion) 140 else 0)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.56f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
        }

        // 无外盒画册书匣区域（顶部丝绸渐暗幕布 + 自由悬浮书匣）
        AnimatedVisibility(
            visible = expanded,
            modifier = Modifier.align(Alignment.TopCenter),
            enter = fadeIn(tween(if (motion) 170 else 0)) + expandVertically(
                animationSpec = if (motion) spring(dampingRatio = 0.86f, stiffness = 480f) else tween(0),
                expandFrom = Alignment.Top,
            ),
            exit = fadeOut(tween(if (motion) 130 else 0)) + shrinkVertically(
                animationSpec = tween(if (motion) 150 else 0, easing = FastOutSlowInEasing),
                shrinkTowards = Alignment.Top,
            ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(topBackdropBrush)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    )
                    .padding(top = topBarBottomOffset + 6.dp, bottom = 34.dp),
            ) {
                val fan = fanProgress.value
                if (totalCards <= 3) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        folderItems.forEach { (folderId, name) ->
                            val preview = folderPreviews[folderId] ?: FavoriteFolderPreview()
                            FolderArchiveCard(
                                name = name,
                                count = preview.count,
                                coverComicIds = preview.coverComicIds,
                                remoteHost = remoteHost,
                                selected = folderId == selectedFolderId,
                                fanProgress = fan,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    AppHaptics.tick()
                                    onSelectFolder(folderId)
                                    onDismiss()
                                },
                            )
                        }
                        FolderManageCard(
                            modifier = Modifier.weight(1f),
                            onClick = {
                                AppHaptics.tick()
                                onDismiss()
                                onManageFolders()
                            },
                        )
                    }
                } else {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(folderItems, key = { (id, _) -> "deck_folder_$id" }) { (folderId, name) ->
                            val preview = folderPreviews[folderId] ?: FavoriteFolderPreview()
                            FolderArchiveCard(
                                name = name,
                                count = preview.count,
                                coverComicIds = preview.coverComicIds,
                                remoteHost = remoteHost,
                                selected = folderId == selectedFolderId,
                                fanProgress = fan,
                                modifier = Modifier.width(DeckCardWidth),
                                onClick = {
                                    AppHaptics.tick()
                                    onSelectFolder(folderId)
                                    onDismiss()
                                },
                            )
                        }
                        item(key = "deck_folder_manage") {
                            FolderManageCard(
                                modifier = Modifier.width(DeckCardWidth),
                                onClick = {
                                    AppHaptics.tick()
                                    onDismiss()
                                    onManageFolders()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderArchiveCard(
    name: String,
    count: Int,
    coverComicIds: List<Int>,
    remoteHost: String,
    selected: Boolean,
    fanProgress: Float,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val cardShape = RoundedCornerShape(12.dp)
    val bgBrush = remember(selected) {
        if (selected) {
            Brush.verticalGradient(
                0.0f to Color(0xCC222228),
                1.0f to Color(0xE6141418),
            )
        } else {
            Brush.verticalGradient(
                0.0f to Color(0x9916161B),
                1.0f to Color(0xCC0E0E11),
            )
        }
    }

    Column(
        modifier = modifier
            .height(DeckCardHeight)
            .graphicsLayer {
                alpha = if (selected) 1f else 0.80f
                translationY = if (selected) -2f else 0f
            }
            .clip(cardShape)
            .background(bgBrush)
            .border(
                width = 0.6.dp,
                brush = Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = if (selected) 0.22f else 0.08f),
                    1.0f to Color.White.copy(alpha = 0.02f),
                ),
                shape = cardShape,
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // 3 封面画册书匣扇形舒展区
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(82.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (coverComicIds.isEmpty()) {
                Box(
                    modifier = Modifier
                        .size(width = 52.dp, height = 72.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFF101013))
                        .border(0.6.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bookmarks,
                        contentDescription = null,
                        tint = Color(0xFF56565E),
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else {
                coverComicIds.getOrNull(1)?.let { leftId ->
                    MiniStackedCover(
                        comicId = leftId,
                        remoteHost = remoteHost,
                        isWing = true,
                        modifier = Modifier
                            .offset(x = (-20f * fanProgress).dp, y = (3f * fanProgress).dp)
                            .graphicsLayer {
                                rotationZ = -9f * fanProgress
                                alpha = 0.55f + 0.22f * fanProgress
                            },
                    )
                }
                coverComicIds.getOrNull(2)?.let { rightId ->
                    MiniStackedCover(
                        comicId = rightId,
                        remoteHost = remoteHost,
                        isWing = true,
                        modifier = Modifier
                            .offset(x = (20f * fanProgress).dp, y = (3f * fanProgress).dp)
                            .graphicsLayer {
                                rotationZ = 9f * fanProgress
                                alpha = 0.55f + 0.22f * fanProgress
                            },
                    )
                }
                MiniStackedCover(
                    comicId = coverComicIds.first(),
                    remoteHost = remoteHost,
                    elevated = true,
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = name,
                fontSize = 12.5.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) Color(0xFFFFFFFF) else Color(0xFFD0D0D8),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "$count 本",
                fontSize = 10.5.sp,
                color = if (selected) Color(0xFFA8A8B2) else Color(0xFF6E6E78),
                maxLines = 1,
            )
            // 底部极简光学纯白指示短杠（告别生硬四周白方框）
            Box(
                modifier = Modifier
                    .padding(top = 3.dp)
                    .width(if (selected) 18.dp else 0.dp)
                    .height(2.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFF2F0EB)),
            )
        }
    }
}

@Composable
private fun MiniStackedCover(
    comicId: Int,
    remoteHost: String,
    elevated: Boolean = false,
    isWing: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(6.dp)
    val width = if (isWing) 46.dp else 54.dp
    val height = if (isWing) 64.dp else 74.dp
    Box(
        modifier = modifier
            .size(width = width, height = height)
            .then(
                if (elevated) {
                    Modifier.shadow(10.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(Color(0xFF1A1A20))
            .border(
                width = 0.6.dp,
                color = Color.White.copy(alpha = if (elevated) 0.24f else 0.10f),
                shape = shape,
            ),
    ) {
        JmCoverImage(
            comicId = comicId,
            remoteHost = remoteHost,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            lowRam = true,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun FolderManageCard(
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val cardShape = RoundedCornerShape(12.dp)
    val bgBrush = remember {
        Brush.verticalGradient(
            0.0f to Color(0x8A151519),
            1.0f to Color(0xB80D0D10),
        )
    }
    Column(
        modifier = modifier
            .height(DeckCardHeight)
            .clip(cardShape)
            .background(bgBrush)
            .border(
                width = 0.6.dp,
                brush = Brush.verticalGradient(
                    0.0f to Color.White.copy(alpha = 0.10f),
                    1.0f to Color.White.copy(alpha = 0.02f),
                ),
                shape = cardShape,
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(82.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF1B1B20))
                    .border(0.75.dp, Color.White.copy(alpha = 0.16f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "新建",
                    tint = Color(0xFFE2E2E8),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Text(
            text = "新建",
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = Color(0xFFD0D0D8),
            maxLines = 1,
        )
    }
}
