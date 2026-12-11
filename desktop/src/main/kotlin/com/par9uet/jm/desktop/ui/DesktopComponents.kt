package com.par9uet.jm.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.desktop.core.DesktopImagePipeline
import java.io.File
import org.jetbrains.skia.Image as SkiaImage
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val isDesktopMacOs: Boolean = System.getProperty("os.name").orEmpty().lowercase().contains("mac")
val isDesktopWindows: Boolean = System.getProperty("os.name").orEmpty().lowercase().contains("win")

@Composable
fun DesktopAsyncCover(
    comicId: Int,
    imagePipeline: DesktopImagePipeline,
    modifier: Modifier = Modifier,
    localCoverFile: File? = null,
    contentScale: ContentScale = ContentScale.Crop,
) {
    var bitmap by remember(comicId, localCoverFile?.path) { mutableStateOf<ImageBitmap?>(null) }
    var loading by remember(comicId) { mutableStateOf(true) }
    var retryKey by remember(comicId) { mutableIntStateOf(0) }

    LaunchedEffect(comicId, retryKey, localCoverFile?.path) {
        loading = true
        val localBmp = if (localCoverFile != null && localCoverFile.exists()) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val img = SkiaImage.makeFromEncoded(localCoverFile.readBytes())
                    try {
                        img.toComposeImageBitmap()
                    } finally {
                        img.close()
                    }
                }.getOrNull()
            }
        } else null
        bitmap = localBmp ?: imagePipeline.loadCover(comicId)
        loading = false
    }

    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainer),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = "封面 $comicId",
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize(),
            )
        } else if (loading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)),
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.BrokenImage,
                contentDescription = "点击重试加载封面",
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier
                    .size(26.dp)
                    .clickable { retryKey++ },
            )
        }
    }
}

@Composable
fun DesktopAsyncAvatar(
    avatarUrl: String,
    imagePipeline: DesktopImagePipeline,
    modifier: Modifier = Modifier,
) {
    var bitmap by remember(avatarUrl) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(avatarUrl) {
        if (avatarUrl.isNotBlank()) {
            bitmap = imagePipeline.loadAvatar(avatarUrl)
        }
    }
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = "头像",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun DesktopComicCoverCard(
    comic: Comic,
    imagePipeline: DesktopImagePipeline,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    selected: Boolean? = null,
    localCoverFile: File? = null,
    onSecondaryClick: (() -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = if (hovered) 1.018f else 1f,
        animationSpec = tween(140),
    )
    val shape = RoundedCornerShape(10.dp)
    val borderColor = when {
        selected == true -> MaterialTheme.colorScheme.primary
        hovered -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(0.75f)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .border(if (selected == true) 1.8.dp else 0.6.dp, borderColor, shape)
            .hoverable(interactionSource)
            .onPointerEvent(PointerEventType.Press) { event ->
                if (event.button == PointerButton.Secondary && onSecondaryClick != null) {
                    onSecondaryClick()
                }
            }
            .clickable(onClick = onClick),
    ) {
        DesktopAsyncCover(
            comicId = comic.id,
            imagePipeline = imagePipeline,
            localCoverFile = localCoverFile,
            modifier = Modifier.fillMaxSize(),
        )

        // Bottom dark scrim for crisp floating title & author (exact Android Hitonsee look)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.58f),
                            Color.Black.copy(alpha = 0.88f),
                        )
                    )
                )
                .padding(horizontal = 10.dp, vertical = 9.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = comic.name.ifBlank { "JM${comic.id}" },
                    color = Color.White,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val author = comic.authorList.joinToString(", ")
                if (author.isNotBlank()) {
                    Text(
                        text = author,
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (!badgeText.isNullOrBlank()) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(7.dp),
                shape = RoundedCornerShape(6.dp),
                color = Color.Black.copy(alpha = 0.74f),
                border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.16f)),
            ) {
                Text(
                    text = badgeText,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }

        if (selected != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.55f)
                    )
                    .border(
                        width = 1.2.dp,
                        color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.75f),
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun DesktopSubTopBar(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    showBackButton: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .padding(horizontal = if (showBackButton) 12.dp else 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showBackButton) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        fontSize = if (showBackButton) 16.sp else 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            )
        }
    }
}

@Composable
fun DesktopModalOverlay(
    visible: Boolean,
    onDismiss: () -> Unit,
    maxWidthDp: Int = 520,
    content: @Composable BoxScope.() -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(120)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .padding(24.dp)
                    .widthIn(max = maxWidthDp.dp)
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                shadowElevation = 18.dp,
            ) {
                Box(content = content)
            }
        }
    }
}

@Composable
fun DesktopConfirmDialog(
    visible: Boolean,
    title: String,
    message: String,
    confirmText: String = "确认",
    destructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    DesktopModalOverlay(visible = visible, onDismiss = onDismiss, maxWidthDp = 400) {
        Column(
            modifier = Modifier.padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(onClick = onDismiss) { Text("取消") }
                TextButton(onClick = onConfirm) {
                    Text(
                        confirmText,
                        color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
fun DesktopLoadingCenter(message: String = "加载中...") {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(strokeWidth = 2.5.dp, modifier = Modifier.size(30.dp))
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun DesktopEmptyOrError(
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(24.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (actionLabel != null && onAction != null) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    modifier = Modifier.clickable(onClick = onAction),
                ) {
                    Text(
                        text = actionLabel,
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

/**
 * Uniform top-right refresh button with Hitonsee green checkmark flash on completion.
 */
@Composable
fun DesktopRefreshActionButton(
    refreshing: Boolean,
    successFlash: Boolean,
    onRefresh: () -> Unit,
    contentDescription: String = "刷新",
) {
    IconButton(
        onClick = onRefresh,
        enabled = !refreshing,
    ) {
        when {
            successFlash -> Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "刷新成功",
                tint = Color(0xFF34D399),
                modifier = Modifier.size(21.dp),
            )
            refreshing -> CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            else -> Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(21.dp),
            )
        }
    }
}

/**
 * Smooth OLED-visible right-edge scrollbar (brightens on scroll/hover, gently rests when idle).
 */
@Composable
fun BoxScope.DesktopFastScrollbar(
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
) {
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    var recentlyScrolled by remember { mutableStateOf(false) }
    LaunchedEffect(gridState.isScrollInProgress) {
        if (gridState.isScrollInProgress) {
            recentlyScrolled = true
        } else if (recentlyScrolled) {
            delay(900L)
            recentlyScrolled = false
        }
    }
    val alpha by animateFloatAsState(
        targetValue = if (hovered || recentlyScrolled) 1f else 0.42f,
        animationSpec = tween(220),
    )
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(gridState),
        modifier = modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .padding(end = 4.dp, top = 4.dp, bottom = 4.dp)
            .hoverable(hoverSource)
            .alpha(alpha),
    )
}

@Composable
fun BoxScope.DesktopFastScrollbar(
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    var recentlyScrolled by remember { mutableStateOf(false) }
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            recentlyScrolled = true
        } else if (recentlyScrolled) {
            delay(900L)
            recentlyScrolled = false
        }
    }
    val alpha by animateFloatAsState(
        targetValue = if (hovered || recentlyScrolled) 1f else 0.42f,
        animationSpec = tween(220),
    )
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(listState),
        modifier = modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .padding(end = 4.dp, top = 4.dp, bottom = 4.dp)
            .hoverable(hoverSource)
            .alpha(alpha),
    )
}

@Composable
fun BoxScope.DesktopFastScrollbar(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
) {
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    var recentlyScrolled by remember { mutableStateOf(false) }
    LaunchedEffect(scrollState.isScrollInProgress) {
        if (scrollState.isScrollInProgress) {
            recentlyScrolled = true
        } else if (recentlyScrolled) {
            delay(900L)
            recentlyScrolled = false
        }
    }
    val alpha by animateFloatAsState(
        targetValue = if (hovered || recentlyScrolled) 1f else 0.42f,
        animationSpec = tween(220),
    )
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(scrollState),
        modifier = modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .padding(end = 4.dp, top = 4.dp, bottom = 4.dp)
            .hoverable(hoverSource)
            .alpha(alpha),
    )
}

/**
 * macOS top overscroll pull-to-refresh gesture container (shows sleek top indicator + green check on success).
 * On Windows, renders content directly without overscroll refresh (Windows uses explicit top-right refresh buttons).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun DesktopMacPullToRefreshBox(
    isRefreshing: Boolean,
    atTop: () -> Boolean,
    onRefresh: suspend () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    if (!isDesktopMacOs) {
        Box(modifier = modifier, content = content)
        return
    }

    val scope = rememberCoroutineScope()
    var pullAmount by remember { mutableFloatStateOf(0f) }
    var internalRefreshing by remember { mutableStateOf(false) }
    var successFlash by remember { mutableStateOf(false) }
    val lastPullEventMs = remember { object { var value = 0L } }

    // Auto-decay pull indicator cleanly if user stops scrolling before threshold
    LaunchedEffect(pullAmount) {
        if (pullAmount > 0f && !internalRefreshing && !isRefreshing) {
            delay(280L)
            if (System.currentTimeMillis() - lastPullEventMs.value >= 250L) {
                pullAmount = 0f
            }
        }
    }

    val activeRefreshing = internalRefreshing || isRefreshing
    val triggerThreshold = 5.5f

    Box(
        modifier = modifier.onPointerEvent(PointerEventType.Scroll) { ev ->
            val deltaY = ev.changes.firstOrNull()?.scrollDelta?.y ?: 0f
            if (activeRefreshing || successFlash) return@onPointerEvent
            // On macOS natural scrolling, pulling down at the top emits negative scrollDelta.y
            if (deltaY < -0.05f && atTop()) {
                val now = System.currentTimeMillis()
                if (now - lastPullEventMs.value > 500L) pullAmount = 0f
                lastPullEventMs.value = now
                pullAmount = (pullAmount + (-deltaY)).coerceAtMost(triggerThreshold * 1.3f)
                if (pullAmount >= triggerThreshold) {
                    pullAmount = 0f
                    internalRefreshing = true
                    scope.launch {
                        runCatching { onRefresh() }
                        internalRefreshing = false
                        successFlash = true
                        delay(700L)
                        successFlash = false
                    }
                }
            } else if (deltaY > 0.05f && pullAmount > 0f) {
                pullAmount = 0f
            }
        },
    ) {
        content()

        val showPill = pullAmount > 0.8f || activeRefreshing || successFlash
        AnimatedVisibility(
            visible = showPill,
            enter = fadeIn(tween(150)) + slideInVertically(tween(180)) { -it },
            exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    0.6.dp,
                    if (successFlash) Color(0xFF34D399).copy(alpha = 0.65f)
                    else MaterialTheme.colorScheme.outlineVariant,
                ),
                shadowElevation = 8.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    when {
                        successFlash -> {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = Color(0xFF34D399),
                                modifier = Modifier.size(15.dp),
                            )
                            Text("已刷新", style = MaterialTheme.typography.labelMedium, color = Color(0xFF34D399))
                        }
                        activeRefreshing -> {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                            Text("正在刷新...", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                        }
                        else -> {
                            val progress = (pullAmount / triggerThreshold).coerceIn(0f, 1f)
                            Icon(
                                imageVector = Icons.Rounded.ArrowDownward,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp).graphicsLayer { rotationZ = progress * 180f },
                            )
                            Text(
                                text = if (progress >= 0.85f) "即将刷新" else "下拉刷新",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
