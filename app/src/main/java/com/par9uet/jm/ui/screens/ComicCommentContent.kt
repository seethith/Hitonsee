package com.par9uet.jm.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.paging.compose.collectAsLazyPagingItems
import com.par9uet.jm.ui.glass.tabletModalWidth
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import com.par9uet.jm.ui.components.MotionButton as Button
import com.par9uet.jm.ui.components.MotionCard as Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.par9uet.jm.ui.components.MotionIconButton as IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.par9uet.jm.ui.components.MotionTextButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import com.par9uet.jm.data.models.Comment
import com.par9uet.jm.session.SessionReadiness
import com.par9uet.jm.ui.components.Comment
import com.par9uet.jm.ui.components.rememberCommentCopyAction
import com.par9uet.jm.ui.components.CommentSkeleton
import com.par9uet.jm.ui.components.PullRefreshAndLoadMoreGrid
import com.par9uet.jm.ui.components.resolvePagingGridItemKey
import com.par9uet.jm.ui.viewModel.ComicDetailViewModel

@Composable
private fun CommentListSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        repeat(6) {
            key(it) { CommentSkeleton() }
        }
    }
}

@Composable
private fun ReplyComment(
    comment: Comment,
    onReply: () -> Unit,
) {
    val copyComment = rememberCommentCopyAction(comment.content)
    val annotatedString = buildAnnotatedString {
        withStyle(
            SpanStyle(
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        ) {
            append(comment.username)
        }
        append(": ")
        append(AnnotatedString.fromHtml(htmlString = comment.content).trim())
    }
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = copyComment),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            modifier = Modifier.weight(1f),
            text = annotatedString,
            softWrap = true,
            fontSize = 12.sp,
        )
        TextButton(
            modifier = Modifier.height(28.dp),
            contentPadding = PaddingValues(horizontal = 4.dp),
            onClick = onReply,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.Reply,
                contentDescription = "回复 ${comment.username}",
                modifier = Modifier.size(14.dp),
            )
            Spacer(modifier = Modifier.width(3.dp))
            Text("回复", fontSize = 11.sp)
        }
    }
}

@Composable
private fun CommentWithAction(
    comment: Comment,
    onReply: (Comment) -> Unit,
) {
    val copyComment = rememberCommentCopyAction(comment.content)
    var repliesExpanded by remember { mutableStateOf(false) }
    val replyCount = comment.replyCommentList.size
    val expandRotation by animateFloatAsState(
        targetValue = if (repliesExpanded) 180f else 0f,
        animationSpec = tween(200),
        label = "comment-replies-expand-icon",
    )

    Comment(comment, onClick = copyComment) {
        Column {
            TextButton(
                modifier = Modifier.height(30.dp),
                contentPadding = PaddingValues(0.dp),
                onClick = { onReply(comment) },
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Reply,
                    contentDescription = "回复",
                    modifier = Modifier.size(14.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("回复", fontSize = 12.sp)
            }
            if (replyCount > 0) {
                TextButton(
                    modifier = Modifier.height(28.dp),
                    contentPadding = PaddingValues(0.dp),
                    onClick = { repliesExpanded = !repliesExpanded },
                ) {
                    Icon(
                        imageVector = Icons.Default.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier
                            .size(16.dp)
                            .rotate(expandRotation),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        if (repliesExpanded) "收起回复" else "展开 $replyCount 条回复",
                        fontSize = 12.sp,
                    )
                }
                AnimatedVisibility(
                    visible = repliesExpanded,
                    enter = expandVertically(tween(200)) + fadeIn(tween(200)),
                    exit = shrinkVertically(tween(160)) + fadeOut(tween(160)),
                ) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                            comment.replyCommentList.forEachIndexed { index, reply ->
                                key(reply.id) {
                                    ReplyComment(reply) { onReply(reply) }
                                    if (index < comment.replyCommentList.lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 4.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentSectionHeader(
    publishDateText: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "评论",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            if (publishDateText.isNotBlank()) {
                Text(
                    text = publishDateText,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider()
    }
}

@Composable
internal fun ComicCommentBottomSheet(
    comicId: Int,
    authState: SessionReadiness,
    comicDetailViewModel: ComicDetailViewModel,
    onLogin: () -> Unit,
    onDismiss: () -> Unit,
) {
    // 只有用户真正点开评论抽屉时才订阅分页流并拉取评论，平时零评论网络请求。
    val commentLazyPagingItems = remember(comicId, comicDetailViewModel) {
        comicDetailViewModel.commentPager(comicId)
    }.collectAsLazyPagingItems()
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var replyComment by remember(comicId) { mutableStateOf<Comment?>(null) }

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 110.dp.toPx() }
    var sheetHeightPx by remember { mutableStateOf(0f) }
    // 抽屉 Y 偏移严格 >= 0f：彻底告别 Material3 ModalBottomSheet 的嵌套滚动/越界回弹，
    // 评论列表无论怎样极速滑到底都不会顶撞状态栏或让底部输入栏跳起。
    val entryProgress = remember { Animatable(0f) }
    val dragOffsetY = remember { Animatable(0f) }
    var dismissing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        entryProgress.animateTo(1f, spring(dampingRatio = 0.86f, stiffness = 460f))
    }

    fun animateDismiss() {
        if (dismissing) return
        dismissing = true
        focusManager.clearFocus()
        keyboardController?.hide()
        scope.launch {
            entryProgress.animateTo(0f, tween(durationMillis = 180, easing = FastOutSlowInEasing))
            onDismiss()
        }
    }

    BackHandler(onBack = ::animateDismiss)

    val dismissFraction = if (sheetHeightPx > 0f) {
        (dragOffsetY.value / sheetHeightPx).coerceIn(0f, 1f)
    } else {
        0f
    }
    val scrimAlpha = (0.54f * entryProgress.value * (1f - dismissFraction * 0.85f)).coerceIn(0f, 0.54f)
    val sheetMaxWidth = tabletModalWidth()
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val sheetBorderBrush = remember(isDark) {
        if (isDark) {
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = 0.22f),
                    Color.White.copy(alpha = 0.04f),
                    Color.Transparent,
                )
            )
        } else {
            Brush.verticalGradient(
                listOf(
                    Color.Black.copy(alpha = 0.10f),
                    Color.Transparent,
                )
            )
        }
    }
    val dragActiveFraction = (dragOffsetY.value / dismissThresholdPx).coerceIn(0f, 1f)
    val handleWidthDp = 36.dp + (12.dp * dragActiveFraction)

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = scrimAlpha))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = ::animateDismiss,
                ),
        )
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .then(if (sheetMaxWidth != null) Modifier.widthIn(max = sheetMaxWidth) else Modifier)
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .onSizeChanged { sheetHeightPx = it.height.toFloat() }
                .graphicsLayer {
                    val baseOffset = if (sheetHeightPx > 0f) {
                        (1f - entryProgress.value) * sheetHeightPx
                    } else {
                        0f
                    }
                    // 偏移下限锁死在 0f，杜绝任何向上窜动
                    translationY = (baseOffset + dragOffsetY.value).coerceAtLeast(0f)
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            shadowElevation = 14.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
            ) {
                // 仅顶栏把手区域支持向下拖拽关闭，与评论区 LazyColumn 完全解耦，零嵌套滚动冲突。
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .draggable(
                            orientation = Orientation.Vertical,
                            state = rememberDraggableState { delta ->
                                scope.launch {
                                    dragOffsetY.snapTo((dragOffsetY.value + delta).coerceAtLeast(0f))
                                }
                            },
                            onDragStopped = { velocity ->
                                if (dragOffsetY.value > dismissThresholdPx || velocity > 1200f) {
                                    animateDismiss()
                                } else {
                                    scope.launch {
                                        dragOffsetY.animateTo(
                                            0f,
                                            spring(dampingRatio = 0.78f, stiffness = 480f),
                                        )
                                    }
                                }
                            },
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 10.dp, bottom = 4.dp)
                            .width(handleWidthDp)
                            .height(4.dp)
                            .background(
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                    alpha = 0.34f + 0.30f * dragActiveFraction,
                                ),
                                shape = CircleShape,
                            ),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 12.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "评论",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        IconButton(onClick = ::animateDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "关闭评论")
                        }
                    }
                }
                HorizontalDivider()
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    comicCommentItems(
                        commentLazyPagingItems = commentLazyPagingItems,
                        authState = authState,
                        onLogin = {
                            animateDismiss()
                            onLogin()
                        },
                        onReply = { target ->
                            replyComment = target
                        },
                        horizontalPadding = 16.dp,
                        showHeader = false,
                        animateItems = false,
                    )
                }
                HorizontalDivider()
                CommentComposer(
                    comicId = comicId,
                    authState = authState,
                    replyComment = replyComment,
                    onCancel = {
                        if (replyComment != null) {
                            replyComment = null
                        } else {
                            focusManager.clearFocus()
                            keyboardController?.hide()
                        }
                    },
                    commentLazyPagingItems = commentLazyPagingItems,
                    commentInputFocusRequester = focusRequester,
                    comicDetailViewModel = comicDetailViewModel,
                    onLogin = {
                        animateDismiss()
                        onLogin()
                    },
                    onSuccess = {
                        replyComment = null
                        focusManager.clearFocus()
                        keyboardController?.hide()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    surfaceIdPrefix = null,
                    applyImePadding = false,
                )
            }
        }
    }
}

/**
 * 将评论区直接挂载到外层 [LazyColumn]（手机详情页统一单层滚动），避免双层嵌套滚动手势抢占。
 */
internal fun LazyListScope.comicCommentItems(
    commentLazyPagingItems: LazyPagingItems<Comment>,
    authState: SessionReadiness,
    onLogin: () -> Unit,
    onReply: (Comment) -> Unit,
    horizontalPadding: Dp,
    publishDateText: String = "",
    headerModifier: Modifier = Modifier,
    showHeader: Boolean = true,
    animateItems: Boolean = true,
) {
    if (showHeader) {
        item(key = "comic_comment_header", contentType = "comment_header") {
            CommentSectionHeader(
                publishDateText = publishDateText,
                modifier = headerModifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPadding),
            )
        }
    }

    val refreshState = commentLazyPagingItems.loadState.refresh
    if (refreshState is LoadState.Loading && commentLazyPagingItems.itemCount == 0) {
        item(key = "comic_comment_skeleton", contentType = "comment_skeleton") {
            CommentListSkeleton(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPadding),
            )
        }
        return
    }

    val refreshError = refreshState as? LoadState.Error
    if (refreshError != null && commentLazyPagingItems.itemCount == 0) {
        item(key = "comic_comment_refresh_error_empty", contentType = "comment_error") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPadding, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = refreshError.error.message ?: "评论加载失败",
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Button(onClick = commentLazyPagingItems::retry) { Text("重试") }
            }
        }
        return
    }

    if (refreshError != null) {
        item(key = "comic_comment_refresh_error_banner", contentType = "comment_error") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPadding, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = refreshError.error.message ?: "加载失败，请重试",
                    color = MaterialTheme.colorScheme.error,
                )
                Button(onClick = commentLazyPagingItems::retry) { Text("重试") }
            }
        }
    }

    val seen = HashMap<Any, Int>()
    val stableKeys: List<Any?> = List(commentLazyPagingItems.itemCount) { index ->
        val item = commentLazyPagingItems.peek(index)
        if (item == null) {
            null
        } else {
            val base = item.identityKey
            val ordinal = seen.getOrDefault(base, 0)
            seen[base] = ordinal + 1
            if (ordinal == 0) base else "$base~dup$ordinal"
        }
    }
    val itemKey: (Int) -> Any = { index ->
        resolvePagingGridItemKey(
            index = index,
            item = commentLazyPagingItems.peek(index),
            stableItemKeys = true,
            stableKeys = stableKeys,
            key = { it.identityKey },
        )
    }

    items(
        count = commentLazyPagingItems.itemCount,
        key = itemKey,
        contentType = { if (commentLazyPagingItems.peek(it) == null) "comment_placeholder" else "comment_item" },
    ) { index ->
        val comment = commentLazyPagingItems[index]
        if (comment != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPadding)
                    .then(if (animateItems) Modifier.animateItem() else Modifier),
            ) {
                CommentWithAction(comment) { target ->
                    when (authState) {
                        SessionReadiness.Authenticated -> onReply(target)
                        SessionReadiness.Unauthenticated -> onLogin()
                        SessionReadiness.Unknown,
                        SessionReadiness.Restoring -> Unit
                    }
                }
            }
        }
    }

    when (val appendState = commentLazyPagingItems.loadState.append) {
        is LoadState.Loading -> {
            item(key = "comic_comment_append_loading", contentType = "comment_footer") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            }
        }

        is LoadState.Error -> {
            item(key = "comic_comment_append_error", contentType = "comment_footer") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("加载失败", color = MaterialTheme.colorScheme.error)
                    Button(onClick = commentLazyPagingItems::retry) { Text("重试") }
                }
            }
        }

        is LoadState.NotLoading -> {
            if (appendState.endOfPaginationReached && refreshError == null) {
                item(key = "comic_comment_footer_end", contentType = "comment_footer") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "你仿佛来到了涩涩之海的尽头",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ComicCommentContent(
    commentLazyPagingItems: LazyPagingItems<Comment>,
    authState: SessionReadiness,
    onLogin: () -> Unit,
    onReply: (Comment) -> Unit,
    modifier: Modifier = Modifier,
    listBottomPadding: Dp = 10.dp,
    topContentPadding: Dp = 0.dp,
    bottomContentPadding: Dp = 0.dp,
    publishDateText: String = "",
    gridState: LazyGridState = rememberLazyGridState(),
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CommentSectionHeader(publishDateText = publishDateText)
        // 不要用 weight(1f)：在只有 heightIn(max) 的父容器里它会把评论区强制撑满，
        // 短评论时底部就空出一块「白框」。LazyGrid 自己带 max 高度约束即可内滚。
        CommentList(
            modifier = Modifier.fillMaxWidth(),
            commentLazyPagingItems = commentLazyPagingItems,
            authState = authState,
            onLogin = onLogin,
            onReply = onReply,
            bottomContentPadding = listBottomPadding + bottomContentPadding,
            topContentPadding = topContentPadding,
            gridState = gridState,
        )
    }
}

@Composable
private fun CommentList(
    modifier: Modifier,
    commentLazyPagingItems: LazyPagingItems<Comment>,
    authState: SessionReadiness,
    onLogin: () -> Unit,
    onReply: (Comment) -> Unit,
    bottomContentPadding: Dp,
    topContentPadding: Dp = 0.dp,
    gridState: LazyGridState = rememberLazyGridState(),
) {
    when (val refreshState = commentLazyPagingItems.loadState.refresh) {
        is LoadState.Loading -> {
            if (commentLazyPagingItems.itemCount == 0) {
                CommentListSkeleton(modifier)
                return
            }
        }

        is LoadState.Error -> {
            if (commentLazyPagingItems.itemCount == 0) {
                Column(
                    modifier = modifier,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = refreshState.error.message ?: "评论加载失败",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Button(onClick = commentLazyPagingItems::retry) { Text("重试") }
                }
                return
            }
        }

        is LoadState.NotLoading -> Unit
    }

    PullRefreshAndLoadMoreGrid(
        // Lazy 列表需要有限最大高度才能只组合可见项；外层 heightIn 已经封顶。
        modifier = modifier,
        lazyPagingItems = commentLazyPagingItems,
        gridState = gridState,
        key = { it.identityKey },
        columns = GridCells.Fixed(1),
        contentPadding = PaddingValues(
            top = topContentPadding + 10.dp,
            bottom = bottomContentPadding,
        ),
        enablePullRefresh = false,
        // 刷新保留已加载列表，新评论从顶部淡入、旧评论下移。
        animateItems = true,
    ) { comment ->
        CommentWithAction(comment) { target ->
            when (authState) {
                SessionReadiness.Authenticated -> onReply(target)
                SessionReadiness.Unauthenticated -> onLogin()
                SessionReadiness.Unknown,
                SessionReadiness.Restoring -> Unit
            }
        }
    }
}

internal val CommentComposerControlHeight = 50.dp
internal val CommentComposerControlSpacing = 8.dp

/**
 * Shared comment composer primitives: an input capsule plus independent Cancel / Send circles,
 * all with the same fixed control height and one visual centerline. When [surfaceIdPrefix] is
 * provided the controls render as real glass surfaces (page owns a GlassCaptureHost); otherwise
 * the same geometry falls back to themed Material surfaces.
 */
@Composable
internal fun CommentComposer(
    comicId: Int,
    authState: SessionReadiness,
    replyComment: Comment?,
    onCancel: () -> Unit,
    commentLazyPagingItems: LazyPagingItems<Comment>,
    commentInputFocusRequester: FocusRequester,
    comicDetailViewModel: ComicDetailViewModel,
    onLogin: () -> Unit,
    onSuccess: () -> Unit,
    modifier: Modifier = Modifier,
    surfaceIdPrefix: String? = null,
    applyImePadding: Boolean = true,
) {
    val isLocalMode by comicDetailViewModel.isLocalModeFlow.collectAsState()
    Box(modifier = if (applyImePadding) modifier.imePadding() else modifier) {
        when {
            isLocalMode -> CommentStatusCapsule(surfaceIdPrefix) {
                Text(
                    text = com.par9uet.jm.core.model.LOCAL_MODE_UNAVAILABLE_MESSAGE,
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> when (authState) {
            SessionReadiness.Unknown,
            SessionReadiness.Restoring -> CommentStatusCapsule(surfaceIdPrefix) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    "正在恢复登录状态",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SessionReadiness.Unauthenticated -> CommentStatusCapsule(surfaceIdPrefix) {
                Text(
                    text = "登录后发表评论",
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onLogin) { Text("登录") }
            }

            SessionReadiness.Authenticated -> AuthenticatedCommentComposer(
                comicId = comicId,
                replyComment = replyComment,
                onCancel = onCancel,
                commentLazyPagingItems = commentLazyPagingItems,
                commentInputFocusRequester = commentInputFocusRequester,
                comicDetailViewModel = comicDetailViewModel,
                onSuccess = onSuccess,
                surfaceIdPrefix = surfaceIdPrefix,
            )
            }
        }
    }
}

@Composable
private fun CommentStatusCapsule(
    surfaceIdPrefix: String?,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(CommentComposerControlHeight),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            content()
        }
    }
}

@Composable
private fun AuthenticatedCommentComposer(
    comicId: Int,
    replyComment: Comment?,
    onCancel: () -> Unit,
    commentLazyPagingItems: LazyPagingItems<Comment>,
    commentInputFocusRequester: FocusRequester,
    comicDetailViewModel: ComicDetailViewModel,
    onSuccess: () -> Unit,
    surfaceIdPrefix: String?,
) {
    val textFieldState = rememberTextFieldState()
    val commentComicState by comicDetailViewModel.commentComicState.collectAsState()
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(replyComment?.id) {
        if (replyComment != null) {
            commentInputFocusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    fun submit() {
        val content = textFieldState.text.toString().trim()
        if (content.isBlank() || commentComicState.isLoading) return
        comicDetailViewModel.comment(content, comicId, replyComment?.id) {
            textFieldState.edit { replace(0, length, "") }
            commentLazyPagingItems.refresh()
            onSuccess()
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CommentComposerControlSpacing),
    ) {
        CommentInputCapsule(
            state = textFieldState,
            replyComment = replyComment,
            focusRequester = commentInputFocusRequester,
            onSend = ::submit,
            surfaceIdPrefix = surfaceIdPrefix,
            modifier = Modifier
                .weight(1f)
                .height(CommentComposerControlHeight),
        )
        CommentActionCircle(
            surfaceIdPrefix = surfaceIdPrefix,
            surfaceName = "cancel",
            contentDescription = "取消",
            enabled = !commentComicState.isLoading,
            onClick = onCancel,
            modifier = Modifier.size(CommentComposerControlHeight),
        ) {
            Icon(Icons.Default.Close, contentDescription = null)
        }
        CommentActionCircle(
            surfaceIdPrefix = surfaceIdPrefix,
            surfaceName = "send",
            contentDescription = "发送",
            enabled = !commentComicState.isLoading,
            onClick = ::submit,
            modifier = Modifier.size(CommentComposerControlHeight),
        ) {
            if (commentComicState.isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.5.dp,
                )
            } else {
                Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = null)
            }
        }
    }
}

@Composable
private fun CommentInputCapsule(
    state: TextFieldState,
    replyComment: Comment?,
    focusRequester: FocusRequester,
    onSend: () -> Unit,
    surfaceIdPrefix: String?,
    modifier: Modifier = Modifier,
) {
    val inputContent: @Composable () -> Unit = {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                state = state,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    // Wrap content height so the single line centers inside the capsule;
                    // the raw foundation text field draws from its own top otherwise.
                    .height(IntrinsicSize.Min)
                    .focusRequester(focusRequester),
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                onKeyboardAction = { onSend() },
                lineLimits = TextFieldLineLimits.SingleLine,
            )
            if (state.text.isEmpty()) {
                Text(
                    text = if (replyComment == null) "发表评论" else "回复 ${replyComment.username}",
                    modifier = Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        content = inputContent,
    )
}

@Composable
private fun CommentActionCircle(
    surfaceIdPrefix: String?,
    surfaceName: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (enabled) 1f else 0.38f)
                .clickable(
                    enabled = enabled,
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}
