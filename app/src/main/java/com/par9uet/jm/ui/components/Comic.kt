package com.par9uet.jm.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.data.models.Comic
import com.par9uet.jm.ui.interaction.CoverSourceBounds
import com.par9uet.jm.ui.interaction.coverSourceBounds
import com.par9uet.jm.ui.interaction.motionEnabled
import com.par9uet.jm.ui.models.LocalComicDetailOpener
import com.par9uet.jm.ui.models.LocalCoverNavigator
import com.par9uet.jm.ui.navigation.LocalMainNavController
import com.par9uet.jm.ui.components.MotionCard as Card

// 电影级五段非线性 Ease-In 底部压暗曲线：中上部画面完全通透，底部文字区锐利清晰
private val PosterBottomScrim = Brush.verticalGradient(
    0.0f to Color.Transparent,
    0.44f to Color.Transparent,
    0.64f to Color.Black.copy(alpha = 0.20f),
    0.82f to Color.Black.copy(alpha = 0.62f),
    1.0f to Color.Black.copy(alpha = 0.92f),
)

private val PosterTextShadow = Shadow(
    color = Color.Black.copy(alpha = 0.78f),
    offset = Offset(0f, 1.5f),
    blurRadius = 5f,
)

private val ReadBadgeBorderBrush = Brush.verticalGradient(
    listOf(
        Color.White.copy(alpha = 0.24f),
        Color.White.copy(alpha = 0.06f),
    )
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Comic(
    comic: Comic,
    modifier: Modifier = Modifier,
    editing: Boolean = false,
    selected: Boolean = false,
    isScrolling: Boolean = false,
    readBadgeText: String? = null,
    showReadHairline: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onToggleSelected: (() -> Unit)? = null,
) {
    val mainNavController = LocalMainNavController.current
    val detailOpener = LocalComicDetailOpener.current
    val coverNavigator = LocalCoverNavigator.current
    val coverBounds = remember(comic.id) { CoverSourceBounds() }
    val authorText = remember(comic.authorList) {
        comic.authorList.joinToString(", ").trim().ifBlank { "未知作者" }
    }
    val interactionSource = remember { MutableInteractionSource() }
    val hapticFeedback = LocalHapticFeedback.current
    val pressed by interactionSource.collectIsPressedAsState()
    val motion = motionEnabled()
    val targetScale = when {
        pressed && motion -> 0.964f
        editing && selected -> 0.962f
        else -> 1f
    }
    val cardScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 520f),
        label = "comic-card-scale",
    )
    val cardAlpha by animateFloatAsState(
        targetValue = if (editing && !selected) 0.78f else 1f,
        animationSpec = tween(durationMillis = if (motion) 160 else 0),
        label = "comic-card-editing-alpha",
    )
    val checkBubbleScale by animateFloatAsState(
        targetValue = if (editing && selected) 1f else 0f,
        animationSpec = if (motion) spring(dampingRatio = 0.62f, stiffness = 520f) else tween(0),
        label = "comic-card-check-scale",
    )
    val selectionScrimAlpha by animateFloatAsState(
        targetValue = if (editing && selected) 0.18f else 0f,
        animationSpec = tween(durationMillis = if (motion) 150 else 0),
        label = "comic-card-scrim-alpha",
    )
    val cardRimBrush = specularRimBrush(topAlphaDark = 0.18f, bottomAlphaDark = 0.04f)
    val primaryRimBrush = specularRimBrush(
        accent = MaterialTheme.colorScheme.primary,
        topAlphaDark = 0.72f,
        bottomAlphaDark = 0.32f,
    )

    Card(
        modifier = modifier
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
                alpha = cardAlpha
            }
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    if (editing && onToggleSelected != null) {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleSelected()
                    } else {
                        // 预置详情状态由组合根负责：调用方（App）先 seed 再导航，
                        // 组件本身不认识 ViewModel。未提供时退化为直接导航。
                        val open = {
                            if (detailOpener != null) detailOpener.open(comic)
                            else mainNavController.navigate("comicDetail/${comic.id}")
                        }
                        if (coverNavigator != null) coverNavigator.open(comic, coverBounds.inRoot(), open) else open()
                    }
                },
                onLongClick = onLongClick?.let { callback ->
                    {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        callback()
                    }
                },
            ),
        shape = RoundedCornerShape(6.dp),
        border = if (editing && selected) {
            BorderStroke(1.8.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            ComicCoverImage(
                comic = comic,
                isScrolling = isScrolling,
                lowRam = true,
                modifier = Modifier.coverSourceBounds(comic.id, coverBounds),
            )
            // 底部渐变暗角：保证浅色/高光封面上白色标题与作者依然清晰可读
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(PosterBottomScrim),
            )
            if (selectionScrimAlpha > 0.005f) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = selectionScrimAlpha)),
                )
            }
            if (editing) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(7.dp)
                        .size(23.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    // 未选中时的轻盈空心选择环
                    Box(
                        modifier = Modifier
                            .size(21.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.34f))
                            .border(1.4.dp, Color.White.copy(alpha = 0.72f), CircleShape),
                    )
                    // 选中时的弹性弹出实心对勾气泡
                    if (checkBubbleScale > 0.02f) {
                        Box(
                            modifier = Modifier
                                .size(23.dp)
                                .graphicsLayer {
                                    scaleX = checkBubbleScale
                                    scaleY = checkBubbleScale
                                }
                                .shadow(4.dp, CircleShape)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "已选择",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }
            if (!readBadgeText.isNullOrBlank()) {
                val badgeShape = RoundedCornerShape(4.dp)
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .background(Color(0x8A000000), badgeShape)
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                    Text(
                        text = readBadgeText,
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 9.5.sp,
                        lineHeight = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            if (showReadHairline) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(
                            Brush.horizontalGradient(
                                0.0f to Color(0xFFF2F0EB).copy(alpha = 0.25f),
                                0.25f to Color(0xFFF2F0EB).copy(alpha = 0.90f),
                                0.75f to Color(0xFFF2F0EB).copy(alpha = 0.90f),
                                1.0f to Color(0xFFF2F0EB).copy(alpha = 0.25f),
                            ),
                        ),
                )
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = comic.name,
                    style = TextStyle(
                        color = Color.White,
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        shadow = PosterTextShadow,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = authorText,
                        modifier = Modifier.weight(1f),
                        style = TextStyle(
                            color = Color.White.copy(alpha = 0.84f),
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.Medium,
                            shadow = PosterTextShadow,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
