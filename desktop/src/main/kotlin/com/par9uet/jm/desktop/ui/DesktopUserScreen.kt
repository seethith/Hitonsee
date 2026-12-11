package com.par9uet.jm.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.par9uet.jm.desktop.core.DesktopImagePipeline
import com.par9uet.jm.desktop.core.DesktopJmClient
import com.par9uet.jm.desktop.core.DesktopStorage
import com.par9uet.jm.utils.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DesktopUserScreen(
    client: DesktopJmClient,
    imagePipeline: DesktopImagePipeline,
    storage: DesktopStorage,
    onOpenSettings: () -> Unit,
    onOpenMyComments: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenContentFilter: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenSignIn: () -> Unit,
    onShowToast: (String) -> Unit,
) {
    val user by client.user.collectAsState()
    val history by storage.history.collectAsState()
    val downloads by storage.downloads.collectAsState()
    val scope = rememberCoroutineScope()

    var cacheSizeBytes by remember { mutableLongStateOf(0L) }
    var showLoginModal by remember { mutableStateOf(false) }
    var showLogoutConfirm by remember { mutableStateOf(false) }
    var showClearCacheConfirm by remember { mutableStateOf(false) }
    var signingIn by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        cacheSizeBytes = withContext(Dispatchers.IO) { storage.calculateCacheSizeBytes() }
    }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar (Settings moved to bottom-left of desktop nav rail)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "个人",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            val userScroll = rememberScrollState()
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(userScroll),
                    contentAlignment = Alignment.TopCenter,
                ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 680.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Profile or Login Card
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = user == null) { showLoginModal = true },
                    ) {
                        val u = user
                        if (u != null) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    DesktopAsyncAvatar(
                                        avatarUrl = u.avatar,
                                        imagePipeline = imagePipeline,
                                        modifier = Modifier.size(56.dp),
                                    )
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                u.username,
                                                fontSize = 18.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(7.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            ) {
                                                Text(
                                                    "金币 ${u.jCoin}",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                "Lv.${u.level}" + if (u.levelName.isNotBlank()) " · ${u.levelName}" else "",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            Spacer(Modifier.weight(1f))
                                            if (u.nextLevelExp > 0) {
                                                Text(
                                                    "${u.currentLevelExp}/${u.nextLevelExp}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                        if (u.nextLevelExp > 0) {
                                            LinearProgressIndicator(
                                                progress = { (u.currentLevelExp.toFloat() / u.nextLevelExp.toFloat()).coerceIn(0f, 1f) },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(4.dp)
                                                    .clip(RoundedCornerShape(4.dp)),
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.padding(20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(50.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Rounded.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("点击登录禁漫账号", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Text(
                                        "登录后可同步云端收藏夹、每日签到、站内通知与发表评论",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    // Prominent 3-Tile Quick Actions (评论 / 历史 / 下载 — exact Android Hitonsee parity)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PersonalQuickTile(
                            icon = Icons.Rounded.ChatBubbleOutline,
                            label = "评论",
                            badge = null,
                            onClick = {
                                if (user == null) showLoginModal = true else onOpenMyComments()
                            },
                            modifier = Modifier.weight(1f),
                        )
                        PersonalQuickTile(
                            icon = Icons.Rounded.History,
                            label = "历史",
                            badge = history.size.takeIf { it > 0 }?.toString(),
                            onClick = onOpenHistory,
                            modifier = Modifier.weight(1f),
                        )
                        PersonalQuickTile(
                            icon = Icons.Rounded.Download,
                            label = "下载",
                            badge = downloads.size.takeIf { it > 0 }?.toString(),
                            onClick = onOpenDownloads,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    // Middle 4-row Utility Card (站内通知 / 每日签到 / 缓存控制 / 标签排除与评论过滤)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column {
                            PersonalMenuRow(
                                icon = Icons.Rounded.NotificationsNone,
                                title = "站内通知",
                                trailing = if (user == null) "需登录" else "",
                                onClick = {
                                    if (user == null) showLoginModal = true else onOpenNotifications()
                                },
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                            PersonalMenuRow(
                                icon = Icons.Rounded.CalendarMonth,
                                title = "每日签到",
                                trailing = if (user == null) "需登录" else "",
                                onClick = {
                                    if (user == null) showLoginModal = true else onOpenSignIn()
                                },
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                            PersonalMenuRow(
                                icon = Icons.Rounded.CleaningServices,
                                title = "缓存控制",
                                trailing = formatBytes(cacheSizeBytes),
                                onClick = { showClearCacheConfirm = true },
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                            PersonalMenuRow(
                                icon = Icons.Rounded.Tune,
                                title = "标签排除与评论过滤",
                                onClick = onOpenContentFilter,
                            )
                        }
                    }

                    // Standalone Logout Card at Bottom
                    if (user != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showLogoutConfirm = true },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.Logout,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(21.dp),
                                )
                                Text(
                                    "退出登录",
                                    color = MaterialTheme.colorScheme.error,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                }
                DesktopFastScrollbar(userScroll)
            }
        }

        // Login Modal
        if (showLoginModal) {
            DesktopLoginModal(
                initialUsername = storage.settings.value.savedUsername,
                client = client,
                onDismiss = { showLoginModal = false },
                onSuccess = {
                    showLoginModal = false
                    onShowToast("登录成功：${it.username}")
                },
            )
        }

        DesktopConfirmDialog(
            visible = showLogoutConfirm,
            title = "退出登录",
            message = "退出后将清除本机保存的登录凭证与会话，本地历史与离线下载不受影响。",
            confirmText = "退出登录",
            destructive = true,
            onConfirm = {
                showLogoutConfirm = false
                scope.launch {
                    client.logout()
                    onShowToast("已退出登录")
                }
            },
            onDismiss = { showLogoutConfirm = false },
        )

        DesktopConfirmDialog(
            visible = showClearCacheConfirm,
            title = "清理图片缓存",
            message = "将清理封面与在线阅读临时缓存（${formatBytes(cacheSizeBytes)}），不会删除已离线下载的漫画。",
            confirmText = "立即清理",
            onConfirm = {
                showClearCacheConfirm = false
                scope.launch {
                    withContext(Dispatchers.IO) {
                        storage.clearDiskCache()
                        imagePipeline.clearMemoryCache()
                        cacheSizeBytes = storage.calculateCacheSizeBytes()
                    }
                    onShowToast("缓存已清理")
                }
            },
            onDismiss = { showClearCacheConfirm = false },
        )
    }
}

@Composable
private fun PersonalQuickTile(
    icon: ImageVector,
    label: String,
    badge: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Box(modifier = Modifier.padding(vertical = 18.dp, horizontal = 12.dp)) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                    }
                }
                Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            if (!badge.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.align(Alignment.TopEnd),
                ) {
                    Text(
                        badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PersonalMenuRow(
    icon: ImageVector,
    title: String,
    trailing: String = "",
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(21.dp))
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (trailing.isNotBlank()) {
            Text(trailing, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(19.dp),
        )
    }
}

@Composable
private fun DesktopLoginModal(
    initialUsername: String,
    client: DesktopJmClient,
    onDismiss: () -> Unit,
    onSuccess: (com.par9uet.jm.core.model.User) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf(initialUsername) }
    var password by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    DesktopModalOverlay(visible = true, onDismiss = { if (!loading) onDismiss() }, maxWidthDp = 420) {
        Column(modifier = Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("登录禁漫账号", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = username,
                onValueChange = { username = it; error = "" },
                label = { Text("用户名 / 邮箱") },
                singleLine = true,
                enabled = !loading,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it; error = "" },
                label = { Text("密码") },
                singleLine = true,
                enabled = !loading,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            if (error.isNotBlank()) {
                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(enabled = !loading, onClick = onDismiss) { Text("取消") }
                Button(
                    enabled = !loading && username.isNotBlank() && password.isNotBlank(),
                    onClick = {
                        loading = true
                        error = ""
                        scope.launch {
                            client.login(username, password)
                                .onSuccess(onSuccess)
                                .onFailure { error = it.message ?: "登录失败，请检查账号密码或网络" }
                            loading = false
                        }
                    },
                ) {
                    if (loading) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    else Text("登录")
                }
            }
        }
    }
}
