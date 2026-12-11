package com.par9uet.jm.ui.screens

import android.content.ClipData
import com.par9uet.jm.ui.navigation.HierarchicalBackHandler
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import com.par9uet.jm.ui.interaction.CoverEasing
import com.par9uet.jm.ui.interaction.DetailReflowMillis
import com.par9uet.jm.ui.interaction.motionEnabled
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.RemoveRedEye
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import com.par9uet.jm.ui.components.MotionButton as Button
import com.par9uet.jm.ui.components.MotionFilledTonalButton as FilledTonalButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import com.par9uet.jm.ui.components.MotionIconButton as IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.par9uet.jm.ui.components.MotionTextButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import com.par9uet.jm.ui.interaction.rememberFavoritePulse
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.par9uet.jm.contentfilter.filterBlockedTags
import com.par9uet.jm.ui.components.BackIconButton
import com.par9uet.jm.ui.components.Comic as ComicCard
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.data.models.Comment
import com.par9uet.jm.session.SessionReadiness
import com.par9uet.jm.ui.components.ChapterMultiSelectDialog
import com.par9uet.jm.ui.components.ComicContentTag
import com.par9uet.jm.ui.components.ComicCoverImage
import com.par9uet.jm.ui.components.comicMetricText
import com.par9uet.jm.ui.components.ComicRoleTag
import com.par9uet.jm.ui.components.ComicWorkTag
import com.par9uet.jm.ui.components.CoverBlurredBackground
import com.par9uet.jm.ui.components.buildComicDetailText
import com.par9uet.jm.ui.components.rememberCoverAmbientPalette
import com.par9uet.jm.ui.glass.AppGlassTopBarDefaults
import com.par9uet.jm.ui.glass.GlassAnchoredMenu
import com.par9uet.jm.ui.glass.GlassAnchoredMenuState
import com.par9uet.jm.ui.glass.GlassCaptureHost
import com.par9uet.jm.ui.glass.GlassMenuAlignment
import com.par9uet.jm.ui.glass.GlassMenuItem
import com.par9uet.jm.ui.glass.GlassModal
import com.par9uet.jm.ui.glass.glassMenuAnchor
import com.par9uet.jm.ui.glass.rememberGlassAnchoredMenuState
import com.par9uet.jm.ui.models.LocalComicDetailLoader
import com.par9uet.jm.ui.models.LocalRemoteImageHost
import com.par9uet.jm.ui.models.LocalTabletLayoutEnabled
import com.par9uet.jm.ui.interaction.detailEntryCover
import com.par9uet.jm.ui.interaction.detailEntryContent
import com.par9uet.jm.ui.screens.tabScreen.FavoritesToolbarDefaults
import com.par9uet.jm.ui.navigation.LocalMainNavController
import com.par9uet.jm.ui.viewModel.ComicTrackingViewModel
import com.par9uet.jm.ui.viewModel.ComicTrackingState
import com.par9uet.jm.ui.viewModel.ComicDetailViewModel
import com.par9uet.jm.utils.formatAlbumAddTimeCompact
import com.par9uet.jm.utils.shimmer
import kotlin.math.roundToInt
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinActivityViewModel

internal val ComicDetailHorizontalPadding = 10.dp

/** 详情页内容分区间距（header→tag 组、tag→评论等）。 */
internal val ComicDetailSectionSpacing = 16.dp

@Composable
private fun ComicInfoListItem(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String,
    value: String,
) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AssistChip(
            border = null,
            modifier = Modifier
                .width(50.dp)
                .height(50.dp),
            colors = AssistChipDefaults.assistChipColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
            ),
            onClick = {},
            label = {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        )
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun ComicDetailSkeleton(id: Int, headerTopPadding: Dp, bottomReserved: Dp, twoColumns: Boolean) {
    val tabletEnabled = LocalTabletLayoutEnabled.current
    val scrollState = rememberScrollState()
    if (tabletEnabled) {
        Box(Modifier.fillMaxSize()) {
            CoverBlurredBackground(id, LocalRemoteImageHost.current, Modifier.fillMaxSize())
            ComicDetailAdaptiveLayout(
                twoColumns = twoColumns,
                headerTopPadding = headerTopPadding,
                bottomReserved = bottomReserved,
                scrollState = scrollState,
                cover = { Box(it.aspectRatio(.75f).detailEntryCover(ready = false).clip(MaterialTheme.shapes.small).shimmer()) },
                metadata = { Column(Modifier.detailEntryContent(horizontal = true), verticalArrangement = Arrangement.spacedBy(10.dp)) { SkeletonMetadataBars() } },
                body = { TagSkeletonRow(Modifier.detailEntryContent()) },
            )
        }
        return
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
        verticalArrangement = Arrangement.spacedBy(ComicDetailSectionSpacing),
    ) {
        PhoneDetailBackdrop(
            background = { CoverBlurredBackground(id, LocalRemoteImageHost.current, Modifier.matchParentSize(), imageAspectRatio = .75f) },
            header = {
                Row(
                    modifier = Modifier.padding(top = headerTopPadding, start = 16.dp, end = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(Modifier.width(180.dp).aspectRatio(.75f).detailEntryCover(ready = false)
                        .clip(MaterialTheme.shapes.small).shimmer())
                    Column(
                        modifier = Modifier.weight(1f).detailEntryContent(horizontal = true),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) { SkeletonMetadataBars() }
                }
            },
            tags = { TagSkeletonRow(Modifier.padding(horizontal = ComicDetailHorizontalPadding).detailEntryContent()) },
        )
    }
}

/** The phone backdrop includes tags and ends before the independently scrolling comments. */
@Composable
internal fun PhoneDetailBackdrop(
    background: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
    header: @Composable () -> Unit,
    tags: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxWidth()) {
        background()
        Column(verticalArrangement = Arrangement.spacedBy(ComicDetailSectionSpacing)) {
            header()
            tags()
        }
    }
}

/** 标题/作者/统计条的近似占位，几何对齐 ComicTitleAndAuthors + CompactStatsRow。 */
@Composable
private fun SkeletonMetadataBars() {
    Box(
        modifier = Modifier
            .fillMaxWidth(0.9f)
            .height(26.dp)
            .clip(MaterialTheme.shapes.small)
            .shimmer()
    )
    Box(
        modifier = Modifier
            .fillMaxWidth(0.65f)
            .height(26.dp)
            .clip(MaterialTheme.shapes.small)
            .shimmer()
    )
    Box(
        modifier = Modifier
            .fillMaxWidth(0.55f)
            .height(14.dp)
            .clip(MaterialTheme.shapes.small)
            .shimmer()
    )
    Box(
        modifier = Modifier
            .fillMaxWidth(0.35f)
            .height(12.dp)
            .clip(MaterialTheme.shapes.small)
            .shimmer()
    )
}

@Composable
private fun ComicDetailErrorPage(
    errorMessage: String?,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Error,
                contentDescription = "加载失败",
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.error
            )
            Text(
                text = errorMessage ?: "加载失败，请稍后重试",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = onRetry) {
                Text("重试")
            }
            TextButton(onClick = onBack) {
                Text("返回")
            }
        }
    }
}

/** Keep the entry thumbnail until the real destination painter can draw without a fade. */
@Composable
private fun ComicDetailCover(
    comic: Comic,
    modifier: Modifier = Modifier,
    ambientShadowColor: Color = Color.Black,
) {
    var ready by remember(comic.id) { mutableStateOf(false) }
    val coverShape = RoundedCornerShape(6.dp)
    ComicCoverImage(
        comic = comic,
        modifier = modifier
            .shadow(
                elevation = 16.dp,
                shape = coverShape,
                ambientColor = ambientShadowColor.copy(alpha = 0.36f),
                spotColor = ambientShadowColor.copy(alpha = 0.50f),
            )
            .clip(coverShape)
            .detailEntryCover(ready),
        onReady = { ready = it },
    )
}

/** 标题 + 可点击作者（16sp 同字号；超过 2 位作者自动折叠为 +N 菜单，每位作者均可单独跳转）。 */
@Composable
internal fun ComicTitleAndAuthors(
    comic: Comic,
    onTagSearch: (String) -> Unit,
    modifier: Modifier = Modifier,
    titleMaxLines: Int = Int.MAX_VALUE,
    onTitleClick: (() -> Unit)? = null,
    maxVisibleAuthors: Int = 2,
    authorsMenuState: GlassAnchoredMenuState? = null,
) {
    val authors = remember(comic.authorList) {
        comic.authorList
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals("N/A", ignoreCase = true) }
            .distinct()
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = comic.name,
            style = MaterialTheme.typography.titleMedium,
            fontSize = 16.sp,
            lineHeight = 1.4.em,
            fontWeight = FontWeight.Bold,
            maxLines = titleMaxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = if (onTitleClick != null) {
                Modifier.clickable(onClick = onTitleClick)
            } else {
                Modifier
            },
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (authors.isEmpty()) {
                Text(
                    text = "未知作者",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.titleMedium,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
            } else {
                val visibleAuthors = authors.take(maxVisibleAuthors)
                val overflowCount = (authors.size - visibleAuthors.size).coerceAtLeast(0)
                visibleAuthors.forEach { author ->
                    key(author) {
                        Text(
                            modifier = Modifier.clickable(onClick = { onTagSearch(author) }),
                            text = author,
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.titleMedium,
                            fontSize = 16.sp,
                            lineHeight = 1.35.em,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (overflowCount > 0) {
                    Box(
                        modifier = Modifier
                            .then(
                                if (authorsMenuState != null) {
                                    Modifier.glassMenuAnchor(authorsMenuState)
                                } else {
                                    Modifier
                                }
                            )
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable { authorsMenuState?.open() }
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "+$overflowCount",
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** 喜欢/浏览计数：两行纵排、左对齐（浏览量换行与喜欢量对齐）。 */
@Composable
private fun ComicCompactStatsRow(comic: Comic, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ComicStatLine(icon = Icons.Default.Favorite, label = "喜欢", value = comicMetricText(comic.readCount, comic.likeCount))
        ComicStatLine(icon = Icons.Default.RemoveRedEye, label = "浏览", value = comicMetricText(comic.readCount, comic.readCount))
    }
}

@Composable
private fun ComicStatLine(icon: ImageVector, label: String, value: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 标签/角色/作品统一成一个芯片流，逐行动画用。 */
private enum class ComicChipKind { TAG, ROLE, WORK }

private data class ComicChipSpec(val label: String, val kind: ComicChipKind)

/** M3 AssistChip 固定高度与芯片流间距。 */
private val TagChipHeight = 32.dp
private val TagChipSpacing = 5.dp
private const val TagInitialVisibleRows = 1

/** 行入场：透明度走贝塞尔缓动，缩放带轻微 overshoot（贝塞尔曲线 + 弹出感）。 */
private val TagRowEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

private fun overshoot(t: Float, tension: Float = 1.5f): Float {
    if (t >= 1f) return 1f
    if (t <= 0f) return 0f
    val t1 = t - 1f
    return t1 * t1 * ((tension + 1f) * t1 + tension) + 1f
}

/**
 * 对外报告 [heightPx] 高度并裁剪绘制，但子内容仍按原始约束完整测量。
 * 用于「内容自身稳定测量行数、外层高度跑弹簧动画」的组合，避免尺寸反馈回路。
 */
private fun Modifier.fixedClipHeight(heightPx: Int): Modifier = clip(RectangleShape).layout { measurable, constraints ->
    val placeable = measurable.measure(
        Constraints(
            minWidth = 0,
            maxWidth = constraints.maxWidth,
            minHeight = 0,
            maxHeight = Constraints.Infinity,
        ),
    )
    val width = if (constraints.hasBoundedWidth) constraints.maxWidth else placeable.width
    layout(width, heightPx) {
        placeable.place(0, 0)
    }
}

/** 加载中的单行标签形骨架占位，与数据到达后的初始高度一致。 */
@Composable
private fun TagSkeletonRow(modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(TagChipSpacing)) {
        listOf(72, 110, 64).forEach { width ->
            Box(
                Modifier
                    .width(width.dp)
                    .height(TagChipHeight)
                    .clip(MaterialTheme.shapes.small)
                    .shimmer(),
            )
        }
    }
}

/**
 * 芯片流的逐行动画布局：
 * - 自定义 Layout 按宽度贪心装箱成行（M3 AssistChip 高度固定，行数即芯片分布）；
 * - [targetRows] 超过初始一行时，第 2 行起逐行弹出（每行 130ms 错峰，贝塞尔透明度 + overshoot 缩放）；
 * - 测量后报告真实行数与高度（内容测量恒为全高，无动画反馈回路）。
 */
@Composable
private fun AnimatedChipRows(
    chips: List<ComicChipSpec>,
    targetRows: Int,
    onRowsMeasured: (rows: Int, heightPx: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val revealed = remember(chips) { Animatable(TagInitialVisibleRows.toFloat()) }
    // 种子数据替换成完整标签时即使行数不变，也必须驱动新建的 Animatable。
    LaunchedEffect(chips, targetRows) {
        if (targetRows > TagInitialVisibleRows) {
            revealed.animateTo(
                targetRows.toFloat(),
                tween(durationMillis = (targetRows - TagInitialVisibleRows) * 130 + 200, easing = LinearEasing),
            )
        }
    }
    Layout(
        modifier = modifier,
        content = {
            chips.forEach { spec ->
                when (spec.kind) {
                    ComicChipKind.TAG -> ComicContentTag(spec.label)
                    ComicChipKind.ROLE -> ComicRoleTag(spec.label)
                    ComicChipKind.WORK -> ComicWorkTag(spec.label)
                }
            }
        },
    ) { measurables, constraints ->
        val hPx = TagChipSpacing.roundToPx()
        val vPx = hPx
        val maxWidth = constraints.maxWidth
        var row = 0
        var x = 0
        val rowHeights = mutableListOf(0)
        val rowOf = IntArray(measurables.size)
        val xPos = IntArray(measurables.size)
        val placeables = measurables.map { it.measure(Constraints(maxWidth = maxWidth)) }
        placeables.forEachIndexed { index, placeable ->
            if (x > 0 && x + placeable.width > maxWidth) {
                row++
                x = 0
                rowHeights.add(0)
            }
            if (placeable.height > rowHeights[row]) rowHeights[row] = placeable.height
            rowOf[index] = row
            xPos[index] = x
            x += placeable.width + hPx
        }
        val fullHeight = (rowHeights.sum() + vPx * (rowHeights.size - 1)).coerceAtLeast(0)
        // AssistChip 的点击区域/字体缩放会影响真实行高，不能用固定 32dp 反推行数。
        onRowsMeasured(rowHeights.size, fullHeight)
        val revealedRows = revealed.value
        layout(maxWidth, fullHeight) {
            placeables.forEachIndexed { index, placeable ->
                val r = rowOf[index]
                val progress = (revealedRows - r).coerceIn(0f, 1f)
                if (progress > 0f) {
                    var y = 0
                    for (prev in 0 until r) {
                        y += rowHeights[prev] + vPx
                    }
                    placeable.placeWithLayer(xPos[index], y) {
                        alpha = TagRowEasing.transform(progress)
                        val scale = 0.72f + 0.28f * overshoot(progress)
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = TransformOrigin(0f, 0.5f)
                    }
                }
            }
        }
    }
}

/** 标签/角色/作品芯片区：加载时单行骨架占位，数据到达后逐行弹出、高度弹簧过渡。 */
@Composable
internal fun ComicTagSection(
    comic: Comic,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false,
) {
    val chips = remember(comic.id, comic.tagList, comic.roleList, comic.workList) {
        buildList {
            comic.tagList.filter { it.isNotBlank() }.forEach { add(ComicChipSpec(it, ComicChipKind.TAG)) }
            comic.roleList.filter { it.isNotBlank() }.forEach { add(ComicChipSpec(it, ComicChipKind.ROLE)) }
            comic.workList.filter { it.isNotBlank() }.forEach { add(ComicChipSpec(it, ComicChipKind.WORK)) }
        }
    }
    var measuredRows by remember(comic.id) { mutableIntStateOf(0) }
    var measuredHeightPx by remember(comic.id) { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val skeletonHeightPx = with(density) { TagChipHeight.roundToPx() }

    Box(modifier) {
        if (chips.isEmpty()) {
            if (isLoading) TagSkeletonRow()
            // 加载完成仍无标签：不再保留骨架或空白高度。
        } else {
            val heightAnim = remember(comic.id) { Animatable(skeletonHeightPx.toFloat()) }
            val targetHeightPx = measuredHeightPx
            LaunchedEffect(comic.id, targetHeightPx) {
                if (measuredRows > 0 && heightAnim.targetValue != targetHeightPx.toFloat()) {
                    heightAnim.animateTo(
                        targetHeightPx.toFloat(),
                        spring(dampingRatio = 0.85f, stiffness = 200f),
                    )
                }
            }
            Box(Modifier.fixedClipHeight(heightAnim.value.roundToInt())) {
                AnimatedChipRows(
                    chips = chips,
                    targetRows = measuredRows,
                    onRowsMeasured = { rows, height ->
                        measuredRows = rows
                        measuredHeightPx = height
                    },
                )
            }
        }
    }
}

/** JM 编号标签：样式与评论区「xxxx 年 x 月 x 日更新」一致（titleMedium + Bold + onSurfaceVariant）。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ComicJmIdLabel(
    comicId: Int,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Text(
        text = "JM$comicId",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
    )
}

/** 极简更新日期：时钟图标 + 纯数字 yyyy-MM-dd，放在 JM 编号正下方。 */
@Composable
private fun ComicUpdateDateLabel(
    addTime: String,
    modifier: Modifier = Modifier,
) {
    val compactDate = remember(addTime) { formatAlbumAddTimeCompact(addTime) }
    if (compactDate.isBlank()) return
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Schedule,
            contentDescription = "更新日期",
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = compactDate,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun ComicMetadataContent(
    comic: Comic,
    compact: Boolean = false,
    onTagSearch: (String) -> Unit,
    onTitleClick: (() -> Unit)? = null,
    onCopyId: () -> Unit = {},
    onShowDetail: (() -> Unit)? = null,
    trackingState: ComicTrackingState = ComicTrackingState(),
    onSubscribe: () -> Unit = {},
    authorsMenuState: GlassAnchoredMenuState? = null,
) {
    Column(
        modifier = Modifier.animateContentSize(tween(if (motionEnabled()) DetailReflowMillis else 0, easing = CoverEasing))
            .detailEntryContent(horizontal = true),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ComicTitleAndAuthors(
            comic = comic,
            onTagSearch = onTagSearch,
            onTitleClick = onTitleClick,
            titleMaxLines = if (compact) 3 else Int.MAX_VALUE,
            authorsMenuState = authorsMenuState,
        )
        if (compact) ComicCompactStatsRow(comic) else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ComicInfoListItem(
                modifier = Modifier.weight(.5f),
                icon = Icons.Default.Favorite,
                label = "\u559c\u6b22",
                value = comicMetricText(comic.readCount, comic.likeCount)
            )
            ComicInfoListItem(
                modifier = Modifier.weight(.5f),
                icon = Icons.Default.RemoveRedEye,
                label = "\u6d4f\u89c8",
                value = comicMetricText(comic.readCount, comic.readCount)
            )
        }
        // JM 编号从封面角标移到这里；点击复制保留，长按打开详情弹窗（原封面角标长按行为）
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ComicJmIdLabel(
                comicId = comic.id,
                onClick = onCopyId,
                onLongClick = onShowDetail,
            )
            ComicUpdateDateLabel(addTime = comic.addTime)
        }
        ComicSubscriptionButton(comic.id, trackingState, onSubscribe)
    }
}

@Composable
internal fun ComicSubscriptionButton(id: Int, state: ComicTrackingState, onClick: () -> Unit) {
    if (state.id != id || !state.eligible) return
    val duration = if (motionEnabled()) 180 else 0
    val text = when {
        state.error != null -> "重试查询"
        state.subscribed == true -> "已订阅"
        else -> "订阅"
    }
    // Reserve the capsule's height while the initial status is unknown, so metadata stays still.
    // An idle unknown state also covers logged-out users, who still need the login entry.
    Box(Modifier.heightIn(min = 30.dp)) {
        AnimatedVisibility(
            visible = state.subscribed != null || !state.busy,
            enter = fadeIn(tween(duration)),
            exit = fadeOut(tween(duration)),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(
                    onClick = onClick,
                    enabled = !state.busy,
                    shape = CircleShape,
                    modifier = Modifier.height(30.dp).defaultMinSize(minWidth = 1.dp),
                    colors = ButtonDefaults.buttonColors(
                        disabledContainerColor = MaterialTheme.colorScheme.primary,
                        disabledContentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                ) {
                    AnimatedContent(
                        targetState = text,
                        transitionSpec = {
                            (fadeIn(tween(duration)) togetherWith fadeOut(tween(duration)))
                                .using(SizeTransform { _, _ -> tween(duration, easing = CoverEasing) })
                        },
                        contentAlignment = Alignment.Center,
                        label = "comic-subscription-label",
                    ) { label -> Text(label) }
                }
                state.error?.let {
                    Text(
                        "订阅状态暂不可用\n$it",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ComicDetailScreen(
    id: Int,
    comicDetailViewModel: ComicDetailViewModel = koinActivityViewModel(),
    trackingViewModel: ComicTrackingViewModel = koinActivityViewModel(),
) {
    val mainNavController = LocalMainNavController.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val clipboard = LocalClipboard.current
    val scrollState = rememberScrollState()
    val phoneDetailListState = rememberLazyListState()
    val comicDetailState by comicDetailViewModel.comicDetailState.collectAsState()
    val readHistoryState by comicDetailViewModel.readHistoryState.collectAsState()
    val blockedTags by comicDetailViewModel.blockedTags.collectAsState()
    val miscSettings by comicDetailViewModel.misc.collectAsState()
    val collectState by comicDetailViewModel.collectComicState.collectAsState()
    val favoriteMembership by comicDetailViewModel.favoriteMembership.collectAsState()
    val folderPicker by comicDetailViewModel.favoriteFolderPicker.collectAsState()
    // The activity-scoped ViewModel can still hold another comic for one composition frame while
    // a direct route change is starting. Never render a seed or toolbar title for that old id.
    val requestedComic = comicDetailState.data?.takeIf { it.id == id }
    val picker = folderPicker?.takeIf { it.comicId == requestedComic?.id }
    val authState by comicDetailViewModel.authState.collectAsState()
    val collectEnabled = !collectState.isLoading &&
        (authState == SessionReadiness.Unauthenticated ||
            (authState == SessionReadiness.Authenticated && favoriteMembership?.albumId == id &&
                favoriteMembership?.collected != null))
    val trackingState by trackingViewModel.state.collectAsState()
    LaunchedEffect(id, requestedComic?.comicChapterList) {
        trackingViewModel.bind(id, requestedComic?.comicChapterList.orEmpty().map { it.id })
    }
    val subscribe: () -> Unit = {
        if (authState == com.par9uet.jm.session.SessionReadiness.Unauthenticated) mainNavController.navigate("login")
        else trackingViewModel.toggle()
    }
    var showCommentSheet by remember(id) { mutableStateOf(false) }
    var showDownloadChapterDialog by remember { mutableStateOf(false) }
    var showTitleDialog by remember { mutableStateOf(false) }
    var selectedChapterIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var showCoverDetailDialog by remember { mutableStateOf(false) }
    var coverDetailInfoText by remember { mutableStateOf("") }
    var coverDetailLoading by remember { mutableStateOf(false) }
    com.par9uet.jm.ui.interaction.BlockDetailDrag(
        picker != null || showDownloadChapterDialog || showTitleDialog || showCoverDetailDialog || showCommentSheet,
    )
    val coverDetailScope = rememberCoroutineScope()
    val comicDetailLoader = LocalComicDetailLoader.current

    fun requireLogin(action: () -> Unit) {
        if (authState == SessionReadiness.Unauthenticated) {
            mainNavController.navigate("login")
        } else {
            action()
        }
    }

    fun searchTag(tag: String) {
        mainNavController.navigate("comicSearchResult/${Uri.encode(tag)}")
    }

    fun openRead(comic: Comic, targetId: Int, fromStart: Boolean = false) {
        val historyId = comic.seriesId.toIntOrNull()
            ?.takeIf { it > 0 && it != comic.id }
            ?: comic.id
        mainNavController.navigate("comicRead/$targetId?historyId=$historyId&fromStart=$fromStart")
    }

    fun openChapters(comic: Comic) {
        val currentChapterId = comicDetailViewModel.lastReadChapterId(comic) ?: -1
        mainNavController.navigate("comicChapter?currentChapterId=$currentChapterId")
    }

    fun toggleCollect(comic: Comic) {
        requireLogin {
            if (comic.isCollect) {
                comicDetailViewModel.unCollect(comic.id)
            } else {
                comicDetailViewModel.collect(comic.id)
            }
        }
    }

    fun chooseFavoriteFolder(comic: Comic) {
        requireLogin {
            comicDetailViewModel.openFavoriteFolderPicker(comic.id)
        }
    }

    DisposableEffect(id, comicDetailViewModel) {
        onDispose { comicDetailViewModel.dismissFavoriteFolderPicker(id) }
    }

    fun startDownload(comic: Comic) {
        if (comic.comicChapterList.isEmpty()) {
            comicDetailViewModel.downloadComic(comic)
        } else {
            selectedChapterIds = comic.comicChapterList.map { it.id }.toSet()
            showDownloadChapterDialog = true
        }
    }

    LaunchedEffect(id) {
        if (comicDetailState.data?.id != id) {
            comicDetailViewModel.getComicDetail(id)
        }
    }
    val navigationBarInset = with(LocalDensity.current) {
        WindowInsets.navigationBars.getBottom(this).toDp()
    }
    val statusBarInset = with(LocalDensity.current) {
        // 阅读器退出时状态栏可能仍隐藏；首帧就为顶部按钮和正文保留完整空间。
        WindowInsets.statusBarsIgnoringVisibility.getTop(this).toDp()
    }
    val detailTopContentPadding = statusBarInset + AppGlassTopBarDefaults.ContentHeight
    // 顶部浮动玻璃钮（50dp）底边到下方 header 内容的间距，与封面块到 tag 组的 16dp 一致。
    val detailHeaderTopPadding = statusBarInset + FavoritesToolbarDefaults.outerMargin +
        FavoritesToolbarDefaults.controlHeight + ComicDetailSectionSpacing
    val detailBarHeight = 64.dp
    val detailBarBottomPadding = 8.dp + navigationBarInset
    val tabletEnabled = LocalTabletLayoutEnabled.current
    val windowSize = LocalWindowInfo.current.containerSize
    val isTabletChrome = with(LocalDensity.current) {
        useDetailColumns(tabletEnabled, windowSize.width.toDp(), windowSize.height.toDp())
    }

    val displayedColumns = isTabletChrome
    val detailBodyBottomInset = detailLayoutBottomInset(tabletEnabled, false, navigationBarInset, detailBarHeight)
    val authorsMenuState = rememberGlassAnchoredMenuState()
    val isDarkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val ambientPalette = rememberCoverAmbientPalette(
        comicId = id,
        remoteHost = LocalRemoteImageHost.current,
        isDark = isDarkTheme,
    )
    val ambientAccent by animateColorAsState(
        targetValue = ambientPalette?.accent ?: MaterialTheme.colorScheme.primary,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "detail-ambient-accent",
    )
    val ambientOnAccent by animateColorAsState(
        targetValue = ambientPalette?.onAccent ?: MaterialTheme.colorScheme.onPrimary,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "detail-ambient-on-accent",
    )
    val ambientGlow by animateColorAsState(
        targetValue = ambientPalette?.glow ?: Color.Transparent,
        animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
        label = "detail-ambient-glow",
    )
    val density = LocalDensity.current
    val stickyRevealThresholdPx = with(density) { 230.dp.toPx() }
    val parallaxMaxPx = with(density) { 220.dp.toPx() }
    val showStickyHeader by remember(phoneDetailListState, stickyRevealThresholdPx, tabletEnabled) {
        derivedStateOf {
            !tabletEnabled && (
                phoneDetailListState.firstVisibleItemIndex > 0 ||
                    phoneDetailListState.firstVisibleItemScrollOffset > stickyRevealThresholdPx
                )
        }
    }
    val stickyHeaderProgress by animateFloatAsState(
        targetValue = if (showStickyHeader && requestedComic != null) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.84f, stiffness = 420f),
        label = "detail-sticky-header-progress",
    )
    GlassCaptureHost(
        modifier = Modifier.fillMaxSize(),
        sourceContent = {
            when {
                comicDetailState.isError && comicDetailState.data == null -> {
                    ComicDetailErrorPage(
                        errorMessage = comicDetailState.errorMsg,
                        onRetry = { comicDetailViewModel.getComicDetail(id) },
                        onBack = { mainNavController.popBackStack() },
                        modifier = Modifier.padding(top = detailTopContentPadding).detailEntryContent(),
                    )
                }
                requestedComic == null -> {
                    ComicDetailSkeleton(id = id, headerTopPadding = detailHeaderTopPadding,
                        bottomReserved = detailBodyBottomInset, twoColumns = displayedColumns)
                }
                else -> {
                    val comic = requestedComic
                        // 详情页不做整页下拉刷新：平板上与内嵌评论 LazyGrid 嵌套滚动会崩溃，
                        // 手机上则只是重复请求 getComicDetail。
                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                            val isTabletLayout = displayedColumns
                            val compactCoverWidth = compactDetailCoverWidth(tabletEnabled, minOf(maxWidth, 840.dp))
                            val relateList = remember(comic.relateComicList, blockedTags) {
                                comic.relateComicList
                                    .filterBlockedTags(blockedTags)
                                    .distinctBy { it.id }
                            }
                            val configuredRelatedColumns = miscSettings.gridColumns.related
                            val relatedColumns = remember(maxWidth, configuredRelatedColumns) {
                                if (configuredRelatedColumns > 0) {
                                    configuredRelatedColumns.coerceIn(1, 6)
                                } else {
                                    (minOf(maxWidth, 840.dp) / 118.dp).toInt().coerceIn(3, 6)
                                }
                            }
                            val lastReadSummary = remember(comic, readHistoryState) {
                                comicDetailViewModel.lastReadSummary(comic, readHistoryState)
                            }
                            val firstChapterId = comic.comicChapterList.firstOrNull()?.id ?: comic.id
                            val continueTargetId = lastReadSummary?.chapterId ?: firstChapterId
                            if (tabletEnabled) {
                                CoverBlurredBackground(comic.id, LocalRemoteImageHost.current, Modifier.fillMaxSize())
                                ComicDetailAdaptiveLayout(
                                    twoColumns = isTabletLayout,
                                    headerTopPadding = detailHeaderTopPadding,
                                    bottomReserved = detailBodyBottomInset,
                                    scrollState = scrollState,
                                    cover = { ComicDetailCover(comic, it) },
                                    metadata = {
                                        ComicMetadataContent(
                                            comic,
                                            compact = !isTabletLayout,
                                            trackingState = trackingState,
                                            onSubscribe = subscribe,
                                            onTagSearch = ::searchTag,
                                            onTitleClick = { showTitleDialog = true },
                                            authorsMenuState = authorsMenuState,
                                            onCopyId = {
                                                coverDetailScope.launch {
                                                    clipboard.setClipEntry(
                                                        ClipEntry(ClipData.newPlainText("text", comic.id.toString())),
                                                    )
                                                    comicDetailViewModel.toast("已复制漫画编码：JM${comic.id}")
                                                }
                                            },
                                            onShowDetail = {
                                                coverDetailLoading = true
                                                showCoverDetailDialog = true
                                                coverDetailScope.launch {
                                                    coverDetailInfoText = buildComicDetailText(
                                                        comicDetailLoader,
                                                        comic.id,
                                                    )
                                                    coverDetailLoading = false
                                                }
                                            },
                                        )
                                    },
                                    body = {
                                        Column(Modifier.detailEntryContent(), verticalArrangement = Arrangement.spacedBy(ComicDetailSectionSpacing)) {
                                            ComicTagSection(comic, isLoading = comicDetailState.isLoading)
                                            ComicRelatedSectionHeader()
                                            ComicRelatedGridBlock(
                                                relateList = relateList,
                                                columns = if (configuredRelatedColumns > 0) relatedColumns else relatedColumns.coerceAtMost(4),
                                            )
                                        }
                                    },
                                )
                            } else {
                                // 手机: 取消悬浮底栏，黄金拇指区（阅读 + 选集 + 收藏/缓存/订阅）置中位于标签上方，
                                // 下半屏直接展示相关推荐网格（评论区收进右上角按钮按需弹出）。
                                val relatedHeaderModifier = Modifier
                                    .padding(top = ComicDetailSectionSpacing - 10.dp)
                                    .detailEntryContent()
                                val relatedRows = remember(relateList, relatedColumns) {
                                    relateList.chunked(relatedColumns)
                                }
                                LazyColumn(
                                    state = phoneDetailListState,
                                    modifier = Modifier
                                        .widthIn(max = 840.dp)
                                        .fillMaxWidth()
                                        .align(Alignment.TopCenter)
                                        .fillMaxHeight(),
                                    contentPadding = PaddingValues(
                                        bottom = navigationBarInset + 24.dp,
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    item(key = "phone_detail_backdrop", contentType = "detail_header") {
                                        PhoneDetailBackdrop(
                                            background = {
                                                Box(Modifier.matchParentSize()) {
                                                    CoverBlurredBackground(
                                                        comic.id,
                                                        LocalRemoteImageHost.current,
                                                        Modifier.matchParentSize(),
                                                        imageAspectRatio = .75f,
                                                    )
                                                    // 封面主氛围色顶部柔光晕：让每本漫画拥有独一无二的沉浸光影情绪
                                                    if (ambientGlow.alpha > 0.01f) {
                                                        Box(
                                                            modifier = Modifier
                                                                .matchParentSize()
                                                                .background(
                                                                    Brush.radialGradient(
                                                                        colorStops = arrayOf(
                                                                            0.0f to ambientGlow.copy(alpha = if (isDarkTheme) 0.24f else 0.16f),
                                                                            0.52f to ambientGlow.copy(alpha = if (isDarkTheme) 0.08f else 0.05f),
                                                                            1.0f to Color.Transparent,
                                                                        ),
                                                                        center = Offset(280f, 180f),
                                                                        radius = 960f,
                                                                    )
                                                                ),
                                                        )
                                                    }
                                                }
                                            },
                                            header = {
                                                Column(
                                                    modifier = Modifier.padding(top = detailHeaderTopPadding),
                                                    verticalArrangement = Arrangement.spacedBy(16.dp),
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .padding(horizontal = ComicDetailHorizontalPadding + 6.dp)
                                                            .graphicsLayer {
                                                                if (motionEnabled()) {
                                                                    val scrollPx = if (phoneDetailListState.firstVisibleItemIndex == 0) {
                                                                        phoneDetailListState.firstVisibleItemScrollOffset.toFloat()
                                                                    } else {
                                                                        parallaxMaxPx
                                                                    }
                                                                    val ratio = (scrollPx / parallaxMaxPx).coerceIn(0f, 1f)
                                                                    translationY = scrollPx * 0.16f
                                                                    alpha = 1f - ratio * 0.42f
                                                                }
                                                            },
                                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                                    ) {
                                                        ComicDetailCover(
                                                            comic = comic,
                                                            modifier = Modifier.width(compactCoverWidth),
                                                            ambientShadowColor = if (ambientPalette != null) ambientGlow else Color.Black,
                                                        )
                                                        Column(
                                                            modifier = Modifier.detailEntryContent(horizontal = true),
                                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                                        ) {
                                                            ComicTitleAndAuthors(
                                                                comic = comic,
                                                                onTagSearch = ::searchTag,
                                                                titleMaxLines = 3,
                                                                onTitleClick = { showTitleDialog = true },
                                                                authorsMenuState = authorsMenuState,
                                                            )
                                                            ComicCompactStatsRow(comic)
                                                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                                ComicJmIdLabel(
                                                                    comicId = comic.id,
                                                                    onClick = {
                                                                        coverDetailScope.launch {
                                                                            clipboard.setClipEntry(
                                                                                ClipEntry(ClipData.newPlainText("text", comic.id.toString())),
                                                                            )
                                                                            comicDetailViewModel.toast("已复制漫画编码：JM${comic.id}")
                                                                        }
                                                                    },
                                                                    onLongClick = {
                                                                        coverDetailLoading = true
                                                                        showCoverDetailDialog = true
                                                                        coverDetailScope.launch {
                                                                            coverDetailInfoText = buildComicDetailText(
                                                                                comicDetailLoader,
                                                                                comic.id,
                                                                            )
                                                                            coverDetailLoading = false
                                                                        }
                                                                    },
                                                                )
                                                                ComicUpdateDateLabel(addTime = comic.addTime)
                                                            }
                                                        }
                                                    }
                                                    ComicDetailMiddleActions(
                                                        comic = comic,
                                                        lastReadSummary = lastReadSummary,
                                                        collectEnabled = collectEnabled,
                                                        trackingState = trackingState,
                                                        accentColor = ambientAccent,
                                                        onAccentColor = ambientOnAccent,
                                                        onStartFromBeginning = { openRead(comic, firstChapterId, fromStart = true) },
                                                        onContinueRead = { openRead(comic, continueTargetId, fromStart = false) },
                                                        onChapters = { openChapters(comic) },
                                                        onCollect = { toggleCollect(comic) },
                                                        onLongClickCollect = { chooseFavoriteFolder(comic) },
                                                        onDownload = { startDownload(comic) },
                                                        onSubscribe = subscribe,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = ComicDetailHorizontalPadding)
                                                            .detailEntryContent(),
                                                    )
                                                }
                                            },
                                            tags = {
                                                Box(Modifier.padding(horizontal = ComicDetailHorizontalPadding).detailEntryContent()) {
                                                    ComicTagSection(comic, isLoading = comicDetailState.isLoading)
                                                }
                                            },
                                        )
                                    }
                                    item(key = "related_header", contentType = "related_header") {
                                        ComicRelatedSectionHeader(
                                            modifier = relatedHeaderModifier
                                                .fillMaxWidth()
                                                .padding(horizontal = ComicDetailHorizontalPadding),
                                        )
                                    }
                                    if (relatedRows.isEmpty()) {
                                        item(key = "related_empty", contentType = "related_empty") {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 32.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = "暂无相关推荐",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    } else {
                                        itemsIndexed(
                                            items = relatedRows,
                                            key = { rowIndex, row -> "rel_row_${rowIndex}_${row.first().id}" },
                                            contentType = { _, _ -> "related_row" },
                                        ) { _, rowItems ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = ComicDetailHorizontalPadding),
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                rowItems.forEach { relatedComic ->
                                                    ComicCard(
                                                        comic = relatedComic,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                }
                                                repeat(relatedColumns - rowItems.size) {
                                                    Spacer(modifier = Modifier.weight(1f))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                }
            }
        },
        overlayContent = {
            val comic = requestedComic
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                // 方向 3 · 纯黑无界详情顶栏：去除左右两枚笨重玻璃大圆钮，改用纯黑羽化渐变 + 裸图标；
                // 滚动后中间平滑浮现漫画标题与一键直达阅读短按钮。
                val detailBg = MaterialTheme.colorScheme.background
                val detailTopFeather = remember(detailBg, stickyHeaderProgress) {
                    val alphaMid = 0.62f + 0.34f * stickyHeaderProgress
                    Brush.verticalGradient(
                        0.0f to detailBg.copy(alpha = 0.88f + 0.12f * stickyHeaderProgress),
                        0.76f to detailBg.copy(alpha = alphaMid),
                        1.0f to Color.Transparent,
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(statusBarInset + 54.dp)
                        .background(detailTopFeather)
                        .padding(top = statusBarInset, start = 4.dp, end = 6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        BackIconButton()
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            if (comic != null && !tabletEnabled && stickyHeaderProgress > 0.02f) {
                                val stickyLastRead = remember(comic, readHistoryState) {
                                    comicDetailViewModel.lastReadSummary(comic, readHistoryState)
                                }
                                val stickyTargetChapterId = stickyLastRead?.chapterId
                                    ?: comic.comicChapterList.firstOrNull()?.id
                                    ?: comic.id
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer {
                                            alpha = stickyHeaderProgress
                                            translationY = (1f - stickyHeaderProgress) * 6.dp.toPx()
                                        },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = comic.name,
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Row(
                                        modifier = Modifier
                                            .height(30.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(ambientAccent)
                                            .clickable {
                                                openRead(
                                                    comic,
                                                    stickyTargetChapterId,
                                                    fromStart = stickyLastRead == null,
                                                )
                                            }
                                            .padding(start = 7.dp, end = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.PlayArrow,
                                            contentDescription = null,
                                            tint = ambientOnAccent,
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Text(
                                            text = if (stickyLastRead != null) "继续" else "阅读",
                                            color = ambientOnAccent,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                        IconButton(
                            onClick = { showCommentSheet = true },
                            enabled = comic != null,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(
                                Icons.Outlined.ChatBubbleOutline,
                                contentDescription = "打开评论区",
                                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                            )
                        }
                    }
                }
                // 手机端采用中置黄金拇指操作区，彻底移除悬浮底栏；平板模式保留双栏悬浮操作组。
                if (comic != null && tabletEnabled) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = detailBarBottomPadding),
                    ) {
                        ComicDetailTabletBottomBar(
                            modifier = Modifier.fillMaxSize(),
                            barHeight = detailBarHeight,
                            comic = comic,
                            collectEnabled = collectEnabled,
                            lastReadChapterId = comicDetailViewModel.lastReadChapterId(comic),
                            onCollect = { toggleCollect(comic) },
                            onLongClickCollect = { chooseFavoriteFolder(comic) },
                            onRelated = { mainNavController.navigate("comicRelate") },
                            onDownload = { startDownload(comic) },
                            onRead = { targetId -> openRead(comic, targetId) },
                            onChapters = { openChapters(comic) },
                        )
                    }
                }
                if (comic != null) {
                    val allAuthors = remember(comic.authorList) {
                        comic.authorList
                            .map { it.trim() }
                            .filter { it.isNotEmpty() && !it.equals("N/A", ignoreCase = true) }
                            .distinct()
                    }
                    GlassAnchoredMenu(
                        state = authorsMenuState,
                        surfaceId = "comic-detail-authors-glass-menu",
                        alignment = GlassMenuAlignment.END,
                        width = 216.dp,
                        menuMaxHeight = maxHeight * 0.45f,
                    ) {
                        allAuthors.forEach { author ->
                            GlassMenuItem(
                                text = author,
                                leadingIcon = Icons.Rounded.Person,
                                onClick = {
                                    authorsMenuState.dismiss()
                                    searchTag(author)
                                },
                            )
                        }
                    }
                }
            }
            if (picker != null && comic != null) {
                FavoriteFolderDialog(
                    folders = picker.folders,
                    moving = comic.isCollect,
                    isLoading = picker.isLoading,
                    isSubmitting = picker.isSubmitting,
                    errorMessage = picker.errorMessage,
                    onChoose = { folderId -> comicDetailViewModel.collectToFolder(id, folderId) },
                    onRetry = { comicDetailViewModel.openFavoriteFolderPicker(id) },
                    onDismiss = { comicDetailViewModel.dismissFavoriteFolderPicker(id) },
                )
            }
            if (showCommentSheet && comic != null) {
                ComicCommentBottomSheet(
                    comicId = comic.id,
                    authState = authState,
                    comicDetailViewModel = comicDetailViewModel,
                    onLogin = { mainNavController.navigate("login") },
                    onDismiss = { showCommentSheet = false },
                )
            }
            if (showDownloadChapterDialog && comic != null) {
                ChapterMultiSelectDialog(
                    title = "选择下载章节",
                    chapters = comic.comicChapterList,
                    selectedChapterIds = selectedChapterIds,
                    onSelectedChange = { selectedChapterIds = it },
                    onDismiss = { showDownloadChapterDialog = false },
                    confirmText = "开始下载",
                    onConfirm = {
                        val selectedChapters = comic.comicChapterList.filter {
                            it.id in selectedChapterIds
                        }
                        comicDetailViewModel.downloadChapters(comic, selectedChapters)
                        showDownloadChapterDialog = false
                    },
                    surfaceId = "comic-detail-chapter-cache-glass",
                )
            }
            GlassModal(
                visible = showTitleDialog,
                onDismissRequest = { showTitleDialog = false },
                surfaceId = "comic-detail-title-glass",
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "标题",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // 长按可选中全文复制
                    SelectionContainer {
                        Text(
                            text = requestedComic?.name.orEmpty(),
                            style = MaterialTheme.typography.titleMedium,
                            lineHeight = 1.5.em,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            GlassModal(
                visible = showCoverDetailDialog,
                onDismissRequest = { showCoverDetailDialog = false },
                surfaceId = "comic-detail-cover-detail-glass",
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "漫画详情 (JM${comic?.id ?: ""})",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    if (coverDetailLoading) {
                        Text("加载中...")
                    } else {
                        Text(
                            text = coverDetailInfoText,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .heightIn(max = 400.dp)
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        TextButton(onClick = { showCoverDetailDialog = false }) { Text("关闭") }
                        TextButton(onClick = {
                            coverDetailScope.launch {
                                clipboard.setClipEntry(
                                    ClipEntry(ClipData.newPlainText("text", coverDetailInfoText))
                                )
                                comicDetailViewModel.toast("已复制详情信息")
                            }
                        }) { Text("复制") }
                    }
                }
            }
        },
    )
}

/**
 * 平板底栏始终锚定左右下角，旋转时使用新窗口的边缘，不沿旧横屏绝对坐标飞回。
 */
@Composable
private fun ComicDetailTabletBottomBar(
    modifier: Modifier = Modifier,
    barHeight: Dp,
    comic: Comic,
    lastReadChapterId: Int?,
    collectEnabled: Boolean,
    onCollect: () -> Unit,
    onLongClickCollect: () -> Unit,
    onRelated: () -> Unit,
    onDownload: () -> Unit,
    onRead: (Int) -> Unit,
    onChapters: () -> Unit,
) {
    val hasChapters = comic.comicChapterList.isNotEmpty()
    val readTargetId = lastReadChapterId
        ?: comic.comicChapterList.firstOrNull()?.id
        ?: comic.id
    BoxWithConstraints(modifier = modifier) {
        val iconCellSize = minOf(48.dp, ((maxWidth - 40.dp) / 8).coerceAtLeast(0.dp))
        val groupWidth = iconCellSize * 4
        val dockBorder = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        Surface(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 16.dp)
                .width(groupWidth)
                .height(barHeight),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = dockBorder,
            shadowElevation = 4.dp,
        ) {
            Button(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp),
                onClick = { onRead(readTargetId) },
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(if (lastReadChapterId != null) "继续阅读" else "阅读")
            }
        }
        Surface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp)
                .width(groupWidth)
                .height(barHeight),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = dockBorder,
            shadowElevation = 4.dp,
        ) {
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DetailIconAction(
                    icon = if (comic.isCollect) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    pulseOnClick = true,
                    contentDescription = if (comic.isCollect) "已收藏" else "收藏",
                    tint = if (comic.isCollect) MaterialTheme.colorScheme.tertiary else null,
                    size = iconCellSize,
                    enabled = collectEnabled,
                    onClick = onCollect,
                    onLongClick = onLongClickCollect,
                )
                DetailIconAction(
                    icon = Icons.Default.AutoAwesome,
                    contentDescription = "相关",
                    size = iconCellSize,
                    onClick = onRelated,
                )
                DetailIconAction(
                    icon = Icons.Default.Download,
                    contentDescription = "下载",
                    size = iconCellSize,
                    onClick = onDownload,
                )
                DetailIconAction(
                    icon = Icons.AutoMirrored.Rounded.MenuBook,
                    contentDescription = "章节",
                    enabled = hasChapters,
                    size = iconCellSize,
                    onClick = onChapters,
                )
            }
        }
    }
}

/** 手机详情页黄金拇指操作区：上行「阅读 + 选集」，下行「收藏 + 缓存 (+ 订阅)」。 */
@Composable
private fun ComicDetailMiddleActions(
    comic: Comic,
    lastReadSummary: ComicDetailViewModel.LastReadSummary?,
    collectEnabled: Boolean,
    trackingState: ComicTrackingState,
    onStartFromBeginning: () -> Unit,
    onContinueRead: () -> Unit,
    onChapters: () -> Unit,
    onCollect: () -> Unit,
    onLongClickCollect: () -> Unit,
    onDownload: () -> Unit,
    onSubscribe: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    onAccentColor: Color = MaterialTheme.colorScheme.onPrimary,
) {
    val hasMultiChapters = comic.comicChapterList.size > 1 ||
        comic.comicChapterList.any { it.id > 0 && it.id != comic.id }
    val showSubscribe = trackingState.id == comic.id && trackingState.eligible
    val favoritePulse = rememberFavoritePulse()
    val hapticFeedback = LocalHapticFeedback.current
    val hasLastRead = lastReadSummary != null
    val primaryButtonColors = ButtonDefaults.buttonColors(
        containerColor = accentColor,
        contentColor = onAccentColor,
    )

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (lastReadSummary != null) {
            val summaryText = buildString {
                append("上次阅读")
                lastReadSummary.chapterLabel?.takeIf { it.isNotBlank() }?.let {
                    append(" · ")
                    append(it)
                }
                if (lastReadSummary.pageNumber != null && lastReadSummary.totalPages != null) {
                    append(" · 第 ")
                    append(lastReadSummary.pageNumber)
                    append("/")
                    append(lastReadSummary.totalPages)
                    append(" 页")
                }
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onContinueRead),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        val actionShape = RoundedCornerShape(10.dp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasLastRead) {
                FilledTonalButton(
                    onClick = onStartFromBeginning,
                    shape = actionShape,
                    modifier = if (hasMultiChapters) {
                        Modifier.height(46.dp)
                    } else {
                        Modifier.weight(1f).height(46.dp)
                    },
                    contentPadding = PaddingValues(horizontal = 14.dp),
                ) {
                    Text(
                        text = "从头开始",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
                Button(
                    onClick = onContinueRead,
                    shape = actionShape,
                    colors = primaryButtonColors,
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                ) {
                    Text(
                        text = "继续阅读",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            } else {
                Button(
                    onClick = onStartFromBeginning,
                    shape = actionShape,
                    colors = primaryButtonColors,
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                ) {
                    Text(
                        text = "开始阅读",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
            if (hasMultiChapters) {
                FilledTonalButton(
                    onClick = onChapters,
                    shape = actionShape,
                    modifier = Modifier.height(46.dp),
                    contentPadding = PaddingValues(horizontal = if (hasLastRead) 12.dp else 16.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                        contentDescription = "选集",
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = if (hasLastRead) {
                            "${comic.comicChapterList.size} 话"
                        } else {
                            "选集 · ${comic.comicChapterList.size}"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DetailMiddleSecondaryAction(
                icon = if (comic.isCollect) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                label = if (comic.isCollect) "已收藏" else "收藏",
                tint = if (comic.isCollect) MaterialTheme.colorScheme.tertiary else null,
                enabled = collectEnabled,
                iconScale = favoritePulse.scale,
                haloProgress = favoritePulse.haloProgress,
                onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    favoritePulse.trigger()
                    onCollect()
                },
                onLongClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClickCollect()
                },
                modifier = Modifier.weight(1f),
            )
            DetailMiddleSecondaryAction(
                icon = Icons.Default.Download,
                label = "下载",
                onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onDownload()
                },
                modifier = Modifier.weight(1f),
            )
            if (showSubscribe) {
                val subLabel = when {
                    trackingState.error != null -> "重试订阅"
                    trackingState.subscribed == true -> "已订阅"
                    else -> "订阅"
                }
                DetailMiddleSecondaryAction(
                    icon = if (trackingState.subscribed == true) {
                        Icons.Filled.NotificationsActive
                    } else {
                        Icons.Outlined.Notifications
                    },
                    label = subLabel,
                    tint = if (trackingState.subscribed == true) accentColor else null,
                    enabled = !trackingState.busy,
                    onClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSubscribe()
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DetailMiddleSecondaryAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    tint: androidx.compose.ui.graphics.Color? = null,
    iconScale: Float = 1f,
    haloProgress: Float = 0f,
) {
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
        tint != null -> tint
        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
    }
    val haloColor = tint ?: MaterialTheme.colorScheme.tertiary
    Surface(
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        enabled = enabled,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                } else {
                    Modifier.clickable(enabled = enabled, onClick = onClick)
                }
            ),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (haloProgress in 0.005f..0.995f) {
                    Canvas(modifier = Modifier.size(28.dp)) {
                        val radius = size.minDimension * (0.28f + 0.42f * haloProgress)
                        val alpha = (1f - haloProgress) * 0.65f
                        drawCircle(
                            color = haloColor.copy(alpha = alpha),
                            radius = radius,
                            style = Stroke(width = (2.2.dp * (1f - haloProgress * 0.5f)).toPx()),
                        )
                    }
                }
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = contentColor,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { scaleX = iconScale; scaleY = iconScale },
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                color = contentColor,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ComicRelatedSectionHeader(
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "相关推荐",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        HorizontalDivider()
    }
}

@Composable
private fun ComicRelatedGridBlock(
    relateList: List<Comic>,
    columns: Int,
    modifier: Modifier = Modifier,
) {
    if (relateList.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 28.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "暂无相关推荐",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    val rows = remember(relateList, columns) { relateList.chunked(columns.coerceAtLeast(1)) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                rowItems.forEach { relatedComic ->
                    ComicCard(
                        comic = relatedComic,
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(columns - rowItems.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DetailIconAction(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean = true,
    pulseOnClick: Boolean = false,
    tint: androidx.compose.ui.graphics.Color? = null,
    size: Dp,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val pulse = rememberFavoritePulse()
    val hapticFeedback = LocalHapticFeedback.current
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        tint != null -> tint
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    if (onLongClick != null) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .combinedClickable(
                    enabled = enabled,
                    onClick = {
                        if (pulseOnClick) pulse.trigger()
                        onClick()
                    },
                    onLongClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongClick()
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                modifier = Modifier.graphicsLayer { scaleX = pulse.scale; scaleY = pulse.scale },
                imageVector = icon,
                contentDescription = contentDescription,
                tint = contentColor,
            )
        }
    } else {
        IconButton(
            modifier = Modifier.size(size),
            enabled = enabled,
            onClick = {
                if (pulseOnClick) pulse.trigger()
                onClick()
            },
        ) {
            Icon(
                modifier = Modifier.graphicsLayer { scaleX = pulse.scale; scaleY = pulse.scale },
                imageVector = icon,
                contentDescription = contentDescription,
                tint = contentColor,
            )
        }
    }
}
