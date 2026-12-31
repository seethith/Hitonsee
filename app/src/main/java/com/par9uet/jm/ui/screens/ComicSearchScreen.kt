package com.par9uet.jm.ui.screens

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.par9uet.jm.contentfilter.normalizeSearchExcludedTags
import com.par9uet.jm.contentfilter.parseSearchSyntax
import com.par9uet.jm.contentfilter.searchContentWithoutExcludedTags
import com.par9uet.jm.contentfilter.serializeExcludedTags
import com.par9uet.jm.data.models.ComicSearchOrderFilter
import com.par9uet.jm.ui.components.ComicSearchHistoryTag
import com.par9uet.jm.ui.components.CommonScaffold
import com.par9uet.jm.ui.components.SearchFieldSurface
import com.par9uet.jm.ui.components.YearMonthSelectDialog
import com.par9uet.jm.ui.components.searchFieldColors
import com.par9uet.jm.ui.glass.GlassAnchoredMenu
import com.par9uet.jm.ui.glass.GlassMenuAlignment
import com.par9uet.jm.ui.glass.GlassMenuItem
import com.par9uet.jm.ui.glass.GlassModal
import com.par9uet.jm.ui.glass.glassMenuAnchor
import com.par9uet.jm.ui.glass.rememberGlassAnchoredMenuState
import com.par9uet.jm.ui.models.LocalTabletLayoutEnabled
import com.par9uet.jm.ui.navigation.LocalMainNavController
import com.par9uet.jm.ui.viewModel.SearchViewModel
import org.koin.compose.viewmodel.koinActivityViewModel
import com.par9uet.jm.ui.components.MotionCard as Card
import com.par9uet.jm.ui.components.MotionIconButton as IconButton
import com.par9uet.jm.ui.components.MotionTextButton as TextButton

private val DIRECT_JM_ID_REGEX = Regex("^(?:jm\\s*)?(\\d{4,8})$", RegexOption.IGNORE_CASE)

/** 识别纯 JM 车牌号（如 `422866`、`JM422866`），用于搜索页一键直达漫画详情。 */
internal fun extractDirectComicId(input: String): Int? {
    val digits = DIRECT_JM_ID_REGEX.matchEntire(input.trim())?.groupValues?.getOrNull(1) ?: return null
    return digits.toIntOrNull()?.takeIf { it > 0 }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ComicSearchScreen(
    initialSearchContent: String = "",
    initialExcludedTags: List<String> = emptyList(),
    searchViewModel: SearchViewModel = koinActivityViewModel(),
) {
    val mainNavController = LocalMainNavController.current
    val focusRequester = remember { FocusRequester() }
    val pageLifecycleOwner = LocalLifecycleOwner.current
    val searchComicFilterState by searchViewModel.searchComicFilterState.collectAsState()
    // 路由参数才是初始输入来源：从首页新进搜索时 initialSearchContent 为空，不回填上次残留内容；
    // 从结果页点搜索栏修改时由 editRoute 显式传入当前查询词。
    val editableInitialContent = remember(initialSearchContent) {
        searchContentWithoutExcludedTags(initialSearchContent)
    }
    val textFieldState = rememberTextFieldState(initialText = editableInitialContent)
    val baseExcludedTags = remember(initialSearchContent, initialExcludedTags) {
        normalizeSearchExcludedTags(
            parseSearchSyntax(initialSearchContent).excludes + initialExcludedTags
        )
    }
    val historySearchState by searchViewModel.historySearchState.collectAsState()
    val hotTags by searchViewModel.hotTags.collectAsState()
    var showSyntaxHelp by remember { mutableStateOf(false) }
    val sortMenuState = rememberGlassAnchoredMenuState()
    var showDateFilterDialog by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val sortMenuMaxHeight = with(density) {
        LocalWindowInfo.current.containerSize.height.toDp() * 0.56f
    }

    LaunchedEffect(Unit) {
        if (initialSearchContent.isBlank() && initialExcludedTags.isEmpty()) {
            searchViewModel.resetFreshSearchFilters()
        }
        searchViewModel.loadHotTags()
    }

    fun openDirectComic(comicId: Int) {
        searchViewModel.addHistoryItem(comicId.toString())
        mainNavController.navigate("comicDetail/$comicId")
    }

    fun search(text: String) {
        val visibleSearchContent = searchContentWithoutExcludedTags(text).trim()
        val inlineExcludedTags = parseSearchSyntax(text).excludes
        val finalExcludedTags = normalizeSearchExcludedTags(baseExcludedTags + inlineExcludedTags)
        if (visibleSearchContent.isBlank()) return

        searchViewModel.addHistoryItem(visibleSearchContent)
        // Hand the query to the ViewModel here, on the user's explicit submit, so the result screen
        // always issues a real request even when the query repeats the previous one.
        searchViewModel.submitSearch(visibleSearchContent, finalExcludedTags)
        val encodedSearchContent = Uri.encode(visibleSearchContent)
        val encodedExcludedTags = Uri.encode(serializeExcludedTags(finalExcludedTags))
        val targetRoute = "comicSearchResult/$encodedSearchContent?excludedTags=$encodedExcludedTags"
        val previousRoute = mainNavController.previousBackStackEntry?.destination?.route.orEmpty()
        if (previousRoute.startsWith("comicSearchResult/")) {
            // 从结果页点开搜索框并提交新搜时，仅弹出当前临时输入页，完整保留底层的旧结果页；
            // 逐级按返回键时可按浏览顺序依次退回：新结果页 -> 旧结果页 -> 来源详情页。
            mainNavController.popBackStack()
        }
        mainNavController.navigate(targetRoute)
    }

    LaunchedEffect(editableInitialContent) {
        if (textFieldState.text.toString() != editableInitialContent) {
            textFieldState.edit { replace(0, length, editableInitialContent) }
        }
    }

    val directComicId = extractDirectComicId(textFieldState.text.toString())

    CommonScaffold(
        title = "搜索",
        actions = {
            IconButton(onClick = { showSyntaxHelp = true }) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                    contentDescription = "搜索语法说明",
                )
            }
            IconButton(onClick = { mainNavController.navigate("extractCode") }) {
                Icon(
                    imageVector = Icons.Rounded.Password,
                    contentDescription = "提取编号",
                )
            }
            // 年月 / 排序与关键词、排除标签正交：在起始页预选，提交搜索时一并带上。
            IconButton(onClick = { showDateFilterDialog = true }) {
                val dateActive = searchComicFilterState.year.isNotBlank() ||
                    searchComicFilterState.month.isNotBlank()
                Icon(
                    imageVector = Icons.Rounded.CalendarMonth,
                    contentDescription = if (dateActive) "按年月筛选（已启用）" else "按年月筛选",
                    tint = if (dateActive) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }
            IconButton(
                onClick = { sortMenuState.open() },
                modifier = Modifier.glassMenuAnchor(sortMenuState),
            ) {
                val orderActive = searchComicFilterState.order != ComicSearchOrderFilter.NEWEST
                Icon(
                    imageVector = Icons.Rounded.FilterList,
                    contentDescription = "排序筛选",
                    tint = if (orderActive) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }
        },
        overlayContent = {
            SearchSyntaxHelpDialog(
                visible = showSyntaxHelp,
                onDismiss = { showSyntaxHelp = false },
            )
            YearMonthSelectDialog(
                visible = showDateFilterDialog,
                year = searchComicFilterState.year,
                month = searchComicFilterState.month,
                modifier = Modifier.widthIn(max = 420.dp),
                onSelect = { year, month ->
                    searchViewModel.changeSearchComicDateFilter(year, month)
                },
                onClear = {
                    searchViewModel.changeSearchComicDateFilter("", "")
                },
                onDismissRequest = { showDateFilterDialog = false },
            )
            GlassAnchoredMenu(
                state = sortMenuState,
                surfaceId = "search-editor-sort-glass-menu",
                alignment = GlassMenuAlignment.END,
                width = 190.dp,
                menuMaxHeight = sortMenuMaxHeight,
            ) {
                ComicSearchOrderFilter.entries.forEach { order ->
                    GlassMenuItem(
                        text = order.label,
                        selected = order.value == searchComicFilterState.order.value,
                        onClick = {
                            sortMenuState.dismiss()
                            searchViewModel.changeSearchComicOrderFilter(order)
                        },
                    )
                }
            }
        },
    ) { topContentPadding, bottomContentPadding ->
        SearchPageFocusEffect(pageLifecycleOwner)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = topContentPadding + 16.dp,
                bottom = bottomContentPadding + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "search_input") {
                SearchInputCard(
                    textFieldState = textFieldState,
                    focusRequester = focusRequester,
                    onSearch = { search(textFieldState.text.toString()) }
                )
            }
            if (directComicId != null) {
                item(key = "direct_comic_jump") {
                    val portalHaptic = LocalHapticFeedback.current
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                portalHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                openDirectComic(directComicId)
                            },
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "JM$directComicId",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = "直达漫画详情",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                contentDescription = "直达漫画",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
            item(key = "search_history_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "搜索历史",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (historySearchState.isNotEmpty()) {
                        TextButton(onClick = { searchViewModel.clearHistory() }) {
                            Icon(
                                Icons.Rounded.DeleteSweep,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.size(4.dp))
                            Text("清空", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            if (historySearchState.isEmpty()) {
                item(key = "search_history_empty") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                    ) {
                        Text(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            text = "暂无搜索历史",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                item(key = "search_history_tags") {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        historySearchState.forEach { tag ->
                            ComicSearchHistoryTag(
                                label = tag,
                                onClick = { search(tag) },
                                onDelete = { searchViewModel.removeHistoryItem(tag) },
                            )
                        }
                    }
                }
            }
            if (hotTags.isNotEmpty()) {
                item(key = "hot_tags_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LocalFireDepartment,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "热门搜索",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                item(key = "hot_tags_cloud") {
                    val hotTagHaptic = LocalHapticFeedback.current
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        hotTags.forEach { tag ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainer)
                                    .clickable {
                                        hotTagHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        search(tag)
                                    }
                                    .padding(horizontal = 11.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = tag,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.80f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 搜索语法说明。二级玻璃弹窗：
 * 手机按 420dp 收口（与其它说明/确认弹窗一致），平板交给 [GlassModal] 的整屏 3/4，
 * 不做成窄条也不铺满整屏。必须留在 [CommonScaffold] 的 `overlayContent` 里，
 * 否则拿不到 `LocalGlassSurfaceRegistry`，会静默退化成纯色面板。
 */
@Composable
private fun SearchSyntaxHelpDialog(
    visible: Boolean,
    onDismiss: () -> Unit,
) {
    GlassModal(
        visible = visible,
        onDismissRequest = onDismiss,
        surfaceId = "search-syntax-help-glass",
        modifier = if (LocalTabletLayoutEnabled.current) {
            Modifier
        } else {
            Modifier.widthIn(max = 420.dp)
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "搜索的最佳姿势！",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "原神 全彩 = 原神或全彩；\n原神+全彩 = 原神且全彩；\n原神 -NTR = 搜索原神并排除 NTR。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "输入纯数字或 JM 编号可直接跳转漫画详情；长期屏蔽标签可在 设置 → 排除模板 中统一配置。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 44.dp),
                ) {
                    Text("知道了")
                }
            }
        }
    }
}

@Composable
internal fun SearchPageFocusEffect(pageLifecycleOwner: LifecycleOwner) {
    // Read the owners inside GlassCaptureHost's source composition, where the input lives.
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    DisposableEffect(pageLifecycleOwner, focusManager, keyboardController) {
        var inputCleared = false
        fun clearInput() {
            if (inputCleared) return
            inputCleared = true
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) inputCleared = false
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) clearInput()
        }
        pageLifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            pageLifecycleOwner.lifecycle.removeObserver(observer)
            clearInput()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchInputCard(
    textFieldState: androidx.compose.foundation.text.input.TextFieldState,
    focusRequester: FocusRequester,
    onSearch: () -> Unit
) {
    LaunchedEffect(focusRequester) {
        focusRequester.requestFocus()
    }
    SearchFieldSurface(
        field = {
            androidx.compose.material3.TextField(
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focusRequester),
                state = textFieldState,
                lineLimits = TextFieldLineLimits.SingleLine,
                placeholder = {
                    Text(
                        text = "漫画名 / 作者 / +标签 / JM号",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                colors = searchFieldColors(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                onKeyboardAction = { onSearch() }
            )
        },
        trailing = {
            // 只保留清空：右侧独立的搜索按钮已去掉，提交走键盘的 IME Search 动作
            // （onKeyboardAction），输入框左侧的放大镜已经表达了「这是搜索」。
            if (textFieldState.text.toString().isNotEmpty()) {
                IconButton(onClick = {
                    textFieldState.edit { replace(0, length, "") }
                }) {
                    Icon(Icons.Rounded.Cancel, contentDescription = "清空")
                }
            }
        },
    )
}
