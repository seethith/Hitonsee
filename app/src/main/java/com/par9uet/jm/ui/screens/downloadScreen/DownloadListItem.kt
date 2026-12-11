package com.par9uet.jm.ui.screens.downloadScreen

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.height
import com.par9uet.jm.ui.components.MotionCard as Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import com.par9uet.jm.ui.components.MotionIconButton as IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import com.par9uet.jm.ui.interaction.coverSourceBounds
import com.par9uet.jm.ui.models.LocalCoverNavigator
import com.par9uet.jm.data.models.Comic
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import com.par9uet.jm.download.model.DownloadItemGroup
import com.par9uet.jm.download.model.DownloadItemStatus
import com.par9uet.jm.ui.components.LocalCoverImage
import com.par9uet.jm.utils.shimmer

@Composable
private fun GroupCoverImage(
    coverPath: String,
    title: String,
    modifier: Modifier = Modifier,
    imageLoader: ImageLoader = com.par9uet.jm.ui.components.currentCoverImageLoader()
) {
    if (coverPath.isNotBlank()) {
        LocalCoverImage(
            model = coverPath,
            imageLoader = imageLoader,
            contentDescription = "$title 的封面",
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    } else {
        Box(modifier = modifier.shimmer())
    }
}

private val DownloadPosterScrim = Brush.verticalGradient(
    0.0f to Color.Transparent,
    0.48f to Color.Transparent,
    0.76f to Color.Black.copy(alpha = 0.56f),
    1.0f to Color.Black.copy(alpha = 0.88f),
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DownloadCoverGridItem(
    modifier: Modifier = Modifier,
    group: DownloadItemGroup,
    editing: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val navigator = LocalCoverNavigator.current
    val coverBounds = remember(group.id) { com.par9uet.jm.ui.interaction.CoverSourceBounds() }
    val authorText = remember(group.authorList) {
        group.authorList.joinToString(", ")
    }
    Card(
        modifier = modifier.combinedClickable(
            onClick = {
                if (!editing && navigator != null) {
                    navigator.open(Comic.create(group.id, group.name, group.authorList), coverBounds.inRoot(), onClick)
                } else onClick()
            },
            onLongClick = onLongClick
        ),
        shape = RoundedCornerShape(10.dp),
        border = if (editing && selected) {
            BorderStroke(1.8.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f),
        ) {
            GroupCoverImage(
                coverPath = group.coverPath,
                title = group.name,
                modifier = Modifier
                    .matchParentSize()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .coverSourceBounds(group.id, coverBounds)
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(DownloadPosterScrim),
            )
            if (editing && selected) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)),
                )
            }
            // 左上角已下载章数微标
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(7.dp),
                shape = RoundedCornerShape(6.dp),
                color = Color.Black.copy(alpha = 0.58f),
            ) {
                Text(
                    text = "已下载 ${group.chapterCount} 章",
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White.copy(alpha = 0.92f),
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }
            if (editing) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(7.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary
                            else Color.Black.copy(alpha = 0.36f)
                        )
                        .border(
                            width = 1.4.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.78f),
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "已选中",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 9.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = group.name,
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 2,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
                if (authorText.isNotBlank()) {
                    Text(
                        text = authorText,
                        overflow = TextOverflow.Ellipsis,
                        maxLines = 1,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        color = Color.White.copy(alpha = 0.72f),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DownloadRowItem(
    modifier: Modifier = Modifier,
    group: DownloadItemGroup,
    editing: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCancel: () -> Unit,
    onPrimaryAction: (() -> Unit)? = null,
) {
    val navigator = LocalCoverNavigator.current
    val coverBounds = remember(group.id) { com.par9uet.jm.ui.interaction.CoverSourceBounds() }
    val animatedProgress by animateFloatAsState(
        targetValue = group.progress.coerceIn(0f, 1f),
        animationSpec = ProgressIndicatorDefaults.ProgressAnimationSpec,
        label = "downloadProgressAnimation",
    )
    val percent = (animatedProgress * 100).toInt()
    val statusText = when (group.status) {
        DownloadItemStatus.DOWNLOADING -> "下载中"
        DownloadItemStatus.PAUSED -> "已暂停"
        DownloadItemStatus.ERROR -> "下载失败"
        DownloadItemStatus.COMPLETE -> "已完成"
        DownloadItemStatus.PENDING -> "等待中"
    }
    val statusColor = when (group.status) {
        DownloadItemStatus.DOWNLOADING -> MaterialTheme.colorScheme.primary
        DownloadItemStatus.ERROR -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val subMeta = if (group.chapterCount > 1) {
        "$statusText · 共 ${group.chapterCount} 章"
    } else {
        val author = group.authorList.joinToString(",").ifBlank { null }
        if (author != null) "$statusText · $author" else statusText
    }

    Card(
        modifier = modifier.combinedClickable(
            onClick = {
                if (!editing && navigator != null) {
                    navigator.open(Comic.create(group.id, group.name, group.authorList), coverBounds.inRoot(), onClick)
                } else onClick()
            },
            onLongClick = onLongClick,
        ),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (editing) {
                Checkbox(checked = selected, onCheckedChange = null)
            }
            GroupCoverImage(
                coverPath = group.coverPath,
                title = group.name,
                modifier = Modifier
                    .width(54.dp)
                    .aspectRatio(3f / 4f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .coverSourceBounds(group.id, coverBounds),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = group.name,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = subMeta,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        modifier = Modifier.weight(1f),
                    )
                    if (group.status == DownloadItemStatus.DOWNLOADING || group.status == DownloadItemStatus.PAUSED) {
                        Text(
                            text = "$percent%",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = statusColor,
                            maxLines = 1,
                        )
                    }
                }
                if (group.status != DownloadItemStatus.ERROR) {
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape),
                        color = if (group.status == DownloadItemStatus.PAUSED) {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    )
                }
            }
            if (!editing) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (onPrimaryAction != null) {
                        val (actionIcon, actionDesc, actionTint) = when (group.status) {
                            DownloadItemStatus.DOWNLOADING, DownloadItemStatus.PENDING -> Triple(
                                Icons.Rounded.Pause,
                                "暂停下载",
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f),
                            )
                            DownloadItemStatus.PAUSED -> Triple(
                                Icons.Rounded.PlayArrow,
                                "继续下载",
                                MaterialTheme.colorScheme.primary,
                            )
                            DownloadItemStatus.ERROR -> Triple(
                                Icons.Rounded.Refresh,
                                "重试下载",
                                MaterialTheme.colorScheme.primary,
                            )
                            DownloadItemStatus.COMPLETE -> Triple(
                                Icons.Rounded.Refresh,
                                "重新下载",
                                MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = onPrimaryAction, modifier = Modifier.size(36.dp)) {
                            Icon(
                                imageVector = actionIcon,
                                contentDescription = actionDesc,
                                tint = actionTint,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    IconButton(onClick = onCancel, modifier = Modifier.size(36.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "取消下载任务",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
        }
    }
}
