package com.par9uet.jm.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Comment
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.par9uet.jm.R
import com.par9uet.jm.core.model.User
import com.par9uet.jm.session.SessionReadiness
import com.par9uet.jm.ui.components.JmUserAvatar
import com.par9uet.jm.ui.components.MotionFilledTonalButton as FilledTonalButton
import com.par9uet.jm.ui.components.MotionTextButton as TextButton
import com.par9uet.jm.ui.interaction.rememberRestoringScrollState
import com.par9uet.jm.ui.models.ListPositionKeySettings
import com.par9uet.jm.ui.models.LocalRemoteImageHost
import com.par9uet.jm.ui.navigation.LocalMainNavController
import com.par9uet.jm.ui.viewModel.CacheCleanupViewModel
import com.par9uet.jm.ui.viewModel.DownloadViewModel
import com.par9uet.jm.ui.viewModel.UserViewModel
import com.par9uet.jm.utils.formatBytes
import org.koin.compose.viewmodel.koinActivityViewModel
import org.koin.compose.viewmodel.koinViewModel

@Composable
private fun MenuItem(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit = {},
    trailingValue: String? = null,
    showUnreadDot: Boolean = false,
    tint: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.84f),
    labelColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = ListItemDefaults.colors(
            containerColor = Color.Transparent,
            headlineColor = labelColor,
            leadingIconColor = tint,
            trailingIconColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.36f),
        ),
        leadingContent = {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(21.dp),
                tint = tint,
            )
        },
        headlineContent = {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (showUnreadDot) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFFF5252)),
                    )
                }
                if (!trailingValue.isNullOrBlank()) {
                    Text(
                        text = trailingValue,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (showUnreadDot) {
                            Color(0xFFFF5252)
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                        },
                        maxLines = 1,
                    )
                }
                Icon(
                    painter = painterResource(R.drawable.chevron_right_icon),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    )
}

@Composable
private fun QuickActionTile(
    icon: ImageVector,
    label: String,
    badge: String? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val cardColor = MaterialTheme.colorScheme.surfaceContainerLow
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = cardColor,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(accentColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = accentColor,
                        modifier = Modifier.size(25.dp),
                    )
                }
                Text(
                    text = label,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!badge.isNullOrBlank()) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 6.dp, end = 6.dp),
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    border = BorderStroke(1.5.dp, cardColor),
                ) {
                    Text(
                        text = badge,
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun UserHeader(
    user: User,
    imgHost: String,
) {
    val progress = if (user.nextLevelExp > 0) {
        (user.currentLevelExp.toFloat() / user.nextLevelExp.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            JmUserAvatar(
                avatar = user.avatar,
                remoteHost = imgHost,
                contentDescription = "${user.username}的头像",
                modifier = Modifier.size(64.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = user.username,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Savings,
                                contentDescription = "金币",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = "${user.jCoin}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                                maxLines = 1,
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Lv.${user.level} · ${user.levelName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${user.currentLevelExp}/${user.nextLevelExp}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.48f),
                        maxLines = 1,
                    )
                }
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                )
            }
        }
    }
}

@Composable
private fun LoginHeader(onLogin: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(
                modifier = Modifier.size(60.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Person,
                        contentDescription = null,
                        modifier = Modifier.size(30.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "未登录",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "登录后同步收藏、签到与评论",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.58f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FilledTonalButton(onClick = onLogin) {
                Text("登录")
            }
        }
    }
}

@Composable
private fun MenuGroup(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column {
            content()
        }
    }
}

@Composable
private fun MenuDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 52.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
    )
}

@Composable
fun UserScreen(
    onOpenFavorites: () -> Unit,
    hasUnreadNotifications: Boolean = false,
    userViewModel: UserViewModel = koinActivityViewModel(),
    downloadViewModel: DownloadViewModel = koinActivityViewModel(),
    cacheCleanupViewModel: CacheCleanupViewModel = koinViewModel(),
    topContentPadding: Dp = 0.dp,
    bottomContentPadding: Dp = 0.dp,
    startContentPadding: Dp = 16.dp,
    endContentPadding: Dp = 16.dp,
) {
    val userState by userViewModel.userState.collectAsState()
    val authState by userViewModel.authState.collectAsState()
    val localHistoryEntries by userViewModel.localHistoryEntries.collectAsState()
    val completedDownloads by downloadViewModel.completeGroups.collectAsState()
    val cacheState by cacheCleanupViewModel.state.collectAsState()
    val hasCachedIdentity = authState != SessionReadiness.Unauthenticated &&
        (userState.data?.id ?: 0) > 0
    val remoteImageHost = LocalRemoteImageHost.current
    val mainNavController = LocalMainNavController.current
    var showLogoutConfirmDialog by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                cacheCleanupViewModel.refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun checkLoginThenDo(onDo: () -> Unit) {
        if (!userViewModel.allowLoginFeatureOrToast()) return
        if (authState == SessionReadiness.Unauthenticated) {
            mainNavController.navigate("login")
            return
        }
        onDo()
    }

    val cacheSummaryText = if (cacheState.loading) null else formatBytes(cacheState.displayUsedBytes)
    val historyBadge = localHistoryEntries.size.takeIf { it > 0 }?.toString()
    val downloadBadge = completedDownloads.size.takeIf { it > 0 }?.toString()

    // 用户页不再整页下拉刷新：与 Column(verticalScroll) 嵌套，在大屏上是崩溃隐患，
    // 且刷新入口重复（进入页面本身就会拉用户信息）。
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberRestoringScrollState(ListPositionKeySettings))
            .padding(
                start = startContentPadding,
                top = 16.dp + topContentPadding,
                end = endContentPadding,
                bottom = 16.dp + bottomContentPadding,
            ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val user = userState.data
        if (hasCachedIdentity && user != null) {
            UserHeader(
                user = user,
                imgHost = remoteImageHost,
            )
        } else {
            LoginHeader {
                mainNavController.navigate("login")
            }
        }

        // 核心三格高频入口：评论 / 历史 / 下载，大号卡片更显眼好点
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            QuickActionTile(
                icon = Icons.AutoMirrored.Rounded.Comment,
                label = "评论",
                accentColor = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.weight(1f),
                onClick = {
                    checkLoginThenDo { mainNavController.navigate("userHistoryComment") }
                },
            )
            QuickActionTile(
                icon = Icons.Rounded.History,
                label = "历史",
                badge = historyBadge,
                accentColor = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.weight(1f),
                onClick = { mainNavController.navigate("userHistoryComic") },
            )
            QuickActionTile(
                icon = Icons.Rounded.Download,
                label = "下载",
                badge = downloadBadge,
                accentColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
                onClick = { mainNavController.navigate("download") },
            )
        }

        // 中间常用管理组：站内通知 / 每日签到 / 缓存控制 / 标签排除与评论过滤
        MenuGroup {
            MenuItem(
                icon = Icons.Rounded.Notifications,
                label = "站内通知",
                showUnreadDot = hasUnreadNotifications,
                trailingValue = if (hasUnreadNotifications) "有未读" else null,
                tint = if (hasUnreadNotifications) Color(0xFFFF5252) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.84f),
                onClick = { mainNavController.navigate("notifications") },
            )
            MenuDivider()
            MenuItem(
                icon = Icons.Rounded.CalendarMonth,
                label = "每日签到",
                onClick = {
                    checkLoginThenDo { mainNavController.navigate("sign") }
                },
            )
            MenuDivider()
            MenuItem(
                icon = Icons.Rounded.CleaningServices,
                label = "缓存控制",
                trailingValue = cacheSummaryText,
                onClick = { mainNavController.navigate("cacheCleanup") },
            )
            MenuDivider()
            MenuItem(
                icon = Icons.Rounded.Tune,
                label = "标签排除与评论过滤",
                onClick = { mainNavController.navigate("contentFilter") },
            )
        }

        // 底部独立防误触区：退出登录
        if (hasCachedIdentity) {
            MenuGroup {
                MenuItem(
                    icon = Icons.AutoMirrored.Rounded.Logout,
                    label = "退出登录",
                    tint = MaterialTheme.colorScheme.error,
                    labelColor = MaterialTheme.colorScheme.error,
                    onClick = {
                        showLogoutConfirmDialog = true
                    },
                )
            }
        }
    }

    if (showLogoutConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirmDialog = false },
            title = { Text("确认退出登录？") },
            text = {
                Text("退出后需要重新登录账号，才能继续同步云端收藏、每日签到和发表评论。")
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirmDialog = false }) {
                    Text("取消")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutConfirmDialog = false
                        userViewModel.logout()
                    }
                ) {
                    Text(
                        text = "退出登录",
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
        )
    }
}
