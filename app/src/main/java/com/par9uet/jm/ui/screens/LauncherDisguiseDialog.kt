package com.par9uet.jm.ui.screens

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.par9uet.jm.R
import com.par9uet.jm.data.models.LauncherDisguise
import com.par9uet.jm.launcher.PinShortcutResult
import com.par9uet.jm.launcher.decodeSquareShortcutBitmap
import com.par9uet.jm.launcher.pinCustomLauncherShortcut
import com.par9uet.jm.ui.components.MotionFilledTonalButton as FilledTonalButton
import com.par9uet.jm.ui.components.MotionTextButton as TextButton
import com.par9uet.jm.ui.glass.GlassModal
import kotlinx.coroutines.launch

@DrawableRes
private fun LauncherDisguise.previewResId(): Int = when (this) {
    LauncherDisguise.Default -> R.mipmap.logo
    LauncherDisguise.SystemTools -> R.drawable.ic_launcher_system_tools
    LauncherDisguise.Gallery -> R.drawable.ic_launcher_gallery
    LauncherDisguise.Calculator -> R.drawable.ic_launcher_calculator
    LauncherDisguise.Calendar -> R.drawable.ic_launcher_calendar
    LauncherDisguise.Notes -> R.drawable.ic_launcher_notes
}

@Composable
internal fun LauncherDisguiseDialog(
    visible: Boolean,
    selectedId: String,
    onSelectDisguise: (String) -> Boolean,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showCustomCreator by remember(visible) { mutableStateOf(false) }
    var customLabel by remember(visible) { mutableStateOf("学习笔记") }
    var customBitmap by remember(visible) { mutableStateOf<Bitmap?>(null) }
    var decodingImage by remember(visible) { mutableStateOf(false) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        decodingImage = true
        scope.launch {
            val decoded = decodeSquareShortcutBitmap(context, uri)
            decodingImage = false
            if (decoded != null) {
                customBitmap = decoded
                showCustomCreator = true
            } else {
                Toast.makeText(context, "读取图片失败，请换一张图片重试", Toast.LENGTH_SHORT).show()
            }
        }
    }

    GlassModal(
        visible = visible,
        onDismissRequest = onDismiss,
        modifier = Modifier.settingsDialogWidth(),
        surfaceId = "launcher-disguise-dialog",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "图标伪装",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "切换预设后，桌面图标与名称通常需 1~3 秒刷新生效。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 预设图标 3x2 可视化网格
            val presets = LauncherDisguise.entries
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                presets.chunked(3).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        rowItems.forEach { preset ->
                            DisguisePresetTile(
                                disguise = preset,
                                selected = preset.id == selectedId,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (onSelectDisguise(preset.id)) {
                                        Toast.makeText(
                                            context,
                                            "已切换为「${preset.label}」，桌面稍后自动刷新",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                        onDismiss()
                                    } else {
                                        Toast.makeText(
                                            context,
                                            "切换失败，系统桌面拒绝修改应用入口",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                },
                            )
                        }
                        repeat(3 - rowItems.size) {
                            Box(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
            )

            // 方案二：从相册选图创建自定义桌面快捷方式
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { showCustomCreator = !showCustomCreator },
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PhotoLibrary,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "从相册自选图标（桌面快捷方式）",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "自选任意图片与名称固定到桌面",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector = if (showCustomCreator) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            AnimatedVisibility(visible = showCustomCreator) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Surface(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { imagePicker.launch("image/*") },
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                ),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    val bmp = customBitmap
                                    if (bmp != null) {
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = "自定义快捷方式图标预览",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(56.dp),
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.AddPhotoAlternate,
                                            contentDescription = "选择图片",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(24.dp),
                                        )
                                    }
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FilledTonalButton(
                                    onClick = { imagePicker.launch("image/*") },
                                    enabled = !decodingImage,
                                ) {
                                    Text(
                                        when {
                                            decodingImage -> "处理图片中..."
                                            customBitmap != null -> "重新选图"
                                            else -> "从相册选图"
                                        }
                                    )
                                }
                                Text(
                                    text = "自动居中裁剪为方形图标",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        OutlinedTextField(
                            value = customLabel,
                            onValueChange = { if (it.length <= 16) customLabel = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("快捷方式名称") },
                            placeholder = { Text("例如：学习笔记、待办清单") },
                            shape = RoundedCornerShape(12.dp),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            ),
                        )

                        Text(
                            text = "受 Android 系统限制，相册图片会以桌面快捷方式生成；可搭配上方预设图标隐藏原入口。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            FilledTonalButton(
                                enabled = customBitmap != null && customLabel.isNotBlank() && !decodingImage,
                                onClick = {
                                    val bmp = customBitmap ?: return@FilledTonalButton
                                    when (val result = pinCustomLauncherShortcut(context, customLabel, bmp)) {
                                        is PinShortcutResult.Requested -> {
                                            Toast.makeText(
                                                context,
                                                "已请求添加到桌面，若系统弹窗请点击允许",
                                                Toast.LENGTH_LONG,
                                            ).show()
                                            onDismiss()
                                        }
                                        is PinShortcutResult.Unsupported -> {
                                            Toast.makeText(
                                                context,
                                                "当前系统桌面不支持创建快捷方式，或未授予「桌面快捷方式」权限",
                                                Toast.LENGTH_LONG,
                                            ).show()
                                        }
                                        is PinShortcutResult.Failed -> {
                                            Toast.makeText(context, result.reason, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                            ) {
                                Text("添加到桌面")
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) {
                    Text("关闭")
                }
            }
        }
    }
}

@Composable
private fun DisguisePresetTile(
    disguise: LauncherDisguise,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val previewBitmap = remember(disguise) {
        runCatching {
            ContextCompat.getDrawable(context, disguise.previewResId())
                ?.toBitmap(width = 144, height = 144)
                ?.asImageBitmap()
        }.getOrNull()
    }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = if (selected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(contentAlignment = Alignment.TopEnd) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    if (previewBitmap != null) {
                        Image(
                            bitmap = previewBitmap,
                            contentDescription = disguise.label,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(48.dp),
                        )
                    }
                }
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }
            Text(
                text = disguise.label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
