package com.par9uet.jm.ui.screens

import android.content.ClipData
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.CircularProgressIndicator
import com.par9uet.jm.ui.components.MotionFilledTonalButton as FilledTonalButton
import androidx.compose.material3.Icon
import com.par9uet.jm.ui.components.MotionIconButton as IconButton
import androidx.compose.material3.MaterialTheme
import com.par9uet.jm.ui.components.MotionOutlinedButton as OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.par9uet.jm.ui.components.MotionTextButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import com.par9uet.jm.data.models.PROXY_MODE_HTTP
import com.par9uet.jm.data.models.PROXY_MODE_SOCKS
import com.par9uet.jm.data.models.PROXY_MODE_SYSTEM
import com.par9uet.jm.ui.components.CommonScaffold
import com.par9uet.jm.ui.glass.GlassConfirmDialog
import com.par9uet.jm.ui.glass.GlassModal
import com.par9uet.jm.ui.viewModel.DohLatencyUi
import com.par9uet.jm.ui.viewModel.DohServerUi
import com.par9uet.jm.ui.viewModel.DohSettingViewModel
import com.par9uet.jm.ui.viewModel.NetworkDiagnosticsViewModel
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import org.koin.compose.viewmodel.koinViewModel

private const val DOH_CUSTOM_SERVER_ID = "custom"

@Composable
fun DohSettingScreen(
    viewModel: DohSettingViewModel = koinViewModel(),
    diagnosticsViewModel: NetworkDiagnosticsViewModel = koinViewModel(),
) {
    val doh by viewModel.doh.collectAsState()
    val status by viewModel.status.collectAsState()
    val latency by viewModel.latency.collectAsState()
    val testingAll by viewModel.testingAll.collectAsState()
    var showCustomDialog by remember { mutableStateOf(false) }
    var showIpv6Warning by remember { mutableStateOf(false) }
    var showProxyDialog by remember { mutableStateOf(false) }
    var editingProxyMode by remember { mutableStateOf(PROXY_MODE_HTTP) }
    var proxyHostInput by remember { mutableStateOf(doh.proxyHost) }
    var proxyPortInput by remember { mutableStateOf(doh.proxyPort.toString()) }
    var proxyError by remember { mutableStateOf("") }
    var customName by remember { mutableStateOf(doh.customServerName) }
    var customUrl by remember { mutableStateOf(doh.customServerUrl) }
    var customError by remember { mutableStateOf("") }

    LaunchedEffect(showCustomDialog) {
        if (showCustomDialog) {
            customName = doh.customServerName
            customUrl = doh.customServerUrl
            customError = ""
        }
    }

    LaunchedEffect(showProxyDialog) {
        if (showProxyDialog) {
            proxyHostInput = doh.proxyHost.ifBlank { "127.0.0.1" }
            proxyPortInput = doh.proxyPort.toString()
            proxyError = ""
        }
    }

    val servers = remember(doh.customServerName, doh.customServerUrl) {
        viewModel.serversFor(doh)
    }

    CommonScaffold(
        title = "网络与 DoH",
        overlayContent = {
            GlassConfirmDialog(
                visible = showIpv6Warning,
                title = "优先尝试 IPv6",
                message = "此功能需要你的 VPN 开启了 IPv6 功能后才能生效，如果您不了解，不要打开此开关。",
                confirmText = "仍要开启",
                dismissText = "取消",
                onConfirm = {
                    showIpv6Warning = false
                    viewModel.setPreferIpv6(true)
                },
                onDismiss = { showIpv6Warning = false },
                surfaceId = "doh-prefer-ipv6-warning",
            )
            GlassModal(
                visible = showCustomDialog,
                onDismissRequest = { showCustomDialog = false },
                surfaceId = "doh-custom-server-glass-modal",
                modifier = Modifier.widthIn(max = 460.dp),
            ) {
                Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp)) {
                    Text("自定义 DoH", style = MaterialTheme.typography.titleLarge)
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = customName,
                        onValueChange = { customName = it },
                        label = { Text("名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = customUrl,
                        onValueChange = { customUrl = it },
                        label = { Text("HTTPS 地址") },
                        singleLine = true,
                        supportingText = { if (customError.isNotBlank()) Text(customError, color = MaterialTheme.colorScheme.error) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        TextButton(onClick = { showCustomDialog = false }) { Text("取消") }
                        TextButton(onClick = {
                            val error = viewModel.saveCustomServer(customName, customUrl)
                            if (error == null) {
                                customError = ""
                                showCustomDialog = false
                            } else {
                                customError = error
                            }
                        }) { Text("保存") }
                    }
                }
            }
            GlassModal(
                visible = showProxyDialog,
                onDismissRequest = { showProxyDialog = false },
                surfaceId = "app-proxy-glass-modal",
                modifier = Modifier.widthIn(max = 460.dp),
            ) {
                Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp)) {
                    Text(
                        if (editingProxyMode == PROXY_MODE_SOCKS) "配置 SOCKS5 代理" else "配置 HTTP 代理",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "仅对本应用生效，保存后立即热切换，无需重启。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = proxyHostInput,
                        onValueChange = { proxyHostInput = it },
                        label = { Text("代理主机（例如 127.0.0.1）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = proxyPortInput,
                        onValueChange = { value -> proxyPortInput = value.filter { it.isDigit() }.take(5) },
                        label = { Text("端口（1-65535）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        supportingText = { if (proxyError.isNotBlank()) Text(proxyError, color = MaterialTheme.colorScheme.error) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        TextButton(onClick = { showProxyDialog = false }) { Text("取消") }
                        TextButton(onClick = {
                            val error = viewModel.saveProxy(editingProxyMode, proxyHostInput, proxyPortInput)
                            if (error == null) {
                                proxyError = ""
                                showProxyDialog = false
                            } else {
                                proxyError = error
                            }
                        }) { Text("保存") }
                    }
                }
            }
        },
    ) { topContentPadding, bottomContentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = topContentPadding + 16.dp,
                bottom = bottomContentPadding + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item { NetworkDiagnosticsPanel(diagnosticsViewModel) }
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        DohSwitchRow(
                            title = "启用 DoH",
                            summary = if (status.active) "应用网络请求均使用 ${status.serverName} 解析" else "关闭时使用系统 DNS",
                            checked = doh.enabled,
                            onCheckedChange = viewModel::setEnabled,
                        )
                        DohSwitchRow(
                            title = "启动时自动启用",
                            summary = "打开应用后自动恢复 DoH；关闭时可在本页手动开启",
                            checked = doh.autoStart,
                            onCheckedChange = viewModel::setAutoStart,
                            icon = Icons.Rounded.PowerSettingsNew,
                        )
                        DohSwitchRow(
                            title = "自动选择最低延迟",
                            summary = "启动后在后台测速，自动切到最快的内置线路；关闭后固定使用你选的线路",
                            checked = doh.autoSelectFastest,
                            onCheckedChange = viewModel::setAutoSelectFastest,
                            icon = Icons.Rounded.Speed,
                        )
                        DohSwitchRow(
                            title = "使用设备证书",
                            summary = "允许 Android 系统及用户安装的证书验证 DoH 连接",
                            checked = doh.useDeviceCertificates,
                            onCheckedChange = viewModel::setUseDeviceCertificates,
                            icon = Icons.Rounded.Security,
                        )
                        DohSwitchRow(
                            title = "优先尝试 IPv6",
                            summary = "关闭时只使用 IPv4，适合没有 IPv6 路由的设备；开启前请确认 VPN 已启用 IPv6",
                            checked = doh.preferIpv6,
                            icon = Icons.Rounded.Public,
                            onCheckedChange = { enable ->
                                if (enable) showIpv6Warning = true
                                else viewModel.setPreferIpv6(false)
                            },
                        )
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = if (status.active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            Text(
                                if (status.active) {
                                    "运行中 · 应用请求均通过 ${status.serverName} · 已缓存 ${status.cacheEntryCount} 个域名"
                                } else {
                                    "未运行 · 当前请求使用系统 DNS"
                                },
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (status.active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (status.lastError.isNotBlank()) {
                            Text(status.lastError, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            item {
                ProxyConfigPanel(
                    mode = doh.proxyMode,
                    host = doh.proxyHost,
                    port = doh.proxyPort,
                    onSelectSystem = { viewModel.selectSystemProxy() },
                    onConfigure = { targetMode ->
                        editingProxyMode = targetMode
                        showProxyDialog = true
                    },
                )
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("解析线路", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "选择线路后可测试延迟；自定义地址必须使用 HTTPS。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FilledTonalButton(
                        enabled = !testingAll,
                        onClick = { viewModel.testAllServers(servers.map { it.id }) },
                    ) {
                        if (testingAll) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("测试全部")
                        }
                    }
                }
            }
            items(servers, key = { it.id }) { server ->
                DohServerRow(
                    server = server,
                    selected = doh.serverId == server.id,
                    result = latency[server.id],
                    onSelect = {
                        if (!viewModel.selectServerOrPromptCustom(server.id, doh.customServerUrl)) {
                            showCustomDialog = true
                        }
                    },
                    onTest = { viewModel.testServer(server.id) },
                    onEdit = if (server.id == DOH_CUSTOM_SERVER_ID || server.id == "custom") {{ showCustomDialog = true }} else null,
                )
            }
            item {
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { viewModel.clearCache() },
                    enabled = status.cacheEntryCount > 0,
                ) {
                    Icon(Icons.Rounded.CleaningServices, contentDescription = null)
                    Text("清空 DoH 缓存", modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun DohSwitchRow(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector = Icons.Rounded.Dns,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun DohServerRow(
    server: DohServerUi,
    selected: Boolean,
    result: DohLatencyUi?,
    onSelect: () -> Unit,
    onTest: () -> Unit,
    onEdit: (() -> Unit)?,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect),
        shape = MaterialTheme.shapes.extraLarge,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                modifier = Modifier.size(42.dp),
                shape = MaterialTheme.shapes.large,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Icon(
                    imageVector = if (selected) Icons.Rounded.Check else Icons.Rounded.Dns,
                    contentDescription = if (selected) "当前线路" else null,
                    modifier = Modifier.padding(10.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(server.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    server.displayUrl.ifBlank { "填写你的 HTTPS DoH 地址" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (result != null) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (!result.failed) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.errorContainer,
                    ) {
                        Text(
                            result.elapsedMs?.let { "$it ms" } ?: "测速失败",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            color = if (!result.failed) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
            IconButton(onClick = onTest) {
                Icon(Icons.Rounded.Refresh, contentDescription = "测试 ${server.name}")
            }
            if (onEdit != null) {
                IconButton(onClick = onEdit) {
                    Icon(Icons.Rounded.Edit, contentDescription = "编辑自定义 DoH")
                }
            }
        }
    }
}

@Composable
private fun ProxyConfigPanel(
    mode: String,
    host: String,
    port: Int,
    onSelectSystem: () -> Unit,
    onConfigure: (String) -> Unit,
) {
    val activeSummary = when {
        mode == PROXY_MODE_HTTP && host.isNotBlank() -> "当前使用 HTTP 代理 · $host:$port"
        mode == PROXY_MODE_SOCKS && host.isNotBlank() -> "当前使用 SOCKS5 代理 · $host:$port"
        else -> "当前跟随系统网络代理（无需全局 VPN 也可单独配置）"
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("应用内独立代理", style = MaterialTheme.typography.titleMedium)
            Text(
                activeSummary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val options = listOf(
                    PROXY_MODE_SYSTEM to "跟随系统",
                    PROXY_MODE_HTTP to "HTTP",
                    PROXY_MODE_SOCKS to "SOCKS5",
                )
                options.forEach { (optionMode, label) ->
                    val selected = mode == optionMode
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                if (optionMode == PROXY_MODE_SYSTEM) onSelectSystem()
                                else onConfigure(optionMode)
                            },
                        shape = MaterialTheme.shapes.large,
                        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NetworkDiagnosticsPanel(viewModel: NetworkDiagnosticsViewModel) {
    val api by viewModel.apiLines.collectAsState()
    val cdn by viewModel.imageLines.collectAsState()
    val running by viewModel.running.collectAsState()
    val error by viewModel.error.collectAsState()
    val report by viewModel.report.collectAsState()
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var reportCopied by remember(report) { mutableStateOf(false) }
    var showReport by remember { mutableStateOf(false) }
    var showCdn by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("API 线路", style = MaterialTheme.typography.titleMedium)
            Text(
                "最近请求尝试 ${api.active ?: "待请求"} · 首选 ${api.preferred ?: "待选择"}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(api.discovery, style = MaterialTheme.typography.bodySmall)
            if (api.manual != null) {
                TextButton(onClick = { viewModel.chooseApiHost(null) }) { Text("恢复自动选线") }
            } else {
                Text("自动选线", style = MaterialTheme.typography.bodySmall)
            }
            api.lines.forEach { line ->
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { viewModel.chooseApiHost(line.host) },
                    shape = MaterialTheme.shapes.medium,
                    color = if (api.manual == line.host) MaterialTheme.colorScheme.secondaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(line.host, style = MaterialTheme.typography.labelLarge)
                        Text(line.detail, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            OutlinedButton(enabled = !running, onClick = viewModel::testApi) { Text("重新探测 API") }

            Text("图片 CDN", style = MaterialTheme.typography.titleMedium)
            Text("优先 ${cdn.preferred ?: "待选择"} · 自动切换", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { showCdn = !showCdn }) { Text(if (showCdn) "收起 CDN 线路" else "查看 CDN 线路") }
            if (showCdn) cdn.lines.forEach { line ->
                Text("${line.host} · ${line.detail}", style = MaterialTheme.typography.bodySmall)
            }
            OutlinedButton(enabled = !running, onClick = viewModel::testCdn) { Text("测试图片 CDN") }
            FilledTonalButton(enabled = !running, onClick = viewModel::diagnose) {
                if (running) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(if (running) "检测中" else "运行网络诊断", modifier = Modifier.padding(start = if (running) 8.dp else 0.dp))
            }
            if (error) Text("检测未完成，可以重试。", color = MaterialTheme.colorScheme.error)
            if (report.isNotBlank()) {
                TextButton(onClick = { showReport = !showReport }) {
                    Text(if (showReport) "收起脱敏报告" else "查看脱敏报告")
                }
                if (showReport) SelectionContainer {
                    Text(report, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = {
                    scope.launch {
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Hitonsee 网络诊断", report)))
                        reportCopied = true
                    }
                }) { Text(if (reportCopied) "已复制" else "复制脱敏报告") }
            }
        }
    }
}
